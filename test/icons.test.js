'use strict';

// Symbole (src/renderer/js/icons.js, phosphor.json): jeder Eintrag ist das Original aus Phosphor Icons 2.1.1, jeder Name in Oberflaeche und Player hat sein
// Zeichen (iconSvg zeigte sonst still "info"), und Windows und Android nehmen dieselben mit demselben Rand.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const ROOT = path.join(__dirname, '..');
const read = (...p) => fs.readFileSync(path.join(ROOT, ...p), 'utf8');
const phosphor = JSON.parse(read('src/renderer/js/phosphor.json'));
const icons = import('../src/renderer/js/icons.js');
const OWN = ['win-min', 'win-max', 'win-restore', 'win-close', 'cloud-logo', 'back10', 'fwd10', 'gcast', 'gcast-on'];

// Eintrag, Name im Satz (Staerke am Ende, ohne Angabe regular), Anfang der SHA-256 des Pfads. "-": zusammengesetzt, im Satz gibt es keines mit Schraegstrich.
const ORIGINALS = `
hard-drives-fill=:75a0f0a3d8 list-checks-fill=:bb7f733676 users-fill=:d3b93c502b home-fill=house-fill:c8aa2ea3db film-fill=film-strip-fill:5d5c989ea5
tv-fill=monitor-fill:5709a63033 tray-fill=:9daf29ad86 search=magnifying-glass-bold:e978a87733 person-circle=user-circle:5509b86ce4 settings=gear:e387240507
refresh=arrow-clockwise:7816495f83 logout=sign-out:3c347ece51 bell=:7be7a4a5d3 shield=shield-check:0d4e111cc6 plus=:c065974719 user-fill=:206318d13f
play-circle-fill=:99383c2790 subtitles-fill=:81680c2a0e globe-fill=:9a5b3d3b0a speaker-high-fill=:a0768ab3cb palette-fill=:e2d5d531dd stack-fill=:2e097da703
bell-fill=:92657dd34a discord-logo-fill=:296a1396f5 gear-fill=:0455b9ba59 info-fill=:12a83bc6ca shield-fill=:968e004578 play=play-fill:9b6b06c0cf
pause=pause-fill:b7bada26fc stop=stop-fill:d10facbc8d skip-next=skip-forward-fill:22ef79e957 restart=arrow-counter-clockwise:67bf329d17
undo=arrow-u-up-left:6ac617d6ba chevron-left=caret-left-bold:04b769ec4a chevron-right=caret-right-bold:c1c95f1c6c chevron-up=caret-up-bold:600fa8e616
chevron-down=caret-down-bold:6d222fbd05 check=check-bold:ab6186ddce more=dots-three-bold:d90166a2a4 x=:a52f446a5b star=star-fill:99820936c4
star-line=star:327013b527 heart=:477b0532db heart-fill=:778dced40f bookmark=bookmark-simple:f3367c0046 bookmark-fill=bookmark-simple-fill:2b0df786a8
check-circle=:9b7aa80102 check-circle-fill=:0912a8b537 circle=:aae9e9f184 circle-dashed=:55cb351df7 info=:47c47952ea warning=:0617ee31bc globe=:3e31310a7c
film=film-strip:ecb25dae34 film-stack=film-reel:6fc960d570 tv=monitor:ab9bdf7044 folder=:2f09df784b layers=stack:f3c0356e46
parts=square-split-horizontal:56fcfd47d6 play-circle=:a4d748f1fa play-rect=monitor-play:3738cd5d2e envelope=envelope-simple:6127dea6ef
envelope-open=envelope-simple-open:1c7ecefc3e qc=vibrate:ae9d554ccd tray=:02e562cc3e user=:f0491042b2 users=:7eacfcc60c swap=arrows-left-right:000b7093f5
volume=speaker-high:63907a4946 volume-low=speaker-low:8d924eaa6d volume-mute=speaker-x:31e7c05a43 subtitles=:e461bb21ed audio=waveform:48751018a9
fullscreen=corners-out:614c0bfe8c fullscreen-exit=corners-in:b90d546ff3 speed=gauge:45d8c98fa0 wifi-off=wifi-slash:a3592f19b3
cloud-off=cloud-slash:81f163b533 list=list-bullets:9c60f0f7b6 sort=arrows-down-up:91a86d75bb textformat=text-aa:7ee7d938f4 filter=funnel-simple:26fbf8ea59
calendar=calendar-blank:4bc1e3f348 calendar-plus=:9f2b65c2ea calendar-clock=calendar-dots:b389a0e8de clock=:d701fe2a41 shuffle=:cfeef473a4
masks=mask-happy:133a39c89b flame=:cc8514a022 trend=trend-up:4a1ab269aa sparkle=sparkle-fill:da90720ea3 phone=device-mobile:48da630771
tablet=device-tablet:02b2cbadc8 laptop=:fa4af37e87 download=download-simple:2626354a86 external=arrow-square-out:a7cae83938 trash=:6e745d0350
edit=pencil-simple:0b77ba5d46 power=:0f8cb69b78 arrow-back=arrow-left:7669cd10d7 sliders=sliders-horizontal:5e4c45b2ef hand-tap=:e6fa429577
server=hard-drives:8bc70e1ecb grid=squares-four:f22a6cf9e8 heart-off=-:808f403498 key-off=-:5291e1c1bb`;

