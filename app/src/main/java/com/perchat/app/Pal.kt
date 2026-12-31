package com.perchat.app

import android.app.Dialog
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doOnTextChanged
import org.json.JSONArray
import org.json.JSONObject

class ThemeDef(val id: String, val name: String, val bg: Int, val surface: Int, val bubble: Int, val text: Int, val accent: Int)

/** The app's colour palette. Views carry tags such as "c:text d:user i:dim" which apply() turns into real colours. */
object Pal {
    var density = 1f
    var bg = 0; var surface = 0; var bubble = 0; var text = 0; var accent = 0; var dim = 0; var stroke = 0
    var scale = 1f
    var light = false
    var id = "dark"

    private fun c(s: String) = Color.parseColor(s)

    val presets: List<ThemeDef> by lazy {
        listOf(
            ThemeDef("light", "Light", c("#FFFFFF"), c("#F4F4F5"), c("#EBEBED"), c("#1B1B1F"), c("#E60023")),
            ThemeDef("dark", "Dark", c("#131314"), c("#1E1F20"), c("#2B2C2E"), c("#E3E3E3"), c("#A8C7FA")),
            ThemeDef("amoled", "AMOLED", c("#000000"), c("#0D0D0D"), c("#1A1A1A"), c("#F2F2F2"), c("#FF4757")),
            ThemeDef("sakura", "Sakura", c("#FFF5F8"), c("#FCE4EC"), c("#F8D7E3"), c("#3B1F2B"), c("#D63A6A")),
            ThemeDef("lavender", "Lavender", c("#F7F5FF"), c("#ECE8FB"), c("#E3DDF7"), c("#1F1B3B"), c("#6C4BD6")),
            ThemeDef("sky", "Sky", c("#F2F8FF"), c("#E1EFFC"), c("#D3E6F9"), c("#0F2238"), c("#0B72D1")),
            ThemeDef("mint", "Mint", c("#F2FBF7"), c("#DDF3EA"), c("#CDEBDD"), c("#11302A"), c("#0E8F6A")),
            ThemeDef("matcha", "Matcha", c("#F5F6EC"), c("#E7E9D3"), c("#DCE0C2"), c("#26301A"), c("#5E7D1B")),
            ThemeDef("coffee", "Coffee", c("#1F1713"), c("#2B201A"), c("#382A22"), c("#F1E6DC"), c("#D9A066")),
            ThemeDef("mocha", "Mocha", c("#1E1E2E"), c("#27273A"), c("#33334A"), c("#CDD6F4"), c("#CBA6F7")),
            ThemeDef("ocean", "Ocean", c("#0A1C2E"), c("#102A43"), c("#17385A"), c("#D6ECFF"), c("#38BDF8")),
            ThemeDef("forest", "Forest", c("#0F1C14"), c("#16291D"), c("#1E3827"), c("#D8F0DF"), c("#4ADE80")),
            ThemeDef("midnight", "Midnight Purple", c("#130F26"), c("#1C1736"), c("#272048"), c("#E6E0FF"), c("#A78BFA")),
            ThemeDef("sunset", "Sunset", c("#1F1018"), c("#2C1822"), c("#3B2230"), c("#FFE3D6"), c("#FF8A4C")),
            ThemeDef("crimson", "Crimson Night", c("#170B0D"), c("#231114"), c("#331A1E"), c("#FBE4E6"), c("#F43F5E")),
            ThemeDef("cyberpunk", "Cyberpunk", c("#0B0420"), c("#150A33"), c("#20104A"), c("#BDF4FF"), c("#FF2DD1")),
            ThemeDef("paper", "Paper & Ink", c("#F5F1E8"), c("#EAE4D8"), c("#DFD7C8"), c("#27241F"), c("#A24B35")),
            ThemeDef("aurora", "Aurora", c("#071A1B"), c("#10292A"), c("#19393A"), c("#DDFBF4"), c("#5EEAD4")),
            ThemeDef("citrus", "Citrus", c("#171A12"), c("#24291A"), c("#303721"), c("#F1F6D8"), c("#C5E85B")),
            ThemeDef("rosewood", "Rosewood", c("#211418"), c("#302026"), c("#402B33"), c("#F8E6EB"), c("#F08AA5")),
            ThemeDef("glacier", "Glacier", c("#101B25"), c("#192A37"), c("#223746"), c("#E1F3FF"), c("#7DD3FC"))
        )
    }

