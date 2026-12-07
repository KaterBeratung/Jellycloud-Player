import { h, icon } from './dom.js';
import { t } from './i18n.js';
import { splashActive, afterSplash } from './splash.js';

/**
 * Kurzer Hinweis unten in einer Glas-Kapsel (Apple NoticeCapsule, Build 115.9): Form, Breite und Platz von "Auf diesem Gerät fortsetzen"
 * (handoff.js), ein Bedienelement ueber dem Inhalt, das nichts schiebt. Bisher steht hier nur "Verbunden über <Adresse> (intern|extern)": nach
 * dem Start der App, nach einem Profilwechsel und wenn die App selbst die Adresse wechselt, nur fuer Profile mit zweiter Adresse.
 * - Der Hinweis geht nach vier Sekunden von selbst oder mit einem Klick; der Bildschirmleser liest ihn vor (role=status).
 * - Regeln (src/shared/server-addresses.js noticeStep/keepsNotice, wie Apple BottomCapsule): er wartet auf das Ende der Startanimation und auf
 *   einen anderen Hinweis (Toast); steht "Auf diesem Gerät fortsetzen" oder spielt der Player, entfaellt er; ein schon sichtbarer weicht beiden.
 *   Ein neuer Toast verdraengt ihn (bei Apple ersetzt ein neuer Hinweis den alten; beide staenden sonst an derselben Stelle).
 * - Eine Adresse ist kein Wort: der Text bricht nach Punkten und Schraegstrichen um, der Port bleibt ganz (Umbruchstellen ohne Breite, nur im Bild;
 *   der Bildschirmleser bekommt den Text ohne sie). Nicht auf dem Fernseher (dort gibt es keine Kapsel).
 */
const Addresses = window.JCServerAddresses;
const SHOW_MS = 4000;
const root = document.documentElement;

let host = null; // Bereich fuer den Bildschirmleser (bleibt stehen, damit eine neue Kapsel als Aenderung angesagt wird)
let shown = null; // { el, timer } der sichtbaren Kapsel
let pending = null; // bereitgestellter Hinweis, bis er erscheinen darf
let watching = false;
let waitingForSplash = false;

const playing = () => root.classList.contains('playing') || root.classList.contains('is-starting');
const handoff = () => root.hasAttribute('data-handoff');
const toastShown = () => !!document.querySelector('#toasts .toast');

function watch() {
  if (watching) return;
  watching = true;
  // Player, Startanimation (Klassen) und "Auf diesem Gerät fortsetzen" (data-handoff, handoff.js) aendern sich am Wurzelelement
  new MutationObserver(evaluate).observe(root, { attributes: true, attributeFilter: ['class', 'data-handoff'] });
  document.addEventListener('toast-change', (e) => {
    if (e.detail?.shown) hide(); // ein neuer Hinweis verdraengt die Kapsel
    evaluate();
  });
}

/** Wendet die Regeln an: sichtbare Kapsel weicht, bereitgestellter Hinweis erscheint, wartet oder entfaellt. */
function evaluate() {
  if (shown && !Addresses.keepsNotice({ handoff: handoff(), playing: playing() })) hide();
  if (!pending) return;
  const step = Addresses.noticeStep({ splash: splashActive(), otherNotice: !!shown || toastShown(), handoff: handoff(), playing: playing() });
  if (step === 'drop') pending = null;
  else if (step === 'show') {
    const next = pending;
    pending = null;
    show(next);
  } else if (splashActive() && !waitingForSplash) {
    waitingForSplash = true;
    afterSplash(() => {
      waitingForSplash = false;
      evaluate();
    });
  }
}

function show({ text, symbol, address }) {
  if (!host) {
    host = h('div', { class: 'notice-cap-host', role: 'status', 'aria-live': 'polite' });
    document.body.append(host);
  }
  const label = address && text.includes(address) ? text.replace(address, Addresses.breakable(address)) : text;
  // Das Glas traegt der Rahmen, der Knopf darin gibt beim Druecken nach (wie handoff.js)
  const btn = h(
    'button',
    { type: 'button', class: 'notice-cap-btn', 'aria-label': text, 'aria-description': t('notice.dismiss') },
    h('span', { class: 'notice-cap-icon', 'aria-hidden': 'true' }, icon(symbol, 20)),
    h('span', { class: 'notice-cap-text', 'aria-hidden': 'true' }, label)
  );
  btn.addEventListener('click', () => hide());
  const el = h('div', { class: 'notice-cap' }, btn);
  host.append(el);
  const mine = { el, timer: setTimeout(() => shown === mine && hide(), SHOW_MS) };
  shown = mine;
  requestAnimationFrame(() => shown === mine && el.classList.add('in'));
}

function hide() {
  if (!shown) return;
  const { el, timer } = shown;
  shown = null;
  clearTimeout(timer);
  el.classList.remove('in');
  el.inert = true; // eine ausblendende Kapsel nimmt keinen Klick mehr an
  setTimeout(() => el.remove(), 260);
  evaluate(); // ein wartender Hinweis darf jetzt
}

/**
 * Stellt "Verbunden über …" fuer die Adresse bereit, ueber die die App gerade verbunden ist (Apple AppModel.announceAddress); nur fuer Profile mit
 * zweiter Adresse und nicht auf dem Fernseher.
 */
export function announceAddress({ used, primary, alternate }) {
  if (root.dataset.form === 'tv') return;
  const n = Addresses.notice(used, primary, alternate);
  if (!n) return;
  pending = { text: t(n.kind === 'internal' ? 'addr.internal' : 'addr.external', { address: n.address }), symbol: n.kind === 'internal' ? 'house-fill' : 'globe', address: n.address };
  watch();
  evaluate();
}

/** Profilwechsel, Abmelden, Neuaufbau: ein Hinweis spricht vom vorigen Stand und geht (Apple: notice und addressNotice werden nil). */
export function clearNotices() {
  pending = null;
  hide();
}
