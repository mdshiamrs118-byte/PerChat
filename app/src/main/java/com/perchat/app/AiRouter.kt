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
    private val perchanceAsk: (JSONObject, AiSink) -> (() -> Unit)
) {
    /** Returns a function that cancels the request. */
    fun run(m: JSONObject, sink: AiSink): () -> Unit {
        val h = JSONArray(m.getString("h"))
        val img = m.optString("img").ifEmpty { null }
        val chain = Ai.chain(act)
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
                    val nonce = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
                    cancelCur = { web.cancel() }
                    web.ask(site, WebPrompt.build(h, nonce), nonce, 150_000, { part -> inner.partial(part) }) { text, err ->
                        if (text != null) { inner.partial(text); inner.done(p.name) } else inner.fail(err ?: "no reply")
                    }
                }
            }
        }
        attempt(0, "")
        return { cancelled = true; cancelCur?.invoke() }
    }
}
