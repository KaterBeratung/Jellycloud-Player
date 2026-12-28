// Zweite (externe) Adresse fuer Server und Seerr (Plan-Apple-B114 P5, Apple-App 113.8/113.9/113.11), mit dem Mock-Server auf Port 8958:
//  - Die interne Adresse geaendert (derselbe Server): das Profil bleibt fuer die Oberflaeche dasselbe, seine Verbindung wird dort neu geprueft
//  - Die Adresse leitet inzwischen zu einem anderen Rechner um (seit 1.2.135 geht dorthin keine Anmeldung mit): das Ziel tritt still an ihre Stelle, beim Start,
//    mitten in der App und nach einer Wiedergabe, und was man aendert, kommt an; eine neue Anmeldung unter der alten Adresse legt kein zweites Profil an
//  - Profil bearbeiten: Felder als Zeilen der Karte (Name, Interne Adresse, Externe Adresse "Optional"); Fehler der zweiten Adresse (dieselbe Adresse, ein anderer
//    Server, keine Antwort) markieren das Feld
//  - Gespeichert: "Verbunden über" beim aktiven Profil; faellt die interne Adresse aus (Wechsel des Netzes), wechselt die App zur externen (127.0.0.1 faellt
//    am Mock aus, localhost bleibt), die Seiten laden darueber; ist die interne wieder da, geht es still zurueck
//  - Faellt sie mitten in der App aus, wechselt die App von selbst, und was man gerade tut, bleibt: der Platz in einer Liste, ein angefangener Name; antwortete
//    zuerst keine, sieht "Erneut versuchen" gleich nach. Wacht der Server nur langsam auf, nennt kein Hinweis das Hin und Her
//  - Antwortet dort ein anderer Server, bleibt man angemeldet und die App nimmt die externe; antwortet auch dort ein anderer, sagt es die Seite, ebenso beim Start
//    der App
//  - Wechselt das Netz waehrend der Wiedergabe, bleibt die Adresse, bis der Player zu ist
//  - Entfernt, waehrend sie benutzt wird: zurueck auf die interne
//  - Seerr: interne und externe Adresse schon beim Verbinden; verbunden "Verbindung" mit "Verbunden über" und "Zweite Adresse"; ein Ausfall wechselt auch Seerr;
//    laeuft dabei die Anmeldung ab, erneuert sie sich dort, wo Seerr gerade antwortet
//  - "In Seerr oeffnen" (seit 1.2.113) nimmt die Adresse, die gerade antwortet, auch wenn sie bei offener Seite wechselt (kein echter Browser)
//  - Faellt die interne Adresse aus und gelten die Anmeldungen nicht mehr, sagt es die externe: "Anmeldung abgelaufen" bei Seerr, die Anmeldung am Server;
//    sie heisst dann "Erneut anmelden", und der Grund steht in der Maske, bis man es versucht; ein Hinweis von vorher geht mit der Seite
//  - Leiten beide Dienste auf einmal um, waehrend die App laeuft (derselbe Rechner, anderer Anschluss): auch Seerr bleibt verbunden, und die offenen Anfragen
//    behalten ihre Titel. Fuehrt die Adresse von Seerr zu einem anderen Rechner, geht seine Sitzung nicht mit: Einstellungen, Suche und die Seite eines Titels
//    bitten um die Anmeldung. Ohne Passwort verbindet sich Seerr auch dann mit einem Klick, wenn der Server inzwischen umgezogen ist. Die neue Adresse von Seerr
//    gilt auch, wenn das Profil waehrend der Pruefung schon seine neue Kennung bekam
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/second-address.js
const path = require('node:path');
const http = require('node:http');
const { shell } = require('electron');
const { server, state, items } = require('../mock-server');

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
  const PORT = 8958;
  const BASE = `http://127.0.0.1:${PORT}`;
  const ALT = `http://localhost:${PORT}`;
  await new Promise((r) => server.listen(PORT, '127.0.0.1', r));
  // Ein anderer Jellyfin-Server (eigene Kennung) fuer "Unter dieser Adresse antwortet ein anderer Server"
  const other = http.createServer((req, res) => {
    res.writeHead(req.url.startsWith('/System/Info/Public') ? 200 : 401, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ Id: 'anderer-server', ServerName: 'Fremd', Version: '10.10.3' }));
  });
  await new Promise((r) => other.listen(PORT + 100, '127.0.0.1', r));
  // Die Steuerung geht auch, waehrend 127.0.0.1 "ausgefallen" ist (/__debug/ ist davon ausgenommen)
  const post = (p) =>
    new Promise((resolve) => {
      const r = http.request(`${BASE}${p}`, { method: 'POST', agent: false }, (res) => {
        res.resume();
        res.on('end', resolve);
      });
      r.on('error', (e) => {
        console.log(`Steuerung ${p}: ${e.message}`);
        resolve();
      });
      r.end();
    });
  const primaryDown = (on) => post(`/__debug/down?host=127.0.0.1:${PORT}&on=${on ? 1 : 0}`);
  const alternateDown = (on) => post(`/__debug/down?host=localhost:${PORT}&on=${on ? 1 : 0}`);
  /** Haelt den Takt der App an (connection.js: 10 s nach jeder Pruefung), damit nur der Klick etwas bewirkt; tools/shots/outage-return.js prueft ihn selbst. */
  const holdPulse = (on) => ctx.run(`(() => { const real = (window.__realTimeout ??= window.setTimeout); window.setTimeout = ${on} ? (fn, ms, ...rest) => (ms === 10000 ? 0 : real(fn, ms, ...rest)) : real; })()`);
  // Wechsel des Netzes, wie ihn der Hauptprozess meldet (watchNetwork in main.js, nur mit zweiter Adresse)
  const netChanged = () => ctx.win.webContents.send('net:changed');

  ctx.win.setContentSize(1280, 860);
  await ctx.wait(500);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const type = (sel, value) => ctx.run(`(() => { const f = document.querySelector(${JSON.stringify(sel)}); f.focus(); f.value = ${JSON.stringify(value)}; f.dispatchEvent(new Event('input', { bubbles: true })); })()`);
  const click = (sel) => ctx.run(`document.querySelector(${JSON.stringify(sel)})?.click()`);
  const clickText = (sel, re) => ctx.run(`[...document.querySelectorAll(${JSON.stringify(sel)})].find((e) => ${re}.test(e.textContent))?.click()`);
  const URL_FIELD = '.settings-panel .row-input[inputmode=url]:not([data-field])';
  const ALT_FIELD = '.settings-panel .row-input[data-field=alternate]';
  const SAVE = '.settings-panel .save-row .btn';
  const ERROR = `(document.querySelector('.settings-panel .save-row .form-error')?.textContent ?? '')`;
  const viaText = `(() => { const r = [...document.querySelectorAll('.settings-panel .info-row')].find((x) => x.querySelector('.setting-label')?.textContent === 'Verbunden über'); return r && !r.hidden ? r.querySelector('.info-value').textContent : ''; })()`;
  const mask = () =>
    ctx.run(`({ title: document.querySelector('.login .connect-sub')?.textContent, why: document.querySelector('.login .form-error')?.textContent, notice: document.querySelector('.notice-cap.in')?.textContent ?? '', focus: document.activeElement?.type })`);
  const server0 = () => ctx.config.data.servers.find((s) => s.id === ctx.config.data.activeServerId);
  const openEditor = async () => {
    await ctx.run(`location.hash = '#/settings/account'`);
    await waitFor(`!!document.querySelector('.settings-panel a.link-row')`, 4000);
    await click('.settings-panel a.link-row');
    return waitFor(`/profile=/.test(location.hash) && !!document.querySelector(${JSON.stringify(ALT_FIELD)})`, 4000);
  };
  const save = async (field, value) => {
    await type(field, value);
    await click(SAVE);
    await waitFor(`!document.querySelector(${JSON.stringify(SAVE)}).classList.contains('loading') && (document.querySelector(${JSON.stringify(SAVE)}).textContent === 'Gespeichert' || ${ERROR} !== '')`, 10000);
  };
  const saveAlternate = (value) => save(ALT_FIELD, value);

  // ---------- Anmeldung an der internen Adresse ----------
  await ctx.run(`window.jc.login({ url: ${JSON.stringify(BASE)}, username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  check('Angemeldet (interne Adresse 127.0.0.1)', await waitFor(`!!document.querySelector('.topbar') && !document.querySelector('.login')`, 12000));
  await ctx.wait(1200);

  // ---------- Interne Adresse geaendert: derselbe Server, dasselbe Profil ----------
  // Ein altes Profil hat die Kennung seines Servers noch nicht gemerkt: solange die bisherige Adresse nicht antwortet, zeigt die App seine Anmeldung nirgends
  await openEditor();
  const firstId = server0().id;
  server0().serverId = '';
  await primaryDown(true);
  await save(URL_FIELD, ALT);
  check('Andere Adresse, die bisherige antwortet nicht und ihr Server ist nicht gemerkt: nicht gespeichert, der Grund steht da', /bisherige Adresse antwortet gerade nicht/.test(await ctx.run(ERROR)) && server0().url === BASE, await ctx.run(ERROR));
  await ctx.wait(700); // die Seite blendet ein
  await ctx.capture(path.join(out, 'SA-00-profil-bisherige-adresse.png'));
  await primaryDown(false);
  await save(URL_FIELD, ALT);
  check('...antwortet sie wieder: gespeichert, das Profil bleibt angemeldet', server0().url === ALT && server0().id !== firstId && (await ctx.run(ERROR)) === '', JSON.stringify({ url: server0().url, err: await ctx.run(ERROR) }));
  await ctx.run(`location.hash = '#/settings/account'`);
  const CONNECTION = `[...document.querySelectorAll('.settings-panel .info-row')].find((r) => r.querySelector('.setting-label')?.textContent === 'Verbindung')?.querySelector('.info-value')?.textContent`;
  check('...unter Konto steht der Stand seiner Verbindung, nicht dauernd "Wird geprüft …"', await waitFor(`${CONNECTION} === 'Verbunden'`, 5000), await ctx.run(CONNECTION));
  const titlePage = `#/item/${[...items.values()].find((i) => i.Type === 'Movie').Id}`;
  await ctx.run(`location.hash = ${JSON.stringify(titlePage)}`);
  await waitFor(`!!document.querySelector('.detail .played-btn')`, 8000);
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'r', ctrlKey: true, shiftKey: true, bubbles: true, cancelable: true }))`);
  check('...und "Alles neu laden" ist kein Profilwechsel: die offene Seite bleibt', (await waitFor(`/Neu geladen/.test(document.querySelector('.notice-cap.in')?.textContent ?? '')`, 10000)) && (await ctx.run('location.hash')) === titlePage, await ctx.run('location.hash'));
  await openEditor();
  await save(URL_FIELD, BASE);
  check('(wieder die erste Adresse)', server0().id === firstId, await ctx.run(ERROR));

  // Wechsel der Adresse, wie ihn die Oberflaeche erfaehrt (connection.js: "address-changed")
  await ctx.run(`window.__addr = []; document.addEventListener('address-changed', (e) => window.__addr.push(e.detail))`);

  // ---------- Die gemerkte Adresse leitet inzwischen um ----------
  const until = async (fn, ms = 10000) => {
    const end = Date.now() + ms;
    while (!fn() && Date.now() < end) await ctx.wait(80);
    return fn();
  };
  // Mit 301, wie sie ein Proxy schickt: aufgehoben (backToFirst) gilt sie nicht weiter, obwohl Chromium sie sich merken wuerde
  const redirect = (from, to) => post(`/__debug/redirect?host=${from.slice(7)}&to=${encodeURIComponent(to)}`);
  const MEMORY = JSON.stringify({ remember: true, libraries: {} });
  const memoryOf = (id) => ctx.run(`localStorage.getItem(${JSON.stringify(`jc:libfilters:${id}`)})`);
  await ctx.run(`localStorage.setItem(${JSON.stringify(`jc:libfilters:${firstId}`)}, ${JSON.stringify(MEMORY)}); location.hash = ${JSON.stringify(titlePage)}`);
  await waitFor(`!!document.querySelector('.detail .played-btn')`, 8000);
  await redirect(BASE, ALT);
  // Wie ein neuer Start der App: gefragt wird je Verbindung einmal. Die bisherige Seite steht noch einen Augenblick, geklickt wird in der neuen
  await ctx.run(`window.__addr.length = 0; document.querySelector('.detail .played-btn').dataset.old = '1'; window.jc.switchServer(${JSON.stringify(firstId)}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  const replaced = await waitFor(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'redirect')`, 15000);
  const movedId = server0().id;
  await waitFor(`!!document.querySelector('.detail .played-btn:not([data-old])')`, 8000);
  check('Die Adresse leitet um: das Ziel tritt still an ihre Stelle, die Seite bleibt, "Filter merken" zieht mit', replaced && server0().url === ALT && !server0().alternateUrl && ctx.config.data.servers.length === 1 && movedId !== firstId && (await memoryOf(movedId)) === MEMORY && (await memoryOf(firstId)) === null && (await ctx.run('location.hash')) === titlePage && (await ctx.run(`!window.__addr.some((d) => d.kind === 'failover')`)), JSON.stringify({ url: server0().url, addr: await ctx.run('window.__addr') }));
  const movie = titlePage.slice('#/item/'.length);
  const wasPlayed = state.played.has(movie);
  await click('.detail .played-btn');
  check('...und was man danach aendert, kommt am Server an', await until(() => state.played.has(movie) !== wasPlayed, 5000));
  await ctx.run(`location.hash = '#/settings/account'`);
  check('...unter Konto steht der Stand seiner Verbindung und die neue Adresse', (await waitFor(`${CONNECTION} === 'Verbunden'`, 5000)) && (await ctx.run(`document.querySelector('.settings-panel').innerText.includes(${JSON.stringify(ALT)})`)), await ctx.run(CONNECTION));
  await ctx.run(`window.jc.login({ url: ${JSON.stringify(BASE)}, username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(1500);
  check('...erneut unter der alten Adresse angemeldet: dasselbe Profil', server0().id === movedId && ctx.config.data.servers.length === 1 && !server0().alternateUrl, JSON.stringify(ctx.config.data.servers.map((s) => [s.url, s.alternateUrl ?? ''])));
  const backToFirst = async () => {
    await post('/__debug/redirect?clear=1');
    await openEditor();
    await save(URL_FIELD, BASE);
    check('(wieder die erste Adresse)', server0().id === firstId && (await memoryOf(firstId)) === MEMORY, await ctx.run(ERROR));
  };
  await backToFirst();
  // Mitten in der App, ohne Anlass zu einer Pruefung: schon die naechste Aktion findet den Server und kommt dort an
  await ctx.run(`location.hash = ${JSON.stringify(titlePage)}`);
  await waitFor(`!!document.querySelector('.detail .played-btn')`, 8000);
  await ctx.wait(600);
  await redirect(BASE, ALT);
  await ctx.run(`window.__addr.length = 0; window.__said = []; new MutationObserver(() => window.__said.push(document.querySelector('.notice-cap.in')?.textContent ?? '')).observe(document.body, { childList: true, subtree: true })`);
  const complaints = async () => (await ctx.run('window.__said')).filter((s) => /nicht|antwortet/.test(s));
  const playedBefore = state.played.has(movie);
  await click('.detail .played-btn');
  const arrived = await until(() => state.played.has(movie) !== playedBefore && server0().url === ALT, 8000);
  await ctx.wait(400);
  const said = await complaints();
  const switches = await ctx.run('window.__addr.map((d) => d.kind)');
  check('...ebenso mitten in der App: die Aktion geht an der neuen Adresse noch einmal, die Seite bleibt, und nichts meldet einen Fehler', arrived && server0().id === movedId && (await ctx.run('location.hash')) === titlePage && said.length === 0 && switches.join() === 'redirect', JSON.stringify({ arrived, url: server0().url, said, switches }));
  await backToFirst();
  // Ebenso, wenn "Abspielen" das Erste ist, was man danach tut
  const player = ctx.player;
  await ctx.run(`location.hash = ${JSON.stringify(titlePage)}`);
  await waitFor(`!!document.querySelector('.detail [data-action="play"]')`, 8000);
  await ctx.wait(600);
  await redirect(BASE, ALT);
  await ctx.run(`window.__addr.length = 0; window.__said.length = 0`);
  await click('.detail [data-action="play"]');
  const opened = await until(() => player.state.phase === 'playing', 12000);
  const complained = await complaints();
  check('..."Abspielen" zieht ebenso mit um: ein Klick, der Film laeuft von der neuen Adresse, und nichts meldet einen Fehler', opened && server0().id === movedId && player.cur?.load.url.startsWith(ALT) && complained.length === 0, JSON.stringify({ opened, url: server0().url, load: player.cur?.load.url.slice(0, 40), complained }));
  await player.overlay?.webContents.executeJavaScript(`window.player.send({ type: 'close' })`).catch(() => {});
  await until(() => !player.active);
  await backToFirst();
  // Er zieht waehrend der Wiedergabe um, und die App fragt solange etwas: sie bleibt an der alten Adresse, aber gleich danach geht wieder alles
  await ctx.run(`location.hash = ${JSON.stringify(titlePage)}`);
  await waitFor(`!!document.querySelector('.detail .played-btn')`, 8000);
  await ctx.run(`window.jc.play({ itemId: ${JSON.stringify(movie)}, resume: false })`);
  const runs = await until(() => player.state.phase === 'playing');
  await redirect(BASE, ALT);
  const away = await ctx.run(`import('./js/connection.js').then((c) => c.askServer(() => window.jc.handoffItem({ id: ${JSON.stringify(movie)} }))).then(() => false, () => true)`);
  const keptIt = server0().url === BASE;
  await ctx.run(`window.__said.length = 0`);
  await player.overlay?.webContents.executeJavaScript(`window.player.send({ type: 'close' })`).catch(() => {});
  await until(() => !player.active);
  const markedBefore = state.played.has(movie);
  await click('.detail .played-btn');
  const marked = await until(() => state.played.has(movie) !== markedBefore, 8000);
  const grumbled = await complaints();
  check('Er zieht waehrend der Wiedergabe um: solange bleibt die Adresse, und die erste Aktion danach kommt an, ohne einen Fehler zu melden', runs && away && keptIt && marked && server0().url === ALT && grumbled.length === 0, JSON.stringify({ runs, away, keptIt, marked, url: server0().url, grumbled }));
  await backToFirst();
  // Die Anmeldung ist abgelaufen, und die Adresse leitet inzwischen um: das Profil zieht um, bevor die Maske erscheint, und sie nennt gleich die neue
  await redirect(BASE, ALT);
  await post('/__debug/expire');
  // Die Bibliotheken scheitern noch an der alten, waehrend die Pruefung schon am Ziel fragt: der Start wartet ihr Ergebnis ab, statt an der alten zu scheitern
  const [answer] = server.listeners('request');
  let lagged = false;
  const lagging = (req, res) => {
    const old = req.headers.host === BASE.slice(7);
    const checks = !old && !lagged && req.url.startsWith('/Users/Me');
    lagged ||= checks;
    setTimeout(() => answer(req, res), old && req.url.startsWith('/UserViews') ? 200 : checks ? 600 : 0);
  };
  server.removeListener('request', answer);
  server.on('request', lagging);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  const prefilled = (await waitFor(`!!document.querySelector('.login-fields input[type=password]')`)) && (await ctx.run(`document.querySelector('.login-fields input[inputmode=url]').value`));
  server.removeListener('request', lagging);
  server.on('request', answer);
  await ctx.wait(900); // Einsteigen der Marke und der Felder
  const again = await mask();
  await ctx.capture(path.join(out, 'SA-00-erneut-anmelden.png'));
  check('Die Anmeldung ist abgelaufen: die Seite heisst "Erneut anmelden", der Grund steht in der Maske statt als Hinweis, der Fokus im Passwort', again.title === 'Erneut anmelden' && again.why === 'Die Sitzung ist abgelaufen. Bitte neu anmelden.' && !/abgelaufen/.test(again.notice) && again.focus === 'password', JSON.stringify(again));
  await type('.login-fields input[type=password]', 'demo');
  const waits = (await mask()).why;
  await click('.login-form .btn.primary');
  check('...er bleibt beim Tippen und geht mit dem naechsten Versuch', waits === again.why && waits !== '' && (await mask()).why !== waits, JSON.stringify([waits, await mask()]));
  await waitFor(`!!document.querySelector('.topbar') && !document.querySelector('.login')`, 12000);
  check('...sie nennt schon die neue Adresse; nach der Anmeldung dasselbe Profil, und "Filter merken" zog mit', prefilled === ALT && server0().id === movedId && server0().url === ALT && ctx.config.data.servers.length === 1 && (await memoryOf(movedId)) === MEMORY && (await memoryOf(firstId)) === null, JSON.stringify({ prefilled, servers: ctx.config.data.servers.map((s) => [s.url, s.alternateUrl ?? '']) }));
  await backToFirst();
  if (state.played.has(movie) !== wasPlayed) state.played[wasPlayed ? 'add' : 'delete'](movie);
  await ctx.run('window.__addr.length = 0');

  // ---------- Profil bearbeiten: Felder als Zeilen ----------
  check('Profil bearbeiten oeffnet sich', await openEditor());
  await ctx.wait(700); // die Seite blendet ein
  const editor = await ctx.run(`(() => {
    const rows = [...document.querySelectorAll('.settings-panel .field-row')].map((r) => { const i = r.querySelector('.row-input'); const cs = getComputedStyle(i); return { label: r.querySelector('.setting-label').textContent, value: i.value, ph: i.placeholder, border: cs.borderTopWidth, align: cs.textAlign }; });
    return { rows, foot: [...document.querySelectorAll('.settings-panel .settings-foot, .settings-panel .group-foot')].map((f) => f.textContent).join(' ') };
  })()`);
  const labels = editor.rows.map((r) => r.label);
  check('Zeilen der Karte: Name, Interne Adresse, Externe Adresse (leer, "Optional"), ohne Kapsel, rechtsbuendig', JSON.stringify(labels) === JSON.stringify(['Name', 'Interne Adresse', 'Externe Adresse']) && editor.rows[1].value === BASE && editor.rows[2].value === '' && editor.rows[2].ph === 'Optional' && editor.rows.every((r) => r.border === '0px' && r.align === 'right'), JSON.stringify(editor.rows));
  check('Ohne zweite Adresse kein "Verbunden über"', (await ctx.run(viaText)) === '');
  await ctx.capture(path.join(out, 'SA-01-profil.png'));

  // ---------- Fehler der zweiten Adresse ----------
  await saveAlternate(BASE);
  check('Dieselbe Adresse wie die interne: abgelehnt, das Feld markiert', /Adresse des Profils/.test(await ctx.run(ERROR)) && (await ctx.run(`document.querySelector(${JSON.stringify(ALT_FIELD)}).getAttribute('aria-invalid') === 'true'`)), await ctx.run(ERROR));
  await saveAlternate(`http://127.0.0.1:${PORT + 100}`);
  check('Adresse eines anderen Servers: abgelehnt', /anderer Server/.test(await ctx.run(ERROR)), await ctx.run(ERROR));
  await ctx.capture(path.join(out, 'SA-02-profil-fehler.png'));
  await saveAlternate(`http://127.0.0.1:${PORT + 200}`); // dort lauscht nichts
  check('Unter der Adresse antwortet nichts: abgelehnt, nichts gespeichert', (await ctx.run(ERROR)) !== '' && !server0().alternateUrl, await ctx.run(ERROR));

  // ---------- Gespeichert ----------
  await saveAlternate(ALT);
  check('Externe Adresse gespeichert (localhost, derselbe Server, das Profil ist dort angemeldet)', (await ctx.run(`document.querySelector(${JSON.stringify(SAVE)}).textContent`)) === 'Gespeichert' && server0().alternateUrl === ALT, JSON.stringify({ alt: server0().alternateUrl, err: await ctx.run(ERROR) }));
  check('"Verbunden über" nennt die benutzte Adresse ohne Schema: die interne', (await ctx.run(viaText)) === `127.0.0.1:${PORT}`, await ctx.run(viaText));
  await ctx.capture(path.join(out, 'SA-03-profil-zweite-adresse.png'));

  // ---------- Ausfall der internen Adresse: Wechsel zur externen ----------
  const NAME_FIELD = '.settings-panel .row-input:not([inputmode=url])';
  await type(NAME_FIELD, 'Angefangen');
  await primaryDown(true);
  const t0 = Date.now();
  netChanged();
  const switched = await waitFor(`${viaText} === 'localhost:${PORT}'`, 15000);
  const took = Date.now() - t0;
  check('Interne Adresse faellt aus, das Netz wechselt: die App verbindet sich ueber die externe ("Verbunden über" localhost)', switched, `${took} ms`);
  check('...die Oberflaeche erfaehrt es als Ausfall', await ctx.run(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'failover')`), JSON.stringify(await ctx.run('window.__addr')));
  check('...ein angefangener Name bleibt dabei stehen, samt Fokus', await ctx.run(`(() => { const f = document.querySelector(${JSON.stringify(NAME_FIELD)}); return f.value === 'Angefangen' && f === document.activeElement; })()`), await ctx.run(`document.querySelector(${JSON.stringify(NAME_FIELD)})?.value`));
  check('...die zuletzt erreichbare Adresse ist gemerkt (naechster Start beginnt dort)', server0().lastUrl === ALT, server0().lastUrl);
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'SA-04-profil-ausfall.png'));
  await ctx.run(`location.hash = '#/settings/account'`);
  check('Konto: die Adresse ist die gerade benutzte', await waitFor(`document.querySelector('.settings-panel')?.innerText.includes(${JSON.stringify(ALT)})`, 4000));
  await ctx.run(`location.hash = '#/home'`);
  const homeOk = await waitFor(`(() => { const imgs = [...document.querySelectorAll('#view img')].filter((i) => i.complete && i.naturalWidth > 0); return imgs.length >= 4 && !document.querySelector('#view .page-status'); })()`, 12000);
  check('Startseite laedt ueber die externe Adresse (Bilder da, kein Fehlerhinweis), waehrend die interne ausgefallen ist', homeOk, String(await ctx.run(`document.querySelectorAll('#view img').length`)));
  await ctx.wait(1500); // das Banner blendet ein
  await ctx.capture(path.join(out, 'SA-05-start-extern.png'));

  // ---------- Interne Adresse wieder da: still zurueck ----------
  await primaryDown(false);
  await ctx.run('window.__addr.length = 0');
  netChanged();
  check('Interne Adresse wieder erreichbar: still zurueck (nur "return")', await waitFor(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'return')`, 10000) && (await ctx.run(`!window.__addr.some((d) => d.kind === 'failover')`)) && server0().lastUrl === BASE, JSON.stringify({ addr: await ctx.run('window.__addr'), last: server0().lastUrl }));

  // ---------- Ausfall mitten in der App, ohne dass das Netz wechselt ----------
  const films = [...items.values()].filter((i) => i.Type === 'Movie');
  const openFilm = (i) => ctx.run(`window.__addr.length = 0; location.hash = '#/item/${films[i].Id}'`);
  const FILM = `!!document.querySelector('.detail .played-btn') && !document.querySelector('.detail .page-status')`;
  const backHome = async () => {
    await ctx.run('window.__addr.length = 0');
    netChanged();
    return waitFor(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'return')`, 10000);
  };
  // Kein Hinweis steht da, und es folgt auch keiner, der auf ihn gewartet hat
  const noNotice = async () => {
    const none = `!document.querySelector('.notice-cap')`;
    for (let calm = 0; calm < 5; calm = (await ctx.run(none)) ? calm + 1 : 0) await ctx.wait(100);
  };
  // Jeder kurze Hinweis, der erscheint, der Reihe nach
  await ctx.run(`(() => { window.__told = []; new MutationObserver(() => { const text = document.querySelector('.notice-cap.in .notice-cap-text')?.textContent; if (text && window.__told.at(-1) !== text) window.__told.push(text); }).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['class'] }); })()`);
  await noNotice();
  await ctx.run(`window.__told.length = 0`);
  await primaryDown(true);
  await openFilm(1);
  check('Die Adresse antwortet mitten in der App nicht mehr: die App sieht von selbst nach, und die Seite laedt ueber die andere', (await waitFor(FILM, 6000)) && server0().lastUrl === ALT, JSON.stringify({ last: server0().lastUrl }));
  await waitFor(`window.__told.some((x) => /^Verbunden/.test(x))`, 8000);
  const told1 = await ctx.run('window.__told');
  check('...ohne "Server antwortet nicht": der einzige Hinweis nennt die Adresse, ueber die es weitergeht', told1.length === 1 && told1[0].replace(/\u200b/g, '').includes(`localhost:${PORT}`), JSON.stringify(told1));
  await primaryDown(false);
  check('(wieder die interne)', await backHome());
  // Beim Blaettern in einer Liste
  await ctx.run(`location.hash = '#/movies'`);
  await waitFor(`document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 14`);
  await ctx.wait(800);
  await ctx.run(`(() => { document.querySelector('#view').scrollTop = 240; document.querySelector('.library .grid .card').dataset.held = '1'; window.__addr.length = 0; })()`);
  await ctx.wait(200);
  const place = () => ctx.run(`({ top: Math.round(document.querySelector('#view').scrollTop), same: document.querySelector('.library .grid .card')?.dataset.held === '1' })`);
  const placed = await place();
  await primaryDown(true);
  netChanged();
  const passed = await waitFor(`window.__addr.some((d) => d.kind === 'failover')`, 10000);
  await ctx.wait(1500);
  check('Beim Blaettern in einer Liste ausgefallen: die Seite bleibt, wo sie ist', passed && placed.top > 100 && placed.same && JSON.stringify(await place()) === JSON.stringify(placed), JSON.stringify([placed, await place()]));
  await primaryDown(false);
  check('(wieder die interne)', await backHome());
  // Der Server wacht erst auf: nach der Frist von 5 s geht es ueber die andere Adresse weiter, nach 7 s antwortet er doch
  await noNotice();
  await ctx.run(`window.__told.length = 0; window.__addr.length = 0`);
  await post(`/__debug/silent?host=127.0.0.1:${PORT}&s=7`);
  netChanged();
  const turns = await waitFor(`window.__addr.map((d) => d.kind).join() === 'failover,return'`, 12000);
  await ctx.wait(4000);
  check('Der Server braucht 7 s: kurz ueber die andere Adresse und wieder zurueck, ohne einen Hinweis', turns && (await ctx.run('window.__told.length')) === 0, JSON.stringify({ addr: await ctx.run('window.__addr'), told: await ctx.run('window.__told') }));
  await post('/__debug/silent?clear=1');
  // Die Titel stehen schon da, ihre Plakate haengen noch, wenn die Adresse verstummt
  for (const i of items.values()) if (i.Type === 'Series') i.ImageTags = { ...i.ImageTags, Primary: 'neu' }; // neue Bilder: noch nichts davon gemerkt
  const [reply] = server.listeners('request');
  const hanging = (req, res) => void (req.headers.host === BASE.slice(7) && /\/Images\//.test(req.url) ? 0 : reply(req, res));
  server.removeListener('request', reply);
  server.on('request', hanging);
  await ctx.run(`window.__addr.length = 0; location.hash = '#/shows'`);
  const POSTERS = `[...document.querySelectorAll('.library .grid .card:not(.sk-card) .imgbox > img')]`;
  const waiting = (await waitFor(`${POSTERS}.length > 2`)) && (await ctx.run(`${POSTERS}.every((i) => !i.classList.contains('loaded'))`));
  await post(`/__debug/silent?host=127.0.0.1:${PORT}&s=hold`);
  netChanged();
  const passedOn = await waitFor(`window.__addr.some((d) => d.kind === 'failover')`, 10000);
  check('Die Adresse verstummt, waehrend Plakate laden: mit dem Wechsel kommen sie gleich von der anderen', waiting && passedOn && (await waitFor(`${POSTERS}.every((i) => i.classList.contains('loaded'))`, 2500)), JSON.stringify({ waiting, passedOn, loaded: await ctx.run(`${POSTERS}.filter((i) => i.classList.contains('loaded')).length`) }));
  server.removeListener('request', hanging);
  server.on('request', reply);
  await ctx.run('window.__addr.length = 0');
  await post('/__debug/silent?clear=1'); // beantwortet auch die Frage, die noch offen ist: die App geht von selbst zurueck
  check('(wieder die interne)', await waitFor(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'return')`, 10000));
  // Erst antwortet keine der beiden, dann die andere: der Klick wartet nicht auf den Takt
  await holdPulse(true);
  await noNotice();
  await primaryDown(true);
  await alternateDown(true);
  await openFilm(4);
  const broken = await waitFor(`!!document.querySelector('.detail .page-status[data-kind=failed] .ps-action .btn')`, 8000);
  await ctx.wait(1000); // die stille Pruefung ist durch
  await alternateDown(false);
  await ctx.run(`window.__told.length = 0`);
  await click('.detail .page-status .ps-action .btn');
  check('Keine der beiden antwortete, jetzt die andere: "Erneut versuchen" sieht gleich nach, und die Seite laedt', broken && (await waitFor(FILM, 6000)) && server0().lastUrl === ALT, JSON.stringify({ broken, last: server0().lastUrl }));
  await waitFor(`window.__told.some((x) => /^Verbunden/.test(x))`, 8000);
  const told2 = await ctx.run('window.__told');
  check('...auch hier ohne "Server antwortet nicht"', told2.length === 1 && /^Verbunden/.test(told2[0]), JSON.stringify(told2));
  await holdPulse(false);
  await primaryDown(false);
  check('(wieder die interne)', await backHome());

  // ---------- Unter der internen Adresse antwortet ein anderer Jellyfin (ein fremdes Netz) ----------
  await post(`/__debug/server?host=127.0.0.1:${PORT}&id=fremder-server`);
  await openFilm(2);
  const stayed = await waitFor(FILM, 15000);
  check('Dort antwortet ein anderer Server und lehnt die Anmeldung ab (401): keine Anmeldeseite, die App nimmt die andere Adresse', stayed && server0().lastUrl === ALT && !(await ctx.run(`!!document.querySelector('.login')`)), JSON.stringify({ stayed, last: server0().lastUrl }));
  await post('/__debug/server?clear=1');
  check('(wieder die interne)', await backHome());
  for (const host of [BASE, ALT]) await post(`/__debug/server?host=${host.slice(7)}&id=fremder-server`);
  await openFilm(3);
  const OTHER_SERVER = `.page-status[data-trouble=otherServer]`;
  check('Ebenso unter der anderen: angemeldet geblieben, und die Seite sagt, dass hier ein anderer Server antwortet', (await waitFor(`!!document.querySelector('.detail ${OTHER_SERVER}')`, 15000)) && !(await ctx.run(`!!document.querySelector('.login')`)), await ctx.run(`document.querySelector('.detail .page-status')?.innerText ?? location.hash`));
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'SA-05-anderer-server.png'));
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  check('...ebenso beim Start der App, mit dem Weg zu einem anderen Profil', (await waitFor(`!!document.querySelector('.start-status ${OTHER_SERVER} .link-btn')`, 15000)) && ctx.config.data.servers.length === 1 && !!ctx.config.getServer()?.token);
  await post('/__debug/server?clear=1');
  await click('.start-status .page-status .btn');
  check('...wieder im eigenen Netz laedt "Erneut versuchen" die Seite', await waitFor(FILM, 15000), await ctx.run('location.hash'));

  // ---------- Das Netz wechselt waehrend der Wiedergabe ----------
  await ctx.run('window.__addr.length = 0');
  await ctx.run(`window.jc.play({ itemId: ${JSON.stringify([...items.values()].find((i) => i.Type === 'Movie').Id)}, resume: false })`);
  const plays = await until(() => player.state.phase === 'playing');
  await primaryDown(true);
  netChanged();
  await ctx.wait(1500);
  const kept = server0().lastUrl === BASE && (await ctx.run('window.__addr.length')) === 0;
  await player.overlay.webContents.executeJavaScript(`window.player.send({ type: 'close' })`).catch(() => {});
  const moved = await waitFor(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'failover')`, 15000);
  check('Das Netz wechselt waehrend der Wiedergabe: die Adresse bleibt, und gleich nach dem Schliessen gilt die andere', plays && kept && moved && server0().lastUrl === ALT, JSON.stringify({ plays, kept, moved, last: server0().lastUrl }));
  await until(() => !player.active);
  await primaryDown(false);
  netChanged();
  await waitFor(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'return')`, 10000);

  // ---------- Entfernen, waehrend sie benutzt wird ----------
  await primaryDown(true);
  netChanged();
  await openEditor();
  check('(wieder ueber die externe verbunden)', await waitFor(`${viaText} === 'localhost:${PORT}'`, 15000));
  await primaryDown(false);
  await saveAlternate('');
  check('Externe Adresse entfernt, waehrend sie benutzt wird: zurueck auf die interne, kein "Verbunden über" mehr', !server0().alternateUrl && (await ctx.run(viaText)) === '' && (await ctx.run(`window.jc.getState().then((s) => s.connectedUrl)`)) === BASE, JSON.stringify({ alt: server0().alternateUrl, err: await ctx.run(ERROR) }));
  await saveAlternate(ALT); // fuer den Teil mit Seerr: Jellyfin wechselt mit

  // ---------- Seerr: beim Verbinden beide Adressen ----------
  await ctx.run(`location.hash = '#/settings/seerr'`);
  await waitFor(`!!document.querySelector('.settings-panel input[type=password]')`, 4000);
  await ctx.wait(600);
  const form = await ctx.run(`(() => ({ heads: [...document.querySelectorAll('.settings-panel .group-title')].map((h) => h.textContent), labels: [...document.querySelectorAll('.settings-panel .field-row .setting-label')].map((l) => l.textContent) }))()`);
  check('Nicht verbunden: Block "Seerr-Server" mit interner und externer Adresse, darunter die Anmeldung mit Passwort', form.heads[0] === 'Seerr-Server' && JSON.stringify(form.labels.slice(0, 2)) === JSON.stringify(['Interne Adresse', 'Externe Adresse']), JSON.stringify(form));
  await ctx.capture(path.join(out, 'SA-06-seerr-formular.png'));
  // Beispiel im leeren Feld (seit 1.2.112): eine Domain mit https und eine Adresse im Heimnetz, ganz zu lesen, auch im schmalsten Fenster und auf Englisch
  const example = () =>
    ctx.run(`(() => { const i = document.querySelector('.settings-panel input[inputmode=url]:not([data-field])'); const c = document.createElement('canvas').getContext('2d'); const cs = getComputedStyle(i, '::placeholder'); c.font = \`\${cs.fontWeight} \${cs.fontSize} \${cs.fontFamily}\`; return { text: i.placeholder, empty: i.value === '', needs: Math.ceil(c.measureText(i.placeholder).width), room: i.clientWidth, w: innerWidth }; })()`);
  const examples = [];
  for (const lang of ['de', 'en']) {
    await ctx.run(`window.jc.setSettings({ language: '${lang}' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
    await ctx.wait(1500);
    await waitFor(`!!document.querySelector('.settings-panel input[inputmode=url]:not([data-field])')`, 6000);
    for (const w of [1280, 920]) {
      ctx.win.setContentSize(w, 860);
      await ctx.wait(400);
      examples.push({ lang, ...(await example()) });
      if (w === 920) await ctx.capture(path.join(out, `SA-06-seerr-formular-schmal-${lang}.png`));
    }
  }
  check('Beispiel im Feld der internen Adresse: eine Domain mit https und eine Adresse mit Port, ueberall ganz zu lesen', examples.every((e) => e.empty && /https:\/\/seerr\.example\.com .+ 192\.168\.1\.10:5055$/.test(e.text) && e.needs <= e.room), JSON.stringify(examples));
  await ctx.run(`window.jc.setSettings({ language: 'de' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  ctx.win.setContentSize(1280, 860);
  await ctx.wait(1500);
  await waitFor(`!!document.querySelector('.settings-panel input[type=password]')`, 6000);
  await type('.settings-panel input[inputmode=url]:not([data-field])', BASE);
  await type('.settings-panel .row-input[data-field=seerr-alternate]', ALT);
  await type('.settings-panel input[type=password]', 'demo');
  await clickText('.settings-panel [data-action="seerr-password"]', '/Mit Passwort verbinden/');
  check('Verbunden', await waitFor(`!!document.querySelector('.settings-panel .status-row[data-state=connected]')`, 8000));
  if (await waitFor(`!!document.querySelector('.mdl-scrim .mdl-actions')`, 2000)) await ctx.run(`[...document.querySelectorAll('.mdl-scrim .mdl-actions button')].find((b) => b.textContent === 'Nicht jetzt')?.click()`);
  check('...die externe Adresse ist nach der Anmeldung eingetragen (dort antwortet dasselbe Konto)', await waitFor(`!!document.querySelector('.settings-panel .row-input[data-field=seerr-alternate]')`, 4000) && (await (async () => { await ctx.wait(800); return ctx.config.getSeerr()?.alternateUrl === ALT; })()), JSON.stringify(ctx.config.getSeerr()?.alternateUrl));
  await ctx.wait(500);
  const connected = await ctx.run(`(() => ({ heads: [...document.querySelectorAll('.settings-panel .group-title')].map((h) => h.textContent), text: document.querySelector('.settings-panel').innerText, alt: document.querySelector('.settings-panel .row-input[data-field=seerr-alternate]')?.value }))()`);
  check('Verbunden: Stand, "Verbindung" (interne Adresse, "Verbunden über", Anmeldung), "Zweite Adresse" mit dem Feld, "Trennen" fuer sich', JSON.stringify(connected.heads) === JSON.stringify(['Verbindung', 'Zweite Adresse']) && /Verbunden über/.test(connected.text) && connected.alt === ALT, JSON.stringify(connected.heads));
  await ctx.capture(path.join(out, 'SA-07-seerr-verbunden.png'));
  await type('.settings-panel .row-input[data-field=seerr-alternate]', BASE);
  await click('.settings-panel [data-action="seerr-alternate"]');
  check('Seerr: dieselbe Adresse als zweite wird abgelehnt', await waitFor(`/Adresse der Verbindung/.test(document.querySelector('.settings-panel [data-action="seerr-alternate"]')?.closest('.save-row')?.querySelector('.form-error')?.textContent ?? '')`, 6000));
  await type('.settings-panel .row-input[data-field=seerr-alternate]', ALT);
  check('...wieder die gespeicherte eingetragen: Meldung und "Speichern" sind weg', await ctx.run(`document.querySelector('.settings-panel [data-action="seerr-alternate"]').closest('.save-row').hidden`));

  // ---------- Ausfall: Jellyfin und Seerr wechseln ----------
  await ctx.run('window.__addr.length = 0');
  await primaryDown(true);
  netChanged();
  netChanged(); // ein zweiter Anlass gleich darauf (Rueckkehr in die App) teilt sich die Pruefung
  const both = await waitFor(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'failover') && window.__addr.some((d) => d.service === 'seerr' && d.kind === 'failover')`, 15000);
  await ctx.wait(500);
  const told = await ctx.run('window.__addr');
  check('Ausfall der internen Adresse: Jellyfin und Seerr wechseln zur externen, und jeder Wechsel wird einmal gemeldet', both && told.length === 2 && ctx.config.getSeerr()?.lastUrl === ALT, JSON.stringify(told));
  await ctx.run(`location.hash = '#/settings/seerr'`);
  check('Seerr bleibt verbunden, "Verbunden über" nennt die externe Adresse', await waitFor(`!!document.querySelector('.settings-panel .status-row[data-state=connected]') && document.querySelector('.settings-panel').innerText.includes(${JSON.stringify(ALT)})`, 8000));
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'SA-08-seerr-ausfall.png'));
  await post('/__debug/mode?set=expired');
  await clickText('.settings-panel .link-row', '/Erneut prüfen/');
  const expired = await waitFor(`!!document.querySelector('.settings-panel .status-row[data-state=unauthorized]')`, 8000);
  await type('.settings-panel input[type=password]', 'demo');
  await click('.settings-panel [data-action="seerr-password"]');
  const renewed = await waitFor(`!!document.querySelector('.settings-panel .status-row[data-state=connected]')`, 8000);
  const { url: first, alternateUrl: second, lastUrl: last } = ctx.config.getSeerr() ?? {};
  check('Die Anmeldung bei Seerr laeuft ab, waehrend nur die externe Adresse antwortet: dort erneuert, beide Adressen bleiben', expired && renewed && first === BASE && second === ALT && last === ALT, JSON.stringify({ expired, renewed, first, second, last }));
  // "In Seerr oeffnen" auf der Seite eines Titels: ueber die externe Adresse; die Seite bleibt offen, bis die interne wieder da ist
  const openedPages = [];
  const realOpen = shell.openExternal;
  shell.openExternal = async (url) => {
    openedPages.push(url);
  };
  const openInSeerr = async () => {
    await click('.seerr-page .detail-actions [data-action="more"]');
    await waitFor(`!!document.querySelector('.menu.open')`, 2000);
    await ctx.wait(300);
    await clickText('.menu.open .menu-item', '/In Seerr öffnen/');
    await ctx.wait(300);
    return openedPages.splice(0);
  };
  await ctx.run(`location.hash = '#/seerr/movie/603'`);
  await waitFor(`!!document.querySelector('.seerr-page .info-block')`, 8000);
  await ctx.wait(500);
  const viaAlt = await openInSeerr();
  check('"In Seerr öffnen" fuehrt ueber die externe Adresse, solange die interne ausgefallen ist', JSON.stringify(viaAlt) === JSON.stringify([`${ALT}/movie/603`]), JSON.stringify(viaAlt));
  await primaryDown(false);
  await ctx.run('window.__addr.length = 0');
  netChanged();
  check('Interne Adresse wieder da: Seerr geht still zurueck', await waitFor(`window.__addr.some((d) => d.service === 'seerr' && d.kind === 'return')`, 10000) && ctx.config.getSeerr()?.lastUrl === BASE, JSON.stringify(await ctx.run('window.__addr')));

  const viaBase = await openInSeerr();
  check('...danach auf derselben, noch offenen Seite wieder ueber die interne', (await ctx.run(`location.hash === '#/seerr/movie/603'`)) && JSON.stringify(viaBase) === JSON.stringify([`${BASE}/movie/603`]), JSON.stringify(viaBase));
  shell.openExternal = realOpen;

  // ---------- Unterwegs, und die Anmeldungen gelten nicht mehr ----------
  await ctx.run(`location.hash = '#/settings/seerr'`);
  await waitFor(`!!document.querySelector('.settings-panel .status-row[data-state=connected]')`, 8000);
  await ctx.wait(600); // die Pruefung beim Oeffnen der Seite ist durch: sie faende die Sitzung sonst noch unter der internen abgelaufen
  await post('/__debug/mode?set=expired');
  await primaryDown(true);
  await clickText('.settings-panel .link-row', '/Erneut prüfen/');
  check('Interne Adresse aus und die Sitzung bei Seerr abgelaufen: "abgelaufen" statt "nicht erreichbar", ueber die externe', (await waitFor(`!!document.querySelector('.settings-panel .status-row[data-state=unauthorized]')`, 15000)) && ctx.config.getSeerr()?.lastUrl === ALT, await ctx.run(`document.querySelector('.settings-panel .status-row')?.dataset.state`));
  await post('/__debug/expire');
  // Ein Hinweis, der eben erst kam: er verdeckte auf der Anmeldeseite die gemerkten Profile
  await ctx.run(`import('./js/ui.js').then((m) => document.addEventListener('session-expired', () => m.toast('Eben gespeichert'), { once: true, capture: true }))`);
  netChanged();
  const asked = await waitFor(`!!document.querySelector('.login .login-form')`, 15000);
  const filled = await ctx.run(`[...document.querySelectorAll('.login-fields input')].map((f) => f.value)`);
  check('Ebenso am Server: die Anmeldung erscheint, mit der Adresse, die antwortet', asked && JSON.stringify(filled) === JSON.stringify([ALT, 'demo', '']), JSON.stringify(filled));
  await ctx.wait(900); // Einsteigen der Marke und der Felder
  const last9 = await mask();
  check('...als "Erneut anmelden" mit dem Grund, ohne den Hinweis von vorher', last9.title === 'Erneut anmelden' && /abgelaufen/.test(last9.why) && last9.focus === 'password' && last9.notice === '', JSON.stringify(last9));
  await ctx.capture(path.join(out, 'SA-09-unterwegs-abgelaufen.png'));
  const [profile, ...rest] = ctx.config.data.servers.map((s) => s.id);
  await type('.login-fields input[type=password]', 'demo');
  await click('.login-form .btn.primary');
  const inside = await waitFor(`!!document.querySelector('.topbar') && !document.querySelector('.login')`, 15000);
  const now = ctx.config.getServer();
  check('...dort angemeldet: dasselbe Profil mit beiden Adressen', inside && now.id === profile && ctx.config.data.servers.length === rest.length + 1 && now.url === BASE && now.alternateUrl === ALT, JSON.stringify({ id: now.id === profile, url: now.url, alternateUrl: now.alternateUrl }));

  // ---------- Die internen Adressen leiten um, waehrend die App laeuft ----------
  await primaryDown(false);
  await post('/__debug/requests?count=3&open=3&by=1');
  await ctx.run(`window.jc.seerrConnect({ url: ${JSON.stringify(BASE)}, username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  const atHome = await until(() => ctx.config.getSeerr()?.lastUrl === BASE && server0().lastUrl === BASE, 15000);
  await ctx.run(`location.hash = '#/requests'`);
  const TITLES = `[...document.querySelectorAll('.requests .rq-item .l1')].map((l) => l.textContent)`;
  const loadedTitles = await waitFor(`${TITLES}.length > 0 && ${TITLES}.every(Boolean)`, 10000);
  const titles = JSON.stringify(await ctx.run(TITLES));
  await ctx.run('window.__addr.length = 0');
  // Derselbe Rechner unter einem anderen Anschluss: dorthin darf auch die Sitzung von Seerr
  const NEXT = `http://127.0.0.1:${PORT + 300}`;
  let before = null; // darauf wartet dort jede Antwort von Seerr
  const next = http.createServer(async (req, res) => {
    if (req.url.startsWith('/api/v1/')) await before;
    server.emit('request', req, res);
  });
  next.on('upgrade', (...a) => server.emit('upgrade', ...a));
  await new Promise((r) => next.listen(PORT + 300, '127.0.0.1', r));
  await redirect(BASE, NEXT);
  netChanged();
  await waitFor(`['jellyfin', 'seerr'].every((x) => window.__addr.some((d) => d.service === x && d.kind === 'redirect'))`, 15000);
  await ctx.wait(500);
  const inUse = () => ctx.run(`import('./js/connection.js').then((c) => import('./js/state.js').then(({ state }) => ({ stand: c.seerrState(), seerr: state.seerr?.url, used: state.seerrConnectedUrl, prefilled: state.seerrAddress, server: state.connectedUrl })))`);
  const after = await inUse();
  const wantedNow = { stand: 'connected', seerr: NEXT, used: NEXT, prefilled: NEXT, server: NEXT };
  check('Beide leiten um: Server und Seerr bleiben verbunden, die Ziele stehen an der Stelle der alten Adressen', atHome && JSON.stringify(after) === JSON.stringify(wantedNow) && ctx.config.getSeerr()?.url === NEXT && server0().url === NEXT, JSON.stringify({ atHome, ...after }));
  const still = JSON.stringify(await ctx.run(TITLES));
  await ctx.run(`document.querySelector('.requests .rq-item .rq-more:not([hidden])')?.click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  await ctx.wait(300);
  await clickText('.menu.open .menu-item', '/Anfrage entfernen/');
  const question = await waitFor(`!!document.querySelector('.mdl-scrim .mdl-actions')`, 3000);
  await ctx.run(`[...document.querySelectorAll('.mdl-scrim .mdl-actions button')].find((b) => /Abbrechen/.test(b.textContent))?.click()`);
  await waitFor(`!document.querySelector('.requests .rq-item.busy')`, 3000);
  const afterwards = JSON.stringify(await ctx.run(TITLES));
  check('...die offenen Anfragen stehen noch da, und auch ein Plakat, das sich danach neu zeichnet, kennt seinen Titel', loadedTitles && question && still === titles && afterwards === titles, JSON.stringify({ titles, still, afterwards }));

  // ---------- Seerr zieht auf einen anderen Rechner um ----------
  await ctx.run(`window.jc.seerrSetAlternate({ url: '' })`);
  await redirect(NEXT, ALT);
  await ctx.run(`location.hash = '#/search?q=wild'`);
  const NOTE = `document.querySelector('.search .seerr-note')?.textContent ?? ''`;
  check('Die Adresse von Seerr fuehrt zu einem anderen Rechner: die Suche bittet um die Anmeldung, statt einen Fehler zu nennen; der Server zieht still mit um', (await waitFor(`/abgelaufen/.test(${NOTE}) && !!document.querySelector('.search .seerr-note a[href="#/settings/seerr"]')`, 12000)) && server0().url === ALT && ctx.config.getSeerr()?.url === NEXT, await ctx.run(NOTE));
  await ctx.wait(400);
  await ctx.capture(path.join(out, 'SA-10-suche-seerr-umgezogen.png'));
  await click('.search .seerr-note a');
  const HINT = `document.querySelector('.settings-panel .status-row[data-state=unauthorized] .status-hint')?.textContent ?? ''`;
  check('...die Einstellungen nennen das Ziel', await waitFor(`(${HINT}).includes(${JSON.stringify(ALT)})`, 8000), await ctx.run(HINT));
  await ctx.wait(600);
  await ctx.capture(path.join(out, 'SA-11-seerr-umgezogen.png'));
  await type('.settings-panel input[type=password]', 'demo');
  await click('.settings-panel [data-action="seerr-password"]');
  check('...dort neu angemeldet steht sie an der Stelle der alten', (await waitFor(`!!document.querySelector('.settings-panel .status-row[data-state=connected]')`, 8000)) && ctx.config.getSeerr()?.url === ALT, ctx.config.getSeerr()?.url);
  await post('/__debug/redirect?clear=1');

  // ---------- Seerr ohne Passwort, und der Server ist inzwischen umgezogen ----------
  await ctx.run(`window.jc.seerrDisconnect().then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(1500);
  await waitFor(`document.querySelectorAll('.settings-panel input[inputmode=url]').length === 2`, 8000);
  await type('.settings-panel input[inputmode=url]:not([data-field])', NEXT);
  await redirect(ALT, BASE);
  await click('.settings-panel [data-action="seerr-quick"]');
  const quick = await waitFor(`!!document.querySelector('.settings-panel .status-row[data-state=connected]')`, 12000);
  check('Seerr ohne Passwort, waehrend der Server auf einen anderen Rechner umgezogen ist: ein Klick, beides steht', quick && ctx.config.getSeerr()?.url === NEXT && server0().url === BASE, JSON.stringify({ quick, seerr: ctx.config.getSeerr()?.url, server: server0().url, text: quick ? '' : await ctx.run(`document.querySelector('.settings-panel')?.innerText.slice(0, 300)`) }));
  if (await waitFor(`!!document.querySelector('.mdl-scrim .mdl-actions')`, 1500)) await ctx.run(`[...document.querySelectorAll('.mdl-scrim .mdl-actions button')].find((b) => b.textContent === 'Nicht jetzt')?.click()`);

  // ---------- Seerr zieht um, waehrend die Seite eines Titels offen ist ----------
  await post('/__debug/redirect?clear=1'); // sonst fuehrte der Weg ueber den vorigen Umzug zurueck auf denselben Rechner
  await ctx.run(`location.hash = '#/seerr/movie/7002'`);
  const offered = await waitFor(`!!document.querySelector('.seerr-page .seerr-request:not([disabled])')`, 8000);
  await redirect(NEXT, ALT);
  await click('.seerr-page .seerr-request');
  const askedToSignIn = await waitFor(`!!document.querySelector('.seerr-page .seerr-page-check a[href="#/settings/seerr"]')`, 8000);
  await ctx.wait(400);
  await ctx.capture(path.join(out, 'SA-12-anfragen-seerr-umgezogen.png'));
  const noteText = await ctx.run(`[...document.querySelectorAll('.seerr-page .detail-actions ~ *')].map((e) => (e.hidden ? '' : e.textContent)).join(' ').slice(0, 200)`);
  check('"Anfragen", nachdem Seerr auf einen anderen Rechner umgezogen ist: die Seite bittet um die Anmeldung, statt offen zu lassen, ob die Anfrage ankam', offered && askedToSignIn && !/nicht sicher|unklar|umgeleitet|leitet/.test(noteText), JSON.stringify({ offered, askedToSignIn, noteText }));
  await post('/__debug/redirect?clear=1');

  // ---------- Beide leiten um, und das Profil bekommt dabei seine neue Kennung, bevor die Antwort zu Seerr da ist ----------
  const { seerrCheck, checkConnection } = ctx.backend;
  const homeNow = JSON.stringify({ stand: 'connected', seerr: BASE, used: BASE, prefilled: BASE, server: BASE });
  const signInAgain = async () => {
    await ctx.backend.logout();
    await ctx.run(`window.jc.login({ url: ${JSON.stringify(BASE)}, username: 'demo', password: 'demo' }).then(() => window.jc.seerrConnect({ url: ${JSON.stringify(BASE)}, username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
    let settledHome = null;
    for (const end = Date.now() + 10000; settledHome !== homeNow && Date.now() < end; await ctx.wait(100)) settledHome = JSON.stringify(await inUse());
    check('Abgemeldet und unter der ersten Adresse wieder angemeldet: auch Seerr ist verbunden, egal wie das Profil dazwischen hiess', settledHome === homeNow, settledHome);
    await ctx.wait(1500);
  };
  const seerrVia = async (alternate) => {
    await ctx.run(`window.jc.seerrSetAlternate({ url: ${JSON.stringify(alternate)} }).then(async (s) => Object.assign((await import('./js/state.js')).state, { seerr: s.seerr }))`);
    await primaryDown(true);
    netChanged();
    await waitFor(`window.__addr.some((d) => d.service === 'seerr' && d.kind === 'failover')`, 15000);
    await ctx.wait(500);
  };
  for (const [when, seerrMs, serverMs, returns] of [['die Oberflaeche weiss es dann schon', 600, 0], ['die Oberflaeche erfaehrt es erst danach', 100, 1500], ['Seerr geht erst danach still zurueck an seine erste Adresse', 100, 2500, true]]) {
    await signInAgain();
    if (returns) await seerrVia(ALT);
    await ctx.run('window.__addr.length = 0');
    const renamed = until(() => server0().url === NEXT, 10000).then(() => ctx.wait(seerrMs));
    let runs = 0;
    let firstRun = null;
    before = returns ? null : renamed;
    // Teilte sich die zweite Pruefung die erste, braechte sie deren Wechsel mit
    ctx.backend.seerrCheck = () => (runs++ ? firstRun.then(seerrCheck) : (firstRun = seerrCheck().then((r) => (returns ? renamed.then(() => ({ ...r, named: server0().id })) : r))));
    ctx.backend.checkConnection = async (o) => {
      const r = await checkConnection(o);
      if (!r.jellyfin.moved) return r;
      await ctx.wait(serverMs);
      return { ...r, state: ctx.backend.publicState() }; // der Zustand entsteht im selben Schritt wie die Antwort
    };
    await redirect(BASE, NEXT);
    await primaryDown(false);
    netChanged();
    await waitFor(`['jellyfin', 'seerr'].every((x) => window.__addr.some((d) => d.service === x))`, 8000);
    await ctx.wait(300);
    Object.assign(ctx.backend, { seerrCheck, checkConnection });
    before = null;
    const reports = await ctx.run(`window.__addr.map((d) => d.service).join()`);
    if (returns) await ctx.run(`window.jc.seerrSetAlternate({ url: '' })`);
    const thereNow = await inUse();
    check(`Beide leiten um, und das Profil heisst schon anders, bevor die Antwort zu Seerr da ist (${when}): seine neue Adresse gilt trotzdem, einmal gemeldet`, reports === (serverMs ? 'seerr,jellyfin' : 'jellyfin,seerr') && JSON.stringify(thereNow) === JSON.stringify(wantedNow), JSON.stringify({ runs, reports, ...thereNow }));
    await post('/__debug/redirect?clear=1');
  }

  // ---------- Seerr laeuft ueber die zweite Adresse, und die erste leitet inzwischen genau dorthin: es bleibt nur eine ----------
  await signInAgain();
  await seerrVia(NEXT);
  const twoNow = await ctx.run(`import('./js/state.js').then(({ state }) => [state.seerr.url, state.seerr.alternateUrl])`);
  await ctx.run('window.__addr.length = 0');
  await redirect(BASE, NEXT);
  await primaryDown(false);
  netChanged();
  await waitFor(`['jellyfin', 'seerr'].every((x) => window.__addr.some((d) => d.service === x))`, 8000);
  await ctx.wait(500);
  const oneNow = await ctx.run(`import('./js/state.js').then(({ state }) => [state.seerr.url, state.seerr.alternateUrl ?? '', state.seerrConnectedUrl, window.__addr.filter((d) => d.service === 'seerr').length])`);
  check('Die erste Adresse von Seerr leitet auf die zweite, ueber die es schon laeuft: danach nennt auch die Oberflaeche nur noch diese, einmal gemeldet', JSON.stringify(twoNow) === JSON.stringify([BASE, NEXT]) && JSON.stringify(oneNow) === JSON.stringify([NEXT, '', NEXT, 1]) && !ctx.config.getSeerr()?.alternateUrl, JSON.stringify({ twoNow, oneNow }));
  await post('/__debug/redirect?clear=1');
  next.closeAllConnections();
  next.close();

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  await primaryDown(false);
  other.close();
  server.close();
  if (fail) process.exitCode = 1;
};
