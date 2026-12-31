package com.mycodex.mobile

import android.app.Application
import com.mycodex.mobile.devices.LocalDeviceIdentityStore
import com.mycodex.mobile.devices.ManagedDevice
import com.mycodex.mobile.devices.DevicePreferencesStore
import com.mycodex.mobile.devices.DeviceRegistry
import com.mycodex.mobile.devices.DeviceSelectionCoordinator
import com.mycodex.mobile.coding.CodingLoadState
import com.mycodex.mobile.coding.CodingRemoteRepository
import com.mycodex.mobile.relay.RemoteTaskForegroundService
import com.mycodex.mobile.relay.RemoteTaskTracker
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import com.mycodex.mobile.diagnostics.MobileDiagnostics
import com.mycodex.mobile.notifications.NotificationSoundCoordinator
import com.mycodex.mobile.cloud.CloudDirectory
import com.mycodex.mobile.relay.PendingRemoteWrites
import com.mycodex.mobile.relay.RelayDeviceConnectionManager
import com.mycodex.mobile.updates.AndroidUpdateController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class MyCodexApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val deviceIdentityStore by lazy { LocalDeviceIdentityStore(applicationContext) }
    internal val notificationSounds by lazy { NotificationSoundCoordinator(applicationContext, cloudNotices) }
    internal val composerPreferences by lazy { com.mycodex.mobile.coding.ComposerPreferences(applicationContext) }
    internal val androidUpdates by lazy {
        AndroidUpdateController(
            context = applicationContext,
            scope = applicationScope,
            manifestUrl = getString(R.string.update_manifest_url),
        )
    }
    /** The user opened the app or left it since it was last resumed; a rebuilt screen does not count. */
    internal var leftScreen = true
    internal val cloudNotices by lazy { com.mycodex.mobile.cloud.CloudNotices(applicationContext, cloudDirectory, applicationScope) }
    internal val cloudDirectory by lazy { CloudDirectory(applicationContext, deviceIdentityStore) }
    // The service can stop and be recreated between two turns on the same target.
    internal val remoteTasks = RemoteTaskTracker()

    override fun onCreate() {
        super.onCreate()
        MobileDiagnostics.initialize(this)
        applicationScope.launch {
            deviceSelection.state.collect { selected ->
                notificationSounds.bind(deviceSelection.currentConnection(selected.currentHostId, selected.generation))
            }
        }
        applicationScope.launch {
            val principals = cloudDirectory.sessions.identity.map { it?.let { id -> id.accountId to id.deviceId } }
            var previous: Pair<String, String>? = null
            principals.distinctUntilChanged().collect { owner ->
                if (previous != null && owner != previous) {
                    cancelDeviceSelection()
                    deviceSelection.disconnect()
                    cloudNotices.logout()
                }
                previous = owner
                cloudNotices.refreshAccess()
            }
        }
        // Retire the unscoped legacy format; current anchors are part of each target workspace.
        deleteSharedPreferences("coding_message_anchors")
    }

    internal val deviceSelection by lazy {
        val store = DevicePreferencesStore(this)
        val snapshot = store.load()
        val pendingWrites = PendingRemoteWrites(getSharedPreferences("v2_pending_writes", MODE_PRIVATE))
        DeviceSelectionCoordinator(
            initialDevice = snapshot.devices.firstOrNull { it.id == snapshot.currentDeviceId && cloudDirectory.owns(it.binding) },
            create = { device -> RelayDeviceConnectionManager(device, cloudDirectory::socketRequest, deviceIdentityStore::sign,
                writes = pendingWrites, canReconnect = { cloudDirectory.sessions.membershipNotice.value == null }, onConnected = cloudDirectory::connected) },
            verify = { manager, onSecureConnection ->
                var connected = manager.connectForDeviceSelection()
                if (!connected && cloudDirectory.mayWake(manager.currentBinding.hostId)) {
                    // Cloud reports a target as ready for up to nine seconds after it closed. Past that, asking again wakes it.
                    delay(2000)
                    connected = manager.connectForDeviceSelection()
                }
                if (connected) {
                    onSecureConnection()
                    CodingRemoteRepository(manager).loadWorkspaces().state == CodingLoadState.Loaded
                } else false
            },
            revokeMonitoring = {
                remoteTasks.clear()
                notificationSounds.bind(null)
                RemoteTaskForegroundService.revoke(this)
            },
            commit = { device ->
                store.save(DeviceRegistry(store.load()).addBinding(device.binding, System.currentTimeMillis())
                    .copy(currentDeviceId = device.id))
            },
        )
    }
    private var selectionJob: Job? = null

    internal suspend fun selectDevice(device: ManagedDevice, stillWanted: () -> Boolean = { true }, saveCurrent: () -> Unit): Boolean =
        kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
            if (selectionJob != null) return@withContext false
            selectionJob = currentCoroutineContext()[Job]
            try {
                deviceSelection.select(device, { stillWanted() && cloudDirectory.owns(device.binding) }, saveCurrent)
            } finally {
                selectionJob = null
            }
        }

    internal fun cancelDeviceSelection() { selectionJob?.cancel() }

    fun relayConnection(device: ManagedDevice?): RelayDeviceConnectionManager? =
        deviceSelection.currentConnection(device?.hostId)
}
