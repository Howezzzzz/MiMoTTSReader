# MiMo TTS 全量文档能力接入 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让 MiMoTTSReader 完整支持官方 MiMo-V2.5-TTS 文档能力：音色复刻（样本文件）、音色设计（含智能润色）、唱歌模式、风格/方言/音频标签引导、导演模式模板、流式合成开关。

**Architecture:** 在 `MiMoTtsClient` 中抽出纯函数 `buildRequest(...)` 统一处理三个模型的请求差异；新增 `VoiceSampleRules` 纯规则与 `ConfigManager` 样本存储；`MainActivity` 通过 `OpenDocument` 选样本并经 JS 桥通知 WebView；`TtsServer` 与 `MainActivity.testTts` 统一传新配置字段与样本；WebView 页面按所选模型动态显示/禁用字段，并新增三个开关、样本选择、导演模板与 Node 自检脚本。

**Tech Stack:** Kotlin、Android WebView (HTML/CSS/JS)、NanoHTTPD 2.3.1、OkHttp、Gson、JUnit 4、Gradle 8.11.1 / AGP 8.2.2 / Kotlin 1.9.22。

**Spec:** `docs/superpowers/specs/2026-12-27-mimo-tts-full-features-design.md`

## Global Constraints

- minSdk 24，compileSdk/targetSdk 34，JDK 17；不新增任何依赖（测试已有 JUnit 4.13.2）。
- 不改变 `/tts`、`/api/reader/tts/stream` 的 URL 与响应 MIME（仍为 `audio/wav`）；流式合成在客户端内部把 `pcm16` 拼成 WAV。
- 模型 ID 常量集中在 `TtsModels`：`PRESET = "mimo-v2.5-tts"`、`VOICE_DESIGN = "mimo-v2.5-tts-voicedesign"`、`VOICE_CLONE = "mimo-v2.5-tts-voiceclone"`。
- 音色复刻样本仅支持 mp3/wav；原始字节上限 `VoiceSampleRules.MAX_RAW_BYTES = 7_500_000`（Base64 后约 10MB）。
- `AudioConfig.optimizeTextPreview` 的 Gson 字段名必须是 `optimize_text_preview`，且只在 VoiceDesign 且开关开启时序列化。
- 本地构建用 `.\gradlew.bat ... --no-daemon`（wrapper 已可用，`local.properties` 已指向临时 SDK）；验证命令在仓库根目录执行。
- 当前工作区已有上一轮审计修复未提交，且 git 未配置 `user.name`/`user.email`。各任务末尾的 Commit 步骤可选：未配置身份或用户未要求提交时跳过，不要为此改动全局 git 配置。

## Review Focus

- 旧 SharedPreferences 配置 JSON 没有 `stream`/`optimizeTextPreview`/`singingMode` 字段时：Gson 必须得到 `false`，`apiUrl` 仍可回退默认地址，不能崩溃。
- VoiceClone 样本缺失、文件被删、空文件、非 mp3/wav、超过 7.5MB：必须抛可读错误，不能发出无效请求或把整个大文件读入后 OOM。
- VoiceDesign 请求 JSON：`audio` 中不得出现 `voice`；非 VoiceDesign 不得出现 `optimize_text_preview`；启用 `optimize_text_preview` 时值为 `true`。
- 唱歌模式用于 VoiceDesign/VoiceClone：界面隐藏，后端 `buildRequest` 抛 `IllegalArgumentException`；预置模型开启唱歌时 assistant 文本以 `(唱歌 ...)` 开头且不重复添加。
- 模型切换与旧配置：旧配置 `voiceclone` 不再被强制回退为预置模型；切换到各模型时 `voiceSelect`/样本区/智能润色/唱歌/导演模板按钮的显隐与禁用状态正确，`collectConfig()` 保存当前勾选值。

---

### Task 1: 模型常量、配置字段、音色样本纯规则

**Files:**
- Modify: `app/src/main/java/com/mimo/ttsreader/model/VoiceConfig.kt`
- Modify: `app/src/main/java/com/mimo/ttsreader/model/MiMoTtsModels.kt`
- Create: `app/src/main/java/com/mimo/ttsreader/model/VoiceSample.kt`
- Create: `app/src/test/java/com/mimo/ttsreader/VoiceSampleRulesTest.kt`

