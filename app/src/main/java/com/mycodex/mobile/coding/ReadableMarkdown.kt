package com.mycodex.mobile.coding

/** Format only the reading surface. Raw messages remain the source for copy, export and paging. */
internal object ReadableMarkdown {
    private val prefix = Regex("""^([ \t]*)(?:(?:>[ \t]*+)++)?(?:#{1,6}[ \t]+|[-*+][ \t]+)?""")
    // ```command``` on one line is inline code, not the start of a block.
    private val fence = Regex("""^[ \t]*(`{3,}(?!.*`)|~{3,})""")
    private val rule = Regex("""^[ \t]*+(?:-{3,}|_{3,}|\*{3,}|[|][ \t]*+(?::?-{3,}:?|:-+:?|-+:)[ \t]*+[|]|[|]?[ \t]*+(?::?-{3,}:?|:-+:?|-+:)[ \t]*+(?:\|[ \t]*+(?::?-{3,}:?|:-+:?|-+:)[ \t]*+)++\|?)[ \t]*$""")
    // Marks that may be part of the text stay: 2**10, src/**/*.ts, **kwargs, *.swift, __init__.py. So does
    // ~~deleted~~, which would be read as still valid without them.
    private val inline = Regex(listOf(
        """(?<!`)(`++)(.+?)(?<!`)\1(?!`)""",
        """!?\[([^\]]{1,512})\]\([^()\r\n]*+(?:\([^()\r\n]*+\)[^()\r\n]*+)*+\)""",
        """(?<![/\\*])(?!(?<=[0-9A-Za-z)\]])\*++[0-9A-Za-z(])(\*{2,3})(?![\s/\\*，。；：、！？）,;:!?)])((?:`[^`]*+`|[^`]){1,512}?)(?<![\s/\\(（\[\{,、])\4""",
        // Not \w, which has no Chinese letters in the JVM's tests but has them on Android.
        """(?<![\p{L}\p{N}*_/\\])([*_])(?![\s./\\])([^*_]+?)(?<![\s/\\(（,、])\6(?![\p{L}\p{N}*_])""",
        """(\\?\|)""",
    ).joinToString("|"))

    /** Without the marks inside a line; what stands in backticks is kept as it is. */
    private fun unmarked(line: String, table: Boolean = false): String = inline.replace(line) { match ->
        val parts = match.groupValues
        when {
            parts[2].isNotEmpty() -> if (table) parts[2].replace("\\|", "|") else parts[2]
            parts[3].isNotEmpty() -> unmarked(parts[3])
            parts[5].isNotEmpty() -> unmarked(parts[5])
            parts[7].isNotEmpty() -> unmarked(parts[7])
            table -> if (match.value == "|") "，" else "|"
            else -> match.value
        }
    }

    fun display(source: String, assistant: Boolean, enabled: Boolean): String {
        if (!assistant || !enabled || source.isEmpty()) return source
        var marker: String? = null
        var table = false
        var indented = false
        val lines = source.lines()
        return lines.mapIndexedNotNull { index, line ->
            val open = marker
            if (open != null) {
                val trimmed = line.trim()
                if (trimmed.length >= open.length && trimmed.all { it == open.first() }) {
                    marker = null
                    null
                } else line
            } else {
                indented = (line.startsWith("    ") || line.startsWith('\t')) &&
                    (indented || index == 0 || lines[index - 1].isBlank())
                if (indented) return@mapIndexedNotNull line
                val start = fence.find(line)?.groupValues?.get(1)
                if (start != null) {
                    marker = start
                    table = false
                    return@mapIndexedNotNull null
                }
                if (rule.matches(line)) {
                    table = '|' in line
                    return@mapIndexedNotNull null
                }
                val text = line.trim()
                table = '|' in text && (table || text.startsWith('|') && text.endsWith('|') ||
                    lines.getOrNull(index + 1)?.let { '|' in it && rule.matches(it) } == true)
                val body = if (table) text.removePrefix("|").removeSuffix("|").trim() else line
                // In a table, "#", ">" or "-" is what its first cell says.
                unmarked(if (table) body else prefix.replaceFirst(body, "$1"), table)
            }
        }.joinToString("\n").ifBlank { source }
    }
}
