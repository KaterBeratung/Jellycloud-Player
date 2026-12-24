'use strict';
// Bitratensteuerung (Plan P21, src/shared/bitrate.js). Die Faelle 1 bis 13, 19 bis 21 stammen aus BitrateRulesTests der Apple-App (Werte aus dem Auftrag
// des Nutzers, Grenze 15 Mbit/s, und aus Messungen an Jellyfin 12.4). Nicht uebernommen: die drei Faelle zum verlustfreien Ton (FLAC gibt es hier nicht:
// Windows dekodiert mit mpv selbst, Android erst nach dem Geraetetest Q7) und die zwei zu kleineren Aufloesungen beim Neukodieren (fittingLimits, hier
// nicht gebaut). Die Schnittstellennamen der Apple-Geraete (utun, pdp_ip ...) gibt es unter Windows und Android nicht; an ihrer Stelle steht die
// Verbindungsart (Mobilfunk).
const test = require('node:test');
const assert = require('node:assert/strict');
const B = require('../src/shared/bitrate');
const { JellyfinClient, withoutAccessToken } = require('../src/shared/jellyfin');
const { buildDeviceProfile } = require('../src/main/profile');

const MBIT = 1_000_000;

/** Die Obergrenze, wie Player und Detailseite sie bilden: die Wahl (0 = Automatisch), dann die Grenze des Servers. */
const ceiling = ({ quality, serverLimit = null, sourceMbps = 80 }) =>
  B.bitrateCeiling({ chosenMbps: quality, serverLimit, sourceBitrate: sourceMbps == null ? null : sourceMbps * MBIT });

// ---------- Extern: die Grenze des Servers hat Vorrang ----------

test('1 Extern, Grenze des Servers 15 Mbit/s (Tabelle des Nutzers)', () => {
  for (const [quality, expected] of [
    [0, 15], // Automatisch: genau die Grenze (Original 80)
    [40, 15],
    [20, 15],
    [15, 15],
    [8, 8],
    [2, 2]
  ]) {
    assert.equal(ceiling({ quality, serverLimit: 15 * MBIT }), expected * MBIT, `Wahl ${quality}`);
  }
});

test('2 Extern: keine Wahl der App fuehrt ueber die Grenze des Servers', () => {
  for (const quality of [0, 1, 2, 4, 5, 8, 10, 20, 40, 120, 400, 2000]) {
    for (const limit of [1_500_000, 11_500_000, 15_000_000, 100_000_000]) {
      for (const sourceMbps of [null, 4, 80, 600]) assert.ok(ceiling({ quality, serverLimit: limit, sourceMbps }) <= limit, `${quality}/${limit}/${sourceMbps}`);
    }
  }
});

test('3 Eine Grenze mit Nachkommastellen gilt genau (11,5 Mbit/s)', () => {
  assert.equal(ceiling({ quality: 20, serverLimit: 11_500_000 }), 11_500_000);
  assert.equal(ceiling({ quality: 0, serverLimit: 11_500_000 }), 11_500_000);
});

test('4 Der Server nennt 0 fuer "keine Grenze": dann gilt die Wahl der App', () => {
  assert.equal(ceiling({ quality: 40, serverLimit: 0 }), 40 * MBIT);
  assert.equal(ceiling({ quality: 40, serverLimit: null }), 40 * MBIT);
});

// ---------- Heimnetz: kein eigenes Maximum ----------

test('5 Heimnetz, Automatisch: die Obergrenze liegt nie unter der Datenrate der Datei', () => {
  for (const sourceMbps of [null, 1, 15, 63, 80, 144, 399, 400, 401, 500, 900]) {
    const v = ceiling({ quality: 0, sourceMbps });
    assert.ok(v >= (sourceMbps ?? 0) * MBIT, `${sourceMbps}`);
    assert.ok(v >= 400 * MBIT);
    assert.ok(v <= Math.floor(2147483647 / 2), 'der Server rechnet mit 32-Bit-Zahlen');
  }
});

