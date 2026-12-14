package com.perchat.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * The voice assistant that opens on top of whatever app you are using (like Gemini's bottom bar).
 * It talks to the running PerChat instance, so the AI, memory, tools and spoken replies all work from here.
 */
class AssistActivity : AppCompatActivity(), ConvoSurface {
    private lateinit var orb: VoiceOrb
    private lateinit var status: TextView
    private lateinit var reply: TextView
    private lateinit var typeRow: LinearLayout
    private lateinit var input: EditText
    private lateinit var pill: LinearLayout
    private var detached = false
    private val micPerm = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else { set(VoiceOrb.IDLE); status.text = "Microphone permission is needed" }
    }

    private fun dp(v: Int) = Pal.dp(v)
    private fun main(): MainActivity? = MainActivity.instance?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Pal.init(resources.displayMetrics.density, getSharedPreferences("perchat", MODE_PRIVATE))
        val root = android.widget.FrameLayout(this)
        root.setOnClickListener { finish() }

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(12), dp(14)); gravity = Gravity.BOTTOM }
        reply = TextView(this).apply {
            textSize = 16f * Pal.scale; setTextColor(Pal.text); maxLines = 9; ellipsize = android.text.TextUtils.TruncateAt.END
            background = Pal.round(Pal.surface, 24, Pal.stroke, 1); setPadding(dp(18), dp(14), dp(18), dp(14)); visibility = View.GONE
            setLineSpacing(0f, 1.15f)
        }
        column.addView(reply, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        pill = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Pal.round(Pal.surface, 36, Pal.stroke, 1)
            setPadding(dp(10), dp(8), dp(10), dp(8)); isClickable = true
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        orb = VoiceOrb(this)
        orb.setOnClickListener { main()?.tapExternal() }
        row.addView(orb, LinearLayout.LayoutParams(dp(64), dp(56)))
        status = TextView(this).apply { textSize = 16f; setTextColor(Pal.text); maxLines = 2; setPadding(dp(4), 0, dp(8), 0); text = "Starting…" }
        row.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        fun ib(res: Int, desc: String, click: () -> Unit) = ImageButton(this).apply {
            setImageResource(res); imageTintList = ColorStateList.valueOf(Pal.text); contentDescription = desc
            background = Pal.oval(Pal.bubble); setPadding(dp(11), dp(11), dp(11), dp(11)); setOnClickListener { click() }
        }
        row.addView(ib(R.drawable.ic_keyboard, "Type instead") { toggleTyping() }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) })
        row.addView(ib(R.drawable.ic_mic, "Talk") { main()?.tapExternal() }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) })
        row.addView(ib(R.drawable.ic_close, "Close") { finish() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        pill.addView(row)

        typeRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE; setPadding(dp(8), dp(6), dp(4), dp(2)) }
        input = EditText(this).apply {
            hint = "Type a message"; setTextColor(Pal.text); setHintTextColor(Pal.dim); textSize = 16f
            background = Pal.round(Pal.bubble, 22); setPadding(dp(16), dp(10), dp(16), dp(10)); setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, _, _ -> sendTyped(); true }
        }
        typeRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        typeRow.addView(ib(R.drawable.ic_send, "Send") { sendTyped() }.apply { imageTintList = ColorStateList.valueOf(Pal.bg); background = Pal.oval(Pal.text) },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) })
        pill.addView(typeRow)
        column.addView(pill, LinearLayout.LayoutParams(-1, -2))
        root.addView(column, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)

        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) begin()
        else micPerm.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    private fun begin() {
        val act = main()
        if (act == null) {
            set(VoiceOrb.IDLE); status.text = "PerChat isn't running"
            reply.visibility = View.VISIBLE
            reply.text = "Tap here to open PerChat once. Turn on “Keep PerChat running” in Tools so the assistant is always ready."
            reply.setOnClickListener { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
            return
        }
        if (!act.beginExternal(this)) { set(VoiceOrb.IDLE); status.text = "PerChat is busy, try again in a moment" }
    }

    private fun toggleTyping() {
        val show = typeRow.visibility != View.VISIBLE
        typeRow.visibility = if (show) View.VISIBLE else View.GONE
        if (show) { input.requestFocus(); (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(input, 0) }
    }

    private fun sendTyped() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        reply.visibility = View.GONE
        main()?.sendExternal(t)
    }

    // ---------- ConvoSurface ----------
    override val orbState: Int get() = orb.state

    override fun set(state: Int, text: String?) {
        if (isDestroyed) return
        orb.state = state
        if (state != VoiceOrb.LISTENING || text != null) status.text = when (state) {
            VoiceOrb.LISTENING -> "Listening…"
            VoiceOrb.THINKING -> "Thinking…"
            VoiceOrb.SPEAKING -> "Speaking…"
            else -> "Tap the mic to talk"
        }
    }

    override fun setText(t: String) {
        if (isDestroyed) return
        if (orb.state == VoiceOrb.LISTENING) { if (t.isNotBlank()) status.text = t }
        else if (t.isNotBlank()) { reply.text = t; reply.visibility = View.VISIBLE }
    }

    override fun level(l: Float) { orb.level = l }

    override fun confirm(title: String, msg: String, cb: (Boolean) -> Unit) {
        Pal.dialog(this).setTitle(title).setMessage(msg).setCancelable(false)
            .setPositiveButton("Allow") { _, _ -> cb(true) }.setNegativeButton("Deny") { _, _ -> cb(false) }.show()
    }

    /** The AI starts controlling other apps: get out of the way but let it finish. */
    override fun minimize() {
        detached = true
        main()?.detachSurface()
        finish()
    }

    override fun dismiss() { detached = true; finish() }

    override fun onStop() { super.onStop(); if (!isFinishing) finish() }

    override fun onDestroy() {
        if (!detached) main()?.endExternal()
        super.onDestroy()
    }
}

/** Quick Settings tile: pull down the shade and tap to talk to PerChat from anywhere. */
class AssistTile : TileService() {
    override fun onStartListening() { qsTile?.apply { state = Tile.STATE_INACTIVE; label = "Talk to PerChat"; updateTile() } }

    override fun onClick() {
        val i = Intent(this, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}
