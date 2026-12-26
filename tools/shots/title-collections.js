// Die Kollektionen eines Films oder einer Serie auf ihrer Seite (seit 1.2.129; JC_DEV=1, JC_FAKE_MPV=1): je eine Reihe mit den uebrigen Titeln, hoechstens drei
// Reihen und zwanzig Titel, ueber "Empfohlen" und "Aehnliche Titel"; die Ueberschrift fuehrt zur Kollektion und zurueck. Reihen, die nachkommen, verschieben
// nichts, was der Nutzer schon sieht (ui.js lateRow), auch nicht "Empfohlen". Dazu die Seite einer Kollektion: ohne gemerkte Wahl nach Jahr wie die Reihe.
// "Gesehen" an einer Kollektion zeigen auch die Seiten ihrer Titel und deren Reihen, die Seite einer Person und die Suche; eine Antwort von vorher nimmt den
// Haken nicht zurueck.
// Der Testserver kennt fuenf Kollektionen (POST /__debug/collections), "Iron Meridian" liegt in vier.
const path = require('node:path');
const { BrowserWindow } = require('electron');
const { server, items, persons, state, SEERR, secondVersionId } = require('../mock-server');

const BASE = 'http://127.0.0.1:8097';
const SIMILAR = 'Ähnliche Titel';
const BY_YEAR = 'ProductionYear,PremiereDate,SortName';

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(!!ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const same = (name, got, want) => check(name, JSON.stringify(got) === JSON.stringify(want), JSON.stringify(got));
  const errors = [];
  ctx.win.webContents.on('console-message', (e) => (e.level === 'error' || e.level >= 3) && errors.push(e.message));
  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  const debug = (what) => fetch(`${BASE}/__debug/${what}`, { method: 'POST' }).then((r) => r.json());
  await debug('collections?on=1');
  SEERR.related.set('movie:4242:recommendations', [{ id: 7001, mediaType: 'movie', title: 'Trend Film Eins', releaseDate: '2026-02-01', posterPath: '/trendposter0001.jpg' }]); // "Paper Moons"
  ctx.win.setContentSize(1440, 900);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);

  const byName = (type, name) => [...items.values()].find((i) => i.Type === type && i.Name === name);
  const film = byName('Movie', 'Iron Meridian').Id;
  const paper = byName('Movie', 'Paper Moons').Id;
  const crimson = byName('Movie', 'Crimson Tide Rising').Id;
  const show = byName('Series', 'Harbor Lights').Id;
  const sea = byName('BoxSet', 'Abenteuer auf See').Id;
  const northlight = byName('BoxSet', 'Northlight-Klassiker').Id;

  // ---------- Helfer ----------
  const until = async (js, ms = 6000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(60);
    }
    return false;
  };
  const stands = `!!document.querySelector('.detail .detail-actions [data-action="play"]')`;
  const go = async (hash, ready = stands) => {
    await ctx.run(`location.hash = '#/home'`);
    await until(`!!document.querySelector('.home')`);
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    return until(ready);
  };
  const openItem = (id) => go(`#/item/${id}`);
  const ROWS = `[...document.querySelectorAll('.detail .detail-related .row:not([hidden])')]`; // ohne die, die noch warten
  const titles = () => ctx.run(`${ROWS}.map((r) => r.querySelector('h2').textContent)`);
  const hasRow = (title) => `${ROWS}.some((r) => r.querySelector('h2').textContent === ${JSON.stringify(title)})`;
  const cardsOf = (title) => ctx.run(`[...(${ROWS}.find((r) => r.querySelector('h2').textContent === ${JSON.stringify(title)})?.querySelectorAll('.card .l1') ?? [])].map((l) => l.textContent)`);
  const similarStands = () => until(hasRow(SIMILAR));
  /** Klickt die Ueberschrift dieser Reihe (init: Tasten der Maus). false: die Seite hat den Klick selbst behandelt. */
  const clickTitle = (title, init = {}) => ctx.run(`${ROWS}.find((r) => r.querySelector('h2').textContent === ${JSON.stringify(title)})?.querySelector('.row-title')?.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, ...${JSON.stringify(init)} }))`);
  const inLibrary = (id) => `location.hash === '#/library/${id}' && document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 0`;
  const libraryCards = () => ctx.run(`[...document.querySelectorAll('.library .grid .card .l1')].map((l) => l.textContent)`);
  const sortedBy = () => ctx.run(`document.querySelector('.library .lib-sort')?.textContent.trim()`);
  const step = () => ctx.run(`history.state?.jc`);
  const asked = () => state.log.filter((l) => l.at === '/Items collections').length;
  /** Oberkante des Elements mit dieser Ueberschrift, null, wenn es nicht da ist. */
  const topOf = (heading) => ctx.run(`(() => { const h = [...document.querySelectorAll('.detail h2')].find((x) => x.textContent === ${JSON.stringify(heading)}); return h ? Math.round(h.getBoundingClientRect().top) : null; })()`);
  const scrollTo = async (heading, block = 'center') => {
    await ctx.run(`[...document.querySelectorAll('.detail h2')].find((x) => x.textContent === ${JSON.stringify(heading)})?.scrollIntoView({ block: '${block}' })`);
    await ctx.wait(300);
  };
  const shot = (name) => ctx.capture(path.join(out, `TC-${name}.png`));
  const pickMenu = async (label) => {
    await until(`!!document.querySelector('.menu:not(.closing) .menu-item')`, 2000);
    await ctx.wait(250);
    const ok = await ctx.run(`(() => { const b = [...[...document.querySelectorAll('.menu:not(.closing)')].at(-1).querySelectorAll('.menu-item')].find((x) => x.querySelector('.lbl')?.textContent.startsWith(${JSON.stringify(label)})); b?.click(); return !!b; })()`);
    await ctx.wait(350);
    return ok;
  };

  // =============== 1. Welche Reihen, in welcher Folge ===============
  state.log.length = 0;
  check('Film in vier Kollektionen: seine Seite steht', await openItem(film));
  await until(hasRow('Nachtfahrten'));
  await similarStands();
  same('...drei Reihen in der Folge des Servers, ueber "Ähnliche Titel"', (await titles()).filter((x) => x !== 'Empfohlen'), ['Abenteuer auf See', 'Meridian-Reihe', 'Nachtfahrten', SIMILAR]);
  same('...mit den uebrigen Titeln, die aeltesten zuerst, ohne den Film selbst', [await cardsOf('Abenteuer auf See'), await cardsOf('Meridian-Reihe'), await cardsOf('Nachtfahrten')], [['Crimson Tide Rising', 'Harbor Lights'], ['Echoes of Tomorrow', 'Solar Winds'], ['Last Train to Elysium']]);
  const order = await ctx.run(`[...document.querySelectorAll('.detail .detail-body h2')].map((h) => h.textContent)`);
  check('...unter der Besetzung', order.indexOf('Besetzung') >= 0 && order.indexOf('Besetzung') < order.indexOf('Abenteuer auf See'), JSON.stringify(order));
  const head = await ctx.run(`(() => { const a = ${ROWS}[0]?.querySelector('.row-head > a.row-title'); return a && [a.getAttribute('href'), a.getAttribute('aria-label'), !!a.querySelector('h2'), !!a.querySelector('svg')]; })()`);
  same('...ihre Ueberschrift ist eine und fuehrt mit Pfeil zur Kollektion', head, [`#/library/${sea}`, 'Abenteuer auf See – Alle', true, true]);
  await scrollTo('Meridian-Reihe');
  await ctx.wait(900);
  await shot('01-film-drei-reihen');

  await openItem(show);
  await until(hasRow('Northlight-Klassiker'));
  same('Serie: ihre zwei Kollektionen', (await titles()).slice(0, 2), ['Abenteuer auf See', 'Northlight-Klassiker']);
  same('...ohne die Serie selbst', await cardsOf('Abenteuer auf See'), ['Crimson Tide Rising', 'Iron Meridian']);

  await openItem(byName('Movie', 'Brightwater').Id);
  await similarStands();
  await ctx.wait(300);
  check('Film allein in seiner Kollektion: keine Reihe', !(await titles()).includes('Brightwater'), JSON.stringify(await titles()));

  state.log.length = 0;
  await openItem(byName('Movie', 'Aurora Protocol').Id);
  await until(hasRow('Northlight-Klassiker'));
  const many = await cardsOf('Northlight-Klassiker');
  check('Grosse Kollektion: zwanzig von 25 Titeln', many.length === 20 && !many.includes('Aurora Protocol'), `${many.length}`);
  const query = state.log.find((l) => l.at === '/Items list' && l.parentId === northlight);
  same('...mehr holt sie auch nicht', [query?.limit, query?.sortBy, query?.sortOrder], ['21', BY_YEAR, 'Ascending']);
  await scrollTo('Northlight-Klassiker');
  await ctx.wait(900);
  await shot('02-zwanzig-titel');

  await openItem([...items.values()].find((i) => i.Type === 'Episode' && i.SeriesId === show).Id);
  await ctx.wait(1200);
  same('Folge: keine Reihe', await titles(), []);

  // Ab Jellyfin 12 hat jede Fassung eine eigene Kennung ("Weiterschauen" oeffnet die zuletzt gespielte), und nur die Hauptfassung nennt ihre Kollektionen
  await debug('variants?on=1&jellyfin=12');
  state.log.length = 0;
  await openItem(secondVersionId(film));
  await until(hasRow('Nachtfahrten'));
  same('Andere Fassung des Films: dieselben Reihen', (await titles()).slice(0, 3), ['Abenteuer auf See', 'Meridian-Reihe', 'Nachtfahrten']);
  same('...ohne den Film selbst', await cardsOf('Meridian-Reihe'), ['Echoes of Tomorrow', 'Solar Winds']);
  same('...gefragt erst unter ihr, dann unter der Hauptfassung', state.log.filter((l) => l.at === '/Items collections').map((l) => l.id), [secondVersionId(film), film]);
  await debug('variants?on=0');

  // =============== 2. Zur Kollektion und zurueck ===============
  await openItem(film);
  await until(hasRow('Abenteuer auf See'));
  const steps = await ctx.run(`history.length`);
  await clickTitle('Abenteuer auf See');
  check('Ueberschrift: die Seite der Kollektion', await until(inLibrary(sea)));
  same('...in derselben Folge wie die Reihe, das Menue "Sortieren" zeigt sie', [await sortedBy(), await libraryCards()], ['Sortierung: Erscheinungsdatum ↑', ['Crimson Tide Rising', 'Harbor Lights', 'Iron Meridian']]);
  await ctx.wait(900);
  await shot('03-kollektion');
  const collectionStep = await step();
  await ctx.run(`document.querySelector('.library .card[data-item-id="${crimson}"]')?.click()`);
  await until(`location.hash === '#/item/${crimson}' && ${hasRow('Abenteuer auf See')}`);
  await clickTitle('Abenteuer auf See');
  await until(inLibrary(sea));
  check('Von dort zu einem Film und ueber die Ueberschrift wieder zurueck: derselbe Schritt im Verlauf', (await step()) === collectionStep && (await ctx.run(`history.length`)) === steps + 2, `${await ctx.run('history.length')} nach ${steps}`);
  await ctx.run(`history.back()`);
  check('...und "Zurueck" fuehrt zum ersten Film', await until(`location.hash === '#/item/${film}'`));
  await ctx.wait(400);
  check('Mit Strg gehoert der Klick dem Browser', (await clickTitle('Abenteuer auf See', { ctrlKey: true })) === true && (await ctx.run('location.hash')) === `#/item/${film}`);
  await ctx.run(`history.forward()`);
  await until(inLibrary(sea));
  await ctx.run(`document.querySelector('.library .card[data-item-id="${crimson}"]')?.click()`);
  await until(`location.hash === '#/item/${crimson}' && ${hasRow('Abenteuer auf See')}`);
  await ctx.wait(500);
  ctx.win.webContents.focus();
  await ctx.run(`${ROWS}[0]?.querySelector('.row-title')?.focus()`);
  for (const type of ['keyDown', 'char', 'keyUp']) ctx.win.webContents.sendInputEvent({ type, keyCode: type === 'char' ? '\r' : 'Return' });
  await until(inLibrary(sea), 3000);
  check('Mit der Eingabetaste ebenso', (await step()) === collectionStep && (await ctx.run('location.hash')) === `#/library/${sea}`, await ctx.run('location.hash'));

  // Auch jeder andere Reihentitel mit Ziel: "Neu in …" der Startseite, aus der Bibliothek kommend
  const movies = await ctx.run(`(async () => (await window.jc.api('getViews')).find((v) => v.CollectionType === 'movies').Id)()`);
  await go(`#/library/${movies}`, inLibrary(movies));
  const libraryStep = await step();
  await ctx.run(`location.hash = '#/home'`);
  const latest = `document.querySelector('.home .row-title[href="#/library/${movies}"]')`;
  await until(`!!${latest}`);
  await ctx.run(`${latest}?.click()`);
  await until(inLibrary(movies));
  check('Reihentitel der Startseite: liegt die Bibliothek direkt darunter, geht es zurueck', (await step()) === libraryStep);

  // =============== 3. Die Sortierung einer Kollektion merken und zuruecksetzen ===============
  const memory = () => ctx.run(`(() => { const k = Object.keys(localStorage).find((x) => x.startsWith('jc:libfilters:') && x !== 'jc:libfilters:migrated'); return k ? JSON.parse(localStorage.getItem(k)).libraries : null; })()`);
  const chooseSort = async (name) => {
    await ctx.run(`document.querySelector('.library .lib-sort').click()`);
    await pickMenu(name);
  };
  await go('#/settings/libraries', `!!document.querySelector('.settings-panel .switch')`);
  await ctx.run(`document.querySelector('.settings-panel .switch[aria-checked="false"]')?.click()`);
  await go(`#/library/${sea}`, inLibrary(sea));
  await chooseSort('Name');
  await until(`document.querySelector('.library .grid .card .l1')?.textContent === 'Crimson Tide Rising' && /Name/.test(document.querySelector('.library .lib-sort').textContent)`);
  await go('#/settings/account', `!!document.querySelector('.settings')`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('reload-data'))`); // auch verlassene Seiten entstehen neu
  await ctx.wait(600);
  await go(`#/library/${sea}`, inLibrary(sea));
  same('Merken an: "Name" gilt beim naechsten Oeffnen weiter', await sortedBy(), 'Sortierung: Name ↑');
  await chooseSort('Erscheinungsdatum');
  await chooseSort('Erscheinungsdatum');
  await ctx.wait(400);
  same('...zurueck auf "Erscheinungsdatum ↑", die Grundeinstellung hier: nichts mehr gemerkt', [await sortedBy(), await memory()], ['Sortierung: Erscheinungsdatum ↑', {}]);
  await ctx.run(`[...document.querySelectorAll('.library .seg')].find((b) => b.textContent === 'Favoriten').click()`);
  await until(`!document.querySelector('.library .lib-reset').hidden`);
  await ctx.run(`document.querySelector('.library .lib-reset').click()`);
  await until(`document.querySelectorAll('.library .grid .card:not(.sk-card)').length === 3`);
  same('"Filter zurücksetzen" behaelt die Sortierung', [await sortedBy(), await libraryCards()], ['Sortierung: Erscheinungsdatum ↑', ['Crimson Tide Rising', 'Harbor Lights', 'Iron Meridian']]);

  // =============== 4. Ein Server ohne die Abfrage, eine Stoerung ===============
  await debug('fault?collections=404&count=1');
  state.log.length = 0;
  await openItem(film);
  await similarStands();
  await ctx.wait(400);
  check('404 (Server vor Jellyfin 12): keine Reihe, kein Hinweis', !(await titles()).includes('Abenteuer auf See') && !(await ctx.run(`!!document.querySelector('.toast, .notice-cap:not([hidden]) .notice, .page-status')`)) && asked() === 1, JSON.stringify(await titles()));
  await openItem(byName('Movie', 'Solar Winds').Id);
  check('...beim naechsten Titel wird wieder gefragt', (await until(hasRow('Meridian-Reihe'))) && asked() === 2, `${asked()} Fragen`);

  await debug('fault?items=500&collections=500');
  await go(`#/item/${paper}`, `!!document.querySelector('.detail .page-status')`);
  await debug('fault?clear=1');
  await ctx.run(`[...document.querySelectorAll('.detail .page-status button')].find((b) => /Erneut/.test(b.textContent))?.click()`);
  const retried = (await until(hasRow('Northlight-Klassiker'))) && (await until(hasRow('Empfohlen')));
  await similarStands();
  check('"Erneut versuchen": die Kollektion und "Empfohlen" kommen auch', retried, JSON.stringify(await titles()));

  // =============== 5. Die Antwort kommt spaet ===============
  const late = async (id, hold = 'collections=hold') => {
    await debug(`delay?${hold}`);
    const ok = await openItem(id);
    await similarStands();
    await ctx.wait(700);
    return ok;
  };
  const release = async (what = 'collections=0') => {
    await debug(`delay?${what}`);
    await ctx.wait(900);
  };
  check('Die Seite wartet nicht auf die Kollektionen', (await late(film)) && !(await titles()).includes('Abenteuer auf See'));
  await release();
  same('...am Anfang der Seite erscheinen sie, wenn sie da sind', (await titles()).filter((x) => x !== 'Empfohlen').length, 4);

  await late(film);
  await ctx.run(`document.getElementById('view').scrollTo({ top: 60 })`);
  await ctx.wait(200);
  await release();
  check('Gerollt, die Stelle aber noch unter dem Bild: sie erscheinen', (await titles()).includes('Abenteuer auf See'));

  await late(film);
  await scrollTo(SIMILAR);
  const before = await topOf(SIMILAR);
  await release();
  same('Bis dorthin gerollt: nichts rueckt, die Reihe fehlt vorerst', [await topOf(SIMILAR), (await titles()).includes('Abenteuer auf See')], [before, false]);
  await shot('04-spaet-nichts-rueckt');
  const card = `${ROWS}.find((r) => r.querySelector('h2').textContent === '${SIMILAR}').querySelectorAll('a.card')[1]`;
  const cardTop = await ctx.run(`Math.round(${card}.getBoundingClientRect().top)`);
  await ctx.run(`${card}.focus({ preventScroll: true }); ${card}.click()`);
  await until(`location.hash !== '#/item/${film}' && ${stands}`);
  await ctx.wait(500);
  await ctx.run(`history.back()`);
  await until(`location.hash === '#/item/${film}'`);
  await ctx.wait(900);
  check('...beim naechsten Besuch ("Zurueck") steht sie da', (await titles()).slice(0, 3).join() === 'Abenteuer auf See,Meridian-Reihe,Nachtfahrten', JSON.stringify(await titles()));
  const again = await ctx.run(`[Math.round(${card}.getBoundingClientRect().top), document.activeElement === ${card}]`);
  check('...die Karte, von der man kam, ist mit dem Fokus an ihrem Platz', Math.abs(again[0] - cardTop) <= 2 && again[1], `${cardTop} -> ${JSON.stringify(again)}`);

  await late(film);
  await scrollTo('Informationen');
  await release();
  await openItem(film);
  check('...ebenso, wenn man den Film neu oeffnet', await until(hasRow('Abenteuer auf See')));

  await late(film);
  await scrollTo(SIMILAR);
  await release();
  await ctx.run(`location.hash = '#/item/${crimson}'`);
  await until(`location.hash === '#/item/${crimson}' && ${stands}`);
  await ctx.wait(700);
  await ctx.run(`document.querySelector('.detail [data-action="played"]').click()`);
  await until(`window.jc.api('getItem', '${crimson}').then((i) => i.UserData.Played)`);
  await ctx.run(`history.back()`);
  await until(`location.hash === '#/item/${film}' && ${hasRow('Abenteuer auf See')}`);
  check('Waehrend die Reihe wartete, wurde einer ihrer Titel gesehen: ihre Karte zeigt es', await until(`!!${ROWS}[0].querySelector('.card[data-item-id="${crimson}"] .corner.played')`, 2500));
  await ctx.run(`window.jc.api('setPlayed', '${crimson}', false)`);

  // Grosses Fenster: die Stelle ist von Anfang an im Bild
  ctx.win.webContents.setZoomFactor(0.5);
  await ctx.wait(300);
  await late(film);
  const inView = await ctx.run(`(() => { const h = [...document.querySelectorAll('.detail h2')].find((x) => x.textContent === '${SIMILAR}'); return h.getBoundingClientRect().top < innerHeight; })()`);
  await release();
  check('Grosses Fenster, die Stelle von Anfang an im Bild: die Reihe geht nicht verloren', inView && (await titles()).includes('Abenteuer auf See'), `im Bild ${inView}`);
  await late(film);
  await ctx.run(`${card}.focus({ preventScroll: true })`);
  const focused = await ctx.run(`Math.round(${card}.getBoundingClientRect().top)`);
  await release();
  same('...steht der Fokus schon darunter, rueckt nichts', [await ctx.run(`Math.round(${card}.getBoundingClientRect().top)`), (await titles()).includes('Abenteuer auf See')], [focused, false]);
  ctx.win.webContents.setZoomFactor(1);
  await ctx.wait(300);

  // Dieselbe Regel fuer "Empfohlen"
  await late(paper, 'seerr=/movie/4242/recommendations');
  await scrollTo('Informationen');
  const infoTop = await topOf('Informationen');
  await release('seerr=0');
  same('"Empfohlen" spaet: "Informationen" rueckt nicht weg', [await topOf('Informationen'), (await titles()).includes('Empfohlen')], [infoTop, false]);
  await ctx.run(`location.hash = '#/requests'`);
  await until(`location.hash === '#/requests' && !document.querySelector('.detail .detail-actions')?.checkVisibility()`);
  await ctx.run(`import('./js/views/request-card.js').then((m) => m.showStatuses([{ mediaType: 'movie', id: 7001, status: 2 }]))`);
  await ctx.run(`history.back()`);
  await until(`location.hash === '#/item/${paper}' && ${hasRow('Empfohlen')}`);
  check('...wurde einer ihrer Titel inzwischen angefragt, bietet seine Karte es nicht noch einmal an', await ctx.run(`(() => { const r = ${ROWS}.find((x) => x.querySelector('h2').textContent === 'Empfohlen'); return r.querySelectorAll('.req-card').length === 1 && !r.querySelector('.card-add'); })()`));
  await openItem(paper);
  check('...beim naechsten Besuch steht "Empfohlen" unter der Kollektion, ueber "Ähnliche Titel"', (await until(hasRow('Empfohlen'))) && (await similarStands()) && (await until(hasRow('Northlight-Klassiker'))) && JSON.stringify(await titles()) === JSON.stringify(['Northlight-Klassiker', 'Empfohlen', SIMILAR]), JSON.stringify(await titles()));

  // =============== 6. Eine stehende Seite tauscht nur Karten ===============
  await openItem(film);
  await until(hasRow('Nachtfahrten'));
  await similarStands();
  await ctx.wait(500);
  await scrollTo('Abenteuer auf See');
  await ctx.run(`(() => { for (const n of document.querySelectorAll('.detail .detail-related .row, .detail .detail-related .card')) n.stood = true; })()`);
  state.log.length = 0;
  const crimsonCard = `${ROWS}[0].querySelector('.card[data-item-id="${crimson}"]')`;
  await ctx.run(`(() => { const r = ${crimsonCard}.getBoundingClientRect(); ${crimsonCard}.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: r.left + 40, clientY: r.top + 60 })); })()`);
  await pickMenu('Als gesehen markieren');
  await until(`!!${crimsonCard}.querySelector('.corner.played')`);
  const swapped = await ctx.run(`[!!${crimsonCard}.querySelector('.corner.played'), ${ROWS}.every((r) => r.stood), [...document.querySelectorAll('.detail .detail-related .card')].filter((c) => !c.stood).every((c) => c.dataset.itemId === '${crimson}')]`);
  same('"Gesehen" an einer Karte: nur sie ist neu, die Reihen bleiben', [...swapped, asked()], [true, true, true, 0]);
  const stood = await topOf('Abenteuer auf See');
  await ctx.run(`document.querySelector('.detail [data-action="more"]').click()`);
  await pickMenu('Metadaten');
  await pickMenu('Fehlende Metadaten');
  await ctx.wait(4800); // die Seite laedt den Titel nach 3,5 s neu
  same('Metadaten neu geladen, waehrend man bei den Reihen steht: sie bleiben, wo sie sind', [await topOf('Abenteuer auf See'), await ctx.run(`${ROWS}.filter((r) => r.stood).length`)], [stood, 4]);

  // =============== 7. "Gesehen" an einer Kollektion ===============
  const overview = byName('CollectionFolder', 'Sammlungen').Id;
  const seaCard = `document.querySelector('.library .card[data-item-id="${sea}"]')`;
  const setPlayed = (id, on) => ctx.run(`window.jc.api('setPlayed', '${id}', ${on})`);
  await setPlayed(sea, false);
  await openItem(film);
  await until(hasRow('Nachtfahrten'));
  await similarStands();
  await ctx.run(`(() => { for (const r of ${ROWS}) r.stood = true; })()`);
  await ctx.run(`location.hash = '#/library/${overview}'`);
  await until(inLibrary(overview));
  same('Karte einer Kollektion: die ungesehenen Titel darin, zwei Filme und zwanzig Folgen', await ctx.run(`${seaCard}.querySelector('.corner')?.textContent`), '22');
  await ctx.run(`(() => { document.querySelector('.library .grid').stood = true; const r = ${seaCard}.getBoundingClientRect(); ${seaCard}.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: r.left + 40, clientY: r.top + 60 })); })()`);
  await pickMenu('Als gesehen markieren');
  check('"Gesehen" an der Kollektion: ihre Karte zeigt es', await until(`!!${seaCard}.querySelector('.corner.played')`));
  await ctx.run(`history.back()`);
  const filmSeen = await until(`location.hash === '#/item/${film}' && document.querySelector('.detail [data-action="played"]')?.classList.contains('on')`, 2500);
  const rowSeen = await until(`${ROWS}[0].querySelectorAll('.card .corner.played').length === 2`, 2500);
  same('...die Seite eines Films darin ebenso, samt den Karten ihrer Reihe; die Reihen bleiben stehen', [filmSeen, rowSeen, await ctx.run(`${ROWS}.every((r) => r.stood)`)], [true, true, true]);
  await scrollTo('Abenteuer auf See');
  await shot('09-kollektion-gesehen');
  await ctx.run(`document.querySelector('.detail [data-action="played"]').click()`);
  await until(`window.jc.api('getItem', '${film}').then((i) => !i.UserData.Played)`);
  await ctx.run(`location.hash = '#/library/${overview}'`);
  const counts = await until(`${seaCard}?.querySelector('.corner')?.textContent === '1'`, 2500);
  same('Ein Film darin wieder ungesehen: die verlassene Seite der Kollektionen zaehlt ihn', [counts, await ctx.run(`!!document.querySelector('.library .grid').stood`)], [true, true]);

  // Antworten, die beim Server vor der Aenderung entstanden und danach ankommen
  const { api } = ctx.backend;
  let gate = null;
  ctx.backend.api = async (method, args) => {
    const held = ['getItems', 'getPersonItems', 'search'].includes(method) && gate;
    const answer = await api(method, args);
    await held;
    return answer;
  };
  const hold = () => {
    let open;
    gate = new Promise((resolve) => (open = resolve));
    return () => ((gate = null), open());
  };
  const change = async (id, on) => {
    await setPlayed(id, on);
    await ctx.run(`import('./js/actions.js').then((m) => void m.itemStateChanged({ Id: '${id}' }))`);
    await ctx.wait(400);
  };
  await setPlayed(sea, false);
  await debug('delay?collections=hold');
  await openItem(film);
  await similarStands();
  let release7 = hold();
  await debug('delay?collections=0');
  await ctx.wait(500); // die Titel der Reihe sind unterwegs
  await change(crimson, true);
  release7();
  check('Gesehen, waehrend die Reihe unterwegs war: ihre Karte zeigt es', (await until(hasRow('Abenteuer auf See'))) && (await until(`!!${crimsonCard}.querySelector('.corner.played')`, 2500)));
  release7 = hold();
  await change(crimson, false);
  gate = null; // nur die erste Antwort bleibt liegen
  await change(crimson, true);
  release7();
  await ctx.wait(400);
  check('Zwei Aenderungen, die erste Antwort kommt zuletzt: es gilt die zweite', await ctx.run(`!!${crimsonCard}.querySelector('.corner.played')`));

  // Seite einer Person und Suche laden ganz nach und bauen nur neu, was anders dasteht: es zaehlt, was die Karten zeigen
  const mara = [...persons.values()].find((p) => p.Name === 'Mara Ellison').Id;
  const filmCard = `document.querySelector('#view .card[data-item-id="${film}"]')`;
  const seriesCorner = `document.querySelector('#view .card[data-item-id="${byName('BoxSet', 'Meridian-Reihe').Id}"] .corner')`;
  for (const [place, hash] of [['Seite einer Person', `#/person/${mara}`], ['Suche', '#/search?q=meridian']]) {
    await setPlayed(sea, false);
    await go(hash, `!!${filmCard}`);
    const unseen = await ctx.run(`Number(${seriesCorner}?.textContent)`);
    await change(film, true);
    const seen = await until(`!!${filmCard}.querySelector('.corner.played')`, 2500);
    if (place === 'Suche') check('Suche: die Karte der Kollektion daneben zaehlt den gesehenen Film nicht mehr', unseen > 1 && (await until(`Number(${seriesCorner}?.textContent) === ${unseen - 1}`, 2500)), String(unseen));
    await setPlayed(sea, false);
    await ctx.run(`import('./js/actions.js').then((m) => void m.itemStateChanged({ Id: '${sea}', Type: 'BoxSet' }))`);
    const back = await until(`!!${filmCard} && !${filmCard}.querySelector('.corner.played')`, 2500);
    same(`${place}: ein Film gesehen, danach die ganze Kollektion ungesehen: die Karte zeigt beides`, [seen, back], [true, true]);
    release7 = hold();
    await ctx.run(`import('./js/actions.js').then((m) => m.contentChanged())`);
    await ctx.wait(400);
    gate = null; // nur diese Antwort bleibt liegen
    await change(film, true);
    release7();
    await ctx.wait(500);
    check('...eine Antwort von vorher nimmt der Karte den Haken nicht', await ctx.run(`!!${filmCard}.querySelector('.corner.played')`));
  }
  ctx.backend.api = api;
  await setPlayed(sea, false);

  // =============== 8. "Abspielen" an einer Karte ===============
  await openItem(film);
  await until(hasRow('Abenteuer auf See'));
  await ctx.run(`${ROWS}[0]?.querySelector('.card .play-fab')?.click()`);
  const end = Date.now() + 9000;
  while (Date.now() < end && !(ctx.player.cur?.started && !ctx.player.busy)) await ctx.wait(80);
  check('"Abspielen" an einer Karte startet ihren Titel', ctx.player.cur?.item.Id === crimson, ctx.player.cur?.item.Name);
  await ctx.player.stop();
  await ctx.wait(900);

  // =============== 9. Fensterformen und Sprache ===============
  ctx.win.setContentSize(920, 860);
  await openItem(film);
  await until(hasRow('Nachtfahrten'));
  await scrollTo('Meridian-Reihe');
  await ctx.wait(900);
  const narrow = await ctx.run(`(() => { const v = document.getElementById('view'); return { innen: v.scrollWidth, breit: v.clientWidth, rechts: Math.max(...${ROWS}.map((r) => r.querySelector('.row-head').getBoundingClientRect().right)) }; })()`);
  check('Schmales Fenster (920): nichts ragt hinaus', narrow.innen <= narrow.breit && Math.round(narrow.rechts) <= narrow.breit, JSON.stringify(narrow));
  await shot('05-schmal');
  ctx.win.setContentSize(1440, 900);
  ctx.win.webContents.setZoomFactor(1.25);
  await ctx.wait(500);
  await scrollTo('Meridian-Reihe');
  await ctx.wait(700);
  await shot('06-125-prozent');
  ctx.win.webContents.setZoomFactor(1);

  await ctx.run(`window.jc.setSettings({ language: 'en' })`);
  ctx.win.webContents.reload();
  await ctx.wait(2500);
  await openItem(film);
  await until(hasRow('Nachtfahrten'));
  await until(hasRow('More like this'));
  same('Englisch: der Name bleibt wie am Server', [await titles(), await ctx.run(`${ROWS}[0]?.querySelector('.row-title')?.getAttribute('aria-label')`)], [['Abenteuer auf See', 'Meridian-Reihe', 'Nachtfahrten', 'More like this'], 'Abenteuer auf See – All']);
  await scrollTo('Nachtfahrten');
  await ctx.wait(900);
  await shot('07-englisch');
  await clickTitle('Abenteuer auf See');
  await until(inLibrary(sea));
  same('...und die Kollektion', await sortedBy(), 'Sort: Release date ↑');
  check('Keine Fehler in der Konsole', !errors.length, errors.slice(0, 3).join(' | '));

  // Kompakte Ansicht im Browser (die Rueckseite laeuft in der Seite)
  const web = new BrowserWindow({ width: 412, height: 891, useContentSize: true, show: true, backgroundColor: '#0a0b10', webPreferences: { contextIsolation: true, sandbox: true, partition: 'title-collections' } });
  await web.loadFile(path.join(__dirname, '..', '..', 'src', 'web', 'index.html'));
  const ev = (js) => web.webContents.executeJavaScript(js);
  const webUntil = async (js, ms = 9000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ev(js).catch(() => false)) return true;
      await ctx.wait(100);
    }
    return false;
  };
  await webUntil(`!!window.jc?.web`);
  await ev(`window.jc.login({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await webUntil(`!!document.querySelector('.home .rows .row')`);
  await ev(`location.hash = '#/item/${film}'`);
  const compact = await webUntil(`document.documentElement.dataset.compact === 'on' && ${hasRow('Nachtfahrten')}`);
  check('Kompakte Ansicht im Browser: dieselben Reihen', compact && JSON.stringify((await ev(`${ROWS}.map((r) => r.querySelector('h2').textContent)`)).slice(0, 3)) === JSON.stringify(['Abenteuer auf See', 'Meridian-Reihe', 'Nachtfahrten']));
  await ev(`[...document.querySelectorAll('.detail h2')].find((x) => x.textContent === 'Meridian-Reihe')?.scrollIntoView({ block: 'center' })`);
  await ctx.wait(1200);
  await webUntil(`!document.documentElement.classList.contains('is-splash') && !document.getElementById('splash')`);
  await ctx.wait(400);
  await ctx.capture(path.join(out, 'TC-08-kompakt.png'), web);
  web.destroy();

  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
