'use strict';
/**
 * Der Player (src/main/player.js) ohne Electron: Fenster aus Attrappen, der mpv-Simulator (test/fake-mpv.js) als Kindprozess und der Testserver
 * (tools/mock-server.js) im selben Prozess. So lassen sich auch Augenblicke treffen, die ein Szenario kaum erwischt (mitten in der Planung, beim Laden).
 */
const Module = require('node:module');
const path = require('node:path');
const { EventEmitter } = require('node:events');

class FakeWindow extends EventEmitter {
  constructor() {
    super();
    this.setMaxListeners(50);
    this.webContents = Object.assign(new EventEmitter(), { isLoading: () => false, send() {} });
    this.gone = this.full = false;
    setTimeout(() => this.emit('ready-to-show'), 5);
  }
  isDestroyed() {
    return this.gone;
  }
  isFullScreen() {
    return this.full;
  }
  isMinimized() {
    return false;
  }
  isMaximized() {
    return false;
  }
  isFocused() {
    return true;
  }
  getContentBounds() {
    return { x: 0, y: 0, width: 1280, height: 720 };
  }
  getNativeWindowHandle() {
    return Buffer.alloc(8, 1);
  }
  destroy() {
    this.gone = true;
  }
}
for (const name of ['removeMenu', 'setMenu', 'setBounds', 'show', 'showInactive', 'focus', 'loadFile', 'setFullScreen']) FakeWindow.prototype[name] = () => {};

const electron = {
  BaseWindow: FakeWindow,
  BrowserWindow: FakeWindow,
  ipcMain: { on() {}, handle() {} },
  powerSaveBlocker: { start: () => 1, stop() {} }
};
const load = Module._load;
Module._load = (request, ...rest) => (request === 'electron' ? electron : load(request, ...rest));
const { PlayerController } = require('../src/main/player');
Module._load = load;
const { JellyfinClient } = require('../src/main/jellyfin');
const { DEFAULT_SETTINGS } = require('../src/shared/config-core');
const { server, state, items } = require('../tools/mock-server');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
/** Wartet, bis fn etwas Wahres liefert, und gibt es zurueck. */
async function until(fn, what, ms = 8000) {
  const end = Date.now() + ms;
  for (;;) {
    const v = fn();
    if (v) return v;
    if (Date.now() > end) throw new Error(`Zeit um: ${what}`);
    await sleep(10);
  }
}

let base;
const listen = () => new Promise((r) => server.listen(0, '127.0.0.1', () => ((base = `http://127.0.0.1:${server.address().port}`), r())));
const debug = (q) => fetch(`${base}/__debug/${q}`, { method: 'POST' });

let devices = 0;
/** Meldet sich an: eine eigene Verbindung wie nach der Anmeldung in der App. */
async function signIn() {
  const client = new JellyfinClient({ baseUrl: base, deviceId: `rig-${++devices}` });
  await client.authenticateByName('demo', 'demo');
  return client;
}

/** Ein Player, angemeldet; env: Steuerung des Simulators, player: Einstellungen. p.client laesst sich austauschen (andere Anmeldung, abgemeldet). */
async function create(t, { env = {}, player = {} } = {}) {
  const settings = structuredClone(DEFAULT_SETTINGS);
  Object.assign(settings.player, player);
  const p = new PlayerController({
    getClient: () => p.client,
    getSettings: () => settings,
    saveSettings() {},
    getUi: () => ({ language: 'de' }),
    paths: { preload: '', playerHtml: '', resources: '', appRoot: '' },
    fake: { exe: process.execPath, prefix: [path.join(__dirname, 'fake-mpv.js')], env: { ...process.env, FAKE_LOAD_MS: '200', ...env } }
  });
  p.client = await signIn();
  p.loads = []; // was mpv geladen hat: Eintrag und Adresse
  p.running = (what = 'die Wiedergabe laeuft') => until(() => p.state.phase === 'playing' && p.cur?.started && !p.busy && !p.state.buffering, what);
  const note = p.log.note.bind(p.log);
  p.log.note = (name, data) => {
    if (name === 'titel') p.loads.push({ id: p.cur.item.Id, hls: data.hls });
    return note(name, data);
  };
  t.after(() => p.stop());
  return p;
}

/** Protokoll des Testservers: Meldungen vom Ende, in Sekunden. */
const stops = () => state.log.filter((l) => l.at === '/Sessions/Playing/Stopped').map((l) => ({ id: l.ItemId, sec: Math.round(l.PositionTicks / 1e7) }));

/** Der Befehl des Overlays; wahr, wenn die Wahl gilt (dann bestaetigt es sie). */
const pick = (p, cmd) => p._onCommand(cmd) !== false;
/** Wartet, bis mpv so oft geladen hat und der letzte Strom laeuft. */
const loaded = (p, n) => until(() => p.loads.length >= n && p.cur?.started && !p.busy && p.state.phase === 'playing', `${n} Mal geladen`);
/** Die Folgen einer Serie des Testservers, der Reihe nach. */
const episodes = (name) => {
  const all = [...items.values()];
  const show = all.find((i) => i.Type === 'Series' && i.Name === name);
  return all.filter((i) => i.Type === 'Episode' && i.SeriesId === show.Id).sort((a, b) => a.ParentIndexNumber - b.ParentIndexNumber || a.IndexNumber - b.IndexNumber);
};

module.exports = { create, signIn, listen, debug, until, sleep, stops, pick, loaded, episodes, server, state, items };
