package com.perchat.app

import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import androidx.appcompat.widget.AppCompatImageView

/** A frame that keeps a fixed height/width ratio (used for image placeholders). */
class RatioFrame(c: Context, private val ratio: Float) : FrameLayout(c) {
    override fun onMeasure(w: Int, h: Int) {
        val maxW = (300 * resources.displayMetrics.density).toInt()
        val width = MeasureSpec.getSize(w).coerceAtMost(maxW)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec((width * ratio).toInt(), MeasureSpec.EXACTLY)
        )
    }
}

/** Fullscreen image with pinch-zoom, pan and double-tap zoom. */
class ZoomImageView(c: Context) : AppCompatImageView(c) {
    private val m = Matrix()
    private val v = FloatArray(9)
    private var base = 1f

    private val scaleDetector = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val cur = scale()
            val target = (cur * d.scaleFactor).coerceIn(base, base * 6f)
            val f = target / cur
            m.postScale(f, f, d.focusX, d.focusY)
            fix(); imageMatrix = m
            return true
        }
    })

    private val gestures = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (scale() > base * 1.05f) fit()
            else { m.postScale(2.5f, 2.5f, e.x, e.y); fix(); imageMatrix = m }
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scale() > base * 1.01f && !scaleDetector.isInProgress) {
                m.postTranslate(-dx, -dy); fix(); imageMatrix = m
            }
            return true
        }
    })

    init { scaleType = ScaleType.MATRIX }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); fit() }
    override fun setImageBitmap(bm: android.graphics.Bitmap?) { super.setImageBitmap(bm); fit() }

    private fun fit() {
        val d = drawable ?: return
        if (width == 0 || height == 0) return
        val dw = d.intrinsicWidth.toFloat(); val dh = d.intrinsicHeight.toFloat()
        base = minOf(width / dw, height / dh)
        m.reset(); m.postScale(base, base)
        m.postTranslate((width - dw * base) / 2f, (height - dh * base) / 2f)
        imageMatrix = m
    }

    private fun scale(): Float { m.getValues(v); return v[Matrix.MSCALE_X] }

    private fun fix() {
        val d = drawable ?: return
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        m.mapRect(r)
        var dx = 0f; var dy = 0f
        if (r.width() <= width) dx = (width - r.width()) / 2f - r.left
        else if (r.left > 0) dx = -r.left else if (r.right < width) dx = width - r.right
        if (r.height() <= height) dy = (height - r.height()) / 2f - r.top
        else if (r.top > 0) dy = -r.top else if (r.bottom < height) dy = height - r.bottom
        m.postTranslate(dx, dy)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        gestures.onTouchEvent(e)
        return true
    }
}
