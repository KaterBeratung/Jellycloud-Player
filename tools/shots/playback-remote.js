// Wiedergabe unterwegs (1.2.111): Datei knapp unter der Grenze des Servers -> genau die Grenze angefragt, Direct Play, keine Umwandlung; Datei darueber ->
// Umwandlung mit einer Aufloesung, die zur Datenrate passt, und dem Grund im Wiedergabe-Protokoll (logs\wiedergabe.log); passt das Bild unter das Ziel,
// wird nichts Kleineres angefragt; ein zweiter Start fragt Heimnetz und Grenze nicht noch einmal ab; die Zeitmarken stehen im Protokoll. Sprengt nur der
// Ton die Grenze (1.2.116), fragt die App mit weniger Ton, notfalls in Stereo (1.2.117), und das Bild kommt unveraendert: Adresse fuer mpv, Protokoll,
// Tags, Detailseite. Was sie begrenzt, steht schon in der ersten Anfrage (1.2.120). Fortsetzen (1.2.119): im Strom des Umwandlers am Stueckanfang, bei Direct Play und beim Neuladen genau.
// Stuecklaenge (1.2.121): 3 s bei kopiertem Bild aus MKV, laenger bei MP4, sonst die des Servers. Port 9311.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/playback-remote.js
const fs = require('node:fs');
const os = require('node:os');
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
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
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
  const play = async (item = movie, startSec = 0) => {
    state.log.length = 0;
    await ctx.run(`window.jc.play({ itemId: '${item.Id}', resume: false${startSec ? `, startTicks: ${startSec * 1e7}` : ''} })`);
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
  check('Datei ueber der Grenze: der Server kodiert das Bild neu, darum gleich eine Aufloesung, die zu 8 Mbit/s passt (1080p), in einer Anfrage', JSON.stringify(heights) === '["Height<=1080"]' && infos()[0].maxBitrate === 8_000_000, JSON.stringify(heights));
  const converted = line('titel');
  check('Protokoll: Umwandlung mit dem Grund des Servers und der Aufloesung', converted?.methode === 'Transcode' && converted.hls === true && JSON.stringify(converted.gruende) === '["AudioCodecNotSupported","ContainerBitrateExceedsLimit"]' && converted.kleiner?.height === 1080, JSON.stringify(converted));
  check('Protokoll: Ziele fuer Bild und Ton (zusammen die Grenze), das Bild wird nicht kopiert; angezeigt wird Transcoding', converted?.zielBild === 7_360_000 && converted.zielTon === 640_000 && converted.bildKopiert === false && player.state.method === 'Transcode' && player.state.tags?.[0]?.text === 'Transcoding', `${converted?.zielBild} + ${converted?.zielTon}, ${JSON.stringify(player.state.tags?.map((t) => t.text))}`);
  check('...ohne Adresse, Token und Titelnamen', !/127\.0\.0\.1|master\.m3u8|ApiKey|api_key|Aurora/i.test(text()));
  await stop();

  // ---------- Nur die Datei als Ganzes liegt darueber: das Bild bleibt ----------
  setLimit(50_000_000);
  await ctx.backend.refreshLimits(true);
  const source = movie.MediaSources[0];
  const video = source.MediaStreams.find((s) => s.Type === 'Video');
  check('Wiedergabe startet (Bild passt unter die Grenze, die Datei mit ihrem Ton nicht)', video.BitRate <= 50_000_000 && (await play()), `Bild ${video.BitRate}, Datei ${source.Bitrate}`);
  check('Kopiert der Server das Bild, wird nichts Kleineres angefragt (4K und HDR bleiben)', infos().length === 1 && line('titel')?.kleiner === null && line('titel')?.bildKopiert === true, `${infos().length} Anfragen, ${JSON.stringify(line('titel'))}`);
  const tagTexts = () => player.state.tags?.map((t) => t.text) ?? [];
  check('...und so steht es im Player: Direct Stream mit 4K und Dolby Vision', player.state.method === 'DirectStream' && ['Direct Stream', '4K', 'Dolby Vision'].every((t, i) => tagTexts()[i] === t), JSON.stringify(tagTexts()));
  await stop();

  // ---------- Vorschau der Detailseite: derselbe Weg ----------
  setLimit(8_000_000);
  await ctx.backend.refreshLimits(true);
  state.log.length = 0;
  await player.outlook({ itemId: movie.Id });
  check('Vorschau der Detailseite plant genauso (eine Anfrage mit 1080p)', infos().length === 1 && infos()[0].codecProfiles?.[0]?.Conditions?.[0]?.Value === '1080', JSON.stringify(infos().map((l) => l.codecProfiles)));

  // ---------- Nur der Ton sprengt die Grenze (1.2.116): die Datei des Nutzers, 18,5 Mbit/s, Bild 10,5 Mbit/s (4K, Dolby Vision), TrueHD 7.1, Grenze 11 ----------
  const film = [...items.values()].find((i) => i.Name === 'Echoes of Tomorrow');
  const filmVideo = film.MediaSources[0].MediaStreams.find((s) => s.Type === 'Video');
  film.MediaSources[0].Bitrate = 18_512_000;
  Object.assign(filmVideo, { BitRate: 10_500_000, Height: 1608 });
  const receiver = [{ id: '{0.0.0.00000000}.{AAAA}', name: 'AV-Receiver', form: 9, channels: 8, mask: 3, physical: 0, default: true }];
  player.audioProbe = { get: () => receiver, known: async () => receiver, ensureFresh: () => receiver, refresh: async () => receiver }; // Mehrkanal: an Stereo passte das Bild schon immer
  setLimit(11_000_000);
  await ctx.backend.refreshLimits(true);
  const mpvLog = path.join(os.tmpdir(), `jc-fake-remote-${process.pid}.log`);
  player.fake.env.FAKE_LOG = mpvLog;
  const sent = () => (fs.existsSync(mpvLog) ? fs.readFileSync(mpvLog, 'utf8').trim().split('\n') : []).map((l) => JSON.parse(l));
  /** Was mpv oeffnet: die Angaben der letzten Adresse. */
  const opened = () => {
    const load = sent().filter((l) => l.cmd === 'loadfile').at(-1);
    return load ? Object.fromEntries(new URL(load.args[0]).searchParams) : {};
  };
  const asked = () => infos().map((l) => (l.codecProfiles ?? []).map((p) => `${p.Type} ${p.Conditions.map((c) => `${c.Property}<=${c.Value}`).join(',')}`).join('; '));

  check('Wiedergabe startet (Datei 18,5, Bild 10,5, Grenze 11 Mbit/s)', await play(film));
  check('Nur der Ton sprengt die Grenze: die App fragt gleich mit weniger Ton und derselben Obergrenze, einmal', JSON.stringify(asked()) === '["VideoAudio AudioBitrate<=448000"]' && infos().every((l) => l.maxBitrate === 11_000_000 && l.profileMaxBitrate === 11_000_000), JSON.stringify(asked()));
  const url = opened();
  check('mpv oeffnet den Strom mit kopiertem Bild (10552 fuer das Bild, 448 fuer den Ton, zusammen genau die Grenze, keine kleinere Aufloesung)', url.VideoBitrate === '10552000' && url.AudioBitrate === '448000' && !url.MaxHeight, `Bild ${url.VideoBitrate}, Ton ${url.AudioBitrate}, MaxHeight ${url.MaxHeight ?? '-'}`);
  check('...in Stuecken von 3 s (MKV: der Server kennt die Schluesselbilder)', url.SegmentLength === '3', url.SegmentLength);
  const kept = line('titel');
  check('Protokoll belegt es: Bild 10500 unter seinem Ziel 10552, Ton 448, Bild kopiert', kept?.bild === 10_500_000 && kept.zielBild === 10_552_000 && kept.zielTon === 448_000 && kept.bildKopiert === true && kept.kleiner?.audioBitrate === 448_000 && kept.methode === 'Transcode', JSON.stringify(kept));
  check('Player zeigt, was ankommt: Direct Stream, 4K, Dolby Vision, gewandelter Ton', JSON.stringify(tagTexts()) === JSON.stringify(['Direct Stream', '4K', 'Dolby Vision', 'AAC', '5.1', 'HEVC']), JSON.stringify(tagTexts()));
  await player.overlay.webContents.executeJavaScript("window.dispatchEvent(new KeyboardEvent('keydown', { key: 'i', bubbles: true }))");
  await ctx.wait(300);
  await ctx.capture(path.join(out, 'PR-01-player-bild-kopiert.png'), player.overlay);
  await stop();

  // ---------- Fortsetzen (1.2.119): Start am Anfang des Stuecks, statt Film zu laden, den niemand sieht ----------
  /** Startstelle und Genauigkeit beim letzten Laden, dazu die Genauigkeit danach. */
  const started = () => {
    const all = sent().filter((l) => l.cmd === 'loadfile' || (l.cmd === 'set_property' && ['start', 'hr-seek'].includes(l.args[0])));
    const at = all.findLastIndex((l) => l.cmd === 'loadfile');
    const last = (list, name) => list.findLast((l) => l.args[0] === name)?.args[1];
    return { start: last(all.slice(0, at), 'start'), seek: last(all.slice(0, at), 'hr-seek'), after: last(all, 'hr-seek') };
  };
  const rewind = player.getSettings().player.resumeRewindSec;
  check('Fortsetzen bei 600 s, kopiertes Bild: am Stueckanfang ab 596,5 s (Ruecksprung 5 s, im Mittel), danach springt mpv wieder genau', rewind === 5 && (await play(film, 600)) && (await until(() => started().after === 'default', 3000)) && started().start === '596.5' && started().seek === 'no', JSON.stringify(started()));
  player.quality = 8;
  await player._reload();
  await until(() => player.state.phase === 'playing' && player.state.method === 'Transcode');
  check('Neuladen mitten im Film (Qualitaet): genau an der Stelle', started().seek === 'default' && Math.abs(Number(started().start) - 596.5) < 8, JSON.stringify(started()));
  await stop();
  player.quality = 8;
  check('Fortsetzen bei 600 s, neu kodiertes Bild (Stuecke von 3 s, die Laenge des Servers): ab 596,5 s', (await play(film, 600)) && started().start === '596.5' && started().seek === 'no' && !opened().SegmentLength, JSON.stringify(started()));
  await stop();
  player.quality = undefined;
  // MP4: der Server kennt die Schluesselbilder nicht, seine Liste stimmt nur ungefaehr (mit kurzen Stuecken wiederholte mpv den Schluss des Films)
  film.MediaSources[0].Container = 'mov';
  check('MP4 mit kopiertem Bild: Stuecke von mindestens 12 s, Fortsetzen genau 5 s vor der Stelle (die Liste nennt den Stueckanfang nur ungefaehr)', (await play(film, 600)) && Number(opened().SegmentLength) >= 12 && line('titel')?.bildKopiert === true && started().start === '595' && started().seek === 'default', `Stuecke von ${opened().SegmentLength} s, ${JSON.stringify(started())}`);
  await stop();
  film.MediaSources[0].Container = 'mkv';
  await ctx.run('window.jc.setSettings({ player: { resumeRewindSec: 0 } })');
  check('Ohne Ruecksprung genau an der Stelle', (await play(film, 600)) && started().start === '600' && started().seek === 'default', JSON.stringify(started()));
  await stop();
  await ctx.run('window.jc.setSettings({ player: { resumeRewindSec: 5 } })');
  setLimit(53_000_000);
  await ctx.backend.refreshLimits(true);
  check('Direct Play: unveraendert genau, 5 s davor', (await play(film, 600)) && player.state.method === 'DirectPlay' && started().start === '595' && started().seek === 'default', JSON.stringify(started()));
  await stop();
  setLimit(11_000_000);
  await ctx.backend.refreshLimits(true);

  state.log.length = 0;
  await ctx.run(`location.hash = '#/item/${film.Id}'`);
  const pageTags = () => ctx.run(`[...document.querySelectorAll('.detail-info > .detail-tags .tag')].map((t) => t.textContent.trim())`);
  check('Detailseite: Direct Stream neben 4K und Dolby Vision, dieselbe eine Anfrage', (await until(async () => (await pageTags()).includes('Direct Stream') && infos().length === 1, 8000)) && (await pageTags()).includes('4K') && (await pageTags()).includes('Dolby Vision'), `${JSON.stringify(await pageTags())} ${JSON.stringify(asked())}`);
  await ctx.wait(700);
  await ctx.capture(path.join(out, 'PR-02-detail-bild-kopiert.png'));

  // ---------- Das Bild passt nur mit Stereo (1.2.117): fuer Mehrkanal blieben 300 kbit/s ----------
  filmVideo.BitRate = 10_700_000;
  const channels = () => infos().map((l) => l.maxAudioChannels).join(',');
  check('Bild 10,7 Mbit/s: die App fragt mit Stereo, der Server kopiert das Bild', (await play(film)) && JSON.stringify(asked()) === '["VideoAudio AudioBitrate<=256000"]' && channels() === '2', `${JSON.stringify(asked())}, Kanaele ${channels()}`);
  const mixed = opened();
  check('...mpv oeffnet genau diesen Strom: 10744 fuer das Bild, 256 fuer den Ton in zwei Kanaelen, keine kleinere Aufloesung', mixed.VideoBitrate === '10744000' && mixed.AudioBitrate === '256000' && mixed.TranscodingMaxAudioChannels === '2' && !mixed.MaxHeight, `Bild ${mixed.VideoBitrate}, Ton ${mixed.AudioBitrate}, Kanaele ${mixed.TranscodingMaxAudioChannels}`);
  check('...Protokoll und Player nennen es: Bild kopiert, Stereo', line('titel')?.bildKopiert === true && line('titel').kleiner?.audioChannels === 2 && JSON.stringify(tagTexts()) === JSON.stringify(['Direct Stream', '4K', 'Dolby Vision', 'AAC', 'Stereo', 'HEVC']), `${JSON.stringify(line('titel')?.kleiner)} ${JSON.stringify(tagTexts())}`);
  await stop();

  // Auch fuer Stereo zu wenig Platz (Bild 10,9 von 11): ein kleineres Bild, der Ton behaelt seine Kanaele. So knapp zeigt erst die Antwort, ob der Server das
  // Bild kopiert: hier bleiben es zwei Anfragen
  filmVideo.BitRate = 10_900_000;
  check('Bild 10,9 Mbit/s: fuer den Ton blieben 100 kbit/s, darum eine kleinere Aufloesung mit Mehrkanalton', (await play(film)) && JSON.stringify(asked()) === '["","Video Height<=1440"]' && channels() === '8,8' && opened().MaxHeight === '1440' && line('titel')?.bildKopiert === false, `${JSON.stringify(asked())}, Kanaele ${channels()}, Bild ${opened().VideoBitrate}, Ton ${opened().AudioBitrate}`);
  await stop();

  // Beachtet der Server die Grenze fuer den Ton nicht, bliebe es beim Neukodieren in 4K: dann die passende Aufloesung
  filmVideo.BitRate = 10_500_000;
  state.ignoresAudioLimit = true;
  check('Kommt das Bild trotz weniger Ton nicht als Kopie: zurueck auf die passende Aufloesung', (await play(film)) && JSON.stringify(asked()) === '["VideoAudio AudioBitrate<=448000","Video Height<=1440"]' && opened().MaxHeight === '1440' && line('titel')?.kleiner?.height === 1440 && tagTexts()[0] === 'Transcoding', `${JSON.stringify(asked())} ${JSON.stringify(tagTexts())}`);
  await stop();
  fs.rmSync(mpvLog, { force: true });

  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
