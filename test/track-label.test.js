'use strict';
// Bezeichnung einer Ton- oder Untertitelspur im Menue "…" der Detailseite (src/shared/media.js trackLabel). Vorlage: TrackLabel in Format.swift der
// Apple-App und core/TrackLabel der Android-App: die Sprache in der Sprache der Oberflaeche statt des englischen Texts des Servers
// ("English - AAC - Stereo"), dahinter Format, Kanaele und Besonderheiten mit " · ".
const test = require('node:test');
const assert = require('node:assert/strict');
const Media = require('../src/shared/media');

const Track = Media.trackLabel;
const audio = (Index, Language, extra = {}) => ({ Index, Type: 'Audio', Codec: 'aac', Channels: 2, Language, DisplayTitle: 'English - AAC - Stereo', ...extra });
const subtitle = (Index, Language, extra = {}) => ({ Index, Type: 'Subtitle', Codec: 'subrip', Language, IsTextSubtitleStream: true, ...extra });

test('Sprache in der Sprache der Oberflaeche, nicht der Text des Servers', () => {
  assert.equal(Track.name(audio(1, 'eng'), 'Ton', [], 'de'), 'Englisch');
  assert.equal(Track.name(audio(1, 'ger'), 'Audio', [], 'en'), 'German');
  assert.equal(Track.fieldTitle(audio(1, 'eng'), 'Ton', [], 'de'), 'Englisch · AAC');
  assert.equal(Track.menuTitle(audio(1, 'eng', { Codec: 'eac3', Channels: 6 }), 'Ton', [], 'de'), 'Englisch · Dolby Digital Plus · 5.1');
});

test('Ohne bekannte Sprache: ein brauchbarer Titel, sonst gezaehlt ab 1', () => {
  const a = audio(3, undefined, { Title: 'Kommentar' });
  const b = audio(5, 'und', { Title: 'SoundHandler' });
  assert.equal(Track.name(a, 'Ton', [a, b], 'de'), 'Kommentar');
  assert.equal(Track.name(b, 'Ton', [a, b], 'de'), 'Ton 2');
  assert.equal(Track.name(b, 'Ton', [], 'de'), 'Ton 5');
});

test('Angaben: Format, Kanaele, Atmos; Untertitel mit Erzwungen, SDH, Extern, Bild; Standard; Woerter in der Sprache der Oberflaeche', () => {
  assert.deepEqual(Track.details(audio(1, 'eng', { Codec: 'truehd', Channels: 8, AudioSpatialFormat: 'DolbyAtmos', IsDefault: true }), 'de'), ['Dolby TrueHD', '7.1', 'Atmos', 'Standard']);
  assert.deepEqual(Track.details(audio(1, 'eng', { Codec: 'dts', Channels: 3 }), 'de'), ['DTS', '3 Kanäle']);
  assert.deepEqual(Track.details(audio(1, 'eng', { Codec: 'dts', Channels: 3, IsDefault: true }), 'en'), ['DTS', '3 channels', 'Default']);
  assert.deepEqual(Track.details(subtitle(4, 'ger', { IsForced: true }), 'de'), ['SRT', 'Erzwungen']);
  assert.deepEqual(Track.details(subtitle(5, 'ger', { Codec: 'pgssub', IsExternal: true, IsTextSubtitleStream: false, IsHearingImpaired: true }), 'en'), ['PGS', 'SDH', 'External', 'Image']);
});

test('Formate mit ihrem bekannten Namen (auch in der nach Sprachen geordneten Untertitelliste)', () => {
  assert.equal(Track.codec('subrip'), 'SRT');
  assert.equal(Track.codec('EAC3'), 'Dolby Digital Plus');
  assert.equal(Track.codec('hdmv_pgs_subtitle'), 'PGS');
  assert.equal(Track.codec('xyz'), 'XYZ');
  assert.equal(Track.codec(undefined), null);
});

test('Ein Titel steht dabei, wenn er mehr als die Sprache sagt', () => {
  assert.deepEqual(Track.details(subtitle(6, 'jpn', { Title: 'Signs & Songs' }), 'de'), ['SRT', 'Signs & Songs']);
  assert.deepEqual(Track.details(subtitle(7, 'eng', { Title: 'English' }), 'de'), ['SRT']);
  assert.deepEqual(Track.details(subtitle(8, 'ger', { Title: 'Deutsch' }), 'en'), ['SRT']);
  // Ohne bekannte Sprache ist der Titel schon der Name und wird nicht wiederholt
  assert.deepEqual(Track.details(subtitle(9, undefined, { Title: 'Kommentar' }), 'de'), ['SRT']);
});
