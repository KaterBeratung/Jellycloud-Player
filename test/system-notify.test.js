'use strict';

// Mitteilungen des Systems unter Windows (src/main/system-notify.js, Plan P18) mit einer Attrappe statt der Notification von Electron: Zeigen ohne Ton bei
// vorderem Fenster, dieselbe Kennung ersetzt, Zuruecknehmen einzeln und je Profil, Antippen liefert das Ziel, ungueltiges faellt weg. Seit 1.2.82 (Apple
// 117.7, Plan-Apple-B118 R7) mit dem Plakat: hoechstens posterWait, Reihenfolge bleibt, Zurueckgenommenes erscheint nicht mehr.
const test = require('node:test');
const assert = require('node:assert/strict');
const { SystemNotifier, KEEP, POSTER_WAIT_MS, ICON_SIDE, posterIcon } = require('../src/main/system-notify');

function fakeElectron() {
  const made = [];
  const create = (options) => {
    const handlers = {};
    const n = {
      options,
      shown: false,
      closed: false,
      on: (ev, cb) => (handlers[ev] = cb),
      show: () => (n.shown = true),
      close: () => (n.closed = true),
      emit: (ev) => handlers[ev]?.()
    };
    made.push(n);
    return n;
  };
  return { made, create };
}
const msg = (key, id, extra = {}) => ({ id: `${key}.${id}`, title: 'Anfrage genehmigt', body: '„Film“ wurde genehmigt und wird jetzt beschafft.', preview: 'Neuigkeit zu einer Anfrage', target: { id, mediaType: 'movie', tmdbId: 5, title: 'Film', profile: key }, ...extra });
const withPoster = (key, id, posterPath = '/plakat00001.jpg') => {
  const m = msg(key, id);
  m.target.posterPath = posterPath;
  return m;
};
/** Ein Versprechen, das der Test von aussen erfuellt (ein Plakat, das „gerade laedt“) */
function deferred() {
  let resolve;
  const promise = new Promise((r) => (resolve = r));
  return { promise, resolve };
}
const tick = () => new Promise((r) => setImmediate(r));

test('Zeigen: Titel und Text der App; ohne Ton, wenn das Fenster vorn ist; dieselbe Kennung ersetzt die alte', async () => {
  const e = fakeElectron();
  let front = false;
  const n = new SystemNotifier({ create: e.create, isForeground: () => front });
  await n.show([msg('aaaaaaaaaaaa', 'seerr-1-approved')]);
  assert.equal(e.made.length, 1);
  assert.deepEqual(e.made[0].options, { title: 'Anfrage genehmigt', body: '„Film“ wurde genehmigt und wird jetzt beschafft.', silent: false }, 'ohne Plakat ohne Bild');
  assert.ok(e.made[0].shown);
  front = true;
  await n.show([msg('aaaaaaaaaaaa', 'seerr-1-approved')]);
  assert.ok(e.made[0].closed, 'die alte ist weg');
  assert.equal(e.made[1].options.silent, true, 'App vorn: ohne Ton');
  assert.equal(n.shown.size, 1);
});

test('Zuruecknehmen: einzeln (gelesen, entfernt) und alle eines Profils; unbekannte Kennungen aendern nichts', async () => {
  const e = fakeElectron();
  const n = new SystemNotifier({ create: e.create });
  await n.show([msg('aaaaaaaaaaaa', 'seerr-1-approved'), msg('aaaaaaaaaaaa', 'seerr-2-available'), msg('bbbbbbbbbbbb', 'seerr-1-approved')]);
  n.withdraw(['aaaaaaaaaaaa.seerr-1-approved', 'aaaaaaaaaaaa.seerr-9-failed']);
  assert.deepEqual(e.made.map((x) => x.closed), [true, false, false]);
  n.withdrawProfile('aaaaaaaaaaaa');
  assert.deepEqual(e.made.map((x) => x.closed), [true, true, false], 'die des anderen Profils bleibt');
  assert.deepEqual([...n.shown.keys()], ['bbbbbbbbbbbb.seerr-1-approved']);
});

test('Antippen liefert das Ziel (ungeprueft: ob es zum aktiven Profil gehoert, entscheidet die Rueckseite)', async () => {
  const e = fakeElectron();
  const clicks = [];
  const n = new SystemNotifier({ create: e.create, onClick: (t) => clicks.push(t) });
  await n.show([msg('aaaaaaaaaaaa', 'seerr-1-approved')]);
  e.made[0].emit('click');
  assert.deepEqual(clicks, [{ id: 'seerr-1-approved', mediaType: 'movie', tmdbId: 5, title: 'Film', profile: 'aaaaaaaaaaaa' }]);
});

