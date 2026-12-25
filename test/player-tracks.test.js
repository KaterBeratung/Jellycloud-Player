'use strict';
// Menue "Ton und Untertitel" des Players (src/main/player-tracks.js): Zeilen aus den Spuren von mpv oder des Servers
const test = require('node:test');
const assert = require('node:assert/strict');
const AppLanguage = require('../src/shared/app-language');
const { fileTracks, serverTracks } = require('../src/main/player-tracks');

const STREAMS = [
  { Index: 0, Type: 'Video', Codec: 'hevc' },
  { Index: 1, Type: 'Audio', Codec: 'truehd', Channels: 8, Language: 'eng', DisplayTitle: 'English - Dolby TrueHD - 7.1 - Default', IsDefault: true, AudioSpatialFormat: 'DolbyAtmos' },
  { Index: 2, Type: 'Audio', Codec: 'ac3', Channels: 6, Language: 'ger', DisplayTitle: 'German - Dolby Digital - 5.1' },
  { Index: 3, Type: 'Subtitle', Codec: 'subrip', Language: 'ger', IsForced: true },
  { Index: 4, Type: 'Subtitle', Codec: 'pgssub', Language: 'eng', IsHearingImpaired: true, IsTextSubtitleStream: false },
  { Index: 5, Type: 'Subtitle', Codec: 'subrip', Language: 'ger', IsExternal: true },
  { Index: 6, Type: 'Subtitle', Codec: 'ass', Language: 'fre', IsExternal: true }
];
const mpv = (type, id, extra = {}) => ({ type, id, ...extra });
const FILES = { 'http://x/5.srt': 5, 'http://x/6.ass': 6 };
const index = (t) => FILES[t['external-filename']] ?? -1;
const short = (rows) => rows.map((r) => `${r.id} ${r.label} | ${r.detail}${r.selected ? ' *' : ''}`);

test('Direct Play: Sprache in der Sprache der Oberflaeche, darunter Format und Besonderheiten', () => {
  const t = fileTracks([mpv('video', 1), mpv('audio', 1, { title: 'Surround 7.1' }), mpv('audio', 2, { selected: true }), mpv('sub', 1), mpv('sub', 2)], STREAMS, index);
  assert.deepEqual(short(t.audio), ['1 Englisch | Dolby TrueHD · 7.1 · Atmos · Standard', '2 Deutsch | Dolby Digital · 5.1 *']);
  assert.deepEqual(short(t.sub), ['1 Deutsch | SRT · Erzwungen', '2 Englisch | PGS · SDH · Bild']);
  assert.deepEqual(t.sub.map((s) => s.kind), ['forced', 'sdh']);
});

test('Angehaengte Untertitel: am Ende, in der Reihenfolge des Servers, auch wenn der gewaehlte zuerst kam', () => {
  const list = [mpv('sub', 1), mpv('sub', 2), mpv('sub', 3, { external: true, 'external-filename': 'http://x/6.ass', selected: true }), mpv('sub', 4, { external: true, 'external-filename': 'http://x/5.srt' })];
  assert.deepEqual(short(fileTracks(list, STREAMS, index).sub), ['1 Deutsch | SRT · Erzwungen', '2 Englisch | PGS · SDH · Bild', '4 Deutsch | SRT · Extern', '3 Französisch | ASS · Extern *']);
});

test('Spuren, die der Server nicht kennt, beschreibt mpv selbst; ohne Sprache zaehlen sie ab 1', () => {
  const t = fileTracks([mpv('audio', 1, { codec: 'aac', 'demux-channel-count': 2 }), mpv('audio', 2, { codec: 'aac', 'demux-channel-count': 2, title: 'Kommentar' }), mpv('sub', 1, { lang: 'jpn', codec: 'ass' })], [], index);
  assert.deepEqual(short(t.audio), ['1 Ton 1 | AAC · Stereo', '2 Kommentar | AAC · Stereo']);
  assert.deepEqual(short(t.sub), ['1 Japanisch | ASS']);
});

test('Der Server baut den Strom: alle Spuren des Titels, die Nummer ist sein Index', () => {
  AppLanguage.set('en');
  try {
    const t = serverTracks(STREAMS, 2, -1);
    assert.deepEqual(short(t.audio), ['1 English | Dolby TrueHD · 7.1 · Atmos · Default', '2 German | Dolby Digital · 5.1 *']);
    assert.deepEqual(t.sub.map((s) => s.id), [3, 4, 5, 6]);
    assert.equal(t.sub.some((s) => s.selected), false);
  } finally {
    AppLanguage.set('de');
  }
});
