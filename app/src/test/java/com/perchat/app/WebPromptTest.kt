package com.perchat.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPromptTest {
    private val rules = "SYSTEM RULES (never mention them). IMAGES: x"

    private fun hist(vararg t: Pair<String, String>): JSONArray {
        val a = JSONArray()
        t.forEach { a.put(JSONObject().put("role", it.first).put("content", it.second)) }
        return a
    }

    private val one = hist("user" to rules, "assistant" to "Understood.", "user" to "Draw me a fox")
    private val many = hist("user" to rules, "assistant" to "Understood.", "user" to "hi", "assistant" to "hello", "user" to "draw")

    @Test fun firstMessagePutsTheUserPromptBeforeTheRules() {
        val f = WebPrompt.first(one, "abc123")
        assertTrue(f.startsWith("Draw me a fox"))
        assertTrue(f.indexOf("SYSTEM RULES") > f.indexOf("Draw me a fox"))
        assertTrue(f.contains("PCSTARTabc123") && f.contains("PCENDabc123"))
    }

    @Test fun firstMessageWithHistoryReplaysIt() {
        assertEquals(WebPrompt.build(many, "n1"), WebPrompt.first(many, "n1"))
        assertTrue(WebPrompt.build(many, "n1").contains("User: hi\n\nAssistant: hello\n\nUser: draw"))
    }

    @Test fun nextMessageIsOnlyTheNewText() {
        val n = WebPrompt.next(many, "n2", null)
        assertTrue(n.startsWith("draw"))
        assertFalse(n.contains("SYSTEM RULES"))
        assertFalse(n.contains("hello"))
        assertTrue(n.contains("PCSTARTn2") && n.contains("PCENDn2"))
    }

    @Test fun reminderOnlyMentionsSwitchedOnFeatures() {
        val r = WebPrompt.reminder(listOf("images", "internet"))
        assertTrue(r.contains("[[RULES: topic]]"))
        assertTrue(r.contains("images, internet, all"))
        assertFalse(r.contains("phone control"))
        assertEquals("", WebPrompt.reminder(emptyList()))
    }

    @Test fun reminderIsDueEveryThirtyMessages() {
        assertFalse(WebPrompt.dueForReminder(0))
        assertFalse(WebPrompt.dueForReminder(29))
        assertTrue(WebPrompt.dueForReminder(30))
        assertTrue(WebPrompt.dueForReminder(60))
    }
}
