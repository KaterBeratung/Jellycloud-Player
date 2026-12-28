'use strict';
/**
 * Ton und Untertitel gehen mit (seit 1.2.129): zur naechsten Folge, zum naechsten Teil, in eine andere Fassung. Ablauf im Player selbst, siehe player-rig.js; die
 * Regel steht in track-wish.js und hat eigene Tests. Geprueft wird, was der Server gefragt wird, was mpv wirklich spielt und welche Zeile im Menue den Haken hat.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const rig = require('./player-rig');
const { fileTracks, secondVersionId } = require('../tools/mock-server');

const { create, debug, until, sleep, pick, loaded, state, items } = rig;
const all = (type) => [...items.values()].filter((i) => i.Type === type);
const show = all('Series').find((s) => s.Name === 'Harbor Lights');
// Folge 1 (4K: Deutsch 1, Englisch 2, Untertitel de erzwungen 3, en 4, de 5; 1080p: Englisch 1, Deutsch 2, Untertitel en 3, de 4, de erzwungen 5),
// Folge 2 ohne Englisch (4K: Kommentar 1, Deutsch 2, Untertitel de erzwungen 3, de 4; 1080p: Deutsch 1, Untertitel de 2, de erzwungen 3),
// Folge 3 mit einer Fassung (Deutsch 1, "Commentary" 2, Englisch 3, Untertitel de erzwungen 4, en SDH 5, en 6, de 7)
const [e1, e2, e3] = all('Episode').filter((e) => e.SeriesId === show.Id && e.ParentIndexNumber === 1).sort((a, b) => a.IndexNumber - b.IndexNumber).map((e) => e.Id);
const film = all('Movie').find((m) => m.Name === 'Iron Meridian').Id; // 4K: Englisch 1, Deutsch 2, Untertitel en 3, de 4, de erzwungen 5; 1080p: Deutsch 1, Englisch 2, de erzwungen 3, en 4, de 5
const twoParts = all('Movie').find((m) => m.Name === 'Paper Moons').Id;

test.before(rig.listen);
test.after(() => {
  rig.server.closeAllConnections();
  rig.server.close();
});
const reset = async (jellyfin = 10) => {
  await debug('reset?all=1');
  await debug(`variants?on=1&jellyfin=${jellyfin}`);
  Object.assign(state.delays, { playbackInfo: 0, stopped: 0, items: 0 });
  state.faults = {};
  state.log.length = 0;
  state.progress.clear();
  state.played.clear();
};
test.beforeEach(() => reset());

const audio = (p, id) => assert.ok(pick(p, { type: 'audio', id }), `Ton ${id} gilt`);
const sub = (p, id) => assert.ok(pick(p, { type: 'sub', id }), `Untertitel ${id} gilt`);
const watch = async (t, req, o = {}) => {
  const p = await create(t, { ...o, env: { FAKE_TRACKS: JSON.stringify(fileTracks()), ...o.env } });
  await p.play(req);
  await p.running();
  return p;
};
const runs = (p, id) => until(() => p.cur?.item.Id === id && p.cur.started && !p.busy && p.state.phase === 'playing' && !p.state.buffering, 'der Titel laeuft');
const listed = (p) => until(() => p.cur.next, 'die Folgen sind bekannt');
const next = async (p, id) => {
  await listed(p);
  pick(p, { type: 'next' });
  await runs(p, id);
};
/** Die Fragen nach der Wiedergabe seit dem letzten Aufruf: Fassung, Ton, Untertitel. */
const asked = () => state.log.splice(0).filter((l) => l.at === 'PlaybackInfo').map((l) => [l.mediaSourceId, l.audioIndex, l.subtitleIndex]);
/** Neben dieser Fassung liegen seit eben Untertiteldateien in diesen Sprachen (ohne: wieder weg): der Server zaehlt alle Spuren dahinter neu. */
const beside = (id, ...languages) => debug(`beside?id=${id}&lang=${languages}`);
/** Die Zeilen mit Haken: Ton und Untertitel (null: aus). */
const checked = (p) => ['audio', 'sub'].map((type) => p.state.tracks[type].find((r) => r.selected)?.id ?? null);
/** Was mpv spielt: die wievielte Tonspur und der wievielte Untertitel der Datei. */
const plays = async (p) => {
  await sleep(100);
  return Promise.all(['aid', 'sid'].map((name) => p.mpv.getProperty(name)));
};
/** Beides. Die Haken folgen dem, was mpv meldet: unter Last kommt das ein paar Millisekunden nach dem Anfang des Stroms, also zuletzt lesen. */
const settled = async (p) => {
  const playing = await plays(p);
  return [checked(p), playing];
};

