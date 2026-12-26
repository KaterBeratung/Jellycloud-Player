// Neue Seerr-Reihen der Startseite (Apple-App Build 94/95), mit dem Mock-Server auf eigenem Port:
//  - "Meine Anfragen" (mit Stand als Tag), "Merkliste", "Entdecken", "Beliebte Filme/Serien", "Demnächst: Filme/Serien" in der Standardreihenfolge der Apple-App
//  - "Entdecken" (116.14): beliebte Filme und Serien im Wechsel, ohne eigene Abfrage, auch wenn deren Reihen ausgeblendet sind
//  - was beim ersten Laden nicht kam (die Serien in "Entdecken", ein Titel in "Meine Anfragen"), kommt beim naechsten nach; eine spaeter ausgebliebene
//    Haelfte von "Entdecken" bleibt stehen (1.2.129)
//  - eine ausgeblendete Reihe fragt Seerr nicht ab; ohne Seerr keine dieser Reihen
//  - Titel "Beliebte Filme" -> ganze Liste mit Genre-Wahl (Genre schraenkt ein, Nachladen beim Scrollen)
//  - Seite eines Seerr-Titels, Menue "…": "Merken"/"Gemerkt" (Merkliste bei Seerr), ohne Feld von Seerr kein Eintrag; "Zum Film" als Hauptknopf bei vorhandenen Titeln
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/seerr-home-rows.js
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
  const PORT = 8961;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const waitFor = async (js, ms = 9000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(100);
    }
    return false;
  };
  const relogin = async () => {
    await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
    await waitFor(`!!document.querySelector('.topbar')`);
    await ctx.wait(800);
  };
  ctx.win.setContentSize(1280, 860);
  await debug('requests?count=3&open=1'); // drei eigene Anfragen, eine wartet
  SEERR.watchlist = [{ tmdbId: 1399, mediaType: 'tv', title: 'Mock Thrones' }];
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' }))`);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  SEERR.discoverError = 'tv'; // die beliebten Serien und ein Titel der eigenen Anfragen kommen beim ersten Laden nicht
  SEERR.detailsError = 90002;
  await relogin();

  const ROWS = ['Meine Anfragen', 'Merkliste', 'Entdecken', 'Beliebte Filme', 'Beliebte Serien', 'Demnächst: Filme', 'Demnächst: Serien'];
  const rowCards = (name) => ctx.run(`(() => { const s = [...document.querySelectorAll('.rows > section.row')].find((x) => x.querySelector('.row-head h2')?.textContent === ${JSON.stringify(name)}); return s ? [...s.querySelectorAll('.card .l1')].map((c) => c.textContent) : null; })()`);
  const titles = () => ctx.run(`[...document.querySelectorAll('.rows > section.row')].map((s) => s.querySelector('.row-head h2')?.textContent)`);
  await waitFor(`['Entdecken', 'Meine Anfragen', 'Beliebte Filme'].every((n) => [...document.querySelectorAll('.rows .row-head h2')].some((h) => h.textContent === n))`, 12000);
  await ctx.wait(500);
  const [half, poor] = [await rowCards('Entdecken'), await rowCards('Meine Anfragen')];
  SEERR.discoverError = false;
  SEERR.detailsError = null;
  const contentChanged = () => ctx.run(`import('./js/actions.js').then((m) => m.contentChanged())`);
  await contentChanged();
  await waitFor(`${JSON.stringify(ROWS)}.every((n) => [...document.querySelectorAll('.rows .row-head h2')].some((h) => h.textContent === n))`, 12000);
  await ctx.wait(500);
  const [full, rich] = [await rowCards('Entdecken'), await rowCards('Meine Anfragen')];
  check('Die Serien blieben beim ersten Laden aus: "Entdecken" steht mit den Filmen, beim naechsten Laden sind sie dabei', half?.length > 1 && full.length > half.length && full[0] === half[0] && full[1] !== half[1], JSON.stringify({ half, full: full.slice(0, 4) }));
  check('Ein Titel in "Meine Anfragen" kam nicht: beim naechsten Laden hat er seinen Namen', poor?.includes('Film') && rich.includes('Anfrage 90002') && !rich.includes('Film'), JSON.stringify({ poor, rich }));
  // Jetzt bleiben sie wieder aus, nachdem sie schon dastanden (nach einer Anfrage fragt die Startseite alles neu)
  SEERR.discoverError = 'tv';
  SEERR.discoverLog = [];
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`);
  await (async () => { const end = Date.now() + 6000; while (Date.now() < end && !SEERR.discoverLog.some((d) => d.path === '/discover/tv')) await ctx.wait(60); })();
  await ctx.wait(900);
  check('Bleiben sie spaeter aus: "Entdecken" behaelt die Serien von vorhin', JSON.stringify(await rowCards('Entdecken')) === JSON.stringify(full), JSON.stringify((await rowCards('Entdecken'))?.slice(0, 4)));
  SEERR.discoverError = false;
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`);
  await ctx.wait(900);

  const shown = await titles();
  check('Alle neuen Reihen da', ROWS.every((n) => shown.includes(n)), JSON.stringify(shown));
  const at = (n) => shown.indexOf(n);
  check('Reihenfolge wie die Apple-App: Anfragen und Merkliste vor den Neuzugaengen, Entdecken ganz unten', at('Meine Anfragen') < at('Merkliste') && shown.findIndex((x) => /^Neu in/.test(x ?? '')) > at('Merkliste') && at('Beliebte Filme') > shown.findIndex((x) => /^Neu in/.test(x ?? '')) && at('Demnächst: Serien') === shown.length - 1, JSON.stringify(shown));
  const mine = await ctx.run(`(() => { const s = [...document.querySelectorAll('.rows > section.row')].find((x) => x.querySelector('h2')?.textContent === 'Meine Anfragen'); return [...s.querySelectorAll('.card')].map((c) => ({ tag: c.querySelector('.tags .tag')?.textContent ?? '', title: c.querySelector('.l1')?.textContent })); })()`);
  check('Meine Anfragen: je Anfrage ein Plakat mit Stand als Tag', mine.length === 3 && mine.every((c) => c.tag && c.title), JSON.stringify(mine));
  const watch = await ctx.run(`(() => { const s = [...document.querySelectorAll('.rows > section.row')].find((x) => x.querySelector('h2')?.textContent === 'Merkliste'); return [...s.querySelectorAll('.card .l1')].map((c) => c.textContent); })()`);
  check('Merkliste: der gemerkte Titel', JSON.stringify(watch) === JSON.stringify(['Mock Thrones']), JSON.stringify(watch));
  const links = await ctx.run(`[...document.querySelectorAll('.rows .row-head a.row-title')].map((a) => [a.querySelector('h2').textContent, a.getAttribute('href')])`);
  check('Titel von "Beliebte Filme/Serien" fuehren zur ganzen Liste, die kommenden und "Entdecken" nicht', links.some(([n, href]) => n === 'Beliebte Filme' && href === '#/discover/movie') && links.some(([n, href]) => n === 'Beliebte Serien' && href === '#/discover/tv') && !links.some(([n]) => /^Demnächst/.test(n) || n === 'Entdecken'), JSON.stringify(links));
  check('"Entdecken" steht hinter "Filme im Trend" und direkt vor "Beliebte Filme"', at('Entdecken') >= 0 && at('Entdecken') === at('Beliebte Filme') - 1, JSON.stringify(shown));
  const [mixed, popM, popS] = [await rowCards('Entdecken'), await rowCards('Beliebte Filme'), await rowCards('Beliebte Serien')];
  const woven = [];
  for (let i = 0; i < Math.max(popM.length, popS.length); i++) {
    if (i < popM.length) woven.push(popM[i]);
    if (i < popS.length) woven.push(popS[i]);
  }
  check('"Entdecken": beliebte Filme und Serien im Wechsel, beginnend mit einem Film, hoechstens 20', mixed.length > 2 && mixed.length <= 20 && JSON.stringify(mixed) === JSON.stringify(woven.slice(0, 20)) && popS.includes(mixed[1]), JSON.stringify({ mixed, popM: popM.slice(0, 3), popS: popS.slice(0, 3) }));
  await ctx.capture(path.join(out, 'SH-home.png'));
  await ctx.run(`(() => { const s = [...document.querySelectorAll('.rows > section.row')].find((x) => x.querySelector('h2')?.textContent === 'Meine Anfragen'); s.scrollIntoView({ block: 'center' }); })()`);
  await ctx.wait(600);
  await ctx.capture(path.join(out, 'SH-my-requests.png'));

  // ---------- Ein Titel in zwei Reihen: "Entdecken" und "Beliebte Filme" teilen sich die Liste, angefragt zeigen es beide Karten ----------
  const twinIn = (name) => `[...document.querySelectorAll('.rows > section.row')].find((x) => x.querySelector('.row-head h2')?.textContent === ${JSON.stringify(name)})?.querySelector('.req-card[href="#/seerr/movie/2468"]')`;
  const twins = () => ctx.run(`[${twinIn('Entdecken')}, ${twinIn('Beliebte Filme')}].map((c) => c && [!!c.querySelector('.card-add'), c.querySelector('.tags .tag')?.textContent.trim() ?? ''])`);
  const offered = await twins();
  await ctx.run(`${twinIn('Beliebte Filme')}?.querySelector('.card-add')?.click()`);
  await waitFor(`${twinIn('Entdecken')}?.querySelector('.tags .tag')?.textContent.trim() === 'Angefragt'`);
  await ctx.wait(900); // die Reihen gleichen sich nach der Anfrage noch einmal mit Seerr ab
  const requested = await twins();
  check('In einer Reihe angefragt: beide Karten des Titels zeigen "Angefragt" und kein "+" mehr', offered.every((c) => c?.[0] && !c[1]) && requested.every((c) => c && !c[0] && c[1] === 'Angefragt'), JSON.stringify({ offered, requested }));

  // ---------- Ausgeblendet: keine Abfrage ----------
  SEERR.discoverLog = [];
  await ctx.run(`location.hash = '#/settings/home'`);
  await waitFor(`!!document.querySelector('.settings-panel')`);
  await ctx.run(`import('./js/state.js').then((m) => m.updateSettings({ home: { hidden: ['seerrUpcomingSeries'] } }))`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`); // Zwischenspeicher der Reihen leeren
  await ctx.wait(600);
  check('Die Startseite im Hintergrund fragt Seerr nicht ab', SEERR.discoverLog.length === 0, JSON.stringify(SEERR.discoverLog.map((d) => d.path)));
  await relogin();
  await ctx.run(`location.hash = '#/home'`);
  await waitFor(`[...document.querySelectorAll('.rows .row-head h2')].some((h) => h.textContent === 'Beliebte Filme')`, 10000);
  await ctx.wait(800);
  const asked = SEERR.discoverLog.map((d) => d.path);
  check('Ausgeblendete Reihe fragt Seerr nicht ab', !asked.includes('/discover/tv/upcoming') && asked.includes('/discover/movies'), JSON.stringify(asked));
  check('"Entdecken" teilt die Listen mit "Beliebte Filme/Serien": je eine Abfrage', asked.filter((p) => p === '/discover/movies').length === 1 && asked.filter((p) => p === '/discover/tv').length === 1, JSON.stringify(asked));

  // ---------- "Entdecken" ohne die Reihen der beliebten ----------
  await ctx.run(`window.jc.setSettings({ home: { hidden: ['seerrPopularMovies', 'seerrPopularSeries'] } })`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`);
  await relogin();
  await waitFor(`[...document.querySelectorAll('.rows .row-head h2')].some((h) => h.textContent === 'Entdecken')`, 10000);
  await ctx.wait(800);
  const alone = await rowCards('Entdecken');
  const left = await titles();
  check('Beliebte ausgeblendet: "Entdecken" bleibt mit Filmen und Serien', !left.includes('Beliebte Filme') && !left.includes('Beliebte Serien') && alone?.length > 2 && alone[0] === mixed[0] && alone[1] === mixed[1], JSON.stringify({ left, alone }));
  await ctx.run(`[...document.querySelectorAll('.rows > section.row')].find((x) => x.querySelector('.row-head h2')?.textContent === 'Entdecken')?.scrollIntoView({ block: 'center' })`);
  await ctx.wait(700);
  await ctx.capture(path.join(out, 'SH-entdecken.png'));
  await ctx.run(`window.jc.setSettings({ home: { hidden: [] } })`);
  await relogin();
  await waitFor(`!!document.querySelector('.rows a.row-title[href="#/discover/movie"]')`, 10000);

  // ---------- Ganze Liste mit Genre ----------
  SEERR.discoverExtra = 45; // genug fuer mehrere Seiten
  SEERR.discoverLog = [];
  await ctx.run(`document.querySelector('.rows a.row-title[href="#/discover/movie"]').click()`);
  const grid = await waitFor(`location.hash === '#/discover/movie' && document.querySelectorAll('.discover .grid .card').length > 0`, 9000);
  const first = await ctx.run(`({ title: document.querySelector('.discover h1')?.textContent, cards: document.querySelectorAll('.discover .grid .card').length })`);
  check('Seite "Beliebte Filme": Raster mit Titeln', grid && first.title === 'Beliebte Filme' && first.cards >= 15, JSON.stringify(first)); // Seite 1: 20 Titel, gesperrte fallen weg
  // Wie ein Nutzer: ans Ende scrollen, bis die naechste Seite da ist (unter Last kommt das erste Scrollen manchmal vor dem Ende der ersten Seite)
  let more = false;
  for (let i = 0; i < 6 && !more; i++) {
    await ctx.run(`document.getElementById('view').scrollTo({ top: 1e6 })`);
    more = await waitFor(`document.querySelectorAll('.discover .grid .card').length > ${first.cards}`, 1500);
  }
  check('Nachladen beim Scrollen (Seite 2)', more && SEERR.discoverLog.some((d) => d.page === 2), JSON.stringify(SEERR.discoverLog));
  await ctx.run(`document.querySelector('.discover [data-action="genre"]').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 4000);
  const menu = await ctx.run(`[...document.querySelectorAll('.menu.open .menu-item')].map((x) => x.textContent.trim())`);
  check('Genre-Menue: "Alle Genres", dann Action und Drama (leere Namen fallen weg)', menu.length === 3 && /Action/.test(menu[1]) && /Drama/.test(menu[2]), JSON.stringify(menu));
  const before = SEERR.discoverLog.length;
  await ctx.run(`[...document.querySelectorAll('.menu.open .menu-item')].find((x) => /Action/.test(x.textContent)).click()`);
  await waitFor(`document.querySelector('.discover [data-action="genre"]')?.textContent.includes('Action')`, 4000);
  await ctx.wait(1200);
  // Die erste Abfrage nach der Wahl (seit 1.2.81 holt die Seite gleich weiter, solange das Ende keine 900 px entfernt ist)
  const action = SEERR.discoverLog[before];
  const ids = await ctx.run(`[...document.querySelectorAll('.discover .grid .card .l1')].map((x) => x.textContent)`);
  check('Genre gewaehlt: Abfrage mit genre=28, Liste neu', action?.genre === 28 && action.page === 1 && ids.length > 0, JSON.stringify({ action, n: ids.length }));
  await ctx.capture(path.join(out, 'SH-discover.png'));

  // ---------- Zurueck aus einem Titel steht die Liste, wie sie war; ueber die Startseite geoeffnet laedt sie neu ----------
  const listState = () => ctx.run(`({ genre: document.querySelector('.discover [data-action="genre"]')?.textContent.trim() ?? '', cards: document.querySelectorAll('.discover .grid .card').length, top: Math.round(document.getElementById('view').scrollTop), failed: !!document.querySelector('.discover .page-status[data-kind="failed"]') })`);
  const openFromHome = async () => {
    await ctx.run('history.back()');
    await waitFor(`location.hash === '#/home' && !!document.querySelector('.rows a.row-title[href="#/discover/movie"]')`);
    await ctx.run(`document.querySelector('.rows a.row-title[href="#/discover/movie"]').click()`);
  };
  await ctx.run(`document.getElementById('view').scrollTo({ top: 300, behavior: 'instant' })`);
  await ctx.wait(500);
  const leftAt = await listState();
  const loaded = SEERR.discoverLog.length;
  await ctx.run(`document.querySelector('.discover .req-card[href="#/seerr/movie/2468"]').click()`);
  const inTitle = await waitFor(`location.hash === '#/seerr/movie/2468' && !!document.querySelector('.seerr-page .detail-title')`);
  await ctx.run('history.back()');
  await waitFor(`location.hash === '#/discover/movie' && !!document.querySelector('.discover .grid .card')`);
  await ctx.wait(500);
  const backAt = await listState();
  check('Zurueck aus einem Titel: dieselbe Liste mit Genre an derselben Stelle, ohne neue Abfrage', inTitle && leftAt.top === 300 && JSON.stringify(backAt) === JSON.stringify(leftAt) && SEERR.discoverLog.length === loaded, JSON.stringify({ leftAt, backAt, asked: SEERR.discoverLog.length - loaded }));
  SEERR.discoverError = true;
  await openFromHome();
  check('Von der Startseite aus laedt die Liste neu; scheitert das, steht der Fehler da', await waitFor(`!!document.querySelector('.discover .page-status[data-kind="failed"]')`), JSON.stringify(await listState()));
  SEERR.discoverError = false;
  await openFromHome();
  await waitFor(`!!document.querySelector('.discover .grid .card:not(.sk-card)')`);
  const anew = await listState();
  check('Noch einmal geoeffnet: alle Genres, die Liste von oben, kein alter Fehler', anew.genre === 'Alle Genres' && anew.cards > 0 && anew.top === 0 && !anew.failed, JSON.stringify(anew));

  // ---------- Merken auf der Seite eines Seerr-Titels (seit 1.2.47 im Menue "…", wie SeerrDetailSheet der Apple-App) ----------
  const moreSel = '.seerr-page .detail-actions [data-action="more"]';
  const moreLabels = async () => {
    await ctx.run(`document.querySelector('${moreSel}')?.click()`);
    await waitFor(`!!document.querySelector('.menu')`, 2000);
    await ctx.wait(300);
    const l = await ctx.run(`[...([...document.querySelectorAll('.menu')].at(-1)?.querySelectorAll('.menu-item .lbl') ?? [])].map((x) => x.textContent.trim())`);
    await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
    await ctx.wait(350);
    return l;
  };
  const pickMore = async (label) => {
    await ctx.run(`document.querySelector('${moreSel}').click()`);
    await waitFor(`!!document.querySelector('.menu')`, 2000);
    await ctx.wait(300);
    await ctx.run(`[...[...document.querySelectorAll('.menu')].at(-1).querySelectorAll('.menu-item')].find((b) => b.querySelector('.lbl').textContent.trim() === ${JSON.stringify(label)})?.click()`);
  };
  const openSeerr = async (hash) => {
    await ctx.run(`location.hash = '${hash}'`);
    const ok = await waitFor(`location.hash === '${hash}' && !!document.querySelector('${moreSel}')`, 9000);
    await ctx.wait(400);
    return ok;
  };
  const has603 = await openSeerr('#/seerr/movie/603');
  const m0 = has603 ? await moreLabels() : [];
  check('Seerr-Titel: im Menue "…" steht "Merken"', m0.includes('Merken'), JSON.stringify(m0));
  await pickMore('Merken');
  await waitFor(`[...document.querySelectorAll('.notice-cap.in')].some((t) => /Auf die Merkliste gesetzt/.test(t.innerText))`, 6000);
  check('Merken: bei Seerr gemerkt, danach heisst der Eintrag "Gemerkt"', SEERR.watchlist.some((w) => w.tmdbId === 603 && w.mediaType === 'movie') && (await moreLabels()).includes('Gemerkt'), JSON.stringify(SEERR.watchlist));
  await ctx.run(`location.hash = '#/home'`);
  await waitFor(`(() => { const s = [...document.querySelectorAll('.rows > section.row')].find((x) => x.querySelector('h2')?.textContent === 'Merkliste'); return !!s && [...s.querySelectorAll('.l1')].some((x) => x.textContent === 'Mock Matrix Resurrection'); })()`, 9000);
  check('Startseite zeigt den gemerkten Titel in der Merkliste', await ctx.run(`(() => { const s = [...document.querySelectorAll('.rows > section.row')].find((x) => x.querySelector('h2')?.textContent === 'Merkliste'); return !!s && [...s.querySelectorAll('.l1')].map((x) => x.textContent).join('|'); })()`) === 'Mock Matrix Resurrection|Mock Thrones');
  await openSeerr('#/seerr/movie/603');
  await pickMore('Gemerkt');
  await waitFor(`[...document.querySelectorAll('.notice-cap.in')].some((t) => /Von der Merkliste genommen/.test(t.innerText))`, 6000);
  check('Entfernen: wieder "Merken", bei Seerr entfernt', !SEERR.watchlist.some((w) => w.tmdbId === 603) && (await moreLabels()).includes('Merken'), JSON.stringify(SEERR.watchlist));
  SEERR.noWatchlistField = true;
  await ctx.run(`location.hash = '#/seerr/tv/1399'`);
  await waitFor(`!!document.querySelector('.seerr-page .detail-title')?.textContent`, 9000);
  await ctx.wait(1200);
  const m1 = (await ctx.run(`!!document.querySelector('${moreSel}')`)) ? await moreLabels() : [];
  check('Aeltere Seerr-Fassung (kein Feld): kein "Merken"/"Gemerkt" im Menue', !m1.includes('Merken') && !m1.includes('Gemerkt'), JSON.stringify(m1));
  SEERR.noWatchlistField = false;

  // ---------- Titel in der Mediathek: "Zum Film" als Hauptknopf (Apple 121.6; bis 1.2.87 im Menue "…") ----------
  const has4242 = await openSeerr('#/seerr/movie/4242');
  const m2 = has4242 ? await moreLabels() : [];
  const main2 = await ctx.run(`document.querySelector('.seerr-page [data-action="library"]')?.textContent.trim() ?? ''`);
  check('Vorhandener Titel: Hauptknopf "Zum Film", nicht noch einmal im Menue "…"', main2 === 'Zum Film' && !m2.includes('Zum Film'), JSON.stringify({ main2, m2 }));
  if (main2) {
    await ctx.run(`document.querySelector('.seerr-page [data-action="library"]').click()`);
    check('"Zum Film" oeffnet die Detailseite der Mediathek', await waitFor(`/^#\\/item\\//.test(location.hash) && !!document.querySelector('.detail-title')`, 8000));
  }

  // ---------- Ohne Seerr ----------
  await ctx.run(`window.jc.seerrDisconnect()`);
  await relogin();
  await waitFor(`document.querySelectorAll('.rows > section.row').length > 0`, 9000);
  await ctx.wait(1200);
  const without = await titles();
  check('Ohne Seerr keine dieser Reihen', !ROWS.some((n) => without.includes(n)), JSON.stringify(without));
  await ctx.run(`location.hash = '#/discover/movie'`);
  const off = await waitFor(`!!document.querySelector('.discover .page-status[data-kind="action"]')`);
  check('...die Seite "Beliebte Filme" fuehrt zur Einrichtung, das Genre ist gesperrt', off && (await ctx.run(`document.querySelector('.discover [data-action="genre"]').disabled`)));

  check('Keine Fehler in der Konsole', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
