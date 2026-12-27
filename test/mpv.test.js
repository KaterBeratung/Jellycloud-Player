'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');
const { MpvPlayer } = require('../src/main/mpv');

const FAKE = path.join(__dirname, 'fake-mpv.js');
const make = (env = {}) => {
  const pipe = `\\\\.\\pipe\\jc-test-${process.pid}-${Math.random().toString(36).slice(2)}`;
  return new MpvPlayer({ exe: process.execPath, spawnPrefix: [FAKE], args: [`--input-ipc-server=${pipe}`], pipe, env: { ...process.env, ...env } });
};
const once = (em, ev, ms = 5000) =>
  new Promise((res, rej) => {
    const t = setTimeout(() => rej(new Error(`Zeitueberschreitung: ${ev}`)), ms);
    em.once(ev, (v) => {
      clearTimeout(t);
      res(v);
    });
  });
const waitProp = (m, name, pred, ms = 5000) =>
  new Promise((res, rej) => {
    const t = setTimeout(() => rej(new Error(`Zeitueberschreitung: ${name}`)), ms);
    const check = (n, v) => {
      if (n === name && pred(v)) {
        clearTimeout(t);
        m.off('property', check);
        res(v);
      }
    };
    m.on('property', check);
    if (pred(m.prop(name))) check(name, m.prop(name));
  });

test('mpv-Controller: Start, Laden, Seek, Pause, Spuren, Beenden', async (t) => {
  const log = path.join(os.tmpdir(), `jc-fake-${process.pid}.log`);
  const m = make({ FAKE_DURATION: '120', FAKE_LOG: log });
  await m.start();
  t.after(async () => {
    await m.quit();
    fs.rmSync(log, { force: true });
  });

  await m.load({ url: 'http://x/video', headers: ['Authorization: MediaBrowser Token="t"'], start: 30, aid: 2, sid: 1, externalSubs: [{ index: 9, url: 'http://x/s.srt', title: 'Ext', lang: 'ger' }] });
  await once(m, 'file-loaded');
  assert.equal(m.prop('duration'), 120);
  assert.ok(Math.abs(m.prop('time-pos') - 30) < 1, 'Startposition wird uebernommen');
  assert.equal(m.prop('track-list').filter((x) => x.type === 'audio').length, 2);
  assert.equal(m.prop('track-list').find((x) => x.type === 'audio' && x.id === 2).selected, true);

  await m.attachExternalSubs(() => 9);
  await waitProp(m, 'track-list', (v) => v?.some((x) => x.external && x.selected)); // der externe Untertitel wurde gewaehlt

  await m.command('seek', 117, 'absolute');
  await waitProp(m, 'time-pos', (v) => v >= 117);
  await m.setProperty('pause', true);
  const frozen = m.prop('time-pos');
  await new Promise((r) => setTimeout(r, 700));
  assert.equal(m.prop('time-pos'), frozen, 'Pause haelt die Zeit an');

  await m.setProperty('pause', false);
  await waitProp(m, 'eof-reached', (v) => v === true, 8000);

  await m.load({ url: 'http://x/liste', hls: true });
  await m.load({ url: 'http://x/film', matroska: true });
  const cmds = fs.readFileSync(log, 'utf8').trim().split('\n').map((l) => JSON.parse(l));
  const set = (name) => cmds.filter((c) => c.cmd === 'set_property' && c.args[0] === name);
  assert.deepEqual(set('http-header-fields')[0].args[1], ['Authorization: MediaBrowser Token="t"']);
  const [file, list, film] = cmds.filter((c) => c.cmd === 'loadfile');
  assert.deepEqual(file.args[3], { aid: '2', sid: '1', 'access-references': 'no' });
  // Verweisen folgt mpv nur in der Liste des Umwandlers und in Matroska, das es dann auch nur so liest; fuer die Untertitel ist damit Schluss
  assert.deepEqual([list, film].map((c) => c.args[3]), [{ aid: 'auto', sid: 'no', 'access-references': 'yes' }, { aid: 'auto', sid: 'no', 'access-references': 'yes', demuxer: 'mkv' }]);
  assert.deepEqual(set('curl-max-redirects').map((c) => c.args[1]), [16, 0, 16], 'einer Umleitung der Liste folgt es nicht');
  const [off] = set('access-references');
  assert.equal(off.args[1], 'no');
  assert.ok(cmds.indexOf(file) < cmds.indexOf(off) && cmds.indexOf(off) < cmds.findIndex((c) => c.cmd === 'sub-add'));

  await m.quit();
  assert.equal(m.exited, true);
});

