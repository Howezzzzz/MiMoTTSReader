# MiMo TTS 文档能力全量接入设计

日期：2026-12-27
状态：已在对话中与用户确认（文件选择做音色样本；提示词类能力做引导/模板）
参考文档：https://mimo.mi.com/docs/zh-CN/quick-start/usage-guide/audio/speech-synthesis-v2.5

## 目的

让 MiMoTTSReader 除了给 Legado 提供预置音色朗读外，也能在手机上配置和使用官方文档提到的 MiMo-V2.5-TTS 全部能力：音色复刻、音色设计、自然语言控制、导演模式、风格/方言/音频标签、唱歌模式、流式/非流式合成、`optimize_text_preview` 智能润色。

## 目标

1. `mimo-v2.5-tts-voiceclone`：可在 App 内选择 mp3/wav 样本；样本复制到 App 私有目录；合成时以 `data:{MIME};base64,...` 作为 `audio.voice`；Base64 后不超过 10MB（原文件 ≤ 7.5MB）。
2. `mimo-v2.5-tts-voicedesign`：`audio` 省略 `voice`；用「自定义指令」作为音色描述（留空用默认描述）；支持 `optimize_text_preview`。
3. `mimo-v2.5-tts`：预置音色 + 风格标签 + 方言 + 唱歌模式（自动加 `(唱歌)` 标签）。
4. 「流式合成」开关：使用 `stream=true` + `pcm16`，本地拼接为 WAV 后返回（对 Legado HTTP 接口仍是 `audio/wav`）。
5. 提示词类能力（导演模式、音频标签）：提供界面提示、示例与「填入导演模式模板」按钮，不做复杂编辑器。
6. UI 按模型显示/禁用对应项；旧配置缺字段时按默认值 `false`/空处理。

## 非目标

- 不做 App 内录音（样本仅文件选择）。
- 不做多轮对话历史管理（官方文档仅顺带提及）。
- 不改变 Legado 规则格式与 HTTP 响应格式（仍为 `audio/wav`）。
- 不处理签名 keystore 轮换（另行决策）。

## 约束（来自官方文档）

- 预置音色：9 个，`audio.voice` 为音色 ID；仅 `mimo-v2.5-tts` 支持唱歌、预置音色。
- VoiceDesign：`user` 消息必填（音色描述）；`audio` 不传预置 voice；`optimize_text_preview` 为可选音频参数；不支持唱歌/预置音色/复刻；流式为兼容模式（整段返回）。
- VoiceClone：`audio.voice = data:{MIME_TYPE};base64,{BASE64_AUDIO}`，仅 mp3/wav，Base64 字符串 ≤ 10MB；`user` 消息可选；不支持唱歌/预置/设计；流式为兼容模式。
- 目标朗读文本在 `assistant` 消息；`(风格1 风格2)文本` 前缀与文本内 `（音频标签）` 是提示词约定。
- 流式输出：`audio.format = pcm16`、`stream = true`，24kHz PCM16LE 单声道。

## 方案选择

- **音色样本输入**：选文件选择器（`ActivityResultContracts.OpenDocument`）→ 复制到 `filesDir/voice_clone_sample.<ext>` → 元数据（路径/文件名/MIME）放独立 SharedPreferences 键，不塞进 `VoiceConfig` JSON（避免大文件和被 `saveConfig` 覆盖）。比 App 内录音简单，满足文档要求。
- **请求构建**：在 `MiMoTtsClient` 抽出纯函数 `buildRequest(...)`，所有模型规则集中一处，便于 JVM 单元测试；`synthesize` 按 `stream` 分支，统一入口并删除未使用的 `synthesizeStream`。
- **样式标签**：把唱歌、方言、风格合并为单个前置括号 `(唱歌 东北话 开心)文本`（符合文档 `(风格1 风格2)文本`）；不允许对非预置模型开启唱歌（UI 隐藏 + 后端抛明确异常）。
- **样本校验**：`VoiceSampleRules` 纯逻辑（MIME 归一化、大小上限 7.5MB 原始字节、data URI 前缀）；`android.util.Base64` 只在编码调用处使用。
- **失败显式**：缺样本、样本超限、唱歌模式用于不支持模型时抛出可读的 `IllegalArgumentException`，由 HTTP/MainActivity 现有错误通道返回。

## 文件影响

- `model/VoiceConfig.kt`：新增 `stream`、`optimizeTextPreview`、`singingMode`。
- `model/MiMoTtsModels.kt`：新增 `TtsModels` 常量；`AudioConfig` 新增可空 `optimizeTextPreview`（Gson 名 `optimize_text_preview`）。
- `model/VoiceSample.kt`（新）：`VoiceSample`、`VoiceSampleInfo`、`VoiceSampleRules`。
- `api/MiMoTtsClient.kt`：`buildRequest`/`buildAssistantContent` 抽为 `internal`；统一 `synthesize` 参数；音色复刻 data URI 编码。
- `util/ConfigManager.kt`：保存/读取/清除音色样本。
- `MainActivity.kt`：样本选择器 + JS 桥（`pickVoiceSample`/`getVoiceSampleInfo`/`clearVoiceSample`/`onVoiceSampleChanged`）；`testTts` 传新参数与样本。
- `server/TtsServer.kt`：3 个合成入口统一传配置新字段与样本。
- `assets/web/*`：按模型切换 UI、样本选择、三个开关、提示/模板。
- `scripts/check-web-ui.cjs`（新）：Node 模拟 DOM 的 UI 自检。
- `app/src/test/...`：`VoiceSampleRulesTest`、`MiMoTtsRequestTest`。
- `README.md`、`AUDIT.md`：文档同步。
