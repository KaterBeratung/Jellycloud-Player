'use strict';

// Konto, Profile, Verbindungspruefung und Quick Connect fuer andere Geraete (Plan P8, K3 bis K8): die Faelle der Apple-App
// (JellycloudTests/ProfileLimitAndCheckTests.swift, 3 Tests) und die Regeln der Rueckseite (src/shared/backend.js) gegen einen kleinen Ersatzserver.
const test = require('node:test');
const assert = require('node:assert/strict');
const { createBackend, withDeadline, CHECK_TIMEOUT_MS } = require('../src/shared/backend');
const { ConfigCore, MAX_PROFILES } = require('../src/shared/config-core');

function memoryConfig(initial = null) {
  const store = { text: initial };
  const codec = { encode: (t) => `plain:${Buffer.from(t, 'utf8').toString('base64')}`, decode: (s) => (s.startsWith('plain:') ? Buffer.from(s.slice(6), 'base64').toString('utf8') : null) };
  let n = 0;
  const env = { uuid: () => `dev-${++n}`, hashId: (t) => require('node:crypto').createHash('sha256').update(t).digest('hex').slice(0, 16) };
  const io = { read: () => store.text, write: (t) => (store.text = t) };
  return { config: new ConfigCore(io, codec, env), store };
}

const json = (status, body, extra = {}) => ({ ok: status >= 200 && status < 300, status, headers: { get: (k) => ({ 'content-type': 'application/json', ...extra })[k.toLowerCase()] ?? null }, json: async () => body, text: async () => (typeof body === 'string' ? body : JSON.stringify(body)) });
const text = (status, body) => ({ ok: status >= 200 && status < 300, status, headers: { get: () => 'text/plain' }, json: async () => body, text: async () => body });
const aborted = (signal) => new Promise((_, reject) => signal?.addEventListener('abort', () => reject(Object.assign(new Error('aborted'), { name: 'AbortError' }))));

/**
 * Ersatzserver hinter fetch. Hosts: jf.test (Server "srv"), jf2.test (DERSELBE Server unter anderer Adresse), other.test (ein anderer Server).
 * Tokens gelten auf dem Server, der sie ausgegeben hat; wie Jellyfin meldet er bei jeder Anmeldung die aeltere desselben Kontos mit derselben
 * Geraetekennung ab. Schalter: down (Hosts ohne Netz), hangMe (/Users/Me antwortet nie), qc (Quick Connect), tokens (gueltige Anmeldungen je Server).
 */
function fakeNet() {
  // proxy.test: meldet sich als derselbe Server, ordnet das Token aber einem anderen Benutzer zu (ein falsch eingerichteter Proxy davor)
  // jf.home: Heimadresse von "srv" (LocalAddress wie bei Jellyfin): sie antwortet, also gilt die Verbindung als Heimnetz und die App liest keine Grenzen (Plan P21)
  const servers = { 'jf.test': 'srv', 'jf2.test': 'srv', 'proxy.test': 'srv', 'other.test': 'srv-other', 'jf.home': 'srv' };
  const tokens = { srv: new Set(), 'srv-other': new Set() };
  const logins = new Map(); // Server, Konto und Geraet => gueltiges Token
  let count = 0;
  // seerrDenied: dort gilt keine Sitzung (ein anderes Seerr); seerrForeign: dort meldet die Sitzung ein anderes Konto
  const net = { log: [], down: new Set(), hangMe: false, admin: false, qc: { enabled: true, answer: () => json(200, true) }, seerr: { up: true, session: true }, servers, tokens, seerrDenied: new Set(['seerr.other']), seerrForeign: new Set() };
  net.fetch = async (url, init = {}) => {
    const u = new URL(url);
    const tok = /Token="([^"]+)"/.exec(init.headers?.Authorization ?? '')?.[1] ?? null;
    net.log.push({ method: init.method ?? 'GET', host: u.host, path: u.pathname, query: u.search, token: tok, cookie: init.headers?.Cookie ?? null });
    if (net.down.has(u.hostname)) throw new TypeError('fetch failed');
    if (u.pathname.startsWith('/api/v1/')) {
      if (!net.seerr.up) throw new TypeError('fetch failed');
      if (u.pathname === '/api/v1/status') return json(200, { version: '2.0.0' });
      if (u.pathname === '/api/v1/auth/jellyfin') {
        const b = JSON.parse(init.body);
        return json(200, { id: 7, displayName: `Seerr-${b.username}`, jellyfinUserId: `jf-${b.username}` }, { 'set-cookie': `connect.sid=SID-${b.username}; Path=/` });
      }
      if (u.pathname === '/api/v1/auth/me') {
        const who = /connect\.sid=SID-(\w+)/.exec(init.headers?.Cookie ?? '')?.[1];
        if (net.seerrDenied.has(u.hostname)) return json(403, { message: 'no' });
        if (net.seerrForeign.has(u.hostname) && who) return json(200, { id: 9, displayName: 'Fremd', jellyfinUserId: 'jf-fremd', permissions: 2 });
        return net.seerr.session && who ? json(200, { id: 7, displayName: `Seerr-${who}`, jellyfinUserId: `jf-${who}`, permissions: 32 }) : json(403, { message: 'no' });
      }
      return json(404, {});
    }
    const sid = servers[u.hostname];
    if (u.pathname === '/System/Info/Public') return json(200, { Id: sid, ServerName: sid === 'srv' ? 'Testserver' : 'Fremd', Version: '10.10.3', ...(sid === 'srv' ? { LocalAddress: 'http://jf.home' } : {}) });
    if (u.pathname === '/Users/AuthenticateByName') {
      const b = JSON.parse(init.body);
      const first = `tok-${b.Username}-${sid}`;
      const t = tokens[sid].has(first) ? `${first}-${++count}` : first;
      const device = `${sid}|${b.Username}|${/DeviceId="([^"]*)"/.exec(init.headers.Authorization)[1]}`;
      tokens[sid].delete(logins.get(device));
      tokens[sid].add(t);
      logins.set(device, t);
      return json(200, { AccessToken: t, User: { Id: `u-${b.Username}`, Name: b.Username }, ServerId: sid });
    }
    if (u.pathname === '/QuickConnect/Enabled') return json(200, net.qc.enabled);
    const authed = tok && tokens[sid]?.has(tok);
    if (u.pathname === '/Sessions/Logout') return json(204, null);
    if (u.pathname === '/Sessions/Capabilities/Full') return json(204, null);
    if (u.pathname === '/System/Endpoint') return json(200, { IsInNetwork: true });
    if (!authed) return json(401, { Message: 'Unauthorized' });
    if (u.pathname === '/Users/Me') {
      if (net.hangMe) return aborted(init.signal);
      if (u.hostname === 'proxy.test') return json(200, { Id: 'u-jemand-anderes' });
      return json(200, { Id: /tok-(\w+)-/.exec(tok)[1].replace(/^/, 'u-'), ServerId: sid, Policy: { IsAdministrator: net.admin } });
    }
    if (u.pathname === '/QuickConnect/Authorize') return net.qc.answer(u);
    return json(404, {});
  };
  return net;
}

