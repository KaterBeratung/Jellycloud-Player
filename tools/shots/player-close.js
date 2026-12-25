// Nach dem Schliessen des Players (seit 1.2.36): die Seite darunter bleibt stehen und zeigt den neuen Stand an ihrem Platz, auch wenn der Server die
// Stelle erst spaeter bestaetigt ("closed" und danach "reported", main.js). Vorher baute jedes der beiden Ereignisse die ganze Seite neu auf
// (Platzhalter, Einblenden, Sprung an den Anfang): man sah sie zweimal laden.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/player-close.js
const { server, items, state } = require('../mock-server');

module.exports = async (ctx) => {
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  await ctx.wait(500);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);

  const player = ctx.player;
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(50);
    }
    return false;
  };
  const errors = [];
  process.on('unhandledRejection', (e) => errors.push(String(e?.message ?? e)));
  const events = [];
  player.on('closed', () => events.push('closed'));
  player.on('reported', () => events.push('reported'));
  // Farbe der Fensterknoepfe des Systems, sooft main.js sie setzt
  const symbols = [];
  const setTitleBar = ctx.win.setTitleBarOverlay.bind(ctx.win);
  ctx.win.setTitleBarOverlay = (o) => {
    symbols.push(o.symbolColor);
    setTitleBar(o);
  };

  // Beobachter in der Seite: die gezeigte Ansicht bekommt eine Marke (ein Neuaufbau verliert sie), jeder Platzhalter und jedes Einblenden wird gezaehlt
  const watch = () =>
    ctx.run(`(() => {
      const view = document.querySelector('#view > *');
      view.dataset.closeMark = '1';
      window.__close = { sk: 0, enter: 0, routes: 0 };
      window.__closeMo?.disconnect();
      window.__closeMo = new MutationObserver((list) => {
        for (const m of list) {
          if (m.type === 'attributes' && m.target.classList?.contains('page-enter')) window.__close.enter++;
          for (const n of m.addedNodes) if (n.nodeType === 1 && (n.matches('.sk, .skeleton') || n.querySelector('.sk, .skeleton'))) window.__close.sk++;
        }
      });
      window.__closeMo.observe(document.querySelector('#view'), { childList: true, subtree: true, attributes: true, attributeFilter: ['class'] });
      document.addEventListener('route', () => window.__close.routes++);
      return true;
    })()`);
  const seen = () => ctx.run(`({ same: document.querySelector('#view > *')?.dataset.closeMark === '1', scroll: document.querySelector('#view').scrollTop, ...window.__close })`);

  const playAndClose = async (itemId) => {
    await ctx.run(`window.jc.play({ itemId: '${itemId}', resume: false })`);
    const started = await waitFor(() => player.state.phase === 'playing');
    await waitFor(() => Number(player.state.position) > 1, 6000);
    await player.stop();
    await waitFor(() => !player.mpv && !player.overlay, 6000);
    return started;
  };

  // ---------- 1. Startseite, weiter unten gescrollt; der Server bestaetigt die Stelle erst nach 4 s (beide Ereignisse kommen) ----------
  const movie = [...items.values()].find((i) => i.Type === 'Movie' && !state.progress.has(i.Id) && !state.played.has(i.Id));
  await ctx.run(`location.hash = '#/home'`);
  await waitFor(() => ctx.run(`!!document.querySelector('.home [data-row="continue"] .card')`));
  await ctx.wait(1500);
  const before = await ctx.run(`!!document.querySelector('.home [data-row="continue"] .card[data-item-id="${movie.Id}"]')`);
  check('Vorher: der Testfilm steht nicht in "Weiterschauen"', !before);
  await ctx.run(`document.querySelector('#view').scrollTop = 500`);
  await ctx.wait(300);
  const scroll0 = await ctx.run(`document.querySelector('#view').scrollTop`);
  await watch();
  state.delays.stopped = 4000;
  events.length = 0;
  check('Wiedergabe gestartet', await playAndClose(movie.Id), `phase=${player.state.phase}`);
  await waitFor(() => events.includes('reported'), 8000);
  await ctx.wait(1500);
  state.delays.stopped = 0;
  const h = await seen();
  check('Beide Ereignisse kamen ("closed", dann "reported" nach der verspaeteten Bestaetigung)', events.join(',') === 'closed,reported', events.join(','));
  check('Solange der Player offen ist, sind die Fensterknoepfe des Systems unsichtbar, danach wieder da (keine zwei Gruppen Knoepfe)',
    symbols.length === 2 && symbols[0] === '#00000000' && /^#[1-9a-f][0-9a-f]{5}$/i.test(symbols[1]), symbols.join(' '));
  check('Die Startseite wurde nicht neu aufgebaut (dieselbe Ansicht, kein Seitenwechsel)', h.same && h.routes === 0, JSON.stringify(h));
  check('Keine Platzhalter und kein Einblenden der Seite', h.sk === 0 && h.enter === 0, `Platzhalter ${h.sk}, Einblenden ${h.enter}`);
  check('Die Scrollposition bleibt', scroll0 > 0 && Math.abs(h.scroll - scroll0) <= 2, `${scroll0} -> ${h.scroll}`);
  const after = await ctx.run(`!!document.querySelector('.home [data-row="continue"] .card[data-item-id="${movie.Id}"]')`);
  check('Der neue Stand ist da: der Film steht jetzt in "Weiterschauen"', after);
  await ctx.run(`document.querySelector('#view').scrollTop = 0`);

  // ---------- 2. Detailseite einer Serie: Folge abspielen, die Seite bleibt, die Folge zeigt ihren Fortschritt ----------
  const showA = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'Starfall Station');
  await ctx.run(`location.hash = '#/item/${showA.Id}'`);
  await waitFor(() => ctx.run(`!!document.querySelector('.episodes .ep')`));
  await ctx.wait(1800);
  const epId = await ctx.run(`[...document.querySelectorAll('.episodes .ep')].find((e) => !e.querySelector('.progress, .corner.played'))?.dataset.id ?? ''`);
  check('Eine ungesehene Folge ohne Fortschritt steht in der Liste', !!epId);
  await watch();
  events.length = 0;
  check('Folge gestartet', await playAndClose(epId));
  await waitFor(() => events.includes('closed'), 6000);
  const gotBar = await waitFor(() => ctx.run(`!!document.querySelector('.episodes .ep[data-id="${epId}"] .progress')`), 5000);
  await ctx.wait(800);
  const d = await seen();
  check('Die Serienseite wurde nicht neu aufgebaut', d.same && d.routes === 0, JSON.stringify(d));
  check('Keine Platzhalter und kein Einblenden', d.sk === 0 && d.enter === 0, `Platzhalter ${d.sk}, Einblenden ${d.enter}`);
  check('Die gespielte Folge zeigt jetzt ihren Fortschritt (still neu geladen)', gotBar);

  // ---------- 3. Mehrere Schliessen kurz hintereinander: die Seite bleibt, keine Fehler ----------
  await watch();
  for (let i = 0; i < 2; i++) await playAndClose(epId);
  await ctx.wait(2000);
  const r = await seen();
  check('Zweimal hintereinander abgespielt und geschlossen: die Seite steht weiter', r.same && r.routes === 0 && r.sk === 0, JSON.stringify(r));

  check('Keine unbehandelten Fehler', errors.length === 0, errors.join('; '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
