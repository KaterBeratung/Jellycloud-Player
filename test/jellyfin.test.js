'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { JellyfinClient, JellyfinError, normalizeServerUrl, candidateUrls, probeServer } = require('../src/main/jellyfin');
const { server, TOKEN, state, items, secondVersionId } = require('../tools/mock-server');
const { buildDeviceProfile, resolvePlayback } = require('../src/main/profile');

let base;
test.before(
  () =>
    new Promise((r) =>
      server.listen(0, '127.0.0.1', () => {
        base = `http://127.0.0.1:${server.address().port}`;
        r();
      })
    )
);
test.after(() => server.close());

test('Server-Adressen werden bereinigt', () => {
  assert.equal(normalizeServerUrl('http://srv:8096/'), 'http://srv:8096');
  assert.equal(normalizeServerUrl('https://example.com/web/index.html'), 'https://example.com');
  assert.equal(normalizeServerUrl('srv.local:8096'), 'http://srv.local:8096');
  assert.equal(normalizeServerUrl('https://example.com/jellyfin/'), 'https://example.com/jellyfin');
  assert.throws(() => normalizeServerUrl('  '), JellyfinError);
  assert.deepEqual(candidateUrls('media.example.com'), ['https://media.example.com', 'http://media.example.com', 'http://media.example.com:8096']);
  assert.deepEqual(candidateUrls('http://a:1'), ['http://a:1']);
});

test('Server wird gefunden, auch ohne Schema', async () => {
  const r = await probeServer(base.replace('http://', ''));
  assert.equal(r.info.ServerName, 'Mock Jellyfin');
  await assert.rejects(() => probeServer('127.0.0.1:1'), /nicht erreichbar|Zeitueberschreitung/);
});

// 115.9 (Apple JellycloudTests/ServerAddressesTests.swift): eine Adresse ohne Schema, deren Server nur http spricht, meldete die abgelehnte
// Verbindung von https statt des eigentlichen Grundes des http-Versuchs
test('Adresspruefung: die Meldung nennt den Grund, der etwas sagt, und jeder Versuch steht im Protokoll', async () => {
  const { probeReason, tracedUrl } = require('../src/main/jellyfin');
  const netError = (code) => Object.assign(new TypeError(`net::${code}`));
  const fake = (url) => Promise.reject(url.startsWith('https:') ? netError('ERR_CONNECTION_REFUSED') : url.includes(':8096') ? netError('ERR_CONNECTION_REFUSED') : netError('ERR_CONNECTION_TIMED_OUT'));
  const lines = [];
  await assert.rejects(
    () => probeServer('nur-http.jellyfin.test', fake, { log: (l) => lines.push(l) }),
    (e) => e.message === 'Server nicht erreichbar: Zeitüberschreitung' && e.code === 'TIMEOUT'
  );
  assert.deepEqual(lines, [
    'Adressprüfung: https://nur-http.jellyfin.test – Verbindung abgelehnt (Code ERR_CONNECTION_REFUSED)',
    'Adressprüfung: http://nur-http.jellyfin.test – Zeitüberschreitung (Code ERR_CONNECTION_TIMED_OUT)',
    'Adressprüfung: http://nur-http.jellyfin.test:8096 – Verbindung abgelehnt (Code ERR_CONNECTION_REFUSED)'
  ]);
  // Gefunden: auch das steht im Protokoll
  const found = [];
  const ok = (url) => (url.startsWith('https:') ? Promise.reject(netError('ERR_CONNECTION_REFUSED')) : Promise.resolve(new Response(JSON.stringify({ Id: 'srv', ServerName: 'Zuhause' }), { status: 200 })));
  const r = await probeServer('gefunden.jellyfin.test', ok, { log: (l) => found.push(l) });
  assert.equal(r.url, 'http://gefunden.jellyfin.test');
  assert.equal(found.at(-1), 'Adressprüfung: Jellyfin unter http://gefunden.jellyfin.test');
  // Rangfolge: Antwort ohne Jellyfin vor Name, Frist und Netz, vor sicherer Verbindung, vor Ablehnung
  const rank = (e) => probeReason(e).rank;
  assert.ok(rank(new JellyfinError('Server antwortet mit 404', { status: 404 })) > rank(netError('ERR_NAME_NOT_RESOLVED')));
  assert.ok(rank(netError('ERR_NAME_NOT_RESOLVED')) > rank(netError('ERR_SSL_PROTOCOL_ERROR')));
  assert.ok(rank(Object.assign(new Error('x'), { name: 'AbortError' })) > rank(netError('ERR_CONNECTION_REFUSED')));
  assert.ok(rank(netError('ERR_INTERNET_DISCONNECTED')) > rank(netError('ERR_CONNECTION_REFUSED')));
  assert.ok(rank(netError('ERR_SSL_PROTOCOL_ERROR')) > rank(netError('ERR_CONNECTION_RESET')));
  // Node-Codes (fetch von Node, Tests) werden ebenso erkannt
  assert.equal(probeReason(Object.assign(new TypeError('fetch failed'), { cause: { code: 'ECONNREFUSED' } })).text, 'Verbindung abgelehnt');
  assert.equal(probeReason(Object.assign(new TypeError('fetch failed'), { cause: { code: 'ENOTFOUND' } })).text, 'Name des Servers unbekannt');
  // Im Protokoll nie Benutzer, Kennwort, Abfrage oder Anker
  assert.equal(tracedUrl('https://ich:geheim@jellyfin.example.org:8920/jellyfin?api_key=abc#x'), 'https://jellyfin.example.org:8920/jellyfin');
});