function make({ checkTimeoutMs, isPlaying } = {}) {
  const mem = memoryConfig();
  const net = fakeNet();
  const backend = createBackend({ config: mem.config, fetch: net.fetch, appVersion: () => '1.2.7', locale: () => 'de-DE', deviceName: 'Test', ...(checkTimeoutMs ? { checkTimeoutMs } : {}), ...(isPlaying ? { isPlaying } : {}) });
  return { backend, mem, net, config: mem.config };
}
const login = (b, user, host = 'jf.test') => b.login({ url: `http://${host}`, username: user, password: 'pw' });
const calls = (net, path) => net.log.filter((l) => l.path === path);

// ---------- Apple: ProfileLimitAndCheckTests ----------

test('Bis drei Profile kommt ein viertes dazu; ab vier keines mehr, ueber alle Server zusammen', async () => {
  const { backend, config } = make();
  assert.equal(MAX_PROFILES, 4);
  for (const u of ['a', 'b', 'c']) await login(backend, u, u === 'b' ? 'other.test' : 'jf.test');
  assert.ok(config.mayAddProfile(config.profileId('http://neu.test', 'x')));
  await login(backend, 'd');
  assert.ok(!config.mayAddProfile(config.profileId('http://neu.test', 'x')));
  assert.ok(!config.mayAddProfile(config.profileId('http://jf.test', 'u-neu')), 'gleicher Server, neuer Benutzer');
});

test('Ein schon gemerktes Profil darf sich immer neu anmelden; Profile ueber dem Limit bleiben, es kommt nur keines dazu', () => {
  const six = Array.from({ length: 6 }, (_, i) => ({ id: `p${i}`, url: `http://s${i % 2}.test`, name: 'S', userId: `u${i}`, userName: `u${i}`, token: 'plain:dA==' }));
  const { config } = memoryConfig(JSON.stringify({ version: 10, deviceId: 'd', activeServerId: 'p0', servers: six, settings: {} }));
  assert.equal(config.data.servers.length, 6, 'nichts geloescht');
  assert.ok(config.mayAddProfile('p5'));
  assert.ok(!config.mayAddProfile('neu'));
  for (const id of ['p3', 'p4', 'p5']) config.removeServer(id);
  assert.ok(config.mayAddProfile('neu'), 'nach dem Entfernen wieder moeglich');
});

test('Verbindungspruefung: schnelle Antwort sofort, haengende Pruefung nach der Frist abgebrochen, ohne Wiederholung', async () => {
  assert.equal(CHECK_TIMEOUT_MS, 30000);
  const start = Date.now();
  assert.equal(await withDeadline(2000, async () => 42), 42);
  assert.ok(Date.now() - start < 500);
  let n = 0;
  let signal = null;
  await assert.rejects(
    () =>
      withDeadline(200, (s) => {
        n++;
        signal = s;
        return new Promise(() => {});
      }),
    (e) => e.code === 'TIMEOUT'
  );
  assert.ok(Date.now() - start < 3000);
  assert.equal(n, 1, 'kein zweiter Versuch');
  assert.ok(signal.aborted, 'die haengende Anfrage wird abgebrochen');
});

// ---------- Verbindungspruefung (K8) ----------

test('Pruefung: Jellyfin /Users/Me und Seerr /status + /auth/me nebeneinander; Administrator kommt mit', async () => {
  const { backend, net } = make();
  assert.deepEqual(await backend.checkConnection(), { profileId: null, jellyfin: { state: 'none' }, seerr: { state: 'none' } }, 'ohne Profil nichts zu pruefen');
  await login(backend, 'anna');
  net.admin = true;
  let r = await backend.checkConnection();
  assert.deepEqual(r.jellyfin, { state: 'connected', isAdmin: true });
  assert.deepEqual(r.seerr, { state: 'none' }, 'ohne Seerr nicht eingerichtet');
  await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  r = await backend.checkConnection();
  assert.deepEqual(r.seerr, { state: 'connected', user: { id: 7, displayName: 'Seerr-anna', permissions: 32 } }, 'mit dem Seerr-Benutzer und seinen Rechten');
  assert.ok(calls(net, '/api/v1/status').length >= 2 && calls(net, '/api/v1/auth/me').length === 2, 'einmal bei der Anmeldung, einmal in der Pruefung');
  // Seerr aus: Jellyfin bleibt verbunden, die Seerr-Sitzung bleibt gespeichert
  net.seerr.up = false;
  r = await backend.checkConnection();
  assert.equal(r.jellyfin.state, 'connected');
  assert.equal(r.seerr.state, 'unreachable');
  assert.ok(backend.publicState().seerr, 'ein Ausfall loescht keine Einrichtung');
  net.seerr.up = true;
  net.seerr.session = false;
  assert.equal((await backend.checkConnection()).seerr.state, 'unauthorized');
});

