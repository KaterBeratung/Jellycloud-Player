'use strict';
/**
 * Neuerungen der App unter Mitteilungen (src/shared/app-news.js und ihr Teil in createCenter, src/shared/notifications.js; Plan-Apple-B115 N4). Faelle nach
 * JellycloudTests/AppNewsTests.swift und NotificationNewsTests.swift der Apple-App (Build 115.10): welche Neuerungen ein Profil bekommt (Update,
 * Neuinstallation, neues Profil, erste Version ohne Stand, entfernte kommen nicht wieder, Profil zieht um), Mischung und Reihenfolge der Liste, Zahl fuer
 * Punkt und Menue mit und ohne Seerr und mit ausgeschalteten Mitteilungen, Kapsel (einmal, Reihenfolge), tolerantes Lesen.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const News = require('../src/shared/app-news');
const N = require('../src/shared/notifications');

const build = News.FIRST; // die Version mit den ersten Neuerungen
const before = News.FIRST - 1; // die Version davor
const t0 = 1_800_000_000_000;
const ids = News.ITEMS.filter((x) => x.since <= build).map((x) => x.id);
const hash = (s) => require('node:crypto').createHash('sha1').update(String(s)).digest('hex').slice(0, 12);

/** Ein Profil, das schon vor dem Update gespeichert war (prepare), mit den Neuerungen der ersten Version. */
function updated(now = t0) {
  const s = News.createStore(null);
  s.prepare();
  s.deliver({ build, now });
  return s;
}

test('Version als Zahl: drei Teile, sonst nicht lesbar', () => {
  assert.equal(News.versionCode('1.2.63'), 1002063);
  assert.equal(News.versionCode('1.10.0'), 1010000);
  assert.ok(News.versionCode('1.2.100') > News.versionCode('1.2.99'));
  assert.equal(News.versionCode('1.2.63-beta'), 1002063);
  for (const v of ['web', '', null, undefined, '1.2', 'x1.2.3']) assert.equal(News.versionCode(v), null, String(v));
  assert.equal(News.FIRST, News.versionCode('1.2.63'));
  assert.ok(ids.every(News.isNews), 'jede Kennung beginnt mit news-');
});

test('Neuinstallation und neues Profil: keine alten Neuerungen, nur der Stand der App', () => {
  const s = News.createStore(null);
  assert.deepEqual(s.deliver({ build, now: t0 }), []);
  assert.equal(s.seenThrough, build);
  assert.deepEqual(s.entries, []);
  assert.deepEqual(s.announce, []);
  // Das naechste Update ohne neue Neuerungen bringt nichts
  assert.deepEqual(s.deliver({ build: build + 1, now: t0 }), []);
  assert.equal(s.seenThrough, build + 1);
});

test('Update: ein Profil von vorher bekommt die Neuerungen einmal, ungelesen, in ihrer Rangfolge, mit der Zeit des Moments', () => {
  const s = News.createStore(null);
  assert.equal(s.prepare(), true);
  assert.equal(s.seenThrough, before);
  assert.equal(s.prepare(), false, 'ein Profil mit Stand bleibt');
  const fresh = s.deliver({ build, now: t0 });
  assert.deepEqual(fresh.map((x) => x.id), ids);
  assert.deepEqual(s.entries.map((x) => x.id), ids);
  assert.ok(s.entries.every((x) => !x.read && x.date === new Date(t0).toISOString()));
  assert.deepEqual(s.announce, ids);
  assert.equal(s.seenThrough, build);
  // Noch einmal (Neustart, Profilwechsel zurueck): nichts doppelt, die Kapsel steht weiter aus
  assert.deepEqual(s.deliver({ build, now: t0 + 1 }), []);
  assert.equal(s.entries.length, ids.length);
  assert.deepEqual(s.announce, ids);
});

