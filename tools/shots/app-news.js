// Neuerungen der App unter Mitteilungen (Plan-Apple-B115 N4, Apple Build 115.10), Mock-Server auf Port 8957 (127.0.0.1 = Profil A, localhost = Profil B):
//  - ein neues Profil bekommt keine alten Neuerungen; "Mitteilungen" steht im Profilmenue auch ohne Seerr, die leere Seite sagt, was dort erscheint
//  - ein Profil von vor dem Update (Stand 1.2.62) bekommt sie: Kapsel "Neu: <erste> · +2" (einmal, nach der Startanimation), roter Punkt, "3 neu"
//  - Liste: Symbol statt Plakat, kein Tag, Hinweis "Öffnet die Stelle in der App"; Klick merkt gelesen und fuehrt an die Stelle (Filme, Profil,
//    Einstellungen › Mediatheken); "Alle gelesen", "Alle entfernen", entfernte kommen nicht wieder
//  - Regeln der Kapsel: wartet auf "Verbunden über …", den Player und einen Toast und entfaellt nie davor; steht "Auf diesem Gerät fortsetzen", kommt sie
//    darueber; nicht auf dem Fernseher; ein Profilwechsel zeigt sie erst, wenn die Oberflaeche fuer das Profil steht
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/app-news.js
const fs = require('node:fs');
const path = require('node:path');
const { server } = require('../mock-server');
const News = require('../../src/shared/app-news');
// Stand der App als Zahl wie in app-news.js (1.2.70 -> 1002070): ein neues Profil hat ihn schon gesehen (bis 1.2.69 stand hier fest 1.2.63)
const BUILD = require('../../package.json').version.split('.').map(Number).reduce((n, x) => n * 1000 + x, 0);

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
  const PORT = 8957;
  const BASE = `http://127.0.0.1:${PORT}`;
  const ALT = `http://localhost:${PORT}`;
  const IDS = ['news-115-zwei-adressen', 'news-115-buchstaben', 'news-115-filter-merken'];
  const LATER = News.ITEMS.map((x) => x.id).filter((id) => !IDS.includes(id)); // geprueft wird die erste Lieferung: spaetere gelten im alten Profil als entfernt
  const dir = path.join(ctx.app.getPath('userData'), 'notifications');
  const newsFile = (profile) => path.join(dir, `${ctx.config.env.hashId(String(profile))}-news.json`);
  const readNews = (profile) => {
    try {
      return JSON.parse(fs.readFileSync(newsFile(profile), 'utf8'));
    } catch {
      return null;
    }
  };
  // Stand eines Profils, das eine aeltere Version gespeichert hat (prepareNews beim ersten Start mit Neuerungen)
  const olderProfile = (profile) => {
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(newsFile(profile), JSON.stringify({ seenThrough: 1002062, entries: [], announce: [], removed: LATER }));
  };
  await new Promise((r) => server.listen(PORT, '127.0.0.1', r));
  ctx.win.setContentSize(1280, 860);
  await ctx.wait(500);
  const waitFor = async (js, ms = 8000, step = 50) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(step);
    }
    return false;
  };
  const CAP = `document.querySelector('.notice-cap.in')`;
  const capText = () => ctx.run(`document.querySelector('.notice-cap.in .notice-cap-btn')?.getAttribute('aria-label') ?? ''`);
  const capGone = () => waitFor(`!document.querySelector('.notice-cap')`, 6000);
  const reload = async () => {
    await ctx.run('window.__old = true');
    ctx.win.webContents.reload();
    return waitFor(`!window.__old && !!document.querySelector('.topbar') && !!document.querySelector('#view')`, 15000);
  };
  const relogin = async () => {
    await ctx.run(`window.__old = true; document.dispatchEvent(new CustomEvent('relogin'))`);
    return waitFor(`!!document.querySelector('.topbar .who') && !!document.querySelector('#view .page')`, 15000);
  };
  const menuItems = async () => {
    await ctx.run(`document.querySelector('.toolpill .who').click()`);
    await waitFor(`!!document.querySelector('.menu.open')`, 3000);
    const items = await ctx.run(`[...document.querySelectorAll('.menu.open .menu-item')].map((b) => ({ lbl: b.querySelector('.lbl')?.textContent ?? '', sub: b.querySelector('.sub')?.textContent ?? '' }))`);
    await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
    await ctx.wait(250);
    return items;
  };
  const profileLabel = () => ctx.run(`document.querySelector('.who')?.getAttribute('aria-label')`);
  const dot = () => ctx.run(`(() => { const d = document.querySelector('.toolpill .who .notice-dot'); return !!d && !d.hidden; })()`);
  const cards = () =>
    ctx.run(`[...document.querySelectorAll('.notices-list .notice-card')].map((c) => {
      const art = c.querySelector('.notice-poster'); const r = art?.getBoundingClientRect(); const svg = art?.querySelector('svg')?.getBoundingClientRect();
      return { id: c.dataset.id, unread: c.classList.contains('unread'), title: c.querySelector('.notice-title')?.textContent ?? '', text: c.querySelector('.notice-message')?.textContent ?? '',
        symbol: !!art?.classList.contains('notice-symbol'), art: r ? [Math.round(r.width), Math.round(r.height)] : null, svg: svg ? [Math.round(svg.width), Math.round(svg.height)] : null,
        bg: art ? getComputedStyle(art).backgroundColor : '', tag: c.querySelectorAll('.notice-meta > :not(time)').length > 0, time: !!c.querySelector('.notice-meta time'), hint: c.getAttribute('aria-description') };
    })`);
  const openList = async () => {
    await ctx.run(`location.hash = '#/notifications'`);
    return waitFor(`!!document.querySelector('.notices-page') && (document.querySelectorAll('.notices-list .notice-card').length > 0 || !!document.querySelector('.notices-page .page-status'))`, 5000);
  };

  check('Neuinstallation: das Merkmal "Neuerungen vorbereitet" ist gesetzt (ohne Profile nichts zu tun)', ctx.config.newsPrepared === true);

  // ---------- Neues Profil: keine alten Neuerungen ----------
  await ctx.run(`window.jc.login({ url: ${JSON.stringify(BASE)}, username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  check('Angemeldet (Profil A)', await waitFor(`!!document.querySelector('.topbar') && !document.querySelector('.login')`, 12000));
  const A = ctx.config.data.activeServerId;
  check('Neues Profil: keine Kapsel "Neu: …"', !(await waitFor(CAP, 2000)));
  const fresh = readNews(A);
  check('...sein Speicher nennt nur den Stand der App, keine Eintraege', fresh?.seenThrough === BUILD && fresh.entries.length === 0, JSON.stringify(fresh));
  check('Profil: "Mitteilungen" auch ohne Seerr, ohne Zahl; im Profilmenue', (await profileLabel()) === 'Profil' && (await menuItems()).some((x) => x.lbl === 'Mitteilungen'));
  check('...und kein Punkt am Profil', !(await dot()));
  await openList();
  const empty = await ctx.run(`({ text: document.querySelector('.notices-page .page-status')?.textContent ?? '', foot: document.querySelector('.notices-foot')?.hidden })`);
  check('Leere Übersicht ohne Seerr: "Hier stehen Neuerungen der App und, wenn Seerr verbunden ist, …"', empty.text.includes('Hier stehen Neuerungen der App und, wenn Seerr verbunden ist, Änderungen an deinen Anfragen.') && empty.foot === true, JSON.stringify(empty));
  await ctx.capture(path.join(out, 'NW-01-leer-ohne-seerr.png'));

  // ---------- Profil B anmelden, A ist ein Profil von vor dem Update ----------
  // Unter localhost antwortet ein anderer Server: an demselben bliebe es seit 1.2.129 Profil A
  await fetch(`${BASE}/__debug/server?host=localhost:${PORT}&id=${'b'.repeat(32)}`, { method: 'POST' });
  await ctx.run(`window.jc.login({ url: ${JSON.stringify(ALT)}, username: 'demo', password: 'demo' })`);
  await relogin();
  const B = ctx.config.data.activeServerId;
  check('Profil B angemeldet (localhost)', B && B !== A);
  check('...auch B ist neu: keine Kapsel', !(await waitFor(CAP, 1500)));
  olderProfile(A);
  // Wechsel zu A: die Rueckseite meldet den Stand von A, bevor die Oberflaeche fuer A steht; die Kapsel darf auf der Seite von B nicht kommen
  await ctx.run(`window.__seenOnOld = false; window.__capWatch = new MutationObserver(() => { if (document.querySelector('.notice-cap')) window.__seenOnOld = true; }); window.__capWatch.observe(document.body, { childList: true, subtree: true })`);
  await ctx.run(`window.jc.switchServer(${JSON.stringify(A)})`);
  await ctx.wait(600);
  check('Profilwechsel: auf der noch alten Oberflaeche erscheint keine Kapsel', (await ctx.run('window.__seenOnOld')) === false);
  // Neustart der Seite mit Startanimation: die Kapsel wartet, bis sie vorbei ist
  ctx.splash(true);
  ctx.win.webContents.reload();
  const splashSeen = await waitFor(`document.documentElement.classList.contains('is-splash')`, 8000, 20);
  let duringSplash = false;
  const endSplash = Date.now() + 9000;
  while (Date.now() < endSplash && (await ctx.run(`document.documentElement.classList.contains('is-splash')`))) {
    if (await ctx.run(CAP)) duringSplash = true;
    await ctx.wait(40);
  }
  const after = await waitFor(CAP, 5000, 30);
  ctx.splash(false);
  check('Profil von vor dem Update: Kapsel nach der Startanimation, nicht waehrend', splashSeen && !duringSplash && after, JSON.stringify({ splashSeen, duringSplash, after }));
  check('...Text "Neu: Zwei Adressen je Profil · +2"', (await capText()) === 'Neu: Zwei Adressen je Profil · +2', await capText());
  const capInfo = await ctx.run(`(() => { const b = document.querySelector('.notice-cap.in .notice-cap-btn'); const r = document.querySelector('.notice-cap').getBoundingClientRect();
    return { hint: b.getAttribute('aria-description'), svg: !!b.querySelector('.notice-cap-icon svg'), w: Math.round(r.width), bottom: Math.round(innerHeight - r.bottom), status: document.querySelector('.notice-cap-host')?.getAttribute('role') }; })()`);
  check('...Glas-Kapsel wie "Verbunden über …" (460 breit, 24 ueber dem Rand), Symbol, Hinweis "Öffnet die Mitteilungen", role=status', capInfo.hint === 'Öffnet die Mitteilungen' && capInfo.svg && capInfo.w === 460 && capInfo.bottom === 24 && capInfo.status === 'status', JSON.stringify(capInfo));
  check('...roter Punkt am Profil', await dot());
  await ctx.wait(400);
  await ctx.capture(path.join(out, 'NW-02-kapsel.png'));
  const stored = readNews(A);
  check('...die Rueckseite hat die Kapsel gemerkt (announce leer), drei ungelesene Eintraege', stored && stored.announce.length === 0 && stored.entries.map((x) => x.id).join() === IDS.join() && stored.entries.every((x) => !x.read), JSON.stringify(stored));

  // ---------- Klick oeffnet die Mitteilungen ----------
  await ctx.run(`document.querySelector('.notice-cap-btn').click()`);
  check('Klick auf die Kapsel oeffnet das Panel des Profils mit den Mitteilungen', await waitFor(`document.querySelectorAll('.notice-panel.open .notice-card').length === 3`, 4000), await ctx.run('location.hash'));
  check('...und blendet sie aus', await capGone());
  const list = await cards();
  check('Liste: die drei Neuerungen in ihrer Rangfolge, ungelesen', list.map((x) => x.id).join() === IDS.join() && list.every((x) => x.unread), JSON.stringify(list.map((x) => x.id)));
  check('...Ueberschriften und Texte', list[0]?.title === 'Zwei Adressen je Profil' && list[1]?.title === 'Nach Buchstaben filtern' && list[2]?.title === 'Filter und Sortierung merken' && list[1]?.text === 'Unter Filme und Serien filterst du mit „A–Z“ jetzt auch nach dem ersten Buchstaben.', JSON.stringify(list.map((x) => [x.title, x.text])));
  check('...Symbol auf dem Platz des Plakats (46×69, Symbol 24, ohne Flaeche), kein Tag, nur die Zeit', list.every((x) => x.symbol && x.art?.join() === '46,69' && x.svg?.join() === '24,24' && /rgba\(0, 0, 0, 0\)|transparent/.test(x.bg) && !x.tag && x.time), JSON.stringify(list.map((x) => [x.art, x.svg, x.bg, x.tag])));
  check('...Hinweis fuer den Bildschirmleser "Öffnet die Stelle in der App"', list.every((x) => x.hint === 'Öffnet die Stelle in der App'));
  check('...ohne Seerr kein Satz zum Abgleich der Anfragen', await ctx.run(`document.querySelector('.notices-foot').hidden === true`));
  check('Profil: "Mitteilungen, 3 neue"', (await profileLabel()) === 'Profil, Mitteilungen, 3 neue', await profileLabel());
  await openList();
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'NW-03-liste.png'));

  // ---------- Einmal je Lieferung ----------
  await reload();
  check('Neu laden (dasselbe Profil): keine Kapsel mehr', !(await waitFor(CAP, 2500)));

  // ---------- Ziele ----------
  await openList();
  await ctx.run(`document.querySelector('.notice-card[data-id="news-115-buchstaben"]').click()`);
  check('"Nach Buchstaben filtern" fuehrt zu Filme', await waitFor(`location.hash.startsWith('#/movies')`, 4000), await ctx.run('location.hash'));
  check('...und ist gelesen (Profil "2 neue")', (await profileLabel()) === 'Profil, Mitteilungen, 2 neue', await profileLabel());
  await openList();
  await ctx.run(`document.querySelector('.notice-card[data-id="news-115-zwei-adressen"]').click()`);
  check('"Zwei Adressen je Profil" oeffnet das Profil zum Bearbeiten', await waitFor(`location.hash === '#/settings/account?profile=' + encodeURIComponent(${JSON.stringify(A)}) && !!document.querySelector('.settings-panel')`, 4000), await ctx.run('location.hash'));
  await openList();
  await ctx.run(`document.querySelector('.notice-card[data-id="news-115-filter-merken"]').click()`);
  check('"Filter und Sortierung merken" oeffnet Einstellungen › Mediatheken', await waitFor(`location.hash === '#/settings/libraries' && !!document.querySelector('.settings-panel')`, 4000), await ctx.run('location.hash'));
  check('...alle gelesen: kein Punkt mehr', await waitFor(`(() => { const d = document.querySelector('.toolpill .who .notice-dot'); return !!d && d.hidden; })()`, 3000));

  // ---------- Alle ungelesen machen, dann "Alle gelesen" und "Alle entfernen" ----------
  await openList();
  for (const id of IDS) await ctx.run(`window.jc.notificationRead({ id: ${JSON.stringify(id)}, read: false })`);
  await ctx.run(`document.dispatchEvent(new CustomEvent('notices-changed'))`);
  check('Wieder ungelesen: Punkt da', await waitFor(`(() => { const d = document.querySelector('.toolpill .who .notice-dot'); return !!d && !d.hidden; })()`, 3000));
  check('...ungelesen holt die Kapsel nicht zurueck', !(await waitFor(CAP, 1500)));
  await ctx.run(`document.querySelector('.notices-more').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.menu.open .menu-item')].find((b) => b.textContent.includes('Alle gelesen')).click()`);
  check('"Alle gelesen": kein Punkt, keine ungelesene Karte', await waitFor(`!document.querySelector('.notices-list .notice-card.unread') && document.querySelector('.toolpill .who .notice-dot').hidden`, 3000));
  await ctx.run(`document.querySelector('.notices-more').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 2000);
  await ctx.run(`[...document.querySelectorAll('.menu.open .menu-item')].find((b) => b.textContent.includes('Alle entfernen')).click()`);
  check('"Alle entfernen": die Übersicht ist leer', await waitFor(`!document.querySelector('.notices-list .notice-card') && !!document.querySelector('.notices-page .page-status')`, 3000));
  await reload();
  await openList();
  const removed = readNews(A);
  check('...entfernte kommen nicht wieder (auch nach dem Neuladen)', (await ctx.run(`document.querySelectorAll('.notices-list .notice-card').length`)) === 0 && removed?.entries.length === 0 && IDS.every((id) => removed.removed.includes(id)), JSON.stringify(removed));

  // ---------- Regeln der Kapsel (Stand der Rueckseite in der Oberflaeche nachgestellt) ----------
  // Eine andere Kennungsliste als zuvor: die Kapsel kommt je Profil und Lieferung einmal
  let round = 0;
  const offer = (ids) => {
    round++;
    return ctx.run(`import('./js/notices.js').then((m) => { m.applyNotices({ ...m.notices, announce: ${JSON.stringify(ids)} }); return true; })`);
  };
  const lists = [[IDS[1]], [IDS[2]], [IDS[1], IDS[2]], [IDS[0], IDS[2]], [IDS[0], IDS[1]]];
  await ctx.run(`location.hash = '#/home'`);
  await ctx.wait(600);
  await fetch(`${BASE}/__debug/session?device=Wohnzimmer&at=120`, { method: 'POST' });
  const offered = await waitFor(`!!document.querySelector('.handoff.in')`, 9000);
  await offer(lists[0]);
  const beside = await waitFor(CAP, 2000, 20);
  const said = await capText();
  await ctx.wait(450);
  const gap = await ctx.run(`(() => { const n = ${CAP}?.getBoundingClientRect(); const c = document.querySelector('.handoff.in')?.getBoundingClientRect(); return n && c ? Math.round(c.top - n.bottom) : null; })()`);
  check('Steht "Auf diesem Gerät fortsetzen": die Kapsel "Neu: …" kommt darueber', offered && beside && said === 'Neu: Nach Buchstaben filtern' && gap >= 8, JSON.stringify({ offered, beside, said, gap }));
  await fetch(`${BASE}/__debug/session?clear=1`, { method: 'POST' });
  await waitFor(`!document.querySelector('.handoff.in')`, 9000);
  await capGone();
  await ctx.run(`document.documentElement.classList.add('playing')`);
  await offer(lists[1]);
  check('Im Player: die Kapsel wartet', !(await waitFor(CAP, 1200)));
  await ctx.run(`document.documentElement.classList.remove('playing')`);
  check('...und kommt nach dem Schliessen', await waitFor(CAP, 2000, 20));
  await ctx.run(`document.querySelector('.notice-cap-btn')?.click()`);
  await capGone();
  await ctx.run(`import('./js/ui.js').then((m) => m.closePanel())`); // die Kapsel oeffnet das Panel des Profils; sein Nachlesen wuerde die nachgestellte Kennungsliste ueberschreiben
  await ctx.wait(200);
  await ctx.run(`location.hash = '#/home'`);
  await ctx.wait(400);
  // "Verbunden über …" kommt zuerst
  await ctx.run(`import('./js/notice-capsule.js').then((m) => m.announceAddress({ used: ${JSON.stringify(ALT)}, primary: ${JSON.stringify(BASE)}, alternate: ${JSON.stringify(ALT)} }))`);
  await offer(lists[2]);
  check('Mit "Verbunden über …": der Hinweis zur Adresse zuerst', await waitFor(CAP, 2000, 20) && (await capText()).startsWith('Verbunden über'), await capText());
  await ctx.run(`document.querySelector('.notice-cap-btn').click()`);
  check('...danach "Neu: Nach Buchstaben filtern · +1"', await waitFor(`${CAP} && document.querySelector('.notice-cap-btn').getAttribute('aria-label').startsWith('Neu:')`, 3000, 20) && (await capText()) === 'Neu: Nach Buchstaben filtern · +1', await capText());
  await ctx.run(`document.querySelector('.notice-cap-btn')?.click()`);
  await capGone();
  await ctx.run(`import('./js/ui.js').then((m) => m.closePanel())`); // die Kapsel oeffnet das Panel des Profils; sein Nachlesen wuerde die nachgestellte Kennungsliste ueberschreiben
  await ctx.wait(200);
  await ctx.run(`location.hash = '#/home'`);
  await ctx.wait(400);
  await ctx.run(`import('./js/ui.js').then((m) => { m.toast('Ein anderer Hinweis'); return true; })`);
  await offer(lists[3]);
  const news = `!!${CAP}?.querySelector('.notice-cap-btn').getAttribute('aria-label').startsWith('Neu:')`;
  const early = await waitFor(news, 900);
  const later = await waitFor(news, 6000, 30);
  check('Steht ein anderer Hinweis: die Kapsel wartet und kommt danach', !early && later, JSON.stringify({ early, later }));
  const shownFor = Date.now();
  const gone = await capGone();
  const lasted = Date.now() - shownFor;
  check('...und geht nach rund 4 s von selbst', gone && lasted > 3300 && lasted < 5200, `${lasted} ms`);
  await ctx.run(`document.documentElement.dataset.form = 'tv'`);
  await offer(lists[4]);
  check('Fernseher: keine Kapsel', !(await waitFor(CAP, 1200)));
  await ctx.run(`delete document.documentElement.dataset.form`);
  console.log(`(${round} nachgestellte Lieferungen)`);

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