test('Pruefung bei Netzfehler: "nicht erreichbar", nichts wird geloescht; abgelehnte Anmeldung: "unauthorized", auch dann bleibt alles', async () => {
  const { backend, net, mem } = make();
  await login(backend, 'anna');
  const before = mem.store.text;
  net.down.add('jf.test');
  const r = await backend.checkConnection();
  assert.equal(r.jellyfin.state, 'unreachable');
  assert.equal(mem.store.text, before, 'Konfiguration unveraendert (Anmeldung und Profil bleiben)');
  assert.equal(backend.publicState().loggedIn, true);
  net.down.clear();
  backend.client.token = 'abgelaufen';
  assert.equal((await backend.checkConnection()).jellyfin.state, 'unauthorized');
  assert.equal(mem.store.text, before, 'auch ein 401 loescht nichts (die Oberflaeche zeigt die Anmeldung)');
});

test('Pruefung: haengender Server nach der Frist "nicht erreichbar", eine einzige Anfrage; ein zweiter Anlass bekommt dieselbe Pruefung', async () => {
  const { backend, net } = make({ checkTimeoutMs: 150 });
  await login(backend, 'anna');
  net.hangMe = true;
  const t0 = Date.now();
  const [a, b] = await Promise.all([backend.checkConnection(), backend.checkConnection({ seerr: false })]);
  assert.deepEqual(a.jellyfin, b.jellyfin, 'dieselbe Pruefung');
  assert.ok(!('seerr' in b), 'ohne Seerr: nur Jellyfin (darauf wartet der Start)');
  assert.equal(a.jellyfin.state, 'unreachable');
  assert.ok(Date.now() - t0 < 2000);
  assert.equal(calls(net, '/Users/Me').length, 1, 'keine Doppelanfrage, kein Wiederholen');
});

// ---------- Profile (K6, K7) ----------

test('Profil umbenennen: eigener Name nur auf dem Geraet, leer heisst wieder der Benutzername', async () => {
  const { backend } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  const r = await backend.updateProfile({ id, label: '  Wohnzimmer ', url: 'http://jf.test' });
  assert.equal(r.id, id, 'gleiche Adresse: gleiche Kennung');
  assert.equal(r.state.servers[0].label, 'Wohnzimmer');
  assert.equal((await backend.updateProfile({ id, label: '' })).state.servers[0].label, '');
});

test('Neue Adresse fuer denselben Server: das Profil bleibt angemeldet, Name, Seerr und Reihen ziehen mit, es bleibt aktiv', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  await backend.updateProfile({ id, label: 'Anna' });
  await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  config.setHomeRows({ order: ['latest', 'resume'], hidden: ['nextUp'] }, id);
  // Der Server ist unter der neuen Adresse derselbe; sein Token gilt dort (gleicher Server)
  net.log.length = 0;
  const r = await backend.updateProfile({ id, label: 'Anna', url: 'jf2.test' });
  assert.notEqual(r.id, id, 'die Kennung haengt an der Adresse');
  const s = r.state.servers.find((x) => x.id === r.id);
  assert.equal(s.url, 'https://jf2.test');
  assert.equal(s.label, 'Anna');
  assert.equal(r.state.activeServerId, r.id, 'bleibt aktiv');
  assert.equal(r.state.servers.length, 1, 'kein zweites Profil');
  assert.ok(r.state.seerr, 'Seerr zieht mit');
  assert.deepEqual(config.homeRows(r.id).hidden, ['nextUp'], 'die Reihen der Startseite ziehen mit');
  assert.ok(!calls(net, '/Users/AuthenticateByName').length, 'keine neue Anmeldung');
  assert.equal(backend.client.baseUrl, 'https://jf2.test', 'die Verbindung geht an die neue Adresse');
  assert.equal((await backend.checkConnection()).jellyfin.state, 'connected');
});

test('Neue Adresse eines anderen Servers oder ohne gueltige Anmeldung dort: abgelehnt, nichts aendert sich', async () => {
  const { backend, mem, net } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  const before = mem.store.text;
  await assert.rejects(() => backend.updateProfile({ id, url: 'http://other.test' }), (e) => e.code === 'OTHER_SERVER');
  assert.equal(mem.store.text, before);
  assert.ok(!net.log.some((l) => l.host === 'other.test' && l.token), 'die Anmeldung des Profils geht nie an einen fremden Server (die Kennung verraet ihn vorher)');
  // Derselbe Server laut Kennung, aber das Token gehoert dort einem anderen Benutzer: abgelehnt
  await assert.rejects(() => backend.updateProfile({ id, url: 'http://proxy.test' }), (e) => e.code === 'OTHER_SERVER');
  assert.equal(mem.store.text, before);
  // Nicht erreichbar: der Fehler der Pruefung, das Profil bleibt
  net.down.add('jf2.test');
  await assert.rejects(() => backend.updateProfile({ id, url: 'http://jf2.test' }), (e) => e.code === 'OFFLINE');
  assert.equal(mem.store.text, before);
});

test('Ein altes Profil ohne gemerkte Kennung seines Servers: sie wird unter der bisherigen Adresse erfragt, bevor die Anmeldung an eine neue geht; die Verbindungspruefung traegt sie nach', async () => {
  const { backend, mem, net } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  const raw = JSON.parse(mem.store.text);
  delete raw.servers[0].serverId;
  const { config } = memoryConfig(JSON.stringify(raw));
  const old = createBackend({ config, fetch: net.fetch, appVersion: () => '1', locale: () => 'de' });
  old.activateServer(id);
  await assert.rejects(() => old.updateProfile({ id, url: 'http://other.test' }), (e) => e.code === 'OTHER_SERVER');
  // Antwortet die bisherige gerade nicht, laesst sich nichts vergleichen
  net.down.add('jf.test');
  await assert.rejects(() => old.updateProfile({ id, url: 'http://jf2.test' }), (e) => e.code === 'PRIMARY_DOWN');
  assert.ok(!net.log.some((l) => ['other.test', 'jf2.test'].includes(l.host) && l.token), 'keine der beiden Adressen hat das Token gesehen');
  assert.equal(config.getServer(id).url, 'http://jf.test');
  net.down.clear();
  assert.equal((await old.checkConnection({ seerr: false })).jellyfin.state, 'connected');
  assert.equal(config.getServer(id).serverId, 'srv');
  // Mit gemerkter Kennung geht der Umzug auch, wenn die bisherige Adresse nicht mehr antwortet
  net.down.add('jf.test');
  assert.equal((await old.updateProfile({ id, url: 'http://jf2.test' })).state.servers[0].url, 'http://jf2.test');
});

