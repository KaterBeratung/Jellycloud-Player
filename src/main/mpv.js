'use strict';

const { EventEmitter } = require('node:events');
const net = require('node:net');
const { spawn } = require('node:child_process');
const { text } = require('../shared/app-language');
const { askAgain } = require('./ask-again');

// Immer beobachtet: aendert sich selten oder wird dauernd gebraucht. Was zugleich neu ist, meldet mpv in dieser Reihenfolge, und die ersten drei brauchen sie:
// ob am Ende noch Pause ist (player.js, _onEof), und ob eine Zeit schon zum Ende gehoert (_keepAim).
const OBSERVED = [
  'pause',
  'eof-reached',
  'time-pos',
  'duration',
  'volume',
  'mute',
  'speed',
  'core-idle',
  'seeking',
  'paused-for-cache',
  'track-list',
  'chapter-list',
  'video-params',
  'sub-delay',
  'audio-delay',
  'sub-scale',
  'current-ao',
  'audio-out-params'
];

// Nur fuer die Technik-Info: aendern sich bei jedem Bild bzw. mehrmals pro Sekunde und werden daher nur beobachtet, solange die Info offen ist.
const STATS = [
  'hwdec-current',
  'current-vo',
  'audio-codec-name',
  'video-codec',
  'container-fps',
  'estimated-vf-fps',
  'frame-drop-count',
  'decoder-frame-drop-count',
  'demuxer-cache-time',
  'video-bitrate',
  'audio-bitrate',
  'file-format'
];
const STATS_ID_BASE = 1000;
// Sprung in einem Strom, dessen Liste die Anfaenge der Stuecke nur ungefaehr nennt (seek): so weit darf das Bild hinter der Stelle liegen, so oft holt mpv es
// ein Stueck frueher. Wo das geladene Stueck beginnt, fragt die App zuerst ohne Pause (auf einer schnellen Leitung folgt das Bild sofort), dann in Abstaenden.
const SEEK_LATE_SEC = 0.5;
const SEEK_RETRIES = 2;
const SEEK_EAGER_MS = 400;
const SEEK_POLL_MS = 10;
// So lange (s) wartet mpv auf Daten, bevor es sich neu verbindet: eine Datei liegt beim Server bereit, ein Umwandler rechnet womoeglich noch
const FILE_TIMEOUT_SEC = 10;
const STREAM_TIMEOUT_SEC = 30;
const MAX_REDIRECTS = 16; // so vielen Umleitungen folgt curl bei einer Datei (Vorgabe von mpv)
/** Neue Versuche fuer Untertitel, die nicht ankamen. Mit einem Ende: den Grund nennt mpv nicht, und jede Frage kann den Server die ganze Filmdatei lesen lassen. */
const SUB_WAITS_MS = [3000, 10000, 30000, 60000, 60000];

/**
 * Steuert eine mpv-Instanz ueber die JSON-IPC-Schnittstelle (Named Pipe).
 * Ereignisse: 'property' (name, value), 'file-loaded', 'end-file' ({reason}), 'seek', 'exit' ({code, signal}).
 */
class MpvPlayer extends EventEmitter {
  /**
   * @param {{exe:string, args:string[], pipe:string, spawnPrefix?:string[], connectTimeoutMs?:number}} o
   * `spawnPrefix` erlaubt Tests, ein Node-Skript statt mpv zu starten.
   */
  constructor({ exe, args, pipe, spawnPrefix = [], connectTimeoutMs = 10000, env = process.env }) {
    super();
    this.env = env;
    this.exe = exe;
    this.args = args;
    this.pipe = pipe;
    this.spawnPrefix = spawnPrefix;
    this.connectTimeoutMs = connectTimeoutMs;
    this.proc = null;
    this.sock = null;
    this.buffer = '';
    this.nextId = 1;
    this.pending = new Map();
    this.props = {};
    this.exited = false;
    this.closing = false;
    this.statsOn = false;
    this.loosePieces = 0;
    this._jump = null;
    this._watch = null;
    this.aim = null;
    this._to = null;
    this._times = 0;
    this._unasked = null; // ein Sprung, den die App nicht verlangt hat, bis feststeht, wessen: { before: aim davor } (_keepAim)
    this.entry = null; // Nummer des Eintrags, den mpv gerade laedt oder spielt (load)
    this.on('start-file', (e) => (this.entry = e.playlist_entry_id));
    this.on('seek', () => {
      this.props['eof-reached'] = false; // mpv meldet das nur, wenn es das Ende selbst gemeldet hatte (_askForEnd)
      this._times = this._watch = null;
      this._unasked = this._to === null ? { before: this.aim } : null;
      if (this._unasked) return;
      this.aim = this._to;
      // Schnelle Drucke: hat mpv auf einen Sprung noch nicht geantwortet, beginnt hier erst einer davor, und dieser folgt
      if ([...this.pending.values()].some(({ command }) => command[0] === 'seek')) return;
      this._to = null;
      this._watchLanding();
    });
    this.on('playback-restart', () => (this._times = 0));
  }

