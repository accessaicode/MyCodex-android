package com.mycodex.mobile

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.TextViewCompat
import kotlin.math.roundToInt

internal data class NativeAccessibleAction(
    val id: Int,
    val label: String,
    val onAction: () -> Boolean,
)

private class SendActionEditText(context: Context) : EditText(context) {
    var enterSends: Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs)
        outAttrs.imeOptions =
            (outAttrs.imeOptions and EditorInfo.IME_MASK_ACTION.inv() and
                EditorInfo.IME_FLAG_NO_ENTER_ACTION.inv()) or
                if (enterSends) EditorInfo.IME_ACTION_SEND
                else (EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        return connection
    }
}

/**
 * Moves TalkBack's focus to the Compose control tagged [testTag] in this view's composition: the Compose counterpart of
 * the native controls' `requestFocus() → ACTION_ACCESSIBILITY_FOCUS` restore below. Compose exposes each semantics node
 * as a virtual view whose id is the node id, and handles ACTION_ACCESSIBILITY_FOCUS only while touch exploration is on,
 * so this does nothing without TalkBack or when the control is not on screen.
 */
internal fun View.requestComposeAccessibilityFocus(testTag: String): Boolean {
    // Only a screen reader has an accessibility focus to move; skip the semantics walk otherwise.
    val manager = context.getSystemService(AccessibilityManager::class.java)
    if (manager?.isTouchExplorationEnabled != true) return false
    // Best effort: a semantics tree that is mid-update must never turn a focus hint into a crash.
    return try {
        val owner = (this as? RootForTest)?.semanticsOwner ?: return false
        val node = owner.getAllSemanticsNodes(mergingEnabled = false)
            .firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == testTag } ?: return false
        if (node.id == owner.unmergedRootSemanticsNode.id) return false
        accessibilityNodeProvider?.performAction(node.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) == true
    } catch (error: RuntimeException) {
        com.mycodex.mobile.diagnostics.MobileDiagnostics.warn("Accessibility", "compose_focus_failed", error)
        false
    }
}

// Compose semantics and embedded Android views have separate accessibility trees.
internal val LocalWorkSurfaceHidden = compositionLocalOf { false }

