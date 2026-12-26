'use strict';
/**
 * Live-Aktualisierung (Apple 116.12, R11): die Meldungen des Servers (src/shared/remote-channel.js parse), wann daraufhin nachgeladen wird
 * (src/shared/live-refresh.js, wie Build116Tests der Apple-App), die Verbindung ohne Steuerung (src/main/remote-channel.js) gegen den Testserver, und
 * wann ein Eintrag anders aussieht (src/shared/media.js faceKey, Apple 118.1 / Build118Tests).
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const Channel = require('../src/shared/remote-channel');
const Live = require('../src/shared/live-refresh');
const Media = require('../src/shared/media');
const { RemoteChannel } = require('../src/main/remote-channel');
const { JellyfinClient } = require('../src/shared/jellyfin');
const { server, state, TOKEN, USER } = require('../tools/mock-server');

test('Meldungen: neue, entfernte und geänderte Einträge; leere Meldungen und Spielstand', () => {
  const lib = (d) => Channel.parse(JSON.stringify({ MessageType: 'LibraryChanged', Data: d }));
  assert.deepEqual(lib({ ItemsAdded: ['a'], ItemsRemoved: [], ItemsUpdated: [] }), { type: 'change', change: 'library', added: true });
  assert.deepEqual(lib({ ItemsAdded: [], ItemsRemoved: ['x1'], ItemsUpdated: [] }), { type: 'change', change: 'library', added: false });
  assert.deepEqual(lib({ ItemsAdded: [], ItemsRemoved: [], ItemsUpdated: ['x2'] }), { type: 'change', change: 'library', added: false });
  assert.deepEqual(lib({ ItemsAdded: [], ItemsRemoved: [], ItemsUpdated: [], FoldersAddedTo: ['f'], IsEmpty: true }), { type: 'other' }, 'nur Ordner: aendert nichts');
  assert.deepEqual(lib(null), { type: 'other' });
  assert.deepEqual(Channel.parse('{"MessageType":"UserDataChanged","Data":{"UserId":"u","UserDataList":[{"ItemId":"x1","Played":true}]}}'), { type: 'change', change: 'userData' });
  assert.deepEqual(Channel.parse('{"MessageType":"Playstate","Data":{"Command":"Stop"}}'), { type: 'command', command: 'Stop' }, 'Befehle wie bisher');
  assert.deepEqual(Channel.parse('{"MessageType":"ScheduledTasksInfo","Data":[]}'), { type: 'other' });
});

test('Wartezeit: frühestens nach 3 s, Mindestabstand 10 s (Mediathek) bzw. 60 s (Spielstand), nie länger als der Abstand', () => {
  assert.equal(Live.delay('library', null), Live.SETTLE_MS);
  assert.equal(Live.delay('library', 500000), Live.SETTLE_MS);
  assert.equal(Live.delay('library', 4000), 6000);
  assert.equal(Live.delay('userData', 10000), 50000);
  assert.equal(Live.delay('userData', 600000), Live.SETTLE_MS);
  assert.equal(Live.delay('userData', -5000), Live.USER_DATA_GAP_MS, 'Uhr verstellt');
  assert.ok(Live.SETTLE_MS >= 2000 && Live.LIBRARY_GAP_MS >= Live.SETTLE_MS && Live.USER_DATA_GAP_MS >= 30000);
});

test('Nie unter dem Player, nie im Hintergrund', () => {
  assert.equal(Live.reloads({ playerOpen: false, active: true }), true);
  assert.equal(Live.reloads({ playerOpen: true, active: true }), false);
  assert.equal(Live.reloads({ playerOpen: false, active: false }), false);
});

/** Planer mit eigener Uhr: Zeit vorstellen laesst faellige Zeitgeber laufen. */
function clockedPlanner(lastReload = () => null) {
  let now = 0;
  const timers = new Map();
  let seq = 0;
  const due = [];
  const planner = Live.createPlanner({
    lastReload,
    onDue: (info) => due.push({ at: now, ...info }),
    now: () => now,
    setTimer: (fn, ms) => (timers.set(++seq, { at: now + ms, fn }), seq),
    clearTimer: (id) => timers.delete(id)
  });
  const advance = (ms) => {
    const end = now + ms;
    for (;;) {
      const next = [...timers.entries()].sort((a, b) => a[1].at - b[1].at)[0];
      if (!next || next[1].at > end) break;
      timers.delete(next[0]);
      now = next[1].at;
      next[1].fn();
    }
    now = end;
  };
  return { planner, advance, due, timers };
}