  /** Schaltet die haeufig wechselnden Statistik-Eigenschaften (Technik-Info) ein oder aus. */
  observeStats(on) {
    on = !!on;
    if (on === this.statsOn) return;
    this.statsOn = on;
    for (const [i, name] of STATS.entries()) this._write(on ? ['observe_property', STATS_ID_BASE + i, name] : ['unobserve_property', STATS_ID_BASE + i]);
  }

  async start() {
    this.proc = spawn(this.exe, [...this.spawnPrefix, ...this.args], { stdio: ['ignore', 'ignore', 'pipe'], env: this.env });
    this.stderrTail = '';
    this.proc.stderr?.on('data', (d) => {
      this.stderrTail = (this.stderrTail + d.toString()).slice(-2000);
    });
    // Laesst sich das Programm gar nicht starten, meldet Node "error" statt "exit"; den Grund nennt dann start()
    this.proc.on('error', (e) => {
      if (this.proc.pid !== undefined) return; // es liess sich nur nicht beenden
      this.startError = e.message;
      this.exited = true;
    });
    this.proc.on('exit', (code, signal) => {
      this.exited = true;
      this._failPending(new Error('mpv wurde beendet'));
      this.emit('exit', { code, signal, stderr: this.stderrTail });
    });
    await this._connect();
    for (const [i, name] of OBSERVED.entries()) this._write(['observe_property', i + 1, name]);
    // Warnungen und Fehler von mpv als Ereignis "log-message" (Wiedergabe-Protokoll, src/main/playback-log.js)
    this._write(['request_log_messages', 'warn']);
    return this;
  }

  _connect() {
    const deadline = Date.now() + this.connectTimeoutMs;
    return new Promise((resolve, reject) => {
      const attempt = () => {
        if (this.exited) {
          const why = this.startError ?? (this.stderrTail.trim() || text('es hat sich sofort beendet', 'it quit right away'));
          return reject(new Error(text(`mpv lässt sich nicht starten: ${why}`, `mpv couldn’t be started: ${why}`)));
        }
        if (Date.now() > deadline) return reject(new Error(text('mpv antwortet nicht (Zeitüberschreitung)', 'mpv doesn’t answer (timed out)')));
        const sock = net.connect(this.pipe);
        sock.once('connect', () => {
          this.sock = sock;
          sock.setEncoding('utf8');
          sock.on('data', (d) => this._onData(d));
          sock.on('close', () => this._failPending(new Error('mpv-IPC getrennt')));
          sock.on('error', () => {});
          resolve();
        });
        sock.once('error', () => {
          sock.destroy();
          setTimeout(attempt, 80);
        });
      };
      attempt();
    });
  }

  _onData(chunk) {
    this.buffer += chunk;
    let nl;
    while ((nl = this.buffer.indexOf('\n')) >= 0) {
      const line = this.buffer.slice(0, nl).trim();
      this.buffer = this.buffer.slice(nl + 1);
      if (!line) continue;
      let msg;
      try {
        msg = JSON.parse(line);
      } catch {
        continue;
      }
      this._onMessage(msg);
    }
  }

