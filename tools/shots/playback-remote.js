// Wiedergabe unterwegs (1.2.111): Datei knapp unter der Grenze des Servers -> genau die Grenze angefragt, Direct Play, keine Umwandlung; Datei darueber ->
// Umwandlung mit einer Aufloesung, die zur Datenrate passt, und dem Grund im Wiedergabe-Protokoll (logs\wiedergabe.log); passt das Bild unter das Ziel,
// wird nichts Kleineres angefragt; ein zweiter Start fragt Heimnetz und Grenze nicht noch einmal ab; die Zeitmarken stehen im Protokoll. Port 9311.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/playback-remote.js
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
  await new Promise((r) => server.listen(9311, '127.0.0.1', r));
  await ctx.wait(300);
  const player = ctx.player;
  const until = async (fn, ms = 12000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const infos = () => state.log.filter((l) => l.at === 'PlaybackInfo');
  const network = () => state.log.map((l) => l.at).filter((a) => ['/System/Endpoint', '/Users/Me', '/System/Configuration'].includes(a));
  const logFile = path.join(app.getPath('userData'), 'logs', 'wiedergabe.log');
  const text = () => (fs.existsSync(logFile) ? fs.readFileSync(logFile, 'utf8') : '');
  /** Angaben einer Zeile des Protokolls ("... titel {json}"), die letzte dieser Art. */
  const line = (name) => {
    const hit = text().split('\n').reverse().find((l) => l.includes(` ${name} {`));
    return hit ? JSON.parse(hit.slice(hit.indexOf('{'))) : null;
  };
  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol'); // 4K, 52 Mbit/s
  const setLimit = (bps) => Object.assign(state.limits, { local: false, user: bps, server: 0, serverForbidden: false, endpointMissing: false, meMissing: false });
  const play = async () => {
    state.log.length = 0;
    await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
    return (await until(() => player.state.phase === 'playing')) && until(() => !!line('erstes-bild'), 4000);
  };
  const stop = async () => {
    await player.stop();
    await until(() => !player.active, 5000);
    await ctx.wait(400);
  };

  setLimit(53_000_000); // knapp ueber der Datenrate der Datei
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:9311', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);

  // ---------- Knapp unter der Grenze: unveraendert ----------
  check('Wiedergabe startet (Datei 52, Grenze 53 Mbit/s)', await play());
  check('Datei knapp unter der Grenze: angefragt ist genau die Grenze, einmal', infos().length === 1 && infos()[0].maxBitrate === 53_000_000 && infos()[0].profileMaxBitrate === 53_000_000, JSON.stringify(infos().map((l) => l.maxBitrate)));
  check('...und sie laeuft unveraendert (Direct Play)', player.state.method === 'DirectPlay', player.state.method);
  const direct = line('titel');
  check('Protokoll: Datenraten, keine Gruende, keine Umwandlung, Grenze des Servers', direct?.methode === 'DirectPlay' && direct.hls === false && direct.datei === 52_000_000 && direct.bild > 0 && direct.gruende.length === 0 && direct.kleiner === null && direct.obergrenze === 'Grenze des Servers' && direct.grenzeServer === 53_000_000 && direct.heimnetz === false, JSON.stringify(direct));
  check('Protokoll: gewaehlte Spuren (Ton mit Nummer, Untertitel aus = -1 oder Nummer)', Number.isInteger(direct?.ton) && Number.isInteger(direct?.untertitel), `ton ${direct?.ton}, untertitel ${direct?.untertitel}`);
  const marks = [direct?.zeiten?.grenze, direct?.zeiten?.antwort, line('laeuft')?.nachMs, line('erstes-bild')?.nachMs];
  check('Protokoll: Zeitmarken seit dem Start, der Reihe nach (Grenze, Antwort, geladen, erstes Bild)', marks.every((m) => Number.isFinite(m) && m >= 0) && marks.every((m, i) => i === 0 || m >= marks[i - 1]), marks.join(' / '));
  player._onCommand({ type: 'seek', to: 300 });
  await ctx.wait(500);
  check('...das erste Bild steht einmal je Titel da, nicht nach jedem Sprung', text().split('\n').filter((l) => l.includes(' erstes-bild ')).length === 1);
  await stop();

  // ---------- Zweiter Start: nichts noch einmal fragen ----------
  check('Zweiter Start', await play());
  check('Heimnetz und Grenze sind gemerkt: der zweite Start fragt sie nicht noch einmal ab', network().length === 0, JSON.stringify(network()));
  await stop();

  // ---------- Ueber der Grenze: Umwandlung mit Grund ----------
  setLimit(8_000_000);
  await ctx.backend.refreshLimits(true);
  check('Wiedergabe startet (Datei 52, Grenze 8 Mbit/s)', await play());
  const heights = infos().map((l) => l.codecProfiles?.[0]?.Conditions?.map((c) => `${c.Property}<=${c.Value}`).join(',') ?? '');
  check('Datei ueber der Grenze: der Server kodiert das Bild neu, darum eine Aufloesung, die zu 8 Mbit/s passt (1080p)', infos().length === 2 && infos().every((l) => l.maxBitrate === 8_000_000) && heights[0] === '' && heights[1] === 'Height<=1080', JSON.stringify(heights));
  const converted = line('titel');
  check('Protokoll: Umwandlung mit dem Grund des Servers und der Aufloesung', converted?.methode === 'Transcode' && converted.hls === true && JSON.stringify(converted.gruende) === '["ContainerBitrateExceedsLimit"]' && converted.kleiner?.height === 1080, JSON.stringify(converted));
  check('...ohne Adresse, Token und Titelnamen', !/127\.0\.0\.1|master\.m3u8|ApiKey|api_key|Aurora/i.test(text()));
  await stop();

  // ---------- Nur die Datei als Ganzes liegt darueber: das Bild bleibt ----------
  setLimit(50_000_000);
  await ctx.backend.refreshLimits(true);
  const source = movie.MediaSources[0];
  const video = source.MediaStreams.find((s) => s.Type === 'Video');
  check('Wiedergabe startet (Bild passt unter die Grenze, die Datei mit ihrem Ton nicht)', video.BitRate <= 50_000_000 && (await play()), `Bild ${video.BitRate}, Datei ${source.Bitrate}`);
  check('Kopiert der Server das Bild, wird nichts Kleineres angefragt (4K und HDR bleiben)', infos().length === 1 && line('titel')?.kleiner === null && line('titel')?.gruende.length === 1, `${infos().length} Anfragen, ${JSON.stringify(line('titel'))}`);
  await stop();

  // ---------- Vorschau der Detailseite: derselbe Weg ----------
  setLimit(8_000_000);
  await ctx.backend.refreshLimits(true);
  state.log.length = 0;
  await player.outlook({ itemId: movie.Id });
  check('Vorschau der Detailseite plant genauso (zweite Anfrage mit 1080p)', infos().length === 2 && infos()[1].codecProfiles?.[0]?.Conditions?.[0]?.Value === '1080', JSON.stringify(infos().map((l) => l.codecProfiles)));

  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
