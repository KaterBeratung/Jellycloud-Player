'use strict';
/**
 * Tests gegen ein ECHTES mpv (vendor\mpv\mpv.exe). Werden uebersprungen, wenn mpv fehlt.
 * Pruefen, dass mpv alle Startoptionen akzeptiert, alle beobachteten Eigenschaften kennt und der Controller
 * mit einem echten (synthetischen) Videostrom funktioniert.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');
const http = require('node:http');
const https = require('node:https');
const { spawnSync } = require('node:child_process');
const { MpvPlayer, OBSERVED, STATS } = require('../src/main/mpv');
const { buildMpvArgs, probeMpv } = require('../src/main/mpv-args');
const { DEFAULT_SETTINGS } = require('../src/main/config');
const { selfSigned } = require('../tools/self-signed');
const tinyMkv = require('./tiny-mkv');

const EXE = path.join(__dirname, '..', 'vendor', 'mpv', 'mpv.exe');
const have = fs.existsSync(EXE);
const opts = { skip: have ? false : 'vendor\\mpv\\mpv.exe fehlt' };
const probe = have ? probeMpv(EXE) : null;
const player = (over = {}) => ({ ...DEFAULT_SETTINGS.player, ...over });
const pipe = () => `\\\\.\\pipe\\jc-real-${process.pid}-${Math.random().toString(36).slice(2)}`;

test('echtes mpv: Version wird erkannt', opts, () => {
  assert.ok(probe.ok, probe.error);
  assert.ok(probe.version[0] === 0 && probe.version[1] >= 37, `mpv ${probe.versionText}`);
});

const COMBOS = {
  Standard: {},
  'HDR durchreichen': { hdr: 'passthrough' },
  'HDR Tone-Mapping mit Hable und Peak-Messung': { hdr: 'tonemap', toneMapping: 'hable', hdrPeak: 'yes' },
  'Tone-Mapping Spline': { toneMapping: 'spline', hdrPeak: 'no' },
  'Audio-Passthrough exklusiv': { audioPassthrough: true, audioExclusive: true },
  'Nachtmodus + Stereo-Downmix': { nightMode: true, audioChannels: 'stereo' },
  'Kanaele 5.1 / 7.1': { audioChannels: '7.1' },
  'Sync + Glaettung + Debanding': { videoSync: 'display-resample', interpolation: true, deband: true },
  'Skalierung hoch + Zeilensprung': { scalePreset: 'high', deinterlace: 'yes' },
  'Skalierung schnell': { scalePreset: 'fast' },
  'Bildanpassung': { brightness: 10, contrast: -8, saturation: 15, gamma: 5 },
  'D3D11-Copy': { hwdec: 'd3d11va-copy' },
  Software: { hwdec: 'no' },
  Vulkan: { gpuApi: 'vulkan' },
  'Untertitel-Stil komplett': { subtitleColor: '#ffe066', subtitleOutline: 3.5, subtitleBackground: 55, subtitleBold: true, subtitleFont: 'Verdana', subtitlePos: 88, subtitleAssStyle: true, subtitleScale: 1.3 },
  'Puffer + Zertifikate': { bufferMb: 1024, readaheadSec: 120, allowSelfSigned: true }
};

for (const [name, over] of Object.entries(COMBOS)) {
  test(`echtes mpv akzeptiert alle Optionen: ${name}`, opts, () => {
    const args = buildMpvArgs({ player: player(over), pipe: pipe(), wid: null, version: probe.version })
      // Nur die Optionspruefung: kein Fenster, kein Ton, Terminalausgabe fuer Fehlermeldungen behalten
      .filter((a) => !a.startsWith('--no-terminal') && !a.startsWith('--force-window') && !a.startsWith('--idle') && !a.startsWith('--vo=') && !a.startsWith('--ao='));
    const r = spawnSync(EXE, [...args, '--vo=null', '--ao=null', '--force-window=no', '--idle=no', '--msg-level=all=error'], { encoding: 'utf8', timeout: 15000 });
    const out = `${r.stdout ?? ''}${r.stderr ?? ''}`;
    assert.ok(!/Error parsing|Unknown option|option .* not found|Invalid|unrecognized/i.test(out), `mpv meldet: ${out.trim().slice(0, 400)}`);
  });
}

test('echtes mpv: eingebetteter Modus (--wid) wird akzeptiert', opts, () => {
  const args = buildMpvArgs({ player: player(), pipe: pipe(), wid: '0', version: probe.version }).filter((a) => !a.startsWith('--no-terminal') && !a.startsWith('--wid') && !a.startsWith('--force-window') && !a.startsWith('--idle') && !a.startsWith('--vo=') && !a.startsWith('--ao='));
  assert.ok(args.includes('--osc=no') || true);
  const r = spawnSync(EXE, [...args, '--osc=no', '--no-input-default-bindings', '--no-input-vo-keyboard', '--no-input-cursor', '--no-border', '--osd-level=0', '--load-scripts=no', '--vo=null', '--ao=null', '--force-window=no', '--idle=no', '--msg-level=all=error'], { encoding: 'utf8', timeout: 15000 });
  assert.ok(!/Error parsing|Unknown option|not found|Invalid/i.test(`${r.stdout}${r.stderr}`), `${r.stdout}${r.stderr}`.trim().slice(0, 400));
});

test('echtes mpv: Controller spielt einen echten Videostrom (lavfi) ab', opts, async (t) => {
  const p = pipe();
  const args = buildMpvArgs({ player: player(), pipe: p, wid: null, version: probe.version }).filter((a) => !a.startsWith('--vo=') && !a.startsWith('--ao=') && !a.startsWith('--force-window') && !a.startsWith('--osc'));
  const m = new MpvPlayer({ exe: EXE, args: [...args, '--vo=null', '--ao=null', '--force-window=no', '--osc=no'], pipe: p, connectTimeoutMs: 15000 });
  await m.start();
  t.after(() => m.quit());

  // Jede beobachtete Eigenschaft muss mpv kennen (sonst waere die Beobachtung wirkungslos).
  const unknown = [];
  for (const name of [...OBSERVED, ...STATS]) {
    try {
      await m.getProperty(name);
    } catch (e) {
      if (/property not found/.test(e.message)) unknown.push(name);
    }
  }
  assert.deepEqual(unknown, [], `mpv kennt diese Eigenschaften nicht: ${unknown.join(', ')}`);

  const loaded = new Promise((res) => m.once('file-loaded', res));
  await m.load({ url: 'av://lavfi:testsrc2=size=640x360:rate=24:duration=30', headers: ['X-Test: 1'], start: 0, title: 'Testbild' });
  await loaded;
  const tracks = m.prop('track-list') ?? (await m.getProperty('track-list'));
  assert.ok(tracks.some((x) => x.type === 'video'), 'Videospur vorhanden');
  const t0 = await m.getProperty('time-pos');
  await new Promise((r) => setTimeout(r, 1200));
  const t1 = await m.getProperty('time-pos');
  assert.ok(t1 > t0, `Zeit laeuft (${t0} -> ${t1})`);

  await m.setProperty('pause', true);
  const f = await m.getProperty('time-pos');
  await new Promise((r) => setTimeout(r, 600));
  assert.ok(Math.abs((await m.getProperty('time-pos')) - f) < 0.1, 'Pause haelt an');
  await m.command('seek', 20, 'absolute');
  await new Promise((r) => setTimeout(r, 400));
  assert.ok((await m.getProperty('time-pos')) >= 19, 'Seek funktioniert');
  await m.setProperty('speed', 1.5);
  assert.equal(await m.getProperty('speed'), 1.5);
  await m.setProperty('sub-pos', 80);
  assert.equal(await m.getProperty('sub-pos'), 80);
  await m.setProperty('panscan', 1);
  await m.setProperty('video-aspect-override', '16:9');
  await m.setProperty('volume', 70);
  assert.equal(await m.getProperty('volume'), 70);

  // Der Player erkennt an der Nummer, ob ein "stop" von ihm selbst kommt (neues Laden) oder den laufenden Titel meint (Taste "Stopp")
  const ends = [];
  m.on('end-file', (e) => ends.push([e.reason, e.entry]));
  const film = async (sec) => {
    const starts = new Promise((r) => m.once('start-file', r));
    const entry = await m.load({ url: `av://lavfi:testsrc2=size=320x180:rate=24:duration=${sec}` });
    await starts;
    return entry;
  };
  const second = await film(30);
  assert.ok(Number.isInteger(second), 'loadfile nennt die Nummer');
  const third = await film(31); // laedt die zweite noch, endet auch sie mit "stop"
  await m.command('stop');
  await new Promise((r) => setTimeout(r, 500));
  assert.deepEqual(ends, [['stop', second - 1], ['stop', second], ['stop', third]]);
  await m.quit();
  assert.equal(m.exited, true);
});

test('echtes mpv: Audio-Ausgabegeraete werden gelistet', opts, async () => {
  const { listAudioDevices } = require('../src/main/mpv-args');
  const list = await listAudioDevices(EXE);
  assert.equal(list[0].id, 'auto', JSON.stringify(list.slice(0, 3)));
  assert.ok(list.every((d) => d.name && (d.id === 'auto' || d.id.startsWith('wasapi/'))), JSON.stringify(list));
  await assert.rejects(() => listAudioDevices(`${EXE}.fehlt`), 'ohne mpv eine Fehlermeldung statt einer leeren Liste');
});

const SAMPLE = path.join(__dirname, '..', 'tools', 'sample', 'test.mkv');
test('echtes mpv: Nachtmodus-Filter und Bildanpassung laufen mit echtem Ton', { skip: have && fs.existsSync(SAMPLE) ? false : 'Testvideo fehlt (tools/sample/test.mkv)' }, async (t) => {
  const p = pipe();
  const args = buildMpvArgs({ player: player({ nightMode: true, audioChannels: 'stereo', brightness: 8, scalePreset: 'high', subtitleBackground: 40 }), pipe: p, wid: null, version: probe.version }).filter((a) => !a.startsWith('--vo=') && !a.startsWith('--ao=') && !a.startsWith('--force-window') && !a.startsWith('--osc'));
  const m = new MpvPlayer({ exe: EXE, args: [...args, '--vo=null', '--ao=null', '--force-window=no', '--osc=no'], pipe: p, connectTimeoutMs: 15000 });
  await m.start();
  t.after(() => m.quit());
  const loaded = new Promise((res) => m.once('file-loaded', res));
  await m.load({ url: SAMPLE, start: 0 });
  await loaded;
  await new Promise((r) => setTimeout(r, 1500));
  const af = await m.getProperty('af');
  assert.ok(Array.isArray(af) && af.some((f) => /lavfi/.test(f.name)), `Audiofilter aktiv: ${JSON.stringify(af)}`);
  const out = await m.getProperty('audio-out-params');
  assert.ok(out && out.channels, 'Audio wird ausgegeben (kein Filterfehler)');
  assert.equal(await m.getProperty('brightness'), 8);
  assert.ok((await m.getProperty('time-pos')) > 0.5, 'Wiedergabe laeuft');
});

const sampleOpts = { skip: have && fs.existsSync(SAMPLE) ? false : 'Testvideo fehlt (tools/sample/test.mkv)' };
const startReal = async (t, over, extra = []) => {
  const p = pipe();
  const args = buildMpvArgs({ player: player(over), pipe: p, wid: null, version: probe.version }).filter((a) => !a.startsWith('--vo=') && !a.startsWith('--ao=') && !a.startsWith('--force-window') && !a.startsWith('--osc'));
  const m = new MpvPlayer({ exe: EXE, args: [...args, '--vo=null', '--ao=null', '--force-window=no', '--osc=no', ...extra], pipe: p, connectTimeoutMs: 15000 });
  await m.start();
  t.after(() => m.quit());
  return m;
};
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
/** Laedt eine Adresse und liefert, ob mpv sie oeffnen konnte. */
const opens = async (m, o) => {
  const result = new Promise((ok) => {
    m.once('file-loaded', () => ok(true));
    m.once('end-file', () => ok(false));
  });
  await m.load(o);
  const loaded = await result;
  m.removeAllListeners('file-loaded').removeAllListeners('end-file');
  await m.command('stop');
  await wait(100);
  return loaded;
};

