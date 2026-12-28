const test = require('node:test');
const assert = require('node:assert/strict');
const { renumbered, tracks, forNextTitle, forVersion, forLaterPart, choose } = require('../src/shared/track-wish');
const { leavesToServer } = require('../src/shared/media');

// Wie TrackWishTests der Apple-App (Build 149); dieselben Faelle prueft TrackWishTest.kt.
const audio = (Index, Language, more) => ({ Type: 'Audio', Index, Language, Channels: 6, Codec: 'ac3', ...more });
const sub = (Index, Language, more) => ({ Type: 'Subtitle', Index, Language, ...more });
const [ger, eng, fre] = ['ger', 'eng', 'fre'].map((language) => (index, more) => audio(index, language, more));
const [gerSub, engSub, freSub] = ['ger', 'eng', 'fre'].map((language) => (index, more) => sub(index, language, more));
const [DEFAULT, FORCED, SDH, STEREO] = [{ IsDefault: true }, { IsForced: true }, { IsHearingImpaired: true }, { Channels: 2 }];

/** Eine Datei und was der Server als Vorgabe nennt: der Ton, die Untertitel (-1: keine). */
const file = (streams, audioIndex, subtitleIndex = -1) => ({ MediaStreams: streams, DefaultAudioStreamIndex: audioIndex, DefaultSubtitleStreamIndex: subtitleIndex });
const how = (prefs, outChannels = null) => ({ prefs, uiLang: 'de', outChannels });
const SERVER = how({});
const STEREO_OUT = how({}, 2);
const RAN = { UserData: { LastPlayedDate: '2026-12-24T20:00:00Z' } };

/** Der naechste Titel (Folge, Teil) oder eine andere Fassung desselben; pick: was dort gewaehlt wird, nachdem er angelaufen ist. */
const next = (source, pick) => ({ source, pick });
const version = (source, pick) => ({ source, pick, isVersion: true });
const pickAudio = (audioIndex) => ({ audioIndex });
const pickSub = (subtitleIndex) => ({ subtitleIndex });

/** Spielt alles der Reihe nach. Ergebnis: je Titel [Ton, Untertitel], womit er anlief (vor der Wahl darin). */
function watch(settings, ...steps) {
  let before = null;
  return steps.map(({ source, pick, isVersion }) => {
    let choice = {};
    if (before) choice = isVersion ? forVersion('v', RAN, before.source, before.choice, settings) : { wish: forNextTitle(before.source, before.choice, settings) };
    const { audioIndex, subtitleIndex } = tracks(source, choice, settings);
    before = { source, choice: { ...choice, ...pick } };
    return [audioIndex, subtitleIndex];
  });
}
const audioOf = (played) => played.map(([audioIndex]) => audioIndex);
const subsOf = (played) => played.map(([, subtitleIndex]) => subtitleIndex);

const both = [ger(1), eng(2)];
const plain = file([ger(1)], 1);

test('Ohne Wunsch gilt, was die Einstellungen waehlen; verlangte Nummern gehen vor', () => {
  const source = file([ger(1), eng(2), gerSub(3)], 1, 3);
  assert.deepEqual(tracks(source, null, SERVER), { audioIndex: 1, subtitleIndex: 3 });
  assert.deepEqual(tracks(source, { audioIndex: 2, subtitleIndex: -1 }, SERVER), { audioIndex: 2, subtitleIndex: -1 });
  assert.deepEqual(tracks({}, null, SERVER), { audioIndex: null, subtitleIndex: -1 }, 'ohne Spuren (Liste ohne Einzelheiten)');
});

test('Eine Nummer, die es in der Fassung nicht gibt, hat dort niemand verlangt', () => {
  const source = file([ger(1), eng(2), gerSub(3)], 1, 3);
  const own = { audioIndex: 1, subtitleIndex: 3 };
  const gone = { audioIndex: 7, subtitleIndex: 8 };
  assert.deepEqual(tracks(source, gone, SERVER), own);
  assert.deepEqual(tracks(source, { audioIndex: 3, subtitleIndex: 2 }, SERVER), own, 'ein Untertitel ist kein Ton');
  const wish = forNextTitle(file(both, 1), pickAudio(2), SERVER);
  assert.equal(tracks(source, { ...gone, wish }, SERVER).audioIndex, 2, 'dann gilt der Wunsch');
  const after = forNextTitle(source, gone, SERVER);
  assert.deepEqual([after.audio.picked, after.subtitle.picked], [false, false], 'und sie geht nicht als Wahl weiter');
  // Nummern einer Fassung, die es nicht mehr gibt, meinen in einer anderen etwas anderes
  const other = { ...source, Id: 'neu' };
  assert.deepEqual(tracks(other, { mediaSourceId: 'alt', audioIndex: 2, subtitleIndex: -1 }, SERVER), own);
  assert.deepEqual(tracks(other, { mediaSourceId: 'neu', audioIndex: 2, subtitleIndex: -1 }, SERVER), { audioIndex: 2, subtitleIndex: -1 });
});

test('Ohne Umwandeln zaehlt nur, was ohne laeuft: Ton und Bilduntertitel aus Dateien neben dem Film nicht, Untertitel als Text schon', () => {
  const [TEXT, PICTURE, SOUND] = [true, false, undefined].map((IsTextSubtitleStream) => ({ IsExternal: true, IsTextSubtitleStream }));
  const source = file([gerSub(0, TEXT), gerSub(1, PICTURE), fre(2, SOUND), eng(3), ger(4, DEFAULT), engSub(5)], 2, 1);
  const direct = (prefs) => how({ ...prefs, allowTranscode: false });
  assert.deepEqual(tracks(source, null, SERVER), { audioIndex: 2, subtitleIndex: 1 }, 'sonst gilt die Vorgabe des Servers');
  assert.deepEqual(tracks(source, null, direct()), { audioIndex: 4, subtitleIndex: -1 }, 'hier der Ton, den die Datei vorgibt');
  assert.deepEqual(tracks(source, null, direct({ audioLanguage: 'fre', subtitleMode: 'always', subtitleLanguage: 'ger' })), { audioIndex: 4, subtitleIndex: 0 });
  assert.deepEqual(tracks(source, { audioIndex: 2, subtitleIndex: 1 }, direct()), { audioIndex: 4, subtitleIndex: -1 }, 'auch verlangt nicht');
  assert.deepEqual(tracks(source, { audioIndex: 3, subtitleIndex: 0 }, direct()), { audioIndex: 3, subtitleIndex: 0 });
  assert.equal(tracks(file([fre(0, SOUND)], 0), null, direct()).audioIndex, null, 'sonst hat er keinen Ton');
  // Franzoesisch stand davor nicht zur Wahl: Deutsch lief nur aus Mangel, und die Einstellungen entscheiden wieder
  assert.deepEqual(audioOf(watch(direct(), next(source), next(file([fre(1), ger(2)], 1)))), [4, 1]);
  assert.deepEqual(audioOf(watch(SERVER, next(source, pickAudio(4)), next(file([fre(1), ger(2)], 1)))), [2, 2], 'Gegenprobe: gewaehlt');
});

