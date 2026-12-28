package com.mycodex.mobile.coding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import com.mycodex.mobile.NativeAccessibleTextInput
import com.mycodex.mobile.NativeAccessibleButton
import com.mycodex.mobile.R

@Composable
fun CodingComposer(
    state: CodingComposerState,
    onTextChange: (String) -> Unit,
    onSend: (String, List<CodingInputAttachment>) -> Unit,
    onStop: () -> Unit,
    onAttachmentClick: () -> Unit,
    onRemoveAttachment: (CodingInputAttachment) -> Unit,
    modifier: Modifier = Modifier,
    attachments: List<CodingInputAttachment> = emptyList(),
    enterSends: Boolean = true,
) {
    val density = LocalDensity.current
    val fontScale = LocalConfiguration.current.fontScale
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val editorEnabled = !state.sending
    var previousImeVisible by remember { mutableStateOf(false) }
    var inputFocused by remember { mutableStateOf(false) }
    var inputHadImeFocus by remember { mutableStateOf(false) }
    var restoreInputAccessibilityFocus by remember { mutableStateOf(false) }

    LaunchedEffect(imeVisible) {
        if (imeVisible && inputFocused) {
            inputHadImeFocus = true
        }
        if (previousImeVisible && !imeVisible && inputHadImeFocus) {
            restoreInputAccessibilityFocus = true
            inputHadImeFocus = false
        }
        previousImeVisible = imeVisible
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .imePadding(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        BoxWithConstraints {
            val stacked = shouldStackCodingComposer(maxWidthDp = maxWidth.value, fontScale = fontScale)
            val inputContent: @Composable (Modifier) -> Unit = { inputModifier ->
                NativeAccessibleTextInput(
                    text = state.text,
                    onTextChange = onTextChange,
                    modifier = inputModifier.heightIn(min = 48.dp),
                    testTag = "coding_composer_input",
                    enabled = editorEnabled,
                    label = "消息",
                    hint = "输入消息",
                    minLines = 1,
                    maxLines = 5,
                    enterSends = enterSends,
                    underline = false,
                    restoreFocus = restoreInputAccessibilityFocus,
                    onFocusRestored = { restoreInputAccessibilityFocus = false },
                    onImeSend = {
                        if (state.canSend) {
                            onSend(state.submittedText, attachments)
                        }
                    },
                    onFocusChanged = { focused ->
                        inputFocused = focused
                        if (focused) {
                            inputHadImeFocus = inputHadImeFocus || imeVisible
                        }
                    },
                )
            }
            val insertAction: @Composable () -> Unit = {
                IconButton(
                    onClick = onAttachmentClick,
                    enabled = editorEnabled && state.connected,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "插入插件或技能" }
                        .testTag("coding_composer_attachment"),
                ) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                }
            }
            val sendAction: @Composable () -> Unit = {
                Box(contentAlignment = Alignment.Center) {
                    // A native button, so TalkBack finds it by its text like the other composer controls.
                    NativeAccessibleButton(
                        text = if (state.sending) "发送中" else "发送",
                        testTag = "coding_composer_send",
                        restoreFocus = false,
                        onFocusRestored = {},
                        onClick = {
                            if (state.canSend) {
                                onSend(state.submittedText, attachments)
                            }
                        },
                        enabled = state.canSend,
                        iconRes = R.drawable.ic_send,
                        modifier = Modifier.size(48.dp),
                    )
                    // The button's name says "发送中"; this shows it.
                    if (state.sending) CircularProgressIndicator(
                        modifier = Modifier.size(44.dp).clearAndSetSemantics {},
                        strokeWidth = 2.dp,
                    )
                }
            }

            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.generating || state.stopping) {
                    FilledTonalButton(
                        onClick = {
                            if (state.canStop) {
                                onStop()
                            }
                        },
                        enabled = state.canStop,
                        shape = ComposerShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("coding_composer_stop"),
                    ) {
                        Icon(painterResource(R.drawable.ic_stop), contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (state.stopping) "停止中" else "正在运行 · 停止")
                    }
                }
                if (attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        attachments.forEach { attachment ->
                            CodingAttachmentChip(
                                attachment = attachment,
                                enabled = editorEnabled,
                                onRemove = { onRemoveAttachment(attachment) },
                            )
                        }
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = ComposerShape,
                    // The edge marks the input field and, in place of an underline, its focus.
                    border = if (inputFocused) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                        else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    if (stacked) {
                        Column(Modifier.padding(4.dp)) {
                            // The buttons get their room first: on a low screen a long draft scrolls inside the input.
                            inputContent(Modifier.fillMaxWidth().weight(1f, fill = false))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                insertAction()
                                sendAction()
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            insertAction()
                            inputContent(Modifier.weight(1f))
                            sendAction()
                        }
                    }
                }
            }
        }
    }
}

private val ComposerShape = RoundedCornerShape(24.dp)

/** The input takes a line of its own when the two buttons would leave it too little room. */
internal fun shouldStackCodingComposer(maxWidthDp: Float, fontScale: Float): Boolean =
    maxWidthDp < 360f || fontScale >= 1.3f

@Composable
private fun CodingAttachmentChip(
    attachment: CodingInputAttachment,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    val kindText = when (attachment.kind) {
        CodingAttachmentKind.Plugin -> "插件"
        CodingAttachmentKind.Skill -> "技能"
    }
    val removeLabel = when (attachment.kind) {
        CodingAttachmentKind.Plugin -> "移除插件 ${attachment.displayName}"
        CodingAttachmentKind.Skill -> "移除技能 ${attachment.displayName}"
    }
    AssistChip(
        onClick = onRemove,
        enabled = enabled,
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = removeLabel
            if (enabled) {
                onClick(label = removeLabel) {
                    onRemove()
                    true
                }
            } else {
                disabled()
            }
        },
        label = {
            Text("$kindText ${attachment.displayName}")
        },
        trailingIcon = {
            Text("×")
        },
    )
}
