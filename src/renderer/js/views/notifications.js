import { h, icon } from '../dom.js';
import { t } from '../i18n.js';
import { pageStatus, showPageStatus, toast } from '../ui.js';
import { applyNotices, readNotices, syncNotices } from '../notices.js';
import { emptyText, entriesOf, noticeRow, openMoreMenu } from '../notice-row.js';

/**
 * Die Mitteilungen des aktiven Profils als Seite (NotificationsView der Apple-App): Neueste zuerst, je Mitteilung eine Karte (Flaeche ohne Glas, Entscheidung E11);
 * die Zeilen selbst stehen in notice-row.js, gemeinsam mit dem Panel am Profil. Am Desktop und in der Kompaktansicht oeffnet das Profilmenue das Panel
 * (notices-panel.js); diese Seite gibt es dort, wo ein Panel nicht passt: in der TV-Ansicht, die ihre Seiten mit der Fernbedienung durchlaeuft (tv.js).
 * "Mehr": Alle gelesen, Alle entfernen. Beim Oeffnen einmal ausdruecklich abgleichen.
 */
export function notificationsView() {
  const el = h('div', { class: 'page notices-page', 'data-glow': 'settings' });
  const moreBtn = h('button', { class: 'btn icon glass notices-more', type: 'button', title: t('action.more'), 'aria-label': t('action.more'), 'aria-haspopup': 'menu' }, icon('more', 22));
  const list = h('div', { class: 'notices-list' });
  const foot = h('p', { class: 'notices-foot', hidden: true }, t('notify.footer'));
  el.append(h('div', { class: 'notices-head' }, h('h1', { class: 'page-title' }, t('notify.title')), moreBtn), list, foot);

  let data = null;
  let destroyed = false;
  const take = (d) => {
    if (destroyed || !d) return;
    data = d;
    applyNotices(d);
    paint();
  };

  function paint() {
    const entries = entriesOf(data);
    moreBtn.disabled = !entries.length;
    // Der Satz zum Abgleich gilt den Anfragen bei Seerr: ohne Seerr steht er nicht da
    foot.hidden = !entries.length || !data?.active;
    if (!entries.length) {
      list.replaceChildren();
      showPageStatus(el, pageStatus({ symbol: 'bell', title: t('notify.emptyTitle'), text: emptyText(data) }));
      return;
    }
    showPageStatus(el, null);
    const focusedId = document.activeElement?.closest?.('.notice-card')?.dataset.id ?? null;
    list.replaceChildren(...entries.map((x) => noticeRow(x, { act })));
    if (focusedId) list.querySelector(`.notice-card[data-id="${CSS.escape(focusedId)}"]`)?.focus({ preventScroll: true });
  }

  const act = (fn) => fn().then(take, (e) => toast(e.message, { type: 'error' }));

  moreBtn.addEventListener('click', () => openMoreMenu(moreBtn, entriesOf(data), act));

  // Eine Aenderung anderswo (Abgleich im Hintergrund, anderes Profil): die Liste neu lesen
  const onChange = () => readNotices().then(take);
  document.addEventListener('notices-changed', onChange);

  // Beim Oeffnen: sofort, was da ist; dann der Stand bei Seerr (hier erwartet der Nutzer ihn aktuell)
  readNotices().then((d) => {
    take(d);
    if (!destroyed && d?.active) syncNotices({ force: true }).then(take);
  });

  return {
    el,
    destroy() {
      destroyed = true;
      document.removeEventListener('notices-changed', onChange);
    }
  };
}
