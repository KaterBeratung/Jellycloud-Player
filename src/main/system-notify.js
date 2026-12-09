'use strict';

/**
 * Mitteilungen des Systems unter Windows (Plan P18, wie Platform/iOS/SystemNotifications.swift der Apple-App): Benachrichtigungen von Windows aus dem
 * Hauptprozess (Notification von Electron), lokal erzeugt, wenn ein Abgleich Neues findet; kein Dienst im Netz. Was darin steht, legt
 * src/shared/notifications.js fest (systemNotificationOf); hier nur Zeigen, Zuruecknehmen und Antippen.
 * - Nur solange das Programm laeuft (Entscheidung E15: kein Dienst, kein Infobereich).
 * - Ist das Fenster der App vorn, ohne Ton (Apple: "bei offener App ein Banner ohne Ton").
 * - Dieselbe Kennung ersetzt die alte Mitteilung, statt sie doppelt zu zeigen; zurueckgenommen verschwindet sie auch aus dem Infocenter.
 * - Antippen: onClick(target); ob das Ziel zum aktiven Profil gehoert, entscheidet die Rueckseite.
 * - Plakat (Apple 117.7, Plan-Apple-B118 R7, Entscheidung E2): klein links an Stelle des App-Symbols, ganz und mittig auf einem durchsichtigen Quadrat
 *   (posterIcon). Es wird vorher geholt (loadPoster); kommt es nicht in posterWait, geht die Mitteilung ohne hinaus, sie haengt nie am Bild. Die Plakate
 *   einer Lieferung laden zugleich, die Mitteilungen erscheinen in ihrer Reihenfolge; was waehrenddessen zurueckgenommen oder ersetzt wird, erscheint nicht.
 * Ob Windows Benachrichtigungen fuer die App zulaesst, laesst sich nicht abfragen: der Stand ist "unknown", die Einstellungen von Windows oeffnen sich auf Wunsch.
 */

/** So viele gezeigte Mitteilungen behaelt der Hauptprozess (zum Zuruecknehmen und fuer das Antippen aus dem Infocenter); so viele Eintraege hat die App hoechstens. */
const KEEP = 100;
const ID = /^[0-9a-f]{6,64}\.seerr-\d{1,12}-[A-Za-z]{1,40}$/;
/** So lange wartet eine Mitteilung hoechstens auf ihr Plakat (Apple `posterWait`): eine Grenze fuer das Netz, keine Wartezeit der Oberflaeche. */
const POSTER_WAIT_MS = 6000;
/** Kante des Bilds links in der Mitteilung in Pixeln: Windows zeigt es mit 48 DIP, das reicht bis 200 % Skalierung. */
const ICON_SIDE = 96;

/**
 * Das Plakat ganz und mittig auf einem durchsichtigen Quadrat mit `side` Pixeln Kante (ein Hochformat wird so nicht beschnitten); null, wenn es sich nicht
 * lesen laesst. `nativeImage` von Electron (Tests geben einen Ersatz); die Pixel bleiben, wie `toBitmap` sie liefert (BGRA, vormultipliziert).
 * @param {Buffer} buf
 */
function posterIcon(buf, nativeImage, side = ICON_SIDE) {
  const img = nativeImage.createFromBuffer(buf);
  if (!img || img.isEmpty()) return null;
  const { width, height } = img.getSize();
  if (!(width > 0 && height > 0)) return null;
  const scale = Math.min(side / width, side / height);
  const scaled = img.resize({ width: Math.max(1, Math.round(width * scale)), height: Math.max(1, Math.round(height * scale)), quality: 'best' });
  const { width: sw, height: sh } = scaled.getSize();
  const w = Math.min(sw, side);
  const h = Math.min(sh, side);
  const x0 = Math.floor((side - w) / 2);
  const y0 = Math.floor((side - h) / 2);
  const src = scaled.toBitmap();
  const out = Buffer.alloc(side * side * 4); // durchsichtig
  for (let y = 0; y < h; y++) src.copy(out, ((y0 + y) * side + x0) * 4, y * sw * 4, (y * sw + w) * 4);
  return nativeImage.createFromBitmap(out, { width: side, height: side });
}

class SystemNotifier {
  /**
   * @param {object} o
   * @param {(options: object) => {show(): void, close(): void, on(event: string, cb: Function): void}} o.create neue Mitteilung (Electron: new Notification)
   * @param {() => boolean} [o.isSupported] gibt es Mitteilungen auf diesem System
   * @param {() => boolean} [o.isForeground] ist das Fenster der App vorn (dann ohne Ton)
   * @param {(target: object) => void} [o.onClick] eine Mitteilung wurde angetippt (ihr Ziel, ungeprueft)
   * @param {(target: object) => Promise<any>} [o.loadPoster] Bild fuer die Mitteilung zum Ziel (posterIcon) oder null; nur bei einem Ziel mit posterPath gefragt
   * @param {number} [o.posterWait] hoechstens so viele ms auf das Bild warten
   */
  constructor({ create, isSupported = () => true, isForeground = () => false, onClick = () => {}, loadPoster = async () => null, posterWait = POSTER_WAIT_MS }) {
    this.create = create;
    this.isSupported = isSupported;
    this.isForeground = isForeground;
    this.onClick = onClick;
    this.loadPoster = loadPoster;
    this.posterWait = posterWait;
    /** Kennung -> gezeigte Mitteilung (aelteste zuerst) */
    this.shown = new Map();
    /** Kennung -> Marke der Lieferung, die noch auf ihr Plakat wartet (zurueckgenommen oder ersetzt: Marke weg bzw. eine andere) */
    this.waiting = new Map();
    /** Kette der Lieferungen: jede zeigt ihre Mitteilungen erst nach denen der vorigen */
    this.queue = Promise.resolve();
  }

