#!/usr/bin/env node
'use strict';

/**
 * Simulierter mpv-Prozess fuer Tests: spricht das JSON-IPC-Protokoll ueber eine Named Pipe,
 * simuliert Laden, Zeitfortschritt, Seek, Spuren und Ende. Kein Video, kein Fenster. Wie mpv nummeriert er, was er laedt (playlist_entry_id in der Antwort auf
 * "loadfile" und bei "end-file"): ein neues Laden beendet das alte mit "stop", und ohne Datei beendet "stop" nichts.
 * Aufruf wie mpv: node fake-mpv.js --input-ipc-server=<pipe> [weitere mpv-Optionen]
 * Steuerung per Umgebung: FAKE_DURATION (Sekunden, Standard 5400), FAKE_LOG (Datei fuer empfangene Befehle),
 * FAKE_NO_AO=1 (die Tonausgabe laesst sich nur mit Stereo ohne Bitstream oeffnen; wie in mpv ist die Tonspur nach einem Fehlschlag abgewaehlt, und erst wer
 * sie neu waehlt, versucht es noch einmal; "surround": nur mit der Vorgabe oder Stereo), FAKE_DEVICE_CHANNELS (Kanaele bei "auto-safe", Standard 2),
 * FAKE_FAIL_DIRECT=1 (Direct-Play-URLs /stream schlagen mit einem Ladefehler fehl; HLS-URLs laufen; "ffmpeg": nur solange curl ausgeschaltet ist; "silent": mit
 * curl kommt dann nie eine Antwort; "kind": nur solange sie als Matroska gelesen werden soll, denn das ist sie nicht),
 * FAKE_EOF_ONCE_AT / FAKE_EOF_EVERY (abgerissener Strom: Dateiende vor dem Ende des Titels, siehe unten),
 * FAKE_STALL_AT=s (bei s Sekunden kommt nichts mehr an: das Bild der ersten geladenen Datei steht, mpv wartet auf Daten),
 * FAKE_SUB_MS=n (ein externer Untertitel braucht n ms; wie mpv arbeitet der Prozess so lange nur weiter, wenn der Befehl mit "async" kam),
 * FAKE_SUB_FAIL=n (die ersten n Versuche, einen externen Untertitel zu laden, scheitern),
 * FAKE_LOAD_MS=n (eine Datei braucht n ms bis file-loaded, Standard 250; wie mpv lehnt der Prozess Spruenge bis dahin ab),
 * FAKE_PICTURE_MS=n (nach file-loaded steht das erste Bild erst nach n ms, Standard 60),
 * FAKE_SEEK_MS=n (nach einem Sprung steht das Bild erst nach n ms, Standard 0; die Stelle nennt mpv sofort),
 * FAKE_LOST_SEEK=1 (beim ersten Sprung in der ersten geladenen Datei ist der Server weg: mpv landet auf dem letzten Bild und meldet das Ende),
 * FAKE_LAST_PICTURE=s (das letzte Bild kommt bei s Sekunden, der Ton reicht weiter: wer dahinter springt, bekommt nach dem Ende noch dessen Zeit gemeldet),
 * FAKE_SUBS=n (haengt an jede Datei n Untertitel an, fuer lange Listen),
 * FAKE_TRACKS (JSON: Kennung der Fassung -> Spuren, wie fileTracks() des Testservers): was in der Datei steckt, die "mediaSourceId=" in der Adresse nennt. Ohne
 * die Angabe, fuer andere Dateien und im Strom des Umwandlers gilt die feste Liste.
 * FAKE_NO_DECODER (Kennungen von mpv, mit Komma: "ac3", "hevc" ist das Bild): diese Spuren kann der Prozess in den Dateien selbst nicht lesen. Wie mpv sagt er es
 * im Protokoll und waehlt sie ab; FAKE_DECODER_EARLY=1: die Zeile kommt vor file-loaded.
 * "aid" und "sid" gelten wie in mpv je Datei: als Option von "loadfile" nur fuer sie; gibt es dort die Nummer nicht oder hat eine Datei mit anderen Spuren den
 * Vorrang des Nutzers geerbt (carriedOver), waehlt er selbst, die erste.
 * Das Ende eines Films mit Ton meldet er wie mpv nur, wenn es im Laufen kommt: wer in der Pause dorthin springt oder dort laedt, erfaehrt es auch nach "Weiter"
 * nur auf Nachfrage (silentEnd).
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
  'time-pos': null, duration: null, 'track-list': [], 'chapter-list': [], chapter: null, vid: 1, aid: 'auto', sid: 'auto', start: 'none',
  'video-params': null, 'hwdec-current': 'no', 'current-vo': 'gpu-next', 'audio-codec-name': null, 'video-codec': null, 'file-format': null,
  'container-fps': null, 'frame-drop-count': 0, 'decoder-frame-drop-count': 0, 'demuxer-cache-time': 0, 'sub-delay': 0, 'audio-delay': 0, 'sub-scale': 1,
  'video-aspect-override': '-1', panscan: 0, 'sub-pos': 100,
  'audio-channels': 'auto-safe', 'audio-spdif': '', 'audio-exclusive': 'no', 'current-ao': null, 'audio-out-params': null
};
const observers = new Map(); // name -> id
let sockets = [];
let loaded = false;
let loading = null; // Laden im Gang
let entry = 0; // Nummer des letzten Eintrags
let active = false; // er laedt oder laeuft
let landing = null; // Sprung im Gang
let extraSubs = []; // Adressen der angehaengten Untertitel
let file = null; // Spuren der geladenen Datei (FAKE_TRACKS), null: die feste Liste
let covered = {}; // aid und sid, die Optionen von "loadfile" bis zum Ende der Datei verdecken
let chosenIn = null; // die Spuren der Datei, in der zuletzt jemand gewaehlt hat
let subFails = Number(process.env.FAKE_SUB_FAIL ?? 0);
let waiting = null; // Befehle, die auf einen Untertitel ohne "async" warten

const send = (sock, obj) => sock.writable && sock.write(`${JSON.stringify(obj)}\n`);
const broadcast = (obj) => sockets.forEach((s) => send(s, obj));
function setProp(name, value) {
  props[name] = value;
  if (observers.has(name)) broadcast({ event: 'property-change', id: observers.get(name), name, data: value });
}
/** Aendert sich mehreres im selben Augenblick, meldet mpv es in der Reihenfolge, in der die App es beobachtet. */
function setTogether(values) {
  const order = [...observers.keys()];
  for (const name of Object.keys(values).sort((a, b) => order.indexOf(a) - order.indexOf(b))) setProp(name, values[name]);
}

