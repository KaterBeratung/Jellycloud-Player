import { h, icon, $, onTabInto } from './dom.js';
import { t, setLocale } from './i18n.js';
import { state, refreshState, activeServer } from './state.js';
import { applyAppearance } from './theme.js';
import { api } from './api.js';
import { route, refresh, invalidate, stop, navigate, tellViews } from './router.js';
import { toast, closeMenu, closePanel, isPanelOpen, isOverlayOpen, pageStatus, openMenu, dismissModal, middleText, retryImages } from './ui.js';
import { connectionMessage, pageError } from './trouble.js';
import { addProfile, signOut, switchProfile } from './profiles.js';
import { closeQuickConnect, openQuickConnect } from './views/quick-connect.js';
import { requestsView } from './views/requests.js';
import { syncAmbient } from './ambient.js';
import { syncGlow } from './glow.js';
import { homeView } from './views/home.js';
import { libraryView } from './views/library.js';
import { detailView } from './views/detail.js';
import { seerrTitleView } from './views/seerr-title.js';
import { discoverView } from './views/discover.js';
import { issuesView, issueView } from './views/issues.js';
import { personView } from './views/person.js';
import { searchView, focusSearchField, openSearch, lastSearchQuery } from './views/search.js';
import { settingsView } from './views/settings.js';
import { adminView } from './views/admin.js';
import { loginView } from './views/login.js';
import { installNoDrag } from './no-drag.js';
import { installCompact } from './compact.js';
import { installTv, isTv } from './tv.js';
import { playSplash, splashReady } from './splash.js';
import { installMotion, reducedMotion } from './motion.js';
import { beat, explainRefusal, runConnectionCheck, startFailed } from './connection.js';
import { clearNotices, shellReady } from './notice-capsule.js';
import { installNotices, notices, readNotices, takeSystemOpen, setSystemOpener } from './notices.js';
import { showNotices } from './notices-panel.js';
import { nowPlayingButton } from './now-playing.js';
import { handoffOffer } from './handoff.js';
import { castControls } from './google-cast.js';
import { updateCapsule } from './update-capsule.js';
import { catchUpContent, contentChanged, itemStateChanged } from './actions.js';
import { followServerChanges } from './live-updates.js';
import { notificationsView } from './views/notifications.js';
import { openSeerrTitle } from './seerr-open.js';

installNoDrag();
installMotion(); // Bewegung nur nach der Systemeinstellung "Bewegung reduzieren" (data-anim)
installCompact(); // Handy: <html data-compact="on"> bei schmalem Fenster (im Desktop-Programm ohne Wirkung)
// Tabulatortaste: was den Fokus bekommt, steht ganz im Bild, eine Kartenreihe samt Ueberschrift (seitlich blaettert sie selbst, pager.js)
onTabInto(document, (el) => (el.closest('.row') ?? el.closest('.row-body') ?? el).scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: reducedMotion() ? 'instant' : 'smooth' }));
installNotices(); // Mitteilungen: Zahl fuer den roten Punkt, Abgleich bei bestaetigter Verbindung und im Takt der offenen App (notices.js)
document.addEventListener('home-ready', splashReady); // die Startseite steht: die Startanimation laeuft ohne Ladearbeit (splash.js, Vorlauf)
/**
 * Antippen einer Mitteilung des Systems (Plan P18): wie eine Karte der Uebersicht, im gewaehlten Reiter, nie eine Wiedergabe. Offene Fenster, Menues und die
 * Quick-Connect-Maske schliessen sich (sonst laege die Seite unsichtbar darunter, wie die Einstellungen der Apple-App).
 */
setSystemOpener((target) => {
  closeQuickConnect();
  closeMenu();
  closePanel();
  dismissModal();
  openSeerrTitle({ mediaType: target.mediaType, tmdbId: target.tmdbId, known: window.JCNotifications.knownTitle(target) });
});
const root = $('#app');
let splashStarted = false; // die Startanimation gibt es nur beim Start der App, nicht bei jedem Neuaufbau (erneute Anmeldung, Sprache, Neu laden)
let shownProfile = null; // Profil, dessen Oberflaeche zuletzt aufgebaut wurde: ein anderes ist ein Start oder Profilwechsel ("Verbunden über …")
let bare = null; // die Seite, die ohne Rahmen dasteht (Anmeldung, Start, Fehler beim Start): { el, destroy?, failed? }

const Nav = window.JCNav; // die fuenf Reiter (src/shared/nav.js), die einzige Stelle dafuer

