// Trefferpruefung von Windows (JC_DEV=1, JC_FAKE_MPV=1): Was am oberen Rand anklickbar aussieht, muss Windows auch fuer Inhalt halten. Ziehflaechen (-webkit-app-region: drag)
// zaehlen als Fensterrahmen: ein Knopf, ueber dem eine liegt, bekommt keinen Klick, gleich was in der Seite oben liegt. Weder element.click() noch sendInputEvent merken das,
// beide gehen an Windows vorbei (bis 1.2.143 lag das Profil unter einer, neben "Laeuft gerade" auch das Cast-Zeichen). Gefragt wird mit WM_NCHITTEST, ohne die Maus anzufassen.
const { spawn } = require('node:child_process');
const { screen } = require('electron');
const { server, items } = require('../mock-server');

const HELPER = `
Add-Type -TypeDefinition 'using System; using System.Runtime.InteropServices; public class H {
  [DllImport("user32.dll")] public static extern IntPtr SendMessage(IntPtr h, uint m, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr c); }'
[H]::SetProcessDpiAwarenessContext([IntPtr](-4)) | Out-Null
[Console]::Out.WriteLine('ready')
while (($line = [Console]::In.ReadLine()) -ne $null) {
  $n = $line -split ' '
  $r = for ($i = 1; $i -lt $n.Count; $i += 2) { [long][H]::SendMessage([IntPtr][long]$n[0], 0x84, [IntPtr]::Zero, [IntPtr](((([int]$n[$i + 1]) -band 0xFFFF) -shl 16) -bor (([int]$n[$i]) -band 0xFFFF))) }
  [Console]::Out.WriteLine($r -join ' ')
}`;

/** Ein PowerShell fuer alle Fragen: ask([{ x, y }]) in Bildpunkten des Bildschirms, Antwort je Punkt 1 = Inhalt, 2 = Ziehflaeche, sonst Rand oder Fensterknopf. */
function hitTester(hwnd) {
  const ps = spawn('powershell', ['-NoProfile', '-NonInteractive', '-Command', HELPER], { stdio: ['pipe', 'pipe', 'inherit'] });
  const waiting = [];
  let buffer = '';
  ps.stdout.on('data', (d) => {
    buffer += d;
    for (let i; (i = buffer.indexOf('\n')) >= 0; buffer = buffer.slice(i + 1)) waiting.shift()?.(buffer.slice(0, i).trim());
  });
  const line = () => new Promise((r) => waiting.push(r));
  const ready = line();
  return {
    async ask(points) {
      await ready;
      if (!points.length) return [];
      ps.stdin.write(`${hwnd} ${points.map((p) => `${p.x} ${p.y}`).join(' ')}\n`);
      return (await line()).split(' ').map(Number);
    },
    end: () => ps.kill()
  };
}

/** Alles Bedienbare am oberen Rand mit Punkten, an denen es in der Seite wirklich oben liegt; dazu die freie Leiste links und rechts von allem. */
const TARGETS = `(() => {
  const all = [...document.querySelectorAll('a[href], button, input, select, textarea, [role="menuitem"], [role="option"], [role="slider"]')];
  const name = (e) => e.getAttribute('aria-label') || e.title || e.textContent.trim().slice(0, 40) || e.className;
  return all.flatMap((e) => {
    const r = e.getBoundingClientRect();
    if (e.disabled || r.width < 1 || r.top > 110 || r.bottom < 0) return [];
    const points = [];
    for (const fx of [0, 0.25, 0.5, 0.75, 1]) for (const fy of [0, 0.5, 1]) {
      const x = r.left + 3 + fx * (r.width - 6);
      const y = r.top + 3 + fy * (r.height - 6);
      if (document.elementFromPoint(x, y)?.closest('a[href], button, input, select, textarea, [role="menuitem"], [role="option"], [role="slider"]') === e) points.push({ x, y });
    }
    return points.length ? [{ name: name(e), points }] : [];
  });
})()`;