test('mpv-Controller: load nennt die Nummer des Eintrags, und "end-file" sagt, wem es gilt', async (t) => {
  const m = make();
  await m.start();
  t.after(() => m.quit());
  const first = await m.load({ url: 'http://x/a' });
  const replaced = once(m, 'end-file');
  const second = await m.load({ url: 'http://x/b' });
  assert.notEqual(first, second);
  assert.deepEqual(await replaced, { reason: 'stop', error: undefined, entry: first });
  const stopped = once(m, 'end-file');
  await m.command('stop');
  assert.equal((await stopped).entry, second);
});

test('mpv-Controller: ein langsamer Untertitel haelt die Bedienung nicht auf, der gewaehlte kommt zuerst, eine neue Datei bekommt keinen', async (t) => {
  const m = make({ FAKE_SUB_MS: '500' });
  await m.start();
  t.after(() => m.quit());
  const sub = (index) => ({ index, url: `http://x/${index}.srt`, title: `S${index}`, lang: 'ger' });
  await m.load({ url: 'http://x/a', externalSubs: [sub(7), sub(8), sub(9)] });
  await once(m, 'file-loaded');
  let choice = 9;
  const attached = m.attachExternalSubs(() => choice);
  const since = Date.now();
  await m.setProperty('pause', true);
  const ms = Date.now() - since;
  assert.ok(ms < 300, `die Pause wirkt sofort (${ms} ms)`);
  const external = (await waitProp(m, 'track-list', (v) => v?.some((x) => x.external && x.selected))).filter((x) => x.external);
  assert.deepEqual(external.map((x) => x['external-filename']), ['http://x/9.srt']);

  await m.load({ url: 'http://x/b', externalSubs: [sub(9)] });
  await once(m, 'file-loaded');
  await attached;
  await new Promise((r) => setTimeout(r, 600));
  assert.equal(m.prop('track-list').some((x) => x.external), false, 'Untertitel der vorigen Datei');

  // Waehrend er laedt, waehlt der Nutzer "Aus": dabei bleibt es
  const late = m.attachExternalSubs(() => choice);
  choice = -1;
  await late;
  const added = (await waitProp(m, 'track-list', (v) => v?.some((x) => x.external))).find((x) => x.external);
  assert.equal(added.selected, false);
});

test('mpv-Controller: ein gescheiterter Untertitel kommt mit einem spaeteren Versuch, nur er und nur, wenn er noch gewuenscht ist', async (t) => {
  const log = path.join(os.tmpdir(), `jc-fake-sub-${process.pid}.log`);
  const m = make({ FAKE_SUB_FAIL: '1', FAKE_LOG: log });
  await m.start();
  t.after(async () => {
    await m.quit();
    fs.rmSync(log, { force: true });
  });
  const sub = (index) => ({ index, url: `http://x/${index}.srt`, title: `S${index}`, lang: 'ger' });
  await m.load({ url: 'http://x/a', externalSubs: [sub(7), sub(8)] });
  await once(m, 'file-loaded');
  const externals = () => m.prop('track-list').filter((x) => x.external);
  const attached = m.attachExternalSubs(() => 8);
  await waitProp(m, 'track-list', (v) => v?.some((x) => x.external));
  assert.deepEqual(externals().map((x) => [x['external-filename'], x.selected]), [['http://x/7.srt', false]], 'die uebrigen warten nicht auf den gescheiterten');
  await attached;
  assert.deepEqual(externals().map((x) => [x['external-filename'], x.selected]), [['http://x/7.srt', false], ['http://x/8.srt', true]]);
  const asked = fs.readFileSync(log, 'utf8').trim().split('\n').map((l) => JSON.parse(l)).filter((c) => c.cmd === 'sub-add').map((c) => c.args[0]);
  assert.deepEqual(asked, ['http://x/8.srt', 'http://x/7.srt', 'http://x/8.srt'], 'noch einmal nur der gescheiterte');
});

