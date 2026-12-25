// Listen von Seerr als Raster (wie SeerrBrowseView der Apple-App), seitenweise nachgeladen; Karten zum Anfragen (request-card.js), jeder Titel einmal
// (TMDB wiederholt Titel ueber Seitengrenzen). Aufbau wie das Raster der Mediathek (library.js).
// - Seite hinter "Beliebte Filme" und "Beliebte Serien" der Startseite (Build 94): die beliebten Titel, wahlweise auf ein Genre beschraenkt.
// - "Entdecken" unter Filme und Serien (Apple 116.13, `embedded`): Eintrag der Bibliotheksauswahl, ohne eigene Seite. Titel "Entdecken", darunter die
//   Wahl ("Beliebt · Action"), neben dem Titel die Bibliotheksauswahl des Reiters; das Menue "Liste und Filter" waehlt die Liste (Beliebt, Im Trend,
//   Demnaechst), das Genre (nur bei "Beliebt", nur das kennt Seerr mit Genre) und "Nur Fehlende" (gemerkt; blendet nur ganz Vorhandenes aus). Ohne Seerr
//   "Seerr nicht verbunden" mit dem Weg zur Einrichtung, abgelaufen "Erneut anmelden".
import { h, icon, replaceKeepingFocus } from '../dom.js';
import { t } from '../i18n.js';
import { runSeerrCheck, seerrState } from '../connection.js';
import { openLoadingMenu, openMenu, pageScroller, pageStatus, posterSkeletons, resultSwap, riseGate } from '../ui.js';
import { store } from '../utils.js';
import { seerrStatus } from '../seerr-status.js';
import { requestCard } from './request-card.js';
import { pageError } from '../trouble.js';

const HomeRows = window.JCHomeRows;
const ONLY_MISSING = 'discover:onlyMissing';
/** Symbol je Liste (Apple 121.10, SeerrBrowseList.symbol). */
const LIST_ICONS = { popular: 'flame', trending: 'trend', upcoming: 'calendar-clock' };

/**
 * @param {{ type: 'movie'|'tv', embedded?: { switcher: HTMLElement } | null }} opts embedded: als "Entdecken" im Reiter, mit dessen Bibliotheksauswahl
 * (der Knopf wandert in die Kopfzeile dieser Ansicht). Das Element ist dann ohne eigenen Kasten (display: contents) und steht in der Seite des Reiters.
 */
