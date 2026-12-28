package com.mycodex.mobile.coding

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Explicit JSON nulls from the host must read as missing. On Android, org.json's optString returns the text "null"
 * for them (the JVM library used by these tests returns ""), so [AndroidJsonObject] reproduces that behaviour.
 */
class RemoteJsonNullTest {
    @Test
    fun optionalStringTreatsNullsAndBlanksAsMissing() {
        val json = AndroidJsonObject()
            .put("null", JSONObject.NULL)
            .put("literal", "null")
            .put("blank", " \t")
            .put("text", "dotnet build")

        assertNull(json.optionalString("null"))
        // Only JSON null is missing: a host may send the actual text "null" (e.g. as an option value).
        assertEquals("null", json.optionalString("literal"))
        assertNull(json.optionalString("blank"))
        assertNull(json.optionalString("missing"))
        assertEquals("dotnet build", json.optionalString("text"))
        // The behaviour the helper protects against.
        assertEquals("null", json.optString("null"))
    }

    @Test
    fun approvalRequestWithNullTextsUsesItsDefaults() {
        val request = AndroidJsonObject()
            .put("requestId", "approval-1")
            .put("title", JSONObject.NULL)
            .put("questionText", JSONObject.NULL)
            .put("summaryText", JSONObject.NULL)
            .put("detailsText", JSONObject.NULL)
            .put("decisions", JSONArray().put(JSONObject().put("id", "allow_once").put("label", JSONObject.NULL)))
            .toRemoteApprovalRequest()

        assertEquals("审批请求", request.title)
        assertEquals("允许此请求？", request.questionText)
        assertNull(request.summaryText)
        assertNull(request.detailsText)
        assertEquals("允许一次", request.decisions.single().label)
    }

    @Test
    fun approvalSummaryIsShownOnlyWhenItAddsToTheQuestion() {
        fun request(question: String?, summary: String?) = AndroidJsonObject()
            .put("requestId", "approval-1")
            .put("questionText", question ?: JSONObject.NULL)
            .put("summaryText", summary ?: JSONObject.NULL)
            .toRemoteApprovalRequest()

        assertEquals("运行 dotnet build（E:/repo）", request("运行构建？", "运行 dotnet build（E:/repo）").distinctSummaryText)
        // Without a question the summary becomes the question and is not repeated.
        assertNull(request(null, "运行 dotnet build").distinctSummaryText)
        assertNull(request("允许？", " 允许？ ").distinctSummaryText)
    }

    @Test
    fun approvalSummaryIsNotRepeatedWhenTheDetailsAlreadyShowItInFull() {
        fun summaryBeside(summary: String, details: String) = AndroidJsonObject()
            .put("requestId", "approval-1")
            .put("questionText", "运行构建？")
            .put("summaryText", summary)
            .put("detailsText", details)
            .toRemoteApprovalRequest().distinctSummaryText

        // Computers put the summary first in the details.
        assertNull(summaryBeside("审批请求：构建。", "审批请求：构建。\r\n\r\n完整命令：dotnet build"))
        assertNull(summaryBeside("审批请求：构建。\n目标：E:/repo", "审批请求：构建。\r\n目标：E:/repo\r\n原因：检查"))
        // A summary that is only part of a line, or that is not there at all, stays.
        assertEquals("dotnet build", summaryBeside("dotnet build", "完整命令：dotnet build --configuration Release"))
        assertEquals("审批请求：构建。", summaryBeside("审批请求：构建。", "完整命令：dotnet build"))
    }

    @Test
    fun toolInputRequestWithNullTextsUsesItsDefaults() {
        val request = AndroidJsonObject()
            .put("requestId", "input-1")
            .put("title", JSONObject.NULL)
            .put("headerText", JSONObject.NULL)
            .put("detailsText", JSONObject.NULL)
            .put(
                "questions",
                JSONArray().put(
                    JSONObject()
                        .put("id", "q1")
                        .put("question", JSONObject.NULL)
                        .put("header", "数据库")
                        .put("description", JSONObject.NULL)
                        .put(
                            "options",
                            JSONArray()
                                .put(JSONObject().put("label", "PostgreSQL").put("value", JSONObject.NULL).put("description", JSONObject.NULL))
                                .put(JSONObject().put("label", JSONObject.NULL).put("value", "sqlite"))
                                .put(JSONObject().put("label", JSONObject.NULL).put("value", JSONObject.NULL))
                                .put(JSONObject().put("label", "空值").put("value", "null")),
                        ),
                ),
            )
            .toRemoteToolInputRequest()

        assertEquals("计划模式", request.title)
        assertNull(request.headerText)
        assertNull(request.detailsText)
        val question = request.questions.single()
        assertEquals("数据库", question.question)
        assertNull(question.description)
        assertEquals(
            listOf("PostgreSQL" to "PostgreSQL", "sqlite" to "sqlite", "空值" to "null"),
            question.options.map { it.label to it.value },
        )
        assertNull(question.options.first().description)
    }

    @Test
    fun planRequestWithNullTextsUsesItsDefaults() {
        val request = AndroidJsonObject()
            .put("requestId", "plan-1")
            .put("title", JSONObject.NULL)
            .put("questionText", JSONObject.NULL)
            .put("planText", JSONObject.NULL)
            .put("threadId", JSONObject.NULL)
            .put("actions", JSONArray().put(JSONObject().put("id", "execute").put("label", JSONObject.NULL)))
            .toRemotePlanExecutionRequest()

        assertEquals("计划已生成", request.title)
        assertEquals("是否执行计划？", request.questionText)
        assertEquals("", request.planText)
        assertNull(request.threadId)
        assertEquals("执行计划", request.actions.single().label)
    }

    /** org.json as it behaves on Android for top-level values: optString of an explicit null is "null". */
    private class AndroidJsonObject : JSONObject() {
        override fun optString(key: String?): String = optString(key, "")

        override fun optString(key: String?, defaultValue: String?): String =
            if (key != null && has(key) && isNull(key)) "null" else super.optString(key, defaultValue)

        override fun put(key: String?, value: Any?): AndroidJsonObject = apply { super.put(key, value) }
    }
}
