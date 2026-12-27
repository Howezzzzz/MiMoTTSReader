# 墨水屏 UI 适配方案

日期：2026-12-27
状态：已确认

## 目标

在保留现有深色界面的前提下，为 Android 墨水屏设备（Onyx Boox、海信墨水屏手机、电纸书等）提供一套高对比、低刷新、易点击的「墨水屏模式」。设置页顶部提供一个切换按钮，一键在标准模式与墨水屏模式之间切换，并记住选择。

## 非目标

- 不改动 API、Legado 规则、`TtsService`、`TtsServer` 的逻辑。
- 不改动标准模式的视觉（只新增一个切换按钮；刷新日志按钮仅墨水屏模式显示）。
- 不做自动识别墨水屏设备（Android WebView 没有可靠信号，误判代价高）。

## 方案选择

| 方案 | 说明 | 结论 |
|------|------|------|
| A. 独立墨水屏页面 | 复制一份 `index.html` / JS / CSS | 维护两份逻辑，容易漂移，不采用 |
| B. `<html>` 上加 `eink` 类 + CSS 变量覆盖 | 同一套 DOM/JS，用 CSS 覆盖变量与关键组件样式 | **采用**，改动最小、可逆 |
| C. 原生改主题 | 只改 Android Theme/系统栏 | 无法解决 WebView 内容对比度与刷新问题，不采用 |

## 交互与状态

- 在页面顶部（标题上方或下方）新增按钮 `#einkToggle`，文案显示当前状态：「墨水屏模式：关」/「墨水屏模式：开」，带 `aria-pressed`。
- 点击调用 `toggleEinkMode()`：切换 `document.documentElement.classList` 的 `eink` 类，写入 `localStorage`（键 `einkMode`，值 `1`/`0`）。
- **避免启动闪烁**：在 `<head>` 内放一小段内联脚本，渲染前读取 `localStorage` 并给 `<html>` 加上 `eink` 类；加载完成后同步按钮文案。
- **持久化**：只保存在 WebView `localStorage`（每台设备各自的界面偏好，不影响 Legado 配置、不随 `saveConfig` 覆盖）。清除 App 数据会重置为标准模式。
- **系统栏适配**：JS 通过既有 JS 桥新增 `Android.setEinkMode(enabled: Boolean)`，`MainActivity` 将状态栏/导航栏改为白底 + 深色图标（标准模式恢复深色底 + 浅色图标）。WebView 加载时内联脚本也会立即调用一次，使冷启动时系统栏与页面一致。
- 页面重载/重新进入 App：保持上次模式；切换按钮文案随之更新。

## 墨水屏视觉规范（`html.eink` 作用域）

### 配色（纯黑 / 纯白，避免渐变、阴影、彩色）

| 变量/元素 | 标准模式（保持） | 墨水屏模式 |
|-----------|------------------|------------|
| 页面/卡片/输入框背景 | 深蓝黑 | `#ffffff` |
| 主文字 | `#e8e8e8` | `#000000` |
| 次文字 / 提示 | 灰蓝 | `#111111` / `#222222`（保证对比度） |
| 边框 | 深蓝 | `#000000`（卡片、按钮 2px 实线） |
| 强调/按钮主色 | 蓝紫渐变 | 纯黑底白字 / 白底黑框，无渐变 |
| 状态徽章 | 绿/红 + 发光圆点 | 隐藏圆点；运行中 = 黑底白字，已停止 = 白底黑框黑字 |
| 日志 error/success | 红/绿文字 | 黑色加粗 + 前缀符号 `✕` / `✓`（不依赖颜色） |
| 阴影 / 圆角 | 有 / 12px | 无阴影 / 0–2px 方角 |

### 字体与触控

- 基础字号 16px；标题 28px；卡片标题 19px；标签 15px 加粗；提示 14px；日志/规则 13px。
- 按钮、输入框、下拉框最小高度 48px；复选框 24px；按钮加粗（e-ink 上细字发灰）。
- 表单控件 `background: #fff; color: #000; border: 2px solid #000`；下拉框恢复系统箭头（去掉浅灰 SVG 箭头）。
- 禁用按钮不使用低透明度发灰：改为白底、深灰虚线边框与深灰文字。

### 减少刷新/残影

- 全局禁用 CSS `transition` / `animation`，取消按钮按下的 `transform: scale` 和 hover 阴影。
- **停止 2 秒日志轮询**：目前 `startLogRefresh()` 每 2 秒调用 `onLogsUpdate()` 重写 `innerHTML`，即使日志没变也会触发墨水屏刷新。墨水屏模式下不启动该定时器；`onLogsUpdate()` 增加「与上次日志相同则直接返回」的缓存判断；状态变化仍由 `TtsService` 的 StateFlow 推送更新。
- 墨水屏模式下显示「刷新日志」按钮（标准模式隐藏），需要时手动拉一次 `Android.getLogs()`。
- 切回标准模式时恢复 2 秒轮询。

## 影响文件

- `app/src/main/assets/web/index.html`：`<head>` 内联防闪烁脚本；头部 `#einkToggle` 按钮；日志区 `#refreshLogsBtn`（默认隐藏）。
- `app/src/main/assets/web/css/style.css`：`html.eink` 变量覆盖与组件覆盖；`.eink-toggle`、`.refresh-logs-btn` 基础样式。
- `app/src/main/assets/web/js/app.js`：`toggleEinkMode()` / `applyEinkUi()`、`startLogRefresh()`/`stopLogRefresh()`、日志内容缓存、`refreshLogs()`、调用 `Android.setEinkMode()`。
- `app/src/main/java/com/mimo/ttsreader/MainActivity.kt`：`WebAppInterface.setEinkMode(Boolean)`，更新状态栏/导航栏颜色与深浅图标（API 24+ 做版本判断）。
- `scripts/check-web-ui.cjs`：补墨水屏模式断言。
- `README.md`：功能特性补充一行。

## 验证方案

- Node UI 自检（`scripts/check-web-ui.cjs`）新增断言：
  - 默认无 `eink` 类，按钮显示「墨水屏模式：关」；
  - 点击切换后 `<html>` 含 `eink`、`localStorage.einkMode === '1'`、按钮变「开」、调用 `Android.setEinkMode(true)`；
  - 墨水屏模式下不创建 2 秒定时器，切回后恢复；
  - 相同日志内容不重复写 `innerHTML`；`refreshLogs()` 会调用 `Android.getLogs()`；
  - 初始化时能读取 `localStorage` 里的旧值；
  - 新按钮/日志刷新按钮 id 均存在于 `index.html`。
- `.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease --no-daemon` 全绿。
- 真机/模拟器人工检查：标准模式外观除新按钮外无变化；墨水屏模式白底黑字无渐变阴影、无过渡动画、点击区域足够大；切换后重启 App 仍保持；日志区不再每 2 秒自动刷新；状态栏/导航栏随模式切换。
- 未能真机验证的部分（无墨水屏设备）：实际残影/刷新次数、OEM WebView 差异、系统栏反色效果。

## 待确认

1. 墨水屏偏好只保存在 WebView `localStorage`（按设备、不进 Legado 配置），可以吗？
2. 是否连同系统状态栏/导航栏一起适配（需要新增一个很小的 JS 桥方法）？默认按「是」设计。
3. 墨水屏模式停止 2 秒日志轮询并显示手动「刷新日志」按钮，可以吗？
