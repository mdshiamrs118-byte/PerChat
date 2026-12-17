package com.perchat.app

import android.app.Dialog
import android.content.ContentValues
import android.content.Context
import android.content.res.ColorStateList
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doOnTextChanged

/** Long-term memory: facts the AI saved about the user, searchable by keywords. */
class MemoryDb(ctx: Context) : SQLiteOpenHelper(ctx, "memory.db", null, 2) {
    class Item(val id: Long, val text: String, val ts: Long)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE mem (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, ts INTEGER NOT NULL)")
        addFts(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) { if (o < 2) addFts(db) }

    /** Full-text index kept in sync by triggers; search() uses it and falls back to a plain scan if it is unavailable. */
    private fun addFts(db: SQLiteDatabase) {
        try {
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS mem_fts USING fts4(content=\"mem\", text, tokenize=unicode61)")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS mem_bu BEFORE UPDATE ON mem BEGIN DELETE FROM mem_fts WHERE docid=old.rowid; END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS mem_bd BEFORE DELETE ON mem BEGIN DELETE FROM mem_fts WHERE docid=old.rowid; END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS mem_au AFTER UPDATE ON mem BEGIN INSERT INTO mem_fts(docid, text) VALUES(new.rowid, new.text); END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS mem_ai AFTER INSERT ON mem BEGIN INSERT INTO mem_fts(docid, text) VALUES(new.rowid, new.text); END")
            db.execSQL("INSERT INTO mem_fts(mem_fts) VALUES('rebuild')")
        } catch (_: Exception) {}
    }

    fun add(text: String): Boolean {
        val t = text.trim().take(300)
        if (t.isEmpty() || all().any { it.text.equals(t, true) }) return false
        val cv = ContentValues().apply { put("text", t); put("ts", System.currentTimeMillis()) }
        writableDatabase.insert("mem", null, cv)
        return true
    }

    fun delete(id: Long) { writableDatabase.delete("mem", "id=?", arrayOf(id.toString())) }
    fun clear() { writableDatabase.delete("mem", null, null) }
    fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM mem", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun all(): List<Item> {
        val out = mutableListOf<Item>()
        readableDatabase.rawQuery("SELECT id, text, ts FROM mem ORDER BY ts DESC", null).use { c ->
            while (c.moveToNext()) out.add(Item(c.getLong(0), c.getString(1), c.getLong(2)))
        }
        return out
    }

    private val stop = setOf("the", "and", "for", "you", "are", "with", "that", "this", "what", "have", "about", "was", "not", "can", "how", "from", "your", "his", "her", "its", "our", "but", "all", "who", "why", "when", "where")

    fun search(q: String, limit: Int = 6): List<Item> {
        val toks = Regex("[\\p{L}\\p{N}]{3,}").findAll(q.lowercase()).map { it.value }.filter { it !in stop }.distinct().toList()
        if (toks.isEmpty()) return emptyList()
        val pool = try {
            val match = toks.joinToString(" OR ") { "$it*" }
            val out = mutableListOf<Item>()
            readableDatabase.rawQuery("SELECT id, text, ts FROM mem WHERE id IN (SELECT docid FROM mem_fts WHERE mem_fts MATCH ?) LIMIT 80", arrayOf(match)).use { c ->
                while (c.moveToNext()) out.add(Item(c.getLong(0), c.getString(1), c.getLong(2)))
            }
            out
        } catch (_: Exception) { all() }.ifEmpty { all() }   // nothing indexed matched: scan everything (finds word middles too)
        return pool.map { it to toks.count { t -> it.text.lowercase().contains(t) } }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Item, Int>> { it.second }.thenByDescending { it.first.ts })
            .take(limit).map { it.first }
    }
}

/** Full-screen list of memories with search, add and delete. */
class MemoryUi(private val a: AppCompatActivity, private val db: MemoryDb) {
    private fun dp(v: Int) = Pal.dp(v)

    fun show() {
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Pal.bg); setPadding(0, dp(28), 0, 0) }
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0) }
        fun ib(res: Int, desc: String, click: () -> Unit) = ImageButton(a).apply {
            setImageResource(res); imageTintList = ColorStateList.valueOf(Pal.text); contentDescription = desc
            setBackgroundColor(Color.TRANSPARENT); setPadding(dp(12), dp(12), dp(12), dp(12)); setOnClickListener { click() }
        }
        head.addView(ib(R.drawable.ic_chev_l, "Back") { dlg.dismiss() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        head.addView(TextView(a).apply { text = "Memory"; textSize = 22f; setTextColor(Pal.text); typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, -2, 1f))
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(24)) }
        val search = EditText(a).apply {
            hint = "Search memories"; setTextColor(Pal.text); setHintTextColor(Pal.dim); textSize = 15f; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT; background = Pal.round(Pal.bubble, 20); setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        fun render() {
            list.removeAllViews()
            val q = search.text.toString().trim()
            val items = if (q.isEmpty()) db.all() else db.search(q, 50)
            if (items.isEmpty()) list.addView(TextView(a).apply {
                text = if (q.isEmpty()) "Nothing saved yet.\nTell the AI \"remember that I…\" and it will show up here." else "No matches."
                setTextColor(Pal.dim); textSize = 15f; gravity = Gravity.CENTER; setPadding(dp(16), dp(48), dp(16), 0)
            })
            items.forEach { it0 ->
                val row = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; background = Pal.round(Pal.surface, 16, Pal.stroke, 1); setPadding(dp(16), dp(10), dp(6), dp(10)) }
                row.addView(TextView(a).apply { text = it0.text; textSize = 15f; setTextColor(Pal.text) }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(ImageButton(a).apply {
                    setImageResource(R.drawable.ic_trash); imageTintList = ColorStateList.valueOf(Pal.dim); contentDescription = "Delete"
                    setBackgroundColor(Color.TRANSPARENT); setPadding(dp(10), dp(10), dp(10), dp(10))
                    setOnClickListener { db.delete(it0.id); render() }
                }, LinearLayout.LayoutParams(dp(42), dp(42)))
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }
        head.addView(ib(R.drawable.ic_add, "Add a memory") {
            val e = EditText(a).apply { hint = "e.g. My dog is called Max"; setTextColor(Pal.text); setHintTextColor(Pal.dim); setPadding(dp(8), dp(12), dp(8), dp(12)) }
            Pal.dialog(a).setTitle("Add a memory").setView(e)
                .setPositiveButton("Save") { _, _ -> db.add(e.text.toString()); render() }
                .setNegativeButton("Cancel", null).show()
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        head.addView(ib(R.drawable.ic_trash, "Clear all") {
            Pal.dialog(a).setTitle("Delete all memories?").setMessage("The AI will forget everything it saved about you.")
                .setPositiveButton("Delete all") { _, _ -> db.clear(); render() }.setNegativeButton("Cancel", null).show()
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(head, LinearLayout.LayoutParams(-1, dp(56)))
        root.addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), dp(16), dp(8)) })
        root.addView(ScrollView(a).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        search.doOnTextChanged { _, _, _, _ -> render() }
        render()
        dlg.setContentView(root)
        dlg.window?.let { it.statusBarColor = Pal.bg; it.navigationBarColor = Pal.bg }
        dlg.show()
    }
}
