package com.perchat.app

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import okhttp3.MediaType.Companion.toMediaType
import java.net.URL
import java.util.UUID

/* ---------------------------------------------------------------------------
   API keys (any OpenAI-compatible service). Keys are encrypted with the Android Keystore.
--------------------------------------------------------------------------- */
class ApiKey(
    val id: String = UUID.randomUUID().toString(),
    var label: String, var baseUrl: String, var model: String, var key: String
) {
    @Volatile var exhaustedUntil = 0L
    @Volatile var invalid = false
    @Volatile var lastError = ""
    @Volatile var uses = 0

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("label", label).put("baseUrl", baseUrl).put("model", model).put("key", Secrets.enc(key))
        .put("exhaustedUntil", exhaustedUntil).put("invalid", invalid).put("lastError", lastError).put("uses", uses)

    companion object {
        fun fromJson(o: JSONObject): ApiKey {
            val k = ApiKey(o.getString("id"), o.optString("label"), o.optString("baseUrl"), o.optString("model"), Secrets.dec(o.optString("key")))
            k.exhaustedUntil = o.optLong("exhaustedUntil"); k.invalid = o.optBoolean("invalid")
            k.lastError = o.optString("lastError"); k.uses = o.optInt("uses")
            return k
        }
    }
}

class ApiPreset(val name: String, val baseUrl: String, val model: String)

object ApiKeys {
    val presets = listOf(
        ApiPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
        ApiPreset("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.0-flash"),
        ApiPreset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
        ApiPreset("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
        ApiPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
        ApiPreset("Mistral", "https://api.mistral.ai/v1", "mistral-small-latest"),
        ApiPreset("Together", "https://api.together.xyz/v1", "meta-llama/Llama-3.3-70B-Instruct-Turbo"),
        ApiPreset("Cerebras", "https://api.cerebras.ai/v1", "llama-3.3-70b"),
        ApiPreset("xAI", "https://api.x.ai/v1", "grok-3-mini"),
        ApiPreset("Custom / local server", "http://192.168.1.10:11434/v1", "llama3.2")
    )

    private var cache: MutableList<ApiKey>? = null
    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("perchat_api", Context.MODE_PRIVATE)

    @Synchronized fun keys(c: Context): MutableList<ApiKey> {
        cache?.let { return it }
        val list = mutableListOf<ApiKey>()
        try {
            val arr = JSONArray(sp(c).getString("keys", "[]"))
            for (i in 0 until arr.length()) list.add(ApiKey.fromJson(arr.getJSONObject(i)))
        } catch (_: Exception) {}
        cache = list
        return list
    }

    @Synchronized fun save(c: Context) {
        val arr = JSONArray()
        keys(c).forEach { arr.put(it.toJson()) }
        sp(c).edit().putString("keys", arr.toString()).apply()
    }

    fun find(c: Context, id: String) = keys(c).firstOrNull { it.id == id }
    fun usable(k: ApiKey) = !k.invalid && System.currentTimeMillis() >= k.exhaustedUntil

    fun status(k: ApiKey): String {
        val now = System.currentTimeMillis()
        return when {
            k.invalid -> "Invalid key (${k.lastError})"
            now < k.exhaustedUntil -> {
                val mins = ((k.exhaustedUntil - now) / 60000).toInt() + 1
                "Out of quota / rate limited, retry in ${if (mins >= 60) "${mins / 60} h" else "$mins min"}"
            }
            k.lastError.isNotEmpty() -> "Ready (last: ${k.lastError})"
            else -> "Ready"
        }
    }

    fun reset(c: Context, k: ApiKey) { k.exhaustedUntil = 0; k.invalid = false; k.lastError = ""; save(c) }
    fun mask(key: String) = if (key.length <= 8) "••••" else key.take(4) + "…" + key.takeLast(4)
}

/** Talks to OpenAI-compatible /chat/completions endpoints with streaming. */
object ApiClient {
    const val OK = 0
    const val QUOTA = 1
    const val RATE = 2
    const val AUTH = 3
    const val OTHER = 4

    class Out(val kind: Int, val text: String, val error: String)
    class Holder { @Volatile var call: okhttp3.Call? = null; fun cancel() { try { call?.cancel() } catch (_: Exception) {} } }

