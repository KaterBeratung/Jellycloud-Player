'use strict';
/**
 * Eine kleine Matroska-Datei fuer test/mpv-real.test.js, sec Sekunden lang: Stille in den Tonspuren, dazu so viele Textuntertitel. mpv selbst schreibt je Art nur
 * eine. audios: ihre Zahl oder die Kennung des Formats jeder Spur (steht dort, was mpv nicht kennt, laesst sie sich nicht abspielen); video: Kennung des Bildes
 * (16 x 16 Punkte), null: ohne Bild. ordered: geordnete Kapitel, gezeigt werden nur diese Abschnitte [von, bis] (Sekunden) in dieser Reihenfolge.
 */
const PCM = 'A_PCM/INT/LIT';
module.exports = (audios, subs, { sec = 30, video = null, ordered = [] } = {}) => {
  const uint = (n) => {
    const b = Buffer.alloc(4);
    b.writeUInt32BE(n);
    return b;
  };
  const float = (x) => {
    const b = Buffer.alloc(8);
    b.writeDoubleBE(x);
    return b;
  };
  /** Ein Element: Kennung, Laenge (8 Bytes), Inhalt. */
  const el = (id, ...body) => {
    const data = Buffer.concat(body.map((x) => (Buffer.isBuffer(x) ? x : typeof x === 'string' ? Buffer.from(x) : uint(x))));
    const size = Buffer.alloc(8);
    size.writeBigUInt64BE((1n << 56n) | BigInt(data.length));
    return Buffer.concat([Buffer.from(id, 'hex'), size, data]);
  };
  const codecs = Array.isArray(audios) ? audios : Array(audios).fill(PCM);
  const numbers = (count, from = 0) => Array.from({ length: count }, (_, i) => from + i + 1);
  const track = (n, type, codec, language, ...more) => el('ae', el('d7', n), el('73c5', n), el('83', type), el('86', codec), el('22b59c', language), ...more);
  const pcm = el('e1', el('b5', float(8000)), el('9f', 1), el('6264', 16));
  const picture = el('e0', el('b0', 16), el('ba', 16), el('2eb524', 'I420'));
  const VIDEO = 100;
  const tracks = [
    ...(video ? [track(VIDEO, 1, video, 'und', picture)] : []),
    ...codecs.map((codec, i) => track(i + 1, 2, codec, 'eng', pcm)),
    ...numbers(subs, codecs.length).map((n) => track(n, 17, 'S_TEXT/UTF8', 'ger'))
  ];
  const second = (s) => {
    const image = video ? [el('a3', Buffer.from([0x80 | VIDEO, 0, 0, 0x80]), Buffer.alloc(384, 100 + s))] : [];
    const sound = codecs.map((_, i) => el('a3', Buffer.from([0x81 + i, 0, 0, 0x80]), Buffer.alloc(16000)));
    const lines = s % 5 ? [] : numbers(subs, codecs.length).map((n) => el('a0', el('a1', Buffer.from([0x80 | n, 0, 0, 0]), 'Hallo'), el('9b', 4000)));
    return el('1f43b675', el('e7', s * 1000), ...image, ...sound, ...lines);
  };
  const nanos = (s) => {
    const b = Buffer.alloc(8);
    b.writeBigUInt64BE(BigInt(s) * 1_000_000_000n);
    return b;
  };
  const atoms = ordered.map(([from, to], i) => el('b6', el('73c4', i + 1), el('91', nanos(from)), el('92', nanos(to))));
  const chapters = ordered.length ? [el('1043a770', el('45b9', el('45dd', 1), ...atoms))] : [];
  const info = el('1549a966', el('2ad7b1', 1000000), el('4489', float(sec * 1000)), el('4d80', 'jc'), el('5741', 'jc'));
  return Buffer.concat([
    el('1a45dfa3', el('4282', 'matroska'), el('4287', 4), el('4285', 2)),
    el('18538067', info, el('1654ae6b', ...tracks), ...chapters, ...Array.from({ length: sec }, (_, s) => second(s)))
  ]);
};
