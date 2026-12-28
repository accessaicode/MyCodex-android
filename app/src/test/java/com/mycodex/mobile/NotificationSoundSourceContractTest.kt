package com.mycodex.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSoundSourceContractTest {
    @Test
    fun localSettingsExposeFourAccessibleSoundToggles() {
        val source = readProjectFile("src/main/java/com/mycodex/mobile/LocalSettingsPage.kt")

        assertTrue(source.contains("local_sound_turn_completed"))
        assertTrue(source.contains("local_sound_subagent_completed"))
        assertTrue(source.contains("local_sound_approval_requested"))
        assertTrue(source.contains("local_sound_message_sent"))
        assertEquals(4, "updateSoundSetting\\(NotificationSoundCue\\.\\w+, it\\)".toRegex().findAll(source).count())
        val row = readProjectFile("src/main/java/com/mycodex/mobile/SettingsUi.kt")
            .substringAfter("internal fun AppSwitchRow(").substringBefore("@Composable")
        assertTrue(row.contains("role = Role.Switch"))
        assertTrue(row.contains("Modifier.clearAndSetSemantics {}"))
    }

    @Test
    fun playerUsesNotificationAudioAttributesAndAllPackagedSounds() {
        val source = readProjectFile(
            "src/main/java/com/mycodex/mobile/notifications/NotificationSoundCoordinator.kt",
        )

        assertTrue(source.contains("AudioAttributes.USAGE_NOTIFICATION_EVENT"))
        assertTrue(source.contains("R.raw.approval"))
        assertTrue(source.contains("R.raw.end_of_session"))
        assertTrue(source.contains("R.raw.subagent_completed"))
        assertTrue(source.contains("R.raw.msg_sent"))

        listOf(
            "approval.wav",
            "end_of_session.wav",
            "subagent_completed.wav",
            "msg_sent.wav",
        ).forEach { name ->
            assertTrue(projectFile("src/main/res/raw/$name").length() > 0L)
        }
    }

    @Test
    fun sentCueRunsOnlyAfterSendIsAccepted() {
        val source = readProjectFile("src/main/java/com/mycodex/mobile/coding/CodingScreens.kt")

        val accepted = source.substringAfter("onAccepted = {").substringBefore("}")
        assertTrue(accepted.contains("draft.clearAccepted(submittedText, attachments)"))
        assertTrue(accepted.contains("onMessageSent()"))
        assertEquals(1, "onMessageSent()".toRegex(RegexOption.LITERAL).findAll(source).count())
    }

    private fun readProjectFile(relativePath: String): String {
        return projectFile(relativePath).readText(Charsets.UTF_8)
    }

    private fun projectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not find project file: $relativePath")
    }
}
