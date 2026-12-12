package com.perchat.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.util.Base64
import android.view.*
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doOnTextChanged
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.*
import io.noties.markwon.Markwon
import org.json.*
import java.io.File
import java.net.URL
import kotlin.concurrent.thread

private const val NEW = "New chat"
private const val HOME = "https://perchance.org/api-bridge"
private fun newId() = System.nanoTime().toString()

class Msg(val user: Boolean, var text: String, var image: String? = null, val wantsImage: Boolean = false, var loading: Boolean = false) {
    var imgPrompt: String? = null
    var fileName: String? = null
    var fileText: String? = null
    var imgAttach: String? = null
    var genning = false
}
class Chat(val id: String, var title: String, val msgs: MutableList<Msg> = mutableListOf())

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private lateinit var list: RecyclerView
    private lateinit var input: EditText
    private lateinit var send: ImageButton
    private lateinit var imgToggle: TextView
    private lateinit var empty: View
    private lateinit var drawer: DrawerLayout
    private lateinit var panel: View
    private lateinit var md: Markwon
    private val prefs by lazy { getSharedPreferences("perchat", MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())
    private val chats = mutableListOf<Chat>()
    private var cur = Chat(newId(), NEW)
    private val adapter = MsgAdapter()
    private lateinit var speaker: Speaker
    private var speakingMsg: Msg? = null
    private val chatAdapter = ChatListAdapter()
    private val pending = mutableListOf<JSONObject>()
    private val token = java.util.UUID.randomUUID().toString().take(8)
    private val tagRe = Regex("\\[\\[\\s*IMAGE\\s*:\\s*(.*?)\\s*\\]\\]", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val openTagRe = Regex("\\[\\[\\s*IMAGE\\s*:\\s*(.*)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val jsonRe = Regex("\"prompt\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    private val rules = "SYSTEM RULES (never mention them): You can create images. When the user asks you to draw, make, create, generate, show or edit a picture, image, photo or art, " +
        "reply with one short friendly sentence, then on its own line write exactly [[IMAGE: detailed English prompt]] with subject, style, lighting, colors and composition. " +
        "For edits or follow-ups, write a complete new prompt that includes the details of the earlier image. Use the tag only when an image is wanted. Never output JSON or tool calls."

    // hides the image tag (and tool-call style JSON) while streaming
    private fun shown(t: String): String {
        val i = t.indexOf("[[")
        var r = if (i >= 0) t.substring(0, i) else t
        if (r.trimStart().startsWith("{") && r.contains("\"action\"")) r = ""
        return r.trimEnd()
    }

    private fun extractImage(t: String): Pair<String, String?> {
        tagRe.find(t)?.let { return Pair(t.replace(tagRe, "").trim(), it.groupValues[1].trim()) }
        openTagRe.find(t)?.let { return Pair(t.substring(0, it.range.first).trim(), it.groupValues[1].trim()) }
        if (t.contains("text2im") || (t.trimStart().startsWith("{") && t.contains("\"prompt\"")))
            jsonRe.find(t)?.let { return Pair("", it.groupValues[1].replace("\\\"", "\"").replace("\\n", " ").trim()) }
        return Pair(t, null)
    }

    private fun key() = "$token-$activeReq"
    private var ready = false
    private var busy = false
    private var follow = true
    private var imageMode = false
    private var reqCounter = 0
    private var activeReq = -1
    private var activeMsg: Msg? = null
    private var attachName: String? = null
    private var attachText: String? = null
    private var attachImg: String? = null
    private lateinit var attachChip: TextView
    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) loadAttach(uri) }

    private fun loadAttach(uri: Uri) {
        thread {
            var name = "file"
            if ((contentResolver.getType(uri) ?: "").startsWith("image/")) {
                try { contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) { val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (i >= 0) name = c.getString(i) } } } catch (_: Exception) {}
                val path = try { saveScaled(uri) } catch (_: Throwable) { null }
                runOnUiThread {
                    if (path == null) toast("Couldn't read that image")
                    else { attachImg?.let { File(it).delete() }; attachImg = path; attachName = name; attachText = null; showChip() }
                }
                return@thread
            }
            try { contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) { val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (i >= 0) name = c.getString(i) } } } catch (_: Exception) {}
            val bytes = try { contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (_: Exception) { null }
            runOnUiThread {
                when {
                    bytes == null -> toast("Couldn't read that file")
                    bytes.size > 3_000_000 -> toast("File is too big (3 MB max)")
                    bytes.take(2000).any { it.toInt() == 0 } -> toast("Only text files are supported (txt, md, json, csv, code…)")
                    else -> {
                        var t = String(bytes, Charsets.UTF_8)
                        if (t.length > 20000) t = t.take(20000) + "\n…[file truncated]"
                        attachImg?.let { File(it).delete() }; attachImg = null
                        attachName = name; attachText = t; showChip()
                    }
                }
            }
        }
    }

    // decode, shrink to max 1024px and store as JPEG (keeps the request small)
    private fun saveScaled(uri: Uri): String? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var ss = 1
        while (o.outWidth / ss > 2048 || o.outHeight / ss > 2048) ss *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = ss }
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val sc = 1024f / maxOf(bmp.width, bmp.height)
        val out = if (sc < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * sc).toInt(), (bmp.height * sc).toInt(), true) else bmp
        val f = File(filesDir, "att_${System.nanoTime()}.jpg")
        f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return f.path
    }

    private fun dataUrl(path: String): String? = try {
        "data:image/jpeg;base64," + Base64.encodeToString(File(path).readBytes(), Base64.NO_WRAP)
    } catch (_: Exception) { null }

    private fun showChip() {
        attachChip.visibility = if (attachName == null) View.GONE else View.VISIBLE
        attachChip.text = (if (attachImg != null) "🖼 " else "📄 ") + "$attachName  ✕"
        updateSend()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
    private val logs = ArrayDeque<String>()
    private val watch = Runnable {
        if (busy) onErr(key(), "No response from the bridge (timed out). Open the menu, tap Show bridge page and look for a verification box, or check Bridge log.")
    }
    private fun arm(ms: Long) { ui.removeCallbacks(watch); ui.postDelayed(watch, ms) }
    private fun addLog(s: String) { logs.addLast(s.take(500)); while (logs.size > 80) logs.removeFirst() }
    private fun showLog() {
        val tv = TextView(this).apply {
            text = if (logs.isEmpty()) "(empty)" else logs.joinToString("\n\n")
            setTextIsSelectable(true); textSize = 12f; setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        AlertDialog.Builder(this).setTitle("Bridge log").setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Copy") { _, _ -> copy(tv.text.toString()) }.setNegativeButton("Close", null).show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(R.layout.activity_main)
        md = Markwon.create(this)
        speaker = Speaker(applicationContext, prefs, ui)
        speaker.onError = { toast(it) }
        drawer = findViewById(R.id.drawer); list = findViewById(R.id.list); input = findViewById(R.id.input)
        send = findViewById(R.id.send); imgToggle = findViewById(R.id.imgToggle); empty = findViewById(R.id.empty)
        panel = findViewById(R.id.panel); web = findViewById(R.id.web)
        attachChip = findViewById(R.id.attachChip)
        findViewById<View>(R.id.attach).setOnClickListener { pick.launch(arrayOf("*/*")) }
        attachChip.setOnClickListener { attachImg?.let { File(it).delete() }; attachImg = null; attachName = null; attachText = null; showChip() }
        loadChats()

        list.layoutManager = LinearLayoutManager(this)
        (list.itemAnimator as SimpleItemAnimator).supportsChangeAnimations = false
        list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) { follow = !rv.canScrollVertically(1) }
        })
        findViewById<RecyclerView>(R.id.chatList).apply { layoutManager = LinearLayoutManager(this@MainActivity); adapter = chatAdapter }

        // greeting + suggestions
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val g = findViewById<TextView>(R.id.greeting)
        g.text = when { h < 12 -> "Good morning"; h < 18 -> "Good afternoon"; else -> "Good evening" }
        g.post {
            g.paint.shader = LinearGradient(0f, 0f, g.width.toFloat().coerceAtLeast(1f), 0f,
                intArrayOf(0xFF4285F4.toInt(), 0xFF9B72CB.toInt(), 0xFFD96570.toInt()), null, Shader.TileMode.CLAMP)
            g.invalidate()
        }
        val chips = findViewById<LinearLayout>(R.id.chips)
        listOf(
            Triple("Explain how black holes work", "Explain how black holes work", false),
            Triple("Help me write a polite email", "Help me write a polite email declining an invitation", false),
            Triple("Give me 5 weekend project ideas", "Give me 5 weekend project ideas", false),
            Triple("🎨  A cozy cabin in a snowy forest", "A cozy cabin in a snowy forest at golden hour, detailed, cinematic", true)
        ).forEach { (label, text, img) ->
            chips.addView(TextView(this).apply {
                this.text = label; setTextColor(0xFFE3E3E3.toInt()); textSize = 15f
                setBackgroundResource(R.drawable.bg_suggest); setPadding(dp(18), dp(14), dp(18), dp(14))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
                setOnClickListener { setImageMode(img); send(text) }
            })
        }

        // input
        input.doOnTextChanged { _, _, _, _ -> updateSend() }
        send.setOnClickListener { if (busy) stop() else send(input.text.toString()) }
        imgToggle.setOnClickListener { setImageMode(!imageMode) }
        findViewById<View>(R.id.menu).setOnClickListener { drawer.openDrawer(Gravity.START) }
        findViewById<View>(R.id.newChat).setOnClickListener { newChat() }
        findViewById<View>(R.id.drawerNew).setOnClickListener { newChat() }
        findViewById<View>(R.id.voiceSettings).setOnClickListener { drawer.closeDrawers(); VoiceUi(this, speaker, prefs).show() }
        findViewById<View>(R.id.bridgeShow).setOnClickListener { showPanel(true) }
        findViewById<View>(R.id.panelClose).setOnClickListener { showPanel(false) }
        findViewById<View>(R.id.bridgeUrl).setOnClickListener { askBridgeUrl() }
        findViewById<View>(R.id.bridgeLog).setOnClickListener { showLog() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (panel.layoutParams.width > 1) showPanel(false)
                else if (drawer.isDrawerOpen(Gravity.START)) drawer.closeDrawers()
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })

        // hidden bridge WebView
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.addJavascriptInterface(Bridge(), "Android")
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean { addLog("[${m.messageLevel()}] ${m.message()}"); return true }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) {
                ui.postDelayed({ if (!ready) setReady() }, 8000)
            }
        }
        web.loadUrl(prefs.getString("bridge", HOME) ?: HOME)
        setImageMode(false)
        refresh()
    }

    // ---------- bridge ----------
    // The generator runs in a child iframe of perchance.org/<name>; we reach it with postMessage.
    private fun setReady() {
        if (ready) return
        ready = true
        pending.forEach { post(it) }
        pending.clear(); refresh()
    }

    private fun exec(m: JSONObject) { if (ready) post(m) else pending.add(m) }

    private fun post(m: JSONObject) {
        val js = "(function(m){try{if(window.__pcHandle){window.__pcHandle(m);return;}}catch(e){}" +
            "var fs=document.querySelectorAll('iframe');" +
            "for(var i=0;i<fs.length;i++){try{var u=new URL(fs[i].src);" +
            "if(u.hostname.endsWith('.perchance.org')&&u.hostname.indexOf('ad-sandbox')<0){fs[i].contentWindow.postMessage({pc:1,m:m},'*');}}catch(e){}}})(" + m.toString() + ")"
        web.evaluateJavascript(js, null)
    }

    inner class Bridge {
        @JavascriptInterface fun onLog(m: String) { ui.post { addLog(m) } }
        @JavascriptInterface fun onReady() { ui.post { setReady() } }
        @JavascriptInterface fun onText(id: String, c: String) { ui.post { onChunk(id, c) } }
        @JavascriptInterface fun onDone(id: String) { ui.post { onDoneMsg(id) } }
        @JavascriptInterface fun onImage(id: String, url: String) { ui.post { onImageMsg(id, url) } }
        @JavascriptInterface fun onError(id: String, msg: String) { ui.post { onErr(id, msg) } }
    }

    private fun mine(id: String) = busy && id == key() && activeMsg != null

    private fun onChunk(id: String, s: String) {
        if (!mine(id)) return
        activeMsg!!.apply { text += s; loading = false }
        arm(45000); touch()
    }

    private fun onDoneMsg(id: String) {
        if (!mine(id)) return
        val m = activeMsg!!
        if (!m.genning) {
            val (clean, prompt) = extractImage(m.text)
            if (!prompt.isNullOrBlank()) {
                m.text = clean; m.imgPrompt = prompt; m.genning = true; m.loading = true
                activeReq = ++reqCounter
                exec(JSONObject().put("id", key()).put("type", "image").put("p", prompt).put("n", ""))
                arm(120000); refresh(); return
            }
        }
        m.loading = false
        if (m.text.isBlank() && m.image == null) m.text = "⚠️ Empty response. Try again."
        finishReq()
        if (prefs.getBoolean("tts_auto", false) && !m.text.startsWith("⚠️")) toggleSpeak(m)
    }

    private fun onErr(id: String, msg: String) {
        if (!mine(id)) return
        activeMsg!!.apply { loading = false; text = (if (text.isBlank()) "" else text + "\n\n") + "⚠️ " + msg.take(300) }
        finishReq()
    }

    private fun onImageMsg(id: String, u: String) {
        if (!mine(id)) return
        val m = activeMsg!!
        thread {
            val bytes = try {
                if (u.startsWith("data:")) Base64.decode(u.substringAfter("base64,"), Base64.DEFAULT) else URL(u).readBytes()
            } catch (e: Exception) { null }
            runOnUiThread {
                if (id != key()) return@runOnUiThread
                if (bytes == null) { m.loading = false; m.text = "⚠️ Couldn't load the image." }
                else {
                    val f = File(filesDir, "img_${System.nanoTime()}.png"); f.writeBytes(bytes)
                    m.loading = false; m.image = f.path
                }
                finishReq()
            }
        }
    }

    private fun finishReq() { ui.removeCallbacks(watch); busy = false; activeMsg?.genning = false; activeMsg = null; save(); refresh() }

    // ---------- chat logic ----------
    private fun send(text: String) {
        val t = text.trim()
        if ((t.isEmpty() && attachText == null && attachImg == null) || busy) return
        stopSpeaking()
        val um = Msg(true, t.ifEmpty { if (attachImg != null) "What do you see in this image?" else "Please read the attached file." })
        um.fileName = if (attachImg == null) attachName else null; um.fileText = attachText; um.imgAttach = attachImg
        attachName = null; attachText = null; attachImg = null; showChip()
        cur.msgs.add(um)
        if (cur.title == NEW) cur.title = (t.ifEmpty { um.fileName ?: NEW }).take(32)
        if (!chats.contains(cur)) chats.add(0, cur)
        val ai = Msg(false, "", wantsImage = imageMode, loading = true)
        cur.msgs.add(ai)
        input.setText("")
        follow = true
        go(ai, um.text, um)
        refresh()
    }

    private fun go(ai: Msg, t: String, um: Msg? = null) {
        busy = true; activeMsg = ai; activeReq = ++reqCounter
        val m = JSONObject().put("id", key())
        if (ai.wantsImage) { ai.imgPrompt = t; m.put("type", "image").put("p", t).put("n", "") }
        else {
            m.put("type", "text").put("h", history())
            um?.imgAttach?.let { pth -> dataUrl(pth)?.let { du -> m.put("img", du) } }
        }
        exec(m)
        arm(if (ai.wantsImage) 120000 else 45000)
    }

    private fun history(): String {
        val a = JSONArray()
        a.put(JSONObject().put("role", "user").put("content", rules))
        a.put(JSONObject().put("role", "assistant").put("content", "Understood."))
        cur.msgs.filter { (it.text.isNotBlank() || it.imgPrompt != null) && !it.text.startsWith("⚠️") && !it.loading }.takeLast(14).forEach {
            val ia = if (it.imgAttach != null) "[The user attached an image at this point]\n" else ""
            val f = ia + if (it.fileText != null) "[Attached file: ${it.fileName}]\n${it.fileText}\n[End of file]\n\n" else ""
            val c = (f + it.text + (it.imgPrompt?.let { p -> "\n[[IMAGE: $p]]" } ?: "")).trim()
            a.put(JSONObject().put("role", if (it.user) "user" else "assistant").put("content", c))
        }
        return a.toString()
    }

    private fun stop() {
        activeMsg?.apply { loading = false; if (text.isBlank() && image == null) text = "Stopped." }
        activeReq = -1; finishReq()
    }

    private fun retry() {
        if (busy) return
        val last = cur.msgs.lastOrNull() ?: return
        val u = cur.msgs.getOrNull(cur.msgs.size - 2) ?: return
        if (last.user || !u.user) return
        cur.msgs.removeAt(cur.msgs.size - 1)
        val ai = Msg(false, "", wantsImage = last.wantsImage, loading = true)
        cur.msgs.add(ai); follow = true
        go(ai, u.text, u); refresh()
    }

    private fun newChat() { stopSpeaking(); cur = Chat(newId(), NEW); follow = true; drawer.closeDrawers(); refresh() }
    private fun openChat(c: Chat) { stopSpeaking(); cur = c; follow = true; drawer.closeDrawers(); refresh() }

    // ---------- speech ----------
    private fun stopSpeaking() {
        speaker.stop()
        if (speakingMsg != null) { speakingMsg = null; adapter.notifyDataSetChanged() }
    }

    private fun toggleSpeak(m: Msg) {
        if (speakingMsg === m) { stopSpeaking(); return }
        val txt = speechText(shown(m.text))
        if (txt.isBlank()) { toast("Nothing to read"); return }
        speakingMsg = m
        adapter.notifyDataSetChanged()
        speaker.speak(txt) {
            if (speakingMsg === m) { speakingMsg = null; adapter.notifyDataSetChanged() }
        }
    }

    override fun onDestroy() {
        speaker.release()
        super.onDestroy()
    }

    private fun deleteChat(c: Chat) {
        AlertDialog.Builder(this).setTitle("Delete chat?").setMessage(c.title)
            .setPositiveButton("Delete") { _, _ ->
                c.msgs.forEach { it.image?.let { p -> File(p).delete() } }
                chats.remove(c); if (c === cur) cur = Chat(newId(), NEW)
                save(); refresh()
            }.setNegativeButton("Cancel", null).show()
    }

    // ---------- ui helpers ----------
    private fun setImageMode(on: Boolean) {
        imageMode = on
        imgToggle.isSelected = on
        imgToggle.setTextColor(if (on) 0xFFA8C7FA.toInt() else 0xFF9AA0A6.toInt())
        input.hint = if (on) "Describe an image…" else "Message PerChat"
    }

    private fun updateSend() {
        send.setImageResource(if (busy) R.drawable.ic_stop else R.drawable.ic_send)
        send.alpha = if (busy || input.text.isNotBlank() || attachText != null || attachImg != null) 1f else .4f
    }

    private fun refresh() {
        empty.visibility = if (cur.msgs.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged(); chatAdapter.notifyDataSetChanged()
        updateSend()
        if (follow) list.post { list.scrollBy(0, 100000) }
    }

    private fun touch() {
        val i = cur.msgs.size - 1
        if (i < 0) return
        adapter.notifyItemChanged(i)
        if (follow) list.post { list.scrollBy(0, 100000) }
    }

    private fun showPanel(on: Boolean) {
        findViewById<View>(R.id.panelHead).visibility = if (on) View.VISIBLE else View.GONE
        panel.layoutParams = FrameLayout.LayoutParams(if (on) -1 else 1, if (on) -1 else 1)
        drawer.closeDrawers()
    }

    private fun askBridgeUrl() {
        val e = EditText(this).apply { setText(prefs.getString("bridge", HOME)); inputType = InputType.TYPE_TEXT_VARIATION_URI; setPadding(dp(24), dp(16), dp(24), dp(16)) }
        AlertDialog.Builder(this).setTitle("Bridge URL").setView(e)
            .setPositiveButton("Save") { _, _ ->
                val u = e.text.toString().trim().ifEmpty { HOME }
                prefs.edit().putString("bridge", u).apply()
                ready = false; web.loadUrl(u); refresh()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun copy(t: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("reply", t))
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    private fun saveImage(path: String) {
        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "PerChat_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PerChat")
        }
        val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
        val bmp = BitmapFactory.decodeFile(path)
        if (u != null && bmp != null) {
            contentResolver.openOutputStream(u)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Toast.makeText(this, "Saved to Pictures/PerChat", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- storage ----------
    private fun save() {
        val a = JSONArray()
        chats.forEach { c ->
            val m = JSONArray()
            c.msgs.filter { !it.loading }.forEach { x ->
                m.put(JSONObject().put("u", x.user).put("t", x.text).put("i", x.image ?: "").put("w", x.wantsImage).put("p", x.imgPrompt ?: "").put("fn", x.fileName ?: "").put("ft", x.fileText ?: "").put("ia", x.imgAttach ?: ""))
            }
            a.put(JSONObject().put("id", c.id).put("title", c.title).put("m", m))
        }
        prefs.edit().putString("chats", a.toString()).apply()
    }

    private fun loadChats() {
        try {
            val a = JSONArray(prefs.getString("chats", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val c = Chat(o.getString("id"), o.getString("title"))
                val m = o.getJSONArray("m")
                for (j in 0 until m.length()) {
                    val x = m.getJSONObject(j)
                    c.msgs.add(Msg(x.getBoolean("u"), x.getString("t"), x.getString("i").ifEmpty { null }, x.getBoolean("w")).also { it.imgPrompt = x.optString("p").ifEmpty { null }; it.fileName = x.optString("fn").ifEmpty { null }; it.fileText = x.optString("ft").ifEmpty { null }; it.imgAttach = x.optString("ia").ifEmpty { null } })
                }
                chats.add(c)
            }
        } catch (_: Exception) {}
    }

    // ---------- adapters ----------
    inner class MsgAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = cur.msgs.size
        override fun getItemViewType(position: Int) = if (cur.msgs[position].user) 0 else 1
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val v = LayoutInflater.from(parent.context).inflate(if (type == 0) R.layout.item_user else R.layout.item_ai, parent, false)
            return object : RecyclerView.ViewHolder(v) {}
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, p: Int) {
            val m = cur.msgs[p]; val v = h.itemView
            val t = v.findViewById<TextView>(R.id.t)
            if (m.user) {
                val pic = v.findViewById<ImageView>(R.id.uimg)
                val ip = m.imgAttach
                if (ip != null) {
                    pic.visibility = View.VISIBLE; pic.setImageBitmap(BitmapFactory.decodeFile(ip))
                    pic.clipToOutline = true
                    pic.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, o: Outline) { o.setRoundRect(0, 0, view.width, view.height, dp(16).toFloat()) } }
                } else pic.visibility = View.GONE
                t.text = (if (m.fileName != null) "📎 ${m.fileName}\n" else "") + m.text; return
            }
            val st = shown(m.text)
            if (st.isBlank()) {
                t.visibility = if (m.loading) View.VISIBLE else View.GONE
                t.alpha = .6f
                t.text = when {
                    !ready -> "Connecting to Perchance…"
                    m.wantsImage || m.genning -> "Creating image…"
                    else -> "Thinking…"
                }
            } else {
                t.visibility = View.VISIBLE; t.alpha = 1f
                md.setMarkdown(t, if (m.genning && m.image == null) st + "\n\n*Creating image…*" else st)
            }

            val img = v.findViewById<ImageView>(R.id.img)
            val path = m.image
            if (path != null) {
                img.visibility = View.VISIBLE
                img.setImageBitmap(BitmapFactory.decodeFile(path))
                img.clipToOutline = true
                img.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, o: Outline) { o.setRoundRect(0, 0, view.width, view.height, dp(16).toFloat()) }
                }
            } else img.visibility = View.GONE

            v.findViewById<View>(R.id.actions).visibility = if (m.loading) View.GONE else View.VISIBLE
            v.findViewById<View>(R.id.copy).apply {
                visibility = if (shown(m.text).isBlank()) View.GONE else View.VISIBLE
                setOnClickListener { copy(m.text) }
            }
            v.findViewById<TextView>(R.id.speak).apply {
                visibility = if (shown(m.text).isBlank()) View.GONE else View.VISIBLE
                text = if (speakingMsg === m) "Stop" else "Speak"
                setOnClickListener { toggleSpeak(m) }
            }
            v.findViewById<View>(R.id.save).apply {
                visibility = if (path != null) View.VISIBLE else View.GONE
                setOnClickListener { path?.let { saveImage(it) } }
            }
            v.findViewById<View>(R.id.retry).apply {
                visibility = if (p == cur.msgs.size - 1 && !busy) View.VISIBLE else View.GONE
                setOnClickListener { retry() }
            }
        }
    }

    inner class ChatListAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = chats.size
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val tv = TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(-1, dp(44)); gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(24), 0, dp(24), 0); setTextColor(0xFFE3E3E3.toInt()); textSize = 15f
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setBackgroundResource(R.drawable.bg_row)
            }
            return object : RecyclerView.ViewHolder(tv) {}
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, p: Int) {
            val c = chats[p]
            (h.itemView as TextView).apply {
                text = c.title; isActivated = c === cur
                setOnClickListener { openChat(c) }
                setOnLongClickListener { deleteChat(c); true }
            }
        }
    }
}
