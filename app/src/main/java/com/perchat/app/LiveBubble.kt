package com.perchat.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A scroll view that never grows taller than [maxH]. */
class MaxHeightScroll(c: Context, private val maxH: Int) : ScrollView(c) {
    override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST)) }
}

/** "You: ..." and "PerChat: ..." as one styled text, used by the live chat screen and the floating bubble. */
fun captionText(you: String, ai: String): CharSequence {
    val sb = SpannableStringBuilder()
    if (you.isNotBlank()) {
        val s = sb.length; sb.append("You: "); sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); sb.append(you.trim())
    }
    if (ai.isNotBlank()) {
        if (sb.isNotEmpty()) sb.append("\n")
        val s = sb.length; sb.append("PerChat: "); sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); sb.append(ai.trim())
    }
    return sb
}

/** The round floating button: a dark orb with a glow and equaliser bars that move with your voice and the AI's voice. */
class BubbleView(c: Context) : View(c) {
    var state = VoiceOrb.IDLE
    @Volatile var level = 0f
    var muted = false
    private var shown = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()

    override fun onDraw(cv: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        val target = if (muted) 0f else when (state) {
            VoiceOrb.LISTENING -> level
            VoiceOrb.THINKING -> 0.2f + 0.1f * sin(t * 4f)
            VoiceOrb.SPEAKING -> if (level > 0.03f) 0.25f + 0.7f * level else 0.3f + 0.35f * abs(sin(t * 4.3f) * sin(t * 1.9f + 1f))
            else -> 0.06f
        }
        shown += (target - shown) * 0.25f
        val cx = width / 2f; val cy = height / 2f
        val r = minOf(width, height) * 0.38f
        val alpha = if (muted) 110 else 255

        // glow that breathes with the voice
        val glowR = r * (1.15f + shown * 0.7f)
        val glow = if (state == VoiceOrb.SPEAKING) 0xFF9B72CB.toInt() else 0xFF4285F4.toInt()
        p.shader = RadialGradient(cx, cy, glowR, intArrayOf((glow and 0x00FFFFFF) or 0xAA000000.toInt(), glow and 0x00FFFFFF), floatArrayOf(0.5f, 1f), Shader.TileMode.CLAMP)
        p.alpha = alpha
        cv.drawCircle(cx, cy, glowR, p)

        // dark body with a blue light at the bottom
        p.shader = RadialGradient(cx, cy + r * 0.75f, r * 1.7f, intArrayOf(0xFF3E6FD8.toInt(), 0xFF111A2E.toInt()), floatArrayOf(0f, 0.85f), Shader.TileMode.CLAMP)
        p.alpha = alpha
        cv.drawCircle(cx, cy, r, p)
        p.shader = null

        // equaliser bars
        p.color = Color.WHITE
        p.alpha = alpha
        val barW = r * 0.14f
        val gap = r * 0.2f
        val maxH = r * 1.0f
        for (i in -2..2) {
            val phase = sin(t * (5f + abs(i)) + i * 1.3f) * 0.5f + 0.5f
            val h = r * 0.18f + (maxH - r * 0.18f) * (0.18f + 0.82f * shown * (0.45f + 0.55f * phase))
            val x = cx + i * (barW + gap)
            rect.set(x - barW / 2, cy - h / 2, x + barW / 2, cy + h / 2)
            cv.drawRoundRect(rect, barW / 2, barW / 2, p)
        }
        if (state == VoiceOrb.THINKING && !muted) {
            stroke.strokeWidth = r * 0.1f; stroke.color = Color.WHITE
            val rr = r * 1.08f
            rect.set(cx - rr, cy - rr, cx + rr, cy + rr)
            cv.drawArc(rect, (t * 260f) % 360f, 80f, false, stroke)
        }
        if (muted) {   // slash through the bars
            stroke.strokeWidth = r * 0.12f; stroke.color = 0xFFFF5A5F.toInt()
            cv.drawLine(cx - r * 0.55f, cy - r * 0.55f, cx + r * 0.55f, cy + r * 0.55f, stroke)
        }
        postInvalidateOnAnimation()
    }
}

/**
 * The live chat while you are in another app: a draggable bubble with a caption box above it.
 * Tap = back to PerChat, long-press = mic on/off, drag to the bottom = end the live chat.
 */
