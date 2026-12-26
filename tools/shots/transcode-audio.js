// Transcoding und Ton-Ausgabe im Player (JC_DEV=1, JC_FAKE_MPV=1): Spurwechsel im Transcode, Rueckfall auf Transcode,
// Stereo-Profil, Bitstream-Schutz, Ton-Rueckfall, Kanalumschaltung, Statistik nur bei offener Info.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/transcode-audio.js
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { server, items, state, TOKEN } = require('../mock-server');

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
  // Schliesst die Aktion den Player, ist das Overlay schon weg, bevor executeJavaScript antwortet: das ist Absicht und kein Fehler
  const ev = (js) => player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
  const cmd = (c) => ev(`window.player.send(${JSON.stringify(c)})`);
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(50);
    }
    return false;
  };
  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol');
  const log = path.join(os.tmpdir(), `jc-fake-${process.pid}.log`);
  const fakeLog = () => (fs.existsSync(log) ? fs.readFileSync(log, 'utf8').trim().split('\n').map((l) => JSON.parse(l)) : []);
  const fresh = () => {
    fs.rmSync(log, { force: true });
    player.fake.env.FAKE_LOG = log;
  };
  const infos = () => state.log.filter((l) => l.at === 'PlaybackInfo');
  const start = async (req = {}) => {
    fresh();
    state.log.length = 0;
    await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false, ${Object.entries(req).map(([k, v]) => `${k}: ${JSON.stringify(v)}`).join(', ')} })`);
    return waitFor(() => player.state.phase === 'playing');
  };
  const stop = async () => {
    await cmd({ type: 'close' });
    await waitFor(() => !player.mpv && !player.overlay);
    await ctx.wait(300);
  };
  const dev = (over = {}) => ({ id: '{0.0.0.00000000}.{AAAA}', name: 'Test-Geraet', form: 1, channels: 2, mask: 3, physical: 0, default: true, ...over });
  const probeWith = (list) => ({ get: () => list, known: async () => list, ensureFresh: () => list, refresh: async () => list });
  const settings = (patch) => ctx.config.updateSettings({ player: patch });

  // ---------- A. Transcode (Bitratenlimit): Spuren kommen vom Server, Wechsel laedt neu ----------
  await settings({ maxBitrateMbps: 8 });
  check('Transcode gestartet', await start(), `phase=${player.state.phase}`);
  check('Methode Transcode, HLS-URL', player.state.method === 'Transcode' && /master\.m3u8/.test(player.cur?.res.url ?? ''), player.state.method);
  // Jellyfin (und der Testserver) haengen das Token als ApiKey an die Adresse; mpv bekommt es nur im Kopf (Plan Q5)
  check('Adresse fuer mpv ohne Token, das Token steht nur im Kopf', !/api_?key/i.test(player.cur?.res.url ?? '') && fakeLog().filter((l) => l.cmd === 'loadfile').every((l) => !JSON.stringify(l.args).includes(TOKEN)), player.cur?.res.url);
  const i0 = infos()[0];
  check('PlaybackInfo nennt die gewaehlte Tonspur (nur diese steckt im Transcode-Strom)', i0?.audioIndex === 1, `audioIndex=${i0?.audioIndex}`);
  const tr0 = player.state.tracks;
  check('Spurliste im Transcode kommt vom Server (alle Ton- und Untertitelspuren)', tr0?.audio?.length === 2 && tr0?.sub?.length >= 3, `${tr0?.audio?.length} Ton / ${tr0?.sub?.length} Untertitel`);
  check('Aktuelle Tonspur ist markiert', tr0.audio.find((a) => a.selected)?.id === 1);
  await ctx.wait(1200);

  // Tonspur wechseln -> neuer Transcode an der aktuellen Position
  const posBefore = player.state.position;
  state.log.length = 0;
  await cmd({ type: 'audio', id: 2 });
  check('Tonwechsel laedt neu (neue PlaybackInfo mit der Tonspur)', await waitFor(() => infos().some((l) => l.audioIndex === 2)), JSON.stringify(infos().map((l) => l.audioIndex)));
  check('...und startet wieder', await waitFor(() => player.state.phase === 'playing' && player.cur?.audioIdx === 2), `phase=${player.state.phase} idx=${player.cur?.audioIdx}`);
  const nInfo = infos().find((l) => l.audioIndex === 2);
  check('...an der aktuellen Position (nicht von vorn)', Math.abs(nInfo.startTicks / 1e7 - posBefore) < 4, `${(nInfo.startTicks / 1e7).toFixed(1)} s ~ ${posBefore.toFixed(1)} s`);
  check('Der alte Transcode wird gemeldet und beendet', await waitFor(() => state.log.some((l) => l.at === '/Sessions/Playing/Stopped')), state.log.map((l) => l.at).join(' > '));
  check('Spurliste zeigt die neue Tonspur', player.state.tracks.audio.find((a) => a.selected)?.id === 2);

  /** Ein Klick auf das schon Gewaehlte: der Strom laeuft weiter, und der Server wird nicht gefragt. */
  const keeps = async (command) => {
    await waitFor(() => player.state.phase === 'playing' && !player.busy);
    const { cur } = player;
    state.log.length = 0;
    await cmd(command);
    await ctx.wait(700);
    return player.cur === cur && player.state.phase === 'playing' && infos().length === 0;
  };
  check('Klick auf die laufende Tonspur laedt nicht neu', await keeps({ type: 'audio', id: 2 }), `${infos().length} Anfragen`);

  // Textuntertitel im Transcode: kommt als Datei vom Server (sub-add)
  state.log.length = 0;
  await cmd({ type: 'sub', id: 3 });
  check('Untertitelwechsel laedt neu mit der Untertitelspur', await waitFor(() => infos().some((l) => l.subtitleIndex === 3)), JSON.stringify(infos().map((l) => l.subtitleIndex)));
  await waitFor(() => player.state.phase === 'playing' && player.cur?.subIdx === 3);
  check('Untertitel wird als externe Datei angehaengt und gewaehlt', await waitFor(() => (player.mpv.prop('track-list') ?? []).some((t) => t.type === 'sub' && t.external && t.selected)), JSON.stringify(player.mpv.prop('track-list')?.filter((t) => t.external)));
  const subAdds = fakeLog().filter((l) => l.cmd === 'sub-add');
  check('...ohne Token in seiner Adresse', subAdds.length > 0 && subAdds.every((l) => !JSON.stringify(l.args).includes(TOKEN) && !/api_?key/i.test(JSON.stringify(l.args))), JSON.stringify(subAdds.map((l) => l.args[0])));
  check('Tonspur bleibt beim Untertitelwechsel erhalten', player.cur?.audioIdx === 2 && infos().at(-1)?.audioIndex === 2, `audio=${player.cur?.audioIdx}`);
  check('Klick auf den angehaengten Untertitel laedt nicht neu', await keeps({ type: 'sub', id: 3 }), `${infos().length} Anfragen`);
  await cmd({ type: 'sub', id: null });
  check('Untertitel aus: neue Anfrage mit -1', await waitFor(() => infos().some((l) => l.subtitleIndex === -1)), JSON.stringify(infos().map((l) => l.subtitleIndex)));
  await waitFor(() => player.state.phase === 'playing');
  check('Klick auf "Aus", wenn schon keiner laeuft, laedt nicht neu', await keeps({ type: 'sub', id: null }), `${infos().length} Anfragen`);

  // Solange der Server den neuen Strom plant, laeuft der bisherige weiter und nimmt Spruenge an: der neue beginnt, wo er dann steht
  state.delays.playbackInfo = 1200;
  const old = player.cur;
  await cmd({ type: 'audio', id: 1 });
  await cmd({ type: 'seek', to: 1800 });
  let goal = 1800;
  for (; player.cur === old && goal < 2400; goal += 10) {
    await cmd({ type: 'seek', by: 10 });
    await ctx.wait(120);
  }
  state.delays.playbackInfo = 0;
  await waitFor(() => player.state.phase === 'playing' && player.cur?.audioIdx === 1);
  check('Spruenge waehrend des Tonwechsels bleiben: der neue Strom beginnt dort, wo der alte stand', goal > 1820 && Math.abs(player.cur.startSec - goal) < 15, `${player.cur.startSec.toFixed(1)} s ~ ${goal} s`);
  await ctx.wait(400); // der letzte Sprung kann den neuen Strom getroffen haben: er soll unten nicht mitzaehlen

  // Schnelle Spruenge werden zu einem zusammengefasst (jeder Sprung startet beim Server eine neue Codierung)
  fresh();
  const before = player.mpv.prop('time-pos');
  for (let i = 0; i < 4; i++) await cmd({ type: 'seek', by: 10 });
  await ctx.wait(900);
  const seeks = fakeLog().filter((l) => l.cmd === 'seek');
  const ahead = seeks[0]?.args[0] - before; // etwas mehr als 40: der Film laeuft weiter, bis der Sprung abgeht
  check('Mehrere schnelle Spruenge im Transcode = ein Seek um alle zusammen', seeks.length === 1 && ahead >= 40 && ahead < 42, `${before} -> ${JSON.stringify(seeks.map((s) => s.args))}`);
  await stop();

  // Der Untertitel scheitert (etwa 504 eines Proxys, solange der Server ihn noch herauszieht): er kommt von selbst nach, ein Klick auf ihn laedt neu
  const attached = () => (player.mpv?.prop('track-list') ?? []).some((t) => t.type === 'sub' && t.external && t.selected);
  const subAdded = () => fakeLog().filter((l) => l.cmd === 'sub-add').length;
  player.fake.env.FAKE_SUB_FAIL = '1';
  check('Start mit einem Untertitel, der zuerst scheitert', (await start({ subtitleIndex: 3 })) && (await waitFor(subAdded, 3000)) && !attached());
  const patient = player.cur;
  check('...nach einigen Sekunden ist er da und gewaehlt, ohne dass der Film neu laedt', (await waitFor(attached, 6000)) && player.cur === patient && infos().length === 1 && subAdded() === 2, `${infos().length} Anfragen, ${subAdded()} Versuche`);
  await stop();
  await start({ subtitleIndex: 3 });
  await waitFor(subAdded, 3000);
  await cmd({ type: 'sub', id: 3 });
  check('Fehlt er noch, laedt ein Klick auf ihn neu', (await waitFor(attached, 2500)) && infos().length === 2 && infos()[1].subtitleIndex === 3, JSON.stringify(infos().map((l) => l.subtitleIndex)));
  await stop();
  delete player.fake.env.FAKE_SUB_FAIL;

  // Spruenge, solange der Strom noch laedt: mpv lehnt sie bis dahin ab (bis 1.2.126 gingen sie verloren)
  player.fake.env.FAKE_LOAD_MS = '1500';
  const loadingAt = async (sec) => {
    fresh();
    state.log.length = 0;
    await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false, startTicks: ${sec * 1e7} })`);
    return player.cur?.started === false ? player.cur.startSec : NaN;
  };
  const near = (a, b, d = 2) => Math.abs(a - b) <= d;
  const from = await loadingAt(600);
  await ev(`document.querySelector('.seek').dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, clientX: 300, pointerId: 1 }))`); // Laenge noch unbekannt
  await cmd({ type: 'seek', by: 10 });
  await cmd({ type: 'seek', by: 10 });
  check('Sprung waehrend des Ladens: die Leiste zeigt die Stelle sofort', near(player.state.position, from + 20, 0.01) && (await waitFor(() => ev(`document.querySelector('.seek').getAttribute('aria-valuenow') === '${Math.round(from + 20)}'`), 1500)), `${from} -> ${player.state.position} s`);
  check('...und dort beginnt der Film', (await waitFor(() => player.state.phase === 'playing')) && (await waitFor(() => player.mpv.prop('time-pos') > from + 19, 2000)) && near(player.state.position, from + 21, 3), `${player.state.position?.toFixed(1)} s`);
  check('...mit einem Sprung fuer beide Tastendruecke', fakeLog().filter((l) => l.cmd === 'seek').length === 1, JSON.stringify(fakeLog().filter((l) => l.cmd === 'seek').map((l) => l.args)));
  check('...der Server erfaehrt gleich diese Stelle', near(state.log.find((l) => l.at === '/Sessions/Playing')?.PositionTicks / 1e7, from + 20, 0.1), `${state.log.find((l) => l.at === '/Sessions/Playing')?.PositionTicks / 1e7} s`);
  await stop();
  // Danach noch waehrend des Ladens eine andere Tonspur: der neue Strom beginnt gleich an der gewuenschten Stelle
  await loadingAt(600);
  await cmd({ type: 'seek', to: 2400 });
  await cmd({ type: 'audio', id: 2 });
  check('Sprung und Tonwechsel waehrend des Ladens: der neue Strom beginnt an der gewuenschten Stelle', (await waitFor(() => player.state.phase === 'playing' && player.cur?.audioIdx === 2)) && near(infos().at(-1).startTicks / 1e7, 2400, 0.1) && near(player.state.position, 2400, 3), `${infos().at(-1).startTicks / 1e7} s, laeuft bei ${player.state.position?.toFixed(1)} s`);
  await stop();
  delete player.fake.env.FAKE_LOAD_MS;

  // ---------- B. Direct Play: Spruenge gehen einzeln durch ----------
  await settings({ maxBitrateMbps: 0 });
  check('Direct Play gestartet', await start());
  fresh();
  await cmd({ type: 'seek', by: 10 });
  await cmd({ type: 'seek', by: 10 });
  await ctx.wait(500);
  check('Direct Play: Spruenge sofort und einzeln', fakeLog().filter((l) => l.cmd === 'seek').length === 2);

  // Statistik nur bei offener Info
  const observed = () => fakeLog().filter((l) => l.cmd === 'observe_property').map((l) => l.args[1]);
  check('Ohne Technik-Info keine Statistik-Eigenschaften beobachtet', !observed().includes('estimated-vf-fps') && !observed().includes('demuxer-cache-time'));
  await cmd({ type: 'stats', on: true });
  await ctx.wait(300);
  check('Technik-Info offen: Statistik wird beobachtet', fakeLog().filter((l) => l.cmd === 'observe_property').map((l) => l.args[1]).includes('estimated-vf-fps'));
  await cmd({ type: 'stats', on: false });
  await ctx.wait(300);
  check('Technik-Info zu: Statistik wird abgemeldet', fakeLog().some((l) => l.cmd === 'unobserve_property'));

  // Kanalumschaltung waehrend der Wiedergabe
  await cmd({ type: 'channels', value: '5.1' });
  await waitFor(() => player.state.audioOut?.channels === 6);
  check('Kanalumschaltung auf 5.1 erreicht mpv und die Anzeige', player.state.audioOut?.channels === 6 && player.state.audioCfg?.mode === '5.1', JSON.stringify(player.state.audioOut));
  await cmd({ type: 'channels', value: 'stereo' });
  await waitFor(() => player.state.audioOut?.channels === 2);
  check('Umschalten auf Stereo wirkt sofort', player.state.audioOut?.channels === 2 && player.state.audioCfg?.mode === 'stereo' && player.audio.outChannels === 2);
  await cmd({ type: 'channels', value: 'bogus' });
  await ctx.wait(200);
  check('Ungueltiger Kanalmodus wird ignoriert', player.state.audioCfg?.mode === 'stereo');

  // Qualitaet im Player (Plan P21, Stufen wie die Apple-App): Popup, Wahl erzeugt einen Transcode an der aktuellen Position, "Automatisch" geht zurueck
  check('Direct Play im Heimnetz: die Anfrage nennt trotzdem eine Zahl ("keine Grenze" = 400 Mbit/s)', infos()[0]?.maxBitrate === 400_000_000 && infos()[0]?.profileMaxBitrate === 400_000_000, JSON.stringify(infos().map((l) => [l.maxBitrate, l.profileMaxBitrate])));
  const qBtn = `document.querySelector('.cluster .ibtn[title="Qualität & Bildformat"]')`;
  check('Qualitaets-Knopf ist sichtbar (Transcoding erlaubt)', await ev(`!!${qBtn} && !${qBtn}.hidden`));
  await ev(`${qBtn}.click()`);
  await ctx.wait(450);
  // nur der Abschnitt "Qualitaet": die letzten vier Zeilen sind das Bildformat (Automatisch, Einpassen, Fuellen, Dehnen)
  const qRows = await ev(`[...document.querySelectorAll('.pop .opt')].map((b) => b.innerText.replace(/\\s+/g, ' ').trim()).slice(0, -4)`);
  const fRows = await ev(`[...document.querySelectorAll('.pop .opt')].map((b) => b.innerText.replace(/\\s+/g, ' ').trim()).slice(-4)`);
  check('Im selben Menue: Bildformat Automatisch, Einpassen, Fuellen, Dehnen ("Automatisch" sagt, was es gerade bedeutet)', /^Automatisch (Einpassen|Füllen)$/.test(fRows[0]) && JSON.stringify(fRows.slice(1)) === JSON.stringify(['Einpassen', 'Füllen', 'Dehnen']), JSON.stringify(fRows));
  check(
    'Popup: Automatisch, 4K 40, 1080p hoch 20, 1080p 8, 720p 4, 480p 2 (wie die Apple-App)',
    JSON.stringify(qRows) === JSON.stringify(['Automatisch', '4K 40 Mbit/s', '1080p hoch 20 Mbit/s', '1080p 8 Mbit/s', '720p 4 Mbit/s', '480p 2 Mbit/s']),
    JSON.stringify(qRows)
  );
  check('Automatisch ist markiert', (await ev(`document.querySelector('.pop .opt.sel')?.innerText ?? ''`)).startsWith('Automatisch'));
  await ctx.capture(path.join(out, 'TA-quality-menu.png'), player.overlay);
  const posQ = player.state.position;
  state.log.length = 0;
  await ev(`[...document.querySelectorAll('.pop .opt')].find((b) => /^1080p\\s+8 Mbit/.test(b.innerText.trim())).click()`);
  check('Wahl "8 Mbit/s": neue PlaybackInfo mit Bitratengrenze', await waitFor(() => infos().some((l) => l.maxBitrate === 8_000_000)), JSON.stringify(infos().map((l) => l.maxBitrate)));
  check('...der Server transcodiert, der Player laeuft weiter', await waitFor(() => player.state.phase === 'playing' && player.state.method === 'Transcode'), `phase=${player.state.phase} method=${player.state.method}`);
  check('...an der aktuellen Position', Math.abs(infos().find((l) => l.maxBitrate === 8_000_000).startTicks / 1e7 - posQ) < 6, `${(infos()[0].startTicks / 1e7).toFixed(1)} s ~ ${posQ.toFixed(1)} s`);
  check('Anzeige kennt die Grenze, Symbol ist hervorgehoben', player.state.quality?.mbps === 8 && (await ev(`${qBtn}.classList.contains('lim')`)));
  check('Tonspur bleibt bei der Qualitaetswahl erhalten', infos().at(-1)?.audioIndex === player.cur?.audioIdx);
  state.log.length = 0;
  await cmd({ type: 'quality', mbps: 0 });
  check('Zurueck auf Automatisch: im Heimnetz Direct Play ohne eigene Grenze', await waitFor(() => player.state.phase === 'playing' && player.state.method === 'DirectPlay') && infos().at(-1)?.maxBitrate === 400_000_000, `method=${player.state.method} max=${infos().at(-1)?.maxBitrate}`);
  state.log.length = 0;
  await cmd({ type: 'quality', mbps: -5 });
  await cmd({ type: 'quality', mbps: 'x' });
  await cmd({ type: 'quality', mbps: 0 });
  await ctx.wait(500);
  check('Ungueltige oder unveraenderte Qualitaet loest nichts aus', infos().length === 0, `${infos().length} Anfragen`);
  await cmd({ type: 'quality', mbps: 4 });
  await waitFor(() => player.state.method === 'Transcode' && player.state.phase === 'playing');
  await stop();
  check('Die Wahl gilt nur fuer diese Wiedergabe', player.quality === undefined);

  // ---------- C. Stereo-Ausgabe: Transcode-Profil, Argumente, Bitstream-Schutz ----------
  const realProbe = player.audioProbe;
  player.audioProbe = probeWith([dev({ form: 3, channels: 2, name: 'Kopfhoerer' })]);
  await settings({ audioPassthrough: true, audioExclusive: true, maxBitrateMbps: 8 });
  check('Stereo-Geraet + Passthrough-Wunsch: Wiedergabe startet', await start());
  const argv = fakeLog()[0]?.args ?? [];
  check('mpv bekommt Stereo', argv.includes('--audio-channels=stereo'), argv.filter((a) => a.startsWith('--audio')).join(' '));
  check('Kein Bitstream an Kopfhoerern (sonst Stille)', !argv.some((a) => a.startsWith('--audio-spdif') || a === '--audio-exclusive=yes' || a === '--ao=wasapi'), argv.filter((a) => /spdif|exclusive|--ao/.test(a)).join(' '));
  check('Transcode-Profil verlangt hoechstens 2 Kanaele (Server mischt herunter)', infos()[0]?.maxAudioChannels === '2', `MaxAudioChannels=${infos()[0]?.maxAudioChannels}`);
  check('Anzeige kennt das Geraet', player.state.audioCfg?.device === 'Kopfhoerer' && player.state.audioCfg?.passthroughBlocked === true, JSON.stringify(player.state.audioCfg));
  const audio = await player.audioOutput();
  check('IPC-Auskunft fuer die Oberflaeche', audio.outChannels === 2 && audio.passthroughBlocked === true, JSON.stringify(audio));
  await stop();

  // HDMI-Receiver mit 8 Kanaelen: Bitstream erlaubt, Surround bleibt
  player.audioProbe = probeWith([dev({ form: 9, channels: 8, name: 'AV-Receiver' })]);
  await settings({ maxBitrateMbps: 8 });
  check('HDMI-Receiver + Passthrough: Wiedergabe startet', await start());
  const argv2 = fakeLog()[0]?.args ?? [];
  check('Bitstream bleibt an HDMI', argv2.includes('--ao=wasapi') && argv2.some((a) => a.startsWith('--audio-spdif')) && argv2.includes('--audio-exclusive=yes'));
  check('Transcode-Profil bleibt bei 8 Kanaelen', infos()[0]?.maxAudioChannels === '8', `MaxAudioChannels=${infos()[0]?.maxAudioChannels}`);
  await stop();
  player.audioProbe = realProbe;
  await settings({ audioPassthrough: false, audioExclusive: false, maxBitrateMbps: 0 });

  // ---------- D. Ton-Rueckfall: Ausgabe laesst sich nicht oeffnen -> automatisch PCM-Stereo ----------
  player.fake.env.FAKE_NO_AO = '1';
  check('Start bei defekter Tonausgabe', await start());
  check('Anfangs keine Tonausgabe', !player.state.audioOut?.active);
  const healed = await waitFor(() => player.state.notice?.kind === 'audioFallback' && player.state.audioOut?.active, 12000);
  check('Nach wenigen Sekunden schaltet der Player selbst auf PCM-Stereo um', healed, JSON.stringify({ notice: player.state.notice, out: player.state.audioOut }));
  const cmds = fakeLog().filter((l) => l.cmd);
  check('Rueckfall-Befehle: kein Bitstream, nicht exklusiv, Stereo, dann die Tonspur neu gewaehlt', ['audio-spdif', 'audio-exclusive', 'audio-channels'].every((p) => cmds.some((c) => c.cmd === 'set_property' && c.args[0] === p)) && cmds.slice(cmds.findLastIndex((c) => c.args[0] === 'audio-channels')).some((c) => c.cmd === 'set_property' && c.args[0] === 'aid' && Number.isInteger(c.args[1])));
  check('Anzeige zeigt Stereo', player.state.audioCfg?.mode === 'stereo' && player.state.audioOut?.channels === 2);
  await stop();
  delete player.fake.env.FAKE_NO_AO;

  // Mit Ton, aber pausiert/ladend: kein falscher Alarm
  check('Start mit funktionierender Ausgabe', await start());
  await ctx.wait(4500);
  check('Funktionierender Ton loest keinen Rueckfall aus', player.state.notice?.kind !== 'audioFallback' && player.state.audioCfg?.mode === 'auto', JSON.stringify(player.state.audioCfg));
  await stop();

  // ---------- E. Rueckfall, wenn sich die Datei nicht oeffnen laesst: erst dieselbe Adresse mit curl, dann ein Transcode ----------
  /** Jedes Laden in mpv: die Adresse und ob curl eingeschaltet war. */
  const loads = () => {
    let curl = null;
    return fakeLog().flatMap((l) => {
      if (l.cmd === 'set_property' && l.args[0] === 'curl-enabled') curl = l.args[1];
      return l.cmd === 'loadfile' ? [{ url: l.args[0], curl }] : [];
    });
  };
  player.fake.env.FAKE_FAIL_DIRECT = 'ffmpeg';
  const opened = await start();
  check('Oeffnet FFmpeg die Datei nicht (etwa weil der Server weiterleitet), laedt der Player dieselbe Adresse mit curl', opened && player.state.method === 'DirectPlay' && JSON.stringify(loads().map((l) => l.curl)) === '[false,true]' && loads()[0].url === loads()[1].url, JSON.stringify({ phase: player.state.phase, loads: loads() }));
  check('...ohne eine zweite Anfrage und ohne Hinweis', infos().length === 1 && player.state.notice?.kind !== 'transcodeFallback', `${infos().length} Anfragen, ${JSON.stringify(player.state.notice)}`);
  await stop();
  // Auf einen Server, der schweigt, wartet curl ohne Ende: der zweite Versuch endet eine Minute nach dem Wunsch. Damit das hier nicht so lange dauert, liegt der
  // Wunsch schon weiter zurueck, wenn FFmpeg aufgibt
  const { log: playbackLog } = player;
  const silent = async (waitedSec) => {
    playbackLog.note = (event, fields) => {
      if (event === 'end-file' && player.cur && !player.cur.res.isHls) player.cur.since = Date.now() - waitedSec * 1000;
      return Object.getPrototypeOf(playbackLog).note.call(playbackLog, event, fields);
    };
    const plays = await start();
    delete playbackLog.note;
    return { plays, notice: player.state.notice?.kind, loads: loads().map((l) => `${l.curl ? 'curl' : 'FFmpeg'} ${/m3u8/.test(l.url) ? 'Umwandlung' : 'Datei'}`) };
  };
  player.fake.env.FAKE_FAIL_DIRECT = 'silent';
  const ended = await silent(58.5);
  check('Antwortet auch curl niemand, endet der Versuch nach der Frist, und der Player weicht auf Transcode aus', ended.plays && ended.notice === 'transcodeFallback' && JSON.stringify(ended.loads) === '["FFmpeg Datei","curl Datei","curl Umwandlung"]', JSON.stringify(ended));
  await stop();
  const tooLate = await silent(61);
  check('Hat schon FFmpeg die ganze Frist gewartet, faellt der zweite Versuch weg', tooLate.plays && JSON.stringify(tooLate.loads) === '["FFmpeg Datei","curl Umwandlung"]', JSON.stringify(tooLate));
  await stop();
  player.fake.env.FAKE_FAIL_DIRECT = '1';
  fresh();
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false, startTicks: ${600 * 1e7} })`);
  check('Direct Play scheitert -> Player weicht automatisch auf Transcode aus', await waitFor(() => player.state.phase === 'playing' && player.cur?.res.method === 'Transcode', 10000), `phase=${player.state.phase} method=${player.cur?.res.method}`);
  check('...ohne Grenze kopiert der Server das Bild und wandelt nur den Ton: angezeigt als Direct Stream', player.state.method === 'DirectStream' && player.state.tags?.[0]?.text === 'Direct Stream', `${player.state.method} ${JSON.stringify(player.state.tags?.map((t) => t.text))}`);
  check('Zweite Anfrage schliesst Direct Play aus', infos().length === 2 && infos()[0].enableDirectPlay !== false && infos()[1].enableDirectPlay === false, JSON.stringify(infos().map((l) => l.enableDirectPlay)));
  check('Hinweis fuer den Nutzer', player.state.notice?.kind === 'transcodeFallback');
  check('Der Transcode setzt dort fort, wo Direct Play scheiterte (595 s = 600 s minus Ruecksprung)', Math.abs(infos()[1].startTicks / 1e7 - 595) < 3, `${(infos()[1].startTicks / 1e7).toFixed(1)} s`);
  await stop();

  // Transcode verboten: Fehler statt Ausweichen
  await settings({ allowTranscode: false });
  fresh();
  state.log.length = 0;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  check('Transcode verboten: Fehleranzeige statt Ausweichen', await waitFor(() => player.state.phase === 'error', 8000), `phase=${player.state.phase}`);
  check('...und keine zweite PlaybackInfo', infos().length === 1, `${infos().length} Anfragen`);
  await stop();
  delete player.fake.env.FAKE_FAIL_DIRECT;
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  await waitFor(() => player.state.phase === 'playing', 8000);
  await ev(`document.querySelector('.cluster .ibtn[title="Qualität & Bildformat"]').click()`);
  await ctx.wait(450);
  const heads = await ev(`[...document.querySelectorAll('.pop h4')].map((e) => e.textContent)`);
  check('Transcode verboten: das Menue "Qualitaet & Bildformat" bietet nur das Bildformat', player.state.quality?.allowed === false && JSON.stringify(heads) === JSON.stringify(['Bildformat']), JSON.stringify(heads));
  await stop();
  delete player.fake.env.FAKE_LOG; // was jetzt noch startet, schriebe sein "quit" erst beim Beenden der App, also nach dem Aufraeumen
  // Ueber das Internet liegt der Titel ueber der Grenze des Servers: er nennt den Umwandler, obwohl die Anfrage ihn ausschliesst
  Object.assign(state.limits, { local: false, server: 8_000_000 });
  state.log.length = 0;
  await ctx.run(`import('./js/actions.js').then((m) => m.playItem({ itemId: '${movie.Id}', resume: false }))`);
  const message = () => ctx.run(`document.querySelector('.notice-cap.in')?.innerText.replace(/\\s*\\n\\s*/g, ' | ') ?? ''`);
  check('Transcode verboten: laeuft der Titel nur umgewandelt, startet er nicht, und die Meldung nennt die Einstellung', (await waitFor(async () => /Der Titel braucht Transcoding, das aber ausgeschaltet ist\./.test(await message()), 4000)) && !player.overlay && infos().length === 1, await message());
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'TA-nur-umgewandelt.png'));
  Object.assign(state.limits, { local: true, server: 0 });
  await settings({ allowTranscode: true });

  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  fs.rmSync(log, { force: true });
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
