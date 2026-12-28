import { arrange, h, icon, tabStops } from '../dom.js';
import { t, tn, getLocale } from '../i18n.js';
import { state } from '../state.js';
import { seerrApi, tmdbImage } from '../api.js';
import { fillHeadMeta, infoBlock, logoTitle, moreButton, onWidthChange, openMenu, pageStatus, row, showPageStatus, toast } from '../ui.js';
import { seerrTitleTag } from '../tags.js';
import { openOrReturn } from '../router.js';
import { detailBackdrop } from '../detail-backdrop.js';
import { runSeerrCheck, seerrState, seerrUser } from '../connection.js';
import { sayExpired, seerrExpired, seerrStatus } from '../seerr-status.js';
import { findInLibrary, takeKnownTitle } from '../seerr-open.js';
import { requestCard, showStatuses } from './request-card.js';
import { chooseSeasons, quotaSoon } from './season-chooser.js';
import { castRow } from './cast-row.js';
import { pageError, seerrMessage } from '../trouble.js';

const SeerrState = window.JCSeerrState; // Staende und Rechte (src/shared/seerr-state.js)
const Requests = window.JCSeerrRequests; // was sich noch anfragen laesst, Kontingent (src/shared/seerr-requests.js)
const Facts = window.JCSeerrFacts; // Freigabe, Angabenzeile, Informationsblock (src/shared/seerr-facts.js)
const Format = window.JCFormat;
const Links = window.JCExternalLinks; // Links zu IMDb und TMDB (src/shared/external-links.js)
const Match = window.JCLibraryMatch; // Abgleich mit der Mediathek (src/shared/library-match.js)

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
 * - Nur allgemeine Anfragen, nie 4K. Ohne Recht keine Anfrage, sondern der Grund; das Kontingent steht vorher da (bei Serien zaehlt Seerr Staffeln), erschoepft
 *   ist der Knopf gesperrt.
 * - Serien: Staffelauswahl (vorhandene und angefragte nicht waehlbar, hoechstens so viele, wie das Kontingent hergibt). Ein zweiter Klick waehrend einer
 *   Anfrage zaehlt nicht; bleibt die Antwort aus, wird zuerst der Stand bei Seerr gelesen statt erneut zu senden. Danach zeigen alle Karten des Titels den
 *   neuen Stand.
 * - Nennt Seerr die Einzelheiten nicht, bleibt der Kopf mit dem stehen, was die Karte wusste; darunter der Grund mit "Erneut versuchen".
 * - Laeuft der Trailer im Hintergrund, steht sein Ton-Knopf am Ende der Knopfreihe und "Trailer ausblenden" im Menue "…" (wie auf der Detailseite).
 */
