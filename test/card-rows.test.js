// Kartenreihen (Apple Build 147): Blaettern mit den Pfeilen an Kartenkanten (147.2, RowPagingTests der Apple-App), der gewaehlte Reiter einer Reiterzeile im Bild
// (seit 1.2.110) und Abstand der Karten beim Auftritt einer Reihe (147.1, RiseRuleTests).
const test = require('node:test');
const assert = require('node:assert/strict');
const Rows = require('../src/shared/card-rows');

/** Reihe aus gleich breiten Karten: Rand `pad` vor der ersten und hinter der letzten, `gap` dazwischen. */
function rowOf(count, { card = 144, gap = 18, pad = 28, tail = pad } = {}) {
  const cards = Array.from({ length: count }, (_, i) => ({ start: pad + i * (card + gap), end: pad + i * (card + gap) + card }));
  return { cards, content: count ? cards.at(-1).end + tail : pad + tail };
}
const at = (offset, viewport, row) => ({ offset, viewport, content: row.content });

test('Pfeile nur in die Richtung, in die es weitergeht; passt die Reihe ins Fenster, keiner', () => {
  const row = rowOf(12);
  assert.deepEqual(Rows.reach(at(0, 700, row)), { back: false, forward: true });
  assert.deepEqual(Rows.reach(at(648, 700, row)), { back: true, forward: true });
  assert.deepEqual(Rows.reach(at(row.content - 700, 700, row)), { back: true, forward: false });
  assert.deepEqual(Rows.reach(at(0, 700, rowOf(3))), { back: false, forward: false });
});

test('Rundung ist kein Rest: ein Bruchteil vor dem Anfang oder dem Ende zeigt keinen Pfeil', () => {
  const row = rowOf(12);
  const end = row.content - 700;
  assert.deepEqual(Rows.reach(at(0.6, 700, row)), { back: false, forward: true });
  assert.deepEqual(Rows.reach(at(end - 0.6, 700, row)), { back: true, forward: false });
  assert.equal(Rows.reach(at(1.5, 700, row)).back, true);
});

test('Vor: die angeschnittene Karte steht danach links am Rand der Reihe', () => {
  const row = rowOf(12);
  // 700 breit: Karten 0 bis 3 ganz im Bild (die vierte endet bei 658), die fuenfte beginnt bei 676 und ist angeschnitten
  assert.equal(Rows.target(true, at(0, 700, row), row.cards), 648);
  // der Rand vor der ersten Karte zaehlt nicht zum Weg: die Karte steht bei 28, nicht bei 0
  assert.equal(row.cards[4].start - 648, 28);
});

test('Wie am Mac gemessen (Reihe "Aehnliche Titel", 700 breit): 0, 648, Ende, 648, 0', () => {
  const row = rowOf(12, { tail: 34 }); // Inhalt 1988, Ende 1288
  assert.equal(row.content, 1988);
  const steps = [];
  let offset = 0;
  for (const forward of [true, true, false, false]) {
    offset = Rows.target(forward, at(offset, 700, row), row.cards);
    steps.push(offset);
  }
  assert.deepEqual(steps, [648, 1288, 648, 0]);
});

test('Kein Halt vor dem leeren Rand: bleibt nur der Rand hinter der letzten Karte, geht es gleich ans Ende', () => {
  const row = rowOf(9); // Inhalt 1496, Ende 796 bei 700
  // die fuenfte Karte an den Rand hiesse 648; danach folgte bis zum Ende (796) noch die angeschnittene neunte: ein echter Schritt
  assert.equal(Rows.target(true, at(0, 700, row), row.cards), 648);
  // von 648: die neunte Karte (Kante 1296) laege hinter dem Ende, es bleibt beim Ende
  assert.equal(Rows.target(true, at(648, 700, row), row.cards), 796);
  // Ziel 20 vor dem Ende (weniger als der Rand von 28): gleich ans Ende statt eines Klicks fuer 20 Bildpunkte
  const tight = rowOf(8, { card: 150, gap: 0, pad: 28 }); // Karten 28..1228, Inhalt 1256
  assert.equal(Rows.target(true, at(0, 640, tight), tight.cards), 616); // Ziel waere 600 (fuenfte Karte), Ende 616
});

