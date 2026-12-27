'use strict';
/**
 * Regeln der Uebertragung auf einen Chromecast (src/shared/google-cast.js): Name und Kennung des Geraets, Nachrichten an den Empfaenger, der Medienstand, die
 * eigene Uebertragung in "Laeuft gerade" und unter welchen Adressen der Chromecast den Server versuchen soll. Dieselben Faelle gelten unter Android (core/Cast.kt).
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const C = require('../src/shared/google-cast');
const H = require('../src/shared/handoff');
const { JellyfinClient, serverAt } = require('../src/shared/jellyfin');

const SEC = H.TICKS_PER_SECOND;

test('Kennung des Empfängers: die des Kontos, sonst die übliche', () => {
  assert.equal(C.receiverId(null), 'F007D354');
  assert.equal(C.receiverId({ Configuration: { CastReceiverId: '6f511c87' } }), '6F511C87');
  for (const bad of ['', 'F007D35', 'zz07d354', null]) assert.equal(C.receiverId({ Configuration: { CastReceiverId: bad } }), 'F007D354');
});

test('Name des Geräts: lesbar in den Zeichen, die der Empfänger behält, und nie leer', () => {
  const names = { 'Küche': 'Kueche', 'Wohnzimmer-TV (oben)': 'WohnzimmerTV oben', 'Ku\u0308che  2': 'Kueche 2', 'Größe': 'Groesse', 'Café Ñandú': 'Cafe Nandu', 'リビング': 'Chromecast', '': 'Chromecast', ' ': 'Chromecast' };
  for (const [name, expected] of Object.entries(names)) assert.equal(C.receiverName(name), expected, name);
  assert.equal(C.receiverName(null), 'Chromecast');
  // So bildet der Empfaenger daraus die Kennung, unter der der Server ihn kennt
  assert.equal(C.serverDeviceId('Kueche'), Buffer.from('Kueche').toString('base64'));
  assert.equal(C.serverDeviceId('Küche'), Buffer.from('Kche').toString('base64'), 'eine andere App schickte den Namen, wie er ist');
});

const who = { url: 'https://jf.example/base', userId: 'u1', deviceId: 'pc', token: 'geheim', serverId: 's1', serverVersion: '12.4.0', device: 'Küche', maxBitrate: 8e6 };

test('Nachricht: alle Angaben, mit denen der Empfänger sich auf Server und Konto einstellt', () => {
  assert.deepEqual(C.message('Pause', {}, who), {
    command: 'Pause', options: {}, userId: 'u1', deviceId: 'pc', accessToken: 'geheim', serverAddress: 'https://jf.example/base', serverId: 's1', serverVersion: '12.4.0', receiverName: 'Kueche', maxBitrate: 8e6
  });
});

test('Abspielen: immer alle Felder, Einträge ohne Type, zuletzt einer, den es nicht gibt', () => {
  const none = { Id: C.NO_ITEM };
  assert.match(C.NO_ITEM, /^f{32}$/);
  assert.deepEqual(C.playOptions({ ids: ['a', 'b'], startTicks: 12.6, mediaSourceId: 'v', audioIndex: 2, subtitleIndex: -1 }), {
    items: [{ Id: 'a' }, { Id: 'b' }, none], startIndex: 0, startPositionTicks: 13, mediaSourceId: 'v', audioStreamIndex: 2, subtitleStreamIndex: -1
  });
  assert.deepEqual(C.playOptions({ ids: ['a'] }), { items: [{ Id: 'a' }, none], startIndex: 0, startPositionTicks: 0, mediaSourceId: 'a', audioStreamIndex: null, subtitleStreamIndex: null });
});

test('Gerät: welche App dort läuft, ob es die gebrauchte ist, und die Lautstärke', () => {
  const app = { appId: 'F007D354', displayName: 'Jellyfin', sessionId: 's', transportId: 't', namespaces: [{ name: C.NS.jellyfin }] };
  const status = (a) => ({ status: { applications: a ? [a] : undefined } });
  assert.deepEqual(C.appOf(status(app)), { ours: true, idle: false, name: 'Jellyfin', sessionId: 's', transportId: 't' });
  assert.equal(C.appOf(status({ ...app, namespaces: [] })).ours, false, 'startet noch');
  assert.equal(C.appOf(status(app), 'AAAAAAAA').ours, false);
  assert.deepEqual(C.appOf(status({ appId: 'E8C28D3C', displayName: 'Backdrop', isIdleScreen: true, sessionId: 'x', transportId: 'x' })), { ours: false, idle: true, name: 'Backdrop', sessionId: 'x', transportId: 'x' });
  assert.equal(C.appOf(status(null)), null);
  assert.deepEqual(C.volumeOf({ status: { volume: { level: 0.4, muted: false, controlType: 'attenuation', stepInterval: 0.02 } } }), { level: 0.4, muted: false, fixed: false, step: 0.02 });
  assert.deepEqual(C.volumeOf({ status: { volume: { level: 1, muted: true, controlType: 'fixed' } } }), { level: 1, muted: true, fixed: true, step: 0.05 });
  assert.equal(C.volumeOf({ status: {} }), null);
});

const custom = { itemId: 'film', mediaSourceId: 'v1', playSessionId: 'p1', audioStreamIndex: 1, subtitleStreamIndex: null, runtimeTicks: 100 * SEC, startPositionTicks: 30 * SEC, canClientSeek: true, canSeek: true };
const tracks = [{ trackId: 3, type: 'TEXT' }, { trackId: 4, type: 'TEXT' }, { trackId: 5, type: 'VIDEO' }];
const status = (over = {}, data = {}) => ({ status: [{ mediaSessionId: 4, playerState: 'PLAYING', playbackRate: 1, currentTime: 40, activeTrackIds: [], media: { duration: 100, metadata: { title: 'Harbor' }, tracks, customData: { ...custom, ...data } }, ...over }] });

test('Medienstand: Titel, Spuren, Stelle; was sich nicht ändert, steht im Stand davor', () => {
  const m = C.mediaOf(status(), null, 1000);
  assert.deepEqual({ ...m, media: null }, {
    id: 4, media: null, phase: 'playing', ended: null, itemId: 'film', mediaSourceId: 'v1', playSessionId: 'p1', audioIndex: 1, subtitleIndex: -1, active: [], texts: [3, 4], text: -1,
    burned: null, positionTicks: 40 * SEC, rate: 1, runTimeTicks: 100 * SEC, canSeek: true, clientSeek: true, at: 1000
  });
  const short = C.mediaOf(status({ media: undefined, playerState: 'PAUSED', currentTime: 41 }), m, 2000);
  assert.deepEqual([short.itemId, short.phase, short.positionTicks], ['film', 'paused', 41 * SEC]);
  assert.equal(C.mediaOf(status({ media: undefined, mediaSessionId: 5 }), m).itemId, null, 'neu geladen: der alte Titel gilt nicht mehr');
  assert.equal(C.mediaOf({ status: [] }, m), null);
  const done = C.mediaOf(status({ playerState: 'IDLE', idleReason: 'FINISHED' }), m);
  assert.deepEqual([done.phase, done.ended], ['idle', 'FINISHED']);
});

test('Stelle: ein umgewandelter Strom zählt ab seinem Anfang; dort springt nur der Empfänger selbst', () => {
  const m = C.mediaOf(status({ currentTime: 10 }, { canClientSeek: false }), null, 0);
  assert.deepEqual([m.positionTicks, m.clientSeek, m.canSeek], [40 * SEC, false, true]);
  assert.equal(C.positionAt(m, 5000), 45 * SEC);
  assert.equal(C.positionAt({ ...m, rate: 2 }, 5000), 50 * SEC);
  assert.equal(C.positionAt({ ...m, phase: 'paused' }, 5000), 40 * SEC);
  assert.equal(C.positionAt(m, 500000), 100 * SEC, 'nie hinter dem Ende');
});

test('Während der nächste Titel lädt, steht er schon da', () => {
  const next = { mediaSessionId: 5, playerState: 'LOADING', media: { duration: 60, customData: { ...custom, itemId: 'zwei', runtimeTicks: 60 * SEC } } };
  const m = C.mediaOf(status({ playerState: 'IDLE', idleReason: 'INTERRUPTED', extendedStatus: next }));
  assert.deepEqual([m.id, m.phase, m.ended, m.itemId, m.positionTicks], [5, 'loading', null, 'zwei', 0]);
});

test('Untertitel: Textspuren nennt das Gerät als aktive Spur, die im Bild nur mit dem Titel; beides kann zugleich da sein', () => {
  const shown = (over, data, before) => {
    const { text, burned, subtitleIndex } = C.mediaOf(status(over, data), before);
    return [text, burned, subtitleIndex];
  };
  assert.deepEqual(shown({ activeTrackIds: [5, 4] }, { subtitleStreamIndex: 3 }), [4, null, 4], 'was der Titel nennt, ist nur die erste Wahl; 5 ist das Bild');
  assert.deepEqual(shown({ activeTrackIds: [4] }, { subtitleStreamIndex: 7 }), [4, 7, 7]);
  assert.deepEqual(shown({ activeTrackIds: [] }, { subtitleStreamIndex: -1 }), [-1, null, -1]);
  assert.deepEqual(shown({ activeTrackIds: undefined }), [null, null, null], 'das Geraet sagt es erst, wenn es laeuft');
  const before = C.mediaOf(status({ activeTrackIds: [4] }));
  assert.deepEqual(shown({ activeTrackIds: undefined, media: undefined }, {}, before), [4, null, 4], 'steht im Stand davor');
  assert.deepEqual(shown({ activeTrackIds: undefined, mediaSessionId: 5 }, {}, before), [null, null, null], 'neu geladen');
  assert.equal(C.mediaOf(status({ playerState: 'IDLE', activeTrackIds: [4], extendedStatus: { mediaSessionId: 5, playerState: 'LOADING', media: { tracks, customData: custom } } })).text, null);
});

test('Neu laden: nur für Fassung, Ton und Untertitel im Bild, und nur, was beide Seiten nennen', () => {
  const m = C.mediaOf(status());
  const reload = (wanted, media = m) => C.needsReload(media, { mediaSourceId: 'v1', audioIndex: 1, subtitleIndex: -1, ...wanted });
  assert.deepEqual([reload({}), reload({ subtitleIndex: 3 }), C.needsReload(m, {}), C.needsReload(m, { audioIndex: null, subtitleIndex: null })], [false, false, false, false]);
  assert.deepEqual([reload({ mediaSourceId: 'v2' }), reload({ audioIndex: 2 }), reload({ subtitleIndex: 7 })], [true, true, true]);
  const burned = C.mediaOf(status({ activeTrackIds: [3] }, { subtitleStreamIndex: 7 }));
  assert.deepEqual([reload({ subtitleIndex: 7 }, burned), reload({ subtitleIndex: 3 }, burned), reload({}, burned)], [false, true, true], 'aus dem Bild gehen sie nur mit neuem Laden');
  assert.deepEqual([C.textOf(burned, 7), C.textOf(m, 4), C.textOf(m, -1)], [-1, 4, -1]);
  assert.deepEqual([C.textTracks(C.mediaOf(status({ activeTrackIds: [5, 3] })), 4), C.textTracks(burned, -1)], [[5, 4], []], 'die Bildspur bleibt');
});

test('Ende am Server: eine Stelle mit Rest nimmt er nicht; die Meldung der App nennt das Gerät und ganze Zahlen', () => {
  assert.deepEqual([C.isRefused(121170000.00000001), C.isRefused(121170000), C.isRefused(null), C.isRefused(undefined)], [true, false, false, false]);
  assert.deepEqual(C.stopped(C.mediaOf(status()), 12.6), { ItemId: 'film', MediaSourceId: 'v1', PlaySessionId: 'p1', PositionTicks: 13 });
  assert.deepEqual(C.identity('Küche'), { client: 'Chromecast', device: 'Kueche', deviceId: C.serverDeviceId('Kueche') });
});

test('Eine Meldung im Namen eines anderen Geräts: seine Angaben, das eigene Token', async () => {
  let sent;
  const client = new JellyfinClient({ baseUrl: 'http://jf', token: 'x', userId: 'u', deviceId: 'pc', deviceName: 'PC', fetch: async (url, init) => ((sent = [url, init]), new Response(null, { status: 204 })) });
  await client.reportStopped({ ItemId: 'a', PositionTicks: 5 }, C.identity('Küche'));
  assert.equal(sent[0], 'http://jf/Sessions/Playing/Stopped');
  assert.match(sent[1].headers.Authorization, /^MediaBrowser Client="Chromecast", Device="Kueche", DeviceId="S3VlY2hl", Version="[^"]+", Token="x"$/);
  await client.reportStopped({ ItemId: 'a' });
  assert.match(sent[1].headers.Authorization, /Client="Jellycloud", Device="PC", DeviceId="pc"/);
});

test('Die Übertragung hat die Form einer Sitzung; ihr Gegenstück auf dem Server zählt „Läuft gerade“ nicht noch einmal', () => {
  const item = { Id: 'e2', Type: 'Episode', Name: 'Zwei', SeriesName: 'Harbor Lights', ParentIndexNumber: 1, IndexNumber: 2, RunTimeTicks: 60 * SEC };
  const session = C.sessionOf({ device: 'Küche', userId: 'u1', item, positionTicks: 5 * SEC, isPaused: true, now: 77 });
  assert.deepEqual([session.id, session.deviceName, session.client, session.isPaused, session.positionTicks, session.lastActivity, session.nowPlaying.seriesName], ['gcast', 'Küche', 'Chromecast', true, 5 * SEC, 77, 'Harbor Lights']);
  assert.equal(C.titleOf(item), H.titleLine(session));
  assert.equal(C.titleOf(null), null);
  assert.equal(C.sessionOf({ device: 'x', userId: 'u', item: null, positionTicks: 0, isPaused: false }).nowPlaying, null);

  const onServer = (name) => ({ deviceId: Buffer.from(name).toString('base64') });
  assert.equal(C.isOwnCast(onServer('Kueche'), { session }), true);
  assert.equal(C.isOwnCast(onServer('Kche'), { session }), true, 'von jellyfin-web gestartet');
  assert.equal(C.isOwnCast(onServer('Wohnzimmer'), { session }), false);
  assert.equal(C.isOwnCast(onServer('Kueche'), { session: null }), false);
});

test('Fremder Titel: aus dem, was das Gerät anzeigt', () => {
  const item = C.itemOf(C.mediaOf(status({ media: { duration: 60, metadata: { metadataType: 2, title: 'Zwei', seriesTitle: 'Harbor Lights', season: 1, episode: 2 }, customData: custom } })));
  assert.deepEqual([item.Type, item.Name, item.SeriesName, item.IndexNumber], ['Episode', 'Zwei', 'Harbor Lights', 2]);
  assert.equal(C.itemOf(C.mediaOf(status({ media: {} }))), null);
});

// ---------- Was die App den Server dazu fragt ----------

test('Hat sich ein Gerät beim Server gemeldet? Die späteste Sitzung zählt, und ohne sie steht das fest', async () => {
  const asked = [];
  const client = (sessions) => new JellyfinClient({ baseUrl: 'http://jf', token: 'x', userId: 'u', deviceId: 'pc', fetch: async (url) => (asked.push(url), Response.json(sessions)) });
  assert.equal(await client([{ LastActivityDate: '2026-12-27T10:00:00.1Z' }, { LastActivityDate: '2026-12-27T11:00:00.5Z' }, {}]).lastSeen('S3VlY2hl+/='), '2026-12-27T11:00:00.5Z');
  assert.equal(new URL(asked[0]).searchParams.get('deviceId'), 'S3VlY2hl+/=');
  assert.equal(await client([]).lastSeen('x'), null);
});

test('Welcher Server unter einer Adresse antwortet: seine Id, ein ungültiges Zertifikat, sonst nichts; ohne Token', async () => {
  const at = (answer) => serverAt(async (url, init) => (assert.equal(init.headers.Authorization, undefined), answer(url)), 'http://jf/base', { redirect: 'manual' });
  assert.deepEqual(await at((url) => new Response(JSON.stringify({ Id: url.endsWith('/base/System/Info/Public') ? 's1' : '' }))), { id: 's1' });
  assert.equal(await at(() => new Response(null, { status: 302 })), null);
  assert.equal(await at(() => new Response('<html>')), null);
  assert.deepEqual(await at(() => { throw new Error('net::ERR_CERT_AUTHORITY_INVALID'); }), { untrusted: true });
  assert.equal(await at(() => { throw new Error('net::ERR_CONNECTION_REFUSED'); }), null);
});

// ---------- Adressen ----------

/** at: Adresse -> Id des Servers dort oder "untrusted"; dns: Name -> IP-Adressen; probed: sammelt, wo gefragt wurde. */
async function addresses(o, { at = {}, dns = {}, take = 9, probed = [] } = {}) {
  const list = C.addresses(
    { serverId: 'S-1', localAddress: '192.168.1.20', ...o },
    { resolve: async (host) => dns[host] ?? [], probe: async (url) => (probed.push(url), at[url] === 'untrusted' ? { untrusted: true } : at[url] ? { id: at[url] } : null) }
  );
  const out = [];
  for await (const { url, plain } of list) {
    out.push(plain ? `${url} (unverschluesselt)` : url);
    if (out.length >= take) break;
  }
  return out;
}