const FIXED = [
  { type: 'audio', codec: 'truehd', lang: 'eng', title: 'English - Dolby TrueHD Atmos - 7.1', 'demux-channel-count': 8, default: true },
  { type: 'audio', codec: 'ac3', lang: 'ger', title: 'Deutsch - Dolby Digital - 5.1', 'demux-channel-count': 6 },
  { type: 'sub', codec: 'subrip', lang: 'eng', title: 'English - SubRip' },
  { type: 'sub', codec: 'hdmv_pgs_subtitle', lang: 'ger', title: 'Deutsch - PGSSUB' },
  { type: 'sub', codec: 'subrip', lang: 'ger', title: 'Deutsch - Erzwungen', forced: true }
];
const FILE_TRACKS = JSON.parse(process.env.FAKE_TRACKS ?? '{}');

/** Je Art ab 1 gezaehlt, angehaengte Untertitel hinter denen der Datei. */
function tracks() {
  const count = { audio: 0, sub: 0 };
  const list = [{ id: 1, type: 'video', codec: 'hevc' }, ...(file ?? FIXED).map((t) => ({ id: ++count[t.type], ...t }))];
  const langs = ['eng', 'fra', 'spa', 'ita', 'por', 'pol', 'rus', 'tur', 'jpn', 'kor', 'nld', 'swe'];
  for (let i = 0; i < Number(process.env.FAKE_SUBS ?? 0); i++) list.push({ id: 100 + i, type: 'sub', codec: 'subrip', lang: langs[i % langs.length], title: `Zusatz ${i + 1}` });
  for (const url of extraSubs) list.push({ id: ++count.sub, type: 'sub', codec: 'subrip', lang: 'ger', title: 'Extern', external: true, 'external-filename': url });
  const on = { video: props.vid, audio: props.aid, sub: props.sid };
  return list.map((t) => ({ ...t, selected: t.id === on[t.type] }));
}
const idsOf = (name) => tracks().filter((t) => t.type === (name === 'aid' ? 'audio' : 'sub')).map((t) => t.id);
const layout = () => JSON.stringify([idsOf('aid'), idsOf('sid')]);

