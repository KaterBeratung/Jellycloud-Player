'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { MpvZOrder, SCRIPT } = require('../src/main/zorder');

/** Ersatz fuer den PowerShell-Helfer: merkt sich, was an seine Eingabe geht */
function fakeHelper() {
  const helper = new EventEmitter();
  helper.written = [];
  helper.ended = false;
  helper.write = (text) => helper.written.push(text);
  helper.end = () => {
    helper.ended = true;
  };
  return helper;
}

test('Fenster-Helfer: hebt erst nach "ready", merkt sich die Antwort, beendet sich mit "quit"', () => {
  const helper = fakeHelper();
  let script = null;
  const z = new MpvZOrder(4711n, { launch: (s) => ((script = s), helper) }).start();
  assert.equal(script, SCRIPT);
  z.raise();
  assert.deepEqual(helper.written, [], 'vor "ready" geht nichts an den Helfer');

  // Die Ausgabe kommt beliebig gestueckelt
  helper.emit('output', 'rea');
  assert.equal(z.ready, false);
  helper.emit('output', 'dy\r\n');
  assert.equal(z.ready, true);
  assert.deepEqual(helper.written, ['raise 4711\n'], 'mit "ready" sofort der erste Versuch');

  const results = [];
  z.on('result', (line) => results.push(line));
  helper.emit('output', 'nomatch\r\nraised 99\r\n');
  assert.deepEqual(results, ['nomatch', 'raised 99']);
  assert.equal(z.lastResult, 'raised 99');

  z.stop();
  assert.equal(helper.written.at(-1), 'quit\n');
  assert.equal(helper.ended, true);
  assert.equal(z.timer, null);

  helper.emit('exit', 0);
  assert.equal(z.ready, false);
  z.raise(); // nach dem Ende ohne Wirkung und ohne Fehler
  assert.equal(helper.written.at(-1), 'quit\n');
});

test('Fenster-Helfer: das Skript sucht das mpv-Fenster und hebt es nur, wenn es nicht schon oben liegt', () => {
  assert.match(SCRIPT, /EnumChildWindows/);
  assert.match(SCRIPT, /"mpv"/);
  assert.match(SCRIPT, /GetWindow\(hostH, 5\) == found\) return "ok /);
  assert.match(SCRIPT, /SetWindowPos/);
});
