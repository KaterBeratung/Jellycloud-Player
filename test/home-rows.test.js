'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const HR = require('../src/shared/home-rows');
const { ConfigStore, DEFAULT_SETTINGS } = require('../src/main/config');
const tempDir = require('./temp-dir');

test('Standardwerte der Startseite: Banner an, 6 Folien, Top 10 dieser Woche, nichts umgestellt oder ausgeblendet (keine Trend-Folien mehr, E8)', () => {
  assert.deepEqual(HR.DEFAULTS, { hero: true, heroSlides: 6, rankingWindow: 'week', order: [], hidden: [] });
  assert.deepEqual(DEFAULT_SETTINGS.home, HR.DEFAULTS);
  assert.notEqual(DEFAULT_SETTINGS.home, HR.DEFAULTS, 'die Einstellungen haben eine eigene Kopie');
});

test('homeConfig: Grenzen, Typen, doppelte und fremde Eintraege werden bereinigt', () => {
  assert.deepEqual(HR.homeConfig(undefined), HR.DEFAULTS);
  assert.deepEqual(HR.homeConfig(null), HR.DEFAULTS);
  assert.deepEqual(HR.homeConfig('x'), HR.DEFAULTS);
  const c = HR.homeConfig({ hero: false, heroSlides: 99, heroTrend: 2, rankingWindow: 'monat', order: ['continue', 'continue', 7, '', null, 'favorites'], hidden: 'nein' });
  assert.equal(c.hero, false);
  assert.equal(c.heroSlides, 10, 'obere Grenze');
  assert.equal(c.heroTrend, undefined, 'die Trend-Folien gibt es nicht mehr (E8): ein gespeicherter Wert faellt weg');
  assert.equal(c.rankingWindow, 'week', 'unbekannter Zeitraum: diese Woche');
  assert.equal(HR.homeConfig({ rankingWindow: 'day' }).rankingWindow, 'day');
  assert.deepEqual(c.order, ['continue', 'favorites'], 'Doppelte, Zahlen und leere Eintraege fallen weg');
  assert.deepEqual(c.hidden, [], 'keine Liste: leer');
  assert.equal(HR.homeConfig({ heroSlides: 2 }).heroSlides, 3);
  assert.equal(HR.homeConfig({ heroSlides: 'abc' }).heroSlides, 6, 'keine Zahl: Standard');
  assert.equal(HR.homeConfig({ heroSlides: 4.6 }).heroSlides, 5, 'gerundet');
  assert.equal(HR.homeConfig({ hero: 0 }).hero, true, 'nur ein echtes false schaltet das Banner aus');
  assert.equal(HR.homeConfig({ order: ['x'.repeat(200)] }).order.length, 0, 'zu lange Kennungen fallen weg');
  const many = Array.from({ length: 500 }, (_, i) => `latest:${i}`);
  assert.equal(HR.homeConfig({ order: many }).order.length, 100, 'Liste ist begrenzt');
});

test('defaultOrder wie in der Apple-App (Build 94): Weiterschauen und Als Naechstes ganz oben, dann Meine Anfragen und Merkliste, dann die Top 10, dann Neu in ... je Bibliothek, Favoriten, Filme im Trend, Entdecken', () => {
  assert.deepEqual(HR.defaultOrder(['a', 'b']), ['continue', 'nextUp', 'myRequests', 'seerrWatchlist', 'top10Movies', 'top10Series', 'latest:a', 'latest:b', 'favorites', 'trending', 'seerrDiscover', 'seerrPopularMovies', 'seerrPopularSeries', 'seerrUpcomingMovies', 'seerrUpcomingSeries']);
  assert.deepEqual(HR.defaultOrder([]), ['continue', 'nextUp', 'myRequests', 'seerrWatchlist', 'top10Movies', 'top10Series', 'favorites', 'trending', 'seerrDiscover', 'seerrPopularMovies', 'seerrPopularSeries', 'seerrUpcomingMovies', 'seerrUpcomingSeries']);
  assert.deepEqual(HR.defaultOrder(undefined), HR.defaultOrder([]));
  assert.deepEqual(HR.TOP_ROWS, ['continue', 'nextUp'], 'die naechste Folge gehoert direkt unter Weiterschauen');
  assert.deepEqual(HR.RANKING_ROWS, ['top10Movies', 'top10Series']);
  assert.deepEqual([...HR.SEERR_ROWS].sort(), ['myRequests', 'seerrDiscover', 'seerrPopularMovies', 'seerrPopularSeries', 'seerrUpcomingMovies', 'seerrUpcomingSeries', 'seerrWatchlist', 'top10Movies', 'top10Series', 'trending'], 'nur diese gibt es allein mit Seerr');
  assert.equal(new Set(HR.defaultOrder(['a', 'b'])).size, 15, 'keine Reihe doppelt');
});