/** Eine Pipe, die nur merkt, welche Untertitel mpv laden soll. */
const subsOnly = (sent) => ({ destroyed: false, write: (line) => line.includes('"sub-add"') && sent.push(JSON.parse(line)) });

test('mpv-Controller: waehlt der Nutzer waehrend der Pause "Aus", bleibt der spaete Untertitel aus; ein neuer Film bekommt keinen Versuch mehr', async (t) => {
  const m = make({ FAKE_SUB_FAIL: '1' });
  await m.start();
  t.after(() => m.quit());
  const externalSubs = [{ index: 7, url: 'http://x/7.srt', title: 'S7', lang: 'ger' }];
  await m.load({ url: 'http://x/a', externalSubs });
  await once(m, 'file-loaded');
  let choice = 7;
  const attached = m.attachExternalSubs(() => choice);
  await new Promise((r) => setTimeout(r, 300));
  choice = -1;
  await attached;
  const [track] = (await waitProp(m, 'track-list', (v) => v?.some((x) => x.external))).filter((x) => x.external);
  assert.equal(track.selected, false);

  const next = new MpvPlayer({ exe: '', args: [], pipe: '' });
  const sent = [];
  next.sock = subsOnly(sent);
  next._externalSubs = externalSubs;
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const stopped = next.attachExternalSubs(() => 7);
  next._onData(`${JSON.stringify({ request_id: sent[0].request_id, error: 'error running command' })}\n`);
  await new Promise((r) => setImmediate(r));
  next._externalSubs = [];
  t.mock.timers.tick(3000);
  await stopped;
  assert.equal(sent.length, 1);
});

test('mpv-Controller: kommt ein Untertitel nie, hoert das Fragen auf, ohne dass ein Fehler nach aussen dringt', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const m = new MpvPlayer({ exe: '', args: [], pipe: '' });
  const sent = [];
  m.sock = subsOnly(sent);
  m._externalSubs = [{ index: 7, url: 'http://x/7.srt', title: 'S7', lang: 'ger' }];
  let over = false;
  const attached = m.attachExternalSubs(() => 7).then(() => (over = true));
  const fail = async () => {
    m._onData(`${JSON.stringify({ request_id: sent.at(-1).request_id, error: 'error running command' })}\n`);
    await new Promise((r) => setImmediate(r));
  };
  for (const [i, wait] of [3000, 10000, 30000, 60000, 60000].entries()) {
    await fail();
    t.mock.timers.tick(wait - 1);
    await new Promise((r) => setImmediate(r));
    assert.equal(sent.length, i + 1, `vor Ablauf der Pause ${wait}`);
    t.mock.timers.tick(1);
    await new Promise((r) => setImmediate(r));
    assert.equal(sent.length, i + 2, `nach der Pause ${wait}`);
    assert.equal(over, false);
  }
  await fail();
  await attached;
  assert.equal(sent.length, 6);
});

