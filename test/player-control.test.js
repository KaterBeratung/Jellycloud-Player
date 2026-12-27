'use strict';
/**
 * Bedienung waehrend eines Wechsels (seit 1.2.129): Pause und Stopp, solange geplant oder geladen wird, die zuletzt gewaehlte Qualitaet, Spur und Fassung, Pause
 * beim Minimieren und die letzte Meldung nach einer abgelaufenen Anmeldung. Ablauf im Player selbst, siehe player-rig.js.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const rig = require('./player-rig');

const { create, signIn, debug, until, sleep, stops, pick, loaded, state, items } = rig;
const at = (sec) => sec * 1e7;
const eps = rig.episodes('Harbor Lights');
const film = [...items.values()].find((i) => i.Type === 'Movie' && i.Name === 'Iron Meridian'); // zwei Tonspuren (Index 1 und 2), mit /__debug/variants zwei Fassungen

test.before(rig.listen);
test.after(() => {
  rig.server.closeAllConnections();
  rig.server.close();
});
test.beforeEach(async () => {
  await debug('reset?all=1');
  Object.assign(state.delays, { playbackInfo: 0, stopped: 0, items: 0 });
  state.faults = {};
  state.log.length = 0;
  state.progress.clear();
});

const playing = async (t, o, item = film, sec = 600) => {
  const p = await create(t, o);
  await p.play({ itemId: item.Id, startTicks: at(sec) });
  await p.running();
  return p;
};
const inEpisode = async (t, o) => {
  const p = await playing(t, o, eps[0], 900);
  await until(() => p.cur.next, 'die naechste Folge ist bekannt');
  return p;
};
const onNext = (p) => until(() => p.cur?.item.Id === eps[1].Id && p.cur.started && !p.busy, 'Folge 2 laeuft');

test('Steuerkanal: Pause gilt auch, waehrend die naechste Folge geplant wird und laedt', async (t) => {
  for (const when of ['geplant', 'geladen']) {
    const p = await inEpisode(t, { env: { FAKE_LOAD_MS: '600' } });
    if (when === 'geplant') state.delays.playbackInfo = 500;
    pick(p, { type: 'next' });
    if (when === 'geplant') await sleep(200);
    else await until(() => p.cur?.item.Id === eps[1].Id, 'geplant');
    p.remote('Pause');
    await onNext(p);
    await sleep(500);
    assert.deepEqual([p.state.paused, p.state.position], [true, 0], when);
    p.remote('Unpause');
    await until(() => p.state.position > 0, 'laeuft weiter');
    state.delays.playbackInfo = 0;
    await p.stop();
  }
});

test('Steuerkanal: "Weiter" gilt auch, waehrend im angehaltenen Film ein neuer Strom laedt', async (t) => {
  const p = await playing(t, { env: { FAKE_LOAD_MS: '500' } });
  p.remote('Pause');
  await until(() => p.state.paused, 'haelt an');
  pick(p, { type: 'quality', mbps: 8 });
  await until(() => p.loads.length === 2, 'neuer Strom');
  assert.equal(p.cur.started, false);
  p.remote('Unpause');
  await loaded(p, 2);
  await until(() => p.state.position > p.cur.startSec, 'laeuft');
  assert.equal(p.state.paused, false);
});

test('Eine Pause gilt nur ihrem Titel: der naechste beginnt laufend, und beim Schliessen startet nichts mehr', async (t) => {
  const p = await inEpisode(t);
  p.remote('Pause');
  await until(() => p.state.paused, 'haelt an');
  pick(p, { type: 'next' });
  await onNext(p);
  await until(() => p.state.position > 0, 'laeuft');
  p.remote('Pause');
  await until(() => p.state.paused, 'haelt an');
  const sent = [];
  const { mpv } = p;
  const write = mpv.setProperty.bind(mpv);
  mpv.setProperty = (...a) => (sent.push(a), write(...a));
  const closed = p.stop();
  p.remote('Unpause');
  await closed;
  assert.deepEqual(sent.filter(([name]) => name === 'pause'), [['pause', true]]);
});

test('"Stopp" von Tastatur und Medienfenster schliesst den Player, auch beim Laden, beim Planen und am Ende', async (t) => {
  const p = await create(t, { env: { FAKE_LOAD_MS: '1500' } });
  await p.play({ itemId: film.Id, startTicks: at(600) });
  await sleep(100);
  assert.equal(p.cur.started, false);
  p.mpv.command('stop').catch(() => {}); // so kommt die Taste bei mpv an: als sein eigener Befehl
  await until(() => !p.active && !p.mpv, 'beim Laden geschlossen', 2000);
  assert.deepEqual(stops(), []); // er lief noch nicht: seine Stelle beim Server bleibt

  const q = await playing(t);
  state.delays.playbackInfo = 1000;
  pick(q, { type: 'quality', mbps: 8 });
  await sleep(200);
  q.mpv.command('stop').catch(() => {});
  await until(() => !q.active && !q.mpv, 'beim Planen der Qualitaet geschlossen', 2000);
  await until(() => stops().length === 1, 'gemeldet');
  assert.ok(stops()[0].sec >= 594);
  state.delays.playbackInfo = 0;

  const e = await create(t);
  await e.play({ itemId: eps[0].Id, startTicks: at(5405) }); // der Simulator endet bei 5400 s
  await until(() => e.cur.ended && e._countdown, 'Countdown am Ende');
  e.mpv.command('stop').catch(() => {});
  await until(() => !e.active && !e.mpv, 'im Countdown geschlossen', 2000);
});

test('Die eigenen Wechsel des Players gelten nicht als "Stopp"', async (t) => {
  const p = await inEpisode(t, { env: { FAKE_LOAD_MS: '100' } });
  for (const cmd of [{ type: 'quality', mbps: 4 }, { type: 'next' }, { type: 'quality', mbps: 0 }, { type: 'play-episode', id: eps[0].Id }, { type: 'next' }]) {
    const n = p.loads.length + 1;
    pick(p, cmd);
    await loaded(p, n);
    await until(() => p.cur.next, 'Folgenliste');
  }
  await sleep(300);
  assert.equal(p.active, true);
  await p.play({ itemId: film.Id, startTicks: at(60) }); // ein neuer Start im offenen Player
  await p.running();
  await sleep(300);
  assert.equal(p.active, true);
  await p.stop();
  // Was mpv nicht oeffnet, laedt der Player selbst noch einmal: erst mit curl, dann als Strom des Umwandlers
  const f = await playing(t, { env: { FAKE_FAIL_DIRECT: '1' } });
  assert.deepEqual(f.loads.map((l) => l.hls), [false, true]);
  await sleep(300);
  assert.equal(f.active, true);
});

test('Direkt: Ton und Untertitel, waehrend die Qualitaet noch geplant wird, gelten sofort und im neuen Strom', async (t) => {
  const p = await playing(t);
  const other = p.cur.audioIdx === 2 ? 1 : 2;
  state.delays.playbackInfo = 700;
  pick(p, { type: 'quality', mbps: 8 });
  await sleep(200);
  assert.ok(pick(p, { type: 'audio', id: other }));
  assert.equal(p.cur.audioIdx, other);
  await sleep(700); // die zweite Planung laeuft
  assert.ok(pick(p, { type: 'sub', id: 4 }));
  await loaded(p, 2);
  assert.deepEqual([p.cur.audioIdx, p.cur.subIdx, p.state.quality.mbps], [other, 4, 8]);
  assert.equal(p.loads.length, 2); // ein Strom, nicht drei
  // Aus gehoert dazu
  state.delays.playbackInfo = 500;
  pick(p, { type: 'quality', mbps: 4 });
  await sleep(200);
  assert.ok(pick(p, { type: 'sub', id: null }));
  await loaded(p, 3);
  assert.deepEqual([p.cur.audioIdx, p.cur.subIdx, p.state.quality.mbps], [other, -1, 4]);
});

test('Umwandlung: Qualitaet waehrend einer Tonspur und umgekehrt, das zuletzt Gewaehlte gilt', async (t) => {
  const p = await playing(t);
  pick(p, { type: 'quality', mbps: 8 });
  await loaded(p, 2);
  const before = p.cur.audioIdx;
  const other = before === 2 ? 1 : 2;
  state.delays.playbackInfo = 500;
  assert.ok(pick(p, { type: 'audio', id: other }));
  await sleep(200);
  assert.ok(pick(p, { type: 'quality', mbps: 4 }));
  await loaded(p, 3);
  assert.deepEqual([p.cur.audioIdx, p.state.quality.mbps], [other, 4]);
  pick(p, { type: 'quality', mbps: 12 });
  await sleep(200);
  pick(p, { type: 'quality', mbps: 8 });
  assert.ok(pick(p, { type: 'audio', id: before }));
  await loaded(p, 4);
  assert.deepEqual([p.cur.audioIdx, p.state.quality.mbps], [before, 8]);
});

test('Zu weiteren Adressen folgt mpv nur der Liste des Umwandlers; eine Matroska-Datei liest es nur als solche', async (t) => {
  const p = await playing(t);
  assert.deepEqual([p.cur.load.hls, p.cur.load.matroska], [false, true]);
  pick(p, { type: 'quality', mbps: 8 });
  await loaded(p, 2);
  assert.deepEqual([p.cur.load.hls, p.cur.load.matroska], [true, false]);
});

test('Oeffnet mpv die Datei nicht, faellt beim naechsten Versuch nur weg, woran es lag', async (t) => {
  for (const [how, bridge, matroska] of [['ffmpeg', false, true], ['kind', true, false]]) {
    const p = await playing(t, { env: { FAKE_FAIL_DIRECT: how } });
    assert.deepEqual([p.cur.load.hls, p.cur.load.bridge, p.cur.load.matroska], [false, bridge, matroska], how);
    await p.stop();
  }
});

test('Ist der Server umgezogen, sagt es die naechste Folge gleich, statt es immer wieder zu versuchen', async (t) => {
  const p = await inEpisode(t);
  p.client.fetch = async () => new Response(null, { status: 307 }); // zum Ziel geht keine Anfrage mit (net-fetch.js)
  const since = Date.now();
  pick(p, { type: 'next' });
  await until(() => p.state.phase === 'error', 'Fehlerbild');
  assert.ok(Date.now() - since < 2500, `${Date.now() - since} ms`);
  assert.match(p.state.error, /leitet zu einem anderen Server um/);
});

test('Fassung und Qualitaet: eins waehrend des anderen, beide gelten, und eine Tonspur dazu auch', async (t) => {
  await debug('variants?on=1');
  const p = await playing(t);
  const [first, second] = p.cur.item.MediaSources.map((s) => s.Id);
  state.delays.playbackInfo = 500;
  pick(p, { type: 'quality', mbps: 8 });
  await sleep(200);
  assert.ok(pick(p, { type: 'version', id: second }));
  assert.ok(pick(p, { type: 'audio', id: 2 })); // Deutsch, in der neuen Datei Spur 1
  await loaded(p, 2);
  assert.deepEqual([p.cur.res.mediaSourceId, p.state.quality.mbps, p.cur.audioIdx], [second, 8, 1]);
  pick(p, { type: 'version', id: first });
  await sleep(200);
  assert.ok(pick(p, { type: 'quality', mbps: 4 }));
  await loaded(p, 3);
  assert.deepEqual([p.cur.res.mediaSourceId, p.state.quality.mbps], [first, 4]);
  // Doch lieber die laufende: dann mit den Spuren, die sie gerade hat
  const other = p.cur.audioIdx === 2 ? 1 : 2;
  state.delays.playbackInfo = 0;
  pick(p, { type: 'audio', id: other });
  await loaded(p, 4);
  state.delays.playbackInfo = 500;
  pick(p, { type: 'version', id: second });
  await sleep(200);
  assert.ok(pick(p, { type: 'version', id: first }));
  await loaded(p, 5);
  assert.deepEqual([p.cur.res.mediaSourceId, p.cur.audioIdx], [first, other]);
});

test('Beim Wechsel des Titels gelten Qualitaet, Ton und Untertitel schon dem neuen; die Version gehoert zum alten', async (t) => {
  const p = await inEpisode(t);
  state.delays.playbackInfo = 500;
  pick(p, { type: 'next' });
  await sleep(200);
  assert.equal(pick(p, { type: 'version', id: film.Id }), false);
  for (const cmd of [{ type: 'quality', mbps: 4 }, { type: 'sub', id: 3 }]) assert.ok(pick(p, cmd), cmd.type);
  await onNext(p);
  assert.equal(p.state.quality.mbps, 4);
  await sleep(300);
  assert.deepEqual([p.loads.length, p.cur.audioIdx, p.cur.subIdx], [2, 1, 3]); // ein Strom
});

test('Lehnt der Server die Wahl ab, bleibt der Strom mit seiner Qualitaet; eine Wahl danach wird noch geplant', async (t) => {
  const p = await playing(t);
  state.faults.plan = { how: '403', left: null };
  pick(p, { type: 'quality', mbps: 8 });
  await until(() => p.state.notice?.kind === 'unchanged' && !p.busy, 'Hinweis');
  assert.deepEqual([p.loads.length, p.state.phase, p._qualityMbps()], [1, 'playing', 0]);
  state.faults = {};
  state.delays.playbackInfo = 400;
  state.faults.plan = { how: '403', left: 1 };
  pick(p, { type: 'quality', mbps: 12 });
  assert.ok(pick(p, { type: 'quality', mbps: 8 }));
  await loaded(p, 2);
  assert.equal(p.state.quality.mbps, 8);
});

test('Pause beim Minimieren: das Wiederherstellen setzt fort, ausser jemand hat inzwischen selbst bedient', async (t) => {
  const p = await playing(t, { player: { pauseOnMinimize: true } });
  p.host.emit('minimize');
  await until(() => p.state.paused, 'haelt an');
  p.host.emit('restore');
  await until(() => !p.state.paused, 'laeuft wieder');
  p.host.emit('minimize');
  await until(() => p.state.paused, 'haelt an');
  p.mpv.setProperty('pause', false); // so setzt es das Medienfenster
  await until(() => !p.state.paused, 'laeuft im Hintergrund');
  p.mpv.setProperty('pause', true);
  await until(() => p.state.paused, 'haelt an');
  p.host.emit('restore');
  await sleep(300);
  assert.equal(p.state.paused, true);
});

/** Ein Film laeuft, die Anmeldung laeuft ab, der Player schliesst: die Meldung vom Ende scheitert an 401. */
const expired = async (t) => {
  const p = await playing(t);
  p.reported = 0;
  p.on('reported', () => (p.reported += 1));
  await debug('expire');
  await p.stop();
  await until(() => !p.hasPendingReports(), 'der Versuch ist vorbei');
  state.log.length = 0;
  p.client = null; // die App hat das Profil abgemeldet
  return p;
};
const back = async (p, change = (c) => c) => {
  p.client = change(await signIn());
  p.connectionChanged();
};
const heldAt = (item = film) => Math.round((state.progress.get(item.Id) ?? 0) / 1e7); // gestartet bei 600 s mit 5 s Ruecksprung

