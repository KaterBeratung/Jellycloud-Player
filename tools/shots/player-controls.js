// Bedienung des Players im Einzelnen, mit dem mpv-Simulator (JC_DEV=1, JC_FAKE_MPV=1) und echten Maus- und Tastenereignissen im Steuerungs-Fenster:
// Klick neben ein Menue schliesst nur das Menue, Doppelklick auch langsam ohne Pause, gehaltene Tasten, schnelle Lautstaerke, Leertaste auf einem Knopf,
// Menues mit der Tastatur, abgelehnter Wechsel (der Film laeuft weiter), Fehlerbild mit Abmeldung beim Server, Wachhalten nur waehrend der Wiedergabe,
// Vollbild beim Start nur einmal, englische Steuerung vom ersten Bild an.
const path = require('node:path');
const { server, items, state } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(!!ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const BASE = `http://127.0.0.1:${server.address().port}`;
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' });
  await ctx.wait(500);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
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
  const settings = (patch) => ctx.config.updateSettings({ player: patch });
  const before = { ...ctx.config.settings.player };
  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol');
  const start = async (req) => {
    await ctx.run(`window.jc.play(${JSON.stringify({ resume: false, ...req })})`);
    const ok = await waitFor(() => player.state.phase !== 'loading' && player.overlay);
    player.overlay.webContents.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`[${e.level}] ${e.message}`));
    return ok;
  };
  const close = async () => {
    await ev(`window.player.send({ type: 'close' })`);
    await waitFor(() => !player.mpv && !player.overlay);
    await ctx.wait(300);
  };
  const input = (e) => player.overlay.webContents.sendInputEvent(e);
  const move = async (x, y) => {
    input({ type: 'mouseMove', x: Math.round(x), y: Math.round(y) });
    await ctx.wait(50);
  };
  const click = async (x, y, clickCount = 1) => {
    input({ type: 'mouseDown', x: Math.round(x), y: Math.round(y), button: 'left', clickCount });
    input({ type: 'mouseUp', x: Math.round(x), y: Math.round(y), button: 'left', clickCount });
    await ctx.wait(30);
  };
  const down = (keyCode, repeat = false) => input({ type: 'keyDown', keyCode, modifiers: repeat ? ['isAutoRepeat'] : [] });
  const key = async (keyCode, char = false) => {
    down(keyCode);
    if (char) input({ type: 'char', keyCode });
    input({ type: 'keyUp', keyCode });
    await ctx.wait(60);
  };
  const button = (title) => ev(`(() => { const b = [...document.querySelectorAll('.bar button, .errcard button')].find((x) => (x.title || x.textContent).startsWith(${JSON.stringify(title)})); if (!b) return null; const q = b.getBoundingClientRect(); return { x: q.left + q.width / 2, y: q.top + q.height / 2, off: b.disabled }; })()`);
  const press = async (title) => {
    const b = await button(title);
    await move(b.x, b.y);
    await click(b.x, b.y);
  };
  const menu = () => ev(`!!document.querySelector('.pop')`);
  const paused = () => !!player.state.paused;
  const show = async () => {
    await move(400, 300);
    await move(430, 320);
  };

  // ---------- 1) Klicks auf dem Bild ----------
  await settings({ fullscreenOnPlay: false, preventSleep: true });
  check('Ein Film laeuft', (await start({ itemId: movie.Id, startTicks: 300 * 1e7 })) && player.state.phase === 'playing', player.state.phase);
  check('Der Bildschirm bleibt wach, solange er laeuft', player._sleepId != null);
  await show();
  check('Der Kapitel-Knopf steht da und ist bedienbar', (await button('Kapitel'))?.off === false);
  await press('Geschwindigkeit');
  check('Das Menue "Geschwindigkeit" ist offen', await waitFor(menu, 2000));
  await ctx.capture(path.join(out, 'PC-01-menue.png'), player.overlay);
  await move(420, 260);
  await click(420, 260);
  await ctx.wait(500);
  check('Klick neben das Menue schliesst nur das Menue, der Film laeuft weiter', !(await menu()) && !paused());
  await click(420, 260);
  check('Der naechste Klick haelt an', await waitFor(paused, 2000));
  check('In der Pause darf der Bildschirm ausgehen', await waitFor(() => player._sleepId == null, 1500));
  await click(420, 260);
  check('...und noch einer spielt weiter', await waitFor(() => !paused() && player._sleepId != null, 2000));
  const full = () => player.host.isFullScreen();
  await click(420, 260);
  await click(420, 260, 2);
  check('Doppelklick schaltet das Vollbild, ohne anzuhalten', (await waitFor(full, 3000)) && !paused());
  await ctx.wait(700);
  await click(420, 260);
  await ctx.wait(360); // langsamer als die Wartezeit des ersten Klicks, schneller als die Doppelklick-Zeit von Windows
  const between = paused();
  await click(420, 260, 2);
  check('Ein langsamer Doppelklick auch: die Pause des ersten Klicks nimmt der zweite zurueck', between && (await waitFor(() => !full() && !paused(), 3000)), `dazwischen ${between ? 'Pause' : 'keine Pause'}, danach Vollbild ${full()}, Pause ${paused()}`);
  await ctx.wait(700);

  // ---------- 2) Tasten ----------
  await show();
  down('Space');
  for (let i = 0; i < 5; i++) down('Space', true);
  input({ type: 'keyUp', keyCode: 'Space' });
  await ctx.wait(700);
  check('Die gehaltene Leertaste schaltet nur einmal um', paused());
  await key('Space');
  check('...ein neuer Druck spielt weiter', await waitFor(() => !paused(), 2000));
  down('F');
  for (let i = 0; i < 4; i++) down('F', true);
  input({ type: 'keyUp', keyCode: 'F' });
  await ctx.wait(900);
  check('"F" gehalten: einmal Vollbild, kein Flackern', full());
  await key('F');
  await waitFor(() => !full(), 3000);
  await ctx.wait(500);
  const small = ctx.config.settings.player.seekSmall;
  const at = player.state.position;
  down('Right');
  for (let i = 0; i < 3; i++) down('Right', true);
  input({ type: 'keyUp', keyCode: 'Right' });
  check('Pfeil rechts gehalten springt weiter und weiter', await waitFor(() => player.state.position >= at + 4 * small - 0.5, 3000), `${at.toFixed(1)} -> ${player.state.position.toFixed(1)} s, je ${small} s`);

  const volume = () => player.state.volume;
  const loud = volume();
  for (let i = 0; i < 6; i++) down('Down', i > 0);
  input({ type: 'keyUp', keyCode: 'Down' });
  check('Sechs schnelle Schritte leiser sind sechs Schritte', await waitFor(() => volume() === loud - 30, 2000), `${loud} -> ${volume()}`);
  await key('M');
  check('"M" schaltet stumm', await waitFor(() => player.state.mute, 2000));
  await key('Up');
  check('Lauter hebt die Stummschaltung auf', await waitFor(() => !player.state.mute && volume() === loud - 25, 2000), `stumm ${player.state.mute}, ${volume()}`);
  const wheel = (deltaY) => input({ type: 'mouseWheel', x: 430, y: 320, deltaX: 0, deltaY, canScroll: true });
  for (let i = 0; i < 6; i++) wheel(10);
  await ctx.wait(400);
  check('Touchpad: viele kleine Bewegungen des Rads ergeben einen Schritt', volume() === loud - 20, `${volume()}`);
  await ctx.wait(400);
  for (let i = 0; i < 4; i++) wheel(120);
  check('Mausrad: vier Rasten sind vier Schritte', await waitFor(() => volume() === loud, 2000), `${volume()}`);

  // Leertaste auf einem Knopf, den die Tastatur erreicht hat
  await ev(`document.querySelector('.seek').focus()`);
  await key('Tab');
  for (let i = 0; i < 12 && (await ev(`document.activeElement?.title`)) !== 'Stumm'; i++) await key('Tab');
  await key('Space', true);
  check('Leertaste auf dem Knopf "Stumm" drueckt ihn und haelt nicht an', (await waitFor(() => player.state.mute, 2000)) && !paused(), await ev(`document.activeElement?.title`));
  await key('M');
  await key('A');
  const inMenu = () => ev(`(() => { const p = document.querySelector('.pop'); const b = document.activeElement; return p?.contains(b) ? [...p.querySelectorAll('button')].filter((x) => x.offsetParent && !x.disabled).indexOf(b) : -1; })()`);
  const first = await inMenu();
  await key('Down');
  const second = await inMenu();
  check('"A" oeffnet "Ton und Untertitel" mit dem Fokus darin, Pfeil runter geht zur naechsten Zeile statt leiser zu stellen', first >= 0 && second === first + 1 && volume() === loud, `${first} -> ${second}`);
  await key('Escape');
  check('Escape schliesst das Menue, der Player bleibt', (await waitFor(async () => !(await menu()), 1500)) && !!player.mpv && player.state.phase === 'playing');

  // ---------- 3) Der Server lehnt einen Wechsel ab: der Film laeuft weiter ----------
  const host = new URL(BASE).host;
  const stream = player.cur.res.url;
  await debug(`down?host=${host}&on=1`);
  await ev(`window.player.send({ type: 'quality', mbps: 4 })`);
  const told = await waitFor(() => player.state.notice?.kind === 'unchanged', 20000);
  await ctx.wait(300);
  check('Andere Qualitaet, der Server ist weg: der Film laeuft weiter, ein Hinweis nennt den Grund', told && player.state.phase === 'playing' && player.cur.res.url === stream && !!player.state.notice.detail, `${player.state.phase} ${player.state.notice?.detail}`);
  check('...das Menue nennt weiter die alte Qualitaet', (player.state.quality?.mbps ?? 0) === 0, `${player.state.quality?.mbps}`);
  await show();
  await ctx.capture(path.join(out, 'PC-02-abgelehnt.png'), player.overlay);
  await debug('down?clear=1');

  // ---------- 4) Fehlerbild ----------
  state.log.length = 0;
  player.mpv.proc.kill();
  check('mpv stuerzt ab: Fehlerbild', await waitFor(() => player.state.phase === 'error', 5000), player.state.error);
  await ctx.wait(600);
  const card = await ev(`(() => { const c = document.querySelector('.errcard'); const bar = getComputedStyle(document.querySelector('.bar')); return { open: !c.hidden, role: c.getAttribute('role'), title: c.querySelector('#err-title')?.textContent, buttons: [...c.querySelectorAll('button')].map((b) => b.textContent), focus: c.contains(document.activeElement), bar: bar.visibility === 'hidden' || +bar.opacity < 0.05 || bar.display === 'none' }; })()`);
  check('Es nennt den Grund, "Schliessen" hat den Fokus, die Leiste ist weg', card.open && card.role === 'alertdialog' && card.title === 'Wiedergabe nicht möglich' && card.buttons.length === 1 && card.focus && card.bar, JSON.stringify(card));
  await ctx.capture(path.join(out, 'PC-03-fehler.png'), player.overlay);
  check('Der Server erfaehrt die Stelle sofort, nicht erst beim Schliessen', state.log.some((l) => l.at === '/Sessions/Playing/Stopped'), JSON.stringify(state.log.map((l) => l.at)));
  check('Im Fehlerbild darf der Bildschirm ausgehen', player._sleepId == null);
  await key('Enter', true);
  check('Eingabetaste schliesst den Player', await waitFor(() => !player.mpv && !player.overlay, 5000));
  await ctx.wait(500);

  // ---------- 5) Vollbild beim Start: einmal, nicht bei jeder Folge ----------
  await settings({ fullscreenOnPlay: true });
  const episode = [...items.values()].find((i) => i.Type === 'Episode' && i.IndexNumber === 1);
  await start({ itemId: episode.Id });
  check('Einstellung "Vollbild beim Start": die Wiedergabe beginnt im Vollbild', await waitFor(full, 4000));
  await ctx.wait(700);
  await key('F');
  await waitFor(() => !full(), 3000);
  await waitFor(() => player.state.next, 5000);
  await key('N');
  check('Die naechste Folge laeuft', await waitFor(() => player.cur?.item.Id !== episode.Id && player.state.phase === 'playing', 8000));
  await ctx.wait(1200);
  check('...im Fenster, wie der Nutzer es zuletzt wollte', !full());
  await close();
  await settings({ fullscreenOnPlay: before.fullscreenOnPlay, preventSleep: before.preventSleep });

  // ---------- 6) Englische Steuerung vom ersten Bild an ----------
  await ctx.run(`window.jc.setSettings({ language: 'en' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(1500);
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  await waitFor(() => player.overlay && !player.overlay.webContents.isLoading(), 5000);
  const words = await ev(`({ lang: document.documentElement.lang, back: document.querySelector('.top .round')?.getAttribute('aria-label'), titles: [...document.querySelectorAll('.cluster .ibtn')].map((b) => b.title) })`);
  check('Englisch: Sprache und Beschriftungen stehen, bevor der erste Stand kommt', words.lang === 'en' && words.back === 'Back' && words.titles.includes('Chapters') && !words.titles.some((w) => /Kapitel|Folgen|Stumm/.test(w)), JSON.stringify(words));
  await waitFor(() => player.state.phase === 'playing');
  await close();
  await ctx.run(`window.jc.setSettings({ language: 'de' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(800);

  check('Keine Konsolenfehler im Player', errors.length === 0, errors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
