// Banner der Startseite wie die Apple-App seit Build 100–112 (P2 von Plan-Apple-B114, 1.2.46), mit dem Mock-Server auf Port 8972:
//  - ohne "Neu in ...", Beschreibung, Tags und "Details"; "Abspielen" als Glas-Kapsel, daneben das Herz (Filme und Serien)
//  - ein Klick auf das Banner oeffnet die Seite des Titels; Logo und Angaben lassen ihn durch, die Knoepfe nehmen ihren eigenen
//  - Herz: sofort gefuellt, beim Server gesetzt, die Reihe "Favoriten" folgt; scheitert der Server, kommt der alte Stand mit Hinweis zurueck
//  - Punkte rechts in der Reihe der Knoepfe; Hoehe 80 % + 104 px (hoechstens 1144), darunter bleibt die Ueberschrift der ersten Reihe zu sehen
//  - Serien: "Abspielen"/"Fortsetzen" aus den Reihen, keine eigene Abfrage je Folie beim Server
//  - neue Staffel oder Folge in "Neueste": die Serie steht da, mit einer Abfrage fuer alle (1.2.122); scheitert sie, bleibt die Serie von vorhin, und beim
//    ersten Laden kommt sie nach (1.2.129)
//  - ganz hinausgescrollt ruht das Banner (kein Wechsel, kein Zoom), zurueck im Bild laeuft es weiter
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/home-banner.js
const path = require('node:path');
const { server, state } = require('../mock-server');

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
  // Abfragen der naechsten Folge einer bestimmten Serie (bis 1.2.45 stellte jede Serien-Folie ihre eigene)
  let seriesNextUp = 0;
  server.on('request', (req) => {
    if (/^\/Shows\/NextUp\?.*seriesId=/i.test(req.url)) seriesNextUp++;
  });
  const PORT = 8972;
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
  const input = (ev) => ctx.win.webContents.sendInputEvent(ev);
  /** Echter Klick (Maus) an der Stelle p. */
  const click = async (p) => {
    input({ type: 'mouseMove', x: p.x, y: p.y });
    await ctx.wait(60);
    input({ type: 'mouseDown', x: p.x, y: p.y, button: 'left', clickCount: 1 });
    input({ type: 'mouseUp', x: p.x, y: p.y, button: 'left', clickCount: 1 });
  };
  const center = (sel) => ctx.run(`(() => { const e = document.querySelector(${JSON.stringify(sel)}); if (!e) return null; const r = e.getBoundingClientRect(); return { x: Math.round(r.left + r.width / 2), y: Math.round(r.top + r.height / 2) }; })()`);
  const mouseAway = () => input({ type: 'mouseMove', x: 6, y: 896 }); // unter dem Banner (Reihen), damit es nicht als "Zeiger darueber" anhaelt
  const activeIndex = () => ctx.run(`[...document.querySelectorAll('.home .hero-slide')].findIndex((s) => s.classList.contains('active'))`);
  const activeId = () => ctx.run(`(document.querySelector('.home .hero-slide.active .hero-link')?.getAttribute('href') ?? '').match(/[0-9a-f]{32}/)?.[0] ?? null`);
  const home = () => go('#/home', `!!document.querySelector('.home .hero-slide.active .hero-play')`);

  await home();
  await ctx.wait(1200);
  mouseAway();
  await ctx.capture(path.join(out, 'B-01-banner.png'));

  // ---------- 1. Inhalt (Build 111/112) ----------
  const look = await ctx.run(`(() => {
    const a = document.querySelector('.home .hero-slide.active');
    const slides = [...document.querySelectorAll('.home .hero-slide')];
    return {
      gone: ['.hero-label', '.hero-overview', '.tags', '.tag', '.hero-actions a'].filter((s) => document.querySelector('.home .hero ' + s)),
      play: a.querySelector('.hero-play')?.className ?? '',
      hearts: slides.filter((s) => s.querySelector('.hero-fav')).length,
      slides: slides.length,
      kinds: slides.map((s) => s.dataset.kind),
      link: a.querySelector('.hero-link')?.getAttribute('aria-label') ?? '',
      dots: document.querySelector('.hero-dots')?.getAttribute('aria-label') ?? '',
      dot: document.querySelector('.hero-dots .dot')?.getAttribute('aria-label') ?? '',
    };
  })()`);
  check('Kein "Neu in ...", keine Beschreibung, keine Tags, kein Knopf "Details" im Banner', look.gone.length === 0, JSON.stringify(look.gone));
  check('"Abspielen" ist eine Glas-Kapsel (wie am Mac), nicht der weisse Hauptknopf', /\bglass\b/.test(look.play) && !/\bprimary\b/.test(look.play), look.play);
  check('Jede Folie (Filme und Serien) hat das Herz', look.slides > 1 && look.hearts === look.slides && look.kinds.every((k) => k === 'movies' || k === 'series'), JSON.stringify(look));
  check('Bedienungshilfen: Klickflaeche "Details: <Titel>", Punkte als Gruppe "Folien des Banners", jeder Punkt "Folie n von m"', /^Details: .+/.test(look.link) && look.dots === 'Folien des Banners' && look.dot === `Folie 1 von ${look.slides}`, JSON.stringify(look));
  check('Serien: keine eigene Abfrage der naechsten Folge je Folie (sie kommt aus den Reihen)', seriesNextUp === 0, String(seriesNextUp));

  // ---------- 2. Maße ----------
  // Solange "Seerr verbinden" steht, weichen die Punkte in niedrigen Fenstern der Karte (messages.js); hier geht es um den Normalfall
  await ctx.run(`document.querySelector('.seerr-tip-close')?.click()`);
  await waitFor(`!document.querySelector('.seerr-tip')`, 2000);
  await ctx.wait(400);
  const g = await ctx.run(`(() => {
    const r = (s) => document.querySelector(s).getBoundingClientRect();
    const hero = r('.home .hero'), play = r('.home .hero-slide.active .hero-play'), fav = r('.home .hero-slide.active .hero-fav'), dots = r('.home .hero-dots');
    const content = r('.home .hero-slide.active .hero-content'), head = r('.home .rows .row .row-head h2');
    return { vh: innerHeight, h: hero.height, right: hero.right, pad: content.left - hero.left, play: [play.top, play.height], fav: [fav.top, fav.height, fav.width],
      dots: [dots.top, dots.height, dots.left, dots.right], content: [content.right, content.bottom], hero: [hero.top, hero.bottom], head: head.bottom };
  })()`);
  const wantH = Math.max(520, Math.floor(Math.max(520, Math.min(0.8 * g.vh + 104, 1144, g.vh - 80)) / 4) * 4);
  check('Hoehe wie am Mac: 80 % des Fensters + 104 px, hoechstens 1144, darunter 80 px frei (in ganzen 4 px)', Math.abs(g.h - wantH) <= 1, `${Math.round(g.h)} statt ${wantH} bei ${g.vh}`);
  check('Die Ueberschrift der ersten Reihe ist zu sehen', g.head <= g.vh, `${Math.round(g.head)} von ${g.vh}`);
  const mid = (a) => a[0] + a[1] / 2;
  check('Herz rund in Knopfgroesse (Apple glassIcon 46) und mittig zu "Abspielen"', Math.abs(g.fav[1] - 46) <= 0.5 && Math.abs(g.fav[1] - g.fav[2]) <= 0.5 && Math.abs(mid(g.fav) - mid(g.play)) <= 1, JSON.stringify({ play: g.play, fav: g.fav }));
  check('Punkte rechts in der Reihe der Knoepfe (mittig zu ihnen, am rechten Rand wie der Inhalt links)', Math.abs(mid(g.dots) - mid(g.play)) <= 1.5 && Math.abs(g.dots[3] - (g.right - g.pad)) <= 1.5, JSON.stringify({ dots: g.dots, play: g.play, right: g.right, pad: g.pad }));
  check('Inhalt und Punkte ueberlappen nicht', g.content[0] <= g.dots[2], JSON.stringify({ content: g.content, dots: g.dots }));

  // ---------- 3. Klickflaeche ----------
  const hits = await ctx.run(`(() => {
    const h = document.querySelector('.home .hero').getBoundingClientRect();
    const at = (x, y) => { const e = document.elementFromPoint(x, y); return e?.closest('.hero-link, .hero-play, .hero-fav, .hero-dots')?.className.split(' ').find((c) => c.startsWith('hero-')) ?? e?.className ?? e?.tagName; };
    const a = document.querySelector('.home .hero-slide.active');
    const c = (e) => { const r = e.getBoundingClientRect(); return at(r.left + Math.min(r.width / 2, 40), r.top + r.height / 2); };
    return { image: at(h.left + h.width * 0.6, h.top + h.height * 0.4), logo: c(a.querySelector('.hero-logo') ?? a.querySelector('.hero-title')), meta: c(a.querySelector('.hero-meta')),
      play: c(a.querySelector('.hero-play')), fav: c(a.querySelector('.hero-fav')) };
  })()`);
  check('Bild, Logo und Angaben gehoeren zur Klickflaeche; "Abspielen" und Herz nehmen ihren eigenen Klick', hits.image === 'hero-link' && hits.logo === 'hero-link' && hits.meta === 'hero-link' && hits.play === 'hero-play' && hits.fav === 'hero-fav', JSON.stringify(hits));

  // ---------- 4. Herz ----------
  const id = await activeId();
  // Den Stand nennt die Beschriftung (die Aktion); "gedrueckt" dazu waere das Gegenteil: "Favorit entfernen, gedrueckt"
  const HEART = `document.querySelector('.home .hero-slide.active .hero-fav')`;
  const LABEL = { true: 'Favorit entfernen', false: 'Zu Favoriten' };
  const label = () => ctx.run(`${HEART}?.getAttribute('aria-label')`);
  const was = state.fav.has(id);
  check('Herz zeigt den Stand des Servers: die Aktion, ohne "gedrueckt"', (await label()) === LABEL[was] && (await ctx.run(`${HEART}.getAttribute('aria-pressed')`)) === null, `${await label()} / ${was}`);
  const hash0 = await ctx.run('location.hash');
  await click(await center('.home .hero-slide.active .hero-fav'));
  await ctx.wait(80);
  check('Klick aufs Herz: sofort umgeschaltet', (await label()) === LABEL[!was], await label());
  const saved = await (async () => { const end = Date.now() + 4000; while (Date.now() < end && state.fav.has(id) === was) await ctx.wait(60); return state.fav.has(id) === !was; })();
  check('...beim Server gesetzt', saved);
  check('...und die Reihe "Favoriten" folgt (ohne die Seite neu aufzubauen)', await waitFor(`${!was} === !!document.querySelector('.home .rows [data-row="favorites"] .card[data-item-id="${id}"]')`, 6000));
  check('...ohne die Seite des Titels zu oeffnen', (await ctx.run('location.hash')) === hash0, await ctx.run('location.hash'));
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'B-02-herz.png'));
  await click(await center('.home .hero-slide.active .hero-fav'));
  const back = await (async () => { const end = Date.now() + 4000; while (Date.now() < end && state.fav.has(id) !== was) await ctx.wait(60); return state.fav.has(id) === was; })();
  check('Zweiter Klick: wieder wie vorher, beim Server und am Knopf', back && (await waitFor(`${HEART}?.getAttribute('aria-label') === '${LABEL[was]}'`, 2000)));
  await ctx.wait(400);
  // Der Server nimmt die Aenderung nicht an: der alte Stand kommt mit Hinweis zurueck
  state.faults.favorites = { how: '500', left: 1 };
  await click(await center('.home .hero-slide.active .hero-fav'));
  const toastShown = await waitFor(`[...document.querySelectorAll('.notice-cap.in')].some((t) => /Favorit wurde nicht gespeichert/.test(t.textContent))`, 4000);
  check('Fehler des Servers: Hinweis "Der Favorit wurde nicht gespeichert ..."', toastShown);
  check('...und das Herz zeigt wieder den alten Stand, beim Server unveraendert', (await waitFor(`${HEART}?.getAttribute('aria-label') === '${LABEL[was]}'`, 2000)) && state.fav.has(id) === was);
  delete state.faults.favorites;

  // ---------- 5. Klick auf das Banner ----------
  mouseAway();
  await ctx.wait(300);
  const target = await activeId();
  const spot = await ctx.run(`(() => { const h = document.querySelector('.home .hero').getBoundingClientRect(); return { x: Math.round(h.left + h.width * 0.6), y: Math.round(h.top + h.height * 0.4) }; })()`);
  await click(spot);
  check('Klick auf das Bild oeffnet die Seite des Titels', await waitFor(`location.hash.includes('${target}') && !!document.querySelector('.detail')`, 6000), await ctx.run('location.hash'));
  await home();
  await ctx.wait(600);

  // ---------- 6. Ruhe beim Hinausscrollen ----------
  mouseAway();
  await ctx.wait(400);
  check('Im Bild: das Banner wechselt von selbst (Zeitbalken laeuft), das Bild zoomt', await waitFor(`!!document.querySelector('.home .hero-dots .dot.run') && !document.querySelector('.home .hero.resting')`, 3000));
  await ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollTo({ top: document.querySelector('.home .hero').getBoundingClientRect().bottom + v.scrollTop + 200, behavior: 'instant' }); })()`);
  const rested = await waitFor(`!!document.querySelector('.home .hero.resting')`, 3000);
  const rest = await ctx.run(`({ run: !!document.querySelector('.home .hero-dots .dot.run'), anim: getComputedStyle(document.querySelector('.home .hero-slide.active .hero-bg img') ?? document.body).animationName })`);
  check('Ganz hinausgescrollt ruht das Banner: kein Zeitbalken, kein Zoom', rested && !rest.run && rest.anim === 'none', JSON.stringify(rest));
  const i0 = await activeIndex();
  await ctx.wait(10500);
  check('...und wechselt nicht (laenger als die 9 s bis zur naechsten Folie)', (await activeIndex()) === i0, `${i0} -> ${await activeIndex()}`);
  await ctx.run(`document.querySelector('#view').scrollTo({ top: 0, behavior: 'instant' })`);
  mouseAway();
  const awake = await waitFor(`!document.querySelector('.home .hero.resting') && !!document.querySelector('.home .hero-dots .dot.run')`, 3000);
  const anim = await ctx.run(`getComputedStyle(document.querySelector('.home .hero-slide.active .hero-bg img') ?? document.body).animationName`);
  check('Zurueck im Bild laeuft es weiter (Zeitbalken, Zoom von vorn)', awake && anim === 'kenburns', anim);

  // ---------- 7. Kleines Fenster ----------
  ctx.win.setContentSize(1024, 700);
  await ctx.wait(900);
  const s = await ctx.run(`(() => {
    const r = (q) => document.querySelector(q).getBoundingClientRect();
    const c = r('.home .hero-slide.active .hero-content'), d = r('.home .hero-dots'), p = r('.home .hero-slide.active .hero-play'), hd = r('.home .rows .row .row-head h2');
    return { vh: innerHeight, top: c.top, right: c.right, dl: d.left, dm: d.top + d.height / 2, pm: p.top + p.height / 2, head: hd.bottom, h: r('.home .hero').height };
  })()`);
  check('Kleines Fenster (1024 x 700): Inhalt unter der Kopfzeile, Punkte daneben auf einer Linie, erste Reihe zu sehen', s.top >= 100 && s.right <= s.dl && Math.abs(s.dm - s.pm) <= 1.5 && s.head <= s.vh, JSON.stringify(s));
  await ctx.capture(path.join(out, 'B-03-klein.png'));
  ctx.win.setContentSize(1440, 900);
  await ctx.wait(500);

  // ---------- 8. Neue Staffel, neue Folge ----------
  // Jellyfin 12.4 nennt in "Neueste" statt der Serie ihre neue Staffel bzw. Folge, ohne Jahr, Freigabe, Genre und Bewertung. Bis 1.2.121 stand sie so im
  // Banner: ohne Angaben, die Staffel auch ohne "Abspielen" und Herz. Dort steht jetzt die Serie: dieselben Folien, als haette der Server sie genannt
  const slidesNow = () =>
    ctx.run(`[...document.querySelectorAll('.home .hero-slide')].map((s) => ({ kind: s.dataset.kind, title: s.querySelector('.hero-link').getAttribute('aria-label'), href: s.querySelector('.hero-link').getAttribute('href'),
      meta: s.querySelector('.hero-meta').textContent, play: s.querySelector('.hero-play')?.textContent.trim() ?? null, heart: s.querySelector('.hero-fav')?.getAttribute('aria-label') ?? null }))`);
  const relogin = async () => {
    await ctx.run(`(() => { document.querySelector('.home .hero')._old = 1; document.dispatchEvent(new CustomEvent('relogin')); })()`);
    await waitFor(`(() => { const e = document.querySelector('.home .hero'); return !!e && !e._old && !!e.querySelector('.hero-slide.active .hero-play') && document.querySelectorAll('.home .rows [data-row^="latest:"] .card').length > 0; })()`, 12000);
    await ctx.wait(800);
  };
  await relogin();
  const asSeries = await slidesNow();
  const seriesReads = () => state.log.filter((l) => l.at === '/Items list' && l.ids || l.at === '/Items one').length;
  state.latestParts = true;
  const reads0 = seriesReads();
  await relogin();
  const asParts = await slidesNow();
  const newSeries = asParts.filter((x) => x.kind === 'series');
  // Der Server nennt in "Neueste" als ChildCount einer Serie die Zahl der neuen Folgen, nicht die ihrer Staffeln
  check('Die Angaben einer Serie nennen keine Staffeln', asSeries.some((x) => x.kind === 'series') && asSeries.every((x) => !/Staffel/.test(x.meta)), JSON.stringify(asSeries.map((x) => x.meta)));
  check('Neue Staffel und neue Folge: im Banner steht die Serie, mit denselben Angaben, "Abspielen" und Herz wie sonst', newSeries.length > 1 && JSON.stringify(asParts) === JSON.stringify(asSeries), JSON.stringify(newSeries.slice(0, 2)));
  check('...die angefangene Serie mit "Fortsetzen", jede mit Jahr und Bewertung', newSeries[0]?.play === 'Fortsetzen' && newSeries.every((x) => /\d{4}/.test(x.meta) && x.play && x.heart !== null), JSON.stringify(newSeries.map((x) => [x.play, x.meta])));
  check('...die Serien kommen mit einer einzigen Abfrage', seriesReads() === reads0 + 1, `${seriesReads() - reads0}`);
  mouseAway();
  for (let i = 0; i < asParts.length; i++) {
    await ctx.run(`document.querySelectorAll('.home .hero-dots .dot')[${i}].click()`);
    await ctx.wait(700);
    if (asParts[i].kind === 'series' && i < 2) await ctx.capture(path.join(out, 'B-04-serie.png'));
  }
  const dotsNow = await ctx.run(`[...document.querySelectorAll('.home .hero-dots .dot')].map((d) => [d.classList.contains('on'), d.getAttribute('aria-current')])`);
  check('Der Punkt der gezeigten Folie ist auch fuer Bildschirmleser der aktuelle, nur er', dotsNow.filter(([on]) => on).length === 1 && dotsNow.every(([on, current]) => current === String(on)), JSON.stringify(dotsNow));
  check('...und das Blaettern durch alle Folien fragt nichts nach', seriesReads() === reads0 + 1 && seriesNextUp === 0, `${seriesReads() - reads0} / ${seriesNextUp}`);
  const [season, episode] = await ctx.run(`[...document.querySelectorAll('.home .rows [data-row^="latest:"] .card')].filter((c) => !c.querySelector('.l2') || !/^\\d{4}/.test(c.querySelector('.l2').textContent)).map((c) => ({ l1: c.querySelector('.l1').textContent, l2: c.querySelector('.l2')?.textContent ?? '', href: c.getAttribute('href'), play: !!c.querySelector('.play-fab') }))`);
  check('Karte der neuen Staffel: Name der Serie, darunter die Staffel, ohne Abspielknopf; sie fuehrt zur Serie mit dieser Staffel', newSeries[0].title.endsWith(season?.l1) && /^Staffel \d+$/.test(season?.l2) && !season.play && season.href.startsWith(`${newSeries[0].href}?season=`), JSON.stringify(season));
  check('Karte der neuen Folge: Name der Serie, darunter Nummer und Titel, mit Abspielknopf', newSeries[1].title.endsWith(episode?.l1) && /^S\d.*E\d/.test(episode?.l2) && episode.play, JSON.stringify(episode));
  // Der Server meldet Neues: die Startseite laedt still nach, das Banner bleibt stehen und seine Serie folgt dem neuen Stand
  const heartOf = (href) => `[...document.querySelectorAll('.home .hero-slide')].find((s) => s.querySelector('.hero-link').getAttribute('href') === '${href}')?.querySelector('.hero-fav')?.getAttribute('aria-label')`;
  const seriesId = /[0-9a-f]{32}/.exec(newSeries[1].href)[0];
  await ctx.run(`document.querySelector('.home .hero')._live = 1`);
  state.fav.add(seriesId);
  await fetch(`${BASE}/__debug/push?type=library`, { method: 'POST' });
  const followed = await waitFor(`${heartOf(newSeries[1].href)} === '${LABEL.true}'`, 8000);
  check('Still nachgeladen: das Banner bleibt stehen, das Herz der Serie folgt dem Server', followed && (await ctx.run(`document.querySelector('.home .hero')._live === 1`)) && (await slidesNow()).length === asParts.length, String(followed));
  state.fav.delete(seriesId);
  // Die Neuzugaenge kommen, die Abfrage der Serien scheitert: das Banner bleibt, wie es ist (bis 1.2.128 verlor es die Folien der neuen Staffel und Folge)
  // Sie scheitert auch beim zweiten Mal: antwortet der Server sonst, laedt die App nach einem Fehler von selbst einmal nach (connection.js missed)
  const standing = JSON.stringify(await slidesNow());
  const broken = () => state.log.filter((l) => l.at.startsWith('fault 503')).length;
  const broken0 = broken();
  state.faults.items = { how: '503' };
  await ctx.run(`import('./js/actions.js').then((m) => m.contentChanged())`);
  await (async () => { const end = Date.now() + 8000; while (Date.now() < end && broken() < broken0 + 2) await ctx.wait(60); })();
  await ctx.wait(900);
  check('Still nachgeladen, die Abfrage der Serien scheitert: ihre Folien bleiben, das Banner steht', broken() >= broken0 + 2 && JSON.stringify(await slidesNow()) === standing && (await ctx.run(`document.querySelector('.home .hero')._live === 1`)), JSON.stringify((await slidesNow()).map((x) => x.title)));
  // Schon beim ersten Laden: das Banner steht ohne diese beiden Serien und holt sie nach
  await relogin();
  const titles = (slides) => slides.map((x) => x.title);
  const without = titles(await slidesNow());
  delete state.faults.items;
  const late = await waitFor(`JSON.stringify([...document.querySelectorAll('.home .hero-slide .hero-link')].map((a) => a.getAttribute('aria-label'))) === ${JSON.stringify(JSON.stringify(titles(asParts)))}`, 36000);
  check('Scheitert sie beim ersten Laden: das Banner steht ohne die beiden Serien, nach einer halben Minute kommen sie von selbst', without.length > 0 && titles(newSeries).slice(0, 2).every((x) => !without.includes(x)) && late, JSON.stringify({ without, late }));
  state.latestParts = false;

  check('Keine Fehler in der Konsole', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