@Composable
internal fun NativeAccessibleActionRow(
    title: String,
    body: String,
    testTag: String,
    restoreFocus: Boolean,
    onFocusRestored: () -> Unit,
    onClick: (() -> Unit)?,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    accessibilityActions: List<NativeAccessibleAction> = emptyList(),
    modifier: Modifier = Modifier,
    contentDescription: String = if (body.isBlank()) title else "$title，$body",
    bodyMaxLines: Int? = null,
    footerText: String? = null,
    restoreFocusGeneration: Long? = null,
    titleTextColor: Color? = null,
    bodyTextColor: Color? = null,
    footerTextColor: Color? = null,
    titleTextSize: Int = 16,
    bodyTextSize: Int = 14,
    /** Non-null makes the row one choice of a single-choice group: a radio button that TalkBack reads with its state. */
    selected: Boolean? = null,
) {
    val titleColor = (titleTextColor ?: MaterialTheme.colorScheme.onSurface).toArgb()
    val bodyColor = (bodyTextColor ?: MaterialTheme.colorScheme.onSurfaceVariant).toArgb()
    val primaryColor = (footerTextColor ?: MaterialTheme.colorScheme.primary).toArgb()
    val disabledColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val rippleColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f).toArgb()
    val radioColor = (if (selected == true && enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant).toArgb()

    val hidden = LocalWorkSurfaceHidden.current
    AndroidView(
        modifier = modifier.testTag(testTag),
        factory = { context ->
            LinearLayout(context).apply {
                tag = testTag
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                setPadding(dp(16), dp(12), dp(16), dp(12))
                minimumHeight = dp(48)
                foreground = selectableItemBackground()?.mutate()

                addView(TextView(context).apply {
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    typeface = semiboldTypeface()
                    textSize = 16f
                    includeFontPadding = false
                    setTextLineHeight(24)
                })
                addView(TextView(context).apply {
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    textSize = 14f
                    includeFontPadding = false
                    setTextLineHeight(20)
                })
                addView(TextView(context).apply {
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    textSize = 12f
                    includeFontPadding = false
                    setTextLineHeight(16)
                })
            }
        },
        update = { row ->
            row.importantForAccessibility = if (hidden) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_YES
            row.tag = testTag
            val titleView = row.getChildAt(0) as TextView
            val bodyView = row.getChildAt(1) as TextView
            val footerView = row.getChildAt(2) as TextView
            titleView.setTextSizeAndLineHeight(titleTextSize)
            bodyView.setTextSizeAndLineHeight(bodyTextSize)
            row.showRadio(selected, radioColor)
            titleView.text = title
            titleView.setTextColor(if (enabled) titleColor else disabledColor)
            bodyView.text = body
            bodyView.setTextColor(bodyColor)
            if (bodyMaxLines == null) {
                bodyView.maxLines = Int.MAX_VALUE
                bodyView.ellipsize = null
            } else {
                bodyView.maxLines = bodyMaxLines
                bodyView.ellipsize = TextUtils.TruncateAt.END
            }
            bodyView.visibility = if (body.isBlank()) View.GONE else View.VISIBLE
            footerView.text = footerText.orEmpty()
            footerView.setTextColor(if (enabled) primaryColor else disabledColor)
            footerView.visibility = if (footerText.isNullOrBlank()) View.GONE else View.VISIBLE
            row.contentDescription = contentDescription
            row.isEnabled = enabled
            row.setOnClickListener(
                if (enabled && onClick != null) View.OnClickListener { onClick() } else null,
            )
            row.setOnLongClickListener(
                if (enabled) onLongClick?.let { callback ->
                    View.OnLongClickListener {
                        callback()
                        true
                    }
                } else null,
            )
            row.setOnKeyListener(
                if (enabled && onClick != null) {
                    View.OnKeyListener { view, keyCode, event ->
                        if (keyCode != KeyEvent.KEYCODE_ENTER && keyCode != KeyEvent.KEYCODE_SPACE) {
                            return@OnKeyListener false
                        }
                        if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) {
                            view.performClick()
                        }
                        true
                    }
                } else {
                    null
                },
            )
            row.isClickable = enabled && onClick != null
            row.isLongClickable = enabled && onLongClick != null
            (row.foreground as? RippleDrawable)?.setColor(ColorStateList.valueOf(rippleColor))
            val activeAccessibilityActions = if (enabled) accessibilityActions else emptyList()
            row.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (selected != null) {
                        info.className = RadioButton::class.java.name
                        info.isCheckable = true
                        info.isChecked = selected
                    }
                    activeAccessibilityActions.forEach { action ->
                        info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction(
                                action.id,
                                action.label,
                            ),
                        )
                    }
                }

                override fun performAccessibilityAction(
                    host: View,
                    action: Int,
                    args: Bundle?,
                ): Boolean {
                    if (enabled) {
                        val customAction = activeAccessibilityActions.firstOrNull { it.id == action }
                        if (customAction != null) {
                            return customAction.onAction()
                        }
                    }
                    return super.performAccessibilityAction(host, action, args)
                }
            }
            row.announceSelectionChange(selected)
            if (!restoreFocus || hidden) {
                row.setTag(R.id.tag_native_focus_generation, null)
            }
            val queuedGeneration: Any = restoreFocusGeneration ?: true
            if (
                restoreFocus && !hidden &&
                row.getTag(R.id.tag_native_focus_generation) != queuedGeneration
            ) {
                row.setTag(R.id.tag_native_focus_generation, queuedGeneration)
                row.post {
                    if (row.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) return@post
                    row.isFocusableInTouchMode = true
                    row.requestFocus()
                    row.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                        null,
                    )
                    onFocusRestored()
                }
            }
        },
    )
}

