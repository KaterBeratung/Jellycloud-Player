import { h, icon } from './dom.js';
import { t, getLocale } from './i18n.js';
import { tmdbImage } from './api.js';
import { contextSpot, lazyImage, openMenu } from './ui.js';
import { mediaTag } from './tags.js';
import { openSeerrTitle } from './seerr-open.js';
import { navigate } from './router.js';
import { state } from './state.js';

/**
 * Eine Mitteilung als Zeile (NotificationsView der Apple-App), gemeinsam fuer das Panel am Profil (notices-panel.js) und die Seite #/notifications
 * (views/notifications.js, nur noch Fernseher): Plakat, Ueberschrift (ungelesen halbfett mit rotem Punkt), Text, Stand als Tag und Zeit in Worten.
 * Klick, Enter und Leertaste oeffnen den Titel (Detailseite der Mediathek, sonst seine Seite bei Seerr; nie eine Wiedergabe) und merken die Mitteilung als gelesen.
 * Rechtsklick, langes Druecken und die Menue-Taste: gelesen/ungelesen, entfernen (statt Wischen, E11). Seit 1.2.63 (Plan-Apple-B115 N4, Apple 115.10) auch die
 * Neuerungen der App, fuer jedes Profil: an der Stelle des Plakats ein Symbol (frei, ohne Flaeche), kein Tag, nur die Zeit; ein Klick fuehrt an ihre Stelle
 * (Profil, Filme, Einstellungen › Mediatheken), ohne Stelle wird sie nur gelesen.
 */
const N = window.JCNotifications; // Wortlaut, Stand (src/shared/notifications.js)
const News = window.JCAppNews; // Neuerungen der App (src/shared/app-news.js)
const Tags = window.JCMediaTags;

/** Wohin eine Neuerung fuehrt (Apple AppNewsTarget): an ihre Stelle in der App, als Seite; nie startet dabei etwas. */
const NEWS_TARGETS = {
  profileEditor: () => (state.activeServerId ? `/settings/account?profile=${encodeURIComponent(state.activeServerId)}` : '/settings/account'),
  movies: () => '/movies',
  librariesSettings: () => '/settings/libraries'
};

/** Kalendertage von heute bis zu diesem Zeitpunkt (gestern: -1), nach der Uhr des Geraets; ein Tag der Zeitumstellung hat 23 oder 25 Stunden. */
function daysFromToday(date) {
  const midnight = (d) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  return Math.round((midnight(date) - midnight(new Date())) / 86400000);
}

/** "vor 3 Minuten", "vor 5 Stunden", "gestern" in der Sprache der Oberflaeche. Tage zaehlen nach dem Kalender: was gestern Abend kam, ist morgens "gestern". */
function relative(iso) {
  const date = new Date(iso);
  const minutes = Math.round((date - Date.now()) / 60000);
  const days = daysFromToday(date);
  const fmt = new Intl.RelativeTimeFormat(getLocale(), { numeric: 'auto' });
  if (Math.abs(minutes) < 1) return fmt.format(0, 'second');
  if (Math.abs(minutes) < 60) return fmt.format(minutes, 'minute');
  if (days === 0) return fmt.format(Math.round(minutes / 60), 'hour');
  if (Math.abs(days) < 7) return fmt.format(days, 'day');
  return new Intl.DateTimeFormat(getLocale(), { day: 'numeric', month: 'long', year: 'numeric' }).format(date);
}

/** Beide Arten gemischt, neueste zuerst (createCenter list().entries); aeltere Rueckseiten ohne entries: nur die Mitteilungen zu Seerr. Neuerungen, die die App nicht kennt, fallen weg. */
export function entriesOf(data) {
  const all = Array.isArray(data?.entries) ? data.entries : (data?.items ?? []).map((x) => ({ type: 'seerr', ...x }));
  return all.filter((x) => x.type !== 'news' || News.byId(x.id));
}

/** Was die leere Liste sagt: ohne Seerr, ausgeschaltet oder einfach noch nichts. */
export function emptyText(data) {
  return !data?.active ? t('notify.emptyNoSeerr') : data.preferences?.enabled ? t('notify.emptyText') : t('notify.emptyOff');
}

/** Menue "Mehr": Alle gelesen, Alle entfernen (ohne Rueckfrage, wie die Mitteilungszentrale). act(fn) fuehrt die Aenderung aus und uebernimmt den neuen Stand. */
export function openMoreMenu(anchor, entries, act) {
  if (!entries.length) return;
  openMenu(
    anchor,
    [
      { id: 'readAll', label: t('notify.readAll'), icon: 'envelope-open', disabled: !entries.some((n) => !n.read) },
      { id: 'removeAll', label: t('notify.removeAll'), icon: 'trash', danger: true }
    ],
    { align: 'right', columns: false, minWidth: 220, onPick: (x) => act(() => (x.id === 'removeAll' ? window.jc.notificationsRemoveAll() : window.jc.notificationsReadAll())) }
  );
}

