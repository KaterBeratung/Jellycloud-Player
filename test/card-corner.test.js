// Ecke der Karte (Apple 119.22, CardCornerTests der Apple-App): Haken, Zahl, Ring oder nichts, nie zwei zugleich; Serien, Staffeln, Sammlungen
// und Folgen bekommen keinen Ring; Schwelle wie der Balken der breiten Karte.
const test = require('node:test');
const assert = require('node:assert/strict');
const Corner = require('../src/shared/card-corner');

const item = (Type, { percent, played, unplayed } = {}) => ({ Id: 'x', Name: 'Titel', Type, UserData: { PlayedPercentage: percent, Played: played, UnplayedItemCount: unplayed } });

test('Angefangener Film: Ring auf dem Plakat, nichts auf Stellen mit Balken', () => {
  assert.deepEqual(Corner.of(item('Movie', { percent: 45 }), true), { kind: 'progress', percent: 45 });
  assert.deepEqual(Corner.of(item('Movie', { percent: 45 }), false), { kind: 'empty' });
  assert.deepEqual(Corner.of(item('Movie'), true), { kind: 'empty' });
  assert.deepEqual(Corner.of({ Id: 'x', Type: 'Movie' }, true), { kind: 'empty' }); // ohne UserData
});

test('Gesehen: der Haken, nie zugleich der Ring; auch an einer ganz gesehenen Serie', () => {
  assert.deepEqual(Corner.of(item('Movie', { percent: 45, played: true }), true), { kind: 'played' });
  assert.deepEqual(Corner.of(item('Movie', { played: true }), false), { kind: 'played' });
  assert.deepEqual(Corner.of(item('Series', { played: true, unplayed: 0 }), true), { kind: 'played' });
});

test('Serien, Staffeln, Sammlungen: kein Ring, die Zahl der ungesehenen', () => {
  assert.deepEqual(Corner.of(item('Series', { percent: 30, unplayed: 4 }), true), { kind: 'unplayed', count: 4 });
  assert.deepEqual(Corner.of(item('Series', { percent: 30 }), true), { kind: 'empty' });
  assert.deepEqual(Corner.of(item('Season', { percent: 30, unplayed: 0 }), true), { kind: 'empty' });
  assert.deepEqual(Corner.of(item('BoxSet', { unplayed: 2 }), true), { kind: 'unplayed', count: 2 });
});

test('Folgen behalten ihren Balken: kein Ring', () => {
  assert.deepEqual(Corner.of(item('Episode', { percent: 45 }), true), { kind: 'empty' });
});

test('Schwelle wie der Balken: ueber 0 und unter 100; gesprochen ganze Prozent, mindestens 1', () => {
  assert.deepEqual(Corner.of(item('Movie', { percent: 0 }), true), { kind: 'empty' });
  assert.deepEqual(Corner.of(item('Movie', { percent: 100 }), true), { kind: 'empty' });
  assert.deepEqual(Corner.of(item('Movie', { percent: 0.4 }), true), { kind: 'progress', percent: 0.4 });
  assert.equal(Corner.startedPercent(item('Movie', { percent: 99.9 })), 99.9);
  assert.equal(Corner.startedPercent(item('Episode', { percent: 12 })), 12); // der Balken einer Folge
  assert.equal(Corner.startedPercent(item('Movie')), null);
  assert.equal(Corner.spokenPercent(45.8), 45);
  assert.equal(Corner.spokenPercent(0.4), 1);
});