  _onMessage(msg) {
    if (msg.request_id !== undefined && this.pending.has(msg.request_id)) {
      const { resolve, reject } = this.pending.get(msg.request_id);
      this.pending.delete(msg.request_id);
      if (msg.error === 'success') resolve(msg.data);
      else reject(new Error(`mpv: ${msg.error}`));
      return;
    }
    if (!msg.event) return;
    if (msg.event === 'property-change') {
      const resumed = msg.name === 'pause' && this.props.pause && !msg.data;
      this.props[msg.name] = msg.data;
      this._keepAim(msg.name, msg.data);
      this.emit('property', msg.name, msg.data);
      if (resumed) this._askForEnd();
    } else if (msg.event === 'end-file') {
      this.emit('end-file', { reason: msg.reason, error: msg.file_error, entry: msg.playlist_entry_id });
    } else {
      this.emit(msg.event, msg);
    }
  }

  /**
   * Haelt aim nach. Ein Sprung, den die App nicht verlangt hat, kommt vom Medienfenster von Windows, und vor "playback-restart" nennt die Zeit sein Ziel. Oder
   * mpv springt selbst, weil vom Ziel davor nichts kam: auf das letzte Bild, das es findet, und das meldet es sofort als Ende. Dann bleibt es bei jenem Ziel.
   * Selten kommen beide Meldungen erst nach "playback-restart", die Zeit zuerst (nachgemessen mit diesem mpv: was es gerade neu abfragt, ueberspringt es).
   */
  _keepAim(name, value) {
    const jump = this._unasked;
    if (name === 'eof-reached' && value && jump) {
      this.aim = jump.before;
      this._unasked = null;
    }
    if (name !== 'time-pos') return;
    if (jump && typeof value === 'number') {
      this.aim = value;
      if (this._times === null) this._unasked = null;
    }
    // Als laufend gilt der Film mit der zweiten Zeit nach "playback-restart": eine meldet mpv auch fuer das letzte Bild
    if (this._times !== null && ++this._times > 1) this.aim = this._unasked = null;
  }

  /**
   * "Weiter": kam das Ende erst in der Pause (dorthin gesprungen, dort neu geladen), meldet mpv es auch jetzt nicht. Fuer Beobachter sieht es nur bei einem
   * Sprung nach, beim Bild danach und wenn es zu spielen beginnt oder aufhoert (nachgemessen mit diesem mpv, sobald die Datei Ton hat). Also fragen.
   */
  async _askForEnd() {
    const ended = await this.getProperty('eof-reached').catch(() => false);
    if (ended && this._to === null && !this.props['eof-reached']) this._onMessage({ event: 'property-change', name: 'eof-reached', data: true });
  }

  _write(command, options) {
    if (!this.sock || this.sock.destroyed) return false;
    this.sock.write(`${JSON.stringify({ command, ...options })}\n`);
    return true;
  }

  _failPending(err) {
    for (const { reject } of this.pending.values()) reject(err);
    this.pending.clear();
  }

  /** Sendet einen Befehl, z.B. command('seek', 30, 'absolute'). */
  command(...command) {
    return this._send(command);
  }

  /**
   * Wie command, aber mpv nimmt inzwischen weitere Befehle an. Einen Untertitel zu laden dauert so lange, wie der Server dafuer braucht, und hielte sonst
   * alles auf, was danach kommt (gemessen mit diesem mpv: die Pause wirkte 3 s nach dem Druck statt sofort).
   */
  commandAsync(...command) {
    return this._send(command, { async: true });
  }

  _send(command, options) {
    return new Promise((resolve, reject) => {
      const id = this.nextId++;
      this.pending.set(id, { resolve, reject, command });
      if (!this._write(command, { ...options, request_id: id })) {
        this.pending.delete(id);
        reject(new Error('mpv nicht verbunden'));
        return;
      }
      if (options?.async) return; // dauert so lange wie der Server; mpv antwortet immer (auch wenn es aufgibt), und mit mpv enden offene Befehle (_failPending)
      setTimeout(() => {
        if (this.pending.has(id)) {
          this.pending.delete(id);
          reject(new Error(`mpv: Zeitüberschreitung bei ${command[0]}`));
        }
      }, 15000).unref?.();
    });
  }

  setProperty(name, value) {
    return this.command('set_property', name, value);
  }

  getProperty(name) {
    return this.command('get_property', name);
  }

