#!/usr/bin/env node
'use strict';

/**
 * Simulierter mpv-Prozess fuer Tests: spricht das JSON-IPC-Protokoll ueber eine Named Pipe,
 * simuliert Laden, Zeitfortschritt, Seek, Spuren und Ende. Kein Video, kein Fenster.
 * Aufruf wie mpv: node fake-mpv.js --input-ipc-server=<pipe> [weitere mpv-Optionen]
 * Steuerung per Umgebung: FAKE_DURATION (Sekunden, Standard 5400), FAKE_LOG (Datei fuer empfangene Befehle),
 * FAKE_NO_AO=1 (Tonausgabe laesst sich nicht oeffnen, bis ao-reload mit Stereo kommt), FAKE_DEVICE_CHANNELS (Kanaele bei "auto-safe", Standard 2),
 * FAKE_FAIL_DIRECT=1 (Direct-Play-URLs /stream schlagen mit einem Ladefehler fehl; HLS-URLs laufen; "ffmpeg": nur solange curl ausgeschaltet ist; "silent": mit
 * curl kommt dann nie eine Antwort),
 * FAKE_EOF_ONCE_AT / FAKE_EOF_EVERY (abgerissener Strom: Dateiende vor dem Ende des Titels, siehe unten),
 * FAKE_STALL_AT=s (bei s Sekunden kommt nichts mehr an: das Bild der ersten geladenen Datei steht, mpv wartet auf Daten),
 * FAKE_SUB_MS=n (ein externer Untertitel braucht n ms; wie mpv arbeitet der Prozess so lange nur weiter, wenn der Befehl mit "async" kam),
 * FAKE_LOAD_MS=n (eine Datei braucht n ms bis file-loaded, Standard 250; wie mpv lehnt der Prozess Spruenge bis dahin ab),
 * FAKE_SEEK_MS=n (nach einem Sprung steht das Bild erst nach n ms, Standard 0; die Stelle nennt mpv sofort),
 * FAKE_LOST_SEEK=1 (beim ersten Sprung in der ersten geladenen Datei ist der Server weg: mpv landet auf dem letzten Bild und meldet das Ende).
 */

const net = require('node:net');
const fs = require('node:fs');

const argv = process.argv.slice(2);
if (argv.includes('--version')) {
  console.log('mpv 0.40.0 (fake)');
  process.exit(0);
}
const pipe = argv.find((a) => a.startsWith('--input-ipc-server='))?.split('=').slice(1).join('=');
if (!pipe) {
  console.error('fake-mpv: --input-ipc-server fehlt');
  process.exit(2);
}
const DURATION = Number(process.env.FAKE_DURATION ?? 5400);
const logFile = process.env.FAKE_LOG;
const log = (obj) => logFile && fs.appendFileSync(logFile, `${JSON.stringify(obj)}\n`);
log({ args: argv });

const props = {
  pause: false, volume: 100, mute: false, speed: 1, 'eof-reached': false, 'core-idle': true, seeking: false, 'paused-for-cache': false, seekable: true,
  'time-pos': null, duration: null, 'track-list': [], 'chapter-list': [], chapter: null, aid: 'auto', sid: 'no', start: 'none',
  'video-params': null, 'hwdec-current': 'no', 'current-vo': 'gpu-next', 'audio-codec-name': null, 'video-codec': null, 'file-format': null,
  'container-fps': null, 'frame-drop-count': 0, 'decoder-frame-drop-count': 0, 'demuxer-cache-time': 0, 'sub-delay': 0, 'audio-delay': 0, 'sub-scale': 1,
  'video-aspect-override': '-1', panscan: 0, 'sub-pos': 100,
  'audio-channels': 'auto-safe', 'audio-spdif': '', 'audio-exclusive': 'no', 'current-ao': null, 'audio-out-params': null
};
const observers = new Map(); // name -> id
let noAo = process.env.FAKE_NO_AO === '1';
let sockets = [];
let loaded = false;
let loading = null; // Laden im Gang
let landing = null; // Sprung im Gang
let extraSubs = []; // Adressen der angehaengten Untertitel
let waiting = null; // Befehle, die auf einen Untertitel ohne "async" warten

