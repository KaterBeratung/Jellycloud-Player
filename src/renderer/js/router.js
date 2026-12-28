import { $ } from './dom.js';

/**
 * Hash-Router. Eine Ansicht ist ein Objekt { el: HTMLElement }, alles Weitere freiwillig:
 *   destroy()         sie wird nicht mehr gebraucht
 *   deactivate()      sie verschwindet aus dem Bild, bleibt aber stehen: Zeitgeber und Wiedergabe halten an
 *   activate()        sie ist wieder da
 *   refreshContent()  den Stand des Servers still nachladen (tellViews)
 *   catchUp()         nur, was ausblieb, noch einmal: einen Teil holt die Seite gerade selbst nach (tellViews)
 *   showSection(...)  dieselbe Seite zeigt einen anderen ihrer Bereiche (Einstellungen, Verwaltung): sie bleibt stehen, statt neu zu entstehen
 *   seerrChanged()    bei Seerr hat sich etwas geaendert (tellViews)
 *   itemChanged(...)  der Stand eines Eintrags hat sich geaendert (actions.js)
 * Ansichten duerfen ihren Inhalt nachladen.
 *
 * Eine verlassene Seite bleibt stehen, wie im Seitenstapel der Apple-App: "Zurueck" zeigt sie sofort wieder, an ihrer Stelle, mit dem Fokus, wo er war, und
 * ohne dass ihre Karten noch einmal auftreten. `keep` sagt, was sie zurueckbringt:
 *   'path'   ihre Adresse, gleich auf welchem Weg (Reiter, Bibliothek, Liste)
 *   'entry'  nur ihr Schritt im Verlauf, also "Zurueck" und "Vor" (Titel, Person); ein neuer Klick oeffnet sie frisch
 * Ohne keep entsteht sie jedes Mal neu (Einstellungen, Verwaltung).
 */
const routes = [];
const LIMIT = 8; // so viele Seiten je Art bleiben stehen, die aeltesten gehen
const kept = new Map(); // Schluessel -> verlassene Seite, die aelteste zuerst
let running = false; // erst mit start(); ohne Rahmen (Anmeldung, Aufbau) wechselt keine Seite
let current = null; // die sichtbare Seite: { view, route, keep, hash, step, info, scroll, focus, link, due }
// Nummer der juengsten Navigation. Beim Uebergang mit Poster (startViewTransition) wird der Seitenwechsel erst einen Augenblick spaeter ausgefuehrt; kommt in
// der Zeit schon die naechste Navigation (etwa "Zurueck" gleich nach dem Klick), muss der veraltete Wechsel entfallen. Sonst steht die Seite des Klicks da,
// obwohl die Adresse schon wieder die alte ist.
let seq = 0;
let sharedEl = null;

export function route(pattern, factory, { keep = null, nav = null } = {}) {
  routes.push({ re: pattern, factory, keep, nav });
}

const address = () => location.hash.slice(1) || '/home';

export const navigate = (path) => {
  location.hash = `#${path}`;
};

/** Oeffnet eine Seite; liegt sie im Verlauf direkt unter dieser, geht es zu ihr zurueck, statt sie noch einmal darueberzulegen (Apple StackPages.open). */
export function openOrReturn(path) {
  if (history.state?.below?.split('?')[0] === path) history.back();
  else navigate(path);
}

/** Mit Strg, Umschalt oder Alt gehoert ein Klick auf einen Link dem Browser (neuer Tab), wie die mittlere Taste. */
const forBrowser = (e) => e.ctrlKey || e.metaKey || e.shiftKey || e.altKey;

/** Klick auf einen Link, dessen Seite openOrReturn oeffnet. */
export const onOpenOrReturn = (path) => (e) => {
  if (forBrowser(e)) return;
  e.preventDefault();
  openOrReturn(path);
};

/** Diese Adresse fuehrt woanders hin (Staffel -> Serie): ihr Schritt im Verlauf wird ersetzt, die Seite selbst bleibt nicht stehen. */
export function redirect(path) {
  if (current) current.keep = null;
  location.replace(`#${path}`);
}

