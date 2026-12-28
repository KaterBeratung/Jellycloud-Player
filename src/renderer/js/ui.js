import { arrange, h, icon, tabStops } from './dom.js';
import { t, getLocale } from './i18n.js';
import { blurhashUrl } from './blurhash.js';
import { itemsById, posterOf, landscapeOf, logoOf, itemHref } from './api.js';
import { explainRefusal } from './connection.js';
import { fmtDuration, ticksToSec } from './utils.js';
import { liveViews, markSharedElement, onOpenOrReturn } from './router.js';
import { itemTags, linkTag, posterTags } from './tags.js';
import { attachItemMenu } from './actions.js';
import { lookOf, notDone, retryNotice } from './trouble.js';
import { pager } from './pager.js';
import { showCapsule } from './capsule.js';
import { isTv } from './tv.js';

const Rows = window.JCCardRows; // Auftritt der Kartenreihen (src/shared/card-rows.js; das Blaettern steht in pager.js)
const Media = window.JCMedia;

// ---------- Bilder mit Blurhash-Platzhalter ----------

/** Box mit weichem Platzhalter; das echte Bild blendet ein, sobald es geladen ist. */
export function lazyImage(img, { alt = '', cls = '', fit = 'cover', eager = false, fallback = '' } = {}) {
  const box = h('div', { class: `imgbox ${cls}`.trim() });
  // Mit "fallback" steht der Titel auf der Flaeche, wenn es kein Bild gibt oder es nicht ladbar ist.
  const showFallback = () => { if (fallback && !box.querySelector('.fallback-title')) box.append(h('span', { class: 'fallback-title' }, fallback)); };
  if (!img) {
    box.classList.add('noimg');
    showFallback();
    return box;
  }
  const ph = blurhashUrl(img.hash);
  if (ph) box.style.backgroundImage = `url(${ph})`;
  const el = h('img', { alt, decoding: 'async', draggable: 'false' });
  if (!eager) el.loading = 'lazy';
  el.style.objectFit = fit;
  // Beides kann noch einmal kommen (retryImages)
  el.addEventListener('load', () => {
    el.classList.add('loaded');
    if (!box.classList.contains('failed')) return;
    box.classList.remove('failed');
    box.querySelector('.fallback-title')?.remove();
  });
  el.addEventListener('error', () => { box.classList.add('failed'); showFallback(); });
  el.src = img.url;
  // Schon geholt (die Karte stand eben noch da, der Titel auf einer anderen Seite): das Bild steht gleich da, statt noch einmal einzublenden
  if (el.complete && el.naturalWidth) el.classList.add('loaded');
  box.append(el);
  return box;
}

/** Der Server ist wieder da: was solange nicht zu laden war, versucht es auf allen offenen Seiten noch einmal. Gute Bilder bleiben unberuehrt. */
export function retryImages() {
  for (const { el } of liveViews()) {
    for (const img of el.querySelectorAll('.imgbox.failed > img')) {
      img.loading = 'eager'; // es ist bis dahin nicht zu sehen (app.css): verzoegert lud es nie
      img.src = img.getAttribute('src');
    }
  }
}

/**
 * Ein getauschtes Bild an seinem Platz (Apple 118.1: der Server hat ein neues Plakat oder Hintergrundbild): `next` (ein lazyImage an derselben Stelle,
 * absolut wie `old`) blendet ueber dem alten ein, erst dann geht das alte; laesst es sich nicht laden, bleibt das alte. Ohne Bild oder ohne altes wird nur
 * ersetzt. Der Platzhalter des neuen laege sonst kurz ueber dem alten Bild (Aufblitzen).
 */
export function swapImage(old, next) {
  const img = next.querySelector('img');
  if (!old?.isConnected || !img) return old?.replaceWith(next);
  next.style.backgroundImage = '';
  next.style.animation = 'none'; // kein Einstieg wie beim ersten Aufbau (Hintergrund der Detailseite: Zoom), nur das Einblenden des Bildes
  old.after(next);
  img.addEventListener('load', () => setTimeout(() => old.remove(), 700), { once: true }); // nach dem Einblenden (--t-slow)
  img.addEventListener('error', () => next.remove(), { once: true });
}

/** Bis zu zwei Initialen aus einem Namen ("Antonio González Guerrero" -> "AG"). */
export function initialsOf(name) {
  const parts = String(name ?? '').trim().split(/\s+/).filter(Boolean);
  if (!parts.length) return '?';
  const first = Array.from(parts[0])[0] ?? '';
  const last = parts.length > 1 ? Array.from(parts[parts.length - 1])[0] ?? '' : '';
  return (first + last).toUpperCase();
}

// ---------- Karten ----------

const Corner = window.JCCardCorner; // Ecke der Karte und Fortschritt (src/shared/card-corner.js)

/** "45 Prozent gesehen": was die Bedienungshilfen an Ring und Balken nennen (Apple CardCorner.progressText). */
export const progressText = (percent) => t('card.watchedPercent', { n: Corner.spokenPercent(percent) });

/** Die Ecke einer Karte in Worten: "Gesehen", "3 ungesehen", "45 Prozent gesehen"; leer, wenn sie nichts sagt. */
export function cornerText(item, { ring = false } = {}) {
  const c = Corner.of(item, ring);
  if (c.kind === 'played') return t('detail.watchedTag');
  if (c.kind === 'unplayed') return t('card.unplayed', { n: c.count });
  return c.kind === 'progress' ? progressText(c.percent) : '';
}

/**
 * Was oben rechts auf dem Bild einer Karte steht (Corner.of, Apple 119.22): gesehen der Haken, bei Serien, Staffeln und Sammlungen die Zahl der
 * ungesehenen, auf Plakaten und in den Top 10 (ring) ein angefangener Titel als Ring, sonst nichts. Der Ring wie CardRing der Apple-App: deckende
 * dunkle Scheibe, Spur Weiss 35 %, Bogen Weiss ab oben im Uhrzeigersinn mit runden Enden, Linie 2,5 von 24, 4 von 24 eingerueckt; einmal gezeichnet,
 * ohne Bewegung. Sein Text gehoert zur Beschriftung der Karte.
 */
export function cardCorner(item, { ring = false } = {}) {
  const c = Corner.of(item, ring);
  if (c.kind === 'played') return h('span', { class: 'corner played' }, icon('check', 14));
  if (c.kind === 'unplayed') return h('span', { class: 'corner count' }, String(c.count));
  if (c.kind !== 'progress') return null;
  const el = h('span', { class: 'corner ring', role: 'img', 'aria-label': progressText(c.percent) });
  const arc = c.percent.toFixed(2);
  el.innerHTML = `<svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true"><circle class="track" cx="12" cy="12" r="6.75"/><circle class="arc" cx="12" cy="12" r="6.75" pathLength="100" stroke-dasharray="${arc} 100" transform="rotate(-90 12 12)"/></svg>`;
  return el;
}

/** "S1 · E3" einer Folge (src/shared/format.js), sonst leer. */
const episodeLabel = (item) => (item.Type === 'Episode' ? window.JCFormat.episodeNumbers(item) : '');

/** Titel eines Eintrags; Folgen und Staffeln heissen wie ihre Serie, was sie selbst sind, steht darunter. */
export function titleOf(item) {
  return item.Type === 'Episode' || item.Type === 'Season' ? item.SeriesName ?? item.Name : item.Name;
}

const NO_PLAY = new Set(['Series', 'Season', 'BoxSet', 'Folder', 'CollectionFolder']); // Karten, die selbst nichts abspielen

const TILT_MAX = 7; // Grad

/**
 * Fokuseffekt wie bei tvOS: Die Karte neigt sich zum Mauszeiger und bekommt einen Glanzpunkt (CSS-Variablen --rx/--ry/--gx/--gy).
 * Nur mit der Maus; bei "Bewegung reduzieren" bleibt das Bild gerade (app.css). Gibt eine Funktion zurueck, die die Neigung zuruecksetzt.
 */
export function attachTilt(card, thumb) {
  let frame = 0;
  const reset = () => {
    cancelAnimationFrame(frame);
    for (const k of ['--rx', '--ry', '--gx', '--gy']) thumb.style.removeProperty(k);
  };
  card.addEventListener('pointermove', (e) => {
    if (e.pointerType !== 'mouse') return;
    const { clientX, clientY } = e;
    cancelAnimationFrame(frame);
    frame = requestAnimationFrame(() => {
      // Die Karte selbst wird nicht transformiert, ihr Rahmen bleibt daher ein stabiler Bezug (anders als das geneigte Bild).
      const r = card.getBoundingClientRect();
      const px = Math.min(1, Math.max(0, (clientX - r.left) / (thumb.offsetWidth || 1)));
      const py = Math.min(1, Math.max(0, (clientY - r.top) / (thumb.offsetHeight || 1)));
      thumb.style.setProperty('--ry', `${((px - 0.5) * 2 * TILT_MAX).toFixed(2)}deg`);
      thumb.style.setProperty('--rx', `${(-(py - 0.5) * 2 * TILT_MAX).toFixed(2)}deg`);
      thumb.style.setProperty('--gx', `${(px * 100).toFixed(1)}%`);
      thumb.style.setProperty('--gy', `${(py * 100).toFixed(1)}%`);
    });
  });
  card.addEventListener('pointerleave', reset);
  return reset;
}

const cardData = new WeakMap(); // Karte -> { item, options, asked }, um sie mit dem frischen Stand des Servers an ihrem Platz neu zu bauen (refreshCards)

/**
 * Poster- oder Landscape-Karte.
 * Auf dem Poster steht unten links die Aufloesung als Tag (4K oder HD, Apple 119.22); es gibt keinen Schalter dafuer (wie in der Apple-App). Oben rechts
 * die Ecke (cardCorner): auf dem Poster mit dem Ring eines angefangenen Titels, auf der Landscape-Karte statt dessen der Balken am unteren Rand.
 * Rechtsklick, langes Druecken und die Menue-Taste oeffnen das Kontextmenue des Eintrags (actions.js attachItemMenu, wie ItemActions der Apple-App).
 * @param {{variant?:'poster'|'landscape', index?:number, onPlay?:(item:any)=>void}} opts
 */
