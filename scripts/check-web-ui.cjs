const fs = require('fs');
const path = require('path');
const vm = require('vm');
const assert = require('assert');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/web/index.html'), 'utf8');
const appJs = fs.readFileSync(path.join(root, 'app/src/main/assets/web/js/app.js'), 'utf8');

const requiredIds = [
  'apiKey', 'apiUrl', 'voiceSelect', 'voiceSelectGroup', 'modelSelect', 'dialectSelect', 'styleTag',
  'userMessage', 'userMessageHint', 'serverPort', 'autoStart', 'streamMode',
  'optimizeTextPreview', 'optimizePreviewGroup', 'singingMode', 'singingGroup',
  'voiceCloneGroup', 'voiceSampleInfo', 'directorTemplateBtn', 'testText', 'btnTest',
  'legadoRule', 'logContainer', 'statusBadge', 'serviceStatus', 'btnStart', 'btnStop',
  'btnRestart', 'serverUrl', 'audioPlayer', 'audioPlayerContainer', 'eyeIcon',
  'einkToggle', 'refreshLogsBtn', 'confirmModal', 'confirmTitle', 'confirmMessage',
  'confirmCancelBtn', 'confirmOkBtn'
];

const htmlIds = new Set([...html.matchAll(/id="([^"]+)"/g)].map((m) => m[1]));
for (const id of requiredIds) {
  assert.ok(htmlIds.has(id), 'index.html missing id: ' + id);
}
assert.ok(html.indexOf('id="apiUrl"') < html.indexOf('id="apiKey"'), 'apiUrl should come before apiKey');
assert.ok(html.indexOf('id="modelSelect"') < html.indexOf('id="voiceSelect"'), 'modelSelect should come before voiceSelect');

function makeClassList() {
  const set = new Set();
  return {
    add(c) { set.add(c); },
    remove(c) { set.delete(c); },
    contains(c) { return set.has(c); },
    toggle(c, force) {
      const on = force === undefined ? !set.has(c) : !!force;
      if (on) set.add(c); else set.delete(c);
      return on;
    }
  };
}

const elements = new Map();
function makeElement(id) {
  const children = [];
  return {
    id, value: '', textContent: '', innerHTML: '', disabled: false, checked: false,
    placeholder: '', className: '', style: {}, children, attributes: {},
    appendChild(child) { children.push(child); },
    querySelector() { return elements.get('__statusText'); },
    select() {}, focus() {},
    setAttribute(name, value) { this.attributes[name] = String(value); },
    getAttribute(name) { return Object.prototype.hasOwnProperty.call(this.attributes, name) ? this.attributes[name] : null; }
  };
}
elements.set('__statusText', makeElement('__statusText'));
for (const id of htmlIds) elements.set(id, makeElement(id));

const documentElement = { classList: makeClassList() };
const storage = {};
const localStorage = {
  getItem(key) { return Object.prototype.hasOwnProperty.call(storage, key) ? storage[key] : null; },
  setItem(key, value) { storage[key] = String(value); }
};
let nextTimerId = 1;
const activeTimers = new Map();
let logsValue = '[]';
let getLogsCalls = 0;
let serviceRunning = false;

const listeners = {};
const calls = [];
let voiceSample = null;
const document = {
  documentElement,
  getElementById(id) {
    if (!elements.has(id)) throw new Error('missing element: ' + id);
    return elements.get(id);
  },
  createElement(tag) {
    const el = makeElement('__created_' + tag);
    if (tag === 'div') {
      Object.defineProperty(el, 'innerHTML', {
        get() {
          return String(el.textContent).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
        }
      });
    }
    return el;
  },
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
  isServiceRunning() { return serviceRunning; },
  saveConfig(json) { calls.push(['saveConfig', json]); return true; },
  startService() { calls.push(['startService']); },
  stopService() { calls.push(['stopService']); },
  restartService() { calls.push(['restartService']); },
  getLogs() { getLogsCalls++; return logsValue; },
  clearLogs() { calls.push(['clearLogs']); },
  setEinkMode(enabled) { calls.push(['setEinkMode', enabled]); },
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
  document, Android, console, navigator: {}, localStorage,
  setInterval: (fn, ms) => { const id = nextTimerId++; activeTimers.set(id, ms); return id; },
  clearInterval: (id) => { activeTimers.delete(id); },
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

// 0. E-ink mode defaults off; toggling persists, updates bridge and log polling
assert.strictEqual(documentElement.classList.contains('eink'), false);
assert.strictEqual(elements.get('einkToggle').textContent, '墨水屏模式：关');
assert.strictEqual(elements.get('einkToggle').getAttribute('aria-pressed'), 'false');
assert.ok(calls.some((c) => c[0] === 'setEinkMode' && c[1] === false), 'initial setEinkMode(false) missing');
assert.strictEqual(activeTimers.size, 1);
assert.strictEqual([...activeTimers.values()][0], 2000);

ctx.toggleEinkMode();
assert.strictEqual(documentElement.classList.contains('eink'), true);
assert.strictEqual(storage.einkMode, '1');
assert.strictEqual(elements.get('einkToggle').textContent, '墨水屏模式：开');
assert.strictEqual(elements.get('einkToggle').getAttribute('aria-pressed'), 'true');
assert.strictEqual(calls.filter((c) => c[0] === 'setEinkMode').pop()[1], true);
assert.strictEqual(activeTimers.size, 0, 'log polling should stop in e-ink mode');

logsValue = JSON.stringify(['[10:00:00] MiMo TTS Reader ready']);
const logsBefore = getLogsCalls;
ctx.refreshLogs();
assert.strictEqual(getLogsCalls, logsBefore + 1);
assert.ok(elements.get('logContainer').innerHTML.includes('ready'));
elements.get('logContainer').innerHTML = 'sentinel';
ctx.onLogsUpdate(logsValue);
assert.strictEqual(elements.get('logContainer').innerHTML, 'sentinel', 'unchanged logs should not rewrite DOM');
logsValue = JSON.stringify(['[10:00:01] Server started on port 9966']);
ctx.refreshLogs();
assert.ok(elements.get('logContainer').innerHTML.includes('Server started'));

ctx.toggleEinkMode();
assert.strictEqual(documentElement.classList.contains('eink'), false);
assert.strictEqual(storage.einkMode, '0');
assert.strictEqual(elements.get('einkToggle').textContent, '墨水屏模式：关');
assert.strictEqual(elements.get('einkToggle').getAttribute('aria-pressed'), 'false');
assert.strictEqual(calls.filter((c) => c[0] === 'setEinkMode').pop()[1], false);
assert.strictEqual(activeTimers.size, 1, 'log polling should resume when e-ink mode is off');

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
serviceRunning = true;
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

// 2b. Not-running service shows in-page modal, starts service after confirm, then auto-runs the test
serviceRunning = false;
const startCallsBefore = calls.filter((c) => c[0] === 'startService').length;
const testCallsBefore = calls.filter((c) => c[0] === 'testTts').length;
elements.get('btnTest').textContent = '测试合成';
elements.get('btnTest').disabled = false;
assert.strictEqual(elements.get('confirmModal').style.display, undefined);
ctx.testTts();
assert.strictEqual(elements.get('confirmModal').style.display, 'flex');
assert.ok(elements.get('confirmMessage').textContent.includes('启动服务'));
assert.strictEqual(calls.filter((c) => c[0] === 'startService').length, startCallsBefore, 'service must not start before confirm');
assert.strictEqual(elements.get('btnTest').textContent, '测试合成');
ctx.resolveConfirm(true);
assert.strictEqual(elements.get('confirmModal').style.display, 'none');
assert.strictEqual(calls.filter((c) => c[0] === 'startService').length, startCallsBefore + 1);
assert.strictEqual(calls.filter((c) => c[0] === 'testTts').length, testCallsBefore, 'test should wait for service');
assert.strictEqual(elements.get('btnTest').textContent, '测试合成');
assert.strictEqual(elements.get('btnTest').disabled, false);
serviceRunning = true;
ctx.onServiceStateChanged(true);
assert.strictEqual(calls.filter((c) => c[0] === 'testTts').length, testCallsBefore + 1, 'test should auto-run after service starts');
assert.strictEqual(elements.get('btnTest').textContent, '合成中...');
assert.strictEqual(elements.get('btnTest').disabled, true);
ctx.onTestError('boom');
assert.strictEqual(elements.get('btnTest').textContent, '测试合成');
assert.strictEqual(elements.get('btnTest').disabled, false);

// 2c. Cancelling the modal leaves the button untouched and does not start service
serviceRunning = false;
const startsBeforeCancel = calls.filter((c) => c[0] === 'startService').length;
ctx.testTts();
assert.strictEqual(elements.get('confirmModal').style.display, 'flex');
ctx.resolveConfirm(false);
assert.strictEqual(elements.get('confirmModal').style.display, 'none');
assert.strictEqual(calls.filter((c) => c[0] === 'startService').length, startsBeforeCancel);
assert.strictEqual(elements.get('btnTest').textContent, '测试合成');
serviceRunning = true;

// 3. Model-driven visibility
elements.get('modelSelect').value = 'mimo-v2.5-tts-voicedesign';
ctx.onModelChange();
assert.strictEqual(elements.get('voiceSelect').disabled, true);
assert.strictEqual(elements.get('voiceSelectGroup').style.display, 'none');
assert.strictEqual(elements.get('optimizePreviewGroup').style.display, 'block');
assert.strictEqual(elements.get('singingGroup').style.display, 'none');
assert.strictEqual(elements.get('voiceCloneGroup').style.display, 'none');
assert.strictEqual(elements.get('directorTemplateBtn').style.display, 'none');

voiceSample = { name: 'voice.wav', sizeBytes: 2048, mime: 'audio/wav' };
elements.get('modelSelect').value = 'mimo-v2.5-tts-voiceclone';
ctx.onModelChange();
assert.strictEqual(elements.get('voiceCloneGroup').style.display, 'block');
assert.strictEqual(elements.get('voiceSelect').disabled, true);
assert.strictEqual(elements.get('voiceSelectGroup').style.display, 'none');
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
assert.strictEqual(elements.get('voiceSelectGroup').style.display, 'block');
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
assert.strictEqual(elements.get('voiceSelectGroup').style.display, 'none');
assert.strictEqual(elements.get('singingGroup').style.display, 'none');

// 7. saveConfig collects checked values
ctx.saveConfig();
const saveCall = calls.filter((c) => c[0] === 'saveConfig').pop();
const saved = JSON.parse(saveCall[1]);
assert.strictEqual(saved.stream, true);
assert.strictEqual(saved.model, 'mimo-v2.5-tts-voiceclone');

// 8. Inline head script applies a persisted e-ink preference before app.js runs
const inlineScript = html.match(/<script>([\s\S]*?)<\/script>/);
assert.ok(inlineScript, 'inline e-ink script missing');
const early = { classes: makeClassList(), einkCalls: [] };
const earlyCtx = {
  document: { documentElement: { classList: early.classes } },
  localStorage: { getItem: (k) => (k === 'einkMode' ? '1' : null) },
  Android: { setEinkMode: (v) => early.einkCalls.push(v) }
};
vm.createContext(earlyCtx);
vm.runInContext(inlineScript[1], earlyCtx);
assert.strictEqual(early.classes.contains('eink'), true);
assert.deepStrictEqual(early.einkCalls, [true]);

console.log('web-ui check OK');