test('Anmeldung: falsches Passwort -> 401, richtiges -> Token', async () => {
  const c = new JellyfinClient({ baseUrl: base, deviceId: 'dev-test' });
  await assert.rejects(() => c.authenticateByName('demo', 'falsch'), (e) => e.status === 401);
  const a = await c.authenticateByName('demo', 'demo');
  assert.equal(a.token, TOKEN);
  assert.ok(c.authHeader().includes(`Token="${TOKEN}"`) && c.authHeader().includes('DeviceId="dev-test"'));
});

test('Quick Connect: Code, Abfrage, Anmeldung', async () => {
  const c = new JellyfinClient({ baseUrl: base, deviceId: 'dev-test' });
  assert.equal(await c.quickConnectEnabled(), true);
  const qc = await c.quickConnectInitiate();
  assert.equal(qc.Code.length, 6);
  assert.equal((await c.quickConnectCheck(qc.Secret)).Authenticated, false);
  assert.equal((await c.quickConnectCheck(qc.Secret)).Authenticated, true);
  assert.equal((await c.authenticateWithQuickConnect(qc.Secret)).token, TOKEN);
});

async function login(fetch) {
  const c = new JellyfinClient({ baseUrl: base, deviceId: 'dev-test', fetch });
  await c.authenticateByName('demo', 'demo');
  return c;
}

test('Metadaten aktualisieren: POST /Items/{id}/Refresh, ersetzt nur auf Wunsch, 403 fuer Nicht-Administratoren', async () => {
  const c = await login();
  const id = (await c.getItems({ includeItemTypes: 'Movie', recursive: true, limit: 1 })).Items[0].Id;
  state.log.length = 0;
  await c.refreshItem(id);
  let l = state.log.find((x) => x.at === 'Refresh');
  assert.equal(l.itemId, id);
  assert.deepEqual([l.query.metadataRefreshMode, l.query.imageRefreshMode, l.query.replaceAllMetadata, l.query.replaceAllImages], ['FullRefresh', 'FullRefresh', 'false', 'false'], 'ohne Ersetzen: nur Fehlendes ergaenzen');
  await c.refreshItem(id, { replaceAll: true });
  l = state.log.filter((x) => x.at === 'Refresh').at(-1);
  assert.deepEqual([l.query.replaceAllMetadata, l.query.replaceAllImages], ['true', 'true']);
  state.refreshForbidden = true;
  await assert.rejects(() => c.refreshItem(id), (e) => e.status === 403);
  state.refreshForbidden = false;
});

