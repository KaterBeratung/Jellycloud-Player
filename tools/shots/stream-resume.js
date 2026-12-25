// Abgerissener Strom (1.2.34; Meldung: "Wiedergabe stoppt nach rund 30 Sekunden", der Player schloss sich selbst): meldet mpv das Dateiende mitten im
// Titel, laedt der Player an derselben Stelle neu, statt zu schliessen und "am Ende beendet" zu melden; reisst der Strom immer wieder ab, kommt nach
// zwei Versuchen eine Meldung, der Player bleibt offen. Kommt beim direkten Abspielen nichts mehr an, laedt er nach 25 Sekunden ebenso neu; sucht mpv nur
// lange, wartet er. Ist der Server bei einem Sprung weg, laedt er am Ziel neu, statt die Folge fuer gesehen zu halten. Dazu das Wiedergabe-Protokoll
// (logs\wiedergabe.log, geschwaerzt). Test-mpv: FAKE_EOF_ONCE_AT, FAKE_EOF_EVERY, FAKE_STALL_AT, FAKE_SEEK_MS, FAKE_LOST_SEEK (test/fake-mpv.js). Port 9302.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/stream-resume.js
const fs = require('node:fs');
const path = require('node:path');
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
  await new Promise((r) => server.listen(9302, '127.0.0.1', r));
  await ctx.wait(300);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:9302', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  const player = ctx.player;
  const until = async (fn, ms = 10000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(100);
    }
    return false;
  };
  const logAt = (at) => state.log.filter((l) => l.at === at);
  const logFile = path.join(app.getPath('userData'), 'logs', 'wiedergabe.log');
  const movie = [...items.values()].find((i) => i.Type === 'Movie' && i.MediaSources?.length && i.RunTimeTicks > 1200 * 1e7);

  // ---------- Strom reisst einmal ab: neu laden, weiter ----------
  player.fake.env.FAKE_EOF_ONCE_AT = '6';
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  await until(() => player.state.phase === 'playing', 12000);
  const reloaded = await until(() => logAt('PlaybackInfo').length >= 2 && player.state.phase === 'playing' && Number(player.state.position) > 6.5, 15000);
  const infos = logAt('PlaybackInfo');
  const stops = logAt('/Sessions/Playing/Stopped');
  check('Dateiende mitten im Titel: der Player laedt an derselben Stelle neu und spielt weiter', reloaded && player.active && infos.length === 2 && (infos[1].startTicks ?? 0) >= 5.5e7, JSON.stringify({ phase: player.state.phase, pos: player.state.position, starts: infos.map((i) => i.startTicks) }));
  check('...meldet die alte Sitzung bei ihrer Stelle beendet, nie "am Ende" (der Film gilt nicht als gesehen)', stops.length === 1 && stops[0].PositionTicks < 10 * 1e7, JSON.stringify(stops.map((s) => s.PositionTicks)));
  check('...und zeigt kurz "Verbindung abgerissen, laedt an dieser Stelle neu"', player.state.notice?.kind === 'streamResume');
  const text1 = fs.existsSync(logFile) ? fs.readFileSync(logFile, 'utf8') : '';
  check('Wiedergabe-Protokoll: Titel, Dateiende mit Stelle und Laufzeit, Neuladen', /titel \{"art":"Movie"/.test(text1) && /dateiende \{"stelle":6/.test(text1) && /neu-laden \{"stelle":6[^}]*"versuch":1\}/.test(text1), text1.split('\n').slice(0, 8).join(' | '));
  check('...ohne Serveradresse und Zugangsdaten', !/127\.0\.0\.1|api_key=[^*]|ApiKey=[^*]|Token="[^*]/i.test(text1));
  await player.stop();
  await until(() => !player.active, 5000);
  await ctx.wait(600);
  delete player.fake.env.FAKE_EOF_ONCE_AT;
  const text1b = fs.readFileSync(logFile, 'utf8');
  check('...und den Grund des Endes ("geschlossen")', /ende \{"grund":"geschlossen"/.test(text1b));

  // ---------- Strom reisst immer wieder ab: nach zwei Versuchen eine Meldung, der Player bleibt offen ----------
  player.fake.env.FAKE_EOF_EVERY = '3';
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  const gaveUp = await until(() => player.state.phase === 'error', 25000);
  check('Reisst der Strom immer wieder ab: nach zwei Versuchen eine Meldung, der Player bleibt offen', gaveUp && player.active && /Verbindung zum Server ist abgerissen/.test(player.state.error ?? '') && logAt('PlaybackInfo').length === 3, JSON.stringify({ phase: player.state.phase, error: player.state.error, infos: logAt('PlaybackInfo').length }));
  check('...ohne "am Ende beendet" zu melden', logAt('/Sessions/Playing/Stopped').every((s) => s.PositionTicks < 15 * 1e7), JSON.stringify(logAt('/Sessions/Playing/Stopped').map((s) => s.PositionTicks)));
  const text2 = fs.readFileSync(logFile, 'utf8');
  check('Protokoll: aufgegeben nach zwei Versuchen; die vorige Wiedergabe steht in wiedergabe-vorher.log', /aufgegeben \{[^}]*"versuche":2\}/.test(text2) && fs.existsSync(path.join(path.dirname(logFile), 'wiedergabe-vorher.log')));
  await player.stop();
  await until(() => !player.active, 5000);
  delete player.fake.env.FAKE_EOF_EVERY;

  // ---------- Das Bild steht, weil nichts mehr ankommt ----------
  player.fake.env.FAKE_STALL_AT = '4';
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  const stalled = await until(() => player.state.buffering && player.state.position >= 4, 12000);
  const since = Date.now();
  player._onCommand({ type: 'pause', value: true });
  await ctx.wait(3000);
  player._onCommand({ type: 'pause', value: false });
  const again = await until(() => logAt('PlaybackInfo').length >= 2 && player.state.phase === 'playing' && Number(player.state.position) > 4.5, 40000);
  const waited = (Date.now() - since) / 1000;
  check('Kommt beim direkten Abspielen nichts mehr an: nach 25 Sekunden ohne Pause laedt der Player an derselben Stelle neu', stalled && again && waited > 27 && waited < 36 && (logAt('PlaybackInfo')[1].startTicks ?? 0) >= 3.5e7, JSON.stringify({ stalled, again, waited, pos: player.state.position }));
  check('...und sagt es', player.state.notice?.kind === 'streamResume' && /stillstand \{"stelle":4/.test(fs.readFileSync(logFile, 'utf8')));
  await player.stop();
  await until(() => !player.active, 5000);
  delete player.fake.env.FAKE_STALL_AT;

  // ---------- Aufnahme ohne Index: mpv sucht die Stelle lange, bis dahin liegt nichts im Puffer ----------
  player.fake.env.FAKE_SEEK_MS = '60000';
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  await until(() => player.state.phase === 'playing', 12000);
  player._onCommand({ type: 'seek', to: 900 });
  await ctx.wait(29000);
  check('Sucht mpv nach einem Sprung laenger als 25 Sekunden, wartet der Player weiter', player.state.phase === 'playing' && player.state.buffering && logAt('PlaybackInfo').length === 1, JSON.stringify({ phase: player.state.phase, buffering: player.state.buffering, infos: logAt('PlaybackInfo').length }));
  player.mpv.emit('log-message', { level: 'warn', prefix: 'ffmpeg', text: 'http: Will reconnect at 1769472 in 0 second(s), error=I/O error.\n' });
  const found = await until(() => logAt('PlaybackInfo').length >= 2 && player.state.phase === 'playing' && player.state.position > 900.5, 8000);
  check('...meldet FFmpeg dabei einen Abriss, laedt er am Ziel neu', found && Math.abs(logAt('PlaybackInfo')[1].startTicks / 1e7 - 900) < 1, JSON.stringify({ pos: player.state.position, starts: logAt('PlaybackInfo').map((i) => i.startTicks) }));
  await player.stop();
  await until(() => !player.active, 5000);
  delete player.fake.env.FAKE_SEEK_MS;

  // ---------- Sprung, waehrend der Server weg ist: mpv springt von sich aus ans Ende der Folge ----------
  const episode = [...items.values()].find((i) => i.Type === 'Episode' && i.IndexNumber === 1 && !state.played.has(i.Id));
  player.fake.env.FAKE_DURATION = String(Math.round(episode.RunTimeTicks / 1e7));
  player.fake.env.FAKE_LOST_SEEK = '1';
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${episode.Id}', resume: false })`);
  const running = await until(() => player.state.phase === 'playing' && !!player.cur?.next, 12000);
  player._onCommand({ type: 'seek', to: 600 });
  const there = await until(() => logAt('PlaybackInfo').length >= 2 && player.state.phase === 'playing' && player.state.position > 600.5, 12000);
  const asked = logAt('PlaybackInfo');
  check('Ist der Server bei einem Sprung weg, laedt der Player dieselbe Folge am Ziel neu', running && there && asked.length === 2 && asked[1].itemId === episode.Id && Math.abs(asked[1].startTicks / 1e7 - 600) < 1, JSON.stringify({ running, there, pos: player.state.position, asked: asked.map((i) => [i.itemId === episode.Id, i.startTicks]) }));
  const told = logAt('/Sessions/Playing/Stopped');
  check('...sie gilt nicht als gesehen, und kein Countdown zur naechsten beginnt', told.length === 1 && told[0].PositionTicks <= 600 * 1e7 && !player.state.upnext && !state.played.has(episode.Id), JSON.stringify({ stops: told.map((s) => s.PositionTicks), upnext: player.state.upnext }));
  await player.stop();
  await until(() => !player.active, 5000);

  // Auch in den letzten 5 % eines Titels, wo ein Dateiende sonst als Ende gilt (Abspann ohne Bild)
  const length = Math.round(movie.RunTimeTicks / 1e7);
  const late = length - Math.round(length * 0.04);
  player.fake.env.FAKE_DURATION = String(length);
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  await until(() => player.state.phase === 'playing', 12000);
  player._onCommand({ type: 'seek', to: late });
  const lateToo = await until(() => logAt('PlaybackInfo').length >= 2 && player.state.phase === 'playing' && player.state.position > late + 0.5, 12000);
  const lateStops = logAt('/Sessions/Playing/Stopped').map((s) => s.PositionTicks / 1e7);
  check('...auch bei einem Sprung in die letzten Minuten: der Player bleibt offen und meldet nicht die volle Laenge', length - late > 60 && lateToo && player.active && Math.abs(logAt('PlaybackInfo')[1].startTicks / 1e7 - late) < 1 && lateStops.length === 1 && lateStops[0] <= late, JSON.stringify({ length, late, lateToo, pos: player.state.position, asked: logAt('PlaybackInfo').map((i) => i.startTicks), lateStops }));
  await player.stop();
  await until(() => !player.active, 5000);
  delete player.fake.env.FAKE_DURATION;
  delete player.fake.env.FAKE_LOST_SEEK;

  // ---------- Echtes Ende bleibt das Ende ----------
  player.fake.env.FAKE_EOF_ONCE_AT = String(Math.round(movie.RunTimeTicks / 1e7) - 10);
  state.log.length = 0;
  const startTicks = movie.RunTimeTicks - 25 * 1e7;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', startTicks: ${startTicks} })`);
  const closed = await until(() => !player.active, 40000);
  const endStop = logAt('/Sessions/Playing/Stopped').at(-1);
  check('Ende kurz vor Schluss (Abspann): wie bisher das Ende, kein Neuladen', closed && logAt('PlaybackInfo').length === 1 && !!endStop, JSON.stringify({ infos: logAt('PlaybackInfo').length, stop: endStop?.PositionTicks }));
  delete player.fake.env.FAKE_EOF_ONCE_AT;

  // ---------- Einstellungen > Info: Protokolle zeigen (Wiedergabe und Verbindung) ----------
  await ctx.run(`location.hash = '#/settings/about'`);
  await ctx.wait(1200);
  check('Einstellungen > Info: "Protokolle zeigen"', await ctx.run(`[...document.querySelectorAll('.settings-panel .link-row-label')].some((b) => b.textContent === 'Protokolle zeigen')`));

  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
