package com.mimo.ttsreader.api

import android.util.Base64
import com.google.gson.Gson
import com.mimo.ttsreader.model.*
import com.mimo.ttsreader.util.AudioUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

class MiMoTtsClient {

    companion object {
        internal fun resolveApiUrl(configured: String?): String =
            configured?.trim()?.takeIf { it.isNotEmpty() } ?: VoiceConfig.DEFAULT_API_URL

        internal fun encodeVoiceCloneSample(sample: VoiceSample?): String? =
            sample?.let { VoiceSampleRules.encodeDataUri(it.bytes, it.mime) }

        internal fun buildAssistantContent(
            text: String,
            dialect: String,
            styleTag: String,
            singingMode: Boolean
        ): String {
            val tags = mutableListOf<String>()
            if (singingMode) tags.add("唱歌")
            if (dialect.isNotBlank()) {
                val dialectTag = VoiceRegistry.getDialectTag(dialect).trim('(', ')')
                if (dialectTag.isNotEmpty()) tags.add(dialectTag)
            }
            if (styleTag.isNotBlank()) tags.add(styleTag.trim())
            return if (tags.isEmpty()) text else "(${tags.joinToString(" ")})$text"
        }

        internal fun buildRequest(
            text: String,
            voice: String,
            model: String,
            userMessage: String,
            dialect: String,
            styleTag: String,
            speed: Int,
            stream: Boolean,
            optimizeTextPreview: Boolean,
            singingMode: Boolean,
            voiceCloneDataUri: String?
        ): MiMoTtsRequest {
            val isVoiceDesign = model == TtsModels.VOICE_DESIGN
            val isVoiceClone = model == TtsModels.VOICE_CLONE
            if (singingMode && model != TtsModels.PRESET) {
                throw IllegalArgumentException("唱歌模式仅支持 ${TtsModels.PRESET} 模型")
            }
            val voiceId: String? = when {
                isVoiceDesign -> null
                isVoiceClone -> voiceCloneDataUri?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("音色复刻模型需要音频样本，请先在设置中选择 mp3/wav 文件")
                else -> VoiceRegistry.getVoiceId(voice)
            }
            val designPrompt = if (isVoiceDesign && userMessage.isBlank()) "自然、清晰、温柔的标准普通话女声" else userMessage
            val userContent = buildUserContent(designPrompt, buildSpeedInstruction(speed), dialect)
            val assistantContent = buildAssistantContent(text, dialect, styleTag, singingMode)
            return MiMoTtsRequest(
                model = model,
                messages = listOf(
                    Message(role = "user", content = userContent),
                    Message(role = "assistant", content = assistantContent)
                ),
                audio = AudioConfig(
                    format = if (stream) "pcm16" else "wav",
                    voice = voiceId,
                    optimizeTextPreview = if (isVoiceDesign && optimizeTextPreview) true else null
                ),
                stream = stream
            )
        }

        internal fun parseSseAudioData(lines: Sequence<String>): List<String> {
            val result = mutableListOf<String>()
            val parser = Gson()
            for (line in lines) {
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") break
                if (data.isEmpty()) continue
                try {
                    val chunk = parser.fromJson(data, MiMoStreamChunk::class.java)
                    val audioData = chunk.choices.firstOrNull()?.delta?.audio?.data
                    if (audioData != null) result.add(audioData)
                } catch (_: Exception) {
                }
            }
            return result
        }

        internal fun streamChunksToWav(audioChunks: List<String>, decode: (String) -> ByteArray): ByteArray {
            val pcmBuffer = ByteArrayOutputStream()
            for (encoded in audioChunks) {
                val pcm = decode(encoded)
                if (pcm.isNotEmpty()) pcmBuffer.write(pcm)
            }
            if (pcmBuffer.size() == 0) {
                throw RuntimeException("No audio data in response")
            }
            return AudioUtils.pcm16ToWav(pcmBuffer.toByteArray(), 24000, 1, 16)
        }

        private fun buildSpeedInstruction(speed: Int): String {
            return when {
                speed <= 2 -> "语速很慢，每个字都慢慢说"
                speed <= 4 -> "语速偏慢，从容不迫"
                speed <= 6 -> "正常语速，自然流畅"
                speed <= 8 -> "语速偏快，节奏明快"
                else -> "语速很快，快速朗读"
            }
        }

        private fun buildUserContent(userMessage: String, speedInstruction: String, dialect: String): String {
            val parts = mutableListOf<String>()
            if (userMessage.isNotBlank()) {
                parts.add(userMessage)
            }
            parts.add(speedInstruction)
            return parts.joinToString("。")
        }
    }

    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun synthesize(
        apiKey: String,
        text: String,
        voice: String = "冰糖",
        model: String = TtsModels.PRESET,
        userMessage: String = "",
        dialect: String = "",
        styleTag: String = "",
        speed: Int = 5,
        apiUrl: String? = null,
        stream: Boolean = false,
        optimizeTextPreview: Boolean = false,
        singingMode: Boolean = false,
        voiceSample: VoiceSample? = null
    ): ByteArray = withContext(Dispatchers.IO) {
        val voiceCloneDataUri = if (model == TtsModels.VOICE_CLONE) encodeVoiceCloneSample(voiceSample) else null
        val request = buildRequest(
            text = text,
            voice = voice,
            model = model,
            userMessage = userMessage,
            dialect = dialect,
            styleTag = styleTag,
            speed = speed,
            stream = stream,
            optimizeTextPreview = optimizeTextPreview,
            singingMode = singingMode,
            voiceCloneDataUri = voiceCloneDataUri
        )

        val json = gson.toJson(request)
        val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())
        val httpRequest = Request.Builder()
            .url(resolveApiUrl(apiUrl))
            .addHeader("api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(body)
            .build()

        client.newCall(httpRequest).execute().use { response ->
            if (!response.isSuccessful) {
                val errorBody = response.body?.string() ?: "Unknown error"
                throw RuntimeException("MiMo API error ${response.code}: $errorBody")
            }

            if (!stream) {
                val responseBody = response.body?.string()
                    ?: throw RuntimeException("Empty response body")
                val ttsResponse = gson.fromJson(responseBody, MiMoTtsResponse::class.java)
                val audioData = ttsResponse.choices.firstOrNull()
                    ?.message?.audio?.data
                    ?: throw RuntimeException("No audio data in response")
                return@use Base64.decode(audioData, Base64.DEFAULT)
            }

            val source = response.body?.source()
                ?: throw RuntimeException("Empty response body")
            val audioChunks = parseSseAudioData(generateSequence { source.readUtf8Line() })
            streamChunksToWav(audioChunks) { Base64.decode(it, Base64.DEFAULT) }
        }
    }
}