test('Eine Wahl gilt in der naechsten Folge nach der Sprache, nicht nach der Nummer', () => {
  const other = file([eng(1), fre(2), audio(3, 'deu')], 3);
  assert.deepEqual(audioOf(watch(SERVER, next(file(both, 1), pickAudio(2)), next(other))), [1, 1]);
  assert.deepEqual(audioOf(watch(SERVER, next(file(both, 1)), next(other))), [1, 3], 'ohne Wahl entscheidet der Server');
  assert.deepEqual(audioOf(watch(SERVER, next(file([eng(1), fre(2)], 1), pickAudio(2)), next(file([ger(1), fre(2)], 1)))), [1, 2], 'auch neben einer neuen Sprache');
  assert.deepEqual(audioOf(watch(SERVER, next(file(both, 1), pickAudio(2)), next(file([ger(1), audio(2, 'und')], 1)))), [1, 1], 'eine Spur ohne Angabe ist nicht die englische');
  assert.deepEqual(audioOf(watch(SERVER, next(file(both, 1), pickAudio(2)), next(file([ger(1), eng(2, FORCED)], 1)))), [1, 2], '"erzwungen" gibt es nur bei Untertiteln');
});

test('Was ohnehin lief, noch einmal verlangt, ist keine neue Wahl; die alte noch einmal verlangt bleibt eine', () => {
  assert.deepEqual(audioOf(watch(SERVER, next(file([eng(1)], 1), pickAudio(1)), next(file(both, 1)))), [1, 1]);
  const third = file([...both, fre(3)], 3);
  assert.deepEqual(audioOf(watch(SERVER, next(file(both, 1), pickAudio(2)), next(file(both, 1), pickAudio(2)), next(third))), [1, 2, 2]);
});

test('Fehlt die Sprache in einer Folge, gelten dort die Einstellungen, danach wieder die Wahl; zurueckgestellt ist zurueckgestellt', () => {
  const chosen = next(file(both, 1), pickAudio(2));
  assert.deepEqual(audioOf(watch(SERVER, chosen, next(plain), next(file(both, 1)))), [1, 1, 2]);
  assert.deepEqual(audioOf(watch(SERVER, chosen, next(file([eng(1)], 1)), next(file(both, 1)))), [1, 1, 2]);
  assert.deepEqual(audioOf(watch(SERVER, chosen, next(file(both, 1), pickAudio(1)), next(file(both, 1)))), [1, 2, 1]);
});

test('Was der Server sich gemerkt hat, geht weiter, wenn auch davor zur Wahl stand, was er jetzt naehme', () => {
  assert.deepEqual(audioOf(watch(SERVER, next(file(both, 2)), next(file(both, 1)))), [2, 2]);
  assert.deepEqual(audioOf(watch(SERVER, next(file([eng(1), fre(2)], 1)), next(file(both, 1)))), [1, 1], 'Englisch lief nur, weil es kein Deutsch gab');
  // Es zaehlt immer der Titel direkt davor, sobald er mehr sagt als der vorige
  const engOnly = file([eng(1)], 1);
  assert.deepEqual(audioOf(watch(SERVER, next(engOnly), next(file(both, 2)), next(file(both, 1)))), [1, 2, 2]);
  assert.deepEqual(audioOf(watch(SERVER, next(engOnly), next(file(both, 1)), next(file(both, 2)))), [1, 1, 1]);
});

test('Kommentar und Audiodeskription sind eine andere Art als der gewoehnliche Ton', () => {
  const first = file([...both, eng(3, { Title: "Director's Commentary", ...STEREO })], 1);
  const second = file([ger(1), eng(2, { Title: 'Commentary', ...STEREO }), eng(3), eng(4, { Title: 'Audiodeskription' })], 1);
  assert.deepEqual(audioOf(watch(SERVER, next(first, pickAudio(2)), next(second))), [1, 3]);
  assert.deepEqual(audioOf(watch(SERVER, next(first, pickAudio(3)), next(second))), [1, 2]);
  assert.deepEqual(audioOf(watch(SERVER, next(first, pickAudio(2)), next(file([ger(1), eng(2, { Title: 'Audio Description' })], 1)))), [1, 1]);
});

test('Unter mehreren derselben Sprache und Art zaehlt der erste Unterschied: Name, Kanaele, Mehrkanal, Codec, Stelle, Vorgabe der Datei', () => {
  const pick = (wanted, ...offered) => {
    const first = file([ger(1), eng(2, { Title: 'Early Mix', Channels: 1, Codec: 'mp3' }), eng(3, wanted)], 1);
    return watch(SERVER, next(first, pickAudio(3)), next(file([ger(1), ...offered], 1)))[1][0];
  };
  assert.equal(pick({ Title: 'Theater Mix' }, eng(2, { Title: 'Theater Mix', ...STEREO }), eng(3, { Title: 'Home Mix' })), 2, 'Name');
  assert.equal(pick(STEREO, eng(2, { ...STEREO, Codec: 'aac' }), eng(3)), 2, 'Kanaele');
  assert.equal(pick({ Channels: 8, Codec: 'aac' }, eng(2), eng(3, { ...STEREO, Codec: 'aac' })), 2, 'Mehrkanal vor Codec');
  assert.equal(pick({ Codec: 'dts' }, eng(2, { Codec: 'DTS' }), eng(3)), 2, 'Codec');
  assert.equal(pick({ Channels: 8 }, eng(2, { Channels: 8 }), eng(3)), 2, 'Kanaele vor Stelle');
  assert.equal(pick({}, eng(2), fre(3), eng(4, DEFAULT)), 4, 'Vorgabe der Datei');
  const same = file([ger(1), eng(2), eng(3)], 1);
  assert.deepEqual(audioOf(watch(SERVER, next(same, pickAudio(3)), next(same))), [1, 3], 'Stelle');
});

