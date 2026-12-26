'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { SeerrClient, SeerrError, normalizeSeerrUrl, candidateSeerrUrls, probeSeerr, loginWithJellyfin, normalizeResult, normalizeDetails, tmdbImageUrl, MEDIA_STATUS } = require('../src/main/seerr');
const { ConfigStore } = require('../src/main/config');
const { server, state, SEERR } = require('../tools/mock-server');

let base;
test.before(() => new Promise((r) => server.listen(0, '127.0.0.1', () => ((base = `http://127.0.0.1:${server.address().port}`), r()))));
test.after(() => server.close());
test.beforeEach(() => {
  SEERR.expired = false;
  state.log.length = 0;
});

const cookieClient = async () => new SeerrClient({ baseUrl: base, cookie: (await loginWithJellyfin(base, 'demo', 'demo')).cookie });

test('Adressen: Pfadreste und Schraegstriche werden entfernt, ohne Schema wird https, http und Port 5055 probiert', () => {
  assert.equal(normalizeSeerrUrl('http://srv:5055/'), 'http://srv:5055');
  assert.equal(normalizeSeerrUrl('https://seerr.example.com/api/v1'), 'https://seerr.example.com');
  assert.equal(normalizeSeerrUrl('seerr.local:5055/api'), 'http://seerr.local:5055');
  assert.equal(normalizeSeerrUrl('https://example.com/seerr/'), 'https://example.com/seerr');
  assert.throws(() => normalizeSeerrUrl('  '), SeerrError);
  assert.deepEqual(candidateSeerrUrls('seerr.example.com'), ['https://seerr.example.com', 'http://seerr.example.com', 'http://seerr.example.com:5055']);
  assert.deepEqual(candidateSeerrUrls('http://a:1'), ['http://a:1']);
});

test('Server finden: ohne Schema, mit Version; kein Seerr -> verstaendlicher Fehler', async () => {
  const r = await probeSeerr(base.replace('http://', ''));
  assert.equal(r.url, base);
  assert.match(r.version, /mock/);
  await assert.rejects(() => probeSeerr('127.0.0.1:1'), /nicht erreichbar|Zeitueberschreitung/);
});

test('Anmeldung mit dem Jellyfin-Konto liefert das Session-Cookie; falsches Passwort wird abgelehnt', async () => {
  const r = await loginWithJellyfin(base, 'demo', 'demo');
  assert.equal(r.cookie, SEERR.sid);
  assert.equal(r.user.displayName, 'Demo');
  await assert.rejects(() => loginWithJellyfin(base, 'demo', 'falsch'), (e) => e instanceof SeerrError && e.status === 401 && /abgelehnt/.test(e.message));
});

test('Suche: nur Filme und Serien (Personen fallen weg), Status aus mediaInfo, Jahr, Poster', async () => {
  const c = await cookieClient();
  const list = await c.search('mock');
  assert.equal(list.some((r) => r.mediaType === 'person'), false);
  const by = Object.fromEntries(list.map((r) => [r.id, r]));
  assert.deepEqual([by[603].mediaType, by[603].title, by[603].year, by[603].status, by[603].posterPath], ['movie', 'Mock Matrix Resurrection', 2021, 0, '/mockposter0001.jpg']);
  assert.deepEqual([by[1399].mediaType, by[1399].title, by[1399].year], ['tv', 'Mock Thrones', 2011], 'Serien tragen "name" und "firstAirDate"');
  assert.equal(by[4242].status, MEDIA_STATUS.AVAILABLE);
  assert.equal(by[5151].status, MEDIA_STATUS.PENDING);
  assert.equal(by[5151].posterPath, null);
  assert.deepEqual(await c.search('gibtesnicht'), []);
  const sent = state.log.filter((l) => l.at === 'seerr:GET /search');
  assert.ok(sent.length >= 2);
});

