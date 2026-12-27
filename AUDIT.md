# MiMoTTSReader 审计与修复记录

审计对象：`timyang2005/MiMoTTSReader`（HEAD `881129a`）。本地已按最小改动原则直接修复大部分确定性 bug，未改动的项目列在最后。

## 已修复

### 1. 安全：本地服务监听所有网卡 + `/api/config` 明文返回 API Key

- 原 `TtsServer` 用 `NanoHTTPD(port)`，绑定 `0.0.0.0`，同一局域网任何设备都能访问 `/tts`、`/api/test`，并能从 `/api/config` 直接拿走 `mimoApiKey`。
- 修复：绑定 `127.0.0.1`（`TtsServer.kt`）；`/api/config` 返回的配置清空 `mimoApiKey`。UI 本来就走 `JavascriptInterface`，不受影响。

### 2. 功能：`/tts` 的 POST 表单参数全部丢失（README 里的手动规则会 400）

- NanoHTTPD 2.3.1 对 `application/x-www-form-urlencoded` 的 POST body 是 `parseBody()` 时合并进 `session.parms` 的；原 `parseAllParams` 先复制 `session.parms` 再 `parseBody`，所以 body 里的 `tex`/`spd` 永远拿不到。
- 修复：`parseAllParams` 先 `parseBody` 再读取 `parms`；`/api/reader/tts/stream` 也统一用它（现在 GET/POST 都可用）。
- 测试：`TtsServerLogicTest` 用模拟 NanoHTTPD 行为的 `FakeSession` 覆盖 urlencoded body、raw body、GET query 三种情况。

### 3. 功能：Legado `speakSpeed`（5–50，默认 10）被当成 1–9 档位，默认速度永远是“语速很快”

- 原代码把 `speed` 直接传给 `buildSpeedInstruction`（阈值 `<=2/<=4/<=6/<=8/else`）；Legado 实际传 10 起步，导致 `<=6` 的档位几乎不可达、默认即为最快。
- 修复：`TtsServer.legadoSpeedToInternal` 将 Legado 速度映射到 1–9（5–7→很慢，8–9→偏慢，10–14→正常，15–22→偏快，23+→很快），默认（缺省/空）为正常。`/tts` 接口保持原 1–9 语义（README 规则仍用 `(speakSpeed+5)/10+4` 换算）。

### 4. 稳定性：前台服务启动竞态 / 5 秒超时风险 / 启动失败不清理

- 原 `App.onCreate` 的自动启动与 `BootReceiver` 在开机时重复 `startForegroundService`；`TtsService.startServer()` 又在 IO 协程里异步创建 server，两次并发启动会抢端口：一个成功，另一个 `BindException` 后把 `_isRunning` 置 false，并且 `server` 指向失败实例，成功启动的 server 泄漏占着端口，之后再也启不起来。
- 另外 `startForeground()` 在协程里调用，绑定失败时永远不会调用，`startForegroundService()` 5 秒超时会崩；失败后也没 `stopSelf()`。
- 修复：`TtsService` 启停改为在主线程同步执行（`NanoHTTPD.start()` 本身只等待 bind，很快）；进入 `startServer()` 先 `showNotification()` 调 `startForeground()`；重复 start 幂等；启动失败清理状态并 `stopSelf()`；`stopServer()` 调 `stopForeground(true)`。
- 同时移除 `App.onCreate` 里的自动启动（开机自启已由 `BootReceiver` 负责，避免重复启动；`autoStart` 标签本来就是“开机自动启动服务”）。

### 5. 功能：清空日志按钮无效

- 原 JS 只清空 DOM，但原生 `TtsService.logs` 仍在，2 秒轮询 + StateFlow 立刻把日志重新填回来。
- 修复：新增 `TtsService.clearLogs()` 与 `Android.clearLogs()` 桥接，JS `clearLogs()` 先清原生状态。

### 6. 功能：测试合成使用已保存配置，忽略表单当前输入

- 原 `Android.testTts(text)` 从 `ConfigManager` 读旧配置：填了 API Key/改了音色后未点保存就点测试，会报“请先配置 API Key”或用旧音色。
- 修复：`testTts(text, configJson)` 接收当前表单配置；同时修复：
  - 临时 wav 用 `deleteOnExit()` 在 Android 上基本不会执行，改为每次清理旧的 `tts_test_*` 缓存文件；
  - `onTestError` 错误消息只转义单引号，含换行会导致 `evaluateJavascript` 语法错误，改用 `Gson.toJson()` 生成 JS 字符串字面量（result 路径同样处理）。

### 7. 功能：VoiceDesign / VoiceClone 必 400（issue #2）

- 官方文档：`mimo-v2.5-tts-voicedesign` 的 `audio` 不能带预置 `voice`，`user` 消息为必填的音色描述；`mimo-v2.5-tts-voiceclone` 的 `audio.voice` 必须是 `data:{MIME};base64,...` 的音频样本。
- 修复：
  - `AudioConfig.voice` 改为可空；voicedesign 时省略 `voice`，`user` 消息使用“自定义指令”作为音色描述（留空给默认描述“自然、清晰、温柔的标准普通话女声”+语速指令）；
  - voiceclone：WebView 分数码样本（`OpenDocument`）→ 复制到 App 私有目录 → 合成时以 Base64 data URI 作为 `audio.voice`；支持 mp3/wav，原文件上限 7.5MB（Base64 后约 10MB）；界面提供选择/清除与样本信息展示；
  - UI 按模型禁用预置音色/显示样本区；VoiceDesign 显示「智能润色」开关；VoiceClone 不再回退默认模型；非预置模型禁止唱歌模式（切换模型时自动清空不支持的勾选）。