test('Startseite: Neuzugaenge, Weiterschauen und Als Naechstes fragen das Logo mit ab (das Banner zeigt es statt des Titels als Text)', async () => {
  const urls = [];
  const spy = new JellyfinClient({
    baseUrl: base,
    deviceId: 'dev-test',
    token: TOKEN,
    userId: 'a1b2c3d4e5f60718293a4b5c6d7e8f90',
    fetch: (url, init) => {
      urls.push(String(url));
      return fetch(url, init);
    }
  });
  const views = await spy.getViews();
  await spy.getLatest(views.find((v) => v.CollectionType === 'movies').Id, 5);
  await spy.getResume(3);
  await spy.getNextUp(3);
  for (const part of ['/Items/Latest', '/Resume', '/Shows/NextUp']) {
    const u = urls.find((x) => x.includes(part));
    assert.ok(u, `Anfrage ${part} gesendet`);
    assert.ok(/enableImageTypes=[^&]*Logo/.test(decodeURIComponent(u)), `${part}: enableImageTypes enthaelt Logo (${decodeURIComponent(u).match(/enableImageTypes=[^&]*/)?.[0]})`);
  }
});

test('Bibliothek, Detail, Serien, Suche, Weiterschauen', async () => {
  const c = await login();
  const views = await c.getViews();
  assert.deepEqual(views.map((v) => v.CollectionType).sort(), ['movies', 'tvshows']);
  const movies = await c.getItems({ parentId: views.find((v) => v.CollectionType === 'movies').Id, includeItemTypes: 'Movie', recursive: true, limit: 5, sortBy: 'SortName' });
  assert.equal(movies.Items.length, 5);
  assert.ok(movies.TotalRecordCount > 10);
  const detail = await c.getItem(movies.Items[0].Id);
  assert.ok(detail.MediaSources.length && detail.People.length);
  const resume = await c.getResume();
  assert.ok(resume.length >= 2, 'Weiterschauen enthaelt die vorbelegten Titel');
  const series = (await c.getItems({ includeItemTypes: 'Series', recursive: true })).Items;
  const seasons = await c.getSeasons(series[0].Id);
  assert.ok(seasons.length > 0);
  const eps = await c.getEpisodes(series[0].Id, seasons[0].Id);
  assert.ok(eps.length > 0);
  const found = await c.search('aurora');
  assert.ok(found.some((i) => i.Name === 'Aurora Protocol'));
  const nextUp = await c.getNextUp(5);
  assert.ok(nextUp.length > 0);
  assert.ok((await c.getGenres()).includes('Drama'));
});

test('Suche und Genre: ein "+" kommt als "+" an, nicht als Leerzeichen', async () => {
  const asked = [];
  const fetch = async (url) => (asked.push(new URL(url).searchParams), Response.json({ Items: [] }));
  const c = new JellyfinClient({ baseUrl: 'http://srv', token: 't', userId: 'u', deviceId: 'd', fetch });
  await c.search('Romeo + Juliet');
  await c.getItems({ genres: 'LGBTQ+' });
  assert.deepEqual([asked[0].get('searchTerm'), asked[1].get('genres')], ['Romeo + Juliet', 'LGBTQ+']);
});