test('Adresse: öffentliche Namen, https und IP-Adressen bleiben, wie sie sind', async () => {
  assert.deepEqual(await addresses({ used: 'https://jf.example/base' }, { dns: { 'jf.example': ['203.0.113.7'] } }), ['https://jf.example/base']);
  assert.deepEqual(await addresses({ used: 'http://192.168.1.5:8096' }), ['http://192.168.1.5:8096']);
  assert.deepEqual(await addresses({ used: 'http://jf.example:8096' }, { dns: { 'jf.example': ['203.0.113.7'] } }), ['http://jf.example:8096']);
});

test('Adresse: „localhost“ wird die eigene Adresse dieses Rechners, wenn der Server dort antwortet', async () => {
  for (const host of ['localhost', '127.0.0.1', '[::1]']) {
    assert.deepEqual(await addresses({ used: `http://${host}:8096/jf` }, { at: { 'http://192.168.1.20:8096/jf': 's1' } }), ['http://192.168.1.20:8096/jf'], host);
  }
  assert.deepEqual(await addresses({ used: 'http://localhost:8096' }), [], 'nur an diesen Rechner gebunden');
});

test('Adresse: ein Name, den nur das Heimnetz kennt, wird seine IP, wenn dort derselbe Server antwortet', async () => {
  const dns = { 'nas.fritz.box': ['192.168.1.5'] };
  assert.deepEqual(await addresses({ used: 'http://nas.fritz.box:8096' }, { dns, at: { 'http://192.168.1.5:8096': 'S1' } }), ['http://192.168.1.5:8096']);
  assert.deepEqual(await addresses({ used: 'http://nas.fritz.box:8096' }, { dns, at: { 'http://192.168.1.5:8096': 'anderer' } }), ['http://nas.fritz.box:8096'], 'ein anderer Server: unveraendert');
  assert.deepEqual(await addresses({ used: 'http://nas.fritz.box' }, { dns, take: 1 }), ['http://nas.fritz.box'], 'ein Proxy, der den Namen braucht: unveraendert');
});