// keep: was eine verlassene Seite zurueckbringt (router.js). Einstellungen, Verwaltung und Mitteilungen entstehen jedes Mal neu
route(/^\/home$/, () => homeView(), { keep: 'path', nav: 'home' });
route(/^\/movies$/, () => libraryView({ tab: 'movies' }), { keep: 'path', nav: 'movies' });
route(/^\/shows$/, () => libraryView({ tab: 'shows' }), { keep: 'path', nav: 'shows' });
route(/^\/requests$/, () => requestsView(), { keep: 'path', nav: 'requests' });
route(/^\/library\/(?<id>[0-9a-fA-F-]+)$/, (p) => libraryView(p), { keep: 'path' }); // von der Startseite geoeffnet ("Neu in ...")
route(/^\/item\/(?<id>[0-9a-fA-F-]+)$/, (p) => detailView(p), { keep: 'entry' });
route(/^\/seerr\/(?<type>movie|tv)\/(?<id>\d{1,9})$/, (p) => seerrTitleView(p), { keep: 'entry' }); // Seite eines Seerr-Titels (seerr-open.js oeffnet sie)
route(/^\/discover\/(?<type>movie|tv)$/, (p) => discoverView(p), { keep: 'entry' }); // ganze Liste "Beliebte Filme/Serien" mit Genre-Wahl (Titel der Reihe auf der Startseite)
route(/^\/issues$/, () => issuesView(), { keep: 'path', nav: 'requests' }); // Gemeldete Probleme (unter Anfragen)
route(/^\/issues\/(?<id>\d{1,9})$/, (p) => issueView(p), { keep: 'entry', nav: 'requests' });
route(/^\/person\/tmdb\/(?<tmdb>\d{1,9})$/, (p) => personView(p), { keep: 'entry' }); // Seite einer Person aus der Besetzung eines Seerr-Titels (Nummer bei TMDB)
route(/^\/person\/(?<id>[0-9a-fA-F-]{8,40})$/, (p) => personView(p), { keep: 'entry' }); // Seite einer Person der Mediathek
route(/^\/search$/, (p) => searchView(p), { keep: 'path', nav: 'search' });
route(/^\/notifications$/, () => notificationsView()); // Mitteilungen als Seite (TV-Ansicht; sonst ist es das Panel am Profil): kein Reiter, der gewaehlte Reiter bleibt gewaehlt
route(/^\/settings(?:\/(?<section>\w+))?$/, (p) => settingsView(p), { nav: 'settings' });
route(/^\/admin(?:\/(?<section>\w+))?$/, (p) => adminView(p), { nav: 'admin' });

function localeFromSettings() {
  const l = state.settings?.language;
  return l && l !== 'auto' ? l : state.locale || navigator.language;
}

/** Sprache und Aussehen nach den Einstellungen. */
function applySettings() {
  setLocale(localeFromSettings());
  applyAppearance(state.settings.appearance);
}

/** Zeigt eine Seite ohne Rahmen; der Rahmen geht mit allem, was zu ihm gehoert: Fenster, Menues, seine Seiten samt ihrer Zeitgeber, der Hintergrundton. */
function showBare(view) {
  dismissModal();
  closeMenu();
  closeQuickConnect();
  stop();
  shellCleanup?.();
  shellCleanup = null;
  bare?.destroy?.();
  bare = view;
  root.inert = false;
  root.replaceChildren(h('div', { class: 'drag-strip' }), view.el);
  syncAmbient(null);
  syncGlow(view.el);
}

/** Der Rahmen steht und gehoert dem aktiven Profil: nur dann gelten Tasten, Abgleich und die Meldungen seiner Seiten (beim Profilwechsel ruht er, boot). */
const shellStands = () => state.loggedIn && !root.inert && !!$('#view');

/** Die Anmeldung. profile: das Profil, das sich neu anmelden muss (vorbelegt), reason: warum. */
function showLogin({ cancellable = false, reason = '', profile = null } = {}) {
  builds++; // ein Aufbau, der noch auf den Server wartet, kommt ihr nicht mehr dazwischen
  clearNotices(); // bis 1.2.128 blieb ein Hinweis stehen und verdeckte die gemerkten Profile
  splashReady();
  const cancel = () => {
    showStarting();
    boot();
  };
  showBare(loginView({ profile, reason, onDone: () => boot({ home: true }), onCancel: cancellable ? cancel : null }));
}

/** Die Anmeldung des aktiven Profils gilt nicht mehr: es bleibt gemerkt, nur das Passwort fehlt. */
function signInAgain() {
  state.loggedIn = false; // auch fuer den Takt (connection.js): an der Anmeldung fragt niemand mehr nach Seerr
  showLogin({ reason: t('login.expired'), profile: activeServer() });
}

/**
 * Tab-Leiste unten fuer das Handy (nur ausserhalb des Desktop-Programms gebaut; sichtbar nur in der kompakten Ansicht, siehe app.css): dieselben
 * fuenf Reiter wie die Kapsel am Desktop (Start, Filme, Serien, Anfragen, Suche). Die Einstellungen sind kein Reiter (Profilmenue oben rechts).
 */
function buildTabbar() {
  const items = Nav.TABS.map((tab) => {
    const a = h('a', { class: 'tabbar-item', href: `#${tab.path}` }, icon(tab.icon, 24), h('span', null, t(tab.label)));
    a._tab = tab.key;
    return a;
  });
  return { el: h('nav', { class: 'tabbar', 'aria-label': t('nav.tabs') }, items), items };
}

