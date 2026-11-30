'use strict';
/**
 * Wiedergabe-Protokoll (seit 1.2.34): haelt fest, wie eine Wiedergabe verlaeuft und vor allem warum sie endet (Dateiende, Steuerkanal, Fehler, Schliessen),
 * dazu Warnungen und Fehler von mpv. Anlass: "Wiedergabe stoppt nach rund 30 Sekunden" liess sich mit den Protokollen des Servers allein nicht klaeren.
 * - Je Wiedergabe eine Datei im Datenordner: logs\wiedergabe.log; die vorige heisst danach wiedergabe-vorher.log. Nichts geht an den Server oder ins Netz.
 * - Geschwaerzt: Adressen (Server, Segmente) werden zu "<server>", Zugangsdaten in Adressen (api_key, ApiKey, Token ...) zu "***". Titel und Namen stehen nicht
 *   darin, nur Art und Laufzeit des Eintrags.
 * - Meldungen von mpv: gleiche Meldungen hintereinander stehen einmal mit "(n× wiederholt)" (ein fehlendes Segment erzeugt Hunderte je Sekunde), und
 *   hoechstens MAX_LINES Zeilen von mpv je Wiedergabe. Ereignisse des Players (Start, Dateiende, Neuladen, Ende mit Grund) stehen immer darin.
 */
const fs = require('node:fs');
const path = require('node:path');

const MAX_LINES = 2000;

/** Adressen und Zugangsdaten aus einem Text entfernen. */
function redact(text) {
  return String(text ?? '')
    .replace(/([?&](?:api_?key|x-emby-token|access_?token|token)=)[^&\s"']+/gi, '$1***')
    .replace(/(Token=\\?")[^"\\]+/gi, '$1***')
    .replace(/\b[a-z][a-z0-9+.-]*:\/\/[^\s"'/?#]+/gi, '<server>');
}

class PlaybackLog {
  /** @param {string|null} dir Ordner der Protokolle (null: nichts schreiben, etwa in Tests ohne Datenordner) */
  constructor(dir) {
    this.dir = dir;
    this.file = dir ? path.join(dir, 'wiedergabe.log') : null;
    this.t0 = 0;
    this.lines = 0; // Zeilen von mpv in dieser Wiedergabe
    this.recent = []; // die letzten verschiedenen Meldungen von mpv (Fehler kommen oft im Kreis: Anfrage, Fehler, Wiederholung)
    this.repeats = 0; // wie oft seit der letzten geschriebenen Zeile eine davon wiederkam
  }

  /** Neue Wiedergabe: die letzte Datei wird zu "vorher", eine neue beginnt mit den Kopfzeilen. */
  begin(fields) {
    if (!this.file) return;
    try {
      fs.mkdirSync(this.dir, { recursive: true });
      if (fs.existsSync(this.file)) fs.renameSync(this.file, path.join(this.dir, 'wiedergabe-vorher.log'));
      this.t0 = Date.now();
      this.lines = 0;
      this.recent = [];
      this.repeats = 0;
      fs.writeFileSync(this.file, `Jellycloud Player, Wiedergabe-Protokoll, begonnen ${new Date(this.t0).toISOString()}\n`);
      this.note('start', fields);
    } catch {
      this.t0 = 0;
    }
  }

  /** Ein Ereignis mit Zeit seit dem Beginn (Sekunden). Ereignis "mpv": Meldung von mpv (zusammengefasst und begrenzt, siehe oben). */
  note(event, fields) {
    if (!this.file || !this.t0) return;
    const body = fields === undefined ? '' : ` ${typeof fields === 'string' ? fields : JSON.stringify(fields)}`;
    if (event === 'mpv') {
      if (this.recent.includes(body)) {
        this.repeats += 1;
        return;
      }
      this._flushRepeats();
      this.recent.push(body);
      if (this.recent.length > 4) this.recent.shift();
      if (this.lines >= MAX_LINES) return;
      this.lines += 1;
      if (this.lines === MAX_LINES) return this._write('(weitere Meldungen von mpv weggelassen)');
    } else this._flushRepeats();
    this._write(`${event}${redact(body)}`);
  }

  _flushRepeats() {
    if (this.repeats > 0 && this.lines < MAX_LINES) this._write(`mpv (die Meldungen davor ${this.repeats}× wiederholt)`);
    this.repeats = 0;
  }

  _write(text) {
    const t = ((Date.now() - this.t0) / 1000).toFixed(1).padStart(7);
    try {
      fs.appendFileSync(this.file, `${t}s ${text}\n`);
    } catch {
      /* Protokoll ist Beiwerk: ein Schreibfehler stoert die Wiedergabe nie */
    }
  }
}

module.exports = { PlaybackLog, redact, MAX_LINES };