test('Naechste Folge: Sprache und Untertitel gelten, wo es sie gibt, auch ueber eine Folge ohne sie hinweg', async (t) => {
  const p = await watch(t, { itemId: e1 });
  assert.deepEqual([asked(), checked(p)], [[[e1, 1, -1]], [1, null]]);
  audio(p, 2);
  sub(p, 4);
  await until(() => checked(p).join() === '2,4', 'der Haken steht');
  assert.deepEqual(await plays(p), [2, 2]);
  await next(p, e2);
  assert.deepEqual([asked(), ...(await settled(p))], [[[e2, 2, -1]], [2, null], [2, 'no']], 'Folge 2 hat kein Englisch: die Einstellungen');
  await next(p, e3);
  assert.deepEqual([asked(), ...(await settled(p))], [[[e3, 3, 6]], [3, 6], [3, 3]], 'Folge 3: Englisch, nicht der Kommentar');
});

test('Folgenliste und von selbst nach dem Ende: dieselbe Wahl', async (t) => {
  const p = await watch(t, { itemId: e1 });
  audio(p, 2);
  await listed(p);
  asked();
  pick(p, { type: 'play-episode', id: e3 });
  await runs(p, e3);
  assert.deepEqual([asked(), checked(p)], [[[e3, 3, -1]], [3, null]]);
  await p.stop();

  const q = await watch(t, { itemId: e1, startTicks: 5405 * 1e7 }); // der Simulator endet bei 5400 s
  sub(q, 5);
  asked();
  await until(() => q.cur?.item.Id === e2 && q.cur.started, 'nach dem Countdown', 12000);
  await runs(q, e2);
  assert.deepEqual([asked(), checked(q)], [[[e2, 2, 4]], [2, 4]]);
  assert.deepEqual(await plays(q), [2, 2]);
});

test('"Untertitel aus" ist eine Wahl; ohne Wahl gilt die feste Einstellung', async (t) => {
  const player = { audioLanguage: 'de', subtitleMode: 'always', subtitleLanguage: 'de' };
  const p = await watch(t, { itemId: e1 }, { player });
  assert.deepEqual(asked(), [[e1, 1, 5]]);
  await next(p, e2);
  assert.deepEqual([asked(), checked(p)], [[[e2, 2, 4]], [2, 4]]);
  await p.stop();
  const q = await watch(t, { itemId: e1 }, { player });
  sub(q, null);
  await until(() => checked(q)[1] === null, 'aus');
  asked();
  await next(q, e2);
  await next(q, e3);
  assert.deepEqual([asked(), checked(q)], [[[e2, 2, -1], [e3, 1, -1]], [1, null]]);
});

test('Die Spur, die schon laeuft, noch einmal gewaehlt: eine Wahl; ein neuer Strom (Qualitaet) macht aus dem Laufenden keine', async (t) => {
  const p = await watch(t, { itemId: e1 });
  pick(p, { type: 'quality', mbps: 8 });
  await loaded(p, 2);
  assert.deepEqual([p.cur.audioIdx, p.cur.subIdx], [1, -1]);
  assert.deepEqual([p.cur.choice.audioIndex, p.cur.choice.subtitleIndex], [null, null]);
  audio(p, 1);
  sub(p, null);
  await sleep(200);
  assert.equal(p.loads.length, 2, 'dafuer laedt nichts neu');
  assert.deepEqual([p.cur.choice.audioIndex, p.cur.choice.subtitleIndex], [1, -1]);
  // Im Strom des Umwandlers gewaehlt: ein neuer Strom, und die Wahl geht mit
  audio(p, 2);
  await loaded(p, 3);
  assert.deepEqual([checked(p), p.cur.choice.audioIndex], [[2, null], 2]);
  asked();
  await listed(p);
  pick(p, { type: 'play-episode', id: e3 });
  await runs(p, e3);
  assert.deepEqual([asked()[0], checked(p)], [[e3, 3, -1], [3, null]]);
});

test('Lehnt der Server die Spur ab, bleibt der Haken bei der laufenden, und sie gilt nicht als gewaehlt', async (t) => {
  const p = await watch(t, { itemId: e1 });
  pick(p, { type: 'quality', mbps: 8 });
  await loaded(p, 2);
  state.faults.plan = { how: '403', left: 1 };
  audio(p, 2);
  assert.deepEqual(checked(p), [2, null], 'solange geplant wird, zeigt das Menue die Wahl');
  await until(() => p.state.notice?.kind === 'unchanged' && !p.busy, 'Hinweis');
  assert.deepEqual([checked(p), p.cur.choice.audioIndex], [[1, null], null]);
});

