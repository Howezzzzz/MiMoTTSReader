const fs = require('fs');
const path = require('path');
const vm = require('vm');
const assert = require('assert');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/web/index.html'), 'utf8');
const appJs = fs.readFileSync(path.join(root, 'app/src/main/assets/web/js/app.js'), 'utf8');

const requiredIds = [
  'apiKey', 'apiUrl', 'voiceSelect', 'modelSelect', 'dialectSelect', 'styleTag',
  'userMessage', 'userMessageHint', 'serverPort', 'autoStart', 'streamMode',
  'optimizeTextPreview', 'optimizePreviewGroup', 'singingMode', 'singingGroup',
  'voiceCloneGroup', 'voiceSampleInfo', 'directorTemplateBtn', 'testText', 'btnTest',
  'legadoRule', 'logContainer', 'statusBadge', 'serviceStatus', 'btnStart', 'btnStop',
  'btnRestart', 'serverUrl', 'audioPlayer', 'audioPlayerContainer', 'eyeIcon'
];

const htmlIds = new Set([...html.matchAll(/id="([^"]+)"/g)].map((m) => m[1]));
for (const id of requiredIds) {
  assert.ok(htmlIds.has(id), 'index.html missing id: ' + id);
}

const elements = new Map();
function makeElement(id) {
  const children = [];
  return {
    id, value: '', textContent: '', innerHTML: '', disabled: false, checked: false,
    placeholder: '', className: '', style: {}, children,
    appendChild(child) { children.push(child); },
    querySelector() { return elements.get('__statusText'); },
    select() {}, focus() {}
  };
}
elements.set('__statusText', makeElement('__statusText'));
for (const id of htmlIds) elements.set(id, makeElement(id));

const listeners = {};
const calls = [];
let voiceSample = null;
const document = {
  getElementById(id) {
    if (!elements.has(id)) throw new Error('missing element: ' + id);
    return elements.get(id);
  },
  createElement(tag) { return makeElement('__created_' + tag); },
  addEventListener(ev, fn) { listeners[ev] = fn; },
  body: { appendChild() {}, removeChild() {} },
  execCommand() {}
};

const Android = {
  getConfig() {
    return JSON.stringify({
      mimoApiKey: '', apiUrl: '', voice: '冰糖', model: 'mimo-v2.5-tts', dialect: '',
      styleTag: '', userMessage: '', serverPort: 9966, autoStart: false,
      stream: false, optimizeTextPreview: false, singingMode: false
    });
  },
  getVoices() { return JSON.stringify([{ id: '冰糖', name: '冰糖', gender: '女性', language: '中文' }]); },
  getLegadoRule() { return JSON.stringify({ url: 'http://localhost:9966/api/reader/tts/stream' }); },
  isServiceRunning() { return false; },
  saveConfig(json) { calls.push(['saveConfig', json]); return true; },
  startService() { calls.push(['startService']); },
  stopService() { calls.push(['stopService']); },
  restartService() { calls.push(['restartService']); },
  getLogs() { return '[]'; },
  clearLogs() { calls.push(['clearLogs']); },
  testTts(text, configJson) { calls.push(['testTts', text, configJson]); },
  getVoiceSampleInfo() { calls.push(['getVoiceSampleInfo']); return JSON.stringify(voiceSample); },
  pickVoiceSample() { calls.push(['pickVoiceSample']); },
  clearVoiceSample() { calls.push(['clearVoiceSample']); voiceSample = null; return JSON.stringify(voiceSample); },
  showToast(msg) { calls.push(['toast', msg]); },
  requestBatteryOptimization() {},
  getServerUrl() { return 'http://localhost:9966'; },
  importToLegado() {}
};

const ctx = {
  document, Android, console, navigator: {},
  setInterval: () => 1, clearInterval: () => {},
  setTimeout: () => 1, clearTimeout: () => {},
  JSON, parseInt, Math, Date, String, Number, Object, Array
};
vm.createContext(ctx);
vm.runInContext(appJs, ctx, { filename: 'app.js' });
listeners.DOMContentLoaded();

function assertLastToast(text) {
  const toasts = calls.filter((c) => c[0] === 'toast');
  assert.ok(toasts.length > 0 && toasts[toasts.length - 1][1].includes(text), 'expected toast: ' + text);
}

// 1. collectConfig includes new flags + apiUrl
elements.get('apiUrl').value = ' https://token-plan.example/v1/chat/completions ';
elements.get('streamMode').checked = true;
elements.get('optimizeTextPreview').checked = true;
elements.get('singingMode').checked = true;
let config = ctx.collectConfig();
assert.strictEqual(config.apiUrl, 'https://token-plan.example/v1/chat/completions');
assert.strictEqual(config.stream, true);
assert.strictEqual(config.optimizeTextPreview, true);
assert.strictEqual(config.singingMode, true);

// 2. testTts passes unsaved form values
elements.get('apiKey').value = 'sk-test-unsaved';
elements.get('testText').value = '测试文本';
ctx.testTts();
const testCall = calls.find((c) => c[0] === 'testTts');
assert.ok(testCall, 'testTts not called');
assert.strictEqual(testCall[1], '测试文本');
const sent = JSON.parse(testCall[2]);
assert.strictEqual(sent.mimoApiKey, 'sk-test-unsaved');
assert.strictEqual(sent.apiUrl, 'https://token-plan.example/v1/chat/completions');
assert.strictEqual(sent.stream, true);

// 3. Model-driven visibility
elements.get('modelSelect').value = 'mimo-v2.5-tts-voicedesign';
ctx.onModelChange();
assert.strictEqual(elements.get('voiceSelect').disabled, true);
assert.strictEqual(elements.get('optimizePreviewGroup').style.display, 'block');
assert.strictEqual(elements.get('singingGroup').style.display, 'none');
assert.strictEqual(elements.get('voiceCloneGroup').style.display, 'none');
assert.strictEqual(elements.get('directorTemplateBtn').style.display, 'none');

voiceSample = { name: 'voice.wav', sizeBytes: 2048, mime: 'audio/wav' };
elements.get('modelSelect').value = 'mimo-v2.5-tts-voiceclone';
ctx.onModelChange();
assert.strictEqual(elements.get('voiceCloneGroup').style.display, 'block');
assert.strictEqual(elements.get('voiceSelect').disabled, true);
assert.strictEqual(elements.get('optimizePreviewGroup').style.display, 'none');
assert.strictEqual(elements.get('singingGroup').style.display, 'none');
assert.strictEqual(elements.get('directorTemplateBtn').style.display, 'block');
assert.ok(calls.some((c) => c[0] === 'getVoiceSampleInfo'), 'getVoiceSampleInfo not called');
assert.ok(elements.get('voiceSampleInfo').textContent.includes('voice.wav'));

elements.get('modelSelect').value = 'mimo-v2.5-tts';
ctx.onModelChange();
assert.strictEqual(elements.get('voiceCloneGroup').style.display, 'none');
assert.strictEqual(elements.get('optimizePreviewGroup').style.display, 'none');
assert.strictEqual(elements.get('singingGroup').style.display, 'block');
assert.strictEqual(elements.get('voiceSelect').disabled, false);
assert.strictEqual(elements.get('directorTemplateBtn').style.display, 'block');

// 3b. Switching models clears options unsupported by the new model
elements.get('singingMode').checked = true;
elements.get('optimizeTextPreview').checked = true;
elements.get('modelSelect').value = 'mimo-v2.5-tts-voicedesign';
ctx.onModelChange();
assert.strictEqual(elements.get('singingMode').checked, false);
assert.strictEqual(elements.get('optimizeTextPreview').checked, true);
elements.get('modelSelect').value = 'mimo-v2.5-tts-voiceclone';
ctx.onModelChange();
assert.strictEqual(elements.get('optimizeTextPreview').checked, false);
var cloneConfig = ctx.collectConfig();
assert.strictEqual(cloneConfig.singingMode, false);
assert.strictEqual(cloneConfig.optimizeTextPreview, false);

// 4. Voice sample callbacks and clear
ctx.onVoiceSampleChanged({ name: 'a.mp3', sizeBytes: 1048576, mime: 'audio/mpeg' });
assert.ok(elements.get('voiceSampleInfo').textContent.includes('a.mp3'));
assert.ok(elements.get('voiceSampleInfo').textContent.includes('1.00 MB'));
ctx.pickVoiceSample();
assert.ok(calls.some((c) => c[0] === 'pickVoiceSample'));
ctx.clearVoiceSample();
assert.ok(calls.some((c) => c[0] === 'clearVoiceSample'));
assert.strictEqual(elements.get('voiceSampleInfo').textContent, '未选择样本');

// 5. Director template
ctx.fillDirectorTemplate();
assert.ok(elements.get('userMessage').value.startsWith('角色：'));
assert.ok(elements.get('userMessage').value.includes('语速与顿挫'));

// 6. Old voiceclone config is preserved and supported now
ctx.fillForm({
  mimoApiKey: '', apiUrl: '', voice: '冰糖', model: 'mimo-v2.5-tts-voiceclone', dialect: '',
  styleTag: '', userMessage: '', serverPort: 9966, autoStart: false,
  stream: true, optimizeTextPreview: false, singingMode: false
});
assert.strictEqual(elements.get('modelSelect').value, 'mimo-v2.5-tts-voiceclone');
assert.strictEqual(elements.get('streamMode').checked, true);
assert.strictEqual(elements.get('voiceCloneGroup').style.display, 'block');
assert.strictEqual(elements.get('singingGroup').style.display, 'none');

// 7. saveConfig collects checked values
ctx.saveConfig();
const saveCall = calls.filter((c) => c[0] === 'saveConfig').pop();
const saved = JSON.parse(saveCall[1]);
assert.strictEqual(saved.stream, true);
assert.strictEqual(saved.model, 'mimo-v2.5-tts-voiceclone');

console.log('web-ui check OK');
