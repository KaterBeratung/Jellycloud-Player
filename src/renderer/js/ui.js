import { h, icon, $ } from './dom.js';
import { t, getLocale } from './i18n.js';
import { blurhashUrl } from './blurhash.js';
import { api, posterOf, landscapeOf, logoOf, itemHref } from './api.js';
import { fmtDuration, ticksToSec } from './utils.js';
import { markSharedElement } from './router.js';
import { cardTags, linkTag } from './tags.js';
import { attachItemMenu } from './actions.js';
import { lookOf, notDone, retryNotice } from './trouble.js';
import { reducedMotion } from './motion.js';

const Rows = window.JCCardRows; // Blaettern und Auftritt der Kartenreihen (src/shared/card-rows.js)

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
  el.addEventListener('load', () => el.classList.add('loaded'), { once: true });
  el.addEventListener('error', () => { box.classList.add('failed'); showFallback(); }, { once: true });
  el.src = img.url;
  box.append(el);
  return box;
}

/**
 * Ein getauschtes Bild an seinem Platz (Apple 118.1: der Server hat ein neues Plakat oder Hintergrundbild): `next` (ein lazyImage an derselben Stelle,
 * absolut wie `old`) blendet ueber dem alten ein, erst dann geht das alte. Ohne Bild oder ohne altes wird nur ersetzt. Der Platzhalter des neuen laege
 * sonst kurz ueber dem alten Bild (Aufblitzen).
 */
