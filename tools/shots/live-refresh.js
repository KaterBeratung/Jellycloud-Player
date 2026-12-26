// Live-Aktualisierung (R11 = 1.2.86, Apple 116.12 und 118.1), Mock-Server mit WebSocket auf Port 8984:
//  Verbindung:  nach der Anmeldung eine Verbindung zum Server ohne Steuerung (keine Anmeldung der Steuerung, fuer andere Geraete nicht steuerbar)
//  Nachladen:   Meldung der Mediathek -> die Startseite laedt still nach (nicht sofort, nach etwa 3 s, genau einmal, Banner und Reihen bleiben stehen);
//               mehrere Meldungen -> ein Nachladen im Mindestabstand; leere Meldung -> nichts; Spielstand wartet seinen Abstand ab, eine Meldung der
//               Mediathek zieht vor; unter dem Player nichts, nach dem Schliessen einmal nachgeholt; verdecktes Fenster: Verbindung zu, nichts kommt an; wieder
//               sichtbar: wieder offen, und ein Nachladen, das beim Verdecken schon geplant war, wird nachgeholt (1.2.129)
//  Bilder:      getauschte Bilder (Apple 118.1) erscheinen im Banner (sanft ueberblendet), auf den Karten und im Kopf der offenen Detailseite, ohne dass die
//               Seite neu aufgebaut wird
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/live-refresh.js
const path = require('node:path');
const { server, state, items, children, MOVIES_VIEW, TOKEN, USER } = require('../mock-server');

