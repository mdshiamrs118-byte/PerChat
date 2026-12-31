package com.perchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeSpecTest {
    @Test fun presetsAreUniqueAndReadable() {
        val all = ThemeSpec.presets
        assertEquals(all.size, all.map { it.id }.toSet().size)
        all.forEach { t ->
            listOf(t.bg, t.bg2, t.surface, t.bubble, t.bubble2).forEach {
                assertTrue("${t.name}: text on ${ThemeSpec.hex(it)}", ThemeSpec.contrast(t.text, it) >= 4.5)
            }
            assertTrue("${t.name}: accent", ThemeSpec.contrast(t.accent, t.bg) >= 3.0)
        }
    }

    @Test fun encodeAndParseKeepEverything() {
        ThemeSpec.presets.forEach { t ->
            val back = ThemeSpec.parse(ThemeSpec.encode(t))!!
            assertEquals(ThemeSpec.encode(t), ThemeSpec.encode(back))
        }
    }

    @Test fun unreadableColoursAreFixed() {
        val t = ThemeSpec.parse("Bad | bg=#101010 | text=#111111 | accent=#121212 | bubble=#FFFFFF")!!
        assertTrue(ThemeSpec.contrast(t.text, t.bg) >= 4.5)
        assertTrue(ThemeSpec.contrast(t.text, t.bubble) >= 4.5)
        assertTrue(ThemeSpec.contrast(t.accent, t.bg) >= 3.0)
    }

    @Test fun missingValuesAreDerivedAndOddOnesIgnored() {
        val t = ThemeSpec.parse("Neon | accent=#f0c | corner=99 | font=comic | pattern=Stars")!!
        assertEquals("Neon", t.name)
        assertEquals("u:neon", t.id)
        assertEquals(28, t.corner)
        assertEquals("sans", t.font)
        assertEquals("stars", t.pattern)
    }

    @Test fun textWithoutColoursIsNotATheme() {
        assertNull(ThemeSpec.parse("make it pretty"))
        assertNull(ThemeSpec.parse(ThemeSpec.HELP.removePrefix("[[NEWTHEME:").substringBefore("]]")))
    }

    @Test fun themeIsFoundInAChattyAnswer() {
        assertNotNull(ThemeSpec.fromReply("Sure!\n[[NEWTHEME: Dusk | bg=#201020\n| accent=#ff8844]]\nEnjoy."))
        assertNotNull(ThemeSpec.fromReply("```\nDusk | bg=#201020 | accent=#ff8844\n```"))
        assertNull(ThemeSpec.fromReply("I can't do that."))
    }

    @Test fun newThemeTagIsAnActionAndKeepsWrappedLines() {
        val r = ReplyParser.parse("Here. [[NEWTHEME: Dusk | bg=#201020\n| accent=#ff8844]]")
        assertEquals("Here.", r.text)
        assertEquals("NEWTHEME", r.actions.single().first)
        assertNotNull(ThemeSpec.parse(r.actions.single().second))
    }
}
