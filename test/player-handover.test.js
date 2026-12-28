'use strict';
/**
 * Der Player und die Uebertragung auf einen Fernseher (src/main/google-cast.js): er gibt den laufenden Titel ab (handover) und spielt weiter, was von dort
 * zurueckkommt (here); Stand und Befehle der Geraeteliste gehen durch ihn hindurch. Ablauf im Player selbst, siehe player-rig.js.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const rig = require('./player-rig');
const { fileTracks } = require('../tools/mock-server');

const { create, debug, until, stops, pick, state, items } = rig;
const SEC = 1e7;
const [e1, e2, e3] = rig.episodes('Harbor Lights').map((e) => e.Id);
const film = [...items.values()].find((i) => i.Type === 'Movie' && i.Name === 'Iron Meridian').Id;

test.before(rig.listen);
test.after(() => {
  rig.server.closeAllConnections();
  rig.server.close();
});
test.beforeEach(async () => {
  await debug('reset?all=1');
  await debug('variants?on=1&jellyfin=10');
  state.faults = {};
  state.log.length = 0;
  state.progress.clear();
  state.played.clear();
});
const env = { FAKE_TRACKS: JSON.stringify(fileTracks()) };
/** Fassung, Ton und Untertitel, nach denen der Server gefragt wurde. */
const asked = () => state.log.splice(0).filter((l) => l.at === 'PlaybackInfo').map((l) => [l.mediaSourceId, l.audioIndex, l.subtitleIndex]);

test('Abgeben: Stelle, Fassung und Spuren als Anfrage; der Player ist zu, und der Server kennt die Stelle schon', async (t) => {
  const p = await create(t, { env });
  assert.equal(await p.handover(), null, 'nichts laeuft');
  await p.play({ itemId: film, startTicks: 600 * SEC });
  await p.running();
  assert.ok(pick(p, { type: 'audio', id: 2 }));
  await until(() => p.state.tracks.audio.find((r) => r.selected)?.id === 2, 'Deutsch');
  await until(() => p.state.position >= 600, 'an der Stelle');
  const req = await p.handover();
  assert.deepEqual([p.active, p.cur], [false, null]);
  assert.deepEqual([req.itemId, req.mediaSourceId, req.from.audioIdx, req.from.subIdx], [film, film, 2, -1]);
  const sec = Math.round(req.startTicks / SEC);
  assert.ok(sec >= 600 && sec < 620, `Stelle ${sec}`);
  assert.deepEqual(stops().map((s) => s.id), [film]);
  assert.ok(Math.abs(stops()[0].sec - sec) <= 1, 'dieselbe Stelle');

  // Und zurueck: genau dort, ohne den Ruecksprung beim Fortsetzen, mit denselben Spuren
  p.getSettings().player.resumeRewindSec = 30;
  asked();
  await p.play({ ...req, startTicks: 900 * SEC, here: true, exact: true });
  await p.running('hier geht es weiter');
  await until(() => p.state.position > 800, 'die Stelle');
  assert.ok(p.state.position >= 900, `Stelle ${p.state.position}`);
  assert.deepEqual(asked(), [[film, 2, -1]]);

  // Lief er dort nie an ("Hier abspielen" im Fehlerfenster), beginnt er wie jeder Start: mit dem Ruecksprung
  await p.play({ ...req, startTicks: 900 * SEC, here: true, exact: false });
  await p.running('von vorn gefragt');
  await until(() => p.state.position > 800, 'die Stelle');
  assert.ok(p.state.position >= 870 && p.state.position < 900, `Stelle ${p.state.position}`);
});

test('Abgeben und zurueck, und dazwischen kommt jedes Mal eine Untertiteldatei dazu: es bleiben dieselben Spuren', async (t) => {
  const p = await create(t, { env });
  await p.play({ itemId: film });
  await p.running();
  assert.ok(pick(p, { type: 'audio', id: 2 }) && pick(p, { type: 'sub', id: 3 }));
  await until(() => p.cur.audioIdx === 2 && p.cur.subIdx === 3, 'Deutsch mit englischen Untertiteln');
  await debug(`beside?id=${film}&lang=ara`);
  const req = await p.handover();
  asked();
  await p.play({ ...req, here: true, exact: true });
  await p.running('hier geht es weiter');
  assert.deepEqual([asked(), p.cur.choice.audioIndex, p.cur.choice.subtitleIndex], [[[film, 3, 4]], 3, 4]);
  await debug(`beside?id=${film}&lang=ara,fre`);
  const later = await p.handover();
  await p.play({ ...later, here: true, exact: true });
  await p.running('noch einmal');
  assert.deepEqual(asked(), [[film, 4, 5]]);
});

test('Abgeben waehrend eines geplanten Wechsels: der geplante Titel zieht um, und hier beginnt er nicht mehr', async (t) => {
  const p = await create(t, { env });
  await p.play({ itemId: e1 });
  await p.running();
  await until(() => p.cur.next, 'die Folgen sind bekannt');
  state.delays.playbackInfo = 300;
  pick(p, { type: 'play-episode', id: e3 });
  await until(() => p._wish?.itemId === e3, 'der Wechsel wird geplant');
  const req = await p.handover();
  state.delays.playbackInfo = 0;
  assert.equal(req.itemId, e3);
  assert.ok(req.from, 'die Spuren der Folge davor gehen mit');
  await rig.sleep(400);
  assert.deepEqual([p.active, p.cur], [false, null]);
  assert.ok(!stops().some((s) => s.id === e2));
});

test('Stand und Befehle der Geraeteliste: die Steuerung bekommt den einen und schickt die anderen, auch ohne mpv', async (t) => {
  const p = await create(t, { env });
  const got = [];
  p.on('cast', (cmd) => got.push(cmd));
  p.setCast({ phase: 'ready' });
  await p.play({ itemId: film });
  await p.running();
  assert.deepEqual(p.state.cast, { phase: 'ready' }, 'schon beim Oeffnen');
  p.setCast({ phase: 'off' });
  assert.deepEqual(p.state.cast, { phase: 'off' });
  pick(p, { type: 'cast', cmd: { type: 'search', on: true } });
  await p.stop();
  pick(p, { type: 'cast', cmd: { type: 'connect', id: 'tv' } });
  assert.deepEqual(got, [{ type: 'search', on: true }, { type: 'connect', id: 'tv' }]);
});