test('rowLibraries: Filme, Serien und gemischte Bibliotheken (auch ohne Art) haben eine Reihe "Neu in ...", Kollektionen und Heimvideos nicht', () => {
  const views = ['movies', 'tvshows', 'mixed', undefined, null, '', 'boxsets', 'homevideos', 'musicvideos', 'music'].map((CollectionType, i) => ({ Id: `l${i}`, CollectionType }));
  assert.deepEqual(HR.rowLibraries(views).map((v) => v.Id), ['l0', 'l1', 'l2', 'l3', 'l4', 'l5']);
  assert.deepEqual(HR.rowLibraries(null), []);
});

test('arrangeRows: eigene Reihenfolge zuerst; eine Reihe, die darin fehlt, steht hinter ihrem Vorgaenger der Standardfolge; Ausgeblendetes fehlt', () => {
  const present = HR.defaultOrder(['a', 'b']);
  assert.deepEqual(HR.arrangeRows(present, [], []), present, 'ohne Wuensche bleibt es die Standardreihenfolge');
  // Favoriten nach oben geschoben: alles andere bleibt in seiner Folge, hinter dem jeweiligen Vorgaenger
  assert.deepEqual(HR.arrangeRows(present, ['favorites', 'continue'], []), ['favorites', 'trending', 'seerrDiscover', 'seerrPopularMovies', 'seerrPopularSeries', 'seerrUpcomingMovies', 'seerrUpcomingSeries', 'continue', 'nextUp', 'myRequests', 'seerrWatchlist', 'top10Movies', 'top10Series', 'latest:a', 'latest:b']);
  assert.deepEqual(HR.arrangeRows(present, [], ['continue', 'trending']), ['nextUp', 'myRequests', 'seerrWatchlist', 'top10Movies', 'top10Series', 'latest:a', 'latest:b', 'favorites', 'seerrDiscover', 'seerrPopularMovies', 'seerrPopularSeries', 'seerrUpcomingMovies', 'seerrUpcomingSeries']);
  assert.deepEqual(HR.arrangeRows([], ['continue'], []), [], 'nichts vorhanden');
  assert.deepEqual(HR.arrangeRows(present, ['continue', 'continue'], []).filter((x) => x === 'continue').length, 1, 'doppelte Eintraege erzeugen keine doppelte Reihe');
  assert.equal(HR.arrangeRows(present, [], present).length, 0, 'alles ausgeblendet');
});