export function swapImage(old, next) {
  const img = next.querySelector('img');
  if (!old?.isConnected || !img) return old?.replaceWith(next);
  next.style.backgroundImage = '';
  next.style.animation = 'none'; // kein Einstieg wie beim ersten Aufbau (Hintergrund der Detailseite: Zoom), nur das Einblenden des Bildes
  old.after(next);
  const drop = () => old.remove();
  img.addEventListener('load', () => setTimeout(drop, 700), { once: true }); // nach dem Einblenden (--t-slow)
  img.addEventListener('error', drop, { once: true });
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

export function titleOf(item) {
  return item.Type === 'Episode' ? item.SeriesName ?? item.Name : item.Name;
}

const TILT_MAX = 7; // Grad

/**
 * Fokuseffekt wie bei tvOS: Die Karte neigt sich zum Mauszeiger und bekommt einen Glanzpunkt (CSS-Variablen --rx/--ry/--gx/--gy).
 * Nur mit der Maus und nur, wenn Animationen nicht ausgeschaltet sind. Gibt eine Funktion zurueck, die die Neigung zuruecksetzt.
 */
export function attachTilt(card, thumb) {
  let frame = 0;
  const reset = () => {
    cancelAnimationFrame(frame);
    for (const k of ['--rx', '--ry', '--gx', '--gy']) thumb.style.removeProperty(k);
  };
  card.addEventListener('pointermove', (e) => {
    const mode = document.documentElement.dataset.anim;
    if (e.pointerType !== 'mouse') return;
    const { clientX, clientY } = e;
    cancelAnimationFrame(frame);
    frame = requestAnimationFrame(() => {
      // Die Karte selbst wird nicht transformiert, ihr Rahmen bleibt daher ein stabiler Bezug (anders als das geneigte Bild).
      const r = card.getBoundingClientRect();
      const px = Math.min(1, Math.max(0, (clientX - r.left) / (thumb.offsetWidth || 1)));
      const py = Math.min(1, Math.max(0, (clientY - r.top) / (thumb.offsetHeight || 1)));
      const max = mode === 'reduced' ? TILT_MAX / 2 : TILT_MAX;
      thumb.style.setProperty('--ry', `${((px - 0.5) * 2 * max).toFixed(2)}deg`);
      thumb.style.setProperty('--rx', `${(-(py - 0.5) * 2 * max).toFixed(2)}deg`);
      thumb.style.setProperty('--gx', `${(px * 100).toFixed(1)}%`);
      thumb.style.setProperty('--gy', `${(py * 100).toFixed(1)}%`);
    });
  });
  card.addEventListener('pointerleave', reset);
  return reset;
}

const cardOptions = new WeakMap(); // Karte -> ihre Optionen, um sie mit dem frischen Stand des Servers an ihrem Platz neu zu bauen (refreshCards)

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
  cardOptions.set(a, { variant, index, onPlay });

  const thumb = h('div', { class: 'thumb' });
  const image = lazyImage(img, { alt: '', fallback: titleOf(item) });
  thumb.append(image);

  const u = item.UserData ?? {};
  const corner = cardCorner(item, { ring: !landscape });
  if (corner) thumb.append(corner);

  if (!landscape) {
    const tags = cardTags(item, { max: 2 });
    if (tags) thumb.append(tags);
  }
  // Den Balken hat nur die breite Karte; ein Plakat zeigt den Fortschritt als Ring in der Ecke (Apple 119.22)
  const p = landscape ? Corner.startedPercent(item) : null;
  if (p !== null) {
    const bar = h('div', { class: 'progress', role: 'img', 'aria-label': progressText(p) }, h('i'));
    bar.firstChild.style.width = `${p}%`;
    thumb.append(bar);
  }
  if (item.Type !== 'Series' && item.Type !== 'BoxSet' && item.Type !== 'Folder' && item.Type !== 'CollectionFolder') {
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
  } else {
    line2 = item.Type === 'Series' && item.Status === 'Continuing' && item.ProductionYear ? `${item.ProductionYear} –` : item.ProductionYear ?? '';
  }
  a.append(h('div', { class: 'meta' }, h('div', { class: 'l1' }, line1), line2 ? h('div', { class: 'l2' }, String(line2)) : null));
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

/**
 * Baut die Karten eines Eintrags in den Ansichten unter roots (auch solchen im Speicher des Routers, ausserhalb des Dokuments) mit dem Stand des Servers
 * neu, an ihrem Platz: ohne Einblenden (nichts flackert), der Fokus bleibt auf der Karte. Der Eintrag wird nur einmal geholt; ist er nicht zu holen,
 * bleibt alles, wie es war.
 */
export async function refreshCards(id, roots) {
  const found = (roots ?? []).flatMap((root) => [...root.querySelectorAll('.card[data-item-id]')].filter((el) => el.dataset.itemId === id && cardOptions.has(el)));
  if (!found.length) return;
  let fresh;
  try {
    fresh = await api.getItem(id);
  } catch {
    return;
  }
  for (const old of found) {
    if (!old.parentNode) continue; // inzwischen weg (Reihe neu aufgebaut)
    const next = card(fresh, cardOptions.get(old));
    next.classList.add('settled');
    const focused = document.activeElement === old;
    old.replaceWith(next);
    if (focused) next.focus({ preventScroll: true });
  }
}

export function skeletonRow(variant = 'poster', n = 9) {
  return h(
    'section',
    { class: 'row skeleton' },
    h('div', { class: 'row-head' }, h('div', { class: 'sk sk-title' })),
    h('div', { class: 'scroller' }, Array.from({ length: n }, () => h('div', { class: `card ${variant}` }, h('div', { class: 'thumb sk' }), h('div', { class: 'meta' }, h('div', { class: 'sk sk-line' })))))
  );
}

// ---------- Zustaende einer Seite ----------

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
 */
/** Zaehler der Fehlerhinweise: ein "Erneut versuchen" erkennt so den Hinweis, den sein Versuch neu gesetzt hat (`retryFailure`). */
let failedSeq = 0;

/**
 * Der Grund, wenn ein "Erneut versuchen" scheiterte, sonst null. `retry` darf ihn selbst sagen (Text: gescheitert, null: geklappt); sonst gilt: steht nach
 * dem Versuch in derselben Ansicht ein neuer Fehlerhinweis, sein Satz; steht der alte noch da (nichts geschah), dessen Satz.
 */
function retryFailure(result, status, scope, before) {
  if (typeof result === 'string') return result;
  if (result === null) return null;
  const fresh = [...scope.querySelectorAll('.page-status[data-kind="failed"]')].find((s) => Number(s.dataset.seq) > before);
  if (fresh) return fresh.dataset.message ?? '';
  return status.isConnected ? (status.dataset.message ?? '') : null;
}

/**
 * Lade-, Leer- und Fehlerzustand (PageStatus der Apple-App). Fehlt die Verbindung, sagen alle Seiten dasselbe (Apple 121.5): die Seite gibt den Satz aus
 * `pageError` (trouble.js) als text, Titel und Symbol folgen aus ihm. Scheitert "Erneut versuchen", sagt ein Hinweis kurz, warum sich nichts aendert
 * (ohne Verbindung scheitert der Versuch in Millisekunden, sichtbar geschaehe sonst nichts); wechselt man waehrenddessen die Seite, nicht mehr.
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
      button.disabled = true;
      const scope = status.closest('#view > *') ?? document;
      const before = failedSeq;
      let result;
      try {
        result = await retry();
      } catch {
        result = undefined; // der Versuch warf: wie ohne Antwort (der Hinweis steht noch da bzw. ein neuer)
      } finally {
        button.disabled = false;
      }
      const failure = retryFailure(result, status, scope, before);
      if (failure == null || (scope !== document && !scope.isConnected)) return;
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
    groups.length ? h('div', { class: 'info-groups' }, groups.map((g) => h('div', { class: 'info-group' }, h('h3', null, g.title), h('dl', null, g.rows.flatMap((r) => [h('dt', null, r.label), h('dd', null, r.value)]))))) : null,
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

/**
 * Die Flaeche einer waagerechten Reihe mit ihren Pfeilen (Apple 147.2, wie am Mac: Pfeile statt Scrollleiste, an jeder Reihe, die man sonst nur mit einem
 * waagerechten Mausrad bewegen koennte). Die Pfeile stehen links und rechts ueber `scroller`, sichtbar nur beim Zeigen auf die Reihe und nur in die
 * Richtung, in die es weitergeht (CSS .row-body, .arrow.off); am Ende der Reihe ist der Pfeil fort und nimmt keinen Klick an. Ein Klick blaettert an
 * Kartenkanten (Regel in src/shared/card-rows.js); ein zweiter waehrend der Bewegung geht von ihrem Ziel weiter. Bei "Bewegung reduzieren" ohne Gleiten.
 * Hier steht auch, in welchem Abstand die Karten der Reihe auftreten (147.1): eine breite Reihe braucht nicht laenger als eine schmale.
 * Die Pfeile sind eine Hilfe fuer die Maus: mit der Tastatur und dem Bildschirmleser geht man die Karten selbst durch (der Fokus holt jede ins Bild);
 * sonst stuende der Fokus auf einem unsichtbaren Knopf (Plan P23, B3).
 */
export function rowBody(scroller) {
  const arrow = (side, label, glyph) => h('button', { class: `arrow ${side}`, type: 'button', 'aria-label': t(label), tabindex: '-1', 'aria-hidden': 'true' }, icon(glyph, 22));
  const left = arrow('left', 'row.prev', 'chevron-left');
  const right = arrow('right', 'row.next', 'chevron-right');
  const extent = (offset = scroller.scrollLeft) => ({ offset, viewport: scroller.clientWidth, content: scroller.scrollWidth });
  // Kanten aus dem Layout, nicht aus dem Bild: Neigung, Hebung und Auftritt der Karten verschieben sie nicht
  const edges = (c, base) => ({ start: c.offsetLeft - base, end: c.offsetLeft - base + c.offsetWidth });
  const base = () => (scroller.firstElementChild?.offsetParent === scroller ? 0 : scroller.offsetLeft + scroller.clientLeft);
  const update = () => {
    const r = Rows.reach(extent());
    left.classList.toggle('off', !r.back);
    right.classList.toggle('off', !r.forward);
  };
  const pace = () => {
    const first = scroller.firstElementChild;
    if (!first || !scroller.clientWidth) return;
    const card = edges(first, base());
    const gap = parseFloat(getComputedStyle(scroller).columnGap) || 0;
    scroller.style.setProperty('--rise-step', `${Rows.riseStepMs(Rows.rowCards(card.end - card.start, gap, card.start, scroller.clientWidth)).toFixed(1)}ms`);
  };
  let goal = null; // Ziel einer laufenden Bewegung
  const page = (forward) => {
    const b = base();
    const to = Rows.target(forward, extent(goal ?? scroller.scrollLeft), Array.from(scroller.children, (c) => edges(c, b)));
    const glide = !reducedMotion() && Math.abs(to - scroller.scrollLeft) >= 1;
    goal = glide ? to : null;
    scroller.scrollTo({ left: to, behavior: glide ? 'smooth' : 'instant' });
  };
  left.addEventListener('click', () => page(false));
  right.addEventListener('click', () => page(true));
  scroller.addEventListener('scroll', update, { passive: true });
  scroller.addEventListener('scrollend', () => (goal = null));
  requestAnimationFrame(update);
  new ResizeObserver(() => {
    update();
    pace();
  }).observe(scroller);
  return h('div', { class: 'row-body' }, left, scroller, right);
}

/** Horizontale Reihe mit Pfeilen. Mit `render` baut die Reihe ihre Karten selbst (zum Beispiel die Anfrage-Karten von Seerr), sonst sind es Karten der Bibliothek. */
export function row(title, items, { variant = 'poster', href = null, onPlay, sub = '', render = null } = {}) {
  const scroller = h('div', { class: 'scroller' });
  items.forEach((it, i) => scroller.append(render ? render(it, i) : card(it, { variant, index: i, onPlay })));
  return h(
    'section',
    { class: 'row' },
    // Mit Ziel: der Titel selbst ist der Link, gefolgt von einem Pfeil (wie bei Apple TV)
    h('div', { class: 'row-head' }, href ? h('a', { class: 'row-title', href, 'aria-label': `${title} – ${t('action.all')}` }, h('h2', null, title), icon('chevron-right', 22)) : h('h2', null, title), sub ? h('span', { class: 'sub' }, sub) : null),
    rowBody(scroller)
  );
}

// ---------- Menues ----------

let openMenuState = null;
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
 * (nie ueber den Knopf hinaus), erst dann begrenzt das Fenster; passt es unten nicht, darueber. at: { x, y } legt es
 * wie ein Kontextmenue an den Mauszeiger (rechts unterhalb, sonst links bzw. oberhalb).
 */
function placePopover(el, anchor, { align = 'left', at = null } = {}) {
  const mw = el.offsetWidth;
  const mh = el.offsetHeight;
  if (at) {
    const left = at.x + mw > innerWidth - 10 ? at.x - mw : at.x;
    const top = at.y + mh > innerHeight - 10 ? at.y - mh : at.y;
    el.style.left = `${Math.max(10, Math.min(left, innerWidth - mw - 10))}px`;
    el.style.top = `${Math.max(10, Math.min(top, innerHeight - mh - 10))}px`;
    return;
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
  let left = align === 'right' ? byRight : byLeft;
  if (!fits(left) && fits(align === 'right' ? byLeft : byRight)) left = align === 'right' ? byLeft : byRight;
  left = Math.max(10, Math.min(left, innerWidth - mw - 10));
  let top = r.bottom + 8;
  if (top + mh > innerHeight - 10) top = Math.max(10, r.top - mh - 8);
  top = Math.max(10, Math.min(top, innerHeight - 10 - mh)); // passt es weder unter noch ueber den Anker, ganz an den Rand ruecken (nie unten aus dem Bild)
  el.style.left = `${left}px`;
  el.style.top = `${top}px`;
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
 * @param {{id?:any,label?:string,sub?:string|Node,selected?:boolean,header?:boolean,separator?:boolean,disabled?:boolean,icon?:string,danger?:boolean}[]} entries
 */
export function openMenu(anchor, entries, { onPick, align = 'left', minWidth = 200, maxWidth = 0, maxHeight = 360, columns = true, at = null } = {}) {
  closeMenu();
  if (!openPanelState?.el.contains(anchor)) closePanel(); // ein Menue aus einem Panel (Kontextmenue einer Zeile) laesst es offen, jedes andere schliesst es
  const paired = entries.some((e) => e.icon && typeof e.selected === 'boolean');
  // Die vordere Spalte (Haken oder Symbol) gibt es nur, wo ein Eintrag sie braucht (eine Wahl oder ein Symbol); sonst beginnt der Text am Rand
  const lead = entries.some((e) => e.icon || typeof e.selected === 'boolean');
  const viaPointer = lastInput === 'pointer';
  const el = h('div', { class: `menu${paired ? ' paired' : ''}`, role: 'menu', tabindex: '-1' });
  let active = -1;
  const buttons = [];
  for (const e of entries) {
    if (e.header) {
      // note: ein Satz ueber den Aktionen (Einzelheiten einer Anfrage), keine Gruppenueberschrift
      el.append(h('div', { class: `menu-head${e.note ? ' note' : ''}` }, e.label));
      continue;
    }
    if (e.separator) {
      el.append(h('div', { class: 'menu-sep', role: 'separator' }));
      continue;
    }
    const b = h(
      'button',
      {
        class: `menu-item${e.selected ? ' selected' : ''}${e.danger ? ' danger' : ''}`,
        type: 'button',
        role: 'menuitem',
        disabled: e.disabled,
        onclick: () => {
          closeMenu();
          onPick?.(e);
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
    if (e.next) b.setAttribute('aria-haspopup', e.next === 'dialog' ? 'dialog' : 'menu');
    buttons.push(b);
    el.append(b);
  }
  // Lange Listen (z. B. Genres) verteilen sich auf mehrere Spalten, statt zu scrollen.
  const perColumn = Math.max(6, Math.min(12, Math.floor((innerHeight - 140) / 46)));
  if (columns && entries.length > perColumn) {
    el.classList.add('multi');
    el.style.setProperty('--rows', String(Math.ceil(entries.length / Math.ceil(entries.length / perColumn))));
  }
  document.body.append(el);
  el.style.minWidth = `${Math.max(minWidth, at ? 0 : anchor.getBoundingClientRect().width)}px`;
  if (maxWidth) el.style.maxWidth = `${Math.max(maxWidth, minWidth)}px`;
  el.style.maxHeight = `${Math.min(maxHeight, innerHeight - 40)}px`;
  const place = () => placePopover(el, anchor, { align, at });
  place();
  requestAnimationFrame(place); // nach dem ersten Zeichnen noch einmal: Hoehe (umbrechende Eintraege) und Lage des Ankers (einblendende Seite) koennen sich dann geaendert haben
  const selectedIdx = buttons.findIndex((b) => b.classList.contains('selected'));
  const focusAt = (i) => {
    if (!buttons.length) return;
    active = (i + buttons.length) % buttons.length;
    buttons[active].focus();
    buttons[active].scrollIntoView({ block: 'nearest' });
  };
  // Maus und Tastatur teilen sich eine Hervorhebung: faehrt die Maus auf einen Eintrag, wandert der Fokus dorthin (sonst waere der zuerst fokussierte Eintrag weiter hervorgehoben
  // und zwei Eintraege leuchten zugleich); die Pfeiltasten gehen danach von diesem Eintrag aus
  buttons.forEach((b, i) =>
    b.addEventListener('pointermove', () => {
      if (active === i) return;
      active = i;
      b.focus({ preventScroll: true });
    })
  );
  const onDown = (ev) => {
    if (!el.contains(ev.target) && (at || !anchor.contains(ev.target))) closeMenu();
  };
  // Scrollt der Nutzer ausserhalb des Menues (Mausrad, Touchpad), schliesst es; nicht bei jedem "scroll" (auch eine Reihe, die sich von selbst an ihre Stelle
  // schiebt, oder ein Fokus, der etwas ins Bild holt, meldet eines, und das Menue ginge gleich nach dem Oeffnen wieder zu). Finger: pointerdown oben.
  const onWheel = (ev) => {
    if (!el.contains(ev.target)) closeMenu();
  };
  const onKey = (ev) => {
    if (ev.key === 'Escape') {
      ev.preventDefault();
      ev.stopPropagation();
      closeMenu();
    } else if (ev.key === 'ArrowDown' || ev.key === 'ArrowUp') {
      ev.preventDefault();
      // Noch kein Eintrag im Fokus (mit dem Zeiger geoeffnet): die erste Pfeiltaste geht zum gewaehlten bzw. ersten Eintrag
      focusAt(active < 0 ? Math.max(selectedIdx, 0) : active + (ev.key === 'ArrowDown' ? 1 : -1));
    }
  };
  document.addEventListener('pointerdown', onDown, true);
  document.addEventListener('keydown', onKey, true);
  document.addEventListener('wheel', onWheel, { capture: true, passive: true });
  window.addEventListener('resize', closeMenu);
  openMenuState = {
    el,
    anchor,
    at,
    off: () => {
      document.removeEventListener('pointerdown', onDown, true);
      document.removeEventListener('keydown', onKey, true);
      document.removeEventListener('wheel', onWheel, { capture: true });
      window.removeEventListener('resize', closeMenu);
    }
  };
  if (!at) markExpanded(anchor, true);
  requestAnimationFrame(() => {
    el.classList.add('open');
    if (viaPointer) el.focus({ preventScroll: true });
    else focusAt(selectedIdx >= 0 ? selectedIdx : 0);
  });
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

// ---------- Toasts ----------

export function toast(message, { type = 'info', action = null, duration = 4200, symbol = null } = {}) {
  let host = $('#toasts');
  if (!host) {
    host = h('div', { id: 'toasts', 'aria-live': 'polite' });
    document.body.append(host);
  }
  const mark = symbol ? icon(symbol, 20, 'toast-symbol') : null;
  mark?.setAttribute('aria-hidden', 'true');
  const el = h('div', { class: `toast ${type}` }, mark, h('span', { class: 'msg' }, message));
  if (action) {
    el.append(
      h(
        'button',
        {
          type: 'button',
          class: 'toast-action',
          onclick: () => {
            action.run();
            dismiss();
          }
        },
        action.label
      )
    );
  }
  let gone = false;
  const dismiss = () => {
    if (gone) return;
    gone = true;
    el.classList.remove('in');
    setTimeout(() => {
      el.remove();
      document.dispatchEvent(new CustomEvent('toast-change', { detail: { shown: false } }));
    }, 260);
  };
  host.append(el);
  // Die Hinweis-Kapsel unten (notice-capsule.js) weicht einem neuen Toast und wartet, bis keiner mehr steht
  document.dispatchEvent(new CustomEvent('toast-change', { detail: { shown: true } }));
  requestAnimationFrame(() => el.classList.add('in'));
  setTimeout(dismiss, duration);
  return dismiss;
}

/**
 * Eine Aktion erreichte den Server nicht (Apple `noteNotDone`): `what` sagt, was nicht geschah, der Hinweis kurz den Grund (trouble.js `notDone`). Eine
 * abgelaufene Anmeldung fuehrt zur Anmeldung wie ueberall (app.js `session-expired`).
 */
export function toastNotDone(what, e) {
  if (e?.status === 401) return void document.dispatchEvent(new CustomEvent('session-expired'));
  const n = notDone(what, e);
  toast(n.text, { type: 'error', symbol: n.symbol });
}

// ---------- Dialoge ----------

let openModalState = null;

/**
 * Modales Fenster ueber der Seite (Titel, Inhalt, Knoepfe). Escape und Klick neben das Fenster schliessen es (onCancel). Der Fokus bleibt darin (Tab springt im Kreis),
 * danach kehrt er zum vorherigen Element zurueck. actions: [{ label, variant, onclick(close), primary, disabled }]; gibt { close, el, buttons } zurueck.
 */
export function openModal({ title, body, actions = [], wide = false, onCancel = null, labelledBy = 'mdl-title' } = {}) {
  openModalState?.close();
  const previous = document.activeElement;
  const btns = actions.map((a) =>
    h('button', { type: 'button', class: `btn ${a.variant ?? 'glass'}${a.primary ? ' primary' : ''}`, disabled: a.disabled }, a.label)
  );
  const box = h(
    'div',
    { class: `mdl${wide ? ' wide' : ''}`, role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': labelledBy },
    h('h2', { class: 'mdl-title', id: labelledBy }, title),
    h('div', { class: 'mdl-body' }, body),
    actions.length ? h('div', { class: 'mdl-actions' }, btns) : null
  );
  const scrim = h('div', { class: 'mdl-scrim' }, box);
  let closed = false;
  const close = () => {
    if (closed) return;
    closed = true;
    document.removeEventListener('keydown', onKey, true);
    scrim.classList.add('closing');
    setTimeout(() => scrim.remove(), 160);
    if (openModalState?.el === scrim) openModalState = null;
    try {
      previous?.focus?.();
    } catch {
      /* Element schon weg */
    }
  };
  const cancel = () => {
    close();
    onCancel?.();
  };
  function onKey(e) {
    if (e.key === 'Escape') {
      e.preventDefault();
      e.stopPropagation();
      cancel();
    } else if (e.key === 'Tab') {
      const items = [...box.querySelectorAll('button:not([disabled]), input:not([disabled]), textarea:not([disabled]), select:not([disabled]), a[href]')];
      if (!items.length) return;
      const first = items[0];
      const last = items[items.length - 1];
      if (e.shiftKey && document.activeElement === first) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && (document.activeElement === last || !box.contains(document.activeElement))) {
        e.preventDefault();
        first.focus();
      }
    }
  }
  actions.forEach((a, i) => btns[i].addEventListener('click', () => a.onclick?.(close)));
  scrim.addEventListener('pointerdown', (e) => {
    if (e.target === scrim) cancel();
  });
  document.addEventListener('keydown', onKey, true);
  document.body.append(scrim);
  openModalState = { el: scrim, close, cancel };
  // Fokus: das erste Eingabefeld, sonst der vorgesehene Knopf (bei gefaehrlichen Aktionen der Abbrechen-Knopf)
  requestAnimationFrame(() => (box.querySelector('input, textarea, select') ?? btns.find((_, i) => actions[i].focus) ?? btns.at(-1))?.focus());
  return { close, el: box, buttons: btns };
}

/** Schliesst ein offenes Fenster wie "Abbrechen" (eine Rueckfrage antwortet dann mit Nein): wenn die App von aussen eine andere Seite oeffnet (Mitteilung des Systems). */
export function dismissModal() {
  openModalState?.cancel?.();
}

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

export function button(label, { variant = 'ghost', iconName = null, onclick, cls = '', title } = {}) {
  return h('button', { type: 'button', class: `btn ${variant} ${cls}`.trim(), onclick, title }, iconName ? icon(iconName, 18) : null, label ? h('span', null, label) : null);
}

/** Segmentleiste; small: kompakte Form fuer Werkzeugleisten neben kleinen Knoepfen (.btn.sm), gleich hoch wie diese (app.css .segmented.sm). */
export function segmented(options, value, onChange, { small = false } = {}) {
  const wrap = h('div', { class: `segmented${small ? ' sm' : ''}`, role: 'radiogroup' });
  const thumb = h('span', { class: 'seg-thumb' });
  wrap.append(thumb);
  const btns = options.map((o) => {
    const b = h('button', { type: 'button', class: `seg${o.value === value ? ' on' : ''}`, role: 'radio', 'aria-checked': o.value === value, onclick: () => select(o.value) }, o.label);
    wrap.append(b);
    return b;
  });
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
    btns.forEach((b, i) => {
      const on = options[i].value === v;
      b.classList.toggle('on', on);
      b.setAttribute('aria-checked', on);
    });
    place();
    onChange(v);
  }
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

export function toggle(value, onChange, label = '') {
  const b = h('button', { type: 'button', class: `switch${value ? ' on' : ''}`, role: 'switch', 'aria-checked': String(!!value), 'aria-label': label }, h('i'));
  b.addEventListener('click', () => {
    const on = !b.classList.contains('on');
    b.classList.toggle('on', on);
    b.setAttribute('aria-checked', on);
    onChange(on);
  });
  return b;
}

export function slider({ min, max, step = 1, value, onInput, format = (v) => v }) {
  const out = h('output', null, String(format(value)));
  const input = h('input', { type: 'range', min, max, step, value });
  const paint = () => input.style.setProperty('--fill', `${((input.value - min) / (max - min)) * 100}%`);
  input.addEventListener('input', () => {
    out.textContent = String(format(+input.value));
    paint();
    onInput(+input.value);
  });
  paint();
  return h('div', { class: 'slider' }, input, out);
}
