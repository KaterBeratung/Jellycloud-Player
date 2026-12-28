import { h, icon, replaceKeepingFocus } from '../dom.js';
import { t, tn } from '../i18n.js';
import { api, isFolder, itemsById } from '../api.js';
import { state } from '../state.js';
import { card, fillGrid, openLoadingMenu, openMenu, pageScroller, pageStatus, posterSkeletons, refreshCards, resultSwap, riseGate, segmented } from '../ui.js';
import { store } from '../utils.js';
import { playSeries } from '../actions.js';
import { libraryMemory, rememberSelection } from '../library-memory.js';
import { discoverView } from './discover.js';
import { pageError } from '../trouble.js';

const PAGE = 60;
const DISCOVER = 'discover'; // Eintrag "Entdecken" in der Wahl der Bibliothek (Kennungen von Bibliotheken sind 32 Hex-Zeichen)
const LF = window.JCLibraryFilter; // Buchstabenfilter, Auswahl und ihr Gedaechtnis (src/shared/library-filter.js)

/**
 * Sortierungen mit ihrer Grundrichtung und ihrem Symbol (Apple 121.10, FilterMenuSymbol). Die Stelle in der Liste wird gemerkt: neue nur hinten
 * anfuegen. fixed: ohne Richtung (Zufall), ein zweites Waehlen aendert nichts.
 */
const SORTS = [
  { id: 'SortName', order: 'Ascending', key: 'sort.name', icon: 'textformat' },
  { id: 'DateCreated', order: 'Descending', key: 'sort.added', icon: 'calendar-plus' },
  { id: 'PremiereDate', order: 'Descending', key: 'sort.release', icon: 'calendar' },
  { id: 'CommunityRating', order: 'Descending', key: 'sort.rating', icon: 'star-line' },
  { id: 'Runtime', order: 'Ascending', key: 'sort.runtime', icon: 'clock' },
  { id: 'Random', order: 'Ascending', key: 'sort.random', icon: 'shuffle', fixed: true }
];

/** Grundeinstellung einer Bibliothek: eine Kollektion beginnt mit ihrem aeltesten Titel, wie ihre Reihe auf der Seite eines Titels (detail.js). */
const BY_YEAR = { ...LF.DEFAULTS, sort: SORTS.findIndex((s) => s.id === 'PremiereDate'), reversed: true };
const defaultsOf = (lib) => (lib.Type === 'BoxSet' ? BY_YEAR : LF.DEFAULTS);

/** Richtung einer Auswahl: die der Sortierung, umgekehrt, solange "reversed" gilt (zweites Waehlen derselben Sortierung, Apple 121.10). */
function sortOrder(prefs) {
  const sort = SORTS[prefs.sort] ?? SORTS[0];
  if (!prefs.reversed || sort.fixed) return sort.order;
  return sort.order === 'Ascending' ? 'Descending' : 'Ascending';
}

/** Name einer Sortierung, die gewaehlte mit ihrer Richtung ("Jahr ↓", wie Apple). */
function sortLabel(i, prefs) {
  const sort = SORTS[i];
  if (i !== prefs.sort || sort.fixed) return t(sort.key);
  return `${t(sort.key)} ${sortOrder(prefs) === 'Descending' ? '↓' : '↑'}`;
}

/** Symbol einer Bibliothek nach ihrer Art (Apple FilterMenuSymbol.library). */
const libraryIcon = (v) => ({ movies: 'film', tvshows: 'tv', boxsets: 'film-stack' })[v.CollectionType] ?? 'folder';

function queryFor(parent) {
  switch (parent.CollectionType) {
    case 'movies':
      return { includeItemTypes: 'Movie', recursive: true };
    case 'tvshows':
      return { includeItemTypes: 'Series', recursive: true };
    case 'boxsets':
      return { includeItemTypes: 'BoxSet', recursive: true };
    default:
      // Gemischte Ordner / Sammlungen: Ebene fuer Ebene durchsuchen
      return { recursive: false };
  }
}

const Nav = window.JCNav; // Reiter und Bibliotheken je Reiter (src/shared/nav.js)

/** Wonach der Server sortiert: in einer Kollektion zuerst nach dem Jahr, denn nicht jeder Titel hat ein Datum. */
function sortBy(parent, sort) {
  if (parent.Type === 'BoxSet' && sort.id === 'PremiereDate') return LF.COLLECTION_ORDER;
  return sort.id === 'SortName' ? 'SortName' : `${sort.id},SortName`;
}