test('Ohne lesbare Version bleibt der Speicher unberuehrt (ein neues Profil bleibt neu)', () => {
  const s = News.createStore(null);
  assert.deepEqual(s.deliver({ build: null, now: t0 }), []);
  assert.equal(s.seenThrough, null);
  const u = News.createStore(null);
  u.prepare();
  assert.deepEqual(u.deliver({ build: News.versionCode('web'), now: t0 }), []);
  assert.equal(u.seenThrough, before);
});

test('Plattform und Versionen: nur, was nach dem Stand bis zu dieser Version kam', () => {
  const later = { id: 'news-999-spaeter', since: build + 5, symbol: 'sparkle', key: 'x', target: null };
  const catalog = [...News.ITEMS, later];
  assert.deepEqual(News.due(before, build, catalog).map((x) => x.id), ids);
  assert.deepEqual(News.due(build, build + 4, catalog), []);
  assert.deepEqual(News.due(build, build + 5, catalog).map((x) => x.id), ['news-999-spaeter']);
  const s = updated();
  assert.deepEqual(s.deliver({ build: build + 5, now: t0 + 9, catalog }).map((x) => x.id), ['news-999-spaeter']);
  assert.deepEqual(s.announce, ['news-999-spaeter'], 'die Kapsel nennt nur die letzte Lieferung');
});

test('Gelesen, entfernt, alle: entfernte kommen nicht wieder, Gelesenes faellt aus der Kapsel', () => {
  const s = updated();
  assert.equal(s.markRead(ids[0]), true);
  assert.deepEqual(s.announce, ids.slice(1));
  assert.equal(s.markRead(ids[0]), false, 'schon gelesen');
  assert.equal(s.markRead(ids[0], false), true);
  assert.deepEqual(s.announce, ids.slice(1), 'wieder ungelesen holt die Kapsel nicht zurueck');
  assert.equal(s.markRead('news-unbekannt'), false);
  assert.equal(s.remove(ids[1]), true);
  assert.equal(s.remove(ids[1]), false);
  assert.deepEqual(s.entries.map((x) => x.id), [ids[0], ids[2]]);
  // Ein spaeterer Abgleich (auch mit einem Stand von vorher) bringt die entfernte nicht wieder
  const again = News.createStore(JSON.stringify({ ...JSON.parse(s.serialize()), seenThrough: before }));
  assert.deepEqual(again.deliver({ build, now: t0 }).map((x) => x.id), []);
  assert.equal(s.markAllRead(), true);
  assert.ok(s.entries.every((x) => x.read));
  assert.deepEqual(s.announce, []);
  assert.equal(s.markAllRead(), false);
  assert.equal(s.removeAll(), true);
  assert.deepEqual(s.entries, []);
  assert.equal(s.removeAll(), false);
  const back = News.createStore(JSON.stringify({ ...JSON.parse(s.serialize()), seenThrough: before }));
  assert.deepEqual(back.deliver({ build, now: t0 }), [], 'alle entfernt: keine kommt wieder');
});

test('Kapsel: einmal je Lieferung, in der Rangfolge der Liste, nur Ungelesene', () => {
  const s = updated();
  assert.deepEqual(News.pendingAnnouncement(s), ids);
  s.markRead(ids[0]);
  assert.deepEqual(News.pendingAnnouncement(s), ids.slice(1));
  assert.equal(s.announced(), true);
  assert.deepEqual(News.pendingAnnouncement(s), []);
  assert.equal(s.announced(), false);
  const saved = News.createStore(s.serialize());
  assert.deepEqual(News.pendingAnnouncement(saved), [], 'auch nach einem Neustart nicht wieder');
  assert.deepEqual(News.pendingAnnouncement(null), []);
});

test('Kapsel "Neu: …" wartet auf alles mit Vorrang und entfaellt nie, bevor sie erschien (Apple BottomCapsule.newsNotice)', () => {
  assert.equal(News.capsuleStep({}), 'show');
  for (const k of ['splash', 'otherNotice', 'addressPending', 'playing']) assert.equal(News.capsuleStep({ [k]: true }), 'wait', k);
  // "Verbunden über …" kommt zuerst: bereitgestellt, oder die Pruefung laeuft noch fuer ein Profil mit zweiter Adresse
  assert.equal(News.addressPending({ notice: true }), true);
  assert.equal(News.addressPending({ checkRunning: true, alternate: true }), true);
  assert.equal(News.addressPending({ checkRunning: true, alternate: false }), false, 'ohne zweite Adresse gibt es keinen Hinweis: nichts zu warten');
  assert.equal(News.addressPending({}), false);
});

