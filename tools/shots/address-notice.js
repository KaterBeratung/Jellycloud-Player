// Adresse in Gebrauch (Plan-Apple-B115 N3, Apple Build 115.9), Mock-Server auf Port 8956 (127.0.0.1 = intern, localhost = extern):
//  - Hinweis "Verbunden über <Adresse> (intern|extern)" unten in der Kapsel (Form und Platz von "Auf diesem Gerät fortsetzen"): nach dem Start und nach
//    eigenem Wechsel der Adresse, 4 s oder Klick; wartet auf die Startanimation und einen Toast; steht ueber "Auf diesem Gerät fortsetzen"; entfaellt im
//    Player; nicht beim Neuaufbau desselben Profils (Sprache); ohne zweite Adresse keiner
//  - lange Adresse: bricht nach Punkten um, nie mitten im Port, ohne Trennstrich; der Bildschirmleser bekommt den Text ohne Umbruchzeichen
//  - Profilmenue und Einstellungen nennen beim aktiven Profil die benutzte Adresse; eine lange kuerzt einzeilig in der Mitte (Ende bleibt ganz)
//  - Verbindungsprotokoll logs\verbindung.log: jeder Versuch der Adresspruefung mit Grund, Wechsel der Adresse; nie Zugangsdaten
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/address-notice.js
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const { server } = require('../mock-server');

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
  const PORT = 8956;
  const BASE = `http://127.0.0.1:${PORT}`;
  const ALT = `http://localhost:${PORT}`;
  const LONG = 'https://jellyfin-wohnzimmer.zuhause.sehr-lange-subdomain.beispiel-familie.example.org:8920/jellyfin';
  const logFile = path.join(ctx.app.getPath('userData'), 'logs', 'verbindung.log');
  try {
    fs.rmSync(logFile, { force: true });
  } catch {
    /* gab es nicht */
  }
  await new Promise((r) => server.listen(PORT, '127.0.0.1', r));
  const post = (p) =>
    new Promise((resolve) => {
      const r = http.request(`${BASE}${p}`, { method: 'POST', agent: false }, (res) => {
        res.resume();
        res.on('end', resolve);
      });
      r.on('error', () => resolve());
      r.end();
    });
  const primaryDown = (on) => post(`/__debug/down?host=127.0.0.1:${PORT}&on=${on ? 1 : 0}`);
  const netChanged = () => ctx.win.webContents.send('net:changed');
  ctx.win.setContentSize(1280, 860);
  await ctx.wait(500);
  const waitFor = async (js, ms = 8000, step = 50) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(step);
    }
    return false;
  };
  const CAP = `document.querySelector('.notice-cap.in')`;
  const capText = () => ctx.run(`(() => { const b = document.querySelector('.notice-cap.in .notice-cap-btn'); return b ? b.getAttribute('aria-label') : ''; })()`);
  const capGone = () => waitFor(`!document.querySelector('.notice-cap')`, 6000);
  // In der Mitte gekuerzte Zeilen unter `scope`: ist der vordere Teil schmaler als sein Text (Auslassungszeichen sichtbar)? Gemessen nach dem Einmessen
  // des hinteren Teils (zwei Bilder), mit Bruchteilen von Pixeln: schon 1/64 px zu wenig setzt "…" (so war es mit aufgerundeter Breite)
  const midCuts = (scope) =>
    ctx.run(`new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r))).then(() => [...document.querySelectorAll(${JSON.stringify(`${scope} .mid-trunc`)})].map((el) => {
      const a = el.querySelector('.mid-a'); const rg = document.createRange(); rg.selectNodeContents(a);
      return { text: el.textContent, cut: rg.getBoundingClientRect().width > a.getBoundingClientRect().width + 0.01 };
    }))`);
  const server0 = () => ctx.config.data.servers.find((s) => s.id === ctx.config.data.activeServerId);
  const reload = async () => {
    // gewartet wird auf die NEUE Seite (die alte hat bis zum Wechsel noch ihre Kopfleiste)
    await ctx.run('window.__old = true');
    ctx.win.webContents.reload(); // location.reload() laesst die App nicht zu (wie startup-anim.js)
    return waitFor(`!window.__old && !!document.querySelector('.topbar') && !!document.querySelector('#view')`, 15000);
  };

  // ---------- Anmeldung, ohne zweite Adresse kein Hinweis ----------
  await ctx.run(`window.jc.login({ url: ${JSON.stringify(BASE)}, username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  check('Angemeldet (interne Adresse 127.0.0.1)', await waitFor(`!!document.querySelector('.topbar') && !document.querySelector('.login')`, 12000));
  check('Ohne zweite Adresse: kein Hinweis nach der Anmeldung', !(await waitFor(CAP, 1500)));
  const id = server0().id;
  const set = await ctx.run(`window.jc.setProfileAlternate({ id: ${JSON.stringify(id)}, url: ${JSON.stringify(ALT)} }).then(() => true, (e) => e.message)`);
  check('Zweite Adresse localhost gespeichert', set === true && server0().alternateUrl === ALT, String(set));

  // ---------- Start: "Verbunden über … (intern)" ----------
  const t0 = Date.now();
  const reloaded = await reload();
  const seen = reloaded && (await waitFor(CAP, 6000, 30));
  const shownFrom = Date.now();
  const shownAt = shownFrom - t0;
  check('Start der App: Hinweis "Verbunden über 127.0.0.1:8956 (intern)"', seen && (await capText()) === `Verbunden über 127.0.0.1:${PORT} (intern)`, await capText());
  await ctx.wait(400); // die Kapsel waechst hinein: gemessen wird danach
  const geo = await ctx.run(`(() => {
    const f = document.querySelector('.notice-cap'); if (!f) return {}; const r = f.getBoundingClientRect(); const cs = getComputedStyle(f);
    const icon = f.querySelector('.notice-cap-icon'); const ir = icon.getBoundingClientRect();
    const hand = document.querySelector('.handoff');
    return { w: Math.round(r.width), h: Math.round(r.height), btn: Math.round(f.querySelector('.notice-cap-btn').getBoundingClientRect().height), bottom: Math.round(innerHeight - r.bottom), mid: Math.round(r.left + r.width / 2 - innerWidth / 2), radius: cs.borderTopLeftRadius, blur: cs.backdropFilter, icon: [Math.round(ir.width), Math.round(ir.height)], svg: !!icon.querySelector('svg'), status: f.parentElement.getAttribute('role'), live: f.parentElement.getAttribute('aria-live') };
  })()`);
  // Hoehe wie die Kapsel "Auf diesem Gerät fortsetzen": Knopf 56 im Rahmen mit 1 px Kante
  check('...Kapsel wie "Auf diesem Gerät fortsetzen": 460 breit, mittig, 24 ueber dem Rand, 56 hoch (dazu die Kante), Ecken 28, Glas; Symbol im 40er-Kreis', geo.w === 460 && Math.abs(geo.mid) <= 1 && geo.bottom === 24 && geo.h >= 56 && geo.h <= 58 && geo.btn === 56 && geo.radius === '28px' && /blur/.test(geo.blur) && geo.icon?.join() === '40,40' && geo.svg, JSON.stringify(geo));
  check('...der Bildschirmleser bekommt ihn (role=status, aria-live=polite)', geo.status === 'status' && geo.live === 'polite', JSON.stringify(geo));
  await ctx.capture(path.join(out, 'AN-01-start-intern.png'));
  const gone = await capGone();
  const lasted = Date.now() - shownFrom; // Messen und Aufnahme zaehlen mit
  check('...verschwindet nach rund 4 s von selbst', gone && lasted > 3600 && lasted < 5200, `${lasted} ms sichtbar (Erscheinen nach ${shownAt} ms)`);

  // ---------- Klick blendet aus; Neuaufbau desselben Profils nennt nichts ----------
  await reload();
  await waitFor(CAP, 6000, 30);
  await ctx.run(`document.querySelector('.notice-cap-btn').click()`);
  const clicked = Date.now();
  check('Klick auf den Hinweis blendet ihn sofort aus', (await waitFor(`!document.querySelector('.notice-cap')`, 1500, 20)) && Date.now() - clicked < 1000, `${Date.now() - clicked} ms`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relocalize'))`);
  check('Neuaufbau desselben Profils (Sprache): kein Hinweis', !(await waitFor(CAP, 2000)));

  // ---------- Startanimation: er wartet ----------
  ctx.splash(true);
  ctx.win.webContents.reload();
  const splashSeen = await waitFor(`document.documentElement.classList.contains('is-splash')`, 6000, 20);
  let duringSplash = false;
  const endSplash = Date.now() + 8000;
  while (Date.now() < endSplash && (await ctx.run(`document.documentElement.classList.contains('is-splash')`))) {
    if (await ctx.run(CAP)) duringSplash = true;
    await ctx.wait(40);
  }
  const afterSplash = await waitFor(CAP, 4000, 30);
  check('Mit Startanimation: der Hinweis wartet, bis sie vorbei ist, und kommt dann', splashSeen && !duringSplash && afterSplash, JSON.stringify({ splashSeen, duringSplash, afterSplash }));
  ctx.splash(false);
  await capGone();

  // ---------- Eigener Wechsel: extern, und still zurueck ----------
  await primaryDown(true);
  netChanged();
  const failover = await waitFor(`${CAP} && document.querySelector('.notice-cap-btn').getAttribute('aria-label').includes('(extern)')`, 15000, 40);
  check('Interne Adresse faellt aus: die App wechselt und nennt "Verbunden über localhost:8956 (extern)"', failover && (await capText()) === `Verbunden über localhost:${PORT} (extern)`, await capText());
  check('...mit dem Globus statt des Hauses', (await ctx.run(`document.querySelector('.notice-cap-icon svg path').getAttribute('d')`)) === require('../../src/renderer/js/phosphor.json').globe);
  await ctx.wait(350);
  await ctx.capture(path.join(out, 'AN-02-wechsel-extern.png'));
  // Profilmenue: die benutzte Adresse
  await ctx.run(`document.querySelector('.notice-cap-btn')?.click()`);
  await ctx.run(`document.querySelector('.toolpill .who').click()`);
  await waitFor(`!!document.querySelector('.menu.open .menu-item.selected')`, 3000);
  const menuSub = await ctx.run(`document.querySelector('.menu.open .menu-item.selected .sub')?.textContent ?? ''`);
  check('Profilmenue: beim aktiven Profil "Aktiv · " mit der benutzten (externen) Adresse', menuSub === `Aktiv · ${ALT}`, menuSub);
  const menuCuts = await midCuts('.menu.open');
  check('...kurz genug: ungekuerzt (das Menue ist so breit wie sein Text)', menuCuts.length >= 1 && menuCuts.every((x) => !x.cut), JSON.stringify(menuCuts));
  await ctx.wait(400); // das Menue blendet ein: aufgenommen wird danach
  await ctx.capture(path.join(out, 'AN-03-profilmenue-extern.png'));
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await ctx.wait(250);
  await ctx.run(`location.hash = '#/settings/account'`);
  await waitFor(`!!document.querySelector('.settings-panel a.link-row.on')`, 5000);
  const settingsAddr = await ctx.run(`(() => {
    const row = [...document.querySelectorAll('.settings-panel .info-row')].find((r) => r.querySelector('.setting-label')?.textContent === 'Adresse');
    return { addr: row?.querySelector('.info-value')?.textContent ?? '', sub: document.querySelector('.settings-panel a.link-row.on .link-row-sub')?.textContent ?? '' };
  })()`);
  check('Einstellungen › Profile: Zeile "Adresse" und das aktive Profil nennen die benutzte Adresse', settingsAddr.addr === ALT && settingsAddr.sub.endsWith(` · ${ALT}`), JSON.stringify(settingsAddr));
  await primaryDown(false);
  netChanged();
  const back = await waitFor(`${CAP} && document.querySelector('.notice-cap-btn').getAttribute('aria-label').includes('(intern)')`, 12000, 40);
  check('Interne Adresse wieder da: still zurueck, der Hinweis nennt sie (Apple: jeder eigene Wechsel)', back, await capText());
  check('...und die offene Seite der Einstellungen zeigt sie gleich', await waitFor(`[...document.querySelectorAll('.settings-panel .info-row')].some((r) => r.querySelector('.setting-label')?.textContent === 'Adresse' && r.querySelector('.info-value').textContent === ${JSON.stringify(BASE)})`, 3000));
  const settingsCuts = await midCuts('.settings-panel');
  // Der Wert rechts in "Adresse" ist so breit wie sein Text: dort stand mit aufgerundeter Breite "http://1… 0.0.1:8956" (am Bild AN-04 gesehen)
  check('...kurze Adressen ungekuerzt (Wert der Zeile "Adresse", Profilzeile)', settingsCuts.length >= 2 && settingsCuts.every((x) => !x.cut), JSON.stringify(settingsCuts));
  await ctx.run(`document.querySelector('.notice-cap-btn')?.click()`);
  await capGone();

  // ---------- Ein anderes Geraet spielt: der Hinweis steht ueber "Auf diesem Gerät fortsetzen" (bis 1.2.128 entfiel er) ----------
  await post('/__debug/session?device=Wohnzimmer&at=120');
  await ctx.run(`location.hash = '#/movies'`);
  const offered = await waitFor(`!!document.querySelector('.handoff.in')`, 9000);
  await primaryDown(true);
  netChanged();
  const above = `(() => { const n = ${CAP}?.getBoundingClientRect(); const c = document.querySelector('.handoff.in')?.getBoundingClientRect(); return n && c ? Math.round(c.top - n.bottom) : null; })()`;
  const changed = offered && (await waitFor(`${CAP} && document.querySelector('.notice-cap-btn').getAttribute('aria-label').includes('(extern)')`, 15000, 40));
  await ctx.wait(450);
  const over = await ctx.run(above);
  check('Die Adresse faellt aus, waehrend "Auf diesem Gerät fortsetzen" steht: der Hinweis "(extern)" erscheint darueber', changed && over >= 8, JSON.stringify({ offered, changed, over }));
  await ctx.capture(path.join(out, 'AN-06-ueber-der-kapsel.png'));
  check('...und geht, die Kapsel bleibt', (await capGone()) && (await ctx.run(`!!document.querySelector('.handoff.in')`)));
  await primaryDown(false);
  netChanged();
  check('...ebenso auf dem Weg zurueck', (await waitFor(`${CAP} && document.querySelector('.notice-cap-btn').getAttribute('aria-label').includes('(intern)')`, 12000, 40)) && (await ctx.run(above)) >= 8);
  await post('/__debug/session?clear=1');
  check('Hoert das andere Geraet auf, geht nur die Kapsel', (await waitFor(`!document.querySelector('.handoff.in')`, 9000)));
  await capGone();
  await ctx.run(`location.hash = '#/settings/account'`);
  await waitFor(`!!document.querySelector('.settings-panel a.link-row.on')`, 5000);

  // ---------- Vorrang: Player, Toast ----------
  const announce = (used) => ctx.run(`import('./js/notice-capsule.js').then((m) => m.announceAddress({ used: ${JSON.stringify(used)}, primary: ${JSON.stringify(BASE)}, alternate: ${JSON.stringify(ALT)} }))`);
  await ctx.run(`document.documentElement.classList.add('playing')`);
  await announce(ALT);
  check('Im Player: der Hinweis entfaellt', !(await waitFor(CAP, 1200)));
  await ctx.run(`document.documentElement.classList.remove('playing')`);
  const hint = (text) => ctx.run(`import('./js/ui.js').then((m) => { m.toast('${text}'); return true; })`);
  const says = (text) => `!!${CAP}?.querySelector('.notice-cap-btn').getAttribute('aria-label').startsWith('${text}')`;
  await hint('Ein anderer Hinweis');
  await announce(ALT);
  const early = await waitFor(says('Verbunden über'), 900);
  const later = await waitFor(says('Verbunden über'), 6000, 30);
  check('Steht ein anderer Hinweis: dieser wartet und kommt danach', !early && later, JSON.stringify({ early, later }));
  await hint('Noch ein Hinweis');
  check('Ein neuer Hinweis nimmt seinen Platz ein', (await waitFor(says('Noch ein Hinweis'), 1000, 20)) && (await ctx.run(`document.querySelectorAll('.notice-cap.in').length`)) === 1);
  await capGone();

  // ---------- Lange Adresse: Umbruch an Punkten, Port ganz ----------
  await ctx.run(`import('./js/notice-capsule.js').then((m) => m.announceAddress({ used: ${JSON.stringify(LONG)}, primary: ${JSON.stringify(BASE)}, alternate: ${JSON.stringify(LONG)} }))`);
  await waitFor(CAP, 2000, 20);
  await ctx.wait(350);
  const wrap = await ctx.run(`(() => {
    const t = document.querySelector('.notice-cap-text'); const r = document.createRange(); r.selectNodeContents(t);
    const lines = []; for (const rect of r.getClientRects()) { const y = Math.round(rect.top); if (!lines.includes(y)) lines.push(y); }
    // Text je Zeile: Zeichen nach ihrer Hoehe gruppiert
    const node = t.firstChild; const byLine = new Map();
    for (let i = 0; i < node.length; i++) { const cr = document.createRange(); cr.setStart(node, i); cr.setEnd(node, i + 1); const rc = cr.getClientRects()[0]; if (!rc) continue; const y = Math.round(rc.top); byLine.set(y, (byLine.get(y) ?? '') + node.data[i]); }
    const texts = [...byLine.values()].map((s) => s.replace(/\\u200b/g, ''));
    return { lines: lines.length, texts, overflow: t.scrollWidth > t.clientWidth + 1, h: Math.round(document.querySelector('.notice-cap').getBoundingClientRect().height), label: document.querySelector('.notice-cap-btn').getAttribute('aria-label') };
  })()`);
  const portWhole = wrap.texts.some((s) => s.includes(':8920'));
  // Eine Zeile endet an einer Grenze (Punkt, Schraegstrich, Leerzeichen, vorhandener Bindestrich) oder vor dem Doppelpunkt des Ports, nie mitten im Wort
  const atBreaks = wrap.texts.slice(0, -1).every((s, i) => /[./ -]$/.test(s) || wrap.texts[i + 1].startsWith(':'));
  check('Lange Adresse: mehrzeilig, Umbruch nur an Punkt, Schraegstrich, Leerzeichen oder vor dem Port, der Port bleibt ganz, nichts ragt hinaus', wrap.lines >= 2 && atBreaks && portWhole && !wrap.overflow && wrap.h > 56, JSON.stringify(wrap.texts));
  check('...ohne eingefuegten Trennstrich (die Zeilen ergeben genau den Text); der Bildschirmleser bekommt ihn ohne Umbruchzeichen', wrap.texts.join('') === wrap.label &&!wrap.label.includes('\u200b') && wrap.label === `Verbunden über ${LONG.replace('https://', '')} (extern)`, wrap.label);
  await ctx.capture(path.join(out, 'AN-04-lange-adresse.png'));
  await ctx.run(`document.querySelector('.notice-cap-btn')?.click()`);
  await capGone();

  // ---------- Einzeilig in der Mitte gekuerzt ----------
  const mid = await ctx.run(`import('./js/ui.js').then(async (m) => {
    const row = [...document.querySelectorAll('.settings-panel .info-row')].find((r) => r.querySelector('.setting-label')?.textContent === 'Adresse');
    // Bei 1280 px passt die Adresse ganz in die Zeile; 420 px stehen fuer ein schmales Fenster (sonst gaebe es nichts zu kuerzen)
    const v = row.querySelector('.info-value'); v.style.maxWidth = '420px'; v.replaceChildren(m.middleText(${JSON.stringify(LONG)}));
    await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r)));
    const box = v.getBoundingClientRect(); const a = v.querySelector('.mid-a'); const b = v.querySelector('.mid-b'); const br = b.getBoundingClientRect();
    return { truncated: a.scrollWidth > a.clientWidth, tailInside: br.right <= box.right + 0.5 && br.left >= box.left - 0.5, tail: b.textContent, text: v.textContent, inner: v.innerText, h: Math.round(v.getBoundingClientRect().height) };
  })`);
  check('Lange Adresse in einer Zeile: kuerzt in der Mitte, das Ende (Port, Pfad) bleibt ganz sichtbar', mid.truncated && mid.tailInside && mid.tail.endsWith(':8920/jellyfin') && mid.h < 24, JSON.stringify(mid));
  check('...im Dokument steht der ganze Text am Stueck (Kopieren, Bildschirmleser)', mid.text === LONG && mid.inner === LONG, JSON.stringify({ text: mid.text, inner: mid.inner }));
  await ctx.capture(path.join(out, 'AN-05-mitte-gekuerzt.png'));

  // ---------- Verbindungsprotokoll ----------
  const probeErr = await ctx.run(`window.jc.probeServer('127.0.0.1:${PORT + 300}').then(() => null, (e) => e.message)`);
  check('Adresspruefung ohne Server: Meldung mit Grund', probeErr === 'Server nicht erreichbar: Verbindung abgelehnt', probeErr);
  await ctx.run(`window.jc.probeServer('http://ich:geheim@127.0.0.1:${PORT}/?api_key=abc').then(() => null, (e) => e.message)`);
  const log = fs.existsSync(logFile) ? fs.readFileSync(logFile, 'utf8') : '';
  const lines = log.trim().split('\n');
  check('Protokoll: die Pruefung bei der Anmeldung ("Jellyfin unter http://127.0.0.1:8956")', lines.some((l) => l.endsWith(`Adressprüfung: Jellyfin unter ${BASE}`)), lines.slice(0, 3).join(' | '));
  check('Protokoll: jeder gescheiterte Versuch mit Adresse, Grund und Code', lines.some((l) => l.endsWith(`Adressprüfung: https://127.0.0.1:${PORT + 300} – Verbindung abgelehnt (Code ERR_CONNECTION_REFUSED)`)) && lines.some((l) => l.endsWith(`Adressprüfung: http://127.0.0.1:${PORT + 300} – Verbindung abgelehnt (Code ERR_CONNECTION_REFUSED)`)), lines.filter((l) => l.includes(String(PORT + 300))).join(' | '));
  check('Protokoll: die Wechsel der Adresse mit Grund', lines.some((l) => l.endsWith(`Jellyfin: Adresse gewechselt auf ${ALT} (unter der bisherigen antwortet der Server nicht)`)) && lines.some((l) => l.endsWith(`Jellyfin: Adresse gewechselt auf ${BASE} (Adresse des Profils wieder erreichbar)`)), lines.filter((l) => l.includes('gewechselt')).join(' | '));
  check('Protokoll: nie Benutzer, Kennwort oder Schluessel aus der Adresse; jede Zeile mit Zeitstempel', !/geheim|ich:|api_key|abc/.test(log) && lines.every((l) => /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z /.test(l)), lines.filter((l) => /geheim|api_key/.test(l)).join(' | '));
  console.log(log);

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  await primaryDown(false);
  server.close();
  if (fail) process.exitCode = 1;
};
