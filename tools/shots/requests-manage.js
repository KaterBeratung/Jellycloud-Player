// Anfragen verwalten wie die Apple-App Build 94/95, mit dem Mock-Server auf eigenem Port:
//  - Menue einer Anfrage: Einzelheiten als Kopf (wer, wann, wer entschieden hat), dann die Aktionen
//  - "Staffeln ändern": Auswahl mit den Staffeln der Anfrage, Speichern erst nach einer Aenderung, Seerr bekommt die neuen Staffeln
//  - "Anfrage ändern": Zielserver, Profil, Ordner, "Anfragen als"; Seerr bekommt den ganzen Stand
//  - "Als verfügbar markieren": nach einer Rueckfrage, danach "Verfügbar"
//  - "Genehmigen": Seerr bekommt die Entscheidung, das Plakat zeigt den neuen Stand
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/requests-manage.js
const path = require('node:path');
const { server, SEERR } = require('../mock-server');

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
  const PORT = 8962;
  const BASE = `http://127.0.0.1:${PORT}`;
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(PORT, '127.0.0.1', resolve);
  });
  const debug = (q) => fetch(`${BASE}/__debug/${q}`, { method: 'POST' }).then((r) => r.json());
  const waitFor = async (js, ms = 9000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js).catch(() => false)) return true;
      await ctx.wait(80);
    }
    return false;
  };
  ctx.win.setContentSize(1280, 860);
  SEERR.permissions = 16 | 32 | 8; // verwalten, anfragen, Benutzer verwalten
  await debug('requests?count=2&open=2&by=3&type=tv'); // zwei wartende Serienanfragen von "ben" (Staffel 1)
  await debug('requests?count=1&open=0&by=3&status=2'); // eine genehmigte Filmanfrage
  await ctx.run(`window.jc.login({url:'${BASE}', username:'demo', password:'demo'}).then(() => window.jc.seerrConnect({ url: '${BASE}', username: 'demo', password: 'demo' })).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await waitFor(`!!document.querySelector('.topbar')`);
  await ctx.wait(1500);
  await ctx.run(`location.hash = '#/requests'`);
  await waitFor(`!!document.querySelector('.requests .lib-switch-btn')`, 9000);
  await ctx.run(`document.querySelector('.requests .lib-switch-btn').click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 3000);
  await ctx.run(`[...document.querySelectorAll('.menu .menu-item')].find((b) => b.textContent.includes('Verwalten'))?.click()`);
  await waitFor(`document.querySelectorAll('.requests .rq-item').length >= 2 && ![...document.querySelectorAll('.requests .rq-item .l1')].some((x) => x.classList.contains('sk'))`, 9000);
  await ctx.wait(500);

  const cardSel = (title) => `[...document.querySelectorAll('.requests .rq-item')].find((c) => c.querySelector('.l1').textContent === ${JSON.stringify(title)})`;
  const openMenuOf = async (title) => {
    await ctx.run(`(${cardSel(title)}).querySelector('.rq-more').click()`);
    await waitFor(`!!document.querySelector('.menu.open')`, 3000);
    return ctx.run(`({ heads: [...document.querySelectorAll('.menu.open .menu-head')].map((x) => x.textContent), items: [...document.querySelectorAll('.menu.open .menu-item')].map((b) => b.querySelector('.lbl')?.textContent ?? b.textContent) })`);
  };
  const pick = (label) => ctx.run(`[...document.querySelectorAll('.menu.open .menu-item')].find((b) => (b.querySelector('.lbl')?.textContent ?? b.textContent) === ${JSON.stringify(label)})?.click()`);

  // ---------- Menue mit Einzelheiten ----------
  const m1 = await openMenuOf('Anfrage 90001');
  check('Kopf des Menues: "Angefragt von ben am ..."', m1.heads.length === 1 && /^Angefragt von ben am \d+\. November 2026$/.test(m1.heads[0]), JSON.stringify(m1.heads));
  check('Ausstehende Serie (Verwalter): Genehmigen, Ablehnen, Staffeln ändern, Anfrage ändern, Entfernen', JSON.stringify(m1.items) === JSON.stringify(['Genehmigen', 'Ablehnen', 'Staffeln ändern', 'Anfrage ändern', 'Anfrage entfernen']), JSON.stringify(m1.items));
  await ctx.wait(350);
  await ctx.capture(path.join(out, 'RM-menu.png'));

  // ---------- Staffeln aendern ----------
  await pick('Staffeln ändern');
  await waitFor(`!!document.querySelector('.mdl-scrim .season-chooser')`, 6000);
  const s0 = await ctx.run(`({ title: document.querySelector('.mdl-scrim .mdl-title').textContent, save: document.querySelector('.mdl-scrim .mdl-actions button:last-child').textContent, disabled: document.querySelector('.mdl-scrim .mdl-actions button:last-child').disabled, on: [...document.querySelectorAll('.mdl-scrim .season-pick')].map((r) => r.querySelector('.switch').getAttribute('aria-checked') ?? String(r.querySelector('.switch').classList.contains('on'))) })`);
  check('Auswahl "Staffeln ändern": Staffel 1 der Anfrage vorgewaehlt, Speichern erst nach einer Aenderung', s0.title === 'Staffeln ändern' && s0.save === 'Speichern' && s0.disabled === true, JSON.stringify(s0));
  await ctx.wait(600);
  await ctx.capture(path.join(out, 'RM-seasons.png'));
  await ctx.run(`document.querySelectorAll('.mdl-scrim .season-pick .switch')[1].click()`);
  await ctx.wait(150);
  check('Staffel 2 dazu: Speichern frei', !(await ctx.run(`document.querySelector('.mdl-scrim .mdl-actions button:last-child').disabled`)));
  await ctx.run(`document.querySelector('.mdl-scrim .mdl-actions button:last-child').click()`);
  await waitFor(`!!document.querySelector('.notice-cap.in')`, 6000);
  await ctx.wait(400);
  check('Seerr bekommt die neuen Staffeln', JSON.stringify(SEERR.lastRequestEdit) === JSON.stringify({ id: 1, body: { mediaType: 'tv', seasons: [1, 2] } }), JSON.stringify(SEERR.lastRequestEdit));
  await waitFor(`/Staffeln 1–2|Staffeln 1, 2/.test((${cardSel('Anfrage 90001')})?.querySelector('.l2').textContent ?? '')`, 6000);
  check('Plakat zeigt danach beide Staffeln', await ctx.run(`/Staffeln 1–2|Staffeln 1, 2/.test((${cardSel('Anfrage 90001')}).querySelector('.l2').textContent)`));

  // Seerr lehnt die dritte Staffel wegen des Kontingents ab: das ist kein fehlendes Recht
  const says = (text, ms = 5000) => waitFor(`[...document.querySelectorAll('.notice-cap.in')].some((n) => n.innerText.includes(${JSON.stringify(text)}))`, ms);
  SEERR.quota.tv = { limit: 2, days: 7, used: 2 };
  await openMenuOf('Anfrage 90001');
  await pick('Staffeln ändern');
  await waitFor(`!!document.querySelector('.mdl-scrim .season-chooser')`, 6000);
  await ctx.run(`document.querySelectorAll('.mdl-scrim .season-pick .switch')[2].click()`);
  await ctx.wait(150);
  check('Beim Aendern sperrt das Kontingent nicht vorab', !(await ctx.run(`document.querySelector('.mdl-scrim .mdl-actions button:last-child').disabled`)));
  await ctx.run(`document.querySelector('.mdl-scrim .mdl-actions button:last-child').click()`);
  check('...lehnt Seerr deswegen ab, nennt der Hinweis das Kontingent', await says('Das Kontingent reicht dafür nicht.'), await ctx.run(`[...document.querySelectorAll('.notice-cap.in')].map((n) => n.innerText).join(' | ')`));
  SEERR.quota.tv = { limit: 0, days: 7, used: 0 };

  // ---------- Anfrage aendern: Profile, Ordner oder Benutzer lassen sich nicht laden ----------
  Object.assign(SEERR.requests[1], { serverId: 0, profileId: 6, rootFolder: '/serien-alt' });
  await debug('requests?count=1&open=1&by=3'); // ein wartender Film ohne eigenes Ziel
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`);
  await waitFor(`!!(${cardSel('Anfrage 90004')})`, 6000);
  const sheet = () =>
    ctx.run(`(() => { const m = document.querySelector('.mdl-scrim:not(.closing) .request-editor'); if (!m) return null; const foot = [...m.querySelectorAll('.group-foot')].filter((p) => p.textContent && getComputedStyle(p).visibility !== 'hidden'); return { rows: [...m.querySelectorAll('.setting')].map((r) => { const b = r.querySelector('.select'); return r.querySelector('.setting-label').textContent + ': ' + b.textContent + (b.disabled ? ' (gesperrt)' : ''); }), foot: foot.map((p) => p.firstChild.textContent).join(' | '), retry: foot.some((p) => p.querySelector('button.link-btn')?.textContent === 'Erneut versuchen'), inside: !!document.activeElement.closest('.request-editor') }; })()`);
  const openEditor = async (title) => {
    await waitFor(`!document.querySelector('.mdl-scrim') && !document.querySelector('.menu')`, 3000);
    await openMenuOf(title);
    await pick('Anfrage ändern');
    await waitFor(`!!document.querySelector('.mdl-scrim:not(.closing) .request-editor')`, 6000);
    await waitFor(`![...document.querySelectorAll('.request-editor .select')].some((b) => b.textContent === '…')`, 5000);
    await ctx.wait(400);
  };
  const retry = async () => {
    await ctx.run(`(() => { const b = document.querySelector('.request-editor button.link-btn'); b?.focus(); b?.click(); })()`);
    await ctx.wait(700);
  };
  const cancel = async () => {
    await ctx.run(`document.querySelector('.mdl-scrim:not(.closing) .mdl-actions button')?.click()`);
    await ctx.wait(400);
  };
  const NOTE = 'Zur Wahl steht, was Seerr anbietet. Tags und Sprachprofil bleiben, wie sie sind.';
  const FAILED = 'Seerr: [Sonarr] Failed to retrieve profiles: connect ECONNREFUSED 127.0.0.1:8989';
  SEERR.serviceError = SEERR.usersError = true;
  await openEditor('Anfrage 90002');
  const down = await sheet();
  check('Sonarr und die Benutzer antworten nicht: das Blatt zeigt, was feststeht (Ordner, Name, beim Profil "–"), nicht "Standard"', JSON.stringify(down?.rows) === JSON.stringify(['Zielserver: Sonarr (Standard)', 'Qualitätsprofil: – (gesperrt)', 'Stammordner: /serien-alt (gesperrt)', 'Anfragen als: ben (gesperrt)']), JSON.stringify(down?.rows));
  check('...an Stelle des Fusssatzes der Grund mit "Erneut versuchen"', down?.foot === FAILED && down.retry, JSON.stringify(down));
  await ctx.capture(path.join(out, 'RM-edit-ausfall.png'));
  await retry();
  const still = await sheet();
  check('...scheitert auch der neue Versuch, bleibt der Grund stehen und der Fokus im Blatt', still?.foot === FAILED && still.retry && still.inside, JSON.stringify(still));
  SEERR.serviceError = false;
  await retry();
  const half = await sheet();
  check('...Sonarr antwortet wieder: Profil und Ordner lassen sich waehlen, es fehlen noch die Benutzer', half?.rows[1] === 'Qualitätsprofil: Ultra-HD' && half.rows[2] === 'Stammordner: /serien-alt' && half.rows[3] === 'Anfragen als: ben (gesperrt)' && half.foot === 'Seerr: Mock: Benutzer nicht verfuegbar' && half.retry, JSON.stringify(half));
  SEERR.usersError = false;
  await retry();
  const whole = await sheet();
  check('...auch die Benutzer: alles waehlbar, der Fusssatz ist wieder da, der Fokus bleibt im Blatt', whole?.rows[3] === 'Anfragen als: ben' && whole.foot === NOTE && !whole.retry && whole.inside, JSON.stringify(whole));
  await cancel();
  SEERR.serviceError = true;
  await openEditor('Anfrage 90004');
  const plain = await sheet();
  check('Eine Anfrage ohne eigenes Ziel heisst auch dann "Standard"', plain?.rows[1] === 'Qualitätsprofil: Standard (gesperrt)' && plain.rows[2] === 'Stammordner: Standard (gesperrt)' && plain.retry, JSON.stringify(plain));
  SEERR.serviceError = false;
  await ctx.run(`document.querySelectorAll('.request-editor .select')[0].click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 3000);
  await pick('Radarr Kinder');
  await ctx.wait(700);
  const moved = await sheet();
  check('Der Zielserver bleibt waehlbar; ein anderer raeumt den Satz weg und bringt sein Profil und seinen Ordner mit', moved?.rows[1] === 'Qualitätsprofil: Ultra-HD' && moved.rows[2] === 'Stammordner: /kinder' && moved.foot === NOTE, JSON.stringify(moved));
  await cancel();
  // Seerr nennt auch die Server nicht: das ist keine leere Liste, und "Erneut versuchen" holt sie samt Profil und Ordner
  await debug('service?list=1');
  await openEditor('Anfrage 90002');
  const none = await sheet();
  check('Die Liste der Server kommt nicht: der Grund mit "Erneut versuchen", nicht "kein Zielserver"', none?.rows[0] === 'Zielserver: – (gesperrt)' && none.rows[1] === 'Qualitätsprofil: – (gesperrt)' && /^Seerr: Mock/.test(none.foot) && none.retry, JSON.stringify(none));
  await ctx.capture(path.join(out, 'RM-edit-ohne-server.png'));
  await retry();
  const again = await sheet();
  check('...scheitert auch der neue Versuch, bleibt der Grund stehen und der Fokus im Blatt', again?.foot === none?.foot && again?.retry && again.inside, JSON.stringify(again));
  await debug('service?list=0');
  await retry();
  const back = await sheet();
  check('...danach steht alles da, der Fusssatz auch, der Fokus bleibt im Blatt', back?.rows[0] === 'Zielserver: Sonarr (Standard)' && back.rows[1] === 'Qualitätsprofil: Ultra-HD' && back.foot === NOTE && !back.retry && back.inside, JSON.stringify(back));
  await cancel();
  Object.assign(SEERR.requests[1], { serverId: null, profileId: null, rootFolder: null });
  await ctx.run(`document.dispatchEvent(new CustomEvent('seerr-changed'))`);
  await ctx.wait(800);

  // ---------- Anfrage aendern ----------
  await openMenuOf('Anfrage 90002');
  await pick('Anfrage ändern');
  await waitFor(`!!document.querySelector('.mdl-scrim .request-editor')`, 6000);
  await waitFor(`[...document.querySelectorAll('.mdl-scrim .request-editor .setting')].length === 4`, 4000);
  const rows = await ctx.run(`[...document.querySelectorAll('.mdl-scrim .request-editor .setting')].map((r) => [r.querySelector('.setting-label').textContent, r.querySelector('.select').textContent])`);
  check('Blatt "Anfrage ändern": Zielserver, Qualitätsprofil, Stammordner, Anfragen als', JSON.stringify(rows.map((r) => r[0])) === JSON.stringify(['Zielserver', 'Qualitätsprofil', 'Stammordner', 'Anfragen als']) && rows[3][1] === 'ben', JSON.stringify(rows));
  await ctx.wait(600); // das Blatt ist ganz eingeblendet
  await ctx.capture(path.join(out, 'RM-edit.png'));
  await ctx.run(`document.querySelectorAll('.mdl-scrim .request-editor .select')[1].click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 3000);
  await pick('Ultra-HD');
  await ctx.wait(200);
  await ctx.run(`document.querySelectorAll('.mdl-scrim .request-editor .select')[3].click()`);
  await waitFor(`!!document.querySelector('.menu.open')`, 3000);
  await pick('Demo Zwei');
  await ctx.wait(200);
  await ctx.run(`document.querySelector('.mdl-scrim .mdl-actions button:last-child').click()`);
  await waitFor(`!document.querySelector('.mdl-scrim')`, 4000);
  await ctx.wait(800);
  const body = SEERR.lastRequestEdit?.body ?? {};
  check('Seerr bekommt den ganzen Stand: Profil 6, Staffeln, Sprachprofil, neuer Anfragender', SEERR.lastRequestEdit?.id === 2 && body.profileId === 6 && JSON.stringify(body.seasons) === '[1]' && body.languageProfileId === 1 && body.userId === 2 && 'serverId' in body && 'rootFolder' in body, JSON.stringify(SEERR.lastRequestEdit));

  // ---------- Als verfuegbar markieren ----------
  await ctx.run(`[...document.querySelectorAll('.requests .lib-controls .segmented button, .requests .lib-controls .segmented [role=radio]')].find((b) => b.textContent === 'Offen')?.click()`);
  await ctx.wait(600);
  const m3 = await openMenuOf('Anfrage 90003');
  check('Genehmigte Anfrage, Titel noch nicht da: "Als verfügbar markieren"', m3.items.includes('Als verfügbar markieren'), JSON.stringify(m3.items));
  await pick('Als verfügbar markieren');
  await waitFor(`!!document.querySelector('.mdl-scrim .mdl-title')`, 3000);
  const conf = await ctx.run(`({ title: document.querySelector('.mdl-scrim .mdl-title').textContent, danger: !!document.querySelector('.mdl-scrim .btn.danger') })`);
  check('Rueckfrage vor dem Markieren (nicht rot)', conf.title === 'Als verfügbar markieren?' && !conf.danger, JSON.stringify(conf));
  await ctx.run(`[...document.querySelectorAll('.mdl-scrim .mdl-actions button')].find((b) => b.textContent === 'Markieren').click()`);
  await waitFor(`(SEERR_DONE)`.replace('SEERR_DONE', 'true'), 100);
  await ctx.wait(1200);
  check('Seerr hat den Titel als verfuegbar gesetzt', (SEERR.markedAvailable ?? []).length === 1, JSON.stringify(SEERR.markedAvailable));

  // ---------- Genehmigen ----------
  await ctx.run(`[...document.querySelectorAll('.requests .lib-controls .segmented button, .requests .lib-controls .segmented [role=radio]')].find((b) => b.textContent === 'Alle')?.click()`);
  await ctx.wait(800);
  const tagOf = (title) => ctx.run(`(${cardSel(title)})?.querySelector('.tags')?.textContent ?? null`);
  const before = await tagOf('Anfrage 90001');
  const m4 = await openMenuOf('Anfrage 90001');
  await pick('Genehmigen');
  await waitFor(`(${cardSel('Anfrage 90001')})?.querySelector('.tags')?.textContent !== ${JSON.stringify(before)}`, 6000);
  const after = await tagOf('Anfrage 90001');
  check('Genehmigen: Seerr bekommt die Entscheidung, das Plakat wechselt von "Angefragt" auf "In Bearbeitung"', m4.items.includes('Genehmigen') && SEERR.requests[0].status === 2 && before === 'Angefragt' && after === 'In Bearbeitung', JSON.stringify({ items: m4.items, status: SEERR.requests[0].status, before, after }));

  check('Keine Fehler in der Konsole', consoleErrors.length === 0, consoleErrors.slice(0, 3).join(' | '));
  console.log(`\nErgebnis: ${pass}/${pass + fail} Pruefungen bestanden`);
  server.close();
  if (fail) process.exitCode = 1;
};
