/**
 * Uebertragen auf Chromecast: der Stand aus dem Hauptprozess (gcast:state, Plan-Chromecast.md 5) und der Weg fuer Befehle. Ohne Oberflaeche, damit auch
 * Trailer, "Laeuft gerade" und der Start der Wiedergabe ihn lesen koennen; Zeichen, Liste und Karte stehen in google-cast.js. In der Web-Fassung gibt es
 * den Kanal nicht: dort bleibt es bei "getrennt".
 */
const OFF = Object.freeze({
  phase: 'off', device: null, waiting: false, mine: true, session: null, canSeek: false, hasNext: false,
  tracks: null, volume: null, searching: false, noNetwork: false, devices: [], ask: null, error: null
});

export const cast = { ...OFF };
const listeners = new Set();

/** Bei jeder Aenderung aufgerufen; liefert die Abmeldung. */
export function subscribeCast(cb) {
  listeners.add(cb);
  return () => listeners.delete(cb);
}

/** Steht eine Verbindung zu einem Geraet (auch, wenn sie gerade kurz weg ist)? Beim Wechsel zu einem anderen haelt die zum bisherigen, bis das neue bereit ist. */
export const casting = () => cast.phase !== 'off' && (cast.phase !== 'connecting' || !!cast.session);
/** Laeuft oder laedt dort ein Titel? Dann steht unten die Kapsel der Uebertragung. Welcher es wird, weiss sie beim Laden erst, wenn der Server ihn genannt hat. */
export const castPlaying = () => casting() && !!cast.session && (cast.phase === 'loading' || !!cast.session.nowPlaying);
/** Geht "Abspielen" auf das Geraet (jc.play entscheidet es im Hauptprozess ebenso)? */
export const castTakes = (req) => cast.phase !== 'off' && !req?.here;

function take(next) {
  const before = casting();
  Object.assign(cast, OFF, next);
  document.documentElement.classList.toggle('casting', casting()); // beendet einen Trailer (trailer.js)
  for (const cb of [...listeners]) cb();
  // Das Ziel ist ein anderes: das Schild "Direktwiedergabe" der offenen Seite gilt nur fuer dieses Geraet (views/detail.js)
  if (before !== casting()) document.dispatchEvent(new CustomEvent('tracks-changed'));
}

const running = new Set(); // Befehle, auf deren Antwort noch gewartet wird
/** Diese Befehle duerfen sich ueberholen: zweimal kurz hintereinander springen ist gewollt, ein Regler schickt mehrere Werte, die Liste geht zu und wieder auf. */
const REPEATABLE = new Set(['skip', 'seek', 'volume', 'search']);

/**
 * Schickt einen Befehl und liefert die Antwort. Derselbe ein zweites Mal (Doppelklick) zaehlt nicht, solange der erste laeuft (dann undefined). Was scheitert,
 * meldet der Zustand (cast.error).
 */
export async function castCommand(cmd) {
  const key = `${cmd.type} ${cmd.id ?? ''}`; // ein anderes Geraet waehlen geht, waehrend das erste noch verbindet
  if (running.has(key)) return undefined;
  if (!REPEATABLE.has(cmd.type)) running.add(key);
  try {
    return await window.jc.gcastCommand(cmd);
  } finally {
    running.delete(key);
  }
}
/** Ein Befehl, dessen Antwort niemanden interessiert. */
export const tellCast = (cmd) => castCommand(cmd).catch(() => {});

if (window.jc?.gcastState) {
  let pushed = false; // eine Meldung ist neuer als die Antwort auf die erste Frage
  window.jc.onGcastState((s) => {
    pushed = true;
    take(s);
  });
  window.jc.gcastState().then((s) => pushed || take(s), () => {});
}