test('Adresse: danach die zweite des Profils, wenn sie von hier antwortet, dann das Heimnetz; geprüft wird erst, wenn es so weit ist', async () => {
  const o = { used: 'http://192.168.1.5:8096', other: 'https://jf.example', home: 'http://192.168.1.5:8096' };
  const at = { 'https://jf.example': 'S1', 'http://192.168.1.5:8096': 'S1' };
  assert.deepEqual(await addresses(o, { at }), ['http://192.168.1.5:8096', 'https://jf.example']);
  const probed = [];
  await addresses(o, { at, take: 1, probed });
  assert.deepEqual(probed, [], 'geht die erste, fragt niemand nach der zweiten');
  assert.deepEqual(await addresses(o, { at: {} }), ['http://192.168.1.5:8096']);
});

test('Adresse: von https auf http nur als Angebot, das Zustimmung braucht, und nur zum selben Server', async () => {
  const o = { used: 'https://jf.example', home: 'http://192.168.1.5:8096' };
  const dns = { 'jf.example': ['203.0.113.7'] };
  assert.deepEqual(await addresses(o, { dns, at: { 'http://192.168.1.5:8096': 'S1' } }), ['https://jf.example', 'http://192.168.1.5:8096 (unverschluesselt)']);
  assert.deepEqual(await addresses(o, { dns, at: { 'http://192.168.1.5:8096': 'anderer' } }), ['https://jf.example']);
  assert.deepEqual(await addresses({ ...o, home: 'http://172.18.0.2:8096' }, { dns: { 'jf.example': ['192.168.1.5'] }, at: { 'http://192.168.1.5:8096': 'S1' } }), ['https://jf.example', 'http://192.168.1.5:8096 (unverschluesselt)'], 'im Container: die IP des Namens am ueblichen Port');
  assert.deepEqual(await addresses({ ...o, home: 'http://127.0.0.1:8096' }, { dns }), ['https://jf.example']);
  assert.deepEqual(await addresses({ ...o, other: 'http://192.168.1.5:8096' }, { dns, at: { 'http://192.168.1.5:8096': 'S1' } }), ['https://jf.example', 'http://192.168.1.5:8096 (unverschluesselt)'], 'auch die zweite Adresse nur mit Zustimmung');
});