export function card(item, { variant = 'poster', index = 0, onPlay } = {}) {
  const landscape = variant === 'landscape';
  const img = landscape ? landscapeOf(item, 640) : posterOf(item, 380) ?? landscapeOf(item, 380);
  const a = h('a', { class: `card ${variant}`, href: itemHref(item), draggable: 'false', title: titleOf(item), 'data-item-id': item.Id });
  a.style.setProperty('--i', Math.min(index, 18));
  cardData.set(a, { item, options: { variant, index, onPlay }, asked: 0 });

  const thumb = h('div', { class: 'thumb' });
  const image = lazyImage(img, { alt: '', fallback: titleOf(item) });
  thumb.append(image);

  const u = item.UserData ?? {};
  const corner = cardCorner(item, { ring: !landscape });
  if (corner) thumb.append(corner);

  if (!landscape) posterTags(thumb, itemTags(item));
  // Den Balken hat nur die breite Karte; ein Plakat zeigt den Fortschritt als Ring in der Ecke (Apple 119.22)
  const p = landscape ? Corner.startedPercent(item) : null;
  if (p !== null) {
    const bar = h('div', { class: 'progress', role: 'img', 'aria-label': progressText(p) }, h('i'));
    bar.firstChild.style.width = `${p}%`;
    thumb.append(bar);
  }
  if (!NO_PLAY.has(item.Type)) {
    const fab = h(
      'button',
      {
        class: 'play-fab',
        type: 'button',
        'aria-label': t('action.play'),
        onclick: (e) => {
          e.preventDefault();
          e.stopPropagation();
          onPlay?.(item);
        }
      },
      icon('play', 22)
    );
    thumb.append(fab);
  }
  a.append(thumb);
  attachItemMenu(a, () => item, { anchor: thumb });
  const resetTilt = attachTilt(a, thumb);
  // Vor dem Seitenwechsel die Neigung loesen, damit die geteilte Poster-Animation von einer geraden Karte startet
  if (!landscape) a.addEventListener('click', () => { resetTilt(); markSharedElement(thumb); });

  let line1 = titleOf(item);
  let line2 = '';
  if (landscape) {
    if (item.Type === 'Episode') line2 = `${episodeLabel(item)} · ${item.Name}`;
    else line2 = [item.ProductionYear, u.PlaybackPositionTicks && item.RunTimeTicks ? t('card.remaining', { time: fmtDuration(ticksToSec(item.RunTimeTicks - u.PlaybackPositionTicks)) }) : ''].filter(Boolean).join(' · ');
  } else if (item.Type === 'Episode') {
    line2 = `${episodeLabel(item)} · ${item.Name}`;
  } else if (item.Type === 'Season') {
    line2 = item.SeriesName ? item.Name : '';
  } else {
    line2 = item.ProductionYear ?? '';
  }
  a.append(h('div', { class: 'meta' }, h('div', { class: 'l1' }, line1), line2 ? h('div', { class: 'l2' }, String(line2)) : null));
  // Was die Karte zeigt, in Worten: die Zeilen koennen ausgeblendet sein (Titel unter Postern), und Ecke, Ring und Balken sind nur gezeichnet
  a.setAttribute('aria-label', [line1, line2, cornerText(item, { ring: !landscape }) || (p === null ? '' : progressText(p))].filter(Boolean).join(', '));
  return a;
}

/**
 * Der Rollbereich der Seiten (#view). Wurzel fuer Beobachter, die vorausschauen (Nachladen 900 px vor dem Ende): ein Rand (rootMargin) wirkt nur an der
 * Wurzel; mit dem Fenster als Wurzel schnitt der Rollbereich alles ausserhalb ab, und die naechste Seite kam erst, wenn das Ende schon im Bild war.
 */
export const pageScroller = () => document.getElementById('view');

/**
 * Auftritt eines Plakatrasters (Apple 117.4–117.4c, `PosterGrid`; Plan-Apple-B118 R6): Zeile fuer Zeile von oben nach unten, die Karten einer Zeile
 * zusammen, je Zeile 50 ms spaeter (.card.grid-rise im CSS), und nur die Zeilen, die im Bild sind; was tiefer liegt, steht sofort da, wenn man hinrollt.
 * Bis 1.2.80 stieg jede Karte einzeln auf (von links nach rechts, 32 ms je Karte), auch die Karten jeder nachgeladenen Seite.
 * Fuer die Karten eines neuen Bestands (erste Seite, andere Suche, andere Anzeige), sobald sie im Dokument stehen und bevor das naechste Bild gezeichnet
 * wird: die Lage wird gemessen. Mehrere Raster untereinander (Suche) in einem Aufruf zaehlen ihre Zeilen fort. `firstRow`: Zeilen davor (nachgeladene
 * Karten bei offener Schranke, `riseGate`); gibt die naechste Zeile zurueck. Was zu einem schon stehenden Bestand dazukommt, nimmt `settleCards`.
 */
export function riseGrid(cards, firstRow = 0) {
  const list = [...cards].filter((c) => c.classList?.contains('card') && !c.classList.contains('sk-card'));
  if (!list.length || !list[0].isConnected) return firstRow;
  const view = pageScroller();
  const bottom = view ? view.getBoundingClientRect().bottom : window.innerHeight;
  // Alle Karten stehen beim Messen am Anfang ihres Auftritts (gleicher Versatz), auch wiederverwendete, die schon standen (Anfragen): ihre Oberkante
  // trennt die Zeilen. Erst alles messen, dann setzen (sonst rechnete jede Messung die Stile neu)
  for (const c of list) c.classList.remove('settled', 'grid-rise', 'grid-still');
  // Eine frisch eingesetzte Seite (.grid-chunk, content-visibility: auto) gilt bis zum naechsten Bild als nicht sichtbar, und Chromium lieferte fuer sie
  // zu hohe Zeilen (gemessen mit Zoom 0,5): gemessen wird sie gezeichnet
  const chunks = [...new Set(list.map((c) => c.parentElement))].filter((p) => p?.classList.contains('grid-chunk'));
  for (const p of chunks) p.style.contentVisibility = 'visible';
  const tops = list.map((c) => c.getBoundingClientRect().top);
  for (const p of chunks) p.style.contentVisibility = '';
  let row = firstRow - 1;
  let rowTop = -Infinity;
  for (const [k, c] of list.entries()) {
    const top = tops[k];
    if (top > rowTop + 2) {
      row++;
      rowTop = top;
    }
    // Gemessen mit dem Versatz des Auftritts (16 px tiefer): eine Zeile, die gerade noch hereinragt, steigt mit auf
    if (top >= bottom + 24) c.classList.add('grid-still');
    else {
      c.classList.add('grid-rise');
      c.style.setProperty('--row', row);
    }
  }
  return row + 1;
}

/**
 * Karten, die zu einem schon stehenden Raster dazukommen oder darin neu eingesetzt werden: stehen sofort da (siehe riseGrid). Ihr Auftritt ist beim
 * Einsetzen schon vorbei (.card.grid-still), statt ganz zu fehlen wie bei .settled: so liegen sie wie die aufgestiegenen Karten auf eigenen Ebenen, und
 * das Ausblenden des Rasters (resultSwap) muss sie nicht neu zeichnen (mit `animation: none` begann es auf der VM erst nach ueber 90 ms).
 */
export function settleCards(cards) {
  for (const c of cards) {
    if (!c.classList?.contains('card')) continue;
    c.classList.remove('grid-rise');
    c.classList.add('grid-still');
  }
}

/**
 * Bringt ein Raster aus Bloecken (.grid.chunked) auf diese Karten, je `size` in einem Block, dahinter `tail` (ein Hinweis am Ende); was sonst im Raster
 * steht, geht. Stehende Karten und Bloecke bleiben an ihrem Platz: zoegen alle Karten in neue Bloecke um (so bis 1.2.128), verloere die mit dem Fokus ihren
 * Platz, Chromium rechnete mitten im Umzug das Layout (das verlangt seit 1.2.129 die Groessenabfrage der oberen Leiste, app.css .navend), und die Seite
 * spraenge nach oben. Der Fokus bleibt auf seinem Titel, auch wenn dessen Karte neu ist; gibt es ihn nicht mehr, geht er an den an seiner Stelle.
 */
export function fillGrid(grid, cards, size, tail = []) {
  const active = document.activeElement;
  const focused = grid.contains(active) ? active.closest('.card') : null;
  const place = [...grid.querySelectorAll('.card')].indexOf(focused);
  const chunks = [...grid.querySelectorAll(':scope > .grid-chunk')];
  const pages = Math.ceil(cards.length / size);
  while (chunks.length < pages) chunks.push(h('div', { class: 'grid-chunk' }));
  for (let i = 0; i < pages; i++) {
    const page = cards.slice(i * size, (i + 1) * size);
    settleCards(page.filter((c) => c.parentNode !== chunks[i])); // neu oder aus dem Block daneben: kein Auftritt
    arrange(chunks[i], page);
  }
  arrange(grid, [...chunks.slice(0, pages), ...tail]);
  if (!focused || grid.contains(document.activeElement)) return;
  const same = cards.find((c) => c.getAttribute('href') === focused.getAttribute('href'));
  (same ?? cards[Math.min(place, cards.length - 1)])?.focus({ preventScroll: true });
}

/**
 * Schranke des Auftritts eines Rasters mit Nachladen (Apple `RiseGate`): `open(cards)` mit den ersten Karten eines neuen Bestands (sie treten auf, die
 * Schranke ist offen); `add(cards)` mit nachgeladenen: solange die Seite nicht gerollt wurde (mehr als 8 px), treten sie in den Zeilen darunter auf
 * (passt die erste Seite ganz ins Bild, kommt die zweite sofort nach und stuende sonst ohne Auftritt neben der steigenden); danach stehen sie sofort
 * da. `close()` beim Abbau der Seite.
 */
export function riseGate() {
  let rows = 0;
  let off = null;
  const close = () => {
    off?.();
    off = null;
  };
  return {
    open(cards) {
      close();
      rows = riseGrid(cards);
      const view = pageScroller();
      if (!view) return;
      const start = view.scrollTop;
      const onScroll = () => Math.abs(view.scrollTop - start) > 8 && close();
      view.addEventListener('scroll', onScroll, { passive: true });
      off = () => view.removeEventListener('scroll', onScroll);
    },
    add(cards) {
      if (off) rows = riseGrid(cards, rows);
      else settleCards(cards);
    },
    close
  };
}

/** Was eine Karte und ihr Menue zeigen: bleibt es gleich, bleibt sie stehen. */
const cardKey = (item) => JSON.stringify([Media.faceKey(item), item.UserData, item.Width, item.Height]);

/**
 * Zeigen die Karten unter root genau diese Eintraege, in dieser Folge und mit diesem Stand? Es zaehlt, was dasteht, nicht, womit die Ansicht sie einst
 * baute: refreshCards tauscht einzelne aus.
 */
export function showsCards(root, items) {
  const shown = [...root.querySelectorAll('.card[data-item-id]')].map((el) => cardData.get(el)?.item);
  return shown.length === items.length && items.every((item, i) => shown[i]?.Id === item.Id && cardKey(shown[i]) === cardKey(item));
}

let refreshes = 0; // Nummer der juengsten Auffrischung: eine Karte nimmt keine aeltere Antwort an, eine Reihe merkt, was waehrend ihres Ladens geschah (lateRow)

/**
 * Fragt nach Eintraegen fuer Karten, die schon dastehen koennen. Aendert sich solange der Stand eines Eintrags, kann die Antwort noch den alten nennen und
 * naehme seiner Karte den Haken wieder: dann fragt sie noch einmal.
 */
export async function askCards(ask) {
  for (;;) {
    const before = refreshes;
    const answer = await ask();
    if (before === refreshes) return answer;
  }
}

/**
 * Bringt die Karten dieser Eintraege in den Ansichten unter roots (auch solchen im Speicher des Routers, ausserhalb des Dokuments) auf den Stand des Servers,
 * an ihrem Platz: ohne Einblenden (nichts flackert), der Fokus bleibt auf der Karte bzw. auf ihrem Abspielknopf. ids: die Eintraege, bei einer Serie auch
 * ihre Folgen; null: alle Karten dort. Sie kommen zusammen; was gleich aussieht oder nicht zu holen ist, bleibt, wie es war.
 */
