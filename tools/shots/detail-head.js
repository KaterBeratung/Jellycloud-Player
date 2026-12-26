// Kopf der Detailseite (Plan B114 P3, Apple-App Build 112/113), mit dem Mock-Server auf Port 8998:
//  - Logo bzw. Titel, Angabenzeile, Tags und Knoepfe mittig; die Angabenzeile bleibt einzeilig: vorn hoechstens drei Genres, passt es nicht, eins weniger
//  - Gesehen: der runde Knopf faehrt zur Kapsel "Gesehen" aus (sofort, mit Bewegung); ein zweiter Klick waehrend des Speicherns zaehlt nicht; nimmt der Server
//    es nicht an, steht der alte Stand wieder da und ein Hinweis sagt es
//  - "…": Abschnitte (Von vorn/Trailer, Ton/Untertitel als Untermenues mit Zurueck, Favorit/Problem melden, Neu laden/Metadaten); Favorit mit Hinweis, auch im Fehlerfall
//  - Slogan ueber der Handlung, "Empfohlen" (Seerr) vor "Aehnliche Titel" und den Informationen mit den Links zu IMDb und TMDB (nur Adressen, nie angeklickt:
//    das oeffnete den echten Browser)
//  - Folge: Logo der Serie als Weg zu ihr, vorn in der Angabenzeile ihr Name; schmales Fenster (920)
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/detail-head.js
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
  const PORT = 8998;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });

  // ---------- Testdaten ----------
  const byName = (type, name) => [...items.values()].find((i) => i.Type === type && i.Name === name);
  const aurora = byName('Movie', 'Aurora Protocol'); // Logo, angefangen (37 %), 4K Dolby Vision
  const paper = byName('Movie', 'Paper Moons'); // TMDB 4242 (Seerr: Mock Arrival), nicht angefangen
  // lange Genres (wie die Serien-Genres von TMDB): breit passen drei, im schmalen Fenster (920) nicht mehr
  const GENRES = ['Science Fiction & Fantasy', 'Action & Adventure', 'Psychological Thriller', 'Music'];
  paper.Genres = GENRES;
  paper.GenreItems = GENRES.map((g, i) => ({ Name: g, Id: `genre${i}` }));
  paper.ProviderIds = { Tmdb: '4242', Imdb: 'tt0004242' };
  const starfall = byName('Series', 'Starfall Station');
  starfall.ImageTags = { ...starfall.ImageTags, Logo: 'slogo001' };
  const ep = [...items.values()].find((i) => i.Type === 'Episode' && i.SeriesId === starfall.Id && i.ParentIndexNumber === 1 && i.IndexNumber === 5);
  Object.assign(ep, { ParentLogoItemId: starfall.Id, ParentLogoImageTag: 'slogo001' });
  SEERR.related.set('movie:4242:recommendations', [
    { id: 7001, mediaType: 'movie', title: 'Trend Film Eins', releaseDate: '2026-02-01', posterPath: '/trendposter0001.jpg' },
    { id: 1399, mediaType: 'tv', name: 'Mock Thrones', firstAirDate: '2011-04-17', posterPath: '/mockposter0002.jpg' }
  ]);
  SEERR.statuses.set('tv:1399', 5); // laut Seerr verfuegbar: die Karte sieht zuerst in der Mediathek nach (Starfall Station, TMDB 1399)

  ctx.win.setContentSize(1440, 900);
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
  const openItem = async (id) => {
    await ctx.run(`location.hash = '#/home'`);
    await waitFor(`!!document.querySelector('.home')`, 9000);
    await ctx.run(`location.hash = '#/item/${id}'`);
    await waitFor(`!!document.querySelector('.detail .detail-actions [data-action="play"]')`, 9000);
    await ctx.wait(1200); // Einblenden des Kopfes und Antwort zur Wiedergabe (Tags)
  };
  const clearToasts = async () => {
    await ctx.run(`document.querySelector('.notice-cap.in .notice-cap-btn')?.click()`);
    await waitFor(`!document.querySelector('.notice-cap')`, 2000);
  };
  const toastWith = (text, ms = 4000) => waitFor(`[...document.querySelectorAll('.notice-cap.in')].some((t) => t.textContent.includes(${JSON.stringify(text)}))`, ms);
  const escape = () => ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  // Mitte des Kopfes: .detail-info fuellt die Innenbreite des Kopfes
  const CENTER = `(() => { const r = document.querySelector('.detail .detail-info').getBoundingClientRect(); return r.left + r.width / 2; })()`;
  const centerOf = (sel) => ctx.run(`(() => { const e = document.querySelector(${JSON.stringify(sel)}); if (!e) return null; const kids = [...e.children].filter((k) => !k.hidden && k.getClientRects().length); const box = (kids.length && e.matches('.detail-meta, .detail-actions')) ? { l: Math.min(...kids.map((k) => k.getBoundingClientRect().left)), r: Math.max(...kids.map((k) => k.getBoundingClientRect().right)) } : { l: e.getBoundingClientRect().left, r: e.getBoundingClientRect().right }; return (box.l + box.r) / 2; })()`);
  const near = (a, b, tol) => typeof a === 'number' && typeof b === 'number' && Math.abs(a - b) <= tol;
  // Das offene Menue und sein Knopf "…": auf welcher Seite es steht, wie weit weg, und aus welcher Ecke es waechst
  const menuSide = () => ctx.run(`(() => { const m = [...document.querySelectorAll('.menu:not(.closing)')].at(-1); if (!m) return null; const r = m.getBoundingClientRect(); const b = document.querySelector('.detail [data-action="more"]').getBoundingClientRect(); const above = r.bottom <= b.top + 1; const [x, y] = getComputedStyle(m).transformOrigin.split(' ').map(parseFloat); return { above, gap: Math.round(above ? b.top - r.bottom : r.top - b.bottom), from: (y > 1 ? 'unten' : 'oben') + ' ' + (x > 1 ? 'rechts' : 'links') }; })()`);

  // Angabenzeile: Genres, einzeilig, und ob noch ein Genre gepasst haette (dann haette die Zeile es nennen muessen)
  const metaFit = (all) =>
    ctx.run(`(() => {
      const m = document.querySelector('.detail .detail-meta');
      if (!m) return null;
      const kids = [...m.children];
      const genres = kids.filter((k) => k.classList.contains('genre')).map((k) => k.textContent);
      // eine Zeile: alle Teile auf derselben Mittellinie (die Freigabe im Kaestchen ist hoeher als der Text) und nichts abgeschnitten
      const mids = kids.map((k) => { const r = k.getBoundingClientRect(); return (r.top + r.bottom) / 2; });
      const oneLine = mids.every((y) => Math.abs(y - mids[0]) <= 2) && m.scrollWidth <= m.clientWidth + 1;
      const all = ${JSON.stringify(all)};
      let roomForMore = false;
      if (genres.length < Math.min(3, all.length) && oneLine) {
        const g = document.createElement('span'); g.className = 'genre'; g.textContent = all[genres.length];
        const s = document.createElement('span'); s.className = 'sep'; s.textContent = '·';
        m.prepend(g, s);
        roomForMore = m.scrollWidth <= m.clientWidth + 1;
        g.remove(); s.remove();
      }
      return { genres, cls: m.className, oneLine, roomForMore, room: m.clientWidth, used: m.scrollWidth, firstIsGenre: !!kids[0]?.classList.contains('genre'), text: kids.filter((k) => !k.classList.contains('sep')).map((k) => k.textContent.trim()).join(' | ') };
    })()`);

  // "…": Eintraege des obersten Menues ('|' = Trennlinie, '#' = Ueberschrift)
  const menuLabels = () => ctx.run(`(() => { const m = [...document.querySelectorAll('.menu:not(.closing)')].at(-1); if (!m) return []; return [...m.children].map((c) => c.classList.contains('menu-sep') ? '|' : c.classList.contains('menu-head') ? '#' + c.textContent : c.querySelector('.lbl')?.textContent ?? '?'); })()`);
  const menuItem = (label, what) => ctx.run(`(() => { const m = [...document.querySelectorAll('.menu:not(.closing)')].at(-1); const b = m && [...m.querySelectorAll('.menu-item')].find((x) => x.querySelector('.lbl')?.textContent === ${JSON.stringify(label)}); if (!b) return null; return ${what}; })()`);
  const pick = async (label) => {
    const ok = await menuItem(label, '(b.click(), true)');
    await ctx.wait(450);
    return !!ok;
  };
  const openMore = async () => {
    await ctx.run(`document.querySelector('.detail [data-action="more"]').click()`);
    await waitFor(`!!document.querySelector('.menu:not(.closing) .menu-item')`, 2000);
    await ctx.wait(250);
  };

  // ---------- 1. Film mit Logo, angefangen ----------
  await openItem(aurora.Id);
  check('Logo geladen', await waitFor(`(() => { const i = document.querySelector('.detail .detail-info > .detail-logo'); return !!i && i.complete && i.naturalWidth > 0; })()`, 5000));
  const c0 = await ctx.run(CENTER);
  check('Logo mittig im Kopf', near(await centerOf('.detail .detail-info > .detail-logo'), c0, 2), `${await centerOf('.detail .detail-info > .detail-logo')} / ${c0}`);
  const m0 = await metaFit(['Science Fiction', 'Thriller']);
  check('Angabenzeile: vorn die Genres, einzeilig', m0?.firstIsGenre && m0.oneLine && JSON.stringify(m0.genres) === JSON.stringify(['Science Fiction', 'Thriller']), JSON.stringify(m0));
  check('Angabenzeile mittig', near(await centerOf('.detail .detail-meta'), c0, 2), `${await centerOf('.detail .detail-meta')} / ${c0}`);
  check('...und sie schneidet den Schatten ihres Textes nicht ab (sonst steht sie vor hellen Bildern in einem dunklen Kasten)', await ctx.run(`getComputedStyle(document.querySelector('.detail .detail-meta')).overflow === 'visible'`));
  const tags0 = await ctx.run(`[...document.querySelectorAll('.detail .detail-tags .tag')].filter((t) => t.style.visibility !== 'hidden' && !t.hidden).map((t) => t.textContent.trim())`);
  check('Tags: die Wiedergabe vorn, dann Bild und Ton (alle sichtbar, Platz ist genug), keine Marke "Gesehen"', /^(Direct Play|Direct Stream|Transcoding)$/.test(tags0[0] ?? '') && JSON.stringify(tags0.slice(1)) === JSON.stringify(['4K', 'Dolby Vision', 'Dolby Atmos']), JSON.stringify(tags0));
  check('...und mittig', near(await centerOf('.detail .detail-tags > .tags'), c0, 2), `${await centerOf('.detail .detail-tags > .tags')} / ${c0}`);
  const row0 = await ctx.run(`[...document.querySelectorAll('.detail .detail-actions > *')].filter((b) => !b.hidden).map((b) => b.dataset.action)`);
  check('Knoepfe: Abspielen, Gesehen, "…"', JSON.stringify(row0) === JSON.stringify(['play', 'played', 'more']), JSON.stringify(row0));
  check('Knoepfe mittig', near(await centerOf('.detail .detail-actions'), c0, 2), `${await centerOf('.detail .detail-actions')} / ${c0}`);
  const play0 = await ctx.run(`(() => { const b = document.querySelector('.detail .detail-play'); const bar = b.querySelector('.play-bar > i'); return { aria: b.getAttribute('aria-label') ?? '', bar: bar ? parseFloat(bar.style.width) : null, wide: bar?.parentElement.getBoundingClientRect().width, time: b.querySelector('.play-time')?.textContent ?? '', text: b.textContent.trim(), ep: !!b.querySelector('.play-ep') }; })()`);
  check('Abspielen: "Fortsetzen ab …", Balken (56 px breit) beim Stand (37 %), Restzeit', play0.aria.startsWith('Fortsetzen ab ') && near(play0.bar, 37, 1.5) && near(play0.wide, 56, 0.6) && !!play0.time && play0.aria.endsWith(`, noch ${play0.time}`), JSON.stringify(play0));
  check('...beim Film ohne Folge nur Balken und Restzeit im Knopf (kein "null")', play0.text === play0.time && !play0.ep, JSON.stringify(play0));
  await ctx.capture(path.join(out, 'DH-01-film-kopf.png'));
  await openMore();
  const auroraMenu = await menuLabels();
  check('"…" eines angefangenen Films: oben Von vorn und Trailer', JSON.stringify(auroraMenu.slice(0, 3)) === JSON.stringify(['Von vorn', 'Trailer', '|']), JSON.stringify(auroraMenu));
  check('...Von vorn mit eigenem Pfeil, nicht dem Symbol von "Neu laden"', (await menuItem('Von vorn', 'b.querySelector(".check svg")?.innerHTML')) !== (await menuItem('Neu laden', 'b.querySelector(".check svg")?.innerHTML')));
  await ctx.capture(path.join(out, 'DH-01b-menue-angefangen.png'));
  await escape();
  await ctx.wait(300);

  // Laeuft der Trailer, liegt hinter dem Kopf ein Schatten. An der Unterkante des Bildes muss er ausgelaufen sein: darunter steht die Seite in ihrer vollen Farbe, und ein
  // Rest gaebe dort eine waagerechte Kante. Gemessen mit einer hellen Seitenfarbe (in AMOLED ist die Seite dort schwarz), dazu die Gegenprobe ohne Auslauf
  await ctx.run(`(document.documentElement.style.setProperty('--page', 'rgb(90 90 90)'), document.querySelector('.detail-bd').classList.add('has-trailer'))`);
  await ctx.wait(1300); // der Schatten blendet in 900 ms ein
  const bottomEdge = async () => {
    const edge = await ctx.run(`({ y: document.querySelector('.detail-bd').getBoundingClientRect().bottom, w: innerWidth })`);
    const shot = await ctx.win.webContents.capturePage();
    const { width } = shot.getSize();
    const px = shot.toBitmap();
    // Helligkeit einer Bildzeile, gemittelt ueber die Mitte neben der Handlung (dort steht kein Text)
    const light = (y) => {
      let sum = 0;
      let n = 0;
      for (let x = Math.round(width * 0.5); x < width * 0.62; x++, n++) sum += px[(y * width + x) * 4 + 1];
      return sum / n;
    };
    const rows = Array.from({ length: 25 }, (_, i) => light(Math.round((edge.y * width) / edge.w) - 12 + i));
    return { step: +Math.max(...rows.slice(1).map((v, i) => Math.abs(v - rows[i]))).toFixed(2), page: +rows.at(-1).toFixed(1) };
  };
  const soft = await bottomEdge();
  await ctx.capture(path.join(out, 'DH-01c-schatten.png'));
  const off = await ctx.win.webContents.insertCSS('.detail-bd::after { mask-image: none !important; }');
  await ctx.wait(100);
  const hard = await bottomEdge();
  await ctx.win.webContents.removeInsertedCSS(off);
  await ctx.run(`document.documentElement.style.removeProperty('--page')`);
  check('Laufender Trailer: der Schatten hinter dem Kopf ist an der Unterkante des Bildes ausgelaufen (keine waagerechte Kante)', near(soft.page, 90, 1) && soft.step < 2 && hard.step > 5, `groesster Sprung ${soft.step}, ohne Auslauf ${hard.step}, Seite ${soft.page}`);

  // ---------- 2. Film ohne Logo: Angabenzeile, Gesehen ----------
  await openItem(paper.Id);
  const c1 = await ctx.run(CENTER);
  check('Titel als Schrift, mittig', (await ctx.run(`document.querySelector('.detail .detail-info > .detail-title')?.textContent`)) === 'Paper Moons' && near(await centerOf('.detail .detail-info > .detail-title'), c1, 2));
  const wide = await metaFit(GENRES);
  check('Breites Fenster: einzeilig, hoechstens drei Genres, keins mehr haette gepasst', wide?.oneLine && wide.genres.length <= 3 && !wide.roomForMore && wide.genres.every((g, i) => g === GENRES[i]), JSON.stringify(wide));
  const play1 = await ctx.run(`(() => { const b = document.querySelector('.detail .detail-play'); return { text: b.textContent.trim(), aria: b.getAttribute('aria-label') }; })()`);
  check('Abspielen ohne Stand: nur "Abspielen"', play1.text === 'Abspielen' && play1.aria === null, JSON.stringify(play1));
  const played = () => ctx.run(`(() => { const b = document.querySelector('.detail .played-btn'); const l = b.querySelector('.played-label'); return { on: b.classList.contains('on'), pressed: b.getAttribute('aria-pressed'), aria: b.getAttribute('aria-label'), w: Math.round(b.getBoundingClientRect().width), label: +getComputedStyle(l).opacity, labelW: Math.round(l.getBoundingClientRect().width) }; })()`);
  const p0 = await played();
  check('Gesehen: aus ist der Knopf rund (Beschriftung unsichtbar), "Als gesehen markieren"', !p0.on && p0.pressed === null && p0.aria === 'Als gesehen markieren' && p0.label === 0 && p0.labelW === 0, JSON.stringify(p0));
  // Klick und danach Bild fuer Bild die Breite des Knopfes
  const clickPlayed = (times = 1) =>
    ctx.run(`new Promise((resolve) => {
      const b = document.querySelector('.detail .played-btn');
      const w0 = b.getBoundingClientRect().width;
      for (let i = 0; i < ${times}; i++) b.click();
      const at0 = b.classList.contains('on');
      const w = [];
      const t0 = performance.now();
      (function tick() { w.push(Math.round(b.getBoundingClientRect().width * 10) / 10); if (performance.now() - t0 < 650) requestAnimationFrame(tick); else resolve({ w0, at0, w }); })();
    })`);
  const waitServer = async (want, ms = 4000) => {
    const end = Date.now() + ms;
    while (Date.now() < end && state.played.has(paper.Id) !== want) await ctx.wait(60);
    return state.played.has(paper.Id) === want;
  };
  const s1 = await clickPlayed();
  const end1 = s1.w.at(-1);
  const between = new Set(s1.w.filter((x) => x > s1.w0 + 1 && x < end1 - 1));
  const monotone = s1.w.every((x, i) => !i || x >= s1.w[i - 1] - 0.5);
  check('Klick: sofort an (ohne auf den Server zu warten)', s1.at0);
  check('...der Knopf faehrt zur Kapsel aus: breiter, mit Zwischenbildern, ohne Ruckeln zurueck', end1 > s1.w0 + 40 && between.size >= 3 && monotone, `${s1.w0} -> ${end1}, ${between.size} Zwischenbilder, ${monotone ? 'stetig' : 'springt'}`);
  check('...beim Server gesetzt', await waitServer(true));
  const p1 = await played();
  check('...Beschriftung "Gesehen" sichtbar; fuer Bildschirmleser nur die Aktion "Als ungesehen markieren", nicht zusaetzlich "gedrueckt"', p1.on && p1.pressed === null && p1.aria === 'Als ungesehen markieren' && p1.label === 1 && (await ctx.run(`document.querySelector('.detail .played-label').textContent`)) === 'Gesehen', JSON.stringify(p1));
  check('...die Knoepfe bleiben mittig', near(await centerOf('.detail .detail-actions'), c1, 2));
  await ctx.capture(path.join(out, 'DH-02-gesehen.png'));
  await clickPlayed();
  check('Zweiter Klick: wieder aus, beim Server zurueckgenommen', (await waitServer(false)) && !(await played()).on);
  await ctx.wait(400);
  // Doppelklick: der zweite Klick waehrend des Speicherns zaehlt nicht
  const s2 = await clickPlayed(2);
  check('Zwei Klicks hintereinander: einer zaehlt (an, beim Server gesetzt)', s2.at0 && (await waitServer(true)) && (await played()).on);
  await ctx.wait(300);
  await clickPlayed();
  await waitServer(false);
  await ctx.wait(400);
  // Der Server nimmt es nicht an
  await clearToasts();
  state.faults.played = { how: '500', left: 1 };
  const s3 = await clickPlayed();
  check('Fehler des Servers: erst sofort an ...', s3.at0);
  check('...dann der Hinweis "„Gesehen“ wurde nicht gespeichert …"', await toastWith('wurde nicht gespeichert'));
  check('...und wieder aus, beim Server unveraendert', (await waitFor(`!document.querySelector('.detail .played-btn').classList.contains('on') && document.querySelector('.detail .played-btn').getAttribute('aria-label') === 'Als gesehen markieren'`, 2000)) && !state.played.has(paper.Id));
  delete state.faults.played;
  await ctx.wait(500);

  // ---------- 3. "…" ----------
  const opening = await ctx.run(`(async () => {
    const frame = () => new Promise((r) => requestAnimationFrame(r));
    document.querySelector('.detail [data-action="more"]').click();
    await frame();
    await frame();
    const move = [...document.querySelectorAll('.menu:not(.closing)')].at(-1)?.getAnimations().find((a) => a.transitionProperty === 'transform');
    if (!move) return null;
    const from = new DOMMatrix(move.effect.getKeyframes()[0].transform); // der Weg steht dort in Geraetepixeln
    return { scale: from.a, y: from.f / devicePixelRatio };
  })()`);
  check('"…" geht auf: das Menue bewegt sich vom Knopf her an seinen Platz', near(opening?.scale, 0.98, 0.002) && opening.y > 1, JSON.stringify(opening));
  await ctx.wait(400);
  const menu = await menuLabels();
  check('"…": Trailer | Ton, Untertitel | Favorit, Problem melden | Neu laden, Metadaten', JSON.stringify(menu) === JSON.stringify(['Trailer', '|', 'Ton', 'Untertitel', '|', 'Zu Favoriten', 'Problem melden', '|', 'Neu laden', 'Metadaten']), JSON.stringify(menu));
  const icons = await ctx.run(`(() => { const m = [...document.querySelectorAll('.menu:not(.closing)')].at(-1); return Object.fromEntries([...m.querySelectorAll('.menu-item')].map((b) => [b.querySelector('.lbl').textContent, { ico: !!b.querySelector('.check.sym svg'), next: !!b.querySelector('.next'), sub: b.querySelector('.sub')?.textContent ?? '' }])); })()`);
  check('...jeder Eintrag mit Symbol (kein leerer Auswahlkreis)', Object.values(icons).every((x) => x.ico), JSON.stringify(icons));
  check('...Ton und Untertitel fuehren weiter und nennen die gewaehlte Spur', icons.Ton?.next && icons.Untertitel?.next && icons.Ton.sub.length > 0 && icons.Untertitel.sub.length > 0, `${icons.Ton?.sub} / ${icons.Untertitel?.sub}`);
  // Die Pfeile der Untermenues stehen am rechten Rand auf einer Linie, auch bei kurzem Text ("Untertitel" neben der langen Tonspur)
  const arrows = await ctx.run(`(() => { const m = [...document.querySelectorAll('.menu:not(.closing)')].at(-1); return [...m.querySelectorAll('.menu-item')].filter((b) => b.querySelector('.next')).map((b) => Math.round(b.getBoundingClientRect().right - b.querySelector('.next').getBoundingClientRect().right)); })()`);
  check('...ihre Pfeile stehen am rechten Rand auf einer Linie', arrows.length >= 2 && arrows.every((d) => d === arrows[0] && d <= 20), JSON.stringify(arrows));
  const menuPos = await ctx.run(`(() => { const m = [...document.querySelectorAll('.menu:not(.closing)')].at(-1).getBoundingClientRect(); const b = document.querySelector('.detail [data-action="more"]').getBoundingClientRect(); return { mr: Math.round(m.right), br: Math.round(b.right), mt: Math.round(m.top), mb: Math.round(m.bottom), bt: Math.round(b.top), bb: Math.round(b.bottom), vh: innerHeight }; })()`);
  check('...das Menue haengt rechts buendig am Knopf, darunter oder (ohne Platz) darueber, ganz im Fenster', Math.abs(menuPos.mr - menuPos.br) <= 2 && (menuPos.mt >= menuPos.bb - 1 || menuPos.mb <= menuPos.bt + 1) && menuPos.mt >= 0 && menuPos.mb <= menuPos.vh, JSON.stringify(menuPos));
  await ctx.capture(path.join(out, 'DH-03-menue.png'));
  const mainSide = await menuSide();
  check('...hier ohne Platz darunter also darueber, und es waechst aus der Ecke an seinem Knopf', mainSide?.above && mainSide.from === 'unten rechts', JSON.stringify(mainSide));
  await pick('Ton');
  const audio = await menuLabels();
  check('Untermenue Ton: vorn Zurueck, dann die Ueberschrift, dann die Spuren', audio[0] === 'Zurück' && audio[1] === '#Ton' && audio.length > 2, JSON.stringify(audio));
  await ctx.capture(path.join(out, 'DH-04-untermenue.png'));
  const subSide = await menuSide();
  check('...es bleibt am selben Rand des Knopfes (auch wenn es darunter Platz haette)', JSON.stringify(subSide) === JSON.stringify(mainSide), JSON.stringify(subSide));
  await pick('Zurück');
  check('Zurueck fuehrt ins Hauptmenue, an derselben Stelle', (await menuLabels())[0] === 'Trailer' && JSON.stringify(await menuSide()) === JSON.stringify(mainSide), `${JSON.stringify(await menuLabels())} ${JSON.stringify(await menuSide())}`);
  await escape();
  await ctx.wait(400);
  check('Escape schliesst das Menue', !(await ctx.run(`!!document.querySelector('.menu:not(.closing)')`)));

  // Favorit ueber das Menue, mit Hinweis
  await clearToasts();
  await openMore();
  await pick('Zu Favoriten');
  check('Favorit: Hinweis "Zu Favoriten hinzugefügt", beim Server gesetzt', (await toastWith('Zu Favoriten hinzugefügt')) && state.fav.has(paper.Id));
  await openMore();
  check('...im Menue steht danach "Favorit entfernen"', (await menuLabels()).includes('Favorit entfernen'), JSON.stringify(await menuLabels()));
  await clearToasts();
  await pick('Favorit entfernen');
  check('...entfernt mit Hinweis "Aus Favoriten entfernt"', (await toastWith('Aus Favoriten entfernt')) && !state.fav.has(paper.Id));
  await clearToasts();
  state.faults.favorites = { how: '500', left: 1 };
  await openMore();
  await pick('Zu Favoriten');
  check('Fehler des Servers: Hinweis "Der Favorit wurde nicht gespeichert …"', await toastWith('Der Favorit wurde nicht gespeichert'));
  await openMore();
  check('...im Menue wieder "Zu Favoriten", beim Server unveraendert', (await menuLabels()).includes('Zu Favoriten') && !state.fav.has(paper.Id), JSON.stringify(await menuLabels()));
  await escape();
  delete state.faults.favorites;
  await ctx.wait(400);

  // ---------- 4. Unter dem Kopf: Slogan, Empfohlen, Informationen ----------
  const ov = await ctx.run(`(() => { const t = document.querySelector('.detail .detail-overview .tagline'); const o = document.querySelector('.detail .detail-overview .overview'); return { tagline: t?.textContent ?? '', above: !!t && !!o && t.getBoundingClientRect().bottom <= o.getBoundingClientRect().top + 1 }; })()`);
  check('Slogan ueber der Handlung', ov.tagline === 'Some stories never end. Paper Moons.' && ov.above, JSON.stringify(ov));
  check('Empfohlen (Seerr) erscheint', await waitFor(`[...document.querySelectorAll('.detail .detail-related .row-head h2')].some((h) => h.textContent === 'Empfohlen')`, 8000));
  await waitFor(`[...document.querySelectorAll('.detail .detail-related .row-head h2')].some((h) => h.textContent === 'Ähnliche Titel')`, 4000);
  const order = await ctx.run(`[...document.querySelectorAll('.detail .detail-body h2')].map((h) => h.textContent)`);
  const iRec = order.indexOf('Empfohlen');
  const iSim = order.indexOf('Ähnliche Titel');
  const iInfo = order.indexOf('Informationen');
  check('Reihenfolge: Empfohlen, Aehnliche Titel, Informationen', iRec >= 0 && iSim > iRec && iInfo > iSim, JSON.stringify(order));
  const recCards = await ctx.run(`(() => { const sec = [...document.querySelectorAll('.detail .detail-related .row')].find((r) => r.querySelector('.row-head h2')?.textContent === 'Empfohlen'); return [...sec.querySelectorAll('.req-card .l1')].map((l) => l.textContent); })()`);
  check('Empfohlen: die Titel von Seerr', recCards.includes('Trend Film Eins') && recCards.length === 2, JSON.stringify(recCards));
  const links = await ctx.run(`[...document.querySelectorAll('.detail .detail-information .info-links a.tag-link')].map((a) => ({ site: a.dataset.site, href: a.getAttribute('href'), aria: a.getAttribute('aria-label'), text: a.textContent.trim() }))`);
  check(
    'Informationen: Links zu IMDb und TMDB (Adresse und Name fuer den Bildschirmleser)',
    JSON.stringify(links) ===
      JSON.stringify([
        { site: 'imdb', href: 'https://www.imdb.com/title/tt0004242/', aria: 'IMDb – imdb.com', text: 'IMDb' },
        { site: 'tmdb', href: 'https://www.themoviedb.org/movie/4242', aria: 'TMDB – themoviedb.org', text: 'TMDB' }
      ]),
    JSON.stringify(links)
  );
  await ctx.run(`document.querySelector('.detail .detail-information')?.scrollIntoView({ block: 'end' })`);
  await ctx.wait(700);
  await ctx.capture(path.join(out, 'DH-05-empfohlen-infos.png'));
  const openCard = (title) => ctx.run(`(() => { const c = [...document.querySelectorAll('.detail .detail-related .req-card')].find((x) => x.querySelector('.l1')?.textContent === ${JSON.stringify(title)}); c?.querySelector('.thumb')?.click(); return !!c; })()`);
  await openCard('Trend Film Eins');
  check('Karte eines Titels, den die Mediathek nicht hat: seine Seite bei Seerr', await waitFor(`location.hash === '#/seerr/movie/7001'`, 5000), await ctx.run('location.hash'));
  await openItem(paper.Id);
  await waitFor(`[...document.querySelectorAll('.detail .detail-related .req-card .l1')].some((l) => l.textContent === 'Trend Film Eins')`, 8000);
  const libCard = await ctx.run(`[...document.querySelectorAll('.detail .detail-related .req-card .l1')].map((l) => l.textContent).find((x) => x !== 'Trend Film Eins')`);
  await openCard(libCard);
  check('Karte eines Titels der Mediathek (TMDB 1399): seine Detailseite dort', await waitFor(`location.hash === '#/item/${starfall.Id}'`, 6000), await ctx.run('location.hash'));

  // ---------- 5. Schmales Fenster ----------
  await openItem(paper.Id);
  ctx.win.setContentSize(920, 860);
  await ctx.wait(900);
  const narrow = await metaFit(GENRES);
  check('Schmales Fenster: weniger Genres als breit, einzeilig (oder ohne Genres umgebrochen)', narrow && narrow.genres.length < wide.genres.length && !narrow.roomForMore && (narrow.oneLine || (narrow.genres.length === 0 && /wrap/.test(narrow.cls))), `${wide.genres.length} -> ${JSON.stringify(narrow)}`);
  const rowN = await ctx.run(`(() => { const info = document.querySelector('.detail .detail-info').getBoundingClientRect(); const bs = [...document.querySelectorAll('.detail .detail-actions > *')].filter((b) => !b.hidden).map((b) => b.getBoundingClientRect()); const mids = bs.map((r) => (r.top + r.bottom) / 2); return { oneRow: mids.every((y) => Math.abs(y - mids[0]) <= 1), inside: bs.every((r) => r.left >= info.left - 1 && r.right <= info.right + 1) }; })()`);
  check('...die Knoepfe stehen in einer Reihe im Kopf', rowN.oneRow && rowN.inside, JSON.stringify(rowN));
  check('...weiter mittig', near(await centerOf('.detail .detail-actions'), await ctx.run(CENTER), 2) && near(await centerOf('.detail .detail-meta'), await ctx.run(CENTER), 2));
  await ctx.capture(path.join(out, 'DH-06-schmal.png'));
  ctx.win.setContentSize(1440, 900);
  await ctx.wait(700);
  const back = await metaFit(GENRES);
  check('Wieder breit: die Genres kommen zurueck', back && back.genres.length === wide.genres.length && back.oneLine, JSON.stringify(back));

  // ---------- 6. Folge: Logo der Serie, ihr Name vorn in der Angabenzeile ----------
  await openItem(ep.Id);
  check('Folge: oben das Logo der Serie (geladen)', await waitFor(`(() => { const i = document.querySelector('.detail .detail-info > .detail-series-link:first-child img.detail-series-logo'); return !!i && i.complete && i.naturalWidth > 0; })()`, 5000));
  const epHead = await ctx.run(`(() => { const a = document.querySelector('.detail .detail-series-link'); const m = document.querySelector('.detail .detail-meta'); return { href: a?.getAttribute('href'), aria: a?.getAttribute('aria-label'), title: document.querySelector('.detail .detail-title.episode')?.textContent ?? '', lead: m.firstElementChild?.matches('a.meta-series') ? m.firstElementChild.textContent : '', genres: m.querySelectorAll('.genre').length, tagline: !!document.querySelector('.detail .detail-overview .tagline') }; })()`);
  check('...als Weg zur Serie ("Zur Serie Starfall Station")', epHead.href === `#/item/${starfall.Id}` && epHead.aria === 'Zur Serie Starfall Station', JSON.stringify(epHead));
  const epScroll = await ctx.run(`({ y: document.querySelector('#view').scrollTop, current: !!document.querySelector('.detail .episodes .ep.current') })`);
  check('...die Seite beginnt oben beim Kopf (springt nicht zur Folge in der Liste), die Folge ist dort hervorgehoben', epScroll.y === 0 && epScroll.current, JSON.stringify(epScroll));
  check('...darunter der Titel der Folge, vorn in der Angabenzeile der Name der Serie, keine Genres, kein Slogan', epHead.title === ep.Name && epHead.lead === 'Starfall Station' && epHead.genres === 0 && !epHead.tagline, JSON.stringify(epHead));
  check('...Logo der Serie und Titel mittig', near(await centerOf('.detail .detail-series-link'), await ctx.run(CENTER), 2) && near(await centerOf('.detail .detail-title.episode'), await ctx.run(CENTER), 2));
  await ctx.capture(path.join(out, 'DH-07-folge.png'));
  await ctx.run(`document.querySelector('.detail .detail-series-link').click()`);
  check('Klick aufs Logo: die Seite der Serie, mit ihrem Logo', (await waitFor(`location.hash === '#/item/${starfall.Id}'`, 4000)) && (await waitFor(`!!document.querySelector('.detail .detail-info > .detail-logo')`, 6000)), await ctx.run('location.hash'));

  // ---------- 7. Rueckkehr auf die Seite der Serie, deren Stand sich inzwischen geaendert hat ----------
  starfall.Genres = GENRES;
  starfall.GenreItems = paper.GenreItems;
  ctx.win.setContentSize(920, 860); // schmal: nicht alle Genres passen
  await openItem(starfall.Id);
  await ctx.run(`document.querySelector('.detail .season-tabs .tab:not(.on)').click()`);
  await ctx.wait(300);
  await waitFor(`!!document.querySelector('.detail .episodes:not(.swapping) .ep')`, 5000);
  await ctx.run(`document.querySelector('#view').scrollTo({ top: 360, behavior: 'instant' })`);
  await ctx.wait(400);
  const place = () => ctx.run(`({ hash: location.hash, season: document.querySelector('.detail .season-tabs .tab.on')?.textContent ?? '', top: Math.round(document.querySelector('#view').scrollTop) })`);
  const [leftAt, leftMeta] = [await place(), await metaFit(GENRES)];
  await ctx.run(`document.querySelector('.detail .episodes .ep .ep-title').click()`);
  await waitFor(`!!document.querySelector('.detail .detail-title.episode')`, 6000);
  const seen = state.played.size;
  await ctx.run(`document.querySelector('.detail .played-btn').click()`);
  for (let i = 0; i < 50 && state.played.size === seen; i++) await ctx.wait(80);
  await ctx.wait(900); // die Seite der Serie zeichnet sich neu, waehrend sie nicht im Bild ist
  await ctx.run('history.back()');
  await waitFor(`!!document.querySelector('.detail .season-tabs')`, 5000);
  await ctx.wait(500);
  const [backAt, backMeta] = [await place(), await metaFit(GENRES)];
  check('Zurueck auf der Serie: dieselbe Staffel an derselben Stelle', leftAt.top === 360 && /\?season=/.test(leftAt.hash) && JSON.stringify(backAt) === JSON.stringify(leftAt), JSON.stringify({ leftAt, backAt }));
  check('...die Angabenzeile ist wieder eingepasst: einzeilig, so viele Genres wie vorher', state.played.size !== seen && leftMeta?.genres.length < 3 && backMeta?.oneLine && JSON.stringify(backMeta.genres) === JSON.stringify(leftMeta.genres), JSON.stringify({ leftMeta, backMeta }));
  await ctx.capture(path.join(out, 'DH-08-zurueck.png'));

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
