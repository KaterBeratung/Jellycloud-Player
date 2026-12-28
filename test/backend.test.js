'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { createBackend } = require('../src/shared/backend');
const { ConfigCore } = require('../src/shared/config-core');
const { JellyfinError } = require('../src/shared/jellyfin');
const { SeerrError } = require('../src/shared/seerr');
const AppLanguage = require('../src/shared/app-language');

/** Konfiguration im Speicher mit "plain:"-Kodierung, wie in der Web-Fassung ohne sicheren Speicher. */
function memoryConfig(initial = null) {
  const store = { text: initial };
  const codec = { encode: (t) => `plain:${Buffer.from(t, 'utf8').toString('base64')}`, decode: (s) => (s.startsWith('plain:') ? Buffer.from(s.slice(6), 'base64').toString('utf8') : null) };
  let n = 0;
  const env = { uuid: () => `dev-${++n}`, hashId: (t) => Buffer.from(t).toString('hex').slice(-12) };
  const io = { read: () => store.text, write: (t) => (store.text = t), backupCorrupt: () => (store.corrupt = store.text) };
  return { config: new ConfigCore(io, codec, env), store, make: (text) => new ConfigCore({ ...io, read: () => text }, codec, env) };
}

const json = (status, body) => ({ ok: status >= 200 && status < 300, status, headers: { get: (k) => (k.toLowerCase() === 'content-type' ? 'application/json' : null) }, json: async () => body, text: async () => JSON.stringify(body) });

/** Kleiner Jellyfin-Ersatz hinter fetch; `log` hat alle Aufrufe, `devices` je Pfad die Geraetekennung der letzten Anfrage. */
function fakeFetch({ qc = true, endpoint = { IsLocal: false, IsInNetwork: false }, me = null } = {}) {
  const log = [];
  const devices = {};
  const fetch = async (url, init = {}) => {
    const u = new URL(url);
    log.push(`${init.method ?? 'GET'} ${u.pathname}`);
    devices[u.pathname] = /DeviceId="([^"]*)"/.exec(init.headers?.Authorization ?? '')?.[1];
    if (u.pathname === '/System/Info/Public') return json(200, { Id: 'srv', ServerName: 'Testserver', Version: '10.10.3' });
    if (u.pathname === '/Users/AuthenticateByName') {
      const b = JSON.parse(init.body);
      return b.Pw === 'geheim' ? json(200, { AccessToken: 'tok-1', User: { Id: `u-${b.Username}`, Name: b.Username }, ServerId: 'srv' }) : json(401, { Message: 'no' });
    }
    if (u.pathname === '/QuickConnect/Enabled') return json(200, qc);
    if (u.pathname === '/QuickConnect/Initiate') return json(200, { Secret: 's3', Code: '123456' });
    if (u.pathname === '/QuickConnect/Connect') return json(200, { Authenticated: true });
    if (u.pathname === '/Users/AuthenticateWithQuickConnect') return json(200, { AccessToken: 'tok-qc', User: { Id: 'u2', Name: 'Handy' }, ServerId: 'srv' });
    if (u.pathname === '/System/Endpoint') return json(200, endpoint);
    if (u.pathname === '/Sessions/Capabilities/Full' || u.pathname === '/Sessions/Logout') return json(204, null);
    if (u.pathname === '/Users/Me') return me?.() ?? json(200, { Id: 'u1', Policy: { IsAdministrator: false } });
    if (u.pathname === '/System/Configuration') return json(200, {});
    return json(404, {});
  };
  return { fetch, log, devices };
}

function make(opts = {}) {
  const mem = memoryConfig();
  const calls = { settings: [] };
  const net = fakeFetch(opts);
  const backend = createBackend({
    config: mem.config,
    fetch: net.fetch,
    appVersion: () => '9.9.9',
    locale: () => 'de-DE',
    deviceName: 'Testgeraet',
    extraState: () => ({ platform: 'web', mpv: null }),
    onSettings: (patch, s) => calls.settings.push({ patch, s })
  });
  return { backend, mem, net, calls };
}

