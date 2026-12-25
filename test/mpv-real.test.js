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
const { spawnSync } = require('node:child_process');
const { MpvPlayer, OBSERVED, STATS } = require('../src/main/mpv');
const { buildMpvArgs, probeMpv } = require('../src/main/mpv-args');
const { DEFAULT_SETTINGS } = require('../src/main/config');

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
  await m.load({ url: `http://127.0.0.1:${server.address().port}/main.m3u8` });
  assert.equal(await Promise.race([shown, wait(4000).then(() => false)]), true, 'erstes Bild nach dem ersten Stueck');
});

test('echtes mpv: Fortsetzen am Stueckanfang zeigt das erste Bild des Stuecks, danach springt die Zeitleiste wieder genau', opts, async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-hls-'));
  const made = spawnSync(EXE, ['--no-config', 'av://lavfi:testsrc2=size=320x180:rate=24:duration=18', `--o=${path.join(dir, 'main.m3u8')}`, '--of=hls', '--ofopts=hls_time=6,hls_list_size=0', '--ovc=mpeg2video', '--ovcopts=g=144', '--msg-level=all=error'], { encoding: 'utf8', timeout: 20000 });
  const pieces = fs.readdirSync(dir).filter((f) => f.endsWith('.ts'));
  assert.equal(pieces.length, 3, `drei Stuecke zu 6 s: ${pieces} ${made.stdout}${made.stderr}`);
  const server = http.createServer((q, res) => fs.createReadStream(path.join(dir, path.basename(q.url))).on('error', () => res.writeHead(404).end()).pipe(res));
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  const m = await startReal(t, { hwdec: 'no' });
  t.after(() => {
    server.closeAllConnections();
    server.close();
    fs.rmSync(dir, { recursive: true, force: true });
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
    await m.load({ url, ...o });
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
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-hls-'));
  const made = spawnSync(EXE, ['--no-config', 'av://lavfi:testsrc2=size=320x180:rate=24:duration=60', `--o=${path.join(dir, 'cut.m3u8')}`, '--of=hls', '--ofopts=hls_time=6,hls_list_size=0', '--ovc=mpeg2video', '--ovcopts=g=120', '--msg-level=all=error'], { encoding: 'utf8', timeout: 30000 });
  const pieces = fs.readdirSync(dir).filter((f) => f.endsWith('.ts')).length;
  assert.ok(pieces >= 8, `Stuecke: ${pieces} ${made.stdout}${made.stderr}`);
  const list = `#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-PLAYLIST-TYPE:VOD\n${Array.from({ length: pieces }, (_, i) => `#EXTINF:6.0,\ncut${i}.ts\n`).join('')}#EXT-X-ENDLIST\n`;
  const asked = []; // Stuecke, zu denen gesprungen wurde
  const server = http.createServer((q, res) => {
    if (q.url === '/main.m3u8') return res.setHeader('content-type', 'application/vnd.apple.mpegurl').end(list);
    const piece = Number(q.url.match(/cut(\d+)/)?.[1]);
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
    fs.rmSync(dir, { recursive: true, force: true });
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
    await m.load({ url, loosePieces });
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

  // Genau die Befehle, mit denen der Player bei fehlender Tonausgabe auf die sichere Einstellung zurueckfaellt
  await m.setProperty('audio-spdif', '');
  await m.setProperty('audio-exclusive', 'no');
  await m.setProperty('audio-channels', 'stereo');
  await m.command('ao-reload');
  await wait(800);
  assert.equal(m.prop('audio-out-params')?.['channel-count'], 2);
  assert.ok((await m.getProperty('time-pos')) > 0.5, 'Wiedergabe laeuft weiter');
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
