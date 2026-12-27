package com.mimo.ttsreader

import com.google.gson.Gson
import com.mimo.ttsreader.model.AudioConfig
import com.mimo.ttsreader.model.VoiceConfig
import com.mimo.ttsreader.model.VoiceSampleRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class VoiceSampleRulesTest {
    @Test
    fun normalizeMimeHandlesSupportedTypesAndExtensionFallback() {
        assertEquals("audio/mpeg", VoiceSampleRules.normalizeMime("audio/mpeg", "a.wav"))
        assertEquals("audio/mpeg", VoiceSampleRules.normalizeMime("audio/mp3", null))
        assertEquals("audio/wav", VoiceSampleRules.normalizeMime("audio/x-wav", null))
        assertEquals("audio/mpeg", VoiceSampleRules.normalizeMime("application/octet-stream", "Voice.MP3"))
        assertEquals("audio/wav", VoiceSampleRules.normalizeMime(null, "sample.wav"))
        assertNull(VoiceSampleRules.normalizeMime("text/plain", "sample.m4a"))
    }

    @Test
    fun validateSizeRejectsEmptyAndOversize() {
        assertThrows(IllegalArgumentException::class.java) { VoiceSampleRules.validateSize(0) }
        VoiceSampleRules.validateSize(VoiceSampleRules.MAX_RAW_BYTES)
        assertThrows(IllegalArgumentException::class.java) { VoiceSampleRules.validateSize(VoiceSampleRules.MAX_RAW_BYTES + 1) }
    }

    @Test
    fun dataUriPrefixAndAudioConfigJson() {
        assertEquals("data:audio/wav;base64,QUJD", VoiceSampleRules.buildDataUri("QUJD", "audio/wav"))
        assertEquals("{\"format\":\"wav\"}", Gson().toJson(AudioConfig("wav", null, null)))
        assertEquals("{\"format\":\"wav\",\"optimize_text_preview\":true}", Gson().toJson(AudioConfig("wav", null, true)))
    }

    @Test
    fun legacyConfigDefaultsNewFields() {
        val config = Gson().fromJson("{\"voice\":\"冰糖\"}", VoiceConfig::class.java)
        assertEquals("冰糖", config.voice)
        assertFalse(config.stream)
        assertFalse(config.optimizeTextPreview)
        assertFalse(config.singingMode)
        assertNull(config.apiUrl)
    }
}
