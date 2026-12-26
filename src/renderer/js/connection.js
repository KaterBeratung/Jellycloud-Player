import { $ } from './dom.js';
import { t, getLocale } from './i18n.js';
import { state, activeServer } from './state.js';
import { announceAddress } from './notice-capsule.js';

/**
 * Verbindungspruefung (wie die Apple-App, ConnectionCheck): Jellyfin und Seerr des aktiven Profils nebeneinander, je Dienst 30 s (mit zweiter Adresse 8 s,
 * dann die andere Adresse), ohne Wiederholung, und nie wird dabei etwas geloescht. Steht die Verbindung, folgt still, was an der Adresse zu tun ist (settle).
 * Der Stand liegt in state.connection ({ profileId, jellyfin, seerr }); jede Aenderung meldet das Ereignis "connection-state". Anlaesse: Start und
 * Profilwechsel (boot), Rueckkehr in die App, eine abgelehnte Anfrage (explainRefusal), nur mit zweiter Adresse auch ein Wechsel des Netzes, das Ende der
 * Wiedergabe und "Erneut versuchen", Einstellungen > Seerr (beim Oeffnen und alle 20 s).
 */

const emit = () => document.dispatchEvent(new CustomEvent('connection-state'));

/**
 * Was zu den Adressen eines Dienstes im Zustand steht. Uebernommen wird nur das seine: der Wechsel des anderen gaelte sonst als gemeldet, bevor das Ergebnis
 * seiner Pruefung da ist.
 */
const ADDRESSES = { jellyfin: ['servers', 'activeServerId', 'connectedUrl'], seerr: ['seerr', 'seerrAddress', 'seerrConnectedUrl'] };
function takeAddresses(service, now) {
  const was = seerrAccount();
  for (const key of ADDRESSES[service]) state[key] = now[key];
  if (service === 'seerr') keepAccount(was);
}

/**
 * Zweite Adresse (src/shared/server-addresses.js): die Pruefung hat die Verbindung nach einem Ausfall auf die andere Adresse gelegt, bei Seerr auch auf das Ziel
 * einer, die umleitet (switched). Die benutzte Adresse ("Verbunden über") steht danach im Zustand; das Ereignis "address-changed" sagt es der Oberflaeche (app.js
 * baut die Seite neu auf). Bei Seerr verfaellt zudem, was Seiten davon geladen haben ("seerr-changed"). Gilt die Anmeldung am Server dort nicht mehr, folgt die
 * Anmeldung: davor soll keine Seite noch einmal laden.
 */
function adoptSwitch(service, { [service]: result, state: now }) {
  if (!result?.switched) return false;
  const used = service === 'jellyfin' ? 'connectedUrl' : 'seerrConnectedUrl';
  if (state[used] === now[used]) return true; // zwei Anlaesse teilten sich eine Pruefung: der Wechsel ist schon gemeldet
  takeAddresses(service, now);
  if (service === 'jellyfin' && result.state !== 'connected') return true;
  document.dispatchEvent(new CustomEvent('address-changed', { detail: { service, kind: result.switched } }));
  if (service === 'seerr') document.dispatchEvent(new CustomEvent('seerr-changed'));
  // Wechselt die App selbst die Adresse des Servers, nennt sie sie immer (Apple 115.9, adoptReachableAddress)
  else announceUsed();
  return true;
}

const settling = new Map(); // Dienst und Profil -> das laufende settle: ein zweiter Anlass waehrenddessen bekommt dasselbe

/**
 * Was nach einer bestaetigten Verbindung an ihrer Adresse zu tun bleibt (backend.js settleConnection): still zurueck zur ersten ("return") oder eine Adresse
 * ersetzen, die umleitet ("redirect"). Niemand wartet darauf: von unterwegs antwortet die erste nicht, und das Nachsehen dauert.
 * @returns {Promise<'return'|'redirect'|null>} null: es blieb, wie es war
 */
function settle(service) {
  const key = `${service}|${state.activeServerId}`;
  if (!settling.has(key)) {
    settling.set(
      key,
      window.jc
        .settleConnection(service)
        .then((r) => adoptSettled(service, r), () => null)
        .finally(() => settling.delete(key))
    );
  }
  return settling.get(key);
}

function adoptSettled(service, r) {
  if (!r) return null;
  if (r.profileId === state.activeServerId) takeAddresses(service, r.state);
  if (r.moved) document.dispatchEvent(new CustomEvent('profile-moved', { detail: { from: r.profileId, to: r.moved } }));
  if ((r.moved ?? r.profileId) !== state.activeServerId) return null;
  emit();
  document.dispatchEvent(new CustomEvent('address-changed', { detail: { service, kind: r.switched } }));
  if (service === 'jellyfin' && r.switched === 'return') announceUsed();
  return r.switched;
}

