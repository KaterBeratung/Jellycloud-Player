'use strict';
/**
 * Spuren, die mpv nicht aus der Datei spielen kann (seit 1.2.129): ausgeblendete Untertitel, Ton und Bilduntertitel aus Dateien neben dem Film, Formate ohne
 * Decoder, eine Tonausgabe, die sich nicht oeffnen laesst. Ablauf im Player selbst, siehe player-rig.js; wie sich mpv dabei verhaelt, belegt mpv-real.test.js.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const rig = require('./player-rig');
const { PlayerController } = require('../src/main/player');
const { fileTracks } = require('../tools/mock-server');

const { create, debug, until, sleep, loaded, state, items } = rig;
const film = (name) => [...items.values()].find((i) => i.Type === 'Movie' && i.Name === name).Id;
const beside = film('Neon Harbor'); // daneben: Deutsch 0 (Text), Deutsch 1 (Bild), Spanisch 2 (Ton); in der Datei: Englisch 4 (TrueHD), Deutsch 5 (Dolby Digital), Untertitel en 6, de erzwungen 7
const hidden = film('The Last Lighthouse'); // Englisch 1, Deutsch 2, Untertitel de 3 und en 5; dazwischen und dahinter blendet der Server Bilduntertitel aus

test.before(rig.listen);
test.after(() => {
  rig.server.closeAllConnections();
  rig.server.close();
});
test.beforeEach(async () => {
  await debug('reset?all=1');
  await debug('limits?clear=1');
  await debug('variants?on=1');
  Object.assign(state.delays, { playbackInfo: 0, stopped: 0, items: 0 });
  state.faults = {};
  state.log.length = 0;
  state.progress.clear();
});

const watch = async (t, req, { env, ...o } = {}) => {
  const p = await create(t, { ...o, env: { FAKE_TRACKS: JSON.stringify(fileTracks()), ...env } });
  await p.play(req);
  await until(() => p.state.phase === 'playing' && !p.state.buffering, 'die Wiedergabe laeuft');
  return p;
};
const pick = (p, type, id) => assert.ok(p._onCommand({ type, id }) !== false, `${type} ${id} gilt`);
/** Die Fragen seit dem letzten Aufruf: Ton, Untertitel, ohne Direct Play. */
const asked = () => state.log.splice(0).filter((l) => l.at === 'PlaybackInfo').map((l) => [l.audioIndex, l.subtitleIndex, l.enableDirectPlay === false]);
const ids = (p) => ['audio', 'sub'].map((type) => p.state.tracks[type].map((r) => r.id));
const checked = (p) => ['audio', 'sub'].map((type) => p.state.tracks[type].find((r) => r.selected)?.id ?? null);
const plays = (p) => Promise.all(['aid', 'sid'].map((name) => p.mpv.getProperty(name)));
const notice = (p) => p.state.notice?.kind ?? null;

// ---------- Spuren ausserhalb der Datei ----------

test('Blendet der Server Untertitel aus, laeuft trotzdem der gewaehlte, und das Menue nennt ihn richtig', async (t) => {
  const p = await watch(t, { itemId: hidden, mediaSourceId: hidden, subtitleIndex: 5 });
  await sleep(100);
  assert.deepEqual([asked(), checked(p), await plays(p)], [[[1, 5, false]], [1, 5], [1, 3]], 'in der Datei ist es der dritte');
  assert.deepEqual(p.state.tracks.sub.map((r) => [r.id, r.label, r.detail]), [[3, 'Deutsch', 'SRT'], ['mpv2', 'Deutsch', 'PGS'], [5, 'Englisch', 'SRT'], ['mpv4', 'Englisch', 'PGS']]);
  pick(p, 'sub', 3);
  await sleep(100);
  assert.deepEqual([checked(p), await plays(p), p.cur.subIdx, p.loads.length], [[1, 3], [1, 1], 3, 1]);
});