test('Fehlende Folgen und Staffeln ("Fehlende Episoden anzeigen" im Konto): Staffeln, Folgen, Suche und die Seite einer Person nennen nur, was da ist', async () => {
  const debug = (q) => fetch(`${base}/__debug/${q}`, { method: 'POST' });
  const c = await login();
  const show = (await c.getItems({ includeItemTypes: 'Series', recursive: true })).Items.find((i) => i.Name === 'Harbor Lights');
  await debug('seasons?missing=1');
  try {
    const seasons = await c.getSeasons(show.Id);
    // Staffel 4 steht als "Virtual" da (kein eigener Ordner), ihre Folgen gibt es: die Staffel bleibt
    assert.deepEqual(seasons.map((s) => [s.IndexNumber, s.LocationType ?? null]), [[1, null], [2, null], [3, null], [4, 'Virtual']]);
    assert.deepEqual((await c.getEpisodes(show.Id, seasons[0].Id)).map((e) => e.IndexNumber), [1, 2, 3, 4, 5]);
    assert.ok((await c.getEpisodes(show.Id, seasons[3].Id)).length > 0);
  } finally {
    await debug('seasons');
  }
  const asked = [];
  const spy = new JellyfinClient({
    baseUrl: base,
    deviceId: 'dev-test',
    token: TOKEN,
    userId: 'a1b2c3d4e5f60718293a4b5c6d7e8f90',
    fetch: (url, init) => {
      asked.push(new URL(url).searchParams.get('isMissing'));
      return fetch(url, init);
    }
  });
  await spy.search('harbor');
  await spy.getPersonItems(show.Id);
  assert.deepEqual([...new Set(asked)], ['false'], 'Suche und Person fragen nur nach Vorhandenem');
});

test('Mehrere Fassungen: ab Jellyfin 12 gelten Stelle und Spuren der Fassung, die zuletzt lief; eine Nebenfassung kommt einzeln, ein aelterer Server wird nie zweimal gefragt', async (t) => {
  const debug = (q) => fetch(`${base}/__debug/${q}`, { method: 'POST' });
  t.after(() => debug('reset?all=1'));
  const main = [...items.values()].find((i) => i.Name === 'Iron Meridian').Id;
  const second = secondVersionId(main);
  let broken = false;
  const asked = [];
  const c = await login((url, init) => {
    asked.push(new URL(url).pathname);
    return broken && url.includes(`/Items/${second}`) ? Promise.resolve(new Response('', { status: 500 })) : fetch(url, init);
  });
  /** Welche Fassung vorn steht, ihre Vorgabe fuer Ton und Untertitel, die Stelle in Sekunden, wie viele Fragen es waren. */
  const read = async (id) => {
    asked.length = 0;
    const { MediaSources: [first, ...others], UserData } = await c.getItem(id);
    return [first.Id, first.DefaultAudioStreamIndex, first.DefaultSubtitleStreamIndex, UserData.PlaybackPositionTicks / 1e7, others.length, asked.length];
  };
  const ran = (id, audio, subtitle, sec) => {
    state.tracks.set(id, { audio, subtitle });
    state.progress.set(id, sec * 1e7);
    state.lastPlayed.set(id, new Date().toISOString());
  };
  await debug('variants?on=1');
  ran(main, 2, 3, 600);
  assert.deepEqual(await read(main), [main, 2, 3, 600, 1, 1], 'Jellyfin 10: eine Frage');

  await debug('variants?on=1&jellyfin=12');
  assert.deepEqual(await read(main), [main, 2, 3, 600, 1, 1], 'die Hauptfassung lief: ebenso');
  await new Promise((r) => setTimeout(r, 5));
  ran(second, 1, 4, 1200);
  assert.deepEqual(await read(main), [second, 1, 4, 1200, 1, 2], 'die andere lief: ihre Spuren und ihre Stelle');
  assert.deepEqual((await c.getItem(main)).MediaSources[1].Id, main);
  assert.deepEqual((await c.handoffItem(main)), { positionTicks: 1200e7, playable: true });
  assert.deepEqual(await read(second), [second, 1, 4, 1200, 1, 2], 'nach ihrer Kennung gefragt');
  assert.deepEqual((await c.handoffItem(second)), { positionTicks: 1200e7, playable: true });
  broken = true;
  assert.deepEqual(await read(main), [second, 2, 3, 600, 1, 2], 'scheitert die zweite Frage, bleibt es bei den Angaben des Titels');
  await assert.rejects(() => c.getItem('0'.repeat(32)), (e) => e.status === 404);
});

