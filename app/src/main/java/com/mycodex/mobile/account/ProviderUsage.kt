package com.mycodex.mobile.account

import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONException
import org.json.JSONObject

data class ProviderUsageItem(
    val planName: String?,
    val remaining: BigDecimal?,
    val used: BigDecimal?,
    val total: BigDecimal?,
    val unit: String?,
    val isValid: Boolean?,
)

data class ProviderUsageSnapshot(
    val status: String,
    val providerName: String?,
    val queriedAtUtc: Instant?,
    val items: List<ProviderUsageItem>,
) {
    fun statusText(): String = when (status) {
        "ready" -> "刷新完成"
        "backend_unsupported" -> "电脑认证后端不支持额度查询，请在电脑认证中心更新。"
        "no_provider" -> "当前配置不是已保存的三方提供商，请检查电脑认证中心。"
        "not_configured" -> "此提供商尚未配置额度查询，请在电脑认证中心设置。"
        "disabled" -> "此提供商未启用额度查询，请在电脑认证中心开启。"
        "provider_changed" -> "查询期间电脑提供商已变化，请刷新重试。"
        "query_timeout" -> "额度查询超时，请稍后刷新重试。"
        else -> "额度查询失败，请检查电脑上的额度查询配置后重试。"
    }

    fun detailLines(zoneId: ZoneId = ZoneId.systemDefault()): List<String> = buildList {
        providerName?.takeIf(String::isNotBlank)?.let { add("提供商：$it") }
        if (status != "ready") {
            add(statusText())
            return@buildList
        }
        if (items.isEmpty()) add("提供商未返回额度信息。")
        items.forEach { item ->
            item.planName?.takeIf(String::isNotBlank)?.let { add("方案：$it") }
            if (item.isValid == false) {
                add("额度状态：不可用")
            } else {
                fun amount(label: String, value: BigDecimal?) {
                    value?.let {
                        val unit = item.unit?.takeIf(String::isNotBlank)?.let { " $it" }.orEmpty()
                        add("$label：${it.stripTrailingZeros().toPlainString()}$unit")
                    }
                }
                amount("剩余额度", item.remaining)
                amount("已用额度", item.used)
                amount("总额度", item.total)
                if (item.remaining == null && item.used == null && item.total == null) add("未提供额度数值。")
            }
        }
        queriedAtUtc?.let {
            add("更新时间：${DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zoneId).format(it)}")
        }
    }
}

internal fun JSONObject.toProviderUsage(): ProviderUsageSnapshot {
    val status = getString("status")
    if (status !in setOf("ready", "backend_unsupported", "no_provider", "not_configured", "disabled",
            "provider_changed", "query_timeout", "query_failed")) throw JSONException("Unknown provider usage status")
    val items = if (status == "ready") getJSONArray("items") else null
    if (items != null && items.length() > 64) throw JSONException("Too many usage items")
    val queriedAt = if (status == "ready") runCatching { Instant.parse(getString("queriedAtUtc")) }
        .getOrElse { throw JSONException("Invalid usage timestamp") } else null
    return ProviderUsageSnapshot(
        status, usageText("providerName", 200), queriedAt,
        List(items?.length() ?: 0) { index ->
            val item = items!!.getJSONObject(index)
            ProviderUsageItem(
                item.usageText("planName", 200), item.usageAmount("remaining"), item.usageAmount("used"),
                item.usageAmount("total"), item.usageText("unit", 40),
                if (!item.has("isValid") || item.isNull("isValid")) null else item.getBoolean("isValid"),
            )
        },
    )
}

private fun JSONObject.usageText(key: String, limit: Int): String? {
    if (!has(key) || isNull(key)) return null
    return getString(key).takeIf { it.length <= limit } ?: throw JSONException("Usage text too long")
}

private fun JSONObject.usageAmount(key: String): BigDecimal? {
    val text = usageText(key, 64) ?: return null
    return text.toBigDecimalOrNull()?.takeIf { it.precision() <= 29 && it.scale() in -28..28 }
        ?: throw JSONException("Invalid usage amount")
}
