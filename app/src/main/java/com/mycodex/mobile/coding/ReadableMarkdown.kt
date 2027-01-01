package com.mycodex.mobile.coding

/** Format only the reading surface. Raw messages remain the source for copy, export and paging. */
internal object ReadableMarkdown {
    private val prefix = Regex("""^([ \t]*)(?:(?:>[ \t]*+)++)?(?:#{1,6}[ \t]+|[-*+][ \t]+)?""")
    private val fence = Regex("""^[ \t]*(`{3,}|~{3,})""")
    private val rule = Regex("""^[ \t]*+(?:-{3,}|_{3,}|\*{3,}|[|]?[ \t]*+:?-{3,}:?[ \t]*+(?:\|[ \t]*+:?-{3,}:?[ \t]*+)++\|?)[ \t]*$""")
    private val inline = Regex("""`([^`]+)`|!?\[([^\]]{1,512})\]\([^()\r\n]*+(?:\([^()\r\n]*+\)[^()\r\n]*+)*+\)|(\*\*|~~|(?<!\w)__)(?=\S)(.{1,512}?)(?<!\s)\3|(?<![\w*_])([*_])(?=\S)([^*_]+?)(?<!\s)\5(?![\w*_])|(\|)""")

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
                val plain = prefix.replaceFirst(body, "$1")
                inline.replace(plain) { match ->
                    val parts = match.groupValues
                    when {
                        parts[1].isNotEmpty() -> parts[1]
                        parts[2].isNotEmpty() -> parts[2]
                        parts[4].isNotEmpty() -> parts[4]
                        parts[6].isNotEmpty() -> parts[6]
                        table -> "，"
                        else -> match.value
                    }
                }
            }
        }.joinToString("\n").ifBlank { source }
    }
}
