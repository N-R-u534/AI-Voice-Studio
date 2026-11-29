package com.nirala.voicestudio

import android.app.Activity
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.util.Base64
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    @Suppress("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true

        web.addJavascriptInterface(AudioDownloadBridge(), "AndroidDownload")

        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()

        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    inner class AudioDownloadBridge {

        @JavascriptInterface
        fun saveAudio(base64Data: String, fileName: String) {
            try {
                val audioBytes = Base64.decode(base64Data, Base64.DEFAULT)
                val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")

                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val values = android.content.ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                        put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }

                    val uri = contentResolver.insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        values
                    ) ?: throw Exception("Could not create download file")

                    contentResolver.openOutputStream(uri)?.use {
                        it.write(audioBytes)
                    } ?: throw Exception("Could not write audio file")

                    val updateValues = android.content.ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    contentResolver.update(uri, updateValues, null, null)

                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "MP3 saved in Downloads", Toast.LENGTH_LONG).show()
                    }
                } else {
                    val folder = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                        ?: throw Exception("Download folder unavailable")
                    val file = File(folder, safeName)
                    file.writeBytes(audioBytes)

                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "MP3 saved: ${file.absolutePath}", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Download error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val web = (window.decorView.findViewById(android.R.id.content) as? android.view.ViewGroup)
            ?.getChildAt(0) as? WebView

        if (web?.canGoBack() == true) {
            web.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
