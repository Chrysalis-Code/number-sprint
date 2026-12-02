package world.chrysalis.tamilvoice

import android.content.res.AssetManager
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gets the Tamil models into app storage on first launch, so the APK stays small.
 *
 * Downloaded (resumes where it stopped if the connection drops):
 *  - Listen: AI4Bharat IndicConformer Tamil, sherpa-onnx NeMo CTC int8 export (137 MB)
 *  - Speak:  Pocket TTS Tamil (Kyutai Pocket TTS, Tamil int4 ONNX by Prasad Vittaldev), 4 graphs (90 MB)
 *
 * Shipped inside the APK (assets/pocket) and copied out once:
 *  - mimi_encoder_bos.onnx: the voice encoder with the Tamil model's BOS vector added in front of its
 *    output (the bundle sets insert_bos_before_voice; sherpa-onnx feeds the encoder output straight in)
 *  - vocab.json, token_scores.json: the SentencePiece tokenizer in sherpa-onnx's format
 *  - geetha.wav: the reference voice
 */
class ModelDownloader(private val root: File, private val assets: AssetManager) {

    private class Item(val url: String, val path: String, val approxBytes: Long)

    private val hf = "https://huggingface.co"
    private val asr = "$hf/csndhanasekar/sherpa-onnx-indicconformer-ta-int8/resolve/main"
    private val pocket = "$hf/prasadvittaldev/pocket-tts-tamil-onnx-int4/resolve/main"
    private val items = listOf(
        Item("$asr/model.int8.onnx", "asr/model.int8.onnx", 137_563_718),
        Item("$asr/tokens.txt", "asr/tokens.txt", 3_299),
        Item("$pocket/flow_lm_main_int4.onnx", "pocket/flow_lm_main_int4.onnx", 40_802_614),
        Item("$pocket/flow_lm_flow_int8.onnx", "pocket/flow_lm_flow_int8.onnx", 9_962_530),
        Item("$pocket/mimi_decoder_int8.onnx", "pocket/mimi_decoder_int8.onnx", 22_684_077),
        Item("$pocket/text_conditioner.onnx", "pocket/text_conditioner.onnx", 16_388_344),
    )
    private val bundled = listOf("mimi_encoder_bos.onnx", "vocab.json", "token_scores.json", "geetha.wav")
    private val totalBytes = items.sumOf { it.approxBytes }

    val asrModel get() = File(root, "asr/model.int8.onnx")
    val asrTokens get() = File(root, "asr/tokens.txt")
    fun pocket(name: String) = File(root, "pocket/$name")
    private val readyMarker get() = File(root, "models-ready-v2")

    /** Earlier versions kept a Piper voice (63 MB) and its espeak data; they are no longer used. */
    fun removeOldFiles() {
        File(root, "tts").deleteRecursively()
        File(root, "dl").deleteRecursively()
        File(root.parentFile, "tts").deleteRecursively()
        File(root, "models-ready-v1").delete()
    }

    fun isReady() = readyMarker.exists() && items.all { File(root, it.path).exists() } &&
        bundled.all { pocket(it).exists() }

    /** Blocking. [progress] gets 0..100. Throws IOException on network errors (call again to resume). */
    fun download(progress: (Int) -> Unit) {
        copyBundled()
        var done = 0L
        for (item in items) {
            val out = File(root, item.path)
            val doneMarker = File(root, item.path + ".ok")
            if (doneMarker.exists() && out.exists()) { done += item.approxBytes; continue }
            out.parentFile?.mkdirs()
            val part = File(root, item.path + ".part")
            fetch(item.url, part) { got -> progress(((done + got) * 100 / totalBytes).toInt().coerceIn(0, 99)) }
            if (out.exists()) out.delete()
            if (!part.renameTo(out)) throw IOException("Could not save ${item.path}")
            doneMarker.writeText("ok")
            done += item.approxBytes
        }
        readyMarker.writeText("ok")
        progress(100)
    }

    private fun copyBundled() {
        for (name in bundled) {
            val out = pocket(name)
            val ok = File(out.path + ".ok")
            if (ok.exists() && out.exists()) continue
            out.parentFile?.mkdirs()
            assets.open("pocket/$name").use { i -> FileOutputStream(out).use { o -> i.copyTo(o) } }
            ok.writeText("ok")
        }
    }

    private fun fetch(url: String, part: File, onBytes: (Long) -> Unit) {
        var attempt = 0
        while (true) {
            try {
                val have = if (part.exists()) part.length() else 0L
                val c = URL(url).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = true
                c.connectTimeout = 20_000
                c.readTimeout = 30_000
                if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                val code = c.responseCode
                val append = code == 206
                if (code != 200 && code != 206) {
                    if (code == 416) { c.disconnect(); return } // already complete
                    throw IOException("HTTP $code")
                }
                var got = if (append) have else 0L
                c.inputStream.use { input ->
                    FileOutputStream(part, append).use { output ->
                        val buf = ByteArray(64 * 1024)
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            got += n
                            if (got - lastReport > 512 * 1024) { onBytes(got); lastReport = got }
                        }
                    }
                }
                c.disconnect()
                return
            } catch (e: IOException) {
                if (++attempt >= 4) throw e
                Thread.sleep(2000L * attempt)
            }
        }
    }
}
