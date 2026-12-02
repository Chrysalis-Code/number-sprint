package world.chrysalis.tamilvoice

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Tamil speak and listen.
 *  - Speak:  the phone's Google Tamil voice (Android TextToSpeech, works offline once installed)
 *  - Listen: sherpa-onnx with AI4Bharat IndicConformer Tamil (NeMo CTC), fully offline
 */
class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private val tamil = Locale("ta", "IN")
    private val googleTts = "com.google.android.tts"

    private var asr: OfflineRecognizer? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private var voiceMissing = false
    private var voices: List<Voice> = emptyList()
    private var voiceIndex = 0

    private lateinit var status: TextView
    private lateinit var input: EditText
    private lateinit var heard: TextView
    private lateinit var speakBtn: Button
    private lateinit var listenBtn: Button
    private lateinit var retryBtn: Button
    private lateinit var voiceBtn: Button
    private lateinit var installVoiceBtn: Button

    @Volatile private var recording = false
    @Volatile private var asrReady = false

    private val models by lazy { ModelDownloader(File(filesDir, "models")) }
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        startTts()
        prepareAsr()
    }

    override fun onResume() {
        super.onResume()
        // Coming back from installing the Tamil voice: check again.
        if (voiceMissing) { voiceMissing = false; tts?.shutdown(); tts = null; startTts() }
    }

    // ---------- Speak: Google Tamil voice ----------

    private fun startTts() {
        // Prefer Google's engine (it has the natural Tamil voices); fall back to the phone's default.
        val engine = if (isInstalled(googleTts)) googleTts else null
        var created: TextToSpeech? = null
        created = TextToSpeech(this, { st -> ui.post { if (tts === created) onTtsInit(st) } }, engine)
        tts = created
    }

    private fun isInstalled(pkg: String) =
        try { packageManager.getPackageInfo(pkg, 0); true } catch (e: PackageManager.NameNotFoundException) { false }

    private fun onTtsInit(st: Int) {
        val t = tts ?: return
        if (st != TextToSpeech.SUCCESS) { showVoiceMissing(); return }
        val r = t.setLanguage(tamil)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) { showVoiceMissing(); return }

        // All Tamil voices, best quality first; offline voices first when quality is equal.
        voices = (t.voices ?: emptySet())
            .filter { it.locale.language == "ta" && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.isNetworkConnectionRequired }.thenBy { it.name })
        val saved = prefs.getString("voice", null)
        voiceIndex = voices.indexOfFirst { it.name == saved }.takeIf { it >= 0 } ?: 0
        applyVoice()
        t.setSpeechRate(0.9f)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { ui.post { if (!recording && asrReady) status.text = "தயார்! (Ready)" } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { ui.post { status.text = "குரல் பிழை (Voice error)" } }
            override fun onError(id: String?, code: Int) {
                ui.post {
                    status.text = if (code == TextToSpeech.ERROR_NETWORK || code == TextToSpeech.ERROR_NETWORK_TIMEOUT)
                        "இந்தக் குரலுக்கு இணையம் தேவை. வேறு குரலைத் தேர்ந்தெடுங்கள். (This voice needs internet; tap Voice to pick another.)"
                    else "குரல் பிழை $code (Voice error)"
                }
            }
        })
        ttsReady = true
        installVoiceBtn.visibility = View.GONE
        voiceBtn.visibility = if (voices.size > 1) View.VISIBLE else View.GONE
        updateButtons()
    }

    private fun applyVoice() {
        val v = voices.getOrNull(voiceIndex) ?: return
        tts?.voice = v
        prefs.edit().putString("voice", v.name).apply()
        val kind = if (v.isNetworkConnectionRequired) "online" else "offline"
        voiceBtn.text = "🗣  குரல் ${voiceIndex + 1} / ${voices.size}  (Voice, $kind)"
    }

    private fun showVoiceMissing() {
        ttsReady = false
        voiceMissing = true
        installVoiceBtn.visibility = View.VISIBLE
        voiceBtn.visibility = View.GONE
        status.text = "தமிழ் குரல் நிறுவப்படவில்லை. கீழே உள்ள பொத்தானை அழுத்துங்கள்.\n" +
            "(The Google Tamil voice is not installed. Tap the orange button, choose Tamil and download it.)"
        updateButtons()
    }

    private fun openVoiceInstall() {
        val tries = listOf(
            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).setPackage(googleTts),
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(android.provider.Settings.ACTION_SETTINGS),
        )
        for (i in tries) {
            try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: ActivityNotFoundException) {}
        }
    }

    private fun speak(text: String) {
        val t = tts ?: return
        if (!ttsReady || text.isBlank()) return
        status.text = "பேசுகிறேன்… (Speaking…)"
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "say")
    }

    // ---------- Listen: sherpa-onnx ----------

    /** Downloads the speech model the first time (137 MB), then loads it. */
    private fun prepareAsr() {
        retryBtn.visibility = View.GONE
        asrReady = false
        updateButtons()
        status.text = "ஏற்றப்படுகிறது… (Loading…)"
        thread(name = "load-asr") {
            try {
                runCatching { models.removeOldVoice() }
                if (!models.isReady()) {
                    models.download { pct ->
                        ui.post {
                            status.text = "முதல் முறை மட்டும்: கேட்கும் மாதிரி பதிவிறக்கம் $pct%\n" +
                                "(First time only: downloading the listening model, 137 MB. Wi-Fi is best.)"
                        }
                    }
                }
                asr = OfflineRecognizer(
                    config = OfflineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                        modelConfig = OfflineModelConfig(
                            nemo = OfflineNemoEncDecCtcModelConfig(model = models.asrModel.absolutePath),
                            tokens = models.asrTokens.absolutePath,
                            numThreads = 2,
                            provider = "cpu",
                        ),
                    ),
                )
                asrReady = true
                ui.post { updateButtons(); if (ttsReady) status.text = "தயார்! (Ready)" }
            } catch (t: Throwable) {
                ui.post {
                    status.text = "பதிவிறக்கம் நின்றது. இணையத்தைச் சரிபார்த்து மீண்டும் முயலுங்கள்.\n" +
                        "(Download stopped: ${t.message}. Check the internet and tap Try again; it continues where it stopped.)"
                    retryBtn.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        val recognizer = asr ?: return
        tts?.stop()
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, sampleRate))
        } catch (e: SecurityException) {
            status.text = "Microphone permission needed"; return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            status.text = "Could not open the microphone"; rec.release(); return
        }

        recording = true
        listenBtn.text = "⏹  நிறுத்து  (Stop)"
        listenBtn.background = rounded(Color.parseColor("#C62828"))
        speakBtn.isEnabled = false
        status.text = "கேட்கிறேன்… பேசுங்கள், முடிந்ததும் நிறுத்து அழுத்துங்கள் (Listening… tap Stop when done)"
        heard.text = ""

        thread(name = "asr") {
            val maxSamples = sampleRate * 30 // at most 30 seconds
            val all = FloatArray(maxSamples)
            var n = 0
            val buf = ShortArray(sampleRate / 10)
            rec.startRecording()
            while (recording && n < maxSamples) {
                val r = rec.read(buf, 0, buf.size)
                for (i in 0 until r) { if (n < maxSamples) all[n++] = buf[i] / 32768f }
            }
            rec.stop(); rec.release()
            recording = false
            ui.post {
                listenBtn.text = "🎤  கேள்  (Listen)"
                listenBtn.background = rounded(Color.parseColor("#1565C0"))
                status.text = "புரிந்துகொள்கிறேன்… (Recognising…)"
                listenBtn.isEnabled = false
            }
            val text = try {
                if (n < sampleRate / 4) "" else {
                    val stream = recognizer.createStream()
                    // a little silence at the end helps the last word
                    stream.acceptWaveform(all.copyOf(n) + FloatArray(sampleRate / 2), sampleRate)
                    recognizer.decode(stream)
                    val res = recognizer.getResult(stream).text.trim()
                    stream.release()
                    res
                }
            } catch (t: Throwable) {
                "Error: ${t.message}"
            }
            ui.post {
                heard.text = text
                updateButtons()
                status.text = if (text.isEmpty()) "எதுவும் கேட்கவில்லை. மீண்டும் முயலுங்கள். (Didn't hear anything)" else "தயார்! (Ready)"
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startListening()
        else status.text = "மைக் அனுமதி தேவை (Microphone permission is needed to listen)"
    }

    // ---------- UI ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int) = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(color) }

    private fun roundButton(text: String, color: Int) = Button(this).apply {
        this.text = text
        textSize = 22f
        setTextColor(Color.WHITE)
        isAllCaps = false
        background = rounded(color)
        setPadding(dp(16), dp(18), dp(16), dp(18))
    }

    private fun updateButtons() {
        speakBtn.isEnabled = ttsReady && !recording
        listenBtn.isEnabled = asrReady
        speakBtn.alpha = if (speakBtn.isEnabled) 1f else 0.5f
        listenBtn.alpha = if (listenBtn.isEnabled) 1f else 0.5f
    }

    private fun buildUi() {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(20))
            setBackgroundColor(Color.parseColor("#FFF8EC"))
        }
        fun gap(h: Int) = View(this).also { col.addView(it, LinearLayout.LayoutParams(1, dp(h))) }

        col.addView(TextView(this).apply {
            text = "தமிழ் குரல்"
            textSize = 32f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#3B2A14"))
            gravity = Gravity.CENTER
        })
        status = TextView(this).apply {
            textSize = 16f; gravity = Gravity.CENTER; setTextColor(Color.parseColor("#6B5B45"))
        }
        col.addView(status)
        retryBtn = roundButton("↻  மீண்டும் முயல்  (Try again)", Color.parseColor("#EF6C00"))
        retryBtn.visibility = View.GONE
        retryBtn.setOnClickListener { prepareAsr() }
        col.addView(retryBtn)
        installVoiceBtn = roundButton("⬇  தமிழ் குரலை நிறுவு  (Install Tamil voice)", Color.parseColor("#EF6C00"))
        installVoiceBtn.textSize = 18f
        installVoiceBtn.visibility = View.GONE
        installVoiceBtn.setOnClickListener { openVoiceInstall() }
        col.addView(installVoiceBtn)
        gap(20)

        // Speak
        input = EditText(this).apply {
            setText("வணக்கம்! நான் தமிழ் பேசுகிறேன்.")
            textSize = 22f
            minLines = 3
            gravity = Gravity.TOP
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat(); setColor(Color.WHITE)
                setStroke(dp(2), Color.parseColor("#E0C9A6"))
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        col.addView(input)
        gap(12)
        speakBtn = roundButton("🔊  பேசு  (Speak)", Color.parseColor("#2E7D32"))
        speakBtn.setOnClickListener { speak(input.text.toString()) }
        col.addView(speakBtn)
        gap(8)
        voiceBtn = roundButton("🗣  குரல்  (Voice)", Color.parseColor("#5D4037"))
        voiceBtn.textSize = 16f
        voiceBtn.visibility = View.GONE
        voiceBtn.setOnClickListener {
            if (voices.isNotEmpty()) {
                voiceIndex = (voiceIndex + 1) % voices.size
                applyVoice()
                speak("வணக்கம்! இது என் குரல்.")
            }
        }
        col.addView(voiceBtn)
        gap(28)

        // Listen
        listenBtn = roundButton("🎤  கேள்  (Listen)", Color.parseColor("#1565C0"))
        listenBtn.setOnClickListener { if (recording) recording = false else startListening() }
        col.addView(listenBtn)
        gap(12)
        heard = TextView(this).apply {
            textSize = 24f
            setTextColor(Color.parseColor("#1A1A1A"))
            minLines = 2
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.parseColor("#E3F2FD")) }
            setPadding(dp(14), dp(12), dp(14), dp(12))
            hint = "நீங்கள் சொன்னது இங்கே வரும் (What you say appears here)"
        }
        col.addView(heard)
        gap(12)
        val repeatBtn = roundButton("🔁  திரும்பச் சொல்  (Say it back)", Color.parseColor("#6A1B9A"))
        repeatBtn.textSize = 18f
        repeatBtn.setOnClickListener {
            val t = heard.text.toString()
            if (t.isNotBlank()) { input.setText(t); speak(t) }
        }
        col.addView(repeatBtn)

        setContentView(ScrollView(this).apply { addView(col); isFillViewport = true })
        updateButtons()
    }

    override fun onDestroy() {
        recording = false
        tts?.shutdown()
        asr?.release()
        super.onDestroy()
    }
}
