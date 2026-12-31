// "Auf diesem Geraet fortsetzen" (P19, nach HandoffOffer, RemoteControlChannel und den zwoelf Regeln der Apple-App), Mock-Server mit WebSocket auf Port 8983:
//  Quelle: waehrend der Wiedergabe Steuerung angemeldet und Kanal offen (Token nur im Kopf, Lebenszeichen), Pause/Fortsetzen/Wechsel von aussen, Unlesbares
//          uebergangen, Stopp von einem anderen Geraet schliesst wie der eigene Knopf (genaue Stelle), danach Kanal zu und Steuerung abgemeldet
//  Ziel:   Kapsel auf Start, Filme, Serien und Anfragen ("Laeuft auf <Geraet>", Titel), eine Abfrage alle 5 s fuer alle vier, fremde Konten nie; beim Wechsel
//          zwischen ihnen steht sie, ohne aus- und wieder einzublenden, verdeckt keinen letzten Eintrag und keinen Hinweis (Wechsel der Adresse); nicht in der
//          Suche und nicht auf Unterseiten, "Laeuft gerade" oben bleibt dort; seit 1.2.32 (Build 98 der Apple-App): Aufklappen zur Steuerkarte ohne Sprung, Fernbedienung Pause/Abspielen (nie
//          PlayPause, erwarteter Stand sofort), Escape und Klick daneben klappen zu, "Laeuft gerade" oben mit Blatt (Administrator: fremde Streams nur
//          ansehen); "Hier fortsetzen" haelt dort an und spielt hier an der gemeldeten Stelle weiter; mehrere Geraete in der Karte; anderer Titel oder nicht
//          steuerbar: Meldung, nichts startet; Einstellung aus: keine Kapsel
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/handoff.js
const path = require('node:path');
const { server, state, items, TOKEN, USER } = require('../mock-server');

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
  const PORT = 8983;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  ctx.win.setContentSize(1440, 900);
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(60);
    }
    return false;
  };
  const until = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(60);
    }
    return false;
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    if (ready) await waitFor(ready, 9000);
    await ctx.wait(300);
  };
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const logAt = (at) => state.log.filter((l) => l.at === at);
  // Die App fragt seit 1.2.32 einmal fuer beides (Angebote und "Laeuft gerade", ohne ControllableByUserId); die Uebernahme liest frisch mit
  const polls = () => logAt('GET /Sessions overview').length;
  const movies = [...items.values()].filter((i) => i.Type === 'Movie' && i.MediaSources?.length);
  const [movieA, movieB] = movies;
  const auth = `MediaBrowser Client="Test", Device="Zweitgeraet", DeviceId="zweitgeraet", Version="1", Token="${TOKEN}"`;
  const sessionsNow = () => fetch(`${BASE}/Sessions?ControllableByUserId=${USER.Id}&ActiveWithinSeconds=90`, { headers: { Authorization: auth } }).then((r) => r.json());

  // ================= Quelle: dieses Geraet spielt, ein anderes steuert =================
  state.log.length = 0;
  const playErr = await ctx.run(`window.jc.play({ itemId: '${movieA.Id}', resume: false }).then(() => null, (e) => e.message)`);
  const started = await until(() => ctx.player.active && logAt('/Sessions/Playing').length > 0, 15000);
  check('Wiedergabe laeuft (Testplayer)', !playErr && started, playErr ?? '');
  const upgraded = await until(() => logAt('socket:upgrade').length > 0, 6000);
  const caps = logAt('/Sessions/Capabilities/Full').at(-1);
  const up = logAt('socket:upgrade')[0];
  check('Waehrend der Wiedergabe: Steuerung angemeldet (SupportsMediaControl) und Steuerkanal /socket offen', upgraded && caps?.SupportsMediaControl === true && up?.path === '/socket', JSON.stringify({ caps: caps?.SupportsMediaControl, up }));
  const selfClient = (await sessionsNow()).find((s) => s.DeviceId === up?.deviceId)?.Client;
  // Programmname mit Plattform seit 1.2.45 (Apple Build 110: "Jellycloud macOS")
  check('...das Token nur im Kopf, nie in der Adresse; Programmname "Jellycloud Windows"', up?.authHeader === true && up?.tokenInUrl === false && selfClient === 'Jellycloud Windows', JSON.stringify({ ...up, client: selfClient }));
  check('...auf die Forderung nach Lebenszeichen antwortet die App', await until(() => logAt('socket:KeepAlive').length > 0, 4000));
  const self = (await sessionsNow()).find((s) => s.DeviceId === up?.deviceId);
  check('Fuer andere Geraete steuerbar: die eigene Sitzung mit SupportsRemoteControl und dem laufenden Titel', self?.SupportsRemoteControl === true && self?.NowPlayingItem?.Id === movieA.Id, JSON.stringify(self));
  await until(() => ctx.player.state.phase === 'playing', 6000);
  await debug('socket?command=Pause');
  check('Pause von aussen: haelt an', await until(() => ctx.player.state.paused === true, 4000));
  await debug('socket?command=Unpause');
  check('Unpause: laeuft weiter', await until(() => ctx.player.state.paused === false, 4000));
  await debug('socket?command=PlayPause');
  check('PlayPause: wechselt', await until(() => ctx.player.state.paused === true, 4000));
  await debug('socket?command=PlayPause');
  await until(() => ctx.player.state.paused === false, 4000);
  await debug(`socket?send=${encodeURIComponent('kein JSON')}`);
  await debug('socket?command=Seek');
  await debug(`socket?send=${encodeURIComponent('{"MessageType":"Play","Data":{"ItemIds":["x"],"PlayCommand":"PlayNow"}}')}`);
  await ctx.wait(600);
  check('Unlesbares, Springen und Abspielen von aussen werden uebergangen', ctx.player.active && ctx.player.state.paused === false && ctx.player.cur?.item.Id === movieA.Id);
  await ctx.wait(1500); // ein Stueck Wiedergabe, damit die Stelle nicht null ist
  const r = await fetch(`${BASE}/Sessions/${self?.Id}/Playing/Stop`, { method: 'POST', headers: { Authorization: auth } });
  const closed = await until(() => !ctx.player.active, 6000);
  // Die Stopped-Meldung geht im Hintergrund raus (Schliessen wartet nicht auf den Server): kurz auf ihr Eintreffen warten
  await until(() => logAt('/Sessions/Playing/Stopped').some((l) => l.ItemId === movieA.Id), 4000);
  const stopped = logAt('/Sessions/Playing/Stopped').at(-1);
  check('Stopp von einem anderen Geraet: der Player schliesst wie ueber seinen Knopf und meldet die genaue Stelle', r.status === 204 && closed && stopped?.ItemId === movieA.Id && stopped?.PositionTicks > 0, JSON.stringify(stopped));
  check('...danach Kanal zu und Steuerung abgemeldet', await until(() => logAt('socket:close').length > 0 && logAt('/Sessions/Capabilities/Full').at(-1)?.SupportsMediaControl === false, 5000));
  await ctx.wait(400);
  check('...und die Sitzung ist nicht mehr steuerbar (kein Kanal, nichts angeboten)', !(await sessionsNow()).some((s) => s.DeviceId === up?.deviceId));

  // ================= Ziel: ein anderes Geraet spielt, dieses uebernimmt =================
  const HOME = `!!document.querySelector('.home .rows .row')`;
  await debug('session?clear=1');
  await go('#/home', HOME);
  await ctx.wait(500);
  const capsule = () => ctx.run(`(() => { const e = document.querySelector('.handoff'); if (!e || e.hidden || !e.classList.contains('in')) return null; const r = e.getBoundingClientRect(); return { title: e.querySelector('.handoff-title')?.textContent, detail: e.querySelector('.handoff-detail')?.textContent, label: e.querySelector('.handoff-btn')?.getAttribute('aria-label'), open: e.classList.contains('open'), rows: [...e.querySelectorAll('.handoff-row')].map((x) => ({ title: x.querySelector('.handoff-row-title')?.textContent, device: x.querySelector('.handoff-row-device')?.textContent, time: x.querySelector('.handoff-row-time')?.textContent, toggle: x.querySelector('.handoff-toggle')?.getAttribute('aria-label') })), w: Math.round(r.width), h: Math.round(r.height), top: Math.round(r.top), bottom: Math.round(innerHeight - r.bottom), cx: Math.round(r.left + r.width / 2 - innerWidth / 2), pad: parseFloat(getComputedStyle(document.querySelector('#view > .page')).paddingBottom) }; })()`);
  /** Aufklappen und "Hier fortsetzen" des ersten Geraets (der Weg der Uebernahme seit 1.2.32) */
  const hereFirst = async () => {
    await ctx.run(`document.querySelector('.handoff-btn')?.click()`);
    await waitFor(`document.querySelector('.handoff')?.classList.contains('open')`, 2000);
    await ctx.wait(350);
    await ctx.run(`document.querySelector('.handoff-row .handoff-here')?.click()`);
  };
  const npButton = () => ctx.run(`(() => { const b = document.querySelector('.tool.now-playing'); if (!b || b.hidden) return null; const p = document.querySelector('.tool.who'); return { label: b.getAttribute('aria-label'), leftOfProfile: b.nextElementSibling?.matches('.gcast-btn') && b.nextElementSibling.nextElementSibling === p }; })()`);
  check('Ohne andere Wiedergabe: keine Kapsel', (await capsule()) === null);
  check('...und kein "Laeuft gerade" oben', (await npButton()) === null);
  const p0 = polls();
  await debug(`session?device=${encodeURIComponent('Wohnzimmer Apple TV')}&item=${movieB.Id}&at=120`);
  await debug(`session?device=${encodeURIComponent('Fremdes Tablet')}&item=${movieA.Id}&user=other&at=300`);
  const shown = await until(async () => !!(await capsule()), 8000);
  await ctx.wait(500); // die Kapsel gleitet herein: erst danach messen
  const c1 = await capsule();
  check('Spielt ein anderes Geraet des Kontos: Kapsel "Laeuft auf <Geraet>" mit dem Titel (Build 98)', shown && c1.title === 'Läuft auf Wohnzimmer Apple TV' && c1.detail === movieB.Name && !c1.open, JSON.stringify(c1));
  check('...das fremde Konto erscheint nicht', !/Fremdes/.test(JSON.stringify(c1)) && c1.rows.length === 1);
  check('...unten mittig, hoechstens 460 breit; die Startseite bekommt am Ende Platz', c1 && c1.w <= 460 && c1.w >= 300 && Math.abs(c1.cx) <= 2 && c1.bottom >= 16 && c1.pad === 140, JSON.stringify(c1));
  check('...fuer Bildschirmleser benannt', /^Läuft auf Wohnzimmer Apple TV: .+\. Aufklappen$/.test(c1?.label ?? ''), c1?.label);
  const np1 = await npButton();
  check('"Laeuft gerade" oben links neben dem Profil, benannt mit der Zahl der Streams (ohne Zahl im Symbol)', np1?.leftOfProfile === true && np1.label === 'Läuft gerade, 1 Stream', JSON.stringify(np1));

  // Lange Titel (seit 1.2.35, Bericht des Nutzers: abgeschnitten): in Kapsel und Karte bis zu zwei Zeilen, erst danach "...", der ganze Titel im Tooltip
  const nameB = movieB.Name;
  const twoLine = 'Der Herr der Ringe: Die Rückkehr des Königs (Extended Edition)';
  const textBox = (sel) => `(() => { const e = document.querySelector(${JSON.stringify(sel)}); if (!e) return null; const lh = parseFloat(getComputedStyle(e).lineHeight); return { text: e.textContent, tip: e.title, lines: Math.round(e.clientHeight / lh), cut: e.scrollHeight > e.clientHeight + 1 || e.scrollWidth > e.clientWidth + 1 }; })()`;
  const longMeasure = async (name) => {
    movieB.Name = name;
    await until(async () => (await capsule())?.detail === name, 8000);
    await ctx.wait(300);
    const cap = await ctx.run(textBox('.handoff-detail'));
    const capBox = await capsule();
    const capH = capBox?.h;
    const capBottom = capBox?.bottom;
    await ctx.run(`document.querySelector('.handoff-btn')?.click()`);
    await waitFor(`document.querySelector('.handoff')?.classList.contains('open')`, 2000);
    await ctx.wait(400);
    const row = await ctx.run(textBox('.handoff-row-title'));
    if (name === twoLine) await ctx.capture(path.join(out, 'handoff-long-title-open.png'));
    await ctx.run(`document.querySelector('.handoff-btn')?.click()`);
    await waitFor(`!document.querySelector('.handoff')?.classList.contains('open')`, 2000);
    await ctx.wait(400);
    return { cap, capH, capBottom, row };
  };
  const l1 = await longMeasure(twoLine);
  check('Langer Titel: Kapsel und Karte zeigen ihn ganz auf zwei Zeilen (nichts abgeschnitten)', l1.cap?.lines === 2 && !l1.cap.cut && l1.row?.lines === 2 && !l1.row.cut && l1.cap.tip === twoLine && l1.row.tip === twoLine, JSON.stringify(l1));
  check('...die Kapsel waechst um die zweite Zeile (hoechstens 20 px), unten verankert', l1.capH > c1.h && l1.capH <= c1.h + 20 && Math.abs(l1.capBottom - c1.bottom) <= 1, JSON.stringify({ h: l1.capH, h1: c1.h, bottom: l1.capBottom, bottom1: c1.bottom }));
  await ctx.capture(path.join(out, 'handoff-long-title.png'));
  const huge = `${twoLine}: ${'Ein sehr langer Untertitel mit vielen Wörtern '.repeat(4).trim()}`;
  const l2 = await longMeasure(huge);
  check('Sehr langer Titel: hoechstens zwei Zeilen, der Rest im Tooltip', l2.cap?.lines === 2 && l2.row?.lines === 2 && l2.cap.tip === huge && l2.row.tip === huge, JSON.stringify(l2));
  movieB.Name = nameB;
  await until(async () => (await capsule())?.detail === nameB, 8000);
  await ctx.wait(400);
  await ctx.capture(path.join(out, 'HO-01-kapsel.png'));
  const t0 = polls();
  await ctx.wait(11000);
  const n11 = polls() - t0;
  check('Abfrage alle 5 s, solange die Startseite vorne ist (eine fuer Angebote und "Laeuft gerade")', n11 >= 2 && n11 <= 3 && p0 < polls() && logAt('GET /Sessions overview').every((l) => l.active === '960'), `${n11} Abfragen in 11 s`);

  // Filme, Serien, Anfragen (seit 1.2.129): dieselbe Kapsel und dieselbe Abfrage. Aufgezeichnet wird jede Aenderung an ihr und wie deckend sie in jedem Bild ist
  const cSteady = await capsule();
  await ctx.run(`(() => {
    const e = document.querySelector('.handoff');
    window.__steady = { changes: [], faintest: 1, on: true };
    const note = (list) => list.forEach((m) => window.__steady.changes.push(m.attributeName));
    new MutationObserver(note).observe(e, { attributes: true, attributeFilter: ['class', 'hidden', 'inert'] });
    new MutationObserver(note).observe(document.documentElement, { attributes: true, attributeFilter: ['data-handoff'] });
    const frame = () => { if (!window.__steady.on) return; window.__steady.faintest = Math.min(window.__steady.faintest, Number(getComputedStyle(e).opacity)); requestAnimationFrame(frame); };
    frame();
  })()`);
  const TABS = [['#/movies', `!!document.querySelector('.library .grid .card')`], ['#/shows', `!!document.querySelector('.library .grid .card')`], ['#/requests', `!!document.querySelector('#view > .requests')`], ['#/home', HOME]];
  const t1 = polls();
  const since = Date.now();
  const spots = [];
  for (const [hash, ready] of TABS) {
    await go(hash, ready);
    spots.push({ hash, now: await capsule(), np: !!(await npButton()) });
  }
  check('Filme, Serien, Anfragen und zurueck zu Start: dieselbe Kapsel an derselben Stelle, jede Seite haelt am Ende Platz; "Laeuft gerade" bleibt oben', spots.every(({ now, np }) => np && now && now.title === cSteady.title && now.detail === cSteady.detail && now.bottom === cSteady.bottom && now.h === cSteady.h && now.pad === 140), JSON.stringify(spots.map(({ hash, now, np }) => [hash, now?.title, now?.bottom, now?.pad, np])));
  const steady = await ctx.run(`(() => { window.__steady.on = false; const { changes, faintest } = window.__steady; return { changes, faintest }; })()`);
  check('...beim Wechsel blendet sie nicht aus und wieder ein', steady.changes.length === 0 && steady.faintest === 1, JSON.stringify(steady));
  await ctx.wait(Math.max(0, 11000 - (Date.now() - since)));
  const n4 = polls() - t1;
  check('...und es bleibt bei einer Abfrage alle 5 s, auch wenn alle vier Seiten offen sind', n4 >= 2 && n4 <= 3, `${n4} Abfragen in ${Date.now() - since} ms`);
  const ends = [];
  for (const [hash, ready] of TABS.filter(([h]) => h !== '#/requests')) {
    await go(hash, ready);
    // Ans Ende, bis nichts mehr nachkommt
    for (let i = 0, before = -1; i < 40; i++) {
      const height = await ctx.run(`(() => { const v = document.querySelector('#view'); v.scrollTop = v.scrollHeight; return v.scrollHeight; })()`);
      if (height === before) break;
      before = height;
      await ctx.wait(200);
    }
    ends.push([hash, await ctx.run(`(() => { const lowest = Math.max(...[...document.querySelectorAll('#view > .page .card')].map((c) => c.getBoundingClientRect().bottom)); return Math.round(document.querySelector('.handoff').getBoundingClientRect().top - lowest); })()`)]);
    if (hash === '#/movies') await ctx.capture(path.join(out, 'HO-07-filme-ende.png'));
  }
  check('Ganz unten auf der Seite liegt kein Eintrag unter der Kapsel', ends.every(([, gap]) => gap >= 0), JSON.stringify(ends));
  // Wechselt die App die Adresse des Servers, waehrend die Kapsel steht: der Hinweis dazu steht darueber (bis 1.2.128 entfiel er)
  await ctx.run(`import('./js/notice-capsule.js').then((m) => m.announceAddress({ used: 'http://localhost:${PORT}', primary: '${BASE}', alternate: 'http://localhost:${PORT}' }))`);
  const told = await waitFor(`!!document.querySelector('.notice-cap.in')`, 1500);
  await ctx.wait(450);
  const beside = await ctx.run(`(() => { const n = document.querySelector('.notice-cap.in'); return { text: n?.querySelector('.notice-cap-btn').getAttribute('aria-label'), gap: n ? Math.round(document.querySelector('.handoff').getBoundingClientRect().top - n.getBoundingClientRect().bottom) : null }; })()`);
  check('Wechsel der Adresse, waehrend die Kapsel steht: der Hinweis erscheint darueber', told && beside.text === `Verbunden über localhost:${PORT} (extern)` && beside.gap >= 8 && !!(await capsule()), JSON.stringify(beside));
  await ctx.capture(path.join(out, 'HO-08-adresse.png'));
  check('...geht nach rund 4 s, die Kapsel steht weiter', (await waitFor(`!document.querySelector('.notice-cap')`, 6000)) && (await capsule())?.title === cSteady.title);

  // Aufklappen: dieselbe Flaeche waechst nach oben, unten bleibt sie stehen (kein Sprung)
  await ctx.run(`document.querySelector('.handoff-btn').click()`);
  const mid = [];
  for (let i = 0; i < 6; i++) {
    mid.push(await capsule());
    await ctx.wait(40);
  }
  await ctx.wait(500);
  const o1 = await capsule();
  check('Aufklappen: Steuerkarte mit Bild, Titel, Geraet, Stelle mit Zeit, Pause und "Hier fortsetzen"', o1?.open && o1.rows.length === 1 && o1.rows[0].title === movieB.Name && /Wohnzimmer Apple TV/.test(o1.rows[0].device) && /^\d+:\d{2} \/ \d+:\d{2}(:\d{2})?$/.test(o1.rows[0].time) && o1.rows[0].toggle === 'Auf „Wohnzimmer Apple TV“ pausieren' && (await ctx.run(`!!document.querySelector('.handoff-row .handoff-here') && !!document.querySelector('.handoff-row .handoff-thumb')`)), JSON.stringify(o1));
  check('...waechst nach oben, unten verankert, ohne Sprung', o1.h > c1.h + 80 && o1.top < c1.top && mid.every((m) => m && Math.abs(m.bottom - c1.bottom) <= 1) && mid.every((m, i) => i === 0 || m.h >= mid[i - 1].h), JSON.stringify(mid.map((m) => m && [m.h, m.bottom])));
  await ctx.capture(path.join(out, 'HO-02-aufgeklappt.png'));
  // Kommt jetzt ein Hinweis, steht er ueber der Karte; die Seitenpunkte des Banners schauen nicht neben ihr hervor
  await ctx.run(`import('./js/ui.js').then((m) => { m.toast('Zu Favoriten hinzugefügt', { symbol: 'heart-fill' }); return true; })`);
  await waitFor(`!!document.querySelector('.notice-cap.in')`, 1500);
  await ctx.wait(450);
  const free = await ctx.run(`(() => { const lines = (e) => { const r = e.getBoundingClientRect(); return [Math.round(r.top), Math.round(r.bottom)]; }; return { hint: lines(document.querySelector('.notice-cap.in')), card: lines(document.querySelector('.handoff')), dots: getComputedStyle(document.querySelector('.hero-dots')).visibility }; })()`);
  check('Ein Hinweis bei offener Karte steht darueber und verdeckt nichts von ihr; die Seitenpunkte dahinter treten zurueck', free.hint[1] <= free.card[0] - 8 && free.hint[0] > 0 && free.dots === 'hidden', JSON.stringify(free));
  await ctx.capture(path.join(out, 'HO-02b-hinweis.png'));
  await ctx.run(`document.querySelector('.notice-cap-btn')?.click()`);
  await waitFor(`!document.querySelector('.notice-cap')`, 1500);
  const tA = o1.rows[0].time;
  await ctx.wait(2100);
  check('...die Zeit laeuft jede Sekunde weiter', (await capsule())?.rows[0].time !== tA, `${tA} -> ${(await capsule())?.rows[0].time}`);

  // Fernbedienung: Pause, dann Abspielen; nie PlayPause; sofort der erwartete Stand
  state.log.length = 0;
  await ctx.run(`document.querySelector('.handoff-row .handoff-toggle').click()`);
  const paused = await until(async () => (await capsule())?.title === 'Pausiert auf Wohnzimmer Apple TV', 3000);
  const cmd1 = logAt('RemotePlaystate');
  check('Pause: der Befehl "Pause" an das andere Geraet, die Kapsel zeigt sofort "Pausiert auf ..." und den Knopf "abspielen"', paused && cmd1.length === 1 && cmd1[0].Command === 'Pause' && (await capsule())?.rows[0].toggle === 'Auf „Wohnzimmer Apple TV“ abspielen' && logAt('RemoteStop').length === 0, JSON.stringify(cmd1));
  check('...die Wiedergabe dort steht (nicht uebernommen)', state.remote.find((x) => x.device === 'Wohnzimmer Apple TV')?.paused === true && !ctx.player.active);
  await ctx.wait(6000); // eine Abfrage spaeter meldet der Server denselben Stand
  check('...auch nach der naechsten Abfrage', (await capsule())?.title === 'Pausiert auf Wohnzimmer Apple TV');
  await ctx.run(`document.querySelector('.handoff-row .handoff-toggle').click()`);
  await until(async () => (await capsule())?.title === 'Läuft auf Wohnzimmer Apple TV', 3000);
  const cmd2 = logAt('RemotePlaystate');
  check('Abspielen: der Befehl "Unpause" (nie PlayPause)', cmd2.length === 2 && cmd2[1].Command === 'Unpause' && state.remote.find((x) => x.device === 'Wohnzimmer Apple TV')?.paused === false, JSON.stringify(cmd2));
  const foreign = await ctx.run(`window.jc.handoffPlaystate({ sessionId: 'remote2', command: 'Pause' }).then(() => 'angenommen', (e) => e.code || e.message)`);
  check('Die Rueckseite steuert keine Sitzung eines anderen Kontos', foreign === 'HANDOFF_FOREIGN' && !state.remote.find((x) => x.id === 'remote2')?.paused, foreign);
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await ctx.wait(450);
  check('Escape klappt zu', (await capsule())?.open === false);
  await ctx.run(`document.querySelector('.handoff-btn').click()`);
  await ctx.wait(450);
  await ctx.run(`(() => { const s = document.querySelector('.handoff-scrim'); s.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true })); })()`);
  await ctx.wait(450);
  check('Ein Klick daneben klappt zu; die Flaeche dafuer gibt es nur, solange die Karte offen ist', (await capsule())?.open === false && (await ctx.run(`document.querySelector('.handoff-scrim').hidden`)) === true);

  // "Laeuft gerade": Blatt mit den Streams; eigene steuerbar, fremde (nur fuer Administratoren sichtbar) nur ansehen
  await ctx.run(`document.querySelector('.tool.now-playing').click()`);
  await waitFor(`!!document.querySelector('.mdl .np-row')`, 3000);
  await ctx.wait(300);
  const sheet1 = await ctx.run(`({ title: document.querySelector('.mdl-title')?.textContent, rows: [...document.querySelectorAll('.np-row')].map((r) => ({ meta: r.querySelector('.np-meta')?.textContent, title: r.querySelector('.np-title')?.textContent, time: r.querySelector('.np-time')?.textContent, toggle: !r.querySelector('.np-toggle').hidden })) })`);
  check('"Laeuft gerade": Blatt mit "Name · Programm · Geraet", Titel, Stelle; eigener Stream mit Pause', sheet1.title === 'Läuft gerade' && sheet1.rows.length === 1 && sheet1.rows[0].meta === 'demo · Jellycloud · Wohnzimmer Apple TV' && sheet1.rows[0].title === movieB.Name && sheet1.rows[0].toggle === true, JSON.stringify(sheet1));
  check('...das Blatt liegt ueber der Kapsel (sie nimmt dann keine Klicks an)', await ctx.run(`(() => { const r = document.querySelector('.handoff').getBoundingClientRect(); return !!document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)?.closest('.mdl-scrim'); })()`));
  await ctx.capture(path.join(out, 'HO-03-laeuft-gerade.png'));
  state.admin = true;
  await until(() => ctx.run(`document.querySelectorAll('.np-row').length >= 2`), 8000);
  const sheet2 = await ctx.run(`[...document.querySelectorAll('.np-row')].map((r) => ({ meta: r.querySelector('.np-meta')?.textContent, toggle: !r.querySelector('.np-toggle').hidden }))`);
  check('...ein Administrator sieht auch fremde Streams, aber ohne Pause (nur ansehen)', sheet2.length >= 2 && sheet2.some((r) => /^lena · Jellyfin Web · Wohnzimmer-TV$/.test(r.meta) && !r.toggle) && sheet2.filter((r) => r.toggle).length === 1 && sheet2.some((r) => /Wohnzimmer Apple TV$/.test(r.meta) && r.toggle), JSON.stringify(sheet2));
  check('...der Knopf oben nennt dann alle Streams', (await npButton())?.label === `Läuft gerade, ${sheet2.length} Streams`, (await npButton())?.label);
  state.admin = false;
  await ctx.run(`[...document.querySelectorAll('.mdl-actions .btn')].find((b) => b.textContent === 'Schließen')?.click()`);
  await waitFor(`!document.querySelector('.mdl')`, 3000);
  await until(async () => !!(await capsule()), 8000);

  // "Hier fortsetzen": dort anhalten, hier an der gemeldeten Stelle weiter
  await ctx.run(`document.querySelector('.handoff-btn').click()`);
  await ctx.wait(450);
  state.log.length = 0;
  await ctx.run(`document.querySelector('.handoff-row .handoff-here').click()`);
  const tookOver = await until(() => ctx.player.active && logAt('PlaybackInfo').length > 0, 10000);
  const stop1 = logAt('RemoteStop')[0];
  const plan = logAt('PlaybackInfo')[0];
  const order = state.log.map((l) => l.at).filter((a) => ['GET /Sessions', 'RemoteStop', 'PlaybackInfo'].includes(a));
  check('Antippen: erst frisch gelesen, dann dort angehalten, dann hier gestartet', tookOver && JSON.stringify(order.slice(0, 3)) === JSON.stringify(['GET /Sessions', 'RemoteStop', 'PlaybackInfo']), JSON.stringify(order));
  check('...hier an der Stelle, die das andere Geraet beim Stopp gemeldet hat', !!plan && plan.itemId === movieB.Id && plan.startTicks === stop1?.PositionTicks && plan.startTicks >= 120 * 1e7, JSON.stringify({ plan: plan?.startTicks, stop: stop1?.PositionTicks }));
  check('...waehrend der Wiedergabe keine Kapsel und kein "Laeuft gerade"', (await capsule()) === null && (await npButton()) === null);
  const duringPlay = polls();
  await ctx.wait(6000);
  check('...und keine Abfrage, solange hier gespielt wird', polls() === duringPlay, `${polls() - duringPlay} Abfragen`);
  await ctx.player.stop();
  await until(() => !ctx.player.active, 5000);
  await ctx.wait(800);

  // Zwei Geraete: beide in der Karte, je mit eigenem Knopf
  await debug('session?clear=1');
  await go('#/movies', `!!document.querySelector('.library')`);
  await go('#/home', `!!document.querySelector('.home .rows .row')`);
  await debug(`session?device=${encodeURIComponent('Wohnzimmer Apple TV')}&item=${movieB.Id}&at=200`);
  await debug(`session?device=${encodeURIComponent('iPad Air')}&item=${movieA.Id}&at=400&idle=20`);
  await until(async () => (await capsule())?.title === 'Läuft auf 2 Geräten', 8000);
  const c2 = await capsule();
  check('Zwei Geraete: "Laeuft auf 2 Geraeten", darunter der Titel der juengsten Meldung', c2?.title === 'Läuft auf 2 Geräten' && c2.detail === movieB.Name, JSON.stringify(c2));
  await ctx.run(`document.querySelector('.handoff-btn').click()`);
  await ctx.wait(500);
  const o2 = await capsule();
  check('...aufgeklappt beide Geraete, die juengste Meldung zuerst, je mit Pause und "Hier fortsetzen"', JSON.stringify(o2?.rows.map((r) => r.device)) === JSON.stringify(['Wohnzimmer Apple TV', 'iPad Air']) && o2.rows.every((r) => /pausieren/.test(r.toggle)), JSON.stringify(o2?.rows));
  await ctx.capture(path.join(out, 'HO-04-zwei-geraete.png'));
  state.log.length = 0;
  await ctx.run(`[...document.querySelectorAll('.handoff-row .handoff-here')][1].click()`);
  await until(() => ctx.player.active, 10000);
  check('...das gewaehlte Geraet haelt an, das andere laeuft weiter', logAt('RemoteStop').length === 1 && logAt('RemoteStop')[0].ItemId === movieA.Id && state.remote.some((x) => x.device === 'Wohnzimmer Apple TV'), JSON.stringify(logAt('RemoteStop')));
  await ctx.player.stop();
  await until(() => !ctx.player.active, 5000);
  await ctx.wait(800);

  // Nimmt den Stopp gerade nicht an (Steuerkanal baut sich neu auf): nichts starten, Meldung
  await debug('session?clear=1');
  await debug(`session?device=${encodeURIComponent('Wohnzimmer Apple TV')}&item=${movieB.Id}&at=200`);
  await until(async () => !!(await capsule()), 8000);
  await debug('session?clear=1');
  await debug(`session?device=${encodeURIComponent('Wohnzimmer Apple TV')}&item=${movieB.Id}&at=200&control=0`); // dieselbe Sitzung, gerade nicht steuerbar
  state.log.length = 0;
  await hereFirst();
  const refused = await waitFor(`/nimmt den Stopp gerade nicht an/.test(document.querySelector('.mdl')?.textContent ?? '')`, 6000);
  check('Nimmt den Stopp gerade nicht an: Meldung "Fortsetzen nicht moeglich", nichts angehalten, nichts gestartet', refused && (await ctx.run(`document.querySelector('.mdl-title')?.textContent`)) === 'Fortsetzen nicht möglich' && logAt('RemoteStop').length === 0 && !ctx.player.active && logAt('PlaybackInfo').length === 0);
  await ctx.wait(300);
  await ctx.capture(path.join(out, 'HO-05-meldung.png'));
  await ctx.run(`[...document.querySelectorAll('.mdl-actions .btn')].find((b) => b.textContent === 'OK')?.click()`);
  await waitFor(`!document.querySelector('.mdl')`, 3000);

  // Inzwischen laeuft dort ein anderer Titel
  await debug('session?clear=1');
  await debug(`session?device=${encodeURIComponent('Wohnzimmer Apple TV')}&item=${movieB.Id}&at=200`);
  await until(async () => (await capsule())?.detail?.startsWith(movieB.Name), 8000);
  await debug('session?clear=1');
  await debug(`session?device=${encodeURIComponent('Wohnzimmer Apple TV')}&item=${movieA.Id}&at=30`);
  state.log.length = 0;
  await hereFirst();
  const other = await waitFor(`/läuft inzwischen etwas anderes/.test(document.querySelector('.mdl')?.textContent ?? '')`, 6000);
  check('Laeuft dort inzwischen etwas anderes: Meldung, nichts angehalten, nichts gestartet', other && logAt('RemoteStop').length === 0 && logAt('PlaybackInfo').length === 0);
  await ctx.run(`[...document.querySelectorAll('.mdl-actions .btn')].find((b) => b.textContent === 'OK')?.click()`);
  await waitFor(`!document.querySelector('.mdl')`, 3000);

  // Suche und Unterseiten: kein Angebot, aber "Laeuft gerade" bleibt oben (bis 1.2.147 verschwand der Knopf dort). Lag der Fokus auf der Kapsel, geht er an den Inhalt
  await go('#/movies', TABS[0][1]);
  await until(async () => !!(await capsule()), 8000);
  await ctx.run(`document.querySelector('.handoff-btn').focus()`);
  for (const [name, hash, ready] of [['Detailseite', `#/item/${movieA.Id}`, `!!document.querySelector('#view > .detail')`], ['Suche', '#/search', `!!document.querySelector('#view > .search')`]]) {
    await go(hash, ready);
    if (hash.startsWith('#/item')) check('Die Kapsel geht mit dem Fokus darauf: ihn bekommt der Inhalt', await ctx.run(`document.activeElement === document.querySelector('#view')`), await ctx.run(`document.activeElement?.tagName + '#' + document.activeElement?.id`));
    await ctx.wait(400);
    const away0 = polls();
    await ctx.wait(5500);
    const awayButton = await npButton();
    check(`${name} vorne: keine Kapsel, kein Platz am Ende`, (await capsule()) === null && !(await ctx.run(`document.documentElement.hasAttribute('data-handoff')`)));
    check(`...${name}: "Laeuft gerade" bleibt oben, die Abfrage dafuer laeuft weiter`, awayButton?.label === 'Läuft gerade, 1 Stream' && polls() > away0, `${polls() - away0} Abfragen, ${JSON.stringify(awayButton)}`);
    if (hash === '#/search') {
      await ctx.capture(path.join(out, 'HO-09-suche.png'));
      await ctx.run(`document.querySelector('.tool.now-playing')?.click()`);
      const pause = await waitFor(`!!document.querySelector('.mdl .np-row .np-toggle:not([hidden])')`, 3000);
      check('...auf der Suche geht das Blatt auf, der eigene Stream laesst sich anhalten', pause);
      await ctx.run(`[...document.querySelectorAll('.mdl-actions .btn')].find((b) => b.textContent === 'Schließen')?.click()`);
      await waitFor(`!document.querySelector('.mdl')`, 3000);
    }
    if (hash.startsWith('#/item')) {
      await ctx.run('history.back()');
      check('...zurueck auf Filme ist sie wieder da', await until(async () => !!(await capsule()), 3000));
    }
  }

  // Einstellung aus: keine Abfrage
  await go('#/settings/behavior', `!!document.querySelector('.settings-panel')`);
  const handoffToggle = `[...document.querySelectorAll('.settings-panel .setting')].find((s) => /Auf diesem Gerät fortsetzen/.test(s.querySelector('.setting-label')?.textContent ?? ''))?.querySelector('[role=switch]')`;
  const toggleInfo = await ctx.run(`(() => { const t = ${handoffToggle}; const block = t?.closest('.settings-block'); return t ? { on: t.getAttribute('aria-checked'), head: block?.querySelector('.group-title')?.textContent, foot: block?.querySelector('.group-foot')?.textContent } : null; })()`);
  check('Einstellungen > Wiedergabe > Andere Geraete: Schalter, Standard an, mit Erklaerung', toggleInfo?.on === 'true' && toggleInfo.head === 'Andere Geräte' && /anhalten und fortsetzen oder hier an derselben Stelle weiterschauen/.test(toggleInfo.foot ?? ''), JSON.stringify(toggleInfo));
  await ctx.capture(path.join(out, 'HO-06-einstellung.png'));
  await ctx.run(`${handoffToggle}.click()`);
  await ctx.wait(1200);
  await go('#/home', `!!document.querySelector('.home .rows .row')`);
  const off0 = polls();
  await ctx.wait(6000);
  check('Ausgeschaltet: keine Kapsel; "Laeuft gerade" fragt weiter ab und zeigt den Stream', polls() > off0 && (await capsule()) === null && (await npButton())?.label === 'Läuft gerade, 1 Stream', `${polls() - off0} Abfragen`);
  await go('#/settings/behavior', `!!document.querySelector('.settings-panel')`);
  await ctx.run(`${handoffToggle}.click()`);
  await ctx.wait(1200);
  await go('#/home', `!!document.querySelector('.home .rows .row')`);
  check('Wieder an: die Kapsel ist zurueck', await until(async () => !!(await capsule()), 8000));

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  await debug('socket?drop=1');
  server.closeAllConnections?.();
  server.close();
  if (fail) process.exitCode = 1;
};