export async function refreshCards(roots, ids = null) {
  const mine = ++refreshes;
  const meant = (item) => !ids || ids.includes(item.Id) || ids.includes(item.SeriesId);
  const cards = () => roots.flatMap((root) => [...root.querySelectorAll('.card[data-item-id]')]).filter((el) => cardData.has(el) && meant(cardData.get(el).item));
  const wanted = [...new Set(cards().map((el) => el.dataset.itemId))];
  if (!wanted.length) return;
  const fresh = new Map((await itemsById(wanted).catch(() => [])).map((item) => [item.Id, item]));
  for (const old of cards()) {
    const data = cardData.get(old);
    const item = fresh.get(data.item.Id);
    if (!item || data.asked > mine) continue;
    data.asked = mine;
    if (cardKey(item) === cardKey(data.item)) continue;
    const next = card(item, data.options);
    cardData.get(next).asked = mine;
    next.classList.add('settled');
    const active = old.contains(document.activeElement) ? document.activeElement : null;
    old.replaceWith(next);
    if (active) ((active !== old && next.querySelector('.play-fab')) || next).focus({ preventScroll: true });
  }
}

/** Platzhalter eines Plakatrasters: n Karten in der Form der Plakate. */
export const posterSkeletons = (n) => Array.from({ length: n }, () => h('div', { class: 'card poster sk-card' }, h('div', { class: 'thumb sk' }), h('div', { class: 'meta' }, h('div', { class: 'sk sk-line' }))));

export function skeletonRow(variant = 'poster', n = 9) {
  return h(
    'section',
    { class: 'row skeleton' },
    h('div', { class: 'row-head' }, h('div', { class: 'sk sk-title' })),
    h('div', { class: 'scroller' }, Array.from({ length: n }, () => h('div', { class: `card ${variant}` }, h('div', { class: 'thumb sk' }), h('div', { class: 'meta' }, h('div', { class: 'sk sk-line' })))))
  );
}

/**
 * Eine Reihe wird durch ihren neuen Stand ersetzt. Dieselben Titel (nur ihr Stand ist ein anderer): die Karten stehen gleich da, und die Reihe bleibt gerollt, wie
 * sie war. Andere: sie beginnt vorn, und ihre Karten steigen ein (Apple 115.5, HomeStore.revised). Der Fokus geht an dieselbe Karte, sonst an die erste; mit ihm
 * bleibt die Reihe, wo sie ist. Vor dem Tausch aufrufen; liefert, was zu tun bleibt, sobald next in der Seite steht.
 */
export function succeedRow(old, next) {
  const links = (node) => [...node.querySelectorAll('a[href]')];
  const titles = (node) => links(node).map((a) => a.getAttribute('href')).join();
  const same = titles(old) === titles(next);
  if (same) for (const c of next.querySelectorAll('.card')) c.classList.add('settled');
  const focus = old.contains(document.activeElement) ? document.activeElement.closest('a[href]')?.getAttribute('href') : null;
  const left = same || focus ? old.querySelector('.scroller')?.scrollLeft ?? 0 : 0;
  return () => {
    if (left) next.querySelector('.scroller')?.scrollTo({ left, behavior: 'instant' });
    if (focus) (links(next).find((a) => a.getAttribute('href') === focus) ?? next.querySelector('.card[href]'))?.focus({ preventScroll: same });
  };
}

// ---------- Zustaende einer Seite ----------

/** Bei jedem "Erneut versuchen" sieht die App auch nach der Verbindung (app.js): das Versprechen dieser Pruefung, ohne Rahmen (Start der App) undefined. */
function announceRetry() {
  const detail = {};
  document.dispatchEvent(new CustomEvent('retry-requested', { detail }));
  return detail.checked;
}

/** Zaehler der Fehlerhinweise: ein "Erneut versuchen" erkennt so den Hinweis, den sein Versuch neu gesetzt hat (`failedStatus`). */
let failedSeq = 0;

/** Der Fehlerhinweis nach einem "Erneut versuchen": der neue in derselben Ansicht, sonst der alte, wenn er noch dasteht (nichts geschah). */
const failedStatus = (status, scope, before) =>
  [...scope.querySelectorAll('.page-status[data-kind="failed"]')].find((s) => Number(s.dataset.seq) > before) ?? (status.isConnected ? status : null);

/** Der Grund, wenn ein "Erneut versuchen" scheiterte, sonst null. `retry` darf ihn selbst sagen (Text: gescheitert, null: geklappt); sonst nennt ihn der Hinweis. */
function retryFailure(result, shown) {
  if (typeof result === 'string') return result;
  return result === null ? null : shown?.dataset.message ?? null;
}

/**
 * Leer-, Fehler- und Aktionszustand (wie PageStatus der Apple-App): ein Baustein fuer alle Seiten, keine Seite baut ihn selbst. Laden zeigen die Seiten weiter mit
 * Platzhaltern in der Form ihres Inhalts (skeletonRow, Platzhalter-Karten).
 * - kind 'empty': Symbol, Ueberschrift, Text. 'failed': Warnsymbol, Ueberschrift (sonst "Das konnte nicht geladen werden"), Meldung und mit `retry` der Knopf
 *   "Erneut versuchen" (zweiter Knopf; waehrend der Versuch laeuft, ist er gesperrt, ein zweiter Klick bleibt ohne Wirkung). 'action': Hinweis mit Hauptaktion
 *   (`action`: { label, href } oder { label, run }). 'loading': ein Zustand, der erst geklaert wird (etwa die Pruefung von Seerr), mit Kreisel statt Symbol;
 *   er erscheint erst nach einem Augenblick, so dass eine schnelle Antwort nichts aufblitzen laesst.
 * - Als ganze Seite (Standard) liegt der Hinweis in der Mitte des Inhaltsbereichs, der Knopf haengt darunter und verschiebt ihn nicht. Er gehoert dann in die Seite
 *   selbst (showPageStatus) oder in einen Behaelter ohne eigene Lage (position: static, etwa das Raster der Mediathek). `inline`: im Inhalt, der Knopf in der Folge.
 * - `more`: weitere, leisere Wege unter dem Knopf (etwa "Anderes Profil waehlen" beim Start ohne Verbindung).
 * - Fehlt die Verbindung, sagen alle Seiten dasselbe (Apple 121.5): die Seite gibt den Satz aus `pageError` (trouble.js) als text, Titel und Symbol folgen aus
 *   ihm. Scheitert "Erneut versuchen", sagt ein Hinweis kurz, warum sich nichts aendert (ohne Verbindung scheitert der Versuch in Millisekunden, sichtbar
 *   geschaehe sonst nichts); wechselt man waehrenddessen die Seite, nicht mehr. Der Fokus bleibt auf dem Knopf, auch wenn die Seite den Hinweis neu gebaut hat.
 */
export function pageStatus({ kind = 'empty', symbol, title, text = '', retry = null, action = null, inline = false, more = [] } = {}) {
  const look = kind === 'failed' ? lookOf(text) : null;
  const mark = kind === 'loading' ? h('span', { class: 'spinner lg', 'aria-hidden': 'true' }) : icon(look?.symbol ?? symbol ?? (kind === 'failed' ? 'warning' : 'info'), 40);
  const notice = h('div', { class: 'ps-notice' }, mark, h('h3', null, look?.title ?? title ?? t('error.loadFailed')), text ? h('p', null, text) : null);
  const status = h('div', { class: `page-status${inline ? ' inline' : ''}`, 'data-kind': kind, role: kind === 'failed' ? 'alert' : 'status' }, notice);
  if (kind === 'failed') Object.assign(status.dataset, { seq: String(++failedSeq), message: text }, look ? { trouble: look.situation } : {});
  let button = null;
  if (kind === 'failed' && retry) {
    button = h('button', { class: 'btn glass', type: 'button' }, t('action.retry'));
    button.addEventListener('click', async () => {
      if (button.disabled) return;
      const focused = document.activeElement === button;
      button.disabled = true;
      const scope = status.closest('#view > *') ?? document;
      const before = failedSeq;
      const checked = announceRetry();
      const attempt = () => (async () => retry())().catch(() => undefined); // warf der Versuch, ist es wie ohne Antwort (der Hinweis steht noch da bzw. ein neuer)
      let result = await attempt();
      // Erst das Ergebnis der Pruefung: antwortet der Server jetzt, vielleicht unter der anderen Adresse, gilt der Grund nicht mehr, sondern ein zweiter Versuch.
      // Bis 1.2.128 hiess es dann trotzdem erst "Server antwortet nicht"
      if (retryFailure(result, failedStatus(status, scope, before)) != null && (await checked)?.returned) result = await attempt();
      button.disabled = false;
      const shown = failedStatus(status, scope, before);
      const failure = retryFailure(result, shown);
      if (failure == null || (scope !== document && !scope.isConnected)) return;
      if (focused && document.activeElement === document.body) shown?.querySelector('.ps-action .btn')?.focus({ preventScroll: true });
      const n = retryNotice(failure);
      toast(n.text, { type: 'error', symbol: n.symbol });
    });
  } else if (kind === 'action' && action) {
    button = action.href ? h('a', { class: 'btn primary', href: action.href }, action.label) : h('button', { class: 'btn primary', type: 'button', onclick: action.run }, action.label);
  }
  if (button || more.length) notice.append(h('div', { class: 'ps-action' }, button, ...more));
  return status;
}

/** Setzt den Hinweis fuer die ganze Seite (pageStatus) direkt in die Seite oder nimmt ihn mit null weg; je Seite hoechstens einer. */
export function showPageStatus(page, status) {
  page.querySelector(':scope > .page-status')?.remove();
  if (status) page.append(status);
  return status;
}

/**
 * "Informationen" am Ende einer Detailseite, in Spalten wie in der Apple-TV-App (InformationBlock der Apple-App): je Gruppe eine Ueberschrift und Zeilen aus
 * Bezeichnung und Wert; ein Wert mit Zeilenumbruechen (Tonspuren) steht in mehreren Zeilen. Gemeinsam fuer die Mediathek (detail-facts.js) und Seerr-Titel (seerr-facts.js).
 * links: der Titel bei IMDb und TMDB (external-links.js), unten im Block als Tags; ein Klick oeffnet die Seite im Browser (Apple-App 112.31).
 * @param {string} title @param {{title:string, rows:{label:string, value:string}[]}[]} groups @param {{site:string,label:string,url:string}[]} [links]
 */
export function infoBlock(title, groups, links = []) {
  return h(
    'section',
    { class: 'info-block' },
    h('h2', null, title),
    groups.length ? h('div', { class: 'info-groups' }, groups.map((g) => h('div', { class: 'info-group' }, h('h3', null, g.title), h('dl', null, g.rows.map((r) => h('div', null, h('dt', null, r.label), h('dd', null, r.value))))))) : null,
    links.length ? h('div', { class: 'info-links' }, links.map(linkTag)) : null
  );
}