    /** Native function-calling schema. Calls the model makes are turned back into PerChat's [[TAG: ...]] form, so the rest of the app is unchanged. */
    val toolSpec: JSONArray by lazy {
        fun str(d: String) = JSONObject().put("type", "string").put("description", d)
        fun fn(name: String, desc: String, props: JSONObject, req: List<String>) = JSONObject().put("type", "function").put("function",
            JSONObject().put("name", name).put("description", desc)
                .put("parameters", JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(req))))
        JSONArray()
            .put(fn("phone", "Control the user's phone. Only when the user asked for it. Use element numbers like #12 from the latest screen reading.",
                JSONObject().put("action", JSONObject().put("type", "string").put("enum", JSONArray(listOf("open", "tap", "click", "longpress", "type", "swipe", "scroll", "home", "back", "recents", "notifications", "quicksettings", "screenshot", "lock"))))
                    .put("argument", str("open: app name. tap/click/longpress: #number, visible text, or x%,y%. type: '#number | text'. swipe/scroll: up, down, left or right.")), listOf("action")))
            .put(fn("screen", "Read what is on the phone screen right now.", JSONObject(), listOf()))
            .put(fn("search", "Search the web.", JSONObject().put("query", str("search query")), listOf("query")))
            .put(fn("read", "Open a web page and read it.", JSONObject().put("url", str("full URL")), listOf("url")))
            .put(fn("recall", "Search the user's saved long-term memories.", JSONObject().put("query", str("keywords")), listOf("query")))
    }