test('Gesehen / Favorit', async () => {
  const c = await login();
  const id = (await c.getItems({ includeItemTypes: 'Movie', recursive: true, limit: 1, sortBy: 'SortName', sortOrder: 'Descending' })).Items[0].Id;
  await c.setFavorite(id, true);
  assert.equal((await c.getItem(id)).UserData.IsFavorite, true);
  await c.setFavorite(id, false);
  await c.setPlayed(id, true);
  assert.equal((await c.getItem(id)).UserData.Played, true);
  await c.setPlayed(id, false);
  assert.equal((await c.getItem(id)).UserData.Played, false);
});

test('Ohne Token: 401', async () => {
  const c = new JellyfinClient({ baseUrl: base, deviceId: 'd' });
  await assert.rejects(() => c.getViews(), (e) => e.status === 401);
});

test('PlaybackInfo -> Direct Play; mit Bitratenlimit -> Transcode', async () => {
  const c = await login();
  const movie = (await c.getItems({ includeItemTypes: 'Movie', recursive: true, sortBy: 'SortName' })).Items.find((m) => m.Name === 'Aurora Protocol');
  const direct = await c.getPlaybackInfo(movie.Id, { deviceProfile: buildDeviceProfile(), startTicks: 1000 });
  const r = resolvePlayback({ info: direct, base: c.baseUrl, itemId: movie.Id, deviceId: c.deviceId });
  assert.equal(r.method, 'DirectPlay');
  assert.ok(r.url.startsWith(`${base}/Videos/${movie.Id}/stream?`));

  const limited = await c.getPlaybackInfo(movie.Id, { deviceProfile: buildDeviceProfile({ maxBitrate: 8_000_000 }), maxBitrate: 8_000_000 });
  const t = resolvePlayback({ info: limited, base: c.baseUrl, itemId: movie.Id, deviceId: c.deviceId });
  assert.equal(t.method, 'Transcode');
  assert.match(t.url, /master\.m3u8/);
  assert.ok(limited.MediaSources[0].TranscodingUrl.includes('ApiKey='), 'der Testserver haengt das Token an wie Jellyfin');
  assert.ok(!/api_?key=/i.test(t.url) && !t.url.includes(c.token), 'die Adresse fuer mpv enthaelt es nicht');

  const log = await (await fetch(`${base}/__log`)).json();
  const pb = log.filter((l) => l.at === 'PlaybackInfo');
  assert.deepEqual(pb[0].directPlayProfiles, buildDeviceProfile().DirectPlayProfiles);
});

test('Fortschritt melden und Segmente laden', async () => {
  const c = await login();
  const ep = (await c.getItems({ includeItemTypes: 'Episode', recursive: true, limit: 1 })).Items[0];
  const segs = await c.getMediaSegments(ep.Id);
  assert.deepEqual(segs.map((s) => s.Type), ['Recap', 'Intro', 'Outro']);
  await c.reportStart({ ItemId: ep.Id, PositionTicks: 0 });
  await c.reportProgress({ ItemId: ep.Id, PositionTicks: 50_000_000, EventName: 'TimeUpdate' });
  await c.reportStopped({ ItemId: ep.Id, PositionTicks: 90_000_000 });
  const log = await (await fetch(`${base}/__log`)).json();
  const paths = log.map((l) => l.at);
  for (const p of ['/Sessions/Playing', '/Sessions/Playing/Progress', '/Sessions/Playing/Stopped']) assert.ok(paths.includes(p), p);
});

test('Teile und Segmente: kennt der Server sie nicht, gibt es keine; eine Stoerung ist ein Fehler, keine leere Antwort', async () => {
  const client = (fetch) => new JellyfinClient({ baseUrl: 'http://srv.test', token: 't', userId: 'u', deviceId: 'd', fetch });
  const id = 'a1b2c3d4e5f60718293a4b5c6d7e8f90';
  for (const name of ['getAdditionalParts', 'getMediaSegments']) {
    const answering = (status) => client(async () => new Response('', { status }))[name](id);
    for (const status of [404, 405]) assert.deepEqual(await answering(status), [], `${name} ${status}`);
    for (const status of [401, 500, 503]) await assert.rejects(() => answering(status), (e) => e.status === status, `${name} ${status}`);
    await assert.rejects(() => client(() => Promise.reject(new TypeError('fetch failed')))[name](id), (e) => e.code === 'OFFLINE', `${name} ohne Netz`);
  }
});

