import { arrange, h, icon, replaceKeepingFocus } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { state } from '../state.js';
import { seerrApi, tmdbImage } from '../api.js';
import { attachTilt, confirmDialog, contextSpot, lazyImage, openMenu, pageScroller, pageStatus, posterSkeletons, riseGate, segmented, settleCards, showPageStatus, toast } from '../ui.js';
import { posterTags } from '../tags.js';
import { revisitSeerr, runSeerrCheck, seerrAccount, seerrAway, seerrState, seerrUser } from '../connection.js';
import { knownMedia, loadMedia, mediaKey } from '../seerr-media.js';
import { openSeerrTitle } from '../seerr-open.js';
import { seerrExpired, seerrStatus } from '../seerr-status.js';
import { chooseSeasons } from './season-chooser.js';
import { editRequestTarget } from './request-editor.js';
import { pageError, seerrMessage } from '../trouble.js';

const SeerrState = window.JCSeerrState; // Staende und Rechte (src/shared/seerr-state.js)
const Requests = window.JCSeerrRequests; // Blaettern, Aktionen, Angabe unter dem Plakat (src/shared/seerr-requests.js)
const Tags = window.JCMediaTags; // Tag eines Stands (src/shared/media-tags.js)

const ACTION_ICONS = { approve: 'check-circle', decline: 'x', retry: 'refresh', seasons: 'layers', edit: 'edit', available: 'check', withdraw: 'undo', remove: 'trash' };

/** Gemerkt ueber den Aufbau der Seite hinaus (Neu laden baut sie neu): Ansicht, Anzeige und wie viel geladen war, damit Neuladen so viel holt, wie da war. */
let memo = { key: null, scope: 'mine', filter: 'open', received: 0 };

/**
 * Reiter "Anfragen" (wie die Apple-App, Features/Requests/RequestsView.swift). Er steht immer da, auch ohne Seerr: die Leiste aendert ihre Breite
 * nicht beim Einrichten oder Ausfall von Seerr. Ohne Verbindung sagt sie, warum (seerr-status.js). Verbunden:
 * - "Meine Anfragen" und, mit dem Recht alle zu sehen, "Verwalten" (entzogenes Recht schliesst es); Anzeige offen oder abgeschlossen.
 * - Plakatraster wie Filme und Serien mit dem Stand als Tag; seitenweise zu je 50 (naechste Seite, wenn das Ende in Sicht kommt oder die Anzeige den
 *   Bildschirm nicht fuellt); Neuladen holt so viel, wie geladen war. Wer zur Seite zurueckkehrt, bekommt den Stand von jetzt, ohne dass etwas springt.
 * - Antippen oeffnet den Titel (in der Mediathek die Detailseite, sonst die Seite bei Seerr); die Aktionen (nur die erlaubten, allein nach den
 *   Rechten aus /auth/me) ueber den Knopf auf dem Plakat oder das Kontextmenue; destruktive mit Rueckfrage, eine Aktion je Anfrage zur Zeit.
 */