test('Gespeicherte Fassung wird je Feld tolerant gelesen', () => {
  const text = JSON.stringify({
    seenThrough: 'x',
    entries: [{ id: ids[0], date: 'kaputt', read: false }, { id: 'seerr-1-available', date: new Date(t0).toISOString() }, { id: ids[1], date: new Date(t0).toISOString(), read: 'ja' }, { id: ids[1], date: new Date(t0).toISOString(), read: true }, 5],
    announce: [ids[1], 7, ''],
    removed: 'nein'
  });
  const s = News.createStore(text);
  assert.equal(s.seenThrough, null);
  assert.deepEqual(s.entries, [{ id: ids[1], date: new Date(t0).toISOString(), read: false }]);
  assert.deepEqual(s.announce, [ids[1]]);
  for (const bad of ['{', 'null', '[]', '"x"']) assert.equal(News.createStore(bad).seenThrough, null, bad);
});

// ---------- Mit den Mitteilungen zusammen (createCenter, NotificationNewsTests) ----------

function center({ io = N.memoryIo(), version = build, clock = () => t0 } = {}) {
  const seen = [];
  const c = N.createCenter({ io, hash, now: clock, newsBuild: () => version, onChange: (s) => seen.push(s) });
  return { c, io, seen };
}
/** Eine gespeicherte Mitteilung zu Seerr (Ablage wie createStore) mit dieser Zeit. */
function seerrFile(io, profile, seerr, items, preferences) {
  io.write(`${hash(profile)}-${hash(seerr)}`, JSON.stringify({ items, lastSync: t0, snapshot: {}, preferences }));
}
const seerrItem = (id, ms, read = false) => ({ id: `seerr-${id}-available`, kind: 'available', date: new Date(ms).toISOString(), read, mediaType: 'movie', tmdbId: 100 + id, title: `Film ${id}`, posterPath: null, seasons: [] });

test('Ohne Seerr: die Uebersicht gibt es mit den Neuerungen; Punkt und Kapsel zaehlen sie', () => {
  const { c, io } = center();
  c.prepareNews(['p1']);
  c.activate({ profile: 'p1', seerr: null });
  const s = c.list();
  assert.equal(s.active, false);
  assert.equal(s.available, true);
  assert.equal(s.unread, 3);
  assert.equal(s.notice, 3);
  assert.deepEqual(s.announce, ids);
  assert.deepEqual(s.items, []);
  assert.deepEqual(s.entries.map((x) => [x.type, x.id]), ids.map((id) => ['news', id]));
  assert.ok(io.read(`${hash('p1')}-news`), 'gespeichert unter dem Profil');
  // Ohne Profil keine Uebersicht
  c.activate(null);
  assert.equal(c.summary().available, false);
  assert.equal(c.summary().notice, 0);
});

test('Neues Profil (nach dem ersten Start angemeldet) bekommt keine Neuerungen', () => {
  const { c } = center();
  c.prepareNews([]);
  c.activate({ profile: 'neu', seerr: null });
  assert.equal(c.summary().available, true);
  assert.equal(c.summary().unread, 0);
  assert.deepEqual(c.list().entries, []);
});

test('prepareNews laesst Profile mit Stand unberuehrt', () => {
  const io = N.memoryIo();
  io.write(`${hash('p1')}-news`, JSON.stringify({ seenThrough: build, entries: [], announce: [], removed: [] }));
  const { c } = center({ io });
  c.prepareNews(['p1', 'p2', '']);
  assert.equal(JSON.parse(io.read(`${hash('p1')}-news`)).seenThrough, build);
  assert.equal(JSON.parse(io.read(`${hash('p2')}-news`)).seenThrough, before);
});

