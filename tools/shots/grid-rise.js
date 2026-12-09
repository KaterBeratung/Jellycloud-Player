// Plakatraster treten zeilenweise auf (Plan-Apple-B118 R6, Apple 117.4–117.4c; ui.js riseGrid), mit dem Mock-Server auf Port 8966:
//  - Mediathek: die erste Seite Zeile fuer Zeile von oben nach unten (Karten einer Zeile zusammen, je Zeile 50 ms), alle Zeilen im Bild (auch mehr als
//    drei, bei Zoom 0,5); was tiefer liegt, steht sofort da; eine nachgeladene Seite steht sofort da (kein Auftritt beim Hereinrollen)
//  - Die naechste Seite wird 900 px vor dem Ende geholt (Beobachter am Rollbereich, nicht am Fenster)
//  - Plakate der naechsten drei Zeilen sind geladen, bevor sie ins Bild kommen (Bilder 0,15 s verzoegert), auch ueber die Grenze einer Seite
//  - Suche: neue Treffer treten zeilenweise auf
//  - Anfragen: Nachladen haengt nur die neuen Plakate an (die stehenden bleiben und steigen nicht noch einmal auf); Gegenprobe: ein neu eingesetztes
//    Plakat begaenne seinen Auftritt von vorn, mit grid-still (settleCards) nicht
//  - Grosser Bildschirm (Zoom 0,5): passt die erste Seite ganz ins Bild, kommt die zweite sofort nach und tritt in den Zeilen darunter mit auf (Schranke
//    offen bis zum ersten Rollen, riseGate)
//   powershell -NoProfile -ExecutionPolicy Bypass -File tools\test-shots.ps1 -Names grid-rise
const path = require('node:path');
const { server, addMovies } = require('../mock-server');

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

  addMovies(200);
  const PORT = 8966;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  ctx.win.setContentSize(1440, 1000);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(30);
    }
    return false;
  };
  const shot = (name) => ctx.capture(path.join(out, name));

  // Lage und Auftritt der Karten unter `sel`: Oberkante (im Bild), Unterkante des Bildes, Zeile, Verzoegerung, Auftritt laeuft oder wartet ("busy",
  // nach dem Ende stehend) bzw. ist beim Einsetzen schon vorbei ("still")
  const measure = (sel) =>
    ctx.run(`(() => {
      const bottom = document.getElementById('view').getBoundingClientRect().bottom;
      return { bottom, cards: [...document.querySelectorAll(${JSON.stringify(sel)})].filter((c) => !c.classList.contains('sk-card')).map((c) => ({
        top: Math.round(c.getBoundingClientRect().top), rise: c.classList.contains('grid-rise'), still: c.classList.contains('grid-still'),
        row: c.style.getPropertyValue('--row'), delay: getComputedStyle(c).animationDelay, busy: c.getAnimations().some((a) => a.playState === 'running') })) };
    })()`);
  /** Zeilenweise: auftretende Karten einer Zeile haben dieselbe Oberkante und Verzoegerung Zeile * 50 ms, die Zeilen nehmen nach unten zu; im Bild tritt jede auf, darunter keine. */
  const rowWise = ({ bottom, cards }) => {
    const rising = cards.filter((c) => c.rise);
    const rows = new Map();
    for (const c of rising) (rows.get(c.row) ?? rows.set(c.row, []).get(c.row)).push(c);
    const keys = [...rows.keys()].map(Number).sort((a, b) => a - b);
    const sameRow = [...rows.values()].every((list) => list.every((c) => Math.abs(c.top - list[0].top) <= 2 && Math.abs(parseFloat(c.delay) - Number(c.row) * 0.05) < 0.001));
    const ordered = keys.every((k, i) => i === 0 || rows.get(String(k))[0].top > rows.get(String(keys[i - 1]))[0].top);
    const inView = cards.filter((c) => c.top < bottom - 24).every((c) => c.rise && !c.still);
    const below = cards.filter((c) => c.top >= bottom + 24).every((c) => c.still && !c.rise && !c.busy);
    const miss = cards.filter((c) => c.top < bottom - 24 && !(c.rise && !c.still));
    return { ok: rising.length > 0 && sameRow && ordered && inView && below && keys[0] === 0, rows: keys.length, bottom: Math.round(bottom), miss: miss.length, missFirst: miss[0], lastRising: rising[rising.length - 1], rising: rising.length, below: cards.filter((c) => c.top >= bottom + 24).length, sameRow, ordered, inView, belowSettled: below };
  };

  // ---------- Mediathek: erste Seite ----------
  await ctx.run(`location.hash = '#/movies'`);
  check('Filme geoeffnet', await waitFor(`document.querySelectorAll('.library .grid .card:not(.sk-card)').length >= 60`, 10000));
  const first = await measure('.library .grid .card');
  const r1 = rowWise(first);
  check('Erste Seite: Zeile fuer Zeile (Karten einer Zeile zusammen, je Zeile 50 ms), jede Zeile im Bild tritt auf, darunter steht alles', r1.ok, JSON.stringify(r1));
  // Bild mitten im Auftritt: alle Auftritte auf 0,13 s angehalten (die erste Zeile steigt, die dritte wartet)
  await ctx.run(`document.getAnimations().filter((a) => a.animationName === 'rise').forEach((a) => { a.pause(); a.currentTime = 130; })`);
  await ctx.wait(120);
  await shot('GR-01-mediathek-zeilenweise.png');
  await ctx.run(`document.getAnimations().filter((a) => a.animationName === 'rise').forEach((a) => a.play())`);
  await ctx.wait(1500);
  await shot('GR-02-mediathek-steht.png');

  // ---------- Bilder der naechsten Zeilen vorab, auch ueber die Grenze der ersten Seite ----------
  // Je Bild 0,15 s wie ein entfernter Server (Chromium holt je Server hoechstens sechs zugleich: bei 0,6 s stauten sich die Bilder, gleich wie weit
  // vorab geladen wird)
  await debug('delay?images=0.15');
  const rowStep = await ctx.run(`(() => { const t = [...new Set([...document.querySelectorAll('.library .grid .card')].map((c) => Math.round(c.getBoundingClientRect().top)))].sort((a, b) => a - b); return t[1] - t[0]; })()`);
  // Zeilen ueber alle Seiten (jede Seite ein eigenes Raster, ihre letzte Zeile kann kuerzer sein); `at`: die erste Zeile unter dem Bild. Lage nur bis
  // dorthin gemessen: Seiten weiter unten zeichnet Chromium nicht (content-visibility), eine Messung dort wuerde sie aufbauen
  const lookAhead = () =>
    ctx.run(`(() => {
      const bottom = document.getElementById('view').getBoundingClientRect().bottom;
      const chunks = [...document.querySelectorAll('.library .grid-chunk')];
      const head = [...chunks[0].querySelectorAll('.card')];
      const cols = head.filter((c) => Math.abs(c.getBoundingClientRect().top - head[0].getBoundingClientRect().top) < 2).length;
      const rows = chunks.flatMap((ch) => { const cs = [...ch.querySelectorAll('.card')]; const out = []; for (let i = 0; i < cs.length; i += cols) out.push(cs.slice(i, i + cols)); return out; });
      let at = 0;
      while (at < rows.length && rows[at][0].getBoundingClientRect().top < bottom) at++;
      const loaded = (r) => (rows[r] ?? []).every((c) => c.querySelector('img.loaded'));
      const chunkOf = (r) => (rows[r] ? chunks.indexOf(rows[r][0].closest('.grid-chunk')) : -1);
      const state = (r) => (rows[r] ?? []).map((c) => { const i = c.querySelector('img'); return i ? (i.classList.contains('loaded') ? 'L' : i.complete ? 'c' : 'w') : '-'; }).join('');
      return { at, rows: rows.length, cols, entering: loaded(at - 1), seen: state(at - 1), ahead: [at, at + 1, at + 2].filter((r) => r < rows.length).map((r) => ({ r, chunk: chunkOf(r), loaded: loaded(r) })) };
    })()`);
  const late = [];
  const behind = [];
  const trace = [];
  const starved = [];
  for (let step = 1; step <= 16; step++) {
    await ctx.run(`document.getElementById('view').scrollBy({ top: ${rowStep}, behavior: 'instant' })`);
    await ctx.wait(120);
    // Die Zeile, die gerade unten ins Bild kam, steht mit ihren Plakaten da
    const now = await lookAhead();
    trace.push(`${step}:${now.at}/${now.rows}`); // Schritt: erste Zeile unter dem Bild / Zeilen da (kam die naechste Seite rechtzeitig?)
    if (now.rows - now.at < 2) starved.push(`${step}:${now.at}/${now.rows}`);
    if (!now.entering) late.push({ step, at: now.at, rows: now.rows, cols: now.cols, seen: now.seen, trace: trace.join(' ') });
    // ...und die drei Zeilen darunter sind geladen, auch ueber die Grenze einer Seite
    await ctx.wait(600);
    const next = await lookAhead();
    const missing = next.ahead.filter((x) => !x.loaded);
    if (missing.length) behind.push({ step, at: next.at, rows: next.rows, missing });
  }
  await debug('delay?images=0');
  check('Die naechste Seite ist da, bevor das Ende ins Bild kommt (Nachladen 900 px vorher, am Rollbereich gemessen)', starved.length === 0, `${starved.join(' ')} | ${trace.join(' ')}`);
  check('Rollen: jede Zeile kommt mit ihren Plakaten ins Bild (Bilder 0,15 s verzoegert)', late.length === 0, JSON.stringify(late));
  check('...die drei Zeilen unter dem Bild sind vorab geladen (Apple 117.4c), auch ueber die Grenze einer Seite', behind.length === 0, JSON.stringify(behind));

  // ---------- Nachgeladene Seite ----------
  await ctx.run(`document.getElementById('view').scrollTo({ top: document.getElementById('view').scrollHeight, behavior: 'instant' })`);
  check('Zweite Seite nachgeladen', await waitFor(`document.querySelectorAll('.library .grid .card:not(.sk-card)').length >= 120`, 8000));
  const second = await ctx.run(`[...document.querySelectorAll('.library .grid-chunk')].slice(1).flatMap((ch) => [...ch.querySelectorAll('.card')]).map((c) => ({ still: c.classList.contains('grid-still'), rise: c.classList.contains('grid-rise'), busy: c.getAnimations().some((a) => a.playState === 'running'), opacity: getComputedStyle(c).opacity }))`);
  check('...ihre Karten stehen sofort da (kein Auftritt beim Hereinrollen)', second.length >= 60 && second.every((c) => c.still && !c.rise && !c.busy && c.opacity === '1'), JSON.stringify(second.slice(0, 2)));

  // ---------- Suche ----------
  await ctx.run(`location.hash = '#/search?q=Testfilm'`);
  check('Suche: Treffer', await waitFor(`document.querySelectorAll('.search-group .grid .card').length >= 10`, 10000));
  const found = rowWise(await measure('.search-group .grid .card'));
  check('...treten Zeile fuer Zeile auf, darunter steht alles', found.ok, JSON.stringify(found));
  await ctx.wait(1200);

  // ---------- Anfragen: Nachladen ohne erneuten Auftritt ----------
  await debug('requests?count=80&open=80&by=1');
  await ctx.run(`location.hash = '#/requests'`);
  check('Anfragen: erste Seite', await waitFor(`document.querySelectorAll('.requests .rq-item').length >= 50`, 10000));
  const rq = rowWise(await measure('.requests .rq-item'));
  check('...tritt Zeile fuer Zeile auf', rq.ok, JSON.stringify(rq));
  await ctx.wait(1500);
  await ctx.run(`window.__rqFirst = document.querySelector('.requests .rq-item')`);
  await ctx.run(`document.getElementById('view').scrollTo({ top: document.getElementById('view').scrollHeight, behavior: 'instant' })`);
  check('...naechste Seite', await waitFor(`document.querySelectorAll('.requests .rq-item').length >= 80`, 10000));
  const again = await ctx.run(`(() => { const all = [...document.querySelectorAll('.requests .rq-item')]; const c = window.__rqFirst; return { first: all[0] === c, running: all.slice(0, 50).flatMap((x) => x.getAnimations()).filter((a) => a.playState === 'running').length, added: all.length - 50, addedSettled: all.slice(50).every((x) => x.classList.contains('grid-still') && !x.getAnimations().some((a) => a.playState === 'running')) }; })()`);
  check('...die stehenden Plakate bleiben an ihrem Platz und steigen nicht noch einmal auf, die neuen (nach dem Rollen) stehen sofort da', again.first && again.running === 0 && again.added >= 30 && again.addedSettled, JSON.stringify(again));
  // Gegenprobe: ein neu eingesetztes Plakat beginnt seinen Auftritt von vorn, mit grid-still (settleCards) steht es sofort
  const probe = await ctx.run(`(() => {
    const c = window.__rqFirst;
    const runs = () => c.getAnimations().some((a) => a.animationName === 'rise' && a.playState === 'running');
    c.parentElement.append(c);
    const plain = runs();
    c.classList.remove('grid-rise');
    c.classList.add('grid-still');
    c.parentElement.prepend(c);
    return { plain, still: runs() };
  })()`);
  check('Gegenprobe: neu eingesetzt stiege das Plakat noch einmal auf, mit grid-still nicht', probe.plain === true && probe.still === false, JSON.stringify(probe));

  // ---------- Grosser Bildschirm: alle Zeilen, die ins Bild passen, nicht fest drei (Apple 117.4a) ----------
  ctx.win.webContents.setZoomFactor(0.5);
  await ctx.run(`location.hash = '#/movies'`);
  await waitFor(`!!document.querySelector('.library .lib-controls .seg')`, 8000);
  await ctx.wait(600);
  await ctx.run(`document.querySelectorAll('.library .lib-controls .seg')[1].click()`); // "Ungesehen": ein neuer Bestand
  await ctx.wait(60);
  await waitFor(`!document.querySelector('.library .grid').classList.contains('swapping') && document.querySelectorAll('.library .grid-chunk').length >= 2 && !document.querySelector('.library .grid .sk-card')`, 8000);
  const big = rowWise(await measure('.library .grid .card'));
  const pages = await ctx.run(`document.querySelectorAll('.library .grid-chunk').length`);
  // Bis die Seite gemessen gezeichnet wurde (riseGrid), lieferte Chromium fuer die noch uebersprungene Seite (content-visibility) zu hohe Zeilen: die
  // letzte Zeile im Bild stand dann ohne Auftritt da
  check('Doppelt so viel Platz: auch die vierte, fuenfte, ... Zeile tritt auf, auch die sofort nachgeladene Seite, darunter steht alles', big.ok && big.rows >= 5 && pages >= 2, JSON.stringify({ ...big, pages }));
  await shot('GR-03-grosser-bildschirm.png');
  ctx.win.webContents.setZoomFactor(1);

  check('Keine Fehler in der Konsole', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass} bestanden, ${fail} fehlgeschlagen`);
  server.close();
  if (fail) throw new Error('Szenario fehlgeschlagen');
};
