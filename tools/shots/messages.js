// Alle Meldungen, Hinweise und Kennzeichen aus einer Familie (1.2.123, nach den Vorgaben der Apple-App), Mock-Server mit Seerr auf Port 8973:
//  - Kennzeichen: Zahl an "Anfragen" und Punkt am Profil im Rot von iOS, Masse, ein und mehrere Stellen, "99+", bei 0 nichts, in jedem Design und jeder Akzentfarbe
//  - Mitteilungen: je Mitteilung eine Karte (Rundung 22, Abstand 8, Plakat 46 x 69), Ungelesenes halbfett mit Punkt 8
//  - kurze Hinweise: eine Kapsel (Masse, Symbol, Lage), immer nur eine zugleich, geht nach vier Sekunden, Aktion als Knopf rechts, bleibt unter der Maus
//  - Update: dieselbe Kapsel, einmal je Version, wartet auf einen anderen Hinweis; danach nur Punkt am Profil und Zeile im Profilmenue
//  - "Seerr verbinden" unten rechts verdeckt die Seitenpunkte des Banners nicht
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/messages.js
const path = require('node:path');
const { server, SEERR } = require('../mock-server');

module.exports = async (ctx) => {
  let pass = 0;
  let fail = 0;
  const check = (name, ok, detail = '') => {
    if (ok) pass++;
    else fail++;
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const shot = (name) => ctx.capture(path.join(out, `ME-${name}.png`));
  const errors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level >= 3) errors.push(`${e.message} (${e.sourceId}:${e.lineNumber})`);
  });
  const PORT = 8973;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const waitFor = async (js, ms = 8000, step = 40) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(step);
    }
    return false;
  };
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' });
  const input = (ev) => ctx.win.webContents.sendInputEvent(ev);
  const RED = 'rgb(255, 66, 69)';

  ctx.win.setContentSize(1280, 800);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.hero-slide.active')`);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);

  // ---------- "Seerr verbinden" und die Seitenpunkte des Banners ----------
  const apart = (card) => `(() => { const t = document.querySelector('${card}')?.getBoundingClientRect(); const k = document.querySelector('.notice-cap.in')?.getBoundingClientRect(); const d = document.querySelector('.hero-dots')?.getBoundingClientRect(); if (!t || !d) return null; return { kapsel: !k || t.bottom <= k.top || t.left >= k.right, frei: d.right + 8 <= t.left || d.bottom + 8 <= t.top, tip: [Math.round(t.left), Math.round(t.top), Math.round(innerWidth - t.right), Math.round(innerHeight - t.bottom)], punkte: [Math.round(d.left), Math.round(d.right), Math.round(d.bottom)] }; })()`;
  for (const [w, height] of [[1280, 800], [1000, 700], [1600, 940], [1920, 1080]]) {
    ctx.win.setContentSize(w, height);
    await ctx.wait(700);
    const a = await ctx.run(apart('.seerr-tip'));
    check(`${w} x ${height}: "Seerr verbinden" steht unten rechts und laesst die Seitenpunkte des Banners frei`, !!a?.frei && Math.abs(a.tip[2] - 24) <= 1 && Math.abs(a.tip[3] - 24) <= 1, JSON.stringify(a));
    if (w === 1280) await shot('01-seerr-verbinden');
  }
  ctx.win.setContentSize(1280, 800);
  await ctx.run(`document.querySelector('.seerr-tip-close').click()`);
  await waitFor(`!document.querySelector('.seerr-tip')`, 2000);
  await ctx.wait(500);
  check('Geschlossen: die Seitenpunkte stehen wieder am rechten Rand', await ctx.run(`(() => { const d = document.querySelector('.hero-dots').getBoundingClientRect(); return innerWidth - d.right < 60; })()`));

  // ---------- Punkt am Profil und Mitteilungen ----------
  SEERR.permissions = 32; // anfragen, ohne Anfragen zu verwalten
  await debug('requests?count=3&open=3&by=1');
  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.nav-link .tab-badge')`, 9000);
  await ctx.run(`window.jc.notificationsSync({ force: true })`); // der erste Abgleich ist still
  check('Wer Anfragen nicht verwaltet, sieht keine Zahl', await ctx.run(`document.querySelector('.nav-link .tab-badge').hidden`));
  await debug('request?id=1&status=2');
  await debug('request?id=2&status=5');
  await debug('request?id=3&status=3');
  await ctx.run(`window.jc.notificationsSync({ force: true })`);
  const DOT = `document.querySelector('.tool.who .notice-dot')`;
  await waitFor(`${DOT} && !${DOT}.hidden`, 4000);
  const dot = await ctx.run(`(() => { const d = ${DOT}; const s = getComputedStyle(d); return { text: d.textContent, bg: s.backgroundColor, w: d.getBoundingClientRect().width }; })()`);
  check('Ungelesenes: am Profil nur ein Punkt im selben Rot, keine Zahl', dot.text === '' && dot.bg === RED && dot.w === 9, JSON.stringify(dot));
  const openMenu = async () => {
    await ctx.run(`document.querySelector('.tool.who').click()`);
    await waitFor(`!!document.querySelector('.menu.open:not(.closing)')`, 2000);
    await ctx.wait(450);
    return ctx.run(`Object.fromEntries([...document.querySelectorAll('.menu.open:not(.closing) .menu-item')].map((b) => [b.querySelector('.lbl').textContent, b.querySelector('.sub')?.textContent ?? '']))`);
  };
  const pick = (label) => ctx.run(`[...document.querySelectorAll('.menu.open:not(.closing) .menu-item')].find((b) => b.querySelector('.lbl').textContent === ${JSON.stringify(label)}).click()`);
  const menu = await openMenu();
  check('Im Profilmenue steht die Zahl in Worten: "Mitteilungen", "n neue"', /^\d+ neue$/.test(menu.Mitteilungen ?? ''), JSON.stringify(menu));
  await shot('02-profilmenue');
  await pick('Mitteilungen');
  await waitFor(`document.querySelectorAll('.notice-panel.open .notice-card').length >= 3`, 4000);
  await ctx.wait(600);
  const cards = await ctx.run(`(() => { const all = [...document.querySelectorAll('.notice-panel.open .notice-card')]; const r = all.map((c) => c.getBoundingClientRect()); const c = all[0]; const s = getComputedStyle(c); const p = c.querySelector('.notice-poster').getBoundingClientRect(); const u = all.find((x) => x.classList.contains('unread')); const d = u?.querySelector('.unread-dot'); const title = u?.querySelector('.notice-title span:last-child').getBoundingClientRect();
    return { n: all.length, radius: s.borderTopLeftRadius, bg: s.backgroundColor, gaps: r.slice(1).map((x, i) => Math.round((x.top - r[i].bottom) * 10) / 10), poster: [p.width, p.height].map((v) => Math.round(v * 10) / 10), weight: u && getComputedStyle(u.querySelector('.notice-title')).fontWeight, dot: d && [d.getBoundingClientRect().width, getComputedStyle(d).backgroundColor, d.getBoundingClientRect().right <= title.left], tag: c.querySelector('.notice-meta .tag')?.textContent, time: c.querySelector('time')?.textContent }; })()`);
  check('Mitteilungen: je eine Karte mit eigener Flaeche, Rundung 22, Abstand 8', cards.radius === '22px' && !/, 0\)$|transparent/.test(cards.bg) && cards.gaps.every((g) => g === 8), JSON.stringify(cards));
  check('...Plakat 46 x 69, Ungelesenes halbfett mit Punkt 8 davor im selben Rot, darunter Stand und Zeit', cards.poster.join() === '46,69' && Number(cards.weight) >= 600 && cards.dot?.[0] === 8 && cards.dot[1] === RED && cards.dot[2] && !!cards.tag && !!cards.time, JSON.stringify(cards));
  await shot('03-mitteilungen');
  input({ type: 'keyDown', keyCode: 'Escape' });
  await waitFor(`!document.querySelector('.notice-panel')`, 1500);

  // ---------- Zahl an "Anfragen" ----------
  SEERR.permissions = 16 | 32; // jetzt auch Anfragen verwalten
  await debug('requests?count=3&open=3&by=1');
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await waitFor(`document.querySelector('.nav-link .tab-badge')?.textContent === '3'`, 9000);
  const badge = () => ctx.run(`(() => { const b = document.querySelector('.nav-link .tab-badge'); if (!b || b.hidden) return null; const s = getComputedStyle(b); const r = b.getBoundingClientRect(); const a = b.closest('.nav-link'); const name = [...a.childNodes].filter((n) => n !== b).at(-1); const range = document.createRange(); range.selectNodeContents(name);
    return { text: b.textContent, w: Math.round(r.width * 10) / 10, h: Math.round(r.height * 10) / 10, bg: s.backgroundColor, fg: s.color, size: s.fontSize, weight: s.fontWeight, tabular: s.fontVariantNumeric, border: s.borderTopWidth, radius: s.borderTopLeftRadius, pad: [s.paddingLeft, s.paddingRight], hinter: r.left >= range.getBoundingClientRect().right }; })()`);
  const count = async (n) => {
    while (SEERR.requests.length && SEERR.requests.filter((r) => r.status === 1).length > n) SEERR.requests.find((r) => r.status === 1).status = 5;
    const open = SEERR.requests.filter((r) => r.status === 1).length;
    if (n > open) await debug(`requests?count=${n - open}&open=${n - open}&by=1`);
    await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`);
    const text = n > 99 ? '99+' : String(n);
    await waitFor(n ? `document.querySelector('.nav-link .tab-badge')?.textContent === '${text}'` : `document.querySelector('.nav-link .tab-badge')?.hidden === true`, 5000);
  };
  const one = await badge();
  check('Zahl an "Anfragen": Rot (255, 66, 69), weisse Ziffer 12 halbfett, gleich breite Ziffern, Kreis 18 ohne Rand, hinter dem Namen', one?.text === '3' && one.bg === RED && one.fg === 'rgb(255, 255, 255)' && one.size === '12px' && one.weight === '600' && /tabular-nums/.test(one.tabular) && one.w === 18 && one.h === 18 && one.border === '0px' && one.hinter, JSON.stringify(one));
  await count(12);
  const two = await badge();
  check('Zwei Stellen: Kapsel, 18 hoch, 5 Rand links und rechts', two?.text === '12' && two.h === 18 && two.w > 18 && two.pad.join() === '5px,5px' && parseFloat(two.radius) >= 9, JSON.stringify(two));
  await shot('04-zahl-anfragen');
  await count(120);
  check('Ueber 99 steht "99+"', (await badge())?.text === '99+', JSON.stringify(await badge()));
  await count(0);
  check('Bei 0 steht nichts da', (await badge()) === null);
  await count(4);

  // ---------- Kurze Hinweise ----------
  const hint = (text, opts = '{}') => ctx.run(`import('./js/ui.js').then((m) => { m.toast(${JSON.stringify(text)}, ${opts}); return true; })`);
  const hints = () => ctx.run(`[...document.querySelectorAll('.notice-cap.in')].map((c) => c.querySelector('.notice-cap-btn').getAttribute('aria-label'))`);
  const gone = () => waitFor(`!document.querySelector('.notice-cap')`, 7000);
  const look = () => ctx.run(`(() => { const c = document.querySelector('.notice-cap.in'); if (!c) return null; const r = c.getBoundingClientRect(); const b = c.querySelector('.notice-cap-btn'); const s = getComputedStyle(b); const i = c.querySelector('.notice-cap-icon'); const ir = i.getBoundingClientRect(); const g = i.querySelector('svg').getBoundingClientRect(); const x = c.querySelector('.notice-cap-text'); const a = c.querySelector('.notice-cap-action'); const ar = a?.getBoundingClientRect();
    return { w: Math.round(r.width), h: Math.round(r.height), radius: getComputedStyle(c).borderTopLeftRadius, unten: Math.round(innerHeight - r.bottom), mitte: Math.round(r.left + r.width / 2 - innerWidth / 2), innen: [s.paddingLeft, s.paddingRight], feld: [ir.width, ir.height], symbol: Math.round(g.width), gewicht: Number(getComputedStyle(x).fontWeight), ursprung: getComputedStyle(c).transformOrigin, knopf: a && { text: a.textContent, rechts: Math.round(r.right - ar.right), mitte: Math.abs(ar.top + ar.height / 2 - r.top - r.height / 2) <= 1 } }; })()`);
  await hint('Zu Favoriten hinzugefügt', `{ symbol: 'heart-fill' }`);
  const shownAt = Date.now();
  await waitFor(`!!document.querySelector('.notice-cap.in')`, 1500);
  await ctx.wait(500);
  const l1 = await look();
  check('Kurzer Hinweis: Kapsel ab 56 hoch, Rundung 28, Symbol 19 im Feld von 40, halbfett, innen links 8 und rechts 16', !!l1 && l1.h >= 56 && l1.h <= 58 && l1.radius === '28px' && l1.feld.join() === '40,40' && l1.symbol === 19 && l1.gewicht >= 600 && l1.innen.join() === '8px,16px', JSON.stringify(l1));
  check('...unten in der Mitte (24 vom Rand), so breit wie "Auf diesem Gerät fortsetzen", waechst aus der Unterkante', l1?.w === 460 && l1.unten === 24 && Math.abs(l1.mitte) <= 1 && Math.abs(parseFloat(l1.ursprung.split(' ')[1]) - l1.h) <= 1, JSON.stringify(l1));
  await shot('05-hinweis');
  await gone();
  const lived = Date.now() - shownAt;
  check('...geht nach vier Sekunden von selbst', lived >= 3900 && lived <= 5200, `${lived} ms`);
  // Zwei kurz hintereinander: der neue ersetzt den alten
  await hint('Als gesehen markiert');
  await ctx.wait(150);
  await hint('Der Favorit wurde nicht gespeichert. Server antwortet nicht.', `{ type: 'error', symbol: 'cloud-off' }`);
  await ctx.wait(400);
  check('Zwei Hinweise kurz hintereinander: es steht nur der neue da', JSON.stringify(await hints()) === JSON.stringify(['Der Favorit wurde nicht gespeichert. Server antwortet nicht.']) && (await ctx.run(`document.querySelectorAll('.notice-cap').length`)) === 1, JSON.stringify(await hints()));
  await shot('06-fehler');
  await ctx.run(`document.querySelector('.notice-cap-btn').click()`);
  check('Ein Klick blendet den Hinweis sofort aus', await waitFor(`!document.querySelector('.notice-cap')`, 1000));
  // Aktion: Knopf rechts; unter der Maus bleibt die Kapsel stehen
  await hint('Seerr-Anmeldung abgelaufen', `{ type: 'error', action: { label: 'Einstellungen', run: () => { window.__ran = (window.__ran ?? 0) + 1; } } }`);
  await waitFor(`!!document.querySelector('.notice-cap.in .notice-cap-action')`, 1500);
  await ctx.wait(500);
  const l2 = await look();
  // "Neu verfuegbar" steht seit der gelieferten Anfrage unten rechts und weicht der Kapsel nach oben aus
  const a2 = await ctx.run(apart('.avail-hint:not([hidden]) .avail-card'));
  check('"Neu verfuegbar" laesst Kapsel und Seitenpunkte frei', !!a2?.frei && a2.kapsel, JSON.stringify(a2));
  check('Mit Aktion: ein Knopf rechts in der Kapsel, mittig, die Kapsel bleibt 56 hoch', !!l2?.knopf && l2.knopf.text === 'Einstellungen' && l2.knopf.rechts <= 14 && l2.knopf.mitte && l2.h <= 58, JSON.stringify(l2));
  await shot('07-aktion');
  const at = await ctx.run(`(() => { const r = document.querySelector('.notice-cap-action').getBoundingClientRect(); return { x: Math.round(r.left + r.width / 2), y: Math.round(r.top + r.height / 2) }; })()`);
  input({ type: 'mouseMove', x: at.x - 30, y: at.y });
  input({ type: 'mouseMove', x: at.x, y: at.y });
  await ctx.wait(4600);
  const held = (await hints()).length === 1;
  input({ type: 'mouseDown', x: at.x, y: at.y, button: 'left', clickCount: 1 });
  input({ type: 'mouseUp', x: at.x, y: at.y, button: 'left', clickCount: 1 });
  check('...unter der Maus geht sie nicht weg; der Knopf loest die Aktion einmal aus und schliesst sie', held && (await waitFor(`!document.querySelector('.notice-cap')`, 1500)) && (await ctx.run(`window.__ran`)) === 1, JSON.stringify({ held, ran: await ctx.run(`window.__ran`) }));
  input({ type: 'mouseMove', x: 10, y: 400 });
  // Ein langer Satz bricht um, nichts steht ueber
  await hint('Auf einem Gerät sind höchstens 4 Profile möglich. Um ein weiteres hinzuzufügen, entferne zuerst eines.', `{ type: 'error' }`);
  await waitFor(`!!document.querySelector('.notice-cap.in')`, 1500);
  await ctx.wait(400);
  check('Ein langer Satz bricht in der Kapsel um, nichts ragt heraus', await ctx.run(`(() => { const c = document.querySelector('.notice-cap.in').getBoundingClientRect(); const x = document.querySelector('.notice-cap-text'); const r = document.createRange(); r.selectNodeContents(x); const t = r.getBoundingClientRect(); return t.left > c.left && t.right <= c.right - 14 && t.top > c.top && t.bottom < c.bottom && t.height > 30 && Math.round(innerHeight - c.bottom) === 24; })()`));

  // ---------- Update: dieselbe Kapsel, wartet auf den Hinweis davor ----------
  const publish = (version, extra = {}) => ctx.updater._publish({ status: 'available', version, size: 128e6, notes: 'Neu: einheitliche Meldungen', date: '2026-12-24T10:00:00Z', ...extra });
  publish('9.0.1');
  await ctx.wait(600);
  check('Ein gefundenes Update wartet, solange ein anderer Hinweis steht', !(await hints()).some((x) => /9\.0\.1/.test(x)) && (await hints()).length === 1, JSON.stringify(await hints()));
  const came = await waitFor(`document.querySelector('.notice-cap.in .notice-cap-btn')?.getAttribute('aria-label') === 'Version 9.0.1 ist verfügbar'`, 7000);
  await ctx.wait(500);
  const l3 = await look();
  check('...und kommt danach in derselben Kapsel, mit dem Knopf "Anzeigen"', came && l3?.w === 460 && l3.h <= 58 && l3.knopf?.text === 'Anzeigen', JSON.stringify(l3));
  await shot('08-update');
  const green = await ctx.run(`(() => { const b = document.querySelector('.tool.who'); const s = getComputedStyle(b, '::after'); return { an: b.classList.contains('has-update'), bg: s.backgroundColor, w: s.width }; })()`);
  check('Daneben nur ein kleiner Punkt am Profil, kein zweiter Hinweis unter der Leiste', green.an && green.w === '9px' && (await ctx.run(`document.querySelectorAll('.topbar .navpill a, .topbar .toolpill > *').length === document.querySelectorAll('.topbar .nav-link').length + document.querySelectorAll('.topbar .tool').length`)), JSON.stringify(green));
  await gone();
  publish('9.0.1', { status: 'downloading', received: 10 });
  publish('9.0.1');
  await ctx.wait(700);
  check('Einmal je Version: derselbe Fund meldet sich nicht wieder', (await hints()).length === 0, JSON.stringify(await hints()));
  const menu2 = await openMenu();
  check('Im Profilmenue steht das Update bei "Einstellungen", kein eigener Eintrag', menu2.Einstellungen === 'Update 9.0.1 verfügbar' && JSON.stringify(Object.keys(menu2)) === JSON.stringify(Object.keys(menu)), JSON.stringify(menu2));
  await shot('09-profilmenue-update');
  await pick('Einstellungen');
  check('...und fuehrt gleich zur Info-Seite mit dem Update', await waitFor(`location.hash === '#/settings/about' && /9\\.0\\.1/.test(document.querySelector('.settings-panel')?.textContent ?? '')`, 5000), await ctx.run('location.hash'));
  ctx.updater._publish({ status: 'none' });
  await ctx.run(`location.hash = '#/home'`);
  await waitFor(`!!document.querySelector('.hero-slide.active')`);
  check('Ohne Update kein Punkt', await ctx.run(`!document.querySelector('.has-update')`));

  // ---------- Kennzeichen in jedem Design und jeder Akzentfarbe gleich ----------
  const seen = [];
  for (const theme of ['midnight', 'graphite', 'amoled', 'midnightBlue']) {
    await ctx.run(`document.documentElement.dataset.theme = '${theme}'; document.documentElement.style.setProperty('--accent', '#2f9e44')`);
    await ctx.wait(60);
    const b = await badge();
    seen.push(`${b?.bg}/${b?.fg}/${await ctx.run(`getComputedStyle(${DOT}).backgroundColor`)}`);
  }
  check('Rot und Weiss der Kennzeichen sind in jedem Design und bei jeder Akzentfarbe gleich', seen.every((x) => x === `${RED}/rgb(255, 255, 255)/${RED}`), seen.join(' | '));

  check('Keine Fehler in der Konsole', errors.filter((m) => !/Failed to load resource|ERR_/.test(m)).length === 0, errors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