  /** Letzter bekannter Wert einer beobachteten Eigenschaft. */
  prop(name) {
    return this.props[name];
  }

  /**
   * Laedt eine Datei. Startposition und Header werden vorher als Optionen gesetzt.
   * aid, sid: Nummern der Spuren in dieser Datei. Sie gehen mit dem Befehl mit und gelten nur fuer sie. Vorher gesetzt, sucht mpv sie in der Datei, die noch
   * laeuft; gibt es sie dort nicht, bleibt die neue stumm (nachgemessen mit diesem mpv).
   * atPiece: mit dem ersten Bild des HLS-Stuecks beginnen, in dem start liegt. Sonst laedt und dekodiert mpv vom Anfang des Stuecks bis genau zu dieser
   * Stelle, bevor es etwas zeigt (bei 6 s Film mit 11 Mbit/s auf einer Leitung mit 20 Mbit/s 6,8 statt 2,7 s bis zum ersten Bild). Danach sind Spruenge
   * wieder genau.
   * loosePieces: Laenge der Stuecke (Sekunden), wenn ihre Anfaenge in der Liste nur ungefaehr stimmen (transcode-rules.js), sonst 0; siehe seek.
   * bridge: eine Datei direkt vom Server. Dann liest FFmpeg selbst statt des curl in mpv: reisst die Verbindung ab, verbindet es sich mit wachsendem Abstand neu
   * (mpv-args.js) und liest an derselben Stelle weiter; solange laeuft der Puffer. curl gibt nach fuenf Versuchen in wenigen Millisekunden auf, und das Bild
   * steht, sobald der Puffer leer ist (gemessen mit diesem mpv). Beim Strom des Umwandlers bleibt curl: FFmpeg ueberspraenge dort nach einem laengeren Ausfall
   * Stuecke des Films.
   * hls: url ist die Liste des Umwandlers. Nur ihr folgt mpv zu weiteren Adressen: was eine Datei ist, erkennt es am Inhalt, und eine Film.mkv, in der in
   * Wahrheit eine Liste steht (ein gefaelschter Download), bekam mit jeder Adresse darin auch das Token (gemessen mit diesem mpv). So laesst sie sich nicht
   * oeffnen, und der Player bittet den Server darum. Leitet der Server die Liste selbst um, laeuft sie nicht: an die Stuecke darin ginge das Token mit.
   * matroska: der Server haelt die Datei dafuer. Dann liest mpv sie nur so, und Kapitel mit eigener Reihenfolge gelten: die sind fuer mpv auch ein Verweis.
   * Ergebnis: die Nummer, unter der mpv diesen Eintrag fuehrt; "end-file" nennt sie (entry). Ein mpv, das keine kennt, liefert undefined.
   */
  async load({ url, headers = [], start = 0, atPiece = false, loosePieces = 0, bridge = false, hls = false, matroska = false, aid = null, sid = null, externalSubs = [], title = '' }) {
    // Die Pipe arbeitet in Reihenfolge: die Optionen muessen nicht einzeln abgewartet werden (spart fuenf Hin- und Rueckwege).
    this._externalSubs = externalSubs;
    this.loosePieces = loosePieces;
    this._jump = this._watch = null;
    this.aim = start;
    this._to = this._times = this._unasked = null;
    const answers = await Promise.all([
      this.setProperty('curl-enabled', !bridge).catch(() => {}), // ein mpv ohne curl kennt das nicht und liest immer mit FFmpeg
      this.setProperty('curl-max-redirects', hls ? 0 : MAX_REDIRECTS).catch(() => {}),
      this.setProperty('network-timeout', bridge ? FILE_TIMEOUT_SEC : STREAM_TIMEOUT_SEC),
      this.setProperty('http-header-fields', headers),
      this.setProperty('start', start > 0 ? String(start) : 'none'),
      this.setProperty('hr-seek', atPiece ? 'no' : 'default'),
      this.setProperty('hr-seek-demuxer-offset', 0),
      this.setProperty('force-media-title', title || ''),
      this.command('loadfile', url, 'replace', -1, { aid: String(aid ?? 'auto'), sid: String(sid ?? 'no'), 'access-references': hls || matroska ? 'yes' : 'no', ...(matroska ? { demuxer: 'mkv' } : {}) })
    ]);
    if (atPiece) this.once('playback-restart', () => this.setProperty('hr-seek', 'default').catch(() => {}));
    return answers.at(-1)?.playlist_entry_id;
  }

