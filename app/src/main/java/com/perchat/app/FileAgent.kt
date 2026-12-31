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

    private val writes = HashMap<String, Int>()
    /** How often a whole-file rewrite was turned down since [newRequest]: the AI is going round in circles. */
    var refusals = 0
        private set
    fun newRequest() { writes.clear(); refusals = 0 }

    fun run(op: FileOp, done: (Done) -> Unit) {
        try {
            val p = op.path
            fun need(n: Int) { if (op.args.size < n || op.args.take(n).any { it.isBlank() }) throw IllegalArgumentException("$n argument(s) needed, separated by |") }
            when (op.op) {
                "WRITE" -> {
                    val name = ws.clean(p)
                    val old = if (ws.file(p).isFile) try { ws.text(p) } catch (_: IllegalArgumentException) { null } else null
                    val times = writes[name] ?: 0
                    if (times > 0 && old == op.content) {
                        refusals++
                        done(Done("NOTHING CHANGED: $name already has exactly this content. Do not send it again; reply to the user now."))
                    } else if (times >= 2) {
                        refusals++
                        check(name, old ?: "") { r ->
                            done(Done("NOT WRITTEN: you already wrote all of $name twice. Do not send the whole file again. " +
                                if (r.ok) "The saved file passes the syntax check, so it is finished: reply to the user now."
                                else "Change only the broken lines with [[EDIT: $name]].\n" + r.describe(old ?: "") + around(old ?: "", r)))
                        }
                    } else {
                        val new = ws.write(p, op.content); writes[name] = times + 1
                        checked(p, "${if (new) "Created" else "Saved"} $name", done)
                    }
                }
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
            val next = if (r.method == Report.NONE) "" else if (r.ok) "\nThe file is saved as you sent it. Do not send it again."
                else around(text, r) + "\nFix only these lines with [[EDIT: ${ws.clean(path)}]]. Do not rewrite the whole file."
            done(Done("$what ($lines lines). " + r.describe(text) + next, what + mark))
        }
    }

    /** One file, or every file in a folder. */
    // the real lines around the problems, so the AI can edit them without having the whole file
    private fun around(text: String, r: Report): String {
        if (r.ok) return ""
        val lines = text.split("\n")
        val show = java.util.TreeSet<Int>()
        r.issues.take(3).forEach { i -> for (n in i.line - 3..i.line + 3) if (n in 1..lines.size) show.add(n) }
        return "\nThe file around the problem (the numbers are not part of the file):\n" + show.joinToString("\n") { "$it| ${lines[it - 1].take(200)}" }
    }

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
