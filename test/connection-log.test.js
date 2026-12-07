'use strict';

// Verbindungsprotokoll (src/main/connection-log.js, Apple Build 115.9, Entscheidung E4): Zeilen mit Zeitstempel, neue Datei ab MAX_BYTES, Aufbewahrung wie
// das Wiedergabe-Protokoll.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { ConnectionLog, MAX_BYTES, FILE, PREVIOUS } = require('../src/main/connection-log');

const tmp = () => fs.mkdtempSync(path.join(os.tmpdir(), 'jc-conn-'));

test('Verbindungsprotokoll: jede Zeile mit Zeitstempel, Zeilenumbrueche im Text werden zu Leerzeichen', () => {
  const dir = tmp();
  const log = new ConnectionLog(dir, { now: () => Date.UTC(2026, 11, 7, 1, 2, 3, 4) });
  log.note('Adressprüfung: https://jf.example – Verbindung abgelehnt (Code ERR_CONNECTION_REFUSED)');
  log.note('zwei\nZeilen');
  assert.equal(
    fs.readFileSync(path.join(dir, FILE), 'utf8'),
    '2026-12-07T01:02:03.004Z Adressprüfung: https://jf.example – Verbindung abgelehnt (Code ERR_CONNECTION_REFUSED)\n2026-12-07T01:02:03.004Z zwei Zeilen\n'
  );
});

test('Verbindungsprotokoll: ab MAX_BYTES beginnt eine neue Datei, die vorige bleibt als "vorher"', () => {
  const dir = tmp();
  fs.writeFileSync(path.join(dir, FILE), 'x'.repeat(MAX_BYTES));
  new ConnectionLog(dir).note('neu');
  assert.equal(fs.statSync(path.join(dir, PREVIOUS)).size, MAX_BYTES);
  assert.match(fs.readFileSync(path.join(dir, FILE), 'utf8'), /^\S+ neu\n$/);
});

test('Verbindungsprotokoll: Aufbewahrung wie das Wiedergabe-Protokoll; ohne Ordner schreibt es nichts und scheitert nie', () => {
  const dir = tmp();
  const now = Date.now();
  const log = new ConnectionLog(dir, { days: () => 1, now: () => now });
  log.note('alt');
  fs.utimesSync(path.join(dir, FILE), new Date(now - 2 * 86_400_000), new Date(now - 2 * 86_400_000));
  log.prune();
  assert.ok(!fs.existsSync(path.join(dir, FILE)));
  log.note('frisch');
  log.prune();
  assert.ok(fs.existsSync(path.join(dir, FILE)));
  assert.doesNotThrow(() => new ConnectionLog(null).note('nichts'));
  assert.doesNotThrow(() => new ConnectionLog(null).prune());
});
