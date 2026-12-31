package com.perchat.app

/** One thing the AI asked to do with its files. [at] is its position in the reply, so they run in order. */
class FileOp(val op: String, val args: List<String>, val content: String = "", val edits: List<Pair<String, String>> = emptyList(), val at: Int = 0) {
    val path get() = args.firstOrNull() ?: ""
    fun label() = if (op in FileOps.blocks) "[[$op: $path]] (${content.count { it == '\n' }} lines)" else "[[FS: " + (listOf(op.lowercase()) + args).joinToString(" | ") + "]]"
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
            ops.add(FileOp("BROKEN", listOf(m.groupValues[2].trim().trim(']')), at = m.range.first))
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

    /** The file a half-streamed reply is writing right now, or null. */
    fun writing(partial: String): String? {
        val open = openRe.findAll(partial).lastOrNull() ?: return null
        val kind = open.groupValues[1]
        val closed = Regex("""\[\[\s*/\s*$kind\s*\]\]""", RegexOption.IGNORE_CASE).find(partial, open.range.first) != null
        return if (closed) null else open.groupValues[2].trim().trim(']').ifEmpty { null }
    }
}