module.exports = async (ctx) => {
  let pass = 0;
  let fail = 0;
  const check = (name, ok, detail = '') => {
    if (ok) pass++;
    else fail++;
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const consoleErrors = [];
  ctx.win.webContents.on('console-message', (e) => {
    if (e.level === 'error' || e.level >= 3) consoleErrors.push(`${e.message} (${e.sourceId}:${e.lineNumber})`);
  });
  const PORT = 8984;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  ctx.win.setContentSize(1440, 900);
  await ctx.wait(400);
  const until = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(60);
    }
    return false;
  };
  const waitFor = (js, ms = 8000) => until(() => ctx.run(js), ms);
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    if (ready) await waitFor(ready, 9000);
    await ctx.wait(300);
  };
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const logAt = (at) => state.log.filter((l) => l.at === at);
  const reads = () => state.resumeReads;
  const other = `MediaBrowser Client="Test", Device="Zweitgeraet", DeviceId="zweitgeraet", Version="1", Token="${TOKEN}"`;
  const controllable = () => fetch(`${BASE}/Sessions?ControllableByUserId=${USER.Id}&ActiveWithinSeconds=90`, { headers: { Authorization: other } }).then((r) => r.json());
  /** Wartet, bis die Startseite nachgeladen hat (oder die Zeit um ist); liefert die Millisekunden seit `t0` oder null. */
  const reloadAfter = async (r0, t0, ms) => ((await until(() => reads() > r0, ms)) ? Date.now() - t0 : null);
  const tagOf = (src) => /[?&]tag=([^&]*)/.exec(src ?? '')?.[1] ?? null;

  state.log.length = 0;
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  const homeReady = await waitFor(`!!document.querySelector('.home .hero-slide .hero-bg img') && document.querySelectorAll('.home .rows .row:not(.loading)').length > 1`, 12000);
  check('Startseite steht (Banner und Reihen)', homeReady);

  // ================= Verbindung ohne Steuerung =================
  const upgraded = await until(() => logAt('socket:upgrade').length > 0, 6000);
  const up = logAt('socket:upgrade')[0];
  check('Nach der Anmeldung: Verbindung /socket offen, Token nur im Kopf', upgraded && up?.path === '/socket' && up?.authHeader === true && up?.tokenInUrl === false, JSON.stringify(up));
  await ctx.wait(500);
  // Die Anmeldung meldet die Faehigkeiten der App ohne Steuerung (backend.js); die Live-Verbindung meldet keine
  const caps = logAt('/Sessions/Capabilities/Full').map((l) => l.SupportsMediaControl);
  check('...ohne Anmeldung der Steuerung und fuer andere Geraete nicht steuerbar', caps.every((c) => c === false) && !(await controllable()).some((s) => s.DeviceId === up?.deviceId), JSON.stringify(caps));
  await ctx.wait(3000); // die erste Startseite ist fertig, nichts laedt mehr

  // ================= Eine Meldung der Mediathek =================
  await ctx.run(`document.querySelector('.home .hero')._live = 1`);
  let r0 = reads();
  let t0 = Date.now();
  check('Meldung „neu in der Mediathek“ erreicht die App', (await debug('push?type=library')).sent === 1);
  await ctx.wait(1500);
  const early = reads() > r0;
  const after = await reloadAfter(r0, t0, 6000);
  check('Meldung der Mediathek: die Startseite laedt still nach, nicht sofort, nach etwa 3 s', !early && after !== null && after >= 2500 && after < 5000, `${after} ms`);
  const soft = await ctx.run(`({ same: document.querySelector('.home .hero')?._live === 1, skeletons: document.querySelectorAll('.home .rows .sk, .home .hero-skeleton').length })`);
  await ctx.wait(1500);
  check('...genau einmal, Banner bleibt stehen, keine Platzhalter', reads() === r0 + 1 && soft.same && soft.skeletons === 0, JSON.stringify({ reloads: reads() - r0, ...soft }));

  // ================= Mehrere Meldungen: ein Nachladen im Mindestabstand =================
  r0 = reads();
  t0 = Date.now();
  for (const type of ['updated', 'library', 'userdata']) await debug(`push?type=${type}`);
  await ctx.wait(4500);
  const tooSoon = reads() > r0;
  const gapped = await reloadAfter(r0, t0, 9000);
  await ctx.wait(3500);
  check('Drei Meldungen kurz nach dem Nachladen: ein Nachladen, erst nach dem Mindestabstand von 10 s', !tooSoon && gapped !== null && reads() === r0 + 1, `${gapped} ms nach den Meldungen, ${reads() - r0} mal`);

  // ================= Leere Meldung und Spielstand; die Mediathek zieht vor =================
  r0 = reads();
  await debug('push?type=empty');
  await debug('push?type=userdata');
  await ctx.wait(11500);
  check('Leere Meldung (nur Ordner) laedt nicht; der Spielstand wartet seinen Abstand von 60 s ab', reads() === r0, `${reads() - r0} mal`);
  t0 = Date.now();
  await debug('push?type=updated');
  const pulled = await reloadAfter(r0, t0, 6000);
  await ctx.wait(1500);
  check('...eine Meldung der Mediathek zieht das Nachladen vor (nach 3 s, einmal fuer beide)', pulled !== null && pulled < 5000 && reads() === r0 + 1, `${pulled} ms, ${reads() - r0} mal`);

  // ================= Unter dem Player nichts, danach einmal =================
  const player = (event, info) => ctx.win.webContents.send(`player:${event}`, info); // wie main.js: erst "active" aus, "closed", sobald der Server die Stelle hat
  player('active', true);
  r0 = reads();
  await debug('push?type=library');
  await ctx.wait(11000);
  await debug('push?type=updated');
  await ctx.wait(4000);
  const underPlayer = reads() - r0;
  player('active', false);
  await ctx.wait(400);
  const early2 = reads() - r0;
  player('closed', { itemId: null });
  await until(() => reads() > r0, 2000);
  await ctx.wait(1500);
  check('Waehrend der Player offen ist: kein Nachladen', underPlayer === 0 && early2 === 0, `${underPlayer} mal`);
  check('...nach dem Schliessen wird es nachgeholt, einmal fuer beide Meldungen', reads() === r0 + 1, `${reads() - r0} mal`);
  r0 = reads();
  player('closed', { itemId: null });
  await ctx.wait(1000);
  check('...danach ist nichts mehr offen: das naechste Schliessen laedt nicht noch einmal', reads() === r0, `${reads() - r0} mal`);

  // ================= Verdecktes Fenster =================
  const hide = () => ctx.run(`Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' }); document.dispatchEvent(new Event('visibilitychange'))`);
  const show = () => ctx.run(`delete document.visibilityState; document.dispatchEvent(new Event('visibilitychange'))`);
  await debug('push?type=library');
  await ctx.wait(500);
  r0 = reads();
  await hide();
  await ctx.wait(4500);
  const whileHidden = reads() - r0;
  await show();
  await until(() => reads() > r0, 2000);
  await ctx.wait(1500);
  check('Beim Verdecken war ein Nachladen geplant, kurze Pause: solange nichts, bei der Rueckkehr gleich nachgeholt, einmal', whileHidden === 0 && reads() === r0 + 1, `${whileHidden} / ${reads() - r0} mal`);
  await until(() => logAt('socket:upgrade').length > logAt('socket:close').length, 5000);
  const closes = logAt('socket:close').length;
  await hide();
  const closed = await until(() => logAt('socket:close').length > closes, 4000);
  await ctx.wait(300);
  check('Fenster verdeckt: Verbindung zu, Meldungen erreichen die App nicht', closed && (await debug('push?type=library')).sent === 0);
  const ups = logAt('socket:upgrade').length;
  await show();
  check('Wieder sichtbar: Verbindung wieder offen', await until(() => logAt('socket:upgrade').length > ups, 5000));
  await ctx.wait(500);

  // ================= Getauschte Bilder: Banner und Karten =================
  const before = await ctx.run(`(() => {
    const slide = document.querySelector('.home .hero-slide');
    const card = document.querySelector('.home .rows .row .card img');
    return { bg: [...slide.querySelectorAll(':scope > .hero-bg img')].at(-1)?.src, logo: slide.querySelector('.hero-logo')?.src ?? null, card: card?.src, cards: document.querySelectorAll('.home .rows .card img').length };
  })()`);
  r0 = reads();
  check('Getauschte Bilder (Testserver): Meldung „geändert“ erreicht die App', (await debug('images?rev=1')).sent === 1);
  const swapped = await waitFor(`(() => {
    const slide = document.querySelector('.home .hero-slide');
    const bg = [...slide.querySelectorAll(':scope > .hero-bg img')].at(-1)?.src ?? '';
    const card = document.querySelector('.home .rows .row .card img')?.src ?? '';
    return /[?&]tag=[^&]*r1(&|$)/.test(bg) && /[?&]tag=[^&]*r1(&|$)/.test(card);
  })()`, 16000);
  const mid = await ctx.run(`document.querySelector('.home .hero-slide').querySelectorAll(':scope > .hero-bg').length`);
  await ctx.wait(2200);
  const now = await ctx.run(`(() => {
    const slide = document.querySelector('.home .hero-slide');
    const imgs = [...document.querySelectorAll('.home .rows .card img')];
    return { bgs: slide.querySelectorAll(':scope > .hero-bg').length, bg: slide.querySelector(':scope > .hero-bg img')?.src, loaded: !!slide.querySelector(':scope > .hero-bg img.loaded'), logo: slide.querySelector('.hero-logo')?.src ?? null,
      fresh: imgs.filter((i) => /[?&]tag=[^&]*r1(&|$)/.test(i.src)).length, cards: imgs.length, same: document.querySelector('.home .hero')?._live === 1 };
  })()`);
  check('Banner: das neue Bild steht nach der Meldung da (neues Tag), das alte blendet aus und geht', swapped && now.bgs === 1 && now.loaded && tagOf(now.bg) === `${tagOf(before.bg)}r1`, JSON.stringify({ mid, bgs: now.bgs, before: tagOf(before.bg), after: tagOf(now.bg) }));
  check('...Logo ebenfalls neu, das Banner selbst bleibt stehen', now.same && (before.logo === null || tagOf(now.logo) === `${tagOf(before.logo)}r1`), JSON.stringify({ before: tagOf(before.logo), after: tagOf(now.logo) }));
  check('Karten der Reihen zeigen die neuen Bilder', now.fresh === now.cards && now.cards > 0, `${now.fresh}/${now.cards}`);
  await ctx.capture(path.join(out, 'LR-01-startseite-neue-bilder.png'));

  // ================= Getauschte Bilder: Kopf der offenen Detailseite =================
  const movie = items.get(children.get(MOVIES_VIEW.Id)[0]);
  await go(`#/item/${movie.Id}`, `!!document.querySelector('.detail .detail-bd-img img.loaded')`);
  await ctx.wait(1500);
  const d0 = await ctx.run(`(() => { document.querySelector('.detail')._live = 1; return { bg: [...document.querySelectorAll('.detail-bd > .detail-bd-img img')].at(-1)?.src, logo: document.querySelector('.detail-info .detail-logo')?.src ?? null }; })()`);
  await debug('images?rev=2');
  const dSwapped = await waitFor(`/[?&]tag=[^&]*r2(&|$)/.test([...document.querySelectorAll('.detail-bd > .detail-bd-img img')].at(-1)?.src ?? '')`, 16000);
  await ctx.wait(2200);
  const d1 = await ctx.run(`({ bgs: document.querySelectorAll('.detail-bd > .detail-bd-img').length, bg: document.querySelector('.detail-bd > .detail-bd-img img')?.src, logo: document.querySelector('.detail-info .detail-logo')?.src ?? null,
    same: document.querySelector('.detail')?._live === 1, anim: getComputedStyle(document.querySelector('.detail-bd > .detail-bd-img')).animationName })`);
  check('Detailseite: neues Hintergrundbild an seinem Platz, das alte geht, die Seite bleibt stehen', dSwapped && d1.bgs === 1 && d1.same && tagOf(d1.bg) === tagOf(d0.bg).replace(/r1$/, 'r2'), JSON.stringify({ before: tagOf(d0.bg), after: tagOf(d1.bg), bgs: d1.bgs, same: d1.same }));
  check('...ohne erneuten Einstieg (kein Zoom), Logo ebenfalls neu', d1.anim === 'none' && (d0.logo === null || tagOf(d1.logo) === tagOf(d0.logo).replace(/r1$/, 'r2')), JSON.stringify({ anim: d1.anim, before: tagOf(d0.logo), after: tagOf(d1.logo) }));
  await ctx.capture(path.join(out, 'LR-02-detail-neues-bild.png'));

  await debug('images?rev=0');
  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  await debug('socket?drop=1');
  server.closeAllConnections?.();
  server.close();
  if (fail) process.exitCode = 1;
};