test('Waehrend die naechste Folge geplant wird, gilt eine Wahl schon fuer sie, und das Menue zeigt sie', async (t) => {
  const p = await watch(t, { itemId: e1 });
  await listed(p);
  asked();
  state.delays.playbackInfo = 500;
  pick(p, { type: 'play-episode', id: e3 });
  await sleep(200);
  assert.deepEqual(checked(p), [1, null], 'die Zeilen der alten Folge stehen noch');
  audio(p, 2);
  sub(p, 4);
  assert.deepEqual(checked(p), [2, 4]);
  await runs(p, e3);
  assert.deepEqual([asked().at(-1), ...(await settled(p)), p.loads.length], [[e3, 3, 6], [3, 6], [3, 3], 2], 'ein Strom, mit der Wahl');
});

test('Waehrend die neue Datei laedt, gilt eine Wahl in ihr', async (t) => {
  const p = await create(t, { env: { FAKE_TRACKS: JSON.stringify(fileTracks()), FAKE_LOAD_MS: '700' } });
  await p.play({ itemId: e1 });
  assert.equal(p.cur.started, false);
  assert.deepEqual([p.state.tracks.audio.length, checked(p)], [2, [1, null]], 'die Zeilen stehen schon da');
  audio(p, 2);
  sub(p, 5);
  assert.deepEqual(checked(p), [2, 5]);
  await p.running();
  assert.deepEqual(await settled(p), [[2, 5], [2, 3]]);
});

test('Nur Zeilen des Menues lassen sich waehlen', async (t) => {
  const p = await watch(t, { itemId: e1 });
  for (const cmd of [{ type: 'audio', id: 9 }, { type: 'audio', id: null }, { type: 'audio', id: 'mpv1' }, { type: 'sub', id: 1 }]) assert.equal(pick(p, cmd), false, JSON.stringify(cmd));
  assert.deepEqual([checked(p), p.cur.choice.audioIndex], [[1, null], null]);
});

test('Andere Fassung im Player und zurueck: dieselbe Sprache, dieselben Spuren', async (t) => {
  const p = await watch(t, { itemId: e1 });
  audio(p, 2);
  sub(p, 4);
  asked();
  pick(p, { type: 'version', id: secondVersionId(e1) });
  await loaded(p, 2);
  assert.deepEqual([asked(), checked(p)], [[[secondVersionId(e1), 1, 3]], [1, 3]]);
  pick(p, { type: 'version', id: e1 });
  await loaded(p, 3);
  assert.deepEqual([asked(), checked(p)], [[[e1, 2, 4]], [2, 4]]);
});

test('Ohne Wahl wechselt mit der Fassung auch die Sprache nicht', async (t) => {
  const p = await watch(t, { itemId: film }); // laeuft Englisch, die andere Fassung nennt Deutsch als Vorgabe
  assert.deepEqual(asked(), [[film, 1, -1]]);
  pick(p, { type: 'version', id: secondVersionId(film) });
  await loaded(p, 2);
  assert.deepEqual([asked(), checked(p)], [[[secondVersionId(film), 2, -1]], [2, null]]);
});

test('Die Fassung geht mit dem Namen mit, auch ueber eine Folge mit nur einer', async (t) => {
  const p = await watch(t, { itemId: e1, mediaSourceId: secondVersionId(e1) });
  await next(p, e2);
  await next(p, e3);
  pick(p, { type: 'play-episode', id: e1 });
  await runs(p, e1);
  assert.deepEqual(asked().map(([id]) => id), [e1, e2, e3, e1].map((id) => (id === e3 ? e3 : secondVersionId(id))));
});

test('Film aus zwei Teilen: Sprache und Untertitel gelten auch im naechsten Teil', async (t) => {
  const p = await watch(t, { itemId: twoParts });
  await until(() => p.state.parts, 'die Teile sind bekannt');
  audio(p, 2);
  sub(p, 3);
  asked();
  pick(p, { type: 'play-part', id: p.state.parts[1].id });
  await runs(p, p.state.parts[1].id);
  assert.deepEqual([asked(), checked(p)], [[[p.state.parts[1].id, 1, 4]], [1, 4]]);
});

