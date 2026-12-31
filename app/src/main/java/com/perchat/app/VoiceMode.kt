package com.perchat.app

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Wraps Android's speech recogniser and reports the live microphone level. */
class SpeechInput(private val ctx: Context) {
    interface Listener {
        fun onLevel(l: Float)
        fun onPartial(t: String)
        fun onFinal(t: String)
        fun onFail(noSpeech: Boolean, msg: String)
    }

    private var rec: SpeechRecognizer? = null
    var active = false
        private set

    fun available() = SpeechRecognizer.isRecognitionAvailable(ctx)

    fun start(l: Listener, lang: String? = null) {
        stop()
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        rec = r
        active = true
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rms: Float) { if (rec === r) l.onLevel(((rms + 2f) / 11f).coerceIn(0f, 1f)) }
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(e: Int) {
                if (rec !== r) return
                active = false
                val quiet = e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                l.onFail(quiet, when (e) {
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs an internet connection"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is missing"
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recogniser is busy"
                    else -> "Couldn't hear you (error $e)"
                })
            }
            override fun onResults(b: Bundle?) {
                if (rec !== r) return
                active = false
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                if (t.isBlank()) l.onFail(true, "") else l.onFinal(t)
            }
            override fun onPartialResults(b: Bundle?) {
                if (rec !== r) return
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                if (t.isNotBlank()) l.onPartial(t)
            }
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            if (lang != null) { putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang); putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang) }
        })
    }

    fun stop() {
        active = false
        val r = rec
        rec = null
        if (r != null) try { r.cancel(); r.destroy() } catch (_: Exception) {}
    }
}

/** Glowing orb that reacts to the live voice level (like Gemini Live). */
class VoiceOrb(c: Context) : View(c) {
    companion object { const val IDLE = 0; const val LISTENING = 1; const val THINKING = 2; const val SPEAKING = 3 }
    var state = IDLE
    @Volatile var level = 0f
    var muted = false
    private var shown = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arc = RectF()
    private val cols get() = intArrayOf(Pal.accent, Pal.accent2, Pal.mix(Pal.accent, Pal.accent2, 0.5f), Pal.mix(Pal.accent, Pal.text, 0.6f))

    override fun onDraw(cv: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        val target = if (muted) 0.03f else when (state) {
            LISTENING -> level
            THINKING -> 0.16f + 0.07f * sin(t * 3f)
            SPEAKING -> if (level > 0.03f) 0.25f + 0.7f * level else 0.30f + 0.32f * abs(sin(t * 4.1f) * sin(t * 1.9f + 1f))
            else -> 0.05f
        }
        shown += (target - shown) * 0.22f
        val cx = width / 2f; val cy = height / 2f
        val base = minOf(width, height) * 0.19f
        val cols = cols
        for (i in cols.indices) {
            val r = base * (1.2f + shown * (0.9f + 0.35f * i)) * (1f + 0.06f * sin(t * (1.6f + i * 0.7f) + i))
            val ox = cos(t * (0.7f + 0.25f * i) + i * 1.7f) * base * (0.10f + 0.55f * shown)
            val oy = sin(t * (0.9f + 0.2f * i) + i * 2.3f) * base * (0.10f + 0.55f * shown)
            val rgb = cols[i] and 0x00FFFFFF
            paint.shader = RadialGradient(cx + ox, cy + oy, r, intArrayOf(rgb or 0xB8000000.toInt(), rgb), floatArrayOf(0.32f, 1f), Shader.TileMode.CLAMP)
            cv.drawCircle(cx + ox, cy + oy, r, paint)
        }
        paint.shader = null
        paint.color = if (Pal.light) Pal.surface else Color.WHITE
        paint.alpha = if (muted) 110 else 238
        cv.drawCircle(cx, cy, base * (0.8f + shown * 0.4f), paint)
        if (state == THINKING) {
            ring.strokeWidth = base * 0.09f
            ring.color = Pal.accent
            val rr = base * 1.05f
            arc.set(cx - rr, cy - rr, cx + rr, cy + rr)
            cv.drawArc(arc, (t * 260f) % 360f, 95f, false, ring)
        }
        postInvalidateOnAnimation()
    }
}

