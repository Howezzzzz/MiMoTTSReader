package com.mimo.ttsreader

import com.google.gson.Gson
import com.mimo.ttsreader.api.MiMoTtsClient
import com.mimo.ttsreader.model.AudioConfig
import com.mimo.ttsreader.model.VoiceConfig
import com.mimo.ttsreader.server.TtsServer
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Method
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.InputStream

class TtsServerLogicTest {

    private class FakeSession(
        private val httpMethod: Method,
        private val parmsMap: MutableMap<String, String> = mutableMapOf(),
        private val bodyParams: Map<String, String> = emptyMap(),
        private val rawPostData: String? = null
    ) : IHTTPSession {
        override fun execute() {}
        override fun getCookies(): NanoHTTPD.CookieHandler? = null
        override fun getHeaders(): MutableMap<String, String> = mutableMapOf()
        override fun getInputStream(): InputStream? = null
        override fun getMethod(): Method = httpMethod
        override fun getParms(): MutableMap<String, String> = HashMap(parmsMap)
        override fun getParameters(): MutableMap<String, MutableList<String>> = mutableMapOf()
        override fun getQueryParameterString(): String? = null
        override fun getUri(): String = "/tts"

        override fun parseBody(files: MutableMap<String, String>) {
            // 模拟 NanoHTTPD 2.3.1：urlencoded body 合并进内部 parms，原始 body 放进 postData
            parmsMap.putAll(bodyParams)
            if (rawPostData != null) files["postData"] = rawPostData
        }

        override fun getRemoteIpAddress(): String? = "127.0.0.1"
        override fun getRemoteHostName(): String? = "localhost"
    }

    @Test
    fun formUrlEncodedPostBodyIsVisibleAfterParseBody() {
        val session = FakeSession(
            Method.POST,
            bodyParams = mapOf("tex" to "你好世界", "spd" to "5")
        )
        val params = TtsServer.parseAllParams(session)
        assertEquals("你好世界", params["tex"])
        assertEquals("5", params["spd"])
    }

    @Test
    fun rawPostBodyIsDecoded() {
        val session = FakeSession(
            Method.POST,
            rawPostData = "tex=%E4%BD%A0%E5%A5%BD&spd=6"
        )
        val params = TtsServer.parseAllParams(session)
        assertEquals("你好", params["tex"])
        assertEquals("6", params["spd"])
    }

    @Test
    fun queryParamsWorkForGet() {
        val session = FakeSession(Method.GET, parmsMap = mutableMapOf("text" to "朗读文本", "speed" to "10"))
        val params = TtsServer.parseAllParams(session)
        assertEquals("朗读文本", params["text"])
        assertEquals("10", params["speed"])
    }

    @Test
    fun legadoSpeedScale() {
        assertEquals(5, TtsServer.legadoSpeedToInternal(null))
        assertEquals(2, TtsServer.legadoSpeedToInternal(5.0))
        assertEquals(4, TtsServer.legadoSpeedToInternal(9.0))
        assertEquals(5, TtsServer.legadoSpeedToInternal(10.0))
        assertEquals(8, TtsServer.legadoSpeedToInternal(16.0))
        assertEquals(10, TtsServer.legadoSpeedToInternal(30.0))
    }

    @Test
    fun apiUrlFallsBackToDefault() {
        assertEquals(VoiceConfig.DEFAULT_API_URL, MiMoTtsClient.resolveApiUrl(null))
        assertEquals(VoiceConfig.DEFAULT_API_URL, MiMoTtsClient.resolveApiUrl("   "))
        assertEquals("https://example.com/v1/chat/completions", MiMoTtsClient.resolveApiUrl(" https://example.com/v1/chat/completions "))
    }

    @Test
    fun voiceDesignOmitsPresetVoice() {
        assertEquals("{\"format\":\"wav\"}", Gson().toJson(AudioConfig("wav", null)))
        assertEquals("{\"format\":\"wav\",\"voice\":\"冰糖\"}", Gson().toJson(AudioConfig("wav", "冰糖")))
    }
}