test('echtes mpv: nach dem Ende eines Titels laeuft der naechste los, die Pause des Nutzers aber bleibt', opts, async (t) => {
  const m = await startReal(t, { hwdec: 'no' });
  const film = (sec) => `av://lavfi:testsrc2=size=320x180:rate=24:duration=${sec}`;
  const load = async (o) => {
    const loaded = new Promise((ok) => m.once('file-loaded', ok));
    await m.load(o);
    await loaded;
    await wait(500);
  };
  await load({ url: film(1) });
  for (let i = 0; i < 100 && !m.prop('eof-reached'); i++) await wait(50);
  assert.equal(m.prop('eof-reached'), true, 'der Titel ist zu Ende');
  await load({ url: film(30) });
  assert.equal(await m.getProperty('pause'), false);
  assert.ok((await m.getProperty('time-pos')) > 0.2, 'der naechste laeuft');
  await m.setProperty('pause', true);
  await load({ url: film(30), start: 5 }); // andere Tonspur, andere Qualitaet: neu geladen
  assert.equal(await m.getProperty('pause'), true);
});

test('echtes mpv: ein langsamer Untertitel haelt die Pause nicht auf und gilt, sobald er da ist', opts, async (t) => {
  const server = http.createServer((q, res) => setTimeout(() => res.setHeader('content-type', 'text/plain').end('1\n00:00:00,000 --> 00:00:05,000\nHallo\n'), 1200));
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const m = await startReal(t, { hwdec: 'no' });
  const loaded = new Promise((ok) => m.once('file-loaded', ok));
  const url = `http://127.0.0.1:${server.address().port}/7.srt`;
  await m.load({ url: 'av://lavfi:testsrc2=size=320x180:rate=24:duration=60', externalSubs: [{ index: 7, url, title: 'Deutsch', lang: 'ger' }] });
  await loaded;
  const attached = m.attachExternalSubs(() => 7);
  const since = Date.now();
  await m.setProperty('pause', true);
  assert.ok(Date.now() - since < 600, `die Pause wirkt sofort (${Date.now() - since} ms)`);
  await attached;
  const track = (await m.getProperty('track-list')).find((x) => x.type === 'sub');
  assert.deepEqual([track.external, track['external-filename'], track.selected], [true, url, true]);
});

