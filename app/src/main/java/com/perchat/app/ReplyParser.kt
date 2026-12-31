package com.perchat.app

/** Splits an AI reply into visible text, images, title, and [[TAG: ...]] tool calls / actions. Pure Kotlin so it can be unit-tested. */
class Parsed(val text: String, val pics: List<Pic>, val title: String?, val tools: List<Pair<String, String>> = emptyList(), val actions: List<Pair<String, String>> = emptyList(), val files: List<FileOp> = emptyList())

object ReplyParser {
    val tagRe = Regex("""\[\[\s*(IMAGE|TITLE|SEARCH|READ|RUN|RECALL|SCREEN|PHONE|PLAY|REMEMBER|NEWTHEME|THEME|TEXTSIZE|OPEN|TIMER|ALARM|REMIND|CHECKIN|SETTING|END|RULES|PLAN|DONE)\s*:\s*(.*?)\s*\]\]""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    val openTagRe = Regex("""\[\[\s*(IMAGE|TITLE|SEARCH|READ|RUN|RECALL|SCREEN|PHONE|PLAY|REMEMBER|NEWTHEME|THEME|TEXTSIZE|OPEN|TIMER|ALARM|REMIND|CHECKIN|SETTING|END|RULES|PLAN|DONE)\s*:\s*(.*)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    val sizeRe = Regex("""^\s*(portrait|landscape|square)\s*[|:;,\-–—]\s*(.*)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    val jsonRe = Regex("\"prompt\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    val loopKinds = setOf("SEARCH", "READ", "RUN", "RECALL", "SCREEN", "PHONE", "PLAY", "RULES")
    val actionKinds = setOf("REMEMBER", "NEWTHEME", "THEME", "TEXTSIZE", "OPEN", "TIMER", "ALARM", "REMIND", "CHECKIN", "SETTING", "END", "PLAN", "DONE")

    fun parse(reply: String): Parsed {
        // file blocks come out first, so tags inside a file's content are left alone
        val (files, t) = FileOps.extract(reply)
        val pics = mutableListOf<Pic>()
        val tools = mutableListOf<Pair<String, String>>()
        val actions = mutableListOf<Pair<String, String>>()
        var title: String? = null
        fun take(kind: String, body: String) {
            val k = kind.uppercase()
            if (k in loopKinds) {
                if (tools.size < 4 && body.isNotBlank()) tools.add(k to body.lines().first().trim())
            } else if (k == "NEWTHEME") {
                // a theme may be wrapped over several lines, so keep all of it
                if (actions.size < 10 && body.isNotBlank()) actions.add(k to body.lines().joinToString(" ") { it.trim() })
            } else if (k == "PLAN") {
                if (actions.size < 10 && body.isNotBlank()) actions.add(k to body.trim())
            } else if (k in actionKinds) {
                if (actions.size < 10 && body.isNotBlank()) actions.add(k to body.lines().first().trim())
            } else if (kind.equals("TITLE", true)) {
                if (title == null) title = body.lines().first().trim().trim('"', '\'', '*', '“', '”').take(40)
            } else if (pics.size < 4) {
                val mm = sizeRe.find(body)
                val size = mm?.groupValues?.get(1)?.lowercase() ?: "square"
                val full = (mm?.groupValues?.get(2) ?: body).trim()
                val parts = full.split(Regex("""\s--no\s""", RegexOption.IGNORE_CASE), limit = 2)
                val prompt = parts[0].trim()
                val neg = parts.getOrNull(1)?.trim()?.trimEnd('.') ?: ""
                if (prompt.isNotBlank()) pics.add(Pic(null, prompt, size, neg))
            }
        }
        tagRe.findAll(t).forEach { take(it.groupValues[1], it.groupValues[2]) }
        var s = t.replace(tagRe, "")
        openTagRe.find(s)?.let { take(it.groupValues[1], it.groupValues[2]); s = s.substring(0, it.range.first) }
        if (pics.isEmpty() && (s.contains("text2im") || (s.trimStart().startsWith("{") && s.contains("\"prompt\"")))) {
            jsonRe.find(s)?.let { pics.add(Pic(null, it.groupValues[1].replace("\\\"", "\"").replace("\\n", " ").trim(), "square")); s = "" }
        }
        return Parsed(s.trim(), pics, title, tools, actions, files)
    }
}
