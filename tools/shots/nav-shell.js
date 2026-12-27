// Navigation und Huelle (P9, nach MainTab, LibraryTab und dem Profilmenue der Apple-App), mit dem Mock-Server auf Port 8994:
//  - immer fuenf Reiter (Start, Filme, Serien, Anfragen, Suche), gleich breit mit und ohne Seerr; mit Profilsymbol in einer Kapsel
//  - Strg+1 bis Strg+5; der gewaehlte Reiter bleibt auf einer Detailseite gewaehlt; ein Klick auf den gewaehlten Reiter fuehrt an den Anfang
//  - Filme/Serien ueber alle Bibliotheken der Art mit Bibliothekswahl (Kollektionen unter Filme), Ambient Glow je Reiter
//  - Anfragen ohne Seerr: Hinweis mit "Seerr verbinden"; mit Seerr kein Hinweis zum Verbinden
//  - Zurueck zum Raster: der Fokus steht wieder auf der Karte, von der man kam
//  - Profilmenue: Profile mit Haken und "Aktiv · Adresse", Quick Connect, Hinzufuegen, Einstellungen, Abmelden (rot, mit Rueckfrage)
//  - Profilwechsel und Abmelden, waehrend noch etwas fuer das vorige Profil laeuft
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/nav-shell.js
const path = require('node:path');
const crypto = require('node:crypto');
const { server, state, add, MOVIES_VIEW } = require('../mock-server');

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
  const PORT = 8994;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  // Eine zweite Film-Bibliothek und Kollektionen: die Wahl der Bibliothek im Reiter Filme
  const hex = (s) => crypto.createHash('md5').update(s).digest('hex');
  const SHORTS = add({ Id: hex('view-shorts'), Name: 'Kurzfilme', Type: 'CollectionFolder', CollectionType: 'movies', ImageTags: {} });
  const BOXES = add({ Id: hex('view-boxsets'), Name: 'Sammlungen', Type: 'CollectionFolder', CollectionType: 'boxsets', ImageTags: {} });
  for (let i = 1; i <= 4; i++) add({ Id: hex(`short:${i}`), Name: `Kurzfilm ${i}`, Type: 'Movie', ParentId: SHORTS.Id, ProductionYear: 2020 + i, DateCreated: new Date().toISOString(), ImageTags: {}, Genres: ['Drama'], RunTimeTicks: 6e9 }, SHORTS.Id);
  for (let i = 1; i <= 2; i++) add({ Id: hex(`box:${i}`), Name: `Reihe ${i}`, Type: 'BoxSet', ParentId: BOXES.Id, ImageTags: {}, DateCreated: new Date().toISOString() }, BOXES.Id);
  state.extraViews.push(SHORTS, BOXES);

  ctx.win.setContentSize(1280, 860);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:${PORT}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    if (ready) await waitFor(ready, 9000);
    await ctx.wait(400);
  };
  const key = (k, mods = { ctrlKey: true }) => ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: ${JSON.stringify(k)}, bubbles: true, cancelable: true, ...${JSON.stringify(mods)} }))`);
  const SHELL = `(() => {
    const links = [...document.querySelectorAll('.navpill .nav-link')];
    const pill = document.querySelector('.navpill').getBoundingClientRect();
    return { tabs: links.map((a) => a.textContent), hrefs: links.map((a) => a.getAttribute('href')), on: links.filter((a) => a.classList.contains('on')).map((a) => a.textContent),
      pillW: Math.round(pill.width), tools: [...document.querySelectorAll('.navpill .toolpill > .tool')].map((x) => x.getAttribute('href') || x.getAttribute('aria-label')),
      sizes: [...document.querySelectorAll('.navpill .toolpill > .tool')].map((x) => Math.round(x.getBoundingClientRect().width)), glow: document.querySelector('#glow')?.dataset.scope, hash: location.hash };
  })()`;

  // ---------- Kopfzeile ----------
  await waitFor(`document.querySelectorAll('.navpill .nav-link').length === 5`, 8000);
  const s0 = await ctx.run(SHELL);
  check('Fuenf Reiter in fester Reihenfolge: Start, Filme, Serien, Anfragen, Suche; Start gewaehlt', JSON.stringify(s0.tabs) === JSON.stringify(['Start', 'Filme', 'Serien', 'Anfragen', 'Suche']) && JSON.stringify(s0.hrefs) === JSON.stringify(['#/home', '#/movies', '#/shows', '#/requests', '#/search']) && JSON.stringify(s0.on) === '["Start"]', JSON.stringify(s0));
  check('Gemeinsame Leiste ohne Logo: fuenf Reiter mit Symbol, das Zeichen zum Uebertragen, Profil; die Reiter stehen, wo sie ohne das Zeichen stuenden', JSON.stringify(s0.tools) === '["Auf ein Gerät übertragen","Profil"]' && s0.sizes.every((w) => w === 36) && await ctx.run(`(() => { const p = document.querySelector('.navpill'); const r = p.getBoundingClientRect(); return !document.querySelector('.topbar .brand') && p.querySelectorAll('.nav-link svg').length === 5 && !!p.querySelector('.who svg') && Math.abs(r.left + r.right - innerWidth - 44) < 2; })()`), JSON.stringify(s0));
  const spacing = await ctx.run(`(() => {
    const bar = document.querySelector('.navpill').getBoundingClientRect();
    const items = [...document.querySelectorAll('.navpill .nav-link, .navpill .tool')].map(b => b.getBoundingClientRect());
    return [items[0].left - bar.left, bar.right - items.at(-1).right, items[0].top - bar.top, bar.bottom - items[0].bottom,
      ...items.slice(1).map((b, i) => b.left - items[i].right)];
  })()`);
  check('Symmetrischer Glasrand und gleiche Abstaende bis zum Profil', spacing.every((gap, i) => Math.abs(gap - (i < 2 ? 7 : i < 4 ? 5 : 8)) < 1), JSON.stringify(spacing));
  await ctx.capture(path.join(out, 'NAV-01-kopfzeile.png'));
  ctx.win.setContentSize(920, 640);
  await waitFor('innerWidth <= 921');
  await ctx.run(`document.querySelector('.nav-link').focus()`);
  ctx.win.webContents.sendInputEvent({ type: 'keyDown', keyCode: 'Tab' });
  ctx.win.webContents.sendInputEvent({ type: 'keyUp', keyCode: 'Tab' });
  check('Schmales Fenster: Fokus auf Filme bleibt innerhalb des Reiters, keine abgeschnittenen Reiter', await waitFor(`(() => {
    const nav = document.querySelector('.navpill .nav');
    const focused = nav.querySelector('[href="#/movies"]:focus-visible');
    if (!focused || nav.scrollWidth > nav.clientWidth || innerWidth > 921) return false;
    const style = getComputedStyle(focused);
    return parseFloat(style.outlineWidth) > 0 && parseFloat(style.outlineOffset) + parseFloat(style.outlineWidth) <= 0;
  })()`, 2000));
  await ctx.capture(path.join(out, 'NAV-01-fokus.png'));
  ctx.win.setContentSize(1280, 860);

  // ---------- Strg+1 bis Strg+5 ----------
  const keyed = [];
  for (const [k, hash] of [['2', '#/movies'], ['3', '#/shows'], ['4', '#/requests'], ['5', '#/search'], ['1', '#/home']]) {
    await key(k);
    keyed.push((await waitFor(`location.hash.startsWith(${JSON.stringify(hash)}) && document.querySelector('.navpill .nav-link.on')?.getAttribute('href') === ${JSON.stringify(hash)}`, 4000)) ? 'ok' : `${k}: ${await ctx.run('location.hash')}`);
  }
  check('Strg+1 bis Strg+5 waehlen die Reiter und markieren sie', keyed.every((x) => x === 'ok'), keyed.join(', '));

  // ---------- Filme: Bibliothekswahl, Kollektionen, Glow ----------
  await go('#/movies', `document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`);
  const movies = await ctx.run(`(() => ({ title: document.querySelector('.library .lib-title h1')?.textContent, sw: document.querySelector('.library .lib-switch-btn')?.textContent.trim(), glow: document.querySelector('#glow')?.dataset.scope, cards: document.querySelectorAll('.library .grid .card:not(.sk-card)').length }))()`);
  check('Reiter Filme: Titel "Filme", Wahl der Bibliothek neben dem Titel (die erste gewaehlt), Ambient Glow Filme', movies.title === 'Filme' && movies.sw === MOVIES_VIEW.Name && movies.glow === 'movies' && movies.cards > 4, JSON.stringify(movies));
  await ctx.run(`document.querySelector('.library .lib-switch-btn').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  const libMenu = await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].map((b) => (b.classList.contains('selected') ? '*' : '') + b.textContent.trim())`);
  check('Die Wahl zeigt alle Film-Bibliotheken, Kollektionen zuletzt, die gewaehlte mit Haken, dahinter "Entdecken" (Apple 116.13)', JSON.stringify(libMenu) === JSON.stringify([`*${MOVIES_VIEW.Name}`, 'Kurzfilme', 'Kollektionen', 'Entdecken']), JSON.stringify(libMenu));
  await ctx.capture(path.join(out, 'NAV-02-bibliothekswahl.png'));
  await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].find((b) => b.textContent.includes('Kurzfilme')).click()`);
  const shorts = await waitFor(`document.querySelectorAll('.library .grid .card:not(.sk-card)').length === 4 && [...document.querySelectorAll('.library .grid .card')].every((c) => /Kurzfilm/.test(c.textContent))`, 6000);
  check('Kurzfilme gewaehlt: das Raster zeigt nur sie, der Knopf nennt sie (auch fuer Bildschirmleser), Titel bleibt "Filme"', shorts && (await ctx.run(`document.querySelector('.library .lib-switch-btn').textContent.trim() === 'Kurzfilme' && document.querySelector('.library .lib-switch-btn').getAttribute('aria-label') === 'Bibliothek wechseln: Kurzfilme' && document.querySelector('.library .lib-title h1').textContent === 'Filme'`)));
  await ctx.run(`document.querySelector('.library .lib-switch-btn').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].find((b) => b.textContent.includes('Kollektionen')).click()`);
  const boxes = await waitFor(`document.querySelectorAll('.library .grid .card:not(.sk-card)').length === 2`, 6000);
  check('Kollektionen unter Filme: Titel "Kollektionen", Glow bleibt Filme', boxes && (await ctx.run(`document.querySelector('.library .lib-title h1').textContent === 'Kollektionen' && document.querySelector('#glow').dataset.scope === 'movies'`)));
  // Die Wahl gilt beim naechsten Oeffnen weiter
  await go('#/home', `!!document.querySelector('.home')`);
  await go('#/movies', `document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`);
  await ctx.run(`document.querySelector('.library .lib-switch-btn').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].find((b) => b.textContent.includes(${JSON.stringify(MOVIES_VIEW.Name)})).click()`);
  await waitFor(`document.querySelector('.library .lib-switch-btn')?.textContent.trim() === ${JSON.stringify(MOVIES_VIEW.Name)} && document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 4`, 6000);

  // ---------- Zurueck zum Raster: der Fokus steht wieder auf der Karte, von der man kam ----------
  const input = (e) => ctx.win.webContents.sendInputEvent(e);
  const press = (keyCode) => ['keyDown', 'keyUp'].forEach((type) => input({ type, keyCode }));
  const CARD = `document.querySelectorAll('.library .grid a.card[data-item-id]')[2]`;
  const TITLE = `!!document.querySelector('.detail .played-btn')`;
  const focusAfterBack = async () => {
    await waitFor(`!!${CARD}`, 4000);
    await ctx.wait(300);
    return ctx.run(`(() => { const a = document.activeElement; return { card: a === ${CARD}, ring: a.matches(':focus-visible'), rebuilt: !${CARD}._seen, at: a.id || a.className }; })()`);
  };
  await ctx.run(`document.querySelectorAll('.library .grid a.card').forEach((c) => { c._seen = true; })`);
  await ctx.run(`${CARD}.focus()`);
  press('Enter');
  const opened = await waitFor(TITLE, 6000);
  press('Backspace');
  let back = await focusAfterBack();
  check('Zurueck aus einem Titel: der Fokus steht sichtbar auf der Karte, von der man kam', opened && back.card && back.ring && !back.rebuilt, JSON.stringify(back));
  press('Tab');
  await ctx.wait(150);
  check('...und Tab geht von dort weiter (Abspielknopf der Karte)', await ctx.run(`document.activeElement !== ${CARD} && ${CARD}.contains(document.activeElement)`), await ctx.run(`document.activeElement.className`));
  await ctx.run(`${CARD}.focus()`);
  press('Enter');
  await waitFor(TITLE, 6000);
  const movie = await ctx.run(`location.hash.split('/').pop()`);
  const wasPlayed = state.played.has(movie);
  await ctx.run(`document.querySelector('.detail .played-btn').click()`);
  for (let i = 0; i < 50 && state.played.has(movie) === wasPlayed; i++) await ctx.wait(80);
  await ctx.wait(500); // auch die Karte des verlassenen Rasters zeigt jetzt den neuen Stand: sie ist neu gebaut
  press('Backspace');
  back = await focusAfterBack();
  check('...auch wenn die Karte inzwischen neu gebaut ist ("Gesehen" auf der Seite des Titels)', back.rebuilt && back.card && back.ring, JSON.stringify(back));
  const spot = await ctx.run(`(() => { addEventListener('click', () => { window.__ring = ${CARD}.matches(':focus-visible'); }, { capture: true, once: true }); const r = ${CARD}.querySelector('.thumb').getBoundingClientRect(); return { x: Math.round(r.left + 24), y: Math.round(r.top + 24) }; })()`);
  for (const type of ['mouseMove', 'mouseDown', 'mouseUp']) input({ type, ...spot, button: 'left', clickCount: 1 });
  await waitFor(TITLE, 6000);
  input({ type: 'mouseMove', x: 5, y: 500 });
  await ctx.run('history.back()');
  back = await focusAfterBack();
  const ringAtClick = await ctx.run('window.__ring');
  check('Mit der Maus geoeffnet: derselbe Platz, aber kein Rahmen, den es beim Klick nicht gab', back.card && back.ring === ringAtClick, JSON.stringify({ ...back, ringAtClick }));

  // Detailseite: der Reiter Filme bleibt gewaehlt; ein Klick auf ihn fuehrt zurueck zum Raster
  const cardHref = await ctx.run(`document.querySelector('.library .grid a.card, .library .grid .card a')?.getAttribute('href')`);
  await go(cardHref, `!!document.querySelector('.detail')`);
  check('Detailseite aus Filme: der Reiter Filme bleibt gewaehlt', (await ctx.run(SHELL)).on.join() === 'Filme', JSON.stringify((await ctx.run(SHELL)).on));
  // ---------- Serien ----------
  await go('#/shows', `document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`);
  const shows = await ctx.run(`(() => ({ title: document.querySelector('.library .lib-title h1')?.textContent, sw: !!document.querySelector('.library .lib-switch-btn'), glow: document.querySelector('#glow')?.dataset.scope, on: document.querySelector('.navpill .nav-link.on')?.textContent }))()`);
  check('Reiter Serien: Titel "Serien", eine Bibliothek, die Wahl trotzdem da (fuer "Entdecken", Apple 116.13), Glow Serien, Serien gewaehlt', shows.title === 'Serien' && shows.sw && shows.glow === 'series' && shows.on === 'Serien', JSON.stringify(shows));
  // Folgenliste einer Serie: "Gesehen" auf der Seite einer Folge baut auch dort die Zeilen neu
  const EPISODE = `document.querySelectorAll('.detail a.ep-title')[1]`;
  await go(await ctx.run(`document.querySelector('.library .grid a.card[data-item-id]').getAttribute('href')`), `!!${EPISODE}`);
  await ctx.run(`document.querySelector('.detail')._series = ${EPISODE}._seen = true; ${EPISODE}.focus()`);
  press('Enter');
  await waitFor(`!document.querySelector('.detail')._series && ${TITLE}`, 6000);
  await ctx.run(`document.querySelector('.detail .played-btn').click()`);
  await ctx.wait(1000);
  press('Backspace');
  await waitFor(`document.querySelector('.detail')._series`, 4000);
  const ep = await ctx.run(`(() => { const a = ${EPISODE}; return { title: document.activeElement === a, ring: a.matches(':focus-visible'), rebuilt: !a._seen }; })()`);
  check('Zurueck von einer Folge zur Serie: der Fokus steht auf ihrem Titel in der neu gebauten Folgenliste', ep.title && ep.ring && ep.rebuilt, JSON.stringify(ep));
  await go('#/shows', `document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`);
  // Klick auf den gewaehlten Reiter: an den Anfang der Seite
  await ctx.run(`document.querySelector('#view').scrollTo({ top: 600 })`);
  await ctx.wait(300);
  await ctx.run(`document.querySelector('.navpill .nav-link.on').click()`);
  check('Klick auf den gewaehlten Reiter fuehrt an den Anfang der Seite', await waitFor(`document.querySelector('#view').scrollTop === 0`, 3000), String(await ctx.run(`document.querySelector('#view').scrollTop`)));
  // Mediathek von der Startseite ("Neu in ..."): eigener Name, Glow Mediatheken
  await go(`#/library/${MOVIES_VIEW.Id}`, `document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`);
  check('Mediathek von der Startseite geoeffnet: ihr Name, keine Wahl, Ambient Glow der Mediatheken', await ctx.run(`document.querySelector('.library .lib-title h1').textContent === ${JSON.stringify(MOVIES_VIEW.Name)} && !document.querySelector('.library .lib-switch-btn') && document.querySelector('#glow').dataset.scope === 'libraries'`));

  // ---------- Anfragen ohne und mit Seerr ----------
  const pillBefore = (await ctx.run(SHELL)).pillW;
  await go('#/requests', `!!document.querySelector('.requests .page-status')`);
  const req = await ctx.run(`(() => { const st = document.querySelector('.requests .page-status'); return { title: st?.querySelector('h3')?.textContent, btn: st?.querySelector('.ps-action .btn')?.textContent, href: st?.querySelector('.ps-action .btn')?.getAttribute('href'), glow: document.querySelector('#glow')?.dataset.scope, head: document.querySelector('.requests .lib-title h1')?.textContent, headTop: Math.round(document.querySelector('.requests .lib-title h1').getBoundingClientRect().top), barBottom: Math.round(document.querySelector('.topbar').getBoundingClientRect().bottom), libTop: null }; })()`);
  check('Anfragen ohne Seerr: "Seerr nicht verbunden" mit "Seerr verbinden" (fuehrt in die Einstellungen), Glow Anfragen', req.title === 'Seerr nicht verbunden' && req.btn === 'Seerr verbinden' && req.href === '#/settings/seerr' && req.glow === 'requests' && req.head === 'Anfragen', JSON.stringify(req));
  check('...die Ueberschrift steht unter der Kopfzeile (wie bei Filme und Serien)', req.headTop >= req.barBottom, `${req.headTop} / ${req.barBottom}`);
  await ctx.capture(path.join(out, 'NAV-03-anfragen-ohne-seerr.png'));
  await ctx.run(`window.jc.seerrConnect({ url: 'http://127.0.0.1:${PORT}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`document.querySelectorAll('.navpill .nav-link').length === 5 && !!document.querySelector('.requests .page-status')`, 8000);
  await ctx.wait(600);
  const withSeerr = await ctx.run(`({ title: document.querySelector('.requests .page-status h3')?.textContent, pill: Math.round(document.querySelector('.navpill').getBoundingClientRect().width), tabs: document.querySelectorAll('.navpill .nav-link').length })`);
  check('Mit Seerr: kein Hinweis zum Verbinden; die Leiste bleibt bei fuenf Reitern und aendert ihre Breite nicht', withSeerr.title !== 'Seerr nicht verbunden' && withSeerr.tabs === 5 && withSeerr.pill === pillBefore, JSON.stringify({ ...withSeerr, pillBefore }));

  // ---------- Profilmenue ----------
  await go('#/home', `!!document.querySelector('.home')`);
  await ctx.run(`document.querySelector('.toolpill .who').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  await ctx.wait(250);
  const menu = await ctx.run(`(() => { const m = document.querySelector('.menu'); return { head: m.querySelector('.menu-head')?.textContent, items: [...m.querySelectorAll('.menu-item')].map((b) => ({ t: b.querySelector('.lbl').textContent, sub: b.querySelector('.sub')?.textContent ?? '', sel: b.classList.contains('selected'), danger: b.classList.contains('danger'), ico: !!b.querySelector('.check .ico') })), seps: m.querySelectorAll('.menu-sep').length, right: Math.round(m.getBoundingClientRect().right), whoRight: Math.round(document.querySelector('.toolpill .who').getBoundingClientRect().right), multi: m.classList.contains('multi') }; })()`);
  const labels = menu.items.map((i) => i.t);
  check('Profilmenue: Abschnitt Profile, das aktive mit Haken und "Aktiv · Adresse"', menu.head === 'Profile' && menu.items[0].sel && /^Aktiv · http:\/\/127\.0\.0\.1:8994$/.test(menu.items[0].sub), JSON.stringify(menu.items[0]));
  check('Mitteilungen, Quick Connect, Hinzufuegen, Einstellungen, Neu laden und Abmelden; Symbole in der Spalte des Hakens, eine Spalte', JSON.stringify(labels.slice(1)) === JSON.stringify(['Mitteilungen', 'Quick Connect', 'Server oder Profil hinzufügen', 'Einstellungen', 'Neu laden', 'Abmelden']) && menu.items.slice(1).every((i) => i.ico) && menu.items.at(-1).danger && menu.seps === 2 && !menu.multi, JSON.stringify(menu));
  check('...rechtsbuendig am Profilsymbol', Math.abs(menu.right - menu.whoRight) <= 2, `${menu.right} / ${menu.whoRight}`);
  await ctx.capture(path.join(out, 'NAV-04-profilmenue.png'));
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))`);
  check('Escape schliesst das Menue', await waitFor(`!document.querySelector('.menu')`, 2000));
  // Einstellungen
  await ctx.run(`document.querySelector('.toolpill .who').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].find((b) => /Einstellungen/.test(b.textContent)).click()`);
  check('"Einstellungen" oeffnet die Einstellungen; der Reiter Start bleibt gewaehlt', await waitFor(`location.hash.startsWith('#/settings') && !!document.querySelector('.settings')`, 4000) && (await ctx.run(`document.querySelector('.navpill .nav-link.on')?.textContent === 'Start'`)));
  // Quick Connect
  await ctx.run(`document.querySelector('.toolpill .who').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].find((b) => /Quick Connect/.test(b.textContent)).click()`);
  check('"Quick Connect" oeffnet die Maske fuer andere Geraete', await waitFor(`!!document.querySelector('.connect-overlay .qc-input')`, 5000));
  await ctx.run(`document.querySelector('.connect-overlay .connect-cancel').click()`);
  await waitFor(`!document.querySelector('.connect-overlay')`, 3000);
  // Abmelden fragt nach; Abbrechen laesst alles
  await ctx.run(`document.querySelector('.toolpill .who').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].find((b) => /Abmelden/.test(b.textContent)).click()`);
  check('"Abmelden" fragt nach', await waitFor(`/Abmelden\\?/.test(document.querySelector('.mdl')?.textContent ?? '')`, 3000));
  await ctx.run(`[...document.querySelectorAll('.mdl .btn')].find((b) => b.textContent === 'Abbrechen').click()`);
  await ctx.wait(400);
  check('...Abbrechen: weiter angemeldet', await ctx.run(`!document.querySelector('.login') && !!document.querySelector('.navpill')`));
  // Zweites Profil (localhost, dort antwortet ein anderer Server) und Wechsel ueber das Menue
  await fetch(`http://127.0.0.1:${PORT}/__debug/server?host=localhost:${PORT}&id=${'b'.repeat(32)}`, { method: 'POST' });
  await ctx.run(`window.jc.login({ url: 'http://localhost:${PORT}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`document.querySelectorAll('.navpill .nav-link').length === 5`, 8000);
  await ctx.wait(800);
  await ctx.run(`document.querySelector('.toolpill .who').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  const two = await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].slice(0, 2).map((b) => ({ sel: b.classList.contains('selected'), sub: b.querySelector('.sub')?.textContent }))`);
  check('Zwei Profile: das aktive (localhost) mit Haken, das andere mit seiner Adresse', two.length === 2 && two[1].sel && /^Aktiv · http:\/\/localhost/.test(two[1].sub) && !two[0].sel && two[0].sub === 'http://127.0.0.1:8994', JSON.stringify(two));
  await ctx.run(`document.querySelectorAll('.menu .menu-item')[0].click()`);
  check('Ein Tipp auf das andere Profil wechselt zu ihm', await waitFor(`!!document.querySelector('.navpill')`, 6000) && (await (async () => { const end = Date.now() + 6000; while (Date.now() < end) { if (ctx.config.data.servers.find((s) => s.id === ctx.config.data.activeServerId)?.url === 'http://127.0.0.1:8994') return true; await ctx.wait(80); } return false; })()));

  // ---------- Was beim Profilwechsel noch unterwegs ist, gehoert dem vorigen Profil ----------
  const servers = () => ctx.config.data.servers;
  const urls = () => servers().map((s) => `${s.id === ctx.config.data.activeServerId ? '*' : ''}${s.url}`).join(' ');
  const switchTo = async (url) => {
    await ctx.run(`window.jc.switchServer(${JSON.stringify(servers().find((s) => s.url === url).id)}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
    await ctx.wait(1500);
  };
  await ctx.wait(1000);
  await go('#/home', `!!document.querySelector('.home')`);
  state.delays.items = 1200;
  await ctx.run(`import('./js/seerr-open.js').then((m) => { m.openSeerrTitle({ mediaType: 'movie', tmdbId: 4242 }); return true; })`);
  await switchTo(`http://localhost:${PORT}`);
  await ctx.wait(1500);
  state.delays.items = 0;
  check('Wechsel, waehrend ein Titel von Seerr noch in der Mediathek gesucht wird: im anderen Profil geht er nicht auf', (await ctx.run('location.hash')) === '#/home', await ctx.run('location.hash'));

  // ---------- Abmelden gilt dem Profil, fuer das die Rueckfrage kam, und zeigt, dass es laeuft ----------
  const DIALOG = `document.querySelector('.mdl-scrim:not(.closing) .mdl')`;
  const askSignOut = async () => {
    await ctx.run(`document.querySelector('.toolpill .who').click()`);
    await waitFor(`!!document.querySelector('.menu.open')`, 2000);
    await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].find((b) => /Abmelden/.test(b.textContent)).click()`);
    return waitFor(`!!${DIALOG}`, 800);
  };
  const confirmSignOut = () => ctx.run(`[...${DIALOG}.querySelectorAll('.btn')].find((b) => b.textContent === 'Abmelden').click()`);
  const asked = await askSignOut();
  await switchTo(`http://127.0.0.1:${PORT}`);
  await confirmSignOut();
  await ctx.wait(500);
  check('Rueckfrage noch offen, inzwischen ist ein anderes Profil aktiv: sie meldet keines ab', asked && servers().length === 2 && !state.log.some((l) => l.at === '/Sessions/Logout'), urls());
  state.delays.logout = 2500;
  await askSignOut();
  await confirmSignOut();
  const whoBusy = await waitFor(`!!document.querySelector('.toolpill .who .spinner')`, 1200);
  await ctx.wait(300); // bis die Rueckfrage ausgeblendet ist
  await ctx.capture(path.join(out, 'NAV-05-abmelden.png'));
  check('Abmelden bei langsamem Server: am Profil dreht sich der Kreisel, ein zweites Abmelden beginnt nicht', whoBusy && !(await askSignOut()), String(whoBusy));
  for (let i = 0; i < 60 && servers().length > 1; i++) await ctx.wait(100);
  check('...danach ist nur dieses Profil weg und das andere aktiv', urls() === `*http://localhost:${PORT}` && (await waitFor(`!!document.querySelector('.navpill') && !document.querySelector('.toolpill .who .spinner')`, 6000)), urls());
  await ctx.wait(1000);
  await go('#/settings/account', `!!document.querySelector('.settings-panel .link-row.danger')`);
  await ctx.run(`document.querySelector('.settings-panel .link-row.danger').click()`);
  await waitFor(`!!${DIALOG}`, 2000);
  await confirmSignOut();
  const rowBusy = await waitFor(`!!document.querySelector('.settings-panel .link-row.danger .spinner')`, 1200);
  await ctx.capture(path.join(out, 'NAV-06-abmelden-einstellungen.png'));
  check('Einstellungen > Konto: auch dort zeigt die Zeile den Kreisel, danach kommt die Anmeldung', rowBusy && (await waitFor(`!!document.querySelector('.login')`, 6000)) && servers().length === 0, urls());
  state.delays.logout = 0;

  console.log('Konsolenfehler:', consoleErrors.length ? `\n${consoleErrors.join('\n')}` : 'keine');
  console.log(`\nErgebnis: ${pass} bestanden, ${fail} fehlgeschlagen`);
  if (fail) process.exitCode = 1;
  state.extraViews.length = 0;
  server.close();
};