  /**
   * Springt genau zu dieser Stelle (Sekunden). Bei loosePieces beginnt das Stueck, das die Liste dafuer nennt, womoeglich erst hinter ihr; mpv zeigte den Film
   * dann von dort an. Wo es beginnt, weiss mpv mit den ersten Daten, lange vor dem ersten Bild: _watchLanding laesst es dann gleich ein Stueck frueher
   * laden (hr-seek-demuxer-offset) und ungesehen bis zur Stelle dekodieren.
   * aim nennt das Ziel, sobald mpv den Sprung beginnt (auch einen des Medienfensters von Windows), und nach dem Laden die Anfangsstelle, bis der Film von dort
   * laeuft; sonst null. Ist der Server gerade weg, springt mpv von sich aus auf das letzte Bild, das es findet, und meldet das Ende; nur am Ziel ist zu
   * erkennen, dass es keins ist (player.js).
   */
  async seek(to) {
    this._to = Math.max(0, Math.min(to, this.prop('duration') || to));
    if (this.loosePieces) {
      this._jump = { to, back: 0 };
      this._watch = null;
      this.setProperty('hr-seek-demuxer-offset', 0).catch(() => {});
    }
    return this.commandAsync('seek', to, 'absolute'); // so steht die Antwort in der Reihe der Ereignisse: nach dem vorigen Sprung, vor diesem (gemessen mit diesem mpv)
  }

  /**
   * Springt um so viele Sekunden, ebenso genau; ein zweiter Druck zaehlt vom Ziel des ersten. Bis 1.2.127 lief das ueber den relativen Sprung von mpv, und der
   * endet am naechsten Schluesselbild: x264 und x265 setzen oft nur alle zehn Sekunden eins, aus zehn Sekunden wurden so bis zu zwanzig.
   */
  seekBy(by) {
    return this.seek(Math.max(0, (this._to ?? this.aim ?? this.prop('time-pos') ?? 0) + by));
  }

  /** mpv hat einen Sprung begonnen: beginnt, was es dafuer laedt, hinter der Stelle? Dann noch einmal, ein Stueck frueher. Ein neuer Sprung loest ihn ab. */
  async _watchLanding() {
    const jump = this._jump;
    const watch = (this._watch = {});
    const ask = (name) => this.getProperty(name).catch(() => null);
    const since = Date.now();
    while (jump && this._watch === watch && !this.exited) {
      const [cache, seeking, shown] = await Promise.all(['demuxer-cache-state', 'seeking', 'time-pos'].map(ask));
      if (this._watch !== watch) return;
      // Steht das Bild, gilt seine Stelle. Vorher nennt time-pos das Ziel, und es zaehlt der Anfang des Geladenen; was schon im Puffer lag, passt immer
      const buffered = cache?.['seekable-ranges']?.some((r) => r.start <= jump.to && jump.to <= r.end);
      const begins = !seeking || buffered ? shown : Math.abs(shown - jump.to) < 0.001 ? cache?.['reader-pts'] : null;
      if (typeof begins !== 'number') {
        if (Date.now() - since > SEEK_EAGER_MS) await new Promise((r) => setTimeout(r, SEEK_POLL_MS));
        continue;
      }
      this._watch = null;
      if (begins <= jump.to + SEEK_LATE_SEC || jump.back === SEEK_RETRIES) return;
      jump.back += 1;
      this._to = jump.to;
      this.setProperty('hr-seek-demuxer-offset', jump.back * this.loosePieces).catch(() => {});
      this.setProperty('time-pos', jump.to).catch(() => {}); // anders als der Befehl "seek" wartet das nicht auf das Bild des laufenden Sprungs
    }
  }