test('Dasselbe Konto unter der neuen Adresse schon gemerkt: PROFILE_EXISTS statt stillem Zusammenlegen', async () => {
  const { backend } = make();
  await login(backend, 'anna', 'jf2.test');
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  await assert.rejects(() => backend.updateProfile({ id, url: 'http://jf2.test' }), (e) => e.code === 'PROFILE_EXISTS');
  assert.equal(backend.publicState().servers.length, 2);
});

test('Profil entfernen: ein anderes wird mit SEINER Anmeldung am Server abgemeldet, das aktive bleibt; das aktive entfernen heisst abmelden', async () => {
  const { backend, net } = make();
  await login(backend, 'anna');
  const anna = backend.publicState().activeServerId;
  await login(backend, 'bert');
  const bert = backend.publicState().activeServerId;
  net.log.length = 0;
  const s = await backend.removeProfile(anna);
  assert.deepEqual(calls(net, '/Sessions/Logout').map((l) => l.token), ['tok-anna-srv'], 'mit dem Token von anna, nicht dem aktiven');
  assert.deepEqual(s.servers.map((x) => x.id), [bert]);
  assert.equal(s.activeServerId, bert);
  assert.equal(backend.client.userId, 'u-bert', 'die Verbindung des aktiven bleibt');
  const out = await backend.removeProfile(bert);
  assert.equal(out.loggedIn, false);
  assert.deepEqual(out.servers, []);
});

test('Vier Profile und die Anmeldung des aktiven gilt nicht mehr: ein anderes Konto an seinem Server tritt an seine Stelle; sonst bleibt es bei der Grenze', async () => {
  const { backend, net, config } = make({ checkTimeoutMs: 150 });
  const names = () => config.data.servers.map((s) => s.userName);
  const limit = (e) => e.code === 'PROFILE_LIMIT';
  for (const u of ['a', 'b', 'c', 'd']) await login(backend, u);
  await backend.seerrConnect({ url: 'http://seerr.test', username: 'd', password: 'pw' });
  await assert.rejects(() => login(backend, 'e'), limit, 'd ist noch angemeldet');
  net.hangMe = true;
  await assert.rejects(() => login(backend, 'e'), limit, 'ohne Antwort bleibt offen, ob d noch angemeldet ist');
  net.hangMe = false;
  net.tokens.srv.clear();
  await assert.rejects(() => login(backend, 'e', 'other.test'), limit, 'an einem anderen Server ersetzt es niemanden');
  assert.deepEqual([names(), backend.client.userId], [['a', 'b', 'c', 'd'], 'u-d']);
  net.log.length = 0;
  const s = await login(backend, 'e');
  assert.deepEqual([names(), backend.client.userId, s.activeServerId], [['a', 'b', 'c', 'e'], 'u-e', config.getServer().id]);
  assert.equal(s.seerr, null, 'das Seerr von d geht mit');
  assert.deepEqual(calls(net, '/api/v1/auth/logout').map((l) => l.cookie), ['connect.sid=SID-d'], 'seine Sitzung ist dort abgemeldet');
  // Unter der Adresse steht jetzt ein anderer (neu aufgesetzter) Server: dort kann die Anmeldung nicht gelten, und er bekommt sie nicht zu sehen
  await backend.streamingLimits(); // was nach der Anmeldung von e noch lief
  net.servers['jf.test'] = 'srv-other';
  net.log.length = 0;
  await login(backend, 'f');
  assert.deepEqual(names(), ['a', 'b', 'c', 'f']);
  assert.ok(!calls(net, '/Users/Me').some((l) => l.token.startsWith('tok-e-')));
});

// ---------- Quick Connect fuer andere Geraete (K3) ----------

test('Quick Connect bestaetigen: POST /QuickConnect/Authorize mit Code und Benutzer des Profils; der Code steht nirgends sonst', async () => {
  const { backend, net, mem } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  assert.equal(await backend.quickConnectAvailable(id), true);
  assert.equal(await backend.quickConnectAuthorize({ id, code: '428 193' }), true);
  const a = calls(net, '/QuickConnect/Authorize');
  assert.equal(a.length, 1);
  assert.equal(a[0].method, 'POST');
  assert.equal(new URLSearchParams(a[0].query).get('code'), '428193');
  assert.equal(new URLSearchParams(a[0].query).get('userId'), 'u-anna');
  assert.ok(!mem.store.text.includes('428193'), 'nicht in der Konfiguration');
  // Unvollstaendig: gar keine Anfrage
  await assert.rejects(() => backend.quickConnectAuthorize({ id, code: '4281' }), (e) => e.status === 400);
  assert.equal(calls(net, '/QuickConnect/Authorize').length, 1);
});

