import { $ } from './dom.js';
import { state } from './state.js';

/**
 * Verbindungspruefung (wie die Apple-App, ConnectionCheck): Jellyfin und Seerr des aktiven Profils nebeneinander, je Dienst 30 s (mit zweiter Adresse 8 s,
 * dann die andere Adresse), ohne Wiederholung, und nie wird dabei etwas geloescht. Der Stand liegt in state.connection ({ profileId, jellyfin, seerr });
 * jede Aenderung meldet das Ereignis "connection-state". Anlaesse: Start und Profilwechsel (boot), Rueckkehr in die App, Wechsel des Netzes (nur mit
 * zweiter Adresse), Einstellungen > Seerr (beim Oeffnen und alle 20 s).
 */

const emit = () => document.dispatchEvent(new CustomEvent('connection-state'));

/**
 * Zweite Adresse (src/shared/server-addresses.js): die Pruefung hat die Verbindung auf die andere Adresse gelegt (switched: "failover" nach einem Ausfall,
 * "return" still zurueck zur ersten). Die benutzte Adresse ("Verbunden über") steht danach im Zustand; das Ereignis "address-changed" sagt es der Oberflaeche
 * (app.js baut nach einem Ausfall die Seite neu auf). Ein Ausfall von Seerr verwirft zudem, was Seiten von Seerr geladen haben ("seerr-changed").
 */
function adoptSwitch(service, result) {
  if (!result?.switched) return;
  if (service === 'jellyfin') state.connectedUrl = result.address;
  else state.seerrConnectedUrl = result.address;
  document.dispatchEvent(new CustomEvent('address-changed', { detail: { service, kind: result.switched } }));
  if (service === 'seerr' && result.switched === 'failover') document.dispatchEvent(new CustomEvent('seerr-changed'));
}

/** Stand von Seerr fuer das aktive Profil: none (nicht eingerichtet), checking, connected, unreachable, unauthorized (Anmeldung abgelaufen) oder failed. */
export function seerrState() {
  if (!state.seerr) return 'none';
  const c = state.connection;
  const s = c && c.profileId === state.activeServerId ? c.seerr?.state : null;
  return ['connected', 'unreachable', 'unauthorized', 'failed'].includes(s) ? s : 'checking';
}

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

let checkSeq = 0;
/**
 * Prueft Jellyfin und Seerr des aktiven Profils. Das Versprechen wartet nur auf Jellyfin (der Start haengt davon ab); Seerr laeuft daneben und meldet
 * sich, wenn es so weit ist. quiet: eine abgelehnte Jellyfin-Anmeldung nicht selbst melden (boot entscheidet dann).
 */
export async function runConnectionCheck({ quiet = false } = {}) {
  const seq = ++checkSeq;
  const id = state.activeServerId;
  state.connection = { profileId: id, jellyfin: { state: 'checking' }, seerr: { state: state.seerr ? 'checking' : 'none' } };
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
  if (r.profileId === id && id === state.activeServerId) adoptSwitch('jellyfin', r.jellyfin);
  if (seq !== checkSeq || r.profileId !== state.activeServerId) return r; // von einer neueren Pruefung oder einem Profilwechsel ueberholt
  state.connection = { ...state.connection, profileId: id, jellyfin: r.jellyfin };
  emit();
  if (!quiet && r.jellyfin.state === 'unauthorized' && state.loggedIn && $('#view')) document.dispatchEvent(new CustomEvent('session-expired'));
  return r;
}