/** Die sichtbare Seite aendert ihre Adresse, ohne neu zu entstehen (Suchtext, gewaehlte Staffel). */
export function rewrite(path) {
  history.replaceState(history.state, '', `#${path}`);
  if (current) current.hash = path;
}

/** Dieses Poster blendet aus, waehrend die Detailseite auftritt, die der Klick e oeffnet (app.css ::view-transition). */
export function markSharedElement(el, e) {
  if (forBrowser(e)) return; // es folgt kein Seitenwechsel: erst der naechste, etwa zu einem Reiter, haette den Uebergang dann abgespielt
  // Bei "Bewegung reduzieren" (System) wechselt die Seite ohne diesen Uebergang (motion.js)
  if (!document.startViewTransition || document.documentElement.dataset.anim === 'reduced') return;
  sharedEl?.style.removeProperty('view-transition-name');
  sharedEl = el;
  el.style.viewTransitionName = 'poster';
}

/** Verwirft die verlassenen Seiten: sie entstehen beim naechsten Mal neu (anderes Profil, Einstellung, die Seiten aendert). */
export function invalidate() {
  for (const page of kept.values()) page.view.destroy?.();
  kept.clear();
}

/** Baut alle Seiten ab, auch die sichtbare (ihr Bild bleibt stehen, bis etwas anderes kommt), und wechselt keine mehr: der Rahmen weicht oder entsteht neu. */
export function stop() {
  running = false;
  seq++;
  invalidate();
  current?.view.destroy?.();
  current = null;
}

/** Baut die Seite der Adresse neu und verwirft die uebrigen; von jetzt an folgt die Anzeige der Adresse. */
export function refresh() {
  stop();
  running = true;
  if (!location.hash) rewrite('/home');
  return render();
}

/** Die lebenden Ansichten: die sichtbare und die verlassenen (fuer Aenderungen am Stand eines Eintrags, actions.js itemStateChanged). */
export const liveViews = () => [...(current ? [current] : []), ...kept.values()].map((page) => page.view);

/**
 * Sagt allen lebenden Ansichten Bescheid, die diese Methode haben: der sichtbaren gleich, einer verlassenen, sobald man zu ihr zurueckkehrt (dann einmal).
 * visible: false laesst die sichtbare aus.
 */
export function tellViews(method, { visible = true } = {}) {
  if (visible) current?.view[method]?.();
  for (const page of kept.values()) page.due.add(method);
}

function parse(hash) {
  const [path, query = ''] = hash.split('?');
  for (const r of routes) {
    const m = r.re.exec(path);
    if (m) return { r, params: { ...(m.groups ?? {}), query: new URLSearchParams(query) }, path };
  }
  return null;
}

let steps = 0;
/**
 * Kennung des Schritts im Verlauf, in seinem Zustand gemerkt: sie bleibt ihm beim Blaettern, ein neuer Schritt hat noch keine. Dazu die Seite, ueber der er
 * liegt (below): fuer einen neuen Schritt ist das die, die gerade noch zu sehen ist.
 */
function stepId() {
  if (!history.state?.jc) history.replaceState({ ...history.state, jc: `${performance.timeOrigin}-${++steps}`, below: current?.hash }, '');
  return history.state.jc;
}

function replay(el) {
  el.classList.remove('page-enter');
  void el.offsetWidth;
  el.classList.add('page-enter');
}

/** Auftritte (app.css), die eine zurueckgekehrte Seite nicht wiederholt. Was spaeter dazukommt, tritt wie sonst auf. */
const ENTRANCES = new Set(['rise', 'bd-in']);
function standStill(el) {
  for (const c of el.querySelectorAll('.grid-chunk .card')) c.classList.add('settled'); // ausserhalb des Bildes begaenne ihr Auftritt erst beim Rollen
  for (const a of el.getAnimations({ subtree: true })) if (ENTRANCES.has(a.animationName)) a.finish();
}

/** Die Karte, auf der der Fokus war, ist inzwischen neu gebaut (etwa nach "Gesehen"): der Link mit demselben Ziel, von mehreren der an ihrem Platz. */
function rebuiltLink({ view, link }) {
  if (!link) return null;
  const off = (a) => Math.abs(a.getBoundingClientRect().top - link.top);
  return [...view.el.querySelectorAll('a[href]')].filter((a) => a.getAttribute('href') === link.href).sort((a, b) => off(a) - off(b))[0];
}