test('Quick Connect: Antworten des Servers kommen mit Status und Hinweis an (der Text der Antwort geht nicht ueber die IPC-Grenze)', async () => {
  const { backend, net } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  const answer = (status, body) => (net.qc.answer = () => text(status, body));
  answer(404, 'Unable to find request');
  await assert.rejects(() => backend.quickConnectAuthorize({ id, code: '111111' }), (e) => e.status === 404 && !e.code);
  answer(500, 'Request is already authorized');
  await assert.rejects(() => backend.quickConnectAuthorize({ id, code: '111111' }), (e) => e.status === 500 && e.code === 'QC_ALREADY');
  answer(401, 'Quick connect is disabled');
  await assert.rejects(() => backend.quickConnectAuthorize({ id, code: '111111' }), (e) => e.status === 401 && e.code === 'QC_DISABLED');
  answer(401, '');
  await assert.rejects(() => backend.quickConnectAuthorize({ id, code: '111111' }), (e) => e.status === 401 && !e.code);
  net.down.add('jf.test');
  await assert.rejects(() => backend.quickConnectAuthorize({ id, code: '111111' }), (e) => e.status === 0 && e.code === 'OFFLINE');
  await assert.rejects(() => backend.quickConnectAvailable(id), (e) => e.code === 'OFFLINE', 'nicht erreichbar heisst nicht "ausgeschaltet"');
  net.down.clear();
  net.qc.enabled = false;
  assert.equal(await backend.quickConnectAvailable(id), false);
});

test('Quick Connect gilt fuer das Profil der offenen Maske, auch wenn inzwischen ein anderes aktiv ist', async () => {
  const { backend, net } = make();
  await login(backend, 'anna');
  const anna = backend.publicState().activeServerId;
  await login(backend, 'bert');
  net.log.length = 0;
  await backend.quickConnectAuthorize({ id: anna, code: '428193' });
  const [a] = calls(net, '/QuickConnect/Authorize');
  assert.equal(a.token, 'tok-anna-srv');
  assert.equal(new URLSearchParams(a.query).get('userId'), 'u-anna');
  assert.equal(backend.client.userId, 'u-bert', 'das aktive Profil bleibt');
  await assert.rejects(() => backend.quickConnectAuthorize({ id: 'gibtsnicht', code: '428193' }), (e) => e.code === 'NO_PROFILE');
});

// ---------- Zweite Adresse (Plan-Apple-B114 P5; Apple-App 113.8 und 113.9, AppModel.setAlternateAddress / adoptReachableAddress) ----------

/** Eine neue Rueckseite auf dem gespeicherten Stand: wie der naechste Start der App. */
const restart = (mem, net) => createBackend({ config: memoryConfig(mem.store.text).config, fetch: net.fetch, appVersion: () => '1', locale: () => 'de' });

test('Zweite Adresse eintragen: nur derselbe Server, bei dem das Profil angemeldet ist; Fehler sagen warum; leer entfernt sie', async () => {
  const { backend, mem, net, config } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  const before = mem.store.text;
  await assert.rejects(() => backend.profileAlternate({ id: 'gibtsnicht', url: 'http://jf2.test' }), (e) => e.code === 'NO_PROFILE');
  await assert.rejects(() => backend.profileAlternate({ id, url: 'http://JF.test/' }), (e) => e.code === 'SAME_ADDRESS');
  await assert.rejects(() => backend.profileAlternate({ id, url: 'http://other.test' }), (e) => e.code === 'OTHER_SERVER');
  assert.ok(!net.log.some((l) => l.host === 'other.test' && l.token), 'das Token geht nie an einen fremden Server (seine Kennung verraet ihn vorher)');
  await assert.rejects(() => backend.profileAlternate({ id, url: 'http://proxy.test' }), (e) => e.code === 'PROFILE_UNKNOWN');
  net.down.add('jf2.test');
  await assert.rejects(() => backend.profileAlternate({ id, url: 'http://jf2.test' }), (e) => e.code === 'OFFLINE');
  net.down.clear();
  assert.equal(mem.store.text, before, 'nichts geaendert');
  // Ein altes Profil ohne gemerkte Kennung: dann muss auch die erste Adresse gerade antworten
  const raw = JSON.parse(mem.store.text);
  delete raw.servers[0].serverId;
  const old = memoryConfig(JSON.stringify(raw));
  const b2 = createBackend({ config: old.config, fetch: net.fetch, appVersion: () => '1', locale: () => 'de' });
  b2.activateServer(id);
  net.down.add('jf.test');
  await assert.rejects(() => b2.profileAlternate({ id, url: 'http://jf2.test' }), (e) => e.code === 'PRIMARY_DOWN');
  net.down.clear();
  // Derselbe Server: eingetragen, die Kennung des Profils bleibt an der ersten Adresse
  const r = await backend.profileAlternate({ id, url: 'http://jf2.test' });
  assert.equal(r.id, id);
  assert.equal(r.state.servers[0].alternateUrl, 'http://jf2.test');
  assert.equal(config.getServer(id).url, 'http://jf.test');
  assert.ok(backend.hasAlternate());
  assert.equal(backend.client.baseUrl, 'http://jf.test', 'die erste Adresse hat Vorrang');
  // Leer: entfernt
  assert.equal((await backend.profileAlternate({ id, url: '  ' })).state.servers[0].alternateUrl, '');
  assert.ok(!backend.hasAlternate());
});

