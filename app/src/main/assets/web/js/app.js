let currentConfig = null;
let logRefreshTimer = null;
let lastLogsKey = '';
let pendingTestTts = false;
let pendingTestTimer = null;
let confirmCallback = null;

function init() {
    applyEinkUi();
    loadConfig();
    loadVoices();
    updateServiceUI(Android.isServiceRunning());
    startLogRefresh();
}

function isEinkMode() {
    return document.documentElement.classList.contains('eink');
}

function applyEinkUi() {
    var on = isEinkMode();
    var btn = document.getElementById('einkToggle');
    if (btn) {
        btn.textContent = on ? '墨水屏模式：开' : '墨水屏模式：关';
        btn.setAttribute('aria-pressed', on ? 'true' : 'false');
    }
    if (typeof Android !== 'undefined' && typeof Android.setEinkMode === 'function') {
        try {
            Android.setEinkMode(on);
        } catch (e) {}
    }
}

function toggleEinkMode() {
    var on = !isEinkMode();
    document.documentElement.classList.toggle('eink', on);
    try {
        localStorage.setItem('einkMode', on ? '1' : '0');
    } catch (e) {}
    applyEinkUi();
    if (on) {
        stopLogRefresh();
    } else {
        startLogRefresh();
    }
}

function startLogRefresh() {
    stopLogRefresh();
    if (isEinkMode()) return;
    logRefreshTimer = setInterval(function() {
        try {
            var logsJson = Android.getLogs();
            if (logsJson) {
                onLogsUpdate(logsJson);
            }
        } catch(e) {}
    }, 2000);
}

function stopLogRefresh() {
    if (logRefreshTimer) {
        clearInterval(logRefreshTimer);
        logRefreshTimer = null;
    }
}

function refreshLogs() {
    try {
        var logsJson = Android.getLogs();
        if (logsJson) {
            onLogsUpdate(logsJson);
        }
    } catch (e) {}
}

function loadConfig() {
    try {
        var json = Android.getConfig();
        currentConfig = JSON.parse(json);
        fillForm(currentConfig);
        updateLegadoRule();
    } catch (e) {
        console.error('Failed to load config:', e);
    }
}

function fillForm(config) {
    document.getElementById('apiKey').value = config.mimoApiKey || '';
    document.getElementById('apiUrl').value = config.apiUrl || '';
    document.getElementById('voiceSelect').value = config.voice || '冰糖';
    document.getElementById('modelSelect').value = config.model || 'mimo-v2.5-tts';
    document.getElementById('dialectSelect').value = config.dialect || '';
    document.getElementById('styleTag').value = config.styleTag || '';
    document.getElementById('userMessage').value = config.userMessage || '';
    document.getElementById('serverPort').value = config.serverPort || 9966;
    document.getElementById('autoStart').checked = config.autoStart || false;
    document.getElementById('streamMode').checked = !!config.stream;
    document.getElementById('optimizeTextPreview').checked = !!config.optimizeTextPreview;
    document.getElementById('singingMode').checked = !!config.singingMode;
    onModelChange();
}

function onModelChange() {
    var model = document.getElementById('modelSelect').value;
    var voiceSelect = document.getElementById('voiceSelect');
    var voiceGroup = document.getElementById('voiceSelectGroup');
    var userMessage = document.getElementById('userMessage');
    var hint = document.getElementById('userMessageHint');
    var cloneGroup = document.getElementById('voiceCloneGroup');
    var optimizeGroup = document.getElementById('optimizePreviewGroup');
    var singingGroup = document.getElementById('singingGroup');
    var directorBtn = document.getElementById('directorTemplateBtn');

    var isPreset = model === 'mimo-v2.5-tts';
    voiceSelect.disabled = !isPreset;
    voiceGroup.style.display = isPreset ? 'block' : 'none';
    cloneGroup.style.display = model === 'mimo-v2.5-tts-voiceclone' ? 'block' : 'none';
    optimizeGroup.style.display = model === 'mimo-v2.5-tts-voicedesign' ? 'block' : 'none';
    singingGroup.style.display = model === 'mimo-v2.5-tts' ? 'block' : 'none';
    directorBtn.style.display = model === 'mimo-v2.5-tts-voicedesign' ? 'none' : 'block';
    if (model !== 'mimo-v2.5-tts') document.getElementById('singingMode').checked = false;
    if (model !== 'mimo-v2.5-tts-voicedesign') document.getElementById('optimizeTextPreview').checked = false;

    if (model === 'mimo-v2.5-tts-voicedesign') {
        userMessage.placeholder = '描述你想要的音色，如: 年轻男性，磁性嗓音，语速平稳';
        hint.textContent = '音色设计模型：这里填写音色描述，留空则使用默认女声描述；不需要选择预置音色';
    } else if (model === 'mimo-v2.5-tts-voiceclone') {
        userMessage.placeholder = '可选：用自然语言描述朗读风格';
        hint.textContent = '音色复刻模型：朗读风格指令可选；音色来自上方音频样本';
        renderVoiceSample(JSON.parse(Android.getVoiceSampleInfo() || 'null'));
    } else {
        userMessage.placeholder = '如: 用温柔的语气朗读，语速稍慢；也可用导演模式模板';
        hint.textContent = '自然语言控制语音风格，留空则使用默认风格';
    }
}

