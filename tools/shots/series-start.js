// "Abspielen" einer Serie (JC_DEV=1, JC_FAKE_MPV=1; Apple-App 122.2, Plan-Apple-B132 S5): die Folge kommt mit ihren Mediendateien in einer Antwort
//   (NextUp bzw. die erste Folge der ersten Staffel), der Player fragt sie danach nicht noch einmal einzeln ab. Geprueft: naechste Folge an ihrer
//   Stelle, erste Folge von vorn, wenn alles gesehen ist, der Einzelabruf entfaellt nur beim Serienstart (ein direkter Start und ein Neuladen fragen
//   weiter frisch), und die bereitgehaltene Folge gilt nur einmal.
const path = require('node:path');
const { server, items, state } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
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
  const ev = (js) => player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const stop = async () => {
    await ev(`window.player.send({ type: 'close' })`);
    await waitFor(() => !player.mpv && !player.overlay);
    await ctx.wait(300);
  };
  const log = (at) => state.log.filter((l) => l.at === at);
  const series = [...items.values()].filter((i) => i.Type === 'Series');
  const episodesOf = (s) => [...items.values()].filter((i) => i.Type === 'Episode' && i.SeriesId === s.Id);
  // Eine Serie mit gesehenen Folgen am Anfang: die naechste Folge ist nicht die erste
  const show = series.find((s) => episodesOf(s).some((e) => state.played.has(e.Id)) && episodesOf(s).some((e) => !state.played.has(e.Id))) ?? series[0];
  const eps = episodesOf(show);
  const next = eps.find((e) => !state.played.has(e.Id));
  const playSeries = (s) => ctx.run(`import('./js/actions.js').then((m) => m.playSeries({ Id: '${s.Id}', Type: 'Series' }))`);

  // ---------- Naechste Folge ----------
  state.progress.set(next.Id, 600 * 10_000_000); // angefangen: der Start setzt an der gemerkten Stelle fort
  state.log.length = 0;
  await playSeries(show);
  check('Serie starten: die naechste Folge laeuft', await waitFor(() => player.state.phase === 'playing' && player.state.itemId === next.Id), `${player.state.phase} ${player.state.itemId} statt ${next.Id}`);
  check('Die Folge kam mit ihren Mediendateien in der Antwort auf "Als Naechstes"', log('NextUp series').length === 1 && log('NextUp series')[0].sources === true, JSON.stringify(log('NextUp series')));
  check('...und wurde danach nicht noch einmal einzeln abgefragt', !log('/Items one').some((l) => l.id === next.Id), JSON.stringify(log('/Items one')));
  check('Die Wiedergabe wurde geplant (eine Anfrage an PlaybackInfo) und setzt an der gemerkten Stelle fort', log('PlaybackInfo').length === 1 && player.state.position > 500, `${log('PlaybackInfo').length} Anfragen, Stelle ${Math.round(player.state.position)} s`);
  check('Titel, Folge und Tags stehen wie beim Einzelabruf', player.state.title === show.Name && /S\d+ · E\d+/.test(player.state.subtitle ?? '') && Array.isArray(player.state.tags) && player.state.tags.length > 0, `${player.state.title} / ${player.state.subtitle} / ${JSON.stringify(player.state.tags)}`);
  await ctx.capture(path.join(out, 'SS-01-serienstart.png'), player.overlay);

  // ---------- Neuladen fragt frisch ----------
  state.log.length = 0;
  await ev(`window.player.send({ type: 'quality', mbps: 4 })`);
  check('Qualitaet wechseln laedt neu und fragt den Eintrag frisch ab (die bereitgehaltene Folge gilt nur einmal)', await waitFor(() => log('PlaybackInfo').length === 1 && log('/Items one').some((l) => l.id === next.Id) && player.state.phase === 'playing'), JSON.stringify(state.log.map((l) => l.at)));

  // ---------- Die Folge endet, bevor die naechste Wahl der Qualitaet geplant ist ----------
  const end = player.state.duration; // die Datei des Ersatzes fuer mpv ist laenger als der Titel
  await ev(`window.player.send({ type: 'seek', to: ${end - 2} })`);
  await waitFor(() => player.state.position > end - 1.4, 4000);
  state.delays.playbackInfo = 2500;
  await ev(`window.player.send({ type: 'quality', mbps: 8 })`);
  const over = await waitFor(() => player.mpv?.prop('eof-reached') === true, 4000);
  state.delays.playbackInfo = 0;
  const asked = await waitFor(() => !!player.state.upnext && !player.busy, 6000);
  await ev(`window.player.send({ type: 'seek', to: 600 })`);
  const back = await waitFor(() => !player.state.upnext && player.state.position < 700, 4000);
  check('Die Folge endet waehrend eines Wechsels der Qualitaet, dann geht es ein Stueck zurueck: sie laeuft im alten Strom weiter', over && asked && back && player.state.quality?.mbps === 4, JSON.stringify({ over, asked, back, quality: player.state.quality?.mbps }));
  state.log.length = 0;
  await ev(`window.player.send({ type: 'quality', mbps: 8 })`);
  check('...und dieselbe Stufe laesst sich noch einmal waehlen', await waitFor(() => log('PlaybackInfo').some((l) => l.maxBitrate === 8_000_000) && player.state.phase === 'playing' && player.state.quality?.mbps === 8), `${JSON.stringify(log('PlaybackInfo').map((l) => l.maxBitrate))} Wahl ${player.state.quality?.mbps}`);
  await stop();

  // ---------- Direkter Start einer Folge ----------
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${next.Id}', resume: false })`);
  await waitFor(() => player.state.phase === 'playing');
  check('Direkter Start einer Folge fragt sie wie bisher einzeln ab', log('/Items one').some((l) => l.id === next.Id) && log('NextUp series').length === 0, JSON.stringify(state.log.map((l) => l.at)));
  await stop();

  // ---------- Serie abgebrochen: die Folge verfaellt ----------
  state.log.length = 0;
  const target = await ctx.run(`window.jc.seriesTarget('${show.Id}')`);
  check('seriesTarget nennt die Folge und "fortsetzen", ohne den Eintrag selbst in die Oberflaeche zu reichen', target?.episode?.Id === next.Id && target.resume === true && Object.keys(target.episode).join() === 'Id', JSON.stringify(target));
  const other = eps.find((e) => e.Id !== next.Id);
  await ctx.run(`window.jc.play({ itemId: '${other.Id}', resume: false })`);
  await waitFor(() => player.state.phase === 'playing');
  check('Startet danach etwas anderes, wird das einzeln abgefragt (die bereitgehaltene Folge gehoert nicht dazu)', player.state.itemId === other.Id && log('/Items one').some((l) => l.id === other.Id), `${player.state.itemId} ${JSON.stringify(log('/Items one'))}`);
  await stop();

  // ---------- Vorschau dazwischen: die Folge bleibt fuer den Start ----------
  state.log.length = 0;
  await ctx.run(`window.jc.seriesTarget('${show.Id}')`);
  const outlook = await ctx.run(`window.jc.playbackOutlook({ itemId: '${next.Id}' })`);
  check('Eine Vorschau der Liefermethode (Detailseite) fragt die Folge selbst ab und verbraucht die bereitgehaltene nicht', !!outlook?.method && log('/Items one').filter((l) => l.id === next.Id).length === 1, `${JSON.stringify(outlook)} ${JSON.stringify(log('/Items one'))}`);
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${next.Id}', resume: true })`);
  await waitFor(() => player.state.phase === 'playing');
  check('...der Start danach kommt ohne Einzelabruf aus', player.state.itemId === next.Id && !log('/Items one').some((l) => l.id === next.Id) && log('PlaybackInfo').length === 1, JSON.stringify(state.log.map((l) => l.at)));
  await stop();

  // ---------- Alles gesehen: erste Folge der ersten Staffel, von vorn ----------
  for (const e of eps) state.played.add(e.Id);
  state.progress.delete(next.Id);
  const firstSeason = [...items.values()].filter((i) => i.Type === 'Season' && i.SeriesId === show.Id).sort((a, b) => (a.IndexNumber ?? 1) - (b.IndexNumber ?? 1)).find((s) => (s.IndexNumber ?? 1) > 0);
  const firstEp = eps.find((e) => e.SeasonId === firstSeason?.Id) ?? eps[0];
  state.log.length = 0;
  await playSeries(show);
  check('Alles gesehen: die erste Folge der ersten Staffel beginnt von vorn', await waitFor(() => player.state.phase === 'playing' && player.state.itemId === firstEp.Id) && player.state.position < 5, `${player.state.itemId} statt ${firstEp.Id}, Stelle ${Math.round(player.state.position ?? -1)} s`);
  check('...ebenfalls ohne Einzelabruf', !log('/Items one').some((l) => l.id === firstEp.Id) && log('PlaybackInfo').length === 1, JSON.stringify(state.log.map((l) => l.at)));
  await stop();

  // ---------- Ungueltige Anfrage ----------
  const bad = await ctx.run(`window.jc.seriesTarget('../../etc').then(() => 'ok', (e) => String(e?.message ?? e))`);
  check('Eine ungueltige Kennung wird abgelehnt', bad !== 'ok', String(bad));

  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
