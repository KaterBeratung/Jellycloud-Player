// Ein Dienst faellt aus und kommt unter derselben Adresse wieder: die App bemerkt es selbst, fragt still weiter und laedt nach, ohne Klick und ohne Sprung. Mit dem
// Mock-Server auf Port 8953; Jellyfin unter 127.0.0.1, Seerr unter localhost, so faellt jeder fuer sich aus:
//  - antwortet alles, fragt niemand: Einstellungen > Seerr bleibt ueber 21 s ohne eine Pruefung
//  - Detailseite offen, der Server faellt aus: sie bleibt stehen, nirgends "Wird geprüft"; mit dem naechsten Takt (echte 10 s) ist der neue Stand da, Rollstand
//    und Fokus bleiben
//  - im Ausfall geoeffnet: Detailseite, Mediathek (erste Seite und Ende der Liste) und Verwaltung (auch bei offenem Menue) zeigen den Fehler und laden mit der
//    Rueckkehr von selbst
//  - die Verbindung, ueber die der Server Aenderungen meldet, steht mit der Rueckkehr gleich wieder
//  - Plakate, die im Ausfall scheiterten, erscheinen; die guten laden nicht noch einmal
//  - ein Aussetzer ohne Ausfall (eine Abfrage scheitert, die Anmeldung antwortet): die Seite laedt einmal nach, der Detailseite fehlt danach nichts. Scheitert
//    eine Abfrage auf Dauer und braucht die Anmeldung laenger als die Frist, laden die Seiten trotzdem nur einmal nach
//  - der Start einer Wiedergabe scheitert im Ausfall: unter dem Player ruhte der Takt, danach fragt die App gleich wieder
//  - laden die Seiten nach, waehrend eine noch auf eine Abfrage wartet, und die scheitert erst dann: auch sie kommt nach
//  - "Erneut versuchen" prueft auch mit nur einer Adresse, und die Seite laedt dabei nur einmal; kam der Server erst waehrend
//    des Versuchs zurueck, gilt ein zweiter. Steht der Knopf nur an einem Teil der Seite (den Folgen), kommen ihre uebrigen Teile mit
//  - Seerr faellt bei offener Startseite aus: gefragt wird nur Seerr, seine Reihen bleiben und sind nach der Rueckkehr auf dem Stand von jetzt;
//    Detailseite, Person, die Seite eines Titels bei Seerr und die Listen zum Entdecken holen nach, was ohne ihn fehlte; Anfragen und gemeldete Probleme
//    bleiben stehen, wo sie sind. Nennt Seerr auf Dauer keinen Titel, laden die Seiten einmal nach
//  - ist die Anmeldung am Server abgelaufen, fragt auf der Anmeldeseite niemand mehr nach Seerr
//  - Start ohne Server: die Seite steht ruhig und geht von selbst weiter; ein Server, der immer 6 s braucht, startet auch; schweigen zwei
//    Adressen, steht der Hinweis nach 5 s je Adresse da
//  - Seerr wechselt beim Start auf seine zweite Adresse: die Top 10 kommen gleich danach, nicht erst nach der Frist der ersten Frage
// Nur der erste Takt dauert echte 10 s, die uebrigen sind verkuerzt (quick).
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/outage-return.js
const path = require('node:path');
const { server, state, SEERR, items, persons } = require('../mock-server');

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
  const PORT = 8953;
  const BASE = `http://127.0.0.1:${PORT}`;
  const SEERR_URL = `http://localhost:${PORT}`;
  const JELLYFIN = `127.0.0.1:${PORT}`;
  const SEERR_HOST = `localhost:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const down = (host, on) => debug(`down?host=${host}&on=${on ? 1 : 0}`);
  const until = async (ok, ms) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ok()) return true;
      await ctx.wait(50);
    }
    return false;
  };
  const waitFor = (js, ms = 9000) => until(() => ctx.run(js).catch(() => false), ms);
  const count = (at) => state.log.filter((l) => l.at.startsWith(at)).length;
  const checksOf = { jellyfin: '/Users/Me', seerr: 'seerr:GET /auth/me' };
  // Vor dem Testserver: so lange braucht die Frage nach der Anmeldung (ms), was refuse nennt, lehnt er ab (503), und was hold nennt, wartet (kept)
  let signInMs = 0;
  let refuse = null;
  let refused = 0;
  let hold = null;
  const kept = [];
  const refuseNow = (res) => void (refused++, res.writeHead(503).end());
  const [answer] = server.listeners('request');
  server.removeListener('request', answer);
  server.on('request', (req, res) => {
    if (hold?.test(req.url)) return void kept.push([req, res]);
    if (refuse?.test(req.url)) return refuseNow(res);
    setTimeout(() => answer(req, res), req.url.startsWith(checksOf.jellyfin) ? signInMs : 0);
  });
  /** Stand der Dienste, wie ihn die Oberflaeche kennt. */
  const standing = (service) => ctx.run(`import('./js/connection.js').then((m) => m.${service === 'seerr' ? 'seerrState' : 'serverState'}())`);
  const comes = (service, value, ms) => until(async () => (await standing(service)) === value, ms);
  /** Der Takt der App: ms statt 10 s (0: wieder echt). */
  const quick = (ms) => ctx.run(`(() => { const real = (window.__realTimeout ??= window.setTimeout); window.setTimeout = ${ms} ? (fn, t, ...rest) => real(fn, t === 10000 ? ${ms} : t, ...rest) : real; })()`);
  /** Eine Abfrage, deren Fehler niemand zeigt; jedes Mal eine andere (dieselbe, die schon einmal scheiterte, fragte erst im Abstand des Takts wieder nach). */
  let asks = 0;
  const askQuietly = () => ctx.run(`import('./js/api.js').then((m) => m.api.getNextUp(${++asks})).then(() => null, () => null)`);
  const films = [...items.values()].filter((i) => i.Type === 'Movie');
  const TITLE = `!!document.querySelector('.detail .played-btn') && !document.querySelector('.detail .page-status')`;
  const FAILED = (page) => `!!document.querySelector('${page} .page-status[data-kind="failed"] .ps-action .btn')`;
  const go = (hash) => ctx.run(`location.hash = ${JSON.stringify(hash)}`);
  const scrolled = () => ctx.run(`Math.round(document.querySelector('#view').scrollTop)`);
  const GRID = `document.querySelectorAll('.library .grid .card:not(.sk-card)').length`;

  ctx.win.setContentSize(1280, 860);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  SEERR.permissions = 32;
  await debug('requests?count=3&open=3&by=1');
  await ctx.run(`window.jc.login({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => window.jc.seerrConnect({ url: '${SEERR_URL}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.home .rows > [data-row]')`, 12000);
  check('Ausgangslage: beide Dienste verbunden', (await comes('jellyfin', 'connected', 5000)) && (await comes('seerr', 'connected', 5000)));
  // Jeder Stand, den eine Seite zeigen koennte: eine stille Pruefung sagt nie "Wird geprüft"
  await ctx.run(`(() => { window.__states = []; document.addEventListener('connection-state', () => import('./js/connection.js').then((m) => window.__states.push(m.serverState(), m.seerrState()))); })()`);
  const calm = async () => !(await ctx.run('window.__states')).includes('checking');
  // Wie oft die Seiten von selbst nachluden
  await ctx.run(`(() => { window.__reloads = 0; document.addEventListener('service-returned', (e) => (window.__reloads += e.detail.reload ? 1 : 0)); })()`);
  const reloads = () => ctx.run('window.__reloads');
  const look = () => ctx.run(`import('./js/connection.js').then((m) => void m.runConnectionCheck())`);

  // ---------- Antwortet alles, fragt niemand ----------
  await go('#/settings/seerr');
  await waitFor(`document.querySelector('.settings-panel .status-row')?.dataset.state === 'connected'`);
  await ctx.wait(1500);
  const quiet = { jellyfin: count(checksOf.jellyfin), seerr: count(checksOf.seerr) };
  await ctx.wait(21000);
  const asked = { jellyfin: count(checksOf.jellyfin) - quiet.jellyfin, seerr: count(checksOf.seerr) - quiet.seerr };
  check('Einstellungen > Seerr, alles antwortet: ueber 21 s keine einzige Pruefung', asked.jellyfin === 0 && asked.seerr === 0, JSON.stringify(asked));

  // ---------- Detailseite offen, der Server faellt aus und kommt wieder (echter Takt) ----------
  await go(`#/item/${films[0].Id}`);
  await waitFor(`${TITLE} && document.querySelectorAll('.detail .detail-related .card').length > 3`);
  await ctx.wait(800);
  await ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollTop = 320; const c = document.querySelector('.detail .detail-related .card'); (c.matches('a, button') ? c : c.querySelector('a, button')).focus({ preventScroll: true }); document.activeElement.dataset.held = '1'; document.querySelector('.detail .detail-head').dataset.held = '1'; })()`);
  await ctx.wait(300);
  const at = await scrolled();
  await down(JELLYFIN, true);
  await askQuietly();
  const noticed = await comes('jellyfin', 'unreachable', 8000);
  await ctx.wait(400);
  check('Der Server faellt aus, eine Abfrage im Hintergrund scheitert: die App bemerkt es, die Seite bleibt stehen', noticed && (await ctx.run(TITLE)) && (await scrolled()) === at, JSON.stringify({ noticed, at, now: await scrolled() }));
  await ctx.capture(path.join(out, 'OR-01-ausfall-detailseite.png'));
  state.played.add(films[0].Id); // waehrenddessen auf einem anderen Geraet angesehen
  await down(JELLYFIN, false);
  const t0 = Date.now();
  const caught = await waitFor(`document.querySelector('.detail .played-btn').classList.contains('on')`, 13000);
  check('...er antwortet wieder: spaetestens nach einem Takt von 10 s steht der neue Stand da, ohne Klick', caught, `${Date.now() - t0} ms`);
  await ctx.wait(500);
  const held = await ctx.run(`({ focus: document.activeElement?.dataset.held === '1', head: document.querySelector('.detail .detail-head')?.dataset.held === '1' })`);
  check('...die Seite ist dieselbe: Rollstand und Fokus bleiben', (await scrolled()) === at && held.focus && held.head, JSON.stringify({ at, now: await scrolled(), ...held }));
  check('...und nirgends stand "Wird geprüft"', await calm(), JSON.stringify([...new Set(await ctx.run('window.__states'))]));
  await quick(1500);

  // ---------- Im Ausfall geoeffnet: Detailseite, Mediathek, Verwaltung ----------
  await debug('movies?count=300');
  await debug('admin?on=1');
  await down(JELLYFIN, true);
  const fell = Date.now();
  await askQuietly();
  await comes('jellyfin', 'unreachable', 8000);
  await go(`#/item/${films[1].Id}`);
  const brokenTitle = await waitFor(FAILED('.detail'));
  await go('#/movies');
  const brokenGrid = await waitFor(FAILED('.library'));
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'OR-02-ausfall-mediathek.png'));
  // Der Hinweis steht ruhig, waehrend der Takt weiter vergeblich fragt
  await ctx.run(`(() => { const s = document.querySelector('.library .page-status'); s.dataset.held = '1'; s.querySelector('.ps-action .btn').focus(); })()`);
  await ctx.wait(4000);
  const steady = await ctx.run(`({ same: document.querySelector('.library .page-status')?.dataset.held === '1', focus: !!document.activeElement?.closest('.page-status') })`);
  check('Mediathek im Ausfall geoeffnet: der Fehler steht da und bleibt ueber mehrere Takte unberuehrt, samt Fokus', brokenGrid && steady.same && steady.focus, JSON.stringify({ brokenGrid, ...steady }));
  await ctx.wait(Math.max(0, 5600 - (Date.now() - fell))); // der Kanal des Servers hat es nach 5 s schon vergeblich versucht, das naechste Mal waere es nach 15 s
  const upgrades = count('socket:upgrade');
  await down(JELLYFIN, false);
  check('...der Server antwortet wieder: die erste Seite kommt von selbst', await waitFor(`${GRID} >= 50 && !document.querySelector('.library .page-status')`, 6000), String(await ctx.run(GRID)));
  check('...und die Verbindung fuer seine Meldungen steht gleich wieder, ohne ihre Pause abzuwarten', await until(() => count('socket:upgrade') > upgrades, 1500), `${count('socket:upgrade') - upgrades}, ${Date.now() - fell} ms nach dem Ausfall`);
  await ctx.run('history.back()');
  check('...ebenso die Detailseite dahinter, die im Ausfall gescheitert war', brokenTitle && (await waitFor(TITLE, 4000)));
  const admin = await ctx.run(`import('./js/state.js').then((m) => m.state.isAdmin)`);
  check('...und die Verwaltungsrechte gelten seit dieser Pruefung', admin === true, String(admin));
  await go('#/movies');
  await waitFor(`${GRID} >= 50`);
  await ctx.wait(600);

  // Ende der Liste
  const before = await ctx.run(GRID);
  await down(JELLYFIN, true);
  check('Der Server faellt aus, waehrend eine Mediathek offen ist: "Läuft gerade" fragt ohnehin und bemerkt es', await comes('jellyfin', 'unreachable', 8000));
  await ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollTop = v.scrollHeight; })()`);
  const brokenEnd = await waitFor(FAILED('.library .grid'));
  await ctx.wait(400);
  await ctx.run(`document.querySelector('.library .grid .page-status .ps-action .btn').focus({ preventScroll: true })`);
  const atEnd = await scrolled();
  await ctx.capture(path.join(out, 'OR-03-ausfall-listenende.png'));
  await down(JELLYFIN, false);
  const more = await waitFor(`${GRID} > ${before} && !document.querySelector('.library .page-status')`, 6000);
  await ctx.wait(400);
  const landed = await ctx.run(`document.activeElement?.closest('.card') ? 'Karte' : document.activeElement?.tagName`);
  check('Weiterblaettern scheiterte: mit der Rueckkehr geht die Liste weiter, sie springt nicht, der Fokus steht auf dem ersten neuen Titel', brokenEnd && more && Math.abs((await scrolled()) - atEnd) <= 2 && landed === 'Karte', JSON.stringify({ brokenEnd, before, now: await ctx.run(GRID), atEnd, scroll: await scrolled(), landed }));

  // Verwaltung
  for (const [area, there] of [['server', `!!document.querySelector('.settings-panel .info-row')`], ['users', `/demo/.test(document.querySelector('.settings-panel')?.innerText ?? '')`]]) {
    await down(JELLYFIN, true);
    await comes('jellyfin', 'unreachable', 8000);
    await go(`#/admin/${area}`);
    const broken = await waitFor(FAILED('.settings-panel'));
    await ctx.wait(500); // die Seite blendet ein
    if (area === 'server') await ctx.capture(path.join(out, 'OR-04-ausfall-verwaltung.png'));
    await ctx.run(`document.querySelector('.topbar .who').click()`);
    const menu = await waitFor(`!!document.querySelector('.menu.open')`, 2000);
    await down(JELLYFIN, false);
    check(`Verwaltung (${area}) im Ausfall geoeffnet: der Fehler, mit der Rueckkehr der Inhalt, auch waehrend das Profilmenue offen steht`, broken && menu && (await waitFor(`${there} && !document.querySelector('.settings-panel .page-status')`, 6000)) && (await ctx.run(`!!document.querySelector('.menu.open')`)), await ctx.run(`(document.querySelector('.settings-panel')?.innerText ?? location.hash).slice(0, 120)`));
    await ctx.run(`document.querySelector('.topbar .who').click()`);
  }

  // ---------- Plakate ----------
  await debug('fault?images=503&count=3');
  await go('#/shows');
  await waitFor(`${GRID} >= 3 && document.querySelectorAll('.library .imgbox.failed').length >= 3`);
  await ctx.wait(1200);
  const bad = await ctx.run(`document.querySelectorAll('.library .imgbox.failed').length`);
  await ctx.run(`(() => { window.__again = 0; for (const i of document.querySelectorAll('.library .imgbox:not(.failed) > img.loaded')) i.addEventListener('load', () => window.__again++); })()`);
  const good = await ctx.run(`document.querySelectorAll('.library .imgbox:not(.failed) > img.loaded').length`);
  await debug('fault?clear=1');
  await ctx.capture(path.join(out, 'OR-05-plakate-fehlen.png'));
  await down(JELLYFIN, true);
  // Selbst fragen: "Laeuft gerade" ist im Ausfall eben erst gescheitert und fuehrt darum nicht gleich wieder zu einer Pruefung (connection.js missed)
  await askQuietly();
  const gone = await comes('jellyfin', 'unreachable', 8000);
  await down(JELLYFIN, false);
  const pictured = await waitFor(`!document.querySelector('.library .imgbox.failed') && [...document.querySelectorAll('.library .imgbox > img')].slice(0, ${bad}).every((i) => i.classList.contains('loaded') && getComputedStyle(i).display !== 'none')`, 6000);
  await ctx.wait(500);
  check('Plakate, die ausblieben, erscheinen mit der Rueckkehr; keines der guten laedt noch einmal', bad >= 3 && good >= 1 && gone && pictured && (await ctx.run('window.__again')) === 0, JSON.stringify({ bad, good, gone, pictured,again: await ctx.run('window.__again') }));
  await ctx.capture(path.join(out, 'OR-06-plakate-da.png'));

  // ---------- "Abspielen" im Ausfall: der Start wartet laenger als ein Takt und scheitert ----------
  const PLAYING = `document.documentElement.classList.contains('playing')`;
  await down(JELLYFIN, true);
  await askQuietly();
  const known = await comes('jellyfin', 'unreachable', 8000);
  hold = new RegExp(`[?&]ids=${films[0].Id}`);
  await ctx.run(`void import('./js/actions.js').then((m) => m.resumeItem({ Id: '${films[0].Id}' }))`);
  const starting = (await waitFor(PLAYING)) && (await until(() => kept.length > 0, 3000));
  await ctx.wait(2500);
  await down(JELLYFIN, false);
  hold = null;
  for (const [, res] of kept.splice(0)) refuseNow(res);
  const gaveUp = await waitFor(`!${PLAYING}`, 5000);
  const p0 = Date.now();
  check('Der Start einer Wiedergabe scheitert im Ausfall: der Takt ruhte solange, danach fragt die App gleich wieder', known && starting && gaveUp && (await comes('jellyfin', 'connected', 1000)), JSON.stringify({ known, starting, gaveUp, ms: Date.now() - p0, now: await standing('jellyfin') }));

  // ---------- Ein Aussetzer ohne Ausfall ----------
  await ctx.run('window.__states.length = 0');
  await go('#/movies');
  await waitFor(`${GRID} >= 50`);
  await ctx.wait(800); // auch die Startseite dahinter hat nachgeladen
  state.log.length = 0;
  await debug('fault?lists=503&count=1');
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`); // die Seite entsteht neu, und ihre erste Abfrage scheitert
  await until(() => count('fault 503') > 0, 6000);
  const recovered = await waitFor(`${GRID} >= 50 && !document.querySelector('.library .page-status')`, 6000);
  await ctx.wait(1500);
  const lists = count('/Items list');
  check('Eine Abfrage scheitert, die Anmeldung antwortet sofort: die Seite laedt von selbst genau einmal nach, ohne dass je ein Ausfall galt', recovered && lists === 2 && !(await ctx.run('window.__states')).includes('unreachable'), JSON.stringify({ recovered, lists }));

  // Der Titel ist da, zwei Teile seiner Seite blieben aus, und niemand sagt es dort
  const similar = `[...document.querySelectorAll('.detail .detail-related h2')].some((x) => x.textContent === 'Ähnliche Titel')`;
  const playback = `!!document.querySelector('.detail-tags .tag:is([data-kind="directPlay"], [data-kind="directStream"], [data-kind="transcode"])') && document.querySelector('.detail-tags .tag').style.visibility !== 'hidden'`;
  signInMs = 1500;
  refused = 0;
  refuse = /\/(Similar|PlaybackInfo)/;
  await go(`#/item/${films[5].Id}`);
  const short = (await waitFor(TITLE)) && (await until(() => refused >= 2, 1400));
  refuse = null;
  const lacks = !(await ctx.run(similar)) && !(await ctx.run(playback));
  check('Detailseite: "Ähnliche Titel" und der Tag zur Wiedergabe scheiterten, beides kommt nach', short && lacks && (await waitFor(`${similar} && ${playback}`, 6000)), JSON.stringify({ short, lacks, similar: await ctx.run(similar), playback: await ctx.run(playback) }));

  // Eine Abfrage im Takt scheitert auf Dauer, und die Anmeldung braucht laenger als die Frist: der Server gilt immer wieder erst als weg und dann als zurueck
  await ctx.wait(2000);
  signInMs = 6500;
  refuse = /[?&]activeWithinSeconds=/;
  const loaded = await reloads();
  await go('#/admin/sessions');
  await ctx.wait(32000);
  check('Eine Abfrage scheitert auf Dauer, und die Anmeldung braucht laenger als die Frist: ueber 32 s laden die Seiten einmal nach, nicht im Kreis', (await reloads()) - loaded === 1, String((await reloads()) - loaded));
  signInMs = 0;
  refuse = null;
  await look();
  await comes('jellyfin', 'connected', 8000);

  // ---------- "Erneut versuchen" mit nur einer Adresse ----------
  await quick(0);
  await down(JELLYFIN, true);
  await go(`#/item/${films[2].Id}`);
  const brokenRetry = (await waitFor(FAILED('.detail'))) && (await comes('jellyfin', 'unreachable', 8000));
  await down(JELLYFIN, false);
  state.log.length = 0;
  signInMs = 800; // die Pruefung antwortet erst, wenn die Seite schon steht: ihre Rueckmeldung luede sie sonst ein zweites Mal
  const clicked = Date.now();
  await ctx.run(`document.querySelector('.detail .page-status .ps-action .btn').click()`);
  const retried = await waitFor(TITLE, 6000);
  const took = Date.now() - clicked;
  await ctx.wait(2000);
  signInMs = 0;
  const reads = state.log.filter((l) => l.at === '/Items one' && l.id === films[2].Id).length; // zweimal, wie bei jedem Oeffnen
  check('"Erneut versuchen" gleich nach der Rueckkehr: die Seite steht, ohne auf den Takt oder die Pruefung zu warten, und laedt nur einmal', brokenRetry && retried && took < 700 && reads === 2, JSON.stringify({ brokenRetry, took, reads }));
  check('...und die App weiss, dass der Server wieder antwortet', count(checksOf.jellyfin) >= 1 && (await standing('jellyfin')) === 'connected', JSON.stringify({ asked: count(checksOf.jellyfin), now: await standing('jellyfin') }));
  await down(JELLYFIN, true);
  await go(`#/item/${films[3].Id}`);
  const brokenAgain = (await waitFor(FAILED('.detail'))) && (await comes('jellyfin', 'unreachable', 8000));
  await down(JELLYFIN, false);
  await debug('fault?items=503&count=1'); // der Versuch kommt noch zu frueh, die Pruefung daneben nicht mehr
  await ctx.run(`document.querySelector('.detail .page-status .ps-action .btn').click()`);
  check('...kommt er erst waehrend des Versuchs zurueck, gilt gleich ein zweiter', brokenAgain && (await waitFor(TITLE, 4000)), JSON.stringify({ brokenAgain }));
  await debug('fault?clear=1');
  // Eine fruehere Frage nach der Anmeldung ist noch offen: mit der neuen ist auch sie beantwortet
  const freshly = async (hash) => {
    await ctx.run(`import('./js/router.js').then((m) => m.invalidate())`);
    await go(hash);
  };
  signInMs = 7000;
  await debug('fault?lists=503');
  await freshly('#/shows');
  const brokenList = (await waitFor(FAILED('.library'))) && (await comes('jellyfin', 'unreachable', 8000));
  await debug('fault?clear=1');
  signInMs = 800;
  state.log.length = 0;
  await ctx.run(`document.querySelector('.library .page-status .ps-action .btn').click()`);
  const relisted = await waitFor(`${GRID} > 0 && !document.querySelector('.library .page-status')`, 6000);
  await ctx.wait(2500);
  check('...ebenso, waehrend noch eine fruehere Frage nach der Anmeldung offen ist: die Liste laedt nur einmal', brokenList && relisted && count('/Items list') === 1, JSON.stringify({ brokenList, relisted, lists: count('/Items list') }));
  // Der Knopf steht nur an den Folgen, gescheitert ist auch die Reihe der Kollektion
  await debug('collections?on=1');
  signInMs = 7000;
  refuse = /\/(Episodes|Collections)/;
  await freshly(`#/item/${[...items.values()].find((i) => i.Type === 'Series').Id}`);
  const brokenPart = (await waitFor(FAILED('.detail .episodes-host'))) && (await comes('jellyfin', 'unreachable', 8000));
  await ctx.run(`document.querySelector('.detail .episodes-host').scrollIntoView({ block: 'center' })`);
  await ctx.wait(300);
  await ctx.capture(path.join(out, 'OR-09-ausfall-folgen.png'));
  signInMs = 0;
  refuse = null;
  await ctx.run(`document.querySelector('.detail .episodes-host .page-status .ps-action .btn').click()`);
  check('"Erneut versuchen" bei den Folgen: sie kommen, und die Kollektion kommt mit', brokenPart && (await waitFor(`document.querySelectorAll('.detail .ep').length > 0 && [...document.querySelectorAll('.detail .detail-related h2')].some((x) => x.textContent === 'Northlight-Klassiker')`, 4000)), await ctx.run(`[...document.querySelectorAll('.detail h2')].map((x) => x.textContent).join()`));
  await debug('collections?on=0');
  await quick(1500);

  // ---------- Die Seiten laden nach, waehrend eine von ihnen noch auf eine Abfrage wartet ----------
  const [series, other] = [...items.values()].filter((i) => i.Type === 'Series').map((i) => `#/item/${i.Id}`);
  const EPISODES = `document.querySelectorAll('.detail .ep').length > 0`;
  // Nicht "Beliebte Filme" wie unten: was hier zuletzt scheitert, gilt der App als schon gescheiterte Abfrage, und nach der sieht sie nicht gleich wieder
  for (const [name, hash, waits, whole] of [
    ['Ganze Liste "Beliebte Serien"', '#/discover/tv', /\/discover\/tv[?]/, `document.querySelectorAll('.page.discover .grid .card:not(.sk-card)').length > 0`],
    ['Staffeln einer Serie', series, /\/Seasons/, EPISODES]
  ]) {
    hold = waits;
    await freshly(hash);
    const waiting = await until(() => kept.length > 0, 6000);
    hold = null; // fragt die Seite neu, bekommt sie ihre Antwort
    await ctx.wait(500);
    const was = await reloads();
    refuse = /[?&]limit=9\d\d(&|$)/i;
    await ctx.run(`import('./js/api.js').then((m) => m.api.getNextUp(${900 + ++asks})).then(() => null, () => null)`);
    const elsewhere = await until(async () => (await reloads()) > was, 5000);
    await ctx.wait(500);
    refuse = null;
    for (const [, res] of kept.splice(0)) refuseNow(res);
    check(`${name}: die Abfrage scheitert erst, nachdem eine andere die Seiten schon nachladen liess, und kommt trotzdem nach`, waiting && elsewhere && (await waitFor(whole, 5000)), JSON.stringify({ waiting, elsewhere, reloads: (await reloads()) - was }));
  }
  hold = /\/Shows\/NextUp[?].*seriesId=/i;
  refuse = /\/Seasons/;
  const first = await reloads();
  await freshly(other);
  const passed = (await until(() => kept.length > 0, 6000)) && (await until(async () => (await reloads()) > first, 6000));
  refuse = hold = null;
  await ctx.wait(300);
  for (const [req, res] of kept.splice(0)) answer(req, res);
  check('Serie: ihre Staffeln scheitern, die naechste Folge antwortet erst nach dem Nachladen: die Staffeln kommen trotzdem', passed && (await waitFor(EPISODES, 5000)), JSON.stringify({ passed }));
  await ctx.run(`import('./js/router.js').then((m) => m.invalidate())`);

  // ---------- Seerr faellt bei offener Startseite aus ----------
  await go('#/home');
  const CARDS = `[...document.querySelectorAll('.home .my-request')].length`;
  await waitFor(`${CARDS} === 3`);
  await ctx.wait(800);
  await ctx.run(`(() => { window.__states.length = 0; const v = document.querySelector('#view'); v.scrollTop = 0; v.scrollBy({ top: document.querySelector('.home .my-request').getBoundingClientRect().top - 300, behavior: 'instant' }); })()`);
  await ctx.wait(400);
  const homeAt = await scrolled();
  await down(SEERR_HOST, true);
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`); // die Reihen fragen neu, ihre Fehler behaelt die Seite fuer sich
  const seerrOut = await comes('seerr', 'unreachable', 6000);
  const me = count(checksOf.jellyfin);
  await ctx.wait(4000);
  check('Seerr faellt aus: die Startseite bemerkt es, ihre Reihen bleiben, und der Takt fragt nur Seerr', seerrOut && (await ctx.run(CARDS)) === 3 && count(checksOf.jellyfin) === me && (await standing('jellyfin')) === 'connected', JSON.stringify({ seerrOut, cards: await ctx.run(CARDS), jellyfin: count(checksOf.jellyfin) - me }));
  await ctx.capture(path.join(out, 'OR-07-startseite-ohne-seerr.png'));
  await debug('requests?count=1&open=1&by=1');
  await down(SEERR_HOST, false);
  const seerrBack = await waitFor(`${CARDS} === 4`, 6000);
  await ctx.wait(500);
  check('...er antwortet wieder: die neue Anfrage steht da, ohne Klick, ohne Sprung und ohne "Wird geprüft"', seerrBack && Math.abs((await scrolled()) - homeAt) <= 1 && (await calm()), JSON.stringify({ cards: await ctx.run(CARDS), homeAt, now: await scrolled(), calm: await calm() }));

  // Seiten, die Seerr ganz oder zum Teil brauchen, waehrend seines Ausfalls geoeffnet
  const heading = (page, title) => `[...document.querySelectorAll('${page} .row h2')].some((x) => x.textContent === '${title}')`;
  const paper = films.find((i) => i.Name === 'Paper Moons');
  SEERR.related.set('movie:4242:recommendations', [{ id: 7001, mediaType: 'movie', title: 'Trend Film Eins', releaseDate: '2026-02-01', posterPath: '/trendposter0001.jpg' }]);
  const mara = [...persons.values()].find((p) => p.Name === 'Mara Ellison');
  for (const [name, hash, without, whole] of [
    ['Detailseite: "Empfohlen"', `#/item/${paper.Id}`, TITLE, heading('.detail .detail-related', 'Empfohlen')],
    ['Person: die uebrige Filmografie', `#/person/${mara.Id}`, heading('.person-page', 'Filme'), heading('.person-page', 'Weitere Filme')],
    ['Seite eines Titels bei Seerr', '#/seerr/movie/603', FAILED('.seerr-page'), `!!document.querySelector('.seerr-page .info-block') && !document.querySelector('.seerr-page .page-status')`],
    ['Ganze Liste "Beliebte Filme"', '#/discover/movie', FAILED('.page.discover'), `document.querySelectorAll('.page.discover .grid .card:not(.sk-card)').length >= 8`]
  ]) {
    await down(SEERR_HOST, true);
    await go(hash);
    const half = (await waitFor(without, 6000)) && (await comes('seerr', 'unreachable', 6000));
    await ctx.wait(300);
    const early = await ctx.run(whole);
    await down(SEERR_HOST, false);
    check(`${name}: fehlt im Ausfall und kommt mit der Rueckkehr`, half && !early && (await waitFor(whole, 6000)), JSON.stringify({ half, early }));
  }

  // Listen, die schon dastehen
  await debug('requests?count=40&open=40&by=1');
  SEERR.permissions = 32 | 1048576 | 2097152; // auch Probleme verwalten und ansehen
  const media = [...SEERR.mediaIds.values()];
  for (let i = 1; i <= 12; i++) SEERR.issues.push({ id: i, issueType: 1, status: 1, message: `Meldung ${i}`, media: { id: media[i % media.length] } });
  await look();
  await ctx.wait(1000);
  refuse = /^\/api\/v1\/movie\//;
  refused = 0;
  const seen = await reloads();
  await go('#/requests');
  await until(() => refused >= 40, 9000);
  await ctx.wait(2500);
  check('Anfragen, Seerr nennt auf Dauer keinen ihrer Titel: die Seiten laden einmal nach, nicht je Handvoll', refused >= 40 && (await reloads()) - seen === 1, JSON.stringify({ refused, reloads: (await reloads()) - seen }));
  refuse = null;
  for (const [name, hash, list] of [['Anfragen', '#/requests', '.requests .rq-item'], ['Gemeldete Probleme', '#/issues', '.issues-page .issue-row']]) {
    await go(hash);
    await waitFor(`document.querySelectorAll('${list}').length >= 12`);
    await ctx.wait(800);
    const stand = `({ rows: document.querySelectorAll('${list}').length, same: document.querySelector('${list}')?.dataset.held === '1', top: Math.round(document.querySelector('#view').scrollTop), notice: !!document.querySelector('#view .page-status') })`;
    await ctx.run(`(() => { document.querySelector('${list}').dataset.held = '1'; document.querySelector('#view').scrollTop = 300; })()`);
    await ctx.wait(200);
    const first = JSON.stringify(await ctx.run(stand));
    await down(SEERR_HOST, true);
    await look();
    const gone = await comes('seerr', 'unreachable', 6000);
    await ctx.wait(400);
    const during = JSON.stringify(await ctx.run(stand));
    await ctx.capture(path.join(out, `OR-10-${hash.slice(2)}-ohne-seerr.png`));
    const listed = count('seerr:GET /' + (hash === '#/issues' ? 'issue' : 'request'));
    await down(SEERR_HOST, false);
    const back = await comes('seerr', 'connected', 6000);
    await ctx.wait(1000);
    const after = JSON.stringify(await ctx.run(stand));
    check(`${name} offen, Seerr faellt aus und kommt wieder: die Liste bleibt an ihrem Platz und laedt mit der Rueckkehr nach`, gone && back && first === during && first === after && JSON.parse(first).same && JSON.parse(first).top === 300 && count('seerr:GET /' + (hash === '#/issues' ? 'issue' : 'request')) > listed, JSON.stringify({ gone, back, first, during, after }));
  }

  // ---------- Start ohne Server ----------
  await go('#/home');
  await waitFor(`${CARDS} >= 4`);
  await down(JELLYFIN, true);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  const offline = await waitFor(FAILED('.start-status'), 12000);
  await ctx.wait(700);
  await ctx.run(`document.querySelector('.start-status .page-status').dataset.held = '1'`);
  await ctx.wait(4000);
  check('Start ohne Server: der Hinweis steht und bleibt ueber mehrere Takte derselbe', offline && (await ctx.run(`document.querySelector('.start-status .page-status')?.dataset.held === '1'`)));
  await ctx.capture(path.join(out, 'OR-08-start-ohne-server.png'));
  await down(JELLYFIN, false);
  check('...er antwortet wieder: die App steht, ohne Klick', await waitFor(`!!document.querySelector('.topbar') && !document.querySelector('.start-status') && !!document.querySelector('.home .rows > [data-row]')`, 7000));

  // ---------- Ein Server, der fuer jede Antwort laenger braucht als die Frist der Pruefung ----------
  await quick(0);
  await go('#/settings/account');
  await ctx.wait(500);
  await debug(`silent?host=${JELLYFIN}&s=6`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await ctx.wait(500);
  const slow = await waitFor(`!!document.querySelector('.topbar') || ${FAILED('.start-status')}`, 16000);
  const started = await ctx.run(`!!document.querySelector('.topbar')`);
  check('Ein Server, der immer 6 s braucht: die App startet, und er gilt als verbunden', slow && started && (await comes('jellyfin', 'connected', 9000)), JSON.stringify({ started, now: await standing('jellyfin') }));
  await debug('silent?clear=1');

  // ---------- Die Anmeldung am Server ist abgelaufen, und Seerr antwortet nicht ----------
  await quick(1500);
  refuse = /^\/api\/v1\//;
  await look();
  const alone = await comes('seerr', 'unreachable', 6000);
  await debug('expire');
  await look();
  const signIn = await waitFor(`!!document.querySelector('.login .login-form')`, 6000);
  await ctx.wait(500);
  refused = 0;
  await ctx.wait(4000);
  check('Anmeldung abgelaufen, waehrend Seerr aus ist: auf der Anmeldeseite fragt niemand mehr nach Seerr', alone && signIn && refused === 0, JSON.stringify({ alone, signIn, refused }));
  refuse = null;
  await quick(0);
  await ctx.run(`window.jc.login({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.topbar')`, 12000);
  await comes('seerr', 'connected', 6000);

  // ---------- Seerr wechselt beim Start die Adresse: die Top 10 kommen gleich danach ----------
  await ctx.run(`window.jc.seerrSetAlternate({ url: '${BASE}' })`);
  await ctx.run(`window.jc.getState().then((s) => window.jc.setSettings({ home: { ...s.settings.home, rankingWindow: 'day' } }))`); // ein anderer Zeitraum: noch nichts gemerkt
  await go('#/home');
  await debug(`silent?host=${SEERR_HOST}&s=hold`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  const s0 = Date.now();
  await waitFor(`!!document.querySelector('.home .top10-row.loading')`, 6000);
  const ranked = await waitFor(`document.querySelectorAll('.home .top10-row:not(.loading) .t10-card').length > 0`, 25000);
  const rankedAt = Date.now() - s0;
  check('Seerr schweigt beim Start unter der ersten Adresse: die Top 10 stehen da, sobald die zweite gilt (5 s), nicht erst nach 20 s', ranked && rankedAt < 12000, `${rankedAt} ms`);
  await debug('silent?clear=1');

  // ---------- Start mit zwei Adressen, beide schweigen ----------
  await ctx.run(`window.jc.getState().then((s) => window.jc.setProfileAlternate({ id: s.activeServerId, url: '${SEERR_URL}' })).then(() => null)`);
  await quick(1500);
  for (const host of [JELLYFIN, SEERR_HOST]) await debug(`silent?host=${host}&s=hold`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  const b0 = Date.now();
  const mute = await waitFor(FAILED('.start-status'), 32000);
  const muteAt = Date.now() - b0;
  check('Start mit zwei Adressen, beide schweigen: nach 5 s je Adresse steht der Hinweis da', mute && muteAt > 9000 && muteAt < 13000, `${muteAt} ms`);
  await debug(`silent?host=${SEERR_HOST}&s=0`);
  check('...die zweite antwortet wieder: die App steht und laeuft ueber sie', (await waitFor(`!!document.querySelector('.topbar') && !document.querySelector('.start-status')`, 16000)) && (await ctx.run('window.jc.getState().then((s) => s.connectedUrl)')) === SEERR_URL, await ctx.run('window.jc.getState().then((s) => s.connectedUrl)'));
  await debug('silent?clear=1');

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