test('Adresse: ein Zertifikat, dem sonst niemand traut, lehnt der Chromecast ab: gleich die nächste', async () => {
  const at = { 'https://jf.example': 'untrusted', 'http://192.168.1.5:8096': 'S1' };
  assert.deepEqual(await addresses({ used: 'https://jf.example', home: 'http://192.168.1.5:8096' }, { at }), ['http://192.168.1.5:8096 (unverschluesselt)']);
  assert.deepEqual(await addresses({ used: 'http://192.168.1.5:8096', other: 'https://jf.example' }, { at }), ['http://192.168.1.5:8096']);
});

test('Adresse: Tailscale und selbst vergebene nur, wenn es nichts Besseres gibt', async () => {
  const at = { 'http://192.168.1.5:8096': 'S1' };
  assert.deepEqual(await addresses({ used: 'http://100.90.1.2:8096', home: 'http://192.168.1.5:8096' }, { at }), ['http://192.168.1.5:8096', 'http://100.90.1.2:8096']);
  assert.deepEqual(await addresses({ used: 'http://nas.tail.ts.net:8096' }, { dns: { 'nas.tail.ts.net': ['100.90.1.2'] } }), ['http://nas.tail.ts.net:8096']);
  assert.deepEqual(await addresses({ used: 'http://100.128.1.2:8096' }), ['http://100.128.1.2:8096'], 'nicht mehr Tailscale');
});

