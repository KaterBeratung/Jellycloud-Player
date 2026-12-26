// Ecke der Karten (Apple 119.22, JC_DEV=1, JC_FAKE_MPV=1): auf Plakaten zeigt ein angefangener Film seinen Fortschritt als Ring an der Stelle des
// Hakens, ohne Balken; die breite Karte ("Weiterschauen") behaelt den Balken. Gesehen schlaegt den Ring, Serien zeigen nie einen Ring (Zahl der
// ungesehenen Folgen, ganz gesehen der Haken). Ring und Balken nennen "NN Prozent gesehen". Karten-Tags nur noch 4K oder HD.
// Aufnahmen: SHOT_DIR/CC-*.png.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/card-corner.js
const path = require('node:path');
const { server, items, state } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const consoleErrors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level >= 3) consoleErrors.push(`${e.message} (${e.sourceId}:${e.lineNumber})`);
  });
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(100);
    }
    return false;
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    if (ready) await waitFor(ready, 10000);
    await ctx.wait(700);
  };

  // Stand: ein angefangener Film (aus dem Testserver), ein angefangener und zugleich gesehener Film, eine ganz gesehene Serie
  const all = [...items.values()];
  const movies = all.filter((i) => i.Type === 'Movie' && !i.PartOf);
  const started = movies.find((m) => state.progress.has(m.Id) && !state.played.has(m.Id));
  const both = movies.find((m) => m !== started && state.progress.has(m.Id));
  state.played.add(both.Id);
  const episodes = (s) => all.filter((e) => e.Type === 'Episode' && e.SeriesId === s.Id);
  const series = all.filter((i) => i.Type === 'Series');
  const done = series.find((s) => s.Name !== 'Starfall Station' && episodes(s).length);
  state.played.add(done.Id);
  for (const e of episodes(done)) state.played.add(e.Id);
  const partly = series.find((s) => s.Name === 'Starfall Station');
  const spoken = (m) => `${Math.max(1, Math.floor((state.progress.get(m.Id) / m.RunTimeTicks) * 100))} Prozent gesehen`;

  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  await ctx.wait(500);
  ctx.win.setContentSize(1280, 800);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);

  // ---------- Breite Karte: Balken mit Text, kein Ring ----------
  await go('#/home', `!!document.querySelector('.card.landscape[data-item-id="${started.Id}"] .progress')`);
  const wide = await ctx.run(`(() => { const c = document.querySelector('.card.landscape[data-item-id="${started.Id}"]'); const p = c?.querySelector('.progress'); return c && { label: p?.getAttribute('aria-label'), role: p?.getAttribute('role'), ring: !!c.querySelector('.corner.ring'), tags: !!c.querySelector('.tags') }; })()`);
  check('Weiterschauen: breite Karte mit Balken, kein Ring', !!wide && !wide.ring && wide.role === 'img', JSON.stringify(wide));
  check(`Balken nennt "${spoken(started)}"`, wide?.label === spoken(started), wide?.label);
  // Die Beschriftung der Karte ersetzt fuer Bildschirmleser alles, was in ihr steht: sie nennt, was gezeichnet ist, je einmal (bis 1.2.128 fehlte bei
  // einer angefangenen Folge der Fortschritt)
  const watching = all.find((e) => e.Type === 'Episode' && state.progress.has(e.Id) && !state.played.has(e.Id));
  const said = (el) => ctx.run(`[...document.querySelectorAll('${el}')].map((c) => c.getAttribute('aria-label'))[0] ?? null`);
  const once = (label, text) => label?.endsWith(`, ${text}`) && label.split('gesehen').length === 2;
  const film = await said(`.card.landscape[data-item-id="${started.Id}"]`);
  const part = await said(`.card.landscape[data-item-id="${watching.Id}"]`);
  check('Weiterschauen: Film und Folge nennen ihren Fortschritt einmal, am Ende', once(film, spoken(started)) && once(part, spoken(watching)), JSON.stringify([film, part]));
  const direct = await ctx.run(`import('./js/ui.js').then(({ card }) => [{ Played: true, PlayedPercentage: 40 }, { PlayedPercentage: 99.9 }, { PlayedPercentage: 0.2 }, {}].map((UserData) => card({ Id: 'x', Type: 'Episode', Name: 'Probe', SeriesName: 'Serie', ParentIndexNumber: 1, IndexNumber: 2, UserData }, { variant: 'landscape' }).getAttribute('aria-label')))`);
  check('...gesehen und noch einmal angefangen heisst nur "Gesehen", nie mehr als 99 und nie weniger als 1 Prozent, ohne Stand nichts', JSON.stringify(direct.map((x) => x.split('Probe')[1])) === JSON.stringify([', Gesehen', ', 99 Prozent gesehen', ', 1 Prozent gesehen', '']), JSON.stringify(direct));

  // ---------- Plakate der Mediathek ----------
  await go('#/movies', `!!document.querySelector('.grid .card.poster[data-item-id="${started.Id}"]')`);
  await ctx.run(`document.querySelector('.grid .card.poster[data-item-id="${started.Id}"]')?.scrollIntoView({ block: 'center' })`);
  await ctx.wait(600);
  const ring = await ctx.run(`(() => {
    const c = document.querySelector('.grid .card.poster[data-item-id="${started.Id}"]');
    const r = c?.querySelector('.corner.ring'), th = c?.querySelector('.thumb');
    if (!r) return null;
    const b = r.getBoundingClientRect(), t = th.getBoundingClientRect(), cs = getComputedStyle(r);
    const arc = r.querySelector('.arc'), track = r.querySelector('.track');
    return { label: r.getAttribute('aria-label'), role: r.getAttribute('role'), w: Math.round(b.width), h: Math.round(b.height), top: Math.round(b.top - t.top), right: Math.round(t.right - b.right),
      bg: cs.backgroundColor, dash: arc.getAttribute('stroke-dasharray'), cap: getComputedStyle(arc).strokeLinecap, arcColor: getComputedStyle(arc).stroke, trackColor: getComputedStyle(track).stroke,
      bar: !!c.querySelector('.progress'), corners: c.querySelectorAll('.corner').length };
  })()`);
  const percent = (state.progress.get(started.Id) / started.RunTimeTicks) * 100;
  check('Plakat eines angefangenen Films: Ring oben rechts, kein Balken, nur eine Ecke', !!ring && !ring.bar && ring.corners === 1, JSON.stringify(ring));
  check(`Ring nennt "${spoken(started)}" (Bild fuer die Bedienungshilfen)`, ring?.label === spoken(started) && ring?.role === 'img', ring?.label);
  check('Ring wie CardRing: 24 px, deckend #1a1a1a, Spur Weiss 35 %, Bogen Weiss mit runden Enden, Stand des Servers', ring?.w === 24 && ring?.h === 24 && ring?.bg === 'rgb(26, 26, 26)' && ring?.trackColor === 'rgba(255, 255, 255, 0.35)' && ring?.arcColor === 'rgb(255, 255, 255)' && ring?.cap === 'round' && ring?.dash === `${percent.toFixed(2)} 100`, JSON.stringify(ring));
  const mark = await ctx.run(`(() => {
    const c = document.querySelector('.grid .card.poster[data-item-id="${both.Id}"]');
    const m = c?.querySelector('.corner'), t = c?.querySelector('.thumb').getBoundingClientRect(), b = m?.getBoundingClientRect();
    return c && { cls: m?.className, n: c.querySelectorAll('.corner').length, bar: !!c.querySelector('.progress'), top: b && Math.round(b.top - t.top), right: b && Math.round(t.right - b.right) };
  })()`);
  check('Gesehen schlaegt den Ring: Haken, kein Ring, kein Balken', mark?.cls === 'corner played' && mark?.n === 1 && !mark?.bar, JSON.stringify(mark));
  check('Ring an der Stelle des Hakens (gleicher Abstand zum Rand)', !!ring && !!mark && ring.top === mark.top && ring.right === mark.right, JSON.stringify({ ring: ring && [ring.top, ring.right], mark: mark && [mark.top, mark.right] }));
  await ctx.capture(path.join(out, 'CC-01-plakate.png'));

  // Ueberall in der Mediathek: kein Plakat mit Balken, kein Ring an einem gesehenen Titel, hoechstens eine Ecke
  const grid = await ctx.run(`(() => [...document.querySelectorAll('.grid .card.poster')].map((c) => ({ bar: !!c.querySelector('.progress'), corners: c.querySelectorAll('.corner').length })))()`);
  check('Mediathek: kein Plakat mit Balken, nie zwei Ecken', grid.length > 3 && grid.every((c) => !c.bar && c.corners <= 1), `${grid.length} Plakate`);
  const posters = [await said(`.grid .card.poster[data-item-id="${started.Id}"]`), await said(`.grid .card.poster[data-item-id="${both.Id}"]`)];
  check('Plakate in Worten: der Ring als Prozent, der Haken als "Gesehen", je einmal', once(posters[0], spoken(started)) && /, Gesehen$/.test(posters[1]) && !/Prozent/.test(posters[1]), JSON.stringify(posters));
  const tags = await ctx.run(`[...document.querySelectorAll('.grid .card .tags .tag')].filter((t) => !t.hidden).map((t) => t.textContent)`);
  check('Karten-Tags nur die Aufloesung: 4K oder HD, je Karte eines', tags.length > 0 && tags.every((x) => x === '4K' || x === 'HD') && (await ctx.run(`[...document.querySelectorAll('.grid .card .tags')].every((r) => r.querySelectorAll('.tag:not([hidden])').length === 1)`)), [...new Set(tags)].join(','));

  // ---------- Serien: nie ein Ring ----------
  await go('#/shows', `!!document.querySelector('.grid .card.poster[data-item-id="${partly.Id}"]')`);
  const shows = await ctx.run(`(() => Object.fromEntries(['${partly.Id}', '${done.Id}'].map((id) => { const c = document.querySelector('.grid .card.poster[data-item-id="' + id + '"]'); const m = c?.querySelector('.corner'); return [id, m ? { cls: m.className, text: m.textContent } : null]; })))()`);
  const left = episodes(partly).filter((e) => !state.played.has(e.Id)).length;
  check(`Serie mit gesehenen Folgen: die Zahl der ungesehenen (${left}), kein Ring`, shows[partly.Id]?.cls === 'corner count' && shows[partly.Id]?.text === String(left), JSON.stringify(shows[partly.Id]));
  check('Ganz gesehene Serie: der Haken (wie Apple; bis 1.2.89 ohne Zeichen)', shows[done.Id]?.cls === 'corner played', JSON.stringify(shows[done.Id]));
  await ctx.run(`document.querySelector('.grid .card.poster[data-item-id="${done.Id}"]')?.scrollIntoView({ block: 'center' })`);
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'CC-02-serien.png'));

  // ---------- Folgenliste: Haken und Balken in Worten, die gemeinte Folge als solche ----------
  await go(`#/item/${watching.Id}`, `!!document.querySelector('.detail .ep[data-id="${watching.Id}"]')`);
  const rows = await ctx.run(`[...document.querySelectorAll('.detail .ep')].map((e) => ({ id: e.dataset.id, label: e.getAttribute('aria-label'), tick: !!e.querySelector('.corner.played'), bar: e.querySelector('.progress i')?.style.width ?? null, marked: e.classList.contains('current'), current: e.getAttribute('aria-current') }))`);
  const row = rows.find((r) => r.id === watching.Id);
  check(`Angefangene Folge: die Zeile nennt, was der Balken zeigt ("${spoken(watching)}"), einmal`, !!row?.bar && !row.tick && once(row.label, spoken(watching)), JSON.stringify(row));
  check('Gesehene Folgen: "Gesehen", einmal; ungesehene sagen nichts dazu', rows.some((r) => r.tick) && rows.filter((r) => r.tick).every((r) => /, Gesehen$/.test(r.label)) && rows.filter((r) => !r.tick && !r.bar).every((r) => !/gesehen/i.test(r.label)), JSON.stringify(rows.map((r) => r.label)));
  check('Die hervorgehobene Folge ist auch fuer Bildschirmleser die aktuelle, nur sie', rows.filter((r) => r.marked).length === 1 && rows.every((r) => (r.current === 'true') === r.marked), JSON.stringify(rows.map((r) => [r.marked, r.current])));

  // ---------- Englisch ----------
  const en = await ctx.run(`Promise.all([import('./js/i18n.js'), import('./js/ui.js')]).then(([i18n, ui]) => { i18n.setLocale('en'); const s = [ui.progressText(37.6), ui.progressText(0.3)]; i18n.setLocale('de'); return s; })`);
  check('Englisch: "NN percent watched", mindestens 1', JSON.stringify(en) === JSON.stringify(['37 percent watched', '1 percent watched']), JSON.stringify(en));

  check('Keine Konsolenfehler', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
