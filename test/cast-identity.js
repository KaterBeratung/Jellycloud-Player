'use strict';
// Ausweis eines nachgebauten Google-Cast-Geraets fuer Tests: eigene Kette Wurzel > Aussteller > Geraet und ein kurzlebiges TLS-Zertifikat, jedes Mal neu (kein
// Schluessel im Projekt). Jede Abweichung, die google-cast-auth.js erkennen muss, laesst sich einzeln einstellen.
const crypto = require('node:crypto');
const { der, seq, utc } = require('../tools/self-signed');
const { encode, decode } = require('../src/main/google-cast-proto');

const HOUR = 3_600_000;
const YEAR = 365 * 24 * HOUR;
const OID = { rsaSha256: [0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01, 0x0b], commonName: [0x55, 0x04, 0x03], basicConstraints: [0x55, 0x1d, 0x13] };

const pairs = new Map();
/** Das Schluesselpaar einer Rolle, einmal je Lauf: RSA zu erzeugen dauert. */
function pairOf(role, bits = 2048) {
  const id = `${role} ${bits}`;
  if (!pairs.has(id)) pairs.set(id, crypto.generateKeyPairSync('rsa', { modulusLength: bits }));
  return pairs.get(id);
}

/** Ein Zertifikat als DER. `by` stellt es aus, sonst es selbst; ca: undefined laesst die Angabe ganz weg. */
function certificate({ name, pair, by = { name, pair }, ca, from, to }) {
  const algorithm = seq(der(0x06, OID.rsaSha256), der(0x05));
  const who = (text) => seq(der(0x31, seq(der(0x06, OID.commonName), der(0x0c, Buffer.from(text)))));
  const body = seq(
    der(0xa0, der(0x02, [2])),
    der(0x02, [1, ...crypto.randomBytes(8)]),
    algorithm,
    who(by.name),
    seq(utc(from), utc(to)),
    who(name),
    pair.publicKey.export({ type: 'spki', format: 'der' }),
    ...(ca === undefined ? [] : [der(0xa3, seq(seq(der(0x06, OID.basicConstraints), der(0x04, ca ? seq(der(0x01, [255])) : seq()))))])
  );
  return seq(body, algorithm, der(0x03, [0], crypto.sign('sha256', body, by.pair.privateKey)));
}

/**
 * @param {object} [o] ohne Angaben ein Ausweis, der jetzt gilt
 * @param {number} [o.now]
 * @param {boolean} [o.issuerCa] darf der Aussteller ausstellen (undefined: sagt er nichts dazu)?
 * @param {number} [o.bits] Laenge des Geraete-Schluessels
 * @param {'device'|'issuer'} [o.forged] dieses Zertifikat hat ein Fremder unterschrieben; der Name des Ausstellers darin stimmt
 * @param {[number, number]} [o.years] Gueltigkeit der Kette, in Jahren ab jetzt
 * @param {[number, number]} [o.hours] Gueltigkeit des TLS-Zertifikats, in Stunden ab jetzt
 * @returns {{root:crypto.X509Certificate, chain:Buffer[], key:crypto.KeyObject, tls:{key:string, cert:string, der:Buffer}}}
 */
function createIdentity({ now = Date.now(), bits, forged, years = [-1, 9], hours = [-24, 24], ...rest } = {}) {
  const issuerCa = 'issuerCa' in rest ? rest.issuerCa : true;
  const valid = { from: now + years[0] * YEAR, to: now + years[1] * YEAR };
  const root = { name: 'Testwurzel', pair: pairOf('root') };
  const issuer = { name: 'Testaussteller', pair: pairOf('issuer') };
  const device = { name: 'Testgeraet', pair: pairOf('device', bits) };
  const signer = (who, by) => (forged === who ? { ...by, pair: pairOf('stranger') } : by);
  const session = { name: 'Testsitzung', pair: pairOf('session') };
  const tls = certificate({ ...session, from: now + hours[0] * HOUR, to: now + hours[1] * HOUR });
  return {
    root: new crypto.X509Certificate(certificate({ ...root, ca: true, ...valid })),
    chain: [certificate({ ...device, by: signer('device', issuer), ca: false, ...valid }), certificate({ ...issuer, by: signer('issuer', root), ca: issuerCa, ...valid })],
    key: device.pair.privateKey,
    tls: { key: session.pair.privateKey.export({ type: 'pkcs8', format: 'pem' }), cert: new crypto.X509Certificate(tls).toString(), der: tls }
  };
}

/**
 * Antwort des Geraets auf eine Echtheits-Frage (beide DeviceAuthMessage).
 * @param {{nonce?:Buffer|null, hash?:number|null, over?:Buffer}} [o] nonce: eine andere Zufallszahl als die gefragte, null: gar keine; hash: 1 SHA-256, 0 SHA-1, null:
 *   SHA-1 ohne Angabe; over: das TLS-Zertifikat, fuer das die Unterschrift gilt
 */
function answerChallenge(identity, challenge, { nonce, hash = 1, over = identity.tls.der } = {}) {
  const asked = decode(decode(challenge).get(1)[0]).get(2)[0];
  const used = nonce === undefined ? asked : nonce;
  const signature = crypto.sign(hash ? 'SHA256' : 'SHA1', Buffer.concat([used ?? Buffer.alloc(0), over]), identity.key);
  const [device, ...issuers] = identity.chain;
  return encode([[2, encode([[1, signature], [2, device], ...issuers.map((c) => [3, c]), [4, 1], [5, used], [6, hash]])]]);
}

module.exports = { createIdentity, answerChallenge };
