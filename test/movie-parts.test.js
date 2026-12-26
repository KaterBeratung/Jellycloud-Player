const test = require('node:test');
const assert = require('node:assert/strict');
const Parts = require('../src/shared/movie-parts');

// Wie MoviePartsTests der Apple-App (Build 109, 109.7): Auswahl des Teils, Laufzeit des ganzen Films, der Teil, in dem "Abspielen" weitermacht
const part = (id, { minutes = 50, resume = null, played = false, last = null } = {}) => ({
  Id: id,
  Type: 'Movie',
  RunTimeTicks: minutes === null ? undefined : minutes * 60 * 1e7,
  UserData: { PlaybackPositionTicks: resume === null ? 0 : resume * 1e7, Played: played, ...(last ? { LastPlayedDate: last } : {}) }
});

test('Teile: ohne weitere Teile ein gewoehnlicher Film; nur der erste Teil eines Films nennt ihre Zahl', () => {
  assert.equal(Parts.create(part('a'), []), null);
  assert.equal(Parts.create(part('a'), null), null);
  assert.equal(Parts.create(null, [part('b')]), null);
  assert.equal(Parts.hasParts({ Type: 'Movie', PartCount: 2 }), true);
  assert.equal(Parts.hasParts({ Type: 'Movie', PartCount: 1 }), false);
  assert.equal(Parts.hasParts({ Type: 'Episode', PartCount: 2 }), false, 'Folgen aus mehreren Dateien bietet die Apple-App nicht an');
  assert.equal(Parts.hasParts(null), false);
});

test('Teile: Laufzeit aller Teile zusammen; fehlt sie fuer einen Teil, ist sie unbekannt', () => {
  assert.equal(Parts.create(part('a', { minutes: 50 }), [part('b', { minutes: 45 })]).totalSeconds, 95 * 60);
  assert.equal(Parts.create(part('a'), [part('b', { minutes: null })]).totalSeconds, null);
});

test('Teile: "Abspielen" beginnt im Teil mit gemerkter Stelle (dem zuletzt gespielten), sonst nach gesehenen, sonst beim ersten', () => {
  assert.equal(Parts.create(part('a'), [part('b'), part('c')]).resumeIndex, 0, 'nichts angefangen');
  assert.equal(Parts.create(part('a', { played: true }), [part('b', { resume: 600 }), part('c')]).resumeIndex, 1);
  assert.equal(Parts.create(part('a', { resume: 60 }), [part('b', { resume: 600 })]).resumeIndex, 1, 'ohne Datum der spaeteste');
  // nach einer Unterbrechung in Teil 2 mit "Von vorn" wieder Teil 1 begonnen: weiter geht es im zuletzt gespielten
  const first = part('a', { resume: 60, last: '2026-11-29T20:00:00.0000000Z' });
  const second = part('b', { resume: 600, last: '2026-11-28T20:00:00.0000000Z' });
  assert.equal(Parts.create(first, [second]).resumeIndex, 0);
  assert.equal(Parts.create(part('a', { resume: 60 }), [part('b')]).resumeIndex, 0);
  assert.equal(Parts.create(part('a', { played: true }), [part('b'), part('c')]).resumeIndex, 1, 'nach gesehenen der erste offene');
  assert.equal(Parts.create(part('a', { played: true }), [part('b', { played: true })]).resumeIndex, 0, 'alles gesehen: von vorn');
});

test('Teile: gesehen ist der Film, wenn es alle Teile sind', () => {
  assert.equal(Parts.create(part('a', { played: true }), [part('b')]).played, false);
  assert.equal(Parts.create(part('a'), [part('b', { played: true })]).played, false);
  assert.equal(Parts.create(part('a', { played: true }), [part('b', { played: true })]).played, true);
});

test('Teile: Gesehen gilt fuer alle Teile; der erste kommt zuletzt, weil er den Film in den Listen vertritt', async () => {
  const film = { ...part('a', { resume: 60 }), PartCount: 2 };
  const calls = [];
  const client = (o = {}) => ({
    getAdditionalParts: async (id) => (calls.push(`Teile ${id}`), o.parts ? o.parts() : [part('b'), part('c')]),
    setPlayed: async (id, played) => {
      calls.push(`${id} ${played}`);
      if (o.fail === id) throw new Error('kein Netz');
    }
  });
  await Parts.setPlayed(client(), film, true);
  assert.deepEqual(calls.splice(0), ['Teile a', 'c true', 'b true', 'a true'], 'eine Karte kennt nur den ersten Teil: die uebrigen nennt der Server');
  await Parts.setPlayed(client(), film, false, [film, part('b')]);
  assert.deepEqual(calls.splice(0), ['b false', 'a false'], 'die Detailseite kennt ihre Teile schon');
  await Parts.setPlayed(client(), part('x'), true);
  assert.deepEqual(calls.splice(0), ['x true'], 'ein gewoehnlicher Film: eine Anfrage');
  // Scheitert ein Teil, ist der erste nicht markiert: die Mediathek zeigt den Film nicht als gesehen
  await assert.rejects(Parts.setPlayed(client({ fail: 'b' }), film, true), /kein Netz/);
  assert.deepEqual(calls.splice(0), ['Teile a', 'c true', 'b true']);
  // Ohne die Liste der Teile wird nichts gespeichert
  await assert.rejects(Parts.setPlayed(client({ parts: () => { throw new Error('503'); } }), film, true), /503/);
  assert.deepEqual(calls.splice(0), ['Teile a']);
});

test('Teile: der Stand nach "Gesehen" (marked) hat keine Stelle mehr, der Eintrag selbst bleibt, wie er war', () => {
  const p = { ...part('a', { resume: 60 }) };
  p.UserData.IsFavorite = true;
  assert.deepEqual(Parts.marked(p, true).UserData, { PlaybackPositionTicks: 0, PlayedPercentage: 0, Played: true, IsFavorite: true });
  assert.equal(p.UserData.PlaybackPositionTicks, 60 * 1e7);
  assert.equal(Parts.marked({ Id: 'ohne' }, false).UserData.Played, false);
});

test('Teile: die folgenden spielen danach weiter; eine Wahl ausserhalb gilt nicht; Restzeit ab einem Teil', () => {
  const p = Parts.create(part('a'), [part('b'), part('c')]);
  assert.deepEqual(p.following(0).map((x) => x.Id), ['b', 'c']);
  assert.deepEqual(p.following(1).map((x) => x.Id), ['c']);
  assert.deepEqual(p.following(2), []);
  const q = Parts.create(part('a', { played: true }), [part('b')]);
  assert.equal(q.indexFor(undefined), 1);
  assert.equal(q.indexFor(0), 0);
  assert.equal(q.indexFor(5), 1);
  assert.equal(q.indexFor(-1), 1);
  const r = Parts.create(part('a', { minutes: 50 }), [part('b', { minutes: 40, resume: 600 }), part('c', { minutes: 30 })]);
  assert.equal(r.remainingFrom(1), 30 * 60 + 30 * 60, 'Rest von Teil 2 (40 - 10 Min.) und Teil 3');
  assert.equal(r.remainingFrom(0), 120 * 60);
  assert.equal(Parts.create(part('a'), [part('b', { minutes: null })]).remainingFrom(0), null);
});