export function seerrTitleView({ type, id }) {
  const mediaType = type === 'tv' ? 'tv' : 'movie';
  const tmdbId = Number(id);
  const movie = mediaType === 'movie';
  const backdrop = detailBackdrop();
  const body = h('div', { class: 'detail-body' });
  const el = h('div', { class: 'page detail seerr-page' }, backdrop.el, body);

  let known = takeKnownTitle(mediaType, tmdbId); // was die Karte schon wusste: sofort zeigen
  let details = null;
  let status = Number(known?.status) || 0;
  let quota = null;
  let quotaRun = null; // die juengste Abfrage des Kontingents, solange sie laeuft
  let libraryItem = null;
  // Stand der Suche in der Mediathek und der Antwort von Seerr (Platzhalter der Knopfreihe, Apple `libraryPending`, `awaitsSeasons`)
  let quickChecked = false; // der schnelle Weg (TMDB-Nummer) ist gegangen
  let detailsChecked = false; // Seerr hat geantwortet oder ist gescheitert
  let thoroughChecked = false; // die uebrigen Wege sind gegangen oder entfallen
  let seasonsWaitOver = false; // die Obergrenze des Wartens auf die Staffeln ist um
  let rowShown = false; // die echte Knopfreihe stand einmal da: ein sichtbares "Zur Serie" verschwindet nie wieder
  let busy = false; // eine Anfrage laeuft
  let watchBusy = false; // "Merken" laeuft
  let error = '';
  let destroyed = false;
  let widthWatch = null;
  let logoSettled = false; // steht fest, ob der Titel als Logo oder als Name dasteht?
  let thoroughDone = false; // die uebrigen Wege des Abgleichs sind gegangen (einmal je Suche)

  const shown = () => details ?? known;
  const titleText = () => shown()?.title ?? '';
  const perms = () => seerrUser()?.permissions ?? 0;
  const seasonList = () => (movie ? [] : details?.seasonList ?? null);
  const canRequestMore = () => !!seerrUser() && Requests.canRequestMore({ mediaType, status, seasonList: seasonList(), permissions: perms() });
  const quotaOfKind = () => (movie ? quota?.movie : quota?.tv) ?? null;
  const quotaGone = () => Requests.quotaExhausted(quotaOfKind());
  const seasonsPending = () => !movie && !details;
  const inLibrary = () => !!libraryItem && SeerrState.isPresent(status);
  /** Ein vorhandener Titel wird in der Mediathek noch gesucht: der schnelle Weg, dann (mit den Angaben von Seerr) die uebrigen. */
  const libraryPending = () => !libraryItem && SeerrState.isPresent(status) && (!quickChecked || !detailsChecked || (!!details && !thoroughChecked));
  /** Die Reihe wartet noch auf die Staffeln von Seerr, damit "Zur Serie" und "Weitere Staffeln" zusammen erscheinen. */
  const awaitsSeasons = () =>
    !rowShown &&
    Requests.holdsRowForSeasons({ isSeries: !movie, partlyAvailable: status === SeerrState.SEERR_MEDIA.PARTIALLY_AVAILABLE, seerrConfirmed: !!seerrUser(), mayRequest: SeerrState.canRequest(perms(), false), seasonsChecked: detailsChecked, waitOver: seasonsWaitOver });
  /** Der Platzhalter haelt die Hoehe der Knopfreihe. */
  const rowPending = () => libraryPending() || (inLibrary() && awaitsSeasons());
  /** Weitere Staffeln anfragen: eine Regel fuer den Knopf neben "Zur Serie" und den Eintrag im Menue. */
  const offersMoreSeasons = () => Requests.offersMore({ inLibrary: inLibrary(), canRequestMore: canRequestMore() });
  const moreSeasonsBeside = () => Requests.offersBesideLibrary({ isSeries: !movie, inLibrary: inLibrary(), seasonsLoaded: !seasonsPending(), canRequestMore: canRequestMore() });
  const onWatchlist = () => (seerrUser() && typeof details?.onWatchlist === 'boolean' ? details.onWatchlist : null);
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
  const overview = h('p', { class: 'overview' });
  const more = moreButton(overview);
  const overviewCol = h('section', { class: 'detail-overview' }, tagline, overview, more.el);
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
    // Ohne Bild des Titels sein Plakat (wie die Apple-App: backdropURL ?? posterURL). Die Suche kennt oft nur das Plakat; nennen die Angaben das Bild, loest es ab
    backdrop.setImage(tmdbImage('w1280', s.backdropPath) ?? tmdbImage('w500', s.posterPath));
    paintMeta();
    tagline.textContent = details?.tagline ?? '';
    tagline.hidden = !details?.tagline;
    const text = details?.overview || s.overview || '';
    if (overview.textContent !== text) {
      overview.textContent = text;
      more.reset();
    }
    overview.hidden = !text;
    overviewCol.hidden = !text && !details?.tagline;
    paintActions();
  }

  /** Angabenzeile wie auf der Detailseite: Genres vorn, dann Jahr, Freigabe (gerahmt), Laufzeit, Staffeln, Bewertung (Facts.metaParts). */
  function paintMeta() {
    const s = shown();
    if (!s) return;
    const rated = Facts.certification(details?.facts, regionOf());
    const bits = Facts.metaParts({ ...s, facts: details?.facts, runtime: details?.runtime, seasons: details?.seasons }, { lang: getLocale(), region: regionOf() }).map((p) => h('span', p === rated ? { class: 'rating-box' } : null, p));
    if (Format.score(s.rating)) bits.push(h('span', { class: 'score' }, icon('star', 14), Format.score(s.rating)));
    fillHeadMeta(meta, { genres: details?.genres ?? [], bits });
  }

  // ---------- Knopfreihe ----------
  // Die Knoepfe bleiben dieselben, auch wenn die Reihe sich neu ordnet: so behaelt der, den man gerade gedrueckt hat, den Fokus

  /** "Zur Serie" / "Zum Film": die Detailseite in der Mediathek, gestaltet wie "Abspielen" dort (Apple `libraryButton`, `playActionStyle`). */
  const libraryLabel = t(movie ? 'seerr.page.toMovie' : 'seerr.page.toSeries');
  const libraryBtn = h('button', { class: 'btn glass lg detail-play seerr-library', type: 'button', 'data-action': 'library', 'data-tv-autofocus': '', title: t('seerr.page.toLibraryHint') }, icon('layers', 20), h('span', null, libraryLabel));
  libraryBtn.addEventListener('click', () => libraryItem && openOrReturn(`/item/${libraryItem.Id}`));

  /** "Weitere Staffeln": dieselbe Staffelauswahl wie der Eintrag im Menue. */
  const moreSeasonsBtn = h('button', { class: 'btn glass lg seerr-more-seasons', type: 'button', 'data-action': 'more-seasons', title: t('seerr.page.moreSeasonsHint') }, icon('plus', 20), h('span', null, t('seerr.page.moreSeasons')));

  const requestTitle = () => t(`seerr.page.request.${Requests.requestKind({ mediaType, status, seasonList: seasonList() })}`);
  const requestLabel = h('span');
  const requestBtn = h('button', { class: 'btn primary lg seerr-request', type: 'button' }, icon('plus', 20), requestLabel);

  for (const b of [moreSeasonsBtn, requestBtn]) b.addEventListener('click', () => startRequest());

  /** Unsichtbare Knopfreihe, die den Platz haelt: dieselben Knoepfe ohne Aktion, fuer niemanden sichtbar oder erreichbar. */
  function placeholderRow(withMoreSeasons) {
    const main = h('button', { class: 'btn glass lg detail-play', type: 'button', tabindex: '-1' }, icon('layers', 20), h('span', null, libraryLabel));
    const beside = withMoreSeasons ? h('button', { class: 'btn glass lg', type: 'button', tabindex: '-1' }, icon('plus', 20), h('span', null, t('seerr.page.moreSeasons'))) : null;
    return h('div', { class: 'seerr-row-placeholder', 'aria-hidden': 'true', inert: '' }, main, beside);
  }

  let account = { state: null, el: null };
  /** Seerr eingerichtet, das Konto aber (noch) nicht bestaetigt: den Stand sagen statt still keine Anfrage anzubieten; sonst null. */
  function accountLine() {
    const s = seerrState();
    if (s === account.state) return account.el;
    account = { state: s, el: null };
    if (s === 'none' || s === 'connected') return null;
    const line = (...parts) => h('div', { class: 'seerr-page-check' }, ...parts);
    if (s === 'checking') account.el = line(h('span', { class: 'spinner', 'aria-hidden': 'true' }), h('span', null, t('seerr.page.checking')));
    else if (s === 'unauthorized') account.el = line(h('span', null, t('req.expiredTitle')), h('a', { class: 'btn glass sm', href: '#/settings/seerr' }, t('req.signInAgain')));
    else account.el = line(h('span', null, `Seerr: ${t(`conn.${s}`)}`), h('button', { class: 'btn glass sm', type: 'button', onclick: () => runSeerrCheck() }, t('seerr.recheck')));
    return account.el;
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
      [...(backdrop.trailerPlaying() ? [{ id: 'hideTrailer', icon: 'x', label: t('trailer.hide') }] : [])]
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
        else if (e.id === 'hideTrailer') backdrop.hideTrailer();
      }
    })
  );

  /** Knoepfe, Stand und Hinweis nach dem tatsaechlichen Stand. */
  function paintActions() {
    const tag = seerrTitleTag(status, { request: details?.latestRequest ?? null, size: 'regular' });
    // Nicht "Verfuegbar" bei einem Titel der Mediathek: dort steht "Zur Serie" / "Zum Film"
    tagHost.replaceChildren(...(tag && !(status === SeerrState.SEERR_MEDIA.AVAILABLE && inLibrary()) ? [h('div', { class: 'tags regular on-page' }, tag)] : []));
    tagHost.hidden = !tagHost.childElementCount;
    requestLabel.textContent = requestTitle();
    const focused = actions.contains(document.activeElement) ? document.activeElement : null; // vor dem Sperren gemessen: danach verliert ein Knopf den Fokus
    for (const b of [moreSeasonsBtn, requestBtn]) {
      b.disabled = quotaGone() || seasonsPending();
      b.classList.toggle('loading', busy);
      b.setAttribute('aria-busy', String(busy));
    }
    const list = [];
    if (inLibrary() && !awaitsSeasons()) {
      rowShown = true;
      list.push(libraryBtn);
      if (moreSeasonsBeside()) list.push(moreSeasonsBtn);
    } else if (rowPending()) list.push(placeholderRow(awaitsSeasons()));
    else if (canRequestMore()) list.push(requestBtn);
    if (moreEntries().length) list.push(moreBtn);
    const line = accountLine();
    if (line) list.push(line);
    // Der Ton-Knopf des Trailers (detail-backdrop.js) bleibt am Ende der Reihe
    arrange(actions, [...list, actions.querySelector(':scope > .trailer-ctl')].filter(Boolean));
    // Der gedrueckte Knopf ging oder ist jetzt gesperrt (das Kontingent ist erschoepft): der naechste der Reihe
    if (focused && (focused.disabled || !actions.contains(document.activeElement))) tabStops(actions)[0]?.focus({ preventScroll: true });
    actions.hidden = !list.length;
    const reason = requestNote();
    if (note.textContent !== reason) note.textContent = reason; // unveraendert laese ihn ein Bildschirmleser noch einmal vor
    note.hidden = !reason;
  }

  /** Hinweis unter den Knoepfen: Fehler, gesperrt, fehlendes Recht, Kontingent. */
  function requestNote() {
    if (error) return error;
    if (SeerrState.isBlocklisted(status)) return t('seerr.page.blocked');
    // Ohne Recht: der Grund, sobald es noch etwas anzufragen gaebe (auch offene Staffeln einer teilweise vorhandenen Serie; sonst stand dort nichts)
    const somethingOpen = SeerrState.isRequestable(status) || Requests.openSeasons(seasonList() ?? []).length > 0;
    if (seerrUser() && somethingOpen && !SeerrState.canRequest(perms(), movie)) return t(movie ? 'seerr.page.noRightMovie' : 'seerr.page.noRightTv');
    const q = quotaOfKind();
    if (q?.limit && q.remaining !== null && canRequestMore()) {
      const days = q.days ? tn('seerr.page.quotaDays', q.days) : '';
      return q.remaining <= 0 ? t('seerr.page.quotaGone', { limit: q.limit, days }) : t(movie ? 'seerr.page.quotaLeft' : 'seerr.page.quotaLeftSeasons', { left: q.remaining, limit: q.limit, days });
    }
    return '';
  }

  /**
   * "Merken"/"Gemerkt" (Merkliste von Seerr): schaltet sofort um und schickt es an Seerr; scheitert es, steht der alte Stand wieder da und ein Hinweis sagt
   * warum. Ein zweiter Klick waehrenddessen zaehlt nicht. Danach zeigt die Startseite die Merkliste neu.
   */
  async function toggleWatchlist() {
    if (watchBusy || !details) return;
    const title = details;
    const next = !title.onWatchlist;
    watchBusy = true;
    title.onWatchlist = next;
    try {
      await seerrApi.seerrSetWatchlist({ on: next, mediaType, tmdbId, title: titleText() });
      toast(t(next ? 'seerr.page.watchlistAdded' : 'seerr.page.watchlistRemoved'), { symbol: next ? 'bookmark-fill' : 'bookmark' }); // im Menue sieht man den neuen Stand erst beim naechsten Oeffnen
      document.dispatchEvent(new CustomEvent('seerr-changed'));
    } catch (e) {
      title.onWatchlist = !next;
      if (await seerrExpired(e)) sayExpired();
      else toast(seerrMessage(e), { type: 'error' });
    } finally {
      watchBusy = false;
    }
  }

  // ---------- Abschnitte unter dem Kopf ----------
  const built = new Map(); // Abschnitt -> { key, el }: was gleich bleibt, bleibt stehen (nach einer Anfrage aendert sich nur die Liste der Staffeln)
  function section(name, content, build) {
    const key = JSON.stringify(content);
    if (built.get(name)?.key !== key) built.set(name, { key, el: build() });
    return built.get(name).el;
  }
  function paintSections() {
    if (!details) return;
    const seasons = () => {
      const rows = details.seasonList.map((s) => {
        const sub = [s.episodes ? tn('seerr.season.episodes', s.episodes) : '', s.airDate ? s.airDate.slice(0, 4) : ''].filter(Boolean).join(' · ');
        return h('div', { class: 'seerr-season' }, h('span', { class: 'seerr-season-name' }, s.name), h('span', { class: 'seerr-season-sub' }, sub), h('span', { class: 'grow' }), seerrTitleTag(s.status));
      });
      return h('section', { class: 'seerr-seasons' }, h('h2', null, t('seerr.page.seasons')), h('div', { class: 'seerr-season-list' }, rows));
    };
    // Besetzung wie auf der Detailseite (dieselbe Reihe): vorn Regie bzw. die Schoepfer und Drehbuch, dann die Darsteller mit Rolle, hinten Produktion und Musik;
    // jede Person mit Nummer fuehrt auf ihre Seite
    const cast = window.JCPerson.seerrCast(details);
    const groups = Facts.informationGroups(details, { imdb: extras.imdb, lang: getLocale(), region: regionOf() });
    const links = Links.forSeerr({ mediaType, tmdbId, imdb: details.library?.imdb });
    arrange(sections, [
      !movie && details.seasonList.length ? section('seasons', details.seasonList, seasons) : null,
      section('cast', cast, () => castRow(cast)),
      relatedHost,
      groups.length || links.length ? section('info', [groups, links], () => infoBlock(t('detail.information'), groups, links)) : null
    ].filter(Boolean));
  }

  // Weitere Titel: Filmreihe, Empfohlen, Aehnliche Titel (je mit Stand; eine Karte oeffnet die Mediathek oder die Seite bei Seerr)
  const relatedHost = h('div', { class: 'seerr-related' });
  const extras = {}; // je Art, was Seerr dazu nannte; was fehlt, kam noch nicht
  const EXTRAS = {
    recommended: () => seerrApi.seerrRelated({ mediaType, tmdbId, kind: 'recommendations' }),
    similar: () => seerrApi.seerrRelated({ mediaType, tmdbId, kind: 'similar' }),
    collection: async () => (details.collection ? (await seerrApi.seerrCollection(details.collection.id)).filter((x) => x.id !== tmdbId) : []),
    imdb: async () => (movie ? seerrApi.seerrImdb(tmdbId) : null)
  };
  function paintRelated() {
    const rowOf = (kind, title) => (extras[kind]?.length ? section(kind, extras[kind], () => row(title, extras[kind], { render: (r, i) => requestCard(r, i) })) : null);
    arrange(relatedHost, [rowOf('collection', details.collection?.name ?? t('seerr.page.collection')), rowOf('recommended', t('seerr.page.recommended')), rowOf('similar', t('detail.similar'))].filter(Boolean));
  }

  // ---------- Laden ----------
  let latest = null; // die juengste Abfrage der Einzelheiten
  /** Holt die Einzelheiten von Seerr: null, wenn sie da sind, sonst der Fehler (der bisherige Stand bleibt). Eine ueberholte Abfrage antwortet mit der juengsten. */
  function loadDetails() {
    const mine = (async () => {
      const [d, failure] = await seerrApi.seerrDetails({ mediaType, mediaId: tmdbId }).then((x) => [x, null], (e) => [null, e]);
      detailsChecked = true;
      if (mine !== latest) return latest;
      if (d) {
        details = d;
        status = d.status;
      }
      return failure;
    })();
    latest = mine;
    return mine;
  }

  let extrasRun = null;
  /**
   * Was unter der Besetzung steht, nebeneinander und zusammen gesetzt (die Seite ordnet sich darunter einmal). Scheitert eine Abfrage, bleibt die Reihe weg, bis
   * die Seite wieder nachlaedt: dann fragt sie nur nach dem, was fehlt.
   */
  async function loadExtras() {
    const missing = Object.keys(EXTRAS).filter((kind) => !(kind in extras));
    if (!missing.length || extrasRun) return;
    extrasRun = Promise.all(missing.map((kind) => EXTRAS[kind]().then((found) => (extras[kind] = found), () => {})));
    await extrasRun;
    extrasRun = null;
    if (destroyed) return;
    paintRelated();
    paintSections();
  }

  let completed = false;
  /** Sobald die Einzelheiten zum ersten Mal da sind: was erst mit ihnen kommt. */
  function complete() {
    if (completed || !details) return;
    completed = true;
    backdrop.setTrailer(details.trailerKey, actions);
    loadExtras();
  }

  async function loadQuota() {
    if (!seerrUser()) return;
    const run = (quotaRun = seerrApi.seerrQuota().catch(() => null));
    const found = await run;
    if (run !== quotaRun) return; // eine neuere Abfrage laeuft
    quotaRun = null;
    quota = found;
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
    if (destroyed) return;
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

  // ---------- Anfragen ----------
  async function startRequest() {
    const blocked = () => busy || seasonsPending() || quotaGone() || !canRequestMore(); // ein zweiter Klick waehrend der Anfrage fragt nicht doppelt an
    if (blocked()) return;
    if (movie || !details.seasonList.length) return request(null); // nennt Seerr keine Staffeln: die ganze Serie
    if (quotaRun) {
      // Die Auswahl richtet sich nach dem Kontingent, und es ist noch unterwegs. Nur wer merklich wartet, sieht den Knopf arbeiten
      const where = location.hash;
      busy = true;
      const soon = setTimeout(paintActions, 150);
      await quotaSoon(quotaRun);
      clearTimeout(soon);
      busy = false;
      if (destroyed) return;
      paintActions();
      if (blocked() || location.hash !== where) return;
    }
    const chosen = await chooseSeasons({ title: titleText(), seasons: details.seasonList, left: Requests.seasonsLeft(quotaOfKind()) });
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
      const r = await seerrApi.seerrRequest({ mediaType, mediaId: tmdbId, ...(seasons ? { seasons } : {}) });
      status = r?.mediaStatus ?? SeerrState.SEERR_MEDIA.PENDING;
      await afterRequest();
    } catch (e) {
      // Bei beidem kam die Anfrage nicht an
      if (e.code === 'SEERR_AUTH' || window.JCConnectionTrouble.isRedirect(e.status)) {
        if (!(await seerrExpired(e))) error = seerrMessage(e); // sonst sagt es die Reihe (accountLine)
      } else {
        await afterRequest();
        const taken = Requests.arrived({ seasons, seasonList: details?.seasonList, before, status });
        const nothing = e.code === 'SEERR_NO_SEASONS'; // Seerr hat nichts angelegt: die Staffeln hat eben jemand anderes angefragt, oder es kennt sie nicht
        if (e.status === 409 || (nothing && taken)) error = t('seerr.page.already');
        else if (nothing || e.code === 'SEERR_QUOTA') error = seerrMessage(e);
        else if (e.status === 403) error = t('seerr.page.denied');
        else if (!taken) error = t('seerr.page.unsure', { msg: e.message });
      }
    } finally {
      busy = false;
      if (!destroyed) {
        paintHead();
        paintSections();
        complete();
      }
    }
  }

  /** Nach einer Anfrage: Stand, Staffeln und Kontingent neu; alle Karten des Titels zeigen den Stand, und die uebrigen Seiten holen ihren neu. */
  async function afterRequest() {
    await loadDetails();
    await loadQuota();
    showStatuses([{ mediaType, id: tmdbId, status }]);
    document.dispatchEvent(new CustomEvent('seerr-changed'));
  }

  // ---------- Aufbau ----------
  const showPage = () => {
    body.replaceChildren(head, overviewCol, sections);
    widthWatch?.disconnect();
    widthWatch = onWidthChange(info, paintMeta);
  };

  async function build() {
    if (!state.seerr) return void showPageStatus(el, seerrStatus('Seerr-Titel'));
    showPageStatus(el, null);
    if (known) {
      paintHead();
      showPage();
    } else body.replaceChildren(h('div', { class: 'detail-loading' }, h('div', { class: 'sk sk-title-lg' }), h('div', { class: 'sk sk-line' }), h('div', { class: 'sk sk-line short' })));
    const quick = findLibraryItem();
    loadQuota();
    const failure = await loadDetails();
    if (destroyed) return;
    if (failure) return showFailure(failure);
    known ??= details;
    paintHead();
    showPage();
    paintSections();
    complete();
    // Erst der schnelle Weg; fand er nichts, die uebrigen (nur fuer Titel, die Seerr vorhanden nennt), ohne die Reihen der Seite aufzuhalten
    quick.then(findLibraryItemThoroughly);
  }

  /** Seerr nennt die Einzelheiten nicht: der Grund mit "Erneut versuchen", unter dem Kopf mit dem, was die Karte wusste, ohne Karte fuer die ganze Seite. */
  async function showFailure(e) {
    const expired = await seerrExpired(e);
    if (destroyed) return;
    settleLogo();
    paintActions();
    if (known) return void sections.replaceChildren(...(expired ? [] : [pageStatus({ kind: 'failed', text: pageError(e, 'Seerr-Titel'), retry: load, inline: true })]));
    body.replaceChildren();
    showPageStatus(el, expired ? seerrStatus('Seerr-Titel') : pageStatus({ kind: 'failed', text: pageError(e, 'Seerr-Titel'), retry: load }));
  }

  let loading = null;
  const load = () => (loading ??= build().finally(() => (loading = null)));
  /** Seerr ist wieder da: fragte die Seite noch davor, danach noch einmal, wenn es nichts wurde. */
  const loadAgain = () => (loading ? loading.then(() => details || destroyed || load()) : load());
  load();

  /** Still nachladen: Stand, Staffeln und Kontingent, und ob der Titel inzwischen in der Mediathek liegt. Was die Seite gerade selbst aendert, zaehlt mehr. */
  async function refresh() {
    if (!details) return void loadAgain();
    if (busy || watchBusy || loading) return;
    const failure = await loadDetails();
    if (destroyed || busy) return;
    if (!failure) error = ''; // der Hinweis zur letzten Anfrage galt dem alten Stand
    loadQuota();
    paintHead();
    paintSections();
    loadExtras();
    if (libraryItem || !SeerrState.isPresent(status)) return;
    thoroughDone = false; // noch einmal alle Wege; ohne Platzhalter, die Reihe steht ja schon
    findLibraryItem().then(findLibraryItemThoroughly);
  }

  let connected = !!seerrUser();
  const onConnection = () => {
    const before = connected;
    connected = !!seerrUser();
    paintActions();
    if (!connected || before) return;
    // Seerr antwortet wieder (angemeldet, erreichbar): nachholen, was ohne ihn fehlte. Ein neuer Aufbau fragt das Kontingent selbst; laeuft er schon, tat er es
    // noch ohne Konto
    if (details) loadExtras();
    else loadAgain();
    if (!quota && !quotaRun) loadQuota();
  };
  document.addEventListener('connection-state', onConnection);

  return {
    el,
    activate() {
      backdrop.activate();
      paintMeta(); // wie auf der Detailseite: aenderten sich die Angaben, waehrend sie nicht im Bild war, entstand die Zeile ohne Mass
    },
    deactivate: backdrop.deactivate,
    refreshContent: refresh,
    /** Bei Seerr hat sich etwas geaendert (eine Anfrage auf einer anderen Seite). */
    seerrChanged: refresh,
    destroy() {
      destroyed = true;
      clearTimeout(seasonsWait);
      backdrop.deactivate();
      widthWatch?.disconnect();
      more.disconnect();
      document.removeEventListener('connection-state', onConnection);
    }
  };
}