@Composable
internal fun NativeAccessibleTextInput(
    text: String,
    testTag: String,
    enabled: Boolean,
    label: String,
    hint: String,
    restoreFocus: Boolean,
    onFocusRestored: () -> Unit,
    onTextChange: (String) -> Unit,
    onImeSend: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
    maxLines: Int = 5,
    restoreFocusGeneration: Long? = null,
    enterSends: Boolean = true,
    /** False when the surrounding container already draws the field's edge and its focus state. */
    underline: Boolean = true,
) {
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val hintColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val primaryColor = MaterialTheme.colorScheme.primary.toArgb()
    val outlineColor = MaterialTheme.colorScheme.outline.toArgb()
    val disabledOutlineColor = MaterialTheme.colorScheme.outlineVariant.toArgb()
    val disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()

    val hidden = LocalWorkSurfaceHidden.current
    AndroidView(
        modifier = modifier.testTag(testTag),
        factory = { context ->
            SendActionEditText(context).apply {
                tag = testTag
                isFocusable = true
                isFocusableInTouchMode = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = label
                minimumHeight = dp(48)
                setHint(hint)
                setSingleLine(false)
                this.minLines = minLines
                this.maxLines = maxLines
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                this.enterSends = enterSends
                imeOptions = if (enterSends) EditorInfo.IME_ACTION_SEND else EditorInfo.IME_ACTION_NONE
                setHorizontallyScrolling(false)
                textSize = 16f
                includeFontPadding = false
                setTextLineHeight(24)
                if (!underline) {
                    background = null
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                }
            }
        },
        update = { input ->
            input.importantForAccessibility = if (hidden) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_YES
            input.tag = testTag
            val watcher = input.getTag(R.id.tag_native_text_watcher) as? TextWatcher
            if (watcher != null) {
                input.removeTextChangedListener(watcher)
            }

            if (input.text.toString() != text) {
                input.setText(text)
                input.setSelection(input.text.length)
            }

            input.isEnabled = enabled
            input.contentDescription = label
            input.hint = hint
            input.minLines = minLines
            input.maxLines = maxLines
            if (input.enterSends != enterSends) {
                input.enterSends = enterSends
                input.imeOptions = if (enterSends) EditorInfo.IME_ACTION_SEND else EditorInfo.IME_ACTION_NONE
                if (input.hasFocus()) {
                    input.context.getSystemService(InputMethodManager::class.java).restartInput(input)
                }
            }
            input.setTextColor(if (enabled) textColor else disabledTextColor)
            input.setHintTextColor(hintColor)
            input.backgroundTintList = ColorStateList(
                arrayOf(
                    intArrayOf(-android.R.attr.state_enabled),
                    intArrayOf(android.R.attr.state_focused),
                    intArrayOf(),
                ),
                intArrayOf(disabledOutlineColor, primaryColor, outlineColor),
            )
            input.setOnFocusChangeListener { _, hasFocus -> onFocusChanged(hasFocus) }
            input.setOnEditorActionListener { _, actionId, event ->
                val softKeyboardSend = actionId == EditorInfo.IME_ACTION_SEND && event == null
                val enterPressed = (event?.keyCode == KeyEvent.KEYCODE_ENTER ||
                    event?.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) && !event.isShiftPressed
                if (enabled && enterSends && (softKeyboardSend || enterPressed)) {
                    if (event == null || (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0)) {
                        onImeSend()
                    }
                    true
                } else {
                    false
                }
            }

            val newWatcher = object : TextWatcher {
                override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                    onTextChange(value?.toString().orEmpty())
                }
                override fun afterTextChanged(value: Editable?) = Unit
            }
            input.addTextChangedListener(newWatcher)
            input.setTag(R.id.tag_native_text_watcher, newWatcher)

            if (!restoreFocus || hidden) {
                input.setTag(R.id.tag_native_focus_generation, null)
            }
            val queuedGeneration: Any = restoreFocusGeneration ?: true
            if (
                restoreFocus && !hidden &&
                enabled &&
                input.getTag(R.id.tag_native_focus_generation) != queuedGeneration
            ) {
                input.setTag(R.id.tag_native_focus_generation, queuedGeneration)
                input.post {
                    if (input.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) return@post
                    input.requestFocus()
                    input.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                        null,
                    )
                    onFocusRestored()
                }
            }
        },
    )
}