test('6 Heimnetz: eine von Hand gewaehlte niedrigere Stufe gilt', () => {
  for (const quality of [2, 4, 8, 20, 40]) assert.equal(ceiling({ quality }), quality * MBIT);
});

test('7 Automatisch ausserhalb (Apple-App 122.1): genau die Grenze des Servers, ohne Grenze keine; eine Wahl darueber gilt als Automatisch', () => {
  assert.equal(B.planBitrate({ quality: 0, network: { home: false, limitBps: 11 * MBIT } }).ceiling, 11 * MBIT);
  assert.equal(B.planBitrate({ quality: 0, network: { home: false, limitBps: 0 }, sourceBitrate: 80 * MBIT }).ceiling, B.unlimitedBitrate(80 * MBIT), 'ohne Grenze auch unterwegs keine');
  assert.equal(B.effectiveQuality(40, 15 * MBIT), 0, 'ueber der Grenze: Automatisch');
  assert.equal(B.effectiveQuality(12, 11_500_000), 0, 'auch knapp darueber');
  assert.equal(B.effectiveQuality(15, 15 * MBIT), 15, 'genau die Grenze bleibt eine Stufe');
  assert.equal(B.effectiveQuality(8, 15 * MBIT), 8);
  assert.equal(B.effectiveQuality(40, null), 40, 'ohne Grenze gilt jede Wahl');
  assert.equal(B.effectiveQuality('x', 15 * MBIT), 0);
  assert.deepEqual([B.exceedsLimit(0, 15 * MBIT), B.exceedsLimit(16, 15 * MBIT), B.exceedsLimit(16, 0), B.exceedsLimit(16, null)], [false, true, false, false]);
});

// ---------- Heimnetz oder extern ----------

test('8 Sagt der Server "nicht im Heimnetz", ist die Verbindung extern, gleich was die App sieht', () => {
  for (const addressLooksLocal of [true, false]) {
    for (const viaLocalInterface of [true, false, null]) {
      for (const homeAddressAnswers of [true, false]) assert.equal(B.isHome({ serverInNetwork: false, addressLooksLocal, viaLocalInterface, homeAddressAnswers }), false);
    }
  }
});

test('9 Private Adresse: Heimnetz, ausser ueber Mobilfunk; ohne Antwort des Servers bleibt es beim Heimnetz', () => {
  assert.equal(B.isHome({ serverInNetwork: true, addressLooksLocal: true, viaLocalInterface: true }), true);
  assert.equal(B.isHome({ serverInNetwork: true, addressLooksLocal: true, viaLocalInterface: false }), false);
  assert.equal(B.isHome({ serverInNetwork: null, addressLooksLocal: true, viaLocalInterface: null }), true);
  assert.equal(B.isHome({ serverInNetwork: null, addressLooksLocal: true, viaLocalInterface: false }), false);
});

test('10 (statt der Schnittstellennamen) Unbekannte Verbindungsart zaehlt wie das Netz vor Ort, Mobilfunk nie', () => {
  assert.equal(B.isHome({ serverInNetwork: true, addressLooksLocal: true, viaLocalInterface: null }), true, 'Windows kennt die Schnittstelle nicht');
  assert.equal(B.isHome({ serverInNetwork: true, addressLooksLocal: false, viaLocalInterface: false, homeAddressAnswers: true }), true, 'die Probe selbst laesst die Pruefung ueber Mobilfunk gar nicht zu (getStreamingLimits)');
});

test('11 Oeffentliche Adresse: die Einstufung des Servers allein reicht nicht (Reverse Proxy), es braucht die Heimadresse', () => {
  assert.equal(B.isHome({ serverInNetwork: true, addressLooksLocal: false, viaLocalInterface: true, homeAddressAnswers: false }), false);
  assert.equal(B.isHome({ serverInNetwork: true, addressLooksLocal: false, viaLocalInterface: true, homeAddressAnswers: true }), true);
  assert.equal(B.isHome({ serverInNetwork: null, addressLooksLocal: false, viaLocalInterface: null, homeAddressAnswers: false }), false);
});

