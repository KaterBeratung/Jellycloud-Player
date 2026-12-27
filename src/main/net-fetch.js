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

/** Unter diesem Namen steht statt unter Location, wohin eine Umleitung fuehrt, der keine Anfrage folgt (staysHome). */
const BARRED = 'x-jellycloud-location';

/**
 * Abruf ueber das Netz von Chromium (Proxy, Zertifikate und Zwischenspeicher wie im Browser). Mit redirect "manual" bricht net.fetch an einer Weiterleitung
 * ab ("Redirect was cancelled", gemessen mit Electron 45), statt sie zu liefern; hier kommt sie an wie bei jedem fetch (src/shared/http.js locate), auch eine,
 * der sonst nichts folgt.
 */
async function netFetch(url, init, network = session.defaultSession) {
  try {
    const res = await network.fetch(url, init);
    const away = init?.redirect === 'manual' && res.headers.get(BARRED);
    return away ? new Response(null, { status: res.status, headers: { location: away } }) : res;
  } catch (e) {
    if (init?.redirect !== 'manual' || !/redirect was cancelled/i.test(e?.message ?? '')) throw e;
    return redirectOf(url, init.cache, network);
  }
}

const hostOf = (url) => new URL(url).hostname.replace(/^\[|\]$/g, '');

/**
 * Chromium schickt das Token im Kopf an jedes Ziel einer Umleitung mit, bei 307 und 308 auch das Kennwort der Anmeldung (gemessen mit Electron 45). Darum folgt
 * keine Anfrage einer Umleitung von https auf http und keine an die eigenen Server (asked) einer zu einem anderen: gleiches Schema, gleicher Rechner und
 * gleicher Port, oder derselbe Rechner jetzt mit https. Ohne Location ist die Antwort keine Umleitung mehr, und wer gefragt hat, bekommt sie selbst (3xx).
 */
function staysHome(network, asked) {
  const follows = (from, to) => {
    if (to.origin === from.origin) return true;
    const secures = from.protocol === 'http:' && to.protocol === 'https:';
    return asked.has(hostOf(from)) ? secures && to.hostname === from.hostname : secures || to.protocol === from.protocol;
  };
  network.webRequest.onHeadersReceived({ urls: ['http://*/*', 'https://*/*'] }, ({ url, statusCode, responseHeaders }, cb) => {
    if (statusCode < 300 || statusCode >= 400) return cb({});
    const barred = (name, [to]) => name.toLowerCase() === 'location' && URL.canParse(to, url) && !follows(new URL(url), new URL(to, url));
    cb({ responseHeaders: Object.fromEntries(Object.entries(responseHeaders ?? {}).map(([name, values]) => [barred(name, values) ? BARRED : name, values])) });
  });
}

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
        staysHome(trusting, asked);
      }
      return netFetch(url, init, trusting);
    }
    if (!noting) {
      noting = true;
      staysHome(session.defaultSession, asked);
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
