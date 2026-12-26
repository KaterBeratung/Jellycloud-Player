// Seite eines Seerr-Titels (P12, nach SeerrDetailSheet der Apple-App), mit dem Mock-Server auf Port 8990:
//  - Serie mit Staffeln ("Wintersignale": Staffel 1 da, 2 und 3 offen): Staffeluebersicht mit Stand, "Weitere Staffeln anfragen", Staffelauswahl (vorhandene
//    als Angabe ohne Schalter mit Stand-Tag, Apple 117.2; offene vorausgewaehlt), Anfrage nur der gewaehlten Staffel, danach als angefragt markiert; ein zweiter Klick waehrend der Anfrage zaehlt nicht
//  - Kontingent: vorher als Hinweis, erschoepft ist der Knopf gesperrt; ohne Recht keine Anfrage, sondern der Grund
//  - weitere Titel: eine Karte oeffnet die Seite des anderen Titels, ein Titel der Mediathek (ueber die TMDB-Nummer) die Detailseite dort
//  - Titel der Mediathek (Apple 121.6): "Zur Serie" / "Zum Film" als Hauptknopf, daneben "Weitere Staffeln" (erscheinen zusammen, hoechstens 1 s auf Seerr
//    gewartet), nach der Anfrage geht "Weitere Staffeln"
//  - "In Seerr oeffnen" im Menue "…" (seit 1.2.113): die Adresse des Titels bei Seerr geht an den Browser (hier abgefangen, es oeffnet sich keiner), auch
//    solange Seerr noch nicht geantwortet hat; die Knopfreihe springt nicht. Nach einem Wechsel der Adresse: second-address.js
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/seerr-title.js
const path = require('node:path');
const { shell } = require('electron');
const { server, state, SEERR, items } = require('../mock-server');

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
  const PORT = 8990;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });

  ctx.win.setContentSize(1280, 860);
  await ctx.wait(400);
  SEERR.permissions = 32;
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  await ctx.run(`window.jc.setSettings({ trailer: { autoplay: false, home: false } })`);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  const go = async (hash, ready) => {
    await ctx.run(`location.hash = ${JSON.stringify(hash)}`);
    if (ready) await waitFor(ready, 9000);
    await ctx.wait(400);
  };
  const loaded = `!!document.querySelector('.seerr-page .info-block')`;
  const openPage = async (type, id) => {
    await go('#/home', `!!document.querySelector('.home')`);
    await go(`#/seerr/${type}/${id}`, loaded);
    await ctx.wait(900); // nach dem Einblenden der Seite
  };
  const page = (sel, prop = 'textContent') => ctx.run(`document.querySelector('.seerr-page ${sel}')?.${prop} ?? ''`);
  const seasons = () => ctx.run(`[...document.querySelectorAll('.seerr-page .seerr-season')].map((s) => s.querySelector('.seerr-season-name').textContent + ' · ' + s.querySelector('.seerr-season-sub').textContent + ' · ' + (s.querySelector('.tag')?.textContent ?? '-'))`);
  const bodies = () => state.log.filter((l) => l.at === 'seerr:request-body').map(({ at, ...b }) => b);

  // ---------- Serie mit Staffeln ----------
  await openPage('tv', 2001);
  // Angabenzeile seit 1.2.47 (Apple Build 112): vorn die Genres, dann die Angaben, getrennt durch Punkte
  const metaOf = () => ctx.run(`[...document.querySelectorAll('.seerr-page .detail-meta > span:not(.sep):not(.genre)')].map((s) => s.textContent.trim()).join(' | ')`);
  check('Serie: Titel, Angabenzeile mit Freigabe (FSK 16), Laufzeit je Folge, Staffeln, Bewertung', (await page('.detail-title')) === 'Wintersignale' && (await metaOf()) === '2025 | FSK 16 | 48 Min. | 3 Staffeln | 8.0', await metaOf());
  check('Stand der Serie als Tag: "Teilweise verfügbar"', (await page('.detail-tags .tag')) === 'Teilweise verfügbar', await page('.detail-tags .tag'));
  check('Staffeln mit Folgen, Jahr und Stand (ohne "Extras")', JSON.stringify(await seasons()) === JSON.stringify(['Staffel 1 · 8 Folgen · 2025 · Verfügbar', 'Staffel 2 · 8 Folgen · 2026 · -', 'Staffel 3 · 8 Folgen · 2026 · -']), JSON.stringify(await seasons()));
  check('Hauptknopf "Weitere Staffeln anfragen" (Staffel 1 ist schon da)', (await page('.seerr-request')).includes('Weitere Staffeln anfragen'));
  check('Besetzung: die Schoepferin vorn mit "Idee", Produktion hinten', await ctx.run(`(() => { const p = [...document.querySelectorAll('.seerr-page .person')].map((x) => x.querySelector('.l1').textContent + ':' + (x.querySelector('.l2')?.textContent ?? '')); return p[0] === 'Ines Berger:Idee' && p.at(-1) === 'Jo Kim:Produktion'; })()`));
  const info = await ctx.run(`Object.fromEntries([...document.querySelectorAll('.seerr-page .info-group dt')].map((d) => [d.textContent, d.nextElementSibling.textContent]))`);
  check('Informationen: Erstausstrahlung, Umfang, Laufzeit je Folge, Status, Sender, Originalsprache', info.Erstausstrahlung === '1. Oktober 2025' && info.Umfang === '3 Staffeln · 24 Folgen' && info['Laufzeit je Folge'] === '48 Min.' && info.Status === 'Wird fortgesetzt' && info.Sender === 'Kanal Eins' && info.Originalsprache === 'Deutsch', JSON.stringify(info));
  await ctx.capture(path.join(out, 'ST-01-serie.png'));
  const gaps = await ctx.run(`['.scroller', '.seerr-seasons', '.info-block'].map((sel) => parseFloat(getComputedStyle(document.querySelector('.seerr-page ' + sel)).paddingBottom))`);
  check('Unter den Staffeln und den Informationen ist so viel Platz wie unter jeder Reihe', gaps[0] > 0 && gaps.every((g) => g === gaps[0]), JSON.stringify(gaps));
  await ctx.run(`document.querySelector('.seerr-page .seerr-seasons').scrollIntoView({ block: 'center', behavior: 'instant' })`);
  await ctx.wait(500);
  await ctx.capture(path.join(out, 'ST-01b-abschnitte.png'));
  await ctx.run(`document.getElementById('view').scrollTo({ top: 0, behavior: 'instant' })`);
  await ctx.wait(300);
  state.log.length = 0;
  await ctx.run(`document.querySelector('.seerr-page .seerr-request').click()`);
  check('"Weitere Staffeln anfragen" oeffnet die Staffelauswahl', await waitFor(`/Staffeln anfragen/.test(document.querySelector('.mdl .mdl-title')?.textContent ?? '')`, 3000));
  const chooser = await ctx.run(`[...document.querySelectorAll('.mdl .season-pick')].map((r) => { const sw = r.querySelector('.switch'); return { n: r.querySelector('.setting-label').textContent, d: r.querySelector('.setting-desc')?.textContent ?? '', sw: sw ? (sw.classList.contains('on') ? 'an' : 'aus') : null, tag: r.querySelector('.tag')?.textContent ?? null, focus: !!r.querySelector('button, input, [tabindex]') }; })`);
  // Apple 117.2: bis 1.2.71 stand Staffel 1 als eingeschalteter, gesperrter Schalter da (sah aus, als wuerde sie mit angefragt)
  check('Auswahl: Staffel 1 da (Angabe ohne Schalter, Folgen, rechts der Tag "Verfügbar"), 2 und 3 vorausgewaehlt',
    JSON.stringify(chooser) === JSON.stringify([{ n: 'Staffel 1', d: '8 Folgen', sw: null, tag: 'Verfügbar', focus: false }, { n: 'Staffel 2', d: '8 Folgen', sw: 'an', tag: null, focus: true }, { n: 'Staffel 3', d: '8 Folgen', sw: 'an', tag: null, focus: true }]), JSON.stringify(chooser));
  check('...der Name der vergebenen Staffel ist nicht blasser als die der offenen', await ctx.run(`(() => { const c = [...document.querySelectorAll('.mdl .season-pick .setting-label')].map((l) => getComputedStyle(l).color); return c[0] === c[1]; })()`));
  check('Die Schalter stehen ganz im Fenster (nichts abgeschnitten), das Fenster blendet ein', await ctx.run(`(() => { const g = document.querySelector('.mdl .settings-group').getBoundingClientRect(); return [...document.querySelectorAll('.mdl .switch')].every((s) => s.getBoundingClientRect().right <= g.right - 8) && getComputedStyle(document.querySelector('.mdl')).animationName === 'mdl-pop'; })()`));
  check('Der Fokus liegt auf der ersten offenen Staffel, nicht auf "Anfragen"', await waitFor(`document.activeElement?.closest('.season-pick')?.querySelector('.setting-label')?.textContent === 'Staffel 2'`, 2000));
  await ctx.wait(500); // das Fenster ist ganz eingeblendet (sonst scheint die Seite durch)
  await ctx.capture(path.join(out, 'ST-02-staffelauswahl.png'));
  await ctx.run(`[...document.querySelectorAll('.mdl .season-pick')].find((r) => r.querySelector('.setting-label').textContent === 'Staffel 3').querySelector('.switch').click()`);
  await ctx.run(`[...document.querySelectorAll('.mdl .season-pick')].find((r) => r.querySelector('.setting-label').textContent === 'Staffel 2').querySelector('.switch').click()`);
  check('Ohne gewaehlte Staffel ist "Anfragen" gesperrt', await ctx.run(`[...document.querySelectorAll('.mdl .mdl-actions .btn')].find((b) => b.textContent === 'Anfragen').disabled === true`));
  await ctx.run(`[...document.querySelectorAll('.mdl .season-pick')].find((r) => r.querySelector('.setting-label').textContent === 'Staffel 2').querySelector('.switch').click()`);
  SEERR.requestDelay = 0;
  await ctx.run(`[...document.querySelectorAll('.mdl .mdl-actions .btn')].find((b) => b.textContent === 'Anfragen').click()`);
  await ctx.run(`document.querySelector('.seerr-page .seerr-request')?.click()`); // ein zweiter Klick waehrend der Anfrage
  await waitFor(`[...document.querySelectorAll('.seerr-page .seerr-season')].some((s) => /Staffel 2/.test(s.textContent) && s.querySelector('.tag')?.textContent === 'Angefragt')`, 6000);
  await ctx.wait(400);
  check('Nur Staffel 2 angefragt, genau eine Anfrage, nie 4K', JSON.stringify(bodies()) === JSON.stringify([{ mediaType: 'tv', mediaId: 2001, is4k: false, seasons: [2] }]), JSON.stringify(bodies()));
  check('Danach steht Staffel 2 als "Angefragt" da; Staffel 3 laesst sich weiter anfragen', JSON.stringify(await seasons()) === JSON.stringify(['Staffel 1 · 8 Folgen · 2025 · Verfügbar', 'Staffel 2 · 8 Folgen · 2026 · Angefragt', 'Staffel 3 · 8 Folgen · 2026 · -']) && (await page('.seerr-request')).includes('Weitere Staffeln anfragen') && !(await ctx.run(`!!document.querySelector('.mdl')`)), JSON.stringify(await seasons()));
  await ctx.capture(path.join(out, 'ST-03-angefragt.png'));

  // ---------- Kontingent und Rechte ----------
  SEERR.quota.tv = { limit: 3, days: 7, used: 1 };
  await openPage('tv', 2001);
  const noteIs = (text, ms = 5000) => waitFor(`document.querySelector('.seerr-page .seerr-page-note')?.textContent === ${JSON.stringify(text)}`, ms);
  check('Kontingent vorher, bei einer Serie in Staffeln: "Noch 2 von 3 Staffeln in 7 Tagen."', await noteIs('Noch 2 von 3 Staffeln in 7 Tagen.'), await page('.seerr-page-note'));
  SEERR.quota.tv = { limit: 3, days: 7, used: 3 };
  await openPage('tv', 2001);
  check('Kontingent erschoepft: Hinweis, der Knopf ist gesperrt', (await waitFor(`/Kontingent ist erschöpft \\(3 in 7 Tagen\\)/.test(document.querySelector('.seerr-page .seerr-page-note')?.textContent ?? '')`, 4000)) && (await ctx.run(`document.querySelector('.seerr-page .seerr-request')?.disabled === true`)), await page('.seerr-page-note'));

  // Die Auswahl kennt das Kontingent: vorgewaehlt ist nur, was noch geht; mehr sperrt "Anfragen", und an Stelle des Fusssatzes steht, wie viele noch gehen
  const sheet = () =>
    ctx.run(`(() => { const m = document.querySelector('.mdl-scrim:not(.closing) .mdl'); if (!m) return null; const foot = [...m.querySelectorAll('.season-chooser .group-foot')].filter((p) => p.textContent && getComputedStyle(p).visibility !== 'hidden'); return { on: [...m.querySelectorAll('.season-pick')].filter((r) => r.querySelector('.switch.on')).map((r) => r.querySelector('.setting-label').textContent), free: !m.querySelector('.mdl-actions .btn:last-child').disabled, foot: foot.map((p) => p.textContent).join(' | '), h: Math.round(m.getBoundingClientRect().height) }; })()`);
  const flip = async (name) => {
    await ctx.run(`[...document.querySelectorAll('.mdl .season-pick')].find((r) => r.querySelector('.setting-label').textContent === ${JSON.stringify(name)}).querySelector('.switch').click()`);
    await ctx.wait(200);
  };
  const press = (label) => ctx.run(`[...document.querySelectorAll('.mdl-scrim:not(.closing) .mdl-actions .btn')].find((b) => b.textContent === ${JSON.stringify(label)}).click()`);
  const sheetOpen = async (ms = 3000) => {
    const ok = await waitFor(`!!document.querySelector('.mdl-scrim:not(.closing) .mdl')`, ms);
    await ctx.wait(500);
    return ok;
  };
  const choose = async () => {
    await ctx.run(`(() => { const b = document.querySelector('.seerr-page .seerr-request'); b.focus(); b.click(); })()`); // die Maus gibt dem Knopf auch den Fokus
    return sheetOpen();
  };
  const FOOT = 'Schon vorhandene oder angefragte Staffeln werden nicht noch einmal angefragt.';
  SEERR.requests.length = 0; // Staffel 2 und 3 sind wieder offen
  SEERR.quota.tv = { limit: 3, days: 7, used: 2 };
  await openPage('tv', 2001);
  await noteIs('Noch 1 von 3 Staffeln in 7 Tagen.');
  await choose();
  const within = await sheet();
  check('Kontingent fuer eine Staffel: nur die erste offene ist vorgewaehlt, "Anfragen" ist frei', JSON.stringify(within?.on) === '["Staffel 2"]' && within.free && within.foot === FOOT, JSON.stringify(within));
  await flip('Staffel 3');
  const over = await sheet();
  check('...mit der zweiten ist "Anfragen" gesperrt und der Satz sagt, warum, ohne dass sich das Fenster ruehrt', over?.on.length === 2 && !over.free && over.foot === 'Dein Kontingent reicht nur noch für eine Staffel.' && over.h === within.h, JSON.stringify(over));
  await ctx.capture(path.join(out, 'ST-02b-kontingent.png'));
  await flip('Staffel 2');
  const swapped = await sheet();
  check('...eine andere statt der ersten geht, der Fusssatz ist wieder da', JSON.stringify(swapped?.on) === '["Staffel 3"]' && swapped.free && swapped.foot === FOOT && swapped.h === within.h, JSON.stringify(swapped));
  state.log.length = 0;
  await press('Anfragen');
  check('...und kommt an; danach ist das Kontingent erschoepft', (await noteIs('Dein Kontingent ist erschöpft (3 in 7 Tagen).')) && JSON.stringify(bodies()) === JSON.stringify([{ mediaType: 'tv', mediaId: 2001, is4k: false, seasons: [3] }]), JSON.stringify([bodies(), await page('.seerr-page-note')]));
  await ctx.wait(400);
  check('...der Knopf ist jetzt gesperrt, und der Fokus steht auf dem naechsten der Reihe, statt verloren zu sein', (await ctx.run(`document.querySelector('.seerr-page .seerr-request')?.disabled === true`)) && (await ctx.run(`document.activeElement?.dataset.action`)) === 'more', await ctx.run(`document.activeElement?.outerHTML.slice(0, 120)`));
  // Seit die Seite es las, hat jemand das Kontingent verbraucht: Seerr lehnt ab, und die Seite liest es neu
  SEERR.requests.length = 0;
  SEERR.quota.tv = { limit: 3, days: 7, used: 1 };
  await openPage('tv', 2001);
  await noteIs('Noch 2 von 3 Staffeln in 7 Tagen.');
  await choose();
  SEERR.quota.tv.used = 2;
  await press('Anfragen');
  check('Seerr lehnt wegen des Kontingents ab: der Satz nennt es', await noteIs('Das Kontingent reicht dafür nicht.'), await page('.seerr-page-note'));
  await ctx.wait(400);
  await choose();
  const reread = await sheet();
  check('...und die naechste Auswahl rechnet mit dem neuen Stand', JSON.stringify(reread?.on) === '["Staffel 2"]', JSON.stringify(reread));
  await press('Abbrechen');
  // Das Kontingent ist beim Klick noch unterwegs: die Auswahl wartet kurz darauf, hoechstens rund eine Sekunde, und geht nur einmal auf
  const hold = (what) => fetch(`${BASE}/__debug/delay?seerr=${what}`, { method: 'POST' });
  await go('#/home', `!!document.querySelector('.home')`);
  await hold('/user/');
  await openPage('tv', 2001);
  await ctx.run(`(() => { const b = document.querySelector('.seerr-page .seerr-request'); b.click(); b.click(); })()`);
  await ctx.wait(300);
  const early = await sheet();
  await hold('0');
  await sheetOpen();
  const late = await sheet();
  check('Kontingent noch unterwegs: die Auswahl kommt erst mit ihm und nur einmal', early === null && JSON.stringify(late?.on) === '["Staffel 2"]' && (await ctx.run(`document.querySelectorAll('.mdl-scrim').length`)) === 1, JSON.stringify([early, late]));
  await press('Abbrechen');
  await go('#/home', `!!document.querySelector('.home')`);
  await hold('/user/');
  await openPage('tv', 2001);
  const waitStart = Date.now();
  await ctx.run(`document.querySelector('.seerr-page .seerr-request').click()`);
  await waitFor(`!!document.querySelector('.mdl')`, 5000);
  const waited = Date.now() - waitStart;
  const unknown = await sheet();
  check('...antwortet Seerr darauf nicht, geht sie nach rund einer Sekunde ohne Sperre auf', waited >= 700 && waited < 2000 && unknown?.on.length === 2 && unknown.free, JSON.stringify([waited, unknown]));
  await ctx.wait(300);
  await press('Abbrechen');
  await hold('0');
  // Erfolg ohne Anfrage (202): Seerr kennt keine Staffel mehr, die sich anfragen laesst. Hat sie eben jemand anderes angefragt, sagt die Seite das
  SEERR.quota.tv = { limit: 0, days: 7, used: 0 };
  await openPage('tv', 2001);
  await choose();
  SEERR.media.set('tv:2001', 5);
  await press('Anfragen');
  check('Seerr legt nichts an: die Seite sagt es', await noteIs('Seerr nennt dazu keine Staffel, die sich anfragen lässt.'), await page('.seerr-page-note'));
  SEERR.media.delete('tv:2001');
  await openPage('tv', 2001);
  await choose();
  SEERR.seasonStates.set('tv:2001', { 1: 5, 2: 2, 3: 2 });
  await press('Anfragen');
  check('...war jemand schneller, heisst es "schon angefragt"', await noteIs('Dieser Titel ist schon angefragt.'), await page('.seerr-page-note'));
  SEERR.seasonStates.set('tv:2001', { 1: 5 });

  SEERR.permissions = 262144; // darf nur Filme anfragen
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await waitFor(`!!document.querySelector('.topbar')`, 6000);
  await openPage('tv', 2001);
  check('Ohne Recht fuer Serien: keine Anfrage, sondern der Grund', (await waitFor(`/darf keine Serien anfragen/.test(document.querySelector('.seerr-page .seerr-page-note')?.textContent ?? '')`, 4000)) && !(await page('.seerr-request')), await page('.seerr-page-note'));
  SEERR.permissions = 32;
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await waitFor(`!!document.querySelector('.topbar')`, 6000);

  // ---------- Weitere Titel und ein Weg zum Oeffnen ----------
  await openPage('movie', 603);
  await waitFor(`document.querySelectorAll('.seerr-page .seerr-related .row').length === 3`, 6000);
  await ctx.run(`document.querySelector('.seerr-page .seerr-related')?.scrollIntoView({ block: 'center' })`);
  await ctx.wait(600);
  await ctx.capture(path.join(out, 'ST-04-weitere-titel.png'));
  await ctx.run(`[...document.querySelectorAll('.seerr-page .seerr-related .req-card')].find((c) => c.querySelector('.l1').textContent === 'Trend Film Zwei').querySelector('.thumb').click()`);
  check('Karte "Trend Film Zwei" (nicht in der Mediathek): die Seite dieses Titels', await waitFor(`location.hash === '#/seerr/movie/7002' && document.querySelector('.seerr-page .detail-title')?.textContent === 'Trend Film Zwei'`, 4000), await ctx.run('location.hash'));
  await ctx.run('history.back()');
  await waitFor(`location.hash === '#/seerr/movie/603' && document.querySelectorAll('.seerr-page .seerr-related .row').length === 3`, 6000);
  const paper = [...items.values()].find((i) => i.Name === 'Paper Moons');
  await ctx.run(`[...document.querySelectorAll('.seerr-page .seerr-related .req-card')].find((c) => c.querySelector('.l1').textContent === 'Mock Arrival').querySelector('.thumb').click()`);
  check('Karte "Mock Arrival" (laut Seerr verfuegbar, in der Mediathek ueber die TMDB-Nummer): die Detailseite der Mediathek', await waitFor(`location.hash === '#/item/${paper.Id}'`, 5000), await ctx.run('location.hash'));
  // Doppelt schnell getippt: nur eine Seite kommt dazu
  await go('#/search?q=mock', `!!document.querySelector('.seerr-group')`);
  await ctx.wait(800);
  const before = await ctx.run('history.length');
  await ctx.run(`(() => { const t = [...document.querySelectorAll('.req-card')].find((c) => c.querySelector('.l1').textContent === 'Mock Thrones').querySelector('.thumb'); t.click(); t.click(); })()`);
  await waitFor(`location.hash === '#/seerr/tv/1399'`, 4000);
  await ctx.wait(500);
  check('Zwei schnelle Klicks oeffnen die Seite einmal', (await ctx.run('history.length')) === before + 1, `${before} -> ${await ctx.run('history.length')}`);

  // ---------- Kopf, Hauptknopf und "…" (seit 1.2.47 wie SeerrDetailSheet der Apple-App, Build 112) ----------
  const moreLabels = async () => {
    await ctx.run(`document.querySelector('.seerr-page .detail-actions [data-action="more"]')?.click()`);
    await waitFor(`!!document.querySelector('.menu')`, 2000);
    await ctx.wait(300);
    const l = await ctx.run(`[...([...document.querySelectorAll('.menu')].at(-1)?.querySelectorAll('.menu-item .lbl') ?? [])].map((x) => x.textContent.trim())`);
    await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
    await ctx.wait(350);
    return l;
  };
  const pickMore = async (label) => {
    await ctx.run(`document.querySelector('.seerr-page .detail-actions [data-action="more"]').click()`);
    await waitFor(`!!document.querySelector('.menu')`, 2000);
    await ctx.wait(300);
    await ctx.run(`[...[...document.querySelectorAll('.menu')].at(-1).querySelectorAll('.menu-item')].find((b) => b.querySelector('.lbl').textContent.trim() === ${JSON.stringify(label)})?.click()`);
  };
  await openPage('movie', 603);
  const look = await ctx.run(`(() => { const slot = document.querySelector('.seerr-page .detail-info > .detail-title-slot'); const hb = document.querySelector('.seerr-page .detail-head').getBoundingClientRect(); const r = slot.getBoundingClientRect(); const row = [...document.querySelector('.seerr-page .detail-actions').children].filter((e) => !e.hidden && e.offsetWidth); return { pending: slot.classList.contains('pending'), mid: Math.round((r.left + r.right) / 2 - (hb.left + hb.right) / 2), row: row.map((e) => e.dataset.action ?? (e.classList.contains('seerr-request') ? 'request' : e.className)) }; })()`);
  check('Neuer Film: Titel mittig im Kopf (nach dem Abgleich mit der Mediathek sichtbar), Hauptknopf "Film anfragen", daneben "…"', !look.pending && Math.abs(look.mid) <= 2 && JSON.stringify(look.row) === JSON.stringify(['request', 'more']), JSON.stringify(look));
  const m603 = await moreLabels();
  check('"…" bei einem neuen Film: "Merken", kein "Zum Film" (nicht in der Mediathek)', m603.includes('Merken') && !m603.includes('Zum Film'), JSON.stringify(m603));
  SEERR.watchlist = [];
  await pickMore('Merken');
  check('"Merken": Seerr bekommt den Titel auf die Merkliste, ein Hinweis bestaetigt es', (await waitFor(`[...document.querySelectorAll('.notice-cap.in')].some((t) => /Auf die Merkliste gesetzt/.test(t.innerText))`, 4000)) && SEERR.watchlist.some((w) => w.tmdbId === 603 && w.mediaType === 'movie'), JSON.stringify(SEERR.watchlist));
  check('...beim naechsten Oeffnen heisst der Eintrag "Gemerkt"', (await moreLabels()).includes('Gemerkt'));
  await pickMore('Gemerkt');
  check('"Gemerkt" nimmt ihn wieder von der Merkliste', (await waitFor(`[...document.querySelectorAll('.notice-cap.in')].some((t) => /Von der Merkliste genommen/.test(t.innerText))`, 4000)) && !SEERR.watchlist.some((w) => w.tmdbId === 603), JSON.stringify(SEERR.watchlist));
  await ctx.capture(path.join(out, 'ST-05-kopf-neu.png'));
  SEERR.expired = true;
  await pickMore('Merken');
  const outdated = await waitFor(`/Seerr-Anmeldung abgelaufen/.test(document.querySelector('.notice-cap.in .notice-cap-text')?.textContent ?? '')`, 4000);
  const way = await ctx.run(`[...document.querySelectorAll('.notice-cap.in button')].at(-1)?.textContent ?? ''`);
  check('"Merken" bei abgelaufener Seerr-Anmeldung: derselbe Hinweis wie ueberall, mit "Erneut anmelden"', outdated && way === 'Erneut anmelden' && !SEERR.watchlist.length, JSON.stringify([way, await ctx.run(`document.querySelector('.notice-cap.in')?.textContent`)]));
  await ctx.capture(path.join(out, 'ST-06-merken-abgelaufen.png'));
  await ctx.run(`[...document.querySelectorAll('.notice-cap.in button')].at(-1)?.click()`);
  check('...der Knopf fuehrt in die Seerr-Einstellungen', await waitFor(`location.hash === '#/settings/seerr'`, 3000), await ctx.run('location.hash'));
  SEERR.expired = false;
  await ctx.run(`import('./js/connection.js').then((m) => m.runSeerrCheck())`); // wie nach dem erneuten Anmelden
  await openPage('movie', 603);
  check('...danach steht dort wieder "Merken"', (await moreLabels()).includes('Merken'));

  // ---------- "In Seerr oeffnen" ----------
  const opened = [];
  const realOpen = shell.openExternal;
  shell.openExternal = async (url) => {
    opened.push(url);
  };
  const entryOf = (label) =>
    ctx.run(`(() => { const all = [...([...document.querySelectorAll('.menu.open')].at(-1)?.querySelectorAll('.menu-item') ?? [])]; const i = all.findIndex((b) => b.querySelector('.lbl')?.textContent.trim() === ${JSON.stringify(label)}); return { n: all.length, last: i === all.length - 1, svg: !!all[i]?.querySelector('svg'), before: all[i - 1]?.querySelector('.lbl')?.textContent.trim() ?? '' }; })()`);
  const openMore = async () => {
    await ctx.run(`document.querySelector('.seerr-page .detail-actions [data-action="more"]').click()`);
    await waitFor(`!!document.querySelector('.menu.open')`, 2000);
    await ctx.wait(350);
  };
  await openMore();
  const e603 = await entryOf('In Seerr öffnen');
  check('Film ohne Trailer: "In Seerr öffnen" steht nach "Merken", mit Symbol', e603.last && e603.svg && e603.before === 'Merken', JSON.stringify(e603));
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await ctx.wait(350);
  await pickMore('In Seerr öffnen');
  await ctx.wait(300);
  check('Ein Klick oeffnet die Seite des Films bei Seerr, einmal, und das Menue geht zu', JSON.stringify(opened) === JSON.stringify([`${BASE}/movie/603`]) && (await ctx.run(`!document.querySelector('.menu.open') && !/Browser/.test(document.querySelector('.notice-cap.in')?.textContent ?? '')`)), JSON.stringify(opened));
  opened.length = 0;
  await openPage('movie', 7001);
  await openMore();
  const e7001 = await entryOf('In Seerr öffnen');
  check('Film mit Trailer: Merken, Trailer, In Seerr öffnen', e7001.last && e7001.before === 'Trailer', JSON.stringify(e7001));
  await ctx.capture(path.join(out, 'ST-08-in-seerr-oeffnen.png'));
  await ctx.run(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await ctx.wait(350);
  await openPage('tv', 2001);
  await pickMore('In Seerr öffnen');
  await ctx.wait(300);
  check('Serie: die Seite unter /tv/', JSON.stringify(opened) === JSON.stringify([`${BASE}/tv/2001`]), JSON.stringify(opened));
  opened.length = 0;
  // Der Browser laesst sich nicht oeffnen: ein Hinweis statt stiller Untaetigkeit
  shell.openExternal = async () => {
    throw new Error('Kein Browser gefunden');
  };
  await pickMore('In Seerr öffnen');
  check('Laesst sich kein Browser oeffnen, sagt es ein Hinweis', await waitFor(`[...document.querySelectorAll('.notice-cap.in')].some((t) => /Kein Browser gefunden/.test(t.innerText))`, 3000));
  shell.openExternal = async (url) => {
    opened.push(url);
  };

  // Schon waehrend Seerr noch antwortet da: "…" steht vom ersten Bild an in der Reihe, immer mit demselben Abstand zum Knopf davor. Bei gleicher Beschriftung
  // bleibt es an seiner Stelle (hoechstens 2 px beim Einblenden der Seite); wird aus "Serie anfragen" "Weitere Staffeln anfragen", rueckt die mittige Reihe
  const watchMore = () =>
    ctx.run(`(() => { cancelAnimationFrame(window.__moreRaf); const log = []; window.__moreLog = log; const t0 = performance.now(); const tick = () => { const all = [...document.querySelectorAll('.seerr-page .detail-actions button')]; const i = all.findIndex((b) => b.dataset.action === 'more'); const r = all[i]?.getBoundingClientRect(); const x = r?.width ? Math.round(r.left) : null; const gap = x !== null && i > 0 ? Math.round(r.left - all[i - 1].getBoundingClientRect().right) : null; const last = log.at(-1); if (!last || last.x !== x || last.gap !== gap) log.push({ x, gap, t: Math.round(performance.now() - t0) }); window.__moreRaf = requestAnimationFrame(tick); }; tick(); })()`);
  const openKnown = async (known) => {
    await go('#/home', `!!document.querySelector('.home')`);
    await watchMore();
    await ctx.run(`import('./js/seerr-open.js').then((m) => m.openSeerrTitle({ mediaType: ${JSON.stringify(known.mediaType)}, tmdbId: ${known.id}, known: ${JSON.stringify(known)}, checkLibrary: false }))`);
    await waitFor(`location.hash === '#/seerr/${known.mediaType}/${known.id}' && !!document.querySelector('.seerr-page')`, 4000);
  };
  SEERR.detailsDelay = 1600;
  await openKnown({ id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', status: 1, posterPath: '/mockposter0001.jpg' });
  await ctx.wait(700);
  await pickMore('In Seerr öffnen');
  await ctx.wait(200);
  check('Seerr hat noch nicht geantwortet: der Eintrag ist schon da und fuehrt richtig', (await ctx.run(`!document.querySelector('.seerr-page .info-block')`)) && JSON.stringify(opened) === JSON.stringify([`${BASE}/movie/603`]), JSON.stringify(opened));
  await waitFor(loaded, 6000);
  await ctx.wait(500);
  const spots = { film: await ctx.run('window.__moreLog') };
  SEERR.detailsDelay = 700;
  await openKnown({ id: 2001, mediaType: 'tv', title: 'Wintersignale', status: 4, posterPath: '/mockposter0007.jpg' });
  await waitFor(loaded, 6000);
  await ctx.wait(700);
  spots.serie = await ctx.run('window.__moreLog');
  await openKnown({ id: 4242, mediaType: 'movie', title: 'Mock Arrival', status: 5, posterPath: '/mockposter0003.jpg' });
  await waitFor(`!!document.querySelector('.seerr-page [data-action="library"]')`, 6000);
  await ctx.wait(700);
  spots.mediathek = await ctx.run('window.__moreLog');
  await ctx.run('cancelAnimationFrame(window.__moreRaf)');
  SEERR.detailsDelay = 0;
  // Auf der Seite davor gibt es "…" nicht (x = null)
  const shownFrom = (l) => l.slice(l.findIndex((s) => s.x !== null));
  check('"…" ist vom ersten Bild der Seite an da und verschwindet nicht, immer gleich weit vom Knopf davor (neuer Film, Serie, Titel der Mediathek)', Object.values(spots).every((l) => l.some((s) => s.x !== null) && shownFrom(l).every((s) => s.x !== null && Math.abs(s.gap - shownFrom(l)[0].gap) <= 1)), JSON.stringify(spots));
  const xs = shownFrom(spots.film).map((s) => s.x);
  check('...und wandert nicht, wenn die Antwort von Seerr kommt (neuer Film)', Math.max(...xs) - Math.min(...xs) <= 2, JSON.stringify(spots.film));
  shell.openExternal = realOpen;

  // ---------- Titel der Mediathek (Apple 121.6): Hauptknopf "Zur Serie" / "Zum Film", daneben "Weitere Staffeln"; kein "Abspielen" mehr hier ----------
  const starfall = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'Starfall Station');
  const rowNow = `[...(document.querySelector('.seerr-page .detail-actions')?.children ?? [])].filter((e) => !e.hidden && (e.offsetWidth || e.classList.contains('seerr-row-placeholder'))).map((e) => e.classList.contains('seerr-row-placeholder') ? 'placeholder' : e.dataset.action ?? (e.classList.contains('seerr-request') ? 'request' : e.className))`;
  // Jede Aenderung der Knopfreihe mit ihrer Zeit seit dem Oeffnen (MutationObserver: auch, was nur einen Augenblick dastand)
  const watchRow = () => ctx.run(`(() => { window.__rowLog?.stop(); const log = []; const t0 = performance.now(); const note = () => { const r = ${rowNow}.join(','); if (log.at(-1)?.r !== r) log.push({ r, t: Math.round(performance.now() - t0) }); }; const mo = new MutationObserver(note); mo.observe(document.body, { childList: true, subtree: true }); window.__rowLog = { log, stop: () => mo.disconnect() }; })()`);
  const rowLog = () => ctx.run(`window.__rowLog.log`);
  // Wie aus der Liste der Anfragen, deren Stand noch nicht nachgesehen war (requests.js): die Seite von "Mock Thrones" (Starfall Station in der Mediathek,
  // TMDB 1399) geht gleich mit dem auf, was die Karte wusste; Karten vorhandener Titel oeffnen sonst direkt die Detailseite der Mediathek (seerr-open.js)
  const openThrones = async () => {
    await go('#/home', `!!document.querySelector('.home')`);
    await watchRow();
    await ctx.run(`import('./js/seerr-open.js').then((m) => m.openSeerrTitle({ mediaType: 'tv', tmdbId: 1399, known: { id: 1399, mediaType: 'tv', title: 'Mock Thrones', status: 4, posterPath: '/mockposter0002.jpg' }, checkLibrary: false }))`);
    await waitFor(`location.hash === '#/seerr/tv/1399'`, 4000);
  };
  const thronesDetails = SEERR.details['tv:1399'];
  const withSeasons = { ...thronesDetails, seasons: [1, 2, 3].map((n) => ({ seasonNumber: n, name: `Staffel ${n}`, episodeCount: 6, airDate: `${2010 + n}-04-01` })) };

  SEERR.statuses.set('tv:1399', 5); // bei Seerr ganz verfuegbar: nur "Zur Serie"
  await openPage('tv', 1399);
  await waitFor(`${rowNow}.includes('library')`, 6000);
  const lib = await ctx.run(`(() => { const b = document.querySelector('.seerr-page [data-action="library"]'); return { text: b?.textContent.trim(), row: ${rowNow}, play: !!document.querySelector('.seerr-page [data-action="play"]'), tags: [...document.querySelectorAll('.seerr-page .detail-tags .tag')].map((t) => t.textContent), glass: b?.classList.contains('detail-play') }; })()`);
  check('Ganz verfuegbare Serie der Mediathek: Hauptknopf "Zur Serie" (Glas wie "Abspielen"), kein "Abspielen", kein Tag "Verfügbar", kein "Weitere Staffeln"', lib.text === 'Zur Serie' && lib.glass && !lib.play && !lib.tags.includes('Verfügbar') && JSON.stringify(lib.row) === JSON.stringify(['library', 'more']), JSON.stringify(lib));
  const m1399 = await moreLabels();
  check('"…" bei einem Titel der Mediathek: kein "Zur Serie" mehr (steht als Knopf da)', !m1399.includes('Zur Serie'), JSON.stringify(m1399));
  await ctx.capture(path.join(out, 'ST-06-kopf-mediathek.png'));

  // Teilweise verfuegbar, Staffeln 2 und 3 offen; Seerr antwortet nach 0,4 s: die Reihe erscheint zusammen, "Zur Serie" steht nie allein da
  SEERR.statuses.set('tv:1399', 4);
  SEERR.details['tv:1399'] = withSeasons;
  SEERR.seasonStates.set('tv:1399', { 1: 5 });
  SEERR.detailsDelay = 400;
  await openThrones();
  await waitFor(`${rowNow}.includes('more-seasons')`, 6000);
  await ctx.wait(300);
  const log1 = await rowLog();
  const alone1 = log1.filter((x) => x.r.split(',').includes('library') && !x.r.split(',').includes('more-seasons'));
  const first1 = log1.find((x) => x.r.includes('library'));
  check('Seerr antwortet in 0,4 s: "Zur Serie" und "Weitere Staffeln" erscheinen zusammen, bis dahin haelt der Platzhalter die Reihe', alone1.length === 0 && log1.some((x) => x.r.startsWith('placeholder')) && first1?.r.startsWith('library,more-seasons'), JSON.stringify(log1));
  const two = await ctx.run(`(() => { const [a, b] = ['library', 'more-seasons'].map((k) => document.querySelector('.seerr-page [data-action="' + k + '"]').getBoundingClientRect()); const m = document.querySelector('.seerr-page [data-action="more-seasons"]'); return { sameRow: Math.abs(a.top - b.top) < 1 && Math.abs(a.height - b.height) < 1, order: a.right <= b.left, text: m.textContent.trim(), hint: m.title, plus: !!m.querySelector('svg') }; })()`);
  check('...nebeneinander in einer Reihe, gleich hoch, "Zur Serie" vorn; "Weitere Staffeln" mit Plus und Hinweis', two.sameRow && two.order && two.text === 'Weitere Staffeln' && two.plus && two.hint === 'Öffnet die Auswahl der Staffeln.', JSON.stringify(two));
  const tagPartial = await page('.detail-tags .tag');
  check('...der Stand "Teilweise verfügbar" bleibt als Tag', tagPartial === 'Teilweise verfügbar', tagPartial);
  const mPartial = await moreLabels();
  check('"…": "Weitere Staffeln anfragen" bleibt im Menue, kein "Zur Serie"', mPartial.includes('Weitere Staffeln anfragen') && !mPartial.includes('Zur Serie'), JSON.stringify(mPartial));
  await ctx.capture(path.join(out, 'ST-07-zur-serie-weitere-staffeln.png'));

  // Seerr antwortet erst nach 2,5 s: nach hoechstens 1 s steht "Zur Serie" allein (nur Jellyfin), "Weitere Staffeln" kommt mit der Antwort dazu
  SEERR.detailsDelay = 2500;
  await openThrones();
  await waitFor(`${rowNow}.includes('more-seasons')`, 8000);
  await ctx.wait(200);
  const log2 = await rowLog();
  const alone2 = log2.find((x) => x.r.split(',').includes('library') && !x.r.split(',').includes('more-seasons'));
  const both2 = log2.find((x) => x.r.split(',').includes('more-seasons'));
  check('Seerr antwortet erst nach 2,5 s: nach etwa 1 s "Zur Serie" allein, "Weitere Staffeln" kommt mit der Antwort dazu', !!alone2 && alone2.t >= 850 && alone2.t < 2000 && !!both2 && both2.t >= 2300, JSON.stringify(log2));
  SEERR.detailsDelay = 0;
  await ctx.run(`window.__rowLog?.stop()`);

  // "Weitere Staffeln": dieselbe Staffelauswahl; nach der Anfrage beider offenen Staffeln geht der Knopf, "Zur Serie" bleibt
  await ctx.run(`document.querySelector('.seerr-page [data-action="more-seasons"]').click()`);
  check('"Weitere Staffeln" oeffnet die Staffelauswahl', await waitFor(`/Staffeln anfragen/.test(document.querySelector('.mdl .mdl-title')?.textContent ?? '')`, 3000));
  state.log.length = 0;
  await ctx.run(`[...document.querySelectorAll('.mdl .mdl-actions .btn')].find((b) => b.textContent === 'Anfragen').click()`);
  const gone = await waitFor(`!document.querySelector('.seerr-page [data-action="more-seasons"]') && !!document.querySelector('.seerr-page [data-action="library"]') && !document.querySelector('.mdl')`, 6000);
  check('Nach der Anfrage (Staffel 2 und 3) geht "Weitere Staffeln", "Zur Serie" bleibt', gone && JSON.stringify(bodies()) === JSON.stringify([{ mediaType: 'tv', mediaId: 1399, is4k: false, seasons: [2, 3] }]), JSON.stringify({ row: await ctx.run(rowNow), bodies: bodies() }));
  SEERR.requests.length = 0;

  // "Zur Serie" oeffnet die Detailseite der Serie in der Mediathek
  await ctx.run(`document.querySelector('.seerr-page [data-action="library"]').click()`);
  check('"Zur Serie" oeffnet die Detailseite der Mediathek', await waitFor(`location.hash === '#/item/${starfall.Id}'`, 5000), await ctx.run('location.hash'));
  await ctx.run(`window.__rowLog?.stop()`);
  SEERR.statuses.delete('tv:1399');
  SEERR.details['tv:1399'] = thronesDetails;
  SEERR.seasonStates.delete('tv:1399');

  // Film der Mediathek: "Zum Film"
  await openPage('movie', 4242);
  await waitFor(`${rowNow}.includes('library')`, 6000);
  const film = await ctx.run(`(() => ({ text: document.querySelector('.seerr-page [data-action="library"]')?.textContent.trim(), row: ${rowNow}, tags: [...document.querySelectorAll('.seerr-page .detail-tags .tag')].map((t) => t.textContent) }))()`);
  check('Film der Mediathek: Hauptknopf "Zum Film", ohne Tag "Verfügbar"', film.text === 'Zum Film' && film.row[0] === 'library' && !film.row.includes('more-seasons') && !film.tags.includes('Verfügbar'), JSON.stringify(film));
  await ctx.run(`document.querySelector('.seerr-page [data-action="library"]').click()`);
  check('"Zum Film" oeffnet die Detailseite der Mediathek', await waitFor(`/^#\\/item\\//.test(location.hash) && !!document.querySelector('.detail')`, 5000), await ctx.run('location.hash'));

  // ---------- Was erst spaeter feststeht ----------
  // Seerr wird erst verbunden, waehrend die Seite ihre Einzelheiten noch laedt: auch das Kontingent kommt nach
  const recheck = () => ctx.run(`import('./js/connection.js').then((m) => m.runSeerrCheck({ quiet: true })).then((s) => s?.state)`);
  const noteNow = () => page('.seerr-page-note');
  SEERR.quota.movie = { limit: 5, days: 7, used: 1 };
  await go('#/home', `!!document.querySelector('.home')`);
  SEERR.mode = 'down';
  const states = [await recheck()];
  SEERR.mode = 'ok';
  SEERR.detailsDelay = 1500;
  await ctx.run(`location.hash = '#/seerr/movie/603'`);
  await ctx.wait(300);
  states.push(await recheck());
  await waitFor(loaded, 6000);
  check('Seerr verbunden, waehrend die Seite noch laedt: das Kontingent steht trotzdem da', states.join() === 'unreachable,connected' && (await waitFor(`document.querySelector('.seerr-page .seerr-page-note')?.textContent === 'Noch 4 von 5 Anfragen in 7 Tagen.'`, 3000)), JSON.stringify({ states, note: await noteNow() }));
  SEERR.detailsDelay = 0;
  SEERR.quota.movie = { limit: 0, days: 7, used: 0 };
  // Jemand war schneller: Seerr lehnt die Anfrage ab. Der Grund geht, sobald die Seite den Stand neu geholt hat
  await openPage('movie', 603);
  SEERR.media.set('movie:603', 2);
  await ctx.run(`document.querySelector('.seerr-page .seerr-request').click()`);
  const refused = await waitFor(`document.querySelector('.seerr-page .seerr-page-note')?.textContent === 'Dieser Titel ist schon angefragt.'`, 6000);
  await ctx.wait(400);
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`);
  check('Der Grund einer abgelehnten Anfrage geht mit dem naechsten Stand von Seerr', refused && (await waitFor(`document.querySelector('.seerr-page .seerr-page-note')?.hidden === true`, 4000)), JSON.stringify({ refused, note: await noteNow(), tag: await page('.detail-tags .tag') }));
  SEERR.media.delete('movie:603');

  // ---------- Rueckkehr: neue Angaben kamen erst, als die Seite nicht mehr im Bild war ----------
  const { genres } = SEERR.details['movie:603'];
  SEERR.details['movie:603'].genres = ['Science Fiction und Fantasy', 'Dokumentation und Zeitgeschichte', 'Familienunterhaltung'].map((name, i) => ({ id: 90 + i, name }));
  ctx.win.setContentSize(920, 860); // schmal: nur zwei der drei Genres passen
  await openPage('movie', 603);
  const metaFit = () => ctx.run(`(() => { const m = document.querySelector('.seerr-page .detail-meta'); return { genres: m.querySelectorAll('.genre').length, oneLine: m.scrollWidth <= m.clientWidth + 1 }; })()`);
  const fits = [await metaFit()];
  SEERR.detailsDelay = 800;
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`);
  await go('#/home', `!!document.querySelector('.home')`);
  await ctx.wait(1200);
  await ctx.run('history.back()');
  await waitFor(loaded, 6000);
  await ctx.wait(300);
  fits.push(await metaFit());
  check('Zurueck auf der Seite: die Angabenzeile ist eingepasst wie vorher', fits[0].genres === 2 && fits[0].oneLine && JSON.stringify(fits[1]) === JSON.stringify(fits[0]), JSON.stringify(fits));
  SEERR.detailsDelay = 0;
  SEERR.details['movie:603'].genres = genres;

  const scriptErrors = consoleErrors.filter((m) => !/Failed to load resource|ERR_/.test(m));
  check('Keine Skriptfehler in der Konsole der Oberflaeche', scriptErrors.length === 0, scriptErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
