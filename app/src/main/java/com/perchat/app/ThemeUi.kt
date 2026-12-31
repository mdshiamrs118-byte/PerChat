package com.perchat.app

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doOnTextChanged

/**
 * Theme studio: ask the AI for a theme, build one by hand, import a code, or pick from the list.
 * [ask] sends a one-off prompt to the current AI: (prompt, onChunk, onDone).
 */
class ThemeUi(
    private val a: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val ask: (String, (String) -> Unit, (Boolean) -> Unit) -> Unit,
    private val changed: () -> Unit
) {
    private lateinit var dlg: Dialog
    private var scrollY = 0
    private var filter = "All"
    private var wish = ""
    private var note = ""
    private var working = false
    private fun dp(v: Int) = Pal.dp(v)
    private fun toast(m: String) = Toast.makeText(a, m, Toast.LENGTH_SHORT).show()

    fun show() {
        dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        build()
        dlg.show()
    }

    private fun label(t: String, size: Float, col: Int, bold: Boolean = false) = TextView(a).apply {
        text = t; textSize = size; setTextColor(col); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(t: String, primary: Boolean, click: () -> Unit) = TextView(a).apply {
        text = t; gravity = Gravity.CENTER; textSize = 14.5f; typeface = Typeface.DEFAULT_BOLD; maxLines = 1
        setTextColor(if (primary) Pal.onColor(Pal.accent) else Pal.text)
        background = if (primary) Pal.accentFill(24) else Pal.round(Pal.bubble, 24)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setOnClickListener { click() }
    }

    private fun lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }

    private fun build() {
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = ThemeBackdrop(Pal.def, Pal.density); setPadding(0, dp(28), 0, 0) }
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(16), 0) }
        head.addView(ImageButton(a).apply {
            setImageResource(R.drawable.ic_chev_l); imageTintList = ColorStateList.valueOf(Pal.text)
            setBackgroundColor(Color.TRANSPARENT); setPadding(dp(12), dp(12), dp(12), dp(12))
            contentDescription = "Back"; setOnClickListener { dlg.dismiss() }
        }, lp(dp(48), dp(48)))
        head.addView(label("Theme studio", 22f, Pal.text, true), lp(0, -2, 1f))
        head.addView(label(Pal.def.name, 13f, Pal.accent, true))
        root.addView(head, lp(-1, dp(56)))

        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), dp(28)) }
        val scroll = ScrollView(a).apply { addView(body) }
        aiCard(body)

        val tools = LinearLayout(a)
        tools.addView(button("Build by hand", false) { editor(Pal.def, false) }, lp(0, -2, 1f, 6, 0, 4))
        tools.addView(button("Import code", false) { importCode() }, lp(0, -2, 1f, 4, 0, 6))
        body.addView(tools, lp(-1, -2, t = 10))

        textSize(body)

        val tabs = LinearLayout(a)
        val mine = Pal.mine(prefs)
        listOf("All", "Dark", "Light", "Mine").forEach { name ->
            tabs.addView(label(if (name == "Mine") "Mine (${mine.size})" else name, 14f, if (filter == name) Pal.onColor(Pal.accent) else Pal.text, true).apply {
                background = if (filter == name) Pal.accentFill(20) else Pal.round(Pal.surface, 20, Pal.stroke, 1)
                setPadding(dp(18), dp(9), dp(18), dp(9))
                setOnClickListener { filter = name; build() }
            }, lp(-2, -2, r = 8))
        }
        body.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(tabs) }, lp(-1, -2, l = 6, t = 8, b = 4))

        val list = when (filter) {
            "Dark" -> Pal.all(prefs).filter { Pal.lum(it.bg) <= 0.5f }
            "Light" -> Pal.all(prefs).filter { Pal.lum(it.bg) > 0.5f }
            "Mine" -> mine
            else -> Pal.all(prefs)
        }
        if (list.isEmpty()) body.addView(label("No themes of your own yet. Ask the AI for one above, or build one by hand.", 14f, Pal.dim).apply {
            gravity = Gravity.CENTER; setPadding(dp(20), dp(24), dp(20), dp(24))
        }, lp(-1, -2))
        list.chunked(2).forEach { pair ->
            val r = LinearLayout(a)
            pair.forEach { r.addView(card(it), lp(0, dp(164), 1f, 6, 6, 6, 6)) }
            if (pair.size == 1) r.addView(View(a), lp(0, 1, 1f, 6, 6, 6, 6))
            body.addView(r, lp(-1, -2))
        }
        body.addView(label("Long-press a theme to edit, copy, share or delete it.", 12f, Pal.dim).apply { gravity = Gravity.CENTER }, lp(-1, -2, t = 10))

        Pal.font(body)
        root.addView(scroll, lp(-1, 0, 1f))
        dlg.setContentView(root)
        scroll.post { scroll.scrollY = scrollY }
        scroll.viewTreeObserver.addOnScrollChangedListener { scrollY = scroll.scrollY }
        dlg.window?.let { it.statusBarColor = Pal.bg; it.navigationBarColor = Pal.bg2 }
    }

    // ---------- ask the AI ----------
    private fun aiCard(body: LinearLayout) {
        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; background = Pal.round(Pal.surface, 24, Pal.mix(Pal.accent, Pal.stroke, 0.4f), 1)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        card.addView(label("✦ Design with AI", 17f, Pal.text, true))
        card.addView(label("Describe a mood, place or colour and your AI builds the theme.", 13f, Pal.dim), lp(-1, -2, t = 4))
        val e = EditText(a).apply {
            hint = "rainy neon Tokyo street, cosy library…"; setText(wish); textSize = 15f
            setTextColor(Pal.text); setHintTextColor(Pal.dim); background = Pal.round(Pal.bubble, 16)
            setPadding(dp(14), dp(10), dp(14), dp(10)); maxLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            doOnTextChanged { t, _, _, _ -> wish = t?.toString() ?: "" }
        }
        card.addView(e, lp(-1, -2, t = 10))
        val row = LinearLayout(a)
        row.addView(button(if (working) "Designing…" else "Create", true) {
            if (wish.isBlank()) toast("Describe the theme first") else design(wish, null)
        }, lp(0, -2, 1f, r = 4))
        row.addView(button("Surprise me", false) {
            design("surprise me with something unexpected and beautiful, " + listOf("inspired by nature", "retro", "futuristic", "pastel", "cinematic", "from a painting style", "inspired by food").random(), null)
        }, lp(0, -2, 1f, l = 4))
        card.addView(row, lp(-1, -2, t = 10))
        card.addView(button("Tweak current theme with the text above", false) {
            if (wish.isBlank()) toast("Say what to change, e.g. \"warmer, rounder\"") else design(wish, Pal.def)
        }, lp(-1, -2, t = 8))
        if (note.isNotBlank()) card.addView(label(note, 13f, Pal.accent), lp(-1, -2, t = 8))
        body.addView(card, lp(-1, -2, l = 6, r = 6))
    }

    private fun design(request: String, base: ThemeDef?) {
        if (working) return
        working = true; note = "Your AI is mixing colours…"; build()
        val out = StringBuilder()
        ask(ThemeSpec.request(request, base), { out.append(it) }) { ok ->
            working = false
            var d = if (ok) ThemeSpec.fromReply(out.toString()) else null
            if (d != null) {
                d = Pal.keepNew(prefs, d, base?.id); Pal.use(prefs, d); changed()
                note = "Made \"${d.name}\" and saved it to Mine."
            } else note = if (ok) "The AI answered without a theme. Try again or switch AI." else "The AI didn't answer. Check the AI chip and try again."
            if (dlg.isShowing) build() else toast(note)
        }
    }

    // ---------- list ----------
    private fun card(d: ThemeDef): View {
        val sel = Pal.id == d.id
        val k = Pal.density * d.corner / 20f
        fun shape(color: Int, r: Int, color2: Int = color) = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(color, color2)
        ).apply { cornerRadius = r * k }
        val card = FrameLayout(a).apply {
            background = ThemeBackdrop(d, Pal.density)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, view.width, view.height, 20 * k) }
            }
            foreground = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 20 * k; setColor(Color.TRANSPARENT)
                setStroke(if (sel) dp(3) else dp(1), if (sel) d.accent else Pal.mix(d.text, d.bg, 0.2f))
            }
            setOnClickListener { pick(d) }
            setOnLongClickListener { menu(d); true }
        }
        // a tiny mock chat in the theme's own colours
        fun bar(w: Int, h: Int, color: Int, r: Int, x: Int, y: Int, gravity: Int = Gravity.TOP or Gravity.START, color2: Int = color) =
            card.addView(View(a).apply { background = shape(color, r, color2) },
                FrameLayout.LayoutParams(dp(w), dp(h), gravity).apply { setMargins(dp(x), dp(y), dp(x), 0) })
        bar(66, 22, d.bubble, 11, 12, 14, Gravity.TOP or Gravity.END, d.bubble2)
        bar(14, 14, d.accent, 14, 12, 46, color2 = d.accent2)
        bar(86, 5, d.text, 3, 34, 47)
        bar(62, 5, Pal.mix(d.text, d.bg, 0.5f), 3, 34, 57)
        card.addView(View(a).apply { background = shape(d.surface, 14).apply { setStroke(dp(1), Pal.mix(d.text, d.bg, 0.2f)) } },
            FrameLayout.LayoutParams(-1, dp(28), Gravity.BOTTOM).apply { setMargins(dp(10), 0, dp(10), dp(36)) })
        card.addView(View(a).apply { background = shape(d.accent, 14, d.accent2) },
            FrameLayout.LayoutParams(dp(20), dp(20), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(14), dp(40)) })
        card.addView(label((if (sel) "✓ " else "") + d.name, 14f, d.text, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(12), 0, dp(12), dp(10)) })
        return card
    }

    private fun pick(d: ThemeDef) { Pal.use(prefs, d); changed(); build() }

    private fun menu(d: ThemeDef) {
        val own = d.id.startsWith("u:")
        val rows = mutableListOf(
            MenuRow(if (own) "Edit" else "Edit a copy", R.drawable.ic_pencil) { editor(d, own) },
            MenuRow("Copy theme code", R.drawable.ic_copy) { copy(ThemeSpec.encode(d)) }
        )
        if (own) rows.add(MenuRow("Delete", R.drawable.ic_trash) {
            Pal.forget(prefs, d.id)
            if (Pal.id == d.id) { Pal.use(prefs, Pal.presets[0]); changed() }
            build()
        })
        showRows(a, d.name, rows)
    }

    private fun copy(t: String) {
        (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("PerChat theme", t))
        toast("Theme code copied")
    }

    private fun field(text: String, hint: String) = EditText(a).apply {
        setText(text); this.hint = hint; setTextColor(Pal.text); setHintTextColor(Pal.dim); textSize = 15f
        background = Pal.round(Pal.bubble, 14); setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun importCode() {
        val e = field("", "Name | bg=#101020 | accent=#ff66aa …")
        Pal.dialog(a).setTitle("Import theme").setMessage("Paste a theme code.").setView(e)
            .setPositiveButton("Import") { _, _ ->
                val d = ThemeSpec.parse(e.text.toString().replace("[[NEWTHEME:", "").replace("]]", ""))
                if (d == null) toast("That doesn't look like a theme code")
                else { Pal.keep(prefs, d); Pal.use(prefs, d); changed(); build() }
            }.setNegativeButton("Cancel", null).show()
    }

    // ---------- text size ----------
    private fun textSize(body: LinearLayout) {
        val pct = label("Text size ${(Pal.scale * 100).toInt()}%", 14f, Pal.dim, true)
        body.addView(pct, lp(-2, -2, l = 8, t = 16))
        val bar = SeekBar(a).apply {
            max = 14; progress = ((Pal.scale - 0.8f) / 0.05f + 0.5f).toInt().coerceIn(0, 14)
            progressTintList = ColorStateList.valueOf(Pal.accent); thumbTintList = ColorStateList.valueOf(Pal.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { pct.text = "Text size ${80 + p * 5}%" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    Pal.scale = 0.8f + (s?.progress ?: 4) * 0.05f
                    prefs.edit().putFloat("text_scale", Pal.scale).apply()
                    changed()
                }
            })
        }
        body.addView(bar, lp(-1, -2, t = 4))
    }

    // ---------- build by hand ----------
    private fun editor(start: ThemeDef, replacing: Boolean) {
        var d = start
        var name = if (replacing) start.name else ThemeSpec.cleanName("My " + start.name)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun render() {
            box.removeAllViews()
            val prev = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; background = ThemeBackdrop(d, Pal.density); setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            fun sample(t: String, col: Int, back: android.graphics.drawable.Drawable?) = TextView(a).apply {
                text = t; textSize = 14f; setTextColor(col); background = back; setPadding(dp(12), dp(8), dp(12), dp(8))
                typeface = Typeface.create(when (d.font) { "serif" -> "serif"; "mono" -> "monospace"; "condensed" -> "sans-serif-condensed"; "light" -> "sans-serif-light"; else -> "sans-serif" }, Typeface.NORMAL)
            }
            fun back(c1: Int, c2: Int = c1) = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)
            ).apply { cornerRadius = d.corner * Pal.density }
            prev.addView(sample("Make me a theme!", d.text, back(d.bubble, d.bubble2)), lp(-2, -2).apply { gravity = Gravity.END })
            prev.addView(sample("Here is how replies look.", d.text, if (d.replies == "card") back(d.surface) else null), lp(-2, -2, t = 6))
            prev.addView(sample("Accent", Pal.onColor(d.accent), back(d.accent, d.accent2)), lp(-2, -2, t = 6))
            box.addView(prev, lp(-1, -2, b = 8))

            val nameBox = field(name, "Theme name").apply {
                setSingleLine(); doOnTextChanged { t, _, _, _ -> name = t?.toString() ?: "" }
            }
            box.addView(nameBox, lp(-1, -2, b = 6))

            fun colorRow(n: String, value: Int, set: (Int) -> Unit) {
                val row = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
                row.addView(View(a).apply { background = Pal.round(value, 16, Pal.mix(Pal.text, Pal.bg, 0.3f), 1) }, lp(dp(32), dp(32)))
                row.addView(label(n, 15f, Pal.text), lp(0, -2, 1f, l = 14))
                row.addView(label(ThemeSpec.hex(value), 12f, Pal.dim))
                row.setOnClickListener { pickColor(value) { set(it); render() } }
                box.addView(row, lp(-1, -2))
            }
            colorRow("Background", d.bg) { d = d.copy(bg = it) }
            colorRow("Background fade", d.bg2) { d = d.copy(bg2 = it) }
            colorRow("Menus and input", d.surface) { d = d.copy(surface = it) }
            colorRow("Your bubble", d.bubble) { d = d.copy(bubble = it) }
            colorRow("Your bubble fade", d.bubble2) { d = d.copy(bubble2 = it) }
            colorRow("Text", d.text) { d = d.copy(text = it) }
            colorRow("Accent", d.accent) { d = d.copy(accent = it) }
            colorRow("Accent fade", d.accent2) { d = d.copy(accent2 = it) }

            fun cycle(n: String, value: String, options: List<String>, set: (String) -> Unit) {
                box.addView(button("$n: $value", false) { set(options[(options.indexOf(value) + 1) % options.size]); render() }, lp(-1, -2, t = 6))
            }
            cycle("Font", d.font, ThemeSpec.FONTS) { d = d.copy(font = it) }
            cycle("Pattern", d.pattern, ThemeSpec.PATTERNS) { d = d.copy(pattern = it) }
            cycle("Replies", d.replies, ThemeSpec.REPLIES) { d = d.copy(replies = it) }
            val rl = label("Roundness ${d.corner}", 13f, Pal.dim)
            box.addView(rl, lp(-2, -2, t = 10))
            box.addView(SeekBar(a).apply {
                max = 28; progress = d.corner
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { rl.text = "Roundness $p" }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) { d = d.copy(corner = s?.progress ?: 20); render() }
                })
            }, lp(-1, -2))
        }
        render()
        Pal.dialog(a).setTitle(if (replacing) "Edit theme" else "New theme").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                val n = ThemeSpec.cleanName(name).ifEmpty { "My theme" }
                val out = ThemeSpec.readable(d.copy(name = n, id = ThemeSpec.userId(n)))
                if (replacing && out.id != start.id) Pal.forget(prefs, start.id)
                Pal.keep(prefs, out); Pal.use(prefs, out); changed(); build()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun pickColor(initial: Int, onPick: (Int) -> Unit) {
        val hsv = FloatArray(3); Color.colorToHSV(initial, hsv)
        val swatch = View(a)
        val hex = field("", "#RRGGBB").apply { setSingleLine() }
        var guard = false
        fun bar(max: Int, p: Int) = SeekBar(a).apply { this.max = max; progress = p }
        val h = bar(360, hsv[0].toInt()); val s = bar(100, (hsv[1] * 100).toInt()); val vv = bar(100, (hsv[2] * 100).toInt())
        fun curColor() = Color.HSVToColor(floatArrayOf(h.progress.toFloat(), s.progress / 100f, vv.progress / 100f))
        fun paint(col: Int) { swatch.background = Pal.round(col, 12, Pal.mix(Pal.text, Pal.bg, 0.3f), 1) }
        var picked = initial
        fun sync() { picked = curColor(); paint(picked); guard = true; hex.setText(ThemeSpec.hex(picked)); guard = false }
        val l = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { if (!guard && u) sync() }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }
        h.setOnSeekBarChangeListener(l); s.setOnSeekBarChangeListener(l); vv.setOnSeekBarChangeListener(l)
        hex.doOnTextChanged { t, _, _, _ ->
            val col = ThemeSpec.color(t?.toString())
            if (!guard && col != null && (t?.toString()?.trim()?.removePrefix("#")?.length == 6)) {
                val f = FloatArray(3); Color.colorToHSV(col, f)
                guard = true
                h.progress = f[0].toInt(); s.progress = (f[1] * 100).toInt(); vv.progress = (f[2] * 100).toInt()
                guard = false
                picked = col; paint(col)
            }
        }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        box.addView(swatch, lp(-1, dp(56)))
        box.addView(hex, lp(-1, -2, t = 8))
        box.addView(label("Hue", 12f, Pal.dim)); box.addView(h)
        box.addView(label("Saturation", 12f, Pal.dim)); box.addView(s)
        box.addView(label("Brightness", 12f, Pal.dim)); box.addView(vv)
        paint(initial); guard = true; hex.setText(ThemeSpec.hex(initial)); guard = false
        Pal.dialog(a).setTitle("Pick a colour").setView(box)
            .setPositiveButton("OK") { _, _ -> onPick(picked) }
            .setNegativeButton("Cancel", null).show()
    }
}
