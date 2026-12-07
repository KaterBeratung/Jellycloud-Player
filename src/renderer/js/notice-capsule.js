import { h, icon } from './dom.js';
import { t } from './i18n.js';
import { splashActive, afterSplash } from './splash.js';
import { navigate } from './router.js';
import { state } from './state.js';
import { notices, newsAnnounced } from './notices.js';

/**
 * Kurzer Hinweis unten in einer Glas-Kapsel (Apple NoticeCapsule, Build 115.9/115.10): Form, Breite und Platz von "Auf diesem Gerät fortsetzen"
 * (handoff.js), ein Bedienelement ueber dem Inhalt, das nichts schiebt. Zwei Arten:
 * - "Verbunden über <Adresse> (intern|extern)": nach dem Start der App, nach einem Profilwechsel und wenn die App selbst die Adresse wechselt, nur
 *   fuer Profile mit zweiter Adresse. Regeln (src/shared/server-addresses.js noticeStep/keepsNotice, wie Apple BottomCapsule): er wartet auf das Ende
 *   der Startanimation und auf einen anderen Hinweis (Toast); steht "Auf diesem Gerät fortsetzen" oder spielt der Player, entfaellt er.
 * - "Neu: <Neuerung>" (· +N): einmal je Profil und Update, wenn es Neuerungen der App gibt (notices.announce, src/shared/app-news.js); ein Klick oeffnet
 *   die Mitteilungen. Sie entfaellt nie, bevor sie erschien (AppNews.capsuleStep): sie wartet auf den Aufbau der Oberflaeche, die Startanimation, einen
 *   anderen Hinweis, "Verbunden über …" (der zuerst kommt), "Auf diesem Gerät fortsetzen" und den geschlossenen Player.
 * Fuer beide: vier Sekunden oder ein Klick; der Bildschirmleser liest sie vor (role=status). Eine sichtbare Kapsel weicht "Auf diesem Gerät
 * fortsetzen" und dem Player; ein neuer Toast verdraengt sie (bei Apple ersetzt ein neuer Hinweis den alten; beide staenden sonst an derselben Stelle).
 * Eine Adresse ist kein Wort: der Text bricht nach Punkten und Schraegstrichen um, der Port bleibt ganz (Umbruchstellen ohne Breite, nur im Bild; der
 * Bildschirmleser bekommt den Text ohne sie). Nicht auf dem Fernseher (dort gibt es keine Kapsel).
 */
const Addresses = window.JCServerAddresses;
const News = window.JCAppNews;
const SHOW_MS = 4000;
const root = document.documentElement;

let host = null; // Bereich fuer den Bildschirmleser (bleibt stehen, damit eine neue Kapsel als Aenderung angesagt wird)
let shown = null; // { el, timer } der sichtbaren Kapsel
let pending = null; // bereitgestellter Hinweis "Verbunden über …", bis er erscheinen darf
let pendingNews = null; // { key, ids } der ausstehenden Kapsel "Neu: …"
let announcedKey = null; // Profil und Kennungen der zuletzt gezeigten Kapsel "Neu: …" (nie zweimal, auch wenn die Rueckseite nicht antwortet)
let held = true; // die Oberflaeche baut sich auf (Start, Profilwechsel): "Neu: …" wartet, bis shellReady() kommt
let epoch = 0; // zaehlt jeden Aufbau (clearNotices)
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

/** Wartet auf das Ende der Startanimation und wendet die Regeln dann erneut an. */
function waitForSplash() {
  if (!splashActive() || waitingForSplash) return;
  waitingForSplash = true;
  afterSplash(() => {
    waitingForSplash = false;
    evaluate();
  });
}

