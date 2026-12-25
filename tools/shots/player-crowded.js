// Player mit viel Inhalt auf wenig Platz, mit dem mpv-Simulator (JC_DEV=1, JC_FAKE_MPV=1): zwoelf Tonspuren mit langen Namen, 30 Untertitel, 40 Kapitel,
// langer Titel ohne Logo. Geprueft: "Ton und Untertitel" kuerzt einen Namen erst, wenn er die Zeile allein fuellt, die Trennlinie reicht ueber die ganze
// Hoehe, und der Knopf "−" bei "Kanäle" bleibt beim Durchschalten unter dem Zeiger; "Kapitel" oeffnet beim laufenden; was ueber dem Bild liegt, liegt richtig
// uebereinander (Vorschau der Zeitleiste ueber Info und "Intro ueberspringen", eine Meldung ueber Menue und Info, bei offenem Menue keine Vorschau);
// der Pausenbildschirm zeigt in jeder Groesse nur ganze Zeilen; ein Fehler schliesst die Info, und die Tasten der verschwundenen Leiste tun nichts mehr.
const path = require('node:path');
const { server, items } = require('../mock-server');
const { fileTracks } = require('../../src/main/player-tracks');

const LONG_TITLE = 'Die außergewöhnlichen und ganz und gar unwahrscheinlichen Abenteuer der Familie Hohenstein am Ende der Welt';
const LONG_TRACK = 'Audiokommentar der Regie, des Drehbuchs und der gesamten Abteilung für Bildeffekte';
const LONG_CHAPTER = 'Der lange Weg zurück nach Hause führt über sieben Berge und durch ein Tal, dessen Namen niemand mehr aussprechen mag';
const STORY = 'Während im Hafen die ersten Boote auslaufen, entdeckt Mara im Archiv des Leuchtturms eine Reihe von Briefen, die es nie hätte geben dürfen. '.repeat(4);

