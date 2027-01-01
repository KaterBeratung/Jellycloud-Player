// Tags zeichnen (Formate, Wiedergabe). Welche Tags ein Titel bekommt und ihre Farben stehen in src/shared/media-tags.js (window.JCMediaTags);
// hier nur die Darstellung, eine fuer alle Stellen: Karten, Banner, Detailseite (und spaeter der Player). Vorlage: MediaTagChip und
// MediaTagGlow der Apple-App (Design/MediaTagView.swift).
//
// Aufbau eines hervorgehobenen Tags (CSS .tag.hl in app.css): Flaeche aus den zwei Farben, auf feste Helligkeit gebracht (96 %), Tiefe
// (oben Weiss 6 %, unten Schwarz 12 %), Kontur 1 px aus den zwei Farben, Schrift in der aufgehellten Mitte. Der Schein ist ein fertiges Bild
// je Farbe, Groesse und Staerke, einmal mit einem Canvas gerechnet (zwei weiche Schatten der Kapsel, innen ausgespart, die zwei Farben quer
// darueber) und als border-image auf jede Breite gedehnt: keine Unschaerfe zur Laufzeit, keine Bewegung, gehoert nicht zum Layout.

import { getLocale } from './i18n.js';

const Tags = window.JCMediaTags;
const glowCache = new Map();

const rgba = (hex, a) => {
  const n = parseInt(hex.slice(1), 16);
  return `rgb(${(n >> 16) & 255} ${(n >> 8) & 255} ${n & 255} / ${Math.round(a * 1000) / 1000})`;
};

/** Der Schein als Wert fuer border-image (mit Raendern, die beim Dehnen fest bleiben); einmal je Art, Groesse, Staerke und Pixeldichte. */
function glowImage(kind, sizeName, strength) {
  const dpr = Math.max(1, Math.min(3, Math.round((window.devicePixelRatio || 1) * 4) / 4));
  const key = `${kind}|${sizeName}|${strength}|${dpr}`;
  const hit = glowCache.get(key);
  if (hit) return hit;
  const p = Tags.paint(kind);
  const { height, reach } = Tags.SIZES[sizeName];
  const stretch = 12; // dehnbares Mittelstueck
  const w = height + 2 * reach + stretch;
  const hgt = height + 2 * reach;
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(w * dpr);
  canvas.height = Math.round(hgt * dpr);
  const g = canvas.getContext('2d');
  g.scale(dpr, dpr);
  const capsule = (x, y, cw, ch) => {
    g.beginPath();
    g.roundRect(x, y, cw, ch, ch / 2);
  };
  // 1. Form des Scheins: zwei weiche Schatten der Kapsel, ein enger heller und ein weiter schwacher (Schattenunschaerfe in Bildpunkten)
  for (const [blur, alpha] of [[reach * 0.45, 1], [reach * 0.9, 0.75]]) {
    g.save();
    g.shadowColor = `rgb(255 255 255 / ${alpha})`;
    g.shadowBlur = blur * dpr;
    g.fillStyle = '#fff';
    capsule(reach, reach, w - 2 * reach, height);
    g.fill();
    g.restore();
  }
  // 2. Unter dem Tag selbst liegt nichts (nur ein halber Punkt unter seiner Kontur)
  g.globalCompositeOperation = 'destination-out';
  capsule(reach + 0.5, reach + 0.5, w - 2 * reach - 1, height - 1);
  g.fill();
  // 3. Die zwei Farben quer darueber, nur dort, wo Schein ist
  g.globalCompositeOperation = 'source-in';
  const grad = g.createLinearGradient(reach, 0, w - reach, 0);
  grad.addColorStop(0, rgba(p.glowStart, strength));
  grad.addColorStop(1, rgba(p.glowEnd, strength));
  g.fillStyle = grad;
  g.fillRect(0, 0, w, hgt);
  // 4. Aufteilung fuer border-image in ganzen Bildpunkten: oben und unten feste Raender, dazwischen bleibt immer ein Streifen von mindestens
  //    zwei Bildpunkten (frueher auf halbe Hoehe gerundet: bei 125 % oder 150 % war er leer, der Schein hatte links und rechts auf halber
  //    Hoehe eine dunkle Luecke). Die Raender werden in genau ihrer Bildgroesse gezeichnet, nichts wird verzerrt.
  const sliceV = Math.floor((canvas.height - 2) / 2);
  const sliceH = Math.floor((reach + height / 2) * dpr);
  const capV = sliceV / dpr;
  const capH = sliceH / dpr;
  const value = {
    image: `url(${canvas.toDataURL('image/png')}) ${sliceV} ${sliceH} fill / ${capV}px ${capH}px stretch`,
    capV,
    capH,
    reach
  };
  glowCache.set(key, value);
  return value;
}

