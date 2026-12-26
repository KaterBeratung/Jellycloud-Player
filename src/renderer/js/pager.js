/* Waagerechte Flaechen mit Pfeilen (Apple 147.2, wie am Mac: Pfeile statt Scrollleiste, an jeder Reihe, die man sonst nur mit einem waagerechten Mausrad
   bewegen koennte). Benutzt von den Kartenreihen (ui.js, rowBody), den Staffeln der Detailseite und den Staffeln der Folgenliste im Player (tabRow).
   Das Aussehen steht in app.css und player.css (.row-body, .arrow, .tabs-body), die Regeln in src/shared/card-rows.js. */
import { h, icon, onTabInto } from './dom.js';
import { reducedMotion } from './motion.js';

const Rows = window.JCCardRows;

/**
 * Legt die Pfeile links und rechts ueber `scroller`: sichtbar nur beim Zeigen auf die Reihe und nur in die Richtung, in die es weitergeht (CSS .row-body,
 * .arrow.off); am Ende der Reihe ist der Pfeil fort und nimmt keinen Klick an. Ein Klick blaettert an Kartenkanten; ein zweiter waehrend der Bewegung geht
 * von ihrem Ziel weiter. Bei "Bewegung reduzieren" ohne Gleiten.
 * Die Pfeile sind eine Hilfe fuer die Maus: mit der Tastatur und dem Bildschirmleser geht man die Karten selbst durch (der Fokus holt jede ins Bild);
 * sonst stuende der Fokus auf einem unsichtbaren Knopf (Plan P23, B3).
 * @param {{ names: { back: string, forward: string }, glyph?: number, onSize: () => void }} o names: Beschriftung der Pfeile (App und Player haben
 *   eigene Texte); glyph: Groesse des Zeichens im Pfeil; onSize: die Flaeche hat eine neue Groesse (auch zum ersten Mal, vor dem ersten Bild)
 */
export function pager(scroller, { names, glyph = 22, onSize }) {
  const arrow = (side, name) => h('button', { class: `arrow ${side}`, type: 'button', 'aria-label': name, tabindex: '-1', 'aria-hidden': 'true' }, icon(`chevron-${side}`, glyph));
  const left = arrow('left', names.back);
  const right = arrow('right', names.forward);
  const extent = (offset = scroller.scrollLeft) => ({ offset, viewport: scroller.clientWidth, content: scroller.scrollWidth });
  // Kanten aus dem Layout, nicht aus dem Bild: Neigung, Hebung und Auftritt der Karten verschieben sie nicht
  const base = () => (scroller.firstElementChild?.offsetParent === scroller ? 0 : scroller.offsetLeft + scroller.clientLeft);
  const edges = (c, from = base()) => ({ start: c.offsetLeft - from, end: c.offsetLeft - from + c.offsetWidth });
  const update = () => {
    const r = Rows.reach(extent());
    left.classList.toggle('off', !r.back);
    right.classList.toggle('off', !r.forward);
  };
  let goal = null; // Ziel einer laufenden Bewegung
  const ahead = () => extent(goal ?? scroller.scrollLeft); // Stand, von dem die naechste Bewegung ausgeht
  /** So viel verdecken die Pfeile an den Raendern der Flaeche (CSS scroll-padding-right; ohne Angabe nichts). */
  const cover = () => parseFloat(getComputedStyle(scroller).scrollPaddingRight) || 0;
  const moveTo = (to, { still = false } = {}) => {
    const glide = !still && !reducedMotion() && Math.abs(to - scroller.scrollLeft) >= 1;
    goal = glide ? to : null;
    scroller.scrollTo({ left: to, behavior: glide ? 'smooth' : 'instant' });
  };
  const page = (forward) => {
    const from = base();
    moveTo(Rows.target(forward, ahead(), Array.from(scroller.children, (c) => edges(c, from)), cover()));
  };
  left.addEventListener('click', () => page(false));
  right.addEventListener('click', () => page(true));
  // Mit der Tabulatortaste auf eine angeschnittene Karte: blaettern wie mit dem Pfeil. Ein kleinerer Schritt, der nicht an einer Kante endet, rastete zurueck
  onTabInto(scroller, (el) => {
    const card = Array.from(scroller.children).find((c) => c.contains(el));
    if (!card) return;
    const { start, end } = edges(card);
    const { offset, viewport } = ahead();
    if (end > offset + viewport - cover() + Rows.SLACK) page(true);
    else if (start < offset + cover() - Rows.SLACK) page(false);
  });
  scroller.addEventListener('scroll', update, { passive: true });
  scroller.addEventListener('scrollend', () => (goal = null));
  requestAnimationFrame(update);
  new ResizeObserver(() => {
    onSize();
    update();
  }).observe(scroller);
  return { el: h('div', { class: 'row-body' }, left, scroller, right), edges, ahead, cover, moveTo, update };
}

/**
 * Eine Reiterzeile, die breiter sein kann als ihr Platz (Staffeln), mit denselben Pfeilen wie die Kartenreihen, kleiner (CSS .tabs-body; seit 1.2.110). Der
 * gewaehlte Reiter (.on) steht immer ganz im Bild und frei von den Pfeilen: gleich beim Oeffnen und nach einer neuen Breite ohne Bewegung, nach einer Wahl
 * gleitet er herein (reveal()). Von Hand weitergeblaettert bleibt die Zeile, wo sie ist.
 * @param {{ back: string, forward: string }} names Beschriftung der Pfeile
 * @returns {{ el: HTMLElement, reveal: () => void, update: () => void }} update(): es sind andere Reiter (die Pfeile folgen)
 */
export function tabRow(tabs, names) {
  const show = (still) => {
    const on = tabs.querySelector(':scope > .on');
    if (!on || !tabs.clientWidth) return; // noch nicht im Dokument: onSize holt es nach
    const from = body.ahead();
    const to = Rows.reveal(from, body.edges(on), Math.max(body.edges(tabs.firstElementChild).start, body.cover()));
    if (Math.abs(to - from.offset) >= 1) body.moveTo(to, { still });
  };
  const body = pager(tabs, { names, glyph: 18, onSize: () => show(true) });
  body.el.classList.add('tabs-body');
  return { el: body.el, reveal: () => show(false), update: body.update };
}