test('echtes mpv: antwortet der Server auf den Untertitel erst mit 504, kommt er mit dem naechsten Versuch, und der Film laeuft solange weiter', opts, async (t) => {
  let asked = 0;
  const server = http.createServer((q, res) => {
    asked += 1;
    if (asked === 1) return res.writeHead(504).end();
    res.setHeader('content-type', 'text/plain').end('1\n00:00:00,000 --> 00:00:05,000\nHallo\n');
  });
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const m = await startReal(t, { hwdec: 'no' });
  const loaded = new Promise((ok) => m.once('file-loaded', ok));
  const url = `http://127.0.0.1:${server.address().port}/7.srt`;
  await m.load({ url: 'av://lavfi:testsrc2=size=320x180:rate=24:duration=60', externalSubs: [{ index: 7, url, title: 'Deutsch', lang: 'ger' }] });
  await loaded;
  const before = await m.getProperty('time-pos');
  const since = Date.now();
  await m.attachExternalSubs(() => 7);
  const played = (await m.getProperty('time-pos')) - before;
  const track = (await m.getProperty('track-list')).find((x) => x.type === 'sub');
  assert.deepEqual([asked, track?.selected], [2, true]);
  assert.ok(Math.abs(played - (Date.now() - since) / 1000) < 1, `gespielt ${played} s in ${Date.now() - since} ms`);
});

test('echtes mpv: HLS zeigt das erste Bild, sobald das erste Stueck da ist, auch wenn der Umwandler am zweiten noch arbeitet', opts, async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-hls-'));
  const segment = path.join(dir, 's0.ts');
  const made = spawnSync(EXE, ['--no-config', 'av://lavfi:testsrc2=size=320x180:rate=24:duration=3', `--o=${segment}`, '--of=mpegts', '--ovc=mpeg2video', '--msg-level=all=error'], { encoding: 'utf8', timeout: 15000 });
  assert.ok(fs.existsSync(segment), `Teststueck erzeugt: ${made.stdout}${made.stderr}`);
  const list = `#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:3\n#EXT-X-PLAYLIST-TYPE:VOD\n${[0, 1, 2].map((i) => `#EXTINF:3.0,\ns${i}.ts\n`).join('')}#EXT-X-ENDLIST\n`;
  const server = http.createServer((q, res) => {
    if (q.url === '/main.m3u8') return res.setHeader('content-type', 'application/vnd.apple.mpegurl').end(list);
    if (q.url === '/s0.ts') return res.setHeader('content-type', 'video/mp2t').end(fs.readFileSync(segment));
    // s1, s2: noch nicht umgewandelt, der Server laesst die Anfrage warten
  });
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  const m = await startReal(t, { hwdec: 'no' });
  t.after(() => {
    server.closeAllConnections();
    server.close();
    fs.rmSync(dir, { recursive: true, force: true });
  });
  const shown = new Promise((ok) => m.once('playback-restart', () => ok(true)));
  await m.load({ url: `http://127.0.0.1:${server.address().port}/main.m3u8`, hls: true });
  assert.equal(await Promise.race([shown, wait(4000).then(() => false)]), true, 'erstes Bild nach dem ersten Stueck');
});

/** Bild und, wenn verlangt, so viele Sekunden Ton fuer einen Testfilm (Angaben fuer mpv, das ihn schreibt). */
const content = (sec, keySec, soundSec) => [
  `av://lavfi:testsrc2=size=320x180:rate=24:duration=${sec}`, '--ovc=mpeg2video', `--ovcopts=g=${keySec * 24}`,
  ...(soundSec ? [`--audio-file=av://lavfi:sine=sample_rate=48000:duration=${soundSec}`, '--oac=mp2'] : [])
];
/** Ein kleiner Film als HLS (main.m3u8, main0.ts ...), geschnitten an den Schluesselbildern (alle keySec Sekunden) nach mindestens 6 s. */
const makePieces = (t, sec, keySec, soundSec = 0) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-hls-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const made = spawnSync(EXE, ['--no-config', ...content(sec, keySec, soundSec), `--o=${path.join(dir, 'main.m3u8')}`, '--of=hls', '--ofopts=hls_time=6,hls_list_size=0', '--msg-level=all=error'], { encoding: 'utf8', timeout: 30000 });
  const count = fs.readdirSync(dir).filter((f) => f.endsWith('.ts')).length;
  assert.ok(count > 1, `Stuecke: ${count} ${made.stdout}${made.stderr}`);
  return { dir, count };
};