/** Spuren, wie der Hauptprozess sie aus einer Datei mit vielen Stroemen macht. */
function manyTracks() {
  const langs = ['ger', 'eng', 'fre', 'spa', 'ita', 'jpn'];
  const streams = [
    ...Array.from({ length: 12 }, (_, i) => ({ Index: i + 1, Type: 'Audio', Codec: i % 2 ? 'aac' : 'truehd', Language: langs[i % 6], Channels: i % 2 ? 2 : 8, ...(i % 4 === 1 ? { Title: LONG_TRACK } : {}) })),
    ...Array.from({ length: 30 }, (_, i) => ({ Index: i + 13, Type: 'Subtitle', Codec: 'subrip', Language: langs[i % 6] }))
  ];
  const rows = (type, name) => streams.filter((s) => s.Type === name).map((_, i) => ({ id: i + 1, type, selected: type === 'audio' && i === 0 }));
  return fileTracks([...rows('audio', 'Audio'), ...rows('sub', 'Subtitle')], streams, () => -1);
}
const CHAPTERS = Array.from({ length: 40 }, (_, i) => ({ title: i % 4 === 1 ? LONG_CHAPTER : `Kapitel ${i + 1}`, time: i * 135 }));

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(!!ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const BASE = `http://127.0.0.1:${server.address().port}`;
  await ctx.wait(500);
  ctx.config.updateSettings({ player: { pauseScreen: false, volume: 60 } });
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);

  const player = ctx.player;
  const errors = [];
  const ev = (js) => player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
  const waitFor = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(50);
    }
    return false;
  };
  const input = (e) => player.overlay.webContents.sendInputEvent(e);
  const move = async (x, y) => {
    input({ type: 'mouseMove', x: Math.round(x), y: Math.round(y) });
    await ctx.wait(60);
  };
  const click = async (x, y) => {
    await move(x, y);
    for (const type of ['mouseDown', 'mouseUp']) input({ type, x: Math.round(x), y: Math.round(y), button: 'left', clickCount: 1 });
    await ctx.wait(250);
  };
  const key = (k) => ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: ${JSON.stringify(k)}, bubbles: true }))`);
  const push = async (patch) => {
    player._push(patch);
    await ctx.wait(200);
  };
  ctx.win.setMinimumSize(200, 200); // im Vollbild gilt keine Mindestgroesse: ein kleiner Bildschirm mit grosser Anzeige hat noch weniger Platz als das kleinste Fenster
  const size = async (w, h) => {
    ctx.win.setContentSize(w, h);
    await ctx.wait(500);
  };
  const play = async (item, sec) => {
    await ctx.run(`window.jc.play({ itemId: '${item.Id}', resume: false, startTicks: ${sec * 1e7} })`);
    const ok = await waitFor(() => player.state.phase === 'playing' && player.overlay);
    // Vorschaubilder hat der Testserver keine: dass sie fehlen, ist hier kein Fehler
    player.overlay.webContents.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && !/trickplay/.test(e.sourceId) && errors.push(`[${e.level}] ${e.message}`));
    await ctx.wait(500);
    return ok;
  };
  const stop = async () => {
    if (player.overlay) await ev(`window.player.send({ type: 'close' })`);
    await waitFor(() => !player.mpv && !player.overlay);
    await ctx.wait(400);
  };
  const seekTo = async (sec) => {
    await ev(`window.player.send({ type: 'seek', to: ${sec} })`);
    await waitFor(() => Math.abs((player.state.position ?? 0) - sec) < 4, 3000);
    await ctx.wait(400);
  };
  const open = async (title) => {
    await move(9, 300);
    await ev(`[...document.querySelectorAll('.bar button')].find((b) => (b.title || '').startsWith(${JSON.stringify(title)})).click()`);
    await waitFor(() => ev(`!!document.querySelector('.pop.open')`), 2000);
    await ctx.wait(500);
  };
  const shut = async () => {
    await key('Escape');
    await waitFor(() => ev(`!document.querySelector('.pop')`), 2000);
  };
  const shot = (name) => ctx.capture(path.join(out, `${name}.png`), player.overlay);
  /** Was liegt oben, wo sich zwei Flaechen schneiden? Liefert das erste der Kennzeichen, null: sie schneiden sich nicht (dann sagt der Vergleich nichts). */
  const onTop = (a, b) =>
    ev(`(() => {
      const [p, q] = [${JSON.stringify(a)}, ${JSON.stringify(b)}].map((s) => document.querySelector(s).getBoundingClientRect());
      const l = Math.max(p.left, q.left), r = Math.min(p.right, q.right), t = Math.max(p.top, q.top), u = Math.min(p.bottom, q.bottom);
      if (r - l < 6 || u - t < 6) return null;
      const hit = document.elementFromPoint((l + r) / 2, (t + u) / 2);
      return [${JSON.stringify(a)}, ${JSON.stringify(b)}].find((s) => hit?.closest(s)) ?? hit?.className ?? 'nichts';
    })()`);

  const eps = [...items.values()].filter((i) => i.Type === 'Episode' && i.SeriesName === 'The Winter Archive');
  await size(1280, 800);
  check('Eine Folge laeuft', await play(eps[0], 2000), player.state.phase);
  await push({ tracks: manyTracks(), chapters: CHAPTERS });

  // ---------- 1) "Ton und Untertitel" ----------
  /** Zeilen, deren Name gekuerzt ist, obwohl daneben noch die Angaben Platz belegen; dazu die Spalten, deren Trennlinie vor dem Inhalt endet. */
  const rows = () =>
    ev(`(() => {
      const names = [...document.querySelectorAll('.pop .opt .lb')].filter((e) => e.offsetParent);
      const cut = names.filter((e) => e.scrollWidth > e.clientWidth);
      const cols = [...document.querySelectorAll('.pop .col')];
      return { names: names.length, early: cut.filter((e) => e.clientWidth < e.parentElement.clientWidth - 1).map((e) => e.textContent + ' ' + e.clientWidth + '/' + e.parentElement.clientWidth), cols: cols.map((c) => [c.offsetHeight, c.scrollHeight]), cls: document.querySelector('.pop').className };
    })()`);
  for (const [w, h] of [[1280, 800], [920, 620]]) {
    await size(w, h);
    await open('Ton und Untertitel');
    const r = await rows();
    check(`[${w}x${h}] Ein langer Name wird erst gekuerzt, wenn er die Zeile allein fuellt`, r.names > 12 && r.early.length === 0, `${r.cls}: ${r.early.slice(0, 2).join(' | ') || `${r.names} Namen`}`);
    await shot(`PV-01-ton-${w}`);
    await ev(`document.querySelector('.more-toggle').click()`);
    await ctx.wait(300);
    const more = await rows();
    check(`[${w}x${h}] ..."Weitere Sprachen" aufgeklappt: die Trennlinie reicht so weit wie die Liste`, more.names > r.names && more.cols.every(([box, all]) => all <= box + 1), JSON.stringify(more.cols));
    await shut();
  }
  await size(1280, 800);

  // "Kanäle": vier Klicks an derselben Stelle schalten viermal, auch wenn der Wert darin breiter oder schmaler wird
  await push({ tracks: { ...manyTracks(), audio: manyTracks().audio.slice(0, 2), sub: [] } });
  await open('Ton und Untertitel');
  const step = () => ev(`(() => { const s = [...document.querySelectorAll('.stepper')].find((x) => x.textContent.startsWith('Kan')); const r = s.querySelector('button').getBoundingClientRect(); return { value: s.querySelector('output').textContent, x: r.x + r.width / 2, y: r.y + r.height / 2 }; })()`);
  const steps = [await step()];
  for (let i = 0; i < 4; i++) {
    await click(steps[0].x, steps[0].y);
    steps.push(await step());
  }
  check('"Kanäle": vier Klicks auf "−" an derselben Stelle gehen einmal rundum, der Knopf bewegt sich nicht', new Set(steps.map((s) => s.value)).size === 4 && steps[4].value === steps[0].value && steps.every((s) => Math.abs(s.x - steps[0].x) < 0.6), steps.map((s) => `${s.value} ${s.x.toFixed(1)}`).join(', '));
  await shut();
  await push({ tracks: manyTracks() });

  // ---------- 2) "Kapitel" oeffnet beim laufenden ----------
  await size(920, 620);
  await seekTo(4300); // Kapitel 32 von 40
  await open('Kapitel');
  const chapter = await ev(`(() => { const p = document.querySelector('.pop'), c = p.querySelector('.opt.sel'), a = p.getBoundingClientRect(), b = c?.getBoundingClientRect(); return { text: c?.textContent, scrolls: p.scrollHeight - p.clientHeight, inside: !!b && b.top >= a.top && b.bottom <= a.bottom }; })()`);
  check('"Kapitel" oeffnet beim laufenden Kapitel, nicht am Anfang der Liste', chapter.scrolls > 100 && chapter.inside && chapter.text.startsWith('Kapitel 32'), JSON.stringify(chapter));
  await shot('PV-02-kapitel');
  await shut();

  // ---------- 3) Was liegt ueber was? ----------
  // Fuer die Trefferpruefung nehmen Vorschau und Meldung hier Zeiger an (in der App gehen Klicks durch sie hindurch)
  await player.overlay.webContents.insertCSS('.preview, .preview *, .flash { pointer-events: auto !important; }', { cssOrigin: 'user' });
  const seek = () => ev(`(() => { const q = document.querySelector('.seek').getBoundingClientRect(); return { x: q.left, y: q.top + q.height / 2, w: q.width }; })()`);
  const point = async (frac) => {
    const s = await seek();
    await move(s.x + s.w * 0.5, s.y);
    await move(s.x + 1 + (s.w - 2) * frac, s.y);
    await ctx.wait(350);
  };
  const seen = (sel) => ev(`(() => { const c = getComputedStyle(document.querySelector(${JSON.stringify(sel)})); return c.visibility === 'visible' && +c.opacity > 0.95; })()`);
  await size(760, 480);
  await seekTo(30); // mitten im Intro
  check('Im Intro steht "Intro überspringen" ueber dem Bild', await waitFor(() => ev(`!document.querySelector('.skip').hidden`), 4000));
  await push({ trickplay: { itemId: eps[0].Id, mediaSourceId: eps[0].Id, width: 320, height: 180, tileWidth: 10, tileHeight: 10, interval: 10000, count: 540, sheetWidth: 320 } });
  await point(1);
  const overSkip = await onTop('.preview', '.skip');
  check('Die Vorschau der Zeitleiste liegt ueber "Intro überspringen"', (await seen('.preview')) && overSkip === '.preview', `${overSkip}`);
  await shot('PV-03-vorschau-intro');
  await key('i');
  await ctx.wait(500);
  await point(0);
  const overInfo = await onTop('.preview', '.info');
  check('...und ueber der Technik-Info', (await seen('.preview')) && (await seen('.info')) && overInfo === '.preview', `${overInfo}`);
  await shot('PV-04-vorschau-info');
  await move(9, 200);
  await key('ArrowUp');
  await ctx.wait(350);
  const flashInfo = await onTop('.flash', '.info');
  check('Eine Meldung (Lautstaerke) liegt ueber der Info', (await seen('.flash')) && flashInfo === '.flash', `${flashInfo}`);
  await shot('PV-05-meldung-info');
  await key('i');
  await open('Ton und Untertitel');
  await key('m');
  await ctx.wait(350);
  const flashMenu = await onTop('.flash', '.pop');
  check('...und ueber einem offenen Menue', (await seen('.flash')) && flashMenu === '.flash', `${flashMenu}`);
  await shot('PV-06-meldung-menue');
  await key('m');
  await point(0.6);
  check('Bei offenem Menue zeigt die Zeitleiste keine Vorschau (sie laege darunter)', !(await seen('.preview')));
  await shut();
  await point(0.5);
  check('...danach wieder', await seen('.preview'));
  await push({ trickplay: null });

  // ---------- 4) Ein Fehler schliesst die Info ----------
  await key('i');
  await ctx.wait(300);
  const before = await ev(`!document.querySelector('.info').hidden`);
  player.mpv.proc.kill();
  await waitFor(() => player.state.phase === 'error', 5000);
  await ctx.wait(500);
  const after = await ev(`({ info: !document.querySelector('.info').hidden, card: !document.querySelector('.errcard').hidden })`);
  check('Ein Fehler schliesst die Info: sie laege ueber der Fehlerkarte, und ihr Knopf ist weg', before && !after.info && after.card, JSON.stringify(after));
  await shot('PV-07-fehler');
  for (const k of ['i', 'a', 'e', ' ', 'ArrowUp', 'ArrowRight', ']']) await key(k);
  await ev(`document.querySelector('.errcard').dispatchEvent(new WheelEvent('wheel', { deltaY: -120, bubbles: true, cancelable: true }))`);
  await ctx.wait(400);
  const quiet = await ev(`({ info: !document.querySelector('.info').hidden, menu: !!document.querySelector('.pop'), told: document.querySelector('.flash').classList.contains('show') })`);
  check('...Tasten der Leiste und Mausrad oeffnen und melden dort nichts mehr', !quiet.info && !quiet.menu && !quiet.told, JSON.stringify(quiet));
  await stop();

  // ---------- 5) Pausenbildschirm: langer Titel ohne Logo, lange Beschreibung ----------
  const film = [...items.values()].find((i) => i.Type === 'Movie' && !i.ImageTags?.Logo);
  const old = { Name: film.Name, Overview: film.Overview };
  Object.assign(film, { Name: LONG_TITLE, Overview: STORY });
  ctx.config.updateSettings({ player: { pauseScreen: true, pauseScreenSec: 2 } });
  await size(1280, 800);
  check('Ein Film mit langem Titel laeuft', await play(film, 600));
  await push({ chapters: CHAPTERS });
  await ev(`window.player.send({ type: 'pause', value: true })`);
  const paused = () => ev(`document.querySelector('.pause').classList.contains('in')`);
  check('Der Pausenbildschirm erscheint', await waitFor(paused, 7000));
  await ctx.wait(1600);
  for (const [w, h] of [[1280, 800], [1280, 720], [1024, 600], [920, 560], [853, 480], [640, 400]]) {
    await size(w, h);
    const p = await ev(`(() => {
      const c = document.querySelector('.pause-card'), go = c.querySelector('.pause-go').getBoundingClientRect();
      const lines = [...c.querySelectorAll('.pause-title, .pause-ov')].filter((e) => e.offsetHeight).map((e) => { const s = getComputedStyle(e); return Math.round(((e.offsetHeight - parseFloat(s.paddingBottom)) / parseFloat(s.lineHeight)) * 100) / 100; });
      return { cls: c.className.replace('pause-card', '').trim(), over: c.scrollHeight - c.clientHeight, lines, top: Math.round(c.getBoundingClientRect().top), below: Math.round(innerHeight - go.bottom), title: c.querySelector('.pause-title').offsetHeight > 0 };
    })()`);
    check(`[${w}x${h}] Der Pausenbildschirm hat Platz: nur ganze Zeilen, Titel und "Weiter" im Bild`, (await paused()) && p.over <= 0 && p.title && p.top >= 8 && p.below >= 8 && p.lines.every((n) => Math.abs(n - Math.round(n)) < 0.03), JSON.stringify(p));
    await shot(`PV-08-pause-${w}x${h}`);
  }
  await size(1280, 800);
  await stop();
  Object.assign(film, old);

  check('Keine Konsolenfehler im Player', errors.length === 0, errors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
