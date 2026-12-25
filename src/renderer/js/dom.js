import { iconSvg } from './icons.js';

function append(el, children) {
  for (const c of children.flat(Infinity)) {
    if (c === null || c === undefined || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
}

/**
 * Erzeugt DOM-Elemente. Texte werden nie als HTML interpretiert (Schutz vor Server-Metadaten mit Markup). Ein Wahrheitswert setzt das Attribut oder laesst es
 * weg; bei den Angaben fuer die Bedienungshilfen (aria-*) steht er als Wort da: ohne Wert oder ganz ohne Angabe liest sie ein Bildschirmleser nicht.
 */
export function h(tag, attrs, ...children) {
  const el = document.createElement(tag);
  if (attrs) {
    for (const [k, raw] of Object.entries(attrs)) {
      const v = typeof raw === 'boolean' && k.startsWith('aria-') ? String(raw) : raw;
      if (v === undefined || v === null || v === false) continue;
      if (k === 'class') el.className = v;
      else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
      else if (k === 'dataset') Object.assign(el.dataset, v);
      else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
      else if (v === true) el.setAttribute(k, '');
      else el.setAttribute(k, String(v));
    }
  }
  append(el, children);
  return el;
}

export const $ = (sel, root = document) => root.querySelector(sel);

/** Icon als <span class="ico"> (SVG stammt ausschliesslich aus icons.js). */
export function icon(name, size = 20, cls = '') {
  const s = document.createElement('span');
  s.className = `ico ${cls}`.trim();
  s.innerHTML = iconSvg(name, size);
  return s;
}

/** Was die Tabulatortaste unter root erreicht, in ihrer Reihenfolge. */
export const tabStops = (root) =>
  [...root.querySelectorAll('a[href], button, input, textarea, select, [tabindex]')].filter((el) => !el.disabled && el.tabIndex >= 0 && !el.closest('[inert]') && el.getClientRects().length > 0);

let tabbing = false; // die Tabulatortaste versetzt gerade den Fokus (der Browser tut es, gleich nachdem die Taste gemeldet ist)
document.addEventListener(
  'keydown',
  (e) => {
    if (e.key !== 'Tab') return;
    tabbing = true;
    setTimeout(() => (tabbing = false));
  },
  true
);

/**
 * Ruft reveal(element), wenn die Tabulatortaste den Fokus auf ein Element in root bringt. Der Browser rollt dabei nur zu einem, das ganz ausserhalb liegt; ein
 * angeschnittenes laesst er, wo es ist. Nur bei dieser Taste: nach einem Klick, und wo die App den Fokus selbst zurueckgibt (Zurueck, Menue zu, Liste neu
 * gezeichnet), bleibt die Seite stehen. Erst im naechsten Bild, nach dem Rollen des Browsers.
 */
export function onTabInto(root, reveal) {
  root.addEventListener('focusin', (e) => {
    if (tabbing) requestAnimationFrame(() => reveal(e.target));
  });
}

/** Setzt die Kinder von host in diese Folge, ohne stehende Elemente herauszunehmen (neu eingesetzt begaennen ihre Karten den Auftritt von vorn). */
export function arrange(host, nodes) {
  const stay = new Set(nodes);
  for (const n of [...host.childNodes]) if (!stay.has(n)) n.remove();
  let cur = host.firstChild;
  for (const n of nodes) {
    if (n === cur) cur = cur.nextSibling;
    else host.insertBefore(n, cur);
  }
}

/**
 * Ersetzt den Inhalt von host. Stand der Fokus darin, bekommt ihn danach dasselbe Bedienelement des neuen Inhalts: gesucht in der Zeile mit demselben
 * data-key, sonst an derselben Stelle. Listen, die sich nach jeder Aenderung neu zeichnen, verloeren ihn sonst, und die Tastatur finge oben auf der Seite an.
 */
export function replaceKeepingFocus(host, ...nodes) {
  const active = document.activeElement;
  const inside = !!active && active !== host && host.contains(active);
  const keyed = inside ? active.closest('[data-key]') : null;
  const from = keyed && keyed !== host && host.contains(keyed) ? keyed : host;
  const path = [];
  for (let el = inside ? active : from; el !== from; el = el.parentElement) path.unshift([...el.parentElement.children].indexOf(el));
  host.replaceChildren(...nodes);
  if (!inside) return;
  const root = from === host ? host : [...host.querySelectorAll('[data-key]')].find((el) => el.dataset.key === from.dataset.key);
  if (!root) return;
  const stops = root.matches('a[href], button, [tabindex]') ? [root, ...tabStops(root)] : tabStops(root);
  const same = path.reduce((el, i) => el?.children[i], root);
  (stops.includes(same) ? same : stops[0])?.focus({ preventScroll: true });
}
