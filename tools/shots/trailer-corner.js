// Stil "Logo in die Ecke" im freien Blick, Film und Serie, drei Fenstergroessen (JC_DEV=1; braucht Internet, YouTube).
// Ein Bildsampler (requestAnimationFrame) zeichnet waehrend des Absinkens und des Zurueckkommens Lage, Groesse und Deckkraft von Titel/Logo und den Knoepfen darunter auf.
// Daraus wird geprueft, ob der Uebergang gut ist: kein Sprung, gleichmaessige Bewegung in eine Richtung, das Logo faehrt erst ueber die Knoepfe, wenn sie fast weg sind, es
// landet genau in der Ecke, und es geht ohne Flackern wieder zurueck. Dazu Bilder aus dem Ablauf und die Pruefung, dass beim Scrollen (Besetzung, aehnliche Titel ansehen)
// nichts ausgeblendet wird. Seit 1.2.47 (Apple Build 112) steht der Kopf mittig und ohne Poster: das Logo gleitet von der Mitte an den linken Rand des Kopfes
// (Innenabstand). Seit 1.2.57 (Wunsch des Nutzers, Plan-Apple-B115 Q2) bleiben Angabenzeile, Tags und Beschreibung beim Logo: sie stehen kompakt darunter (.tr-info),
// ihre Unterkante auf 90 % der sichtbaren Hoehe des Hintergrunds, das Logo 12 px darueber; Stil "Logo unten mittig" dasselbe mittig.
//   $env:JC_DEV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/trailer-corner.js
const path = require('node:path');
const { server, items } = require('../mock-server');

const SAMPLER = `(() => {
  window.__s = []; window.__stop = false; const t0 = performance.now();
  const tick = () => {
    const title = document.querySelector('.detail-info > :is(.detail-title, .detail-logo, .detail-title-slot)'); const acts = document.querySelector('.detail-actions'); const meta = document.querySelector('.detail-info > .detail-meta'); const below = document.querySelector('.detail-body > :not(.detail-head)');
    const head = document.querySelector('.detail-head'); const bd = document.querySelector('.detail-bd'); const ti = document.querySelector('.tr-info');
    if (title && acts && meta && head && bd) {
      const r = title.getBoundingClientRect(); const ar = acts.getBoundingClientRect(); const m = new DOMMatrixReadOnly(getComputedStyle(title).transform); const hb = bd.getBoundingClientRect(); const ir = ti?.getBoundingClientRect();
      window.__s.push({ t: Math.round(performance.now() - t0), left: r.left, right: r.right, top: r.top, bottom: r.bottom, cy: (r.top + r.bottom) / 2, scale: m.a, ao: +getComputedStyle(acts).opacity, mo: +getComputedStyle(meta).opacity, bo: below ? +getComputedStyle(below).opacity : 1, al: ar.left, ar: ar.right, at: ar.top, ab: ar.bottom, edge: head.getBoundingClientRect().left + parseFloat(getComputedStyle(head).paddingLeft), floor: hb.top + Math.min(hb.height, innerHeight) * 0.9, focus: bd.classList.contains('tr-focus'), io: ti ? +getComputedStyle(ti).opacity : 0, il: ir?.left ?? 0, ir: ir?.right ?? 0, it: ir?.top ?? 0, ib: ir?.bottom ?? 0 });
    }
    if (!window.__stop) requestAnimationFrame(tick);
  };
  requestAnimationFrame(tick);
})()`;

