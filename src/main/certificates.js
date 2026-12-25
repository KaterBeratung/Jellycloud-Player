'use strict';

const tls = require('node:tls');
const { slotIo } = require('./config');

/**
 * Wem mpv bei https vertraut, als Datei fuer --tls-ca-file. Von sich aus fragt mpv nur Windows, und die App ist grosszuegiger: Sie nutzt wie der Browser die
 * Liste von Chromium. Bis 1.2.127 gingen deshalb Anmeldung und Bilder, aber kein Film startete, wenn
 *  - Windows die Wurzel noch nicht hatte: auf einem frischen PC stehen dort nur wenige, den Rest laedt es erst nach, wenn ein Programm ein Zertifikat ueber
 *    Windows prueft, und die App tut das nie (gemessen mit SSL.com, das auch fuer Cloudflare ausstellt, HARICA, Certum, SwissSign und Buypass). Darum stehen
 *    hier die Wurzeln von Mozilla, die Node mitbringt, und die von Windows (darunter eigene des Nutzers oder der Firma);
 *  - der Server nur sein eigenes Zertifikat schickt, ohne die Zwischenstellen (haeufig bei selbst betriebenen): Chromium holt sie sich, mpv nicht. Darum steht
 *    hier auch die Kette, mit der die App den Server geprueft hat.
 * @param {string} file
 * @param {string[]} [chain] PEM, siehe net-fetch.js createServerFetch
 * @returns {string|null} die Datei; null, wenn sie sich nicht schreiben laesst (dann fragt mpv weiter nur Windows)
 */
function certificateList(file, chain = []) {
  try {
    const list = [...chain, ...tls.rootCertificates, ...tls.getCACertificates('system')].map((c) => c.trim()).join('\n');
    const slot = slotIo(file);
    if (slot.read() !== list) slot.write(list);
    return file;
  } catch {
    return null;
  }
}

module.exports = { certificateList };