test('Ausfall der ersten Adresse: die Pruefung wechselt zur zweiten (Kennung vor dem Token), der naechste Start beginnt dort; antwortet die erste wieder, still zurueck', async () => {
  const { backend, mem, net, config } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  await backend.profileAlternate({ id, url: 'http://jf2.test' });
  // Erreichbar unter der ersten: kein Wechsel
  let r = await backend.checkConnection({ seerr: false });
  assert.deepEqual(r.jellyfin, { state: 'connected', isAdmin: false });
  net.down.add('jf.test');
  net.log.length = 0;
  r = await backend.checkConnection({ seerr: false });
  assert.equal(r.jellyfin.state, 'connected');
  assert.equal(r.jellyfin.switched, 'failover');
  assert.equal(r.jellyfin.address, 'http://jf2.test');
  assert.equal(backend.client.baseUrl, 'http://jf2.test');
  assert.equal(backend.publicState().connectedUrl, 'http://jf2.test');
  const there = net.log.filter((l) => l.host === 'jf2.test');
  assert.equal(there[0].path, '/System/Info/Public');
  assert.equal(there[0].token, null, 'erst die oeffentliche Kennung, ohne Token');
  assert.equal(config.getServer(id).lastUrl, 'http://jf2.test');
  assert.equal(config.getServer(id).url, 'http://jf.test', 'das Profil behaelt seine Adresse und Kennung');
  // Naechster Start: beginnt mit der zuletzt erreichbaren
  const next = restart(mem, net);
  next.activateServer(id);
  assert.equal(next.client.baseUrl, 'http://jf2.test');
  // Die erste antwortet wieder: still zurueck
  net.down.clear();
  r = await backend.checkConnection({ seerr: false });
  assert.equal(r.jellyfin.switched, 'return');
  assert.equal(backend.client.baseUrl, 'http://jf.test');
  assert.equal(config.getServer(id).lastUrl, 'http://jf.test');
  r = await backend.checkConnection({ seerr: false });
  assert.ok(!r.jellyfin.switched, 'auf der ersten: nichts zu tun');
  // Beide aus: nicht erreichbar, nichts wechselt, nichts wird geloescht
  net.down.add('jf.test');
  net.down.add('jf2.test');
  r = await backend.checkConnection({ seerr: false });
  assert.equal(r.jellyfin.state, 'unreachable');
  assert.equal(backend.client.baseUrl, 'http://jf.test');
  assert.equal(config.getServer(id).alternateUrl, 'http://jf2.test');
});

test('Ausfall der benutzten Adresse, und die Anmeldung gilt nicht mehr: die andere sagt es (statt "nicht erreichbar"), dort angemeldet bleibt es dasselbe Profil', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  await backend.profileAlternate({ id, url: 'http://jf2.test' });
  net.tokens.srv.clear();
  net.down.add('jf.test');
  const { jellyfin } = await backend.checkConnection({ seerr: false });
  assert.deepEqual(jellyfin, { state: 'unauthorized', switched: 'failover', address: 'http://jf2.test' });
  assert.equal(backend.publicState().connectedUrl, 'http://jf2.test', 'die Anmeldung beginnt mit der Adresse, die antwortet');
  await login(backend, 'anna', 'jf2.test');
  assert.deepEqual(backend.publicState().servers.map((s) => [s.id, s.url, s.alternateUrl]), [[id, 'http://jf.test', 'http://jf2.test']]);
  assert.equal((await backend.checkConnection({ seerr: false })).jellyfin.state, 'connected');
  // Auf dem stillen Rueckweg entscheidet nur eine gueltige Anmeldung: die zweite Adresse traegt die Verbindung ja noch
  net.down.clear();
  const strict = createBackend({ config, fetch: async (url, init) => (/^http:\/\/jf\.test\/Users\/Me/.test(url) ? json(401, {}) : net.fetch(url, init)), appVersion: () => '1', locale: () => 'de' });
  strict.activateServer(id);
  assert.equal(strict.client.baseUrl, 'http://jf2.test');
  assert.deepEqual((await strict.checkConnection({ seerr: false })).jellyfin, { state: 'connected', isAdmin: false });
  assert.equal(strict.client.baseUrl, 'http://jf2.test');
});

test('Zweite Adresse: waehrend einer Wiedergabe kein Wechsel; ein anderer Server dort bekommt das Token nie; eine abgelehnte Anmeldung wechselt nicht', async () => {
  let playing = true;
  const { backend, net } = make({ isPlaying: () => playing });
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  await backend.profileAlternate({ id, url: 'http://jf2.test' });
  net.down.add('jf.test');
  let r = await backend.checkConnection({ seerr: false });
  assert.equal(r.jellyfin.state, 'unreachable');
  assert.equal(backend.client.baseUrl, 'http://jf.test', 'der Stream haengt an der Adresse, mit der er begann');
  playing = false;
  // Unter der zweiten Adresse antwortet inzwischen ein anderer Server
  net.servers['jf2.test'] = 'srv-other';
  net.log.length = 0;
  r = await backend.checkConnection({ seerr: false });
  assert.equal(r.jellyfin.state, 'unreachable');
  assert.ok(!net.log.some((l) => l.host === 'jf2.test' && l.token), 'kein Token an einen fremden Server');
  assert.equal(backend.client.baseUrl, 'http://jf.test');
  // Abgelehnte Anmeldung unter der ersten: das haengt nicht an der Adresse
  net.servers['jf2.test'] = 'srv';
  net.down.clear();
  backend.client.token = 'abgelaufen';
  r = await backend.checkConnection({ seerr: false });
  assert.equal(r.jellyfin.state, 'unauthorized');
  assert.ok(!r.jellyfin.switched);
});

test('Zweite Adresse entfernen, waehrend die Verbindung ueber sie laeuft: zurueck zur ersten; erneute Anmeldung behaelt sie; wird sie zur ersten, gibt es keine zweite mehr', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  let id = backend.publicState().activeServerId;
  await backend.profileAlternate({ id, url: 'http://jf2.test' });
  net.down.add('jf.test');
  await backend.checkConnection({ seerr: false });
  assert.equal(backend.client.baseUrl, 'http://jf2.test');
  net.down.clear();
  await backend.profileAlternate({ id, url: '' });
  assert.equal(backend.client.baseUrl, 'http://jf.test');
  assert.equal(config.getServer(id).lastUrl, '', 'die zuletzt erreichbare geht mit');
  await backend.profileAlternate({ id, url: 'http://jf2.test' });
  await login(backend, 'anna');
  assert.equal(config.getServer(id).alternateUrl, 'http://jf2.test', 'erneute Anmeldung behaelt die zweite Adresse');
  const r = await backend.updateProfile({ id, url: 'http://jf2.test' });
  id = r.id;
  assert.equal(config.getServer(id).url, 'http://jf2.test');
  assert.equal(config.getServer(id).alternateUrl, '', 'die neue erste Adresse ist keine zweite mehr');
});