function renderVoiceSample(info) {
    var el = document.getElementById('voiceSampleInfo');
    if (!info || !info.name) {
        el.textContent = '未选择样本';
        return;
    }
    var mb = (info.sizeBytes / 1024 / 1024).toFixed(2);
    el.textContent = info.name + '（' + mb + ' MB，' + info.mime + '）';
}

function pickVoiceSample() {
    Android.pickVoiceSample();
}

function clearVoiceSample() {
    var info = JSON.parse(Android.clearVoiceSample() || 'null');
    renderVoiceSample(info);
    Android.showToast('已清除音色样本');
}

function onVoiceSampleChanged(info) {
    renderVoiceSample(info);
    if (info && info.name) {
        Android.showToast('已选择音色样本');
    } else {
        Android.showToast('未选择音色样本');
    }
}

function fillDirectorTemplate() {
    document.getElementById('userMessage').value =
        '角色：\n场景：\n指导：\n- 语速与顿挫：\n- 气息与实声：\n- 咬字与情绪：';
    Android.showToast('已填入导演模式模板，请补充内容');
}

function loadVoices() {
    try {
        var voices = JSON.parse(Android.getVoices());
        var select = document.getElementById('voiceSelect');
        select.innerHTML = '';
        voices.forEach(function(v) {
            var opt = document.createElement('option');
            opt.value = v.id;
            opt.textContent = v.name + ' (' + v.gender + ' - ' + v.language + ')';
            select.appendChild(opt);
        });
        if (currentConfig) {
            select.value = currentConfig.voice || '冰糖';
        }
    } catch (e) {
        console.error('Failed to load voices:', e);
    }
}

function collectConfig() {
    return {
        mimoApiKey: document.getElementById('apiKey').value.trim(),
        apiUrl: document.getElementById('apiUrl').value.trim(),
        voice: document.getElementById('voiceSelect').value,
        model: document.getElementById('modelSelect').value,
        dialect: document.getElementById('dialectSelect').value,
        styleTag: document.getElementById('styleTag').value.trim(),
        userMessage: document.getElementById('userMessage').value.trim(),
        serverPort: parseInt(document.getElementById('serverPort').value) || 9966,
        autoStart: document.getElementById('autoStart').checked,
        stream: document.getElementById('streamMode').checked,
        optimizeTextPreview: document.getElementById('optimizeTextPreview').checked,
        singingMode: document.getElementById('singingMode').checked,
        speed: currentConfig ? currentConfig.speed : 5,
        volume: currentConfig ? currentConfig.volume : 5,
        audioFormat: currentConfig ? currentConfig.audioFormat : 'wav'
    };
}

function saveConfig() {
    try {
        var config = collectConfig();
        if (Android.saveConfig(JSON.stringify(config)) === false) return false;
        currentConfig = config;
        updateLegadoRule();
        Android.showToast('配置已保存');
        return true;
    } catch (e) {
        Android.showToast('保存失败: ' + e.message);
        return false;
    }
}

function startService() {
    if (!saveConfig()) return false;
    // 状态由 TtsService.isRunning 回调更新，避免启动失败时界面误显示为运行中
    Android.startService();
    return true;
}

function stopService() {
    Android.stopService();
}

function restartService() {
    if (!saveConfig()) return;
    Android.restartService();
}

function updateServiceUI(running) {
    var badge = document.getElementById('statusBadge');
    var statusText = document.getElementById('serviceStatus');
    var btnStart = document.getElementById('btnStart');
    var btnStop = document.getElementById('btnStop');
    var btnRestart = document.getElementById('btnRestart');
    var serverUrl = document.getElementById('serverUrl');

    if (running) {
        badge.className = 'status-badge running';
        badge.querySelector('.status-text').textContent = '运行中';
        statusText.textContent = '运行中';
        statusText.style.color = '#66bb6a';
        btnStart.disabled = true;
        btnStop.disabled = false;
        btnRestart.disabled = false;
        try {
            serverUrl.textContent = Android.getServerUrl();
        } catch (e) {
            var port = document.getElementById('serverPort').value || 9966;
            serverUrl.textContent = 'http://localhost:' + port;
        }
    } else {
        badge.className = 'status-badge';
        badge.querySelector('.status-text').textContent = '已停止';
        statusText.textContent = '未启动';
        statusText.style.color = '#ef5350';
        btnStart.disabled = false;
        btnStop.disabled = true;
        btnRestart.disabled = true;
        serverUrl.textContent = '-';
    }
}

function onServiceStateChanged(running) {
    updateServiceUI(running);
    if (running && pendingTestTts) {
        pendingTestTts = false;
        if (pendingTestTimer) {
            clearTimeout(pendingTestTimer);
            pendingTestTimer = null;
        }
        testTts();
    }
}

