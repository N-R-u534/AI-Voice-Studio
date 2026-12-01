package com.nirala.voicestudio

import android.app.Activity
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.content.ContentValues
import android.database.Cursor
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.util.Base64
import android.widget.Toast
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import org.json.JSONObject

class MainActivity : Activity() {

    private lateinit var web: WebView
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private var offlineAudioFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true

        web.addJavascriptInterface(AudioDownloadBridge(), "AndroidDownload")
        web.addJavascriptInterface(OfflineTtsBridge(), "AndroidTTS")
        web.webChromeClient = WebChromeClient()

        setContentView(web)
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                web.evaluateJavascript("if(window.onTtsReady) window.onTtsReady($ttsReady);", null)
            }
        }
        web.loadUrl("file:///android_asset/index.html")

        tts = TextToSpeech(this) { result ->
                    ttsReady = result == TextToSpeech.SUCCESS
                    runOnUiThread {
                        if (ttsReady) {
                            web.evaluateJavascript(
                                "if(window.onTtsReady) window.onTtsReady(true);",
                                null
                            )
                        } else {
                            web.evaluateJavascript(
                                "if(window.onTtsReady) window.onTtsReady(false);",
                                null
                            )
                        }
                    }
                }
    }

    private fun uniqueName(requested: String): String {
        val file = File(requested)
        val extension = file.extension.ifBlank { "mp3" }
        val base = file.nameWithoutExtension
        var name = "$base.$extension"
        var count = 1

        while (fileExists(name)) {
            name = "$base ($count).$extension"
            count++
        }
        return name
    }

    private fun fileExists(name: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val projection = arrayOf(MediaStore.MediaColumns._ID)
            val selection =
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?"
            contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                arrayOf(name, Environment.DIRECTORY_DOWNLOADS + "/"),
                null
            )?.use { return it.moveToFirst() }
        }
        return File(
            getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            name
        ).exists()
    }

    private fun writeDownload(name: String, bytes: ByteArray): String {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(
                    MediaStore.MediaColumns.MIME_TYPE,
                    if (name.endsWith(".wav", true)) "audio/wav" else "audio/mpeg"
                )
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val uri = contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw Exception("Could not create download file")

            contentResolver.openOutputStream(uri)?.use {
                it.write(bytes)
            } ?: throw Exception("Could not write audio")

            val done = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            contentResolver.update(uri, done, null, null)
        } else {
            val folder = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: throw Exception("Download folder unavailable")
            File(folder, name).writeBytes(bytes)
        }
        return name
    }

    private fun writeDownloadFromFile(name: String, source: File): String {
        if (!source.exists() || !source.isFile) {
            throw Exception("Audio source file not found")
        }

        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(
                    MediaStore.MediaColumns.MIME_TYPE,
                    if (name.endsWith(".wav", true)) "audio/wav" else "audio/mpeg"
                )
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val uri = contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw Exception("Could not create download file")

            try {
                contentResolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { input ->
                        input.copyTo(output, 64 * 1024)
                    }
                } ?: throw Exception("Could not write audio")

                val done = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                contentResolver.update(uri, done, null, null)
            } catch (e: Exception) {
                contentResolver.delete(uri, null, null)
                throw e
            }
        } else {
            val folder = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: throw Exception("Download folder unavailable")
            source.inputStream().use { input ->
                File(folder, name).outputStream().use { output ->
                    input.copyTo(output, 64 * 1024)
                }
            }
        }
        return name
    }

    inner class AudioDownloadBridge {

        @JavascriptInterface
        fun saveAudio(base64Data: String, fileName: String): String {
            return try {
                val bytes = Base64.decode(base64Data, Base64.DEFAULT)
                val safe = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val name = uniqueName(safe)

                val archive = File(filesDir, "audio_history")
                if (!archive.exists()) archive.mkdirs()
                File(archive, name).writeBytes(bytes)

                writeDownload(name, bytes)

                runOnUiThread {
                    Toast.makeText(
                        this@MainActivity,
                        "Audio saved: $name",
                        Toast.LENGTH_LONG
                    ).show()
                }
                name
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(
                        this@MainActivity,
                        "Download error: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
                "ERROR: ${e.message}"
            }
        }

        @JavascriptInterface
        fun downloadSaved(fileName: String): String {
            return try {
                val safe = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val source = File(File(filesDir, "audio_history"), safe)
                if (!source.exists()) throw Exception("Saved audio not found")

                val name = uniqueName(safe)
                val archiveCopy = File(File(filesDir, "audio_history"), name)

                source.inputStream().use { input ->
                    archiveCopy.outputStream().use { output ->
                        input.copyTo(output, 64 * 1024)
                    }
                }

                writeDownloadFromFile(name, source)

                runOnUiThread {
                    Toast.makeText(
                        this@MainActivity,
                        "Downloaded again: $name",
                        Toast.LENGTH_LONG
                    ).show()
                }
                name
            } catch (e: Exception) {
                "ERROR: ${e.message}"
            }
        }
    }


    inner class OfflineTtsBridge {
        @JavascriptInterface
        fun isReady(): Boolean {
            return ttsReady && tts != null
        }

        @JavascriptInterface
        fun saveOfflineAudio(fileName: String, requestedName: String): String {
            return try {
                val safeSource = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val source = File(cacheDir, safeSource)
                if (!source.exists() || source != offlineAudioFile) {
                    throw Exception("Offline WAV file not found")
                }

                val safeName = requestedName
                    .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    .let { if (it.endsWith(".wav", true)) it else "$it.wav" }

                val name = uniqueName(safeName)
                val archive = File(filesDir, "audio_history")
                if (!archive.exists() && !archive.mkdirs()) {
                    throw Exception("Could not create audio history folder")
                }

                val archiveFile = File(archive, name)
                source.inputStream().use { input ->
                    archiveFile.outputStream().use { output ->
                        input.copyTo(output, 64 * 1024)
                    }
                }

                writeDownloadFromFile(name, source)

                runOnUiThread {
                    Toast.makeText(this@MainActivity, "WAV saved: $name", Toast.LENGTH_LONG).show()
                }

                JSONObject().put("name", name).put("size", source.length()).toString()
            } catch (e: Exception) {
                JSONObject().put("error", e.message ?: "WAV save failed").toString()
            }
        }

                @JavascriptInterface
        fun synthesize(text: String, language: String, speed: Float, pitch: Float): String {
            return try {
                val engine = tts ?: return "ERROR: Android TTS is not initialized"
                if (!ttsReady) return "ERROR: Android TTS is not ready"
                if (text.isBlank()) return "ERROR: Text is empty"

                val lang = if (language == "hi") "hi" else "en"
                val offlineVoice = engine.voices
                    ?.filter { it.locale.language == lang && !it.isNetworkConnectionRequired }
                    ?.sortedByDescending { it.locale.country == "IN" }
                    ?.firstOrNull()
                    ?: return "ERROR: No offline ${if (lang == "hi") "Hindi" else "English"} voice installed. Please install voice data in Android settings."

                engine.voice = offlineVoice
                engine.setSpeechRate(speed.coerceIn(0.5f, 2.0f))
                engine.setPitch(pitch.coerceIn(0.5f, 2.0f))

                val chunks = splitTextIntoChunks(text)
                if (chunks.isEmpty()) return "ERROR: Text is empty"

                val output = File(cacheDir, "offline_${UUID.randomUUID()}.wav")
                val partFiles = chunks.indices.map {
                    File(cacheDir, "offline_part_${UUID.randomUUID()}_$it.wav")
                }
                offlineAudioFile = output

                val ids = java.util.concurrent.ConcurrentHashMap<String, Int>()
                val failed = java.util.concurrent.atomic.AtomicBoolean(false)
                var startChunk: ((Int) -> Unit)? = null

                fun fail(message: String) {
                    if (failed.compareAndSet(false, true)) {
                        partFiles.forEach { it.delete() }
                        output.delete()
                        sendOfflineError(message)
                    }
                }

                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}

                    override fun onDone(id: String?) {
                        if (failed.get()) return
                        val index = id?.let { ids[it] } ?: return

                        if (index + 1 < chunks.size) {
                            startChunk?.invoke(index + 1)
                        } else {
                            Thread {
                                try {
                                    if (partFiles.any { !it.exists() || it.length() <= 0L }) {
                                        throw IllegalStateException("One of the WAV audio parts is missing")
                                    }

                                    mergeWavFiles(partFiles, output)
                                    partFiles.forEach { it.delete() }

                                    if (!output.exists() || output.length() <= 44L) {
                                        throw IllegalStateException("Merged WAV file was not created correctly")
                                    }

                                    runOnUiThread {
                                        val url = "file://${output.absolutePath}"
                                        web.evaluateJavascript(
                                            "if(window.onOfflineTtsResult) window.onOfflineTtsResult(true, ${JSONObject.quote(url)}, ${JSONObject.quote(output.name)}, '');",
                                            null
                                        )
                                    }
                                } catch (e: Exception) {
                                    fail("Could not combine WAV audio parts: ${e.message ?: "Unknown error"}")
                                }
                            }.start()
                        }
                    }

                    override fun onError(id: String?) {
                        fail("Offline speech generation failed")
                    }

                    override fun onError(id: String?, errorCode: Int) {
                        fail("Offline speech generation failed (code $errorCode)")
                    }
                })

                startChunk = { index ->
                    if (!failed.get()) {
                        val utteranceId = UUID.randomUUID().toString()
                        ids[utteranceId] = index
                        val result = engine.synthesizeToFile(
                            chunks[index], Bundle(), partFiles[index], utteranceId
                        )
                        if (result != TextToSpeech.SUCCESS) {
                            fail("Could not start offline audio generation for part ${index + 1}")
                        }
                    }
                }

                startChunk?.invoke(0)
                if (failed.get()) "ERROR: Could not start offline audio generation" else "STARTED"
            } catch (e: Exception) {
                "ERROR: ${e.message}"
            }
        }
    }

    private fun splitTextIntoChunks(text: String, maxChars: Int = 3000): List<String> {
        val chunks = mutableListOf<String>()
        var start = 0

        while (start < text.length) {
            var end = minOf(start + maxChars, text.length)

            if (end < text.length) {
                var boundary = -1
                for (i in end - 1 downTo start + maxChars / 2) {
                    if (text[i].isWhitespace() || text[i] in charArrayOf('.', '!', '?', '।', ',', ';', ':')) {
                        boundary = i + 1
                        break
                    }
                }
                if (boundary > start) end = boundary
            }

            if (end < text.length && end > start &&
                Character.isHighSurrogate(text[end - 1]) &&
                Character.isLowSurrogate(text[end])) {
                end--
            }

            if (end <= start) end = minOf(start + maxChars, text.length)

            chunks.add(text.substring(start, end))
            start = end
        }
        return chunks
    }

    private fun readIntLE(file: RandomAccessFile): Long {
        val b1 = file.read()
        val b2 = file.read()
        val b3 = file.read()
        val b4 = file.read()
        if (b4 < 0) throw Exception("Invalid WAV header")
        return (b1.toLong() and 255) or
            ((b2.toLong() and 255) shl 8) or
            ((b3.toLong() and 255) shl 16) or
            ((b4.toLong() and 255) shl 24)
    }

    private fun writeIntLE(file: RandomAccessFile, value: Long) {
        file.write(value.toInt() and 255)
        file.write((value.toInt() ushr 8) and 255)
        file.write((value.toInt() ushr 16) and 255)
        file.write((value.toInt() ushr 24) and 255)
    }

    private fun mergeWavFiles(parts: List<File>, output: File) {
        if (parts.isEmpty()) throw Exception("No audio chunks were generated")

        val formats = mutableListOf<ByteArray>()
        val dataRanges = mutableListOf<Pair<Long, Long>>()
        var totalData = 0L

        for (part in parts) {
            RandomAccessFile(part, "r").use { input ->
                val header = ByteArray(12)
                input.readFully(header)
                if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                    String(header, 8, 4, Charsets.US_ASCII) != "WAVE") {
                    throw Exception("Invalid WAV chunk: ${part.name}")
                }

                var format: ByteArray? = null
                var dataOffset = -1L
                var dataLength = -1L

                while (input.filePointer + 8 <= input.length()) {
                    val id = ByteArray(4)
                    input.readFully(id)
                    val size = readIntLE(input)
                    val chunkName = String(id, Charsets.US_ASCII)
                    val chunkStart = input.filePointer

                    if (size > input.length() - chunkStart) {
                        throw Exception("Damaged WAV chunk: ${part.name}")
                    }

                    when (chunkName) {
                        "fmt " -> {
                            if (size > 65536) throw Exception("Unsupported WAV format")
                            format = ByteArray(size.toInt()).also { input.readFully(it) }
                        }
                        "data" -> {
                            dataOffset = chunkStart
                            dataLength = size
                        }
                    }

                    input.seek(chunkStart + size + (size and 1L))
                }

                val fmt = format ?: throw Exception("WAV format information missing")
                if (dataOffset < 0 || dataLength < 0) {
                    throw Exception("WAV audio data missing")
                }
                if (formats.isNotEmpty() && !formats[0].contentEquals(fmt)) {
                    throw Exception("Audio format changed between chunks")
                }
                formats.add(fmt)
                dataRanges.add(Pair(dataOffset, dataLength))
                totalData += dataLength
            }
        }

        val fmt = formats.first()
        val riffSize = 4L + 8L + fmt.size + (fmt.size and 1) + 8L + totalData + (totalData and 1)
        if (riffSize > 0xFFFFFFFFL) throw Exception("Generated WAV exceeds the WAV file format limit")

        RandomAccessFile(output, "rw").use { out ->
            out.setLength(0)
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            writeIntLE(out, riffSize)
            out.write("WAVE".toByteArray(Charsets.US_ASCII))
            out.write("fmt ".toByteArray(Charsets.US_ASCII))
            writeIntLE(out, fmt.size.toLong())
            out.write(fmt)
            if (fmt.size % 2 != 0) out.write(0)
            out.write("data".toByteArray(Charsets.US_ASCII))
            writeIntLE(out, totalData)

            val buffer = ByteArray(64 * 1024)
            for (i in parts.indices) {
                RandomAccessFile(parts[i], "r").use { input ->
                    val (offset, length) = dataRanges[i]
                    input.seek(offset)
                    var remaining = length
                    while (remaining > 0) {
                        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (count <= 0) throw Exception("Could not read WAV audio data")
                        out.write(buffer, 0, count)
                        remaining -= count
                    }
                }
            }
            if (totalData % 2 != 0L) out.write(0)
        }
    }

    private fun sendOfflineError(message: String) {
        runOnUiThread {
            web.evaluateJavascript(
                "if(window.onOfflineTtsResult) window.onOfflineTtsResult(false, '', '', ${JSONObject.quote(message)});",
                null
            )
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) {
            web.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
