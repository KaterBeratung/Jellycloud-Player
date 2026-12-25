// "Bewegung reduzieren", Durchsicht aller Oberflaechen (Plan-Apple-B147 U6, Apple 145.21; JC_DEV=1, JC_FAKE_MPV=1). access-audit.js prueft den Aufbau
// von vier Seiten, ein Menue und einen Hinweis; hier faehrt die Maus mit echten Ereignissen ueber jede Seite, jedes Menue und Panel geht auf und zu,
// dazu Rueckfrage, Hinweis, Schalter, Reiter, Banner, Reihen, die Anmeldung und der Player (Bedienung, Fenster, Pausenbildschirm). Ein Schreiber im
// Fenster sieht in jedem Bild nach, welche laufende Animation und welcher Uebergang etwas bewegt (Lage, Groesse, Drehung in den Schluesselbildern),
// er verpasst also auch kurze Uebergaenge nicht. Bei reduzierter Bewegung blendet alles nur ein und aus; erlaubt bleibt, was einen Vorgang anzeigt
// (Ladekreis, Zeitbalken) oder der eigenen Wahl folgt (Marke des gewaehlten Reiters, Knopf des Schalters), wie Motion.move der Apple-App.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/motion-reduced.js
const path = require('node:path');
const { server, items, MOVIES_VIEW } = require('../mock-server');

const RECORDER = `(() => {
  if (window.__mv) return true;
  const GEO = ['transform', 'translate', 'scale', 'rotate', 'top', 'left', 'right', 'bottom', 'width', 'height', 'maxHeight', 'minHeight', 'marginTop', 'marginBottom', 'marginLeft', 'marginRight', 'backgroundPosition', 'backgroundPositionX', 'backgroundPositionY', 'gridTemplateRows', 'gridTemplateColumns', 'flexBasis', 'clipPath', 'offsetDistance'];
  const STATE = /^(on|off|in|out|open|closing|active|selected|settled|ready|cur|show|go|run|pop|loading|unread|resting|revised)$/;
  const tag = (el) => el.tagName.toLowerCase() + [...el.classList].filter((c) => !STATE.test(c)).slice(0, 3).map((c) => '.' + c).join('');
  const where = (el) => { const p = el.parentElement; return (p && p !== document.body ? tag(p) + ' > ' : '') + tag(el); };
  const seen = new Map();
  const frame = () => {
    for (const a of document.getAnimations()) {
      if (a.playState !== 'running') continue;
      const effect = a.effect;
      const target = effect?.target;
      if (!target) continue;
      let frames = [];
      try { frames = effect.getKeyframes(); } catch { continue; }
      const moved = GEO.filter((p) => new Set(frames.map((k) => String(k[p] ?? ''))).size > 1);
      if (!moved.length) continue;
      const name = a.animationName ?? (a.transitionProperty ? 'Uebergang' : 'Skript');
      const key = name + ' @ ' + where(target) + (effect.pseudoElement ?? '');
      if (!seen.has(key)) seen.set(key, moved.join(' '));
    }
    requestAnimationFrame(frame);
  };
  requestAnimationFrame(frame);
  window.__mv = { take: () => { const out = [...seen].map(([k, v]) => k + ' [' + v + ']'); seen.clear(); return out; } };
  return true;
})()`;

