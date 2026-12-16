package com.perchat.app

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Shows what the AI is doing while it controls other apps: a pill at the top of the screen
 * ("PerChat AI · Tapping “Send”") with a Stop button, plus a ring where it taps / long-presses.
 * Needs "Display over other apps"; without it each step is shown as a toast instead.
 */
class PhoneHud(ctx: Context, private val onStop: () -> Unit) {
    private val app = ctx.applicationContext
    private val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val d = app.resources.displayMetrics
    private val ui = Handler(Looper.getMainLooper())
    private var pill: LinearLayout? = null
    private var label: TextView? = null
    private var marker: View? = null
    private var pillLp: WindowManager.LayoutParams? = null
    private val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
    private val canOverlay get() = Settings.canDrawOverlays(app)
    private var lastToast = ""
    private val dpf get() = d.density

    val active get() = pill != null

    /** Show (or update) the status line. */
    fun show(text: String) {
        if (!canOverlay) {
            if (text != lastToast) { lastToast = text; try { Toast.makeText(app, "PerChat AI: $text", Toast.LENGTH_SHORT).show() } catch (_: Exception) {} }
            return
        }
        if (pill == null) build()
        label?.text = text
    }

    private fun build() {
        val pad = (14 * dpf).toInt()
        val dot = View(app).apply { background = Pal.oval(0xFF4ADE80.toInt()) }
        val tv = TextView(app).apply {
            textSize = 14f; setTextColor(Color.WHITE); maxLines = 2; maxWidth = (d.widthPixels * 0.62f).toInt()
            setPadding((10 * dpf).toInt(), 0, (8 * dpf).toInt(), 0)
        }
        val stop = TextView(app).apply {
            text = "Stop"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFFFF8A8A.toInt())
            setPadding((12 * dpf).toInt(), (6 * dpf).toInt(), (4 * dpf).toInt(), (6 * dpf).toInt())
            setOnClickListener { onStop() }
        }
        val row = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Pal.round(0xF2121216.toInt(), 28, 0xFF3A3A3F.toInt(), 1)
            setPadding(pad, (8 * dpf).toInt(), (10 * dpf).toInt(), (8 * dpf).toInt())
            addView(dot, LinearLayout.LayoutParams((9 * dpf).toInt(), (9 * dpf).toInt()))
            addView(tv); addView(stop)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (44 * dpf).toInt() }
        try { wm.addView(row, lp); pill = row; label = tv; pillLp = lp } catch (_: Exception) { return }
        // gentle pulse on the green dot so it is clear the AI is working
        dot.animate().alpha(0.25f).setDuration(700).withEndAction(object : Runnable {
            var up = false
            override fun run() { if (pill == null) return; up = !up; dot.animate().alpha(if (up) 1f else 0.25f).setDuration(700).withEndAction(this).start() }
        }).start()
    }

    /** While a tap / swipe is being injected the pill lets touches through, so it can never block the AI's own gesture. */
    fun passThrough(ms: Long = 1500) {
        val p = pill ?: return; val lp = pillLp ?: return
        lp.flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(p, lp) } catch (_: Exception) {}
        ui.removeCallbacks(restore)
        ui.postDelayed(restore, ms)
    }
    private val restore = Runnable {
        val p = pill ?: return@Runnable; val lp = pillLp ?: return@Runnable
        lp.flags = flags
        try { wm.updateViewLayout(p, lp) } catch (_: Exception) {}
    }

    /** A ring where the AI touches the screen (pixels). [long] makes it stay for the length of a long press. */
    fun ping(x: Float, y: Float, long: Boolean = false) {
        if (!canOverlay) return
        hideMarker()
        val s = (56 * dpf).toInt()
        val v = FrameLayout(app).apply {
            background = Pal.round(0x334285F4, 28, 0xFF8AB4F8.toInt(), 3).apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
        }
        val lp = WindowManager.LayoutParams(s, s, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; this.x = (x - s / 2f).toInt(); this.y = (y - s / 2f).toInt() }
        try { wm.addView(v, lp); marker = v } catch (_: Exception) { return }
        v.scaleX = 0.4f; v.scaleY = 0.4f
        v.animate().scaleX(1f).scaleY(1f).setDuration(if (long) 900 else 250).start()
        ui.removeCallbacks(rmMarker)
        ui.postDelayed(rmMarker, if (long) 1300 else 650)
    }
    private val rmMarker = Runnable { hideMarker() }
    private fun hideMarker() { marker?.let { try { wm.removeView(it) } catch (_: Exception) {} }; marker = null }

    fun hide() {
        ui.removeCallbacks(restore); ui.removeCallbacks(rmMarker)
        hideMarker()
        pill?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        pill = null; label = null; pillLp = null; lastToast = ""
    }
}
