package com.example.vyvyairi

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private var modelPath: String? = null

    private val pickModelLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        Thread {
            val outFile = File(filesDir, "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output) }
            }
            modelPath = outFile.absolutePath
            getSharedPreferences("vyvy_prefs", MODE_PRIVATE)
                .edit().putString("model_path", modelPath).apply()

            val safeName = outFile.name.replace("'", "\\'")
            runOnUiThread {
                webView.evaluateJavascript("window.onModelReady('$safeName', true)", null)
            }
        }.start()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = false
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(AiJsBridge(), "LocalAI")
        webView.loadUrl("file:///android_asset/index.html")

        val savedPath = getSharedPreferences("vyvy_prefs", MODE_PRIVATE)
            .getString("model_path", null)
        if (savedPath != null && File(savedPath).exists()) {
            modelPath = savedPath
            val safeName = File(savedPath).name.replace("'", "\\'")
            webView.post {
                webView.evaluateJavascript("window.onModelReady('$safeName', true)", null)
            }
        }
    }

    inner class AiJsBridge {
        @JavascriptInterface
        fun pickModelFile() {
            runOnUiThread { pickModelLauncher.launch(arrayOf("*/*")) }
        }

        @JavascriptInterface
        fun generateReply(systemPrompt: String, userText: String) {
            val reply = if (modelPath == null) {
                "[buồn] Anh bấm 'Chọn .gguf' ở góc trên để lưu file model cho em trước nha."
            } else {
                "[vui] Đã lưu model tại máy. Bản APK vỏ đang chạy; muốn suy luận offline thật cần gắn thêm lõi llama.cpp."
            }
            val safeReply = reply.replace("'", "\\'").replace("\n", " ")
            runOnUiThread {
                webView.evaluateJavascript("window.onAiReply('$safeReply')", null)
            }
        }
    }
}