test('War die Spur die einzige ihrer Sprache, spielt die Hauptspur der naechsten Datei, nicht die Begleitspur', () => {
  const small = file([eng(1), ger(2, { Title: 'Dolby Digital 5.1' })], 1);
  const large = (third) => file([eng(1, { Channels: 8, Codec: 'truehd' }), ger(2, { Title: 'DTS-HD MA 5.1', Codec: 'dts' }), ger(3, { Title: 'Dolby Digital 5.1', ...third })], 1);
  assert.deepEqual(audioOf(watch(SERVER, next(small, pickAudio(2)), next(large()))), [1, 2]);
  assert.deepEqual(audioOf(watch(SERVER, next(small, pickAudio(2)), next(large(DEFAULT)))), [1, 3], 'die Vorgabe der Datei geht vor');
});

test('Eine Spur ohne Sprachangabe erkennt man am Namen, ohne Namen an ihrer Stelle', () => {
  const named = (Title) => ({ Title });
  const first = file([ger(1), audio(2, 'und', named('Original')), audio(3, undefined, named('Isolated Score'))], 1);
  const second = file([ger(1), audio(2, undefined, named('Isolated Score')), audio(3, undefined, named('original '))], 1);
  assert.deepEqual(audioOf(watch(SERVER, next(first, pickAudio(2)), next(second))), [1, 3]);
  assert.deepEqual(audioOf(watch(SERVER, next(first, pickAudio(3)), next(second))), [1, 2]);
  assert.deepEqual(audioOf(watch(SERVER, next(first, pickAudio(2)), next(file([ger(1), eng(2, named('Original'))], 1)))), [1, 2], 'die neue Datei nennt die Sprache');

  const nameless = (count) => file([audio(1, 'und'), ...Array.from({ length: count - 1 }, (_, i) => audio(i + 2, 'und'))], 1);
  assert.deepEqual(audioOf(watch(SERVER, next(nameless(2), pickAudio(2)), next(nameless(2)))), [1, 2]);
  const renamed = file([audio(1, 'und', named('Track 1')), audio(2, 'und', named('Track 2'))], 1);
  assert.deepEqual(audioOf(watch(SERVER, next(nameless(2), pickAudio(2)), next(renamed))), [1, 2]);
  assert.deepEqual(audioOf(watch(SERVER, next(nameless(2), pickAudio(2)), next(file(both, 1)))), [1, 1], 'an der Stelle steht jetzt Englisch');
  const commented = file([audio(1, 'und', named('Track 1')), audio(2, 'und', named('Commentary'))], 1);
  assert.deepEqual(audioOf(watch(SERVER, next(nameless(2), pickAudio(2)), next(commented))), [1, 1], 'an der Stelle steht jetzt ein Kommentar');
  assert.deepEqual(audioOf(watch(SERVER, next(nameless(2), pickAudio(2)), next(file([...renamed.MediaStreams, audio(3, 'und', named('Track 3'))], 1)))), [1, 1], 'bei einer anderen Zahl von Spuren sagt die Stelle nichts');
});

test('Gemerkte Spuren unter mehreren derselben Sprache gehen weiter', () => {
  const signs = [ger(1), engSub(2, { Title: 'Signs & Songs' }), engSub(3, { Title: 'Full' })];
  assert.deepEqual(subsOf(watch(SERVER, next(file(signs, 1, 3)), next(file(signs, 1, 2)))), [3, 3]);
  const impaired = [ger(1), gerSub(2), gerSub(3, SDH)];
  assert.deepEqual(subsOf(watch(SERVER, next(file(impaired, 1, 3)), next(file(impaired, 1, 2)))), [3, 3]);
  assert.deepEqual(subsOf(watch(SERVER, next(file(impaired, 1, 3)), next(file([ger(1), gerSub(2, SDH), gerSub(3)], 1, 3)))), [3, 2], 'fuer Hoergeschaedigte vor der Stelle');
  const dubs = [ger(1, { Title: 'Kinofassung' }), ger(2, { Title: 'Neusynchronisation' })];
  assert.deepEqual(audioOf(watch(SERVER, next(file(dubs, 2)), next(file(dubs, 1)))), [2, 2]);
  assert.deepEqual(audioOf(watch(SERVER, next(plain), next(file(dubs, 2)))), [1, 2], 'stand davor nur eine zur Wahl, sagt sie nichts');
  const marked = (index) => file(dubs.map((t) => (t.Index === index ? { ...t, ...DEFAULT } : t)), 1);
  assert.deepEqual(audioOf(watch(how({ audioLanguage: 'de' }), next(marked(2)), next(marked(1)))), [2, 1], 'eine feste Einstellung entscheidet in jeder Folge neu');
});

test('"Untertitel aus" ist auch eine Wahl; fehlen volle, kommen die erzwungenen derselben Sprache, fehlen erzwungene, keine', () => {
  const full = file([ger(1), gerSub(2)], 1, 2);
  assert.deepEqual(subsOf(watch(SERVER, next(full, pickSub(-1)), next(full))), [2, -1]);
  const engFull = file([ger(1), eng(2), gerSub(3), engSub(4)], 1, 3);
  assert.deepEqual(subsOf(watch(SERVER, next(engFull, pickSub(4)), next(file([ger(1), gerSub(2, FORCED), engSub(3, FORCED)], 1, 2)))), [3, 3]);
  assert.deepEqual(subsOf(watch(SERVER, next(engFull, pickSub(4)), next(full))), [3, 2], 'gar keine in dieser Sprache: die Einstellungen');
  const forced = file([ger(1), gerSub(2), gerSub(3, FORCED)], 1, 2);
  assert.deepEqual(subsOf(watch(SERVER, next(forced, pickSub(3)), next(full))), [2, -1]);
  const nameless = (more) => file([ger(1), gerSub(2), sub(3, 'und', more)], 1, 2);
  assert.deepEqual(subsOf(watch(SERVER, next(nameless({ Title: 'Full' }), pickSub(3)), next(nameless(FORCED)))), [2, 2], 'ohne Sprachangabe sind die erzwungenen nicht dieselben');
});