test('Planer: mehrere Meldungen ergeben ein Nachladen; eine frühere Frist zieht vor; „neu“ geht nicht verloren', () => {
  const last = { at: null };
  const { planner, advance, due } = clockedPlanner(() => last.at);
  planner.note({ change: 'userData' });
  planner.note({ change: 'library', added: false });
  planner.note({ change: 'library', added: true });
  advance(2999);
  assert.equal(due.length, 0, 'nie sofort');
  advance(1);
  assert.deepEqual(due, [{ at: 3000, added: true }], 'ein Nachladen nach 3 s, mit „neu“');
  // Eben nachgeladen: der Spielstand wartet den Abstand ab, die Mediathek ihren kuerzeren und zieht vor
  last.at = 3000;
  advance(1000); // t = 4000
  planner.note({ change: 'userData' }); // faellig bei 3000 + 60000
  assert.equal(planner.pending, true);
  planner.note({ change: 'library' }); // faellig bei 3000 + 10000 = 13000 (zieht vor)
  advance(60000);
  assert.deepEqual(due.slice(1), [{ at: 13000, added: false }], 'nur einmal, zur frueheren Frist');
  // Verworfen (Fenster verdeckt, Abmeldung): nichts mehr; was geplant war, erfaehrt der Rufer (nach dem Verdecken holt die App es nach)
  planner.note({ change: 'library', added: true });
  assert.deepEqual(planner.cancel(), { added: true });
  advance(60000);
  assert.equal(due.length, 2);
  assert.equal(planner.cancel(), null, 'nichts geplant');
  planner.note({ change: 'irgendwas' });
  assert.equal(planner.pending, false, 'Unbekanntes plant nichts');
});

test('Gleich aussehend: neue Bild-Tags, Titel, Jahr und Freigabe machen einen Eintrag anders; Beschreibung und Nutzerstand nicht', () => {
  const movie = () => ({ Id: 'a', Name: 'Aurora Protocol', Type: 'Movie', ProductionYear: 2024, ImageTags: { Primary: 'p1', Logo: 'l1', Thumb: 't1' }, BackdropImageTags: ['b1'], Overview: 'Text', UserData: { Played: false } });
  const changes = [
    (i) => (i.ImageTags.Primary = 'p2'),
    (i) => (i.ImageTags.Logo = 'l2'),
    (i) => (i.ImageTags.Thumb = 't2'),
    (i) => (i.BackdropImageTags = ['b2']),
    (i) => (i.SeriesPrimaryImageTag = 's2'),
    (i) => (i.ParentBackdropImageTags = ['pb2']),
    (i) => (i.ParentLogoImageTag = 'pl2'),
    (i) => (i.ParentThumbImageTag = 'pt2'),
    (i) => (i.SeriesThumbImageTag = 'st2'),
    (i) => (i.Name = "Aurora Protocol (Director's Cut)"),
    (i) => (i.ProductionYear = 2025),
    (i) => (i.OfficialRating = 'FSK 16')
  ];
  for (const change of changes) {
    const next = movie();
    change(next);
    assert.notEqual(Media.faceKey(next), Media.faceKey(movie()), String(change));
  }
  const same = movie();
  same.Overview = 'Neuer Text';
  same.UserData = { Played: true };
  assert.equal(Media.faceKey(same), Media.faceKey(movie()));
  assert.equal(Media.faceKey(null), '');
});

// ---------- Verbindung ohne Steuerung gegen den Testserver ----------

