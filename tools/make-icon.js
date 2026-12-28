// Erzeugt alle App-Symbole. Seit 1.2.142 ist es das neue Symbol der Apple-App (Wunsch des Nutzers): nur das Play-Dreieck aus Glas vor dem Verlauf, oben Lila,
// unten Blau. Vorlagen in build/symbol/, je 1024 x 1024:
//   symbol.png   das fertige Symbol, von Apples Icon Composer gezeichnet (Glas, Lichtkante, runde Ecken durchsichtig)
//   verlauf.png  der Verlauf allein, bis in die Ecken
//   play.svg     der Umriss des Dreiecks
// Die Marke mit Schriftzug (Banner im Startbildschirm des Fernsehers, Titelbild in Google Play) und das Logo in der App bleiben die Wolke, wie in der
// Apple-App. Vorlagen in build/marke/, je 1280 x 768: hintergrund.png, wolke.png, play.png.
//  - build/icon.ico: Windows (Programm, Installer, Verknuepfungen, Fenster, Taskleiste). Jede Groesse, die Windows bei 100 bis 200 % Skalierung braucht, liegt
//    fertig darin: aus einem einzelnen grossen PNG rechnet Windows sie selbst, mit Treppen an den Schraegen.
//  - Android je Dichte (mipmap-*): ic_launcher.png (altes Symbol: abgerundetes Quadrat), ic_launcher_round.png (Kreis) und das adaptive Symbol aus zwei
//    Ebenen: ic_launcher_background.png (Verlauf) und ic_launcher_foreground.png (das Dreieck, durchsichtig). Sichtbar sind die mittleren 72 von 108 dp, dort
//    steht genau das Quadrat; ausserhalb laufen die Randfarben des Verlaufs weiter (Masken und Wackeln zeigen keine Kante).
//  - drawable/ic_launcher_monochrome.xml: der Umriss einfarbig, fuer die Symbole in den Farben des Hintergrunds (Android 13).
//  - Android TV: drawable-xhdpi/tv_banner.png (320 x 180), Verlauf, Wolke und Name.
// Start: npm run icon (Electron; Chromium skaliert mit hoher Qualitaet)
// Mit --play nur die Bilder fuer den Eintrag in Google Play (android/play/grafik): Symbol 512 x 512 (volles Quadrat, Play rundet selbst),
// Titelbild 1024 x 500 und TV-Banner 1280 x 720 (Verlauf, Wolke und Name in der Mitte)
const { app, BrowserWindow } = require('electron');
const fs = require('node:fs');
const path = require('node:path');

const ROOT = path.join(__dirname, '..');
// Android-Symbole fuer beide Apps: die Capacitor-App (mobile/) und die native App (android/, seit K17 auch mit TV-Banner)
const RES_DIRS = [path.join(ROOT, 'mobile', 'android', 'app', 'src', 'main', 'res'), path.join(ROOT, 'android', 'app', 'src', 'main', 'res')];
// Dichte: [Kantenlaenge des alten und runden Symbols, Kantenlaenge einer Ebene des adaptiven Symbols (108 dp)]
const DENSITIES = { mdpi: [48, 108], hdpi: [72, 162], xhdpi: [96, 216], xxhdpi: [144, 324], xxxhdpi: [192, 432] };
// Klein und gross (16 und 32 px bei 100 %), Taskleiste (24) und Desktop (48), jeweils auch fuer 125, 150, 175 und 200 %; 256 fuer grosse Ansichten
const ICO_SIZES = [16, 20, 24, 28, 30, 32, 36, 40, 42, 48, 56, 60, 64, 72, 84, 96, 128, 256];

