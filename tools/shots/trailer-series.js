// Absinken (freier Blick) bei Serien und Filmen in mehreren Fenstergroessen (JC_DEV=1; braucht Internet, YouTube).
// Zeigt Bilder vom Ruhezustand, aus der Mitte und vom Ende und misst den Titel; so sieht man, ob es bei Serien genauso gut aussieht wie bei Filmen.
// Stil "Logo unten mittig" (frueher "Poster"; seit 1.2.47 hat der Kopf kein Poster mehr): das Logo bleibt mittig und sinkt; seit 1.2.57 (Plan-Apple-B115 Q2) stehen
// Angabenzeile und Tags mittig darunter (.tr-info), das Logo 12 px darueber. Seit 1.2.109 (Wunsch des Nutzers) bleibt alles unter dem Kopf stehen (Handlung, Staffeln und
// Folgen, Besetzung, Reihen); die Angaben enden an der Unterkante des Kopfes, wo die Knoepfe standen, direkt ueber der Handlung.
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/trailer-series.js
const path = require('node:path');
const { server, items } = require('../mock-server');

module.exports = async (ctx) => {
  const out = process.env.SHOT_DIR || path.join(__dirname, '..', '..', 'shots');
  const results = [];
  const check = (name, ok, detail = '') => {
    results.push(ok);
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` (${detail})` : ''}`);
  };
  await new Promise((r) => server.listen(8097, '127.0.0.1', r));
  await ctx.wait(500);
  await ctx.run(`window.jc.login({url:'http://127.0.0.1:8097', username:'demo', password:'demo'}).then(() => document.dispatchEvent(new CustomEvent('relogin')))`);
  await ctx.wait(2500);
  const waitFor = async (js, ms = 8000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ctx.run(js)) return true;
      await ctx.wait(100);
    }
    return false;
  };
  const YT = [{ Url: 'https://www.youtube.com/watch?v=aqz-KE-bpKQ' }];
  const series = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'Starfall Station');
  const movie = [...items.values()].find((i) => i.Name === 'The Last Lighthouse');
  series.RemoteTrailers = YT;
  movie.RemoteTrailers = YT;
  ctx.config.updateSettings({ trailer: { autoplay: true, muted: true, delaySec: 0, quality: '720', focusSec: 3, focusStyle: 'poster' } });
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await ctx.wait(2200);

  const metrics = () => ctx.run(`(() => {
    const r = (s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { x: Math.round(b.left), y: Math.round(b.top), w: Math.round(b.width), h: Math.round(b.height), b: Math.round(b.bottom) }; };
    const sel = '.detail-info > :is(.detail-title, .detail-logo, .detail-title-slot)';
    const t = r(sel); const el = document.querySelector(sel); const head = document.querySelector('.detail-head').getBoundingClientRect();
    const ti = r('.tr-info'); const below = [...document.querySelectorAll('.detail-body > :not(.detail-head)')];
    return { H: innerHeight, W: innerWidth, title: t, scale: el ? +new DOMMatrixReadOnly(getComputedStyle(el).transform).a.toFixed(2) : null, dx: t && Math.round(t.x + t.w / 2 - (head.left + head.width / 2)), floor: Math.min(r('.detail-info').b, innerHeight - 24), below: { n: below.length, min: Math.min(...below.map((e) => +getComputedStyle(e).opacity)), tops: below.map((e) => Math.round(e.getBoundingClientRect().top)), text: r('.detail-overview > :not([hidden])').y }, infoKids: [...document.querySelectorAll('.detail-info > *')].map((e) => e.className.split(' ')[0] + ':' + getComputedStyle(e).opacity),
      info: ti && { ...ti, dx: Math.round(ti.x + ti.w / 2 - (head.left + head.width / 2)), op: +getComputedStyle(document.querySelector('.tr-info')).opacity } };
  })()`);

  for (const [w, h] of [[1280, 720], [920, 620], [1920, 1080]]) {
    ctx.win.setContentSize(w, h);
    await ctx.wait(600);
    for (const [kind, item] of [['serie', series], ['film', movie]]) {
      await ctx.run(`location.hash = '#/home'`);
      await ctx.wait(500);
      await ctx.run(`location.hash = '#/item/${item.Id}'`);
      await waitFor(`!!document.querySelector('.detail-title, .detail-logo')`, 10000);
      const on = await waitFor(`!!document.querySelector('.trailer.on')`, 40000);
      check(`[${w}x${h}] ${kind}: Trailer laeuft`, on);
      await ctx.wait(1500);
      const rest = await metrics();
      await ctx.capture(path.join(out, `S-${w}x${h}-${kind}-1-ruhe.png`));
      await waitFor(`!!document.querySelector('.detail-bd.tr-focus')`, 9000);
      await ctx.wait(3000);
      await ctx.capture(path.join(out, `S-${w}x${h}-${kind}-2-mitte.png`));
      await ctx.wait(3500);
      const end = await metrics();
      await ctx.capture(path.join(out, `S-${w}x${h}-${kind}-3-ende.png`));
      console.log(`[${w}x${h}] ${kind}: Ruhe ${JSON.stringify({ title: rest.title, dx: rest.dx })}  Ende ${JSON.stringify({ title: end.title, dx: end.dx, scale: end.scale, floor: end.floor, kids: end.infoKids })}`);
      check(`[${w}x${h}] ${kind}: in Ruhe steht der Titel mittig im Kopf (+-2 px)`, !!rest.title && Math.abs(rest.dx) <= 2, JSON.stringify({ dx: rest.dx }));
      check(`[${w}x${h}] ${kind}: am Ende stehen die Angaben mittig (+-3 px), voll sichtbar, Unterkante an der des Kopfes (+-2 px), ueber der Handlung`, !!end.info && end.info.op === 1 && Math.abs(end.info.dx) <= 3 && Math.abs(end.info.b - end.floor) <= 2 && end.below.text > end.info.b, JSON.stringify(end.info && { dx: end.info.dx, unten: end.info.b, soll: end.floor, handlung: end.below.text, op: end.info.op }));
      check(`[${w}x${h}] ${kind}: alles unter dem Kopf (${end.below.n} Abschnitte) steht unveraendert da, voll sichtbar`, end.below.n >= 3 && end.below.min === 1 && JSON.stringify(end.below.tops) === JSON.stringify(rest.below.tops), JSON.stringify({ deckkraft: end.below.min, ruhe: rest.below.tops, ende: end.below.tops }));
      check(`[${w}x${h}] ${kind}: der Titel bleibt mittig (+-3 px), 12 px ueber den Angaben (+-3 px), Groesse 80 %`, !!end.title && !!end.info && Math.abs(end.dx) <= 3 && Math.abs(end.info.y - 12 - end.title.b) <= 3 && Math.abs(end.scale - 0.8) < 0.02, JSON.stringify({ dx: end.dx, unten: end.title?.b, soll: end.info && end.info.y - 12, scale: end.scale }));
      check(`[${w}x${h}] ${kind}: im Kopf ist ausser dem Titel nichts mehr zu sehen (die Angaben stehen als Abschrift unter ihm)`, end.infoKids.every((k) => /^(detail-title|detail-logo|detail-title-slot):/.test(k) || k.endsWith(':0')), JSON.stringify(end.infoKids));
    }
  }
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
