package com.perchat.app

import android.app.Dialog
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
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

/** The app's colour palette. Views carry tags such as "c:text d:user i:dim" which apply() turns into real colours. */
object Pal {
    var density = 1f
    var def = ThemeSpec.presets[0]
    var bg = 0; var surface = 0; var bubble = 0; var text = 0; var accent = 0; var dim = 0; var stroke = 0
    var bg2 = 0; var accent2 = 0; var bubble2 = 0
    var scale = 1f
    var light = false
    var id = "dark"
    /** Goes up on every theme change, so cached views know to redraw. */
    var stamp = 0

    val presets get() = ThemeSpec.presets
    private const val MINE = "my_themes"

    fun init(density: Float, prefs: SharedPreferences) {
        this.density = density
        scale = prefs.getFloat("text_scale", 1f)
        migrate(prefs)
        val tid = prefs.getString("theme", "dark") ?: "dark"
        set(find(prefs, tid) ?: presets[0])
    }

    /** The single "custom" theme of older versions becomes a saved theme. */
    private fun migrate(p: SharedPreferences) {
        // themes saved by the 2.x theme editor, stored as a JSON list
        p.getString("custom_themes", null)?.let { json ->
            var selected: String? = null
            try {
                val a = org.json.JSONArray(json)
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    fun h(k: String) = ThemeSpec.hex(o.getInt(k))
                    val d = ThemeSpec.parse("${ThemeSpec.cleanName(o.getString("name"))} | bg=${h("bg")} | surface=${h("surface")} | bubble=${h("bubble")} | text=${h("text")} | accent=${h("accent")}") ?: continue
                    keep(p, d)
                    if (p.getString("theme", "") == o.getString("id")) selected = d.id
                }
            } catch (_: Exception) {}
            p.edit().remove("custom_themes").apply { selected?.let { putString("theme", it) } }.apply()
        }
        if (!p.contains("c_bg")) return
        fun h(k: String) = ThemeSpec.hex(p.getInt(k, 0))
        val d = ThemeSpec.parse("Custom | bg=${h("c_bg")} | surface=${h("c_surface")} | bubble=${h("c_bubble")} | text=${h("c_text")} | accent=${h("c_accent")}")
        if (d != null) keep(p, d)
        val e = p.edit().remove("c_bg").remove("c_surface").remove("c_bubble").remove("c_text").remove("c_accent")
        if (d != null && p.getString("theme", "") == "custom") e.putString("theme", d.id)
        e.apply()
    }

    fun mine(p: SharedPreferences): List<ThemeDef> =
        (p.getString(MINE, "") ?: "").lines().filter { it.isNotBlank() }.mapNotNull { ThemeSpec.parse(it) }

    private fun store(p: SharedPreferences, list: List<ThemeDef>) {
        p.edit().putString(MINE, list.joinToString("\n") { ThemeSpec.encode(it) }).apply()
    }

    /** Saves a user theme, replacing one with the same name. */
    fun keep(p: SharedPreferences, d: ThemeDef) {
        val list = mine(p).toMutableList()
        val i = list.indexOfFirst { it.id == d.id }
        if (i >= 0) list[i] = d else list.add(d)
        store(p, list)
    }

    /** Saves a theme an AI made. A different theme with the same name is kept: the new one gets a number. */
    fun keepNew(p: SharedPreferences, d: ThemeDef, replaceId: String?): ThemeDef {
        val taken = mine(p).map { it.id }.toSet()
        var out = d
        var n = 2
        while (out.id != replaceId && out.id in taken) {
            val name = ThemeSpec.cleanName(d.name.take(24) + " " + n++)
            out = d.copy(name = name, id = ThemeSpec.userId(name))
        }
        keep(p, out)
        return out
    }

    fun forget(p: SharedPreferences, id: String) = store(p, mine(p).filter { it.id != id })

    fun all(p: SharedPreferences) = mine(p) + presets

    fun find(p: SharedPreferences, id: String) = all(p).firstOrNull { it.id == id }

    /** Looks a theme up by what a person or an AI would call it. */
    fun byName(p: SharedPreferences, q: String): ThemeDef? {
        val s = q.trim().lowercase()
        if (s.isEmpty()) return null
        val list = all(p)
        return list.firstOrNull { it.name.lowercase() == s || it.id == s }
            ?: when (s) { "black" -> list.firstOrNull { it.id == "amoled" }; "white" -> list.firstOrNull { it.id == "light" }; else -> null }
            ?: list.firstOrNull { it.name.lowercase().contains(s) }
    }

    fun use(p: SharedPreferences, d: ThemeDef) { set(d); p.edit().putString("theme", d.id).apply() }

    fun set(d: ThemeDef) {
        def = d; id = d.id; bg = d.bg; surface = d.surface; bubble = d.bubble; text = d.text; accent = d.accent
        bg2 = d.bg2; accent2 = d.accent2; bubble2 = d.bubble2
        dim = mix(text, bg, 0.62f); stroke = mix(text, bg, 0.14f)
        light = lum(bg) > 0.5f
        stamp++
    }

    fun lum(col: Int) = (0.299f * Color.red(col) + 0.587f * Color.green(col) + 0.114f * Color.blue(col)) / 255f
    fun onColor(col: Int) = if (ThemeSpec.contrast(col, Color.WHITE) >= 3.0) Color.WHITE else 0xFF111111.toInt()
    fun alpha(col: Int, a: Int) = (col and 0x00FFFFFF) or (a shl 24)

    /** t = share of [a] */
    fun mix(a: Int, b: Int, t: Float) = ThemeSpec.mix(a, b, t)

    fun dp(v: Int) = (v * density).toInt()

    /** A radius in dp, scaled by the theme's roundness. */
    fun radius(r: Int) = r * density * def.corner / 20f

    fun round(color: Int, r: Int, strokeColor: Int = 0, sw: Int = 0): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = radius(r)
        if (sw > 0) setStroke(maxOf(1, (sw * density).toInt()), strokeColor)
    }

    fun gradient(a: Int, b: Int, r: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(a, b)).apply { cornerRadius = radius(r) }

    /** The main filled button: accent to accent2, with [onColor] of the accent for its content. */
    fun accentFill(r: Int) = gradient(accent, mix(accent2, accent, 0.7f), r)

    fun oval(color: Int): GradientDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    fun accentOval(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(accent, accent2)).apply { shape = GradientDrawable.OVAL }

    fun chip(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), round(alpha(accent, 0x33), 18, accent, 1))
        addState(intArrayOf(), round(alpha(surface, 0xCC), 18, stroke, 1))
    }

    private fun row(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_activated), InsetDrawable(round(alpha(accent, 0x26), 14), dp(10), dp(2), dp(10), dp(2)))
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }

    fun typeface(style: Int): Typeface = Typeface.create(
        when (def.font) { "serif" -> "serif"; "mono" -> "monospace"; "condensed" -> "sans-serif-condensed"; "light" -> "sans-serif-light"; else -> "sans-serif" }, style
    )

    private fun fontOne(v: TextView) {
        val base = v.getTag(R.id.base_font) as? Typeface ?: (v.typeface ?: Typeface.DEFAULT).also { v.setTag(R.id.base_font, it) }
        if (base == Typeface.MONOSPACE) return
        val want = if (def.font == "sans") base else typeface(base.style)
        if (v.typeface != want) v.typeface = want
    }

    /** Gives text views the theme's font, keeping bold/italic. Code stays monospaced. */
    fun font(v: View) {
        if (v is TextView) fontOne(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) font(v.getChildAt(i))
    }

    private fun textColor(v: View, col: Int) {
        if (v is TextView) { v.setTextColor(col); if (v is EditText) v.setHintTextColor(dim) }
    }

    private fun tint(v: View, col: Int) {
        val l = ColorStateList.valueOf(col)
        when (v) { is ImageView -> v.imageTintList = l; is TextView -> v.compoundDrawableTintList = l }
    }

    fun apply(v: View) {
        if (v is TextView) fontOne(v)
        val tag = v.tag as? String
        if (tag != null && tag.contains(':')) for (t in tag.split(' ')) when (t) {
            "c:text" -> textColor(v, text)
            "c:dim" -> textColor(v, dim)
            "c:accent" -> textColor(v, accent)
            "c:onaccent" -> textColor(v, onColor(accent))
            "i:text" -> tint(v, text)
            "i:dim" -> tint(v, dim)
            "i:accent" -> tint(v, accent)
            "i:onaccent" -> tint(v, onColor(accent))
            "b:bg" -> v.background = ThemeBackdrop(def, density)
            "b:solid" -> v.setBackgroundColor(bg)
            "b:surface" -> v.setBackgroundColor(surface)
            "d:user" -> v.background = gradient(bubble, bubble2, 22)
            "d:reply" -> {
                val card = def.replies == "card"
                v.background = if (card) round(alpha(surface, 0xE6), 20, stroke, 1) else null
                if (card) v.setPadding(dp(14), dp(12), dp(14), dp(6)) else v.setPadding(0, 0, 0, 0)
            }
            "d:input" -> v.background = round(surface, 28, mix(accent, stroke, 0.3f), 1)
            "d:suggest" -> v.background = round(alpha(surface, 0xE6), 18, stroke, 1)
            "d:search" -> v.background = round(bubble, 20)
            "d:pill" -> v.background = round(alpha(surface, 0xE6), 20, stroke, 1)
            "d:chip" -> v.background = chip()
            "d:row" -> v.background = row()
            "d:send" -> v.background = accentOval()
            "d:avatar" -> v.background = accentOval()
            "d:primary" -> v.background = accentFill(24)
            "d:dock" -> v.background = round(bubble, 22)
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

