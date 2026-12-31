package com.perchat.app

/** One thing the AI asked to do with its files. [at] is its position in the reply, so they run in order. */
class FileOp(val op: String, val args: List<String>, val content: String = "", val edits: List<Pair<String, String>> = emptyList(), val at: Int = 0) {
    val path get() = args.firstOrNull() ?: ""
    fun label() = if (op in FileOps.blocks) "[[$op: $path]] (${content.count { it == '\n' }} lines)" else "[[FS: " + (listOf(op.lowercase()) + args).joinToString(" | ") + "]]"
}

class Edit(val line: Int, val old: String, val new: String)

/** What the chat shows about one file being written or edited. */
class FileCard(val kind: String, val path: String, val body: String, val edits: List<Edit> = emptyList(), var status: String = "", val live: Boolean = false) {
    fun lines() = if (body.isEmpty()) 0 else body.removeSuffix("\n").count { it == '\n' } + 1
}

/**
 * Reads the file tags out of a reply:
 * `[[FS: op | arg | arg]]`, `[[WRITE: path]] … [[/WRITE]]`, `[[APPEND: path]] … [[/APPEND]]`,
 * `[[EDIT: path]] [[FIND]] … [[REPLACE]] … [[/EDIT]]`. Pure Kotlin.
 */
object FileOps {
    val blocks = setOf("WRITE", "APPEND", "EDIT")
    private val opts = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private val blockRe = Regex("""\[\[\s*(WRITE|APPEND|EDIT)\s*:\s*([^\]\n]+?)\s*\]\](.*?)\[\[\s*/\s*\1\s*\]\]""", opts)
    private val openRe = Regex("""\[\[\s*(WRITE|APPEND|EDIT)\s*:\s*([^\]\n]*)\]?\]?""", RegexOption.IGNORE_CASE)
    private val oneRe = Regex("""\[\[\s*FS\s*:\s*(.*?)\s*\]\]""", opts)
    private val findRe = Regex("""\[\[\s*FIND\s*\]\](.*?)\[\[\s*REPLACE\s*\]\](.*?)(?=\[\[\s*FIND\s*\]\]|\z)""", opts)
    private const val MAX_OPS = 30

