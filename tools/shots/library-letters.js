// Buchstabenfilter "A–Z", "Filter zurücksetzen" und "Filter und Sortierung merken" der Mediatheken (Apple Build 115: 115.3, 115.4; Plan-Apple-B115 N1).
//  - A–Z: die Buchstaben kommen beim Zeigen auf den Knopf (Katalog ohne Bilder, ohne Stand, ohne Gesamtzahl, ohne Grenze, mit SortName), nur Buchstaben
//    mit Titeln, "#" ganz unten, Sortiername des Servers (Artikel weg), Umlaute unter ihrem Grundbuchstaben; die Titel eines Buchstabens in der
//    Reihenfolge des Servers, geladen ueber ihre Kennungen
//  - "Filter zurücksetzen" nur, solange gefiltert wird; es behaelt die Sortierung
//  - Merken je Profil, Standard aus (Einstellungen > Mediatheken); aus: die Bibliothek oeffnet mit der Grundeinstellung; an: mit der letzten Auswahl;
//    ein gemerkter Buchstabe ohne Titel faellt allein auf "Alle"; Ausschalten verwirft; die Auswahl der Version vor 1.2.60 ("lib:<Bibliothek>") wird
//    einmal uebernommen (Schalter an)
//  - Sortieren (Apple 121.10): Symbole, der Haken vorn in eigener Spalte, dieselbe Sortierung noch einmal dreht die Richtung (gemerkt), "Zufall"
//    hat keine Richtung
// Eigener Port 8961.
//   powershell -NoProfile -ExecutionPolicy Bypass -File tools\test-shots.ps1 -Names library-letters
const path = require('node:path');
const { server, items, state, add, MOVIES_VIEW } = require('../mock-server');
const LF = require('../../src/shared/library-filter');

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

  // Zwei Titel fuer die Sonderfaelle: Ziffer vorn ("#") und Umlaut vorn (unter A)
  const template = [...items.values()].find((i) => i.Type === 'Movie' && i.ParentId === MOVIES_VIEW.Id);
  add({ ...template, Id: 'a1b2c3d4e5f60718293a4b5c6d7e8f90', Name: '2001: Odyssee', DateCreated: new Date(Date.now() - 400 * 864e5).toISOString() });
  add({ ...template, Id: 'b1b2c3d4e5f60718293a4b5c6d7e8f91', Name: 'Ärger im Paradies', DateCreated: new Date(Date.now() - 401 * 864e5).toISOString() });
  const movies = [...items.values()].filter((i) => i.Type === 'Movie' && i.ParentId === MOVIES_VIEW.Id && !i.PartOf);
  const sortName = (n) => n.replace(/^(the|a|an)\s+/i, '');
  const expectedLetters = LF.ordered(movies.map((m) => LF.letterFor(sortName(m.Name))));
  const titlesOf = (letter) => movies.filter((m) => LF.letterFor(sortName(m.Name)) === letter).map((m) => m.Name).sort((a, b) => (a > b ? 1 : a < b ? -1 : 0));

  const PORT = 8961;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  await ctx.wait(400);
  ctx.win.setContentSize(1440, 900);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:${PORT}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);

  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const shot = (name) => ctx.capture(path.join(out, name));
  // Nur das gezeigte Ergebnis zaehlt: beim Wechsel blendet das alte noch aus (`.swapping`, Apple 115.5), bis das neue da ist
  const cards = () => ctx.run(`[...document.querySelectorAll('.library .grid:not(.swapping) .card:not(.sk-card)')].map((a) => a.title)`);
  const head = () =>
    ctx.run(`(() => {
      const c = document.querySelector('.library .lib-controls');
      return {
        letter: c?.querySelector('.lib-letter')?.textContent.trim() ?? null,
        sort: c?.querySelector('.lib-sort')?.textContent.trim() ?? null,
        genre: c?.querySelector('.lib-genre')?.textContent.trim() ?? null,
        seg: c?.querySelector('.seg.on')?.textContent ?? null,
        reset: !!c?.querySelector('.lib-reset') && !c.querySelector('.lib-reset').hidden,
        count: document.querySelector('.library .lib-title .count')?.textContent ?? ''
      };
    })()`);
  const menu = () => ctx.run(`[...document.querySelectorAll('.menu:not(.closing) .menu-item')].map((b) => ({ l: b.querySelector('.lbl').textContent, on: b.classList.contains('selected'), off: b.disabled }))`);
  const pick = (label) => ctx.run(`[...document.querySelectorAll('.menu:not(.closing) .menu-item')].find((b) => b.querySelector('.lbl').textContent === ${JSON.stringify(label)})?.click()`);
  const esc = () => ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  // "A–Z" oeffnen und warten, bis die Buchstaben im Menue stehen (nicht mehr "Wird geladen …")
  const openLetters = async () => {
    await ctx.run(`document.querySelector('.library .lib-letter').click()`);
    return waitFor(`[...document.querySelectorAll('.menu:not(.closing) .menu-item')].some((b) => !b.disabled && b.querySelector('.lbl').textContent !== 'Alle')`);
  };
  const openMovies = async () => {
    await ctx.run(`location.hash = '#/home'`);
    await ctx.wait(300);
    await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
    await ctx.wait(1500);
    await ctx.run(`location.hash = '#/movies'`);
    return waitFor(`document.querySelectorAll('.library .grid:not(.swapping) .card:not(.sk-card)').length > 0 && !!document.querySelector('.library .lib-letter')`, 10000);
  };
  const catalogCalls = () => state.log.filter((l) => l.at === '/Items list' && (l.fields ?? '').split(',').includes('SortName'));
  const memoryKeys = () => ctx.run(`Object.keys(localStorage).filter((k) => k.startsWith('jc:libfilters:') && k !== 'jc:libfilters:migrated')`);
  const memory = async () => {
    const [k] = await memoryKeys();
    return k ? JSON.parse(await ctx.run(`localStorage.getItem(${JSON.stringify(k)})`)) : null;
  };
  const switchOn = () => ctx.run(`(() => { const s = document.querySelector('.settings-panel .switch'); return s ? s.getAttribute('aria-checked') === 'true' : null; })()`);
  const setSwitch = async (on) => {
    await ctx.run(`location.hash = '#/settings/libraries'`);
    await waitFor(`!!document.querySelector('.snav.on[href="#/settings/libraries"]') && !!document.querySelector('.settings-panel .switch')`);
    await ctx.wait(500);
    if ((await switchOn()) !== on) await ctx.run(`document.querySelector('.settings-panel .switch').click()`);
    await ctx.wait(300);
  };

  // ---------- Einstellungen > Mediatheken: Standard aus ----------
  await ctx.run(`location.hash = '#/settings/libraries'`);
  await waitFor(`!!document.querySelector('.snav.on[href="#/settings/libraries"]')`);
  await ctx.wait(700);
  const page = await ctx.run(`({ title: document.querySelector('.snav.on')?.textContent.trim(), label: document.querySelector('.settings-panel .setting-label')?.textContent, foot: document.querySelector('.settings-panel .group-foot')?.textContent })`);
  check('Einstellungen > Mediatheken: Schalter "Filter und Sortierung merken" mit Erklaerung, Standard aus', /Mediatheken/.test(page.title ?? '') && page.label === 'Filter und Sortierung merken' && /je Mediathek\. Gilt für dieses Profil\./.test(page.foot ?? '') && (await switchOn()) === false, JSON.stringify(page));
  await shot('LL-01-einstellungen-mediatheken.png');

  // ---------- A–Z ----------
  check('Filme: Knopf "A–Z: Alle" neben dem Genre, kein "Filter zurücksetzen" ohne Filter', (await openMovies()) && (await head()).letter === 'A–Z: Alle' && !(await head()).reset, JSON.stringify(await head()));
  state.log.length = 0;
  await ctx.run(`document.querySelector('.library .lib-letter').dispatchEvent(new PointerEvent('pointerenter'))`);
  await ctx.wait(600);
  const calls = catalogCalls();
  const c0 = calls[0] ?? {};
  check('Zeigen auf "A–Z" holt den Katalog: eine Abfrage, nur SortName, ohne Bilder, Stand und Gesamtzahl, ohne Grenze, dieselbe Sortierung', calls.length === 1 && c0.fields === 'SortName' && c0.enableImages === 'false' && c0.enableUserData === 'false' && c0.enableTotalRecordCount === 'false' && !('limit' in c0) && !('startIndex' in c0) && c0.sortBy === 'SortName' && c0.parentId === MOVIES_VIEW.Id, JSON.stringify(calls));
  await ctx.run(`document.querySelector('.library .lib-letter').click()`);
  await waitFor(`!!document.querySelector('.menu:not(.closing) .menu-item')`);
  await ctx.wait(400);
  const m1 = await menu();
  check('Menue: "Alle" (gewaehlt), dann genau die Buchstaben mit Titeln, "#" ganz unten', JSON.stringify(m1.map((e) => e.l)) === JSON.stringify(['Alle', ...expectedLetters]) && m1[0].on && expectedLetters.at(-1) === '#', m1.map((e) => e.l).join(' '));
  check('...nur ein Katalog (das Oeffnen holt nicht noch einmal)', catalogCalls().length === 1, String(catalogCalls().length));
  await shot('LL-02-menue-buchstaben.png');
  const ctlPos = `[...document.querySelectorAll('.library .lib-controls > :not(.lib-reset)')].map((el) => Math.round(el.getBoundingClientRect().left))`;
  const before = await ctx.run(ctlPos);
  await pick('L');
  await waitFor(`/A–Z: L/.test(document.querySelector('.library .lib-letter')?.textContent ?? '')`);
  await waitFor(`document.querySelectorAll('.library .grid:not(.swapping) .card:not(.sk-card)').length === ${titlesOf('L').length}`);
  const hL = await head();
  check('"L": genau die Titel mit Sortiername auf L ("The Last Lighthouse" ohne Artikel), in der Reihenfolge des Servers', JSON.stringify(await cards()) === JSON.stringify(titlesOf('L')), JSON.stringify(await cards()));
  check('...Zahl der Titel, Knopf "A–Z: L", "Filter zurücksetzen" steht da', hL.count === `${titlesOf('L').length} Titel` && hL.letter === 'A–Z: L' && hL.reset, JSON.stringify(hL));
  // Die Beschriftung "A–Z: L" ist schmaler als "A–Z: Alle": was rechts davon steht (Sortierung), bleibt; Ansicht und Genre ruecken hoechstens um diesen Unterschied
  const after = await ctx.run(ctlPos);
  check('...die Sortierung bleibt an ihrem Platz, als "Filter zurücksetzen" erscheint (der Knopf steht vorn)', before.length === 4 && after.length === 4 && after[3] === before[3], JSON.stringify({ before, after }));
  check('...die Titel kamen ueber ihre Kennungen (der Server filtert nie selbst nach Buchstaben)', state.log.some((l) => l.at === '/Items list' && (l.ids ?? '').split(',').length === titlesOf('L').length), JSON.stringify(state.log.filter((l) => l.at === '/Items list').map((l) => Object.keys(l))));
  await ctx.wait(900); // Karten und Menue zu Ende animiert
  await shot('LL-03-buchstabe-l.png');

  // Umlaut und Ziffer
  await openLetters();
  await pick('A');
  await waitFor(`/A–Z: A/.test(document.querySelector('.library .lib-letter')?.textContent ?? '')`);
  await waitFor(`document.querySelectorAll('.library .grid:not(.swapping) .card:not(.sk-card)').length === ${titlesOf('A').length}`);
  check('"A": "Ärger im Paradies" steht unter A (Umlaut unter seinem Grundbuchstaben)', (await cards()).includes('Ärger im Paradies'), JSON.stringify(await cards()));
  await openLetters();
  await pick('#');
  await waitFor(`document.querySelectorAll('.library .grid:not(.swapping) .card:not(.sk-card)').length === 1 && /A–Z: #/.test(document.querySelector('.library .lib-letter')?.textContent ?? '')`);
  check('"#": nur "2001: Odyssee"', JSON.stringify(await cards()) === JSON.stringify(['2001: Odyssee']), JSON.stringify(await cards()));

  // Sortierung, dann zuruecksetzen: die Sortierung bleibt
  await ctx.run(`document.querySelector('.library .lib-sort').click()`);
  await waitFor(`!!document.querySelector('.menu:not(.closing) .menu-item')`);
  await pick('Hinzugefügt');
  await waitFor(`/Hinzugefügt/.test(document.querySelector('.library .lib-sort')?.textContent ?? '')`);
  await ctx.run(`[...document.querySelectorAll('.library .lib-controls .seg')].find((b) => /Ungesehen/.test(b.textContent)).click()`);
  await ctx.wait(800);
  check('Buchstabe bleibt bei anderer Sortierung und Ansicht', (await head()).letter === 'A–Z: #' && (await head()).seg === 'Ungesehen', JSON.stringify(await head()));
  await ctx.run(`document.querySelector('.library .lib-reset').click()`);
  await waitFor(`/A–Z: Alle/.test(document.querySelector('.library .lib-letter')?.textContent ?? '')`);
  await waitFor(`document.querySelectorAll('.library .grid:not(.swapping) .card:not(.sk-card)').length === ${movies.length}`);
  const hR = await head();
  check('"Filter zurücksetzen": Buchstabe und Ansicht zurueck auf alle, alle Titel, die Sortierung bleibt ("Hinzugefügt"), der Knopf verschwindet', hR.letter === 'A–Z: Alle' && hR.seg === 'Alle' && /Hinzugefügt/.test(hR.sort ?? '') && !hR.reset && (await cards()).length === movies.length, JSON.stringify(hR));
  await ctx.run(`[...document.querySelectorAll('.library .lib-controls .seg')].find((b) => /Favoriten/.test(b.textContent)).click()`);
  await waitFor(`!document.querySelector('.library .lib-reset').hidden`, 3000);
  check('Ansicht "Favoriten" allein: "Filter zurücksetzen" erscheint (ohne Neuaufbau der Knoepfe)', (await head()).reset === true, JSON.stringify(await head()));
  await ctx.run(`[...document.querySelectorAll('.library .lib-controls .seg')].find((b) => /Alle/.test(b.textContent)).click()`);
  await ctx.wait(600);

  // ---------- Katalog noch unterwegs: "Wird geladen …", dann die Buchstaben im selben Menue ----------
  state.delays.items = 1200;
  await ctx.run(`document.querySelector('.library .lib-genre').click()`);
  await waitFor(`!!document.querySelector('.menu:not(.closing) .menu-item')`);
  await pick('Drama'); // neue Abfrage: ihr Katalog ist noch nicht da
  await waitFor(`/Drama/.test(document.querySelector('.library .lib-genre')?.textContent ?? '')`);
  await ctx.run(`document.querySelector('.library .lib-letter').click()`);
  await waitFor(`!!document.querySelector('.menu:not(.closing) .menu-item')`);
  await ctx.wait(200);
  const loadingMenu = { items: await menu(), note: await ctx.run(`document.querySelector('.menu:not(.closing) .menu-head.note')?.textContent ?? null`) };
  check('Katalog noch nicht da: nur "Alle" waehlbar, darunter der Hinweis "Wird geladen …" (kein Eintrag)', JSON.stringify(loadingMenu.items) === JSON.stringify([{ l: 'Alle', on: true, off: false }]) && loadingMenu.note === 'Wird geladen …', JSON.stringify(loadingMenu));
  await shot('LL-04-menue-laedt.png');
  const dramaLetters = LF.ordered(movies.filter((m) => (m.Genres ?? []).includes('Drama')).map((m) => LF.letterFor(sortName(m.Name))));
  const arrived = await waitFor(`[...document.querySelectorAll('.menu:not(.closing) .menu-item')].length === ${dramaLetters.length + 1}`, 6000);
  check('...danach stehen die Buchstaben (nur die mit Drama-Titeln) im offenen Menue', arrived && JSON.stringify((await menu()).map((e) => e.l)) === JSON.stringify(['Alle', ...dramaLetters]), JSON.stringify(await menu()));
  await esc();
  // Ein Menue, dessen Eintraege nachkommen, steht danach wie eines, das sie gleich hat (die Liste der Ausgabegeraete: lange Namen, Knopf weit rechts)
  const filled = await ctx.run(`import('./js/ui.js').then(async (ui) => {
    const button = document.createElement('button');
    button.style.cssText = 'position:fixed;top:120px;right:100px;width:220px;height:36px';
    document.body.append(button);
    const names = ['Automatisch', 'Lautsprecher (Realtek High Definition Audio, digitaler Ausgang)'];
    const boxOf = async (load) => {
      const el = ui.openLoadingMenu(button, { load, entries: (list) => list.map((label) => ({ label, selected: false })), failed: '' }, { align: 'right' });
      await new Promise((r) => setTimeout(r, 600));
      const { left, right, height } = el.getBoundingClientRect();
      ui.closeMenu();
      return [left, right, height].map(Math.round);
    };
    const atOnce = await boxOf(() => names);
    const later = await boxOf(() => new Promise((r) => setTimeout(() => r(names), 200)));
    const edge = Math.round(button.getBoundingClientRect().right);
    button.remove();
    return { atOnce, later, edge };
  })`);
  check('Eintraege, die nachkommen: das Menue steht buendig an seinem Knopf und ist so breit und hoch wie mit Eintraegen von Anfang an', filled.later[1] === filled.edge && JSON.stringify(filled.later) === JSON.stringify(filled.atOnce), JSON.stringify(filled));
  state.delays.items = 0;
  await ctx.run(`document.querySelector('.library .lib-reset').click()`);
  await waitFor(`/Alle Genres/.test(document.querySelector('.library .lib-genre')?.textContent ?? '')`);

  // ---------- Merken aus (Standard): neu geoeffnet mit der Grundeinstellung ----------
  await openLetters();
  await pick('M');
  await waitFor(`/A–Z: M/.test(document.querySelector('.library .lib-letter')?.textContent ?? '')`);
  check('Merken aus: neu geoeffnet mit "A–Z: Alle" und Sortierung "Name", nichts gespeichert', (await openMovies()) && (await head()).letter === 'A–Z: Alle' && /Name/.test((await head()).sort ?? '') && (await memory())?.remember !== true, JSON.stringify({ head: await head(), mem: await memory() }));

  // ---------- Merken an ----------
  await setSwitch(true);
  await openMovies();
  await ctx.run(`document.querySelector('.library .lib-sort').click()`);
  await waitFor(`!!document.querySelector('.menu:not(.closing) .menu-item')`);
  await pick('Hinzugefügt');
  await waitFor(`/Hinzugefügt/.test(document.querySelector('.library .lib-sort')?.textContent ?? '')`);
  await openLetters();
  await pick('S');
  await waitFor(`/A–Z: S/.test(document.querySelector('.library .lib-letter')?.textContent ?? '')`);
  const mem1 = await memory();
  check('Merken an: die Auswahl steht je Bibliothek im Profil (Sortierung 1, Buchstabe S)', mem1?.remember === true && mem1.libraries?.[MOVIES_VIEW.Id]?.sort === 1 && mem1.libraries[MOVIES_VIEW.Id].letter === 'S', JSON.stringify(mem1));
  const reopened = (await openMovies()) && (await waitFor(`/A–Z: S/.test(document.querySelector('.library .lib-letter')?.textContent ?? '') && document.querySelectorAll('.library .grid:not(.swapping) .card:not(.sk-card)').length === ${titlesOf('S').length}`));
  check('...neu geoeffnet mit "Hinzugefügt" und "S" (nur die S-Titel)', reopened && /Hinzugefügt/.test((await head()).sort ?? ''), JSON.stringify({ head: await head(), cards: await cards() }));

  // Gemerkter Buchstabe ohne Titel: nur er faellt auf "Alle"
  const [key] = await memoryKeys();
  await ctx.run(`localStorage.setItem(${JSON.stringify(key)}, ${JSON.stringify(JSON.stringify({ remember: true, libraries: { [MOVIES_VIEW.Id]: { sort: 1, filter: 'all', genre: '', letter: 'X' } } }))})`);
  await openMovies();
  const fellBack = await waitFor(`/A–Z: Alle/.test(document.querySelector('.library .lib-letter')?.textContent ?? '') && document.querySelectorAll('.library .grid:not(.swapping) .card:not(.sk-card)').length === ${movies.length}`);
  const mem2 = await memory();
  check('Gemerkter Buchstabe ohne Titel ("X"): faellt auf "Alle", die Sortierung bleibt, gemerkt ohne Buchstaben', fellBack && /Hinzugefügt/.test((await head()).sort ?? '') && mem2?.libraries?.[MOVIES_VIEW.Id]?.letter === null && mem2.libraries[MOVIES_VIEW.Id].sort === 1, JSON.stringify({ head: await head(), mem2 }));

  // Ausschalten verwirft
  await setSwitch(false);
  const mem3 = await memory();
  check('Ausschalten verwirft die gemerkte Auswahl', mem3?.remember === false && Object.keys(mem3.libraries ?? {}).length === 0, JSON.stringify(mem3));
  check('...und die Bibliothek oeffnet wieder mit der Grundeinstellung', (await openMovies()) && /Name/.test((await head()).sort ?? '') && (await head()).letter === 'A–Z: Alle', JSON.stringify(await head()));

  // ---------- Uebernahme der Auswahl der Version vor 1.2.60 ----------
  await ctx.run(`(() => { for (const k of Object.keys(localStorage)) if (k.startsWith('jc:libfilters:')) localStorage.removeItem(k); localStorage.setItem('jc:lib:${MOVIES_VIEW.Id}', JSON.stringify({ sort: 2, filter: 'all', genre: '' })); })()`);
  await openMovies();
  const migrated = await waitFor(`/Erscheinungsdatum/.test(document.querySelector('.library .lib-sort')?.textContent ?? '')`, 3000);
  const mem4 = await memory();
  const legacyGone = await ctx.run(`localStorage.getItem('jc:lib:${MOVIES_VIEW.Id}') === null && localStorage.getItem('jc:libfilters:migrated') === 'true'`);
  check('Aeltere Auswahl ("lib:<Bibliothek>", Sortierung 2): einmal uebernommen, Schalter an, die Bibliothek oeffnet damit, der alte Eintrag ist weg', migrated && mem4?.remember === true && mem4.libraries?.[MOVIES_VIEW.Id]?.sort === 2 && legacyGone, JSON.stringify({ sort: (await head()).sort, mem4, legacyGone }));
  await setSwitch(true);
  check('...im Schalter: an', (await switchOn()) === true);

  // ---------- Sortieren mit Symbolen und Richtung (Apple 121.10) ----------
  // Stand: gemerkt, "Erscheinungsdatum" (aus der Uebernahme oben)
  await openMovies();
  const lists = () => state.log.filter((l) => l.at === '/Items list' && !(l.fields ?? '').split(',').includes('SortName'));
  const openSort = async () => {
    await ctx.run(`document.querySelector('.library .lib-sort').click()`);
    return waitFor(`!!document.querySelector('.menu:not(.closing) .menu-item')`);
  };
  await openSort();
  const sortMenu = await ctx.run(`(() => { const m = document.querySelector('.menu:not(.closing)'); return { paired: m.classList.contains('paired'), rows: [...m.querySelectorAll('.menu-item')].map((b) => ({ l: b.querySelector('.lbl').textContent, check: !!b.querySelector('.check svg'), sym: !!b.querySelector('.sym svg') })) }; })()`);
  check(
    'Sortieren: jede Sortierung mit Symbol, der Haken in eigener Spalte vorn nur an der gewaehlten ("Erscheinungsdatum ↓"), ihr Symbol bleibt',
    sortMenu.paired && sortMenu.rows.length === 6 && sortMenu.rows.every((r) => r.sym) && JSON.stringify(sortMenu.rows.filter((r) => r.check).map((r) => r.l)) === '["Erscheinungsdatum ↓"]',
    JSON.stringify(sortMenu)
  );
  await ctx.wait(500); // das Menue blendet ein
  await ctx.capture(path.join(out, 'LL-sortieren-symbole.png'));
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await waitFor(`!document.querySelector('.menu:not(.closing)') && document.querySelector('.library .lib-sort').getAttribute('aria-expanded') === 'false'`);
  // Mit der Maus geoeffnet: der Fokus liegt auf dem Menue, nichts leuchtet; die erste Pfeiltaste geht zum gewaehlten Eintrag
  await ctx.run(`(() => { const a = document.querySelector('.library .lib-sort'); a.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true })); a.click(); })()`);
  await waitFor(`!!document.querySelector('.menu.open .menu-item')`);
  await ctx.wait(300);
  // Gemeinsame Regeln der Menues: Lage, Mass, Haken nur an der Wahl ohne Ring, Anker zeigt den offenen Zustand
  const geo = await ctx.run(`(() => {
    const m = document.querySelector('.menu:not(.closing)'); const a = document.querySelector('.library .lib-sort'); const mr = m.getBoundingClientRect(); const ar = a.getBoundingClientRect();
    const items = [...m.querySelectorAll('.menu-item')]; const cs = getComputedStyle(m); const ics = items.map((b) => getComputedStyle(b.querySelector('.check')));
    return { right: Math.round(mr.right * 10) / 10, aRight: Math.round(ar.right * 10) / 10, gap: Math.round((mr.top - ar.bottom) * 10) / 10, radius: cs.borderTopLeftRadius, pad: cs.paddingTop, h: items.map((b) => Math.round(b.getBoundingClientRect().height * 10) / 10), itemRadius: getComputedStyle(items[0]).borderTopLeftRadius,
      rings: ics.filter((c) => c.boxShadow !== 'none' || c.backgroundColor !== 'rgba(0, 0, 0, 0)').length, lblW: [...new Set(items.map((b) => getComputedStyle(b.querySelector('.lbl')).fontWeight))].join('/'), expanded: a.getAttribute('aria-expanded'), blur: cs.filter };
  })()`);
  check(
    'Sortieren: Menue endet nicht rechts vom Knopf, Abstand zum Knopf 8 px, Radius 20, Innenabstand 6, Eintraege 36 px hoch mit Radius 14, kein Ring, Knopf aria-expanded',
    geo.right <= geo.aRight + 0.5 && Math.abs(geo.gap - 8) <= 0.5 && geo.radius === '20px' && geo.pad === '6px' && geo.h.every((x) => Math.abs(x - 36) <= 0.5) && geo.itemRadius === '14px' && geo.rings === 0 && geo.expanded === 'true' && geo.blur === 'none',
    JSON.stringify(geo)
  );
  const byMouse = await ctx.run(`(() => { const m = document.querySelector('.menu.open'); return { onMenu: document.activeElement === m, lit: [...m.querySelectorAll('.menu-item')].filter((b) => b.matches(':hover, :focus-visible')).length }; })()`);
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }))`);
  const afterArrow = await ctx.run(`document.activeElement.classList.contains('selected')`);
  check('Mit der Maus geoeffnet: Fokus auf dem Menue, kein Eintrag hervorgehoben; erste Pfeiltaste fokussiert den gewaehlten Eintrag', byMouse.onMenu && byMouse.lit === 0 && afterArrow, JSON.stringify({ byMouse, afterArrow }));
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await waitFor(`!document.querySelector('.menu:not(.closing)')`);
  await openSort();
  await ctx.wait(500);
  let n = lists().length;
  await pick('Erscheinungsdatum ↓');
  const flipped = await waitFor(`/Erscheinungsdatum ↑/.test(document.querySelector('.library .lib-sort')?.textContent ?? '')`);
  const asc = await (async () => { const end = Date.now() + 3000; while (Date.now() < end && lists().length === n) await ctx.wait(60); return lists().at(-1); })();
  const mem5 = await memory();
  check('Dieselbe Sortierung noch einmal: die Richtung dreht ("Erscheinungsdatum ↑", aufsteigend geladen) und wird gemerkt', flipped && asc?.sortOrder === 'Ascending' && mem5?.libraries?.[MOVIES_VIEW.Id]?.reversed === true, JSON.stringify({ head: await head(), asc, mem5 }));
  await openSort();
  await pick('Name');
  await waitFor(`/Name ↑/.test(document.querySelector('.library .lib-sort')?.textContent ?? '')`);
  const mem6 = await memory();
  check('Eine andere Sortierung beginnt in ihrer Grundrichtung ("Name ↑"); Name A–Z ist die Grundeinstellung und wird nicht eigens gemerkt', /Name ↑/.test((await head()).sort ?? '') && !mem6?.libraries?.[MOVIES_VIEW.Id], JSON.stringify({ head: await head(), mem6 }));
  await ctx.wait(800);
  const ascNames = await cards();
  await openSort();
  await pick('Name ↑');
  await waitFor(`/Name ↓/.test(document.querySelector('.library .lib-sort')?.textContent ?? '')`);
  await ctx.wait(800);
  const descNames = await cards();
  check('"Name ↓": das Raster steht genau umgekehrt (Z bis A)', ascNames.length > 1 && JSON.stringify(descNames) === JSON.stringify([...ascNames].reverse()), JSON.stringify({ ascNames, descNames }));
  await openSort();
  await pick('Zufall');
  await waitFor(`/Zufall/.test(document.querySelector('.library .lib-sort')?.textContent ?? '')`);
  await ctx.wait(400);
  n = lists().length;
  await openSort();
  const rnd = await ctx.run(`[...document.querySelectorAll('.menu:not(.closing) .menu-item')].find((b) => b.classList.contains('selected'))?.querySelector('.lbl').textContent`);
  await pick('Zufall');
  await ctx.wait(600);
  check('"Zufall" hat keine Richtung: kein Pfeil, ein zweites Waehlen laedt nichts', rnd === 'Zufall' && lists().length === n && (await head()).sort === 'Sortierung: Zufall', JSON.stringify({ rnd, head: await head() }));
  await openSort();
  await pick('Name');
  await waitFor(`/Name ↑/.test(document.querySelector('.library .lib-sort')?.textContent ?? '')`);

  // Werkzeugleiste: Segmentleiste, Auswahlknoepfe, "Filter zuruecksetzen" und die Bibliotheksauswahl am Titel gleich hoch (±0,5 px) und auf einer Linie
  const barJs = `(() => { const els = [...document.querySelectorAll('.library .lib-controls > *, .library .lib-switch-btn')].filter((e) => e.offsetParent); return els.map((e) => { const r = e.getBoundingClientRect(); const cs = getComputedStyle(e.querySelector('.seg') ?? e); return { cls: e.matches('.lib-switch-btn') ? 'lib-switch-btn' : e.className.split(' ').slice(0, 2).join('.'), h: +r.height.toFixed(2), mid: +(r.top + r.height / 2).toFixed(2), fs: cs.fontSize, fw: cs.fontWeight }; }); })()`;
  await ctx.run(`document.querySelector('.library .lib-reset')?.hidden && (document.querySelector('.library .lib-reset').hidden = false)`);
  const bar = await ctx.run(barJs);
  const flat = (rows, key) => rows.every((r) => Math.abs(r[key] - rows[0][key]) <= 0.5);
  const isTitleRow = (r) => /lib-switch-btn/.test(r.cls);
  const rowsCtl = bar.filter((r) => !isTitleRow(r));
  check('Filterleiste Filme: Segmentleiste, Genre, A–Z, Sortierung, Zuruecksetzen gleich hoch und auf einer Linie', bar.length >= 5 && flat(rowsCtl, 'h') && flat(rowsCtl, 'mid'), JSON.stringify(bar));
  check('...Segmentleiste und Knoepfe mit derselben Schrift (Groesse, Gewicht); Bibliotheksauswahl am Titel gleich hoch', new Set(bar.map((r) => `${r.fs}/${r.fw}`)).size <= 2 && Math.abs(bar.find(isTitleRow)?.h - rowsCtl[0].h) <= 0.5, JSON.stringify(bar));
  check('...und die Bibliotheksauswahl steht auf der Mittellinie der Filterleiste (±1 px)', Math.abs(bar.find(isTitleRow)?.mid - rowsCtl[0].mid) <= 1, JSON.stringify(bar.map((r) => [r.cls, r.mid])));
  console.log('HOEHEN nachher', JSON.stringify(bar.map((r) => [r.cls, r.h])));
  await ctx.run(`document.querySelector('.library .segmented')?.classList.remove('sm')`);
  console.log('HOEHEN vorher (Segmentleiste ohne .sm)', JSON.stringify((await ctx.run(barJs)).map((r) => [r.cls, r.h])));
  await ctx.run(`document.querySelector('.library .segmented')?.classList.add('sm')`);
  await shot('L-bar.png');

  check('Keine Konsolenfehler', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`Ergebnis: ${pass} PASS, ${fail} FAIL`);
  if (fail) process.exitCode = 1;
};
