// Bei offener App (R1, Apple 116.10 und 116.7), mit dem Mock-Server auf Port 8991:
//  - Die Mediathek laedt still nach (actions.js contentChanged, sonst jede Viertelstunde von app.js): so viele Titel wie schon da sind, das Raster bleibt an
//    seiner Stelle (kein Sprung nach oben, keine Platzhalter), unveraenderte Karten bleiben dieselben, der Fokus bleibt auf seinem Titel; neue Titel kommen
//    dazu, geaenderte zeigen den neuen Stand; danach geht das Weiterblaettern ohne Doppelte weiter; mit Buchstabe ("A–Z") ebenso. Eine leere Auswahl fuellt
//    sich, sobald es etwas zu zeigen gibt; bleibt sie leer, bleiben Hinweis und Fokus
//  - Veraltete Liste (1.2.129): scheitert das stille Neuladen, haengt es oder ist gerade etwas anderes dran, holt es das Weiterblaettern bzw. das Ende des
//    anderen nach (keine Doppelten, keine Luecken, hoechstens ein Hinweis); gefilterte Listen folgen Gesehen und Favorit; "Zufall" steht fest
//  - Ein Seerr-Titel, den Seerr vorhanden nennt, dessen TMDB-Nummer die Mediathek aber nicht kennt (Serie nur mit TVDB-Nummer): er oeffnet trotzdem die
//    Detailseite der Mediathek; nennt Seerr ihn nicht vorhanden, seine Seite bei Seerr
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/open-app-refresh.js
const path = require('node:path');
const { server, state, items, children, add, addMovies, MOVIES_VIEW, SEERR } = require('../mock-server');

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
  const PORT = 8991;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  addMovies(150);

  ctx.win.setContentSize(1280, 860);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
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
  const cards = `document.querySelectorAll('.grid .card[data-item-id]:not(.sk-card)').length`;

  // ---------- Mediathek: still nachladen an Ort und Stelle ----------
  await ctx.run(`location.hash = '#/library/${MOVIES_VIEW.Id}'`);
  await waitFor(`${cards} >= 60`, 10000);
  await ctx.wait(800);
  // Bis zur zweiten Seite scrollen
  for (let i = 0; i < 40 && (await ctx.run(cards)) < 120; i++) {
    await ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollTop = v.scrollHeight; })()`);
    await ctx.wait(250);
  }
  await ctx.wait(1200);
  const before = await ctx.run(`(() => {
    const v = document.querySelector('#view');
    v.scrollTop = Math.round(v.scrollHeight * 0.45);
    const list = [...document.querySelectorAll('.grid .card[data-item-id]')];
    list.forEach((c) => { c.__mark = true; });
    const target = list[Math.min(40, list.length - 1)];
    target.focus({ preventScroll: true });
    return { count: list.length, ids: list.map((c) => c.dataset.itemId), focused: target.dataset.itemId, label: document.querySelector('.lib-title .count')?.textContent ?? '' };
  })()`);
  await ctx.wait(300);
  const scrollBefore = await ctx.run(`document.querySelector('#view').scrollTop`);
  check('Vorher: zwei Seiten geladen', before.count >= 120, `${before.count} Karten`);
  await ctx.capture(path.join(out, 'OR-01-vorher.png'));

  // Auf dem Server: ein neuer Titel vorn (sortiert vor allen), einer am Ende, ein geladener umbenannt (bleibt an seiner Stelle)
  const template = items.get(before.ids[0]);
  const fresh = (Id, Name) => add({ ...template, Id, Name, ProviderIds: {}, DateCreated: new Date().toISOString() }, MOVIES_VIEW.Id);
  fresh('feedface00000000000000000000a001', '0 Neu im Test'); // Ziffern vor Buchstaben ("A Quiet Orbit" stuende vor "Aaaa")
  fresh('feedface00000000000000000000a002', 'Zzzz Neu im Test');
  const renamedId = before.ids[10];
  const renamed = items.get(renamedId);
  renamed.Name = `${renamed.Name} (neu)`;
  const totalBefore = Number((before.label.match(/\d+/) ?? [0])[0]);

  await ctx.run(`import('./js/actions.js').then((m) => { m.contentChanged(); return true; })`);
  await ctx.wait(1800);
  const after = await ctx.run(`(() => {
    const list = [...document.querySelectorAll('.grid .card[data-item-id]')];
    return {
      count: list.length, ids: list.map((c) => c.dataset.itemId), reused: list.filter((c) => c.__mark).length,
      focused: document.activeElement?.closest?.('.card')?.dataset.itemId ?? null,
      skeletons: document.querySelectorAll('.grid .sk-card').length, status: document.querySelectorAll('.grid .page-status').length,
      label: document.querySelector('.lib-title .count')?.textContent ?? '',
      renamedText: list.find((c) => c.dataset.itemId === ${JSON.stringify(renamedId)})?.textContent ?? ''
    };
  })()`);
  const scrollAfter = await ctx.run(`document.querySelector('#view').scrollTop`);
  await ctx.capture(path.join(out, 'OR-02-nachgeladen.png'));
  check('Nachher: so viele Karten wie vorher (kein Zurueckfallen auf die erste Seite)', after.count === before.count, `${before.count} -> ${after.count}`);
  check('Kein Sprung: die Scrollposition bleibt', Math.abs(scrollAfter - scrollBefore) <= 2, `${scrollBefore} -> ${scrollAfter}`);
  check('Der neue Titel steht vorn', after.ids[0] === 'feedface00000000000000000000a001', after.ids[0]);
  check('Unveraenderte Karten bleiben dieselben (nur der neue und der umbenannte sind neu)', after.reused === after.count - 2, `${after.reused} von ${after.count}`);
  check('Der umbenannte Titel zeigt den neuen Namen', after.renamedText.includes('(neu)'), after.renamedText.slice(0, 60));
  check('Die Zahl der Titel stimmt (zwei mehr)', after.label.includes(String(totalBefore + 2)), `${before.label} -> ${after.label}`);
  check('Der Fokus bleibt auf seinem Titel', after.focused === before.focused, `${before.focused} -> ${after.focused}`);
  check('Keine Platzhalter, kein Hinweis', after.skeletons === 0 && after.status === 0, `${after.skeletons}/${after.status}`);

  // Weiterblaettern bis zum Ende: alle Titel, keiner doppelt
  for (let i = 0; i < 80 && (await ctx.run(cards)) < totalBefore + 2; i++) {
    await ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollTop = v.scrollHeight; })()`);
    await ctx.wait(200);
  }
  const all = await ctx.run(`[...document.querySelectorAll('.grid .card[data-item-id]')].map((c) => c.dataset.itemId)`);
  check('Danach blaettert die Liste bis zum Ende weiter, ohne Doppelte', all.length === totalBefore + 2 && new Set(all).size === all.length, `${all.length} Karten, ${new Set(all).size} verschieden, erwartet ${totalBefore + 2}`);

  // ---------- Viele Karten auf einmal aufgefrischt ("Gesehen" an einer Serie auf der Seite einer Person mit Hunderten Folgen): kurze Anfragen ----------
  const sizes = [];
  const { api } = ctx.backend;
  ctx.backend.api = (method, args) => {
    if (method === 'getItems' && args[0]?.ids) sizes.push(args[0].ids.split(',').length);
    return api(method, args);
  };
  const farId = all.at(-2);
  items.get(farId).Name = `${items.get(farId).Name} (frisch)`;
  await ctx.run(`import('./js/ui.js').then((m) => m.refreshCards([document.querySelector('.library')])).then(() => true)`);
  ctx.backend.api = api;
  const far = await ctx.run(`document.querySelector('.grid .card[data-item-id="${farId}"]')?.textContent ?? ''`);
  check('Viele Karten auf einmal: je Anfrage hoechstens 60 Kennungen, auch eine der letzten zieht nach', sizes.every((n) => n <= 60) && sizes.reduce((a, b) => a + b, 0) === all.length && far.includes('(frisch)'), `${sizes.join('+')}; ${far.slice(0, 50)}`);

  // ---------- Mit Buchstabe ("A–Z: T", mehr als eine Seite): ebenso an Ort und Stelle, die Titel ueber ihre Kennungen in Bloecken ----------
  await ctx.run(`document.querySelector('#view').scrollTop = 0`);
  await ctx.wait(300);
  await ctx.run(`document.querySelector('.library .lib-letter').click()`);
  await waitFor(`[...document.querySelectorAll('.menu:not(.closing) .menu-item')].some((b) => b.querySelector('.lbl').textContent === 'T')`, 8000);
  await ctx.run(`[...document.querySelectorAll('.menu:not(.closing) .menu-item')].find((b) => b.querySelector('.lbl').textContent === 'T')?.click()`);
  await waitFor(`/A–Z: T/.test(document.querySelector('.library .lib-letter')?.textContent ?? '') && document.querySelectorAll('.library .grid:not(.swapping) .card:not(.sk-card)').length >= 60`, 10000);
  await ctx.wait(800);
  for (let i = 0; i < 40 && (await ctx.run(cards)) < 120; i++) {
    await ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollTop = v.scrollHeight; })()`);
    await ctx.wait(250);
  }
  await ctx.wait(1000);
  const lBefore = await ctx.run(`(() => {
    const v = document.querySelector('#view');
    v.scrollTop = Math.round(v.scrollHeight * 0.5);
    const list = [...document.querySelectorAll('.grid .card[data-item-id]')];
    list.forEach((c) => { c.__mark = true; });
    return { count: list.length, ids: list.map((c) => c.dataset.itemId) };
  })()`);
  await ctx.wait(300);
  const lScroll = await ctx.run(`document.querySelector('#view').scrollTop`);
  console.log(`Buchstabe T: ${lBefore.count} Karten geladen`); // der Katalog des Testservers endet ohne Grenze nach 100 Titeln (limit 100)
  const lRenamedId = lBefore.ids[Math.min(70, lBefore.count - 1)]; // auf der zweiten Seite
  items.get(lRenamedId).Name = `${items.get(lRenamedId).Name} (neu)`;
  await ctx.run(`import('./js/actions.js').then((m) => { m.contentChanged(); return true; })`);
  await ctx.wait(1800);
  const lAfter = await ctx.run(`(() => {
    const list = [...document.querySelectorAll('.grid .card[data-item-id]')];
    return { count: list.length, reused: list.filter((c) => c.__mark).length, letter: document.querySelector('.library .lib-letter')?.textContent ?? '',
      renamedText: list.find((c) => c.dataset.itemId === ${JSON.stringify(lRenamedId)})?.textContent ?? '' };
  })()`);
  const lScrollAfter = await ctx.run(`document.querySelector('#view').scrollTop`);
  check('Buchstabe: so viele Karten wie vorher, keine Scrollbewegung, Buchstabe bleibt', lBefore.count > 60 &&lAfter.count === lBefore.count && Math.abs(lScrollAfter - lScroll) <= 2 && /A–Z: T/.test(lAfter.letter),
    `${lBefore.count} -> ${lAfter.count}, ${lScroll} -> ${lScrollAfter}, ${lAfter.letter}`);
  check('Buchstabe: nur die geaenderte Karte ist neu, sie zeigt den neuen Namen', lAfter.reused === lAfter.count - 1 && lAfter.renamedText.includes('(neu)'), `${lAfter.reused} von ${lAfter.count}; ${lAfter.renamedText.slice(0, 50)}`);
  await ctx.capture(path.join(out, 'OR-03-buchstabe.png'));

  // ---------- Leere Auswahl (Favoriten, noch keine) ----------
  state.fav.clear();
  await ctx.run(`document.querySelector('.library .lib-reset').click()`);
  await ctx.run(`[...document.querySelectorAll('.library .lib-controls .seg')].find((b) => b.textContent === 'Favoriten').click()`);
  await waitFor(`!!document.querySelector('.library .grid > .page-status[data-kind="empty"]')`);
  await ctx.run(`(() => { const s = document.querySelector('.library .grid > .page-status'); s.__mark = true; s.querySelector('.btn').focus(); })()`);
  await ctx.run(`import('./js/actions.js').then((m) => { m.contentChanged(); return true; })`);
  await ctx.wait(1200);
  const stillEmpty = await ctx.run(`(() => { const s = document.querySelector('.library .grid > .page-status'); return { same: !!s?.__mark, focus: !!s?.contains(document.activeElement) }; })()`);
  check('Leere Auswahl, die leer bleibt: derselbe Hinweis, der Fokus bleibt auf seinem Knopf', stillEmpty.same && stillEmpty.focus, JSON.stringify(stillEmpty));
  const likedId = before.ids[5];
  state.fav.add(likedId); // auf einem anderen Geraet gemerkt
  await ctx.run(`import('./js/actions.js').then((m) => { m.contentChanged(); return true; })`);
  await waitFor(`!!document.querySelector('.library .grid .card[data-item-id="${likedId}"]')`, 4000);
  const filled = await ctx.run(`({ ids: [...document.querySelectorAll('.library .grid .card[data-item-id]')].map((c) => c.dataset.itemId), status: document.querySelectorAll('.library .grid .page-status').length, label: document.querySelector('.lib-title .count')?.textContent ?? '' })`);
  check('...und kommt ein Favorit dazu, steht er beim stillen Nachladen da, der Hinweis geht', filled.ids.join() === likedId && filled.status === 0 && /^1\b/.test(filled.label), JSON.stringify(filled));

  // ---------- Veraltete Liste: gescheitertes, hängendes oder ausgelassenes Neuladen (1.2.129) ----------
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const changed = () => ctx.run(`import('./js/actions.js').then((m) => { m.contentChanged(); return true; })`);
  const stateChanged = (id) => ctx.run(`import('./js/actions.js').then((m) => m.itemStateChanged({ Id: ${JSON.stringify(id)} })).then(() => true)`);
  const LIB = `[...document.querySelectorAll('.library')].find((l) => l.isConnected)`;
  const gridIds = () => ctx.run(`[...${LIB}.querySelectorAll('.grid .card[data-item-id]')].map((c) => c.dataset.itemId)`);
  const notes = () => ctx.run(`[...${LIB}.querySelectorAll('.grid .page-status')].map((s) => s.dataset.kind + (s.querySelector('.btn') ? ': ' + s.querySelector('.btn').textContent.trim() : ''))`);
  const toEnd = () => ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollTop = v.scrollHeight; })()`);
  const toTop = () => ctx.run(`document.querySelector('#view').scrollTop = 0`);
  const until = async (fn, ms = 6000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const allMovies = () => [...items.values()].filter((i) => i.Type === 'Movie' && !i.PartOf);
  /** Alle Titel, die der Server in der Reihenfolge des Namens nennt. */
  const serverIds = () => allMovies().sort((a, b) => (a.Name > b.Name ? 1 : a.Name < b.Name ? -1 : 0)).map((i) => i.Id);
  const removeMovie = (id) => {
    items.delete(id);
    children.set(MOVIES_VIEW.Id, children.get(MOVIES_VIEW.Id).filter((x) => x !== id));
  };
  const segment = async (label) => {
    await ctx.run(`[...${LIB}.querySelectorAll('.lib-controls .seg')].find((b) => b.textContent === ${JSON.stringify(label)}).click()`);
    await ctx.wait(500);
    await until(async () => !(await ctx.run(`${LIB}.querySelector('.grid').classList.contains('swapping') || !!${LIB}.querySelector('.grid .sk')`)));
    await ctx.wait(300);
  };
  const pickSort = async (label) => {
    await ctx.run(`${LIB}.querySelector('.lib-sort').click()`);
    await waitFor(`!!document.querySelector('.menu:not(.closing) .menu-item')`);
    await ctx.run(`[...document.querySelectorAll('.menu:not(.closing) .menu-item')].find((b) => b.querySelector('.lbl').textContent.trim().startsWith(${JSON.stringify(label)})).click()`);
    await ctx.wait(500);
    await until(async () => !(await ctx.run(`${LIB}.querySelector('.grid').classList.contains('swapping') || !!${LIB}.querySelector('.grid .sk')`)));
    await ctx.wait(300);
  };
  /** Blaettert bis zum Ende; liefert die gezeigten Kennungen. */
  const readAll = async (total) => {
    for (let i = 0; i < 60 && (await gridIds()).length < total; i++) {
      await toEnd();
      await ctx.wait(150);
    }
    await ctx.wait(500);
    return gridIds();
  };
  const lists = () => state.log.filter((l) => l.at === '/Items list');
  state.fav.clear();
  await ctx.run(`document.querySelector('.library .lib-reset').click()`);
  await waitFor(`${cards} >= 60`);
  await ctx.wait(600);

  // Das Ende der Liste kommt in den Blick, waehrend das stille Neuladen haengt, und es scheitert: die Liste geht trotzdem weiter
  await segment('Ungesehen');
  await toTop();
  await segment('Alle');
  const first60 = await gridIds();
  await debug('delay?lists=hold');
  await changed();
  await ctx.wait(400);
  await toEnd();
  await ctx.wait(500);
  await debug('fault?lists=500&count=1');
  state.log.length = 0;
  await debug('delay?lists=0');
  await until(async () => (await gridIds()).length >= 120, 5000);
  await ctx.wait(400);
  const went = await gridIds();
  check('Ende der Liste erreicht, waehrend das stille Neuladen haengt und dann scheitert: es geht weiter (nicht fuer immer Schluss)', first60.length === 60 && went.length >= 120 && (await notes()).length === 0, `${first60.length} -> ${went.length}, ${JSON.stringify(await notes())}`);
  check('...in einer Anfrage von vorn samt der naechsten Seite', lists().some((l) => l.startIndex === '0' && l.limit === '120'), JSON.stringify(lists().map((l) => [l.startIndex, l.limit])));

  // Neuer Titel vorn und einer weg, das Neuladen scheitert: beim Weiterblaettern steht keiner doppelt, keiner fehlt
  for (const [what, change] of [
    ['ein neuer Titel vorn', () => fresh('feedface00000000000000000000a003', '!3 Neu vorn')],
    ['ein geladener Titel geloescht', () => removeMovie(serverIds()[20])]
  ]) {
    await segment('Ungesehen');
    await toTop();
    await segment('Alle');
    change();
    await debug('fault?lists=500&count=1');
    await changed();
    await ctx.wait(900);
    const want = serverIds();
    const have = await readAll(want.length);
    check(`Neuladen gescheitert, ${what}: Weiterblaettern zeigt jeden Titel genau einmal, in der Folge des Servers`, have.join() === want.join(), `${have.length} Karten, ${new Set(have).size} verschieden, Server ${want.length}, fehlen ${want.filter((x) => !have.includes(x)).length}`);
  }

  // Auch das Nachholen beim Weiterblaettern scheitert: ein Fehler am Ende, "Erneut versuchen" bringt alles
  await segment('Ungesehen');
  await toTop();
  await segment('Alle');
  fresh('feedface00000000000000000000a004', '!2 Neu vorn');
  await debug('fault?lists=500');
  await changed();
  await ctx.wait(700);
  const calm = await notes();
  await toEnd();
  await until(async () => (await notes()).length > 0, 4000);
  await ctx.wait(500);
  const failedNotes = await notes();
  check('Neuladen gescheitert: erst kein Hinweis; scheitert auch das Weiterblaettern, genau einer am Ende mit „Erneut versuchen“', calm.length === 0 && failedNotes.length === 1 && failedNotes[0] === 'failed: Erneut versuchen' && (await gridIds()).length === 60, `${JSON.stringify(calm)} ${JSON.stringify(failedNotes)}`);
  await ctx.capture(path.join(out, 'OR-05-fehler-am-ende.png'));
  await debug('fault?lists=off');
  await ctx.run(`${LIB}.querySelector('.grid .page-status .btn').click()`);
  await until(async () => (await gridIds()).length >= 120, 5000);
  const again = await gridIds();
  check('...„Erneut versuchen“ holt sie von vorn: der neue Titel steht vorn, keiner doppelt, der Hinweis ist weg', again[0] === 'feedface00000000000000000000a004' && again.length >= 120 && new Set(again).size === again.length && (await notes()).length === 0, `${again.length} Karten, vorn ${again[0]}, ${JSON.stringify(await notes())}`);

  // Meldung, waehrend das Weiterblaettern laeuft: sie geht nicht verloren
  await segment('Ungesehen');
  await toTop();
  await segment('Alle');
  await debug('delay?lists=hold');
  await toEnd();
  await ctx.wait(500);
  fresh('feedface00000000000000000000a005', '!1 Neu beim Blaettern');
  await changed();
  await ctx.wait(300);
  await debug('delay?lists=0');
  const caught = await until(async () => (await gridIds())[0] === 'feedface00000000000000000000a005', 4000);
  const mid = await gridIds();
  check('Aenderung gemeldet, waehrend die naechste Seite laedt: danach wird nachgeholt', caught && new Set(mid).size === mid.length, `vorn ${mid[0]}, ${mid.length} Karten`);

  // Waehrend „Entdecken“ offen ist: beim Zurueckkehren nachgeholt
  const openMenu = `document.querySelector('.menu:not(.closing)')`;
  const switchTo = async (label) => {
    await ctx.run(`[...document.querySelectorAll('.library .lib-switch-btn')].find((b) => b.offsetParent).click()`);
    await waitFor(`!!${openMenu}`);
    await ctx.run(`[...${openMenu}.querySelectorAll('.menu-item')].find((b) => b.textContent.trim() === ${JSON.stringify(label)}).click()`);
    await ctx.wait(400);
  };
  await ctx.run(`location.hash = '#/movies'`);
  await waitFor(`${cards} >= 60`);
  await switchTo('Entdecken');
  await waitFor(`!!document.querySelector('.discover-embedded .card:not(.sk-card)')`);
  fresh('feedface00000000000000000000a006', '!0 Neu bei Entdecken');
  await changed();
  await ctx.wait(800);
  await switchTo('Filme');
  check('Aenderung gemeldet, waehrend „Entdecken“ offen ist: zurueck in der Mediathek steht der neue Titel da', await until(async () => (await gridIds())[0] === 'feedface00000000000000000000a006', 4000), (await gridIds())[0]);

  // ---------- Gesehen und Favorit: gefilterte Listen laden still neu, bei „Alle“ aendert sich nur die Karte ----------
  await toTop();
  const focusAt = (i) => ctx.run(`(() => { const c = ${LIB}.querySelectorAll('.grid .card[data-item-id]')[${i}]; c.focus({ preventScroll: true }); return c.dataset.itemId; })()`);
  const focused = () => ctx.run(`document.activeElement?.closest?.('.card')?.dataset.itemId ?? null`);
  const badge = (id) => ctx.run(`!!${LIB}.querySelector('.grid .card[data-item-id="${id}"] .corner.played')`);
  const seenId = await focusAt(3);
  state.log.length = 0;
  state.played.add(seenId);
  await stateChanged(seenId);
  await ctx.wait(700);
  check('„Alle“, Gesehen gesetzt: nur die Karte wechselt (Haken, Fokus), die Liste laedt nicht', (await badge(seenId)) && (await focused()) === seenId && lists().length === 0, `${lists().length} Listen`);
  state.played.delete(seenId); // auf einem anderen Geraet zurueckgenommen
  await changed();
  check('...auf einem anderen Geraet zurueckgenommen: nach dem stillen Neuladen ist auch der Haken weg', await until(async () => !(await badge(seenId)), 3000));

  await segment('Ungesehen');
  const u0 = await gridIds();
  const label = () => ctx.run(`Number((${LIB}.querySelector('.lib-title .count').textContent.match(/\\d+/) ?? [0])[0])`);
  const n0 = await label();
  await focusAt(4);
  state.log.length = 0;
  state.played.add(u0[4]);
  await stateChanged(u0[4]);
  const gone = await until(async () => !(await gridIds()).includes(u0[4]), 3000);
  await ctx.wait(300);
  const u1 = await gridIds();
  check('„Ungesehen“, Gesehen gesetzt: der Titel geht, gleich viele Karten, die Zahl stimmt', gone && u1.length === u0.length && (await label()) === n0 - 1, `${u0.length} -> ${u1.length}, ${n0} -> ${await label()}`);
  check('...der Fokus geht an die Karte an seiner Stelle, ein stilles Neuladen, keine Platzhalter', (await focused()) === u0[5] && lists().length === 1, `${await focused()} / ${u0[5]}, ${lists().length} Listen`);
  state.played.delete(u0[4]);

  const favs = u0.slice(0, 3);
  favs.forEach((x) => state.fav.add(x));
  await segment('Favoriten');
  await focusAt(2);
  state.fav.delete(favs[2]);
  await stateChanged(favs[2]);
  await until(async () => (await gridIds()).length === 2, 3000);
  check('„Favoriten“, den letzten der Reihe entfernt: er geht, der Fokus geht an den davor', (await gridIds()).join() === favs.slice(0, 2).join() && (await focused()) === favs[1], `${(await gridIds()).length} Karten`);
  for (const x of favs.slice(0, 2)) {
    state.fav.delete(x);
    await stateChanged(x);
  }
  await until(async () => (await notes()).length > 0, 3000);
  check('...alle entfernt: der leere Zustand, der Fokus auf „Filter zurücksetzen“', (await gridIds()).length === 0 && (await notes()).join() === 'empty: Filter zurücksetzen' && (await ctx.run(`!!${LIB}.querySelector('.page-status')?.contains(document.activeElement)`)), JSON.stringify(await notes()));
  await segment('Alle');

  // ---------- „Zufall“: eine Folge, die steht ----------
  await toTop();
  await pickSort('Zufall');
  const total = allMovies().length;
  const roll = await readAll(total);
  check('„Zufall“: bis zum Ende geblaettert steht jeder Titel genau einmal da', roll.length === total && new Set(roll).size === total, `${roll.length} Karten, ${new Set(roll).size} verschieden, ${total} Titel`);
  removeMovie(roll[7]);
  fresh('feedface00000000000000000000a007', '1 Neu beim Zufall');
  await changed();
  await until(async () => (await gridIds()).includes('feedface00000000000000000000a007'), 4000);
  const kept = await gridIds();
  check('...stilles Neuladen wuerfelt nicht neu: das Geloeschte geht, das Neue steht hinten', kept.join() === [...roll.filter((x) => x !== roll[7]), 'feedface00000000000000000000a007'].join(), `${kept.length} Karten, gleich vorn: ${kept.slice(0, 7).join() === roll.slice(0, 7).join()}`);
  await toTop();
  await pickSort('Name');
  await pickSort('Zufall');
  const second = await gridIds();
  check('...„Zufall“ noch einmal gewaehlt: neu gewuerfelt', second.length === 60 && second.join() !== kept.slice(0, 60).join());

  // Was sich bei „Alle“ aendert, wissen auch die anderen Ansichten: „Zufall“ liest sie aus dem Katalog, den sie sich gemerkt haben
  await segment('Favoriten');
  await segment('Alle');
  const marked = (await gridIds())[4];
  state.fav.add(marked);
  await stateChanged(marked);
  await segment('Favoriten');
  check('...ein bei „Alle“ gemerkter Titel steht gleich unter „Favoriten“', (await gridIds()).includes(marked), JSON.stringify(await notes()));
  await segment('Ungesehen');
  const watched = (await gridIds())[2];
  await segment('Alle');
  state.played.add(watched);
  await stateChanged(watched);
  await segment('Ungesehen');
  const unseen = allMovies().filter((m) => !state.played.has(m.Id)).length;
  const rest = await readAll(unseen);
  check('...ein bei „Alle“ gesehener fehlt gleich unter „Ungesehen“', !rest.includes(watched) && rest.length === unseen, `${rest.length} von ${unseen}`);
  state.played.delete(watched);
  state.fav.delete(marked);
  await stateChanged(watched);
  await toTop();
  await debug('delay?lists=hold');
  await toEnd();
  await ctx.wait(400);
  fresh('feedface00000000000000000000a008', '2 Neu beim Laden');
  await changed();
  await ctx.wait(200);
  await ctx.run(`[...${LIB}.querySelectorAll('.lib-controls .seg')].find((b) => b.textContent === 'Alle').click()`);
  await ctx.wait(100);
  await debug('delay?lists=0');
  await ctx.wait(1500);
  check('...gemeldet, waehrend eine Seite laedt, dann eine andere Ansicht: der neue Titel steht da', (await readAll(allMovies().length)).includes('feedface00000000000000000000a008'));
  await toTop();
  await pickSort('Name');
  await toTop();
  // ---------- Seerr-Titel: gruendliche Suche beim Oeffnen ----------
  // "Harbor Lights" fuehrt Jellyfin hier nur mit TVDB-Nummer; Seerr kennt die Serie unter TMDB 8201 mit TVDB 424242
  const harbor = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'Harbor Lights');
  harbor.ProviderIds = { Tvdb: '424242' };
  SEERR.catalog.push({ id: 8201, mediaType: 'tv', name: 'Harbor Lights', firstAirDate: `${harbor.ProductionYear ?? 2020}-01-01`, posterPath: null });
  SEERR.details['tv:8201'] = { externalIds: { tvdbId: 424242 } };
  const openTitle = async (status) => {
    await ctx.run(`location.hash = '#/home'`);
    await ctx.wait(600);
    await ctx.run(`import('./js/seerr-open.js').then((m) => { m.openSeerrTitle({ mediaType: 'tv', tmdbId: 8201, known: { status: ${status} } }); return true; })`);
    await waitFor(`location.hash !== '#/home'`, 6000);
    await ctx.wait(300);
    return ctx.run('location.hash');
  };
  SEERR.statuses.set('tv:8201', 5);
  const found = await openTitle(5);
  check('Verfuegbar bei Seerr, nur ueber TVDB in der Mediathek: die Detailseite der Mediathek', found === `#/item/${harbor.Id}`, found);
  await waitFor(`!!document.querySelector('.detail-title, .detail-logo')`, 6000);
  await ctx.capture(path.join(out, 'OR-04-tvdb-mediathek.png'));
  SEERR.statuses.delete('tv:8201');
  const notThere = await openTitle(2);
  check('Nicht vorhanden bei Seerr: die Seite bei Seerr (keine Suche in der Mediathek)', notThere === '#/seerr/tv/8201', notThere);
  // Die Karte nennt den Titel vorhanden, Seerr in den Einzelheiten aber nicht: die Seite bei Seerr
  const stale = await openTitle(5);
  check('Karte "vorhanden", Seerr inzwischen nicht mehr: die Seite bei Seerr', stale === '#/seerr/tv/8201', stale);

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
