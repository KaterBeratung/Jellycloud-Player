import { t } from './i18n.js';
import { capsuleShown, showCapsule } from './capsule.js';
import { splashActive, afterSplash } from './splash.js';
import { showNotices } from './notices-panel.js';
import { navigate } from './router.js';
import { state, updateSettings } from './state.js';
import { notices, newsAnnounced } from './notices.js';

/**
 * Hinweise, die auf ihren Moment warten (Apple NoticeCapsule, Build 115.9/115.10); gezeigt werden sie in der Kapsel aller Hinweise (capsule.js):
 * - "Verbunden über <Adresse> (intern|extern)": nach dem Start der App, nach einem Profilwechsel und wenn die App selbst die Adresse wechselt, nur
 *   fuer Profile mit zweiter Adresse. Regeln (src/shared/server-addresses.js noticeStep/keepsNotice, wie Apple BottomCapsule): er wartet auf das Ende
 *   der Startanimation und auf einen anderen Hinweis; steht "Auf diesem Gerät fortsetzen" oder spielt der Player, entfaellt er.
 * - "Neu: <Neuerung>" (· +N): einmal je Profil und Update, wenn es Neuerungen der App gibt (notices.announce, src/shared/app-news.js); ein Klick oeffnet
 *   die Mitteilungen. Sie entfaellt nie, bevor sie erschien (AppNews.capsuleStep): sie wartet auf den Aufbau der Oberflaeche, die Startanimation, einen
 *   anderen Hinweis, "Verbunden über …" (der zuerst kommt), "Auf diesem Gerät fortsetzen" und den geschlossenen Player.
 * - "Aktualisiert auf Version …": einmal nach einem Update, nur ohne "Neu: …" (je Ereignis eine Meldung, die ausfuehrlichere).
 * - "Version … ist verfügbar" mit "Anzeigen": einmal je Version (gemerkt in den Einstellungen), nach denselben Regeln wie "Neu: …" und nur bei sichtbarem
 *   Fenster; danach bleibt der Punkt am Profil. Auf der Info-Seite steht das Ergebnis ohnehin, dort gilt die Version gleich als gemeldet.
 * Eine sichtbare Kapsel dieser Arten weicht "Auf diesem Gerät fortsetzen" und dem Player. Eine Adresse ist kein Wort: der Text bricht nach Punkten und
 * Schraegstrichen um, der Port bleibt ganz (Umbruchstellen ohne Breite, nur im Bild; der Bildschirmleser bekommt den Text ohne sie). Nicht auf dem
 * Fernseher (dort gibt es diese Kapseln nicht).
 */
const Addresses = window.JCServerAddresses;
const News = window.JCAppNews;
const root = document.documentElement;

let shown = null; // Ausblenden der sichtbaren Kapsel, wenn sie eine von diesen ist
let pending = null; // bereitgestellter Hinweis "Verbunden über …", bis er erscheinen darf
let pendingNews = null; // { key, ids } der ausstehenden Kapsel "Neu: …"
let announcedKey = null; // Profil und Kennungen der zuletzt gezeigten Kapsel "Neu: …" (nie zweimal, auch wenn die Rueckseite nicht antwortet)
let greeted = false; // nach einem Update ist gemeldet, dass es installiert ist
let announcedVersion = null; // Update, das in diesem Lauf schon gemeldet wurde
let held = true; // die Oberflaeche baut sich auf (Start, Profilwechsel): alles ausser der Adresse wartet, bis shellReady() kommt
let epoch = 0; // zaehlt jeden Aufbau (clearNotices)
let watching = false;
let waitingForSplash = false;

const playing = () => root.classList.contains('playing') || root.classList.contains('is-starting');
const handoff = () => root.hasAttribute('data-handoff');

