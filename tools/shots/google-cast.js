// "Uebertragen auf Chromecast", Oberflaeche (Plan-Chromecast.md 8): die Zustaende spielt das Szenario selbst ein (gcast:state wie aus dem Hauptprozess), Befehle
// faengt es ab. Es spricht kein Geraet an und sucht nicht im Netz. Mock-Server auf Port 8959.
//  Zeichen:  links vom Profil, getrennt/verbindet/verbunden, die Reiter ruecken nicht; Liste: Suche nur, solange sie offen ist, neue Geraete kommen unten dazu,
//            Hilfe nach 5 s, Doppelklick verbindet einmal, Abbrechen, Zustimmung, verbunden mit Lautstaerke
//  Karte:    klappt beim Start einmal von selbst auf, ohne den Fokus zu nehmen; Pause, Sprung, Zeitleiste (Meldungen stoeren das Ziehen nicht, nur der letzte
//            Wert geht hinaus), Spuren, Lautstaerke, fremde Uebertragung, Verbindung weg; auf jeder Seite, auch ueber dem Antwortfeld einer Meldung
//  Start:    "Abspielen" waehrend einer Verbindung ohne Vorhang, "Hier fortsetzen" mit; kein Trailer, kein Schild "Direktwiedergabe"; die eigene Sitzung
//            zaehlt nicht bei "Laeuft gerade"
//  Fragen und Fehler je einmal, im Hauptfenster und im Player; Menue im Player; Einfuehrung einmal
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/google-cast.js
const path = require('node:path');
const { ipcMain } = require('electron');
const { server, state, items, USER } = require('../mock-server');
const JCGoogleCast = require('../../src/shared/google-cast');