test('Adresse: was mit diesem Gerät zuletzt ging, zuerst; antwortet der Server dort nicht mehr, wie sonst', async () => {
  const o = { used: 'https://jf.example', home: 'http://192.168.1.5:8096', worked: 'http://192.168.1.5:8096', plainOk: true };
  assert.deepEqual(await addresses(o, { at: { 'http://192.168.1.5:8096': 'S1' } }), ['http://192.168.1.5:8096 (unverschluesselt)', 'https://jf.example']);
  assert.deepEqual(await addresses(o), ['https://jf.example']);
});

test('Adresse: ging zuletzt http und ist die App jetzt über https verbunden, kommt es ohne Zustimmung erst nach https', async () => {
  const o = { used: 'https://jf.example', worked: 'http://192.168.1.5:8097' };
  const at = { 'http://192.168.1.5:8097': 'S1' };
  assert.deepEqual(await addresses(o, { at }), ['https://jf.example', 'http://192.168.1.5:8097 (unverschluesselt)']);
  assert.deepEqual(await addresses({ ...o, used: 'http://jf.example' }, { at }), ['http://192.168.1.5:8097', 'http://jf.example'], 'ohne https braucht es keine');
});

test('Adresse: unverschlüsselt nur ins eigene Netz; davon spricht die Frage', async () => {
  const at = { 'http://jf.example.org:8096': 'S1', 'http://203.0.113.7:8096': 'S1', 'http://halb.example:8096': 'S1' };
  const dns = { 'jf.example.org': ['203.0.113.7'], 'halb.example': ['192.168.1.5', '203.0.113.7'] };
  for (const other of ['http://jf.example.org:8096', 'http://203.0.113.7:8096', 'http://halb.example:8096', 'http://unbekannt.example:8096']) {
    assert.deepEqual(await addresses({ used: 'https://jf.example', other, home: other, worked: other, plainOk: true }, { at: { ...at, 'http://unbekannt.example:8096': 'S1' }, dns }), ['https://jf.example'], other);
  }
});

