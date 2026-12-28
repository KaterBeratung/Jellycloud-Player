'use strict';

// App-Symbol (tools/make-icon.js): die ICO fuer Windows traegt jede Groesse, die Windows bei 100 bis 200 % Skalierung anfordert (sonst rechnet es selbst, mit
// Treppen), sie ist im Paket, das Fenster nimmt dieselbe Datei, und das einfarbige Symbol von Android hat den Umriss der Vorlage.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const ROOT = path.join(__dirname, '..');
const read = (...p) => fs.readFileSync(path.join(ROOT, ...p), 'utf8');

/** Die Bilder einer ICO-Datei: Groesse laut Verzeichnis und laut Bild (PNG) */
function images(file) {
  const b = fs.readFileSync(path.join(ROOT, file));
  assert.deepEqual([b.readUInt16LE(0), b.readUInt16LE(2)], [0, 1], 'Kopf einer ICO-Datei');
  return Array.from({ length: b.readUInt16LE(4) }, (_, i) => {
    const entry = 6 + 16 * i;
    const png = b.subarray(b.readUInt32LE(entry + 12)).subarray(0, b.readUInt32LE(entry + 8));
    assert.equal(png.toString('latin1', 1, 4), 'PNG');
    assert.equal(png.toString('latin1', png.length - 8, png.length - 4), 'IEND', 'Bild ist vollstaendig');
    return { size: b[entry] || 256, width: png.readUInt32BE(16), height: png.readUInt32BE(20) };
  });
}

test('Windows: jede Groesse von 100 bis 200 % liegt fertig in der ICO', () => {
  const list = images('build/icon.ico');
  for (const i of list) assert.deepEqual([i.width, i.height], [i.size, i.size]);
  const sizes = list.map((i) => i.size);
  assert.deepEqual(sizes, [...new Set(sizes)].sort((a, b) => a - b));
  for (const base of [16, 24, 32, 48]) for (const scale of [1, 1.25, 1.5, 1.75, 2]) assert.ok(sizes.includes(base * scale), `${base} px bei ${scale * 100} %`);
  assert.ok(sizes.includes(256));
});

test('Windows: Programm, Installer und Fenster nehmen dieselbe Datei, und sie ist im Paket', () => {
  const { build } = JSON.parse(read('package.json'));
  assert.equal(build.win.icon, 'build/icon.ico');
  assert.ok(build.files.includes('build/icon.ico'));
  const main = read('src/main/main.js');
  assert.match(main, /APP_ICON = path\.join\(ROOT, 'build', 'icon\.ico'\)/);
  assert.equal(main.match(/\bicon: APP_ICON\b/g).length, 2, 'Hauptfenster und Fenster des Players');
});

test('Android: drei Ebenen, die einfarbige mit dem Umriss der Vorlage', () => {
  const res = 'android/app/src/main/res';
  const [, shape] = read('build/symbol/play.svg').match(/ d="([^"]+)"/);
  assert.ok(read(res, 'drawable/ic_launcher_monochrome.xml').includes(`android:pathData="${shape}"`));
  for (const name of ['ic_launcher', 'ic_launcher_round']) {
    const xml = read(res, `mipmap-anydpi-v26/${name}.xml`);
    for (const layer of ['background', 'foreground', 'monochrome']) assert.match(xml, new RegExp(`<${layer} android:drawable="@(mipmap|drawable)/ic_launcher_${layer}"/>`));
  }
});
