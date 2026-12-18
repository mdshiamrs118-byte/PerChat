package com.perchat.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject

/**
 * Runs a chat website in a hidden browser: types the message, presses send and reads the reply back from the page.
 * The browser is parked off-screen inside the activity, so it works without any extra permission.
 */
class WebAi(private val act: AppCompatActivity, private val holder: FrameLayout) {
    private val h = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var site: WebSite? = null
    private var pageReady = false
    private var loadCb: ((Boolean) -> Unit)? = null
    private var busy = false
    private var gen = 0
    private var loadedKey = ""   // what the hidden browser shows: "<chat id>|<url>" of a PerChat chat's site conversation, "" = anything else

    companion object {
        /** Error text: the saved site conversation could not be reopened, so the caller should start a new one. */
        const val GONE = "the saved chat is gone from the site"
        private fun keyOf(chatId: String, url: String) = chatId + "|" + url
    }

    /** Continue a site conversation. [resumeUrl] null = start a new one for this chat. [lastNonce] is the marker of the last reply, used to check the page is the right chat. */
    class Sess(val chatId: String, val resumeUrl: String?, val lastNonce: String?)

    private class PollState { var last = ""; var changedAt = SystemClock.uptimeMillis() }

    fun cancel() { gen++; busy = false; h.removeCallbacksAndMessages(null); loadCb = null }

    /** Where the hidden browser is now (the site conversation's address once it exists). */
    fun currentUrl(): String = try { web?.url ?: "" } catch (_: Exception) { "" }

