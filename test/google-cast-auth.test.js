'use strict';
/**
 * Echtheit von Google-Cast-Geräten (src/main/google-cast-auth.js): Zertifikatsketten echter Geräte und eine Antwort aus Googles Openscreen (test/fixtures/google-cast),
 * dazu eine eigene Testkette, an der jede Abweichung einzeln scheitern muss.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const { authenticate, checkChain } = require('../src/main/google-cast-auth');
const { CastError, encode, decode } = require('../src/main/google-cast-proto');
const { createIdentity, answerChallenge } = require('./cast-identity');
const real = require('./fixtures/google-cast/openscreen.json');

const bytes = (base64) => Buffer.from(base64, 'base64');
const certs = (list) => list.map((c) => new crypto.X509Certificate(bytes(c)));
const day = (text) => Date.parse(`${text}T00:00:00Z`);
const code = (expected) => (e) => e instanceof CastError && (assert.equal(e.code, expected, e.message), true);
const says = (expected, text) => (e) => code(expected)(e) && (assert.match(e.message, text), true);

test('Zahlen und Felder: eine fest eingetragene Frage aus Openscreen wird gelesen und genau so wieder gebaut', () => {
  const message = Buffer.from('0a1412101e42401c2bbc67f464be027c37114b441801', 'hex');
  const challenge = decode(decode(message).get(1)[0]);
  assert.equal(challenge.get(2)[0].toString('hex'), '1e42401c2bbc67f464be027c37114b44');
  assert.deepEqual(challenge.get(3), [1]);
  assert.deepEqual(encode([[1, encode([[2, challenge.get(2)[0]], [3, 1]])]]), message);
  assert.deepEqual([...decode(encode([[1, 300], [2000, 'äö'], [1, 2 ** 40]]))], [[1, [300, 2 ** 40]], [2000, [Buffer.from('äö')]]]);
  assert.deepEqual([...decode(Buffer.from('0d01020304110102030405060708', 'hex')).keys()], [1, 2], 'feste Breiten werden übersprungen');
  for (const broken of ['0a', '0aff', '08', '088080808080808080808080', '0b', '0dff']) assert.throws(() => decode(Buffer.from(broken, 'hex')), broken);
});

test('Ketten echter Geräte führen zu Googles Wurzeln; eine fremde und eine ohne Aussteller nicht', () => {
  const now = day('2016-04-01');
  for (const name of ['chromecast_gen1', 'chromecast_gen1_reissue', 'chromecast_gen2', 'vizio', 'fugu']) checkChain(certs(real.chains[name]), { now });
  const [device, issuer, subroot] = certs(real.chains.fugu);
  checkChain([device, subroot, issuer], { now }); // die Reihenfolge der Aussteller zählt nicht
  assert.throws(() => checkChain([device, subroot], { now }), says('UNTRUSTED', /keiner Wurzel/));
  assert.throws(() => checkChain(certs(real.chains.unchained), { now }), says('UNTRUSTED', /keiner Wurzel/));
  assert.throws(() => checkChain([device, issuer, subroot], { now, roots: [] }), code('UNTRUSTED'));
});

test('Nachfrist wie bei Google: lange gültige Geräte bleiben 15 Jahre über ihr Ende hinaus gut, kurze nicht', () => {
  const chain = certs(real.chains.chromecast_gen2);
  checkChain(chain, { now: day('2037-03-01') });
  assert.throws(() => checkChain(chain, { now: day('2015-01-01') }), says('UNTRUSTED', /abgelaufen/), 'noch nicht gültig');
  assert.throws(() => checkChain(chain, { now: day('2052-02-29') }), says('UNTRUSTED', /abgelaufen/));
  const short = certs(real.channel.chain);
  checkChain(short.slice(0, 2), { now: day('2019-12-17'), roots: [short[2]] });
  assert.throws(() => checkChain(short.slice(0, 2), { now: day('2021-01-01'), roots: [short[2]] }), says('UNTRUSTED', /abgelaufen/), 'ein Jahr gültig: keine Nachfrist');
});

test('Unterschriften eines echten Chromecast, SHA-256 und das ältere SHA-1', () => {
  const { publicKey } = certs(real.chains.chromecast_gen1)[0];
  for (const hash of ['sha1', 'sha256']) {
    assert.equal(crypto.verify(hash, bytes(real.signed.message), publicKey, bytes(real.signed[hash])), true, hash);
    assert.equal(crypto.verify(hash, Buffer.from('anderes'), publicKey, bytes(real.signed[hash])), false, hash);
  }
});

test('Die Antwort eines Geräts aus Googles Testdaten wird angenommen, aber nur für seine Verbindung und seine Zeit', async (t) => {
  t.mock.method(crypto, 'randomBytes', () => Buffer.from('1e42401c2bbc67f464be027c37114b44', 'hex'));
  const reply = async () => encode([[2, bytes(real.channel.response)]]);
  const roots = [certs(real.channel.chain)[2]];
  const now = day('2019-12-17');
  await authenticate(reply, bytes(real.channel.tls), { roots, now });
  await assert.rejects(authenticate(reply, createIdentity().tls.der, { roots, now }), says('UNTRUSTED', /Unterschrift/), 'anderes TLS-Zertifikat: jemand steht dazwischen');
  await assert.rejects(authenticate(reply, bytes(real.channel.tls), { roots, now: day('2019-12-20') }), code('CLOCK'));
  await assert.rejects(authenticate(reply, bytes(real.channel.tls), { roots, now: day('2019-12-10') }), code('CLOCK'));
  await assert.rejects(authenticate(reply, bytes(real.channel.tls), { now }), says('UNTRUSTED', /keiner Wurzel/), 'Googles Testwurzel gilt nicht');
});

test('Eigene Testkette: jede Abweichung einzeln', async () => {
  const good = createIdentity();
  const check = (identity, answer, options) => authenticate(async (challenge) => answerChallenge(identity, challenge, answer), identity.tls.der, { roots: [good.root], ...options });
  await check(good);
  await check(good, { hash: 0 });
  await check(good, { hash: null }); // ohne Angabe heißt SHA-1
  const refused = (identity, answer, why, options) => assert.rejects(check(identity, answer, options), says('UNTRUSTED', why));
  await refused(good, { nonce: null }, /gehoert nicht/);
  await refused(good, { nonce: crypto.randomBytes(16) }, /gehoert nicht/);
  await refused(good, { over: createIdentity().tls.der }, /Unterschrift/);
  await refused(good, { hash: 9 }, /Unterschrift/);
  await refused(createIdentity({ forged: 'device' }), {}, /keiner Wurzel/);
  await refused(createIdentity({ forged: 'issuer' }), {}, /keiner Wurzel/);
  await refused(createIdentity({ issuerCa: false }), {}, /keiner Wurzel/);
  await refused(createIdentity({ issuerCa: undefined }), {}, /keiner Wurzel/);
  await refused(createIdentity({ bits: 1024 }), {}, /Schluessel/);
  await refused(createIdentity({ years: [-3, -1] }), {}, /abgelaufen/);
  await check(createIdentity({ years: [-12, -1] })); // elf Jahre gültig gewesen: Nachfrist
  await refused(createIdentity({ hours: [-24, 5 * 24] }), {}, /zu lange/);
  await assert.rejects(check(createIdentity({ hours: [-72, -1] })), code('CLOCK'));
  await assert.rejects(check(createIdentity({ hours: [1, 48] })), code('CLOCK'));
  const spki = new crypto.X509Certificate(good.chain[0]).publicKey.export({ type: 'spki', format: 'der' });
  await refused(good, {}, /Gesperrt/, { revoked: new Set([crypto.createHash('sha256').update(spki).digest('hex')]) });
});

test('Fehlermeldung, Unlesbares und Unsinn heißen UNTRUSTED; ein Fehler der Verbindung bleibt, was er ist', async () => {
  const { root, tls } = createIdentity();
  const response = (...fields) => encode([[2, encode(fields)]]);
  const replies = {
    'error statt response': () => encode([[3, encode([[1, 0]])]]),
    leer: () => Buffer.alloc(0),
    'kein Protobuf': () => Buffer.from('kein Protobuf'),
    'Zahl statt Nachricht': () => encode([[2, 5]]),
    'Zahl statt Zufallszahl': () => response([1, 1], [2, 2], [5, 3]),
    'ohne Zertifikat': (nonce) => response([1, 'x'], [5, nonce]),
    'kein Zertifikat': (nonce) => response([1, 'x'], [2, 'y'], [5, nonce], [6, 1]),
    'unbekannter Hash': (nonce) => response([1, 'x'], [2, tls.der], [5, nonce], [6, 9])
  };
  for (const [name, reply] of Object.entries(replies)) {
    const answer = async (challenge) => reply(decode(decode(challenge).get(1)[0]).get(2)[0]);
    await assert.rejects(authenticate(answer, tls.der, { roots: [root] }), code('UNTRUSTED'), name);
  }
  const gone = new CastError('CLOSED');
  await assert.rejects(authenticate(() => Promise.reject(gone), tls.der), (e) => e === gone);
});