/** Where a live conversation is shown: the in-app screen or the floating bubble over other apps. */
interface ConvoSurface {
    val orbState: Int
    fun set(state: Int, text: String? = null)
    fun setCaption(you: String, ai: String)
    fun level(l: Float)
    fun setMuted(m: Boolean)
    fun confirm(title: String, msg: String, cb: (Boolean) -> Unit)
    fun minimize()
    fun dismiss()
}

/** Full-screen conversation overlay: orb, status text and live transcript. */
class ConvoUi(private val a: AppCompatActivity, private val onClose: () -> Unit, private val onTap: () -> Unit) : ConvoSurface {
    val orb = VoiceOrb(a)
    private var capView: MaxHeightScroll? = null
    private val status = TextView(a)
    private val transcript = TextView(a)
    private var muted = false
    private var lastState = VoiceOrb.IDLE
    private val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)

    init {
        val root = FrameLayout(a).apply { background = ThemeBackdrop(Pal.def, Pal.density) }
        root.addView(orb, FrameLayout.LayoutParams(-1, -1))
        orb.setOnClickListener { onTap() }
        status.apply { textSize = 20f; setTextColor(Pal.text); gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD }
        transcript.apply { textSize = 17f; setTextColor(Pal.text); gravity = Gravity.START; setLineSpacing(0f, 1.15f) }
        val capScroll = MaxHeightScroll(a, Pal.dp(170)).apply { isVerticalScrollBarEnabled = false; setPadding(Pal.dp(28), 0, Pal.dp(28), 0); addView(transcript) }
        capView = capScroll
        val top = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, Pal.dp(96), 0, 0) }
        top.addView(status)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val bottom = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, 0, 0, Pal.dp(48)) }
        bottom.addView(capScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Pal.dp(28) })
        bottom.addView(ImageButton(a).apply {
            setImageResource(R.drawable.ic_close); imageTintList = ColorStateList.valueOf(Pal.text)
            background = Pal.oval(Pal.bubble); setPadding(Pal.dp(18), Pal.dp(18), Pal.dp(18), Pal.dp(18))
            contentDescription = "End conversation"; setOnClickListener { onClose() }
        }, LinearLayout.LayoutParams(Pal.dp(64), Pal.dp(64)))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        dlg.setContentView(root)
        dlg.setOnDismissListener { onClose() }
        dlg.window?.let { it.statusBarColor = Pal.bg; it.navigationBarColor = Pal.bg }
    }

    fun show() = dlg.show()
    override fun dismiss() { dlg.setOnDismissListener(null); try { dlg.dismiss() } catch (_: Exception) {} }
    override val orbState: Int get() = orb.state
    override fun level(l: Float) { orb.level = l }
    override fun minimize() {}
    override fun confirm(title: String, msg: String, cb: (Boolean) -> Unit) {
        Pal.dialog(a).setTitle(title).setMessage(msg).setCancelable(false)
            .setPositiveButton("Allow") { _, _ -> cb(true) }.setNegativeButton("Deny") { _, _ -> cb(false) }.show()
    }

    override fun set(state: Int, text: String?) {
        lastState = state
        orb.state = state
        status.text = if (muted && state != VoiceOrb.SPEAKING && state != VoiceOrb.THINKING) "Mic is off. Tap the orb to turn it on" else when (state) {
            VoiceOrb.LISTENING -> "Listening…"
            VoiceOrb.THINKING -> "Thinking…"
            VoiceOrb.SPEAKING -> "Speaking…"
            else -> "Tap the orb to talk"
        }
    }

    override fun setMuted(m: Boolean) { muted = m; orb.muted = m; set(if (m && lastState == VoiceOrb.LISTENING) VoiceOrb.IDLE else lastState) }

    override fun setCaption(you: String, ai: String) {
        transcript.text = captionText(you, ai)
        capView?.post { capView?.smoothScrollTo(0, transcript.bottom) }
    }
}
