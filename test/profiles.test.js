'use strict';

// Konto, Profile, Verbindungspruefung und Quick Connect fuer andere Geraete (Plan P8, K3 bis K8): die Faelle der Apple-App
// (JellycloudTests/ProfileLimitAndCheckTests.swift, 3 Tests) und die Regeln der Rueckseite (src/shared/backend.js) gegen einen kleinen Ersatzserver.
const test = require('node:test');
const assert = require('node:assert/strict');
const { createBackend, withDeadline } = require('../src/shared/backend');
const { ConfigCore, MAX_PROFILES } = require('../src/shared/config-core');
const { memoryIo } = require('../src/shared/notifications');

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
 * Geraetekennung ab. Schalter: down (Hosts ohne Netz), silent (Hosts, die nie antworten), asleep (Host => Versprechen: er antwortet erst danach; hanging zaehlt, was
 * solange an ihm haengt), hold (Pfad => Versprechen, auf das die Antwort wartet),
 * redirect (Host unter http => Ziel, mit 301), cookieFollows (die Kopfzeile Cookie geht dabei mit), gate (Hosts, vor denen ein Zugang jede Anfrage mit 401 und
 * einer Webseite ablehnt), hangMe (/Users/Me antwortet nie), qc (Quick Connect), tokens (gueltige Anmeldungen je Server).
 */
