package com.mimo.ttsreader.util

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import com.google.gson.Gson
import com.mimo.ttsreader.model.VoiceConfig
import com.mimo.ttsreader.model.VoiceSample
import com.mimo.ttsreader.model.VoiceSampleInfo
import com.mimo.ttsreader.model.VoiceSampleRules
import java.io.ByteArrayOutputStream
import java.io.File

object ConfigManager {

    private const val PREFS_NAME = "mimo_tts_reader_prefs"
    private const val KEY_VOICE_CONFIG = "voice_config"
    private const val KEY_VOICE_SAMPLE_PATH = "voice_sample_path"
    private const val KEY_VOICE_SAMPLE_NAME = "voice_sample_name"
    private const val KEY_VOICE_SAMPLE_MIME = "voice_sample_mime"

    private val gson = Gson()

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun getConfig(context: Context): VoiceConfig {
        val json = getPrefs(context).getString(KEY_VOICE_CONFIG, null)
        return if (json != null) {
            try {
                gson.fromJson(json, VoiceConfig::class.java)
            } catch (_: Exception) {
                VoiceConfig()
            }
        } else {
            VoiceConfig()
        }
    }

    fun saveConfig(context: Context, config: VoiceConfig) {
        val json = gson.toJson(config)
        getPrefs(context).edit().putString(KEY_VOICE_CONFIG, json).apply()
    }

    fun getApiKey(context: Context): String {
        return getConfig(context).mimoApiKey
    }

    fun getServerPort(context: Context): Int {
        return getConfig(context).serverPort
    }

    fun getVoiceSampleInfo(context: Context): VoiceSampleInfo? {
        val prefs = getPrefs(context)
        val path = prefs.getString(KEY_VOICE_SAMPLE_PATH, null) ?: return null
        val file = File(path)
        if (!file.exists() || file.length() <= 0) return null
        val name = prefs.getString(KEY_VOICE_SAMPLE_NAME, null) ?: file.name
        val mime = prefs.getString(KEY_VOICE_SAMPLE_MIME, null) ?: return null
        return VoiceSampleInfo(name, file.length(), mime)
    }

    fun loadVoiceSample(context: Context): VoiceSample? {
        val info = getVoiceSampleInfo(context) ?: return null
        val path = getPrefs(context).getString(KEY_VOICE_SAMPLE_PATH, null) ?: return null
        val bytes = try {
            File(path).readBytes()
        } catch (_: Exception) {
            return null
        }
        if (bytes.isEmpty()) return null
        return VoiceSample(bytes, info.mime, info.name)
    }

    fun saveVoiceSample(context: Context, uri: Uri): VoiceSampleInfo {
        val resolver = context.contentResolver
        var displayName = uri.lastPathSegment ?: "voice_sample"
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        cursor.getString(index)?.let { displayName = it }
                    }
                }
            }
        } catch (_: Exception) {
        }
        val mime = VoiceSampleRules.normalizeMime(resolver.getType(uri), displayName)
            ?: throw IllegalArgumentException("仅支持 mp3 或 wav 音频文件")

        val bufferOut = ByteArrayOutputStream()
        resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                if (bufferOut.size() + read > VoiceSampleRules.MAX_RAW_BYTES) {
                    throw IllegalArgumentException("音频样本过大：Base64 编码后需不超过 10MB（原文件约不超过 7.5MB）")
                }
                bufferOut.write(buffer, 0, read)
            }
        } ?: throw IllegalArgumentException("无法读取所选文件")

        val data = bufferOut.toByteArray()
        VoiceSampleRules.validateSize(data.size)

        val ext = if (mime == "audio/wav") "wav" else "mp3"
        clearVoiceSample(context)
        val target = File(context.filesDir, "voice_clone_sample.$ext")
        target.writeBytes(data)
        getPrefs(context).edit()
            .putString(KEY_VOICE_SAMPLE_PATH, target.absolutePath)
            .putString(KEY_VOICE_SAMPLE_NAME, displayName)
            .putString(KEY_VOICE_SAMPLE_MIME, mime)
            .apply()
        return VoiceSampleInfo(displayName, data.size.toLong(), mime)
    }

    fun clearVoiceSample(context: Context) {
        context.filesDir.listFiles { file -> file.name.startsWith("voice_clone_sample.") }?.forEach { it.delete() }
        getPrefs(context).edit()
            .remove(KEY_VOICE_SAMPLE_PATH)
            .remove(KEY_VOICE_SAMPLE_NAME)
            .remove(KEY_VOICE_SAMPLE_MIME)
            .apply()
    }
}
