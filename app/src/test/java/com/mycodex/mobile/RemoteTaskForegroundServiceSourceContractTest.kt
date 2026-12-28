package com.mycodex.mobile

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteTaskForegroundServiceSourceContractTest {
    @Test
    fun sendPreparesSharedConnectionAndLeavesTaskAlertsToTheNoticeHandler() {
        val manifest = readProjectFile("src/main/AndroidManifest.xml")
        val appSource = readProjectFile("src/main/java/com/mycodex/mobile/MyCodexApp.kt")
        val screenSource = readProjectFile("src/main/java/com/mycodex/mobile/coding/CodingScreens.kt")
        val serviceSource = readProjectFile("src/main/java/com/mycodex/mobile/relay/RemoteTaskForegroundService.kt")

        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_REMOTE_MESSAGING"))
        assertTrue(manifest.contains("android.permission.VIBRATE"))
        assertTrue(manifest.contains("android:foregroundServiceType=\"remoteMessaging\""))
        assertTrue(appSource.contains("relayConnection(currentDevice)"))
        assertTrue(screenSource.substringAfter("onPreparing = {").substringBefore("}").contains("trackTask()"))
        assertTrue(screenSource.substringAfter("onRejected = {").substringBefore("onAccepted = {").contains("stopped = true"))
        assertTrue(screenSource.substringAfter("LaunchedEffect(controller, state.generating)").substringBefore("LaunchedEffect(controller, canOperate").contains("stopped = false"))
        assertTrue(screenSource.substringAfter("controller.stopGeneration {").substringBefore("onAttachmentClick").contains("stopped = true"))
        // Foreground promotion order is covered behaviourally by relay.RemoteTaskForegroundServicePlanTest.
        assertTrue(!serviceSource.contains("VibrationEffect.createOneShot"))
        assertTrue(!serviceSource.contains("notices.post("))
    }

    /** What sounds is covered by relay.RemoteTaskForegroundServicePlanTest. */
    @Test
    fun aSilentConnectionStatusIsNotSoundedByTheSystemInstead() {
        val start = readProjectFile("src/main/java/com/mycodex/mobile/relay/RemoteTaskForegroundService.kt")
            .substringAfter("private fun startAsForeground(").substringBefore("companion object")
        assertTrue(start.contains("val silent = !alert || playStatusTone()"))
        assertTrue(start.contains("if (silent) setGroup(notices.connectionChannel).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)"))
    }

    private fun readProjectFile(relativePath: String): String {
        val candidates = listOf(File(relativePath), File("app/$relativePath"))
        return candidates.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("Could not find project file: $relativePath")
    }
}
