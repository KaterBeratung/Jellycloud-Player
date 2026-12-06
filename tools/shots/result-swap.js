// Ruhiges Neuladen (Apple Build 115.5, resultSwap) und "Folgen nicht geladen" (R115-15); Plan-Apple-B115 N2.
//  - Mediathek: eine neue Auswahl blendet das Raster aus (inert, die Seite bleibt stehen); kommt die Antwort rasch, gibt es keine Platzhalter; kommt sie
//    spaet, stehen nach dem Ausblenden Platzhalter oben; mit dem Ergebnis geht es nach oben; dieselbe Wahl noch einmal laedt nichts
//  - Staffelwechsel: die alten Folgen blenden aus (inert, gleiche Hoehe, kein Rollen), oben ein Kreisel; dann alle neuen gemeinsam (ohne Versatz); nur die
//    Antwort zur gewaehlten Staffel zaehlt; zurueck zur gezeigten Staffel blendet sie wieder ein
//  - Fehler: "Folgen nicht geladen" mit Grund und "Erneut versuchen"; scheitert nur das stille Neuladen, bleiben die Folgen; leere Staffel: "Keine Folgen ..."
//  - Startseite, stilles Neuladen: eine Reihe mit denselben Titeln bleibt stehen (Stelle, kein Einsteigen), eine mit anderen beginnt vorn und steigt ein
// Eigener Port 8957.
//   powershell -NoProfile -ExecutionPolicy Bypass -File tools\test-shots.ps1 -Names result-swap
const path = require('node:path');
const { server, state, items, children, add, addMovies, MOVIES_VIEW } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  let pass = 0;
  let fail = 0;
  const check = (name, ok, detail = '') => {
    if (ok) pass++;
    else fail++;
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const consoleErrors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level >= 3) consoleErrors.push(`${e.message} (${e.sourceId}:${e.lineNumber})`);
  });

  addMovies(60); // genug Zeilen, damit die Mediathek rollt
  const PORT = 8957;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  await ctx.wait(400);
  ctx.win.setContentSize(1440, 900);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);

  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(40);
    }
    return false;
  };
  const shot = (name) => ctx.capture(path.join(out, name));
  const scrollTop = () => ctx.run(`document.querySelector('#view').scrollTop`);
  const byName = (type, name) => [...items.values()].find((i) => i.Type === type && i.Name === name);
  const itemLists = () => state.log.filter((l) => l.at === '/Items list').length;

  // ---------- Mediathek ----------
  await ctx.run(`location.hash = '#/movies'`);
  check('Filme geoeffnet', await waitFor(`document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 30`, 10000));
  await ctx.wait(600);
  await ctx.run(`document.querySelector('#view').scrollTo({ top: 700, behavior: 'instant' })`);
  await ctx.wait(200);
  const before = await scrollTop();
  await debug('delay?lists=hold');
  await ctx.run(`document.querySelectorAll('.library .lib-controls .seg')[1].click()`); // "Ungesehen"
  await ctx.wait(90);
  const mid = await ctx.run(`(() => { const g = document.querySelector('.library .grid'); return { swapping: g.classList.contains('swapping'), inert: g.inert, old: g.querySelectorAll('.card:not(.sk-card)').length, sk: g.querySelectorAll('.sk-card').length, opacity: Number(getComputedStyle(g).opacity) }; })()`);
  check('Neue Auswahl: das alte Raster blendet aus und nimmt nichts mehr an, die Seite bleibt stehen', mid.swapping && mid.inert && mid.old > 30 && mid.sk === 0 && mid.opacity < 1 && (await scrollTop()) === before, JSON.stringify({ ...mid, before, now: await scrollTop() }));
  await shot('RS-01-mediathek-blendet-aus.png');
  await ctx.wait(450);
  const held = await ctx.run(`(() => { const g = document.querySelector('.library .grid'); return { swapping: g.classList.contains('swapping'), inert: g.inert, old: g.querySelectorAll('.card:not(.sk-card)').length, sk: g.querySelectorAll('.sk-card').length }; })()`);
  check('...die Antwort laesst auf sich warten: nach dem Ausblenden Platzhalter, oben', !held.swapping && !held.inert && held.old === 0 && held.sk > 0 && (await scrollTop()) === 0, JSON.stringify({ ...held, top: await scrollTop() }));
  await shot('RS-02-mediathek-platzhalter.png');
  await debug('delay?lists=0');
  const arrived = await waitFor(`document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0 && !document.querySelector('.library .grid .sk-card')`);
  const after = await ctx.run(`(() => { const g = document.querySelector('.library .grid'); const c = g.querySelector('.card'); return { swapping: g.classList.contains('swapping'), inert: g.inert, anim: getComputedStyle(c).animationName }; })()`);
  check('...das Ergebnis steht da, nimmt Eingaben an, die Karten steigen ein', arrived && !after.swapping && !after.inert && after.anim !== 'none', JSON.stringify(after));

  // Rasche Antwort: kein Platzhalter dazwischen (Karten, Platzhalter, Karten war der Fehler)
  await ctx.run(`document.querySelector('#view').scrollTo({ top: 500, behavior: 'instant' })`);
  await ctx.run(`(() => { window.__sk = false; const g = document.querySelector('.library .grid'); window.__skObs?.disconnect(); window.__skObs = new MutationObserver(() => { if (g.querySelector('.sk-card')) window.__sk = true; }); window.__skObs.observe(g, { childList: true, subtree: true }); })()`);
  await ctx.run(`document.querySelectorAll('.library .lib-controls .seg')[0].click()`); // "Alle"
  const quick = await waitFor(`!document.querySelector('.library .grid').classList.contains('swapping') && document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 30`);
  check('Rasche Antwort: das neue Ergebnis folgt direkt, ohne Platzhalter, und die Seite steht oben', quick && !(await ctx.run('window.__sk')) && (await scrollTop()) === 0, JSON.stringify({ quick, sk: await ctx.run('window.__sk'), top: await scrollTop() }));
  await ctx.run(`window.__skObs?.disconnect()`);
  await ctx.wait(300);
  const lists0 = itemLists();
  await ctx.run(`document.querySelectorAll('.library .lib-controls .seg')[0].click()`); // "Alle" noch einmal
  await ctx.wait(400);
  check('Dieselbe Wahl noch einmal: das Raster bleibt, keine neue Abfrage', itemLists() === lists0 && !(await ctx.run(`document.querySelector('.library .grid').classList.contains('swapping')`)), `${itemLists() - lists0} Abfragen`);

  // ---------- Detailseite: Staffelwechsel ----------
  const winter = byName('Series', 'The Winter Archive');
  const seasonOf = (series, n) => [...items.values()].find((i) => i.Type === 'Season' && i.SeriesId === series.Id && i.IndexNumber === n);
  const epIds = (series, n) => [...items.values()].filter((i) => i.Type === 'Episode' && i.SeriesId === series.Id && i.ParentIndexNumber === n).map((i) => i.Id);
  const shownEps = () => ctx.run(`[...document.querySelectorAll('.detail .episodes .ep')].map((e) => e.dataset.id)`);
  const clickTab = (name) => ctx.run(`[...document.querySelectorAll('.detail .season-tabs .tab')].find((t) => t.textContent === ${JSON.stringify(name)})?.click()`);
  const listState = () =>
    ctx.run(`(() => {
      const l = document.querySelector('.detail .episodes');
      const mark = document.querySelector('.detail .season-swap');
      return { swapping: l.classList.contains('swapping'), inert: l.inert, h: Math.round(l.getBoundingClientRect().height), eps: l.querySelectorAll('.ep').length, sk: l.querySelectorAll('.sk-ep').length,
        spin: Number(getComputedStyle(mark).opacity), opacity: Number(getComputedStyle(l).opacity), on: document.querySelector('.detail .season-tabs .tab.on')?.textContent };
    })()`);
  await ctx.run(`location.hash = '#/item/${winter.Id}'`);
  check('Serie geoeffnet mit den Folgen von Staffel 1', await waitFor(`document.querySelectorAll('.detail .episodes .ep').length === 8`, 9000));
  await ctx.wait(900);
  await ctx.run(`document.querySelector('.detail .season-tabs').scrollIntoView({ block: 'start', behavior: 'instant' }); document.querySelector('#view').scrollBy(0, -140)`);
  await ctx.wait(300);
  const s0 = await listState();
  const top0 = await scrollTop();
  await debug('delay?episodes=hold');
  await clickTab('Staffel 2');
  await ctx.wait(380);
  const s1 = await listState();
  check('Staffelwechsel: die alten Folgen blenden aus, nehmen nichts an, die Liste behaelt ihre Hoehe, oben ein Kreisel, die Seite rollt nicht', s1.swapping && s1.inert && s1.eps === 8 && s1.sk === 0 && s1.h === s0.h && s1.spin > 0.9 && s1.opacity < 0.05 && s1.on === 'Staffel 2' && (await scrollTop()) === top0, JSON.stringify({ s0, s1, top0, top: await scrollTop() }));
  await shot('RS-03-staffel-wechselt.png');
  await debug('delay?episodes=0');
  const s2ok = await waitFor(`(() => { const ids = [...document.querySelectorAll('.detail .episodes .ep')].map((e) => e.dataset.id); return ids.length === 8 && ids[0] === ${JSON.stringify(epIds(winter, 2)[0])}; })()`);
  await ctx.wait(60);
  const s2 = await listState();
  const delays = await ctx.run(`[...new Set([...document.querySelectorAll('.detail .episodes .ep')].map((e) => getComputedStyle(e).animationDelay))]`);
  check('...die neuen Folgen erscheinen alle gemeinsam (ohne Versatz), kein Kreisel, die Seite steht', s2ok && !s2.swapping && !s2.inert && delays.length === 1 && delays[0] === '0s' && (await scrollTop()) === top0, JSON.stringify({ s2, delays, top: await scrollTop() }));
  await ctx.wait(700);
  await shot('RS-04-staffel-2.png');

  // Zurueck zur gezeigten Staffel, waehrend ein Wechsel laeuft: sie blendet wieder ein
  await debug('delay?episodes=hold');
  await clickTab('Staffel 1');
  await ctx.wait(120);
  await clickTab('Staffel 2');
  await ctx.wait(350);
  const back = await listState();
  check('Zurueck zur gezeigten Staffel, solange die andere laedt: ihre Folgen blenden wieder ein, kein Kreisel', !back.swapping && !back.inert && back.opacity > 0.95 && back.spin < 0.05 && back.on === 'Staffel 2' && JSON.stringify(await shownEps()) === JSON.stringify(epIds(winter, 2)), JSON.stringify(back));
  await debug('delay?episodes=0');
  await ctx.wait(500);
  check('...die verspaetete Antwort der anderen Staffel aendert nichts', JSON.stringify(await shownEps()) === JSON.stringify(epIds(winter, 2)) && (await listState()).on === 'Staffel 2');

  // Nur die Antwort zur gewaehlten Staffel zaehlt (Harbor Lights, 4 Staffeln)
  const harbor = byName('Series', 'Harbor Lights');
  await ctx.run(`location.hash = '#/item/${harbor.Id}'`);
  await waitFor(`document.querySelectorAll('.detail .episodes .ep').length === 5`, 9000);
  await ctx.wait(800);
  await debug('delay?episodes=hold');
  await clickTab('Staffel 2');
  await ctx.wait(60);
  await clickTab('Staffel 3');
  await ctx.wait(200);
  await debug('delay?episodes=0');
  const s3 = await waitFor(`(() => { const ids = [...document.querySelectorAll('.detail .episodes .ep')].map((e) => e.dataset.id); return ids[0] === ${JSON.stringify(epIds(harbor, 3)[0])}; })()`);
  await ctx.wait(500);
  check('Rasch zwei Staffeln gewaehlt: es stehen die Folgen der zuletzt gewaehlten da', s3 && JSON.stringify(await shownEps()) === JSON.stringify(epIds(harbor, 3)) && (await listState()).on === 'Staffel 3', JSON.stringify(await listState()));

  // Fehler: "Folgen nicht geladen" mit Grund und "Erneut versuchen"
  await debug('fault?episodes=500&count=1');
  await clickTab('Staffel 4');
  const failedShown = await waitFor(`document.querySelector('.detail .episodes .page-status[data-kind="failed"] h3')?.textContent === 'Folgen nicht geladen'`);
  await ctx.wait(400);
  const f = await ctx.run(`(() => { const l = document.querySelector('.detail .episodes'); const ps = l.querySelector('.page-status'); return { text: ps?.querySelector('p')?.textContent ?? '', retry: ps?.querySelector('button')?.textContent ?? '', eps: l.querySelectorAll('.ep').length, swapping: l.classList.contains('swapping'), inert: l.inert, spin: Number(getComputedStyle(document.querySelector('.detail .season-swap')).opacity) }; })()`);
  check('Staffel nicht geladen: "Folgen nicht geladen", der Grund und "Erneut versuchen" statt "keine Folgen", die alten Folgen sind weg', failedShown && f.text.length > 0 && f.retry === 'Erneut versuchen' && f.eps === 0 && !f.swapping && !f.inert && f.spin < 0.05, JSON.stringify(f));
  await ctx.run(`document.querySelector('.detail .episodes .page-status').scrollIntoView({ block: 'center', behavior: 'instant' })`);
  await ctx.wait(300);
  await shot('RS-05-folgen-nicht-geladen.png');
  await ctx.run(`document.querySelector('.detail .episodes .page-status button').click()`);
  const retried = await waitFor(`(() => { const ids = [...document.querySelectorAll('.detail .episodes .ep')].map((e) => e.dataset.id); return ids[0] === ${JSON.stringify(epIds(harbor, 4)[0])}; })()`);
  check('...„Erneut versuchen“ laedt die Folgen der Staffel', retried && (await listState()).on === 'Staffel 4');

  // Stilles Neuladen der gezeigten Staffel scheitert: ihre Folgen bleiben
  await ctx.wait(400);
  await debug('fault?episodes=500&count=1');
  const calls0 = state.log.length;
  await ctx.run(`import('./js/actions.js').then((m) => m.itemStateChanged(${JSON.stringify(harbor.Id)}))`);
  await waitFor(`false`, 1200);
  const faultHit = state.log.slice(calls0).some((l) => /^fault 500 \/Shows\//.test(l.at ?? ''));
  check('Stilles Neuladen der gezeigten Staffel scheitert: ihre Folgen bleiben stehen', faultHit && JSON.stringify(await shownEps()) === JSON.stringify(epIds(harbor, 4)) && !(await ctx.run(`!!document.querySelector('.detail .episodes .page-status')`)), JSON.stringify({ faultHit, eps: (await shownEps()).length }));
  await debug('fault?episodes=off');

  // Leere Staffel
  const wild = byName('Series', 'Code of the Wild');
  const extra = { ...seasonOf(wild, 1), Id: '5e5a5a5a5a5a5a5a5a5a5a5a5a5a5a52', Name: 'Staffel 2', IndexNumber: 2 };
  add(extra, wild.Id);
  await ctx.run(`location.hash = '#/item/${wild.Id}'`);
  await waitFor(`document.querySelectorAll('.detail .episodes .ep').length === 10`, 9000);
  await ctx.wait(800);
  await clickTab('Staffel 2');
  const empty = await waitFor(`document.querySelector('.detail .episodes .eps-empty')?.textContent === 'Keine Folgen in dieser Staffel.'`);
  await ctx.wait(300);
  check('Leere Staffel: "Keine Folgen in dieser Staffel." statt eines Kreisels, der nie aufhoert', empty && !(await listState()).swapping && (await listState()).eps === 0, JSON.stringify(await listState()));
  await ctx.run(`document.querySelector('.detail .episodes').scrollIntoView({ block: 'center', behavior: 'instant' })`);
  await ctx.wait(300);
  await shot('RS-06-leere-staffel.png');
  children.get(wild.Id).pop();
  items.delete(extra.Id);

  // ---------- Startseite: stilles Neuladen ----------
  await ctx.run(`location.hash = '#/home'`);
  const latestRow = `latest:${MOVIES_VIEW.Id}`;
  await waitFor(`!!document.querySelector('.home .rows > [data-row="${latestRow}"] .card')`, 10000);
  await ctx.wait(1500);
  const favBefore = await ctx.run(`!!document.querySelector('.home .rows > [data-row="favorites"]')`);
  await ctx.run(`(() => { for (const r of document.querySelectorAll('.home .rows > [data-row]')) r.__old = true; const s = document.querySelector('.home .rows > [data-row="${latestRow}"] .scroller'); s.scrollTo({ left: 400, behavior: 'instant' }); const f = document.querySelector('.home .rows > [data-row="favorites"] .scroller'); f?.scrollTo({ left: 300, behavior: 'instant' }); })()`);
  await ctx.wait(300);
  const kept = await ctx.run(`document.querySelector('.home .rows > [data-row="${latestRow}"] .scroller').scrollLeft`);
  // Ein Film mehr unter den Favoriten (der neueste: er steht vorn in der Reihe)
  const newest = [...items.values()].filter((i) => i.Type === 'Movie' && !state.fav.has(i.Id)).sort((a, b) => (a.DateCreated < b.DateCreated ? 1 : -1))[0];
  state.fav.add(newest.Id);
  await ctx.run(`import('./js/actions.js').then((m) => m.itemStateChanged(${JSON.stringify(newest.Id)}))`);
  const rebuilt = await waitFor(`(() => { const r = document.querySelector('.home .rows > [data-row="favorites"]'); return !!r && !r.__old && !document.querySelector('.home .rows > [data-row="${latestRow}"]').__old; })()`, 8000);
  await ctx.wait(80);
  const home = await ctx.run(`(() => {
    const row = (id) => document.querySelector('.home .rows > [data-row="' + id + '"]');
    const info = (id) => { const r = row(id); const c = r?.querySelector('.card'); return r ? { revised: r.classList.contains('revised'), left: Math.round(r.querySelector('.scroller')?.scrollLeft ?? -1), anim: c ? getComputedStyle(c).animationName : null } : null; };
    return { latest: info(${JSON.stringify(latestRow)}), fav: info('favorites'), first: row('favorites')?.querySelector('.card')?.dataset.itemId ?? null };
  })()`);
  check('Startseite neu geladen: die Reihe mit denselben Titeln bleibt stehen (an ihrer Stelle, ohne Einsteigen)', rebuilt && home.latest && !home.latest.revised && Math.abs(home.latest.left - kept) <= 1 && home.latest.anim === 'none', JSON.stringify({ kept, ...home }));
  check(`...die Favoriten (andere Titel${favBefore ? '' : ', neu'}) beginnen vorn und steigen ein, der neue Favorit vorn`, home.fav && home.fav.revised && home.fav.left === 0 && home.fav.anim !== 'none' && home.first === newest.Id, JSON.stringify(home));
  await shot('RS-07-startseite-neu-geladen.png');

  check('Keine Konsolenfehler', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`Ergebnis: ${pass} PASS, ${fail} FAIL`);
  if (fail) process.exitCode = 1;
};
