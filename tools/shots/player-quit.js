// App waehrend der Wiedergabe schliessen (Nutzerbericht 7.12.2026): pausieren, dann das Fenster schliessen (Knopf X der Fensterkapsel im Player, wie
// Taskleiste und Schliessen des Hauptfensters). Erwartet: die App meldet das Ende an den Server (Tracearr zeigt den Strom sonst pausiert weiter), mpv endet
// und die App beendet sich. Vorher blieb sie unsichtbar laufen: das Hauptfenster ist der Host des Players, mit ihm verschwand die Steuerung, aber die
// Wiedergabe lief weiter und meldete alle 10 s "pausiert".
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/player-quit.js
// Abwandlung player-quit-overlay.js: Alt+F4 auf der Steuerung (sie hat den Fokus) waehrend der Wiedergabe, ohne Pause.
const { server, items, state } = require('../mock-server');

async function run(ctx, mode) {
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const finish = () => {
    const pass = results.filter(Boolean).length;
    console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
    process.exitCode = pass === results.length ? 0 : 1;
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

  const movie = [...items.values()].find((i) => i.Type === 'Movie' && !state.progress.has(i.Id) && !state.played.has(i.Id));
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  check('Wiedergabe gestartet', await waitFor(() => player.state.phase === 'playing'), `phase=${player.state.phase}`);
  await waitFor(() => Number(player.state.position) > 2, 8000);
  check('Der Server sieht die Wiedergabe (eigene Sitzung)', state.selfPlay?.itemId === movie.Id, JSON.stringify(state.selfPlay));
  if (mode === 'capsule') {
    player._onCommand({ type: 'pause', value: true });
    const paused = await waitFor(() => player.state.paused === true && state.selfPlay?.paused === true, 5000);
    check('Pausiert, der Server sieht "pausiert"', paused, JSON.stringify(state.selfPlay));
  }
  const mpv = player.mpv;
  const stopsBefore = state.log.filter((l) => l.at === '/Sessions/Playing/Stopped').length;

  // Ergebnis erst beim Beenden der App: bis dahin muss die Meldung beim Server sein (before-quit wartet auf sie)
  let quit = false;
  const onQuit = () => {
    quit = true;
    const stops = state.log.filter((l) => l.at === '/Sessions/Playing/Stopped');
    const last = stops[stops.length - 1];
    check('Das Ende ist beim Server gemeldet (Stopped mit Stelle)', stops.length === stopsBefore + 1 && last?.ItemId === movie.Id && Number(last?.PositionTicks) > 0, JSON.stringify(last ?? null));
    check('Der Server zeigt keinen Strom mehr', state.selfPlay === null, JSON.stringify(state.selfPlay));
    check('mpv ist beendet', !!mpv?.exited && !player.mpv, `exited=${mpv?.exited}`);
    check('Keine unbehandelten Fehler', errors.length === 0, errors.join('; '));
    finish();
  };
  ctx.app.once('will-quit', onQuit);

  if (mode === 'capsule') player._onCommand({ type: 'window', action: 'close' });
  else player.overlay.close(); // Alt+F4: Windows schickt WM_CLOSE an das Fenster mit dem Fokus, die Steuerung

  await ctx.wait(10000);
  if (quit) return;
  // Die App laeuft noch: der Fehler aus dem Bericht (das Beenden durch das Szenario danach zaehlt nicht mehr)
  ctx.app.removeListener('will-quit', onQuit);
  check('Die App beendet sich nach dem Schliessen des Fensters', false, `Fenster ${ctx.win ? 'offen' : 'zu'}, Player aktiv=${player.active}, Server: ${JSON.stringify(state.selfPlay)}`);
  finish();
  server.close();
}

module.exports = (ctx) => run(ctx, 'capsule');
module.exports.run = run;