    fun destroy() {
        cancel()
        loadedKey = ""
        web?.let { holder.removeView(it); try { it.destroy() } catch (_: Exception) {} }
        web = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(): WebView? = try {
        val w = WebView(act)
        val s = w.settings
        s.javaScriptEnabled = true; s.domStorageEnabled = true; s.databaseEnabled = true
        s.loadWithOverviewMode = true; s.useWideViewPort = true; s.mediaPlaybackRequiresUserGesture = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.userAgentString = s.userAgentString.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (!pageReady) {
                    pageReady = true
                    h.postDelayed({ val c = loadCb; loadCb = null; c?.invoke(true) }, 2500)
                }
            }
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) { val c = loadCb; loadCb = null; if (c == null) loadedKey = ""; c?.invoke(false) }
            }
        }
        holder.addView(w, FrameLayout.LayoutParams(-1, -1))
        w.onResume(); w.resumeTimers()
        w
    } catch (_: Throwable) { null }

    private fun loadPage(s: WebSite, url: String, my: Int, cb: ((Boolean) -> Unit)?) {
        var w = web
        if (w == null) { w = create(); if (w == null) { cb?.invoke(false); return }; web = w }
        site = s
        pageReady = false
        loadCb = cb
        w.loadUrl(url)
        h.postDelayed({ if (my == gen && loadCb != null) { val c = loadCb; loadCb = null; c?.invoke(false) } }, 35_000)
    }

    /** Makes the browser show [url]. If it already shows (or is loading) this chat's conversation ([key]), it is not reloaded. */
    private fun ensurePage(s: WebSite, url: String, key: String, my: Int, cb: (Boolean) -> Unit) {
        if (web != null && key.isNotEmpty() && key == loadedKey) {
            if (pageReady) { cb(true); return }
            loadCb = cb   // a warm-up load is still running
            h.postDelayed({ if (my == gen && loadCb != null) { val c = loadCb; loadCb = null; c?.invoke(false) } }, 35_000)
            return
        }
        loadedKey = key
        loadPage(s, url, my, cb)
    }

    /** Opens a chat's saved site conversation in the background so it is ready when the user sends. Does nothing while a request runs. */
    fun warm(s: WebSite, chatId: String, url: String) {
        if (busy) return
        val key = keyOf(chatId, url)
        if (key == loadedKey) return
        loadedKey = key
        loadPage(s, url, gen, null)
    }

    /** True once the page text contains the marker of the last reply, i.e. it really is the conversation we expect. */
    private fun verify(nonce: String, attempt: Int, my: Int, cb: (Boolean) -> Unit) {
        if (my != gen) return
        js("(function(){return document.body&&document.body.innerText.indexOf('PCSTART'+${JSONObject.quote(nonce)})>=0?'Y':'N';})()") { r ->
            if (my != gen) return@js
            if (r == "Y") cb(true)
            else if (attempt < 3) h.postDelayed({ verify(nonce, attempt + 1, my, cb) }, 1500)
            else cb(false)
        }
    }

    private fun unquote(v: String?): String {
        if (v == null || v == "null") return ""
        return try { JSONArray("[$v]").getString(0) } catch (_: Exception) { v }
    }

    private fun js(script: String, cb: (String) -> Unit) {
        val w = web
        if (w == null) { cb(""); return }
        w.evaluateJavascript(script) { cb(unquote(it)) }
    }

    private fun arr(list: List<String>) = JSONArray(list).toString()

    private fun typeScript(text: String, s: WebSite) = """
(function(){
  var TEXT = ${JSONObject.quote(text)};
  function vis(e){var r=e.getBoundingClientRect();var st=getComputedStyle(e);return r.width>20&&r.height>10&&st.visibility!=='hidden'&&st.display!=='none';}
  var sels=${arr(s.inputSel)}.concat(['textarea','div[contenteditable="true"]','[contenteditable="plaintext-only"]','div[role="textbox"]','input[type="text"]']);
  var el=null;
  for(var i=0;i<sels.length&&!el;i++){var l=document.querySelectorAll(sels[i]);for(var j=l.length-1;j>=0;j--){if(vis(l[j])){el=l[j];break;}}}
  if(!el)return 'NO_INPUT';
  el.focus();
  if(el.tagName==='TEXTAREA'||el.tagName==='INPUT'){
    var proto=el.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
    Object.getOwnPropertyDescriptor(proto,'value').set.call(el,TEXT);
    el.dispatchEvent(new Event('input',{bubbles:true}));
  } else {
    document.execCommand('selectAll',false,null);
    var ok=document.execCommand('insertText',false,TEXT);
    if(!ok){el.textContent=TEXT;el.dispatchEvent(new InputEvent('input',{bubbles:true,data:TEXT,inputType:'insertText'}));}
  }
  return 'TYPED';
})()
""".trimIndent()

    private fun sendScript(s: WebSite) = """
(function(){
  function vis(e){var r=e.getBoundingClientRect();var st=getComputedStyle(e);return r.width>8&&r.height>8&&st.visibility!=='hidden'&&st.display!=='none';}
  var sels=${arr(s.sendSel)}.concat(['button[data-testid="send-button"]','button[aria-label*="Send" i]','button[aria-label*="Submit" i]','[role="button"][aria-label*="Send" i]','button[type="submit"]','button[class*="send" i]']);
  for(var i=0;i<sels.length;i++){
    var l=document.querySelectorAll(sels[i]);
    for(var j=l.length-1;j>=0;j--){
      var b=l[j];
      if(vis(b)&&!b.disabled&&b.getAttribute('aria-disabled')!=='true'){b.click();return 'CLICKED';}
    }
  }
  var el=document.activeElement||document.body;
  function ev(t){return new KeyboardEvent(t,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true});}
  el.dispatchEvent(ev('keydown'));el.dispatchEvent(ev('keypress'));el.dispatchEvent(ev('keyup'));
  return 'ENTER';
})()
""".trimIndent()

    // the 1st marker on the page is our own message, the 2nd is the start of the AI's reply
    private fun readScript(nonce: String) = """
(function(){
  var S='PCSTART'+${JSONObject.quote(nonce)}, E='PCEND'+${JSONObject.quote(nonce)};
  var t=document.body.innerText;
  var p=t.indexOf(S); if(p<0) return '';
  var q=t.indexOf(S,p+S.length); if(q<0) return '';
  var from=q+S.length;
  var j=t.indexOf(E,from);
  if(j>=0) return 'D'+t.substring(from,j);
  return 'P'+t.substring(from);
})()
""".trimIndent()

    /**
     * [partial] gets the reply text so far. [done] gets (text, null) on success or (null, error); the error is [GONE] when a
     * saved conversation could not be reopened (nothing was typed, so the caller can safely start a new one).
     * Without [sess] the request gets a fresh site chat (summaries and other side requests).
     */
    fun ask(s: WebSite, prompt: String, nonce: String, timeoutMs: Long, partial: (String) -> Unit, done: (String?, String?) -> Unit, sess: Sess? = null) {
        if (busy) { done(null, "the web AI is still busy with another request"); return }
        busy = true
        val my = ++gen
        val finish = { text: String?, err: String? ->
            if (my == gen) {
                busy = false
                loadedKey = if (text != null && sess != null) keyOf(sess.chatId, currentUrl()) else if (text == null) "" else loadedKey
                done(text, err)
            }
        }
        val resume = sess?.resumeUrl
        val lastNonce = sess?.lastNonce
        val key = if (sess != null && resume != null) keyOf(sess.chatId, resume) else ""
        val send = {
            typeAndSend(s, prompt, 0, my) { err ->
                if (err != null) finish(null, err)
                else poll(nonce, SystemClock.uptimeMillis() + timeoutMs, my, PollState(), partial, finish)
            }
        }
        ensurePage(s, resume ?: s.url, key, my) { ok ->
            if (my != gen) return@ensurePage
            if (!ok) finish(null, if (resume != null) GONE else "the ${s.name} page didn't load")
            else if (resume != null && lastNonce != null)
                verify(lastNonce, 0, my) { found -> if (found) send() else finish(null, GONE) }
            else send()
        }
    }

    private fun typeAndSend(s: WebSite, prompt: String, attempt: Int, my: Int, cb: (String?) -> Unit) {
        if (my != gen) return
        js(typeScript(prompt, s)) { r ->
            if (my != gen) return@js
            when {
                r == "TYPED" -> h.postDelayed({ if (my == gen) js(sendScript(s)) { cb(null) } }, 600)
                attempt < 3 -> h.postDelayed({ typeAndSend(s, prompt, attempt + 1, my, cb) }, 2000)
                else -> cb("couldn't find the chat box on ${s.name}. Log in again in Tools > AI models > Web AIs")
            }
        }
    }

    private fun trimMarker(body: String, marker: String): String {
        for (k in marker.length - 1 downTo 1) if (body.endsWith(marker.substring(0, k))) return body.dropLast(k)
        return body
    }

    private fun poll(nonce: String, deadline: Long, my: Int, st: PollState, partial: (String) -> Unit, finish: (String?, String?) -> Unit) {
        if (my != gen) return
        val now = SystemClock.uptimeMillis()
        if (now > deadline) {
            if (st.last.isNotBlank()) finish(st.last, null) else finish(null, "no reply from the web AI. Are you logged in?")
            return
        }
        js(readScript(nonce)) { r ->
            if (my != gen) return@js
            if (r.isNotEmpty()) {
                val over = r[0] == 'D'
                var body = r.substring(1)
                if (!over) body = trimMarker(body, "PCEND$nonce")
                body = body.trim()
                if (body != st.last) { st.last = body; st.changedAt = now; partial(body) }
                if (over) { finish(body, null); return@js }
                // the AI stopped writing but forgot the end marker
                if (body.isNotEmpty() && now - st.changedAt > 9000) { finish(body, null); return@js }
            }
            h.postDelayed({ poll(nonce, deadline, my, st, partial, finish) }, 700)
        }
    }
}

