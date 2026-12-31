package com.perchat.app

/**
 * Carries out the AI's file operations. After every change the file is syntax-checked, so the AI sees its mistakes
 * at once. [check] may answer later (grammar checks run in a WebView); [runJs] runs code in the sandbox.
 */
class FileAgent(
    val ws: Workspace,
    private val check: (path: String, text: String, done: (Report) -> Unit) -> Unit,
    private val runJs: (code: String, done: (String) -> Unit) -> Unit
) {
    /** [result] goes back to the AI, [note] is the short line shown in the chat (null: nothing changed). */
    class Done(val result: String, val note: String? = null)

    fun run(op: FileOp, done: (Done) -> Unit) {
        try {
            val p = op.path
            fun need(n: Int) { if (op.args.size < n || op.args.take(n).any { it.isBlank() }) throw IllegalArgumentException("$n argument(s) needed, separated by |") }
            when (op.op) {
                "WRITE" -> { val new = ws.write(p, op.content); checked(p, "${if (new) "Created" else "Saved"} ${ws.clean(p)}", done) }
                "APPEND" -> { ws.append(p, op.content); checked(p, "Added to ${ws.clean(p)}", done) }
                "EDIT" -> { ws.edit(p, op.edits); checked(p, "Edited ${ws.clean(p)}", done) }
                "BROKEN" -> done(Done("NOT WRITTEN: the block for \"$p\" was never closed (your reply was probably cut off). " +
                    "Send it again with its closing tag; for a long file, write the first part with [[WRITE]] and the rest with [[APPEND]]."))
                "LIST", "LS" -> done(Done(ws.list(p)))
                "READ", "CAT" -> {
                    need(1)
                    val range = op.args.getOrNull(1)?.split('-')?.map { it.trim().toIntOrNull() }
                    done(Done(ws.read(p, range?.getOrNull(0) ?: 1, range?.getOrNull(1) ?: Int.MAX_VALUE)))
                }
                "SEARCH" -> { need(1); done(Done(ws.search(p, op.args.getOrNull(1) ?: ""))) }
                "MKDIR" -> { need(1); ws.mkdir(p); done(Done("Folder ${ws.clean(p)} is ready", "Created folder ${ws.clean(p)}")) }
                "MOVE", "RENAME" -> { need(2); val to = ws.move(p, op.args[1]); done(Done("Moved ${ws.clean(p)} to $to", "Moved ${ws.clean(p)} → $to")) }
                "COPY" -> { need(2); val to = ws.copy(p, op.args[1]); done(Done("Copied ${ws.clean(p)} to $to", "Copied ${ws.clean(p)} → $to")) }
                "DELETE", "RM" -> { need(1); ws.delete(p); done(Done("Deleted ${ws.clean(p)} (undo can restore it)", "Deleted ${ws.clean(p)}")) }
                "UNDO" -> { need(1); val m = ws.undo(p); done(Done(m, m)) }
                "CHECK" -> checkAll(p, done)
                "RUN" -> {
                    need(1)
                    if (SyntaxCheck.language(p) != "javascript") done(Done("RUN failed: only JavaScript files can be run on this phone. Use check for other languages."))
                    else runJs(ws.text(p)) { done(Done("OUTPUT of $p:\n$it", "Ran ${ws.clean(p)}")) }
                }
                else -> done(Done("Unknown file operation \"${op.op.lowercase()}\". Use list, read, search, mkdir, move, copy, delete, undo, check or run."))
            }
        } catch (e: IllegalArgumentException) {
            done(Done("FAILED (${op.op.lowercase()} ${op.path}): ${e.message}"))
        } catch (e: Exception) {
            done(Done("FAILED (${op.op.lowercase()} ${op.path}): ${e.javaClass.simpleName} ${e.message ?: ""}"))
        }
    }

    private fun checked(path: String, what: String, done: (Done) -> Unit) {
        val text = ws.text(path)
        val lines = text.count { it == '\n' }
        check(ws.clean(path), text) { r ->
            val mark = if (r.method == Report.NONE) "" else if (r.ok) " ✓" else " ⚠ ${r.issues.size} syntax problem(s)"
            done(Done("$what ($lines lines). " + r.describe(text), what + mark))
        }
    }

    /** One file, or every file in a folder. */
    fun checkAll(path: String, done: (Done) -> Unit) {
        val top = ws.file(path)
        if (!top.exists()) { done(Done("FAILED: \"$path\" does not exist")); return }
        val files = top.walkTopDown().filter { it.isFile }.map { ws.rel(it) }.sorted().take(60).toList()
        val bad = StringBuilder()
        var good = 0
        var skipped = 0
        fun step(i: Int) {
            if (i >= files.size) {
                val one = top.isFile
                if (one) done(Done(bad.toString().trim()))
                else done(Done("Checked ${files.size} file(s): $good passed, ${files.size - good - skipped} with problems, $skipped not checkable.\n" + bad.toString().take(6000)))
                return
            }
            val f = files[i]
            val text = try { ws.text(f) } catch (_: IllegalArgumentException) { skipped++; if (top.isFile) bad.append("$f is binary or too large to check"); step(i + 1); return }
            check(f, text) { r ->
                if (r.method == Report.NONE) skipped++ else if (r.ok) good++
                if (top.isFile || !r.ok) bad.append("\n").append(f).append(": ").append(r.describe(text))
                step(i + 1)
            }
        }
        step(0)
    }
}