test('Nach dem Schliessen gilt nichts mehr; was die Oberflaeche nennt, gilt als verlangt, eine unbekannte Nummer nicht', async (t) => {
  const p = await watch(t, { itemId: e1 });
  audio(p, 2);
  await p.stop();
  asked();
  await p.play({ itemId: e3 });
  await p.running();
  assert.deepEqual(asked(), [[e3, 1, -1]]);
  await p.stop();
  await p.play({ itemId: e1, mediaSourceId: e1, audioIndex: 2, subtitleIndex: 9 });
  await p.running();
  assert.deepEqual([asked(), checked(p)], [[[e1, 2, -1]], [2, null]]);
  await next(p, e2);
  await next(p, e3);
  assert.deepEqual([asked().at(-1), checked(p)], [[e3, 3, -1], [3, null]]);
});

test('Gibt es die verlangte Fassung nicht mehr, gelten auch ihre Nummern nicht', async (t) => {
  const p = await watch(t, { itemId: e1, mediaSourceId: 'weg', audioIndex: 2, subtitleIndex: 4 });
  assert.deepEqual([asked(), checked(p)], [[[e1, 1, -1]], [1, null]]);
});

test('Das Ende nennt jeden Titel, der lief: die Oberflaeche nimmt dort ihre Wahl zurueck', async (t) => {
  const p = await watch(t, { itemId: e1 });
  await next(p, e2);
  const closed = new Promise((r) => p.once('closed', r));
  await p.stop();
  const { itemId, seriesId, played } = await closed;
  assert.deepEqual([itemId, seriesId, played], [e2, show.Id, [e1, e2]]);
});

test('Untertitel, die niemand gewaehlt hat, gehoeren zu ihrem Ton: "Intelligent" entscheidet in der naechsten Folge zum neuen Ton', async (t) => {
  const p = await watch(t, { itemId: e1 }, { player: { audioLanguage: 'de', subtitleMode: 'smart', subtitleLanguage: 'de' } });
  asked();
  audio(p, 2);
  await next(p, e2);
  await next(p, e3);
  assert.deepEqual([asked(), checked(p)], [[[e2, 2, 3], [e3, 3, 7]], [3, 7]], 'Folge 2 auf Deutsch wie Folge 1, Folge 3 auf Englisch mit deutschen Untertiteln');
});

test('Stereo-Ausgabe: im naechsten Titel die Stereospur derselben Sprache, ausser man hat ihr den Mehrkanalton vorgezogen', async (t) => {
  const p = await create(t);
  p.audio = { outChannels: 2 };
  const version = (Id, ...tracks) => ({ Id, MediaStreams: [{ Index: 0, Type: 'Video' }, ...tracks.map(([Language, Channels], i) => ({ Index: i + 1, Type: 'Audio', Language, Channels, IsDefault: !i }))] });
  const both = version('b', ['ger', 6], ['eng', 6], ['eng', 2]);
  const after = (first, audioIdx, id) => p._chooseTracks({ Id: id }, both, { from: { itemId: 'a', source: first, choice: { mediaSourceId: first.Id, audioIndex: audioIdx }, audioIdx, subIdx: -1 } }).audioIndex;
  assert.equal(after(version('a', ['ger', 6], ['eng', 6]), 2, 'b'), 3, 'dort gab es Englisch nur in 5.1');
  assert.equal(after(version('a', ['ger', 6], ['eng', 2], ['eng', 6]), 3, 'b'), 2, 'dort stand beides zur Wahl');
});

test('Scheitert die naechste Folge, steht der Grund da; danach beginnt ein Start ohne die Wahl', async (t) => {
  const p = await watch(t, { itemId: e1 });
  audio(p, 2);
  await listed(p);
  state.faults.plan = { how: '403', left: 1 };
  pick(p, { type: 'next' });
  await until(() => p.state.phase === 'error' && !p.busy, 'Fehlerbild');
  assert.deepEqual([pick(p, { type: 'audio', id: 1 }), p._wish], [false, null], 'im Fehlerbild gilt keine Wahl');
  asked();
  await p.play({ itemId: e3 });
  await p.running();
  assert.deepEqual(asked(), [[e3, 1, -1]]);
});

test('Ein neuer Start im offenen Player beginnt ohne die Wahl von vorher', async (t) => {
  const p = await watch(t, { itemId: e1 });
  audio(p, 2);
  asked();
  await p.play({ itemId: e3 });
  await p.running();
  assert.deepEqual([asked(), checked(p)], [[[e3, 1, -1]], [1, null]]);
});

