package com.perchat.app

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** A vertical layout that never grows taller than [maxH]; weighted children (the scroll area) shrink to fit. */
class MaxHeightLinear(c: Context, private val maxH: Int) : LinearLayout(c) {
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }
}

/**
 * PerChat's own popup. It follows the app theme and offers the same chained calls as AlertDialog.Builder
 * (setTitle, setMessage, setView, setPositiveButton, setItems ...), plus icon rows.
 */
class Pop(private val a: AppCompatActivity) {
    private val dlg = Dialog(a, R.style.PopTheme)
    private val maxH = (a.resources.displayMetrics.heightPixels * 0.82f).toInt()
    private val card = MaxHeightLinear(a, maxH)
    private val titleTv = TextView(a)
    private val msgTv = TextView(a)
    private val body = LinearLayout(a)
    private val scroll = ScrollView(a)
    private val holder = FrameLayout(a)
    private val btnRow = LinearLayout(a)
    private var cancelable = true
    private var customView: View? = null
    private var hasEdit = false

    private fun dp(v: Int) = Pal.dp(v)

    init {
        card.orientation = LinearLayout.VERTICAL
        card.background = Pal.round(Pal.surface, 24, Pal.stroke, 1)
        card.setPadding(dp(24), dp(22), dp(24), dp(10))
        titleTv.apply { textSize = 19f; setTextColor(Pal.text); typeface = Typeface.DEFAULT_BOLD; visibility = View.GONE; setPadding(0, 0, 0, dp(10)) }
        msgTv.apply { textSize = 15f; setTextColor(Pal.dim); visibility = View.GONE; setLineSpacing(0f, 1.15f); setPadding(0, 0, 0, dp(10)) }
        body.orientation = LinearLayout.VERTICAL
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(body)
        holder.addView(scroll)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.gravity = Gravity.CENTER_VERTICAL
        card.addView(titleTv)
        card.addView(msgTv)
        card.addView(holder, LinearLayout.LayoutParams(-1, 0, 1f))
        card.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        dlg.setContentView(card, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun setTitle(t: CharSequence): Pop { titleTv.text = t; titleTv.visibility = View.VISIBLE; return this }
    fun setMessage(t: CharSequence): Pop { msgTv.text = t; msgTv.visibility = View.VISIBLE; return this }
    fun setCancelable(b: Boolean): Pop { cancelable = b; return this }

    fun setView(v: View): Pop {
        customView = v
        if (v is ScrollView) { holder.removeAllViews(); holder.addView(v) } else body.addView(v)
        if (containsEdit(v)) hasEdit = true
        return this
    }

    private fun containsEdit(v: View): Boolean {
        if (v is EditText) return true
        if (v is ViewGroup) for (i in 0 until v.childCount) if (containsEdit(v.getChildAt(i))) return true
        return false
    }

    private fun ripple(v: View) {
        val tv = TypedValue()
        a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        v.setBackgroundResource(tv.resourceId)
    }

    private fun rowView(label: String, icon: Int, selected: Boolean?, click: () -> Unit): View {
        val r = LinearLayout(a)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.minimumHeight = dp(52)
        r.setPadding(dp(4), dp(6), dp(4), dp(6))
        ripple(r)
        if (icon != 0) r.addView(ImageView(a).apply {
            setImageResource(icon); imageTintList = ColorStateList.valueOf(Pal.dim)
        }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(16) })
        r.addView(TextView(a).apply { text = label; textSize = 16f; setTextColor(Pal.text) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (selected == true) r.addView(ImageView(a).apply {
            setImageResource(R.drawable.ic_check); imageTintList = ColorStateList.valueOf(Pal.accent)
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(12) })
        r.setOnClickListener { click() }
        return r
    }

    /** Rows with an icon each. Tapping one runs its action and closes the popup. */
    fun setRows(rows: List<MenuRow>): Pop {
        rows.forEach { r -> body.addView(rowView(r.label, r.icon, null) { r.act(); dismiss() }) }
        return this
    }

    fun setItems(items: Array<String>, cb: ((Pop, Int) -> Unit)?): Pop {
        items.forEachIndexed { i, t -> body.addView(rowView(t, 0, null) { cb?.invoke(this, i); dismiss() }) }
        return this
    }

    /** Like AlertDialog's single choice list: picking an item does not close the popup by itself. */
    fun setSingleChoiceItems(items: Array<String>, checked: Int, cb: ((Pop, Int) -> Unit)?): Pop {
        items.forEachIndexed { i, t -> body.addView(rowView(t, 0, i == checked) { cb?.invoke(this, i) }) }
        return this
    }

    private var bPos: View? = null
    private var bNeg: View? = null
    private var bNeu: View? = null

    private fun makeButton(text: String, kind: Int, cb: ((Pop, Int) -> Unit)?, which: Int): View {
        val danger = text.startsWith("Delete") || text.startsWith("Remove")
        val b = TextView(a).apply {
            this.text = text; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setTextColor(when { danger && kind == 1 -> 0xFFE5484D.toInt(); kind == 1 -> Pal.accent; else -> Pal.dim })
        }
        ripple(b)
        b.setOnClickListener { cb?.invoke(this, which); dismiss() }
        return b
    }

    fun setPositiveButton(text: String, cb: ((Pop, Int) -> Unit)?): Pop { bPos = makeButton(text, 1, cb, 1); return this }
    fun setNegativeButton(text: String, cb: ((Pop, Int) -> Unit)?): Pop { bNeg = makeButton(text, 0, cb, 2); return this }
    fun setNeutralButton(text: String, cb: ((Pop, Int) -> Unit)?): Pop { bNeu = makeButton(text, 0, cb, 3); return this }

    fun show(): Pop {
        holder.visibility = if (body.childCount == 0 && customView == null) View.GONE else View.VISIBLE
        btnRow.removeAllViews()
        bNeu?.let { btnRow.addView(it) }
        btnRow.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
        bNeg?.let { btnRow.addView(it) }
        bPos?.let { btnRow.addView(it) }
        btnRow.visibility = if (bNeu == null && bNeg == null && bPos == null) View.GONE else View.VISIBLE
        dlg.setCancelable(cancelable)
        dlg.setCanceledOnTouchOutside(cancelable)
        val w = dlg.window
        if (hasEdit) w?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dlg.show()
        w?.setLayout(minOf(a.resources.displayMetrics.widthPixels - dp(40), dp(420)), ViewGroup.LayoutParams.WRAP_CONTENT)
        w?.setGravity(Gravity.CENTER)
        w?.setDimAmount(0.55f)
        firstEdit(card)?.let { it.requestFocus() }
        return this
    }

    private fun firstEdit(v: View): EditText? {
        if (v is EditText) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) firstEdit(v.getChildAt(i))?.let { return it }
        return null
    }

    fun dismiss() { try { dlg.dismiss() } catch (_: Exception) {} }
}