function fakeNet() {
  // proxy.test: meldet sich als derselbe Server, ordnet das Token aber einem anderen Benutzer zu (ein falsch eingerichteter Proxy davor)
  // jf.home: Heimadresse von "srv" (LocalAddress wie bei Jellyfin): sie antwortet, also gilt die Verbindung als Heimnetz und die App liest keine Grenzen (Plan P21)
  const servers = { 'jf.test': 'srv', 'jf2.test': 'srv', 'proxy.test': 'srv', 'other.test': 'srv-other', 'jf.home': 'srv' };
  const tokens = { srv: new Set(), 'srv-other': new Set() };
  const logins = new Map(); // Server, Konto und Geraet => gueltiges Token
  let count = 0;
  // seerrDenied: dort gilt keine Sitzung (ein anderes Seerr); seerrForeign: dort meldet die Sitzung ein anderes Konto; seerrIds: dort hat es eine andere Nummer
  const net = { log: [], down: new Set(), silent: new Set(), asleep: new Map(), hanging: 0, hold: new Map(), redirect: new Map(), cookieFollows: false, gate: new Set(), hangMe: false, admin: false, qc: { enabled: true, answer: () => json(200, true) }, seerr: { up: true, session: true }, servers, tokens, seerrDenied: new Set(['seerr.other']), seerrForeign: new Set(), seerrIds: new Map() };
  net.fetch = async (url, init = {}) => {
    const u = new URL(url);
    const tok = /Token="([^"]+)"/.exec(init.headers?.Authorization ?? '')?.[1] ?? null;
    net.log.push({ method: init.method ?? 'GET', host: u.host, path: u.pathname, query: u.search, token: tok, cookie: init.headers?.Cookie ?? null });
    if (net.down.has(u.hostname)) throw new TypeError('fetch failed');
    if (net.silent.has(u.hostname)) return aborted(init.signal);
    if (net.asleep.has(u.hostname)) {
      net.hanging++;
      await Promise.race([net.asleep.get(u.hostname), aborted(init.signal)]).finally(() => net.hanging--);
      if (net.down.has(u.hostname)) throw new TypeError('fetch failed');
    }
    if (net.gate.has(u.hostname)) return json(401, '<html>Anmelden</html>', { 'content-type': 'text/html' });
    if (u.protocol === 'http:' && net.redirect.has(u.hostname)) {
      // Wie Chromium: mit redirect "manual" kommt die 301 selbst an, sonst folgt der Abruf, und aus POST wird GET. Die Kopfzeile Cookie bleibt dabei zurueck, auch
      // zwischen http und https desselben Namens (mit Electron gemessen; Authorization geht mit). Zu einem anderen Rechner folgt er nie (src/main/net-fetch.js)
      const to = `${net.redirect.get(u.hostname)}${u.pathname}${u.search}`;
      if (init.redirect === 'manual') return json(301, null, { location: to });
      if (new URL(to).hostname !== u.hostname) return json(301, null);
      const { Cookie, ...others } = init.headers ?? {};
      const followed = { ...init, headers: net.cookieFollows ? init.headers : others };
      return net.fetch(to, init.method === 'POST' ? { ...followed, method: 'GET', body: undefined } : followed);
    }
    await net.hold.get(u.pathname);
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
        return net.seerr.session && who ? json(200, { id: net.seerrIds.get(u.host) ?? 7, displayName: `Seerr-${who}`, jellyfinUserId: `jf-${who}`, permissions: 32 }) : json(403, { message: 'no' });
      }
      return json(404, {});
    }
    const sid = servers[u.hostname];
    if (u.pathname === '/System/Info/Public') return json(200, { Id: sid, ServerName: sid === 'srv' ? 'Testserver' : 'Fremd', Version: '10.10.3', ...(sid === 'srv' ? { LocalAddress: 'http://jf.home' } : {}) });
    if (u.pathname === '/QuickConnect/Initiate') return json(200, { Secret: 'geheim', Code: '123456' });
    if (u.pathname === '/QuickConnect/Connect') return json(200, { Authenticated: true });
    if (u.pathname === '/Users/AuthenticateByName' || u.pathname === '/Users/AuthenticateWithQuickConnect') {
      if (init.method !== 'POST') return json(405, null);
      const b = { Username: 'gast', ...JSON.parse(init.body) };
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

/** lateAnswerMs: so lange haelt eine offene Anfrage an die erste Adresse auch die Reihe der Tests auf; 30 s waeren zu viel. */
function make({ checkTimeoutMs, lateAnswerMs = 3000, isPlaying, notifyIo, onLeaving } = {}) {
  const mem = memoryConfig();
  const net = fakeNet();
  const backend = createBackend({ config: mem.config, fetch: net.fetch, appVersion: () => '1.2.7', locale: () => 'de-DE', deviceName: 'Test', lateAnswerMs, ...(checkTimeoutMs ? { checkTimeoutMs } : {}), ...(isPlaying ? { isPlaying } : {}), notifyIo, onLeaving });
  return { backend, mem, net, config: mem.config };
}
const login = (b, user, host = 'jf.test') => b.login({ url: `http://${host}`, username: user, password: 'pw' });
const calls = (net, path) => net.log.filter((l) => l.path === path);
/** Haelt die Antworten auf einen Pfad an, bis die Rueckgabe gerufen wird. */
const hold = (net, path) => {
  let release;
  net.hold.set(path, new Promise((r) => (release = r)));
  return () => {
    net.hold.delete(path);
    release();
  };
};
/** Diese Hosts schlafen, bis die Rueckgabe gerufen wird; dann beantworten sie auch, was solange bei ihnen haengt. */
const sleep = (net, ...hosts) => {
  let wake;
  const awake = new Promise((r) => (wake = r));
  for (const h of hosts) net.asleep.set(h, awake);
  return () => {
    for (const h of hosts) net.asleep.delete(h);
    wake();
  };
};
const pause = (ms) => new Promise((r) => setTimeout(r, ms));
/** Wartet, bis eine Anfrage an den Pfad eingegangen ist. */
const asked = async (net, path) => {
  while (!calls(net, path).length) await new Promise((r) => setTimeout(r, 2));
};
const addresses = (config) => config.data.servers.map((s) => [s.url, s.alternateUrl ?? '']);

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

test('Dasselbe Konto unter der neuen Adresse schon gemerkt (zwei Profile aus der Zeit bis 1.2.128): PROFILE_EXISTS statt stillem Zusammenlegen', async () => {
  const { backend, net, config } = await doubles();
  const id = config.data.activeServerId;
  await assert.rejects(() => backend.updateProfile({ id, url: 'http://jf2.test' }), (e) => e.code === 'PROFILE_EXISTS');
  assert.deepEqual(addresses(config), [['http://jf2.test', ''], ['http://jf.test', '']]);
  // Leitet die Adresse des einen auf die des anderen um, geht nur die Verbindung dorthin
  net.redirect.set('jf.test', 'http://jf2.test');
  assert.equal((await backend.checkConnection({ seerr: false })).jellyfin.state, 'connected');
  assert.equal(await backend.settleConnection('jellyfin'), null);
  assert.equal(backend.client.baseUrl, 'http://jf2.test');
  assert.deepEqual(addresses(config), [['http://jf2.test', ''], ['http://jf.test', '']]);
});

test('Abmelden und Entfernen warten, bis endet, was noch an der Anmeldung haengt; ein Fehler dort haelt sie nicht auf', async () => {
  const seen = [];
  const { backend, net } = make({
    onLeaving: async (client) => {
      await new Promise((r) => setTimeout(r, 10));
      seen.push([client.token, calls(net, '/Sessions/Logout').length]);
      throw new Error('der Fernseher antwortet nicht');
    }
  });
  await login(backend, 'anna');
  const anna = backend.publicState().activeServerId;
  await login(backend, 'bert');
  await backend.removeProfile(anna);
  await backend.logout();
  assert.deepEqual(seen, [['tok-anna-srv', 0], ['tok-bert-srv', 1]], 'jedes mit seiner eigenen, solange sie noch gilt');
  assert.equal(calls(net, '/Sessions/Logout').length, 2);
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
const restart = (mem, net, more = {}) => createBackend({ config: memoryConfig(mem.store.text).config, fetch: net.fetch, appVersion: () => '1', locale: () => 'de', ...more });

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
  // Die erste antwortet wieder: still zurueck, erst nach der Pruefung
  net.down.clear();
  r = await backend.checkConnection({ seerr: false });
  assert.deepEqual([r.jellyfin.state, r.jellyfin.switched, backend.client.baseUrl], ['connected', undefined, 'http://jf2.test']);
  const back = await backend.settleConnection('jellyfin');
  assert.deepEqual([back.profileId, back.switched, back.state.connectedUrl], [id, 'return', 'http://jf.test']);
  assert.equal(backend.client.baseUrl, 'http://jf.test');
  assert.equal(config.getServer(id).lastUrl, 'http://jf.test');
  r = await backend.checkConnection({ seerr: false });
  assert.ok(!r.jellyfin.switched && (await backend.settleConnection('jellyfin')) === null, 'auf der ersten: nichts zu tun');
  // Beide aus: nicht erreichbar, nichts wechselt, nichts wird geloescht
  net.down.add('jf.test');
  net.down.add('jf2.test');
  r = await backend.checkConnection({ seerr: false });
  assert.equal(r.jellyfin.state, 'unreachable');
  assert.equal(backend.client.baseUrl, 'http://jf.test');
  assert.equal(config.getServer(id).alternateUrl, 'http://jf2.test');
});

test('Unterwegs, die Adresse daheim schweigt: "verbunden" sofort, statt vier Sekunden auf sie zu warten, bei Jellyfin und Seerr', async () => {
  const { backend, net } = make({ checkTimeoutMs: 1500 });
  await login(backend, 'anna');
  await backend.profileAlternate({ id: backend.publicState().activeServerId, url: 'http://jf2.test' });
  await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  await backend.seerrSetAlternate({ url: 'http://seerr2.test' });
  for (const host of ['jf.test', 'seerr.test']) net.down.add(host);
  let r = await backend.checkConnection();
  assert.deepEqual([r.jellyfin.switched, r.seerr.switched], ['failover', 'failover']);
  net.down.clear();
  for (const host of ['jf.test', 'seerr.test']) net.silent.add(host);
  const t0 = Date.now();
  r = await backend.checkConnection();
  const took = Date.now() - t0;
  assert.deepEqual([r.jellyfin.state, r.seerr.state], ['connected', 'connected']);
  assert.ok(took < 700, `${took} ms`);
  assert.deepEqual(await Promise.all([backend.settleConnection('jellyfin'), backend.settleConnection('seerr')]), [null, null], 'sie schweigt weiter: es bleibt bei der zweiten');
  assert.deepEqual([backend.client.baseUrl, backend.seerr.baseUrl], ['http://jf2.test', 'http://seerr2.test']);
  // Der Rueckweg geschieht, waehrend eine Pruefung noch auf die bisherige Adresse wartet: ihr Ergebnis gilt der neuen
  net.silent.clear();
  net.silent.add('jf2.test');
  net.silent.add('seerr2.test');
  const running = backend.checkConnection();
  assert.deepEqual((await Promise.all([backend.settleConnection('jellyfin'), backend.settleConnection('seerr')])).map((x) => x.switched), ['return', 'return']);
  r = await running;
  assert.deepEqual([r.jellyfin.state, r.seerr.state], ['connected', 'connected']);
  assert.deepEqual([backend.client.baseUrl, backend.seerr.baseUrl], ['http://jf.test', 'http://seerr.test']);
});

// ---------- Eine Frist je Adresse, spaete Antwort der ersten ----------

/** Anna mit Seerr; second: beide mit zweiter Adresse. Frist 80 ms. */
async function signedIn(second, more = {}) {
  const m = make({ checkTimeoutMs: 80, lateAnswerMs: 600, ...more });
  await login(m.backend, 'anna');
  const id = m.config.data.activeServerId;
  await m.backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  if (second) {
    await m.backend.profileAlternate({ id, url: 'http://jf2.test' });
    await m.backend.seerrSetAlternate({ url: 'http://seerr2.test' });
  }
  await m.backend.streamingLimits(); // was nach der Anmeldung noch laeuft
  m.net.log.length = 0;
  return { ...m, id };
}
const FIRST = ['jf.test', 'seerr.test'];
const states = (r) => [r.jellyfin.state, r.seerr.state];
const used = (b) => [b.client.baseUrl, b.seerr.baseUrl];
/** Wartet bei beiden Diensten auf die spaete Antwort. */
const late = (b) => Promise.all(['jellyfin', 'seerr'].map((s) => b.settleConnection(s, true)));

test('Eine Adresse, der Server braucht laenger als die Frist: "keine Antwort", aber die Anfrage bleibt offen; der Takt haengt sich an sie, und ihre Antwort zaehlt', async () => {
  const { backend, net } = await signedIn(false);
  let wake = sleep(net, ...FIRST);
  assert.deepEqual(states(await backend.checkConnection()), ['unreachable', 'unreachable']);
  const waiting = late(backend);
  assert.deepEqual(states(await backend.checkConnection({ attach: true })), ['unreachable', 'unreachable'], 'sie schweigt noch');
  assert.deepEqual([calls(net, '/Users/Me').length, calls(net, '/api/v1/status').length, net.hanging], [1, 1, 2], 'je Dienst eine einzige Anfrage');
  wake();
  const [jellyfin, seerr] = await waiting;
  assert.deepEqual(jellyfin.jellyfin, { state: 'connected', isAdmin: false });
  assert.deepEqual([seerr.seerr.state, seerr.seerr.user.id], ['connected', 7]);
  assert.ok(!jellyfin.switched && !seerr.switched, 'die App ist schon an dieser Adresse');
  assert.deepEqual(await late(backend), [null, null], 'nichts mehr offen');
  // Antwortet er, waehrend der Takt fragt, hat es schon dessen Pruefung
  wake = sleep(net, ...FIRST);
  net.log.length = 0;
  await backend.checkConnection();
  const beat = backend.checkConnection({ attach: true });
  await pause(20);
  wake();
  assert.deepEqual(states(await beat), ['connected', 'connected']);
  assert.deepEqual([calls(net, '/Users/Me').length, calls(net, '/api/v1/status').length], [1, 1]);
});

test('Spaete Antwort auf dem Hinweg: nach dem Wechsel zur zweiten Adresse geht es mit ihr still zurueck zur ersten, ohne dort noch einmal zu fragen', async () => {
  const { backend, net, config, id } = await signedIn(true);
  const wake = sleep(net, ...FIRST);
  const r = await backend.checkConnection();
  assert.deepEqual([r.jellyfin.switched, r.seerr.switched], ['failover', 'failover']);
  assert.deepEqual(used(backend), ['http://jf2.test', 'http://seerr2.test']);
  const waiting = late(backend);
  net.log.length = 0;
  wake();
  assert.deepEqual((await waiting).map((x) => x.switched), ['return', 'return']);
  assert.deepEqual(used(backend), ['http://jf.test', 'http://seerr.test']);
  assert.deepEqual([config.getServer(id).lastUrl, config.getSeerr().lastUrl], ['http://jf.test', 'http://seerr.test'], 'dort beginnt auch der naechste Start');
  assert.deepEqual(net.log.filter((l) => l.host === 'jf.test' && l.path === '/Users/Me'), [], 'ihre Antwort genuegt');
});

test('Wechselt die App nach einem Ausfall die Adresse, endet das Warten an der bisherigen: eine Frage sofort mit MOVED, eine Aenderung wartet weiter, und die Pruefung auch', async () => {
  const { backend, net } = await signedIn(true);
  const wake = sleep(net, 'jf.test');
  const { client } = backend;
  const asking = [client.getViews(), client.getPlaybackInfo('film', {})].map((x) => x.then(() => 'ok', (e) => e.code));
  let changed = false;
  const change = client.setPlayed('film', true).catch(() => {}).then(() => (changed = true));
  assert.equal((await backend.checkConnection({ seerr: false })).jellyfin.switched, 'failover');
  assert.deepEqual(await Promise.all(asking), ['MOVED', 'MOVED']);
  await pause(5);
  assert.deepEqual([changed, net.hanging], [false, 2], 'es haengen noch: die Aenderung (sie kann angekommen sein) und /Users/Me der Pruefung');
  const answer = backend.settleConnection('jellyfin', true);
  wake();
  assert.equal((await answer).switched, 'return');
  await change;
});

test('Spaete Antwort auf dem Rueckweg: die App begann bei der zweiten, die erste wacht erst auf, waehrend sie nachsieht', async () => {
  const { backend, net } = await signedIn(true);
  for (const h of FIRST) net.down.add(h);
  await backend.checkConnection();
  net.down.clear();
  const wake = sleep(net, ...FIRST);
  assert.deepEqual(states(await backend.checkConnection()), ['connected', 'connected']);
  assert.deepEqual(await Promise.all(['jellyfin', 'seerr'].map((s) => backend.settleConnection(s))), [null, null]);
  const waiting = late(backend);
  wake();
  assert.deepEqual((await waiting).map((x) => [x.switched, (x.jellyfin ?? x.seerr).state]), [['return', 'connected'], ['return', 'connected']]);
  assert.deepEqual(used(backend), ['http://jf.test', 'http://seerr.test']);
});

test('Ein neuer Anlass wartet nicht auf die offene Anfrage: er fragt selbst und loest sie ab, auch die, an der gerade der Takt haengt', async () => {
  const { backend, net } = await signedIn(false);
  net.asleep.set('jf.test', new Promise(() => {})); // ein Netz, das es nicht mehr gibt: von dort kommt nie etwas
  net.asleep.set('seerr.test', new Promise(() => {}));
  await backend.checkConnection();
  const waiting = late(backend);
  const beat = backend.checkConnection({ attach: true });
  net.asleep.clear();
  const t0 = Date.now();
  assert.deepEqual(states(await backend.checkConnection()), ['connected', 'connected']);
  assert.ok(Date.now() - t0 < 60, 'sofort, nicht erst nach der Frist');
  assert.equal(net.hanging, 0, 'die abgeloesten Anfragen sind abgebrochen');
  assert.deepEqual(states(await beat), ['connected', 'connected'], 'der Takt bekommt die neue Antwort');
  assert.deepEqual((await waiting).filter((x) => x?.switched), []);
});

test('Spaete Antwort: waehrend der Wiedergabe kein Rueckweg (danach schon), nach einem Profilwechsel keiner, und ein Fehler oder ein anderer Server zaehlen nicht', async () => {
  let playing = false;
  const { backend, net } = await signedIn(true, { isPlaying: () => playing });
  const failover = async () => {
    const wake = sleep(net, 'jf.test');
    assert.equal((await backend.checkConnection({ seerr: false })).jellyfin.switched, 'failover');
    return [wake, backend.settleConnection('jellyfin', true)];
  };
  let [wake, waiting] = await failover();
  playing = true;
  wake();
  assert.equal(await waiting, null);
  assert.equal(backend.client.baseUrl, 'http://jf2.test', 'der Stream haengt an der Adresse, mit der er begann');
  playing = false;
  assert.equal((await backend.settleConnection('jellyfin')).switched, 'return', 'nach der Wiedergabe sieht ein neuer Anlass nach');
  // Ein anderer Server unter der ersten Adresse, dann ein Fehler
  for (const [change, undo] of [[() => (net.servers['jf.test'] = 'srv-other'), () => (net.servers['jf.test'] = 'srv')], [() => net.down.add('jf.test'), () => net.down.clear()]]) {
    [wake, waiting] = await failover();
    change();
    wake();
    assert.equal(await waiting, null);
    assert.equal(backend.client.baseUrl, 'http://jf2.test');
    undo();
    await backend.settleConnection('jellyfin');
  }
  // Mit nur einer Adresse ebenso
  const one = await signedIn(false);
  wake = sleep(one.net, 'jf.test');
  await one.backend.checkConnection({ seerr: false });
  waiting = one.backend.settleConnection('jellyfin', true);
  one.net.servers['jf.test'] = 'srv-other';
  wake();
  assert.equal(await waiting, null);
  [wake, waiting] = await failover();
  await login(backend, 'bert', 'other.test');
  wake();
  assert.equal(await waiting, null);
  assert.equal(backend.client.baseUrl, 'http://other.test');
});

test('Spaete Antwort von Seerr mit einem fremden Konto zaehlt nicht: Adresse, Sitzung und Benutzer bleiben, mit zwei Adressen und mit einer', async () => {
  for (const second of [true, false]) {
    const { backend, net } = await signedIn(second);
    await backend.seerrCheck();
    const before = [backend.seerrUser.id, second ? 'http://seerr2.test' : 'http://seerr.test', 'SID-anna'];
    const wake = sleep(net, 'seerr.test');
    assert.equal((await backend.seerrCheck()).seerr.state, second ? 'connected' : 'unreachable');
    const waiting = backend.settleConnection('seerr', true);
    net.seerrForeign.add('seerr.test');
    wake();
    assert.equal(await waiting, null);
    assert.deepEqual([backend.seerrUser?.id, backend.seerr?.baseUrl, backend.seerr?.cookie], before);
  }
});

test('Die Sitzung von Seerr geht erst hinaus, wenn unter der Adresse ein Seerr geantwortet hat', async () => {
  const { backend, net } = await signedIn(false);
  assert.equal((await backend.seerrCheck()).seerr.state, 'connected');
  assert.deepEqual(net.log.filter((l) => l.host === 'seerr.test').map((l) => [l.path, l.cookie]), [['/api/v1/status', null], ['/api/v1/auth/me', 'connect.sid=SID-anna']]);
});

test('Seerr wird getrennt, waehrend die Pruefung auf es wartet: ihr Ergebnis gilt dem neuen Stand, nicht der alten Sitzung', async () => {
  const { backend, net } = await signedIn(false);
  sleep(net, 'seerr.test');
  const running = backend.seerrCheck();
  const waiting = backend.settleConnection('seerr', true);
  await backend.seerrDisconnect();
  assert.equal((await running).seerr.state, 'none');
  assert.equal(await waiting, null);
});

test('Die Frist gilt fuer alle Fragen an eine Adresse zusammen; schweigen beide Adressen, dauert die Pruefung zwei', async () => {
  const { backend, net } = await signedIn(false);
  // Jede einzelne Antwort bliebe unter der Frist: Kennung nach der Ablehnung, Anmeldung nach dem Stand
  net.tokens.srv.clear();
  net.hold = { get: (path) => pause({ '/Users/Me': 50, '/System/Info/Public': 50, '/api/v1/status': 50, '/api/v1/auth/me': 50 }[path] ?? 0) };
  let t0 = Date.now();
  assert.deepEqual(states(await backend.checkConnection()), ['unreachable', 'unreachable']);
  assert.ok(Date.now() - t0 < 140, `${Date.now() - t0} ms`);
  const two = await signedIn(true);
  for (const h of [...FIRST, 'jf2.test', 'seerr2.test']) two.net.silent.add(h);
  t0 = Date.now();
  assert.deepEqual(states(await two.backend.checkConnection()), ['unreachable', 'unreachable']);
  const took = Date.now() - t0;
  assert.ok(took >= 155 && took < 300, `${took} ms`);
});

test('Antwortete unter der Adresse ein anderer Server oder ein Zugang davor, weist sich der Server beim naechsten Mal zuerst aus; das Token bekommt nur der eigene', async () => {
  for (const [strange, own] of [
    [(net) => (net.servers['jf.test'] = 'srv-other'), (net) => (net.servers['jf.test'] = 'srv')],
    [(net) => net.gate.add('jf.test'), (net) => net.gate.clear()]
  ]) {
    const { backend, net } = await signedIn(false);
    strange(net);
    assert.equal((await backend.checkConnection({ seerr: false })).jellyfin.state, 'unreachable');
    net.log.length = 0;
    for (let i = 0; i < 2; i++) assert.equal((await backend.checkConnection({ seerr: false, attach: true })).jellyfin.state, 'unreachable');
    assert.deepEqual(net.log.map((l) => [l.path, l.token]), [['/System/Info/Public', null], ['/System/Info/Public', null]]);
    own(net);
    net.log.length = 0;
    assert.equal((await backend.checkConnection({ seerr: false, attach: true })).jellyfin.state, 'connected');
    await backend.checkConnection({ seerr: false });
    assert.deepEqual(net.log.map((l) => l.path), ['/System/Info/Public', '/Users/Me', '/Users/Me'], 'danach wieder nur eine Frage');
  }
});

test('Seerr laeuft nach einem Ausfall unter seiner zweiten Adresse: wer jetzt nach den Top 10 fragt, fragt dort, statt auf die Frage an die erste zu warten', async () => {
  const { backend, net } = await signedIn(true);
  const wake = sleep(net, 'seerr.test');
  const old = backend.topTen({ window: 'week' }).catch((e) => e.code);
  assert.equal((await backend.seerrCheck()).seerr.switched, 'failover');
  await backend.topTen({ window: 'week' }).catch(() => {});
  assert.ok(net.log.some((l) => l.host === 'seerr2.test' && l.path.startsWith('/api/v1/discover/')));
  wake();
  assert.equal(await old, 'RANKINGS_STALE');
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
  assert.equal(await strict.settleConnection('jellyfin'), null);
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

test('Ein 401 der Pruefung: abgelaufen nur, wenn der eigene Server ablehnt; antwortet dort ein anderer oder ein Zugang davor, hilft die zweite Adresse', async () => {
  const OTHER = 'http://jf2.test';
  let playing = false;
  /** Angemeldet, verbunden, dann aendert sich die Welt (setup): Stand der Pruefung und die Adresse danach. */
  const after = async (setup, second = true) => {
    const m = make({ isPlaying: () => playing });
    await login(m.backend, 'anna');
    if (second) await m.backend.profileAlternate({ id: m.config.data.activeServerId, url: OTHER });
    await m.backend.checkConnection({ seerr: false });
    setup(m.net);
    m.net.log.length = 0;
    const { jellyfin } = await m.backend.checkConnection({ seerr: false });
    return [jellyfin.otherServer ? `${jellyfin.state}, ein anderer` : jellyfin.state, m.backend.client.baseUrl, m.net];
  };
  const stranger = (net) => (net.servers['jf.test'] = 'srv-other');
  const gate = (net) => net.gate.add('jf.test');
  const expired = (net) => net.tokens.srv.clear();
  const state = async (...a) => (await after(...a)).slice(0, 2);
  const [, , net] = await after(stranger);
  assert.deepEqual(net.log.filter((l) => l.path === '/System/Info/Public').map((l) => [l.host, l.token]), [['jf.test', null], ['jf2.test', null]], 'die Kennung ohne Anmeldung, je Adresse einmal');
  assert.deepEqual(await state(stranger), ['connected', OTHER]);
  assert.deepEqual(await state(gate), ['connected', OTHER]);
  assert.deepEqual(await state(expired), ['unauthorized', 'http://jf.test'], 'der eigene Server lehnt ab: das haengt nicht an der Adresse');
  assert.deepEqual(await state((n) => (stranger(n), expired(n))), ['unauthorized', OTHER], 'angemeldet wird dort, wo der eigene Server antwortet');
  // Hilft die zweite nicht oder gibt es keine, ist es ein Ausfall: die Anmeldung gilt weiter
  const second = (n) => n.down.add('jf2.test');
  assert.deepEqual(await state((n) => (gate(n), second(n))), ['unreachable', 'http://jf.test']);
  assert.deepEqual(await state((n) => (stranger(n), second(n))), ['unreachable, ein anderer', 'http://jf.test']);
  assert.deepEqual(await state(gate, false), ['unreachable', 'http://jf.test']);
  assert.deepEqual(await state(stranger, false), ['unreachable, ein anderer', 'http://jf.test']);
  // Waehrend der Wiedergabe wechselt nichts
  assert.deepEqual(await state((n) => ((playing = true), stranger(n))), ['unreachable, ein anderer', 'http://jf.test']);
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

/** Dasselbe Konto zweimal gemerkt, wie es bis 1.2.128 unter einer neuen Adresse seines Servers entstand: jf2.test und jf.test (aktiv), jedes mit eigener Geraetekennung. */
async function doubles() {
  const { backend, mem, net } = make();
  await login(backend, 'anna', 'jf2.test');
  const raw = JSON.parse(mem.store.text);
  const token = (await (await net.fetch('http://jf.test/Users/AuthenticateByName', { method: 'POST', headers: { Authorization: 'DeviceId="eigene"' }, body: '{"Username":"anna"}' })).json()).AccessToken;
  const second = { ...raw.servers[0], id: memoryConfig().config.profileId('http://jf.test', 'u-anna'), url: 'http://jf.test', deviceId: 'eigene', token: `plain:${Buffer.from(token).toString('base64')}` };
  const stored = memoryConfig(JSON.stringify({ ...raw, servers: [...raw.servers, second], activeServerId: second.id }));
  const next = createBackend({ config: stored.config, fetch: net.fetch, appVersion: () => '1', locale: () => 'de' });
  next.activateServer(second.id);
  return { backend: next, mem: stored, net, config: stored.config };
}

test('Anmeldung unter einer neuen Adresse desselben Servers: dasselbe Profil mit Name und Seerr, die neue wird seine zweite, und dort beginnt der naechste Start', async () => {
  const { backend, mem, net, config } = make();
  await login(backend, 'anna');
  const id = config.data.activeServerId;
  config.setProfileLabel(id, 'Wohnzimmer');
  await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  const s = await login(backend, 'anna', 'jf2.test');
  assert.deepEqual(s.servers.map((p) => [p.id, p.url, p.alternateUrl, p.label]), [[id, 'http://jf.test', 'http://jf2.test', 'Wohnzimmer']]);
  assert.ok(s.seerr, 'Seerr bleibt');
  assert.equal(config.getServer(id).deviceId, config.deviceId, 'der Server loest die Anmeldung dieses Geraets ab, statt eine zweite zu fuehren');
  const next = restart(mem, net);
  next.activateServer(id);
  assert.equal(next.client.baseUrl, 'http://jf2.test');
  assert.equal((await next.checkConnection({ seerr: false })).jellyfin.state, 'connected');
  // Eine dritte loest die zweite ab; Quick Connect genauso
  net.servers['jf3.test'] = 'srv';
  await login(backend, 'anna', 'jf3.test');
  assert.deepEqual(addresses(config), [['http://jf.test', 'http://jf3.test']]);
  await login(backend, 'gast');
  const guest = config.data.activeServerId;
  await backend.quickConnectPoll(await backend.quickConnectStart('http://jf2.test'));
  assert.equal(config.data.activeServerId, guest);
  assert.deepEqual(addresses(config), [['http://jf.test', 'http://jf3.test'], ['http://jf.test', 'http://jf2.test']]);
  // Ein anderes Konto und ein anderer Server sind eigene Profile
  await login(backend, 'bert', 'jf2.test');
  await login(backend, 'anna', 'other.test');
  assert.equal(config.data.servers.length, 4);
  // Alle Plaetze belegt: das eigene Konto unter einer neuen Adresse geht trotzdem
  await login(backend, 'anna', 'jf2.test');
  assert.deepEqual(addresses(config)[0], ['http://jf.test', 'http://jf2.test']);
});

test('Ein Profil ohne gemerkte Kennung seines Servers bekommt sie beim Start still nachgetragen, mit seiner eigenen Anmeldung; danach entsteht auch daraus kein zweites', async () => {
  const { backend, mem, net } = make();
  await login(backend, 'anna');
  await login(backend, 'bert');
  const raw = JSON.parse(mem.store.text);
  for (const s of raw.servers) delete s.serverId;
  const { config } = memoryConfig(JSON.stringify(raw));
  const next = createBackend({ config, fetch: net.fetch, appVersion: () => '1', locale: () => 'de' });
  next.activateServer(raw.activeServerId);
  net.log.length = 0;
  await next.checkConnection({ seerr: false });
  await next.settleConnection('jellyfin');
  await new Promise((r) => setTimeout(r, 20));
  assert.deepEqual(config.data.servers.map((s) => s.serverId), ['srv', 'srv']);
  assert.deepEqual(calls(net, '/Users/Me').map((l) => l.token).sort(), ['tok-anna-srv', 'tok-bert-srv']);
  assert.equal(config.data.activeServerId, raw.activeServerId, 'das aktive bleibt');
  await login(next, 'anna', 'jf2.test');
  assert.deepEqual(addresses(config), [['http://jf.test', 'http://jf2.test'], ['http://jf.test', '']]);
});

test('Eine gemerkte Adresse leitet inzwischen auf https um: sie wird still ersetzt, das Profil behaelt Anmeldung, Name, Seerr, Reihen und Mitteilungen; nie waehrend der Wiedergabe', async () => {
  let playing = false;
  const { backend, mem, net, config } = make({ isPlaying: () => playing });
  await login(backend, 'anna');
  const id = config.data.activeServerId;
  config.setProfileLabel(id, 'Wohnzimmer');
  config.setHomeRows({ order: ['latest', 'resume'], hidden: ['nextUp'] }, id);
  await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  assert.equal(await backend.settleConnection('jellyfin'), null, 'sie leitet nicht um: nichts zu tun');
  net.redirect.set('jf.test', 'https://jf.test');
  const next = restart(mem, net, { isPlaying: () => playing });
  next.activateServer(id);
  next.notificationPrefs({ system: true });
  net.log.length = 0;
  playing = true;
  assert.equal(await next.settleConnection('jellyfin'), null);
  playing = false;
  // Bis 1.2.128 ging jede Aenderung verloren: aus POST wird nach der 301 ein GET
  assert.equal((await next.checkConnection({ seerr: false })).jellyfin.state, 'connected');
  const r = await next.settleConnection('jellyfin');
  assert.deepEqual([r.profileId, r.switched, r.moved], [id, 'redirect', r.state.activeServerId]);
  assert.notEqual(r.moved, id);
  assert.deepEqual(r.state.servers.map((s) => [s.id, s.url, s.alternateUrl, s.label]), [[r.moved, 'https://jf.test', '', 'Wohnzimmer']]);
  assert.deepEqual([r.state.connectedUrl, r.state.loggedIn, !!r.state.seerr, r.state.settings.home.hidden], ['https://jf.test', true, true, ['nextUp']]);
  assert.equal(next.notifications().preferences.system, true, 'die Mitteilungen ziehen mit');
  assert.equal(calls(net, '/Users/AuthenticateByName').length, 0, 'keine neue Anmeldung');
  net.log.length = 0;
  assert.equal(await next.settleConnection('jellyfin'), null);
  assert.equal(await next.settleConnection('jellyfin'), null);
  assert.ok(calls(net, '/System/Info/Public').filter((l) => l.host === 'jf.test').length <= 1, 'je Verbindung einmal gefragt');
});

test('Der Server ist umgezogen (die Adresse leitet zu einem anderen Rechner um): die Pruefung findet ihn ohne Anmeldung und geht erst dann mit ihr dorthin', async () => {
  /** Was unter host ankam, seit das Protokoll leer ist: Pfad, und ob die Anmeldung dabei war. */
  const at = (net, host) => net.log.filter((l) => l.host === host).map((l) => [l.path, !!(l.token || l.cookie)]);
  for (const late of [false, true]) {
    let playing = false;
    const { backend, net, config } = make({ isPlaying: () => playing });
    await login(backend, 'anna');
    const id = config.data.activeServerId;
    config.setProfileLabel(id, 'Wohnzimmer');
    await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
    // late: die Verbindungen sind schon einmal gefragt, ob sie umleiten
    if (late) for (const service of ['jellyfin', 'seerr']) assert.equal(await backend.settleConnection(service), null);
    net.redirect.set('jf.test', 'http://jf2.test');
    net.redirect.set('seerr.test', 'http://seerr2.test');
    net.log.length = 0;
    // Waehrend einer Wiedergabe bleibt die Adresse, und am Ziel kommt nichts an
    playing = true;
    const { jellyfin: waiting } = await backend.checkConnection({ seerr: false });
    assert.deepEqual([waiting.state, waiting.redirected, waiting.held, waiting.switched, at(net, 'jf2.test')], ['unreachable', true, true, undefined, []]);
    playing = false;
    const r = await backend.checkConnection();
    const now = config.data.activeServerId;
    assert.notEqual(now, id);
    assert.deepEqual([r.profileId, r.jellyfin.state, r.jellyfin.switched, r.jellyfin.address, r.jellyfin.moved], [id, 'connected', 'redirect', 'http://jf2.test', now]);
    // Seerr nennt ohne Anmeldung keine Kennung: seine Sitzung geht nicht mit, dort meldet man sich neu an
    assert.deepEqual(r.seerr, { state: 'unauthorized', reason: 'moved', detail: 'http://seerr2.test' });
    assert.deepEqual([r.state.activeServerId, r.state.connectedUrl, r.state.seerrConnectedUrl], [now, 'http://jf2.test', 'http://seerr.test']);
    assert.deepEqual(r.state.servers.map((s) => [s.id, s.url, s.alternateUrl, s.label]), [[now, 'http://jf2.test', '', 'Wohnzimmer']]);
    assert.deepEqual(at(net, 'jf2.test')[0], ['/System/Info/Public', false], 'zuerst ohne Anmeldung');
    const again = await backend.checkConnection();
    assert.deepEqual([again.jellyfin.state, again.jellyfin.switched, again.seerr.reason, again.seerr.switched], ['connected', undefined, 'moved', undefined]);
    for (const service of ['jellyfin', 'seerr']) assert.equal(await backend.settleConnection(service), null);
    assert.ok(at(net, 'seerr2.test').length && at(net, 'seerr2.test').every(([, signedIn]) => !signedIn));
    await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
    assert.deepEqual([config.getSeerr().url, (await backend.checkConnection()).seerr.state], ['http://seerr2.test', 'connected']);
  }
});

test('Zieht das Profil um, waehrend Seerr noch antwortet, nennen Pruefung und stilles Ersetzen beide Kennungen: gefragt hat dasselbe Profil', async () => {
  for (const ask of ['seerrCheck', 'settleConnection']) {
    const { backend, net, config } = make();
    await login(backend, 'anna');
    const id = config.data.activeServerId;
    await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
    net.redirect.set('jf.test', 'http://jf2.test');
    net.redirect.set('seerr.test', 'https://seerr.test');
    net.log.length = 0;
    const release = hold(net, '/api/v1/auth/me');
    const run = backend[ask]('seerr');
    await asked(net, '/api/v1/auth/me');
    const { jellyfin, ...who } = await backend.checkConnection({ seerr: false });
    const now = config.data.activeServerId;
    assert.notEqual(now, id);
    assert.deepEqual([jellyfin.moved, who.profileId, who.named], [now, id, now]);
    release();
    const r = await run;
    assert.deepEqual([r.profileId, r.named, r.state.activeServerId, r.state.seerrConnectedUrl], [id, now, now, 'https://seerr.test'], ask);
    // Danach heisst es am Anfang schon so
    const next = await backend.seerrCheck();
    assert.deepEqual([next.profileId, next.named, next.seerr.state], [now, now, 'connected']);
  }
});

test('Leitet die Adresse zu einem fremden Server oder auf die Anmeldeseite eines Netzes um, bekommt dort niemand Token oder Sitzung; mit zweiter Adresse geht es darueber weiter', async () => {
  for (const to of ['http://other.test', 'http://portal.test']) {
    for (const alternate of [false, true]) {
      const { backend, net, config } = make();
      await login(backend, 'anna');
      const id = config.data.activeServerId;
      await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
      if (alternate) await backend.profileAlternate({ id, url: 'http://jf2.test' });
      net.redirect.set('jf.test', to);
      net.gate.add('portal.test'); // eine Webseite statt eines Servers
      net.redirect.set('seerr.test', to.replace('other.test', 'seerr.other'));
      net.log.length = 0;
      const { jellyfin, seerr } = await backend.checkConnection();
      assert.deepEqual([jellyfin.state, jellyfin.switched, backend.client.baseUrl], alternate ? ['connected', 'failover', 'http://jf2.test'] : ['unreachable', undefined, 'http://jf.test'], to);
      assert.equal(jellyfin.held, undefined, 'nichts hielt sie dort');
      assert.deepEqual([seerr.state, seerr.reason, backend.seerr.baseUrl], [...(to === 'http://other.test' ? ['unauthorized', 'moved'] : ['unreachable', undefined]), 'http://seerr.test'], to);
      await backend.settleConnection('jellyfin');
      assert.deepEqual(addresses(config), [['http://jf.test', alternate ? 'http://jf2.test' : '']]);
      assert.deepEqual(net.log.filter((l) => !['jf.test', 'jf2.test', 'jf.home', 'seerr.test'].includes(l.host) && (l.token || l.cookie)), []);
    }
  }
});

test('Ohne Ausfall gibt die App keine Verbindung auf, die steht: die erste Adresse ist wieder da und fuehrt zu einem anderen Rechner; dorthin geht es nur, wenn die Anmeldung da gilt', async () => {
  for (const [to, valid] of [['http://jf3.test', true], ['http://proxy.test', false]]) {
    const { backend, net, config } = make();
    net.servers['jf3.test'] = 'srv';
    await login(backend, 'anna');
    await backend.profileAlternate({ id: config.data.activeServerId, url: 'http://jf2.test' });
    net.down.add('jf.test');
    await backend.checkConnection({ seerr: false });
    net.down.clear();
    net.redirect.set('jf.test', to);
    const settled = await backend.settleConnection('jellyfin');
    assert.deepEqual([settled?.switched, backend.client.baseUrl], valid ? ['return', to] : [undefined, 'http://jf2.test']);
    assert.deepEqual(addresses(config), [[valid ? to : 'http://jf.test', 'http://jf2.test']]);
    assert.equal((await backend.checkConnection({ seerr: false })).jellyfin.state, 'connected');
  }
});

test('Abmelden und Profil entfernen, wenn der Server inzwischen umgezogen ist: seine Sitzung endet am Ziel, sonst gaelte sie weiter; ein anderer Server dort erfaehrt nichts', async () => {
  for (const active of [true, false]) {
    for (const [to, same] of [['http://jf2.test', true], ['http://other.test', false]]) {
      const { backend, net, config } = make();
      await login(backend, 'anna');
      const { token } = backend.client;
      const anna = config.data.activeServerId;
      if (!active) await login(backend, 'bert');
      net.redirect.set('jf.test', to);
      net.log.length = 0;
      await (active ? backend.logout() : backend.removeProfile(anna));
      assert.deepEqual(calls(net, '/Sessions/Logout').map((l) => [l.host, l.token]), [['jf.test', token], ...(same ? [['jf2.test', token]] : [])]);
      assert.deepEqual(net.log.filter((l) => l.host === 'other.test' && l.token), []);
      assert.equal(config.data.servers.some((s) => s.userName === 'anna'), false);
    }
  }
});

test('Leitet die Adresse erst um, waehrend die App laeuft, merkt es die naechste Pruefung', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  assert.equal(await backend.settleConnection('jellyfin'), null, 'schon gefragt, da leitete sie noch nicht um');
  net.redirect.set('jf.test', 'https://jf.test');
  assert.equal((await backend.checkConnection({ seerr: false })).jellyfin.state, 'connected');
  const r = await backend.settleConnection('jellyfin');
  // Bis 1.2.128 blieb es bis zum naechsten Start bei der alten, und jede Aenderung ging verloren (aus POST wird ein GET)
  assert.deepEqual([r?.switched, backend.client.baseUrl, addresses(config)], ['redirect', 'https://jf.test', [['https://jf.test', '']]]);
});

test('Auch die zweite Adresse wird ersetzt, wenn sie umleitet; fallen beide zusammen, bleibt eine; ein anderer Server am Ziel aendert nichts', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  const id = config.data.activeServerId;
  await backend.profileAlternate({ id, url: 'http://jf2.test' });
  net.down.add('jf.test');
  await backend.checkConnection({ seerr: false });
  net.redirect.set('jf2.test', 'https://jf2.test');
  const r = await backend.settleConnection('jellyfin');
  assert.deepEqual([r.switched, r.moved, r.state.connectedUrl], ['redirect', undefined, 'https://jf2.test']);
  assert.deepEqual([addresses(config), config.getServer(id).lastUrl], [[['http://jf.test', 'https://jf2.test']], 'https://jf2.test']);
  // Daheim, und beide Adressen sind am Ende dieselbe (gleich mit https angemeldet, solange http noch die erste war)
  net.down.clear();
  net.redirect.set('jf.test', 'https://jf2.test');
  const home = await backend.settleConnection('jellyfin');
  assert.equal(home.switched, 'return');
  assert.deepEqual([addresses(config), backend.client.baseUrl], [[['https://jf2.test', '']], 'https://jf2.test']);
  const { backend: other, net: net2, config: config2 } = make();
  await login(other, 'anna');
  net2.redirect.set('jf.test', 'https://other.test');
  net2.tokens['srv-other'].add('tok-anna-srv');
  assert.equal(await other.settleConnection('jellyfin'), null);
  assert.deepEqual([addresses(config2), other.client.baseUrl], [[['http://jf.test', '']], 'http://jf.test']);
});

test('Erneut angemeldet unter der vorbelegten http-Adresse, die inzwischen umleitet: dasselbe Profil unter https, statt eines zweiten; auch ohne gemerkte Kennung', async () => {
  for (const known of [true, false]) {
    const { backend, net, config } = make();
    assert.equal((await login(backend, 'anna')).moved, undefined);
    const from = config.data.activeServerId;
    config.setProfileLabel(from, 'Wohnzimmer');
    await backend.profileAlternate({ id: from, url: 'http://jf2.test' });
    if (!known) delete config.data.servers[0].serverId;
    net.redirect.set('jf.test', 'https://jf.test');
    const { moved } = await login(backend, 'anna');
    assert.deepEqual([addresses(config), config.data.servers[0].label, backend.client.baseUrl], [[['https://jf.test', 'http://jf2.test']], 'Wohnzimmer', 'https://jf.test']);
    assert.deepEqual(moved, { from, to: config.data.activeServerId }, 'die Oberflaeche erfaehrt die neue Kennung');
    // Auch die zweite, mit Quick Connect
    await login(backend, 'gast', 'jf2.test');
    const guest = config.data.activeServerId;
    net.redirect.set('jf2.test', 'https://jf2.test');
    const { state } = await backend.quickConnectPoll(await backend.quickConnectStart('http://jf2.test'));
    assert.deepEqual([addresses(config).length, addresses(config)[1]], [2, ['https://jf2.test', '']]);
    assert.notEqual(config.data.activeServerId, guest, 'die Kennung haengt an der ersten Adresse');
    assert.deepEqual(state.moved, { from: guest, to: config.data.activeServerId });
  }
});

// ---------- Abgebrochene Anmeldung ----------

test('"Abbrechen" waehrend der Anmeldung: das neue Profil wird nicht gemerkt und nicht aktiv, seine Sitzung am Server wieder abgemeldet (Passwort und Quick Connect)', async () => {
  const { backend, mem, net, config } = make();
  await login(backend, 'anna');
  const before = mem.store.text;
  const canceled = (e) => e.code === 'CANCELED';
  /** Startet work, bricht ab, sobald path gefragt ist, und laesst den Server dann antworten. */
  const cancelAt = async (path, work) => {
    net.log.length = 0;
    const release = hold(net, path);
    const running = work();
    running.catch(() => {});
    await asked(net, path);
    backend.cancelSignIn();
    release();
    await assert.rejects(running, canceled, path);
    assert.equal(mem.store.text, before, path);
    assert.equal(backend.client.userId, 'u-anna', path);
  };
  await cancelAt('/Users/AuthenticateByName', () => login(backend, 'bert', 'other.test'));
  assert.deepEqual(calls(net, '/Sessions/Logout').map((l) => [l.host, l.token]), [['other.test', 'tok-bert-srv-other']]);
  // Vor der Anmeldung abgebrochen: das Kennwort geht gar nicht erst hinaus
  await cancelAt('/System/Info/Public', () => login(backend, 'bert', 'other.test'));
  assert.equal(calls(net, '/Users/AuthenticateByName').length, 0);
  await cancelAt('/System/Info/Public', () => backend.quickConnectStart('http://other.test'));
  const code = await backend.quickConnectStart('http://other.test');
  await cancelAt('/QuickConnect/Connect', () => backend.quickConnectPoll(code));
  assert.equal(calls(net, '/Users/AuthenticateWithQuickConnect').length, 0, 'der Code wird nicht mehr eingeloest');
  await cancelAt('/Users/AuthenticateWithQuickConnect', () => backend.quickConnectPoll(code));
  assert.equal(calls(net, '/Sessions/Logout').length, 1);
  // Danach geht eine Anmeldung wie immer; die juengste zaehlt
  const release = hold(net, '/Users/AuthenticateByName');
  const first = login(backend, 'bert', 'other.test');
  first.catch(() => {});
  await asked(net, '/Users/AuthenticateByName');
  const second = login(backend, 'cora', 'other.test');
  release();
  await assert.rejects(first, canceled);
  await second;
  assert.deepEqual(config.data.servers.map((s) => s.userName), ['anna', 'cora']);
});

test('Abgebrochen, waehrend an der Grenze noch die Anmeldung des aktiven geprueft wird: niemand verliert sein Profil', async () => {
  const { backend, net, config } = make();
  for (const u of ['a', 'b', 'c', 'd']) await login(backend, u);
  net.tokens.srv.clear();
  net.log.length = 0;
  const release = hold(net, '/Users/Me');
  const running = login(backend, 'e');
  running.catch(() => {});
  await asked(net, '/Users/Me');
  backend.cancelSignIn();
  release();
  await assert.rejects(running, (e) => e.code === 'CANCELED');
  assert.deepEqual(config.data.servers.map((s) => s.userName), ['a', 'b', 'c', 'd']);
});

test('Abgebrochen, und das Konto ist unter derselben Geraetekennung schon gemerkt: der Server hat dessen Anmeldung abgeloest, also bekommt es die neue, ohne aktiv zu werden', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  const anna = config.data.activeServerId;
  await login(backend, 'bert');
  const again = async (user) => {
    net.log.length = 0;
    const release = hold(net, '/Users/AuthenticateByName');
    const running = login(backend, user);
    running.catch(() => {});
    await asked(net, '/Users/AuthenticateByName');
    backend.cancelSignIn();
    release();
    await assert.rejects(running, (e) => e.code === 'CANCELED');
    assert.equal(calls(net, '/Sessions/Logout').length, 0);
    assert.equal(backend.client.userId, 'u-bert');
    assert.equal((await backend.checkConnection({ seerr: false })).jellyfin.state, 'connected', 'das aktive bleibt angemeldet');
  };
  await again('anna');
  assert.ok(net.tokens.srv.has(config.getServer(anna).token));
  await again('bert');
  assert.equal(config.data.servers.length, 2);
});

test('Zwei Profile desselben Kontos aus der Zeit bis 1.2.128: sie bleiben, und keines meldet das andere ab', async () => {
  const { backend, mem, net, config } = await doubles();
  const signedIn = async (id) => {
    backend.switchServer(id);
    return (await backend.checkConnection({ seerr: false })).jellyfin.state;
  };
  const [first, second] = config.data.servers.map((s) => s.id);
  assert.deepEqual([await signedIn(first), await signedIn(second)], ['connected', 'connected'], 'beide Anmeldungen gelten');
  assert.equal(config.getServer(first).deviceId, config.deviceId, 'das erste behaelt die Kennung des Geraets');
  // Erneut angemeldet: unter derselben Kennung (der Server ersetzt die alte Anmeldung), auch nach einem Neustart
  await login(backend, 'anna');
  assert.equal(config.getServer(second).deviceId, 'eigene');
  assert.deepEqual([await signedIn(first), await signedIn(second)], ['connected', 'connected']);
  const next = restart(mem, net);
  next.switchServer(second);
  assert.equal(next.client.deviceId, 'eigene');
  // Ein anderes Konto an einer der Adressen nimmt deren Kennung mit
  await login(backend, 'bert', 'jf2.test');
  assert.equal(config.getServer().deviceId, config.deviceId);
  assert.deepEqual([await signedIn(first), await signedIn(second)], ['connected', 'connected']);
  // Zwei Profile aus der Zeit vor den eigenen Kennungen teilen eine: meldet sich eines neu an, bekommt es seine eigene
  const old = JSON.parse(mem.store.text);
  for (const s of old.servers) delete s.deviceId;
  const before = memoryConfig(JSON.stringify(old)).config;
  assert.equal(before.getServer(second).deviceId, before.deviceId);
  assert.notEqual(before.deviceIdForLogin('http://jf.test', 'srv'), before.deviceId);
  // Ein fremder Server bekommt eine neue, derselbe unter einer neuen Adresse die seiner Profile
  assert.notEqual(before.deviceIdForLogin('http://neu.test', 'srv-other'), before.deviceId);
  assert.equal(before.deviceIdForLogin('http://neu.test', 'srv'), before.deviceId);
});

test('Leitet die erste Adresse auf ein schon gemerktes Profil desselben Kontos um, bleibt die Verbindung am Ziel, statt bei jeder Pruefung mit der zweiten zu wechseln', async () => {
  for (const alternate of ['http://jf.home', 'http://jf2.test']) {
    const { backend, net, config } = await doubles();
    const id = config.data.activeServerId;
    await backend.profileAlternate({ id, url: alternate });
    net.redirect.set('jf.test', 'http://jf2.test');
    const round = async () => {
      const { jellyfin } = await backend.checkConnection({ seerr: false });
      const settled = await backend.settleConnection('jellyfin');
      return [jellyfin.state, jellyfin.switched ?? settled?.switched ?? null, backend.client.baseUrl];
    };
    const quiet = ['connected', null, 'http://jf2.test'];
    assert.deepEqual([await round(), await round(), await round(), await round()], [['connected', 'redirect', 'http://jf2.test'], quiet, quiet, quiet], alternate);
    if (alternate !== 'http://jf.home') continue;
    // Faellt das Ziel aus, gilt die zweite Adresse, und danach geht es wieder zurueck
    net.down.add('jf2.test');
    assert.deepEqual(await round(), ['connected', 'failover', 'http://jf.home']);
    net.down.clear();
    assert.deepEqual(await round(), ['connected', 'return', 'http://jf2.test']);
    assert.deepEqual(await round(), quiet);
  }
});

test('Abgemeldet, waehrend die App die umleitende Adresse ersetzt: das Profil geht trotzdem, obwohl es dabei eine neue Kennung bekommt', async () => {
  for (const rest of [[], ['bert']]) {
    const { backend, net, config } = make();
    for (const user of [...rest, 'anna']) await login(backend, user);
    const anna = config.data.activeServerId;
    net.redirect.set('jf.test', 'https://jf.test');
    const release = hold(net, '/Sessions/Logout');
    const out = backend.logout();
    await asked(net, '/Sessions/Logout');
    assert.notEqual((await backend.settleConnection('jellyfin')).moved, anna);
    release();
    const { loggedIn, servers } = await out;
    assert.deepEqual([loggedIn, servers.map((s) => s.userName)], [rest.length > 0, rest]);
  }
});

test('Neue Anmeldung unter einer anderen Geraetekennung: die abgeloeste wird im Hintergrund abgemeldet; unter derselben hat es der Server schon getan', async () => {
  const { mem, net } = await doubles();
  // Zwei Profile aus der Zeit vor den eigenen Kennungen teilen die des Geraets: das zweite bekommt mit der neuen Anmeldung seine eigene
  const old = JSON.parse(mem.store.text);
  for (const s of old.servers) delete s.deviceId;
  const { config } = memoryConfig(JSON.stringify(old));
  const backend = createBackend({ config, fetch: net.fetch, appVersion: () => '1', locale: () => 'de' });
  backend.activateServer(old.activeServerId);
  const { token } = backend.client;
  const release = hold(net, '/Sessions/Logout'); // darauf wartet die Anmeldung nicht
  net.log.length = 0;
  await login(backend, 'anna');
  assert.notEqual(backend.client.deviceId, config.deviceId);
  assert.deepEqual(calls(net, '/Sessions/Logout').map((l) => [l.host, l.token]), [['jf.test', token]], 'mit der abgeloesten Anmeldung');
  assert.notEqual(config.getServer().token, token);
  release();
  net.log.length = 0;
  await login(backend, 'anna');
  assert.deepEqual(calls(net, '/Sessions/Logout'), [], 'dieselbe Kennung: sonst endete auch die neue Sitzung');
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

test('Abmelden und ein Profil entfernen warten nicht auf Seerr', { timeout: 4000 }, async () => {
  const { backend, net, config } = make();
  const connect = (user) => login(backend, user).then(() => backend.seerrConnect({ url: 'http://seerr.test', username: user, password: 'pw' }));
  await connect('anna');
  const anna = config.data.activeServerId;
  await connect('bert');
  const release = hold(net, '/api/v1/auth/logout');
  await backend.removeProfile(anna);
  assert.equal((await backend.logout()).loggedIn, false);
  assert.deepEqual(calls(net, '/api/v1/auth/logout').map((l) => l.cookie), ['connect.sid=SID-anna', 'connect.sid=SID-bert'], 'abgemeldet wird dort trotzdem');
  release();
});

test('Laesst sich die gemerkte Anmeldung nicht lesen, beginnt die Anmeldung trotzdem mit der Adresse, die zuletzt antwortete', async () => {
  const { backend, mem, net, config } = make();
  await login(backend, 'anna');
  const id = config.data.activeServerId;
  await backend.profileAlternate({ id, url: 'http://jf2.test' });
  net.down.add('jf.test');
  await backend.checkConnection({ seerr: false });
  const raw = JSON.parse(mem.store.text);
  raw.servers[0].token = 'von einem anderen Rechner';
  const next = createBackend({ config: memoryConfig(JSON.stringify(raw)).config, fetch: net.fetch, appVersion: () => '1', locale: () => 'de' });
  assert.equal(next.activateServer(id), false);
  assert.deepEqual([next.publicState().loggedIn, next.publicState().connectedUrl], [false, 'http://jf2.test']);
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
  // Fuehrt sie zu einem anderen Rechner, geht die Sitzung nicht mit: ihn nennt der Nutzer selbst
  net.redirect.set('seerr4.test', 'http://seerr2.test');
  net.log.length = 0;
  await assert.rejects(() => backend.seerrSetAlternate({ url: 'http://seerr4.test' }), (e) => /führt zu http:\/\/seerr2\.test\./.test(e.message));
  assert.deepEqual(net.log.filter((l) => l.host === 'seerr2.test' && l.cookie), []);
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
  assert.deepEqual([r.seerr.state, r.seerr.switched], ['connected', undefined]);
  const back = await backend.settleConnection('seerr');
  assert.deepEqual([back.switched, back.state.seerrConnectedUrl], ['return', 'http://seerr.test']);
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

test('Andere Nummer bei Seerr, anderes Konto: ueberall dieselbe Regel (zweite Adresse, Ausfall, Rueckweg, Umleitung)', async () => {
  const connected = async () => {
    const m = make();
    await login(m.backend, 'anna');
    await m.backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
    return m;
  };
  const second = 'http://seerr2.test';
  let { backend, net, config } = await connected();
  net.seerrIds.set('seerr2.test', 8);
  await assert.rejects(() => backend.seerrSetAlternate({ url: second }), (e) => e.code === 'SEERR_OTHER');
  net.seerrIds.clear();
  await backend.seerrSetAlternate({ url: second });
  // Ausfall: unter der zweiten antwortet inzwischen ein Seerr, bei dem das Konto eine andere Nummer hat
  net.seerrIds.set('seerr2.test', 8);
  net.down.add('seerr.test');
  assert.deepEqual([(await backend.seerrCheck()).seerr.state, backend.seerr.baseUrl], ['unreachable', 'http://seerr.test']);
  // Rueckweg: unterwegs verbunden, daheim antwortet das andere
  net.seerrIds.clear();
  assert.equal((await backend.seerrCheck()).seerr.switched, 'failover');
  net.down.clear();
  net.seerrIds.set('seerr.test', 8);
  assert.equal((await backend.seerrCheck()).seerr.state, 'connected');
  assert.deepEqual([await backend.settleConnection('seerr'), backend.seerr.baseUrl], [null, second]);
  // Umleitung: am Ziel antwortet das andere
  ({ backend, net, config } = await connected());
  net.redirect.set('seerr.test', 'https://seerr.test:8443');
  net.seerrIds.set('seerr.test:8443', 8);
  assert.deepEqual([(await backend.seerrCheck()).seerr.state, config.getSeerr().url], ['unauthorized', 'http://seerr.test']);
  net.seerrIds.clear();
  assert.deepEqual([(await backend.seerrCheck()).seerr.state, config.getSeerr().url, config.getSeerr().userId], ['connected', 'https://seerr.test:8443', 7]);
});

test('Lehnt Seerr die Sitzung ab, gilt sie vielleicht unter der anderen Adresse (hier antwortet ein anderes): gewechselt wird nur dann', async () => {
  const { backend, net } = make();
  await login(backend, 'anna');
  await backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  await backend.seerrSetAlternate({ url: 'http://seerr2.test' });
  net.seerrDenied.add('seerr.test');
  const { state, switched, address } = (await backend.checkConnection()).seerr;
  assert.deepEqual([state, switched, address, backend.seerr.baseUrl], ['connected', 'failover', 'http://seerr2.test', 'http://seerr2.test']);
  // Wirklich abgelaufen: es bleibt bei der Adresse, unter der Seerr antwortet
  net.seerrDenied.clear();
  net.seerr.session = false;
  assert.deepEqual((await backend.checkConnection()).seerr, { state: 'unauthorized' });
  assert.equal(backend.seerr.baseUrl, 'http://seerr2.test');
});

test('Seerr "Trennen" waehrend einer laufenden Anmeldung bleibt getrennt: die neue Sitzung wird dort abgemeldet, nichts gespeichert; ein erstes Verbinden geht weiter', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  const connect = () => backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  await connect();
  net.log.length = 0;
  const release = hold(net, '/api/v1/auth/jellyfin');
  const running = connect();
  running.catch(() => {});
  await asked(net, '/api/v1/auth/jellyfin');
  await backend.seerrDisconnect();
  release();
  await assert.rejects(running, (e) => e.code === 'SEERR_STALE');
  assert.deepEqual([config.getSeerr(), backend.seerr, backend.publicState().seerr], [null, null, null]);
  assert.equal(calls(net, '/api/v1/auth/logout').length, 2, 'die alte und die neue Sitzung sind dort abgemeldet');
  assert.ok((await connect()).seerr);
});

test('Eine Adresse des gemerkten Seerr leitet inzwischen um: sie wird ersetzt, die andere und die Mitteilungen bleiben; beim erneuten Anmelden und still nach der Pruefung', async () => {
  const both = async () => {
    const io = memoryIo();
    const m = { ...make({ notifyIo: io }), io };
    await login(m.backend, 'anna');
    await m.backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
    await m.backend.seerrSetAlternate({ url: 'http://seerr2.test' });
    m.backend.notificationPrefs({ system: true });
    return m;
  };
  const saved = (config) => [config.getSeerr().url, config.getSeerr().alternateUrl];
  const signIn = (b) => b.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  // Daheim leitet die erste um, unterwegs die zweite
  /** Der Bestand der Mitteilungen liegt unter der ersten Adresse des Seerr. */
  const noticesAt = (io, config, url) => io.names().includes([config.data.activeServerId, url].map((x) => config.env.hashId(x)).join('-'));
  let { backend, net, config, io } = await both();
  net.redirect.set('seerr.test', 'https://seerr.test');
  await signIn(backend);
  assert.deepEqual([...saved(config), backend.seerr.baseUrl], ['https://seerr.test', 'http://seerr2.test', 'https://seerr.test']);
  assert.deepEqual(['https://seerr.test', 'http://seerr.test'].map((url) => noticesAt(io, config, url)), [true, false]);
  ({ backend, net, config } = await both());
  net.down.add('seerr.test');
  await backend.checkConnection();
  net.redirect.set('seerr2.test', 'https://seerr2.test');
  await signIn(backend);
  assert.deepEqual([...saved(config), config.getSeerr().lastUrl], ['http://seerr.test', 'https://seerr2.test', 'https://seerr2.test']);
  // Ohne neue Anmeldung: still nach der Pruefung, mit derselben Sitzung (kaeme sie am Ziel nicht an, folgte schon die Pruefung: der naechste Test)
  ({ backend, net, config, io } = await both());
  net.cookieFollows = true;
  net.redirect.set('seerr.test', 'https://seerr.test');
  assert.equal((await backend.checkConnection()).seerr.state, 'connected');
  const r = await backend.settleConnection('seerr');
  assert.deepEqual([r.switched, r.state.seerr.url, r.state.seerr.alternateUrl, r.state.seerrConnectedUrl, r.state.seerrAddress], ['redirect', 'https://seerr.test', 'http://seerr2.test', 'https://seerr.test', 'https://seerr.test']);
  assert.deepEqual(['https://seerr.test', 'http://seerr.test'].map((url) => noticesAt(io, config, url)), [true, false]);
  assert.equal((await backend.checkConnection()).seerr.state, 'connected');
  assert.equal(await backend.settleConnection('seerr'), null);
  // Fallen beide zusammen, bleibt eine
  net.redirect.set('seerr2.test', 'https://seerr.test');
  await backend.seerrConnect({ url: 'http://seerr2.test', username: 'anna', password: 'pw' });
  assert.deepEqual(saved(config), ['https://seerr.test', undefined]);
});

test('Leitet Seerr inzwischen um, kommt die Sitzung am Ziel nicht an: die Pruefung folgt der Adresse, statt die Anmeldung abgelaufen zu nennen; auch auf dem Weg zur anderen Adresse', async () => {
  const connected = async (alternate) => {
    const io = memoryIo();
    const m = { ...make({ notifyIo: io }), io };
    await login(m.backend, 'anna');
    await m.backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
    if (alternate) await m.backend.seerrSetAlternate({ url: alternate });
    m.backend.notificationPrefs({ system: true });
    // Die Verbindung ist schon einmal gefragt, ob sie umleitet: der Proxy davor stellt um, waehrend die App laeuft
    assert.equal((await m.backend.seerrCheck()).seerr.state, 'connected');
    assert.equal(await m.backend.settleConnection('seerr'), null);
    return m;
  };
  /** Ergebnis der Pruefung und die Adressen, die die Oberflaeche dazu bekommt: erste, zweite, benutzte, vorbelegte. */
  const check = async (backend) => {
    const { seerr, state: now } = await backend.seerrCheck();
    return [seerr.state, seerr.switched ?? null, ...(now ? [now.seerr.url, now.seerr.alternateUrl ?? '', now.seerrConnectedUrl, now.seerrAddress] : [])];
  };
  const quiet = async (backend) => {
    assert.deepEqual(await check(backend), ['connected', null]);
    assert.equal(await backend.settleConnection('seerr'), null);
  };
  let { backend, net, config, io } = await connected();
  net.redirect.set('seerr.test', 'https://seerr.test');
  assert.deepEqual(await check(backend), ['connected', 'redirect', 'https://seerr.test', '', 'https://seerr.test', 'https://seerr.test']);
  const noticesAt = (url) => io.names().includes([config.data.activeServerId, url].map((x) => config.env.hashId(x)).join('-'));
  assert.deepEqual(['https://seerr.test', 'http://seerr.test'].map(noticesAt), [true, false], 'die Mitteilungen ziehen mit');
  await quiet(backend);
  // Mit zweiter Adresse bleibt es bei der ersten: bis dahin wich die App auf die andere aus und fand nie zurueck
  ({ backend, net } = await connected('http://seerr2.test'));
  net.redirect.set('seerr.test', 'https://seerr.test');
  assert.deepEqual(await check(backend), ['connected', 'redirect', 'https://seerr.test', 'http://seerr2.test', 'https://seerr.test', 'https://seerr.test']);
  await quiet(backend);
  // Von unterwegs zurueck, und die erste leitet inzwischen um
  ({ backend, net, config } = await connected('http://seerr2.test'));
  net.down.add('seerr.test');
  assert.deepEqual(await check(backend), ['connected', 'failover', 'http://seerr.test', 'http://seerr2.test', 'http://seerr2.test', 'http://seerr.test']);
  net.down.clear();
  net.redirect.set('seerr.test', 'https://seerr.test');
  assert.deepEqual(await check(backend), ['connected', null]);
  const home = await backend.settleConnection('seerr');
  assert.deepEqual([home.switched, home.state.seerr.url, home.state.seerr.alternateUrl, home.state.seerrConnectedUrl], ['return', 'https://seerr.test', 'http://seerr2.test', 'https://seerr.test']);
  assert.equal(config.getSeerr().lastUrl, 'https://seerr.test');
  await quiet(backend);
  // Die erste faellt aus, und die zweite leitet um
  ({ backend, net, config } = await connected('http://seerr2.test'));
  net.down.add('seerr.test');
  net.redirect.set('seerr2.test', 'https://seerr2.test');
  assert.deepEqual(await check(backend), ['connected', 'failover', 'http://seerr.test', 'https://seerr2.test', 'https://seerr2.test', 'http://seerr.test']);
  assert.equal(config.getSeerr().lastUrl, 'https://seerr2.test');
  // Wirklich abgelaufen: es bleibt bei der Adresse, unter der man sich neu anmeldet
  ({ backend, net, config } = await connected());
  net.redirect.set('seerr.test', 'https://seerr.test');
  net.seerr.session = false;
  assert.deepEqual(await check(backend), ['unauthorized', null]);
  assert.equal(config.getSeerr().url, 'http://seerr.test');
});

test('Fuehrt die zweite Adresse von Seerr zu einem anderen Rechner, geht die Sitzung nicht mit: nach einem Ausfall meldet man sich dort neu an, ohne Ausfall bleibt die benutzte', async () => {
  const { backend, net, config } = make();
  await login(backend, 'anna');
  const signIn = () => backend.seerrConnect({ url: 'http://seerr.test', username: 'anna', password: 'pw' });
  await signIn();
  await backend.seerrSetAlternate({ url: 'http://seerr2.test' });
  const leaked = () => net.log.filter((l) => l.host === 'seerr3.test' && l.cookie);
  net.redirect.set('seerr2.test', 'http://seerr3.test');
  net.down.add('seerr.test');
  assert.deepEqual((await backend.seerrCheck()).seerr, { state: 'unauthorized', reason: 'moved', detail: 'http://seerr3.test', switched: 'failover', address: 'http://seerr2.test' });
  assert.deepEqual(leaked(), []);
  // Die Oberflaeche nennt beim erneuten Anmelden immer die erste Adresse
  await signIn();
  assert.deepEqual([config.getSeerr().url, config.getSeerr().alternateUrl, backend.seerr.baseUrl], ['http://seerr.test', 'http://seerr3.test', 'http://seerr3.test']);
  assert.equal((await backend.seerrCheck()).seerr.state, 'connected');
  // Die erste ist wieder da, fuehrt aber anderswohin: sie anzunehmen hiesse, sich neu anzumelden
  net.down.clear();
  net.redirect.set('seerr.test', 'http://seerr4.test');
  assert.equal(await backend.settleConnection('seerr'), null);
  assert.deepEqual([(await backend.seerrCheck()).seerr.state, backend.seerr.baseUrl], ['connected', 'http://seerr3.test']);
  // Nun fuehrt auch die benutzte anderswohin: es bleibt bei ihr, statt dass jede Pruefung zwischen den beiden wechselt
  net.redirect.set('seerr3.test', 'http://seerr5.test');
  for (let i = 0; i < 3; i++) assert.deepEqual((await backend.seerrCheck()).seerr, { state: 'unauthorized', reason: 'moved', detail: 'http://seerr5.test' });
  assert.equal(backend.seerr.baseUrl, 'http://seerr3.test');
  assert.deepEqual(net.log.filter((l) => ['seerr4.test', 'seerr5.test'].includes(l.host) && l.cookie), []);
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
