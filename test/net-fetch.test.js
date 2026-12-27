'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const Module = require('node:module');

/** Ersatz fuer das Netz von Electron: haelt fest, nach welcher Regel es ueber Zertifikate urteilt und was es mit den Koepfen einer Antwort tut. */
const network = { fetch: async () => new Response('ok'), setCertificateVerifyProc: (rule) => (network.rule = rule), webRequest: { onHeadersReceived: (_filter, answer) => (network.answer = answer) } };
const load = Module._load;
Module._load = (name, ...rest) => (name === 'electron' ? { net: {}, session: { defaultSession: network } } : load(name, ...rest));
const { createServerFetch } = require('../src/main/net-fetch');
Module._load = load;

test('Abruf bei den eigenen Servern: die Kette, mit der Chromium den Server geprueft hat, wird fuer mpv gemerkt', async () => {
  const issued = (...names) => names.reduceRight((issuerCert, data) => ({ data, issuerCert }), undefined);
  /** Chromium hat ein Zertifikat geprueft; liefert, was die App dazu sagt (-3: es bleibt beim Urteil von Chromium). */
  const judged = (hostname, verificationResult, validatedCertificate) => new Promise((ok) => network.rule({ hostname, verificationResult, validatedCertificate }, ok));
  const serverFetch = createServerFetch(() => false);
  await serverFetch('https://film.example/System/Info');

  assert.equal(await judged('film.example', 'net::OK', issued('eigenes', 'Zwischenstelle', 'Wurzel')), -3);
  assert.deepEqual(serverFetch.chain('https://film.example:8920/jellyfin'), ['eigenes', 'Zwischenstelle', 'Wurzel']);
  assert.equal(await judged('film.example', 'net::ERR_CERT_AUTHORITY_INVALID', issued('falsches')), -3);
  assert.equal(serverFetch.chain('https://film.example').length, 3, 'ein abgelehntes Zertifikat zaehlt nicht');
  await judged('video.example', 'net::OK', issued('fremdes'));
  assert.deepEqual(serverFetch.chain('https://video.example'), [], 'und keins von einem Rechner, den die App nicht selbst fragt');
  assert.deepEqual(serverFetch.chain('http://nas:8096'), []);
});

test('Keine Anfrage folgt einer Umleitung von https auf http, jeder anderen schon', async () => {
  await createServerFetch(() => false)('https://film.example/System/Info');
  /** Wohin Chromium nach dieser Antwort noch geht (null: der Aufrufer bekommt sie selbst). */
  const leads = (statusCode, to, url = 'https://film.example/jellyfin/Users/AuthenticateByName', name = 'location') => {
    let given;
    network.answer({ url, statusCode, responseHeaders: { 'set-cookie': ['a=1', 'b=2'], [name]: [to] } }, (r) => (given = r));
    const { responseHeaders = { [name]: [to] } } = given;
    if (given.responseHeaders) assert.deepEqual(responseHeaders['set-cookie'], ['a=1', 'b=2'], 'die uebrigen Koepfe bleiben');
    return responseHeaders[name]?.[0] ?? null;
  };
  for (const status of [301, 302, 303, 307, 308]) {
    assert.equal(leads(status, 'http://film.example/jellyfin/Users/AuthenticateByName'), null, `${status}`);
    assert.equal(leads(status, 'HTTP://192.0.2.7:8096/', undefined, 'Location'), null, `${status}, gross geschrieben`);
    for (const to of ['https://neu.example/', '/jellyfin/', '//neu.example/', 'neu']) assert.equal(leads(status, to), to, `${status} ${to}`);
  }
  assert.equal(leads(201, 'http://film.example/neu'), 'http://film.example/neu', 'keine Umleitung');
  assert.equal(leads(302, 'http://['), 'http://[', 'keine Adresse: darueber urteilt Chromium');
});
