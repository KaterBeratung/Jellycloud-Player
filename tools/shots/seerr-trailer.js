// Trailer im Hintergrund der Seite eines Seerr-Titels (JC_DEV=1; braucht Internet: der Trailer kommt von YouTube, Big Buck Bunny, frei lizenziert).
//  - Der Ton-Knopf steht wie auf der Detailseite am Ende der Knopfreihe (fehlte bis 1.2.107: der Trailer liess sich dort weder laut noch leise stellen),
//    mit Lautstaerke-Kapsel, Mausrad und gespeichertem Wert.
//  - Die Reihe zeichnet sich nach jeder Antwort von Seerr neu (Anfrage, Kontingent, Abgleich mit der Mediathek): der Ton-Knopf bleibt dabei derselbe und
//    blendet nicht neu ein.
//  - "Trailer ausblenden" steht im Menue "…" (wie auf der Detailseite); beim Verlassen der Seite ist der Trailer weg.
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/seerr-trailer.js
const path = require('node:path');
const { server, SEERR } = require('../mock-server');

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
  const PORT = 8947;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });

  ctx.win.setContentSize(1280, 860);
  await ctx.wait(400);
  SEERR.permissions = 32;
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  // Einstellungen im Hauptprozess aendern und die Oberflaeche neu starten lassen, damit sie sie liest (ohne Trailer im Banner der Startseite)
  const configure = async (trailer) => {
    ctx.config.updateSettings({ trailer: { home: false, ...trailer } });
    await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
    await waitFor(`!!document.querySelector('.topbar')`, 6000);
    await ctx.wait(1200);
  };
  const loaded = `!!document.querySelector('.seerr-page .info-block')`;
  const openPage = async () => {
    await ctx.run(`location.hash = '#/home'`);
    await waitFor(`!!document.querySelector('.home')`, 9000);
    await ctx.wait(400);
    await ctx.run(`location.hash = '#/seerr/movie/7001'`); // "Trend Film Eins": nicht in der Mediathek, Seerr nennt einen Trailer (relatedVideos)
    await waitFor(loaded, 9000);
  };
  const frameSrc = () => ctx.run(`document.querySelector('.seerr-page .trailer iframe')?.getAttribute('src') ?? ''`);
  // Reihe der Knoepfe, wie sie dasteht
  const row = () => ctx.run(`[...(document.querySelector('.seerr-page .detail-actions')?.children ?? [])].filter((e) => !e.hidden && e.offsetWidth).map((e) => e.classList.contains('trailer-ctl') ? 'sound' : e.dataset.action ?? (e.classList.contains('seerr-request') ? 'request' : e.className))`);
  const menuLabels = async () => {
    await ctx.run(`document.querySelector('.seerr-page .detail-actions [data-action="more"]')?.click()`);
    await waitFor(`!!document.querySelector('.menu')`, 2000);
    await ctx.wait(300);
    return ctx.run(`[...([...document.querySelectorAll('.menu')].at(-1)?.querySelectorAll('.menu-item .lbl') ?? [])].map((x) => x.textContent.trim())`);
  };
  const closeMenu = async () => {
    await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
    await ctx.wait(350);
  };

  // Was die Einbettung ueber Lautstaerke und Stummschaltung meldet
  await ctx.run(`(() => { window.__vol = null; window.addEventListener('message', (e) => { try { const d = typeof e.data === 'string' ? JSON.parse(e.data) : e.data; if (d?.info && ('volume' in d.info || 'muted' in d.info)) window.__vol = { ...(window.__vol ?? {}), ...('volume' in d.info ? { volume: d.info.volume } : {}), ...('muted' in d.info ? { muted: d.info.muted } : {}) }; } catch {} }); })()`);

  // ---------- 1. Der Trailer laeuft: Ton-Knopf am Ende der Knopfreihe ----------
  await configure({ autoplay: true, muted: true, delaySec: 0, quality: '720', focusSec: 0, volume: 10 });
  await openPage();
  check('Seite des Seerr-Titels geladen ("Trend Film Eins")', (await ctx.run(`document.querySelector('.seerr-page .detail-title')?.textContent ?? ''`)) === 'Trend Film Eins');
  check('Der Trailer von Seerr laeuft im Hintergrund (Einbettung mit der Video-ID, stumm)', (await waitFor(`!!document.querySelector('.seerr-page .trailer iframe')`, 10000)) && /^https:\/\/www\.youtube-nocookie\.com\/embed\/aqz-KE-bpKQ\?/.test(await frameSrc()) && /mute=1/.test(await frameSrc()), await frameSrc());
  check('...und blendet sich ueber das Bild ein', await waitFor(`!!document.querySelector('.seerr-page .trailer.on')`, 40000));
  await ctx.wait(1500); // der Ton-Knopf ist eingeblendet (600 ms)
  check('Knopfreihe: "Film anfragen", "…" und am Ende der Ton-Knopf', JSON.stringify(await row()) === JSON.stringify(['request', 'more', 'sound']), JSON.stringify(await row()));
  const look = await ctx.run(`(() => { const c = document.querySelector('.seerr-page .trailer-ctl'); const b = c?.querySelector('button'); const m = document.querySelector('.seerr-page .detail-actions [data-action="more"]'); if (!c || !b || !m) return null; const cr = b.getBoundingClientRect(); const mr = m.getBoundingClientRect(); const rr = document.querySelector('.seerr-page .detail-actions').getBoundingClientRect(); const head = document.querySelector('.toolpill').getBoundingClientRect();
    return { one: c.querySelectorAll('button').length === 1, glass: b.matches('.btn.icon.glass.lg'), same: Math.abs(cr.width - mr.width) < 1 && Math.abs(cr.height - mr.height) < 1 && Math.abs(cr.top - mr.top) < 1, gap: Math.round(cr.left - mr.right), inRow: cr.top >= rr.top - 1 && cr.bottom <= rr.bottom + 1 && cr.top > head.bottom, opacity: +getComputedStyle(c).opacity, hit: document.elementFromPoint(cr.left + cr.width / 2, cr.top + cr.height / 2)?.closest('.trailer-ctl') === c }; })()`);
  check('Der Ton-Knopf ist derselbe runde Glas-Knopf wie "…": gleich gross, in derselben Zeile, 10 px daneben, voll sichtbar und anklickbar', !!look && look.one && look.glass && look.same && look.gap === 10 && look.inRow && look.opacity === 1 && look.hit, JSON.stringify(look));
  await ctx.capture(path.join(out, 'SR-01-ton-knopf.png'));

  // ---------- 2. Ton und Lautstaerke ----------
  const muteTitle = () => ctx.run(`document.querySelector('.seerr-page .trailer-ctl button')?.title ?? ''`);
  const inputVal = () => ctx.run(`+document.querySelector('.seerr-page .trailer-ctl input[type=range]')?.value`);
  check('Stumm gestartet: der Knopf bietet "Ton an"', (await muteTitle()) === 'Ton an', await muteTitle());
  await ctx.run(`document.querySelector('.seerr-page .trailer-ctl button').click()`);
  check('Klick: der Ton ist an (die Einbettung meldet es), der Knopf bietet "Ton aus"', (await waitFor(`window.__vol?.muted === false`, 6000)) && (await muteTitle()) === 'Ton aus', `${await muteTitle()} ${JSON.stringify(await ctx.run('window.__vol'))}`);
  // Hover mit echten Mausereignissen: die Kapsel mit dem Regler waechst rechts aus dem Knopf (Einzelheiten: trailer-volume.js)
  const btn = await ctx.run(`(() => { const r = document.querySelector('.seerr-page .trailer-ctl button').getBoundingClientRect(); return { x: Math.round(r.left + r.width / 2), y: Math.round(r.top + r.height / 2) }; })()`);
  ctx.win.webContents.sendInputEvent({ type: 'mouseMove', x: btn.x, y: btn.y });
  await ctx.wait(700);
  const pop = await ctx.run(`(() => { const b = document.querySelector('.seerr-page .trailer-ctl button').getBoundingClientRect(); const r = document.querySelector('.seerr-page .tr-pop-in').getBoundingClientRect(); return { opacity: +getComputedStyle(document.querySelector('.seerr-page .tr-pop')).opacity, wider: Math.round(r.width - b.width), inView: r.left >= 0 && r.right <= innerWidth }; })()`);
  check('Maus auf dem Ton-Knopf: die Lautstaerke-Kapsel waechst heraus (128 px breiter als der Knopf) und bleibt im Bild', pop.opacity === 1 && Math.abs(pop.wider - 128) <= 2 && pop.inView, JSON.stringify(pop));
  await ctx.capture(path.join(out, 'SR-02-lautstaerke.png'));
  await ctx.run(`(() => { const i = document.querySelector('.seerr-page .trailer-ctl input[type=range]'); i.value = '40'; i.dispatchEvent(new Event('input', { bubbles: true })); i.dispatchEvent(new Event('change', { bubbles: true })); })()`);
  check('Regler auf 40: die Einbettung meldet Lautstaerke 40', await waitFor(`window.__vol?.volume === 40 && window.__vol?.muted === false`, 6000), JSON.stringify(await ctx.run('window.__vol')));
  await ctx.wait(500);
  check('...und der Wert wird gespeichert (Einstellung trailer.volume)', ctx.config.settings.trailer.volume === 40, String(ctx.config.settings.trailer.volume));
  await ctx.run(`document.querySelector('.seerr-page .trailer-ctl .tr-sound').dispatchEvent(new WheelEvent('wheel', { deltaY: -100, bubbles: true, cancelable: true }))`);
  check('Mausrad nach oben: 45 %', (await waitFor(`window.__vol?.volume === 45`, 6000)) && (await inputVal()) === 45, JSON.stringify(await ctx.run('window.__vol')));
  ctx.win.webContents.sendInputEvent({ type: 'mouseMove', x: 640, y: 780 });
  await ctx.wait(400);

  // ---------- 3. Die Reihe zeichnet sich neu (Anfrage): der Ton-Knopf bleibt derselbe ----------
  await ctx.run(`document.querySelector('.seerr-page .trailer-ctl').__mark = 1`);
  check('Vor der Anfrage: die Einblendung des Ton-Knopfs ist zu Ende', await ctx.run(`document.querySelector('.seerr-page .trailer-ctl').getAnimations().every((a) => a.playState === 'finished')`));
  await ctx.run(`(() => { window.__ctlLog = []; const acts = document.querySelector('.seerr-page .detail-actions'); new MutationObserver(() => { const c = acts.querySelector(':scope > .trailer-ctl'); window.__ctlLog.push({ there: !!c, last: acts.lastElementChild === c, running: !!c && c.getAnimations().some((a) => a.playState === 'running'), kids: acts.childElementCount }); }).observe(acts, { childList: true }); })()`);
  await ctx.run(`document.querySelector('.seerr-page .seerr-request').click()`);
  check('"Film anfragen": der Stand wechselt auf "Angefragt"', await waitFor(`document.querySelector('.seerr-page .detail-tags .tag')?.textContent === 'Angefragt'`, 8000), await ctx.run(`document.querySelector('.seerr-page .detail-tags .tag')?.textContent ?? ''`));
  await ctx.wait(600);
  const log = await ctx.run(`window.__ctlLog`);
  check('Die Reihe hat sich dabei neu gezeichnet (mindestens zweimal)', log.length >= 2, `${log.length} Aenderungen`);
  check('...der Ton-Knopf stand bei jeder Aenderung da, am Ende der Reihe, ohne neu einzublenden', log.every((x) => x.there && x.last && !x.running), JSON.stringify(log.filter((x) => !x.there || !x.last || x.running).slice(0, 3)));
  check('...es ist derselbe Knopf wie vorher (nicht neu eingehaengt), die Reihe: "…" und Ton', (await ctx.run(`document.querySelector('.seerr-page .trailer-ctl')?.__mark === 1`)) && JSON.stringify(await row()) === JSON.stringify(['more', 'sound']), JSON.stringify(await row()));
  check('...und er behaelt seinen Stand (Ton an, 45 %)', (await muteTitle()) === 'Ton aus' && (await inputVal()) === 45, `${await muteTitle()} ${await inputVal()}`);
  await ctx.capture(path.join(out, 'SR-03-nach-der-anfrage.png'));

  // ---------- 4. "Trailer ausblenden" im Menue "…" ----------
  const labels = await menuLabels();
  check('Menue "…": "Trailer" (extern oeffnen) und, solange er laeuft, "Trailer ausblenden"', labels.includes('Trailer') && labels.includes('Trailer ausblenden'), JSON.stringify(labels));
  await ctx.run(`[...[...document.querySelectorAll('.menu')].at(-1).querySelectorAll('.menu-item')].find((b) => b.querySelector('.lbl').textContent.trim() === 'Trailer ausblenden')?.click()`);
  await ctx.wait(500);
  check('Ausblenden entfernt Trailer und Ton-Knopf, das Hintergrundbild steht wieder da', (await ctx.run(`!document.querySelector('.seerr-page :is(.trailer, .trailer-ctl, iframe)') && !document.querySelector('.seerr-page .detail-bd.has-trailer')`)) && JSON.stringify(await row()) === JSON.stringify(['more']), JSON.stringify(await row()));
  const after = await menuLabels();
  check('Danach bietet das Menue kein "Trailer ausblenden" mehr an ("Trailer" bleibt)', after.includes('Trailer') && !after.includes('Trailer ausblenden'), JSON.stringify(after));
  await closeMenu();

  // ---------- 5. Seite verlassen, automatische Wiedergabe aus ----------
  await openPage();
  check('Neu geoeffnet laeuft der Trailer wieder, mit dem gespeicherten Ton-Stand im Regler', (await waitFor(`!!document.querySelector('.seerr-page .trailer.on')`, 40000)) && (await waitFor(`!document.querySelector('.seerr-page .trailer-ctl')?.hidden`, 2000)));
  await ctx.run(`location.hash = '#/home'`);
  await ctx.wait(900);
  check('Beim Verlassen der Seite ist der Trailer weg (kein Ton im Hintergrund)', await ctx.run(`!document.querySelector('.trailer, .trailer-ctl, iframe')`));
  await configure({ autoplay: false });
  await openPage();
  await ctx.wait(2500);
  check('Automatische Wiedergabe aus: kein Trailer, kein Ton-Knopf, die Reihe nur mit "…"', (await ctx.run(`!document.querySelector('.seerr-page :is(.trailer, .trailer-ctl)')`)) && JSON.stringify(await row()) === JSON.stringify(['more']), JSON.stringify(await row()));

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