// Das Doppel-D: zwei D, die sich ansehen (selbst gezeichnet wie in der Apple-App)
const DOLBY_MARK = 'M0 0h3c5.5 0 9 4 9 9s-3.5 9-9 9H0zM26 0h-3c-5.5 0-9 4-9 9s3.5 9 9 9h3z';

/**
 * "Dolby Vision", "Dolby Atmos", "Dolby TrueHD" wie in der Apple-App (Build 149): das Doppel-D in der Farbe der Schrift anstelle des Worts
 * "Dolby". Vorgelesen wird weiter der volle Name.
 */
function dolbyLabel(rest) {
  const word = document.createElement('span');
  word.className = 'sr-only';
  word.textContent = 'Dolby ';
  const mark = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  mark.setAttribute('viewBox', '0 0 26 18');
  mark.setAttribute('class', 'dolby');
  mark.setAttribute('aria-hidden', 'true');
  mark.append(document.createElementNS('http://www.w3.org/2000/svg', 'path'));
  mark.firstChild.setAttribute('d', DOLBY_MARK);
  const label = document.createElement('span');
  label.append(word, mark, rest);
  return label;
}

/**
 * Ein Tag. size: 'compact' (Karten, Banner, Player) | 'regular' (Detailseite); surface: 'image' (ueber Bildern) | 'dark' (Player) | 'page'
 * (auf der Seite, Wiedergabe-Tags dort ruhiger); short: Kurzform ("Atmos", "TrueHD").
 */
export function mediaTag(tag, { size = 'compact', surface = 'image', short = false } = {}) {
  const el = document.createElement('span');
  el.className = `tag ${size} on-${surface}${tag.highlighted ? ' hl' : ''}`;
  el.dataset.kind = tag.kind;
  const text = short ? tag.short : tag.text;
  el.append(tag.text.startsWith('Dolby ') ? dolbyLabel(text.replace(/^Dolby /, '')) : text);
  const p = tag.highlighted ? Tags.paint(tag.kind) : null;
  if (p) {
    const e = Tags.emphasis(tag.kind, surface);
    const glow = glowImage(tag.kind, size, Math.round(e.glow * 1000) / 1000);
    const s = el.style;
    s.setProperty('--fa', rgba(p.fillStart, Tags.STRENGTH.fillOpacity));
    s.setProperty('--fb', rgba(p.fillEnd, Tags.STRENGTH.fillOpacity));
    s.setProperty('--oa', rgba(p.outlineStart, e.outline));
    s.setProperty('--ob', rgba(p.outlineEnd, e.outline));
    s.setProperty('--ink', p.ink);
    s.setProperty('--glow', glow.image);
    s.setProperty('--capv', `${glow.capV}px`);
    s.setProperty('--caph', `${glow.capH}px`);
    s.setProperty('--reach', `${glow.reach}px`);
  }
  return el;
}