test('Untertitel, die es davor nur einmal gab, erkennt man am Namen', () => {
  const second = file([ger(1), engSub(2, { Title: 'Signs & Songs' }), engSub(3, { Title: 'Full' })], 1);
  assert.deepEqual(subsOf(watch(SERVER, next(file([ger(1), engSub(2, { Title: 'Full' })], 1), pickSub(2)), next(second))), [-1, 3]);
});

test('Untertitel, die niemand gewaehlt hat, warten mit ihrem Ton', () => {
  const all = [ger(1), eng(2), engSub(3)];
  const played = (gap) => watch(SERVER, next(file(all, 2, 3)), next(gap), next(file(all, 1)));
  assert.deepEqual(played(plain), [[2, 3], [1, -1], [2, 3]]);
  assert.deepEqual(played(file([ger(1), engSub(2)], 1)).at(-1), [2, 3], 'die Untertitel gab es, den Ton nicht');
  assert.deepEqual(played(file([eng(1)], 1)).at(-1), [2, 3], 'den Ton gab es, die Untertitel nicht');
  // Waehlt man in der Folge ohne diesen Ton einen anderen, gilt, was dazu lief
  const french = [ger(1), fre(2), engSub(3)];
  assert.deepEqual(watch(SERVER, next(file(all, 2, 3)), next(file(french, 1), pickAudio(2)), next(file(french, 1, 3))).at(-1), [2, -1]);
});

test('Eine Folge, die nichts Neues sagt, aendert nichts', () => {
  const full = [ger(1), gerSub(2)];
  assert.deepEqual(subsOf(watch(SERVER, next(file(full, 1)), next(plain), next(file(full, 1, 2)))), [-1, -1, -1]);
  const impaired = [ger(1), gerSub(2), gerSub(3, SDH)];
  assert.deepEqual(subsOf(watch(SERVER, next(file(impaired, 1, 3)), next(file(full, 1, 2)), next(file(impaired, 1, 2)))), [3, 2, 3]);
});

test('Feste Einstellungen entscheiden in jeder Folge neu; was gewaehlt wurde, gilt trotzdem', () => {
  assert.deepEqual(leavesToServer({}), { audio: true, subtitle: true });
  assert.deepEqual(leavesToServer({ audioLanguage: 'server', subtitleMode: 'server' }), { audio: true, subtitle: true });
  assert.deepEqual(leavesToServer({ audioLanguage: 'de', subtitleMode: 'smart' }), { audio: false, subtitle: false });
  assert.deepEqual(leavesToServer({ subtitleMode: 'off' }), { audio: true, subtitle: false });

  const always = how({ audioLanguage: 'de', subtitleMode: 'always', subtitleLanguage: 'de' });
  const all = file([eng(1), ger(2), engSub(3), gerSub(4)], 1);
  const engOnly = file([eng(1), engSub(2)], 1);
  assert.deepEqual(watch(always, next(engOnly), next(all)), [[1, -1], [2, 4]], 'Englisch lief nur, weil es kein Deutsch gab');
  assert.deepEqual(watch(always, next(all, { audioIndex: 1, subtitleIndex: 3 }), next(all), next(engOnly)), [[2, 4], [1, 3], [1, 2]]);
  const more = file([...all.MediaStreams, freSub(5)], 1);
  assert.deepEqual(watch(always, next(all, pickSub(3)), next(more), next(all)), [[2, 4], [2, 3], [2, 3]]);
  assert.deepEqual(watch(always, next(all, pickSub(-1)), next(all)), [[2, 4], [2, -1]]);
});

test('"Intelligent" richtet sich nach dem Ton, der spielt', () => {
  const smart = how({ subtitleMode: 'smart', subtitleLanguage: 'de' });
  const withSubs = (server) => file([...both, gerSub(3)], server);
  const without = (server) => file(both, server);
  assert.deepEqual(watch(smart, next(without(1), pickAudio(2)), next(withSubs(1))).at(-1), [2, 3]);
  assert.deepEqual(watch(smart, next(without(2), pickAudio(1)), next(withSubs(2))).at(-1), [1, -1]);
  assert.deepEqual(watch(smart, next(withSubs(1), pickAudio(2)), next(withSubs(1))).at(-1), [2, 3]);
  assert.deepEqual(watch(smart, next(withSubs(2), pickAudio(1)), next(withSubs(2))).at(-1), [1, -1]);
});

test('Mehrkanal oder Stereo haengt an der Tonausgabe, nicht am Titel davor', () => {
  const pair = [ger(1), ger(2, STEREO)];
  assert.deepEqual(audioOf(watch(SERVER, next(file(pair, 2)), next(file(pair, 1)))), [2, 1]);
  assert.deepEqual(audioOf(watch(SERVER, next(file(pair, 1)), next(file(pair, 2)))), [1, 2]);
});

test('Stereo-Ausgabe: die Stereospur derselben Sprache, ausser die Mehrkanalspur wurde ihr vorgezogen', () => {
  const pair = file([ger(1), eng(2), eng(3, STEREO)], 1);
  assert.deepEqual(audioOf(watch(STEREO_OUT, next(file(both, 1), pickAudio(2)), next(pair))), [1, 3]);
  assert.deepEqual(audioOf(watch(STEREO_OUT, next(pair, pickAudio(2)), next(pair))), [1, 2]);
  assert.deepEqual(audioOf(watch(STEREO_OUT, next(pair, pickAudio(3)), next(pair))), [1, 3]);
  // Die Stereospur lief nur wegen der Regel: das macht die Begleitspur der naechsten Datei nicht zur gewuenschten
  const first = file([ger(1, DEFAULT), ger(2, { ...STEREO, Codec: 'aac' })], 1);
  const second = file([ger(1, { ...DEFAULT, Channels: 8, Codec: 'truehd' }), ger(2)], 1);
  assert.deepEqual(audioOf(watch(STEREO_OUT, next(first), next(second))), [2, 1]);
  assert.deepEqual(audioOf(watch(STEREO_OUT, next(first), version(second))), [2, 1]);
  // Die Regel greift nur bei Mehrkanal, und nie statt eines Kommentars
  const mixes = file([ger(1), eng(2, { ...STEREO, Title: 'Early Mix' }), eng(3, { ...STEREO, Title: 'Home Mix' })], 1);
  assert.deepEqual(audioOf(watch(STEREO_OUT, next(mixes, pickAudio(3)), next(mixes))), [1, 3]);
  const talk = { Title: 'Commentary' };
  assert.deepEqual(audioOf(watch(STEREO_OUT, next(file([...both, eng(3, talk)], 1), pickAudio(3)), next(file([ger(1), eng(2, STEREO), eng(3, talk)], 1)))), [1, 3]);
});

