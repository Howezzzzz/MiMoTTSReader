package com.mimo.ttsreader

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.google.gson.Gson
import com.mimo.ttsreader.model.TtsModels
import com.mimo.ttsreader.model.VoiceConfig
import com.mimo.ttsreader.model.VoiceRegistry
import com.mimo.ttsreader.service.TtsService
import com.mimo.ttsreader.util.ConfigManager
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    companion object {
        private const val INDEX_URL = "file:///android_asset/web/index.html"
    }

    private var webView: WebView? = null

    private val voiceSamplePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                ConfigManager.saveVoiceSample(this@MainActivity, uri)
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, e.message ?: "选择音频样本失败", Toast.LENGTH_LONG).show()
                }
            }
            runOnUiThread { notifyVoiceSampleChanged() }
        }
    }

    private fun notifyVoiceSampleChanged() {
        val json = Gson().toJson(ConfigManager.getVoiceSampleInfo(this))
        webView?.evaluateJavascript(
            "if(typeof onVoiceSampleChanged==='function'){onVoiceSampleChanged($json);}",
            null
        )
    }

    private fun applyEinkSystemBars(enabled: Boolean) {
        val bg = if (enabled) android.graphics.Color.WHITE else ContextCompat.getColor(this, R.color.background)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = enabled
        controller.isAppearanceLightNavigationBars = enabled
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestPermissions()

        webView = createWebView()
        setContentView(webView)

        observeServiceState()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(this)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.allowFileAccess = true
        view.settings.allowContentAccess = true
        view.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        view.settings.mediaPlaybackRequiresUserGesture = false
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest): Boolean {
                // 只允许加载本地页面，防止外部网页拿到 Android JS 接口
                return !request.url.toString().startsWith("file:///android_asset/")
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val running = TtsService.isRunning.value
                view?.evaluateJavascript(
                    "if(typeof onServiceStateChanged==='function'){onServiceStateChanged($running);}",
                    null
                )
                refreshLogs()
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                // WebView 渲染进程被系统回收时重建，避免回到界面一片空白
                window.decorView.post {
                    if (view === webView) recreateWebView()
                }
                return true
            }
        }
        view.webChromeClient = WebChromeClient()
        view.addJavascriptInterface(WebAppInterface(), "Android")
        view.loadUrl(INDEX_URL)
        return view
    }

    private fun recreateWebView() {
        val old = webView
        webView = null
        old?.let { destroyWebView(it) }
        val fresh = createWebView()
        webView = fresh
        setContentView(fresh)
    }

    private fun destroyWebView(view: WebView) {
        try {
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.removeJavascriptInterface("Android")
            view.destroy()
        } catch (_: Exception) {
        }
    }

    private fun observeServiceState() {
        lifecycleScope.launch {
            TtsService.isRunning.collect { running ->
                webView?.post {
                    webView?.evaluateJavascript(
                        "if(typeof onServiceStateChanged==='function'){onServiceStateChanged($running);}",
                        null
                    )
                }
            }
        }

        lifecycleScope.launch {
            TtsService.logs.collect { logs ->
                webView?.post {
                    try {
                        val json = Gson().toJson(logs.take(50))
                        webView?.evaluateJavascript(
                            "if(typeof onLogsUpdate==='function'){onLogsUpdate($json);}",
                            null
                        )
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        webView?.post {
            val running = TtsService.isRunning.value
            webView?.evaluateJavascript(
                "if(typeof onServiceStateChanged==='function'){onServiceStateChanged($running);}",
                null
            )
            refreshLogs()
        }
    }

    private fun refreshLogs() {
        try {
            val json = Gson().toJson(TtsService.logs.value.take(50))
            webView?.evaluateJavascript(
                "if(typeof onLogsUpdate==='function'){onLogsUpdate($json);}",
                null
            )
        } catch (_: Exception) {
        }
    }

    private fun notifyTestError(message: String) {
        runOnUiThread {
            webView?.evaluateJavascript(
                "if(typeof onTestError==='function'){onTestError(${Gson().toJson(message)});}",
                null
            )
        }
    }

    override fun onDestroy() {
        webView?.let { destroyWebView(it) }
        webView = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (webView?.canGoBack() == true) {
            webView?.goBack()
        } else {
            super.onBackPressed()
        }
    }

    private fun requestPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }
    }

    inner class WebAppInterface {

        @JavascriptInterface
        fun getConfig(): String {
            val config = ConfigManager.getConfig(this@MainActivity)
            return Gson().toJson(config)
        }

        @JavascriptInterface
        fun saveConfig(json: String): Boolean {
            return try {
                val config = Gson().fromJson(json, VoiceConfig::class.java)
                ConfigManager.saveConfig(this@MainActivity, config)
                true
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Save failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
                false
            }
        }

        @JavascriptInterface
        fun clearLogs() {
            TtsService.clearLogs()
        }

        @JavascriptInterface
        fun setEinkMode(enabled: Boolean) {
            runOnUiThread { applyEinkSystemBars(enabled) }
        }

        @JavascriptInterface
        fun getVoiceSampleInfo(): String {
            return Gson().toJson(ConfigManager.getVoiceSampleInfo(this@MainActivity))
        }

        @JavascriptInterface
        fun pickVoiceSample() {
            runOnUiThread {
                voiceSamplePicker.launch(
                    arrayOf("audio/mpeg", "audio/mp3", "audio/wav", "audio/x-wav", "audio/*")
                )
            }
        }

        @JavascriptInterface
        fun clearVoiceSample(): String {
            ConfigManager.clearVoiceSample(this@MainActivity)
            return Gson().toJson(ConfigManager.getVoiceSampleInfo(this@MainActivity))
        }

        @JavascriptInterface
        fun startService() {
            val intent = Intent(this@MainActivity, TtsService::class.java).apply {
                action = TtsService.ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }

        @JavascriptInterface
        fun stopService() {
            val intent = Intent(this@MainActivity, TtsService::class.java).apply {
                action = TtsService.ACTION_STOP
            }
            startService(intent)
        }

        @JavascriptInterface
        fun restartService() {
            val intent = Intent(this@MainActivity, TtsService::class.java).apply {
                action = TtsService.ACTION_RESTART
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }

        @JavascriptInterface
        fun isServiceRunning(): Boolean {
            return TtsService.isRunning.value
        }

        @JavascriptInterface
        fun getVoices(): String {
            return Gson().toJson(VoiceRegistry.PRESET_VOICES)
        }

        @JavascriptInterface
        fun getDialects(): String {
            return Gson().toJson(VoiceRegistry.DIALECT_STYLES.keys.filter { it.isNotEmpty() }
                .plus("")
                .toList())
        }

        @JavascriptInterface
        fun getLegadoRule(): String {
            val config = ConfigManager.getConfig(this@MainActivity)
            val port = config.serverPort
            val rule = hashMapOf<String, Any>(
                "concurrentRate" to "5",
                "contentType" to "audio/wav",
                "enabledCookieJar" to false,
                "header" to "",
                "id" to System.currentTimeMillis(),
                "jsLib" to "",
                "lastUpdateTime" to System.currentTimeMillis(),
                "loginCheckJs" to "",
                "loginUi" to "",
                "loginUrl" to "",
                "name" to "MiMo TTS",
                "url" to "http://localhost:$port/api/reader/tts/stream?text={{java.encodeURI(speakText)}}&speed={{speakSpeed}}"
            )
            return Gson().toJson(rule)
        }

        @JavascriptInterface
        fun importToLegado() {
            val ruleJson = getLegadoRule()
            try {
                val intent = Intent().apply {
                    action = Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, ruleJson)
                }
                runOnUiThread {
                    startActivity(Intent.createChooser(intent, "Import to Legado Reader"))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun testTts(text: String, configJson: String) {
            if (!TtsService.isRunning.value) {
                notifyTestError("服务未启动，请先启动服务")
                return
            }

            val config = try {
                Gson().fromJson(configJson, VoiceConfig::class.java)
            } catch (_: Exception) {
                null
            } ?: ConfigManager.getConfig(this@MainActivity)
            if (config.mimoApiKey.isBlank()) {
                notifyTestError("请先配置 API Key")
                return
            }

            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val client = com.mimo.ttsreader.api.MiMoTtsClient()
                    val audioData = client.synthesize(
                        apiKey = config.mimoApiKey,
                        text = text,
                        voice = config.voice,
                        model = config.model,
                        userMessage = config.userMessage,
                        dialect = config.dialect,
                        styleTag = config.styleTag,
                        speed = 5,
                        apiUrl = config.apiUrl,
                        stream = config.stream,
                        optimizeTextPreview = config.optimizeTextPreview,
                        singingMode = config.singingMode,
                        voiceSample = if (config.model == TtsModels.VOICE_CLONE) {
                            ConfigManager.loadVoiceSample(this@MainActivity)
                        } else {
                            null
                        }
                    )
                    val wavData = com.mimo.ttsreader.util.AudioUtils.validateAndFixWav(audioData)

                    cacheDir.listFiles { f -> f.name.startsWith("tts_test_") }?.forEach { it.delete() }
                    val file = java.io.File.createTempFile("tts_test_", ".wav", cacheDir)
                    file.writeBytes(wavData)

                    runOnUiThread {
                        webView?.evaluateJavascript(
                            "if(typeof onTestResult==='function'){onTestResult(${Gson().toJson("file://${file.absolutePath}")});}",
                            null
                        )
                    }
                } catch (e: Exception) {
                    notifyTestError(e.message ?: "未知错误")
                }
            }
        }

        @JavascriptInterface
        fun requestBatteryOptimization() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val intent = Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${packageName}")
                )
                runOnUiThread { startActivity(intent) }
            }
        }

        @JavascriptInterface
        fun getLogs(): String {
            return Gson().toJson(TtsService.logs.value.take(50))
        }

        @JavascriptInterface
        fun showToast(message: String) {
            runOnUiThread {
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun getServerUrl(): String {
            val config = ConfigManager.getConfig(this@MainActivity)
            return "http://localhost:${config.serverPort}"
        }
    }
}
