import { h, icon, $ } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { state, updateSettings } from '../state.js';
import { mapImage, itemHref } from '../api.js';
import { fillHeadMeta, infoBlock, lazyImage, logoTitle, onWidthChange, openMenu, closeMenu, pageStatus, showPageStatus, row, toast } from '../ui.js';
import { seerrTitleTag } from '../tags.js';
import { invalidate } from '../router.js';
import { createTrailer } from '../trailer.js';
import { seerrState, runSeerrCheck } from '../connection.js';
import { findInLibrary, takeKnownTitle } from '../seerr-open.js';
import { requestCard } from './request-card.js';
import { chooseSeasons } from './season-chooser.js';
import { castRow } from './cast-row.js';
import { pageError } from '../trouble.js';

const SeerrState = window.JCSeerrState; // Staende und Rechte (src/shared/seerr-state.js)
const Requests = window.JCSeerrRequests; // was sich noch anfragen laesst, Kontingent (src/shared/seerr-requests.js)
const Facts = window.JCSeerrFacts; // Freigabe, Angabenzeile, Informationsblock (src/shared/seerr-facts.js)
const Format = window.JCFormat;
const Links = window.JCExternalLinks; // Links zu IMDb und TMDB (src/shared/external-links.js)
const Match = window.JCLibraryMatch; // Abgleich mit der Mediathek (src/shared/library-match.js)

const TMDB_PATH = /^\/[\w-]{8,64}\.(?:jpg|jpeg|png|webp)$/;
const tmdb = (size, file) => (typeof file === 'string' && TMDB_PATH.test(file) ? { url: mapImage(`jellycloud://tmdb/${size}${file}`), hash: null } : null);
/** Land des Geraets fuer die Freigabe ("de-DE" -> "DE"; nur die Sprache: das Land dazu). */
const regionOf = () => {
  const loc = String(state.locale || navigator.language || 'de-DE');
  const m = /^[a-z]{2,3}[-_]([A-Za-z]{2})/.exec(loc);
  return (m ? m[1] : loc.slice(0, 2)).toUpperCase();
};
const LOGO_WAIT_MS = 1500; // so lange bleibt der Platz des Titels leer, bis feststeht, ob es ein Logo gibt (danach steht der Name)

/**
 * Seite eines Seerr-Titels (wie SeerrDetailSheet der Apple-App ab Build 112): aufgebaut wie die Detailseite der Mediathek. Mittig im Bild Logo (aus der
 * Mediathek, sonst der Titel), Angabenzeile mit den Genres vorn, Stand als Tag und der Hauptknopf: liegt der Titel in der Mediathek, "Zur Serie" bzw.
 * "Zum Film" (Apple 121.6; abgespielt wird auf der Detailseite, bis 1.2.87 stand hier "Abspielen"), bei einer Serie mit offenen Staffeln daneben "Weitere
 * Staffeln"; sonst die Anfrage. Alles Weitere im Menue "…": Weitere Staffeln anfragen, Merken, Trailer, In Seerr oeffnen (seit 1.2.113). Darunter
 * Slogan und Handlung, Staffeln, Besetzung, Filmreihe, Empfohlen, Aehnliche Titel, Informationen mit Links.
 * - Die Knopfreihe steht einmal richtig da: solange der Titel in der Mediathek gesucht wird oder die Reihe auf die Staffeln wartet (hoechstens 1 s,
 *   Requests.holdsRowForSeasons), haelt eine unsichtbare Reihe derselben Form ihren Platz. Was nur von Jellyfin abhaengt, wartet sonst nie auf Seerr.
 * - Den Titel in der Mediathek findet die Seite zuerst ueber die TMDB-Nummer, nennt Seerr ihn vorhanden und fand das nichts, ueber die Kennung von Seerr,
 *   TVDB, IMDb, zuletzt Name und Jahr (library-match.js, Apple-App 109.4). Jede Antwort wird am Eintrag nachgeprueft.
 * - Nur allgemeine Anfragen, nie 4K. Ohne Recht keine Anfrage, sondern der Grund; das Kontingent steht vorher da, erschoepft ist der Knopf gesperrt.
 * - Serien: Staffelauswahl (vorhandene und angefragte nicht waehlbar). Ein zweiter Klick waehrend einer Anfrage zaehlt nicht; bleibt die Antwort aus, wird
 *   zuerst der Stand bei Seerr gelesen statt erneut zu senden. Danach Startseite, Suche und Anfragen neu.
 * - Laeuft der Trailer im Hintergrund, steht sein Ton-Knopf am Ende der Knopfreihe und "Trailer ausblenden" im Menue "…" (wie auf der Detailseite).
 */