// ---------- Grenze des Servers nicht lesbar ----------

test('12 Scheitert das Lesen der Grenze, gilt die zuletzt bekannte weiter; "keine Grenze" des Servers gilt auch gegen eine fruehere', () => {
  assert.equal(B.resolveLimit(15_000_000, null), 15_000_000);
  assert.equal(B.resolveLimit(undefined, 15_000_000), 15_000_000);
  assert.equal(B.resolveLimit(undefined, null), null);
  assert.equal(B.resolveLimit(null, 15_000_000), null);
});

test('13 Grenze lesen wie Jellyfin: die des Kontos, ohne sie die des Servers; nicht lesbar ist nicht "keine"', () => {
  const me = (n) => ({ Policy: { RemoteClientBitrateLimit: n } });
  assert.equal(B.readServerLimit({ me: me(8 * MBIT), config: { RemoteClientBitrateLimit: 15 * MBIT } }), 8 * MBIT, 'Konto 8, Server 15: 8');
  assert.equal(B.readServerLimit({ me: me(20 * MBIT), config: { RemoteClientBitrateLimit: 15 * MBIT } }), 20 * MBIT, 'Konto 20, Server 15: 20 (das Konto hat Vorrang, nicht das Kleinere)');
  assert.equal(B.readServerLimit({ me: me(0), config: { RemoteClientBitrateLimit: 15 * MBIT } }), 15 * MBIT);
  assert.equal(B.readServerLimit({ me: me(0), config: { RemoteClientBitrateLimit: 0 } }), null);
  assert.equal(B.readServerLimit({ me: me(6 * MBIT), config: null }), 6 * MBIT, 'Server-Einstellung nicht lesbar, Konto reicht');
  assert.equal(B.readServerLimit({ me: me(0), config: null }), undefined, 'ohne Konto-Grenze und ohne Server-Einstellung: nicht lesbar');
  assert.equal(B.readServerLimit({ me: null, config: { RemoteClientBitrateLimit: 15 * MBIT } }), undefined, 'Konto nicht lesbar');
  for (const bad of [-5, 'x', NaN, undefined]) assert.equal(B.readServerLimit({ me: me(bad), config: { RemoteClientBitrateLimit: bad } }), null, `Wert ${bad}`);
});

// ---------- Was die Anfrage nennt ----------

test('19 Das Geraeteprofil nennt die Obergrenze; Dateien, die unveraendert laufen, sind nie enger begrenzt', () => {
  const limited = buildDeviceProfile({ maxBitrate: 15 * MBIT, maxAudioChannels: 8 });
  assert.equal(limited.MaxStreamingBitrate, 15 * MBIT);
  assert.ok(limited.MaxStaticBitrate >= 15 * MBIT);
  const unlimited = B.unlimitedBitrate(600 * MBIT);
  const open = buildDeviceProfile({ maxBitrate: unlimited });
  assert.equal(open.MaxStreamingBitrate, unlimited);
  assert.ok(open.MaxStaticBitrate >= unlimited);
});

test('20 Kanaele beim Umwandeln (Android): 8 an einer 7.1-Ausgabe, sonst 6, nie weniger; Windows nach der Tonausgabe', () => {
  for (const [out, expected] of [[2, 6], [0, 6], [6, 6], [7, 6], [8, 8], [12, 8], ['x', 6]]) assert.equal(B.outputChannelLimit(out), expected, `Ausgabe ${out}`);
  assert.equal(buildDeviceProfile({ maxAudioChannels: 8 }).TranscodingProfiles[0].MaxAudioChannels, '8');
  assert.equal(buildDeviceProfile({ maxAudioChannels: 2 }).TranscodingProfiles[0].MaxAudioChannels, '2');
});

