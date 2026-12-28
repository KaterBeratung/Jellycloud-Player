/* Gemeinsames Modul: fehlt die Verbindung, sagen alle Seiten dasselbe (Apple 121.5, App/ConnectionTrouble.swift; Wunsch des Nutzers vom 8.12.2026:
   „bei anfragen steht bei der fehlermeldung auch was anderes das vereinheitlichen“, „seerr soll die gleiche meldung haben“). Eine Stelle fuer die Lage (kein
   Netz, keine Antwort, ein anderer Server), den Satz einer Seite, Titel und Symbol des Hinweises und die kurze Rueckmeldung nach einem vergeblichen „Erneut
   versuchen“.
   Die Texte selbst stehen in der Oberflaeche (Windows: i18n.js `trouble.*`); hier stehen ihre Schluessel und die Regeln.
   - Verbindungsfehler: kein Netz, keine Antwort, Frist, ein Zwischenrechner ohne Server dahinter (502, 503, 504 und 520 bis 530 von Cloudflare) und die
     Anmeldeseite eines Netzes (Antwort auf /Users/Me ohne Kennung, Apple 121.1). Eine Umleitung zaehlt mit: zu einem anderen Rechner folgt ihr angemeldet
     keine Anfrage (src/main/net-fetch.js). Jede andere Antwort des Servers (500, 404) ist keiner, ebenso 401.
   - Lehnt unter der Adresse ein anderer Jellyfin die Anmeldung ab (dieselbe Adresse in einem fremden Netz), gilt sie weiter: ein Verbindungsfehler mit
     eigenem Satz. Er nennt auch den anderen Grund, einen neu eingerichteten Server: dort hilft kein neuer Versuch, nur eine neue Anmeldung.
   - Solange ein Dienst nicht antwortet, sieht die App von selbst nach ihm: ein Takt fuer alle Seiten (pulseAsks; der Zeitgeber steht in connection.js).
   - Windows zeigt wie der Mac immer „keine Antwort“: ob das Netz fehlt, sagt erst das Betriebssystem (Android: core/ConnectionTrouble.kt).
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCConnectionTrouble). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCConnectionTrouble = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  /** Hoechstlaenge eines Grunds in der Rueckmeldung (eine Zeile in der Kapsel). */
  const BRIEF_LIMIT = 60;

  /** Ein Zwischenrechner (Reverse Proxy, Tunnel) meldet, dass der Server dahinter nicht antwortet. */
  const isGatewayStatus = (status) => [502, 503, 504].includes(status) || (status >= 520 && status <= 530);

  /** Die Antwort leitet um, und niemand folgte ihr. */
  const isRedirect = (status) => status >= 300 && status < 400;

  /** Fehlercodes, die sagen, dass der Server gar nicht erreicht wurde (src/shared/jellyfin.js, seerr.js, backend.js). */
  const NETWORK_CODES = new Set(['OFFLINE', 'TIMEOUT', 'NOT_JELLYFIN', 'OTHER_SERVER', 'MOVED']);

  /**
   * Sagt der Fehler, dass die Verbindung fehlt? Falsch fuer jede Antwort des Servers (auch 500, 404) und fuer die abgelaufene Anmeldung (401, 403).
   * Ein Fehler ohne Status und ohne Code (etwa ein Fehler im Programm) ist keiner.
   */
  function isConnectionError(e) {
    if (!e) return false;
    const status = Number(e.status) || 0;
    if (status) return isGatewayStatus(status) || isRedirect(status);
    return NETWORK_CODES.has(e.code);
  }

  /** Die Lage zu einem Verbindungsfehler: kein Netz (`noNetwork`), ein anderer Server (`otherServer`), sonst keine Antwort (`noAnswer`). */
  const situation = (e, networkMissing = false) => (networkMissing ? 'noNetwork' : e?.code === 'OTHER_SERVER' ? 'otherServer' : 'noAnswer');

  /** Schluessel der Texte und das Symbol je Lage (Titel, Satz der Seite, kurze Rueckmeldung). */
  const LOOK = {
    noNetwork: { title: 'trouble.noNetwork.title', text: 'trouble.noNetwork.text', notice: 'trouble.noNetwork.notice', symbol: 'wifi-off' },
    noAnswer: { title: 'trouble.noAnswer.title', text: 'trouble.noAnswer.text', notice: 'trouble.noAnswer.notice', symbol: 'cloud-off' },
    otherServer: { title: 'trouble.otherServer.title', text: 'trouble.otherServer.text', notice: 'trouble.otherServer.notice', symbol: 'cloud-off' }
  };

  /**
   * Die Lage zu einem Satz, den eine Seite zeigt (t: die Uebersetzung); null fuer jeden anderen Text. So setzt der Hinweis Titel und Symbol, ohne dass
   * jede Seite beides weitergeben muss.
   */
  function fromMessage(message, t) {
    for (const k of Object.keys(LOOK)) if (message && message === t(LOOK[k].text)) return k;
    return null;
  }

  /** Der erste Satz einer Meldung, wenn er kurz genug ist; sonst null (die Rueckmeldung sagt dann „Unerwarteter Fehler“). */
  function brief(text) {
    const trimmed = String(text ?? '').trim();
    const cut = trimmed.indexOf('. ');
    const first = cut >= 0 ? trimmed.slice(0, cut) : trimmed;
    if (!first || first.length > BRIEF_LIMIT || first.includes('\n')) return null;
    return first;
  }

  /**
   * Kurz und sachlich nach einem vergeblichen „Erneut versuchen“: zum gemeinsamen Satz die Lage („Server antwortet nicht“), zu jedem anderen Fehler
   * (etwa HTTP 500) dessen eigene Meldung, gekuerzt auf ihren ersten Satz, sonst „Unerwarteter Fehler“. Liefert { text, symbol, shortened }.
   */
  function retryNotice(message, t) {
    const k = fromMessage(message, t);
    if (k) return { text: t(LOOK[k].notice), symbol: LOOK[k].symbol, shortened: false };
    const first = brief(message);
    return { text: first ?? t('trouble.unexpected'), symbol: 'warning', shortened: first !== String(message ?? '').trim() };
  }

  /** So lange nach dem Ende einer Pruefung fragt der Takt einen Dienst noch einmal, der nicht antwortete. */
  const PULSE_MS = 10 * 1000;

  /** Seerr antwortet nicht, oder nicht brauchbar (HTTP 500): die Seiten sagen beides gleich. */
  const seerrIsOut = (state) => state === 'unreachable' || state === 'failed';

  /**
   * Welche Dienste der Takt fragt: nur, wer nicht antwortet, und nur, solange jemand angemeldet und die App zu sehen ist. Eine abgelehnte Anmeldung ist kein
   * Ausfall. Unter dem Player ruht er (sein Ende sieht ohnehin nach), und nie laeuft er neben einer anderen Pruefung.
   * @param {{visible: boolean, loggedIn: boolean, playing: boolean, checking: boolean, jellyfin: string, seerr: string}} now jellyfin, seerr: der Stand der Dienste
   * @returns {('jellyfin'|'seerr')[]} keiner: der Takt ruht
   */
  function pulseAsks({ visible, loggedIn, playing, checking, jellyfin, seerr }) {
    if (!visible || !loggedIn || playing || checking) return [];
    return [...(jellyfin === 'unreachable' ? ['jellyfin'] : []), ...(seerrIsOut(seerr) ? ['seerr'] : [])];
  }

  return { BRIEF_LIMIT, isGatewayStatus, isRedirect, isConnectionError, situation, LOOK, fromMessage, brief, retryNotice, PULSE_MS, seerrIsOut, pulseAsks };
});
