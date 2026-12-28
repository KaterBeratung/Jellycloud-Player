import { $ } from './dom.js';
import { t, getLocale } from './i18n.js';
import { state, activeServer } from './state.js';
import { announceAddress } from './notice-capsule.js';

/**
 * Verbindungspruefung (wie die Apple-App, ConnectionCheck): Jellyfin und Seerr des aktiven Profils nebeneinander, je Dienst 30 s (mit zweiter Adresse 8 s,
 * dann die andere Adresse), ohne Wiederholung, und nie wird dabei etwas geloescht. Steht die Verbindung, folgt still, was an der Adresse zu tun ist (settle).
 * Der Stand liegt in state.connection ({ profileId, jellyfin, seerr }); jede Aenderung meldet das Ereignis "connection-state". Anlaesse: Start und
 * Profilwechsel (boot), Rueckkehr in die App, eine abgelehnte Anfrage (explainRefusal), nur mit zweiter Adresse auch ein Wechsel des Netzes, das Ende der
 * Wiedergabe und "Erneut versuchen", Einstellungen > Seerr (beim Oeffnen und alle 20 s), jede Minute, solange Seerr nicht antwortet (notices.js).
 */

const emit = () => document.dispatchEvent(new CustomEvent('connection-state'));

/**
 * Was zu den Adressen eines Dienstes im Zustand steht. Uebernommen wird nur das seine: der Wechsel des anderen gaelte sonst als gemeldet, bevor das Ergebnis
 * seiner Pruefung da ist.
 */
const ADDRESSES = { jellyfin: ['servers', 'activeServerId', 'connectedUrl'], seerr: ['seerr', 'seerrAddress', 'seerrConnectedUrl'] };
function takeAddresses(service, now) {
  const was = seerrAccount();
  const saved = savedAccount();
  for (const key of ADDRESSES[service]) state[key] = now[key];
  if (service === 'seerr') keepAccount(was, saved);
}

/**
 * Gehoert ein Ergebnis der Rueckseite dem aktiven Profil? profileId: wie es hiess, als es gefragt wurde, named: wie es danach heisst. Zieht das Profil waehrend einer
 * Pruefung von Seerr um, hat die Oberflaeche es vielleicht schon erfahren, vielleicht noch nicht (das sagt ihr die Antwort zu Jellyfin).
 */
const isMine = ({ profileId, named }) => [profileId, named].includes(state.activeServerId);

/** Nennt die Rueckseite fuer den Dienst noch dieselben Adressen? Eine neue erste Adresse von Jellyfin zeigt sich schon an der Kennung (moved). */
const isSame = (service, now) =>
  service === 'jellyfin'
    ? state.connectedUrl === now.connectedUrl
    : state.seerrConnectedUrl === now.seerrConnectedUrl && state.seerr?.url === now.seerr?.url && state.seerr?.alternateUrl === now.seerr?.alternateUrl;

const tellSwitch = (service, kind) => document.dispatchEvent(new CustomEvent('address-changed', { detail: { service, kind } }));

/**
 * Uebernimmt den Zustand nach einem Wechsel der Adresse und meldet, falls das Profil dabei eine neue Kennung bekam (moved). Falsch, wenn es nichts zu melden gibt: der
 * Wechsel ist schon gemeldet (zwei Anlaesse teilten sich eine Pruefung), oder inzwischen ist ein anderes Profil an der Reihe, hier oder erst in der Rueckseite.
 */
function takeSwitch(service, r, moved) {
  const now = r.state;
  if (isMine(r) && isSame(service, now) && [undefined, state.activeServerId].includes(moved)) return false;
  const mine = isMine(r) && now.activeServerId === r.named;
  // Wechselte auch Seerr, waehrend nur die Rueckseite die neue Kennung schon kannte, gehoerte sein Ergebnis hier noch zu niemandem: sein Wechsel steckt in diesem Zustand
  const seerrToo = mine && moved && !isSame('seerr', now);
  if (seerrToo) takeAddresses('seerr', now);
  if (mine) takeAddresses(service, now);
  if (moved) document.dispatchEvent(new CustomEvent('profile-moved', { detail: { from: r.profileId, to: moved } }));
  if (seerrToo) {
    tellSwitch('seerr', 'redirect');
    document.dispatchEvent(new CustomEvent('seerr-changed'));
  }
  return mine;
}

