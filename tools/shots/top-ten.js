// Startseite und Top 10 (P15, nach HomeStore, TopTenRow, TopTenAura und TopTenSettings der Apple-App), mit dem Mock-Server auf Port 8987:
//  - ohne Seerr: keine Seerr-Reihen, kein Hinweis zum Einrichten, keine Anfrage an Seerr; im Editor stehen die Seerr-Reihen ausgeschaltet
//  - Banner nur Neues aus der Mediathek (Filme und Serien abwechselnd), keine Trend-Folien
//  - mit Seerr: Top 10 Filme und Top 10 Serien (nur Titel der Mediathek, Reihenfolge der Trends), Rangziffern mit Rand und Schein in der Glow-Farbe des
//    Bereichs, ohne Glow farblos; Platzhalter nur beim ersten Laden; Zeitraum in den Einstellungen mit "Aktuell"
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/top-ten.js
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
  const PORT = 8987;
  const BASE = `http://127.0.0.1:${PORT}`;
  // Ein angefangener Film unter den Top 10: sein Plakat zeigt den Ring (Apple 119.22)
  const meridian = [...items.values()].find((i) => i.Type === 'Movie' && i.Name === 'Iron Meridian');
  state.progress.set(meridian.Id, Math.floor(meridian.RunTimeTicks * 0.6));
  state.played.add([...items.values()].find((i) => i.Type === 'Movie' && i.Name === 'Hollow Crown').Id);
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
  /** Arbeitsspeicher (privat, MB): der Seitenprozess und alle zusammen. Der Grafikprozess schwankt in der VM (Software-Grafik) bei jeder Aenderung um
   *  rund 100 MB; verglichen wird deshalb der Seitenprozess, unter gleichen Schritten (Aufbau, einmal hinunter und wieder hinauf scrollen). */
  const memory = () => {
    const m = ctx.app.getAppMetrics();
    const sum = (pick) => Math.round(m.filter(pick).reduce((s, p) => s + (p.memory.privateBytes ?? 0), 0) / 1024);
    return { page: sum((p) => p.type === 'Tab'), all: sum(() => true) };
  };
  const measureHome = async (hidden) => {
    await ctx.run(`window.jc.setSettings({ home: { hidden: ${JSON.stringify(hidden)} } })`);
    await rebuildHome();
    for (const y of [700, 1400, 2100, 0]) {
      await ctx.run(`document.querySelector('#view').scrollTo({ top: ${y} })`);
      await ctx.wait(700);
    }
    await ctx.wait(3000);
    return memory();
  };
  const seerrCalls = () => state.log.filter((l) => /^seerr:/.test(l.at)).length;
  const rowTitles = () => ctx.run(`[...document.querySelectorAll('.home .rows > .row h2')].map((h) => h.textContent)`);
  const topCards = (kind) => ctx.run(`[...document.querySelectorAll('.home .top10-row[data-kind=${kind}] .t10-card:not(.ph) .meta .l1')].map((x) => x.textContent)`);
  const rebuildHome = async () => {
    await go('#/settings/home', `!!document.querySelector('.home-rows')`);
    await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
    await waitFor(`!!document.querySelector('.topbar')`, 9000);
    await go('#/home', `!!document.querySelector('.home .rows .row')`);
    await ctx.wait(600);
  };

  // ---------- Ohne Seerr ----------
  state.log.length = 0;
  await go('#/home', `!!document.querySelector('.home .rows .row')`);
  await ctx.wait(1200);
  const titles0 = await rowTitles();
  check('Ohne Seerr: weder Top 10 noch "Filme im Trend" noch ein Hinweis zum Einrichten; keine Anfrage an Seerr', !titles0.some((x) => /Top 10|Trend/.test(x)) && !(await ctx.run(`!!document.querySelector('.trend-hint, .top10-row')`)) && seerrCalls() === 0, JSON.stringify(titles0));
  const labels = await ctx.run(`[...document.querySelectorAll('.home .hero-slide')].map((x) => x.dataset.kind)`);
  const TOP10 = `[...document.querySelectorAll('.settings-block')].find((b) => b.querySelector('.group-title')?.textContent === 'Top 10')`;
  check('Banner: nur Neues aus der Mediathek, Filme und Serien abwechselnd (6 Folien)', labels.length === 6 && labels[0] === 'movies' && labels[1] === 'series' && labels.every((x) => /^(movies|series)$/.test(x)), JSON.stringify(labels));
  await go('#/settings/home', `!!document.querySelector('.home-rows')`);
  const editor0 = await ctx.run(`[...document.querySelectorAll('.home-row')].map((r) => r.dataset.key + (r.classList.contains('locked') ? ':locked' : '') + (r.querySelector('.switch').disabled ? ':disabled' : ''))`);
  check('Editor ohne Seerr: Top 10 und Trend stehen ausgeschaltet und gesperrt da, mit Grund', ['top10Movies', 'top10Series', 'trending'].every((id) => editor0.includes(`${id}:locked:disabled`)) && /nur mit Seerr/.test(await ctx.run(`document.querySelector('.settings-panel').innerText`)), JSON.stringify(editor0));
  check('Kein Regler "Trend-Filme im Banner" mehr; Top 10: "Seerr ist nicht verbunden"', !(await ctx.run(`/Trend-Filme im Banner/.test(document.querySelector('.settings-panel').innerText)`)) && /Seerr ist nicht verbunden/.test(await ctx.run(`${TOP10}.innerText`)));

  // ---------- Mit Seerr ----------
  SEERR.permissions = 32;
  SEERR.trendingDelay = 1500; // die erste Rangliste kommt spaet: Platzhalter sind zu sehen
  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await waitFor(`!!document.querySelector('.topbar')`, 9000);
  await go('#/home', `!!document.querySelector('.home .rows .row')`);
  const placeholders = await waitFor(`!!document.querySelector('.home .top10-row.loading .t10-card.ph')`, 3000);
  // Schein (Canvas) und Ziffer (SVG) rechnen mit derselben Schrift: sonst steht der Schein neben der Ziffer (bis 1.2.126 bei der 1 rund 25 px daneben).
  // Gemessen an den Platzhaltern: sie zeichnen alle zehn Raenge, die Karten danach kopieren nur
  const together = await ctx.run(`[...document.querySelectorAll('.home .top10-row .t10-card')].filter((c) => c.querySelector('.t10-glow')?.dataset.glow === 'drawn').map((c) => { const text = c.querySelector('.t10-fill'); return { rank: text.textContent, digit: text.getComputedTextLength(), glow: c.querySelector('.t10-glow').getContext('2d').measureText(text.textContent).width }; })`);
  await ctx.run(`document.querySelector('.home .top10-row')?.scrollIntoView({ block: 'center' })`);
  await ctx.wait(200);
  await ctx.capture(path.join(out, 'TT-00-platzhalter.png'));
  SEERR.trendingDelay = 0;
  await waitFor(`document.querySelectorAll('.home .top10-row:not(.loading) .t10-card').length >= 9`, 9000);
  await ctx.wait(900);
  const movies = await topCards('movies');
  const series = await topCards('series');
  check('Beim ersten Laden Platzhalter an den Plaetzen der Top 10', placeholders);
  check('Der Schein ist so breit gesetzt wie seine Ziffer (alle zehn Raenge, dieselbe Schrift, hoechstens 1 px Unterschied)', together.length === 10 && together.every((x) => Math.abs(x.digit - x.glow) <= 1), JSON.stringify(together.map((x) => [x.rank, Math.round(x.digit * 10) / 10, Math.round(x.glow * 10) / 10])));
  check('Top 10 Filme: nur Titel der Mediathek, in der Reihenfolge der Trends dieser Woche', JSON.stringify(movies) === JSON.stringify(['Echoes of Tomorrow', 'Iron Meridian', 'Midnight Cartographers', 'Solar Winds', 'Velocity', 'Hollow Crown', 'Paper Moons']), JSON.stringify(movies));
  check('Top 10 Serien: weniger als zehn, wenn es nicht mehr gibt (keine Ersatzinhalte)', JSON.stringify(series) === JSON.stringify(['Starfall Station', 'Harbor Lights']), JSON.stringify(series));
  const corners = await ctx.run(`(() => Object.fromEntries([...document.querySelectorAll('.home .top10-row .t10-card:not(.ph)')].map((c) => [c.querySelector('.meta .l1').textContent, { corner: c.querySelector('.corner')?.className ?? '', text: c.querySelector('.corner.count')?.textContent ?? '', label: c.getAttribute('aria-label') }])))()`);
  const iron = corners['Iron Meridian'];
  check('Top 10: angefangener Film mit Ring, der Fortschritt am Ende der Beschriftung; andere Filme ohne Ecke', iron?.corner === 'corner ring' && iron.label.endsWith(`, ${Math.max(1, Math.floor((state.progress.get(meridian.Id) / meridian.RunTimeTicks) * 100))} Prozent gesehen`) && corners['Velocity']?.corner === '', JSON.stringify({ iron, velocity: corners['Velocity'] }));
  check('Top 10: Serie mit ungesehenen Folgen zeigt ihre Zahl, nie einen Ring (wie Apple; bis 1.2.89 ohne Zeichen)', corners['Starfall Station']?.corner === 'corner count' && Number(corners['Starfall Station'].text) > 0 && !/Prozent/.test(corners['Starfall Station'].label), JSON.stringify(corners['Starfall Station']));
  const crown = corners['Hollow Crown'];
  check('Top 10 in Worten: Haken "Gesehen", Zahl "n ungesehen", ohne Ecke nichts (bis 1.2.128 nannte die Beschriftung nur den Ring)', crown?.corner === 'corner played' && crown.label.endsWith(', Gesehen') && corners['Starfall Station']?.label.endsWith(`, ${corners['Starfall Station'].text} ungesehen`) && !/gesehen/i.test(corners['Velocity']?.label), JSON.stringify([crown?.label, corners['Starfall Station']?.label, corners['Velocity']?.label]));
  const titles1 = await rowTitles();
  check('Reihenfolge wie die Apple-App: Top 10 nach "Als Naechstes", vor den Neuzugaengen; "Filme im Trend" vor den Entdecken-Reihen (seit 1.2.25; "Entdecken" seit 1.2.85) ganz unten', titles1.indexOf('Top 10 Filme') === titles1.indexOf('Als Nächstes') + 1 && titles1.indexOf('Top 10 Serien') === titles1.indexOf('Top 10 Filme') + 1 && titles1.indexOf('Filme im Trend') === titles1.indexOf('Entdecken') - 1 && titles1.indexOf('Entdecken') === titles1.indexOf('Beliebte Filme') - 1 && titles1.at(-1) === 'Demnächst: Serien', JSON.stringify(titles1));
  check('Unter dem Titel: Zeitraum, Mediathek, Quelle', (await ctx.run(`document.querySelector('.home .top10-row[data-kind=movies] .row-head .sub').textContent`)) === 'Im Trend diese Woche · aus deiner Mediathek · Quelle Seerr');
  const geo = await ctx.run(`(() => {
    const c = document.querySelector('.home .top10-row[data-kind=movies] .t10-card');
    const thumb = c.querySelector('.thumb').getBoundingClientRect();
    const num = c.querySelector('.t10-fill').getBBox();
    const svg = c.querySelector('.t10-numeral').getBoundingClientRect();
    const posterW = parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--poster-w'));
    return { posterW: Math.round(thumb.width), base: posterW, digitH: Math.round(num.height), posterH: Math.round(thumb.height), numLeft: Math.round(svg.left), thumbLeft: Math.round(thumb.left), z: [...document.querySelectorAll('.home .top10-row[data-kind=movies] .t10-card')].slice(0, 3).map((x) => getComputedStyle(x).zIndex), stroke: c.querySelector('.t10-aura text:last-child').getAttribute('stroke'), stops: [...c.querySelectorAll('linearGradient stop')].map((s) => s.getAttribute('stop-color')), halo: !c.querySelector('.t10-halo').hidden };
  })()`);
  check('Masse: Plakat 1,12 x so breit wie die Reihen, die Ziffer ragt hoch hinter dem Plakat hervor, fruehere Karten liegen ueber spaeteren', Math.abs(geo.posterW - Math.round(geo.base * 1.12)) <= 1 && geo.digitH > geo.posterH * 0.6 && geo.numLeft < geo.thumbLeft && Number(geo.z[0]) > Number(geo.z[1]) && Number(geo.z[1]) > Number(geo.z[2]), JSON.stringify(geo));
  check('Rand im Verlauf der Glow-Farbe (Lila zu Blau), grosser Lichtschein dahinter', geo.stroke.startsWith('url(#') && geo.stops.length === 2 && geo.stops[0] !== geo.stops[1] && geo.halo, JSON.stringify(geo.stops));
  await ctx.run(`document.querySelector('.home .top10-row[data-kind=movies]').scrollIntoView({ block: 'center' })`);
  await ctx.wait(700);
  await ctx.capture(path.join(out, 'TT-01-top10.png'));
  const rest = await ctx.run(`getComputedStyle(document.querySelector('.home .top10-row .t10-aura')).opacity`);
  check('Am Desktop leuchten Rand und Schein ohne Zeiger zu 80 %', rest === '0.8', rest);

  // ---------- Schatten als eigene Flaeche, Zeiger und Druecken bewegen nur das Plakat (Apple 109.6, 112.1) ----------
  const CARD = '.home .top10-row[data-kind=movies] .t10-card:not(.ph)';
  const shade = await ctx.run(`(() => {
    const cards = [...document.querySelectorAll('.home .top10-row .t10-card:not(.ph)')];
    const c = cards[0];
    const t = c.querySelector('.thumb').getBoundingClientRect();
    const s = c.querySelector('.t10-shade')?.getBoundingClientRect();
    return { all: cards.every((x) => x.querySelectorAll('.t10-shade').length === 1), same: !!s && Math.abs(s.left - t.left) < 0.5 && Math.abs(s.top - t.top) < 0.5 && Math.abs(s.width - t.width) < 0.5 && Math.abs(s.height - t.height) < 0.5,
      shadeShadow: getComputedStyle(c.querySelector('.t10-shade')).boxShadow, thumbShadow: getComputedStyle(c.querySelector('.thumb')).boxShadow,
      under: Number(getComputedStyle(c.querySelector('.t10-shade')).zIndex) < Number(getComputedStyle(c.querySelector('.thumb')).zIndex), placeholders: document.querySelectorAll('.t10-card.ph .t10-shade').length };
  })()`);
  check('Den Schatten auf die Ziffer wirft eine eigene Flaeche am Platz des Plakats (unter ihm), nicht das Plakat selbst', shade.all && shade.same && shade.under && /-5px 2px 18px/.test(shade.shadeShadow) && !/-5px/.test(shade.thumbShadow) && shade.placeholders === 0, JSON.stringify(shade));
  const glowFirst = await ctx.run(`(() => { const cs = [...document.querySelectorAll('.home .top10-row .t10-glow')]; const c = document.querySelector('${CARD} .t10-glow'); const d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; let a = 0; for (let i = 3; i < d.length; i += 4) a += d[i]; return { kinds: cs.map((x) => x.dataset.glow), alpha: a }; })()`);
  check('Schein der Ziffern: jeder Rang einmal weichgezeichnet, gleiche Raenge (zweite Reihe) kopiert', glowFirst.kinds.filter((k) => k === 'drawn').length <= 10 && glowFirst.kinds.every((k) => k === 'drawn' || k === 'copied') && glowFirst.alpha > 0, JSON.stringify(glowFirst.kinds));
  const parts = `(() => { const c = document.querySelector('${CARD}'); const r = (s) => { const b = c.querySelector(s).getBoundingClientRect(); return [b.left, b.top, b.width, b.height].map((v) => Math.round(v * 10) / 10).join(','); }; const t = getComputedStyle(c.querySelector('.thumb')); const sh = getComputedStyle(c.querySelector('.t10-shade')); return { numeral: r('.t10-numeral-box'), meta: r('.meta'), shade: r('.t10-shade'), halo: r('.t10-halo'), thumb: t.transform, thumbScale: t.scale, shadeScale: sh.scale, shadeTransform: sh.transform, aura: getComputedStyle(c.querySelector('.t10-aura')).opacity }; })()`;
  // Keine Grafik-Ebene auf Vorrat (bis 1.2.146 auf der Startseite rund 80, auf eingebauter Grafik ruckelte das Scrollen): kein Weichzeichner an unsichtbaren
  // Abspielknoepfen und Pfeilen, der Schein der Ziffern liegt im Arbeitsspeicher (ein Canvas der Grafikkarte waere eine eigene Ebene)
  const idle = await ctx.run(`(() => { const of = (s) => [...document.querySelectorAll(s)].map((x) => getComputedStyle(x).backdropFilter); const fab = of('.home .play-fab'); const arrow = of('.home .row-body .arrow'); return { fab: fab.length, arrow: arrow.length, blur: [...fab, ...arrow].filter((v) => v !== 'none').length, gpu: [...document.querySelectorAll('.home .t10-glow')].filter((c) => c.getContext('2d').getContextAttributes().willReadFrequently !== true).length }; })()`);
  check('Ohne Zeiger: kein Abspielknopf und kein Pfeil zeichnet weich, der Schein der Ziffern ist kein Canvas der Grafikkarte', idle.fab > 0 && idle.arrow > 0 && idle.blur === 0 && idle.gpu === 0, JSON.stringify(idle));
  const wc = ctx.win.webContents;
  const pt = await ctx.run(`(() => { const r = document.querySelector('${CARD} .thumb').getBoundingClientRect(); return [Math.round(r.left + r.width / 2), Math.round(r.top + r.height * 0.2)]; })()`);
  const before = await ctx.run(parts);
  wc.sendInputEvent({ type: 'mouseMove', x: pt[0], y: pt[1] });
  await ctx.wait(500);
  const hover = await ctx.run(parts);
  const shown = await ctx.run(`(() => { const b = (s) => getComputedStyle(document.querySelector(s)).backdropFilter; return { fab: b('${CARD} .play-fab'), arrow: b('.home .top10-row[data-kind=movies] .arrow.right') }; })()`);
  check('Mit dem Zeiger auf der Karte zeichnen ihr Abspielknopf und der Pfeil der Reihe weich', shown.fab.startsWith('blur(') && shown.arrow.startsWith('blur('), JSON.stringify(shown));
  check('Zeiger auf der Karte: nur das Plakat hebt sich; Ziffer, Schatten, Lichtschein und Titel bleiben stehen, Rand und Schein leuchten voll', hover.thumb !== 'none' && hover.numeral === before.numeral && hover.meta === before.meta && hover.shade === before.shade && hover.halo === before.halo && hover.aura === '1', JSON.stringify({ before, hover }));
  await ctx.capture(path.join(out, 'TT-03-zeiger.png'));
  wc.sendInputEvent({ type: 'mouseDown', x: pt[0], y: pt[1], button: 'left', clickCount: 1 });
  await ctx.wait(220);
  const down = await ctx.run(parts);
  // Loslassen abseits der Karte: kein Klick, die Startseite bleibt
  wc.sendInputEvent({ type: 'mouseMove', x: 6, y: 600 });
  wc.sendInputEvent({ type: 'mouseUp', x: 6, y: 600, button: 'left', clickCount: 1 });
  await ctx.wait(500);
  const after = await ctx.run(parts);
  check('Druecken: Plakat und Schattenflaeche federn zusammen ein (0,95), Ziffer und Titel bleiben stehen; danach zurueck', down.thumbScale === '0.95' && down.shadeScale === '0.95' && down.numeral === before.numeral && down.meta === before.meta && (after.thumbScale === 'none' || after.thumbScale === '1') && (after.shadeScale === 'none' || after.shadeScale === '1') && (await ctx.run(`location.hash`)) === '#/home', JSON.stringify({ down, after }));

  // ---------- Pfeile zum Blaettern: sie liegen ueber den Karten (bis 1.2.128 dahinter, weil fruehere Karten ueber spaeteren liegen) ----------
  const arrows = () => ctx.run(`(() => {
    const row = document.querySelector('.home .top10-row[data-kind=movies]');
    const s = row.querySelector('.scroller');
    const arrow = (side) => {
      const a = row.querySelector('.arrow.' + side);
      const r = a.getBoundingClientRect();
      const free = [[0.5, 0.5], [0.2, 0.2], [0.8, 0.2], [0.2, 0.8], [0.8, 0.8]].every(([x, y]) => a.contains(document.elementFromPoint(r.left + r.width * x, r.top + r.height * y)));
      return { x: r.left + r.width / 2, y: r.top + r.height / 2, opacity: +getComputedStyle(a).opacity, free };
    };
    return { offset: Math.round(s.scrollLeft), more: s.scrollWidth - s.clientWidth, bottom: s.getBoundingClientRect().bottom, left: arrow('left'), right: arrow('right') };
  })()`);
  const pressArrow = async (a) => {
    wc.sendInputEvent({ type: 'mouseMove', x: Math.round(a.x), y: Math.round(a.y) });
    await ctx.wait(300);
    wc.sendInputEvent({ type: 'mouseDown', x: Math.round(a.x), y: Math.round(a.y), button: 'left', clickCount: 1 });
    wc.sendInputEvent({ type: 'mouseUp', x: Math.round(a.x), y: Math.round(a.y), button: 'left', clickCount: 1 });
    await ctx.wait(1200);
  };
  const start = await arrows();
  wc.sendInputEvent({ type: 'mouseMove', x: 640, y: Math.round(start.bottom - 8) });
  await ctx.wait(450);
  const first = await arrows();
  check('Top 10 breiter als das Fenster: mit dem Zeiger auf der Reihe steht der Pfeil nach rechts ganz ueber den Karten', first.more > 100 && first.right.opacity === 1 && first.right.free && first.left.opacity === 0, JSON.stringify(first));
  await ctx.capture(path.join(out, 'TT-04-pfeil.png'));
  await pressArrow(first.right);
  const paged = await arrows();
  check('...ein Klick blaettert (keine Karte geht auf), und der Pfeil nach links steht ebenso frei', paged.offset > 100 && paged.left.opacity === 1 && paged.left.free && (await ctx.run(`location.hash`)) === '#/home', JSON.stringify(paged));
  await ctx.capture(path.join(out, 'TT-05-geblaettert.png'));
  await ctx.run(`document.querySelector('.home .top10-row[data-kind=movies] .scroller').scrollTo({ left: 0, behavior: 'instant' })`);
  wc.sendInputEvent({ type: 'mouseMove', x: 6, y: 600 });
  await ctx.wait(400);

  // ---------- Zweiter Aufbau: keine Platzhalter, aus dem Speicher ----------
  state.log.length = 0;
  SEERR.trendingDelay = 2000; // die neue Rangfolge kommt spaet: waere die Startseite auf Platzhalter angewiesen, staenden sie jetzt da
  await ctx.run(`document.dispatchEvent(new CustomEvent('reload-data'))`);
  await waitFor(`!!document.querySelector('.home .rows .row')`, 9000);
  await ctx.wait(400);
  const again = await ctx.run(`({ loading: !!document.querySelector('.home .top10-row.loading'), cards: document.querySelectorAll('.home .top10-row:not(.loading) .t10-card').length })`);
  SEERR.trendingDelay = 0;
  await waitFor(`document.querySelectorAll('.home .top10-row .t10-card').length >= 9`, 6000);
  await ctx.wait(2200);
  check('Neu laden: keine Platzhalter mehr (die Reihen von vorhin stehen sofort, waehrend die Rangfolge neu kommt), die Rangfolge wird neu geholt', !again.loading && again.cards >= 9 && state.log.some((l) => l.at === 'seerr:GET /discover/trending'), JSON.stringify(again));

  // ---------- Einstellungen: Zeitraum und Aktuell ----------
  await go('#/settings/home', `!!${TOP10}`);
  await waitFor(`/Seerr · diese Woche · 7 Filme, 2 Serien/.test(${TOP10}.innerText)`, 5000);
  check('Einstellungen > Startseite > Top 10: Zeitraum (Heute, Diese Woche) und "Aktuell"', /Seerr · diese Woche · 7 Filme, 2 Serien/.test(await ctx.run(`${TOP10}.innerText`)) && JSON.stringify(await ctx.run(`[...${TOP10}.querySelectorAll('.seg')].map((b) => b.textContent)`)) === JSON.stringify(['Heute', 'Diese Woche']), await ctx.run(`${TOP10}.innerText`));
  const editor1 = await ctx.run(`[...document.querySelectorAll('.home-row')].map((r) => r.dataset.key + (r.classList.contains('locked') ? ':locked' : ''))`);
  check('Mit Seerr: die Seerr-Reihen sind im Editor bedienbar', ['top10Movies', 'top10Series', 'trending'].every((id) => editor1.includes(id)), JSON.stringify(editor1));
  await ctx.capture(path.join(out, 'TT-02-einstellungen.png'));
  await ctx.run(`[...${TOP10}.querySelectorAll('.seg')].find((b) => b.textContent === 'Heute').click()`);
  check('"Heute" gewaehlt: "Aktuell" sagt es, sobald geladen', await waitFor(`/Seerr · heute · 7 Filme, 2 Serien/.test(${TOP10}.innerText)`, 6000), await ctx.run(`${TOP10}.innerText`));
  await go('#/home', `document.querySelectorAll('.home .top10-row:not(.loading) .t10-card').length >= 9`);
  await ctx.wait(500);
  check('Startseite mit "Heute": andere Reihenfolge, Paper Moons vorn', (await topCards('movies'))[0] === 'Paper Moons' && /Im Trend heute/.test(await ctx.run(`document.querySelector('.home .top10-row .row-head .sub').textContent`)), JSON.stringify(await topCards('movies')));
  const glowAgain = await ctx.run(`(() => { const cs = [...document.querySelectorAll('.home .top10-row .t10-glow')]; const c = document.querySelector('${CARD} .t10-glow'); const d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; let a = 0; for (let i = 3; i < d.length; i += 4) a += d[i]; return { kinds: cs.map((x) => x.dataset.glow), alpha: a }; })()`);
  check('Neu aufgebaute Reihen zeichnen den Schein nicht neu weich: alle kopiert, Bild gleich wie gezeichnet', glowAgain.kinds.length >= 9 && glowAgain.kinds.every((k) => k === 'copied') && glowAgain.alpha === glowFirst.alpha, JSON.stringify({ kinds: glowAgain.kinds, alpha: [glowFirst.alpha, glowAgain.alpha] }));

  // ---------- Regler der Intensitaet: die Startseite im Speicher zeichnet nicht mit, erst beim Zurueckkehren (sonst ruckelte der Regler) ----------
  const intensity = async (...values) => {
    await go('#/settings/appearance', `!!document.querySelector('.glow-settings input[type=range]')`);
    await ctx.run(`(() => { const make = Document.prototype.createElement; window.__canvases = 0; document.createElement = function (tag, o) { if (tag === 'canvas') window.__canvases++; return make.call(this, tag, o); }; })()`);
    for (const v of values) await ctx.run(`(() => { const r = document.querySelector('.glow-settings input[type=range]'); r.value = ${v}; r.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    const during = await ctx.run(`window.__canvases`);
    await ctx.wait(900); // gebuendelt gespeichert (saveSoon)
    await go('#/home', `document.querySelectorAll('.home .top10-row:not(.loading) .t10-card').length >= 9`);
    await ctx.wait(400);
    const after = await ctx.run(`(() => { const c = document.querySelector('${CARD} .t10-glow'); const d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; let a = 0; for (let i = 3; i < d.length; i += 4) a += d[i]; const made = window.__canvases; delete document.createElement; return { made, alpha: a }; })()`);
    return { during, ...after };
  };
  const dim = await intensity(80, 60, 40);
  check('Regler verschoben: waehrenddessen zeichnet die Startseite keinen Schein neu, zurueck auf ihr steht der neue (schwaecher)', dim.during === 0 && dim.made > 0 && dim.alpha > 0 && dim.alpha < glowFirst.alpha, JSON.stringify({ ...dim, first: glowFirst.alpha }));
  await intensity(100);

  // ---------- Ambient Glow aus: farbloser Rand, kein Schein ----------
  await ctx.run(`window.jc.setSettings({ glow: { enabled: false } })`);
  await rebuildHome();
  await waitFor(`document.querySelectorAll('.home .top10-row:not(.loading) .t10-card').length >= 9`, 6000);
  const plain = await ctx.run(`(() => { const c = document.querySelector('.home .top10-row .t10-card'); return { stops: [...c.querySelectorAll('linearGradient stop')].map((s) => s.getAttribute('stop-color')), blurred: c.querySelectorAll('.t10-glow').length, halo: c.querySelector('.t10-halo').hidden }; })()`);
  check('Ambient Glow aus: farbloser Rand (grau), kein Schein, kein Lichtschein', plain.stops.every((s) => s === 'rgb(120, 120, 130)') && plain.blurred === 0 && plain.halo, JSON.stringify(plain));
  await ctx.run(`window.jc.setSettings({ glow: { enabled: true } })`);

  // ---------- Arbeitsspeicher: Top 10 ausgeblendet gegen eingeblendet (gleiche Schritte) ----------
  const off = await measureHome(['top10Movies', 'top10Series']);
  const on = await measureHome([]);
  const off2 = await measureHome(['top10Movies', 'top10Series']);
  const on2 = await measureHome([]);
  console.log(`INFO Arbeitsspeicher der Startseite (privat): Seitenprozess ${off.page}/${off2.page} MB ohne, ${on.page}/${on2.page} MB mit den Top-10-Reihen; alle Prozesse ${off.all}/${off2.all} gegen ${on.all}/${on2.all} MB`);
  const extra = Math.min(on.page, on2.page) - Math.max(off.page, off2.page);
  check('Arbeitsspeicher: die beiden Top-10-Reihen kosten den Seitenprozess hoechstens 40 MB', extra <= 40, `${extra} MB`);

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