/** A visible browser so you can log in to a chat website once. The login is shared with the hidden browser. */
class WebLoginUi(private val a: AppCompatActivity, private val site: WebSite, private val onDone: () -> Unit) {
    @SuppressLint("SetJavaScriptEnabled")
    fun show() {
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Pal.bg); setPadding(0, Pal.dp(28), 0, 0) }
        val w = WebView(a)
        w.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            userAgentString = userAgentString.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = WebViewClient()

        val bar = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Pal.dp(8), 0, Pal.dp(12), 0) }
        bar.addView(ImageButton(a).apply {
            setImageResource(R.drawable.ic_close); imageTintList = ColorStateList.valueOf(Pal.text); setBackgroundColor(Color.TRANSPARENT)
            setPadding(Pal.dp(12), Pal.dp(12), Pal.dp(12), Pal.dp(12)); contentDescription = "Close"
            setOnClickListener { dlg.dismiss() }
        }, LinearLayout.LayoutParams(Pal.dp(48), Pal.dp(48)))
        bar.addView(TextView(a).apply {
            text = "Log in to ${site.name}, then tap Done"; textSize = 15f; setTextColor(Pal.text); typeface = Typeface.DEFAULT_BOLD; maxLines = 2
        }, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(TextView(a).apply {
            text = "Done"; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Pal.onColor(Pal.accent)); gravity = Gravity.CENTER
            background = Pal.round(Pal.accent, 20); setPadding(Pal.dp(20), Pal.dp(9), Pal.dp(20), Pal.dp(9))
            setOnClickListener { WebSites.setReady(a, site.id, true); dlg.dismiss(); onDone() }
        })
        root.addView(bar, LinearLayout.LayoutParams(-1, Pal.dp(56)))
        root.addView(w, LinearLayout.LayoutParams(-1, 0, 1f))
        dlg.setContentView(root)
        dlg.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) { if (w.canGoBack()) w.goBack() else dlg.dismiss(); true } else false
        }
        dlg.setOnDismissListener { try { w.destroy() } catch (_: Exception) {} }
        dlg.window?.let { it.statusBarColor = Pal.bg; it.navigationBarColor = Pal.bg }
        dlg.show()
        w.loadUrl(site.url)
    }
}
