'use strict';

const { net, session } = require('electron');

/** Wohin eine Adresse umleitet, als Antwort 3xx mit Location. */
const redirectOf = (url, network) =>
  new Promise((resolve, reject) => {
    const req = net.request({ url, redirect: 'manual', session: network });
    req.on('redirect', (status, _method, location) => {
      resolve(new Response(null, { status, headers: { location } }));
      req.abort();
    });
    req.on('response', () => {
      reject(new Error('keine Weiterleitung mehr'));
      req.abort();
    });
    req.on('error', reject);
    req.end();
  });

/**
 * Abruf ueber das Netz von Chromium (Proxy, Zertifikate und Zwischenspeicher wie im Browser). Mit redirect "manual" bricht net.fetch an einer Weiterleitung
 * ab ("Redirect was cancelled", gemessen mit Electron 45), statt sie zu liefern; hier kommt sie an wie bei jedem fetch (src/shared/http.js locate).
 */
async function netFetch(url, init, network = session.defaultSession) {
  try {
    return await network.fetch(url, init);
  } catch (e) {
    if (init?.redirect !== 'manual' || !/redirect was cancelled/i.test(e?.message ?? '')) throw e;
    return redirectOf(url, network);
  }
}

const hostOf = (url) => new URL(url).hostname.replace(/^\[|\]$/g, '');

/**
 * Abruf bei den eigenen Servern (Jellyfin, Seerr und ihre Bilder). Erlaubt der Nutzer selbst erstellte Zertifikate (Einstellungen > Netzwerk, bei der
 * Anmeldung "Trotzdem verbinden"), laeuft er ueber eine eigene Netz-Sitzung, die sie annimmt. In der gewoehnlichen wirkte der Schalter nach einem gescheiterten
 * Versuch erst nach einem Neustart: Chromium merkt sich das Urteil ueber ein Zertifikat je Sitzung (gemessen: weder eine neue Regel noch geschlossene
 * Verbindungen aendern es). Angenommen wird nur das Zertifikat von Rechnern, die die App selbst anfragt, nicht das eines Ziels, auf das eine Antwort umleitet.
 * @param {() => boolean} allowSelfSigned
 */
function createServerFetch(allowSelfSigned) {
  const asked = new Set();
  let trusting = null;
  return async (url, init) => {
    if (!allowSelfSigned()) return netFetch(url, init);
    if (!trusting) {
      trusting = session.fromPartition('own-certificates'); // nur im Arbeitsspeicher
      trusting.setCertificateVerifyProc((req, cb) => cb(asked.has(req.hostname) ? 0 : -3));
    }
    asked.add(hostOf(url));
    return netFetch(url, init, trusting);
  };
}

module.exports = { netFetch, createServerFetch };
