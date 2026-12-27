'use strict';
/**
 * Wiedergabe-Protokoll (seit 1.2.34): haelt fest, wie eine Wiedergabe verlaeuft und vor allem warum sie endet (Dateiende, Steuerkanal, Fehler, Schliessen),
 * dazu Warnungen und Fehler von mpv. Anlass: "Wiedergabe stoppt nach rund 30 Sekunden" liess sich mit den Protokollen des Servers allein nicht klaeren.
 * - Je Wiedergabe eine Datei im Datenordner: logs\wiedergabe.log; die vorige heisst danach wiedergabe-vorher.log. Nichts geht an den Server oder ins Netz.
 * - Geschwaerzt: Adressen (Server, Segmente) werden zu "<server>", auch der blosse Name des Servers und IP-Adressen in Fehlermeldungen; Zugangsdaten in Adressen
 *   (api_key, ApiKey, Token ...) zu "***". Titel und Namen stehen nicht darin, nur Art und Laufzeit des Eintrags.
 * - Meldungen von mpv: gleiche Meldungen hintereinander stehen einmal mit "(n× wiederholt)" (ein fehlendes Segment erzeugt Hunderte je Sekunde), und
 *   hoechstens MAX_LINES Zeilen von mpv je Wiedergabe. Ereignisse des Players (Start, Dateiende, Neuladen, Ende mit Grund) stehen immer darin.
 * - Aufbewahrung (seit 1.2.45, wie LogRetention der Apple-App, Build 111): Protokolle, die laenger als die gewaehlte Frist (1, 7, 14 oder 30 Tage,
 *   Standard 7) nicht mehr geschrieben wurden, loescht die App beim Start, vor jeder Wiedergabe, beim Zeigen und beim Aendern der Frist.
 */
const fs = require('node:fs');
const path = require('node:path');

const MAX_LINES = 2000;
const FILES = ['wiedergabe.log', 'wiedergabe-vorher.log'];
const RETENTION_DAYS = [1, 7, 14, 30];
const RETENTION_STANDARD = 7;

/** Die gewaehlte Frist in Tagen; ein fehlender oder unbekannter Wert ist der Standard. */
function retentionDays(v) {
  return RETENTION_DAYS.includes(v) ? v : RETENTION_STANDARD;
}

const PORT = '(?::\\d{1,5})?';
const IP_ADDRESS = new RegExp(`(?<![\\w.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\w.])${PORT}|\\[?\\b[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*(?:(?::[0-9a-f]{1,4}){7}|::[0-9a-f:]*)\\]?${PORT}`, 'gi');

/** Name des Servers aus seiner Adresse; null ohne (gueltige) Adresse. */
function hostOf(address) {
  try {
    return new URL(address).hostname;
  } catch {
    return null;
  }
}

/** Adressen und Zugangsdaten aus einem Text entfernen. hosts: Namen des Servers, so stehen sie auch ohne "https://" da ("Could not resolve host: ..."). */
function redact(text, hosts = []) {
  let out = String(text ?? '')
    .replace(/([?&](?:api_?key|x-emby-token|access_?token|token)=)[^&\s"']+/gi, '$1***')
    .replace(/(Token=\\?")[^"\\]+/gi, '$1***')
    .replace(/("accessToken\\?":\s*\\?")[^"\\]+/gi, '$1***') // eine Nachricht an den Chromecast (google-cast.js)
    .replace(/\b[a-z][a-z0-9+.-]*:\/\/[^\s"'/?#]+/gi, '<server>')
    .replace(IP_ADDRESS, '<server>');
  for (const host of hosts) out = out.replace(new RegExp(`(?<![\\w.<-])${host.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?![\\w>-])${PORT}`, 'gi'), '<server>');
  return out;
}

class PlaybackLog {
  /**
   * @param {string|null} dir Ordner der Protokolle (null: nichts schreiben, etwa in Tests ohne Datenordner)
   * @param {{ days?: () => unknown, now?: () => number, server?: () => string|null|undefined }} [o] Frist der Aufbewahrung (gelesen bei jedem Aufraeumen),
   * Uhr (Tests stellen beide) und die Adresse des Servers, deren Name nicht im Protokoll stehen soll
   */
  constructor(dir, { days = () => RETENTION_STANDARD, now = Date.now, server = () => null } = {}) {
    this.dir = dir;
    this.file = dir ? path.join(dir, 'wiedergabe.log') : null;
    this.days = days;
    this.now = now;
    this.server = server;
    this.hosts = new Set(); // Namen des Servers seit dem Start der App: wechselt sie auf die andere Adresse, nennt mpv die erste womoeglich noch
    this.t0 = 0;
    this.lines = 0; // Zeilen von mpv in dieser Wiedergabe
    this.recent = []; // die letzten verschiedenen Meldungen von mpv (Fehler kommen oft im Kreis: Anfrage, Fehler, Wiederholung)
    this.repeats = 0; // wie oft seit der letzten geschriebenen Zeile eine davon wiederkam
  }

  /** Loescht Protokolle, die laenger als die Frist nicht mehr geschrieben wurden; die laufende Wiedergabe bleibt. Protokolle aus der Zukunft (verstellte Uhr) bleiben. */
  prune() {
    if (!this.dir) return;
    const cutoff = this.now() - retentionDays(this.days()) * 86_400_000;
    for (const name of FILES) {
      const file = path.join(this.dir, name);
      if (this.t0 && file === this.file) continue;
      try {
        if (fs.statSync(file).mtimeMs < cutoff) fs.unlinkSync(file);
      } catch {
        /* fehlt oder gesperrt: beim naechsten Mal */
      }
    }
  }

  /** Neue Wiedergabe: Altes faellt weg (Frist), die letzte Datei wird zu "vorher", eine neue beginnt mit den Kopfzeilen. */
  begin(fields) {
    if (!this.file) return;
    this.t0 = 0;
    this.prune();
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
    const host = hostOf(this.server());
    if (host) this.hosts.add(host);
    this._write(`${event}${redact(body, this.hosts)}`);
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

module.exports = { PlaybackLog, redact, retentionDays, MAX_LINES, RETENTION_DAYS, RETENTION_STANDARD };