const send = (sock, obj) => sock.writable && sock.write(`${JSON.stringify(obj)}\n`);
const broadcast = (obj) => sockets.forEach((s) => send(s, obj));
function setProp(name, value) {
  props[name] = value;
  if (observers.has(name)) broadcast({ event: 'property-change', id: observers.get(name), name, data: value });
}

function tracks() {
  const aid = props.aid === 'auto' ? 1 : Number(props.aid);
  const sid = props.sid === 'no' ? 0 : Number(props.sid);
  const list = [
    { id: 1, type: 'video', codec: 'hevc', selected: true },
    { id: 1, type: 'audio', codec: 'truehd', lang: 'eng', title: 'English - Dolby TrueHD Atmos - 7.1', 'demux-channel-count': 8, selected: aid === 1, default: true },
    { id: 2, type: 'audio', codec: 'ac3', lang: 'ger', title: 'Deutsch - Dolby Digital - 5.1', 'demux-channel-count': 6, selected: aid === 2 },
    { id: 1, type: 'sub', codec: 'subrip', lang: 'eng', title: 'English - SubRip', selected: sid === 1 },
    { id: 2, type: 'sub', codec: 'hdmv_pgs_subtitle', lang: 'ger', title: 'Deutsch - PGSSUB', selected: sid === 2 },
    { id: 3, type: 'sub', codec: 'subrip', lang: 'ger', title: 'Deutsch - Erzwungen', forced: true, selected: sid === 3 }
  ];
  // FAKE_SUBS=n: n zusaetzliche Untertitelspuren (fuer Layout-Tests mit langen Listen)
  const langs = ['eng', 'fra', 'spa', 'ita', 'por', 'pol', 'rus', 'tur', 'jpn', 'kor', 'nld', 'swe'];
  for (let i = 0; i < Number(process.env.FAKE_SUBS ?? 0); i++) list.push({ id: 100 + i, type: 'sub', codec: 'subrip', lang: langs[i % langs.length], title: `Zusatz ${i + 1}`, selected: sid === 100 + i });
  extraSubs.forEach((url, i) => list.push({ id: 4 + i, type: 'sub', codec: 'subrip', lang: 'ger', title: 'Extern', external: true, 'external-filename': url, selected: sid === 4 + i }));
  return list;
}

/** Tonausgabe nach Einstellung oeffnen (oder nicht, solange FAKE_NO_AO gilt). */
function updateAo() {
  if (!loaded || noAo) {
    setProp('current-ao', null);
    setProp('audio-out-params', null);
    return;
  }
  const ch = { stereo: 2, '5.1': 6, '7.1': 8 }[props['audio-channels']] ?? Number(process.env.FAKE_DEVICE_CHANNELS ?? 2);
  const layout = { 2: 'stereo', 6: '5.1', 8: '7.1' }[ch] ?? `${ch}ch`;
  setProp('current-ao', 'wasapi');
  setProp('audio-out-params', { format: props['audio-spdif'] ? 'spdif-ac3' : 'floatp', samplerate: 48000, channels: layout, 'channel-count': ch, 'hr-channels': layout });
}