/**
 * Titel im Kopf einer Detailseite als Logo eines Eintrags der Mediathek (im Hauptprozess auf die sichtbaren Bildpunkte zugeschnitten, alpha-bounds.js), sonst
 * als Schrift; laedt das Logo nicht, steht an seiner Stelle der Name (LogoTitle der Apple-App). name: der gezeigte Name (Seerr: der Titel bei Seerr).
 */
export function logoTitle(item, name = item?.Name ?? '') {
  const text = () => h('h1', { class: 'detail-title' }, name);
  const logo = item ? logoOf(item, 960) : null;
  if (!logo) return text();
  const img = h('img', { class: 'detail-logo', alt: name, src: logo.url, decoding: 'async' });
  img.addEventListener('error', () => img.replaceWith(text()));
  return img;
}

/**
 * "Abspielen" einer Detailseite (Mediathek und Seerr; PlayButtonLabel der Apple-App, Build 112): target startet, shown ist der Titel der Seite. Bei einer
 * Serie die Folge, bei einem angefangenen Titel ein Balken mit dem Stand, dahinter die Laufzeit bzw. die Restzeit (Format.playContent); sonst "Abspielen" bzw.
 * "Fortsetzen ab 12:40". Fuer den Bildschirmleser bleibt es in Worten. Gezeichnet wird nur, wenn sich etwas aendert.
 */
export function paintPlayButton(btn, target, shown) {
  const Format = window.JCFormat;
  const label = Format.playLabel(target, shown, getLocale());
  const c = Format.playContent(target, shown, getLocale());
  const key = JSON.stringify([label, c]);
  btn.disabled = !target;
  if (btn.dataset.k === key) return;
  btn.dataset.k = key;
  if (c) {
    const bar = c.progress === null ? null : h('span', { class: 'play-bar', 'aria-hidden': 'true' }, h('i'));
    if (bar) bar.firstChild.style.width = `${Math.max(9, c.progress * 100)}%`; // ganz am Anfang wenigstens ein Punkt
    // replaceChildren schriebe null als Text "null" in den Knopf (Film ohne Folge, Eintrag ohne Balken): nur was es gibt
    btn.replaceChildren(...[icon('play', 20), c.episode ? h('span', { class: 'play-ep' }, c.episode) : null, bar, h('span', { class: 'play-time' }, c.time)].filter(Boolean));
    btn.setAttribute('aria-label', `${label}, ${c.value}`);
  } else {
    btn.replaceChildren(icon('play', 20), h('span', null, label));
    btn.removeAttribute('aria-label');
  }
}

/**
 * Die Angabenzeile im Kopf einer Detailseite (Mediathek und Seerr; HeadMetaLine der Apple-App, Build 112.34): vorn bis zu `most` Genres, dann die Angaben,
 * getrennt durch Punkte. Sie bleibt einzeilig: passen nicht alle Genres, nennt sie eins weniger, zuletzt keins; erst dann bricht sie um. lead (der Name der
 * Serie einer Folge) steht vorn; passt die Zeile damit nicht, steht er darueber. Gemessen wird nur, wenn die Zeile auf der Seite steht.
 */
export function fillHeadMeta(meta, { lead = null, genres = [], bits = [], most = 3 }) {
  const overflows = () => meta.isConnected && meta.scrollWidth > meta.clientWidth + 1;
  const fill = (n) => {
    const parts = [...(lead ? [lead] : []), ...genres.slice(0, n).map((g) => h('span', { class: 'genre' }, g)), ...bits];
    meta.replaceChildren(...parts.flatMap((p, i) => (i ? [h('span', { class: 'sep', 'aria-hidden': 'true' }, '·'), p] : [p])));
  };
  meta.classList.remove('stack', 'wrap');
  for (let n = Math.min(genres.length, most); n >= 0; n--) {
    fill(n);
    if (!overflows()) return;
  }
  meta.classList.add(lead ? 'stack' : 'wrap');
}

/**
 * Ruft fn, sobald el auf der Seite steht und wenn sich seine Breite aendert (Fenster, Seitenleiste); disconnect() beendet es. fn darf die Hoehe von el
 * aendern (die Angabenzeile bricht um). Deshalb ruft es nie der ResizeObserver selbst: Aendert ein Aufruf des Observers die Groesse des Elements, das er
 * beobachtet, bleibt dessen Meldung in diesem Bild unzugestellt und Chromium meldet "ResizeObserver loop completed with undelivered notifications"
 * (schmale Fenster, Plan-Apple-B115 N1). Steht el schon auf der Seite, passt fn sofort ein (vor dem ersten Bild); jede spaetere Breite passt das naechste
 * Bild ein.
 */
export function onWidthChange(el, fn) {
  let last = -1;
  let frame = 0;
  const fit = () => {
    frame = 0;
    if (!el.isConnected || el.clientWidth === last) return;
    last = el.clientWidth;
    fn();
  };
  const ro = new ResizeObserver(() => {
    if (!frame && el.clientWidth !== last) frame = requestAnimationFrame(fit);
  });
  fit();
  ro.observe(el);
  return {
    disconnect() {
      ro.disconnect();
      cancelAnimationFrame(frame);
      frame = 0;
    },
  };
}

/**
 * "Mehr" unter einem Text, den app.css auf vier Zeilen kuerzt (.overview.clamp): nur da, wenn er laenger ist. Nachgemessen wird, sobald er auf der Seite steht,
 * wenn sich seine Breite aendert, und nach einem neuen Text (reset, er ist dann wieder gekuerzt). disconnect() beendet es.
 */
export function moreButton(text) {
  const el = h('button', { class: 'link-btn', type: 'button', hidden: true, 'aria-expanded': false });
  const fold = (folded) => {
    text.classList.toggle('clamp', folded);
    el.textContent = t(folded ? 'action.more' : 'action.less');
    el.setAttribute('aria-expanded', String(!folded));
  };
  const fit = () => {
    if (text.classList.contains('clamp')) el.hidden = text.scrollHeight <= text.clientHeight + 2;
  };
  el.addEventListener('click', () => fold(!text.classList.contains('clamp')));
  fold(true);
  const width = onWidthChange(text, fit);
  return {
    el,
    reset() {
      fold(true);
      requestAnimationFrame(fit);
    },
    disconnect: width.disconnect
  };
}

/** Laengste Uebergangsdauer eines Elements in ms (aus dem CSS, dort schon mit --dur fuer "Bewegung reduzieren" gerechnet). */
function transitionMs(el) {
  const style = getComputedStyle(el);
  return Math.max(0, ...style.transitionDuration.split(',').map((s) => parseFloat(s) * (s.trim().endsWith('ms') ? 1 : 1000) || 0));
}

/**
 * Ein Bereich bekommt gleich das Ergebnis einer anderen Abfrage (Filter, Sortierung, Genre, Buchstabe, Staffel; Apple Build 115.5, `resultSwap`).
 * Vorher wechselte er hart auf Platzhalter, auch wenn die Antwort sofort kam (Karten, Platzhalter, Karten). Jetzt blendet begin() den alten Inhalt aus
 * (nur Deckkraft, auch bei "Bewegung reduzieren"); er nimmt nichts mehr an (inert: kein Klick, kein Fokus, kein Bildschirmleser) und behaelt seinen
 * Platz, die Seite springt nicht. Kommt die Antwort, bevor er ganz weg ist, folgt gleich das Ergebnis; sonst steht danach placeholder() an seiner Stelle
 * (das Ausblenden selbst ist dann schon der Hinweis, dass etwas kommt). settle() unmittelbar vor dem Einsetzen des Ergebnisses: der alte Inhalt geht,
 * mit top die Seite nach oben, und die neuen Karten treten alle gemeinsam auf (keine bleibt stehen oder springt an einen anderen Platz). Ohne alten
 * Inhalt (erstes Laden) stehen gleich die Platzhalter da; stehen sie schon (eine vorige Abfrage laeuft noch), bleiben sie.
 */
export function resultSwap(host, { placeholder, top = null }) {
  let timer = 0;
  host.classList.add('swappable');
  const settle = () => {
    clearTimeout(timer);
    timer = 0;
    host.classList.remove('swapping');
    host.inert = false;
    host.replaceChildren();
    top?.();
  };
  return {
    begin() {
      // Ein Wechsel laeuft schon (der alte Inhalt blendet aus) oder die Platzhalter stehen schon: dabei bleibt es
      if (timer || host.querySelector('.sk')) return;
      if (!host.firstElementChild) {
        settle();
        placeholder();
        return;
      }
      host.classList.add('swapping');
      host.inert = true;
      timer = setTimeout(() => {
        settle();
        placeholder();
      }, transitionMs(host));
    },
    settle,
    /** Laeuft gerade ein Wechsel (der alte Inhalt ist ausgeblendet oder dabei)? */
    get swapping() {
      return host.classList.contains('swapping');
    },
  };
}

/** Beschriftung der Pfeile einer waagerechten Reihe (pager.js). */
export const pageNames = () => ({ back: t('row.prev'), forward: t('row.next') });

/**
 * Die Flaeche einer Kartenreihe mit ihren Pfeilen (pager.js). Hier steht auch, in welchem Abstand ihre Karten auftreten (Apple 147.1): eine breite Reihe braucht
 * nicht laenger als eine schmale.
 */
export function rowBody(scroller) {
  const body = pager(scroller, {
    names: pageNames(),
    onSize() {
      const first = scroller.firstElementChild;
      if (!first || !scroller.clientWidth) return;
      const card = body.edges(first);
      const gap = parseFloat(getComputedStyle(scroller).columnGap) || 0;
      scroller.style.setProperty('--rise-step', `${Rows.riseStepMs(Rows.rowCards(card.end - card.start, gap, card.start, scroller.clientWidth)).toFixed(1)}ms`);
    }
  });
  return body.el;
}

/**
 * Horizontale Reihe mit Pfeilen. Mit `render` baut die Reihe ihre Karten selbst (zum Beispiel die Anfrage-Karten von Seerr), sonst sind es Karten der Bibliothek.
 * href: die Seite, zu der ihr Titel fuehrt (oder zurueck, wenn sie im Verlauf direkt darunter liegt).
 */
export function row(title, items, { variant = 'poster', href = null, onPlay, sub = '', render = null } = {}) {
  const scroller = h('div', { class: 'scroller' });
  items.forEach((it, i) => scroller.append(render ? render(it, i) : card(it, { variant, index: i, onPlay })));
  return h(
    'section',
    { class: 'row' },
    // Mit Ziel: der Titel selbst ist der Link, gefolgt von einem Pfeil (wie bei Apple TV)
    h('div', { class: 'row-head' }, href ? h('a', { class: 'row-title', href, 'aria-label': `${title} – ${t('action.all')}`, onclick: onOpenOrReturn(href.slice(1)) }, h('h2', null, title), icon('chevron-right', 22)) : h('h2', null, title), sub ? h('span', { class: 'sub' }, sub) : null),
    rowBody(scroller)
  );
}

