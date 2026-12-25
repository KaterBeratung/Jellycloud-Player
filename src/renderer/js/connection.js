import { $ } from './dom.js';
import { getLocale } from './i18n.js';
import { state, activeServer } from './state.js';
import { announceAddress } from './notice-capsule.js';

/**
 * Verbindungspruefung (wie die Apple-App, ConnectionCheck): Jellyfin und Seerr des aktiven Profils nebeneinander, je Dienst 30 s (mit zweiter Adresse 8 s,
 * dann die andere Adresse), ohne Wiederholung, und nie wird dabei etwas geloescht. Der Stand liegt in state.connection ({ profileId, jellyfin, seerr });
 * jede Aenderung meldet das Ereignis "connection-state". Anlaesse: Start und Profilwechsel (boot), Rueckkehr in die App, Wechsel des Netzes und Ende der
 * Wiedergabe (beides nur mit zweiter Adresse), Einstellungen > Seerr (beim Oeffnen und alle 20 s).
 */

const emit = () => document.dispatchEvent(new CustomEvent('connection-state'));

/**
 * Zweite Adresse (src/shared/server-addresses.js): die Pruefung hat die Verbindung auf die andere Adresse gelegt (switched: "failover" nach einem Ausfall,
 * "return" still zurueck zur ersten). Die benutzte Adresse ("Verbunden über") steht danach im Zustand; das Ereignis "address-changed" sagt es der Oberflaeche
 * (app.js baut nach einem Ausfall die Seite neu auf). Ein Ausfall von Seerr verwirft zudem, was Seiten von Seerr geladen haben ("seerr-changed"). Gilt die
 * Anmeldung am Server dort nicht mehr, folgt die Anmeldung: davor soll keine Seite noch einmal laden.
 */
function adoptSwitch(service, result) {
  if (!result?.switched) return false;
  if (service === 'jellyfin') state.connectedUrl = result.address;
  else state.seerrConnectedUrl = result.address;
  if (service === 'jellyfin' && result.state !== 'connected') return true;
  document.dispatchEvent(new CustomEvent('address-changed', { detail: { service, kind: result.switched } }));
  if (service === 'seerr' && result.switched === 'failover') document.dispatchEvent(new CustomEvent('seerr-changed'));
  // Wechselt die App selbst die Adresse des Servers, nennt sie sie immer (Apple 115.9, adoptReachableAddress)
  if (service === 'jellyfin') announceUsed();
  return true;
}

/** "Verbunden über …" fuer das aktive Profil (notice-capsule.js; nur mit zweiter Adresse). */
function announceUsed() {
  const s = activeServer();
  if (s?.alternateUrl && state.connectedUrl) announceAddress({ used: state.connectedUrl, primary: s.url, alternate: s.alternateUrl });
}

/** Stand von Seerr fuer das aktive Profil: none (nicht eingerichtet), checking, connected, unreachable, unauthorized (Anmeldung abgelaufen) oder failed. */
export function seerrState() {
  if (!state.seerr) return 'none';
  const c = state.connection;
  const s = c && c.profileId === state.activeServerId ? c.seerr?.state : null;
  return ['connected', 'unreachable', 'unauthorized', 'failed'].includes(s) ? s : 'checking';
}

/** Das Konto bei Seerr, solange die Verbindung steht, sonst null (Rechte: permissions, ausgewertet in src/shared/seerr-state.js). */
export const seerrUser = () => (seerrState() === 'connected' ? state.connection?.seerr?.user ?? null : null);

/** Fuer wen gilt, was sich Seiten zu Seerr merken: Profil, Adresse und Konto. */
export const seerrAccount = () => [state.activeServerId, state.seerr?.url, state.seerr?.userName].join('|');

/** Dazu die Sprache, wenn sie sich Titel merken: die nennt Seerr in der Sprache der App. */
export const seerrSession = () => `${seerrAccount()}|${getLocale()}`;

function setSeerr(id, seerr) {
  const c = state.connection?.profileId === id ? state.connection : { profileId: id, jellyfin: { state: 'checking' } };
  state.connection = { ...c, seerr };
  emit();
}

let seerrSeq = 0;
/**
 * Prueft nur Seerr. quiet: der bisherige Stand bleibt stehen, bis das Ergebnis da ist (stille Pruefung im Hintergrund); sonst steht zuerst "Wird geprueft".
 * Ein ueberholtes Ergebnis (neuere Pruefung, anderes Profil) zaehlt nicht.
 */
