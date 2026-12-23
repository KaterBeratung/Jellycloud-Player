const test = require('node:test');
const assert = require('node:assert/strict');
const Links = require('../src/shared/external-links');
const Match = require('../src/shared/library-match');

test('Links zu IMDb und TMDB (ExternalLinks der Apple-App): nur aus gueltigen Kennungen, TMDB nicht fuer Folgen', () => {
  const movie = { Type: 'Movie', ProviderIds: { Imdb: 'tt0111161', Tmdb: '278' } };
  assert.deepEqual(Links.forItem(movie), [
    { site: 'imdb', label: 'IMDb', url: 'https://www.imdb.com/title/tt0111161/' },
    { site: 'tmdb', label: 'TMDB', url: 'https://www.themoviedb.org/movie/278' }
  ]);
  assert.equal(Links.forItem({ Type: 'Series', ProviderIds: { Tmdb: '1399' } })[0].url, 'https://www.themoviedb.org/tv/1399', 'Serie: tv');
  assert.deepEqual(Links.forItem({ Type: 'Episode', ProviderIds: { Imdb: 'tt1480055', Tmdb: '63056' } }).map((l) => l.site), ['imdb'], 'Folge: nur IMDb');
  assert.deepEqual(Links.forItem({ Type: 'BoxSet', ProviderIds: { Tmdb: '10' } }), [], 'Kollektion: keine');
  assert.deepEqual(Links.forItem({ Type: 'Movie', ProviderIds: { imdb: 'tt12', tmdb: 'abc' } }).map((l) => l.site), ['imdb'], 'klein geschrieben; TMDB nur Ziffern');
  assert.deepEqual(Links.forItem({ Type: 'Movie', ProviderIds: { Imdb: '12345', Tmdb: '' } }), [], 'IMDb nur in der Form tt1234');
  assert.deepEqual(Links.forItem({ Type: 'Movie' }), []);
  assert.deepEqual(Links.forItem(null), []);
  assert.deepEqual(Links.forSeerr({ mediaType: 'tv', tmdbId: 1399, imdb: 'tt0944947' }).map((l) => l.url), ['https://www.imdb.com/title/tt0944947/', 'https://www.themoviedb.org/tv/1399']);
  assert.deepEqual(Links.forSeerr({ mediaType: 'movie', tmdbId: 0 }), []);
});

test('Die Seite eines Titels bei Seerr selbst: Film und Serie, Unterpfad, Schraegstrich, nur gueltige Nummern und Adressen', () => {
  const page = (base, mediaType, tmdbId) => Links.seerrPage(base, { mediaType, tmdbId });
  assert.equal(page('https://seerr.example.com', 'movie', 278), 'https://seerr.example.com/movie/278');
  assert.equal(page('http://192.168.1.10:5055', 'tv', 1399), 'http://192.168.1.10:5055/tv/1399', 'Serie: tv, mit Port');
  assert.equal(page('https://example.com/seerr', 'tv', '1399'), 'https://example.com/seerr/tv/1399', 'Unterpfad bleibt');
  assert.equal(page(' https://example.com/seerr// ', 'movie', 278), 'https://example.com/seerr/movie/278', 'Schraegstrich am Ende');
  assert.equal(page('https://example.com/', 'movie', 278), 'https://example.com/movie/278');
  assert.equal(page('https://demo:geheim@example.com/?sid=1#x', 'movie', 278), 'https://example.com/movie/278', 'nie Zugangsdaten oder Zusaetze');
  for (const id of [null, undefined, '', 0, -5, 1.5, NaN, 'abc', '278/../x']) assert.equal(page('https://example.com', 'movie', id), null, `Nummer ${id}`);
  for (const base of [null, undefined, '', 'seerr.example.com', 'ftp://example.com', 'file:///c:/x', 'javascript:alert(1)']) assert.equal(page(base, 'movie', 278), null, `Adresse ${base}`);
  assert.equal(page('https://example.com', 'person', 278), null, 'nur Filme und Serien');
  assert.equal(Links.seerrPage('https://example.com'), null);
});

test('Abgleich Seerr -> Mediathek (SeerrLibraryMatch der Apple-App): Reihenfolge der Wege', () => {
  const title = { tmdbId: 1399, title: 'Game of Thrones', year: 2011 };
  assert.deepEqual(Match.steps(title, { jellyfinId: 'abc', tvdb: 121361, imdb: 'tt0944947' }), [
    { by: 'jellyfinId', id: 'abc' },
    { by: 'provider', name: 'tmdb', value: '1399' },
    { by: 'provider', name: 'tvdb', value: '121361' },
    { by: 'provider', name: 'imdb', value: 'tt0944947' },
    { by: 'title', title: 'Game of Thrones', year: 2011 }
  ]);
  assert.deepEqual(Match.steps(title, {}).map((s) => s.by), ['provider', 'title'], 'ohne Einzelheiten: TMDB, Name');
  assert.deepEqual(Match.quick(title), [{ by: 'provider', name: 'tmdb', value: '1399' }]);
  assert.deepEqual(Match.remaining(title, { tvdb: 5 }).map((s) => s.name ?? s.by), ['tvdb', 'title'], 'die uebrigen ohne TMDB');
});

test('Abgleich: jede Antwort wird am Eintrag nachgeprueft; Name und Jahr nur bei genau einem Treffer', () => {
  const ctx = { movie: false, tmdbId: 1399 };
  const got = { Id: 's1', Type: 'Series', Name: 'Game of Thrones', ProductionYear: 2011, ProviderIds: { Tvdb: '121361' } };
  assert.equal(Match.pick({ by: 'provider', name: 'tvdb', value: '121361' }, [{ Id: 'm', Type: 'Movie', ProviderIds: { Tvdb: '121361' } }, got], ctx), got, 'falsche Art faellt weg');
  assert.equal(Match.pick({ by: 'provider', name: 'tvdb', value: '1' }, [got], ctx), null, 'Server ohne Filter: Kennung passt nicht');
  assert.equal(Match.pick({ by: 'jellyfinId', id: 's1' }, got, ctx), got);
  assert.equal(Match.pick({ by: 'jellyfinId', id: 's1' }, { ...got, Type: 'Movie' }, ctx), null);
  const byName = { by: 'title', title: 'game of thrones ', year: 2012 };
  assert.equal(Match.pick(byName, [got], ctx), got, 'Gross/klein, Rand, Jahr um eins');
  assert.equal(Match.pick(byName, [got, { ...got, Id: 's2' }], ctx), null, 'zwei gleichnamige: kein sicherer Treffer');
  assert.equal(Match.pick(byName, [{ ...got, ProviderIds: { Tmdb: '999' } }], ctx), null, 'andere TMDB-Nummer: anderer Titel');
  assert.equal(Match.pick({ ...byName, year: 2014 }, [got], ctx), null, 'Jahr weiter weg');
  assert.ok(Match.titleMatches({ Name: 'Amélie' }, 'amelie', null), 'Akzente; ohne Jahr nur der Name');
  assert.equal(Match.titleMatches({ Name: 'Amélie' }, 'amelie', 2001), false, 'Jahr bei Seerr, keins am Eintrag');
  assert.equal(Match.logText({ by: 'provider', name: 'tvdb' }), 'TVDB-Nummer');
});
