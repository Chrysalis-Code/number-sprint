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
import android.os.Build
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
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Tamil speak and listen, fully on the phone with sherpa-onnx.
 *  - Speak:  Pocket TTS Tamil, in the "Geetha" voice (cloned from a 6-second reference clip)
 *  - Listen: AI4Bharat IndicConformer Tamil (NeMo CTC)
 */
class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())

    private var asr: OfflineRecognizer? = null
    private var tts: OfflineTts? = null
    private var voice: FloatArray = FloatArray(0)
    private var voiceRate = 24000
    private var vocabChars: Set<Char> = emptySet()

    private lateinit var status: TextView
    private lateinit var input: EditText
    private lateinit var heard: TextView
    private lateinit var speakBtn: Button
    private lateinit var listenBtn: Button
    private lateinit var retryBtn: Button

    @Volatile private var ready = false
    @Volatile private var recording = false
    @Volatile private var speaking = false
    @Volatile private var stopSpeaking = false
    @Volatile private var session = 0
    @Volatile private var track: AudioTrack? = null

    private val models by lazy { ModelDownloader(File(filesDir, "models"), assets) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        prepare()
    }

    // ---------- Models ----------

    /** Downloads the models the first time (about 230 MB), then loads them. */
    private fun prepare() {
        retryBtn.visibility = View.GONE
        ready = false
        updateButtons()
        status.text = "ஏற்றப்படுகிறது… (Loading…)"
        thread(name = "load-models") {
            try {
                runCatching { models.removeOldFiles() }
                if (!models.isReady()) {
                    models.download { pct ->
                        ui.post {
                            status.text = "முதல் முறை மட்டும்: தமிழ் குரல் பதிவிறக்கம் $pct%\n" +
                                "(First time only: downloading the Tamil voice and listening model, about 230 MB. Wi-Fi is best.)"
                        }
                    }
                    ui.post { status.text = "ஏற்றப்படுகிறது… (Loading…)" }
                }
                loadModels()
                ready = true
                ui.post { updateButtons(); status.text = "தயார்! (Ready)" }
            } catch (t: Throwable) {
                ui.post {
                    status.text = "பதிவிறக்கம் நின்றது. இணையத்தைச் சரிபார்த்து மீண்டும் முயலுங்கள்.\n" +
                        "(Stopped: ${t.message}. Check the internet and tap Try again; downloads continue where they stopped.)"
                    retryBtn.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun loadModels() {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        tts = OfflineTts(
            config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    pocket = OfflineTtsPocketModelConfig(
                        lmFlow = models.pocket("flow_lm_flow_int8.onnx").absolutePath,
                        lmMain = models.pocket("flow_lm_main_int4.onnx").absolutePath,
                        encoder = models.pocket("mimi_encoder_bos.onnx").absolutePath,
                        decoder = models.pocket("mimi_decoder_int8.onnx").absolutePath,
                        textConditioner = models.pocket("text_conditioner.onnx").absolutePath,
                        vocabJson = models.pocket("vocab.json").absolutePath,
                        tokenScoresJson = models.pocket("token_scores.json").absolutePath,
                    ),
                    numThreads = threads,
                    provider = "cpu",
                ),
            ),
        )
        readWav(models.pocket("geetha.wav")).let { (s, r) -> voice = s; voiceRate = r }
        vocabChars = org.json.JSONObject(models.pocket("vocab.json").readText()).keys().asSequence()
            .flatMap { it.asSequence() }.toSet() + ' '

        asr = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    nemo = OfflineNemoEncDecCtcModelConfig(model = models.asrModel.absolutePath),
                    tokens = models.asrTokens.absolutePath,
                    numThreads = threads,
                    provider = "cpu",
                ),
            ),
        )
    }

    /** 16-bit PCM mono WAV -> samples in [-1, 1] and the sample rate. */
    private fun readWav(f: File): Pair<FloatArray, Int> {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var rate = 24000
        var pos = 12
        while (pos + 8 <= b.limit()) {
            val id = String(ByteArray(4) { b.get(pos + it) }, Charsets.US_ASCII)
            val size = b.getInt(pos + 4)
            if (id == "fmt ") rate = b.getInt(pos + 12)
            if (id == "data") {
                val n = minOf(size, b.limit() - pos - 8) / 2
                return FloatArray(n) { b.getShort(pos + 8 + it * 2) / 32768f } to rate
            }
            pos += 8 + size + (size and 1)
        }
        throw IllegalStateException("bad wav")
    }

    // ---------- Speak: Pocket TTS ----------

    /**
     * The Tamil model only knows Tamil letters, "," and "." (no byte fallback): anything else
     * would become zero tokens and stop it, so it is replaced before speaking.
     */
    private fun clean(text: String): String {
        val t = text.replace(Regex("[!?;:।\\n]"), ". ")
        return t.map { if (it in vocabChars) it else ' ' }.joinToString("")
            .replace(Regex("\\s+"), " ").replace(Regex("( ?\\. ?)+"), ". ").trim().trimStart('.', ' ')
    }

    private fun speak(text: String) {
        val engine = tts ?: return
        if (!ready) return
        if (speaking) { stopSpeaking = true; return }
        val sentences = clean(text).split(Regex("(?<=\\.)\\s+")).filter { s -> s.any { it.isLetter() } }
        if (sentences.isEmpty()) { status.text = "தமிழில் எழுதுங்கள் (Please type Tamil text)"; return }

        speaking = true
        stopSpeaking = false
        val mySession = ++session
        speakBtn.text = "⏹  நிறுத்து  (Stop)"
        status.text = "தயாராகிறது… (Preparing…)"
        val rate = engine.sampleRate()
        // Sentences are made on one thread and played on another, so the next sentence is
        // made while the current one plays. END marks the last chunk.
        val queue = LinkedBlockingQueue<FloatArray>()
        val end = FloatArray(0)

        thread(name = "tts") {
            try {
                val cfg = GenerationConfig(referenceAudio = voice, referenceSampleRate = voiceRate, numSteps = 5)
                for (s in sentences) {
                    if (stopSpeaking || session != mySession) break
                    // one sentence at a time, also when Speak is tapped again quickly
                    synchronized(engine) {
                        engine.generateWithConfigAndCallback(s, cfg) { chunk ->
                            if (stopSpeaking || session != mySession) 0 else { queue.put(chunk.copyOf()); 1 }
                        }
                    }
                    queue.put(FloatArray(rate / 4)) // a short pause between sentences
                }
            } catch (e: Throwable) {
                ui.post { status.text = "குரல் பிழை (Voice error): ${e.message}" }
            } finally {
                queue.put(end)
            }
        }

        thread(name = "player") {
            // A small buffer: a streaming AudioTrack only starts once its buffer has filled.
            val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            val bufBytes = maxOf(minBuf, rate * 4 / 5) // at least 0.2 s
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(bufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (Build.VERSION.SDK_INT >= 31) runCatching { t.setStartThresholdInFrames(rate / 20) }
            track = t
            var written = 0L
            var started = false
            try {
                t.play()
                while (!stopSpeaking) {
                    val chunk = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    if (chunk === end) break
                    if (!started) { started = true; ui.post { status.text = "பேசுகிறேன்… (Speaking…)" } }
                    var off = 0
                    while (off < chunk.size && !stopSpeaking) {
                        val n = t.write(chunk, off, chunk.size - off, AudioTrack.WRITE_BLOCKING)
                        if (n <= 0) break
                        off += n
                    }
                    written += off
                }
                if (!stopSpeaking && written > 0) {
                    // Silence after the speech fills the buffer, so the end is always played.
                    val pad = FloatArray(bufBytes / 4)
                    t.write(pad, 0, pad.size, AudioTrack.WRITE_BLOCKING)
                    val deadline = System.currentTimeMillis() + written * 1000 / rate + 3000
                    while (!stopSpeaking && t.playbackHeadPosition < written && System.currentTimeMillis() < deadline) {
                        Thread.sleep(50)
                    }
                }
            } catch (e: Throwable) {
                ui.post { status.text = "ஒலி பிழை (Audio error): ${e.message}" }
            } finally {
                runCatching { t.pause(); t.flush() } // stops at once, also when Stop is tapped
                t.release()
                track = null
                stopSpeaking = true // ends the tts thread too, if it is still running
                speaking = false
                ui.post {
                    speakBtn.text = "🔊  பேசு  (Speak)"
                    if (!recording) status.text = "தயார்! (Ready)"
                }
            }
        }
    }

    // ---------- Listen: sherpa-onnx ASR ----------

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        val recognizer = asr ?: return
        stopSpeaking = true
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
        updateButtons()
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
        speakBtn.isEnabled = ready && !recording
        listenBtn.isEnabled = ready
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
        retryBtn.setOnClickListener { prepare() }
        col.addView(retryBtn)
        gap(20)

        // Speak
        input = EditText(this).apply {
            setText("வணக்கம்! நான் கிளி. இன்று நாம் சேர்ந்து எண்களைக் கற்போம்.")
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
        updateButtons()
    }

    override fun onDestroy() {
        recording = false
        stopSpeaking = true
        tts?.release()
        asr?.release()
        super.onDestroy()
    }
}
