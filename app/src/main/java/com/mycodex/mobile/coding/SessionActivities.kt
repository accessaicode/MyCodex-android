package com.mycodex.mobile.coding

import org.json.JSONObject

internal class ActivityError(val code: String) : Exception()

private fun JSONObject.text(name: String, limit: Int) =
    (opt(name) as? String)?.takeIf { it.length <= limit } ?: throw ActivityError("invalid_response")

private fun JSONObject.flag(name: String) = opt(name) as? Boolean ?: throw ActivityError("invalid_response")

private fun JSONObject.number(name: String): Long? {
    if (isNull(name)) return null
    return (opt(name) as? Number)?.toString()?.toLongOrNull() ?: throw ActivityError("invalid_response")
}

internal class SessionActivity(json: JSONObject) {
    val id = json.text("id", 32).also { require(it.isNotBlank()) }
    val kind = json.text("kind", 32)
    val status = json.text("status", 32)
    val running = status == "running"
    private val name = when (kind) {
        "command" -> "命令"
        "file" -> "文件更改"
        "search" -> "联网搜索"
        "tool" -> "工具"
        "agent" -> "子代理"
        else -> throw ActivityError("invalid_response")
    }
    val progress = buildList {
        add(when (status) {
            "running" -> "执行中"
            "completed" -> "已完成"
            "failed" -> "失败"
            "stopped" -> "已停止"
            else -> throw ActivityError("invalid_response")
        })
        json.number("elapsedMs")?.let {
            require(it >= 0)
            add(if (it < 1000) "$it 毫秒" else (it / 1000).toString() + " 秒")
        }
        json.number("exitCode")?.let { add("退出码 $it") }
    }.joinToString("，")
    val caption = listOf(name, json.text("label", 160)).filter { it.isNotBlank() }.joinToString("，")
}

internal class SessionActivities(json: JSONObject) {
    val rows = json.getJSONArray("activities").let { items ->
        require(items.length() <= 40)
        List(items.length()) { SessionActivity(items.getJSONObject(it)) }
            .also { rows -> require(rows.distinctBy { it.id }.size == rows.size) }
    }
    val limited = json.flag("limited")
    val historyUnavailable = json.flag("historyUnavailable")
}

internal class CommandActivity(json: JSONObject, id: String, previous: CommandActivity?, loadMore: Boolean = true) {
    val row = SessionActivity(json).also { require(it.id == id && it.kind == "command") }
    val command = json.text("command", 8192)
    val directory = json.text("directory", 2048)
    val cursor: String
    val more: Boolean
    val truncated = json.flag("truncated")
    val available = json.flag("outputAvailable")
    val chunks: List<String>

    // Keep page boundaries out of spoken lines. Bound very long unbroken lines for the text view.
    fun readingBlocks(): List<String> = buildList {
        var tail = ""
        for (chunk in chunks) {
            val text = if (tail.length >= 8192) {
                add(tail)
                if (chunk.startsWith("\r\n")) chunk.substring(2) else chunk.removePrefix("\n")
            } else tail + chunk
            val end = text.lastIndexOf('\n')
            // A line end that arrives alone is no row of its own.
            if (end >= 0) text.substring(0, end).removeSuffix("\r").takeIf { it.isNotEmpty() }?.let(::add)
            tail = text.substring(end + 1)
        }
        if (tail.isNotEmpty()) add(tail)
    }

    init {
        val old = if (json.flag("reset")) null else previous
        val chunk = json.text("output", 4096)
        require(old == null || old.row.id == id)
        val next = json.text("cursor", 64)
        val hasMore = json.flag("more")
        require(next.isNotBlank() && (!hasMore || chunk.isNotEmpty() || old?.more == true && !loadMore && next == old.cursor))
        require(chunk.isEmpty() || next != old?.cursor)
        // While the reader is on a long result, refresh the status without moving the cursor.
        if (old?.more == true && !loadMore) {
            cursor = old.cursor
            more = true
            chunks = old.chunks
        } else {
            cursor = next
            more = hasMore
            val prior = old?.chunks.orEmpty()
            require(prior.sumOf { it.length } + chunk.length <= 65536)
            chunks = if (chunk.isEmpty()) prior else prior + chunk
        }
    }
}