test('"Entdecken" (Apple 116.14): Filme und Serien im Wechsel, beginnend mit einem Film, Rest der laengeren Liste dahinter, hoechstens 20', () => {
  const m = (n) => Array.from({ length: n }, (_, i) => `m${i + 1}`);
  const s = (n) => Array.from({ length: n }, (_, i) => `s${i + 1}`);
  assert.deepEqual(HR.interleave(m(3), s(3)), ['m1', 's1', 'm2', 's2', 'm3', 's3']);
  assert.deepEqual(HR.interleave(m(1), s(3)), ['m1', 's1', 's2', 's3'], 'Filme zu Ende: der Rest der Serien');
  assert.deepEqual(HR.interleave(m(3), []), ['m1', 'm2', 'm3'], 'keine Serien: nur Filme');
  assert.deepEqual(HR.interleave(null, undefined), [], 'fehlende Listen schaden nicht');
  const full = HR.interleave(m(20), s(20));
  assert.equal(full.length, 20, 'hoechstens 20');
  assert.deepEqual(full.slice(-2), ['m10', 's10'], 'je zehn');
  assert.equal(HR.DISCOVER_MIXED, 'seerrDiscover');
  assert.ok(!('seerrDiscover' in HR.DISCOVER), 'keine eigene Liste bei Seerr');
  // Wer seine Reihen schon geordnet hat, findet die neue Reihe hinter "Filme im Trend", nicht am Ende
  const present = HR.defaultOrder(['a']);
  const saved = ['trending', 'seerrPopularMovies', 'continue', 'nextUp', 'favorites', 'latest:a'];
  const arranged = HR.arrangeAll(present, saved);
  assert.equal(arranged[arranged.indexOf('trending') + 1], 'seerrDiscover', JSON.stringify(arranged));
});

test('Eine neue Reihe (neue Bibliothek) steht hinter der Reihe, hinter der sie in der Standardfolge stuende, nicht am Ende (N7)', () => {
  // Der Nutzer hat geordnet: Neu in a ganz oben, dann Weiterschauen, Als Naechstes, Favoriten, Trend. Jetzt kommt Bibliothek c dazu.
  const order = ['latest:a', 'continue', 'nextUp', 'favorites', 'trending'];
  const present = ['continue', 'nextUp', 'latest:a', 'latest:c', 'favorites', 'trending'];
  assert.deepEqual(HR.arrangeAll(present, order), ['latest:a', 'latest:c', 'continue', 'nextUp', 'favorites', 'trending'], 'c steht gleich hinter a (bis 1.2.4: ganz unten)');
  // Ohne Vorgaenger mit Platz (die neue Reihe steht in der Standardfolge ganz vorn): ganz vorn
  assert.deepEqual(HR.arrangeAll(['continue', 'latest:a'], ['latest:a']), ['continue', 'latest:a']);
  // Geloeschte Bibliothek in der Liste: ohne Wirkung
  assert.deepEqual(HR.arrangeAll(['continue', 'latest:a'], ['latest:gone', 'latest:a', 'continue']), ['latest:a', 'continue']);
  // Gegenprobe zur Regel bis 1.2.4 ("Rest ans Ende"): sie ergibt hier etwas anderes
  const old = (p, o) => [...o.filter((id) => p.includes(id)), ...p.filter((id) => !o.includes(id))];
  assert.notDeepEqual(old(present, order), HR.arrangeAll(present, order));
});

test('arrangeAll zeigt auch ausgeblendete Reihen (fuer die Einstellungsliste)', () => {
  const present = ['continue', 'nextUp', 'latest:a', 'favorites', 'trending'];
  assert.deepEqual(HR.arrangeAll(present, ['nextUp']), ['continue', 'nextUp', 'latest:a', 'favorites', 'trending'], 'Weiterschauen hat keinen Vorgaenger: ganz vorn');
  assert.deepEqual(HR.arrangeAll(present, ['trending', 'continue']), ['trending', 'continue', 'nextUp', 'latest:a', 'favorites']);
});
test('moveRow: um einen Platz verschieben, am Rand bleibt es stehen, Unbekanntes aendert nichts', () => {
  const l = ['a', 'b', 'c'];
  assert.deepEqual(HR.moveRow(l, 'b', -1), ['b', 'a', 'c']);
  assert.deepEqual(HR.moveRow(l, 'b', 1), ['a', 'c', 'b']);
  assert.deepEqual(HR.moveRow(l, 'a', -1), ['a', 'b', 'c']);
  assert.deepEqual(HR.moveRow(l, 'c', 1), ['a', 'b', 'c']);
  assert.deepEqual(HR.moveRow(l, 'z', 1), ['a', 'b', 'c']);
  assert.deepEqual(HR.moveRow(l, 'a', 5), ['b', 'c', 'a'], 'weiter als das Ende: ans Ende');
  assert.deepEqual(l, ['a', 'b', 'c'], 'die Eingabe bleibt unveraendert');
});