test('Dasselbe Konto unter zwei Adressen seines Servers: zwei Profile mit eigener Geraetekennung, keines meldet das andere ab', async () => {
  const { backend, mem, net, config } = make();
  const signedIn = async (id) => {
    backend.switchServer(id);
    return (await backend.checkConnection({ seerr: false })).jellyfin.state;
  };
  await login(backend, 'anna');
  const first = config.data.activeServerId;
  await login(backend, 'anna', 'jf2.test');
  const second = config.data.activeServerId;
  assert.notEqual(first, second);
  assert.deepEqual([await signedIn(first), await signedIn(second)], ['connected', 'connected'], 'beide Anmeldungen gelten');
  assert.equal(config.getServer(first).deviceId, config.deviceId, 'das erste behaelt die Kennung des Geraets');
  const own = config.getServer(second).deviceId;
  assert.notEqual(own, config.deviceId);
  // Erneut angemeldet: unter derselben Kennung (der Server ersetzt die alte Anmeldung), auch nach einem Neustart
  await login(backend, 'anna', 'jf2.test');
  assert.equal(config.getServer(second).deviceId, own);
  const next = restart(mem, net);
  next.switchServer(second);
  assert.equal(next.client.deviceId, own);
  // Ein anderes Konto an einer der Adressen nimmt deren Kennung mit
  await login(backend, 'bert');
  assert.equal(config.getServer().deviceId, config.deviceId);
  assert.deepEqual([await signedIn(first), await signedIn(second)], ['connected', 'connected']);
  // Zwei Profile aus der Zeit davor teilen die Kennung: meldet sich eines neu an, bekommt es seine eigene
  const old = JSON.parse(mem.store.text);
  for (const s of old.servers) delete s.deviceId;
  const before = memoryConfig(JSON.stringify(old)).config;
  assert.equal(before.getServer(second).deviceId, before.deviceId);
  assert.notEqual(before.deviceIdForLogin('http://jf2.test'), before.deviceId);
  assert.notEqual(before.deviceIdForLogin('http://neu.test'), before.deviceId);
});

test('Anmeldung unter der zweiten Adresse erneuert das Profil, statt ein zweites anzulegen; ein anderes Konto dort ist ein eigenes', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  const id = config.data.activeServerId;
  await backend.profileAlternate({ id, url: 'http://jf2.test' });
  config.setProfileLabel(id, 'Wohnzimmer');
  net.down.add('jf.test');
  const s = await login(backend, 'anna', 'jf2.test');
  assert.equal(s.activeServerId, id);
  assert.deepEqual(s.servers.map((p) => [p.url, p.alternateUrl, p.label]), [['http://jf.test', 'http://jf2.test', 'Wohnzimmer']]);
  assert.equal(backend.client.baseUrl, 'http://jf2.test');
  assert.equal(config.getServer(id).lastUrl, 'http://jf2.test', 'die naechste Verbindung beginnt dort');
  assert.equal((await login(backend, 'bert', 'jf2.test')).servers.length, 2);
});

test('Abmelden geht an die Adresse, unter der der Server zuletzt antwortete', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  const anna = config.data.activeServerId;
  await backend.profileAlternate({ id: anna, url: 'http://jf2.test' });
  await login(backend, 'bert');
  const bert = config.data.activeServerId;
  backend.switchServer(anna);
  net.down.add('jf.test');
  await backend.checkConnection({ seerr: false });
  backend.switchServer(bert);
  net.log.length = 0;
  await backend.removeProfile(anna);
  assert.deepEqual(calls(net, '/Sessions/Logout').map((l) => l.host), ['jf2.test']);
});

test('Gespeicherte zweite Adresse: nur http(s); die zuletzt erreichbare gilt nur mit zweiter Adresse', () => {
  const base = { id: 'p', url: 'http://jf.test', name: 'S', userId: 'u', userName: 'u', token: 'plain:dA==' };
  const read = (extra) => memoryConfig(JSON.stringify({ version: 10, deviceId: 'd', activeServerId: 'p', servers: [{ ...base, ...extra }], settings: {} })).config.getServer('p');
  assert.equal(read({ alternateUrl: 'javascript:alert(1)' }).alternateUrl, '');
  assert.equal(read({ alternateUrl: 'http://jf2.test', lastUrl: 'http://jf2.test' }).lastUrl, 'http://jf2.test');
  assert.equal(read({ lastUrl: 'http://jf2.test' }).lastUrl, '', 'ohne zweite Adresse keine zuletzt erreichbare');
  assert.equal(read({}).alternateUrl, '', 'aeltere Profile ohne zweite Adresse bleiben lesbar');
  assert.equal(read({ deviceId: 'eigene' }).deviceId, 'eigene');
  assert.equal(read({ deviceId: 7 }).deviceId, 'd', 'eine unlesbare Geraetekennung: die des Geraets');
});

