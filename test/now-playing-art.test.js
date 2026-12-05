'use strict';
/** Bild fuer „Laeuft gerade“ von Windows (src/main/now-playing-art.js, wie NowPlayingArtwork der Apple-App, Build 105). */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { SIDE, logoFrame, squareLogo, posterUrl, createNowPlayingArt } = require('../src/main/now-playing-art');

test('Lage des Logos: so gross wie moeglich innerhalb von 8 % Rand, mittig, Seitenverhaeltnis bleibt (Zahlen der Apple-Tests)', () => {
  const wide = logoFrame(900, 270, 600);
  assert.equal(wide.width, 504); // 600 x (1 - 2 x 0,08)
  assert.equal(wide.height, 151); // 504 x 270 / 900 = 151,2
  assert.equal(wide.x + wide.width / 2, 300);
  assert.ok(Math.abs(wide.y + wide.height / 2 - 300) <= 0.5);
  const tall = logoFrame(200, 400, 600);
  assert.equal(tall.height, 504);
  assert.equal(tall.width, 252);
  assert.equal(tall.x + tall.width / 2, 300);
  assert.equal(logoFrame(0, 0), null);
  assert.equal(logoFrame(100, 0), null);
});

/**
 * Ersatz fuer nativeImage: Bilder als BGRA-Pixel (vormultipliziert wie bei Electron). resize streckt nach dem naechsten Nachbarn, toPNG/toJPEG geben
 * die Pixel mit Groesse zurueck, damit der Test sie lesen kann.
 */
function fakeNative() {
  const make = (w, h, px) => ({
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
    },
    toPNG: () => ({ kind: 'png', w, h, px }),
    toJPEG: () => ({ kind: 'jpg', w, h, px })
  });
  const images = new Map();
  return {
    images,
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

test('Quadrat: 600 x 600, Ecke schwarz und deckend, Mitte zeigt das Logo, halbdurchsichtige Pixel als fertige Farbe auf Schwarz', () => {
  const n = fakeNative();
  n.add('weiss', 300, 90, [255, 255, 255, 255]);
  const art = squareLogo(Buffer.from('weiss'), n);
  assert.equal(art.w, SIDE);
  assert.equal(art.h, SIDE);
  assert.deepEqual(at(art, 5, 5), [0, 0, 0, 255], 'Ecke schwarz');
  assert.deepEqual(at(art, 300, 300), [255, 255, 255, 255], 'Mitte weiss');
  // Gegenprobe zum Rand: knapp innerhalb und ausserhalb der Kante des Logos (Breite 504 ab x = 48)
  assert.deepEqual(at(art, 48, 300), [255, 255, 255, 255]);
  assert.deepEqual(at(art, 47, 300), [0, 0, 0, 255]);
  // Rot zu 50 % deckend, vormultipliziert (B 0, G 0, R 128, A 128): auf Schwarz dunkelrot und deckend
  n.add('rot', 10, 10, [0, 0, 128, 128]);
  assert.deepEqual(at(squareLogo(Buffer.from('rot'), n), 300, 300), [0, 0, 128, 255]);
  assert.equal(squareLogo(Buffer.from('fehlt'), n), null, 'nicht lesbar');
});

test('Plakat: beim Film das eigene, bei der Folge das der Serie; ohne Bild-Tag keins', () => {
  const id = 'a'.repeat(32);
  const series = 'b'.repeat(32);
  assert.match(posterUrl({ Id: id, Type: 'Movie', ImageTags: { Primary: 'p1' } }), new RegExp(`^jellycloud://img/${id}/Primary\\?maxWidth=600&quality=90&tag=p1$`));
  assert.match(posterUrl({ Id: id, Type: 'Episode', SeriesId: series, SeriesPrimaryImageTag: 's1', ImageTags: { Primary: 'e1' } }), new RegExp(`/img/${series}/Primary\\?.*tag=s1`));
  assert.equal(posterUrl({ Id: id, Type: 'Movie', ImageTags: {} }), null);
  assert.equal(posterUrl({ Id: 'kaputt', Type: 'Movie', ImageTags: { Primary: 'p1' } }), null);
});

test('Je Titel einmal gebaut: Logo vor Plakat, ohne lesbares Logo das Plakat, sonst nichts; nur die Datei des laufenden Titels bleibt', async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-np-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const n = fakeNative();
  n.add('logo', 300, 100, [255, 255, 255, 255]);
  n.add('plakat', 40, 60, [10, 20, 30, 255]);
  const asked = [];
  const loadImage = async (address) => {
    asked.push(address);
    if (address.includes('/Logo')) return address.includes('tag=svg') ? { buf: Buffer.from('svg'), type: 'image/svg+xml' } : { buf: Buffer.from('logo'), type: 'image/png' };
    if (address.includes('/Primary')) return { buf: Buffer.from('plakat'), type: 'image/jpeg' };
    return null;
  };
  // Die Dateien schreibt der Test nicht wirklich als Bild: der Ersatz liefert ein Objekt, writeFile braucht Daten
  const native = { ...n, createFromBitmap: (px, s) => ({ toPNG: () => Buffer.from(`png ${s.width}x${s.height}`) }), createFromBuffer: (buf) => {
    const img = n.createFromBuffer(buf);
    return { ...img, resize: (o) => img.resize(o), toJPEG: () => Buffer.from('jpg') };
  } };
  const art = createNowPlayingArt({ loadImage, nativeImage: native, dir });
  const movie = { Id: 'c'.repeat(32), Type: 'Movie', ImageTags: { Logo: 'l1', Primary: 'p1' } };
  const first = await art.forItem(movie);
  assert.match(first, /\.png$/);
  assert.equal(fs.readFileSync(first, 'utf8'), 'png 600x600');
  assert.equal(await art.forItem(movie), first, 'derselbe Titel: dieselbe Datei');
  assert.equal(asked.filter((a) => a.includes('/Logo')).length, 1, 'einmal geladen');

  const noLogo = { Id: 'd'.repeat(32), Type: 'Movie', ImageTags: { Primary: 'p2' } };
  const second = await art.forItem(noLogo);
  assert.match(second, /\.jpg$/);
  assert.deepEqual(fs.readdirSync(dir), [path.basename(second)], 'das Bild des vorigen Titels ist weg');

  const svgLogo = { Id: 'e'.repeat(32), Type: 'Movie', ImageTags: { Logo: 'svg', Primary: 'p3' } };
  assert.match(await art.forItem(svgLogo), /\.jpg$/, 'Logo nicht lesbar: Plakat');
  assert.equal(await art.forItem({ Id: 'f'.repeat(32), Type: 'Movie', ImageTags: {} }), null, 'weder Logo noch Plakat');
});
