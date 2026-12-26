// Updater (JC_DEV=1, JC_FAKE_MPV=1): Die Update-Quelle ist fest eingebaut, weder zu sehen noch zu aendern (auch nicht ueber die Schnittstelle). Pruefen, Glaskapsel oben rechts (seit 1.2.129 die einzige
// Meldung), Herunterladen mit Fortschritt, Abbrechen, Installieren (Installer und Beenden sind ersetzt), automatische Pruefung. Echter Weg durch Electron: net.fetch gegen einen lokalen Webserver.
//   Mit zusaetzlichem Startargument --updated prueft es auch den Hinweis "Aktualisiert auf Version ...".
const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');
const http = require('node:http');
const crypto = require('node:crypto');
const { server } = require('../mock-server');
const { DEFAULT_UPDATE_SOURCE } = require('../../src/main/config');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const page = (js) => ctx.run(js);
  const updater = ctx.updater;
  const errors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level === 'warning' || e.level >= 2) errors.push(`[${e.level}] ${e.message} (${e.sourceId}:${e.lineNumber})`);
  });

  // ---------- Update-Quelle: lokaler Webserver mit latest.json und einem 6-MB-Schein-Installer (langsam, damit der Fortschritt sichtbar wird) ----------
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'jc-upd-ui-'));
  const publish = (version, notes) => {
    const data = crypto.randomBytes(6 * 1024 * 1024);
    const file = `Jellycloud-Player-Setup-${version}.exe`;
    fs.writeFileSync(path.join(root, file), data);
    fs.writeFileSync(path.join(root, 'latest.json'), JSON.stringify({ version, file, size: data.length, sha512: crypto.createHash('sha512').update(data).digest('hex'), date: '2026-11-04T10:00:00Z', notes }));
    return { data, file };
  };
  let { file } = publish('0.0.99', 'Neu: Updater\nBehoben: Streifen am Rand');
  let slow = true;
  const src = http.createServer((req, res) => {
    const name = decodeURIComponent(req.url.split('?')[0].slice(1));
    const f = path.join(root, path.basename(name));
    if (!fs.existsSync(f)) return res.writeHead(404).end();
    const buf = fs.readFileSync(f);
    res.writeHead(200, { 'content-length': buf.length });
    if (!slow || name === 'latest.json') return res.end(buf);
    let at = 0;
    const timer = setInterval(() => {
      if (res.destroyed) return clearInterval(timer);
      res.write(buf.subarray(at, at + 131072));
      at += 131072;
      if (at >= buf.length) {
        clearInterval(timer);
        res.end();
      }
    }, 40);
    res.on('close', () => clearInterval(timer));
  });
  await new Promise((r) => src.listen(0, '127.0.0.1', r));
  const SRC = `http://127.0.0.1:${src.address().port}/`;

  // Installer und Beenden sind ersetzt: nichts wird wirklich gestartet. "Installiert" wird so, als laefe die gepackte App.
  const launched = [];
  let quits = 0;
  updater.launch = (f, args) => launched.push({ f, args });
  updater.quit = () => quits++;
  updater.packaged = true;
  updater.current = '0.0.98'; // Ausgangsversion vor dem ersten Test-Update 0.0.99
  updater._publish({}); // so sieht die Oberflaeche den ersetzten Stand

  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  ctx.win.setContentSize(1280, 800);
  await ctx.wait(500);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:${server.address().port}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);

  const toasts = () => page(`[...document.querySelectorAll('.notice-cap.in')].map((t) => t.textContent.trim())`);
  const upd = () => page(`document.querySelector('.upd-text')?.textContent ?? ''`);
  const btns = () => page(`[...document.querySelectorAll('.upd-buttons button')].map((b) => b.textContent.trim() + (b.disabled ? ' (aus)' : ''))`);
  // Was oben rechts steht: "Zeile 1 / Zeile 2", leer ohne Kapsel
  const cap = () => page(`[...document.querySelectorAll('.topbar .upd-cap:not([hidden]) .upd-cap-text > *')].map((s) => s.textContent).join(' / ')`);
  const capIs = (text, ms = 3000) => waitFor(async () => (await cap()) === text, ms);
  const clickBtn =(label) => page(`[...document.querySelectorAll('.upd-buttons button')].find((b) => b.textContent.trim() === ${JSON.stringify(label)})?.click()`);

  // ---------- Hinweis nach einem Update (Start durch den Installer mit --updated) ----------
  const flagged = process.argv.includes('--updated');
  const hello = (await toasts()).join(' | ');
  check(flagged ? 'Start mit --updated: "Neu: ..." oder, ohne Neuerungen, "Aktualisiert auf Version ..." wird gezeigt' : 'Normaler Start: kein Hinweis auf ein Update', flagged ? /^Neu: |Aktualisiert auf Version \d/.test(hello) : !/Aktualisiert/.test(hello), hello);

  // ---------- Allgemein: die Update-Quelle ist weder zu sehen noch zu aendern ----------
  await page(`location.hash = '#/settings/general'`);
  const autoSwitch = `document.querySelector('.settings-panel .switch[aria-label="Automatisch nach Updates suchen"]')`;
  await waitFor(() => page(`!!${autoSwitch}`));
  check('Allgemein: Schalter "Automatisch nach Updates suchen" ist standardmaessig an', (await page(`${autoSwitch}.getAttribute('aria-checked')`)) === 'true');
  check('Von der Update-Quelle ist nichts zu sehen: die Gruppe Updates hat genau eine Zeile, kein Eingabefeld, kein Text "Quelle"', await page(`(() => {
    const g = [...document.querySelectorAll('.settings-block')].find((b) => b.querySelector('.group-title')?.textContent.trim().toLowerCase() === 'updates');
    const panel = document.querySelector('.settings-panel');
    return !!g && g.querySelectorAll('.setting').length === 1 && !g.querySelector('input, select') && !/quelle|source/i.test(g.innerText) && !panel.querySelector('.upd-source');
  })()`));
  check('Die Quelle ist fest eingebaut (GitHub-Releases) und steht in keiner Einstellung', updater.getSource() === DEFAULT_UPDATE_SOURCE && !('updateSource' in ctx.config.settings.general) && !('updateCustom' in ctx.config.settings.general), `${updater.getSource()} / ${JSON.stringify(Object.keys(ctx.config.settings.general))}`);
  // Auch ueber die Schnittstelle laesst sie sich nicht setzen: der Versuch wird verworfen, der Rest wird gespeichert
  await page(`window.jc.setSettings({ general: { updateSource: 'https://evil.example/', updateCustom: true, autoUpdate: true } })`);
  await ctx.wait(300);
  check('Ein Versuch, die Quelle ueber die Oberflaeche zu setzen, wird verworfen (nichts gespeichert, Quelle unveraendert)', !('updateSource' in ctx.config.settings.general) && !('updateCustom' in ctx.config.settings.general) && updater.getSource() === DEFAULT_UPDATE_SOURCE, JSON.stringify(ctx.config.settings.general));
  check('Die automatische Pruefung laeuft in den Szenarien nicht (kein Zeitplan, kein Netz)', updater._timer === null);

  // Ab hier laeuft der Updater gegen Testquellen (die feste Quelle bleibt unberuehrt)
  updater.getSource = () => 'http://127.0.0.1:9/';

  // ---------- Info: Quelle nicht erreichbar ----------
  await page(`location.hash = '#/settings/about'`);
  await waitFor(async () => (await upd()) !== '');
  check('Info: "Noch nicht nach Updates gesucht" und Knopf zum Suchen', /Noch nicht nach Updates gesucht/.test(await upd()) && (await btns()).join() === 'Nach Updates suchen', `${await upd()} / ${(await btns()).join()}`);
  await clickBtn('Nach Updates suchen');
  await waitFor(async () => /nicht erreichbar/.test(await upd()), 8000);
  check('Quelle nicht erreichbar: Fehlertext, als Fehler gekennzeichnet, nur der Knopf zum erneuten Suchen (kein "Quelle einstellen")', /nicht erreichbar/.test(await upd()) && (await page(`document.querySelector('.upd-text').classList.contains('bad')`)) && (await btns()).join() === 'Nach Updates suchen', `${await upd()} / ${(await btns()).join()}`);
  check('Ohne Update steht oben rechts nichts', (await cap()) === '', await cap());

  // ---------- Update im Hintergrund gefunden (nicht auf der Info-Seite) ----------
  updater.getSource = () => SRC;
  await page(`location.hash = '#/settings/general'`);
  await ctx.wait(500);
  await updater.check({ manual: false });
  await ctx.capture(path.join(out, 'U-01-general-source.png'));
  // ---------- Die Kapsel oben rechts: im Glas der Leiste, sonst meldet nichts das Update ----------
  check('Oben rechts steht "Update verfügbar", darunter die Version', await capIs('Update verfügbar / Version 0.0.99'), await cap());
  const still = () => waitFor(() => page(`!document.querySelector('.upd-cap').getAnimations().length`), 3000); // eingeblendet
  await still();
  const LOOK = `(() => { const [c, p] = ['.upd-cap', '.navpill'].map((s) => document.querySelector(s)); if (!c || c.hidden) return null; const [a, b, x] = [c, p, c.querySelector('.upd-cap-text')].map((e) => e.getBoundingClientRect());
    const [s, g] = [c, p].map((e) => getComputedStyle(e)); const reiter = p.querySelector('.nav').getBoundingClientRect(); const wer = p.querySelector('.who').getBoundingClientRect();
    return { anders: ['backgroundImage', 'backgroundColor', 'backdropFilter', 'borderTopColor', 'borderTopWidth', 'borderTopLeftRadius', 'boxShadow'].filter((k) => s[k] !== g[k]), oben: +(a.top - b.top).toFixed(1), hoehe: [a.height, b.height].map((x) => +x.toFixed(1)), breite: +a.width.toFixed(1),
      rechts: Math.round(innerWidth - a.right - parseFloat(getComputedStyle(p.parentNode).paddingRight)), frei: Math.round(a.left - b.right), text: Math.round(x.width), ragt: x.width > 0 && (x.left < a.left + 8 || x.right > a.right - 8), name: c.getAttribute('aria-label'), titel: c.title }; })()`;
  const l1 = await page(LOOK);
  check('...im selben Glas, gleich hoch und auf einer Hoehe mit der Leiste in der Mitte, rechts am Rand der Seite', !!l1 && !l1.anders.length && l1.oben === 0 && l1.hoehe[0] === l1.hoehe[1] && l1.rechts === 0 && l1.frei >= 18 && l1.text > 60 && !l1.ragt, JSON.stringify(l1));
  await ctx.capture(path.join(out, 'U-01b-kapsel.png'));
  const inMenu = async () => {
    await page(`document.querySelector('.tool.who').click()`);
    await waitFor(() => page(`!!document.querySelector('.menu.open:not(.closing)')`), 2000);
    const text = await page(`document.querySelector('.menu.open:not(.closing)').innerText`);
    await page(`document.querySelector('.tool.who').click()`);
    await waitFor(() => page(`!document.querySelector('.menu')`), 2000);
    return text;
  };
  const m1 = await inMenu();
  check('Ein Ereignis, eine Meldung: kein Hinweis unten, kein Punkt am Profil, nichts davon im Profilmenue, und gemerkt wird auch nichts', (await toasts()).length === 0 && !/0\.0\.99|Update/.test(m1) && !(await page(`/0\\.0\\.99/.test(document.querySelector('.tool.who').title) || getComputedStyle(document.querySelector('.tool.who'), '::after').content !== 'none'`)) && !('updateSeen' in ctx.config.settings.general), JSON.stringify({ unten: await toasts(), m1 }));
  // Ein echter Klick ganz am Rand: die ganze Kapsel ist der Knopf
  const edge = await page(`(() => { const r = document.querySelector('.upd-cap').getBoundingClientRect(); return { x: Math.round(r.left + 3), y: Math.round(r.top + r.height / 2) }; })()`);
  for (const type of ['mouseMove', 'mouseDown', 'mouseUp']) ctx.win.webContents.sendInputEvent({ type, ...edge, button: 'left', clickCount: 1 });
  check('Ein Klick darauf, auch am Rand, fuehrt zu Einstellungen > Info', await waitFor(() => page(`location.hash === '#/settings/about'`), 3000), await page('location.hash'));
  ctx.win.webContents.sendInputEvent({ type: 'mouseMove', x: 640, y: 700 });
  check('...und die Kapsel bleibt stehen', (await cap()) === 'Update verfügbar / Version 0.0.99', await cap());
  // Dasselbe mit der Tastatur: gleich nach dem Profil, mit sichtbarem Fokus
  await page(`location.hash = '#/settings/general'`);
  await waitFor(() => page(`!!${autoSwitch}`));
  await page(`document.querySelector('.tool.who').focus()`);
  for (const type of ['keyDown', 'keyUp']) ctx.win.webContents.sendInputEvent({ type, keyCode: 'Tab' });
  const byKey = await waitFor(() => page(`document.activeElement === document.querySelector('.upd-cap')`), 2000);
  const ring = await page(`(() => { const s = getComputedStyle(document.querySelector('.upd-cap')); return s.outlineStyle + ' ' + s.outlineWidth; })()`);
  ctx.win.webContents.sendInputEvent({ type: 'keyDown', keyCode: 'Enter' });
  ctx.win.webContents.sendInputEvent({ type: 'char', keyCode: '\r' }); // erst das Zeichen loest bei einem Knopf den Klick aus
  ctx.win.webContents.sendInputEvent({ type: 'keyUp', keyCode: 'Enter' });
  check('Mit der Tastatur folgt sie auf das Profil, zeigt den Fokus, und Enter fuehrt ebenfalls dorthin', byKey && /^solid [12]/.test(ring) && (await waitFor(() => page(`location.hash === '#/settings/about'`), 3000)), JSON.stringify({ byKey, ring, hash: await page('location.hash') }));

  // ---------- Info: verfuegbar ----------
  await waitFor(async () => /ist verfügbar/.test(await upd()));
  check('Info: "Version 0.0.99 ist verfuegbar (6 MB)"', /Version 0\.0\.99 ist verfügbar \(6 MB\)/.test(await upd()), await upd());
  check('Info: Neuigkeiten aus latest.json (mehrzeilig)', await page(`(() => { const n = document.querySelector('.upd-notes'); return !n.hidden && /Neu: Updater/.test(n.textContent) && /Behoben: Streifen am Rand/.test(n.textContent); })()`));
  check('Info: Knoepfe "Herunterladen" und "Nach Updates suchen"', (await btns()).join() === 'Herunterladen,Nach Updates suchen', (await btns()).join());
  await ctx.capture(path.join(out, 'U-02-about-available.png'));

  // ---------- Noch einmal von Hand suchen: das gefundene Update bleibt oben stehen, bis eine Suche keines mehr findet ----------
  await page(`window.__capGone = 0; new MutationObserver(() => { if (document.querySelector('.upd-cap').hidden) window.__capGone++; }).observe(document.querySelector('.upd-cap'), { attributes: true })`);
  updater.getSource = () => 'http://127.0.0.1:9/';
  await clickBtn('Nach Updates suchen');
  await waitFor(async () => /nicht erreichbar/.test(await upd()), 8000);
  const failed = await cap();
  updater.getSource = () => SRC;
  await clickBtn('Nach Updates suchen');
  await waitFor(async () => /ist verfügbar/.test(await upd()));
  check('Eine neue Suche von Hand (gescheitert, dann erfolgreich) nimmt die Kapsel nicht weg, auch nicht fuer einen Moment', failed === 'Update verfügbar / Version 0.0.99' && (await cap()) === failed && (await page('window.__capGone')) === 0, JSON.stringify({ failed, danach: await cap(), weg: await page('window.__capGone') }));

  // ---------- Herunterladen mit Fortschritt, dann Abbrechen ----------
  await clickBtn('Herunterladen');
  await waitFor(() => page(`!document.querySelector('.upd-bar').hidden && parseInt(document.querySelector('.upd-bar i').style.width) >= 8`), 6000);
  await page(`window.__cancelBtn = document.querySelector('.upd-buttons button')`);
  const w1 = await page(`parseInt(document.querySelector('.upd-bar i').style.width)`);
  check('Fortschrittsbalken sichtbar, Text nennt Version und Prozent', (await page(`!document.querySelector('.upd-bar').hidden`)) && /Lade Version 0\.0\.99 … \d+ %/.test(await upd()), `${w1} % / ${await upd()}`);
  check('Waehrend des Ladens nur der Knopf "Abbrechen"', (await btns()).join() === 'Abbrechen', (await btns()).join());
  check('Oben rechts steht dabei "Update wird geladen"', (await cap()) === 'Update wird geladen / Version 0.0.99', await cap());
  await ctx.capture(path.join(out, 'U-03-about-downloading.png'));
  await waitFor(() => page(`parseInt(document.querySelector('.upd-bar i').style.width) > ${w1}`), 4000);
  const w2 = await page(`parseInt(document.querySelector('.upd-bar i').style.width)`);
  check('Der Balken waechst', w2 > w1, `${w1} -> ${w2} %`);
  check('Der Knopf bleibt derselbe Knoten (Fokus geht beim Fortschritt nicht verloren)', await page(`document.querySelector('.upd-buttons button') === window.__cancelBtn`));
  await clickBtn('Abbrechen');
  await waitFor(async () => /ist verfügbar/.test(await upd()), 4000);
  check('Abbrechen: zurueck auf "verfuegbar", Balken weg, kein Fehler', /Version 0\.0\.99 ist verfügbar/.test(await upd()) && (await page(`document.querySelector('.upd-bar').hidden`)) && !(await page(`document.querySelector('.upd-text').classList.contains('bad')`)) && (await cap()) === 'Update verfügbar / Version 0.0.99', `${await upd()} / ${await cap()}`);
  check('...keine halbe Datei im Download-Ordner', !fs.existsSync(updater.dir) || fs.readdirSync(updater.dir).length === 0, JSON.stringify(fs.existsSync(updater.dir) ? fs.readdirSync(updater.dir) : []));

  // ---------- Herunterladen bis zum Ende ----------
  slow = false;
  await clickBtn('Herunterladen');
  await waitFor(async () => /heruntergeladen und geprüft/.test(await upd()), 15000);
  check('Fertig: "heruntergeladen und geprueft", Knopf "Installieren und neu starten"', /Version 0\.0\.99 ist heruntergeladen und geprüft/.test(await upd()) && (await btns()).join() === 'Installieren und neu starten', `${await upd()} / ${(await btns()).join()}`);
  check('Oben rechts steht dann "Update bereit"', (await cap()) === 'Update bereit / Version 0.0.99', await cap());
  const done = path.join(updater.dir, file);
  check('Installer liegt vollstaendig und unveraendert im Download-Ordner', fs.existsSync(done) && fs.statSync(done).size === 6 * 1024 * 1024 && fs.readdirSync(updater.dir).length === 1, JSON.stringify(fs.readdirSync(updater.dir)));
  await ctx.capture(path.join(out, 'U-04-about-ready.png'));

  // ---------- Installieren: nicht waehrend der Wiedergabe, dann wirklich ----------
  updater.canInstall = () => false;
  await clickBtn('Installieren und neu starten');
  await waitFor(async () => (await toasts()).some((t) => /nach der Wiedergabe/.test(t)), 3000);
  check('Waehrend der Wiedergabe: Hinweis "erst nach der Wiedergabe", nichts gestartet', (await toasts()).some((t) => /nach der Wiedergabe/.test(t)) && launched.length === 0 && quits === 0, (await toasts()).join(' | '));
  check('...das Update bleibt bereit', /heruntergeladen und geprüft/.test(await upd()));
  updater.canInstall = () => true;
  await clickBtn('Installieren und neu starten');
  await waitFor(() => launched.length === 1 && quits === 1, 4000);
  check('Installieren: Installer mit --updated /S --force-run gestartet, danach beendet sich die App', launched.length === 1 && quits === 1 && launched[0].f === done && launched[0].args.join(' ') === '--updated /S --force-run', JSON.stringify({ launched, quits }));
  check('...Anzeige "Installiere ..." ohne Knoepfe', /Installiere/.test(await upd()) && (await btns()).length === 0, await upd());

  // ---------- Automatische Pruefung: neue Version ----------
  updater._publish({ status: 'none' }); // der Test-Installer hat die App nicht beendet: Zustand zuruecksetzen
  check('Findet eine Suche kein Update mehr, ist die Kapsel weg', await capIs(''), await cap());
  fs.rmSync(done, { force: true });
  ({ file } = publish('0.1.00', 'Neu: noch mehr'));
  await page(`location.hash = '#/home'`);
  await waitFor(() => page(`!!document.querySelector('.hero-slide.active')`));
  await updater.check({ manual: false });
  check('Automatische Pruefung: die Kapsel nennt die neue Version 0.1.00, auf der Startseite wie ueberall', await capIs('Update verfügbar / Version 0.1.00'), await cap());
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'U-05-home.png'));
  // Neu aufgebaute Oberflaeche (erneute Anmeldung, Sprachwahl, "Neu laden")
  await page(`document.querySelector('.topbar').dataset.old = '1'; document.dispatchEvent(new CustomEvent('relogin'))`);
  await waitFor(() => page(`!!document.querySelector('.topbar:not([data-old])') && !!document.querySelector('.hero-slide.active')`));
  check('Auch die neu aufgebaute Oberflaeche zeigt sie, und unten kommt kein Hinweis dazu', (await cap()) === 'Update verfügbar / Version 0.1.00' && !(await toasts()).some((t) => /0\.1\.00/.test(t)), `${await cap()} / ${(await toasts()).join(' | ')}`);

  // ---------- Jede Breite, beide Sprachen, mit und ohne "Laeuft gerade": nie ueber der Leiste in der Mitte, kein Text ragt heraus ----------
  const bad = [];
  const shown = {};
  for (const language of ['de', 'en']) {
    await page(`import('./js/state.js').then((m) => m.updateSettings({ language: '${language}' })).then(() => { document.querySelector('.topbar').dataset.old = '1'; document.dispatchEvent(new CustomEvent('relocalize')); })`);
    await waitFor(() => page(`!!document.querySelector('.topbar:not([data-old]) .upd-cap:not([hidden])')`));
    await still();
    for (const width of [920, 1000, 1060, 1100, 1140, 1200, 1280, 1600, 1920]) {
      ctx.win.setContentSize(width, 800);
      await waitFor(() => page(`innerWidth === ${width}`), 2000);
      for (const status of ['available', 'downloading', 'ready']) {
        updater._publish(updater._found({ status, received: 100 }));
        await ctx.wait(60);
        for (const playing of [false, true]) {
          const l = await page(`(() => { const p = document.querySelector('.toolpill'); p.querySelector('.now-playing')?.remove(); if (${playing}) p.prepend(Object.assign(document.createElement('button'), { className: 'tool now-playing' })); return ${LOOK}; })()`);
          if (!l || l.frei < 18 || l.ragt || l.rechts !== 0 || l.oben !== 0 || l.hoehe[0] !== l.hoehe[1] || (l.text ? l.breite < l.text : l.breite !== l.hoehe[0]) || !/0\.1\.00/.test(l.titel)) bad.push({ language, width, status, playing, l });
          if (status === 'downloading') shown[`${language} ${width}${playing ? ' laeuft' : ''}`] = l?.text ?? null;
        }
      }
      if (width === 920 || width === 1100) {
        await page(`document.querySelector('.toolpill .now-playing')?.remove()`);
        await ctx.wait(150); // sonst zeigt die Aufnahme noch das Bild davor
        await ctx.capture(path.join(out, `U-06-${language}-${width}.png`));
      }
    }
  }
  check('In jeder Breite frei neben der Leiste, der Text ganz oder gar nicht (dann ein runder Knopf mit Tooltip)', !bad.length, JSON.stringify(bad.slice(0, 3)));
  check('...ab 1200 immer mit Text, ohne "Laeuft gerade" schon ab 1140, bei 920 nur das Symbol', ['de', 'en'].every((x) => shown[`${x} 1140`] > 60 && shown[`${x} 1200 laeuft`] > 60 && shown[`${x} 920`] === 0), JSON.stringify(shown));
  await page(`import('./js/state.js').then((m) => m.updateSettings({ language: 'de' })).then(() => void document.dispatchEvent(new CustomEvent('relocalize')))`);
  ctx.win.setContentSize(1280, 800);
  // ---------- Automatische Suche ausschalten ----------
  await page(`location.hash = '#/settings/general'`);
  await waitFor(() => page(`!!${autoSwitch}`));
  await page(`${autoSwitch}.click()`);
  await ctx.wait(700);
  check('Schalter "Automatisch nach Updates suchen" aus: gespeichert (die Quelle bleibt trotzdem unveraendert und unsichtbar)', ctx.config.settings.general.autoUpdate === false && !('updateSource' in ctx.config.settings.general));
  // ---------- Konsole sauber? ----------
  check('Konsole ohne Fehler und Warnungen', errors.length === 0, errors.slice(0, 4).join(' | '));

  src.close();
  server.close();
  fs.rmSync(root, { recursive: true, force: true });
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  if (pass !== results.length) process.exitCode = 1;
};