/** Die Abfrage einer Auswahl ohne Buchstaben (Seiten des Rasters und Katalog der Buchstaben teilen sie). */
function listQuery(parent, base, prefs) {
  const sort = SORTS[prefs.sort] ?? SORTS[0];
  return {
    parentId: parent.Id,
    ...base,
    sortBy: sortBy(parent, sort),
    sortOrder: sortOrder(prefs),
    filters: prefs.filter === 'unwatched' ? 'IsUnplayed' : prefs.filter === 'favorites' ? 'IsFavorite' : undefined,
    genres: prefs.genre || undefined
  };
}

/**
 * Raster einer Bibliothek mit Filtern, Genre, Buchstabe und Sortierung; laedt seitenweise nach.
 * - Als Reiter (tab "movies" oder "shows", wie LibraryTab der Apple-App): alle Bibliotheken dieser Art, Wahl der Bibliothek neben dem Titel
 *   (Kollektionen unter Filme, dahinter "Entdecken" mit den Listen von Seerr, Apple 116.13), Titel "Filme" bzw. "Serien" (bei Kollektionen
 *   "Kollektionen"). Die Kopfzeile steht ab dem ersten Bild; die Wahl der Bibliothek wird je Reiter gemerkt, "Entdecken" nicht. Ambient Glow: Filme
 *   (auch Kollektionen und "Entdecken") bzw. Serien.
 * - Von der Startseite geoeffnet (id, "Neu in ..."): genau diese Bibliothek mit ihrem Namen; Ambient Glow der Mediatheken.
 */