/**
 * Platz fuer Reihen, die nachkommen, wenn die Seite schon steht (Detailseite: Kollektionen, Empfohlen, Aehnliche Titel). Was der Nutzer sieht, rueckt dabei
 * nicht: hat er bis hierher gerollt oder steht der Fokus weiter unten, warten sie bis zum naechsten Besuch der Seite. Am Anfang der Seite erscheinen sie.
 * Sie warten verborgen im Baum: "Gesehen" und eine Anfrage suchen dort die Karten, deren Stand wechselt (refreshCards, liveCards).
 *   ask(load)    holt sie (load: Versprechen der Reihen); was dasteht, wird nicht noch einmal geholt, was leer blieb oder scheiterte, beim naechsten Aufbau.
 *                Aenderte sich solange der Stand eines Eintrags, kann die Antwort noch den alten nennen: die Karten holen ihn nach
 *   again()      was zuletzt scheiterte, noch einmal (der Server ist wieder da)
 *   show()       nach dem Einsetzen in die Seite: was schon da ist
 *   visit(spot)  die Seite ist wieder da: was wartete. spot, der Abschnitt, von dem aus der Nutzer ging, bleibt an seiner Stelle im Bild
 */
export function lateRow() {
  const el = h('div', { class: 'detail-related' });
  let asked = false;
  let failed = null; // was zuletzt scheiterte (load)
  let waiting = null;
  const place = () => {
    for (const r of waiting) r.hidden = false;
    waiting = null;
  };
  const wouldMove = () => {
    const view = pageScroller();
    const focus = document.activeElement;
    if (view.contains(focus) && el.compareDocumentPosition(focus) & Node.DOCUMENT_POSITION_FOLLOWING) return true;
    return view.scrollTop > 8 && el.getBoundingClientRect().top < view.getBoundingClientRect().bottom;
  };
  const show = () => waiting && el.isConnected && !wouldMove() && place();
  const ask = (load) => {
    if (asked) return;
    asked = true;
    failed = null;
    const before = refreshes;
    load().then(
      (rows) => {
        asked = rows.length > 0;
        if (!asked) return;
        for (const r of rows) r.hidden = true;
        el.replaceChildren(...rows);
        if (refreshes !== before) refreshCards([el]);
        waiting = rows;
        show();
      },
      () => {
        asked = false;
        failed = load;
      }
    );
  };
  return {
    el,
    show,
    ask,
    again: () => failed && ask(failed),
    visit(spot) {
      if (!waiting) return;
      const view = pageScroller();
      const held = spot ?? (el.getBoundingClientRect().top < view.getBoundingClientRect().top ? el.nextElementSibling : null);
      const top = held?.getBoundingClientRect().top;
      place();
      if (held) view.scrollTop += held.getBoundingClientRect().top - top;
    }
  };
}

// ---------- Menues ----------

let openMenuState = null;
let openedFrom = null; // waehrend ein Eintrag handelt: Knopf und Seite seines Menues; das Untermenue, das er am selben Knopf oeffnet, bleibt dort
let menuPress = null; // der Klick, der zuletzt ein Menue geschlossen hat (openModal: er schliesst nicht auch noch das Fenster darunter)
document.addEventListener('route', () => closeMenu()); // ein Menue gehoert zu seiner Seite

/**
 * Womit der Nutzer zuletzt bedient hat: Zeiger (Maus, Stift, Finger) oder Tastatur. Ein Menue oder Panel, das ein Zeiger oeffnet, legt den Fokus zunaechst auf sich selbst,
 * damit nichts leuchtet, bis die Maus einen Eintrag beruehrt oder eine Pfeiltaste kommt; per Tastatur geoeffnet steht der Fokus gleich auf einem Eintrag.
 */
let lastInput = 'pointer';
document.addEventListener('pointerdown', () => (lastInput = 'pointer'), true);
document.addEventListener('keydown', () => (lastInput = 'key'), true);

/** Der Anker zeigt, dass sein Menue oder Panel offen ist (aria-expanded; CSS zeichnet ihn dann gedrueckt). */
function markExpanded(anchor, open) {
  if (anchor?.isConnected && anchor.matches('button, [aria-haspopup]')) anchor.setAttribute('aria-expanded', String(open));
}

/**
 * Ein Menue oder Panel geht zu: lag der Fokus darin, geht er an den Knopf zurueck, der es geoeffnet hat (wie ein Menue des Systems; Tastatur, Bildschirmleser;
 * eine danach geoeffnete Maske kehrt beim Schliessen dorthin zurueck). Haengt es an einem Teil, der selbst keinen Fokus nimmt (das Plakat einer Karte),
 * bekommt ihn das Element, zu dem er gehoert (die Karte). Dann blendet es aus und geht aus dem Dokument; waehrenddessen nimmt es nichts mehr an (CSS .closing).
 */
function retire(el, anchor) {
  if (el.contains(document.activeElement) && anchor?.isConnected) {
    const target = anchor.matches('a[href], button, input, select, textarea, [tabindex]') ? anchor : anchor.closest('a[href], button, [tabindex]');
    (target ?? anchor).focus({ preventScroll: true });
  }
  el.inert = true;
  el.classList.add('closing');
  setTimeout(() => el.remove(), 140);
}

export function closeMenu() {
  if (!openMenuState) return;
  const { el, off, anchor, at } = openMenuState;
  openMenuState = null;
  off();
  if (!at) markExpanded(anchor, false); // ein Kontextmenue (am Mauszeiger) klappt seinen Anker nicht auf, also auch nicht zu
  retire(el, anchor);
}

/**
 * Lage eines Popovers (Menue, Panel) am Anker: unter ihm (8 px Abstand), links- oder rechtsbuendig (align); passt es an dieser Kante nicht ins Fenster (abzueglich des Seitenrandes), steht es an der anderen
 * (nie ueber den Knopf hinaus), erst dann begrenzt das Fenster; passt es unten nicht, darueber. above: darueber, sobald es dort passt (Untermenue eines
 * Menues, das schon darueber stand; bis 1.2.127 sprang es auf die andere Seite des Knopfes). at: { x, y } legt es
 * wie ein Kontextmenue an den Mauszeiger (rechts unterhalb, sonst links bzw. oberhalb).
 * Es waechst aus der Ecke an seinem Knopf bzw. am Zeiger (transform-origin, --from).
 * @returns {boolean} ob es darueber steht
 */
function placePopover(el, anchor, { align = 'left', at = null, above = false } = {}) {
  // Gemessen wird am linken Fensterrand: an seiner bisherigen Stelle bliebe dem Menue nur die Breite bis zum rechten. Bis 1.2.128 brach die Liste der
  // Ausgabegeraete, die erst nach "Wird geladen …" kommt, dadurch um und stand neben ihrem Knopf.
  el.style.left = '0';
  const mw = el.offsetWidth;
  const mh = el.offsetHeight;
  const put = (left, top, right, up) => {
    el.style.left = `${Math.max(10, Math.min(left, innerWidth - mw - 10))}px`;
    el.style.top = `${Math.max(10, Math.min(top, innerHeight - mh - 10))}px`; // passt es weder unter noch ueber den Anker, ganz an den Rand (nie unten aus dem Bild)
    el.style.transformOrigin = `${up ? 'bottom' : 'top'} ${right ? 'right' : 'left'}`;
    el.style.setProperty('--from', up ? '4px' : '-4px');
    return up;
  };
  if (at) {
    const right = at.x + mw > innerWidth - 10;
    const up = at.y + mh > innerHeight - 10;
    return put(right ? at.x - mw : at.x, up ? at.y - mh : at.y, right, up);
  }
  const r = anchor.getBoundingClientRect();
  // Das Popover endet an der Kante seines Knopfes und ragt nie darueber hinaus: passt es dort nicht ins Fenster, steht es an der anderen Kante; erst dann begrenzt das Fenster
  const probe = h('i'); // der Seitenrand der Seite (--pad, in Pixeln aufgeloest)
  probe.style.cssText = 'position:fixed;visibility:hidden;width:var(--pad)';
  document.body.append(probe);
  const pad = Math.max(10, probe.offsetWidth);
  probe.remove();
  const fits = (x) => x >= pad - 1 && x + mw <= innerWidth - pad + 1; // 1 px Toleranz: ein Knopf am Seitenrand endet genau dort
  const byLeft = r.left;
  const byRight = r.right - mw;
  let right = align === 'right';
  if (!fits(right ? byRight : byLeft) && fits(right ? byLeft : byRight)) right = !right;
  const over = r.top - mh - 8;
  const under = r.bottom + 8;
  const up = under + mh > innerHeight - 10 || (above && over >= 10);
  return put(right ? byRight : byLeft, up ? over : under, right, up);
}

// ---------- Panel (Popover mit eigenem Inhalt) ----------

let openPanelState = null;
document.addEventListener('route', () => closePanel()); // ein Panel gehoert zu seiner Seite

/** Ist ein Panel offen (und nicht schon am Schliessen)? Mit anchor: eines, das an diesem Knopf haengt. */
export function isPanelOpen(anchor = null) {
  return !!openPanelState && (!anchor || openPanelState.anchor === anchor);
}

/** Schliesst das offene Panel; mit `el` nur, wenn es dieses ist (ein spaeter geoeffnetes bleibt). */
export function closePanel(el = null) {
  if (!openPanelState || (el && openPanelState.el !== el)) return;
  const { el: panel, off, anchor, onClose } = openPanelState;
  openPanelState = null;
  off();
  markExpanded(anchor, false);
  retire(panel, anchor);
  onClose?.();
}

/**
 * Panel unter einem Knopf (Mitteilungen): dieselbe Glasflaeche, Lage und Animation wie ein Menue (.menu), aber mit eigenem Inhalt, den der Aufrufer in `el` legt.
 * Es schliesst bei Klick ausserhalb, Escape, Mausrad ausserhalb, Fenstergroesse und Seitenwechsel; der Fokus geht an den Knopf zurueck. Ein Menue, das aus dem
 * Panel heraus aufgeht (Kontextmenue einer Zeile), laesst es offen und bekommt Escape und Pfeiltasten zuerst. Ein weiteres Panel oder ein Menue am
 * Fenster schliesst es; ein zweites Oeffnen erzeugt nie ein zweites Panel (der Aufrufer schaltet mit isPanelOpen um).
 * rows: Selektor der Zeilen, zwischen denen die Pfeiltasten wechseln (mit Umlauf wie im Menue). width: Breite (hoechstens Fensterbreite abzueglich der Raender).
 * alignTo: Element, an dessen Kante das Panel steht (Standard: der Anker; der Fokus geht immer an den Anker zurueck).
 * @returns {{ el: HTMLElement, viaPointer: boolean, close: () => void }}
 */