module.exports = async (ctx) => {
  let pass = 0;
  let fail = 0;
  const check = (name, ok, detail = '') => {
    if (ok) pass++;
    else fail++;
    const more = typeof detail === 'string' ? detail : JSON.stringify(detail);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${more ? ` (${more})` : ''}`);
  };
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const consoleErrors = [];
  const listen = (wc) =>
    wc.on('console-message', (e) => {
      if (e.level === 'error' || e.level >= 3) consoleErrors.push(`${e.message} (${e.sourceId}:${e.lineNumber})`);
    });
  const wc = ctx.win.webContents;
  listen(wc);
  const PORT = 8959;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const until = async (fn, ms = 6000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(40);
    }
    return false;
  };
  const waitFor = (js, ms) => until(() => ctx.run(js), ms);
  const shot = (name, win) => ctx.capture(path.join(out, `gcast-${name}.png`), win);

  // ---------- der Hauptprozess, wie ihn die Oberflaeche sieht ----------
  const sent = []; // alle Befehle der Oberflaeche, { ...cmd, at }
  const answers = {}; // Antwort je Befehl (Funktion), sonst null
  const take = async (cmd) => {
    sent.push({ ...cmd, at: Date.now() });
    return (await answers[cmd.type]?.(cmd)) ?? null;
  };
  const replace = (channel, fn) => {
    ipcMain.removeHandler(channel);
    ipcMain.handle(channel, async (_e, ...args) => ({ ok: true, data: await fn(...args) }));
  };
  const OFF = { phase: 'off', device: null, waiting: false, mine: true, session: null, canSeek: true, hasNext: false, tracks: null, volume: null, searching: false, noNetwork: false, devices: [], ask: null, error: null };
  let cast = { ...OFF };
  const push = (patch) => {
    cast = { ...cast, ...patch };
    wc.send('gcast:state', cast);
    ctx.player.setCast(cast);
  };
  replace('gcast:state', () => cast);
  replace('gcast:cmd', take);
  ctx.player.removeAllListeners('cast');
  ctx.player.on('cast', take);
  /** Befehle seit dem letzten Aufruf (ohne die Suche, die an der Liste haengt). */
  const taken = (type) => {
    const list = sent.splice(0).map(({ at, ...cmd }) => cmd);
    return type ? list.filter((c) => c.type === type) : list.filter((c) => c.type !== 'search');
  };

  const click = async (sel, times = 1) => {
    const p = await ctx.run(`(() => { const r = document.querySelector(${JSON.stringify(sel)})?.getBoundingClientRect(); return r && { x: Math.round(r.left + r.width / 2), y: Math.round(r.top + r.height / 2) }; })()`);
    if (!p) return false;
    for (let i = 1; i <= times; i++) {
      wc.sendInputEvent({ type: 'mouseDown', ...p, button: 'left', clickCount: i });
      wc.sendInputEvent({ type: 'mouseUp', ...p, button: 'left', clickCount: i });
    }
    await ctx.wait(80);
    return true;
  };
  const key = async (keyCode) => {
    wc.sendInputEvent({ type: 'keyDown', keyCode });
    if (keyCode === 'Enter') wc.sendInputEvent({ type: 'char', keyCode: '\r' }); // erst das Zeichen loest bei einem Knopf den Klick aus
    wc.sendInputEvent({ type: 'keyUp', keyCode });
    await ctx.wait(60);
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    if (ready) await waitFor(ready, 9000);
    await ctx.wait(400);
  };
  const HOME = `!!document.querySelector('.home .rows .row')`;

  ctx.win.setContentSize(1280, 820);
  await ctx.wait(300);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(HOME, 12000);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  await ctx.wait(1200);
  const movies = [...items.values()].filter((i) => i.Type === 'Movie' && i.MediaSources?.length);
  const [movie, other] = movies;
  const episode = [...items.values()].find((i) => i.Type === 'Episode');
  const LONG = 'Fernseher im großen Wohnzimmer neben dem Bücherregal (Erdgeschoss)';
  const TV = { id: 'tv1', name: 'Wohnzimmer', model: 'Chromecast mit Google TV', app: null };
  const KITCHEN = { id: 'tv2', name: 'Küche', model: 'Google TV Streamer', app: 'Netflix' };
  const BIG = { id: 'tv3', name: LONG, model: 'Bravia 4K', app: null };
  const T = 1e7;
  const session = (item, patch = {}) => ({
    id: 'gcast', userId: USER.Id, deviceId: 'gcast', deviceName: cast.device?.name ?? TV.name, client: 'Chromecast', supportsRemoteControl: true,
    nowPlaying: { id: item.Id, type: item.Type, name: item.Name, seriesName: item.SeriesName ?? null, season: item.ParentIndexNumber ?? null, episode: item.IndexNumber ?? null, runTimeTicks: 7200 * T, art: item },
    positionTicks: 1800 * T, isPaused: false, lastActivity: Date.now(), ...patch
  });
  const TRACKS = { audio: [{ index: 1, label: 'Deutsch · Dolby Digital 5.1' }, { index: 2, label: 'Englisch · AAC Stereo' }], subtitles: [{ index: 3, label: 'Deutsch' }, { index: 4, label: 'Englisch' }], audioIndex: 1, subtitleIndex: -1, busy: false };
  const VOLUME = { level: 0.4, muted: false, fixed: false, step: 0.02 };

  // ================= Zeichen in der Kopfleiste =================
  const bar = () => ctx.run(`(() => { const b = document.querySelector('.gcast-btn'); const n = document.querySelector('.navpill .nav').getBoundingClientRect(); return { next: b?.nextElementSibling?.className, before: b?.previousElementSibling?.className ?? null, name: b?.getAttribute('aria-label'), icon: b?.dataset.icon, waves: b?.classList.contains('gcast-waves'), ring: b?.classList.contains('hint'), nav: (n.left + n.right - innerWidth) / 2 }; })()`);
  const b0 = await bar();
  check('Zeichen in der Kopfleiste, direkt links vom Profil, benannt; keine Kapsel', b0.next === 'tool who' && b0.icon === 'gcast' && b0.name === 'Auf ein Gerät übertragen' && !b0.waves && !(await ctx.run(`!!document.querySelector('.gcast')`)), b0);
  check('...ohne Vorgabe der Startanimation (Szenarien) keine Einfuehrung', !b0.ring);
  await shot('zeichen');

  // ================= Liste der Geraete =================
  taken();
  const panel = () => ctx.run(`(() => { const p = document.querySelector('.gcast-panel:not(.closing)'); if (!p) return null; const seen = (s) => { const e = p.querySelector(s); return e && e.offsetParent ? e.textContent : null; }; const r = p.getBoundingClientRect(); return { title: seen('h2'), what: seen('.gcast-what'), volume: !!p.querySelector('.gcast-volume')?.offsetParent, empty: seen('.gcast-empty p'), again: !!p.querySelector('.gcast-empty .btn')?.offsetParent, foot: seen('.gcast-foot .btn'), spoken: p.querySelector('[role=status]').textContent, w: Math.round(r.width), h: Math.round(r.height), out: r.right > innerWidth || r.bottom > innerHeight, rows: [...p.querySelectorAll('.gcast-row')].map((x) => ({ name: x.querySelector('.lbl').textContent, sub: x.querySelector('.sub').textContent, busy: !!x.querySelector('.spinner'), top: Math.round(x.getBoundingClientRect().top), cut: x.querySelector('.lbl').scrollWidth > x.querySelector('.lbl').clientWidth, tip: x.title })) }; })()`);
  answers.search = (cmd) => push({ searching: cmd.on });
  await click('.gcast-btn');
  await ctx.wait(350);
  let p = await panel();
  check('Klick oeffnet die Liste und beginnt zu suchen: "Geräte werden gesucht …"', p?.title === 'Übertragen auf' && p.empty === 'Geräte werden gesucht …' && !p.again && taken('search').at(-1)?.on === true, p);
  const h0 = p?.h;
  await shot('liste-sucht');
  await ctx.wait(5100);
  p = await panel();
  check('...nach 5 s ohne Fund steht da, woran es liegen kann, mit "Erneut suchen"; das Panel bleibt gleich hoch', /^Kein Gerät gefunden.*selben Netzwerk/.test(p?.empty ?? '') && p.again && p.h === h0, { ...p, h0 });
  await shot('liste-leer');
  await ctx.run(`document.querySelector('.gcast-empty .btn').focus()`);
  await key('Enter');
  await ctx.wait(100);
  p = await panel();
  check('..."Erneut suchen" beginnt von vorn; der Knopf verschwindet, der Fokus bleibt im Panel', p?.empty === 'Geräte werden gesucht …' && taken('search').length === 1 && (await ctx.run(`document.activeElement.classList.contains('gcast-panel')`)), p);
  push({ noNetwork: true });
  await ctx.wait(60);
  check('Ohne Netzwerk sagt sie das sofort', /keinem Netzwerk verbunden/.test((await panel())?.empty ?? ''), await panel());
  push({ noNetwork: false, devices: [TV] });
  await ctx.wait(60);
  const one = await panel();
  push({ devices: [BIG, KITCHEN, TV] });
  await ctx.wait(60);
  p = await panel();
  check('Neue Geraete kommen unten dazu, keine Zeile rueckt; laeuft dort eine App, steht sie da', one?.rows.length === 1 && p.rows.length === 3 && p.rows[0].name === 'Wohnzimmer' && p.rows[0].top === one.rows[0].top && p.rows.some((r) => r.sub === 'Netflix läuft'), p.rows);
  const cut = p.rows.find((r) => r.name === LONG);
  check('...ein langer Name kuerzt, ganz steht er im Tooltip', cut?.cut && cut.tip.startsWith(LONG), cut);
  await shot('liste-geraete');
  // Doppelklick: verbindet einmal; die Zeile zeigt es an ihrem Platz
  answers.connect = (cmd) => push({ phase: 'connecting', device: { id: cmd.id, name: cast.devices.find((d) => d.id === cmd.id).name } });
  await click('.gcast-row', 2);
  await ctx.wait(100);
  p = await panel();
  check('Doppelklick auf ein Geraet verbindet einmal; seine Zeile zeigt es an ihrem Platz, darunter "Abbrechen"', taken('connect').length === 1 && p.rows[0].busy && p.rows[0].sub === 'Wird verbunden …' && p.rows[0].top === one.rows[0].top && p.foot === 'Abbrechen', p);
  let b = await bar();
  check('...die Wellen des Zeichens laufen', b.waves && b.icon === 'gcast' && b.name === 'Verbindung mit Wohnzimmer wird aufgebaut' && (await ctx.run(`getComputedStyle(document.querySelector('.gcast-btn .wave')).animationName`)) === 'gcast-wave', b);
  await shot('liste-verbindet');
  push({ waiting: true });
  await ctx.wait(60);
  p = await panel();
  check('Wartet der Fernseher auf Zustimmung, steht das da und wird angesagt', p.rows[0].sub === 'Bestätige die Verbindung auf dem Fernseher.' && p.spoken === p.rows[0].sub, p);
  await click('.gcast-foot .btn');
  check('"Abbrechen" schickt cancel', JSON.stringify(taken()) === '[{"type":"cancel"}]');
  push({ phase: 'ready', waiting: false, volume: VOLUME });
  await ctx.wait(80);
  p = await panel();
  b = await bar();
  check('Verbunden: Name des Geraets, "Bereit", Lautstaerke, "Übertragung beenden", darunter die anderen', p.title === 'Wohnzimmer' && /^Bereit/.test(p.what) && p.volume && p.foot === 'Übertragung beenden' && p.rows.length === 2 && !p.out, p);
  check('...das Zeichen ist gefuellt und ruhig', b.icon === 'gcast-on' && !b.waves && b.name === 'Überträgt auf Wohnzimmer', b);
  await shot('liste-verbunden');
  taken();
  await key('Escape');
  await ctx.wait(200);
  check('Escape schliesst die Liste, die Suche endet, der Fokus ist wieder am Zeichen', (await panel()) === null && taken('search').at(-1)?.on === false && (await ctx.run(`document.activeElement.classList.contains('gcast-btn')`)));
  await key('Enter');
  await ctx.wait(300);
  check('Mit der Tastatur geoeffnet steht der Fokus auf der ersten Zeile, die Pfeile gehen weiter', await ctx.run(`document.activeElement.textContent.startsWith(${JSON.stringify(p.rows[0].name)})`));
  await key('Down');
  check('...zur naechsten', await ctx.run(`document.activeElement.textContent.startsWith(${JSON.stringify(p.rows[1].name)})`));
  push({ devices: [TV] });
  await ctx.wait(80);
  check('...verschwindet die Zeile mit dem Fokus, bleibt er im Panel', await ctx.run(`!!document.activeElement.closest('.gcast-panel')`));
  await key('Escape');
  await ctx.wait(200);

  // ================= Abspielen, waehrend ein Geraet verbunden ist =================
  const plays = [];
  replace('player:play', async (req) => {
    plays.push({ req, curtain: await ctx.run(`document.documentElement.classList.contains('is-starting')`) });
    await ctx.wait(500);
    return true;
  });
  await go(`#/item/${movie.Id}`, `!!document.querySelector('.detail-play')`);
  check('Detailseite waehrend einer Uebertragung: kein Schild zur Wiedergabeart (es gilt fuer dieses Geraet)', !(await ctx.run(`!!document.querySelector('.detail-tags .tag[data-kind^="direct"], .detail-tags .tag[data-kind="transcode"]')`)));
  const infoRows = () => ctx.run(`document.querySelector('.detail-information').textContent`);
  check('...auch die Informationen nennen dann keine', !/Direktwiedergabe|Wird ermittelt/.test(await infoRows()));
  await ctx.run(`document.querySelector('.detail-play').focus()`);
  await click('.detail-play', 2);
  await until(() => plays.length);
  check('"Abspielen" geht ohne Vorhang hinaus, bei Doppelklick einmal', plays.length === 1 && !plays[0].curtain && plays[0].req.itemId === movie.Id && !plays[0].req.here, plays);
  const second = ctx.run(`import('./js/actions.js').then((m) => m.playItem({ itemId: '${other.Id}' }))`);
  await until(() => plays.length === 2, 400);
  check('...ein anderer Titel zaehlt auch, waehrend der erste noch ermittelt wird', plays[1]?.req.itemId === other.Id, plays);
  await second;
  push({ phase: 'loading', session: { ...session(movie, { positionTicks: 0 }), nowPlaying: null } });
  await ctx.wait(450);
  const card = () => ctx.run(`(() => { const e = document.querySelector('.gcast'); if (!e || e.hidden || !e.classList.contains('in')) return null; const g = (s) => { const x = e.querySelector(s); return x && getComputedStyle(x).visibility !== 'hidden' && x.offsetParent ? x : null; }; const r = e.getBoundingClientRect(); return { open: e.classList.contains('open'), head: g('.handoff-title').textContent, detail: g('.handoff-detail').textContent, title: g('.handoff-row-title')?.textContent, loads: !!g('.gcast-loading.on'), at: g('.gcast-time .handoff-row-time')?.textContent, total: g('.gcast-time .handoff-row-time:last-child')?.textContent, toggle: e.querySelector('.gcast-toggle').getAttribute('aria-label'), wait: !!e.querySelector('.gcast-toggle .spinner'), idle: e.querySelector('.gcast-toggle').getAttribute('aria-disabled'), tracks: !!g('.gcast-keys > .gcast-key:first-child'), next: !!g('.gcast-keys > .gcast-key:last-child'), volume: g('.gcast-volume') ? +g('.gcast-volume input').value : null, note: g('.gcast-note')?.textContent ?? null, buttons: [...e.querySelectorAll('.gcast-actions .btn')].filter((x) => x.offsetParent).map((x) => x.textContent), w: Math.round(r.width), bottom: Math.round(innerHeight - r.bottom), wide: e.querySelector('.handoff-card-inner').scrollWidth > e.clientWidth || e.querySelector('.handoff-btn').scrollWidth > e.clientWidth, handoff: getComputedStyle(document.documentElement).getPropertyValue('--handoff-h') }; })()`);
  let c = await card();
  check('Hat der Server den Titel noch nicht genannt, steht schon die Kapsel da: "Wird auf … geladen …", noch zu', c && !c.open && c.head === 'Wird auf Wohnzimmer geladen …' && c.detail.trim() === '', c);
  const tall = await ctx.run(`document.querySelector('.gcast .handoff-btn').offsetHeight`);
  push({ session: session(movie, { positionTicks: 0 }) });
  await ctx.wait(450);
  c = await card();
  check('...mit dem Titel aendert sie ihre Hoehe nicht', tall === (await ctx.run(`document.querySelector('.gcast .handoff-btn').offsetHeight`)), { tall });
  check('Beginnt sie, klappt die Karte einmal von selbst auf: Bild mit Kreisel, "Wird auf … geladen", noch keine Bedienung', c?.open && c.loads && c.head === 'Wird auf Wohnzimmer geladen …' && c.title === movie.Name && c.wait && c.idle === 'true', c);
  check('...ohne der Seite den Fokus zu nehmen', await ctx.run(`document.activeElement.matches('.detail-play')`));
  await shot('karte-laedt');
  push({ phase: 'playing', session: session(movie), tracks: TRACKS, volume: VOLUME });
  await ctx.wait(400);
  c = await card();
  check('Laeuft sie: "Läuft auf …", Stelle und Laenge, Spuren, Lautstaerke; ohne naechste Folge kein Knopf dafuer', c.head === 'Läuft auf Wohnzimmer' && /^30:0/.test(c.at) && c.total === '2:00:00' && !c.loads && c.tracks && !c.next && c.volume === 40 && c.buttons.join() === 'Hier fortsetzen,Übertragung beenden' && !c.wide, c);
  await shot('karte');
  taken();

  // ================= Bedienung der Karte =================
  answers.pause = async (cmd) => {
    push({ phase: cmd.value ? 'paused' : 'playing', session: session(movie, { isPaused: cmd.value }) });
    await ctx.wait(300); // der Fernseher bestaetigt erst danach
  };
  await click('.gcast-toggle', 2);
  await ctx.wait(400);
  c = await card();
  check('Doppelklick auf Pause schickt sie einmal, auch wenn der Zustand schon gewechselt hat; danach "Pausiert auf …"', taken('pause').length === 1 && c.head === 'Pausiert auf Wohnzimmer' && c.toggle === 'Auf „Wohnzimmer“ abspielen', c);
  await click('.gcast-main .gcast-key:first-child', 2);
  await click('.gcast-main .gcast-key:last-child');
  check('Sprung zurueck zweimal, vor einmal, um die eingestellte Weite', JSON.stringify(taken()) === '[{"type":"skip","by":-10},{"type":"skip","by":-10},{"type":"skip","by":10}]');

  // Zeitleiste: gehalten stoert keine Meldung, hinaus geht ein Wert
  const box = (sel) => ctx.run(`(() => { const r = document.querySelector(${JSON.stringify(sel)}).getBoundingClientRect(); return { x: r.left, y: Math.round(r.top + r.height / 2), w: r.width }; })()`);
  const value = (sel) => ctx.run(`+document.querySelector(${JSON.stringify(sel)}).value`);
  const LINE = '.gcast-time input';
  const LOUD = '.gcast-volume input';
  let r = await box(LINE);
  const at = (share) => ({ x: Math.round(r.x + r.w * share), y: r.y });
  wc.sendInputEvent({ type: 'mouseDown', ...at(0.25), button: 'left', clickCount: 1 });
  for (const s of [0.4, 0.55, 0.7]) {
    wc.sendInputEvent({ type: 'mouseMove', ...at(s), modifiers: ['leftButtonDown'] });
    await ctx.wait(30);
  }
  push({ session: session(movie, { positionTicks: 1850 * T, isPaused: true }) });
  await ctx.wait(1300); // auch der eigene Takt darf den Griff nicht zurueckholen
  const heldAt = await value(LINE);
  const said = (await card()).at;
  check('Zeitleiste gehalten: eine Meldung holt den Griff nicht zurueck, noch geht nichts hinaus, die Zeit darunter geht mit', heldAt > 4800 && heldAt < 5300 && !taken().length && /^1:2/.test(said), { heldAt, said });
  answers.seek = (cmd) => push({ session: session(movie, { positionTicks: cmd.to * T, isPaused: true }) });
  wc.sendInputEvent({ type: 'mouseUp', ...at(0.7), button: 'left', clickCount: 1 });
  await ctx.wait(300);
  let cmds = taken();
  check('...losgelassen geht genau dieser Wert hinaus und bleibt stehen', cmds.length === 1 && cmds[0].type === 'seek' && Math.abs(cmds[0].to - heldAt) <= 1 && Math.abs((await value(LINE)) - heldAt) <= 1, cmds);
  await ctx.run(`document.querySelector('${LINE}').focus()`);
  for (let i = 0; i < 3; i++) await key('Left');
  await ctx.wait(500);
  cmds = taken();
  check('Pfeiltasten auf der Zeitleiste springen um die Weite; dreimal kurz hintereinander ist ein Befehl', cmds.length === 1 && Math.abs(cmds[0].to - (heldAt - 30)) <= 1, cmds);

  // Lautstaerke: geht schon waehrend des Ziehens hinaus, gedrosselt, zuletzt der letzte Wert
  answers.volume = (cmd) => void setTimeout(() => push({ volume: { ...VOLUME, level: cmd.level } }), 120); // das Geraet meldet den neuen Wert erst nach der Antwort
  r = await box(LOUD);
  wc.sendInputEvent({ type: 'mouseDown', ...at(0.4), button: 'left', clickCount: 1 });
  for (let i = 0; i < 20; i++) {
    wc.sendInputEvent({ type: 'mouseMove', ...at(0.4 + i * 0.02), modifiers: ['leftButtonDown'] });
    await ctx.wait(20);
    if (i === 10) push({ volume: { ...VOLUME, level: 0.1 } });
  }
  wc.sendInputEvent({ type: 'mouseUp', ...at(0.78), button: 'left', clickCount: 1 });
  const loud = await value(LOUD);
  const after = [];
  for (let i = 0; i < 14; i++) {
    await ctx.wait(40);
    after.push(await value(LOUD));
  }
  cmds = taken('volume');
  check('Lautstaerke: waehrend des Ziehens gedrosselt, zuletzt der letzte Wert; weder eine Meldung dazwischen noch eine spaete danach holt den Regler zurueck', cmds.length >= 2 && cmds.length <= 8 && Math.round(cmds.at(-1).level * 100) === loud && loud > 70 && after.every((v) => v === loud), { n: cmds.length, last: cmds.at(-1), loud, after });
  await ctx.run(`document.querySelector('${LOUD}').focus()`);
  await key('Left');
  await ctx.wait(600);
  check('...eine Pfeiltaste geht um den Schritt des Geraets', Math.round(taken('volume').at(-1)?.level * 100) === loud - 2 && (await value(LOUD)) === loud - 2);
  push({ volume: { ...VOLUME, muted: true } });
  await ctx.wait(60);
  await click('.gcast-volume .gcast-key');
  check('Stumm: der Regler steht auf 0, der Knopf hebt es auf', (await value(LOUD)) === 0 && JSON.stringify(taken()) === '[{"type":"mute","value":false}]');
  push({ volume: { ...VOLUME, fixed: true } });
  await ctx.wait(60);
  c = await card();
  check('Laesst sich die Lautstaerke nicht stellen, steht statt des Reglers der Hinweis auf die Fernbedienung', c.note === 'Lautstärke mit der Fernbedienung regeln' && c.volume === null, c);
  push({ volume: VOLUME });

  // Ton und Untertitel
  await click('.gcast-keys > .gcast-key:first-child');
  await ctx.wait(250);
  const menu = await ctx.run(`[...document.querySelectorAll('.menu:not(.panel) > *')].map((x) => (x.classList.contains('menu-head') ? '# ' : x.classList.contains('selected') ? '* ' : '') + x.textContent)`);
  check('"Ton & Untertitel": beide Gruppen in einem Menue, das Gewaehlte markiert', menu.join('|') === '# Ton|* Deutsch · Dolby Digital 5.1|Englisch · AAC Stereo|# Untertitel|* Aus|Deutsch|Englisch', menu);
  await shot('spuren');
  await ctx.run(`[...document.querySelectorAll('.menu:not(.panel) .menu-item')].at(-1).click()`);
  check('...eine Wahl geht hinaus, die Karte bleibt offen', JSON.stringify(taken()) === '[{"type":"subtitles","index":4}]' && (await card()).open);
  push({ tracks: { ...TRACKS, busy: true } });
  await ctx.wait(60);
  await click('.gcast-keys > .gcast-key:first-child');
  check('...laeuft der Wechsel noch, geht das Menue nicht noch einmal auf', !(await ctx.run(`!!document.querySelector('.menu:not(.closing)')`)));
  push({ tracks: TRACKS });
  await click('.gcast-keys > .gcast-key:first-child');
  await ctx.wait(250);
  const trackMenu = () => ctx.run(`!!document.querySelector('.menu:not(.panel):not(.closing)')`);
  const openedAgain = await trackMenu();

  // Folge: Zeilen, naechste Folge; lange Namen
  push({ phase: 'playing', device: { id: 'tv3', name: LONG }, hasNext: true, session: session(episode, { deviceName: LONG }) });
  await ctx.wait(400);
  check('Beginnt ein anderer Titel, geht das offene Menue zu: seine Spurnummern gelten dort nicht', openedAgain && !(await trackMenu()));
  c = await card();
  check('Folge: "Nächste Folge" ist da; ein langer Geraetename kuerzt, nichts laeuft aus der Karte', c.next && !c.wide && c.w === 460, c);
  await shot('karte-folge');
  await click('.gcast-keys > .gcast-key:last-child');
  check('..."Nächste Folge" schickt next', JSON.stringify(taken()) === '[{"type":"next"}]');
  await ctx.run(`document.querySelector('.gcast-keys > .gcast-key:last-child').focus()`);
  push({ phase: 'loading', hasNext: false, tracks: null });
  await ctx.wait(80);
  c = await card();
  check('...bis der Server die uebernaechste nennt, ist der Knopf weg; sein Fokus geht an die Pause', !c.next && !c.tracks && (await ctx.run(`document.activeElement.classList.contains('gcast-toggle')`)), c);
  push({ phase: 'playing', hasNext: true, tracks: TRACKS });

  // Zuklappen: Escape, Klick daneben; danach klappt sie in dieser Uebertragung nicht mehr von selbst auf
  await ctx.run(`document.querySelector('.gcast-toggle').focus()`);
  await key('Escape');
  await ctx.wait(400);
  c = await card();
  check('Escape klappt zu, der Fokus geht an die Kapsel', !c.open && (await ctx.run(`document.activeElement.classList.contains('handoff-btn')`)), c);
  await shot('kapsel');
  const quick = await ctx.run(`(() => { const q = document.querySelector('.gcast-quick').getBoundingClientRect(); const t = document.querySelector('.gcast .handoff-detail').getBoundingClientRect(); const v = document.querySelector('.gcast .handoff-chevron').getBoundingClientRect(); return { clear: t.right <= q.left && q.right <= v.left, hit: document.elementFromPoint(q.left + q.width / 2, q.top + q.height / 2)?.closest('button')?.className }; })()`);
  check('Zu steht die Pause neben dem Pfeil, ohne Text zu verdecken', quick.clear && /gcast-quick/.test(quick.hit), quick);
  answers.pause = null;
  await click('.gcast-quick');
  check('...und schickt pause, ohne aufzuklappen', JSON.stringify(taken()) === '[{"type":"pause","value":true}]' && !(await card()).open);
  push({ phase: 'loading', session: session(episode, { deviceName: LONG, positionTicks: 0 }) });
  await ctx.wait(400);
  check('Der naechste Titel derselben Uebertragung laesst sie zu', !(await card()).open);
  push({ phase: 'playing', device: { id: 'tv1', name: TV.name } });
  push({ session: session(movie) });

  // Wechsel zu einem anderen Geraet: bis es bereit ist, spielt das bisherige weiter
  push({ phase: 'connecting', device: { id: KITCHEN.id, name: KITCHEN.name }, session: session(movie, { deviceName: TV.name }) });
  await ctx.wait(100);
  c = await card();
  b = await bar();
  check('Wechsel des Geraets: die Kapsel bleibt stehen und nennt das neue, Befehle ruhen, die Verbindung gilt weiter (kein Trailer)', c?.head === 'Verbindung mit Küche …' && c.detail === movie.Name && c.idle === 'true' && b.waves && b.icon === 'gcast-on' && (await ctx.run(`document.documentElement.classList.contains('casting')`)), { c, b });
  push({ devices: [TV, KITCHEN], phase: 'playing', device: { id: TV.id, name: TV.name }, session: session(movie) });
  await click('.gcast-btn');
  await ctx.wait(300);
  const rowTops = async () => (await panel())?.rows.map((x) => `${x.name}@${x.top}`).join();
  const tops = await rowTops();
  const kept = [];
  for (const phase of ['loading', 'lost', 'buffering']) {
    push({ phase });
    await ctx.wait(60);
    kept.push(await rowTops());
  }
  push({ phase: 'loading' });
  await ctx.wait(60);
  taken();
  await click('.gcast-panel .gcast-row');
  check('Geraeteliste: "Dieser PC" bleibt stehen, waehrend es laedt oder die Verbindung weg ist, und tut dann nichts; keine Zeile rueckt unter die Maus', /^Dieser PC/.test(tops) && kept.every((x) => x === tops) && !taken().length && (await panel()) !== null, { tops, kept });
  push({ phase: 'playing' });
  await click('.gcast-panel .gcast-row:nth-child(2)');
  push({ phase: 'connecting', device: { id: KITCHEN.id, name: KITCHEN.name }, session: session(movie, { deviceName: TV.name }) });
  await ctx.wait(60);
  const moved = await rowTops();
  p = await panel();
  check('...ein anderes Geraet gewaehlt: oben steht weiter das bisherige, und die Zeilen bleiben, wo sie sind', JSON.stringify(taken()) === `[{"type":"connect","id":"${KITCHEN.id}"}]` && p.title === TV.name && p.what === movie.Name && moved.startsWith(tops) && p.rows[1].busy && p.foot === 'Abbrechen', { p, tops });
  await key('Escape');
  await ctx.wait(200);
  push({ devices: [TV], phase: 'playing', device: { id: TV.id, name: TV.name }, session: session(movie) });

  // Verbindung weg
  push({ phase: 'lost' });
  await click('.gcast .handoff-btn');
  await ctx.wait(400);
  c = await card();
  b = await bar();
  check('Verbindung weg: das steht in der Kapsel, die Wellen laufen, Befehle ruhen, statt "Übertragung beenden" geht nur "Trennen"', c.head === 'Keine Verbindung zu Wohnzimmer' && c.detail === 'Neuer Versuch …' && c.idle === 'true' && c.buttons.join() === 'Hier fortsetzen,Trennen' && b.waves && b.icon === 'gcast-on', { c, b });
  await shot('karte-verloren');
  taken();
  await click('.gcast-toggle');
  await click('.gcast-main .gcast-key:first-child');
  await click('.gcast-actions .btn.primary');
  check('...Pause, Sprung und "Hier fortsetzen" schicken nichts', !taken().length);
  await click('.gcast-actions .btn:last-child');
  check('..."Trennen" schon', JSON.stringify(taken()) === '[{"type":"disconnect"}]');

  // Fremde Uebertragung
  push({ phase: 'playing', mine: false, session: session(other) });
  await ctx.wait(100);
  c = await card();
  check('Hat ein anderer sie gestartet: nur "Trennen", kein "Hier fortsetzen"', c.buttons.join() === 'Trennen', c);
  await click('.gcast-actions .btn:last-child');
  check('...und schickt disconnect', JSON.stringify(taken()) === '[{"type":"disconnect"}]');
  push({ mine: true, session: session(movie) });

  // Hier fortsetzen
  plays.length = 0;
  answers.here = () => ({ itemId: movie.Id, startTicks: 1800 * T, here: true, exact: true });
  await click('.gcast-actions .btn.primary', 2);
  await until(() => plays.length);
  check('"Hier fortsetzen": der Hauptprozess nennt Titel und Stelle, gespielt wird hier (mit Vorhang), bei Doppelklick einmal', plays.length === 1 && plays[0].curtain && plays[0].req.here === true && plays[0].req.startTicks === 1800 * T && taken('here').length === 1, plays);
  await ctx.wait(700);
  answers.here = () => null;
  await ctx.run(`document.documentElement.classList.remove('is-starting')`);
  await ctx.wait(400);
  if (!(await card()).open) await click('.gcast .handoff-btn');
  await ctx.wait(350);
  await click('.gcast-actions .btn.primary');
  const capsule = () => ctx.run(`document.querySelector('.notice-cap.in .notice-cap-text')?.textContent ?? null`);
  check('...geht es nicht, sagt das ein kurzer Hinweis ueber der Karte', await waitFor(`document.querySelector('.notice-cap.in .notice-cap-text')?.textContent === 'Hier geht es gerade nicht weiter.'`, 3000), await capsule());
  await ctx.run(`document.querySelector('.notice-cap-btn')?.click()`);
  await ctx.run(`document.querySelector('.gcast .handoff-scrim, .handoff-scrim:not([hidden])')?.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true }))`);
  await ctx.wait(350);
  check('Klick daneben klappt zu', !(await card()).open);

  // ================= Auf jeder Seite; der Weg zurueck in der Liste; "Laeuft gerade" =================
  await go('#/settings/playback', `!!document.querySelector('.settings-panel')`);
  check('Die Kapsel steht auch in den Einstellungen', (await card())?.head === 'Läuft auf Wohnzimmer');
  await go('#/search', `!!document.querySelector('.search-input')`);
  check('...und in der Suche', (await card())?.head === 'Läuft auf Wohnzimmer');
  await click('.gcast-btn');
  await ctx.wait(300);
  p = await panel();
  check('Liste, waehrend etwas laeuft: der Titel, "Dieser PC" als Rueckweg, die anderen Geraete', p.what === movie.Name && p.rows[0]?.name === 'Dieser PC' && p.rows[0].sub === 'Hier fortsetzen', p);
  await shot('liste-laeuft');
  await key('Escape');
  await fetch(`${BASE}/__debug/session?device=Wohnzimmer&client=Chromecast&deviceId=${encodeURIComponent(JCGoogleCast.identity(TV.name).deviceId)}&item=${movie.Id}&at=1800`, { method: 'POST' });
  await go('#/home', HOME);
  await ctx.wait(1500);
  check('Die eigene Uebertragung meldet der Server als Sitzung: "Läuft gerade" zaehlt sie nicht, ihre Kapsel ist die einzige', !(await ctx.run(`!!document.querySelector('.now-playing')`)) && (await ctx.run(`document.querySelectorAll('.handoff.in').length`)) === 1);
  await fetch(`${BASE}/__debug/session?device=${encodeURIComponent('Tablet')}&item=${other.Id}&at=60`, { method: 'POST' });
  await waitFor(`!!document.querySelector('.now-playing')`, 9000);
  b = await bar();
  check('Laeuft auf einem anderen Geraet etwas: "Läuft gerade" steht links vom Zeichen, die Kapsel der Uebertragung behaelt den Platz, die Reiter ruecken nicht', b.before === 'tool now-playing' && Math.abs(b.nav - b0.nav) < 0.6 && (await ctx.run(`[...document.querySelectorAll('.handoff.in')].map((x) => x.classList.contains('gcast')).join()`)) === 'true', { b, vorher: b0.nav });
  await shot('startseite');
  push({ phase: 'off', device: null, session: null, tracks: null, volume: null });
  check('Ist sie zu Ende, kommt das Angebot des anderen Geraets an den Platz', await waitFor(`document.querySelectorAll('.handoff.in').length === 1 && !document.querySelector('.handoff.in').classList.contains('gcast')`, 4000));
  await fetch(`${BASE}/__debug/session?clear=1`, { method: 'POST' });
  await waitFor(`!document.documentElement.hasAttribute('data-handoff')`, 9000);

  // Antwortfeld einer Meldung weicht der Kapsel
  await ctx.run(`(() => { const e = document.createElement('div'); e.className = 'issue-reply'; e.id = 'probe'; document.querySelector('#view > .page').append(e); })()`);
  const free = await ctx.run(`getComputedStyle(document.getElementById('probe')).bottom`);
  push({ phase: 'playing', device: { id: TV.id, name: TV.name }, session: session(movie), volume: VOLUME, tracks: TRACKS });
  await ctx.wait(400);
  const made = await ctx.run(`getComputedStyle(document.getElementById('probe')).bottom`);
  await ctx.run(`document.getElementById('probe').remove()`);
  check('Das Antwortfeld einer Meldung steht dann ueber der Kapsel', free === '18px' && made === '96px', { free, made });

  // Rahmen neu gebaut (Strg+Umschalt+R), waehrend die Karte offen ist
  if (!(await card()).open) await click('.gcast .handoff-btn');
  await ctx.wait(350);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await ctx.wait(2500);
  await waitFor(HOME, 9000);
  push({ ...OFF });
  await ctx.wait(400);
  check('Wird der Rahmen bei offener Karte neu gebaut und endet die Uebertragung danach, bleibt unten kein Platz fuer sie frei', !(await ctx.run(`document.documentElement.hasAttribute('data-handoff') || !!document.querySelector('.handoff.in')`)));

  // Verbunden, ohne dass dort etwas laeuft: "Hier fortsetzen" eines anderen Geraets spielt hier
  push({ phase: 'ready', device: { id: TV.id, name: TV.name }, session: { ...session(movie), nowPlaying: null }, volume: VOLUME });
  await fetch(`${BASE}/__debug/session?device=${encodeURIComponent('Tablet')}&item=${other.Id}&at=60`, { method: 'POST' });
  await waitFor(`!!document.querySelector('.handoff.in:not(.gcast) .handoff-btn')`, 9000);
  await click('.handoff.in:not(.gcast) .handoff-btn');
  await ctx.wait(400);
  plays.length = 0;
  await click('.handoff.in:not(.gcast) .handoff-here');
  await until(() => plays.length, 6000);
  check('"Hier fortsetzen" eines anderen Geraets spielt hier, auch waehrend eine Verbindung zum Fernseher steht', plays[0]?.req.here === true && plays[0].req.itemId === other.Id && plays[0].curtain, plays);
  await ctx.wait(700);
  await ctx.run(`document.documentElement.classList.remove('is-starting')`);
  await fetch(`${BASE}/__debug/session?clear=1`, { method: 'POST' });
  await waitFor(`!document.documentElement.hasAttribute('data-handoff')`, 9000);
  push({ phase: 'playing', session: session(movie), tracks: TRACKS });

  // ================= Trailer =================
  movie.RemoteTrailers = [{ Url: 'https://www.youtube.com/watch?v=aqz-KE-bpKQ' }];
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: true, delaySec: 0 } }).then(() => document.dispatchEvent(new CustomEvent('reload-data', { detail: { quiet: true } })))`);
  await go(`#/item/${movie.Id}`, `!!document.querySelector('.detail-play')`);
  await ctx.wait(1500);
  check('Waehrend einer Uebertragung beginnt kein Trailer', !(await ctx.run(`!!document.querySelector('iframe')`)));
  push({ ...OFF });
  await ctx.wait(100);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false } })`);

  // Von Hand auf- und zugeklappt, bevor der Server den Titel nennt: dabei bleibt es
  push({ phase: 'loading', device: { id: TV.id, name: TV.name }, session: { ...session(movie, { positionTicks: 0 }), nowPlaying: null } });
  await ctx.wait(450);
  await click('.gcast .handoff-btn');
  await ctx.wait(350);
  const byHand = (await card())?.open;
  await click('.gcast .handoff-btn');
  await ctx.wait(350);
  push({ session: session(movie, { positionTicks: 0 }) });
  await ctx.wait(450);
  c = await card();
  check('Wer die Karte beim Laden selbst zuklappt, dem geht sie nicht von allein wieder auf', byHand && c && !c.open && c.detail === movie.Name, { byHand, c });
  push({ ...OFF });
  await ctx.wait(300);

  // ================= Rueckfragen und Fehler =================
  const dialog = () => ctx.run(`(() => { const d = document.querySelector('.mdl-scrim:not(.closing) .mdl'); return d && { title: d.querySelector('.mdl-title').textContent, text: d.querySelector('.mdl-body').textContent, buttons: [...d.querySelectorAll('.mdl-actions .btn')].map((x) => x.textContent), focus: d.contains(document.activeElement) ? document.activeElement.textContent : null }; })()`);
  taken();
  push({ phase: 'connecting', device: { id: 'tv1', name: TV.name }, ask: { seq: 1, kind: 'trust', device: TV.name } });
  await ctx.wait(400);
  let d = await dialog();
  check('Rueckfrage, wenn das Geraet sich nicht ausweisen kann: der Fokus liegt auf "Abbrechen"', d?.title === 'Gerät nicht bestätigt' && d.text.startsWith('Wohnzimmer konnte sich nicht') && d.buttons.join() === 'Abbrechen,Verbinden' && d.focus === 'Abbrechen', d);
  await shot('frage-vertrauen');
  push({ waiting: false });
  await ctx.wait(80);
  check('...dieselbe Frage oeffnet kein zweites Fenster', (await ctx.run(`document.querySelectorAll('.mdl-scrim').length`)) === 1);
  await click('.mdl-actions .btn:last-child', 2);
  await ctx.wait(250);
  check('..."Verbinden" antwortet einmal; die Frage kommt nicht wieder, solange sie noch im Zustand steht', JSON.stringify(taken()) === '[{"type":"answer","seq":1,"yes":true}]' && (await dialog()) === null);
  push({ ask: { seq: 2, kind: 'replace', device: { id: 'tv1', name: TV.name }, title: other.Name, next: movie.Name } });
  await ctx.wait(250);
  d = await dialog();
  check('Rueckfrage vor dem Ersetzen: beide Titel, der Fokus auf "Ersetzen"', d?.text === `Auf Wohnzimmer läuft „${other.Name}“. Stattdessen „${movie.Name}“ abspielen?` && d.focus === 'Ersetzen', d);
  await shot('frage-ersetzen');
  push({ ask: null });
  await ctx.wait(250);
  check('...erledigt sie sich, geht das Fenster ohne Antwort zu', (await dialog()) === null && !taken().length);
  push({ ask: { seq: 3, kind: 'plain', device: TV.name } });
  await ctx.wait(250);
  await key('Escape');
  await ctx.wait(200);
  check('Escape heisst Nein', JSON.stringify(taken()) === '[{"type":"answer","seq":3,"yes":false}]' && (await dialog()) === null);
  push({ phase: 'off', device: null, ask: null, error: { seq: 1, code: 'unreachable', device: TV.name } });
  check('Ein Fehler steht als kurzer Hinweis da', await waitFor(`document.querySelector('.notice-cap.in .notice-cap-text')?.textContent === 'Wohnzimmer antwortet nicht.'`, 2000), await capsule());
  await ctx.run(`document.querySelector('.notice-cap-btn').click()`);
  await ctx.wait(400);
  push({ searching: false });
  await ctx.wait(200);
  check('...einmal', (await capsule()) === null);
  push({ phase: 'ready', device: { id: 'tv1', name: TV.name }, error: { seq: 2, code: 'server', device: TV.name, title: movie.Name, missed: true } });
  await ctx.wait(250);
  d = await dialog();
  check('Erreicht der Fernseher den Server nicht: Fenster mit "Hier abspielen" und "Erneut versuchen"', d?.title === 'Übertragen nicht möglich' && d.text === 'Wohnzimmer erreicht deinen Jellyfin-Server nicht.' && d.buttons.join() === 'Abbrechen,Hier abspielen,Erneut versuchen', d);
  await shot('fehler-server');
  await click('.mdl-actions .btn:last-child');
  await ctx.wait(200);
  check('..."Erneut versuchen" schickt retry', JSON.stringify(taken()) === '[{"type":"retry"}]' && (await dialog()) === null);

  push({ phase: 'off', device: null, error: { seq: 21, code: 'unreachable', device: TV.name, title: null, missed: true } });
  await ctx.wait(250);
  d = await dialog();
  check('Wartete ein Titel auf das Geraet, das nicht antwortet: dasselbe Fenster statt des Hinweises', d?.text === 'Wohnzimmer antwortet nicht.' && d.buttons.length === 3 && (await capsule()) === null, d);
  push({ phase: 'ready', device: { id: TV.id, name: TV.name }, error: { seq: 3, code: 'load', device: TV.name, title: null, missed: true } });
  await ctx.wait(250);
  d = await dialog();
  check('Antwortet der eigene Server nicht, nennt das Fenster die richtige Ursache', d?.text === 'Der Titel ließ sich nicht von deinem Jellyfin-Server laden.', d);
  push({ phase: 'playing', session: session(movie), error: null });
  await ctx.wait(250);
  check('...laeuft der Titel doch noch an, geht das Fenster zu', (await dialog()) === null);
  push({ phase: 'ready', session: null, error: { seq: 4, code: 'server', device: TV.name, title: movie.Name, missed: true } });
  await ctx.wait(250);
  push({ phase: 'off', device: null, error: { seq: 5, code: 'taken', device: TV.name, title: null, missed: false } });
  await ctx.wait(400);
  const still = await dialog();
  const hint = await capsule();
  await shot('fehler-und-hinweis');
  await click('.mdl-actions .btn:last-child');
  await ctx.wait(200);
  check('...endet die Verbindung, bleibt es, auch wenn dazu noch ein Hinweis kommt: "Erneut versuchen" verbindet dann neu', still?.text === 'Wohnzimmer erreicht deinen Jellyfin-Server nicht.' && still.buttons.length === 3 && !!hint && JSON.stringify(taken()) === '[{"type":"retry"}]' && (await dialog()) === null, { still, hint });

  // ================= Bewegung reduzieren, englisch =================
  await ctx.reducedMotion(true);
  push({ phase: 'connecting', device: { id: TV.id, name: TV.name }, session: null, error: null });
  await ctx.wait(300);
  check('"Bewegung reduzieren": die Wellen blenden zusammen, nichts laeuft', (await ctx.run(`[...document.querySelectorAll('.gcast-btn .wave')].map((x) => getComputedStyle(x).animationDelay).join()`)) === '0s,0s,0s');
  await ctx.reducedMotion(false);
  await ctx.run(`window.jc.setSettings({ language: 'en' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  push({ phase: 'playing', session: session(movie), volume: VOLUME, tracks: TRACKS, hasNext: true });
  await waitFor(HOME, 9000);
  await ctx.wait(300);
  if (!(await card()).open) await click('.gcast .handoff-btn');
  await ctx.wait(400);
  c = await card();
  check('Englisch: dieselbe Karte, nichts laeuft heraus', c?.head === 'Playing on Wohnzimmer' && c.buttons.join() === 'Resume here,Stop casting' && !c.wide, c);
  await shot('karte-englisch');
  await ctx.run(`window.jc.setSettings({ language: 'de' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  push({ ...OFF });
  await ctx.wait(2500);

  // ================= Player =================
  ipcMain.removeHandler('player:play');
  ipcMain.handle('player:play', (_e, req) => ctx.player.play(req).then(() => ({ ok: true, data: true })));
  ctx.config.updateSettings({ player: { pauseScreen: false } });
  taken();
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', resume: false })`);
  await until(() => ctx.player.state.phase === 'playing', 12000);
  const overlay = ctx.player.overlay;
  listen(overlay.webContents);
  const inOverlay = (js) => ctx.player.overlay.webContents.executeJavaScript(js);
  await ctx.wait(500);
  const pb = await inOverlay(`(() => { const b = document.querySelector('.ibtn .wave')?.closest('button'); return { next: b?.nextElementSibling?.title, name: b?.title, icon: b?.dataset.icon }; })()`);
  check('Player: das Zeichen steht links von "Vollbild"', pb.next === 'Vollbild' && pb.name === 'Auf ein Gerät übertragen' && pb.icon === 'gcast', pb);
  await shot('player', overlay);
  const CAST = `document.querySelector('.ibtn .wave').closest('button')`;
  const pop = () => inOverlay(`(async () => { const p = document.querySelector('.pop.cast.open'); if (!p) return null; await Promise.allSettled(p.getAnimations().map((a) => a.finished)); const r = p.getBoundingClientRect(); return { h4: p.querySelector('h4').textContent, body: p.querySelector('.cast-body')?.textContent ?? null, top: Math.round(r.top), h: Math.round(r.height), out: r.right > innerWidth || r.top < 0, rows: [...p.querySelectorAll('.opt')].map((x) => ({ text: x.textContent, busy: !!x.querySelector('.cast-wait'), top: Math.round(x.getBoundingClientRect().top) })), buttons: [...p.querySelectorAll('.cast-foot button')].map((x) => x.textContent), over: [...p.querySelectorAll('.opt, .cast-body, .cast-foot button')].some((x) => { const b = x.getBoundingClientRect(); return b.left < r.left || b.right > r.right; }) }; })()`);
  await inOverlay(`${CAST}.click()`);
  await ctx.wait(400);
  let m = await pop();
  check('...oeffnet das Menue und sucht', m?.h4 === 'Übertragen auf' && m.body === 'Geräte werden gesucht …' && taken('search').at(-1)?.on === true, m);
  push({ devices: [TV] });
  await ctx.wait(250);
  const m1 = await pop();
  push({ devices: [TV, KITCHEN, BIG] });
  await ctx.wait(250);
  m = await pop();
  check('...neue Geraete kommen unten dazu, Menue und Zeilen bleiben stehen', m1?.rows.length === 1 && m.rows.length === 3 && m.rows[0].top === m1.rows[0].top && m.top === m1.top && !m.out && !m.over, { m1, m });
  await shot('player-menue', overlay);
  await inOverlay(`document.querySelector('.pop.cast .opt').click()`);
  await ctx.wait(200);
  m = await pop();
  check('...ein Geraet verbindet, die Zeile zeigt es, der Film laeuft weiter', JSON.stringify(taken()) === '[{"type":"connect","id":"tv1"}]' && m.rows[0].busy && m.buttons.join() === 'Abbrechen' && ctx.player.active && !ctx.player.state.paused, m);
  await shot('player-verbindet', overlay);
  await inOverlay(`${CAST}.click()`);
  await ctx.wait(300);
  check('...zu: die Suche endet, verbunden wird weiter', (await pop()) === null && taken().length === 0);
  push({ ask: { seq: 11, kind: 'plain', device: TV.name } });
  await ctx.wait(400);
  m = await pop();
  check('Eine Rueckfrage oeffnet das Menue selbst und passt hinein', m?.h4 === 'Keine sichere Verbindung' && m.buttons.join() === 'Abbrechen,Ohne Verschlüsselung übertragen' && !m.over && !m.out && m.h === m1.h, m);
  check('...das Hauptfenster fragt nicht auch noch', !(await ctx.run(`!!document.querySelector('.mdl-scrim')`)));
  await shot('player-frage', overlay);
  await inOverlay(`document.querySelector('.cast-foot button:last-child').click()`);
  await ctx.wait(150);
  check('...die Antwort geht einmal hinaus', JSON.stringify(taken()) === '[{"type":"answer","seq":11,"yes":true}]' && (await pop())?.h4 === 'Übertragen auf');
  await inOverlay(`${CAST}.click()`);
  push({ phase: 'off', device: null, ask: null, error: { seq: 12, code: 'refused', device: TV.name } });
  await ctx.wait(300);
  check('Scheitert die Verbindung, laeuft der Film weiter und eine kurze Meldung sagt es', (await inOverlay(`document.querySelector('.flash.show')?.textContent`)) === 'Wohnzimmer hat die Verbindung abgelehnt.' && ctx.player.active && (await capsule()) === null);
  await shot('player-fehler', overlay);
  await ctx.player.stop(false, 'Szenario');
  await until(() => !ctx.player.active, 6000);
  await ctx.wait(600);
  check('...und das Hauptfenster meldet ihn danach nicht noch einmal', (await capsule()) === null);

  // Die Rueckfrage laege unter dem Bildschirm "Naechste Folge": sie wartet, bis er weg ist, und gilt nicht als abgelehnt
  const first = [...items.values()].find((i) => i.Type === 'Episode' && i.SeriesName === 'Harbor Lights' && i.ParentIndexNumber === 1 && i.IndexNumber === 1);
  push({ ...OFF, devices: [TV] });
  await ctx.run(`window.jc.play({ itemId: '${first.Id}', resume: false })`);
  await until(() => ctx.player.state.phase === 'playing' && ctx.player.state.segments?.length, 12000);
  await ctx.wait(800);
  listen(ctx.player.overlay.webContents);
  push({ phase: 'connecting', device: { id: TV.id, name: TV.name }, ask: { seq: 13, kind: 'plain', device: TV.name } });
  await ctx.wait(400);
  const asked = (await pop())?.h4;
  taken();
  await inOverlay(`window.player.send({ type: 'seek', to: 5345 })`);
  const NEXT = `!document.querySelector('.upnext').hidden`;
  const cameUp = await until(() => inOverlay(NEXT), 5000);
  await ctx.wait(300);
  const under = await pop();
  const refused = taken('answer');
  await shot('player-frage-wartet', ctx.player.overlay);
  await inOverlay(`[...document.querySelectorAll('.upnext button')].at(-1).click()`);
  await until(async () => !(await inOverlay(NEXT)), 3000);
  await ctx.wait(500);
  m = await pop();
  check('Erscheint "Nächste Folge", wartet eine offene Rueckfrage und steht danach wieder da', asked === 'Keine sichere Verbindung' && cameUp && under === null && !refused.length && m?.h4 === asked && !taken('answer').length, { asked, cameUp, under, refused, m });
  await ctx.player.stop(false, 'Szenario');
  await until(() => !ctx.player.active, 6000);
  push({ ...OFF });
  await ctx.wait(500);

  // ================= Einfuehrung =================
  push({ ...OFF });
  ctx.splash(true);
  await ctx.run(`location.hash = '#/home'; localStorage.removeItem('jc:tip:googleCast')`);
  wc.reload(); // location.reload() laesst die App nicht zu
  await ctx.wait(1500);
  const tipShown = await waitFor(`!!document.querySelector('.gcast-tip')`, 15000);
  await ctx.wait(500);
  const tip = await ctx.run(`(() => { const e = document.querySelector('.gcast-tip'); if (!e) return null; const r = e.getBoundingClientRect(); const b = document.querySelector('.gcast-btn').getBoundingClientRect(); return { text: e.textContent, dx: Math.round((r.left + r.right) / 2 - (b.left + b.right) / 2), gap: Math.round(r.top - b.bottom), ring: document.querySelector('.gcast-btn').classList.contains('hint') }; })()`);
  check('Einfuehrung nach dem Start der Startseite, mittig unter dem hervorgehobenen Zeichen', tipShown && Math.abs(tip.dx) <= 1 && tip.gap > 6 && tip.gap < 30 && tip.ring && /Verstanden$/.test(tip.text), tip);
  await shot('einfuehrung');
  await click('.gcast-tip .btn');
  await ctx.wait(400);
  check('..."Verstanden" schliesst sie', !(await ctx.run(`!!document.querySelector('.gcast-tip, .gcast-btn.hint')`)));
  wc.reload();
  await ctx.wait(1500);
  await waitFor(HOME, 12000);
  await ctx.wait(4500);
  check('...beim naechsten Start kommt sie nicht wieder', !(await ctx.run(`!!document.querySelector('.gcast-tip')`)));
  ctx.splash(false);

  const own = consoleErrors.filter((e) => !/youtube|net::ERR|Failed to load resource/i.test(e));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', !own.length, own.slice(0, 3).join(' | '));
  console.log(`Ergebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  state.remote.length = 0;
  server.closeAllConnections?.();
  server.close();
  if (fail) process.exitCode = 1;
};
