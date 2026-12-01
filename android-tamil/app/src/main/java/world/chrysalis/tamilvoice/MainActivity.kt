package world.chrysalis.tamilvoice

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * Offline Tamil speech with sherpa-onnx.
 *  - Speak:  Tamil text -> voice (Piper ta_IN HemaLatha, VITS)
 *  - Listen: microphone -> Tamil text (AI4Bharat IndicConformer, NeMo CTC)
 * Everything runs on the device; no internet is needed.
 */
class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())

    private var tts: OfflineTts? = null
    private var asr: OfflineRecognizer? = null

    private lateinit var status: TextView
    private lateinit var input: EditText
    private lateinit var heard: TextView
    private lateinit var speakBtn: Button
    private lateinit var listenBtn: Button
    private lateinit var retryBtn: Button

    @Volatile private var recording = false
    @Volatile private var track: AudioTrack? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        prepare()
    }

    private val models by lazy { ModelDownloader(File(filesDir, "models")) }

    /** Downloads the models the first time (about 200 MB), then loads them. */
    private fun prepare() {
        retryBtn.visibility = View.GONE
        setBusy(true, "மாதிரிகள் ஏற்றப்படுகின்றன… (Loading models…)")
        thread(name = "load-models") {
            try {
                if (!models.isReady()) {
                    models.download { pct ->
                        ui.post {
                            status.text = "முதல் முறை மட்டும்: தமிழ் குரல் பதிவிறக்கம் $pct% " +
                                "(First time only: downloading the Tamil voice, about 200 MB. Wi-Fi is best.)"
                        }
                    }
                    ui.post { status.text = "மாதிரிகள் ஏற்றப்படுகின்றன… (Loading models…)" }
                }
                loadModels()
                ui.post { setBusy(false, "தயார்! (Ready)") }
            } catch (t: Throwable) {
                ui.post {
                    status.text = "பதிவிறக்கம் நின்றது. இணையத்தைச் சரிபார்த்து மீண்டும் முயலுங்கள்.\n" +
                        "(Download stopped: ${t.message}. Check the internet and tap Try again; it continues where it stopped.)"
                    retryBtn.visibility = View.VISIBLE
                }
            }
        }
    }

    // ---------- UI ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun roundButton(text: String, color: Int) = Button(this).apply {
        this.text = text
        textSize = 22f
        setTextColor(Color.WHITE)
        isAllCaps = false
        background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(color) }
        setPadding(dp(16), dp(18), dp(16), dp(18))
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
        retryBtn.setOnClickListener { prepare() }
        col.addView(retryBtn)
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
    }

    private fun setBusy(busy: Boolean, msg: String) {
        status.text = msg
        speakBtn.isEnabled = !busy
        listenBtn.isEnabled = !busy
        speakBtn.alpha = if (busy) 0.5f else 1f
        listenBtn.alpha = if (busy) 0.5f else 1f
    }

    // ---------- Models ----------

    private fun loadModels() {
        // espeak-ng (used by the Piper voice to turn Tamil letters into sounds)
        // must be a real folder, so copy it out of the APK once.
        val espeakDir = copyAssetDir("tts/espeak-ng-data")

        tts = OfflineTts(
            config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = models.ttsModel.absolutePath,
                        tokens = models.ttsTokens.absolutePath,
                        dataDir = espeakDir.absolutePath,
                    ),
                    numThreads = 2,
                    provider = "cpu",
                ),
            ),
        )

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
    }

    /** Copies assets/<path> to filesDir/<path> (once per app version) and returns that folder. */
    private fun copyAssetDir(path: String): File {
        val dest = File(filesDir, path)
        val marker = File(dest, ".copied-v1")
        if (marker.exists()) return dest
        fun copy(p: String) {
            val children = assets.list(p) ?: emptyArray()
            if (children.isEmpty()) {
                val out = File(filesDir, p)
                out.parentFile?.mkdirs()
                assets.open(p).use { i -> FileOutputStream(out).use { o -> i.copyTo(o) } }
            } else {
                File(filesDir, p).mkdirs()
                children.forEach { copy("$p/$it") }
            }
        }
        copy(path)
        marker.writeText("ok")
        return dest
    }

    // ---------- Speak (TTS) ----------

    private fun speak(text: String) {
        val engine = tts ?: return
        if (text.isBlank()) return
        stopPlayback()
        speakBtn.isEnabled = false
        status.text = "பேசுகிறேன்… (Speaking…)"
        thread(name = "tts") {
            try {
                // speed < 1 = a little slower and clearer
                val audio = engine.generate(text = text, sid = 0, speed = 0.9f)
                play(audio.samples, audio.sampleRate)
            } catch (t: Throwable) {
                ui.post { status.text = "Speak error: ${t.message}" }
            } finally {
                ui.post { speakBtn.isEnabled = true; if (!recording) status.text = "தயார்! (Ready)" }
            }
        }
    }

    private fun play(samples: FloatArray, sampleRate: Int) {
        if (samples.isEmpty()) return
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setBufferSizeInBytes(samples.size * 4)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track = t
        t.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
        t.play()
        val ms = samples.size * 1000L / sampleRate
        Thread.sleep(ms + 150)
        if (track === t) stopPlayback()
    }

    private fun stopPlayback() {
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }

    // ---------- Listen (ASR) ----------

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        val recognizer = asr ?: return
        stopPlayback()
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, sampleRate)
            )
        } catch (e: SecurityException) {
            status.text = "Microphone permission needed"; return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            status.text = "Could not open the microphone"; rec.release(); return
        }

        recording = true
        listenBtn.text = "⏹  நிறுத்து  (Stop)"
        listenBtn.background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(Color.parseColor("#C62828")) }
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
                listenBtn.background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(Color.parseColor("#1565C0")) }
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
                listenBtn.isEnabled = true
                speakBtn.isEnabled = true
                status.text = if (text.isEmpty()) "எதுவும் கேட்கவில்லை. மீண்டும் முயலுங்கள். (Didn't hear anything)" else "தயார்! (Ready)"
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startListening()
        else status.text = "மைக் அனுமதி தேவை (Microphone permission is needed to listen)"
    }

    override fun onDestroy() {
        recording = false
        stopPlayback()
        tts?.release()
        asr?.release()
        super.onDestroy()
    }
}