export function openPanel(anchor, { label = '', align = 'right', alignTo = null, width = 400, maxHeight = 560, rows = '', onClose = null, cls = '' } = {}) {
  closeMenu();
  closePanel();
  const el = h('div', { class: `menu panel${cls ? ` ${cls}` : ''}`, role: 'dialog', 'aria-label': label, tabindex: '-1' });
  const viaPointer = lastInput === 'pointer';
  el.style.width = `${width}px`;
  el.style.maxHeight = `${Math.min(maxHeight, Math.round(innerHeight * 0.7))}px`;
  document.body.append(el);
  const place = () => placePopover(el, alignTo ?? anchor, { align });
  // Maus und Tastatur teilen sich eine Hervorhebung wie im Menue: faehrt die Maus auf eine Zeile, wandert der Fokus dorthin (nie zwei Zeilen zugleich hervorgehoben)
  // Nur eine echte Bewegung zaehlt: der Browser meldet auch bei ruhendem Zeiger eine, wenn sich darunter etwas aendert (Panel blendet ein, Liste malt sich neu),
  // und die Pfeiltasten verloeren sonst ihre Zeile an die unter dem Zeiger
  if (rows) {
    let last = null;
    el.addEventListener('pointermove', (ev) => {
      if (last && last.x === ev.clientX && last.y === ev.clientY) return;
      const first = !last;
      last = { x: ev.clientX, y: ev.clientY };
      if (first) return; // die erste Meldung nach dem Oeffnen ist der Stand, keine Bewegung
      const r = ev.target.closest?.(rows);
      if (r && el.contains(r) && document.activeElement !== r) r.focus({ preventScroll: true });
    });
  }
  const focusRow = (dir) => {
    const list = rows ? [...el.querySelectorAll(rows)] : [];
    if (!list.length) return;
    const at = list.indexOf(document.activeElement.closest?.(rows) ?? null);
    // Liegt der Fokus auf dem Panel selbst (mit dem Zeiger geoeffnet), beginnt jede Pfeiltaste bei der ersten Zeile
    list[at < 0 ? (dir > 0 || document.activeElement === el ? 0 : list.length - 1) : (at + dir + list.length) % list.length].focus();
  };
  // Ein Menue aus dem Panel liegt obenauf: Klicks darin gehoeren ihm, und es bekommt Escape und Pfeiltasten zuerst
  const aboveMenu = (target) => !!target?.closest?.('.menu:not(.panel)');
  const onDown = (ev) => {
    if (!el.contains(ev.target) && !anchor.contains(ev.target) && !aboveMenu(ev.target)) closePanel(el);
  };
  const onWheel = (ev) => {
    if (!el.contains(ev.target) && !aboveMenu(ev.target)) closePanel(el);
  };
  const onKey = (ev) => {
    if (openMenuState) return;
    if (ev.key === 'Escape') {
      ev.preventDefault();
      ev.stopPropagation();
      closePanel(el);
    } else if ((ev.key === 'ArrowDown' || ev.key === 'ArrowUp') && rows && el.contains(document.activeElement)) {
      ev.preventDefault();
      focusRow(ev.key === 'ArrowDown' ? 1 : -1);
    }
  };
  const onResize = () => closePanel(el);
  document.addEventListener('pointerdown', onDown, true);
  document.addEventListener('keydown', onKey, true);
  document.addEventListener('wheel', onWheel, { capture: true, passive: true });
  window.addEventListener('resize', onResize);
  openPanelState = {
    el,
    anchor,
    onClose,
    off: () => {
      document.removeEventListener('pointerdown', onDown, true);
      document.removeEventListener('keydown', onKey, true);
      document.removeEventListener('wheel', onWheel, { capture: true });
      window.removeEventListener('resize', onResize);
    }
  };
  markExpanded(anchor, true);
  place();
  requestAnimationFrame(() => {
    if (openPanelState?.el !== el) return;
    place(); // nach dem ersten Zeichnen noch einmal: der Inhalt (Zeilen, Hoehe) steht dann
    el.classList.add('open');
    (viaPointer || !rows ? el : el.querySelector(rows) ?? el).focus({ preventScroll: true });
  });
  return { el, viaPointer, close: () => closePanel(el) };
}

/**
 * Wo ein Kontextmenue aufgeht (Angabe fuer openMenu): mit der Maus am Zeiger wie ein Menue des Systems; mit dem Finger (langes Druecken) und der Tastatur
 * (Menue-Taste, Umschalt+F10: ohne Zeiger) an seinem Anker.
 */
export const contextSpot = (e) => (e.pointerType === 'mouse' || e.pointerType === 'pen' || (e.pointerType === undefined && e.button === 2) ? { at: { x: e.clientX, y: e.clientY } } : {});

/**
 * Popover-Menue unter einem Anker-Element.
 * Vorn eine schmale Spalte: nur der gewaehlte Eintrag zeigt einen schlichten Haken, sonst steht dort sein Symbol (icon) oder nichts (der Text bleibt buendig).
 * Mit dem Zeiger geoeffnet liegt der Fokus zunaechst auf dem Menue (nichts leuchtet), per Tastatur gleich auf dem gewaehlten bzw. ersten Eintrag.
 * Ein Menue, in dem eine Wahl (selected: true oder false) ein Symbol traegt (Sortieren, Bibliothek, Entdecken), hat zwei Spalten: vorn der Haken,
 * daneben das Symbol, das auch am gewaehlten stehen bleibt (Apple 121.10; vorher ersetzte der Haken das Symbol).
 * separator: Trennlinie zwischen Abschnitten; danger: Eintrag in der Farbe der Gefahr (Abmelden).
 * columns: false haelt das Menue in einer Spalte (Profilmenue), sonst verteilen sich lange Listen auf mehrere.
 * next: true fuer ein Untermenue, "dialog" fuer ein Panel (Pfeil am Ende; onPick oeffnet es am selben Anker, wie die Untermenues der Apple-App im Menue "…").
 * at: { x, y } legt das Menue an den Mauszeiger wie ein Kontextmenue des Systems (rechts unterhalb, sonst links bzw. oberhalb); ein Klick daneben
 * schliesst es dann auch auf dem Anker. Ein Seitenwechsel und das Mausrad ausserhalb des Menues schliessen jedes Menue (es bliebe sonst ohne seinen Anker stehen).
 * maxWidth: breiter wird das Menue nicht (Profilmenue: eine lange Adresse kuerzt dann in der Mitte, middleText).
 * Tastatur wie in einem Menue des Systems: Pfeile gehen durch die waehlbaren Eintraege (seitlich zwischen den Spalten), Pos1 und Ende an den Rand, Escape und
 * Tabulator schliessen. Ein zweiter Druck auf den Knopf schliesst sein Menue wieder; steht der Knopf nicht mehr auf der Seite, geht keines auf (dann null).
 * @param {{id?:any,label?:string,sub?:string|Node,selected?:boolean,header?:boolean,separator?:boolean,disabled?:boolean,icon?:string,danger?:boolean}[]} entries
 * @returns {HTMLElement|null}
 */
export function openMenu(anchor, entries, { onPick, align = 'left', minWidth = 200, maxWidth = 0, maxHeight = 360, columns = true, at = null } = {}) {
  const again = !at && !!openMenuState && !openMenuState.at && openMenuState.anchor === anchor;
  closeMenu();
  if (again || !anchor.isConnected) return null;
  if (!openPanelState?.el.contains(anchor)) closePanel(); // ein Menue aus einem Panel (Kontextmenue einer Zeile) laesst es offen, jedes andere schliesst es
  const viaPointer = lastInput === 'pointer';
  const stayAbove = openedFrom?.anchor === anchor && openedFrom.above;
  let above = false;
  const el = h('div', { class: 'menu', role: 'menu', tabindex: '-1' });
  let buttons = []; // die waehlbaren Eintraege in ihrer Reihenfolge
  let active = -1;
  let moved = false; // der Nutzer hat sich schon einen Eintrag gesucht (Pfeiltaste, Maus)

  const entryNode = (e, paired, lead) => {
    // note: ein Satz ueber den Aktionen (Einzelheiten einer Anfrage), keine Gruppenueberschrift
    if (e.header) return h('div', { class: `menu-head${e.note ? ' note' : ''}` }, e.label);
    if (e.separator) return h('div', { class: 'menu-sep', role: 'separator' });
    const choice = typeof e.selected === 'boolean';
    const b = h(
      'button',
      {
        class: `menu-item${e.selected ? ' selected' : ''}${e.danger ? ' danger' : ''}`,
        type: 'button',
        role: choice ? 'menuitemradio' : 'menuitem',
        'aria-checked': choice ? e.selected : null,
        'aria-haspopup': e.next ? (e.next === 'dialog' ? 'dialog' : 'menu') : null,
        disabled: e.disabled,
        onclick: () => {
          closeMenu();
          openedFrom = { anchor, above };
          try {
            onPick?.(e);
          } finally {
            openedFrom = null;
          }
        }
      },
      ...(paired
        ? // Haken nur an der Wahl, daneben das Symbol; Eintraege ohne Wahl (Untermenue "Genre") halten die Spalten frei
          [h('span', { class: 'check' }, e.selected ? icon('check', 16) : null), h('span', { class: 'sym' }, e.icon ? icon(e.icon, 16) : null)]
        : lead
          ? [h('span', { class: `check${!e.selected && e.icon ? ' sym' : ''}` }, e.selected ? icon('check', 16) : e.icon ? icon(e.icon, 16) : null)]
          : []),
      h('span', { class: 'txt' }, h('span', { class: 'lbl' }, e.label), e.sub ? h('span', { class: 'sub' }, e.sub) : null),
      e.next ? h('span', { class: 'next', 'aria-hidden': 'true' }, icon('chevron-right', 14)) : null
    );
    if (e.disabled) return b;
    const i = buttons.push(b) - 1;
    // Maus und Tastatur teilen sich eine Hervorhebung: faehrt die Maus auf einen Eintrag, wandert der Fokus dorthin (sonst waere der zuerst fokussierte Eintrag weiter
    // hervorgehoben und zwei Eintraege leuchten zugleich); die Pfeiltasten gehen danach von diesem Eintrag aus
    b.addEventListener('pointermove', () => {
      if (active === i) return;
      active = i;
      moved = true;
      b.focus({ preventScroll: true });
    });
    return b;
  };

  /** Setzt die Eintraege; in einem offenen Menue an die Stelle der bisherigen (openLoadingMenu), ohne dass es noch einmal aufgeht. */
  const fill = (list) => {
    const paired = list.some((e) => e.icon && typeof e.selected === 'boolean');
    // Die vordere Spalte (Haken oder Symbol) gibt es nur, wo ein Eintrag sie braucht (eine Wahl oder ein Symbol); sonst beginnt der Text am Rand
    const lead = list.some((e) => e.icon || typeof e.selected === 'boolean');
    buttons = [];
    el.replaceChildren(...list.map((e) => entryNode(e, paired, lead)));
    el.classList.toggle('paired', paired);
    // Lange Listen (z. B. Genres) verteilen sich auf mehrere Spalten, statt zu scrollen.
    const perColumn = Math.max(6, Math.min(12, Math.floor((innerHeight - 140) / 46)));
    const multi = columns && list.length > perColumn;
    el.classList.toggle('multi', multi);
    if (multi) el.style.setProperty('--rows', String(Math.ceil(list.length / Math.ceil(list.length / perColumn))));
  };
  const place = () => (above = placePopover(el, anchor, { align, at, above: stayAbove }));
  const selectedIndex = () => buttons.findIndex((b) => b.classList.contains('selected'));
  const focusAt = (i) => {
    if (!buttons.length) return el.focus({ preventScroll: true });
    active = (i + buttons.length) % buttons.length;
    buttons[active].focus();
    buttons[active].scrollIntoView({ block: 'nearest' });
  };
  /** Mit dem Zeiger geoeffnet: der Fokus auf dem Menue selbst. Per Tastatur: auf dem gewaehlten Eintrag bzw. dort, wo der Nutzer schon war. */
  const focusStart = () => {
    if (viaPointer && !moved) el.focus({ preventScroll: true });
    else focusAt(moved ? Math.min(Math.max(active, 0), buttons.length - 1) : Math.max(selectedIndex(), 0));
  };
  /** Der Eintrag derselben Zeile in der naechsten Spalte (mehrspaltige Menues), sonst -1. */
  const beside = (dir) => {
    const from = buttons[active];
    if (!from) return -1;
    const ahead = buttons.filter((b) => (b.offsetLeft - from.offsetLeft) * dir > 4);
    const near = (b) => Math.abs(b.offsetLeft - from.offsetLeft) * 1000 + Math.abs(b.offsetTop - from.offsetTop);
    return ahead.length ? buttons.indexOf(ahead.reduce((x, y) => (near(y) < near(x) ? y : x))) : -1;
  };

  fill(entries);
  document.body.append(el);
  el.style.minWidth = `${Math.max(minWidth, at ? 0 : anchor.getBoundingClientRect().width)}px`;
  if (maxWidth) el.style.maxWidth = `${Math.max(maxWidth, minWidth)}px`;
  el.style.maxHeight = `${Math.min(maxHeight, innerHeight - 40)}px`;
  place();
  requestAnimationFrame(place); // nach dem ersten Zeichnen noch einmal: Hoehe (umbrechende Eintraege) und Lage des Ankers (einblendende Seite) koennen sich dann geaendert haben
  const onDown = (ev) => {
    if (el.contains(ev.target) || (!at && anchor.contains(ev.target))) return;
    menuPress = ev;
    closeMenu();
  };
  // Scrollt der Nutzer ausserhalb des Menues (Mausrad, Touchpad), schliesst es; nicht bei jedem "scroll" (auch eine Reihe, die sich von selbst an ihre Stelle
  // schiebt, oder ein Fokus, der etwas ins Bild holt, meldet eines, und das Menue ginge gleich nach dem Oeffnen wieder zu). Finger: pointerdown oben.
  const onWheel = (ev) => {
    if (!el.contains(ev.target)) closeMenu();
  };
  const onKey = (ev) => {
    if (ev.key === 'Escape') {
      ev.stopPropagation();
      closeMenu();
    } else if (ev.key === 'Tab') {
      return closeMenu(); // der Fokus steht damit auf dem Knopf, und die Taste geht von dort aus weiter
    } else if (ev.key === 'ArrowDown' || ev.key === 'ArrowUp') {
      moved = true;
      // Noch kein Eintrag im Fokus (mit dem Zeiger geoeffnet): die erste Pfeiltaste geht zum gewaehlten bzw. ersten Eintrag
      focusAt(active < 0 ? Math.max(selectedIndex(), 0) : active + (ev.key === 'ArrowDown' ? 1 : -1));
    } else if (ev.key === 'Home' || ev.key === 'End') {
      moved = true;
      focusAt(ev.key === 'Home' ? 0 : -1);
    } else if ((ev.key === 'ArrowLeft' || ev.key === 'ArrowRight') && !ev.defaultPrevented) {
      const i = beside(ev.key === 'ArrowRight' ? 1 : -1);
      if (i < 0) return;
      focusAt(i);
    } else return;
    ev.preventDefault();
  };
  document.addEventListener('pointerdown', onDown, true);
  document.addEventListener('keydown', onKey, true);
  document.addEventListener('wheel', onWheel, { capture: true, passive: true });
  window.addEventListener('resize', closeMenu);
  openMenuState = {
    el,
    anchor,
    at,
    fill(list) {
      fill(list);
      place();
      if (el.classList.contains('open')) focusStart();
    },
    off: () => {
      document.removeEventListener('pointerdown', onDown, true);
      document.removeEventListener('keydown', onKey, true);
      document.removeEventListener('wheel', onWheel, { capture: true });
      window.removeEventListener('resize', closeMenu);
    }
  };
  if (!at) markExpanded(anchor, true);
  requestAnimationFrame(() => {
    if (openMenuState?.el !== el) return; // schon wieder zu: der Fokus bleibt, wo er ist
    el.classList.add('open');
    focusStart();
  });
  return el;
}

