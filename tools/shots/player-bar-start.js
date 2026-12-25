// Player-Leiste beim Start (Apple 147.20, Plan-Apple-B147 U6; JC_DEV=1, JC_FAKE_MPV=1): die Bedienung erscheint gleich in ihrer endgueltigen Form,
// kein Knopf kommt nach, waehrend sie zu sehen ist (bei Apple war es "Bild im Bild"; hier sind es die Knoepfe, die von nachgeladenen Daten abhaengen:
// "Naechste Folge" und "Folgen"). Gemessen wird ab dem ersten Bild des Fensters alle 30 ms, welche Knoepfe der Leisten zu sehen und welche noch nicht
// bedienbar sind: erste Folge einer Serie mit zurueckgehaltener Folgenliste (langsamer Server), dieselbe Serie noch einmal (Liste bekannt), ein Film,
// und die Tasten "E" und "N", waehrend die Liste noch fehlt. Bis 1.2.102 kamen beide Knoepfe nach, auch bei schnellem Server (nach etwa 0,5 s).
const path = require('node:path');
const { server, items } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(!!ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const PORT = 9318;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:${PORT}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  const debug = (q) => fetch(`http://127.0.0.1:${PORT}/__debug/${q}`, { method: 'POST' }).then((r) => r.status);
  const player = ctx.player;
  const errors = [];
  const episode = [...items.values()].find((i) => i.Type === 'Episode' && i.IndexNumber === 1 && i.ParentIndexNumber === 1) ?? [...items.values()].find((i) => i.Type === 'Episode');
  const movie = [...items.values()].find((i) => i.Type === 'Movie');

  // Sichtbare Knoepfe beider Leisten in ihrer Reihenfolge (1 = zu sehen), dazu ob die Bedienung eingeblendet ist
  const SAMPLE = `(() => {
    const all = [...document.querySelectorAll('.top .ibtn, .top .chip, .bar .ibtn, .bar .chip')];
    if (!all.length) return null;
    const seen = all.filter((b) => !b.hidden && b.getBoundingClientRect().width > 0);
    const name = (b) => b.title || b.getAttribute('aria-label') || b.textContent.trim();
    const bar = document.querySelector('.bar');
    const back = document.querySelector('.top button');
    // "on": die untere Leiste ist wirklich zu sehen (nicht nur die Klasse gesetzt); "pre": vor dem ersten Eintrag
    return { on: !!document.querySelector('.ui-on') && parseFloat(getComputedStyle(bar).opacity) > 0.02, pre: document.getElementById('ui').classList.contains('pre'), barFocus: !bar.inert,
      back: !!back && parseFloat(getComputedStyle(back.closest('.top')).opacity) > 0.5, title: document.querySelector('.titles')?.textContent.trim() ?? '',
      sig: all.map((b) => (seen.includes(b) ? 1 : 0)).join(''), names: seen.map(name), waiting: seen.filter((b) => b.disabled && b.title !== 'Kapitel').map(name) };
  })()`;
  const EPISODE_BUTTONS = /^(Folgen|Nächste Folge)/;
  const both = (names) => names.filter((n) => EPISODE_BUTTONS.test(n)).length === 2;
  /** Startet die Wiedergabe und zeichnet auf, bis `ms` nach dem Beginn; bewegt die Maus, sobald das Fenster da ist (die Bedienung blendet ein). */
  const start = async (itemId, ms, during = null) => {
    const t0 = Date.now();
    ctx.run(`window.jc.play({ itemId: '${itemId}', startTicks: ${120 * 1e7}, resume: false })`).catch(() => {});
    const line = [];
    let moved = 0;
    let hooked = false;
    while (Date.now() - t0 < ms) {
      const wc = player.overlay?.webContents;
      if (wc && !wc.isDestroyed()) {
        if (!hooked) {
          hooked = true;
          wc.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`[${e.level}] ${e.message}`));
        }
        if (moved < 6) wc.sendInputEvent({ type: 'mouseMove', x: 400 + 12 * moved, y: 300 + 9 * moved++ });
        const s = await wc.executeJavaScript(SAMPLE).catch(() => null);
        if (s) line.push({ t: Date.now() - t0, phase: player.state.phase, ...s });
      }
      if (during) await during(Date.now() - t0);
      await ctx.wait(30);
    }
    return line;
  };
  /** Wechsel der Knopfreihe, waehrend die Bedienung zu sehen ist. */
  const changes = (line) => {
    const shown = line.filter((s) => s.on);
    const list = [];
    for (let i = 1; i < shown.length; i++) if (shown[i].sig !== shown[i - 1].sig) list.push(`${shown[i].t} ms (${shown[i].phase}): ${shown[i - 1].names.length} -> ${shown[i].names.length} Knoepfe`);
    return { shown, list };
  };
  const close = async () => {
    await player.overlay?.webContents.executeJavaScript(`window.player.send({ type: 'close' })`).catch(() => {});
    const end = Date.now() + 6000;
    while (Date.now() < end && (player.mpv || player.overlay)) await ctx.wait(80);
    await ctx.wait(500);
  };

  // ---------- 1) Erste Folge einer Serie, die Folgenliste kommt erst nach drei Sekunden (langsamer Server) ----------
  await debug('delay?episodes=hold');
  let released = false;
  const slow = await start(episode.Id, 6500, async (t) => {
    if (!released && t > 3000) {
      released = true;
      await debug('delay?episodes=0');
    }
  });
  const b = changes(slow);
  const early = slow.filter((s) => s.on && s.t < 2800).at(-1);
  const end1 = slow.at(-1);
  console.log(`  Langsam: Leiste zu sehen ab ${b.shown[0]?.t} ms (${b.shown[0]?.phase}); vor der Liste wartend ${JSON.stringify(early?.waiting)}, am Ende ${JSON.stringify(end1?.names)}`);
  // Vor dem ersten Eintrag: nur der Kopf mit "Zurueck", keine leere Leiste; mit dem Eintrag blendet sie fertig ein (Titel steht)
  const before = slow.filter((s) => s.pre);
  check('Vor dem ersten Eintrag steht nur der Kopf mit "Zurück": keine leere Leiste, sie nimmt auch keinen Fokus', before.length >= 2 && before.every((s) => !s.on && !s.barFocus && s.title === '') && before.some((s) => s.back), `${before.length} Bilder, ${JSON.stringify(before.at(-1))}`.slice(0, 200));
  check('Mit dem Eintrag blendet die Leiste ein, und der Titel steht da', !!b.shown[0] && !b.shown[0].pre && b.shown[0].barFocus && b.shown[0].title.length > 3, `${b.shown[0]?.t} ms "${b.shown[0]?.title}"`);
  check('Langsamer Server: die Bedienung war schon vor der Liste zu sehen, mit "Nächste Folge" und "Folgen" an ihrem Platz', !!early && both(early.names), JSON.stringify(early?.names));
  check('...beide sind bis dahin nicht bedienbar, sonst keiner', !!early && both(early.waiting) && early.waiting.length === 2, JSON.stringify(early?.waiting));
  check('Kommt die Liste, rueckt nichts: kein Knopf kommt nach, waehrend die Bedienung zu sehen ist', b.shown.length > 40 && b.list.length === 0, b.list.join(' | '));
  check('...und beide sind dann bedienbar', both(end1.names) && end1.waiting.length === 0, JSON.stringify(end1?.waiting));
  // Die fertige Leiste (sie blendet nach drei Sekunden Ruhe aus: fuer das Bild die Maus bewegen); das Warten zeigt PB-02
  player.overlay.webContents.sendInputEvent({ type: 'mouseMove', x: 600, y: 420 });
  await ctx.wait(60);
  player.overlay.webContents.sendInputEvent({ type: 'mouseMove', x: 620, y: 440 });
  await ctx.wait(450);
  await ctx.capture(path.join(out, 'PB-01-folge.png'), player.overlay);
  await close();

  // ---------- 2) Weitere Folge derselben Serie: die Liste ist bekannt, die Knoepfe sind vom ersten Bild an bedienbar ----------
  await debug('delay?episodes=hold');
  let freed = false;
  const again = await start(episode.Id, 5000, async (t) => {
    if (!freed && t > 2500) {
      freed = true;
      await debug('delay?episodes=0');
    }
  });
  const a = changes(again);
  const first = a.shown[0];
  check('Bekannte Serie: vom ersten Bild der Bedienung an sind "Nächste Folge" und "Folgen" bedienbar, auch wenn der Server noch nicht geantwortet hat', !!first && first.t < 2400 && both(first.names) && first.waiting.length === 0, `${first?.t} ms ${JSON.stringify(first?.waiting)}`);
  check('...und nichts rueckt, wenn die frische Liste kommt', a.shown.length > 40 && a.list.length === 0 && again.at(-1).waiting.length === 0, a.list.join(' | '));
  await close();
  await debug('delay?episodes=0');

  // ---------- 3) Film: keine Knoepfe fuer Folgen, auch nicht wartend ----------
  const film = await start(movie.Id, 3500);
  const c = changes(film);
  check('Film: die Bedienung zeigt keine Knoepfe fuer Folgen, und keiner kommt nach', c.shown.length > 20 && c.list.length === 0 && film.every((s) => !s.names.some((n) => EPISODE_BUTTONS.test(n))), `${c.list.join(' | ')} ${JSON.stringify(film.at(-1)?.names)}`);
  await close();

  // ---------- 4) Tastatur waehrend des Wartens: "E" oeffnet kein leeres Fenster, "N" tut nichts ----------
  const other = [...items.values()].find((i) => i.Type === 'Episode' && i.SeriesId && i.SeriesId !== episode.SeriesId);
  if (other) {
    await debug('delay?episodes=hold');
    let pressed = null;
    const wait = await start(other.Id, 3200, async (t) => {
      const wc = player.overlay?.webContents;
      if (pressed === null && t > 1500 && wc && !wc.isDestroyed()) {
        for (const keyCode of ['E', 'N']) {
          wc.sendInputEvent({ type: 'keyDown', keyCode });
          wc.sendInputEvent({ type: 'keyUp', keyCode });
        }
        await ctx.wait(250);
        pressed = await wc.executeJavaScript(`({ pop: !!document.querySelector('.pop.open'), item: ${JSON.stringify(other.Id)} })`).catch(() => null);
      }
    });
    await ctx.capture(path.join(out, 'PB-02-wartend.png'), player.overlay);
    check('Andere Serie, Liste noch nicht da: "E" oeffnet kein Fenster, "N" wechselt nicht die Folge', !!pressed && !pressed.pop && player.cur?.item.Id === other.Id && both(wait.at(-1)?.waiting ?? []), JSON.stringify({ pressed, waiting: wait.at(-1)?.waiting }));
    await debug('delay?episodes=0');
    await close();
  } else check('Zweite Serie im Testserver vorhanden', false);

  check('Keine Konsolenfehler im Player', errors.length === 0, errors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