function store() {
  const dir = tempDir('jc-home-');
  return { dir, s: new ConfigStore(dir, null) };
}

test('Einstellungen: home hat Standardwerte, updateSettings bereinigt und speichert, ein Neustart liest es zurueck', () => {
  const { dir, s } = store();
  assert.deepEqual(s.settings.home, HR.DEFAULTS);
  s.updateSettings({ home: { heroSlides: 8, order: ['favorites', 'continue'], hidden: ['nextUp'], hero: false } });
  assert.equal(s.settings.home.heroSlides, 8);
  assert.equal(s.settings.home.hero, false);
  assert.deepEqual(s.settings.home.order, ['favorites', 'continue']);
  s.updateSettings({ home: { heroSlides: 500, hidden: ['a', 'a', 5] } });
  assert.equal(s.settings.home.heroSlides, 10, 'ungueltiger Wert wird auf die Grenze gesetzt');
  assert.deepEqual(s.settings.home.hidden, ['a'], 'doppelte und fremde Eintraege fallen weg');
  assert.deepEqual(s.settings.home.order, ['favorites', 'continue'], 'nicht genannte Teile bleiben');
  const again = new ConfigStore(dir, null);
  assert.equal(again.settings.home.heroSlides, 10);
  assert.deepEqual(again.settings.home.order, ['favorites', 'continue']);
});

test('Einstellungen: eine von Hand zerlegte Datei wirft nichts und ergibt gueltige Werte', () => {
  const { dir } = store();
  const file = path.join(dir, 'config.json');
  fs.writeFileSync(file, JSON.stringify({ version: 9, settings: { home: { hero: 'ja', heroSlides: 'viele', heroTrend: 77, order: { a: 1 }, hidden: [1, 'x', 'x'] } } }));
  const s = new ConfigStore(dir, null);
  assert.deepEqual(s.settings.home, { hero: true, heroSlides: 6, rankingWindow: 'week', order: [], hidden: ['x'] });
  fs.writeFileSync(file, JSON.stringify({ version: 9, settings: { appearance: { homeTrending: true } } }));
  assert.deepEqual(new ConfigStore(dir, null).settings.home, HR.DEFAULTS, 'alte Datei ohne home: Standardwerte');
});

test('Einstellungen zuruecksetzen: die Startseite kehrt zu den Standardwerten zurueck', () => {
  const { s } = store();
  s.updateSettings({ home: { hero: false, order: ['favorites'] } });
  s.resetSettings();
  assert.deepEqual(s.settings.home, HR.DEFAULTS);
});

test('Der alte Schalter "Filme im Trend" (aus) wird zu "ausgeblendet": beim Geraet und bei jedem Profil; er selbst faellt weg (E8)', () => {
  const { dir } = store();
  const file = path.join(dir, 'config.json');
  fs.writeFileSync(file, JSON.stringify({ version: 9, settings: { appearance: { homeTrending: false, theme: 'graphite' }, home: { hidden: ['nextUp'] } } }));
  const s = new ConfigStore(dir, null);
  assert.deepEqual(s.settings.home.hidden, ['nextUp', 'trending']);
  assert.equal(s.settings.appearance.homeTrending, undefined);
  assert.equal(s.settings.appearance.theme, 'graphite', 'die uebrigen Werte bleiben');
  // mit Profilen (Reihen je Profil): jedes Profil blendet die Reihe aus, auch eines ohne eigene Reihen; doppelt wird nichts
  fs.writeFileSync(file, JSON.stringify({ version: 10, homeRowsAdopted: true, activeServerId: 'p1', servers: [{ id: 'p1', url: 'http://a', userId: 'u1', userName: 'a' }, { id: 'p2', url: 'http://b', userId: 'u2', userName: 'b' }], homeRowsByProfile: { p1: { order: ['favorites'], hidden: ['trending'] } }, settings: { appearance: { homeTrending: false } } }));
  const t = new ConfigStore(dir, null);
  assert.deepEqual(t.homeRows('p1'), { order: ['favorites'], hidden: ['trending'] });
  assert.deepEqual(t.homeRows('p2'), { order: [], hidden: ['trending'] });
  fs.rmSync(dir, { recursive: true, force: true });
});

