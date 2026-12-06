// Einstellungen wirken sofort (JC_DEV=1, JC_FAKE_MPV=1): Startseite und Bibliothek bleiben beim Verlassen im Speicher; was sie beim Aufbau aus den Einstellungen lesen
// (Banner wechselt, Trailer, Spoiler-Schutz), muss beim naechsten Besuch neu gelten, ohne dass man neu laden muss. Reine Darstellung wirkt per CSS und laesst die Seiten in Ruhe.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/settings-live.js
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
      if (await ctx.run(js)) return true;
      await ctx.wait(100);
    }
    return false;
  };
  const go = async (hash) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    await ctx.wait(500);
  };
  const toggleSetting = (label) => ctx.run(`[...document.querySelectorAll('.setting')].find((s) => ${label}.test(s.querySelector('.setting-label')?.textContent ?? ''))?.querySelector('button.switch')?.click()`);
  const isOn = (label) => ctx.run(`!![...document.querySelectorAll('.setting')].find((s) => ${label}.test(s.querySelector('.setting-label')?.textContent ?? ''))?.querySelector('button.switch.on')`);
  const libHref = await ctx.run(`[...document.querySelectorAll('.nav-link')].map((a) => a.getAttribute('href'))[1]`);

  // Startseite und Bibliothek aufbauen und damit in den Speicher des Routers legen
  await go('#/home');
  check('Startseite: das Banner wechselt von selbst (Zeitbalken laeuft)', await waitFor(`!!document.querySelector('.hero-dots .dot.run')`, 8000));
  check('Startseite: Reihen mit Tags', await waitFor(`document.querySelectorAll('.rows .card .tags').length > 0`, 5000));
  await go(libHref);
  check('Bibliothek: Karten mit Tags', await waitFor(`document.querySelectorAll('.grid .card .tags').length > 0`, 6000));
  await ctx.run(`document.querySelector('.grid').dataset.mark = 'alt'`);

  // ---------- Reine Darstellung laesst die Seiten im Speicher ----------
  await go('#/settings/appearance');
  await ctx.run(`document.querySelector('[data-theme-id="graphite"]').click()`);
  check('Theme wechseln wirkt sofort auf das ganze Fenster', await waitFor(`document.documentElement.dataset.theme === 'graphite'`, 2000));
  await ctx.wait(500);
  await ctx.run(`document.querySelector('[data-theme-id="midnight"]').click()`);
  await ctx.wait(400);
  await go(libHref);
  check('Ein reines Darstellungs-Setting (Theme) laesst die Bibliothek im Speicher (kein Neuaufbau, Scrollposition bleibt)', await ctx.run(`document.querySelector('.grid')?.dataset.mark === 'alt'`));

  // ---------- Banner wechselt automatisch ----------
  await go('#/settings/home');
  check('Einstellung "Banner wechselt automatisch" ist an (Einstellungen > Startseite)', await isOn('/Banner wechselt automatisch/'));
  await toggleSetting('/Banner wechselt automatisch/');
  await ctx.wait(400);
  await go('#/home');
  check('Banner aus: die Startseite zeigt es sofort ohne Zeitbalken (ohne Neuladen)', (await waitFor(`!!document.querySelector('.hero-slide.active')`, 6000)) && (await ctx.run(`!document.querySelector('.hero-dots .dot.run')`)));
  await go('#/settings/home');
  await toggleSetting('/Banner wechselt automatisch/');
  await ctx.wait(400);
  await go('#/home');
  check('Banner wieder an: der Zeitbalken laeuft wieder', await waitFor(`!!document.querySelector('.hero-dots .dot.run')`, 6000));

  // ---------- Tags: fest, ohne Schalter (wie in der Apple-App, Entscheidung E7) ----------
  await go('#/settings/appearance');
  check('Erscheinungsbild: kein Schalter "Qualitäts-Badges" mehr (Tags sind fest)', (await waitFor(`!!document.querySelector('.setting')`, 4000)) && !(await ctx.run(`[...document.querySelectorAll('.setting-label')].some((l) => /Badges/.test(l.textContent))`)));
  await go('#/home');
  check('Tags bleiben auf den Karten der Startseite', await waitFor(`document.querySelectorAll('.rows .card .tags .tag').length > 0`, 6000));

  // ---------- Konfigurationsversion 10: nur dunkle Designs; Ecken, Animationsstufe und Startanimation nicht einstellbar (E7) ----------
  await go('#/settings/appearance');
  const tiles = await ctx.run(`[...document.querySelectorAll('.theme-tile')].map((b) => b.dataset.themeId)`);
  check('Designs wie in der Apple-App: Midnight, Graphite, AMOLED, Midnight Blue (kein Daylight)', JSON.stringify(tiles) === JSON.stringify(['midnight', 'graphite', 'amoled', 'midnightBlue']), JSON.stringify(tiles));
  await ctx.run(`document.querySelector('[data-theme-id="midnightBlue"]').click()`);
  check('Midnight Blue wirkt sofort (Seitengrund #0c1426) und wird gespeichert', (await waitFor(`document.documentElement.dataset.theme === 'midnightBlue' && getComputedStyle(document.documentElement).getPropertyValue('--bg').trim() === '#0c1426'`, 2000)) && (await (async () => { for (let i = 0; i < 30; i++) { if (ctx.config.settings.appearance.theme === 'midnightBlue') return true; await ctx.wait(100); } return false; })()));
  await ctx.run(`document.querySelector('[data-theme-id="midnight"]').click()`);
  await ctx.wait(400);
  const labels = await ctx.run(`[...document.querySelectorAll('.settings-panel .setting-label')].map((l) => l.textContent)`);
  check('Erscheinungsbild ohne "Eckenradius", "Animationen" und "Startanimation"', !labels.some((l) => /Eckenradius|^Animationen$|Startanimation/.test(l)) && labels.includes('Glas-Effekte'), labels.join(' | '));
  check('Bewegung folgt dem System (data-anim "full" ohne "Bewegung reduzieren"), Ecken fest 18 px', await ctx.run(`document.documentElement.dataset.anim === 'full' && getComputedStyle(document.documentElement).getPropertyValue('--radius').trim() === '18px'`));

  // ---------- Reihen der Startseite gehoeren dem Profil ----------
  await go('#/settings/home');
  const favSw = `document.querySelector('.home-row[data-row="favorites"] button.switch')`;
  await waitFor(`!!${favSw}`, 4000);
  await ctx.run(`${favSw}.click()`);
  const rowsSaved = async (want) => {
    for (let i = 0; i < 30; i++) {
      if ((ctx.config.homeRows().hidden.includes('favorites')) === want) return true;
      await ctx.wait(100);
    }
    return false;
  };
  check('Reihe "Favoriten" ausblenden: gespeichert beim aktiven Profil, nicht fuer das Geraet', (await rowsSaved(true)) && !ctx.config.settings.home.hidden.includes('favorites') && ctx.config.data.homeRowsByProfile[ctx.config.data.activeServerId]?.hidden.includes('favorites'), JSON.stringify(ctx.config.data.homeRowsByProfile));
  await ctx.run(`${favSw}.click()`);
  check('...und wieder einblenden', await rowsSaved(false));

  // ---------- Trailer ----------
  await go('#/home');
  await waitFor(`!!document.querySelector('.home .hero-slide.active')`, 6000);
  await ctx.run(`document.querySelector('.home').dataset.mark = 'alt'`);
  await go('#/settings/behavior');
  await ctx.run(`[...document.querySelectorAll('.setting')].find((s) => /Auch auf der Startseite/.test(s.textContent))?.scrollIntoView({ block: 'center' })`);
  await toggleSetting('/Auch auf der Startseite/');
  await ctx.wait(500);
  check('Trailer-Einstellung "Auch auf der Startseite" ist gespeichert', ctx.config.settings.trailer.home === false, String(ctx.config.settings.trailer.home));
  await go('#/home');
  check('Trailer-Einstellung geaendert: die Startseite wird neu aufgebaut und liest sie neu (nicht die alte Ansicht aus dem Speicher)', (await waitFor(`!!document.querySelector('.hero-slide.active')`, 6000)) && (await ctx.run(`document.querySelector('.home')?.dataset.mark !== 'alt'`)));
  await go('#/settings/behavior');
  await toggleSetting('/Auch auf der Startseite/');
  await ctx.wait(300);

  // ---------- Stil beim Ausblenden (Ecke oder Poster) ----------
  await go('#/settings/behavior');
  const styleRow = () => ctx.run(`(() => { const s = [...document.querySelectorAll('.setting')].find((x) => /Stil beim Ausblenden/.test(x.querySelector('.setting-label')?.textContent ?? '')); return s ? [...s.querySelectorAll('.seg')].map((b) => b.textContent.trim() + (b.classList.contains('on') ? '*' : '')) : null; })()`);
  // Seit dem Banner ohne Poster (Apple B114 P2) heisst die zweite Wahl "Logo unten mittig" (Wert weiter 'poster')
  check('Einstellungen > Trailer: "Stil beim Ausblenden" mit "Logo in die Ecke" (Standard) und "Logo unten mittig"', (await styleRow())?.join('|') === 'Logo in die Ecke*|Logo unten mittig', JSON.stringify(await styleRow()));
  await ctx.run(`[...[...document.querySelectorAll('.setting')].find((x) => /Stil beim Ausblenden/.test(x.querySelector('.setting-label')?.textContent ?? '')).querySelectorAll('.seg')].find((b) => /Logo unten mittig/.test(b.textContent)).click()`);
  await ctx.wait(500);
  check('Auswahl "Logo unten mittig" wird gespeichert', ctx.config.settings.trailer.focusStyle === 'poster', String(ctx.config.settings.trailer.focusStyle));
  await ctx.run(`[...[...document.querySelectorAll('.setting')].find((x) => /Stil beim Ausblenden/.test(x.querySelector('.setting-label')?.textContent ?? '')).querySelectorAll('.seg')].find((b) => /Logo in die Ecke/.test(b.textContent)).click()`);
  await ctx.wait(500);
  check('...und "Logo in die Ecke" wieder zurueck', ctx.config.settings.trailer.focusStyle === 'corner');

  // ---------- Gespeichert wird es auch (ueberlebt ein Neuladen der Oberflaeche) ----------
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await ctx.wait(2200);
  check('Nach dem Neuladen gelten dieselben Werte (Banner an, Trailer auf der Startseite an; kein Badge-Schalter mehr)', ctx.config.settings.appearance.showBadges === undefined && ctx.config.settings.appearance.heroAutoplay === true && ctx.config.settings.trailer.home === true);

  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
