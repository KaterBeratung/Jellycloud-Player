'use strict';
/**
 * Abgerissener Strom (src/shared/player-rules.js streamInterrupted) und Wiedergabe-Protokoll (src/main/playback-log.js): Ende mitten im Titel gilt nicht
 * als Filmende; im Protokoll stehen weder Adressen noch Zugangsdaten.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const Rules = require('../src/shared/player-rules');
const { PlaybackLog, redact, MAX_LINES } = require('../src/main/playback-log');

test('Strom abgerissen: Ende mitten im Titel (mehr als eine Minute bzw. 5 % fehlen), nicht am echten Ende', () => {
  assert.equal(Rules.streamInterrupted({ position: 34.2, runtimeSec: 7200 }), true, 'der gemeldete Fall: 34 s von 2 h');
  assert.equal(Rules.streamInterrupted({ position: 7180, runtimeSec: 7200 }), false, '20 s vor Schluss (Abspann ohne Bild): Ende');
  assert.equal(Rules.streamInterrupted({ position: 6900, runtimeSec: 7200 }), false, '5 Minuten vor Schluss bei 2 h: innerhalb der 5 % (360 s), Ende');
  assert.equal(Rules.streamInterrupted({ position: 6800, runtimeSec: 7200 }), true, 'gut 6,5 Minuten vor Schluss: abgerissen');
  assert.equal(Rules.streamInterrupted({ position: 1300, runtimeSec: 1380 }), true, 'Folge 23 min, 80 s vor Schluss');
  assert.equal(Rules.streamInterrupted({ position: 1330, runtimeSec: 1380 }), false, '50 s vor Schluss: Ende');
  assert.equal(Rules.streamInterrupted({ position: 30, runtimeSec: 0 }), false, 'ohne Laufzeit: wie bisher (Ende)');
  // Direct Play: mpv kennt die wahre Laenge der Datei; endet sie dort, ist es das Ende, auch wenn Jellyfin eine laengere Laufzeit nennt
  assert.equal(Rules.streamInterrupted({ position: 5400, runtimeSec: 5716, streamDuration: 5400, fromServerStream: false }), false);
  assert.equal(Rules.streamInterrupted({ position: 34, runtimeSec: 5716, streamDuration: 5400, fromServerStream: false }), true, 'Direct Play, Ende mitten in der Datei: abgerissen');
  // HLS vom Server: die Laenge des Stroms sagt nichts Eigenes (auch ein abgeschnittener Strom "endet an seiner Laenge")
  assert.equal(Rules.streamInterrupted({ position: 34, runtimeSec: 7200, streamDuration: 34, fromServerStream: true }), true);
  assert.equal(Rules.streamInterrupted({ position: NaN, runtimeSec: 7200 }), false);
  assert.ok(Rules.STREAM_RETRIES >= 1);
});

test('Protokoll schwaerzt Adressen und Zugangsdaten', () => {
  const line = 'Failed to open https://jf.example.int:8920/videos/abc/hls1/main/12.ts?DeviceId=x&api_key=GEHEIM&ApiKey=AUCHGEHEIM&PlaySessionId=p';
  const out = redact(line);
  assert.ok(!/GEHEIM|example\.int|8920/.test(out), out);
  assert.match(out, /<server>\/videos\/abc\/hls1\/main\/12\.ts\?DeviceId=x&api_key=\*\*\*&ApiKey=\*\*\*&PlaySessionId=p/);
  assert.equal(redact('MediaBrowser Client="Jellycloud", Token="abc123"'), 'MediaBrowser Client="Jellycloud", Token="***"');
  assert.equal(redact('http://192.168.1.5:8096/System/Info'), '<server>/System/Info');
});

test('Protokoll: je Wiedergabe eine Datei, die vorige bleibt als "vorher"; hoechstens MAX_LINES Zeilen', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-log-'));
  try {
    const log = new PlaybackLog(dir);
    log.note('vor-beginn', {}); // ohne begin: nichts
    assert.equal(fs.existsSync(path.join(dir, 'wiedergabe.log')), false);
    log.begin({ fortsetzen: true });
    log.note('mpv', 'error [ffmpeg] Failed to open https://srv.int/x.ts?api_key=GEHEIM');
    log.note('ende', { grund: 'Ende des Titels', stelle: 34.2 });
    const first = fs.readFileSync(path.join(dir, 'wiedergabe.log'), 'utf8');
    assert.match(first, /start \{"fortsetzen":true\}/);
    assert.match(first, /mpv error \[ffmpeg\] Failed to open <server>\/x\.ts\?api_key=\*\*\*/);
    assert.match(first, /ende \{"grund":"Ende des Titels","stelle":34\.2\}/);
    assert.ok(!/GEHEIM|srv\.int/.test(first));
    log.begin({});
    assert.equal(fs.readFileSync(path.join(dir, 'wiedergabe-vorher.log'), 'utf8'), first, 'die vorige Wiedergabe bleibt erhalten');
    // Fehler im Kreis (Anfrage, 404, Segment fehlt ...): einmal je Meldung, dann eine Zeile mit der Zahl der Wiederholungen
    for (let i = 0; i < 300; i++) for (const m of ['error [curl] HTTP error 404', 'error [stream] Failed to open', 'warn [ffmpeg/demuxer] hls: Failed to open segment 3']) log.note('mpv', m);
    log.note('dateiende', { stelle: 34 });
    const cyc = fs.readFileSync(path.join(dir, 'wiedergabe.log'), 'utf8');
    assert.equal((cyc.match(/HTTP error 404/g) ?? []).length, 1, cyc);
    assert.match(cyc, /mpv \(die Meldungen davor 897× wiederholt\)\n.*dateiende/);
    // Hoechstens MAX_LINES Zeilen von mpv; Ereignisse des Players stehen trotzdem darin
    for (let i = 0; i < MAX_LINES + 50; i++) log.note('mpv', `Zeile ${i}`);
    log.note('ende', { grund: 'Ende des Titels' });
    const lines = fs.readFileSync(path.join(dir, 'wiedergabe.log'), 'utf8').trim().split('\n');
    assert.ok(lines.length <= MAX_LINES + 8, `${lines.length} Zeilen`);
    assert.ok(lines.some((l) => /weitere Meldungen von mpv weggelassen/.test(l)));
    assert.match(lines.at(-1), /ende \{"grund":"Ende des Titels"\}/, 'das Ende steht immer darin');
    new PlaybackLog(null).begin({}); // ohne Ordner: nichts, kein Fehler
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