export function discoverView({ type, embedded = null }) {
  const movies = type === 'movie';
  const rowId = movies ? 'seerrPopularMovies' : 'seerrPopularSeries';
  const el = embedded ? h('div', { class: 'discover-embedded' }) : h('div', { class: 'page library discover', 'data-glow': 'requests' });
  const titleEl = h('h1', null, embedded ? t('discover.title') : t(`home.${rowId}`));
  const subEl = h('span', { class: 'count discover-choice' });
  const controls = h('div', { class: 'lib-controls' });
  const grid = h('div', { class: 'grid chunked' });
  const sentinel = h('div', { class: 'sentinel' });
  const switchHost = embedded ? h('span', { class: 'lib-switch' }, embedded.switcher) : null;
  el.append(h('header', { class: 'lib-head' }, h('div', { class: 'lib-title' }, titleEl, switchHost, subEl), controls), grid, sentinel);

  let list = 'popular'; // "Entdecken" oeffnet immer mit den beliebten Titeln; die Seite hinter der Reihe kennt nur sie
  let genre = null; // { id, name } oder null (alle)
  let genres = null; // Genres von Seerr: die Liste oder das Versprechen darauf; null, solange sie niemand brauchte
  let onlyMissing = embedded ? !!store.get(ONLY_MISSING, false) : false;
  let titles = []; // alle geladenen Titel der Wahl; zu sehen ist davon `visible()`
  let page = 0;
  let hasMore = true;
  let loading = false;
  let loadError = null;
  let destroyed = false;
  let generation = 0;
  const seen = new Set();
  const rise = riseGate(); // Auftritt der Karten (Apple 117.4)

  const visible = (xs) => HomeRows.browseVisible(xs, onlyMissing);
  /**
   * Steht Seerr nicht zur Verfuegung ("Entdecken"): der Hinweis an Stelle der Liste, nichts wird abgefragt. Ist die Anmeldung abgelaufen, bleibt eine
   * schon geladene Liste stehen (wie Apple); `empty`: es soll eine neue geladen werden.
   */
  function gate(empty = !titles.length) {
    const s = seerrState();
    if (!embedded || !(s === 'none' || (s === 'unauthorized' && empty))) return null;
    return seerrStatus('Entdecken', { symbol: 'sparkle', text: t('discover.noSeerrText') });
  }

  const skeletons = () => grid.append(h('div', { class: 'grid-chunk' }, posterSkeletons(18)));
  // Eine andere Liste oder ein anderes Genre blendet das bisherige Raster aus; mit der ersten Seite geht es nach oben (Apple 115.5, wie die Mediathek)
  const swap = resultSwap(grid, { placeholder: skeletons, top: () => el.isConnected && pageScroller()?.scrollTo?.({ top: 0 }) });

  const observer = new IntersectionObserver((entries) => entries.some((x) => x.isIntersecting) && loadMore(), { root: pageScroller(), rootMargin: '900px 0px' });
  const rearm = () => {
    if (destroyed) return;
    observer.unobserve(sentinel);
    observer.observe(sentinel);
  };

  /**
   * Hinweis, wenn nichts zu sehen ist: alles Geladene ist vorhanden ("Nur Fehlende"), oder Seerr kennt nichts. Solange Seerr weitere Seiten hat, kommen
   * sie, bis dahin der Ladehinweis (wie Apple: blendet "Nur Fehlende" alles Geladene aus, wird weiter geladen).
   */
  function emptyStatus() {
    grid.querySelectorAll(':scope > .page-status:not(.inline)').forEach((s) => s !== loadError && s.remove());
    if (visible(titles).length || loadError) return;
    if (hasMore) return grid.append(pageStatus({ kind: 'loading', title: t('action.loading') }));
    grid.append(titles.length
      ? pageStatus({ symbol: 'check-circle', title: t('discover.allThereTitle'), text: t('discover.allThereText') })
      : pageStatus({ symbol: 'film', title: t('discover.emptyTitle'), text: t('discover.emptyText') }));
  }

  async function loadMore(reset = false) {
    if (destroyed) return;
    if (reset) {
      const blocked = gate(true);
      if (blocked) {
        // Eine laufende Abfrage gilt nicht mehr; kommt Seerr wieder, laedt die Liste neu (onConnection)
        generation++;
        loading = false;
        loadError = null;
        titles = [];
        seen.clear();
        page = 0;
        hasMore = true;
        observer.disconnect();
        swap.settle();
        grid.append(blocked);
        return;
      }
    }
    if ((loading || loadError) && !reset) return;
    if (reset) {
      generation++;
      page = 0;
      hasMore = true;
      loadError = null;
      titles = [];
      seen.clear();
      swap.begin();
      observer.disconnect();
      observer.observe(sentinel);
    }
    if (!hasMore) return;
    loading = true;
    const gen = generation;
    try {
      const r = await window.jc.seerrDiscover({
        path: HomeRows.browsePath(list, movies),
        page: page + 1,
        genre: HomeRows.browseHasGenres(list) ? genre?.id ?? null : null,
        mediaType: movies ? 'movie' : 'tv'
      });
      if (gen !== generation || destroyed) return;
      if (page === 0) swap.settle();
      page = r.page;
      const opening = !grid.querySelector('.card:not(.sk-card)'); // noch keine Karte zu sehen: diese treten auf
      const fresh = r.titles.filter((x) => !seen.has(x.id));
      fresh.forEach((x) => seen.add(x.id));
      titles = titles.concat(fresh);
      // Eine Seite ohne neue Titel beendet die Liste, auch wenn Seerr mehr verspricht (sonst fragte das Nachladen endlos weiter)
      hasMore = r.hasMore && fresh.length > 0;
      const shown = visible(fresh);
      if (shown.length) {
        const chunk = h('div', { class: 'grid-chunk' });
        shown.forEach((x, i) => chunk.append(requestCard(x, i)));
        grid.append(chunk);
        // Die ersten Karten treten zeilenweise auf, weitere Seiten nur, solange nicht gerollt wurde (Apple 117.4, riseGate)
        if (opening) rise.open(chunk.children);
        else rise.add(chunk.children);
      }
      emptyStatus();
      if (hasMore) rearm();
      else observer.disconnect();
    } catch (e) {
      if (gen !== generation || destroyed || e.code === 'SEERR_STALE') return;
      // Anmeldung abgelaufen: erst Seerr pruefen (wie die Anfragen). Steht danach "abgelaufen", zeigt "Entdecken" den Hinweis mit "Erneut anmelden"
      // (onConnection, die Abfrage ist dann ueberholt); sonst gilt der Fehler
      if (e.code === 'SEERR_AUTH') {
        await runSeerrCheck({ quiet: true }).catch(() => {});
        if (gen !== generation || destroyed) return;
      }
      if (page === 0) {
        loadError = pageStatus({ kind: 'failed', text: pageError(e, 'Entdecken'), retry: () => loadMore(true) });
        swap.settle();
        grid.append(loadError);
      } else {
        loadError = pageStatus({ kind: 'failed', text: pageError(e, 'Entdecken'), inline: true, retry: () => {
          loadError?.remove();
          loadError = null;
          return loadMore();
        } });
        grid.append(loadError);
      }
    } finally {
      if (gen === generation) loading = false;
    }
  }

  /** "Nur Fehlende" umgeschaltet: dieselben Titel, nur was zu sehen ist, aendert sich (kein Laden, kein Auftritt). */
  function regrid() {
    // Waehrend die erste Seite laedt (Platzhalter stehen da), gilt die Wahl, sobald sie kommt
    if (gate() || (loading && page === 0)) return;
    grid.querySelectorAll(':scope > .grid-chunk').forEach((c) => c.remove());
    const shown = visible(titles);
    if (shown.length) {
      const chunk = h('div', { class: 'grid-chunk' });
      shown.forEach((x, i) => {
        const c = requestCard(x, i);
        c.classList.add('settled');
        chunk.append(c);
      });
      grid.prepend(chunk);
    }
    emptyStatus();
    if (hasMore && !loadError) rearm();
  }

  /** Die Wahl neben dem Titel ("Beliebt · Action"); ohne Seerr gibt es keine Liste zu nennen. */
  function describe() {
    if (!embedded) return;
    subEl.textContent = seerrState() === 'none' ? '' : [t(`discover.list.${list}`), HomeRows.browseHasGenres(list) ? genre?.name : null].filter(Boolean).join(' · ');
  }

  /** Genres von Seerr: einmal geholt, solange die Seite steht; eine gescheiterte Abfrage wird beim naechsten Mal neu gestellt. */
  function loadGenres() {
    if (genres) return genres;
    const asked = window.jc.seerrGenres(movies ? 'movie' : 'tv');
    genres = asked;
    asked.then(
      (list) => (genres = list),
      () => (genres = null)
    );
    return asked;
  }

  /** Wahl des Genres; `back`: als Untermenue von "Liste und Filter", vorn "Zurueck" und die Ueberschrift (wie die Untermenues im Menue "…"). */
  function pickGenre(anchor, back = null) {
    const head = back ? [{ back: true, icon: 'chevron-left', label: t('action.back') }, { header: true, label: t('discover.genre') }] : [];
    openLoadingMenu(
      anchor,
      {
        load: loadGenres,
        fixed: [...head, { genre: null, label: t('lib.allGenres'), selected: !genre }],
        entries: (list) => list.map((g) => ({ genre: g, label: g.name, selected: g.id === genre?.id })),
        failed: t('lib.genresFailed')
      },
      {
        maxHeight: 420,
        align: back ? 'right' : 'left',
        onPick: (e) => {
          if (e.back) return back();
          if (e.genre?.id === genre?.id) return; // dieselbe Wahl: das Raster bleibt, wie es ist
          genre = e.genre;
          buildControls();
          loadMore(true); // nach oben erst mit dem neuen Ergebnis (resultSwap)
        }
      }
    );
  }

  function buildControls() {
    describe();
    if (!embedded) {
      const btn = h('button', { class: 'btn glass sm', type: 'button', 'data-action': 'genre', 'aria-haspopup': 'menu' }, icon('masks', 16), h('span', null, genre?.name ?? t('lib.allGenres')), icon('chevron-down', 14));
      btn.addEventListener('click', () => pickGenre(btn));
      replaceKeepingFocus(controls, btn);
      return;
    }
    // "Liste und Filter" (Apple: ein Menue rechts in der Kopfzeile): die Liste, das Genre als Untermenue (nur bei "Beliebt"), "Nur Fehlende"
    const filtering = (HomeRows.browseHasGenres(list) && !!genre) || onlyMissing;
    const btn = h('button', { class: `btn glass sm discover-options${filtering ? ' on' : ''}`, type: 'button', 'data-action': 'options', 'aria-haspopup': 'menu', disabled: seerrState() === 'none' },
      icon('filter', 16), h('span', null, t('discover.options')), icon('chevron-down', 14));
    const open = () => {
      const withGenres = HomeRows.browseHasGenres(list);
      if (withGenres) Promise.resolve(loadGenres()).catch(() => {}); // sie sind dann meist schon da, wenn man das Untermenue oeffnet
      // Jede Liste mit ihrem Symbol, der Haken vorn an der gewaehlten (Apple 121.10, SeerrBrowseList.symbol)
      const entries = HomeRows.BROWSE_LISTS.map((l) => ({ id: `list:${l}`, label: t(`discover.list.${l}`), icon: LIST_ICONS[l], selected: l === list }));
      // Das Genre nur bei "Beliebt" (wie Apple) und nicht, wenn Seerr keine nennt
      if (withGenres && genres?.length !== 0) entries.push({ separator: true }, { id: 'genre', icon: 'masks', label: t('discover.genre'), sub: genre?.name ?? t('lib.allGenres'), next: true });
      // Ein Schalter: ausgeschaltet der leere Kreis, eingeschaltet der Haken (wie die Wahl der Liste darueber)
      entries.push({ separator: true }, { id: 'missing', label: t('discover.onlyMissing'), icon: 'circle-dashed', selected: onlyMissing });
      openMenu(btn, entries, {
        align: 'right',
        columns: false,
        onPick: (e) => {
          if (e.id === 'genre') return pickGenre(btn, open);
          if (e.id === 'missing') {
            onlyMissing = !onlyMissing;
            store.set(ONLY_MISSING, onlyMissing);
            buildControls();
            return regrid();
          }
          const next = String(e.id).slice(5);
          if (next === list) return;
          list = next;
          if (!HomeRows.browseHasGenres(list)) genre = null; // ein Genre kennt nur die Liste der beliebten Titel
          buildControls();
          loadMore(true);
        }
      });
    };
    btn.addEventListener('click', open);
    replaceKeepingFocus(controls, btn);
  }

  /**
   * Stand von Seerr geaendert: gerade verbunden oder neu angemeldet, kommt die Liste, ohne dass man die Seite verlaesst; getrennt der Hinweis. Eine schon
   * geladene Liste bleibt, wenn die Anmeldung ablaeuft (wie Apple: der Hinweis nur ohne Titel).
   */
  let lastState = seerrState();
  function onConnection() {
    if (destroyed || !embedded) return;
    const s = seerrState();
    if (s === lastState) return;
    lastState = s;
    buildControls();
    if (gate() || (!titles.length && !loading)) loadMore(true);
  }

  buildControls();
  observer.observe(sentinel);
  loadMore(true);
  if (embedded) document.addEventListener('connection-state', onConnection);
  return {
    el,
    destroy() {
      destroyed = true;
      observer.disconnect();
      rise.close();
      document.removeEventListener('connection-state', onConnection);
    }
  };
}
