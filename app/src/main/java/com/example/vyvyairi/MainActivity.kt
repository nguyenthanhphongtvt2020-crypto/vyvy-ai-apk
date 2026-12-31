package com.example.vyvyairi

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var modelPath: String? = null
    private var modelName: String? = null
    private var isModelLoaded: Boolean = false

    private val prefs by lazy {
        getSharedPreferences("vyvy_prefs", Context.MODE_PRIVATE)
    }

    private val pickModelLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri: Uri = result.data?.data ?: return@registerForActivityResult
        handlePickedModel(uri)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        modelPath = prefs.getString("model_path", null)
        modelName = prefs.getString("model_name", null)

        webView = WebView(this)
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            mediaPlaybackRequiresUserGesture = false
        }

        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val savedPath = modelPath
                val savedName = modelName
                if (!savedPath.isNullOrBlank() && File(savedPath).exists()) {
                    loadModelInBackground(savedPath, savedName ?: File(savedPath).name)
                }
            }
        }

        webView.addJavascriptInterface(LocalAiBridge(), "LocalAI")
        webView.loadUrl("file:///android_asset/index.html")
    }

    private fun handlePickedModel(uri: Uri) {
        val displayName = queryFileName(uri) ?: "model.gguf"
        notifyModelReady("Đang chép $displayName...", false)

        Thread {
            try {
                val destFile = File(filesDir, displayName)
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalStateException("Không mở được file đã chọn")

                modelPath = destFile.absolutePath
                modelName = displayName
                prefs.edit()
                    .putString("model_path", modelPath)
                    .putString("model_name", modelName)
                    .apply()

                loadModelInBackground(destFile.absolutePath, displayName)
            } catch (e: Throwable) {
                isModelLoaded = false
                notifyModelReady("Lỗi chép file: ${e.message ?: "unknown"}", false)
            }
        }.start()
    }

    private fun loadModelInBackground(path: String, displayName: String) {
        notifyModelReady("Đang nạp $displayName...", false)
        Thread {
            val ok = try {
                LlamaBridge.nativeLoad(path)
            } catch (e: Throwable) {
                isModelLoaded = false
                sendReplyToWeb("[buồn] Lỗi nạp lõi: ${e.message ?: e::class.java.simpleName}")
                false
            }
            isModelLoaded = ok
            notifyModelReady(displayName, ok)
        }.start()
    }

    private fun queryFileName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun notifyModelReady(name: String, ok: Boolean) {
        val safeName = escapeJs(name)
        runOnUiThread {
            webView.evaluateJavascript("window.onModelReady('$safeName', $ok)", null)
        }
    }

    private fun sendReplyToWeb(reply: String) {
        val safeReply = escapeJs(reply)
        runOnUiThread {
            webView.evaluateJavascript("window.onAiReply('$safeReply')", null)
        }
    }

    private fun escapeJs(text: String): String {
        return text
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\r", "")
            .replace("\n", "\\n")
    }

    inner class LocalAiBridge {

        @JavascriptInterface
        fun pickModelFile() {
            runOnUiThread {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                pickModelLauncher.launch(intent)
            }
        }

        @JavascriptInterface
        fun generateReply(systemPrompt: String, userText: String) {
            if (modelPath.isNullOrBlank() || !File(modelPath!!).exists()) {
                sendReplyToWeb("[buồn] Anh chọn file .gguf ở góc trên cho em trước nha.")
                return
            }

            if (!isModelLoaded) {
                sendReplyToWeb("[suy_nghĩ] Model đang được nạp vào RAM hoặc nạp chưa thành công, anh đợi xíu rồi thử lại nha.")
                return
            }

            Thread {
                val prompt = buildString {
                    append("<|im_start|>system\n")
                    append(systemPrompt.trim())
                    append("<|im_end|>\n")
                    append("<|im_start|>user\n")
                    append(userText.trim())
                    append("<|im_end|>\n")
                    append("<|im_start|>assistant\n")
                }

                val rawReply = try {
                    LlamaBridge.nativeGenerate(prompt, 160)
                } catch (e: Throwable) {
                    "[buồn] Lỗi lõi suy luận: ${e.message ?: e::class.java.simpleName}"
                }

                sendReplyToWeb(rawReply)
            }.start()
        }
    }

    override fun onDestroy() {
        try {
            LlamaBridge.nativeRelease()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