**Interfaces:**
- Consumes: 现有 `VoiceConfig`、`AudioConfig`、`VoiceRegistry`。
- Produces:
  - `object TtsModels { const val PRESET; const val VOICE_DESIGN; const val VOICE_CLONE }`
  - `VoiceConfig(..., val apiUrl: String? = null, val stream: Boolean = false, val optimizeTextPreview: Boolean = false, val singingMode: Boolean = false)`
  - `AudioConfig(val format: String, val voice: String? = null, @SerializedName("optimize_text_preview") val optimizeTextPreview: Boolean? = null)`
  - `data class VoiceSample(val bytes: ByteArray, val mime: String, val name: String = "")`
  - `data class VoiceSampleInfo(val name: String, val sizeBytes: Long, val mime: String)`
  - `object VoiceSampleRules { const val MAX_RAW_BYTES = 7_500_000; fun normalizeMime(mime: String?, fileName: String?): String?; fun validateSize(byteCount: Int); fun buildDataUri(encodedBase64: String, mime: String): String; fun encodeDataUri(bytes: ByteArray, mime: String): String }`（`encodeDataUri` 先 `validateSize`，再用 `android.util.Base64.NO_WRAP` 编码后调用 `buildDataUri`）

- [ ] **Step 1: Write the failing test**

```kotlin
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.mimo.ttsreader.VoiceSampleRulesTest" --no-daemon`
Expected: FAIL / compile error：`VoiceSampleRules`、`AudioConfig` 第三参数不存在。

- [ ] **Step 3: Implement models and rules**

`model/MiMoTtsModels.kt`：
- 新增 `object TtsModels`（三个常量值见 Global Constraints）。
- `AudioConfig` 增加 `@SerializedName("optimize_text_preview") val optimizeTextPreview: Boolean? = null`（import `com.google.gson.annotations.SerializedName`；Gson 默认省略 null 字段）。

`model/VoiceConfig.kt`：
- 在 `apiUrl` 后追加三个字段：`stream: Boolean = false`、`optimizeTextPreview: Boolean = false`、`singingMode: Boolean = false`。（布尔原始类型保证旧 JSON 缺字段时为 false。）