test('Zustand vor der Anmeldung: nicht angemeldet, Version, Sprache, Zusatzfelder, keine Tokens', () => {
  const { backend } = make();
  const s = backend.publicState();
  assert.equal(s.loggedIn, false);
  assert.equal(s.appVersion, '9.9.9');
  assert.equal(s.locale, 'de-DE');
  assert.equal(s.platform, 'web');
  assert.deepEqual(s.servers, []);
  assert.equal(s.settings.player.skipDelay, 5, 'Standardeinstellungen sind da');
});

test('Anmeldung mit Passwort: Konto wird gemerkt, Token nur kodiert abgelegt, Zustand zeigt keine Tokens', async () => {
  const { backend, mem, net } = make();
  const s = await backend.login({ url: 'http://jf.test:8096', username: 'anna', password: 'geheim' });
  assert.equal(s.loggedIn, true);
  assert.equal(s.servers.length, 1);
  assert.equal(s.servers[0].name, 'Testserver');
  assert.equal(s.servers[0].token, undefined, 'die Oberflaeche bekommt nie ein Token');
  const saved = JSON.parse(mem.store.text);
  assert.ok(saved.servers[0].token.startsWith('plain:') && !saved.servers[0].token.includes('tok-1'), 'kodiert, nicht im Klartext');
  assert.equal(saved.activeServerId, saved.servers[0].id);
  assert.ok(net.log.includes('POST /Sessions/Capabilities/Full'), 'meldet seine Faehigkeiten');
  assert.equal(backend.client.userId, 'u-anna');
  assert.match(backend.client.authHeader(), /Device="Testgeraet".*Version="9.9.9".*Token="tok-1"/);
});

test('Falsches Passwort: Fehler mit status 401, nichts wird gespeichert', async () => {
  const { backend, mem } = make();
  await assert.rejects(() => backend.login({ url: 'http://jf.test:8096', username: 'anna', password: 'falsch' }), (e) => e instanceof JellyfinError && e.status === 401);
  assert.equal(backend.publicState().loggedIn, false);
  assert.equal(JSON.parse(mem.store.text).servers.length, 0);
});

test('Quick Connect: Start liefert Code, Abfrage meldet an; ohne Quick Connect gibt es eine verstaendliche Meldung', async () => {
  const a = make();
  const st = await a.backend.quickConnectStart('http://jf.test:8096');
  assert.deepEqual({ code: st.code, secret: st.secret, name: st.name }, { code: '123456', secret: 's3', name: 'Testserver' });
  const done = await a.backend.quickConnectPoll(st);
  assert.equal(done.done, true);
  assert.equal(done.state.loggedIn, true);
  assert.equal(done.state.servers[0].userName, 'Handy');
  const { devices } = a.net;
  assert.ok(devices['/QuickConnect/Initiate']);
  assert.equal(devices['/QuickConnect/Connect'], devices['/QuickConnect/Initiate']);
  assert.equal(devices['/Users/AuthenticateWithQuickConnect'], devices['/QuickConnect/Initiate'], 'die Anmeldung gehoert dem Geraet, das den Code holte');
  const b = make({ qc: false });
  await assert.rejects(() => b.backend.quickConnectStart('http://jf.test:8096'), /Quick Connect/);
});

test('api(): nur freigegebene Methoden, nur mit Anmeldung', async () => {
  const { backend } = make();
  await assert.rejects(() => backend.api('getMe', []), (e) => e.status === 401, 'ohne Anmeldung: 401');
  await assert.rejects(() => backend.api('request', ['GET', '/x']), /Unbekannte Methode/, 'interne Methoden sind gesperrt');
  await assert.rejects(() => backend.api('constructor', []), /Unbekannte Methode/);
  await backend.login({ url: 'http://jf.test:8096', username: 'anna', password: 'geheim' });
  assert.equal((await backend.api('getMe', [])).Id, 'u1', 'der Aufruf geht durch');
});

