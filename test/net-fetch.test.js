'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const Module = require('node:module');

/** Ersatz fuer das Netz von Electron: haelt fest, nach welcher Regel es ueber Zertifikate urteilt und was es mit den Koepfen einer Antwort tut. */
const network = { fetch: async () => new Response('ok'), setCertificateVerifyProc: (rule) => (network.rule = rule), webRequest: { onHeadersReceived: (_filter, answer) => (network.answer = answer) } };
const load = Module._load;
Module._load = (name, ...rest) => (name === 'electron' ? { net: {}, session: { defaultSession: network } } : load(name, ...rest));
const { createServerFetch, netFetch } = require('../src/main/net-fetch');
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

test('Einer Umleitung folgt eine Anfrage nur zum selben Server (oder demselben Rechner jetzt mit https), eine an fremde Rechner nur nie von https auf http', async () => {
  const serverFetch = createServerFetch(() => false);
  await serverFetch('https://film.example/System/Info');
  await serverFetch('http://nas:8096/System/Info');
  /** Wohin Chromium nach dieser Antwort noch geht (null: der Aufrufer bekommt sie selbst). */
  const leads = (statusCode, to, url = 'https://film.example/jellyfin/Users/AuthenticateByName', name = 'location') => {
    let given;
    network.answer({ url, statusCode, responseHeaders: { 'set-cookie': ['a=1', 'b=2'], [name]: [to] } }, (r) => (given = r));
    const { responseHeaders = { [name]: [to] } } = given;
    if (given.responseHeaders) assert.deepEqual(responseHeaders['set-cookie'], ['a=1', 'b=2'], 'die uebrigen Koepfe bleiben');
    return responseHeaders[name]?.[0] ?? null;
  };
  const NAS = 'http://nas:8096/Users/Me';
  for (const status of [301, 302, 303, 307, 308]) {
    assert.equal(leads(status, 'http://film.example/jellyfin/Users/AuthenticateByName'), null, `${status}`);
    assert.equal(leads(status, 'HTTP://192.0.2.7:8096/', undefined, 'Location'), null, `${status}, gross geschrieben`);
    for (const to of ['https://neu.example/', '//neu.example/', 'https://film.example:8443/', 'https://film.example.neu.example/']) assert.equal(leads(status, to), null, `${status} ${to}`);
    for (const to of ['/jellyfin/', 'neu', 'https://film.example/neu', 'https://FILM.example:443/neu']) assert.equal(leads(status, to), to, `${status} ${to}`);
    for (const to of ['http://neu:8096/', 'http://nas/', 'https://neu/']) assert.equal(leads(status, to, NAS), null, `${status} ${to}`);
    for (const to of ['http://nas:8096/neu', 'https://nas/', 'https://nas:8920/']) assert.equal(leads(status, to, NAS), to, `${status} ${to}`);
    // Updates und Bilder von TMDB: ohne Anmeldung, von einem Rechner, den die App nicht als eigenen Server fragt
    for (const to of ['https://ablage.example/', '/neu']) assert.equal(leads(status, to, 'https://updates.example/latest.json'), to, `${status} ${to}`);
    assert.equal(leads(status, 'http://ablage.example/', 'https://updates.example/latest.json'), null);
    assert.equal(leads(status, 'http://ablage.example/', 'http://updates.example/'), 'http://ablage.example/');
  }
  assert.equal(leads(201, 'http://film.example/neu'), 'http://film.example/neu', 'keine Umleitung');
  assert.equal(leads(302, 'http://['), 'http://[', 'keine Adresse: darueber urteilt Chromium');
});

test('Wer eine Umleitung selbst beurteilt (redirect "manual"), erfaehrt auch das Ziel einer, der sonst nichts folgt', async (t) => {
  const { fetch } = network;
  t.after(() => (network.fetch = fetch));
  await createServerFetch(() => false)('https://film.example/System/Info');
  network.fetch = async (url) => {
    let given;
    network.answer({ url, statusCode: 307, responseHeaders: { Location: ['https://neu.example/x'] } }, (r) => (given = r));
    return new Response(null, { status: 307, headers: Object.entries(given.responseHeaders).map(([k, [v]]) => [k, v]) });
  };
  const judged = await netFetch('https://film.example/x', { redirect: 'manual' }, network);
  assert.deepEqual([judged.status, judged.headers.get('location')], [307, 'https://neu.example/x']);
  const left = await netFetch('https://film.example/x', {}, network);
  assert.deepEqual([left.status, left.headers.get('location')], [307, null]);
});