test('21 Die Antwort des Servers auf die Frage nach der Verbindung wird gelesen (IsLocal zaehlt nicht)', async () => {
  const stub = (body, status = 200) => async () => ({ ok: status === 200, status, headers: { get: () => 'application/json' }, json: async () => body, text: async () => JSON.stringify(body) });
  const make = (fetch) => new JellyfinClient({ baseUrl: 'http://srv', deviceId: 'd', token: 't', fetch });
  assert.deepEqual(await make(stub({ IsLocal: true, IsInNetwork: false })).getEndpoint(), { inNetwork: false });
  assert.deepEqual(await make(stub({ IsInNetwork: true })).getEndpoint(), { inNetwork: true });
  assert.deepEqual(await make(stub({})).getEndpoint(), { inNetwork: null }, 'aelterer Server ohne das Feld: geantwortet, aber nicht eingestuft');
  assert.equal(await make(stub({ Message: 'x' }, 404)).getEndpoint(), null, 'keine Antwort');
});

// ---------- Weitere Regeln dieser Fassung ----------

test('Adresse dem Namen nach privat: IPv4-Bereiche, .local/.lan/.home.arpa/.internal, Rechnername, IPv6 nur als Adresse', () => {
  for (const u of ['http://10.0.0.5:8096', 'http://127.0.0.1', 'http://192.168.1.2', 'http://172.16.0.1', 'http://172.31.255.1', 'http://169.254.1.1', 'http://nas:8096', 'http://jellyfin.local', 'https://media.lan', 'http://x.home.arpa', 'http://srv.internal', 'http://localhost:8096', 'http://[fd00::1]:8096', 'http://[fe80::1]', 'http://[::1]'])
    assert.equal(B.addressLooksLocal(u), true, u);
  for (const u of ['https://jellyfin.example.com', 'http://172.32.0.1', 'http://172.15.0.1', 'http://8.8.8.8', 'http://100.64.0.1', 'http://fdserver.example.com', 'http://[2001:db8::1]', 'kein url', ''])
    assert.equal(B.addressLooksLocal(u), false, u);
});

test('Private Adresse: IPv4-Bereiche, link-lokal, eigener Rechner, IPv6 privat und als IPv4 in IPv6; oeffentliche nicht', () => {
  for (const a of ['192.168.1.5', '10.1.2.3', '172.20.0.1', '169.254.3.4', '127.0.0.1', '::1', 'fd12::5', 'fe80::1%eth0', '::ffff:192.168.0.10', '[fd00::1]'])
    assert.equal(B.ipIsPrivate(a), true, a);
  for (const a of ['8.8.8.8', '100.64.0.1', '172.32.0.1', '2001:db8::1', '::ffff:8.8.8.8', 'jf.example.int', '', null]) assert.equal(B.ipIsPrivate(a), false, String(a));
});

test('DNS: ein Name mit privater Adresse gilt als Heimnetz (".int", Split-DNS); oeffentlich, Fehler, Frist und IP-Adressen nicht', async () => {
  const asked = [];
  const dns = (map) => async (host) => (asked.push(host), map[host] ?? Promise.reject(new Error('ENOTFOUND')));
  assert.equal(await B.hostResolvesLocal('https://jellyfin.home.int', dns({ 'jellyfin.home.int': ['192.168.1.5'] })), true);
  assert.equal(await B.hostResolvesLocal('https://jf.example.com', dns({ 'jf.example.com': ['2001:db8::1', '10.0.0.7'] })), true, 'eine private Adresse reicht');
  assert.equal(await B.hostResolvesLocal('https://jf.example.com', dns({ 'jf.example.com': ['93.184.216.34'] })), false, 'von unterwegs: oeffentlich');
  assert.equal(await B.hostResolvesLocal('https://unbekannt.int', dns({})), false, 'nicht aufloesbar');
  assert.equal(await B.hostResolvesLocal('https://jf.example.com', null), false, 'ohne DNS (Browser)');
  asked.length = 0;
  assert.equal(await B.hostResolvesLocal('http://192.168.1.5:8096', dns({})), false, 'IP: nichts aufzuloesen (entscheidet der Name)');
  assert.equal(await B.hostResolvesLocal('http://nas:8096', dns({})), false, 'schon dem Namen nach lokal');
  assert.deepEqual(asked, [], '...dann keine Frage an das DNS');
  const t0 = Date.now();
  assert.equal(await B.hostResolvesLocal('https://langsam.int', () => new Promise(() => {}), { timeoutMs: 50 }), false, 'Frist');
  assert.ok(Date.now() - t0 < 1000);
  assert.equal(await B.hostResolvesLocal('https://kaputt.int', () => { throw new Error('x'); }), false, 'Fehler beim Aufruf');
});