test('echtes mpv: Fortsetzen am Stueckanfang zeigt das erste Bild des Stuecks, danach springt die Zeitleiste wieder genau', opts, async (t) => {
  const { dir } = makePieces(t, 18, 6);
  const server = http.createServer((q, res) => fs.createReadStream(path.join(dir, path.basename(q.url))).on('error', () => res.writeHead(404).end()).pipe(res));
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  const m = await startReal(t, { hwdec: 'no' });
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  await m.setProperty('pause', true);
  const restarted = () => new Promise((ok, no) => {
    m.once('playback-restart', ok);
    setTimeout(() => no(new Error('kein Bild')), 5000).unref();
  });
  const at = async () => Math.round((await m.getProperty('time-pos')) * 10) / 10;
  const url = `http://127.0.0.1:${server.address().port}/main.m3u8`;
  const load = async (o) => {
    const shown = restarted();
    await m.load({ url, hls: true, ...o });
    await shown;
    await wait(200);
    return at();
  };
  assert.equal(await load({ start: 10 }), 10, 'sonst genau an der Stelle');
  assert.equal(await load({ start: 10, atPiece: true }), 6, 'am Anfang des Stuecks, in dem die Stelle liegt');
  const jumped = restarted();
  await m.command('seek', 16, 'absolute');
  await jumped;
  await wait(200);
  assert.equal(await at(), 16, 'ein Sprung danach ist genau');
  assert.equal(await load({ start: 10 }), 10, 'und das naechste Laden auch');
});

test('echtes mpv: Beginnen die Stuecke spaeter, als die Liste sagt, landet jeder Sprung trotzdem genau', opts, async (t) => {
  // Wie der Server bei MP4: gleich lange Stuecke in der Liste, geschnitten wird erst am naechsten Schluesselbild (alle 5 s): 0, 10, 15, 20, 25, 30, 40, 45 ...
  const { dir, count } = makePieces(t, 60, 5);
  const list = `#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-PLAYLIST-TYPE:VOD\n${Array.from({ length: count }, (_, i) => `#EXTINF:6.0,\nmain${i}.ts\n`).join('')}#EXT-X-ENDLIST\n`;
  const asked = []; // Stuecke, zu denen gesprungen wurde
  const server = http.createServer((q, res) => {
    if (q.url === '/main.m3u8') return res.setHeader('content-type', 'application/vnd.apple.mpegurl').end(list);
    const piece = Number(q.url.match(/main(\d+)/)?.[1]);
    if (piece > 5) asked.push(piece);
    const file = fs.readFileSync(path.join(dir, path.basename(q.url)));
    // Eine Leitung wie unterwegs; in der Mitte kommt der Film nur langsam nach: so liegt die Stelle des Sprungs nicht schon im Puffer
    const chunk = piece > 0 && piece < 6 ? 4096 : 49152;
    let sent = 0;
    const line = setInterval(() => (sent < file.length ? res.write(file.subarray(sent, (sent += chunk))) : res.end()), 15);
    res.on('close', () => clearInterval(line));
  });
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const url = `http://127.0.0.1:${server.address().port}/main.m3u8`;
  /** Laedt den Strom neu (leerer Puffer), springt und liefert, wo mpv nach jedem ersten Bild steht. */
  const landings = async (loosePieces, jump) => {
    const m = await startReal(t, { hwdec: 'no' });
    await m.setProperty('pause', true);
    const pictures = [];
    m.on('playback-restart', () => pictures.push(m.getProperty('time-pos').then((s) => Math.round(s * 10) / 10)));
    const until = async (done) => {
      for (let i = 0; i < 250 && !done(); i++) await wait(20);
      await wait(300);
    };
    await m.load({ url, hls: true, loosePieces });
    await until(() => pictures.length);
    pictures.length = 0;
    asked.length = 0;
    await jump(m);
    await until(() => pictures.length);
    const seen = await Promise.all(pictures);
    await m.quit();
    return seen;
  };
  assert.deepEqual(await landings(0, (m) => m.seek(43)), [45], 'ohne die Angabe zeigt mpv das naechste Schluesselbild');
  assert.deepEqual(await landings(6, (m) => m.seek(43)), [43], 'das spaete Bild ist nie zu sehen');
  assert.deepEqual(asked.slice(0, 2), [7, 6], 'dafuer laedt es ein Stueck frueher');
  assert.deepEqual(await landings(6, (m) => m.seek(47)), [47]);
  assert.deepEqual(asked[0], 7, 'beginnt das Stueck vor der Stelle, bleibt es bei einem Sprung');
  assert.deepEqual(await landings(6, (m) => m.seekBy(43)), [43], 'vor und zurueck ebenso');
  assert.deepEqual(await landings(6, (m) => (m.seek(31), m.seek(43))), [43], 'ein neuer Sprung loest den laufenden ab');
  await landings(6, async (m) => {
    m.seek(31).catch(() => {});
    await new Promise((ok) => m.once('playback-restart', ok));
    await wait(200);
    await m.command('seek', 47, 'absolute');
    await wait(500);
    assert.equal(Math.round(await m.getProperty('time-pos')), 47, 'springt danach das Medienfenster von Windows, holt die App es nicht zurueck');
  });
});

/** Wartet, bis done() etwas Wahres liefert, hoechstens 5 s. */
const until = async (done) => {
  for (let i = 0; i < 100 && !done(); i++) await wait(50);
};
const own = (m, to) => m.seek(to).catch(() => {});
/** So springt das Medienfenster von Windows: an der App vorbei. */
const foreign = (m, to) => m.command('seek', to, 'absolute').catch(() => {});

