// Filme aus mehreren Teilen und Fassungen (Plan-Apple-B114 P4; Apple-App 109.7, 112.32, 112.35, 112.37; JC_DEV=1, JC_FAKE_MPV=1). Der Testserver schaltet
// sie mit state.variants ein: "Paper Moons" besteht aus zwei Dateien, "Iron Meridian" hat die Fassungen "4K" und "1080p".
// Detailseite: Laufzeit aller Teile, "Teile" im Informationsblock, "Teil" im Menue "…" (die Wahl aendert "Abspielen" und "Endet um", Version/Ton/Untertitel
// zeigen nur die des ersten Teils), "Von vorn" bei einem angefangenen spaeteren Teil. Player: Knopf "Teile" mit Liste, Wechsel per Klick, am Ende eines Teils
// startet der naechste von selbst; "Version" als erster Abschnitt in "Qualitaet & Bildformat", der Wechsel plant neu an derselben Stelle. Kommen die Teile
// wegen einer kurzen Stoerung nicht, holen Player und Seite sie nach. "Gesehen" (Detailseite und Kartenmenue) gilt fuer alle Teile (1.2.129).
const path = require('node:path');
const { server, items, state } = require('../mock-server');
const Format = require('../../src/shared/format');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(!!ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const pageErrors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level >= 3) pageErrors.push(`${e.message} (${e.sourceId}:${e.lineNumber})`);
  });
  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  state.variants = true;
  ctx.win.setContentSize(1440, 900);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);

  // ---------- Helfer: Seite ----------
  const waitPage = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const openItem = async (id) => {
    await ctx.run(`location.hash = '#/home'`);
    await waitPage(`!!document.querySelector('.home')`, 9000);
    await ctx.run(`location.hash = '#/item/${id}'`);
    await waitPage(`!!document.querySelector('.detail .detail-actions [data-action="play"]')`, 9000);
    await ctx.wait(1200);
  };
  const menuRows = () => ctx.run(`(() => { const m = [...document.querySelectorAll('.menu:not(.closing)')].at(-1); if (!m) return []; return [...m.querySelectorAll('.menu-item')].map((b) => ({ label: b.querySelector('.lbl')?.textContent ?? '', sub: b.querySelector('.sub')?.textContent ?? '', selected: b.classList.contains('selected') })); })()`);
  const pick = async (label) => {
    const ok = await ctx.run(`(() => { const m = [...document.querySelectorAll('.menu:not(.closing)')].at(-1); const b = m && [...m.querySelectorAll('.menu-item')].find((x) => x.querySelector('.lbl')?.textContent === ${JSON.stringify(label)}); if (!b) return false; b.click(); return true; })()`);
    await ctx.wait(450);
    return ok;
  };
  const openMore = async () => {
    await ctx.run(`document.querySelector('.detail [data-action="more"]').click()`);
    await waitPage(`!!document.querySelector('.menu:not(.closing) .menu-item')`, 2000);
    await ctx.wait(250);
  };
  const escape = async () => {
    await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
    await ctx.wait(350);
  };
  const metaText = () => ctx.run(`[...document.querySelectorAll('.detail .detail-meta > span:not(.sep)')].map((s) => s.textContent.trim()).join(' | ')`);
  const infoRow = (label) => ctx.run(`(() => { const dt = [...document.querySelectorAll('.detail .info-block dt')].find((d) => d.textContent === ${JSON.stringify(label)}); return dt ? dt.nextElementSibling.textContent : null; })()`);
  const tags = () => ctx.run(`[...document.querySelectorAll('.detail .detail-tags .tag')].filter((t) => t.style.visibility !== 'hidden' && !t.hidden).map((t) => t.textContent.trim())`);
  const playAria = () => ctx.run(`(() => { const b = document.querySelector('.detail .detail-play'); return b.getAttribute('aria-label') || b.textContent.trim(); })()`);

  // ---------- Helfer: Player ----------
  const player = ctx.player;
  const errors = [];
  const ev = (js) => (player.overlay ? player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e))) : Promise.resolve(null));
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
  const PARTS = `.ctrls .ibtn[title="Teile"], .ctrls .ibtn[title="Parts"]`;
  const QUALITY = `.ctrls .ibtn[title="Qualität & Bildformat"], .ctrls .ibtn[title="Quality & aspect ratio"]`;
  const partsShown = async () => (await q(PARTS, '!e.hidden')) === true;
  let listening = null;
  const playing = async () => {
    const ok = await waitFor(() => player.state.phase === 'playing', 12000);
    if (ok && player.overlay && listening !== player.overlay) {
      listening = player.overlay;
      player.overlay.webContents.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`[${e.level}] ${e.message}`));
    }
    return ok;
  };
  const stop = async () => {
    await ev(`window.player.send({ type: 'close' })`);
    await waitFor(() => !player.mpv && !player.overlay);
    await ctx.wait(600);
  };
  const logAt = (at, itemId) => state.log.some((l) => l.at === at && (!itemId || l.ItemId === itemId || l.itemId === itemId));

  // ---------- Testdaten ----------
  const paper = [...items.values()].find((i) => i.Type === 'Movie' && i.Name === 'Paper Moons');
  const iron = [...items.values()].find((i) => i.Type === 'Movie' && i.Name === 'Iron Meridian');
  state.progress.delete(paper.Id);
  state.played.delete(paper.Id);

  // =============== 1. Paper Moons: zwei Teile, nicht angefangen ===============
  state.log.length = 0;
  await openItem(paper.Id);
  const part2 = [...items.values()].find((i) => i.PartOf === paper.Id);
  check('Die Detailseite fragt nach den weiteren Teilen (AdditionalParts)', logAt('AdditionalParts', paper.Id) && !!part2, part2?.Id ?? 'kein zweiter Teil');
  const sec1 = paper.RunTimeTicks / 1e7;
  const sec2 = (part2?.RunTimeTicks ?? 0) / 1e7;
  const total = Format.runtime(sec1 + sec2, 'de');
  const meta0 = await metaText();
  check('Angabenzeile: Laufzeit aller Teile', meta0.split(' | ').includes(total) && !meta0.split(' | ').includes(Format.runtime(sec1, 'de')), `${meta0} / erwartet ${total}`);
  check('Information: Laufzeit aller Teile und "Teile 2"', (await infoRow('Laufzeit')) === total && (await infoRow('Teile')) === '2', `${await infoRow('Laufzeit')} / ${await infoRow('Teile')}`);
  await ctx.run(`document.querySelector('.detail .info-block')?.scrollIntoView({ block: 'center' })`);
  await ctx.wait(400);
  await ctx.capture(path.join(out, 'MP-01-information-teile.png'));
  await ctx.run(`document.querySelector('.detail')?.closest('.view, main, .page')?.scrollTo?.(0, 0); window.scrollTo(0, 0); document.querySelector('.detail .detail-actions')?.scrollIntoView({ block: 'center' })`);
  await ctx.wait(400);

  await openMore();
  const m0 = await menuRows();
  const labels0 = m0.map((r) => r.label);
  check('"…": kein "Von vorn" (nichts angefangen)', !labels0.includes('Von vorn'), labels0.join(' | '));
  const partRow0 = m0.find((r) => r.label === 'Teil');
  check('"…": Eintrag "Teil" mit "1 von 2" vor Ton und Untertitel', partRow0?.sub === '1 von 2' && labels0.indexOf('Teil') < labels0.indexOf('Ton') && labels0.indexOf('Ton') < labels0.indexOf('Untertitel'), JSON.stringify(partRow0));
  await pick('Teil');
  const sub = await menuRows();
  const subParts = sub.filter((r) => /^Teil \d$/.test(r.label));
  check('Untermenue "Teil": Teil 1 (gewaehlt) und Teil 2, je mit Laufzeit', subParts.length === 2 && subParts[0].selected && !subParts[1].selected && subParts[0].sub === Format.runtime(sec1, 'de') && subParts[1].sub === Format.runtime(sec2, 'de'), JSON.stringify(subParts));
  await ctx.capture(path.join(out, 'MP-02-menue-teil.png'));
  const endsBefore = (await metaText()).split(' | ').find((s) => /^Endet um/.test(s));
  await pick('Teil 2');
  await ctx.wait(300);
  const endsAfter = (await metaText()).split(' | ').find((s) => /^Endet um/.test(s));
  check('Teil 2 gewaehlt: "Endet um" rechnet ab Teil 2 (frueher)', !!endsBefore && !!endsAfter && endsBefore !== endsAfter, `${endsBefore} -> ${endsAfter}`);
  await openMore();
  const m1 = await menuRows();
  const labels1 = m1.map((r) => r.label);
  check('"…" mit Teil 2: "2 von 2", ohne Ton und Untertitel (gehoeren zum ersten Teil)', m1.find((r) => r.label === 'Teil')?.sub === '2 von 2' && !labels1.includes('Ton') && !labels1.includes('Untertitel') && !labels1.includes('Version'), labels1.join(' | '));
  await escape();

  // ---------- Abspielen startet Teil 2, der Player kennt die Teile ----------
  state.log.length = 0;
  await ctx.run(`document.querySelector('.detail [data-action="play"]').click()`);
  check('Abspielen startet Teil 2', (await playing()) && player.cur?.item?.Id === part2?.Id, player.cur?.item?.Id);
  const info2 = state.log.find((l) => l.at === 'PlaybackInfo');
  // Teil 1 beginnt mit Englisch (Spur 1), Teil 2 mit Deutsch: ein Teil, der noch nie lief, klingt wie der erste (Englisch ist dort Spur 2)
  check('...mit seiner eigenen Fassung und in der Sprache des ersten Teils', info2?.itemId === part2?.Id && info2?.mediaSourceId === part2?.Id && info2?.audioIndex === 2, JSON.stringify({ item: info2?.itemId, source: info2?.mediaSourceId, audio: info2?.audioIndex }));
  check('Knopf "Teile" im Player', await waitFor(partsShown, 5000));
  check('Der Zustand nennt beide Teile', player.state.parts?.length === 2 && player.state.parts[0].id === paper.Id && player.state.parts[1].id === part2?.Id, JSON.stringify(player.state.parts?.map((p) => p.index)));
  await ev(`document.querySelector('${PARTS}').click()`);
  check('Klick oeffnet die Liste "Teile"', await waitFor(() => q('.pop.eps', `e.classList.contains('open')`)));
  await ctx.wait(700);
  const rows = await qa('.ep-row', `({ cur: e.classList.contains('cur'), t: e.querySelector('.ep-t').textContent, m: e.querySelector('.ep-m').textContent })`);
  check('Liste: Teil 1 und Teil 2, Teil 2 laeuft', rows.length === 2 && rows[0].t === 'Teil 1' && rows[1].t === 'Teil 2' && rows[1].cur && /Läuft/.test(rows[1].m) && !rows[0].cur, JSON.stringify(rows));
  const said = await qa('.ep-row', `e.getAttribute('aria-label')`);
  check('...in Worten ohne doppelte Nummer: "Teil 1" mit Laufzeit, "Teil 2, Läuft"', said[0] === `Teil 1, ${rows[0].m}` && /^Teil 2, Läuft(, \d+ Prozent gesehen)?$/.test(said[1]), JSON.stringify(said));
  check('Ueberschrift der Liste ist der Filmtitel', (await q('.pop.eps h4', 'e.textContent')) === 'Paper Moons', await q('.pop.eps h4', 'e.textContent'));
  const geo = await ev(`(() => { const p = document.querySelector('.pop.eps').getBoundingClientRect(); const c = document.querySelector('.bar .ctrls').getBoundingClientRect(); return { l: Math.round(p.left), r: Math.round(p.right), b: Math.round(p.bottom), W: innerWidth, ctrlsTop: Math.round(c.top) }; })()`);
  check('Die Liste liegt im Fenster ueber der Steuerleiste', geo.l >= 0 && geo.r <= geo.W && geo.b <= geo.ctrlsTop + 1, JSON.stringify(geo));
  await ctx.capture(path.join(out, 'MP-03-player-teile.png'), player.overlay);

  // Klick auf Teil 1, waehrend Teil 2 angehalten ist: der Player wechselt, Meldungen an den Server; die Pause gilt nur dem alten Teil
  await ev(`window.player.send({ type: 'pause', value: true })`);
  await waitFor(() => player.state.paused, 2000);
  state.log.length = 0;
  await ev(`document.querySelectorAll('.ep-row')[0].click()`);
  check('Klick auf Teil 1 wechselt im laufenden Player', await waitFor(() => player.cur?.item?.Id === paper.Id && player.state.phase === 'playing', 9000), player.cur?.item?.Id);
  await waitFor(() => logAt('/Sessions/Playing', paper.Id), 4000);
  check('Server: Teil 2 gestoppt, Teil 1 gestartet', logAt('/Sessions/Playing/Stopped', part2?.Id) && logAt('/Sessions/Playing', paper.Id));
  check('Teil 1 spielt, obwohl Teil 2 angehalten war', await waitFor(() => !player.state.paused && player.state.position > 0.5, 4000), `${player.state.paused ? 'angehalten' : 'laeuft'} bei ${player.state.position?.toFixed(1)} s`);
  check('Teil 1 beginnt am Anfang', (player.state.position ?? 99) < 30, `${player.state.position?.toFixed(1)} s`);
  check('Die Teile bleiben bekannt (kein neues Laden)', (await waitFor(partsShown, 2000)) && player.state.parts?.length === 2);

  // Ende von Teil 1: Teil 2 startet von selbst, ohne Countdown
  state.log.length = 0;
  await ev(`window.player.send({ type: 'seek', to: 5396 })`);
  const auto = await waitFor(() => player.cur?.item?.Id === part2?.Id && player.state.phase === 'playing', 15000);
  check('Am Ende von Teil 1 startet Teil 2 von selbst', auto, player.cur?.item?.Id);
  check('...ohne Countdown "Naechste"', (await q('.upnext', '!e.hidden')) !== true);
  await waitFor(() => logAt('/Sessions/Playing', part2?.Id), 4000);
  check('Server: Teil 1 zu Ende gemeldet, Teil 2 gestartet', logAt('/Sessions/Playing/Stopped', paper.Id) && logAt('/Sessions/Playing', part2?.Id));
  const partsAfter = player.state.parts ?? [];
  check('In der Liste steht Teil 1 jetzt als gesehen', partsAfter[0]?.played === true, JSON.stringify(partsAfter.map((p) => p.played)));

  // Ende von Teil 1, waehrend der Server gerade eine andere Qualitaet plant: es geht trotzdem mit Teil 2 weiter (bis 1.2.126 schloss der Player)
  await ev(`document.querySelector('${PARTS}').click()`);
  await waitFor(() => q('.pop.eps', `e.classList.contains('open')`), 2000);
  await ev(`document.querySelectorAll('.ep-row')[0].click()`);
  await waitFor(() => player.cur?.item?.Id === paper.Id && player.state.phase === 'playing', 9000);
  await ev(`window.player.send({ type: 'seek', to: 5398 })`);
  await waitFor(() => player.state.position > 5398.6, 4000);
  state.delays.playbackInfo = 2000;
  await ev(`window.player.send({ type: 'quality', mbps: 4 })`);
  const over = await waitFor(() => player.mpv?.prop('eof-reached') === true, 4000);
  state.delays.playbackInfo = 0;
  check('Teil 1 endet waehrend eines Qualitaetswechsels: Teil 2 folgt', over && (await waitFor(() => player.cur?.item?.Id === part2?.Id && player.state.phase === 'playing', 9000)), `${over ? 'Ende erreicht' : 'kein Ende'}, danach ${player.cur?.item?.Id ?? 'geschlossen'}`);
  check('...in der gewaehlten Qualitaet', player.state.quality?.mbps === 4 && player.state.method === 'Transcode', `${player.state.quality?.mbps} Mbit/s, ${player.state.method}`);
  await ev(`window.player.send({ type: 'seek', to: 600 })`);
  await ctx.wait(1500);
  await stop();

  // ---------- Zurueck auf der Seite: es geht in Teil 2 weiter ----------
  await openItem(paper.Id);
  await openMore();
  const m2 = await menuRows();
  check('Danach: "Von vorn" (beginnt bei Teil 1) und "Teil" steht auf "2 von 2"', m2[0]?.label === 'Von vorn' && m2.find((r) => r.label === 'Teil')?.sub === '2 von 2', m2.map((r) => `${r.label}${r.sub ? `(${r.sub})` : ''}`).join(' | '));
  await escape();
  check('Abspielen setzt Teil 2 fort', /^Fortsetzen ab /.test(await playAria()), await playAria());
  await ctx.capture(path.join(out, 'MP-04-weiter-in-teil-2.png'));
  state.log.length = 0;
  await openMore();
  await pick('Von vorn');
  check('"Von vorn" startet Teil 1 am Anfang', (await playing()) && player.cur?.item?.Id === paper.Id && (player.state.position ?? 99) < 30, `${player.cur?.item?.Id} @ ${player.state.position?.toFixed(1)} s`);
  await stop();

  // =============== 2. Iron Meridian: zwei Fassungen ===============
  await openItem(iron.Id);
  const tags4k = await tags();
  await openMore();
  const v0 = await menuRows();
  check('"…": Eintrag "Version" mit "4K"', v0.find((r) => r.label === 'Version')?.sub === '4K' && !v0.some((r) => r.label === 'Teil'), v0.map((r) => `${r.label}(${r.sub})`).join(' | '));
  await pick('Version');
  const vs = await menuRows();
  const vRows = vs.filter((r) => ['4K', '1080p'].includes(r.label));
  check('Untermenue "Version": 4K (gewaehlt) und 1080p mit Bildangaben', vRows.length === 2 && vRows[0].selected && /2160p|4K/i.test(vRows[0].sub) && /1080p/.test(vRows[1].sub), JSON.stringify(vRows));
  await ctx.capture(path.join(out, 'MP-05-menue-version.png'));
  await pick('1080p');
  await ctx.wait(600);
  const tags1080 = await tags();
  check('1080p gewaehlt: die Tags folgen der Fassung (kein 4K mehr)', tags4k.includes('4K') && !tags1080.includes('4K'), `${tags4k.join(',')} -> ${tags1080.join(',')}`);
  state.log.length = 0;
  await ctx.run(`document.querySelector('.detail [data-action="play"]').click()`);
  check('Abspielen startet die gewaehlte Fassung', (await playing()) && player.cur?.item?.Id === iron.Id);
  const v2 = player.state.versions?.list?.[1]?.id;
  const infoV = state.log.find((l) => l.at === 'PlaybackInfo');
  check('...mit der Kennung von 1080p (PlaybackInfo)', !!v2 && infoV?.mediaSourceId === v2 && player.state.versions?.current === v2, JSON.stringify({ sent: infoV?.mediaSourceId, v2, current: player.state.versions?.current }));
  await ev(`window.player.send({ type: 'seek', to: 1200 })`);
  await waitFor(() => Math.abs((player.state.position ?? 0) - 1200) < 5, 4000);
  // Iron Meridian: in 4K ist Englisch Spur 1 und Deutsch Spur 2, in 1080p umgekehrt. Der Film beginnt mit Englisch, dann waehlt man Deutsch
  await ev(`window.player.send({ type: 'audio', id: 1 })`);
  check('Andere Tonspur gewaehlt', infoV?.audioIndex === 2 && (await waitFor(() => player.cur?.audioIdx === 1, 3000)), `${infoV?.audioIndex} -> ${player.cur?.audioIdx}`);
  await ev(`document.querySelector('${QUALITY}').click()`);
  await waitFor(() => q('.pop', `e.classList.contains('open')`), 2000);
  await ctx.wait(600);
  const pop = await ev(`(() => { const p = document.querySelector('.pop.open') ?? document.querySelector('.pop'); return { heads: [...p.querySelectorAll('h4')].map((x) => x.textContent), opts: [...p.querySelectorAll('.opt')].slice(0, 2).map((o) => ({ lb: o.querySelector('.lb')?.textContent, sb: o.querySelector('.sb')?.textContent ?? '', sel: o.classList.contains('sel') })) }; })()`);
  check('"Qualität & Bildformat": zuerst der Abschnitt "Version" mit 4K und 1080p (gewaehlt)', pop?.heads?.[0] === 'Version' && pop.opts[0]?.lb === '4K' && pop.opts[1]?.lb === '1080p' && pop.opts[1].sel && !pop.opts[0].sel, JSON.stringify(pop));
  // Reihenfolge auf dem Bildschirm: jede Ueberschrift ueber ihren Zeilen (Version: 4K, 1080p; Qualitaet: Automatisch …; Bildformat: Automatisch, Einpassen …)
  const order = await ev(`(() => { const p = document.querySelector('.pop.open') ?? document.querySelector('.pop'); return [...p.querySelectorAll('h4, .opt')].map((e) => ({ t: e.tagName === 'H4' ? '#' + e.textContent : e.querySelector('.lb')?.textContent, y: Math.round(e.getBoundingClientRect().top) })).sort((a, b) => a.y - b.y).map((e) => e.t); })()`);
  const at = (t, from = 0) => order.indexOf(t, from);
  check('...jede Ueberschrift steht ueber ihren Zeilen (Version, Qualitaet, Bildformat)', at('#Version') === 0 && at('1080p') < at('#Qualität') && at('#Qualität') < at('Automatisch') && at('#Bildformat') > at('#Qualität') && at('#Bildformat') < at('Einpassen') && at('Dehnen') === order.length - 1, order.join(' | '));
  await ctx.capture(path.join(out, 'MP-06-player-version.png'), player.overlay);
  state.log.length = 0;
  await ev(`[...document.querySelectorAll('.pop .opt')].find((o) => o.querySelector('.lb')?.textContent === '4K').click()`);
  const switched = await waitFor(() => state.log.some((l) => l.at === 'PlaybackInfo') && player.state.phase === 'playing' && player.state.versions?.current !== v2, 9000);
  const infoV1 = state.log.find((l) => l.at === 'PlaybackInfo');
  check('Wechsel zu 4K plant neu mit der ersten Fassung', switched && infoV1?.mediaSourceId === iron.MediaSources[0].Id, JSON.stringify({ sent: infoV1?.mediaSourceId, current: player.state.versions?.current }));
  await ctx.wait(800);
  check('...an derselben Stelle (um 20 Min.)', Math.abs((player.state.position ?? 0) - 1200) < 15, `${player.state.position?.toFixed(1)} s`);
  check('...in derselben Sprache (Deutsch, dort Spur 2)', infoV1?.audioIndex === 2, `1 -> ${infoV1?.audioIndex}`);
  check('Bei einem Film aus einer Datei kein Knopf "Teile"', !(await partsShown()));
  await stop();

  // =============== 3. Die Teile kommen wegen einer Stoerung nicht: der Film gilt trotzdem nicht als einteilig ===============
  for (const id of [paper.Id, part2.Id]) {
    state.progress.delete(id);
    state.played.delete(id);
  }
  state.faults.parts = { how: '503' }; // bis der Player sie holt: nach einem einzelnen Aussetzer laedt die Seite von selbst nach
  await openItem(paper.Id);
  check('Teile nicht erreichbar: die Seite steht mit dem ersten Teil', (await infoRow('Teile')) === null && (await infoRow('Laufzeit')) === Format.runtime(sec1, 'de'), `${await infoRow('Laufzeit')} / ${await infoRow('Teile')}`);
  state.faults.parts = { how: '503', left: 1 };
  await ctx.run(`document.querySelector('.detail [data-action="play"]').click()`);
  check('Auch der Player bekommt sie nicht: er spielt, noch ohne den Knopf "Teile"', (await playing()) && player.cur?.item?.Id === paper.Id && !state.faults.parts && !(await partsShown()));
  check('...fragt aber noch einmal, und der Knopf kommt nach', (await waitFor(partsShown, 9000)) && player.state.parts?.length === 2);
  await stop();
  check('Zurueck auf der Seite sind auch dort beide Teile da', await waitFor(async () => (await infoRow('Teile')) === '2' && (await infoRow('Laufzeit')) === total, 8000), `${await infoRow('Laufzeit')} / ${await infoRow('Teile')}`);

  // =============== 4. "Gesehen" gilt fuer alle Teile ===============
  const both = () => [paper.Id, part2.Id].map((id) => state.played.has(id)).join();
  const pill = () => ctx.run(`document.querySelector('.detail [data-action="played"]').classList.contains('on')`);
  const clickPlayed = () => ctx.run(`document.querySelector('.detail [data-action="played"]').click()`);
  const plays = [];
  const realPlay = player.play;
  player.play = async (req) => void plays.push(req);
  state.played.clear();
  state.progress.delete(paper.Id);
  state.played.add(paper.Id);
  state.progress.set(part2.Id, 600 * 1e7);
  await openItem(paper.Id);
  check('Nur Teil 1 gesehen: der Film gilt nicht als gesehen, weiter geht es in Teil 2', !(await pill()) && /^Fortsetzen ab 10:00/.test(await playAria()), `${await pill()} / ${await playAria()}`);
  await fetch('http://127.0.0.1:8097/__debug/delay?writes=hold', { method: 'POST' });
  await clickPlayed();
  await ctx.wait(200);
  check('Als gesehen markiert: sofort "Gesehen", und "Abspielen" beginnt wieder beim ersten Teil', (await pill()) && /^Abspielen/.test(await playAria()), `${await pill()} / ${await playAria()}`);
  await ctx.run(`document.querySelector('.detail [data-action="play"]').click()`);
  await waitFor(() => plays.length, 3000);
  check('...waehrend des Speicherns gestartet: Teil 1 von vorn', plays[0]?.itemId === paper.Id && plays[0]?.startTicks === 0, JSON.stringify(plays));
  await fetch('http://127.0.0.1:8097/__debug/delay?writes=0', { method: 'POST' });
  check('...beim Server sind beide Teile gesehen, die Stelle in Teil 2 ist fort', (await waitFor(() => both() === 'true,true', 4000)) && !state.progress.has(part2.Id), both());
  await ctx.wait(800);
  check('...und so bleibt es nach dem Nachladen', (await pill()) && /^Abspielen/.test(await playAria()), `${await pill()} / ${await playAria()}`);
  await ctx.capture(path.join(out, 'MP-07-gesehen.png'));
  // Teil 2 nimmt der Server nicht an: der Film ist weiter gesehen, mit Hinweis
  state.faults.played = { how: '500', left: 1 };
  await clickPlayed();
  const told = await waitPage(`[...document.querySelectorAll('.notice-cap.in')].some((t) => /nicht gespeichert/.test(t.textContent))`, 4000);
  await ctx.wait(600);
  check('Ein Teil wird nicht gespeichert: Hinweis, der Film steht wieder als gesehen da', told && (await pill()) && both() === 'true,true', `${told} / ${await pill()} / ${both()}`);
  await clickPlayed();
  check('Als ungesehen markiert: beide Teile', (await waitFor(() => both() === 'false,false', 4000)) && !(await pill()), both());

  // Kartenmenue: dieselbe Regel
  const cardMenu = async (id, label) => {
    await ctx.run(`location.hash = '#/home'`);
    await waitPage(`!!document.querySelector('.home .card[data-item-id="${id}"] .thumb')`, 9000);
    await ctx.wait(600);
    await ctx.run(`document.querySelector('.home .card[data-item-id="${id}"] .thumb').dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true }))`);
    await waitPage(`!!document.querySelector('.menu.open:not(.closing)')`, 2000);
    return pick(label);
  };
  state.progress.set(paper.Id, 300 * 1e7);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await ctx.wait(1500);
  check('Kartenmenue "Als gesehen markieren": beide Teile', (await cardMenu(paper.Id, 'Als gesehen markieren')) && (await waitFor(() => both() === 'true,true', 4000)), both());
  state.played.clear();
  state.progress.set(paper.Id, 300 * 1e7);
  state.progress.set(part2.Id, 600 * 1e7);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await ctx.wait(1500);
  check('Aus "Weiterschauen" entfernt: keine Stelle mehr, in keinem Teil', (await cardMenu(paper.Id, 'Aus „Weiterschauen“ entfernen')) && (await waitFor(() => !state.progress.has(paper.Id) && !state.progress.has(part2.Id), 4000)), `${state.progress.has(paper.Id)} / ${state.progress.has(part2.Id)}`);
  player.play = realPlay;

  // ---------- ohne Teile und Fassungen: wie bisher ----------
  state.variants = false;
  await openItem(paper.Id);
  await openMore();
  const plain = (await menuRows()).map((r) => r.label);
  check('Ohne Teile: kein Eintrag "Teil", Information ohne "Teile"', !plain.includes('Teil') && (await infoRow('Teile')) === null, plain.join(' | '));
  await escape();

  check('Keine Konsolenfehler im Player', errors.length === 0, errors.slice(0, 3).join(' | '));
  check('Keine Konsolenfehler auf der Seite', pageErrors.length === 0, pageErrors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