test('Abmelden und Serverwechsel', async () => {
  const { backend, mem } = make();
  await backend.login({ url: 'http://jf.test:8096', username: 'anna', password: 'geheim' });
  const id1 = JSON.parse(mem.store.text).activeServerId;
  await backend.login({ url: 'http://jf.test:8096', username: 'bert', password: 'geheim' });
  assert.equal(backend.publicState().servers.length, 2);
  const s = backend.switchServer(id1);
  assert.equal(s.loggedIn, true);
  assert.equal(s.activeServerId, id1);
  assert.throws(() => backend.switchServer('gibtsnicht'), (e) => e.code === 'NO_PROFILE');
  // Die Anmeldung eines Profils laesst sich nicht mehr lesen (etwa nach dem Umzug auf einen anderen Rechner): es ist trotzdem das aktive und meldet sich neu an
  const readable = mem.config.data.servers[0].token;
  mem.config.data.servers[0].token = 'unlesbar';
  const unread = backend.switchServer(id1);
  assert.deepEqual([unread.activeServerId, unread.loggedIn], [id1, false]);
  mem.config.data.servers[0].token = readable;
  assert.equal(backend.switchServer(id1).loggedIn, true);
  const out = await backend.logout();
  assert.equal(out.servers.length, 1, 'das aktive Konto ist weg, das andere bleibt');
  assert.equal(out.loggedIn, true, 'und ist jetzt aktiv');
  const out2 = await backend.logout();
  assert.equal(out2.loggedIn, false);
  assert.equal(out2.servers.length, 0);
});

test('Ein neuer Start mit gespeicherter Konfiguration ist sofort angemeldet', async () => {
  const first = make();
  await first.backend.login({ url: 'http://jf.test:8096', username: 'anna', password: 'geheim' });
  const text = first.mem.store.text;
  const again = createBackend({ config: first.mem.make(text), fetch: fakeFetch().fetch, appVersion: () => '1', locale: () => 'de' });
  again.activateServer(JSON.parse(text).activeServerId);
  assert.equal(again.publicState().loggedIn, true);
  assert.equal(again.client.token, 'tok-1', 'das Token wird wieder entschluesselt');
});

test('Einstellungen: Update-Quelle und Discord-Werte werden bereinigt, der Haken meldet jede Aenderung', () => {
  const { backend, calls } = make();
  const s = backend.setSettings({ general: { updateSource: 'https://boese.example', updateCustom: true, autostart: true }, discord: { clientId: 'ab12c3', name: 'x'.repeat(300) } });
  assert.equal(s.general.updateSource, undefined);
  assert.equal(s.general.autostart, true);
  assert.equal(s.discord.clientId, '123');
  assert.equal(s.discord.name.length, 128);
  assert.equal(calls.settings.length, 1);
  backend.resetSettings();
  assert.equal(calls.settings.at(-1).patch, null, 'Zuruecksetzen meldet patch = null');
  assert.equal(backend.publicState().settings.general.autostart, false);
});

test('Bitratengrenze: kurz zwischengespeichert, "force" holt neu, Abmelden verwirft sie', async () => {
  const { backend, net } = make({ endpoint: { IsLocal: false, IsInNetwork: false } });
  assert.equal(await backend.streamingLimits(), null, 'ohne Anmeldung nichts');
  await backend.login({ url: 'http://jf.test:8096', username: 'anna', password: 'geheim' });
  await backend.refreshLimits(true);
  const n1 = net.log.filter((l) => l.endsWith('/System/Endpoint')).length;
  await backend.streamingLimits(false);
  await backend.streamingLimits(false);
  assert.equal(net.log.filter((l) => l.endsWith('/System/Endpoint')).length, n1, 'zwischengespeichert');
  await backend.streamingLimits(true);
  assert.ok(net.log.filter((l) => l.endsWith('/System/Endpoint')).length > n1, 'force holt neu');
  await backend.logout();
  assert.equal(backend.limits, null);
});

