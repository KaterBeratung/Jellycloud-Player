import { h, icon } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { attachTilt, lazyImage, toast } from '../ui.js';
import { liveViews } from '../router.js';
import { seerrApi, tmdbImage } from '../api.js';
import { posterTags } from '../tags.js';
import { openSeerrTitle } from '../seerr-open.js';
import { seerrUser } from '../connection.js';
import { sayExpired, seerrExpired } from '../seerr-status.js';
import { seerrMessage } from '../trouble.js';
import { chooseSeasons, quotaSoon } from './season-chooser.js';

const SeerrState = window.JCSeerrState; // Staende und Rechte bei Seerr (src/shared/seerr-state.js)
const Requests = window.JCSeerrRequests;
const Tags = window.JCMediaTags;

/**
 * Plakat eines Titels von Seerr: Bild von TMDB, darunter der Titel und eine zweite Zeile. Ein Verweis wie die Karten der Mediathek; der Klick fuehrt dorthin,
 * wo der Titel liegt (Mediathek, sonst seine Seite bei Seerr; seerr-open.js). known(): was die Karte schon weiss, fuer die Seite, die gleich aufgeht.
 * showTag(tag) zeigt den Stand als Tag und nennt ihn in der Beschriftung (null: keiner).
 */
export function seerrPoster({ mediaType, tmdbId, title, detail, posterPath, known }, index) {
  const thumb = h('div', { class: 'thumb' }, lazyImage(tmdbImage('w342', posterPath), { fallback: title }));
  const meta = h('div', { class: 'meta' }, h('div', { class: 'l1' }, title), h('div', { class: 'l2' }, detail));
  const el = h('a', { class: 'card poster req-card', href: `#/seerr/${mediaType}/${tmdbId}`, draggable: 'false', title }, thumb, meta);
  el.style.setProperty('--i', Math.min(index, 18));
  const resetTilt = attachTilt(el, thumb);
  el.addEventListener('click', (e) => {
    e.preventDefault();
    resetTilt();
    openSeerrTitle({ mediaType, tmdbId, known: known() });
  });
  const showTag = (tag) => {
    posterTags(thumb, tag && [tag]);
    el.setAttribute('aria-label', [title, detail, tag?.text].filter(Boolean).join(', '));
  };
  return { el, thumb, showTag };
}

// ---------- Karten, die sich anfragen lassen ----------

const cards = new WeakMap(); // Karte -> { r, paint }
const liveCards = () => liveViews().flatMap((view) => [...view.el.querySelectorAll('.req-card')]).map((el) => cards.get(el)).filter(Boolean);
const titleKey = (x) => `${x.mediaType}-${x.id}`;

/**
 * Seerr nennt den Stand dieser Titel (nach einer Anfrage, beim Neuladen einer Seite): alle ihre Karten zeigen ihn, auf der sichtbaren Seite und auf den verlassenen.
 * @param {{mediaType:string, id:number, status:number}[]} titles
 */
export function showStatuses(titles) {
  const now = new Map(titles.map((x) => [titleKey(x), x.status]));
  // Erst alle betroffenen Karten bestimmen, dann aendern: zwei Reihen der Startseite ("Entdecken" und "Beliebte Filme") teilen sich dasselbe r
  const due = liveCards().filter(({ r }) => (now.get(titleKey(r)) ?? r.status) !== r.status);
  for (const { r, paint } of due) {
    r.status = now.get(titleKey(r));
    paint();
  }
}

/** Darf dieses Konto solche Titel anfragen? Solange Seerr die Rechte noch nicht genannt hat, ja (es entscheidet ohnehin selbst). */
function mayRequest(movie) {
  const user = seerrUser();
  return !user || SeerrState.canRequest(user.permissions, movie);
}
let rights = null; // Rechte, mit denen die Karten zuletzt gezeichnet wurden
document.addEventListener('connection-state', () => {
  const now = seerrUser()?.permissions ?? null;
  if (now === null || now === rights) return;
  rights = now;
  for (const c of liveCards()) c.paint();
});

/**
 * Stellt die Anfrage zu einem Titel und meldet das Ergebnis per Hinweis. Bei Serien erst die Staffelauswahl (vorhandene und angefragte Staffeln nicht waehlbar,
 * hoechstens so viele, wie das Kontingent hergibt); abgebrochen fragt nichts an. Nie 4K.
 */