test('Planung: Grenze des Servers nur extern; ohne Transcoding keine eigene Grenze; Automatisch extern ist die Grenze', () => {
  const home = { home: true, limitBps: 0 };
  const remote = { home: false, limitBps: 15 * MBIT };
  assert.equal(B.planBitrate({ quality: 0, network: home, sourceBitrate: 80 * MBIT }).ceiling, B.unlimitedBitrate(80 * MBIT));
  assert.equal(B.planBitrate({ quality: 0, network: { home: true, limitBps: 8 * MBIT } }).ceiling, 400 * MBIT, 'im Heimnetz zaehlt keine Grenze, auch wenn eine mitkaeme');
  assert.deepEqual(B.planBitrate({ quality: 0, network: remote }), { ceiling: 15 * MBIT, chosenMbps: 0, serverLimit: 15 * MBIT }, 'Automatisch ist die Grenze');
  assert.deepEqual(B.planBitrate({ quality: 8, network: remote }), { ceiling: 8 * MBIT, chosenMbps: 8, serverLimit: 15 * MBIT });
  assert.equal(B.planBitrate({ quality: 0, network: home }).serverLimit, null, 'im Heimnetz gibt es keine Grenze des Servers');
  assert.equal(B.planBitrate({ quality: 8, allowTranscode: false, network: { home: false, limitBps: 0 } }).ceiling, 400 * MBIT, 'Transcoding aus: die Wahl der App gilt nicht');
  assert.equal(B.planBitrate({ quality: 8, allowTranscode: false, network: remote }).ceiling, 15 * MBIT, '...die Grenze des Servers trotzdem');
  assert.equal(B.planBitrate({ quality: 0, network: null }).ceiling, 400 * MBIT, 'unbekannt: keine eigene Grenze (der Server setzt seine fuer Entfernte selbst durch)');
});

test('Herkunft der Obergrenze fuer das Wiedergabe-Protokoll: Grenze des Servers, Wahl oder keine', () => {
  const origin = (o) => B.ceilingOrigin(B.planBitrate(o));
  const remote = { home: false, limitBps: 15 * MBIT };
  assert.equal(origin({ quality: 0, network: remote }), 'server');
  assert.equal(origin({ quality: 40, network: remote }), 'server', 'eine Wahl darueber kommt nicht zum Zug');
  assert.equal(origin({ quality: 8, network: remote }), 'choice');
  assert.equal(origin({ quality: 8, network: { home: true } }), 'choice');
  assert.equal(origin({ quality: 0, network: { home: true } }), 'none');
  assert.equal(origin({ quality: 8, allowTranscode: false, network: { home: false, limitBps: 0 } }), 'none');
});