export async function runSeerrCheck({ quiet = false } = {}) {
  const seq = ++seerrSeq;
  const id = state.activeServerId;
  if (!state.seerr) {
    setSeerr(id, { state: 'none' });
    return state.connection.seerr;
  }
  if (!quiet) setSeerr(id, { state: 'checking' });
  let r;
  try {
    r = await window.jc.seerrCheck();
  } catch (e) {
    r = { profileId: id, seerr: { state: 'failed', detail: e.message } };
  }
  // Ein Wechsel der Adresse gilt auch, wenn das Ergebnis selbst ueberholt ist (die Rueckseite benutzt die neue Adresse schon)
  if (r.profileId === id && id === state.activeServerId) adoptSwitch('seerr', r.seerr);
  if (seq !== seerrSeq || r.profileId !== id || id !== state.activeServerId) return r.seerr;
  setSeerr(id, r.seerr);
  return r.seerr;
}

/**
 * Zurueck auf einer Seite von Seerr und bei jedem Anlass, der sie neu holt (load): antwortete Seerr zuletzt nicht, erst nachsehen; antwortet es wieder, laedt
 * die Seite selbst ("connection-state").
 */
export const revisitSeerr = (load) => (['unreachable', 'failed', 'unauthorized'].includes(seerrState()) ? runSeerrCheck({ quiet: true }) : load());

let checkSeq = 0;
/**
 * Prueft Jellyfin und Seerr des aktiven Profils. Das Versprechen wartet nur auf Jellyfin (der Start haengt davon ab); Seerr laeuft daneben und meldet
 * sich, wenn es so weit ist. quiet: eine abgelehnte Jellyfin-Anmeldung nicht selbst melden (boot entscheidet dann). announce: danach "Verbunden über …"
 * nennen, wenn die Verbindung steht (Start der App und Profilwechsel, Apple 115.9; nicht bei jeder Rueckkehr in die App). Bis das Ergebnis da ist, gilt fuer
 * dasselbe Profil der letzte Stand: sonst verloren die Seiten bei jeder Rueckkehr in die App fuer einen Augenblick, was es nur mit Seerr gibt.
 */
export async function runConnectionCheck({ quiet = false, announce = false } = {}) {
  const seq = ++checkSeq;
  const id = state.activeServerId;
  const known = state.connection?.profileId === id ? state.connection : null;
  const checking = { state: 'checking' };
  const knownSeerr = known && known.seerr?.state !== 'none' ? known.seerr : null;
  state.connection = { profileId: id, jellyfin: known?.jellyfin ?? checking, seerr: state.seerr ? knownSeerr ?? checking : { state: 'none' } };
  emit();
  // Bestaetigte Verbindung zu Seerr (Start, Profilwechsel, Rueckkehr in die App): ein Anlass fuer den Abgleich der Mitteilungen (notices.js). Die Pruefung
  // der Einstellungen alle 20 s ist keiner.
  runSeerrCheck({ quiet: true }).then((s) => {
    if (s?.state === 'connected' && id === state.activeServerId) document.dispatchEvent(new CustomEvent('seerr-confirmed'));
  });
  let r;
  try {
    r = await window.jc.checkConnection({ seerr: false });
  } catch (e) {
    r = { profileId: id, jellyfin: { state: 'failed', detail: e.message } };
  }
  const switched = r.profileId === id && id === state.activeServerId && adoptSwitch('jellyfin', r.jellyfin);
  if (seq !== checkSeq || r.profileId !== state.activeServerId) return r; // von einer neueren Pruefung oder einem Profilwechsel ueberholt
  state.connection = { ...state.connection, profileId: id, jellyfin: r.jellyfin };
  emit();
  // Start oder Profilwechsel: die Adresse nennen, wenn die Verbindung steht (bei einem Wechsel hat adoptSwitch sie schon genannt); ohne Verbindung keiner
  if (announce && !switched && r.jellyfin.state === 'connected') announceUsed();
  if (!quiet && r.jellyfin.state === 'unauthorized' && state.loggedIn && $('#view')) document.dispatchEvent(new CustomEvent('session-expired'));
  return r;
}
