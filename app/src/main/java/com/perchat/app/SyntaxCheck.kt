package com.perchat.app

import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

class Issue(val line: Int, val col: Int, val msg: String)

/** [method] says how much was verified, so nobody mistakes a bracket count for a compiler. */
class Report(val lang: String, val method: String, val issues: List<Issue>) {
    val ok get() = issues.isEmpty()

    fun describe(text: String): String {
        if (method == NONE) return "Syntax: not checked ($lang has no checker)"
        if (ok) return "Syntax: OK ($lang, $method)"
        val lines = text.split("\n")
        return "Syntax: ${issues.size} problem(s) ($lang, $method)\n" + issues.take(8).joinToString("\n") {
            val src = lines.getOrNull(it.line - 1)?.trim()?.take(140) ?: ""
            "line ${it.line}, column ${it.col}: ${it.msg}" + (if (src.isNotEmpty()) "\n    > $src" else "")
        }
    }

    companion object { const val NONE = "none" }
}

/** Language detection and the checkers written in Kotlin. Grammar-based checks live in [GrammarChecker]. Pure Kotlin. */
object SyntaxCheck {
    private val byExt = mapOf(
        "py" to "python", "pyw" to "python", "js" to "javascript", "mjs" to "javascript", "cjs" to "javascript", "jsx" to "javascript",
        "ts" to "typescript", "mts" to "typescript", "cts" to "typescript", "tsx" to "tsx", "java" to "java", "kt" to "kotlin", "kts" to "kotlin",
        "c" to "c", "h" to "c", "cpp" to "cpp", "cc" to "cpp", "cxx" to "cpp", "hpp" to "cpp", "hh" to "cpp", "cs" to "c_sharp",
        "go" to "go", "rs" to "rust", "php" to "php", "css" to "css", "scss" to "scss", "less" to "less", "yaml" to "yaml", "yml" to "yaml",
        "toml" to "toml", "sh" to "bash", "bash" to "bash", "swift" to "swift", "rb" to "ruby", "dart" to "dart",
        "gradle" to "groovy", "groovy" to "groovy", "json" to "json", "mcmeta" to "json", "webmanifest" to "json", "ipynb" to "json",
        "geojson" to "json", "jsonl" to "jsonl", "xml" to "xml", "svg" to "xml", "plist" to "xml", "html" to "html", "htm" to "html",
        "vue" to "html", "csv" to "csv", "tsv" to "tsv", "sql" to "sql", "md" to "markdown", "txt" to "text"
    )

    /** Languages with a bundled grammar. */
    val grammars = setOf("python", "javascript", "typescript", "tsx", "java", "c", "cpp", "c_sharp", "go", "rust", "php", "css", "yaml", "toml", "bash", "swift")

    /** Grammars that sometimes reject valid code (macros, newer syntax). */
    val approximate = setOf("c", "cpp", "c_sharp", "rust", "php", "css", "bash", "swift", "typescript", "tsx")

    private val bracketOnly = setOf("kotlin", "scss", "less", "ruby", "dart", "groovy", "sql")

    fun language(path: String): String {
        val name = path.substringAfterLast('/').lowercase()
        return byExt[name.substringAfterLast('.', "")] ?: name.substringAfterLast('.', "plain")
    }

    /** Checks that need no grammar. Null when [lang] has a grammar instead. */
    fun local(lang: String, text: String): Report? = when (lang) {
        "json" -> Report(lang, "full JSON parser", listOfNotNull(json(text)))
        "jsonl" -> Report(lang, "full JSON parser", text.split("\n").mapIndexedNotNull { i, l ->
            if (l.isBlank()) null else json(l)?.let { Issue(i + 1, it.col, it.msg) }
        }.take(8))
        "xml" -> Report(lang, "full XML parser", listOfNotNull(xml(text)))
        "html" -> Report(lang, "tag structure check", html(text))
        "csv" -> Report(lang, "column check", table(text, ','))
        "tsv" -> Report(lang, "column check", table(text, '\t'))
        in grammars -> null
        in bracketOnly -> fallback(lang, text)
        else -> Report(lang, Report.NONE, emptyList())
    }

    fun fallback(lang: String, text: String) = Report(lang, "brackets and quotes only", listOfNotNull(brackets(lang, text)))

    // ---------- JSON ----------
    private class Bad(val at: Int, val why: String) : RuntimeException()

