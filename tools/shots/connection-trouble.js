// Fehlt die Verbindung, sagen alle Seiten dasselbe (Plan-Apple-B132 S1, Apple 121.5 und 121.1), Mock-Server auf Port 8999:
//  - Mediathek ohne Server (503): "Über den Wolken ist gerade niemand" mit dem gemeinsamen Satz und dem Symbol der Lage, der Grund steht im
//    Verbindungsprotokoll; vor dem ersten Versuch kein Hinweis
//  - "Erneut versuchen" vergeblich: Hinweis "Server antwortet nicht" mit Symbol, die Seite bleibt; ein anderer Fehler (500) mit seiner eigenen kurzen
//    Meldung; eine Webseite statt des Servers (Anmeldeseite eines WLANs) zaehlt als fehlende Verbindung
//  - scheitern nur die Listen und die Anmeldung antwortet, laedt die Seite einmal von selbst nach und dann nicht mehr; der Takt der App ruht
//  - wechselt man waehrend des Versuchs die Seite, kommt kein Hinweis; gelingt er, auch nicht
//  - Gesehen und Favorit scheitern: der Hinweis sagt, was nicht geschah, und kurz den Grund (Apple `noteNotDone`)
//  - Startseite, beim ersten Laden kommt nur ein Teil: ohne einen einzigen Titel der Fehler statt "Noch nichts da", sonst steht sie da und holt die
//    fehlenden Reihen von selbst nach
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/connection-trouble.js
const path = require('node:path');
const fs = require('node:fs');
const { app } = require('electron');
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
  const PORT = 8999;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const W = 'Über den Wolken ist gerade niemand';
  const SENTENCE = 'Dein Server antwortet nicht. Prüf deine Verbindung oder versuch es gleich noch einmal.';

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
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const clearToasts = async () => {
    await ctx.run(`document.querySelector('.notice-cap.in .notice-cap-btn')?.click()`);
    await waitFor(`!document.querySelector('.notice-cap')`, 2000);
  };
  const toasts = () => ctx.run(`[...document.querySelectorAll('.notice-cap.in')].map((t) => ({ text: t.querySelector('.notice-cap-text')?.textContent ?? '', symbol: !!t.querySelector('.notice-cap-icon svg') }))`);
  const toastWith = (text, ms = 5000) => waitFor(`[...document.querySelectorAll('.notice-cap.in .notice-cap-text')].some((m) => m.textContent === ${JSON.stringify(text)})`, ms);
  const status = () => ctx.run(`(() => { const s = document.querySelector('.library .page-status[data-kind="failed"]'); return s ? { title: s.querySelector('h3')?.textContent ?? '', text: s.querySelector('p')?.textContent ?? '', trouble: s.dataset.trouble ?? '', icon: !!s.querySelector('.ps-notice .ico svg'), btn: s.querySelector('.ps-action .btn')?.textContent ?? '' } : null; })()`);
  const retry = () => ctx.run(`document.querySelector('.library .page-status[data-kind="failed"] .ps-action .btn').click()`);
  const logText = () => {
    try {
      return fs.readFileSync(path.join(app.getPath('userData'), 'logs', 'verbindung.log'), 'utf8');
    } catch {
      return '';
    }
  };

  await debug('fault?clear=1');
  await ctx.run(`location.hash = '#/home'`);
  await waitFor(`!!document.querySelector('.home .rows .row')`, 9000);

  // ---------- Mediathek ohne Server ----------
  // Der Takt der App (connection.js: 10 s nach jeder Pruefung) hier verkuerzt: er darf nicht laufen, solange der Server antwortet
  await ctx.run(`(() => { const real = (window.__realTimeout = window.setTimeout); window.setTimeout = (fn, ms, ...rest) => real(fn, ms === 10000 ? 400 : ms, ...rest); })()`);
  state.faults.lists = { how: '503', left: null };
  await clearToasts();
  state.log.length = 0;
  await ctx.run(`location.hash = '#/movies'`);
  check('Mediathek ohne Server: der gemeinsame Hinweis', await waitFor(`document.querySelector('.library .page-status[data-kind="failed"] h3')?.textContent === ${JSON.stringify(W)}`, 9000), JSON.stringify(await status()));
  const s0 = await status();
  check('...mit dem gemeinsamen Satz, dem Symbol der Lage und "Erneut versuchen"', s0?.text === SENTENCE && s0.trouble === 'noAnswer' && s0.icon && s0.btn === 'Erneut versuchen', JSON.stringify(s0));
  check('...vor dem ersten Versuch kein Hinweis', (await toasts()).length === 0, JSON.stringify(await toasts()));
  await ctx.wait(500);
  check('...der Grund steht im Verbindungsprotokoll', /Keine Verbindung \(keine Antwort\): Mediathek: /.test(logText()), logText().split('\n').slice(-3).join(' | '));
  await ctx.capture(path.join(out, 'CT-01-ohne-server.png'));
  await ctx.wait(3000);
  const tries = { lists: state.log.filter((l) => l.at.startsWith('fault 503')).length, checks: state.log.filter((l) => l.at === '/Users/Me').length };
  check('...die Anmeldung antwortet, nur die Listen nicht: einmal still nachgesehen und nachgeladen, dann ist Ruhe', tries.lists === 2 && tries.checks === 1, JSON.stringify(tries));
  await ctx.run(`void (window.setTimeout = window.__realTimeout)`);

  await retry();
  check('"Erneut versuchen" vergeblich: Hinweis "Server antwortet nicht"', await toastWith('Server antwortet nicht'), JSON.stringify(await toasts()));
  const t1 = (await toasts()).find((t) => t.text === 'Server antwortet nicht');
  check('...mit Symbol', !!t1?.symbol, JSON.stringify(t1));
  check('...die Seite zeigt weiter den Hinweis', (await status())?.title === W, JSON.stringify(await status()));
  await ctx.capture(path.join(out, 'CT-02-erneut-vergeblich.png'));

  // Ein anderer Fehler: die Seite nennt ihn, der Hinweis kurz dasselbe
  await clearToasts();
  state.faults.lists = { how: '500', left: null };
  await retry();
  check('Fehler 500: die Seite nennt den Fehler, nicht die Lage ohne Verbindung', await waitFor(`(() => { const s = document.querySelector('.library .page-status[data-kind="failed"]'); return !!s && !s.dataset.trouble && s.querySelector('h3')?.textContent !== ${JSON.stringify(W)}; })()`, 6000), JSON.stringify(await status()));
  const s500 = await status();
  const first = (s500?.text ?? '').split('. ')[0];
  check('...der Hinweis mit seiner kurzen Meldung', await waitFor(`[...document.querySelectorAll('.notice-cap.in .notice-cap-text')].some((m) => m.textContent === ${JSON.stringify(first.length <= 60 ? first : 'Unerwarteter Fehler')})`, 5000), `${JSON.stringify(s500)} / ${JSON.stringify(await toasts())}`);

  // Statt des Servers antwortet eine Webseite (Anmeldeseite eines WLANs): wie ohne Verbindung
  await clearToasts();
  state.faults.lists = { how: 'html', left: null };
  await retry();
  check('Anmeldeseite des Netzes: wieder der gemeinsame Hinweis', await waitFor(`document.querySelector('.library .page-status[data-kind="failed"] h3')?.textContent === ${JSON.stringify(W)}`, 6000), JSON.stringify(await status()));
  check('...und "Server antwortet nicht"', await toastWith('Server antwortet nicht'), JSON.stringify(await toasts()));

  // Waehrend des Versuchs die Seite gewechselt: kein Hinweis mehr
  await clearToasts();
  state.faults.lists = { how: '503', left: null };
  await debug('delay?lists=hold');
  await retry();
  await ctx.wait(300);
  await ctx.run(`location.hash = '#/settings/general'`);
  await waitFor(`!!document.querySelector('.settings-panel')`, 6000);
  await debug('delay?lists=0');
  await ctx.wait(1500);
  check('Seite waehrend des Versuchs gewechselt: kein Hinweis', (await toasts()).length === 0, JSON.stringify(await toasts()));

  // Der Server ist wieder da: die Mediathek laedt, kein Hinweis
  await ctx.run(`location.hash = '#/movies'`);
  await waitFor(`!!document.querySelector('.library .page-status[data-kind="failed"]')`, 9000);
  await clearToasts();
  state.faults = {};
  await retry();
  check('Server wieder da: die Mediathek steht', await waitFor(`document.querySelectorAll('.library .grid .card:not(.sk-card)').length > 10 && !document.querySelector('.library .page-status')`, 9000));
  await ctx.wait(800);
  check('...ohne Hinweis', (await toasts()).length === 0, JSON.stringify(await toasts()));

  // ---------- Aktionen: was nicht geschah, und kurz der Grund ----------
  const paper = [...items.values()].find((i) => i.Type === 'Movie' && i.Name === 'Paper Moons');
  await ctx.run(`location.hash = '#/item/${paper.Id}'`);
  await waitFor(`!!document.querySelector('.detail .detail-actions [data-action="played"]')`, 9000);
  await ctx.wait(1200);
  await clearToasts();
  state.faults.played = { how: '503', left: 1 };
  await ctx.run(`document.querySelector('.detail .played-btn').click()`);
  check('Gesehen ohne Server: "„Gesehen“ wurde nicht gespeichert. Server antwortet nicht."', await toastWith('„Gesehen“ wurde nicht gespeichert. Server antwortet nicht.'), JSON.stringify(await toasts()));
  check('...mit Symbol, der alte Stand bleibt', !!(await toasts())[0]?.symbol && (await waitFor(`!document.querySelector('.detail .played-btn').classList.contains('on')`, 2000)), JSON.stringify(await toasts()));
  await ctx.capture(path.join(out, 'CT-03-gesehen.png'));
  await clearToasts();
  state.faults.favorites = { how: '500', left: 1 };
  await ctx.run(`document.querySelector('.detail [data-action="more"]').click()`);
  await waitFor(`!!document.querySelector('.menu:not(.closing) .menu-item')`, 2000);
  await ctx.wait(250);
  await ctx.run(`[...[...document.querySelectorAll('.menu:not(.closing)')].at(-1).querySelectorAll('.menu-item')].find((b) => b.querySelector('.lbl')?.textContent === 'Zu Favoriten')?.click()`);
  check('Favorit mit Fehler 500: was nicht geschah, dahinter die kurze Meldung des Servers', await waitFor(`[...document.querySelectorAll('.notice-cap.in .notice-cap-text')].some((m) => /^Der Favorit wurde nicht gespeichert\\. .+\\.$/.test(m.textContent) && !/Server antwortet nicht/.test(m.textContent))`, 5000), JSON.stringify(await toasts()));
  state.faults = {};

  // ---------- Startseite: beim ersten Laden kommt nur ein Teil ----------
  const homeNow = () => ctx.run(`(() => { const s = document.querySelector('.home > .page-status'); return { rows: [...document.querySelectorAll('.home .rows > section.row:not(.skeleton) .row-head h2')].map((x) => x.textContent), kind: s?.dataset.kind ?? '', title: s?.querySelector('h3')?.textContent ?? '', btn: s?.querySelector('.ps-action .btn')?.textContent ?? '' }; })()`);
  const latestThere = `[...document.querySelectorAll('.home .rows .row-head h2')].some((x) => /^Neu in /.test(x.textContent))`;
  const freshHome = async () => {
    await ctx.run(`location.hash = '#/home'`);
    await waitFor(`!!document.querySelector('.home')`, 6000);
    await ctx.run(`(() => { document.querySelector('.home').classList.add('old'); document.dispatchEvent(new CustomEvent('relogin')); })()`);
    await waitFor(`!!document.querySelector('.home:not(.old)') && !document.querySelector('.home .rows .skeleton')`, 15000);
  };
  // Nichts zum Weiterschauen, keine Favoriten, und die Neuzugaenge kommen nicht an
  for (const it of items.values()) if (it.Type === 'Episode') state.played.add(it.Id);
  state.progress.clear();
  state.fav.clear();
  state.faults.latest = { how: '500', left: null };
  await freshHome();
  const unknown = await homeNow();
  check('Startseite, nur leere Antworten und ein Fehler: der Fehler steht da, nicht "nichts zu sehen"', unknown.kind === 'failed' && unknown.btn === 'Erneut versuchen' && !unknown.rows.length, JSON.stringify(unknown));
  await clearToasts();
  await ctx.wait(800);
  await ctx.capture(path.join(out, 'CT-04-startseite-fehler.png'));
  state.faults = {};
  await ctx.run(`document.querySelector('.home > .page-status .ps-action .btn')?.click()`);
  check('..."Erneut versuchen": die Neuzugaenge stehen da', await waitFor(`${latestThere} && !document.querySelector('.home > .page-status')`, 9000), JSON.stringify(await homeNow()));
  // Weiterschauen kommt, die Neuzugaenge nicht: die Startseite steht, der Rest folgt von selbst (die Wartezeit von 30 s hier verkuerzt)
  await debug('reset?all=1');
  await ctx.run(`(() => { const real = window.setTimeout; window.__realTimeout = real; window.setTimeout = (fn, ms, ...rest) => real(fn, ms === 30000 ? 2500 : ms, ...rest); })()`);
  state.faults.latest = { how: '500', left: null };
  await freshHome();
  const partly = await homeNow();
  state.faults = {};
  check('Startseite mit einem Teil: "Weiterschauen" steht da, ohne Hinweis', partly.rows.includes('Weiterschauen') && !partly.rows.some((x) => /^Neu in /.test(x)) && !partly.kind, JSON.stringify(partly));
  check('...die fehlenden Reihen kommen von selbst nach', await waitFor(latestThere, 9000), JSON.stringify(await homeNow()));
  await ctx.run(`void (window.setTimeout = window.__realTimeout)`);

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