export function libraryView({ id: openedId = null, tab = null } = {}) {
  const el = h('div', { class: 'page library', 'data-glow': tab === 'shows' ? 'series' : tab === 'movies' ? 'movies' : 'libraries' });
  const titleEl = h('h1', null, tab ? t(tab === 'shows' ? 'nav.shows' : 'nav.movies') : ' ');
  const countEl = h('span', { class: 'count' });
  const switchHost = h('span', { class: 'lib-switch' });
  const controls = h('div', { class: 'lib-controls' });
  const grid = h('div', { class: 'grid chunked' });
  const sentinel = h('div', { class: 'sentinel' });
  const head = h('header', { class: 'lib-head' }, h('div', { class: 'lib-title' }, titleEl, switchHost, countEl), controls);
  el.append(head, grid, sentinel);
  // Was zur Bibliothek gehoert; waehrend "Entdecken" ausgeblendet
  const libParts = [head, grid, sentinel];
  // "Entdecken" im Reiter (discover.js), solange gewaehlt
  let discover = null;

  let id = openedId;
  let prefs = { ...LF.DEFAULTS };
  let parent = null;
  // Katalog der Buchstaben je Abfrage ohne Buchstaben (LF.catalogKey), solange die Seite steht: das Menue "A–Z" und die Titel eines Buchstabens
  let catalogs = new Map();
  // Titel des gewaehlten Buchstabens bzw. des Zufalls in der Reihenfolge des Servers; seitenweise ueber ihre Kennungen geladen (byIds)
  let listIds = null;
  // Die Auswahl kam aus dem Gedaechtnis: gibt es zu ihrem Buchstaben keinen Titel mehr, faellt nur er auf "Alle" (Apple 115.4)
  let restoringLetter = false;
  let base = {};
  let start = 0;
  let total = Infinity;
  let loading = false;
  let destroyed = false;
  let generation = 0;
  let observer = null;
  let genres = null; // Genres der gezeigten Bibliothek: ihre Namen oder das Versprechen darauf; null, solange sie niemand brauchte
  // Hinweis eines gescheiterten Ladens: bis "Erneut versuchen", eine neue Auswahl oder ein Anlass zum stillen Nachladen kommt, laedt nichts nach. Sonst meldete
  // sich der Beobachter am Listenende gleich danach, lud ungefragt erneut und raeumte den Hinweis wieder weg (oder versuchte es beim Scrollen immer wieder).
  let loadError = null;
  // Der Server hat inzwischen vielleicht eine andere Liste: ein Anlass zum stillen Nachladen, der noch nicht an der Reihe war oder scheiterte. Bis sie neu
  // da ist, holt auch das Weiterblaettern sie von vorn: die naechste Seite allein laege versetzt, Titel staenden doppelt da oder fehlten (so bis 1.2.128).
  let stale = false;
  // Was jede Karte im Raster zeigt (Kennung -> Eintrag als Text): beim stillen Nachladen bleiben unveraenderte Karten, wie sie sind (refreshQuietly)
  let shown = new Map();
  const rise = riseGate(); // Auftritt der Karten (Apple 117.4)

  const onPlay = (item) => playSeries(item); // Serie: die naechste Folge (actions.js), sonst der Titel an seiner Stelle

  const skeletons = () => grid.append(h('div', { class: 'grid-chunk' }, posterSkeletons(18)));

  /** Die Zahl neben dem Titel und, ohne Titel, der Hinweis an Stelle des Rasters: mit gesetzten Filtern samt dem Weg zurueck zu allen. */
  function showTotal() {
    countEl.textContent = tn('lib.count', total);
    if (total) return;
    const filtered = LF.isFiltering(prefs);
    grid.append(pageStatus({ symbol: 'film', title: t(filtered ? 'lib.emptyTitle' : 'lib.emptyLibraryTitle'), text: t(filtered ? 'lib.emptyText' : 'lib.emptyLibraryText'), more: filtered ? [resetButton()] : [] }));
  }

  // Eine neue Auswahl blendet das bisherige Raster aus, statt es sofort durch Platzhalter zu ersetzen; mit ihrer ersten Seite geht es nach oben (Apple 115.5)
  const swap = resultSwap(grid, { placeholder: skeletons, top: () => el.isConnected && el.parentElement?.scrollTo?.({ top: 0 }) });

  const isShuffled = () => !!SORTS[prefs.sort]?.fixed;
  /** Gehoeren die Seiten zu einer Folge von Kennungen? Beim Buchstaben filtert der Server nicht, beim Zufall wuerfelt er je Anfrage neu. */
  const byIds = () => !!prefs.letter || isShuffled();

  /** Beobachter neu anlegen lassen: er meldet sich sofort, wenn das Ende der Liste im Blick ist. Noetig, weil er sich nur bei einer Aenderung meldet (siehe loadMore). */
  function rearm() {
    if (!observer || destroyed) return;
    observer.unobserve(sentinel);
    observer.observe(sentinel);
  }

  async function loadMore(reset = false) {
    if (destroyed || !parent) return;
    // Eine neue Auswahl (Filter, Sortierung, Genre) gilt sofort, auch wenn die vorige Liste noch laedt: deren Antwort verwirft die Generation unten.
    // Nur das Weiterblaettern (kein reset) wartet auf eine laufende Anfrage.
    if ((loading || loadError) && !reset) return;
    if (stale && !reset) return void ((await refreshQuietly(PAGE)) && catchUp());
    if (reset) {
      stale = false;
      generation++;
      start = 0;
      total = Infinity;
      loadError = null;
      listIds = null;
      shown = new Map();
      swap.begin();
    }
    if (start >= total) return;
    loading = true;
    const gen = generation;
    const first = start === 0;
    try {
      if (byIds() && !listIds) {
        // Die Titel aus dem Katalog der Abfrage ohne Buchstaben, in der Reihenfolge des Servers; nach Buchstaben filtert er nie selbst (Apple 115.3)
        const cat = await catalogFor(prefs);
        if (gen !== generation || destroyed) return;
        if (restoringLetter && prefs.letter && !cat.ids(prefs.letter).length) {
          // Zum gemerkten Buchstaben gibt es keinen Titel mehr: nur er faellt auf "Alle", der Rest der Auswahl bleibt
          restoringLetter = false;
          prefs = LF.keepingLetter(prefs, cat);
          return persist();
        }
        listIds = cat.ids(prefs.letter);
      }
      restoringLetter = false;
      let items;
      if (listIds) {
        const page = listIds.slice(start, start + PAGE);
        items = await itemsById(page); // in der Reihenfolge des Katalogs; was es nicht mehr gibt, faellt weg
        if (gen !== generation || destroyed) return;
        total = page.length ? listIds.length : start;
        start += page.length - items.length; // fehlende zaehlen trotzdem als gelesen, sonst stuende die naechste Seite versetzt
      } else {
        const r = await api.getItems({ ...listQuery(parent, base, prefs), startIndex: start, limit: PAGE });
        if (gen !== generation || destroyed) return;
        items = r.Items ?? [];
        total = r.TotalRecordCount ?? start + items.length;
        if (!items.length) total = start; // eine leere Seite beendet die Liste, auch wenn der Server mehr verspricht (sonst fragte das Nachladen endlos weiter)
      }
      if (first) swap.settle();
      // Kam vorn etwas dazu, ohne dass die App davon weiss, nennt die Seite einen gezeigten Titel noch einmal: er zaehlt als gelesen, steht aber nur einmal da
      const fresh = items.filter((it) => !shown.has(it.Id));
      // Jede Seite ein eigener Block (siehe .grid-chunk im CSS)
      if (fresh.length) {
        const chunk = h('div', { class: 'grid-chunk' });
        fresh.forEach((it, i) => chunk.append(card(it, { index: i, onPlay: isFolder(it) ? undefined : onPlay })));
        // Die ersten Karten der Auswahl treten zeilenweise auf, weitere Seiten nur, solange nicht gerollt wurde (Apple 117.4, riseGate)
        const opening = !shown.size;
        fresh.forEach((it) => shown.set(it.Id, JSON.stringify(it)));
        grid.append(chunk);
        if (opening) rise.open(chunk.children);
        else rise.add(chunk.children);
      }
      start += items.length;
      if (first) showTotal();
      else countEl.textContent = tn('lib.count', total);
      // Alles geladen: kein Beobachter mehr noetig. Sonst weiter, solange das Ende der Liste noch im Blick ist: der Beobachter meldet sich nur bei einer Aenderung, auf einem grossen
      // Bildschirm fuellt die erste Seite den Ansichtsbereich aber nicht, dann kaeme ohne diesen Anstoss nichts mehr nach. Er wird nach jeder Seite neu angelegt (Anstoss ueber die erste Meldung).
      if (start >= total) observer?.disconnect();
      else rearm();
    } catch (e) {
      if (gen !== generation || destroyed) return;
      if (first) {
        // Nichts geladen: der Fehler fuer die ganze Seite
        loadError = pageStatus({ kind: 'failed', text: pageError(e, 'Mediathek'), retry: () => loadMore(true) });
        swap.settle();
        grid.append(loadError);
      } else failAtEnd(e);
    } finally {
      if (gen === generation) loading = false; // eine veraltete Anfrage darf die laufende der neuen Auswahl nicht freigeben
    }
    catchUp();
  }

  /** Weiterblaettern gescheitert: was schon da ist, bleibt; der Fehler steht am Ende der Liste (wie in der Apple-App). */
  function failAtEnd(e) {
    loadError = pageStatus({ kind: 'failed', text: pageError(e, 'Mediathek'), inline: true, retry: () => {
      loadError?.remove();
      loadError = null;
      return loadMore();
    } });
    grid.append(loadError);
  }

  /** Holt versaeumte Anlaesse nach, sobald nichts mehr laedt; nach einem Fehler erst wieder beim naechsten Anlass oder beim Weiterblaettern. */
  async function catchUp() {
    while (stale && !discover && (await refreshQuietly()));
  }

  /**
   * Still nachladen (Apple 116.10, `reload(keepLoaded:)`; bei offener App jede Viertelstunde, actions.js contentChanged): so viele Titel, wie schon da sind, in
   * einer Anfrage, und das Raster an seinem Platz ersetzen. Kein Sprung an den Anfang, keine Platzhalter; unveraenderte Karten bleiben, wie sie sind (kein
   * Flackern), ebenso der Fokus (fillGrid). more: so viele Titel dazu (Weiterblaettern in einer veralteten Liste); nur dann zeigt ein Fehler sich, sonst
   * laesst er alles stehen. Steht schon einer da (der Server war weg), kommt mit der Liste auch, was er aufhielt: die erste oder die naechste Seite; bis dahin
   * bleibt er stehen. true: die Liste ist jetzt neu. Laeuft gerade ein Laden oder ist noch nichts geladen, bleibt es beim Vermerk (stale).
   */
  async function refreshQuietly(more = loadError && start ? PAGE : 0) {
    if (destroyed || !parent || loading || (total === Infinity && !loadError)) return false;
    loading = true;
    stale = false;
    const gen = generation;
    const failed = loadError;
    const had = start;
    try {
      let items;
      const count = Math.max(start, PAGE) + more;
      if (byIds()) {
        // Welche Titel es sind, kann sich geaendert haben: aus dem neuen Katalog so viele Kennungen wie bisher gelesen
        let ids = (await catalogFor(prefs)).ids(prefs.letter);
        if (gen !== generation || destroyed) return false;
        if (isShuffled()) {
          // Nicht neu wuerfeln: die bisherige Folge ohne das Verschwundene, Neues ans Ende
          const now = new Set(ids);
          const before = new Set(listIds);
          ids = [...[...before].filter((x) => now.has(x)), ...ids.filter((x) => !before.has(x))];
        }
        const wanted = ids.slice(0, count);
        items = await itemsById(wanted);
        if (gen !== generation || destroyed) return false;
        listIds = ids;
        start = wanted.length;
        total = ids.length;
      } else {
        const r = await api.getItems({ ...listQuery(parent, base, prefs), startIndex: 0, limit: count });
        if (gen !== generation || destroyed) return false;
        items = r.Items ?? [];
        start = items.length;
        total = r.TotalRecordCount ?? items.length;
      }
      if (!items.length && !shown.size && !failed) return true; // weiter leer: der Hinweis bleibt stehen, auch der Fokus auf "Filter zurücksetzen"
      loadError = null; // er geht mit dem Raster (fillGrid)
      const hadFocus = grid.contains(document.activeElement);
      const atRetry = !!failed?.contains(document.activeElement);
      const old = new Map([...grid.querySelectorAll('.card[data-item-id]')].map((c) => [c.dataset.itemId, c]));
      const next = new Map();
      const cards = items.map((it, i) => {
        const text = JSON.stringify(it);
        next.set(it.Id, text);
        const kept = old.get(it.Id);
        return kept && shown.get(it.Id) === text ? kept : card(it, { index: i % PAGE, onPlay: isFolder(it) ? undefined : onPlay });
      });
      shown = next;
      fillGrid(grid, cards, PAGE);
      showTotal();
      // Vom leeren Raster zum ersten Titel, oder umgekehrt an "Filter zurücksetzen"; von "Erneut versuchen" zum ersten Titel, der fehlte
      if (hadFocus && !grid.contains(document.activeElement)) ((atRetry && cards[had]) || grid.querySelector('.card, .page-status .btn'))?.focus({ preventScroll: true });
      if (start >= total) observer?.disconnect();
      else rearm();
      return true;
    } catch (e) {
      if (gen !== generation || destroyed) return false;
      stale = true;
      // Kam das Ende der Liste inzwischen in den Blick, meldet sich der Beobachter noch einmal: das Weiterblaettern holt dann alles in einer Anfrage
      if (failed) return false;
      if (more) failAtEnd(e);
      else if (start < total) rearm();
      return false;
    } finally {
      if (gen === generation) loading = false;
    }
  }

  /** Genre, Buchstabe und Ansicht zurueck auf alle, die Sortierung bleibt (Apple 115.3). */
  function resetButton(cls = '') {
    const b = h('button', { class: `btn glass sm${cls}`, type: 'button' }, icon('x', 16), h('span', null, t('lib.resetFilters')));
    b.addEventListener('click', () => {
      prefs = LF.clearing(prefs);
      persist();
    });
    return b;
  }

  function buildControls() {
    const sortBtn = h('button', { class: 'btn glass sm lib-sort', type: 'button', 'aria-haspopup': 'menu' }, icon('sort', 16), h('span', null, `${t('lib.sort')}: ${sortLabel(prefs.sort, prefs)}`), icon('chevron-down', 14));
    sortBtn.addEventListener('click', () =>
      openMenu(
        sortBtn,
        SORTS.map((s, i) => ({ id: i, label: sortLabel(i, prefs), icon: s.icon, selected: i === prefs.sort })),
        {
          onPick: (e) => {
            // Dieselbe Sortierung noch einmal kehrt die Richtung um (Apple 121.10); beim Zufall bleibt das Raster, wie es ist
            if (e.id === prefs.sort) {
              if (SORTS[e.id].fixed) return;
              prefs.reversed = !prefs.reversed;
            } else {
              prefs.sort = e.id;
              prefs.reversed = false;
              if (isShuffled()) catalogs.delete(LF.catalogKey(id, prefs)); // jede Wahl wuerfelt neu
            }
            persist();
          }
        }
      )
    );
    const genreBtn = h('button', { class: 'btn glass sm lib-genre', type: 'button', 'aria-haspopup': 'menu' }, icon('masks', 16), h('span', null, prefs.genre || t('lib.allGenres')), icon('chevron-down', 14));
    genreBtn.addEventListener('click', () =>
      openLoadingMenu(
        genreBtn,
        {
          load: loadGenres,
          fixed: [{ id: '', label: t('lib.allGenres'), selected: !prefs.genre }],
          entries: (list) => list.map((g) => ({ id: g, label: g, selected: g === prefs.genre })),
          failed: t('lib.genresFailed')
        },
        {
          maxHeight: 420,
          onPick: (e) => {
            if ((e.id || '') === (prefs.genre || '')) return;
            prefs.genre = e.id;
            persist();
          }
        }
      )
    );
    const seg = segmented(
      [
        { value: 'all', label: t('lib.filterAll') },
        { value: 'unwatched', label: t('lib.filterUnwatched') },
        { value: 'favorites', label: t('lib.filterFav') }
      ],
      prefs.filter,
      (v) => {
        prefs.filter = v;
        persist(false);
      },
      { label: t('lib.view') }
    );
    // "Filter zurücksetzen" (Apple 115.3): nur, solange etwas gefiltert ist. Vorn in der Zeile: die Knoepfe stehen rechtsbuendig, so rueckt beim
    // Erscheinen und Verschwinden keiner der anderen
    resetBtn = resetButton(' lib-reset');
    resetBtn.hidden = !LF.isFiltering(prefs);
    replaceKeepingFocus(controls, resetBtn, seg, genreBtn, letterButton(), sortBtn);
  }
  let resetBtn = null;

  /** Genres der gezeigten Bibliothek: einmal geholt, solange sie gewaehlt ist; eine gescheiterte Abfrage wird beim naechsten Mal neu gestellt. */
  function loadGenres() {
    if (genres) return genres;
    const asked = api.getGenres(id, base.includeItemTypes);
    genres = asked;
    asked.then(
      (list) => genres === asked && (genres = list),
      () => genres === asked && (genres = null)
    );
    return asked;
  }

  /**
   * Knopf "A–Z" (Apple 115.3, auf dem Mac ein Untermenue unter "Genre"): "Alle", dann die Buchstaben, zu denen es mit den uebrigen Filtern Titel gibt
   * (A bis Z, "#" ganz unten), der gewaehlte mit Haken, auch wenn es zu ihm gerade nichts gibt. Die Buchstaben kommen, sobald der Zeiger auf den Knopf
   * kommt oder er den Fokus bekommt (wie der Mac beim Hover); fehlen sie beim Klick noch, steht bis dahin "Wird geladen …" im Menue (openLoadingMenu).
   */
  function letterButton() {
    const label = t('lib.letter', { l: prefs.letter ?? t('lib.filterAll') });
    const b = h('button', { class: 'btn glass sm lib-letter', type: 'button', 'aria-haspopup': 'menu' }, icon('textformat', 16), h('span', null, label), icon('chevron-down', 14));
    const prepare = () => catalogFor(prefs).catch(() => {});
    b.addEventListener('pointerenter', prepare);
    b.addEventListener('focus', prepare);
    b.addEventListener('click', () =>
      openLoadingMenu(
        b,
        {
          load: () => catalogs.get(LF.catalogKey(id, prefs))?.value ?? catalogFor(prefs),
          fixed: [{ id: null, label: t('lib.filterAll'), selected: !prefs.letter }],
          entries: (cat) => LF.ordered([...cat.letters, ...(prefs.letter ? [prefs.letter] : [])]).map((l) => ({ id: l, label: l, selected: l === prefs.letter })),
          failed: t('lib.lettersFailed')
        },
        {
          maxHeight: 420,
          minWidth: 120,
          onPick: (e) => {
            if (e.id === prefs.letter) return;
            prefs.letter = e.id;
            persist();
          }
        }
      )
    );
    return b;
  }

  /**
   * Katalog zu einer Auswahl, fuer die Buchstaben und die Folge des Zufalls (ihre Abfrage ohne Buchstaben): Kennung und Sortiername aller Titel mit
   * denselben Filtern und derselben Sortierung wie das Raster, ohne Bilder, ohne Stand des Nutzers, ohne Gesamtzahl (Apple getSortNames). Je Abfrage
   * einmal, solange die Seite steht; eine gescheiterte Abfrage wird beim naechsten Mal neu gestellt.
   */
  function catalogFor(f) {
    const key = LF.catalogKey(id, f);
    const known = catalogs.get(key);
    if (known) return known.promise;
    const entry = { value: null, promise: null };
    entry.promise = api
      .getItems({ ...listQuery(parent, base, f), fields: 'SortName', enableImages: false, enableImageTypes: undefined, imageTypeLimit: undefined, enableUserData: false, enableTotalRecordCount: false })
      .then((r) => (entry.value = LF.catalog(r.Items)))
      .catch((e) => {
        if (catalogs.get(key) === entry) catalogs.delete(key);
        throw e;
      });
    catalogs.set(key, entry);
    return entry.promise;
  }

  function persist(rebuild = true) {
    rememberSelection(id, prefs, defaultsOf(parent));
    if (rebuild) buildControls();
    else if (resetBtn) resetBtn.hidden = !LF.isFiltering(prefs);
    loadMore(true); // nach oben erst mit dem neuen Ergebnis (resultSwap), bis dahin bleibt die Seite stehen
  }

  /** Zeigt eine Bibliothek: ihre gemerkte Auswahl (Filter, Genre, Buchstabe, Sortierung; nur wenn das Profil merkt), Steuerung, erste Seite. */
  function show(lib) {
    id = lib.Id;
    parent = lib;
    prefs = { ...(libraryMemory(SORTS.length).libraries[id] ?? defaultsOf(lib)) };
    restoringLetter = !!prefs.letter;
    catalogs = new Map();
    genres = null;
    base = queryFor(parent);
    if (tab) titleEl.textContent = lib.CollectionType === 'boxsets' ? t('lib.collections') : t(tab === 'shows' ? 'nav.shows' : 'nav.movies');
    else titleEl.textContent = parent.Name;
    buildControls();
    if (!observer) {
      observer = new IntersectionObserver(
        (entries) => {
          if (entries.some((x) => x.isIntersecting)) loadMore();
        },
        { root: pageScroller(), rootMargin: '900px 0px' }
      );
    }
    observer.disconnect();
    observer.observe(sentinel);
    loadMore(true);
  }

  /**
   * Wahl im Reiter: ein Knopf neben dem Titel mit dem Namen der gewaehlten Bibliothek, das Menue mit Haken und dem Symbol der Art (Apple 121.10).
   * Seit Apple 116.13 immer da, auch bei einer einzigen Bibliothek: hinter den Bibliotheken (und "Kollektionen") steht nach einer Trennlinie
   * "Entdecken", die Listen von Seerr (discover.js). In "Entdecken" steht der Knopf in dessen Kopfzeile und zeigt nur sein Symbol (der Titel nennt es schon).
   */
  function buildSwitcher(own, current, discovering = false) {
    switchHost.replaceChildren();
    const name = (v) => (v.CollectionType === 'boxsets' ? t('lib.collections') : v.Name || t('lib.library'));
    const b = discovering
      ? h('button', { class: 'btn glass sm lib-switch-btn only-icon', type: 'button', 'aria-label': t('lib.switch'), title: t('lib.switch'), 'aria-haspopup': 'menu' }, icon('sparkle', 16), icon('chevron-down', 14))
      : h('button', { class: 'btn glass sm lib-switch-btn', type: 'button', 'aria-label': `${t('lib.switch')}: ${name(current)}`, title: t('lib.switch'), 'aria-haspopup': 'menu' }, icon('layers', 16), h('span', null, name(current)), icon('chevron-down', 14));
    b.addEventListener('click', () =>
      openMenu(
        b,
        [
          ...own.map((v) => ({ id: v.Id, label: name(v), icon: libraryIcon(v), selected: !discover && v.Id === id })),
          { separator: true },
          { id: DISCOVER, icon: 'sparkle', label: t('discover.title'), selected: !!discover }
        ],
        {
          onPick: (e) => {
            if (e.id === DISCOVER) return discover ? undefined : enterDiscover(own);
            const lib = own.find((v) => v.Id === e.id);
            if (!lib || (e.id === id && !discover)) return;
            store.set(`tab:${tab}`, lib.Id);
            leaveDiscover(own, lib);
          }
        }
      )
    );
    if (!discovering) switchHost.append(b);
    return b;
  }

  /**
   * "Entdecken" (Apple 116.13): an Stelle der Bibliothek die Listen von Seerr fuer Filme bzw. Serien. Nicht gemerkt: der Reiter oeffnet immer mit der
   * Bibliothek. Die Bibliothek bleibt dahinter, wie sie war (ausgeblendet, laedt nicht nach): zurueck zu ihr steht sie gleich wieder da.
   */
  function enterDiscover(own) {
    for (const part of libParts) part.hidden = true;
    observer?.disconnect();
    discover = discoverView({ type: tab === 'shows' ? 'tv' : 'movie', embedded: { switcher: buildSwitcher(own, null, true) } });
    el.append(discover.el);
    pageScroller()?.scrollTo?.({ top: 0 });
  }

  function leaveDiscover(own, lib) {
    const wasDiscovering = !!discover;
    if (discover) {
      discover.destroy();
      discover.el.remove();
      discover = null;
      for (const part of libParts) part.hidden = false;
      pageScroller()?.scrollTo?.({ top: 0 });
    }
    buildSwitcher(own, lib);
    // Dieselbe Bibliothek wie vor "Entdecken": sie steht noch da; nur der Beobachter am Ende der Liste meldet sich wieder
    if (wasDiscovering && lib.Id === id && parent) {
      if (observer && start < total && !loadError) observer.observe(sentinel);
      catchUp(); // was waehrend "Entdecken" gemeldet wurde
      return;
    }
    show(lib);
  }

  /** Schon die Bibliothek selbst kam nicht: der Fehler fuer die ganze Seite. Scheitert der naechste Versuch genauso, bleibt der Hinweis stehen, samt Fokus. */
  function failOpening(e, retry) {
    const text = pageError(e, 'Mediathek');
    if (loadError?.dataset.message === text) return;
    loadError = pageStatus({ kind: 'failed', text, retry });
    grid.replaceChildren(loadError);
    if (!stale) return;
    stale = false; // waehrend die Abfrage noch auf ihre Frist wartete, kam der Server zurueck (refreshContent)
    open();
  }

  /** Reiter: die Bibliotheken der Art aus der Liste, die die App kennt (beim Start geholt); fehlt sie, wird sie einmal geholt. */
  async function initTab() {
    let views = state.views ?? [];
    if (!Nav.ownLibraries(views, tab).length) {
      if (!loadError) {
        grid.replaceChildren();
        skeletons();
      }
      try {
        views = await api.getViews();
        state.views = views;
      } catch (e) {
        if (!destroyed) failOpening(e, initTab);
        return;
      }
      if (destroyed || parent) return;
    }
    const own = Nav.ownLibraries(views, tab);
    if (!own.length) {
      loadError = null;
      grid.replaceChildren(pageStatus({ symbol: tab === 'shows' ? 'tv' : 'film', title: t(tab === 'shows' ? 'nav.shows' : 'nav.movies'), text: t('lib.noneOfKind') }));
      return;
    }
    const lib = Nav.pickLibrary(own, store.get(`tab:${tab}`, null));
    buildSwitcher(own, lib);
    show(lib);
  }

  /** Von der Startseite geoeffnet: genau diese Bibliothek (ihre Art und ihr Name kommen vom Server). */
  async function initOpened() {
    let lib;
    try {
      lib = await api.getItem(openedId);
    } catch (e) {
      if (!destroyed) failOpening(e, initOpened);
      return;
    }
    if (destroyed || parent) return;
    show(lib);
  }
  const open = tab ? initTab : initOpened;
  open();

  /**
   * Die offenen Seiten laden still nach (actions.js contentChanged): das Raster an seinem Platz. Mehrere Anlaesse zugleich ergeben ein Nachladen. Die Kataloge
   * (Buchstaben, Folge des Zufalls) gelten sofort nicht mehr und entstehen beim naechsten Bedarf neu: der Nutzer waehlt vielleicht vorher eine andere Ansicht.
   */
  function refreshContent() {
    catalogs = new Map();
    stale = true;
    if (parent) queueMicrotask(catchUp);
    else if (loadError) {
      stale = false;
      open();
    }
    discover?.refreshContent();
  }

  return {
    el,
    refreshContent,
    seerrChanged: () => discover?.seerrChanged(),
    /**
     * Der Stand dieser Eintraege hat sich geaendert (actions.js itemStateChanged). Bei "Alle" aendern sich nur ihre Karten; in "Ungesehen" und "Favoriten" fallen
     * sie vielleicht weg: die Liste laedt still nach, sie bleibt gleich lang. Ebenso, wenn gerade eine Antwort unterwegs ist (sie kann den alten Stand noch
     * nennen), und bei den Kollektionen: ihre Karten zaehlen die ungesehenen Titel, und welche den Eintrag enthalten, weiss nur der Server.
     */
    itemChanged(ids) {
      catalogs = new Map(); // in "Ungesehen" und "Favoriten" stehen jetzt andere Titel, auch wenn hier gerade "Alle" zu sehen ist
      for (const x of ids) if (shown.has(x)) shown.set(x, ''); // zeigt gleich etwas anderes als die Liste, die der Server nannte: beim naechsten Nachladen neu bauen
      refreshCards([el], ids);
      if (prefs.filter !== 'all' || loading || parent?.CollectionType === 'boxsets') refreshContent();
    },
    destroy() {
      destroyed = true;
      observer?.disconnect();
      rise.close();
      discover?.destroy();
    }
  };
}
