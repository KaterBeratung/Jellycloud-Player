// Tabulatortaste (seit 1.2.128), mit echten Tasten: was den Fokus bekommt, steht ganz im Bild. Der Browser selbst rollt nur zu dem, was ganz ausserhalb liegt.
//  - Startseite: jede Karte einer langen Reihe ganz im Fenster, vor und zurueck; geblaettert wird an Kartenkanten (nicht bei jeder Karte), die Reihe steht
//    samt Ueberschrift unter der Kopfleiste und ueber dem unteren Rand
//  - ein Klick und ein Fokus, den die App selbst setzt, bewegen nichts
//  - Reiterzeile der Staffeln: frei von den Pfeilen; Mediathek und Einstellungen (kleines Fenster): jedes Bedienelement ganz im Bild
//  - Mitteilungen als Dropdown: die Pfeiltasten holen auch eine angeschnittene Zeile ganz herein
//  - nichts verschiebt den Inhalt einer Flaeche, die nicht rollen darf (overflow: hidden)
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/tab-focus.js
const { server, items, children, add, state: mock, SEERR } = require('../mock-server');

module.exports = async (ctx) => {
  let pass = 0;
  let fail = 0;
  const check = (name, ok, detail = '') => {
    if (ok) pass++;
    else fail++;
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const consoleErrors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level >= 3) consoleErrors.push(`${e.message} (${e.sourceId}:${e.lineNumber})`);
  });
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });
  const BASE = `http://127.0.0.1:${server.address().port}`;

  // Serie mit 24 Staffeln: die Reiterzeile ist breiter als das Fenster
  const model = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'Harbor Lights');
  const modelSeason = items.get(children.get(model.Id)[0]);
  const hex = (n) => (0xa220000 + n).toString(16).padStart(32, '0');
  const show = { ...model, Id: hex(0), Name: 'Nordlicht' };
  add(show);
  for (let i = 1; i <= 24; i++) add({ ...modelSeason, Id: hex(i * 16), Name: `Staffel ${i}`, IndexNumber: i, SeriesId: show.Id, SeriesName: show.Name, ParentId: show.Id }, show.Id);

  const waitFor = async (js, ms = 9000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(60);
    }
    return false;
  };
  const size = async (w, height) => {
    ctx.win.setContentSize(w, height);
    await waitFor(`innerWidth === ${w} && innerHeight === ${height}`);
    await ctx.wait(300);
  };
  await size(1280, 800);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'})`);
  // Kein Trailer und kein Weiterschalten des Banners: nichts bewegt die Seite waehrend der Messung
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false }, appearance: { heroAutoplay: false } })`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await waitFor(`document.querySelectorAll('.home .rows .row:not(.skeleton) .scroller').length > 2`, 15000);
  await ctx.wait(1200);

  const wc = ctx.win.webContents;
  const press = async (keyCode, modifiers = []) => {
    wc.sendInputEvent({ type: 'keyDown', keyCode, modifiers });
    wc.sendInputEvent({ type: 'keyUp', keyCode, modifiers });
    // Bis nichts mehr rollt: zwei Messungen im Abstand von 90 ms mit demselben Stand
    await ctx.wait(60);
    const still = `(() => { const now = [...document.querySelectorAll('#view, .scroller, .season-tabs, .panel, .panel *')].map((e) => e.scrollLeft + ':' + e.scrollTop).join(); const same = now === window.__was; window.__was = now; return same; })()`;
    await ctx.run('void (window.__was = null)');
    for (let i = 0; i < 25 && !(await ctx.run(still)); i++) await ctx.wait(90);
  };
  /** Das Element im Fokus: seine Kanten, der Versatz seiner Reihe, ihr oberer Rand mit Ueberschrift, die Unterkante der Kopfleiste. */
  const state = () =>
    ctx.run(`(() => {
      const a = document.activeElement;
      const r = a.getBoundingClientRect();
      const s = a.closest('.scroller, .season-tabs');
      const card = s && [...s.children].find((c) => c.contains(a));
      const row = a.closest('.row')?.getBoundingClientRect();
      const box = card ? { left: s.getBoundingClientRect().left + card.offsetLeft - (s.firstElementChild.offsetParent === s ? 0 : s.offsetLeft) - s.scrollLeft, width: card.offsetWidth } : { left: r.left, width: r.width };
      return {
        what: (a.getAttribute('aria-label') || a.textContent || a.className).trim().slice(0, 28), inView: !!a.closest('#view'),
        left: Math.round(box.left), right: Math.round(box.left + box.width), top: Math.round(r.top), bottom: Math.round(r.bottom), rowTop: row ? Math.round(row.top) : null, rowBottom: row ? Math.round(row.bottom) : null,
        scroll: s ? Math.round(s.scrollLeft) : null, row: s ? [...document.querySelectorAll('.scroller, .season-tabs')].indexOf(s) : -1, view: Math.round(document.querySelector('#view').scrollTop),
        bar: Math.round(document.querySelector('.topbar').getBoundingClientRect().bottom), w: innerWidth, h: innerHeight
      };
    })()`);
  const inWindow = (s) => s.left >= -1 && s.right <= s.w + 1 && s.top >= s.bar - 1 && s.bottom <= s.h + 1;
  const say = (s) => `${s.what}: ${s.left}..${s.right} x ${s.top}..${s.bottom}`;
  /** Flaechen, die nicht rollen duerfen und doch verschoben sind. */
  const shifted = () =>
    ctx.run(`[document.documentElement, ...document.querySelectorAll('body, body *')].filter((e) => (e.scrollTop || e.scrollLeft) && [getComputedStyle(e).overflowX, getComputedStyle(e).overflowY].every((o) => o === 'hidden' || o === 'clip' || o === 'visible')).map((e) => e.className || e.tagName)`);

  // ---- Startseite: eine lange Reihe, die unten angeschnitten beginnt
  await ctx.run(`(() => {
    const view = document.querySelector('#view');
    const s = [...document.querySelectorAll('.home .row .scroller')].find((x) => x.scrollWidth > x.clientWidth + 600);
    const row = s.closest('.row');
    view.scrollTop += row.getBoundingClientRect().bottom - innerHeight - 90;
    s.querySelector('a.card, .card a').focus({ preventScroll: true });
  })()`);
  await ctx.wait(400);
  const start = await state();
  check('App-Fokus: eine unten angeschnittene Reihe bleibt, wo sie ist', start.rowBottom > start.h, `Reihe ${start.rowTop}..${start.rowBottom}, Fenster ${start.h}`);
  const count = await ctx.run(`document.activeElement.closest('.scroller').children.length`);
  const forward = [];
  for (let i = 1; i < count * 2; i++) {
    await press('Tab');
    const s = await state();
    if (s.row !== start.row) break;
    forward.push(s);
  }
  const cut = forward.filter((s) => !inWindow(s));
  check('Vorwaerts: jede Karte der Reihe steht ganz im Fenster', forward.length >= count - 1 && !cut.length, cut.length ? cut.slice(0, 3).map(say).join(' | ') : `${forward.length} Schritte, ${count} Karten`);
  const offsets = new Set(forward.map((s) => s.scroll));
  check('Geblaettert, nicht bei jeder Karte gerueckt', offsets.size > 1 && offsets.size <= Math.ceil(count / 4) + 1, [...offsets].join(', '));
  const rowCut = forward.filter((s) => s.rowTop < s.bar - 1 || s.rowBottom > s.h + 1);
  check('Die Reihe steht samt Ueberschrift im Bild', !rowCut.length, rowCut.length ? `${rowCut[0].rowTop}..${rowCut[0].rowBottom}` : `${forward[0]?.rowTop}..${forward[0]?.rowBottom}`);

  // Zurueck: von der letzten Karte bis zur ersten, die Seite so weit gerollt, dass die Ueberschrift unter der Kopfleiste liegt
  await ctx.run(`(() => {
    const view = document.querySelector('#view');
    const s = document.querySelectorAll('.scroller, .season-tabs')[${start.row}];
    s.scrollTo({ left: s.scrollWidth, behavior: 'instant' });
    const links = [...s.querySelectorAll('a.card, .card a')];
    links.at(-1).focus({ preventScroll: true });
    view.scrollTop += s.closest('.row').getBoundingClientRect().top - document.querySelector('.topbar').getBoundingClientRect().bottom + 70;
  })()`);
  await ctx.wait(400);
  const back = [];
  for (let i = 1; i < count * 2; i++) {
    await press('Tab', ['shift']);
    const s = await state();
    if (s.row !== start.row) break;
    back.push(s);
  }
  const cutBack = back.filter((s) => !inWindow(s) || s.rowTop < s.bar - 1);
  check('Rueckwaerts: ebenso, und die Ueberschrift kommt unter der Kopfleiste hervor', back.length >= count - 1 && !cutBack.length, cutBack.length ? cutBack.slice(0, 3).map(say).join(' | ') : `${back.length} Schritte`);
  check('Rueckwaerts steht die Reihe am Ende wieder am Anfang', back.at(-1)?.scroll === 0, String(back.at(-1)?.scroll));

  // ---- Nur die Tabulatortaste: ein Druck mit der Maus und ein Fokus der App lassen die Reihe stehen, auch gleich nach der Taste
  const target = await ctx.run(`(() => {
    const s = document.querySelectorAll('.scroller, .season-tabs')[${start.row}];
    s.scrollTo({ left: 0, behavior: 'instant' });
    const c = [...s.children].find((x) => x.getBoundingClientRect().right > innerWidth + 8 && x.getBoundingClientRect().left < innerWidth - 24);
    window.__cut = c?.matches('a') ? c : c?.querySelector('a');
    const r = c?.getBoundingClientRect();
    return c && { x: Math.round((r.left + innerWidth) / 2), y: Math.round(r.top + r.height / 3) };
  })()`);
  check('Am rechten Rand steht eine angeschnittene Karte', !!target);
  if (target) {
    await ctx.run('window.__cut.focus({ preventScroll: true })');
    await ctx.wait(500);
    check('Ein Fokus der App bewegt die Reihe nicht', (await state()).scroll === 0, String((await state()).scroll));
    await ctx.run('document.activeElement.blur()');
    wc.sendInputEvent({ type: 'mouseDown', ...target, button: 'left', clickCount: 1 });
    await ctx.wait(500);
    const s = await state();
    check('Ein Druck mit der Maus auch nicht', s.scroll === 0 && s.row === start.row, `${s.what}, ${s.scroll}`);
    wc.sendInputEvent({ type: 'mouseMove', x: 4, y: target.y });
    wc.sendInputEvent({ type: 'mouseUp', x: 4, y: target.y, button: 'left', clickCount: 1 }); // neben der Karte losgelassen: kein Klick
    await ctx.wait(200);
  }
  check('Startseite: keine feste Flaeche verschoben', !(await shifted()).length, (await shifted()).join(', '));

  /** Geht mit der Tabulatortaste durch die Seite und meldet, was nicht ganz im Bild steht. */
  const walk = async (steps) => {
    const bad = [];
    let seen = 0;
    for (let i = 0; i < steps; i++) {
      await press('Tab');
      const s = await state();
      if (!s.inView) continue;
      seen++;
      if (!inWindow(s)) bad.push(s);
    }
    return { seen, bad };
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    await waitFor(ready);
    await ctx.wait(900);
    await ctx.run(`document.querySelector('#view').focus({ preventScroll: true })`);
  };

  // ---- Staffel-Reiter: auch frei von den Pfeilen an den Raendern
  await go(`#/item/${show.Id}`, `document.querySelectorAll('.season-tabs button').length === 24`);
  await ctx.run(`(() => { const t = document.querySelector('.season-tabs'); t.closest('.tabs-body').scrollIntoView({ block: 'center' }); t.querySelector('button').focus({ preventScroll: true }); })()`);
  await ctx.wait(400);
  const tabs = [await state()];
  for (let i = 1; i < 24; i++) {
    await press('Tab');
    tabs.push(await state());
  }
  const pad = await ctx.run(`parseFloat(getComputedStyle(document.querySelector('.season-tabs')).scrollPaddingRight)`);
  const hidden = tabs.filter((s) => s.left < pad - 2 || s.right > s.w - pad + 2);
  check('Staffel-Reiter: jeder steht frei zwischen den Pfeilen', tabs.every((s) => s.row === tabs[0].row) && !hidden.length, hidden.length ? hidden.slice(0, 3).map(say).join(' | ') : `Rand ${pad}`);
  check('Detailseite: keine feste Flaeche verschoben', !(await shifted()).length, (await shifted()).join(', '));

  // ---- Kleines Fenster: Mediathek und Einstellungen
  await size(920, 620);
  await go('#/movies', `document.querySelectorAll('.library .grid .card').length > 8`);
  const lib = await walk(24);
  check('Mediathek 920 x 620: alles im Fokus steht ganz im Bild', lib.seen > 12 && !lib.bad.length, lib.bad.length ? lib.bad.slice(0, 3).map(say).join(' | ') : `${lib.seen} Schritte`);
  for (const section of ['appearance', 'behavior']) {
    await go(`#/settings/${section}`, `document.querySelectorAll('.settings button, .settings input').length > 8`);
    const set = await walk(30);
    check(`Einstellungen ${section} 920 x 620: alles im Fokus steht ganz im Bild`, set.seen > 12 && !set.bad.length, set.bad.length ? set.bad.slice(0, 3).map(say).join(' | ') : `${set.seen} Schritte`);
  }
  check('Kleines Fenster: keine feste Flaeche verschoben', !(await shifted()).length, (await shifted()).join(', '));

  // ---- Mitteilungen als Dropdown: mehr Zeilen, als hineinpassen; die Pfeiltasten holen jede ganz herein, auch zurueck und mit Umlauf
  await size(1280, 800);
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' });
  const PANEL = '.notice-panel.open:not(.closing)';
  SEERR.permissions = 32; // anfragen, ohne Anfragen zu verwalten
  await debug('requests?count=12&open=12&by=1');
  await ctx.run(`location.hash = '#/home'`);
  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  // Der erste Abgleich ist still; erst danach ergibt eine Aenderung eine Mitteilung
  for (let i = 0; i < 120 && !mock.log.some((l) => l.at === 'seerr:GET /request'); i++) await ctx.wait(80);
  await waitFor(`document.querySelectorAll('.home .rows .row:not(.skeleton) .scroller').length > 2`, 15000);
  for (let id = 1; id <= 10; id++) await debug(`request?id=${id}&status=2`);
  await ctx.run(`window.jc.notificationsSync({ force: true })`);
  await waitFor(`(() => { const d = document.querySelector('.tool.who .notice-dot'); return !!d && !d.hidden; })()`);
  await ctx.run(`document.querySelector('.tool.who').click(); [...document.querySelectorAll('.menu .menu-item')].find((x) => x.querySelector('.lbl')?.textContent === 'Mitteilungen').click()`);
  await waitFor(`document.querySelectorAll('${PANEL} .notice-card').length >= 10`);
  await ctx.wait(500);
  /** Die Zeile im Fokus gegen die Flaeche, die im Panel rollt. */
  const notice = () =>
    ctx.run(`(() => {
      const row = document.activeElement?.closest('${PANEL} .notice-card');
      if (!row) return null;
      let box = row.parentElement;
      while (box && !/auto|scroll/.test(getComputedStyle(box).overflowY)) box = box.parentElement;
      const a = row.getBoundingClientRect();
      const b = box.getBoundingClientRect();
      return { at: [...document.querySelectorAll('${PANEL} .notice-card')].indexOf(row), over: Math.round(b.top - a.top), under: Math.round(a.bottom - b.bottom), rolls: box.scrollHeight > box.clientHeight + 40 };
    })()`);
  const rows = await ctx.run(`document.querySelectorAll('${PANEL} .notice-card').length`);
  const steps = [];
  for (let i = 0; i < rows; i++) {
    await press('Down');
    steps.push(await notice());
  }
  for (let i = 0; i < rows; i++) {
    await press('Up');
    steps.push(await notice());
  }
  const lost = steps.filter((s) => !s || s.over > 1 || s.under > 1);
  check('Mitteilungen: jede Zeile steht mit den Pfeiltasten ganz im Panel, vor und zurueck', steps[0]?.rolls === true && new Set(steps.map((s) => s?.at)).size === rows && !lost.length, lost.length ? JSON.stringify(lost.slice(0, 3)) : `${rows} Zeilen`);

  check('Keine Fehler in der Konsole', !consoleErrors.length, consoleErrors.slice(0, 3).join(' | '));
  console.log(`${pass} PASS, ${fail} FAIL`);
  server.close();
};
