// Sprungknoepfe des Players wie in der Apple-App (Build 146.3), mit dem mpv-Simulator (JC_DEV=1, JC_FAKE_MPV=1): je Sprung dreht der Pfeilkreis des
// Knopfes einmal in Pfeilrichtung, die Zahl bleibt stehen. Geprueft mit echten Mausereignissen im Steuerungs-Fenster: Klick zurueck und vor (Sprung um die
// eingestellte Weite, eine Drehung gegen bzw. mit dem Uhrzeigersinn), die Zahl steht waehrenddessen still, ein zweiter Klick waehrend der Drehung haengt eine
// weitere an (der Winkel laeuft nie zurueck), J und L drehen mit, die Pfeiltasten (kleiner Sprung) nicht, eine andere Sprungweite wechselt nur die Zahl,
// "Bewegung reduzieren": keine Drehung, der Kreis blendet kurz ab. Laesst das Bild der neuen Stelle auf sich warten (FAKE_SEEK_MS), erscheint nach einem
// Augenblick der Kreisel, und die Zeit steht solange.
const path = require('node:path');
const { server, items } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(!!ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const PORT = 8949;
  await new Promise((r) => server.listen(PORT, '127.0.0.1', r));
  await ctx.wait(500);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:${PORT}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);

  const player = ctx.player;
  const errors = [];
  const ev = (js) => player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(40);
    }
    return false;
  };
  const cfg = (p) => ctx.config.updateSettings({ player: p });
  const big0 = ctx.config.settings.player.seekBig;
  const movie = [...items.values()].find((i) => i.Type === 'Movie');

  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', startTicks: ${300 * 1e7}, resume: false })`);
  check('Wiedergabe eines Films ab 300 s', await waitFor(() => player.state.phase === 'playing'));
  player.overlay.webContents.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`[${e.level}] ${e.message}`));
  const wc = player.overlay.webContents;
  const move = async (x, y) => {
    wc.sendInputEvent({ type: 'mouseMove', x: Math.round(x), y: Math.round(y) });
    await ctx.wait(50);
  };
  const click = async (x, y) => {
    wc.sendInputEvent({ type: 'mouseDown', x: Math.round(x), y: Math.round(y), button: 'left', clickCount: 1 });
    wc.sendInputEvent({ type: 'mouseUp', x: Math.round(x), y: Math.round(y), button: 'left', clickCount: 1 });
  };
  const key = async (keyCode) => {
    wc.sendInputEvent({ type: 'keyDown', keyCode });
    wc.sendInputEvent({ type: 'keyUp', keyCode });
    await ctx.wait(60);
  };
  // Die zwei Knoepfe: 0 = zurueck, 1 = vor. Winkel aus der berechneten Drehung, Lage eines Punkts auf dem Pfeilkreis und der Zahl im Fenster.
  const probe = (i) =>
    ev(`(() => {
      const b = document.querySelectorAll('.ibtn.jump')[${i}];
      const g = b.querySelector('svg > g');
      const r = (e) => { const q = e.getBoundingClientRect(); return [q.left, q.top, q.width, q.height].map((v) => Math.round(v * 10) / 10); };
      const cs = getComputedStyle(g);
      return { angle: cs.rotate === 'none' ? 0 : parseFloat(cs.rotate), style: g.style.rotate, opacity: parseFloat(cs.opacity), ring: ((p) => { const q = p.getPointAtLength(0).matrixTransform(p.getScreenCTM()); return [q.x, q.y].map((v) => Math.round(v * 10) / 10); })(g.firstChild), text: r(b.querySelector('text')), number: b.querySelector('text').textContent, title: b.title, anims: g.getAnimations().length };
    })()`);
  const centre = (i) => ev(`(() => { const q = document.querySelectorAll('.ibtn.jump')[${i}].getBoundingClientRect(); return { x: q.left + q.width / 2, y: q.top + q.height / 2 }; })()`);
  const same = (a, b, tol = 0.6) => a.every((v, k) => Math.abs(v - b[k]) <= tol);
  /** Winkel alle 40 ms, bis er steht (oder 1,5 s um sind). */
  const follow = async (i) => {
    const angles = [];
    const texts = [];
    for (let n = 0; n < 38; n++) {
      const p = await probe(i);
      angles.push(p.angle);
      texts.push(p.text);
      if (n > 3 && angles[n] === angles[n - 1] && angles[n] === angles[n - 2]) break;
      await ctx.wait(40);
    }
    return { angles, texts };
  };

  // Steuerung einblenden (Mausbewegung) und die Knoepfe finden
  await move(400, 300);
  await move(420, 320);
  check('Die Steuerung ist eingeblendet', await waitFor(() => ev(`document.querySelector('.ui-on') !== null`), 3000));
  const count = await ev(`document.querySelectorAll('.ibtn.jump').length`);
  const rest = [await probe(0), await probe(1)];
  check('Zwei Sprungknoepfe mit Pfeilkreis und Zahl, in Ruhe ohne Drehung', count === 2 && rest.every((p) => p.angle === 0 && p.number === String(big0)), JSON.stringify(rest.map((p) => [p.angle, p.number, p.title])));

  // ---------- 1) Klick zurueck: Sprung, eine Drehung gegen den Uhrzeigersinn, die Zahl steht ----------
  const back = await centre(0);
  await move(back.x, back.y);
  const pos0 = player.state.position;
  await click(back.x, back.y);
  const run1 = await follow(0);
  await ctx.capture(path.join(out, 'J-01-zurueck.png'), player.overlay);
  check(`Klick auf "zurueck" springt um ${big0} s`, await waitFor(() => Math.abs(player.state.position - (pos0 - big0)) < 2.5, 3000), `${pos0?.toFixed(1)} -> ${player.state.position?.toFixed(1)} s`);
  const mid1 = run1.angles.filter((a) => a < -5 && a > -355);
  check('Der Pfeilkreis dreht einmal gegen den Uhrzeigersinn (0 bis -360 Grad, mit Zwischenwerten)', run1.angles.at(-1) === -360 && mid1.length >= 2 && run1.angles.every((a, k) => k === 0 || a <= run1.angles[k - 1] + 0.01), JSON.stringify(run1.angles.map((a) => Math.round(a))));
  check('Die Zahl bleibt dabei stehen', run1.texts.every((t) => same(t, rest[0].text)), JSON.stringify([rest[0].text, run1.texts[2]]));
  const end1 = await probe(0);
  check('Danach steht der Pfeilkreis wieder, wie er stand', same(end1.ring, rest[0].ring), JSON.stringify([rest[0].ring, end1.ring]));
  check('Der andere Knopf dreht nicht mit', (await probe(1)).angle === 0);

  // ---------- 2) Die Drehung ist im Bild zu sehen (Pfeilspitze liegt mittendrin woanders) ----------
  await click(back.x, back.y);
  await ctx.wait(110);
  const during = await probe(0);
  await ctx.capture(path.join(out, 'J-02-mitten-in-der-drehung.png'), player.overlay);
  check('Mitten in der Drehung liegt sein Punkt woanders', during.angle < -365 && during.angle > -715 && !same(during.ring, rest[0].ring, 1), JSON.stringify({ angle: Math.round(during.angle), ring: during.ring }));
  await follow(0);

  // ---------- 3) Zwei Klicks kurz nacheinander: die zweite Drehung haengt an ----------
  const pos2 = player.state.position;
  const before3 = (await probe(0)).angle;
  await click(back.x, back.y);
  await ctx.wait(140);
  await click(back.x, back.y);
  const run3 = await follow(0);
  check('Zwei schnelle Klicks: zwei Drehungen, der Winkel laeuft nie zurueck', run3.angles.at(-1) === before3 - 720 && run3.angles.every((a, k) => k === 0 || a <= run3.angles[k - 1] + 0.01), JSON.stringify(run3.angles.map((a) => Math.round(a))));
  check('...und zwei Spruenge', await waitFor(() => Math.abs(player.state.position - (pos2 - 2 * big0)) < 3.5, 3000), `${pos2?.toFixed(1)} -> ${player.state.position?.toFixed(1)} s`);

  // ---------- 4) Vor: mit dem Uhrzeigersinn ----------
  const fwd = await centre(1);
  await move(fwd.x, fwd.y);
  const pos4 = player.state.position;
  await click(fwd.x, fwd.y);
  const run4 = await follow(1);
  check(`Klick auf "vor" springt um ${big0} s und dreht mit dem Uhrzeigersinn`, run4.angles.at(-1) === 360 && run4.angles.every((a, k) => k === 0 || a >= run4.angles[k - 1] - 0.01) && (await waitFor(() => Math.abs(player.state.position - (pos4 + big0)) < 2.5, 3000)), JSON.stringify(run4.angles.map((a) => Math.round(a))));

  // ---------- 5) Tastatur: J und L sind die Sprungknoepfe, die Pfeiltasten (kleiner Sprung) nicht ----------
  await move(400, 300);
  const b5 = (await probe(0)).angle;
  const f5 = (await probe(1)).angle;
  await key('L');
  const flashL = await ev(`(() => { const f = document.querySelector('.flash'); return f?.classList.contains('show') ? f.textContent : ''; })()`);
  await follow(1);
  await key('J');
  await follow(0);
  check('L und J springen und drehen den passenden Knopf, die Meldung nennt den Sprung', (await probe(1)).angle === f5 + 360 && (await probe(0)).angle === b5 - 360 && flashL === `+${big0} s`, JSON.stringify([flashL, (await probe(0)).angle, (await probe(1)).angle]));
  await key('Right');
  await ctx.wait(300);
  check('Pfeil rechts (kleiner Sprung) dreht keinen Knopf', (await probe(1)).angle === f5 + 360 && (await probe(0)).angle === b5 - 360);

  // ---------- 6) "Bewegung reduzieren": keine Drehung, der Kreis blendet kurz ab ----------
  await ctx.reducedMotion(true, wc);
  check('Das Overlay folgt der Systemeinstellung (data-anim reduced)', await waitFor(async () => (await ev(`document.documentElement.dataset.anim`)) === 'reduced', 2000));
  await move(back.x, back.y);
  const calm0 = await probe(0);
  const pos7 = player.state.position;
  await click(back.x, back.y);
  await ctx.wait(90);
  const calm1 = await probe(0);
  await ctx.capture(path.join(out, 'J-03-reduziert.png'), player.overlay);
  check('Reduziert: der Sprung kommt, der Kreis dreht nicht und blendet nur ab', calm1.angle === calm0.angle && calm1.style === calm0.style && calm1.anims === 1 && calm1.opacity < 0.95 && (await waitFor(() => Math.abs(player.state.position - (pos7 - big0)) < 2.5, 3000)), JSON.stringify({ angle: calm1.angle, opacity: calm1.opacity, anims: calm1.anims }));
  await ctx.wait(400);
  const calm2 = await probe(0);
  check('...und steht danach wieder voll da', calm2.opacity === 1 && calm2.anims === 0, JSON.stringify({ opacity: calm2.opacity, anims: calm2.anims }));
  await ctx.reducedMotion(false, wc);
  await ev(`window.player.send({ type: 'close' })`);
  await waitFor(() => !player.mpv && !player.overlay);
  await ctx.wait(500);

  // ---------- 7) Andere Sprungweite (Einstellungen > Wiedergabe): Zahl, Hinweistext und Sprung folgen, der Kreis dreht wie sonst ----------
  cfg({ seekBig: 30 });
  player.fake.env.FAKE_SEEK_MS = '2000';
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', startTicks: ${300 * 1e7}, resume: false })`);
  check('Wiedergabe mit Sprungweite 30 s', await waitFor(() => player.state.phase === 'playing'));
  player.overlay.webContents.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`[${e.level}] ${e.message}`));
  const wc2 = player.overlay.webContents;
  wc2.sendInputEvent({ type: 'mouseMove', x: 400, y: 300 });
  await ctx.wait(60);
  wc2.sendInputEvent({ type: 'mouseMove', x: 420, y: 320 });
  await waitFor(() => ev(`document.querySelector('.ui-on') !== null`), 3000);
  const wide = [await probe(0), await probe(1)];
  check('Die Knoepfe zeigen 30 und nennen sie, in Ruhe ohne Drehung', wide.every((p) => p.number === '30' && /30/.test(p.title) && p.angle === 0), JSON.stringify(wide.map((p) => [p.number, p.title])));
  check('Die Zahl sitzt weiter mittig im Kreis', Math.abs(wide[0].text[0] + wide[0].text[2] / 2 - (rest[0].text[0] + rest[0].text[2] / 2)) < 0.8, JSON.stringify([rest[0].text, wide[0].text]));
  const fwd2 = await centre(1);
  wc2.sendInputEvent({ type: 'mouseMove', x: Math.round(fwd2.x), y: Math.round(fwd2.y) });
  await ctx.wait(60);
  const waiting = () => ev(`({ spinner: parseFloat(getComputedStyle(document.querySelector('.spinner')).opacity), at: Number(document.querySelector('[aria-valuenow]').getAttribute('aria-valuenow')), text: document.querySelector('.status').textContent })`);
  await waitFor(async () => (await waiting()).spinner < 0.05, 3000); // der Kreisel vom Laden ist weg
  const pos6 = player.state.position;
  const clicked = Date.now();
  wc2.sendInputEvent({ type: 'mouseDown', x: Math.round(fwd2.x), y: Math.round(fwd2.y), button: 'left', clickCount: 1 });
  wc2.sendInputEvent({ type: 'mouseUp', x: Math.round(fwd2.x), y: Math.round(fwd2.y), button: 'left', clickCount: 1 });
  await waitFor(() => ev(`!!document.querySelector('.waits')`), 1000); // das Overlay weiss vom Sprung
  await ctx.wait(60);
  const soon = await waiting();
  const run6 = await follow(1);
  check('Der Klick springt um 30 s und dreht den Kreis einmal', run6.angles.at(-1) === 360 && (await waitFor(() => Math.abs(player.state.position - (pos6 + 30)) < 2.5, 3000)), `${pos6?.toFixed(1)} -> ${player.state.position?.toFixed(1)} s`);
  await ctx.capture(path.join(out, 'J-04-dreissig.png'), player.overlay);
  await ctx.wait(Math.max(0, 1500 - (Date.now() - clicked)));
  const late = await waiting();
  check('Das Bild laesst zwei Sekunden auf sich warten: erst nach einem Augenblick der Kreisel, ohne Text, und die Zeit steht am Ziel', soon.spinner < 0.05 && late.spinner > 0.95 && !late.text && Math.abs(late.at - (pos6 + 30)) < 1, JSON.stringify([soon, late, pos6 + 30]));
  await waitFor(() => !player.state.buffering, 3000);
  await ctx.wait(500);
  const after = await waiting();
  check('Ist es da, geht der Kreisel, und die Zeit laeuft von dort weiter', after.spinner < 0.05 && after.at >= late.at && after.at - late.at <= 2, JSON.stringify(after));
  delete player.fake.env.FAKE_SEEK_MS;
  await ev(`window.player.send({ type: 'close' })`);
  await waitFor(() => !player.mpv && !player.overlay);
  cfg({ seekBig: big0 });

  check('Keine Konsolenfehler im Player', errors.length === 0, errors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
