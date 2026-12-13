package com.perchat.app

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Handler
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * Runs JavaScript the AI wrote inside a throw-away WebView that has no network, no files and no access to the app.
 * Infinite loops are stopped by a timeout (the WebView lives in its own process, so the app never freezes).
 */
class Sandbox(private val a: Activity, private val ui: Handler) {
    companion object {
        private const val PAGE = """<!doctype html><html><body><script>
(function(){
  var blocked = function(){ throw new Error('The sandbox has no network access'); };
  window.fetch = blocked; window.XMLHttpRequest = blocked; window.WebSocket = blocked; window.EventSource = blocked;
  try { navigator.sendBeacon = blocked; } catch(e) {}
  var send = function(o){ try { Host.finish(JSON.stringify(o)); } catch(e) {} };
  window.__run = function(code){
    var out = [];
    var fmt = function(a){ if (typeof a === 'string') return a; if (a === undefined) return 'undefined'; try { var s = JSON.stringify(a); return s === undefined ? String(a) : s; } catch(e) { return String(a); } };
    var mk = function(p){ return function(){ out.push(p + Array.prototype.map.call(arguments, fmt).join(' ')); }; };
    var con = { log: mk(''), info: mk(''), debug: mk(''), table: mk(''), warn: mk('warning: '), error: mk('error: ') };
    var done = false;
    var end = function(res, err){
      if (done) return; done = true;
      send({ out: out.join('\n'), result: (res === undefined ? null : fmt(res)), error: err ? String(err && err.message ? err.name + ': ' + err.message : err) : null });
    };
    try {
      var r = (new Function('console', code))(con);
      if (r && typeof r.then === 'function') {
        r.then(function(v){ end(v); }, function(e){ end(undefined, e); });
        setTimeout(function(){ end(undefined, 'async code did not finish in time'); }, 4500);
      } else end(r);
    } catch (e) { end(undefined, e); }
  };
})();
</script></body></html>"""
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun run(code: String, cb: (String) -> Unit) {
        val wv = WebView(a)
        var finished = false
        val timeout = Runnable {
            if (!finished) { finished = true; try { wv.destroy() } catch (_: Exception) {}; cb("Error: the code ran for more than 6 seconds and was stopped (infinite loop?).") }
        }
        wv.settings.apply {
            javaScriptEnabled = true
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
        }
        wv.addJavascriptInterface(object {
            @JavascriptInterface
            fun finish(json: String) {
                ui.post {
                    if (finished) return@post
                    finished = true
                    ui.removeCallbacks(timeout)
                    try { wv.destroy() } catch (_: Exception) {}
                    cb(format(json))
                }
            }
        }, "Host")
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String?) {
                v.evaluateJavascript("__run(" + JSONObject.quote(code) + ")", null)
            }
        }
        ui.postDelayed(timeout, 6000)
        wv.loadDataWithBaseURL(null, PAGE, "text/html", "utf-8", null)
    }

    private fun format(json: String): String = try {
        val o = JSONObject(json)
        val sb = StringBuilder()
        val out = o.optString("out", "")
        sb.append("Console output:\n").append(if (out.isBlank()) "(nothing printed)" else out.take(3000))
        if (!o.isNull("result")) sb.append("\nReturn value: ").append(o.optString("result").take(1000))
        if (!o.isNull("error")) sb.append("\nERROR: ").append(o.optString("error").take(500))
        sb.toString()
    } catch (e: Exception) { "Error reading the result: ${e.message}" }
}