module.exports = async (ctx) => {
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(60);
    }
    return false;
  };
  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(() => ctx.run(`!!document.querySelector('.hero-slide.active')`));
  const tester = hitTester(ctx.win.getNativeWindowHandle().readBigUInt64LE(0).toString());
  const toScreen = ({ x, y }) => {
    const b = ctx.win.getContentBounds();
    return screen.dipToScreenPoint({ x: Math.round(b.x + x), y: Math.round(b.y + y) });
  };

  /** Welche Punkte von etwas Bedienbarem Windows nicht fuer Inhalt haelt, je Element ein Eintrag. */
  async function blocked() {
    await ctx.wait(260); // die Ziehflaechen meldet Chromium mit dem naechsten Bild
    const targets = await ctx.run(TARGETS);
    const codes = await tester.ask(targets.flatMap((t) => t.points.map(toScreen)));
    let i = 0;
    const bad = targets.map((t) => ({ name: t.name, codes: t.points.map(() => codes[i++]) })).filter((t) => t.codes.some((c) => c !== 1));
    return { count: targets.length, bad: bad.map((t) => `${t.name}: ${t.codes.filter((c) => c !== 1).length}/${t.codes.length} [${[...new Set(t.codes)]}]`) };
  }
  const report = {};
  const look = async (where) => (report[where] = await blocked());
  /** Punkte der Kapsel, die zu keinem Knopf gehoeren: die Luecken zwischen ihnen und ihr Rand oben und unten zaehlen mit */
  const DEAD = `(() => {
    const [from, to, pill] = ['.nav-link', '.who', '.navpill'].map((s) => document.querySelector(s).getBoundingClientRect());
    const dead = [];
    for (const y of [pill.top + 2, pill.top + pill.height / 2, pill.bottom - 2]) for (let x = Math.ceil(from.left + 12); x < to.right - 12; x += 2) if (!document.elementFromPoint(x, y)?.closest('.nav-link, .tool')) dead.push([Math.round(x), Math.round(y)]);
    return dead;
  })()`;
  const dead = [];
  const noDead = async (where) => dead.push(...(await ctx.run(DEAD)).map((at) => `${where} ${at}`));
  const sizes = [920, 1000, 1100, 1280, 1600];

  const playing = (on) => ctx.run(`(() => { const p = document.querySelector('.toolpill'); p.querySelector('.now-playing')?.remove(); if (${on}) p.prepend(Object.assign(document.createElement('button'), { className: 'tool now-playing', title: 'Läuft gerade' })); })()`);
  for (const width of sizes) {
    ctx.win.setContentSize(width, 760);
    await waitFor(() => ctx.run(`innerWidth === ${width}`), 2000);
    for (const on of [false, true]) {
      await playing(on);
      await look(`Leiste ${width}${on ? ', laeuft' : ''}`);
      await noDead(`${width}${on ? ' laeuft' : ''}`);
    }
    await playing(false);
  }
  // ---------- was sonst noch am oberen Rand steht ----------
  ctx.win.setContentSize(1280, 760);
  ctx.updater._publish({ status: 'available', version: '9.9.99' });
  for (const where of ['home', 'movies', 'shows', 'requests', 'search', 'settings', 'admin', 'notifications']) {
    await ctx.run(`location.hash = '#/${where}'`);
    await ctx.wait(700);
    await look(`Seite ${where}`);
    await noDead(where);
  }
  const film = [...items.values()].find((i) => i.Type === 'Movie');
  await ctx.run(`location.hash = '#/item/${film.Id}'`);
  await ctx.wait(900);
  await look('Detailseite');
  await noDead('Detailseite');
  await ctx.run(`location.hash = '#/home'`);
  await ctx.wait(700);
  ctx.win.setContentSize(920, 620);
  await ctx.wait(300);
  /** Die freie Leiste links von der Kapsel und der Streifen darueber: 2 = daran laesst sich das Fenster ziehen, 1 = der Klick kommt in der Seite an */
  const free = async () => {
    await ctx.wait(260);
    return (await tester.ask([{ x: 60, y: 64 }, { x: 460, y: 12 }].map(toScreen))).join();
  };
  const drag = { ruhig: await free() };
  const close = () => ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))`);
  await ctx.run(`document.querySelector('.who').click()`);
  await ctx.wait(400);
  await look('Profilmenue');
  drag.menue = await free();
  await close();
  await ctx.run(`document.querySelector('.gcast-btn').click()`);
  await ctx.wait(400);
  await look('Geraeteliste');
  await close();
  await ctx.wait(250);
  await ctx.run(`import('./js/notices-panel.js').then((m) => m.showNotices())`);
  await ctx.wait(500);
  await look('Mitteilungen');
  await close();
  await ctx.wait(250);
  await ctx.run(`import('./js/ui.js').then((m) => void m.openMenu(document.querySelector('.card'), Array.from({ length: 24 }, (_, i) => ({ id: 'm' + i, label: 'Eintrag ' + i })), { at: { x: 300, y: 400 }, columns: false, maxHeight: 640, onPick() {} }))`);
  await ctx.wait(400);
  await look('Menue am Zeiger, bis oben');
  await close();
  await ctx.wait(250);
  await ctx.run(`import('./js/views/quick-connect.js').then((m) => void m.openQuickConnect({ onSignedOut() {} }))`);
  await ctx.wait(900);
  await look('Quick Connect');
  await close();
  await ctx.wait(500);
  await look('Danach wieder die Leiste');
  drag.danach = await free();
  for (const [where, r] of Object.entries(report)) check(`${where}: ${r.count} Bedienelemente, jedes ueberall anklickbar`, r.count > 0 && !r.bad.length, r.bad.join(' | '));
  check('Kein Punkt der Kapsel ist tot, auch nicht zwischen den Reitern', !dead.length, `${dead.length}: ${dead.slice(0, 6).join(', ')}`);
  check('Am freien Platz der Leiste laesst sich das Fenster ziehen; bei offenem Menue schliesst ein Klick dort das Menue', drag.ruhig === '2,2' && drag.menue === '1,1' && drag.danach === '2,2', JSON.stringify(drag));

  // ---------- waehrend das Poster ausblendet und die Detailseite auftritt ----------
  ctx.win.setContentSize(1280, 760);
  await ctx.wait(300);
  const wc = ctx.win.webContents;
  const click = (p, modifiers = []) => {
    wc.sendInputEvent({ type: 'mouseMove', ...p });
    for (const type of ['mouseDown', 'mouseUp']) wc.sendInputEvent({ type, ...p, modifiers, button: 'left', clickCount: 1 });
  };
  const spot = (js, down = 0.5) => ctx.run(`(() => { const r = (${js}).getBoundingClientRect(); return { x: Math.round(r.left + r.width / 2), y: Math.round(r.top + r.height * ${down}) }; })()`);
  const flying = () => ctx.run(`document.documentElement.matches(':active-view-transition')`);
  await ctx.run(`addEventListener('click', (e) => (window.__hit = !!e.target.closest('#view')), true)`);
  const atPoster = async () => {
    await ctx.run(`location.hash = '#/movies'`);
    await waitFor(() => ctx.run(`!!document.querySelector('.library .card img.loaded')`));
    await ctx.wait(500);
    return spot(`document.querySelector('.library .card .thumb')`, 0.2); // in der Mitte erscheint beim Zeigen "Abspielen"
  };
  const toFilm = async () => {
    const poster = await atPoster();
    click(poster);
    await waitFor(async () => /^#\/item\//.test(await ctx.run('location.hash')) && (await flying()), 2000);
    await ctx.wait(120);
    return poster;
  };
  const poster = await toFilm();
  await ctx.run(`window.__hit = null`);
  const during = await flying();
  click(poster);
  await waitFor(() => ctx.run(`window.__hit !== null`), 1000);
  const hit = await ctx.run('window.__hit');
  check('Klick auf ein Poster: solange es ausblendet, trifft ein zweiter Klick an derselben Stelle nicht die neue Seite', during && hit === false, JSON.stringify([during, hit]));
  await ctx.wait(700);
  await toFilm();
  const again = await flying();
  click(await spot(`document.querySelector('.nav-link[href="#/shows"]')`));
  await ctx.wait(400);
  check('...die Kopfleiste nimmt ihren Klick an', again && (await ctx.run('location.hash')) === '#/shows', JSON.stringify([again, await ctx.run('location.hash')]));
  await ctx.wait(700);
  click(await atPoster(), ['control']);
  await ctx.wait(200);
  const stayed = (await ctx.run('location.hash')) === '#/movies';
  click(await spot(`document.querySelector('.nav-link[href="#/shows"]')`));
  await waitFor(() => ctx.run(`location.hash === '#/shows'`), 1000);
  check('Strg+Klick auf ein Poster merkt nichts fuer den naechsten Seitenwechsel vor', stayed && !(await flying()), JSON.stringify([stayed, await flying()]));

  // ---------- das Mausrad laeuft beim Klick auf das Profil noch nach ----------
  await ctx.wait(500);
  const roll = async (times) => {
    for (let i = 0; i < times; i++) {
      wc.sendInputEvent({ type: 'mouseWheel', x: 300, y: 500, deltaX: 0, deltaY: -20, canScroll: true });
      await ctx.wait(40);
    }
  };
  const menuOpen = () => ctx.run(`!!document.querySelector('.menu:not(.closing)')`);
  for (const [name, button] of [['Profil', '.who'], ['Cast-Zeichen', '.gcast-btn']]) {
    await roll(4);
    click(await spot(`document.querySelector('${button}')`));
    await roll(8);
    check(`Laeuft das Mausrad beim Klick noch nach, bleibt offen, was unter der Kopfleiste aufgeht: ${name}`, await menuOpen());
  }
  tester.end();
  server.close();
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  if (pass !== results.length) process.exitCode = 1;
};