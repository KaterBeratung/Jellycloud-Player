'use strict';

// Abrufe bei Jellyfin und Seerr (src/shared/http.js): eine Frist fuer Kopf und Inhalt der Antwort, Abbruch von aussen, Weiterleitungen bei der
// Adresspruefung. Bis 1.2.126 endete die Frist mit den Kopfzeilen: brach die Verbindung danach ab, wartete die App ohne Ende.
const test = require('node:test');
const assert = require('node:assert/strict');
const Http = require('../src/shared/http');
const Trouble = require('../src/shared/connection-trouble');
const AppLanguage = require('../src/shared/app-language');
const { JellyfinClient, probeServer } = require('../src/shared/jellyfin');
const { probeSeerr } = require('../src/shared/seerr');

const never = () => new Promise(() => {});
const jsonHeaders = { 'content-type': 'application/json' };
const answer = (status, body = '', headers = jsonHeaders) => new Response(body || null, { status, headers });
/** Eine Antwort, deren Verbindung nach den Kopfzeilen abbricht. */
const cutOff = () => new Response(new ReadableStream({ start: (c) => c.error(new TypeError('net::ERR_INCOMPLETE_CHUNKED_ENCODING')) }), { status: 200, headers: jsonHeaders });

test('Eine Frist fuer die ganze Antwort: haengt der Inhalt, endet das Warten; auch bei einer Abruffunktion, die das Signal nicht kennt', async () => {
  const hangingBody = { status: 200, ok: true, headers: new Headers(), text: never };
  await assert.rejects(() => Http.fetchText(async () => hangingBody, 'http://x.test', {}, 40), (e) => e.code === 'TIMEOUT');
  await assert.rejects(() => Http.fetchText(never, 'http://x.test', {}, 40), (e) => e.code === 'TIMEOUT');
  // Ein Abbruch von aussen gilt genauso, auch einer vor dem Abruf
  const ctrl = new AbortController();
  const running = Http.fetchText(async () => hangingBody, 'http://x.test', { signal: ctrl.signal }, 5000);
  ctrl.abort();
  await assert.rejects(() => running, (e) => e.code === 'TIMEOUT');
  await assert.rejects(() => Http.fetchText(never, 'http://x.test', { signal: AbortSignal.abort() }, 5000), (e) => e.code === 'TIMEOUT');
});

test('Abbruch mitten in der Antwort: OFFLINE mit dem Fehler des Netzes als Ursache; fuer die Seiten ist es fehlende Verbindung', async () => {
  await assert.rejects(() => Http.fetchText(async () => cutOff(), 'http://x.test'), (e) => e.code === 'OFFLINE' && /ERR_INCOMPLETE/.test(e.cause.message));
  const c = new JellyfinClient({ baseUrl: 'http://x.test', token: 't', userId: 'u', deviceId: 'd', fetch: async () => cutOff() });
  await assert.rejects(() => c.request('GET', '/Users/Me'), (e) => e.message === 'Der Server ist nicht erreichbar' && Trouble.isConnectionError(e));
});

test('Text und Status einer ganzen Antwort; ohne Inhalt leer; was kein JSON ist, ist undefined (null bleibt null)', async () => {
  const r = await Http.fetchText(async () => answer(404, '{"a":1}'), 'http://x.test');
  assert.deepEqual([r.res.status, Http.parseJson(r.text)], [404, { a: 1 }]);
  assert.equal((await Http.fetchText(async () => answer(204), 'http://x.test')).text, '');
  assert.equal(Http.parseJson('null'), null);
  assert.equal(Http.parseJson('<html>'), undefined);
});

test('Eine unlesbare Antwort des Servers gilt nicht als leere, eine Antwort ohne Inhalt schon', async () => {
  let body = '{"Items": [';
  const c = new JellyfinClient({ baseUrl: 'http://x.test', token: 't', userId: 'u', deviceId: 'd', fetch: async () => answer(200, body) });
  await assert.rejects(() => c.request('GET', '/Items'), (e) => e.code === 'NOT_JELLYFIN' && Trouble.isConnectionError(e));
  body = '';
  assert.equal(await c.request('GET', '/Items'), null);
});

