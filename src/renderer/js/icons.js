// Phosphor Icons 2.1.1, MIT (THIRD-PARTY.txt). Originalpfade im 256er-Raster; nur heart-off und key-off sind daraus zusammengesetzt, im Stil von bell-slash.
// Aus derselben Datei baut die Android-App ihre Symbole (android/app/build.gradle).
import phosphor from './phosphor.json' with { type: 'json' };

// Eigene Zeichen im 24er-Raster: Logo und Fensterknoepfe; dazu das Zeichen von Google Cast. Alles Konstanten, daher als innerHTML sicher.
const S = 'fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"';

// Google Cast: "cast" und "cast_connected" der Material Icons (Apache 2.0, THIRD-PARTY.txt), unveraendert, nur je Welle ein eigener Pfad (waehrend des
// Verbindens laufen sie nacheinander: .gcast-waves in app.css und player.css). Das Zeichen ist vorgegeben, darum nicht aus Phosphor.
const CAST_WAVES = ['M1 18v3h3c0-1.66-1.34-3-3-3z', 'M1 14v2c2.76 0 5 2.24 5 5h2c0-3.87-3.13-7-7-7z', 'M1 10v2c4.97 0 9 4.03 9 9h2c0-6.08-4.93-11-11-11z'].map((d) => `<path class="wave" fill="currentColor" d="${d}"/>`).join('');
const CAST_FRAME = '<path fill="currentColor" d="M21 3H3c-1.1 0-2 .9-2 2v3h2V5h18v14h-7v2h7c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z"/>';

const own = {
  gcast: CAST_FRAME + CAST_WAVES,
  'gcast-on': `${CAST_FRAME}<path fill="currentColor" d="M19 7H5v1.63c3.96 1.28 7.09 4.41 8.37 8.37H19z"/>${CAST_WAVES}`,
  'win-min': `<path ${S} d="M6 12h12"/>`,
  'win-max': `<rect ${S} x="6.5" y="6.5" width="11" height="11" rx="1.5"/>`,
  'win-restore': `<rect ${S} x="5.5" y="9" width="9.5" height="9.5" rx="1.5"/><path ${S} d="M9 6.8c.3-.5.8-.8 1.4-.8h6.1c1.1 0 2 .9 2 2v6.1c0 .6-.3 1.1-.8 1.4"/>`,
  'win-close': `<path ${S} d="M6 6l12 12M18 6 6 18"/>`,
  // Logo: Wolke als Umriss mit Play-Symbol (das App-Symbol zeigt seit 1.2.142 nur das Dreieck). Die Farbe kommt aus der Textfarbe (.brand-mark).
  'cloud-logo': `<g transform="translate(0 1.73) scale(0.046875)" stroke="currentColor" stroke-linejoin="round" stroke-linecap="round"><path d="M126 351H400A64 64 0 0 0 400 223A64 64 0 0 0 312 152A103 103 0 0 0 127 198A77 77 0 0 0 126 351Z" fill="none" stroke-width="34"/><path d="M231 193L231 271L299 232Z" fill="currentColor" stroke-width="18"/></g>`
};

// Rand um Zeichen, die ihr Feld sonst staerker fuellen als die anderen: gefuellte Flaechen und die fetten Striche der Winkel und des Hakens. Umrisse bleiben
// ohne Rand, sonst waeren ihre Striche ungleich dick. Dieselben Werte in Android (design/Icons.kt).
const MARGIN = { play: 28, pause: 28, stop: 44, 'skip-next': 20, star: 14, check: 20, 'chevron-left': 20, 'chevron-right': 20, 'chevron-up': 20, 'chevron-down': 20 };

// Sprung im Player: der Pfeilkreis (dreht sich allein, player.js) und die eingestellte Zahl darin
const JUMP = { back10: 'restart', fwd10: 'refresh' };

export function iconSvg(name, size = 20) {
  const svg = (box, body) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${box}" width="${size}" height="${size}" aria-hidden="true" focusable="false">${body}</svg>`;
  if (Object.hasOwn(own, name)) return svg('0 0 24 24', own[name]);
  const m = MARGIN[name] ?? 0;
  const path = `<path fill="currentColor" d="${phosphor[JUMP[name] ?? name] ?? phosphor.info}"/>`;
  const number = `<text x="128" y="154" font-size="74" font-weight="700" text-anchor="middle" fill="currentColor" font-family="Segoe UI,sans-serif">10</text>`;
  return svg(`${-m} ${-m} ${256 + 2 * m} ${256 + 2 * m}`, JUMP[name] ? `<g>${path}</g>${number}` : path);
}
