package com.perchat.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.text.InputType
import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/* ---------------------------------------------------------------------------
   Turns a chat reply (markdown) into plain text that sounds right when spoken.
--------------------------------------------------------------------------- */
fun speechText(md: String): String {
    var s = md
    s = s.replace(Regex("""```[\s\S]*?(```|$)"""), " (code omitted). ")
    s = s.replace(Regex("""`([^`]*)`"""), "\$1")
    s = s.replace(Regex("""!\[[^\]]*]\([^)]*\)"""), "")
    s = s.replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "\$1")
    s = s.replace(Regex("""https?://\S+"""), " link ")
    s = s.replace(Regex("""(?m)^\s{0,3}#{1,6}\s*"""), "")
    s = s.replace(Regex("""(?m)^\s*[-*+]\s+"""), "")
    s = s.replace(Regex("""(?m)^\s*\d+\.\s+"""), "")
    s = s.replace(Regex("""(?m)^\s*>\s?"""), "")
    s = s.replace(Regex("""(?m)^\s*\|?[-:| ]{3,}\|?\s*$"""), "")
    s = s.replace(Regex("""\*{1,3}([^*\n]+)\*{1,3}"""), "\$1")
    s = s.replace(Regex("""(?<!\w)_{1,2}([^_\n]+)_{1,2}(?!\w)"""), "\$1")
    s = s.replace("*", "").replace("|", ", ")
    s = s.replace(Regex("""\p{So}"""), "")
    s = s.replace(Regex("""[ \t]+"""), " ")
    s = s.replace(Regex("""\n{2,}"""), "\n")
    return s.trim()
}

/* ---------------------------------------------------------------------------
   Downloadable offline voices (sherpa-onnx: Piper + Kokoro) and storage
--------------------------------------------------------------------------- */
class VoiceModel(val id: String, val name: String, val desc: String, val mb: Int, val url: String)

object Voices {
    private const val BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"

    val catalog = listOf(
        VoiceModel("kokoro-int8-en-v0_19", "Kokoro  (most natural)", "11 US & UK voices, studio-like quality", 103, BASE + "kokoro-int8-en-v0_19.tar.bz2"),
        VoiceModel("vits-piper-en_US-amy-medium", "Piper · Amy  (US female)", "Clear, friendly, fast", 67, BASE + "vits-piper-en_US-amy-medium.tar.bz2"),
        VoiceModel("vits-piper-en_US-ryan-high", "Piper · Ryan  (US male, high quality)", "Deep, natural male voice", 116, BASE + "vits-piper-en_US-ryan-high.tar.bz2"),
        VoiceModel("vits-piper-en_GB-alba-medium", "Piper · Alba  (UK female)", "British accent", 67, BASE + "vits-piper-en_GB-alba-medium.tar.bz2")
    )

    val kokoroNames = listOf(
        "Default female (US)", "Bella (US female)", "Nicole (US female)", "Sarah (US female)", "Sky (US female)",
        "Adam (US male)", "Michael (US male)", "Emma (UK female)", "Isabella (UK female)", "George (UK male)", "Lewis (UK male)"
    )

    fun root(ctx: Context) = File(ctx.filesDir, "tts")

    fun installed(ctx: Context): List<File> =
        root(ctx).listFiles { f -> f.isDirectory && !f.name.endsWith(".part") }?.sortedBy { it.name } ?: emptyList()

    fun label(dir: File) = catalog.find { it.id == dir.name }?.name?.replace("  ", " ") ?: dir.name