function finishLoad() {
  loaded = true;
  updateAo();
  const start = props.start === 'none' ? 0 : Number(props.start) || 0;
  loads += 1;
  eofAt = streamEnd(start);
  setProp('duration', DURATION);
  setProp('time-pos', start);
  setProp('track-list', tracks());
  setProp('chapter-list', Array.from({ length: 6 }, (_, i) => ({ title: `Kapitel ${i + 1}`, time: (DURATION / 6) * i })));
  setProp('video-params', { w: 3840, h: 2160, pixelformat: 'yuv420p10', colormatrix: 'bt.2020-ncl', gamma: 'pq', primaries: 'bt.2020', 'sig-peak': 10 });
  setProp('hwdec-current', 'd3d11va');
  setProp('audio-codec-name', 'truehd');
  setProp('video-codec', 'hevc');
  setProp('file-format', 'matroska');
  setProp('container-fps', 23.976);
  setProp('core-idle', false);
  setProp('eof-reached', false);
  broadcast({ event: 'file-loaded' });
  pictureAfter(60);
}

/** Wie mpv: das Bild nach dem Laden oder einem Sprung steht. */
function pictureAfter(ms) {
  clearTimeout(landing);
  setProp('seeking', true);
  setProp('demuxer-cache-time', null); // bis das erste Stueck Film da ist
  const shown = () => {
    setProp('seeking', false);
    setProp('demuxer-cache-time', 0);
    broadcast({ event: 'playback-restart' });
  };
  if (ms) landing = setTimeout(shown, ms);
  else shown();
}

/** Wie mpv, wenn am Ziel eines Sprungs nichts kommt, weil der Server weg ist: es springt von sich aus auf das letzte Bild. */
function lastPicture() {
  setProp('seeking', true);
  for (const event of ['playback-restart', 'seek', 'playback-restart']) broadcast({ event });
  setProp('time-pos', DURATION);
  setProp('eof-reached', true);
  setProp('seeking', false);
}

// Abgerissener Strom (Server liefert nicht weiter): FAKE_EOF_ONCE_AT=s beendet die erste geladene Datei bei s Sekunden (danach laufen alle normal),
// FAKE_EOF_EVERY=s beendet jede Datei s Sekunden nach ihrem Start. mpv meldet dann eof-reached wie am echten Ende.
let loads = 0;
let eofAt = DURATION;
function streamEnd(start) {
  if (process.env.FAKE_EOF_EVERY) return Math.min(DURATION, start + Number(process.env.FAKE_EOF_EVERY));
  if (process.env.FAKE_EOF_ONCE_AT && loads === 1) return Math.min(DURATION, Number(process.env.FAKE_EOF_ONCE_AT));
  return DURATION;
}

setInterval(() => {
  if (!loaded || props.pause || props['eof-reached'] || props['paused-for-cache'] || props.seeking) return;
  const next = Math.min(eofAt, props['time-pos'] + 0.25 * props.speed);
  setProp('time-pos', next);
  if (process.env.FAKE_STALL_AT && loads === 1 && next >= Number(process.env.FAKE_STALL_AT)) setProp('paused-for-cache', true);
  if (next < eofAt) return;
  setProp('eof-reached', true);
  if (!argv.includes('--keep-open-pause=no')) setProp('pause', true); // wie mpv: haelt am Ende an, und die naechste Datei beginnt angehalten
}, 250);

/** Untertitel laden: dauert FAKE_SUB_MS; wird inzwischen eine andere Datei geladen, scheitert er wie in mpv. */
function addSub(sock, msg, [url, flag]) {
  const file = loads;
  const add = () => {
    const ok = loaded && file === loads;
    if (ok) {
      extraSubs.push(url);
      if (flag === 'select') setProp('sid', 3 + extraSubs.length);
      setProp('track-list', tracks());
    }
    send(sock, { error: ok ? 'success' : 'error running command', data: null, request_id: msg.request_id });
  };
  const ms = Number(process.env.FAKE_SUB_MS ?? 0);
  if (!ms) return add();
  if (!msg.async) waiting = [];
  setTimeout(() => {
    add();
    if (msg.async) return;
    const late = waiting;
    waiting = null;
    late.forEach((args) => receive(...args));
  }, ms);
}

function receive(sock, msg) {
  if (waiting) waiting.push([sock, msg]);
  else handle(sock, msg);
}

