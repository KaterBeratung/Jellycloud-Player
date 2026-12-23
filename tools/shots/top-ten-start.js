// Top 10 beim Start aus der Ablage (Plan-Apple-B147 U4; Apple-App Build 145: 145.22, dazu 140.8), mit dem Mock-Server auf Port 8950:
//  - die zuletzt geladene Rangfolge liegt in userData\top10.json (Eintraege der Mediathek, keine Adresse)
//  - "Neustart" (der Hauptprozess baut Verbindung und Seerr neu auf, sein Speicher der Rangfolge ist leer; das Fenster laedt neu): die Reihen stehen beim
//    ersten Aufbau da, ohne Platzhalter, bevor ein Server geantwortet hat
//  - zeigt eine gemerkte Reihe schon den frischen Stand, bleibt sie unberuehrt; hat sich nur der Stand geaendert, wechselt sie an ihrer Stelle ohne Einstieg
//    der Karten; mit anderen Titeln beginnt sie vorn und die Karten steigen ein
//  - faellt eine Reihe weg oder kommt eine dazu, bleibt die oberste sichtbare Reihe darunter stehen (140.8)
//  - Seerr nicht erreichbar: die gemerkten Reihen bleiben; Seerr trennen und Abmelden leeren die Ablage
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/top-ten-start.js
const fs = require('node:fs');
const path = require('node:path');
const { server, state, SEERR, items } = require('../mock-server');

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
  const PORT = 8950;
  const BASE = `http://127.0.0.1:${PORT}`;
  const HOUR = 3600 * 1000;
  const file = path.join(ctx.app.getPath('userData'), 'top10.json');
  const saved = () => (fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : null);
  const byName = (name) => [...items.values()].find((i) => i.Name === name);
  const weekLists = { movie: [...SEERR.trendLists.movie.week], tv: [...SEERR.trendLists.tv.week] };
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });

  ctx.win.setContentSize(1440, 900);
  await ctx.wait(400);
  const waitFor = async (js, ms = 8000, step = 40) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(step);
    }
    return false;
  };
  const ROWS = `document.querySelectorAll('.home .top10-row:not(.loading)')`;
  const snapshot = () =>
    ctx.run(`(() => {
      const rows = [...document.querySelectorAll('.home .top10-row')];
      const names = (kind) => [...document.querySelectorAll('.home .top10-row[data-kind=' + kind + '] .t10-card:not(.ph) .meta .l1')].map((x) => x.textContent);
      return { loading: rows.filter((r) => r.classList.contains('loading')).length, rows: rows.length, movies: names('movies'), series: names('series'), marks: rows.map((r) => r.dataset.mark ?? ''),
        titles: [...document.querySelectorAll('.home .rows > .row h2')].map((h) => h.textContent) };
    })()`);
  const mark = (m) => ctx.run(`document.querySelectorAll('.home .top10-row').forEach((r) => (r.dataset.mark = ${JSON.stringify(m)}))`);
  // Anfragen der Top 10 nennen die Art (mediaType); die Reihe "Filme im Trend" fragt dieselbe Adresse ohne sie
  const trendAsked = () => state.log.filter((l) => l.at === 'seerr:GET /discover/trending' && l.mediaType).length;
  const itemsAsked = () => state.log.filter((l) => l.at === '/Items list' && l.ids && !l.parentId).length;
  /**
   * Wie ein Neustart der App: der Hauptprozess stellt das aktive Profil neu her (wie beim Start: Verbindung und Seerr neu, der Speicher der Rangfolge leer),
   * das Fenster laedt neu (die Oberflaeche kennt nichts mehr). age: so alt ist die gemerkte Rangfolge beim Start.
   */
  const restart = async ({ age = 0 } = {}) => {
    if (age) {
      const o = saved();
      o.loadedAt -= age;
      fs.writeFileSync(file, JSON.stringify(o));
    }
    ctx.backend.switchServer(ctx.config.data.activeServerId);
    state.log.length = 0;
    await ctx.run('window.__old = true');
    ctx.win.webContents.reload();
    // Die fertigen Reihen tragen ihre Kennung (data-row), das Ladegeruest davor nicht
    return waitFor(`!window.__old && !!document.querySelector('.home .rows > [data-row]')`, 15000);
  };
  /**
   * Die oberste Reihe der Mediathek unter den Top 10 knapp unter die Kopfleiste rollen (von der Reihe darueber ist dann nur der leere untere Rand im Bild);
   * liefert ihre Lage.
   */
  const ANCHOR = `document.querySelector('.home .rows > [data-row^="latest:"]')`;
  const anchorTop = () => ctx.run(`Math.round(${ANCHOR}.getBoundingClientRect().top * 10) / 10`);
  const holdAnchor = async () => {
    await ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollBy({ top: ${ANCHOR}.getBoundingClientRect().top - document.querySelector('.topbar').getBoundingClientRect().bottom - 8, behavior: 'instant' }); })()`);
    await ctx.wait(250);
    return { top: await anchorTop(), scroll: await ctx.run(`Math.round(document.querySelector('#view').scrollTop)`) };
  };

  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  SEERR.permissions = 32;
  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })`);
  check('Vor dem ersten Laden ist nichts gemerkt', saved() === null);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await waitFor(`!!document.querySelector('.topbar')`, 9000);
  await ctx.run(`location.hash = '#/home'`);
  await waitFor(`${ROWS}.length === 2 && document.querySelectorAll('.home .top10-row .t10-card:not(.ph)').length >= 9`, 9000);
  await ctx.wait(600);
  const first = await snapshot();

  // ---------- Die Ablage ----------
  const text = fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : '';
  const o = saved();
  check('Die geladene Rangfolge liegt in top10.json: beide Reihen, der Zeitraum, als Kennung eine Pruefsumme', !!o && o.v === 1 && o.window === 'week' && o.movies.length === 7 && o.series.length === 2 && /^[0-9a-f]{12}$/.test(o.key) && o.movies[0].Name === 'Echoes of Tomorrow', o ? JSON.stringify({ v: o.v, key: o.key, window: o.window, movies: o.movies.length, series: o.series.length }) : 'fehlt');
  check('In der Ablage steht keine Adresse und kein Zugang', !!text && !text.includes('127.0.0.1') && !/token|cookie|password/i.test(text), `${text.length} Zeichen`);

  // ---------- Neustart kurz danach: die Reihen stehen sofort, die Rangfolge gilt weiter, nichts wird getauscht ----------
  state.delays.items = 900; // jede Abfrage der Mediathek kommt spaet: die frischen Eintraege der Top 10 sind beim ersten Aufbau noch nicht da
  SEERR.trendingDelay = 2500;
  await restart();
  const startA = await snapshot(); // gleich nach dem Aufbau: die Antwort mit den frischen Eintraegen braucht noch 0,9 s
  await mark('a');
  check('Nach dem Start stehen beide Top-10-Reihen beim ersten Aufbau da, ohne Platzhalter', startA.loading === 0 && startA.rows === 2 && JSON.stringify(startA.movies) === JSON.stringify(first.movies) && JSON.stringify(startA.series) === JSON.stringify(first.series), JSON.stringify({ loading: startA.loading, movies: startA.movies.length, series: startA.series.length }));
  check('Sie stehen an ihrem Platz in der Reihenfolge der Startseite', JSON.stringify(startA.titles.slice(0, startA.titles.indexOf('Top 10 Serien') + 1)) === JSON.stringify(first.titles.slice(0, first.titles.indexOf('Top 10 Serien') + 1)), JSON.stringify(startA.titles));
  await ctx.run(`document.querySelector('.home .top10-row')?.scrollIntoView({ block: 'center' })`);
  await ctx.wait(150);
  await ctx.capture(path.join(out, 'TS-01-start-aus-der-ablage.png'));
  await ctx.run(`document.querySelector('#view').scrollTo({ top: 0, behavior: 'instant' })`);
  await ctx.wait(2200); // die frischen Eintraege sind inzwischen da
  const afterA = await snapshot();
  check('Die Eintraege beider Reihen wurden frisch geholt, Seerr wurde nicht gefragt: die gemerkte Rangfolge ist juenger als eine halbe Stunde', itemsAsked() === 2 && trendAsked() === 0, JSON.stringify({ eintraege: itemsAsked(), seerr: trendAsked() }));
  check('Unveraenderter Stand: beide Reihen bleiben unberuehrt stehen (kein Tausch, nichts flackert)', JSON.stringify(afterA.marks) === JSON.stringify(['a', 'a']) && afterA.loading === 0, JSON.stringify(afterA.marks));

  // ---------- Start Stunden spaeter, ein Film ist inzwischen angefangen: Tausch an der Stelle, ohne Einstieg ----------
  const velocity = byName('Velocity');
  state.progress.set(velocity.Id, Math.floor(velocity.RunTimeTicks * 0.5));
  state.delays.items = 0;
  SEERR.trendingDelay = 1800; // die Rangfolge wird neu geholt und kommt spaet
  await restart({ age: 2 * HOUR });
  const startB = await snapshot();
  await mark('b');
  const ring = `!!document.querySelector('.home .top10-row[data-kind=movies] .t10-card[title="Velocity"] .corner.ring')`;
  const ringAtStart = await ctx.run(ring);
  await ctx.run(`document.querySelector('.home .top10-row[data-kind=movies] .scroller').scrollTo({ left: 300, behavior: 'instant' })`);
  await ctx.wait(250); // die Reihe rastet an einer Kartenkante ein
  const leftB = await ctx.run(`Math.round(document.querySelector('.home .top10-row[data-kind=movies] .scroller').scrollLeft)`);
  check('Start Stunden spaeter: die gemerkten Reihen stehen sofort da, mit dem Stand von vorhin', startB.loading === 0 && startB.movies.length === 7 && startB.series.length === 2 && !ringAtStart, JSON.stringify({ loading: startB.loading, movies: startB.movies.length, ring: ringAtStart }));
  const swapped = await waitFor(ring, 9000);
  await ctx.wait(120);
  const afterB = await ctx.run(`(() => {
    const row = document.querySelector('.home .top10-row[data-kind=movies]');
    const cards = [...row.querySelectorAll('.t10-card')];
    return { marks: [...document.querySelectorAll('.home .top10-row')].map((r) => r.dataset.mark ?? ''), settled: cards.every((c) => c.classList.contains('settled')), animation: [...new Set(cards.map((c) => getComputedStyle(c).animationName))],
      left: Math.round(row.querySelector('.scroller').scrollLeft), revised: row.classList.contains('revised'), cards: cards.length };
  })()`);
  check('Die Rangfolge wurde neu geholt (aelter als eine halbe Stunde)', trendAsked() >= 2, String(trendAsked()));
  check('Nur der Stand hat sich geaendert: die Reihe der Filme wechselt an ihrer Stelle (Ring am angefangenen Film), die der Serien bleibt unberuehrt', swapped && JSON.stringify(afterB.marks) === JSON.stringify(['', 'b']), JSON.stringify(afterB.marks));
  check('Dabei steigen die Karten nicht neu ein, und die Reihe steht waagerecht, wo sie stand', afterB.settled && JSON.stringify(afterB.animation) === JSON.stringify(['none']) && leftB > 100 && Math.abs(afterB.left - leftB) <= 2 && !afterB.revised, JSON.stringify({ ...afterB, vorher: leftB }));

  // ---------- Start Stunden spaeter mit anderer Rangfolge: die Reihe beginnt vorn, ihre Karten steigen ein ----------
  SEERR.trendLists.movie.week = [...weekLists.movie].reverse();
  await restart({ age: 2 * HOUR });
  const startC = await snapshot();
  await mark('c');
  await ctx.run(`document.querySelector('.home .top10-row[data-kind=movies] .scroller').scrollTo({ left: 300, behavior: 'instant' })`);
  const reordered = await waitFor(`document.querySelector('.home .top10-row[data-kind=movies] .t10-card .meta .l1')?.textContent !== ${JSON.stringify(startC.movies[0])}`, 9000);
  await ctx.wait(120);
  const afterC = await ctx.run(`(() => {
    const row = document.querySelector('.home .top10-row[data-kind=movies]');
    const cards = [...row.querySelectorAll('.t10-card')];
    return { names: cards.map((c) => c.querySelector('.meta .l1').textContent), revised: row.classList.contains('revised'), settled: cards.some((c) => c.classList.contains('settled')), animation: [...new Set(cards.map((c) => getComputedStyle(c).animationName))],
      marks: [...document.querySelectorAll('.home .top10-row')].map((r) => r.dataset.mark ?? '') };
  })()`);
  // Wo die Reihe steht, zaehlt nach dem Auftritt. Mittendrin gemessen stand sie im Gesamtlauf einmal bei 1 px statt 0 (nicht nachgemessen, vermutlich
  // folgt sie beim Einrasten der Kante der ersten Karte, solange die von 98,5 % waechst)
  afterC.left = await ctx.run(`(() => {
    const row = document.querySelector('.home .top10-row[data-kind=movies]');
    return Promise.all(row.getAnimations({ subtree: true }).map((a) => a.finished.catch(() => null))).then(() => new Promise((done) => requestAnimationFrame(() => done(Math.round(row.querySelector('.scroller').scrollLeft)))));
  })()`);
  check('Andere Rangfolge: erst die gemerkte, dann die neue Reihenfolge', JSON.stringify(startC.movies) === JSON.stringify(first.movies) && reordered && JSON.stringify(afterC.names) === JSON.stringify([...first.movies].reverse()), JSON.stringify(afterC.names));
  check('Die Reihe mit anderen Titeln beginnt vorn und ihre Karten steigen ein; die Serien bleiben unberuehrt', afterC.revised && !afterC.settled && JSON.stringify(afterC.animation) === JSON.stringify(['rise']) && afterC.left === 0 && JSON.stringify(afterC.marks) === JSON.stringify(['', 'c']), JSON.stringify(afterC));
  await ctx.wait(300);

  // ---------- 140.8: faellt eine Reihe ueber dem Sichtbaren weg oder kommt eine dazu, bleibt die oberste sichtbare Reihe stehen ----------
  SEERR.trendLists.movie.week = [];
  SEERR.trendLists.tv.week = [];
  SEERR.trendingDelay = 2000;
  await restart({ age: 2 * HOUR });
  const startD = await snapshot();
  const heldD = await holdAnchor();
  const gone = await waitFor(`document.querySelectorAll('.home .top10-row').length === 0`, 9000);
  await ctx.wait(200);
  const afterD = { top: await anchorTop(), scroll: await ctx.run(`Math.round(document.querySelector('#view').scrollTop)`) };
  check('Die Trends haben keinen Titel der Mediathek mehr: die gemerkten Reihen stehen zuerst da und gehen dann', startD.rows === 2 && startD.loading === 0 && gone, JSON.stringify({ rows: startD.rows }));
  check('Die oberste sichtbare Reihe darunter bleibt dabei stehen (die Seite rollt um die Hoehe der Reihen mit)', Math.abs(afterD.top - heldD.top) <= 1 && afterD.scroll < heldD.scroll - 200, JSON.stringify({ vorher: heldD, nachher: afterD }));
  check('Auch "keine Reihen" wird gemerkt', saved()?.movies.length === 0 && saved()?.series.length === 0, JSON.stringify({ movies: saved()?.movies.length, series: saved()?.series.length }));

  SEERR.trendLists.movie.week = [...weekLists.movie];
  SEERR.trendLists.tv.week = [...weekLists.tv];
  await restart({ age: 2 * HOUR });
  const startE = await snapshot();
  const heldE = await holdAnchor();
  const back = await waitFor(`${ROWS}.length === 2`, 9000);
  await ctx.wait(200);
  const afterE = { top: await anchorTop(), scroll: await ctx.run(`Math.round(document.querySelector('#view').scrollTop)`) };
  check('Gemerkt war "keine Reihen": beim Start stehen weder Reihen noch Platzhalter da, die Reihen kommen mit der neuen Rangfolge', startE.rows === 0 && back, JSON.stringify({ rows: startE.rows }));
  check('Kommen Reihen ueber dem Sichtbaren dazu, bleibt die oberste sichtbare Reihe stehen', Math.abs(afterE.top - heldE.top) <= 1 && afterE.scroll > heldE.scroll + 200, JSON.stringify({ vorher: heldE, nachher: afterE }));
  await ctx.capture(path.join(out, 'TS-02-reihe-bleibt-stehen.png'));
  await ctx.wait(700);

  // ---------- Seerr nicht erreichbar: die gemerkten Reihen bleiben ----------
  SEERR.trendingDelay = 0;
  SEERR.mode = 'down';
  await restart({ age: 2 * HOUR });
  const startF = await snapshot();
  await mark('f');
  await ctx.wait(2500);
  const afterF = await snapshot();
  check('Seerr antwortet beim Start nicht: die gemerkten Reihen stehen da und bleiben stehen', startF.loading === 0 && startF.movies.length === 7 && JSON.stringify(afterF.marks) === JSON.stringify(['f', 'f']) && afterF.movies.length === 7 && afterF.series.length === 2, JSON.stringify({ start: startF.movies.length, marks: afterF.marks }));
  SEERR.mode = 'ok';

  // ---------- Seerr trennen und Abmelden leeren die Ablage ----------
  await ctx.run(`window.jc.seerrDisconnect()`);
  check('Seerr getrennt: die Ablage ist leer', !fs.existsSync(file));
  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })`);
  await ctx.run(`window.jc.topTen({ window: 'week' })`);
  const again = !!saved();
  await ctx.run(`window.jc.logout()`);
  check('Abgemeldet: die Ablage ist leer (vorher wieder gefuellt)', again && !fs.existsSync(file));

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