test('Anmeldung abgelaufen: die letzte Meldung wartet ohne Takt und geht mit der naechsten Anmeldung desselben Kontos hinaus', async (t) => {
  const p = await expired(t);
  assert.equal(heldAt(), 0);
  await sleep(3500); // der Takt nach einer Stoerung der Verbindung beginnt bei 3 s
  assert.equal(state.log.some((l) => /Stopped|401/.test(l.at)), false);
  await back(p);
  // "Fortsetzen" gleich danach beginnt an der aufgehobenen Stelle, nicht an der des Servers von vorher
  state.delays.stopped = 300;
  await p.play({ itemId: film.Id });
  assert.ok(heldAt() >= 595);
  assert.equal(Math.round(p.cur.startSec), heldAt() - 5); // Ruecksprung beim Fortsetzen
  assert.equal(p.reported, 1); // die Listen laden neu
});

test('Eine Serie, die gleich nach der Anmeldung startet, kennt die aufgehobene Stelle', async (t) => {
  const p = await playing(t, {}, eps[0], 900);
  await debug('expire');
  await p.stop();
  await until(() => !p.hasPendingReports(), 'der Versuch ist vorbei');
  p.client = null;
  await back(p);
  const { episode } = await p.seriesTarget(eps[0].SeriesId);
  assert.equal(episode.Id, eps[0].Id);
  await p.play({ itemId: episode.Id });
  assert.ok(heldAt(eps[0]) >= 895);
  assert.equal(Math.round(p.cur.startSec), heldAt(eps[0]) - 5);
});