export function requestsView() {
  const el = h('div', { class: 'page requests', 'data-glow': 'requests' });
  const switchHost = h('span', { class: 'lib-switch' });
  const controls = h('div', { class: 'lib-controls' });
  const note = h('p', { class: 'seerr-note', hidden: true });
  const grid = h('div', { class: 'grid rq-grid' });
  const sentinel = h('div', { class: 'sentinel' });
  el.append(h('header', { class: 'lib-head' }, h('div', { class: 'lib-title' }, h('h1', null, t('nav.requests')), switchHost), controls), note, grid, sentinel);

  const account = seerrAccount(); // vom Aufbau: beim Abbau nach einem Profilwechsel gilt schon das neue Profil
  const fresh = memo.key !== account;
  let scope = fresh ? 'mine' : memo.scope;
  let filter = fresh ? 'open' : memo.filter;
  let reloadAtLeast = fresh ? 0 : memo.received;
  let paging = Requests.createPaging();
  let loaded = false;
  let firstLoading = false;
  let listError = null; // Neuladen gescheitert (bleibt die Liste, steht der Grund darueber)
  let outdated = false; // ...bis sie neu da ist, holt auch das Weiterblaettern sie von vorn: die naechste Seite allein laege versetzt
  let moreError = null; // Weiterblaettern gescheitert
  let moreRun = null;
  let generation = 0;
  let destroyed = false;
  let shownState = null;
  let shownPerms = null;
  let userKey = null;
  let me = null; // das Konto, solange Seerr es nannte: antwortet es gerade nicht, gelten seine Rechte weiter fuer das, was dasteht
  let risen = null; // Anzeige ("Anzeige|Ansicht"), deren Plakate zuletzt aufgestiegen sind; null, solange keine Plakate dastehen
  const rise = riseGate(); // Auftritt der Plakate (Apple 117.4)
  const busy = new Set();
  const cards = new Map(); // Anfrage-Nummer -> { el, r, paint }
  let nameless = new Set(); // Titel, deren Angaben sich nicht laden liessen: sie heissen "Film" bzw. "Serie", bis der naechste Versuch gelingt

  const perms = () => me?.permissions ?? 0;
  const who = () => ({ permissions: perms(), userId: me?.id ?? null });
  const canManageView = () => SeerrState.canViewAllRequests(perms());
  const shown = () => paging.requests.filter((r) => Requests.matches(r, filter));
  /** Die Liste gilt: Seerr ist verbunden, oder es antwortet nur gerade nicht, und sie ist schon da. */
  const stands = () => seerrState() === 'connected' || (loaded && shown().length > 0 && seerrAway());
  const titleOf = (r) => knownMedia(r)?.title || t(`seerr.${r.mediaType}`);
  const remember = () => {
    memo = { key: account, scope, filter, received: Math.max(paging.received, reloadAtLeast) };
  };

  // ---------- Kopfzeile: Ansicht (nur mit Recht) und Anzeige ----------
  const SCOPES = { mine: { label: 'req.mine', icon: 'user' }, manage: { label: 'req.manage', icon: 'users' } };
  function scopeButton() {
    const label = t(SCOPES[scope].label);
    const b = h(
      'button',
      { class: 'btn glass sm lib-switch-btn', type: 'button', 'aria-haspopup': 'menu', 'aria-label': `${t('req.scope')}: ${label}`, title: t('req.scope') },
      icon(SCOPES[scope].icon, 16),
      h('span', null, label),
      icon('chevron-down', 14)
    );
    b.addEventListener('click', () => {
      const entries = Object.entries(SCOPES).map(([id, s]) => ({ id, label: t(s.label), icon: s.icon, selected: scope === id }));
      openMenu(b, entries, { onPick: (e) => setScope(e.id) });
    });
    return b;
  }

  function buildHead() {
    const on = stands();
    replaceKeepingFocus(switchHost, ...(on && canManageView() ? [scopeButton()] : []));
    if (!on) return controls.replaceChildren();
    const views = ['open', 'closed'].map((value) => ({ value, label: t(`req.${value}`) }));
    replaceKeepingFocus(
      controls,
      segmented(views, filter, (v) => setFilter(v)),
      // Gemeldete Probleme (Apple-App Build 94: im Menue der Ansicht; hier ein Knopf neben der Anzeige): nur mit einem der Rechte dafuer
      ...(Requests.issues.shows(perms()) ? [h('a', { class: 'btn glass sm', href: '#/issues', 'data-action': 'issues' }, icon('warning', 16), h('span', null, t('issues.title')))] : [])
    );
  }

  function setScope(next) {
    if (next === scope) return;
    scope = next;
    // Andere Ansicht: die Liste der anderen nicht stehen lassen (sonst saehen fremde Anfragen kurz wie eigene aus)
    paging = Requests.createPaging();
    reloadAtLeast = 0;
    loaded = false;
    listError = null;
    moreError = null;
    buildHead();
    render();
    load();
  }

  function setFilter(next) {
    if (next === filter) return;
    filter = next;
    moreError = null;
    remember();
    pageScroller().scrollTo({ top: 0 });
    fillScreen(); // vor dem Zeichnen: es zeigt dann Platzhalter statt des Fehlers von vorhin
    render();
    loadTitles(shown());
  }

  // ---------- Plakat ----------
  function cardFor(r) {
    let c = cards.get(r.id);
    if (c) {
      c.r = r;
      c.paint();
      return c.el;
    }
    const thumb = h('div', { class: 'thumb' });
    const l1 = h('div', { class: 'l1' });
    const l2 = h('div', { class: 'l2' });
    const more = h('button', { class: 'rq-more', type: 'button', 'aria-label': t('req.actions'), title: t('req.actions'), 'aria-haspopup': 'menu' }, icon('more', 18));
    const spin = h('span', { class: 'spinner rq-busy', 'aria-hidden': 'true' });
    const card = h('a', { class: 'card poster rq-item', href: `#/seerr/${r.mediaType}/${r.tmdbId}`, draggable: 'false' }, thumb, h('div', { class: 'meta' }, l1, l2));
    thumb.append(spin, more);
    let picture = null;
    c = { el: card, r, look: null };
    c.paint = () => {
      const req = c.r;
      const media = knownMedia(req);
      const title = titleOf(req);
      // Titel noch nicht da: eine Platzhalterzeile; liess er sich nicht laden, "Film" bzw. "Serie"
      const waiting = media === undefined && !nameless.has(mediaKey(req));
      // Bild nur neu, wenn sich das Plakat geaendert hat (Titel nachgeladen): sonst bliebe das geladene Bild stehen. Ohne Bild steht der Titel darauf.
      const image = tmdbImage('w342', media?.posterPath);
      const look = `${image?.url}|${waiting ? '' : title}`;
      if (c.look !== look) {
        c.look = look;
        picture?.remove();
        thumb.prepend((picture = lazyImage(image, { fallback: waiting ? '' : title })));
      }
      posterTags(thumb, [Tags.seerrRequest(req, getLocale())]);
      l1.textContent = waiting ? '' : title;
      l1.classList.toggle('sk', waiting);
      l1.classList.toggle('sk-line', waiting);
      l2.textContent = Requests.detailLine(req, { year: media?.year ?? null, manage: scope === 'manage', lang: getLocale(), kinds: { movie: t('seerr.movie'), tv: t('seerr.tv') }, by: (name) => t('req.by', { name }) });
      more.hidden = !Requests.actionsFor(req, who()).length;
      const working = busy.has(req.id);
      card.classList.toggle('busy', working);
      card.setAttribute('aria-busy', String(working));
      more.disabled = working;
      card.setAttribute('aria-label', [title, l2.textContent, SeerrState.label(SeerrState.requestOf(req) ?? 'unknown', getLocale())].join(', '));
      card.title = title;
    };
    cards.set(r.id, c);
    c.paint();
    const resetTilt = attachTilt(card, thumb);
    card.addEventListener('click', (e) => {
      e.preventDefault(); // wohin es geht, entscheidet openTitle (Mediathek oder Seerr)
      if (e.target.closest('.rq-more')) return void showActions(c.r, more);
      resetTilt();
      openTitle(c.r);
    });
    card.addEventListener('contextmenu', (e) => {
      if (!Requests.actionsFor(c.r, who()).length) return;
      e.preventDefault();
      showActions(c.r, more, contextSpot(e));
    });
    return card;
  }

  function showActions(r, anchor, spot = {}) {
    if (busy.has(r.id)) return;
    const acts = Requests.actionsFor(r, who());
    if (!acts.length) return;
    // Kopf: wer wann angefragt und wer entschieden hat (Apple-App Build 94). Entfernen steht abgesetzt am Ende (es gilt fuer jede Anfrage, die anderen nur fuer ihren Stand)
    const head = Requests.detailLines(r, { userId: who().userId, lang: getLocale(), t }).map((line) => ({ header: true, note: true, label: line }));
    const entries = [...head, ...(head.length ? [{ separator: true }] : []), ...acts.flatMap((a, i) => [...(a === 'remove' && i > 0 ? [{ separator: true }] : []), { id: a, label: t(`req.act.${a}`), icon: ACTION_ICONS[a], danger: Requests.DESTRUCTIVE.includes(a) }])];
    openMenu(anchor, entries, { ...spot, align: 'right', columns: false, onPick: (e) => act(r, e.id) });
  }

  /**
   * Was eine Aktion schickt; null heisst abgebrochen. Staffeln aendern: erst die Auswahl (die Staffeln der Anfrage vorgewaehlt); Anfrage aendern: das Blatt mit
   * Zielserver, Profil, Ordner und "Anfragen als" (request-editor.js); Als verfuegbar markieren: nach einer Rueckfrage, bei einer Serie nur die Staffeln der Anfrage.
   */
  async function prepare(r, action) {
    if (action === 'seasons') {
      const d = await seerrApi.seerrDetails({ mediaType: 'tv', mediaId: r.tmdbId });
      const seasons = d.seasonList.length ? await chooseSeasons({ title: titleOf(r), seasons: d.seasonList, own: r.seasons }) : null;
      return seasons ? () => seerrApi.seerrRequestUpdate({ id: r.id, body: { mediaType: 'tv', seasons } }) : null;
    }
    if (action === 'edit') {
      const body = await editRequestTarget(r, { permissions: perms(), title: titleOf(r) });
      return body ? () => seerrApi.seerrRequestUpdate({ id: r.id, body }) : null;
    }
    if (action === 'available') {
      const ok = await confirmDialog({ title: t('req.confirm.available'), text: t('req.confirm.availableText', { title: titleOf(r) }), confirmLabel: t('req.confirmBtn.available') });
      return ok ? () => seerrApi.seerrMarkAvailable({ id: r.id, seerrMediaId: r.seerrMediaId, is4k: r.is4k, ...(r.mediaType === 'tv' ? { seasons: r.seasons } : {}) }) : null;
    }
    if (Requests.DESTRUCTIVE.includes(action)) {
      const ok = await confirmDialog({
        title: t(`req.confirm.${action}`),
        text: t(action === 'remove' ? 'req.confirm.removeText' : 'req.confirm.titleText', { title: titleOf(r) }),
        confirmLabel: t(`req.confirmBtn.${action}`),
        danger: true
      });
      if (!ok) return null;
    }
    return () => seerrApi.seerrRequestAction({ id: r.id, action });
  }

  const failure = async (e) => {
    if (await seerrExpired(e)) return;
    toast(e.code === 'SEERR_DENIED' ? t('req.denied') : e.code === 'SEERR_GONE' ? t('req.gone') : e.code === 'SEERR_CHANGED' ? t('req.changed') : seerrMessage(e), { type: 'error' });
  };

  /**
   * Eine Aktion einmal ausfuehren (ein zweiter Klick zaehlt nicht), nach Auswahl bzw. Rueckfrage. Danach kommt der Stand vom Server, hier und auf jeder anderen
   * Seite, die Seerr zeigt ("seerr-changed"); auch nach einem Fehler, denn dann ist er oft ein anderer als gezeigt.
   */
  async function act(r, action) {
    if (busy.has(r.id) || destroyed) return;
    const paint = (working) => {
      busy[working ? 'add' : 'delete'](r.id);
      cards.get(r.id)?.paint();
    };
    paint(true); // schon waehrend der Auswahl: ein zweites Menue derselben Anfrage oeffnet sich nicht
    let sent = false;
    try {
      const run = await prepare(r, action);
      if (!run || destroyed) return;
      sent = true;
      await run();
      if (action === 'available' || action === 'seasons' || action === 'edit') toast(t(`req.done.${action}`));
    } catch (e) {
      if (sent || !destroyed) await failure(e);
    } finally {
      paint(false);
      if (sent) document.dispatchEvent(new CustomEvent('seerr-changed'));
    }
  }

  /** Antippen: ist der Titel in der Mediathek, seine Detailseite (dort abspielen); sonst seine Seite bei Seerr (seerr-open.js, ein Oeffnen zur Zeit). */
  function openTitle(r) {
    if (busy.has(r.id)) return;
    const known = knownMedia(r);
    openSeerrTitle({ mediaType: r.mediaType, tmdbId: r.tmdbId, known: known ? { ...known, status: r.mediaStatus } : null, checkLibrary: SeerrState.isPresent(r.mediaStatus) });
  }

  // ---------- Laden ----------
  /** Titel und Bilder der Plakate (seerr-media.js, jeder einmal). Was sich nicht laden liess, fragt das naechste Neuladen wieder. */
  function loadTitles(list) {
    const paint = (key) => {
      if (!destroyed) for (const c of cards.values()) if (mediaKey(c.r) === key) c.paint();
    };
    for (const r of new Map(list.map((x) => [mediaKey(x), x])).values()) {
      const key = mediaKey(r);
      if (knownMedia(r) !== undefined) continue;
      loadMedia(r).then(
        () => (nameless.delete(key), paint(key)),
        () => (nameless.add(key), paint(key))
      );
    }
  }

  /**
   * Die erste Seite in einem Abruf, so lang wie die Liste schon war (nach einer Aktion oder dem Neuladen springt nichts), mindestens eine Seite. Bis sie da
   * ist, bleibt stehen, was die Seite zeigt.
   */
  async function load() {
    if (destroyed || seerrState() !== 'connected') return;
    const gen = ++generation;
    const stale = () => gen !== generation || destroyed;
    firstLoading = true;
    moreRun = null;
    try {
      const page = await seerrApi.seerrRequests({ scope, skip: 0, take: Math.max(paging.reloadSize, reloadAtLeast) });
      if (stale()) return;
      firstLoading = false;
      paging.start(page);
      reloadAtLeast = 0;
      loaded = true;
      listError = null;
      moreError = null;
      outdated = false;
      remember();
      render();
      loadTitles(page.requests);
      fillScreen();
    } catch (e) {
      if (stale() || (await seerrExpired(e)) || stale()) return;
      firstLoading = false;
      if (e.code === 'SEERR_STALE') return; // die Antwort gehoert zu einem vorigen Profil
      loaded = true;
      listError = e;
      moreError = null; // ein Hinweis genuegt: der neuere
      outdated = true;
      render();
    }
  }

  /** Die naechste Seite hinter dem Abgeholten. Laeuft schon ein Nachladen, kommt dessen Ergebnis; laedt die erste Seite gerade neu, nichts. */
  function loadMore() {
    if (moreRun) return moreRun;
    if (!loaded || firstLoading || !paging.hasMore || moreError || destroyed || seerrState() !== 'connected') return Promise.resolve();
    const gen = generation;
    const again = outdated;
    moreRun = (async () => {
      try {
        const range = again ? { skip: 0, take: paging.received + Requests.PAGE_SIZE } : { skip: paging.received, take: Requests.PAGE_SIZE };
        const page = await seerrApi.seerrRequests({ scope, ...range });
        if (gen !== generation || destroyed) return;
        if (again) paging.start(page);
        else paging.append(page);
        outdated = false;
        listError = null;
        remember();
        render();
        loadTitles(page.requests.filter((r) => Requests.matches(r, filter)));
      } catch (e) {
        const stale = () => gen !== generation || destroyed;
        if (stale() || e.code === 'SEERR_STALE' || (await seerrExpired(e)) || stale()) return;
        moreError = e;
        listError = null;
        render();
      }
    })().finally(() => {
      if (gen === generation) moreRun = null;
    });
    return moreRun;
  }

  /** Blaettert weiter, bis die gewaehlte Anzeige den Bildschirm fuellt oder alles geladen ist; nie im Kreis (ein Schritt ohne Neues beendet es). */
  async function fillScreen() {
    while (!destroyed && loaded && shown().length < Requests.FILL && paging.hasMore && !moreError) {
      const before = paging.received;
      await loadMore();
      if (paging.received === before) return;
    }
  }

  // ---------- Zeichnen ----------
  function render() {
    if (destroyed) return;
    const on = stands();
    grid.hidden = !on;
    note.hidden = true;
    const list = shown();
    const nothing = !paging.requests.length;
    // Stehen danach keine Plakate da, tritt das naechste Raster wieder auf
    if (!on || !loaded || !list.length) risen = null;
    if (!on) {
      grid.replaceChildren();
      showPageStatus(el, seerrStatus('Anfragen'));
      return;
    }
    if (!loaded || (firstLoading && nothing)) {
      showPageStatus(el, null);
      grid.replaceChildren(...posterSkeletons(12));
      return;
    }
    if (listError && nothing) {
      grid.replaceChildren();
      showPageStatus(el, pageStatus({ kind: 'failed', title: t('req.loadFailed'), text: pageError(listError, 'Anfragen'), retry: load }));
      return;
    }
    // Hoechstens ein Hinweis: ohne ein Plakat der Anzeige steht er mitten auf der Seite, solange es aeltere gibt. Laedt es gerade weiter, stehen Platzhalter da
    const failed = moreError ?? (moreRun ? null : listError);
    if (listError && (list.length || !paging.hasMore)) {
      note.textContent = t('req.reloadFailed', { msg: pageError(listError, 'Anfragen') });
      note.hidden = false;
    }
    if (!list.length) {
      grid.replaceChildren();
      if (paging.hasMore && failed) {
        showPageStatus(el, pageStatus({ kind: 'failed', title: t('req.loadFailed'), text: pageError(failed, 'Anfragen'), retry: () => ((moreError = listError = null), fillScreen()) }));
      } else if (paging.hasMore) {
        // Unter den geladenen ist keine fuer diese Anzeige, bei Seerr liegen aber aeltere: "keine Anfragen" waere ungeprueft, es laedt weiter
        showPageStatus(el, null);
        grid.replaceChildren(...posterSkeletons(6));
      } else {
        showPageStatus(el, pageStatus({ symbol: 'tray', title: t(filter === 'open' ? 'req.emptyOpen' : 'req.emptyClosed'), text: t(scope === 'manage' ? 'req.emptyManage' : 'req.emptyMine') }));
      }
      return;
    }
    showPageStatus(el, null);
    // Ohne Neuaufbau der schon gezeigten Plakate: dieselben Elemente in neuer Reihenfolge (Bilder und Fokus bleiben)
    const els = list.map((r, i) => {
      const card = cardFor(r);
      card.style.setProperty('--i', Math.min(i, 18));
      return card;
    });
    const kids = [...grid.children];
    const same = els.length === kids.length && els.every((x, i) => kids[i] === x);
    // Eine andere Anzeige tritt zeilenweise auf (Apple 117.4). Die naechste Seite haengt nur die neuen Plakate an (die stehenden bleiben, wo sie
    // sind) und tritt nur auf, solange nicht gerollt wurde (riseGate); neu geordnet steht alles sofort da: ein Plakat, das neu eingesetzt wird,
    // begaenne seinen Auftritt sonst von vorn
    const set = `${filter}|${scope}`;
    if (risen === set && kids.length < els.length && kids.every((x, i) => els[i] === x)) {
      const added = els.slice(kids.length);
      grid.append(...added);
      rise.add(added);
    } else if (!same) {
      const held = kids.findIndex((x) => x.contains(document.activeElement));
      arrange(grid, els);
      if (risen !== set) {
        risen = set;
        rise.open(els);
      } else settleCards(els);
      // Das Plakat mit dem Fokus ist weg (zurueckgezogen, entfernt): er geht auf das, das an seine Stelle rueckt
      if (held >= 0 && !kids[held].isConnected) els[Math.min(held, els.length - 1)].focus({ preventScroll: true });
    }
    if (moreError) grid.append(pageStatus({ kind: 'failed', title: t('req.loadFailed'), text: pageError(moreError, 'Anfragen'), inline: true, retry: () => ((moreError = null), loadMore()) }));
    rearm();
  }

  // Das Ende der Liste kommt in Sicht: die naechste Seite (wie das Raster unter Filme und Serien). Der Beobachter meldet sich nur bei einer
  // Aenderung; nach jedem Zeichnen wird er neu angelegt, damit er sich meldet, wenn das Ende schon im Blick ist.
  const observer = new IntersectionObserver((entries) => entries.some((x) => x.isIntersecting) && loadMore(), { root: pageScroller(), rootMargin: '900px 0px' });
  function rearm() {
    observer.unobserve(sentinel);
    if (paging.hasMore && !moreError) observer.observe(sentinel);
  }

  /**
   * Stand von Seerr geaendert (Pruefung): verbunden laden, sonst den Zustand zeigen; ein anderer Benutzer oder entzogene Rechte laden neu. Antwortet Seerr nur
   * gerade nicht, bleibt die Liste stehen, und mit seiner Rueckkehr laedt sie an ihrem Platz nach.
   */
  function onConnection() {
    const s = seerrState();
    const u = seerrUser();
    me = u ?? me;
    const nextUser = u ? `${u.id}` : null;
    if (scope === 'manage' && s === 'connected' && !canManageView()) {
      shownState = s;
      shownPerms = perms();
      if (nextUser) userKey = nextUser;
      setScope('mine'); // Recht entzogen: "Verwalten" schliesst
      return;
    }
    if (s === shownState && (nextUser ?? userKey) === userKey) {
      // Gleicher Stand (ohne Verbindung nennt Seerr keinen Benutzer): nur, wenn sich die Rechte geaendert haben, Kopfzeile und Aktionen neu (sonst bleibt
      // alles stehen, auch der Fokus)
      if (s === 'connected' && perms() !== shownPerms) {
        shownPerms = perms();
        buildHead();
        for (const c of cards.values()) c.paint();
      }
      return;
    }
    if (s !== 'connected' && stands()) return void (shownState = s);
    if (['none', 'unauthorized'].includes(s)) loaded = false;
    shownPerms = perms();
    const userChanged = userKey !== null && nextUser !== null && nextUser !== userKey;
    const back = s === 'connected' && shownState !== null && shownState !== 'connected'; // wieder verbunden (erreichbar, neu angemeldet): neu laden
    shownState = s;
    if (nextUser) userKey = nextUser;
    buildHead();
    if (userChanged) {
      paging = Requests.createPaging();
      cards.clear();
      loaded = false;
    }
    if (!loaded || userChanged || back) load(); // vor dem Zeichnen: es zeigt dann Platzhalter statt "Keine Anfragen"
    render();
  }

  document.addEventListener('connection-state', onConnection);
  onConnection();
  // Nicht verbunden (nicht erreichbar, abgelaufen, wird geprueft): beim Oeffnen nachsehen; verbunden laedt die Liste selbst und meldet Fehler
  if (state.seerr && seerrState() !== 'connected') runSeerrCheck();
  const revisit = () => revisitSeerr(load); // eine Funktion fuer alle Anlaesse: der Router ruft sie bei der Rueckkehr nur einmal

  return {
    el,
    activate: revisit,
    refreshContent: revisit,
    seerrChanged: revisit,
    destroy() {
      destroyed = true;
      remember();
      observer.disconnect();
      rise.close();
      document.removeEventListener('connection-state', onConnection);
    }
  };
}