// Ein Profil hat eine neue Kennung (seine erste Adresse ist eine andere): der Stand seiner Verbindung gilt weiter. Das Ereignis kommt von hier und aus
// Einstellungen > Konto; jede Stelle, die sich etwas zu einem Profil merkt, zieht selbst mit
document.addEventListener('profile-moved', ({ detail }) => {
  if (state.connection?.profileId === detail.from) state.connection = { ...state.connection, profileId: detail.to };
  if (state.activeServerId === detail.to) keepAccount(seerrAccount(detail.from));
});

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

/**
 * Fuer wen gilt, was sich Seiten zu Seerr merken: Profil, Adresse und Konto. Ersetzt die App still eine Adresse, behaelt das Konto seinen ersten Namen (kept):
 * die Seiten bleiben dabei stehen und verloeren sonst, was sie schon geladen haben.
 */
const accountNow = (profile = state.activeServerId) => [profile, state.seerr?.url, state.seerr?.userName].join('|');
const kept = new Map(); // wie es jetzt heisst -> sein erster Name
export const seerrAccount = (profile) => kept.get(accountNow(profile)) ?? accountNow(profile);
const keepAccount = (was) => was !== accountNow() && kept.set(accountNow(), was);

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
  if (r.profileId === id && id === state.activeServerId && !adoptSwitch('seerr', r) && r.seerr.state === 'connected') settle('seerr');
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
  const switched = r.profileId === id && id === state.activeServerId && adoptSwitch('jellyfin', r);
  const settled = r.profileId === id && id === state.activeServerId && !switched && r.jellyfin.state === 'connected' ? settle('jellyfin') : null;
  // Start oder Profilwechsel: die Adresse nennen, wenn die Verbindung steht (bei einem Wechsel hat adoptSwitch sie schon genannt); ohne Verbindung keiner. Die
  // zweite erst, wenn es bei ihr bleibt: daheim hiesse es sonst erst "extern" und gleich darauf "intern"
  if (announce && settled) {
    if (window.JCServerAddresses.same(state.connectedUrl, activeServer()?.url)) announceUsed();
    else settled.then((kind) => kind !== 'return' && id === state.activeServerId && announceUsed());
  }
  if (seq !== checkSeq || r.profileId !== state.activeServerId) return r; // von einer neueren Pruefung oder einem Profilwechsel ueberholt
  state.connection = { ...state.connection, profileId: id, jellyfin: r.jellyfin };
  emit();
  if (!quiet && r.jellyfin.state === 'unauthorized' && state.loggedIn && $('#view')) document.dispatchEvent(new CustomEvent('session-expired', { detail: { confirmed: true } }));
  return r;
}

/** Unter welchem Profil und welcher Adresse die Oberflaeche gerade fragt. */
export const connectionInUse = () => `${state.activeServerId}|${state.connectedUrl}`;

let confirming = null; // { via, run }: mehrere Ablehnungen derselben Verbindung sind eine Pruefung
/**
 * Jellyfin lehnte eine Anfrage ab (401). Abgelaufen ist die Anmeldung erst, wenn die Pruefung der Verbindung es bestaetigt: mit 401 antwortet Jellyfin auch bei
 * gueltiger Anmeldung (eine Bibliothek, die das Konto nicht mehr sehen darf), und die Antwort kann von einer frueheren Verbindung stammen. Danach heisst 401 immer
 * "abgelaufen" (die Pruefung hat es schon gemeldet) und 403 "nicht erlaubt"; alles andere fehlte an der Verbindung, auch ein anderer Jellyfin unter der Adresse.
 * @param {object} e der Fehler; einer ohne 401 bleibt, wie er ist
 * @param {string} [via] die Verbindung, unter der gefragt wurde (connectionInUse)
 */
export async function explainRefusal(e, via = connectionInUse()) {
  if (e?.status !== 401 || e.confirmed) return e;
  const as = (what) => ({ ...e, message: e.message, ...what });
  const same = () => via === connectionInUse();
  let what = { code: 'NOT_JELLYFIN', message: t('trouble.noAnswer.notice') };
  if (same()) {
    if (confirming?.via !== via) {
      const mine = { via, run: runConnectionCheck() };
      confirming = mine;
      mine.run.finally(() => confirming === mine && (confirming = null));
    }
    const { jellyfin } = await confirming.run;
    if (['unauthorized', 'none'].includes(jellyfin.state)) return as({ confirmed: true });
    if (same() && jellyfin.state !== 'unreachable') return as({ status: 403, message: jellyfin.state === 'connected' ? t('trouble.denied') : jellyfin.detail });
    if (jellyfin.otherServer) what = { code: 'OTHER_SERVER', message: t('trouble.otherServer.notice') };
  }
  return as({ status: 0, ...what });
}
