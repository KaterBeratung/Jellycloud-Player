import { $ } from './dom.js';
import { state } from './state.js';
import { revisitSeerr } from './connection.js';

/**
 * Mitteilungen in der Oberflaeche (Plan P17): die Zahl fuer den roten Punkt am Profil (app.js), und die Anlaesse des Abgleichs,
 * die nur die Seite kennt: bestaetigte Verbindung zu Seerr (Start, Profilwechsel, Rueckkehr in die App; Ereignis "seerr-confirmed" aus connection.js) und
 * der Takt der offenen App (jede Minute, solange das Fenster zu sehen ist). Antwortete Seerr zuletzt nicht, sieht der Takt stattdessen nach der Verbindung:
 * pruefte sie nur die Rueckseite, erfuehren die Seiten nichts davon. Weitere Anlaesse liegen in der Rueckseite (Reiter Anfragen, eigene Aktion) und in der Uebersicht
 * (Oeffnen). Erkennung, Ablage und Abstand stehen in src/shared/notifications.js; jede Aenderung meldet das Ereignis "notices-changed".
 * Dazu (Plan P18) das Antippen einer Mitteilung des Systems: das Ziel wartet in der Huelle, bis die Oberflaeche bereit ist und es abholt.
 */
const Notifications = window.JCNotifications;

/**
 * Stand fuer die Oberflaeche: profile (wem er gehoert), active (Seerr eingerichtet), available (ein Profil ist aktiv: Uebersicht mit den Neuerungen der App, auch ohne Seerr),
 * enabled (Mitteilungen zu Seerr an), unread, notice (Zahl fuer Punkt und Menue, Neuerungen eingeschlossen; aus: 0), announce (Kennungen der Neuerungen,
 * fuer die die Kapsel "Neu: …" aussteht; notice-capsule.js) und arrived (Titel des Hinweises "Neu verfügbar", neueste zuerst; available-hint.js).
 */
export const notices = { profile: null, active: false, available: false, enabled: false, unread: 0, notice: 0, announce: [], arrived: [] };

const same = (a, b) => (Array.isArray(a) ? Array.isArray(b) && a.length === b.length && a.every((x, i) => (x && typeof x === 'object' ? JSON.stringify(x) === JSON.stringify(b[i]) : x === b[i])) : a === b);

/** Ein Titel des Hinweises "Neu verfügbar", wie ihn die Rueckseite nennt; null, wenn etwas nicht passt. */
function arrival(x) {
  if (!x || typeof x !== 'object' || typeof x.id !== 'string' || (x.mediaType !== 'movie' && x.mediaType !== 'tv') || !Number.isInteger(x.tmdbId)) return null;
  return { id: x.id, kind: x.kind === 'partiallyAvailable' ? 'partiallyAvailable' : 'available', mediaType: x.mediaType, tmdbId: x.tmdbId, title: typeof x.title === 'string' ? x.title : '', posterPath: typeof x.posterPath === 'string' ? x.posterPath : null };
}

function take(s) {
  if (!s || typeof s !== 'object') return;
  const next = {
    profile: typeof s.profile === 'string' ? s.profile : null,
    active: !!s.active,
    available: !!s.available,
    enabled: !!s.enabled,
    unread: Number(s.unread) || 0,
    notice: Number(s.notice) || 0,
    announce: Array.isArray(s.announce) ? s.announce.filter((x) => typeof x === 'string') : [],
    arrived: Array.isArray(s.arrived) ? s.arrived.map(arrival).filter(Boolean) : []
  };
  if (Object.keys(next).every((k) => same(next[k], notices[k]))) return;
  Object.assign(notices, next);
  document.dispatchEvent(new CustomEvent('notices-changed'));
}

let installed = false;
/** Einmal beim Start der Seite: Meldungen der Rueckseite empfangen, die Anlaesse der Seite verbinden, den Takt stellen. */
export function installNotices() {
  if (installed || !window.jc.notifications) return;
  installed = true;
  window.jc.onNotifications?.((s) => take(s));
  document.addEventListener('seerr-confirmed', () => syncNotices());
  setInterval(() => {
    if (state.loggedIn && document.visibilityState === 'visible') revisitSeerr(syncNotices);
  }, Notifications.INTERVAL_MS);
  // Mitteilungen des Systems (Plan P18): eine angetippte meldet sich (Windows, Android); ohne Meldung fragt die Seite bei der Rueckkehr in die App nach
  window.jc.onNotificationOpen?.(() => takeSystemOpen());
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') takeSystemOpen();
  });
}

// ---------- Angetippte Mitteilung des Systems ----------
let opener = null;
let taking = false;
let again = false;

/** Was eine angetippte Mitteilung oeffnet (app.js: den Titel wie eine Karte der Uebersicht). */
export function setSystemOpener(fn) {
  opener = typeof fn === 'function' ? fn : null;
}

/**
 * Holt das Ziel einer angetippten Mitteilung des Systems ab, wenn eines wartet (die Rueckseite hat schon geprueft, dass es zum aktiven Profil gehoert, und den
 * Eintrag als gelesen gemerkt). Erst wenn die Oberflaeche steht: bei der Anmeldung oder einem Fehler beim Start bleibt es liegen, bis app.js nach dem Aufbau
 * nachsieht (auch nach einem kalten Start durch Antippen). Nie zwei Abholungen zugleich; kommt waehrenddessen eine weitere Meldung, wird danach noch einmal
 * nachgesehen.
 */
export function takeSystemOpen() {
  if (!state.loggedIn || !$('#view') || !opener || !window.jc.notificationTakeOpen) return;
  if (taking) {
    again = true;
    return;
  }
  taking = true;
  window.jc
    .notificationTakeOpen()
    .then(
      (target) => {
        if (target && $('#view')) opener(target);
      },
      () => {}
    )
    .finally(() => {
      taking = false;
      if (again) {
        again = false;
        takeSystemOpen();
      }
    });
}

/** Liste, Einstellungen und Zahl des aktiven Profils (die Zahl geht dabei an den Punkt); null, wenn es nicht geht. */
export function readNotices() {
  if (!window.jc.notifications) return Promise.resolve(null);
  return window.jc.notifications().then(
    (s) => (take(s), s),
    () => null
  );
}

/** Abgleich anstossen: ohne force mit dem Mindestabstand der Rueckseite. Liefert den neuen Stand (oder null). */
export function syncNotices({ force = false } = {}) {
  if (!window.jc.notificationsSync) return Promise.resolve(null);
  return window.jc.notificationsSync({ force }).then(
    (s) => (take(s), s),
    () => null
  );
}

/** Nach einer Aenderung in der Oberflaeche (gelesen, entfernt, Einstellung): den Stand uebernehmen, den die Rueckseite zurueckgibt. */
export const applyNotices = (s) => (take(s), s);

/** Der Hinweis "Neu verfügbar" ist erledigt (available-hint.js): ohne id fuer alle seine Titel, sonst fuer den Titel dieses Eintrags. */
export function arrivedHandled(id = null) {
  if (!window.jc.notificationsArrivedHandled) return Promise.resolve(null);
  return window.jc.notificationsArrivedHandled(typeof id === 'string' ? id : null).then(
    (s) => (take(s), s),
    () => null
  );
}

/** Die Kapsel "Neu: …" ist erschienen (notice-capsule.js): fuer diese Lieferung kommt sie nicht wieder, auch nicht nach einem Neustart. */
export function newsAnnounced() {
  if (!window.jc.notificationsNewsAnnounced) return Promise.resolve(null);
  return window.jc.notificationsNewsAnnounced().then(
    (s) => (take(s), s),
    () => null
  );
}
