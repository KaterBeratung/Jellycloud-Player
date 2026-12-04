'use strict';
/** Logos auf ihre sichtbaren Pixel zuschneiden (src/main/alpha-bounds.js, wie AlphaBounds der Apple-App, Build 113). */
const test = require('node:test');
const assert = require('node:assert/strict');
const { alphaBox, trimLogo, THRESHOLD } = require('../src/main/alpha-bounds');

/** RGBA-Pixel w x h, durchsichtig; `fill(x, y, a)` setzt die Deckkraft eines Pixels. */
function canvas(w, h) {
  const px = new Uint8Array(w * h * 4);
  return { px, w, h, fill: (x, y, a = 255) => (px[(y * w + x) * 4 + 3] = a) };
}

test('Bereich der sichtbaren Pixel', () => {
  const c = canvas(10, 6);
  c.fill(2, 1);
  c.fill(6, 4);
  assert.deepEqual(alphaBox(c.px, c.w, c.h), { x: 2, y: 1, width: 5, height: 4 });
  // Schwacher Schatten unter der Schwelle zaehlt nicht
  c.fill(9, 5, THRESHOLD - 1);
  assert.deepEqual(alphaBox(c.px, c.w, c.h), { x: 2, y: 1, width: 5, height: 4 });
  c.fill(9, 5, THRESHOLD);
  assert.deepEqual(alphaBox(c.px, c.w, c.h), { x: 2, y: 1, width: 8, height: 5 });
  // Nichts sichtbar, leeres oder zu kurzes Bild: kein Bereich
  assert.equal(alphaBox(canvas(4, 4).px, 4, 4), null);
  assert.equal(alphaBox(new Uint8Array(0), 0, 0), null);
  assert.equal(alphaBox(new Uint8Array(8), 4, 4), null);
});

/** Ersatz fuer nativeImage von Electron: kennt Groesse, Pixel (BGRA) und merkt sich den Zuschnitt. */
function fakeNative(c, { empty = false } = {}) {
  const cuts = [];
  return {
    cuts,
    createFromBuffer: () => ({
      isEmpty: () => empty,
      getSize: () => ({ width: c.w, height: c.h }),
      toBitmap: () => Buffer.from(c.px),
      crop: (r) => {
        cuts.push(r);
        return { toPNG: () => Buffer.from('zugeschnitten') };
      }
    })
  };
}

test('Logo mit Rand wird zugeschnitten, ohne Rand bleibt es unveraendert', () => {
  // Schriftzug nur in der linken Haelfte (wie MOCK_LOGO_PAD der Apple-App)
  const padded = canvas(20, 8);
  for (let x = 1; x < 9; x++) for (let y = 2; y < 6; y++) padded.fill(x, y);
  const n = fakeNative(padded);
  assert.equal(String(trimLogo(Buffer.alloc(1), n)), 'zugeschnitten');
  assert.deepEqual(n.cuts, [{ x: 1, y: 2, width: 8, height: 4 }]);

  const full = canvas(3, 2);
  for (let x = 0; x < 3; x++) for (let y = 0; y < 2; y++) full.fill(x, y);
  assert.equal(trimLogo(Buffer.alloc(1), fakeNative(full)), null, 'ohne durchsichtigen Rand: Original');
  assert.equal(trimLogo(Buffer.alloc(1), fakeNative(canvas(3, 2))), null, 'nichts sichtbar: Original');
  assert.equal(trimLogo(Buffer.alloc(1), fakeNative(padded, { empty: true })), null, 'nicht lesbar: Original');
});