/** Jellyfin- und Seerr-Ersatz hinter einem fetch: Seerr meldet mit dem Jellyfin-Konto an (Passwort "geheim") und liefert das Cookie connect.sid. */
function seerrFetch(state = { expired: false }) {
  const jf = fakeFetch();
  const log = [];
  const fetch = async (url, init = {}) => {
    const u = new URL(url);
    if (!u.pathname.startsWith('/api/v1/')) return jf.fetch(url, init);
    log.push({ path: u.pathname, cookie: init.headers?.Cookie ?? null, key: init.headers?.['X-Api-Key'] ?? null });
    if (u.pathname === '/api/v1/status') return json(200, { version: '2.0.0' });
    if (u.pathname === '/api/v1/auth/jellyfin') {
      if (state.hold) await state.hold; // langsame Anmeldung (Wettlauf mit einem Profilwechsel)
      const b = JSON.parse(init.body);
      if (b.password !== 'geheim') return json(401, { message: 'no' });
      const r = json(200, { id: 7, displayName: `Seerr-${b.username}`, jellyfinUserId: `jf-${b.username}` });
      r.headers = { get: (k) => (k.toLowerCase() === 'set-cookie' ? `connect.sid=SID-${b.username}; Path=/; HttpOnly` : k.toLowerCase() === 'content-type' ? 'application/json' : null) };
      return r;
    }
    if (state.expired) return json(403, { message: 'no' });
    const who = /connect\.sid=SID-(\w+)/.exec(init.headers?.Cookie ?? '')?.[1];
    if (u.pathname === '/api/v1/auth/me') return who ? json(200, { id: 7, displayName: `Seerr-${who}`, jellyfinUserId: state.identity?.[who] ?? `jf-${who}`, permissions: 32 }) : json(403, {});
    if (u.pathname === '/api/v1/auth/logout') return json(200, { status: 'ok' });
    if (u.pathname === '/api/v1/search') return json(200, { results: [], totalPages: 1 });
    return json(404, {});
  };
  return { fetch, log, jf };
}

test('Seerr je Profil: nur mit dem Jellyfin-Konto, ohne Profil keine Verbindung, Profilwechsel nimmt das eigene Seerr; eine abgelaufene Sitzung wird SEERR_AUTH', async () => {
  const state = { expired: false };
  const net = seerrFetch(state);
  const mem = memoryConfig();
  const b = createBackend({ config: mem.config, fetch: net.fetch, appVersion: () => '1', locale: () => 'de' });
  await assert.rejects(() => b.seerrSearch('x', 1), (e) => e instanceof SeerrError && /nicht verbunden/.test(e.message));
  await assert.rejects(() => b.seerrConnect({ url: 'http://seerr.test:5055', username: 'anna', password: 'geheim' }), /Zuerst bei Jellyfin anmelden/, 'ohne Profil');
  await b.login({ url: 'http://jf.test:8096', username: 'anna', password: 'geheim' });
  const anna = mem.config.data.activeServerId;
  const s = await b.seerrConnect({ url: 'http://seerr.test:5055', username: 'anna', password: 'geheim' });
  assert.deepEqual(s.seerr, { url: 'http://seerr.test:5055', userName: 'anna', userId: s.seerr.userId }, 'kein Zugangsdatum in der Oberflaeche; gemerkt ist das Jellyfin-Konto der Anmeldung');
  const saved = JSON.parse(mem.store.text);
  assert.ok(!('seerr' in saved), 'nicht mehr fuer das ganze Geraet');
  assert.equal(saved.servers[0].seerr.jellyfinUserId, 'jf-anna', 'die Jellyfin-Kennung von Seerr ist gemerkt');
  assert.ok(saved.servers[0].seerr.secret.startsWith('plain:') && !mem.store.text.includes('SID-anna'), 'die Sitzung nur kodiert');
  assert.ok(await b.seerrSearch('matrix', 1));
  assert.equal(net.log.at(-1).cookie, 'connect.sid=SID-anna');
  assert.equal(net.log.at(-1).key, null, 'nie ein API-Schluessel');
  // Ein zweites Profil hat kein Seerr; zurueck zum ersten: wieder verbunden
  await b.login({ url: 'http://jf.test:8096', username: 'bert', password: 'geheim' });
  assert.equal(b.publicState().seerr, null);
  assert.equal(b.publicState().seerrAddress, 'http://seerr.test:5055', 'die zuletzt verwendete Adresse ist vorbelegt (keine Zugangsdaten)');
  assert.equal(b.seerr, null);
  await assert.rejects(() => b.seerrSearch('x', 1), /nicht verbunden/);
  b.switchServer(anna);
  assert.equal(b.publicState().seerr.userName, 'anna');
  await b.seerrSearch('matrix', 1);
  assert.equal(net.log.at(-1).cookie, 'connect.sid=SID-anna');
  // Sitzung abgelaufen: SEERR_AUTH, nicht die Jellyfin-Anmeldung
  state.expired = true;
  await assert.rejects(() => b.seerrSearch('matrix', 1), (e) => e.code === 'SEERR_AUTH' && e.status === 0);
  const off = await b.seerrDisconnect();
  assert.equal(off.seerr, null);
  assert.equal(off.seerrAddress, 'http://seerr.test:5055', 'die Adresse bleibt vorbelegt');
  await assert.rejects(() => b.seerrConnect({ url: 'http://seerr.test:5055', username: 'anna', password: 'falsch' }), /Anmeldung bei Seerr abgelehnt/);
  assert.equal(b.publicState().seerr, null, 'eine abgelehnte Anmeldung verbindet nicht');
  // Abmelden: das naechste Profil bringt sein eigenes (keines) mit; nach dem letzten gibt es kein Seerr mehr
  state.expired = false;
  await b.seerrConnect({ url: 'http://seerr.test:5055', username: 'anna', password: 'geheim' });
  await b.logout();
  assert.equal(b.seerr, null, 'bert hat kein Seerr');
  await b.seerrConnect({ url: 'http://seerr.test:5055', username: 'bert', password: 'geheim' });
  assert.ok(b.seerr);
  await b.logout();
  assert.equal(b.seerr, null, 'ohne Profil auch kein Seerr');
  await assert.rejects(() => b.seerrSearch('x', 1), /nicht verbunden/);
});