    /** Saved user and AI-created themes, stored as a small JSON array in preferences. */
    fun customThemes(p: SharedPreferences): List<ThemeDef> = try {
        val a = JSONArray(p.getString("custom_themes", "[]"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            ThemeDef(o.getString("id"), o.getString("name"), o.getInt("bg"), o.getInt("surface"), o.getInt("bubble"), o.getInt("text"), o.getInt("accent"))
        }
    } catch (_: Exception) { emptyList() }

    fun saveTheme(p: SharedPreferences, d: ThemeDef) {
        val all = customThemes(p).filterNot { it.id == d.id }.toMutableList()
        all.add(d)
        val a = JSONArray()
        all.takeLast(24).forEach { t -> a.put(JSONObject().put("id", t.id).put("name", t.name)
            .put("bg", t.bg).put("surface", t.surface).put("bubble", t.bubble).put("text", t.text).put("accent", t.accent)) }
        p.edit().putString("custom_themes", a.toString()).apply()
    }

    fun find(p: SharedPreferences, query: String): ThemeDef? {
        val q = query.trim().lowercase()
        return customThemes(p).firstOrNull { it.name.lowercase() == q || it.id == q }
            ?: customThemes(p).firstOrNull { it.name.lowercase().contains(q) }
            ?: presets.firstOrNull { it.name.lowercase() == q || it.id == q }
            ?: presets.firstOrNull { it.name.lowercase().contains(q) }
    }

    fun init(density: Float, prefs: SharedPreferences) {
        this.density = density
        scale = prefs.getFloat("text_scale", 1f)
        val tid = prefs.getString("theme", "dark") ?: "dark"
        set(if (tid == "custom" && prefs.contains("c_bg")) customDef(prefs) else find(prefs, tid) ?: presets[1])
    }

    fun customDef(p: SharedPreferences) = ThemeDef(
        "custom", "Custom", p.getInt("c_bg", bg), p.getInt("c_surface", surface), p.getInt("c_bubble", bubble),
        p.getInt("c_text", text), p.getInt("c_accent", accent)
    )

    fun saveCustom(p: SharedPreferences, d: ThemeDef) {
        p.edit().putInt("c_bg", d.bg).putInt("c_surface", d.surface).putInt("c_bubble", d.bubble)
            .putInt("c_text", d.text).putInt("c_accent", d.accent).apply()
    }

    fun set(d: ThemeDef) {
        id = d.id; bg = d.bg; surface = d.surface; bubble = d.bubble; text = d.text; accent = d.accent
        dim = mix(text, bg, 0.58f); stroke = mix(text, bg, 0.2f)
        light = lum(bg) > 0.5f
    }

    fun lum(col: Int) = (0.299f * Color.red(col) + 0.587f * Color.green(col) + 0.114f * Color.blue(col)) / 255f
    fun onColor(col: Int) = if (lum(col) > 0.6f) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
    fun alpha(col: Int, a: Int) = (col and 0x00FFFFFF) or (a shl 24)

    /** t = share of [a] */
    fun mix(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) * t + Color.red(b) * (1 - t)).toInt()
        val g = (Color.green(a) * t + Color.green(b) * (1 - t)).toInt()
        val bl = (Color.blue(a) * t + Color.blue(b) * (1 - t)).toInt()
        return Color.rgb(r, g, bl)
    }

    fun dp(v: Int) = (v * density).toInt()

    fun round(color: Int, r: Int, strokeColor: Int = 0, sw: Int = 0): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = r * density
        if (sw > 0) setStroke(maxOf(1, (sw * density).toInt()), strokeColor)
    }

    fun oval(color: Int): GradientDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    fun chip(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), round(alpha(accent, 0x33), 18, accent, 1))
        addState(intArrayOf(), round(Color.TRANSPARENT, 18, stroke, 1))
    }

    private fun row(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_activated), InsetDrawable(round(bubble, 12), dp(8), 0, dp(8), 0))
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }

    private fun textColor(v: View, col: Int) {
        if (v is TextView) { v.setTextColor(col); if (v is EditText) v.setHintTextColor(dim) }
    }

    private fun tint(v: View, col: Int) {
        val l = ColorStateList.valueOf(col)
        when (v) { is ImageView -> v.imageTintList = l; is TextView -> v.compoundDrawableTintList = l }
    }

    fun apply(v: View) {
        val tag = v.tag as? String
        if (tag != null && tag.contains(':')) for (t in tag.split(' ')) when (t) {
            "c:text" -> textColor(v, text)
            "c:dim" -> textColor(v, dim)
            "c:accent" -> textColor(v, accent)
            "i:text" -> tint(v, text)
            "i:dim" -> tint(v, dim)
            "i:accent" -> tint(v, accent)
            "i:bg" -> tint(v, bg)
            "b:bg" -> v.setBackgroundColor(bg)
            "b:surface" -> v.setBackgroundColor(surface)
            "d:user" -> v.background = round(bubble, 20)
            "d:input" -> v.background = round(surface, 28, stroke, 1)
            "d:suggest" -> v.background = round(surface, 16)
            "d:search" -> v.background = round(bubble, 20)
            "d:chip" -> v.background = chip()
            "d:row" -> v.background = row()
            "d:send" -> v.background = oval(text)
            "d:fab" -> v.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(surface); setStroke(maxOf(1, density.toInt()), stroke) }
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) apply(v.getChildAt(i))
    }

    fun dialog(a: AppCompatActivity) = Pop(a)
}

