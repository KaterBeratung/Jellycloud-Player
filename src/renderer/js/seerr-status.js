import { t } from './i18n.js';
import { state } from './state.js';
import { pageStatus, toast } from './ui.js';
import { navigate } from './router.js';
import { runSeerrCheck, seerrState } from './connection.js';
import { connectionMessage } from './trouble.js';

/**
 * Was eine Seite zeigt, die ohne Seerr nichts zu zeigen hat (Anfragen, gemeldete Probleme, Entdecken): nicht eingerichtet, nicht erreichbar, Anmeldung
 * abgelaufen oder noch in der Pruefung. null, sobald Seerr verbunden ist. page: Name der Seite im Protokoll; symbol, text: ohne eingerichtetes Seerr;
 * inline: neben dem, was die Seite schon zeigt (am Ende einer Liste, unter einem Kopf).
 */
export function seerrStatus(page, { symbol = 'tray', text = t('req.noSeerrText'), inline = false } = {}) {
  // Seerr antwortet nicht oder die Pruefung scheiterte: derselbe Satz wie jede Seite ohne Verbindung (Apple 121.5, Entscheidung 2 vom 8.12.2026)
  const trouble = () => connectionMessage(state.connection?.seerr?.detail ?? '', page);
  const silent = (s) => s === 'unreachable' || s === 'failed';
  const s = seerrState();
  if (s === 'connected') return null;
  if (s === 'none') return pageStatus({ kind: 'action', symbol, inline, title: t('req.noSeerrTitle'), text, action: { label: t('req.connect'), href: '#/settings/seerr' } });
  if (s === 'unauthorized') return pageStatus({ kind: 'action', symbol: 'key-off', inline, title: t('req.expiredTitle'), text: t('req.expiredText'), action: { label: t('req.signInAgain'), href: '#/settings/seerr' } });
  // "Erneut versuchen" sagt selbst, was die Seite danach zeigt (Apple `seerrRetryFailure`): ihren Satz, solange Seerr nicht antwortet
  if (silent(s)) return pageStatus({ kind: 'failed', text: trouble(), inline, retry: async () => (silent((await runSeerrCheck())?.state) ? trouble() : null) });
  return pageStatus({ kind: 'loading', inline, title: t('req.checking') });
}

/**
 * Eine Abfrage bei Seerr scheiterte: still nachsehen, wie es um die Verbindung steht. true, wenn die Anmeldung abgelaufen ist; dann sagt es die Seite schon
 * (Ereignis "connection-state"), und der Fehler selbst entfaellt. Fuehrt die Adresse zu einem anderen Rechner, kann es ebenso sein. Jeder andere Fehler gilt
 * sofort, nachgesehen wird daneben.
 */
export async function seerrExpired(e) {
  const check = runSeerrCheck({ quiet: true });
  if (e.code !== 'SEERR_AUTH' && !window.JCConnectionTrouble.isRedirect(e.status)) return false;
  await check;
  return seerrState() === 'unauthorized';
}

/** Die Anmeldung bei Seerr ist abgelaufen, und die Seite sagt es nicht selbst: ein Hinweis, der zu den Einstellungen fuehrt. */
export const sayExpired = () => toast(t('seerr.signedOut'), { type: 'error', action: { label: t('req.signInAgain'), run: () => navigate('/settings/seerr') } });