test('mpv-Controller: ein Untertitel darf so lange laden, wie der Server braucht; jeder andere Befehl hat eine Frist', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const m = new MpvPlayer({ exe: '', args: [], pipe: '' });
  const sent = [];
  m.sock = { destroyed: false, write: (line) => sent.push(JSON.parse(line)) };
  const pause = assert.rejects(m.setProperty('pause', true), /Zeitüberschreitung bei set_property/);
  const sub = m.commandAsync('sub-add', 'http://x/9.srt', 'auto', 'S9', 'ger');
  t.mock.timers.tick(60000);
  await pause;
  m._onData(`${JSON.stringify({ request_id: sent[1].request_id, error: 'success', data: { id: 4 } })}\n`);
  assert.deepEqual(await sub, { id: 4 }, 'die Antwort nach einer Minute zaehlt noch');
  // Endet mpv, bleibt nichts offen
  const open = assert.rejects(m.commandAsync('sub-add', 'http://x/8.srt'), /beendet/);
  m._failPending(new Error('mpv wurde beendet'));
  await open;
});

/** Was mpv sagt, von Hand: Zeilen wie aus der Pipe, in der Reihenfolge, die am echten gemessen ist. */
const change = (name, data) => ({ event: 'property-change', name, data });
const SEEK = { event: 'seek' };
const SHOWN = { event: 'playback-restart' };
const begins = (to) => [SEEK, change('time-pos', to), change('seeking', true)];
const lands = [SHOWN, change('seeking', false)];
const runs = (from) => [0.04, 0.08].map((s) => change('time-pos', from + s));
/** Ein Controller ohne mpv: says() spielt ihm Zeilen vor, sent sind seine Befehle. */
const scripted = () => {
  const m = new MpvPlayer({ exe: '', args: [], pipe: '' });
  const sent = [];
  m.sock = { destroyed: false, write: (line) => sent.push(JSON.parse(line)) };
  const answer = (s, data = null) => ({ request_id: s.request_id, error: 'success', data });
  const says = (...lines) => m._onData(lines.flat(2).map((l) => `${JSON.stringify(l)}\n`).join(''));
  /** Die App springt dorthin, und mpv beginnt. */
  const jumps = (to) => {
    m.seek(to);
    says(answer(sent.at(-1)), begins(to));
  };
  return { m, sent, answer, says, jumps };
};

test('mpv-Controller: nach schnellen Drucken nennt aim das letzte Ziel, ob mpv sie zusammenfasst oder einzeln ausfuehrt', () => {
  const orders = {
    'ein Sprung fuer beide': ([a, b]) => [a, b, begins(63), lands],
    'der erste beginnt vor dem zweiten Druck': ([a, b]) => [a, begins(73), b, lands, begins(63), lands]
  };
  for (const [name, order] of Object.entries(orders)) {
    const { m, sent, answer, says } = scripted();
    for (const to of [73, 63]) m.seek(to);
    assert.ok(sent.every((s) => s.async), 'nur so steht die Antwort in der Reihe der Ereignisse');
    says(order(sent.map((s) => answer(s))));
    assert.equal(m.aim, 63, name);
    says(runs(63));
    assert.equal(m.aim, null, `${name}: der Film laeuft von dort`);
  }
});

test('mpv-Controller: beginnt das Stueck erst hinter dem Ziel, holt mpv es frueher, nach schnellen Drucken fuer das letzte, und hoechstens zweimal', async () => {
  const { m, sent, answer, says } = scripted();
  m.loosePieces = 6;
  for (const to of [73, 63]) m.seek(to);
  const [a, b] = sent.filter((s) => s.command[0] === 'seek');
  says(answer(a), begins(73), answer(b), lands);
  const late = { 'demuxer-cache-state': { 'reader-pts': 66 }, seeking: true, 'time-pos': 63 };
  const earlier = [];
  for (let i = 0; i < 3; i++) {
    sent.length = 0;
    says(begins(63));
    says(sent.filter((s) => s.command[0] === 'get_property').map((s) => answer(s, late[s.command[1]])));
    await new Promise((r) => setImmediate(r));
    earlier.push(sent.find((s) => s.command[1] === 'hr-seek-demuxer-offset')?.command[2]);
  }
  assert.deepEqual(earlier, [6, 12, undefined]);
});

