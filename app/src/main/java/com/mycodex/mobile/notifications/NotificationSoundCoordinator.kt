package com.mycodex.mobile.notifications

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.SoundPool
import android.os.SystemClock
import android.provider.Settings
import com.mycodex.mobile.R
import com.mycodex.mobile.cloud.CloudNotices
import com.mycodex.mobile.relay.RelayDeviceConnectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

internal class NotificationSoundCoordinator(context: Context, private val notices: CloudNotices) {
    private val preferences = NotificationSoundPreferenceStore(context)
    private val player: NotificationSoundPlayer = AndroidNotificationSoundPlayer(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val deduplicator = NotificationSoundEventDeduplicator()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val app = context.applicationContext
    private val lastPlayed = mutableMapOf<NotificationSoundCue, Long>()
    @Volatile private var settings = preferences.load()
    private var boundSource: RelayDeviceConnectionManager? = null
    private var eventJob: Job? = null

    @Synchronized
    fun bind(source: RelayDeviceConnectionManager?) {
        if (boundSource === source) {
            return
        }
        boundSource = source
        eventJob?.cancel()
        eventJob = null
        deduplicator.clear()
        player.clearPending()
        if (source == null) {
            return
        }
        eventJob = scope.launch {
            source.remoteEvents.collect { event ->
                synchronized(this@NotificationSoundCoordinator) {
                    if (boundSource !== source || event.replayed || !notices.onRelay(source.currentBinding, event)) return@collect
                    val cue = NotificationSoundEventPolicy.cueFor(event, settings) ?: return@collect
                    if (deduplicator.shouldPlay(event)) {
                        player.play(cue)
                    }
                }
            }
        }
    }

    fun currentSettings(): NotificationSoundSettings = settings

    @Synchronized
    fun updateSetting(cue: NotificationSoundCue, enabled: Boolean): Boolean {
        val updated = settings.withCueEnabled(cue, enabled)
        if (!preferences.save(updated)) {
            return false
        }
        settings = updated
        return true
    }

    fun playMessageSent() {
        if (settings.messageSentEnabled) {
            player.play(NotificationSoundCue.MessageSent)
        }
    }

    // Some phones display an audible channel without playing it. Use the same notification
    // stream as the foreground cues, leaving custom sounds, vibration and DND to Android.
    fun usesAppSound(channelId: String): Boolean = try {
        val channel = manager.getNotificationChannel(channelId)
        channel != null && manager.areNotificationsEnabled() && channel.importance == NotificationManager.IMPORTANCE_DEFAULT &&
            channel.sound == Settings.System.DEFAULT_NOTIFICATION_URI && !channel.shouldVibrate() &&
            manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL &&
            audio.ringerMode == AudioManager.RINGER_MODE_NORMAL && audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION) > 0 &&
            RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_NOTIFICATION) != null
    } catch (_: SecurityException) { false }

    fun playNotification(channelId: String, cue: NotificationSoundCue): Boolean {
        if (!usesAppSound(channelId)) return false
        val now = SystemClock.elapsedRealtime()
        // A reconnect can deliver several completions together. Don't layer the same sound.
        if (lastPlayed[cue]?.let { now - it < 750L } == true) return true
        if (!player.play(cue)) return false
        lastPlayed[cue] = now
        return true
    }
}

internal interface NotificationSoundPlayer {
    fun play(cue: NotificationSoundCue): Boolean
    fun clearPending() {}
}

private class AndroidNotificationSoundPlayer(context: Context) : NotificationSoundPlayer {
    private val soundPool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
    private val soundIds = ConcurrentHashMap<NotificationSoundCue, Int>()
    private val cuesBySoundId = ConcurrentHashMap<Int, NotificationSoundCue>()
    private val loadedSoundIds = ConcurrentHashMap.newKeySet<Int>()
    private val pendingCues = ConcurrentHashMap.newKeySet<NotificationSoundCue>()

    init {
        soundPool.setOnLoadCompleteListener { _, soundId, status ->
            val cue = cuesBySoundId[soundId] ?: return@setOnLoadCompleteListener
            if (status != 0) {
                soundIds.remove(cue)
                pendingCues.remove(cue)
                return@setOnLoadCompleteListener
            }
            loadedSoundIds.add(soundId)
            if (pendingCues.remove(cue)) {
                playLoaded(soundId)
            }
        }
        load(context, NotificationSoundCue.ApprovalRequested, R.raw.approval)
        load(context, NotificationSoundCue.TurnCompleted, R.raw.end_of_session)
        load(context, NotificationSoundCue.SubAgentCompleted, R.raw.subagent_completed)
        load(context, NotificationSoundCue.MessageSent, R.raw.msg_sent)
    }

    override fun play(cue: NotificationSoundCue): Boolean {
        val soundId = soundIds[cue]?.takeIf { it != 0 } ?: return false
        if (loadedSoundIds.contains(soundId)) return playLoaded(soundId)
        pendingCues.add(cue)
        return true
    }

    override fun clearPending() { pendingCues.clear() }

    private fun load(context: Context, cue: NotificationSoundCue, resourceId: Int) {
        val soundId = soundPool.load(context, resourceId, 1)
        soundIds[cue] = soundId
        cuesBySoundId[soundId] = cue
    }

    private fun playLoaded(soundId: Int) = soundPool.play(soundId, 1f, 1f, 1, 0, 1f) != 0
}
