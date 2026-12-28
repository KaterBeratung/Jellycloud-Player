// Fehlt die Verbindung, sagen alle Seiten dasselbe (Apple 121.5 und 121.1, ConnectionTroubleTests der Apple-App): src/shared/connection-trouble.js
const test = require('node:test');
const assert = require('node:assert/strict');
const Trouble = require('../src/shared/connection-trouble');

const TEXTS = {
  'trouble.noAnswer.title': 'Über den Wolken ist gerade niemand',
  'trouble.noAnswer.text': 'Dein Server antwortet nicht. Prüf deine Verbindung oder versuch es gleich noch einmal.',
  'trouble.noAnswer.notice': 'Server antwortet nicht',
  'trouble.noNetwork.title': 'Keine Verbindung',
  'trouble.noNetwork.text': 'Du bist gerade offline. Prüf deine Verbindung und versuch es noch einmal.',
  'trouble.noNetwork.notice': 'Keine Verbindung',
  'trouble.otherServer.title': 'Hier antwortet ein anderer Server',
  'trouble.otherServer.text': 'Vermutlich bist du in einem fremden Netz. Versuch es in deinem eigenen noch einmal. Hast du deinen Server neu eingerichtet, melde dich neu an.',
  'trouble.otherServer.notice': 'Ein anderer Server antwortet',
  'trouble.unexpected': 'Unerwarteter Fehler'
};
const t = (k) => TEXTS[k] ?? k;

test('Verbindungsfehler: kein Netz, Frist, Zwischenrechner ohne Server, Anmeldeseite eines Netzes; jede andere Antwort nicht', () => {
  for (const code of ['OFFLINE', 'TIMEOUT', 'NOT_JELLYFIN', 'OTHER_SERVER', 'MOVED']) assert.equal(Trouble.isConnectionError({ code, status: 0 }), true, code);
  for (const status of [502, 503, 504, 520, 521, 522, 524, 530]) assert.equal(Trouble.isConnectionError({ status }), true, String(status));
  // Zu einem anderen Rechner folgt angemeldet keine Anfrage (src/main/net-fetch.js): umgezogen, oder die Anmeldeseite eines Netzes
  for (const status of [301, 302, 303, 307, 308]) assert.deepEqual([Trouble.isConnectionError({ status }), Trouble.isRedirect(status)], [true, true], String(status));
  for (const status of [0, 200, 299, 400, 503, undefined]) assert.equal(Trouble.isRedirect(status), false, String(status));
  for (const status of [400, 401, 403, 404, 500, 501, 505, 519, 531]) assert.equal(Trouble.isConnectionError({ status }), false, String(status));
  assert.equal(Trouble.isConnectionError(new Error('Programmfehler')), false);
  assert.equal(Trouble.isConnectionError({ code: 'SEERR_AUTH', status: 0 }), false);
  assert.equal(Trouble.isConnectionError(null), false);
});

test('Lage: kein Netz, keine Antwort oder ein anderer Server; der Satz einer Seite nennt seine Lage, jeder andere Text keine', () => {
  assert.equal(Trouble.situation({ code: 'OFFLINE' }, true), 'noNetwork');
  for (const e of [{ code: 'OFFLINE' }, { code: 'NOT_JELLYFIN' }, { status: 503 }, null]) assert.equal(Trouble.situation(e), 'noAnswer');
  assert.equal(Trouble.situation({ code: 'OTHER_SERVER' }), 'otherServer');
  for (const k of Object.keys(Trouble.LOOK)) assert.equal(Trouble.fromMessage(TEXTS[`trouble.${k}.text`], t), k);
  assert.equal(Trouble.fromMessage('HTTP 500', t), null);
  assert.equal(Trouble.fromMessage('', t), null);
});

test('Takt: er fragt nur, wer nicht antwortet, und ruht verdeckt, abgemeldet, unter dem Player und neben einer laufenden Pruefung', () => {
  const now = (o) => Trouble.pulseAsks({ visible: true, loggedIn: true, playing: false, checking: false, jellyfin: 'connected', seerr: 'connected', ...o });
  assert.equal(Trouble.PULSE_MS, 10 * 1000);
  assert.deepEqual(now({}), [], 'alles antwortet');
  assert.deepEqual(now({ seerr: 'none' }), [], 'ohne Seerr');
  assert.deepEqual(now({ seerr: 'unreachable' }), ['seerr']);
  assert.deepEqual(now({ seerr: 'failed' }), ['seerr'], 'Seerr mit HTTP 500 gilt als Ausfall');
  assert.deepEqual(now({ jellyfin: 'unreachable' }), ['jellyfin']);
  assert.deepEqual(now({ jellyfin: 'unreachable', seerr: 'unreachable' }), ['jellyfin', 'seerr']);
  // Jellyfin antwortete mit einem Fehler, eine Anmeldung ist abgelaufen, oder es steht noch nichts fest: kein Ausfall
  for (const jellyfin of ['failed', 'unauthorized', 'checking', 'none']) assert.deepEqual(now({ jellyfin }), [], jellyfin);
  for (const seerr of ['unauthorized', 'checking']) assert.deepEqual(now({ seerr }), [], seerr);
  const out = { jellyfin: 'unreachable', seerr: 'unreachable' };
  assert.deepEqual(now({ ...out, visible: false }), [], 'verdeckt');
  assert.deepEqual(now({ ...out, loggedIn: false }), [], 'abgemeldet');
  assert.deepEqual(now({ ...out, playing: true }), [], 'Wiedergabe');
  assert.deepEqual(now({ ...out, checking: true }), [], 'eine Pruefung laeuft');
});

test('Rueckmeldung nach vergeblichem Versuch: Lage kurz, sonst der erste Satz, lang oder mehrzeilig „Unerwarteter Fehler“', () => {
  assert.deepEqual(Trouble.retryNotice(TEXTS['trouble.noAnswer.text'], t), { text: 'Server antwortet nicht', symbol: 'cloud-off', shortened: false });
  assert.deepEqual(Trouble.retryNotice(TEXTS['trouble.noNetwork.text'], t), { text: 'Keine Verbindung', symbol: 'wifi-off', shortened: false });
  assert.deepEqual(Trouble.retryNotice(TEXTS['trouble.otherServer.text'], t), { text: 'Ein anderer Server antwortet', symbol: 'cloud-off', shortened: false });
  assert.deepEqual(Trouble.retryNotice('HTTP 500', t), { text: 'HTTP 500', symbol: 'warning', shortened: false });
  assert.deepEqual(Trouble.retryNotice('Dieses Problem gibt es nicht mehr. Lade die Liste neu.', t), { text: 'Dieses Problem gibt es nicht mehr', symbol: 'warning', shortened: true });
  assert.equal(Trouble.retryNotice('x'.repeat(61), t).text, 'Unerwarteter Fehler');
  assert.equal(Trouble.retryNotice('x'.repeat(60), t).text, 'x'.repeat(60));
  assert.equal(Trouble.retryNotice('Zeile eins\nZeile zwei', t).text, 'Unerwarteter Fehler');
  assert.equal(Trouble.retryNotice('', t).text, 'Unerwarteter Fehler');
});