// Inhalt der Angaben im freien Blick: Angabenzeile, Tags, Beschreibung (hoechstens drei Zeilen), nur zum Ansehen
const INFO = `(() => {
  const ti = document.querySelector('.tr-info'); if (!ti) return null;
  const ov = ti.querySelector('.overview'); const lh = ov ? parseFloat(getComputedStyle(ov).lineHeight) : 0;
  const lefts = [...ti.children].map((c) => { const k = [...c.querySelectorAll(':scope > *')].filter((x) => x.getBoundingClientRect().width > 0); const xs = (k.length ? k : [c]).map((x) => x.getBoundingClientRect().left); return Math.round(Math.min(...xs)); });
  return { meta: !!ti.querySelector('.detail-meta')?.textContent.trim(), tags: !!ti.querySelector('.detail-tags .tag'), origTags: !!document.querySelector('.detail-info > .detail-tags:not([hidden]) .tag'), overview: !!ov?.textContent.trim(), lines: ov ? Math.round(ov.getBoundingClientRect().height / lh * 10) / 10 : 0,
    hidden: ti.getAttribute('aria-hidden') === 'true' && ti.inert, pe: getComputedStyle(ti).pointerEvents, lefts,
    bare: getComputedStyle(ti).backgroundImage === 'none' && getComputedStyle(ti).backgroundColor === 'rgba(0, 0, 0, 0)', center: Math.round((ti.getBoundingClientRect().left + ti.getBoundingClientRect().right) / 2), headCenter: Math.round((() => { const h = document.querySelector('.detail-head'); const r = h.getBoundingClientRect(); return (r.left + r.right) / 2; })()) };
})()`;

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
  const mouse = (x, y) => ctx.run(`document.dispatchEvent(new MouseEvent('mousemove', { clientX: ${x}, clientY: ${y}, bubbles: true }))`);
  ctx.config.updateSettings({ trailer: { autoplay: true, muted: true, delaySec: 0, quality: '720', focusSec: 3, focusStyle: 'corner' } });
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await ctx.wait(2200);

  for (const [w, h] of [[1280, 720], [920, 620], [1920, 1080]]) {
    ctx.win.setContentSize(w, h);
    await ctx.wait(600);
    for (const [kind, item] of [['film', movie], ['serie', series]]) {
      const tag = `[${w}x${h}] ${kind}`;
      await ctx.run(`location.hash = '#/home'`);
      await ctx.wait(500);
      await ctx.run(`location.hash = '#/item/${item.Id}'`);
      await waitFor(`!!document.querySelector('.detail-title, .detail-logo')`, 10000);
      const on = await waitFor(`!!document.querySelector('.trailer.on')`, 40000);
      check(`${tag}: Trailer laeuft`, on);
      await ctx.wait(1500);
      await ctx.capture(path.join(out, `C-${w}x${h}-${kind}-0-ruhe.png`));
      await ctx.run(SAMPLER);
      await waitFor(`!!document.querySelector('.detail-bd.tr-focus')`, 9000);
      const tFocus = Date.now();
      const snaps = w === 1280 ? [[900, '1'], [1700, '2'], [2400, '3'], [3100, '4'], [4500, '5']] : [];
      for (const [ms, n] of snaps) {
        await ctx.wait(Math.max(0, ms - (Date.now() - tFocus)));
        await ctx.capture(path.join(out, `C-${w}x${h}-${kind}-${n}-absinken.png`));
      }
      await ctx.wait(Math.max(0, 5200 - (Date.now() - tFocus)));
      // Zurueck: Mausbewegung, dann 1,5 s weiter aufzeichnen
      await mouse(300, 300);
      await mouse(380, 340);
      const tBack = Date.now();
      if (w === 1280) {
        await ctx.wait(200);
        await ctx.capture(path.join(out, `C-${w}x${h}-${kind}-6-zurueck.png`));
      }
      await ctx.wait(Math.max(0, 1500 - (Date.now() - tBack)));
      await ctx.run(`window.__stop = true`);
      const S = await ctx.run(`window.__s`);
      const fi = S.findIndex((s) => s.focus);
      const bi = S.findIndex((s, i) => i > fi && !s.focus);
      const rest = S[Math.max(0, fi - 1)];
      const fo = S.slice(fi, bi);
      const back = S.slice(bi);
      const end = fo.at(-1);
      check(`${tag}: der Sampler hat genug Bilder (mindestens 40 beim Absinken)`, fo.length >= 40, `${fo.length} Bilder bei ${Math.round((fo.at(-1)?.t ?? 0) - (fo[0]?.t ?? 0))} ms`);
      check(`${tag}: die Angaben stehen in der Ecke: linke Kante am Innenabstand des Kopfes (+-3 px), Unterkante bei 90 % der sichtbaren Hoehe (+-4 px), voll sichtbar`, end.io === 1 && Math.abs(end.il - rest.edge) <= 3 && Math.abs(end.ib - rest.floor) <= 4, JSON.stringify({ deckkraft: end.io, links: Math.round(end.il), rand: Math.round(rest.edge), unten: Math.round(end.ib), soll: Math.round(rest.floor) }));
      check(`${tag}: das Logo landet darueber: linke Kante am Innenabstand (+-3 px), Unterkante 12 px ueber den Angaben (+-3 px), Groesse 80 %`, Math.abs(end.left - rest.edge) <= 3 && Math.abs(end.it - 12 - end.bottom) <= 3 && Math.abs(end.scale - 0.8) < 0.02, JSON.stringify({ left: Math.round(end.left), rand: Math.round(rest.edge), bottom: Math.round(end.bottom), soll: Math.round(end.it - 12), scale: +end.scale.toFixed(2) }));
      const ti = await ctx.run(INFO);
      // bare: ohne eigene Flaeche (1.2.57 vor dem Commit: die Klasse "corner" brachte die Regeln des Eck-Abzeichens der Karten mit, weisser Balken, Beschreibung 0 px hoch)
      check(`${tag}: in den Angaben stehen Angabenzeile, Tags (wenn der Kopf welche hat) und Beschreibung (1 bis 3 Zeilen), alle buendig an der linken Kante (+-3 px), ohne eigene Flaeche`, !!ti && ti.meta && ti.tags === ti.origTags && ti.overview && ti.lines >= 1 && ti.lines <= 3.05 && ti.bare && ti.lefts.every((x) => Math.abs(x - rest.edge) <= 3), JSON.stringify(ti));
      check(`${tag}: die Angaben sind nur zum Ansehen (aria-hidden, inert, keine Mausereignisse); die Originale lesen weiter vor`, !!ti && ti.hidden && ti.pe === 'none');
      check(`${tag}: am Ende sind Knoepfe, die Angaben im Kopf und alles unterhalb ganz weg`, end.ao === 0 && end.mo === 0 && end.bo === 0, JSON.stringify({ knoepfe: end.ao, meta: end.mo, unten: end.bo }));
      check(`${tag}: beim Start springt nichts (erstes Bild des Absinkens liegt auf der Ruheposition, +-1,5 px)`, Math.abs(fo[0].cy - rest.cy) <= 1.5 && Math.abs(fo[0].left - rest.left) <= 1.5, JSON.stringify({ dy: Math.round((fo[0].cy - rest.cy) * 10) / 10, dx: Math.round((fo[0].left - rest.left) * 10) / 10 }));
      const eps = 0.6;
      // Senkrecht je nach Fenster nach unten oder (kleines Fenster, die Angaben brauchen Platz) ein Stueck nach oben, aber immer in eine Richtung
      const dir = Math.sign(end.cy - rest.cy) || 1;
      const mono = fo.every((s, i) => i === 0 || (s.left <= fo[i - 1].left + eps && (s.cy - fo[i - 1].cy) * dir >= -eps && s.ao <= fo[i - 1].ao + 0.01 && s.mo <= fo[i - 1].mo + 0.01 && s.io >= fo[i - 1].io - 0.01));
      check(`${tag}: die Bewegung geht gleichmaessig in eine Richtung (Logo nach links, senkrecht ohne Umkehr; Knoepfe und Texte im Kopf nur ausblendend, die Angaben nur einblendend)`, mono);
      const infoBad = fo.filter((s) => s.io > 0.2 && Math.min(s.right, s.ir) - Math.max(s.left, s.il) > 4 && Math.min(s.bottom, s.ib) - Math.max(s.top, s.it) > 4);
      check(`${tag}: das Logo faehrt nie ueber die sichtbaren Angaben`, infoBad.length === 0, infoBad.length ? `t=${infoBad[0].t} Angaben ${infoBad[0].io}` : '');
      const early = fo.filter((s) => s.io > 0.05 && s.ao > 0.05);
      check(`${tag}: die Angaben erscheinen erst, wenn die Knoepfe weg sind`, early.length === 0, early.length ? `t=${early[0].t} Angaben ${early[0].io} Knoepfe ${early[0].ao}` : '');
      const travel = Math.hypot(rest.left - end.left, end.cy - rest.cy);
      let maxStep = 0;
      for (let i = 1; i < fo.length; i++) if (fo[i].t - fo[i - 1].t < 90) maxStep = Math.max(maxStep, Math.hypot(fo[i].left - fo[i - 1].left, fo[i].cy - fo[i - 1].cy));
      check(`${tag}: kein Sprung (groesster Schritt zwischen zwei Bildern ${Math.round(maxStep)} px bei ${Math.round(travel)} px Gesamtweg, hoechstens 12 %)`, maxStep <= travel * 0.12, `${Math.round(maxStep)} / ${Math.round(travel)}`);
      const speeds = [];
      for (let i = 1; i < fo.length; i++) {
        const dt = fo[i].t - fo[i - 1].t;
        if (dt > 0 && dt < 90) speeds.push(Math.hypot(fo[i].left - fo[i - 1].left, fo[i].cy - fo[i - 1].cy) / dt);
      }
      const vmax = Math.max(...speeds);
      const tail = speeds.slice(-Math.max(3, Math.floor(speeds.length * 0.06)));
      const head = speeds.slice(0, Math.max(3, Math.floor(speeds.length * 0.1)));
      check(`${tag}: weicher Anlauf und abgebremstes Ende (Anfang und Ende hoechstens 35 % der Hoechstgeschwindigkeit)`, Math.max(...tail) <= vmax * 0.35 && Math.max(...head) <= vmax * 0.35, `v max ${vmax.toFixed(2)} px/ms, Anfang ${Math.max(...head).toFixed(2)}, Ende ${Math.max(...tail).toFixed(2)}`);
      const overlapBad = fo.filter((s) => Math.min(s.right, s.ar) - Math.max(s.left, s.al) > 4 && Math.min(s.bottom, s.ab) - Math.max(s.top, s.at) > 4 && s.ao > 0.2);
      check(`${tag}: das Logo faehrt erst ueber die Knoepfe, wenn sie fast weg sind (ueberlappen sie sich, sind die Knoepfe unter 20 % sichtbar)`, overlapBad.length === 0, overlapBad.length ? `t=${overlapBad[0].t} Knoepfe ${overlapBad[0].ao}` : '');
      const textBad = fo.filter((s) => s.cy - rest.cy > 6 && s.mo > 0.15);
      check(`${tag}: das Logo faehrt nicht durch sichtbaren Text (sobald es sich bewegt, sind die Angaben unter 15 %)`, textBad.length === 0, textBad.length ? `t=${textBad[0].t} Angaben ${textBad[0].mo}` : '');
      const e2 = back.at(-1);
      check(`${tag}: zurueck ist alles wieder da und am Platz (Logo auf der Ruheposition +-1 px, Groesse 100 %, Knoepfe, Angaben und Unteres voll sichtbar, die Angaben der Ecke weg)`, Math.abs(e2.left - rest.left) <= 1 && Math.abs(e2.cy - rest.cy) <= 1 && Math.abs(e2.scale - 1) < 0.005 && e2.ao === 1 && e2.mo === 1 && e2.bo === 1 && e2.io === 0, JSON.stringify({ dx: Math.round(e2.left - rest.left), dy: Math.round(e2.cy - rest.cy), scale: +e2.scale.toFixed(3), knoepfe: e2.ao, meta: e2.mo, ecke: e2.io }));
      const twice = back.filter((s) => s.io > 0.05 && s.mo > 0.05);
      check(`${tag}: zurueck stehen die Angaben nie doppelt da (Ecke weg, bevor die im Kopf kommen)`, twice.length === 0, twice.length ? `t=${twice[0].t} Ecke ${twice[0].io} Kopf ${twice[0].mo}` : '');
      const backMono = back.every((s, i) => i === 0 || (s.left >= back[i - 1].left - eps && (s.cy - back[i - 1].cy) * dir <= eps));
      check(`${tag}: auch zurueck gleichmaessig (Logo nach rechts, senkrecht ohne Umkehr, kein Zucken)`, backMono);
      const backOverlap = back.filter((s) => Math.min(s.right, s.ar) - Math.max(s.left, s.al) > 4 && Math.min(s.bottom, s.ab) - Math.max(s.top, s.at) > 4 && s.ao > 0.45);
      check(`${tag}: zurueck erscheinen die Knoepfe erst, wenn das Logo an ihnen vorbei ist (bei Ueberlappung hoechstens 45 % sichtbar)`, backOverlap.length === 0, backOverlap.length ? `t=${backOverlap[0].t} Knoepfe ${backOverlap[0].ao}` : '');
      const backMs = (back.find((s) => Math.abs(s.left - rest.left) <= 1 && Math.abs(s.cy - rest.cy) <= 1 && s.ao > 0.99)?.t ?? Infinity) - back[0].t;
      check(`${tag}: das Zurueckkommen dauert unter 1 s (schneller als das Absinken)`, backMs < 1000, `${backMs} ms`);
      console.log(`${tag}: Absinken ${Math.round(fo.at(-1).t - fo[0].t)} ms, ${fo.length} Bilder, Weg ${Math.round(travel)} px, v max ${vmax.toFixed(2)} px/ms; zurueck ${backMs} ms`);

      // ---------- Weiter unten gescrollt: nichts verschwindet (Besetzung, aehnliche Titel, Folgen ansehen), die Animation startet nicht ----------
      if (w === 1280) {
        await ctx.run(`document.querySelector('#view').scrollTop = 520`);
        await ctx.wait(500);
        check(`${tag}: gescrollt (Seite steht nicht mehr oben)`, await ctx.run(`document.querySelector('#view').scrollTop > 300`));
        await ctx.wait(5500); // laenger als 3 s Ruhe: oben waere der freie Blick jetzt gestartet
        const stayed = await ctx.run(`({ focus: !!document.querySelector('.detail-bd.tr-focus'), below: +getComputedStyle(document.querySelector('.detail-body > :not(.detail-head)')).opacity, cast: [...document.querySelectorAll('.detail-body > :not(.detail-head)')].map((e) => +getComputedStyle(e).opacity) })`);
        check(`${tag}: weiter unten gescrollt startet die Animation nicht, nichts darunter wird ausgeblendet (Besetzung, aehnliche Titel, Folgen bleiben voll sichtbar)`, !stayed.focus && stayed.cast.every((o) => o === 1), JSON.stringify(stayed));
        await ctx.capture(path.join(out, `C-${w}x${h}-${kind}-7-gescrollt.png`));
        await ctx.run(`document.querySelector('#view').scrollTop = 0`);
        check(`${tag}: zurueck nach oben gescrollt: nach der Ruhezeit beginnt der freie Blick wieder`, await waitFor(`!!document.querySelector('.detail-bd.tr-focus')`, 9000));
      }
      await ctx.run(`location.hash = '#/home'`);
      await ctx.wait(600);
    }
  }

  // ---------- Stil "Logo unten mittig": dieselben Angaben, mittig unter dem Logo ----------
  ctx.config.updateSettings({ trailer: { autoplay: true, muted: true, delaySec: 0, quality: '720', focusSec: 3, focusStyle: 'poster' } });
  ctx.win.setContentSize(1280, 720);
  await ctx.run(`document.dispatchEvent(new CustomEvent('relogin'))`);
  await ctx.wait(2200);
  await ctx.run(`location.hash = '#/item/${movie.Id}'`);
  check('Logo unten mittig: Trailer laeuft', await waitFor(`!!document.querySelector('.trailer.on')`, 40000));
  check('Logo unten mittig: der freie Blick beginnt', await waitFor(`!!document.querySelector('.detail-bd.tr-focus')`, 9000));
  await ctx.wait(5200);
  const mid = await ctx.run(`(() => {
    const t = document.querySelector('.detail-info > :is(.detail-title, .detail-logo, .detail-title-slot)').getBoundingClientRect(); const el = document.querySelector('.tr-info'); const i = el.getBoundingClientRect(); const hd = document.querySelector('.detail-head').getBoundingClientRect(); const bd = document.querySelector('.detail-bd').getBoundingClientRect();
    return { logo: Math.round((t.left + t.right) / 2), info: Math.round((i.left + i.right) / 2), head: Math.round((hd.left + hd.right) / 2), gap: Math.round(i.top - t.bottom), bottom: Math.round(i.bottom), floor: Math.round(bd.top + Math.min(bd.height, innerHeight) * 0.9), op: +getComputedStyle(el).opacity, poster: el.dataset.style === 'poster', align: getComputedStyle(el).textAlign };
  })()`);
  check('Logo unten mittig: Logo und Angaben mittig im Kopf (+-3 px), Angaben zentriert mit der Unterkante bei 90 % (+-4 px), das Logo 12 px darueber (+-3 px)', mid.poster && mid.op === 1 && mid.align === 'center' && Math.abs(mid.logo - mid.head) <= 3 && Math.abs(mid.info - mid.head) <= 3 && Math.abs(mid.gap - 12) <= 3 && Math.abs(mid.bottom - mid.floor) <= 4, JSON.stringify(mid));
  await ctx.capture(path.join(out, 'C-1280x720-film-mittig.png'));
  const pass = results.filter(Boolean).length;
  console.log(`\nErgebnis: ${pass}/${results.length} Pruefungen bestanden`);
  server.close();
  if (pass !== results.length) process.exitCode = 1;
};
