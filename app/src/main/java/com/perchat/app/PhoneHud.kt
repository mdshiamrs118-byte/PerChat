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
 * ("PerChat AI · Tapping “Send”"), plus a ring where it taps / long-presses.
 * Needs "Display over other apps"; without it each step is shown as a toast instead.
 */
class PhoneHud(ctx: Context) {
    private val app = ctx.applicationContext
    private val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val d = app.resources.displayMetrics
    private val ui = Handler(Looper.getMainLooper())
    private var pill: LinearLayout? = null
    private var label: TextView? = null
    private var marker: View? = null
    private var pillLp: WindowManager.LayoutParams? = null
    // never touchable: every touch goes straight through to the app underneath
    private val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    private val k = 0.6f   // size of the bar relative to before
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
        val u = dpf * k
        val dot = View(app).apply { background = Pal.oval(0xFF4ADE80.toInt()); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val tv = TextView(app).apply {
            textSize = 14f * k; setTextColor(Color.WHITE); maxLines = 1; maxWidth = (d.widthPixels * 0.7f).toInt()
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding((10 * u).toInt(), 0, (4 * u).toInt(), 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val row = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Pal.round(0xF2121216.toInt(), 28, 0xFF3A3A3F.toInt(), 1)
            setPadding((14 * u).toInt(), (8 * u).toInt(), (14 * u).toInt(), (8 * u).toInt())
            addView(dot, LinearLayout.LayoutParams((9 * u).toInt(), (9 * u).toInt()))
            addView(tv)
            // hidden from accessibility so the AI never reads or clicks this bar
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (36 * dpf).toInt() }
        try { wm.addView(row, lp); pill = row; label = tv; pillLp = lp } catch (_: Exception) { return }
        // gentle pulse on the green dot so it is clear the AI is working
        dot.animate().alpha(0.25f).setDuration(700).withEndAction(object : Runnable {
            var up = false
            override fun run() { if (pill == null) return; up = !up; dot.animate().alpha(if (up) 1f else 0.25f).setDuration(700).withEndAction(this).start() }
        }).start()
    }

    /** A ring where the AI touches the screen (pixels). [long] makes it stay for the length of a long press. */
    fun ping(x: Float, y: Float, long: Boolean = false) {
        if (!canOverlay) return
        hideMarker()
        val s = (56 * dpf).toInt()
        val v = FrameLayout(app).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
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
        ui.removeCallbacks(rmMarker)
        hideMarker()
        pill?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        pill = null; label = null; pillLp = null; lastToast = ""
    }
}
