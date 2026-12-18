package com.perchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyParserTest {
    @Test fun searchTagBecomesToolAndIsRemovedFromText() {
        val r = ReplyParser.parse("Let me check. [[SEARCH: weather in Paris]]")
        assertEquals(listOf("SEARCH" to "weather in Paris"), r.tools)
        assertEquals("Let me check.", r.text)
    }

    @Test fun phoneTagKeepsElementNumber() {
        val r = ReplyParser.parse("[[PHONE: tap | #12]]")
        assertEquals(listOf("PHONE" to "tap | #12"), r.tools)
    }

    @Test fun imageTagReadsSizeAndNegativePrompt() {
        val r = ReplyParser.parse("Here you go [[IMAGE: portrait | a red fox --no text]]")
        assertEquals(1, r.pics.size)
        assertEquals("portrait", r.pics[0].size)
        assertEquals("a red fox", r.pics[0].prompt)
        assertEquals("text", r.pics[0].neg)
    }

    @Test fun titleIsExtracted() {
        val r = ReplyParser.parse("Hello! [[TITLE: Trip to Rome]]")
        assertEquals("Trip to Rome", r.title)
        assertEquals("Hello!", r.text)
    }

    @Test fun unfinishedTagAtTheEndIsStillHandled() {
        val r = ReplyParser.parse("Looking it up [[SEARCH: cats")
        assertEquals(listOf("SEARCH" to "cats"), r.tools)
        assertEquals("Looking it up", r.text)
    }

    @Test fun atMostFourToolsPerReply() {
        val r = ReplyParser.parse((1..6).joinToString(" ") { "[[SEARCH: q$it]]" })
        assertEquals(4, r.tools.size)
    }

    @Test fun actionsAreSeparatedFromTools() {
        val r = ReplyParser.parse("Done [[REMEMBER: likes tea]]")
        assertTrue(r.tools.isEmpty())
        assertEquals(listOf("REMEMBER" to "likes tea"), r.actions)
    }

    @Test fun endTagIsAnActionAndRemovedFromText() {
        val r = ReplyParser.parse("Bye for now! [[END: bye]]")
        assertEquals(listOf("END" to "bye"), r.actions)
        assertEquals("Bye for now!", r.text)
    }

    @Test fun rulesTagIsAToolRequest() {
        val r = ReplyParser.parse("One sec. [[RULES: phone]]")
        assertEquals(listOf("RULES" to "phone"), r.tools)
        assertEquals("One sec.", r.text)
    }
}