test('Suche mit Sonderzeichen: ! \' ( ) * gehen kodiert hinaus, sonst lehnt Seerr die Abfrage mit 400 ab', async () => {
  const urls = [];
  const spy = (url, init) => {
    urls.push(url.split('/search?')[1]); // wie der Client sie baut, bevor fetch sie liest (das kodiert nur den Apostroph)
    return globalThis.fetch(url, init);
  };
  const c = new SeerrClient({ baseUrl: base, cookie: (await cookieClient()).cookie, fetch: spy });
  SEERR.catalog.push({ id: 19913, mediaType: 'movie', title: "(500) Days: It's M*A*S*H!", releaseDate: '2009-07-17' });
  try {
    assert.deepEqual((await c.search("(500) Days: It's M*A*S*H!")).map((r) => r.id), [19913]);
  } finally {
    SEERR.catalog.pop();
  }
  assert.deepEqual(urls, ['query=%28500%29%20Days%3A%20It%27s%20M%2AA%2AS%2AH%21&page=1']);
});

test('Trend: nur Filme (keine Serien, Personen, Doppelten, gesperrten Titel), ueber mehrere Seiten, mit Stand', async () => {
  const c = await cookieClient();
  const list = await c.trending();
  assert.deepEqual(list.map((r) => r.id), [7001, 4242, 7002, 5151, 7003], 'Reihenfolge von Seerr bleibt, Serie 1399, Person 777, Doppelter 7001 und gesperrter 7004 fehlen');
  assert.ok(list.every((r) => r.mediaType === 'movie'));
  const by = Object.fromEntries(list.map((r) => [r.id, r]));
  assert.deepEqual([by[7001].title, by[7001].year, by[7001].status, by[7001].posterPath], ['Trend Film Eins', 2026, 0, '/trendposter0001.jpg']);
  assert.equal(by[4242].status, MEDIA_STATUS.AVAILABLE);
  assert.equal(by[5151].status, MEDIA_STATUS.PENDING);
  const pages = state.log.filter((l) => l.at === 'seerr:GET /discover/trending');
  assert.equal(pages.length, 3, 'drei Seiten gelesen, bis die Liste zu Ende ist');
  assert.equal((await c.trending({ limit: 2 })).length, 2, 'limit begrenzt die Liste');
});

test('Trend: gesperrt (Stand 6) fehlt, geloescht (Stand 7) bleibt drin (Seerr 3.5.1; bis 1.1.6 vertauscht)', async () => {
  const c = await cookieClient();
  assert.equal(SEERR.statuses.get('movie:7004'), MEDIA_STATUS.BLOCKLISTED, 'Testserver: 7004 ist gesperrt');
  assert.ok(!(await c.trending()).some((r) => r.id === 7004), 'gesperrt fehlt');
  SEERR.statuses.set('movie:7004', MEDIA_STATUS.DELETED);
  try {
    const deleted = (await c.trending()).find((r) => r.id === 7004);
    assert.ok(deleted, 'Gegenprobe: derselbe Titel als geloescht erscheint');
    assert.equal(deleted.status, 7);
  } finally {
    SEERR.statuses.set('movie:7004', MEDIA_STATUS.BLOCKLISTED);
  }
});

test('Anfragen: gesperrte Titel lehnt Seerr ab, geloeschte lassen sich wieder anfragen', async () => {
  const c = await cookieClient();
  await assert.rejects(() => c.requestMedia({ mediaType: 'movie', mediaId: 7004 }), (e) => e.status === 403);
  SEERR.statuses.set('movie:7004', MEDIA_STATUS.DELETED);
  try {
    const r = await c.requestMedia({ mediaType: 'movie', mediaId: 7004 });
    assert.equal(r.mediaStatus, MEDIA_STATUS.PENDING);
  } finally {
    SEERR.statuses.set('movie:7004', MEDIA_STATUS.BLOCKLISTED);
    SEERR.requests.splice(SEERR.requests.findIndex((x) => x.mediaId === 7004), 1);
  }
});

test('Trend: Bewertung (eine Nachkommastelle) und Hintergrundbild kommen mit, fehlende Angaben werden null', async () => {
  const c = await cookieClient();
  const by = Object.fromEntries((await c.trending()).map((r) => [r.id, r]));
  assert.deepEqual([by[7001].rating, by[7001].backdropPath], [7.9, '/trendbackdrop0001.jpg'], '7,94 wird 7,9');
  assert.deepEqual([by[4242].rating, by[7002].rating, by[7003].rating], [8.1, 6.4, 8.2]);
  assert.deepEqual([by[5151].rating, by[5151].backdropPath], [null, null], 'ohne Angabe null');
});

