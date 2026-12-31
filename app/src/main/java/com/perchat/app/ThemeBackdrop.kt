package com.perchat.app

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.sin
import kotlin.random.Random

/** The background of a theme: a vertical gradient with an optional faint pattern on top. */
class ThemeBackdrop(private val t: ThemeDef, private val density: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun a(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0 || h <= 0) return
        p.style = Paint.Style.FILL; p.alpha = 255
        p.shader = LinearGradient(0f, 0f, 0f, h, t.bg, t.bg2, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        val d = density
        when (t.pattern) {
            "glow" -> {
                blob(c, w * 0.95f, h * 0.08f, w * 0.85f, t.accent, 0x38)
                blob(c, w * 0.02f, h * 0.72f, w * 0.95f, t.accent2, 0x2C)
            }
            "dots" -> {
                p.color = a(t.accent, 0x2E)
                val step = 26 * d
                var row = 0
                var y = step / 2
                while (y < h) {
                    var x = if (row % 2 == 0) step / 2 else step
                    while (x < w) { c.drawCircle(x, y, 1.6f * d, p); x += step }
                    y += step; row++
                }
            }
            "grid" -> {
                p.color = a(t.accent, 0x1C); p.strokeWidth = d
                val step = 32 * d
                var x = 0f
                while (x < w) { c.drawLine(x, 0f, x, h, p); x += step }
                var y = 0f
                while (y < h) { c.drawLine(0f, y, w, y, p); y += step }
            }
            "lines" -> {
                p.color = a(t.text, 0x0E); p.strokeWidth = d
                var y = 0f
                while (y < h) { c.drawLine(0f, y, w, y, p); y += 6 * d }
            }
            "stars" -> {
                val r = Random(7)   // fixed seed: the sky stays put between redraws
                repeat(110) { i ->
                    val col = if (i % 9 == 0) t.accent else if (i % 13 == 0) t.accent2 else t.text
                    p.color = a(col, 0x30 + r.nextInt(0x60))
                    c.drawCircle(r.nextFloat() * w, r.nextFloat() * h, (0.5f + r.nextFloat() * 1.1f) * d, p)
                }
            }
            "waves" -> {
                for (k in 0..3) {
                    val base = h * (0.62f + 0.1f * k)
                    val path = Path().apply {
                        moveTo(0f, h)
                        var x = 0f
                        while (x <= w + 8 * d) { lineTo(x, base + sin(x / (48 * d) + k * 1.7f) * 12 * d); x += 8 * d }
                        lineTo(w, h); close()
                    }
                    p.color = a(if (k % 2 == 0) t.accent else t.accent2, 0x0D)
                    c.drawPath(path, p)
                }
            }
        }
    }

    private fun blob(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Int) {
        p.color = a(color, 255)
        p.shader = RadialGradient(x, y, r, a(color, alpha), a(color, 0), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p)
        p.shader = null
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
