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
                val bytes = source.readBytes()
                File(File(filesDir, "audio_history"), name).writeBytes(bytes)
                writeDownload(name, bytes)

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
                val bytes = source.readBytes()
                val archive = File(filesDir, "audio_history")
                if (!archive.exists()) archive.mkdirs()
                File(archive, name).writeBytes(bytes)
                writeDownload(name, bytes)

                runOnUiThread {
                    Toast.makeText(this@MainActivity, "WAV saved: $name", Toast.LENGTH_LONG).show()
                }

                JSONObject().put("name", name).put("size", bytes.size).toString()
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
                val wantedLocale = if (lang == "hi") Locale("hi", "IN") else Locale("en", "IN")

                val offlineVoice = engine.voices
                    ?.filter { it.locale.language == lang && !it.isNetworkConnectionRequired }
                    ?.sortedByDescending { it.locale.country == "IN" }
                    ?.firstOrNull()
                    ?: return "ERROR: No offline ${if (lang == "hi") "Hindi" else "English"} voice installed. Please install voice data in Android settings."

                engine.voice = offlineVoice
                engine.setSpeechRate(speed.coerceIn(0.5f, 2.0f))
                engine.setPitch(pitch.coerceIn(0.5f, 2.0f))

                val output = File(cacheDir, "offline_${UUID.randomUUID()}.wav")
                offlineAudioFile = output
                val utteranceId = UUID.randomUUID().toString()

                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}

                    override fun onDone(id: String?) {
                    if (!output.exists() || output.length() <= 0L) {
                        sendOfflineError("WAV file was not created correctly")
                        return
                    }
                        runOnUiThread {
                            val url = "file://${output.absolutePath}"
                            web.evaluateJavascript(
                                "if(window.onOfflineTtsResult) window.onOfflineTtsResult(true, ${JSONObject.quote(url)}, ${JSONObject.quote(output.name)}, '');",
                                null
                            )
                        }
                    }

                    override fun onError(id: String?) {
                        sendOfflineError("Offline speech generation failed")
                    }

                    override fun onError(id: String?, errorCode: Int) {
                        sendOfflineError("Offline speech generation failed (code $errorCode)")
                    }
                })

                val result = engine.synthesizeToFile(text, Bundle(), output, utteranceId)
                if (result == TextToSpeech.SUCCESS) "STARTED"
                else "ERROR: Could not start offline audio generation"
            } catch (e: Exception) {
                "ERROR: ${e.message}"
            }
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