/**
 * Menue, dessen Eintraege erst geholt werden (Genres, Buchstaben, Ausgabegeraete): es geht sofort auf, vorn steht, was schon feststeht (fixed), darunter
 * "Wird geladen …". Ist die Antwort da, stehen ihre Eintraege an dessen Stelle, aber nur in diesem Menue: ist es inzwischen zu, geschieht nichts (vorher ging es
 * nach der Antwort auch ueber einer anderen Seite noch auf). Scheitert die Abfrage, steht das da (failed), und beim naechsten Oeffnen wird neu gefragt.
 * @param {{ load: () => any, entries: (data: any) => object[], fixed?: object[], failed: string }} what load: die Daten, wenn sie schon da sind, sonst ein Versprechen
 */
export function openLoadingMenu(anchor, { load, entries, fixed = [], failed }, options = {}) {
  const found = load();
  const ready = typeof found?.then !== 'function';
  const note = (label) => [...fixed, { header: true, note: true, label }];
  const el = openMenu(anchor, ready ? [...fixed, ...entries(found)] : note(t('action.loading')), options);
  if (ready) return el;
  const show = (list) => {
    if (el && openMenuState?.el === el) openMenuState.fill(list);
  };
  found.then(
    (data) => show([...fixed, ...entries(data)]),
    () => show(note(failed))
  );
  return el;
}

// ---------- Text in der Mitte gekuerzt ----------

/** So viele Zeichen am Ende bleiben einer gekuerzten Zeile hoechstens (Port und Ende der Domain), der Rest kuerzt davor. */
const MIDDLE_TAIL = 24;

/**
 * Eine Zeile, die zu lang ist, kuerzt in der Mitte statt am Ende (Apple truncationMode(.middle), 115.9): Anfang und Ende einer Adresse bleiben lesbar
 * ("https://jellyfin-wohnz…example.org:8920"). Zwei Teile nebeneinander in einer Zeile: der vordere hat hoechstens die Breite der Zeile ohne den
 * hinteren (--tail, einmal gemessen) und kuerzt mit "…", der hintere (hoechstens MIDDLE_TAIL Zeichen) bleibt ganz. Passt alles, steht der Text
 * unveraendert da. Gekuerzt wird nur im Bild: im Dokument steht der ganze Text am Stueck (Bildschirmleser, Kopieren; beide Teile sind inline), dazu im
 * Tooltip. Die Breite haengt nur am Platz der Zeile: kein Beobachter, kein Nachrechnen beim Groessenwechsel.
 */
export function middleText(text, cls = '') {
  const s = String(text ?? '');
  const n = Math.min(MIDDLE_TAIL, Math.floor(s.length / 2));
  const tail = h('span', { class: 'mid-b' }, s.slice(s.length - n));
  const el = h('span', { class: `mid-trunc${cls ? ` ${cls}` : ''}`, title: s }, h('span', { class: 'mid-a' }, s.slice(0, s.length - n)), tail);
  measureTail(el, tail);
  return el;
}

/** Breite des hinteren Teils, sobald die Zeile im Dokument steht (vor dem ersten Bild: requestAnimationFrame laeuft vor dem Zeichnen). */
function measureTail(el, tail, tries = 0) {
  requestAnimationFrame(() => {
    if (!el.isConnected) {
      if (tries < 20) measureTail(el, tail, tries + 1);
      return;
    }
    // Genau, nicht aufgerundet: in einer Zelle, die so breit ist wie ihr Text (Werte rechts in den Einstellungen), kuerzte schon ein Bruchteil eines
    // Pixels zu viel den vorderen Teil ("http://1… 0.0.1:8956", am Bild gesehen); den Rest an Rundung faengt das CSS ab (.mid-a, +0.25px)
    el.style.setProperty('--tail', `${tail.getBoundingClientRect().width}px`);
  });
}

// ---------- Kurze Hinweise ----------

/** Kurzer Hinweis unten in der Kapsel (capsule.js): ohne Angabe mit Haken (es ist geschehen), bei einem Fehler mit Warndreieck. action: { label, run } als Knopf rechts. */
export function toast(message, { type = 'done', symbol = type === 'error' ? 'warning' : 'check', action = null } = {}) {
  return showCapsule({ text: message, symbol, action });
}

/**
 * Eine Aktion erreichte den Server nicht (Apple `noteNotDone`): `what` sagt, was nicht geschah, der Hinweis kurz den Grund (trouble.js `notDone`). Ist die
 * Anmeldung abgelaufen, sagt es die Anmeldeseite.
 */
export async function toastNotDone(what, e) {
  const cause = await explainRefusal(e); // der Start der Wiedergabe geht nicht durch api.js
  if (cause?.status === 401) return;
  const n = notDone(what, cause);
  toast(n.text, { type: 'error', symbol: n.symbol });
}

/** Der Fehler einer Aktion als Hinweis, mit seiner Meldung oder message. Ist die Anmeldung abgelaufen, sagt es die Anmeldeseite. */
export function toastError(e, message = e?.message ?? String(e)) {
  if (e?.status !== 401) toast(message, { type: 'error' });
}

// ---------- Dialoge ----------

/** Offene Fenster, das oberste zuletzt: eine Rueckfrage legt sich ueber das Fenster, aus dem sie kommt, und dieses steht danach wieder da. */
const modals = [];
let modalSeq = 0;
/** Der zweite Klick eines Doppelklicks auf den Knopf, der ein Fenster oeffnet, trifft schon den Schleier: so lange schliesst er es nicht. */
const DOUBLE_CLICK_MS = 300;

// Ein Fenster gehoert zu seiner Seite: fuehrt "Zurueck" (Maustaste, Alt+Pfeil) oder eine Mitteilung anderswohin, schliesst es wie mit "Abbrechen". Laedt dieselbe
// Seite nur neu, bleibt es.
document.addEventListener('route', () => closeModals((m) => m.hash !== location.hash));

function closeModals(which) {
  for (const m of modals.filter(which).reverse()) m.cancel();
}

/** Ist ein Menue oder ein Fenster offen? Dann gehoeren ihm die Tasten; die Kurzbefehle der App (app.js) wirken nicht auf die Seite darunter. */
export const isOverlayOpen = () => !!openMenuState || modals.length > 0;

/** Hat dieser Klick gerade ein Menue geschlossen? Dann schliesst er nicht auch noch, was darunter offen ist (bottom-card.js). */
export const pressClosedMenu = (e) => e === menuPress;

/**
 * Modales Fenster ueber der Seite (Titel, Inhalt, Knoepfe). Escape und Klick neben das Fenster schliessen es (onCancel); ist darin ein Menue offen, schliessen sie
 * nur dieses. Der Fokus bleibt darin (Tab springt im Kreis), danach kehrt er zum vorherigen Element zurueck.
 * actions: [{ label, variant, onclick(close), primary, disabled, focus }]. Antwortet onclick mit einem Versprechen, zeigt der Knopf solange, dass er arbeitet, und nimmt
 * keinen zweiten Klick an. Die Eingabetaste in einem Textfeld drueckt den Hauptknopf. Gibt { close, el, buttons } zurueck.
 */
