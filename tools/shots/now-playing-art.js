// Bild fuer „Laeuft gerade“ von Windows (Apple-App 105.3, src/main/now-playing-art.js): nach dem Laden haengt der Player ein Quadrat von 600 px mit
// dem Logo mittig auf Schwarz als Cover-Spur an mpv (video-add ... albumart), ohne sie auszuwaehlen; einmal je Titel gebaut, bei jedem Laden wieder
// angehaengt; ohne lesbares Bild nichts.
// Mit falschem mpv (Standard) werden Befehl und Datei geprueft; mit echtem mpv (tools\test-shots.ps1 -Names now-playing-art -RealMpv) dazu die Spuren
// von mpv und was Windows unter „Laeuft gerade“ zeigt (tools/smtc-read.ps1).
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { nativeImage } = require('electron');
const { server, items } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  fs.mkdirSync(out, { recursive: true });
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  await ctx.wait(500);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  const player = ctx.player;
  const real = !player.fake;
  console.log(`mpv: ${real ? 'echt' : 'falsch'}`);
  const ev = (js) => player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const log = path.join(os.tmpdir(), `jc-fake-np-${process.pid}.log`);
  const fakeLog = () => (fs.existsSync(log) ? fs.readFileSync(log, 'utf8').trim().split('\n').filter(Boolean).map((l) => JSON.parse(l)) : []);
  const fresh = () => {
    if (real) return;
    fs.rmSync(log, { force: true });
    player.fake.env.FAKE_LOG = log;
  };
  /** Angehaengte Cover: beim falschen mpv die Befehle, beim echten die Bild-Spuren in track-list. */
  const covers = async () => {
    if (!real) return fakeLog().filter((l) => l.cmd === 'video-add').map((l) => ({ file: l.args[0], args: l.args }));
    const list = (await player.mpv?.getProperty('track-list').catch(() => null)) ?? [];
    return list.filter((t) => t.type === 'video' && t.albumart).map((t) => ({ file: t['external-filename'], selected: !!t.selected, image: !!t.image }));
  };
  const play = async (item) => {
    fresh();
    await ctx.run(`window.jc.play({ itemId: '${item.Id}', resume: false, startTicks: 0 })`);
    return waitFor(() => player.state.phase === 'playing', 15000);
  };
  const stop = async () => {
    await ev(`window.player.send({ type: 'close' })`);
    await waitFor(() => !player.mpv && !player.overlay);
    await ctx.wait(400);
  };

  // Logo von „Aurora Protocol“ als PNG (die anderen Bilder des Testservers sind SVG, die weder Electron noch mpv lesen)
  await fetch('http://127.0.0.1:8097/__debug/logo?png=1', { method: 'POST' });
  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol');

  // ---------- 1. Film mit Logo ----------
  check('Wiedergabe startet (Film mit PNG-Logo)', await play(movie), player.state.phase);
  check('Nach dem Laden haengt ein Cover an', await waitFor(async () => (await covers()).length === 1, 6000), JSON.stringify(await covers()));
  const [cover] = await covers();
  const file = cover?.file ?? '';
  if (!real) check('...als Cover-Spur, nicht ausgewaehlt (video-add <Datei> auto Jellycloud "" yes)', JSON.stringify(cover?.args.slice(1)) === JSON.stringify(['auto', 'Jellycloud', '', 'yes']), JSON.stringify(cover?.args));
  else {
    const list = (await player.mpv.getProperty('track-list')) ?? [];
    const main = list.find((t) => t.type === 'video' && !t.albumart);
    check('...mpv fuehrt es als Bild-Spur (albumart), das Video bleibt die gewaehlte Spur', cover?.image && !cover.selected && main?.selected === true, JSON.stringify({ cover, main: main && { id: main.id, selected: main.selected } }));
  }
  check('...im Datenordner unter now-playing, als PNG', /[\\/]now-playing[\\/][0-9a-f]{16}\.png$/.test(file) && fs.existsSync(file), file);
  const img = nativeImage.createFromPath(file);
  const { width, height } = img.getSize();
  check('Quadrat von 600 x 600 Pixeln', width === 600 && height === 600, `${width} x ${height}`);
  const px = img.toBitmap();
  const pixel = (x, y) => [...px.subarray((y * width + x) * 4, (y * width + x) * 4 + 4)];
  check('Ecke schwarz und deckend', JSON.stringify(pixel(5, 5)) === '[0,0,0,255]', JSON.stringify(pixel(5, 5)));
  check('Ganz deckend (kein durchsichtiges Pixel)', (() => { for (let i = 3; i < px.length; i += 4) if (px[i] !== 255) return false; return true; })());
  // Hell = Logo (weisser Balken): sein Bereich muss mittig liegen und 504 px breit sein (8 % Rand je Seite, wie Apple)
  let minX = width;
  let maxX = -1;
  let minY = height;
  let maxY = -1;
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const i = (y * width + x) * 4;
      if (px[i] + px[i + 1] + px[i + 2] > 3 * 128) {
        minX = Math.min(minX, x);
        maxX = Math.max(maxX, x);
        minY = Math.min(minY, y);
        maxY = Math.max(maxY, y);
      }
    }
  }
  const logoW = maxX - minX + 1;
  check('Logo so breit wie das Quadrat ohne Rand (504 px, +-2)', Math.abs(logoW - 504) <= 2, `${logoW} px, x ${minX} bis ${maxX}`);
  check('Logo mittig (waagerecht und senkrecht, +-1 px)', Math.abs((minX + maxX) / 2 - 299.5) <= 1 && Math.abs((minY + maxY) / 2 - 299.5) <= 1, `Mitte ${(minX + maxX) / 2} / ${(minY + maxY) / 2}`);
  fs.copyFileSync(file, path.join(out, 'NP-01-quadrat.png'));
  const builtAt = fs.statSync(file).mtimeMs;

  if (real) {
    // Was Windows zeigt: dieselbe Datei als Bild, Titel des Films, Art Video
    await ctx.wait(1500);
    const shot = path.join(out, 'NP-02-windows.png');
    fs.rmSync(shot, { force: true });
    const r = spawnSync('powershell', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', path.join(__dirname, '..', 'smtc-read.ps1'), '-Save', shot], { encoding: 'utf8', timeout: 30000 });
    const lines = String(r.stdout ?? '').trim().split(/\r?\n/);
    console.log(lines.map((l) => `  smtc: ${l}`).join('\n'));
    const mine = lines.find((l) => /^App: mpv/i.test(l)) ?? '';
    check('Windows: Sitzung von mpv mit dem Titel des Films', mine.includes(movie.Name) && /Art: Video/.test(mine), mine || String(r.stderr ?? '').slice(0, 200));
    check('Windows: das Bild ist genau die Datei des Players', fs.existsSync(shot) && fs.readFileSync(shot).equals(fs.readFileSync(file)), `${fs.existsSync(shot) ? fs.statSync(shot).size : 0} gegen ${fs.statSync(file).size} Bytes`);
  }
  await stop();

  // ---------- 2. Derselbe Titel noch einmal: dieselbe Datei, nicht neu gebaut ----------
  check('Zweite Wiedergabe desselben Films startet', await play(movie));
  check('...das Cover haengt wieder an, dieselbe Datei', await waitFor(async () => (await covers())[0]?.file === file, 6000), JSON.stringify(await covers()));
  check('...nicht neu gebaut (Zeitstempel unveraendert)', fs.statSync(file).mtimeMs === builtAt);
  await stop();

  // ---------- 3. Titel ohne lesbares Bild (SVG): kein Cover ----------
  const other = [...items.values()].find((i) => i.Type === 'Movie' && i.Id !== movie.Id);
  check('Film ohne lesbares Bild startet', await play(other), other?.Name);
  await ctx.wait(2500);
  check('...kein Cover angehaengt', (await covers()).length === 0, JSON.stringify(await covers()));
  await stop();

  await fetch('http://127.0.0.1:8097/__debug/logo?png=0', { method: 'POST' });
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  fs.rmSync(log, { force: true });
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