// Erlaubt bei reduzierter Bewegung: zeigt einen Vorgang an oder folgt der eigenen Wahl in einem Bedienelement.
const ALLOWED = [
  [/^spin @/, 'Ladekreis'],
  [/^dot-run @/, 'Zeitbalken des Banners'],
  [/^Uebergang @ nav\.nav > span\.nav-indicator /, 'Marke des gewaehlten Reiters rueckt zu ihm'],
  [/^Uebergang @ button\.switch > i /, 'Knopf des Schalters rueckt zur Wahl'],
  [/^Uebergang @ div\.seek > div\.(knob|track) /, 'Zeitleiste des Players: wird unter der Maus griffiger']
];

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(!!ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const errors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level === 'warning' || e.level >= 2) errors.push(`[${e.level}] ${e.message} (${e.sourceId}:${e.lineNumber})`);
  });
  const PORT = 9317;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  await ctx.wait(400);
  ctx.win.setContentSize(1440, 900);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:${PORT}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.seerrConnect({ url: 'http://127.0.0.1:${PORT}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(1800);
  // Kein Trailer: sein fremder Rahmen (YouTube) zieht Mausereignisse an sich
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(1500);

  const wc = ctx.win.webContents;
  const waitFor = async (js, ms = 8000, run = ctx.run) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await run(js).catch(() => false)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const key = async (keyCode, target = wc) => {
    target.sendInputEvent({ type: 'keyDown', keyCode });
    target.sendInputEvent({ type: 'keyUp', keyCode });
    await ctx.wait(60);
  };
  /** Die Maus faehrt in Zeilen ueber das ganze Fenster (echte Ereignisse: :hover, pointerenter, Neigen der Karten) und geht dann in die Ecke. */
  const sweep = async (target = wc, size = [1440, 900], top = 16) => {
    for (let y = top; y < size[1] - 12; y += 88) {
      for (let x = 30; x < size[0] - 12; x += 104) {
        target.sendInputEvent({ type: 'mouseMove', x, y });
        await ctx.wait(26);
      }
    }
    target.sendInputEvent({ type: 'mouseMove', x: 5, y: 5 });
    await ctx.wait(260);
  };
  /** Was sich seit der letzten Abfrage bewegt hat, ohne das Erlaubte. */
  const found = new Map();
  const take = async (label, run = ctx.run) => {
    const all = (await run(`window.__mv ? window.__mv.take() : null`).catch(() => null)) ?? ['Schreiber fehlt'];
    const bad = all.filter((m) => !ALLOWED.some(([re]) => re.test(m)));
    for (const m of all) console.log(`  ${bad.includes(m) ? 'BEWEGT ' : 'erlaubt'} ${label}: ${m}`);
    found.set(label, [...(found.get(label) ?? []), ...bad]);
    return bad;
  };
  const still = async (label, reached = true, run = ctx.run) => {
    const bad = await take(label, run);
    check(`Bewegung reduziert, ${label}: nichts rueckt, waechst oder dreht`, reached && bad.length === 0, reached ? bad.slice(0, 6).join(' | ') : 'nicht erreicht');
  };
  const go = async (hash, ready, wait = 1100) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    const ok = ready ? await waitFor(ready, 8000) : true;
    await ctx.wait(wait);
    return ok;
  };
  const closeLayers = async () => {
    for (let i = 0; i < 3; i++) {
      if (!(await ctx.run(`!!document.querySelector('.menu.open, .menu-panel.open, .notice-panel.open, .mdl-scrim:not(.closing)')`))) break;
      await key('Escape');
      await ctx.wait(360);
    }
    await ctx.wait(240);
  };
  /** Jedes Menue und Panel der Seite auf und wieder zu (je Art ein Anker). */
  const openers = async () => {
    const n = await ctx.run(`(() => { let i = 0; const kinds = new Set(); for (const el of document.querySelectorAll('[aria-haspopup]')) { const r = el.getBoundingClientRect(); const k = String(el.className); if (kinds.has(k) || r.width < 8 || r.bottom < 0 || r.top > innerHeight || el.disabled || el.hidden || el.closest('[inert]') || getComputedStyle(el).visibility === 'hidden') continue; kinds.add(k); el.dataset.mvOpen = String(i++); } return i; })()`);
    for (let i = 0; i < n; i++) {
      await ctx.run(`document.querySelector('[data-mv-open="${i}"]')?.click()`);
      await ctx.wait(460);
      await closeLayers();
    }
    await ctx.run(`document.querySelectorAll('[data-mv-open]').forEach((el) => delete el.dataset.mvOpen)`);
    return n;
  };

  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol');
  const series = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'Starfall Station') ?? [...items.values()].find((i) => i.Type === 'Series');
  const homeReady = `!!document.querySelector('.home .rows .card')`;
  const detailReady = `!!document.querySelector('.detail .detail-actions')`;

  // ---------- Die Pruefung ist nicht leer: ohne die Einstellung bewegt sich etwas, und der Schreiber sieht es ----------
  await ctx.run(RECORDER);
  await go('#/settings/about', `!!document.querySelector('.snav.on')`, 500);
  await ctx.run(`window.__mv.take()`);
  await go('#/home', homeReady, 900);
  await sweep();
  // Die Reihen liegen unter dem Banner: erst gerollt faehrt die Maus ueber Karten
  await ctx.run(`window.scrollTo(0, 99999); document.querySelector('#view')?.scrollTo?.(0, 99999)`);
  await ctx.wait(500);
  await sweep();
  await ctx.run(`window.scrollTo(0, 0); document.querySelector('#view')?.scrollTo?.(0, 0)`);
  await ctx.wait(300);
  // Das Raster der Mediathek: Karten mit Abspielknopf gleich unter der Kopfzeile
  await go(`#/library/${MOVIES_VIEW.Id}`, `!!document.querySelector('.grid .card')`, 900);
  await sweep();
  const full = await ctx.run(`window.__mv.take()`);
  for (const m of full) console.log(`  voll    ${m}`);
  const sees = (re) => full.some((m) => re.test(m));
  check('Ohne "Bewegung reduzieren" sieht der Schreiber den Aufbau (Seite, Karten) und das Zeigen (Karte hebt sich, Pfeile der Reihen, Abspielknopf)', sees(/^page-in @/) && sees(/^rise @ .*a\.card/) && sees(/^Uebergang @ .*a\.card.* > div\.thumb /) && sees(/^Uebergang @ .*button\.arrow/) && sees(/^Uebergang @ .*button\.play-fab/), `${full.length} Bewegungen`);

  await ctx.reducedMotion(true);
  check('"Bewegung reduzieren": das Wurzelelement folgt sofort (data-anim reduced)', await waitFor(`document.documentElement.dataset.anim === 'reduced'`, 2000));
  await ctx.wait(400);
  await ctx.run(`window.__mv.take()`);

  // ---------- Seiten: Aufbau, Zeigen, Menues ----------
  let menus = 0;
  const pages = [
    ['Startseite', '#/home', homeReady],
    ['Filme', `#/library/${MOVIES_VIEW.Id}`, `!!document.querySelector('.grid .card')`],
    ['Serien', '#/shows', `!!document.querySelector('.grid .card')`],
    ['Anfragen', '#/requests', `!!document.querySelector('.requests')`],
    ['Entdecken', '#/discover', `!!document.querySelector('.page')`],
    ['Suche', '#/search?q=a', `!!document.querySelector('.search .card')`],
    ['Detailseite Film', `#/item/${movie.Id}`, detailReady],
    ['Detailseite Serie', `#/item/${series.Id}`, detailReady],
    ['Mitteilungen', '#/notifications', `!!document.querySelector('.page')`],
    ['Probleme', '#/issues', `!!document.querySelector('.page')`]
  ];
  for (const [name, hash, ready] of pages) {
    const ok = await go(hash, ready);
    await sweep();
    await ctx.run(`window.scrollTo(0, 99999); document.querySelector('#view')?.scrollTo?.(0, 99999)`);
    await ctx.wait(500);
    await sweep();
    await ctx.run(`window.scrollTo(0, 0); document.querySelector('#view')?.scrollTo?.(0, 0)`);
    await ctx.wait(300);
    menus += await openers();
    await still(name, ok);
  }
  check('Menues und Panels der Seiten gingen auf (Bibliothek, Detailseite, Profil, Mitteilungen)', menus >= 8, `${menus} Anker`);
  await ctx.capture(path.join(out, 'MR-01-seite.png'));

  // Personenseite ueber die Besetzung
  await go(`#/item/${movie.Id}`, `!!document.querySelector('.detail a.person')`, 500);
  const personHref = await ctx.run(`document.querySelector('.detail a.person')?.getAttribute('href') ?? null`);
  const personOk = !!personHref && (await go(personHref, `!!document.querySelector('.person-head')`));
  await sweep();
  await still('Personenseite', personOk);

  // ---------- Einstellungen: jeder Bereich ----------
  await go('#/settings', `!!document.querySelector('.settings-nav .snav')`, 500);
  const sections = await ctx.run(`[...document.querySelectorAll('.settings-nav .snav')].map((a) => a.getAttribute('href'))`);
  await ctx.run(`window.__mv.take()`);
  for (const href of sections) {
    await go(href, `document.querySelector('.snav.on')?.getAttribute('href') === ${JSON.stringify(href)}`, 500);
    await sweep();
  }
  await still(`Einstellungen, alle ${sections.length} Bereiche`, sections.length >= 12);

  // ---------- Einzelne Bedienungen ----------
  // Banner: andere Folie; Merken im Banner; Reihe blaettern
  await go('#/home', homeReady, 700);
  const dots = await ctx.run(`(() => { const d = [...document.querySelectorAll('.hero .dot')]; d[1]?.click(); return d.length; })()`);
  await ctx.wait(1300);
  await still('Banner wechselt die Folie', dots >= 2);
  const fav = await ctx.run(`(() => { const b = document.querySelector('.hero-slide.active .hero-fav'); b?.click(); return !!b; })()`);
  await ctx.wait(700);
  await ctx.run(`document.querySelector('.hero-slide.active .hero-fav')?.click()`);
  await ctx.wait(700);
  await still('Merken im Banner', fav);
  const arrow = await ctx.run(`(() => { const r = [...document.querySelectorAll('.home .rows .row')].find((x) => x.querySelector('.scroller, .row-scroll')?.scrollWidth > innerWidth) ?? document.querySelector('.home .rows .row'); r?.scrollIntoView({ block: 'center' }); const b = r?.querySelector('button[class*="arrow"]:last-of-type, .row-next, button.next'); return b ? String(b.className) : ''; })()`);
  await ctx.wait(400);
  if (arrow) {
    const pt = await ctx.run(`(() => { const r = [...document.querySelectorAll('.home .rows .row')].find((x) => { const q = x.getBoundingClientRect(); return q.top > 80 && q.bottom < innerHeight; }); const q = r?.querySelector('.card')?.getBoundingClientRect(); return q ? [Math.round(q.left + q.width / 2), Math.round(q.top + q.height / 2)] : null; })()`);
    if (pt) wc.sendInputEvent({ type: 'mouseMove', x: pt[0], y: pt[1] });
    await ctx.wait(300);
    await ctx.run(`[...document.querySelectorAll('.home .rows .row button')].filter((b) => /arrow|next/.test(String(b.className)) && b.getBoundingClientRect().width > 0 && getComputedStyle(b).opacity > 0.5).at(-1)?.click()`);
    await ctx.wait(900);
    wc.sendInputEvent({ type: 'mouseMove', x: 5, y: 5 });
    await ctx.wait(300);
  }
  await still('Reihe blaettern', !!arrow);

  // Detailseite: gesehen, Staffel-Reiter
  await go(`#/item/${movie.Id}`, detailReady, 700);
  const played = await ctx.run(`(() => { const b = document.querySelector('.detail .played-btn'); b?.click(); return !!b; })()`);
  await ctx.wait(700);
  await ctx.run(`document.querySelector('.detail .played-btn')?.click()`);
  await ctx.wait(700);
  await still('"Gesehen" auf der Detailseite', played);
  await go(`#/item/${series.Id}`, `!!document.querySelector('.detail .ep')`, 700);
  const tabs = await ctx.run(`(() => { const t = [...document.querySelectorAll('.detail [role="tab"], .detail .tab')]; t[1]?.click(); return t.length; })()`);
  await ctx.wait(1200);
  await still('Staffel wechseln', tabs >= 2);

  // Einstellungen: Schalter, Auswahl, Hinweis
  await go('#/settings/appearance', `!!document.querySelector('.snav.on[href="#/settings/appearance"]')`, 600);
  const sw = await ctx.run(`(() => { const s = document.querySelector('.settings-panel .switch:not(:disabled)'); s?.click(); return !!s; })()`);
  await ctx.wait(600);
  await ctx.run(`document.querySelector('.settings-panel .switch:not(:disabled)')?.click()`);
  await ctx.wait(600);
  await still('Schalter in den Einstellungen', sw);
  await go('#/settings/general', `!!document.querySelector('.snav.on[href="#/settings/general"]')`, 600);
  await ctx.run(`[...document.querySelectorAll('.settings .btn')].find((b) => /^(Leeren|Clear)$/.test(b.textContent.trim()))?.click()`);
  const toast = await waitFor(`!!document.querySelector('.notice-cap.in')`, 2500);
  await ctx.wait(700);
  await still('Hinweis', toast);

  // Rueckfrage (Dialog): auf und zu
  await ctx.run(`import('./js/ui.js').then((m) => void m.confirmDialog({ title: 'Wirklich?', text: 'Eine Rueckfrage.', confirmLabel: 'Ja' }))`);
  const dialog = await waitFor(`!!document.querySelector('.mdl-scrim .mdl')`, 3000);
  await ctx.wait(600);
  await ctx.capture(path.join(out, 'MR-02-rueckfrage.png'));
  await closeLayers();
  await ctx.wait(500);
  await still('Rueckfrage auf und zu', dialog);

  // Mitteilungen im Profil
  await go('#/home', homeReady, 600);
  await ctx.run(`document.querySelector('.toolpill .who')?.click()`);
  const panel = await waitFor(`!!document.querySelector('.notice-panel.open, .menu.open, .menu-panel.open')`, 3000);
  await ctx.wait(500);
  await sweep(wc, [1440, 700]);
  await ctx.capture(path.join(out, 'MR-03-profil.png'));
  await closeLayers();
  await still('Panel des Profils auf und zu', panel);

  // ---------- Player: Bedienung, Fenster, Pausenbildschirm ----------
  const player = ctx.player;
  ctx.config.updateSettings({ player: { pauseScreen: true, pauseScreenSec: 2 } });
  await ctx.run(`window.jc.play({ itemId: '${movie.Id}', startTicks: ${300 * 1e7}, resume: false })`);
  const playing = await (async () => {
    const end = Date.now() + 10000;
    while (Date.now() < end) {
      if (player.state.phase === 'playing' && player.overlay) return true;
      await ctx.wait(80);
    }
    return false;
  })();
  check('Wiedergabe eines Films laeuft', playing);
  if (playing) {
    const pw = player.overlay.webContents;
    pw.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`Player [${e.level}] ${e.message}`));
    const ev = (js) => pw.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
    // Die Einstellung laesst sich erst am fertigen Fenster nachstellen: erst das Einblenden der Leiste (volle Bewegung) zu Ende gehen lassen
    await ctx.wait(800);
    await ctx.reducedMotion(true, pw);
    await ev(RECORDER);
    check('Der Player folgt der Systemeinstellung (data-anim reduced)', await waitFor(`document.documentElement.dataset.anim === 'reduced'`, 2500, ev));
    const size = await ev(`[innerWidth, innerHeight]`);
    await ctx.wait(500);
    await ev(`window.__mv.take()`);
    // Start des Players (seit 1.2.103 blendet die Leiste erst mit dem ersten Eintrag ein): denselben Wechsel am fertigen Fenster nachstellen
    await ev(`document.getElementById('ui').classList.add('pre')`);
    await ctx.wait(500);
    const hidden = await ev(`parseFloat(getComputedStyle(document.querySelector('.bar')).opacity) < 0.05`);
    await ev(`document.getElementById('ui').classList.remove('pre')`);
    await ctx.wait(600);
    await still('Player, die Leiste blendet beim Start nur ein', hidden, ev);
    // Bedienung ein- und ausblenden
    pw.sendInputEvent({ type: 'mouseMove', x: 400, y: 300 });
    await ctx.wait(60);
    pw.sendInputEvent({ type: 'mouseMove', x: 420, y: 320 });
    const shown = await waitFor(`document.querySelector('.ui-on') !== null`, 3000, ev);
    await ctx.wait(500);
    await sweep(pw, size, 12);
    await ctx.capture(path.join(out, 'MR-04-player.png'), player.overlay);
    await still('Player, Bedienung einblenden und Zeigen', shown, ev);
    // Fenster: Ton und Untertitel, Kapitel, Tempo, Qualitaet
    let pops = 0;
    for (const title of ['Ton und Untertitel', 'Kapitel', 'Tempo', 'Qualität']) {
      pw.sendInputEvent({ type: 'mouseMove', x: 400 + pops * 7, y: 300 });
      await ctx.wait(80);
      const hit = await ev(`(() => { const b = [...document.querySelectorAll('.ibtn, .chip')].find((x) => !x.hidden && x.getBoundingClientRect().width > 0 && (x.title || '').startsWith(${JSON.stringify(title)})); b?.click(); return !!b; })()`);
      if (!hit) continue;
      if (await waitFor(`!!document.querySelector('.pop.open')`, 1500, ev)) pops++;
      await ctx.wait(450);
      await sweep(pw, size, Math.round(size[1] * 0.35));
      await key('Escape', pw);
      await ctx.wait(450);
    }
    await still('Player, Fenster der Leiste auf und zu', pops >= 2, ev);
    // Pausenbildschirm: Pause, dann zwei Sekunden Ruhe
    await key('Space', pw);
    const paused = await waitFor(`!!document.querySelector('.pause.in')`, 8000, ev);
    await ctx.wait(900);
    await ctx.capture(path.join(out, 'MR-05-pause.png'), player.overlay);
    pw.sendInputEvent({ type: 'mouseMove', x: 500, y: 400 });
    await ctx.wait(60);
    pw.sendInputEvent({ type: 'mouseMove', x: 520, y: 420 });
    await ctx.wait(900);
    await still('Player, Pausenbildschirm auf und zu', paused, ev);
    await key('Space', pw);
    await ctx.wait(500);
    await still('Player, weiter nach der Pause', true, ev);
    await ctx.reducedMotion(false, pw);
    await ev(`window.player.send({ type: 'close' })`);
    const end = Date.now() + 6000;
    while (Date.now() < end && (player.mpv || player.overlay)) await ctx.wait(80);
    await ctx.wait(500);
  }

  // ---------- Anmeldung: Aufbau, falsches Passwort (kein Schuetteln) ----------
  wc.sendInputEvent({ type: 'mouseMove', x: 5, y: 5 });
  await ctx.wait(500);
  await ctx.run(`window.__mv.take()`);
  await ctx.run(`window.jc.getState().then((s) => window.jc.removeProfile(s.activeServerId)).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  const login = await waitFor(`!!document.querySelector('.login .connect-col')`, 8000);
  await ctx.wait(1200);
  await sweep();
  await ctx.capture(path.join(out, 'MR-06-anmeldung.png'));
  await still('Anmeldung, Aufbau und Zeigen', login);

  await ctx.reducedMotion(false);
  check('Keine Konsolenfehler oder -warnungen', errors.length === 0, errors.slice(0, 4).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
