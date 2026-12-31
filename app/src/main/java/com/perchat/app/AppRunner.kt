package com.perchat.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Runs an HTML app from the workspace full screen, without network. The person can use it, and the AI can too:
 * it reads the screen through assets/player/hook.js and touches it with real touch events.
 */
class AppRunner(
    private val a: AppCompatActivity,
    private val ws: Workspace,
    private val ui: Handler,
    private val onStop: () -> Unit,
    private val onFix: (path: String, problem: String, errors: String, screen: String, picture: String?) -> Unit
) {
    private var dlg: Dialog? = null
    private var web: WebView? = null
    private var status: TextView? = null
    private var stopBtn: TextView? = null
    private var fixBtn: TextView? = null
    private var onLoaded: (() -> Unit)? = null
    var path = ""
        private set

    private fun dp(v: Int) = Pal.dp(v)

    private fun label(t: String, size: Float, col: Int) = TextView(a).apply { text = t; textSize = size; setTextColor(col) }

    private fun chip(t: String, click: () -> Unit) = label(t, 13f, Pal.text).apply {
        background = Pal.round(Pal.surface, 18, Pal.stroke, 1)
        setPadding(dp(14), dp(7), dp(14), dp(7))
        setOnClickListener { click() }
    }

    /** Opens [p] (a file, or a folder with index.html). [ai] shows what the AI is doing and a stop button. */
    @SuppressLint("SetJavaScriptEnabled")
    fun open(p: String, ai: Boolean, loaded: () -> Unit = {}) {
        var file = ws.file(p)
        if (file.isDirectory) file = File(file, "index.html")
        if (!file.isFile) throw IllegalArgumentException("\"$p\" does not exist")
        close()
        path = ws.rel(file)
        val d = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val w = WebView(a)
        w.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false; allowContentAccess = false; mediaPlaybackRequiresUserGesture = false }
        w.isHapticFeedbackEnabled = false
        w.setOnLongClickListener { true }   // no text selection popup: a hold belongs to the app
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = serve(request)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.host != HOST
            override fun onPageFinished(view: WebView, url: String?) { onLoaded?.invoke(); onLoaded = null }
        }
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Pal.bg); setPadding(0, dp(28), 0, 0) }
        val head = LinearLayout(a).apply { gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(6), dp(12), dp(8)) }
        val titles = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(label(path.substringAfterLast('/'), 15f, Pal.text).apply { maxLines = 1 })
        status = label(if (ai) "The AI is using this app" else "/$path", 12f, if (ai) Pal.accent else Pal.dim).apply { maxLines = 2 }
        titles.addView(status)
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        stopBtn = if (ai) chip("Stop AI") { onStop(); done() }.also { head.addView(it) } else null
        fixBtn = chip("Fix this") { askFix() }.apply { setTextColor(Pal.accent); visibility = if (ai) android.view.View.GONE else android.view.View.VISIBLE }
        head.addView(fixBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        head.addView(chip("Restart") { w.reload() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        head.addView(chip("Close") { close() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        root.addView(head)
        root.addView(w, LinearLayout.LayoutParams(-1, 0, 1f))
        d.setContentView(root)
        d.window?.let { it.statusBarColor = Pal.bg; it.navigationBarColor = Color.BLACK }
        d.setOnDismissListener { if (dlg === d) { dlg = null; web = null }; w.destroy() }
        dlg = d; web = w
        // loaded is told once, also if the page never finishes
        var told = false
        val once = { if (!told) { told = true; loaded() } }
        onLoaded = { ui.postDelayed({ once() }, 500) }
        ui.postDelayed({ once() }, 8000)
        d.show()
        w.loadUrl("https://$HOST/" + path.split('/').joinToString("/") { android.net.Uri.encode(it) })
    }

    fun close() { onLoaded = null; val d = dlg; dlg = null; web = null; d?.dismiss() }

    /** The AI's request is over. */
    fun done() {
        if (dlg == null) return
        stopBtn?.visibility = android.view.View.GONE
        fixBtn?.visibility = android.view.View.VISIBLE
        status?.text = "Done. Close this to see the reply."
    }

    // ---------- "Fix this": what is wrong goes to the AI with the errors, the screen and a picture ----------
    private fun askFix() {
        val e = EditText(a).apply { hint = "What's wrong? (optional)"; setTextColor(Pal.text); setHintTextColor(Pal.dim); minLines = 2 }
        fun send(picture: Boolean) {
            val problem = e.text.toString().trim()
            val shot = if (picture) snapshot() else null
            js("window.__pc.errors()") { errors -> js("window.__pc.look()") { view -> onFix(path, problem, errors, view.take(2500), shot) } }
        }
        Pal.dialog(a).setTitle("Ask the AI to fix it").setView(e)
            .setPositiveButton("Send") { _, _ -> send(true) }
            .setNeutralButton("Without picture") { _, _ -> send(false) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun snapshot(): String? = try {
        val w = web!!
        val k = minOf(1f, 900f / maxOf(w.width, w.height))
        val bmp = Bitmap.createBitmap((w.width * k).toInt(), (w.height * k).toInt(), Bitmap.Config.RGB_565)
        Canvas(bmp).apply { scale(k, k); translate(-w.scrollX.toFloat(), -w.scrollY.toFloat()); w.draw(this) }
        val f = File(a.filesDir, "att_${System.nanoTime()}.jpg")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        f.path
    } catch (_: Exception) { null }

    // only files from the workspace are served; the page has no network access
    private fun serve(request: WebResourceRequest): WebResourceResponse {
        val p = request.url.path ?: ""
        var data: ByteArray? = null
        if (request.url.host == HOST) try {
            data = if (p == "/$HOOK") a.assets.open("player/hook.js").use { it.readBytes() }
            else ws.file(p).takeIf { it.isFile }?.readBytes()
        } catch (_: Exception) {}
        val ext = p.substringAfterLast('.', "").lowercase()
        val type = when (ext) {
            "js", "mjs" -> "text/javascript"; "json" -> "application/json"; "svg" -> "image/svg+xml"; "html", "htm", "" -> "text/html"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "text/plain"
        }
        if (data != null && type == "text/html") data = hooked(String(data)).toByteArray()
        val res = WebResourceResponse(type, "utf-8", ByteArrayInputStream(data ?: ByteArray(0)))
        res.responseHeaders = mapOf("Content-Security-Policy" to "default-src 'self' 'unsafe-inline' 'unsafe-eval' data: blob:", "Cache-Control" to "no-store")
        if (data == null) res.setStatusCodeAndReasonPhrase(404, "Not found")
        return res
    }

    // on the same line as what is there, so line numbers in errors stay right
    private fun hooked(html: String): String {
        val tag = "<script src=\"/$HOOK\"></script>"
        val at = Regex("""<head\b[^>]*>""", RegexOption.IGNORE_CASE).find(html) ?: Regex("""<!doctype[^>]*>""", RegexOption.IGNORE_CASE).find(html)
        return if (at == null) tag + html else html.substring(0, at.range.last + 1) + tag + html.substring(at.range.last + 1)
    }

    private fun js(code: String, cb: (String) -> Unit) {
        val w = web ?: return cb("")
        w.evaluateJavascript(code) { raw -> cb(try { JSONTokener(raw ?: "null").nextValue().let { if (it == JSONObject.NULL) "" else it.toString() } } catch (_: Exception) { "" }) }
    }

    private fun q(s: String) = JSONObject.quote(s)

    // ---------- touches ----------
    private fun send(w: WebView, start: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
        w.dispatchTouchEvent(e); e.recycle()
    }

    private fun touch(x: Float, y: Float, hold: Long, dx: Float, dy: Float, after: () -> Unit) {
        val w = web ?: return after()
        val start = SystemClock.uptimeMillis()
        send(w, start, MotionEvent.ACTION_DOWN, x, y)
        val steps = if (dx == 0f && dy == 0f) 0 else 8
        for (i in 1..steps) ui.postDelayed({ if (web === w) send(w, start, MotionEvent.ACTION_MOVE, x + dx * i / steps, y + dy * i / steps) }, i * 20L)
        ui.postDelayed({ if (web === w) send(w, start, MotionEvent.ACTION_UP, x + dx, y + dy); after() }, maxOf(hold, steps * 20L + 20))
    }

    /** Finds [target] on the page and gives its place in view pixels, or an error. */
    private fun locate(target: String, fail: (String) -> Unit, ok: (Float, Float) -> Unit) {
        js("JSON.stringify(window.__pc.point(${q(target)}))") { r ->
            val o = try { JSONObject(r) } catch (_: Exception) { null }
            val w = web
            if (o == null || w == null) fail("could not find $target")
            else if (o.has("error")) fail(o.getString("error"))
            else {
                val k = w.width / o.getDouble("w").toFloat().coerceAtLeast(1f)
                ok((o.getDouble("x") * k).toFloat(), (o.getDouble("y") * k).toFloat())
            }
        }
    }

    // ---------- what the AI asks ----------
    /** Carries out one [[PLAY: ...]] request; [done] gets the screen afterwards, and a picture of a canvas if there is one. */
    fun act(arg: String, done: (result: String, image: String?) -> Unit) {
        val verb = arg.substringBefore('|').trim().lowercase()
        val rest = if ('|' in arg) arg.substringAfter('|').trim() else ""
        if (verb == "open") {
            try { open(rest, true) { screen("Opened $path", done) } } catch (e: Exception) { done("FAILED: ${e.message}", null) }
            return
        }
        if (verb == "close") { close(); done("Closed the app.", null); return }
        if (web == null) { done("No app is open (the person may have closed it). Use [[PLAY: open | path]] to open one, or answer without it.", null); return }
        status?.text = "AI: " + arg.take(80)
        val first = rest.substringBefore('|').trim()
        val second = if ('|' in rest) rest.substringAfter('|').trim() else ""
        val fail = { why: String -> screen("FAILED: $why", done) }
        when (verb) {
            "look" -> screen("Looked", done)
            "tap", "click" -> locate(rest, fail) { x, y -> touch(x, y, 60, 0f, 0f) { screen("Tapped $rest", done) } }
            "hold", "longpress" -> locate(rest, fail) { x, y -> touch(x, y, 750, 0f, 0f) { screen("Held $rest", done) } }
            "swipe" -> {
                val w = web ?: return
                val dx = when (first.lowercase()) { "left" -> -1f; "right" -> 1f; else -> 0f } * w.width * 0.45f
                val dy = when (first.lowercase()) { "up" -> -1f; "down" -> 1f; else -> 0f } * w.height * 0.35f
                if (dx == 0f && dy == 0f) return fail("swipe needs up, down, left or right")
                val go = { x: Float, y: Float -> touch(x, y, 200, dx, dy) { screen("Swiped $first", done) } }
                if (second.isEmpty()) go(w.width / 2f - dx / 2, w.height / 2f - dy / 2) else locate(second, fail, go)
            }
            "type" -> js("window.__pc.type(${q(first)}, ${q(second)})") { err -> if (err.isEmpty()) screen("Typed into $first", done) else fail(err) }
            "key" -> js("window.__pc.key(${q(first)}, ${second.toIntOrNull() ?: 1})") { screen("Pressed $first", done) }
            "wait" -> ui.postDelayed({ screen("Waited", done) }, (first.toLongOrNull() ?: 1000L).coerceIn(100, 8000))
            "eval" -> js("window.__pc.run(${q(rest)})") { r -> screen(r, done) }
            else -> fail("unknown action \"$verb\". Use open, look, tap, hold, type, key, swipe, wait, eval or close.")
        }
    }

    private fun screen(what: String, done: (String, String?) -> Unit) {
        ui.postDelayed({
            if (web == null) done("$what\nThe person closed the app window. Stop using it and reply.", null)
            else js("window.__pc.look()") { view ->
                js("window.__pc.picture()") { pic ->
                    done("APP SCREEN ($path)\n$what\n" + view.ifBlank { "(the page could not be read)" }.take(3500), pic.ifBlank { null })
                }
            }
        }, 350)
    }

    private companion object { const val HOST = "workspace.local"; const val HOOK = "__pc_hook.js" }
}
