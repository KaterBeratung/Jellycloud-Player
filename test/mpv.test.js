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
  t.after(() => m.quit());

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

  const cmds = fs.readFileSync(log, 'utf8').trim().split('\n').map((l) => JSON.parse(l));
  const headers = cmds.find((c) => c.cmd === 'set_property' && c.args[0] === 'http-header-fields');
  assert.deepEqual(headers.args[1], ['Authorization: MediaBrowser Token="t"']);
  assert.ok(cmds.some((c) => c.cmd === 'loadfile' && c.args[0] === 'http://x/video'));
  fs.rmSync(log, { force: true });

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
  next.sock = { destroyed: false, write: (line) => sent.push(JSON.parse(line)) };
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
  m.sock = { destroyed: false, write: (line) => sent.push(JSON.parse(line)) };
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

test('mpv-Controller: ein Programm, das sich nicht starten laesst, ist ein Fehler des Starts und kein Absturz', async () => {
  const m = new MpvPlayer({ exe: path.join(__dirname, 'gibt-es-nicht.exe'), args: [], pipe: `\\\\.\\pipe\\jc-none-${process.pid}-0`, connectTimeoutMs: 3000 });
  await assert.rejects(() => m.start(), /lässt sich nicht starten: .*ENOENT/);
  await m.quit();
});

test('mpv-Controller: Fehler wenn der Prozess sofort endet', async () => {
  const m = new MpvPlayer({ exe: process.execPath, spawnPrefix: ['-e', 'process.exit(3)'], args: [], pipe: `\\\\.\\pipe\\jc-none-${process.pid}`, connectTimeoutMs: 3000 });
  await assert.rejects(() => m.start(), /sofort beendet|antwortet nicht/);
});