test('Adresse: ein Name mit mehreren privaten Adressen: die dieses Rechners im Netz des Geräts, sonst die erste, die antwortet', async () => {
  const at = { 'http://172.20.0.1:8097': 'S1', 'http://192.168.1.20:8097': 'S1', 'http://192.168.1.5:8097': 'S1' };
  const dns = { pc: ['172.20.0.1', '192.168.1.20'], nas: ['172.17.0.1', '192.168.1.5'] };
  assert.deepEqual(await addresses({ used: 'http://pc:8097' }, { at, dns }), ['http://192.168.1.20:8097']);
  assert.deepEqual(await addresses({ used: 'http://nas:8097' }, { at, dns }), ['http://192.168.1.5:8097']);
});

test('Wer geladen hat, steht in der Adresse des Stroms; ohne Zugang darin entscheidet sie nichts', () => {
  const by = (contentId) => C.isLoadedBy({ media: { contentId } }, 'abc123');
  assert.deepEqual([by('http://s/Videos/1/stream.mp4?Static=true&ApiKey=abc123'), by('http://s/videos/1/master.m3u8?api_key=abc123&x=1')], [true, true]);
  assert.deepEqual([by('http://s/Videos/1/stream.mp4?ApiKey=anderes'), by('http://s/videos/1/master.m3u8?api_key=anderes')], [false, false]);
  assert.deepEqual([by('http://anderswo/film.mp4'), by(undefined), C.isLoadedBy({ media: null }, 'abc123')], [true, true, true]);
});