test('Zurueck: die links versteckte Karte ist danach ganz zu sehen, links steht eine Kartenkante', () => {
  const row = rowOf(12, { tail: 34 });
  const offset = Rows.target(false, at(1288, 700, row), row.cards);
  assert.equal(offset, 648);
  const hidden = row.cards[7]; // die letzte Karte, die bei 1288 links nicht ganz zu sehen war
  assert.ok(hidden.start >= offset && hidden.end <= offset + 700);
  assert.ok(row.cards.some((c) => c.start - 28 === offset));
});

test('Nie mehr als ein Fenster, keine Karte wird uebersprungen (vor und zurueck, mehrere Breiten)', () => {
  for (const viewport of [520, 700, 900, 1330, 1800, 2560]) {
    const row = rowOf(40);
    const end = row.content - viewport;
    let offset = 0;
    let guard = 0;
    while (offset < end - Rows.SLACK) {
      const next = Rows.target(true, at(offset, viewport, row), row.cards);
      assert.ok(next > offset, `vor: Fortschritt bei ${viewport}`);
      assert.ok(next - offset <= viewport, `vor: hoechstens ein Fenster bei ${viewport}`);
      // jede Karte, die vorher rechts nicht ganz zu sehen war, ist danach ganz zu sehen oder liegt noch rechts: keine verschwindet ungesehen nach links
      for (const c of row.cards) if (c.end > offset + viewport + Rows.SLACK) assert.ok(c.start >= next, `vor: Karte uebersprungen bei ${viewport}`);
      offset = next;
      assert.ok(++guard < 100);
    }
    assert.equal(offset, end);
    while (offset > Rows.SLACK) {
      const next = Rows.target(false, at(offset, viewport, row), row.cards);
      assert.ok(next < offset, `zurueck: Fortschritt bei ${viewport}`);
      assert.ok(offset - next <= viewport, `zurueck: hoechstens ein Fenster bei ${viewport}`);
      for (const c of row.cards) if (c.start - 28 < offset - Rows.SLACK) assert.ok(c.end <= next + viewport + Rows.SLACK || c.end <= offset, `zurueck: Karte uebersprungen bei ${viewport}`);
      offset = next;
      assert.ok(++guard < 200);
    }
    assert.equal(offset, 0);
  }
});

test('Eine Karte breiter als das Fenster und eine Reihe ohne Karten: eine Fensterbreite', () => {
  const wide = { cards: [{ start: 28, end: 1228 }, { start: 1246, end: 2446 }], content: 2474 };
  assert.equal(Rows.target(true, at(0, 700, wide), wide.cards), 700);
  // zurueck: erst so weit, dass die Karte rechts nicht wieder uebersteht (ihr Ende am rechten Rand), von dort eine Fensterbreite
  assert.equal(Rows.target(false, at(900, 700, wide), wide.cards), 528);
  assert.equal(Rows.target(false, at(528, 700, wide), wide.cards), 0);
  const bare = { cards: [], content: 3000 };
  assert.equal(Rows.target(true, at(0, 700, bare), bare.cards), 700);
  assert.equal(Rows.target(false, at(500, 700, bare), bare.cards), 0);
  assert.equal(Rows.target(true, at(2000, 700, bare), null), 2300); // begrenzt auf das Ende
});

test('Ein zweiter Klick geht vom Ziel des ersten weiter (Doppelklick: zwei Schritte)', () => {
  const row = rowOf(12, { tail: 34 });
  const first = Rows.target(true, at(0, 700, row), row.cards);
  assert.equal(Rows.target(true, at(first, 700, row), row.cards), 1288);
});

test('Ungeordnete und unbrauchbare Karten stoeren nicht', () => {
  const row = rowOf(12);
  const mixed = [...row.cards].reverse().concat([null, { start: 5, end: 5 }, { start: NaN, end: 10 }]);
  assert.equal(Rows.target(true, at(0, 700, row), mixed), 648);
});

