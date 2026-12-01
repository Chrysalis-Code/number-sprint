package world.chrysalis.tamilvoice

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the Tamil models into app storage on first launch, so the APK stays small.
 *
 *  asr/model.int8.onnx, asr/tokens.txt  AI4Bharat IndicConformer Tamil (sherpa-onnx NeMo CTC export)
 *  tts/ta_IN-HemaLatha-medium.onnx      Piper Tamil voice + the metadata sherpa-onnx needs
 *  tts/tokens.txt                       made from the voice's .onnx.json
 *
 * Downloads resume where they stopped if the connection drops.
 */
class ModelDownloader(private val root: File) {

    private class Item(val url: String, val path: String, val approxBytes: Long)

    private val hf = "https://huggingface.co"
    private val voice = "$hf/Jeyaram-K/piper-tamil-voices/resolve/main/ta_IN-HemaLatha-medium/ta_IN-HemaLatha-medium"
    private val items = listOf(
        Item("$hf/csndhanasekar/sherpa-onnx-indicconformer-ta-int8/resolve/main/model.int8.onnx", "asr/model.int8.onnx", 137_563_718),
        Item("$hf/csndhanasekar/sherpa-onnx-indicconformer-ta-int8/resolve/main/tokens.txt", "asr/tokens.txt", 3_299),
        Item("$voice.onnx", "dl/voice.onnx", 63_516_051),
        Item("$voice.onnx.json", "dl/voice.onnx.json", 4_882),
    )
    private val totalBytes = items.sumOf { it.approxBytes }

    val asrModel get() = File(root, "asr/model.int8.onnx")
    val asrTokens get() = File(root, "asr/tokens.txt")
    val ttsModel get() = File(root, "tts/ta_IN-HemaLatha-medium.onnx")
    val ttsTokens get() = File(root, "tts/tokens.txt")
    private val readyMarker get() = File(root, "models-ready-v1")

    fun isReady() = readyMarker.exists() && asrModel.exists() && ttsModel.exists()

    /** Blocking. [progress] gets 0..100. Throws IOException on network errors (call again to resume). */
    fun download(progress: (Int) -> Unit) {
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
        prepareVoice()
        readyMarker.writeText("ok")
        progress(100)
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

    /**
     * sherpa-onnx needs a few metadata entries in a Piper model and a tokens.txt.
     * ONNX files are protobuf, and protobuf merges repeated fields that are appended at
     * the end of a message, so the metadata (ModelProto field 14) is simply appended.
     */
    private fun prepareVoice() {
        val cfg = JSONObject(File(root, "dl/voice.onnx.json").readText())
        val ids = cfg.getJSONObject("phoneme_id_map")
        ttsTokens.parentFile?.mkdirs()
        ttsTokens.bufferedWriter(Charsets.UTF_8).use { w ->
            for (key in ids.keys()) {
                if (key == "\n") continue
                w.write("$key ${ids.getJSONArray(key).getInt(0)}\n")
            }
        }
        val meta = linkedMapOf(
            "model_type" to "vits", "comment" to "piper", "language" to "Tamil",
            "voice" to cfg.getJSONObject("espeak").getString("voice"), "version" to "1",
            "has_espeak" to "1", "has_g2pw" to "0",
            "n_speakers" to cfg.getInt("num_speakers").toString(),
            "sample_rate" to cfg.getJSONObject("audio").getInt("sample_rate").toString(),
        )
        val src = File(root, "dl/voice.onnx")
        val tmp = File(root, "tts/voice.tmp")
        src.inputStream().use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o); for ((k, v) in meta) o.write(field(14, field(1, k.toByteArray()) + field(2, v.toByteArray()))) } }
        if (ttsModel.exists()) ttsModel.delete()
        if (!tmp.renameTo(ttsModel)) throw IOException("Could not save the voice")
        File(root, "dl").deleteRecursively()
    }

    private fun varint(value: Int): ByteArray {
        var n = value
        val out = ArrayList<Byte>()
        while (true) {
            val b = n and 0x7f
            n = n ushr 7
            if (n != 0) out.add((b or 0x80).toByte()) else { out.add(b.toByte()); return out.toByteArray() }
        }
    }

    private fun field(num: Int, data: ByteArray) = varint((num shl 3) or 2) + varint(data.size) + data
}