`model/VoiceSample.kt`：
- `VoiceSample`、`VoiceSampleInfo` 数据类如上。
- `normalizeMime`：`mime` 去参数转小写；`audio/mpeg`/`audio/mp3`→`audio/mpeg`；`audio/wav`/`audio/x-wav`/`audio/wave`→`audio/wav`；否则看 `fileName` 扩展名（不区分大小写）：`mp3`→`audio/mpeg`，`wav`→`audio/wav`；否则返回 null。
- `validateSize`：`byteCount <= 0` 抛 `IllegalArgumentException("音频样本为空")`；`byteCount > MAX_RAW_BYTES` 抛 `IllegalArgumentException("音频样本过大：Base64 编码后需不超过 10MB（原文件约不超过 7.5MB）")`。
- `buildDataUri(encodedBase64, mime) = "data:$mime;base64,$encodedBase64"`。
- `encodeDataUri(bytes, mime) = buildDataUri(android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP), mime)`（先 `validateSize(bytes.size)`；该函数不纳入 JVM 单测）。

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat testDebugUnitTest --no-daemon`
Expected: BUILD SUCCESSFUL（含现有 `TtsServerLogicTest` 6 个用例与新增 3 个用例）。

- [ ] **Step 5: Commit（可选）**

```bash
git add app/src/main/java/com/mimo/ttsreader/model app/src/test/java/com/mimo/ttsreader/VoiceSampleRulesTest.kt
git commit -m "feat: add voice sample rules and full-feature config fields"
```

---

### Task 2: 请求构建纯函数与统一合成入口

**Files:**
- Modify: `app/src/main/java/com/mimo/ttsreader/api/MiMoTtsClient.kt`
- Create: `app/src/test/java/com/mimo/ttsreader/MiMoTtsRequestTest.kt`

**Interfaces:**
- Consumes: Task 1 的 `TtsModels`、`AudioConfig`、`VoiceConfig`、`VoiceSample`、`VoiceSampleRules`；现有 `VoiceRegistry`、`AudioUtils`。
- Produces（均在 `MiMoTtsClient`）：
  - `companion object { internal fun resolveApiUrl(configured: String?): String }`（已有）
  - `internal fun buildRequest(text: String, voice: String, model: String, userMessage: String, dialect: String, styleTag: String, speed: Int, stream: Boolean, optimizeTextPreview: Boolean, singingMode: Boolean, voiceCloneDataUri: String?): MiMoTtsRequest`
  - `internal fun buildAssistantContent(text: String, dialect: String, styleTag: String, singingMode: Boolean): String`
  - `internal fun encodeVoiceCloneSample(sample: VoiceSample?): String?`
  - 统一入口 `suspend fun synthesize(apiKey: String, text: String, voice: String = "冰糖", model: String = TtsModels.PRESET, userMessage: String = "", dialect: String = "", styleTag: String = "", speed: Int = 5, apiUrl: String? = null, stream: Boolean = false, optimizeTextPreview: Boolean = false, singingMode: Boolean = false, voiceSample: VoiceSample? = null): ByteArray`
  - 删除 `synthesizeStream`（无调用方）。

**请求规则（实现时必须一致）：**
- `singingMode && model != TtsModels.PRESET` → 抛 `IllegalArgumentException("唱歌模式仅支持 ${TtsModels.PRESET} 模型")`。
- `voiceId`：`VOICE_DESIGN`→null；`VOICE_CLONE`→`voiceCloneDataUri` 非空原样用，为空抛 `IllegalArgumentException("音色复刻模型需要音频样本，请先在设置中选择 mp3/wav 文件")`；其他→`VoiceRegistry.getVoiceId(voice)`。
- `buildAssistantContent`：标签列表按顺序为：唱歌模式时的 `"唱歌"`、已知方言（`VoiceRegistry.DIALECT_STYLES[dialect]` 去掉两侧括号）、`styleTag.trim()`（非空）；非空则前缀 `(<标签以单空格连接>)` 拼在 `text` 前；否则返回 `text`。
- `buildUserContent`：`userMessage` 非空先加入；VoiceDesign 且 `userMessage` 为空时用 `"自然、清晰、温柔的标准普通话女声"`；再追加 `buildSpeedInstruction(speed)`；用 `"。"` 连接（沿用现有 `buildSpeedInstruction` 阈值：`<=2/<=4/<=6/<=8/else`）。
- `AudioConfig`：`format = if (stream) "pcm16" else "wav"`；`voice = voiceId`；`optimizeTextPreview = if (model == TtsModels.VOICE_DESIGN && optimizeTextPreview) true else null`；`stream` 字段等于入参。
- `synthesize`：在 `withContext(Dispatchers.IO)` 中：`voiceCloneDataUri = if (model == VOICE_CLONE) encodeVoiceCloneSample(voiceSample) else null` → `buildRequest(...)` → POST `resolveApiUrl(apiUrl)`、`api-key` 头 → 非流式解析 JSON `choices[0].message.audio.data` 并 Base64 解码；流式逐行读取 `data: ...`（忽略 `[DONE]`），把各 chunk 的 `choices[0].delta.audio.data` Base64 解码后追加，最后 `AudioUtils.pcm16ToWav(pcm, 24000, 1, 16)`。错误文案沿用现有 `MiMo API error ${response.code}: $errorBody` / `No audio data in response`。

- [ ] **Step 1: Write the failing tests**

`MiMoTtsRequestTest.kt` 写 `buildRequest` 调用的小辅助函数 `req(...)`（默认值：`text="你好"`, `voice="冰糖"`, `model=TtsModels.PRESET`, `userMessage=""`, `dialect=""`, `styleTag=""`, `speed=5`, `stream=false`, `optimizeTextPreview=false`, `singingMode=false`, `voiceCloneDataUri=null`），并包含：
- `presetRequestKeepsPresetVoiceAndWav`：`model == "mimo-v2.5-tts"`；`audio == AudioConfig("wav", "冰糖", null)`；`stream == false`；`messages[1].content == "你好"`；`messages[0].content == "正常语速，自然流畅"`。
- `presetIgnoresOptimizePreviewFlag`：preset 模型即使 `optimizeTextPreview=true`，`audio.optimizeTextPreview` 也为 null。
- `voiceDesignOmitsVoiceAndAddsPreviewOnlyWhenEnabled`：`optimizeTextPreview=true` 时 `audio.voice == null`、`audio.optimizeTextPreview == true`、`messages[0].content == "年轻男声。正常语速，自然流畅"`；`optimizeTextPreview=false` 时 `audio.optimizeTextPreview == null`。
- `voiceDesignBlankPromptUsesDefaultDescription`：userMessage 为空时 `messages[0].content.startsWith("自然、清晰、温柔的标准普通话女声")`。
- `voiceCloneUsesDataUriAndRejectsMissingSample`：传入 `voiceCloneDataUri = "data:audio/wav;base64,QUJD"` 时 `audio.voice == "data:audio/wav;base64,QUJD"`；传 null 时 `assertThrows(IllegalArgumentException::class.java)`。
- `singingModeMergesTagsInOrderForPreset`：`dialect="东北话"`, `styleTag="开心 温柔"`, `singingMode=true` → `messages[1].content == "(唱歌 东北话 开心 温柔)你好"`。
- `singingModeRejectedForNonPresetModels`：VOICE_DESIGN、VOICE_CLONE 均 `assertThrows`。
- `streamUsesPcm16AndStreamFlag`：`stream=true` → `audio.format == "pcm16"`、`stream == true`、`audio.voice == "冰糖"`。
- `encodeVoiceCloneSampleRejectsNullOrEmpty`：`encodeVoiceCloneSample(null) == null`；`assertThrows(IllegalArgumentException::class.java) { encodeVoiceCloneSample(VoiceSample(ByteArray(0), "audio/wav")) }`（非空编码依赖 `android.util.Base64`，不在 JVM 单测断言）。

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.mimo.ttsreader.MiMoTtsRequestTest" --no-daemon`
Expected: FAIL / compile error：`buildRequest`、`TtsModels` 引用未实现。