    private fun tagFor(name: String, args: String): String {
        val a = try { JSONObject(args.ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
        fun s(k: String) = a.optString(k).replace(Regex("\\s+"), " ").replace("]]", "] ]").trim()
        return when (name) {
            "phone" -> s("action").let { act -> if (act.isBlank()) "" else "[[PHONE: $act" + s("argument").let { g -> if (g.isNotBlank()) " | $g" else "" } + "]]" }
            "screen" -> "[[SCREEN: now]]"
            "search" -> s("query").let { if (it.isBlank()) "" else "[[SEARCH: $it]]" }
            "read" -> s("url").let { if (it.isBlank()) "" else "[[READ: $it]]" }
            "recall" -> s("query").let { if (it.isBlank()) "" else "[[RECALL: $it]]" }
            else -> ""
        }
    }

    /** Turns PerChat's history into chat messages. The leading rules turn becomes a system message. */
    fun messages(h: JSONArray, img: String?): JSONArray {
        val out = JSONArray()
        var i = 0
        val first = h.optJSONObject(0)
        if (first != null && first.optString("role") == "user" && first.optString("content").startsWith("SYSTEM RULES")) {
            out.put(JSONObject().put("role", "system").put("content", first.getString("content")))
            val second = h.optJSONObject(1)
            i = if (second != null && second.optString("role") == "assistant" && second.optString("content") == "Understood.") 2 else 1
        }
        while (i < h.length()) { out.put(h.getJSONObject(i)); i++ }
        if (img != null) {
            for (j in out.length() - 1 downTo 0) {
                val o = out.getJSONObject(j)
                if (o.optString("role") == "user") {
                    o.put("content", JSONArray()
                        .put(JSONObject().put("type", "text").put("text", o.optString("content")))
                        .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", img))))
                    break
                }
            }
        }
        return out
    }

    private fun classify(code: Int, text: String): Out {
        val low = text.lowercase()
        val msg = try { JSONObject(text).optJSONObject("error")?.optString("message") ?: text.take(120) } catch (_: Exception) { text.take(120) }
        val quota = "insufficient_quota" in low || "quota" in low || "billing" in low || "resource_exhausted" in low || "credit" in low || ("exceeded" in low && "limit" in low)
        return when {
            code == 402 || (code == 429 && quota) -> Out(QUOTA, "", msg)
            code == 429 -> Out(RATE, "", msg)
            code == 401 || code == 403 -> Out(AUTH, "", msg)
            else -> Out(OTHER, "", "HTTP $code: $msg")
        }
    }

    private val http by lazy {
        okhttp3.OkHttpClient.Builder().connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS).readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
    }

    /** Blocking: run it on a background thread. [onPartial] receives the whole text so far. */
    fun call(k: ApiKey, msgs: JSONArray, onPartial: (String) -> Unit, holder: Holder = Holder(), stream: Boolean = true, tools: JSONArray? = null): Out {
        return try {
            val body = JSONObject().put("model", k.model).put("messages", msgs).put("stream", stream)
            if (tools != null) body.put("tools", tools)
            val req = okhttp3.Request.Builder().url(k.baseUrl.trimEnd('/') + "/chat/completions")
                .header("Accept", "text/event-stream, application/json")
                .apply { if (k.key.isNotBlank()) header("Authorization", "Bearer ${k.key}") }
                .post(okhttp3.RequestBody.create("application/json".toMediaType(), body.toString())).build()
            val c = http.newCall(req)
            holder.call = c
            c.execute().use { resp ->
                val code = resp.code
                if (code == 400 && tools != null) return@use call(k, msgs, onPartial, holder, stream, null)   // no function calling here
                if (code !in 200..299) return@use classify(code, resp.body?.string().orEmpty())
                val full = StringBuilder()
                val calls = LinkedHashMap<Int, Pair<StringBuilder, StringBuilder>>()
                if ((resp.header("Content-Type") ?: "").contains("event-stream")) {
                    val src = resp.body!!.source()
                    while (true) {
                        val line = src.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val d = line.substring(5).trim()
                        if (d == "[DONE]") break
                        try {
                            val dObj = JSONObject(d).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                            dObj?.optJSONArray("tool_calls")?.let { arr ->
                                for (q in 0 until arr.length()) {
                                    val t = arr.optJSONObject(q) ?: continue
                                    val cc = calls.getOrPut(t.optInt("index", q)) { Pair(StringBuilder(), StringBuilder()) }
                                    val f = t.optJSONObject("function") ?: continue
                                    f.optString("name", "").let { if (it.isNotEmpty() && it != "null") cc.first.append(it) }
                                    f.optString("arguments", "").let { if (it.isNotEmpty() && it != "null") cc.second.append(it) }
                                }
                            }
                            val delta = dObj?.optString("content", "") ?: ""
                            if (delta.isNotEmpty() && delta != "null") { full.append(delta); onPartial(full.toString()) }
                        } catch (_: Exception) {}
                    }
                } else {
                    val text = resp.body!!.string()
                    val msgObj = JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                    full.append(msgObj.optString("content").let { if (it == "null") "" else it })
                    msgObj.optJSONArray("tool_calls")?.let { arr ->
                        for (q in 0 until arr.length()) {
                            val f = arr.optJSONObject(q)?.optJSONObject("function") ?: continue
                            calls[q] = Pair(StringBuilder(f.optString("name")), StringBuilder(f.optString("arguments")))
                        }
                    }
                    onPartial(full.toString())
                }
                calls.values.forEach { (n, a) ->
                    val tag = tagFor(n.toString(), a.toString())
                    if (tag.isNotBlank()) { if (full.isNotEmpty() && !full.endsWith("\n")) full.append("\n"); full.append(tag) }
                }
                if (calls.isNotEmpty()) onPartial(full.toString())
                if (full.isEmpty()) Out(OTHER, "", "empty reply") else Out(OK, full.toString(), "")
            }
        } catch (e: Exception) { Out(OTHER, "", e.message ?: e.javaClass.simpleName) }
    }

    fun test(k: ApiKey): String {
        val r = call(k, JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with the single word OK.")), {}, Holder(), stream = false)
        return if (r.kind == OK) "Works: “${r.text.trim().take(40)}”" else "Failed: ${r.error}"
    }

    /** Updates the key's health after a request. */
    fun record(c: Context, k: ApiKey, out: Out) {
        val now = System.currentTimeMillis()
        when (out.kind) {
            OK -> { k.uses++; k.lastError = "" }
            QUOTA -> { k.exhaustedUntil = now + 6 * 3600_000L; k.lastError = out.error.take(80) }
            RATE -> { k.exhaustedUntil = now + 90_000L; k.lastError = "rate limited" }
            AUTH -> { k.invalid = true; k.lastError = out.error.take(80) }
            else -> { k.exhaustedUntil = now + 20_000L; k.lastError = out.error.take(80) }
        }
        ApiKeys.save(c)
    }
}

/* ---------------------------------------------------------------------------
   Chat websites that run in a hidden browser (ChatGPT, Gemini, DuckDuckGo AI Chat ...)
--------------------------------------------------------------------------- */
class WebSite(
    val id: String, val name: String, val url: String,
    val inputSel: List<String>, val sendSel: List<String>, val domains: List<String>, val custom: Boolean = false
)

object WebSites {
    val builtIn = listOf(
        WebSite("duckai", "DuckDuckGo AI Chat", "https://duckduckgo.com/aichat", listOf("textarea[name=\"user-prompt\"]"), listOf("button[type=\"submit\"]"), listOf("duckduckgo.com", "duck.ai")),
        WebSite("chatgpt", "ChatGPT", "https://chatgpt.com/", listOf("#prompt-textarea", "div#prompt-textarea"), listOf("button[data-testid=\"send-button\"]", "button[aria-label=\"Send prompt\"]"), listOf("chatgpt.com", "openai.com", "auth.openai.com")),
        WebSite("gemini", "Gemini", "https://gemini.google.com/app", listOf("rich-textarea div.ql-editor", "div.ql-editor[contenteditable=\"true\"]"), listOf("button.send-button", "button[aria-label=\"Send message\"]"), listOf("gemini.google.com", "google.com", "accounts.google.com")),
        WebSite("deepseek", "DeepSeek", "https://chat.deepseek.com/", listOf("textarea#chat-input"), emptyList(), listOf("deepseek.com")),
        WebSite("qwen", "Qwen", "https://chat.qwen.ai/", listOf("textarea#chat-input"), listOf("button#send-message-button", "button[type=\"submit\"]"), listOf("qwen.ai", "alibabacloud.com")),
        WebSite("claude", "Claude", "https://claude.ai/new", listOf("div[contenteditable=\"true\"].ProseMirror"), listOf("button[aria-label=\"Send message\"]"), listOf("claude.ai", "anthropic.com")),
        WebSite("grok", "Grok", "https://grok.com/", listOf("textarea"), listOf("button[type=\"submit\"]"), listOf("grok.com", "x.ai", "x.com")),
        WebSite("perplexity", "Perplexity", "https://www.perplexity.ai/", listOf("textarea"), listOf("button[aria-label*=\"Submit\"]"), listOf("perplexity.ai")),
        WebSite("copilot", "Microsoft Copilot", "https://copilot.microsoft.com/", listOf("textarea#userInput"), listOf("button[aria-label*=\"Submit\"]", "button[data-testid=\"submit-button\"]"), listOf("copilot.microsoft.com", "microsoft.com", "live.com")),
        WebSite("mistral", "Le Chat (Mistral)", "https://chat.mistral.ai/chat", listOf("textarea"), emptyList(), listOf("mistral.ai")),
        WebSite("kimi", "Kimi", "https://www.kimi.com/", listOf("div[contenteditable=\"true\"]"), emptyList(), listOf("kimi.com", "moonshot.cn")),
        WebSite("glm", "Z.ai (GLM)", "https://chat.z.ai/", listOf("textarea"), emptyList(), listOf("z.ai"))
    )

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("perchat_web", Context.MODE_PRIVATE)

    fun customSites(c: Context): List<WebSite> {
        val out = ArrayList<WebSite>()
        try {
            val arr = JSONArray(sp(c).getString("custom", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val host = android.net.Uri.parse(o.getString("url")).host ?: continue
                out.add(WebSite(o.getString("id"), o.getString("name"), o.getString("url"), emptyList(), emptyList(), listOf(host), true))
            }
        } catch (_: Exception) {}
        return out
    }

    fun addCustom(c: Context, name: String, url: String): Boolean {
        val u = url.trim().let { if (it.startsWith("http")) it else "https://$it" }
        if (name.isBlank() || android.net.Uri.parse(u).host == null) return false
        val arr = try { JSONArray(sp(c).getString("custom", "[]")) } catch (_: Exception) { JSONArray() }
        arr.put(JSONObject().put("id", "custom-" + System.currentTimeMillis()).put("name", name.trim()).put("url", u))
        sp(c).edit().putString("custom", arr.toString()).apply()
        return true
    }

    fun removeCustom(c: Context, id: String) {
        val arr = try { JSONArray(sp(c).getString("custom", "[]")) } catch (_: Exception) { return }
        val out = JSONArray()
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).optString("id") != id) out.put(arr.getJSONObject(i))
        sp(c).edit().putString("custom", out.toString()).remove("ok_$id").apply()
    }

    fun all(c: Context): List<WebSite> = builtIn + customSites(c)
    fun find(c: Context, id: String): WebSite? = all(c).firstOrNull { it.id == id }
    fun ready(c: Context, id: String) = sp(c).getBoolean("ok_$id", false)
    fun setReady(c: Context, id: String, on: Boolean) { sp(c).edit().putBoolean("ok_$id", on).apply() }

    /** Deletes the cookies and stored data of one site, which logs you out of it. */
    fun clearSite(c: Context, site: WebSite) {
        val cm = CookieManager.getInstance()
        for (d in site.domains) for (host in listOf(d, "www.$d")) {
            val url = "https://$host"
            val cookies = cm.getCookie(url)
            if (!cookies.isNullOrEmpty()) for (part in cookies.split(";")) {
                val name = part.substringBefore("=").trim()
                if (name.isEmpty()) continue
                cm.setCookie(url, "$name=; Max-Age=0; Path=/")
                cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=$d")
                cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=.$d")
            }
            WebStorage.getInstance().deleteOrigin(url)
        }
        cm.flush()
        setReady(c, site.id, false)
    }
}

/* ---------------------------------------------------------------------------
   Which AI answers: Perchance (built in), an API key, or a web AI
--------------------------------------------------------------------------- */
class Prov(val id: String, val name: String, val kind: Int)

object Ai {
    const val PERCHANCE = 0
    const val API = 1
    const val WEB = 2
    const val PERCHANCE_ID = "perchance"
    const val AUTO = "auto"

    private fun prefs(c: Context) = c.getSharedPreferences("perchat", Context.MODE_PRIVATE)

    fun choice(c: Context): String = prefs(c).getString("ai_choice", PERCHANCE_ID) ?: PERCHANCE_ID
    fun setChoice(c: Context, id: String) { prefs(c).edit().putString("ai_choice", id).apply() }
    fun fallbackOn(c: Context) = prefs(c).getBoolean("ai_fallback", true)
    fun setFallback(c: Context, on: Boolean) { prefs(c).edit().putBoolean("ai_fallback", on).apply() }

    /** Every AI that is set up and could answer, in the order Auto tries them. */
    fun all(c: Context): List<Prov> {
        val out = mutableListOf(Prov(PERCHANCE_ID, "Perchance", PERCHANCE))
        ApiKeys.keys(c).forEach { out.add(Prov("api:" + it.id, it.label.ifBlank { it.model }, API)) }
        WebSites.all(c).filter { WebSites.ready(c, it.id) }.forEach { out.add(Prov("web:" + it.id, it.name + " (web)", WEB)) }
        return out
    }

    fun find(c: Context, id: String): Prov? = all(c).firstOrNull { it.id == id }

    fun name(c: Context, id: String): String = when (id) {
        AUTO -> "Auto"
        else -> find(c, id)?.name ?: "Perchance"
    }

    /** The order to try for the next request. A key that is out of quota is skipped. */
    fun chain(c: Context): List<Prov> {
        val all = all(c).filter { p -> if (p.kind == API) ApiKeys.find(c, p.id.removePrefix("api:"))?.let { ApiKeys.usable(it) } == true else true }
        val sel = choice(c)
        if (sel == AUTO) return all
        val chosen = all.firstOrNull { it.id == sel } ?: all.firstOrNull { it.id == PERCHANCE_ID }
        val rest = if (fallbackOn(c)) all.filter { it.id != chosen?.id } else emptyList()
        return listOfNotNull(chosen) + rest
    }
}
