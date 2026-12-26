// Fehlt die Verbindung, sagen alle Seiten dasselbe (Apple 121.5, `AppModel.pageError`; Regeln: src/shared/connection-trouble.js). Die Seiten geben den Satz
// aus `pageError` an pageStatus (ui.js), der Titel und Symbol danach setzt; der technische Grund steht im Verbindungsprotokoll (src/main/connection-log.js).
// Windows nennt wie der Mac nie "kein Netz", sondern "keine Antwort": ob es fehlt, meldet das Fenster nicht verlaesslich (navigator.onLine sagt nur, ob ein
// Adapter verbunden ist).
import { h } from './dom.js';
import { t } from './i18n.js';
import { state, updateSettings } from './state.js';

const Trouble = window.JCConnectionTrouble;
/** Zuletzt geschriebene Zeilen: dieselbe hoechstens einmal je Minute (sonst eine Zeile je Seite und je Versuch ohne Server). */
const noted = new Map();
const NOTE_GAP_MS = 60_000;

function note(line) {
  const now = Date.now();
  const last = noted.get(line);
  if (last !== undefined && now - last < NOTE_GAP_MS) return;
  noted.set(line, now);
  if (noted.size > 64) for (const [k, at] of noted) if (now - at >= NOTE_GAP_MS) noted.delete(k);
  window.jc?.noteConnection?.(line);
}

/** Der Satz, den eine Seite zu einem Fehler zeigt: fehlt die Verbindung, der gemeinsame (Grund ins Protokoll), sonst die Meldung des Fehlers. */
export function pageError(e, page) {
  const detail = String(e?.message ?? e ?? '').trim();
  if (!Trouble.isConnectionError(e)) return detail || t('trouble.unexpected');
  return connectionMessage(detail, page, e);
}

/** Wie pageError fuer einen schon erkannten Ausfall (Seerr nicht erreichbar, der Start der App). e: der Fehler, wenn es ihn noch gibt. */
export function connectionMessage(detail, page, e = null) {
  const situation = Trouble.situation(e);
  note(`Keine Verbindung (${situation === 'otherServer' ? 'anderer Server' : 'keine Antwort'}): ${page}: ${String(detail ?? '').replace(/\s+/g, ' ')}`);
  return t(Trouble.LOOK[situation].text);
}

/**
 * Was Seerr zu einer Aktion meldet, mit "Seerr:" davor. Nennt die Meldung Seerr schon selbst, ohne (bis 1.2.127 "Seerr: Seerr ist nicht erreichbar"); ebenso der
 * eigene Satz zum Kontingent.
 */
export function seerrMessage(e) {
  const msg = String(e?.message ?? '').trim() || t('trouble.unexpected');
  return e?.code === 'SEERR_QUOTA' || /\bSeerr\b/.test(msg) ? msg : t('seerr.error', { msg });
}

/** Titel und Symbol zu einem Satz, den eine Seite zeigt; null fuer jeden anderen Text. */
export function lookOf(message) {
  const k = Trouble.fromMessage(message, t);
  return k ? { title: t(Trouble.LOOK[k].title), symbol: Trouble.LOOK[k].symbol, situation: k } : null;
}

/**
 * Was unter einem Adressfeld steht, wenn das Verbinden scheiterte (Anmeldung, Seerr, Adressen eines Profils): die Meldung. Gilt nur das Zertifikat des
 * Servers nicht, steht dabei, was das heisst, und "Trotzdem verbinden" erlaubt selbst erstellte Zertifikate (Einstellungen > Netzwerk) und versucht es noch
 * einmal. Bis 1.2.126 liess sich das erst nach einer Anmeldung einschalten: ein Server nur mit eigenem Zertifikat war so nie zu erreichen.
 */
export function connectProblem(e, message, retry) {
  if (e.code !== 'CERTIFICATE' || state.platform !== 'desktop' || state.settings?.player?.allowSelfSigned) return [message];
  const anyway = async () => {
    await updateSettings({ player: { allowSelfSigned: true } });
    retry();
  };
  return [h('span', null, t('trouble.certificate')), h('button', { class: 'btn glass', type: 'button', 'data-action': 'trust', onclick: anyway }, h('span', null, t('trouble.connectAnyway')))];
}

/**
 * Eine Aktion erreichte den Server nicht (Favorit, Gesehen, Titel oeffnen; Apple `noteNotDone`, 121.5 W6): `what` sagt, was nicht geschah („Der Favorit
 * wurde nicht gespeichert.“), dahinter kurz der Grund: fehlt die Verbindung, die Lage, sonst die eigene Meldung des Fehlers (erster Satz, sonst
 * „Unerwarteter Fehler“). Der volle Grund steht im Protokoll, wenn der kurze ihn nicht schon sagt. Liefert { text, symbol } (ui.js `toastNotDone`).
 */
export function notDone(what, e) {
  const look = !e || Trouble.isConnectionError(e) ? Trouble.LOOK[Trouble.situation(e)] : null;
  const detail = String(e?.message ?? '').trim();
  const reason = look ? t(look.notice) : (Trouble.brief(detail) ?? t('trouble.unexpected'));
  if (detail && detail !== reason) note(`${what} ${detail.replace(/\s+/g, ' ')}`);
  return { text: `${what} ${/[.!?]$/.test(reason) ? reason : `${reason}.`}`, symbol: look?.symbol ?? 'warning' };
}

/** Kurz und sachlich nach einem vergeblichen "Erneut versuchen" ({ text, symbol }); wurde gekuerzt, steht der volle Text im Protokoll. */
export function retryNotice(message) {
  const n = Trouble.retryNotice(message, t);
  if (n.shortened || n.text === t('trouble.unexpected')) note(`Erneut versuchen gescheitert: ${String(message ?? '').replace(/\s+/g, ' ')}`);
  return { text: n.text, symbol: n.symbol };
}