- [ ] **Step 3: Implement `MiMoTtsClient` changes**

- 把 `buildSpeedInstruction`、`buildUserContent`、`buildRequest`、`buildAssistantContent`、`encodeVoiceCloneSample` 放入 `companion object`，可测函数标 `internal`。
- 用单一 `synthesize(...)` 替换原 `synthesize` 与 `synthesizeStream`；原 `synthesize` 的非流式逻辑保留，流式逻辑合并进 `if (stream) { ... } else { ... }`。
- 保留 `resolveApiUrl` 与 `VoiceConfig.DEFAULT_API_URL` 兜底。
- 不新增第三方依赖。

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat testDebugUnitTest --no-daemon`
Expected: BUILD SUCCESSFUL；`MiMoTtsRequestTest` 全部通过；现有 `TtsServerLogicTest` 及 Task 1 测试不回归。

- [ ] **Step 5: Commit（可选）**

```bash
git add app/src/main/java/com/mimo/ttsreader/api/MiMoTtsClient.kt app/src/test/java/com/mimo/ttsreader/MiMoTtsRequestTest.kt
git commit -m "feat: unify TTS synthesis and support model-specific request options"
```

---

### Task 3: 音色复刻样本存储与文件选择器

**Files:**
- Modify: `app/src/main/java/com/mimo/ttsreader/util/ConfigManager.kt`
- Modify: `app/src/main/java/com/mimo/ttsreader/MainActivity.kt`

**Interfaces:**
- Consumes: Task 1 的 `VoiceSample`、`VoiceSampleInfo`、`VoiceSampleRules`。
- Produces（`ConfigManager` 新增，均在调用线程做文件 IO）：
  - `fun getVoiceSampleInfo(context: Context): VoiceSampleInfo?`
  - `fun loadVoiceSample(context: Context): VoiceSample?`
  - `fun saveVoiceSample(context: Context, uri: Uri): VoiceSampleInfo`
  - `fun clearVoiceSample(context: Context)`
- Produces（`MainActivity`）：
  - `WebAppInterface.pickVoiceSample()`、`getVoiceSampleInfo(): String`（JSON，可能为 `"null"`）、`clearVoiceSample(): String`（清除后返回 JSON）；
  - 原生在选样成功/失败/清除后调用 JS：`onVoiceSampleChanged(${Gson().toJson(info)})`（info 可为 null）。

**存储约定：**
- SharedPreferences 沿用 `mimo_tts_reader_prefs`，键：`voice_sample_path`、`voice_sample_name`、`voice_sample_mime`。
- 文件放 `context.filesDir`：`voice_clone_sample.mp3` 或 `voice_clone_sample.wav`（按归一化 MIME 选扩展名）。
- `saveVoiceSample`：用 `ContentResolver` 查询 `OpenableColumns.DISPLAY_NAME`（失败回退 `uri.lastPathSegment ?: "voice_sample"`）；`VoiceSampleRules.normalizeMime(resolver.getType(uri), displayName) ?: throw IllegalArgumentException("仅支持 mp3 或 wav 音频文件")`；分块读取（64KB buffer）并累计字节，超过 `MAX_RAW_BYTES` 立即停止并抛 `"音频样本过大：Base64 编码后需不超过 10MB（原文件约不超过 7.5MB）"`；空文件抛 `"音频样本为空"`；先清理旧样本文件与临时文件，再写入目标文件并保存 path/name/mime，返回 `VoiceSampleInfo(displayName, bytes.size.toLong(), mime)`。
- `clearVoiceSample`：只删 `filesDir` 下 `voice_clone_sample.*` 文件并移除三个 prefs 键。
- 不把样本路径写进 `VoiceConfig`，避免被 `saveConfig` 覆盖、也不把大文件写进 SharedPreferences。

- [ ] **Step 1: Implement `ConfigManager` sample API**

按上面的签名与存储约定实现；文件 IO 用 `use`，读取循环注意在写满上限前停止。`getVoiceSampleInfo` 只有 prefs 路径存在且 `File.exists() && File.length() > 0` 时返回信息，否则返回 null。

- [ ] **Step 2: Implement `MainActivity` picker and JS bridge**

- import `androidx.activity.result.contract.ActivityResultContracts`、`com.mimo.ttsreader.model.VoiceSampleInfo`。
- 在 Activity 字段区定义：
  ```kotlin
  private val voiceSamplePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> ... }
  ```
  回调中 `uri == null` 直接返回；否则在 `lifecycleScope.launch(Dispatchers.IO)` 调 `ConfigManager.saveVoiceSample(this@MainActivity, uri)`，失败则用 `runOnUiThread` Toast `e.message ?: "选择音频样本失败"`；无论成功失败都在主线程调 `notifyVoiceSampleChanged()`。
- `private fun notifyVoiceSampleChanged()`：`val json = Gson().toJson(ConfigManager.getVoiceSampleInfo(this))`；`webView?.evaluateJavascript("if(typeof onVoiceSampleChanged==='function'){onVoiceSampleChanged($json);}", null)`（在主线程调用）。
- `WebAppInterface` 新增：
  - `@JavascriptInterface fun getVoiceSampleInfo(): String = Gson().toJson(ConfigManager.getVoiceSampleInfo(this@MainActivity))`
  - `@JavascriptInterface fun pickVoiceSample() { runOnUiThread { voiceSamplePicker.launch(arrayOf("audio/mpeg", "audio/mp3", "audio/wav", "audio/x-wav", "audio/*")) } }`
  - `@JavascriptInterface fun clearVoiceSample(): String { ConfigManager.clearVoiceSample(this@MainActivity); return Gson().toJson(ConfigManager.getVoiceSampleInfo(this@MainActivity)) }`

- [ ] **Step 3: Verify compilation**

Run: `.\gradlew.bat compileDebugKotlin --no-daemon`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 4: Commit（可选）**

```bash
git add app/src/main/java/com/mimo/ttsreader/util/ConfigManager.kt app/src/main/java/com/mimo/ttsreader/MainActivity.kt
git commit -m "feat: store voice clone samples and add document picker bridge"
```

---

### Task 4: 把新配置与样本接入 TtsServer 与测试合成

**Files:**
- Modify: `app/src/main/java/com/mimo/ttsreader/server/TtsServer.kt`
- Modify: `app/src/main/java/com/mimo/ttsreader/MainActivity.kt`

**Interfaces:**
- Consumes: Task 2 的 `MiMoTtsClient.synthesize(...)` 新参数、Task 1 的 `VoiceConfig` 新字段与 `TtsModels`、Task 3 的 `ConfigManager.loadVoiceSample(context)`。
- Produces: `TtsServer` 内新增 `private suspend fun synthesize(config: VoiceConfig, text: String, speed: Int): ByteArray`；所有 TTS 请求走它。

- [ ] **Step 1: Wire `TtsServer`**

- 新增 import `com.mimo.ttsreader.model.TtsModels`、`com.mimo.ttsreader.util.ConfigManager`。
- `private suspend fun synthesize(config: VoiceConfig, text: String, speed: Int): ByteArray` 内容：
  ```kotlin
  val voiceSample = if (config.model == TtsModels.VOICE_CLONE) ConfigManager.loadVoiceSample(context) else null
  return ttsClient.synthesize(
      apiKey = config.mimoApiKey, text = text, voice = config.voice, model = config.model,
      userMessage = config.userMessage, dialect = config.dialect, styleTag = config.styleTag,
      speed = speed, apiUrl = config.apiUrl, stream = config.stream,
      optimizeTextPreview = config.optimizeTextPreview, singingMode = config.singingMode,
      voiceSample = voiceSample
  )
  ```
- 三个入口替换为：`handleReaderTtsStream` 用 `runBlocking { synthesize(config, text, speed) }`；`handleTtsRequest` 用 `runBlocking { synthesize(config, text, speed) }`；`handleTestTts` 用 `runBlocking { synthesize(config, testText, 5) }`。保留各自原有错误处理与响应格式（`audio/wav`）。

- [ ] **Step 2: Wire `MainActivity.testTts`**

在 `client.synthesize(...)` 调用中追加：`stream = config.stream, optimizeTextPreview = config.optimizeTextPreview, singingMode = config.singingMode, voiceSample = if (config.model == TtsModels.VOICE_CLONE) ConfigManager.loadVoiceSample(this@MainActivity) else null`（import `TtsModels`）。

- [ ] **Step 3: Verify compile and tests**

Run: `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon`
Expected: BUILD SUCCESSFUL；`app/build/outputs/apk/debug/app-debug.apk` 生成。

- [ ] **Step 4: Commit（可选）**

```bash
git add app/src/main/java/com/mimo/ttsreader/server/TtsServer.kt app/src/main/java/com/mimo/ttsreader/MainActivity.kt
git commit -m "feat: pass streaming, style, singing and voice sample options to synthesis"
```

---

### Task 5: WebView 界面、交互与 Node 自检

**Files:**
- Modify: `app/src/main/assets/web/index.html`
- Modify: `app/src/main/assets/web/js/app.js`
- Modify: `app/src/main/assets/web/css/style.css`
- Create: `scripts/check-web-ui.cjs`

**Interfaces:**
- Consumes: JS 桥 `Android.getVoiceSampleInfo(): string`、`Android.pickVoiceSample()`、`Android.clearVoiceSample(): string`、原生回调 `window.onVoiceSampleChanged(info|null)`。
- Produces（app.js）：
  - `onModelChange()`（增强）、`renderVoiceSample(info)`、`pickVoiceSample()`、`clearVoiceSample()`、`onVoiceSampleChanged(info)`、`fillDirectorTemplate()`；
  - `collectConfig()` 新增 `stream`、`optimizeTextPreview`、`singingMode` 布尔字段（保留 apiUrl 等现有字段）。

**index.html 新增元素（id 必须一致）：**
- `modelSelect` 的 voiceclone `<option value="mimo-v2.5-tts-voiceclone">MiMo-V2.5-TTS-VoiceClone (音色复刻)</option>` 移除 `disabled`。
- 在 modelSelect 后新增 `#voiceCloneGroup`（默认 `style="display:none;"`）：
  - `<span class="hint" id="voiceSampleInfo">未选择样本</span>`
  - 按钮 `onclick="pickVoiceSample()"` 文案「选择音频」、`onclick="clearVoiceSample()"` 文案「清除」
  - 提示「支持 mp3 / wav，原文件不超过 7.5MB（Base64 后 ≤ 10MB）」