// Wie TVTopBar: Profile, Aktionen und separat die Abmeldung.
function openProfileMenu(anchor) {
  if (isPanelOpen(anchor)) return closePanel();
  const entries = [
    { header: true, label: t('acct.profiles') },
    ...state.servers.map((s) => {
      const on = s.id === state.activeServerId;
      // Beim aktiven die Adresse, ueber die die App gerade verbunden ist (Apple 115.9); eine lange kuerzt in der Mitte
      const address = on ? window.JCServerAddresses.shown(state.connectedUrl, s.url, s.alternateUrl) : s.url;
      return { id: 'profile', profile: s.id, label: s.label || s.userName, sub: middleText(on ? `${t('set.active')} · ${address}` : address), selected: on };
    }),
    { separator: true },
    ...(notices.available ? [{ id: 'notifications', label: t('notify.title'), sub: notices.notice ? t('notify.newCount', { n: notices.notice }) : '', icon: 'bell', next: document.documentElement.dataset.form !== 'tv' && 'dialog' }] : []),
    { id: 'qc', label: t('qc.title'), icon: 'qc' },
    { id: 'add', label: t('acct.add'), icon: 'plus' },
    ...(state.isAdmin ? [{ id: 'admin', label: t('nav.admin'), icon: 'shield' }] : []),
    { id: 'settings', label: t('nav.settings'), icon: 'settings' },
    { id: 'reload', label: t('action.reload'), icon: 'refresh' },
    { separator: true },
    { id: 'signout', label: t('set.signOut'), icon: 'logout', danger: true }
  ];
  openMenu(anchor, entries, {
    align: 'right',
    minWidth: 280,
    maxWidth: 360,
    maxHeight: 640,
    columns: false,
    onPick: (e) =>
      ({
        profile: () => !e.selected && switchProfile(e.profile),
        notifications: showNotices,
        qc: () => openQuickConnect({ onSignedOut: () => document.dispatchEvent(new CustomEvent('session-expired')) }),
        add: addProfile,
        admin: () => navigate('/admin'),
        settings: () => navigate('/settings'),
        reload: () => reloadData(),
        // Solange der Server nicht geantwortet hat, dreht sich am Profil ein Kreisel statt des Symbols
        signout: () => signOut(anchor, (on) => anchor.firstElementChild.replaceWith(on ? h('span', { class: 'spinner', 'aria-hidden': 'true' }) : icon('person-circle', 26)))
      })[e.id]()
  });
}

let shellCleanup = null; // raeumt die Zuhoerer des zuletzt gebauten Rahmens ab (buildShell)

