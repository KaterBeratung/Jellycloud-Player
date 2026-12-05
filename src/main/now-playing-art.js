'use strict';
/**
 * Bild fuer „Laeuft gerade“ des Systems (Windows: Medienfenster an Lautstaerke und Sperrbildschirm, SMTC), wie NowPlayingArtwork der Apple-App
 * (Build 105): das Logo des Titels (bei einer Folge das der Serie) ganz und mittig auf einem schwarzen Quadrat, damit nichts davon abgeschnitten
 * wird; ohne Logo das Plakat (bei einer Folge das der Serie). Einmal je Titel gebaut.
 *
 * Das Medienfenster fuehrt mpv selbst (`--media-controls`, Titel aus `force-media-title`); ein Bild nimmt es nur aus einer Bild-Spur der Datei
 * (bei Adressen gibt es sonst keins). Der Player haengt die Datei von hier deshalb nach jedem Laden als Cover an (`video-add ... albumart`), ohne sie
 * auszuwaehlen: das Video bleibt die gewaehlte Spur.
 */
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { logoUrl } = require('./pause-info');

/** Kantenlaenge des Quadrats in Pixeln (wie Apple: scharf genug, klein genug). */
const SIDE = 600;
/** Rand um das Logo, je Seite als Anteil der Kante. */
const INSET = 0.08;
const GUID = /^[0-9a-fA-F-]{32,36}$/;
const TAG = /^[\w.-]{1,64}$/;

/** Lage des Logos im Quadrat: so gross wie moeglich innerhalb des Rands, Seitenverhaeltnis erhalten, mittig (ganze Pixel); null ohne Groesse. */
function logoFrame(width, height, side = SIDE) {
  if (!(width > 0 && height > 0 && side > 0)) return null;
  const box = side * (1 - 2 * INSET);
  const scale = Math.min(box / width, box / height);
  const w = Math.max(1, Math.round(width * scale));
  const h = Math.max(1, Math.round(height * scale));
  return { x: Math.round((side - w) / 2), y: Math.round((side - h) / 2), width: w, height: h };
}

/**
 * Das Logo mittig auf Schwarz, als PNG mit `side` Pixeln Kante; null, wenn es sich nicht lesen laesst. `nativeImage` von Electron (Tests geben einen
 * Ersatz). Die Pixel von `toBitmap` sind BGRA mit vormultiplizierter Deckkraft: auf Schwarz gelegt sind das schon die fertigen Farben.
 * @param {Buffer} buf
 */
function squareLogo(buf, nativeImage, side = SIDE) {
  const img = nativeImage.createFromBuffer(buf);
  if (!img || img.isEmpty()) return null;
  const size = img.getSize();
  const f = logoFrame(size.width, size.height, side);
  if (!f) return null;
  const scaled = img.resize({ width: f.width, height: f.height, quality: 'best' });
  const { width: sw, height: sh } = scaled.getSize();
  const src = scaled.toBitmap();
  const out = Buffer.alloc(side * side * 4);
  for (let i = 3; i < out.length; i += 4) out[i] = 255;
  const w = Math.min(sw, side - f.x);
  const h = Math.min(sh, side - f.y);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const s = (y * sw + x) * 4;
      const d = ((f.y + y) * side + f.x + x) * 4;
      out[d] = src[s];
      out[d + 1] = src[s + 1];
      out[d + 2] = src[s + 2];
    }
  }
  return nativeImage.createFromBitmap(out, { width: side, height: side }).toPNG();
}

/** Plakat des Titels (bei einer Folge das der Serie) ueber jellycloud:// oder null. */
function posterUrl(item) {
  const episode = item?.Type === 'Episode';
  const id = episode ? item.SeriesId : item?.Id;
  const tag = episode ? item.SeriesPrimaryImageTag : item?.ImageTags?.Primary;
  if (!GUID.test(String(id ?? '')) || !TAG.test(String(tag ?? ''))) return null;
  return `jellycloud://img/${id}/Primary?${new URLSearchParams({ maxWidth: String(SIDE), quality: '90', tag: String(tag) })}`;
}

/**
 * @param {object} o
 * @param {(address: string) => Promise<{ buf: Buffer, type: string } | null>} o.loadImage Bild ueber jellycloud:// (Bildspeicher des Hauptprozesses)
 * @param {any} o.nativeImage
 * @param {string} o.dir Ordner fuer die Bilddatei (nur die des laufenden Titels bleibt liegen)
 */
function createNowPlayingArt({ loadImage, nativeImage, dir }) {
  /** Bild des zuletzt gefragten Titels: { key, file: Promise<string|null> } */
  let current = null;

  async function render(logo, poster) {
    if (logo) {
      const r = await loadImage(logo).catch(() => null);
      const png = r ? squareLogo(r.buf, nativeImage) : null;
      if (png) return { data: png, ext: 'png' };
    }
    if (poster) {
      // Einmal gelesen und neu geschrieben: was sich nicht lesen laesst (etwa SVG), kommt gar nicht erst an mpv
      const r = await loadImage(poster).catch(() => null);
      const img = r ? nativeImage.createFromBuffer(r.buf) : null;
      if (img && !img.isEmpty()) return { data: img.toJPEG(90), ext: 'jpg' };
    }
    return null;
  }

  async function write(key, art) {
    await fs.promises.mkdir(dir, { recursive: true });
    const name = `${crypto.createHash('sha1').update(key).digest('hex').slice(0, 16)}.${art.ext}`;
    const file = path.join(dir, name);
    await fs.promises.writeFile(file, art.data);
    // Fruehere Bilder weg; eines, das noch offen ist, bleibt bis zum naechsten Mal
    for (const other of await fs.promises.readdir(dir).catch(() => [])) {
      if (other !== name) await fs.promises.unlink(path.join(dir, other)).catch(() => {});
    }
    return file;
  }

  return {
    /** Datei des Bilds fuer diesen Titel oder null (kein Logo und kein Plakat, nicht ladbar). Derselbe Titel baut es nicht noch einmal. */
    forItem(item) {
      const logo = logoUrl(item);
      const poster = posterUrl(item);
      const key = `${logo ?? ''}|${poster ?? ''}`;
      if (!logo && !poster) return Promise.resolve(null);
      if (current?.key === key) return current.file;
      const file = render(logo, poster)
        .then((art) => (art ? write(key, art) : null))
        .catch(() => null);
      current = { key, file };
      // Gescheitert (Netz): beim naechsten Laden dieses Titels neu versuchen
      file.then((f) => {
        if (!f && current?.file === file) current = null;
      });
      return file;
    }
  };
}

module.exports = { SIDE, INSET, logoFrame, squareLogo, posterUrl, createNowPlayingArt };