    fun json(s: String): Issue? {
        var i = 0
        fun bad(why: String): Nothing = throw Bad(i, why)
        fun space() { while (i < s.length && s[i] in " \t\r\n") i++ }
        fun string() {
            i++
            while (true) {
                if (i >= s.length) bad("the string is never closed")
                val c = s[i]
                if (c == '"') { i++; return }
                if (c < ' ') bad("line break or control character inside a string")
                if (c == '\\') {
                    val n = s.getOrNull(i + 1) ?: bad("the string is never closed")
                    if (n == 'u') {
                        if (i + 6 > s.length || s.substring(i + 2, i + 6).any { Character.digit(it, 16) < 0 }) bad("bad \\u escape")
                        i += 4
                    } else if (n !in "\"\\/bfnrt") bad("unknown escape \\$n")
                    i++
                }
                i++
            }
        }
        val number = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")
        fun value(depth: Int) {
            if (depth > 400) bad("nested too deeply")
            space()
            val c = s.getOrNull(i) ?: bad("the file ends where a value is expected")
            when {
                c == '"' -> string()
                c == '{' || c == '[' -> {
                    val end = if (c == '{') '}' else ']'
                    i++; space()
                    if (s.getOrNull(i) == end) { i++; return }
                    while (true) {
                        space()
                        if (c == '{') {
                            if (s.getOrNull(i) != '"') bad(if (s.getOrNull(i) == end) "trailing comma" else "a property name in double quotes is expected")
                            string(); space()
                            if (s.getOrNull(i) != ':') bad("':' expected after the property name")
                            i++
                        } else if (s.getOrNull(i) == end) bad("trailing comma")
                        value(depth + 1); space()
                        when (s.getOrNull(i)) {
                            ',' -> i++
                            end -> { i++; return }
                            else -> bad("',' or '$end' expected")
                        }
                    }
                }
                s.startsWith("true", i) || s.startsWith("null", i) -> i += 4
                s.startsWith("false", i) -> i += 5
                else -> i += number.matchAt(s, i)?.value?.length ?: bad(if (c == '\'') "strings need double quotes" else if (c == '/') "JSON has no comments" else "unexpected '$c'")
            }
        }
        return try {
            value(0); space()
            if (i < s.length) bad("extra content after the end of the JSON")
            null
        } catch (e: Bad) { issueAt(s, e.at, e.why) }
    }

    private fun issueAt(s: String, at: Int, msg: String): Issue {
        val p = at.coerceIn(0, s.length)
        val before = s.substring(0, p)
        return Issue(before.count { it == '\n' } + 1, p - before.lastIndexOf('\n'), msg)
    }

