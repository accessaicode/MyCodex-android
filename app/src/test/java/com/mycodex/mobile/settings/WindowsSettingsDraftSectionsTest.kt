package com.mycodex.mobile.settings

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The three settings sub-pages share one draft; each keeps or drops only its own edits. */
@OptIn(ExperimentalCoroutinesApi::class)
class WindowsSettingsDraftSectionsTest {
    @Test
    fun leavingASubPageDropsOnlyItsUnsavedEdits() = runTest {
        val source = DataSource()
        val controller = loaded(source)
        controller.selectApprovalMode(WindowsApprovalMode.FullAccess)
        controller.addCommandPrefix("dotnet test")
        controller.openPrefixEditor(null, "npm")

        controller.discardDraft(WindowsSettingsSection.Defaults)

        val draft = controller.state.value.draft!!
        assertEquals(source.snapshot.defaults, draft.defaults)
        assertEquals(listOf("git status", "dotnet test"), draft.customApproval.commandPrefixes)

        controller.discardDraft(WindowsSettingsSection.CustomApproval)
        assertEquals(WindowsSettingsDraft.from(source.snapshot), controller.state.value.draft)
        assertNull(controller.prefixEditor)
    }

    @Test
    fun discardingAnUnchangedSectionKeepsTheSameState() = runTest {
        val controller = loaded(DataSource())
        val before = controller.state.value

        controller.discardDraft(WindowsSettingsSection.Official)

        assertSame(before, controller.state.value)
    }

    @Test
    fun savingOneSectionKeepsUnsavedEditsOfAnother() = runTest {
        val source = DataSource()
        val controller = loaded(source)
        controller.addCommandPrefix("dotnet test")
        controller.updateOfficial { it.copy(modelVerbosity = "high") }

        controller.saveOfficial {}
        advanceUntilIdle()

        val state = controller.state.value
        assertSame(source.saved, state.snapshot)
        assertEquals(source.saved.official, state.draft!!.official)
        assertEquals(listOf("git status", "dotnet test"), state.draft.customApproval.commandPrefixes)
        // Unedited sections follow the computer's new values.
        assertEquals(source.saved.defaults, state.draft.defaults)
    }

    @Test
    fun choosingTheCurrentModelAgainChangesNothing() {
        val snapshot = testWindowsSettingsSnapshot()
        val followsDefault = WindowsSettingsDraft.from(snapshot).let { it.copy(defaults = it.defaults.copy(reasoningEffort = null)) }

        assertSame(followsDefault, followsDefault.selectModel("current", snapshot.models))
    }

    @Test
    fun anEffortThatFollowsTheDefaultKeepsFollowingItOnAnotherModel() {
        val snapshot = testWindowsSettingsSnapshot()
        val followsDefault = WindowsSettingsDraft.from(snapshot).let { it.copy(defaults = it.defaults.copy(reasoningEffort = null)) }
        val models = snapshot.models + WindowsSettingsModelOption("other", "Other", "medium", listOf("low", "medium"))

        val changed = followsDefault.selectModel("other", models)

        assertEquals("other", changed.defaults.modelId)
        assertNull(changed.defaults.reasoningEffort)
    }

    @Test
    fun subPagesDiscardTheirDraftWhenLeftButNotWhenTheActivityIsRecreated() {
        val source = listOf(
            File("src/main/java/com/mycodex/mobile/settings/WindowsSettingsScreens.kt"),
            File("app/src/main/java/com/mycodex/mobile/settings/WindowsSettingsScreens.kt"),
        ).first { it.isFile }.readText()
        val helper = source.substringAfter("private fun DiscardDraftOnLeave(").substringBefore("@Composable")

        assertTrue(source.contains("DiscardDraftOnLeave(controller, WindowsSettingsSection.Defaults)"))
        assertTrue(source.contains("DiscardDraftOnLeave(controller, WindowsSettingsSection.CustomApproval)"))
        assertTrue(source.contains("DiscardDraftOnLeave(controller, WindowsSettingsSection.Official)"))
        assertTrue(helper.contains("onDispose"))
        assertTrue(helper.contains("isChangingConfigurations != true"))
        assertTrue(helper.contains("controller.discardDraft(section)"))
    }

    private suspend fun TestScope.loaded(source: DataSource): WindowsSettingsController {
        val controller = WindowsSettingsController(this, source)
        controller.load()
        advanceUntilIdle()
        return controller
    }

    private class DataSource : WindowsSettingsDataSource {
        val snapshot = testWindowsSettingsSnapshot()
        val saved = snapshot.copy(
            defaults = snapshot.defaults.copy(approvalMode = WindowsApprovalMode.ReadOnly),
            official = snapshot.official!!.copy(modelVerbosity = "high"),
        )

        override suspend fun load() = WindowsSettingsLoadResult(WindowsSettingsLoadState.Loaded, snapshot)

        override suspend fun update(update: WindowsSettingsUpdate) =
            WindowsSettingsUpdateResult(WindowsSettingsUpdateState.Completed, updated = true, settings = saved)
    }
}