/** Welche Spur zu Beginn der Datei gilt (select_default_track und check_previous_track_selection in mpv, nachgemessen in test/mpv-real.test.js). */
function selectOnLoad() {
  const carriedOver = chosenIn !== null && chosenIn !== layout();
  for (const name of ['aid', 'sid']) {
    const wanted = props[name];
    if (wanted === 'no' || (idsOf(name).includes(wanted) && !carriedOver)) continue;
    props[name] = idsOf(name)[0] ?? 'no';
  }
  if (carriedOver) chosenIn = null;
}
/** Die Datei ist zu Ende: ihre Optionen gelten nicht mehr. */
function dropFileOptions() {
  Object.assign(props, covered);
  covered = {};
}

const NO_DECODER = (process.env.FAKE_NO_DECODER ?? '').split(',').filter(Boolean);
let direct = false; // die Datei selbst, nicht der Strom des Umwandlers
/** Wie mpv (nachgemessen): ohne Decoder ist die Spur gleich wieder abgewaehlt, und im Protokoll steht, warum. */
function decode(name, type, prefix) {
  const track = tracks().find((t) => t.type === type && t.id === props[name]);
  if (!direct || !NO_DECODER.includes(track?.codec)) return;
  props[name] = 'no';
  broadcast({ event: 'log-message', prefix, level: 'error', text: "Failed to initialize a decoder for codec ''.\n" });
}

const aoOpens = () => {
  const plain = !props['audio-spdif'] && props['audio-channels'] === 'stereo';
  return !process.env.FAKE_NO_AO || plain || (process.env.FAKE_NO_AO === 'surround' && props['audio-channels'] === 'auto-safe');
};
/** Tonausgabe nach Einstellung oeffnen. */
function updateAo() {
  const wanted = loaded && props.aid !== 'no';
  if (wanted && !aoOpens()) props.aid = 'no';
  if (!wanted || props.aid === 'no') {
    setProp('current-ao', null);
    setProp('audio-out-params', null);
    return;
  }
  const ch = { stereo: 2, '5.1': 6, '7.1': 8 }[props['audio-channels']] ?? Number(process.env.FAKE_DEVICE_CHANNELS ?? 2);
  const layout = { 2: 'stereo', 6: '5.1', 8: '7.1' }[ch] ?? `${ch}ch`;
  setProp('current-ao', 'wasapi');
  setProp('audio-out-params', { format: props['audio-spdif'] ? 'spdif-ac3' : 'floatp', samplerate: 48000, channels: layout, 'channel-count': ch, 'hr-channels': layout });
}

/** Wie mpv: der Eintrag ist vorbei. */
function endEntry(reason, extra) {
  if (active) broadcast({ event: 'end-file', reason, playlist_entry_id: entry, ...extra });
  active = false;
}

function finishLoad() {
  loaded = true;
  const start = props.start === 'none' ? 0 : Number(props.start) || 0;
  loads += 1;
  eofAt = streamEnd(start);
  jumpedTo = start;
  selectOnLoad();
  props.vid = 1;
  const read = () => {
    decode('aid', 'audio', 'ad');
    decode('vid', 'video', 'vd');
    updateAo();
  };
  if (process.env.FAKE_DECODER_EARLY) read();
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
  if (!process.env.FAKE_DECODER_EARLY) read();
  setProp('track-list', tracks()); // mpv nennt die gewaehlten Spuren erst danach
  if (start > 0) broadcast({ event: 'seek' }); // zur Anfangsstelle springt mpv wie auf Befehl
  setProp('time-pos', start);
  silentEnd();
  pictureAfter(Number(process.env.FAKE_PICTURE_MS ?? 60));
}

function silentEnd() {
  if (props.pause && props['time-pos'] >= eofAt) props['eof-reached'] = true;
}

/** Wie mpv: das Bild nach dem Laden oder einem Sprung steht. */
function pictureAfter(ms) {
  clearTimeout(landing);
  setProp('seeking', true);
  setProp('demuxer-cache-time', null); // bis das erste Stueck Film da ist
  const shown = () => {
    broadcast({ event: 'playback-restart' });
    setProp('seeking', false);
    setProp('demuxer-cache-time', 0);
  };
  if (ms) landing = setTimeout(shown, ms);
  else shown();
}

/** Wie mpv bei einem Film mit Ton, wenn am Ziel eines Sprungs nichts kommt, weil der Server weg ist: es springt von sich aus auf das letzte Bild. */
function lastPicture() {
  pictureAfter(0);
  broadcast({ event: 'seek' });
  setTogether({ 'time-pos': DURATION, 'eof-reached': true });
  pictureAfter(0);
}