@Composable
internal fun NativeAccessibleButton(
    text: String,
    testTag: String,
    restoreFocus: Boolean,
    onFocusRestored: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    restoreFocusGeneration: Long? = null,
    /** Draws this icon on a filled circle instead of [text], which stays the button's text for accessibility services. */
    iconRes: Int? = null,
) {
    val backgroundTint = ColorStateList(
        arrayOf(
            intArrayOf(-android.R.attr.state_enabled),
            intArrayOf(),
        ),
        intArrayOf(
            MaterialTheme.colorScheme.surfaceContainerHighest.toArgb(),
            MaterialTheme.colorScheme.primary.toArgb(),
        ),
    )
    val textColors = ColorStateList(
        arrayOf(
            intArrayOf(-android.R.attr.state_enabled),
            intArrayOf(),
        ),
        intArrayOf(
            MaterialTheme.colorScheme.onSurfaceVariant.toArgb(),
            MaterialTheme.colorScheme.onPrimary.toArgb(),
        ),
    )
    val rippleColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.24f).toArgb()
    val hidden = LocalWorkSurfaceHidden.current
    AndroidView(
        modifier = modifier.testTag(testTag),
        factory = { context ->
            Button(context).apply {
                tag = testTag
                isFocusable = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                isAllCaps = false
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                textSize = 14f
                includeFontPadding = false
                setTextLineHeight(20)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                if (iconRes != null) showIconOnCircle(iconRes, rippleColor)
            }
        },
        update = { button ->
            button.importantForAccessibility = if (hidden) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_YES
            button.tag = testTag
            button.text = text
            button.contentDescription = text
            button.isEnabled = enabled
            button.backgroundTintList = backgroundTint
            if (iconRes == null) {
                button.setTextColor(textColors)
            } else {
                button.setTextColor(android.graphics.Color.TRANSPARENT)
                button.foregroundTintList = textColors
            }
            button.setOnClickListener(if (enabled) View.OnClickListener { onClick() } else null)
            button.isClickable = enabled
            if (!restoreFocus || hidden) {
                button.setTag(R.id.tag_native_focus_generation, null)
            }
            val queuedGeneration: Any = restoreFocusGeneration ?: true
            if (
                restoreFocus && !hidden &&
                enabled &&
                button.getTag(R.id.tag_native_focus_generation) != queuedGeneration
            ) {
                button.setTag(R.id.tag_native_focus_generation, queuedGeneration)
                button.post {
                    if (button.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) return@post
                    button.isFocusableInTouchMode = true
                    button.requestFocus()
                    button.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                        null,
                    )
                    onFocusRestored()
                }
            }
        },
    )
}

/** The text stays in the accessibility tree but is not painted; the tints of the button colour the circle and the icon. */
private fun Button.showIconOnCircle(iconRes: Int, rippleColor: Int) {
    val circle = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(android.graphics.Color.WHITE)
    }
    background = RippleDrawable(ColorStateList.valueOf(rippleColor), InsetDrawable(circle, dp(4)), null)
    foreground = context.getDrawable(iconRes)?.mutate()?.let { icon ->
        LayerDrawable(arrayOf(icon)).apply {
            setLayerGravity(0, Gravity.CENTER)
            setLayerSize(0, dp(24), dp(24))
        }
    }
    setPadding(0, 0, 0, 0)
    maxLines = 1
    stateListAnimator = null
}

/** The radio button is painted rather than added as a view, so the row stays one accessibility node. */
private fun LinearLayout.showRadio(selected: Boolean?, color: Int) {
    if (selected == null) {
        if (background != null) background = null
        setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
        return
    }
    val icon = context.getDrawable(if (selected) R.drawable.ic_radio_checked else R.drawable.ic_radio_unchecked)?.mutate() ?: return
    icon.setTint(color)
    background = LayerDrawable(arrayOf(icon)).apply {
        setLayerGravity(0, Gravity.START or Gravity.CENTER_VERTICAL)
        setLayerSize(0, dp(24), dp(24))
        setLayerInsetStart(0, dp(16))
    }
    gravity = Gravity.CENTER_VERTICAL
    setPaddingRelative(dp(56), dp(12), dp(16), dp(12))
}

/** Says the new state of a focused choice, as a platform RadioButton does when it is checked. */
private fun View.announceSelectionChange(selected: Boolean?) {
    val previous = getTag(R.id.tag_native_selected)
    setTag(R.id.tag_native_selected, selected)
    if (previous == null || selected == null || previous == selected) return
    if (context.getSystemService(AccessibilityManager::class.java)?.isEnabled != true) return
    @Suppress("DEPRECATION") // The replacement constructor needs API 30.
    val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    event.contentChangeTypes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        AccessibilityEvent.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION
    } else {
        AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED
    }
    sendAccessibilityEventUnchecked(event)
}

private fun TextView.setTextSizeAndLineHeight(sizeSp: Int) {
    textSize = sizeSp.toFloat()
    setTextLineHeight(
        when (sizeSp) {
            16 -> 24
            14 -> 20
            else -> sizeSp + 4
        },
    )
}

private fun View.dp(value: Int): Int {
    return (value * resources.displayMetrics.density).toInt()
}

private fun TextView.setTextLineHeight(lineHeightSp: Int) {
    TextViewCompat.setLineHeight(
        this,
        (
            lineHeightSp *
                resources.displayMetrics.density *
                resources.configuration.fontScale
            ).roundToInt(),
    )
}

private fun semiboldTypeface(): Typeface =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), 600, false)
    } else {
        Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

private fun View.selectableItemBackground() =
    context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { attributes ->
        try {
            attributes.getDrawable(0)
        } finally {
            attributes.recycle()
        }
    }
