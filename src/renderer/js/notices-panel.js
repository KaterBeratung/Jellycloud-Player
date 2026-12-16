import { h, icon } from './dom.js';
import { t } from './i18n.js';
import { isPanelOpen, openPanel, pageStatus, toast } from './ui.js';
import { applyNotices, notices, readNotices, syncNotices } from './notices.js';
import { emptyText, entriesOf, noticeRow, openMoreMenu } from './notice-row.js';
import { navigate } from './router.js';

// Profilmenue und Hinweis „Neu“ nutzen denselben Anker. Am Fernseher bleibt es eine eigene Seite.
export function showNotices() {
  const anchor = document.querySelector('.topbar .who');
  if (!anchor || !notices.available || document.documentElement.dataset.form === 'tv') return navigate('/notifications');
  if (isPanelOpen(anchor)) return;
  const moreBtn = h('button', { class: 'btn glass sm icon-only notice-panel-more', type: 'button', title: t('action.more'), 'aria-label': t('action.more'), 'aria-haspopup': 'menu' }, icon('more', 18));
  const list = h('div', { class: 'notice-panel-list' });
  const foot = h('p', { class: 'notice-panel-foot', hidden: true }, t('notify.footer'));
  let data = null;
  let closed = false;

  const onChange = () => readNotices().then(take);
  const panel = openPanel(anchor, {
    label: t('notify.title'),
    rows: '.notice-card',
    cls: 'notice-panel',
    onClose: () => {
      closed = true;
      document.removeEventListener('notices-changed', onChange);
    }
  });
  panel.el.append(h('div', { class: 'notice-panel-head' }, h('h2', null, t('notify.title')), moreBtn), list, foot);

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
    const focusedId = list.querySelector('.notice-card:focus-within')?.dataset.id;
    if (!entries.length) {
      if (focusedId) panel.el.focus({ preventScroll: true });
      list.replaceChildren(pageStatus({ symbol: 'bell', title: t('notify.emptyTitle'), text: emptyText(data), inline: true }));
      return;
    }
    list.replaceChildren(...entries.map((x) => noticeRow(x, { act, beforeOpen: panel.close })));
    // Beim Oeffnen per Tastatur koennen die Zeilen erst nach dem ersten Frame eintreffen.
    // Ein per Maus geoeffnetes Panel wartet dagegen auf Bewegung oder eine Pfeiltaste.
    if (focusedId || (!panel.viaPointer && document.activeElement === panel.el)) {
      const previous = focusedId && list.querySelector(`.notice-card[data-id="${CSS.escape(focusedId)}"]`);
      (previous || list.firstElementChild)?.focus({ preventScroll: true });
    }
  }

  moreBtn.addEventListener('click', () => openMoreMenu(moreBtn, entriesOf(data), act));
  document.addEventListener('notices-changed', onChange);
  // Beim Oeffnen: sofort, was da ist; dann der Stand bei Seerr (hier erwartet der Nutzer ihn aktuell)
  readNotices().then((d) => {
    take(d);
    if (!closed && d?.active) syncNotices({ force: true }).then(take);
  });
}