test('Eine Nummer, die es in der Datei nicht gibt, sagt nichts, auch nicht "aus"', () => {
  const following = (choice) => {
    const wish = forNextTitle(plain, choice, SERVER, { playing: { audioIndex: 1, subtitleIndex: 5 } });
    return tracks(file([ger(1), gerSub(2, FORCED), engSub(3)], 1, 2), { wish }, SERVER).subtitleIndex;
  };
  assert.equal(following(pickSub(5)), 2);
  assert.equal(following({ ...pickSub(5), wish: forNextTitle(file([ger(1), engSub(2)], 1), pickSub(2), SERVER) }), 3, 'was davor gewaehlt war, gilt weiter');
  const english = forNextTitle(file(both, 1), pickAudio(2), SERVER);
  const wish = forNextTitle(plain, { ...pickAudio(9), wish: english }, SERVER, { playing: { audioIndex: 9, subtitleIndex: -1 } });
  assert.equal(tracks(file(both, 1), { wish }, SERVER).audioIndex, 2, 'dasselbe beim Ton');
});

test('Es zaehlt, was wirklich lief, auch wenn es niemand verlangt hat (die Ausgabe wechselte, der Player blieb bei seinen Spuren)', () => {
  const subbed = file([ger(1), gerSub(2)], 1, 2);
  const shown = forNextTitle(subbed, null, SERVER);
  const hidden = forNextTitle(subbed, { wish: shown }, SERVER, { playing: { audioIndex: 1, subtitleIndex: -1 } });
  assert.equal(tracks(subbed, { wish: shown }, SERVER).subtitleIndex, 2);
  assert.equal(tracks(subbed, { wish: hidden }, SERVER).subtitleIndex, -1);
  const other = forVersion('v', RAN, file(both, 2), null, SERVER);
  const left = forNextTitle(file(both, 1), other, SERVER, { playing: { audioIndex: 1, subtitleIndex: -1 } });
  assert.equal(tracks(file(both, 2), { wish: left }, SERVER).audioIndex, 1);
});

// ---------- Eine andere Fassung desselben Titels ----------

test('Andere Fassung: Ton und Untertitel bleiben nach Sprache; die Vorgabe, die der Server nennt, gehoert zur anderen Datei', () => {
  const hd = file([...both, engSub(3)], 2, 3);
  const to = (...streams) => watch(STEREO_OUT, next(hd), version(file(streams, 2, 3)))[1];
  assert.deepEqual(to(ger(1), fre(2), freSub(3), engSub(4), eng(5)), [5, 4]);
  assert.deepEqual(to(fre(1, DEFAULT), ger(2), eng(3), engSub(4)), [3, 4]);
  const foreign = file([ger(1), fre(2), freSub(3)], 2, 3);
  assert.deepEqual(watch(STEREO_OUT, next(hd), version(foreign), version(hd)), [[2, 3], [1, -1], [2, 3]], 'fehlt die Sprache: die Vorgabe der Datei; zurueck wie vorher');
  assert.deepEqual(watch(STEREO_OUT, next(hd), version(file([ger(1), fre(2, DEFAULT)], 1)))[1][0], 2);
});

test('Andere Fassung: unter Spuren derselben Sprache die Vorgabe der Datei; erzwungene Untertitel zum Ton gehoeren dazu', () => {
  assert.equal(watch(STEREO_OUT, next(plain), version(file([ger(1, { Channels: 8, Codec: 'truehd' }), ger(2)], 1)))[1][0], 1);
  const forced = file([ger(1), engSub(2, FORCED), gerSub(3, FORCED), gerSub(4)], 1, 4);
  assert.equal(watch(STEREO_OUT, next(plain), version(forced))[1][1], 3);
  assert.equal(watch(STEREO_OUT, next(forced, pickSub(-1)), version(forced))[1][1], -1);
  assert.equal(watch(STEREO_OUT, next(plain), version(file([audio(1, 'und'), sub(2, 'und', FORCED)], 1)))[1][1], -1, 'ohne Sprachangabe gehoeren sie zu keinem Ton');
});

test('Andere Fassung: die Einstellungen gelten auch dort, und der Wechsel selbst ist keine Wahl', () => {
  assert.equal(watch(how({ audioLanguage: 'de' }, 2), next(file([eng(1)], 1)), version(file([eng(1), ger(2)], 1)))[1][0], 2);
  const engOnly = file([eng(1)], 1);
  assert.equal(watch(STEREO_OUT, next(engOnly), version(engOnly), next(file([eng(1), ger(2)], 2)))[2][0], 2);
});

test('Andere Fassung eines Titels, der noch nie lief: die Vorgabe des Servers gehoert wirklich zu ihr; im Player wechselt die Sprache auch dann nicht von selbst', () => {
  const to = (item, playing) => tracks(file(both, 1), forVersion('v', item, file([eng(1)], 1), null, SERVER, playing), SERVER).audioIndex;
  assert.deepEqual([to({}), to(RAN), to({ UserData: { PlaybackPositionTicks: 600 } })], [1, 2, 2]);
  assert.equal(to({}, { audioIndex: 1, subtitleIndex: -1 }), 2);
  assert.equal(tracks(file(both, 1), forVersion('v', {}, file([eng(1), ger(2)], 2), pickAudio(1), SERVER), SERVER).audioIndex, 2, 'gewaehlt ist gewaehlt');
});