test('Trend: ein unbrauchbarer Bildpfad wird null (nichts Unerwartetes gelangt in die Oberflaeche)', async () => {
  const entry = { id: 7099, mediaType: 'movie', title: 'Pfad', releaseDate: '2026-01-01', voteAverage: '8.46', backdropPath: '../../x.png' };
  SEERR.trending.push(entry);
  try {
    const r = (await (await cookieClient()).trending({ limit: 40 })).find((x) => x.id === 7099);
    assert.deepEqual([r?.rating, r?.backdropPath], [8.5, null]);
  } finally {
    SEERR.trending.pop();
  }
});

test('Trend: Fehler auf der ersten Seite kommt an, eine abgelaufene Anmeldung als 401', async () => {
  const c = await cookieClient();
  SEERR.trendingError = true;
  try {
    await assert.rejects(() => c.trending(), (e) => e instanceof SeerrError && /Trends nicht verfuegbar/.test(e.message));
  } finally {
    SEERR.trendingError = false;
  }
  SEERR.expired = true;
  await assert.rejects(() => c.trending(), (e) => e instanceof SeerrError && e.status === 401);
});

test('Normalisierung: kaputte Eintraege ergeben null, nichts Unerwartetes gelangt durch', () => {
  assert.equal(normalizeResult(null), null);
  assert.equal(normalizeResult({ mediaType: 'person', id: 1, name: 'X' }), null);
  assert.equal(normalizeResult({ mediaType: 'movie', id: 'abc', title: 'X' }), null);
  assert.equal(normalizeResult({ mediaType: 'movie', id: 5 }), null, 'ohne Titel');
  const r = normalizeResult({ mediaType: 'movie', id: 5, title: 'T', releaseDate: '', posterPath: 42, overview: { x: 1 }, mediaInfo: { status: 'x' }, extra: '<script>' });
  assert.deepEqual(r, { mediaType: 'movie', id: 5, title: 'T', year: null, overview: '', posterPath: null, status: 0 });
});

test('Details: Film mit Besetzung, Regie, Laufzeit, Bewertung; Serie mit Staffeln und Schoepfern; Status aus mediaInfo', async () => {
  const c = await cookieClient();
  const m = await c.details('movie', 603);
  assert.deepEqual([m.mediaType, m.id, m.title, m.year, m.releaseDate, m.runtime, m.rating, m.tagline], ['movie', 603, 'Mock Matrix Resurrection', 2021, '2021-12-16', 148, 7.3, 'Zurueck im Mock.']);
  assert.equal(m.originalTitle, '', 'gleicher Originaltitel wird nicht doppelt gefuehrt');
  assert.deepEqual(m.genres, ['Science Fiction', 'Action']);
  assert.deepEqual(m.directors, ['Mock Regisseurin'], 'nur "Director", nicht jede Rolle im Stab');
  assert.deepEqual(m.cast.map((x) => [x.name, x.character, x.profilePath]), [['Mock Actor Eins', 'Neo', '/mockprofile001.jpg'], ['Mock Actor Zwei', 'Trinity', null], ['Mock Actor Drei', 'Morpheus', '/mockprofile003.jpg']]);
  assert.equal(m.posterPath, '/mockposter0001.jpg');
  assert.equal(m.backdropPath, '/mockbackdrop001.jpg');
  assert.equal(m.status, 0);
  assert.deepEqual([m.seasons, m.episodes, m.seriesStatus], [null, null, ''], 'Filme haben keine Staffeln');
  const t = await c.details('tv', 1399);
  assert.deepEqual([t.mediaType, t.title, t.year, t.runtime, t.rating, t.seasons, t.episodes, t.seriesStatus], ['tv', 'Mock Thrones', 2011, 57, 8.4, 8, 73, 'Ended']);
  assert.deepEqual(t.directors, ['Mock Erfinder', 'Mock Erfinderin'], 'bei Serien "Erstellt von"');
  const p = await c.details('movie', 5151);
  assert.equal(p.status, MEDIA_STATUS.PENDING, 'Status kommt aus mediaInfo');
  assert.equal(p.posterPath, null);
  assert.deepEqual([p.cast, p.genres], [[], []]);
  assert.ok(state.log.some((l) => l.at === 'seerr:GET /movie/603') && state.log.some((l) => l.at === 'seerr:GET /tv/1399'));
});

