// Bei offener App (R1, Apple 116.10 und 116.7), mit dem Mock-Server auf Port 8991:
//  - Die Mediathek laedt still nach (actions.js contentChanged, sonst jede Viertelstunde von app.js): so viele Titel wie schon da sind, das Raster bleibt an
//    seiner Stelle (kein Sprung nach oben, keine Platzhalter), unveraenderte Karten bleiben dieselben, der Fokus bleibt auf seinem Titel; neue Titel kommen
//    dazu, geaenderte zeigen den neuen Stand; danach geht das Weiterblaettern ohne Doppelte weiter; mit Buchstabe ("A–Z") ebenso. Eine leere Auswahl fuellt
//    sich, sobald es etwas zu zeigen gibt; bleibt sie leer, bleiben Hinweis und Fokus
//  - Ein Seerr-Titel, den Seerr vorhanden nennt, dessen TMDB-Nummer die Mediathek aber nicht kennt (Serie nur mit TVDB-Nummer): er oeffnet trotzdem die
//    Detailseite der Mediathek; nennt Seerr ihn nicht vorhanden, seine Seite bei Seerr
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/open-app-refresh.js
const path = require('node:path');
const { server, state, items, add, addMovies, MOVIES_VIEW, SEERR } = require('../mock-server');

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