// Abgerissener Strom (Server liefert nicht weiter): FAKE_EOF_ONCE_AT=s beendet die erste geladene Datei bei s Sekunden (danach laufen alle normal),
// FAKE_EOF_EVERY=s beendet jede Datei s Sekunden nach ihrem Start. mpv meldet dann eof-reached wie am echten Ende.
let loads = 0;
let eofAt = DURATION;
const LAST_PICTURE = Number(process.env.FAKE_LAST_PICTURE ?? DURATION);
let jumpedTo = 0; // Ziel des letzten Sprungs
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
  if (jumpedTo > LAST_PICTURE) setProp('time-pos', LAST_PICTURE);
  if (!argv.includes('--keep-open-pause=no')) setProp('pause', true); // wie mpv: haelt am Ende an, und die naechste Datei beginnt angehalten
}, 250);

/** Untertitel laden: dauert FAKE_SUB_MS; wird inzwischen eine andere Datei geladen, scheitert er wie in mpv. */
function addSub(sock, msg, [url, flag]) {
  const load = loads;
  const add = () => {
    const failing = subFails > 0;
    if (failing) subFails -= 1;
    const ok = loaded && load === loads && !failing;
    if (ok) {
      extraSubs.push(url);
      if (flag === 'select') setProp('sid', idsOf('sid').at(-1));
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
      if (loaded && (a[0] === 'aid' || a[0] === 'sid')) {
        if (a[1] !== 'auto' && !idsOf(a[0]).includes(a[1])) props[a[0]] = 'no'; // wie mpv: kennt die laufende Datei die Nummer nicht, ist die Spur aus
        chosenIn = layout();
        if (a[0] === 'aid') {
          decode('aid', 'audio', 'ad');
          updateAo();
        }
        setProp('track-list', tracks());
      }
      if (a[0] === 'audio-channels' || a[0] === 'audio-spdif') {
        const { aid } = props;
        updateAo();
        if (props.aid !== aid) setProp('track-list', tracks()); // mpv meldet nur, was sich geaendert hat
      }
      return ok();
    case 'get_property':
      return ok(props[a[0]] ?? null);
    case 'loadfile':
      ok({ playlist_entry_id: entry + 1 });
      endEntry('stop');
      entry += 1;
      active = true;
      broadcast({ event: 'start-file', playlist_entry_id: entry });
      clearTimeout(loading);
      clearTimeout(landing);
      loaded = false;
      extraSubs = [];
      dropFileOptions();
      for (const [name, value] of Object.entries(a[3] ?? {})) {
        covered[name] = props[name];
        props[name] = Number(value) || value;
      }
      direct = /\/stream\?/.test(a[0]);
      file = FILE_TRACKS[/\/stream\?.*\bmediaSourceId=([^&]+)/.exec(a[0])?.[1]] ?? null;
      setProp('track-list', []);
      setProp('eof-reached', false);
      setProp('seeking', true);
      setProp('paused-for-cache', false);
      updateAo();
      if (process.env.FAKE_FAIL_DIRECT && /\/Videos\/[^/]+\/stream/.test(String(a[0]))) {
        const isKind = process.env.FAKE_FAIL_DIRECT === 'kind';
        if (isKind ? props.demuxer === 'mkv' : process.env.FAKE_FAIL_DIRECT === '1' || props['curl-enabled'] === false) {
          loading = setTimeout(() => endEntry('error', { file_error: isKind ? 'unrecognized file format' : 'loading failed' }), 150);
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
      dropFileOptions();
      for (const name of ['seeking', 'paused-for-cache']) setProp(name, false);
      for (const name of ['time-pos', 'duration']) setProp(name, null);
      setProp('track-list', []);
      ok();
      return endEntry('stop');
    case 'seek': {
      if (!loaded) return send(sock, { error: 'error running command', data: null, request_id: msg.request_id });
      ok(); // wie mpv: erst die Antwort, dann das Ereignis, dann die neue Stelle
      broadcast({ event: 'seek' });
      jumpedTo = Math.min(DURATION, Math.max(0, a[0]));
      setTogether({ 'time-pos': jumpedTo, 'eof-reached': false });
      silentEnd();
      if (process.env.FAKE_LOST_SEEK === '1' && loads === 1) lastPicture();
      else pictureAfter(Number(process.env.FAKE_SEEK_MS ?? 0));
      return;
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