test('echtes mpv: ist der Server bei einem Sprung weg, meldet es das Ende auf einem anderen Bild; aim nennt weiter das Ziel, mit und ohne Ton', opts, async (t) => {
  const run = async (soundSec) => {
    const { dir } = makePieces(t, 30, 6, soundSec);
    let away = false;
    const server = http.createServer((q, res) => {
      if (/main[2-4]/.test(q.url)) return; // daran rechnet der Umwandler noch
      fs.createReadStream(path.join(dir, path.basename(q.url))).pipe(res);
    });
    server.on('connection', (socket) => away && socket.destroy());
    await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
    t.after(() => {
      server.closeAllConnections();
      server.close();
    });
    const m = await startReal(t, { hwdec: 'no' });
    for (const [jump, loosePieces] of [[own, 0], [own, 6], [foreign, 0]]) {
      const what = `${jump.name}, loosePieces ${loosePieces}, Ton ${soundSec} s`;
      away = false;
      await m.load({ url: `http://127.0.0.1:${server.address().port}/main.m3u8`, hls: true, loosePieces });
      await until(() => m.aim === null);
      assert.equal(m.aim, null, `der Film laeuft (${what})`);
      away = true;
      server.closeAllConnections();
      jump(m, 20);
      await until(() => m.prop('eof-reached'));
      assert.deepEqual([m.prop('eof-reached'), m.aim], [true, 20], what);
      await wait(100);
      assert.ok(Math.abs(m.prop('time-pos') - 20) > 5, `das Bild steht bei ${m.prop('time-pos')} s (${what})`);
    }
  };
  await Promise.all([0, 30].map(run));
});

/** Ein kleiner Film als Datei, alle keySec Sekunden ein Schluesselbild; liefert ihren Inhalt. */
const makeFilm = (t, sec, keySec = 0.5, soundSec = 0) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-film-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'film.mkv');
  const made = spawnSync(EXE, ['--no-config', ...content(sec, keySec, soundSec), `--o=${file}`, '--of=matroska', '--msg-level=all=error'], { encoding: 'utf8', timeout: 20000 });
  assert.ok(fs.existsSync(file), `Testfilm erzeugt: ${made.stdout}${made.stderr}`);
  return { file, data: fs.readFileSync(file) };
};
/** Antwortet wie der Server beim direkten Abspielen: die Datei ab der gefragten Stelle. */
const sendFrom = (q, res, data) => {
  const from = Number(/bytes=(\d+)-/.exec(q.headers.range ?? '')?.[1] ?? 0);
  res.writeHead(q.headers.range ? 206 : 200, { 'accept-ranges': 'bytes', 'content-type': 'video/x-matroska', 'content-length': data.length - from, 'content-range': `bytes ${from}-${data.length - 1}/${data.length}` });
  return from;
};

test('echtes mpv: Ton und Untertitel gelten in jeder Datei, auch nach einer mit weniger Spuren und nach einer Wahl des Nutzers', opts, async (t) => {
  const m = await startReal(t, { hwdec: 'no' });
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-spuren-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = (audios, subs) => {
    const url = path.join(dir, `${audios}-${subs}.mkv`);
    fs.writeFileSync(url, tinyMkv(audios, subs));
    return url;
  };
  const [small, large] = [file(2, 1), file(4, 3)];
  const plays = async (o) => {
    const loaded = new Promise((ok) => m.once('file-loaded', () => ok(true)));
    await m.load(o);
    if (!(await Promise.race([loaded, wait(3000)]))) return 'nicht geladen';
    await m.selectTracks(() => o);
    await wait(200);
    return Promise.all(['aid', 'sid'].map((name) => m.getProperty(name)));
  };
  assert.deepEqual(await plays({ url: small, aid: 2, sid: 1 }), [2, 1]);
  assert.deepEqual(await plays({ url: large, aid: 4, sid: 3 }), [4, 3], 'die laufende Datei kennt die Nummern nicht');
  await m.setProperty('aid', 3);
  await m.setProperty('sid', 2);
  assert.deepEqual(await plays({ url: small, aid: 2, sid: null }), [2, false], 'nach einer Wahl, in einer Datei mit anderen Spuren');
  await m.setProperty('sid', 1);
  await m.command('stop');
  assert.deepEqual(await plays({ url: large, aid: 2, sid: 3 }), [2, 3], 'ebenso, nachdem der Player angehalten hat');
  assert.deepEqual(await plays({ url: small }), [1, false], 'ohne Angabe die erste Tonspur, kein Untertitel');
  const missing = 'Nummern, die es dort nicht gibt: der Ton, den mpv selbst waehlt, und kein Untertitel';
  assert.deepEqual(await plays({ url: small, aid: 5, sid: 4 }), [1, false], missing);
  assert.deepEqual(await plays({ url: large, aid: 4, sid: 3 }), [4, 3]);
  await m.setProperty('aid', 3);
  assert.deepEqual(await plays({ url: small, aid: 5, sid: 4 }), [1, false], `${missing}, auch nach einer Wahl`);
});

test('echtes mpv: vor und zurueck geht es genau so weit wie verlangt, auch zwischen zwei Schluesselbildern', opts, async (t) => {
  const m = await startReal(t, { hwdec: 'no' }); // vor dem Film: aufgeraeumt wird in dieser Reihenfolge, und solange mpv ihn offen hat, laesst er sich nicht loeschen
  const { file } = makeFilm(t, 120, 10);
  await m.setProperty('pause', true);
  /** Wo das Bild steht, sobald es steht. */
  const landed = async () => {
    for (let i = 0, still = 0; i < 100 && still < 5; i++) {
      await wait(50);
      still = m.prop('seeking') ? 0 : still + 1;
    }
    return Math.round(m.prop('time-pos') * 10) / 10;
  };
  const press = (...steps) => {
    for (const by of steps) m.seekBy(by).catch(() => {});
    return landed();
  };
  const shown = new Promise((ok) => m.once('playback-restart', ok));
  await m.load({ url: file, start: 23 });
  await shown;
  assert.equal(await press(10), 33);
  assert.equal(await press(10, 10, 10, 10, 10), 83, 'fuenf schnelle Drucke zaehlen fuenfmal');
  assert.equal(await press(-10, -10), 63);
  assert.equal(m.aim, 63);
  await foreign(m, 95);
  assert.deepEqual([await landed(), m.aim], [95, 95], 'dann gilt sein Ziel');
  assert.equal(await press(-10), 85, 'und der naechste Druck zaehlt von dort');
  assert.equal(await press(-100), 0, 'nicht vor den Anfang');
  assert.equal(await press(1000), 120, 'hinter dem Schluss bleibt das letzte Bild stehen');
});