class BubbleSurface(
    ctx: Context, private val ui: Handler,
    private val onTap: () -> Unit, private val onLong: () -> Unit, private val onDismissed: () -> Unit
) : ConvoSurface {
    private val app = ctx.applicationContext
    private val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = app.getSharedPreferences("perchat", Context.MODE_PRIVATE)
    private val d = app.resources.displayMetrics
    private val size = (64 * d.density).toInt()
    private val bubble = BubbleView(app)
    private val capText = TextView(app)
    private val capScroll = MaxHeightScroll(app, (132 * d.density).toInt())
    private var target: FrameLayout? = null
    private var card: View? = null
    private var added = false
    private var moved = false
    private var longFired = false
    private val longRun = Runnable {
        if (!moved) { longFired = true; bubble.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onLong() }
    }
    private var you = ""
    private var ai = ""
    // the caption box goes away once nothing new has been said for a while
    private val hideCaption = object : Runnable {
        override fun run() {
            if (bubble.state == VoiceOrb.SPEAKING) { ui.postDelayed(this, 2000); return }
            capScroll.animate().alpha(0f).setDuration(350).withEndAction { capScroll.visibility = View.GONE }.start()
        }
    }
    private val flagsBase = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private val lpB = WindowManager.LayoutParams(
        size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flagsBase or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = prefs.getInt("bubble_x", d.widthPixels - size - (6 * d.density).toInt())
        y = prefs.getInt("bubble_y", (d.heightPixels * 0.62f).toInt())
    }
    private val lpC = WindowManager.LayoutParams(
        d.widthPixels - (32 * d.density).toInt(), WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flagsBase or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT
    )

    init {
        capText.apply { textSize = 17f; setTextColor(0xFFFFFFFF.toInt()); setLineSpacing(0f, 1.15f); setPadding(0, 0, 0, 0) }
        capScroll.apply {
            isVerticalScrollBarEnabled = false
            background = Pal.round(0xE61B1B1F.toInt(), 22)
            setPadding((18 * d.density).toInt(), (14 * d.density).toInt(), (18 * d.density).toInt(), (14 * d.density).toInt())
            addView(capText)
            visibility = View.GONE
        }
        var downX = 0f; var downY = 0f; var sx = 0; var sy = 0
        val slop = 10 * d.density
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; sx = lpB.x; sy = lpB.y; moved = false; longFired = false; ui.postDelayed(longRun, 550); true }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop)) { moved = true; ui.removeCallbacks(longRun); showTarget() }
                    if (moved) {
                        lpB.x = (sx + e.rawX - downX).toInt().coerceIn(0, d.widthPixels - size)
                        lpB.y = (sy + e.rawY - downY).toInt().coerceIn(0, d.heightPixels - size)
                        try { wm.updateViewLayout(bubble, lpB) } catch (_: Exception) {}
                        positionCaption(); updateTarget()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ui.removeCallbacks(longRun)
                    if (moved) {
                        val over = overTarget()
                        hideTarget()
                        if (over && e.action == MotionEvent.ACTION_UP) onDismissed()
                        else {
                            lpB.x = if (lpB.x + size / 2 < d.widthPixels / 2) (6 * d.density).toInt() else d.widthPixels - size - (6 * d.density).toInt()
                            try { wm.updateViewLayout(bubble, lpB) } catch (_: Exception) {}
                            prefs.edit().putInt("bubble_x", lpB.x).putInt("bubble_y", lpB.y).apply()
                            positionCaption()
                        }
                    } else if (!longFired && e.action == MotionEvent.ACTION_UP) onTap()
                    true
                }
                else -> false
            }
        }
    }

    fun show() {
        if (added) return
        try { wm.addView(bubble, lpB); wm.addView(capScroll, lpC); added = true; positionCaption() } catch (_: Exception) {}
    }

    fun restore(state: Int, muted: Boolean) { bubble.state = state; bubble.muted = muted }

    private fun positionCaption() {
        if (!added) return
        val above = lpB.y > 190 * d.density
        lpC.gravity = (if (above) Gravity.BOTTOM else Gravity.TOP) or Gravity.START
        lpC.x = (16 * d.density).toInt()
        lpC.y = if (above) d.heightPixels - lpB.y + (8 * d.density).toInt() else lpB.y + size + (8 * d.density).toInt()
        try { wm.updateViewLayout(capScroll, lpC) } catch (_: Exception) {}
    }

    // ---------- drag-to-dismiss target ----------
    private fun showTarget() {
        if (target != null) return
        val t = FrameLayout(app).apply {
            background = Pal.oval(0xCC2B2B2F.toInt())
            addView(ImageView(app).apply {
                setImageResource(R.drawable.ic_close); imageTintList = ColorStateList.valueOf(Color.WHITE)
                val pd = (18 * d.density).toInt(); setPadding(pd, pd, pd, pd)
            }, FrameLayout.LayoutParams(-1, -1))
        }
        val tsize = (64 * d.density).toInt()
        val lp = WindowManager.LayoutParams(tsize, tsize, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flagsBase or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = (48 * d.density).toInt()
        }
        try { wm.addView(t, lp); target = t } catch (_: Exception) {}
    }

    private fun hideTarget() { target?.let { try { wm.removeView(it) } catch (_: Exception) {} }; target = null }

    private fun overTarget(): Boolean {
        val cx = lpB.x + size / 2; val cy = lpB.y + size / 2
        return cy > d.heightPixels - 190 * d.density && abs(cx - d.widthPixels / 2) < 100 * d.density
    }

    private fun updateTarget() {
        val t = target ?: return
        val over = overTarget()
        t.scaleX = if (over) 1.3f else 1f; t.scaleY = t.scaleX
        t.background = Pal.oval(if (over) 0xFFE5484D.toInt() else 0xCC2B2B2F.toInt())
    }

    // ---------- ConvoSurface ----------
    override val orbState: Int get() = bubble.state
    override fun set(state: Int, text: String?) { bubble.state = state }
    override fun level(l: Float) { bubble.level = l }
    override fun setMuted(m: Boolean) { bubble.muted = m }
    override fun minimize() {}

    override fun setCaption(you: String, ai: String) {
        val same = you == this.you && ai == this.ai
        this.you = you; this.ai = ai
        if (!added || same && capText.text.isNotEmpty()) return
        ui.removeCallbacks(hideCaption)
        capScroll.animate().cancel()
        if (you.isBlank() && ai.isBlank()) { capText.text = ""; capScroll.visibility = View.GONE; return }
        capScroll.alpha = 1f
        capText.text = captionText(you, ai)
        // longer text stays a little longer
        ui.postDelayed(hideCaption, (4000L + (you.length + ai.length) * 20L).coerceAtMost(9000L))
        capScroll.visibility = View.VISIBLE
        capScroll.post { capScroll.smoothScrollTo(0, capText.bottom) }
    }

    override fun confirm(title: String, msg: String, cb: (Boolean) -> Unit) {
        card?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        val pad = (20 * d.density).toInt()
        val c = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL; background = Pal.round(0xFF1B1B1F.toInt(), 22, 0xFF3A3A3F.toInt(), 1); setPadding(pad, pad, pad, (10 * d.density).toInt())
            addView(TextView(app).apply { text = title; textSize = 18f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD })
            addView(TextView(app).apply { text = msg; textSize = 14f; setTextColor(0xFFC8C8CC.toInt()); setPadding(0, (8 * d.density).toInt(), 0, (12 * d.density).toInt()) })
            val row = LinearLayout(app).apply { gravity = Gravity.END }
            fun btn(t: String, col: Int, ok: Boolean) = TextView(app).apply {
                text = t; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(col)
                setPadding(pad, (12 * d.density).toInt(), pad, (12 * d.density).toInt())
                setOnClickListener { card?.let { v -> try { wm.removeView(v) } catch (_: Exception) {} }; card = null; cb(ok) }
            }
            row.addView(btn("Deny", 0xFFC8C8CC.toInt(), false)); row.addView(btn("Allow", 0xFF8AB4F8.toInt(), true))
            addView(row)
        }
        val lp = WindowManager.LayoutParams(d.widthPixels - (40 * d.density).toInt(), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flagsBase, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER }
        try { wm.addView(c, lp); card = c } catch (_: Exception) { cb(false) }
    }

    override fun dismiss() {
        ui.removeCallbacks(longRun)
        ui.removeCallbacks(hideCaption)
        hideTarget()
        card?.let { try { wm.removeView(it) } catch (_: Exception) {} }; card = null
        if (added) {
            try { wm.removeView(bubble) } catch (_: Exception) {}
            try { wm.removeView(capScroll) } catch (_: Exception) {}
        }
        added = false
    }
}
