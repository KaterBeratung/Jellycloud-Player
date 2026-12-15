// Mitteilungen in der App (P17, nach NotificationsView, AppNotifications und NotificationCenterModel der Apple-App), Mock-Server mit Seerr auf Port 8985:
//  - die Glocke in der Kapsel oben rechts (Dropdown statt Seite; Neuerungen der App seit 1.2.63, tools/shots/app-news.js): ohne Seerr da, ohne Zahl und Punkt (ein neues
//    Profil hat keine Neuerungen); das Profilmenue hat keinen Eintrag "Mitteilungen" mehr; mit Seerr: erster Abgleich still, danach je Aenderung eine Mitteilung
//  - roter Punkt an der Glocke (nicht mehr am Profilsymbol), Panel mit Zeilen (Plakat, Ueberschrift, Text, Stand, Zeit), Kontextmenue bei offenem Panel, "Alle gelesen",
//    "Alle entfernen", Antippen oeffnet den Titel und schliesst das Panel, Escape, Pfeiltasten, Doppelklick; die Seite #/notifications (TV) zeigt dieselben Zeilen;
//    Einstellungen > Mitteilungen: aus = kein Abgleich und kein Punkt, wieder an = still; Verwalter: Neue Anfrage
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/notifications.js
const path = require('node:path');
const { server, state, SEERR } = require('../mock-server');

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
  const PORT = 8985;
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
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' });
  const input = (ev) => ctx.win.webContents.sendInputEvent(ev);
  const lists = () => state.log.filter((l) => l.at === 'seerr:GET /request').length;
  const BELL = `document.querySelector('.tool.notices-bell')`;
  /** Die Glocke: gezeigt?, roter Punkt (mit Farbe), Bezeichnung; der Punkt am Profilsymbol darf es nicht mehr geben. */
  const dot = () => ctx.run(`(() => { const b = ${BELL}; const d = b?.querySelector('.notice-dot'); return { bell: !!b && !b.hidden && getComputedStyle(b).display !== 'none', shown: !!d && !d.hidden && getComputedStyle(d).display !== 'none', label: b?.getAttribute('aria-label') ?? '', color: d ? getComputedStyle(d).backgroundColor : '', onWho: !!document.querySelector('.tool.who .notice-dot'), whoLabel: document.querySelector('.tool.who').getAttribute('aria-label') }; })()`);
  /** Profilmenue oeffnen und den Eintrag "Mitteilungen" lesen (null, wenn es keinen gibt, und das ist jetzt immer so); danach wieder zu. */
  const profileEntry = async ({ keepOpen = false } = {}) => {
    await ctx.run(`document.querySelector('.tool.who').click()`);
    await waitFor(`!!document.querySelector('.menu.open')`, 2000);
    const e = await ctx.run(`(() => { const b = [...document.querySelectorAll('.menu .menu-item')].find((x) => x.querySelector('.lbl')?.textContent === 'Mitteilungen'); return b ? { sub: b.querySelector('.sub')?.textContent ?? '' } : null; })()`);
    if (!keepOpen) {
      input({ type: 'keyDown', keyCode: 'Escape' });
      await waitFor(`!document.querySelector('.menu')`, 1500);
    }
    return e;
  };
  const PANEL = `.notice-panel.open:not(.closing)`;
  const cards = () => ctx.run(`[...document.querySelectorAll('${PANEL} .notice-card')].map((c) => ({ id: c.dataset.id, unread: c.classList.contains('unread'), dot: !!c.querySelector('.unread-dot'), title: c.querySelector('.notice-title').textContent.trim(), text: c.querySelector('.notice-message').textContent.trim(), tag: c.querySelector('.notice-meta .tag')?.textContent ?? '', time: c.querySelector('time')?.textContent ?? '', poster: !!c.querySelector('.notice-poster') }))`);
  /** Panel an der Glocke oeffnen (ist es offen, bleibt es) und warten, bis es steht; danach kurz, damit die Animation durch ist. */
  const openPanelAtBell = async () => {
    if (!(await ctx.run(`!!document.querySelector('${PANEL}')`))) await ctx.run(`${BELL}.click()`);
    const ok = await waitFor(`!!document.querySelector('${PANEL}')`, 3000);
    await ctx.wait(500);
    return ok;
  };
  const closePanelEsc = async () => {
    input({ type: 'keyDown', keyCode: 'Escape' });
    await waitFor(`!document.querySelector('.notice-panel')`, 1500);
  };
  /** Das Panel samt Inhalt als Text, fuer die leeren Zustaende. */
  const panelStatus = () => ctx.run(`document.querySelector('${PANEL} .page-status')?.textContent ?? ''`);

  // ---------- Ohne Seerr ----------
  await go('#/home', `!!document.querySelector('.home .rows .row')`);
  // Seit 1.2.63 (N4): die Mitteilungen gibt es fuer jedes Profil (Neuerungen der App); ein neu angemeldetes Profil hat keine, also ohne Zahl und Punkt
  const noSeerr = await dot();
  check('Ohne Seerr: die Glocke ist da, ohne Zahl und Punkt, mit Bezeichnung "Mitteilungen"', noSeerr.bell && !noSeerr.shown && noSeerr.label === 'Mitteilungen', JSON.stringify(noSeerr));
  check('...und das Profilmenue hat keinen Eintrag "Mitteilungen" mehr', (await profileEntry()) === null);
  check('Die Glocke steht links neben dem Profilsymbol, gleich gross wie die anderen Scheiben', await ctx.run(`(() => { const b = ${BELL}; const w = document.querySelector('.tool.who'); const s = document.querySelector('.tools a[href="#/settings"]'); const rb = b.getBoundingClientRect(); return b.nextElementSibling === w && Math.abs(rb.width - w.getBoundingClientRect().width) < 0.5 && Math.abs(rb.height - s.getBoundingClientRect().height) < 0.5 && b.getAttribute('aria-haspopup') === 'dialog' && b.getAttribute('aria-expanded') === 'false'; })()`));
  await openPanelAtBell();
  check('Leer ohne Seerr: Glocke, "Keine Mitteilungen" und der Text zu Seerr', /Keine Mitteilungen/.test(await panelStatus()) && /Hier stehen Neuerungen der App und, wenn Seerr verbunden ist/.test(await panelStatus()) && (await ctx.run(`document.querySelector('${PANEL} .notice-panel-more').disabled && document.querySelector('${PANEL} .notice-panel-foot').hidden`)), await panelStatus());
  await closePanelEsc();

  // ---------- Seerr verbunden: der erste Abgleich ist still ----------
  SEERR.permissions = 32; // anfragen, ohne Anfragen zu verwalten
  await debug('requests?count=3&open=3&by=1'); // drei eigene wartende Anfragen (TMDB 90001 bis 90003)
  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.topbar')`, 9000);
  check('Verbindung bestaetigt: die App gleicht ab (Anlass ohne Zutun), und der erste Abgleich meldet nichts', (await waitFor(`true`, 10)) && (await (async () => { const end = Date.now() + 8000; while (Date.now() < end && lists() < 1) await ctx.wait(100); return lists() >= 1; })()) && (await ctx.run(`window.jc.notifications().then((d) => d.items.length === 0 && d.active)`)), `Abrufe ${lists()}`);
  const bell0 = await dot();
  check('Mit Seerr: die Glocke ohne Zahl, kein Punkt', bell0.bell && !bell0.shown && bell0.label === 'Mitteilungen', JSON.stringify(bell0));

  // ---------- Aenderungen bei Seerr: genau eine Mitteilung je Anfrage und Art ----------
  await debug('request?id=1&status=2'); // genehmigt (von einem Verwalter)
  await debug('request?id=2&status=5'); // geliefert
  await ctx.run(`window.jc.notificationsSync({ force: true })`);
  check('Roter Punkt an der Glocke (#FF453A), die Bezeichnung nennt die Zahl', (await waitFor(`(() => { const d = ${BELL}?.querySelector('.notice-dot'); return !!d && !d.hidden; })()`, 4000)) && (await dot()).color === 'rgb(255, 69, 58)' && (await dot()).label === 'Mitteilungen, 2 neue', JSON.stringify(await dot()));
  check('...am Profilsymbol weder Punkt noch Zahl in der Bezeichnung', !(await dot()).onWho && !/neue/.test((await dot()).whoLabel), JSON.stringify(await dot()));
  check('...und das Profilmenue hat keinen Eintrag "Mitteilungen"', (await profileEntry({ keepOpen: true })) === null);
  await ctx.wait(500); // das Menue blendet ein (sonst zeigt die Aufnahme noch das Bild davor)
  await ctx.capture(path.join(out, 'N-01-profilmenue.png'));
  // Profilmenue und Panel nie zugleich: ein Klick auf die Glocke schliesst das Menue und oeffnet das Panel
  await ctx.run(`${BELL}.click()`);
  check('Die Glocke oeffnet das Panel (Dialog, aria-expanded), das Profilmenue ist dabei zu', (await waitFor(`!!document.querySelector('${PANEL}')`, 3000)) && (await waitFor(`!document.querySelector('.menu:not(.panel)')`, 1500)) && (await ctx.run(`${BELL}.getAttribute('aria-expanded') === 'true' && document.querySelector('${PANEL}').getAttribute('role') === 'dialog'`)));
  await ctx.wait(600);
  // Rechte Kante wie das Profilmenue (am Profilsymbol, dem letzten Knopf der Kapsel): beide Popover der Kapsel enden buendig; die Glocke liegt darueber
  check('Es hat die Breite von rund 400 px, endet buendig mit dem Profilmenue unter der Glocke und steht im Fenster', await ctx.run(`(() => { const p = document.querySelector('${PANEL}').getBoundingClientRect(); const b = ${BELL}.getBoundingClientRect(); const w = document.querySelector('.toolpill .who').getBoundingClientRect(); return Math.abs(p.width - 400) <= 1 && Math.abs(p.right - w.right) <= 2 && p.left < b.left && p.right > b.right && p.top >= b.bottom + 4 && p.top <= b.bottom + 12 && p.bottom <= innerHeight && p.left >= 0; })()`),await ctx.run(`JSON.stringify(document.querySelector('${PANEL}').getBoundingClientRect())`));
  const c1 = await cards();
  const byId = Object.fromEntries(c1.map((c) => [c.id, c]));
  check('Zwei Karten, je Anfrage und Art eine', c1.length === 2 && !!byId['seerr-1-approved'] && !!byId['seerr-2-available'], JSON.stringify(c1.map((c) => c.id)));
  check('Wortlaut wie die Apple-App: genehmigt und verfuegbar mit Titel', byId['seerr-1-approved']?.title === 'Anfrage genehmigt' && byId['seerr-1-approved']?.text === '„Anfrage 90001“ wurde genehmigt und wird jetzt beschafft.' && byId['seerr-2-available']?.title === 'Dein angefragter Film ist jetzt verfügbar' && /„Anfrage 90002“ wurde deiner Mediathek hinzugefügt/.test(byId['seerr-2-available']?.text ?? ''), JSON.stringify(c1));
  check('Je Karte: Plakat, Punkt fuer Ungelesenes, Stand als Tag, Zeit in Worten', c1.every((c) => c.poster && c.unread && c.dot && c.time) && byId['seerr-1-approved'].tag === 'Genehmigt' && byId['seerr-2-available'].tag === 'Verfügbar', JSON.stringify(c1));
  check('Ein weiterer Abgleich bringt keinen zweiten Eintrag', await (async () => { await ctx.run(`window.jc.notificationsSync({ force: true })`); await ctx.wait(300); return (await cards()).length === 2; })());
  check('Fusszeile zum Abgleich unten im Panel, die Liste scrollt innen (kein Balken)', await ctx.run(`(() => { const f = document.querySelector('${PANEL} .notice-panel-foot'); const l = document.querySelector('${PANEL} .notice-panel-list'); return !f.hidden && getComputedStyle(l).overflowY === 'auto' && getComputedStyle(l).scrollbarWidth === 'none'; })()`));
  check('Der Fokus liegt auf der ersten Zeile; Pfeil nach unten und oben wechselt zwischen den Zeilen', await (async () => {
    if (!(await waitFor(`document.activeElement?.classList.contains('notice-card')`, 2000))) return false;
    const first = await ctx.run(`document.activeElement.dataset.id`);
    input({ type: 'keyDown', keyCode: 'Down' });
    const second = (await waitFor(`document.activeElement?.dataset.id && document.activeElement.dataset.id !== '${first}'`, 1500)) ? await ctx.run(`document.activeElement.dataset.id`) : null;
    input({ type: 'keyDown', keyCode: 'Up' });
    const back = (await waitFor(`document.activeElement?.dataset.id === '${first}'`, 1500));
    return !!second && second !== first && back;
  })());
  await ctx.capture(path.join(out, 'N-02-panel.png'));

  // Escape schliesst, der Fokus geht an die Glocke zurueck
  await closePanelEsc();
  check('Escape schliesst das Panel, der Fokus geht an die Glocke, aria-expanded ist wieder false', (await ctx.run(`document.activeElement === ${BELL} && ${BELL}.getAttribute('aria-expanded') === 'false'`)));
  // Schnelles Mehrfachklicken: nie zwei Panels
  await ctx.run(`${BELL}.click(); ${BELL}.click(); ${BELL}.click()`);
  await ctx.wait(700);
  check('Dreimal schnell geklickt: genau ein Panel (offen, nicht schliessend)', await ctx.run(`document.querySelectorAll('.notice-panel:not(.closing)').length === 1 && !!document.querySelector('${PANEL}')`));
  await ctx.run(`${BELL}.click(); ${BELL}.click()`);
  await ctx.wait(700);
  check('Zweimal schnell geklickt (zu, wieder auf): wieder genau ein Panel', await ctx.run(`document.querySelectorAll('.notice-panel:not(.closing)').length === 1 && document.querySelectorAll('.notice-panel').length === 1 && ${BELL}.getAttribute('aria-expanded') === 'true'`));
  // Ein schliessendes Panel nimmt keine Eingaben mehr an
  await ctx.run(`${BELL}.click()`);
  check('Waehrend des Schliessens nimmt das Panel keine Eingaben mehr an (pointer-events: none)', await ctx.run(`(() => { const p = document.querySelector('.notice-panel.closing'); return !p || getComputedStyle(p).pointerEvents === 'none'; })()`));
  await waitFor(`!document.querySelector('.notice-panel')`, 1500);
  await openPanelAtBell();
  // Klick ausserhalb schliesst
  const outside = await ctx.run(`(() => { const r = document.querySelector('#view').getBoundingClientRect(); return { x: Math.round(r.left + 80), y: Math.round(r.bottom - 80) }; })()`);
  input({ type: 'mouseMove', x: outside.x, y: outside.y });
  input({ type: 'mouseDown', x: outside.x, y: outside.y, button: 'left', clickCount: 1 });
  input({ type: 'mouseUp', x: outside.x, y: outside.y, button: 'left', clickCount: 1 });
  check('Ein Klick ausserhalb schliesst das Panel', await waitFor(`!document.querySelector('.notice-panel')`, 1500));
  await openPanelAtBell();

  // Kontextmenue einer Zeile (Rechtsklick am Mauszeiger): gelesen; das Panel bleibt dabei offen
  const box = await ctx.run(`(() => { const r = document.querySelector('${PANEL} .notice-card[data-id="seerr-1-approved"]').getBoundingClientRect(); return { x: Math.round(r.left + r.width / 2), y: Math.round(r.top + r.height / 2) }; })()`);
  input({ type: 'mouseMove', x: box.x, y: box.y });
  input({ type: 'mouseDown', x: box.x, y: box.y, button: 'right', clickCount: 1 });
  input({ type: 'mouseUp', x: box.x, y: box.y, button: 'right', clickCount: 1 });
  await waitFor(`!!document.querySelector('.menu.open:not(.closing):not(.panel)')`, 2000);
  const menu1 = await ctx.run(`[...document.querySelectorAll('.menu:not(.closing):not(.panel) .menu-item .lbl')].map((l) => l.textContent)`);
  check('Kontextmenue einer Mitteilung: Als gelesen markieren, Entfernen; das Panel bleibt offen', JSON.stringify(menu1) === JSON.stringify(['Als gelesen markieren', 'Entfernen']) && !!(await ctx.run(`document.querySelector('${PANEL}')`)), JSON.stringify(menu1));
  // Escape geht zuerst an das Menue: das Panel bleibt
  input({ type: 'keyDown', keyCode: 'Escape' });
  check('Escape schliesst zuerst das Kontextmenue, das Panel bleibt', (await waitFor(`!document.querySelector('.menu:not(.panel)')`, 1500)) && !!(await ctx.run(`document.querySelector('${PANEL}')`)));
  // Ein Kontextmenue am Mauszeiger klappt seine Zeile nicht auf: sie bekommt kein aria-expanded (sonst saehe ein Bildschirmleser eine "reduzierte" Zeile)
  check('Die Zeile traegt nach dem Kontextmenue kein aria-expanded', await ctx.run(`!document.querySelector('${PANEL} .notice-card[data-id="seerr-1-approved"]').hasAttribute('aria-expanded')`));
  input({ type: 'mouseDown', x: box.x, y: box.y, button: 'right', clickCount: 1 });
  input({ type: 'mouseUp', x: box.x, y: box.y, button: 'right', clickCount: 1 });
  await waitFor(`!!document.querySelector('.menu.open:not(.closing):not(.panel)')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.menu:not(.closing):not(.panel) .menu-item')].find((b) => b.textContent.includes('Als gelesen markieren')).click()`);
  check('Gelesen: die Zeile ohne Punkt, an der Glocke "1 neue", das Panel steht noch', (await waitFor(`!document.querySelector('${PANEL} .notice-card[data-id="seerr-1-approved"]').classList.contains('unread')`, 3000)) && /1 neue/.test((await dot()).label) && !!(await ctx.run(`document.querySelector('${PANEL}')`)));
  // Menue "Mehr": Alle gelesen
  await ctx.run(`document.querySelector('${PANEL} .notice-panel-more').click()`);
  await waitFor(`!!document.querySelector('.menu.open:not(.closing):not(.panel)')`, 2000);
  const menu2 = await ctx.run(`[...document.querySelectorAll('.menu:not(.closing):not(.panel) .menu-item')].map((b) => ({ l: b.querySelector('.lbl').textContent, danger: b.classList.contains('danger') }))`);
  check('Menue "Mehr": Alle gelesen, Alle entfernen (rot)', menu2.length === 2 && menu2[0].l === 'Alle gelesen' && menu2[1].l === 'Alle entfernen' && menu2[1].danger, JSON.stringify(menu2));
  await ctx.run(`[...document.querySelectorAll('.menu:not(.closing):not(.panel) .menu-item')].find((b) => b.textContent.includes('Alle gelesen')).click()`);
  check('Alle gelesen: kein Punkt mehr, weder an den Zeilen noch an der Glocke', (await waitFor(`!document.querySelector('${PANEL} .notice-card.unread')`, 3000)) && (await waitFor(`${BELL}.querySelector('.notice-dot').hidden`, 3000)) && (await dot()).label === 'Mitteilungen');

  // Antippen oeffnet den Titel (nicht in der Mediathek: seine Seite bei Seerr), nie eine Wiedergabe; das Panel schliesst sich
  await ctx.run(`document.querySelector('${PANEL} .notice-card[data-id="seerr-2-available"]').click()`);
  check('Antippen oeffnet den Titel (hier seine Seite bei Seerr) und schliesst das Panel', (await waitFor(`location.hash === '#/seerr/movie/90002' && document.querySelector('.seerr-page .detail-title')?.textContent === 'Anfrage 90002'`, 6000)) && (await waitFor(`!document.querySelector('.notice-panel')`, 1500)), await ctx.run('location.hash'));
  await ctx.run(`history.back()`);
  await waitFor(`location.hash !== '#/seerr/movie/90002'`, 5000);
  await ctx.wait(600);

  // Alle entfernen: leer, und nichts kommt beim naechsten Abgleich wieder
  await openPanelAtBell();
  await ctx.run(`document.querySelector('${PANEL} .notice-panel-more').click()`);
  await waitFor(`!!document.querySelector('.menu.open:not(.closing):not(.panel)')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.menu:not(.closing):not(.panel) .menu-item')].find((b) => b.textContent.includes('Alle entfernen')).click()`);
  check('Alle entfernen: "Keine Mitteilungen" mit Hinweis, das Menue "Mehr" gesperrt, keine Fusszeile', await waitFor(`!document.querySelector('${PANEL} .notice-card') && /Keine Mitteilungen/.test(document.querySelector('${PANEL} .page-status')?.textContent ?? '') && document.querySelector('${PANEL} .notice-panel-more').disabled && document.querySelector('${PANEL} .notice-panel-foot').hidden`, 3000));
  await ctx.run(`window.jc.notificationsSync({ force: true })`);
  await ctx.wait(300);
  check('...der naechste Abgleich bringt die entfernten nicht wieder', (await cards()).length === 0);
  await ctx.capture(path.join(out, 'N-03-leer.png'));

  // ---------- Einstellungen > Mitteilungen ----------
  await go('#/settings/notifications', `!!document.querySelector('.settings-panel .toggle, .settings-panel [role=switch], .settings-panel input[type=checkbox]')`);
  await ctx.wait(400);
  const labels = () => ctx.run(`[...document.querySelectorAll('.settings-panel .setting-label')].map((l) => l.textContent)`);
  const l1 = await labels();
  // Seit P18 steht unter dem Hauptschalter "Mitteilungen des Systems" (eigenes Szenario system-notify.js)
  check('Einstellungen: Hauptschalter, Mitteilungen des Systems und die Arten; "Neue Anfragen" nur fuer Konten, die alle Anfragen sehen', JSON.stringify(l1) === JSON.stringify(['Mitteilungen', 'Mitteilungen des Systems', 'Verfügbar', 'Erste Folgen verfügbar', 'Genehmigt', 'Abgelehnt', 'Fehlgeschlagen']), JSON.stringify(l1));
  check('...der Bereich steht in der Liste der Einstellungen', await ctx.run(`[...document.querySelectorAll('.settings-nav a, .settings-nav button')].some((a) => /Mitteilungen/.test(a.textContent))`));
  await ctx.capture(path.join(out, 'N-04-einstellungen.png'));
  const mainToggle = `[...document.querySelectorAll('.settings-panel .setting')].find((s) => s.querySelector('.setting-label')?.textContent === 'Mitteilungen').querySelector('.setting-control button, .setting-control input, .setting-control [role=switch]')`;
  await ctx.run(`${mainToggle}.click()`);
  check('Ausschalten: die Arten verschwinden, der Hinweis sagt, was aus heisst', await waitFor(`(() => { const l = [...document.querySelectorAll('.settings-panel .setting-label')].map((x) => x.textContent); return l.length === 1 && /Ausgeschaltet fragt die App Seerr nicht/.test(document.querySelector('.settings-panel').textContent); })()`, 3000));
  // In der ausgeschalteten Zeit: abgelehnt
  await debug('request?id=3&status=3');
  const beforeOff = lists();
  await openPanelAtBell();
  await ctx.wait(500);
  check('Ausgeschaltet: das Panel gleicht nicht ab (keine Abfrage bei Seerr) und sagt, dass Mitteilungen aus sind', lists() === beforeOff && /Mitteilungen sind ausgeschaltet/.test(await panelStatus()), `Abrufe ${beforeOff} -> ${lists()}`);
  check('...und kein Punkt an der Glocke', !(await dot()).shown);
  await closePanelEsc();
  await go('#/settings/notifications', `!!document.querySelector('.settings-panel .setting')`);
  await ctx.wait(300);
  await ctx.run(`${mainToggle}.click()`);
  await waitFor(`[...document.querySelectorAll('.settings-panel .setting-label')].length > 1`, 3000);
  await waitFor(`window.jc.notifications().then((d) => d.preferences.enabled)`, 3000); // die Oberflaeche schaltet vor der Antwort der Rueckseite um
  await openPanelAtBell();
  await ctx.wait(800);
  check('Wieder eingeschaltet: der erste Abgleich ist still (die Ablehnung aus der ausgeschalteten Zeit kommt nicht nach)', lists() > beforeOff && (await cards()).length === 0, `Abrufe ${lists()}`);
  await debug('request?id=3&status=5');
  await ctx.run(`window.jc.notificationsSync({ force: true })`);
  check('...danach kommt Neues wie gewohnt (bei offenem Panel sofort in der Liste)', await waitFor(`!!document.querySelector('${PANEL} .notice-card[data-id="seerr-3-available"]')`, 4000));

  // ---------- Verwalter: neue Anfragen anderer ----------
  SEERR.permissions = 16 | 32;
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`); // neue Pruefung: Rechte des Benutzers
  await waitFor(`!!document.querySelector('.topbar')`, 9000);
  await ctx.wait(1500);
  await ctx.run(`window.jc.notificationsSync({ force: true })`); // Ausgangsstand mit der Liste aller
  await debug('requests?count=1&open=1&by=3');
  SEERR.requests.at(-1).createdAt = new Date().toISOString(); // eben erst gestellt (die Zeitstempel des Testservers liegen sonst in der Vergangenheit)
  await ctx.run(`window.jc.notificationsSync({ force: true })`);
  await openPanelAtBell();
  const c3 = await cards();
  const fresh = c3.find((c) => /newRequest$/.test(c.id));
  check('Verwalter: "Neue Anfrage" mit dem Namen dessen, der angefragt hat, Stand "Angefragt"', !!fresh && fresh.title === 'Neue Anfrage' && fresh.text === 'ben hat „Anfrage 90004“ angefragt.' && fresh.tag === 'Angefragt', JSON.stringify(c3));
  await closePanelEsc();
  await go('#/notifications', `!!document.querySelector('.notices-page .notice-card')`);
  check('Die Seite #/notifications (TV) zeigt dieselben Zeilen aus demselben Modul', (await ctx.run(`[...document.querySelectorAll('.notices-page .notice-card')].map((c) => c.dataset.id).join()`)) === c3.map((c) => c.id).join());
  await go('#/settings/notifications', `!!document.querySelector('.settings-panel .setting')`);
  await ctx.wait(400);
  check('...und in den Einstellungen die Art "Neue Anfragen"', (await labels()).includes('Neue Anfragen'), JSON.stringify(await labels()));

  // ---------- Seerr getrennt: Mitteilungen und Einstellungen gehen mit ----------
  await ctx.run(`window.jc.seerrDisconnect().then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.topbar')`, 9000);
  await ctx.wait(800);
  const disconnected = await dot();
  check('Seerr getrennt: die Glocke bleibt, ohne Zahl, kein Punkt', disconnected.bell && !disconnected.shown && disconnected.label === 'Mitteilungen', JSON.stringify(disconnected));
  await openPanelAtBell();
  check('...die Mitteilungen zu Seerr sind weg; das Panel sagt, was ohne Seerr dort steht', /Hier stehen Neuerungen der App und, wenn Seerr verbunden ist/.test(await panelStatus()) && (await cards()).length === 0);
  await closePanelEsc();
  // Die Seite #/notifications (TV-Ansicht, sonst nur ueber die Adresse) zeigt dieselben Zeilen aus demselben Modul
  await go('#/notifications', `!!document.querySelector('.notices-page')`);
  check('Die Seite #/notifications bleibt (TV): Titel, leer mit demselben Hinweis', (await ctx.run(`document.querySelector('.notices-page .page-title')?.textContent`)) === 'Mitteilungen' && /Hier stehen Neuerungen der App und, wenn Seerr verbunden ist/.test(await ctx.run(`document.querySelector('.notices-page .page-status')?.textContent ?? ''`)));
  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.topbar')`, 9000);
  await ctx.wait(800);
  check('...neu verbunden: keine alten Mitteilungen mehr', await ctx.run(`window.jc.notifications().then((d) => d.active && d.items.length === 0)`));

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
