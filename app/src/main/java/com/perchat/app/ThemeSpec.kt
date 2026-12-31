package com.perchat.app

import kotlin.math.pow

/**
 * A theme. Colours are ARGB ints. [bg2] is the bottom of the background gradient, [accent2] the second accent used
 * in gradients, [bubble2] the second colour of the user's bubble, [corner] the roundness (0..28).
 */
data class ThemeDef(
    val id: String, val name: String,
    val bg: Int, val surface: Int, val bubble: Int, val text: Int, val accent: Int,
    val bg2: Int = bg, val accent2: Int = accent, val bubble2: Int = bubble,
    val corner: Int = 20, val font: String = "sans", val pattern: String = "none", val replies: String = "plain"
)

/**
 * The one-line theme format, used for storage, sharing and by the AI:
 * `Name | bg=#101020 | accent=#ff66aa | corner=24 | pattern=stars`
 * Pure Kotlin so it can be unit-tested.
 */
object ThemeSpec {
    val FONTS = listOf("sans", "serif", "mono", "condensed", "light")
    val PATTERNS = listOf("none", "glow", "dots", "grid", "lines", "stars", "waves")
    val REPLIES = listOf("plain", "card")

    fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    fun hex(c: Int) = "#" + (c and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

    fun color(s: String?): Int? {
        var h = (s ?: return null).trim().removePrefix("#")
        if (h.length == 3) h = h.map { "$it$it" }.joinToString("")
        if (h.length != 6 || h.any { Character.digit(it, 16) < 0 }) return null
        return h.toInt(16) or (0xFF shl 24)
    }

    /** t = share of [a] */
    fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a shr shift) and 255) * t + ((b shr shift) and 255) * (1 - t)).toInt().coerceIn(0, 255)
        return rgb(ch(16), ch(8), ch(0))
    }

    private fun luminance(c: Int): Double {
        fun ch(shift: Int): Double {
            val v = ((c shr shift) and 255) / 255.0
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }

    /** WCAG contrast ratio, 1..21 */
    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a); val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    private val WHITE = rgb(255, 255, 255)
    private val BLACK = rgb(0, 0, 0)

    /** Moves [fg] towards white or black until it stands out from [back] by at least [min]. */
    private fun standOut(fg: Int, back: Int, min: Double): Int {
        if (contrast(fg, back) >= min) return fg
        val to = if (contrast(WHITE, back) >= contrast(BLACK, back)) WHITE else BLACK
        for (i in 1..20) {
            val c = mix(to, fg, i / 20f)
            if (contrast(c, back) >= min) return c
        }
        return to
    }

    /** Moves a panel colour towards the background until [text] is readable on it. */
    private fun calm(panel: Int, bg: Int, text: Int): Int {
        for (i in 0..20) {
            val c = mix(bg, panel, i / 20f)
            if (contrast(text, c) >= 4.5) return c
        }
        return bg
    }

    /** Guarantees readable text and visible accents, whatever colours were asked for. */
    fun readable(d: ThemeDef): ThemeDef {
        val text = standOut(d.text, d.bg, 4.5)
        return d.copy(
            text = text,
            bg2 = calm(d.bg2, d.bg, text),
            surface = calm(d.surface, d.bg, text),
            bubble = calm(d.bubble, d.bg, text),
            bubble2 = calm(d.bubble2, d.bg, text),
            accent = standOut(d.accent, d.bg, 3.0),
            accent2 = standOut(d.accent2, d.bg, 2.0)
        )
    }

    fun cleanName(s: String) = s.replace(Regex("""[|\[\]\n\r=*`"]"""), " ").replace(Regex("""\s+"""), " ").trim().take(28)

    fun userId(name: String) = "u:" + cleanName(name).lowercase()

    /** Reads the one-line format. Missing values are derived; returns null when there is neither a background nor an accent. */
    fun parse(code: String, fallbackName: String = "My theme"): ThemeDef? {
        val parts = code.replace('\n', '|').split('|', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val kv = HashMap<String, String>()
        var name = ""
        for (p in parts) {
            val i = p.indexOfFirst { it == '=' || it == ':' }
            if (i < 0) { if (name.isEmpty()) name = p; continue }
            val k = p.substring(0, i).trim().lowercase()
            val v = p.substring(i + 1).trim()
            if (k == "name") name = v else kv[k] = v
        }
        fun c(vararg keys: String) = keys.firstNotNullOfOrNull { color(kv[it]) }
        val bgIn = c("bg", "background")
        val accentIn = c("accent", "primary")
        if (bgIn == null && accentIn == null) return null
        val bg = bgIn ?: rgb(19, 19, 20)
        val accent = accentIn ?: rgb(168, 199, 250)
        val dark = contrast(WHITE, bg) >= contrast(BLACK, bg)
        val text = c("text", "fg") ?: mix(if (dark) WHITE else BLACK, bg, 0.9f)
        val surface = c("surface", "panel") ?: mix(text, bg, 0.06f)
        val bubble = c("bubble", "user") ?: mix(accent, bg, 0.2f)
        fun word(key: String, allowed: List<String>, def: String) =
            kv[key]?.lowercase()?.let { w -> allowed.firstOrNull { it == w } } ?: def
        name = cleanName(name).ifEmpty { fallbackName }
        return readable(
            ThemeDef(
                userId(name), name, bg, surface, bubble, text, accent,
                c("bg2", "gradient") ?: bg, c("accent2", "secondary") ?: accent, c("bubble2", "user2") ?: bubble,
                kv["corner"]?.filter { it.isDigit() }?.toIntOrNull()?.coerceIn(0, 28) ?: 20,
                word("font", FONTS, "sans"), word("pattern", PATTERNS, "none"), word("replies", REPLIES, "plain")
            )
        )
    }

    fun encode(d: ThemeDef) = listOf(
        d.name, "bg=${hex(d.bg)}", "bg2=${hex(d.bg2)}", "surface=${hex(d.surface)}", "bubble=${hex(d.bubble)}",
        "bubble2=${hex(d.bubble2)}", "text=${hex(d.text)}", "accent=${hex(d.accent)}", "accent2=${hex(d.accent2)}",
        "corner=${d.corner}", "font=${d.font}", "pattern=${d.pattern}", "replies=${d.replies}"
    ).joinToString(" | ")

    private val tag = Regex("""\[\[\s*NEWTHEME\s*:\s*(.*?)\]\]""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** Finds a theme in a free-form AI answer: the tag, or failing that the first line with colours in it. */
    fun fromReply(reply: String): ThemeDef? {
        val clean = reply.replace("\\[", "[").replace("\\]", "]").replace("\\_", "_").replace("\\|", "|")
        tag.find(clean)?.let { m -> parse(m.groupValues[1])?.let { return it } }
        val line = clean.lines().firstOrNull { it.contains("bg=", true) && it.contains("#") } ?: return null
        return parse(line.substringAfter("NEWTHEME:").replace("]]", "").trim().trim('`'))
    }

    /** The syntax explanation given to the AI. */
    const val HELP =
        "[[NEWTHEME: Name | bg=#RRGGBB | bg2=#RRGGBB | surface=#RRGGBB | bubble=#RRGGBB | bubble2=#RRGGBB | text=#RRGGBB | accent=#RRGGBB | accent2=#RRGGBB | corner=0-28 | font=sans/serif/mono/condensed/light | pattern=none/glow/dots/grid/lines/stars/waves | replies=plain/card]] " +
        "(all on one line; bg to bg2 is the background gradient, bubble to bubble2 the user's message, surface the menus and input box)"

    fun request(wish: String, base: ThemeDef?): String =
        "You design colour themes for a chat app. " +
            (if (base != null) "Change this existing theme as asked, keeping the rest and its name unless a new one fits better: ${encode(base)}. " else "") +
            "Request: \"${wish.replace('"', '\'').take(400)}\". Be creative and cohesive, pick a short evocative name, and keep text easy to read. " +
            "Answer with exactly one line in this form and nothing else: " + HELP

    // name, then bg bg2 surface bubble bubble2 text accent accent2, corner, font, pattern, replies
    private fun p(line: String): ThemeDef {
        val f = line.split(',')
        val c = f.subList(1, 9).map { color(it)!! }
        return ThemeDef(
            f[0].lowercase().replace(' ', '-'), f[0], c[0], c[2], c[3], c[5], c[6],
            c[1], c[7], c[4], f[9].toInt(), f[10], f[11], f[12]
        )
    }

    val presets: List<ThemeDef> by lazy {
        listOf(
            // dark
            "Dark,131314,131314,1E1F20,2B2C2E,2B2C2E,E3E3E3,A8C7FA,C58AF9,20,sans,none,plain",
            "AMOLED,000000,000000,0D0D0D,1A1A1A,1A1A1A,F2F2F2,FF4757,FF8A65,20,sans,none,plain",
            "Aurora,07121C,0B1F26,10222E,143446,1C2F52,DFF7F2,3EE6B0,7C8CFF,24,sans,glow,card",
            "Nebula,0D0A1F,1A0F30,1A1533,2A2052,3A1F52,ECE7FF,B78CFF,FF7AC6,24,sans,stars,card",
            "Obsidian Gold,0E0D0B,15120C,1B1813,2A251B,33291A,F3EBDD,E5B567,F6DCA4,14,serif,glow,card",
            "Synthwave,150826,2A0B3D,231040,3A1760,56155A,F4E9FF,FF4FD8,35E0FF,18,sans,grid,card",
            "Terminal,020A04,020A04,07160B,0D2413,0D2413,C8FACC,39FF6A,9BFFB5,4,mono,lines,card",
            "Amber CRT,0F0A02,0F0A02,1A1206,2A1D08,2A1D08,FFDDA0,FFB000,FFD566,4,mono,lines,card",
            "Cyberpunk,0B0420,160836,150A33,20104A,3A0F52,BDF4FF,FF2DD1,00E5FF,6,condensed,grid,card",
            "Dracula,282A36,282A36,343746,44475A,4B3F66,F8F8F2,BD93F9,FF79C6,16,sans,none,plain",
            "Nord,2E3440,2B303B,3B4252,434C5E,3F5170,ECEFF4,88C0D0,81A1C1,14,sans,none,plain",
            "Tokyo Night,1A1B26,16161E,24283B,2F3550,3B3563,C0CAF5,7AA2F7,BB9AF7,16,sans,glow,plain",
            "Gruvbox,282828,1D2021,32302F,45403D,504235,EBDBB2,FABD2F,FE8019,8,mono,none,plain",
            "Mocha,1E1E2E,181825,27273A,33334A,463A5E,CDD6F4,CBA6F7,F5C2E7,20,sans,none,plain",
            "Coffee,1F1713,19110D,2B201A,382A22,473121,F1E6DC,D9A066,F0C28C,18,serif,none,plain",
            "Ocean,0A1C2E,062033,102A43,17385A,134A66,D6ECFF,38BDF8,2DD4BF,22,sans,waves,plain",
            "Deep Sea,031416,00262B,0A2427,0E363A,11454A,D5F5F2,2DD4BF,60A5FA,26,sans,waves,card",
            "Forest,0F1C14,0B160F,16291D,1E3827,2A4A27,D8F0DF,4ADE80,A3E635,18,sans,none,plain",
            "Midnight Purple,130F26,130F26,1C1736,272048,322A66,E6E0FF,A78BFA,818CF8,20,sans,glow,plain",
            "Sunset,1F1018,351422,2C1822,3B2230,57262C,FFE3D6,FF8A4C,FF4D8D,24,sans,glow,plain",
            "Crimson Night,170B0D,170B0D,231114,331A1E,4A1C24,FBE4E6,F43F5E,FB923C,14,sans,none,plain",
            "Galaxy,05060F,0F1030,101228,1B1E42,2B1F55,E4E8FF,7DD3FC,C084FC,26,light,stars,card",
            "Lava,140705,2B0C05,22100C,361811,52200F,FFE8DC,FF6B35,FFC53D,16,sans,glow,card",
            "Slate,0F172A,111827,1E293B,334155,1E3A5F,E2E8F0,38BDF8,818CF8,12,sans,none,card",
            "Graphite,1B1B1D,1B1B1D,262628,343437,343437,EDEDED,D4D4D8,A1A1AA,10,sans,none,plain",
            "Citrus,171A12,171A12,24291A,303721,303721,F1F6D8,C5E85B,A3E635,20,sans,none,plain",
            "Rosewood,211418,211418,302026,402B33,402B33,F8E6EB,F08AA5,F0ABFC,20,serif,glow,plain",
            "Glacier,101B25,101B25,192A37,223746,223746,E1F3FF,7DD3FC,A5B4FC,20,sans,glow,plain",
            // light
            "Paper & Ink,F5F1E8,F5F1E8,EAE4D8,DFD7C8,DFD7C8,27241F,A24B35,8A6D3B,12,serif,none,plain",
            "Light,FFFFFF,FFFFFF,F4F4F5,EBEBED,EBEBED,1B1B1F,E60023,FF6B35,20,sans,none,plain",
            "Paper,F7F1E3,F1E8D2,FFF9EC,EADFC4,EADFC4,33291A,9A5B1F,B8860B,8,serif,lines,plain",
            "Snow,F8FAFC,EEF2F7,FFFFFF,E2E8F0,DBEAFE,0F172A,2563EB,7C3AED,18,sans,none,card",
            "Sakura,FFF5F8,FDE4EE,FFFFFF,F8D7E3,F3CBEA,3B1F2B,D63A6A,A855F7,26,sans,dots,card",
            "Lavender,F7F5FF,EDE9FE,FFFFFF,E3DDF7,D9D6FB,1F1B3B,6C4BD6,C026D3,22,sans,glow,plain",
            "Sky,F2F8FF,DDEEFF,FFFFFF,D3E6F9,C7E9FB,0F2238,0B72D1,0EA5A4,22,sans,glow,plain",
            "Mint,F2FBF7,E2F5EC,FFFFFF,CDEBDD,C4EBE4,11302A,0E8F6A,0891B2,22,sans,none,plain",
            "Matcha,F5F6EC,EAEDD8,FDFDF6,DCE0C2,CFE0B8,26301A,5E7D1B,A16207,18,serif,none,plain",
            "Peach,FFF6F0,FFE8DA,FFFFFF,FFDCC8,FFD2D2,40231A,D9531E,DB2777,26,sans,glow,card",
            "Lemonade,FFFDF0,FFF6C9,FFFFFF,FCEFA1,FFE3A8,2F2A0E,8A6A00,EA580C,24,sans,dots,plain",
            "Bubblegum,FFF0FB,E8F4FF,FFFFFF,FFD6F2,D6E4FF,32183B,C0269E,2563EB,28,sans,dots,card",
            "Solarized,FDF6E3,FDF6E3,EEE8D5,E6DFC8,E6DFC8,073642,1F6FB2,2AA198,10,mono,none,plain",
            "Newsprint,F4F4F0,F4F4F0,FFFFFF,E4E4DE,E4E4DE,111111,111111,B91C1C,0,serif,none,card",
            "Blueprint,103A73,0C2E5E,17488A,1F579F,1F579F,EAF4FF,7DE3FF,FFE08A,4,mono,grid,card",
            "Rose Quartz,FBF1F3,F6E1E8,FFFFFF,F1D5DE,E9D5F0,3A2430,B03A6B,7C5CBF,24,light,glow,plain"
        ).map { p(it) }
    }
}
