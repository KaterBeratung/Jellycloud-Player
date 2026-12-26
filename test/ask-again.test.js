'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { askAgain } = require('../src/main/ask-again');

/** Eine Anfrage, die so oft scheitert und dann antwortet; asked zaehlt die Versuche. */
function failing(times, code = 'OFFLINE') {
  const ask = async () => {
    ask.asked += 1;
    if (ask.asked <= times) throw Object.assign(new Error(`Versuch ${ask.asked}`), { code });
    return 'Antwort';
  };
  ask.asked = 0;
  return ask;
}
const always = { again: (e) => e.code === 'OFFLINE', wanted: () => true };

test('Noch einmal fragen: nach einer Stoerung kommt die Antwort mit einem spaeteren Versuch', async () => {
  const ask = failing(2);
  assert.equal(await askAgain(ask, { ...always, waits: [1, 1, 1] }), 'Antwort');
  assert.equal(ask.asked, 3, 'und danach fragt niemand mehr');
});

test('Noch einmal fragen: dauert die Stoerung an, gilt der Fehler des letzten Versuchs', async () => {
  const ask = failing(Infinity);
  await assert.rejects(() => askAgain(ask, { ...always, waits: [1, 1] }), /Versuch 3/);
  assert.equal(ask.asked, 3);
});

test('Noch einmal fragen: ein Fehler, der nicht von selbst vergeht, gilt sofort', async () => {
  const ask = failing(1, 'ABGELEHNT');
  await assert.rejects(() => askAgain(ask, { ...always, waits: [1, 1] }), /Versuch 1/);
  assert.equal(ask.asked, 1);
});

test('Noch einmal fragen: braucht niemand mehr die Antwort, kommt kein Versuch mehr', async () => {
  const ask = failing(1);
  await assert.rejects(() => askAgain(ask, { ...always, waits: [1, 1], wanted: () => false }), /Versuch 1/);
  assert.equal(ask.asked, 1);
});

test('Noch einmal fragen: ohne Ende, solange jemand die Antwort braucht', async () => {
  const waits = function* () {
    for (;;) yield 1;
  };
  const ask = failing(Infinity);
  await assert.rejects(() => askAgain(ask, { ...always, waits: waits(), wanted: () => ask.asked < 30 }), /Versuch 30/);
  assert.equal(ask.asked, 30);
});

test('Noch einmal fragen: nach der Frist beginnt kein Versuch mehr, und es wartet auch niemand mehr darauf', async () => {
  const ask = failing(Infinity);
  const since = Date.now();
  await assert.rejects(() => askAgain(ask, { ...always, waits: [1, 60000], within: 30000 }), /Versuch 2/);
  assert.equal(ask.asked, 2);
  assert.ok(Date.now() - since < 30000);
});

test('Noch einmal fragen: schlief der Rechner waehrend der Pause bis hinter die Frist, kommt danach kein Versuch mehr', async (t) => {
  const real = Date.now;
  let slept = 0;
  t.mock.method(Date, 'now', () => real() + slept);
  const ask = failing(Infinity);
  const again = (e) => (setImmediate(() => (slept = 3600000)), always.again(e));
  await assert.rejects(() => askAgain(ask, { ...always, again, waits: [30, 30], within: 60000 }), /Versuch 1/);
  assert.equal(ask.asked, 1);
});
