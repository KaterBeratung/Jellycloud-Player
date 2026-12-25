// Zweite (externe) Adresse fuer Server und Seerr (Plan-Apple-B114 P5, Apple-App 113.8/113.9/113.11), mit dem Mock-Server auf Port 8958:
//  - Die interne Adresse geaendert (derselbe Server): das Profil bleibt fuer die Oberflaeche dasselbe, seine Verbindung wird dort neu geprueft
//  - Profil bearbeiten: Felder als Zeilen der Karte (Name, Interne Adresse, Externe Adresse "Optional"); Fehler der zweiten Adresse (dieselbe Adresse, ein anderer
//    Server, keine Antwort) markieren das Feld
//  - Gespeichert: "Verbunden über" beim aktiven Profil; faellt die interne Adresse aus (Wechsel des Netzes), wechselt die App zur externen (127.0.0.1 faellt
//    am Mock aus, localhost bleibt), die Seiten laden darueber; ist die interne wieder da, geht es still zurueck
//  - Wechselt das Netz waehrend der Wiedergabe, bleibt die Adresse, bis der Player zu ist
//  - Entfernt, waehrend sie benutzt wird: zurueck auf die interne
//  - Seerr: interne und externe Adresse schon beim Verbinden; verbunden "Verbindung" mit "Verbunden über" und "Zweite Adresse"; ein Ausfall wechselt auch Seerr;
//    laeuft dabei die Anmeldung ab, erneuert sie sich dort, wo Seerr gerade antwortet
//  - "In Seerr oeffnen" (seit 1.2.113) nimmt die Adresse, die gerade antwortet, auch wenn sie bei offener Seite wechselt (kein echter Browser)
//  - Faellt die interne Adresse aus und gelten die Anmeldungen nicht mehr, sagt es die externe: "Anmeldung abgelaufen" bei Seerr, die Anmeldung am Server
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/second-address.js
const path = require('node:path');
const http = require('node:http');
const { shell } = require('electron');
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
  await primaryDown(true);
  const t0 = Date.now();
  netChanged();
  const switched = await waitFor(`${viaText} === 'localhost:${PORT}'`, 15000);
  const took = Date.now() - t0;
  check('Interne Adresse faellt aus, das Netz wechselt: die App verbindet sich ueber die externe ("Verbunden über" localhost)', switched, `${took} ms`);
  check('...die Oberflaeche erfaehrt es als Ausfall (die Seiten bauen neu auf)', await ctx.run(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'failover')`), JSON.stringify(await ctx.run('window.__addr')));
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
  check('Interne Adresse wieder erreichbar: still zurueck (kein Neuaufbau, nur "return")', await waitFor(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'return')`, 10000) && (await ctx.run(`!window.__addr.some((d) => d.kind === 'failover')`)) && server0().lastUrl === BASE, JSON.stringify({ addr: await ctx.run('window.__addr'), last: server0().lastUrl }));

  // ---------- Das Netz wechselt waehrend der Wiedergabe ----------
  const player = ctx.player;
  const until = async (fn, ms = 10000) => {
    const end = Date.now() + ms;
    while (!fn() && Date.now() < end) await ctx.wait(80);
    return fn();
  };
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
  const both = await waitFor(`window.__addr.some((d) => d.service === 'jellyfin' && d.kind === 'failover') && window.__addr.some((d) => d.service === 'seerr' && d.kind === 'failover')`, 15000);
  check('Ausfall der internen Adresse: Jellyfin und Seerr wechseln zur externen', both && ctx.config.getSeerr()?.lastUrl === ALT, JSON.stringify(await ctx.run('window.__addr')));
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
  await post('/__debug/mode?set=expired');
  await primaryDown(true);
  await clickText('.settings-panel .link-row', '/Erneut prüfen/');
  check('Interne Adresse aus und die Sitzung bei Seerr abgelaufen: "abgelaufen" statt "nicht erreichbar", ueber die externe', (await waitFor(`!!document.querySelector('.settings-panel .status-row[data-state=unauthorized]')`, 15000)) && ctx.config.getSeerr()?.lastUrl === ALT, await ctx.run(`document.querySelector('.settings-panel .status-row')?.dataset.state`));
  await post('/__debug/expire');
  netChanged();
  const asked = await waitFor(`!!document.querySelector('.login .login-form')`, 15000);
  const mask = await ctx.run(`[...document.querySelectorAll('.login-fields input')].map((f) => f.value)`);
  check('Ebenso am Server: die Anmeldung erscheint, mit der Adresse, die antwortet', asked && JSON.stringify(mask) === JSON.stringify([ALT, 'demo', '']), JSON.stringify(mask));
  await ctx.wait(900); // Einsteigen der Marke und der Felder
  await ctx.capture(path.join(out, 'SA-09-unterwegs-abgelaufen.png'));
  const [profile, ...rest] = ctx.config.data.servers.map((s) => s.id);
  await type('.login-fields input[type=password]', 'demo');
  await click('.login-form .btn.primary');
  const inside = await waitFor(`!!document.querySelector('.topbar') && !document.querySelector('.login')`, 15000);
  const now = ctx.config.getServer();
  check('...dort angemeldet: dasselbe Profil mit beiden Adressen', inside && now.id === profile && ctx.config.data.servers.length === rest.length + 1 && now.url === BASE && now.alternateUrl === ALT, JSON.stringify({ id: now.id === profile, url: now.url, alternateUrl: now.alternateUrl }));

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  await primaryDown(false);
  other.close();
  server.close();
  if (fail) process.exitCode = 1;
};