function buildShell() {
  closeQuickConnect(); // eine offene Maske gehoert zum alten Rahmen
  bare?.destroy?.(); // die Anmeldung (oder der Hinweis "nicht erreichbar") weicht dem Rahmen
  bare = null;
  root.inert = false;
  const nav = h('nav', { class: 'nav', 'aria-label': t('nav.tabs') });
  const indicator = h('span', { class: 'nav-indicator hidden' });
  nav.append(indicator);
  // Die fuenf Reiter (Start, Filme, Serien, Anfragen, Suche), immer alle; Strg+1 bis Strg+5 waehlen sie. Ein Klick auf den schon gewaehlten
  // Reiter fuehrt an den Anfang seiner Seite zurueck.
  const links = Nav.TABS.map((tab, i) => {
    const a = h('a', { class: 'nav-link', href: `#${tab.path}`, title: `${t(tab.label)} (${t('key.ctrl')}+${i + 1})` }, icon(tab.icon, 19), t(tab.label));
    a._tab = tab.key;
    nav.append(a);
    return a;
  });
  nav.addEventListener('click', (e) => sameTabClick(e, e.target.closest('.nav-link')));

  const dot = h('span', { class: 'notice-dot', 'aria-hidden': 'true', hidden: true });
  const who = h('button', { class: 'tool who', type: 'button', 'aria-haspopup': 'menu', 'aria-expanded': 'false' }, icon('person-circle', 26), dot);
  who.addEventListener('click', () => openProfileMenu(who));
  const paintName = () => {
    const s = activeServer();
    who.title = s ? `${s.label || s.userName} @ ${s.name || s.url}` : t('nav.profileMenu');
  };
  paintName();
  const paintNotices = () => {
    const n = notices.available ? notices.notice : 0;
    dot.hidden = !n;
    who.setAttribute('aria-label', n ? [t('nav.profileMenu'), t('notify.title'), t('notify.newCount', { n })].join(', ') : t('nav.profileMenu'));
  };
  paintNotices();
  document.addEventListener('notices-changed', paintNotices);
  const casting = state.platform === 'desktop' && !isTv() ? castControls() : null; // Uebertragen auf Chromecast gibt es nur im Windows-Programm
  const tools = h('div', { class: 'tools toolpill' }, casting?.btn, who);
  const nowPlaying = nowPlayingButton(casting?.btn ?? who);
  nowPlaying.paint();
  const pill = h('div', { class: 'navpill' }, nav, tools);
  const update = updateCapsule();
  const topbar = h('header', { class: 'topbar' },
    h('div', { class: 'topbar-page', 'aria-hidden': 'true' }, h('i', { class: 'glow-top' })), // Seitenfarbe und Schein hinter der Leiste (glow.js)
    h('div', { class: 'titlebar' }),
    h('div', { class: 'navrow' }, h('span', { class: 'grow' }), pill, h('div', { class: 'navend', role: 'status' }, h('span', { class: 'grow' }), update.el)));
  const view = h('main', { id: 'view', tabindex: '-1' });
  const tabbar = state.platform !== 'desktop' ? buildTabbar() : null; // im Windows-Programm gibt es sie nicht
  /**
   * Klick auf einen Reiter (Kapsel am Desktop, Tab-Leiste auf dem Handy), wie die Apple-App (Build 93):
   * - Seite des Reiters schon offen: an ihren Anfang; beim Reiter "Suche" bekommt das Suchfeld den Fokus (auf dem Handy die Tastatur), der Suchtext bleibt.
   * - Eine Seite aus der Suche offen (Detailseite, Person): zurueck zur Suche mit ihrem Text, ohne Tastatur; erst der naechste Klick gibt den Fokus.
   * - Sonst wie gewohnt zur Seite des Reiters.
   */
  function sameTabClick(e, a) {
    if (!a) return;
    if (location.hash.split('?')[0] === a.getAttribute('href')) {
      e.preventDefault(); // sonst ginge "#/search?q=..." auf "#/search" und der Suchtext waere weg
      view.scrollTo({ top: 0, behavior: document.documentElement.dataset.anim === 'reduced' ? 'auto' : 'smooth' });
      if (a._tab === 'search') focusSearchField();
    } else if (a._tab === 'search' && currentTab === 'search' && lastSearchQuery()) {
      e.preventDefault();
      navigate(`/search?q=${encodeURIComponent(lastSearchQuery())}`);
    }
  }
  tabbar?.el.addEventListener('click', (e) => sameTabClick(e, e.target.closest('.tabbar-item')));
  root.replaceChildren(topbar, view, ...(tabbar ? [tabbar.el] : []));

  const place = (target) => {
    if (!target) {
      indicator.classList.add('hidden');
      return;
    }
    indicator.classList.remove('hidden');
    indicator.style.width = `${target.offsetWidth}px`;
    indicator.style.transform = `translateX(${target.offsetLeft}px)`;
  };
  // Der gewaehlte Reiter bleibt gewaehlt, solange eine Seite aus ihm offen ist (Detailseite, Mediathek, Einstellungen), wie in der Apple-App
  let currentTab = 'home';
  const markActive = (info) => {
    const path = info?.path ?? '/home';
    if (Nav.TABS.some((x) => x.key === info?.nav)) currentTab = info.nav;
    let active = null;
    for (const a of links) {
      const on = a._tab === currentTab;
      a.classList.toggle('on', on);
      if (on) {
        a.setAttribute('aria-current', 'page');
        active = a;
      } else a.removeAttribute('aria-current');
    }
    who.classList.toggle('on', /^\/(settings|admin|notifications)(\/|$)/.test(path));
    for (const a of tabbar?.items ?? []) {
      const on = a._tab === currentTab;
      a.classList.toggle('on', on);
      if (on) a.setAttribute('aria-current', 'page');
      else a.removeAttribute('aria-current');
    }
    place(active);
  };
  // Den Rahmen baut jede Anmeldung, Sprachwahl und jedes harte Neuladen neu auf: die Zuhoerer des vorigen Rahmens muessen weg, sonst bleibt er samt Ansicht im Speicher und jede Seite
  // laeuft durch eine wachsende Zahl veralteter Zuhoerer
  shellCleanup?.();
  const handoff = handoffOffer();
  const onRoute = (e) => {
    markActive(e.detail);
    handoff.pageChanged(Nav.TABS.some((tab) => tab.key !== 'search' && tab.path === e.detail.path)); // Start, Filme, Serien, Anfragen; nicht die Seiten darunter
    casting?.pageChanged(); // die Kapsel der Uebertragung steht auf jeder Seite
    paintName(); // das Profil kann inzwischen anders heissen (Einstellungen > Konto)
    syncAmbient(view.firstElementChild); // Hintergrundton der jetzt sichtbaren Ansicht (oder ausblenden; nur Detailseiten)
    syncGlow(view.firstElementChild); // Ambient Glow des Bereichs der jetzt sichtbaren Ansicht (glow.js; Seiten ohne Bereich: keiner)
  };
  document.addEventListener('route', onRoute);
  const resizeObserver = new ResizeObserver(() => place(links.find((a) => a.classList.contains('on'))));
  resizeObserver.observe(nav);
  // Live-Aktualisierung (Apple 116.12, live-updates.js): erst nach dem Abbau des vorigen Rahmens, dessen Ende die Verbindung sonst gleich wieder schloesse
  const live = followServerChanges();
  shellCleanup = () => {
    document.removeEventListener('route', onRoute);
    document.removeEventListener('notices-changed', paintNotices);
    closeMenu();
    closePanel();
    resizeObserver.disconnect();
    nowPlaying.destroy();
    handoff.destroy();
    casting?.destroy();
    update.destroy();
    live.stop();
  };

  let ticking = false;
  view.addEventListener(
    'scroll',
    () => {
      if (ticking) return;
      ticking = true;
      requestAnimationFrame(() => {
        topbar.classList.toggle('scrolled', view.scrollTop > 24);
        ticking = false;
      });
    },
    { passive: true }
  );
}