/** Wendet die Regeln an: sichtbare Kapsel weicht, bereitgestellter Hinweis erscheint, wartet oder entfaellt; danach "Neu: …". */
function evaluate() {
  if (shown && !Addresses.keepsNotice({ handoff: handoff(), playing: playing() })) hide();
  if (pending) {
    const step = Addresses.noticeStep({ splash: splashActive(), otherNotice: !!shown || toastShown(), handoff: handoff(), playing: playing() });
    if (step === 'drop') pending = null;
    else if (step === 'show') {
      const next = pending;
      pending = null;
      show(next);
    } else waitForSplash();
  }
  if (!pendingNews || held) return;
  const step = News.capsuleStep({ splash: splashActive(), otherNotice: !!shown || toastShown(), addressPending: News.addressPending({ notice: !!pending }), handoff: handoff(), playing: playing() });
  if (step !== 'show') return waitForSplash();
  const { key, ids } = pendingNews;
  pendingNews = null;
  const first = News.byId(ids[0]);
  if (!first) return;
  const title = t(`news.${first.key}.title`);
  announcedKey = key;
  show({ text: ids.length > 1 ? t('news.capsuleMore', { title, n: ids.length - 1 }) : t('news.capsule', { title }), symbol: 'sparkle', opens: true });
  newsAnnounced(); // die Rueckseite merkt es: fuer diese Lieferung kommt sie nicht wieder, auch nicht nach einem Neustart
}

/** Uebernimmt die ausstehenden Neuerungen der Rueckseite (notices.announce) als Kapsel "Neu: …", einmal je Profil und Lieferung. */
function syncNews() {
  if (root.dataset.form === 'tv' || !News) return;
  const ids = notices.announce.filter((id) => News.byId(id));
  if (!ids.length) {
    pendingNews = null;
    return;
  }
  // Ein Profilwechsel meldet den Stand des neuen Profils, bevor die Oberflaeche fuer es steht: dann wartet sie (shellReady fragt wieder)
  if (!notices.profile || notices.profile !== state.activeServerId) return;
  const key = `${notices.profile}|${ids.join(',')}`;
  if (key === announcedKey || key === pendingNews?.key) return;
  pendingNews = { key, ids };
  watch();
  evaluate();
}
document.addEventListener('notices-changed', syncNews);

function show({ text, symbol, address, opens = false }) {
  if (!host) {
    host = h('div', { class: 'notice-cap-host', role: 'status', 'aria-live': 'polite' });
    document.body.append(host);
  }
  const label = address && text.includes(address) ? text.replace(address, Addresses.breakable(address)) : text;
  // Das Glas traegt der Rahmen, der Knopf darin gibt beim Druecken nach (wie handoff.js)
  const btn = h(
    'button',
    { type: 'button', class: 'notice-cap-btn', 'aria-label': text, 'aria-description': t(opens ? 'news.capsuleHint' : 'notice.dismiss') },
    h('span', { class: 'notice-cap-icon', 'aria-hidden': 'true' }, icon(symbol, 20)),
    h('span', { class: 'notice-cap-text', 'aria-hidden': 'true' }, label)
  );
  btn.addEventListener('click', () => {
    hide();
    if (opens) navigate('/notifications');
  });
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

/**
 * Profilwechsel, Abmelden, Neuaufbau: ein Hinweis spricht vom vorigen Stand und geht (Apple: notice und addressNotice werden nil). "Neu: …" wartet bis
 * shellReady() (die ausstehenden Neuerungen bleiben bei der Rueckseite und kommen dann wieder).
 */
export function clearNotices() {
  pending = null;
  pendingNews = null;
  held = true;
  hide();
  return ++epoch;
}

/**
 * Die Oberflaeche steht (nach dem Aufbau, die Adresse ist geprueft und ein Hinweis "Verbunden über …" bereitgestellt, der Stand der Mitteilungen des
 * Profils gelesen): "Neu: …" darf kommen. `token` aus clearNotices(): ein Aufbau, den ein neuerer abgeloest hat, gibt nichts frei.
 */
export function shellReady(token) {
  if (token !== epoch) return;
  held = false;
  syncNews();
  evaluate();
}