    /** Streams a .tar.bz2 voice package and unpacks it on the fly (no temp archive on disk). */
    @Suppress("DEPRECATION")
    fun download(ctx: Context, url: String, name: String, onProgress: (Long, Long) -> Unit, cancelled: () -> Boolean) {
        val root = root(ctx).apply { mkdirs() }
        val tmp = File(root, "$name.part")
        tmp.deleteRecursively(); tmp.mkdirs()
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 20000; c.readTimeout = 30000; c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "PerChat")
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            var read = 0L
            var last = 0L
            val src = object : FilterInputStream(BufferedInputStream(c.inputStream, 1 shl 16)) {
                private fun tick() {
                    if (cancelled()) throw IOException("Cancelled")
                    val now = System.currentTimeMillis()
                    if (now - last > 250) { last = now; onProgress(read, total) }
                }
                override fun read(): Int { val r = super.read(); if (r >= 0) { read++; tick() }; return r }
                override fun read(b: ByteArray, off: Int, len: Int): Int { val r = super.read(b, off, len); if (r > 0) { read += r; tick() }; return r }
            }
            val base = tmp.canonicalPath + File.separator
            TarArchiveInputStream(BZip2CompressorInputStream(src)).use { tar ->
                var e = tar.nextTarEntry
                while (e != null) {
                    val n = e.name.removePrefix("./")
                    val rel = if ('/' in n) n.substringAfter('/') else n   // drop the top folder
                    if (rel.isNotEmpty()) {
                        val out = File(tmp, rel)
                        if (out.canonicalPath.startsWith(base)) {
                            if (e.isDirectory) out.mkdirs()
                            else { out.parentFile?.mkdirs(); out.outputStream().use { o -> tar.copyTo(o) } }
                        }
                    }
                    e = tar.nextTarEntry
                }
            }
            val hasModel = tmp.listFiles { f -> f.name.endsWith(".onnx") }?.isNotEmpty() == true
            if (!hasModel || !File(tmp, "tokens.txt").exists())
                throw IOException("Not a supported voice package (needs a .onnx model and tokens.txt)")
            val dest = File(root, name)
            dest.deleteRecursively()
            if (!tmp.renameTo(dest)) throw IOException("Couldn't save the voice")
        } catch (e: Throwable) {
            tmp.deleteRecursively()
            throw e
        }
    }

    fun buildConfig(dir: File): OfflineTtsConfig {
        val onnx = dir.listFiles { f -> f.isFile && f.name.endsWith(".onnx") }?.maxByOrNull { it.length() }
            ?: throw IllegalStateException("No .onnx model found in ${dir.name}")
        val tokens = File(dir, "tokens.txt").path
        val espeak = File(dir, "espeak-ng-data").let { if (it.isDirectory) it.path else "" }
        val voices = File(dir, "voices.bin")
        val lex = dir.listFiles { f -> f.isFile && f.name.startsWith("lexicon") && f.name.endsWith(".txt") }
            ?.sortedBy { it.name }?.joinToString(",") { it.path } ?: ""
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val model = if (voices.exists())
            OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(model = onnx.path, voices = voices.path, tokens = tokens, dataDir = espeak, lexicon = lex),
                numThreads = threads
            )
        else
            OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(model = onnx.path, tokens = tokens, dataDir = espeak, lexicon = lex.substringBefore(",")),
                numThreads = threads
            )
        return OfflineTtsConfig(model = model)
    }
}

/* ---------------------------------------------------------------------------
   Speaker: Android system TTS  OR  a downloaded neural voice (sherpa-onnx)
--------------------------------------------------------------------------- */
class Speaker(private val ctx: Context, private val prefs: SharedPreferences, private val ui: Handler) {
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var gen = 0
    @Volatile private var track: AudioTrack? = null
    private var sys: TextToSpeech? = null
    private var sysReady = false
    private var sysEngine = ""
    private var pendingSys: ((TextToSpeech) -> Unit)? = null
    private var neural: OfflineTts? = null
    private var neuralDir: String? = null
    private var onEnd: (() -> Unit)? = null
    var onError: (String) -> Unit = {}
    /** Called (on the UI thread) when a queued piece of text starts being spoken, and when the queue runs dry. */
    var onSegment: ((Int) -> Unit)? = null
    var onDrained: (() -> Unit)? = null

    // loudness of what is being played, for the orb animation (downloaded voices only)
    private val env = java.util.Collections.synchronizedList(ArrayList<Float>())
    private var envAcc = 0.0
    private var envN = 0
    @Volatile private var envWin = 1

    fun outLevel(): Float {
        if (neuralMode == null) return 0f
        return try {
            val t = track ?: return 0f
            val v = env.getOrNull(t.playbackHeadPosition / envWin) ?: return 0f
            (v * 6f).coerceIn(0f, 1f)
        } catch (_: Exception) { 0f }
    }

    // speech session (main thread): begin() -> add()* -> close()
    private var neuralMode: String? = null
    private var sessionLang: Locale? = null
    private var sNext = 0
    private var sDone = 0
    private var sClosed = false
    private var sysUp = false
    private val backlog = mutableListOf<Pair<Int, String>>()