test('Mit Seerr: eine Liste, neueste zuerst, Neuerungen vor Mitteilungen bei gleicher Zeit', () => {
  const io = N.memoryIo();
  seerrFile(io, 'p1', 'https://seerr.example', [seerrItem(2, t0 + 5000), seerrItem(1, t0 - 5000, true), seerrItem(3, t0)]);
  const { c } = center({ io });
  c.prepareNews(['p1']);
  c.activate({ profile: 'p1', seerr: 'https://seerr.example' });
  const s = c.list();
  assert.equal(s.active, true);
  assert.deepEqual(
    s.entries.map((x) => x.id),
    ['seerr-2-available', ...ids, 'seerr-3-available', 'seerr-1-available']
  );
  assert.equal(s.unread, 2 + 3);
  assert.equal(s.notice, 2 + 3);
});

test('Ausgeschaltet: kein Punkt und keine Kapsel fuer Neuerungen, die Eintraege bleiben', () => {
  const io = N.memoryIo();
  seerrFile(io, 'p1', 'https://seerr.example', [seerrItem(1, t0)], { enabled: false, system: false, kinds: [...N.KINDS] });
  const { c } = center({ io });
  c.prepareNews(['p1']);
  c.activate({ profile: 'p1', seerr: 'https://seerr.example' });
  const s = c.list();
  assert.equal(s.notice, 0);
  assert.deepEqual(s.announce, []);
  assert.equal(s.unread, 1 + 3);
  assert.equal(s.entries.length, 4);
  c.setPreferences({ enabled: true });
  assert.equal(c.summary().notice, 1 + 3);
  assert.deepEqual(c.summary().announce, ids);
});

test('Seerr trennen laesst die Neuerungen stehen; Profil entfernen nimmt sie mit; Umzug nimmt sie mit', () => {
  const io = N.memoryIo();
  seerrFile(io, 'p1', 'https://seerr.example', [seerrItem(1, t0)]);
  const { c } = center({ io });
  c.prepareNews(['p1']);
  c.activate({ profile: 'p1', seerr: 'https://seerr.example' });
  c.markRead(ids[0]);
  c.forget('p1', 'https://seerr.example');
  c.activate({ profile: 'p1', seerr: null });
  assert.equal(c.summary().available, true);
  assert.deepEqual(c.list().entries.map((x) => x.id), ids, 'Neuerungen bleiben, nicht doppelt');
  assert.equal(c.list().entries[0].read, true);
  // Umzug (Adresse des Servers geaendert): die Neuerungen ziehen mit
  c.move('p1', 'p1b');
  c.activate({ profile: 'p1b', seerr: null });
  assert.equal(io.read(`${hash('p1')}-news`), null);
  assert.deepEqual(c.list().entries.map((x) => x.id), ids);
  // Profil entfernt: sie gehen mit; neu angemeldet ist es ein neues Profil
  c.forget('p1b');
  assert.equal(c.summary().available, false);
  assert.equal(io.read(`${hash('p1b')}-news`), null);
  c.activate({ profile: 'p1b', seerr: null });
  assert.deepEqual(c.list().entries, []);
});

test('Profilwechsel: jedes Profil hat seine Neuerungen und seine Kapsel', () => {
  const { c } = center();
  c.prepareNews(['a', 'b']);
  c.activate({ profile: 'a', seerr: null });
  c.newsAnnounced();
  assert.deepEqual(c.summary().announce, []);
  assert.equal(c.summary().profile, 'a');
  c.activate({ profile: 'b', seerr: null });
  assert.deepEqual(c.summary().announce, ids, 'das andere Profil bekommt seine Kapsel');
  assert.equal(c.summary().profile, 'b', 'der Stand nennt sein Profil (die Oberflaeche wartet, bis sie fuer es steht)');
  c.activate({ profile: 'a', seerr: null });
  assert.deepEqual(c.summary().announce, [], 'gezeigt bleibt gezeigt');
  assert.equal(c.summary().notice, 3, 'die Eintraege bleiben ungelesen mit Punkt');
  c.activate(null);
  assert.equal(c.summary().profile, null);
  assert.equal(c.summary().available, false);
});