test('Serienstart: hat die Folge mehrere Fassungen, fragt der Player sie noch einmal einzeln', async (t) => {
  const p = await create(t);
  const reads = () => state.log.splice(0).filter((l) => l.at === 'NextUp series').length;
  await p.seriesTarget(show.Id);
  assert.equal(reads(), 1);
  assert.equal(p._primed, null, 'Folge 1 hat zwei');
  state.played.add(e1).add(e2);
  await p.seriesTarget(show.Id);
  assert.equal(p._primed.item.Id, e3, 'Folge 3 hat eine');
});

test('Ab Jellyfin 12: eine Nebenfassung ist ein eigener Eintrag; die Folge steht trotzdem in der Liste und hat eine naechste', async (t) => {
  await reset(12);
  const p = await watch(t, { itemId: secondVersionId(e1) });
  await listed(p);
  assert.deepEqual([p.cur.next.Id, p.state.episodeId], [e2, e1]);
  asked();
  pick(p, { type: 'play-episode', id: e1 }); // sie laeuft schon
  await sleep(200);
  assert.deepEqual([asked(), p.busy], [[], false]);
  await next(p, e2);
  assert.deepEqual(asked(), [[secondVersionId(e2), 1, -1]], 'in derselben Fassung');
});

// ---------- Am Server kommt eine Untertiteldatei dazu ----------

test('Auf der Seite gewaehlt, dann kommt eine Untertiteldatei dazu oder geht: es startet, was gewaehlt war, und die Sprache geht weiter', async (t) => {
  const p = await create(t, { env: { FAKE_TRACKS: JSON.stringify(fileTracks()) } });
  const page = async () => (await p.client.getItem(e1)).MediaSources[0].MediaStreams;
  const before = await page();
  await beside(e1, 'ara');
  const after = await page();
  await p.play({ itemId: e1, mediaSourceId: e1, audioIndex: 2, subtitleIndex: 4, streams: before });
  await p.running();
  assert.deepEqual([asked(), ...(await settled(p))], [[[e1, 3, 5]], [3, 5], [2, 2]], 'Englisch mit englischen Untertiteln');
  await next(p, e2);
  await next(p, e3);
  assert.deepEqual([asked(), checked(p)], [[[e2, 2, -1], [e3, 3, 6]], [3, 6]]);
  await p.stop();
  await beside(e1);
  asked();
  await p.play({ itemId: e1, mediaSourceId: e1, audioIndex: 3, subtitleIndex: 5, streams: after });
  await p.running();
  assert.deepEqual([asked(), ...(await settled(p))], [[[e1, 2, 4]], [2, 4], [2, 2]], 'und umgekehrt');
});

test('Waehrend der Wiedergabe kommt eine Untertiteldatei dazu: eine andere Qualitaet und eine andere Spur bringen, was im Menue steht', async (t) => {
  const p = await watch(t, { itemId: e1 });
  audio(p, 2);
  sub(p, 4);
  asked();
  await beside(e1, 'ara');
  pick(p, { type: 'quality', mbps: 8 });
  await loaded(p, 2);
  assert.deepEqual([asked().at(-1), checked(p), p.cur.choice.audioIndex, p.cur.choice.subtitleIndex], [[e1, 3, 5], [3, 5], 3, 5], 'weiter Englisch');
  assert.deepEqual([p.cur.source.DefaultAudioStreamIndex, p.cur.source.DefaultSubtitleStreamIndex], [2, -1], 'vorgegeben war Deutsch ohne Untertitel, nicht, was der Server sich inzwischen gemerkt hat');
  // Der Server wandelt um: jede Spur ist ein neuer Strom. Das Menue ist noch das von vorhin
  await beside(e1, 'ara', 'fre');
  audio(p, 2);
  await loaded(p, 3);
  assert.deepEqual([asked().at(-1), checked(p)], [[e1, 3, 6], [3, 6]], 'Deutsch gewaehlt, englische Untertitel');
  assert.deepEqual(p.state.tracks.audio.map((r) => `${r.id} ${r.label}`), ['3 Deutsch', '4 Englisch'], 'danach zeigt es die neue Liste');
  await beside(e1);
  pick(p, { type: 'quality', mbps: 120 });
  await loaded(p, 4);
  assert.deepEqual([asked().at(-1), ...(await settled(p))], [[e1, 1, 4], [1, 4], [1, 2]]);
  await listed(p);
  pick(p, { type: 'play-episode', id: e3 });
  await runs(p, e3);
  assert.deepEqual(asked().at(-1), [e3, 1, 6], 'die naechste Folge: Deutsch mit englischen Untertiteln');
});