    // neural playback state (worker thread only)
    private var nTrack: AudioTrack? = null
    private var nGen = -1
    private var nFrames = 0L

    fun mode(): String = prefs.getString("tts_engine", "system") ?: "system"
    fun speed(): Float = prefs.getFloat("tts_speed", 1.0f)
    private fun sid(): Int = prefs.getInt("tts_sid", 0)

    /** Speaks a finished text. */
    fun speak(text: String, lang: Locale? = null, end: () -> Unit) { begin(lang, end); add(text); close() }

    /** Starts a session. Text can then be fed piece by piece with add() while it is still being written. */
    fun begin(lang: Locale? = null, end: () -> Unit) {
        stop()
        val my = gen
        sessionLang = lang
        onEnd = end
        sNext = 0; sDone = 0; sClosed = false; sysUp = false; backlog.clear()
        val m = if (lang != null) "system" else mode()
        var dirName: String? = null
        if (m.startsWith("model:")) {
            val d = m.removePrefix("model:")
            if (File(Voices.root(ctx), d).isDirectory) dirName = d
            else prefs.edit().putString("tts_engine", "system").apply()
        }
        neuralMode = dirName
        val dir = dirName
        if (dir != null) {
            // load the voice while the first sentences are still being written
            exec.execute {
                try { cleanupStale(my); if (my == gen) loadNeural(dir) }
                catch (e: Throwable) { fail(my, "Voice error: ${e.message}") }
            }
        } else {
            withSys(my) { t ->
                if (my != gen) return@withSys
                configureSys(t)
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {
                        val idx = id?.substringAfterLast('-')?.toIntOrNull() ?: return
                        ui.post { if (my == gen) onSegment?.invoke(idx) }
                    }
                    override fun onDone(id: String?) {
                        ui.post { if (my == gen) { sDone++; checkEnd(my); if (!sClosed && sDone >= sNext) onDrained?.invoke() } }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { fail(my, "Speech error") }
                    override fun onError(id: String?, code: Int) { fail(my, "Speech error ($code)") }
                })
                sysUp = true
                backlog.forEach { (i, p) -> t.speak(p, TextToSpeech.QUEUE_ADD, null, "pc-$my-$i") }
                backlog.clear()
            }
        }
    }

    fun add(text: String) {
        val my = gen
        for (p in chunk(text, 1500)) {
            val i = sNext++
            val d = neuralMode
            val t = sys
            if (d != null) neuralSegment(d, p, my, i)
            else if (sysUp && t != null) t.speak(p, TextToSpeech.QUEUE_ADD, null, "pc-$my-$i")
            else backlog.add(Pair(i, p))
        }
    }

    /** No more text will come; the session ends when everything has been spoken. */
    fun close() {
        sClosed = true
        val my = gen
        if (neuralMode != null) neuralFinish(my) else checkEnd(my)
    }

    private fun checkEnd(my: Int) { if (my == gen && sClosed && sDone >= sNext) finished(my) }

    fun stop() {
        gen++
        onEnd = null
        backlog.clear()
        try { sys?.stop() } catch (_: Exception) {}
        track?.let { try { it.pause(); it.flush() } catch (_: Exception) {} }
        val g = gen
        try { exec.execute { try { cleanupStale(g) } catch (_: Throwable) {} } } catch (_: Exception) {}
    }

    fun release() {
        stop()
        try { sys?.shutdown() } catch (_: Exception) {}
        sys = null
        try {
            exec.execute {
                try { nTrack?.release() } catch (_: Throwable) {}
                nTrack = null
                try { neural?.release() } catch (_: Throwable) {}
                neural = null
            }
            exec.shutdown()
        } catch (_: Exception) {}
    }

    private fun finished(my: Int) {
        ui.post { if (my == gen) { val e = onEnd; onEnd = null; e?.invoke() } }
    }

    private fun fail(my: Int, msg: String) {
        ui.post { if (my == gen) { val e = onEnd; stop(); onError(msg); e?.invoke() } }
    }

    /* ---------- Android system TTS ---------- */
    private fun withSys(my: Int, then: (TextToSpeech) -> Unit) {
        val want = prefs.getString("sys_engine", "") ?: ""
        if (sys != null && sysEngine == want) {
            if (sysReady) then(sys!!) else pendingSys = then
            return
        }
        try { sys?.shutdown() } catch (_: Exception) {}
        sysReady = false; sysEngine = want; pendingSys = then
        val listener = TextToSpeech.OnInitListener { st ->
            ui.post {
                val t = sys
                if (st == TextToSpeech.SUCCESS && t != null) {
                    sysReady = true
                    val p = pendingSys; pendingSys = null
                    p?.invoke(t)
                } else {
                    sys = null; sysReady = false; pendingSys = null
                    fail(my, "Couldn't start the Android voice engine")
                }
            }
        }
        sys = if (want.isEmpty()) TextToSpeech(ctx, listener) else TextToSpeech(ctx, listener, want)
    }

    /** For the settings screens (engine / voice lists). */
    fun useSystem(then: (TextToSpeech) -> Unit) = withSys(gen, then)

    private fun configureSys(t: TextToSpeech) {
        t.setSpeechRate(speed())
        t.setPitch(1f)
        val sl = sessionLang
        if (sl != null) { try { t.setLanguage(sl) } catch (_: Exception) {}; return }
        val vn = prefs.getString("sys_voice", "") ?: ""
        val v = if (vn.isNotEmpty()) t.voices?.firstOrNull { it.name == vn } else null
        try {
            if (v != null) t.setVoice(v) else t.setLanguage(Locale.getDefault())
        } catch (_: Exception) {}
    }

    private fun chunk(s: String, max: Int): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        for (piece in s.split(Regex("""(?<=[.!?])\s+|\n+"""))) {
            if (piece.isBlank()) continue
            if (sb.isNotEmpty() && sb.length + piece.length + 1 > max) { out.add(sb.toString()); sb.setLength(0) }
            if (piece.length > max) piece.chunked(max).forEach { out.add(it) }
            else { if (sb.isNotEmpty()) sb.append(' '); sb.append(piece) }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    /* ---------- downloaded neural voices ---------- */
    private fun loadNeural(dirName: String): OfflineTts {
        val cur = neural
        if (cur != null && neuralDir == dirName) return cur
        try { neural?.release() } catch (_: Throwable) {}
        neural = null; neuralDir = null
        val t = OfflineTts(config = Voices.buildConfig(File(Voices.root(ctx), dirName)))
        neural = t; neuralDir = dirName
        return t
    }

    /** Loads a model off the UI thread, then calls [then] on the UI thread. */
    fun withNeural(dirName: String, then: (OfflineTts) -> Unit) {
        exec.execute {
            try {
                val t = loadNeural(dirName)
                ui.post { then(t) }
            } catch (e: Throwable) {
                ui.post { onError("Couldn't load voice: ${e.message}") }
            }
        }
    }

    fun deleteModel(dirName: String, done: () -> Unit) {
        exec.execute {
            if (neuralDir == dirName) { try { neural?.release() } catch (_: Throwable) {}; neural = null; neuralDir = null }
            File(Voices.root(ctx), dirName).deleteRecursively()
            ui.post {
                if (mode() == "model:$dirName") prefs.edit().putString("tts_engine", "system").putInt("tts_sid", 0).apply()
                done()
            }
        }
    }

    private fun cleanupStale(my: Int) {
        val t = nTrack
        if (t != null && nGen != my) {
            try { t.release() } catch (_: Throwable) {}
            nTrack = null
            if (track === t) track = null
        }
    }

    private fun newTrack(rate: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val buf = maxOf(minBuf, rate * 4 * 4) // about 4 seconds of buffer so generation stays ahead of playback
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setBufferSizeInBytes(buf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    // generates one piece of text and streams it into the session's shared AudioTrack
    private fun neuralSegment(dirName: String, text: String, my: Int, idx: Int) {
        exec.execute {
            try {
                cleanupStale(my)
                if (my != gen) return@execute
                val tts = loadNeural(dirName)
                if (my != gen) return@execute
                var at = nTrack
                if (at == null) {
                    at = newTrack(tts.sampleRate())
                    nTrack = at; nGen = my; nFrames = 0L; track = at
                    env.clear(); envAcc = 0.0; envN = 0; envWin = maxOf(1, tts.sampleRate() / 20)
                    at.play()
                }
                val player = at
                val rate = tts.sampleRate()
                // this piece starts after whatever audio is still buffered
                val buffered = (nFrames - player.playbackHeadPosition.toLong()).coerceAtLeast(0L) * 1000L / rate
                ui.postDelayed({ if (my == gen) onSegment?.invoke(idx) }, buffered)
                tts.generateWithCallback(text = text, sid = sid(), speed = speed()) { samples ->
                    if (my != gen) 0
                    else {
                        player.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING); nFrames += samples.size
                        for (x in samples) {
                            envAcc += (x * x).toDouble(); envN++
                            if (envN >= envWin) { env.add(Math.sqrt(envAcc / envN).toFloat()); envAcc = 0.0; envN = 0 }
                        }
                        1
                    }
                }
                val remaining = (nFrames - player.playbackHeadPosition.toLong()).coerceAtLeast(0L) * 1000L / rate + 200
                ui.postDelayed({ if (my == gen && !sClosed && sNext - 1 == idx) onDrained?.invoke() }, remaining)
            } catch (e: Throwable) {
                fail(my, "Voice error: ${e.message}")
            }
        }
    }

    // runs after the last piece: waits until the audio has really been played, then ends the session
    private fun neuralFinish(my: Int) {
        exec.execute {
            try {
                cleanupStale(my)
                val at = nTrack
                if (at != null && nGen == my) {
                    if (my == gen) {
                        at.stop()
                        val deadline = System.currentTimeMillis() + (nFrames * 1000L / at.sampleRate) + 3000
                        while (my == gen && at.playbackHeadPosition < nFrames && System.currentTimeMillis() < deadline) Thread.sleep(40)
                    }
                    try { at.release() } catch (_: Throwable) {}
                    nTrack = null
                    if (track === at) track = null
                }
                finished(my)
            } catch (e: Throwable) {
                fail(my, "Voice error: ${e.message}")
            }
        }
    }
}

/* ---------------------------------------------------------------------------
   Voice settings screens (plain dialogs, phone friendly)
--------------------------------------------------------------------------- */
class VoiceUi(private val a: AppCompatActivity, private val sp: Speaker, private val prefs: SharedPreferences) {

    private fun rowsDialog(title: String, rows: List<MenuRow>, negative: String, onNeg: () -> Unit) = showRows(a, title, rows, negative, onNeg = onNeg)

    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(a, m, Toast.LENGTH_LONG).show()
    private fun isModel() = sp.mode().startsWith("model:")
    private fun modelDir() = sp.mode().removePrefix("model:")
    private fun test() = sp.speak("Hi! This is how I sound.") {}

    fun show() {
        val rows = mutableListOf<MenuRow>()
        val cur = if (isModel()) Voices.label(File(Voices.root(a), modelDir())) else "Android system voice"
        rows.add(MenuRow("Voice engine:  $cur", R.drawable.ic_voice) { pickEngine() })
        if (isModel()) rows.add(MenuRow("Speaker / voice…", R.drawable.ic_person) { pickSpeaker() })
        else {
            rows.add(MenuRow("System voice…", R.drawable.ic_person) { pickSystemVoice() })
            rows.add(MenuRow("System speech engine…", R.drawable.ic_tune) { pickSystemEngine() })
        }
        rows.add(MenuRow("Speed:  ${"%.2f".format(sp.speed())}×", R.drawable.ic_speed) { pickSpeed() })
        rows.add(MenuRow("Read replies aloud automatically:  " + (if (prefs.getBoolean("tts_auto", false)) "ON" else "OFF"), R.drawable.ic_volume) {
            prefs.edit().putBoolean("tts_auto", !prefs.getBoolean("tts_auto", false)).apply(); show()
        })
        rows.add(MenuRow("Download natural voices…", R.drawable.ic_download) { showCatalog() })
        rows.add(MenuRow("Android text-to-speech settings", R.drawable.ic_tune) { openAndroidSettings() })
        rows.add(MenuRow("Test voice", R.drawable.ic_play) { test() })
        rowsDialog("Voice", rows, "Close") {}
    }

    private fun openAndroidSettings() {
        try { a.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
        catch (_: Exception) { try { a.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_: Exception) { toast("Can't open settings") } }
    }

    private fun pickEngine() {
        val dirs = Voices.installed(a)
        val labels = mutableListOf("Android system voice")
        dirs.forEach { labels.add(Voices.label(it)) }
        labels.add("Download more voices…")
        val curIdx = if (!isModel()) 0 else (dirs.indexOfFirst { it.name == modelDir() } + 1).coerceAtLeast(0)
        Pal.dialog(a).setTitle("Voice engine")
            .setSingleChoiceItems(labels.toTypedArray(), curIdx) { d, i ->
                d.dismiss()
                when {
                    i == 0 -> prefs.edit().putString("tts_engine", "system").apply()
                    i <= dirs.size -> prefs.edit().putString("tts_engine", "model:" + dirs[i - 1].name).putInt("tts_sid", 0).apply()
                    else -> { showCatalog(); return@setSingleChoiceItems }
                }
                show()
            }.setNegativeButton("Back") { _, _ -> show() }.show()
    }

    private fun pickSystemEngine() {
        sp.useSystem { t ->
            val engines = t.engines ?: emptyList()
            val labels = mutableListOf("Phone default")
            engines.forEach { labels.add(it.label) }
            val cur = prefs.getString("sys_engine", "") ?: ""
            val curIdx = if (cur.isEmpty()) 0 else (engines.indexOfFirst { it.name == cur } + 1).coerceAtLeast(0)
            Pal.dialog(a).setTitle("System speech engine")
                .setSingleChoiceItems(labels.toTypedArray(), curIdx) { d, i ->
                    prefs.edit().putString("sys_engine", if (i == 0) "" else engines[i - 1].name).putString("sys_voice", "").apply()
                    d.dismiss(); show()
                }.setNegativeButton("Back") { _, _ -> show() }.show()
        }
    }

    private fun pickSystemVoice() {
        sp.useSystem { t ->
            val lang = Locale.getDefault().language
            val all = t.voices?.toList() ?: emptyList()
            var vs: List<Voice> = all.filter { it.locale.language == lang }
            if (vs.isEmpty()) vs = all
            vs = vs.sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.name }).take(120)
            if (vs.isEmpty()) { toast("This engine doesn't list voices. Try another engine."); show(); return@useSystem }
            val labels = mutableListOf("Automatic")
            vs.forEach { labels.add(it.locale.displayName + " · " + it.name + if (it.isNetworkConnectionRequired) "  (online)" else "") }
            val cur = prefs.getString("sys_voice", "") ?: ""
            val curIdx = if (cur.isEmpty()) 0 else (vs.indexOfFirst { it.name == cur } + 1).coerceAtLeast(0)
            Pal.dialog(a).setTitle("System voice")
                .setSingleChoiceItems(labels.toTypedArray(), curIdx) { d, i ->
                    prefs.edit().putString("sys_voice", if (i == 0) "" else vs[i - 1].name).apply()
                    d.dismiss(); test()
                    show()
                }.setNegativeButton("Back") { _, _ -> show() }.show()
        }
    }

    private fun pickSpeaker() {
        toast("Loading voice…")
        sp.withNeural(modelDir()) { tts ->
            val n = tts.numSpeakers()
            val cur = prefs.getInt("tts_sid", 0)
            if (n <= 1) { toast("This voice has a single speaker."); show(); return@withNeural }
            if (n == Voices.kokoroNames.size) {
                Pal.dialog(a).setTitle("Speaker")
                    .setSingleChoiceItems(Voices.kokoroNames.toTypedArray(), cur.coerceIn(0, n - 1)) { d, i ->
                        prefs.edit().putInt("tts_sid", i).apply(); d.dismiss(); test(); show()
                    }.setNegativeButton("Back") { _, _ -> show() }.show()
            } else {
                val e = EditText(a).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(cur.toString()); setTextColor(Pal.text); setPadding(dp(24), dp(16), dp(24), dp(16)) }
                Pal.dialog(a).setTitle("Speaker number (0–${n - 1})").setView(e)
                    .setPositiveButton("Save") { _, _ ->
                        prefs.edit().putInt("tts_sid", (e.text.toString().toIntOrNull() ?: 0).coerceIn(0, n - 1)).apply(); test(); show()
                    }.setNegativeButton("Back") { _, _ -> show() }.show()
            }
        }
    }

    private fun pickSpeed() {
        val tv = TextView(a).apply { textSize = 16f; setTextColor(Pal.text); setPadding(dp(24), dp(16), dp(24), 0) }
        val sb = SeekBar(a).apply {
            max = 150
            progress = ((sp.speed() * 100).toInt() - 50).coerceIn(0, 150)
            setPadding(dp(24), dp(16), dp(24), dp(8))
        }
        fun upd() { tv.text = "Speed: " + "%.2f".format((sb.progress + 50) / 100f) + "×" }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) = upd()
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        upd()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(tv); addView(sb) }
        Pal.dialog(a).setTitle("Speech speed").setView(box)
            .setPositiveButton("Save") { _, _ -> prefs.edit().putFloat("tts_speed", (sb.progress + 50) / 100f).apply(); test(); show() }
            .setNegativeButton("Cancel") { _, _ -> show() }.show()
    }

    /* ---------- downloads ---------- */
    private fun showCatalog() {
        val installed = Voices.installed(a)
        val rows = mutableListOf<MenuRow>()
        Voices.catalog.forEach { m ->
            val have = installed.any { it.name == m.id }
            rows.add(MenuRow(m.name + "\n" + m.desc + " · " + m.mb + " MB" + (if (have) "  ·  installed (tap to delete)" else ""), if (have) R.drawable.ic_check else R.drawable.ic_download) {
                if (have) confirmDelete(m.id, m.name) else startDownload(m.url, m.id, m.name)
            })
        }
        installed.filter { d -> Voices.catalog.none { it.id == d.name } }.forEach { d ->
            rows.add(MenuRow("${d.name}\ncustom  ·  installed (tap to delete)", R.drawable.ic_check) { confirmDelete(d.name, d.name) })
        }
        rows.add(MenuRow("Add from link (.tar.bz2)…", R.drawable.ic_add) { askLink() })
        rowsDialog("Natural offline voices", rows, "Back") { show() }
    }

    private fun confirmDelete(id: String, label: String) {
        Pal.dialog(a).setTitle("Delete voice?").setMessage(label)
            .setPositiveButton("Delete") { _, _ -> sp.deleteModel(id) { showCatalog() } }
            .setNegativeButton("Cancel") { _, _ -> showCatalog() }.show()
    }

    private fun askLink() {
        val e = EditText(a).apply {
            hint = "https://…/vits-piper-….tar.bz2"
            setTextColor(Pal.text); setHintTextColor(Pal.dim)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        Pal.dialog(a).setTitle("Voice package link")
            .setMessage("A sherpa-onnx Piper (vits-piper-…) or Kokoro package in .tar.bz2 format.")
            .setView(e)
            .setPositiveButton("Download") { _, _ ->
                val u = e.text.toString().trim()
                if (!u.startsWith("http") || !u.endsWith(".tar.bz2")) { toast("Link must be an http(s) .tar.bz2 file"); showCatalog() }
                else {
                    val name = URL(u).path.substringAfterLast('/').removeSuffix(".tar.bz2").replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "custom-voice" }
                    startDownload(u, name, name)
                }
            }.setNegativeButton("Cancel") { _, _ -> showCatalog() }.show()
    }

    private fun startDownload(url: String, id: String, label: String) {
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
        val tv = TextView(a).apply { text = "Connecting…"; textSize = 14f; setTextColor(Pal.text) }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(20), dp(24), dp(8))
            addView(tv); addView(bar)
        }
        var cancelled = false
        val dlg = Pal.dialog(a).setTitle("Downloading $label").setView(box).setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> cancelled = true }.show()
        thread {
            try {
                Voices.download(a, url, id, { read, total ->
                    a.runOnUiThread {
                        val mb = read / 1048576
                        if (total > 0) {
                            bar.isIndeterminate = false
                            bar.progress = (read * 100 / total).toInt()
                            tv.text = "$mb / ${total / 1048576} MB"
                        } else tv.text = "$mb MB"
                    }
                }, { cancelled })
                a.runOnUiThread {
                    dlg.dismiss()
                    prefs.edit().putString("tts_engine", "model:$id").putInt("tts_sid", 0).apply()
                    toast("Installed. Now using $label")
                    show()
                }
            } catch (e: Throwable) {
                a.runOnUiThread {
                    dlg.dismiss()
                    if (!cancelled) toast("Download failed: ${e.message}")
                    showCatalog()
                }
            }
        }
    }
}
