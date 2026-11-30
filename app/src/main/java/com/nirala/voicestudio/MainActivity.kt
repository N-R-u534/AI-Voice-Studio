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

class MainActivity : Activity() {

    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true

        web.addJavascriptInterface(AudioDownloadBridge(), "AndroidDownload")
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()

        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    private fun uniqueName(requested: String): String {
        val base = requested.substringBeforeLast(".mp3")
        var name = "$base.mp3"
        var count = 1

        while (fileExists(name)) {
            name = "$base ($count).mp3"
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
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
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
                        "MP3 saved: $name",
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) {
            web.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