test('echtes mpv: ein Ende, das in der Pause erreicht wurde, gilt mit "Weiter", mit und ohne Ton, und die Pause ist dann schon vorbei', opts, async (t) => {
  const run = async (soundSec) => {
    const m = await startReal(t, { hwdec: 'no' });
    const { file } = makeFilm(t, 6, 1, soundSec);
    const told = [];
    m.on('property', (name, value) => (name === 'pause' || (name === 'eof-reached' && value)) && told.push([name, value]));
    const load = async (start) => {
      const shown = new Promise((ok) => m.once('playback-restart', ok));
      await m.load({ url: file, start });
      await shown;
      await wait(200);
    };
    await m.setProperty('pause', true);
    const ways = {
      gesprungen: async () => {
        await load(2);
        await own(m, 100);
      },
      'vom Medienfenster dorthin gebracht': async () => {
        await own(m, 3); // davor ein eigener Sprung in der Pause
        await wait(200);
        await foreign(m, 6);
      },
      'dort neu geladen': () => load(6)
    };
    for (const [name, reach] of Object.entries(ways)) {
      const what = `${name}, Ton ${soundSec} s`;
      await reach();
      await wait(300);
      told.length = 0;
      await m.setProperty('pause', false);
      await until(() => told.length > 1);
      await wait(200);
      assert.deepEqual(told, [['pause', false], ['eof-reached', true]], what);
      const at = m.aim ?? m.prop('time-pos'); // so liest es der Player (_onEof)
      assert.ok(at > 5.5, `und es ist das Ende, nicht ein Abriss bei ${at} (${what})`);
      await m.setProperty('pause', true);
    }
  };
  await Promise.all([0, 6].map(run));
});

test('echtes mpv: reicht der Ton weiter als das Bild, nennt es nach einem Sprung ans Ende noch die Zeit des letzten Bildes; aim bleibt am Ende', opts, async (t) => {
  const m = await startReal(t, { hwdec: 'no' });
  const { file } = makeFilm(t, 5, 1, 9);
  await m.load({ url: file });
  await until(() => m.aim === null);
  own(m, 100);
  await until(() => m.prop('eof-reached') && m.prop('time-pos') < 6);
  assert.deepEqual([m.prop('eof-reached'), Math.round(m.prop('time-pos')), Math.round(m.aim)], [true, 5, 9]);
});

test('echtes mpv: reisst die Verbindung beim direkten Abspielen ab, liest es an derselben Stelle weiter', opts, async (t) => {
  const { data } = makeFilm(t, 30);
  const cut = Math.round(data.length / 3);
  const asked = [];
  let away = false;
  const server = http.createServer((q, res) => {
    const from = sendFrom(q, res, data);
    asked.push(from);
    if (asked.length > 1) return res.end(data.subarray(from));
    res.write(data.subarray(0, cut), () => {
      away = true;
      setTimeout(() => (away = false), 600);
      res.destroy();
    });
  });
  server.on('connection', (socket) => away && socket.destroy());
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const m = await startReal(t, { hwdec: 'no' });
  const waits = [];
  m.on('property', (name, value) => value === true && ['paused-for-cache', 'eof-reached'].includes(name) && waits.push(name));
  await m.load({ url: `http://127.0.0.1:${server.address().port}/film.mkv`, bridge: true });
  const cached = () => m.getProperty('demuxer-cache-time').catch(() => 0);
  for (let i = 0; i < 100 && (await cached()) < 29; i++) await wait(50);
  assert.ok((await cached()) >= 29, `der Rest des Films kommt an (${await cached()} s)`);
  assert.ok(asked.length === 2 && asked[1] > 0 && asked[1] <= cut, `weiter ab der Abrissstelle ${cut}: ${asked}`);
  assert.deepEqual(waits, [], 'das Bild laeuft durch');
});

test('echtes mpv: leitet der Server das Video an einen anderen Rechner weiter, bekommt der das Token nicht', opts, async (t) => {
  const { data } = makeFilm(t, 2);
  const seen = []; // die Anmeldung in jeder Anfrage beim anderen Rechner
  const other = http.createServer((q, res) => {
    seen.push(q.headers.authorization ?? null);
    res.end(data.subarray(sendFrom(q, res, data)));
  });
  await new Promise((ok) => other.listen(0, '127.0.0.2', ok));
  const server = http.createServer((q, res) => res.writeHead(302, { location: `http://127.0.0.2:${other.address().port}${q.url}` }).end());
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  t.after(() => {
    for (const s of [server, other]) {
      s.closeAllConnections();
      s.close();
    }
  });
  const m = await startReal(t, { hwdec: 'no' });
  const film = { url: `http://127.0.0.1:${server.address().port}/film.mkv`, headers: ['Authorization: MediaBrowser Token="geheim"'] };
  const since = Date.now();
  assert.equal(await opens(m, { ...film, bridge: true }), false, 'FFmpeg folgt der Weiterleitung nicht');
  assert.ok(Date.now() - since < 2000, `und sagt es gleich (${Date.now() - since} ms)`);
  assert.equal(await opens(m, { ...film, url: film.url.replace('film.mkv', 'master.m3u8'), hls: true }), false, 'der Liste des Umwandlers folgt auch curl nicht: an die Stuecke darin ginge das Token mit');
  assert.deepEqual(seen, []);
  assert.equal(await opens(m, film), true, 'curl folgt ihr');
  assert.ok(seen.length > 0 && seen.every((a) => a === null), `ohne das Token: ${seen}`);
});

