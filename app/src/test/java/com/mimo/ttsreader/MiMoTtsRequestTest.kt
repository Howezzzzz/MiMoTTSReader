package com.mimo.ttsreader

import com.mimo.ttsreader.api.MiMoTtsClient
import com.mimo.ttsreader.model.AudioConfig
import com.mimo.ttsreader.model.TtsModels
import com.mimo.ttsreader.model.VoiceSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MiMoTtsRequestTest {

    private fun req(
        text: String = "你好",
        voice: String = "冰糖",
        model: String = TtsModels.PRESET,
        userMessage: String = "",
        dialect: String = "",
        styleTag: String = "",
        speed: Int = 5,
        stream: Boolean = false,
        optimizeTextPreview: Boolean = false,
        singingMode: Boolean = false,
        voiceCloneDataUri: String? = null
    ) = MiMoTtsClient.buildRequest(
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

    @Test
    fun presetRequestKeepsPresetVoiceAndWav() {
        val request = req()
        assertEquals("mimo-v2.5-tts", request.model)
        assertEquals(AudioConfig("wav", "冰糖", null), request.audio)
        assertFalse(request.stream)
        assertEquals("你好", request.messages[1].content)
        assertEquals("正常语速，自然流畅", request.messages[0].content)
    }

    @Test
    fun presetIgnoresOptimizePreviewFlag() {
        val request = req(optimizeTextPreview = true)
        assertNull(request.audio.optimizeTextPreview)
    }

    @Test
    fun voiceDesignOmitsVoiceAndAddsPreviewOnlyWhenEnabled() {
        val enabled = req(model = TtsModels.VOICE_DESIGN, userMessage = "年轻男声", optimizeTextPreview = true)
        assertNull(enabled.audio.voice)
        assertEquals(true, enabled.audio.optimizeTextPreview)
        assertEquals("年轻男声。正常语速，自然流畅", enabled.messages[0].content)

        val disabled = req(model = TtsModels.VOICE_DESIGN, userMessage = "年轻男声", optimizeTextPreview = false)
        assertNull(disabled.audio.optimizeTextPreview)
    }

    @Test
    fun voiceDesignBlankPromptUsesDefaultDescription() {
        val request = req(model = TtsModels.VOICE_DESIGN, userMessage = "")
        assertTrue(request.messages[0].content.startsWith("自然、清晰、温柔的标准普通话女声"))
    }

    @Test
    fun voiceCloneUsesDataUriAndRejectsMissingSample() {
        val uri = "data:audio/wav;base64,QUJD"
        val request = req(model = TtsModels.VOICE_CLONE, voiceCloneDataUri = uri)
        assertEquals(uri, request.audio.voice)
        assertThrows(IllegalArgumentException::class.java) {
            req(model = TtsModels.VOICE_CLONE, voiceCloneDataUri = null)
        }
    }

    @Test
    fun singingModeMergesTagsInOrderForPreset() {
        val request = req(dialect = "东北话", styleTag = "开心 温柔", singingMode = true)
        assertEquals("(唱歌 东北话 开心 温柔)你好", request.messages[1].content)
    }

    @Test
    fun singingModeRejectedForNonPresetModels() {
        assertThrows(IllegalArgumentException::class.java) {
            req(model = TtsModels.VOICE_DESIGN, singingMode = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            req(model = TtsModels.VOICE_CLONE, singingMode = true, voiceCloneDataUri = "data:audio/wav;base64,QUJD")
        }
    }

    @Test
    fun streamUsesPcm16AndStreamFlag() {
        val request = req(stream = true)
        assertEquals("pcm16", request.audio.format)
        assertTrue(request.stream)
        assertEquals("冰糖", request.audio.voice)
    }

    @Test
    fun encodeVoiceCloneSampleRejectsNullOrEmpty() {
        assertNull(MiMoTtsClient.encodeVoiceCloneSample(null))
        assertThrows(IllegalArgumentException::class.java) {
            MiMoTtsClient.encodeVoiceCloneSample(VoiceSample(ByteArray(0), "audio/wav"))
        }
    }
}