test('Seerr ohne Passwort (Quick Connect): nur https oder Heimnetz, genau ein Code, die Sitzung muss dem Konto des Profils gehoeren', async () => {
  const qc = { authorized: [], initiates: 0, as: 'anna', status: 200 };
  const net = seerrFetch({ expired: false, identity: { anna: 'u-anna', bert: 'u-bert' } });
  const fetch = async (url, init = {}) => {
    const u = new URL(url);
    if (u.pathname === '/QuickConnect/Authorize') {
      if (qc.moved) return json(307, null);
      qc.authorized.push({ code: u.searchParams.get('code'), userId: u.searchParams.get('userId') });
      return json(200, true);
    }
    if (u.pathname === '/api/v1/auth/jellyfin/quickconnect/initiate') {
      qc.initiates++;
      return qc.status === 200 ? json(200, { code: '654321', secret: 'deadbeef00112233' }) : json(qc.status, {});
    }
    if (u.pathname === '/api/v1/auth/jellyfin/quickconnect/authenticate') {
      assert.equal(JSON.parse(init.body).secret, 'deadbeef00112233', 'das Geheimnis aus Schritt 1');
      if (!qc.authorized.length) return json(401, {});
      const r = json(200, { id: 7 });
      r.headers = { get: (k) => (k.toLowerCase() === 'set-cookie' ? `connect.sid=SID-${qc.as}; Path=/` : k.toLowerCase() === 'content-type' ? 'application/json' : null) };
      return r;
    }
    return net.fetch(url, init);
  };
  const mem = memoryConfig();
  const b = createBackend({ config: mem.config, fetch, appVersion: () => '1', locale: () => 'de' });
  await assert.rejects(() => b.seerrConnectQuick({ url: 'https://seerr.example.com' }), /Zuerst bei Jellyfin anmelden/);
  await b.login({ url: 'https://jf.example.com', username: 'anna', password: 'geheim' });
  // Oeffentliche http-Adresse, Jellyfin nicht im Heimnetz: kein Code wird angefordert, der Weg mit Passwort bleibt
  await assert.rejects(() => b.seerrConnectQuick({ url: 'http://seerr.example.com' }), (e) => e.code === 'QC_notAllowed');
  assert.equal(qc.initiates, 0, 'ohne https oder Heimnetz kein Code');
  // https: verbunden, genau ein Code, bestaetigt mit dem Konto des Profils
  const s = await b.seerrConnectQuick({ url: 'https://seerr.example.com' });
  assert.deepEqual(s.seerr, { url: 'https://seerr.example.com', userName: 'anna', userId: s.seerr.userId });
  assert.equal(qc.initiates, 1);
  assert.deepEqual(qc.authorized, [{ code: '654321', userId: 'u-anna' }], 'genau der eben angeforderte Code, einmal, fuer das Konto des Profils');
  assert.ok(!mem.store.text.includes('654321') && !mem.store.text.includes('deadbeef'), 'Code und Geheimnis werden nicht gespeichert');
  // Private Seerr-Adresse (Heimnetz) geht auch ueber http
  await b.seerrDisconnect();
  await b.seerrConnectQuick({ url: 'http://192.168.1.20:5055' });
  assert.equal(b.publicState().seerr.url, 'http://192.168.1.20:5055');
  // Fremdes Konto: Sitzung verworfen und abgemeldet, nichts gespeichert
  await b.seerrDisconnect();
  qc.as = 'bert';
  await assert.rejects(() => b.seerrConnectQuick({ url: 'https://seerr.example.com' }), (e) => e.code === 'QC_foreignAccount');
  assert.equal(b.publicState().seerr, null, 'eine fremde Sitzung verbindet nicht');
  assert.ok(net.log.some((l) => l.path === '/api/v1/auth/logout' && l.cookie === 'connect.sid=SID-bert'), 'und wird bei Seerr abgemeldet');
  // Jellyfin ist umgezogen: das sagt die Antwort, damit die Oberflaeche mitgeht und noch einmal fragt (askServer)
  qc.as = 'anna';
  qc.moved = true;
  await assert.rejects(() => b.seerrConnectQuick({ url: 'https://seerr.example.com' }), (e) => e.status === 307 && !e.code);
  qc.moved = false;
  // Seerr ohne diesen Weg (aelter als 3.4): Hinweis auf den Weg mit Passwort
  qc.status = 404;
  await assert.rejects(() => b.seerrConnectQuick({ url: 'https://seerr.example.com' }), (e) => e.code === 'QC_unsupported' && /Konto und Passwort/.test(e.message));
});

