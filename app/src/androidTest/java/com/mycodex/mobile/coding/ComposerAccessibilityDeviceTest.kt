package com.mycodex.mobile.coding

import android.app.UiAutomation
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.mycodex.mobile.NativeControlsTestActivity
import com.mycodex.mobile.ui.theme.MyCodexTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class ComposerAccessibilityDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun withActivity(test: (ActivityScenario<NativeControlsTestActivity>, UiAutomation) -> Unit) {
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        check(instrumentation.targetContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            "Device checks require a debug build"
        }
        // Some devices block instrumentation activity launches while the target app is in the background.
        val descriptor = automation.executeShellCommand(
            "am start -W -n ${instrumentation.targetContext.packageName}/com.mycodex.mobile.MainActivity",
        )
        android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        ActivityScenario.launch(NativeControlsTestActivity::class.java).use { test(it, automation) }
    }

    @Test(timeout = 30_000)
    fun sendCanBeFoundByAccessibilityTextSearchAndClicked() {
        val sent = AtomicInteger()
        withActivity { scenario, automation ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MyCodexTheme(dynamicColor = false) {
                        CodingComposer(
                            state = CodingComposerState(text = "test"),
                            onTextChange = {},
                            onSend = { _, _ -> sent.incrementAndGet() },
                            onStop = {},
                            onAttachmentClick = {},
                            onRemoveAttachment = {},
                        )
                    }
                }
            }
            val candidates = waitForComposer(automation).findAccessibilityNodeInfosByText("发送")
            val send = candidates.singleOrNull { it.isClickable && it.isEnabled && it.isVisibleToUser }
            assertTrue("Text search must find one actionable send button; found ${candidates.size}", send != null)
            assertEquals("android.widget.Button", send!!.className.toString())
            assertEquals("发送", send.text.toString())
            assertEquals("发送", send.contentDescription.toString())
            scenario.onActivity { activity ->
                val button = activity.window.decorView.findViewWithTag<Button>("coding_composer_send")
                assertEquals("发送", button.text.toString())
                assertTrue(button.compoundDrawablesRelative.all { it == null })
            }
            assertTrue(send.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
            assertEquals(1, sent.get())
        }
    }

    @Test(timeout = 30_000)
    fun enterSettingControlsImeAndHardwareKeysWhileSendRemainsAccessible() {
        var enterSends by mutableStateOf(true)
        var text by mutableStateOf("line")
        var sent = 0
        withActivity { scenario, automation ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MyCodexTheme(dynamicColor = false) {
                        CodingComposer(
                            state = CodingComposerState(text = text),
                            enterSends = enterSends,
                            onTextChange = { text = it },
                            onSend = { _, _ -> sent++ },
                            onStop = {}, onAttachmentClick = {}, onRemoveAttachment = {},
                        )
                    }
                }
            }
            waitForComposer(automation)
            scenario.onActivity { activity ->
                val input = activity.window.decorView.findViewWithTag<EditText>("coding_composer_input")
                input.requestFocus()
                input.setSelection(input.length())
                val editor = EditorInfo()
                val connection = requireNotNull(input.onCreateInputConnection(editor))
                assertEquals(EditorInfo.IME_ACTION_SEND, editor.imeOptions and EditorInfo.IME_MASK_ACTION)
                assertEquals(0, editor.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                connection.performEditorAction(EditorInfo.IME_ACTION_SEND)
                input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                assertEquals(2, sent)
                input.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, KeyEvent.META_SHIFT_ON))
                input.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0, KeyEvent.META_SHIFT_ON))
                assertEquals("line\n", input.text.toString())
                assertEquals(2, sent)
                enterSends = false
            }
            waitForImeAction(scenario, EditorInfo.IME_ACTION_NONE)
            scenario.onActivity { activity ->
                val input = activity.window.decorView.findViewWithTag<EditText>("coding_composer_input")
                val editor = EditorInfo()
                input.onCreateInputConnection(editor)
                assertTrue(editor.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0)
                input.setText("line")
                input.setSelection(input.length())
                input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                assertEquals("line\n", input.text.toString())
                assertEquals(2, sent)
                val button = activity.window.decorView.findViewWithTag<Button>("coding_composer_send")
                assertTrue(button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
                assertEquals(3, sent)
                enterSends = true
            }
            waitForImeAction(scenario, EditorInfo.IME_ACTION_SEND)
            scenario.onActivity { activity ->
                val input = activity.window.decorView.findViewWithTag<EditText>("coding_composer_input")
                input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                assertEquals(4, sent)
            }
        }
    }

    @Test
    fun enterSettingDefaultsOnAndSurvivesStoreRecreation() {
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("test_$name", mode)
        }
        val preferences = context.getSharedPreferences("composer_preferences", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        try {
            val store = ComposerPreferences(context)
            assertTrue(store.enterSends.value)
            assertTrue(store.setEnterSends(false))
            assertFalse(store.enterSends.value)
            assertFalse(ComposerPreferences(context).enterSends.value)
            assertTrue(store.setEnterSends(true))
            assertTrue(ComposerPreferences(context).enterSends.value)
        } finally {
            instrumentation.targetContext.deleteSharedPreferences("test_composer_preferences")
        }
    }

    private fun waitForImeAction(scenario: ActivityScenario<NativeControlsTestActivity>, action: Int) {
        repeat(30) {
            var matches = false
            scenario.onActivity { activity ->
                val input = activity.window.decorView.findViewWithTag<EditText>("coding_composer_input")
                val editor = EditorInfo()
                input.onCreateInputConnection(editor)
                matches = editor.imeOptions and EditorInfo.IME_MASK_ACTION == action
            }
            if (matches) return
            SystemClock.sleep(100)
        }
        fail("Input method configuration was not updated")
    }

    private fun waitForComposer(automation: UiAutomation): AccessibilityNodeInfo {
        repeat(30) {
            val root = automation.rootInActiveWindow
            if (root?.packageName?.toString() == instrumentation.targetContext.packageName && containsSend(root)) return root
            SystemClock.sleep(100)
        }
        error("Composer not rendered")
    }

    private fun containsSend(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        if (node.text?.toString() == "发送" || node.contentDescription?.toString() == "发送") return true
        return (0 until node.childCount).any { containsSend(node.getChild(it)) }
    }
}
