// Sprache und Untertitel gehen mit (seit 1.2.129; JC_DEV=1, JC_FAKE_MPV=1): zur naechsten Folge (Knopf, Folgenliste, von selbst), zum naechsten Teil eines Films
// und in eine andere Fassung, von der Detailseite in den Player und nach dem Schliessen nicht weiter. Geprueft wird, was der Server gefragt wird (Fassung,
// Ton, Untertitel in einer PlaybackInfo je Titel), und der Haken in den Menues. Der Testserver nennt mit state.variants in jeder Folge andere Spuren. Seit 1.2.138
// auch, dass die Wahl dieselben Spuren meint, wenn am Server eine Untertiteldatei dazukommt oder geht (__debug/beside).
//   Harbor Lights, Folge 1  4K: Deutsch 1, Englisch 2, Untertitel de erzwungen 3, en 4, de 5; 1080p: Englisch 1, Deutsch 2, Untertitel en 3, de 4, de erzwungen 5
//                  Folge 2  ohne Englisch; 4K: Kommentar 1, Deutsch 2, Untertitel de erzwungen 3, de 4
//                  Folge 3  Deutsch 1, "Commentary" 2, Englisch 3, Untertitel de erzwungen 4, en SDH 5, en 6, de 7
//   Iron Meridian           4K: Englisch 1, Deutsch 2, Untertitel en 3, de 4, de erzwungen 5; 1080p: Deutsch 1, Englisch 2, Untertitel de erzwungen 3, en 4, de 5
//   Neon Harbor             daneben Deutsch 0 (Text), Deutsch 1 (Bild), Spanisch 2 (Ton); in der Datei Englisch 4 (TrueHD), Deutsch 5, Untertitel en 6, de erzwungen 7
//   Paper Moons     Teil 1  Englisch 1, Deutsch 2, Untertitel en 3, de 4, de erzwungen 5; Teil 2: Deutsch 1, Englisch 2, Untertitel de erzwungen 3, en 4, de 5
const path = require('node:path');
const { server, items, state, fileTracks, secondVersionId } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(!!ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  const same = (name, got, want) => check(name, JSON.stringify(got) === JSON.stringify(want), JSON.stringify(got));
  const errors = [];
  ctx.win.webContents.on('console-message', (e) => (e.level === 'error' || e.level >= 3) && errors.push(`Seite: ${e.message}`));
  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  state.variants = true;
  ctx.win.setContentSize(1440, 900);
  const player = ctx.player;
  player.fake.env.FAKE_TRACKS = JSON.stringify(fileTracks());
  await ctx.wait(400);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);

  const all = (type) => [...items.values()].filter((i) => i.Type === type);
  const show = all('Series').find((s) => s.Name === 'Harbor Lights');
  const [e1, e2, e3] = all('Episode').filter((e) => e.SeriesId === show.Id && e.ParentIndexNumber === 1).sort((a, b) => a.IndexNumber - b.IndexNumber).map((e) => e.Id);
  const film = all('Movie').find((m) => m.Name === 'Iron Meridian').Id;
  const twoParts = all('Movie').find((m) => m.Name === 'Paper Moons').Id;

  const until = async (fn, ms = 9000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await fn()) return true;
      await ctx.wait(60);
    }
    return false;
  };
  /** Die Fragen nach der Wiedergabe seit dem letzten Aufruf: Fassung, Ton, Untertitel. */
  const asked = () => state.log.splice(0).filter((l) => l.at === 'PlaybackInfo').map((l) => [l.mediaSourceId, l.audioIndex, l.subtitleIndex]);
  /** Als haette hier noch niemand etwas gesehen; settings: die Einstellungen fuer Ton und Untertitel. */
  const fresh = async (settings = {}) => {
    for (const k of ['tracks', 'progress', 'played', 'lastPlayed']) state[k].clear();
    await ctx.run(`import('./js/state.js').then((m) => m.updateSettings(${JSON.stringify({ player: { audioLanguage: 'server', subtitleMode: 'server', subtitleLanguage: 'server', ...settings } })})).then(() => true)`);
    await ctx.wait(400); // die offene Seite hat ihre Vorschau neu geplant
    state.log.length = 0;
  };

  // ---------- Player ----------
  const ev = (js) => (player.overlay ? player.overlay.webContents.executeJavaScript(js).catch((e) => (/disposed/i.test(String(e?.message ?? e)) ? null : Promise.reject(e))) : Promise.resolve(null));
  let listening = null;
  const runs = async (id) => {
    const ok = await until(() => player.cur?.item.Id === id && player.cur.started && !player.busy && player.state.phase === 'playing', 14000);
    if (ok && listening !== player.overlay) {
      listening = player.overlay;
      listening.webContents.on('console-message', (e) => (e.level === 'error' || e.level === 'warning' || e.level >= 2) && errors.push(`Player: ${e.message}`));
    }
    await ctx.wait(250);
    return ok;
  };
  const start = async (req) => {
    await ctx.run(`window.jc.play(${JSON.stringify(req)}).then(() => true)`);
    return runs(req.itemId);
  };
  const close = async () => {
    await ev(`window.player.send({ type: 'close' })`);
    await until(() => !player.mpv && !player.overlay);
    await ctx.wait(700);
  };
  const button = (...titles) => titles.map((t) => `.ctrls .ibtn[title="${t}"]`).join(', ');
  const TRACKS = button('Ton und Untertitel', 'Audio and subtitles');
  const QUALITY = button('Qualität & Bildformat', 'Quality & aspect ratio');
  const EPISODES = button('Folgen', 'Episodes');
  const PARTS = button('Teile', 'Parts');
  const NEXT = button('Nächste Folge', 'Next episode');
  const popOpen = () => ev(`!!document.querySelector('.pop.open')`);
  const openPop = async (btn) => {
    await until(() => ev(`(() => { const b = document.querySelector(${JSON.stringify(btn)}); return !!b && !b.hidden && !b.disabled; })()`), 6000);
    await ev(`document.querySelector(${JSON.stringify(btn)})?.click()`);
    const ok = await until(popOpen, 3000);
    await ctx.wait(300);
    return ok;
  };
  const closePop = async () => {
    await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
    await until(async () => !(await popOpen()), 2000);
    await ctx.wait(150);
  };
  /** Was das offene Menue zeigt: die Nummern des Servers zu den Zeilen mit Haken (null: "Aus"). Die Zeilen stehen wie in state.tracks, vor den Untertiteln "Aus". */
  const checkedRows = async () => {
    const at = await ev(`[...document.querySelectorAll('.pop.cols .col')].map((c) => [...c.querySelectorAll('.opt')].flatMap((o, i) => (o.classList.contains('sel') ? [i] : [])))`);
    const { audio, sub } = player.state.tracks;
    return [at?.[0]?.map((i) => audio[i]?.id), at?.[1]?.map((i) => (i ? sub[i - 1]?.id : null))].flat();
  };
  /** Oeffnet das Menue der Spuren, nennt seine Haken und schliesst es; shot: Name der Aufnahme. */
  const menuShows = async (shot) => {
    await openPop(TRACKS);
    const ids = await checkedRows();
    if (shot) await ctx.capture(path.join(out, `${shot}.png`), player.overlay);
    await closePop();
    return ids;
  };
  /** Waehlt im Menue Ton (audio) und Untertitel (sub, null: "Aus") mit der Nummer des Servers; jede Wahl schliesst es. */
  const choose = async (want) => {
    for (const [col, type] of ['audio', 'sub'].entries()) {
      if (!(type in want)) continue;
      await openPop(TRACKS);
      const row = want[type] === null ? 0 : player.state.tracks[type].findIndex((r) => r.id === want[type]) + col;
      await ev(`document.querySelectorAll('.pop.cols .col')[${col}].querySelectorAll('.opt')[${row}].click()`);
      await until(() => (player.state.tracks[type].find((r) => r.selected)?.id ?? null) === want[type], 3000);
      await ctx.wait(300);
    }
  };
  const next = async (id) => {
    await until(() => player.cur?.next, 6000);
    await ev(`document.querySelector(${JSON.stringify(NEXT)}).click()`);
    return runs(id);
  };

  // ---------- Detailseite ----------
  const openItem = async (id) => {
    await ctx.run(`location.hash = '#/home'`);
    await until(() => ctx.run(`!!document.querySelector('.home')`));
    await ctx.run(`location.hash = '#/item/${id}'`);
    await until(() => ctx.run(`!!document.querySelector('.detail .detail-actions [data-action="play"]')`));
    await ctx.wait(1200);
  };
  const MENU = `[...document.querySelectorAll('.menu:not(.closing)')].at(-1)`;
  const clickRow = async (find) => {
    await ctx.run(`(() => { const rows = [...${MENU}.querySelectorAll('.menu-item')]; (${find})(rows)?.click(); })()`);
    await ctx.wait(400);
  };
  /** Oeffnet "…" > name; die Zeilen darin ohne "Zurueck". */
  const openSub = async (name) => {
    await ctx.run(`document.querySelector('.detail [data-action="more"]').click()`);
    await until(() => ctx.run(`!!${MENU}?.querySelector('.menu-item')`), 2000);
    await ctx.wait(250);
    await clickRow(`(rows) => rows.find((b) => b.querySelector('.lbl')?.textContent === ${JSON.stringify(name)})`);
    return ctx.run(`[...${MENU}.querySelectorAll('.menu-item')].slice(1).findIndex((b) => b.classList.contains('selected'))`);
  };
  const closeMenu = async () => {
    await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
    await ctx.wait(350);
  };
  /** Waehlt in "…" > name die Zeile an dieser Stelle (0: die erste nach "Zurueck", bei Untertiteln "Aus"). */
  const pickOnPage = async (name, row) => {
    await openSub(name);
    await clickRow(`(rows) => rows[${row + 1}]`);
  };
  /** Die gewaehlten Zeilen der Seite: [Ton, Untertitel] als Stelle im Menue. */
  const pageShows = async (shot) => {
    const rows = [];
    for (const name of ['Ton', 'Untertitel']) {
      rows.push(await openSub(name));
      if (shot) await ctx.capture(path.join(out, `${shot}-${name.toLowerCase()}.png`));
      await closeMenu();
    }
    return rows;
  };
  const playFromPage = async (id) => {
    await ctx.wait(400); // die Vorschau der Wiedergabe hat ihre Antwort
    state.log.length = 0;
    await ctx.run(`document.querySelector('.detail [data-action="play"]').click()`);
    return runs(id);
  };

  // =============== 1. Auf der Seite gewaehlt, "Naechste Folge": Englisch, ohne Englisch, wieder Englisch ===============
  await fresh();
  await openItem(e1);
  same('Seite von Folge 1: Deutsch ohne Untertitel (Vorgabe des Servers)', await pageShows(), [0, 0]);
  await pickOnPage('Ton', 1);
  await pickOnPage('Untertitel', 2);
  same('Auf der Seite gewaehlt: Englisch mit englischen Untertiteln', await pageShows('TW-01-seite'), [1, 2]);
  check('Folge 1 startet', await playFromPage(e1));
  same('...die Wahl der Seite geht mit, in einer Frage', asked(), [[e1, 2, 4]]);
  same('...und hat im Menue den Haken', await menuShows('TW-02-folge-1'), [2, 4]);
  check('"Naechste Folge": Folge 2 startet', await next(e2));
  same('...ohne Englisch gelten dort die Einstellungen, der Kommentar spielt nicht', asked(), [[e2, 2, -1]]);
  same('...Haken an Deutsch und "Aus"', await menuShows('TW-03-folge-2'), [2, null]);
  check('Folge 3 startet', await next(e3));
  same('...wieder Englisch mit englischen Untertiteln, nicht der Kommentar und nicht die fuer Hoergeschaedigte', asked(), [[e3, 3, 6]]);
  same('...Haken an Englisch', await menuShows('TW-04-folge-3'), [3, 6]);
  await close();

  // =============== 2. Nach dem Schliessen gilt nichts mehr; die Seite zeigt, was der Server jetzt nennt ===============
  await fresh();
  await start({ itemId: e1 });
  await choose({ audio: 2, sub: 4 });
  await close();
  asked();
  await start({ itemId: e3 });
  same('Nach dem Schliessen beginnt eine andere Folge ohne die Wahl', asked(), [[e3, 1, -1]]);
  await close();

  await fresh();
  await openItem(e1);
  await pickOnPage('Version', 1);
  await pickOnPage('Ton', 1);
  await pickOnPage('Untertitel', 1);
  await playFromPage(e1);
  same('Andere Fassung mit eigener Wahl von der Seite', asked(), [[secondVersionId(e1), 2, 3]]);
  await choose({ audio: 1, sub: 4 });
  await close();
  await ctx.wait(600);
  same('Zurueck auf der Seite: Ton und Untertitel, wie sie zuletzt liefen, nicht die Wahl von vorher', await pageShows(), [0, 2]);
  same('...die gewaehlte Fassung ist geblieben', await openSub('Version'), 1);
  await closeMenu();
  await pickOnPage('Ton', 1);
  await ctx.run(`window.jc.play(${JSON.stringify({ itemId: film })}).then(() => true)`);
  await runs(film);
  await close();
  same('Lief etwas anderes, bleibt die Wahl der Seite', (await pageShows())[0], 1);

  // =============== 3. Folgenliste und von selbst ===============
  await fresh();
  await start({ itemId: e1 });
  await choose({ audio: 2, sub: 4 });
  asked();
  await openPop(EPISODES);
  await ev(`document.querySelectorAll('.ep-row')[2].click()`);
  check('Folge 3 aus der Folgenliste', await runs(e3));
  same('...mit der Wahl', asked(), [[e3, 3, 6]]);
  same('...und dem Haken', await menuShows(), [3, 6]);
  await close();

  await fresh();
  await start({ itemId: e1, startTicks: 5385e7 }); // der Simulator endet bei 5400 s
  await choose({ sub: 5 });
  asked();
  check('Am Ende startet Folge 2 von selbst', await until(() => player.cur?.item.Id === e2, 40000) && (await runs(e2)));
  same('...mit deutschen Untertiteln', asked(), [[e2, 2, 4]]);
  same('...und dem Haken', await menuShows(), [2, 4]);
  await close();

  // =============== 4. Feste Einstellung Deutsch, einmal ohne Wahl, einmal "Untertitel aus" ===============
  const german = { audioLanguage: 'de', subtitleMode: 'always', subtitleLanguage: 'de' };
  await fresh(german);
  await start({ itemId: e1 });
  await next(e2);
  await next(e3);
  same('Immer Deutsch und nichts gewaehlt: die Einstellung entscheidet in jeder Folge', asked(), [[e1, 1, 5], [e2, 2, 4], [e3, 1, 7]]);
  await close();
  await fresh(german);
  await start({ itemId: e1 });
  await choose({ sub: null });
  asked();
  await next(e2);
  same('"Aus" gewaehlt: auch in der naechsten Folge ohne Untertitel', [asked(), await menuShows('TW-05-untertitel-aus')], [[[e2, 2, -1]], [2, null]]);
  await close();

  // =============== 5. Film aus zwei Teilen ===============
  await fresh();
  await start({ itemId: twoParts });
  await choose({ audio: 2, sub: 3 });
  asked();
  await openPop(PARTS);
  await ev(`document.querySelectorAll('.ep-row')[1].click()`);
  await until(() => player.cur && player.cur.item.Id !== twoParts);
  const part2 = player.cur.item.Id;
  await runs(part2);
  same('Teil 2 aus der Liste: Deutsch mit englischen Untertiteln wie in Teil 1', [asked(), await menuShows('TW-06-teil-2')], [[[part2, 1, 4]], [1, 4]]);
  await choose({ sub: 5 });
  await close();
  // Teil 2 lief schon: von der Seite aus zaehlt nur, was dort gewaehlt wird
  await openItem(twoParts);
  await pickOnPage('Teil', 0);
  await pickOnPage('Ton', 0);
  await pickOnPage('Teil', 1);
  await playFromPage(part2);
  same('Teil 2 von der Seite: der dort gewaehlte Ton (Englisch), die Untertitel wie zuletzt', asked(), [[part2, 2, 5]]);
  await close();

  // =============== 6. Andere Fassung, hin und zurueck ===============
  await fresh();
  await openItem(film);
  await pickOnPage('Ton', 1);
  await pickOnPage('Untertitel', 1);
  await pickOnPage('Version', 1);
  same('Seite, andere Fassung: Deutsch und englische Untertitel bleiben', await pageShows(), [0, 2]);
  await pickOnPage('Version', 0);
  same('...und zurueck', await pageShows(), [1, 1]);
  await playFromPage(film);
  same('...so spielt der Film', asked(), [[film, 2, 3]]);
  const version = async (name) => {
    await openPop(QUALITY);
    await ev(`[...document.querySelectorAll('.pop .opt')].find((o) => o.querySelector('.lb')?.textContent === ${JSON.stringify(name)}).click()`);
    await until(() => player.busy || state.log.some((l) => l.at === 'PlaybackInfo'), 3000);
    await runs(film);
  };
  await version('1080p');
  same('Fassung im Player gewechselt: dieselben Sprachen', [asked(), await menuShows('TW-07-andere-fassung')], [[[secondVersionId(film), 1, 4]], [1, 4]]);
  await version('4K');
  same('...und zurueck: dieselben Spuren', [asked(), await menuShows()], [[[film, 2, 3]], [2, 3]]);
  await close();

  // =============== 7. Ab Jellyfin 12 ist jede weitere Fassung ein eigener Eintrag ("Weiterschauen" nennt ihre Kennung) ===============
  state.perVersion = true;
  await fresh();
  const other = secondVersionId(e1);
  await openItem(other);
  same('Seite einer Nebenfassung: die Folge ist in ihrer Staffel hervorgehoben', await ctx.run(`[...document.querySelectorAll('.detail .ep.current')].map((e) => e.dataset.id)`), [e1]);
  await openItem(e1);
  asked();
  await start({ itemId: other, startTicks: 1200e7 });
  same('Sie spielt mit ihrer eigenen Kennung', asked(), [[other, 1, -1]]);
  await choose({ audio: 2, sub: 3 });
  await close();
  await ctx.wait(600);
  same('Danach zeigt auch die Seite der Folge, was in ihr zuletzt lief', await pageShows(), [1, 1]);
  state.perVersion = false;

  // =============== 8. Spuren, die nicht aus der Datei kommen, und solche, die mpv nicht lesen kann ===============
  await fresh();
  const beside = all('Movie').find((m) => m.Name === 'Neon Harbor').Id;
  /** Die Zeilen des offenen Menues, wie sie dastehen (Ton, Untertitel). */
  const rowTexts = () => ev(`[...document.querySelectorAll('.pop.cols .col')].map((c) => [...c.querySelectorAll('.opt')].map((o) => o.querySelector('.tx')?.innerText.replace(/\\s*\\n\\s*/g, ' | ')))`);
  await start({ itemId: beside });
  await until(() => player.state.tracks.sub.length === 4, 4000);
  await openPop(TRACKS);
  const [voices, texts] = await rowTexts();
  await ctx.capture(path.join(out, 'TW-08-dateien-daneben.png'), player.overlay);
  await closePop();
  check('Ton und Bilduntertitel aus Dateien neben dem Film stehen im Menue', voices.length === 3 && /^Spanisch/.test(voices[0]) && texts.length === 5 && /^Deutsch \| PGS/.test(texts[2]), JSON.stringify([voices, texts]));
  asked();
  await choose({ audio: 2 });
  await runs(beside);
  same('Spanisch gewaehlt: der Server mischt die Tondatei dazu, und der Haken steht dort', [asked(), player.state.method, await menuShows()], [[[beside, 2, -1]], 'DirectStream', [2, null]]);
  await choose({ audio: 4 });
  await runs(beside);
  same('Zurueck auf eine Spur der Datei: sie laeuft wieder direkt', [asked(), player.state.method, await menuShows()], [[[beside, 4, -1]], 'DirectPlay', [4, null]]);
  await close();
  const flash = () => ev(`document.querySelector('.flash.show')?.textContent ?? ''`);
  player.fake.env.FAKE_NO_DECODER = 'truehd';
  await fresh();
  await start({ itemId: beside });
  check('Den Ton kann mpv nicht lesen: der Server wandelt ihn um, mit einem Hinweis', (await until(() => player.state.method !== 'DirectPlay')) && (await until(async () => /Direkt nicht abspielbar/.test(await flash()), 3000)), await flash());
  await runs(beside);
  await close();
  await fresh({ allowTranscode: false });
  ctx.win.setContentSize(720, 480);
  await start({ itemId: beside });
  check('Darf nicht umgewandelt werden, nennt der Hinweis den Grund', await until(async () => /^Bild oder Ton lässt sich auf diesem Gerät nicht abspielen\.$/.test((await flash()).trim()), 4000), await flash());
  await ctx.capture(path.join(out, 'TW-09-nicht-abspielbar.png'), player.overlay);
  check('...und die Dateien daneben fehlen im Menue', player.state.tracks.audio.map((r) => r.id).join() === '4,5' && !player.state.tracks.sub.some((r) => r.id === 1), JSON.stringify(player.state.tracks.sub.map((r) => r.id)));
  await close();
  ctx.win.setContentSize(1440, 900);
  delete player.fake.env.FAKE_NO_DECODER;
  // Die Sprache der Einstellungen gibt es nur als Datei daneben: Seite und Player nehmen beide den Ton der Datei
  await fresh({ allowTranscode: false, audioLanguage: 'spa' });
  await openItem(beside);
  await openSub('Ton');
  const voicesOnPage = await ctx.run(`[...${MENU}.querySelectorAll('.menu-item')].slice(1).map((b) => b.querySelector('.lbl').textContent + (b.classList.contains('selected') ? ' *' : ''))`);
  await ctx.capture(path.join(out, 'TW-10-seite-ohne-umwandeln.png'));
  await closeMenu();
  same('Auf der Seite stehen dann nur die Tonspuren der Datei zur Wahl', voicesOnPage, ['Englisch *', 'Deutsch']);
  await playFromPage(beside);
  same('...und der Film startet mit ihnen', [asked().at(-1), player.state.method, await menuShows()], [[beside, 4, -1], 'DirectPlay', [4, null]]);
  await close();
  await fresh({ allowTranscode: true });

  // =============== 9. Am Server kommt eine Untertiteldatei dazu: er zaehlt jede Spur dahinter neu, und die offene Seite laedt still nach ===============
  const debug = (q) => fetch(`http://127.0.0.1:8097/__debug/${q}`, { method: 'POST' });
  /** Neben Folge 1 liegen seit eben Untertitel in diesen Sprachen, und der Server meldet es: wahr, sobald die Seite sie neu geholt hat. */
  const filesBeside = async (...languages) => {
    await debug(`beside?id=${e1}&lang=${languages}`);
    state.log.length = 0;
    await debug('push?type=updated');
    const ok = await until(() => state.log.some((l) => l.at === '/Items one' && l.id === e1), 15000);
    await ctx.wait(800);
    return ok;
  };
  /** Was die Seite in "Ton" und "Untertitel" anhakt, mit Namen. */
  const pageNames = async (shot) => {
    const names = [];
    for (const name of ['Ton', 'Untertitel']) {
      await openSub(name);
      names.push(await ctx.run(`${MENU}.querySelector('.menu-item.selected .lbl')?.textContent ?? null`));
      if (shot) await ctx.capture(path.join(out, `${shot}-${name.toLowerCase()}.png`));
      await closeMenu();
    }
    return names;
  };
  await fresh();
  await openItem(e1);
  await ctx.run(`(document.querySelector('.detail')._still = 1)`);
  await pickOnPage('Ton', 1);
  await pickOnPage('Untertitel', 2);
  check('Gewaehlt ist Englisch mit englischen Untertiteln; danach kommt Arabisch als Datei dazu, und die Seite laedt nach', await filesBeside('ara'));
  same('...die Vorschau der Wiedergabe fragt nach denselben Spuren, unter ihren neuen Nummern', asked().at(-1), [e1, 3, 5]);
  same('...ohne neu aufgebaut zu werden, und angehakt ist weiter Englisch', [await ctx.run(`document.querySelector('.detail')._still === 1`), await pageNames('TW-11-datei-dazu')], [true, ['Englisch', 'Englisch']]);
  await playFromPage(e1);
  same('...so startet die Folge', asked(), [[e1, 3, 5]]);
  same('...mit dem Haken an Englisch', await menuShows('TW-12-datei-dazu-player'), [3, 5]);
  await close();

  await fresh();
  await openItem(e1);
  await pickOnPage('Untertitel', 3);
  await openSub('Ton');
  check('Das Menue "Ton" ist offen, waehrend die Seite nachlaedt', (await filesBeside('ara', 'fre')) && (await ctx.run(`!!${MENU}?.querySelector('.menu-item')`)));
  await clickRow(`(rows) => rows[2]`);
  same('...gewaehlt wird, was dort steht, und die Untertitel bleiben', await pageNames(), ['Englisch', 'Englisch']);
  await debug(`beside?id=${e1}&lang=`);
  await pickOnPage('Ton', 0);
  await until(() => state.log.some((l) => l.at === 'PlaybackInfo'), 3000);
  same('Die Dateien sind wieder weg, und die Seite weiss es noch nicht: die Vorschau fragt trotzdem nach dem, was dort steht', asked().at(-1), [e1, 1, 4]);
  await pickOnPage('Ton', 1);
  await playFromPage(e1);
  same('...und es startet das Gewaehlte', [asked(), await menuShows()], [[[e1, 2, 4]], [2, 4]]);
  await close();

  delete player.fake.env.FAKE_TRACKS;
  check('Keine Konsolenfehler', errors.length === 0, errors.slice(0, 3).join(' | '));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
