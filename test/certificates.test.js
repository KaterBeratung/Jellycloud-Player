'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const tls = require('node:tls');
const { X509Certificate } = require('node:crypto');
const { certificateList } = require('../src/main/certificates');
const { selfSigned } = require('../tools/self-signed');

const folder = (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-certificates-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
};

test('Liste fuer mpv: die Wurzeln von Mozilla und von Windows, jede lesbar', (t) => {
  const file = path.join(folder(t), 'certificates.pem');
  assert.equal(certificateList(file), file);
  const print = (pem) => new X509Certificate(pem).fingerprint256;
  const listed = new Set(fs.readFileSync(file, 'utf8').match(/-----BEGIN CERTIFICATE-----[^-]+-----END CERTIFICATE-----/g).map(print));
  const missing = [...tls.rootCertificates, ...tls.getCACertificates('system')].map(print).filter((p) => !listed.has(p));
  assert.deepEqual(missing, []);
  assert.ok(tls.rootCertificates.length > 100, `Mozilla: ${tls.rootCertificates.length}`);
});

test('Liste fuer mpv: mit der Kette des Servers; neu geschrieben nur, wenn sich etwas geaendert hat', (t) => {
  const file = path.join(folder(t), 'certificates.pem');
  const chain = [selfSigned('Server').cert, selfSigned('Zwischenstelle').cert];
  const begins = () => fs.readFileSync(file, 'utf8').startsWith(chain.map((c) => c.trim()).join('\n'));
  certificateList(file);
  assert.equal(begins(), false);
  certificateList(file, chain);
  assert.equal(begins(), true);
  const written = fs.statSync(file).mtimeMs;
  certificateList(file, chain);
  assert.equal(fs.statSync(file).mtimeMs, written);
});

test('Liste fuer mpv: laesst sie sich nicht schreiben, gibt es keine', (t) => {
  const dir = folder(t);
  fs.writeFileSync(path.join(dir, 'datei'), '');
  assert.equal(certificateList(path.join(dir, 'datei', 'certificates.pem')), null);
});