test('Details: Trailer-Schluessel aus relatedVideos (Trailer vor Teaser, nur YouTube mit echtem Schluessel)', async () => {
  const c = await cookieClient();
  assert.equal((await c.details('movie', 7001)).trailerKey, 'aqz-KE-bpKQ', 'Teaser, anderer Anbieter und kaputter Schluessel werden uebergangen');
  assert.equal((await c.details('movie', 603)).trailerKey, null, 'ohne Videos null');
  const key = (vids) => normalizeDetails('movie', { id: 1, title: 'T', relatedVideos: vids }).trailerKey;
  assert.equal(key([{ site: 'YouTube', type: 'Teaser', key: 'abcdefghijk' }]), 'abcdefghijk', 'ein Teaser genuegt, wenn es keinen Trailer gibt');
  assert.equal(key([{ site: 'YouTube', type: 'Clip', key: 'abcdefghijk' }]), null, 'nur Trailer und Teaser');
  assert.equal(key([{ site: 'YouTube', type: 'Trailer', key: '../../evil..' }, { site: 'YouTube', type: 'Trailer', key: 'abc' }]), null, 'kein Schluessel mit 11 harmlosen Zeichen');
  assert.equal(key('x'), null);
  assert.equal(key(undefined), null);
});

test('Details: Fehler werden verstaendlich (500 mit Meldung, 404, ungueltige Eingaben, abgelaufene Sitzung)', async () => {
  const c = await cookieClient();
  await assert.rejects(() => c.details('movie', 9999), (e) => e instanceof SeerrError && e.status === 500 && /Details nicht verfuegbar/.test(e.message));
  await assert.rejects(() => c.details('movie', 424242), (e) => e.status === 404 && /Not found|Nicht gefunden/.test(e.message));
  await assert.rejects(() => c.details('person', 1), /Medientyp/);
  await assert.rejects(() => c.details('movie', -3), /Titel-ID/);
  await assert.rejects(() => c.details('movie', '../etc'), /Titel-ID/);
  SEERR.expired = true;
  await assert.rejects(() => c.details('movie', 603), (e) => e.status === 401);
});

test('Details-Normalisierung: kaputte Eintraege ergeben null, Typen und Laengen sind begrenzt, fremde Bildpfade fallen weg', () => {
  assert.equal(normalizeDetails('movie', null), null);
  assert.equal(normalizeDetails('person', { id: 1, title: 'X' }), null);
  assert.equal(normalizeDetails('movie', { id: 'abc', title: 'X' }), null);
  assert.equal(normalizeDetails('movie', { id: 5 }), null, 'ohne Titel');
  const d = normalizeDetails('movie', {
    id: 5, title: 'T', overview: 'x'.repeat(9000), runtime: 'abc', voteAverage: 0, releaseDate: 'bald', tagline: { x: 1 },
    posterPath: 'https://boese.example/p.jpg', backdropPath: '/../../geheim.jpg', genres: [{ name: 'A' }, null, { name: 7 }, ...Array.from({ length: 20 }, (_, i) => ({ name: `G${i}` }))],
    credits: { cast: Array.from({ length: 40 }, (_, i) => ({ name: `Darsteller ${i}`, character: 'c', profilePath: i === 0 ? '/gueltig01.jpg' : 'http://x/y.png' })).concat([{ name: '' }, null]), crew: [{ job: 'Director', name: 'R1' }] },
    mediaInfo: { status: 'x' }, unbekannt: '<script>'
  });
  assert.equal(d.overview.length, 4000);
  assert.deepEqual([d.runtime, d.rating, d.releaseDate, d.year, d.tagline, d.posterPath, d.backdropPath, d.status], [null, null, '', null, '', null, null, 0]);
  assert.equal(d.genres.length, 6);
  assert.deepEqual(d.genres.slice(0, 1), ['A']);
  assert.equal(d.cast.length, 20, 'hoechstens 20 wie in der Apple-App');
  assert.equal(d.cast[0].profilePath, '/gueltig01.jpg');
  assert.equal(d.cast[1].profilePath, null);
  assert.deepEqual(d.directors, ['R1']);
  assert.ok(!('unbekannt' in d));
});

test('Kein API-Schluessel mehr (Entscheidung E12): der Baustein nimmt keinen an und schickt nie X-Api-Key; ohne Sitzung kein Zugang', async () => {
  const c = new SeerrClient({ baseUrl: base, apiKey: SEERR.apiKey });
  assert.equal(c.apiKey, undefined);
  assert.ok(!('X-Api-Key' in c.headers()));
  await assert.rejects(() => c.search('mock'), (e) => e.status === 401, 'ein Schluessel oeffnet nichts');
});

