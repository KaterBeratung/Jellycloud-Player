'use strict';

// Zwei Adressen eines Profils (src/shared/server-addresses.js): die Faelle der Apple-App (JellycloudTests/ServerAddressesTests.swift, Build 113).
const test = require('node:test');
const assert = require('node:assert/strict');
const A = require('../src/shared/server-addresses');

const home = 'http://192.0.2.10:8096';
const away = 'https://jellyfin.example.org';

test('Ohne zweite Adresse beginnt die Verbindung immer mit der Adresse des Profils', () => {
  assert.equal(A.start(home, null, null), home);
  assert.equal(A.start(home, null, away), home);
  assert.equal(A.start(home, '', away), home);
});

test('Mit zweiter Adresse beginnt sie mit der zuletzt erreichbaren, sonst mit der ersten', () => {
  assert.equal(A.start(home, away, null), home);
  assert.equal(A.start(home, away, home), home);
  assert.equal(A.start(home, away, away), away);
  assert.equal(A.start(home, away, away.toUpperCase() + '/'), away);
});

test('Eine gemerkte Adresse, die nicht mehr zum Profil gehoert, zaehlt nicht', () => {
  assert.equal(A.start(home, away, 'http://198.51.100.5:8096'), home);
});

test('Die andere Adresse: von der ersten die zweite und umgekehrt, ohne zweite keine', () => {
  assert.equal(A.other(home, home, away), away);
  assert.equal(A.other(away, home, away), home);
  assert.equal(A.other(away + '/', home, away), home);
  assert.equal(A.other(home, home, null), null);
  assert.equal(A.other(home, home, home + '/'), null);
});

test('Gleich heisst: ohne Gross- und Kleinschreibung, Leerraum und schliessende Schraegstriche', () => {
  assert.ok(A.same(' HTTP://Jf.Test// ', 'http://jf.test'));
  assert.ok(!A.same('http://jf.test', 'https://jf.test'));
  assert.ok(!A.same('http://jf.test:8096', 'http://jf.test'));
});

test('Pruefsumme: 12 Hex-Zeichen, je Text eine andere, und immer dieselbe (die Profile der Web-Fassung heissen danach)', () => {
  assert.equal(A.digest('http://jf.test|u1'), '1fd1b88b4529');
  const all = new Set(Array.from({ length: 2000 }, (_, i) => A.digest(`p|http://seerr.test|${i}|de`)));
  assert.equal(all.size, 2000);
  assert.ok([...all, A.digest('')].every((d) => /^[0-9a-f]{12}$/.test(d)));
});

test('Zu einem Eintrag gehoeren seine erste und seine zweite Adresse, sonst keine', () => {
  assert.ok(A.belongs(`${home}/`, { url: home }));
  assert.ok(A.belongs(away.toUpperCase(), { url: home, alternateUrl: away }));
  assert.ok(!A.belongs(away, { url: home, alternateUrl: '' }));
  assert.ok(!A.belongs('http://198.51.100.5:8096', { url: home, alternateUrl: away }));
  assert.ok(!A.belongs('', { url: home, alternateUrl: '' }), 'eine leere Eingabe ist keine zweite Adresse');
});

test('Leitet eine Adresse eines Eintrags um, tritt das Ziel an ihre Stelle; fallen beide zusammen, bleibt eine', () => {
  const both = { url: 'http://jf.test', alternateUrl: 'http://weg.test' };
  assert.deepEqual(A.redirected(both, 'http://JF.test/', 'https://jf.test'), { url: 'https://jf.test', alternateUrl: 'http://weg.test' });
  assert.deepEqual(A.redirected(both, 'http://weg.test', 'https://weg.test'), { url: 'http://jf.test', alternateUrl: 'https://weg.test' });
  assert.deepEqual(A.redirected({ url: home }, home, away), { url: away, alternateUrl: '' });
  assert.deepEqual(A.redirected({ url: home, alternateUrl: away }, home, away), { url: away, alternateUrl: '' });
  assert.deepEqual(A.redirected({ url: home, alternateUrl: away }, away, home), { url: home, alternateUrl: '' });
  assert.deepEqual(A.redirected(both, 'http://fremd.test', 'https://fremd.test'), both, 'eine fremde Adresse aendert nichts');
});

// 115.9: Adresse in Gebrauch und Hinweis "Verbunden über" (Faelle aus JellycloudTests/ServerAddressesTests.swift, Build 115)
test('Ein Profil zeigt mit zweiter Adresse die benutzte, sonst die eigene', () => {
  assert.equal(A.shown(away, home, away), away);
  assert.equal(A.shown(away.toUpperCase() + '/', home, away), away);
  assert.equal(A.shown(home, home, away), home);
  assert.equal(A.shown(null, home, away), home);
  assert.equal(A.shown(away, home, null), home);
  assert.equal(A.shown('http://198.51.100.5:8096', home, away), home);
});

test('Der Hinweis nennt die benutzte Adresse ohne Schema und ob sie intern oder extern ist; ohne zweite oder bei fremder Adresse keiner', () => {
  assert.deepEqual(A.notice(home, home, away), { kind: 'internal', address: '192.0.2.10:8096' });
  assert.deepEqual(A.notice(away + '/', home, away), { kind: 'external', address: 'jellyfin.example.org' });
  assert.equal(A.notice(home, home, null), null);
  assert.equal(A.notice(home, home, home + '/'), null);
  assert.equal(A.notice('http://198.51.100.5:8096', home, away), null);
  const long = 'https://jellyfin-wohnzimmer.zuhause.sehr-lange-subdomain.beispiel-familie.example.org:8920/jellyfin';
  assert.equal(A.notice(long, home, long).address, 'jellyfin-wohnzimmer.zuhause.sehr-lange-subdomain.beispiel-familie.example.org:8920/jellyfin');
});

test('Eine lange Adresse bricht nach Punkt und Schraegstrich und vor dem Port um, nie mitten im Port', () => {
  const zw = '​';
  assert.equal(A.breakable('jellyfin.familie.example:8096/jf'), `jellyfin.${zw}familie.${zw}example${zw}:8096/${zw}jf`);
  assert.equal(A.breakable('https://a.b'), `https:/${zw}/${zw}a.${zw}b`); // ohne Ziffern dahinter ist der Doppelpunkt kein Port
  assert.equal(A.breakable('jellyfin.int:80').replaceAll(zw, ''), 'jellyfin.int:80');
});

test('Der Hinweis wartet auf die Startanimation und einen anderen Hinweis; im Player entfaellt er', () => {
  assert.equal(A.noticeStep({ splash: true }), 'wait');
  assert.equal(A.noticeStep({ otherNotice: true }), 'wait');
  assert.equal(A.noticeStep({}), 'show');
  assert.equal(A.noticeStep({ splash: true, playing: true }), 'drop');
  assert.equal(A.noticeStep({ otherNotice: true, playing: true }), 'drop');
});

test('Fristen wie die Apple-App: Pruefung 8 s, Versuch nach Ausfall 8 s, stiller Weg zurueck 4 s', () => {
  assert.equal(A.CHECK_MS, 8000);
  assert.equal(A.TRY_FAILED_MS, 8000);
  assert.equal(A.TRY_RETURN_MS, 4000);
});