function watch() {
  if (watching) return;
  watching = true;
  // Player, Startanimation (Klassen) und "Auf diesem Gerät fortsetzen" (data-handoff, handoff.js) aendern sich am Wurzelelement
  new MutationObserver(evaluate).observe(root, { attributes: true, attributeFilter: ['class', 'data-handoff'] });
  document.addEventListener('capsule-gone', evaluate);
  document.addEventListener('visibilitychange', evaluate);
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

function show(notice) {
  shown = showCapsule({ ...notice, onHide: () => (shown = null) });
}

/** Wendet die Regeln an: eine sichtbare Kapsel weicht, ein bereitgestellter Hinweis erscheint, wartet oder entfaellt; danach die uebrigen der Reihe nach. */
function evaluate() {
  if (shown && !Addresses.keepsNotice({ handoff: handoff(), playing: playing() })) shown();
  if (pending) {
    const step = Addresses.noticeStep({ splash: splashActive(), otherNotice: capsuleShown(), handoff: handoff(), playing: playing() });
    if (step === 'drop') pending = null;
    else if (step === 'show') {
      const next = pending;
      pending = null;
      show(next);
    } else waitForSplash();
  }
  const version = updateDue();
  const greeting = state.justUpdated && !greeted;
  if (held || (!pendingNews && !greeting && !version)) return;
  const step = News.capsuleStep({ splash: splashActive(), otherNotice: capsuleShown(), addressPending: News.addressPending({ notice: !!pending }), handoff: handoff(), playing: playing() });
  if (step !== 'show') return waitForSplash();
  if (pendingNews) showNews();
  else if (greeting) show({ text: t('upd.done', { v: state.appVersion }), symbol: 'check' });
  else return showUpdate(version);
  greeted = true;
}

function showNews() {
  const { key, ids } = pendingNews;
  pendingNews = null;
  const title = t(`news.${News.byId(ids[0]).key}.title`);
  announcedKey = key;
  show({ text: ids.length > 1 ? t('news.capsuleMore', { title, n: ids.length - 1 }) : t('news.capsule', { title }), symbol: 'sparkle', open: showNotices, hint: t('news.capsuleHint') });
  newsAnnounced(); // die Rueckseite merkt es: fuer diese Lieferung kommt sie nicht wieder, auch nicht nach einem Neustart
}

/** Version eines gefundenen Updates, das noch niemand gemeldet hat; sonst null. */
function updateDue() {
  const u = state.update;
  return u?.status === 'available' && u.version !== announcedVersion && u.version !== state.settings?.general?.updateSeen ? u.version : null;
}

function showUpdate(version) {
  if (document.visibilityState !== 'visible') return; // unsichtbar waere sie verbraucht; die Rueckkehr des Fensters fragt wieder
  announcedVersion = version;
  updateSettings({ general: { updateSeen: version } }).catch(() => {});
  if (location.hash.startsWith('#/settings/about')) return;
  show({ text: t('upd.found', { v: version }), symbol: 'download', action: { label: t('upd.show'), run: () => navigate('/settings/about') } });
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
document.addEventListener('update-state', evaluate);

/**
 * Stellt "Verbunden über …" fuer die Adresse bereit, ueber die die App gerade verbunden ist (Apple AppModel.announceAddress); nur fuer Profile mit
 * zweiter Adresse und nicht auf dem Fernseher.
 */
export function announceAddress({ used, primary, alternate }) {
  if (root.dataset.form === 'tv') return;
  const n = Addresses.notice(used, primary, alternate);
  if (!n) return;
  const text = t(n.kind === 'internal' ? 'addr.internal' : 'addr.external', { address: n.address });
  pending = { text, label: text.replace(n.address, Addresses.breakable(n.address)), symbol: n.kind === 'internal' ? 'house-fill' : 'globe' };
  watch();
  evaluate();
}

/**
 * Profilwechsel, Abmelden, Neuaufbau: ein Hinweis spricht vom vorigen Stand und geht (Apple: notice und addressNotice werden nil). Alles andere wartet bis
 * shellReady() (die ausstehenden Neuerungen bleiben bei der Rueckseite und kommen dann wieder).
 */
export function clearNotices() {
  pending = null;
  pendingNews = null;
  held = true;
  shown?.();
  return ++epoch;
}

/**
 * Die Oberflaeche steht (nach dem Aufbau, die Adresse ist geprueft und ein Hinweis "Verbunden über …" bereitgestellt, der Stand der Mitteilungen des
 * Profils gelesen): die uebrigen Hinweise duerfen kommen. `token` aus clearNotices(): ein Aufbau, den ein neuerer abgeloest hat, gibt nichts frei.
 */
export function shellReady(token) {
  if (token !== epoch) return;
  held = false;
  watch();
  syncNews();
  evaluate();
}
