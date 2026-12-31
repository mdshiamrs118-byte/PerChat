package com.perchat.app

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The "AI files" screen: browse, edit, check, preview, import and export the AI's workspace. */
class WorkspaceUi(
    private val a: AppCompatActivity,
    private val agent: FileAgent,
    private val importInto: (dir: String, done: () -> Unit) -> Unit,
    private val saveZip: (path: String, name: String) -> Unit,
    private val shareFile: (File) -> Unit,
    private val preview: (String) -> Unit,
    private val fix: (String) -> Unit
) {
    private val ws = agent.ws
    private var dir = ""
    private lateinit var dlg: Dialog
    private val editors = ArrayList<Dialog>()
    /** Closes this screen, for when the person is sent back to the chat. */
    fun closeAll() { editors.forEach { it.dismiss() }; editors.clear(); if (::dlg.isInitialized) dlg.dismiss() }
    private fun dp(v: Int) = Pal.dp(v)
    private fun toast(m: String) = Toast.makeText(a, m, Toast.LENGTH_SHORT).show()

    /** Runs a workspace action and shows its error instead of crashing. */
    private fun attempt(work: () -> Unit) {
        try { work() } catch (e: Exception) { toast(e.message ?: "That didn't work") }
    }

    fun show() {
        dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.setOnKeyListener { _, key, ev ->
            if (key == KeyEvent.KEYCODE_BACK && dir.isNotEmpty()) { if (ev.action == KeyEvent.ACTION_UP) up(); true } else false
        }
        build()
        dlg.show()
    }

    private fun up() { dir = dir.substringBeforeLast('/', ""); build() }

    private fun label(t: String, size: Float, col: Int, bold: Boolean = false) = TextView(a).apply {
        text = t; textSize = size; setTextColor(col); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun chip(t: String, primary: Boolean = false, click: () -> Unit) = label(t, 14f, if (primary) Pal.onColor(Pal.accent) else Pal.text, true).apply {
        background = if (primary) Pal.accentFill(20) else Pal.round(Pal.surface, 20, Pal.stroke, 1)
        setPadding(dp(16), dp(9), dp(16), dp(9))
        setOnClickListener { click() }
    }

    private fun chipRow(vararg chips: View) = HorizontalScrollView(a).apply {
        isHorizontalScrollBarEnabled = false
        val row = LinearLayout(a)
        chips.forEach { row.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) }) }
        setPadding(dp(14), dp(4), dp(14), dp(8))
        addView(row)
    }

    private fun page(title: String, sub: String, back: () -> Unit): LinearLayout {
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = ThemeBackdrop(Pal.def, Pal.density); setPadding(0, dp(28), 0, 0) }
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(16), 0) }
        head.addView(ImageButton(a).apply {
            setImageResource(R.drawable.ic_chev_l); imageTintList = ColorStateList.valueOf(Pal.text)
            setBackgroundColor(Color.TRANSPARENT); setPadding(dp(12), dp(12), dp(12), dp(12))
            contentDescription = "Back"; setOnClickListener { back() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val titles = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(label(title, 19f, Pal.text, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
        titles.addView(label(sub, 12f, Pal.dim).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.START })
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(head, LinearLayout.LayoutParams(-1, dp(56)))
        return root
    }

    private fun bytes(n: Long) = when { n < 1024 -> "$n B"; n < 1_048_576 -> "${n / 1024} KB"; else -> String.format(Locale.US, "%.1f MB", n / 1_048_576.0) }

    // ---------- folder ----------
    private fun build() {
        if (!ws.file(dir).isDirectory) dir = ""
        val root = page(if (dir.isEmpty()) "AI files" else dir.substringAfterLast('/'), "/$dir", { if (dir.isEmpty()) dlg.dismiss() else up() })
        root.addView(chipRow(
            chip("+ File", true) { ask("New file", "name, e.g. app/index.html") { n -> attempt { val p = join(n); if (ws.file(p).exists()) toast("It already exists") else ws.write(p, ""); build(); open(p) } } },
            chip("+ Folder") { ask("New folder", "name") { n -> attempt { ws.mkdir(join(n)); build() } } },
            chip("Import") { importInto(dir) { if (dlg.isShowing) build() } },
            chip("Check all") { agent.checkAll(dir) { report("Syntax check", it.result) } },
            chip("Save as zip") { saveZip(dir, (if (dir.isEmpty()) "workspace" else dir.substringAfterLast('/')) + ".zip") }
        ))
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), dp(28)) }
        val items = ws.children(dir)
        if (items.isEmpty()) body.addView(label("Nothing here yet.\nAsk the AI to build something, e.g. “make a calculator website in a folder called calc”, or import your own files.", 14f, Pal.dim).apply {
            gravity = Gravity.CENTER; setPadding(dp(20), dp(48), dp(20), dp(20))
        })
        val date = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        items.forEach { f ->
            val path = ws.rel(f)
            val row = LinearLayout(a).apply {
                gravity = Gravity.CENTER_VERTICAL; background = Pal.round(Pal.alpha(Pal.surface, 0xE6), 16, Pal.stroke, 1)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                setOnClickListener { if (f.isDirectory) { dir = path; build() } else open(path) }
                setOnLongClickListener { menu(f); true }
            }
            row.addView(label(if (f.isDirectory) "📁" else "📄", 20f, Pal.text))
            val t = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            t.addView(label(f.name, 15f, Pal.text, true))
            t.addView(label(if (f.isDirectory) "${f.list()?.size ?: 0} item(s)" else "${bytes(f.length())} · ${date.format(Date(f.lastModified()))}", 12f, Pal.dim))
            row.addView(t, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            row.addView(label("⋮", 20f, Pal.dim).apply { setPadding(dp(10), 0, dp(4), 0); setOnClickListener { menu(f) } })
            body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        Pal.font(body)
        root.addView(ScrollView(a).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        dlg.setContentView(root)
        dlg.window?.let { it.statusBarColor = Pal.bg; it.navigationBarColor = Pal.bg2 }
    }

    private fun join(name: String) = if (dir.isEmpty()) name else "$dir/$name"

    private fun ask(title: String, hint: String, preset: String = "", ok: (String) -> Unit) {
        val e = EditText(a).apply {
            this.hint = hint; setText(preset); setSingleLine(); setTextColor(Pal.text); setHintTextColor(Pal.dim)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        Pal.dialog(a).setTitle(title).setView(e)
            .setPositiveButton("OK") { _, _ -> val v = e.text.toString().trim(); if (v.isNotEmpty()) ok(v) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun report(title: String, text: String) {
        val d = Pal.dialog(a).setTitle(title).setView(label(text, 13f, Pal.text).apply { setTextIsSelectable(true) })
            .setPositiveButton("OK", null)
        if ("problem(s)" in text || "ERROR" in text) d.setNeutralButton("Fix with AI") { _, _ -> fix(text) }
        d.show()
    }

    // ---------- version history ----------
    private fun history(path: String, changed: () -> Unit) {
        val versions = try { ws.versions(path) } catch (e: Exception) { toast(e.message ?: "No history"); return }
        if (versions.isEmpty()) { toast("No earlier versions yet"); return }
        val now = try { ws.text(path) } catch (_: Exception) { "" }
        val date = SimpleDateFormat("MMM d, HH:mm:ss", Locale.US)
        showRows(a, "Versions of ${path.substringAfterLast('/')}", versions.take(12).map { v ->
            val diff = Diff.lines(v.text, now)
            MenuRow("${date.format(Date(v.time))}   +${diff.count { it.mark == '+' }} −${diff.count { it.mark == '-' }} since", R.drawable.ic_restore) { version(path, v, diff, changed) }
        })
    }

    private fun version(path: String, v: Workspace.Version, diff: List<Diff.Line>, changed: () -> Unit) {
        val d = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        editors.add(d)
        val root = page(SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date(v.time)), "Changes made after this version", { d.dismiss() })
        root.addView(chipRow(
            chip("Restore this version", true) { attempt { ws.restore(path, v.id); toast("Restored"); d.dismiss(); changed() } }
        ))
        val out = SpannableStringBuilder()
        Diff.hunks(diff).take(1500).forEach { l ->
            val from = out.length
            out.append(if (l.mark == '@') "@ ${l.text}" else "${l.mark} ${l.text.take(400)}").append('\n')
            val col = when (l.mark) { '+' -> 0xFF30A46C.toInt(); '-' -> 0xFFE5484D.toInt(); '@' -> Pal.dim; else -> Pal.text }
            out.setSpan(ForegroundColorSpan(col), from, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (l.mark == '+' || l.mark == '-') out.setSpan(BackgroundColorSpan(Pal.alpha(col, 0x22)), from, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val code = TextView(a).apply { text = out; typeface = Typeface.MONOSPACE; textSize = 12f; setTextIsSelectable(true); setPadding(dp(12), dp(4), dp(12), dp(24)) }
        root.addView(ScrollView(a).apply { addView(HorizontalScrollView(a).apply { addView(code) }) }, LinearLayout.LayoutParams(-1, 0, 1f))
        d.setContentView(root)
        d.window?.let { it.statusBarColor = Pal.bg; it.navigationBarColor = Pal.bg2 }
        d.show()
    }

    private fun menu(f: File) {
        val path = ws.rel(f)
        val rows = mutableListOf(
            MenuRow("Rename or move", R.drawable.ic_pencil) { ask("Rename or move", "new path", path) { to -> attempt { if (to != path) ws.move(path, to); build() } } },
            MenuRow("Duplicate", R.drawable.ic_copy) { attempt { ws.copy(path, ws.freeName(path.substringBeforeLast('/', ""), f.name)); build() } },
            MenuRow("Check syntax", R.drawable.ic_check) { agent.checkAll(path) { report("Syntax check", it.result) } },
            MenuRow("Undo last change", R.drawable.ic_restore) { attempt { toast(ws.undo(path)); build() } },
            MenuRow("Delete", R.drawable.ic_trash) {
                Pal.dialog(a).setTitle("Delete ${f.name}?").setPositiveButton("Delete") { _, _ -> attempt { ws.delete(path); build() } }.setNegativeButton("Cancel", null).show()
            }
        )
        if (f.isDirectory) rows.add(0, MenuRow("Save as zip", R.drawable.ic_backup) { saveZip(path, f.name + ".zip") })
        else {
            rows.add(0, MenuRow("Share", R.drawable.ic_link) { shareFile(f) })
            rows.add(3, MenuRow("Version history", R.drawable.ic_restore) { history(path) { build() } })
        }
        showRows(a, f.name, rows)
    }

    // ---------- editor ----------
    private fun open(path: String) {
        val original = try { ws.text(path) } catch (e: Exception) { toast(e.message ?: "Can't open it"); return }
        if (original.length > 300_000) { toast("Too long for the editor. Share it to another app instead."); return }
        val ed = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        editors.add(ed)
        var saved = original
        val box = EditText(a).apply {
            setText(original); typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(Pal.text); setBackgroundColor(Color.TRANSPARENT)
            gravity = Gravity.TOP or Gravity.START; setPadding(dp(12), dp(10), dp(12), dp(80)); setHorizontallyScrolling(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        fun save(): Boolean = try {
            val t = box.text.toString()
            if (t != saved) { ws.write(path, t); saved = t; toast("Saved") }
            true
        } catch (e: Exception) { toast(e.message ?: "Couldn't save"); false }
        fun close() {
            if (box.text.toString() == saved) { ed.dismiss(); build(); return }
            Pal.dialog(a).setTitle("Save changes?")
                .setPositiveButton("Save") { _, _ -> if (save()) { ed.dismiss(); build() } }
                .setNegativeButton("Discard") { _, _ -> ed.dismiss(); build() }.show()
        }
        ed.setOnKeyListener { _, key, ev -> if (key == KeyEvent.KEYCODE_BACK) { if (ev.action == KeyEvent.ACTION_UP) close(); true } else false }
        val root = page(path.substringAfterLast('/'), "/$path", { close() })
        val chips = mutableListOf<View>(
            chip("Save", true) { save() },
            chip("Check") { if (save()) agent.checkAll(path) { report("Syntax check", it.result) } },
            chip("History") { if (save()) history(path) { saved = ws.text(path); box.setText(saved) } },
            chip("Go to line") { ask("Go to line", "number") { n -> goTo(box, n.toIntOrNull() ?: 1) } }
        )
        when (SyntaxCheck.language(path)) {
            "html" -> chips.add(chip("Preview") { if (save()) preview(path) })
            "javascript" -> chips.add(chip("Run") { if (save()) agent.run(FileOp("RUN", listOf(path))) { report("Output", it.result) } })
        }
        root.addView(chipRow(*chips.toTypedArray()))
        root.addView(ScrollView(a).apply { isFillViewport = true; addView(box) }, LinearLayout.LayoutParams(-1, 0, 1f))
        ed.setContentView(root)
        ed.window?.let {
            it.statusBarColor = Pal.bg; it.navigationBarColor = Pal.bg2
            it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        ed.show()
    }

    private fun goTo(box: EditText, line: Int) {
        val t = box.text.toString()
        var pos = 0
        repeat((line - 1).coerceAtLeast(0)) { val n = t.indexOf('\n', pos); if (n >= 0) pos = n + 1 }
        box.requestFocus(); box.setSelection(pos)
    }
}