/** Ein Netz aus Weiterleitungen { Adresse: Ziel }; jede andere Adresse antwortet mit `body`. */
const redirects = (map, body) => {
  const seen = [];
  const fetch = async (url, init) => {
    seen.push(url);
    assert.equal(init.redirect, 'manual');
    const to = map[url];
    return to ? answer(301, '', { location: to }) : answer(200, body);
  };
  return { fetch, seen };
};
const JELLYFIN = JSON.stringify({ Id: 'srv', ServerName: 'Zuhause' });

test('Adresspruefung folgt Weiterleitungen und merkt sich die Adresse, unter der der Server antwortet', async () => {
  const info = '/System/Info/Public';
  // http auf https: unter der alten Adresse scheiterte jede Anmeldung (aus POST wird nach 301 und 302 ein GET, der Server antwortet 405)
  let net = redirects({ [`http://jf.test${info}`]: `https://jf.test${info}` }, JELLYFIN);
  assert.equal((await probeServer('http://jf.test', net.fetch)).url, 'https://jf.test');
  // Ziel ohne Rechnernamen, mit Pfad, ueber zwei Schritte
  net = redirects({ [`http://alt.test${info}`]: `https://neu.test${info}`, [`https://neu.test${info}`]: `/jellyfin${info}` }, JELLYFIN);
  assert.equal((await probeServer('http://alt.test', net.fetch)).url, 'https://neu.test/jellyfin');
  assert.equal(net.seen.length, 3);
  // Auf eine andere Seite (Anmeldung davor): dort ist kein Jellyfin; gefolgt wird nicht
  net = redirects({ [`https://zu.test${info}`]: 'https://auth.test/login' }, JELLYFIN);
  await assert.rejects(() => probeServer('https://zu.test', net.fetch), (e) => e.code === 'ADDRESS' && /HTTP 301/.test(e.message));
  assert.equal(net.seen.length, 1);
  // Im Kreis: ein Ende
  net = redirects({ [`https://a.test${info}`]: `https://b.test${info}`, [`https://b.test${info}`]: `https://a.test${info}` }, JELLYFIN);
  await assert.rejects(() => probeServer('https://a.test', net.fetch), (e) => e.code === 'ADDRESS');
  assert.equal(net.seen.length, 6);
  // Seerr genauso
  net = redirects({ 'http://seerr.test/api/v1/status': 'https://seerr.test/api/v1/status' }, JSON.stringify({ version: '3.5.1' }));
  assert.deepEqual(await probeSeerr('http://seerr.test', net.fetch), { url: 'https://seerr.test', asked: 'http://seerr.test', version: '3.5.1' });
});

test('Nie von https zurueck auf http: das Kennwort ginge sonst unverschluesselt hinaus; ohne Schema kommt http danach selbst an die Reihe', async () => {
  const info = '/System/Info/Public';
  const status = '/api/v1/status';
  let net = redirects({ [`https://jf.test${info}`]: `http://jf.test${info}` }, JELLYFIN);
  await assert.rejects(() => probeServer('https://jf.test', net.fetch), (e) => e.code === 'ADDRESS' && /HTTP 301/.test(e.message));
  assert.deepEqual(net.seen, [`https://jf.test${info}`]);
  assert.equal((await probeServer('jf.test', net.fetch)).url, 'http://jf.test');
  // Auch ueber einen Umweg
  net = redirects({ [`http://a.test${info}`]: `https://b.test${info}`, [`https://b.test${info}`]: `http://c.test${info}` }, JELLYFIN);
  await assert.rejects(() => probeServer('http://a.test', net.fetch), (e) => e.code === 'ADDRESS');
  assert.ok(!net.seen.includes(`http://c.test${info}`));
  net = redirects({ [`https://seerr.test${status}`]: `http://seerr.test${status}` }, JSON.stringify({ version: '3.5.1' }));
  await assert.rejects(() => probeSeerr('https://seerr.test', net.fetch), (e) => e.status === 301);
  assert.equal((await probeSeerr('seerr.test', net.fetch)).url, 'http://seerr.test');
});

