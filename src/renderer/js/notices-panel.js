import { h, icon } from './dom.js';
import { t } from './i18n.js';
import { closePanel, isPanelOpen, openPanel, pageStatus, toast } from './ui.js';
import { applyNotices, notices, readNotices, syncNotices } from './notices.js';
import { emptyText, entriesOf, noticeRow, openMoreMenu } from './notice-row.js';
import { navigate } from './router.js';

/**
 * Mitteilungen als Dropdown an der Glocke in der Kapsel oben rechts (Windows und Kompaktansicht). Das Panel steht wie das Profilmenue
 * unter seinem Knopf (openPanel in ui.js: dieselbe Glasflaeche, Lage, Animation und dieselben Regeln zum Schliessen); Kopf mit "Mehr", darunter die Zeilen
 * (notice-row.js, dieselben wie auf der Seite), leer der ruhige Hinweis, unten der Satz zum Abgleich. Die TV-Ansicht hat kein Panel: ihre Bedienung durchlaeuft
 * Seiten mit der Fernbedienung, dort fuehrt die Glocke auf die Seite #/notifications.
 */
const isTv = () => document.documentElement.dataset.form === 'tv';

/** Der rote Punkt (.notice-dot) sitzt an der Glocke; ohne Mitteilungen des Profils (notices.available) ist sie nicht da. */
export function noticeBell() {
  const dot = h('span', { class: 'notice-dot', 'aria-hidden': 'true', hidden: true });
  const el = h('button', { class: 'tool notices-bell', type: 'button', 'aria-haspopup': 'dialog', 'aria-expanded': 'false', hidden: true }, icon('bell', 20), dot);
  const paint = () => {
    const n = notices.available ? notices.notice : 0;
    el.hidden = !notices.available;
    dot.hidden = n === 0;
    const label = n ? `${t('notify.title')}, ${t('notify.newCount', { n })}` : t('notify.title');
    el.setAttribute('aria-label', label);
    el.title = t('notify.title');
  };
  paint();
  el.addEventListener('click', () => {
    if (isPanelOpen(el)) closePanel();
    else if (isTv()) navigate('/notifications');
    else showPanel(el);
  });
  document.addEventListener('notices-changed', paint);
  return { el, paint, destroy: () => document.removeEventListener('notices-changed', paint) };
}

/** Einstieg fuer alles, was "die Mitteilungen" zeigen will (Kapsel "Neu: …"): das Panel an der Glocke, wo es eines gibt, sonst die Seite. */
export function showNotices() {
  const bell = document.querySelector('.notices-bell');
  if (!bell || bell.hidden || isTv()) navigate('/notifications');
  else if (!isPanelOpen(bell)) showPanel(bell);
}

function showPanel(bell) {
  const moreBtn = h('button', { class: 'btn glass sm icon-only notice-panel-more', type: 'button', title: t('action.more'), 'aria-label': t('action.more'), 'aria-haspopup': 'menu' }, icon('more', 18));
  const list = h('div', { class: 'notice-panel-list' });
  const foot = h('p', { class: 'notice-panel-foot', hidden: true }, t('notify.footer'));
  let data = null;
  let closed = false;

  const onChange = () => readNotices().then(take);
  const panel = openPanel(bell, {
    label: t('notify.title'),
    // Rechtsbuendig wie das Profilmenue (es haengt am Profilsymbol, dem letzten Knopf der Kapsel): beide Popover der Kapsel enden an derselben Kante
    alignTo: bell.parentElement?.querySelector('.who') ?? bell,
    rows: '.notice-card',
    cls: 'notice-panel',
    onClose: () => {
      closed = true;
      document.removeEventListener('notices-changed', onChange);
      bell.setAttribute('aria-expanded', 'false');
    }
  });
  panel.el.append(h('div', { class: 'notice-panel-head' }, h('h2', null, t('notify.title')), moreBtn), list, foot);
  bell.setAttribute('aria-expanded', 'true');

  // Auch ein Ergebnis, das nach dem Schliessen eintrifft (Antippen, dann gelesen), geht an den Stand der Oberflaeche (Punkt); nur das Panel malt sich dann nicht mehr
  function take(d) {
    if (!d) return;
    applyNotices(d);
    if (closed) return;
    data = d;
    paint();
  }
  const act = (fn) => fn().then(take, (e) => toast(e.message, { type: 'error' }));

  function paint() {
    const entries = entriesOf(data);
    moreBtn.disabled = !entries.length;
    // Der Satz zum Abgleich gilt den Anfragen bei Seerr: ohne Seerr steht er nicht da
    foot.hidden = !entries.length || !data?.active;
    if (!entries.length) {
      list.replaceChildren(pageStatus({ symbol: 'bell', title: t('notify.emptyTitle'), text: emptyText(data), inline: true }));
      return;
    }
    const focusedId = document.activeElement?.closest?.('.notice-card')?.dataset.id ?? null;
    list.replaceChildren(...entries.map((x) => noticeRow(x, { act, beforeOpen: panel.close })));
    if (focusedId) list.querySelector(`.notice-card[data-id="${CSS.escape(focusedId)}"]`)?.focus({ preventScroll: true });
    // Die Liste kommt erst nach dem Oeffnen (Rueckseite): liegt der Fokus noch am Knopf, geht er jetzt an die erste Zeile (Pfeiltasten, Enter)
    else if (document.activeElement === bell || document.activeElement === document.body) list.querySelector('.notice-card')?.focus({ preventScroll: true });
  }

  moreBtn.addEventListener('click', () => openMoreMenu(moreBtn, entriesOf(data), act));
  document.addEventListener('notices-changed', onChange);
  // Beim Oeffnen: sofort, was da ist; dann der Stand bei Seerr (hier erwartet der Nutzer ihn aktuell)
  readNotices().then((d) => {
    take(d);
    if (!closed && d?.active) syncNotices({ force: true }).then(take);
  });
}