- `#singingGroup`（checkbox-group）：`<input type="checkbox" id="singingMode">` 文案「唱歌模式」，提示「仅预置音色模型支持，自动在文本开头添加 (唱歌) 标签」。
- `#optimizePreviewGroup`（checkbox-group，默认 `style="display:none;"`）：`<input type="checkbox" id="optimizeTextPreview">` 文案「智能润色朗读文本（optimize_text_preview）」，提示「仅音色设计模型支持」。
- 流式开关 checkbox-group：`<input type="checkbox" id="streamMode">` 文案「流式合成（低延迟）」，提示「使用 pcm16 流式接口并在本地拼接为 WAV；音色设计/复刻为兼容模式」。
- `#styleTag` 的 hint 更新为包含多标签示例与音频标签说明：「支持多标签用空格分隔：开心 温柔 / 东北话 粤语 / 磁性；可在朗读文本中直接插入（紧张，深呼吸）（笑）等音频标签」。
- userMessage 表单组：hint 保持 `id="userMessageHint"`；新增按钮 `<button type="button" class="btn btn-secondary btn-block" id="directorTemplateBtn" onclick="fillDirectorTemplate()" style="margin-top:8px;">填入导演模式模板</button>`。

**app.js 行为：**
- `fillForm(config)`：删除旧的「voiceclone 强制回退 preset」两行；设置 `streamMode`、`optimizeTextPreview`、`singingMode` 的 `.checked = !!config.X`；最后调用 `onModelChange()`。
- `collectConfig()`：追加 `stream: document.getElementById('streamMode').checked`、`optimizeTextPreview: document.getElementById('optimizeTextPreview').checked`、`singingMode: document.getElementById('singingMode').checked`。
- `onModelChange()`：
  - `voiceSelect.disabled = model !== 'mimo-v2.5-tts'`；
  - `voiceCloneGroup.style.display`：voiceclone 为 `block`，否则 `none`；voiceclone 时调用 `renderVoiceSample(JSON.parse(Android.getVoiceSampleInfo() || 'null'))`；
  - `optimizePreviewGroup.style.display`：voicedesign 为 `block`，否则 `none`；
  - `singingGroup.style.display`：preset 为 `block`，否则 `none`；
  - `directorTemplateBtn.style.display`：voicedesign 为 `none`，否则 `block`；
  - placeholder/hint 文案按模型切换（preset 提示自然语言/导演模板；voicedesign 提示音色描述且留空用默认女声；voiceclone 提示朗读风格可选、音色来自样本）。
