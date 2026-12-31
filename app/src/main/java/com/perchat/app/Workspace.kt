package com.perchat.app

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The AI's own folder. Every path is relative to [root] and cannot leave it. Anything that is overwritten or deleted
 * is first copied to [history], so [undo] can bring it back. Errors are thrown as [IllegalArgumentException].
 * Pure Kotlin so it can be unit-tested.
 */
class Workspace(val root: File, private val history: File) {
    companion object {
        const val MAX_FILE = 2_000_000          // bytes the AI or the editor may write into one file
        const val MAX_TOTAL = 300_000_000L
        private const val MAX_IMPORT = 100_000_000L
        private const val KEEP = 400            // undo steps kept
    }

    init { root.mkdirs(); history.mkdirs() }

    private fun fail(msg: String): Nothing = throw IllegalArgumentException(msg)

    /** "" means the workspace itself. */
    fun clean(path: String): String {
        val parts = ArrayList<String>()
        path.trim().trim('"', '\'', '`').replace('\\', '/').split('/').forEach {
            when (it) {
                "", "." -> {}
                ".." -> fail("\"..\" is not allowed in paths")
                else -> { if (it.any { c -> c < ' ' }) fail("bad characters in the path"); parts.add(it) }
            }
        }
        if (parts.firstOrNull() == "workspace") parts.removeAt(0)
        return parts.joinToString("/")
    }

    fun file(path: String): File {
        val f = File(root, clean(path))
        val base = root.canonicalPath
        if (f.canonicalPath != base && !f.canonicalPath.startsWith(base + File.separator)) fail("that path is outside the workspace")
        return f
    }

    fun rel(f: File): String = f.relativeTo(root).path.replace(File.separatorChar, '/')

    private fun existing(path: String): File = file(path).also { if (!it.exists()) fail("\"${clean(path)}\" does not exist") }

    private fun notRoot(path: String): String = clean(path).also { if (it.isEmpty()) fail("a file or folder name is needed") }

