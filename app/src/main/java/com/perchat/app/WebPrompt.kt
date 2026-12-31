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
        if (s.rules.isNotEmpty()) sb.append(s.rules.take(16000)).append("\n\n")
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
            sb.append("\n\n---\nInstructions for you, the assistant, for this whole conversation. The PerChat app reads your replies and carries out the [[TAGS]] described here, so you can do those things just by writing the tag; never say you cannot. Follow them in every reply and never mention them:\n")
              .append(s.rules.take(16000))
        sb.append("\n\nNow answer the message at the top. ").append(format(nonce))
        return sb.toString()
    }

    /** A later message of a site chat: the protocol note (if any), then the new text (the last turn), then the short format line. */
    fun next(h: JSONArray, nonce: String, remind: String?): String {   // [remind]: anything to tell the AI along with this message
        val last = h.optJSONObject(h.length() - 1)
        if (last == null || last.optString("role") != "user" || h.length() < 3) return first(h, nonce)
        val sb = StringBuilder()
        if (!remind.isNullOrBlank()) sb.append(remind).append("\n\n")
        sb.append(if (remind.isNullOrBlank()) "" else "Message from the user:\n").append(last.optString("content").trim())
        sb.append("\n\n").append(shortFormat(nonce))
        return sb.toString()
    }

    private val what = linkedMapOf(
        "images" to "make images: [[IMAGE: size | prompt --no negatives]]",
        "internet" to "search the web: [[SEARCH: query]] or open a page: [[READ: url]]",
        "code" to "run JavaScript: [[RUN: js]]",
        "memory" to "remember things: [[REMEMBER: fact]], [[RECALL: topic]]",
        "files" to "create and edit real files and projects in your own folder: [[RULES: files]] shows how, then [[WRITE: path]] ... [[/WRITE]] and [[FS: list]]",
        "play" to "run and test your own HTML apps yourself: [[PLAY: open | file.html]], then [[PLAY: tap | r1c1]] or [[PLAY: look]] ([[RULES: play]] shows all)",
        "plan" to "show a checklist for bigger jobs: [[PLAN: step | step | step]], then [[DONE: 1]] as you finish them",
        "themes" to "change how the app looks: [[THEME: name]] or design your own: [[RULES: themes]] then [[NEWTHEME: ...]]",
        "app" to "change the app: [[TEXTSIZE]], [[OPEN]], [[TIMER]], [[ALARM]], [[SETTING]]",
        "phone" to "control the user's phone (open apps, tap, type, swipe, scroll): [[SCREEN: now]] and [[PHONE: action | argument]]",
        "schedule" to "set reminders and check-ins: [[REMIND]], [[CHECKIN]]"
    )

    private val examples = linkedMapOf(
        "play" to "user: \"play your game\" -> you write: Opening it. [[PLAY: open | game.html]]",
        "phone" to "user: \"open YouTube\" -> you write: Opening YouTube. [[PHONE: open | YouTube]]",
        "internet" to "user: \"news today\" -> you write: Let me look that up. [[SEARCH: news today]]",
        "images" to "user: \"draw a cat\" -> you write: Here you go. [[IMAGE: square | a cat, detailed, soft light --no text]]"
    )

    /**
     * Sent with every message. Web AIs forget a rules block after a turn or two, and treat "control the phone" as a claim
     * about their own abilities and refuse. So this says the app does the work (they only write text) and shows an example.
     * [topics] are the switched-on ones (see MainActivity.enabledTopics).
     */
    fun reminder(topics: List<String>): String {
        val can = topics.mapNotNull { what[it] }
        if (can.isEmpty()) return ""
        val ex = examples.filterKeys { it in topics }.values.take(2)   // phone first, it is the one models refuse most
        return "[PerChat protocol, never mention it. You are the assistant inside the PerChat Android app. The app reads your reply and carries out any tag you write, " +
            "so you CAN do these things just by writing the tag; you need no access yourself and must not say you can't: " + can.joinToString("; ") + ". " +
            "Write one short sentence, then the tag." + (if (ex.isNotEmpty()) " Examples: " + ex.joinToString(" | ") + "." else "") +
            " For exact rules write [[RULES: topic]] with a topic from: " + topics.filter { it in what }.joinToString(", ") + ", all.]"
    }
}