function handle(sock, msg) {
  const [cmd, ...a] = msg.command ?? [];
  log({ cmd, args: a });
  const ok = (data = null) => send(sock, { error: 'success', data, ...(msg.request_id !== undefined ? { request_id: msg.request_id } : {}) });
  switch (cmd) {
    case 'observe_property':
      observers.set(a[1], a[0]);
      ok();
      send(sock, { event: 'property-change', id: a[0], name: a[1], data: props[a[1]] ?? null });
      return;
    case 'unobserve_property':
      for (const [name, id] of observers) if (id === a[0]) observers.delete(name);
      return ok();
    case 'set_property':
      setProp(a[0], a[1]);
      if (a[0] === 'aid' || a[0] === 'sid') setProp('track-list', tracks());
      if (a[0] === 'audio-channels' || a[0] === 'audio-spdif') updateAo();
      return ok();
    case 'ao-reload':
      // Ein gescheiterter Start mit Bitstream/Surround klappt erst mit der sicheren Einstellung (PCM-Stereo)
      if (props['audio-channels'] === 'stereo' && !props['audio-spdif']) noAo = false;
      updateAo();
      return ok();
    case 'get_property':
      return ok(props[a[0]] ?? null);
    case 'loadfile':
      broadcast({ event: 'start-file' });
      clearTimeout(loading);
      clearTimeout(landing);
      loaded = false;
      extraSubs = [];
      setProp('eof-reached', false);
      setProp('seeking', true);
      setProp('paused-for-cache', false);
      updateAo();
      ok();
      if (process.env.FAKE_FAIL_DIRECT && /\/Videos\/[^/]+\/stream/.test(String(a[0]))) {
        if (process.env.FAKE_FAIL_DIRECT === '1' || props['curl-enabled'] === false) {
          loading = setTimeout(() => broadcast({ event: 'end-file', reason: 'error', file_error: 'loading failed' }), 150);
          return;
        }
        if (process.env.FAKE_FAIL_DIRECT === 'silent') return;
      }
      loading = setTimeout(finishLoad, Number(process.env.FAKE_LOAD_MS ?? 250));
      return;
    case 'stop':
      clearTimeout(loading);
      clearTimeout(landing);
      loaded = false;
      extraSubs = [];
      for (const name of ['seeking', 'paused-for-cache']) setProp(name, false);
      for (const name of ['time-pos', 'duration']) setProp(name, null);
      setProp('track-list', []);
      broadcast({ event: 'end-file', reason: 'stop' });
      return ok();
    case 'seek': {
      if (!loaded) return send(sock, { error: 'error running command', data: null, request_id: msg.request_id });
      broadcast({ event: 'seek' }); // wie mpv: erst das Ereignis, dann die neue Stelle
      setProp('time-pos', Math.min(DURATION, Math.max(0, a[0])));
      setProp('eof-reached', false);
      if (process.env.FAKE_LOST_SEEK === '1' && loads === 1) lastPicture();
      else pictureAfter(Number(process.env.FAKE_SEEK_MS ?? 0));
      return ok();
    }
    case 'sub-add':
      return addSub(sock, msg, a);
    case 'quit':
      ok();
      setTimeout(() => process.exit(0), 30);
      return;
    default:
      return ok();
  }
}

const server = net.createServer((sock) => {
  sockets.push(sock);
  sock.setEncoding('utf8');
  let buf = '';
  sock.on('data', (d) => {
    buf += d;
    let i;
    while ((i = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, i).trim();
      buf = buf.slice(i + 1);
      if (!line) continue;
      try {
        receive(sock, JSON.parse(line));
      } catch (e) {
        send(sock, { error: `invalid: ${e.message}` });
      }
    }
  });
  sock.on('close', () => (sockets = sockets.filter((s) => s !== sock)));
  sock.on('error', () => {});
});
server.listen(pipe);
process.on('SIGTERM', () => process.exit(0));