    /** Removes code fences (and the "Copy code" line chat websites add) around a block's content. */
    fun unfence(raw: String): String {
        var lines = raw.replace("\r\n", "\n").split("\n")
        fun trim() { lines = lines.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() } }
        trim()
        if (lines.size >= 2 && lines.first().trimStart().startsWith("```") && lines.last().trim() == "```") lines = lines.subList(1, lines.size - 1)
        else {
            val copy = lines.take(3).indexOfFirst { it.trim().equals("Copy code", true) || it.trim().equals("Copy", true) }
            if (copy >= 0) { lines = lines.drop(copy + 1); trim() }
        }
        return if (lines.isEmpty()) "" else lines.joinToString("\n") + "\n"
    }

    /** Returns the operations in order, and the reply with all file tags removed. */
    fun extract(reply: String): Pair<List<FileOp>, String> {
        val ops = ArrayList<FileOp>()
        val gone = ArrayList<IntRange>()
        // blank out what has been taken (same length, so positions stay valid)
        val rest = StringBuilder(reply)
        fun take(r: IntRange) { gone.add(r); for (i in r) rest.setCharAt(i, ' ') }
        blockRe.findAll(reply).forEach { m ->
            val kind = m.groupValues[1].uppercase()
            val path = m.groupValues[2]
            val body = m.groupValues[3]
            ops.add(
                if (kind == "EDIT") FileOp(kind, listOf(path), edits = findRe.findAll(body).map { unfence(it.groupValues[1]) to unfence(it.groupValues[2]) }.toList(), at = m.range.first)
                else FileOp(kind, listOf(path), unfence(body), at = m.range.first)
            )
            take(m.range)
        }
        // a block that was never closed: nothing is written, and the AI is told
        openRe.find(rest)?.let { m ->
            val kind = m.groupValues[1].uppercase()
            val path = m.groupValues[2].trim().trim(']')
            val body = rest.substring(m.range.last + 1).trim()
            // only the closing tag is missing, the code block itself is complete: keep it
            val whole = kind != "EDIT" && body.startsWith("```") && body.length > 6 && body.endsWith("\n```")
            ops.add(if (whole) FileOp(kind, listOf(path), unfence(body), at = m.range.first) else FileOp("BROKEN", listOf(path), at = m.range.first))
            take(m.range.first until rest.length)
        }
        oneRe.findAll(rest.toString()).toList().forEach { m ->
            val parts = m.groupValues[1].split('|').map { it.trim() }
            ops.add(FileOp(parts[0].uppercase(), parts.drop(1), at = m.range.first))
            take(m.range)
        }
        val text = StringBuilder()
        var from = 0
        gone.sortedBy { it.first }.forEach { r ->
            if (r.first >= from) text.append(reply, from, r.first)
            from = maxOf(from, r.last + 1)
        }
        text.append(reply.substring(minOf(from, reply.length)))
        return ops.sortedBy { it.at }.take(MAX_OPS) to text.toString()
    }

    /** The 1-based line where [find] starts in [text], or 0. */
    fun lineOf(text: String, find: String): Int {
        var at = if (find.isBlank()) -1 else text.indexOf(find)
        if (at < 0 && find.isNotBlank()) at = text.indexOf(find.lineSequence().first { it.isNotBlank() })
        return if (at < 0) 0 else text.substring(0, at).count { it == '\n' } + 1
    }

    // a block's text while it is still arriving
    private fun partialBody(raw: String): String {
        var t = raw.replace("\r\n", "\n").trimStart('\n', ' ')
        if (t.startsWith("```") || t.startsWith("Copy code")) t = t.substringAfter('\n', "")
        if (t.startsWith("```")) t = t.substringAfter('\n', "")
        val end = t.trimEnd()
        return if (end.endsWith("\n```")) end.dropLast(3) else t
    }

    /** The file blocks of a reply that is still streaming; the last one may be unfinished. [read] gives a file's current text. */
    fun live(reply: String, read: (String) -> String?): List<FileCard> {
        fun card(kind: String, path: String, raw: String, open: Boolean): FileCard {
            if (kind != "EDIT") return FileCard(kind, path, if (open) partialBody(raw) else unfence(raw), live = true)
            val old = read(path) ?: ""
            fun clean(s: String) = if (open) partialBody(s.substringBefore("[[")) else unfence(s)
            var edits = findRe.findAll(raw).map { val f = clean(it.groupValues[1]); Edit(lineOf(old, f), f, clean(it.groupValues[2])) }.toList()
            // still typing the FIND part
            if (edits.isEmpty()) {
                val f = clean(raw.substringAfter("[[FIND]]", ""))
                if (f.isNotBlank()) edits = listOf(Edit(lineOf(old, f), f, ""))
            }
            return FileCard(kind, path, "", edits, live = true)
        }
        val out = ArrayList<FileCard>()
        val rest = StringBuilder(reply)
        blockRe.findAll(reply).forEach { m ->
            out.add(card(m.groupValues[1].uppercase(), m.groupValues[2], m.groupValues[3], false))
            for (i in m.range) rest.setCharAt(i, ' ')
        }
        openRe.find(rest)?.let { m ->
            val path = m.groupValues[2].trim().trim(']')
            if (path.isNotEmpty() && m.value.endsWith("]]")) out.add(card(m.groupValues[1].uppercase(), path, rest.substring(m.range.last + 1), true))
        }
        return out
    }

    /** True when a reply stops inside a code block. */
    fun openFence(text: String) = Regex("```").findAll(text).count() % 2 == 1

    // where the unfinished file block or code block begins, or -1
    private fun openAt(partial: String): Int {
        val block = openRe.findAll(partial).lastOrNull()
        if (block != null && !Regex("""\[\[\s*/\s*${block.groupValues[1]}\s*\]\]""", RegexOption.IGNORE_CASE).containsMatchIn(partial.substring(block.range.first))) return block.range.last
        return if (openFence(partial)) partial.lastIndexOf("```") + 2 else -1
    }

    /** For a reply cut off inside code: the part to keep, ending on a whole line. Plain text is left as it is. */
    fun keepLines(partial: String): String {
        val at = openAt(partial)
        if (at < 0) return partial
        val nl = partial.lastIndexOf('\n')
        return if (nl > at) partial.substring(0, nl + 1) else partial.trimEnd() + "\n"
    }

    private val fenceRe = Regex("""^```[\w+#.-]*$""")
    private val chatterRe = Regex("""^(sure|here|okay|ok|certainly|continuing|continuation|of course|my apologies|apologies|sorry)\b.*[:.!…]$""", RegexOption.IGNORE_CASE)

    /** Joins a cut-off reply ([partial], from [keepLines]) with what the AI sent to finish it. */
    fun stitch(partial: String, more: String): String {
        if (openAt(partial) < 0) return partial + more
        // null: a plain code block in the chat, not a file
        val open = openRe.findAll(partial).lastOrNull()
        var lines = more.replace("\r\n", "\n").split("\n")
        // it started the same block again from the top: the new one replaces the cut one
        val joined = lines.joinToString("\n")
        if (open != null) openRe.find(joined)?.let { again ->
            if (again.groupValues[2].trim().trim(']') == open.groupValues[2].trim().trim(']'))
                return partial.substring(0, open.range.first) + joined.substring(again.range.first)
        }
        // small talk and a fresh code fence in front of the rest
        lines = lines.dropWhile { it.isBlank() || chatterRe.matches(it.trim()) }
        val first = lines.firstOrNull()?.trim() ?: ""
        // (in a chat code block a bare ``` is the real end of the code, so only one that names a language is dropped)
        if (fenceRe.matches(first) && (first.length > 3 || open != null && lines.drop(1).firstOrNull { it.isNotBlank() }?.trimStart()?.startsWith("[[") == false)) lines = lines.drop(1)
        // lines it repeated from the end of the first part
        val have = partial.removeSuffix("\n").split("\n")
        for (k in minOf(60, have.size, lines.size) downTo 1) {
            val tail = have.takeLast(k)
            if (tail.sumOf { it.trim().length } >= 8 && (0 until k).all { tail[it].trimEnd() == lines[it].trimEnd() }) { lines = lines.drop(k); break }
        }
        return partial + lines.joinToString("\n")
    }

    /** The file a half-streamed reply is writing right now, or null. */
    fun writing(partial: String): String? {
        val open = openRe.findAll(partial).lastOrNull() ?: return null
        val kind = open.groupValues[1]
        val closed = Regex("""\[\[\s*/\s*$kind\s*\]\]""", RegexOption.IGNORE_CASE).find(partial, open.range.first) != null
        return if (closed) null else open.groupValues[2].trim().trim(']').ifEmpty { null }
    }
}