test('Ungueltige Mitteilungen fallen weg; ohne Mitteilungen im System nichts; hoechstens so viele, wie die App Eintraege hat', async () => {
  const e = fakeElectron();
  const n = new SystemNotifier({ create: e.create });
  await n.show([{ id: 'https://server|nutzer.seerr-1-approved', title: 'x', body: 'y' }, { id: 'aaaaaaaaaaaa.seerr-1-approved', title: 5, body: 'y' }, null]);
  assert.equal(e.made.length, 0);
  const off = new SystemNotifier({ create: e.create, isSupported: () => false });
  await off.show([msg('aaaaaaaaaaaa', 'seerr-1-approved')]);
  assert.equal(e.made.length, 0);
  assert.deepEqual(off.status(), { supported: false, permission: 'unsupported', settings: false });
  assert.deepEqual(n.status(), { supported: true, permission: 'unknown', settings: true }, 'Windows sagt nicht, ob es sie zeigt');
  assert.deepEqual(n.request(), n.status(), 'und fragt nicht nach einer Erlaubnis');
  await n.show(Array.from({ length: KEEP + 5 }, (_, i) => msg('aaaaaaaaaaaa', `seerr-${i + 1}-approved`)));
  assert.equal(n.shown.size, KEEP);
  assert.ok(e.made[0].closed && !e.made.at(-1).closed, 'die aeltesten gehen zuerst');
});

test('Ein Fehler des Systems beim Zeigen haelt die uebrigen nicht auf', async () => {
  let i = 0;
  const e = fakeElectron();
  const n = new SystemNotifier({ create: (o) => (++i === 1 ? (() => { throw new Error('kaputt'); })() : e.create(o)) });
  await n.show([msg('aaaaaaaaaaaa', 'seerr-1-approved'), msg('aaaaaaaaaaaa', 'seerr-2-approved')]);
  assert.equal(e.made.length, 1);
  assert.deepEqual([...n.shown.keys()], ['aaaaaaaaaaaa.seerr-2-approved']);
});

test('Plakat (Apple 117.7): die Mitteilung traegt das Bild zum Ziel; ohne posterPath wird keins geholt; ein Fehler beim Laden ergibt eine ohne Bild', async () => {
  assert.equal(POSTER_WAIT_MS, 6000, 'wie Apple posterWait');
  const e = fakeElectron();
  const asked = [];
  const n = new SystemNotifier({
    create: e.create,
    loadPoster: async (t) => {
      asked.push(t.posterPath);
      if (t.posterPath === '/kaputt00001.jpg') throw new Error('Netz');
      return { bild: t.posterPath };
    }
  });
  await n.show([withPoster('aaaaaaaaaaaa', 'seerr-1-approved'), msg('aaaaaaaaaaaa', 'seerr-2-approved'), withPoster('aaaaaaaaaaaa', 'seerr-3-approved', '/kaputt00001.jpg')]);
  assert.deepEqual(asked, ['/plakat00001.jpg', '/kaputt00001.jpg']);
  assert.deepEqual(e.made.map((x) => x.options.icon ?? null), [{ bild: '/plakat00001.jpg' }, null, null]);
  assert.deepEqual([...n.shown.keys()], ['aaaaaaaaaaaa.seerr-1-approved', 'aaaaaaaaaaaa.seerr-2-approved', 'aaaaaaaaaaaa.seerr-3-approved'], 'alle drei, in ihrer Reihenfolge');
});

test('Plakat zu langsam: nach posterWait ohne Bild; die Reihenfolge bleibt, auch wenn ein spaeteres Plakat schneller ist', async () => {
  const e = fakeElectron();
  const slow = deferred();
  const n = new SystemNotifier({
    create: e.create,
    posterWait: 40,
    loadPoster: (t) => (t.posterPath === '/langsam0001.jpg' ? slow.promise : Promise.resolve({ bild: t.posterPath }))
  });
  const done = n.show([withPoster('aaaaaaaaaaaa', 'seerr-1-approved', '/langsam0001.jpg'), withPoster('aaaaaaaaaaaa', 'seerr-2-approved')]);
  await tick();
  assert.equal(e.made.length, 0, 'die zweite wartet auf die erste');
  const t0 = Date.now();
  await done;
  assert.ok(Date.now() - t0 >= 30, 'gewartet bis zur Grenze');
  assert.deepEqual(e.made.map((x) => x.options.icon ?? null), [null, { bild: '/plakat00001.jpg' }], 'die erste ohne Bild, die zweite mit');
  slow.resolve({ bild: 'zu spaet' });
  await tick();
  assert.equal(e.made.length, 2, 'das spaete Plakat zeigt nichts nach');
});