test('Abgelehnt: Seerr antwortet ohne Sitzung wie ohne Recht; eine Nachfrage bei /auth/me trennt beides (401 abgelaufen, 403 nicht erlaubt)', async () => {
  // Antwort auf die Aktion, auf /auth/me (0: keine) und was die App daraus macht. 401 trotz gueltiger Sitzung: eine fremde Anfrage zurueckziehen (Seerr 3.5.1)
  for (const [answer, me, expected] of [[403, 200, 403], [401, 200, 403], [403, 403, 401], [401, 401, 401], [403, 0, 403]]) {
    const asked = [];
    const answers = async (url) => {
      asked.push(new URL(url).pathname.replace('/api/v1', ''));
      const status = asked.at(-1) === '/auth/me' ? me : answer;
      if (!status) throw new TypeError('fetch failed');
      return new Response(JSON.stringify(status === 200 ? { id: 1 } : {}), { status });
    };
    const c = new SeerrClient({ baseUrl: 'http://seerr.test:5055', cookie: 'abc', fetch: answers });
    await assert.rejects(() => c.requestAction(3, 'withdraw'), (e) => e.status === expected && (expected === 401 ? /abgelaufen/ : /Keine Berechtigung/).test(e.message), `${answer}, /auth/me ${me}`);
    assert.deepEqual(asked, ['/request/3', '/auth/me']);
    asked.length = 0;
    if (me === 403) await assert.rejects(() => c.me(), (e) => e.status === 401, 'die Pruefung selbst fragt nicht nach');
    assert.ok(asked.length <= 1);
  }
});

test('Anfragen: Film ohne Staffeln, Serie ohne Wahl komplett; nie 4K; Antwort mit Status', async () => {
  const c = await cookieClient();
  const movie = await c.requestMedia({ mediaType: 'movie', mediaId: 603 });
  assert.deepEqual(movie, { id: 1, requestStatus: 1, mediaStatus: MEDIA_STATUS.PENDING });
  const tv = await c.requestMedia({ mediaType: 'tv', mediaId: 1399 });
  assert.equal(tv.id, 2);
  const bodies = state.log.filter((l) => l.at === 'seerr:request-body');
  assert.deepEqual(bodies.map(({ at, ...b }) => b), [{ mediaType: 'movie', mediaId: 603, is4k: false }, { mediaType: 'tv', mediaId: 1399, is4k: false, seasons: 'all' }]);
  const after = await c.search('thrones');
  assert.equal(after[0].status, MEDIA_STATUS.PENDING, 'danach steht der Titel als angefragt in der Suche');
});

test('Anfragen: Fehler werden verstaendlich (409 schon angefragt, 403 Kontingent, 401 Sitzung abgelaufen, ungueltige Eingaben)', async () => {
  const c = await cookieClient();
  await assert.rejects(() => c.requestMedia({ mediaType: 'movie', mediaId: 5151 }), (e) => e.status === 409 && /Bereits angefragt/.test(e.message));
  await assert.rejects(() => c.requestMedia({ mediaType: 'movie', mediaId: 9999 }), (e) => e.status === 403 && e.code === 'SEERR_QUOTA' && e.message === 'Das Kontingent reicht dafür nicht.');
  assert.equal(state.log.filter((l) => l.at === 'seerr:GET /auth/me').length, 0, 'der Grund steht in der Antwort: keine Nachfrage nach der Sitzung');
  await assert.rejects(() => c.requestMedia({ mediaType: 'person', mediaId: 1 }), /Unbekannter Medientyp/);
  await assert.rejects(() => c.requestMedia({ mediaType: 'movie', mediaId: -3 }), /Ungueltige/);
  await assert.rejects(() => c.requestMedia({ mediaType: 'movie', mediaId: 'abc' }), /Ungueltige/);
  assert.equal(state.log.filter((l) => l.at === 'seerr:request-body').length, 2, 'ungueltige Eingaben erreichen den Server nicht');
  SEERR.expired = true;
  await assert.rejects(() => c.search('mock'), (e) => e.status === 401 && /abgelaufen/.test(e.message));
});