class MenuRow(val label: String, val icon: Int, val act: () -> Unit)

/** A popup listing rows that each have an icon. */
fun showRows(a: AppCompatActivity, title: String, rows: List<MenuRow>, negative: String = "Close", message: String? = null, onNeg: () -> Unit = {}) {
    val p = Pop(a).setTitle(title)
    if (!message.isNullOrBlank()) p.setMessage(message)
    p.setRows(rows).setNegativeButton(negative) { _, _ -> onNeg() }.show()
}

/** Theme picker, custom theme editor, colour picker and text size. */
class ThemeUi(private val a: AppCompatActivity, private val prefs: SharedPreferences, private val changed: () -> Unit,
              private val askTheme: ((String, (String?) -> Unit) -> Unit)? = null) {
    private lateinit var dlg: Dialog
    private var scrollY = 0
    private fun dp(v: Int) = Pal.dp(v)

    fun show() {
        dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        build()
        dlg.show()
    }

    private fun label(t: String, size: Float, col: Int, bold: Boolean = false) = TextView(a).apply {
        text = t; textSize = size; setTextColor(col); if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    private fun build() {
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Pal.bg); setPadding(0, dp(28), 0, 0) }
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(16), 0) }
        head.addView(ImageButton(a).apply {
            setImageResource(R.drawable.ic_chev_l); imageTintList = ColorStateList.valueOf(Pal.text)
            setBackgroundColor(Color.TRANSPARENT); setPadding(dp(12), dp(12), dp(12), dp(12))
            contentDescription = "Back"; setOnClickListener { dlg.dismiss() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        head.addView(label("Theme", 22f, Pal.text, true))
        root.addView(head, LinearLayout.LayoutParams(-1, dp(56)))

        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(24)) }
        val scroll = ScrollView(a).apply { addView(body) }

        // create custom
        body.addView(TextView(a).apply {
            text = "Create custom theme"; gravity = Gravity.CENTER; textSize = 16f
            setTextColor(Pal.onColor(Pal.accent)); typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = Pal.round(Pal.accent, 28); setOnClickListener { customEditor() }
        }, LinearLayout.LayoutParams(-1, dp(52)).apply { setMargins(dp(6), dp(4), dp(6), dp(12)) })
        askTheme?.let { ask ->
            body.addView(TextView(a).apply {
                text = "✦  Ask AI to design a theme"; gravity = Gravity.CENTER; textSize = 15f
                setTextColor(Pal.accent); typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = Pal.round(Pal.surface, 24, Pal.accent, 1)
                setOnClickListener { aiThemeEditor(ask) }
            }, LinearLayout.LayoutParams(-1, dp(50)).apply { setMargins(dp(6), 0, dp(6), dp(10)) })
        }

        // text size
        body.addView(label("Text size", 15f, Pal.dim, true), LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), dp(8), 0, dp(6)) })
        val preview = TextView(a).apply {
            text = "The quick brown fox jumps over the lazy dog."
            setTextColor(Pal.text); background = Pal.round(Pal.bubble, 20); setPadding(dp(16), dp(12), dp(16), dp(12))
            textSize = 16f * Pal.scale
        }
        body.addView(preview, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(6), 0, dp(6), dp(4)) })
        val pct = label("${(Pal.scale * 100).toInt()}%", 13f, Pal.dim)
        val bar = SeekBar(a).apply {
            max = 14; progress = ((Pal.scale - 0.8f) / 0.05f + 0.5f).toInt().coerceIn(0, 14)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    val sc = 0.8f + p * 0.05f
                    preview.textSize = 16f * sc; pct.text = "${(sc * 100).toInt()}%"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    Pal.scale = 0.8f + (s?.progress ?: 4) * 0.05f
                    prefs.edit().putFloat("text_scale", Pal.scale).apply()
                    changed()
                }
            })
        }
        body.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(2), 0, dp(2), 0) })
        body.addView(pct, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, 0, dp(12)) })

        // presets
        body.addView(label("Presets", 16f, Pal.dim, true), LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), dp(8), 0, dp(6)) })
        val all = Pal.presets.toMutableList()
        all.addAll(Pal.customThemes(prefs))
        if (prefs.contains("c_bg")) all.add(Pal.customDef(prefs))
        all.chunked(2).forEach { pair ->
            val r = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { r.addView(card(it)) }
            if (pair.size == 1) r.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            body.addView(r, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        dlg.setContentView(root)
        scroll.post { scroll.scrollY = scrollY }
        scroll.viewTreeObserver.addOnScrollChangedListener { scrollY = scroll.scrollY }
        val w = dlg.window
        w?.statusBarColor = Pal.bg; w?.navigationBarColor = Pal.bg
    }

    private fun card(d: ThemeDef): View {
        val sel = Pal.id == d.id
        val card = FrameLayout(a).apply {
            background = Pal.round(d.bg, 20, if (sel) d.accent else Pal.mix(d.text, d.bg, 0.2f), if (sel) 2 else 1)
            setOnClickListener { pick(d) }
        }
        card.layoutParams = LinearLayout.LayoutParams(0, dp(132), 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }
        card.addView(View(a).apply { background = Pal.round(d.surface, 12, d.bubble, 1) },
            FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.START).apply { setMargins(dp(14), dp(14), 0, 0) })
        val aa = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        aa.addView(label("Aa", 20f, d.text, true))
        aa.addView(label("text", 13f, Pal.mix(d.text, d.bg, 0.55f)))
        card.addView(aa, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(68), dp(10), 0, 0) })
        val dot = FrameLayout(a).apply { background = Pal.oval(d.accent) }
        if (sel) dot.addView(ImageView(a).apply {
            setImageResource(R.drawable.ic_check); imageTintList = ColorStateList.valueOf(Pal.onColor(d.accent)); setPadding(dp(4), dp(4), dp(4), dp(4))
        }, FrameLayout.LayoutParams(-1, -1))
        card.addView(dot, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(14), dp(14), 0) })
        card.addView(label(d.name, 16f, d.text), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(14), 0, 0, dp(12)) })
        return card
    }

    private fun pick(d: ThemeDef) {
        Pal.set(d)
        prefs.edit().putString("theme", d.id).apply()
        changed(); build()
    }

    // ---------- custom theme ----------
    private fun customEditor() {
        val v = intArrayOf(Pal.bg, Pal.surface, Pal.bubble, Pal.text, Pal.accent)
        val names = listOf("Background", "Surface (menus, input)", "Bubbles", "Text", "Accent")
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(a).apply { setSingleLine(); setTextColor(Pal.text); setHintTextColor(Pal.dim); hint = "Theme name"; setText("My theme") }
        fun render() {
            box.removeAllViews()
            box.addView(name, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
            val prev = FrameLayout(a).apply { background = Pal.round(v[0], 16, Pal.mix(v[3], v[0], 0.2f), 1); setPadding(dp(14), dp(14), dp(14), dp(14)) }
            val inner = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            inner.addView(TextView(a).apply {
                text = "Hello! This is a preview."; setTextColor(v[3]); textSize = 15f
                background = Pal.round(v[2], 18); setPadding(dp(14), dp(10), dp(14), dp(10))
            })
            inner.addView(TextView(a).apply { text = "Accent colour looks like this"; setTextColor(v[4]); textSize = 14f; setPadding(dp(4), dp(10), 0, dp(10)) })
            inner.addView(TextView(a).apply {
                text = "Message PerChat"; setTextColor(Pal.mix(v[3], v[1], 0.55f)); textSize = 14f
                background = Pal.round(v[1], 20, Pal.mix(v[3], v[0], 0.2f), 1); setPadding(dp(16), dp(10), dp(16), dp(10))
            })
            prev.addView(inner)
            box.addView(prev, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            names.forEachIndexed { i, n ->
                val row = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
                row.addView(View(a).apply { background = Pal.round(v[i], 18, Pal.mix(Pal.text, Pal.bg, 0.3f), 1) }, LinearLayout.LayoutParams(dp(36), dp(36)))
                row.addView(label(n, 16f, Pal.text).apply { setPadding(dp(16), 0, 0, 0) })
                row.setOnClickListener { pickColor(v[i]) { col -> v[i] = col; render() } }
                box.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }
        render()
        Pal.dialog(a).setTitle("Custom theme").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                val themeName = name.text.toString().trim().ifBlank { "My theme" }
                val d = ThemeDef("custom-" + themeName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-') + "-" + System.currentTimeMillis().toString().takeLast(5), themeName, v[0], v[1], v[2], v[3], v[4])
                Pal.saveTheme(prefs, d); Pal.set(d)
                prefs.edit().putString("theme", d.id).apply()
                changed(); build()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun aiThemeEditor(ask: (String, (String?) -> Unit) -> Unit) {
        val prompt = EditText(a).apply {
            setTextColor(Pal.text); setHintTextColor(Pal.dim); hint = "Describe the mood, colors, or inspiration"; minLines = 3
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        AlertDialog.Builder(a).setTitle("Design with AI").setMessage("Describe the look you want. The AI will return a palette you can preview and save.")
            .setView(prompt).setNegativeButton("Cancel", null).setPositiveButton("Create", null).show().also { dialog ->
                dialog.getButton(android.app.Dialog.BUTTON_POSITIVE).setOnClickListener {
                    val idea = prompt.text.toString().trim()
                    if (idea.isBlank()) { prompt.error = "Describe your theme"; return@setOnClickListener }
                    dialog.dismiss()
                    val wait = Pal.dialog(a).setTitle("Creating theme").setMessage("Asking your selected AI for a coordinated, readable palette…").setNegativeButton("Close", null).show()
                    ask("Create a polished chat app color theme based on this description: ${idea.take(240)}. Return ONLY one JSON object with keys name,bg,surface,bubble,text,accent. Use a short name and six-digit hex colors like #112233. Ensure text is readable on bg and surface.") { answer ->
                        wait.dismiss()
                        val d = try {
                            val raw = answer?.substringAfter('{')?.let { "{" + it.substringBeforeLast('}') + "}" } ?: error("No AI reply")
                            val o = JSONObject(raw)
                            fun color(k: String) = Color.parseColor(o.getString(k))
                            val n = o.optString("name", "AI theme").trim().take(28).ifBlank { "AI theme" }
                            ThemeDef("ai-" + System.currentTimeMillis().toString(), n, color("bg"), color("surface"), color("bubble"), color("text"), color("accent"))
                        } catch (_: Exception) { null }
                        if (d == null) { Pal.dialog(a).setTitle("Could not read the palette").setMessage("Try again with a simpler description.").setPositiveButton("OK", null).show(); return@ask }
                        val preview = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14)); background = Pal.round(d.bg, 20) }
                        preview.addView(label(d.name, 20f, d.text, true))
                        preview.addView(label("A calm, readable conversation space", 14f, d.text).apply { setPadding(0, dp(8), 0, dp(12)) })
                        preview.addView(label("Message preview  ·  Send", 14f, Pal.onColor(d.accent), true).apply { background = Pal.round(d.accent, 18); setPadding(dp(14), dp(10), dp(14), dp(10)) })
                        Pal.dialog(a).setTitle("Preview theme").setView(preview).setNegativeButton("Try another", null)
                            .setPositiveButton("Save & apply") { _, _ -> Pal.saveTheme(prefs, d); Pal.set(d); prefs.edit().putString("theme", d.id).apply(); changed(); build() }.show()
                    }
                }
            }
    }

    private fun pickColor(initial: Int, onPick: (Int) -> Unit) {
        val hsv = FloatArray(3); Color.colorToHSV(initial, hsv)
        val swatch = View(a)
        val hex = EditText(a).apply { setSingleLine(); setTextColor(Pal.text); setHintTextColor(Pal.dim); hint = "#RRGGBB" }
        var guard = false
        fun bar(max: Int, p: Int) = SeekBar(a).apply { this.max = max; progress = p }
        val h = bar(360, hsv[0].toInt()); val s = bar(100, (hsv[1] * 100).toInt()); val vv = bar(100, (hsv[2] * 100).toInt())
        fun curColor() = Color.HSVToColor(floatArrayOf(h.progress.toFloat(), s.progress / 100f, vv.progress / 100f))
        fun sync() {
            val col = curColor()
            swatch.background = Pal.round(col, 12, Pal.mix(Pal.text, Pal.bg, 0.3f), 1)
            guard = true; hex.setText(String.format("#%06X", col and 0xFFFFFF)); guard = false
        }
        val l = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { if (!guard) sync() }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }
        h.setOnSeekBarChangeListener(l); s.setOnSeekBarChangeListener(l); vv.setOnSeekBarChangeListener(l)
        hex.doOnTextChanged { t, _, _, _ ->
            val str = t?.toString()?.trim() ?: ""
            if (!guard && Regex("#?[0-9a-fA-F]{6}").matches(str)) {
                val col = Color.parseColor(if (str.startsWith("#")) str else "#$str")
                val f = FloatArray(3); Color.colorToHSV(col, f)
                guard = true
                h.progress = f[0].toInt(); s.progress = (f[1] * 100).toInt(); vv.progress = (f[2] * 100).toInt()
                guard = false
                swatch.background = Pal.round(col, 12, Pal.mix(Pal.text, Pal.bg, 0.3f), 1)
            }
        }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), 0) }
        box.addView(swatch, LinearLayout.LayoutParams(-1, dp(56)))
        box.addView(hex, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        box.addView(label("Hue", 12f, Pal.dim)); box.addView(h)
        box.addView(label("Saturation", 12f, Pal.dim)); box.addView(s)
        box.addView(label("Brightness", 12f, Pal.dim)); box.addView(vv)
        sync()
        Pal.dialog(a).setTitle("Pick a colour").setView(box)
            .setPositiveButton("OK") { _, _ -> onPick(curColor()) }
            .setNegativeButton("Cancel", null).show()
    }
}
