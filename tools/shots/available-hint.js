// Hinweis "Neu verfügbar" auf der Startseite (Apple 116.11, Plan-Apple-B118 R8) mit dem Mock-Server auf Port 8967:
//  - ein Titel: eine Glaskarte an der Stelle von "Seerr verbinden" (Funkeln, "Neu verfügbar", Titel), rechts das Logo, sonst Miniaturbild, sonst Plakat,
//    das X als runder Knopf mittig; X schliesst, die Eintraege bleiben ungelesen unter Mitteilungen
//  - mehrere: Stapel (zwei Kanten, je Stufe 6 % kleiner und 8 px tiefer, "Titel · +N"); Klick klappt auf (fuenf Karten untereinander, "Film/Serie · neu
//    verfügbar", darunter "Weniger anzeigen" und "Alle schließen"), umkehrbar mitten in der Bewegung; X einer Karte nimmt nur sie; eine Karte oeffnet ihren
//    Titel (der Eintrag ist gelesen); Escape und "Weniger anzeigen" klappen zu (Fokus auf die oberste Karte); "Alle schließen"
//  - waehrend des Players nicht da; "Bewegung reduzieren": Ueberblendung ohne Fahrt
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/available-hint.js
const path = require('node:path');
const { server, SEERR, items } = require('../mock-server');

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

  // Titel der Anfragen in der Mediathek: 90001 mit Logo, 90002 mit Miniaturbild (Thumb), 90003 nur mit Plakat; 90004, 90005 und die Serie 90006 gibt es dort nicht
  const movie = (name) => [...items.values()].find((x) => x.Type === 'Movie' && x.Name === name);
  movie('Aurora Protocol').ProviderIds = { Tmdb: '90001' };
  const lighthouse = movie('The Last Lighthouse');
  lighthouse.ProviderIds = { Tmdb: '90002' };
  lighthouse.ImageTags.Thumb = 'thumb902';
  movie('Neon Harbor').ProviderIds = { Tmdb: '90003' };

  const PORT = 8967;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  ctx.win.setContentSize(1440, 900);
  await ctx.wait(400);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(60);
    }
    return false;
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    if (ready) await waitFor(ready, 9000);
    await ctx.wait(300);
  };
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' });
  const sync = () => ctx.run(`window.jc.notificationsSync({ force: true })`);
  const item = (id) => ctx.run(`window.jc.notifications().then((d) => d.items.find((x) => x.id === ${JSON.stringify(id)}) ?? null)`);
  const input = (ev) => ctx.win.webContents.sendInputEvent(ev);
  const near = (a, b, tol = 1.5) => Math.abs(a - b) <= tol;
  /** Lage und Inhalt des Hinweises (Rechtecke mit Verwandlung, offsetHeight ohne). */
  const geo = () =>
    ctx.run(`(() => {
      const hint = document.querySelector('.home .avail-hint');
      if (!hint) return null;
      const hr = hint.getBoundingClientRect();
      const cards = [...hint.querySelectorAll('.avail-card:not(.gone)')].map((c) => {
        const r = c.getBoundingClientRect();
        const img = c.querySelector('.avail-art img');
        const ir = img?.getBoundingClientRect();
        const b = c.querySelector('.avail-close').getBoundingClientRect();
        return { top: r.top, bottom: r.bottom, left: r.left, width: r.width, height: c.offsetHeight, cy: r.top + r.height / 2, opacity: +getComputedStyle(c).opacity, inert: c.inert,
          content: +getComputedStyle(c.querySelector('.avail-open')).opacity, head: c.querySelector('.avail-text strong').textContent, sub: c.querySelector('.avail-text span').textContent,
          art: c.querySelector('.avail-art').dataset.kind ?? null, img: img ? { w: ir.width, h: ir.height, ok: img.complete && img.naturalWidth > 0, src: img.getAttribute('src') } : null,
          close: { w: b.width, h: b.height, cy: b.top + b.height / 2, label: c.querySelector('.avail-close').getAttribute('aria-label') }, hint: c.querySelector('.avail-open').getAttribute('aria-description'),
          clipTop: parseFloat((getComputedStyle(c).clipPath.match(/inset\\((-?[\\d.]+)px/) ?? [])[1]) };
      });
      const bx = hint.querySelector('.avail-buttons');
      const br = bx.getBoundingClientRect();
      return { hidden: hint.hidden, open: hint.classList.contains('open'), top: hr.top, right: hr.right, cx: hr.left + hr.width / 2, cards,
        buttons: { shown: !bx.hidden && +getComputedStyle(bx).opacity > 0.99, inert: bx.inert, top: br.top, cx: br.left + br.width / 2, labels: [...bx.querySelectorAll('button')].map((x) => x.textContent.trim()) } };
    })()`);
  const settle = () => ctx.wait(750); // Bewegung 450 ms, Ueberblenden 280 ms
  const arrived = () => ctx.run(`window.jc.notifications().then((d) => d.arrived)`);
  const openCard = (i) => ctx.run(`document.querySelectorAll('.home .avail-card:not(.gone) .avail-open')[${i}].click()`);
  const closeCard = (i) => ctx.run(`document.querySelectorAll('.home .avail-card:not(.gone) .avail-close')[${i}].click()`);
  /** Untereinander: jede Karte 8 unter der vorigen, Massstab 1, bedienbar. */
  const listed = (g) => g.cards.every((c, i) => !c.inert && near(c.width, g.cards[0].width) && (i === 0 || near(c.top, g.cards[i - 1].bottom + 8)));

  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  SEERR.permissions = 32;
  await debug('requests?count=5&open=5&by=1'); // fuenf eigene wartende Filmanfragen (TMDB 90001 bis 90005)
  await debug('requests?count=1&open=1&by=1&type=tv'); // eine Serie (90006)
  for (const [tmdb, title, extra] of [[90001, 'Aurora Protocol'], [90002, 'The Last Lighthouse'], [90003, 'Neon Harbor'], [90004, 'Sternenstaub'], [90005, 'Ein sehr langer Titel, der in der Karte umbrechen muss'], [90006, 'Code of the Wild', '&type=tv']]) {
    await debug(`media?tmdb=${tmdb}&title=${encodeURIComponent(title)}${extra ?? ''}`);
  }
  await ctx.run(`window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' }).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.topbar')`, 9000);
  await ctx.wait(1500);
  await sync(); // Ausgangsstand (der erste Abgleich ist still)
  await go('#/home', `!!document.querySelector('.home .rows .row')`);
  check('Ohne neu Verfuegbares kein Hinweis', (await geo())?.hidden === true && (await arrived()).length === 0);

  // ---------- Ein Titel ----------
  // Beim ersten Nachsehen kommt der Eintrag der Mediathek nicht (wie bei einem Aussetzer des Servers)
  const ids = movie('Aurora Protocol').ProviderIds;
  movie('Aurora Protocol').ProviderIds = {};
  await debug('request?id=1&status=5');
  await sync();
  check('Ein Titel wird verfuegbar: eine Karte erscheint', await waitFor(`(() => { const h = document.querySelector('.home .avail-hint'); return !!h && !h.hidden && h.querySelectorAll('.avail-card').length === 1; })()`, 4000));
  await settle();
  check('...findet ihn die Suche in der Mediathek nicht, bleibt das Logo weg', (await geo()).cards[0].art !== 'logo', (await geo()).cards[0].art);
  movie('Aurora Protocol').ProviderIds = ids;
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  check('...der naechste Aufbau der Seite sucht noch einmal und zeigt es', await waitFor(`document.querySelector('.home .avail-art')?.dataset.kind === 'logo'`, 8000));
  await waitFor(`document.querySelector('.home .avail-art img')?.complete === true`, 4000);
  await settle();
  let g = await geo();
  const c0 = g.cards[0];
  check('...Funkeln, "Neu verfügbar" und der Titel', c0.head === 'Neu verfügbar' && c0.sub === 'Aurora Protocol' && (await ctx.run(`!!document.querySelector('.home .avail-card .avail-icon .ico svg')`)), JSON.stringify([c0.head, c0.sub]));
  const corner = await ctx.run(`(() => { const r = document.querySelector('.avail-hint').getBoundingClientRect(); return { bottom: innerHeight - r.bottom, right: innerWidth - r.right }; })()`);
  check('...unten rechts mit Abstand zum Fensterrand', near(corner.right, 24) && near(corner.bottom, 24), JSON.stringify(corner));
  check('...rechts das Logo der Mediathek, eingepasst in hoechstens 120 x 40', c0.art === 'logo' && c0.img?.ok && c0.img.w <= 120.5 && c0.img.h <= 40.5 && /\/Logo/.test(c0.img.src), JSON.stringify(c0.img));
  check('...das X als runder Knopf 32 px, mittig zur Karte, "Hinweis schließen"', near(c0.close.w, 32, 0.5) && near(c0.close.h, 32, 0.5) && near(c0.close.cy, c0.cy, 1) && c0.close.label === 'Hinweis schließen', JSON.stringify(c0.close));
  check('...ohne Knopfzeile, ein Klick oeffnet den Titel', !g.buttons.shown && c0.hint === 'Öffnet den Titel');
  await ctx.capture(path.join(out, 'AH-01-ein-titel.png'));
  await ctx.run(`document.querySelector('.who').click()`);
  check('Profilmenue verdeckt keine halbe Karte', await waitFor(`!!document.querySelector('.menu.open') && getComputedStyle(document.querySelector('.avail-open')).visibility === 'hidden'`, 2000));
  await ctx.run(`[...document.querySelectorAll('.menu.open .menu-item')].find(b => b.querySelector('.lbl').textContent === 'Mitteilungen').click()`);
  check('Auch beim Mitteilungspanel bleibt die Karte verborgen', await waitFor(`!!document.querySelector('.notice-panel.open') && getComputedStyle(document.querySelector('.avail-close')).visibility === 'hidden'`, 2000));
  await ctx.wait(300);
  input({ type: 'keyDown', keyCode: 'Escape' });
  check('Nach Escape ist derselbe Hinweis wieder bedienbar', await waitFor(`!document.querySelector('.notice-panel') && document.querySelector('.avail-open').checkVisibility({ visibilityProperty: true })`, 2000));

  // Waehrend des Players nicht da, danach wieder
  await ctx.run(`document.documentElement.classList.add('playing')`);
  check('Waehrend der Player spielt, ist der Hinweis nicht da', await waitFor(`document.querySelector('.home .avail-hint').hidden === true`, 1500));
  await ctx.run(`document.documentElement.classList.remove('playing')`);
  check('...danach steht er wieder da', await waitFor(`document.querySelector('.home .avail-hint').hidden === false`, 1500));

  await closeCard(0);
  check('X schliesst den Hinweis', await waitFor(`document.querySelector('.home .avail-hint').hidden === true`, 3000));
  check('...der Eintrag bleibt ungelesen unter Mitteilungen, der Hinweis kommt fuer ihn nicht wieder', (await item('seerr-1-available'))?.read === false && (await arrived()).length === 0);
  await sync();
  check('...auch nicht nach einem weiteren Abgleich', (await arrived()).length === 0 && (await geo()).hidden);

  // ---------- Mehrere: Stapel ----------
  for (const id of [2, 3, 4, 5, 6]) await debug(`request?id=${id}&status=5`);
  await sync();
  check('Fuenf Titel werden verfuegbar: ein Stapel mit fuenf Karten', await waitFor(`document.querySelectorAll('.home .avail-hint:not([hidden]) .avail-card').length === 5`, 4000));
  await waitFor(`[...document.querySelectorAll('.home .avail-art img')].every((i) => i.complete)`, 4000);
  await settle();
  const list = await arrived();
  g = await geo();
  const [top, e1, e2, e3, e4] = g.cards;
  check('...oben "Neu verfügbar" und der neueste Titel mit "· +4"', top.head === 'Neu verfügbar' && top.sub === `${list[0].title} · +4`, JSON.stringify([top.head, top.sub]));
  check('...zwei Kanten je 8 px tiefer, je Stufe 6 % kleiner, nur ihr Glas', near(e1.bottom, top.bottom + 8) && near(e2.bottom, top.bottom + 16) && near(e1.width, top.width * 0.94, 2) && near(e2.width, top.width * 0.88, 2) && e1.content === 0 && e2.content === 0 && e1.opacity === 1, JSON.stringify([top.bottom, e1.bottom, e2.bottom, top.width, e1.width, e2.width, e1.content]));
  check('...die weiteren nicht zu sehen; nur die oberste ist bedienbar', e3.opacity === 0 && e4.opacity === 0 && !top.inert && [e1, e2, e3, e4].every((c) => c.inert));
  check('...von den Kanten nur der Streifen unter der Karte davor (kein Glas hinter der obersten, sie sieht aus wie eine einzelne)', top.clipTop === -60 && near(e1.clipTop, e1.height - 8 / 0.94, 0.5) && near(e2.clipTop, e2.height - 8 / 0.88, 0.5), JSON.stringify([top.clipTop, e1.clipTop, e1.height, e2.clipTop, e2.height]));
  check('...ihr X heisst "Alle schließen", ein Klick zeigt alle', top.close.label === 'Alle schließen' && top.hint === 'Zeigt alle neuen Titel');
  await ctx.capture(path.join(out, 'AH-02-stapel.png'));

  // ---------- Aufklappen ----------
  await openCard(0);
  await settle();
  g = await geo();
  check('Klick klappt auf: fuenf Karten untereinander, 8 px Abstand, alle bedienbar und ganz zu sehen', g.open && g.cards.length === 5 && listed(g) && g.cards.every((c) => c.clipTop === -60), JSON.stringify(g.cards.map((c) => [Math.round(c.top), Math.round(c.bottom), Math.round(c.width), c.inert])));
  const subs = g.cards.map((c) => c.sub);
  check('...jede nennt ihren Titel und "Film · neu verfügbar" bzw. "Serie · neu verfügbar"', g.cards.every((c, i) => c.head === list[i].title) && subs.filter((s) => s === 'Serie · neu verfügbar').length === 1 && subs.filter((s) => s === 'Film · neu verfügbar').length === 4, JSON.stringify(subs));
  check('...je Karte ihr X ("Hinweis schließen"), ein Klick oeffnet den Titel', g.cards.every((c) => c.close.label === 'Hinweis schließen' && c.hint === 'Öffnet den Titel'));
  check('...darunter mittig "Weniger anzeigen" und "Alle schließen"', g.buttons.shown && !g.buttons.inert && JSON.stringify(g.buttons.labels) === '["Weniger anzeigen","Alle schließen"]' && near(g.buttons.cx, g.cx, 1) && near(g.buttons.top, g.cards[4].bottom + 8), JSON.stringify(g.buttons));
  const byTitle = (t) => g.cards.find((c) => c.head === t);
  check('...Bilder: ohne Logo das Miniaturbild (78 x 44), sonst das Plakat (30 x 44); ohne Eintrag der Mediathek keins', byTitle('The Last Lighthouse')?.art === 'thumb' && near(byTitle('The Last Lighthouse').img.w, 78, 0.5) && near(byTitle('The Last Lighthouse').img.h, 44, 0.5) && byTitle('Neon Harbor')?.art === 'poster' && near(byTitle('Neon Harbor').img.w, 30, 0.5) && !byTitle('Sternenstaub')?.art && !byTitle('Code of the Wild')?.art, JSON.stringify(g.cards.map((c) => [c.head, c.art, c.img && [Math.round(c.img.w), Math.round(c.img.h)]])));
  const long = byTitle('Ein sehr langer Titel, der in der Karte umbrechen muss');
  check('...ein langer Titel bricht um, die Karte wird hoeher und die naechste rueckt nach', !!long && long.height > g.cards.find((c) => c.head === 'Sternenstaub').height, JSON.stringify(g.cards.map((c) => c.height)));
  await ctx.capture(path.join(out, 'AH-03-aufgeklappt.png'));

  // Mitten in der Bewegung umkehren: zu, nach 150 ms wieder auf
  await ctx.run(`document.querySelector('.home [data-action="avail-less"]').click()`);
  await ctx.wait(150);
  const mid = await geo();
  // Der Stapel ist unten verankert. Beim Schliessen wandert die oberste Karte zurueck nach unten.
  check('Die oberste Karte bewegt sich beim Zuklappen nach unten', !mid.open && mid.cards[0].top > g.cards[0].top + 10 && mid.cards[0].top < top.top - 5, JSON.stringify([g.cards[0].top, mid.cards[0].top, top.top]));
  await openCard(0);
  await settle();
  g = await geo();
  check('...umgekehrt endet sie wieder aufgeklappt, untereinander', g.open && listed(g));

  // X einer Karte nimmt nur sie
  const gone = g.cards[2].head;
  await closeCard(2);
  await waitFor(`document.querySelectorAll('.home .avail-card:not(.gone)').length === 4`, 3000);
  await settle();
  g = await geo();
  check('X einer Karte nimmt nur diesen Titel, die uebrigen ruecken nach und bleiben aufgeklappt', g.open && g.cards.length === 4 && !g.cards.some((c) => c.head === gone) && listed(g), JSON.stringify(g.cards.map((c) => c.head)));
  const goneId = list.find((x) => x.title === gone)?.id;
  check('...sein Eintrag bleibt ungelesen', goneId && (await item(goneId))?.read === false, goneId);

  // Eine Karte oeffnet ihren Titel
  const lhId = list.find((x) => x.title === 'The Last Lighthouse')?.id;
  const lhIndex = g.cards.findIndex((c) => c.head === 'The Last Lighthouse');
  await openCard(lhIndex);
  check('Eine Karte oeffnet ihren Titel in der Mediathek', await waitFor(`location.hash === '#/item/${lighthouse.Id}'`, 6000), await ctx.run('location.hash'));
  check('...ihr Eintrag ist gelesen, der Hinweis ist fuer sie erledigt', (await item(lhId))?.read === true && !(await arrived()).some((x) => x.title === 'The Last Lighthouse'));
  await go('#/home', `!!document.querySelector('.home .rows .row')`);
  await settle();
  g = await geo();
  check('...zurueck auf der Startseite: drei Titel', !g.hidden && g.cards.length === 3, JSON.stringify(g.cards.map((c) => c.head)));

  // Zuklappen mit "Weniger anzeigen" (Fokus) und Escape
  if (!g.open) await openCard(0);
  await settle();
  await ctx.run(`document.querySelector('.home [data-action="avail-less"]').focus(); document.querySelector('.home [data-action="avail-less"]').click()`);
  await settle();
  g = await geo();
  check('"Weniger anzeigen" klappt zu; der Fokus geht auf die oberste Karte', !g.open && g.cards[1].inert && (await ctx.run(`document.activeElement === document.querySelector('.home .avail-card:not(.gone) .avail-open')`)));
  await openCard(0);
  await settle();
  await ctx.run(`document.querySelectorAll('.home .avail-card:not(.gone) .avail-open')[1].focus()`);
  input({ type: 'keyDown', keyCode: 'Escape' });
  await settle();
  check('Escape klappt zu', (await geo()).open === false);

  // "Bewegung reduzieren": Ueberblendung, die Karten fahren nicht
  await ctx.reducedMotion(true);
  await waitFor(`document.documentElement.dataset.anim === 'reduced'`, 2000);
  await openCard(0);
  await ctx.wait(40);
  g = await geo();
  check('Bewegung reduzieren: aufgeklappt steht sofort am Ziel (ohne Fahrt)', g.open && listed(g), JSON.stringify(g.cards.map((c) => [Math.round(c.top), Math.round(c.bottom)])));
  await ctx.reducedMotion(false);
  await waitFor(`document.documentElement.dataset.anim !== 'reduced'`, 2000);

  // "Alle schließen"
  await settle();
  await ctx.run(`document.querySelector('.home [data-action="avail-close-all"]').click()`);
  check('"Alle schließen" nimmt den Hinweis ganz weg', await waitFor(`document.querySelector('.home .avail-hint').hidden === true`, 3000));
  const others = list.filter((x) => x.title !== 'The Last Lighthouse');
  const stillUnread = await Promise.all(others.map((x) => item(x.id).then((n) => n?.read === false)));
  check('...die Eintraege bleiben, wie sie sind (ungelesen; nur der geoeffnete ist gelesen)', (await arrived()).length === 0 && stillUnread.every(Boolean), JSON.stringify(stillUnread));

  // ---------- Schmalstes Fenster (das Programm laesst nicht unter seine Mindestbreite) ----------
  movie('Aurora Protocol').ProviderIds = { Tmdb: '90007' }; // eine neue Anfrage (90007) mit dem Logo von Aurora Protocol
  await debug('requests?count=1&open=1&by=1');
  await debug('media?tmdb=90007&title=Aurora%20Protocol');
  await sync();
  await debug('request?id=7&status=5');
  await sync();
  ctx.win.setContentSize(420, 860);
  await ctx.wait(800);
  await waitFor(`!document.querySelector('.home .avail-hint').hidden`, 3000);
  await settle();
  g = await geo();
  const w = await ctx.run('window.innerWidth');
  const fits = await ctx.run(`(() => { const r = document.querySelector('.home .avail-card:not(.gone) .avail-text').getBoundingClientRect(); return r.width; })()`);
  check('Schmalstes Fenster: die Karte passt in die Breite, mit Logo bleibt dem Titel Platz', g.cards.length === 1 && g.cards[0].art === 'logo' && g.cards[0].left >= 0 && g.cards[0].left + g.cards[0].width <= w + 0.5 && fits >= 120, JSON.stringify({ w, card: [g.cards[0]?.left, g.cards[0]?.width], text: fits, img: g.cards[0]?.img }));
  await ctx.capture(path.join(out, 'AH-04-schmal.png'));
  ctx.win.setContentSize(1440, 900);

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
