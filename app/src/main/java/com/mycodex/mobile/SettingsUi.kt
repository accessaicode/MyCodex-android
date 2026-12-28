package com.mycodex.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun AppSettingsHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .padding(top = 8.dp)
            .semantics { heading() },
    )
}

@Composable
internal fun AppSettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(content = content)
    }
}

@Composable
internal fun AppSettingsGroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/** One row of a group whose rows are separate items of a lazy list; only the outer corners are rounded. */
@Composable
internal fun AppSettingsGroupItem(first: Boolean, last: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.medium
    val square = CornerSize(0.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = shape.copy(
            topStart = if (first) shape.topStart else square,
            topEnd = if (first) shape.topEnd else square,
            bottomStart = if (last) shape.bottomStart else square,
            bottomEnd = if (last) shape.bottomEnd else square,
        ),
    ) {
        Column {
            content()
            if (!last) AppSettingsGroupDivider()
        }
    }
}

/** A group of text and buttons, as opposed to the full-width rows of [AppSettingsGroup]. */
@Composable
internal fun AppCard(content: @Composable ColumnScope.() -> Unit) {
    AppSettingsGroup {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/** A setting that is on or off. The whole row is the switch, so TalkBack reads its title and state in one stop. */
@Composable
internal fun AppSwitchRow(
    title: String,
    checked: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    detail: String = "",
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = if (detail.isEmpty()) null else ({ Text(detail) }),
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                modifier = Modifier.clearAndSetSemantics {},
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    )
}

/** A second choice beside a filled button: the same blue, much weaker. */
@Composable
internal fun secondaryButtonColors(): ButtonColors = ButtonDefaults.filledTonalButtonColors(
    containerColor = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
)

/** Refuses or removes something, beside a filled button. Its edge is red like its text, so it still reads as a button. */
@Composable
internal fun DestructiveOutlinedButton(onClick: () -> Unit, enabled: Boolean, content: @Composable RowScope.() -> Unit) = OutlinedButton(
    onClick = onClick,
    enabled = enabled,
    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
    border = if (enabled) BorderStroke(1.dp, MaterialTheme.colorScheme.error) else ButtonDefaults.outlinedButtonBorder(enabled = false),
    content = content,
)

/** Text buttons that remove something for good. */
@Composable
internal fun destructiveTextButtonColors(): ButtonColors =
    ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)

/**
 * Makes a whole row one checkbox. Compose names the state of a switch or a radio button for a screen reader, but only
 * marks a checkbox as checked, which some screen readers do not read; so the state is given in words here.
 */
internal fun Modifier.checkboxRow(checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit): Modifier =
    semantics { stateDescription = if (checked) "已选中" else "未选中" }
        .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
