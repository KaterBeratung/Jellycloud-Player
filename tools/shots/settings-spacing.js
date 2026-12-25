// Abstaende der Einstellungen (Wunsch des Nutzers vom 5.12.2026, Plan-Apple-B115 Q1): jeder Bereich, gemessen an denselben Regeln.
// Zeilen 18 px oben und unten, 22 px seitlich; Text und Bedienelement an derselben Kante in jeder Gruppe; Bloecke 28 px auseinander;
// Gruppentitel 10 px ueber der Gruppe, Hinweis darunter 8 px; jede Zeile mittig zu ihrem Bedienelement. Bilder je Bereich oben und unten.
//   powershell -NoProfile -ExecutionPolicy Bypass -File tools\test-shots.ps1 -Names settings-spacing
const path = require('node:path');
const { server } = require('../mock-server');

const SECTIONS = ['account', 'behavior', 'subtitles', 'network', 'video', 'audio', 'appearance', 'home', 'libraries', 'seerr', 'notifications', 'discord', 'general', 'about'];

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
    await ctx.run(`location.hash = '#/settings/${section}'`);
    await waitFor(`!!document.querySelector('.snav.on[href="#/settings/${section}"]')`);
    await ctx.wait(700); // page-in der Tafel
  };

  // Messung im Fenster: alles in CSS-Pixeln, gerundet auf 0,5
  const MEASURE = `(() => {
    const r2 = (v) => Math.round(v * 2) / 2;
    const vis = (el) => el && el.offsetParent !== null && !el.hidden;
    const panel = document.querySelector('.settings-panel');
    const issues = [];
    const info = [];
    const blocks = [...panel.querySelectorAll('.settings-block')].filter(vis);
    const stacks = [...panel.querySelectorAll('.settings-stack')].filter(vis);
    // Abstaende zwischen Bloecken eines Stapels
    for (const st of stacks) {
      const kids = [...st.children].filter(vis);
      for (let i = 1; i < kids.length; i++) {
        const gap = r2(kids[i].getBoundingClientRect().top - kids[i - 1].getBoundingClientRect().bottom);
        if (gap !== 28) issues.push({ what: 'Abstand Block', gap, before: kids[i - 1].className, after: kids[i].className, text: (kids[i].querySelector('.group-title')?.textContent || kids[i].textContent).trim().slice(0, 40) });
      }
    }
    // Bloecke, die ausserhalb eines Stapels aufeinander folgen (eigener Behaelter eines Abschnitts): derselbe Abstand
    for (const b of blocks) {
      if (b.parentElement.classList.contains('settings-stack')) continue;
      let prev = b.previousElementSibling;
      while (prev && !vis(prev)) prev = prev.previousElementSibling;
      if (!prev?.classList.contains('settings-block')) continue;
      const gap = r2(b.getBoundingClientRect().top - prev.getBoundingClientRect().bottom);
      if (gap !== 28) issues.push({ what: 'Abstand Block ausserhalb eines Stapels', gap, parent: b.parentElement.className, text: (b.querySelector('.group-title')?.textContent || b.textContent).trim().slice(0, 40) });
    }
    for (const b of blocks) {
      const title = b.querySelector(':scope > .group-title');
      const group = b.querySelector(':scope > .settings-group');
      const foot = [...b.querySelectorAll(':scope > .group-foot')].find(vis);
      const name = (title?.textContent || '').trim().slice(0, 40);
      if (title && group && vis(title)) {
        const gap = r2(group.getBoundingClientRect().top - title.getBoundingClientRect().bottom);
        if (gap !== 0) issues.push({ what: 'Titel bis Gruppe', name, gap });
        const tcs = getComputedStyle(title);
        if (tcs.paddingLeft !== '8px' || tcs.paddingBottom !== '10px') issues.push({ what: 'Titel-Innenabstand', name, pad: tcs.padding });
      }
      if (group && foot) {
        const gap = r2(foot.getBoundingClientRect().top - group.getBoundingClientRect().bottom);
        const fcs = getComputedStyle(foot);
        if (gap !== 0 || fcs.paddingTop !== '8px' || fcs.paddingLeft !== '8px') issues.push({ what: 'Gruppe bis Hinweis', name, gap, pad: fcs.padding });
      }
      // Zeilen der Gruppe
      if (group) {
        // Innenkante der Gruppe: ihr Rand zaehlt nicht zum Zeilenabstand (je nach Skalierung des Bildschirms 1, 0,8 oder 0,67 px breit)
        const outer = group.getBoundingClientRect();
        const gcs = getComputedStyle(group);
        const gr = { left: outer.left + parseFloat(gcs.borderLeftWidth), right: outer.right - parseFloat(gcs.borderRightWidth) };
        const rows = [...group.children].filter(vis);
        for (const row of rows) {
          const cs = getComputedStyle(row);
          const label = (row.querySelector('.setting-label, .link-row-label, .slist-name')?.textContent || row.textContent).trim().slice(0, 36);
          // eigene Zeilenarten (Profile, Reihen, Karte, Tastenkuerzel ...): seitlich dieselbe Kante wie jede Zeile, sonst nur zur Ansicht
          if (!row.classList.contains('setting')) {
            info.push({ name, cls: row.className, pad: cs.padding, h: r2(row.getBoundingClientRect().height), label });
            if (row.className !== 'home-rows' && cs.paddingLeft !== '22px' && cs.paddingLeft !== '44px') issues.push({ what: 'Eigene Zeile: Kante links', name, cls: row.className, pad: cs.padding });
            continue;
          }
          if (cs.paddingTop !== '18px' || cs.paddingBottom !== '18px' || cs.paddingLeft !== '22px' || cs.paddingRight !== '22px') issues.push({ what: 'Zeilen-Innenabstand', name, label, pad: cs.padding, cls: row.className });
          const text = row.querySelector(':scope > .setting-text');
          const ctl = row.querySelector(':scope > .setting-control');
          if (text && vis(text)) {
            const tl = r2(text.getBoundingClientRect().left - gr.left);
            if (tl !== 22) issues.push({ what: 'Text-Kante', name, label, left: tl });
          }
          if (ctl && vis(ctl) && ctl.getBoundingClientRect().width > 0 && !row.classList.contains('wide')) {
            const cr = ctl.getBoundingClientRect();
            const right = r2(gr.right - cr.right);
            // Bedienelement nicht umgebrochen: rechts buendig und mittig zur Zeile
            const wrapped = text && cr.top >= text.getBoundingClientRect().bottom - 1;
            if (!wrapped && right !== 22) issues.push({ what: 'Bedienelement rechts', name, label, right });
            if (!wrapped && text) {
              const tr = text.getBoundingClientRect();
              const d = r2((cr.top + cr.bottom) / 2 - (tr.top + tr.bottom) / 2);
              if (Math.abs(d) > 1) issues.push({ what: 'nicht mittig', name, label, d });
            }
            // die Kante des sichtbaren Bedienelements (Knopf, Feld, Schalter) statt des Rahmens
            const inner = [...ctl.children].filter(vis);
            const lastRight = inner.length ? Math.max(...inner.map((e) => e.getBoundingClientRect().right)) : cr.right;
            const innerRight = r2(gr.right - lastRight);
            if (!wrapped && Math.abs(innerRight - right) > 1) issues.push({ what: 'Inhalt nicht an der Kante', name, label, innerRight, right });
          }
          if (row.classList.contains('wide') && ctl) {
            const cl = r2(ctl.getBoundingClientRect().left - gr.left);
            if (cl !== 22) issues.push({ what: 'Breite Zeile: Inhalt links', name, label, left: cl });
          }
        }
      }
    }
    // Was nicht in einem Block steht (Kopf, Karten, Listen)
    const loose = [...panel.querySelectorAll(':scope > *, :scope > .settings-stack > *')].filter((e) => vis(e) && !e.classList.contains('settings-block') && !e.classList.contains('settings-stack')).map((e) => ({ cls: e.className, top: r2(e.getBoundingClientRect().top), h: r2(e.getBoundingClientRect().height) }));
    // Einleitung ueber dem ersten Block: eingerueckt wie Titel und Hinweise
    for (const intro of panel.querySelectorAll('.settings-intro')) if (getComputedStyle(intro).paddingLeft !== '8px') issues.push({ what: 'Einleitung nicht eingerueckt' });
    const pr = panel.getBoundingClientRect();
    const firstEl = [...panel.querySelectorAll('.settings-stack > *, .settings-panel > :not(.settings-stack)')].find(vis)?.getBoundingClientRect();
    return { issues, info, loose, panelTop: r2(pr.top), firstBlockTop: firstEl ? r2(firstEl.top) : null, height: r2(panel.scrollHeight), vh: innerHeight, sw: devicePixelRatio };
  })()`;

  const seen = {};
  for (const s of SECTIONS) {
    await open(s);
    if (s === 'about') {
      const symbols = await ctx.run(`[...document.querySelectorAll('.settings-nav .snav')].map(row => {
        const svg = row.querySelector('svg');
        const rect = svg?.getBoundingClientRect();
        return { path: svg?.querySelector('path')?.getAttribute('d'), width: rect?.width, height: rect?.height };
      })`);
      const paths = new Set(Object.entries(require('../../src/renderer/js/phosphor.json'))
        .filter(([name]) => name.endsWith('-fill')).map(([, d]) => d));
      check('Alle Rubriken mit eigenem gefuellten Symbol, auch bei aktiver Auswahl',
        symbols.length === SECTIONS.length && new Set(symbols.map(i => i.path)).size === symbols.length &&
        symbols.every(i => paths.has(i.path) && i.width === 20 && i.height === 20));
    }
    const m = await ctx.run(MEASURE);
    seen[s] = m;
    console.log(`\n== ${s}: Tafel oben ${m.panelTop}, erster Block ${m.firstBlockTop}, Hoehe ${m.height}, lose: ${JSON.stringify(m.loose)}`);
    for (const i of m.issues) console.log(`   - ${JSON.stringify(i)}`);
    for (const i of m.info) console.log(`   (eigene Zeile) ${JSON.stringify(i)}`);
    // Gerollt wird die Seite in #view, nicht im Dokument
    await ctx.run(`document.querySelector('#view').scrollTo(0, 0)`);
    await ctx.wait(250);
    await ctx.capture(path.join(out, `spacing-${s}-1.png`));
    if (m.height > m.vh - 80) {
      await ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollTo(0, v.scrollHeight); })()`);
      await ctx.wait(350);
      await ctx.capture(path.join(out, `spacing-${s}-2.png`));
    }
    if (s === 'appearance') {
      // Apple 147.23 (dort lief der Inhalt im Blatt der Einstellungen ohne Abdunklung unter dem Titel durch): gerollt deckt die Kopfzeile ganz
      await ctx.run(`document.querySelector('#view').scrollTo(0, 300)`);
      await ctx.wait(600);
      const head = await ctx.run(`(() => {
        const bar = document.querySelector('.topbar');
        const veil = getComputedStyle(bar, '::after');
        const alpha = Number((veil.backgroundColor.match(/[\\d.]+/g) || [])[3] ?? 1);
        const top = (sel) => Math.round(document.querySelector(sel).getBoundingClientRect().top);
        return { scrolled: bar.classList.contains('scrolled'), opacity: Number(veil.opacity), alpha, blur: /blur/.test(veil.backdropFilter), bar: Math.round(bar.getBoundingClientRect().bottom), nav: top('.settings-nav .snav'), panel: top('.settings-panel') };
      })()`);
      check('Gerollt deckt die Kopfzeile ueber ihre ganze Hoehe (Glas mit Weichzeichner); die Liste der Bereiche bleibt darunter stehen, die Tafel laeuft darunter durch',
        head.scrolled && head.opacity === 1 && head.alpha >= 0.7 && head.blur && head.nav >= head.bar && head.panel < head.bar, JSON.stringify(head));
      await ctx.capture(path.join(out, 'spacing-appearance-kopf.png'));
    }
    await ctx.run(`document.querySelector('#view').scrollTo(0, 0)`);
  }
  const all = Object.entries(seen).flatMap(([s, m]) => m.issues.map((i) => ({ s, ...i })));
  const tops = new Set(Object.values(seen).map((m) => m.firstBlockTop).filter((v) => v !== null));
  check('Jeder Bereich beginnt auf derselben Hoehe', tops.size <= 1, [...tops].join(', '));
  check('Keine Abweichung von den Abstandsregeln', all.length === 0, `${all.length} Funde`);
  check('Keine Konsolenfehler oder -warnungen', errors.length === 0, errors.slice(0, 4).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
