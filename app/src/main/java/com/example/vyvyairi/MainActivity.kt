package com.example.vyvyairi

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var webView: WebView
    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false

    private var modelPath: String? = null
    private var modelName: String? = null
    private var isModelLoaded: Boolean = false
    private var isBusy: Boolean = false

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

        WindowCompat.setDecorFitsSystemWindows(window, false)

        modelPath = prefs.getString("model_path", null)
        modelName = prefs.getString("model_name", null)

        tts = TextToSpeech(this, this)

        val rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#140a20"))
        }
        webView = WebView(this)
        rootContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(rootContainer)

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                    WindowInsetsCompat.Type.navigationBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            mediaPlaybackRequiresUserGesture = false
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                consoleMessage?.let {
                    Log.d("VyVyWeb", "${it.message()} (${it.sourceId()}:${it.lineNumber()})")
                }
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val savedPath = modelPath
                val savedName = modelName
                if (!savedPath.isNullOrBlank() && File(savedPath).exists() && !isModelLoaded) {
                    loadModelInBackground(savedPath, savedName ?: File(savedPath).name)
                }
            }
        }

        webView.addJavascriptInterface(LocalAiBridge(), "LocalAI")
        webView.loadUrl("file:///android_asset/index.html")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val engine = tts ?: return
            val viRes = engine.setLanguage(Locale("vi", "VN"))
            if (viRes == TextToSpeech.LANG_MISSING_DATA || viRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                val defRes = engine.setLanguage(Locale.getDefault())
                if (defRes == TextToSpeech.LANG_MISSING_DATA || defRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.language = Locale.US
                }
            }
            engine.setPitch(1.12f)
            engine.setSpeechRate(1.02f)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {}
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    Log.w("VyVyTts", "Utterance error: $utteranceId")
                }
            })
            ttsReady = true
        } else {
            Log.w("VyVyTts", "TTS init failed: $status")
        }
    }

    private fun handlePickedModel(uri: Uri) {
        if (isBusy) {
            notifyModelReady("Đang bận xử lý model, thử lại sau...", false)
            return
        }
        isBusy = true
        val displayName = queryFileName(uri) ?: "model.gguf"
        notifyModelReady("Đang chép $displayName...", false)

        Thread {
            try {
                val destFile = File(filesDir, displayName)
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buf = ByteArray(1024 * 256)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                        }
                        output.flush()
                    }
                } ?: throw IllegalStateException("Không mở được file đã chọn")

                modelPath = destFile.absolutePath
                modelName = displayName
                prefs.edit()
                    .putString("model_path", modelPath)
                    .putString("model_name", modelName)
                    .apply()

                runLoadModel(destFile.absolutePath, displayName)
            } catch (e: Throwable) {
                isBusy = false
                isModelLoaded = false
                notifyModelReady("Lỗi chép file: ${e.message ?: "unknown"}", false)
            }
        }.start()
    }

    private fun loadModelInBackground(path: String, displayName: String) {
        if (isBusy) return
        isBusy = true
        notifyModelReady("Đang nạp $displayName...", false)
        Thread {
            runLoadModel(path, displayName)
        }.start()
    }

    private fun runLoadModel(path: String, displayName: String) {
        val ok = try {
            LlamaBridge.nativeLoad(path)
        } catch (e: Throwable) {
            isModelLoaded = false
            isBusy = false
            sendReplyToWeb("[buồn] Lỗi nạp lõi: ${e.message ?: e::class.java.simpleName}")
            notifyModelReady("Lỗi nạp $displayName", false)
            return
        }
        isModelLoaded = ok
        isBusy = false
        notifyModelReady(if (ok) displayName else "Nạp thất bại: $displayName", ok)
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
        val quoted = JSONObject.quote(name)
        runOnUiThread {
            webView.evaluateJavascript("window.onModelReady($quoted, $ok)", null)
        }
    }

    private fun sendReplyToWeb(reply: String) {
        val quoted = JSONObject.quote(reply)
        runOnUiThread {
            webView.evaluateJavascript("window.onAiReply($quoted)", null)
        }
    }

    inner class LocalAiBridge {

        @JavascriptInterface
        fun speak(text: String) {
            val cleaned = text
                .replace(Regex("\\[[^\\]]*\\]"), " ")
                .replace(Regex("[\\r\\n]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(220)
            if (cleaned.isBlank()) return
            runOnUiThread {
                val engine = tts ?: return@runOnUiThread
                val uttId = "vyvy_utt_${System.currentTimeMillis()}"
                val r = engine.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, uttId)
                if (r == TextToSpeech.ERROR) {
                    Log.w("VyVyTts", "TTS speak error (ready=$ttsReady) for: $cleaned")
                }
            }
        }

        @JavascriptInterface
        fun stopSpeak() {
            runOnUiThread {
                tts?.stop()
            }
        }

        @JavascriptInterface
        fun pickModelFile() {
            if (isBusy) return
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
            val path = modelPath
            if (path.isNullOrBlank() || !File(path).exists()) {
                sendReplyToWeb("[buồn] Anh chọn file .gguf ở góc trên cho em trước nha.")
                return
            }

            if (!isModelLoaded) {
                sendReplyToWeb("[suy_nghĩ] Model chưa nạp xong hoặc bị lỗi nạp, anh thử chọn lại .gguf nha.")
                return
            }

            if (isBusy) {
                sendReplyToWeb("[suy_nghĩ] Em đang trả lời câu trước, anh đợi xíu nha.")
                return
            }

            isBusy = true
            Thread {
                val rawReply = try {
                    val prompt = buildString {
                        append("<|im_start|>system\n")
                        append(systemPrompt.trim())
                        append("<|im_end|>\n")
                        append("<|im_start|>user\n")
                        append(userText.trim())
                        append("<|im_end|>\n")
                        append("<|im_start|>assistant\n")
                    }
                    LlamaBridge.nativeGenerate(prompt, 48)
                } catch (e: Throwable) {
                    "[buồn] Lỗi lõi suy luận: ${e.message ?: e::class.java.simpleName}"
                } finally {
                    isBusy = false
                }

                sendReplyToWeb(rawReply)
            }.start()
        }
    }

    override fun onDestroy() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        }
        try {
            LlamaBridge.nativeRelease()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
