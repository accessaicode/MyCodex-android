package com.mycodex.mobile

import androidx.activity.compose.LocalActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun Modifier.pageTitle(title: String?): Modifier {
    val activity = LocalActivity.current
    val windowTitle = title ?: stringResource(R.string.app_name)
    // Android uses the activity title when focus returns from a separate dialog window.
    SideEffect { if (activity != null && activity.title != windowTitle) activity.title = windowTitle }
    return if (title == null) this else semantics { paneTitle = title }
}

@Composable
internal fun TitledAlertDialog(
    title: String,
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    text: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    showHeading: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = Modifier.semantics { paneTitle = title },
        properties = DialogProperties(windowTitle = title),
        title = if (showHeading) ({ Text(title, Modifier.semantics { heading() }) }) else null,
        text = text,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}