test('Qualitaetsmenue des Players: "Automatisch" nennt die Grenze des Servers, darunter nur Stufen bis zu ihr; eine Einstellung ausserhalb kommt dazu', () => {
  const names = (o) => B.qualityChoices(o).map((c) => `${c.name}:${c.mbps}`);
  assert.deepEqual(names({}), ['auto:0', '4k:40', '1080high:20', '1080:8', '720:4', '480:2']);
  assert.equal(B.qualityChoices({})[0].detailMbps, null, 'ohne Grenze nennt Automatisch nichts');
  assert.deepEqual(names({ serverLimit: 15 * MBIT }), ['auto:0', '1080:8', '720:4', '480:2'], 'keine eigene Stufe "Grenze des Servers" mehr');
  assert.equal(B.qualityChoices({ serverLimit: 15 * MBIT })[0].detailMbps, 15, '"Automatisch · bis 15 Mbit/s"');
  assert.deepEqual(names({ serverLimit: 20 * MBIT }), ['auto:0', '1080high:20', '1080:8', '720:4', '480:2'], 'eine Stufe genau an der Grenze bleibt');
  assert.equal(B.qualityChoices({ serverLimit: 11_500_000 })[0].detailMbps, 11.5, 'genaue Angabe');
  assert.deepEqual(names({ serverLimit: 7_500_000 }), ['auto:0', '720:4', '480:2'], '8 Mbit/s laege ueber 7,5');
  assert.deepEqual(names({ settingMbps: 10 }), ['auto:0', 'setting:10', '4k:40', '1080high:20', '1080:8', '720:4', '480:2']);
  assert.deepEqual(names({ settingMbps: 10, serverLimit: 15 * MBIT }), ['auto:0', 'setting:10', '1080:8', '720:4', '480:2']);
  assert.deepEqual(names({ settingMbps: 40, serverLimit: 15 * MBIT }), ['auto:0', '1080:8', '720:4', '480:2'], 'eine Einstellung ueber der Grenze gilt als Automatisch');
  assert.deepEqual(names({ settingMbps: 8 }), names({}), 'eine Einstellung, die eine Stufe ist, bekommt keine eigene Zeile');
});

test('Einstellung: dieselben Stufen und Namen wie im Player; ein gespeicherter anderer Wert steht dabei, solange er gewaehlt ist', () => {
  const names = (saved) => B.settingChoices(saved).map((c) => `${c.name}:${c.mbps}`);
  const steps = B.qualityChoices().map((c) => `${c.name}:${c.mbps}`);
  assert.deepEqual(names(0), ['auto:0', '4k:40', '1080high:20', '1080:8', '720:4', '480:2']);
  assert.deepEqual(names(0), steps, 'eine Liste fuer Player und Einstellung');
  for (const { mbps } of B.STEPS) assert.deepEqual(names(mbps), steps, `${mbps} ist eine Stufe, keine eigene Zeile`);
  assert.deepEqual(names(10), ['auto:0', '4k:40', '1080high:20', 'setting:10', '1080:8', '720:4', '480:2'], 'gespeicherte 10 aus frueheren Versionen');
  assert.deepEqual(names(5), ['auto:0', '4k:40', '1080high:20', '1080:8', 'setting:5', '720:4', '480:2']);
  assert.deepEqual(names(80), ['auto:0', 'setting:80', '4k:40', '1080high:20', '1080:8', '720:4', '480:2']);
  assert.deepEqual(names(20), steps, 'nach einer anderen Wahl ist die 10 weg');
  assert.equal(B.planBitrate({ quality: 10, network: { home: true } }).ceiling, 10 * MBIT, 'eine gespeicherte 10 gilt weiter');
  assert.equal(B.effectiveQuality(10, 15 * MBIT), 10);
});

test('Tonspur (Android): Stereo-Spur an Lautsprecher und Kopfhoerer, Mehrkanal an einer Mehrkanal-Ausgabe oder mit "Mehrkanalton behalten"', () => {
  assert.equal(B.trackChannels({ outputChannels: 2 }), 2);
  assert.equal(B.trackChannels({ outputChannels: 6 }), 6);
  assert.equal(B.trackChannels({ outputChannels: 8 }), 8);
  assert.equal(B.trackChannels({ keepSurround: true, outputChannels: 2 }), 6);
  assert.equal(B.trackChannels({}), 2);
});

test('Token aus der Adresse: ApiKey und api_key in jeder Schreibweise, an jeder Stelle; sonst bleibt alles gleich', () => {
  assert.equal(withoutAccessToken('http://s/v/master.m3u8?A=1&ApiKey=t&B=x,y'), 'http://s/v/master.m3u8?A=1&B=x,y');
  assert.equal(withoutAccessToken('http://s/x.srt?api_key=t'), 'http://s/x.srt');
  assert.equal(withoutAccessToken('http://s/x?APIKEY=t&c=%2F#frag'), 'http://s/x?c=%2F#frag');
  assert.equal(withoutAccessToken('http://s/x?ApiKeyX=1'), 'http://s/x?ApiKeyX=1', 'nur genau dieser Name');
  assert.equal(withoutAccessToken('http://s/x'), 'http://s/x');
  assert.equal(withoutAccessToken(null), null);
});

