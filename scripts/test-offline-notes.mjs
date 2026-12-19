import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

const html = fs.readFileSync(new URL('../index.html', import.meta.url), 'utf8');
const scripts = [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)];
assert.equal(scripts.length, 1, 'expected exactly one inline app script');
const appScript = scripts[0][1];

class ElementMock {
  constructor(id = '') {
    this.id = id;
    this.value = '';
    this.textContent = '';
    this.innerHTML = '';
    this.hidden = ['memory', 'batchTrack', 'updateBanner', 'checkAppUpdate'].includes(id);
    this.disabled = false;
    this.style = {};
    this.children = [];
    this.listeners = {};
    this.attributes = {};
    this.files = [];
    this.scrollHeight = 0;
    this.scrollTop = 0;
    this.className = '';
    if (id === 'learningRate') this.value = '0.08';
  }

  addEventListener(type, handler) { this.listeners[type] = handler; }
  appendChild(child) { this.children.push(child); this.scrollHeight = this.children.length; return child; }
  append(...children) { children.forEach(child => this.appendChild(child)); }
  replaceChildren(...children) { this.children = children; this.scrollHeight = children.length; }
  setAttribute(name, value) { this.attributes[name] = value; }
  remove() { this.removed = true; }
  click() {
    this.clicked = true;
    return this.listeners.click?.({ target: this });
  }
}