let base;
const channels = new Set();
test.before(async () => {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
test.after(async () => {
  for (const ch of channels) ch.close();
  await fetch(`${base}/__debug/socket?drop=1&refuse=0`, { method: 'POST' }).catch(() => {});
  await fetch(`${base}/__debug/reset`, { method: 'POST' }).catch(() => {});
  server.closeAllConnections?.();
  await new Promise((r) => server.close(r));
});
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(fn, ms = 4000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (fn()) return true;
    await wait(20);
  }
  return false;
}
const post = (q) => fetch(`${base}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
const client = () => new JellyfinClient({ baseUrl: base, token: TOKEN, userId: USER.Id, deviceId: 'geraet-live', deviceName: 'Testrechner', fetch: globalThis.fetch });
const logAt = (prefix) => state.log.filter((l) => l.at.startsWith(prefix));

test('Ohne Steuerung: keine Anmeldung der Steuerung, Meldungen kommen als „change“, die Sitzung bleibt nicht steuerbar', async () => {
  state.log.length = 0;
  const live = new RemoteChannel({ mediaControl: false });
  channels.add(live);
  const got = [];
  const commands = [];
  live.on('change', (c) => got.push(c));
  live.on('command', (c) => commands.push(c));
  const c = client();
  live.open(c);
  assert.ok(await until(() => logAt('socket:upgrade').length === 1), 'verbunden');
  await wait(50);
  assert.equal(logAt('/Sessions/Capabilities/Full').length, 0, 'keine Steuerung angemeldet');
  for (const type of ['library', 'updated', 'empty', 'userdata']) assert.equal((await post(`push?type=${type}`)).sent, 1);
  assert.ok(await until(() => got.length >= 3));
  await wait(100);
  assert.deepEqual(got, [{ change: 'library', added: true }, { change: 'library', added: false }, { change: 'userData', added: false }]);
  assert.equal((await c.remoteSessions()).some((s) => s.DeviceId === 'geraet-live'), false, 'nicht steuerbar, nirgends angeboten');
  live.close();
  assert.ok(await until(() => logAt('socket:close').length === 1));
  await wait(50);
  assert.equal(logAt('/Sessions/Capabilities/Full').length, 0, 'beim Schliessen nichts abgemeldet');
  assert.deepEqual(commands, []);
});

test('Zwei Verbindungen eines Geräts (Player und Live): eine Sitzung, der Stopp erreicht den Player', async () => {
  state.log.length = 0;
  const live = new RemoteChannel({ mediaControl: false });
  const player = new RemoteChannel();
  channels.add(live);
  channels.add(player);
  const fromLive = [];
  const fromPlayer = [];
  live.on('command', (x) => fromLive.push(x));
  player.on('command', (x) => fromPlayer.push(x));
  const c = client();
  live.open(c);
  assert.ok(await until(() => logAt('socket:upgrade').length === 1));
  player.open(c);
  assert.ok(await until(() => logAt('socket:upgrade').length === 2));
  await wait(50);
  const mine = (await c.remoteSessions()).filter((s) => s.DeviceId === 'geraet-live');
  assert.equal(mine.length, 1, 'eine Sitzung je Geraet');
  const r = await fetch(`${base}/Sessions/${mine[0].Id}/Playing/Stop`, { method: 'POST', headers: { Authorization: c.authHeader() } });
  assert.equal(r.status, 204);
  assert.ok(await until(() => fromPlayer.at(-1) === 'Stop'), 'der Player haelt an');
  player.close();
  assert.ok(await until(() => logAt('/Sessions/Capabilities/Full').at(-1)?.SupportsMediaControl === false));
  // Der Kanal der Live-Aktualisierung bleibt offen, die Sitzung ist nicht mehr steuerbar
  assert.equal((await c.remoteSessions()).some((s) => s.DeviceId === 'geraet-live'), false);
  assert.equal(live.wanted, true);
  live.close();
});

test('Getauschte Bilder (Testserver): neue Tags in jeder Antwort, Meldung an die offenen Verbindungen, 0 stellt zurück', async () => {
  const c = client();
  const tags = async () => (await c.request('GET', '/Items', { query: { userId: USER.Id, Recursive: 'true', IncludeItemTypes: 'Movie', Limit: '1' } })).Items[0];
  const before = await tags();
  const r = await post('images?rev=2');
  assert.equal(r.imageRev, 2);
  const after = await tags();
  assert.equal(after.Id, before.Id);
  assert.equal(after.ImageTags.Primary, `${before.ImageTags.Primary}r2`);
  assert.deepEqual(after.BackdropImageTags, before.BackdropImageTags.map((t) => `${t}r2`));
  await post('images?rev=0');
  assert.deepEqual((await tags()).ImageTags, before.ImageTags);
});
