package com.perchat.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Web search and page reading for the AI. Plain JDK networking, no API keys. */
object Web {
    class Hit(val title: String, val url: String, var snippet: String)
    class SearchOut(val text: String, val sources: List<Pair<String, String>>)
    class Page(val title: String, val text: String)

    private const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------- networking ----------
    private fun checkHost(host: String) {
        for (a in InetAddress.getAllByName(host)) {
            val b = a.address
            val ula = b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC
            if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.isAnyLocalAddress || ula)
                throw IOException("Blocked address")
        }
    }

    fun fetch(start: String, post: String? = null, maxBytes: Int = 1_500_000): String {
        var url = start.trim()
        if (url.startsWith("http://")) url = "https://" + url.removePrefix("http://")
        if (!url.startsWith("https://")) url = "https://$url"
        var body = post
        for (hop in 0..5) {
            val u = URL(url)
            checkHost(u.host)
            val c = u.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 10000; c.readTimeout = 12000
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.5")
            c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.outputStream.use { it.write(body!!.toByteArray()) }
            }
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without location")
                url = URL(u, loc).toString()
                if (url.startsWith("http://")) url = "https://" + url.removePrefix("http://")
                body = null
                continue
            }
            if (code !in 200..299) throw IOException("HTTP $code")
            val out = ByteArrayOutputStream()
            c.inputStream.use { ins ->
                val buf = ByteArray(16384)
                while (out.size() < maxBytes) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            val bytes = out.toByteArray()
            var cs = Regex("""charset=([\w\-]+)""", RegexOption.IGNORE_CASE).find(c.contentType ?: "")?.groupValues?.get(1)
            if (cs == null) cs = Regex("""<meta[^>]+charset=["']?([\w\-]+)""", RegexOption.IGNORE_CASE)
                .find(String(bytes, 0, minOf(bytes.size, 3000), Charsets.ISO_8859_1))?.groupValues?.get(1)
            return try { String(bytes, charset(cs ?: "UTF-8")) } catch (_: Exception) { String(bytes, Charsets.UTF_8) }
        }
        throw IOException("Too many redirects")
    }

    // ---------- HTML helpers ----------
    private val entities = mapOf(
        "nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "mdash" to "—", "ndash" to "–",
        "hellip" to "…", "rsquo" to "’", "lsquo" to "‘", "ldquo" to "“", "rdquo" to "”", "copy" to "©", "reg" to "®", "euro" to "€",
        "pound" to "£", "deg" to "°", "middot" to "·", "bull" to "•", "laquo" to "«", "raquo" to "»", "times" to "×", "trade" to "™"
    )

    fun decode(s: String): String =
        Regex("""&(#x?[0-9a-fA-F]+|[a-zA-Z]+);""").replace(s) { m ->
            val g = m.groupValues[1]
            when {
                g.startsWith("#x") || g.startsWith("#X") -> g.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                g.startsWith("#") -> g.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
                else -> entities[g] ?: m.value
            }
        }

    private fun stripTags(s: String) = decode(s.replace(Regex("<[^>]+>"), " ")).replace(Regex("\\s+"), " ").trim()

    /** Returns title and readable text of an HTML page. */
    fun htmlToText(html: String): Page {
        val opt = setOf(RegexOption.IGNORE_CASE)
        val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", opt).find(html)?.groupValues?.get(1)?.let { stripTags(it) } ?: ""
        var h = html
        val main = Regex("<(article|main)\\b[^>]*>([\\s\\S]*?)</\\1>", opt).find(h)
        if (main != null && main.groupValues[2].length > 800) h = main.groupValues[2]
        h = h.replace(Regex("<(script|style|noscript|svg|head|nav|footer|aside|form|iframe|template|button)\\b[\\s\\S]*?</\\1>", opt), " ")
        h = h.replace(Regex("<!--[\\s\\S]*?-->"), " ")
        h = h.replace(Regex("<li\\b[^>]*>", opt), "\n• ")
        h = h.replace(Regex("<(br|/p|/div|/li|/tr|/h[1-6]|/section|/article|/table|/ul|/ol|/blockquote)\\b[^>]*>", opt), "\n")
        h = h.replace(Regex("<[^>]+>"), " ")
        h = decode(h)
        val text = h.lines().map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        return Page(title, text)
    }

    fun hostOf(url: String): String = try { URL(url).host.removePrefix("www.") } catch (_: Exception) { url }

    // ---------- search engines ----------
    fun parseDdg(html: String): List<Hit> {
        val out = mutableListOf<Hit>()
        for (m in Regex("""<a\b([^>]*)>([\s\S]*?)</a>""").findAll(html)) {
            val attrs = m.groupValues[1]
            if (attrs.contains("result__a")) {
                var href = Regex("""href="([^"]*)"""").find(attrs)?.groupValues?.get(1) ?: continue
                href = decode(href)
                val real = Regex("""[?&]uddg=([^&]+)""").find(href)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }
                    ?: if (href.startsWith("//")) "https:$href" else href
                if (!real.startsWith("http") || real.contains("duckduckgo.com/y.js")) continue
                out.add(Hit(stripTags(m.groupValues[2]), real, ""))
            } else if (attrs.contains("result__snippet") && out.isNotEmpty() && out.last().snippet.isEmpty()) {
                out.last().snippet = stripTags(m.groupValues[2])
            }
        }
        return out
    }

    fun parseBing(html: String): List<Hit> {
        val out = mutableListOf<Hit>()
        for (blk in html.split(Regex("""<li class="b_algo""")).drop(1)) {
            val a = Regex("""<h2[^>]*>\s*<a[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""").find(blk) ?: continue
            var href = decode(a.groupValues[1])
            if (href.contains("bing.com/ck/a")) {
                val u = Regex("""[?&]u=a1([^&]+)""").find(href)?.groupValues?.get(1)
                if (u != null) href = try { String(java.util.Base64.getUrlDecoder().decode(u)) } catch (_: Exception) { continue }
            }
            if (!href.startsWith("http")) continue
            val sn = Regex("""<p[^>]*>([\s\S]*?)</p>""").find(blk)?.groupValues?.get(1)?.let { stripTags(it) } ?: ""
            out.add(Hit(stripTags(a.groupValues[2]), href, sn))
        }
        return out
    }

    private fun jsonUnescape(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> sb.append('\n'); 't' -> sb.append(' '); '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                    'u' -> if (i + 5 < s.length) { sb.append(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                    else -> sb.append(n)
                }
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    private fun wiki(q: String): List<Hit> {
        val json = fetch("https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=${enc(q)}&gsrlimit=3&prop=extracts&exintro=1&explaintext=1&exlimit=3&format=json")
        val out = mutableListOf<Hit>()
        for (m in Regex("""\{"pageid":\d+,"ns":\d+,"title":"((?:[^"\\]|\\.)*)"[^{}]*?"extract":"((?:[^"\\]|\\.)*)"""").findAll(json)) {
            val t = jsonUnescape(m.groupValues[1])
            out.add(Hit(t + " - Wikipedia", "https://en.wikipedia.org/wiki/" + enc(t.replace(' ', '_')).replace("+", "%20"), jsonUnescape(m.groupValues[2]).take(600)))
        }
        return out
    }

    fun search(q: String): SearchOut {
        var hits: List<Hit> = emptyList()
        val errs = mutableListOf<String>()
        try {
            val html = fetch("https://html.duckduckgo.com/html/", post = "q=${enc(q)}&kl=wt-wt")
            if (!html.contains("anomaly") || html.contains("result__a")) hits = parseDdg(html)
        } catch (e: Exception) { errs.add("DuckDuckGo: ${e.message}") }
        if (hits.isEmpty()) try { hits = parseBing(fetch("https://www.bing.com/search?q=${enc(q)}&setlang=en")) } catch (e: Exception) { errs.add("Bing: ${e.message}") }
        if (hits.isEmpty()) try { hits = wiki(q) } catch (e: Exception) { errs.add("Wikipedia: ${e.message}") }
        if (hits.isEmpty()) return SearchOut("No web results could be loaded for \"$q\" (${errs.joinToString("; ")}).", emptyList())
        hits = hits.distinctBy { it.url }.take(6)

        // read the two best pages for detail (in parallel)
        val pool = Executors.newFixedThreadPool(2)
        val pages = hits.take(2).map { h ->
            pool.submit(Callable { try { val p = htmlToText(fetch(h.url)); p.text.take(3200) } catch (_: Exception) { "" } })
        }.map { try { it.get(14, TimeUnit.SECONDS) } catch (_: Exception) { "" } }
        pool.shutdownNow()

        val date = SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date())
        val sb = StringBuilder("WEB RESULTS for \"$q\" (retrieved $date):\n")
        hits.forEachIndexed { i, h ->
            sb.append("[${i + 1}] ${h.title} - ${h.url}\n")
            if (h.snippet.isNotBlank()) sb.append("    ${h.snippet.take(400)}\n")
        }
        pages.forEachIndexed { i, t ->
            if (t.isNotBlank()) sb.append("\nPAGE TEXT of [${i + 1}] ${hostOf(hits[i].url)}:\n$t\n")
        }
        return SearchOut(sb.toString(), hits.take(5).map { it.title to it.url })
    }

    fun read(url: String): Page {
        val body = fetch(url)
        val p = if (body.trimStart().startsWith("<")) htmlToText(body) else Page("", body.trim())
        return Page(p.title, p.text.take(9000))
    }
}
