package com.mimo.ttsreader.model

data class VoiceSample(
    val bytes: ByteArray,
    val mime: String,
    val name: String = ""
)

data class VoiceSampleInfo(
    val name: String,
    val sizeBytes: Long,
    val mime: String
)

object VoiceSampleRules {
    // Base64 后约 10MB（10,000,000 字符）
    const val MAX_RAW_BYTES = 7_500_000

    fun normalizeMime(mime: String?, fileName: String?): String? {
        when (mime?.substringBefore(';')?.trim()?.lowercase()) {
            "audio/mpeg", "audio/mp3" -> return "audio/mpeg"
            "audio/wav", "audio/x-wav", "audio/wave" -> return "audio/wav"
        }
        return when (fileName?.substringAfterLast('.', "")?.lowercase()) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            else -> null
        }
    }

    fun validateSize(byteCount: Int) {
        require(byteCount > 0) { "音频样本为空" }
        require(byteCount <= MAX_RAW_BYTES) { "音频样本过大：Base64 编码后需不超过 10MB（原文件约不超过 7.5MB）" }
    }

    fun buildDataUri(encodedBase64: String, mime: String): String = "data:$mime;base64,$encodedBase64"

    fun encodeDataUri(bytes: ByteArray, mime: String): String {
        validateSize(bytes.size)
        return buildDataUri(android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP), mime)
    }
}
