'use strict';

const { net, session } = require('electron');

/** Wohin eine Adresse umleitet, als Antwort 3xx mit Location. */
const redirectOf = (url, cache, network) =>
  new Promise((resolve, reject) => {
    const req = net.request({ url, redirect: 'manual', cache, session: network });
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
    return redirectOf(url, init.cache, network);
  }
}

const hostOf = (url) => new URL(url).hostname.replace(/^\[|\]$/g, '');
/** Ein Zertifikat und seine Aussteller bis zur Wurzel (PEM). */
const chainOf = (c) => (c ? [c.data, ...chainOf(c.issuerCert)] : []);

/**
 * Abruf bei den eigenen Servern (Jellyfin, Seerr und ihre Bilder). Erlaubt der Nutzer selbst erstellte Zertifikate (Einstellungen > Netzwerk, bei der
 * Anmeldung "Trotzdem verbinden"), laeuft er ueber eine eigene Netz-Sitzung, die sie annimmt. In der gewoehnlichen wirkte der Schalter nach einem gescheiterten
 * Versuch erst nach einem Neustart: Chromium merkt sich das Urteil ueber ein Zertifikat je Sitzung (gemessen: weder eine neue Regel noch geschlossene
 * Verbindungen aendern es). Angenommen wird nur das Zertifikat von Rechnern, die die App selbst anfragt, nicht das eines Ziels, auf das eine Antwort umleitet.
 * `chain(url)` nennt die Kette, mit der Chromium das Zertifikat eines Servers geprueft hat, bis zur Wurzel (PEM); mpv prueft damit denselben Server
 * (certificates.js). Leer bei http und vor der ersten Anfrage.
 * @param {() => boolean} allowSelfSigned
 */
function createServerFetch(allowSelfSigned) {
  const asked = new Set();
  const chains = new Map();
  let noting = false;
  let trusting = null;
  const serverFetch = async (url, init) => {
    asked.add(hostOf(url));
    if (allowSelfSigned()) {
      if (!trusting) {
        trusting = session.fromPartition('own-certificates'); // nur im Arbeitsspeicher
        trusting.setCertificateVerifyProc((req, cb) => cb(asked.has(req.hostname) ? 0 : -3));
      }
      return netFetch(url, init, trusting);
    }
    if (!noting) {
      noting = true;
      session.defaultSession.setCertificateVerifyProc((req, cb) => {
        if (asked.has(req.hostname) && req.verificationResult === 'net::OK') chains.set(req.hostname, chainOf(req.validatedCertificate));
        cb(-3); // es bleibt beim Urteil von Chromium
      });
    }
    return netFetch(url, init);
  };
  serverFetch.chain = (url) => chains.get(hostOf(url)) ?? [];
  return serverFetch;
}

module.exports = { netFetch, createServerFetch };
