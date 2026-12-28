import { t, getLocale } from './i18n.js';
import { state, activeServer } from './state.js';
import { announceAddress } from './notice-capsule.js';

/**
 * Verbindungspruefung (wie die Apple-App, ConnectionCheck): Jellyfin und Seerr des aktiven Profils nebeneinander, je Adresse 5 s, dann die andere, und nie wird
 * dabei etwas geloescht. Danach folgt still, was an der Adresse zu tun ist, und die Antwort, die erst nach der Frist kommt (settle). Der Stand liegt in
 * state.connection ({ profileId, jellyfin, seerr }); jede Aenderung meldet das Ereignis "connection-state".
 * Anlaesse: Start und Profilwechsel (boot), Rueckkehr in die App, ein Wechsel des Netzes, das Ende der Wiedergabe, "Erneut versuchen", Einstellungen > Seerr beim
 * Oeffnen und jede Anfrage, die der Server ablehnt (explainRefusal) oder die an der Verbindung scheitert (missed). Antwortet ein Dienst nicht, fragt ein Takt
 * fuer die ganze App ihn still weiter (pulse). Ist er wieder da, sagt es das Ereignis "service-returned".
 */
const Trouble = window.JCConnectionTrouble;

const emit = () => document.dispatchEvent(new CustomEvent('connection-state'));

// ---------- Der Takt ----------

let checks = 0; // Pruefungen, die gerade laufen
const checkedAt = { jellyfin: -Infinity, seerr: -Infinity }; // wann die letzte Pruefung eines Dienstes endete
let startOut = null; // Verbindung, unter der der Aufbau der App scheiterte, obwohl der Server antwortet (startFailed)
let timer = null;

const pulseAsks = () =>
  Trouble.pulseAsks({
    visible: document.visibilityState === 'visible',
    loggedIn: state.loggedIn,
    playing: document.documentElement.classList.contains('playing'),
    checking: checks > 0,
    jellyfin: startOut === connectionInUse() ? 'unreachable' : serverState(),
    seerr: seerrState()
  });

/** Stellt den einen Zeitgeber neu: am Ende jeder Pruefung, mit jedem neuen Stand und wenn das Fenster erscheint oder verschwindet. */
function pulse() {
  clearTimeout(timer);
  if (pulseAsks().length) timer = setTimeout(beat, Trouble.PULSE_MS);
}
document.addEventListener('connection-state', pulse);
document.addEventListener('visibilitychange', pulse);

/** Fragt jetzt: wenn die Zeit des Takts um ist, und sobald der Player weg ist (app.js), denn unter ihm ruhte er und stellte sich nicht neu. */
export function beat() {
  const due = pulseAsks();
  if (due.includes('jellyfin')) checkServer({ attach: true, beat: true });
  if (due.includes('seerr')) runSeerrCheck({ quiet: true, attach: true });
}

/** Der Aufbau scheiterte, obwohl der Server antwortet (die Bibliotheken kamen nicht): auch dann sieht der Takt nach, und mit der Antwort geht es weiter. */
export function startFailed() {
  startOut = connectionInUse();
  pulse();
}

/** Fragt die Rueckseite (ask) nach einem Dienst. Solange ruht der Takt. */
async function check(service, ask) {
  const id = state.activeServerId;
  checks++;
  try {
    return await ask();
  } catch (e) {
    return { profileId: id, [service]: { state: 'failed', detail: e.message } };
  } finally {
    checks--;
    checkedAt[service] = performance.now();
    pulse();
  }
}

/** Traegt den Stand eines Dienstes ein; der andere behaelt seinen. */
function setService(service, now) {
  const id = state.activeServerId;
  const c = state.connection?.profileId === id ? state.connection : { profileId: id, jellyfin: { state: 'checking' }, seerr: { state: 'checking' } };
  state.connection = { ...c, [service]: now };
  emit();
}

let caughtUp = -Infinity; // wann die Seiten zuletzt von selbst nachluden, weil ein Dienst wieder da war
const owed = new Set(); // Dienste, bei denen seitdem eine weitere Anfrage scheiterte (missed)
/**
 * Ein Dienst antwortet wieder (app.js). reload: welche Seiten still nachladen, 'all', 'others' (die sichtbare laedt schon selbst) oder null (sie hoeren wie bei
 * Seerr selbst auf den neuen Stand). Nachgeladen wird nur, wenn seit dem letzten Mal etwas Neues ausblieb: ein Server, der fuer jede Antwort laenger braucht als
 * die Frist, gilt sonst bei jeder Pruefung erst als weg und dann als zurueck, und eine Abfrage, die auf Dauer scheitert, triebe das im Kreis.
 */
