// "Entdecken" unter Filme und Serien (Apple 116.13, Plan-Apple-B118 R9), mit dem Mock-Server auf eigenem Port:
//  - die Wahl der Bibliothek steht immer da (auch bei einer einzigen); hinter den Bibliotheken eine Trennlinie und "Entdecken"
//  - ohne Seerr: "Seerr nicht verbunden" mit "Seerr verbinden"
//  - "Beliebt" mit Stand als Tag, daneben die Wahl ("Beliebt · Action"); Menue "Liste und Filter": Listen, Genre (nur "Beliebt", Untermenue mit
//    "Zurück"), "Nur Fehlende" (gemerkt; blendet nur ganz Vorhandenes aus)
//  - "Im Trend" fragt die Trendliste mit mediaType, "Demnächst" die kommenden; das Genre faellt dabei weg
//  - zurueck zur Bibliothek steht sie gleich wieder da; der Reiter oeffnet immer mit der Bibliothek
//  - Serien (eine Bibliothek): Wahl mit "Entdecken"; teilweise vorhandene Serien bleiben bei "Nur Fehlende"
//  - Aendert sich bei Seerr etwas (Anfrage zurueckgezogen, Titel jetzt da), zeigen die Karten den neuen Stand, ohne dass die Liste neu laedt (1.2.129)
//  - Anmeldung abgelaufen: "Seerr-Anmeldung abgelaufen" mit "Erneut anmelden", auch auf der Seite "Beliebte Filme" und am Ende beim Weiterblaettern; nach
//    neuer Anmeldung geht es von selbst weiter
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/discover-tab.js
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
  const PORT = 8968;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const waitFor = async (js, ms = 9000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(100);
    }
    return false;
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    return waitFor(ready, 9000);
  };
  const relogin = async () => {
    await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
    await waitFor(`!!document.querySelector('.topbar')`);
    await ctx.wait(800);
  };
  const openSwitch = async () => {
    await ctx.run(`[...document.querySelectorAll('.library .lib-switch-btn')].find((b) => b.offsetParent)?.click()`);
    await waitFor(`!!document.querySelector('.menu.open') && !document.querySelector('.menu.closing')`, 3000);
    return ctx.run(`[...document.querySelectorAll('.menu.open > *')].map((x) => x.classList.contains('menu-sep') ? '|' : (x.classList.contains('selected') ? '*' : '') + x.textContent.trim())`);
  };
  const pick = async (label) => {
    await ctx.run(`[...document.querySelectorAll('.menu.open .menu-item')].find((b) => b.textContent.trim().startsWith(${JSON.stringify(label)})).click()`);
    await ctx.wait(250);
  };
  const openOptions = async () => {
    await ctx.run(`document.querySelector('.discover-embedded [data-action="options"]').click()`);
    await waitFor(`!!document.querySelector('.menu.open') && !document.querySelector('.menu.closing')`, 3000);
    return ctx.run(`[...document.querySelectorAll('.menu.open > *')].map((x) => x.classList.contains('menu-sep') ? '|' : x.classList.contains('menu-head') ? '#' + x.textContent.trim() : (x.classList.contains('selected') ? '*' : '') + x.querySelector('.lbl')?.textContent.trim() + (x.querySelector('.sub') ? ' (' + x.querySelector('.sub').textContent + ')' : ''))`);
  };
  const DISC = `document.querySelector('.discover-embedded')`;
  // Eintraege des offenen Menues: Text, Haken (vorn), Symbol (daneben; Apple 121.10)
  const SYMS = `[...document.querySelectorAll('.menu.open .menu-item')].map((b) => ({ l: b.querySelector('.lbl').textContent.trim(), check: !!b.querySelector('.check svg'), sym: !!b.querySelector('.sym svg') }))`;
  const head = () => ctx.run(`(() => { const d = ${DISC}; return d ? { title: d.querySelector('h1')?.textContent, choice: d.querySelector('.discover-choice')?.textContent, sw: !!d.querySelector('.lib-switch-btn'), swText: d.querySelector('.lib-switch-btn')?.textContent.trim(), swLabel: d.querySelector('.lib-switch-btn')?.getAttribute('aria-label'), libHidden: document.querySelector('.library > .lib-head').hidden && document.querySelector('.library > .grid').hidden, glow: document.querySelector('#glow')?.dataset.scope } : null; })()`);
  const cards = () => ctx.run(`[...document.querySelectorAll('.discover-embedded .grid .card:not(.sk-card)')].map((c) => ({ t: c.querySelector('.l1')?.textContent, tag: c.querySelector('.tags .tag')?.textContent ?? '' }))`);
  const status = () => ctx.run(`(() => { const s = document.querySelector('.discover-embedded .page-status'); return s ? { kind: s.dataset.kind, title: s.querySelector('h3')?.textContent, btn: s.querySelector('.ps-action .btn')?.textContent ?? '', href: s.querySelector('.ps-action .btn')?.getAttribute('href') ?? null } : null; })()`);
  ctx.win.setContentSize(1280, 860);
  await ctx.run(`localStorage.removeItem('jc:discover:onlyMissing')`);

  // ---------- Ohne Seerr ----------
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'})`);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  await relogin();
  await go('#/movies', `document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`);
  const menu1 = await openSwitch();
  // (mehrere Film-Bibliotheken und Kollektionen davor: nav-shell.js)
  check('Wahl der Bibliothek auch bei einer einzigen: die Bibliothek (gewaehlt), Trennlinie, "Entdecken"', JSON.stringify(menu1) === JSON.stringify(['*Filme', '|', 'Entdecken']), JSON.stringify(menu1));
  const swSyms = await ctx.run(`({ paired: document.querySelector('.menu.open').classList.contains('paired'), rows: ${SYMS} })`);
  check('...jeder Eintrag mit Symbol, der Haken vorn an "Filme", sein Symbol bleibt (Apple 121.10)', swSyms.paired && swSyms.rows.every((r) => r.sym) && JSON.stringify(swSyms.rows.map((r) => r.check)) === '[true,false]', JSON.stringify(swSyms));
  await ctx.capture(path.join(out, 'DT-01-wahl.png'));
  await pick('Entdecken');
  await waitFor(`!!document.querySelector('.discover-embedded .page-status h3')`, 4000);
  const none = await status();
  check('Ohne Seerr: "Seerr nicht verbunden" mit "Seerr verbinden" (fuehrt in die Einstellungen)', none?.title === 'Seerr nicht verbunden' && none.btn === 'Seerr verbinden' && none.href === '#/settings/seerr', JSON.stringify(none));
  check('..."Liste und Filter" ist ohne Seerr gesperrt, neben dem Titel steht keine Liste', await ctx.run(`document.querySelector('.discover-embedded [data-action="options"]').disabled && document.querySelector('.discover-embedded .discover-choice').textContent === ''`));
  await ctx.capture(path.join(out, 'DT-02-ohne-seerr.png'));

  // ---------- Mit Seerr: Beliebt ----------
  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })`);
  await relogin();
  await go('#/home', `!!document.querySelector('.home')`);
  // Ihre Reihen von Seerr fragen dieselben Listen ab: erst danach zaehlt das Protokoll
  const homeLists = ['/discover/movies', '/discover/tv', '/discover/movies/upcoming', '/discover/tv/upcoming'];
  for (let i = 0; i < 90 && !homeLists.every((p) => SEERR.discoverLog?.some((l) => l.path === p)); i++) await ctx.wait(100);
  await go('#/movies', `document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`);
  check('Der Reiter oeffnet mit der Bibliothek, nicht mit "Entdecken"', !(await ctx.run(`!!document.querySelector('.discover-embedded')`)) && (await ctx.run(`document.querySelector('.library .lib-title h1').textContent`)) === 'Filme');
  SEERR.discoverLog = [];
  await openSwitch();
  await pick('Entdecken');
  await waitFor(`document.querySelectorAll('.discover-embedded .grid .card:not(.sk-card)').length >= 8`, 9000);
  await ctx.wait(900); // Auftritt der Karten
  const h1 = await head();
  check('Entdecken: Titel "Entdecken", daneben die Wahl nur als Symbol ("Bibliothek wechseln"), dann "Beliebt"; die Bibliothek ist ausgeblendet; Glow des Reiters', h1?.title === 'Entdecken' && h1.sw && h1.swText === '' && h1.swLabel === 'Bibliothek wechseln' && h1.choice === 'Beliebt' && h1.libHidden && h1.glow === 'movies', JSON.stringify(h1));
  const pop = await cards();
  check('Beliebte Filme: ohne Gesperrte, vorhandene mit Tag "Verfügbar"', pop.length >= 8 && !pop.some((c) => c.t === 'Trend Gesperrt') && pop.find((c) => c.t === 'Mock Arrival')?.tag === 'Verfügbar' && !pop.some((c) => c.t === 'Mock Thrones'), JSON.stringify(pop));
  check('...Abfrage /discover/movies Seite 1 ohne Genre', SEERR.discoverLog[0]?.path === '/discover/movies' && SEERR.discoverLog[0].page === 1 && !SEERR.discoverLog[0].genre, JSON.stringify(SEERR.discoverLog));
  await ctx.capture(path.join(out, 'DT-03-beliebt.png'));
  const geo = await ctx.run(`(() => { const r = (s) => document.querySelector(s).getBoundingClientRect(); const t = r('.discover-embedded .lib-title h1'), b = r('.discover-embedded .lib-switch-btn'), o = r('.discover-embedded [data-action="options"]'), g = r('.discover-embedded .grid'); return { tTop: Math.round(t.top), bMid: Math.round(b.top + b.height / 2), tMid: Math.round(t.top + t.height / 2), oRight: Math.round(innerWidth - o.right), gLeft: Math.round(g.left), gTop: Math.round(g.top - t.bottom) }; })()`);
  check('Kopfzeile wie die der Mediathek: Knopf mittig zum Titel, "Liste und Filter" rechts', Math.abs(geo.bMid - geo.tMid) <= 3 && geo.oRight > 0 && geo.oRight < 80, JSON.stringify(geo));

  // ---------- Menue "Liste und Filter" ----------
  const opts = await openOptions();
  check('Menue: Beliebt (gewaehlt), Im Trend, Demnächst | Genre (Alle Genres) | Nur Fehlende', JSON.stringify(opts) === JSON.stringify(['*Beliebt', 'Im Trend', 'Demnächst', '|', 'Genre (Alle Genres)', '|', 'Nur Fehlende']), JSON.stringify(opts));
  const optSyms = await ctx.run(`(() => { const rows = ${SYMS}; const icon = (l) => [...document.querySelectorAll('.menu.open .menu-item')].find((b) => b.querySelector('.lbl').textContent.trim() === l)?.querySelector('.sym svg')?.innerHTML ?? ''; return { rows, distinct: new Set(['Beliebt', 'Im Trend', 'Demnächst', 'Genre', 'Nur Fehlende'].map(icon)).size }; })()`);
  check('...jeder Eintrag mit eigenem Symbol, der Haken nur vorn an "Beliebt" (Apple 121.10)', optSyms.rows.every((r) => r.sym) && optSyms.distinct === 5 && JSON.stringify(optSyms.rows.map((r) => r.check)) === '[true,false,false,false,false]', JSON.stringify(optSyms));
  await waitFor(`getComputedStyle(document.querySelector('.menu.open')).opacity === '1'`, 1500); // das Bild erst, wenn das Menue ganz eingeblendet ist
  await ctx.capture(path.join(out, 'DT-04-menue.png'));
  await pick('Genre');
  await waitFor(`!!document.querySelector('.menu.open .menu-head')`, 3000);
  const sub = await ctx.run(`[...document.querySelectorAll('.menu.open > *')].map((x) => x.classList.contains('menu-head') ? '#' + x.textContent.trim() : (x.classList.contains('selected') ? '*' : '') + x.textContent.trim())`);
  check('Untermenue Genre: "Zurück", Ueberschrift, Alle Genres (gewaehlt), Action, Drama', JSON.stringify(sub) === JSON.stringify(['Zurück', '#Genre', '*Alle Genres', 'Action', 'Drama']), JSON.stringify(sub));
  await pick('Zurück');
  const back = await ctx.run(`!!document.querySelector('.menu.open') && [...document.querySelectorAll('.menu.open .menu-item')].map((x) => x.querySelector('.lbl')?.textContent).join(',')`);
  check('"Zurück" fuehrt ins Hauptmenue', back === 'Beliebt,Im Trend,Demnächst,Genre,Nur Fehlende', String(back));
  await pick('Genre');
  await waitFor(`!!document.querySelector('.menu.open .menu-head')`, 3000);
  let n = SEERR.discoverLog.length;
  await pick('Action');
  await waitFor(`${DISC}.querySelector('.discover-choice')?.textContent === 'Beliebt · Action'`, 3000);
  await waitFor(`document.querySelectorAll('.discover-embedded .grid .card:not(.sk-card)').length > 0 && !document.querySelector('.discover-embedded .grid.swapping')`, 6000);
  check('Genre Action: Wahl "Beliebt · Action", Abfrage mit genre=28, "Liste und Filter" hervorgehoben', SEERR.discoverLog[n]?.genre === 28 && (await ctx.run(`document.querySelector('.discover-embedded [data-action="options"]').classList.contains('on')`)), JSON.stringify(SEERR.discoverLog.slice(n)));

  // Hervorgehoben ist nur gezeichnet: fuer Bildschirmleser nennt der Knopf, was gefiltert ist
  const filters = () => ctx.run(`document.querySelector('.discover-embedded [data-action="options"]').getAttribute('aria-label')`);
  const spokenGenre = await filters();
  check('..."Liste und Filter" nennt das Genre', spokenGenre === 'Liste und Filter: Action', String(spokenGenre));

  // ---------- Im Trend ----------
  const trendBefore = SEERR.counters.trendRequests;
  await openOptions();
  await pick('Im Trend');
  await waitFor(`${DISC}.querySelector('.discover-choice')?.textContent === 'Im Trend'`, 3000);
  await waitFor(`[...document.querySelectorAll('.discover-embedded .grid .card .l1')].some((x) => x.textContent === 'Top Film 1')`, 6000);
  await ctx.wait(700);
  const trend = await cards();
  check('Im Trend: die Trendliste der Filme (mit mediaType), ohne Serien, Personen und Gesperrte; das Genre faellt weg', SEERR.counters.trendRequests > trendBefore && trend.some((c) => c.t === 'Trend Film Eins') && !trend.some((c) => c.t === 'Mock Thrones' || c.t === 'Mock Person' || c.t === 'Trend Gesperrt') && !(await ctx.run(`document.querySelector('.discover-embedded [data-action="options"]').classList.contains('on')`)), JSON.stringify(trend.map((c) => c.t)));
  const opts2 = await openOptions();
  check('...im Menue kein Genre (das kennt nur "Beliebt")', JSON.stringify(opts2) === JSON.stringify(['Beliebt', '*Im Trend', 'Demnächst', '|', 'Nur Fehlende']), JSON.stringify(opts2));

  // ---------- Nur Fehlende ----------
  check('Ohne Filter heisst der Knopf wie seine Aufschrift', (await filters()) === null, String(await filters()));
  const shownBefore = (await cards()).length;
  n = SEERR.discoverLog.length;
  const trendN = SEERR.counters.trendRequests;
  await pick('Nur Fehlende');
  await waitFor(`![...document.querySelectorAll('.discover-embedded .grid .card .l1')].some((x) => x.textContent === 'Mock Arrival')`, 3000);
  const missing = await cards();
  check('Nur Fehlende: das Vorhandene (Mock Arrival) faellt weg, Angefragtes bleibt; nichts neu geladen', !missing.some((c) => c.t === 'Mock Arrival') && missing.length === shownBefore - 1 && missing.some((c) => c.t === 'Mock Pending Story') && SEERR.counters.trendRequests === trendN, JSON.stringify(missing.map((c) => c.t)));
  check('..."Liste und Filter" nennt "Nur Fehlende"', (await filters()) === 'Liste und Filter: Nur Fehlende', String(await filters()));
  const lit = await ctx.run(`(() => { const b = document.querySelector('.discover-embedded [data-action="options"]'); const on = getComputedStyle(b).backgroundImage; b.classList.remove('on'); const off = getComputedStyle(b).backgroundImage; b.classList.add('on'); return { on: b.classList.contains('on'), differs: on !== off }; })()`);
  check('...gemerkt, "Liste und Filter" hervorgehoben wie andere eingeschaltete Knoepfe', (await ctx.run(`localStorage.getItem('jc:discover:onlyMissing')`)) === 'true' && lit.on && lit.differs, JSON.stringify(lit));
  await ctx.capture(path.join(out, 'DT-05-nur-fehlende.png'));

  // ---------- Demnächst ----------
  await openOptions();
  n = SEERR.discoverLog.length;
  await pick('Demnächst');
  await waitFor(`${DISC}.querySelector('.discover-choice')?.textContent === 'Demnächst'`, 3000);
  await waitFor(`document.querySelectorAll('.discover-embedded .grid .card:not(.sk-card)').length > 0 && !document.querySelector('.discover-embedded .grid.swapping')`, 6000);
  check('Demnächst: Abfrage /discover/movies/upcoming ohne Genre', SEERR.discoverLog[n]?.path === '/discover/movies/upcoming' && !SEERR.discoverLog[n].genre, JSON.stringify(SEERR.discoverLog.slice(n)));

  // ---------- Zurueck zur Bibliothek ----------
  await openSwitch();
  const menu2 = await ctx.run(`[...document.querySelectorAll('.menu.open > *')].map((x) => x.classList.contains('menu-sep') ? '|' : (x.classList.contains('selected') ? '*' : '') + x.textContent.trim())`);
  check('In "Entdecken": die Wahl zeigt "Entdecken" mit Haken, keine Bibliothek', JSON.stringify(menu2) === JSON.stringify(['Filme', '|', '*Entdecken']), JSON.stringify(menu2));
  await pick('Filme');
  const lib = await waitFor(`!document.querySelector('.discover-embedded') && !document.querySelector('.library > .grid').hidden && document.querySelectorAll('.library > .grid .card:not(.sk-card)').length > 4`, 4000);
  check('Zurueck zur Bibliothek: sie steht gleich wieder da, Titel "Filme", der Knopf nennt sie', lib && (await ctx.run(`document.querySelector('.library .lib-title h1').textContent === 'Filme' && document.querySelector('.library .lib-switch-btn').textContent.trim() === 'Filme'`)));

  // ---------- Serien: eine Bibliothek ----------
  await go('#/shows', `document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`);
  const menu3 = await openSwitch();
  check('Serien (eine Bibliothek): die Wahl steht trotzdem da, mit "Entdecken"', JSON.stringify(menu3) === JSON.stringify(['*Serien', '|', 'Entdecken']), JSON.stringify(menu3));
  n = SEERR.discoverLog.length;
  await pick('Entdecken');
  await waitFor(`document.querySelectorAll('.discover-embedded .grid .card:not(.sk-card)').length > 0`, 9000);
  await ctx.wait(900);
  const tv = await cards();
  check('Beliebte Serien mit "Nur Fehlende" (gemerkt): teilweise vorhandene Serien bleiben mit ihrem Tag', SEERR.discoverLog[n]?.path === '/discover/tv' && tv.some((c) => c.t === 'Wintersignale' && c.tag) && tv.some((c) => c.t === 'Mock Thrones') && !tv.some((c) => c.t === 'Mock Arrival'), JSON.stringify(tv));
  check('...Glow der Serien', (await ctx.run(`document.querySelector('#glow').dataset.scope`)) === 'series');
  await ctx.capture(path.join(out, 'DT-06-serien.png'));

  // ---------- Alles schon da ----------
  for (const r of [...SEERR.catalog, ...SEERR.trending].filter((x) => x.mediaType === 'tv')) SEERR.media.set(`tv:${r.id}`, 5);
  await openOptions();
  await pick('Im Trend');
  await openOptions();
  await pick('Beliebt');
  const allThere = await waitFor(`document.querySelector('.discover-embedded .page-status h3')?.textContent === 'Alles schon da'`, 6000);
  check('Alles vorhanden und "Nur Fehlende": "Alles schon da"', allThere, JSON.stringify(await status()));
  await ctx.capture(path.join(out, 'DT-07-alles-da.png'));
  // Alles der ersten Seite ist da, die zweite scheitert: nur der Fehler, daneben kein Ladehinweis; "Erneut versuchen" laedt sichtbar weiter
  await openOptions();
  await pick('Im Trend');
  await ctx.wait(600);
  Object.assign(SEERR, { discoverHave: 20, discoverExtra: 40 });
  Object.defineProperty(SEERR, 'discoverError', { get: () => SEERR.discoverLog.at(-1)?.page > 1, configurable: true });
  await openOptions();
  await pick('Beliebt');
  await waitFor(`[...document.querySelectorAll('.discover-embedded .page-status .btn')].some((b) => b.textContent === 'Erneut versuchen')`, 6000);
  await ctx.wait(300);
  const alone = await ctx.run(`[...document.querySelectorAll('.discover-embedded .page-status')].map((s) => s.querySelector('h3').textContent)`);
  check('Alles Geladene ist da, die naechste Seite scheitert: nur der Fehler, kein Ladehinweis daneben', alone.length === 1 && alone[0] !== 'Wird geladen …', JSON.stringify(alone));
  Object.defineProperty(SEERR, 'discoverError', { value: null, writable: true, configurable: true });
  await ctx.run(`[...document.querySelectorAll('.discover-embedded .page-status .btn')].find((b) => b.textContent === 'Erneut versuchen').click()`);
  check('..."Erneut versuchen" laedt weiter', await waitFor(`document.querySelectorAll('.discover-embedded .req-card').length > 0 && !document.querySelector('.discover-embedded .page-status')`, 6000), JSON.stringify(await status()));
  Object.assign(SEERR, { discoverHave: 0, discoverExtra: 0 });
  SEERR.media.clear();

  // ---------- Der Stand aendert sich anderswo ----------
  await go('#/movies', `!document.querySelector('.discover-embedded') && document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`);
  await openSwitch();
  await pick('Entdecken');
  await waitFor(`document.querySelectorAll('.discover-embedded .grid .card:not(.sk-card)').length > 0`, 9000);
  await ctx.wait(700);
  const PENDING = `[...document.querySelectorAll('.discover-embedded .req-card')].find((c) => c.querySelector('.l1').textContent === 'Mock Pending Story')`;
  const pending = () => ctx.run(`(() => { const c = ${PENDING}; return c ? { tag: c.querySelector('.tags .tag')?.textContent ?? '', add: !!c.querySelector('.card-add'), same: !!c.__mark } : null; })()`);
  const asked = await pending();
  await ctx.run(`[...document.querySelectorAll('.discover-embedded .req-card')].forEach((c) => { c.__mark = true; })`);
  await go('#/requests', `!!document.querySelector('.requests')`);
  const statusWas = SEERR.statuses.get('movie:5151');
  SEERR.statuses.delete('movie:5151'); // zurueckgezogen
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`);
  await ctx.run('history.back()');
  await waitFor(`location.hash === '#/movies' && !!${PENDING}?.querySelector('.card-add')`, 5000);
  const free = await pending();
  check('Anfrage anderswo zurueckgezogen: "Angefragt" geht, das "+" ist wieder da, dieselbe Karte', asked?.tag === 'Angefragt' && !asked.add && free?.tag === '' && free.add && free.same, JSON.stringify({ asked, free }));
  // Inzwischen in der Mediathek, "Nur Fehlende" ist an: die Karte geht, der Fokus an die naechste, die uebrigen bleiben stehen
  const around = await ctx.run(`(() => { const all = [...document.querySelectorAll('.discover-embedded .req-card')]; const i = all.indexOf(${PENDING}); all[i].focus({ preventScroll: true }); return { n: all.length, next: all[i + 1]?.querySelector('.l1').textContent ?? all[i - 1]?.querySelector('.l1').textContent }; })()`);
  SEERR.statuses.set('movie:5151', 5);
  await ctx.run(`import('./js/actions.js').then((m) => { m.contentChanged(); return true; })`);
  await waitFor(`!${PENDING}`, 5000);
  const left = await ctx.run(`({ n: document.querySelectorAll('.discover-embedded .req-card').length, same: [...document.querySelectorAll('.discover-embedded .req-card')].every((c) => c.__mark), focus: document.activeElement?.querySelector?.('.l1')?.textContent ?? null })`);
  check('Titel inzwischen da, "Nur Fehlende": er geht nach dem stillen Nachladen, die anderen Karten bleiben, der Fokus geht an die naechste', left.n === around.n - 1 && left.same && left.focus === around.next, JSON.stringify({ around, left }));
  SEERR.statuses.set('movie:5151', statusWas);

  // ---------- Anmeldung abgelaufen ----------
  await go('#/shows', `!!document.querySelector('.library')`);
  await openSwitch();
  if (await ctx.run(`!!document.querySelector('.discover-embedded')`)) await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  else await pick('Entdecken');
  await waitFor(`document.querySelectorAll('.discover-embedded .grid .card:not(.sk-card)').length > 0`, 9000);
  await ctx.wait(400);
  SEERR.sid = `mock-seerr-sid-${Date.now().toString(36)}`; // alle bisherigen Sitzungen ungueltig
  await openOptions();
  await pick('Demnächst');
  const expired = await waitFor(`document.querySelector('.discover-embedded .page-status h3')?.textContent === 'Seerr-Anmeldung abgelaufen'`, 9000);
  const ex = await status();
  check('Anmeldung abgelaufen: "Seerr-Anmeldung abgelaufen" mit "Erneut anmelden" (fuehrt in die Einstellungen)', expired && ex.btn === 'Erneut anmelden' && ex.href === '#/settings/seerr', JSON.stringify(ex));
  await ctx.capture(path.join(out, 'DT-08-abgelaufen.png'));

  // Seite hinter "Beliebte Filme": derselbe Hinweis; nach neuer Anmeldung kommt die Liste von selbst
  const PAGE = `document.querySelector('.page.discover')`;
  const pageHints = () => ctx.run(`[...${PAGE}.querySelectorAll('.page-status')].map((s) => [s.querySelector('h3').textContent, s.querySelector('.ps-action .btn')?.textContent ?? '', s.querySelector('.ps-action .btn')?.getAttribute('href') ?? '', s.classList.contains('inline')])`);
  const pageCards = `${PAGE}?.querySelectorAll('.req-card').length`;
  const signIn = () => ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => import('./js/connection.js')).then((m) => m.runSeerrCheck({ quiet: true })).then(() => true)`);
  const AGAIN = ['Seerr-Anmeldung abgelaufen', 'Erneut anmelden', '#/settings/seerr'];
  await go('#/discover/movie', `!!${PAGE}?.querySelector('.page-status h3')`);
  await ctx.wait(400);
  const own = await pageHints();
  check('Seite "Beliebte Filme" mit abgelaufener Anmeldung: derselbe Hinweis mit "Erneut anmelden", kein "Erneut versuchen"', JSON.stringify(own) === JSON.stringify([[...AGAIN, false]]), JSON.stringify(own));
  SEERR.discoverExtra = 60;
  await signIn();
  check('...nach neuer Anmeldung kommt die Liste von selbst', await waitFor(`${pageCards} > 8 && !${PAGE}.querySelector('.page-status')`, 6000), JSON.stringify(await pageHints()));
  await ctx.wait(700);
  // Laeuft sie beim Weiterblaettern ab: die Liste bleibt, der Hinweis steht an ihrem Ende
  const pageSize = await ctx.run(pageCards);
  SEERR.sid = `mock-seerr-sid-${Date.now().toString(36)}`;
  await ctx.run(`document.querySelector('#view').scrollTop = document.querySelector('#view').scrollHeight`);
  await waitFor(`!!${PAGE}.querySelector('.page-status')`, 6000);
  await ctx.wait(400);
  const tail = await pageHints();
  check('Beim Weiterblaettern abgelaufen: die Liste bleibt, am Ende genau ein Hinweis mit "Erneut anmelden"', JSON.stringify(tail) === JSON.stringify([[...AGAIN, true]]) && (await ctx.run(pageCards)) >= pageSize, `${JSON.stringify(tail)}, ${pageSize} -> ${await ctx.run(pageCards)}`);
  await ctx.capture(path.join(out, 'DT-09-abgelaufen-am-ende.png'));
  const had = await ctx.run(pageCards);
  await signIn();
  check('...nach neuer Anmeldung geht der Hinweis und die Liste weiter', await waitFor(`!${PAGE}.querySelector('.page-status') && ${pageCards} > ${had}`, 6000), `${had} -> ${await ctx.run(pageCards)}, ${JSON.stringify(await pageHints())}`);

  check('Keine Fehler in der Konsole', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  await ctx.run(`localStorage.removeItem('jc:discover:onlyMissing')`);
  server.close();
  if (fail) process.exitCode = 1;
};
