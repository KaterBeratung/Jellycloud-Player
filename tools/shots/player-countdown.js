// Ueberspringen und "Naechste Folge" wie in der Apple-App (Plan P22, E10 "Wie Apple, ueberall"), mit dem mpv-Simulator (JC_DEV=1, JC_FAKE_MPV=1).
// Folgen des Testservers: Rueckblick 0-12 s, Intro 20-85 s, Abspann 5340-5400 s (bis ans Ende); der Simulator spielt 5400 s.
// Geprueft: ueber dem Bild nur "Intro ueberspringen" (Knopf zeigen: nur Klick; Automatisch: der Knopf fuellt sich nach Spielzeit, Pause haelt ihn an,
// einmal je Abschnitt), Rueckblick automatisch mit Meldung und ohne Knopf, Countdown "Naechste Folge" schon im Abspann (10 s, das Bild laeuft klein
// weiter: Raender von mpv und die Aussparung der Flaeche passen zusammen), Ausblenden (am Ende kommt er wieder, 5 s), Anhalten blendet ihn dort aus und haelt
// ihn am Ende auf (Apple 150.27: Leertaste, "Weiter", Sprung vor das Ende; Medientaste, Medienfenster und minimiertes Fenster prueft
// test/player-upnext.test.js), "Schliessen" am Ende schliesst den Player, ohne "Naechste Folge automatisch" schliesst er am Ende, Escape, reduzierte Bewegung.
// Nach dem Countdown steht der Bildschirm bis zum ersten Bild der neuen Folge: "Laedt" statt "Abspielen", alles an seinem Platz, nur "Schliessen" wirkt;
// scheitert das Laden, steht der Fehler da. Dafuer laedt der Simulator langsam (FAKE_LOAD_MS, FAKE_PICTURE_MS).
// Minimieren, Maximieren und Schliessen des Fensters stehen auch auf der Seite, im Abspann, am Ende und beim Laden, nur im Vollbild nicht (seit 1.2.143).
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
  const errors = [];
  const ev = (js) => player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(60);
    }
    return false;
  };
  const series = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'The Winter Archive');
  const eps = [...items.values()].filter((i) => i.Type === 'Episode' && i.SeriesId === series.Id);
  const [ep1, ep2] = eps;
  const q = (sel, prop) => ev(`(() => { const e = document.querySelector(${JSON.stringify(sel)}); return e ? ${prop} : null; })()`);
  const skipShown = () => q('.skip', '!e.hidden');
  const counting = (sel) => q(sel, `e.classList.contains('counting')`);
  const fill = async (sel) => {
    const t = await q(`${sel} .cd > i`, 'e.style.transform');
    const m = /scaleX\(([\d.]+)\)/.exec(t ?? '');
    return m ? +m[1] : null;
  };
  const flashText = () => ev(`(() => { const f = document.querySelector('.flash'); return f?.classList.contains('show') ? f.textContent : ''; })()`);
  const upnextShown = () => q('.upnext', '!e.hidden');
  const margins = async () => Promise.all(['left', 'right', 'top', 'bottom'].map((s) => player.mpv?.getProperty(`video-margin-ratio-${s}`).catch(() => null)));
  /** Im Abspann: liegt die Aussparung der Flaeche genau auf dem kleinen Bild von mpv? */
  const picture = async () => {
    const hole = await q('.upnext-hole', `({ hidden: e.hidden, x: e.offsetLeft, y: e.offsetTop, w: e.offsetWidth, h: e.offsetHeight })`);
    const m = await margins();
    const b = player.host.getContentBounds();
    const near = (v, share, all) => Math.abs(v - share * all) < 2;
    const small = m[0] > 0.02 && m[1] > 0.3;
    return { fits: small && !!hole && !hole.hidden && near(hole.x, m[0], b.width) && near(hole.w, 1 - m[0] - m[1], b.width) && near(hole.y, m[2], b.height) && near(hole.h, 1 - m[2] - m[3], b.height), text: JSON.stringify({ m: m.map((x) => x?.toFixed?.(3)), hole, b: [b.width, b.height] }) };
  };
  // Der Kopf auf der Seite "Naechste Folge". `rest`: wie kraeftig "Zurueck", Titel und Abdunklung zu sehen sind
  const REST = `(() => { const o = (sel, part) => +getComputedStyle(document.querySelector(sel), part).opacity; return o('.top') * Math.max(o('.top .round'), o('.titles'), o('.top', '::before')); })()`;
  /** Die Fensterknoepfe, die zu sehen und mit der Maus zu treffen sind (Name und Mitte), und ob sonst etwas vom Kopf durchscheint. */
  const head = () => ev(`(() => {
    const buttons = [...document.querySelectorAll('.wbtn')].map((b) => { const r = b.getBoundingClientRect(); return { name: b.title, x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2), hit: b.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)) }; });
    const o = (sel) => +getComputedStyle(document.querySelector(sel)).opacity;
    return { buttons: o('.top') * o('.winctl') > 0.99 ? buttons.filter((b) => b.hit) : [], rest: ${REST} };
  })()`);
  const three = (h, large = false) => h.rest === 0 && h.buttons.map((b) => b.name).join() === `Minimieren,${large ? 'Verkleinern' : 'Maximieren'},Fenster schließen`;
  const click = async ({ x, y }, clickCount = 1) => {
    for (const type of ['mouseMove', 'mouseDown', 'mouseUp']) player.overlay.webContents.sendInputEvent({ type, x, y, button: 'left', clickCount });
    await ctx.wait(60);
  };
  const play = async (startSec, item = ep1) => {
    await ctx.run(`window.jc.play({ itemId: '${item.Id}', startTicks: ${Math.round(startSec * 1e7)}, resume: false })`);
    const ok = await waitFor(() => player.state.phase === 'playing');
    if (ok) player.overlay.webContents.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`[${e.level}] ${e.message}`));
    await waitFor(() => player.cur?.segments?.length > 0);
    return ok;
  };
  const stop = async () => {
    if (player.overlay) await ev(`window.player.send({ type: 'close' })`);
    await waitFor(() => !player.mpv && !player.overlay);
    await ctx.wait(500);
  };
  const cfg = (p) => ctx.config.updateSettings({ player: p });

  const p0 = ctx.config.settings.player;
  check('Standard wie die Apple-App: Intro und Abspann "Knopf zeigen", Rueckblick und Vorschau aus, Wartezeit 5 s', p0.skipIntro === 'button' && p0.skipOutro === 'button' && p0.skipRecap === 'off' && p0.skipPreview === 'off' && p0.skipDelay === 5 && p0.autoplayNext === true, JSON.stringify([p0.skipIntro, p0.skipOutro, p0.skipRecap, p0.skipPreview, p0.skipDelay]));

  // ---------- 1) Intro, "Knopf zeigen": nur Klick ----------
  check('Wiedergabe von Folge 1 (im Intro, ab 25 s)', await play(25));
  check('"Intro ueberspringen" erscheint und fuellt sich nicht', (await waitFor(skipShown)) && (await counting('.skip')) === false && /Intro überspringen/.test(await q('.skip', 'e.textContent')));
  await ctx.capture(path.join(out, 'CD-01-intro-knopf.png'), player.overlay);
  await ctx.wait(1500);
  check('Ohne "Automatisch" springt nichts von selbst', player.state.position < 40 && (await skipShown()) === true, `${player.state.position?.toFixed(1)} s`);
  // Ein Menue liegt genau dort, wo der Knopf steht: solange es offen ist, tritt der Knopf zurueck (seit 1.2.128, vorher schien seine Schrift hindurch)
  const floating = () => q('.floaters', `getComputedStyle(e).visibility + ' ' + getComputedStyle(e).opacity`);
  await ev(`[...document.querySelectorAll('.bar button')].find((b) => /^Tempo/.test(b.title || b.getAttribute('aria-label') || '')).click()`);
  await ctx.wait(500);
  const behind = await floating();
  await ctx.capture(path.join(out, 'CD-01-menue.png'), player.overlay);
  await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  check('Ist ein Menue offen, tritt "Intro ueberspringen" zurueck; danach steht es wieder da', behind === 'hidden 0' && (await waitFor(async () => (await floating()) === 'visible 1', 2000)), `${behind} -> ${await floating()}`);
  await ev(`document.querySelector('.skip').click()`);
  check('Klick springt hinter das Intro, der Knopf verschwindet', (await waitFor(() => player.state.position >= 84, 2500)) && (await waitFor(async () => (await skipShown()) === false)), `${player.state.position?.toFixed(1)} s`);
  await stop();

  // ---------- 2) Intro "Automatisch" mit 3 s: Fuellung, Sprung, Meldung, einmal je Abschnitt ----------
  cfg({ skipIntro: 'auto', skipDelay: 3 });
  check('Wiedergabe mit Intro "Automatisch", 3 s', await play(25));
  const tStart = Date.now();
  check('Der Knopf fuellt sich (Klasse "counting")', await waitFor(async () => (await skipShown()) && (await counting('.skip'))));
  await ctx.wait(1200);
  const f3 = await fill('.skip');
  check('Nach rund 1,2 s ist gut ein Drittel gefuellt', f3 > 0.15 && f3 < 0.7, String(f3));
  await ctx.capture(path.join(out, 'CD-02-intro-fuellt-sich.png'), player.overlay);
  const skipped = await waitFor(() => player.state.position >= 84, 7000);
  const took = (Date.now() - tStart) / 1000;
  check('Nach Ablauf springt der Player von selbst hinter das Intro', skipped && took > 2.2 && took < 6.5, `${took.toFixed(1)} s, Position ${player.state.position?.toFixed(1)} s`);
  check('Kurze Meldung "Intro übersprungen"', await waitFor(async () => /Intro übersprungen/.test(await flashText()), 2000), await flashText());
  await ev(`window.player.send({ type: 'seek', to: 40 })`);
  check('Zurueck ins Intro gespult: Knopf da, aber ohne zweiten Timer', (await waitFor(skipShown)) && (await counting('.skip')) === false);
  await ctx.wait(3800);
  check('...und es wird nicht noch einmal automatisch uebersprungen', player.state.position < 60 && (await skipShown()) === true, `${player.state.position?.toFixed(1)} s`);
  await stop();

  // ---------- 3) Pause haelt die Fuellung an (Spielzeit) ----------
  check('Wiedergabe (Pause-Test)', await play(25));
  check('Knopf fuellt sich (Pause-Test)', await waitFor(async () => (await skipShown()) && (await counting('.skip'))));
  await ev(`window.player.send({ type: 'pause' })`);
  await ctx.wait(400);
  const fa = await fill('.skip');
  await ctx.wait(4000);
  const fb = await fill('.skip');
  check('In der Pause bleibt die Fuellung stehen und nichts springt', fb !== null && Math.abs(fb - fa) < 0.03 && player.state.position < 40 && (await skipShown()) === true, `${fa} -> ${fb}, ${player.state.position?.toFixed(1)} s`);
  await ev(`window.player.send({ type: 'pause' })`);
  check('Weiterspielen: die Fuellung laeuft weiter und springt', await waitFor(() => player.state.position >= 84, 6000), `${player.state.position?.toFixed(1)} s`);
  await stop();

  // ---------- 4) Rueckblick "Automatisch", "Sofort": Sprung mit Meldung, kein Knopf ----------
  cfg({ skipIntro: 'button', skipRecap: 'auto', skipDelay: 0 });
  check('Wiedergabe im Rueckblick (ab 2 s), Rueckblick "Automatisch", sofort', await play(2));
  check('Der Player springt hinter den Rueckblick', await waitFor(() => player.state.position >= 12, 4000), `${player.state.position?.toFixed(1)} s`);
  check('Meldung "Rückblick übersprungen", kein Knopf fuer den Rueckblick', (await waitFor(async () => /Rückblick übersprungen/.test(await flashText()), 2000)) && player.state.skip?.type !== 'Recap');
  await stop();
  cfg({ skipRecap: 'off', skipDelay: 5 });

  // ---------- 5) Abspann bis ans Ende: Countdown schon im Abspann (10 s), das Bild laeuft klein weiter, danach die naechste Folge ----------
  check('Wiedergabe kurz vor dem Abspann (ab 5339 s, mit dem Ruecksprung 5334 s)', await play(5339));
  check('Vor dem Abspann kein Countdown und kein Knopf "Abspann ueberspringen"', (await upnextShown()) === false && (await skipShown()) === false);
  // Bis dahin ist die Bedienung ausgeblendet; je Bild, was von ihrem Kopf zu sehen ist, waehrend die Seite einblendet
  await ev(`window.heads = []; (function look() { if (!document.querySelector('.upnext').hidden) window.heads.push({ ui: document.querySelector('#ui').classList.contains('ui-on'), rest: ${REST} }); if (window.heads.length < 40) requestAnimationFrame(look); })()`);
  check('Mit dem Abspann erscheint "Naechste Folge"', await waitFor(upnextShown, 10000));
  const inCredits = await q('.upnext', `e.classList.contains('in-credits')`);
  const mini = await picture();
  check('Im Abspann: das Bild laeuft klein weiter (Raender von mpv), die Aussparung der Flaeche liegt genau darauf', inCredits === true && mini.fits, mini.text);
  check('Bildschirm nennt die naechste Folge, "Abspielen" fuellt sich, "Ausblenden" statt "Schliessen"', /Episode 2/.test(await q('.upnext-title', 'e.textContent')) && /Abspielen/.test(await q('.upnext-play', 'e.textContent')) && /Ausblenden/.test(await q('.upnext-hide', 'e.textContent')));
  await ctx.wait(1500);
  const fu = await fill('.upnext-play');
  check('Nach rund 1,5 s von 10 s ist "Abspielen" etwas gefuellt', fu > 0.05 && fu < 0.4, String(fu));
  check('Bedienung und "Intro ueberspringen" sind waehrenddessen ausgeblendet', (await ev(`getComputedStyle(document.querySelector('.bar')).opacity`)) === '0');
  const heads = await ev('window.heads');
  const top = await head();
  check('Mit ihm kommen die drei Fensterknoepfe; Titel und "Zurueck" scheinen dabei nicht kurz auf', heads.length >= 40 && heads.every((x) => !x.ui && x.rest === 0) && three(top), JSON.stringify({ n: heads.length, ui: heads.filter((x) => x.ui).length, rest: Math.max(...heads.map((x) => x.rest)), top }));
  await ctx.capture(path.join(out, 'CD-03-naechste-folge-im-abspann.png'), player.overlay);
  const tNext = Date.now();
  const advanced = await waitFor(() => player.cur?.item?.Id === ep2.Id && player.state.phase === 'playing', 14000);
  check('Nach 10 s startet die naechste Folge, vor dem Ende der alten', advanced && (Date.now() - tNext) / 1000 < 11, `${((Date.now() - tNext) / 1000).toFixed(1)} s, ${player.cur?.item?.Name}`);
  check('...das Bild ist wieder ganz (Raender 0), und mit dem ersten geht der Bildschirm', (await waitFor(async () => (await margins()).every((x) => x === 0))) && (await waitFor(async () => (await upnextShown()) === false, 1000)), JSON.stringify(await margins()));
  await stop();

  // ---------- 6) "Ausblenden": der Abspann laeuft weiter, am Ende kommt der Countdown wieder (5 s, "Schliessen") ----------
  check('Wiedergabe kurz vor dem Abspann (ab 5344 s, mit dem Ruecksprung 5339 s)', await play(5344));
  check('Countdown im Abspann', await waitFor(upnextShown, 6000));
  await ctx.wait(400);
  await click((await head()).buttons[1]);
  const grown = await waitFor(() => player.host.isMaximized(), 3000);
  await ctx.wait(400);
  const [wide, wideHead] = [await picture(), await head()];
  check('"Maximieren" wirkt dort: das kleine Bild passt weiter in seine Aussparung, der Knopf heisst jetzt "Verkleinern", und "Abspielen" behaelt den Fokus', grown && wide.fits && three(wideHead, true) && (await ev(`document.activeElement.matches('.upnext-play')`)), JSON.stringify([wide.text, wideHead]));
  await ctx.capture(path.join(out, 'CD-11-maximiert.png'), player.overlay);
  await click(wideHead.buttons[1]);
  const shrunk = await waitFor(() => !player.host.isMaximized(), 3000);
  await ctx.wait(400);
  const back = await picture();
  check('...und "Verkleinern" ebenso', shrunk && back.fits && three(await head()) && (await upnextShown()), back.text);
  await click((await head()).buttons[0]);
  const laid = await waitFor(() => player.host.isMinimized() && player.state.paused && player.state.upnext?.ends === null, 3000);
  await ctx.wait(800);
  player.host.restore();
  const afresh = await waitFor(() => player.state.upnext?.ends > Date.now() + 9000, 2000);
  await ctx.wait(600);
  const still = await picture();
  check('"Minimieren" legt das Fenster weg, und die Seite wartet: danach zaehlt sie von vorn, das kleine Bild laeuft weiter', laid && afresh && still.fits && !player.state.paused && three(await head()) && (await upnextShown()), JSON.stringify([laid, afresh, player.state.paused, still.text]));
  // Aus dem Vollbild (Win+D): das Fenster kommt als Vollbild zurueck
  player.host.setFullScreen(true);
  await waitFor(() => player.state.fullscreen, 3000);
  await ctx.wait(400);
  player.host.minimize();
  const away = await waitFor(() => player.state.paused && player.state.upnext?.ends === null, 3000);
  await ctx.wait(400);
  player.host.restore();
  const resumed = await waitFor(() => !player.state.paused && player.state.upnext?.ends > Date.now() + 8000, 3000);
  await ctx.wait(400);
  const filled = await picture();
  check('...ebenso aus dem Vollbild', away && resumed && player.host.isFullScreen() && filled.fits && (await upnextShown()), JSON.stringify([away, resumed, filled.text]));
  player.host.setFullScreen(false);
  await waitFor(() => player.state.fullscreen === false, 3000);
  await ctx.wait(400);
  await ev(`document.querySelector('.upnext-hide').click()`);
  check('"Ausblenden": der Bildschirm ist weg, das Bild wieder ganz, die Folge laeuft weiter', (await waitFor(async () => (await upnextShown()) === false)) && (await waitFor(async () => (await margins()).every((x) => x === 0))) && player.cur?.item?.Id === ep1.Id);
  await ev(`window.player.send({ type: 'seek', to: 5394 })`);
  check('Am Ende kommt der Countdown wieder, ohne kleines Bild, mit "Schliessen"', (await waitFor(upnextShown, 9000)) && (await q('.upnext', `e.classList.contains('in-credits')`)) === false && /Schließen/.test(await q('.upnext-hide', 'e.textContent')));
  await ctx.wait(700); // Einblenden abwarten (sonst zeigt die Aufnahme das noch durchsichtige Fenster)
  const thumb = await q('.upnext-thumb', `({ hidden: e.hidden, loaded: e.complete && e.naturalWidth > 0 })`);
  check('Am Ende steht das Bild der naechsten Folge an der Stelle des kleinen Videos', thumb?.hidden === false && thumb.loaded === true, JSON.stringify(thumb));
  await ctx.capture(path.join(out, 'CD-04-naechste-folge-am-ende.png'), player.overlay);
  check('Nach 5 s startet die naechste Folge', await waitFor(() => player.cur?.item?.Id === ep2.Id && player.state.phase === 'playing', 9000));
  await stop();

  // ---------- 7) Anhalten im Abspann blendet den Countdown aus; Escape am Ende schliesst den Player ----------
  const art = ep2.ImageTags;
  ep2.ImageTags = {}; // diese Folge hat kein Bild
  check('Wiedergabe kurz vor dem Abspann (Pause-Test)', await play(5344));
  check('Countdown im Abspann (Pause-Test)', await waitFor(upnextShown, 6000));
  await ev(`window.player.send({ type: 'pause' })`);
  check('Anhalten: der Countdown verschwindet', await waitFor(async () => (await upnextShown()) === false, 3000));
  await ctx.wait(1200);
  check('...und kommt in der Pause nicht wieder', (await upnextShown()) === false && player.cur?.item?.Id === ep1.Id);
  await ev(`window.player.send({ type: 'pause' })`);
  await ev(`window.player.send({ type: 'seek', to: 5394 })`);
  check('Am Ende ist er wieder da', await waitFor(upnextShown, 9000));
  await ctx.wait(600);
  const blank = await ev(`[...document.querySelectorAll('.upnext-thumb')].filter((e) => !e.hidden).map((e) => { const r = e.getBoundingClientRect(); return { tag: e.tagName, icon: !!e.querySelector('svg'), ratio: +(r.width / r.height).toFixed(2), width: Math.round((r.width / innerWidth) * 100) }; })`);
  check('...ohne Bild der naechsten Folge steht an seiner Stelle ein Feld mit Symbol, keine leere Haelfte', blank.length === 1 && blank[0].tag === 'DIV' && blank[0].icon && blank[0].ratio === 1.78 && blank[0].width === 46, JSON.stringify(blank));
  await ctx.capture(path.join(out, 'CD-05-ohne-bild.png'), player.overlay);
  ep2.ImageTags = art;
  await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  check('Escape am Ende ("Schliessen"): der Player schliesst', await waitFor(() => !player.mpv && !player.overlay, 6000));
  await ctx.wait(500);

  // ---------- 8) Ohne "Naechste Folge automatisch": kein Countdown, am Ende schliesst der Player ----------
  cfg({ autoplayNext: false });
  check('Wiedergabe im Abspann (Autoplay aus)', await play(5395));
  await ctx.wait(2500);
  check('Kein Countdown im Abspann', (await upnextShown()) === false);
  check('Am Ende schliesst der Player', await waitFor(() => !player.mpv && !player.overlay, 15000));
  await ctx.wait(500);
  cfg({ autoplayNext: true });

  // ---------- 9) System "Bewegung reduzieren": die Fuellung laeuft gleich lang (kein CSS-Ablauf) ----------
  cfg({ skipIntro: 'auto', skipDelay: 3 });
  check('Wiedergabe mit "Bewegung reduzieren"', await play(25));
  await ctx.reducedMotion(true, player.overlay.webContents);
  check('Das Overlay folgt der Systemeinstellung (data-anim reduced)', await waitFor(async () => (await ev(`document.documentElement.dataset.anim`)) === 'reduced', 2000));
  const tOff = Date.now();
  check('Knopf fuellt sich auch mit reduzierter Bewegung', await waitFor(async () => (await skipShown()) && (await counting('.skip'))));
  await ctx.wait(700);
  check('Reduziert: nach 0,7 s noch nicht gesprungen', player.state.position < 40 && (await skipShown()) === true, `${player.state.position?.toFixed(1)} s`);
  check('...und nach rund 3 s springt es', (await waitFor(() => player.state.position >= 84, 6500)) && (Date.now() - tOff) / 1000 > 2.2, `${((Date.now() - tOff) / 1000).toFixed(1)} s`);
  await stop();
  cfg({ skipIntro: 'button', skipDelay: 5 });

  // ---------- 10) "Pause" im Countdown am Ende haelt die naechste Folge auf, "Weiter" beginnt sie (Apple 150.27); mit echten Tasten ----------
  const key = async (keyCode, char) => {
    const { webContents } = player.overlay;
    webContents.sendInputEvent({ type: 'keyDown', keyCode });
    if (char) webContents.sendInputEvent({ type: 'char', keyCode: char });
    webContents.sendInputEvent({ type: 'keyUp', keyCode });
    await ctx.wait(80);
  };
  /** Die Seite, wie man sie sieht: Frist und Fuellung, die Lage von allem, was stehen bleibt, die Knoepfe, und ob darunter der Pausenbildschirm liegt. */
  const page = () => ev(`(() => {
    const seen = (sel) => { const c = getComputedStyle(document.querySelector(sel)); return c.visibility === 'visible' && +c.opacity > 0.99; };
    const box = (sel) => { const r = document.querySelector(sel).getBoundingClientRect(); return [r.x, r.y, r.width, r.height].map(Math.round).join(' '); };
    const [play, hide] = ['.upnext-play', '.upnext-hide'].map((sel) => document.querySelector(sel));
    return { open: !document.querySelector('.upnext').hidden, when: seen('.upnext-when'), fill: seen('.upnext-play .cd'), boxes: ['.upnext-k', '.upnext-title', '.upnext-play', '.upnext-hide', '.upnext-when'].map(box).join(', '), play: play.innerText.trim(), off: play.disabled, hide: hide.innerText.trim(), title: document.querySelector('.upnext-title').textContent, pauseScreen: document.querySelector('#ui').classList.contains('pause-on') };
  })()`);
  const atEnd = () => waitFor(() => player.cur?.ended && player.state.upnext, 12000);
  const on = (item) => player.cur?.item?.Id === item.Id;
  cfg({ skipOutro: 'off' }); // ohne den Countdown, der schon im Abspann beginnt
  check('Wiedergabe kurz vor dem Ende', await play(5399));
  await atEnd();
  await ctx.wait(700);
  const counts = await page();
  check('Am Ende laeuft der Countdown: Frist und Fuellung sind zu sehen', counts.open && counts.when && counts.fill, JSON.stringify(counts));
  await ctx.capture(path.join(out, 'CD-06-countdown-laeuft.png'), player.overlay);
  await key('Space');
  await ctx.wait(500);
  const stands = await page();
  check('Leertaste, waehrend "Abspielen" den Fokus hat: sie haelt an, Frist und Fuellung verschwinden, die Seite bleibt und nichts verschiebt sich', on(ep1) && player.state.paused && stands.open && !stands.when && !stands.fill && stands.boxes === counts.boxes, JSON.stringify(stands));
  await ctx.capture(path.join(out, 'CD-07-aufgehalten.png'), player.overlay);
  const reached = [];
  for (let i = 0; i < 10; i++) {
    await key('Tab');
    reached.push(await ev(`document.activeElement.title || document.activeElement.className.split(' ')[0]`));
  }
  check('Tab geht reihum durch das, was zu sehen ist ("Schliessen", die Fensterknoepfe, "Abspielen"), nicht zu den Knoepfen darunter', reached.slice(0, 5).join() === 'upnext-hide,Minimieren,Maximieren,Fenster schließen,upnext-play' && reached.slice(5).join() === reached.slice(0, 5).join(), reached.join(', '));
  for (const k of ['A', 'I', 'E']) await key(k);
  check('Menues und Info oeffnen sich nicht unter der Seite', await ev(`!document.querySelector('.pop') && document.querySelector('.info').hidden`));
  await ctx.wait(6500); // laenger als der Countdown (5 s) und als die Wartezeit des Pausenbildschirms (6 s)
  const later = await page();
  check('Die naechste Folge beginnt nicht von selbst, und kein Pausenbildschirm legt sich darunter', on(ep1) && later.open && !later.when && !later.pauseScreen, `${player.cur?.item?.Name} ${JSON.stringify(later)}`);
  await key('Left');
  check('Pfeil links nimmt das Ende zurueck: die Seite geht, der Film steht angehalten vor dem Ende', (await waitFor(async () => (await upnextShown()) === false, 2000)) && player.state.paused && Math.round(player.state.position) === 5395, `${player.state.position} s`);
  await key('Tab');
  check('...und die Bedienung ist wieder zu erreichen, oben und unten', await ev(`!!document.activeElement.closest('.top, .bar') && !document.querySelector('.top [inert], .bar[inert]')`));
  await ev(`document.activeElement.blur()`);
  await key('Space');
  check('Die Leertaste spielt von dort weiter, am erneuten Ende zaehlt ein neuer Countdown', (await atEnd()) && player.state.upnext.ends > Date.now() + 4000);
  await ctx.wait(400);
  await key('Space');
  await waitFor(() => player.state.paused);
  await key('Space');
  check('Aufgehalten beginnt die Leertaste die naechste Folge sofort', (await waitFor(() => on(ep2) && player.state.phase === 'playing', 2500)) && !player.state.paused, player.cur?.item?.Name);
  await stop();
  check('Wiedergabe kurz vor dem Ende (Knoepfe mit der Tastatur)', await play(5399));
  await atEnd();
  await ctx.wait(400);
  await key('Tab');
  await key('Space', ' ');
  check('Auf "Schliessen" drueckt die Leertaste den Knopf: der Player schliesst', await waitFor(() => !player.mpv && !player.overlay, 6000));
  await ctx.wait(500);

  // ---------- 11) Fensterknoepfe und Kopf der Seite am Ende, aufgehalten ----------
  check('Wiedergabe kurz vor dem Ende (Fensterknoepfe)', await play(5399));
  await atEnd();
  await key('Space');
  await ctx.wait(500);
  const bounds = player.host.getBounds();
  const standing = await head();
  check('Am Ende stehen die drei Fensterknoepfe da, sonst nichts vom Kopf', three(standing), JSON.stringify(standing));
  const middle = { x: 300, y: 40 }; // wo sonst der Titel steht
  await click(middle);
  await click(middle, 2);
  const doubled = await waitFor(() => player.host.isMaximized(), 3000);
  await ctx.wait(400);
  await click(middle);
  await click(middle, 2);
  check('Doppelklick auf den Kopf maximiert das Fenster und stellt es wieder her, die Seite bleibt', doubled && (await waitFor(() => !player.host.isMaximized(), 3000)) && (await page()).open);
  await ctx.wait(400);
  await click(standing.buttons[0]);
  const lowered = await waitFor(() => player.host.isMinimized(), 3000);
  await ctx.wait(400);
  player.host.restore();
  await waitFor(() => !player.host.isMinimized(), 3000);
  await ctx.wait(600);
  const returned = await page();
  check('"Minimieren" legt das Fenster weg; danach steht die Seite aufgehalten da wie zuvor', lowered && on(ep1) && returned.open && !returned.when && player.state.paused && three(await head()), JSON.stringify(returned));
  await key('F');
  await waitFor(() => player.host.isFullScreen(), 3000);
  await ctx.wait(600);
  const bare = await head();
  const keys = [];
  for (let i = 0; i < 4; i++) {
    await key('Tab');
    keys.push(await ev(`document.activeElement.className.split(' ')[0]`));
  }
  check('Im Vollbild gibt es sie nicht: weder zu sehen noch mit Tab zu erreichen', bare.buttons.length === 0 && bare.rest === 0 && new Set(keys).size === 2 && keys.every((c) => /^upnext-(play|hide)$/.test(c)), JSON.stringify([bare, keys]));
  await key('F');
  await waitFor(() => !player.host.isFullScreen(), 3000);
  await ctx.wait(400);
  player.host.setContentSize(920, 620); // das kleinste Fenster
  await ctx.wait(400);
  player._push({ notice: { kind: 'unchanged', detail: 'Der Server hat die Anfrage nach der anderen Fassung dieses Titels nicht rechtzeitig beantwortet, bitte noch einmal versuchen' } });
  await ctx.wait(700);
  const told = await ev(`(() => { const [f, w] = ['.flash', '.winctl'].map((sel) => document.querySelector(sel).getBoundingClientRect()); return { shown: document.querySelector('.flash').classList.contains('show'), gap: Math.round(w.left - f.right), left: Math.round(f.left), level: Math.abs(f.top + f.height / 2 - w.top - w.height / 2) }; })()`);
  check('Eine lange Meldung steht dort neben den Fensterknoepfen, auf derselben Hoehe', told.shown && told.gap >= 8 && told.left >= 8 && told.level <= 2, JSON.stringify(told));
  await ctx.capture(path.join(out, 'CD-12-fensterknoepfe-und-meldung.png'), player.overlay);
  player.host.setBounds(bounds);
  await stop();

  // ---------- 12) Nach dem Countdown steht der Bildschirm bis zum ersten Bild der neuen Folge (seit 1.2.140, Apple 151.120) ----------
  const { env } = player.fake;
  const loads = () => waitFor(async () => (await page()).off);
  const gone = () => waitFor(async () => (await upnextShown()) === false);
  const closes = () => waitFor(() => !player.mpv && !player.overlay, 2000); // lange bevor die neue Folge da waere
  const places = (p) => p.boxes.split(', ').map((b) => b.split(' ', 2).join(' ')).join(', ');
  const cover = () => q('.upnext-thumb', `!e.hidden && e.complete && e.naturalWidth > 0 && [e.offsetLeft, Math.round(e.getBoundingClientRect().top), e.offsetWidth, e.offsetHeight]`);
  Object.assign(env, { FAKE_LOAD_MS: '2500', FAKE_PICTURE_MS: '1500' });
  check('Wiedergabe kurz vor dem Ende, die Folgen laden langsam', await play(5399));
  await atEnd();
  await ctx.wait(700);
  const before = await page();
  await loads();
  await ctx.wait(400);
  const after = await page();
  check('Am Ende abgelaufen: der Bildschirm bleibt, statt "Abspielen" steht "Laedt" und ist gesperrt, Frist und Fuellung sind weg', after.open && after.play === 'Lädt' && after.off && after.hide === 'Schließen' && !after.when && !after.fill && after.title === ep2.Name, JSON.stringify(after));
  check('...und nichts verschiebt sich, das Bild der Folge steht noch', after.boxes === before.boxes && !!(await cover()), `${before.boxes} -> ${after.boxes}`);
  const loadingHead = await head();
  check('...auch die Fensterknoepfe stehen noch da', three(loadingHead), JSON.stringify(loadingHead));
  await ctx.capture(path.join(out, 'CD-09-laedt-am-ende.png'), player.overlay);
  await waitFor(() => on(ep2));
  const stand = () => JSON.stringify([player.cur?.item.Name, player.state.position, player.state.paused, player.state.mute, player.state.volume]);
  const untouched = stand();
  for (const [k, char] of [['Enter', 'Enter'], ['Space', ' '], ['N'], ['Right'], ['M'], ['Up']]) await key(k, char);
  check('Tasten bewirken solange nichts: keine Folge uebersprungen, keine Pause, kein Sprung', stand() === untouched && (await page()).open, `${untouched} -> ${stand()}`);
  await waitFor(() => player.state.phase === 'playing');
  await ctx.wait(400); // so lange braucht hoechstens, was ihn zu frueh wegnaehme
  check('Die Datei ist offen, aber noch ohne Bild: er steht', player.state.phase === 'playing' && !player.cur.shown && (await page()).open);
  check('Mit dem ersten Bild geht er, und die Folge laeuft', (await gone()) && player.cur.shown && on(ep2) && (await waitFor(() => player.state.position > 0)));
  await ev(`window.player.send({ type: 'seek', to: 5398 })`);
  await atEnd();
  await ctx.wait(700);
  const again = await page();
  check('Am Ende dieser Folge ist er wieder da und zaehlt: "Abspielen" hat den Fokus, er nennt die dritte', again.play === 'Abspielen' && !again.off && again.when && again.fill && again.title === eps[2].Name && (await ev(`document.activeElement.matches('.upnext-play')`)), JSON.stringify(again));
  await key('Enter', 'Enter');
  await loads();
  await ev(`document.querySelector('.upnext-hide').click()`);
  check('"Schliessen", waehrend er wartet: der Player schliesst', await closes());
  await ctx.wait(500);
  for (const [way, leave] of Object.entries({
    Escape: () => key('Escape'),
    'Escape im Vollbild': async () => {
      await key('F');
      await waitFor(() => player.host.isFullScreen(), 2000);
      await key('Escape');
    },
    Ruecktaste: () => key('Backspace')
  })) {
    await play(5399);
    await atEnd();
    await ctx.wait(400);
    await key('N');
    await loads();
    await leave();
    check(`${way}, waehrend er wartet: der Player schliesst`, await closes());
    await ctx.wait(500);
  }

  // Im Abspann: der Ausschnitt mit dem kleinen Bild schliesst sich, an seiner Stelle steht das Bild der neuen Folge
  delete env.FAKE_PICTURE_MS;
  cfg({ skipOutro: 'auto' }); // zaehlt dann 5 s
  ep2.ImageTags = { Primary: 'neu' }; // in keinem Zwischenspeicher
  state.delays.images = 1500;
  check('Wiedergabe kurz vor dem Abspann, die Folgen laden langsam', await play(5344));
  await waitFor(upnextShown, 6000);
  await ctx.wait(700);
  const small = await page();
  const cut = await q('.upnext-hole', `[e.offsetLeft, e.offsetTop, e.offsetWidth, e.offsetHeight]`);
  // Wie kraeftig der grosse Ladering von da an zu sehen ist, je Bild; davor verdeckt ihn die Seite
  await ev(`window.rings = []; (function look() { const o = (sel) => +getComputedStyle(document.querySelector(sel)).opacity; if (document.querySelector('.upnext').hidden) window.rings.push(o('.center') * o('.spinner')); if (window.rings.length < 30) requestAnimationFrame(look); })()`);
  await loads();
  const [full, closed] = [await cover(), await q('.upnext-hole', 'e.hidden')];
  await ctx.wait(400);
  const large = await page();
  check('Im Abspann abgelaufen: das Bild der Folge steht sofort genau an der Stelle des kleinen Videos', closed && !!full && full.every((v, i) => Math.abs(v - cut[i]) <= 1), `${cut} -> ${full}`);
  check('...Text und Knoepfe bleiben an ihrem Platz, "Laedt" und "Schliessen"', large.open && places(large) === places(small) && large.play === 'Lädt' && large.hide === 'Schließen' && large.title === ep2.Name, `${JSON.stringify(small)} -> ${JSON.stringify(large)}`);
  await ctx.capture(path.join(out, 'CD-08-laedt-nach-dem-abspann.png'), player.overlay);
  await gone();
  await waitFor(() => ev('window.rings.length >= 30'));
  const rings = await ev('window.rings');
  check('...und wenn er geht, scheint kein Ladering ueber dem ersten Bild auf', on(ep2) && rings.length >= 30 && Math.max(...rings) === 0, String(Math.max(...rings)));
  await stop();
  state.delays.images = 0;
  cfg({ skipOutro: 'off' });

  await ctx.run(`window.jc.setSettings({ language: 'en' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(1500);
  await play(5399);
  await ctx.reducedMotion(true, player.overlay.webContents);
  await atEnd();
  await ctx.wait(400);
  const english = await page();
  await key('N');
  await loads();
  const loading = await page();
  check('Englisch und mit "Bewegung reduzieren": "Loading" und "Close", und auch gleich danach steht alles an seinem Platz', english.play === 'Play' && loading.play === 'Loading' && loading.hide === 'Close' && loading.boxes === english.boxes, `${english.boxes} -> ${loading.boxes}`);
  await stop();
  await ctx.run(`window.jc.setSettings({ language: 'de' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(800);

  await play(5399);
  await atEnd();
  await ctx.wait(400);
  state.delays.playbackInfo = 700;
  state.faults.plan = { how: '400', left: null };
  await key('N');
  const waited = await loads();
  const failed = waited && (await waitFor(() => player.state.phase === 'error')) && (await gone());
  await ctx.wait(400);
  const line = await q('.t2 .txt', 'e.textContent');
  check('Scheitert das Laden, steht der Fehler da statt des Bildschirms, und der Kopf nennt die neue Folge', failed && (await q('.errcard', '!e.hidden')) && /^S1 · E2 · /.test(line), line);
  await ctx.capture(path.join(out, 'CD-10-laden-gescheitert.png'), player.overlay);
  state.delays.playbackInfo = 0;
  delete state.faults.plan;
  delete env.FAKE_LOAD_MS;
  await stop();
  cfg({ skipOutro: 'button' });

  check('Keine Konsolenfehler im Player', errors.length === 0, errors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