  /**
   * Nach `file-loaded` aufrufen: laufen die Spuren, die laufen sollen? Hat der Nutzer in einer Datei davor gewaehlt und hat diese andere Spuren, verwirft mpv
   * beide Nummern und nimmt je die erste. wanted() nennt sie wie bei load ({ aid, sid }), null: es ist schon etwas anderes geladen; gefragt wird erst zum
   * Schluss, solange kann der Nutzer anders gewaehlt haben. Gesetzt wird nur, was abweicht: jedes Setzen gilt mpv als neue Wahl. Kennt die Datei die Nummer
   * nicht, bleibt der Ton, den mpv selbst gewaehlt hat (sie zu setzen machte ihn stumm), und es laeuft kein Untertitel.
   */
  async selectTracks(wanted) {
    const [tracks, ...running] = await Promise.all(['track-list', 'aid', 'sid'].map((name) => this.getProperty(name).catch(() => null)));
    const [aid, sid] = running.map((id) => (Number.isInteger(id) ? id : null));
    const want = wanted();
    if (!want) return;
    const has = (type, id) => !!tracks?.some((t) => t.type === type && t.id === id);
    const set = (name, id) => this.setProperty(name, id).catch(() => {});
    if (want.aid !== aid && has('audio', want.aid)) await set('aid', want.aid);
    const sub = has('sub', want.sid) ? want.sid : null;
    if (sub !== sid) await set('sid', sub ?? 'no');
  }

  /**
   * Nach `file-loaded` aufrufen: haengt die externen Untertitel nacheinander an, den gewaehlten zuerst (er soll nicht auf die anderen warten).
   * wanted() nennt den Index des Untertitels, der gelten soll; gefragt wird erst, wenn er da ist: solange kann der Nutzer anders gewaehlt haben.
   * Was scheitert, versucht mpv danach noch einige Male (SUB_WAITS_MS): zieht der Server einen Untertitel erst aus einer grossen Datei heraus, gibt ein Proxy davor
   * oft nach einer Minute auf (504), und beim naechsten Versuch liegt er bereit. Sobald eine andere Datei geladen wird, ist Schluss.
   * Auch ein Untertitel kann in Wahrheit eine Liste sein (load, hls): der Film ist offen, ab jetzt folgt mpv keinem Verweis mehr.
   */
  async attachExternalSubs(wanted = () => null) {
    const subs = this._externalSubs ?? [];
    const current = () => this._externalSubs === subs && !this.exited;
    if (subs.length && current()) this.setProperty('access-references', 'no').catch(() => {});
    let missing = subs;
    const attachMissing = async () => {
      const first = wanted();
      for (const s of [...missing].sort((a, b) => (b.index === first) - (a.index === first))) {
        const added = await this.commandAsync('sub-add', s.url, 'auto', s.title, s.lang || 'und').then(() => true, () => false);
        if (!current()) return;
        if (!added) continue;
        missing = missing.filter((other) => other !== s);
        const tracks = await this.getProperty('track-list').catch(() => null);
        const track = tracks?.find((t) => t['external-filename'] === s.url);
        if (track && current() && wanted() === s.index) await this.setProperty('sid', track.id).catch(() => {});
      }
      if (missing.length) throw new Error('Untertitel fehlen noch');
    };
    if (current()) await askAgain(attachMissing, { waits: SUB_WAITS_MS, again: () => true, wanted: current }).catch(() => {});
  }

  _waitExit(ms) {
    return new Promise((resolve) => {
      if (this.exited || !this.proc) return resolve(true);
      const done = (ok) => {
        clearTimeout(t);
        this.proc?.off('exit', onExit);
        resolve(ok);
      };
      const onExit = () => done(true);
      const t = setTimeout(() => done(false), ms);
      this.proc.once('exit', onExit);
    });
  }

  /**
   * Beendet mpv schnell: "quit" ohne auf die Antwort zu warten (mpv antwortet beim Beenden oft nicht mehr),
   * nach kurzer Frist hart beenden. Mit dem Prozess verschwindet auch sein Videofenster.
   */
  async quit() {
    if (this.exited || this.closing) return;
    this.closing = true;
    this._write(['quit']);
    if (!(await this._waitExit(700))) {
      try {
        this.proc?.kill();
      } catch {
        /* ignorieren */
      }
      await this._waitExit(1500);
    }
    this.sock?.destroy();
  }
}

module.exports = { MpvPlayer, OBSERVED, STATS };
