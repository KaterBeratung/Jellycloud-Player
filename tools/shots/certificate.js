// Server mit selbst erstelltem Zertifikat (seit 1.2.127), mit dem Mock-Server hinter https:
//  - die Anmeldung nennt den Grund und bietet "Trotzdem verbinden" an; ein Klick erlaubt solche Zertifikate und meldet an (Bilder laden ebenso)
//  - angenommen wird nur, was die App selbst anfragt; der Schalter in den Einstellungen wirkt in beide Richtungen sofort
//  - leitet der Server auf http um, geht dorthin nichts, weder Kennwort noch Token (seit 1.2.132)
//  - Seerr verbinden: derselbe Weg, das Passwort bleibt stehen (es ging nicht hinaus)
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/certificate.js
const path = require('node:path');
const http = require('node:http');
const https = require('node:https');
const { session } = require('electron');
const { server } = require('../mock-server');
const { selfSigned } = require('../self-signed');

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
  /** Der Mock-Server hinter einem eigenen Zertifikat (jeder Aufruf ein anderes); seen: was bei ihm ankam. */
  const secure = () =>
    new Promise((r) => {
      const seen = [];
      const s = https.createServer(selfSigned(), (req, res) => {
        seen.push(req.url);
        if (!made.open || /System\/Info\/Public/.test(req.url)) return server.emit('request', req, res);
        res.writeHead(307, { location: made.open + req.url }).end();
      });
      const made = { seen, open: null, close: () => s.close() }; // open: dorthin leitet er alles ausser der Adresspruefung um
      s.listen(0, '127.0.0.1', () => r(Object.assign(made, { url: `https://127.0.0.1:${s.address().port}`, port: s.address().port })));
    });
  const jellyfin = await secure();
  const seerr = await secure();
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(60);
    }
    return false;
  };
  /** Tippt in ein Feld (wie von Hand: mit dem Ereignis "input"). */
  const type = (sel, value) => ctx.run(`(() => { const f = document.querySelector(${JSON.stringify(sel)}); f.value = ${JSON.stringify(value)}; f.dispatchEvent(new Event('input', { bubbles: true })); })()`);
  const allowed = () => ctx.config.settings.player.allowSelfSigned;
  const signIns = () => jellyfin.seen.filter((u) => /AuthenticateByName/.test(u)).length;

  // ---------- Anmeldung ----------
  ctx.win.setContentSize(1280, 860);
  await waitFor(`!!document.querySelector('.login-form')`);
  await ctx.wait(700);
  await type('.login-form input[inputmode=url]', jellyfin.url);
  await type('.login-form input[autocomplete=username]', 'demo');
  await type('.login-form input[type=password]', 'demo');
  await ctx.run(`document.querySelector('.login-form [type=submit]').click()`);
  const TRUST = `.login-form [data-action=trust]`;
  check('Anmeldung bei einem Server mit eigenem Zertifikat: der Grund steht da, mit "Trotzdem verbinden"', (await waitFor(`!!document.querySelector('${TRUST}')`)) && /Zertifikat dieses Servers/.test(await ctx.run(`document.querySelector('.login-form .form-error').textContent`)), await ctx.run(`document.querySelector('.login-form .form-error').textContent`));
  check('Nichts ging hinaus, nichts ist erlaubt', jellyfin.seen.length === 0 && allowed() === false);
  check('Der Fokus steht auf dem Knopf, die Felder gelten nicht als falsch', await ctx.run(`document.activeElement === document.querySelector('${TRUST}') && !document.querySelector('.login-form [aria-invalid]')`));
  await ctx.wait(600);
  await ctx.capture(path.join(out, 'Z-01-anmeldung.png'));
  await ctx.run(`document.querySelector('${TRUST}').click()`);
  check('"Trotzdem verbinden": angemeldet, die Startseite steht, der Schalter ist an', (await waitFor(`!!document.querySelector('.home .rows .row')`, 12000)) && signIns() === 1 && allowed() === true, `${signIns()} Anmeldungen`);
  check('Verbunden ueber https', (await ctx.run(`window.jc.getState().then((s) => s.servers[0]?.url)`)) === jellyfin.url);
  check('Bilder des Servers laden', await waitFor(`[...document.querySelectorAll('.home .thumb img')].some((i) => i.naturalWidth > 0)`));

  // ---------- Nur der eigene Server ----------
  const foreign = await session.fromPartition('own-certificates').fetch(`https://localhost:${seerr.port}/api/v1/status`).then(() => 'angenommen', (e) => e.message);
  check('Ein Rechner, den die App nicht selbst anfragt, bleibt abgelehnt', /ERR_CERT/.test(foreign), foreign);

  // ---------- Der Schalter wirkt sofort ----------
  const works = () => ctx.run(`window.jc.api('getViews').then(() => 'ja', (e) => e.code || e.message)`);
  await ctx.run(`window.jc.setSettings({ player: { allowSelfSigned: false } })`);
  const offNow = await works();
  await ctx.run(`window.jc.setSettings({ player: { allowSelfSigned: true } })`);
  const onNow = await works();
  check('Schalter aus: der Server ist gleich nicht mehr erreichbar; an: gleich wieder', offNow === 'OFFLINE' && onNow === 'ja', `aus: ${offNow}, an: ${onNow}`);

  // ---------- Leitet der Server auf http um, geht dorthin nichts ----------
  const leaked = [];
  const open = http.createServer((req, res) => {
    leaked.push(`${req.method} ${req.url}${req.headers.authorization ? ' mit Token' : ''}`);
    server.emit('request', req, res);
  });
  await new Promise((r) => open.listen(0, '127.0.0.1', r));
  jellyfin.open = `http://127.0.0.1:${open.address().port}`;
  const asked = jellyfin.seen.length;
  const signedIn = signIns();
  const answers = [
    await works(),
    await ctx.run(`window.jc.login({ url: ${JSON.stringify(jellyfin.url)}, username: 'demo', password: 'demo' }).then(() => 'ja', (e) => e.message)`),
    await ctx.run(`new Promise((r) => { const i = new Image(); i.onload = () => r('ja'); i.onerror = () => r('kein Bild'); i.src = document.querySelector('.home .thumb img').src.replace(/quality=[0-9]+/, 'quality=41'); })`)
  ];
  check('Umleitung auf http: Abfrage, Anmeldung und Bild scheitern, am Ziel kommt nichts an', !answers.includes('ja') && signIns() > signedIn && jellyfin.seen.length >= asked + 3 && leaked.length === 0, `${answers.join(' | ')}; am Ziel: ${leaked.slice(0, 3).join(', ') || 'nichts'}`);
  jellyfin.open = null;
  open.close();
  check('Danach antwortet der Server wieder', (await works()) === 'ja');

  // ---------- Seerr (Jellyfin hier ohne https, damit nur Seerr am Zertifikat scheitert) ----------
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  await ctx.run(`window.jc.setSettings({ player: { allowSelfSigned: false } }).then(() => window.jc.login({ url: 'http://127.0.0.1:${server.address().port}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.home .rows .row')`, 12000);
  await ctx.wait(500);
  await ctx.run(`location.hash = '#/settings/seerr'`);
  const S = '.settings-panel';
  await waitFor(`!!document.querySelector('${S} [data-action=seerr-password]')`);
  await type(`${S} input[inputmode=url]`, seerr.url);
  await type(`${S} input[autocomplete=username]`, 'demo');
  await type(`${S} input[type=password]`, 'demo');
  await ctx.run(`document.querySelector('${S} [data-action=seerr-password]').click()`);
  check('Seerr mit eigenem Zertifikat: derselbe Hinweis, das Passwort bleibt stehen', (await waitFor(`!!document.querySelector('${S} [data-action=trust]')`)) && (await ctx.run(`document.querySelector('${S} input[type=password]').value`)) === 'demo');
  await ctx.wait(500);
  await ctx.run(`document.querySelector('${S} [data-action=trust]').scrollIntoView({ block: 'center' })`);
  await ctx.wait(300);
  await ctx.capture(path.join(out, 'Z-02-seerr.png'));
  await ctx.run(`document.querySelector('${S} [data-action=trust]').click()`);
  check('"Trotzdem verbinden": Seerr ist verbunden', await waitFor(`!!document.querySelector('${S} .status-row[data-state=connected]')`, 10000), await ctx.run(`document.querySelector('${S}').innerText.slice(0, 200)`));

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  jellyfin.close();
  seerr.close();
  server.close();
  if (fail) process.exitCode = 1;
};
