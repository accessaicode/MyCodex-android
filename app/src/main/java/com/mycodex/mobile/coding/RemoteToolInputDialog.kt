package com.mycodex.mobile.coding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.mycodex.mobile.TitledAlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun RemoteToolInputDialog(
    state: RemoteToolInputUiState,
    onAnswerChanged: (String, List<String>) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    onLater: (() -> Unit)? = null,
) {
    val request = state.activeRequest ?: return
    TitledAlertDialog(
        title = request.title, showHeading = false,
        onDismissRequest = { onLater?.invoke() },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                // What the tool is asking about comes before the questions, as on the computer.
                request.headerText?.takeUnless { it.trim() == request.title.trim() }?.let { header -> Text(header) }
                request.detailsText?.let { details -> RemoteRequestDetails(details) }
                request.questions.forEach { question ->
                    RemoteToolInputQuestionEditor(
                        question = question,
                        values = state.answers[question.id].orEmpty(),
                        enabled = !state.submitting && !state.canceling,
                        onAnswerChanged = { values -> onAnswerChanged(question.id, values) },
                    )
                }
                state.statusText?.takeIf { it.isNotBlank() }?.let { statusText ->
                    Text(
                        text = statusText,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = { RemoteRequestActions {
            onLater?.let { later -> TextButton(onClick = later) { Text("稍后处理") } }
            OutlinedButton(onClick = onCancel, enabled = !state.submitting && !state.canceling) {
                Text(request.dismissActionLabel)
            }
            Button(onClick = onSubmit, enabled = !state.submitting && !state.canceling) {
                Text("确定")
            }
        } },
    )
}

@Composable
private fun RemoteToolInputQuestionEditor(
    question: RemoteToolInputQuestion,
    values: List<String>,
    enabled: Boolean,
    onAnswerChanged: (List<String>) -> Unit,
) {
    val selectedValue = values.firstOrNull().orEmpty()
    // Secret answers stay off the screen, out of keyboard suggestions and out of the keyboard's learned words.
    val visualTransformation = if (question.isSecret) PasswordVisualTransformation() else VisualTransformation.None
    val keyboardOptions = if (question.isSecret) {
        KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
    } else {
        KeyboardOptions.Default
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        question.header?.takeUnless { it.trim() == question.question.trim() }?.let { header ->
            Text(header, style = MaterialTheme.typography.labelLarge)
        }
        Text(
            text = question.question,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        question.description?.let { description -> Text(description, style = MaterialTheme.typography.bodyMedium) }

        if (question.options.isNotEmpty()) {
            val options = if (question.isOther) {
                question.options + RemoteToolInputOption("其他", "__other__", null)
            } else {
                question.options
            }

            Column(modifier = Modifier.selectableGroup()) {
                options.forEach { option ->
                    val selected = selectedValue == option.value
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selected,
                                enabled = enabled,
                                role = Role.RadioButton,
                                onClick = { onAnswerChanged(listOf(option.value)) },
                            )
                            .semantics { contentDescription = listOfNotNull(option.label, option.description).joinToString("，") }
                            .heightIn(min = 48.dp)
                            .padding(vertical = 6.dp),
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = null,
                            enabled = enabled,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                        Column(modifier = Modifier.clearAndSetSemantics {}) {
                            Text(option.label)
                            option.description?.let { description ->
                                Text(description, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            if (question.isOther && selectedValue == "__other__") {
                OutlinedTextField(
                    value = values.getOrNull(1).orEmpty(),
                    onValueChange = { onAnswerChanged(listOf("__other__", it)) },
                    enabled = enabled,
                    label = { Text("其他") },
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = visualTransformation,
                    keyboardOptions = keyboardOptions,
                )
            }
        } else {
            OutlinedTextField(
                value = selectedValue,
                onValueChange = { onAnswerChanged(listOf(it)) },
                enabled = enabled,
                label = { Text(question.question) },
                modifier = Modifier.fillMaxWidth(),
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
            )
        }
    }
}