- `renderVoiceSample(info)`：空/无 name → `未选择样本`；否则 `名称（x.xx MB，mime）`。
- `pickVoiceSample()` → `Android.pickVoiceSample()`；`clearVoiceSample()` → 解析 `Android.clearVoiceSample()` 返回值并 `renderVoiceSample`，Toast「已清除音色样本」。
- `onVoiceSampleChanged(info)`：`renderVoiceSample(info)`，有 name Toast「已选择音色样本」，否则 Toast「未选择音色样本」。
- `fillDirectorTemplate()`：把 userMessage 设为
  `"角色：\n场景：\n指导：\n- 语速与顿挫：\n- 气息与实声：\n- 咬字与情绪："` 并 Toast「已填入导演模式模板，请补充内容」。
- 保留现有 `testTts`（传当前表单 JSON）、`clearLogs`、`saveConfig` 等逻辑不变。

**style.css：** 增加 `.voice-sample-row { display:flex; flex-wrap:wrap; align-items:center; gap:8px; margin-bottom:8px; }`、`.voice-sample-row .btn { flex:none; padding:8px 12px; }`、`#voiceSampleInfo { flex:1 1 120px; margin:0; word-break:break-all; }`。

**scripts/check-web-ui.cjs 自检内容：** 用 Node `vm` 读取 `index.html` 的所有 `id` 构造模拟 DOM（缺失 id 抛错），stub `Android` / `document` / `setInterval`，加载 `app.js` 触发 `DOMContentLoaded`，然后断言：
1. `collectConfig()` 返回的 `stream/optimizeTextPreview/singingMode/apiUrl` 与表单一致；
2. `testTts()` 调用 `Android.testTts(text, json)`，json 内含未保存的 `mimoApiKey`、`apiUrl`；
3. 切换 model 到 voicedesign：`voiceSelect.disabled === true`、`optimizePreviewGroup.style.display === 'block'`、`singingGroup.style.display === 'none'`、`directorTemplateBtn.style.display === 'none'`；
4. 切换到 voiceclone：`voiceCloneGroup.style.display === 'block'`、`getVoiceSampleInfo` 被调用并渲染；切换到 preset 时样本区和智能润色隐藏、唱歌显示；
5. `onVoiceSampleChanged({name:'a.mp3',sizeBytes:1048576,mime:'audio/mpeg'})` 后 `voiceSampleInfo.textContent` 含 `a.mp3` 与 `1.00 MB`；`clearVoiceSample()` 调 `Android.clearVoiceSample`；
6. `fillDirectorTemplate()` 后 userMessage 以 `角色：` 开头；
7. 校验 `index.html` 里新增的关键 id 都存在。

