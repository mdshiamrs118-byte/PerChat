package com.perchat.app

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Handler
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * Syntax checks with real grammars (tree-sitter, bundled in assets/checker) inside a hidden WebView without network.
 * Everything else is checked by [SyntaxCheck]; when a grammar can't be loaded it falls back to brackets and quotes.
 */
class GrammarChecker(private val a: Activity, private val ui: Handler) {
    private var web: WebView? = null
    private var ready = false
    private val waiting = ArrayList<() -> Unit>()
    private val pending = HashMap<Int, (List<Issue>?) -> Unit>()
    private var next = 0

    fun check(path: String, text: String, done: (Report) -> Unit) {
        val lang = SyntaxCheck.language(path)
        val local = SyntaxCheck.local(lang, text)
        if (local == null) grammar(lang, text) { issues ->
            done(if (issues == null) SyntaxCheck.fallback(lang, text)
                else Report(lang, if (lang in SyntaxCheck.approximate) "grammar parser, can be wrong about unusual syntax" else "grammar parser", issues))
        } else if (lang == "html" && local.ok) embedded(SyntaxCheck.embedded(text), 0, ArrayList(), done)
        else done(local)
    }

    // the scripts and styles inside an HTML file
    private fun embedded(parts: List<Triple<String, Int, String>>, i: Int, found: MutableList<Issue>, done: (Report) -> Unit) {
        if (i >= parts.size) { done(Report("html", if (parts.isEmpty()) "tag structure check" else "tags, scripts and styles", found)); return }
        val (lang, line, code) = parts[i]
        grammar(lang, code) { issues ->
            issues?.forEach { found.add(Issue(it.line + line - 1, it.col, "in <${if (lang == "css") "style" else "script"}>: ${it.msg}")) }
            embedded(parts, i + 1, found, done)
        }
    }

    private fun grammar(lang: String, text: String, done: (List<Issue>?) -> Unit) {
        val id = ++next
        val timeout = Runnable { pending.remove(id)?.invoke(null); reset() }
        pending[id] = { ui.removeCallbacks(timeout); done(it) }
        ui.postDelayed(timeout, 12000)
        val send = { web?.evaluateJavascript("check($id,${JSONObject.quote(lang)},${JSONObject.quote(text)})", null); Unit }
        if (ready) send() else { waiting.add(send); load() }
    }

    private fun reset() {
        try { web?.destroy() } catch (_: Exception) {}
        web = null; ready = false; waiting.clear()
        val rest = pending.values.toList(); pending.clear()
        rest.forEach { it(null) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun load() {
        if (web != null) return
        val w = WebView(a)
        web = w
        w.settings.apply { javaScriptEnabled = true; allowFileAccess = false; allowContentAccess = false }
        w.addJavascriptInterface(object {
            @JavascriptInterface fun ready() { ui.post { if (web === w) { ready = true; val q = waiting.toList(); waiting.clear(); q.forEach { it() } } } }
            @JavascriptInterface fun done(id: Int, json: String?) {
                ui.post {
                    val cb = pending.remove(id) ?: return@post
                    cb(try {
                        val arr = JSONArray(json)
                        (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Issue(o.getInt("line"), o.getInt("col"), o.getString("msg")) } }
                    } catch (_: Exception) { null })
                }
            }
        }, "Host")
        w.webViewClient = object : WebViewClient() {
            // the page and the grammars come from the app's assets; nothing goes to the network
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val name = request.url.path?.trimStart('/') ?: ""
                val type = when { name.endsWith(".wasm") -> "application/wasm"; name.endsWith(".js") -> "text/javascript"; else -> "text/html" }
                val data = if (request.url.host == "checker.local") try { a.assets.open("checker/$name") } catch (_: Exception) { null } else null
                return WebResourceResponse(type, "utf-8", data ?: ByteArrayInputStream(ByteArray(0))).apply { if (data == null) setStatusCodeAndReasonPhrase(404, "Not found") }
            }
        }
        w.loadUrl("https://checker.local/index.html")
    }
}