    // ---------- XML ----------
    fun xml(s: String): Issue? = try {
        val handler = object : DefaultHandler() {
            override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))   // never fetch anything
            override fun fatalError(e: SAXParseException) { throw e }
            override fun error(e: SAXParseException) { throw e }
        }
        SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(s)), handler)
        null
    } catch (e: SAXParseException) {
        Issue(e.lineNumber.coerceAtLeast(1), e.columnNumber.coerceAtLeast(1), e.message ?: "invalid XML")
    } catch (e: Exception) { Issue(1, 1, e.message ?: "invalid XML") }

    // ---------- HTML ----------
    private val void = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr", "param")
    private val optional = setOf("p", "li", "dt", "dd", "tr", "td", "th", "thead", "tbody", "tfoot", "option", "optgroup", "html", "head", "body", "colgroup", "rp", "rt")

    fun html(s: String): List<Issue> {
        val out = ArrayList<Issue>()
        val open = ArrayList<Pair<String, Int>>()
        var i = 0
        while (i < s.length && out.size < 8) {
            if (s[i] != '<') { i++; continue }
            val start = i
            if (s.startsWith("<!--", i)) {
                val e = s.indexOf("-->", i + 4)
                if (e < 0) { out.add(issueAt(s, i, "comment is never closed")); break }
                i = e + 3; continue
            }
            val closing = s.getOrNull(i + 1) == '/'
            var j = i + if (closing) 2 else 1
            val first = s.getOrNull(j)
            if (first == null || !(first.isLetter() || first == '!' || first == '?')) { i++; continue }   // a plain "<" in text
            while (j < s.length && (s[j].isLetterOrDigit() || s[j] in "-:!?")) j++
            val tag = s.substring(i + if (closing) 2 else 1, j).lowercase()
            var quote = ' '
            var prev = ' '
            while (j < s.length) {
                val c = s[j]
                if (quote != ' ') { if (c == quote) quote = ' ' }
                else if ((c == '"' || c == '\'') && prev == '=') quote = c
                else if (c == '>') break
                if (!c.isWhitespace()) prev = c
                j++
            }
            if (j >= s.length) { out.add(issueAt(s, start, if (quote != ' ') "attribute quote is never closed in <$tag>" else "<$tag is never closed with '>'")); break }
            i = j + 1
            if (tag.startsWith("!") || tag.startsWith("?")) continue
            if (closing) {
                if (tag in void) continue
                val at = open.indexOfLast { it.first == tag }
                if (at < 0) { if (tag !in optional) out.add(issueAt(s, start, "</$tag> has no opening <$tag>")); continue }
                open.subList(at + 1, open.size).filter { it.first !in optional }.reversed().forEach { out.add(issueAt(s, it.second, "<${it.first}> is not closed before </$tag>")) }
                while (open.size > at) open.removeAt(open.size - 1)
            } else if (tag !in void && s[j - 1] != '/') {
                if (tag == "script" || tag == "style") {
                    val e = s.indexOf("</$tag", i, true)
                    if (e < 0) { out.add(issueAt(s, start, "<$tag> is never closed")); break }
                    open.add(tag to start); i = e
                } else open.add(tag to start)
            }
        }
        if (out.isEmpty()) open.filter { it.first !in optional }.take(8).forEach { out.add(issueAt(s, it.second, "<${it.first}> is never closed")) }
        return out
    }

    /** The code inside <script> and <style> tags: (language, first line, code). */
    fun embedded(s: String): List<Triple<String, Int, String>> =
        Regex("""<(script|style)\b([^>]*)>(.*?)</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(s).mapNotNull { m ->
            val tag = m.groupValues[1].lowercase(); val attrs = m.groupValues[2].lowercase(); val code = m.groups[3]!!
            val type = Regex("""type\s*=\s*["']?([^"'\s>]+)""").find(attrs)?.groupValues?.get(1)
            if (code.value.isBlank() || (tag == "script" && type != null && type != "module" && !type.contains("javascript"))) null
            else Triple(if (tag == "style") "css" else "javascript", s.substring(0, code.range.first).count { it == '\n' } + 1, code.value)
        }.toList()

    // ---------- CSV ----------
    private fun table(s: String, sep: Char): List<Issue> {
        var line = 1; var rowStart = 1; var cols = 1; var want = -1; var quoted = false; var has = false
        val out = ArrayList<Issue>()
        fun end() {
            if (has) { if (want < 0) want = cols else if (cols != want && out.size < 8) out.add(Issue(rowStart, 1, "row has $cols columns, the first row has $want")) }
            cols = 1; has = false
        }
        for (c in s) {
            if (c == '\n') { line++; if (!quoted) { end(); rowStart = line }; continue }
            if (c != '\r') has = true
            if (c == '"' && sep == ',') quoted = !quoted else if (c == sep && !quoted) cols++
        }
        if (quoted) out.add(Issue(rowStart, 1, "a quoted field is never closed")) else end()
        return out
    }

    // ---------- brackets and quotes ----------
    fun brackets(lang: String, s: String): Issue? {
        val hash = lang == "ruby"
        val slash = lang != "ruby" && lang != "sql"
        val nested = lang == "kotlin"
        val templates = lang == "kotlin" || lang == "dart" || lang == "groovy"
        val stack = ArrayList<Pair<Char, Int>>()
        var i = 0
        fun string(q: String, raw: Boolean): Issue? {
            val start = i
            i += q.length
            while (i < s.length) {
                if (s.startsWith(q, i)) {
                    i += q.length
                    if (q.length == 3) while (i < s.length && s[i] == q[0]) i++   // """a "quoted" word""""
                    return null
                }
                if (s[i] == '\\' && !raw) { i += 2; continue }
                if (templates && q != "'" && s.startsWith("\${", i)) {   // code inside a string, which may hold more strings
                    i += 2
                    var depth = 1
                    while (i < s.length && depth > 0) {
                        when (s[i]) {
                            '"' -> { string("\"", false)?.let { return it }; continue }
                            '\'' -> { string("'", false)?.let { return it }; continue }
                            '{' -> depth++
                            '}' -> depth--
                        }
                        i++
                    }
                    continue
                }
                if (s[i] == '\n' && q.length == 1 && lang != "sql" && lang != "ruby") break
                i++
            }
            return issueAt(s, start, "the quote $q is never closed")
        }
        while (i < s.length) {
            val c = s[i]
            when {
                slash && s.startsWith("//", i) && !(lang == "less" && i > 0 && s[i - 1] == ':') || hash && c == '#' || lang == "sql" && s.startsWith("--", i) -> { while (i < s.length && s[i] != '\n') i++ }
                slash && s.startsWith("/*", i) || lang == "sql" && s.startsWith("/*", i) -> {
                    val start = i
                    var depth = 1
                    i += 2
                    while (i < s.length && depth > 0) {
                        if (s.startsWith("*/", i)) { depth--; i += 2 } else if (nested && s.startsWith("/*", i)) { depth++; i += 2 } else i++
                    }
                    if (depth > 0) return issueAt(s, start, "block comment is never closed")
                }
                s.startsWith("\"\"\"", i) -> string("\"\"\"", true)?.let { return it }
                c == '"' || c == '\'' || c == '`' -> string(c.toString(), false)?.let { return it }
                c == '(' || c == '[' || c == '{' -> { stack.add(c to i); i++ }
                c == ')' || c == ']' || c == '}' -> {
                    val want = when (c) { ')' -> '('; ']' -> '['; else -> '{' }
                    val top = stack.removeLastOrNull() ?: return issueAt(s, i, "'$c' has no matching '$want'")
                    if (top.first != want) return issueAt(s, i, "'$c' closes the '${top.first}' opened on line ${issueAt(s, top.second, "").line}")
                    i++
                }
                else -> i++
            }
        }
        return stack.lastOrNull()?.let { issueAt(s, it.second, "'${it.first}' is never closed") }
    }
}