test('Erfolg ohne Nummer: bei einer Serie ist nichts angefragt (202), sonst ist die Antwort unverstaendlich; auch beim Aendern und beim Melden', async () => {
  const answering = (status, body) =>
    new SeerrClient({ baseUrl: 'http://seerr.test:5055', cookie: 'abc', fetch: async (url) => new Response(JSON.stringify(/(movie|tv).\d+$/.test(url) ? { id: 1, mediaInfo: { id: 7 } } : body), { status }) });
  const none = { message: 'No seasons available to request' };
  const nothing = (e) => e instanceof SeerrError && e.code === 'SEERR_NO_SEASONS' && e.message === 'Seerr nennt dazu keine Staffel, die sich anfragen lässt.';
  await assert.rejects(() => answering(202, none).requestMedia({ mediaType: 'tv', mediaId: 2001, seasons: [2] }), nothing);
  await assert.rejects(() => answering(202, none).updateRequest(3, { mediaType: 'tv', seasons: [2] }), nothing);
  const strange = (e) => e instanceof SeerrError && !e.code && /Unerwartete Antwort/.test(e.message);
  await assert.rejects(() => answering(200, {}).requestMedia({ mediaType: 'movie', mediaId: 603 }), strange);
  await assert.rejects(() => answering(200, {}).updateRequest(3, { mediaType: 'movie' }), strange);
  await assert.rejects(() => answering(200, {}).reportIssue({ mediaType: 'movie', tmdbId: 603, issueType: 1 }), strange, 'eine Meldung ohne Nummer gibt es nicht');
  await answering(200, { id: 3 }).updateRequest(3, { mediaType: 'tv', seasons: [2] });
});

test('Kein Cookie-Speicher des Browser-Stacks: alle Anfragen gehen mit credentials "omit" raus', async () => {
  const seen = [];
  const spy = async (url, init) => {
    seen.push({ url: String(url), credentials: init.credentials, cookie: init.headers?.Cookie ?? null, key: init.headers?.['X-Api-Key'] ?? null });
    return new Response(JSON.stringify({ version: '2.7.0', results: [] }), { status: 200, headers: { 'content-type': 'application/json', 'set-cookie': 'connect.sid=abc; Path=/' } });
  };
  await probeSeerr('http://seerr.test:5055', spy);
  await loginWithJellyfin('http://seerr.test:5055', 'u', 'p', spy);
  await new SeerrClient({ baseUrl: 'http://seerr.test:5055', cookie: 'abc', fetch: spy }).search('x');
  assert.equal(seen.length, 3);
  assert.ok(seen.every((s) => s.credentials === 'omit'), JSON.stringify(seen));
  assert.equal(seen[2].cookie, 'connect.sid=abc');
  assert.ok(seen.every((s) => s.key === null), 'nie ein API-Schluessel');
});

test('Poster: nur bekannte Groessen und harmlose Dateinamen werden zu einer TMDB-Adresse', () => {
  assert.equal(tmdbImageUrl('w342', 'mockposter0001.jpg'), 'https://image.tmdb.org/t/p/w342/mockposter0001.jpg');
  assert.equal(tmdbImageUrl('w500', 'aB3-_x9Qz.webp'), 'https://image.tmdb.org/t/p/w500/aB3-_x9Qz.webp');
  assert.equal(tmdbImageUrl('w1280', 'trendbackdrop0001.jpg'), 'https://image.tmdb.org/t/p/w1280/trendbackdrop0001.jpg', 'grosse Stufe fuer das Banner der Startseite');
  for (const [size, file] of [['original', 'mockposter0001.jpg'], ['w342', '../secret.jpg'], ['w342', 'a/b.jpg'], ['w342', 'x.jpg'], ['w342', 'mockposter0001.exe'], ['w342', 'mockposter0001.jpg?x=1'], ['w342', undefined], [undefined, 'mockposter0001.jpg'], ['https://evil', 'mockposter0001.jpg']]) {
    assert.equal(tmdbImageUrl(size, file), null, `${size} ${file}`);
  }
});

