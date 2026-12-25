// Hintergrundton aus dem Artwork: nur Detailseiten nehmen ihn auf (die uebrigen Seiten haben seit 1.2.3 den Ambient Glow, glow-look.js), abschaltbar.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/ambient-look.js
const path = require('node:path');
const { server } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  await ctx.wait(500);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(100);
    }
    return false;
  };

  // Der Browser gibt gemischte Farben als color(srgb ...) aus: fuer den Vergleich beide Werte ueber ein Canvas in Bytes umrechnen
  const read = () =>
    ctx.run(`(() => {
      const toBytes = (css) => { const c = document.createElement('canvas'); c.width = c.height = 1; const x = c.getContext('2d', { willReadFrequently: true }); x.fillStyle = css; x.fillRect(0, 0, 1, 1); return Array.from(x.getImageData(0, 0, 1, 1).data.slice(0, 3)); };
      const probe = document.createElement('div'); probe.style.background = 'var(--bg)'; document.body.append(probe);
      const base = toBytes(getComputedStyle(probe).backgroundColor); probe.remove();
      const s = getComputedStyle(document.documentElement);
      return { amt: s.getPropertyValue('--tint-amt').trim(), tint: s.getPropertyValue('--tint').trim(), bg: toBytes(getComputedStyle(document.body).backgroundColor), base };
    })()`);
  const same = (a, b) => a.every((v, i) => Math.abs(v - b[i]) <= 1);
  const plain = (s) => s.amt === '0%' && same(s.bg, s.base);
  const share = (percent) => (s) => s.amt === percent && !same(s.bg, s.base);
  const tinted = share('7%'); // AMOLED (Standard) bleibt fast schwarz
  const say = (s) => `${s.amt}, ${s.bg} gegen ${s.base}`;
  /** Oeffnet eine Seite und wartet, bis der Ton passt und steht: er blendet 1,1 s lang ueber und laeuft beim Aufbau grosser Seiten spaeter an. */
  const show = async (hash, ready, fits) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    await waitFor(ready);
    const end = Date.now() + 6000;
    let last = await read();
    for (;;) {
      await ctx.wait(300);
      const s = await read();
      if ((fits(s) && s.tint === last.tint && same(s.bg, last.bg)) || Date.now() > end) return s;
      last = s;
    }
  };
  const detail = `!!document.querySelector('.page.detail .detail-title, .page.detail .detail-logo')`;
  const home = `!!document.querySelector('.page.home .hero-slide.active')`;

  ctx.win.setContentSize(1280, 800);
  await ctx.wait(600);
  let s = await show('#/home', home, plain);
  check('Start: kein Ton aus dem Bild, dort leuchtet der Ambient Glow', plain(s), say(s));

  // Jeder Titel in seiner Farbe (der Mock vergibt sie aus dem Namen)
  const hrefs = await ctx.run(`[...new Set([...document.querySelectorAll('.rows a.card[href^="#/item/"]')].map((a) => a.getAttribute('href')))].slice(0, 4)`);
  const tints = [];
  for (const href of hrefs) {
    s = await show(href, detail, tinted);
    tints.push(s.tint);
    if (tints.length === 1) {
      check('Detailseite: getoent (AMOLED 7 %)', tinted(s), say(s));
      await ctx.capture(path.join(out, 'A-detail.png'));
    }
  }
  const nums = (c) => (c.match(/\d+/g) ?? []).map(Number);
  const spread = Math.max(0, ...tints.flatMap((a) => tints.flatMap((b) => nums(a).map((n, k) => Math.abs(n - nums(b)[k])))));
  check('Verschiedene Titel, verschiedene Toene', tints.length === 4 && spread >= 20, `${tints.join(' | ')}, groesster Unterschied eines Kanals ${spread}`);

  s = await show('#/home', home, plain);
  check('Zurueck auf dem Start: der Ton ist fort', plain(s), say(s));
  await show(hrefs[0], detail, tinted);
  const library = await ctx.run(`document.querySelectorAll('.nav-link')[1].getAttribute('href')`);
  s = await show(library, `!!document.querySelector('.page.library .card')`, plain);
  check('Bibliothek: der Ton ist fort', plain(s), say(s));

  // Abschalten in den Einstellungen
  const row = `[...document.querySelectorAll('.setting')].find((e) => e.querySelector('.setting-label')?.textContent === 'Hintergrund der Detailseite aus dem Bild')`;
  const toggle = async () => {
    const r = await show('#/settings/appearance', `!!(${row})`, plain);
    await ctx.run(`${row}?.querySelector('button.switch').click()`);
    await ctx.wait(500);
    return r;
  };
  s = await toggle();
  check('Einstellungen: ohne Ton', plain(s), say(s));
  check('Abgeschaltet und gespeichert', (await ctx.run(`window.jc.getState().then((x) => x.settings.appearance.ambient)`)) === false);
  await ctx.run(`location.hash = ${JSON.stringify(hrefs[0])}`);
  await waitFor(detail);
  await ctx.wait(2500);
  s = await read();
  check('Die Detailseite bleibt ohne Ton', plain(s), say(s));
  await toggle();
  s = await show(hrefs[0], detail, tinted);
  check('Wieder eingeschaltet: die Detailseite ist getoent', tinted(s), say(s));
  await show('#/settings/appearance', `!!document.querySelector('.theme-tile[data-theme-id="midnight"]')`, plain);
  await ctx.run(`document.querySelector('.theme-tile[data-theme-id="midnight"]')?.click()`);
  s = await show(hrefs[0], detail, share('13%'));
  check('Design Midnight: kraeftiger (13 %)', share('13%')(s), say(s));

  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
