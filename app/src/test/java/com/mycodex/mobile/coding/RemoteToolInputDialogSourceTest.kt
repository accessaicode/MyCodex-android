package com.mycodex.mobile.coding

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RemoteToolInputDialogSourceTest {
    @Test
    fun dialogUsesSingleFocusableOptionRowsAndLiveStatus() {
        val source = readSource("app", "src", "main", "java", "com", "mycodex", "mobile", "coding", "RemoteToolInputDialog.kt")

        assertTrue(source.contains("clearAndSetSemantics"))
        assertTrue(source.contains("liveRegion = LiveRegionMode.Polite"))
        assertTrue(source.contains("verticalScroll(rememberScrollState())"))
        assertTrue(source.contains("modifier = Modifier.semantics { heading() }"))
        assertTrue(source.contains("onDismissRequest = { onLater?.invoke() }"))
        assertFalse(source.contains("按钮"))
        assertFalse(source.contains("单选按钮"))
        assertFalse(source.contains("title = { Text(request.title) }"))
        assertTrue(source.contains("Text(request.dismissActionLabel)"))
    }

    @Test
    fun dialogShowsTheRequestContextAndOptionDescriptions() {
        val source = readSource("app", "src", "main", "java", "com", "mycodex", "mobile", "coding", "RemoteToolInputDialog.kt")

        assertTrue(source.contains("request.headerText"))
        assertTrue(source.contains("request.detailsText?.let { details -> RemoteRequestDetails(details) }"))
        assertTrue(source.contains("question.header"))
        assertTrue(source.contains("question.description"))
        assertTrue(source.contains("contentDescription = listOfNotNull(option.label, option.description).joinToString(\"，\")"))
        assertTrue(source.contains("option.description?.let"))
    }

    @Test
    fun optionsAreAGroupOfRadioButtonsAndSecretsStayOutOfKeyboardSuggestions() {
        val source = readSource("app", "src", "main", "java", "com", "mycodex", "mobile", "coding", "RemoteToolInputDialog.kt")

        assertTrue(source.contains("Modifier.selectableGroup()"))
        assertTrue(source.contains("role = Role.RadioButton"))
        assertTrue(source.contains("KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)"))
        assertTrue(source.contains("PasswordVisualTransformation()"))
        assertTrue(Regex("keyboardOptions = keyboardOptions").findAll(source).count() == 2)
    }

    private fun readSource(vararg parts: String): String {
        var directory: File? = File(System.getProperty("user.dir") ?: ".")
        while (directory != null) {
            val candidate = parts.fold(directory) { current, part -> File(current, part) }
            if (candidate.exists()) return candidate.readText()
            directory = directory.parentFile
        }
        throw AssertionError("Could not locate source file: ${parts.joinToString(File.separator)}")
    }
}
