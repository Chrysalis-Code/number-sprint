package world.chrysalis.tamilvoice

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the Tamil listening model into app storage on first launch, so the APK stays small:
 * AI4Bharat IndicConformer Tamil, sherpa-onnx NeMo CTC int8 export (137 MB).
 * Downloads resume where they stopped if the connection drops.
 */
class ModelDownloader(private val root: File) {

    private class Item(val url: String, val path: String, val approxBytes: Long)

    private val hf = "https://huggingface.co"
    private val items = listOf(
        Item("$hf/csndhanasekar/sherpa-onnx-indicconformer-ta-int8/resolve/main/model.int8.onnx", "asr/model.int8.onnx", 137_563_718),
        Item("$hf/csndhanasekar/sherpa-onnx-indicconformer-ta-int8/resolve/main/tokens.txt", "asr/tokens.txt", 3_299),
    )
    private val totalBytes = items.sumOf { it.approxBytes }

    val asrModel get() = File(root, "asr/model.int8.onnx")
    val asrTokens get() = File(root, "asr/tokens.txt")
    private val readyMarker get() = File(root, "models-ready-v1")

    /** Version 1.1 also downloaded a Piper voice (63 MB); it is no longer used. */
    fun removeOldVoice() {
        File(root, "tts").deleteRecursively()
        File(root, "dl").deleteRecursively()
        File(root.parentFile, "tts").deleteRecursively() // espeak-ng-data copied out of the APK
    }

    fun isReady() = readyMarker.exists() && asrModel.exists() && asrTokens.exists()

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

}
