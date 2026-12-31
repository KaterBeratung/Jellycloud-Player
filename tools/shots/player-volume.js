// Lautstaerkeleiste des Players (Apple 151.260): Pfeiltasten, Mausrad und "M" klappen die Leiste am Lautsprecher auf. Ist die Bedienung ausgeblendet, steht nur
// sie da; nach 3 s geht sie, beim Ziehen nicht, beim Laden und ueber "Naechste Folge" kommt sie nicht. Die Fuellung gleitet (bei "Bewegung reduzieren" springt
// sie). Mit dem mpv-Simulator (JC_DEV=1, JC_FAKE_MPV=1) und Ereignissen im Steuerungs-Fenster.
const path = require('node:path');
const { server, items } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(!!ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const BASE = `http://127.0.0.1:${server.address().port}`;
  await ctx.wait(500);
  ctx.config.updateSettings({ player: { pauseScreen: false, volume: 100, muted: false, fullscreenOnPlay: false, wheelAction: 'volume' } });
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);

  const player = ctx.player;
  const errors = [];
  const ev = (js) => player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(50);
    }
    return false;
  };
  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol');
  const input = (e) => player.overlay.webContents.sendInputEvent(e);
  const move = async (x, y) => {
    input({ type: 'mouseMove', x: Math.round(x), y: Math.round(y) });
    await ctx.wait(60);
  };
  const key = (k) => ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: ${JSON.stringify(k)}, bubbles: true }))`);
  const wheel = (deltaY) => input({ type: 'mouseWheel', x: 430, y: 320, deltaX: 0, deltaY, canScroll: true });
  // Was zu sehen ist: Deckkraft mit allen Vorfahren
  const look = () =>
    ev(`(() => {
      const seen = (sel, pseudo) => {
        let el = document.querySelector(sel);
        let o = pseudo ? +getComputedStyle(el, pseudo).opacity : 1;
        for (; el && el !== document.documentElement; el = el.parentElement) o *= +getComputedStyle(el).opacity;
        return Math.round(o * 100) / 100;
      };
      const root = document.getElementById('ui');
      const input = document.querySelector('.vol-slider input');
      return {
        shown: root.classList.contains('vol-shown'), only: root.classList.contains('vol-only'), ui: root.classList.contains('ui-on'),
        slider: Math.round(document.querySelector('.vol-slider').getBoundingClientRect().width),
        volume: seen('.vol-slider input'), capsule: seen('.vol', '::before'), play: seen('.transport .ibtn.big'), glass: seen('.transport', '::before'),
        right: seen('.cluster:not(.transport) .ibtn'), seek: seen('.seek'), title: seen('.titles'), value: +input.value,
        level: Math.round(parseFloat(input.style.getPropertyValue('--fill')) * 1.3),
        flash: document.querySelector('.flash.show')?.textContent ?? '', said: document.querySelector('#ui > [role="status"].sr-only').textContent,
        icon: document.querySelector('.vol .ibtn').title
      };
    })()`);
  const gone = (s) => s.volume === 0 && s.play === 0 && s.seek === 0 && s.right === 0;
  const alone = (s) => s.shown && s.only && !s.ui && s.volume === 1 && s.capsule === 1 && s.slider >= 100 && s.play === 0 && s.glass === 0 && s.right === 0 && s.seek === 0 && s.title === 0;
  const hidden = () => waitFor(async () => !(await look()).ui && gone(await look()), 8000);
  const start = async () => {
    await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false, startTicks: ${300 * 1e7} })`);
    const ok = await waitFor(() => player.state.phase === 'playing' && player.overlay);
    player.overlay.webContents.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`[${e.level}] ${e.message}`));
    return ok;
  };
  /** Stellt die Lautstaerke, ohne die Leiste zu holen. */
  const set = async (value) => {
    await ev(`window.player.send({ type: 'volume', value: ${value} })`);
    await waitFor(() => player.state.volume === value);
    await ctx.wait(700);
  };
  /** Drueckt die Taste `times` mal und schreibt die Fuellung je Bild mit. */
  const record = (k, times, ms = 700) =>
    ev(`new Promise((done) => {
      const input = document.querySelector('.vol-slider input');
      const t0 = performance.now();
      const seen = [];
      for (let i = 0; i < ${times}; i++) window.dispatchEvent(new KeyboardEvent('keydown', { key: '${k}', bubbles: true }));
      const tick = () => {
        seen.push([Math.round(performance.now() - t0), parseFloat(input.style.getPropertyValue('--fill')) * 1.3]);
        if (performance.now() - t0 < ${ms}) requestAnimationFrame(tick); else done(seen);
      };
      requestAnimationFrame(tick);
    })`);

  // ---------- 1) Bedienung ausgeblendet ----------
  check('Ein Film laeuft', await start());
  check('Die Bedienung blendet sich aus', await hidden(), JSON.stringify(await look()));
  await ctx.capture(path.join(out, 'PL-01-ohne-bedienung.png'), player.overlay);
  await key('ArrowDown');
  await ctx.wait(600);
  let s = await look();
  check('Pfeil runter: nur die Lautstaerkeleiste steht an ihrem Platz, Knoepfe, Zeitleiste und Kopf bleiben weg', alone(s) && player.state.volume === 95 && s.value === 95, JSON.stringify(s));
  check('...statt der Meldung "Lautstaerke 95 %" sagt sie den Stand nur noch den Bildschirmlesern', s.flash === '' && s.said === 'Lautstärke 95 %', JSON.stringify([s.flash, s.said]));
  await ctx.capture(path.join(out, 'PL-02-nur-lautstaerke.png'), player.overlay);
  await ctx.wait(1800);
  await key('ArrowDown');
  await ctx.wait(1900);
  check('Ein neuer Druck beginnt die 3 s neu', (await look()).shown);
  await ctx.wait(1700);
  s = await look();
  check('3 s nach der letzten Aenderung ist sie weg, ohne dass die Bedienung aufscheint', !s.shown && !s.only && !s.ui && gone(s) && s.capsule === 0, JSON.stringify(s));
  check('...der Film laeuft weiter', !player.state.paused);

  // ---------- 2) Mausrad und stumm ----------
  wheel(-120);
  await ctx.wait(600);
  s = await look();
  check('Mausrad bei ausgeblendeter Bedienung: ebenfalls nur die Leiste', alone(s) && player.state.volume === 85, `${player.state.volume} ${JSON.stringify(s)}`);
  await key('M');
  await ctx.wait(700);
  s = await look();
  check('"M": stumm, die Leiste ist leer und der Knopf bietet "Ton einschalten"', player.state.mute && s.value === 0 && s.level === 0 && s.icon === 'Ton einschalten' && s.said === 'Stumm' && alone(s), JSON.stringify(s));
  await ctx.capture(path.join(out, 'PL-03-stumm.png'), player.overlay);
  await key('M');
  await ctx.wait(700);
  s = await look();
  check('...noch einmal "M": der alte Stand ist wieder da', !player.state.mute && s.value === 85, JSON.stringify(s));

  // ---------- 3) Die Bedienung kommt dazu ----------
  await move(400, 300);
  await move(430, 320);
  await ctx.wait(600);
  s = await look();
  check('Eine Mausbewegung holt die ganze Bedienung dazu', s.ui && !s.only && s.play === 1 && s.seek === 1 && s.right === 1 && s.glass === 1 && s.capsule === 0, JSON.stringify(s));
  await hidden();
  await ctx.wait(400);

  // ---------- 4) Bedienung sichtbar, sie geht vor der Leiste ----------
  await move(400, 300);
  await move(430, 320);
  await ctx.wait(1500);
  await key('ArrowUp');
  await ctx.wait(500);
  s = await look();
  check('Bei sichtbarer Bedienung klappt nur die Leiste am Lautsprecher auf', s.ui && s.shown && !s.only && s.slider >= 100 && s.play === 1 && s.right === 1, JSON.stringify(s));
  await ctx.capture(path.join(out, 'PL-04-mit-bedienung.png'), player.overlay);
  await waitFor(async () => !(await look()).ui, 4000);
  await ctx.wait(400);
  s = await look();
  check('Blendet die Bedienung aus, waehrend die Leiste noch steht, bleibt sie allein', alone(s), JSON.stringify(s));
  await ctx.wait(1500);
  s = await look();
  check('...und geht dann auch', !s.shown && gone(s), JSON.stringify(s));

  // ---------- 5) Die Fuellung gleitet ----------
  await set(100);
  await key('ArrowUp');
  await ctx.wait(600);
  await set(100);
  const path6 = await record('ArrowDown', 6);
  const values = path6.map(([, v]) => v);
  const between = values.filter((v) => v > 71 && v < 99).length;
  const arrived = path6.find(([, v]) => Math.abs(v - 70) < 0.3)?.[0];
  check('Sechs Schritte leiser: die Fuellung gleitet ohne Sprung und ohne Ueberschwingen ans Ziel', between >= 5 && values.every((v, i) => v >= 69.99 && (i === 0 || v <= values[i - 1] + 0.01)) && Math.abs(values.at(-1) - 70) < 0.01, `${between} Zwischenstaende, am Ziel nach ${arrived} ms, ${values.slice(0, 8).map((v) => Math.round(v)).join(' ')}`);
  check('...in rund einer Drittelsekunde (Antwortzeit 0,29 s)', arrived >= 200 && arrived <= 520, `${arrived} ms`);

  // ---------- 6) Ziehen haelt sie fest ----------
  await move(400, 300);
  await move(430, 320);
  await ctx.wait(400);
  await key('ArrowUp');
  await ctx.wait(400);
  const box = await ev(`(() => { const r = document.querySelector('.vol-slider input').getBoundingClientRect(); return { x: r.left, y: r.top + r.height / 2, w: r.width }; })()`);
  const at = (frac) => ({ x: Math.round(box.x + box.w * frac), y: Math.round(box.y) });
  await move(at(0.5).x, at(0.5).y);
  input({ type: 'mouseDown', ...at(0.5), button: 'left', clickCount: 1 });
  await ctx.wait(100);
  input({ type: 'mouseMove', ...at(0.2), button: 'left', modifiers: ['leftButtonDown'] });
  await ctx.wait(100);
  s = await look();
  check('Beim Ziehen folgt die Fuellung dem Zeiger sofort', Math.abs(s.value - 26) <= 6 && Math.abs(s.level - s.value) <= 1, JSON.stringify(s));
  await ctx.wait(3600);
  check('...und die Leiste geht nicht, solange gezogen wird', (await look()).shown);
  input({ type: 'mouseUp', ...at(0.2), button: 'left', clickCount: 1 });
  await ctx.wait(1500);
  check('Losgelassen beginnen die 3 s', (await look()).shown);
  await ctx.wait(2200);
  check('...dann ist auch hier Schluss', !(await look()).shown);
  await ev('document.activeElement?.blur()');
  await move(430, 320); // weg von der Leiste: unter dem Zeiger bliebe die Bedienung stehen

  // ---------- 7) Bewegung reduzieren ----------
  await set(100);
  await ctx.reducedMotion(true, player.overlay.webContents);
  await waitFor(() => ev(`document.documentElement.dataset.anim === 'reduced'`), 2500);
  await hidden();
  const jumped = await record('ArrowDown', 4, 300);
  check('"Bewegung reduzieren": die Fuellung steht sofort am Ziel', jumped.every(([, v]) => Math.abs(v - 80) < 0.01), jumped.slice(0, 4).map(([, v]) => Math.round(v)).join(' '));
  s = await look();
  check('...die Leiste blendet nur ein (kein Schieben, die Breite steht sofort)', s.only && s.slider >= 100 && (await ev(`getComputedStyle(document.querySelector('.bar')).transform`)) === 'none', JSON.stringify(s));
  await ctx.reducedMotion(false, player.overlay.webContents);
  await ctx.wait(3600);

  // ---------- 8) Nicht ueber "Naechste Folge", nicht im Fehlerbild ----------
  player._push({ upnext: { next: { id: movie.Id, label: 'S1 · E2', title: 'Weiter' }, ends: Date.now() + 60000, total: 60, inCredits: false } });
  await ctx.wait(600);
  await key('ArrowDown');
  wheel(120);
  await ctx.wait(500);
  s = await look();
  check('Ueber "Naechste Folge" kommt keine Leiste', !s.shown && !s.only && s.volume === 0 && s.flash === '', JSON.stringify(s));
  player._push({ upnext: null });
  await ctx.wait(400);
  await key('ArrowDown');
  await ctx.wait(400);
  check('...danach wieder', (await look()).shown);
  player._push({ upnext: { next: { id: movie.Id, label: 'S1 · E2', title: 'Weiter' }, ends: Date.now() + 60000, total: 60, inCredits: false } });
  await ctx.wait(600);
  s = await look();
  check('Kommt "Naechste Folge", waehrend sie steht, geht sie sofort', !s.shown && s.volume === 0, JSON.stringify(s));
  player._push({ upnext: null });
  await ctx.wait(400);
  player.mpv.proc.kill();
  await waitFor(() => player.state.phase === 'error', 5000);
  await ctx.wait(400);
  await key('ArrowUp');
  await ctx.wait(400);
  s = await look();
  check('Im Fehlerbild kommt keine Leiste', !s.shown && s.volume === 0, JSON.stringify(s));
  await ev(`window.player.send({ type: 'close' })`);
  await waitFor(() => !player.mpv && !player.overlay);

  check('Keine Konsolenfehler im Player', errors.length === 0, errors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
