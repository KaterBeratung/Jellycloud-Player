'use strict';

/**
 * Echtheit eines Google-Cast-Geraets (Plan-Chromecast C5): Bevor das Zugangs-Token hinausgeht, beweist das Geraet, dass es eins ist, sonst koennte sich jeder
 * Rechner im Netz als Fernseher ausgeben. Es unterschreibt unsere Zufallszahl zusammen mit seinem TLS-Zertifikat: eine Antwort laesst sich so weder aufheben noch
 * einfach weiterreichen. Seinen Schluessel bestaetigt eine Zertifikatskette bis zu einer der beiden Wurzeln von Google. Ob sich das TLS-Zertifikat selbst gueltig
 * unterschreibt, prueft die App nicht (Openscreen auch nicht): wer eines mit fremden Bytes am Ende baut, koennte ein echtes Geraet fuer sich unterschreiben lassen.
 * Dafuer braucht er dieses Geraet im selben Netz, und das nennt den Zugang ohnehin jedem, der sich mit ihm verbindet (contentId im Medienstand).
 * Regeln wie in Googles Openscreen (cast/sender, cast/common), bis auf drei: Die eigene Zufallszahl ist hier Pflicht, Sperrlisten werden nicht aus dem Netz geholt,
 * und ein TLS-Zertifikat, das gerade nicht gilt, heisst CLOCK: die Geraete erneuern es alle zwei Tage, also geht die Uhr dieses PCs falsch.
 */
const crypto = require('node:crypto');
const { CastError, encode, decode } = require('./google-cast-proto');
const { ROOTS } = require('./google-cast-roots');

const DAY = 86_400_000;
const HASHES = ['SHA1', 'SHA256']; // Nummern wie in der Nachricht; SHA1 schicken nur alte Geraete

/** SHA-256 ueber oeffentliche Schluessel, die Chromium gesperrt hat, weil sie in Umlauf sind; der erste steckt in der Nachahmung "shanocast". */
const REVOKED = new Set([
  '60479cb5760e1acfd42bfaf062873f5a1dabc2bcfb2763e1eca54bbe5d4c46b9',
  '1cb945bbf57cc8d3461e4cb3dabe9846e2e0d02e2e293c5b60ecd1690ce3eda5',
  '25e4827076e9eedc3eba4c3f08fac012fbd2f655d187f814eb00ca16e406ba6c',
  'b68ff934ee455f45091c9e9921800c2545254499452afc5b3c7fb8617352a91f',
  'a5f0c831e7983fce8d4582ef33045f642300986d1e2837d4b0681b74c595e72d',
  'cf8761f2c5afb2df154a965afba34c17e39f593733cfe7929551bf6e2490d326',
  '6cea93bdf76dcbbbd61a7772385a09470a314ca5bdee18652cc9b9c9e70eded0',
  '14cf8b245f216a4f59e145d4b02a35627e450e0a26dbf4fe47eea8d97ac248b1',
  '65692808308f4da408164019625b95ba1f604f6ac6aafed087e2afdfeaf1e753',
  '50ecf285303df83f29e8e5a43f3b9979fcd35acd13ce80274d5c55e21a382df7',
  '0f853d707b7245000ae270f0338bf7db049527220de1cc46a502155eedda5a41',
  'd470a9a0b2f489ee0cda9de11d2b87c48520f5c347e1ff5e6b6e9781ed066ecb',
  '755f22de29ba30aa5654e0eb5ee2bfcd3593b19fb4498f21001237ab1e4eff6a'
]);

const untrusted = (why) => new CastError('UNTRUSTED', why);
const from = (cert) => cert.validFromDate.getTime();
const until = (cert) => cert.validToDate.getTime();
const keyHash = (cert) => crypto.createHash('sha256').update(cert.publicKey.export({ type: 'spki', format: 'der' })).digest('hex');

/**
 * Wann eine Kette geprueft wird: jetzt; lange gueltige Geraete-Zertifikate (alle ueber fuenf Jahre) bleiben aber 15 Jahre ueber ihr Ende hinaus gut und werden dann
 * fuer die Zeit kurz vor dem ersten Ablauf geprueft. Ohne diese Nachfrist waeren aeltere Chromecasts auf einen Schlag keine mehr.
 */
