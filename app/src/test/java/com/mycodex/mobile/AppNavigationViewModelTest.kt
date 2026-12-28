package com.mycodex.mobile

import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Test
import org.json.JSONObject

class AppNavigationViewModelTest {
    @Test
    fun retiredPagesRestoreToHomeAndKeepTheSession() {
        val navigation = AppNavigationViewModel(SavedStateHandle(mapOf("active_screen" to "DeviceDetail")))
        assertEquals(AppScreen.Main.name, navigation.activeScreen)
        navigation.restoreWorkspace(JSONObject().put("activeScreen", "DeviceManagement").put("codingSessionId", "thread"))
        assertEquals(AppScreen.Main.name, navigation.activeScreen)
        assertEquals("thread", navigation.codingSessionId)
    }

    @Test
    fun codingConversationSurvivesConfigurationRecreation() {
        val savedState = SavedStateHandle()
        val navigation = AppNavigationViewModel(savedState)
        navigation.selectedRoute = MainTabDestination.Coding.route
        navigation.activeScreen = AppScreen.CodingChat.name
        navigation.codingWorkspaceId = "workspace-a"
        navigation.codingWorkspaceTitle = "Workspace A"
        navigation.codingSessionId = "session-a"
        navigation.codingSessionTitle = "Session A"

        val restored = AppNavigationViewModel(
            SavedStateHandle(savedState.keys().associateWith { key -> savedState.get<Any?>(key) }),
        )

        assertEquals(MainTabDestination.Coding.route, restored.selectedRoute)
        assertEquals(AppScreen.CodingChat.name, restored.activeScreen)
        assertEquals("workspace-a", restored.codingWorkspaceId)
        assertEquals("Workspace A", restored.codingWorkspaceTitle)
        assertEquals("session-a", restored.codingSessionId)
        assertEquals("Session A", restored.codingSessionTitle)
    }

    @Test
    fun coldStartResumesWorkWhileNotificationBackRestoresTheActualSourcePage() {
        val navigation = AppNavigationViewModel(SavedStateHandle())
        navigation.openSession(RecentSession("desk", "PC", "office", "work", "Work", "one", "First"))
        navigation.activeScreen = AppScreen.AddDevice.name
        navigation.rememberWorkPage()
        val origin = navigation.workspaceSnapshot()

        val restored = AppNavigationViewModel(SavedStateHandle())
        restored.restoreWorkspace(origin)
        restored.resumeWorkPage()
        assertEquals(AppScreen.OfficeChat.name, restored.activeScreen)
        assertEquals(MainTabDestination.Office.route, restored.selectedRoute)
        assertEquals("one", restored.officeSessionId)

        restored.openSession(RecentSession("desk", "PC", "coding", null, null, "other", "Reminder"))
        restored.restoreWorkspace(origin)
        assertEquals(AppScreen.AddDevice.name, restored.activeScreen)
        assertEquals("one", restored.officeSessionId)
        assertEquals(null, restored.codingSessionId)
    }

    @Test
    fun browsingProfileDoesNotReplaceLastOfficeRootAndLegacySettingsDoNotOpenOnColdStart() {
        val navigation = AppNavigationViewModel(SavedStateHandle())
        navigation.selectedRoute = MainTabDestination.Office.route
        navigation.rememberWorkPage()
        navigation.selectedRoute = MainTabDestination.Profile.route
        navigation.rememberWorkPage()
        navigation.resumeWorkPage()
        assertEquals(MainTabDestination.Office.route, navigation.selectedRoute)
        assertEquals(AppScreen.Main.name, navigation.activeScreen)

        navigation.restoreWorkspace(JSONObject().put("selectedRoute", MainTabDestination.Profile.route)
            .put("activeScreen", AppScreen.CloudAccount.name))
        navigation.resumeWorkPage()
        assertEquals(MainTabDestination.Coding.route, navigation.selectedRoute)
        assertEquals(AppScreen.Main.name, navigation.activeScreen)
    }
}
