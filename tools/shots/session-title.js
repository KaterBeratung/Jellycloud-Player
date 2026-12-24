// "Läuft gerade" und "Auf diesem Gerät fortsetzen": Bild und Titel öffnen den Film bzw. die Serie, das Bild ist die Miniaturansicht des Titels
// (Plan-Apple-B118 R2, Apple 116.3 und 116.4), Mock-Server auf Port 8992:
//  - Blatt "Läuft gerade": Bild, "Name · Programm · Gerät", Titel und Folge sind ein Knopf; Pause und Stelle stehen außerhalb; der Knopf nennt, was er
//    öffnet ("Öffnet die Serie" bzw. "Öffnet den Titel"); ein Klick schließt das Blatt und öffnet bei einer Folge die Serie, sonst den Film
//  - aufgeklappte Karte "Auf diesem Gerät fortsetzen": ebenso, die Karte klappt zu; "Hier fortsetzen" und Pause bleiben eigene Knöpfe
//  - Bild: Thumb des Films, bei Folgen der Serie (nie das Standbild der Folge); ohne Thumb wie bis 1.2.70 (Folge: Standbild, Film: Hintergrund)
//  - Titel, den das Konto nicht sehen darf: Hinweis "Der Titel lässt sich gerade nicht öffnen. Eintrag nicht gefunden." (was nicht geschah und kurz
//    der Grund, Apple `noteNotDone`, 121.5), die Seite bleibt
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/session-title.js
const path = require('node:path');
const { server, items } = require('../mock-server');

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
  const PORT = 8992;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  ctx.win.setContentSize(1440, 900);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(60);
    }
    return false;
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    if (ready) await waitFor(ready, 9000);
    await ctx.wait(300);
  };
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const movie = [...items.values()].find((i) => i.Type === 'Movie' && i.Name === 'Neon Harbor');
  const ep = [...items.values()].find((i) => i.Type === 'Episode' && i.SeriesName === 'Starfall Station' && i.ParentIndexNumber === 1 && i.IndexNumber === 1);
  const seriesId = ep.SeriesId;
  const HOME = `!!document.querySelector('.home .rows .row')`;

  await debug('reset?all=1');
  await debug('session?clear=1');
  await debug('thumbs?on=1');
  await debug(`session?item=${movie.Id}&device=${encodeURIComponent('Wohnzimmer Apple TV')}`);
  await debug(`session?item=${ep.Id}&device=iPad&client=${encodeURIComponent('Jellycloud iPadOS')}&idle=3`);
  await go('#/home', HOME);
  check('Startseite mit Kapsel und "Läuft gerade"', await waitFor(`!!document.querySelector('.handoff.in') && !!document.querySelector('.tool.now-playing')`, 12000));

  // ---------- "Läuft gerade" ----------
  const npRows = () =>
    ctx.run(`[...document.querySelectorAll('.np-row')].map((r) => {
      const b = r.querySelector('.session-open');
      const img = r.querySelector('.np-thumb img');
      return { title: r.querySelector('.np-title')?.textContent, src: img?.getAttribute('src') ?? null, loaded: !!img?.naturalWidth, hint: b?.getAttribute('aria-description') ?? null,
        inside: !!b && ['.np-thumb', '.np-meta', '.np-title'].every((s) => !!b.querySelector(s)), outside: !!b && !b.querySelector('.np-pos, .np-toggle') && !!r.querySelector('.np-pos') };
    })`);
  const openSheet = async () => {
    await ctx.run(`document.querySelector('.tool.now-playing').click()`);
    await waitFor(`document.querySelectorAll('.mdl .np-row').length === 2`, 5000);
    await waitFor(`[...document.querySelectorAll('.np-thumb img')].every((i) => i.complete)`, 4000);
    await ctx.wait(400);
  };
  await openSheet();
  let rows = await npRows();
  const rowMovie = rows.find((r) => r.title === movie.Name);
  const rowEp = rows.find((r) => r.title === 'Starfall Station');
  check('Blatt: Bild, Name · Programm · Gerät und Titel sind ein Knopf; Stelle und Pause stehen außerhalb', rows.length === 2 && rows.every((r) => r.inside && r.outside), JSON.stringify(rows));
  check('...Film: die Miniaturansicht des Films', !!rowMovie?.src && rowMovie.src.includes(`/${movie.Id}/Thumb?`) && rowMovie.loaded, rowMovie?.src);
  check('...Folge: die Miniaturansicht der Serie, nicht das Standbild der Folge', !!rowEp?.src && rowEp.src.includes(`/${seriesId}/Thumb?`) && rowEp.loaded, rowEp?.src);
  check('...der Knopf nennt, was er öffnet', rowMovie?.hint === 'Öffnet den Titel' && rowEp?.hint === 'Öffnet die Serie', JSON.stringify([rowMovie?.hint, rowEp?.hint]));
  await ctx.run(`document.querySelectorAll('.np-row .session-open')[0].dispatchEvent(new PointerEvent('pointerover', { bubbles: true }))`);
  await ctx.capture(path.join(out, 'ST-01-laeuft-gerade.png'));
  await ctx.run(`[...document.querySelectorAll('.np-row')].find((r) => r.querySelector('.np-title')?.textContent === 'Starfall Station').querySelector('.session-open').click()`);
  const toSeries = await waitFor(`location.hash === '#/item/${seriesId}' && !document.querySelector('.mdl')`, 6000);
  check('Klick auf eine Folge: das Blatt schließt, die Seite der Serie öffnet sich', toSeries, await ctx.run('location.hash'));
  await waitFor(`!!document.querySelector('.detail')`, 8000);
  await ctx.wait(600);
  await ctx.capture(path.join(out, 'ST-02-serie.png'));

  // ---------- "Auf diesem Gerät fortsetzen" ----------
  await go('#/home', HOME);
  await waitFor(`!!document.querySelector('.handoff.in')`, 9000);
  await ctx.run(`document.querySelector('.handoff-btn').click()`);
  await waitFor(`document.querySelector('.handoff')?.classList.contains('open') && document.querySelectorAll('.handoff-row').length === 2`, 4000);
  await waitFor(`[...document.querySelectorAll('.handoff-thumb img')].every((i) => i.complete)`, 4000);
  await ctx.wait(500);
  const cardRows = await ctx.run(`[...document.querySelectorAll('.handoff-row')].map((r) => {
    const b = r.querySelector('.session-open');
    return { title: r.querySelector('.handoff-row-title')?.textContent, src: r.querySelector('.handoff-thumb img')?.getAttribute('src') ?? null, hint: b?.getAttribute('aria-description') ?? null,
      inside: !!b && ['.handoff-thumb', '.handoff-row-title', '.handoff-row-device'].every((s) => !!b.querySelector(s)), outside: !!b && !b.querySelector('.handoff-toggle, .handoff-here, .handoff-row-pos') };
  })`);
  const cMovie = cardRows.find((r) => r.title === movie.Name);
  const cEp = cardRows.find((r) => r.title === 'Starfall Station');
  check('Karte: Bild, Titel und Gerät sind ein Knopf; Pause, Stelle und "Hier fortsetzen" bleiben eigene', cardRows.length === 2 && cardRows.every((r) => r.inside && r.outside), JSON.stringify(cardRows));
  check('...Bilder wie im Blatt (Film und Serie, je die Miniaturansicht)', cMovie?.src?.includes(`/${movie.Id}/Thumb?`) && cEp?.src?.includes(`/${seriesId}/Thumb?`) && cEp?.hint === 'Öffnet die Serie', JSON.stringify([cMovie?.src, cEp?.src]));
  await ctx.capture(path.join(out, 'ST-03-karte.png'));
  await ctx.run(`[...document.querySelectorAll('.handoff-row')].find((r) => r.querySelector('.handoff-row-title')?.textContent === ${JSON.stringify(movie.Name)}).querySelector('.session-open').click()`);
  const toMovie = await waitFor(`location.hash === '#/item/${movie.Id}'`, 6000);
  check('Klick auf den Film: die Karte klappt zu, die Seite des Films öffnet sich', toMovie, await ctx.run('location.hash'));

  // ---------- Ohne Miniaturansicht: das Bild wie bisher ----------
  await debug('thumbs?on=0');
  await go('#/home', HOME);
  await waitFor(`!!document.querySelector('.tool.now-playing')`, 9000);
  await ctx.wait(5500); // eine Abfrage mit den neuen Bildfeldern
  await openSheet();
  rows = await npRows();
  const oldMovie = rows.find((r) => r.title === movie.Name);
  const oldEp = rows.find((r) => r.title === 'Starfall Station');
  check('Ohne Thumb: Folge mit ihrem Standbild, Film mit dem Hintergrund (wie bis 1.2.70)', oldEp?.src?.includes(`/${ep.Id}/Primary?`) && oldMovie?.src?.includes(`/${movie.Id}/Backdrop?`), JSON.stringify([oldEp?.src, oldMovie?.src]));
  await ctx.run(`[...document.querySelectorAll('.mdl-actions .btn')].find((b) => b.textContent === 'Schließen')?.click()`);
  await waitFor(`!document.querySelector('.mdl')`, 3000);

  // ---------- Titel, den das Konto nicht sehen darf ----------
  await debug('session?clear=1');
  await debug(`session?item=${movie.Id}&device=${encodeURIComponent('Wohnzimmer Apple TV')}&hidden=1`);
  await ctx.wait(5500);
  await openSheet().catch(() => {});
  await waitFor(`document.querySelectorAll('.mdl .np-row').length === 1`, 5000);
  const before = await ctx.run('location.hash');
  await ctx.run(`document.querySelector('.np-row .session-open').click()`);
  const toastShown = await waitFor(`[...document.querySelectorAll('.notice-cap.in .notice-cap-text')].some((e) => e.textContent === 'Der Titel lässt sich gerade nicht öffnen. Eintrag nicht gefunden.')`, 5000);
  await ctx.wait(300);
  check('Titel nicht sichtbar: Hinweis, die Seite bleibt', toastShown && (await ctx.run('location.hash')) === before, await ctx.run('location.hash'));
  await ctx.wait(400); // der Hinweis ist eingeblendet
  const gap = await ctx.run(`(() => { const t = document.querySelector('.notice-cap.in')?.getBoundingClientRect(); const c = document.querySelector('.handoff.in')?.getBoundingClientRect(); return t && c ? Math.round(c.top - t.bottom) : null; })()`);
  check('...der Hinweis steht über der Kapsel, nicht auf ihr (bis 1.2.70 verdeckte er sie)', gap !== null && gap >= 4, `Abstand ${gap}`);
  await ctx.capture(path.join(out, 'ST-04-nicht-sichtbar.png'));

  await debug('session?clear=1');
  await debug('reset?all=1');
  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