function checkTime(chain, now) {
  const end = Math.min(...chain.map(until));
  const long = chain.every((c) => until(c) - from(c) > 5 * 365 * DAY);
  return long && now >= end && now <= until(chain[0]) + 15 * 365 * DAY ? end - 7 * DAY : now;
}

/** Fuehrt die Kette vom Geraet (vorn) ueber die mitgeschickten Aussteller bis zu einer Wurzel, und gilt sie? Wirft sonst UNTRUSTED. */
function checkChain([device, ...rest], { roots = ROOTS, now = Date.now(), revoked = REVOKED } = {}) {
  const chain = [device];
  const issued = (by) => by.ca && chain.at(-1).checkIssued(by) && chain.at(-1).verify(by.publicKey);
  while (!roots.some(issued)) {
    const next = rest.findIndex(issued);
    if (next < 0) throw untrusted('Die Zertifikate fuehren zu keiner Wurzel von Google Cast');
    chain.push(...rest.splice(next, 1));
  }
  if (chain.some((c) => c.publicKey.asymmetricKeyType !== 'rsa' || c.publicKey.asymmetricKeyDetails.modulusLength < 2048)) throw untrusted('Zu schwacher Schluessel');
  if (chain.some((c) => revoked.has(keyHash(c)))) throw untrusted('Gesperrter Schluessel');
  const at = checkTime(chain, now);
  if (chain.some((c) => at < from(c) || at > until(c))) throw untrusted('Die Zertifikate des Geraets sind abgelaufen');
}

/** Prueft die Antwort des Geraets; alles Unlesbare darin wirft irgendeinen Fehler. */
function checkReply(reply, nonce, tlsDer, options) {
  const last = (fields, number) => fields.get(number)?.at(-1);
  const response = last(decode(reply), 2);
  if (!response) throw untrusted('Das Geraet weist sich nicht aus');
  const fields = decode(response);
  if (!last(fields, 5)?.equals(nonce)) throw untrusted('Die Antwort gehoert nicht zu dieser Anfrage');
  const chain = [last(fields, 2), ...(fields.get(3) ?? [])].map((der) => new crypto.X509Certificate(der));
  const hash = HASHES[last(fields, 6) ?? 0];
  if (!hash || !crypto.verify(hash, Buffer.concat([nonce, tlsDer]), chain[0].publicKey, last(fields, 1))) throw untrusted('Falsche Unterschrift');
  const { now = Date.now() } = options;
  const session = new crypto.X509Certificate(tlsDer);
  if (now < from(session) || now > until(session)) throw new CastError('CLOCK', 'Das frische Zertifikat des Geraets gilt laut Uhr dieses PCs nicht');
  if (until(session) - now > 4 * DAY) throw untrusted('Das TLS-Zertifikat gilt zu lange');
  checkChain(chain, options);
}

/**
 * Fragt das Geraet nach seinem Ausweis und prueft ihn.
 * @param {(challenge:Buffer) => Promise<Buffer>} exchange schickt die Frage (DeviceAuthMessage) und liefert die Antwort; sein Fehler geht unveraendert weiter
 * @param {Buffer} tlsDer das Zertifikat, mit dem sich das Geraet auf dieser Verbindung gemeldet hat
 * @param {{roots?:crypto.X509Certificate[], now?:number, revoked?:Set<string>}} [options] fuer Tests
 * @throws {CastError} UNTRUSTED oder CLOCK
 */
async function authenticate(exchange, tlsDer, options = {}) {
  const nonce = crypto.randomBytes(16);
  const challenge = encode([[1, 1], [2, nonce], [3, 1]]); // RSA PKCS#1 v1.5, Zufallszahl, SHA-256
  const reply = await exchange(encode([[1, challenge]]));
  try {
    checkReply(reply, nonce, tlsDer, options);
  } catch (e) {
    throw e instanceof CastError ? e : untrusted(`Antwort nicht lesbar: ${e.message}`);
  }
}

module.exports = { authenticate, checkChain };