test('Zugangsdaten werden verschluesselt gespeichert, die Oberflaeche bekommt sie nie', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-seerr-'));
  const safe = { isEncryptionAvailable: () => true, encryptString: (s) => Buffer.from(`ENC(${s})`), decryptString: (b) => b.toString().slice(4, -1) };
  const c = new ConfigStore(dir, safe);
  assert.equal(c.getSeerr(), null);
  assert.equal(c.publicState().seerr, null);
  c.saveServer({ url: 'http://jf', name: 'JF', userId: 'u1', userName: 'Demo', token: 't' }); // Seerr gehoert seit Version 10 zum Profil
  c.saveSeerr({ url: 'http://seerr:5055', userName: 'Demo', jellyfinUserId: 'u1', secret: 'GEHEIME-SITZUNG' });
  assert.deepEqual(c.getSeerr(), { url: 'http://seerr:5055', userName: 'Demo', jellyfinUserId: 'u1', secret: 'GEHEIME-SITZUNG' });
  assert.ok(!fs.readFileSync(path.join(dir, 'config.json'), 'utf8').includes('GEHEIME-SITZUNG'), 'nicht im Klartext auf der Platte');
  assert.deepEqual(c.publicState().seerr, { url: 'http://seerr:5055', userName: 'Demo' }, 'ohne Geheimnis');
  assert.ok(!JSON.stringify(c.publicState()).includes('GEHEIM'));
  assert.deepEqual(new ConfigStore(dir, safe).getSeerr().secret, 'GEHEIME-SITZUNG', 'bleibt nach einem Neustart');
  c.clearSeerr();
  assert.equal(new ConfigStore(dir, safe).getSeerr(), null);
  fs.rmSync(dir, { recursive: true, force: true });
});

// ---------- Probleme melden (Seerr "Issues") ----------

test.beforeEach(() => {
  SEERR.issues.length = 0;
  SEERR.issueForbidden = false;
});

test('Problem melden: Film mit Art und Kommentar, Seerr bekommt seine eigene Medien-Nummer (nicht die TMDB-Nummer)', async () => {
  const c = await cookieClient();
  const r = await c.reportIssue({ mediaType: 'movie', tmdbId: 4242, issueType: 3, message: '  Untertitel fehlen ab Minute 10  ' });
  assert.equal(r.id, 1);
  assert.equal(SEERR.issues.length, 1);
  const sent = SEERR.issues[0];
  assert.equal(sent.issueType, 3);
  assert.equal(sent.message, 'Untertitel fehlen ab Minute 10', 'Kommentar ohne Leerraum am Rand');
  assert.equal(sent.media.id, 42, 'die Medien-Nummer von Seerr, nicht 4242');
  assert.equal('problemSeason' in state.log.find((l) => l.at === 'seerr:issue-body'), false, 'bei Filmen keine Staffel und Folge');
});

test('Problem melden: ohne Kommentar geht der Ersatztext, nie ein leerer Text (Seerr verlangt einen)', async () => {
  const c = await cookieClient();
  await c.reportIssue({ mediaType: 'movie', tmdbId: 4242, issueType: 1, message: '   ', fallbackMessage: 'Problem mit Video (ohne Beschreibung)' });
  assert.equal(SEERR.issues[0].message, 'Problem mit Video (ohne Beschreibung)');
  await c.reportIssue({ mediaType: 'movie', tmdbId: 4242, issueType: 2 });
  assert.equal(SEERR.issues[1].message, '-', 'ganz ohne Text ein Strich statt eines leeren Textes');
});

test('Problem melden: Serien tragen Staffel und Folge (0 = alle), ungueltige Werte werden 0', async () => {
  const c = await cookieClient();
  await c.reportIssue({ mediaType: 'tv', tmdbId: 1399, issueType: 2, message: 'Ton leise', season: 2, episode: 5 });
  assert.equal(SEERR.issues[0].problemSeason, 2);
  assert.equal(SEERR.issues[0].problemEpisode, 5);
  await c.reportIssue({ mediaType: 'tv', tmdbId: 1399, issueType: 4, message: 'x', season: -3, episode: 'abc' });
  assert.equal(SEERR.issues[1].problemSeason, 0);
  assert.equal(SEERR.issues[1].problemEpisode, 0);
});

test('Problem melden: lange Kommentare werden gekuerzt', async () => {
  const c = await cookieClient();
  await c.reportIssue({ mediaType: 'movie', tmdbId: 4242, issueType: 4, message: 'a'.repeat(5000) });
  assert.equal(SEERR.issues[0].message.length, 2000);
});