test('Hin und zurueck zwischen zwei Fassungen fuehrt zu denselben Spuren', () => {
  const there = (settings, first, second) => watch(settings, next(first), version(second), version(first)).slice(1);
  assert.deepEqual(subsOf(there(STEREO_OUT, file([ger(1), gerSub(2), gerSub(3, SDH)], 1, 3), file([ger(1), gerSub(2)], 1))), [2, 3]);
  const dubs = file([ger(1, { Title: 'Kinofassung' }), ger(2, { Title: 'Neusynchronisation' })], 2);
  assert.deepEqual(audioOf(there(STEREO_OUT, dubs, plain)), [1, 2]);
  assert.deepEqual(there(STEREO_OUT, file([...both, engSub(3)], 2, 3), file([ger(1), engSub(2)], 1)), [[1, -1], [2, 3]]);
  assert.deepEqual(audioOf(there(SERVER, file([eng(1, { ...STEREO, ...DEFAULT }), eng(2)], 2), file([eng(1)], 1))), [1, 2]);
  const full = file([ger(1), gerSub(2)], 1, 2);
  assert.equal(watch(STEREO_OUT, next(plain), version(full), next(full))[2][1], 2, 'dass sie dort keine Untertitel zeigte, war keine Wahl');
  // Auch wenn die Einstellungen dort einen anderen Ton nehmen: die Untertitel gehoeren weiter zu dem, zu dem sie liefen
  assert.deepEqual(there(how({ audioLanguage: 'de' }, 2), file([eng(1), engSub(2)], 1, 2), file([eng(1), ger(2), engSub(3)], 1)), [[2, -1], [1, 2]]);
});

test('In der anderen Fassung gewaehlt gilt; was dort ohnehin gelaufen waere, ist keine Wahl', () => {
  const hd = file([...both, gerSub(3)], 1, 3);
  const uhd = file([eng(1), ger(2), gerSub(3)], 1);
  const back = (pick) => watch(STEREO_OUT, next(hd), version(uhd, pick), version(plain), version(hd));
  assert.deepEqual(back()[1], [2, 3]);
  assert.deepEqual(back().at(-1), [1, 3]);
  assert.deepEqual(back({ audioIndex: 2, subtitleIndex: 3 }).at(-1), [1, 3], 'dieselben Nummern noch einmal verlangt');
  assert.deepEqual(back(pickSub(-1)).at(-1), [1, -1]);
  assert.equal(back(pickAudio(1)).at(-1)[0], 2);
  assert.deepEqual(watch(STEREO_OUT, next(hd), version(uhd, pickAudio(1)), next(file(hd.MediaStreams, 1)))[2], [2, 3], 'die Untertitel gehoeren jetzt zum neuen Ton');
  const full = file([...both, gerSub(3)], 1, 3);
  assert.deepEqual(watch(STEREO_OUT, next(file(both, 1)), version(full, pickAudio(2)), next(full))[2], [2, 3]);
});

test('Nummern, die ohnehin gekommen waeren, sind auch mit Wunsch keine Wahl (die Seite nennt, was sie zeigt)', () => {
  const shown = (first, second, third) => {
    const choice = forVersion('v', RAN, first, null, STEREO_OUT);
    const { audioIndex, subtitleIndex } = tracks(second, choice, STEREO_OUT);
    const following = tracks(third, { wish: forNextTitle(second, { ...choice, audioIndex, subtitleIndex }, STEREO_OUT) }, STEREO_OUT);
    return [[audioIndex, subtitleIndex], [following.audioIndex, following.subtitleIndex]];
  };
  const pair = file([ger(1), eng(2)], 1);
  assert.deepEqual(shown(file([eng(1)], 1), pair, pair), [[2, -1], [1, -1]]);
  const full = file([ger(1), gerSub(2)], 1, 2);
  assert.deepEqual(subsOf(shown(plain, full, full)), [-1, 2]);
});

// ---------- Teile eines Films ----------

test('Spaeterer Teil: nie gelaufen klingt er wie der erste; lief er schon, zaehlt nur, was auf der Seite gewaehlt wurde', () => {
  const first = file([...both, engSub(3)], 2, 3);
  const second = file([eng(1), ger(2), engSub(3)], 2);
  const start = (UserData, choice) => {
    const { audioIndex, subtitleIndex } = tracks(second, forLaterPart({ UserData }, first, choice, SERVER), SERVER);
    return [audioIndex, subtitleIndex];
  };
  assert.deepEqual(start({}, null), [1, 3]);
  assert.deepEqual(start({ PlaybackPositionTicks: 600 }, null), [2, -1]);
  assert.deepEqual(start(RAN.UserData, null), [2, -1]);
  assert.deepEqual(start({ PlaybackPositionTicks: 600 }, pickAudio(2)), [1, -1], 'dieselbe Spur ausdruecklich verlangt');
  assert.deepEqual(start({ PlaybackPositionTicks: 600 }, { audioIndex: 1, subtitleIndex: 3 }), [2, 3]);
  assert.deepEqual(forLaterPart(RAN, first, null, SERVER), {}, 'nichts gewaehlt: kein Wunsch');
  assert.equal(tracks(file([ger(1), eng(2)], 1), forLaterPart(RAN, file([eng(1)], 1), pickAudio(1), SERVER), SERVER).audioIndex, 2, 'auch, wenn auf der Seite nichts anderes zur Wahl stand');
  assert.equal(tracks(file(second.MediaStreams, 2, 3), forLaterPart(RAN, first, pickSub(-1), SERVER), SERVER).subtitleIndex, -1);
});

test('Ein Wunsch besteht aus reinen Daten: er uebersteht den Weg von der Seite zum Hauptprozess', () => {
  const source = file([...both, gerSub(3), engSub(4)], 1, 3);
  const wish = forNextTitle(source, { audioIndex: 2, subtitleIndex: 4 }, SERVER);
  assert.deepEqual(structuredClone(wish), wish);
  assert.deepEqual(tracks(source, { wish: structuredClone(wish) }, SERVER), { audioIndex: 2, subtitleIndex: 4 });
});

// ---------- Der Server zaehlt neu: neben derselben Datei liegt eine mehr oder eine weniger ----------