test('Seerr: wird waehrend der Anmeldung das Profil gewechselt, bekommt keines die Sitzung (kein Seerr beim falschen Profil)', async () => {
  let release;
  const state = { expired: false, hold: new Promise((r) => (release = r)) };
  const mem = memoryConfig();
  const b = createBackend({ config: mem.config, fetch: seerrFetch(state).fetch, appVersion: () => '1', locale: () => 'de' });
  await b.login({ url: 'http://jf.test:8096', username: 'anna', password: 'geheim' });
  const anna = mem.config.data.activeServerId;
  await b.login({ url: 'http://jf.test:8096', username: 'bert', password: 'geheim' });
  const bert = mem.config.data.activeServerId;
  const running = b.seerrConnect({ url: 'http://seerr.test:5055', username: 'bert', password: 'geheim' });
  await new Promise((r) => setTimeout(r, 10));
  b.switchServer(anna);
  release();
  await assert.rejects(() => running, /Profil wurde inzwischen gewechselt/);
  assert.equal(mem.config.getSeerr(anna), null, 'anna hat nichts bekommen');
  assert.equal(mem.config.getSeerr(bert), null, 'bert auch nicht');
  assert.equal(b.seerr, null);
});

test('Profilgrenze: ein fuenftes Profil wird nach der Anmeldung abgelehnt (PROFILE_LIMIT), die neue Sitzung am Server wieder abgemeldet; ein gemerktes darf', async () => {
  const { backend, mem, net } = make();
  for (const u of ['a', 'b', 'c', 'd']) await backend.login({ url: 'http://jf.test:8096', username: u, password: 'geheim' });
  const active = mem.config.data.activeServerId;
  const logouts = net.log.filter((l) => l === 'POST /Sessions/Logout').length;
  await assert.rejects(() => backend.login({ url: 'http://jf.test:8096', username: 'e', password: 'geheim' }), (e) => e.code === 'PROFILE_LIMIT');
  assert.equal(net.log.filter((l) => l === 'POST /Sessions/Logout').length, logouts + 1, 'die eben erhaltene Sitzung ist am Server abgemeldet');
  assert.equal(JSON.parse(mem.store.text).servers.length, 4, 'nichts gespeichert');
  assert.equal(mem.config.data.activeServerId, active, 'das aktive Profil bleibt');
  assert.equal(backend.client.userId, 'u-d', 'und seine Verbindung auch');
  await assert.rejects(async () => {
    await backend.quickConnectPoll(await backend.quickConnectStart('http://jf.test:8096'));
  }, (e) => e.code === 'PROFILE_LIMIT', 'auch ueber Quick Connect');
  await backend.login({ url: 'http://jf.test:8096', username: 'a', password: 'geheim' });
  assert.equal(backend.client.userId, 'u-a', 'ein gemerktes Profil meldet sich neu an');
});