const timeOf = (n) => h('time', { datetime: n.date, title: new Date(n.date).toLocaleString(getLocale()) }, relative(n.date));

/**
 * Die Zeile einer Mitteilung. act(fn): fuehrt eine Aenderung der Rueckseite aus und uebernimmt den neuen Stand (die Ansicht malt sich neu); beforeOpen(): vor dem
 * Oeffnen des Ziels (das Panel schliesst sich).
 */
export function noticeRow(n, { act, beforeOpen = () => {} }) {
  return n.type === 'news' ? newsRow(n, { act, beforeOpen }) : seerrRow(n, { act, beforeOpen });
}

/** Zeile mit Ueberschrift, Text und Fusszeile; art steht an der Stelle des Plakats. Klick, Enter/Leertaste und Kontextmenue wie bei jeder Mitteilung. */
function shell(n, { act, art, title, text, meta, hint = null, open }) {
  const c = h(
    'div',
    {
      class: `notice-card${n.read ? '' : ' unread'}`,
      role: 'button',
      tabindex: '0',
      'data-id': n.id,
      'aria-label': `${n.read ? '' : `${t('notify.unread')}. `}${title}. ${text}`,
      ...(hint ? { 'aria-description': hint } : {})
    },
    art,
    h(
      'div',
      { class: 'notice-text' },
      h('div', { class: 'notice-title' }, n.read ? null : h('span', { class: 'unread-dot', 'aria-hidden': 'true' }), h('span', null, title)),
      h('p', { class: 'notice-message' }, text),
      h('div', { class: 'notice-meta' }, ...meta)
    )
  );
  c.addEventListener('click', open);
  c.addEventListener('keydown', (e) => {
    if (e.target !== c || (e.key !== 'Enter' && e.key !== ' ')) return;
    e.preventDefault();
    open();
  });
  c.addEventListener('contextmenu', (e) => {
    e.preventDefault();
    openMenu(
      c,
      [
        { id: 'read', label: n.read ? t('notify.markUnread') : t('notify.markRead'), icon: n.read ? 'envelope' : 'envelope-open' },
        { separator: true },
        { id: 'remove', label: t('notify.remove'), icon: 'trash', danger: true }
      ],
      {
        ...contextSpot(e),
        columns: false,
        minWidth: 230,
        onPick: (x) => act(() => (x.id === 'remove' ? window.jc.notificationRemove(n.id) : window.jc.notificationRead({ id: n.id, read: !n.read })))
      }
    );
  });
  return c;
}

/** Eine Neuerung der App: Symbol statt Plakat, kein Tag (Tags gehoeren zu Titeln), nur die Zeit. */
function newsRow(n, { act, beforeOpen }) {
  const item = News.byId(n.id);
  const go = NEWS_TARGETS[item.target];
  return shell(n, {
    act,
    art: h('span', { class: 'notice-poster notice-symbol', 'aria-hidden': 'true' }, icon(item.symbol, 24)),
    title: t(`news.${item.key}.title`),
    text: t(`news.${item.key}.text`),
    meta: [timeOf(n)],
    hint: go ? t('news.opens') : null,
    open: () => {
      if (!n.read) act(() => window.jc.notificationRead({ id: n.id }));
      beforeOpen();
      if (go) navigate(go());
    }
  });
}

function seerrRow(n, { act, beforeOpen }) {
  const lang = getLocale();
  // Ohne Plakat (oder ein nicht ladbares) bleibt das Symbol der Art auf der Flaeche: ein Titel als Text passt in das kleine Plakat nicht
  const image = tmdbImage('w185', n.posterPath);
  const poster = h('span', { class: 'notice-poster', 'aria-hidden': 'true' }, icon(n.mediaType === 'tv' ? 'tv' : 'film', 18), image && lazyImage(image, { cls: 'notice-poster-img' }));
  const tag = Tags.seerr(N.stateOf(n), lang);
  return shell(n, {
    act,
    art: poster,
    title: N.headline(n, lang),
    text: N.message(n, lang),
    meta: [tag ? mediaTag(tag, { size: 'compact', surface: 'page' }) : null, timeOf(n)],
    open: () => {
      if (!n.read) act(() => window.jc.notificationRead({ id: n.id }));
      beforeOpen();
      // Was die Mitteilung ueber den Titel weiss, zeigt seine Seite sofort, mit einem Stand, der zur Nachricht passt (kein "Anfragen" fuer einen Augenblick)
      openSeerrTitle({ mediaType: n.mediaType, tmdbId: n.tmdbId, known: N.knownTitle(n) });
    }
  });
}