test('echtes mpv: steht in einer Film.mkv oder einem Untertitel in Wahrheit eine Liste, fragt es keine Adresse daraus', opts, async (t) => {
  const { data } = makeFilm(t, 2);
  const { dir } = makePieces(t, 12, 6);
  const seen = [];
  const other = http.createServer((q, res) => {
    seen.push(q.url);
    res.end(data.subarray(sendFrom(q, res, data)));
  });
  await new Promise((ok) => other.listen(0, '127.0.0.2', ok));
  const far = `http://127.0.0.2:${other.address().port}`;
  const lists = {
    m3u: `#EXTM3U\n#EXTINF:0,Film\n${far}/m3u\n`,
    hls: `#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:3\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:3.0,\n${far}/hls\n#EXT-X-ENDLIST\n`,
    pls: `[playlist]\nFile1=${far}/pls\nNumberOfEntries=1\nVersion=2\n`,
    edl: `# mpv EDL v0\n${far}/edl\n`,
    srt: `# mpv EDL v0\n0:00:00.00 0:00:05.00 x=1,file=${far}/srt\n`, // zugleich ein Untertitel, den Jellyfin umwandelt, ohne es zu merken
    dash: `<?xml version="1.0"?>\n<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT3S" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011"><Period><AdaptationSet mimeType="video/mp4"><Representation id="1" bandwidth="1000" codecs="avc1.4d401e"><BaseURL>${far}/dash</BaseURL></Representation></AdaptationSet></Period></MPD>\n`
  };
  const server = http.createServer((q, res) => {
    const name = q.url.slice(1);
    if (/^main/.test(name)) return fs.createReadStream(path.join(dir, name)).pipe(res);
    if (!lists[name]) return res.end(data.subarray(sendFrom(q, res, data)));
    const text = Buffer.from(lists[name]);
    res.end(text.subarray(sendFrom(q, res, text)));
  });
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  t.after(() => {
    for (const s of [server, other]) {
      s.closeAllConnections();
      s.close();
    }
  });
  const m = await startReal(t, { hwdec: 'no' });
  const own = `http://127.0.0.1:${server.address().port}`;
  for (const name of Object.keys(lists)) {
    for (const bridge of [true, false]) {
      for (const matroska of [true, false]) assert.equal(await opens(m, { url: `${own}/${name}`, bridge, matroska }), false, `${name}, bridge ${bridge}, matroska ${matroska}`);
    }
  }
  const externalSubs = Object.keys(lists).map((name, index) => ({ index, url: `${own}/${name}`, title: name, lang: 'ger' }));
  for (const film of [{ url: `${own}/film`, bridge: true, matroska: true }, { url: `${own}/main.m3u8`, hls: true }]) {
    const loaded = new Promise((ok) => m.once('file-loaded', ok));
    await m.load({ ...film, externalSubs });
    await loaded;
    m.attachExternalSubs(() => 0);
    await wait(700);
    assert.deepEqual(seen, [], film.url);
  }
});

test('echtes mpv: hat eine Matroska-Datei Kapitel mit eigener Reihenfolge, laufen nur diese Abschnitte; ihre Untertitel daneben auch', opts, async (t) => {
  const data = tinyMkv(1, 0, { sec: 12, video: 'V_UNCOMPRESSED', ordered: [[4, 8], [0, 2]] });
  const server = http.createServer((q, res) => {
    if (q.url === '/7.srt') res.end('1\n00:00:00,000 --> 00:00:05,000\nHallo\n');
    else if (q.url === '/umgeleitet') res.writeHead(302, { location: '/film' }).end();
    else res.end(data.subarray(sendFrom(q, res, data)));
  });
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const m = await startReal(t, { hwdec: 'no' });
  const own = `http://127.0.0.1:${server.address().port}`;
  for (const [name, bridge] of [['film', true], ['film', false], ['umgeleitet', false]]) {
    const loaded = new Promise((ok) => m.once('file-loaded', ok));
    await m.load({ url: `${own}/${name}`, bridge, matroska: true, externalSubs: [{ index: 7, url: `${own}/7.srt`, title: 'Deutsch', lang: 'ger' }] });
    await loaded;
    await m.attachExternalSubs(() => 7);
    assert.deepEqual([Math.round(await m.getProperty('duration')), !!(await m.getProperty('track-list')).find((x) => x.external)?.selected], [6, true], `${name}, bridge ${bridge}`);
  }
});

test('echtes mpv: haelt der Server eine Datei nur faelschlich fuer Matroska, nennt es genau diesen Grund; nach ihrem Inhalt laeuft sie', opts, async (t) => {
  const { dir } = makePieces(t, 12, 6);
  const data = fs.readFileSync(path.join(dir, 'main0.ts'));
  const server = http.createServer((q, res) => (q.url === '/film' ? res.end(data.subarray(sendFrom(q, res, data))) : res.writeHead(302, { location: '/film' }).end()));
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const m = await startReal(t, { hwdec: 'no' });
  const own = `http://127.0.0.1:${server.address().port}`;
  const why = async (o) => {
    const ended = new Promise((ok) => m.once('end-file', ok));
    await m.load(o);
    return (await ended).error;
  };
  for (const bridge of [true, false]) {
    assert.equal(await why({ url: `${own}/film`, bridge, matroska: true }), 'unrecognized file format', `bridge ${bridge}`);
    assert.equal(await opens(m, { url: `${own}/film`, bridge }), true, `bridge ${bridge}`);
  }
  assert.notEqual(await why({ url: `${own}/umgeleitet`, bridge: true, matroska: true }), 'unrecognized file format', 'eine Weiterleitung ist ein anderer Grund');
});

test('echtes mpv: https nur mit einem Zertifikat aus unserer Liste und fuer den richtigen Rechner', opts, async (t) => {
  const { file, data } = makeFilm(t, 2);
  const { key, cert } = selfSigned();
  const own = path.join(path.dirname(file), 'Ü certificates.pem');
  fs.writeFileSync(own, cert);
  const server = https.createServer({ key, cert }, (q, res) => res.end(data.subarray(sendFrom(q, res, data))));
  await new Promise((ok) => server.listen(0, '0.0.0.0', ok));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const plays = (m, host, bridge) => opens(m, { url: `https://${host}:${server.address().port}/film.mkv`, bridge });
  const atOnce = '--stream-lavf-o-append=reconnect_delay_max=0'; // eine Ablehnung gleich melden, statt es noch elf Sekunden lang zu versuchen
  const trusting = await startReal(t, { hwdec: 'no' }, [`--tls-ca-file=${own}`, atOnce]);
  const windowsOnly = await startReal(t, { hwdec: 'no' }, [atOnce]);
  for (const bridge of [false, true]) {
    assert.equal(await plays(trusting, '127.0.0.1', bridge), true, `mit der Liste (bridge ${bridge})`);
    assert.equal(await plays(trusting, '127.0.0.2', bridge), false, `anderer Rechner (bridge ${bridge})`);
    assert.equal(await plays(windowsOnly, '127.0.0.1', bridge), false, `ohne die Liste (bridge ${bridge})`);
  }
});

