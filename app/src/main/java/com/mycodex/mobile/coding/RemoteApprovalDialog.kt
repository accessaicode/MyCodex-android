package com.mycodex.mobile.coding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mycodex.mobile.DestructiveOutlinedButton
import com.mycodex.mobile.TitledAlertDialog
import com.mycodex.mobile.secondaryButtonColors

@Composable
fun RemoteApprovalDialog(
    state: RemoteApprovalUiState,
    onDecision: (RemoteApprovalDecision) -> Unit,
    onLater: (() -> Unit)? = null,
) {
    val request = state.activeRequest ?: return
    TitledAlertDialog(
        onDismissRequest = { onLater?.invoke() },
        title = request.title,
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(request.questionText)
                // The question often leaves out what runs: the command, folder, reason and permissions are in the
                // summary and details, so both are shown and can be selected and copied.
                request.distinctSummaryText?.let { summary -> SelectionContainer { Text(summary) } }
                request.detailsText?.let { details -> RemoteRequestDetails(details) }
                if (request.decisions.isEmpty()) {
                    Text(RemoteNoActionsText)
                }
                if (!state.statusText.isNullOrBlank()) {
                    Text(
                        text = state.statusText,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = { RemoteRequestActions {
            onLater?.let { later -> TextButton(onClick = later) { Text("稍后处理") } }
            request.decisions
                .firstOrNull { it.decision == RemoteApprovalDecision.Decline }
                ?.let { option ->
                    DestructiveOutlinedButton(
                        onClick = { onDecision(RemoteApprovalDecision.Decline) },
                        enabled = option.enabled && !state.submitting,
                    ) {
                        Text(option.label)
                    }
                }
            request.decisions
                .filter { it.decision != RemoteApprovalDecision.Decline }
                .forEach { option ->
                    val decide = { onDecision(option.decision) }
                    val enabled = option.enabled && !state.submitting
                    // Only the narrowest approval is the main button; a wider one must not look like the default.
                    if (option.decision == RemoteApprovalDecision.AllowOnce) Button(decide, enabled = enabled) { Text(option.label) }
                    else FilledTonalButton(decide, enabled = enabled, colors = secondaryButtonColors()) { Text(option.label) }
                }
        } },
    )
}

/**
 * The buttons that answer a request, in the order they are read out. The dialog's own two button slots would put the
 * second slot above the first as soon as the buttons need more than one line.
 */
@Composable
internal fun RemoteRequestActions(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/** Shown when the computer offers no way to answer a request from the phone. */
internal const val RemoteNoActionsText = "电脑没有提供可在手机上选择的操作。请在电脑上处理，或更新 Windows 版 MyCodex 后重新打开。"

/** The full text of a request, such as its command: set apart from the question, fixed-width and selectable for copying. */
@Composable
internal fun RemoteRequestDetails(text: String, title: String = "详细信息") {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.semantics { heading() },
        )
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        ) {
            SelectionContainer {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}
