'use strict';

/* Ein selbst erstelltes Zertifikat fuer Tests mit https (localhost und 127.0.0.1), jedes Mal neu: so liegt kein Schluessel im Projekt. Node erzeugt Schluessel und
   liest Zertifikate, stellt aber keine aus; hier entsteht das kleinste gueltige (X.509 v3, ECDSA P-256 mit SHA-256) aus seinen DER-Teilen. */
const crypto = require('node:crypto');

/** Ein DER-Element: Kennung, Laenge, Inhalt (Bytes oder schon gebaute Elemente hintereinander). */
function der(tag, ...parts) {
  const body = Buffer.concat(parts.map((p) => Buffer.from(p)));
  const n = body.length;
  return Buffer.concat([Buffer.from([tag, ...(n < 128 ? [n] : n < 256 ? [0x81, n] : [0x82, n >> 8, n & 255])]), body]);
}
const seq = (...parts) => der(0x30, ...parts);
const OID = { ecdsaSha256: [0x2a, 0x86, 0x48, 0xce, 0x3d, 0x04, 0x03, 0x02], commonName: [0x55, 0x04, 0x03], altNames: [0x55, 0x1d, 0x11] };
const utc = (ms) => der(0x17, Buffer.from(`${new Date(ms).toISOString().replace(/[-:T]/g, '').slice(2, 14)}Z`));

/** @returns {{key: string, cert: string}} beide als PEM, fuer https.createServer; gueltig von gestern an dreissig Tage */
function selfSigned(name = 'Jellycloud Test') {
  const { privateKey, publicKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'P-256' });
  const day = 86_400_000;
  const algorithm = seq(der(0x06, OID.ecdsaSha256));
  const who = seq(der(0x31, seq(der(0x06, OID.commonName), der(0x0c, Buffer.from(name)))));
  const hosts = seq(der(0x82, Buffer.from('localhost')), der(0x87, [127, 0, 0, 1]));
  const body = seq(
    der(0xa0, der(0x02, [2])), // Version 3
    der(0x02, [1, ...crypto.randomBytes(8)]), // Seriennummer, nie negativ
    algorithm,
    who, // Aussteller und Inhaber sind derselbe
    seq(utc(Date.now() - day), utc(Date.now() + 30 * day)),
    who,
    publicKey.export({ type: 'spki', format: 'der' }),
    der(0xa3, seq(seq(der(0x06, OID.altNames), der(0x04, hosts))))
  );
  const certificate = seq(body, algorithm, der(0x03, [0], crypto.sign('sha256', body, privateKey)));
  return {
    key: privateKey.export({ type: 'pkcs8', format: 'pem' }),
    cert: `-----BEGIN CERTIFICATE-----\n${certificate.toString('base64').replace(/.{64}/g, '$&\n')}\n-----END CERTIFICATE-----\n`
  };
}

module.exports = { selfSigned, der, seq, utc };