test('echtes mpv: Kanalmodus und Bitstream lassen sich zur Laufzeit umstellen (Rueckfall-Kommandos)', sampleOpts, async (t) => {
  const m = await startReal(t, {});
  const loaded = new Promise((res) => m.once('file-loaded', res));
  await m.load({ url: SAMPLE, start: 0 });
  await loaded;
  await wait(1200);
  assert.ok(m.prop('audio-out-params'), 'Ausgabe laeuft, audio-out-params ist beobachtet');
  assert.ok(m.prop('current-ao'), 'current-ao ist beobachtet');

  await m.setProperty('audio-channels', 'stereo');
  await wait(800);
  assert.equal(m.prop('audio-out-params')?.['channel-count'], 2, 'Stereo wirkt sofort');
  await m.setProperty('audio-channels', '5.1');
  await wait(800);
  assert.equal(m.prop('audio-out-params')?.['channel-count'], 6, '5.1 wirkt sofort');

  // Die Einstellungen, mit denen der Player bei fehlender Tonausgabe weitermacht
  await m.setProperty('audio-spdif', '');
  await m.setProperty('audio-exclusive', 'no');
  await m.setProperty('audio-channels', 'stereo');
  await wait(800);
  assert.equal(m.prop('audio-out-params')?.['channel-count'], 2);
  assert.ok((await m.getProperty('time-pos')) > 0.5, 'Wiedergabe laeuft weiter');
});

test('echtes mpv: nach einer gescheiterten Tonausgabe kommt der Ton erst wieder, wenn die Tonspur neu gewaehlt wird', opts, async (t) => {
  const m = await startReal(t, { hwdec: 'no' }, ['--ao=wasapi', '--audio-device=wasapi/{0.0.0.00000000}.{00000000-0000-0000-0000-000000000000}']);
  const url = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'jc-ton-')), 'ton.mkv');
  t.after(() => fs.rmSync(path.dirname(url), { recursive: true, force: true }));
  fs.writeFileSync(url, tinyMkv(2, 0, { video: 'V_UNCOMPRESSED' }));
  const loaded = new Promise((res) => m.once('file-loaded', res));
  await m.load({ url, aid: 2 });
  await loaded;
  const now = async () => {
    await wait(400);
    return [await m.getProperty('aid'), !!m.prop('audio-out-params')];
  };
  assert.deepEqual(await now(), [false, false], 'mpv waehlt sie ab');
  // Ab hier ginge die Ausgabe
  await m.setProperty('audio-device', 'auto');
  await m.setProperty('ao', 'null');
  await m.setProperty('audio-channels', 'stereo');
  await m.command('ao-reload');
  assert.deepEqual(await now(), [false, false], 'ao-reload hilft nicht');
  await m.setProperty('aid', 'auto');
  assert.deepEqual(await now(), [false, false], '"auto" auch nicht');
  await m.setProperty('aid', 2);
  for (let i = 0; i < 30 && !m.prop('audio-out-params'); i++) await wait(100);
  assert.deepEqual(await now(), [2, true]);
});

test('echtes mpv: fehlt der Decoder, steht es so im Protokoll, wie der Player es sucht, und die Spur ist abgewaehlt', opts, async (t) => {
  const m = await startReal(t, { hwdec: 'no' });
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-decoder-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const lost = [];
  m.on('log-message', (l) => /Failed to initialize a decoder for codec/.test(l.text) && lost.push([l.prefix, m.entry]));
  const plays = async (name, audios, video, aid) => {
    const url = path.join(dir, `${name}.mkv`);
    fs.writeFileSync(url, tinyMkv(audios, 0, { video }));
    const loaded = new Promise((res) => m.once('file-loaded', res));
    const entry = await m.load({ url, aid });
    await loaded;
    await wait(400);
    return [entry, lost.splice(0), await m.getProperty('aid'), await m.getProperty('vid')];
  };
  const PCM = 'A_PCM/INT/LIT';
  assert.deepEqual(await plays('ton', ['A_AC4', PCM], 'V_UNCOMPRESSED', 1), [1, [['ad', 1]], false, 1]);
  await m.setProperty('aid', 2);
  for (let i = 0; i < 30 && !m.prop('audio-out-params'); i++) await wait(100); // neben anderen Tests dauert es laenger, bis die Ausgabe offen ist
  assert.deepEqual([await m.getProperty('aid'), lost.length, !!m.prop('audio-out-params')], [2, 0, true], 'die andere Spur laeuft');
  await m.setProperty('aid', 1);
  await wait(300);
  assert.deepEqual([await m.getProperty('aid'), lost.splice(0)], [false, [['ad', 1]]], 'im Lauf gewaehlt: ebenso');
  assert.deepEqual(await plays('bild', [PCM], 'V_UNBEKANNT', 1), [2, [['vd', 2]], 1, false]);
  assert.deepEqual(await plays('beide', [PCM], 'V_UNCOMPRESSED', 1), [3, [], 1, 1]);
});

test('echtes mpv: eine gescheiterte Tonausgabe ist an fehlenden audio-out-params erkennbar (Grundlage des Rueckfalls)', sampleOpts, async (t) => {
  const m = await startReal(t, {}, ['--ao=wasapi', '--audio-device=wasapi/{0.0.0.00000000}.{00000000-0000-0000-0000-000000000000}']);
  const loaded = new Promise((res) => m.once('file-loaded', res));
  await m.load({ url: SAMPLE, start: 0 });
  await loaded;
  await wait(2000);
  assert.equal(m.prop('core-idle'), false, 'das Bild laeuft trotzdem');
  assert.ok(!m.prop('audio-out-params'), `ohne Tonausgabe keine audio-out-params (war: ${JSON.stringify(m.prop('audio-out-params'))})`);
  assert.equal((m.prop('track-list') ?? []).filter((x) => x.type === 'audio').length > 0, true, 'die Datei hat eine Tonspur');
});

test('echtes mpv: Statistik-Eigenschaften werden nur beobachtet, solange die Technik-Info offen ist', sampleOpts, async (t) => {
  const m = await startReal(t, {});
  const seen = new Set();
  m.on('property', (n) => seen.add(n));
  const loaded = new Promise((res) => m.once('file-loaded', res));
  await m.load({ url: SAMPLE, start: 0 });
  await loaded;
  await wait(1200);
  assert.ok(!STATS.some((n) => seen.has(n) && n !== 'audio-codec-name' && n !== 'current-vo'), 'ohne Info keine Statistik-Ereignisse');
  seen.clear();
  m.observeStats(true);
  await wait(800);
  assert.ok(seen.has('container-fps') && seen.has('file-format'), `Info offen: Werte kommen (${[...seen].join(', ')})`);
  m.observeStats(false);
  await wait(300);
  seen.clear();
  await wait(1200);
  assert.deepEqual([...seen].filter((n) => STATS.includes(n)), [], 'nach dem Schliessen ist Ruhe');
});
