// Zurueck-Taste im Player: reagiert sofort, auch bei langsamem Server und waehrend des Ladens (JC_DEV=1, JC_FAKE_MPV=1).
// Seit P20 auch der Lebenszyklus: Ruhezustand beendet sofort und genau einmal (danach das Ende der eigenen Umsetzung), Aufwachen ohne Schlaf nichts.
// Dazu die letzte Meldung, die der Server gerade nicht annimmt (Neustart, 503): sie kommt nach, aber nie nach einem neueren Stand desselben Titels.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/back-latency.js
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
  // Schliesst die Aktion den Player, ist das Overlay schon weg, bevor executeJavaScript antwortet: das ist Absicht und kein Fehler
  const ev = (js) => player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(50);
    }
    return false;
  };
  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol');
  const errors = [];
  process.on('unhandledRejection', (e) => errors.push(String(e?.message ?? e)));

  // ---------- 1. Langsamer Server: Schliessen darf nicht auf die Stopped-Meldung warten ----------
  state.log.length = 0;
  state.delays.stopped = 4000;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  check('Wiedergabe gestartet', await waitFor(() => player.state.phase === 'playing'), `phase=${player.state.phase}`);
  await ctx.wait(800);
  const closedAt = new Promise((resolve) => player.once('closed', () => resolve(Date.now())));
  const ovl = player.overlay;
  const proc = player.mpv.proc;
  const t0 = Date.now();
  await ev(`document.querySelector('.top .round').click()`);
  // Sichtbar beendet = Overlay-Fenster zerstoert und mpv-Prozess beendet (die Oberflaeche ist wieder bedienbar)
  let gone = null;
  while (Date.now() - t0 < 9000) {
    if (ovl.isDestroyed() && proc.exitCode !== null && !player.overlay && !player.mpv) {
      gone = Date.now();
      break;
    }
    await ctx.wait(5);
  }
  const dt = gone ? gone - t0 : Infinity;
  check('Zurueck-Taste beendet den Player zuegig, obwohl der Server 4 s bis zur Stopped-Antwort braucht', dt < 1000, `${dt} ms`);
  const closed = await Promise.race([closedAt, ctx.wait(9000).then(() => null)]);
  check('"closed" folgt hoechstens 2,5 s nach dem Klick (wartet kurz auf die Stopped-Meldung, damit Listen frisch sind)', !!closed && closed - t0 < 2500, `${closed ? closed - t0 : '-'} ms`);
  // Die Stopped-Meldung muss trotzdem beim Server ankommen (Position wird gespeichert)
  const gotStopped = await waitFor(() => state.log.some((l) => l.at === '/Sessions/Playing/Stopped' && l.ItemId === movie.Id), 6000);
  check('Stopped wird im Hintergrund trotzdem gemeldet', gotStopped);
  const stopped = state.log.find((l) => l.at === '/Sessions/Playing/Stopped');
  check('Stopped meldet die Position', stopped?.PositionTicks > 0, `${(stopped?.PositionTicks / 1e7).toFixed(1)} s`);
  state.delays.stopped = 0;

  // ---------- 2. Schliessen waehrend des Ladens (PlaybackInfo braucht 1,5 s) ----------
  state.delays.playbackInfo = 1500;
  const playP = ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false }).then(() => 'ok', (e) => 'ERR:' + e.message)`);
  await waitFor(() => !!player.overlay, 3000);
  await ctx.wait(300);
  player.overlay.webContents.send('player:state', {}); // Overlay lebt
  const t1 = Date.now();
  const closedLoading = new Promise((resolve) => player.once('closed', () => resolve(Date.now())));
  await ev(`window.player.send({ type: 'close' })`);
  const c2 = await Promise.race([closedLoading, ctx.wait(9000).then(() => null)]);
  check('Schliessen waehrend des Ladens reagiert sofort', !!c2 && c2 - t1 < 1000, `${c2 ? c2 - t1 : '-'} ms`);
  const playResult = await Promise.race([playP, ctx.wait(9000).then(() => 'timeout')]);
  check('Abgebrochener Start meldet keinen Fehler an die Oberflaeche', !String(playResult).startsWith('ERR') && playResult !== 'timeout', String(playResult));
  await ctx.wait(1800); // die verspaetete PlaybackInfo-Antwort trifft ein
  check('Nach dem Abbruch bleibt nichts zurueck (kein mpv, kein Fenster, kein Zustand)', !player.mpv && !player.host && !player.overlay && !player.cur && !player.busy && !player.stopping);
  state.delays.playbackInfo = 0;

  // ---------- 3. Danach laesst sich normal weiter abspielen ----------
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  check('Erneutes Abspielen funktioniert', await waitFor(() => player.state.phase === 'playing'), `phase=${player.state.phase}`);
  const t3 = Date.now();
  const closed3 = new Promise((resolve) => player.once('closed', () => resolve(Date.now())));
  await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  const c3 = await Promise.race([closed3, ctx.wait(9000).then(() => null)]);
  check('Escape schliesst den Player', !!c3 && c3 - t3 < 1000, `${c3 ? c3 - t3 : '-'} ms`);

  // ---------- 4. Weitere Wege zurueck: Backspace und Maus-Zurueck-Taste; doppelter Klick sendet nur einmal ----------
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  await waitFor(() => player.state.phase === 'playing');
  const t4 = Date.now();
  const closed4 = new Promise((resolve) => player.once('closed', () => resolve(Date.now())));
  await ev(`window.dispatchEvent(new MouseEvent('mouseup', { button: 3, bubbles: true, cancelable: true }))`);
  const c4 = await Promise.race([closed4, ctx.wait(9000).then(() => null)]);
  check('Maus-Zurueck-Taste schliesst den Player', !!c4 && c4 - t4 < 1000, `${c4 ? c4 - t4 : '-'} ms`);
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  await waitFor(() => player.state.phase === 'playing');
  let closeCmds = 0;
  const origStop = player.stop.bind(player);
  player.stop = (...a) => (closeCmds++, origStop(...a));
  await ev(`(() => { const b = document.querySelector('.top .round'); b.click(); b.click(); b.click(); window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Backspace', bubbles: true })); })()`);
  await waitFor(() => !player.overlay && !player.mpv, 4000);
  player.stop = origStop;
  check('Mehrfachklick auf Zurueck schliesst genau einmal', closeCmds === 1, `stop() ${closeCmds}x aufgerufen`);
  await ctx.wait(1800);

  // ---------- 5. Ruhezustand (Plan P20): die Sitzung endet sofort, genau einmal; danach endet die eigene Umsetzung beim Server ----------
  await ctx.run(`window.jc.setSettings({ player: { maxBitrateMbps: 4 } })`); // Grenze: der Server setzt um (HLS)
  await ctx.wait(300);
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  check('Wiedergabe als Umsetzung des Servers (HLS) gestartet', await waitFor(() => player.state.phase === 'playing' && !!player.cur?.res.isHls), `phase=${player.state.phase} method=${player.cur?.res.method}`);
  await ctx.wait(800);
  const tS = Date.now();
  ctx.powerMonitor.emit('suspend');
  ctx.powerMonitor.emit('suspend');
  const gone5 = await waitFor(() => !player.mpv && !player.overlay, 3000);
  const dt5 = Date.now() - tS;
  await waitFor(() => state.log.some((l) => l.at === 'ActiveEncodings'), 3000);
  const ends5 = state.log.filter((l) => l.at === '/Sessions/Playing/Stopped');
  const order5 = state.log.map((l) => l.at).filter((a) => a === '/Sessions/Playing/Stopped' || a === 'ActiveEncodings');
  const enc5 = state.log.find((l) => l.at === 'ActiveEncodings');
  check('Ruhezustand: der Player schliesst sofort und meldet das Ende mit der Stelle, genau einmal', gone5 && dt5 < 1500 && ends5.length === 1 && ends5[0].PositionTicks > 0, `${dt5} ms, ${ends5.length} Enden`);
  check('...danach endet die eigene Umsetzung (erst die Stelle, dann das Ende des Stroms, nur die eigene Sitzung)', JSON.stringify(order5) === JSON.stringify(['/Sessions/Playing/Stopped', 'ActiveEncodings']) && enc5?.method === 'DELETE' && enc5?.playSessionId === 'mock-session' && !!enc5?.deviceId, JSON.stringify({ order5, enc5 }));
  ctx.powerMonitor.emit('resume');
  await ctx.run(`window.jc.setSettings({ player: { maxBitrateMbps: 0 } })`);
  await ctx.wait(1500);

  // ---------- 6. Aufwachen nach kurzer Zeit, ein Herzschlag spaeter: nichts endet; ein Fenster im Hintergrund spielt weiter ----------
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  await waitFor(() => player.state.phase === 'playing');
  ctx.powerMonitor.emit('resume'); // ohne vorheriges "suspend": kein Schlaf
  ctx.win.blur();
  await ctx.wait(6500); // mehr als ein Herzschlag
  check('Aufwachen ohne Schlaf und ein Fenster im Hintergrund beenden nichts (der Herzschlag laeuft mit)', player.active && !!player.mpv && player.state.phase === 'playing' && !!ctx.power?.lifecycle.session);
  await player.stop();
  await waitFor(() => !player.mpv, 4000);
  check('...nach dem Schliessen ueberwacht der Lebenszyklus nichts mehr', !ctx.power.lifecycle.session && ctx.power.lifecycle.endedCount === 1, `beendet ${ctx.power.lifecycle.endedCount}x`);
  await ctx.wait(1500);

  // ---------- 7. Der Server ist gerade weg, wenn der Titel endet: die Stelle kommt nach, solange sie gilt ----------
  const stops = () => state.log.filter((l) => l.at === '/Sessions/Playing/Stopped').map((l) => ({ id: l.ItemId, sec: Math.round(l.PositionTicks / 1e7) }));
  const saved = (item) => Math.round((state.progress.get(item.Id) ?? 0) / 1e7);
  const near = (sec, goal) => Math.abs(sec - goal) < 10; // Ruecksprung beim Fortsetzen: 5 s
  const events = [];
  for (const name of ['closed', 'reported']) player.on(name, (info) => events.push({ name, itemId: info?.itemId, at: Date.now() }));
  /** Spielt kurz ab dieser Stelle (s) und schliesst; die naechsten count Meldungen vom Ende nimmt der Server nicht an. Liefert, wann er schloss. */
  const interrupted = async (item, sec, { count = 1, how = 503 } = {}) => {
    await ctx.run(`window.jc.play({ itemId: '${item.Id}', resume: false, startTicks: ${sec * 1e7} })`);
    await waitFor(() => player.state.phase === 'playing');
    await ctx.wait(400);
    events.length = 0;
    if (count) state.faults.reports = { how, left: count };
    const at = Date.now();
    await player.stop();
    return at;
  };
  const clean = () => {
    state.log.length = 0;
    state.progress.clear();
  };

  await ctx.run(`window.jc.setSettings({ player: { maxBitrateMbps: 4 } })`);
  await ctx.wait(300);
  clean();
  const t7 = await interrupted(movie, 600);
  await waitFor(() => events.length, 3000);
  check('Nimmt ein Proxy die letzte Meldung nicht an (503), warten die Seiten trotzdem nicht laenger', events[0]?.name === 'closed' && events[0].at - t7 < 1400 && !saved(movie), `${events[0]?.at - t7} ms`);
  check('...nach wenigen Sekunden kommt sie an, mit derselben Stelle', (await waitFor(() => saved(movie), 6000)) && stops().length === 2 && stops()[0].sec === stops()[1].sec && near(saved(movie), 600), JSON.stringify(stops()));
  await ctx.wait(300);
  check('...dann frischen die Seiten noch einmal auf', JSON.stringify(events.map((e) => [e.name, e.itemId])) === JSON.stringify([['closed', movie.Id], ['reported', movie.Id]]), JSON.stringify(events));
  const order7 = state.log.map((l) => l.at).filter((a) => a === '/Sessions/Playing/Stopped' || a === 'ActiveEncodings');
  check('...die Umwandlung endet schon nach dem ersten Versuch, und nur einmal', JSON.stringify(order7) === JSON.stringify(['/Sessions/Playing/Stopped', 'ActiveEncodings', '/Sessions/Playing/Stopped']), JSON.stringify(order7));
  check('...danach ist nichts mehr offen', !player.hasPendingReports());
  await ctx.run(`window.jc.setSettings({ player: { maxBitrateMbps: 0 } })`);
  await ctx.wait(300);

  clean();
  await interrupted(movie, 600, { how: 400 });
  await ctx.wait(4000);
  check('Lehnt der Server die Meldung selbst ab (400), fragt niemand noch einmal', stops().length === 1 && !player.hasPendingReports(), JSON.stringify(stops()));

  // Derselbe Titel laeuft wieder und endet spaeter: die alte Stelle darf nicht nachkommen
  const oldAfterNew = () => {
    const list = stops();
    return list.slice(list.findIndex((s) => near(s.sec, 1500))).some((s) => near(s.sec, 600));
  };
  clean();
  await interrupted(movie, 600, { how: 502 });
  await interrupted(movie, 1500, { count: 0 });
  await ctx.wait(4000);
  check('Startet derselbe Titel neu, verfaellt die alte Meldung', near(saved(movie), 1500) && !oldAfterNew() && !player.hasPendingReports(), JSON.stringify(stops()));
  clean();
  await interrupted(movie, 600);
  await interrupted(movie, 1500);
  await waitFor(() => near(saved(movie), 1500), 6000);
  await ctx.wait(1500);
  check('Scheitern beide, kommt nur die juengere nach', near(saved(movie), 1500) && !oldAfterNew(), JSON.stringify(stops()));

  const episode = [...items.values()].find((i) => i.Type === 'Episode' && i.SeriesId && i.SeasonId);
  for (const [what, id] of [['an der Folge', episode.Id], ['an ihrer Staffel', episode.SeasonId], ['an ihrer Serie', episode.SeriesId]]) {
    clean();
    await interrupted(episode, 300);
    await interrupted(movie, 900);
    const before = stops().length;
    await ctx.run(`window.jc.api('setPlayed', '${id}', true)`);
    await waitFor(() => saved(movie), 6000);
    await ctx.wait(2500);
    check(`"Gesehen" ${what}: ihre alte Stelle kommt nicht mehr nach, die des anderen Titels schon`, state.played.has(episode.Id) && !saved(episode) && !stops().slice(before).some((s) => s.id === episode.Id) && near(saved(movie), 900), JSON.stringify(stops().map((s) => [s.id === episode.Id ? 'Folge' : 'Film', s.sec])));
    await ctx.run(`window.jc.api('setPlayed', '${id}', false)`);
  }

  // Netzwechsel: inzwischen gilt die zweite Adresse desselben Kontos
  const { getClient } = player;
  const home = getClient();
  const away = Object.assign(Object.create(Object.getPrototypeOf(home)), home, { baseUrl: home.baseUrl.replace('127.0.0.1', 'localhost') });
  const asked = [];
  away.request = (method, path, o) => {
    asked.push(path);
    return Object.getPrototypeOf(home).request.call(away, method, path, o);
  };
  clean();
  await interrupted(movie, 1200);
  player.getClient = () => away;
  await waitFor(() => saved(movie), 6000);
  player.getClient = getClient;
  check('Nach einem Wechsel der Adresse geht der neue Versuch an die neue', JSON.stringify(asked) === JSON.stringify(['/Sessions/Playing/Stopped']) && near(saved(movie), 1200), JSON.stringify(asked));

  // Abgelaufene Anmeldung (401): ein Takt nuetzt nichts, die Stelle wartet auf die naechste Anmeldung desselben Kontos
  clean();
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false, startTicks: ${1800 * 1e7} })`);
  await waitFor(() => player.state.phase === 'playing');
  await fetch('http://127.0.0.1:8097/__debug/expire', { method: 'POST' });
  events.length = 0;
  await player.stop();
  await ctx.wait(4000);
  check('Ist die Anmeldung abgelaufen, haelt die letzte Meldung nichts auf', !saved(movie) && !player.hasPendingReports() && events.length === 1 && events[0].name === 'closed', JSON.stringify(events));
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'})`);
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}' })`);
  const resumed = await waitFor(() => player.state.phase === 'playing');
  check('...nach der neuen Anmeldung kommt sie an, und "Fortsetzen" beginnt gleich dort', resumed && near(saved(movie), 1800) && Math.abs(player.cur.startSec - saved(movie)) < 6, `gemerkt ${saved(movie)} s, Beginn ${player.cur?.startSec} s`);
  check('...die Seiten frischen auf', events.some((e) => e.name === 'reported' && e.itemId === movie.Id), JSON.stringify(events.map((e) => e.name)));
  await player.stop();
  await ctx.wait(1000);

  // Beenden der App: es bleibt bei der Frist
  clean();
  await interrupted(movie, 600, { count: 9 });
  const t8 = Date.now();
  await player.flushReports(2500);
  check('Beim Beenden wartet die App hoechstens 2,5 s auf eine offene Meldung', player.hasPendingReports() && Date.now() - t8 < 2700, `${Date.now() - t8} ms`);
  state.faults = {};

  check('Keine unbehandelten Fehler', errors.length === 0, errors.join('; '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