test('Gilt das Zertifikat nicht, sagt es die Adresspruefung (Code CERTIFICATE), auch vor einer abgelaufenen Frist unter http; Jellyfin und Seerr gleich', async () => {
  const chromium = new TypeError('net::ERR_CERT_AUTHORITY_INVALID');
  const node = Object.assign(new TypeError('fetch failed'), { cause: { code: 'DEPTH_ZERO_SELF_SIGNED_CERT' } });
  const late = new TypeError('net::ERR_CONNECTION_TIMED_OUT');
  for (const reason of [chromium, node]) {
    const fetch = async (url) => Promise.reject(url.startsWith('https:') ? reason : late);
    const lines = [];
    await assert.rejects(() => probeServer('jf.test', fetch, { log: (l) => lines.push(l) }), (e) => e.code === 'CERTIFICATE' && /Zertifikat/.test(e.message));
    assert.match(lines[0], /https:\/\/jf\.test – Zertifikat nicht vertrauenswürdig \(Code (ERR_CERT_AUTHORITY_INVALID|DEPTH_ZERO_SELF_SIGNED_CERT)\)/);
    await assert.rejects(() => probeSeerr('seerr.test', fetch), (e) => e.code === 'CERTIFICATE' && /Zertifikat/.test(e.message));
  }
  // Antwortet http, gilt das; und andere Fehler der sicheren Verbindung sind keine des Zertifikats
  const plain = async (url) => (url.startsWith('https:') ? Promise.reject(chromium) : answer(200, JELLYFIN));
  assert.equal((await probeServer('jf.test', plain)).url, 'http://jf.test');
  await assert.rejects(() => probeServer('https://jf.test', async () => Promise.reject(new TypeError('net::ERR_SSL_PROTOCOL_ERROR'))), (e) => e.code === 'OFFLINE');
  // Bei einem gewoehnlichen Abruf bleibt es fehlende Verbindung (die Seiten zeigen ihren gemeinsamen Satz)
  const c = new JellyfinClient({ baseUrl: 'https://jf.test', token: 't', userId: 'u', deviceId: 'd', fetch: async () => Promise.reject(chromium) });
  await assert.rejects(() => c.request('GET', '/Users/Me'), (e) => e.code === 'OFFLINE' && Trouble.isConnectionError(e));
});

test('Zu einem Stand ohne Genaueres: die Meldung nennt ihn in der Sprache der App', () => {
  assert.equal(Http.statusMessage(502), 'Der Server antwortet mit HTTP 502');
  assert.equal(Http.statusMessage(307), 'Die Adresse leitet zu einem anderen Server um'); // keine Anfrage folgte ihr
  AppLanguage.set('en');
  try {
    assert.equal(Http.statusMessage(502), 'The server responded with HTTP 502');
  } finally {
    AppLanguage.set('de');
  }
});

test('Im Browser bleibt das Ziel einer Weiterleitung verborgen: er folgt selbst, es bleibt bei der eingegebenen Adresse', async () => {
  const fetch = async (_url, init) => (init.redirect === 'manual' ? { status: 0, ok: false, type: 'opaqueredirect', headers: new Headers(), text: async () => '' } : answer(200, JELLYFIN));
  assert.equal((await probeServer('http://jf.test', fetch)).url, 'http://jf.test');
});

test('Meldungen in der Sprache der App: alles ausser Deutsch ist Englisch', async () => {
  const failing = async () => Promise.reject(Object.assign(new TypeError('fetch failed'), { cause: { code: 'ECONNREFUSED' } }));
  const lines = [];
  const message = () => probeServer('http://jf.test', failing, { log: (l) => lines.push(l) }).then(() => '', (e) => e.message);
  assert.equal(await message(), 'Server nicht erreichbar: Verbindung abgelehnt');
  try {
    for (const locale of ['en-GB', 'fr']) {
      AppLanguage.set(locale);
      assert.equal(await message(), 'Can’t reach the server: connection refused');
    }
    assert.equal(await probeServer('http://jf.test', async () => answer(200, '{}')).catch((e) => e.message), 'This isn’t a Jellyfin server');
  } finally {
    AppLanguage.set('de-AT');
  }
  assert.equal(AppLanguage.code, 'de');
  assert.ok(lines.every((l) => l.includes('Verbindung abgelehnt')), 'das Protokoll bleibt deutsch');
});