test('Problem melden: ungueltige Eingaben scheitern, bevor etwas an Seerr geht', async () => {
  const c = await cookieClient();
  state.log.length = 0;
  await assert.rejects(() => c.reportIssue({ mediaType: 'person', tmdbId: 1, issueType: 1 }), /Medientyp/);
  await assert.rejects(() => c.reportIssue({ mediaType: 'movie', tmdbId: 0, issueType: 1 }), /Titel-ID/);
  await assert.rejects(() => c.reportIssue({ mediaType: 'movie', tmdbId: 1.5, issueType: 1 }), /Titel-ID/);
  await assert.rejects(() => c.reportIssue({ mediaType: 'movie', tmdbId: 4242, issueType: 9 }), /Art des Problems/);
  await assert.rejects(() => c.reportIssue({ mediaType: 'movie', tmdbId: 4242, issueType: 0 }), /Art des Problems/);
  assert.equal(state.log.filter((l) => l.at.startsWith('seerr:')).length, 0, 'keine Anfrage an Seerr');
});

test('Problem melden: ein Titel, den Seerr nicht kennt, gibt eine verstaendliche Meldung (Bibliothek synchronisieren)', async () => {
  const c = await cookieClient();
  await assert.rejects(
    () => c.reportIssue({ mediaType: 'movie', tmdbId: 603, issueType: 1, message: 'x' }),
    (e) => e instanceof SeerrError && e.status === 404 && /kennt diesen Titel noch nicht/.test(e.message) && /synchronisiere/i.test(e.message)
  );
  assert.equal(SEERR.issues.length, 0);
});

test('Problem melden: ohne Recht (403) sagt es das Konto-Problem, nicht "Kontingent"; abgelaufene Anmeldung bleibt 401', async () => {
  const c = await cookieClient();
  SEERR.issueForbidden = true;
  await assert.rejects(
    () => c.reportIssue({ mediaType: 'movie', tmdbId: 4242, issueType: 1, message: 'x' }),
    (e) => e.status === 403 && /darf keine Probleme melden/.test(e.message) && !/Kontingent/.test(e.message)
  );
  SEERR.issueForbidden = false;
  SEERR.expired = true;
  await assert.rejects(() => c.reportIssue({ mediaType: 'movie', tmdbId: 4242, issueType: 1, message: 'x' }), (e) => e.status === 401);
});

// Apple 121.5: Seerr gar nicht erreicht (Netz, Frist) traegt einen Code, damit die Seiten den gemeinsamen Satz zeigen (connection-trouble.js).
// Gegenprobe: den Code in SeerrClient.request weglassen: beide Erwartungen scheitern.
test('Seerr ohne Antwort: Code OFFLINE bzw. TIMEOUT, zaehlt als fehlende Verbindung', async () => {
  const Trouble = require('../src/shared/connection-trouble');
  const down = async () => { throw new TypeError('net::ERR_CONNECTION_REFUSED'); };
  await assert.rejects(() => new SeerrClient({ baseUrl: 'http://seerr.test:5055', cookie: 'abc', fetch: down }).search('x'),
    (e) => e instanceof SeerrError && e.code === 'OFFLINE' && Trouble.isConnectionError(e));
  const slow = (_url, init) => new Promise((_r, reject) => init.signal?.addEventListener('abort', () => reject(Object.assign(new Error('abgebrochen'), { name: 'AbortError' }))));
  await assert.rejects(() => new SeerrClient({ baseUrl: 'http://seerr.test:5055', cookie: 'abc', fetch: slow }).request('GET', '/status', { timeout: 30 }),
    (e) => e.code === 'TIMEOUT' && Trouble.isConnectionError(e));
  // Eine Antwort von Seerr (auch 500) ist keine fehlende Verbindung, ein Zwischenrechner ohne Seerr dahinter schon
  const answer = (status) => async () => new Response('{}', { status, headers: { 'content-type': 'application/json' } });
  await assert.rejects(() => new SeerrClient({ baseUrl: 'http://seerr.test:5055', cookie: 'abc', fetch: answer(500) }).search('x'), (e) => !Trouble.isConnectionError(e));
  await assert.rejects(() => new SeerrClient({ baseUrl: 'http://seerr.test:5055', cookie: 'abc', fetch: answer(522) }).search('x'), (e) => Trouble.isConnectionError(e));
});