function updateLegadoRule() {
    try {
        var ruleJson = Android.getLegadoRule();
        var rule = JSON.parse(ruleJson);
        document.getElementById('legadoRule').textContent = JSON.stringify(rule, null, 2);
    } catch (e) {
        document.getElementById('legadoRule').textContent = '获取规则失败';
    }
}

function copyLegadoRule() {
    var rule = document.getElementById('legadoRule').textContent;
    if (navigator.clipboard) {
        navigator.clipboard.writeText(rule).then(function() {
            Android.showToast('已复制到剪贴板');
        });
    } else {
        var textarea = document.createElement('textarea');
        textarea.value = rule;
        document.body.appendChild(textarea);
        textarea.select();
        document.execCommand('copy');
        document.body.removeChild(textarea);
        Android.showToast('已复制到剪贴板');
    }
}

function importToLegado() {
    Android.importToLegado();
}

function testTts() {
    var text = document.getElementById('testText').value.trim();
    if (!text) {
        Android.showToast('请输入测试文本');
        return;
    }

    var config = collectConfig();
    if (!config.mimoApiKey) {
        Android.showToast('请先配置 API Key');
        return;
    }

    if (!Android.isServiceRunning()) {
        showConfirmDialog('服务未启动', '是否启动服务并测试合成？', '启动服务', function(ok) {
            if (!ok) return;
            pendingTestTts = true;
            if (!startService()) {
                pendingTestTts = false;
                return;
            }
            if (pendingTestTimer) clearTimeout(pendingTestTimer);
            pendingTestTimer = setTimeout(function() {
                pendingTestTimer = null;
                if (pendingTestTts && !Android.isServiceRunning()) {
                    pendingTestTts = false;
                    Android.showToast('服务启动失败，请检查端口占用或查看日志');
                }
            }, 5000);
        });
        return;
    }

    runTestTts(text, config);
}

function runTestTts(text, config) {
    var btn = document.getElementById('btnTest');
    btn.disabled = true;
    btn.textContent = '合成中...';
    try {
        Android.testTts(text, JSON.stringify(config));
    } catch (e) {
        onTestError(e && e.message ? e.message : String(e));
    }
}

function showConfirmDialog(title, message, okText, callback) {
    confirmCallback = callback;
    document.getElementById('confirmTitle').textContent = title;
    document.getElementById('confirmMessage').textContent = message;
    document.getElementById('confirmOkBtn').textContent = okText;
    document.getElementById('confirmModal').style.display = 'flex';
    try {
        document.getElementById('confirmOkBtn').focus();
    } catch (e) {}
}

function resolveConfirm(ok) {
    document.getElementById('confirmModal').style.display = 'none';
    var callback = confirmCallback;
    confirmCallback = null;
    if (callback) callback(ok);
}

function onTestResult(fileUrl) {
    var player = document.getElementById('audioPlayer');
    var container = document.getElementById('audioPlayerContainer');
    player.src = fileUrl;
    container.style.display = 'block';
    player.play();
    var btn = document.getElementById('btnTest');
    btn.disabled = false;
    btn.textContent = '测试合成';
    Android.showToast('合成成功');
}

function onTestError(errorMessage) {
    var btn = document.getElementById('btnTest');
    btn.disabled = false;
    btn.textContent = '测试合成';
    Android.showToast('合成失败: ' + errorMessage);
}

function toggleApiKeyVisibility() {
    var input = document.getElementById('apiKey');
    var icon = document.getElementById('eyeIcon');
    if (input.type === 'password') {
        input.type = 'text';
        icon.textContent = '🔒';
    } else {
        input.type = 'password';
        icon.textContent = '👁';
    }
}

function onVoiceChange() {
    updateLegadoRule();
}

function requestBatteryOptimization() {
    Android.requestBatteryOptimization();
}

function onLogsUpdate(logsJson) {
    try {
        var logs;
        if (typeof logsJson === 'string') {
            logs = JSON.parse(logsJson);
        } else {
            logs = logsJson;
        }
        var key = JSON.stringify(logs || []);
        if (key === lastLogsKey) return;
        lastLogsKey = key;
        var container = document.getElementById('logContainer');
        if (!logs || logs.length === 0) {
            container.innerHTML = '<div class="log-empty">暂无日志</div>';
            return;
        }
        container.innerHTML = logs.map(function(log) {
            var isError = log.toLowerCase().indexOf('error') >= 0 || log.toLowerCase().indexOf('fail') >= 0;
            var isSuccess = log.toLowerCase().indexOf('started') >= 0 || log.toLowerCase().indexOf('ready') >= 0 || log.toLowerCase().indexOf('success') >= 0;
            var cls = isError ? 'error' : (isSuccess ? 'success' : '');
            return '<div class="log-entry"><span class="log-msg ' + cls + '">' + escapeHtml(log) + '</span></div>';
        }).join('');
    } catch (e) {
    }
}

function clearLogs() {
    Android.clearLogs();
    lastLogsKey = '';
    document.getElementById('logContainer').innerHTML = '<div class="log-empty">暂无日志</div>';
}

function escapeHtml(text) {
    var div = document.createElement('div');
    div.textContent = text;
    return div.innerHTML;
}

document.addEventListener('DOMContentLoaded', init);
