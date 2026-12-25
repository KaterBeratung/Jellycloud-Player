// Platz der Tags auf den Plakaten (JC_DEV=1, JC_FAKE_MPV=1): die Aufloesung (Mediathek) und der Stand bei Seerr stehen an derselben Stelle, gleich
// hoch und mit demselben Abstand zu beiden Raendern (Bericht vom 24.12.2026: die von Seerr sassen seit 1.2.90 5 px hoeher). Gemessen wird jedes
// Plakat mit Tag auf Startseite, Suche, Entdecken, Anfragen und Seerr-Seite, dazu jeder Stand neben Plakaten der Mediathek, im grossen und im
// kleinsten Fenster. Freier Port: mehrere Laeufe nebeneinander sind moeglich (etwa mit --force-device-scale-factor=1.5).
// Aufnahmen: SHOT_DIR/CT-*.png.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/card-tags.js
const path = require('node:path');
const { server, SEERR } = require('../mock-server');

const STATES = ['Angefragt', 'Genehmigt', 'In Bearbeitung', 'Teilweise', 'Verfügbar', 'Abgelehnt', 'Fehlgeschlagen'];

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
  const waitFor = async (js, ms = 9000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    const ok = await waitFor(ready);
    await ctx.wait(700); // Einstieg der Karten
    return ok;
  };

  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });
  const BASE = `http://127.0.0.1:${server.address().port}`;
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  // Je Stand einer Anfrage eine: wartet, genehmigt, in Bearbeitung, teilweise da, abgelehnt, gescheitert, abgeschlossen
  await debug('requests?count=1&open=1');
  for (const status of [2, 2, 2, 3, 4, 5]) await debug(`requests?count=1&status=${status}`);
  await debug('media?tmdb=90002&type=movie&status=2');
  await debug('media?tmdb=90003&type=movie&status=3');
  await debug('media?tmdb=90004&type=movie&status=4');
  SEERR.watchlist = [{ tmdbId: 4242, mediaType: 'movie', title: 'Mock Arrival' }];

  ctx.win.setContentSize(1440, 900);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' }))`);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await waitFor(`!!document.querySelector('.topbar')`);

  /** Alle Plakate mit Tag der sichtbaren Seite: Text, Abstand zum linken und unteren Rand, Hoehe, Luft rechts. */
  const measure = () => ctx.run(`[...document.querySelectorAll('.card .thumb')].flatMap((thumb) => {
    const tag = thumb.querySelector('.tag');
    if (!tag || thumb.closest('.card.landscape') || !thumb.getClientRects().length || !tag.getClientRects().length) return [];
    const t = thumb.getBoundingClientRect(), b = tag.getBoundingClientRect(), r = (n) => Math.round(n * 2) / 2; // auf halbe Bildpunkte: eine Karte kann noch einsteigen
    return [{ text: tag.textContent, seerr: tag.dataset.kind.startsWith('seerr'), at: [r(b.left - t.left), r(t.bottom - b.bottom), r(b.height)].join('/'), room: r(t.right - b.right) }];
  })`);
  const seen = new Set();
  let place = null; // Platz des Tags auf den Plakaten der Mediathek: der Massstab
  const compare = async (where, { library = false, seerr = false } = {}) => {
    const cards = await measure();
    const of = (kind) => cards.filter((c) => c.seerr === kind);
    const places = (list) => [...new Set(list.map((c) => c.at))];
    for (const c of of(true)) seen.add(c.text);
    const lib = places(of(false)), req = places(of(true));
    if (!place && lib.length === 1) place = lib[0];
    const enough = (!library || of(false).length) && (!seerr || of(true).length);
    check(`${where}: Tags an derselben Stelle`, !!enough && [...lib, ...req].every((p) => p === place) && cards.every((c) => c.room >= 0),
      `links/unten/Hoehe: Mediathek ${lib.join(' ') || '-'} (${of(false).length}), Seerr ${req.join(' ') || '-'} (${of(true).length})`);
  };

  for (const [name, w, h] of [['gross', 1440, 900], ['klein', 920, 620]]) {
    ctx.win.setContentSize(w, h);
    await ctx.wait(500);
    // Beide Arten nebeneinander in einem Raster: jeder Stand eines Titels zwischen den Filmen der Mediathek
    await go('#/movies', `document.querySelectorAll('.grid-chunk .card.poster:not(.sk-card) .tag').length > 3`);
    await ctx.run(`import('./js/views/request-card.js').then((m) => {
      const chunk = document.querySelector('.grid-chunk');
      [[5, 'Da'], [4, 'Teilweise da'], [3, 'In Arbeit'], [2, 'Wartet']].forEach(([status, title], i) => {
        const card = m.requestCard({ id: 4242 + i, mediaType: 'movie', title, year: 2024, status, posterPath: '/mockposter0003.jpg' }, 0);
        chunk.insertBefore(card, chunk.children[i * 2]);
      });
    })`);
    await ctx.wait(900);
    await compare(`${name}, beide Arten in einem Raster`, { library: true, seerr: true });
    await ctx.capture(path.join(out, `CT-01-raster-${name}.png`));

    await go('#/home', `!!document.querySelector('.home .trend-row .req-card') && [...document.querySelectorAll('.home .rows h2')].some((x) => x.textContent === 'Meine Anfragen')`);
    await compare(`${name}, Startseite`, { library: true, seerr: true });
    await go('#/search?q=wild', `!!document.querySelector('.seerr-group .req-card')`);
    await compare(`${name}, Suche`, { seerr: true });
    await go('#/discover/movie', `document.querySelectorAll('.grid .req-card').length > 3`);
    await compare(`${name}, Entdecken`, { seerr: true });
    await go('#/seerr/movie/603', `!!document.querySelector('.req-card .tag')`);
    await compare(`${name}, Empfohlen`, { seerr: true });
    await go('#/requests', `document.querySelectorAll('.requests .rq-item .tag').length >= 4`);
    await compare(`${name}, Anfragen offen`, { seerr: true });
    await ctx.run(`[...document.querySelectorAll('.requests .lib-controls .segmented button')].find((b) => b.textContent === 'Abgeschlossen')?.click()`);
    await waitFor(`[...document.querySelectorAll('.requests .rq-item .tag')].some((x) => x.textContent === 'Abgelehnt')`);
    await ctx.wait(500);
    await compare(`${name}, Anfragen abgeschlossen`, { seerr: true });
  }
  check('Jeder Stand kam vor', STATES.every((s) => seen.has(s)), [...seen].join(', '));

  // Ein neuer Stand (Anfrage gestellt) ersetzt das Tag, statt ein zweites danebenzustellen; geloescht heisst: kein Tag
  const swap = await ctx.run(`import('./js/views/request-card.js').then((m) => {
    const r = { id: 7001, mediaType: 'movie', title: 'Neu', year: 2026, status: 0, posterPath: null };
    const el = m.requestCard(r, 0), tags = () => [...el.querySelectorAll('.tag')].map((x) => x.textContent).join();
    document.querySelector('.requests').append(el);
    const steps = [tags()];
    for (const s of [2, 5, 7]) { m.showStatuses([{ mediaType: 'movie', id: 7001, status: s }]); steps.push(tags()); }
    el.remove();
    return steps;
  })`);
  check('Stand wechselt: immer genau ein Tag, ohne Stand keines', JSON.stringify(swap) === JSON.stringify(['', 'Angefragt', 'Verfügbar', '']), JSON.stringify(swap));

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Konsolenfehler', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
