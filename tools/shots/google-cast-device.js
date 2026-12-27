// "Uebertragen auf Chromecast" im Ganzen (Plan-Chromecast.md): die echte App, von der Oberflaeche bis zur TLS-Verbindung, mit einem nachgebauten Geraet
// (test/fake-cast.js) auf 127.0.0.1. Bedient wird mit der Maus, geprueft, was beim Geraet ankommt. Die Oberflaeche in allen Zustaenden prueft google-cast.js,
// die Sonderfaelle des Ablaufs test/google-cast-flow.test.js. Mock-Server auf Port 8900.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/google-cast-device.js
const fs = require('node:fs');
const path = require('node:path');
const { server, state, items } = require('../mock-server');
const { startFakeCast } = require('../../test/fake-cast');
const { CastChannel } = require('../../src/main/google-cast-channel');

const SEC = 1e7;

module.exports = async (ctx) => {
  let pass = 0;
  let fail = 0;
  const check = (name, ok, detail = '') => {
    if (ok) pass++;
    else fail++;
    const more = typeof detail === 'string' ? detail : JSON.stringify(detail);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${more ? ` (${more})` : ''}`);
  };
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const PORT = 8900;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const until = async (fn, ms = 8000) => {
    const end = Date.now() + ms;
    for (;;) {
      if (await fn()) return true;
      if (Date.now() > end) return false;
      await ctx.wait(30);
    }
  };
  const waitFor = (js, ms) => until(() => ctx.run(js), ms);
  const shot = (name, win) => ctx.capture(path.join(out, `gcast-device-${name}.png`), win);

  const fake = await startFakeCast({ item: (id) => items.get(id) });
  process.env.JC_FAKE_CAST = `127.0.0.1:${fake.port}`;
  // Der Ausweis des nachgebauten Geraets gilt nur gegen seine eigene Wurzel; ohne ihn (fake.auth = null) fragt die App wie bei jedem fremden Geraet
  ctx.googleCast.openChannel = (at) => new CastChannel({ ...at, authenticate: fake.authenticate });
  const cast = () => ctx.googleCast.state;
  const sent = () => fake.commands.map((m) => m.command);

  const wc = ctx.win.webContents;
  const click = async (sel, target = wc) => {
    const p = await target.executeJavaScript(`(() => { const e = document.querySelector(${JSON.stringify(sel)}); const r = e?.getBoundingClientRect(); return r?.width ? { x: Math.round(r.left + r.width / 2), y: Math.round(r.top + r.height / 2) } : null; })()`);
    if (!p) return false;
    target.sendInputEvent({ type: 'mouseDown', ...p, button: 'left', clickCount: 1 });
    target.sendInputEvent({ type: 'mouseUp', ...p, button: 'left', clickCount: 1 });
    await ctx.wait(80);
    return true;
  };
  const head = () => ctx.run(`document.querySelector('.gcast.in .handoff-title')?.textContent ?? null`);
  const choose = async (name) => {
    await click('.gcast-btn');
    await waitFor(`!!document.querySelector('.gcast-panel:not(.closing) .gcast-row')`);
    await ctx.wait(300);
    const row = await ctx.run(`document.querySelector('.gcast-row .lbl')?.textContent`);
    await click('.gcast-row');
    return row === name;
  };
  const leave = async () => {
    wc.sendInputEvent({ type: 'keyDown', keyCode: 'Escape' });
    wc.sendInputEvent({ type: 'keyUp', keyCode: 'Escape' });
    await waitFor(`!document.querySelector('.gcast-panel')`);
    await ctx.wait(100);
  };
  const open = async (item) => {
    await ctx.run(`location.hash = '#/item/${item.Id}'`);
    await waitFor(`!!document.querySelector('.detail-play')`, 9000);
    await ctx.wait(500);
  };
  /** Klappt die Karte auf, wenn sie zu ist. */
  const card = async () => {
    if (!(await ctx.run(`!!document.querySelector('.gcast.open')`))) await click('.gcast .handoff-btn');
    await ctx.wait(400);
  };

  ctx.win.setContentSize(1280, 820);
  await ctx.wait(300);
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.home .rows .row')`, 12000);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false }, player: { resumeRewindSec: 0, pauseScreen: false, autoplayNext: true } })`);
  const movie = [...items.values()].find((i) => i.Type === 'Movie' && i.MediaSources?.length);
  const first = [...items.values()].find((i) => i.Type === 'Episode' && [...items.values()].some((n) => n.SeriesId === i.SeriesId && n.ParentIndexNumber === i.ParentIndexNumber && n.IndexNumber === i.IndexNumber + 1));
  const second = [...items.values()].find((n) => n.SeriesId === first.SeriesId && n.ParentIndexNumber === first.ParentIndexNumber && n.IndexNumber === first.IndexNumber + 1);

  // ================= Verbinden =================
  const { auth } = fake;
  fake.auth = null;
  await open(movie);
  check('Die Liste nennt das Geraet', await choose('Wohnzimmer'));
  const asked = await waitFor(`!!document.querySelector('.mdl-scrim:not(.closing) .mdl')`);
  check('Kann es sich nicht ausweisen, fragt die App, bevor es etwas bekommt', asked && !fake.app && !fake.commands.length, cast().ask);
  await ctx.wait(300);
  await click('.mdl-actions .btn:first-child'); // Abbrechen
  check('...bei "Abbrechen" bleibt alles aus', await until(() => cast().phase === 'off' && !cast().error) && !fake.app);
  fake.auth = auth;
  if (!(await ctx.run(`!!document.querySelector('.gcast-panel:not(.closing)')`))) await click('.gcast-btn');
  await waitFor(`!!document.querySelector('.gcast-panel:not(.closing) .gcast-row')`);
  await ctx.wait(300);
  await click('.gcast-row');
  check('Mit gueltigem Ausweis verbindet es ohne Frage, noch ohne Zugang zum Konto', await waitFor(`document.querySelector('.gcast-btn')?.dataset.icon === 'gcast-on'`) && cast().phase === 'ready' && !fake.commands.length, cast().phase);
  await leave();

  // ================= Film =================
  await click('.detail-play');
  check('"Abspielen" laeuft auf dem Fernseher, nicht hier', await until(() => fake.media?.state === 'PLAYING' && cast().phase === 'playing') && !ctx.player.active && fake.media.info.customData.itemId === movie.Id, { fernseher: fake.media?.state, hier: ctx.player.active });
  check('...die Karte klappt auf und nennt ihn', await waitFor(`document.querySelector('.gcast.open .handoff-title')?.textContent === 'Läuft auf Wohnzimmer'`), await head());
  await ctx.wait(400);
  await shot('film');
  await click('.gcast-toggle');
  check('Pause kommt an', await until(() => fake.media.state === 'PAUSED') && await waitFor(`document.querySelector('.gcast .handoff-title').textContent === 'Pausiert auf Wohnzimmer'`));
  const before = fake.position;
  await click('.gcast-main .gcast-key:last-child');
  check('Der Sprung auch', await until(() => Math.abs(fake.position - before - 10) < 1), { vorher: before, nachher: fake.position });
  await click('.gcast-toggle');
  await until(() => fake.media.state === 'PLAYING');

  // Verbindung weg und wieder da
  const phases = [];
  ctx.googleCast.on('state', (s) => phases.push(s.phase)); // sie steht oft nach wenigen Millisekunden wieder
  fake.drop();
  check('Verbindung weg: sie kommt von selbst wieder, ohne neu zu laden', await until(() => phases.includes('lost') && cast().phase === 'playing') && sent().filter((c) => c === 'PlayNow').length === 1, sent());

  // ================= Zurueck hierher und wieder hinaus =================
  fake.seek(900);
  await until(() => Math.abs(cast().session.positionTicks / SEC - 900) < 3);
  await card();
  await click('.gcast-actions .btn.primary');
  check('"Hier fortsetzen": hier laeuft der Film an derselben Stelle, der Fernseher ist aus', await until(() => ctx.player.state.phase === 'playing', 12000) && await until(() => !fake.app) && Math.abs(ctx.player.state.position - 900) < 6 && ctx.player.cur.item.Id === movie.Id, { stelle: ctx.player.state.position, app: !!fake.app });
  check('...und die Uebertragung ist zu Ende', cast().phase === 'off' && sent().at(-1) === 'Stop');
  const overlay = ctx.player.overlay.webContents;
  await ctx.wait(600);
  await overlay.executeJavaScript(`document.querySelector('.ibtn .wave').closest('button').click()`);
  await until(() => overlay.executeJavaScript(`!!document.querySelector('.pop.cast.open .opt')`));
  await overlay.executeJavaScript(`document.querySelector('.pop.cast .opt').click()`);
  check('Aus dem Player auf den Fernseher: dort laeuft es weiter, hier ist zu', await until(() => fake.media?.state === 'PLAYING' && !ctx.player.active, 12000) && fake.position > 895 && fake.position < 930, { fernseher: fake.position, hier: ctx.player.active });
  await waitFor(`!!document.querySelector('.gcast.in')`);

  // ================= Folgen, Spuren =================
  await open(first);
  await click('.detail-play');
  check('Eine Folge ersetzt den eigenen Film ohne Frage', await until(() => fake.media?.info.customData.itemId === first.Id && cast().phase === 'playing') && !cast().ask && cast().hasNext, cast().session?.nowPlaying?.name);
  await card();
  await until(() => cast().tracks && !cast().tracks.busy);
  const { audio, audioIndex } = cast().tracks;
  const wanted = audio.find((t) => t.index !== audioIndex);
  if (wanted) {
    await click('.gcast-keys > .gcast-key:first-child');
    await waitFor(`!!document.querySelector('.menu:not(.panel) .menu-item')`);
    await ctx.wait(250);
    await ctx.run(`[...document.querySelectorAll('.menu:not(.panel) .menu-item')].find((x) => x.textContent === ${JSON.stringify(wanted.label)}).click()`);
    check('Andere Tonspur im Menue der Karte: der Fernseher spielt sie', await until(() => fake.media?.info.customData.audioStreamIndex === wanted.index && fake.media.state === 'PLAYING' && cast().tracks?.busy === false), cast().tracks);
  }
  fake.finish();
  check('Die naechste Folge beginnt dort von selbst, Kapsel und Titelzeile gehen mit', await until(() => fake.media?.info.customData.itemId === second.Id && cast().phase === 'playing') && await until(() => cast().session.nowPlaying.id === second.Id), cast().session?.nowPlaying?.name);
  await ctx.wait(400);
  await shot('folge');

  // ================= Der Fernseher erreicht den Server nicht =================
  ctx.googleCast.t.silence = 700;
  fake.unreachable = true;
  await open(movie);
  await click('.detail-play');
  check('Erreicht der Fernseher den Server nicht, sagt es ein Fenster', await waitFor(`document.querySelector('.mdl-scrim:not(.closing) .mdl-body')?.textContent === 'Wohnzimmer erreicht deinen Jellyfin-Server nicht.'`, 9000), cast().error);
  await ctx.wait(300);
  await shot('fehler');
  fake.unreachable = false;
  await click('.mdl-actions .btn:last-child');
  check('..."Erneut versuchen" spielt ihn', await until(() => fake.media?.info.customData.itemId === movie.Id && cast().phase === 'playing', 9000) && !cast().error, cast().phase);

  // ================= Ende =================
  await card();
  await click('.gcast-actions .btn:last-child');
  check('"Übertragung beenden": die Kapsel ist gleich weg, der Fernseher aus', await waitFor(`!document.querySelector('.gcast.in')`, 1500) && await until(() => !fake.app) && sent().at(-1) === 'Stop');
  await click('.detail-play');
  check('Danach spielt "Abspielen" wieder hier', await until(() => ctx.player.state.phase === 'playing', 12000) && !fake.app);
  await ctx.player.stop();
  await until(() => !ctx.player.active);

  const { token } = ctx.backend.client;
  const files = fs.readdirSync(ctx.app.getPath('userData'), { recursive: true, withFileTypes: true }).filter((f) => f.isFile() && /google-cast\.json$|\.log$/.test(f.name));
  check('Das Token steht weder im Protokoll noch in der Ablage der Uebertragung', files.length > 1 && !files.some((f) => fs.readFileSync(path.join(f.parentPath, f.name), 'utf8').includes(token)), files.map((f) => f.name));

  console.log(`Ergebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  delete process.env.JC_FAKE_CAST;
  await fake.close();
  state.remote.length = 0;
  server.closeAllConnections?.();
  server.close();
  if (fail) process.exitCode = 1;
};