const VIDEO = { Type: 'Video', Index: 0 };
const FILE = { IsExternal: true, IsTextSubtitleStream: true, Codec: 'subrip' };
const NAMES = { ger: 'Deutsch', eng: 'Englisch', ara: 'Arabisch', fre: 'Franzoesisch' };
/** Dieselbe Fassung mit diesen Dateien daneben: Jellyfin zaehlt sie zuerst, und alle Nummern dahinter ruecken nach. */
const beside = (source, ...files) => ({ ...source, Id: 'v', MediaStreams: [...files, ...source.MediaStreams].map((t, Index) => ({ ...t, Index })) });
const film = beside(file([VIDEO, eng(1), ger(2), engSub(3), gerSub(4)], 1));
const arabic = sub(0, 'ara', FILE);
const french = sub(0, 'fre', FILE);
/** Wo die Spuren mit diesen Nummern nach der Aenderung stehen, und was dort ist. */
const moved = (from, to) => (...indices) => indices.map((index) => {
  const now = renumbered(index, from.MediaStreams, to.MediaStreams);
  const at = to.MediaStreams.find((t) => t.Index === now);
  return at ? `${now} ${at.Type} ${NAMES[at.Language]}` : now;
});

test('Eine Datei kommt dazu, eine geht: Ton und Untertitel bleiben dieselben Spuren', () => {
  const [one, two] = [beside(film, arabic), beside(film, french, arabic)];
  assert.deepEqual(moved(film, film)(1, 2, 3, 4), ['1 Audio Englisch', '2 Audio Deutsch', '3 Subtitle Englisch', '4 Subtitle Deutsch'], 'nichts geaendert');
  assert.deepEqual(moved(film, one)(1, 2, 3, 4), ['2 Audio Englisch', '3 Audio Deutsch', '4 Subtitle Englisch', '5 Subtitle Deutsch']);
  assert.deepEqual(moved(one, film)(2, 3, 4, 5), ['1 Audio Englisch', '2 Audio Deutsch', '3 Subtitle Englisch', '4 Subtitle Deutsch']);
  assert.deepEqual(moved(one, two)(0, 3, 5), ['1 Subtitle Arabisch', '4 Audio Deutsch', '6 Subtitle Deutsch'], 'auch die Datei daneben selbst');
  assert.deepEqual(moved(two, one)(1, 4, 6), ['0 Subtitle Arabisch', '3 Audio Deutsch', '5 Subtitle Deutsch']);
  // So liest jede Seite die Wahl: mit der Liste, aus der ihre Nummern stammen
  const choice = { mediaSourceId: 'v', audioIndex: 2, subtitleIndex: 4, streams: film.MediaStreams };
  assert.deepEqual(tracks(one, choice, SERVER), { audioIndex: 3, subtitleIndex: 5 });
  const { audio: heard, subtitle: shown } = forNextTitle(one, choice, SERVER);
  assert.deepEqual([heard.track.Language, heard.picked, shown.track.Language, shown.picked], ['ger', true, 'ger', true]);
  assert.deepEqual(choose({ Id: 'film' }, one, choice, SERVER).choice, { ...choice, audioIndex: 3, subtitleIndex: 5, streams: one.MediaStreams, wish: undefined });
});

test('Zwei gleich benannte eigene Spuren behalten ihre Reihenfolge, auch wenn eine dritte deutsche Datei daneben kommt', () => {
  const twice = beside(file([VIDEO, ger(1), ger(2), gerSub(3), gerSub(4)], 1));
  const german = sub(0, 'ger', FILE);
  const three = beside(twice, german);
  assert.deepEqual([1, 2, 3, 4].map((n) => renumbered(n, twice.MediaStreams, three.MediaStreams)), [2, 3, 4, 5]);
  assert.deepEqual([2, 3, 4, 5].map((n) => renumbered(n, three.MediaStreams, twice.MediaStreams)), [1, 2, 3, 4]);
  // Dateien daneben erkennt man an ihren Angaben, ganz gleiche an der Reihenfolge; das Format nennt der Server mal so, mal so
  const [signs, impaired] = [{ ...german, Title: 'Signs' }, { ...german, ...SDH }];
  const [before, after] = [[german, german, signs, impaired], [arabic, impaired, { ...german, Codec: 'srt' }, german, signs]].map((files) => beside(film, ...files).MediaStreams);
  assert.deepEqual([0, 1, 2, 3].map((n) => renumbered(n, before, after)), [2, 3, 4, 1]);
});

test('Die gewaehlte Datei daneben ist weg: hat die Filmdatei dieselbe Sprache, gilt die; hat sie keine, gibt es keine Nummer', () => {
  const both = beside(film, sub(0, 'ger', FILE), arabic);
  assert.deepEqual(moved(both, film)(0, 1), ['4 Subtitle Deutsch', null], 'nie bloss die naechste in der Liste');
  assert.deepEqual(moved(both, beside(film, french))(0, 1), ['5 Subtitle Deutsch', null], 'auch nicht bei gleich vielen');
  const choice = (subtitleIndex) => ({ mediaSourceId: 'v', subtitleIndex, streams: both.MediaStreams });
  const german = { ...film, DefaultSubtitleStreamIndex: 4 };
  assert.deepEqual([tracks(film, choice(0), SERVER).subtitleIndex, tracks(german, choice(1), SERVER).subtitleIndex], [4, 4], 'dann entscheiden die Einstellungen');
  const forced = beside({ ...film, MediaStreams: film.MediaStreams.map((t) => (t.Index === 4 ? { ...t, ...FORCED } : t)) });
  assert.deepEqual(moved(both, forced)(0), [null], 'erzwungene sind keine vollen');
});