- [ ] **Step 1: Update `index.html`, `app.js`, `style.css` per above**

- [ ] **Step 2: Create `scripts/check-web-ui.cjs` and run checks**

Run: `node --check app/src/main/assets/web/js/app.js` 与 `node scripts/check-web-ui.cjs`
Expected: 语法检查通过；脚本输出 `web-ui check OK` 且退出码 0。

- [ ] **Step 3: Commit（可选）**

```bash
git add app/src/main/assets/web scripts/check-web-ui.cjs
git commit -m "feat: add full MiMo TTS controls to settings UI"
```

---

### Task 6: 文档同步

**Files:**
- Modify: `README.md`
- Modify: `AUDIT.md`

- [ ] **Step 1: Update README**

- 功能特性补充：音色复刻（选择 mp3/wav 样本）、音色设计（智能润色）、唱歌模式、流式合成开关、导演模式模板与音频标签提示。
- 「模型选择」表格三行都标为支持：voicedesign 说明「自定义指令填写音色描述 / 可选智能润色」；voiceclone 说明「需选择 mp3/wav 样本（≤7.5MB 原文件，Base64 ≤10MB）」；删除「暂不支持/已禁用」字样。
- 项目结构加上 `model/VoiceSample.kt`；补充「服务只监听 127.0.0.1」等已有说明保持。
- 说明 Legado 仍返回 `audio/wav`，流式在 App 内部完成拼接。

