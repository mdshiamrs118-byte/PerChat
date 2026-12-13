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
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/** Translator tool: typed or spoken text, one-tap speech output and a two-way "live" interpreter. */
class TranslatorUi(
    private val a: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val speaker: Speaker,
    private val speechIn: SpeechInput,
    private val ask: (String, (String) -> Unit, (Boolean) -> Unit) -> Unit,
    private val withMic: (() -> Unit) -> Unit
) {
    class Lang(val name: String, val tag: String)

    companion object {
        const val AUTO = "auto"
        val langs = listOf(
            Lang("English", "en-US"), Lang("Spanish", "es-ES"), Lang("French", "fr-FR"), Lang("German", "de-DE"), Lang("Italian", "it-IT"),
            Lang("Portuguese", "pt-BR"), Lang("Russian", "ru-RU"), Lang("Arabic", "ar-SA"), Lang("Hindi", "hi-IN"), Lang("Bengali", "bn-BD"),
            Lang("Urdu", "ur-PK"), Lang("Chinese (Simplified)", "zh-CN"), Lang("Chinese (Traditional)", "zh-TW"), Lang("Japanese", "ja-JP"),
            Lang("Korean", "ko-KR"), Lang("Turkish", "tr-TR"), Lang("Dutch", "nl-NL"), Lang("Polish", "pl-PL"), Lang("Ukrainian", "uk-UA"),
            Lang("Swedish", "sv-SE"), Lang("Norwegian", "nb-NO"), Lang("Danish", "da-DK"), Lang("Finnish", "fi-FI"), Lang("Greek", "el-GR"),
            Lang("Hebrew", "he-IL"), Lang("Thai", "th-TH"), Lang("Vietnamese", "vi-VN"), Lang("Indonesian", "id-ID"), Lang("Malay", "ms-MY"),
            Lang("Filipino", "fil-PH"), Lang("Czech", "cs-CZ"), Lang("Romanian", "ro-RO"), Lang("Hungarian", "hu-HU"), Lang("Persian", "fa-IR"),
            Lang("Swahili", "sw-KE"), Lang("Tamil", "ta-IN"), Lang("Telugu", "te-IN")
        )
    }

    private var from = prefs.getString("tr_from", AUTO) ?: AUTO
    private var to = prefs.getString("tr_to", "es-ES") ?: "es-ES"
    private lateinit var dlg: Dialog
    private lateinit var input: EditText
    private lateinit var output: TextView
    private lateinit var fromBtn: TextView
    private lateinit var toBtn: TextView
    private lateinit var goBtn: TextView
    private lateinit var status: TextView
    private lateinit var liveBtn: TextView
    private lateinit var micBtn: ImageButton
    private lateinit var speakBtn: ImageButton
    private var busy = false
    private var live = false
    private var side = 0
    private var fails = 0
    private var outText = ""

    private fun dp(v: Int) = Pal.dp(v)
    private fun toast(m: String) = Toast.makeText(a, m, Toast.LENGTH_SHORT).show()
    private fun name(tag: String) = if (tag == AUTO) "Detect language" else langs.firstOrNull { it.tag == tag }?.name ?: tag

    private fun icon(res: Int, desc: String, tint: Int = Pal.dim, size: Int = 44) = ImageButton(a).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(tint); contentDescription = desc
        setBackgroundColor(Color.TRANSPARENT); setPadding(dp(10), dp(10), dp(10), dp(10))
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    private fun pill(text: String) = TextView(a).apply {
        this.text = text; textSize = 15f; setTextColor(Pal.text); gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD; setPadding(dp(12), dp(12), dp(12), dp(12))
        background = Pal.round(Pal.bubble, 22)
        setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chev_d, 0)
        compoundDrawableTintList = ColorStateList.valueOf(Pal.dim)
        maxLines = 1
    }

    fun show() {
        dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Pal.bg); setPadding(0, dp(28), 0, 0) }

        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(16), 0) }
        head.addView(icon(R.drawable.ic_chev_l, "Back", Pal.text, 48).apply { setOnClickListener { dlg.dismiss() } })
        head.addView(TextView(a).apply { text = "Translator"; textSize = 22f; setTextColor(Pal.text); typeface = Typeface.DEFAULT_BOLD })
        root.addView(head, LinearLayout.LayoutParams(-1, dp(56)))

        val langRow = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(8)) }
        fromBtn = pill(name(from)); toBtn = pill(name(to))
        fromBtn.setOnClickListener { pickLang(true) }
        toBtn.setOnClickListener { pickLang(false) }
        langRow.addView(fromBtn, LinearLayout.LayoutParams(0, -2, 1f))
        langRow.addView(icon(R.drawable.ic_swap, "Swap languages", Pal.text, 48).apply { setOnClickListener { swap() } })
        langRow.addView(toBtn, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(langRow, LinearLayout.LayoutParams(-1, -2))

        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(16)) }

        // input card
        val inCard = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = Pal.round(Pal.surface, 22, Pal.stroke, 1); setPadding(dp(14), dp(10), dp(10), dp(8)) }
        input = EditText(a).apply {
            hint = "Type or tap the mic…"; setTextColor(Pal.text); setHintTextColor(Pal.dim); background = null
            textSize = 18f * Pal.scale; minLines = 4; maxLines = 9; gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        inCard.addView(input, LinearLayout.LayoutParams(-1, -2))
        val inRow = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        micBtn = icon(R.drawable.ic_mic, "Speak").apply { setOnClickListener { dictate() } }
        inRow.addView(micBtn)
        inRow.addView(icon(R.drawable.ic_close, "Clear").apply { setOnClickListener { input.setText(""); output.text = ""; outText = "" } })
        inRow.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
        goBtn = TextView(a).apply {
            text = "Translate"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(Pal.onColor(Pal.accent)); background = Pal.round(Pal.accent, 22); setPadding(dp(22), dp(11), dp(22), dp(11))
            setOnClickListener { if (!busy) translate(input.text.toString(), from, to) }
        }
        inRow.addView(goBtn)
        inCard.addView(inRow, LinearLayout.LayoutParams(-1, -2))
        body.addView(inCard, LinearLayout.LayoutParams(-1, -2))

        // output card
        val outCard = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = Pal.round(Pal.bubble, 22); setPadding(dp(16), dp(14), dp(10), dp(8)) }
        output = TextView(a).apply { textSize = 18f * Pal.scale; setTextColor(Pal.text); setTextIsSelectable(true); minLines = 3; setLineSpacing(0f, 1.15f) }
        outCard.addView(output, LinearLayout.LayoutParams(-1, -2))
        val outRow = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        outRow.addView(icon(R.drawable.ic_copy, "Copy").apply {
            setOnClickListener {
                if (outText.isNotBlank()) {
                    (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("translation", outText))
                    toast("Copied")
                }
            }
        })
        speakBtn = icon(R.drawable.ic_volume, "Read aloud").apply { setOnClickListener { speakOut() } }
        outRow.addView(speakBtn)
        outCard.addView(outRow, LinearLayout.LayoutParams(-1, -2))
        body.addView(outCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // live interpreter
        status = TextView(a).apply { textSize = 14f; setTextColor(Pal.dim); gravity = Gravity.CENTER }
        body.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        liveBtn = TextView(a).apply {
            text = "Live conversation"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(Pal.accent); background = Pal.round(Color.TRANSPARENT, 26, Pal.accent, 2)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_voice, 0, 0, 0)
            compoundDrawablePadding = dp(10); compoundDrawableTintList = ColorStateList.valueOf(Pal.accent)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setOnClickListener { if (live) stopLive() else startLive() }
        }
        body.addView(liveBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        body.addView(TextView(a).apply {
            text = "Live mode listens in one language, speaks the translation, then listens in the other language, so two people can talk."
            textSize = 12f; setTextColor(Pal.dim); gravity = Gravity.CENTER; setPadding(dp(12), dp(8), dp(12), 0)
        })

        root.addView(ScrollView(a).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        dlg.setContentView(root)
        dlg.window?.let { it.statusBarColor = Pal.bg; it.navigationBarColor = Pal.bg }
        dlg.setOnDismissListener { stopLive(); speaker.stop(); speechIn.stop() }
        dlg.show()
    }

    private fun refreshLangs() { fromBtn.text = name(from); toBtn.text = name(to); prefs.edit().putString("tr_from", from).putString("tr_to", to).apply() }

    private fun pickLang(isFrom: Boolean) {
        val list = (if (isFrom) listOf(Lang("Detect language", AUTO)) else listOf()) + langs
        val cur = list.indexOfFirst { it.tag == (if (isFrom) from else to) }
        Pal.dialog(a).setTitle(if (isFrom) "Translate from" else "Translate to")
            .setSingleChoiceItems(list.map { it.name }.toTypedArray(), cur) { d, i ->
                if (isFrom) from = list[i].tag else to = list[i].tag
                d.dismiss(); refreshLangs()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun swap() {
        if (from == AUTO) { toast("Pick a source language first"); return }
        val f = from; from = to; to = f
        val t = outText
        if (t.isNotBlank()) { input.setText(t); outText = ""; output.text = "" }
        refreshLangs()
    }

    private fun translate(text: String, f: String, t: String, finish: (String) -> Unit = {}) {
        if (text.isBlank()) { finish(""); return }
        if (busy) return
        busy = true; goBtn.text = "Translating…"; outText = ""; output.text = ""
        val src = if (f == AUTO) "whatever language it is written in" else name(f)
        val prompt = "Translate the following text from $src to ${name(t)}. Output ONLY the translation: no quotes, no notes, no explanations, no transliteration. " +
            "Keep line breaks, names, numbers and emojis.\n\nText:\n$text"
        ask(prompt, { chunk -> outText += chunk; output.text = outText.trim() }, { ok ->
            busy = false; goBtn.text = "Translate"
            outText = outText.trim().removeSurrounding("\"").trim()
            if (!ok && outText.isBlank()) output.text = "Couldn't translate. Check the bridge and try again."
            else output.text = outText
            finish(if (outText.isBlank()) "" else outText)
        })
    }

    private fun speakOut() {
        if (outText.isBlank()) return
        speakBtn.setImageResource(R.drawable.ic_stop_sq)
        speaker.speak(outText, Locale.forLanguageTag(to)) { speakBtn.setImageResource(R.drawable.ic_volume) }
    }

    private fun micTint(on: Boolean) { micBtn.imageTintList = ColorStateList.valueOf(if (on) Pal.accent else Pal.dim) }

    private fun dictate() {
        if (speechIn.active) { speechIn.stop(); micTint(false); return }
        withMic {
            speaker.stop(); micTint(true)
            speechIn.start(object : SpeechInput.Listener {
                override fun onLevel(l: Float) { micBtn.scaleX = 1f + l * 0.5f; micBtn.scaleY = 1f + l * 0.5f }
                override fun onPartial(t: String) { input.setText(t) }
                override fun onFinal(t: String) { micTint(false); micBtn.scaleX = 1f; micBtn.scaleY = 1f; input.setText(t); translate(t, from, to) }
                override fun onFail(noSpeech: Boolean, msg: String) { micTint(false); micBtn.scaleX = 1f; micBtn.scaleY = 1f; if (!noSpeech && msg.isNotEmpty()) toast(msg) }
            }, if (from == AUTO) null else from)
        }
    }

    // ---------- live interpreter ----------
    private fun startLive() {
        if (from == AUTO) { toast("Choose a specific 'from' language for live mode"); return }
        withMic {
            live = true; side = 0; fails = 0
            speaker.stop(); speechIn.stop()
            liveBtn.text = "Stop live"
            liveListen()
        }
    }

    private fun stopLive() {
        if (!live) return
        live = false
        speechIn.stop(); speaker.stop()
        status.text = ""
        liveBtn.text = "Live conversation"
    }

    private fun liveListen() {
        if (!live) return
        val src = if (side == 0) from else to
        val dst = if (side == 0) to else from
        status.text = "Listening… (${name(src)})"
        speechIn.start(object : SpeechInput.Listener {
            override fun onLevel(l: Float) {}
            override fun onPartial(t: String) { input.setText(t) }
            override fun onFinal(t: String) {
                fails = 0; input.setText(t); status.text = "Translating…"
                translate(t, src, dst) { res ->
                    if (!live) return@translate
                    if (res.isBlank()) liveListen()
                    else {
                        status.text = "Speaking… (${name(dst)})"
                        speaker.speak(res, Locale.forLanguageTag(dst)) { side = 1 - side; liveListen() }
                    }
                }
            }
            override fun onFail(noSpeech: Boolean, msg: String) {
                if (!live) return
                if (noSpeech && ++fails < 4) liveListen()
                else { if (!noSpeech && msg.isNotEmpty()) toast(msg); stopLive() }
            }
        }, src)
    }
}