test('Profilgrenze und abgelaufenes aktives Profil: auch ueber Quick Connect tritt das angemeldete Konto an seine Stelle', async () => {
  let answer = null;
  const { backend, mem } = make({ me: () => answer });
  for (const u of ['a', 'b', 'c', 'd']) await backend.login({ url: 'http://jf.test:8096', username: u, password: 'geheim' });
  answer = json(401, {});
  const done = await backend.quickConnectPoll(await backend.quickConnectStart('http://jf.test:8096'));
  assert.deepEqual(done.state.servers.map((s) => s.userName), ['a', 'b', 'c', 'Handy']);
  assert.equal(mem.config.getServer().userName, 'Handy');
});

test('ConfigCore: defekte Konfiguration wird gesichert statt stumm ueberschrieben, BOM stoert nicht, Neues ergaenzt sich', () => {
  const m = memoryConfig('{kaputt');
  assert.equal(m.store.corrupt, '{kaputt', 'die alte Datei ist gesichert');
  assert.equal(m.config.settings.player.skipDelay, 5);
  const bom = memoryConfig('﻿' + JSON.stringify({ version: 9, deviceId: 'abc', servers: [], settings: { player: { skipIntro: 'auto' } } }));
  assert.equal(bom.config.deviceId, 'abc');
  assert.equal(bom.config.settings.player.skipIntro, 'auto', 'eigene Werte bleiben');
  assert.equal(bom.config.settings.player.skipDelay, 5, 'fehlende Schluessel kommen aus den Standardwerten');
});

test('Verbindungspruefung (Apple 121.1): Cloudflare ohne Server und die Anmeldeseite eines Netzes heissen "nicht erreichbar", 500 "gescheitert"', async () => {
  let answer = null;
  const html = { ok: true, status: 200, headers: { get: (k) => (k.toLowerCase() === 'content-type' ? 'text/html; charset=utf-8' : null) }, json: async () => { throw new Error('kein JSON'); }, text: async () => '<html>WLAN</html>' };
  const { backend } = make({ me: () => answer });
  await backend.login({ url: 'http://jf.test:8096', username: 'anna', password: 'geheim' });
  const state = async (a) => {
    answer = a;
    return (await backend.checkConnection({ seerr: false })).jellyfin.state;
  };
  assert.equal(await state(null), 'connected');
  assert.equal(await state(json(522, {})), 'unreachable');
  assert.equal(await state(json(503, {})), 'unreachable');
  assert.equal(await state(html), 'unreachable', 'eine Webseite statt des Servers');
  assert.equal(await state(json(200, { Name: 'Portal' })), 'unreachable', 'eine Antwort ohne Kennung');
  assert.equal(await state(json(500, {})), 'failed');
  assert.equal(await state(json(403, {})), 'failed', 'ausserhalb der erlaubten Zeiten: das Konto ist noch angemeldet');
  assert.equal(await state(json(401, {})), 'unauthorized');
});

test('Meldungen in der Sprache der App: beim Start die der Einstellung oder des Systems, danach bei jeder Aenderung', async () => {
  AppLanguage.set('en');
  const { backend } = make({ qc: false });
  const message = () => backend.quickConnectStart('http://jf.test:8096').then(() => '', (e) => e.message);
  assert.equal(await message(), 'Quick Connect ist auf diesem Server nicht aktiviert');
  backend.setSettings({ language: 'en' });
  assert.equal(await message(), 'Quick Connect isn’t enabled on this server');
  backend.resetSettings();
  assert.equal(await message(), 'Quick Connect ist auf diesem Server nicht aktiviert');
});