// Laeuft in der Seite: Vorlagen laden, alle Groessen zeichnen, als PNG (Base64) zurueckgeben.
const PAGE_SCRIPT = String.raw`
async function build(srcs, jobs) {
  const load = async (b64, options) => createImageBitmap(new Blob([Uint8Array.from(atob(b64), (c) => c.charCodeAt(0))], { type: 'image/png' }), options);
  // Der Verlauf nennt statt sRGB nur eine reine Gammakurve; der Browser folgte ihr und machte die dunkle Mitte zu dunkel. Seine Werte gelten, wie sie sind
  const icon = await load(srcs.icon), field = await load(srcs.field, { colorSpaceConversion: 'none' }), shape = new Path2D(srcs.shape);
  const back = await load(srcs.back), cloud = await load(srcs.cloud), play = await load(srcs.play);
  const LW = cloud.width, LH = cloud.height; // 1280 x 768

  // Umriss der Wolke in der Ebene (fuer das Banner)
  const probe = document.createElement('canvas');
  probe.width = LW; probe.height = LH;
  const pc = probe.getContext('2d', { willReadFrequently: true });
  pc.drawImage(cloud, 0, 0);
  const pd = pc.getImageData(0, 0, LW, LH).data;
  let x0 = LW, y0 = LH, x1 = 0, y1 = 0;
  for (let y = 0; y < LH; y++) for (let x = 0; x < LW; x++) {
    if (pd[(y * LW + x) * 4 + 3] > 200) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; }
  }
  const box = { x: x0, y: y0, w: x1 - x0 + 1, h: y1 - y0 + 1 };

  const quality = (g) => { g.imageSmoothingEnabled = true; g.imageSmoothingQuality = 'high'; };
  /** Das Dreieck allein in ein Quadrat (ox, oy, S): das Glas aus dem fertigen Symbol, darunter Schatten und dunkler Rand so zart wie dort gemessen */
  const triangle = (g, ox, oy, S) => {
    const k = S / icon.width;
    g.save();
    g.translate(ox, oy);
    g.scale(k, k);
    // Schatten rechnet der Browser in Pixeln der Flaeche, nicht im Raster der Vorlage
    g.shadowColor = 'rgba(0,0,0,0.12)';
    g.shadowBlur = 48 * k;
    g.shadowOffsetY = 20 * k;
    g.fill(shape);
    g.shadowColor = 'transparent';
    g.strokeStyle = 'rgba(0,0,0,0.35)';
    g.lineWidth = 6;
    g.stroke(shape);
    g.clip(shape);
    g.drawImage(icon, 0, 0);
    g.restore();
  };
  /** Verlauf in ein Quadrat (ox, oy, S); extend: die Randfarben laufen bis an die Kanten der Flaeche weiter (Raender 1 px gedehnt) */
  const gradient = (g, ox, oy, S, extend, W, H) => {
    g.drawImage(field, ox, oy, S, S);
    if (!extend) return;
    const bw = field.width, bh = field.height;
    g.drawImage(field, 0, 0, bw, 1, ox, 0, S, oy);                       // oben
    g.drawImage(field, 0, bh - 1, bw, 1, ox, oy + S, S, H - oy - S);     // unten
    g.drawImage(field, 0, 0, 1, bh, 0, oy, ox, S);                       // links
    g.drawImage(field, bw - 1, 0, 1, bh, ox + S, oy, W - ox - S, S);     // rechts
    g.drawImage(field, 0, 0, 1, 1, 0, 0, ox, oy);                        // Ecken
    g.drawImage(field, bw - 1, 0, 1, 1, ox + S, 0, W - ox - S, oy);
    g.drawImage(field, 0, bh - 1, 1, 1, 0, oy + S, ox, H - oy - S);
    g.drawImage(field, bw - 1, bh - 1, 1, 1, ox + S, oy + S, W - ox - S, H - oy - S);
  };

  const out = {};
  for (const job of jobs) {
    const c = document.createElement('canvas');
    const W = job.width || job.size, H = job.size;
    c.width = W; c.height = H;
    const g = c.getContext('2d');
    quality(g);
    if (job.kind === 'finished') {
      const pad = Math.round(W * (1 - job.scale) / 2);
      g.drawImage(icon, pad, pad, W - 2 * pad, W - 2 * pad);
    } else if (job.kind === 'square') {
      gradient(g, 0, 0, W);
      triangle(g, 0, 0, W);
    } else if (job.kind === 'circle') {
      g.beginPath();
      g.arc(W / 2, H / 2, W / 2, 0, Math.PI * 2);
      g.clip();
      gradient(g, 0, 0, W);
      triangle(g, 0, 0, W);
    } else if (job.kind === 'adaptive-back' || job.kind === 'adaptive-front') {
      // die mittleren 72 von 108 dp zeigen das Quadrat
      const S = W * 72 / 108, o = (W - S) / 2;
      if (job.kind === 'adaptive-back') gradient(g, o, o, S, true, W, H);
      else triangle(g, o, o, S);
    } else if (job.kind === 'banner') {
      // TV-Banner (16:9): Verlauf fuellend, links die Wolke mit Play, daneben der Name
      const cover = Math.max(W / back.width, H / back.height);
      g.drawImage(back, (W - back.width * cover) / 2, (H - back.height * cover) / 2, back.width * cover, back.height * cover);
      const ch = H * 0.42, scale = ch / box.h, cw = box.w * scale;
      const fontOf = (s) => '600 ' + s + "px 'Segoe UI Variable Display', 'Segoe UI', sans-serif";
      let fs = Math.round(H * 0.2);
      g.font = fontOf(fs);
      // center: Wolke und Name als Gruppe mittig (Titelbild und Banner fuer Google Play), sonst links wie im Startbildschirm des Fernsehers
      const gap = H * 0.1;
      const cx = job.center ? (W - (cw + gap + g.measureText(job.text).width)) / 2 : H * 0.2, cy = (H - ch) / 2;
      g.drawImage(cloud, cx - box.x * scale, cy - box.y * scale, LW * scale, LH * scale);
      g.drawImage(play, cx - box.x * scale, cy - box.y * scale, LW * scale, LH * scale);
      const tx = cx + cw + gap;
      const room = W - tx - H * 0.14;
      while (fs > 10 && g.measureText(job.text).width > room) g.font = fontOf(--fs);
      g.shadowColor = 'rgba(0,0,0,0.45)';
      g.shadowBlur = H * 0.04;
      g.shadowOffsetY = H * 0.01;
      g.fillStyle = '#ffffff';
      g.textBaseline = 'middle';
      g.fillText(job.text, tx, H / 2 + H * 0.01);
    }
    out[job.name] = c.toDataURL('image/png').split(',')[1];
  }
  return out;
}`;