/**
 * Eine Reihe Tags in einer Zeile, gleicher Abstand. max: hoechstens so viele (Karten 2, Banner 3). fit: reicht die Zeile nicht, fallen die
 * hinteren weg (statt umzubrechen oder abgeschnitten zu werden); die Reihe prueft das bei jeder Groessenaenderung.
 * Gibt null zurueck, wenn es nichts zu zeigen gibt.
 */
export function mediaTagRow(tags, { size = 'compact', surface = 'image', short = false, max = Infinity, fit = false, cls = '' } = {}) {
  const list = (tags ?? []).slice(0, max);
  if (!list.length) return null;
  const row = document.createElement('div');
  row.className = `tags ${size} on-${surface}${cls ? ` ${cls}` : ''}`;
  for (const t of list) row.append(mediaTag(t, { size, surface, short }));
  if (fit) fitRow(row);
  return row;
}

/**
 * Laesst hintere Tags weg, solange die Reihe breiter ist als ihr Platz. Gemessen wird am letzten gezeigten Tag, nicht an scrollWidth: der Schein der
 * hervorgehobenen Tags (.tag.hl::before) ragt einige Pixel ueber ihren Rand und zaehlte sonst als Ueberlauf; dann blieb vom Kopf der Detailseite nur das erste Tag.
 */
function fitRow(row) {
  const overflows = (kids) => {
    const last = kids.findLast((k) => !k.hidden);
    return !!last && last.getBoundingClientRect().right > row.getBoundingClientRect().right + 0.5;
  };
  const apply = () => {
    const kids = [...row.children];
    for (const k of kids) k.hidden = false;
    for (let i = kids.length - 1; i > 0 && overflows(kids); i--) kids[i].hidden = true;
  };
  new ResizeObserver(apply).observe(row);
}

/**
 * Stand eines Titels bei Seerr als Tag auf seiner Seite und in der Staffelauswahl (auf Plakaten: posterTags): Bezeichnung und Farbe allein aus
 * src/shared/seerr-state.js. request: Stand seiner neuesten Anfrage, falls bekannt. null, wenn es keinen Stand zu zeigen gibt.
 */
export function seerrTitleTag(mediaStatus, { request = null, size = 'compact' } = {}) {
  const tag = Tags.seerrAvailability(mediaStatus, request, getLocale());
  return tag ? mediaTag(tag, { size, surface: 'page' }) : null;
}

/**
 * Ein Link als Tag (IMDb, TMDB; src/shared/external-links.js): im Aussehen der Tags, gross und in den Farben der Seite (ExternalLinkRow der Apple-App,
 * Build 112.9). Ein Klick oeffnet die Seite im Browser des Systems, nicht in der App.
 */
export function linkTag({ site, label, url }) {
  const a = document.createElement('a');
  a.className = 'tag-link';
  a.href = url;
  a.dataset.site = site;
  a.setAttribute('aria-label', `${label} – ${url.replace(/^https:\/\/(www\.)?/, '').split('/')[0]}`);
  a.append(mediaTag(Tags.link(site, label), { size: 'large', surface: 'page' }));
  a.addEventListener('click', (e) => {
    e.preventDefault();
    window.jc.openExternal(url).catch(() => {});
  });
  return a;
}

/**
 * Setzt die Tags unten links auf ein Plakat, fuer jede Karte dieselbe Zeile (Mediathek: die Aufloesung, Seerr: der Stand); Platz und Abstaende stehen allein
 * in .card .tags (app.css). Eine Zeile, die schon da ist, wird ersetzt; ohne Tags (null oder leere Liste) bleibt keine.
 */
export function posterTags(thumb, tags) {
  thumb.querySelector(':scope > .tags')?.remove();
  const row = mediaTagRow(tags, { size: 'compact', surface: 'image', short: true, max: 2 });
  if (row) thumb.append(row);
}

/** Tags auf dem Plakat eines Titels der Mediathek (4K oder HD, siehe Tags.card). */
export const itemTags = Tags.card;
