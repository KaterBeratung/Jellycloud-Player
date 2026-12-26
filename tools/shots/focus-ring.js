// Fokusring (seit 1.2.128): was den Fokus bekommt, zeigt seinen Ring ganz. Jedes Bedienelement aller Seiten, Bereiche, Fenster und Menues, der Kapsel
// "Auf diesem Geraet fortsetzen" und der Steuerung des Players bekommt den Fokus wie von der Tastatur; gemessen wird, ob rundherum Platz fuer den Ring
// ist oder ob eine Flaeche, die rollt oder ihren Inhalt abschneidet (overflow, clip-path, contain), ihn kappt. Bis 1.2.127 war der Ring um "Abmelden" und
// die anderen Zeilen der Einstellungen gar nicht zu sehen, an den Reitern der Staffeln fehlte er oben, in den Fenstern an den Seiten.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/focus-ring.js
const path = require('node:path');
const { server, items, children, state, SEERR, setAdmin } = require('../mock-server');

// Laeuft in der Seite. Ergebnis: { seen, ringed, cut: ['...'], ghosts: ['...'] }; ghosts: mit der Tabulatortaste zu erreichen und auch dann nicht zu sehen
const RINGS = `(() => {
  const cs = (e) => getComputedStyle(e);
  /** So weit reicht der Ring ueber den Rand von e hinaus: Umrandung mit Abstand oder ein harter Schatten (ohne Versatz und Unschaerfe). */
  const reach = (e) => {
    const s = cs(e);
    let px = s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) > 0 ? parseFloat(s.outlineWidth) + parseFloat(s.outlineOffset) : 0;
    for (const part of s.boxShadow === 'none' ? [] : s.boxShadow.split(/,(?![^(]*\\))/)) {
      if (part.includes('inset')) continue;
      const [x, y, blur, spread] = (part.replace(/[a-z]+\\([^)]*\\)/g, '').match(/-?[\\d.]+px/g) ?? []).map(parseFloat);
      if (!x && !y && !blur && spread > px) px = spread;
    }
    return px;
  };
  const holds = (s) => s.transform !== 'none' || s.perspective !== 'none' || s.filter !== 'none' || (s.backdropFilter ?? 'none') !== 'none' || /paint|layout|strict|content/.test(s.contain);
  /** Vorfahren, die e wirklich beschneiden (absolut und fest Stehendes nur, was es umschliesst). */
  const clippers = (e) => {
    const out = [];
    let pos = cs(e).position;
    for (let a = e.parentElement; a && a !== document.documentElement; a = a.parentElement) {
      const s = cs(a);
      if (pos === 'fixed' && !holds(s)) continue;
      if (pos === 'absolute' && s.position === 'static' && !holds(s)) continue;
      pos = s.position;
      const paint = s.contentVisibility !== 'visible' || /paint|strict|content/.test(s.contain);
      if (s.overflowX !== 'visible' || s.overflowY !== 'visible') out.push({ a, x: s.overflowX, y: s.overflowY });
      else if (paint) out.push({ a, x: 'clip', y: 'clip' });
      const inset = /^inset\\(([^)]*)/.exec(s.clipPath)?.[1].split(' round ')[0].trim().split(/\\s+/).map(parseFloat);
      if (inset) out.push({ a, inset: { top: inset[0], right: inset[1] ?? inset[0], bottom: inset[2] ?? inset[0], left: inset[3] ?? inset[1] ?? inset[0] } });
    }
    return out;
  };
  /** Platz zwischen r und den Kanten von c, soweit c rollen kann. */
  const room = (r, { a, x, y, inset }) => {
    const b = a.getBoundingClientRect();
    if (inset) return { left: r.left - b.left - inset.left, right: b.right - inset.right - r.right, top: r.top - b.top - inset.top, bottom: b.bottom - inset.bottom - r.bottom };
    const left = r.left - b.left - a.clientLeft;
    const top = r.top - b.top - a.clientTop;
    const rolls = (v) => v === 'auto' || v === 'scroll';
    return {
      ...(x === 'visible' ? {} : { left: left + (rolls(x) ? a.scrollLeft : 0), right: (rolls(x) ? a.scrollWidth - a.scrollLeft : a.clientWidth) - left - r.width }),
      ...(y === 'visible' ? {} : { top: top + (rolls(y) ? a.scrollTop : 0), bottom: (rolls(y) ? a.scrollHeight - a.scrollTop : a.clientHeight) - top - r.height })
    };
  };
  const label = (e) => (e.getAttribute('aria-label') || e.textContent || e.getAttribute('placeholder') || e.tagName).trim().replace(/\\s+/g, ' ').slice(0, 26);
  const cls = (e) => (typeof e.className === 'string' && e.className ? '.' + e.className.trim().split(/\\s+/).slice(0, 2).join('.') : e.tagName.toLowerCase());
  const there = (e) => { const r = e.getBoundingClientRect(); return r.width > 1 && r.height > 1 && cs(e).visibility !== 'hidden' && !e.closest('[inert], [hidden]') && e.checkVisibility(); };
  const cut = new Map();
  const ghosts = new Set();
  let seen = 0;
  let ringed = 0;
  // Ist ein Fenster oder Menue offen, zaehlt nur das oberste
  const scope = [...document.querySelectorAll('.mdl-scrim:not(.closing), .menu.open, .pop')].at(-1) ?? document;
  const was = document.activeElement;
  for (const el of scope.querySelectorAll('button, a[href], input:not([type=hidden]), select, textarea, [tabindex]')) {
    if (el.disabled || el.id === 'view' || !there(el)) continue;
    // Der Ring kann am Element, an seinem Bild oder an der Kapsel darum liegen
    const parts = [el, ...[...el.querySelectorAll('*')].slice(0, 12), el.parentElement, el.parentElement?.parentElement].filter(Boolean);
    parts.forEach((e) => e.style.setProperty('transition', 'none', 'important'));
    el.blur();
    const before = parts.map((e) => ({ reach: reach(e), r: e.getBoundingClientRect() }));
    el.focus({ preventScroll: true, focusVisible: true });
    // Manches zeigt sich erst mit dem Fokus (der Lautstaerkeregler des Players, "…" auf einer Karte), manches traegt den Ring woanders (das Farbfeld um die
    // unsichtbare Farbwahl): deshalb erst jetzt nach der Deckkraft gefragt
    const visible = (e) => e.checkVisibility({ opacityProperty: true });
    const grown = parts.map((e, i) => (visible(e) && reach(e) > before[i].reach ? reach(e) : 0));
    if (document.activeElement === el && !visible(el) && !grown.some(Boolean)) {
      if (el.tabIndex >= 0) ghosts.add(cls(el) + ' (' + label(el) + ')');
    } else if (document.activeElement === el) {
      seen++;
      parts.forEach((e, i) => {
        const px = grown[i];
        if (!px) return;
        ringed++;
        const r = e.getBoundingClientRect();
        for (const c of clippers(e)) {
          const rest = room(before[i].r, c);
          const now = room(r, c);
          for (const side of Object.keys(now)) {
            if (rest[side] < -0.5) continue; // liegt schon ohne Fokus nicht ganz darin (Banner, weggerollte Reihe)
            const miss = px - now[side];
            if (miss < 0.75) continue;
            const key = cls(e) + ' ' + side + ' in ' + cls(c.a);
            const old = cut.get(key);
            if (!old || old.miss < miss) cut.set(key, { miss, text: key + ': ' + miss.toFixed(1) + ' von ' + px + ' px fehlen (' + label(el) + ')' });
          }
        }
      });
    }
    parts.forEach((e) => e.style.removeProperty('transition'));
  }
  was?.focus?.({ preventScroll: true });
  return { seen, ringed, cut: [...cut.values()].map((x) => x.text), ghosts: [...ghosts] };
})()`;

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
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
  setAdmin(true);
  SEERR.permissions = 2 | 32 | 1048576; // Verwalter: alle Seiten und Fenster
  SEERR.issues.push(
    { id: 1, issueType: 1, status: 1, message: 'Bild ruckelt ab Minute 40.', media: { id: 42 }, createdBy: 3, createdAt: '2026-11-20T09:00:00.000Z', updatedAt: '2026-11-20T09:00:00.000Z' },
    { id: 2, issueType: 2, status: 1, message: 'Ton fehlt.', media: { id: 13 }, createdBy: 1, createdAt: '2026-11-19T09:00:00.000Z', updatedAt: '2026-11-19T09:00:00.000Z' }
  );
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });
  const BASE = `http://127.0.0.1:${server.address().port}`;
  const wc = ctx.win.webContents;
  const waitFor = async (js, ms = 9000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(60);
    }
    return false;
  };
  const press = async (keyCode) => {
    wc.sendInputEvent({ type: 'keyDown', keyCode });
    wc.sendInputEvent({ type: 'keyUp', keyCode });
    await ctx.wait(120);
  };
  let ringed = 0;
  const judge = (name, r) => check(`${name}: ${r.seen} Bedienelemente, jeder Ring ganz zu sehen`, r.seen > 0 && !r.cut.length && !r.ghosts.length, [...r.cut, ...r.ghosts.map((g) => `Fokus auf Unsichtbarem: ${g}`)].join('; '));
  const rings = async (name) => {
    const r = await ctx.run(RINGS);
    ringed += r.ringed;
    judge(name, r);
  };
  /** Sind alle Karten eingeblendet? Ist der Rechner ausgelastet, beginnt das erst nach der Pause; bleibt eine unsichtbar, meldet sie die Pruefung. */
  const risen = `[...document.querySelectorAll('#view .card')].every((c) => !c.checkVisibility() || c.checkVisibility({ opacityProperty: true }))`;
  const go = async (hash, ready, rest = 700) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    const ok = await waitFor(ready);
    await ctx.wait(rest);
    await waitFor(risen, 3000);
    return ok;
  };
  const page = async (name, hash, ready) => {
    if (await go(hash, ready)) await rings(name);
    else check(`${name}: die Seite steht`, false, hash);
  };
  ctx.win.setContentSize(1280, 800);

  // ---------- Anmeldung ----------
  await waitFor(`!!document.querySelector('.login .field')`, 9000);
  await ctx.wait(900);
  await press('Tab'); // die Tastatur ist im Spiel: ab hier zeigt der Fokus seinen Ring
  await rings('Anmeldung');

  // ---------- Startseite mit ihren Hinweisen ----------
  // Ohne Seerr steht auf der Startseite "Seerr verbinden", und ein anderes Geraet spielt: die Kapsel "Auf diesem Geraet fortsetzen", zu und aufgeklappt
  const home = `document.querySelectorAll('.home .rows .row:not(.skeleton) .scroller').length > 2`;
  await fetch(`${BASE}/__debug/session?at=120`, { method: 'POST' });
  ctx.updater._publish({ status: 'available', version: '9.9.9' }); // auch die Kapsel eines gefundenen Updates steht oben auf jeder Seite
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.setSettings({ trailer: { autoplay: false, home: false }, appearance: { heroAutoplay: false } })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  const tip = (await waitFor(home, 15000)) && (await waitFor(`!!document.querySelector('.seerr-tip') && document.querySelector('.handoff')?.classList.contains('in')`));
  await ctx.wait(1200);
  await press('Tab');
  if (tip) await rings('Startseite mit "Seerr verbinden" und der Kapsel');
  else check('Startseite mit "Seerr verbinden" und der Kapsel: beide stehen', false);
  await ctx.run(`document.querySelector('.handoff-btn')?.click()`);
  await waitFor(`document.querySelector('.handoff')?.classList.contains('open')`, 2000);
  await ctx.wait(500);
  await rings('...die Kapsel aufgeklappt');
  await ctx.run(`document.querySelector('.handoff-btn')?.focus({ focusVisible: true })`);
  await ctx.wait(300);
  await ctx.capture(path.join(out, 'FR-kapsel.png'));
  await press('Escape');
  await ctx.run(`document.querySelector('.tool.now-playing')?.click()`);
  if (await waitFor(`!!document.querySelector('.mdl .np-row')`, 4000)) {
    await ctx.wait(500);
    await rings('Blatt "Laeuft gerade"');
  } else check('Blatt "Laeuft gerade": es geht auf', false);
  await press('Escape');
  await fetch(`${BASE}/__debug/session?clear=1`, { method: 'POST' });

  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!document.querySelector('.seerr-tip') && ${home}`, 15000);
  await ctx.wait(1200);
  await press('Tab');

  // ---------- Seiten ----------
  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol');
  const series = [...items.values()].find((i) => i.Type === 'Series' && (children.get(i.Id)?.length ?? 0) > 1) ?? [...items.values()].find((i) => i.Type === 'Series');
  const episode = [...items.values()].find((i) => i.Type === 'Episode' && i.SeriesId === series.Id);
  await rings('Startseite');
  await page('Filme', '#/movies', `!!document.querySelector('.grid .card')`);
  await page('Serien', '#/shows', `!!document.querySelector('.grid .card')`);
  await page('Anfragen', '#/requests', `!!document.querySelector('.requests .card')`);
  await page('Entdecken', '#/discover/movie', `!!document.querySelector('.grid .card')`);
  await page('Suche', '#/search', `!!document.querySelector('.search .card, .search .search-input')`);
  await page('Suche mit Treffern', '#/search?q=a', `!!document.querySelector('.search .card')`);
  await page('Detailseite Film', `#/item/${movie.Id}`, `!!document.querySelector('.detail a.person')`);
  await page('Detailseite Serie', `#/item/${series.Id}`, `!!document.querySelector('.detail .ep')`);
  if (episode) await page('Detailseite Folge', `#/item/${episode.Id}`, `!!document.querySelector('.detail .ep')`);
  await go(`#/item/${movie.Id}`, `!!document.querySelector('.detail a.person')`);
  await page('Personenseite', await ctx.run(`document.querySelector('.detail a.person').getAttribute('href')`), `!!document.querySelector('.person-head') && !!document.querySelector('.page .card')`);
  await page('Seerr-Titel', '#/seerr/movie/603', `!!document.querySelector('.detail-actions button')`);
  await page('Gemeldete Probleme', '#/issues', `document.querySelectorAll('.issue-row').length > 0`);
  await page('Eine Meldung', '#/issues/1', `!!document.querySelector('.issue-reply:not([hidden])')`);
  await page('Mitteilungen', '#/notifications', `!!document.querySelector('.page')`);
  await go('#/settings', `!!document.querySelector('.settings-nav .snav')`);
  for (const href of await ctx.run(`[...document.querySelectorAll('.settings-nav .snav')].map((a) => a.getAttribute('href'))`)) await page(`Einstellungen, ${href.split('/').pop()}`, href, `document.querySelector('.snav.on')?.getAttribute('href') === ${JSON.stringify(href)}`);
  await go('#/admin', `!!document.querySelector('.settings-nav .snav')`);
  for (const href of await ctx.run(`[...document.querySelectorAll('.settings-nav .snav')].map((a) => a.getAttribute('href'))`)) await page(`Verwaltung, ${href.split('/').pop()}`, href, `document.querySelector('.snav.on')?.getAttribute('href') === ${JSON.stringify(href)}`);

  // ---------- Menues und Fenster ----------
  const open = async (name, js, ready) => {
    await ctx.run(js);
    if (!(await waitFor(ready, 6000))) return check(`${name}: es geht auf`, false);
    await ctx.wait(500);
    await rings(name);
  };
  const shut = async () => {
    for (let i = 0; i < 4 && (await ctx.run(`!!document.querySelector('.mdl-scrim:not(.closing), .menu.open')`)); i++) {
      await press('Escape');
      await ctx.wait(300);
    }
  };
  const pick = (re) => `[...[...document.querySelectorAll('.menu.open')].at(-1).querySelectorAll('.menu-item')].find((b) => ${re}.test(b.textContent)).click()`;
  await go('#/home', `!!document.querySelector('.home .rows .row')`);
  await open('Profilmenue', `[...document.querySelectorAll('.toolpill .tool')].at(-1).click()`, `!!document.querySelector('.menu.open')`);
  await shut();
  const known = [...items.values()].find((i) => i.Name === 'Paper Moons'); // hat eine TMDB-Nummer: "Problem melden" steht im Menue
  await go(`#/item/${known.Id}`, `!!document.querySelector('.detail [data-action="more"]')`);
  const more = `document.querySelector('.detail [data-action="more"]').click()`;
  const menuOpen = `!!document.querySelector('.menu.open')`;
  await open('Menue der Detailseite', more, menuOpen);
  await open('Fenster "Problem melden"', pick('/^Problem melden/'), `!!document.querySelector('.mdl .issue-type')`);
  await ctx.run(`document.querySelector('.mdl textarea').focus()`);
  await ctx.wait(300);
  await ctx.capture(path.join(out, 'FR-problem.png'));
  await shut();
  const manage = async (name, re, ready) => {
    await ctx.run(more);
    await waitFor(menuOpen);
    await ctx.run(pick('/^Verwalten/'));
    await waitFor(`!!document.querySelector('.menu.open .menu-head')`);
    await ctx.wait(200);
    await open(name, pick(re), ready);
  };
  await manage('Fenster "Metadaten bearbeiten"', '/Metadaten bearbeiten/', `!!document.querySelector('.mdl .field')`);
  await shut();
  await manage('Fenster "Identifizieren"', '/Identifizieren/', `!!document.querySelector('.mdl-search')`);
  await open('...mit Treffern', `document.querySelector('.mdl-search .btn').click()`, `document.querySelectorAll('.mdl-result').length === 2`);
  await shut();
  await manage('Rueckfrage "Loeschen"', '/Vom Server löschen/', `!!document.querySelector('.mdl .btn.danger')`);
  await shut();
  await go('#/admin/users', `!!document.querySelector('.admin-user')`);
  await open('Fenster "Benutzer anlegen"', `[...document.querySelectorAll('.admin .btn')].find((b) => /Benutzer anlegen/.test(b.textContent)).click()`, `!!document.querySelector('.mdl .field')`);
  await shut();
  // Serie, die Seerr kennt: Auswahl der Staffeln und Bearbeiten einer Anfrage
  await go('#/seerr/tv/2001', `!!document.querySelector('.detail-actions button')`);
  await open('Fenster "Staffeln waehlen"', `[...document.querySelectorAll('.detail-actions button, .seerr-seasons button')].find((b) => /nfragen/.test(b.textContent)).click()`, `!!document.querySelector('.mdl')`);
  await ctx.capture(path.join(out, 'FR-staffeln.png'));
  await shut();
  check('Die Pruefung ist nicht leer: es gab Ringe zu messen', ringed > 100, String(ringed));

  // ---------- Steuerung des Players ----------
  const player = ctx.player;
  const ev = (js) => player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e)));
  const until = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(50);
    }
    return false;
  };
  const input = (e) => player.overlay.webContents.sendInputEvent(e);
  const show = () => {
    input({ type: 'mouseMove', x: 400, y: 300 });
    input({ type: 'mouseMove', x: 430, y: 320 });
  };
  const type = (keyCode) => {
    input({ type: 'keyDown', keyCode });
    input({ type: 'keyUp', keyCode });
  };
  const overlay = async (name) => {
    show();
    await ctx.wait(400);
    judge(`Player, ${name}`, await ev(RINGS));
  };
  /** Spielt einen Titel und misst die genannten Menues seiner Leiste (mit all auch sie selbst); fehlt ein Knopf oder geht sein Menue nicht auf, ist das ein Fehler. */
  const inPlayer = async (id, menus, { all = false } = {}) => {
    await ctx.run(`window.jc.play(${JSON.stringify({ resume: false, itemId: id, startTicks: 60 * 1e7 })})`);
    await until(() => player.state.phase === 'playing' && player.overlay);
    await ctx.wait(800);
    type('Tab');
    if (all) await overlay('Leiste');
    for (const title of menus) {
      show();
      const button = `[...document.querySelectorAll('.bar button')].find((b) => b.title === ${JSON.stringify(title)} && !b.hidden && !b.disabled)`;
      const there = await until(() => ev(`!!${button}`), 5000); // "Teile" und "Folgen" kommen nach
      if (there) await ev(`${button}.click()`);
      if (there && (await until(() => ev(`!!document.querySelector('.pop')`), 2500))) {
        await ctx.wait(500);
        await overlay(`Menue "${title}"`);
        await ctx.capture(path.join(out, `FR-player-${title.split(' ')[0]}.png`), player.overlay);
        type('Escape');
        await until(() => ev(`!document.querySelector('.pop')`), 2500);
        await ctx.wait(300);
      } else check(`Player, Menue "${title}": es geht auf`, false, there ? 'kein Menue' : 'kein Knopf');
    }
    await ev(`window.player.send({ type: 'close' })`);
    await until(() => !player.mpv && !player.overlay);
    await ctx.wait(400);
  };
  await inPlayer((episode ?? movie).Id, ['Ton und Untertitel', 'Qualität & Bildformat', 'Folgen', 'Kapitel', 'Tempo'], { all: true });
  state.variants = true; // "Paper Moons" besteht dann aus zwei Dateien
  await inPlayer(known.Id, ['Teile']);

  check('Keine Konsolenfehler', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass} PASS, ${fail} FAIL`);
  setAdmin(false);
  server.close();
  if (fail) process.exitCode = 1;
};
module.exports.RINGS = RINGS;