export function seerrTitleView({ type, id }) {
  const mediaType = type === 'tv' ? 'tv' : 'movie';
  const tmdbId = Number(id);
  const movie = mediaType === 'movie';
  const el = h('div', { class: 'page detail seerr-page' });
  const bd = h('div', { class: 'detail-bd' });
  const body = h('div', { class: 'detail-body' });
  el.append(bd, body);

  let known = takeKnownTitle(mediaType, tmdbId); // was die Karte schon wusste: sofort zeigen
  let details = null;
  let detailsError = null;
  let status = Number(known?.status) || 0;
  let quota = null;
  let libraryItem = null;
  // Stand der Suche in der Mediathek und der Antwort von Seerr (Platzhalter der Knopfreihe, Apple `libraryPending`, `awaitsSeasons`)
  let quickChecked = false; // der schnelle Weg (TMDB-Nummer) ist gegangen
  let detailsChecked = false; // Seerr hat geantwortet oder ist gescheitert
  let thoroughChecked = false; // die uebrigen Wege sind gegangen oder entfallen
  let seasonsWaitOver = false; // die Obergrenze des Wartens auf die Staffeln ist um
  let rowShown = false; // die echte Knopfreihe stand einmal da: ein sichtbares "Zur Serie" verschwindet nie wieder
  let busy = false;
  let error = '';
  let destroyed = false;
  let trailerCtl = null;
  let widthWatch = null;
  let logoSettled = false; // steht fest, ob der Titel als Logo oder als Name dasteht?
  let thoroughDone = false; // die uebrigen Wege des Abgleichs sind gegangen (einmal je Seite)

  const scroller = () => $('#view');
  const onScroll = () => {
    const y = scroller()?.scrollTop ?? 0;
    if (y < 1400) bd.style.setProperty('--sy', y);
  };
  scroller()?.addEventListener('scroll', onScroll, { passive: true });

  const shown = () => details ?? known;
  const titleText = () => shown()?.title ?? '';
  const user = () => (seerrState() === 'connected' ? state.connection?.seerr?.user ?? null : null);
  const perms = () => user()?.permissions ?? 0;
  const seasonList = () => (movie ? [] : details?.seasonList ?? null);
  const canRequestMore = () => !!user() && Requests.canRequestMore({ mediaType, status, seasonList: seasonList(), permissions: perms() });
  const quotaOfKind = () => (movie ? quota?.movie : quota?.tv) ?? null;
  const quotaGone = () => Requests.quotaExhausted(quotaOfKind());
  const seasonsPending = () => !movie && !details;
  const inLibrary = () => !!libraryItem && SeerrState.isPresent(status);
  /** Ein vorhandener Titel wird in der Mediathek noch gesucht: der schnelle Weg, dann (mit den Angaben von Seerr) die uebrigen. */
  const libraryPending = () => !libraryItem && SeerrState.isPresent(status) && (!quickChecked || !detailsChecked || (!!details && !thoroughChecked));
  /** Die Reihe wartet noch auf die Staffeln von Seerr, damit "Zur Serie" und "Weitere Staffeln" zusammen erscheinen. */
  const awaitsSeasons = () =>
    !rowShown &&
    Requests.holdsRowForSeasons({ isSeries: !movie, partlyAvailable: status === SeerrState.SEERR_MEDIA.PARTIALLY_AVAILABLE, seerrConfirmed: !!user(), mayRequest: SeerrState.canRequest(perms(), false), seasonsChecked: detailsChecked, waitOver: seasonsWaitOver });
  /** Der Platzhalter haelt die Hoehe der Knopfreihe. */
  const rowPending = () => libraryPending() || (inLibrary() && awaitsSeasons());
  /** Weitere Staffeln anfragen: eine Regel fuer den Knopf neben "Zur Serie" und den Eintrag im Menue. */
  const offersMoreSeasons = () => Requests.offersMore({ inLibrary: inLibrary(), canRequestMore: canRequestMore() });
  const moreSeasonsBeside = () => Requests.offersBesideLibrary({ isSeries: !movie, inLibrary: inLibrary(), seasonsLoaded: !seasonsPending(), canRequestMore: canRequestMore() });
  const onWatchlist = () => (user() && typeof details?.onWatchlist === 'boolean' ? details.onWatchlist : null);
  /** Die Seite dieses Titels bei Seerr, ueber die Adresse, die gerade antwortet; erst beim Antippen gefragt, sie kann inzwischen gewechselt haben. */
  const seerrUrl = () => (state.seerr ? Links.seerrPage(state.seerrConnectedUrl || state.seerr.url, { mediaType, tmdbId }) : null);
  const trailerUrl = () => (details?.trailerKey ? `https://www.youtube.com/watch?v=${encodeURIComponent(details.trailerKey)}` : null);

  // ---------- Kopf ----------
  const titleHost = h('div', { class: 'detail-title-slot pending' });
  const meta = h('div', { class: 'detail-meta' });
  const tagHost = h('div', { class: 'detail-tags' });
  const actions = h('div', { class: 'detail-actions' });
  const note = h('p', { class: 'seerr-page-note', role: 'status', hidden: true });
  const info = h('div', { class: 'detail-info' }, titleHost, meta, tagHost, actions, note);
  const head = h('section', { class: 'detail-head' }, info);
  const tagline = h('p', { class: 'tagline', hidden: true });
  const overview = h('p', { class: 'overview clamp' });
  const more = h('button', { class: 'link-btn', type: 'button', hidden: true }, t('action.more'));
  more.addEventListener('click', () => {
    const open = overview.classList.toggle('clamp');
    more.textContent = open ? t('action.more') : t('action.less');
  });
  const overviewCol = h('section', { class: 'detail-overview' }, tagline, overview, more);
  const sections = h('div', { class: 'seerr-sections' });

  /** Titel als Logo, wenn der Titel in der Mediathek eines hat, sonst als Name; bis das feststeht, bleibt sein Platz leer (wie die Apple-App, SeerrLogos). */
  let titleKey = '';
  function paintTitle() {
    const s = shown();
    if (!s) return;
    titleHost.classList.toggle('pending', !logoSettled);
    const key = `${libraryItem?.Id ?? ''}|${s.title}`;
    if (key === titleKey) return; // dasselbe Logo nicht neu laden (die Seite zeichnet sich nach jeder Anfrage neu)
    titleKey = key;
    titleHost.replaceChildren(logoTitle(libraryItem, s.title));
  }
  const settleLogo = () => {
    if (logoSettled || destroyed) return;
    logoSettled = true;
    paintTitle();
  };
  setTimeout(settleLogo, LOGO_WAIT_MS);
  // Obergrenze des Wartens der Knopfreihe auf die Staffeln (Requests.SEASONS_WAIT_MS): danach steht "Zur Serie" auch ohne Antwort von Seerr
  const seasonsWait = setTimeout(() => {
    seasonsWaitOver = true;
    if (!destroyed && !rowShown) paintActions();
  }, Requests.SEASONS_WAIT_MS);

  function paintHead() {
    const s = shown();
    if (!s) return;
    paintTitle();
    paintBackdrop(s);
    if (!bd.querySelector('.detail-bd-shade')) bd.append(h('div', { class: 'detail-bd-shade' }));
    paintMeta();
    tagline.textContent = details?.tagline ?? '';
    tagline.hidden = !details?.tagline;
    const text = details?.overview || s.overview || '';
    overview.textContent = text;
    overview.hidden = !text;
    requestAnimationFrame(() => (more.hidden = !(overview.scrollHeight > overview.clientHeight + 2)));
    overviewCol.hidden = !text && !details?.tagline;
    paintActions();
  }

  /**
   * Hintergrundbild: das Bild des Titels, ohne eines sein Plakat (wie die Apple-App: backdropURL ?? posterURL). Die Suche kennt oft nur das Plakat; nennen
   * die nachgeladenen Angaben das Bild, blendet es im selben Rahmen ueber das Plakat, das danach geht. Laedt es nicht, bleibt das Plakat stehen.
   */
  let backUrl = '';
  function paintBackdrop(s) {
    const back = tmdb('w1280', s.backdropPath) ?? tmdb('w500', s.posterPath);
    if (!back || back.url === backUrl) return;
    backUrl = back.url;
    const box = bd.querySelector('.detail-bd-img');
    if (!box) {
      bd.prepend(lazyImage(back, { cls: 'detail-bd-img', eager: true }));
      return;
    }
    for (const e of box.querySelectorAll('img:not(.loaded)')) e.remove(); // noch nicht zu sehen: wird nicht mehr gebraucht
    const before = [...box.querySelectorAll('img')];
    const img = h('img', { alt: '', decoding: 'async', draggable: 'false' });
    img.style.objectFit = 'cover';
    img.addEventListener('load', () => {
      img.classList.add('loaded');
      const drop = () => before.forEach((e) => e.remove());
      if (parseFloat(getComputedStyle(img).transitionDuration) > 0) img.addEventListener('transitionend', drop, { once: true });
      else drop();
    }, { once: true });
    img.src = back.url;
    box.append(img);
  }

  /** Angabenzeile wie auf der Detailseite: Genres vorn, dann Jahr, Freigabe, Laufzeit, Staffeln, Bewertung (Facts.metaParts). */
  function paintMeta() {
    const s = shown();
    if (!s) return;
    const bits = Facts.metaParts({ ...s, facts: details?.facts, runtime: details?.runtime, seasons: details?.seasons }, { lang: getLocale(), region: regionOf() }).map((p) => h('span', null, p));
    if (Format.score(s.rating)) bits.push(h('span', { class: 'score' }, icon('star', 14), Format.score(s.rating)));
    fillHeadMeta(meta, { genres: details?.genres ?? [], bits });
  }

  /** "Zur Serie" / "Zum Film": die Detailseite in der Mediathek, gestaltet wie "Abspielen" dort (Apple `libraryButton`, `playActionStyle`). */
  const libraryLabel = () => t(movie ? 'seerr.page.toMovie' : 'seerr.page.toSeries');
  function libraryButton() {
    const b = h('button', { class: 'btn glass lg detail-play seerr-library', type: 'button', 'data-action': 'library', 'data-tv-autofocus': '', title: t('seerr.page.toLibraryHint') }, icon('layers', 20), h('span', null, libraryLabel()));
    b.addEventListener('click', () => libraryItem && (location.hash = itemHref(libraryItem))); // itemHref bringt das "#" mit
    return b;
  }

  /** "Weitere Staffeln": dieselbe Staffelauswahl wie der Eintrag im Menue, gesperrt waehrend der Anfrage und bei erschoepftem Kontingent. */
  function moreSeasonsButton() {
    const b = h('button', { class: 'btn glass lg seerr-more-seasons', type: 'button', 'data-action': 'more-seasons', title: t('seerr.page.moreSeasonsHint') }, busy ? h('span', { class: 'spinner', 'aria-hidden': 'true' }) : icon('plus', 20), h('span', null, t('seerr.page.moreSeasons')));
    b.disabled = busy || quotaGone();
    b.addEventListener('click', () => startRequest());
    return b;
  }

  /** Unsichtbare Knopfreihe, die den Platz haelt: dieselben Knoepfe ohne Aktion, fuer niemanden sichtbar oder erreichbar. */
  function placeholderRow(withMoreSeasons) {
    const main = h('button', { class: 'btn glass lg detail-play', type: 'button', tabindex: '-1' }, icon('layers', 20), h('span', null, libraryLabel()));
    const more = withMoreSeasons ? h('button', { class: 'btn glass lg', type: 'button', tabindex: '-1' }, icon('plus', 20), h('span', null, t('seerr.page.moreSeasons'))) : null;
    return h('div', { class: 'seerr-row-placeholder', 'aria-hidden': 'true', inert: '' }, main, more);
  }

  const requestTitle = () => t(`seerr.page.request.${Requests.requestKind({ mediaType, status, seasonList: seasonList() })}`);
  function requestButton() {
    const b = h('button', { class: `btn primary xl seerr-request${busy ? ' loading' : ''}`, type: 'button' }, icon('plus', 20), h('span', null, requestTitle()));
    b.disabled = busy || quotaGone() || seasonsPending();
    b.addEventListener('click', () => startRequest());
    return b;
  }

  /**
   * "Merken"/"Gemerkt" (Merkliste von Seerr): schaltet sofort um und schickt es an Seerr; scheitert es, steht der alte Stand wieder da und ein Hinweis sagt
   * warum. Ein zweiter Klick waehrenddessen zaehlt nicht. Danach zeigt die Startseite die Merkliste neu.
   */
  let watchBusy = false;
  async function toggleWatchlist() {
    if (watchBusy || !details) return;
    const next = !details.onWatchlist;
    watchBusy = true;
    details.onWatchlist = next;
    try {
      await window.jc.seerrSetWatchlist({ on: next, mediaType, tmdbId, title: titleText() });
      toast(t(next ? 'seerr.page.watchlistAdded' : 'seerr.page.watchlistRemoved'), { symbol: next ? 'bookmark-fill' : 'bookmark' }); // im Menue sieht man den neuen Stand erst beim naechsten Oeffnen
      invalidate();
      document.dispatchEvent(new CustomEvent('seerr-changed'));
    } catch (e) {
      if (destroyed) return;
      details.onWatchlist = !next;
      toast(t('seerr.error', { msg: e.message }), { type: 'error' });
    } finally {
      watchBusy = false;
    }
  }

  /** Das Menue "…" (SeerrDetailSheet.moreActions): oben was zum Titel in der Mediathek gehoert, darunter Merken, Trailer und die Seite bei Seerr; ohne Eintrag kein Knopf. */
  const moreEntries = () => {
    const sectionsOf = [
      [
        // "Zur Serie" / "Zum Film" ist der Hauptknopf (121.6): der Weg steht nicht noch einmal im Menue
        ...(offersMoreSeasons() ? [{ id: 'request', icon: 'plus', label: requestTitle(), disabled: busy || quotaGone() || seasonsPending() }] : [])
      ],
      [
        ...(onWatchlist() !== null ? [{ id: 'watchlist', icon: onWatchlist() ? 'bookmark-fill' : 'bookmark', label: t(onWatchlist() ? 'seerr.page.watchlisted' : 'seerr.page.watchlist') }] : []),
        ...(trailerUrl() ? [{ id: 'trailer', icon: 'play-rect', label: t('action.trailer') }] : []),
        ...(seerrUrl() ? [{ id: 'seerr', icon: 'external', label: t('seerr.page.open') }] : [])
      ],
      // Wie auf der Detailseite: der laufende Trailer im Hintergrund laesst sich ausblenden
      [...(trailerCtl?.isPlaying() ? [{ id: 'hideTrailer', icon: 'x', label: t('trailer.hide') }] : [])]
    ];
    return sectionsOf.filter((s) => s.length).flatMap((s, i) => (i ? [{ separator: true }, ...s] : s));
  };
  const openPage = (url) => window.jc.openExternal(url).catch((err) => toast(err.message, { type: 'error' }));
  const moreBtn = h('button', { class: 'btn icon glass lg detail-more', type: 'button', 'data-action': 'more', title: t('action.more'), 'aria-label': t('action.more'), 'aria-haspopup': 'menu' }, icon('more', 22));
  moreBtn.addEventListener('click', () =>
    openMenu(moreBtn, moreEntries(), {
      align: 'right',
      minWidth: 260,
      columns: false,
      onPick: (e) => {
        if (e.id === 'request') startRequest();
        else if (e.id === 'watchlist') toggleWatchlist();
        else if (e.id === 'trailer') openPage(trailerUrl());
        else if (e.id === 'seerr') openPage(seerrUrl());
        else if (e.id === 'hideTrailer') {
          trailerCtl?.destroy();
          trailerCtl = null;
        }
      }
    })
  );

  /** Knoepfe, Stand und Hinweis nach dem tatsaechlichen Stand. */
  function paintActions() {
    const tag = seerrTitleTag(status, { request: details?.latestRequest ?? null, size: 'regular', surface: 'page' });
    // Nicht "Verfuegbar" bei einem Titel der Mediathek: dort steht "Zur Serie" / "Zum Film"
    tagHost.replaceChildren(...(tag && !(status === SeerrState.SEERR_MEDIA.AVAILABLE && inLibrary()) ? [h('div', { class: 'tags regular on-page' }, tag)] : []));
    tagHost.hidden = !tagHost.childElementCount;
    const list = [];
    if (inLibrary() && !awaitsSeasons()) {
      rowShown = true;
      list.push(libraryButton());
      if (moreSeasonsBeside()) list.push(moreSeasonsButton());
    } else if (rowPending()) list.push(placeholderRow(awaitsSeasons()));
    else if (canRequestMore()) list.push(requestButton());
    if (moreEntries().length) list.push(moreBtn);
    // Seerr eingerichtet, Benutzer aber (noch) nicht bestaetigt: den Stand sagen statt still keine Anfrage anzubieten
    const s = seerrState();
    if (state.seerr && s !== 'connected') {
      const check = s === 'checking';
      list.push(h('div', { class: 'seerr-page-check' }, check ? h('span', { class: 'spinner', 'aria-hidden': 'true' }) : null, h('span', null, check ? t('seerr.page.checking') : `Seerr: ${t(`conn.${s === 'none' ? 'checking' : s}`)}`), check ? null : h('button', { class: 'btn glass sm', type: 'button', onclick: () => runSeerrCheck() }, t('seerr.recheck'))));
    }
    // Der Ton-Knopf des Trailers (startTrailer) bleibt am Ende der Reihe stehen: neu eingehaengt begaenne seine Einblendung von vorn
    const sound = actions.querySelector(':scope > .trailer-ctl');
    for (const c of [...actions.children]) if (c !== sound) c.remove();
    actions.prepend(...list);
    actions.hidden = !list.length;
    const n = requestNote();
    note.textContent = n;
    note.hidden = !n;
  }

  /** Hinweis unter den Knoepfen: Fehler, gesperrt, fehlendes Recht, Kontingent. */
  function requestNote() {
    if (error) return error;
    if (SeerrState.isBlocklisted(status)) return t('seerr.page.blocked');
    // Ohne Recht: der Grund, sobald es noch etwas anzufragen gaebe (auch offene Staffeln einer teilweise vorhandenen Serie; sonst stand dort nichts)
    const somethingOpen = SeerrState.isRequestable(status) || Requests.openSeasons(seasonList() ?? []).length > 0;
    if (user() && somethingOpen && !SeerrState.isBlocklisted(status) && !SeerrState.canRequest(perms(), movie)) return t(movie ? 'seerr.page.noRightMovie' : 'seerr.page.noRightTv');
    const q = quotaOfKind();
    if (q?.limit && q.remaining !== null && canRequestMore()) {
      const days = q.days ? t('seerr.page.quotaDays', { n: q.days }) : '';
      return q.remaining <= 0 ? t('seerr.page.quotaGone', { limit: q.limit, days }) : t('seerr.page.quotaLeft', { left: q.remaining, limit: q.limit, days });
    }
    return '';
  }

  // ---------- Abschnitte unter dem Kopf ----------
  function paintSections() {
    if (!details) return;
    const parts = [];
    if (!movie && details.seasonList.length) {
      const rows = details.seasonList.map((s) => {
        const tag = seerrTitleTag(s.status, { surface: 'page' });
        const sub = [s.episodes ? t(s.episodes === 1 ? 'seerr.season.oneEpisode' : 'seerr.season.episodes', { n: s.episodes }) : '', s.airDate ? s.airDate.slice(0, 4) : ''].filter(Boolean).join(' · ');
        return h('div', { class: 'seerr-season' }, h('span', { class: 'seerr-season-name' }, s.name), h('span', { class: 'seerr-season-sub' }, sub), h('span', { class: 'grow' }), tag);
      });
      parts.push(h('section', { class: 'seerr-seasons' }, h('h2', null, t('seerr.page.seasons')), h('div', { class: 'seerr-season-list' }, rows)));
    }
    // Besetzung wie auf der Detailseite (dieselbe Reihe): vorn Regie bzw. die Schoepfer und Drehbuch, dann die Darsteller mit Rolle, hinten Produktion und Musik;
    // jede Person mit Nummer fuehrt auf ihre Seite
    const cast = castRow(window.JCPerson.seerrCast(details));
    if (cast) parts.push(cast);
    parts.push(relatedHost);
    const groups = Facts.informationGroups(details, { imdb: extras.imdb, lang: getLocale(), region: regionOf() });
    const links = Links.forSeerr({ mediaType, tmdbId, imdb: details.library?.imdb });
    if (groups.length || links.length) parts.push(infoBlock(t('detail.information'), groups, links));
    sections.replaceChildren(...parts);
  }

  // Weitere Titel: Filmreihe, Empfohlen, Aehnliche Titel (je mit Stand; eine Karte oeffnet die Mediathek oder die Seite bei Seerr)
  const relatedHost = h('div', { class: 'seerr-related' });
  const extras = { recommended: [], similar: [], collection: [], imdb: null };
  function paintRelated() {
    const rowOf = (titleText, list) => (list.length ? row(titleText, list, { render: (r, i) => requestCard(r, i) }) : null);
    relatedHost.replaceChildren(...[rowOf(details?.collection?.name ?? t('seerr.page.collection'), extras.collection), rowOf(t('seerr.page.recommended'), extras.recommended), rowOf(t('detail.similar'), extras.similar)].filter(Boolean));
  }

  // ---------- Laden ----------
  async function loadDetails() {
    try {
      const d = await window.jc.seerrDetails({ mediaType, mediaId: tmdbId });
      if (destroyed) return;
      details = d;
      detailsError = null;
      status = d.status;
    } catch (e) {
      if (destroyed || e.code === 'SEERR_STALE') return;
      detailsError = e;
    } finally {
      detailsChecked = true;
    }
  }

  /** Was unter der Besetzung steht, nebeneinander und zusammen gesetzt (die Seite ordnet sich darunter einmal). Scheitert eine Abfrage, bleibt die Reihe weg. */
  async function loadExtras() {
    if (!details) return;
    const [r, s, c, i] = await Promise.all([
      window.jc.seerrRelated({ mediaType, tmdbId, kind: 'recommendations' }).catch(() => null),
      window.jc.seerrRelated({ mediaType, tmdbId, kind: 'similar' }).catch(() => null),
      details.collection ? window.jc.seerrCollection(details.collection.id).catch(() => null) : [],
      movie ? window.jc.seerrImdb(tmdbId).catch(() => null) : null
    ]);
    if (destroyed) return;
    if (r) extras.recommended = r;
    if (s) extras.similar = s;
    if (c) extras.collection = c.filter((x) => x.id !== tmdbId);
    extras.imdb = i ?? null;
    paintRelated();
    paintSections();
  }

  async function loadQuota() {
    if (!user()) return;
    try {
      quota = await window.jc.seerrQuota();
    } catch {
      quota = null;
    }
    if (!destroyed) paintActions();
  }

  /** Die Wege des Abgleichs (library-match.js) der Reihe nach; gemeinsam mit dem Oeffnen von Karten und Mitteilungen (seerr-open.js). */
  const tryWays = (steps) => findInLibrary(steps, { movie, tmdbId, stale: () => destroyed });

  /** Den Titel der Mediathek uebernehmen: Logo und "Zur Serie" / "Zum Film". */
  function adopt(item) {
    libraryItem = item;
    settleLogo();
    paintTitle();
    paintActions();
  }

  /** Schnell, neben den Einzelheiten von Seerr: die TMDB-Nummer. */
  async function findLibraryItem() {
    const hit = await tryWays(Match.quick({ tmdbId }));
    if (destroyed) return;
    quickChecked = true;
    if (hit && !libraryItem) adopt(hit.found);
    else {
      if (!hit && !SeerrState.isPresent(status) && details) settleLogo(); // nicht vorhanden: es gibt nichts weiter zu suchen
      paintActions();
    }
  }

  /** Die uebrigen Wege (Kennung von Seerr, TVDB, IMDb, Name und Jahr), wenn die TMDB-Nummer nichts fand und Seerr den Titel vorhanden nennt. */
  async function findLibraryItemThoroughly() {
    if (thoroughDone || libraryItem || !details || !SeerrState.isPresent(status)) {
      if (details && !SeerrState.isPresent(status)) settleLogo();
      if (!thoroughDone && details) {
        thoroughChecked = true;
        paintActions();
      }
      return;
    }
    thoroughDone = true;
    const hit = await tryWays(Match.remaining({ tmdbId, title: details.title, year: details.year }, details.library ?? {}));
    if (destroyed) return;
    thoroughChecked = true;
    if (libraryItem) return paintActions();
    // Fuer die Diagnose in den Entwicklerwerkzeugen (die Apple-App schreibt es ins Adminprotokoll)
    if (hit) {
      console.info(`Seerr: "${details.title}" in der Mediathek gefunden über ${Match.logText(hit.step)}`);
      adopt(hit.found);
    } else {
      console.info(`Seerr: "${details.title}" ist bei Seerr vorhanden, in der Mediathek dieses Profils aber nicht zu finden`);
      settleLogo();
      paintActions();
    }
  }

  function startTrailer() {
    const key = details?.trailerKey;
    const tr = state.settings.trailer ?? {};
    if (trailerCtl || !key || !tr.autoplay) return;
    trailerCtl = createTrailer({ host: bd, videoId: key, muted: tr.muted !== false, delaySec: tr.delaySec, quality: tr.quality, focusSec: tr.focusSec, focusStyle: tr.focusStyle, volume: tr.volume, onVolume: (v) => updateSettings({ trailer: { volume: v } }).catch(() => {}) });
    trailerCtl.mountControls(actions); // Ton wie auf der Detailseite: am Ende der Reihe, erst sichtbar, wenn der Trailer laeuft (fehlte hier bis 1.2.107)
  }

  // ---------- Anfragen ----------
  async function startRequest() {
    if (busy || seasonsPending() || quotaGone() || !canRequestMore()) return; // ein zweiter Klick waehrend der Anfrage fragt nicht doppelt an
    if (movie || !details.seasonList.length) return request(null); // nennt Seerr keine Staffeln: die ganze Serie
    const chosen = await chooseSeasons({ title: titleText(), seasons: details.seasonList });
    if (chosen && !destroyed) request(chosen);
  }

  /** Stellt die Anfrage. Bleibt die Antwort aus (Frist, Netz), wird zuerst der Stand bei Seerr gelesen statt erneut zu senden. */
  async function request(seasons) {
    if (busy) return;
    busy = true;
    error = '';
    paintActions();
    const before = status;
    try {
      const r = await window.jc.seerrRequest({ mediaType, mediaId: tmdbId, ...(seasons ? { seasons } : {}) });
      status = r?.mediaStatus ?? SeerrState.SEERR_MEDIA.PENDING;
      await refreshAfterRequest();
    } catch (e) {
      if (e.code === 'SEERR_AUTH') {
        error = t('seerr.authExpired');
        runSeerrCheck();
      } else if (e.status === 403) {
        error = quotaGone() ? t('seerr.page.quotaGoneShort') : t('seerr.page.denied');
        await refreshAfterRequest();
      } else if (e.status === 409) {
        error = t('seerr.page.already');
        await refreshAfterRequest();
      } else {
        await refreshAfterRequest();
        error = Requests.arrived({ seasons, seasonList: details?.seasonList, before, status }) ? '' : t('seerr.page.unsure', { msg: e.message });
      }
    } finally {
      busy = false;
      if (!destroyed) {
        paintHead();
        paintSections();
      }
    }
  }

  /** Nach einer Anfrage: Stand, Staffeln und Kontingent neu; Startseite, Suche und Anfragen verwerfen ihren gemerkten Stand. */
  async function refreshAfterRequest() {
    await loadDetails();
    await loadQuota();
    invalidate();
    document.dispatchEvent(new CustomEvent('seerr-changed'));
  }

  const onConnection = () => {
    if (destroyed) return;
    paintActions();
    if (user() && !quota) loadQuota();
  };
  document.addEventListener('connection-state', onConnection);

  const showPage = () => {
    body.replaceChildren(head, overviewCol, sections);
    widthWatch?.disconnect();
    widthWatch = onWidthChange(info, paintMeta);
  };

  async function load() {
    if (!state.seerr) {
      showPageStatus(el, pageStatus({ kind: 'action', symbol: 'tray', title: t('req.noSeerrTitle'), text: t('req.noSeerrText'), action: { label: t('req.connect'), href: '#/settings/seerr' } }));
      return;
    }
    if (known) {
      paintHead();
      showPage();
    } else {
      body.replaceChildren(h('div', { class: 'detail-loading' }, h('div', { class: 'sk sk-title-lg' }), h('div', { class: 'sk sk-line' }), h('div', { class: 'sk sk-line short' })));
    }
    const quick = findLibraryItem();
    loadQuota();
    await loadDetails();
    if (destroyed) return;
    if (!details) {
      if (!known) {
        body.replaceChildren();
        showPageStatus(el, pageStatus({ kind: 'failed', text: detailsError ? pageError(detailsError, 'Seerr-Titel') : '', retry: () => (showPageStatus(el, null), load()) }));
        if (detailsError?.code === 'SEERR_AUTH') runSeerrCheck();
        return;
      }
      error = detailsError?.code === 'SEERR_AUTH' ? t('seerr.authExpired') : t('seerr.detail.error', { msg: detailsError?.message ?? '' });
      settleLogo();
      paintActions();
      return;
    }
    known = known ?? details;
    paintHead();
    showPage();
    paintSections();
    startTrailer();
    loadExtras();
    // Erst der schnelle Weg; fand er nichts, die uebrigen (nur fuer Titel, die Seerr vorhanden nennt), ohne die Reihen der Seite aufzuhalten
    quick.then(() => !destroyed && findLibraryItemThoroughly());
  }
  load();

  return {
    el,
    destroy() {
      destroyed = true;
      clearTimeout(seasonsWait);
      trailerCtl?.destroy();
      trailerCtl = null;
      widthWatch?.disconnect();
      closeMenu();
      scroller()?.removeEventListener('scroll', onScroll);
      document.removeEventListener('connection-state', onConnection);
    }
  };
}
