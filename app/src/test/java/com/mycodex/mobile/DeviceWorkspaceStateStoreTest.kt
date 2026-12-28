package com.mycodex.mobile

import androidx.lifecycle.SavedStateHandle
import com.mycodex.mobile.coding.CodingAttachmentKind
import com.mycodex.mobile.coding.CodingDraftViewModel
import com.mycodex.mobile.coding.CodingInputAttachment
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeviceWorkspaceStateStoreTest {
    @Test fun hostRoundTripRetainsBothModesAndRemoteAttachmentReferencesWithoutCrossingSameSessionIds() {
        val values = mutableMapOf<String, String>()
        val store = DeviceWorkspaceStateStore(values::get) { key, value -> values[key] = value; true }
        val coding = CodingDraftViewModel().apply {
            bindConversation("A:Coding:workspace:same-session")
            text = "coding A"
            readingMessageId = "msg-17"
            readingOffset = 23
            setMessageExpanded("msg-17", true)
            repeat(600) { setMessageExpanded("old-$it", true) }
            setMessageExpanded("msg-18", true)
            setMessageExpanded("msg-18", false)
            attachments = listOf(CodingInputAttachment(CodingAttachmentKind.Skill, "skill", "skill", "Skill", "/home/a/skill"))
            uncertainSend = true
        }
        val office = CodingDraftViewModel().apply { bindConversation("A:Office:workspace:same-session"); text = "office A" }
        store.save("owner", "A", JSONObject().put("coding", coding.snapshot()).put("office", office.snapshot()))
        coding.restore(null)
        coding.bindConversation("B:Coding:workspace:same-session")
        coding.text = "coding B"
        store.save("owner", "B", JSONObject().put("coding", coding.snapshot()))
        val restoredA = requireNotNull(store.load("owner", "A"))
        coding.restore(restoredA.getJSONObject("coding"))
        office.restore(restoredA.getJSONObject("office"))
        assertEquals("msg-17", coding.readingMessageId)
        assertEquals(23, coding.readingOffset)
        assertEquals(200, coding.messageExpansion.size)
        assertEquals(true, coding.messageExpansion["msg-17"])
        assertEquals(false, coding.messageExpansion["msg-18"])
        assertEquals("coding A", coding.text)
        assertEquals("office A", office.text)
        assertEquals("/home/a/skill", coding.attachments.single().path)
        assertTrue(coding.uncertainSend)
        coding.bindConversation("A:Coding:workspace:same-session")
        assertEquals("coding A", coding.text)
        coding.restore(store.load("owner", "B")!!.getJSONObject("coding"))
        assertEquals("coding B", coding.text)
        assertTrue(coding.attachments.isEmpty())
        assertTrue(coding.messageExpansion.isEmpty())
        assertNull(store.load("owner", "unknown"))
    }

    @Test fun pagesAndScrollPositionsRoundTripPerHostWithoutReusingSameSessionIdentity() {
        val values = mutableMapOf<String, String>()
        val store = DeviceWorkspaceStateStore(values::get) { key, value -> values[key] = value; true }
        val navigation = AppNavigationViewModel(SavedStateHandle()).apply {
            selectedRoute = MainTabDestination.Office.route
            activeScreen = AppScreen.OfficeChat.name
            codingSessionId = "same-session"
            codingSessionTitle = "A coding"
            officeSessionId = "same-session"
            officeSessionTitle = "A office"
        }
        store.save("owner", "A", JSONObject().put("navigation", navigation.workspaceSnapshot()).put("codingSessionIndex", 7).put("codingSessionOffset", 23))
        navigation.restoreWorkspace(null)
        navigation.codingSessionId = "same-session"
        navigation.codingSessionTitle = "B coding"
        store.save("owner", "B", JSONObject().put("navigation", navigation.workspaceSnapshot()).put("codingSessionIndex", 2))
        val a = store.load("owner", "A")!!
        navigation.restoreWorkspace(a.getJSONObject("navigation"))
        assertEquals("A coding", navigation.codingSessionTitle)
        assertEquals("A office", navigation.officeSessionTitle)
        assertEquals(AppScreen.OfficeChat.name, navigation.activeScreen)
        assertEquals(7, a.getInt("codingSessionIndex"))
        assertEquals(23, a.getInt("codingSessionOffset"))
        navigation.restoreWorkspace(store.load("owner", "B")!!.getJSONObject("navigation"))
        assertEquals("B coding", navigation.codingSessionTitle)
        assertNull(navigation.officeSessionId)
    }

    @Test fun sameHostAndSessionStaySeparateAcrossAccounts() {
        val values = mutableMapOf<String, String>()
        val store = DeviceWorkspaceStateStore(values::get) { key, value -> values[key] = value; true }
        store.save("first", "shared", JSONObject().put("draft", "private draft"))
        assertNull(store.load("second", "shared"))
        store.saveInBackground("second", "shared", JSONObject().put("draft", "different"))
        assertEquals("private draft", store.load("first", "shared")!!.getString("draft"))
    }

    @Test fun invalidAttachmentSnapshotIsRejectedBeforeSelectionCanCommit() {
        val store = DeviceWorkspaceStateStore({ "{\"coding\":{\"attachments\":[{\"kind\":\"Unknown\"}]}}" }, { _, _ -> error("must not write") })
        try { store.load("owner", "A"); fail("must fail") } catch (_: IllegalArgumentException) {}
    }

    @Test fun rejectedWriteLeavesPreviousHostSnapshotUntouched() {
        val values = mutableMapOf<String, String>()
        var accept = true
        val store = DeviceWorkspaceStateStore(values::get) { key, value -> if (accept) values[key] = value; accept }
        store.save("owner", "A", JSONObject().put("text", "old"))
        accept = false
        try { store.save("owner", "A", JSONObject().put("text", "new")); fail("must fail") } catch (_: IllegalStateException) {}
        assertEquals("old", store.load("owner", "A")!!.getString("text"))
    }

    @Test fun backgroundSaveUsesQueuedWriterAndRoundTrips() {
        val values = mutableMapOf<String, String>()
        val store = DeviceWorkspaceStateStore(
            read = values::get,
            write = { _, _ -> error("must not block") },
            writeInBackground = { key, value -> values[key] = value },
        )
        store.saveInBackground("owner", "A", JSONObject().put("text", "typed"))
        assertEquals("typed", store.load("owner", "A")!!.getString("text"))
    }

    @Test fun malformedPersistedDataIsReportedAndNeverReplacedWithDefaults() {
        val store = DeviceWorkspaceStateStore({ "not-json" }, { _, _ -> error("must not write") })
        try { store.load("owner", "A"); fail("must fail") } catch (_: org.json.JSONException) {}
    }

    @Test fun nestedNoticeCannotDiscardItsOnlyDraftBackup() {
        val values = mutableMapOf<String, String>()
        val store = DeviceWorkspaceStateStore(values::get) { key, value -> values[key] = value; true }
        val first = CodingDraftViewModel().apply { text = "A1" }
        val original = JSONObject().put("coding", first.snapshot()).put("office", CodingDraftViewModel().snapshot())
        store.saveNoticeDrafts("account", original)
        store.save("account", "A", original)
        assertTrue(store.hasSavedNoticeDrafts("account", "A"))
        first.text = "A2"
        store.save("account", "A", JSONObject(original.toString()).put("coding", first.snapshot()))
        assertFalse(store.hasSavedNoticeDrafts("account", "A"))
    }

    @Test fun noticeReturnRestoresTheOriginalDraftAndReadingAnchorUnlessStillInThatConversation() {
        val draft = CodingDraftViewModel().apply {
            bindConversation("host:Coding:ws:A")
            text = "unsent"
            readingMessageId = "before-notice"
            readingOffset = 17
        }
        val original = draft.snapshot()
        draft.text = "edited while viewing this conversation"
        restoreNoticeDraft(draft, original, sameHost = true)
        assertEquals("edited while viewing this conversation", draft.text)
        draft.bindConversation("host:Coding:ws:B")
        draft.text = "different chat"
        restoreNoticeDraft(draft, original, sameHost = true)
        assertEquals("unsent", draft.text)
        assertEquals("before-notice", draft.readingMessageId)
        assertEquals(17, draft.readingOffset)
        draft.text = "other host"
        restoreNoticeDraft(draft, original, sameHost = false)
        assertEquals("unsent", draft.text)
    }

    /**
     * On target A the user was in coding chat X (office chat Z1); a notice opened coding chat Y on A; then the user
     * switched elsewhere. [noticeOffice] optionally moves office to another conversation with that text.
     */
    private class SameHostNotice(
        originText: String,
        noticeText: String,
        originOffice: String = "",
        noticeOffice: String? = null,
        noticeAttachments: Boolean = false,
        uncertain: Boolean = false,
    ) {
        val values = mutableMapOf<String, String>()
        val store = DeviceWorkspaceStateStore(values::get) { key, value -> values[key] = value; true }
        val navigation = AppNavigationViewModel(SavedStateHandle()).apply {
            activeScreen = AppScreen.CodingChat.name
            codingSessionId = "X"
            codingSessionTitle = "Origin chat"
            officeSessionId = "Z1"
        }
        val route: JSONObject = navigation.workspaceSnapshot().put("noticeAccount", "account")

        init {
            val coding = CodingDraftViewModel().apply { bindConversation("A:Coding:ws:X"); text = originText }
            val office = CodingDraftViewModel().apply { bindConversation("A:Office:ws:Z1"); text = originOffice; readingMessageId = "z1-anchor" }
            store.saveNoticeDrafts("account", JSONObject().put("coding", coding.snapshot()).put("office", office.snapshot()))
            coding.bindConversation("A:Coding:ws:Y")
            coding.text = noticeText
            if (noticeAttachments) coding.attachments = listOf(CodingInputAttachment(CodingAttachmentKind.Skill, "skill", "skill", "Skill", "/s"))
            coding.uncertainSend = uncertain
            navigation.codingSessionId = "Y"
            if (noticeOffice != null) {
                office.bindConversation("A:Office:ws:Z2")
                office.text = noticeOffice
                navigation.officeSessionId = "Z2"
                navigation.activeScreen = AppScreen.OfficeChat.name
            }
            // What the switch's own save writes into A's record before the notice context is ended.
            store.save("account", "A", JSONObject().put("coding", coding.snapshot()).put("office", office.snapshot())
                .put("navigation", navigation.workspaceSnapshot()).put("codingSessionIndex", 4))
        }

        fun merge(): NoticeOriginMerge = mergeNoticeOrigin(store.load("account", "A"), store.noticeDrafts("account")!!, route)
        fun applied(): JSONObject = merge().record?.also { store.save("account", "A", it) } ?: store.load("account", "A")!!
        fun draft(record: JSONObject, mode: String) = CodingDraftViewModel().apply { restore(record.getJSONObject(mode)) }
    }

    @Test fun aReplyTypedInTheNoticeIsKeptWhenThereWasNothingToRestore() {
        val notice = SameHostNotice(originText = "", noticeText = "reply to Y")
        assertEquals(NoticeOriginMerge(null, emptyList()), notice.merge())
        // Nothing is written: A keeps chat Y and the reply, exactly as the switch saved them.
        val record = notice.applied()
        assertEquals("reply to Y", notice.draft(record, "coding").text)
        assertEquals("Y", record.getJSONObject("navigation").getString("codingSessionId"))
    }

    @Test fun thePreNoticeDraftAndPageComeBackWhenNothingWasTypedInTheNotice() {
        val notice = SameHostNotice(originText = "origin draft", noticeText = "   ")
        assertTrue(notice.merge().droppedModes.isEmpty())
        val record = notice.applied()
        val coding = notice.draft(record, "coding")
        assertEquals("origin draft", coding.text)
        assertEquals(4, record.getInt("codingSessionIndex"))
        assertFalse(record.getJSONObject("navigation").has("noticeAccount"))
        notice.navigation.restoreWorkspace(record.getJSONObject("navigation"))
        assertEquals("X", notice.navigation.codingSessionId)
        assertEquals(AppScreen.CodingChat.name, notice.navigation.activeScreen)
        // Opening the origin chat again keeps the restored draft.
        coding.bindConversation("A:Coding:ws:X")
        assertEquals("origin draft", coding.text)
    }

    @Test fun eachModeIsDecidedOnItsOwn() {
        // Coding: only the pre-notice draft has content. Office: only the notice-era draft (another conversation) has.
        val notice = SameHostNotice(originText = "a", noticeText = "", noticeOffice = "b")
        val merge = notice.merge()
        assertTrue("no mode had content on both sides", merge.droppedModes.isEmpty())
        val record = notice.applied()
        assertEquals("a", notice.draft(record, "coding").text)
        assertEquals("b", notice.draft(record, "office").text)
        val navigation = record.getJSONObject("navigation")
        // The notice-era page with its office reply stays; coding points at X again so its restored draft survives.
        assertEquals(AppScreen.OfficeChat.name, navigation.getString("activeScreen"))
        assertEquals("Z2", navigation.getString("officeSessionId"))
        assertEquals("X", navigation.getString("codingSessionId"))
        val coding = notice.draft(record, "coding")
        coding.bindConversation("A:Coding:ws:X")
        assertEquals("a", coding.text)
    }

    @Test fun onlyAModeWithContentOnBothSidesIsReported() {
        assertEquals(listOf("coding"), SameHostNotice("origin draft", "reply to Y").merge().droppedModes)
        // Attachments and an unconfirmed send are content too, even without text.
        assertEquals(listOf("coding"), SameHostNotice("origin draft", "", noticeAttachments = true).merge().droppedModes)
        assertEquals(listOf("coding"), SameHostNotice("origin draft", "", uncertain = true).merge().droppedModes)
        val both = SameHostNotice("a", "reply", originOffice = "o", noticeOffice = "p")
        assertEquals(listOf("coding", "office"), both.merge().droppedModes)
        assertNull("nothing to restore", both.merge().record)
        // Coding conflicts, office is restored: the notice-era page stays, office goes back to Z1 with its draft.
        val mixed = SameHostNotice("a", "reply", originOffice = "o", noticeOffice = "")
        assertEquals(listOf("coding"), mixed.merge().droppedModes)
        val record = mixed.applied()
        assertEquals("reply", mixed.draft(record, "coding").text)
        assertEquals("o", mixed.draft(record, "office").text)
        assertEquals("Z1", record.getJSONObject("navigation").getString("officeSessionId"))
        assertEquals("Y", record.getJSONObject("navigation").getString("codingSessionId"))
    }

    @Test fun backLikeRestoreAlsoBringsBackAnEmptyModesReadingPosition() {
        // Coding restored, nothing kept from the notice era: office (moved, empty on both sides) returns to Z1's anchor.
        val notice = SameHostNotice(originText = "a", noticeText = "", noticeOffice = "")
        val record = notice.applied()
        assertEquals("z1-anchor", notice.draft(record, "office").readingMessageId)
        assertEquals("Z1", record.getJSONObject("navigation").getString("officeSessionId"))
        assertEquals(AppScreen.CodingChat.name, record.getJSONObject("navigation").getString("activeScreen"))
    }

    @Test fun unresolvedSendsSurviveWhicheverDraftIsKept() {
        val route = JSONObject().put("activeScreen", AppScreen.Main.name)
        // Before the notice: chat X has an unresolved send. During it: chat Y, another chat's send parked.
        val original = CodingDraftViewModel().apply { bindConversation("A:Coding:ws:X"); beginSubmission("继续", emptyList()) }.snapshot()
        val parkedDuring = CodingDraftViewModel().apply {
            bindConversation("A:Coding:ws:W"); beginSubmission("在 W 里", emptyList()); bindConversation("A:Coding:ws:Y")
        }.snapshot()
        assertEquals(1, parkedDuring.getJSONArray("parkedSubmissions").length())

        // Nothing typed during the notice: X comes back, and W's parked send is kept with it.
        val restored = mergeNoticeOrigin(JSONObject().put("coding", parkedDuring), JSONObject().put("coding", original), route).record!!
        val restoredDraft = restored.getJSONObject("coding")
        assertEquals(original.getJSONObject("submission").getString("operationId"),
            restoredDraft.getJSONObject("submission").getString("operationId"))
        assertEquals(listOf("A:Coding:W"), parkedConversations(restoredDraft))

        // Content on both sides: the notice-era draft stays, X's send is parked under X instead of being lost.
        val typedDuring = CodingDraftViewModel().apply { restore(parkedDuring); text = "reply to Y" }.snapshot()
        val merge = mergeNoticeOrigin(JSONObject().put("coding", typedDuring), JSONObject().put("coding", original), route)
        assertEquals(listOf("coding"), merge.droppedModes)
        val kept = merge.record!!.getJSONObject("coding")
        assertEquals("reply to Y", kept.getString("text"))
        assertEquals(setOf("A:Coding:W", "A:Coding:X"), parkedConversations(kept).toSet())
        // Returning to X offers the same operation again.
        val back = CodingDraftViewModel().apply { restore(kept); clearComposer(); bindConversation("A:Coding:ws:X") }
        assertEquals("继续", back.text)
        assertEquals(original.getJSONObject("submission").getString("operationId"), back.submission?.operationId)
    }

    private fun parkedConversations(draft: JSONObject): List<String> = draft.getJSONArray("parkedSubmissions").let { list ->
        (0 until list.length()).map { list.getJSONObject(it).getString("sessionKey") }
    }

    // Regression probes from the closing review: parked sends stay consistent through notice merges and Back.

    @Test fun aRestoredDraftsOwnSendIsNotAlsoParkedAndDoesNotComeBackAfterItIsAccepted() {
        val route = JSONObject().put("activeScreen", AppScreen.CodingChat.name).put("codingSessionId", "X")
        // Before the notice: chat X with an unresolved send.
        val live = CodingDraftViewModel().apply { bindConversation("A:Coding:ws:X"); beginSubmission("继续", emptyList()) }
        val backup = live.snapshot()
        val op = backup.getJSONObject("submission").getString("operationId")
        // A same-computer notice opens chat Y: the live draft parks X's send; nothing is typed in Y.
        live.bindConversation("A:Coding:ws:Y")
        val merge = mergeNoticeOrigin(JSONObject().put("coding", live.snapshot()), JSONObject().put("coding", backup), route)
        val coding = merge.record!!.getJSONObject("coding")
        assertEquals(0, coding.getJSONArray("parkedSubmissions").length())

        val draft = CodingDraftViewModel().apply { restore(coding) }
        draft.bindConversation("A:Coding:ws:X")
        assertEquals(op, draft.submission?.operationId)
        draft.clearAccepted("继续", emptyList())
        assertNull(draft.submission)
        draft.bindConversation("A:Coding:ws:Z")
        draft.bindConversation("A:Coding:ws:X")
        assertNull("ghost of an accepted send came back", draft.submission)
        assertFalse(draft.uncertainSend)
        assertEquals("", draft.text)
    }

    @Test fun aConfirmedSendLeavesNoParkedCopyBehind() {
        val route = JSONObject().put("activeScreen", AppScreen.CodingChat.name).put("codingSessionId", "X")
        val live = CodingDraftViewModel().apply { bindConversation("A:Coding:ws:X"); beginSubmission("继续", emptyList()) }
        val backup = live.snapshot()
        val op = backup.getJSONObject("submission").getString("operationId")
        live.bindConversation("A:Coding:ws:Y")
        val merge = mergeNoticeOrigin(JSONObject().put("coding", live.snapshot()), JSONObject().put("coding", backup), route)
        val draft = CodingDraftViewModel().apply { restore(merge.record!!.getJSONObject("coding")) }
        draft.bindConversation("A:Coding:ws:X")
        draft.confirmSubmission(op, "继续", emptyList())
        draft.bindConversation("A:Coding:ws:Z")
        draft.bindConversation("A:Coding:ws:X")
        assertNull("ghost of a confirmed send came back", draft.submission)
    }

    @Test fun anOldSaveWithACopyOfTheOwnSendIsCleanedWhenRestored() {
        // What the merge wrote before this fix: X's send both as the draft's own and parked under X.
        val live = CodingDraftViewModel().apply { bindConversation("A:Coding:ws:X"); beginSubmission("继续", emptyList()) }
        val own = live.snapshot()
        val stale = JSONObject(own.toString()).put("parkedSubmissions", JSONArray().put(
            JSONObject(own.getJSONObject("submission").toString()).put("conversation", "A:Coding:ws:X")))
        val draft = CodingDraftViewModel().apply { restore(stale) }
        assertEquals(0, draft.snapshot().getJSONArray("parkedSubmissions").length())
        draft.rejectSubmission(draft.submission!!.operationId)
        draft.bindConversation("A:Coding:ws:Z")
        draft.bindConversation("A:Coding:ws:X")
        assertNull(draft.submission)
    }

    @Test fun backFromASameComputerNoticeKeepsASendLeftUnresolvedThere() {
        val live = CodingDraftViewModel().apply { bindConversation("A:Coding:ws:X"); text = "origin" }
        val backup = live.snapshot()
        // The notice opens chat Y; the user sends there and the result is unknown.
        live.bindConversation("A:Coding:ws:Y")
        live.text = "fix it"
        val sent = live.beginSubmission("fix it", emptyList())
        restoreNoticeDraft(live, backup, sameHost = true)
        assertEquals("origin", live.text)
        assertNull(live.submission)

        live.bindConversation("A:Coding:ws:Y")
        assertEquals("unresolved send of Y kept", sent.operationId, live.submission?.operationId)
        assertEquals("fix it", live.text)
        assertTrue(live.uncertainSend)
    }

    @Test fun backFromAnotherComputersNoticeRestoresTheOriginAsSaved() {
        val live = CodingDraftViewModel().apply { bindConversation("A:Coding:ws:X"); text = "origin" }
        val backup = live.snapshot()
        live.bindConversation("B:Coding:ws:Y")
        live.beginSubmission("on B", emptyList())
        restoreNoticeDraft(live, backup, sameHost = false)
        assertEquals(0, live.snapshot().getJSONArray("parkedSubmissions").length())
    }

    @Test fun aDraftStillBoundToTheOriginalConversationNeverConflicts() {
        val original = CodingDraftViewModel().apply { bindConversation("A:Coding:ws:X"); text = "before" }.snapshot()
        val continued = CodingDraftViewModel().apply { bindConversation("A:Coding:ws:X"); text = "edited later" }.snapshot()
        val route = JSONObject().put("activeScreen", AppScreen.Main.name)
        assertEquals(NoticeOriginMerge(null, emptyList()),
            mergeNoticeOrigin(JSONObject().put("coding", continued), JSONObject().put("coding", original), route))
        // The origin has no saved workspace yet: the pre-notice draft and page are written.
        val fresh = mergeNoticeOrigin(null, JSONObject().put("coding", original), route).record!!
        assertEquals("before", fresh.getJSONObject("coding").getString("text"))
        assertEquals(AppScreen.Main.name, fresh.getJSONObject("navigation").getString("activeScreen"))
        assertFalse(draftHasContent(CodingDraftViewModel().snapshot()))
        assertFalse(draftHasContent(null))
        val sending = CodingDraftViewModel().apply { beginSubmission("sent", emptyList()); rejectSubmission(submission!!.operationId) }
        assertFalse(draftHasContent(sending.snapshot()))
        assertTrue(draftHasContent(CodingDraftViewModel().apply { beginSubmission("sent", emptyList()) }.snapshot()))
    }

    @Test fun deletedAccountKeysCoverItsWorkspacesAndNoticeBackupOnly() {
        val values = mutableMapOf<String, String>()
        val store = DeviceWorkspaceStateStore(values::get) { key, value -> values[key] = value; true }
        store.save("gone", "A", JSONObject().put("draft", "a"))
        store.save("gone", "B", JSONObject().put("draft", "b"))
        store.saveNoticeDrafts("gone", JSONObject().put("coding", JSONObject()))
        store.save("gone-2", "A", JSONObject().put("draft", "other account"))
        store.saveNoticeDrafts("other", JSONObject())
        store.save("other", "A", JSONObject().put("draft", "kept"))
        values["account_scoped"] = "true"

        DeviceWorkspaceStateStore.accountKeys(values.keys.toList(), "gone").forEach { values.remove(it) }

        assertNull(store.load("gone", "A"))
        assertNull(store.load("gone", "B"))
        assertNull(store.noticeDrafts("gone"))
        assertEquals("other account", store.load("gone-2", "A")!!.getString("draft"))
        assertEquals("kept", store.load("other", "A")!!.getString("draft"))
        assertNotNull(store.noticeDrafts("other"))
        assertTrue(values.containsKey("account_scoped"))
    }
}
