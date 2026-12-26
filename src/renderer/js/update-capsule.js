import { h, icon } from './dom.js';
import { t } from './i18n.js';
import { state } from './state.js';
import { navigate } from './router.js';

/**
 * Gefundenes Update: eine Glaskapsel in der rechten Ecke der oberen Leiste, "Update verfügbar" und darunter die Version (Wunsch des Nutzers). Sie steht,
 * solange es ein Update gibt, sagt auch, dass es laedt oder bereitliegt, und fuehrt zu Einstellungen > Info, wo man es laedt und installiert. Sonst meldet
 * es nichts: bis 1.2.128 gab es dafuer einen Hinweis unten, einen Punkt am Profil und eine Zeile im Profilmenue.
 */
const TITLES = { available: 'upd.cap.available', error: 'upd.cap.available', downloading: 'upd.cap.downloading', ready: 'upd.cap.ready', installing: 'upd.cap.ready' };

let found = null; // { title, version } oder null: kein Update

/** Uebernimmt den Stand der Selbst-Aktualisierung. Solange eine neue Suche laeuft oder wenn sie scheitert, nennt er keine Version: dann gilt der letzte Fund. */
function follow() {
  const { status, version } = state.update ?? {};
  if (version) found = TITLES[status] ? { title: TITLES[status], version } : null;
  else if (!['checking', 'error'].includes(status)) found = null;
}

/** Die Kapsel fuer die Kopfleiste (app.js buildShell); destroy beim Neubau des Rahmens. */
export function updateCapsule() {
  const text = h('span', { class: 'upd-cap-text' });
  const el = h('button', { class: 'upd-cap', type: 'button', hidden: true }, icon('download', 20), text);
  el.addEventListener('click', () => navigate('/settings/about'));
  const paint = () => {
    follow();
    el.hidden = !found;
    if (!found) return;
    const lines = [t(found.title), `${t('set.version')} ${found.version}`];
    const label = lines.join(', ');
    if (el.title === label) return; // beim Laden kommt alle 150 ms ein Stand
    el.title = label; // im schmalen Fenster steht nur das Symbol da
    el.setAttribute('aria-label', label);
    text.replaceChildren(...lines.map((line) => h('span', null, line)));
  };
  paint();
  document.addEventListener('update-state', paint);
  return { el, destroy: () => document.removeEventListener('update-state', paint) };
}