/**
 * Fokus nach dem Seitenwechsel: zurueck dort, wo er war, sonst auf dem Inhalt, damit Bild hoch/runter und das Vorlesen dort beginnen. Der Inhalt selbst hat ihn
 * oft noch von der vorigen Seite, das haelt nichts auf. In der Kopfleiste bleibt er, wo er ist. Der Fernseher fuehrt seinen eigenen (tv.js).
 */
function placeFocus(host, page) {
  if (document.documentElement.dataset.form === 'tv' || ![null, document.body, host].includes(document.activeElement)) return;
  ((page.focus?.isConnected ? page.focus : rebuiltLink(page)) ?? host).focus({ preventScroll: true });
}

/** Die sichtbare Seite geht: sie bleibt stehen oder wird abgebaut. */
function leave(host) {
  const page = current;
  current = null;
  if (!page) return;
  if (!page.keep) return void page.view.destroy?.();
  page.scroll = host.scrollTop;
  page.focus = host.contains(document.activeElement) ? document.activeElement : null;
  const link = page.focus?.closest('a[href]');
  page.link = link && { href: link.getAttribute('href'), top: link.getBoundingClientRect().top };
  page.view.deactivate?.();
  const key = page.keep === 'path' ? page.hash : page.step;
  kept.get(key)?.view.destroy?.(); // dieselbe Adresse noch einmal (eine Suche, deren Text geaendert wurde)
  kept.delete(key);
  kept.set(key, page);
  const alike = [...kept].filter(([, p]) => p.keep === page.keep);
  for (const [k, old] of alike.slice(0, Math.max(0, alike.length - LIMIT))) {
    kept.delete(k);
    old.view.destroy?.();
  }
}

async function render() {
  const mine = ++seq;
  const hash = address();
  const hit = parse(hash) ?? parse('/home');
  const host = $('#view');
  if (!running || !hit || !host || current?.hash === hash) return;
  const step = stepId();
  const info = { path: hit.path, nav: hit.r.nav, params: hit.params };

  const swap = () => {
    if (mine !== seq) return; // von einer neueren Navigation ueberholt
    if (current?.route === hit.r && current.view.showSection) {
      Object.assign(current, { hash, step, info }); // zuerst: ein Bereich darf die Adresse schon beim Aufbau angleichen (rewrite)
      current.view.showSection(hit.params);
      host.scrollTop = 0;
      placeFocus(host, current);
      document.dispatchEvent(new CustomEvent('route', { detail: info }));
      return;
    }
    leave(host);
    const key = hit.r.keep === 'path' ? hash : step;
    const back = hit.r.keep ? kept.get(key) : null;
    kept.delete(key);
    const page = back ?? { view: hit.r.factory(hit.params), route: hit.r, keep: hit.r.keep, due: new Set() };
    // Die Adresse erst jetzt: eine Ansicht darf sie schon beim Aufbau angleichen (rewrite)
    current = Object.assign(page, { hash: address(), step, info });
    host.replaceChildren(page.view.el);
    if (back) standStill(page.view.el);
    host.scrollTop = back ? page.scroll : 0;
    replay(page.view.el);
    if (back) {
      // Wieder im Dokument: Angehaltenes fortsetzen und nachholen, was inzwischen geschah (dieselbe Funktion nur einmal)
      const calls = new Set(['activate', ...page.due].map((method) => page.view[method]));
      page.due.clear();
      for (const call of calls) call?.call(page.view);
    }
    placeFocus(host, page);
    document.dispatchEvent(new CustomEvent('route', { detail: info }));
  };

  const animate = document.startViewTransition && document.documentElement.dataset.anim !== 'reduced' && sharedEl;
  if (animate) {
    const vt = document.startViewTransition(swap);
    try {
      await vt.finished;
    } catch {
      /* Uebergang abgebrochen */
    }
    sharedEl?.style.removeProperty('view-transition-name');
    sharedEl = null;
  } else {
    sharedEl = null;
    swap();
  }
}

window.addEventListener('hashchange', render);