test('Jeder Eintrag in phosphor.json ist das Original aus dem Satz, keines steht doppelt da', () => {
  const expected = new Map(ORIGINALS.trim().split(/\s+/).map((x) => [x.split('=')[0], x.split(':')[1]]));
  assert.deepEqual(Object.keys(phosphor).sort(), [...expected.keys()].sort());
  for (const [name, d] of Object.entries(phosphor)) assert.equal(crypto.createHash('sha256').update(d).digest('hex').slice(0, 10), expected.get(name), name);
  assert.equal(new Set(Object.values(phosphor)).size, Object.keys(phosphor).length, 'zwei Namen fuer dasselbe Zeichen');
});

// Wo ein Name steht: Aufrufe (icon('x'), mkBtn('x', …)), Angaben (icon: …, symbol: …), Tabellen (*_ICON(S)) und die Rubriken der Einstellungen
const CALL = /\b(?:icon|iconSvg|mkBtn|winBtn|doPulse|outcome|outside|mover|mk)\(|\b(?:(?:icon|symbol|ico|fallback)\s*(?::|=(?!=))|end:)\s*|\b(?:\w+_ICONS?|libraryIcon)\s*=|\bSECTIONS\s*=/g;

/** Der Ausdruck ab i bis zum Komma, zur Klammer oder zum Strichpunkt, der ihn beendet; `all`: bei einem Aufruf alle Angaben. */
function expression(src, i, all) {
  let depth = 0;
  let quote = '';
  for (let k = i; k < src.length; k++) {
    const c = src[k];
    if (quote) {
      if (c === '\\') k++;
      else if (c === quote) quote = '';
    } else if (c === "'" || c === '`') quote = c;
    else if ('([{'.includes(c)) depth++;
    else if (')]}'.includes(c)) {
      if (!depth--) return src.slice(i, k);
    } else if (!depth && ((c === ',' && !all) || c === ';' || (c === '\n' && !all))) return src.slice(i, k);
  }
  return src.slice(i);
}

/** Alle Namen von Zeichen in einer Datei: { name, at }. */
function names(src) {
  const out = [];
  for (const m of src.matchAll(CALL)) {
    const word = m[0].match(/\w+/)[0];
    const table = /_ICONS?|SECTIONS|libraryIcon/.test(word);
    let text = expression(src, m.index + m[0].length, table || ['mk', 'outside', 'mover'].includes(word));
    // Rubriken: [Kennung, Zeichen]
    if (word === 'SECTIONS') text = [...text.matchAll(/\['[\w-]+',\s*('[\w-]+')\]/g)].map((x) => x[1]).join(' ');
    text = text.replace(/(?:===|!==)\s*'[^']*'|\bt\('[^']*'[^)]*\)|\btr\('[^']*'\)/g, '');
    for (const s of text.matchAll(/'([a-z][a-z0-9-]*)'|`([a-z-]+)\$\{side\}`/g)) {
      for (const name of s[1] ? [s[1]] : ['left', 'right'].map((side) => s[2] + side)) out.push({ name, at: src.slice(0, m.index).split('\n').length });
    }
  }
  return out;
}

const files = ['src/renderer/js', 'src/player', 'src/shared', 'src/web']
  .flatMap((d) => fs.readdirSync(path.join(ROOT, d), { recursive: true }).map((f) => path.join(d, f)))
  .filter((f) => f.endsWith('.js') && !/i18n\.js$|icons\.js$|theme\.js$/.test(f));
const used = files.flatMap((f) => names(read(f)).map((u) => ({ ...u, at: `${path.basename(f)}:${u.at}` })));

test('Jeder Name in der Oberflaeche und im Player hat ein Zeichen', async () => {
  const { iconSvg } = await icons;
  assert.ok(used.length > 200, `nur ${used.length} Stellen gefunden: die Suche sieht nichts mehr`);
  for (const probe of ['heart-off', 'star-line', 'chevron-left', 'volume-low', 'laptop', 'undo', 'wifi-off', 'film-stack', 'hard-drives-fill']) {
    assert.ok(used.some((u) => u.name === probe), `${probe} (zusammengesetzter Aufruf oder Tabelle) nicht gefunden`);
  }
  assert.deepEqual(used.filter((u) => !Object.hasOwn(phosphor, u.name) && !OWN.includes(u.name)).map((u) => `${u.at} ${u.name}`), []);
  for (const name of OWN) assert.notEqual(iconSvg(name), iconSvg('info'), name);
});

test('Kein Zeichen liegt unbenutzt im Projekt, und Android nimmt dieselben mit demselben Rand', async () => {
  const { iconSvg } = await icons;
  const kotlin = [...read('android/app/src/main/java/dev/jellycloud/player/design/Icons.kt').matchAll(/phosphor\("([\w-]+)", BuildConfig\.ICON_(\w+)(?:, (\d+)f)?\)/g)];
  assert.ok(kotlin.length > 70, `nur ${kotlin.length} Zeichen in Icons.kt gefunden`);
  for (const [, name, field, margin] of kotlin) {
    assert.equal(field, name.replaceAll('-', '_').toUpperCase(), name);
    assert.ok(Object.hasOwn(phosphor, name), `Icons.kt: ${name}`);
    assert.equal(iconSvg(name).match(/viewBox="(-?\d+)/)[1], String(-(margin ?? 0)), `Rand von ${name}`);
  }
  const drawables = ['android/player/src/main/res/drawable', 'android/app/src/main/res/drawable'].flatMap((d) => fs.readdirSync(path.join(ROOT, d)).map((f) => read(d, f))).join('\n');
  const taken = new Set([...used.map((u) => u.name), ...kotlin.map((k) => k[1]), 'restart', 'refresh']);
  assert.deepEqual(Object.keys(phosphor).filter((n) => !taken.has(n) && !drawables.includes(phosphor[n])), []);
});
