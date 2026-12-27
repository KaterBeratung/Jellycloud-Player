/* Gemeinsames Modul: Abrufe bei Jellyfin und Seerr (jellyfin.js, seerr.js), jeder mit EINER Frist fuer die ganze Antwort.
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCHttp). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(require('./app-language'));
  else root.JCHttp = factory(root.JCAppLanguage);
})(typeof self !== 'undefined' ? self : this, function (AppLanguage) {
  'use strict';

  /** So vielen Weiterleitungen folgt `locate` hoechstens. */
  const MAX_HOPS = 5;

  /**
   * Ruft eine Adresse ab und liest die Antwort als Text; die Frist gilt fuer beides (bis 1.2.126 endete sie mit den Kopfzeilen: brach die Verbindung danach
   * ab, wartete die App ohne Ende oder zeigte die rohe Meldung des Netzes). Nach timeoutMs oder durch init.signal wird abgebrochen, und das Warten endet
   * auch, wenn die Abruffunktion das Signal nicht kennt (die native HTTP-Schicht der Android-Huelle, mobile/host-capacitor.js).
   * Kommt keine ganze Antwort an, ein Fehler mit code TIMEOUT oder OFFLINE (connection-trouble.js) und dem Fehler des Netzes als cause.
   * @returns {Promise<{res: Response, text: string}>}
   */
  async function fetchText(fetchImpl, url, init = {}, timeoutMs = 20000) {
    const ctrl = new AbortController();
    const outer = init.signal;
    let stop;
    const stopped = new Promise((_, reject) => {
      stop = () => {
        ctrl.abort();
        reject(Object.assign(new Error('abgebrochen'), { name: 'AbortError' }));
      };
    });
    const timer = setTimeout(stop, timeoutMs);
    outer?.addEventListener('abort', stop, { once: true });
    if (outer?.aborted) stop();
    const answer = async () => {
      const res = await fetchImpl(url, { ...init, signal: ctrl.signal });
      return { res, text: res.status === 204 ? '' : await res.text() };
    };
    try {
      return await Promise.race([answer(), stopped]);
    } catch (e) {
      const late = e?.name === 'AbortError' || e?.name === 'TimeoutError';
      throw Object.assign(new Error(late ? 'Frist abgelaufen' : 'keine Verbindung'), { code: late ? 'TIMEOUT' : 'OFFLINE', cause: e });
    } finally {
      clearTimeout(timer);
      outer?.removeEventListener('abort', stop);
    }
  }

  /** Eine Antwort als JSON; undefined, wenn sie keins ist. */
  function parseJson(text) {
    try {
      return JSON.parse(text);
    } catch {
      return undefined;
    }
  }

  /** Meldung zu einem Stand der Antwort, zu dem es nichts Genaueres zu sagen gibt; 3xx: eine Umleitung, der keine Anfrage folgte (src/main/net-fetch.js). */
  const statusMessage = (status) =>
    status >= 300 && status < 400
      ? AppLanguage.text('Die Adresse leitet zu einem anderen Server um', 'The address redirects to a different server')
      : AppLanguage.text(`Der Server antwortet mit HTTP ${status}`, `The server responded with HTTP ${status}`);

  /**
   * Ein Server antwortet, sein Zertifikat gilt aber nicht (selbst erstellt, abgelaufen, fuer einen anderen Namen): Chromium meldet "ERR_CERT_…", Node etwa
   * "DEPTH_ZERO_SELF_SIGNED_CERT".
   */
  const untrusted = (e) => /\bERR_CERT_|\bCERT_|SELF_SIGNED|\bUNABLE_TO_(GET|VERIFY)/.test(`${e?.cause?.code ?? e?.code ?? ''} ${e?.message ?? ''}`);

  /**
   * Fragt base + path ab (Adresspruefung) und folgt Weiterleitungen selbst: url ist die Adresse, unter der der Dienst wirklich antwortet. Leitete eine
   * http-Adresse auf https um, blieb bis 1.2.126 die alte gemerkt, und jede Anmeldung dort scheiterte ("HTTP 405": nach 301 und 302 wird aus POST ein GET).
   * Fuehrt eine Weiterleitung nicht wieder zu path (etwa auf eine Anmeldeseite) oder von https zurueck auf http (das Kennwort ginge dann unverschluesselt
   * hinaus), gilt ihre Antwort als die des Dienstes (3xx, also kein Treffer).
   * Gefragt wird am Zwischenspeicher vorbei: eine Weiterleitung mit 301 merkt sich Chromium fuer immer, auch wenn der Server sie laengst aufgehoben hat.
   * Gilt das Zertifikat nicht, hat der Fehler den Code CERTIFICATE: dort antwortet ein Server, und ob es der eigene ist, weiss nur der Nutzer.
   * @returns {Promise<{url: string, res: Response, text: string}>}
   */
  async function locate(fetchImpl, base, path, init, timeoutMs) {
    const ask = (url, more) =>
      fetchText(fetchImpl, url + path, { cache: 'no-store', ...init, ...more }, timeoutMs).catch((e) => {
        throw untrusted(e.cause) ? Object.assign(e, { code: 'CERTIFICATE' }) : e;
      });
    let url = base;
    for (let hop = 0; ; hop++) {
      const answer = await ask(url, { redirect: 'manual' });
      // Ein Browser verraet das Ziel nicht und folgt nur selbst: dort bleibt es bei der eingegebenen Adresse
      if (answer.res.type === 'opaqueredirect') return { url, ...(await ask(url)) };
      const to = answer.res.status >= 300 && answer.res.status < 400 ? answer.res.headers.get('location') : null;
      const target = to ? new URL(to, url + path) : null;
      const unsafe = url.startsWith('https:') && target?.protocol !== 'https:';
      if (!target?.pathname.endsWith(path) || unsafe || hop >= MAX_HOPS) return { url, ...answer };
      url = `${target.origin}${target.pathname.slice(0, -path.length)}`;
    }
  }

  return { fetchText, parseJson, statusMessage, untrusted, locate };
});