test('Ton und Bilduntertitel aus Dateien neben dem Film stehen im Menue; ihre Wahl wandelt um, die einer Spur der Datei laeuft wieder direkt', async (t) => {
  const p = await watch(t, { itemId: beside });
  await until(() => p.state.tracks.sub.length === 4, 'der Untertitel daneben haengt an');
  assert.deepEqual([asked(), ids(p), checked(p)], [[[4, -1, false]], [[2, 4, 5], [0, 1, 6, 7]], [4, null]], 'in der Reihenfolge des Servers');
  pick(p, 'audio', 2);
  assert.deepEqual(checked(p), [2, null], 'der Haken steht sofort');
  p._onProperty('track-list', p.mpv.prop('track-list'));
  assert.deepEqual(checked(p), [2, null], 'auch wenn mpv inzwischen etwas meldet');
  await loaded(p, 2);
  assert.deepEqual([asked(), p.loads.at(-1).hls, checked(p), notice(p)], [[[2, -1, false]], true, [2, null], null], 'der Server entscheidet selbst, dass er umwandelt');
  pick(p, 'audio', 5);
  await loaded(p, 3);
  await sleep(100);
  assert.deepEqual([asked(), p.loads.at(-1).hls, checked(p), await plays(p)], [[[5, -1, false]], false, [5, null], [2, 'no']]);
  pick(p, 'sub', 1);
  await loaded(p, 4);
  assert.deepEqual([asked(), p.loads.at(-1).hls, checked(p)], [[[5, 1, false]], true, [5, 1]]);
  pick(p, 'sub', null);
  await loaded(p, 5);
  assert.deepEqual([asked(), p.loads.at(-1).hls, checked(p)], [[[5, -1, false]], false, [5, null]]);
});

test('Lehnt der Server die Tondatei ab, laeuft der Film weiter wie bisher', async (t) => {
  const p = await watch(t, { itemId: beside });
  state.faults.plan = { how: '403', left: 1 };
  pick(p, 'audio', 2);
  await until(() => notice(p) === 'unchanged' && !p.busy, 'Hinweis');
  assert.deepEqual([checked(p), p.cur.audioIdx, p.cur.choice.audioIndex, p.loads.length], [[4, null], 4, null, 1]);
});

test('Darf nicht umgewandelt werden, fehlen diese Zeilen, auch waehrend die Datei laedt', async (t) => {
  const p = await create(t, { env: { FAKE_TRACKS: JSON.stringify(fileTracks()), FAKE_LOAD_MS: '500' }, player: { allowTranscode: false } });
  await p.play({ itemId: beside });
  assert.deepEqual([p.cur.started, ids(p)], [false, [[4, 5], [0, 6, 7]]]);
  await p.running();
  await until(() => p.state.tracks.sub.length === 3, 'der Untertitel daneben haengt an');
  assert.deepEqual(ids(p), [[4, 5], [0, 6, 7]]);
});

test('Liegt die gewuenschte Sprache nur als Tondatei daneben und darf nicht umgewandelt werden, laeuft der Film mit dem Ton der Datei', async (t) => {
  const spanish = { audioLanguage: 'spa' };
  const p = await watch(t, { itemId: beside }, { player: { ...spanish, allowTranscode: false } });
  assert.deepEqual([asked(), p.loads.map((l) => l.hls), checked(p)], [[[4, -1, false]], [false], [4, null]], 'in der App ausgeschaltet: eine Frage');
  await p.stop();
  state.log.length = 0;
  await debug('limits?convert=0');
  const q = await watch(t, { itemId: beside }, { player: spanish });
  assert.deepEqual([asked(), q.loads.map((l) => l.hls), checked(q)], [[[2, -1, false], [4, -1, false]], [false], [4, null]], 'dem Konto verboten: das zeigt erst die Antwort');
  pick(q, 'audio', 2);
  await until(() => notice(q) === 'unchanged' && !q.busy, 'Hinweis');
  assert.deepEqual([checked(q), q.loads.length], [[4, null], 1], 'von Hand gewaehlt: es bleibt, wie es war');
});

test('Wandelt der Server nur um, und das ist ausgeschaltet, startet der Titel nicht, und die Meldung nennt die Einstellung', async (t) => {
  const p = await create(t, { player: { allowTranscode: false } });
  await debug('limits?local=0&server=8000000');
  await assert.rejects(p.play({ itemId: beside }), { code: 'OnlyTranscoded' });
  assert.deepEqual([asked().length, p.loads.length, await p.outlook({ itemId: beside }).catch((e) => e.code)], [1, 0, 'OnlyTranscoded']);
});

// ---------- mpv fehlt der Decoder ----------

