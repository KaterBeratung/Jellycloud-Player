// Folgen und Staffeln im Player (JC_DEV=1, JC_FAKE_MPV=1): Knopf "Folgen" nur bei Serien, Liste mit Staffel-Reitern, laufende Folge hervorgehoben,
// Klick auf eine Folge wechselt im laufenden Player (mit Berichten an den Server), Spoiler-Schutz, Tastatur (E, Escape), Mausrad scrollt die Liste statt die Lautstaerke zu aendern.
// Viele Staffeln (seit 1.2.110): Pfeile an den Reitern (echte Mausereignisse), der gewaehlte Reiter steht beim Oeffnen und nach der Wahl ganz im Bild.
// Kurze Stoerungen des Servers: die Folgen beim Start und der Wechsel zu einer anderen Folge gelingen mit einem weiteren Versuch.
const path = require('node:path');
const { server, items, children, add, state } = require('../mock-server');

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
      await ctx.wait(80);
    }
    return false;
  };
  const q = (sel, prop) => ev(`(() => { const e = document.querySelector(${JSON.stringify(sel)}); return e ? ${prop} : null; })()`);
  const qa = (sel, expr) => ev(`[...document.querySelectorAll(${JSON.stringify(sel)})].map((e) => ${expr})`);
  const BTN = `.ctrls .ibtn[title="Folgen"], .ctrls .ibtn[title="Episodes"]`;
  const btnShown = async () => (await q(BTN, '!e.hidden')) === true;
  const popOpen = () => q('.pop.eps', `e.classList.contains('open')`);
  const play = async (item, startSec = 100) => {
    await ctx.run(`window.jc.play({ itemId: '${item.Id}', startTicks: ${Math.round(startSec * 1e7)}, resume: false })`);
    const ok = await waitFor(() => player.state.phase === 'playing');
    if (ok) player.overlay.webContents.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`[${e.level}] ${e.message}`));
    await waitFor(() => player.state.episodes !== undefined, 3000);
    await ctx.wait(500);
    return ok;
  };
  const stop = async () => {
    await ev(`window.player.send({ type: 'close' })`);
    await waitFor(() => !player.mpv && !player.overlay);
    await ctx.wait(500);
  };

  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol');
  const series = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'Harbor Lights');
  const eps = [...items.values()].filter((i) => i.Type === 'Episode' && i.SeriesId === series.Id);
  const seasonsN = new Set(eps.map((e) => e.ParentIndexNumber)).size;
  const perSeason = eps.filter((e) => e.ParentIndexNumber === 1).length;
  const ep11 = eps.find((e) => e.ParentIndexNumber === 1 && e.IndexNumber === 1);
  const ep23 = eps.find((e) => e.ParentIndexNumber === 2 && e.IndexNumber === 3);

  // Neben der laufenden: Folge 2 gesehen, Folge 3 bis auf ein paar Sekunden
  const [, ep12, ep13] = eps.filter((e) => e.ParentIndexNumber === 1);
  state.played.add(ep12.Id);
  state.progress.set(ep13.Id, ep13.RunTimeTicks - 5e7);

  // ---------- Film: kein Knopf ----------
  state.log.length = 0;
  check('Film startet', await play(movie, 60));
  check('Film: kein Knopf "Folgen"', (await q(BTN, 'true')) === true && !(await btnShown()));
  await stop();

  // ---------- Serie: Knopf, Liste, Reiter; Folgen und Segmente kommen erst mit dem zweiten Versuch (kurze Stoerung beim Start) ----------
  for (const kind of ['episodes', 'segments']) state.faults[kind] = { how: '503', left: 1 };
  check('Serie startet (Harbor Lights, S1E1)', await play(ep11, 100));
  check('Folgen nicht erreichbar: der Knopf "Folgen" wartet, statt zu fehlen', !state.faults.episodes && (await q(BTN, '!e.hidden && e.disabled')) === true, player.state.episodes ? `${player.state.episodes.length} Folgen` : 'laedt noch');
  check('...der Player fragt noch einmal: der Knopf geht, Intro und Abspann sind bekannt', await waitFor(async () => (await q(BTN, '!e.hidden && !e.disabled')) === true && player.cur?.segments.length > 0), `${player.state.episodes?.length} Folgen, ${player.cur?.segments.length} Abschnitte`);
  check('Der Knopf "Folgen" ist da', await waitFor(btnShown));
  check('Der Zustand enthaelt alle Folgen der Serie', player.state.episodes?.length === eps.length && player.state.episodes[0]?.id === ep11.Id, `${player.state.episodes?.length} von ${eps.length}`);
  await ev(`document.querySelector('${BTN}').click()`);
  check('Klick auf den Knopf oeffnet die Liste', await waitFor(popOpen));
  const tabs = await qa('.eps-tab', 'e.textContent.trim()');
  check('Reiter: eine Staffel je Eintrag, der erste ist gewaehlt', tabs.length === seasonsN && (await qa('.eps-tab', `e.classList.contains('on')`))[0] === true, tabs.join(' | '));
  const rows = await qa('.ep-row', `({ cur: e.classList.contains('cur'), n: e.querySelector('.ep-n').textContent, t: e.querySelector('.ep-t').textContent, m: e.querySelector('.ep-m').textContent })`);
  check('Staffel 1: alle Folgen der Staffel in der Liste', rows.length === perSeason, `${rows.length} von ${perSeason}`);
  check('Die laufende Folge ist hervorgehoben und als "Laeuft" gekennzeichnet', rows.filter((r) => r.cur).length === 1 && rows[0].cur && /Läuft|Playing/.test(rows[0].m), JSON.stringify(rows[0]));
  check('Die Folgen tragen Nummer, Titel und Laenge', rows.every((r) => r.n && r.t) && rows.slice(1).every((r) => /Min|min|Std|h/.test(r.m)), JSON.stringify(rows[1]));
  // In Worten (die Beschriftung ersetzt fuer Bildschirmleser den Inhalt der Zeile): Nummer und Name, "Laeuft" oder die Laufzeit, dann Haken oder Balken
  const said = await qa('.ep-row', `({ label: e.getAttribute('aria-label'), n: e.querySelector('.ep-n').textContent, t: e.querySelector('.ep-t').textContent, m: e.querySelector('.ep-m').textContent, tick: !!e.querySelector('.ep-done'), bar: e.querySelector('.ep-prog i')?.style.width ?? null })`);
  const words = (r) => [`${r.n} ${r.t}`, r.m, r.tick ? 'Gesehen' : r.bar ? `${Math.max(1, Math.floor(parseFloat(r.bar)))} Prozent gesehen` : ''].filter(Boolean).join(', ');
  check('Die Zeilen nennen, was gezeichnet ist: "Laeuft" an der laufenden, "Gesehen", "NN Prozent gesehen" (hoechstens 99), je einmal', /, Läuft\b/.test(said[0].label) && said[1].tick && said[2].bar === '99%' && said.every((r) => r.label === words(r)), JSON.stringify(said.map((r) => r.label)));
  const imgs = await qa('.ep-th img', 'e.getAttribute("src")');
  check('Jede Folge hat ein Vorschaubild ueber das jellycloud-Protokoll', imgs.length === perSeason && imgs.every((s) => /^jellycloud:\/\/img\/[0-9a-f]+\/Primary\?/.test(s)), imgs[0] ?? '');
  await ctx.wait(700);
  const geo = await ev(`(() => { const p = document.querySelector('.pop.eps').getBoundingClientRect(); const c = document.querySelector('.bar .ctrls').getBoundingClientRect(); const top = document.querySelector('.top').getBoundingClientRect(); return { l: Math.round(p.left), r: Math.round(p.right), t: Math.round(p.top), b: Math.round(p.bottom), W: innerWidth, ctrlsTop: Math.round(c.top), topBottom: Math.round(top.bottom) }; })()`);
  check('Die Liste liegt ganz im Fenster, ueber den Knoepfen der Steuerleiste und unter der Kopfleiste', geo.l >= 0 && geo.r <= geo.W && geo.t >= geo.topBottom - 1 && geo.b <= geo.ctrlsTop + 1, JSON.stringify(geo));
  await ctx.wait(700); // Einblenden (Deckkraft, Weichzeichner, Groesse) laeuft aus
  const look = await ev(`(() => { const p = document.querySelector('.pop.eps'); const s = getComputedStyle(p); return { opacity: +s.opacity, filter: s.filter, transform: s.transform, bg: s.backgroundColor, vis: s.visibility, display: s.display }; })()`);
  check('Die Liste ist eingeblendet (voll deckend, ohne Weichzeichner, in Endgroesse)', look.opacity === 1 && look.filter === 'none' && look.transform === 'none' && look.vis === 'visible', JSON.stringify(look));
  await ctx.capture(path.join(out, 'EP-01-liste.png'), player.overlay);

  // Mausrad ueber der Liste: sie scrollt, die Lautstaerke bleibt
  const vol0 = player.state.volume;
  await ev(`document.querySelector('.eps-list').dispatchEvent(new WheelEvent('wheel', { deltaY: 120, bubbles: true, cancelable: true }))`);
  await ctx.wait(300);
  check('Mausrad ueber der Liste aendert die Lautstaerke nicht', player.state.volume === vol0, `${vol0} -> ${player.state.volume}`);

  // Staffel 2 waehlen
  await ev(`document.querySelectorAll('.eps-tab')[1].click()`);
  await ctx.wait(200);
  const rows2 = await qa('.ep-row', `({ cur: e.classList.contains('cur'), t: e.querySelector('.ep-t').textContent })`);
  const perSeason2 = eps.filter((e) => e.ParentIndexNumber === 2).length;
  check('Staffel 2 gewaehlt: Reiter und Liste wechseln, keine Folge ist dort die laufende', (await qa('.eps-tab', `e.classList.contains('on')`))[1] === true && rows2.length === perSeason2 && !rows2.some((r) => r.cur), `${rows2.length} Folgen`);
  await ctx.capture(path.join(out, 'EP-02-staffel2.png'), player.overlay);
  const fits = await ev(`(() => { const s = document.querySelector('.eps-tabs'); const wrap = document.querySelector('.pop.eps .tabs-body'); return { more: s.scrollWidth - s.clientWidth, arrows: [...wrap.querySelectorAll('.arrow')].map((a) => a.classList.contains('off')), names: [...wrap.querySelectorAll('.arrow')].map((a) => a.getAttribute('aria-label')).join('|') }; })()`);
  check('Passen die Staffeln in das Fenster, laeuft kein Rand aus', JSON.stringify(await ev(`(() => { const s = getComputedStyle(document.querySelector('.eps-tabs')); return [s.getPropertyValue('--more-left').trim(), s.getPropertyValue('--more-right').trim()]; })()`)) === JSON.stringify(['0px', '0px']));
  check('Passen die Staffeln in das Fenster, gibt es keinen Pfeil', fits.more <= 1 && fits.arrows.length === 2 && fits.arrows.every(Boolean) && /^(Zurück blättern\|Weiter blättern|Scroll back\|Scroll forward)$/.test(fits.names), JSON.stringify(fits));

  // Folge 3 der Staffel 2 anklicken: der Player wechselt, auch wenn der Server gerade kurz nicht antwortet; die Pause gilt nur der alten Folge
  const failedPlans = () => state.log.filter((l) => /^fault .*\/PlaybackInfo/.test(l.at)).length;
  await ev(`window.player.send({ type: 'pause', value: true })`);
  await waitFor(() => player.state.paused, 2000);
  state.faults.plan = { how: '503', left: 1 };
  state.log.length = 0;
  await ev(`document.querySelectorAll('.ep-row')[2].click()`);
  check('Klick auf eine Folge schliesst die Liste', await waitFor(async () => (await q('.pop.eps', 'true')) === null, 1500));
  check('...und der Player wechselt zu dieser Folge (S2E3)', await waitFor(() => player.cur?.item?.Id === ep23.Id && player.state.phase === 'playing', 9000), `aktuell ${player.cur?.item?.Name}`);
  check('...mit dem zweiten Versuch (beim ersten antwortete der Server nicht)', failedPlans() === 1, `${failedPlans()} gescheitert`);
  check('...und sie spielt, obwohl die vorige angehalten war', await waitFor(() => !player.state.paused && player.state.position > 0.5, 4000), `${player.state.paused ? 'angehalten' : 'laeuft'} bei ${player.state.position?.toFixed(1)} s`);
  await waitFor(() => state.log.some((l) => l.at === '/Sessions/Playing' && l.ItemId === ep23.Id), 4000);
  const names = state.log.map((l) => `${l.at.replace('/Sessions/', '')}${l.ItemId === ep11.Id ? '(1)' : l.ItemId === ep23.Id ? '(S2E3)' : ''}`);
  check('Server-Log: S1E1 gestoppt, S2E3 gestartet', names.includes('Playing/Stopped(1)') && names.includes('Playing(S2E3)'), names.join(' > '));
  await waitFor(() => player.state.episodes?.length === eps.length, 4000);
  await ctx.wait(400);

  // Erneut oeffnen: Staffel 2 ist gewaehlt, Folge 3 laeuft; Tastatur E und Escape
  await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'e', bubbles: true }))`);
  check('Taste E oeffnet die Liste', await waitFor(popOpen));
  const act = await ev(`({ tab: [...document.querySelectorAll('.eps-tab')].findIndex((b) => b.classList.contains('on')), cur: [...document.querySelectorAll('.ep-row')].findIndex((r) => r.classList.contains('cur')) })`);
  check('Die Liste beginnt bei der Staffel der laufenden Folge (S2) und markiert Folge 3', act.tab === 1 && act.cur === 2, JSON.stringify(act));
  await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  check('Escape schliesst die Liste (der Player bleibt offen)', (await waitFor(async () => (await q('.pop.eps', 'true')) === null, 1500)) && !!player.mpv);
  // Klick auf die laufende Folge: nur schliessen, nicht neu laden
  await ev(`document.querySelector('${BTN}').click()`);
  await waitFor(popOpen);
  const idBefore = player.cur?.item?.Id;
  await ev(`document.querySelector('.ep-row.cur').click()`);
  await ctx.wait(600);
  check('Klick auf die laufende Folge schliesst nur die Liste (kein Neustart)', (await q('.pop.eps', 'true')) === null && player.cur?.item?.Id === idBefore && player.state.phase === 'playing');

  // Andere Folge, der Server bleibt weg: der Player versucht es weiter und laesst sich dabei jederzeit schliessen
  state.faults.plan = { how: '503', left: null };
  state.log.length = 0;
  await ev(`window.player.send({ type: 'play-episode', id: '${ep11.Id}' })`);
  check('Server weg beim Wechsel: der Player versucht es noch einmal, statt gleich aufzugeben', (await waitFor(() => failedPlans() === 2, 4000)) && player.state.phase === 'loading', `${failedPlans()} Versuche, ${player.state.phase}`);
  await ev(`window.player.send({ type: 'close' })`);
  check('...und schliesst sofort', await waitFor(() => !player.mpv && !player.overlay, 1500));
  await ctx.wait(3500); // laenger als bis zum naechsten Versuch
  check('...danach fragt er nicht mehr', failedPlans() === 2, `${failedPlans()} Versuche`);
  delete state.faults.plan;

  // ---------- Spoiler-Schutz: Bilder ungesehener Folgen verwischt, die laufende nicht ----------
  ctx.config.updateSettings({ general: { spoilerProtection: true } });
  check('Serie startet (Spoiler-Schutz an)', await play(ep11, 100));
  await waitFor(btnShown);
  await ev(`document.querySelector('${BTN}').click()`);
  await waitFor(popOpen);
  const sp = await qa('.ep-th', `e.classList.contains('spoiler')`);
  check('Spoiler-Schutz: die laufende Folge ist scharf, ungesehene sind verwischt', sp[0] === false && sp.slice(1).some(Boolean), JSON.stringify(sp));
  await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await stop();
  ctx.config.updateSettings({ general: { spoilerProtection: false } });

  // ---------- viele Staffeln: Pfeile an den Reitern ----------
  const hex = (n) => (0xa120000 + n).toString(16).padStart(32, '0');
  const longShow = { ...series, Id: hex(0), Name: 'Nordlicht' };
  add(longShow);
  const season1 = items.get(children.get(series.Id)[0]);
  const model = children.get(season1.Id).slice(0, 2).map((id) => items.get(id));
  for (let i = 1; i <= 14; i++) {
    const season = { ...season1, Id: hex(i * 16), Name: `Staffel ${i}`, IndexNumber: i, SeriesId: longShow.Id, SeriesName: longShow.Name, ParentId: longShow.Id };
    add(season, longShow.Id);
    model.forEach((e, n) => add({ ...e, Id: hex(i * 16 + n + 1), ParentIndexNumber: i, SeriesId: longShow.Id, SeriesName: longShow.Name, SeasonId: season.Id, SeasonName: season.Name }, season.Id));
  }
  check('Serie mit 14 Staffeln startet (S9E1)', await play(items.get(hex(9 * 16 + 1)), 100));
  await waitFor(btnShown);
  await ev(`document.querySelector('${BTN}').click()`);
  await waitFor(popOpen);
  await ctx.wait(700);
  const strip = () =>
    ev(`(() => {
      const s = document.querySelector('.eps-tabs');
      const box = s.getBoundingClientRect();
      const on = s.querySelector('.on').getBoundingClientRect();
      const arrow = (side) => { const a = document.querySelector('.pop.eps .arrow.' + side); const c = getComputedStyle(a); const r = a.getBoundingClientRect(); return { opacity: +c.opacity, events: c.pointerEvents, blur: c.backdropFilter, x: r.left + r.width / 2, y: r.top + r.height / 2, l: r.left, r: r.right, tab: a.tabIndex }; };
      const t = s.firstElementChild.getBoundingClientRect();
      return { n: s.children.length, name: s.querySelector('.on').textContent, offset: s.scrollLeft, end: s.scrollWidth - s.clientWidth, on: { l: on.left - box.left, r: box.right - on.right }, tabY: t.top + t.height / 2, box: { l: box.left, r: box.right }, left: arrow('left'), right: arrow('right') };
    })()`);
  const mouse = (type, x, y, more = {}) => player.overlay.webContents.sendInputEvent({ type, x: Math.round(x), y: Math.round(y), ...more });
  const click = async (x, y) => {
    mouse('mouseMove', x, y);
    await ctx.wait(350);
    mouse('mouseDown', x, y, { button: 'left', clickCount: 1 });
    await ctx.wait(30);
    mouse('mouseUp', x, y, { button: 'left', clickCount: 1 });
  };
  const rest = async () => {
    let last = NaN;
    for (let i = 0, same = 0; i < 80 && same < 4; i++) {
      const v = await ev(`document.querySelector('.eps-tabs').scrollLeft`);
      same = Math.abs(v - last) < 0.01 ? same + 1 : 0;
      last = v;
      await ctx.wait(60);
    }
    return strip();
  };
  /** Ganz im Bild und frei von den Pfeilen (38 px an jedem Rand, an dem es weitergeht). */
  const free = (s) => s.on.l >= (s.offset > 1 ? 37 : 0) && s.on.r >= (s.offset < s.end - 1 ? 37 : 0);
  let st = await strip();
  check('Viele Staffeln: die Reiter laufen ueber das Fenster hinaus, der gewaehlte (Staffel 9) steht beim Oeffnen ganz im Bild', st.n === 14 && st.end > 300 && st.name === 'Staffel 9' && free(st), JSON.stringify({ name: st.name, on: st.on, offset: st.offset, end: st.end }));
  check('Ohne Zeiger auf den Reitern kein Pfeil', st.left.opacity === 0 && st.right.opacity === 0);
  // Wo es weitergeht, laeuft die Zeile aus (statt mitten in einem Reiter abzubrechen); an ihrem Ende steht der letzte Reiter voll da
  const fade = () => ev(`(() => { const s = getComputedStyle(document.querySelector('.eps-tabs')); return [s.getPropertyValue('--more-left').trim(), s.getPropertyValue('--more-right').trim(), /gradient/.test(s.maskImage)]; })()`);
  check('In der Mitte laufen die Reiter an beiden Raendern aus', JSON.stringify(await fade()) === JSON.stringify(['44px', '44px', true]), JSON.stringify(await fade()));
  mouse('mouseMove', (st.box.l + st.box.r) / 2, st.tabY + 21);
  await ctx.wait(450);
  st = await strip();
  check('Mit dem Zeiger: beide Pfeile, mittig zu den Reitern, im Fenster, ohne Weichzeichner, nicht im Weg der Tastatur', [st.left, st.right].every((a) => a.opacity === 1 && Math.abs(a.y - st.tabY) <= 1 && a.blur === 'none' && a.tab === -1) && st.left.l >= st.box.l && st.right.r <= st.box.r, JSON.stringify({ links: st.left, rechts: st.right }));
  await ctx.capture(path.join(out, 'EP-04-viele-staffeln.png'), player.overlay);
  let before = st;
  await click(st.right.x, st.right.y);
  st = await rest();
  check('Klick auf den Pfeil: die Reiter blaettern weiter, die Liste bleibt offen und bei ihrer Staffel', st.offset > before.offset + 100 && st.name === 'Staffel 9' && (await popOpen()) === true, `${before.offset} -> ${st.offset} von ${st.end}`);
  for (let i = 0; i < 6 && st.offset < st.end - 1; i++) {
    await click(st.right.x, st.right.y);
    st = await rest();
  }
  await ctx.wait(300);
  st = await strip();
  check('Am Ende ist der Pfeil nach rechts fort und nimmt keinen Klick an', st.offset >= st.end - 1 && st.right.opacity === 0 && st.right.events === 'none' && st.left.opacity === 1, JSON.stringify(st.right));
  check('Am Ende laeuft nur noch der linke Rand aus', JSON.stringify(await fade()) === JSON.stringify(['44px', '0px', true]), JSON.stringify(await fade()));
  for (let i = 0; i < 6 && st.offset > 1; i++) {
    await click(st.left.x, st.left.y);
    st = await rest();
  }
  await ctx.wait(300);
  st = await strip();
  check('Zurueck bis an den Anfang: dort ist der Pfeil nach links fort', st.offset <= 1 && st.left.opacity === 0 && st.right.opacity === 1, JSON.stringify(st.left));
  check('Am Anfang laeuft nur der rechte Rand aus', JSON.stringify(await fade()) === JSON.stringify(['0px', '44px', true]), JSON.stringify(await fade()));
  // Ein Reiter am rechten Rand: nach der Wahl steht er ganz im Bild, frei vom Pfeil
  const partly = await ev(`(() => { const s = document.querySelector('.eps-tabs'); const box = s.getBoundingClientRect(); const i = [...s.children].findIndex((b) => b.getBoundingClientRect().right > box.right - 38); return { i, name: s.children[i].textContent }; })()`);
  await ev(`document.querySelectorAll('.eps-tab')[${partly.i}].click()`);
  st = await rest();
  check('Ein Reiter am Rand rueckt beim Waehlen ganz ins Bild, frei vom Pfeil', st.name === partly.name && st.offset > 1 && free(st), JSON.stringify({ name: st.name, on: st.on, offset: st.offset }));
  await ctx.capture(path.join(out, 'EP-05-viele-staffeln-gewaehlt.png'), player.overlay);
  await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await stop();

  // ---------- schmales Fenster: nichts ragt heraus ----------
  check('Serie startet (schmales Fenster)', await play(ep11, 100));
  await waitFor(btnShown);
  const win = ctx.win;
  const old = win.getSize();
  win.setSize(760, 640);
  await ctx.wait(700);
  await ev(`document.querySelector('${BTN}').click()`);
  await waitFor(popOpen);
  await ctx.wait(400);
  const narrow = await ev(`(() => { const p = document.querySelector('.pop.eps').getBoundingClientRect(); const bar = document.querySelector('.bar').getBoundingClientRect(); return { l: Math.round(p.left), r: Math.round(p.right), b: Math.round(p.bottom), t: Math.round(p.top), W: innerWidth, barTop: Math.round(bar.top) }; })()`);
  check('Schmales Fenster (760 px): die Liste bleibt im Bild', narrow.l >= 0 && narrow.r <= narrow.W && narrow.t >= 0 && narrow.b <= narrow.barTop + 1, JSON.stringify(narrow));
  await ctx.capture(path.join(out, 'EP-03-schmal.png'), player.overlay);
  win.setSize(old[0], old[1]);
  await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await stop();

  check('Keine Konsolenfehler im Player', errors.length === 0, errors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