test('Verdecken die Pfeile etwas (Reiter bis an den Rand), zaehlt es als nicht zu sehen und steht nach dem Blaettern frei', () => {
  const row = rowOf(14, { card: 95, gap: 8, pad: 2 }); // Reiter 2..97, 105..200, ... (Folgenliste im Player: 536 breit, Pfeile verdecken 38)
  const view = 536;
  const cover = 38;
  const end = row.content - view;
  // vor: Reiter 5 (517..612) ist angeschnitten, Reiter 4 (414..509) liegt unter dem Pfeil: er steht danach links neben dem Pfeil
  assert.equal(Rows.target(true, at(0, view, row), row.cards, cover), row.cards[4].start - cover);
  assert.equal(Rows.target(true, at(0, view, row), row.cards), row.cards[5].start - 2); // ohne Angabe wie an den Kartenreihen
  // von vorn bis ans Ende und zurueck: jeder Reiter stand einmal frei von den Pfeilen
  for (const forward of [true, false]) {
    let offset = forward ? 0 : end;
    const free = new Set();
    for (let i = 0; i < 10; i++) {
      const from = offset > 1 ? cover : 0;
      const to = offset < end - 1 ? cover : 0;
      row.cards.forEach((c, n) => c.start >= offset + from && c.end <= offset + view - to && free.add(n));
      const next = Rows.target(forward, at(offset, view, row), row.cards, cover);
      assert.ok(Math.abs(next - offset) <= view);
      if (next === offset) break;
      offset = next;
    }
    assert.equal(offset, forward ? end : 0);
    assert.equal(free.size, 14);
  }
});

test('Der gewaehlte Reiter steht ganz im Bild: schon da bleibt die Zeile stehen, sonst rueckt sie nur so weit wie noetig', () => {
  const row = rowOf(20, { card: 95, gap: 8, pad: 46 }); // Reiter 46..141, 149..244, ...; Inhalt 2144
  const tab = (i) => row.cards[i];
  // ganz im Bild (mit dem Rand, in dem der Pfeil liegt): nichts bewegt sich
  assert.equal(Rows.reveal(at(0, 900, row), tab(0), 46), 0);
  assert.equal(Rows.reveal(at(300, 900, row), tab(5), 46), 300);
  // rechts angeschnitten oder weiter rechts: sein Ende steht danach um den Rand vor der rechten Kante, der naechste Reiter schaut heraus
  const right = Rows.reveal(at(0, 900, row), tab(8), 46);
  assert.equal(right, tab(8).end + 46 - 900);
  assert.ok(tab(9).start < right + 900 && tab(9).end > right + 900);
  // links angeschnitten oder weiter links: er steht danach um den Rand hinter der linken Kante
  assert.equal(Rows.reveal(at(700, 900, row), tab(6), 46), tab(6).start - 46);
  assert.equal(Rows.reveal(at(700, 900, row), tab(0), 46), 0);
  // der letzte: nicht weiter als bis ans Ende
  assert.equal(Rows.reveal(at(0, 900, row), tab(19), 46), row.content - 900);
  assert.equal(Rows.reveal(at(0, 900, row), tab(19), 200), row.content - 900);
});

test('Der gewaehlte Reiter: passt alles ins Fenster, keiner da oder breiter als das Fenster', () => {
  const few = rowOf(3, { card: 95, gap: 8, pad: 46 });
  assert.equal(Rows.reveal(at(0, 900, few), few.cards[2], 46), 0);
  assert.equal(Rows.reveal(at(120, 900, rowOf(20)), null, 28), 120);
  const wide = { cards: [{ start: 28, end: 1228 }, { start: 1246, end: 2446 }], content: 2474 };
  assert.equal(Rows.reveal(at(0, 700, wide), wide.cards[1], 28), 1218); // sein Anfang steht am Rand
});

test('Auftritt: 35 ms je Karte, solange hoechstens acht im Bild stehen', () => {
  assert.equal(Rows.rowCards(144, 18, 28, 390), 8); // schmal: es bleibt bei acht
  assert.equal(Rows.rowCards(144, 18, 28, 1324), 8);
  assert.equal(Rows.riseStepMs(8), 35);
  assert.equal(Rows.riseStepMs(3), 35);
});

test('Auftritt: eine breite Reihe braucht nicht laenger (280 ms geteilt durch die Karten im Bild)', () => {
  assert.equal(Rows.rowCards(144, 18, 28, 1330), 9); // ab rund 1330 stehen mehr als acht im Bild
  assert.equal(Rows.rowCards(144, 18, 28, 1800), 11);
  for (const screen of [1330, 1800, 2560, 3840]) {
    const cards = Rows.rowCards(176, 20, 56, screen);
    assert.ok(Math.abs(Rows.riseStepMs(cards) * cards - 280) < 1e-9);
  }
  assert.equal(Rows.rowCards(0, 0, 0, 1000), 8); // ohne Masse: die Vorgabe
});
