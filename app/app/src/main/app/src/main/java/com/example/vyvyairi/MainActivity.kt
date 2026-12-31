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

object NativeLlamaBridge {
    init {
        System.loadLibrary("vyvy_llama")
    }

    external fun nativeLoadModel(modelPath: String, contextSize: Int, threads: Int): Boolean
    external fun nativeGenerate(prompt: String, maxTokens: Int): String
}

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private var modelPath: String? = null
    private var modelLoaded = false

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

            modelLoaded = NativeLlamaBridge.nativeLoadModel(outFile.absolutePath, 2048, 4)
            val safeName = outFile.name.replace("'", "\\'")
            runOnUiThread {
                webView.evaluateJavascript("window.onModelReady('$safeName', $modelLoaded)", null)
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
            Thread {
                modelLoaded = NativeLlamaBridge.nativeLoadModel(savedPath, 2048, 4)
                val safeName = File(savedPath).name.replace("'", "\\'")
                runOnUiThread {
                    webView.evaluateJavascript("window.onModelReady('$safeName', $modelLoaded)", null)
                }
            }.start()
        }
    }

    inner class AiJsBridge {
        @JavascriptInterface
        fun pickModelFile() {
            runOnUiThread { pickModelLauncher.launch(arrayOf("*/*")) }
        }

        @JavascriptInterface
        fun generateReply(systemPrompt: String, userText: String) {
            Thread {
                val reply = if (modelPath == null) {
                    "[buồn] Anh bấm 'Chọn .gguf' ở góc trên để nạp Qwen2.5-1.5B-Instruct-Q4_K_M.gguf cho em trước nha."
                } else {
                    val prompt = "$systemPrompt\nAnh: $userText\nVy Vy:"
                    NativeLlamaBridge.nativeGenerate(prompt, 200)
                }
                val safeReply = reply
                    .replace("\\", "\\\\")
                    .replace("'", "\\'")
                    .replace("\n", " ")
                runOnUiThread {
                    webView.evaluateJavascript("window.onAiReply('$safeReply')", null)
                }
            }.start()
        }
    }
}