- [ ] **Step 2: Update AUDIT.md**

- 「需你决定 / 未修复」B 列表删除「voiceclone 完整支持」一项（改为已实现）；如需可加一行本次实现说明。

- [ ] **Step 3: Verify no stale strings**

Run: `Select-String -Path README.md,app/src/main/assets/web/index.html -Pattern "暂不支持|已禁用|voiceclone.*无法"`
Expected: 不再出现描述 VoiceClone 不可用的旧文案（签名 keystore 说明除外）。

- [ ] **Step 4: Commit（可选）**

```bash
git add README.md AUDIT.md
git commit -m "docs: document full MiMo TTS feature support"
```

---

### Task 7: 最终验证

**Files:** 无新增；只运行检查与构建。

- [ ] **Step 1: Run unit tests + debug/release builds**

Run: `.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease --no-daemon`
Expected: BUILD SUCCESSFUL；`app/build/test-results/testDebugUnitTest/` 全部 0 failures；`app/build/outputs/apk/debug/app-debug.apk` 与 `.../release/app-release.apk` 均生成。

- [ ] **Step 2: Re-run JS checks**

Run: `node --check app/src/main/assets/web/js/app.js; node scripts/check-web-ui.cjs`
Expected: 语法通过且输出 `web-ui check OK`。

- [ ] **Step 3: Inspect final diff**

Run: `git status --short; git diff --stat`
Expected: 只包含本计划涉及文件与既有审计修复/文档；无意外生成文件（`build/`、`local.properties` 已被 .gitignore 忽略）。

- [ ] **Step 4: Final report**

汇报：已实现功能、修改文件、测试/构建结果、未能在真机/真实 API 验证的点（音色复刻真实样本 10MB 限制、流式真实返回、Android 文件选择器交互）、以及仍需你决定的 keystore 轮换事项。所有 commit 若因未配置 git 身份而跳过，也在此说明。
