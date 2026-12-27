package com.mimo.ttsreader.server

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.mimo.ttsreader.api.MiMoTtsClient
import com.mimo.ttsreader.model.TtsModels
import com.mimo.ttsreader.model.VoiceConfig
import com.mimo.ttsreader.model.VoiceRegistry
import com.mimo.ttsreader.util.AudioUtils
import com.mimo.ttsreader.util.ConfigManager
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.net.URLDecoder

class TtsServer(
    private val context: Context,
    private val configProvider: () -> VoiceConfig,
    port: Int
) : NanoHTTPD("127.0.0.1", port) {

    companion object {
        private const val TAG = "TtsServer"

        // Legado 的 speakSpeed 为 5-50（默认 10），映射到本应用 1-9 档位
        internal fun legadoSpeedToInternal(raw: Double?): Int = when {
            raw == null -> 5
            raw <= 7 -> 2
            raw <= 9 -> 4
            raw <= 14 -> 5
            raw <= 22 -> 8
            else -> 10
        }

        internal fun parseAllParams(session: IHTTPSession): Map<String, String> {
            var postData = ""
            if (session.method == Method.POST) {
                try {
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    postData = files["postData"] ?: ""
                } catch (_: Exception) {
                }
            }

            // NanoHTTPD 会把 application/x-www-form-urlencoded 的 POST body 合并进 session.parms，
            // 所以必须在 parseBody 之后再读取 parms
            val result = mutableMapOf<String, String>()
            session.parms?.forEach { (key, value) ->
                if (value != null) {
                    result[key] = value
                }
            }

            if (postData.isNotBlank()) {
                parseUrlEncodedParams(postData, result)
            }
            return result
        }

        internal fun parseUrlEncodedParams(body: String, result: MutableMap<String, String>) {
            body.split("&").forEach { pair ->
                val parts = pair.split("=", limit = 2)
                if (parts.size == 2) {
                    try {
                        val key = URLDecoder.decode(parts[0], "UTF-8")
                        val value = URLDecoder.decode(parts[1], "UTF-8")
                        result[key] = value
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private val ttsClient = MiMoTtsClient()
    private val gson = Gson()

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri ?: "/"
        val method = session.method

        Log.d(TAG, "Request: $method $uri")

        val response = try {
            when {
                uri == "/" && method == Method.GET -> serveIndex()
                uri == "/tts" -> handleTtsRequest(session)
                uri == "/api/reader/tts/stream" -> handleReaderTtsStream(session)
                uri == "/api/status" && method == Method.GET -> serveStatus()
                uri == "/api/config" && method == Method.GET -> serveConfig()
                uri == "/api/voices" && method == Method.GET -> serveVoices()
                uri == "/api/legado/rule" && method == Method.GET -> serveLegadoRule()
                uri == "/api/test" -> handleTestTts(session)
                uri.startsWith("/web/") -> serveStaticFile(uri)
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not Found")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error handling request: $uri", e)
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                MIME_PLAINTEXT,
                "Internal Server Error: ${e.message}"
            )
        }

        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        response.addHeader("Access-Control-Allow-Headers", "Content-Type")
        return response
    }

    private suspend fun synthesize(config: VoiceConfig, text: String, speed: Int): ByteArray {
        val voiceSample = if (config.model == TtsModels.VOICE_CLONE) {
            ConfigManager.loadVoiceSample(context)
        } else {
            null
        }
        return ttsClient.synthesize(
            apiKey = config.mimoApiKey,
            text = text,
            voice = config.voice,
            model = config.model,
            userMessage = config.userMessage,
            dialect = config.dialect,
            styleTag = config.styleTag,
            speed = speed,
            apiUrl = config.apiUrl,
            stream = config.stream,
            optimizeTextPreview = config.optimizeTextPreview,
            singingMode = config.singingMode,
            voiceSample = voiceSample
        )
    }

    private fun handleReaderTtsStream(session: IHTTPSession): Response {
        val config = configProvider()

        if (config.mimoApiKey.isBlank()) {
            return newFixedLengthResponse(
                Response.Status.FORBIDDEN,
                MIME_PLAINTEXT,
                "API Key not configured"
            )
        }

        val params = parseAllParams(session)
        val text = params["text"] ?: params["speakText"] ?: ""
        val speed = legadoSpeedToInternal((params["speed"] ?: params["speakSpeed"])?.toDoubleOrNull())

        if (text.isBlank()) {
            return newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                MIME_PLAINTEXT,
                "Text parameter is required"
            )
        }

        Log.i(TAG, "Reader TTS: text='${text.take(50)}...', speed=$speed, voice=${config.voice}")

        return try {
            val audioData = runBlocking { synthesize(config, text, speed) }

            val wavData = AudioUtils.validateAndFixWav(audioData)

            Log.i(TAG, "Reader TTS success: ${wavData.size} bytes")

            newFixedLengthResponse(
                Response.Status.OK,
                "audio/wav",
                ByteArrayInputStream(wavData),
                wavData.size.toLong()
            )
        } catch (e: Exception) {
            Log.e(TAG, "Reader TTS failed", e)
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                MIME_PLAINTEXT,
                "TTS Error: ${e.message}"
            )
        }
    }

    private fun handleTtsRequest(session: IHTTPSession): Response {
        val config = configProvider()

        if (config.mimoApiKey.isBlank()) {
            return newFixedLengthResponse(
                Response.Status.FORBIDDEN,
                MIME_PLAINTEXT,
                "API Key not configured"
            )
        }

        val params = parseAllParams(session)
        val text = params["tex"] ?: params["text"] ?: params["speakText"] ?: ""
        val speedStr = params["spd"] ?: params["speed"] ?: params["speakSpeed"] ?: "5"
        val speed = speedStr.toDoubleOrNull()?.toInt() ?: 5

        if (text.isBlank()) {
            return newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                MIME_PLAINTEXT,
                "Text parameter is required (tex/text/speakText)"
            )
        }

        Log.i(TAG, "TTS request: text='${text.take(50)}...', speed=$speed, voice=${config.voice}")

        return try {
            val audioData = runBlocking { synthesize(config, text, speed) }

            val wavData = AudioUtils.validateAndFixWav(audioData)

            Log.i(TAG, "TTS success: ${wavData.size} bytes")

            newFixedLengthResponse(
                Response.Status.OK,
                "audio/wav",
                ByteArrayInputStream(wavData),
                wavData.size.toLong()
            )
        } catch (e: Exception) {
            Log.e(TAG, "TTS synthesis failed", e)
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                MIME_PLAINTEXT,
                "TTS Error: ${e.message}"
            )
        }
    }

    private fun handleTestTts(session: IHTTPSession): Response {
        val config = configProvider()
        if (config.mimoApiKey.isBlank()) {
            return newFixedLengthResponse(Response.Status.FORBIDDEN, "application/json", """{"error":"API Key not configured"}""")
        }

        val testText = when (session.method) {
            Method.GET -> {
                val params = parseQueryParams(session)
                params["text"] ?: "你好，这是一个测试语音。"
            }
            Method.POST -> {
                val files = HashMap<String, String>()
                session.parseBody(files)
                val body = files["postData"] ?: ""
                try {
                    val obj = JsonParser.parseString(body).asJsonObject
                    obj.get("text")?.asString ?: "你好，这是一个测试语音。"
                } catch (_: Exception) {
                    "你好，这是一个测试语音。"
                }
            }
            else -> "你好，这是一个测试语音。"
        }

        return try {
            val audioData = runBlocking { synthesize(config, testText, 5) }
            val wavData = AudioUtils.validateAndFixWav(audioData)
            newFixedLengthResponse(
                Response.Status.OK,
                "audio/wav",
                ByteArrayInputStream(wavData),
                wavData.size.toLong()
            )
        } catch (e: Exception) {
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", gson.toJson(mapOf("error" to (e.message ?: "Unknown error"))))
        }
    }

    private fun serveStatus(): Response {
        val config = configProvider()
        val status = mapOf(
            "running" to true,
            "port" to config.serverPort,
            "voice" to config.voice,
            "model" to config.model
        )
        return newFixedLengthResponse(Response.Status.OK, "application/json", gson.toJson(status))
    }

    private fun serveConfig(): Response {
        val config = configProvider()
        // 不向 HTTP 接口暴露 API Key（UI 走 JavascriptInterface）
        val json = gson.toJson(config.copy(mimoApiKey = ""))
        return newFixedLengthResponse(Response.Status.OK, "application/json", json)
    }

    private fun serveVoices(): Response {
        val voices = VoiceRegistry.PRESET_VOICES
        val json = gson.toJson(voices)
        return newFixedLengthResponse(Response.Status.OK, "application/json", json)
    }

    private fun serveLegadoRule(): Response {
        val config = configProvider()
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
        val json = gson.toJson(rule)
        return newFixedLengthResponse(Response.Status.OK, "application/json", json)
    }

    private fun serveIndex(): Response {
        return newFixedLengthResponse(Response.Status.OK, "text/html", """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>MiMo TTS Reader</title></head>
            <body><h1>MiMo TTS Reader Service</h1><p>Service is running.</p>
            <p><a href="/web/index.html">Open Settings UI</a></p></body></html>
        """.trimIndent())
    }

    private fun serveStaticFile(uri: String): Response {
        val assetPath = uri.removePrefix("/web/")
        if (assetPath.isBlank() || assetPath == "/") {
            return serveStaticAsset("web/index.html", "text/html")
        }

        val mimeType = when {
            assetPath.endsWith(".html") -> "text/html"
            assetPath.endsWith(".css") -> "text/css"
            assetPath.endsWith(".js") -> "application/javascript"
            assetPath.endsWith(".json") -> "application/json"
            assetPath.endsWith(".png") -> "image/png"
            assetPath.endsWith(".svg") -> "image/svg+xml"
            else -> "application/octet-stream"
        }

        return serveStaticAsset("web/$assetPath", mimeType)
    }

    private fun serveStaticAsset(assetPath: String, mimeType: String): Response {
        return try {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            newFixedLengthResponse(Response.Status.OK, mimeType, ByteArrayInputStream(bytes), bytes.size.toLong())
        } catch (e: Exception) {
            Log.w(TAG, "Static file not found: $assetPath")
            newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "File not found: $assetPath")
        }
    }

    private fun parseQueryParams(session: IHTTPSession): Map<String, String> {
        val result = mutableMapOf<String, String>()
        session.parms?.forEach { (key, value) ->
            if (value != null) {
                result[key] = value
            }
        }
        return result
    }
}