test('Schon wieder angemeldet, wenn die 401 kommt: die Meldung geht gleich noch einmal hinaus', async (t) => {
  const p = await playing(t);
  await debug('expire');
  const fresh = await signIn();
  const old = p.client;
  const report = old.reportStopped.bind(old);
  old.reportStopped = (...a) => ((p.client = fresh), p.connectionChanged(), report(...a));
  await p.stop();
  await until(() => heldAt() >= 595, 'angekommen');
});

test('Die aufgehobene Meldung verfaellt: anderes Konto, nach zehn Minuten, neuer Start, "Gesehen"', async (t) => {
  const never = async (p, what) => {
    await sleep(250);
    assert.equal(heldAt(), 0, what);
    assert.equal(stops().length, 0, what);
  };
  const p = await expired(t);
  await back(p, (c) => Object.assign(c, { userId: 'ein-anderes-konto' }));
  await never(p, 'anderes Konto');
  await back(p);
  await until(() => heldAt() >= 595, 'zurueck beim ersten Konto');

  state.progress.clear();
  const q = await expired(t);
  const now = Date.now;
  t.mock.method(Date, 'now', () => now() + 11 * 60000);
  await back(q);
  t.mock.restoreAll();
  await never(q, 'elf Minuten spaeter');

  const r = await expired(t);
  r.client = await signIn();
  r.dropStopReports(film.Id); // so meldet es main.js bei "Gesehen" und "Nicht gesehen"
  r.connectionChanged();
  await never(r, 'Gesehen');

  const s = await expired(t);
  s.client = await signIn();
  await s.play({ itemId: film.Id, resume: false });
  s.connectionChanged();
  await never(s, 'neuer Start');
});