test('Seerr: zweite Adresse nur bei bestaetigter Verbindung und demselben Konto dort; Ausfall wechselt (erst /status ohne Sitzung), zurueck still; erneute Anmeldung behaelt sie', async () => {
  const { backend, mem, net, config } = make();
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  await assert.rejects(() => backend.seerrSetAlternate({ url: 'http://seerr2.test' }), (e) => /nicht verbunden/.test(e.message), 'ohne Seerr nichts');
  await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  await assert.rejects(() => backend.seerrSetAlternate({ url: 'http://SEERR.test/' }), (e) => e.code === 'SEERR_SAME_ADDRESS');
  await assert.rejects(() => backend.seerrSetAlternate({ url: 'http://seerr.other' }), (e) => e.code === 'SEERR_OTHER');
  net.seerrForeign.add('seerr3.test');
  await assert.rejects(() => backend.seerrSetAlternate({ url: 'http://seerr3.test' }), (e) => e.code === 'SEERR_OTHER', 'dort meldet die Sitzung ein anderes Konto');
  // Ohne bestaetigte Verbindung (frischer Start, noch nicht geprueft): nicht moeglich
  const fresh = restart(mem, net);
  fresh.activateServer(id);
  await assert.rejects(() => fresh.seerrSetAlternate({ url: 'http://seerr2.test' }), (e) => e.code === 'SEERR_NOT_CONNECTED');
  let st = await backend.seerrSetAlternate({ url: 'http://seerr2.test' });
  assert.equal(st.seerr.alternateUrl, 'http://seerr2.test');
  assert.ok(backend.hasAlternate());
  // Ausfall: die Pruefung wechselt und prueft dort Anmeldung und Rechte
  net.down.add('seerr.test');
  net.log.length = 0;
  let r = await backend.checkConnection();
  assert.equal(r.seerr.state, 'connected');
  assert.equal(r.seerr.switched, 'failover');
  assert.equal(backend.seerr.baseUrl, 'http://seerr2.test');
  assert.equal(backend.publicState().seerrConnectedUrl, 'http://seerr2.test');
  const there = net.log.filter((l) => l.host === 'seerr2.test');
  assert.equal(there[0].path, '/api/v1/status');
  assert.equal(there[0].cookie, null, 'die Sitzung geht erst nach der Antwort eines Seerr hin');
  assert.equal(config.getSeerr(id).lastUrl, 'http://seerr2.test');
  // Naechster Start beginnt dort
  const next = restart(mem, net);
  next.activateServer(id);
  assert.equal(next.seerr.baseUrl, 'http://seerr2.test');
  // Zurueck, sobald die erste wieder antwortet
  net.down.clear();
  r = await backend.checkConnection();
  assert.equal(r.seerr.switched, 'return');
  assert.equal(backend.seerr.baseUrl, 'http://seerr.test');
  // Ein anderes Konto unter der zweiten Adresse: kein Wechsel
  net.seerrForeign.add('seerr2.test');
  net.down.add('seerr.test');
  r = await backend.checkConnection();
  assert.equal(r.seerr.state, 'unreachable');
  assert.equal(backend.seerr.baseUrl, 'http://seerr.test');
  net.seerrForeign.clear();
  net.down.clear();
  // Erneut anmelden beim selben Seerr behaelt die zweite Adresse (Abweichung von der Apple-App, dort geht sie verloren)
  st = await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  assert.equal(st.seerr.alternateUrl, 'http://seerr2.test');
  // Entfernen, waehrend die Verbindung ueber sie laeuft: zurueck zur ersten
  net.down.add('seerr.test');
  await backend.checkConnection();
  assert.equal(backend.seerr.baseUrl, 'http://seerr2.test');
  net.down.clear();
  st = await backend.seerrSetAlternate({ url: '' });
  assert.equal(st.seerr.alternateUrl, undefined);
  assert.equal(backend.seerr.baseUrl, 'http://seerr.test');
  assert.ok(!backend.hasAlternate());
});

test('Abgelaufene Seerr-Anmeldung: sie erneuert sich dort, wo Seerr gerade antwortet; beide Adressen bleiben', async () => {
  const { backend, mem, net, config } = make();
  // Die Oberflaeche nennt beim erneuten Anmelden immer die erste Adresse
  const signIn = (b) => b.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  const addresses = (c = config) => [c.getSeerr(id).url, c.getSeerr(id).alternateUrl, c.getSeerr(id).lastUrl];
  await login(backend, 'anna');
  const id = backend.publicState().activeServerId;
  await signIn(backend);
  await backend.seerrSetAlternate({ url: 'http://seerr2.test' });
  // Unterwegs: es antwortet nur die zweite, und dort laeuft die Sitzung ab
  net.down.add('seerr.test');
  assert.equal((await backend.checkConnection()).seerr.switched, 'failover');
  net.seerr.session = false;
  assert.equal((await backend.checkConnection()).seerr.state, 'unauthorized');
  net.seerr.session = true;
  net.log.length = 0;
  const st = await signIn(backend);
  assert.deepEqual([st.seerrConnectedUrl, ...addresses()], ['http://seerr2.test', 'http://seerr.test', 'http://seerr2.test', 'http://seerr2.test']);
  assert.equal(st.seerrAddress, 'http://seerr.test', 'vorbelegt bleibt die erste');
  assert.ok(!net.log.some((l) => l.host === 'seerr.test'), 'ohne auf die Adresse zu warten, die nicht antwortet');
  assert.equal((await backend.checkConnection()).seerr.state, 'connected');
  // Ohne Sitzung neu gestartet (sie war fremd oder laesst sich nicht mehr lesen): ebenso
  config.dropSeerrSession(id);
  const stored = memoryConfig(mem.store.text).config;
  const next = createBackend({ config: stored, fetch: net.fetch, appVersion: () => '1', locale: () => 'de' });
  next.activateServer(id);
  assert.equal(next.seerr, null);
  await signIn(next);
  assert.equal(next.seerr.baseUrl, 'http://seerr2.test');
  // Wieder daheim, bevor eine Pruefung es gemerkt hat: die zuletzt benutzte antwortet nicht, also die andere
  net.down.clear();
  net.down.add('seerr2.test');
  await signIn(next);
  assert.deepEqual([next.seerr.baseUrl, ...addresses(stored)], ['http://seerr.test', 'http://seerr.test', 'http://seerr2.test', 'http://seerr.test']);
  // Unterwegs, und die Sitzung lief ab, bevor eine Pruefung den Ausfall bemerkt hat: auch dann sagt es die andere Adresse
  net.down.clear();
  net.down.add('seerr.test');
  net.seerr.session = false;
  const { seerr } = await next.checkConnection();
  assert.deepEqual([seerr.state, seerr.switched, next.seerr.baseUrl], ['unauthorized', 'failover', 'http://seerr2.test']);
  net.seerr.session = true;
  await signIn(next);
  assert.deepEqual([next.seerr.baseUrl, ...addresses(stored)], ['http://seerr2.test', 'http://seerr.test', 'http://seerr2.test', 'http://seerr2.test']);
  // Ein anderes Seerr ist ein neuer Eintrag
  net.down.clear();
  assert.equal((await next.seerrConnect({ url: 'http://seerr-neu.test', username: 'anna', password: 'pw' })).seerr.alternateUrl, undefined);
});
