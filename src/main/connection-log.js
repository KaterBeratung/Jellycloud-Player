'use strict';
/**
 * Verbindungsprotokoll (seit 1.2.62, Apple Build 115.9, Entscheidung E4 in Plan-Apple-B115.md): jede Adresse, die die Anmeldung beim Pruefen eines
 * Servers versucht, steht mit Grund darin ("Adressprüfung: https://… – Verbindung abgelehnt (Code ERR_CONNECTION_REFUSED)"), dazu jeder Wechsel
 * zwischen den beiden Adressen eines Profils. Apple schreibt dasselbe in sein Adminlog; Windows hat keins, daher eine Datei neben dem
 * Wiedergabe-Protokoll: logs\verbindung.log, die vorige heisst verbindung-vorher.log, sobald die laufende MAX_BYTES erreicht.
 * - Die Adressen stehen darin (darum geht es), Zugangsdaten nie: Benutzer, Kennwort, Abfrage und Anker der Adresse laesst schon die Pruefung weg
 *   (src/shared/jellyfin.js tracedUrl); Tokens kennt dieses Protokoll nicht. Nichts geht an den Server oder ins Netz.
 * - Aufbewahrung wie das Wiedergabe-Protokoll (dieselbe Frist der Einstellungen, src/main/playback-log.js).
 */
const fs = require('node:fs');
const path = require('node:path');
const { retentionDays, RETENTION_STANDARD } = require('./playback-log');

const FILE = 'verbindung.log';
const PREVIOUS = 'verbindung-vorher.log';
/** Hoechstens so gross wird die laufende Datei; danach beginnt eine neue (die vorige bleibt als "vorher"). */
const MAX_BYTES = 256 * 1024;

class ConnectionLog {
  /**
   * @param {string|null} dir Ordner der Protokolle (null: nichts schreiben)
   * @param {{ days?: () => unknown, now?: () => number }} [o] Frist der Aufbewahrung (bei jedem Aufraeumen gelesen) und Uhr (Tests stellen beide)
   */
  constructor(dir, { days = () => RETENTION_STANDARD, now = Date.now } = {}) {
    this.dir = dir;
    this.file = dir ? path.join(dir, FILE) : null;
    this.days = days;
    this.now = now;
  }

  /** Loescht Protokolle, die laenger als die Frist nicht mehr geschrieben wurden. Protokolle aus der Zukunft (verstellte Uhr) bleiben. */
  prune() {
    if (!this.dir) return;
    const cutoff = this.now() - retentionDays(this.days()) * 86_400_000;
    for (const name of [FILE, PREVIOUS]) {
      try {
        const file = path.join(this.dir, name);
        if (fs.statSync(file).mtimeMs < cutoff) fs.unlinkSync(file);
      } catch {
        /* fehlt oder gesperrt: beim naechsten Mal */
      }
    }
  }

  /** Eine Zeile mit Datum und Uhrzeit (UTC). Ein Schreibfehler stoert nie die Verbindung. */
  note(text) {
    if (!this.file) return;
    try {
      fs.mkdirSync(this.dir, { recursive: true });
      let size = 0;
      try {
        size = fs.statSync(this.file).size;
      } catch {
        size = 0;
      }
      if (size >= MAX_BYTES) fs.renameSync(this.file, path.join(this.dir, PREVIOUS));
      fs.appendFileSync(this.file, `${new Date(this.now()).toISOString()} ${String(text ?? '').replace(/[\r\n]+/g, ' ')}\n`);
    } catch {
      /* Protokoll ist Beiwerk */
    }
  }
}

module.exports = { ConnectionLog, MAX_BYTES, FILE, PREVIOUS };
