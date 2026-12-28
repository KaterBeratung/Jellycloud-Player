// "Meine Anfragen" beim Start aus der Ablage, mit dem Mock-Server auf Port 8951. Seerr hat davor eigene Adressen (8952, umgezogen 8954), dort laesst sich alles
// festhalten, auch die Pruefung der Verbindung:
//  - "Neustart" (der Hauptprozess baut Verbindung und Seerr neu auf, das Fenster laedt neu), waehrend Seerr noch nicht antwortet: die Reihe steht an ihrem Platz,
//    ihre Karten sehen aus wie frische und oeffnen ihren Titel; bei unveraenderter Antwort bleibt sie unberuehrt, ein neuer Stand wechselt an ihrer Stelle
//  - Seerr nicht erreichbar: sie bleibt; antwortet er wieder, bemerkt es der Minutentakt, und seine Reihen (auch die Top 10) kommen von selbst
//  - Start unterwegs: die benutzte Adresse schweigt, die andere antwortet; die Top 10 gingen noch an die erste und kommen nach
//  - Anmeldung abgelaufen, beim Start, waehrend die Startseite steht und waehrend Antworten unterwegs sind: seine Reihen gehen und kommen nicht zurueck, die
//    Ablage bleibt fuer dasselbe Konto liegen
//  - Seerr meldet ein fremdes Konto (anderes Jellyfin-Konto oder andere Nummer): alles Gemerkte geht in einem Schritt, waehrend die Startseite steht, waehrend
//    sie noch laedt, in den Einstellungen und wenn es erst der Minutentakt bemerkt; auch Antworten von davor bringen nichts zurueck
//  - neu angemeldet mit einem anderen Konto, getrennt, abgemeldet: die Ablage ist leer; zieht ein Server um, gehoert sie weiter demselben Konto
//  - Abmelden: zieht der Server um, solange die Rueckfrage offen ist, meldet sie dasselbe Profil ab
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/my-requests-start.js
const fs = require('node:fs');
const http = require('node:http');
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
  const PORT = 8951;
  const SEERR_PORT = 8952;
  const SEERR_NEXT = 8954;
  const BASE = `http://127.0.0.1:${PORT}`;
  const ALT = `http://localhost:${PORT}`;
  const SEERR_URL = `http://127.0.0.1:${SEERR_PORT}`;
  const listen = (s, port) =>
    new Promise((resolve, reject) => {
      s.once('error', reject);
      s.listen(port, '127.0.0.1', resolve);
    });
  await listen(server, PORT);
  // Seerr: festgehalten antwortet er auf nichts, auch nicht auf die Pruefung der Verbindung, unter beiden Adressen oder nur unter einer (port). Freigegeben
  // antwortet er, oder die Verbindungen reissen ab (dead), auch die, die noch warteten: so scheitert eine Frage gleich statt nach 20 s
  const gate = { held: false, dead: false, port: null, waiting: [] };
  const hold = (port = null) => Object.assign(gate, { held: true, port });
  const release = ({ dead = false } = {}) => {
    Object.assign(gate, { held: false, dead });
    for (const go of gate.waiting.splice(0)) go();
  };
  const fronts = [SEERR_PORT, SEERR_NEXT].map((port) => {
    const front = http.createServer(async (req, res) => {
      const mine = gate.port === null || gate.port === port;
      if (gate.held && mine) await new Promise((go) => gate.waiting.push(go));
      if (gate.dead && mine) return void req.socket.destroy();
      server.emit('request', req, res);
    });
    return listen(front, port).then(() => front);
  });
  const post = (p) => fetch(`${BASE}${p}`, { method: 'POST' });
  const redirect = (from, to) => post(`/__debug/redirect?host=${from.slice(7)}&to=${encodeURIComponent(to)}`);
  await Promise.all(fronts);
  // Plakate von TMDB kommen vom Testserver: nichts geht ins Netz
  const film = [...items.values()].find((i) => i.Name === 'Velocity');
  ctx.win.webContents.session.webRequest.onBeforeRequest({ urls: ['https://image.tmdb.org/*'] }, (_details, cb) => cb({ redirectURL: `${BASE}/Items/${film.Id}/Images/Primary` }));

  ctx.win.setContentSize(1440, 900);
  await ctx.wait(400);
  // Der Minutentakt der offenen App (notices.js, app.js) laesst sich ausloesen, statt eine Minute auf ihn zu warten; ab dem ersten Neustart
  const dbg = ctx.win.webContents.debugger;
  dbg.attach('1.3');
  await dbg.sendCommand('Page.enable');
  await dbg.sendCommand('Page.addScriptToEvaluateOnNewDocument', {
    source: `(() => {
      const every = window.setInterval;
      window.__minute = [];
      window.setInterval = (fn, ms, ...rest) => (ms === 60000 && window.__minute.push(fn), every(fn, ms, ...rest));
    })()`
  });
  const minute = () => ctx.run(`window.__minute.map((tick) => void tick()).length`);
  const waitFor = async (js, ms = 8000, step = 40) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(step);
    }
    return false;
  };
  const until = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (!fn() && Date.now() < end) await ctx.wait(40);
    return !!fn();
  };
  const STANDS = `!!document.querySelector('.home .rows > [data-row]')`; // die fertigen Reihen tragen ihre Kennung, das Ladegeruest davor nicht
  const MINE = `document.querySelector('.home .rows > [data-row=myRequests]:not([hidden])')`;
  const TOPS = `document.querySelectorAll('.home .top10-row:not(.loading)').length`;
  /** Die Reihen der Startseite in ihrer Folge und die Karten der Anfragen, so weit der Nutzer sie sieht und bedient (ohne Klassen und Auftritt). */
  const look = () =>
    ctx.run(`(() => {
      const mine = ${MINE};
      return {
        order: [...document.querySelectorAll('.home .rows > [data-row]:not([hidden])')].map((r) => r.dataset.row),
        mark: mine?.dataset.mark ?? '',
        cards: mine && [...mine.querySelectorAll('.my-request')].map((c) => ({ label: c.getAttribute('aria-label'), html: c.outerHTML.replace(/ (?:class|style|aria-busy)="[^"]*"/g, '') })),
        settled: !!mine && [...mine.querySelectorAll('.my-request')].every((c) => c.classList.contains('settled') && getComputedStyle(c).animationName === 'none')
      };
    })()`);
  const labels = (x) => JSON.stringify(x.cards?.map((c) => c.label) ?? null);
  const markMine = () => ctx.run(`void (${MINE}.dataset.mark = 'gemerkt')`);
  const stored = () => ctx.run(`localStorage.getItem('jc:my-requests')`);
  const seerrNow = () => ctx.run(`import('./js/connection.js').then((m) => m.seerrState())`);
  const waitSeerr = async (want, ms = 8000) => {
    const end = Date.now() + ms;
    while ((await seerrNow()) !== want && Date.now() < end) await ctx.wait(40);
    return (await seerrNow()) === want;
  };
  const recheck = () => ctx.run(`import('./js/connection.js').then((m) => m.runConnectionCheck()).then(() => null)`); // wie die Rueckkehr in die App
  /** Aufnahme der Reihen unter "Als Naechstes" (dort steht "Meine Anfragen"), danach steht die Seite wieder oben. */
  const shoot = async (name) => {
    const scroll = (js) => ctx.run(`document.querySelector('#view').${js}`);
    await scroll(`scrollBy({ top: document.querySelector('.home .rows > [data-row=nextUp]').getBoundingClientRect().top - 120, behavior: 'instant' })`);
    await ctx.wait(700);
    await ctx.capture(path.join(out, name));
    await scroll(`scrollTo({ top: 0, behavior: 'instant' })`);
  };
  const topFile = path.join(ctx.app.getPath('userData'), 'top10.json');
  /** Die Rangfolge in der Ablage ist eben erst geladen. */
  const topsFresh = () => fs.existsSync(topFile) && Date.now() - JSON.parse(fs.readFileSync(topFile, 'utf8')).loadedAt < 60000;
  /** Die gemerkte Rangfolge ist zwei Stunden alt: beim naechsten Start wird sie neu geholt. */
  const ageTops = () => {
    const o = JSON.parse(fs.readFileSync(topFile, 'utf8'));
    o.loadedAt -= 2 * 3600 * 1000;
    fs.writeFileSync(topFile, JSON.stringify(o));
  };
  /** Alle bisherigen Sitzungen bei Seerr sind ungueltig. */
  const expire = () => (SEERR.sid = `mock-seerr-sid-${Date.now().toString(36)}`);
  const listAsked = () => state.log.filter((l) => l.at === 'seerr:GET /request').length;
  const trendAsked = () => state.log.filter((l) => l.at === 'seerr:GET /discover/trending').length;
  /** Merkt sich ab jetzt jeden Titel, der auf einer Karte von Seerr erscheint, und sei es nur fuer einen Augenblick. */
  const WATCH = `(() => {
    window.__seen = [];
    const look = () => {
      for (const c of document.querySelectorAll('.home .my-request .l1, .home .top10-row .t10-card:not(.ph) .l1')) if (!window.__seen.includes(c.textContent)) window.__seen.push(c.textContent);
    };
    look();
    new MutationObserver(look).observe(document, { childList: true, subtree: true });
  })()`;
  /** Wie ein Neustart der App (top-ten-start.js). stands: worauf gewartet wird; watch: von Anfang an mitschreiben, was auf den Karten steht. */
  const restart = async ({ stands = STANDS, watch = false } = {}) => {
    ctx.backend.switchServer(ctx.config.data.activeServerId);
    state.log.length = 0;
    await ctx.run('window.__old = true');
    if (watch) ctx.win.webContents.once('dom-ready', () => ctx.win.webContents.executeJavaScript(WATCH));
    ctx.win.webContents.reload();
    return waitFor(`!window.__old && ${stands}`, 15000);
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    return waitFor(ready, 9000);
  };
  const type = (sel, value) => ctx.run(`(() => { const i = document.querySelector(${JSON.stringify(sel)}); i.value = ${JSON.stringify(value)}; i.dispatchEvent(new Event('input', { bubbles: true })); })()`);
  const clickText = (sel, text) => ctx.run(`[...document.querySelectorAll(${JSON.stringify(sel)})].find((b) => b.innerText.includes(${JSON.stringify(text)}))?.click()`);
  const rowState = (want) => `document.querySelector('.settings-panel .status-row')?.dataset.state === '${want}'`;
  /** Bei Seerr neu anmelden wie der Nutzer: Einstellungen > Seerr, Konto und Passwort. */
  const signIn = async (user = 'demo') => {
    await go('#/settings/seerr', rowState('unauthorized'));
    await type('.settings-panel input[autocomplete=username]', user);
    await type('.settings-panel input[type=password]', 'demo');
    await clickText('.settings-panel [data-action="seerr-password"]', 'Mit Passwort anmelden');
    return waitFor(rowState('connected'), 8000);
  };
  const home = (ready) => go('#/home', `${STANDS} && ${ready}`);

  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false }, home: { hidden: ['trending', ...window.JCHomeRows.DISCOVER_ROWS] } })`);
  await post('/__debug/requests?count=4&open=2&by=1&status=2'); // 90001 und 90002 warten, 90003 und 90004 sind genehmigt; die juengste steht vorn
  SEERR.named.set('movie:90004', { title: 'Der lange Winter', year: 2023, posterPath: '/winterplakat01.jpg' });
  await ctx.run(`window.jc.seerrConnect({ url: '${SEERR_URL}', username: 'demo', password: 'demo' })`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await waitFor(`!!${MINE} && ${TOPS} === 2`, 12000);
  await ctx.wait(500);
  const first = await look();

  // ---------- Die Ablage ----------
  const text = (await stored()) ?? '';
  const saved = JSON.parse(text || 'null');
  check('Die geladenen Anfragen liegen in der Ablage, als Besitzer eine Pruefsumme', saved?.list.length === 4 && /^[0-9a-f]{12}$/.test(saved.owner) && Object.keys(saved).sort().join() === 'list,owner', JSON.stringify({ owner: saved?.owner, n: saved?.list.length }));
  check('...je Anfrage nur, was die Karte zeigt', saved?.list.every((r) => Object.keys(r.req).every((k) => ['id', 'status', 'is4k', 'mediaType', 'tmdbId', 'mediaStatus', 'seasons', 'readySeasons'].includes(k)) && Object.keys(r.media).every((k) => ['title', 'year', 'posterPath'].includes(k))), JSON.stringify(saved?.list[0]));
  check('...keine Adresse, kein Name, kein Zugang', !!text && !/127\.0\.0\.1|localhost|demo|token|cookie|connect\.sid|mock-seerr/i.test(text), `${text.length} Zeichen`);

  // ---------- Neustart, Seerr antwortet noch auf nichts ----------
  hold();
  await restart();
  const startA = await look(); // gleich nach dem ersten Aufbau
  const checking = await seerrNow();
  check('Nach dem Start steht die Reihe beim ersten Aufbau da, bevor Seerr auf irgendetwas geantwortet hat', startA.cards?.length === 4 && checking === 'checking' && listAsked() === 0, JSON.stringify({ karten: startA.cards?.length, stand: checking, abfragen: listAsked() }));
  check('...an ihrem Platz: alle Reihen in derselben Folge wie vorher', JSON.stringify(startA.order) === JSON.stringify(first.order) && startA.order.includes('myRequests'), JSON.stringify(startA.order));
  check('...und ihre Karten sind dieselben wie frisch geladen (Plakat, Titel, Jahr, Stand als Tag, Beschriftung, Ziel)', JSON.stringify(startA.cards) === JSON.stringify(first.cards) && /Der lange Winter, 2023 · Film/.test(startA.cards[0].label) && startA.cards[0].html.includes('winterplakat01.jpg'), labels(startA));
  await markMine();
  await shoot('MR-01-start-aus-der-ablage.png');

  // Eine Karte aus der Ablage oeffnet ihren Titel, mit dem, was sie schon weiss
  await ctx.run(`${MINE}.querySelector('.my-request').click()`);
  const opened = await waitFor(`location.hash === '#/seerr/movie/90004' && /Der lange Winter/.test(document.querySelector('.seerr-page')?.textContent ?? '')`, 6000);
  check('Ein Klick auf eine gemerkte Karte oeffnet ihren Titel', opened, await ctx.run('location.hash'));
  await ctx.run('history.back()');
  await waitFor(`!!${MINE}`, 5000);

  // ---------- Seerr antwortet, nichts hat sich geaendert ----------
  release();
  await waitSeerr('connected');
  await until(() => listAsked() >= 1);
  await ctx.wait(900);
  const afterA = await look();
  check('Unveraenderte Antwort: die Reihe bleibt unberuehrt stehen (kein Tausch, nichts flackert)', listAsked() >= 1 && afterA.mark === 'gemerkt' && JSON.stringify(afterA.cards) === JSON.stringify(first.cards), JSON.stringify({ abfragen: listAsked(), mark: afterA.mark }));

  // ---------- Ein Titel kommt gerade nicht ----------
  SEERR.detailsError = 90004;
  await restart();
  await markMine();
  await until(() => state.log.some((l) => l.at === 'seerr:GET /movie/90004'));
  await ctx.wait(600);
  const poor = await look();
  check('Die Angaben eines Titels kommen gerade nicht: seine Karte behaelt die gemerkten', poor.mark === 'gemerkt' && JSON.stringify(poor.cards) === JSON.stringify(first.cards) && (await stored()) === text, JSON.stringify({ mark: poor.mark, karte: poor.cards?.[0].label }));
  await ctx.run(`localStorage.removeItem('jc:my-requests')`);
  await restart();
  await waitFor(`!!${MINE}`, 8000);
  await ctx.wait(300);
  const holey = await stored();
  SEERR.detailsError = null;
  check('...ist davon nichts gemerkt, steht sie ohne Titel da, und die unvollstaendige Liste kommt nicht in die Ablage', holey === null && /^Film, Film, In Bearbeitung$/.test((await look()).cards?.[0].label ?? ''), JSON.stringify({ karte: (await look()).cards?.[0].label, ablage: holey }));

  // ---------- Verbunden mit einer aelteren Version: die Nummer des Kontos ist noch nicht gemerkt ----------
  delete ctx.config.data.servers[0].seerr.userId;
  await restart();
  const learned = await until(() => ctx.config.data.servers[0].seerr.userId === 1);
  await waitFor(`localStorage.getItem('jc:my-requests') !== null`, 5000);
  check('Ein Profil aus einer aelteren Version: die Nummer kommt mit der ersten Pruefung, danach liegt die Liste in der Ablage', learned && (await stored()) === text, JSON.stringify({ learned, gleich: (await stored()) === text }));

  // ---------- Der Stand hat sich seither geaendert ----------
  await post('/__debug/media?tmdb=90004&status=5');
  await post('/__debug/request?id=4&status=5');
  hold();
  await restart();
  const startB = await look();
  await markMine();
  release();
  const swapped = await waitFor(`!!${MINE} && ${MINE}.dataset.mark !== 'gemerkt'`, 8000);
  await ctx.wait(100);
  const afterB = await look();
  check('Geaenderter Stand: erst der gemerkte, dann der neue an derselben Stelle', JSON.stringify(startB.cards) === JSON.stringify(first.cards) && swapped && /Verfügbar$/.test(afterB.cards?.[0].label ?? '') && !/Verfügbar$/.test(startB.cards?.[0].label ?? '') && JSON.stringify(afterB.order) === JSON.stringify(startB.order), JSON.stringify({ vorher: startB.cards?.[0].label, nachher: afterB.cards?.[0].label }));
  check('...ohne dass die Karten neu einsteigen', afterB.settled, String(afterB.settled));

  // ---------- Eine andere Sprache ----------
  const speak = async (language) => {
    await ctx.run(`document.querySelector('.home').__old = true; import('./js/state.js').then((m) => m.updateSettings({ language: '${language}' })).then(() => void document.dispatchEvent(new CustomEvent('relocalize')))`);
    await waitFor(`[...document.querySelectorAll('.home')].some((x) => !x.__old && x.querySelector('.rows > [data-row]'))`);
    return ctx.run(`(() => { const x = [...document.querySelectorAll('.home')].find((x) => !x.__old); return x?.querySelector('.rows > [data-row=myRequests]:not([hidden])')?.querySelectorAll('.my-request').length ?? 0; })()`);
  };
  await post('/__debug/delay?requests=hold');
  const spoken = { en: await speak('en'), de: await speak('de') };
  check('Die Titel nennt Seerr in der Sprache der App: in einer anderen steht nichts Gemerktes da, zurueck in der ersten wieder', spoken.en === 0 && spoken.de === 4, JSON.stringify(spoken));
  await post('/__debug/delay?requests=0');

  // ---------- Seerr nicht erreichbar, spaeter wieder da ----------
  SEERR.mode = 'down';
  fs.rmSync(topFile, { force: true }); // keine gemerkten Top 10: nach dem Ausfall muessen auch sie von selbst kommen
  await restart();
  const startC = await look();
  await markMine();
  const down = await waitSeerr('unreachable');
  await ctx.wait(600);
  const afterC = await look();
  check('Seerr antwortet beim Start nicht: die gemerkte Reihe steht da und bleibt unberuehrt stehen', startC.cards?.length === 4 && down && afterC.mark === 'gemerkt' && JSON.stringify(afterC.cards) === JSON.stringify(startC.cards), JSON.stringify({ stand: await seerrNow(), karten: afterC.cards?.length, mark: afterC.mark }));
  check('...ohne Gemerktes gibt es keine Top 10 und keine Platzhalter dafuer', !afterC.order.some((id) => /^top/i.test(id)) && (await ctx.run(`document.querySelectorAll('.home .top10-row').length`)) === 0, JSON.stringify(afterC.order));
  await shoot('MR-02-seerr-nicht-erreichbar.png');
  await post('/__debug/request?id=3&status=3');
  SEERR.mode = 'ok';
  await ctx.run(`void (document.querySelector('.home').__same = true)`);
  const ticks = await minute();
  const caughtUp = await waitFor(`${TOPS} === 2 && /Abgelehnt/.test(${MINE}?.textContent ?? '')`, 8000);
  check('Seerr antwortet wieder: der Minutentakt bemerkt es, und die Startseite holt Anfragen und Top 10 nach, ohne neu zu entstehen', ticks === 2 && caughtUp && (await ctx.run(`document.querySelector('.home').__same === true`)), JSON.stringify({ ticks, top10: await ctx.run(TOPS), karten: labels(await look()) }));

  // Ein kurzer Ausfall mitten in der Arbeit: die Listen sind eben erst geladen (seerr-rows.js TTL_MS), es bewegt sich nichts
  SEERR.mode = 'down';
  await markMine();
  await recheck();
  const down2 = await waitSeerr('unreachable');
  await ctx.wait(300);
  const during = await look();
  SEERR.mode = 'ok';
  await recheck();
  await waitSeerr('connected');
  await ctx.wait(900);
  const afterwards = await look();
  check('Ein kurzer Ausfall, waehrend die Startseite steht: alle Reihen bleiben unberuehrt, auch nach der Rueckkehr', down2 && [during, afterwards].every((x) => x.mark === 'gemerkt' && JSON.stringify(x.order) === JSON.stringify(first.order)), JSON.stringify({ marken: [during.mark, afterwards.mark], reihen: [during.order.length, afterwards.order.length] }));

  // ---------- Start unterwegs: die benutzte Adresse nimmt an und antwortet nicht, nach der Frist gilt die andere ----------
  await ctx.run(`window.jc.seerrSetAlternate({ url: 'http://127.0.0.1:${SEERR_NEXT}' }).then(() => null)`);
  for (const [silent, saved] of [[SEERR_PORT, false], [SEERR_NEXT, true]]) { // die zuletzt benutzte ist beim zweiten Mal schon die andere
    if (saved) ageTops();
    else fs.rmSync(topFile, { force: true });
    hold(silent);
    await restart();
    const over = await waitSeerr('connected', 20000);
    await ctx.wait(400);
    const before = { merkliste: state.log.filter((l) => l.at === 'seerr:GET /discover/watchlist').length, trend: trendAsked(), reihen: await ctx.run(TOPS), platzhalter: await ctx.run(`document.querySelectorAll('.home .top10-row.loading').length`) };
    release({ dead: true }); // erst jetzt scheitert, was noch an die schweigende ging
    const came = (await until(topsFresh, 6000)) && (await waitFor(`${TOPS} === 2`, 2000));
    check(`Die Adresse, unter der die Top 10 gefragt waren, schweigt, die andere antwortet (${saved ? 'alte Rangfolge gemerkt' : 'nichts gemerkt'}): die uebrigen Reihen fragen mit dem Wechsel dort, die Top 10 kommen von dort nach`, over && before.merkliste >= 1 && before.trend === 0 && before.reihen === (saved ? 2 : 0) && before.platzhalter === (saved ? 0 : 2) && came, JSON.stringify({ over, vorher: before, nachher: { trend: trendAsked(), reihen: await ctx.run(TOPS), frisch: topsFresh() } }));
    release();
  }
  await ctx.run(`window.jc.seerrSetAlternate({ url: '' }).then(() => null)`);

  // ---------- Keine Anfragen mehr ----------
  for (const r of SEERR.requests) r.deleted = true;
  hold();
  await restart();
  const startD = await look();
  release();
  const gone = await waitFor(`!${MINE}`, 8000);
  await until(() => listAsked() >= 1);
  await ctx.wait(200);
  check('Alle Anfragen sind fort: erst die gemerkte Reihe, dann keine; auch "keine" ist gemerkt', startD.cards?.length === 4 && gone && JSON.parse((await stored()) ?? '{}').list?.length === 0, String(await stored()));
  hold();
  await restart();
  const startE = await look();
  check('...der naechste Start zeigt weder die Reihe noch einen Platzhalter', startE.cards === null && !(await ctx.run(`!!document.querySelector('.home .rows .skeleton')`)), JSON.stringify(startE.order));
  for (const r of SEERR.requests) r.deleted = false;
  release();
  await waitFor(`!!${MINE}`, 8000);
  await ctx.wait(400);

  // ---------- Anmeldung abgelaufen ----------
  const beforeExpiry = await stored();
  hold();
  await restart();
  const startF = await look();
  expire();
  release();
  const NOTHING = `!${MINE} && document.querySelectorAll('.home .top10-row').length === 0`;
  const cleared = await waitFor(NOTHING, 8000);
  check('Die Anmeldung ist abgelaufen: die gemerkten Reihen von Seerr gehen, auch die Top 10', startF.cards?.length === 4 && startF.order.length === first.order.length && cleared && (await seerrNow()) === 'unauthorized', JSON.stringify({ stand: await seerrNow(), order: (await look()).order }));
  check('...die Ablagen bleiben liegen', !!beforeExpiry && (await stored()) === beforeExpiry && fs.existsSync(topFile));
  await restart({ stands: `${STANDS}` });
  await waitSeerr('unauthorized');
  await ctx.wait(300);
  check('...und beim naechsten Start steht davon nichts da, sobald die Ablehnung feststeht', (await look()).cards === null && (await ctx.run(`document.querySelectorAll('.home .top10-row').length`)) === 0);
  const refusedAgain = await speak('de'); // die Startseite entsteht neu, waehrend die Ablehnung schon feststeht
  check('...auch auf einer neu aufgebauten Startseite nicht, nicht einmal kurz', refusedAgain === 0 && !!(await stored()) && (await ctx.run(`document.querySelectorAll('.home .top10-row').length`)) === 0, String(refusedAgain));

  // Sie laeuft ab, waehrend die Startseite steht: erst eine abgelehnte Abfrage zeigt es
  await signIn();
  await home(`!!${MINE} && ${TOPS} === 2`);
  await ctx.wait(400);
  expire();
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`); // wie nach einer Anfrage auf einer anderen Seite: die Reihen laden neu
  const noticed = await waitFor(NOTHING, 6000);
  check('Die Anmeldung laeuft ab, waehrend die Startseite steht: mit der ersten abgelehnten Abfrage gehen die Reihen', noticed && (await seerrNow()) === 'unauthorized' && !!(await stored()), JSON.stringify({ stand: await seerrNow(), order: (await look()).order }));

  // Sie laeuft ab, waehrend Top 10 und Anfragen noch unterwegs sind: ihre Antworten kommen danach
  await signIn();
  await home(`!!${MINE} && ${TOPS} === 2`);
  ageTops();
  SEERR.trendingDelay = 1500;
  await post('/__debug/delay?requests=hold');
  await restart();
  await until(() => listAsked() >= 1 && trendAsked() >= 1);
  const underway = await look();
  expire();
  await recheck();
  await waitSeerr('unauthorized');
  const emptied = await ctx.run(NOTHING);
  await post('/__debug/delay?requests=0');
  await ctx.wait(2200);
  SEERR.trendingDelay = 0;
  check('Die Anmeldung laeuft ab, waehrend Antworten unterwegs sind: die Reihen gehen, und die spaeten Antworten bringen sie nicht zurueck', underway.cards?.length === 4 && underway.order.length === first.order.length && emptied && (await ctx.run(NOTHING)), JSON.stringify({ emptied, danach: (await look()).order }));

  check('Neu angemeldet mit demselben Konto', await signIn(), await ctx.run(`document.querySelector('.settings-panel')?.innerText ?? ''`));
  await post('/__debug/delay?requests=hold');
  await home(`!!${MINE}`);
  const startG = await look();
  check('...die Startseite zeigt gleich wieder die gemerkte Reihe, bevor die Liste neu da ist', startG.cards?.length === 4, labels(startG));

  // ---------- Fremdes Konto, waehrend die Startseite steht und Antworten noch unterwegs sind ----------
  const old = JSON.parse(await ctx.run(`JSON.stringify([...document.querySelectorAll('.home .my-request .l1, .home .top10-row .t10-card:not(.ph) .l1')].map((x) => x.textContent))`));
  SEERR.trendingDelay = 1500;
  ageTops(); // die Rangfolge wird neu geholt und ist noch unterwegs
  await restart();
  await until(() => listAsked() >= 1 && trendAsked() >= 1);
  const startH = await look();
  await ctx.run(`import('./js/state.js').then(({ state }) => {
    document.querySelector('.home').__old = true;
    window.__then = null;
    document.addEventListener('connection-state', () => {
      if (window.__then || state.connection?.seerr?.state !== 'unauthorized') return;
      window.__then = { saved: localStorage.getItem('jc:my-requests'), rows: document.querySelectorAll('.home .rows > :is(.seerr-row, .top10-row)').length };
      ${WATCH};
    });
  }).then(() => null)`);
  SEERR.identity = 'fremdes-konto-0001';
  await recheck();
  await waitSeerr('unauthorized');
  const then = await ctx.run('window.__then');
  check('Seerr meldet ein fremdes Konto, waehrend die Startseite steht: im selben Schritt sind die Ablagen leer und seine Reihen fort', startH.cards?.length === 4 && startH.order.length === first.order.length && then?.saved === null && then.rows === 0 && !fs.existsSync(topFile), JSON.stringify({ then, top10: fs.existsSync(topFile) }));
  const rebuilt = await waitFor(`!!document.querySelector('.home .rows > [data-row]') && [...document.querySelectorAll('.home')].every((x) => !x.__old)`, 8000);
  await post('/__debug/delay?requests=0'); // die Antworten von davor kommen jetzt
  await ctx.wait(2200);
  const seen = await ctx.run('window.__seen');
  check('...die Startseite entsteht neu, und was noch unterwegs war, bringt keine Karte zurueck', rebuilt && old.length >= 13 && seen.length === 0 && (await stored()) === null && !fs.existsSync(topFile), JSON.stringify({ neu: rebuilt, vorher: old.length, danach: seen, ablage: await stored() }));
  await shoot('MR-03-fremdes-konto.png');
  await ctx.run(`document.querySelector('.home').__old = true`);
  await recheck();
  await ctx.wait(600);
  check('...einmal, nicht bei jeder Pruefung', await ctx.run(`document.querySelector('.home').__old === true`));

  // ---------- Fremdes Konto (andere Nummer), waehrend die Startseite noch laedt ----------
  const topPlaces = () => ctx.run(`[...document.querySelectorAll('.home .top10-row')].map((r) => r.classList.contains('loading')).join()`);
  SEERR.identity = null;
  await signIn();
  await home('true');
  const places = await topPlaces();
  check('Danach neu angemeldet: auch die Top 10 beginnen von vorn (Platzhalter statt der Rangfolge von vorhin)', places === 'true,true', places);
  SEERR.trendingDelay = 0;
  await waitFor(`!!${MINE} && ${TOPS} === 2`, 9000);
  await ctx.wait(400);
  const refilled = [!!(await stored()), fs.existsSync(topFile)];
  SEERR.userId = 7; // dasselbe Jellyfin-Konto, bei Seerr ein anderer Benutzer
  state.delays.items = 2500; // die Mediathek braucht noch, Seerr antwortet erst, wenn die Startseite ihr Gemerktes schon gelesen hat
  hold();
  await restart({ stands: `!!document.querySelector('.home .rows > *')`, watch: true });
  await ctx.wait(400);
  const untouched = !!(await stored());
  release();
  await waitFor(`localStorage.getItem('jc:my-requests') === null`);
  const loading = untouched && !(await ctx.run(STANDS));
  await waitFor(STANDS, 12000);
  state.delays.items = 0;
  await ctx.wait(1200);
  const seen2 = await ctx.run('window.__seen');
  check('Seerr meldet dasselbe Jellyfin-Konto unter einer anderen Nummer, waehrend die Startseite noch laedt: alles Gemerkte ist fort, keine Karte erscheint', refilled.every(Boolean) && loading && (await seerrNow()) === 'unauthorized' && seen2.length === 0 && (await stored()) === null && !fs.existsSync(topFile), JSON.stringify({ refilled, loading, stand: await seerrNow(), seen2 }));

  // ---------- Fremdes Konto, waehrend die Einstellungen offen sind ----------
  await post('/__debug/requests?count=1&open=1&by=7');
  SEERR.trendingDelay = 1500;
  await signIn();
  await home('true');
  const places2 = await topPlaces();
  check('...und nichts davon kommt nach der neuen Anmeldung wieder', places2 === 'true,true', places2);
  SEERR.trendingDelay = 0;
  await waitFor(`${MINE}?.querySelectorAll('.my-request').length === 1`, 9000);
  await ctx.wait(300);
  const seven = labels(await look());
  await ctx.run(`document.querySelector('.home').__old = true`);
  await go('#/settings/seerr', rowState('connected'));
  await ctx.run(`document.querySelector('.settings-panel').__same = true`);
  SEERR.userId = 1;
  await clickText('.settings-panel .link-row', 'Erneut prüfen');
  await waitFor(rowState('unauthorized'), 6000);
  check('In den Einstellungen bemerkt: sie bleiben stehen und nennen den Grund, die Ablage ist leer', /90005/.test(seven) && (await ctx.run(`location.hash === '#/settings/seerr' && document.querySelector('.settings-panel').__same === true && /ein anderes Konto gemeldet/.test(document.querySelector('.settings-panel').innerText)`)) && (await stored()) === null, JSON.stringify({ seven, ablage: await stored() }));
  await home('true');
  await ctx.wait(500);
  check('...und die verlassene Startseite ist neu, ohne eine Karte des anderen Kontos', await ctx.run(`document.querySelector('.home').__old !== true && !${MINE}`));

  // ---------- Fremdes Konto, nachdem Seerr beim Start nicht geantwortet hat ----------
  await signIn();
  await home(`${MINE}?.querySelectorAll('.my-request').length === 4 && ${TOPS} === 2`);
  await ctx.wait(300);
  SEERR.mode = 'down';
  await restart();
  await waitSeerr('unreachable');
  const startK = await look();
  SEERR.mode = 'ok';
  SEERR.identity = 'fremdes-konto-0001';
  await minute();
  const left = await waitFor(NOTHING, 6000);
  check('Seerr antwortete beim Start nicht und meldet dann ein fremdes Konto: der Minutentakt bemerkt es, und alles Gemerkte ist fort', startK.cards?.length === 4 && left && (await seerrNow()) === 'unauthorized' && (await stored()) === null && !fs.existsSync(topFile), JSON.stringify({ karten: startK.cards?.length, stand: await seerrNow(), order: (await look()).order, ablage: await stored(), top10: fs.existsSync(topFile) }));
  SEERR.identity = null;

  // ---------- Neu angemeldet mit einem anderen Konto, Trennen ----------
  await signIn();
  await home(`${MINE}?.querySelectorAll('.my-request').length === 4`);
  await ctx.wait(300);
  const mineAgain = !!(await stored());
  await post('/__debug/requests?count=1&open=1&by=2');
  expire();
  await recheck();
  await waitSeerr('unauthorized');
  const kept = await stored();
  const other = await signIn('demo2');
  check('Neu angemeldet mit einem anderen Konto: die Ablage ist leer', mineAgain && !!kept && other && (await stored()) === null, String(await stored()));
  await home(`${MINE}?.querySelectorAll('.my-request').length === 1`);
  await ctx.wait(300);
  const two = await stored();
  check('...danach liegen die Anfragen des neuen darin', JSON.parse(two ?? '{}').list?.length === 1 && JSON.parse(two).owner !== JSON.parse(kept).owner, String(two));
  await go('#/settings/seerr', rowState('connected'));
  await clickText('.settings-panel .link-row.danger', 'Trennen');
  await waitFor(`!!document.querySelector('.mdl')`, 3000);
  await clickText('.mdl .btn', 'Trennen');
  await waitFor(`!document.querySelector('.settings-panel .status-row')`, 5000);
  check('Seerr getrennt: die Ablage ist leer', !!two && (await stored()) === null && !ctx.config.getSeerr(), String(await stored()));

  // ---------- Beide Server ziehen um: die Ablage gehoert weiter demselben Konto ----------
  await ctx.run(`window.jc.seerrConnect({ url: '${SEERR_URL}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await home(`${MINE}?.querySelectorAll('.my-request').length === 4`);
  await ctx.wait(400);
  const profile = ctx.config.data.activeServerId;
  await post('/__debug/delay?requests=hold'); // keine neue Liste: was danach dasteht, kommt aus der Ablage von vorher
  await redirect(BASE, ALT);
  await redirect(SEERR_URL, `http://127.0.0.1:${SEERR_NEXT}`);
  await restart();
  const moved = await until(() => ctx.config.data.activeServerId !== profile && ctx.config.getSeerr()?.url.endsWith(`:${SEERR_NEXT}`), 12000);
  await ctx.wait(400);
  await restart();
  const startI = await look();
  check('Server und Seerr sind umgezogen: nach dem naechsten Start steht die gemerkte Reihe weiter da', moved && startI.cards?.length === 4, JSON.stringify({ moved, karten: startI.cards?.length, seerr: ctx.config.getSeerr()?.url }));
  await post('/__debug/delay?requests=0');

  // ---------- Abmelden, waehrend der Server umzieht ----------
  await post('/__debug/redirect?clear=1');
  await waitSeerr('connected');
  await ctx.wait(600);
  const before = ctx.config.data.activeServerId;
  await go('#/settings/account', `[...document.querySelectorAll('.settings-panel .link-row')].some((b) => /Abmelden/.test(b.innerText))`);
  await clickText('.settings-panel .link-row.danger', 'Abmelden');
  await waitFor(`!!document.querySelector('.mdl')`, 3000);
  await redirect(ALT, BASE);
  await ctx.run(`import('./js/api.js').then((m) => m.api.getResume(1)).then(() => null, () => null)`); // die naechste Anfrage findet den Server unter seiner neuen Adresse
  const renamed = await until(() => ctx.config.data.activeServerId !== before, 8000);
  await ctx.wait(300);
  const filled = !!(await stored());
  await clickText('.mdl .btn', 'Abmelden');
  const out0 = await waitFor(`!!document.querySelector('.login')`, 8000);
  check('Der Server zieht um, solange "Abmelden?" offen ist: die Antwort meldet dasselbe Profil ab', renamed && out0 && ctx.config.data.servers.length === 0, JSON.stringify({ umgezogen: renamed, anmeldung: out0, profile: ctx.config.data.servers.length }));
  check('Abgemeldet: die Ablage ist leer (vorher gefuellt)', filled && (await stored()) === null, JSON.stringify({ filled, ablage: await stored() }));

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  release();
  for (const front of await Promise.all(fronts)) front.close();
  server.close();
  if (fail) process.exitCode = 1;
};