test('Kollektionen eines Titels: die ersten drei in der Folge des Servers; ein Server ohne die Abfrage hat keine, gefragt wird jedes Mal', async () => {
  await fetch(`${base}/__debug/collections?on=1`, { method: 'POST' });
  const c = await login();
  const named = (name) => [...items.values()].find((i) => i.Name === name).Id;
  assert.deepEqual((await c.getCollections(named('Harbor Lights'))).map((s) => [s.Name, s.Type]), [['Abenteuer auf See', 'BoxSet'], ['Northlight-Klassiker', 'BoxSet']]);
  assert.deepEqual((await c.getCollections(named('Iron Meridian'))).map((s) => s.Name), ['Abenteuer auf See', 'Meridian-Reihe', 'Nachtfahrten']);
  assert.deepEqual(await c.getCollections([...items.values()].find((i) => i.Type === 'Episode').Id), []);
  await fetch(`${base}/__debug/collections?on=0`, { method: 'POST' });

  const urls = [];
  const client = (status) => new JellyfinClient({ baseUrl: 'http://srv.test', token: 't', userId: 'u', deviceId: 'd', fetch: async (url) => (urls.push(String(url)), new Response('', { status })) });
  const id = 'a1b2c3d4e5f60718293a4b5c6d7e8f90';
  const old = client(404);
  assert.deepEqual([await old.getCollections(id), await old.getCollections(id)], [[], []]);
  assert.deepEqual(urls, Array(2).fill(`http://srv.test/Items/${id}/Collections?userId=u&limit=3`));
  for (const status of [400, 401, 500]) await assert.rejects(() => client(status).getCollections(id), (e) => e.status === status);
  await assert.rejects(() => old.getCollections('../Users'), (e) => e.status === 400);
});

test('Abmelden: ein nicht erreichbarer Server haelt das Abmelden nur kurz auf (eigene kurze Zeitgrenze, kein Fehler)', async () => {
  let aborted = false;
  const fetchStub = (_url, init) =>
    new Promise((_resolve, reject) => {
      init.signal.addEventListener('abort', () => {
        aborted = true;
        reject(Object.assign(new Error('abgebrochen'), { name: 'AbortError' }));
      });
    });
  const c = new JellyfinClient({ baseUrl: 'http://127.0.0.1:9', token: 't', deviceId: 'd', fetch: fetchStub });
  assert.ok(c.logoutTimeoutMs > 0 && c.logoutTimeoutMs <= 5000, 'die Zeitgrenze fuer das Abmelden ist kurz (vorher galten 20 s wie bei jeder Anfrage)');
  c.logoutTimeoutMs = 60;
  const t0 = Date.now();
  await c.logout();
  assert.equal(aborted, true, 'die Anfrage wurde wegen der Zeitgrenze abgebrochen');
  assert.ok(Date.now() - t0 < 2000);
});
// Apple 121.1: statt der Schnittstelle antwortet eine Webseite (Anmeldeseite eines WLANs). Das ist fehlende Verbindung, keine leere Antwort: eine
// Aenderung gilt nicht still als gelungen. Gegenprobe: die Pruefung auf text/html in request streichen: request gibt null zurueck, die Erwartung scheitert.
test('Anmeldeseite eines Netzes statt des Servers: Code NOT_JELLYFIN, zaehlt als fehlende Verbindung', async () => {
  const Trouble = require('../src/shared/connection-trouble');
  const page = async () => new Response('<html><body>Bitte anmelden</body></html>', { status: 200, headers: { 'content-type': 'text/html; charset=utf-8' } });
  const c = new JellyfinClient({ baseUrl: 'http://hotel.test', token: 't', userId: 'u', deviceId: 'd', fetch: page });
  await assert.rejects(
    () => c.request('POST', '/Users/u/FavoriteItems/abc'),
    (e) => e instanceof JellyfinError && e.code === 'NOT_JELLYFIN' && Trouble.isConnectionError(e)
  );
});