test('mpv-Controller: springt das Medienfenster von Windows, nennt aim dessen Ziel, auch ganz am Ende; springt mpv selbst, bleibt es beim Ziel davor', () => {
  const END = change('eof-reached', true);
  const LAST = change('time-pos', 120);
  // Das Medienfenster: davor steht das Bild eines eigenen Sprungs in der Pause
  const foreign = {
    'mitten in den Film': [[begins(95), lands], 95],
    'noch einmal': [[begins(95), lands, begins(30)], 30],
    'ans Ende, mit "Weiter" ist der Film vorbei': [[begins(120), lands, END], 120],
    'gezogen bis ans Ende': [[begins(95), begins(120), lands, END], 120]
  };
  for (const [name, [lines, aim]] of Object.entries(foreign)) {
    const { m, says, jumps } = scripted();
    jumps(63);
    says(lands, lines);
    assert.equal(m.aim, aim, name);
  }
  // mpv selbst: vom Ziel kam nichts, es zeigt das letzte Bild und meldet das Ende
  const own = {
    'mit Ton': [lands, SEEK, END, LAST, change('seeking', true), lands],
    'ohne Ton': [SHOWN, SEEK, END, LAST, lands],
    'die Zeit vor dem Ende': [lands, SEEK, SHOWN, LAST, END, change('seeking', false)]
  };
  for (const [name, lines] of Object.entries(own)) {
    const { m, says, jumps } = scripted();
    jumps(63);
    says(lines);
    assert.equal(m.aim, 63, `${name}, nach einem eigenen Sprung`);
    says(begins(95), lines);
    assert.equal(m.aim, 95, `${name}, nach einem des Medienfensters`);
  }
});

test('mpv-Controller: kam das Ende in der Pause, meldet mpv es nicht; "Weiter" fragt nach, und ein Sprung nimmt es wieder zurueck', async () => {
  const { m, sent, answer, says, jumps } = scripted();
  const ends = [];
  m.on('property', (name, value) => name === 'eof-reached' && ends.push(value));
  /** "Weiter", und mpv antwortet auf die Frage nach dem Ende. */
  const resumes = async (ended, before = () => {}) => {
    says(change('pause', true));
    sent.length = 0;
    says(change('pause', false));
    assert.deepEqual(sent.map((s) => s.command), [['get_property', 'eof-reached']]);
    before();
    says(answer(sent[0], ended));
    await new Promise((r) => setImmediate(r));
  };
  says(change('eof-reached', false), change('pause', false));
  assert.deepEqual([sent.length, ends], [0, [false]], 'ohne Pause davor fragt niemand');
  ends.length = 0;
  await resumes(false);
  assert.deepEqual(ends, []);
  await resumes(true);
  assert.deepEqual([ends, m.prop('eof-reached')], [[true], true]);
  await resumes(true);
  assert.deepEqual(ends, [true], 'nur einmal');
  jumps(63);
  assert.equal(m.prop('eof-reached'), false, 'nach einem Sprung gilt es nicht mehr');
  await resumes(true, () => m.seek(10));
  assert.deepEqual(ends, [true], 'die Antwort kam zu spaet: es geht schon anderswohin');
});

test('mpv-Controller: ein Programm, das sich nicht starten laesst, ist ein Fehler des Starts und kein Absturz', async () => {
  const m = new MpvPlayer({ exe: path.join(__dirname, 'gibt-es-nicht.exe'), args: [], pipe: `\\\\.\\pipe\\jc-none-${process.pid}-0`, connectTimeoutMs: 3000 });
  await assert.rejects(() => m.start(), /lässt sich nicht starten: .*ENOENT/);
  await m.quit();
});

test('mpv-Controller: Fehler wenn der Prozess sofort endet', async () => {
  const m = new MpvPlayer({ exe: process.execPath, spawnPrefix: ['-e', 'process.exit(3)'], args: [], pipe: `\\\\.\\pipe\\jc-none-${process.pid}`, connectTimeoutMs: 3000 });
  await assert.rejects(() => m.start(), /sofort beendet|antwortet nicht/);
});
