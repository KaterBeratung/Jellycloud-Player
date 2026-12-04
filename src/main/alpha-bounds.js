'use strict';
/**
 * Der Bereich eines Bildes, in dem etwas zu sehen ist (wie AlphaBounds der Apple-App, Build 113). Logos der Server (Schriftzug mit Transparenz) haben
 * oft an einer Seite mehr durchsichtigen Rand als an der anderen: das Bild stand dann buendig oder mittig, der Schriftzug darin nicht ("bei manchen
 * logos ist es nicht in der mitte", Banner und Detailseite). Das Bildprotokoll (src/main/main.js) schneidet Logos deshalb einmal beim Abholen auf diesen
 * Bereich zu, bevor sie in den Bildspeicher kommen; Banner, Detailseite und Pausenbildschirm bekommen so alle das zugeschnittene Logo.
 * Android: core/LogoTrim.kt nach denselben Regeln.
 */

/** Ab dieser Deckkraft (von 255) zaehlt ein Pixel als sichtbar: darunter liegen Reste weicher Schatten und Kantenglaettung. */
const THRESHOLD = 16;

/**
 * Das kleinste Rechteck um alle sichtbaren Pixel; null, wenn keins sichtbar ist.
 * @param {ArrayLike<number>} pixels Pixel zeilenweise von oben, je Pixel `stride` Bytes, die Deckkraft an `offset` (RGBA und BGRA: 4 und 3)
 */
function alphaBox(pixels, width, height, { stride = 4, offset = 3, threshold = THRESHOLD } = {}) {
  if (!(width > 0 && height > 0) || pixels.length < (width * height - 1) * stride + offset + 1) return null;
  let minX = width;
  let maxX = -1;
  let minY = height;
  let maxY = -1;
  for (let y = 0; y < height; y++) {
    const row = y * width;
    let first = -1;
    let last = -1;
    for (let x = 0; x < width; x++) {
      if (pixels[(row + x) * stride + offset] >= threshold) {
        if (first < 0) first = x;
        last = x;
      }
    }
    if (first < 0) continue;
    if (minY === height) minY = y;
    maxY = y;
    if (first < minX) minX = first;
    if (last > maxX) maxX = last;
  }
  if (maxX < minX || maxY < minY) return null;
  return { x: minX, y: minY, width: maxX - minX + 1, height: maxY - minY + 1 };
}

/**
 * Ein Logo (PNG) zugeschnitten auf seine sichtbaren Pixel, als PNG; null, wenn es keinen durchsichtigen Rand hat, nichts sichtbar ist oder es sich nicht
 * lesen laesst (dann bleibt das Original). `nativeImage` von Electron (Tests geben einen Ersatz).
 * @param {Buffer} buf
 * @param {{ createFromBuffer(b: Buffer): any }} nativeImage
 * @returns {Buffer|null}
 */
function trimLogo(buf, nativeImage) {
  const img = nativeImage.createFromBuffer(buf);
  if (!img || img.isEmpty()) return null;
  const { width, height } = img.getSize();
  // Rohe Pixel in der Reihenfolge des Systems (BGRA), die Deckkraft steht wie bei RGBA an vierter Stelle
  const box = alphaBox(img.toBitmap(), width, height);
  if (!box || (box.width === width && box.height === height)) return null;
  return img.crop(box).toPNG();
}

module.exports = { THRESHOLD, alphaBox, trimLogo };