test('Der Server berichtigt die Sprache einer eigenen Spur: es bleibt dieselbe Spur', () => {
  const renamed = beside({ ...film, MediaStreams: film.MediaStreams.map((t) => (t.Index === 2 || t.Index === 4 ? { ...t, Language: 'fre' } : t)) }, arabic);
  assert.deepEqual(moved(film, renamed)(1, 2, 3, 4), ['2 Audio Englisch', '3 Audio Franzoesisch', '4 Subtitle Englisch', '5 Subtitle Franzoesisch']);
  const swapped = beside(file([VIDEO, ger(1), eng(2), engSub(3), gerSub(4)], 1));
  assert.deepEqual(moved(film, swapped)(1, 2), ['2 Audio Englisch', '1 Audio Deutsch'], 'eine neue Datei mit anderer Reihenfolge: die Sprache geht vor');
  const more = beside(file([VIDEO, eng(1), fre(2), engSub(3), engSub(4), engSub(5)], 1));
  assert.deepEqual(moved(film, more)(2, 4), ['2 Audio Franzoesisch', null], 'steht dort eine andere Zahl von Spuren, sagt die Stelle nichts');
  const [cut, again] = [['Kino', 'Langfassung'], ['Langfassung', 'Kino']].map((titles) => file([VIDEO, ...titles.map((Title, i) => ger(i + 1, { Title }))], 1));
  assert.deepEqual(moved(beside(cut), beside(again, arabic))(1, 2), ['2 Audio Deutsch', '3 Audio Deutsch'], 'nur die Namen berichtigt: die Stelle geht vor');
});

test('"Aus" bleibt "aus", keine Nummer bleibt keine, und eine Wahl ohne Liste verhaelt sich wie bisher', () => {
  const later = { ...beside(film, arabic), DefaultAudioStreamIndex: 2 };
  assert.deepEqual([-1, null, undefined, 77].map((n) => renumbered(n, film.MediaStreams, later.MediaStreams)), [-1, null, null, null]);
  assert.deepEqual(tracks(later, { mediaSourceId: 'v', subtitleIndex: -1, streams: film.MediaStreams }, SERVER), { audioIndex: 2, subtitleIndex: -1 });
  for (const streams of [undefined, []]) assert.deepEqual(tracks(later, { mediaSourceId: 'v', audioIndex: 3, subtitleIndex: 0, streams }, SERVER), { audioIndex: 3, subtitleIndex: 0 });
  assert.deepEqual(tracks({ ...later, Id: 'andere' }, { mediaSourceId: 'v', audioIndex: 2, streams: film.MediaStreams }, SERVER).audioIndex, 2, 'die Nummern einer anderen Fassung meinen hier nichts');
});

test('Dieselbe Wiedergabe laedt neu: laufende Spuren, Wahl, unlesbare Spuren und Vorgaben ziehen mit, und die naechste Folge bekommt dieselbe Sprache beschrieben', () => {
  // Gewaehlt ist Deutsch mit deutschen Untertiteln, vorgegeben war Englisch ohne; der Server nennt inzwischen, was die App ihm gemeldet hat, in der alten Zaehlung
  const first = { itemId: 'film', source: film, choice: { mediaSourceId: 'v', audioIndex: 2 }, audioIdx: 2, subIdx: 4, unreadable: [1, 9] };
  const told = (source) => ({ ...source, DefaultAudioStreamIndex: 2, DefaultSubtitleStreamIndex: 4 });
  const again = (from, offered) => choose({ Id: 'film' }, told(offered), { from }, SERVER);
  const shown = ({ source, choice, audioIndex, subtitleIndex, unreadable }) => [audioIndex, subtitleIndex, choice.audioIndex, choice.subtitleIndex, unreadable, source.DefaultAudioStreamIndex, source.DefaultSubtitleStreamIndex, source.MediaStreams.length];
  const one = again(first, beside(film, arabic));
  assert.deepEqual(shown(one), [3, 5, 3, null, [2], 2, -1, 6]);
  const back = again({ ...first, ...one, audioIdx: one.audioIndex, subIdx: one.subtitleIndex }, film);
  assert.deepEqual(shown(back), [2, 4, 2, null, [1], 1, -1, 5], 'und wieder zurueck');

  const episode = file([eng(1), fre(2), ger(3), engSub(4), gerSub(5)], 1);
  const next = ({ source, choice, audioIndex, subtitleIndex }) => {
    const out = choose({ Id: 'folge' }, episode, { from: { itemId: 'film', source, choice, audioIdx: audioIndex, subIdx: subtitleIndex } }, SERVER);
    return [out.audioIndex, out.subtitleIndex];
  };
  assert.deepEqual([next(one), next(back)], [[3, 5], [3, 5]]);
  const { audio: heard, subtitle: read } = forNextTitle(one.source, one.choice, SERVER, { playing: one });
  assert.deepEqual([heard.track.Language, heard.chosen, read.track.Language, read.chosen], ['ger', true, 'ger', false], 'gewaehlt war nur der Ton');
});

test('Dieselbe Wiedergabe laedt neu, und umgewandelt wird nichts: es zaehlt die ganze Liste, und was nicht laeuft, steht auch danach nicht zur Wahl', () => {
  const spanish = audio(0, 'spa', { IsExternal: true });
  const all = beside(film, spanish);
  const direct = { ...all, MediaStreams: all.MediaStreams.slice(1) }; // die Fassung ohne die Tondatei daneben (playable)
  const from = { itemId: 'film', source: direct, streams: all.MediaStreams, choice: { mediaSourceId: 'v', audioIndex: 0 }, audioIdx: 0, subIdx: -1 };
  const same = choose({ Id: 'film' }, all, { from }, SERVER);
  assert.deepEqual([same.audioIndex, same.choice.audioIndex], [0, 0], 'von Hand gewaehlt: ob der Server umwandelt, zeigt erst seine Antwort');
  assert.deepEqual(same.source.MediaStreams, direct.MediaStreams);
  const later = choose({ Id: 'film' }, beside(film, arabic, spanish), { from: { ...from, audioIdx: 3 } }, how({ allowTranscode: false }));
  assert.deepEqual([later.audioIndex, later.source.MediaStreams.map((t) => t.Index)], [4, [0, 2, 3, 4, 5, 6]]);

  // Eine deutsche Tondatei daneben, die niemand umwandelt, ist keine Wahl; dann gilt die Vorgabe und nicht das Deutsch aus der Datei
  const dubbed = { ...beside(film, audio(0, 'ger', { IsExternal: true })), DefaultAudioStreamIndex: 2 };
  const choice = { mediaSourceId: 'v', audioIndex: 0, streams: dubbed.MediaStreams };
  const settings = how({ allowTranscode: false });
  const { audio: heard } = forNextTitle(dubbed, choice, settings);
  assert.deepEqual([tracks(dubbed, choice, settings).audioIndex, choose({ Id: 'film' }, dubbed, choice, settings).audioIndex, heard.track.Index, heard.picked], [2, 2, 2, false]);
});
