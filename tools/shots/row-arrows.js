// Pfeile der Kartenreihen (Apple 147.2) und Auftritt der Karten (147.1), mit dem Mock-Server auf Port 8948 und echten Mausereignissen:
//  - ohne Zeiger kein Pfeil; mit dem Zeiger auf der Reihe nur der in die Richtung, in die es weitergeht; am Anfang und am Ende nimmt der fehlende keinen Klick
//  - ein Klick blaettert an Kartenkanten: die angeschnittene Karte steht danach links am Rand der Reihe, zurueck ebenso; keine Karte wird uebersprungen
//  - ein Doppelklick geht zwei Schritte (der zweite Klick geht vom Ziel des ersten weiter)
//  - "Bewegung reduzieren": ohne Gleiten
//  - Besetzung: dieselben Pfeile, mittig auf dem Foto; passt die Reihe ins Fenster, gibt es keinen
//  - Auftritt: 35 ms je Karte, in einem breiten Fenster 280 ms geteilt durch die Karten im Bild
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/row-arrows.js
const path = require('node:path');
const { server, items } = require('../mock-server');
const Rows = require('../../src/shared/card-rows');

module.exports = async (ctx) => {
  let pass = 0;
  let fail = 0;
  const check = (name, ok, detail = '') => {
    if (ok) pass++;
    else fail++;
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const consoleErrors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level >= 3) consoleErrors.push(`${e.message} (${e.sourceId}:${e.lineNumber})`);
  });
  const PORT = 8948;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });

  // Besetzung mit vielen Personen (die Reihe laeuft ueber das Fenster hinaus) und, an einem zweiten Titel, mit wenigen
  const paper = [...items.values()].find((i) => i.Name === 'Paper Moons');
  const few = [...items.values()].find((i) => i.Type === 'Movie' && i.Id !== paper.Id);
  paper.People = [...paper.People, ...Array.from({ length: 18 }, (_, i) => ({ Name: `Nebenrolle ${i + 1}`, Type: 'Actor', Role: `Figur ${i + 1}` }))];

  ctx.win.setContentSize(1280, 860);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  // Kein Trailer und kein Weiterschalten des Banners: nichts bewegt die Seite waehrend der Messung
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false }, appearance: { heroAutoplay: false } }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(1800);

  const wc = ctx.win.webContents;
  const move = (x, y) => wc.sendInputEvent({ type: 'mouseMove', x: Math.round(x), y: Math.round(y) });
  const press = async (x, y, clickCount = 1) => {
    wc.sendInputEvent({ type: 'mouseDown', x: Math.round(x), y: Math.round(y), button: 'left', clickCount });
    await ctx.wait(30);
    wc.sendInputEvent({ type: 'mouseUp', x: Math.round(x), y: Math.round(y), button: 'left', clickCount });
  };
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    if (ready) await waitFor(ready, 9000);
    await ctx.wait(900);
  };

  // Messung einer Reihe: Versatz, Kanten der Karten (aus dem Layout), Lage und Zustand der Pfeile
  await ctx.run(`window.__rowState = (sel) => {
    const row = document.querySelector(sel);
    const s = row.querySelector('.scroller');
    const kids = [...s.children];
    const base = kids[0].offsetParent === s ? 0 : s.offsetLeft + s.clientLeft;
    const arrow = (side) => {
      const a = row.querySelector('.arrow.' + side);
      const cs = getComputedStyle(a);
      const r = a.getBoundingClientRect();
      const x = r.left + r.width / 2;
      const y = r.top + r.height / 2;
      return { off: a.classList.contains('off'), opacity: +cs.opacity, events: cs.pointerEvents, x, y, size: r.width, hit: document.elementFromPoint(x, y) === a || a.contains(document.elementFromPoint(x, y)) };
    };
    const sr = s.getBoundingClientRect();
    return {
      offset: s.scrollLeft, viewport: s.clientWidth, content: s.scrollWidth, top: sr.top, bottom: sr.bottom,
      cards: kids.map((c) => ({ start: c.offsetLeft - base, end: c.offsetLeft - base + c.offsetWidth })),
      left: arrow('left'), right: arrow('right'), step: s.style.getPropertyValue('--rise-step'), delay3: kids[3] ? getComputedStyle(kids[3]).animationDelay : ''
    };
  }; true`);
  const stateOf = (sel) => ctx.run(`window.__rowState(${JSON.stringify(sel)})`);
  /** Wartet, bis die Reihe steht (viermal derselbe Versatz), und gibt ihren Stand zurueck. */
  const settled = async (sel) => {
    let last = NaN;
    let same = 0;
    for (let i = 0; i < 90 && same < 4; i++) {
      const v = await ctx.run(`document.querySelector(${JSON.stringify(sel)} + ' .scroller').scrollLeft`);
      same = Math.abs(v - last) < 0.01 ? same + 1 : 0;
      last = v;
      await ctx.wait(60);
    }
    return stateOf(sel);
  };
  const extent = (s, offset = s.offset) => ({ offset, viewport: s.viewport, content: s.content });
  const lead = (s) => s.cards[0].start;
  const near = (a, b, tol = 1.5) => Math.abs(a - b) <= tol;
  /** Steht an der Randlinie der Reihe eine Kartenkante? */
  const edgeAtLead = (s) => s.cards.some((c) => near(c.start - s.offset, lead(s)));
  const whole = (s) => s.cards.map((c, i) => (c.start >= s.offset - 1.5 && c.end <= s.offset + s.viewport + 1.5 ? i : -1)).filter((i) => i >= 0);
  /** Zeiger auf die Reihe, unter die Karten (dort hebt sich keine Karte, die Reihe gilt aber als beruehrt). */
  const hoverRow = async (sel) => {
    const s = await stateOf(sel);
    move(640, s.bottom - 8);
    await ctx.wait(450);
    return stateOf(sel);
  };
  const clickArrow = async (sel, side, times = 1) => {
    const s = await stateOf(sel);
    move(s[side].x, s[side].y);
    await ctx.wait(350);
    for (let i = 0; i < times; i++) {
      await press(s[side].x, s[side].y, i + 1);
      if (i < times - 1) await ctx.wait(70);
    }
  };

  // ---------- Startseite: eine Reihe mit vielen Karten ----------
  await go('#/home', `document.querySelectorAll('.home .row .scroller').length >= 2`);
  await ctx.run(`(() => {
    const row = [...document.querySelectorAll('.home .row')].find((r) => { const s = r.querySelector('.scroller'); return s && s.querySelector('.card.poster') && s.scrollWidth - s.clientWidth > 1500; });
    row.dataset.t = 'home';
    row.scrollIntoView({ block: 'center', behavior: 'instant' });
  })()`);
  await ctx.wait(500);
  const H = '[data-t="home"]';
  move(640, 70);
  await ctx.wait(450);
  let s = await stateOf(H);
  check('Ohne Zeiger auf der Reihe ist kein Pfeil zu sehen', s.left.opacity === 0 && s.right.opacity === 0, `links ${s.left.opacity}, rechts ${s.right.opacity}`);
  check('Die Reihe hat ihren Abstand fuer den Auftritt: 35 ms je Karte bei 1280 Breite', s.step === '35.0ms' && s.delay3 === '0.105s', `--rise-step ${s.step}, dritte Karte ${s.delay3}`);

  s = await hoverRow(H);
  check('Mit dem Zeiger auf der Reihe: am Anfang nur der Pfeil nach rechts', s.right.opacity === 1 && !s.right.off && s.left.off && s.left.opacity === 0 && s.left.events === 'none', JSON.stringify({ l: s.left, r: s.right }));
  check('Der Pfeil ist ein runder Knopf von 44 px, mittig auf dem Bild der Karte', near(s.right.size, 44, 0.6) && near(s.right.y, s.top + 24 + (176 * 1.5) / 2, 3), `${s.right.size} px, Mitte ${s.right.y.toFixed(1)}, Bild ${(s.top + 24 + 132).toFixed(1)}`);
  await clickArrow(H, 'right', 0); // nur hinfahren
  await ctx.capture(path.join(out, 'row-arrows-home.png'));

  // Ein Klick nach rechts
  const seen = new Set(whole(s));
  let want = Rows.target(true, extent(s), s.cards);
  const cut = s.cards.findIndex((c) => c.end > s.offset + s.viewport + 1);
  await clickArrow(H, 'right');
  let after = await settled(H);
  check('Klick nach rechts: die angeschnittene Karte steht danach links am Rand der Reihe', near(after.offset, want) && near(after.cards[cut].start - after.offset, lead(after)), `Versatz ${after.offset}, erwartet ${want}, Karte ${cut} bei ${(after.cards[cut].start - after.offset).toFixed(1)}, Rand ${lead(after)}`);
  check('Nicht mehr als ein Fenster weit', after.offset - s.offset <= s.viewport + 1, `${after.offset - s.offset} von ${s.viewport}`);
  check('Danach gibt es beide Pfeile', !after.left.off && !after.right.off && after.left.opacity === 1 && after.right.opacity === 1, JSON.stringify({ l: after.left.opacity, r: after.right.opacity }));
  whole(after).forEach((i) => seen.add(i));

  // Doppelklick: zwei Schritte
  s = after;
  want = Rows.target(true, extent(s, Rows.target(true, extent(s), s.cards)), s.cards);
  await clickArrow(H, 'right', 2);
  after = await settled(H);
  check('Doppelklick: der zweite Klick geht vom Ziel des ersten weiter (zwei Schritte)', near(after.offset, want) && after.offset - s.offset > s.viewport * 0.9, `Versatz ${after.offset}, erwartet ${want}, vorher ${s.offset}`);
  // Den uebersprungenen Zwischenstand rechnen wir fuer die Vollstaendigkeit mit (er war waehrend der Bewegung im Bild)
  whole({ ...s, offset: Rows.target(true, extent(s), s.cards) }).forEach((i) => seen.add(i));
  whole(after).forEach((i) => seen.add(i));

  // Bis ans Ende
  for (let i = 0; i < 8 && !after.right.off; i++) {
    await clickArrow(H, 'right');
    after = await settled(H);
    whole(after).forEach((n) => seen.add(n));
  }
  const end = after.content - after.viewport;
  check('Am Ende der Reihe: der Pfeil nach rechts ist fort und nimmt keinen Klick an', near(after.offset, end) && after.right.off && after.right.opacity === 0 && after.right.events === 'none' && !after.right.hit, `Versatz ${after.offset} von ${end}, ${JSON.stringify(after.right)}`);
  check('Keine Karte wurde uebersprungen: jede stand einmal ganz im Bild', seen.size === after.cards.length, `${seen.size} von ${after.cards.length}`);

  // Zurueck
  s = after;
  want = Rows.target(false, extent(s), s.cards);
  await clickArrow(H, 'left');
  after = await settled(H);
  check('Klick nach links: links steht wieder eine Kartenkante, hoechstens ein Fenster weit', near(after.offset, want) && edgeAtLead(after) && s.offset - after.offset <= s.viewport + 1, `Versatz ${after.offset}, erwartet ${want}`);
  for (let i = 0; i < 8 && !after.left.off; i++) {
    await clickArrow(H, 'left');
    after = await settled(H);
  }
  check('Am Anfang der Reihe: der Pfeil nach links ist fort', after.offset === 0 && after.left.off && after.left.opacity === 0 && after.left.events === 'none', `Versatz ${after.offset}`);

  // "Bewegung reduzieren": der Klick springt, statt zu gleiten
  await ctx.reducedMotion(true);
  await ctx.wait(200);
  s = await stateOf(H);
  want = Rows.target(true, extent(s), s.cards);
  await clickArrow(H, 'right');
  await ctx.wait(90);
  const jumped = await ctx.run(`document.querySelector('${H} .scroller').scrollLeft`);
  check('"Bewegung reduzieren": der Klick blaettert ohne Gleiten', near(jumped, want), `nach 90 ms bei ${jumped}, Ziel ${want}`);
  await ctx.reducedMotion(false);
  await ctx.wait(200);

  // ---------- Besetzung ----------
  await go(`#/item/${paper.Id}`, `document.querySelectorAll('.detail .cast-row .person').length >= 20`);
  await ctx.run(`(() => { const row = document.querySelector('.detail .cast-row'); row.dataset.t = 'cast'; row.scrollIntoView({ block: 'center', behavior: 'instant' }); })()`);
  await ctx.wait(600);
  const C = '[data-t="cast"]';
  move(640, 70);
  await ctx.wait(450);
  s = await stateOf(C);
  check('Besetzung: ohne Zeiger kein Pfeil', s.left.opacity === 0 && s.right.opacity === 0);
  s = await hoverRow(C);
  const avatar = await ctx.run(`(() => { const r = document.querySelector('${C} .person .avatar').getBoundingClientRect(); return { y: r.top + r.height / 2, h: r.height }; })()`);
  check('Besetzung: mit dem Zeiger der Pfeil nach rechts, mittig auf dem Foto', s.right.opacity === 1 && s.left.off && near(s.right.y, avatar.y, 1.5), `Pfeil ${s.right.y.toFixed(1)}, Foto ${avatar.y.toFixed(1)} (${avatar.h} px)`);
  await clickArrow(C, 'right', 0);
  await ctx.capture(path.join(out, 'row-arrows-cast.png'));
  want = Rows.target(true, extent(s), s.cards);
  const castSeen = new Set(whole(s));
  await clickArrow(C, 'right');
  after = await settled(C);
  check('Besetzung: ein Klick blaettert an die naechste Person am Rand der Reihe', near(after.offset, want) && after.offset > 0 && (edgeAtLead(after) || near(after.offset, after.content - after.viewport)), `Versatz ${after.offset}, erwartet ${want}`);
  whole(after).forEach((i) => castSeen.add(i));
  for (let i = 0; i < 8 && !after.right.off; i++) {
    await clickArrow(C, 'right');
    after = await settled(C);
    whole(after).forEach((n) => castSeen.add(n));
  }
  check('Besetzung: bis ans Ende, keine Person uebersprungen', after.right.off && castSeen.size === after.cards.length, `${castSeen.size} von ${after.cards.length}`);

  await go(`#/item/${few.Id}`, `document.querySelectorAll('.detail .cast-row .person').length >= 2`);
  await ctx.run(`(() => { const row = document.querySelector('.detail .cast-row'); row.dataset.t = 'few'; row.scrollIntoView({ block: 'center', behavior: 'instant' }); })()`);
  await ctx.wait(600);
  s = await hoverRow('[data-t="few"]');
  check('Passt die Reihe ins Fenster, gibt es keinen Pfeil', s.content <= s.viewport + 1 && s.left.off && s.right.off && s.left.opacity === 0 && s.right.opacity === 0, `Inhalt ${s.content}, Fenster ${s.viewport}`);

  // ---------- Auftritt in einem breiten Fenster ----------
  ctx.win.setContentSize(1900, 860);
  await ctx.wait(700);
  const width = await ctx.run('innerWidth');
  if (width < 1700) {
    console.log(`SKIP  Auftritt in einem breiten Fenster: das Fenster wird hier nur ${width} breit`);
  } else {
    await go('#/home', `document.querySelectorAll('.home .row .scroller').length >= 2`);
    await ctx.run(`(() => { const row = [...document.querySelectorAll('.home .row')].find((r) => r.querySelector('.scroller .card.poster')); row.dataset.t = 'wide'; })()`);
    s = await stateOf('[data-t="wide"]');
    const card = s.cards[0].end - s.cards[0].start;
    const gap = s.cards[1].start - s.cards[0].end;
    const cards = Math.max(8, Math.ceil((s.viewport - lead(s)) / (card + gap)));
    check('Breites Fenster: mehr als acht Karten im Bild, der Abstand ist 280 ms geteilt durch ihre Zahl', cards > 8 && s.step === `${(280 / cards).toFixed(1)}ms` && near(parseFloat(s.delay3) * 1000, (3 * 280) / cards, 0.6), `${cards} Karten bei ${width}, --rise-step ${s.step}, dritte Karte ${s.delay3}`);
  }

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
