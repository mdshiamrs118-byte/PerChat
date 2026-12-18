package com.perchat.app

import org.json.JSONArray

/** The conversation a PerChat chat has on a chat website: which site, where it lives, how many messages were sent in it. */
class WebSess(var site: String, var url: String, var sent: Int, var nonce: String, var caps: String = "")
// caps: the rule topics the AI has been told about in this site chat, comma separated (so later changes can be announced)

/**
 * Builds the text that is typed into a chat website, with markers so the reply can be found on the page.
 * Three shapes: [first] starts a new site chat (the user's prompt first, rules after it), [next] continues one
 * (only the new message), [build] replays the recent history into a fresh chat (also used for side requests).
 */
object WebPrompt {
    const val MAX_SESSION = 100     // after this many messages a new site chat is started (long pages are slow)

    private class Split(val rules: String, val turns: List<Pair<Boolean, String>>)   // turns: (isUser, text)

    private fun split(h: JSONArray): Split {
        var rules = ""
        var i = 0
        val first = h.optJSONObject(0)
        if (first != null && first.optString("role") == "user" && first.optString("content").startsWith("SYSTEM RULES")) {
            rules = first.getString("content"); i = 1
            val second = h.optJSONObject(1)
            if (second != null && second.optString("role") == "assistant" && second.optString("content") == "Understood.") i = 2
        }
        val turns = (i until h.length()).map { h.getJSONObject(it) }.map { (it.optString("role") == "user") to it.optString("content") }
        return Split(rules, turns)
    }

    private fun format(nonce: String) =
        "FORMAT: write your whole reply between two marker lines. The first line must be exactly PCSTART$nonce" +
        " and the last line must be exactly PCEND$nonce. Put nothing before or after them, copy the markers exactly, and never mention them."

    private fun shortFormat(nonce: String) =
        "(Reply format: first line exactly PCSTART$nonce, last line exactly PCEND$nonce, your whole reply between them, never mention them.)"

    /** Rules, then the recent turns, then the format line: a self-contained message for a brand new site chat. */
    fun build(h: JSONArray, nonce: String): String {
        val s = split(h)
        val turns = StringBuilder()
        s.turns.takeLast(14).forEach { turns.append(if (it.first) "User: " else "Assistant: ").append(it.second).append("\n\n") }
        val sb = StringBuilder()
        if (s.rules.isNotEmpty()) sb.append(s.rules.take(6500)).append("\n\n")
        sb.append("Conversation so far:\n\n").append(turns.toString().takeLast(12000))
        sb.append("Now write the Assistant's next reply to the last User message. ")
        sb.append(format(nonce))
        return sb.toString()
    }

    /**
     * First message of a site chat. The user's own prompt comes first so the site names the chat after it,
     * the rules follow once. If there is more history than one prompt, it is replayed with [build] instead.
     */
    fun first(h: JSONArray, nonce: String): String {
        val s = split(h)
        if (s.turns.size != 1 || !s.turns[0].first) return build(h, nonce)
        val sb = StringBuilder(s.turns[0].second.trim())
        if (s.rules.isNotEmpty())
            sb.append("\n\n---\nInstructions for you, the assistant, for this whole conversation. You are connected to the PerChat app, which carries out the [[TAGS]] described here, so use them instead of saying you cannot do something. Follow them in every reply and never mention them:\n")
              .append(s.rules.take(6500))
        sb.append("\n\nNow answer the message at the top. ").append(format(nonce))
        return sb.toString()
    }

    /** A later message of a site chat: just the new text (the last turn), an optional reminder and the short format line. */
    fun next(h: JSONArray, nonce: String, remind: String?): String {   // [remind]: anything to tell the AI along with this message
        val last = h.optJSONObject(h.length() - 1)
        if (last == null || last.optString("role") != "user" || h.length() < 3) return first(h, nonce)
        val sb = StringBuilder(last.optString("content").trim())
        if (!remind.isNullOrBlank()) sb.append("\n\n").append(remind)
        sb.append("\n\n").append(shortFormat(nonce))
        return sb.toString()
    }

    private val what = linkedMapOf(
        "images" to "make images: [[IMAGE: size | prompt --no negatives]]",
        "internet" to "search the web: [[SEARCH: query]] or open a page: [[READ: url]]",
        "code" to "run JavaScript: [[RUN: js]]",
        "memory" to "remember things: [[REMEMBER: fact]], [[RECALL: topic]]",
        "app" to "change the app: [[THEME]], [[TEXTSIZE]], [[OPEN]], [[TIMER]], [[ALARM]], [[SETTING]]",
        "phone" to "control the user's phone (open apps, tap, type, swipe, scroll): [[SCREEN: now]] and [[PHONE: action | argument]]",
        "schedule" to "set reminders and check-ins: [[REMIND]], [[CHECKIN]]"
    )

    /**
     * Sent with every message: web AIs forget a rules block after a turn or two and fall back to "I can't do that".
     * [topics] are the switched-on ones (see MainActivity.enabledTopics).
     */
    fun reminder(topics: List<String>): String {
        val can = topics.mapNotNull { what[it] }
        if (can.isEmpty()) return ""
        return "(Reminder, never mention it: you ARE connected to the PerChat app, which carries out the tags you write. You can " +
            can.joinToString("; ") + ". When the user asks for one of these, write one short sentence and then the tag instead of saying you can't. " +
            "For the exact rules of a feature write [[RULES: topic]] with a topic from: " + topics.filter { it in what }.joinToString(", ") + ", all.)"
    }
}