export function openModal({ title, body, actions = [], wide = false, onCancel = null } = {}) {
  closeMenu();
  const previous = document.activeElement;
  const openedAt = performance.now();
  const titleId = `mdl-title-${++modalSeq}`;
  const btns = actions.map((a) =>
    h('button', { type: 'button', class: `btn ${a.variant ?? 'glass'}${a.primary ? ' primary' : ''}`, disabled: a.disabled }, a.label)
  );
  const box = h(
    'div',
    { class: `mdl${wide ? ' wide' : ''}`, role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': titleId },
    h('h2', { class: 'mdl-title', id: titleId }, title),
    h('div', { class: 'mdl-body' }, body),
    actions.length ? h('div', { class: 'mdl-actions' }, btns) : null
  );
  const scrim = h('div', { class: 'mdl-scrim' }, box);
  const isTop = () => modals.at(-1) === me;
  const close = () => {
    if (!modals.includes(me)) return;
    const top = isTop();
    modals.splice(modals.indexOf(me), 1);
    document.removeEventListener('keydown', onKey, true);
    scrim.inert = true;
    scrim.classList.add('closing');
    setTimeout(() => scrim.remove(), 160);
    if (top) previous?.focus?.({ preventScroll: true });
  };
  const cancel = () => {
    if (!modals.includes(me)) return;
    close();
    onCancel?.();
  };
  const me = { hash: location.hash, cancel };
  function onKey(e) {
    if (!isTop()) return; // die Tasten gehoeren dem Fenster darueber
    if (openMenuState) {
      // Ein Menue im Fenster (Auswahl) nimmt seine Tasten selbst; der Tabulator schliesst es und geht dann hier im Kreis weiter
      if (e.key !== 'Tab') return;
      closeMenu();
    }
    if (e.key === 'Escape') {
      e.preventDefault();
      e.stopPropagation();
      cancel();
    } else if (e.key === 'Tab') {
      const stops = tabStops(box);
      if (!stops.length) return;
      const at = stops.indexOf(document.activeElement);
      if (at >= 0 && at !== (e.shiftKey ? 0 : stops.length - 1)) return; // mitten im Fenster: der Browser geht weiter
      e.preventDefault();
      stops[e.shiftKey ? stops.length - 1 : 0].focus();
    }
  }
  const main = btns[actions.findIndex((a) => a.primary || a.variant === 'primary')];
  box.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter' || e.defaultPrevented || e.isComposing || !e.target.matches('input')) return;
    e.preventDefault();
    main?.click();
  });
  actions.forEach((a, i) => btns[i].addEventListener('click', () => runBusy(btns[i], () => a.onclick?.(close))));
  scrim.addEventListener('pointerdown', (e) => {
    // Der Klick, der gerade ein Menue in diesem Fenster geschlossen hat, schliesst nicht auch noch das Fenster
    if (e.target === scrim && e !== menuPress && performance.now() - openedAt > DOUBLE_CLICK_MS) cancel();
  });
  document.addEventListener('keydown', onKey, true);
  document.body.append(scrim);
  modals.push(me);
  // Fokus: das erste Eingabefeld, sonst der vorgesehene Knopf (bei gefaehrlichen Aktionen der Abbrechen-Knopf)
  requestAnimationFrame(() => {
    if (isTop() && !box.contains(document.activeElement)) (box.querySelector('input, textarea, select') ?? btns.find((_, i) => actions[i].focus) ?? btns.at(-1))?.focus();
  });
  return { close, el: box, buttons: btns };
}

/** Schliesst alle offenen Fenster wie "Abbrechen" (eine Rueckfrage antwortet dann mit Nein): wenn die App von aussen eine andere Seite oeffnet (Mitteilung des Systems) oder sich abmeldet. */
export const dismissModal = () => closeModals(() => true);

/**
 * Rueckfrage mit Ja/Nein. danger: roter Bestaetigen-Knopf, der Fokus liegt auf "Abbrechen". Antwortet mit true (bestaetigt) oder false (abgebrochen, Escape, Klick daneben).
 */
export function confirmDialog({ title, text, confirmLabel, cancelLabel = t('action.cancel'), danger = false }) {
  return new Promise((resolve) => {
    let answered = false;
    const answer = (v) => {
      if (answered) return;
      answered = true;
      resolve(v);
    };
    const body = h('div', { class: 'mdl-text' }, ...(Array.isArray(text) ? text : [text]).map((p) => (typeof p === 'string' ? h('p', null, p) : p)));
    openModal({
      title,
      body,
      onCancel: () => answer(false),
      actions: [
        { label: cancelLabel, variant: 'glass', focus: danger, onclick: (close) => (close(), answer(false)) },
        { label: confirmLabel, variant: danger ? 'danger' : 'primary', primary: !danger, focus: !danger, onclick: (close) => (close(), answer(true)) }
      ]
    });
  });
}

// ---------- Kleine Bedienelemente ----------

/** Erst dann zeigt ein Knopf, dass seine Aktion noch laeuft (eine schnelle Antwort laesst nichts aufblitzen). */
const BUSY_MS = 150;
const busyButtons = new WeakSet();

/**
 * Fuehrt work fuer einen Knopf aus. Antwortet es mit einem Versprechen, nimmt der Knopf solange keinen zweiten Klick an und zeigt bald, dass er arbeitet. Er wird
 * dabei nicht ausgeschaltet: sonst verloere er den Fokus, und die Tastatur finge oben auf der Seite an. show(an): wie er es zeigt, wenn er kein .btn ist.
 */
export async function runBusy(btn, work, show = (on) => btn.classList.toggle('loading', on)) {
  if (busyButtons.has(btn)) return;
  const running = work();
  if (typeof running?.then !== 'function') return;
  busyButtons.add(btn);
  const soon = setTimeout(() => show(true), BUSY_MS);
  try {
    await running;
  } finally {
    busyButtons.delete(btn);
    clearTimeout(soon);
    show(false);
  }
}

/** "Erneut versuchen" als Verweis am Ende eines Hinweises. Solange work laeuft, nimmt er keinen zweiten Klick an. */
export function retryLink(work) {
  const b = h('button', { class: 'link-btn', type: 'button' }, t('action.retry'));
  const run = () => (announceRetry(), work());
  b.addEventListener('click', () => runBusy(b, run, (on) => b.setAttribute('aria-busy', String(on))));
  return b;
}

/** Rueckweg ueber dem Titel einer Unterseite. Liegt die Seite im Verlauf gleich darunter, fuehrt er dorthin zurueck, statt sie noch einmal obenauf zu legen. */
export function backLink(path, label) {
  return h('a', { class: 'settings-back', href: `#${path}`, onclick: onOpenOrReturn(path) }, icon('chevron-left', 20), h('span', null, label));
}

/**
 * Segmentleiste: eine Wahl aus wenigen. Der Tabulator erreicht sie einmal (den gewaehlten Abschnitt), die Pfeiltasten waehlen den naechsten; am Fernseher bewegen
 * sie nur den Fokus (tv.js), OK waehlt. label: Name fuer die Bedienungshilfen, wo ihn nicht schon die Zeile gibt (Einstellungen).
 */
export function segmented(options, value, onChange, { label = null } = {}) {
  const wrap = h('div', { class: 'segmented', role: 'radiogroup', 'aria-label': label });
  const thumb = h('span', { class: 'seg-thumb' });
  const btns = options.map((o) => h('button', { type: 'button', class: 'seg', role: 'radio', onclick: () => select(o.value) }, o.label));
  wrap.append(thumb, ...btns);
  let current = value;
  const paint = () => {
    const chosen = options.findIndex((o) => o.value === current);
    btns.forEach((b, i) => {
      b.classList.toggle('on', i === chosen);
      b.setAttribute('aria-checked', String(i === chosen));
      b.tabIndex = i === Math.max(chosen, 0) ? 0 : -1;
    });
  };
  // Erst die erste Lage ohne Uebergang, danach weich: vorher kam der Schieber beim Oeffnen jeder Seite von links herein, weil der Uebergang
  // schon lief, bevor der Knopf eine Breite hatte (die Seite war noch nicht im Bild; Plan P23, gefunden mit access-audit.js)
  const place = () => {
    const on = btns.find((b) => b.classList.contains('on'));
    if (!on || !on.offsetWidth) return;
    thumb.style.width = `${on.offsetWidth}px`;
    thumb.style.transform = `translateX(${on.offsetLeft}px)`;
    if (!wrap.classList.contains('ready')) requestAnimationFrame(() => wrap.classList.add('ready'));
  };
  function select(v) {
    if (v === current) return; // schon gewaehlt: nichts speichern, nichts neu laden
    current = v;
    paint();
    place();
    onChange(v);
  }
  wrap.addEventListener('keydown', (e) => {
    const step = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key];
    const at = btns.indexOf(document.activeElement);
    if (!step || at < 0 || e.defaultPrevented || isTv()) return;
    e.preventDefault();
    const i = (at + step + btns.length) % btns.length;
    btns[i].focus();
    select(options[i].value);
  });
  paint();
  requestAnimationFrame(place);
  // Groessenaenderung: erst im naechsten Bild messen. place liest die Lage der Knoepfe (offsetWidth/offsetLeft) und erzwingt damit mitten in der Zustellung
  // der Beobachter ein Layout; brach die Steuerzeile dabei um (Mediatheken auf dem Handy, seit dem Knopf "A–Z" in drei Zeilen), blieben Meldungen liegen
  // ("ResizeObserver loop completed with undelivered notifications")
  let pending = 0;
  new ResizeObserver(() => {
    if (pending) return;
    pending = requestAnimationFrame(() => {
      pending = 0;
      place();
    });
  }).observe(wrap);
  return wrap;
}

/** Stellt einen Schalter (toggle) von aussen, ohne dass er sich meldet. */
export function setSwitch(b, on) {
  b.classList.toggle('on', !!on);
  b.setAttribute('aria-checked', String(!!on));
}

export function toggle(value, onChange, label = '') {
  const b = h('button', { type: 'button', class: 'switch', role: 'switch', 'aria-label': label }, h('i'));
  setSwitch(b, value);
  b.addEventListener('click', () => {
    const on = !b.classList.contains('on');
    setSwitch(b, on);
    onChange(on);
  });
  return b;
}

export function slider({ min, max, step = 1, value, onInput, format = (v) => v }) {
  const out = h('output', { 'aria-hidden': 'true' });
  const input = h('input', { type: 'range', min, max, step, value });
  const paint = () => {
    const text = String(format(+input.value));
    out.textContent = text;
    input.setAttribute('aria-valuetext', text);
    input.style.setProperty('--fill', `${((input.value - min) / (max - min)) * 100}%`);
  };
  input.addEventListener('input', () => {
    paint();
    onInput(+input.value);
  });
  paint();
  return h('div', { class: 'slider' }, input, out);
}
