package com.mimo.ttsreader

import com.mimo.ttsreader.api.MiMoTtsClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MiMoTtsStreamTest {

    @Test
    fun parseSseAudioDataAcceptsOptionalSpaceAndStopsAtDone() {
        val lines = sequenceOf(
            "data: {\"choices\":[{\"delta\":{\"audio\":{\"data\":\"QUJD\"}}}]}",
            "data:{\"choices\":[{\"delta\":{\"audio\":{\"data\":\"REVG\"}}}]}",
            "event: error",
            "data: not-json",
            "data: {\"choices\":[]}",
            "data: [DONE]",
            "data: {\"choices\":[{\"delta\":{\"audio\":{\"data\":\"QUJD\"}}}]}"
        )
        assertEquals(listOf("QUJD", "REVG"), MiMoTtsClient.parseSseAudioData(lines))
    }

    @Test
    fun streamChunksToWavRejectsEmptyAudio() {
        val decode: (String) -> ByteArray = { byteArrayOf(1, 2) }
        assertThrows(RuntimeException::class.java) {
            MiMoTtsClient.streamChunksToWav(emptyList(), decode)
        }
        assertThrows(RuntimeException::class.java) {
            MiMoTtsClient.streamChunksToWav(listOf("x")) { ByteArray(0) }
        }
    }

    @Test
    fun streamChunksToWavBuildsWavFromChunks() {
        val wav = MiMoTtsClient.streamChunksToWav(listOf("a", "b")) { chunk ->
            if (chunk == "a") byteArrayOf(1, 2, 3) else byteArrayOf(4, 5)
        }
        assertEquals(44 + 5, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
    }
}
