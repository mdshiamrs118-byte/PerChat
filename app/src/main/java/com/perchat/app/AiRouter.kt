package com.perchat.app

import android.os.Handler
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/** Receives a reply: the whole text so far, then done(provider name) or fail(reason). Always called on the UI thread. */
interface AiSink {
    fun partial(full: String)
    fun done(provider: String)
    fun fail(msg: String)
}

/**
 * Sends a chat request to the AI you picked. If it fails before writing anything, the next AI in the chain is tried.
 * Perchance is handled by MainActivity (it owns the bridge), API keys and web AIs are handled here.
 */
class AiRouter(
    private val act: AppCompatActivity,
    private val ui: Handler,
    private val web: WebAi,
    private val perchanceReady: () -> Boolean,
    private val perchanceAsk: (JSONObject, AiSink) -> (() -> Unit),
    private val sessionOf: (String) -> WebSess?,            // the site conversation a PerChat chat (by id) is tied to, if any
    private val setSession: (String, WebSess?) -> Unit      // remembers (or forgets) it
) {
    /** Returns a function that cancels the request. */
    fun run(m: JSONObject, sink: AiSink): () -> Unit {
        val h = JSONArray(m.getString("h"))
        val img = m.optString("img").ifEmpty { null }
        // A chat that already has a conversation on a chat website stays on that site (switching would put the site out of sync).
        val chatId = m.optString("chat").ifEmpty { null }
        val remind = m.optString("remind").ifEmpty { null }   // short list of what the AI can do, sent every few messages
        val extra = m.optString("extra").ifEmpty { null }     // rules of abilities switched on since the chat's last message (or "no longer available")
        val caps = m.optString("caps")                        // the topics that are on now
        val saved = chatId?.let { sessionOf(it) }
        val savedSite = saved?.let { WebSites.find(act, it.site) }?.takeIf { WebSites.ready(act, it.id) }
        if (saved != null && savedSite == null && chatId != null) setSession(chatId, null)   // site removed or logged out: unlock the chat
        val pinned = if (saved != null && savedSite != null) saved else null
        val chain = if (pinned != null && savedSite != null) listOf(Prov("web:" + savedSite.id, savedSite.name + " (web)", Ai.WEB)) else Ai.chain(act)
        var cancelled = false
        var cancelCur: (() -> Unit)? = null

        fun attempt(i: Int, lastErr: String) {
            if (cancelled) return
            if (i >= chain.size) { sink.fail(lastErr.ifBlank { "No AI is available. Check Tools > AI models." }); return }
            val p = chain[i]
            var got = false
            var over = false
            val inner = object : AiSink {
                override fun partial(full: String) { if (over || cancelled) return; got = true; sink.partial(full) }
                override fun done(provider: String) { if (over || cancelled) return; over = true; sink.done(provider) }
                override fun fail(msg: String) {
                    if (over || cancelled) return
                    over = true
                    cancelCur?.invoke()
                    if (!got && i + 1 < chain.size) attempt(i + 1, "${p.name}: $msg") else sink.fail("${p.name}: $msg")
                }
            }
            when (p.kind) {
                Ai.PERCHANCE -> {
                    cancelCur = perchanceAsk(m, inner)
                    if (i + 1 < chain.size && !perchanceReady())
                        ui.postDelayed({ if (!got && !over && !cancelled && !perchanceReady()) inner.fail("isn't ready yet (open Tools > Bridge)") }, 12000)
                }
                Ai.API -> {
                    val k = ApiKeys.find(act, p.id.removePrefix("api:"))
                    if (k == null) { inner.fail("this API key was removed"); return }
                    val holder = ApiClient.Holder()
                    cancelCur = { try { holder.cancel() } catch (_: Exception) {} }
                    thread {
                        val out = ApiClient.call(k, ApiClient.messages(h, img), { full -> ui.post { inner.partial(full) } }, holder, tools = if (m.optBoolean("tools")) ApiClient.toolSpec else null)
                        ui.post {
                            ApiClient.record(act, k, out)
                            if (out.kind == ApiClient.OK) inner.done(p.name) else inner.fail(out.error)
                        }
                    }
                }
                else -> {
                    val site = WebSites.find(act, p.id.removePrefix("web:"))
                    if (site == null) { inner.fail("this site was removed"); return }
                    cancelCur = { web.cancel() }
                    // [resume] = continue the chat's conversation on the site (only the new message is typed); otherwise a new one is started
                    fun send(resume: Boolean) {
                        val nonce = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
                        val s = pinned?.takeIf { resume && it.site == site.id }
                        val prompt = when {
                            chatId == null -> WebPrompt.build(h, nonce)   // side request (summary ...): its own throw-away site chat
                            s != null -> WebPrompt.next(h, nonce, listOfNotNull(extra, if (WebPrompt.dueForReminder(s.sent)) remind else null).joinToString("\n\n").ifEmpty { null })
                            else -> WebPrompt.first(h, nonce)
                        }
                        val ws = if (chatId != null) WebAi.Sess(chatId, s?.url, s?.nonce) else null
                        web.ask(site, prompt, nonce, 150_000, { part -> inner.partial(part) }, { text, err ->
                            if (err == WebAi.GONE && s != null) send(false)   // the saved conversation is gone: start a new one and replay the history once
                            else if (text != null) {
                                if (chatId != null) setSession(chatId, WebSess(site.id, web.currentUrl().ifEmpty { s?.url ?: site.url }, (s?.sent ?: 0) + 1, nonce, caps))
                                inner.partial(text); inner.done(p.name)
                            } else inner.fail(err ?: "no reply")
                        }, ws)
                    }
                    send(pinned != null && pinned.sent < WebPrompt.MAX_SESSION)
                }
            }
        }
        attempt(0, "")
        return { cancelled = true; cancelCur?.invoke() }
    }
}