function tellReturn(service, reload) {
  const due = owed.delete(service) ? reload : null;
  if (due) caughtUp = performance.now();
  document.dispatchEvent(new CustomEvent('service-returned', { detail: { service, reload: due } }));
}

// ---------- Adressen ----------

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
 * umleitet (switched). Die benutzte Adresse ("Verbunden über") steht danach im Zustand; das Ereignis "address-changed" sagt es der Oberflaeche. Die Seiten
 * bleiben stehen und holen still nach, was ausblieb (takeServer). Bei Seerr verfaellt, was sie davon geladen haben ("seerr-changed"). Gilt die Anmeldung am
 * Server dort nicht mehr, folgt die Anmeldung: davor soll keine Seite noch einmal laden.
 */
function adoptSwitch(service, r, quiet = false) {
  const result = r[service];
  if (!result?.switched) return false;
  const via = connectionInUse();
  if (!takeSwitch(service, r, result.moved)) return true;
  if (service === 'jellyfin') carried.set(via, connectionInUse());
  if (service === 'jellyfin' && result.state !== 'connected') return true;
  tellSwitch(service, result.switched);
  if (service === 'seerr') document.dispatchEvent(new CustomEvent('seerr-changed'));
  // Wechselt die App selbst die Adresse des Servers, nennt sie sie immer (Apple 115.9, adoptReachableAddress); mitten in der App erst, wenn es bei ihr bleibt
  else if (quiet || result.switched !== 'failover') announceUsed();
  else announceSoon();
  return true;
}

/**
 * Was nach einer Pruefung noch geschieht (backend.js settleConnection); niemand wartet darauf. Steht die Verbindung (stands): still zurueck zur ersten Adresse
 * ("return") oder eine ersetzen, die umleitet ("redirect"); von unterwegs antwortet die erste nicht, und das Nachsehen dauert. Danach die Antwort der ersten
 * Adresse, wenn dort noch eine Frage offen ist: ein Server, der erst aufwacht oder immer langsam ist, bliebe sonst weg. Jeder Anlass sieht selbst nach, auch
 * waehrend ein frueherer noch auf eine solche Antwort wartet.
 * @returns {Promise<'return'|'redirect'|null>} null: es blieb, wie es war
 */
function settle(service, stands) {
  const settled = stands ? window.jc.settleConnection(service).then((r) => adoptSettled(service, r), () => null) : Promise.resolve(null);
  settled.then(() => window.jc.settleConnection(service, true)).then((r) => r && adoptLate(service, r), () => {});
  return settled;
}

function adoptSettled(service, r) {
  if (!r || !takeSwitch(service, r, r.moved)) return null;
  emit();
  tellSwitch(service, r.switched);
  if (service === 'jellyfin' && r.switched === 'return') {
    if (announcing) clearTimeout(announcing); // die andere war noch nicht genannt: dann bleibt auch der Rueckweg still
    else announceUsed();
    announcing = null;
  }
  return r.switched;
}

