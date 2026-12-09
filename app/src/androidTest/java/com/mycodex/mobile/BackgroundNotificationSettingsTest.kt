package com.mycodex.mobile

import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.mycodex.mobile.notifications.BackgroundNotificationSettings
import com.mycodex.mobile.notifications.BackgroundNotificationSettingsContent
import com.mycodex.mobile.ui.theme.MyCodexTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BackgroundNotificationSettingsTest {
    @get:Rule val compose = createAndroidComposeRule<NativeControlsTestActivity>()

    @Test fun focusDoesNotToggleButExplicitActivationDoes() {
        val notifications = (compose.activity.application as MyCodexApplication).backgroundNotifications
        compose.runOnUiThread { notifications.save(BackgroundNotificationSettings()) }
        compose.setContent {
            MyCodexTheme(dynamicColor = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) { BackgroundNotificationSettingsContent() }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val root = compose.activity.window.decorView
            val matches = views(root).filter { it.contentDescription?.toString() == "任务完成通知，已开启" }
            assertEquals(1, matches.size)
            val row = matches.single()
            assertTrue(row.isFocusable)
            row.requestFocus()
            assertTrue(notifications.settings.value.completed)
            assertTrue(row.performClick())
            assertFalse(notifications.settings.value.completed)
            notifications.save(BackgroundNotificationSettings())
        }
    }

    private fun views(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
}