for (const early of [false, true]) {
  test(`Kann mpv den Ton nicht lesen, wandelt der Server ihn einmal um (${early ? 'vor' : 'nach'} file-loaded gemeldet)`, async (t) => {
    const p = await watch(t, { itemId: beside }, { env: { FAKE_NO_DECODER: 'truehd', ...(early && { FAKE_DECODER_EARLY: '1' }) } });
    await loaded(p, 2);
    assert.deepEqual([asked(), p.loads.map((l) => l.hls), notice(p), checked(p)], [[[4, -1, false], [4, -1, true]], [false, true], 'transcodeFallback', [4, null]]);
    await sleep(4500);
    assert.deepEqual([p.loads.length, notice(p), p.state.audioCfg.mode], [2, 'transcodeFallback', 'auto'], 'dabei bleibt es, und der Ton faellt nicht auf Stereo');
    // Eine Spur, die mpv lesen kann, laeuft wieder direkt; die unlesbare geht dann gleich ueber den Server
    pick(p, 'audio', 5);
    await loaded(p, 3);
    pick(p, 'audio', 4);
    await loaded(p, 4);
    assert.deepEqual([asked(), p.loads.map((l) => l.hls)], [[[5, -1, false], [4, -1, true]], [false, true, false, true]]);
  });
}

test('Kommt danach eine Untertiteldatei dazu, bleibt es dieselbe Spur, die mpv nicht lesen kann', async (t) => {
  const p = await watch(t, { itemId: beside }, { env: { FAKE_NO_DECODER: 'truehd' } });
  await loaded(p, 2);
  asked();
  await debug(`beside?id=${beside}&lang=ara`);
  pick(p, 'audio', 5);
  await loaded(p, 3);
  assert.deepEqual([asked(), p.loads.at(-1).hls, checked(p), p.cur.unreadable], [[[6, -1, false]], false, [6, null], [5]], 'Deutsch laeuft direkt');
  pick(p, 'audio', 5);
  await loaded(p, 4);
  assert.deepEqual([asked(), p.loads.at(-1).hls, checked(p)], [[[5, -1, true]], true, [5, null]], 'Englisch geht gleich ueber den Server');
});

test('Eine unlesbare Tonspur im Menue gewaehlt: der Server wandelt sie um, der Rest bleibt', async (t) => {
  const p = await watch(t, { itemId: beside }, { env: { FAKE_NO_DECODER: 'ac3' } });
  pick(p, 'sub', 6);
  pick(p, 'audio', 5);
  await loaded(p, 2);
  assert.deepEqual([asked(), notice(p), checked(p), p.cur.choice.audioIndex], [[[4, -1, false], [5, 6, true]], 'transcodeFallback', [5, 6], 5]);
});

test('Wird waehrenddessen schon ein neuer Strom geplant, gilt es fuer ihn: ein Laden', async (t) => {
  const p = await watch(t, { itemId: beside }, { env: { FAKE_NO_DECODER: 'ac3' } });
  asked();
  state.delays.playbackInfo = 400;
  p._onCommand({ type: 'quality', mbps: 120 });
  await sleep(50);
  pick(p, 'audio', 5);
  await loaded(p, 2);
  assert.deepEqual([asked().at(-1), p.loads.map((l) => l.hls), checked(p)], [[5, -1, true], [false, true], [5, null]]);
});

test('Kann mpv das Bild nicht lesen, wandelt der Server um, und dabei bleibt es auch mit einer anderen Tonspur', async (t) => {
  const p = await watch(t, { itemId: beside }, { env: { FAKE_NO_DECODER: 'hevc' } });
  await loaded(p, 2);
  assert.equal(notice(p), 'transcodeFallback');
  pick(p, 'audio', 5);
  await loaded(p, 3);
  assert.deepEqual([asked(), p.loads.map((l) => l.hls)], [[[4, -1, false], [4, -1, true], [5, -1, true]], [false, true, true]]);
});