function adoptLate(service, r) {
  const out = service === 'seerr' ? Trouble.seerrIsOut(seerrState()) : serverState() === 'unreachable';
  if (r.switched) adoptSettled(service, r);
  if (!isMine(r)) return;
  if (service === 'seerr') takeSeerr(r.seerr, out);
  else if (!running) takeServer(r.jellyfin, { out }); // eine Pruefung, die gerade laeuft, bekommt dieselbe Antwort und weiss, was danach laedt ("Erneut versuchen")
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

const CALM_MS = 3000;
let announcing = null; // der Hinweis auf die andere Adresse, solange er noch wartet
/**
 * Nach einem Ausfall mitten in der App: ein Server, der nur etwas laenger brauchte, antwortet gleich danach unter der ersten, und es hiesse erst "extern", dann
 * "intern".
 */
function announceSoon() {
  const via = connectionInUse();
  clearTimeout(announcing);
  announcing = setTimeout(() => {
    announcing = null;
    if (state.loggedIn && via === connectionInUse()) announceUsed();
  }, CALM_MS);
}

// ---------- Stand der Dienste ----------

/** Stand von Jellyfin fuer das aktive Profil: checking (noch nicht bekannt), connected, unreachable, unauthorized oder failed. */
export const serverState = () => (state.connection?.profileId === state.activeServerId && state.connection.jellyfin?.state) || 'checking';

/** Stand von Seerr fuer das aktive Profil: none (nicht eingerichtet), checking, connected, unreachable, unauthorized (Anmeldung abgelaufen) oder failed. */
export function seerrState() {
  if (!state.seerr) return 'none';
  const c = state.connection;
  const s = c && c.profileId === state.activeServerId ? c.seerr?.state : null;
  return ['connected', 'unreachable', 'unauthorized', 'failed'].includes(s) ? s : 'checking';
}

/** Seerr antwortet nur gerade nicht, oder die App sieht noch nach: was eine Seite schon geladen hat, bleibt solange stehen. */
export const seerrAway = () => seerrState() === 'checking' || Trouble.seerrIsOut(seerrState());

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

// ---------- Pruefen ----------

let seerrSeq = 0;
const strangers = new Set(); // Profile, unter deren Sitzung sich ein fremdes Konto meldete: vergessen und neu aufgebaut wird dann einmal, nicht bei jeder Pruefung
/**
 * Prueft nur Seerr. quiet: der bisherige Stand bleibt stehen, bis das Ergebnis da ist (stille Pruefung im Hintergrund); sonst steht zuerst "Wird geprueft".
 * attach wie in checkServer. Ein ueberholtes Ergebnis (neuere Pruefung, anderes Profil) zaehlt nicht.
 */
export async function runSeerrCheck({ quiet = false, attach = false } = {}) {
  const seq = ++seerrSeq;
  if (!state.seerr) {
    setService('seerr', { state: 'none' });
    return state.connection.seerr;
  }
  const out = Trouble.seerrIsOut(seerrState());
  if (!quiet) setService('seerr', { state: 'checking' });
  const r = await check('seerr', () => window.jc.seerrCheck({ attach }));
  // Ein Wechsel der Adresse gilt auch, wenn das Ergebnis selbst ueberholt ist (die Rueckseite benutzt die neue Adresse schon)
  const mine = isMine(r);
  if (mine) settle('seerr', !adoptSwitch('seerr', r) && r.seerr.state === 'connected');
  if (seq === seerrSeq && mine) takeSeerr(r.seerr, out);
  return r.seerr;
}

/** Der neue Stand von Seerr und was daraus folgt. out: bis eben antwortete es nicht. */
function takeSeerr(now, out) {
  const profile = state.activeServerId;
  const connected = now.state === 'connected';
  const stood = seerrState() === 'connected';
  if (connected) {
    strangers.delete(profile);
    // Die Nummer des Kontos, sobald Seerr sie zum ersten Mal nennt (die Rueckseite hat sie dem Profil schon nachgetragen)
    if (state.seerr && !state.seerr.userId) state.seerr = { ...state.seerr, userId: now.user?.id };
  }
  const stranger = now.reason === 'foreign' && !strangers.has(profile);
  if (stranger) {
    strangers.add(profile);
    forgetSeerr();
  }
  setService('seerr', now);
  if (stranger) document.dispatchEvent(new CustomEvent('seerr-foreign'));
  if (!connected || !(out || owed.has('seerr'))) return;
  if (out) document.dispatchEvent(new CustomEvent('seerr-confirmed'));
  // Nur ein Aussetzer: dann laden die Seiten nach. Einen neuen Stand und eine andere Adresse erfahren seine Seiten selbst ("connection-state", "seerr-changed")
  tellReturn('seerr', stood && !now.switched ? 'all' : null);
}

/**
 * Zurueck auf einer Seite von Seerr und bei jedem Anlass, der sie neu holt (load): antwortete Seerr zuletzt nicht, erst nachsehen; antwortet es wieder, laedt
 * die Seite selbst ("connection-state").
 */
export const revisitSeerr = (load) => (['unreachable', 'failed', 'unauthorized'].includes(seerrState()) ? runSeerrCheck({ quiet: true }) : load());

/**
 * Prueft Jellyfin und Seerr des aktiven Profils. Das Versprechen wartet nur auf Jellyfin (der Start haengt davon ab); Seerr laeuft daneben und meldet
 * sich, wenn es so weit ist. quiet: eine abgelehnte Jellyfin-Anmeldung nicht selbst melden (boot entscheidet dann). announce: danach "Verbunden über …"
 * nennen, wenn die Verbindung steht (Start der App und Profilwechsel, Apple 115.9; nicht bei jeder Rueckkehr in die App). retry: die sichtbare Seite versucht es
 * gerade selbst noch einmal. Bis das Ergebnis da ist, gilt fuer dasselbe Profil der letzte Stand: sonst verloren die Seiten bei jeder Rueckkehr in die App fuer
 * einen Augenblick, was es nur mit Seerr gibt.
 */
export function runConnectionCheck({ quiet = false, announce = false, retry = false } = {}) {
  const id = state.activeServerId;
  const known = state.connection?.profileId === id ? state.connection : null;
  const checking = { state: 'checking' };
  const knownSeerr = known && known.seerr?.state !== 'none' ? known.seerr : null;
  if (quiet) {
    startOut = null; // die App baut sich gerade neu auf
    owed.clear();
  }
  state.connection = { profileId: id, jellyfin: known?.jellyfin ?? checking, seerr: state.seerr ? knownSeerr ?? checking : { state: 'none' } };
  emit();
  // Bestaetigte Verbindung zu Seerr (Start, Profilwechsel, Rueckkehr in die App): ein Anlass fuer den Abgleich der Mitteilungen (notices.js), wie seine Rueckkehr
  // nach einem Ausfall (takeSeerr)
  runSeerrCheck({ quiet: true }).then((s) => {
    if (s?.state === 'connected' && id === state.activeServerId) document.dispatchEvent(new CustomEvent('seerr-confirmed'));
  });
  return checkServer({ quiet, announce, retry });
}

let checkSeq = 0;
let running = null; // { via, run }: die juengste Pruefung von Jellyfin, solange sie laeuft
/**
 * Prueft nur Jellyfin, ohne dass man etwas davon sieht: die ganze Pruefung, eine gescheiterte Anfrage und der Takt benutzen dieselbe.
 * @param {object} [o] quiet, announce und retry wie in runConnectionCheck
 * @param {boolean} [o.attach] haengt sich an eine Frage, auf die der Server noch antworten kann (Takt, gescheiterte Anfrage); jeder andere Anlass fragt neu
 * @param {boolean} [o.beat] vom Takt: antwortet der Server, ist auch ein gescheiterter Aufbau noch einmal dran (startFailed)
 * @returns {Promise<object>} das Ergebnis der Rueckseite (backend.js checkConnection); returned: er antwortet, und die Seiten holen nach (takeServer)
 */
function checkServer(o = {}) {
  const mine = { via: connectionInUse(), run: judgeServer(o) };
  running = mine;
  mine.run.finally(() => running === mine && (running = null));
  return mine.run;
}
async function judgeServer({ attach = false, beat = false, quiet = false, announce = false, retry = false }) {
  const seq = ++checkSeq;
  const id = state.activeServerId;
  const r = await check('jellyfin', () => window.jc.checkConnection({ seerr: false, attach }));
  const connected = r.jellyfin.state === 'connected';
  const out = serverState() === 'unreachable' || (beat && startOut === connectionInUse());
  if (beat && connected) startOut = null;
  const switched = adoptSwitch('jellyfin', r, quiet);
  const stands = connected && !switched && r.profileId === id && id === state.activeServerId;
  const settled = settle('jellyfin', stands);
  // Start oder Profilwechsel: die Adresse nennen, wenn die Verbindung steht (bei einem Wechsel hat adoptSwitch sie schon genannt); ohne Verbindung keiner. Die
  // zweite erst, wenn es bei ihr bleibt: daheim hiesse es sonst erst "extern" und gleich darauf "intern"
  if (announce && stands) {
    if (window.JCServerAddresses.same(state.connectedUrl, activeServer()?.url)) announceUsed();
    else settled.then((kind) => kind !== 'return' && id === state.activeServerId && announceUsed());
  }
  const checked = r.jellyfin.moved ?? r.profileId; // leitet die Adresse um, hat das Profil dabei womoeglich eine neue Kennung bekommen
  if (seq !== checkSeq || checked !== state.activeServerId) return r; // von einer neueren Pruefung oder einem Profilwechsel ueberholt
  stranded = r.jellyfin.redirected && !r.jellyfin.held ? { via: connectionInUse(), until: performance.now() + STRANDED_MS } : null;
  return { ...r, returned: takeServer(r.jellyfin, { out, quiet, retry }) };
}

/**
 * Der neue Stand von Jellyfin und was daraus folgt. out: bis eben antwortete es nicht. Wahr, wenn es wieder da ist (unter derselben Adresse, unter der anderen
 * oder nach einem Aussetzer, den nur eine Anfrage bemerkte): dann holen die Seiten nach, was ausblieb.
 */
function takeServer(now, { out, quiet = false, retry = false }) {
  const connected = now.state === 'connected';
  if (connected) state.isAdmin = !!now.isAdmin;
  setService('jellyfin', now);
  if (!quiet && now.state === 'unauthorized' && state.loggedIn) document.dispatchEvent(new CustomEvent('session-expired', { detail: { confirmed: true } }));
  if (!connected || !(out || now.switched === 'failover' || owed.has('jellyfin'))) return false;
  tellReturn('jellyfin', retry ? 'others' : 'all');
  return true;
}

// ---------- Anfragen ----------

/** Unter welchem Profil und welcher Adresse die Oberflaeche gerade fragt. */
export const connectionInUse = () => `${state.activeServerId}|${state.connectedUrl}`;

/**
 * Die Pruefung, die alle teilen, denen unter via eine Anfrage misslang. Laeuft schon eine, ist es diese: hat sie das Profil eben zu einer neuen Adresse
 * mitgenommen, weiss es die Oberflaeche erst mit ihrem Ergebnis, und das einer zweiten kaeme womoeglich davor.
 */
const confirm = (via) => (running?.via === via ? running.run : checkServer({ attach: true }));

const failing = new Set(); // Anfragen (key), die zuletzt an der Verbindung scheiterten, obwohl der Dienst da war
const doubted = new Set(); // Dienste, nach denen die App wegen eines solchen Fehlers gerade sieht
/**
 * Eine Anfrage scheiterte an der Verbindung: antwortet der Dienst (wieder), laden die Seiten einmal nach (owed). Nicht, wenn dieselbe Anfrage schon vorher
 * scheiterte: eine Liste, die auf Dauer nicht kommt, luede sonst endlos nach. Ist der Ausfall schon bekannt, sieht der Takt nach; sonst prueft die App jetzt
 * still (wegen derselben Anfrage hoechstens im Abstand des Takts), und die Seite hat ihren Fehler schon.
 * @param {'jellyfin'|'seerr'} service
 * @param {string} [key] welche Anfrage es war
 * @param {number} asked wann sie begann: was vor dem letzten Nachladen begann, hat dieses schon ersetzt
 */
async function missed(service, key, asked) {
  const fresh = asked > caughtUp && !failing.has(key);
  if (fresh) owed.add(service);
  if (service === 'jellyfin' ? serverState() === 'unreachable' : seerrState() !== 'connected') return;
  failing.add(key);
  if (doubted.has(service) || (!fresh && performance.now() - checkedAt[service] < Trouble.PULSE_MS)) return;
  doubted.add(service);
  await (service === 'jellyfin' ? confirm(connectionInUse()) : runSeerrCheck({ quiet: true, attach: true }));
  doubted.delete(service);
}

const carried = new Map(); // Verbindung -> die, unter der es fuer dasselbe Profil weiterging (adoptSwitch)
const STRANDED_MS = 10_000;
let stranded = null; // { via, until }: am Ende dieser Umleitung war eben erst kein Server (die Anmeldeseite eines WLANs); so lange fragt nicht jede Aktion wieder
/**
 * Die Adresse leitete eine Anfrage zu einem anderen Rechner um, und dorthin ging sie nicht mit (src/main/net-fetch.js), oder die App gab die Adresse auf,
 * waehrend die Frage dort noch wartete (MOVED, jellyfin.js whileUsed): kein Server hat sie ausgefuehrt. Wahr, wenn das Profil jetzt unter der anderen verbunden
 * ist; dann geht dieselbe Anfrage noch einmal.
 */
async function carriedOn(e, via) {
  if (!Trouble.isRedirect(e?.status) && e?.code !== 'MOVED') return false;
  if (via === connectionInUse() && !(stranded?.via === via && performance.now() < stranded.until)) await confirm(via);
  return carried.get(via) === connectionInUse();
}

/**
 * Fragt den Server ueber den Hauptprozess (call). Ist er umgezogen, geht dasselbe an der neuen Adresse noch einmal, und wer fragt, merkt nichts. Scheitert es an
 * der Verbindung, sieht die App daneben nach ihr (missed; key: welche Anfrage es ist).
 */
export async function askServer(call, key) {
  const via = connectionInUse();
  const asked = performance.now();
  try {
    const answer = await call();
    failing.delete(key);
    return answer;
  } catch (e) {
    if (await carriedOn(e, via)) return call();
    if (Trouble.isConnectionError(e) && !Trouble.isRedirect(e.status)) missed('jellyfin', key, asked);
    throw e;
  }
}

/**
 * Fragt Seerr ueber den Hauptprozess. Antwortet es nicht, nicht brauchbar (HTTP 500) oder nicht mehr mit dieser Anmeldung, sieht die App daneben nach ihm, auch
 * wenn die Seite den Fehler fuer sich behaelt. failure in der Antwort: es kam nur der gemerkte Stand (Top 10).
 */
export async function askSeerr(call, key) {
  const asked = performance.now();
  try {
    const answer = await call();
    if (answer?.failure) missed('seerr', key, asked);
    else failing.delete(key);
    return answer;
  } catch (e) {
    if (Trouble.isConnectionError(e) || e?.status >= 500 || e?.code === 'SEERR_AUTH') missed('seerr', key, asked);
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