- 未在真机验证实际 API 返回（无 API Key / 设备）。

### 8. 功能：支持自定义 API 地址（issue #1）

- `VoiceConfig` 新增可空 `apiUrl`（旧 SharedPreferences JSON 缺该字段时为 null，自动回退默认地址）；UI 基础配置新增“API 地址（可选）”；统一后的 `MiMoTtsClient.synthesize(...)` 使用 `resolveApiUrl(apiUrl)`，默认 `https://api.xiaomimimo.com/v1/chat/completions`。

### 9. 其他小修

- `saveConfig` 原生返回 Boolean，JS 保存失败时不再继续提示“配置已保存”/继续启动服务。
- `startService`/`stopService` 去掉乐观 UI 更新，统一由 `TtsService.isRunning` 回调驱动，启动失败不会一直显示“运行中”。
- WebView `shouldOverrideUrlLoading` 只允许 `file:///android_asset/`，避免外部页面拿到 `Android` JS 接口。
- `/api/status`、`/api/test` 错误 JSON 改用 Gson 生成，避免字段里的引号破坏 JSON。
- `serveStaticAsset` 读流改用 `use`；删除未使用的 `InputStream` 导入与 MainActivity 未使用的 `logUpdateJob`。
- 页面底部版本号 1.0.0 → 1.0.1（与 `versionName` 一致）。
- README：手动朗读规则去掉双重 `java.encodeURI`（单次编码才能被单次解码还原），补充模型/API 地址说明，补全“9 种预置音色”漏掉的 MiMo-默认。
- `style.css` 补充 `input[type=url]` 样式。
- Gradle wrapper 补全：原仓库只有手写的 `gradlew`/`gradlew.bat` 和 `gradle-wrapper.properties`，缺 `gradle-wrapper.jar`，README 的 `./gradlew assembleDebug` 无法运行；已用 Gradle 8.11.1 生成标准 wrapper（`gradlew`、`gradlew.bat`、`gradle-wrapper.jar`）。

## 需你决定 / 未修复

### A.（高危）签名 keystore 与默认密码已公开在仓库

- `keystore/mimo_tts_release.jks` 已提交到公开仓库，`app/build.gradle.kts` 里硬编码了 `storePassword/keyPassword` 默认值 `mimo2025tts`、alias `mimo_tts`（CI 也是用这组默认值签名）。任何人都能用同一签名密钥伪造同包名 APK。
- 建议：生成新 keystore（不要把新 keystore 提交到仓库），密码只放 CI secrets / 本地环境变量，并让 `build.gradle.kts` 在没有环境变量时不使用默认密码（未签名或报错）。注意换签名密钥后已安装旧版的用户需要卸载重装；且仅从最新 commit 删除文件不能抹掉 git 历史里的旧密钥（需要清理历史或直接当作已泄漏处理）。
- 本次未动它，因为这涉及发行签名与 CI secrets，需你确认方案。

### B. 其他可选项

- `/api/config`、`/tts`、`/api/test` 绑定 `127.0.0.1` 后本机其他 App 仍可调用（可读取的 key 已清空，但可白嫖合成额度）；要彻底防护需要本地 token 或去掉不用的 HTTP 端点（如 `/api/config` 实际未被 UI 使用）。
- `allowBackup="true"` 可能把 SharedPreferences 里的 API Key 备份到云端，可改为 false 或配置备份规则。
- ~~voiceclone 完整支持~~ 已实现：WebView 文件选择器（`OpenDocument`）→ 复制到 App 私有目录 → 合成时 Base64 data URI；格式 mp3/wav，原文件 ≤7.5MB。
- 无用代码：`AudioUtils.wavToMp3Simple`（名字 mp3 实际原样返回 wav）、`addSilenceToWav`/`extractPcmFromWav`（无调用方，且奇数 chunk 未处理 padding）、`VoiceConfig.speed/volume`（未使用）；`MiMoTtsClient.synthesizeStream` 已合并进统一 `synthesize`。
- 根 `build.gradle.kts` 仍是 AGP 8.2.2 / Kotlin 1.9.22，和某个 commit 说明里的“AGP 8.7.3”不一致；但当前组合在 CI（Gradle 8.11.1）构建成功，不算故障。
- `handleTestTts` 的 POST 只解析 JSON 原始 body，不支持表单 body；该端点应用内未使用，影响小。

## 验证

- `node --check app/src/main/assets/web/js/app.js` 与 `node scripts/check-web-ui.cjs` 通过（覆盖模型切换显隐、不支持的勾选清理、样本选择回调、导演模板、保存配置等）。
- 使用临时 Android SDK 34 + Gradle 8.11.1 构建（未改动项目构建版本）：
  - `assembleDebug` 通过，产物 `app/build/outputs/apk/debug/app-debug.apk`。
  - `testDebugUnitTest` 通过：`VoiceSampleRulesTest` 4、`MiMoTtsRequestTest` 9、`MiMoTtsStreamTest` 3、`TtsServerLogicTest` 6，共 22 个用例，0 失败。
  - `assembleRelease` 通过（R8 / 资源压缩 / lintVital，产物 `app/build/outputs/apk/release/app-release.apk`）。
  - 标准 Gradle wrapper 已用临时缓存验证 `gradlew.bat --version`（Gradle 8.11.1）。
- 未能验证：真机/模拟器安装运行、真实 MiMo API 调用（需要 API Key）、局域网/本地其他 App 实际探测（按代码/依赖源码确认）、签名 APK 覆盖安装。
- 注：已提交并上传到个人仓库 `https://github.com/Howezzzzz/MiMoTTSReader`（`main` 分支）。
