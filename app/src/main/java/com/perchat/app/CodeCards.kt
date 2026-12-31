package com.perchat.app

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** The boxes in the chat that show a file being written or edited, and their full-screen view. */
class CodeCards(
    private val a: AppCompatActivity,
    private val ui: Handler,
    private val copy: (String) -> Unit,
    private val play: (path: String) -> Unit
) {
    private fun dp(v: Int) = Pal.dp(v)

    private fun label(t: CharSequence, size: Float, col: Int) = TextView(a).apply { text = t; textSize = size; setTextColor(col) }

    private fun chip(t: String, click: () -> Unit) = label(t, 12.5f, Pal.accent).apply {
        setPadding(dp(10), dp(8), dp(10), dp(8)); typeface = Typeface.DEFAULT_BOLD
        setOnClickListener { click() }
    }

    private fun title(c: FileCard): String {
        val at = c.edits.map { it.line }.filter { it > 0 }
        val where = if (at.isEmpty()) "" else " · line " + at.joinToString(", ")
        if (c.live) return when (c.kind) { "EDIT" -> "✏️ Editing ${c.path}$where"; "APPEND" -> "✍️ Adding to ${c.path}"; else -> "✍️ Writing ${c.path}" }
        return (if (c.kind == "EDIT") "✏️ ${c.path}$where" else "📄 ${c.path}")
    }

    private fun subtitle(c: FileCard): String {
        val n = if (c.kind == "EDIT") "${c.edits.size} change(s)" else "${c.lines()} lines"
        return if (c.live) "$n so far" else if (c.status.isBlank()) n else "$n · ${c.status}"
    }

    /** The code, with line numbers, or the removed (red) and added (green) lines of an edit. [limit] 0 shows everything. */
    private fun render(c: FileCard, limit: Int): CharSequence {
        val out = SpannableStringBuilder()
        fun line(text: String, color: Int?, back: Int? = null) {
            val from = out.length
            out.append(text).append('\n')
            if (color != null) out.setSpan(ForegroundColorSpan(color), from, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (back != null) out.setSpan(BackgroundColorSpan(back), from, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (c.kind == "EDIT") {
            var shown = 0
            for (e in c.edits) {
                line(if (e.line > 0) "@ line ${e.line}" else "@ change", Pal.dim)
                for ((mark, text, col) in listOf(Triple("- ", e.old, 0xFFE5484D.toInt()), Triple("+ ", e.new, 0xFF30A46C.toInt()))) {
                    if (text.isEmpty()) continue
                    for (l in text.removeSuffix("\n").split("\n")) {
                        if (limit > 0 && ++shown > limit) { line("… open full screen to see all", Pal.dim); return out }
                        line(mark + l.take(400), col, Pal.alpha(col, 0x22))
                    }
                }
            }
        } else {
            val all = c.body.removeSuffix("\n").split("\n")
            // while writing, follow the newest lines
            val from = if (limit > 0 && c.live) maxOf(0, all.size - limit) else 0
            val to = if (limit > 0) minOf(all.size, from + limit) else minOf(all.size, 4000)
            for (i in from until to) {
                val start = out.length
                line("${(i + 1).toString().padStart(3)}  ${all[i].take(400)}", null)
                out.setSpan(ForegroundColorSpan(Pal.dim), start, start + 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (to < all.size) line("… ${all.size - to} more lines", Pal.dim)
        }
        return out
    }

    private fun codeView(size: Float) = TextView(a).apply {
        typeface = Typeface.MONOSPACE; textSize = size; setTextColor(Pal.text)
        setPadding(dp(12), dp(4), dp(12), dp(12))
    }

    private fun isPage(path: String) = path.endsWith(".html", true) || path.endsWith(".htm", true)

    // the parts of a card that change while a file is being written
    private class Parts(val key: String, val head: TextView, val sub: TextView, val code: TextView) { var seen = "" }

    /** Fills [box] with one card per file; [current] finds a card again for its buttons and the full-screen view. */
    fun show(box: LinearLayout, owner: Any, cards: List<FileCard>, current: (Int) -> FileCard?) {
        box.visibility = if (cards.isEmpty()) View.GONE else View.VISIBLE
        while (box.childCount > cards.size) box.removeViewAt(box.childCount - 1)
        cards.forEachIndexed { i, c ->
            // a card is only built anew when it becomes a different one; while writing, just its text moves
            val key = "${c.kind}|${c.path}|${c.live}|${Pal.stamp}|$i|${System.identityHashCode(owner)}"
            var parts = box.getChildAt(i)?.tag as? Parts
            if (parts == null || parts.key != key) {
                val card = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = Pal.round(Pal.mix(Pal.text, Pal.bg, 0.05f), 12, if (c.live) Pal.accent else Pal.stroke, 1) }
                val head = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(2)) }
                val name = label("", 13.5f, Pal.text).apply { typeface = Typeface.DEFAULT_BOLD }
                val sub = label("", 12f, Pal.dim)
                head.addView(name); head.addView(sub)
                card.addView(head)
                val code = codeView(11.5f).apply { setOnClickListener { full(i, current) } }
                card.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(code) })
                val row = LinearLayout(a).apply { gravity = Gravity.END; setPadding(dp(4), 0, dp(4), 0) }
                row.addView(chip("Full screen") { full(i, current) })
                if (c.kind != "EDIT") row.addView(chip("Copy") { current(i)?.let { copy(it.body) } })
                if (!c.live && isPage(c.path)) row.addView(chip("▶ Play") { play(c.path) })
                card.addView(row)
                parts = Parts(key, name, sub, code)
                card.tag = parts
                if (i < box.childCount) box.removeViewAt(i)
                box.addView(card, i, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
            val seen = "${c.body.length}|${c.edits.sumOf { it.old.length + it.new.length }}|${c.status}"
            if (parts.seen != seen) {
                parts.seen = seen
                parts.head.text = title(c); parts.sub.text = subtitle(c); parts.code.text = render(c, 12)
            }
        }
    }

    private fun full(i: Int, current: (Int) -> FileCard?) {
        var c = current(i) ?: return
        val d = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Pal.bg); setPadding(0, dp(28), 0, 0) }
        val name = label(title(c), 15f, Pal.text).apply { maxLines = 1; typeface = Typeface.DEFAULT_BOLD }
        val sub = label(subtitle(c), 12f, Pal.dim)
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(6), dp(6), dp(8)) }
        val titles = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(sub) }
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(chip("Copy") { copy(if (c.kind == "EDIT") c.edits.joinToString("\n") { it.new } else c.body) })
        if (isPage(c.path)) head.addView(chip("▶ Play") { if (!c.live) play(c.path) })
        head.addView(chip("Close") { d.dismiss() })
        root.addView(head)
        val code = codeView(12.5f).apply { text = render(c, 0); setTextIsSelectable(true) }
        val scroll = ScrollView(a).apply { addView(HorizontalScrollView(a).apply { addView(code) }) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        d.setContentView(root)
        d.window?.let { it.statusBarColor = Pal.bg; it.navigationBarColor = Color.BLACK }
        // keep up with a file that is still being written
        val tick = object : Runnable {
            override fun run() {
                if (!d.isShowing) return
                val now = current(i)
                if (now != null && now.path == c.path && (now.body.length != c.body.length || now.live != c.live || now.status != c.status || now.edits.size != c.edits.size || now.live && now.kind == "EDIT")) {
                    val atEnd = !scroll.canScrollVertically(1)
                    c = now
                    name.text = title(c); sub.text = subtitle(c); code.text = render(c, 0)
                    if (c.live && atEnd) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                }
                ui.postDelayed(this, 250)
            }
        }
        d.show()
        if (c.live) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        ui.postDelayed(tick, 250)
    }
}