async function requestTitle(r) {
  const where = location.hash;
  const show = (status) => showStatuses([{ ...r, status }]);
  let seasons = null;
  try {
    if (r.mediaType === 'tv') {
      const quotaRun = seerrApi.seerrQuota().catch(() => null);
      const d = await seerrApi.seerrDetails({ mediaType: 'tv', mediaId: r.id });
      show(d.status);
      const quota = (await quotaSoon(quotaRun))?.tv;
      if (location.hash !== where) return; // inzwischen auf einer anderen Seite: dort fragt niemand nach Staffeln
      if (!SeerrState.isRequestable(d.status) && !Requests.openSeasons(d.seasonList).length) return void toast(t('seerr.alreadyRequested'), { symbol: 'info' });
      if (Requests.quotaExhausted(quota)) return void toast(t('seerr.page.quotaGoneShort'), { type: 'error' });
      // Nennt Seerr keine Staffeln, die ganze Serie (sonst ginge die Auswahl leer auf)
      if (d.seasonList.length) {
        seasons = await chooseSeasons({ title: r.title, seasons: d.seasonList, left: Requests.seasonsLeft(quota) });
        if (!seasons) return;
      }
    }
    const res = await seerrApi.seerrRequest({ mediaType: r.mediaType, mediaId: r.id, ...(seasons ? { seasons } : {}) });
    show(res.mediaStatus ?? SeerrState.SEERR_MEDIA.PENDING);
    toast(t('seerr.requested', { title: r.title }));
    document.dispatchEvent(new CustomEvent('seerr-changed'));
  } catch (e) {
    if (e.code === 'SEERR_STALE') return; // noch nichts angefragt, und die Staffeln gehoerten zur vorigen Sitzung (Profilwechsel, neu angemeldet)
    // Seerr hat nichts angelegt: die Staffeln hat eben jemand anderes angefragt, oder es kennt sie nicht. Der Stand sagt es
    const now = e.code === 'SEERR_NO_SEASONS' ? await seerrApi.seerrDetails({ mediaType: 'tv', mediaId: r.id }).catch(() => null) : null;
    const taken = !!now && Requests.arrived({ seasons, seasonList: now.seasonList, before: r.status, status: now.status });
    if (now) show(now.status);
    if (e.status === 409 || taken) {
      if (!now) show(SeerrState.SEERR_MEDIA.PENDING);
      toast(t('seerr.alreadyRequested'), { symbol: 'info' });
    } else if (await seerrExpired(e)) {
      sayExpired();
    } else {
      const quota = e.code === 'SEERR_QUOTA';
      toast(e.status === 403 && !quota ? t('seerr.page.denied') : seerrMessage(e), { type: 'error' });
      if (quota) document.dispatchEvent(new CustomEvent('seerr-changed')); // wo das Kontingent dasteht, kommt es neu
    }
  }
}

/**
 * Karte fuer einen Titel, der sich bei Seerr anfragen laesst (Suche, Entdecken, Reihen der Startseite, Seite eines Titels oder einer Person). Anfragbar (ohne
 * Stand oder geloescht) traegt das Plakat unten rechts ein "+": gegenueber dem Stand und nicht in der Mitte wie der Abspielknopf, denn eine Anfrage geht ohne
 * Rueckfrage hinaus und ein Klick auf das Plakat oeffnet den Titel. Angefragt bis verfuegbar steht dort der Stand als Tag, gesperrt weder noch.
 * detail: die Zeile unter dem Titel (Seite einer Person: Jahr und Rolle); ohne Angabe Jahr und Art.
 */
export function requestCard(r, index, { detail = null } = {}) {
  const { el, thumb, showTag } = seerrPoster({
    mediaType: r.mediaType,
    tmdbId: r.id,
    title: r.title,
    detail: detail ?? [r.year, t(`seerr.${r.mediaType}`)].filter(Boolean).join(' · '),
    posterPath: r.posterPath,
    known: () => r
  }, index);
  const add = h('button', { class: 'card-add', type: 'button', title: t('seerr.request'), 'aria-label': t('seerr.request') }, icon('plus', 18));
  let busy = false;
  add.addEventListener('click', async (e) => {
    e.preventDefault();
    e.stopPropagation();
    if (busy) return;
    busy = true;
    add.classList.add('loading');
    try {
      await requestTitle(r);
    } finally {
      busy = false;
      add.classList.remove('loading');
    }
  });
  const paint = () => {
    showTag(Tags.seerrAvailability(r.status, null, getLocale()));
    const offered = SeerrState.isRequestable(r.status) && mayRequest(r.mediaType === 'movie');
    if (offered === !!add.parentNode) return;
    const focused = add === document.activeElement;
    if (offered) thumb.append(add);
    else add.remove();
    if (focused) el.focus({ preventScroll: true }); // der Knopf geht, sein Fokus bleibt bei der Karte
  };
  paint();
  cards.set(el, { r, paint });
  return el;
}
