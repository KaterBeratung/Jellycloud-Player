// Einstellungen wie die Apple-App (Plan P23, 3.11, B2; JC_DEV=1, JC_FAKE_MPV=1): Bereiche in der Reihenfolge der Apple-App (Konto zuerst), ein
// Hinweis je Untertitelmodus, und was im gewaehlten Zusammenhang nicht wirkt, steht ausgeschaltet da und der Hinweis sagt warum (Untertitelsprache,
// Trailer, Pausenbildschirm, Bitratengrenze, WASAPI exklusiv, minimiert starten); Unteroptionen des Banners stehen nur mit Banner da.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/settings-rules.js
const path = require('node:path');
const { server } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const errors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level === 'warning' || e.level >= 2) errors.push(`[${e.level}] ${e.message} (${e.sourceId}:${e.lineNumber})`);
  });
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  await ctx.wait(500);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  const waitFor = async (js, ms = 6000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(100);
    }
    return false;
  };
  const open = async (section) => {
    await ctx.run(`location.hash = '#/settings/about'`);
    await waitFor(`!!document.querySelector('.snav.on[href="#/settings/about"]')`);
    await ctx.run(`location.hash = '#/settings/${section}'`);
    await waitFor(`!!document.querySelector('.snav.on[href="#/settings/${section}"]')`);
    await ctx.wait(400);
  };
  const row = (label) => `[...document.querySelectorAll('.setting')].find((s) => s.querySelector('.setting-label')?.textContent === ${JSON.stringify(label)})`;
  const state = (label) =>
    ctx.run(`(() => { const r = ${row(label)}; if (!r) return null; const c = r.querySelector('.setting-control button, .setting-control input'); return { off: r.classList.contains('is-off'), disabled: !!c?.disabled, hidden: r.hidden || r.offsetParent === null, foot: r.closest('.settings-block')?.querySelector('.group-foot:not([hidden])')?.textContent ?? '' }; })()`);
  const clickSwitch = (label) => ctx.run(`${row(label)}?.querySelector('button.switch')?.click()`);
  const set = (patch) => ctx.run(`window.jc.setSettings(${JSON.stringify(patch)})`);

  // ---------- Reihenfolge der Bereiche ----------
  await ctx.run(`location.hash = '#/settings'`);
  await waitFor(`!!document.querySelector('.snav.on')`);
  const nav = await ctx.run(`({ order: [...document.querySelectorAll('.settings-nav .snav')].map((a) => a.getAttribute('href').split('/').pop()), active: document.querySelector('.snav.on')?.getAttribute('href') })`);
  check(
    'Bereiche in der Reihenfolge der Apple-App (Konto; Player = Wiedergabe, Untertitel, Netzwerk; Erscheinungsbild, Startseite, Mediatheken; Seerr, Mitteilungen; Info), Windows-eigene dazwischen',
    JSON.stringify(nav.order) === JSON.stringify(['account', 'behavior', 'subtitles', 'network', 'video', 'audio', 'appearance', 'home', 'libraries', 'seerr', 'notifications', 'discord', 'general', 'about']),
    nav.order.join(' ')
  );
  check('Ohne Bereich in der Adresse ist das Konto offen (der erste Bereich)', nav.active === '#/settings/account', nav.active);

  // ---------- Leiste der Bereiche: steht still, waehrend der Bereich wechselt, und rollt im niedrigen Fenster fuer sich ----------
  const size = ctx.win.getContentSize();
  ctx.win.setContentSize(1280, 672); // 1920 x 1080 bei 150 %, ohne die Taskleiste
  await ctx.wait(500);
  // Was auftritt, haelt das Ereignis fest: bis hier gemessen wird, kann die Bewegung laengst zu Ende sein
  await ctx.reducedMotion(false);
  await ctx.run(`(() => { window.entered = []; document.addEventListener('animationstart', (e) => { if (e.animationName === 'page-in') window.entered.push(e.target.className); }); })()`);
  const bar = () =>
    ctx.run(`(() => {
      const nav = document.querySelector('.settings-nav');
      const on = nav.querySelector('.snav.on');
      const box = nav.getBoundingClientRect();
      const r = on.getBoundingClientRect();
      return { same: nav.dataset.same === '1' && document.querySelector('.page-title').dataset.same === '1', on: on.getAttribute('href').split('/').pop(), current: on.getAttribute('aria-current'), focus: document.activeElement === on, seen: r.top >= box.top + 6 && r.bottom <= Math.min(box.bottom, innerHeight) - 22, rolls: nav.scrollHeight > nav.clientHeight, panels: document.querySelectorAll('.settings-panel').length, entered: window.entered };
    })()`);
  const pick = async (section) => {
    await ctx.run(`(() => { window.entered = []; const a = document.querySelector('.snav[href="#/settings/${section}"]'); a.focus(); a.click(); })()`);
    await waitFor(`!!document.querySelector('.snav.on[href="#/settings/${section}"]')`);
    await waitFor(`window.entered.length > 0`, 2000);
    await ctx.wait(200); // auch eine zweite Bewegung waere jetzt da
    return bar();
  };
  await ctx.run(`document.querySelectorAll('.settings-nav, .page-title').forEach((e) => (e.dataset.same = '1'))`);
  const b1 = await pick('audio');
  check('Anderer Bereich: Titel und Leiste stehen still, nur der Bereich tritt auf; der Fokus bleibt auf dem Eintrag', b1.same && b1.on === 'audio' && b1.current === 'page' && b1.focus && b1.panels === 1 && JSON.stringify(b1.entered) === '["settings-panel"]', JSON.stringify(b1));
  const b2 = await pick('about');
  check('Niedriges Fenster (1280 x 672): die Leiste rollt fuer sich, der letzte Eintrag steht ganz im Bild', b2.same && b2.rolls && b2.seen, JSON.stringify(b2));
  await ctx.wait(600);
  await ctx.capture(path.join(out, 'SR-leiste-niedrig.png'));
  await ctx.run(`location.hash = '#/search'`);
  await waitFor(`!document.querySelector('.settings-nav')`);
  await ctx.run(`location.hash = '#/settings/general'`);
  await waitFor(`!!document.querySelector('.snav.on')`);
  await ctx.wait(700); // Auftritt der Seite
  const b3 = await bar();
  check('...ein tiefer Bereich, frisch geoeffnet: sein Eintrag steht im Bild', !b3.same && b3.on === 'general' && b3.seen, JSON.stringify(b3));
  ctx.win.setContentSize(...size);
  await ctx.wait(500);

  // ---------- Untertitel: Hinweis je Modus, Sprache nur wo sie wirkt ----------
  await set({ player: { subtitleMode: 'server' } });
  await open('subtitles');
  const s1 = await state('Untertitelsprache');
  check('"Vorgabe des Servers": Untertitelsprache ausgeschaltet, der Hinweis sagt, dass Jellyfin waehlt und wo man die Sprache einstellt', s1?.off && s1.disabled && /Jellyfin nach den Untertitel-Einstellungen/.test(s1.foot) && /Einstellungen\u00A0› Untertitel/.test(s1.foot), JSON.stringify(s1));
  await ctx.capture(path.join(out, 'SR-untertitel-server.png'));
  await ctx.run(`${row('Untertitelsprache')}?.querySelector('button')?.click()`);
  await ctx.wait(300);
  check('...die ausgeschaltete Zeile nimmt nichts an (kein Menue)', (await ctx.run(`!document.querySelector('.menu.open')`)) === true);
  const pickMode = async (name) => {
    await ctx.run(`${row('Untertitel-Modus')}?.querySelector('button')?.click()`);
    await waitFor(`!!document.querySelector('.menu.open')`, 2000);
    await ctx.run(`[...document.querySelectorAll('.menu.open .menu-item')].find((b) => b.textContent.trim().startsWith(${JSON.stringify(name)}))?.click()`);
    await waitFor(`!document.querySelector('.menu.open')`, 2000);
    await ctx.wait(200);
  };
  await pickMode('Immer');
  const s2 = await state('Untertitelsprache');
  check('"Immer": Untertitelsprache bedienbar, der Hinweis beschreibt den Modus ohne Grund zum Ausschalten', s2 && !s2.off && !s2.disabled && /Immer Untertitel in der gewählten Untertitelsprache/.test(s2.foot) && !/gilt hier nicht/.test(s2.foot), JSON.stringify(s2));
  check('...gespeichert', await waitFor(`window.jc.getState().then((s) => s.settings.player.subtitleMode === 'always')`, 3000));
  await pickMode('Aus');
  const s3 = await state('Untertitelsprache');
  check('"Aus": Untertitelsprache ausgeschaltet, "Ohne Untertitel gilt auch keine Untertitelsprache."', s3?.off && s3.disabled && /Ohne Untertitel gilt auch keine Untertitelsprache/.test(s3.foot), JSON.stringify(s3));
  await set({ player: { subtitleMode: 'server' } });

  // ---------- Ueberspringen (P22, E-P8): "Automatisch springen" nur, wenn ein Abschnitt auf "Automatisch" steht ----------
  await open('behavior');
  const k1 = await state('Automatisch springen');
  check('Standard (nichts auf "Automatisch"): "Automatisch springen" ausgeschaltet, mit Satz', k1?.off && k1.disabled && /gilt nur für Abschnitte auf „Automatisch“/.test(k1.foot), JSON.stringify(k1));
  const pickSeg = (label, text) => ctx.run(`[...(${row(label)}?.querySelectorAll('.seg') ?? [])].find((b) => b.textContent.trim() === ${JSON.stringify(text)})?.click()`);
  await pickSeg('Intro', 'Automatisch');
  await ctx.wait(300);
  const k2 = await state('Automatisch springen');
  check('Intro "Automatisch": "Automatisch springen" bedienbar, ohne den Satz', k2 && !k2.off && !k2.disabled && !/gilt nur für Abschnitte/.test(k2.foot), JSON.stringify(k2));
  await pickSeg('Intro', 'Knopf zeigen');
  await ctx.wait(300);

  // ---------- Trailer und Pausenbildschirm (umgeschaltet wie vom Nutzer: setSettings ginge am Zustand der Oberflaeche vorbei) ----------
  await clickSwitch('Trailer automatisch abspielen');
  await clickSwitch('Pausenbildschirm zeigen');
  await ctx.wait(300);
  const tr = await ctx.run(`(() => { const block = ${row('Trailer automatisch abspielen')}?.closest('.settings-block'); const rows = [...(block?.querySelectorAll('.setting') ?? [])].slice(1); return { n: rows.length, off: rows.filter((r) => r.classList.contains('is-off')).length, foot: block?.querySelector('.group-foot:not([hidden])')?.textContent ?? '' }; })()`);
  check('Trailer aus: die uebrigen Trailer-Zeilen sind ausgeschaltet, der Hinweis sagt warum', tr.n >= 6 && tr.off === tr.n && /gelten nur, wenn „Trailer automatisch abspielen“ an ist/.test(tr.foot), JSON.stringify(tr));
  await clickSwitch('Trailer automatisch abspielen');
  await ctx.wait(300);
  const tr2 = await ctx.run(`(() => { const block = ${row('Trailer automatisch abspielen')}?.closest('.settings-block'); const rows = [...block.querySelectorAll('.setting')].slice(1); return { off: rows.filter((r) => r.classList.contains('is-off')).length, foot: block.querySelector('.group-foot:not([hidden])')?.textContent ?? '' }; })()`);
  check('...eingeschaltet: alle bedienbar, kein Hinweis', tr2.off === 0 && tr2.foot === '', JSON.stringify(tr2));
  const p1 = await state('Anzeigen nach');
  check('Pausenbildschirm aus: "Anzeigen nach" ausgeschaltet, mit Satz', p1?.off && p1.disabled && /gilt nur, wenn „Pausenbildschirm zeigen“ an ist/.test(p1.foot), JSON.stringify(p1));
  await clickSwitch('Pausenbildschirm zeigen');
  await ctx.wait(300);
  const p2 = await state('Anzeigen nach');
  check('...eingeschaltet: bedienbar', p2 && !p2.off && !p2.disabled && p2.foot === '', JSON.stringify(p2));
  await ctx.capture(path.join(out, 'SR-wiedergabe.png'));
  check('Gespeichert: Trailer und Pausenbildschirm wieder an', await waitFor(`window.jc.getState().then((s) => s.settings.trailer.autoplay === true && s.settings.player.pauseScreen === true)`, 3000));

  // ---------- Netzwerk, Ton, Allgemein (Passthrough und Autostart sind im Standard aus) ----------
  await open('network');
  await clickSwitch('Transcoding erlauben');
  await ctx.wait(300);
  const q1 = await state('Bitratengrenze');
  check('Ohne "Transcoding erlauben": Bitratengrenze ausgeschaltet, mit Satz', q1?.off && q1.disabled && /die Bitratengrenze gilt dann nicht/.test(q1.foot), JSON.stringify(q1));
  await clickSwitch('Transcoding erlauben');
  await ctx.wait(300);
  const q2 = await state('Bitratengrenze');
  check('...mit Transcoding: bedienbar', q2 && !q2.off && !q2.disabled, JSON.stringify(q2));
  // Stufen und Namen wie im Player (seit 1.2.125); eine gespeicherte 10 aus einer frueheren Version steht dabei, solange sie gewaehlt ist
  const STEPS = ['Automatisch', '4K · 40 Mbit/s', '1080p hoch · 20 Mbit/s', '1080p · 8 Mbit/s', '720p · 4 Mbit/s', '480p · 2 Mbit/s'];
  const limitButton = `${row('Bitratengrenze')}?.querySelector('.setting-control button')`;
  const limitMenu = async () => {
    await ctx.run(`${limitButton}.click()`);
    await waitFor(`!!document.querySelector('.menu .lbl')`);
    await ctx.wait(300);
    return ctx.run(`[...document.querySelectorAll('.menu .lbl')].map((e) => e.textContent)`);
  };
  await set({ player: { maxBitrateMbps: 10 } });
  ctx.win.webContents.reload(); // wie ein Start mit der gespeicherten 10
  await ctx.wait(500);
  await waitFor(`!!document.querySelector('.snav.on')`, 15000);
  await open('network');
  const old = { value: await ctx.run(`${limitButton}?.textContent.trim()`), menu: await limitMenu() };
  check('Bitratengrenze: gespeicherte 10 steht da, sonst die Stufen des Players', old.value === '10 Mbit/s' && JSON.stringify(old.menu) === JSON.stringify([...STEPS.slice(0, 3), '10 Mbit/s', ...STEPS.slice(3)]), JSON.stringify(old));
  await ctx.capture(path.join(out, 'SR-bitratengrenze.png'));
  await ctx.run(`[...document.querySelectorAll('.menu .lbl')].find((e) => e.textContent === '1080p · 8 Mbit/s').closest('button').click()`);
  check('...andere Wahl gespeichert', await waitFor(`window.jc.getState().then((s) => s.settings.player.maxBitrateMbps === 8)`, 3000));
  await ctx.wait(400);
  const next = { value: await ctx.run(`${limitButton}?.textContent.trim()`), menu: await limitMenu() };
  check('...danach ist die 10 aus der Liste weg', next.value === '1080p · 8 Mbit/s' && JSON.stringify(next.menu) === JSON.stringify(STEPS), JSON.stringify(next));
  await ctx.capture(path.join(out, 'SR-bitratengrenze-danach.png'));
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await ctx.wait(300);
  await open('audio');
  const a1 = await state('WASAPI exklusiv');
  check('Ohne Passthrough: "WASAPI exklusiv" ausgeschaltet, mit Satz', a1?.off && a1.disabled && /gilt nur mit „Audio-Passthrough“/.test(a1.foot), JSON.stringify(a1));
  await clickSwitch('Audio-Passthrough');
  await ctx.wait(300);
  const a2 = await state('WASAPI exklusiv');
  check('...mit Passthrough: bedienbar', a2 && !a2.off && !a2.disabled && a2.foot === '', JSON.stringify(a2));
  await clickSwitch('Audio-Passthrough');
  await open('general');
  const g1 = await state('Minimiert starten');
  check('Ohne "Mit Windows starten": "Minimiert starten" ausgeschaltet, mit Satz', g1?.off && g1.disabled && /gilt nur, wenn „Mit Windows starten“ an ist/.test(g1.foot), JSON.stringify(g1));

  // ---------- Aufbewahrung der Protokolle und Datenschutz (Apple Build 111 und 101, seit 1.2.45) ----------
  const keep = () => ctx.run(`(() => { const r = ${row('Protokolle aufbewahren')}; return r ? { labels: [...r.querySelectorAll('.seg')].map((b) => b.textContent), on: r.querySelector('.seg.on')?.textContent ?? '' } : null; })()`);
  const keep1 = await keep();
  check('"Protokolle aufbewahren": 1 Tag, 7, 14, 30 Tage, Standard 7', JSON.stringify(keep1) === JSON.stringify({ labels: ['1 Tag', '7 Tage', '14 Tage', '30 Tage'], on: '7 Tage' }), JSON.stringify(keep1));
  await ctx.run(`[...${row('Protokolle aufbewahren')}.querySelectorAll('.seg')].find((b) => b.textContent === '14 Tage').click()`);
  check('...gewaehlt und gespeichert', await waitFor(`window.jc.getState().then((s) => s.settings.general.logRetentionDays === 14)`, 3000));
  await ctx.run(`${row('Protokolle aufbewahren')}.scrollIntoView({ block: 'center' })`);
  await ctx.wait(400);
  await ctx.capture(path.join(out, 'settings-general-logs.png'));
  await set({ general: { logRetentionDays: 7 } });
  await open('about');
  const privacy = await ctx.run(`(() => { const b = [...document.querySelectorAll('.settings-panel .link-row')].find((x) => /Datenschutz/.test(x.textContent)); return b ? { text: b.querySelector('.link-row-label').textContent, visible: b.offsetParent !== null } : null; })()`);
  check('Info: Link "Datenschutzerklärung"', privacy?.text === 'Datenschutzerklärung' && privacy.visible, JSON.stringify(privacy));
  await ctx.capture(path.join(out, 'settings-about-privacy.png'));

  // ---------- Startseite: Unteroptionen nur mit Banner ----------
  await open('home');
  const h1 = await ctx.run(`({ auto: !!${row('Banner wechselt automatisch')} && ${row('Banner wechselt automatisch')}.offsetParent !== null, slides: !!${row('Folien im Banner')} && ${row('Folien im Banner')}.offsetParent !== null })`);
  check('Banner an: "Banner wechselt automatisch" und "Folien im Banner" stehen da', h1.auto && h1.slides, JSON.stringify(h1));
  await clickSwitch('Banner anzeigen');
  await ctx.wait(300);
  const h2 = await ctx.run(`({ auto: ${row('Banner wechselt automatisch')}?.offsetParent !== null, slides: ${row('Folien im Banner')}?.offsetParent !== null })`);
  check('Banner aus: beide Unteroptionen verschwinden (wie "Folien" in der Apple-App)', !h2.auto && !h2.slides, JSON.stringify(h2));
  await clickSwitch('Banner anzeigen');
  await ctx.wait(300);
  check('Banner wieder an: gespeichert, Unteroptionen wieder da', (await waitFor(`window.jc.getState().then((s) => s.settings.home.hero === true)`, 3000)) && (await ctx.run(`${row('Folien im Banner')}?.offsetParent !== null`)) === true);

  // ---------- Alles zuruecksetzen: auch die Tonausgabe, nach der die Seiten die Tonspur nennen ----------
  const audioOut = `import('./js/state.js').then((m) => JSON.stringify(m.state.audioOut))`;
  await open('audio');
  const automatic = await ctx.run(audioOut);
  await pickSeg('Kanäle', '7.1');
  const chosen = await waitFor(`${audioOut}.then((s) => JSON.parse(s).outChannels === 8)`, 3000);
  await open('general');
  await ctx.run(`${row('Alle Einstellungen zurücksetzen')}.querySelector('button').click()`);
  await waitFor(`!!document.querySelector('.mdl')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.mdl .btn')].find((b) => b.textContent === 'Zurücksetzen').click()`);
  const reset = await waitFor(`/Einstellungen zurückgesetzt/.test(document.querySelector('.notice-cap.in')?.textContent ?? '')`, 5000);
  check('Alle Einstellungen zuruecksetzen: die gewaehlte Tonausgabe (7.1) gilt nicht mehr, auch nicht fuer die Seiten', chosen && reset && (await waitFor(`${audioOut}.then((s) => s === ${JSON.stringify(automatic)})`, 3000)), `${automatic} -> ${await ctx.run(audioOut)}`);

  check('Keine Konsolenfehler oder -warnungen', errors.length === 0, errors.slice(0, 4).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