test('Lesen, Entfernen und "Alle …" gelten fuer beide Arten; Neuerungen gehen nie an das System', () => {
  const io = N.memoryIo();
  seerrFile(io, 'p1', 'https://seerr.example', [seerrItem(1, t0)]);
  const withdrawn = [];
  const c = N.createCenter({ io, hash, now: () => t0, newsBuild: () => build, onWithdraw: (list) => withdrawn.push(list) });
  c.prepareNews(['p1']);
  c.activate({ profile: 'p1', seerr: 'https://seerr.example' });
  c.markRead(ids[1]);
  c.remove(ids[2]);
  assert.deepEqual(withdrawn, [], 'Neuerungen sind keine Mitteilungen des Systems');
  assert.deepEqual(c.list().entries.map((x) => x.id), [ids[0], ids[1], 'seerr-1-available']);
  c.markAllRead();
  assert.deepEqual(withdrawn, [['seerr-1-available']]);
  assert.equal(c.summary().unread, 0);
  c.removeAll();
  assert.deepEqual(c.list().entries, []);
  // Nur Neuerungen (Seerr leer): "Alle gelesen" und "Alle entfernen" wirken trotzdem
  const { c: d } = center();
  d.prepareNews(['q']);
  d.activate({ profile: 'q', seerr: null });
  d.markAllRead();
  assert.equal(d.summary().unread, 0);
  d.removeAll();
  assert.deepEqual(d.list().entries, []);
});

test('Windows: die Ablage nimmt "<Profil>-news" an, andere Namen nie', () => {
  const fs = require('node:fs');
  const os = require('node:os');
  const path = require('node:path');
  const { notifyIo, ConfigStore } = require('../src/main/config');
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-news-'));
  try {
    const io = notifyIo(dir);
    io.write(`${hash('p1')}-news`, '{"seenThrough":1}');
    io.write(`${hash('p1')}-${hash('s')}`, '{}');
    io.write('news-prepared', 'x');
    io.write(`${hash('p1')}-news2`, 'x');
    io.write('../news', 'x');
    assert.deepEqual(io.names().sort(), [`${hash('p1')}-${hash('s')}`, `${hash('p1')}-news`].sort());
    assert.equal(io.read(`${hash('p1')}-news`), '{"seenThrough":1}');
    // Der Ablauf ueber den echten Speicher: Profil entfernt nimmt seine Neuerungen mit
    const c = N.createCenter({ io, hash, now: () => t0, newsBuild: () => build });
    c.prepareNews(['p2']);
    c.activate({ profile: 'p2', seerr: null });
    assert.equal(c.summary().notice, 3);
    c.forget('p2');
    assert.equal(io.read(`${hash('p2')}-news`), null);
    // Das Merkmal des Geraets steht in config.json und bleibt beim Zuruecksetzen der Einstellungen
    const cfg = new ConfigStore(dir);
    assert.equal(cfg.newsPrepared, false);
    cfg.markNewsPrepared();
    cfg.resetSettings();
    assert.equal(new ConfigStore(dir).newsPrepared, true);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('Gestrichene Neuerung faellt aus der Liste; Version nicht lesbar laesst alles stehen', () => {
  const io = N.memoryIo();
  io.write(`${hash('p1')}-news`, JSON.stringify({ seenThrough: build, entries: [{ id: 'news-000-alt', date: new Date(t0).toISOString(), read: false }, { id: ids[0], date: new Date(t0).toISOString(), read: false }], announce: ['news-000-alt', ids[0]], removed: [] }));
  const { c } = center({ io, version: null });
  c.activate({ profile: 'p1', seerr: null });
  assert.deepEqual(c.list().entries.map((x) => x.id), [ids[0]]);
  assert.equal(c.summary().notice, 1);
  assert.deepEqual(c.summary().announce, [ids[0]]);
});