// ---------- Zwischenspeicher ----------

test('Merker je Netz: zehn Minuten, gleichzeitige Fragen teilen eine Pruefung, ein anderes Netz fragt neu', async () => {
  let t = 0;
  let n = 0;
  const memo = B.createNetworkMemo({ now: () => t });
  const run = async () => ++n;
  assert.deepEqual(await Promise.all([memo.get('a', run), memo.get('a', run)]), [1, 1]);
  assert.equal(await memo.get('a', run), 1);
  assert.equal(await memo.get('b', run), 2, 'Netzwechsel');
  t += B.HOME_TTL_MS + 1;
  assert.equal(await memo.get('b', run), 3, 'nach zehn Minuten');
  memo.reset();
  assert.equal(await memo.get('b', run), 4);
});

// ---------- Heimadresse und Pruefung am Client ----------

const answer = (body, status = 200) => ({ ok: status === 200, status, headers: { get: (k) => (k.toLowerCase() === 'content-type' ? 'application/json' : null) }, json: async () => body, text: async () => JSON.stringify(body) });

test('Heimadresse: antwortet derselbe Server darunter, ist das Geraet zu Hause; die Frage dort geht ohne Token', async () => {
  const log = [];
  const servers = { 'jf.example.com': 'srv', '192.168.1.5:8096': 'srv', '192.168.1.6:8096': 'fremd' };
  let local = 'http://192.168.1.5:8096';
  const fetch = async (url, init = {}) => {
    const u = new URL(url);
    log.push({ host: u.host, auth: !!init.headers?.Authorization });
    if (u.host === '10.9.9.9') return new Promise(() => {}); // antwortet nie (von unterwegs)
    return u.pathname === '/System/Info/Public' ? answer({ Id: servers[u.host], LocalAddress: local }) : answer({}, 404);
  };
  const c = new JellyfinClient({ baseUrl: 'https://jf.example.com', deviceId: 'd', token: 'geheim', fetch });
  assert.equal(await c.homeAddressAnswers(), true);
  assert.deepEqual(log.at(-1), { host: '192.168.1.5:8096', auth: false }, 'ohne Token an die Heimadresse');
  local = 'http://192.168.1.6:8096';
  assert.equal(await c.homeAddressAnswers(), false, 'ein anderer Server');
  local = 'https://jf.example.com/';
  log.length = 0;
  assert.equal(await c.homeAddressAnswers(), false, 'dieselbe Adresse hilft nicht weiter');
  assert.equal(log.length, 1, '...und wird nicht noch einmal gefragt');
  local = 'http://10.9.9.9';
  const t0 = Date.now();
  assert.equal(await c.homeAddressAnswers(), false, 'keine Antwort');
  assert.ok(Date.now() - t0 < 4500, 'kurze Frist, auch wenn die Abruffunktion den Abbruch nicht kennt');
});

