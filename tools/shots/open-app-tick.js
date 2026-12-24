// Abgleich bei offener App (Plan-Apple-B132 S6, Apple 119.9), mit dem Mock-Server auf eigenem Port. Das Szenario wartet echte Takte ab (rund 2,5 min):
//  - sichtbar: innerhalb eines Takts (60 s) gleichen die Mitteilungen ab, ohne dass der Nutzer etwas tut (Punkt am Profil fuer eine neue Anfrage);
//    die Seiten laden dabei nicht nach (das bleibt beim Viertelstunden-Takt)
//  - verdeckt: ueber einen ganzen Takt keine Abfrage an Seerr
//  - Rueckkehr: die Verbindungspruefung bestaetigt Seerr, die Mitteilungen sind gleich wieder aktuell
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
  const until = async (ok, ms) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ok()) return true;
      await ctx.wait(100);
    }
    return false;
  };
  const waitFor = (js, ms = 9000) => until(() => ctx.run(js).catch(() => false), ms);
  const N = require('../../src/shared/notifications');
  const TICK = N.INTERVAL_MS;
  const lists = () => state.log.filter((l) => l.at === 'seerr:GET /request').length;
  const asked = () => state.log.filter((l) => l.at.startsWith('seerr:')).length;
  const pages = () => state.log.filter((l) => l.at === '/Items list').length;
  // Ungelesene Mitteilungen: der Punkt am Profil, die Zahl in Worten in seinem Namen fuer Bildschirmleser
  const unread = () => ctx.run(`(() => { const w = document.querySelector('.tool.who'); const d = w?.querySelector('.notice-dot'); return !d || d.hidden || getComputedStyle(d).display === 'none' ? 0 : Number(/(\\d+) neue/.exec(w.getAttribute('aria-label'))?.[1] ?? NaN); })()`);
  /** Bei Seerr kommt eine Anfrage von "ben" an; die App erfaehrt es nur ueber den Abgleich. */
  const arrive = async () => {
    await debug('requests?count=1&open=1&by=3');
    SEERR.requests.at(-1).createdAt = new Date().toISOString(); // eben erst gestellt (die Zeitstempel des Testservers liegen sonst in der Vergangenheit)
  };

  ctx.win.setContentSize(1280, 860);
  SEERR.permissions = 16 | 32 | 8; // verwalten, anfragen, Benutzer verwalten: Verwalter bekommen "Neue Anfrage"
  await debug('requests?count=2&open=2&by=3'); // zwei wartende Anfragen von "ben"
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.topbar')`);
  const started = await until(() => lists() > 0, 9000);
  await ctx.wait(2500); // die Abfragen des Aufbaus sind durch
  check('Ausgangslage: der erste Abgleich lief still, noch kein Punkt am Profil', started && (await unread()) === 0, JSON.stringify({ started, unread: await unread() }));

  // ---------- Sichtbar: der Takt gleicht ab ----------
  check('Regel: Takt 60 s, Mindestabstand 30 s, die Seiten jede Viertelstunde', TICK === 60000 && N.MIN_GAP_MS === 30000 && TICK * N.CONTENT_EVERY === 15 * 60000, JSON.stringify({ TICK, gap: N.MIN_GAP_MS, every: N.CONTENT_EVERY }));
  const l0 = lists();
  const p0 = pages();
  await arrive();
  const t0 = Date.now();
  const noticed = await until(async () => (await unread()) === 1, TICK + 12000);
  const took = Date.now() - t0;
  check('Sichtbar: die Mitteilungen gleichen innerhalb eines Takts von selbst ab (Punkt am Profil, "1 neue")', noticed && took <= TICK + 6000 && lists() > l0, JSON.stringify({ took, lists: lists() - l0 }));
  check('Die Seiten laden im Minutentakt nicht nach (das bleibt bei der Viertelstunde)', pages() === p0, `${pages() - p0} Abrufe`);

  // ---------- Verdeckt: ueber einen ganzen Takt nichts ----------
  await ctx.run(`Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' }); document.dispatchEvent(new Event('visibilitychange'))`);
  await ctx.wait(1500); // was eben noch lief, ist durch
  const a1 = asked();
  const l1 = lists();
  await arrive(); // waehrend das Fenster verdeckt ist
  await ctx.wait(TICK + 5000);
  check('Verdeckt: ueber einen ganzen Takt keine Abfrage an Seerr, der Stand bleibt', asked() === a1 && (await unread()) === 1, JSON.stringify({ asked: asked() - a1, unread: await unread() }));

  // ---------- Rueckkehr ----------
  await ctx.run(`delete document.visibilityState; document.dispatchEvent(new Event('visibilitychange'))`);
  const back = await until(async () => (await unread()) === 2, 9000);
  check('Rueckkehr: die Mitteilungen sind gleich wieder aktuell ("2 neue")', back && lists() > l1, JSON.stringify({ unread: await unread(), lists: lists() - l1 }));

  check('Keine Fehler in der Konsole', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