test('Darf nicht umgewandelt werden, sagt ein Hinweis, woran es liegt; der Rest laeuft weiter, und eine lesbare Spur ist gleich zu hoeren', async (t) => {
  const p = await watch(t, { itemId: beside }, { env: { FAKE_NO_DECODER: 'truehd' }, player: { allowTranscode: false } });
  await until(() => notice(p) === 'unplayable', 'Hinweis');
  await sleep(4500);
  assert.deepEqual([p.loads.length, notice(p), p.state.audioCfg.mode, p.state.phase], [1, 'unplayable', 'auto', 'playing']);
  pick(p, 'audio', 5);
  await until(() => p.state.audioOut?.active, 'die andere Spur ist zu hoeren');
  assert.deepEqual([p.loads.length, checked(p)], [1, [5, null]]);
});

test('Ebenso, wenn der Server das Umwandeln ablehnt', async (t) => {
  const p = await watch(t, { itemId: beside }, { env: { FAKE_NO_DECODER: 'ac3' } });
  state.faults.plan = { how: '403', left: 1 };
  pick(p, 'audio', 5);
  await until(() => notice(p) === 'unplayable' && !p.busy, 'Hinweis');
  assert.deepEqual([p.state.phase, p.loads.length], ['playing', 1]);
  pick(p, 'audio', 4);
  await sleep(200);
  assert.deepEqual([checked(p), (await plays(p))[0], p.loads.length], [[4, null], 1, 1]);
});

// ---------- Tonausgabe ----------

test('Oeffnet das Geraet die Tonausgabe nicht, geht es in Stereo weiter: die Tonspur wird neu gewaehlt', async (t) => {
  const p = await watch(t, { itemId: beside, mediaSourceId: beside, audioIndex: 5 }, { env: { FAKE_NO_AO: '1' } });
  assert.ok(!p.state.audioOut?.active);
  await until(() => notice(p) === 'audioFallback' && p.state.audioOut?.active, 'der Ton ist da');
  assert.deepEqual([(await plays(p))[0], p.state.audioCfg.mode, p.loads.length], [2, 'stereo', 1], 'dieselbe Spur');
});

test('Die Kontrolle der Tonausgabe zaehlt nur, was laeuft: auch nach einer langen Pause geht es in Stereo weiter', (t) => {
  t.mock.timers.enable({ apis: ['setInterval'] });
  const now = { pause: false, 'core-idle': false };
  const seconds = (n) => t.mock.timers.tick(n * 1000);
  /** Beginnt die Kontrolle eines Titels mit diesen Tonspuren und nennt, wie oft sie zurueckgefallen ist. */
  const control = (audio) => {
    let times = 0;
    const p = { cur: {}, mpv: { prop: (name) => now[name] }, state: { tracks: { audio } }, _audioFallback: () => times++ };
    PlayerController.prototype._watchAudio.call(p, p.cur);
    return { p, times: () => times };
  };
  const film = control([{}]);
  seconds(2);
  now.pause = true;
  seconds(300);
  now.pause = false;
  assert.equal(film.times(), 0);
  seconds(1);
  assert.equal(film.times(), 1, 'nach drei gespielten Sekunden');
  seconds(60);
  assert.equal(film.times(), 1, 'einmal');
  // Eine Datei ohne Ton: nach einer halben Minute ist es vorbei, auch wenn dann noch etwas kaeme
  const mute = control([]);
  seconds(31);
  mute.p.state.tracks.audio.push({});
  seconds(60);
  assert.equal(mute.times(), 0);
});

test('Eine Kanalzahl, die das Geraet nicht annimmt: nach ein paar Sekunden wieder Stereo; eine passende bringt den Ton gleich', async (t) => {
  const p = await watch(t, { itemId: beside }, { env: { FAKE_NO_AO: 'surround' } });
  await until(() => p.state.audioOut?.active, 'die Vorgabe geht');
  p._onCommand({ type: 'channels', value: '5.1' });
  await until(() => p.state.audioOut?.active === false, 'kein Ton');
  p._onCommand({ type: 'channels', value: 'stereo' });
  await until(() => p.state.audioOut?.active, 'gleich wieder Ton', 1500);
  assert.notEqual(notice(p), 'audioFallback');
  for (let i = 0; i < 2; i++) {
    p._onCommand({ type: 'channels', value: '7.1' });
    await until(() => p.state.audioOut?.active === false, 'kein Ton');
    await until(() => notice(p) === 'audioFallback' && p.state.audioOut?.active && p.state.audioCfg.mode === 'stereo', 'zurueck auf Stereo');
  }
});