/** ICO aus fertigen PNG-Bildern [{ size, png }]: Kopf, je Bild ein Eintrag, dahinter die Bilder */
function ico(images) {
  const head = Buffer.alloc(6 + 16 * images.length);
  head.writeUInt16LE(1, 2);
  head.writeUInt16LE(images.length, 4);
  let at = head.length;
  images.forEach(({ size, png }, i) => {
    const entry = 6 + 16 * i;
    head[entry] = head[entry + 1] = size % 256; // 256 steht dort als 0
    head.writeUInt16LE(1, entry + 4);
    head.writeUInt16LE(32, entry + 6);
    head.writeUInt32LE(png.length, entry + 8);
    head.writeUInt32LE(at, entry + 12);
    at += png.length;
  });
  return Buffer.concat([head, ...images.map((image) => image.png)]);
}

/** Einfarbiges Symbol: der Umriss im Raster der Vorlage (1024), wie die anderen Ebenen in den mittleren 72 von 108 dp (1024 von 1536) */
const monochrome = (shape) => `<?xml version="1.0" encoding="utf-8"?>
<!-- Einfarbiges App-Symbol fuer die Symbole in den Farben des Hintergrunds (Android 13), erzeugt von tools/make-icon.js aus build/symbol/play.svg -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="1536"
    android:viewportHeight="1536">
    <group
        android:translateX="256"
        android:translateY="256">
        <path
            android:fillColor="#FFFFFFFF"
            android:pathData="${shape}" />
    </group>
</vector>
`;

app.whenReady().then(async () => {
  const read = (...name) => fs.readFileSync(path.join(ROOT, 'build', ...name));
  const image = (...name) => read(...name).toString('base64');
  const [, shape] = read('symbol', 'play.svg').toString('utf8').match(/ d="([^"]+)"/);
  const srcs = {
    icon: image('symbol', 'symbol.png'), field: image('symbol', 'verlauf.png'), shape,
    back: image('marke', 'hintergrund.png'), cloud: image('marke', 'wolke.png'), play: image('marke', 'play.png')
  };
  const forPlay = process.argv.includes('--play');
  const jobs = forPlay ? [
    { name: 'android/play/grafik/symbol-512.png', kind: 'square', size: 512 },
    { name: 'android/play/grafik/titelbild-1024x500.png', kind: 'banner', size: 500, width: 1024, text: 'Jellycloud', center: true },
    { name: 'android/play/grafik/tv-banner-1280x720.png', kind: 'banner', size: 720, width: 1280, text: 'Jellycloud', center: true }
  ] : ICO_SIZES.map((size) => ({ name: `ico-${size}`, kind: 'finished', size, scale: 1 }));
  if (!forPlay) {
    for (const [dpi, [legacy, adaptive]] of Object.entries(DENSITIES)) {
      jobs.push({ name: `mipmap-${dpi}/ic_launcher.png`, kind: 'finished', size: legacy, scale: 0.92 });
      jobs.push({ name: `mipmap-${dpi}/ic_launcher_round.png`, kind: 'circle', size: legacy });
      jobs.push({ name: `mipmap-${dpi}/ic_launcher_background.png`, kind: 'adaptive-back', size: adaptive });
      jobs.push({ name: `mipmap-${dpi}/ic_launcher_foreground.png`, kind: 'adaptive-front', size: adaptive });
    }
    // TV-Banner im Startbildschirm von Android TV (320 x 180 dp, hier fuer xhdpi; Google empfiehlt den Namen im Banner)
    jobs.push({ name: 'drawable-xhdpi/tv_banner.png', kind: 'banner', size: 180, width: 320, text: 'Jellycloud' });
  }
  const win = new BrowserWindow({ show: false, webPreferences: { offscreen: true } });
  await win.loadURL('data:text/html;charset=utf-8,<!doctype html><title>icon</title>');
  await win.webContents.executeJavaScript(PAGE_SCRIPT);
  const pages = await win.webContents.executeJavaScript(`build(${JSON.stringify(srcs)}, ${JSON.stringify(jobs)})`);
  const out = Object.fromEntries(Object.entries(pages).map(([name, b64]) => [name, Buffer.from(b64, 'base64')]));
  if (!forPlay) {
    out['build/icon.ico'] = ico(ICO_SIZES.map((size) => ({ size, png: out[`ico-${size}`] })));
    for (const size of ICO_SIZES) delete out[`ico-${size}`];
    out['drawable/ic_launcher_monochrome.xml'] = monochrome(shape);
  }
  for (const [name, content] of Object.entries(out)) {
    const files = name.startsWith('build/') || name.startsWith('android/') ? [path.join(ROOT, name)] : RES_DIRS.map((res) => path.join(res, name));
    for (const file of files) {
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(file, content);
      console.log(`geschrieben: ${path.relative(ROOT, file)}`);
    }
  }
  app.quit();
}).catch((e) => {
  console.error(e);
  app.exit(1);
});