const elementIds = [...new Set([...html.matchAll(/\bid="([^"]+)"/g)].map(match => match[1]))];

function createApp(seed = {}) {
  const elements = new Map(elementIds.map(id => [id, new ElementMock(id)]));
  const storage = { ...seed };
  let lastBlob = null;
  const body = new ElementMock('body');
  const windowMock = {
    addEventListener() {},
    matchMedia: () => ({ matches: false }),
    setInterval() {},
    location: { reload() {} }
  };
  const documentMock = {
    body,
    visibilityState: 'visible',
    addEventListener() {},
    getElementById: id => elements.get(id) || null,
    createElement: tag => new ElementMock(tag)
  };
  class BlobMock {
    constructor(parts, options) { this.parts = parts; this.type = options.type; }
  }
  const context = {
    document: documentMock,
    window: windowMock,
    navigator: { userAgent: 'test', platform: 'test', maxTouchPoints: 0 },
    localStorage: {
      getItem: key => storage[key] ?? null,
      setItem: (key, value) => { storage[key] = value; },
      removeItem: key => { delete storage[key]; }
    },
    confirm: () => true,
    setTimeout: callback => callback(),
    console,
    Math,
    Number,
    Array,
    Set,
    Map,
    Float64Array,
    JSON,
    Error,
    Blob: BlobMock,
    URL: {
      createObjectURL: blob => { lastBlob = blob; return 'blob:test'; },
      revokeObjectURL() {}
    }
  };
  vm.createContext(context);
  vm.runInContext(appScript, context, { timeout: 5000 });
  const api = vm.runInContext(`({
    addDocument, searchDocuments, predict, ask, validBrain, splitDocumentText,
    removeDocument, clearDocuments, importDocumentFile, exportBrain,
    parseDeviceCommand, setupDeviceControls,
    getDeviceControlPlugin: () => deviceControlPlugin,
    getBrain: () => brain,
    get brain() { return brain; }
  })`, context);
  return { api, context, elements, storage, body, get lastBlob() { return lastBlob; } };
}

const app = createApp();
const { api, context, elements, storage } = app;
const startingMemory = api.brain.memory.length;
const startingSteps = api.brain.steps;

const imported = api.addDocument(
  'Plant biology',
  'Photosynthesis converts light energy into chemical energy. In plants, it occurs inside chloroplasts, which contain chlorophyll.'
);
assert.equal(imported.ok, true, imported.message);
assert.equal(api.brain.memory.length, startingMemory, 'notes must not invent Q&A examples');
assert.equal(api.brain.steps, startingSteps, 'notes import must not pretend to train neural weights');
assert.equal(api.brain.documents.length, 1);
assert.ok(imported.message.includes('passages'));

const match = api.searchDocuments('Where does photosynthesis occur?');
assert.ok(match, 'relevant note query should find a passage');
assert.equal(match.title, 'Plant biology');
assert.ok(match.text.includes('chloroplasts'));
assert.equal(api.predict('Where does photosynthesis occur?').kind, 'document');
assert.equal(api.searchDocuments('quantum finance transaction'), null, 'unrelated query should abstain');

api.ask('Where does photosynthesis occur?');
const answerBubble = elements.get('chat').children.find(child => child.className === 'bubble ai');
assert.ok(answerBubble?.textContent.includes('From “Plant biology”'));
assert.ok(answerBubble?.textContent.includes('chloroplasts'));
assert.equal(elements.get('correct').disabled, true, 'document passages must not use Q&A feedback controls');

const persisted = JSON.parse(storage.seed_zero_hybrid_v1);
assert.equal(persisted.documents.length, 1, 'imported notes should persist in local storage and backups');
assert.equal(api.validBrain({ ...persisted, documents: undefined }), true, 'old brain format without documents remains valid');
assert.equal(api.validBrain({ ...persisted, documents: [{ title: 'bad', chunks: ['x'.repeat(701)] }] }), false, 'oversized passages must be rejected');
assert.equal(api.validBrain({ ...persisted, documents: [{ title: 'bad', chunks: Array(358).fill('x'.repeat(700)) }] }), false, 'oversized documents must be rejected even when split into valid-sized passages');
assert.ok(api.splitDocumentText(('A long passage stays readable when imported.\n\n').repeat(150)).every(chunk => chunk.length <= 700));

context.FileReader = class FileReaderMock {
  readAsText(file) { this.result = file.content; this.onload(); }
};
api.importDocumentFile({ name: 'travel.md', type: 'text/markdown', size: 28, content: 'Gaborone is in Botswana.' });
assert.equal(api.brain.documents.length, 2, 'Markdown file import should add another local note');
assert.equal(api.brain.documents[1].title, 'travel');
api.importDocumentFile({ name: 'private.pdf', type: 'application/pdf', size: 10, content: 'not text' });
assert.equal(api.brain.documents.length, 2, 'unsupported document types must be rejected');
assert.ok(elements.get('documentStatus').textContent.includes('Choose a .txt or .md'));

api.exportBrain();
assert.equal(app.lastBlob.type, 'application/json');
const download = app.body.children.at(-1);
assert.equal(download.clicked, true, 'Export brain should trigger a JSON download');
assert.match(download.download, /^SEED-ZERO-.*\.json$/);
const backupText = app.lastBlob.parts.join('');
const backupBrain = JSON.parse(backupText);
assert.equal(backupBrain.documents.length, 2, 'Export brain must include imported notes');
assert.equal(backupBrain.documents[0].title, 'Plant biology');

const restoreApp = createApp();
restoreApp.api.addDocument('Temporary note', 'This should be replaced by the imported backup.');
restoreApp.context.FileReader = class FileReaderMock {
  readAsText(file) { this.result = file.content; this.onload(); }
};
const restoreInput = restoreApp.elements.get('file');
restoreInput.files = [{ name: 'brain.json', size: backupText.length, content: backupText }];
restoreInput.listeners.change.call(restoreInput);
assert.equal(restoreApp.api.getBrain().documents.length, 2, 'restoring a backup should replace and recover imported notes');
assert.equal(restoreApp.api.getBrain().documents[0].title, 'Plant biology');
assert.ok(restoreApp.api.searchDocuments('Where does photosynthesis occur?')?.text.includes('chloroplasts'));
assert.equal(JSON.parse(restoreApp.storage.seed_zero_hybrid_v1).documents.length, 2, 'restored notes should persist locally');
assert.ok(restoreApp.elements.get('documentList').children.some(item => item.children[0]?.children[0]?.textContent === 'Plant biology'));

const removeButton = elements.get('documentList').children[0].children[1];
removeButton.click();
assert.equal(api.brain.documents.length, 1, 'the document management button should remove a note');
assert.equal(JSON.parse(storage.seed_zero_hybrid_v1).documents.length, 1, 'removal should persist');
api.clearDocuments();
assert.equal(api.brain.documents.length, 0);
assert.equal(JSON.parse(storage.seed_zero_hybrid_v1).documents.length, 0, 'clear should persist');

const initialBrain = vm.runInContext('JSON.stringify(createBrain())', context);
const legacyBrain = JSON.parse(initialBrain);
delete legacyBrain.documents;
const legacyApp = createApp({ seed_zero_hybrid_v1: JSON.stringify(legacyBrain) });
assert.deepEqual(Array.from(legacyApp.api.getBrain().documents), [], 'existing v1 brain should migrate with an empty notes library');

const localAIApp = createApp();
let generationRequest = null;
localAIApp.context.localAIForTest = {
  async generate(request) {
    generationRequest = request;
    return { text: 'A friendly reply generated by the local model.' };
  },
  async stop() { return { stopping: false }; }
};
vm.runInContext('localAIPlugin = localAIForTest; localAIModelImported = true;', localAIApp.context);
const beforeModelMemory = localAIApp.api.getBrain().memory.length;
localAIApp.api.ask('Tell me something new.');
await new Promise(resolve => setTimeout(resolve, 0));
const generatedBubble = localAIApp.elements.get('chat').children.filter(child => child.className === 'bubble ai').at(-1);
assert.equal(generationRequest.question, 'Tell me something new.');
assert.equal(generatedBubble.textContent, 'A friendly reply generated by the local model.');
assert.equal(localAIApp.api.getBrain().memory.length, beforeModelMemory, 'model inference must not silently train or replace the learned brain');
assert.ok(localAIApp.elements.get('score').textContent.includes('generated offline'));
assert.equal(JSON.parse(localAIApp.storage.seed_zero_local_ai_history_v1).length, 1, 'local AI chat history should persist separately from the learned brain');

const unavailableAIApp = createApp();
let unavailableGenerationCalled = false;
unavailableAIApp.context.localAIForTest = {
  async generate() { unavailableGenerationCalled = true; return { text: 'unexpected' }; }
};
vm.runInContext('localAIPlugin = localAIForTest; localAIModelImported = true; localAIEngineAvailable = false;', unavailableAIApp.context);
unavailableAIApp.api.ask('Tell me something new.');
assert.equal(unavailableGenerationCalled, false, 'the app must not call native generation when the engine is unavailable');
assert.ok(unavailableAIApp.elements.get('score').textContent.includes('unavailable'));

const batteryCommand = localAIApp.api.parseDeviceCommand('How much battery is left?');
assert.equal(batteryCommand.type, 'status');
assert.equal(batteryCommand.field, 'battery');
const storageCommand = localAIApp.api.parseDeviceCommand('Free storage');
assert.equal(storageCommand.field, 'storage');
const volumeCommand = localAIApp.api.parseDeviceCommand('Set media volume to 80%');
assert.equal(volumeCommand.action.type, 'volume');
assert.equal(volumeCommand.action.percent, 80);
const alarmCommand = localAIApp.api.parseDeviceCommand('Set an alarm for 7:30 AM');
assert.equal(alarmCommand.action.type, 'alarm');
assert.equal(alarmCommand.action.hour, 7);
assert.equal(alarmCommand.action.minute, 30);
assert.equal(localAIApp.api.parseDeviceCommand('Pause the music').type, 'unsupported-media');
assert.equal(localAIApp.api.parseDeviceCommand('Set brightness to 2%').type, 'error');

const browserDeviceApp = createApp();
await browserDeviceApp.api.ask('Open camera');
const browserActionReply = browserDeviceApp.elements.get('chat').children.find(child => child.className === 'bubble ai');
assert.ok(browserActionReply?.textContent.includes('installed Seed Zero Android app'));

const nativeDeviceApp = createApp();
const deviceActions = [];
const mockDevicePlugin = {
  async getStatus() {
    return {
      batteryPercent: 82,
      batteryTemperatureC: 31.5,
      batteryCharging: true,
      availableBytes: 2 * 1024 * 1024 * 1024,
      totalBytes: 16 * 1024 * 1024 * 1024,
      volumePercent: 40,
      brightnessPercent: 55,
      flashlightEnabled: false
    };
  },
  async setFlashlight(options) {
    deviceActions.push('flashlight:' + options.enabled);
    return { enabled: options.enabled };
  },
  async setVolume(options) { deviceActions.push('volume:' + options.percent); return { percent: options.percent }; },
  async setBrightness(options) { deviceActions.push('brightness:' + options.percent); return { percent: options.percent }; },
  async openTarget(options) { deviceActions.push('open:' + options.target); },
  async setAlarm(options) { deviceActions.push('alarm:' + options.hour + ':' + options.minute); }
};
const androidCapacitor = {
  isNativePlatform: () => true,
  getPlatform: () => 'android',
  registerPlugin: name => {
    assert.equal(name, 'DeviceControl');
    return mockDevicePlugin;
  }
};
await nativeDeviceApp.api.setupDeviceControls(androidCapacitor);
assert.equal(nativeDeviceApp.elements.get('deviceBatteryValue').textContent, '82%');
assert.equal(nativeDeviceApp.elements.get('deviceStorageValue').textContent, '2.0 GB free');
await nativeDeviceApp.api.ask('Turn on flashlight');
const confirmation = nativeDeviceApp.elements.get('chat').children.find(child => child.className === 'action-confirmation');
assert.ok(confirmation, 'chat device actions should ask for explicit confirmation');
assert.deepEqual(deviceActions, [], 'parsing a chat action must not operate the device');
const runAction = confirmation.children[1].children[0];
await runAction.click();
assert.deepEqual(deviceActions, ['flashlight:true']);
assert.equal(confirmation.attributes['data-state'], 'complete');
assert.ok(confirmation.children[0].children[1].textContent.includes('turned on'));

console.log('Tests passed: notes import/retrieval, Q&A preservation, backup/restore, local AI fallback, and explicit Android device-control intents.');