  /** Stand fuer die Einstellungen: supported, permission ("unknown": Windows sagt der App nicht, ob es sie zeigt), settings (es gibt einen Weg dorthin). */
  status() {
    const supported = this.safe(() => !!this.isSupported(), false);
    return { supported, permission: supported ? 'unknown' : 'unsupported', settings: supported };
  }

  /** Erlaubnis anfragen: Windows fragt nicht (der Nutzer stellt es in seinen Einstellungen ein), es bleibt beim Stand. */
  request() {
    return this.status();
  }

  /**
   * Zeigt fertige Mitteilungen ({ id, title, body, target }); ungueltige fallen weg. Jede mit ihrem Plakat, sobald es da ist (hoechstens posterWait);
   * das Versprechen erfuellt sich, wenn alle gezeigt (oder verworfen) sind.
   */
  show(list) {
    if (!Array.isArray(list) || !this.status().supported) return this.queue;
    const jobs = [];
    for (const m of list) {
      if (!m || typeof m.id !== 'string' || !ID.test(m.id) || typeof m.title !== 'string' || typeof m.body !== 'string') continue;
      const mark = {};
      this.waiting.set(m.id, mark);
      jobs.push({ m, mark, icon: this.poster(m.target) });
    }
    if (!jobs.length) return this.queue;
    this.queue = this.queue.then(async () => {
      for (const { m, mark, icon } of jobs) {
        const image = await icon;
        if (this.waiting.get(m.id) !== mark) continue; // inzwischen zurueckgenommen oder von einer neueren ersetzt
        this.waiting.delete(m.id);
        this.present(m, image);
      }
    });
    return this.queue;
  }

  /** Das Bild zum Ziel oder null: ohne Plakat sofort, sonst hoechstens posterWait; ein Fehler beim Laden ergibt null. */
  poster(target) {
    if (!target || typeof target !== 'object' || typeof target.posterPath !== 'string' || !target.posterPath) return Promise.resolve(null);
    return new Promise((resolve) => {
      const timer = setTimeout(() => resolve(null), this.posterWait);
      Promise.resolve()
        .then(() => this.loadPoster({ ...target }))
        .then(
          (image) => resolve(image ?? null),
          () => resolve(null)
        )
        .finally(() => clearTimeout(timer));
    });
  }

  present(m, image) {
    this.close(m.id); // dieselbe Kennung ersetzt die alte
    const target = m.target && typeof m.target === 'object' ? { ...m.target } : null;
    const options = { title: m.title.slice(0, 200), body: m.body.slice(0, 500), silent: this.safe(() => !!this.isForeground(), false) };
    if (image) options.icon = image;
    const n = this.safe(() => this.create(options), null);
    if (!n) return;
    n.on('click', () => {
      if (target) this.safe(() => this.onClick(target));
    });
    n.on('failed', () => this.shown.delete(m.id));
    this.shown.set(m.id, n);
    this.safe(() => n.show());
    while (this.shown.size > KEEP) this.close(this.shown.keys().next().value);
  }

  /** Nimmt Mitteilungen zurueck (gelesen oder entfernt), auch solche, die noch auf ihr Plakat warten; unbekannte Kennungen aendern nichts. */
  withdraw(ids) {
    for (const id of Array.isArray(ids) ? ids : []) {
      this.waiting.delete(String(id));
      this.close(String(id));
    }
  }

  /** Nimmt alle Mitteilungen eines Profils zurueck (key: sein Kennwert; Profil entfernt, abgemeldet, Seerr getrennt), auch wartende. */
  withdrawProfile(key) {
    const prefix = `${String(key)}.`;
    for (const id of [...this.waiting.keys()]) if (id.startsWith(prefix)) this.waiting.delete(id);
    for (const id of [...this.shown.keys()]) if (id.startsWith(prefix)) this.close(id);
  }

  close(id) {
    const n = this.shown.get(id);
    if (!n) return;
    this.shown.delete(id);
    this.safe(() => n.close()); // unter Windows auch aus dem Infocenter
  }

  safe(fn, fallback) {
    try {
      return fn();
    } catch {
      return fallback;
    }
  }
}

module.exports = { SystemNotifier, KEEP, POSTER_WAIT_MS, ICON_SIDE, posterIcon };