    fun size(f: File = root): Long = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun children(path: String = ""): List<File> =
        (file(path).listFiles() ?: emptyArray()).sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))

    fun list(path: String = "", max: Int = 200): String {
        val top = existing(path)
        if (top.isFile) return "${rel(top)} is a file (${top.length()} bytes)"
        val sb = StringBuilder("Contents of /").append(clean(path)).append(":\n")
        var n = 0
        fun walk(dir: File, depth: Int) {
            for (c in children(rel(dir))) {
                if (n++ >= max) return
                sb.append("  ".repeat(depth)).append(c.name)
                if (c.isDirectory) { sb.append("/\n"); if (depth < 6) walk(c, depth + 1) } else sb.append("  (").append(c.length()).append(" B)\n")
            }
        }
        walk(top, 0)
        if (n == 0) sb.append("(empty)") else if (n > max) sb.append("… more not shown; list a subfolder")
        return sb.toString().trimEnd()
    }

    fun text(path: String): String {
        val f = existing(path)
        if (f.isDirectory) fail("\"${clean(path)}\" is a folder")
        if (f.length() > MAX_FILE) fail("\"${clean(path)}\" is too large to open (${f.length()} bytes)")
        val bytes = f.readBytes()
        if (bytes.take(4000).any { it == 0.toByte() }) fail("\"${clean(path)}\" is a binary file")
        return String(bytes, Charsets.UTF_8).replace("\r\n", "\n")
    }

    /** Numbered lines [from]..[to], cut off at [maxChars]. */
    fun read(path: String, from: Int = 1, to: Int = Int.MAX_VALUE, maxChars: Int = 8000): String {
        val lines = text(path).removeSuffix("\n").split("\n")
        val a = from.coerceIn(1, lines.size)
        val b = minOf(to, lines.size).coerceAtLeast(a)
        val sb = StringBuilder("${clean(path)} (${lines.size} lines)\n")
        var i = a
        while (i <= b) {
            val line = "$i| ${lines[i - 1].take(600)}\n"
            if (sb.length + line.length > maxChars) { sb.append("… cut here. Read the rest with [[FS: read | ${clean(path)} | $i-$b]]"); break }
            sb.append(line); i++
        }
        return sb.toString().trimEnd()
    }

    private fun room(extra: Long) { if (size() + extra > MAX_TOTAL) fail("the workspace is full; delete something first") }

    private fun parentFor(f: File) {
        val p = f.parentFile ?: return
        if (!p.isDirectory && !p.mkdirs()) fail("can't create the folder \"${rel(p)}\" (is a file in the way?)")
    }

    /** Creates or replaces a file. Returns true if it is new. */
    fun write(path: String, content: String): Boolean {
        val p = notRoot(path)
        val f = file(p)
        if (f.isDirectory) fail("\"$p\" is a folder")
        val bytes = content.toByteArray()
        if (bytes.size > MAX_FILE) fail("that is too large for one file")
        room(bytes.size.toLong())
        val isNew = !f.exists()
        snapshot(p)
        parentFor(f)
        f.writeBytes(bytes)
        return isNew
    }

    fun append(path: String, content: String) {
        val f = file(notRoot(path))
        write(path, (if (f.isFile) text(path) else "") + content)
    }

    /** Replaces each [find] with its replacement. All must match exactly once, otherwise nothing changes. */
    fun edit(path: String, edits: List<Pair<String, String>>) {
        if (edits.isEmpty()) fail("the edit has no [[FIND]] / [[REPLACE]] parts")
        var t = text(path)
        edits.forEachIndexed { i, (find, repl) ->
            val which = if (edits.size > 1) "edit ${i + 1}: " else ""
            if (find.isEmpty()) fail(which + "the FIND text is empty")
            val first = t.indexOf(find)
            if (first >= 0) {
                if (t.indexOf(find, first + 1) >= 0) fail(which + "the FIND text appears more than once; include more surrounding lines")
                t = t.substring(0, first) + repl + t.substring(first + find.length)
            } else {
                // same lines apart from trailing spaces
                val have = t.split("\n")
                val want = find.removeSuffix("\n").split("\n")
                val hits = (0..have.size - want.size).filter { s -> want.indices.all { have[s + it].trimEnd() == want[it].trimEnd() } }
                if (hits.size != 1) fail(which + if (hits.isEmpty()) "the FIND text was not found; read the file again and copy it exactly" else "the FIND text appears more than once; include more surrounding lines")
                val out = have.subList(0, hits[0]) + repl.removeSuffix("\n").split("\n") + have.subList(hits[0] + want.size, have.size)
                t = out.joinToString("\n")
            }
        }
        write(path, t)
    }

    fun mkdir(path: String) {
        val f = file(notRoot(path))
        if (f.isFile) fail("a file with that name exists")
        if (!f.isDirectory && !f.mkdirs()) fail("couldn't create the folder")
    }

    private fun target(from: File, to: String): File {
        var dest = file(notRoot(to))
        if (dest.isDirectory) dest = File(dest, from.name)
        if (dest.exists()) fail("\"${rel(dest)}\" already exists")
        if (dest.canonicalPath.startsWith(from.canonicalPath + File.separator)) fail("a folder can't go inside itself")
        parentFor(dest)
        return dest
    }

    fun move(from: String, to: String): String {
        val src = existing(notRoot(from))
        val dest = target(src, to)
        snapshot(rel(src))
        snapshot(rel(dest))
        if (!src.renameTo(dest)) fail("couldn't move it")
        return rel(dest)
    }

    fun copy(from: String, to: String): String {
        val src = existing(notRoot(from))
        val dest = target(src, to)
        room(size(src))
        snapshot(rel(dest))
        src.copyRecursively(dest)
        return rel(dest)
    }

    fun delete(path: String) {
        val p = notRoot(path)
        val f = existing(p)
        snapshot(p)
        if (!f.deleteRecursively()) fail("couldn't delete it")
    }

    // ---------- undo ----------
    // history/<number>/path holds the workspace path, history/<number>/data what was there (absent: nothing was there)
    private fun steps() = (history.listFiles() ?: emptyArray()).filter { it.isDirectory && it.name.toLongOrNull() != null }.sortedBy { it.name.toLong() }

    private fun snapshot(path: String) {
        val all = steps()
        val next = (all.lastOrNull()?.name?.toLong() ?: 0L) + 1
        val dir = File(history, next.toString()).apply { mkdirs() }
        File(dir, "path").writeText(clean(path))
        val f = file(path)
        if (f.exists()) f.copyRecursively(File(dir, "data"))
        all.take((all.size - KEEP).coerceAtLeast(0)).forEach { it.deleteRecursively() }
    }

    /** Puts [path] back the way it was before its latest change. */
    fun undo(path: String): String {
        val p = notRoot(path)
        val step = steps().lastOrNull { File(it, "path").readText() == p } ?: fail("there is nothing to undo for \"$p\"")
        val f = file(p)
        val data = File(step, "data")
        f.deleteRecursively()
        val msg = if (data.exists()) { parentFor(f); data.copyRecursively(f); "Restored $p" } else "Removed $p (it did not exist before)"
        step.deleteRecursively()
        return msg
    }

    // ---------- version history ----------
    class Version(val id: String, val time: Long, val text: String)

    /** Earlier contents of a file, newest first, without the current one or repeats. */
    fun versions(path: String): List<Version> {
        val p = notRoot(path)
        var last = file(p).takeIf { it.isFile && it.length() <= MAX_FILE }?.readText()
        val out = ArrayList<Version>()
        for (step in steps().asReversed()) {
            val note = File(step, "path")
            val data = File(step, "data")
            if (note.readText() != p || !data.isFile || data.length() > MAX_FILE) continue
            val bytes = data.readBytes()
            if (bytes.take(4000).any { it == 0.toByte() }) continue
            val t = String(bytes, Charsets.UTF_8)
            if (t != last) out.add(Version(step.name, note.lastModified(), t))
            last = t
        }
        return out
    }

    /** Brings an earlier version back. What is there now stays in the history. */
    fun restore(path: String, id: String) {
        val v = versions(path).firstOrNull { it.id == id } ?: fail("that version is gone")
        write(path, v.text)
    }

    // ---------- search, zip ----------
    fun search(query: String, path: String = "", max: Int = 60): String {
        if (query.isBlank()) fail("nothing to search for")
        val hits = ArrayList<String>()
        for (f in existing(path).walkTopDown()) {
            if (hits.size >= max) break
            if (!f.isFile) continue
            if (f.name.contains(query, true)) hits.add("${rel(f)} (name)")
            val t = try { text(rel(f)) } catch (_: Exception) { continue }
            t.split("\n").forEachIndexed { i, line -> if (hits.size < max && line.contains(query, true)) hits.add("${rel(f)}:${i + 1}: ${line.trim().take(160)}") }
        }
        return if (hits.isEmpty()) "Nothing matches \"$query\"" else "Matches for \"$query\":\n" + hits.joinToString("\n")
    }

    fun zip(path: String, out: OutputStream) {
        val top = existing(path)
        ZipOutputStream(out).use { z ->
            for (f in top.walkTopDown()) {
                if (!f.isFile) continue
                z.putNextEntry(ZipEntry(if (top.isFile) f.name else f.relativeTo(top).path.replace(File.separatorChar, '/')))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    /** A name in [dir] that is not taken yet: "a.txt", "a (2).txt" … */
    fun freeName(dir: String, name: String): String {
        val safe = name.replace(Regex("""[/\\\u0000-\u001f]"""), "_").trim().let { if (it.isEmpty() || it == "." || it == "..") "file" else it }
        val dot = safe.lastIndexOf('.').let { if (it <= 0) safe.length else it }
        var n = safe
        var i = 2
        while (file(if (dir.isEmpty()) n else "$dir/$n").exists()) n = safe.substring(0, dot) + " (${i++})" + safe.substring(dot)
        return if (clean(dir).isEmpty()) n else clean(dir) + "/" + n
    }

    fun importFile(dir: String, name: String, input: InputStream): String {
        val p = freeName(dir, name)
        val f = file(p)
        parentFor(f)
        f.outputStream().use { o -> copyLimited(input, o, minOf(MAX_IMPORT, MAX_TOTAL - size())) }
        return p
    }

    /** Unpacks a zip into a new folder named after it. */
    fun importZip(dir: String, name: String, input: InputStream): String {
        val folder = freeName(dir, name.removeSuffix(".zip").removeSuffix(".ZIP"))
        mkdir(folder)
        var left = minOf(MAX_IMPORT, MAX_TOTAL - size())
        var count = 0
        ZipInputStream(input).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (++count > 5000) fail("that zip has too many files")
                val f = try { file("$folder/${clean(e.name)}") } catch (_: IllegalArgumentException) { continue }   // entries that point outside
                if (e.isDirectory) f.mkdirs() else { parentFor(f); left -= f.outputStream().use { copyLimited(z, it, left) } }
            }
        }
        return folder
    }

    private fun copyLimited(i: InputStream, o: OutputStream, max: Long): Long {
        val buf = ByteArray(16384)
        var n = 0L
        while (true) {
            val r = i.read(buf)
            if (r < 0) return n
            n += r
            if (n > max) fail("that is too large to import")
            o.write(buf, 0, r)
        }
    }
}
