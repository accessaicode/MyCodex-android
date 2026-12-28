package com.mycodex.mobile.coding

data class CodingComposerState(
    val text: String,
    val attachmentCount: Int = 0,
    val sending: Boolean = false,
    val generating: Boolean = false,
    val stopping: Boolean = false,
    val connected: Boolean = true,
) {
    val submittedText: String
        get() = text.trim()

    val canSend: Boolean
        get() = (submittedText.isNotEmpty() || attachmentCount > 0) && connected && !sending && !stopping

    val canStop: Boolean
        get() = generating && connected && !sending && !stopping
}
