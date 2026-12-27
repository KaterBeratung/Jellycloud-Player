'use strict';

/**
 * Protobuf fuer Google Cast, nur so viel, wie es dort gibt: Zahlen (Varint) und Felder mit Laenge. Kanal (CastMessage), Echtheit (DeviceAuthMessage) und das
 * nachgebaute Geraet der Tests teilen es sich; auch der gemeinsame Fehler liegt hier, damit die Echtheit den Kanal nicht laden muss.
 */

/**
 * Fehler mit Art, damit die Uebertragung den Grund benennen kann:
 *   UNREACHABLE  keine Verbindung zustande gekommen
 *   UNTRUSTED    das Geraet weist sich nicht als Google-Cast-Geraet aus
 *   CLOCK        sein frisches Zertifikat gilt laut Uhr dieses PCs nicht: die Uhr geht falsch
 *   CLOSED       Verbindung beendet
 *   TIMEOUT      keine Antwort
 *   REFUSED      das Geraet lehnt ab
 */
class CastError extends Error {
  constructor(code, message = code) {
    super(message);
    this.name = 'CastError';
    this.code = code;
  }
}

function varint(value) {
  const bytes = [];
  for (; value > 127; value = Math.floor(value / 128)) bytes.push((value % 128) | 128);
  return Buffer.from([...bytes, value]);
}

/** Baut eine Nachricht aus [Nummer, Wert]: eine Zahl als Varint, Text und Bytes mit Laenge davor; null und undefined fallen weg. */
function encode(fields) {
  const parts = [];
  for (const [number, value] of fields) {
    if (value == null) continue;
    if (typeof value === 'number') parts.push(varint(number * 8), varint(value));
    else {
      const body = Buffer.from(value);
      parts.push(varint(number * 8 + 2), varint(body.length), body);
    }
  }
  return Buffer.concat(parts);
}

/**
 * Liest eine Nachricht. Felder, die hier niemand kennt, stoeren nicht; Unlesbares wirft.
 * @returns {Map<number, (number|Buffer)[]>} je Nummer alle Werte (bei einem einfachen Feld zaehlt nach den Regeln von Protobuf der letzte)
 */
function decode(buf) {
  const fields = new Map();
  let at = 0;
  const number = () => {
    let value = 0;
    for (let scale = 1; at < buf.length && scale <= 2 ** 63; scale *= 128) {
      const byte = buf[at++];
      value += (byte & 127) * scale;
      if (byte < 128) return value;
    }
    throw new Error('Zahl nicht lesbar');
  };
  while (at < buf.length) {
    const key = number();
    const type = key % 8;
    let value;
    if (type === 0) value = number();
    else {
      const size = type === 2 ? number() : type === 1 ? 8 : type === 5 ? 4 : NaN; // mit Laenge davor oder mit fester Breite
      if (!(at + size <= buf.length)) throw new Error('Feld nicht lesbar');
      value = buf.subarray(at, (at += size));
    }
    const id = Math.floor(key / 8);
    if (fields.has(id)) fields.get(id).push(value);
    else fields.set(id, [value]);
  }
  return fields;
}

module.exports = { CastError, encode, decode };
