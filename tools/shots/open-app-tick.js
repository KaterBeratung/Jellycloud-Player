// Abgleich bei offener App (Plan-Apple-B132 S6, Apple 119.9), mit dem Mock-Server auf eigenem Port. Das Szenario wartet echte Takte ab (rund 2,5 min):
//  - sichtbar: innerhalb eines Takts (60 s) gleichen die Mitteilungen ab und die Zahl am Reiter "Anfragen" folgt, ohne dass der Nutzer etwas tut;
//    die Seiten laden dabei nicht nach (das bleibt beim Viertelstunden-Takt)
//  - verdeckt: ueber einen ganzen Takt keine Abfrage an Seerr (weder Liste noch Zahl)
//  - Rueckkehr: die Verbindungspruefung bestaetigt Seerr, Zahl und Mitteilungen sind gleich wieder aktuell
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/open-app-tick.js
const { server, state, SEERR } = require('../mock-server');

module.exports = async (ctx) => {
  let pass = 0;
  let fail = 0;
  const check = (name, ok, detail = '') => {
    if (ok) pass++;
    else fail++;
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const consoleErrors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level >= 3) consoleErrors.push(`${e.message} (${e.sourceId}:${e.lineNumber})`);
  });
  const PORT = 8946;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const waitFor = async (js, ms = 9000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(100);
    }
    return false;
  };
  const N = require('../../src/shared/notifications');
  const TICK = N.INTERVAL_MS;
  const seen = (at) => state.log.filter((l) => l.at === at).length;
  const lists = () => seen('seerr:GET /request');
  const counts = () => seen('seerr:GET /request/count');
  const pages = () => seen('/Items list');
  const badgeIs = (n) => `(() => { const b = document.querySelector('.nav-link .tab-badge'); return !!b && !b.hidden && b.textContent === '${n}'; })()`;

  ctx.win.setContentSize(1280, 860);
  SEERR.permissions = 16 | 32 | 8; // verwalten, anfragen, Benutzer verwalten: die Zahl am Reiter und "Neue Anfrage"
  await debug('requests?count=2&open=2&by=3'); // zwei wartende Anfragen von "ben"
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.topbar')`);
  const started = await waitFor(badgeIs(2), 9000);
  await ctx.wait(2500); // die Abfragen des Aufbaus sind durch
  const DOT_SHOWN = `(() => { const d = document.querySelector('.tool.who .notice-dot'); return !!d && !d.hidden && getComputedStyle(d).display !== 'none'; })()`;
  check('Ausgangslage: zwei wartende Anfragen am Reiter, noch kein Punkt am Profil (erster Abgleich ist still)', started && !(await ctx.run(DOT_SHOWN)), JSON.stringify({ started }));

  // ---------- Sichtbar: der Takt gleicht ab ----------
  check('Regel: Takt 60 s, Mindestabstand 30 s, die Seiten jede Viertelstunde', TICK === 60000 && N.MIN_GAP_MS === 30000 && TICK * N.CONTENT_EVERY === 15 * 60000, JSON.stringify({ TICK, gap: N.MIN_GAP_MS, every: N.CONTENT_EVERY }));
  const l0 = lists();
  const c0 = counts();
  const p0 = pages();
  await debug('requests?count=1&open=1&by=3'); // eine dritte Anfrage kommt bei Seerr an; die App erfaehrt es nur ueber den Takt
  SEERR.requests.at(-1).createdAt = new Date().toISOString(); // eben erst gestellt (die Zeitstempel des Testservers liegen sonst in der Vergangenheit)
  const t0 = Date.now();
  const followed = await waitFor(badgeIs(3), TICK + 12000);
  const took = Date.now() - t0;
  check('Sichtbar: die Zahl am Reiter folgt innerhalb eines Takts von selbst', followed && took <= TICK + 6000, `${took} ms`);
  const noticed = await waitFor(DOT_SHOWN, 8000);
  check('Sichtbar: der Abgleich der Mitteilungen lief mit (Punkt am Profil fuer "Neue Anfrage")', noticed && lists() > l0 && counts() > c0, JSON.stringify({ noticed, lists: lists() - l0, counts: counts() - c0 }));
  check('Die Seiten laden im Minutentakt nicht nach (das bleibt bei der Viertelstunde)', pages() === p0, `${pages() - p0} Abrufe`);

  // ---------- Verdeckt: ueber einen ganzen Takt nichts ----------
  await ctx.run(`Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' }); document.dispatchEvent(new Event('visibilitychange'))`);
  await ctx.wait(1500); // was eben noch lief, ist durch
  const l1 = lists();
  const c1 = counts();
  await debug('requests?count=1&open=1&by=3'); // eine vierte Anfrage, waehrend das Fenster verdeckt ist
  SEERR.requests.at(-1).createdAt = new Date().toISOString();
  await ctx.wait(TICK + 5000);
  check('Verdeckt: ueber einen ganzen Takt keine Abfrage an Seerr (Liste und Zahl)', lists() === l1 && counts() === c1, JSON.stringify({ lists: lists() - l1, counts: counts() - c1 }));
  check('Verdeckt: die Zahl am Reiter steht noch', await ctx.run(badgeIs(3)));

  // ---------- Rueckkehr ----------
  await ctx.run(`delete document.visibilityState; document.dispatchEvent(new Event('visibilitychange'))`);
  const back = await waitFor(badgeIs(4), 9000);
  check('Rueckkehr: die Zahl am Reiter ist gleich wieder aktuell', back, JSON.stringify({ counts: counts() - c1 }));
  const synced = await (async () => {
    const end = Date.now() + 9000;
    while (Date.now() < end && lists() === l1) await ctx.wait(100);
    return lists() > l1;
  })();
  check('Rueckkehr: die Mitteilungen gleichen wieder ab', synced, `${lists() - l1} Abrufe`);

  check('Keine Fehler in der Konsole', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