test('"Entdecken" unter Filme und Serien (Apple 116.13): drei Listen, Pfade bei Seerr, Genre nur bei "Beliebt"', () => {
  assert.deepEqual(HR.BROWSE_LISTS, ['popular', 'trending', 'upcoming']);
  assert.equal(HR.browsePath('popular', true), '/discover/movies');
  assert.equal(HR.browsePath('popular', false), '/discover/tv');
  assert.equal(HR.browsePath('trending', true), '/discover/trending');
  assert.equal(HR.browsePath('trending', false), '/discover/trending', 'die Art waehlt mediaType');
  assert.equal(HR.browsePath('upcoming', true), '/discover/movies/upcoming');
  assert.equal(HR.browsePath('upcoming', false), '/discover/tv/upcoming');
  assert.equal(HR.browsePath('unbekannt', true), '/discover/movies', 'Unbekanntes: die beliebten');
  assert.deepEqual(HR.BROWSE_LISTS.filter(HR.browseHasGenres), ['popular']);
});

test('Banner: statt einer neuen Staffel oder Folge steht die Serie da, jeder Titel einmal und in der Reihenfolge der Neuzugaenge', () => {
  const film = { Id: 'f1', Type: 'Movie' };
  const whole = { Id: 's1', Type: 'Series' };
  const season = { Id: 'st2', Type: 'Season', Name: 'Staffel 2', SeriesId: 's2' };
  const episode = { Id: 'e4', Type: 'Episode', SeriesId: 's3' };
  const again = { Id: 'e9', Type: 'Episode', SeriesId: 's2' };
  const latest = [season, film, episode, whole, again];
  assert.deepEqual(HR.bannerSeriesIds(latest), ['s2', 's3'], 'nur die fehlenden Serien, jede einmal');
  assert.deepEqual(HR.bannerSeriesIds([film, whole]), [], 'nichts nachzulesen: keine Anfrage');
  const s2 = { Id: 's2', Type: 'Series', Overview: 'Handlung' };
  const s3 = { Id: 's3', Type: 'Series' };
  assert.deepEqual(HR.bannerItems(latest, [s3, s2]), [s2, film, s3, whole]);
  assert.deepEqual(HR.bannerItems(latest, [s3]), [film, s3, whole], 'Serie nicht lesbar: keine halbe Folie');
  assert.deepEqual(HR.bannerItems([{ Id: 'x', Type: 'Season' }], []), [], 'Staffel ohne Serie');
  assert.deepEqual(HR.bannerItems([], []), []);
});

test('"Nur Fehlende": blendet nur ganz Vorhandenes aus (Stand 5); teilweise Vorhandenes, Angefragtes und Unbekanntes bleiben', () => {
  const titles = [{ id: 1, status: 0 }, { id: 2, status: 2 }, { id: 3, status: 3 }, { id: 4, status: 4 }, { id: 5, status: 5 }, { id: 6 }];
  assert.deepEqual(HR.browseVisible(titles, true).map((x) => x.id), [1, 2, 3, 4, 6]);
  assert.equal(HR.browseVisible(titles, false), titles, 'aus: dieselbe Liste');
  assert.deepEqual(HR.browseVisible([], true), []);
});