test('Pruefung am Client: private Adresse und Server "im Netz" ohne weitere Fragen; oeffentliche Adresse mit Probe; Mobilfunk ohne Probe', async () => {
  const log = [];
  const make = (baseUrl, { inNetwork = true, localAddress = null } = {}) =>
    new JellyfinClient({
      baseUrl,
      deviceId: 'd',
      token: 't',
      fetch: async (url) => {
        const u = new URL(url);
        log.push(u.pathname);
        if (u.pathname === '/System/Endpoint') return answer({ IsInNetwork: inNetwork });
        if (u.pathname === '/System/Info/Public') return answer({ Id: 'srv', LocalAddress: localAddress });
        if (u.pathname === '/Users/Me') return answer({ Policy: { RemoteClientBitrateLimit: 15 * MBIT } });
        if (u.pathname === '/System/Configuration') return answer({ RemoteClientBitrateLimit: 0 });
        return answer({}, 404);
      }
    });
  const home = await make('http://192.168.1.5:8096').getStreamingLimits();
  assert.deepEqual([home.home, home.limitBps, log], [true, 0, ['/System/Endpoint']]);
  log.length = 0;
  const proxy = await make('https://jf.example.com').getStreamingLimits();
  assert.deepEqual([proxy.home, proxy.limitBps], [false, 15 * MBIT], 'Reverse Proxy: der Server sagt "im Netz", die Heimadresse ist unbekannt');
  assert.ok(log.includes('/System/Info/Public') && log.includes('/Users/Me'));
  log.length = 0;
  const atHome = await make('https://jf.example.com', { localAddress: 'https://jf.example.com' }).getStreamingLimits();
  assert.equal(atHome.home, false, 'Heimadresse = eingetragene Adresse: kein Beleg');
  log.length = 0;
  const cellular = await make('http://192.168.1.5:8096').getStreamingLimits({ viaLocalInterface: false });
  assert.deepEqual([cellular.home, cellular.limitBps], [false, 15 * MBIT], 'private Adresse ueber Mobilfunk: nur ueber ein VPN erreichbar, also extern');
  log.length = 0;
  await make('https://jf.example.com').getStreamingLimits({ viaLocalInterface: false });
  assert.ok(!log.includes('/System/Info/Public'), 'ueber Mobilfunk keine Probe der Heimadresse');
  const remote = await make('http://192.168.1.5:8096', { inNetwork: false }).getStreamingLimits();
  assert.deepEqual([remote.home, remote.serverView, remote.limitBps], [false, false, 15 * MBIT], 'Server sagt "entfernt": extern, auch unter privater Adresse');

  // Eigene Endung fuer das Heimnetz (".int"), die der Router auf eine private Adresse aufloest; die Heimadresse des Servers ist die Domain selbst
  const lan = async (host) => (host === 'jellyfin.home.int' ? ['192.168.1.5'] : ['93.184.216.34']);
  log.length = 0;
  const int = await make('https://jellyfin.home.int', { localAddress: 'https://jellyfin.home.int' }).getStreamingLimits({ resolveHost: lan });
  assert.deepEqual([int.home, int.limitBps], [true, 0], '.int mit privater Adresse: Heimnetz');
  assert.ok(!log.includes('/System/Info/Public') && !log.includes('/Users/Me'), '...ohne Probe der Heimadresse und ohne Grenzen');
  const away = await make('https://jellyfin.home.int', { localAddress: 'https://jellyfin.home.int' }).getStreamingLimits({ resolveHost: async () => ['93.184.216.34'] });
  assert.deepEqual([away.home, away.limitBps], [false, 15 * MBIT], 'derselbe Name oeffentlich aufgeloest: unterwegs');
  const intRemote = await make('https://jellyfin.home.int', { inNetwork: false }).getStreamingLimits({ resolveHost: lan });
  assert.equal(intRemote.home, false, 'Server sagt "entfernt" (VPN-Netz am Server): gilt immer');
  const intCell = await make('https://jellyfin.home.int').getStreamingLimits({ resolveHost: lan, viaLocalInterface: false });
  assert.equal(intCell.home, false, 'ueber Mobilfunk nie Heimnetz');
});

test('Frist einer Anfrage gilt auch, wenn die Abruffunktion das Abbruchsignal nicht kennt (native Anfrage der Android-Huelle)', async () => {
  const c = new JellyfinClient({ baseUrl: 'http://srv', deviceId: 'd', token: 't', fetch: () => new Promise(() => {}) });
  const t0 = Date.now();
  await assert.rejects(() => c.request('GET', '/System/Endpoint', { timeout: 60 }), (e) => e.code === 'TIMEOUT');
  assert.ok(Date.now() - t0 < 1000);
  assert.equal(await c.getEndpoint(), null);
});