let builds = 0; // Nummer des juengsten Aufbaus oder der juengsten Anmeldung: ein ueberholter Aufbau, der noch auf eine Antwort wartet, baut nichts mehr
let connecting = 0; // der Aufbau, der gerade die Verbindung prueft (ein Wechsel der Adresse baut dann nichts neu auf, die Seite entsteht ohnehin erst danach)
const booting = () => connecting !== 0 && connecting === builds;
/** So lange bleibt beim Profilwechsel die Oberflaeche des vorigen Profils noch zu sehen (gesperrt): antwortet der Server schnell, folgt gleich die neue. */
const SWITCH_WAIT_MS = 400;

/**
 * Verbindet das aktive Profil und baut die Oberflaeche auf (Start, Anmeldung, Profilwechsel, alles neu laden). Antwortet mit true, wenn sie steht.
 * home: ein anderes Profil beginnt auf der Startseite (nach einer Anmeldung); sonst bleibt der Reiter, und nur Seiten, die es allein beim vorigen Profil gab,
 * weichen ihr. answered: der Server hat eben geantwortet (retryStart).
 */
async function boot({ home = false, answered = false } = {}) {
  const mine = ++builds;
  const overtaken = () => mine !== builds;
  closeMenu();
  const noticeToken = clearNotices(); // ein Hinweis unten spricht vom vorigen Stand; "Neu: …" wartet auf diesen Aufbau
  try {
    await refreshState();
  } catch (e) {
    if (!overtaken()) showStartFailure(e, { title: t('error.startFailed') });
    return false;
  }
  if (overtaken()) return false;
  applySettings();
  installTv(); // Fernseher: die Huelle hat <html data-form="tv"> vor dem Start gesetzt (tv.js; sonst ohne Wirkung)
  if (!splashStarted) {
    splashStarted = true;
    if (!state.devNoSplash) playSplash(); // darunter baut sich die Oberflaeche ganz normal auf (devNoSplash: nur in den Szenarien, main.js)
  }
  if (!state.loggedIn) {
    // Ein gemerktes Profil, dessen Anmeldung sich nicht mehr lesen laesst (die Einstellungen kommen von einem anderen Rechner), meldet sich neu an
    if (activeServer()) signInAgain();
    else showLogin();
    return false;
  }
  // Ein anderes Profil: die Seiten des vorigen fragen nichts mehr, und nichts darauf laesst sich noch bedienen. Eine Seite ohne Rahmen (Anmeldung, Fehler
  // beim Start) bleibt stehen, bis der Rahmen da ist
  const switched = state.activeServerId !== shownProfile;
  let waiting = 0;
  if (switched && !bare) {
    stop();
    root.inert = true;
    if (shellCleanup) waiting = setTimeout(() => overtaken() || showStarting({ late: true }), SWITCH_WAIT_MS);
    else showStarting();
  }
  if (switched) state.isAdmin = false; // galt fuer das vorige Konto; fuer dieses sagt es die Pruefung
  let views;
  let conn;
  // Bibliotheken und Verbindungspruefung zusammen (Start und Profilwechsel); die Pruefung liest /Users/Me und damit auch, ob das Konto Administrator ist.
  // Scheitern die Bibliotheken, geht es sofort weiter (die Pruefung wirft nie und haelt den Start nicht auf). Mit zweiter Adresse erst die Pruefung: sie
  // legt die Verbindung auf die Adresse, die antwortet, und erst dann kommen die Bibliotheken (sonst warteten sie auf eine Adresse, die hier nicht geht).
  // Hat der Server eben erst geantwortet, wieder zusammen: ist er immer langsamer als die Frist der Pruefung, kaeme der Start sonst nie zustande
  connecting = mine;
  // "Verbunden über …" beim Start der App und nach einem Profilwechsel (Apple 115.9), nicht beim Neuaufbau desselben Profils (Sprache, Neu laden)
  const check = runConnectionCheck({ quiet: true, announce: switched });
  try {
    if (activeServer()?.alternateUrl && !answered) {
      conn = await check;
      const { state: now, detail, otherServer } = conn.jellyfin;
      if (now === 'unreachable') throw Object.assign(new Error(detail), { code: otherServer ? 'OTHER_SERVER' : 'OFFLINE' });
      if (now !== 'unauthorized') views = await api.getViews();
    } else [views, conn] = await Promise.all([api.getViews(), check]);
  } catch (e) {
    if (overtaken()) return false;
    // Nur eine abgelaufene Anmeldung fuehrt zur Anmeldung; ein Netz- oder Serverfehler zeigt den Zustand mit "Erneut versuchen" und loescht nichts
    if (e.status === 401) signInAgain();
    else {
      showStartFailure(e);
      check.then(() => overtaken() || startFailed());
    }
    return false;
  } finally {
    clearTimeout(waiting);
    if (connecting === mine) connecting = 0;
  }
  if (overtaken()) return false;
  if (conn.jellyfin.state === 'unauthorized') {
    signInAgain();
    return false;
  }
  state.views = views;
  const elsewhere = switched && (home || (shownProfile && /^#\/(library|item|person|seerr|issues)\//.test(location.hash)));
  if (elsewhere || (!state.isAdmin && /^#\/admin/.test(location.hash))) location.replace('#/home');
  shownProfile = state.activeServerId;
  await showShell(noticeToken);
  return true;
}

/** Baut den Rahmen und darin die Seite der Adresse. noticeToken: aus clearNotices(), vor dem Aufbau. */
async function showShell(noticeToken) {
  buildShell();
  // Punkt am Profil gleich mit dem gemerkten Stand (der Abgleich folgt, sobald Seerr bestaetigt ist); danach duerfen "Neu: …" (N4) und die Hinweise zu
  // Updates kommen, nach "Verbunden über …", das die Pruefung der Verbindung schon bereitgestellt hat
  readNotices().then(() => shellReady(noticeToken));
  await refresh();
  // Startanimation: die Startseite meldet sich selbst, sobald sie steht ('home-ready'); jede andere Seite gilt jetzt als bereit
  if (!/^#\/home/.test(location.hash)) splashReady();
  takeSystemOpen(); // eine Mitteilung des Systems, die die App gestartet hat (oder waehrend des Aufbaus angetippt wurde), oeffnet jetzt ihren Titel
}

/** Seite ohne Rahmen mit einem Hinweis in der Mitte (pageStatus); daneben fuehrt ein Weg zu einem anderen gemerkten Profil oder Server. */
function startPage(status, cls = '') {
  const other = activeServer() ? [h('button', { class: 'link-btn', type: 'button', onclick: () => showLogin({ cancellable: true }) }, t('start.otherProfile'))] : [];
  return h('div', { class: `page start-status${cls}`, 'data-glow': 'signIn' }, pageStatus({ ...status, more: other }));
}

/** Die Verbindung entsteht noch. Sichtbar wird es erst nach einem Augenblick; late: der ist schon vorbei. */
function showStarting({ late = false } = {}) {
  showBare({ el: startPage({ kind: 'loading', title: t('action.loading') }, late ? ' late' : '') });
}

/**
 * Start ohne Verbindung (wie die Apple-App): statt der Anmeldung der Zustand mit "Erneut versuchen"; die Anmeldung bleibt gespeichert. Daneben fuehrt
 * ein Weg zu einem anderen gemerkten Profil oder Server. Kommt die Verbindung zurueck, geht es von selbst weiter (retryStart). Scheitert ein weiterer
 * Versuch genauso, bleibt der Hinweis stehen, samt Fokus.
 */
function showStartFailure(e, { title = t('start.failedTitle') } = {}) {
  splashReady();
  const srv = activeServer();
  // Ohne Verbindung derselbe Satz wie auf allen Seiten (Apple 121.5; Titel und Symbol setzt pageStatus); ein Fehler ohne Status ist einer der Verbindung
  const offline = !e.status || window.JCConnectionTrouble.isConnectionError(e);
  const text = offline && srv ? connectionMessage(`${srv.name || srv.url}: ${e.message ?? ''}`, 'Start', e) : pageError(e, 'Start');
  if (bare?.failed !== text) showBare({ el: startPage({ kind: 'failed', title, text, retry: () => boot() }), failed: text });
}

/**
 * Steht der Fehler beim Start, versucht es die App von selbst noch einmal: bei der Rueckkehr in die App, mit einem neuen Netz und sobald der Server antwortet
 * (answered; solange er es nicht tut, fragt nur der Takt still nach ihm).
 */
function retryStart({ answered = false } = {}) {
  if (bare?.failed && !booting() && document.visibilityState === 'visible') boot({ answered });
}

// ---------- Verbindungspruefung (connection.js) ----------

/** So lange war die App mindestens weg, bis ihre Seiten bei der Rueckkehr nachladen (Apple RootView, appReturned): solange hoert sie auf keine Aenderung. */
const AWAY_MS = 20 * 1000;
// Rueckkehr in die App: das Fenster war verdeckt (minimiert, Handy im Hintergrund) und ist wieder sichtbar
let hiddenSince = 0;
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'hidden') {
    hiddenSince = Date.now();
    return;
  }
  if (!hiddenSince) return;
  const away = Date.now() - hiddenSince;
  hiddenSince = 0;
  if (!shellStands()) return retryStart();
  runConnectionCheck();
  if (away >= AWAY_MS) contentChanged();
  else catchUpContent();
});
window.addEventListener('online', () => retryStart());

// Zweite Adresse: das Netz hat gewechselt (nur fuer ein Profil mit zweiter Adresse gemeldet) - unter welcher Adresse antworten Server und Seerr jetzt?
window.jc.onNetworkChanged?.(() => {
  if (!shellStands()) retryStart();
  else if (!booting()) runConnectionCheck();
});

// Ein Dienst antwortet wieder, der Server vielleicht unter seiner anderen Adresse: die Seiten holen still nach, was solange ausblieb, und ein gescheiterter Start
// geht weiter
document.addEventListener('service-returned', ({ detail: { service, reload } }) => {
  if (booting()) return;
  if (!shellStands()) return void (service === 'jellyfin' && retryStart({ answered: true }));
  retryImages();
  if (reload === 'all') contentChanged();
  else if (reload === 'others') {
    tellViews('refreshContent', { visible: false });
    tellViews('catchUp'); // "Erneut versuchen" stand vielleicht nur an einem Teil der sichtbaren
  }
});

// Bei Seerr hat sich etwas geaendert (Anfrage, Merkliste, Verbindung): was Seiten davon gemerkt haben, ist da schon weg (die Zuhoerer ihrer Module stehen vor
// diesem); jetzt laden sie an ihrem Platz nach
document.addEventListener('seerr-changed', () => tellViews('seerrChanged'));
document.addEventListener('tracks-changed', () => tellViews('tracksChanged')); // Einstellungen der Wiedergabe oder ein anderes Ausgabegeraet (state.js)
// Seerr meldet ein fremdes Konto (connection.js): was gemerkt war, ist da schon vergessen, und die Seiten, die es noch zeigen, entstehen neu. Die Einstellungen
// bleiben stehen: dort meldet man sich neu an, und den Grund nennen sie selbst
document.addEventListener('seerr-foreign', () => {
  if (!shellStands() || booting()) return;
  if (location.hash.startsWith('#/settings')) invalidate();
  else refresh();
});

// ---------- Neu laden ----------

let reloads = 0;
/**
 * Holt die Daten der sichtbaren Ansicht neu vom Server (F5, Knopf, "Mehr"-Menue). Mit hard (Strg+Umschalt+R) wird zusaetzlich der
 * Bildspeicher geleert und alles neu aufgebaut, etwa wenn sich Bibliotheken oder Bilder auf dem Server geaendert haben. "Neu geladen" heisst es nur, wenn der
 * Server geantwortet hat (sonst sagt die Seite, was fehlt); quiet: gar nicht (die Aktion hat ihren eigenen Hinweis).
 */
async function reloadData({ hard = false, quiet = false } = {}) {
  if (!shellStands()) return;
  const mine = ++reloads;
  document.dispatchEvent(new CustomEvent('reload-requested')); // auch Zwischengespeichertes wie die Rangfolge der Top 10 neu holen
  let done;
  if (hard) {
    await window.jc.clearCache().catch(() => {});
    done = await boot();
  } else {
    refresh();
    done = (await runConnectionCheck()).jellyfin?.state === 'connected';
  }
  if (done && !quiet && mine === reloads) toast(t('toast.reloaded'));
}
document.addEventListener('reload-data', (e) => reloadData({ quiet: e.detail?.quiet }));

// ---------- globale Ereignisse ----------

// Nur aus dem stehenden Rahmen heraus: mehrere Abfragen melden dasselbe, und die spaeteren sollen die Anmeldung nicht neu aufbauen, waehrend jemand schon tippt
// (beim Aufbau entscheidet boot, auch nach einem gescheiterten Start). Ohne confirmed (Quick Connect, ein Fehler, den niemand fing) sieht die App erst nach; gilt
// die Anmeldung noch, sagt sie den Grund.
document.addEventListener('session-expired', async ({ detail }) => {
  if (booting()) return;
  if (!shellStands()) return void (detail?.confirmed && retryStart());
  if (detail?.confirmed) return signInAgain();
  const e = await explainRefusal({ status: 401 });
  if (e.status !== 401 && shellStands()) toast(pageError(e, 'Anmeldung'), { type: 'error' });
});
// "Erneut versuchen" (ui.js) sieht auch gleich nach der Verbindung und wartet nicht auf den Takt. Solange die Pruefung laeuft (checked), steht noch nicht fest,
// dass der Server nicht antwortet
document.addEventListener('retry-requested', ({ detail }) => {
  if (shellStands() && !booting()) detail.checked = runConnectionCheck({ retry: true });
});
document.addEventListener('relogin', () => boot());
document.addEventListener('add-server', () => showLogin({ cancellable: true }));
// Ein Profil hat eine neue Adresse und damit eine neue Kennung: es ist kein anderes (sonst gaelte das naechste Neuladen als Profilwechsel). Ist es das aktive,
// gelten sein Stand der Mitteilungen und seine Verbindung erst unter der neuen wieder
document.addEventListener('profile-moved', ({ detail }) => {
  if (shownProfile === detail.from) shownProfile = detail.to;
  if (state.activeServerId !== detail.to || !(shellStands() || booting())) return;
  readNotices();
  runConnectionCheck();
});
// Andere Sprache oder alle Einstellungen zurueckgesetzt: nur der Rahmen und seine Seiten entstehen neu, ohne den Server nach der Verbindung zu fragen
document.addEventListener('relocalize', () => {
  const noticeToken = clearNotices();
  applySettings();
  showShell(noticeToken);
});

// ---------- Updates ----------

window.jc.onUpdateState((s) => {
  state.update = s;
  document.dispatchEvent(new CustomEvent('update-state')); // die Kapsel oben rechts (update-capsule.js) und Einstellungen > Info
});

// Waehrend der Wiedergabe liegt das Video ueber der Oberflaeche: Animationen dahinter anhalten (spart GPU). Ist sie vorbei, auch weil schon ihr Start scheiterte
// (dann folgt kein onPlayerClosed), sieht die App gleich nach einem Dienst, der nicht antwortete: der naechste Versuch geht sonst wieder an die tote Adresse
window.jc.onPlayerActive((on) => {
  document.documentElement.classList.toggle('playing', on);
  if (!on) beat();
});

// Solange die App offen ist (Apple 116.10, `OpenAppRefresh`): die Mitteilungen gleichen jede Minute ab (Apple 119.9; notices.js), die offenen Seiten
// laden jede Viertelstunde still nach (jeden 15. Takt).
// Bis 1.2.69 kam Neues der Mediathek bei offenem Fenster erst nach "Neu laden" oder einem Neustart.
let openPass = 0;
setInterval(() => {
  if (!shellStands()) return;
  openPass += 1;
  if (window.JCNotifications.reloadsContent(openPass)) contentChanged();
}, window.JCNotifications.INTERVAL_MS);

/**
 * Nach der Wiedergabe zeigen die Seiten den neuen Stand (Fortschritt, Weiterschauen, "Fortsetzen") an ihrem Platz, wie nach "Gesehen" im Kontextmenue
 * (itemStateChanged): kein Neuaufbau, keine Platzhalter, kein Sprung an den Anfang, der Trailer bleibt aus. Das Ereignis kann zweimal kommen (der Server
 * bestaetigte die Stelle erst nach dem Schliessen, main.js "reported"); das zweite frischt nur still noch einmal auf.
 */
window.jc.onPlayerClosed((info) => {
  // Waehrend der Wiedergabe bleibt es bei der Adresse, mit der sie begann (backend.js), und der Takt ruht: was solange geschah, gilt jetzt. Bis 1.2.127 fragte
  // die App bis zum naechsten Anlass weiter unter der alten
  if (shellStands() && !booting()) runConnectionCheck();
  if (info?.itemId) itemStateChanged({ Id: info.itemId, SeriesId: info.seriesId }, info.played);
  catchUpContent();
});

document.addEventListener('keydown', (e) => {
  const typing = !!document.activeElement?.matches('input:not([type="range"]), textarea, select');
  // Liegt etwas ueber der Seite (Quick Connect, ein Fenster, ein Menue), ruhen die Tastenkuerzel der App darunter
  if (!shellStands() || document.documentElement.classList.contains('covered') || isOverlayOpen()) return;
  if (e.key === 'F5' || ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'r')) {
    e.preventDefault();
    if (!e.repeat) reloadData({ hard: e.shiftKey });
  } else if ((e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && Nav.tabForDigit(e.key)) {
    // Strg+1 bis Strg+5: Start, Filme, Serien, Anfragen, Suche (Entscheidung E9; am Mac Cmd)
    e.preventDefault();
    const tab = Nav.tabForDigit(e.key);
    // Die Suche mit Tastatur: ins Suchfeld (ist sie schon offen, bleibt der Suchtext)
    if (tab.key === 'search') openSearch();
    else navigate(tab.path);
  } else if (((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') || (!typing && e.key === '/')) {
    e.preventDefault();
    openSearch();
  } else if ((e.key === 'Backspace' && !typing) || (e.key === 'ArrowLeft' && e.altKey)) {
    e.preventDefault();
    history.back();
  }
});

// Zurueck-Taste des Handys (Android: MainActivity fragt window.JCWeb.back, src/web/jc-web.js). Erst ein offenes Menue oder Fenster schliessen
// (sie hoeren auf Escape und melden das mit preventDefault), sonst eine Seite zurueck; auf der Startseite und bei der Anmeldung bleibt das
// Ereignis unbehandelt, dann geht die App in den Hintergrund.
document.addEventListener('jc-back', (e) => {
  const esc = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true });
  document.dispatchEvent(esc);
  if (esc.defaultPrevented) return e.preventDefault();
  if (!shellStands() || document.documentElement.classList.contains('covered') || /^#\/home/.test(location.hash)) return;
  e.preventDefault();
  if (history.length > 1) history.back();
  else navigate('/home');
});

window.addEventListener('unhandledrejection', (e) => {
  if (e.reason?.status === 401) document.dispatchEvent(new CustomEvent('session-expired'));
});

boot();