/**
 * Zweite Adresse (src/shared/server-addresses.js): die Pruefung hat die Verbindung nach einem Ausfall auf die andere Adresse gelegt oder auf das Ziel einer, die
 * umleitet (switched). Die benutzte Adresse ("Verbunden über") steht danach im Zustand; das Ereignis "address-changed" sagt es der Oberflaeche (nach einem
 * Ausfall baut app.js die Seite neu auf). Bei Seerr verfaellt zudem, was Seiten davon geladen haben ("seerr-changed"). Gilt die Anmeldung am Server dort nicht
 * mehr, folgt die Anmeldung: davor soll keine Seite noch einmal laden.
 */
function adoptSwitch(service, r) {
  const result = r[service];
  if (!result?.switched) return false;
  const via = connectionInUse();
  if (!takeSwitch(service, r, result.moved)) return true;
  if (service === 'jellyfin') carried.set(via, connectionInUse());
  if (service === 'jellyfin' && result.state !== 'connected') return true;
  tellSwitch(service, result.switched);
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
  if (!r || !takeSwitch(service, r, r.moved)) return null;
  emit();
  tellSwitch(service, r.switched);
  if (service === 'jellyfin' && r.switched === 'return') announceUsed();
  return r.switched;
}

// Ein Profil hat eine neue Kennung (seine erste Adresse ist eine andere): der Stand seiner Verbindung gilt weiter. Das Ereignis kommt von hier und aus
// Einstellungen > Konto; jede Stelle, die sich etwas zu einem Profil merkt, zieht selbst mit
document.addEventListener('profile-moved', ({ detail }) => {
  if (state.connection?.profileId === detail.from) state.connection = { ...state.connection, profileId: detail.to };
  if (state.activeServerId === detail.to) keepAccount(seerrAccount(detail.from), savedAccount(detail.from));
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
function keepAccount(was, saved) {
  if (was !== accountNow()) kept.set(accountNow(), was);
  const now = savedAccount();
  if (saved && now && saved !== now) document.dispatchEvent(new CustomEvent('seerr-account-moved', { detail: { from: saved, to: now } }));
}

/**
 * Wem gehoert, was das Ende der App ueberdauert (die gemerkten Anfragen, views/seerr-rows.js): Profil, Adresse und Nummer des Kontos bei Seerr, wie sie jetzt
 * heissen. null, solange die Nummer nicht bekannt ist.
 */
export const savedAccount = (profile = state.activeServerId) => (state.seerr?.userId ? [profile, state.seerr.url, state.seerr.userId].join('|') : null);

/**
 * Bei Seerr gilt ein anderes Konto oder keines mehr: alles, was sich die Oberflaeche von dort gemerkt hat, geht in einem Schritt. Wer sich etwas merkt, hoert auf
 * das Ereignis und verwirft auch, was gerade noch laedt. Die Rueckseite hat das ihre da schon vergessen (backend.js forgetSeerrAccount).
 */
export const forgetSeerr = () => document.dispatchEvent(new CustomEvent('seerr-forgotten'));

/** Dazu die Sprache, wenn sie sich Titel merken: die nennt Seerr in der Sprache der App. */
export const seerrSession = () => `${seerrAccount()}|${getLocale()}`;

function setSeerr(id, seerr) {
  const c = state.connection?.profileId === id ? state.connection : { profileId: id, jellyfin: { state: 'checking' } };
  state.connection = { ...c, seerr };
  emit();
}

let seerrSeq = 0;
const strangers = new Set(); // Profile, unter deren Sitzung sich ein fremdes Konto meldete: vergessen und neu aufgebaut wird dann einmal, nicht bei jeder Pruefung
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
  const mine = isMine(r);
  if (mine && !adoptSwitch('seerr', r) && r.seerr.state === 'connected') settle('seerr');
  if (seq !== seerrSeq || !mine) return r.seerr;
  const profile = state.activeServerId;
  if (r.seerr.state === 'connected') {
    strangers.delete(profile);
    // Die Nummer des Kontos, sobald Seerr sie zum ersten Mal nennt (die Rueckseite hat sie dem Profil schon nachgetragen)
    if (state.seerr && !state.seerr.userId) state.seerr = { ...state.seerr, userId: r.seerr.user?.id };
  }
  const stranger = r.seerr.reason === 'foreign' && !strangers.has(profile);
  if (stranger) {
    strangers.add(profile);
    forgetSeerr();
  }
  setSeerr(profile, r.seerr);
  if (stranger) document.dispatchEvent(new CustomEvent('seerr-foreign'));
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
  const switched = adoptSwitch('jellyfin', r);
  const settled = r.profileId === id && id === state.activeServerId && !switched && r.jellyfin.state === 'connected' ? settle('jellyfin') : null;
  // Start oder Profilwechsel: die Adresse nennen, wenn die Verbindung steht (bei einem Wechsel hat adoptSwitch sie schon genannt); ohne Verbindung keiner. Die
  // zweite erst, wenn es bei ihr bleibt: daheim hiesse es sonst erst "extern" und gleich darauf "intern"
  if (announce && settled) {
    if (window.JCServerAddresses.same(state.connectedUrl, activeServer()?.url)) announceUsed();
    else settled.then((kind) => kind !== 'return' && id === state.activeServerId && announceUsed());
  }
  const checked = r.jellyfin.moved ?? r.profileId; // leitet die Adresse um, hat das Profil dabei womoeglich eine neue Kennung bekommen
  if (seq !== checkSeq || checked !== state.activeServerId) return r; // von einer neueren Pruefung oder einem Profilwechsel ueberholt
  stranded = r.jellyfin.redirected && !r.jellyfin.held ? { via: connectionInUse(), until: performance.now() + STRANDED_MS } : null;
  state.connection = { ...state.connection, profileId: checked, jellyfin: r.jellyfin };
  emit();
  if (!quiet && r.jellyfin.state === 'unauthorized' && state.loggedIn && $('#view')) document.dispatchEvent(new CustomEvent('session-expired', { detail: { confirmed: true } }));
  return r;
}

/** Unter welchem Profil und welcher Adresse die Oberflaeche gerade fragt. */
export const connectionInUse = () => `${state.activeServerId}|${state.connectedUrl}`;

let confirming = null; // { via, run }: mehrere Ablehnungen derselben Verbindung sind eine Pruefung
/** Die Pruefung, die alle teilen, denen unter via eine Anfrage misslang. */
function confirm(via) {
  if (confirming?.via !== via) {
    const mine = { via, run: runConnectionCheck() };
    confirming = mine;
    mine.run.finally(() => confirming === mine && (confirming = null));
  }
  return confirming.run;
}

const carried = new Map(); // Verbindung -> die, unter der es fuer dasselbe Profil weiterging (adoptSwitch)
const STRANDED_MS = 10_000;
let stranded = null; // { via, until }: am Ende dieser Umleitung war eben erst kein Server (die Anmeldeseite eines WLANs); so lange fragt nicht jede Aktion wieder
/**
 * Die Adresse leitete eine Anfrage zu einem anderen Rechner um, und dorthin ging sie nicht mit (src/main/net-fetch.js): kein Server hat sie ausgefuehrt. Wahr,
 * wenn das Profil jetzt am Ziel verbunden ist; dann geht dieselbe Anfrage noch einmal.
 */
async function carriedOn(e, via) {
  if (!window.JCConnectionTrouble.isRedirect(e?.status)) return false;
  if (via === connectionInUse() && !(stranded?.via === via && performance.now() < stranded.until)) await confirm(via);
  return carried.get(via) === connectionInUse();
}

/** Fragt den Server ueber den Hauptprozess (call). Ist er umgezogen, geht dasselbe an der neuen Adresse noch einmal, und wer fragt, merkt nichts. */
export async function askServer(call) {
  const via = connectionInUse();
  try {
    return await call();
  } catch (e) {
    if (await carriedOn(e, via)) return call();
    throw e;
  }
}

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
    const { jellyfin } = await confirm(via);
    if (['unauthorized', 'none'].includes(jellyfin.state)) return as({ confirmed: true });
    if (same() && jellyfin.state !== 'unreachable') return as({ status: 403, message: jellyfin.state === 'connected' ? t('trouble.denied') : jellyfin.detail });
    if (jellyfin.otherServer) what = { code: 'OTHER_SERVER', message: t('trouble.otherServer.notice') };
  }
  return as({ status: 0, ...what });
}