test('Zurueckgenommen oder ersetzt, waehrend das Plakat laedt: erscheint nicht (auch nicht je Profil), die anderen schon', async () => {
  const e = fakeElectron();
  const gates = new Map();
  const n = new SystemNotifier({
    create: e.create,
    loadPoster: (t) => {
      const d = deferred();
      gates.set(`${t.profile}.${t.id}|${t.posterPath}`, d);
      return d.promise;
    }
  });
  const first = n.show([withPoster('aaaaaaaaaaaa', 'seerr-1-approved'), withPoster('aaaaaaaaaaaa', 'seerr-2-approved'), withPoster('bbbbbbbbbbbb', 'seerr-1-approved')]);
  await tick();
  n.withdraw(['aaaaaaaaaaaa.seerr-1-approved']);
  n.withdrawProfile('bbbbbbbbbbbb');
  for (const d of gates.values()) d.resolve({ bild: 1 });
  await first;
  assert.deepEqual([...n.shown.keys()], ['aaaaaaaaaaaa.seerr-2-approved']);
  assert.equal(e.made.length, 1);

  // Dieselbe Kennung noch einmal, solange die erste laedt: nur die neuere erscheint, einmal
  gates.clear();
  const older = n.show([withPoster('aaaaaaaaaaaa', 'seerr-5-available')]);
  const newer = n.show([withPoster('aaaaaaaaaaaa', 'seerr-5-available', '/neuer000001.jpg')]);
  await tick();
  assert.equal(gates.size, 2, 'beide Plakate angefragt');
  gates.get('aaaaaaaaaaaa.seerr-5-available|/plakat00001.jpg').resolve({ bild: 'aelter' });
  gates.get('aaaaaaaaaaaa.seerr-5-available|/neuer000001.jpg').resolve({ bild: 'neuer' });
  await Promise.all([older, newer]);
  assert.equal(e.made.length, 2, 'eine einzige weitere Mitteilung');
  assert.deepEqual(e.made[1].options.icon, { bild: 'neuer' }, 'die neuere');
  assert.ok(e.made[1].shown && !e.made[1].closed);
});

/** Ersatz fuer nativeImage: Bilder als BGRA-Pixel; resize streckt nach dem naechsten Nachbarn (wie in now-playing-art.test.js) */
function fakeNative() {
  const make = (w, h, px) => ({
    w,
    h,
    px,
    isEmpty: () => w === 0,
    getSize: () => ({ width: w, height: h }),
    toBitmap: () => Buffer.from(px),
    resize: ({ width, height }) => {
      const out = Buffer.alloc(width * height * 4);
      for (let y = 0; y < height; y++) {
        for (let x = 0; x < width; x++) {
          const s = (Math.floor((y * h) / height) * w + Math.floor((x * w) / width)) * 4;
          px.copy(out, (y * width + x) * 4, s, s + 4);
        }
      }
      return make(width, height, out);
    }
  });
  const images = new Map();
  return {
    createFromBuffer: (buf) => images.get(String(buf)) ?? make(0, 0, Buffer.alloc(0)),
    createFromBitmap: (px, { width, height }) => make(width, height, Buffer.from(px)),
    add(name, w, h, pixel) {
      const px = Buffer.alloc(w * h * 4);
      for (let i = 0; i < w * h; i++) Buffer.from(pixel).copy(px, i * 4);
      images.set(name, make(w, h, px));
    }
  };
}
const at = (img, x, y) => [...img.px.subarray((y * img.w + x) * 4, (y * img.w + x) * 4 + 4)];

test('Bild links in der Mitteilung: das Plakat ganz und mittig auf einem durchsichtigen Quadrat (Hochformat nicht beschnitten)', () => {
  const n = fakeNative();
  n.add('plakat', 200, 300, [10, 20, 200, 255]);
  const icon = posterIcon(Buffer.from('plakat'), n);
  assert.equal(icon.w, ICON_SIDE);
  assert.equal(icon.h, ICON_SIDE);
  // 2:3 in 96: 64 breit, ab x = 16, ganze Hoehe
  assert.deepEqual(at(icon, 48, 0), [10, 20, 200, 255], 'oben Mitte: Plakat (ganze Hoehe)');
  assert.deepEqual(at(icon, 48, 95), [10, 20, 200, 255], 'unten Mitte: Plakat');
  assert.deepEqual(at(icon, 16, 48), [10, 20, 200, 255], 'linke Kante des Plakats');
  assert.deepEqual(at(icon, 15, 48), [0, 0, 0, 0], 'links daneben durchsichtig');
  assert.deepEqual(at(icon, 79, 48), [10, 20, 200, 255], 'rechte Kante des Plakats');
  assert.deepEqual(at(icon, 80, 48), [0, 0, 0, 0], 'rechts daneben durchsichtig');
  // Querformat: ganze Breite, oben und unten durchsichtig
  n.add('quer', 300, 150, [1, 2, 3, 255]);
  const wide = posterIcon(Buffer.from('quer'), n);
  assert.deepEqual(at(wide, 0, 48), [1, 2, 3, 255]);
  assert.deepEqual(at(wide, 48, 23), [0, 0, 0, 0]);
  assert.deepEqual(at(wide, 48, 24), [1, 2, 3, 255]);
  assert.equal(posterIcon(Buffer.from('fehlt'), n), null, 'nicht lesbar: kein Bild');
});
