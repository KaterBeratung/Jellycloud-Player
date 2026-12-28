'use strict';

/**
 * Uebertragen auf einen Chromecast unter Windows (Plan-Chromecast.md): Verbindung, Laden, Folgen, Befehle und Ende. Es spielt der Empfaenger des Jellyfin-
 * Projekts; diese App sagt ihm nur, was. Die Regeln (Nachrichten, Medienstand, Adressen) stehen in src/shared/google-cast.js, Suche und Protokoll in
 * google-cast-discovery.js und google-cast-channel.js. Der Player bleibt davon unberuehrt: main.js zweigt jeden Start hierher ab, solange ein Geraet verbunden
 * ist (takes).
 *
 * Eine Verbindung (link) und ein Titel darauf (run) sind je ein eigenes Objekt mit allem, was dazugehoert. Wer auf etwas gewartet hat, prueft danach, ob seines
 * noch gilt (alive): Antworten ueberholter Versuche aendern so nie den Stand eines neueren. Den alten Medienstand vom neuen trennt seine Nummer (mediaSessionId).
 *
 * Was die App nie tut: von selbst "Beenden" senden. Schliesst sie oder schlaeft der Rechner, spielt der Fernseher weiter; beim naechsten Start schliesst sie sich
 * derselben Sitzung wieder an.
 */
const { EventEmitter } = require('node:events');
const { ticksToSeconds, secondsToTicks } = require('./jellyfin');
const { followingEpisodes } = require('./episode-list');
const { serverTracks } = require('./player-tracks');
const { askWhile, sideWaits } = require('./ask-again');
const Rules = require('../shared/google-cast');
const Bitrate = require('../shared/bitrate');
const Addresses = require('../shared/server-addresses');
const MovieParts = require('../shared/movie-parts');
const TrackWish = require('../shared/track-wish');
const { entryOf } = require('../shared/media');

const { NS } = Rules;
const TIMINGS = {
  launch: 30000, // so lange darf der Empfaenger zum Starten brauchen,
  consent: 120000, // und so lange, wenn der Fernseher erst jemanden fragt
  silence: 10000, // so lange ohne neuen Medienstand: hat der Server etwas von ihm gehoert?
  load: 60000, // wenn ja, hoechstens so lange
  confirm: 3000, // so lange gilt ein Befehl in der Anzeige, ohne dass das Geraet ihn bestaetigt
  between: 20000, // so lange zwischen zwei Titeln der Warteschlange
  grace: 2000, // angehalten, ohne dass diese App es wollte: folgt gleich etwas anderes?
  stop: 1500, // so lange wartet "Beenden", bis der Empfaenger angehalten hat,
  report: 1000, // und danach so lange, bis er dem Server die Stelle gemeldet hat
  answer: 3000, // eine Antwort, ohne die es auch weitergeht
  poll: 10000, // so oft fragt die App nach der Stelle (die Anzeige zaehlt hoechstens 12 s allein weiter)
  seek: 400,
  volume: 100, // beim Ziehen geht in diesem Takt nur der letzte Wert hinaus
  retries: [0, 1000, 2000, 5000, 10000, 20000],
  retry: 30000,
  giveUp: 300000,
  patience: 10000, // statt giveUp, solange ein Titel auf die Verbindung wartet
  again: sideWaits, // so wartet die App, bis sie den eigenen Server zu dem, was laeuft, noch einmal fragt
  remember: 12 * 3600 * 1000
};

/** Die Verbindung oder der Titel gilt nicht mehr (abgebrochen, ueberholt): kein Fehler. */
class Cancelled extends Error {}
const failure = (code) => Object.assign(new Error(code), { code });
/** Fehler von Kanal und Empfaenger in der Sprache des Zustands. */
const CODES = { UNTRUSTED: 'untrusted', CLOCK: 'clock', REFUSED: 'refused', LAUNCH: 'launch' };

const isIdle = (media) => !media || media.phase === 'idle';
/** Dort laeuft etwas, das nicht diese App gestartet hat. */
const isForeign = (link) => !link.run && !isIdle(link.media);
/** Kann die App dort gleich etwas abspielen, ohne zu warten oder zu fragen? */
const isReady = (link) => link.phase === 'on' && !link.arriving && !isForeign(link);
/** Der Start, zu dem gehoert, was dort steht: der Titel ist dabei, der Medienstand juenger, und diese App hat ihn geladen. */
const startOf = ({ sent, media }) => sent.findLast((r) => r.ids.includes(media?.itemId) && media.id > r.after && Rules.isLoadedBy(media, r.who.token));
/** Was das Geraet zuletzt von dieser App bekam: solange sie den naechsten Titel erst holt, der davor. Leer, wenn dort nichts von ihr laufen soll. */
const sentRun = (link) => link.run && (startOf(link) ?? (link.sent.includes(link.run) ? link.run : null));
const alive = (link, run = link.run) => {
  if (link.closed || link.run !== run) throw new Cancelled();
};
/**
 * Was ein Titel dem naechsten mitgibt oder sich selbst auf einem anderen Geraet (TrackWish.choose, wie _tracksOf im Player). Kennt die App seine Spuren noch
 * nicht, geht weiter, was er selbst mitbekam.
 */
const tracksOf = ({ itemId, source, version, choice, audioIdx, subIdx, unreadable, req }) => (source ? { itemId, source, version, choice, audioIdx, subIdx, unreadable } : req.from);
/** Was eine Spur ausmacht (TrackWish) und wie sie im Menue heisst: mehr merkt sich die App nicht, vor allem keine Adressen. */
const TRACK_FIELDS = [
  'Index', 'Type', 'Language', 'Title', 'DisplayTitle', 'Codec', 'Channels', 'AudioSpatialFormat', 'IsForced', 'IsExternal', 'IsDefault', 'IsHearingImpaired', 'IsTextSubtitleStream'
];
/** Die Fassung, wie das Geraet sie beim Laden bekam (_note): es zaehlt ihre Spuren bis zuletzt so, auch wenn der Server sie inzwischen anders zaehlt. */
const loadedAs = ({ Id, MediaStreams, DefaultAudioStreamIndex = null, DefaultSubtitleStreamIndex = null }) => ({
  Id, DefaultAudioStreamIndex, DefaultSubtitleStreamIndex,
  MediaStreams: MediaStreams.filter((s) => s.Type === 'Audio' || s.Type === 'Subtitle').map((s) => Object.fromEntries(TRACK_FIELDS.filter((k) => s[k] != null).map((k) => [k, s[k]])))
});
/** Der frische Eintrag mit dieser Fassung (loaded). */
const asLoaded = (item, loaded) => (loaded ? { ...item, MediaSources: item.MediaSources?.map((s) => (s.Id === loaded.Id ? { ...s, ...loaded } : s)) } : item);
/** Der Eintrag, wenn die App mehr als seine Kennung hat: zu einer Warteschlange von vorhin kennt sie manchmal nur die (_recognize). */
const known = (item) => (item?.Name ? item : null);
const sameAccount = (a, b) => !!a && !!b && Addresses.sameId(a.userId, b.userId);
const isSame = (a, b) => !!a && JSON.stringify(a) === JSON.stringify(b);

function phaseOf(link) {
  if (!link) return 'off';
  const { run, media, hopes } = link;
  if (link.phase === 'lost' && link.wanted && !run && isIdle(media)) return 'connecting'; // dort lief nichts: fuer den Nutzer beginnt die Verbindung von vorn
  if (link.phase !== 'on') return link.phase;
  if (link.arriving && !isForeign(link)) return 'connecting';
  if (run?.loading || (run && isIdle(media))) return 'loading';
  if (isIdle(media)) return 'ready';
  if (!hopes.paused || media.phase === 'loading') return media.phase;
  return hopes.paused.value ? 'paused' : media.phase === 'paused' ? 'playing' : media.phase;
}

class GoogleCast extends EventEmitter {
  /**
   * @param {object} o
   * @param {() => object|null} o.getClient angemeldeter JellyfinClient
   * @param {() => object} o.getSettings
   * @param {{read:()=>string|null, write:(text:string)=>void}} o.store Ablage (config.js slotIo): Zustimmungen, was zuletzt ging, die letzte Uebertragung; nie ein Token
   * @param {(item:object, source:object, req:object) => object} o.chooseTracks TrackWish.choose mit den Einstellungen
   * @param {() => Promise<object|null>} o.network Heimnetz oder Internet und die Grenze des Servers (Bitrate.planBitrate)
   * @param {{profile:()=>{url:string, alternateUrl:string, serverId:string}|null, resolve:Function, probe:Function}} o.addresses das aktive Profil und was
   *   Rules.addresses braucht
   * @param {import('./google-cast-discovery').CastDiscovery} o.discovery
   * @param {(at:{address:string, port:number}) => import('./google-cast-channel').CastChannel} o.openChannel
   * @param {(text:string) => void} [o.log] nur Befehl, Kennungen und Dauer, nie eine Nachricht im Ganzen: darin steht das Token
   */
  constructor({ getClient, getSettings, store, chooseTracks, network, addresses, discovery, openChannel, log = () => {}, timings = {} }) {
    super();
    Object.assign(this, { getClient, getSettings, store, chooseTracks, network, addresses, discovery, openChannel, log, t: { ...TIMINGS, ...timings } });
    this.link = null;
    this.searching = false;
    this.ask = null;
    this.error = null;
    this.failed = null; // der Titel zu diesem Fehler: { req, rewind, item, run, device, userId }. "Erneut versuchen" und "Hier abspielen" gelten ihm auch ohne Verbindung
    this._seq = 0;
    this._ending = null; // "Beenden" laeuft noch (Promise): erst danach verbindet sich die App neu
    this.memory = { trusted: [], plain: [], worked: {}, last: {} };
    try {
      Object.assign(this.memory, JSON.parse(store.read()));
    } catch {
      /* unlesbar: von vorn */
    }
    discovery.on('devices', () => this._changed());
  }

  // ---------- Zustand ----------

  /** Der Zustand fuer die Oberflaeche (Plan-Chromecast.md, Abschnitt 5). */
  get state() {
    const link = this.link?.silent ? null : this.link;
    const phase = phaseOf(link);
    const { discovery } = this;
    const out = {
      phase, device: link ? { id: link.device.id, name: link.device.name } : null, waiting: !!link?.waiting, mine: true, session: null, canSeek: false, hasNext: false, tracks: null, volume: null,
      searching: this.searching, noNetwork: !!discovery.noNetwork, devices: discovery.devices.map(({ id, name, model, app }) => ({ id, name, model, app: app ?? null })),
      ask: null, error: this.error
    };
    if (this.ask) {
      const { seq, kind, device, title, next } = this.ask;
      out.ask = { seq, kind, device, title, next };
    }
    // Beim Wechsel zu einem anderen Geraet spielt das davor weiter, bis das neue bereit ist: so lange steht noch seines da
    const shown = phase === 'connecting' ? link.before : link;
    if (!shown) return out;
    const { run, media, hopes } = shown;
    const isPaused = phaseOf(shown) === 'paused' || (shown.phase === 'lost' && media?.phase === 'paused');
    // Zwischen zwei Folgen steht schon die naechste da; beim Laden nie noch der Titel davor
    const item = run ? (run.over ? known(run.queue[0]) : run.item ?? (run.loading ? null : Rules.itemOf(media))) : isIdle(media) ? null : shown.guest?.item ?? Rules.itemOf(media);
    return {
      ...out,
      mine: !isForeign(shown),
      session: Rules.sessionOf({ device: shown.device.name, userId: shown.client.userId, item, positionTicks: this._position(shown), isPaused }),
      canSeek: this._canSeek(shown), hasNext: !!run?.upcoming.length, tracks: this._tracks(shown),
      volume: shown.volume && { ...shown.volume, level: hopes.level?.value ?? shown.volume.level, muted: hopes.muted?.value ?? shown.volume.muted }
    };
  }

  _changed() {
    if (this._pushing) return;
    this._pushing = setImmediate(() => {
      this._pushing = null;
      this.emit('state', this.state);
    });
  }

  _position(link, run = link.run) {
    const { media } = link;
    if (run && (run.over || isIdle(media) || run.loading || run !== link.run)) return run.over ? 0 : run.startTicks;
    return isIdle(media) ? 0 : this._deviceAt(link);
  }

  /** Wo das Geraet gerade ist; ein Sprung gilt schon, bevor es ihn bestaetigt. */
  _deviceAt({ media, hopes }) {
    if (!hopes.position) return Rules.positionAt(media);
    const { value, at } = hopes.position;
    return Rules.positionAt({ ...media, positionTicks: value, at });
  }

  _canSeek({ run, media }) {
    return !isIdle(media) && media.phase !== 'loading' && !run?.loading && media.canSeek && (!!run || media.clientSeek);
  }

  _tracks({ run, swap }) {
    if (!run?.source || run.over) return null;
    const { audioIdx } = run;
    const subIdx = swap ? swap.index : run.subIdx;
    const { audio, sub } = serverTracks(run.source.MediaStreams ?? [], audioIdx, subIdx);
    const rows = (list) => list.map(({ id, label, detail }) => ({ index: id, label: [label, detail].filter(Boolean).join(' · ') }));
    return { audio: rows(audio), subtitles: rows(sub), audioIndex: audioIdx, subtitleIndex: subIdx ?? -1, busy: !!swap || run.loading };
  }

  _remember(change) {
    change(this.memory);
    try {
      this.store.write(JSON.stringify(this.memory));
    } catch (e) {
      this.log(`google-cast: nicht gemerkt (${e.code ?? e.message})`);
    }
  }

  /** Was dieses Konto zuletzt uebertragen hat (_note). */
  _lastOf(client) {
    return this.memory.last[client.userId] ?? null;
  }

  /** Das Gemerkte, wenn es zu dieser Verbindung gehoert: ein anderes Geraet oder Profil hat sein eigenes. */
  _noted(link) {
    const last = this._lastOf(link.client);
    return last && last.sessionId === link.app?.sessionId ? last : null;
  }

  _unnote({ userId }) {
    this._remember((m) => delete m.last[userId]);
  }

  /** Getrennt hat der Nutzer: von selbst schliesst sich die App dort nicht wieder an; verbindet er neu, kennt sie ihre Uebertragung noch. */
  _stayAway(link) {
    const last = this._noted(link);
    if (last) this._remember(() => (last.left = true));
  }

  /**
   * missed: der Titel, der deshalb nicht laeuft ({ req, rewind, item, run }). Den aus dem Player (handover) spielt der weiter, er ist nicht verloren. Ein Fehler
   * ohne Titel laesst den davor stehen: die Frage, wie es mit dem weitergeht, ist noch offen.
   */
  _fail(code, link, missed = null) {
    this.log(`google-cast: Fehler ${code}`);
    this._changed();
    if (missed && this._handOn(link, missed, { code, link, isMissed: true })) return;
    const title = missed?.req ? missed : null;
    this.error = { seq: ++this._seq, code, device: link.device.name, title: Rules.titleOf(title?.item), missed: !!title };
    if (title) this.failed = { ...title, late: null, device: link.device, userId: link.client.userId };
  }

  /** Verbindet sich die App gerade mit einem anderen Geraet, geht dort weiter, was auf dem davor (link) nicht mehr laeuft. late: der Grund, der so noch keiner ist. */
  _handOn(link, wanted, late = null) {
    if (this.link?.before !== link) return false;
    if (wanted) this.link.wanted ??= { ...wanted, late };
    return true;
  }

  /** Der Nutzer will doch nicht auf das neue Geraet: dann sagt die App ihm jetzt, warum der Titel auf dem davor nicht mehr laeuft. */
  _tellLate({ wanted }) {
    const late = wanted?.late;
    if (late) this._fail(late.code, late.link, late.isMissed ? wanted : null);
  }

  _forgive() {
    this.error = this.failed = null;
    this._changed();
  }

  /** Eine Frage an den Nutzer; true bei "ja". Eine neue ersetzt die alte, und mit der Verbindung verfaellt sie. Zu dem Geraet, das er gerade verlaesst, kommt keine. */
  _question(link, question) {
    if (this.link?.before === link) return Promise.resolve(false);
    this.ask?.done(false);
    return new Promise((resolve) => {
      const ask = {
        seq: ++this._seq, device: link.device.name, title: null, next: null, ...question, link,
        done: (yes) => {
          if (this.ask === ask) this.ask = null;
          this._changed();
          resolve(yes);
        }
      };
      this.ask = ask;
      this._changed();
    });
  }

  /** Die Frage zu dieser Verbindung ist hinfaellig. */
  _withdraw(link) {
    if (this.ask?.link === link) this.ask.done(false);
  }

  // ---------- Von aussen ----------

  /** Geht dieser Start auf den Fernseher? */
  takes(req) {
    return !!this.link && !this.link.silent && !req?.here;
  }

  /**
   * Spielt einen Titel auf dem verbundenen Geraet, mit derselben Anfrage wie der Player. Fertig, sobald feststeht, was laufen soll; ob es dort anlaeuft, zeigt der
   * Zustand. Wirft nur, wenn schon der eigene Server nicht antwortet. Steht die Verbindung noch nicht, wartet der Start auf sie.
   */
  async play(req) {
    const { link } = this;
    if (isSame(link.wanted?.req, req) || (link.phase === 'on' && link.run?.loading && isSame(link.run.req, req))) return true; // Doppelklick
    const wanted = { req, rewind: true };
    if (isReady(link)) return this._start(link, wanted);
    this._queue(link, wanted);
    return true;
  }

  /** Spielt wanted, sobald es geht: nach dem Verbinden oder der Frage, ob es dort etwas ersetzen darf. */
  _queue(link, wanted) {
    link.wanted = wanted;
    if (link.phase === 'lost') this._reconnect(link);
    else if (link.phase === 'on' && !link.arriving) this._arrived(link).catch(() => {});
    this._changed();
  }

  /**
   * Der Titel aus dem laufenden Player geht auf diesem Geraet weiter: erst verbinden, dann handover() (der Player haelt Stelle und Spuren fest und schliesst),
   * dann dort abspielen. Scheitert das Verbinden oder will jemand den Titel dort nicht ersetzen, bleibt der Player, wie er ist.
   * @param {string} id
   * @param {() => Promise<object|null>} handover
   * @param {string|null} [next] sein Titel, fuer die Frage nach dem Ersetzen
   */
  async takeOver(id, handover, next = null) {
    const { link } = this;
    const wanted = { handover, next };
    if (link?.phase !== 'on' || link.arriving || link.device.id !== id) return this._connect(id, wanted);
    link.wanted = wanted;
    await this._arrived(link).catch(() => {});
    return !link.closed;
  }

  /** Der Player ist zu: was er dort weiterspielen lassen wollte (takeOver), beginnt nicht mehr, und danach fragt auch niemand mehr. Die Verbindung bleibt. */
  dropTakeOver() {
    const { link } = this;
    if (!link?.wanted?.handover) return;
    link.wanted = null;
    if (link.arriving) this._withdraw(link);
    this._changed();
  }

  /** Ein Befehl der Oberflaeche (Plan-Chromecast.md, Abschnitt 5). Nur "here" hat eine Antwort. */
  async command(cmd) {
    const { link } = this;
    switch (cmd?.type) {
      case 'search':
        this.searching = cmd.on === true;
        this.discovery[this.searching ? 'start' : 'stop']();
        this._changed();
        return;
      case 'connect':
        if (typeof cmd.id === 'string') this._connect(cmd.id);
        return;
      case 'answer':
        if (this.ask?.seq === cmd.seq) this.ask.done(cmd.yes === true);
        return;
      case 'here':
        return this._here(cmd.failed === true);
      case 'retry':
        return this._retry();
      default:
    }
    if (!link || link.silent) return;
    const pending = phaseOf(link) === 'connecting' || link.arriving;
    if (pending && ['cancel', 'stop', 'disconnect'].includes(cmd.type)) {
      this._stayAway(link);
      this._leave(link);
      return this._tellLate(link);
    }
    if (cmd.type === 'stop') return this._finish(link);
    if (cmd.type === 'disconnect') return this._detach(link);
    if (link.phase !== 'on' || pending) return;
    const { run, media } = link;
    if (cmd.type === 'volume' || cmd.type === 'mute') return this._setVolume(link, cmd);
    if (isIdle(media) || phaseOf(link) === 'loading') return;
    if (cmd.type === 'pause') this._pause(link, cmd.value);
    else if (cmd.type === 'seek') this._seek(link, secondsToTicks(Number(cmd.to)));
    else if (cmd.type === 'skip') this._seek(link, this._position(link) + secondsToTicks(Number(cmd.by)));
    else if (cmd.type === 'next' && run?.upcoming.length) this._startQuietly(link, { req: { itemId: run.upcoming[0].Id, resume: false, from: tracksOf(run) }, item: run.upcoming[0] });
    else if (cmd.type === 'audio' || cmd.type === 'subtitles') this._pick(link, cmd.type, cmd.index);
  }

  /** Weiter auf diesem Rechner: die Anfrage dafuer, und dort ist Schluss. missed: der Titel, den ein Fehler nennt (dort laeuft vielleicht noch der davor). */
  _here(missed) {
    const { link } = this;
    const wanted = missed ? this.failed : link && this._carry(link, link.run);
    if (!wanted) return null;
    if (missed) this._forgive();
    if (link) this._finish(link);
    return { ...wanted.req, here: true, exact: !wanted.rewind };
  }

  _retry() {
    const { link, failed } = this;
    if (!failed) return;
    if (!link || link.silent || link.device.id !== failed.device.id) this._connect(failed.device.id, failed, failed);
    else if (isReady(link)) this._startQuietly(link, failed);
    else this._queue(link, failed);
  }

  /**
   * Dieses Konto meldet sich ab oder wird entfernt: seine Uebertragungen enden vorher, danach gilt ihr Zugang nicht mehr. Fertig, wenn der Fernseher angehalten
   * hat.
   */
  async accountLeaving(client) {
    const { link } = this;
    const own = link && !link.silent && link.client.token === client.token ? [link, link.before].filter(Boolean) : [];
    const last = this._lastOf(client);
    const isApart = !!last && !own.some((l) => this._noted(l)) && Date.now() - last.at < this.t.remember; // getrennt, und dort laeuft sie vielleicht noch
    if (last) this._unnote(client);
    if (!own.length && !isApart) return;
    for (const l of own) {
      l.before = null;
      this._finish(l);
    }
    if (isApart) await this._endApart(client, last);
    await Promise.race([this._ending, new Promise((r) => setTimeout(r, this.t.stop + this.t.report))]);
  }

  /** Beendet die Uebertragung last, von der sich die App schon getrennt hat (das Profil gewechselt oder "Trennen"): ueber eine eigene Verbindung, die niemand sieht. */
  async _endApart(client, last) {
    const link = this._newLink({ ...last.device }, { client, silent: true, receiver: last.receiver });
    const late = setTimeout(() => this._drop(link), this.t.answer);
    try {
      await this._dial(link);
      await this._enter(link, last.sessionId);
      if (!this._recognize(link, last)) return this._drop(link);
      link.phase = 'on';
      this._finish(link);
    } catch {
      this._drop(link); // das Geraet ist aus, oder dort laeuft laengst etwas anderes
    } finally {
      clearTimeout(late);
    }
  }

  /** Neue Verbindung der App: ein anderes Profil loest nur die Verbindung zum Geraet; laeuft dort noch, was das neue zuletzt gestartet hat, schliesst sie sich an. */
  accountChanged(client) {
    const { link } = this;
    if (this.failed && !sameAccount(this.failed, client)) this._forgive();
    if (link && sameAccount(link.client, client)) link.client = client;
    else if (link) this._detach(link, { keep: true });
    this._rejoin();
  }

  /** Nach dem Ruhezustand oder in einem anderen Netz: gleich nachsehen, ob die Verbindung noch steht. */
  wake() {
    const { link } = this;
    if (!link) this._rejoin();
    else if (link.phase === 'lost') this._reconnect(link);
    if (link?.phase !== 'on') return;
    const { channel } = link;
    this._request(link, NS.receiver, { type: 'GET_STATUS' }, { timeout: this.t.answer }).catch(() => channel.close()); // danach verbindet sie sich neu (_lost)
  }

  /** Die App endet: Verbindungen zu, der Fernseher spielt weiter. Ergebnis: das "Beenden", das vielleicht noch laeuft (sonst null). */
  close() {
    this.discovery.stop();
    for (const link of [this.link?.before, this.link]) if (link) this._drop(link);
    this.link = null;
    return this._ending;
  }

  // ---------- Verbindung ----------

  _newLink(device, o) {
    const link = {
      device, client: this.getClient(), phase: 'connecting', silent: false, closed: false, leaving: false, waiting: false,
      arriving: false, // bereit, aber wie es weitergeht, steht noch nicht fest (_arrived)
      before: null, // das Geraet davor: es spielt weiter, bis dieses bereit ist
      // Was gleich spielen soll: { req, rewind, item, late } (rewind: mit dem Ruecksprung beim Fortsetzen; item: der Eintrag, soweit bekannt; late: _handOn) oder
      // { handover, next }
      wanted: null,
      channel: null, receiver: Rules.RECEIVER, app: null, seen: null, launch: null, volume: null, media: null, guest: null,
      url: null, // unter dieser Adresse erreicht das Geraet den Server
      run: null, sent: [], swap: null, hopes: {}, slots: {}, timers: {}, waits: new Set(), turn: null,
      asked: null, // ein Titel ist geschickt, und der Empfaenger hat dazu noch nichts gesagt: { at, after }
      restarting: null, // der Empfaenger beginnt neu (Promise, _relaunch)
      renewed: false, // schon der zweite Anlauf fuer denselben Titel (_gone)
      stopTicks: null, // die Stelle in seiner letzten Stop-Meldung an den Server
      told: null, // der Medienstand (id), dessen Ende die App dem Server gemeldet hat
      ...o
    };
    link.ready = new Promise((resolve) => (link.settle = resolve));
    return link;
  }

  /**
   * Verbindet mit dem Geraet id; true, sobald es bereit ist, false, wenn es scheitert oder jemand abbricht. Was gerade laeuft, laeuft so lange weiter und geht
   * dann dort weiter, auch wenn es auf dem Geraet davor nie begann. from: die Verbindung davor zu diesem Geraet, wenn es damit weitergehen soll: seine Adresse ist
   * also bekannt.
   */
  _connect(id, wanted = null, from = null) {
    const now = this.link;
    if (!this.getClient()) return Promise.resolve(false);
    if (now && !now.silent && now.device.id === id) {
      if (wanted) this._queue(now, wanted);
      else if (now.phase === 'lost') this.wake();
      return now.ready;
    }
    const before = now?.phase === 'on' && !now.arriving ? now : now?.before ?? null;
    if (now && now !== before) {
      wanted ??= now.wanted ?? this._carry(now, now.run);
      now.before = null;
      this._drop(now);
    }
    this._forgive();
    if (before?.device.id === id) {
      this.link = before;
      if (wanted) this._queue(before, wanted);
      return before.ready;
    }
    const found = this.discovery.devices.find((d) => d.id === id) ?? from?.device;
    const link = (this.link = this._newLink({ id, name: found?.name ?? '' }, { before, wanted, renewed: !!from }));
    this._open(link, found);
    return link.ready;
  }

  async _open(link, found) {
    const since = Date.now();
    try {
      await this._ending;
      alive(link);
      const me = Promise.race([this.getClient().getMe().catch(() => null), new Promise((r) => setTimeout(r, this.t.answer))]);
      const device = found ?? (await this.discovery.find(link.device.id));
      if (!device) throw failure('UNREACHABLE');
      Object.assign(link.device, { name: device.name, address: device.address, port: device.port });
      await this._dial(link, { mayAsk: true });
      link.receiver = Rules.receiverId(await me);
      await this._enter(link);
      this.log(`google-cast: verbunden mit ${link.device.id} nach ${Date.now() - since} ms`);
      link.arriving = true;
      this._ready(link);
      this._recall(link);
      await this._arrived(link);
      link.settle(true);
    } catch (e) {
      if (link.closed) return;
      this.log(`google-cast: keine Verbindung (${e.code ?? e.message})`);
      this._leave(link, CODES[e.code] ?? 'unreachable');
    }
  }

  /** Baut den Kanal auf. Weist sich das Geraet nicht aus, entscheidet der Nutzer, einmal je Geraet: es bekommt gleich Zugang zu seinem Konto. */
  async _dial(link, { mayAsk = false } = {}) {
    alive(link);
    const { id, address, port } = link.device;
    link.channel?.close();
    const channel = (link.channel = this.openChannel({ address, port }));
    channel.on('message', (m) => link.channel === channel && this._read(link, m));
    channel.on('closed', () => link.channel === channel && this._lost(link));
    try {
      await channel.open({ trust: this.memory.trusted.includes(id) });
    } catch (e) {
      channel.close();
      alive(link);
      if (e.code !== 'UNTRUSTED' || !mayAsk) throw e;
      if (!(await this._question(link, { kind: 'trust' }))) {
        if (!link.closed) {
          this._leave(link);
          this._tellLate(link);
        }
        throw new Cancelled();
      }
      this._remember((m) => m.trusted.push(id));
      return this._dial(link);
    }
    alive(link);
  }

  /** Tritt dem Empfaenger bei, der dort laeuft, oder startet ihn, und liest, was er spielt. session: nur dieser Sitzung (Wiederanschluss). */
  async _enter(link, session = null) {
    await this._request(link, NS.receiver, { type: 'GET_STATUS' });
    if (session && link.seen?.sessionId !== session) throw failure('GONE');
    if (!link.seen?.ours) await this._launch(link);
    alive(link);
    link.app = link.seen;
    link.channel.join(link.app.transportId);
    await this._request(link, NS.media, { type: 'GET_STATUS' }, { to: link.app.transportId });
    alive(link);
  }

  async _launch(link) {
    for (let again = true; ; again = false) {
      const launch = (link.launch = { waiting: false, refused: null });
      this._request(link, NS.receiver, { type: 'LAUNCH', appId: link.receiver }, { timeout: this.t.launch + this.t.consent }).catch((e) => {
        launch.refused ??= e;
        this._stir(link);
      });
      const decided = () => link.seen?.ours || launch.refused;
      if (await this._until(link, () => decided() || launch.waiting, this.t.launch)) await this._until(link, decided, this.t.consent);
      link.waiting = false;
      if (link.seen?.ours) return;
      const { reason, extendedError, code } = launch.refused ?? {};
      this.log(`google-cast: Empfaenger startet nicht (${reason ?? code ?? 'keine Antwort'})`);
      if (reason === 'CANCELLED' && again) continue;
      throw failure(code === 'CLOSED' ? code : extendedError === 'USER_NOT_ALLOWED' || (launch.waiting && !launch.refused) ? 'REFUSED' : 'LAUNCH');
    }
  }

  _ready(link) {
    link.phase = 'on';
    link.timers.poll = setInterval(() => {
      if (link.phase === 'on' && !isIdle(link.media)) this._request(link, NS.media, { type: 'GET_STATUS' }, { to: link.app.transportId }).catch(() => {});
    }, this.t.poll);
    this._stir(link);
    this._changed();
  }

  /**
   * Das Geraet ist bereit: spielt, was darauf gewartet hat, sonst was auf dem Geraet davor lief. Erst jetzt endet es dort. Laeuft hier etwas Fremdes, fragt die App,
   * bevor sie es ersetzt; bei "nein" bleibt alles, wie es war.
   */
  async _arrived(link) {
    link.arriving = true;
    const { before } = link;
    let { wanted } = link;
    let item = wanted?.item ?? null;
    let go = !!(wanted ?? before?.run);
    if (go && isForeign(link)) {
      if (wanted?.req) item ??= await this.getClient().getItem(wanted.req.itemId).catch(() => null);
      alive(link);
      const isUnknown = !!wanted?.req && !item; // der eigene Server nennt den Titel nicht: dann startete er auch nicht, und zu fragen gibt es nichts
      const next = wanted?.next ?? Rules.titleOf(item ?? before?.run?.item);
      go = !isUnknown && (await this._question(link, { kind: 'replace', title: Rules.titleOf(link.guest?.item ?? Rules.itemOf(link.media)), next }));
      alive(link);
      if (!go && link.before) this._leave(link);
      if (isUnknown) this._fail('load', link, wanted);
      else if (!go) this._tellLate(link);
      alive(link);
      wanted ??= link.wanted; // endete derselbe Titel inzwischen auf dem Geraet davor, wartet er hier (_handOn)
      item ??= wanted?.item ?? null;
    }
    const start = !go ? null : wanted?.handover ? { req: await wanted.handover().catch(() => null) } : wanted ? { ...wanted, item } : this._carry(before, before.run);
    alive(link);
    const old = link.before;
    link.before = null;
    if (old) this._finish(old);
    if (link.wanted === wanted) link.wanted = null;
    link.arriving = false;
    this._changed();
    if (link.wanted) return this._arrived(link); // inzwischen soll etwas anderes laufen
    if (start?.req) this._startQuietly(link, start);
  }

  /** Laeuft in dieser Sitzung noch, was dieses Konto dort zuletzt gestartet hat (last)? Dann gehoert es wieder zu dieser Verbindung. */
  _recognize(link, last) {
    const { media, client } = link;
    if (isIdle(media) || !last?.ids.includes(media.itemId) || !Rules.isLoadedBy(media, client.token)) return null;
    const { itemId, mediaSourceId, audioIndex, subtitleIndex } = media; // was laeuft, gilt als gewaehlt und geht zur naechsten Folge mit
    const loaded = last.itemId === itemId && last.source?.Id === mediaSourceId ? last.source : null;
    const run = {
      ...this._newRun({ req: { itemId, mediaSourceId, audioIndex, subtitleIndex: subtitleIndex ?? undefined, streams: loaded?.MediaStreams, partsOf: last.partsOf } }),
      loaded, loading: false, mediaId: media.id, audioIdx: audioIndex, subIdx: subtitleIndex, ids: last.ids,
      queue: last.ids.slice(last.ids.indexOf(itemId) + 1).map((Id) => ({ Id })), // auch ohne eine Antwort des Servers gehoert ihr, was danach von selbst kommt
      who: { ...last.who, userId: client.userId, deviceId: client.deviceId, token: client.token }
    };
    link.run = run;
    link.url = last.who.url;
    link.sent.push(run);
    return run;
  }

  /** Was dort schon laeuft: die eigene Uebertragung von vorhin oder die eines anderen. */
  _recall(link) {
    if (isIdle(link.media)) return;
    const last = this._noted(link);
    const run = this._recognize(link, last);
    if (!run) return this._lookUp(link);
    if (last.left) this._remember(() => delete last.left);
    this._resume(link, run);
  }

  /**
   * Fragt den eigenen Server zu dem, was laeuft (run): ein Aussetzer naehme ihm sonst bis zum Ende die Spuren und die gewaehlte Sprache. Auch waehrend ein anderer
   * Titel erst laedt: misslingt das, laeuft run weiter (_start).
   */
  _askWhile(link, run, ask) {
    return askWhile(ask, () => !link.closed && (link.run === run || link.run?.loading), this.t.again());
  }

  /** Eintrag, Spuren und Folgen zu einer wieder erkannten Uebertragung. */
  _resume(link, run) {
    this._learn(link, run).then(() => {
      this._adopt(run, link.media);
      this._followText(link, run);
      this._changed();
    }).catch(() => {}); // Titel und Bedienung stehen auch ohne den Eintrag da
  }

  /** Eine fremde Uebertragung: Titel und Bild wie in der App, wenn dieses Konto den Eintrag lesen darf. */
  _lookUp(link) {
    const { itemId } = link.media;
    if (link.guest?.itemId === itemId) return;
    const guest = (link.guest = { itemId, item: null });
    if (itemId) this.getClient()?.getItem(itemId).then((item) => ((guest.item = item), this._changed())).catch(() => {});
  }

  /** Still wieder an die eigene Uebertragung anschliessen, unter der gemerkten Adresse und ohne Suche. Laeuft dort etwas anderes, geschieht nichts. */
  async _rejoin() {
    const client = this.getClient();
    const last = client && this._lastOf(client);
    if (this.link || !last || last.left || !Addresses.sameId(last.who.serverId, this.addresses.profile()?.serverId) || Date.now() - last.at > this.t.remember) return;
    const link = (this.link = this._newLink({ ...last.device }, { silent: true, receiver: last.receiver }));
    try {
      await this._dial(link);
      await this._enter(link, last.sessionId);
      const run = this._recognize(link, last);
      if (!run && !isIdle(link.media)) throw failure('GONE'); // die Sitzung gibt es noch, aber dort spielt inzwischen jemand anderes
      link.silent = false;
      this._ready(link);
      if (run) this._resume(link, run);
      link.settle(true);
      this.log(`google-cast: wieder verbunden mit ${link.device.id}`);
    } catch (e) {
      if (link.closed) return;
      if (e.code === 'GONE') this._unnote(client);
      this._leave(link);
    }
  }

  _lost(link) {
    if (link.closed || link.phase !== 'on') return;
    if (link.leaving) return this._drop(link);
    this.log('google-cast: Verbindung weg');
    link.phase = 'lost';
    clearInterval(link.timers.poll);
    this._stir(link);
    this._changed();
    this._reconnect(link);
  }

  /**
   * Baut die Verbindung neu auf, bis sie steht oder fuenf Minuten um sind. Wartet ein Titel darauf, sagt die App schon nach zehn Sekunden, dass es nicht geht. Ein
   * neuer Aufruf (wake, _queue) beginnt von vorn.
   */
  async _reconnect(link) {
    const turn = (link.turn = {});
    const mine = () => !link.closed && link.turn === turn;
    const since = Date.now();
    this._stir(link); // der Versuch davor wartet vielleicht noch
    try {
      for (let n = 0; ; n++) {
        const pause = this.t.retries[n] ?? this.t.retry;
        if (Date.now() - since + pause >= (link.wanted ? this.t.patience : this.t.giveUp)) break;
        if (await this._until(link, () => !mine(), pause)) return;
        try {
          // Seine Adresse kann inzwischen eine andere sein
          const found = n ? await this.discovery.find(link.device.id) : null;
          if (!mine()) return;
          if (found) Object.assign(link.device, { address: found.address, port: found.port });
          await this._dial(link);
          await this._enter(link, link.app.sessionId);
        } catch (e) {
          if (!mine()) return;
          if (e.code === 'GONE') return this._gone(link);
          continue;
        }
        if (!mine()) return;
        this.log(`google-cast: wieder verbunden nach ${Date.now() - since} ms`);
        this._ready(link);
        this._sort(link);
        if (link.run?.loading && isSame(link.wanted?.req, link.run.req)) link.wanted = null; // noch einmal verlangt, waehrend er laedt: das tut er weiter
        if (link.wanted && !link.arriving) this._arrived(link).catch(() => {});
        return;
      }
    } catch {
      return; // die Verbindung ist inzwischen aufgegeben
    }
    this._leave(link, link.wanted ? 'unreachable' : 'lost');
  }

  /**
   * Der Empfaenger laeuft dort nicht mehr: beendet (nach fuenf Minuten ohne Titel tut er das selbst) oder von einer anderen App abgeloest. Hat er den Titel, der
   * jetzt spielen soll, noch gar nicht bekommen, startet die App ihn dafuer neu, aber nur einmal, nur auf dem gewaehlten Geraet und nie, solange sie dazu noch
   * etwas fragt.
   */
  _gone(link) {
    const { seen, run, media } = link;
    const played = sentRun(link);
    // Mitten im Titel beendet, meldet er dem Server nichts mehr. Nach einer Unterbrechung ist unbekannt, wann das war
    const isNow = link.phase === 'on';
    if (isNow && played && !played.loading && !isIdle(media)) this._reportEnd(link, played, media, this._deviceAt(link));
    const isTaken = !!seen && !seen.idle && !seen.ours;
    const isUnsent = !!link.wanted || link.arriving || (!!run?.loading && (!link.sent.includes(run) || !!link.asked));
    if (isUnsent && !isTaken && !link.renewed && this.link === link && this.ask?.link !== link) {
      const wanted = link.wanted ?? this._carry(link, run);
      this._leave(link);
      return this._connect(link.device.id, wanted, link);
    }
    if (isNow && !isTaken) this._listenOn(link);
    this._leave(link, isTaken ? 'taken' : isUnsent || run?.loading ? 'lost' : null);
  }

  /** Eine andere App erscheint oft erst einen Augenblick nach dem Ende dieser: so lange hoert die App dort noch zu, um den Grund nennen zu koennen. */
  _listenOn(link) {
    const { channel } = link;
    link.channel = null; // das Ende der Verbindung schliesst ihn nun nicht
    const timer = setTimeout(() => channel.close(), this.t.grace);
    channel.on('closed', () => clearTimeout(timer));
    channel.on('message', ({ payload }) => {
      const next = payload?.type === 'RECEIVER_STATUS' ? Rules.appOf(payload, link.receiver) : null;
      if (!next || next.idle) return;
      channel.close();
      if (!this.link && !next.ours) this._fail('taken', link);
    });
  }

  /**
   * Die Verbindung ist zu Ende; code: warum, wenn es niemand gewollt hat. War sie der Wechsel zu einem anderen Geraet, gilt wieder das davor; endet das davor, geht
   * sein Titel trotzdem auf dem neuen weiter.
   */
  _leave(link, code = null) {
    const { run, wanted } = link;
    this._drop(link);
    if (this._handOn(link, this._carry(link, run), code && { code, link, isMissed: !!run?.loading })) this.link.before = null;
    else if (this.link === link) {
      this.link = link.before;
      if (code) this._fail(code, link, wanted ?? (run?.loading ? this._carry(link, run) : null));
    }
    this._changed();
  }

  /** Nur trennen, dort laeuft alles weiter. keep: die App schliesst sich spaeter von selbst wieder an. */
  _detach(link, { keep = false } = {}) {
    if (!keep) this._stayAway(link);
    if (link.before) this._drop(link.before);
    link.before = null;
    this._leave(link);
  }

  _drop(link) {
    if (link.closed) return;
    link.closed = true;
    clearInterval(link.timers.poll);
    clearTimeout(link.timers.over);
    for (const x of [...Object.values(link.hopes), ...Object.values(link.slots)]) clearTimeout(x.timer);
    link.channel?.close();
    this._withdraw(link);
    link.settle(false);
    this._stir(link);
  }

  /**
   * "Beenden": die Anzeige ist gleich weg. Eine eigene Uebertragung haelt erst an, damit der Empfaenger dem Server die Stelle meldet; dann endet er. Von einer
   * fremden trennt sich die App nur, ebenso solange noch nicht feststeht, was dort laufen soll.
   */
  _finish(link) {
    if (link.phase !== 'on' || link.arriving || isForeign(link)) return this._detach(link);
    if (this._noted(link)) this._unnote(link.client);
    if (this.link === link) this.link = null;
    this._withdraw(link);
    this._changed();
    const ending = this._end(link).finally(() => {
      this._drop(link);
      if (this._ending === ending) this._ending = null;
    });
    this._ending = ending;
  }

  async _end(link) {
    const { media } = link;
    const run = sentRun(link);
    const isPlaying = !!run && !isIdle(media);
    const ticks = !isPlaying ? media?.runTimeTicks : run.loading ? run.startTicks : this._deviceAt(link);
    const since = Date.now();
    link.leaving = true;
    link.run = null; // was noch laedt, ist ueberholt, und auf den angehaltenen Titel folgt keiner
    this._stir(link);
    try {
      await link.restarting;
      if (run) this._tell(link, run, 'Stop');
      if (isPlaying) {
        await this._until(link, () => isIdle(link.media), this.t.stop);
        await new Promise((r) => setTimeout(r, this.t.report));
      }
      await this._request(link, NS.receiver, { type: 'STOP', sessionId: link.app.sessionId }, { timeout: this.t.answer });
      if (run && (isPlaying ? Rules.isRefused(link.stopTicks) : media?.ended === 'FINISHED')) await this._reportEnd(link, run, media, ticks);
      this.log(`google-cast: beendet nach ${Date.now() - since} ms`);
    } catch {
      /* die Verbindung ist weg */
    }
  }

  /** Sagt dem Server an Stelle des Empfaengers, dass der Titel zu Ende ist: der hat es nicht getan, oder der Server nahm es nicht an (Rules.isRefused). */
  async _reportEnd(link, run, media, ticks) {
    if (link.told === media.id) return;
    link.told = media.id;
    await link.client.reportStopped(Rules.stopped(media, ticks), Rules.identity(run.who.device)).catch(() => {});
  }

  // ---------- Nachrichten ----------

  _tell(link, run, command, options = {}) {
    this.log(`google-cast: ${command}`);
    link.channel.send(NS.jellyfin, Rules.message(command, options, run.who), link.app.transportId);
  }

  /** Schickt eine Anfrage und wartet auf die Antwort; gelesen ist sie dann schon wie jede andere Nachricht (_read). */
  async _request(link, namespace, payload, { to = 'receiver-0', timeout } = {}) {
    await link.channel.request(namespace, payload, to, { timeout });
  }

  /** Wartet, bis test() etwas ergibt (nach jeder Nachricht), hoechstens ms; dann null. Wirft Cancelled, wenn die Verbindung endet. */
  _until(link, test, ms) {
    return new Promise((resolve, reject) => {
      const finish = (settle, value) => {
        clearTimeout(timer);
        link.waits.delete(check);
        settle(value);
      };
      const check = () => {
        if (link.closed) return finish(reject, new Cancelled());
        const value = test();
        if (value) finish(resolve, value);
      };
      const timer = setTimeout(() => finish(resolve, null), ms);
      link.waits.add(check);
      check();
    });
  }

  _stir(link) {
    for (const check of [...link.waits]) check();
  }

  _read(link, { namespace, payload }) {
    if (link.closed || !payload) return;
    const { type } = payload;
    if (type === 'RECEIVER_STATUS') this._onReceiver(link, payload);
    else if (type === 'LAUNCH_STATUS' && link.launch) link.launch.waiting = link.waiting = payload.status === 'USER_PENDING_AUTHORIZATION';
    else if (type === 'LAUNCH_ERROR' && link.launch) link.launch.refused ??= payload;
    else if (type === 'MEDIA_STATUS') this._onMedia(link, payload);
    else if (namespace === NS.jellyfin && !this._onBus(link, payload)) return;
    if (link.closed) return;
    for (const [key, hope] of Object.entries(link.hopes)) if (hope.met()) this._unhope(link, key);
    this._stir(link);
    this._changed();
  }

  _onReceiver(link, payload) {
    link.volume = Rules.volumeOf(payload) ?? link.volume;
    link.seen = Rules.appOf(payload, link.receiver);
    if (link.phase === 'on' && !link.leaving && !link.restarting && link.seen?.sessionId !== link.app.sessionId) this._gone(link);
  }

  _onMedia(link, payload) {
    const media = Rules.mediaOf(payload, link.media);
    // Das Ende des alten Titels, das erst nach dem Anfang des neuen ankommt
    if (media?.phase === 'idle' && media.id < link.media?.id) return;
    if (isIdle(media) && !isIdle(link.media)) {
      link.stopTicks = null; // seine Meldung an den Server folgt erst
      if (link.run && !link.run.loading) link.run.startTicks = this._position(link); // danach nennt das Geraet die Stelle nicht mehr
    }
    link.media = media;
    if (media?.id > link.asked?.after) link.asked = null;
    if (link.phase === 'on') this._sort(link);
  }

  /**
   * Der Empfaenger erzaehlt, was er tut; nur der zuletzt sprechende Absender erfaehrt es. Gebraucht werden Fehler und die Stelle, die er dem Server beim Ende nennt.
   * Erreicht er den Server gar nicht, sagt er nichts: "connectionerror" heisst, dass der eine Anfrage abgelehnt hat. false: nichts Neues.
   */
  _onBus(link, { type, data }) {
    const { run } = link;
    if (type === 'playbackstop') link.stopTicks = data?.PlayState?.PositionTicks ?? null;
    if (!['connectionerror', 'playbackerror', 'error'].includes(type)) return false;
    this.log(`google-cast: Empfaenger meldet ${type}`);
    link.asked = null;
    if (run?.loading) run.trouble = true;
    else if (run?.over) this._broke(link, run, 'media');
    return true;
  }

  // ---------- Was laeuft ----------

  /** Ordnet den neuen Medienstand dem Titel zu, der laufen soll. Solange der laedt, entscheidet _attempt. */
  _sort(link) {
    const { media } = link;
    if (link.sent.includes(link.run) && !isIdle(media) && media.id > link.run.after && !Rules.isLoadedBy(media, link.run.who.token)) return this._yield(link);
    // Was diese App schickte und aufgegeben hat, kann doch noch anlaufen; und nach einem gescheiterten Start laeuft vielleicht der Titel davor weiter
    if (!link.run && !isIdle(media) && !link.leaving) {
      link.run = startOf(link) ?? null;
      if (!link.run) return this._lookUp(link);
      Object.assign(link.run, { loading: false, fresh: true });
      if (link.run === this.failed?.run) this._forgive();
    }
    const { run } = link;
    if (!run || run.loading) return;
    if (isIdle(media)) return this._idle(link, run);
    this._goesOn(link);
    run.over = false;
    if (media.itemId === run.itemId || !media.itemId) {
      if (media.id !== run.mediaId) this._adopt(run, media);
      return this._followText(link, run);
    }
    if (run.queue.some((i) => i.Id === media.itemId)) return this._advance(link, run);
    this._yield(link);
  }

  /** Jemand anderes hat dort etwas gestartet: ab jetzt gehoert die Uebertragung ihm. */
  _yield(link) {
    link.run = null;
    this._withdraw(link);
    this._goesOn(link);
    this._forget(link);
    this._lookUp(link);
  }

  _goesOn({ timers }) {
    clearTimeout(timers.over);
    timers.over = null;
  }

  /** Neu geladen: Fassung und Ton, wie das Geraet sie nennt. Die gewaehlte Fassung kennt die App schon, mit der Vorgabe von davor (_chosen). */
  _adopt(run, media) {
    run.mediaId = media.id;
    if (!media.itemId) return;
    if (run.source?.Id !== media.mediaSourceId) run.source = run.item?.MediaSources?.find((s) => s.Id === media.mediaSourceId) ?? run.source;
    run.audioIdx = media.audioIndex ?? run.audioIdx;
  }

  /**
   * Untertitel: es gilt, was das Geraet zeigt, auch wenn jemand sie dort umstellt. Nur gleich nach dem Laden (fresh) gilt die Wahl: der Empfaenger laesst eine
   * Textspur des Titels davor stehen, auch wenn keine gewaehlt ist oder die gewaehlten schon im Bild stehen.
   */
  _followText(link, run) {
    const { media } = link;
    if (link.swap || media.text === null) return;
    const text = Rules.textOf(media, run.subIdx);
    const isWrong = run.fresh && run.subIdx !== null && media.text !== text;
    run.fresh = false;
    if (!isWrong) {
      run.subIdx = media.subtitleIndex;
      return;
    }
    const change = { type: 'EDIT_TRACKS_INFO', mediaSessionId: media.id, activeTrackIds: Rules.textTracks(media, text) };
    this._switchText(link, run, run.subIdx, () => this._request(link, NS.media, change, { to: link.app.transportId }).catch(() => {}));
  }

  /** Nichts laeuft mehr: zu Ende, abgebrochen, oder die naechste Folge kommt gleich. */
  _idle(link, run) {
    const { media, timers } = link;
    if (media?.ended === 'ERROR') return this._broke(link, run, 'media');
    if (timers.over) return;
    const isDone = media?.ended === 'FINISHED';
    run.over = isDone && run.queue.length > 0;
    timers.over = setTimeout(() => {
      timers.over = null;
      if (link.run !== run || run.loading) return;
      link.run = null;
      // Laeuft ein Titel bis zum Schluss, nimmt der Server die Meldung des Empfaengers nie an; folgt ein anderer, ist es gleich
      if (media && (isDone || Rules.isRefused(link.stopTicks))) this._reportEnd(link, run, media, isDone ? media.runTimeTicks : run.startTicks);
      this._changed();
    }, run.over ? this.t.between : isDone ? 0 : this.t.grace);
  }

  /** Der naechste Titel der Warteschlange hat begonnen. Fassung, Ton und Untertitel hat der Server gewaehlt; gehoeren andere dazu, laedt er gleich noch einmal. */
  _advance(link, last) {
    const { media } = link;
    const at = last.queue.findIndex((i) => i.Id === media.itemId);
    const run = {
      ...last, itemId: media.itemId, item: known(last.queue[at]), source: null, queue: last.queue.slice(at + 1), upcoming: last.upcoming.slice(last.upcoming.findIndex((e) => e.Id === media.itemId) + 1),
      startTicks: 0, mediaId: media.id, fresh: false, hold: false, req: { itemId: media.itemId, resume: false, from: tracksOf(last) },
      before: last.source || last.req.from ? null : last.before ?? last
    };
    link.run = run;
    this._forget(link);
    link.sent.push(run);
    this._fit(link, run).catch(() => {});
  }

  /**
   * Eintrag und Spuren zu einem Titel, der dort schon laeuft; kennt die App nur seine Kennung (_recognize), davor auch, was danach folgt. Erst zum Schluss gibt es
   * Spuren zu waehlen: solange etwas fehlt, gaelte die Wahl gleich nicht mehr. Fuer den Wiederanschluss gemerkt ist er dann auch (_note).
   */
  async _learn(link, run) {
    const item = asLoaded(await this._askWhile(link, run, () => this.getClient().getItem(run.itemId)), run.loaded);
    const { before } = run;
    const was = before && (await this.getClient().getItem(before.itemId).catch(() => null)); // ein Versuch: eben hat der Server geantwortet
    // Ton und Untertitel, mit denen er zuletzt lief, nannte das Geraet
    if (was) run.req = { ...run.req, from: tracksOf({ ...before, ...this._chosen(asLoaded(was, before.loaded), before.req), audioIdx: before.audioIdx, subIdx: before.subIdx }) };
    if (!run.item) await this._follow(run, item);
    // Ist die Verbindung gerade weg, steht der Fernseher danach vielleicht an anderer Stelle oder schon bei der Folge danach; laedt gerade ein anderer Titel, kann
    // der noch scheitern (_start)
    const isTurn = () => link.phase === 'on' && (link.run === run || !link.run?.loading);
    while (!isTurn()) await this._until(link, isTurn, this.t.giveUp);
    alive(link, run);
    Object.assign(run, { item }, this._chosen(item, run.req));
    this._note(link, run);
  }

  /**
   * Die Folge, die eben von selbst begann: laufen dort andere Spuren, als zu ihr gehoeren, laedt sie noch einmal. Nicht, wenn gerade ein anderer Titel dort nicht
   * ankam (asked): dafuer begaenne der Empfaenger neu (_settled), und sie bliebe vielleicht ganz stehen.
   */
  async _fit(link, run) {
    await this._learn(link, run);
    const m = link.media;
    if (!isIdle(m) && m.itemId === run.itemId) {
      if (run.source && !link.asked && Rules.needsReload(m, { mediaSourceId: run.source.Id, audioIndex: run.audioIdx, subtitleIndex: run.subIdx })) return this._reload(link);
      run.fresh = true;
      this._adopt(run, m);
      this._followText(link, run);
    }
    this._changed();
  }

  // ---------- Start ----------

  _newRun({ req, rewind = false, item = null }) {
    return {
      req, rewind, itemId: req.itemId, item, ids: [], queue: [], upcoming: [], partsOf: req.partsOf ?? null, startTicks: 0, source: null, choice: null, version: null, audioIdx: null, subIdx: -1,
      who: null, // an wen der Empfaenger sich halten soll: Adresse und Konto, fuer die ganze Wiedergabe dieselben
      before: null, // der Titel davor, solange die App dessen Spuren nicht kennt (_learn)
      loaded: null, // seine Fassung, wie das Geraet sie vor dem Wiederanschluss bekam (loadedAs)
      mediaId: null, after: 0, // sein Medienstand und der davor
      loading: true,
      trouble: false, // der Empfaenger meldet einen Fehler
      fresh: false, // eben geladen: die Textspur stimmt vielleicht noch nicht (_followText)
      hold: false, // war angehalten und soll es nach dem Laden wieder sein
      over: false, heard: null
    };
  }

  /** Startet einen Titel (wanted: _newLink). Wirft, wenn der eigene Server den Eintrag nicht nennt; dann bleibt, was lief. */
  async _start(link, wanted) {
    const last = link.run;
    if (last && !last.loading) last.startTicks = this._position(link); // endet er, solange der neue noch nicht feststeht, fragt danach niemand mehr
    const run = (link.run = this._newRun(wanted));
    this._forget(link);
    this._withdraw(link);
    this._goesOn(link);
    this._forgive();
    try {
      await this._prepare(link, run);
    } catch (e) {
      if (link.closed || link.run !== run) return false;
      link.run = last?.loading ? null : last;
      this._sort(link);
      this._stir(link);
      this._changed();
      throw e;
    }
    this._deliver(link, run);
    return true;
  }

  /**
   * Laedt den laufenden Titel an seiner Stelle noch einmal. Der Empfaenger hat dafuer eigene Befehle, aber sie scheitern in jedem vierten Fall oder lassen die alten
   * Untertitel stehen. change: der Ton oder die Untertitel im Bild, die jemand dafuer gewaehlt hat. Der Empfaenger fragt den Server neu, und der zaehlt die Spuren
   * vielleicht anders als beim ersten Laden: die App holt den Eintrag vorher noch einmal. Antwortet der Server nicht bald, gilt der Stand, den sie kennt.
   */
  async _reload(link, change = null) {
    const last = link.run;
    const run = { ...last, ...change, ids: [last.itemId, ...last.queue.map((i) => i.Id)], startTicks: this._position(link), hold: phaseOf(link) === 'paused', loading: true };
    link.run = run;
    this._forget(link);
    this._changed();
    if (change) {
      const since = Date.now();
      const item = await Promise.race([link.client.getItem(run.itemId).catch(() => null), new Promise((r) => setTimeout(r, this.t.answer))]);
      if (link.closed || link.run !== run) return;
      const { media } = link;
      if (isIdle(media) || media.itemId !== run.itemId) {
        // Inzwischen ist er dort zu Ende: es gilt, was da steht, und die Wahl geht an die naechste Folge
        link.run = Object.assign(last, run, { loading: false });
        this._sort(link);
        return this._changed();
      }
      run.startTicks = Rules.positionAt({ ...media, positionTicks: run.startTicks, at: since }); // so lange lief er dort weiter
      if (item) Object.assign(run, { item }, this._chosen(item, { mediaSourceId: run.source.Id, from: tracksOf(run) }));
      this._changed();
    }
    this._deliver(link, run);
  }

  _startQuietly(link, wanted) {
    this._start(link, wanted).catch(() => this._fail('load', link, wanted));
  }

  /** Holt den Eintrag und waehlt Stelle, Fassung und Spuren wie der Player; danach, was folgt. */
  async _prepare(link, run) {
    const { req, rewind } = run;
    const client = this.getClient();
    const [item, info, network] = await Promise.all([client.getItem(req.itemId), client.publicInfo(), this.network()]);
    alive(link, run);
    const { player } = this.getSettings();
    const from = req.startTicks ?? (req.resume !== false ? item.UserData?.PlaybackPositionTicks ?? 0 : 0);
    run.startTicks = Math.max(0, from - (rewind ? secondsToTicks(player.resumeRewindSec ?? 0) : 0));
    Object.assign(run, { item }, this._chosen(item, req));
    this._changed();
    await this._follow(run, item);
    alive(link, run);
    run.ids = [item.Id, ...run.queue.map((i) => i.Id)];
    run.home = info?.LocalAddress;
    const { ceiling } = Bitrate.planBitrate({ quality: player.maxBitrateMbps, allowTranscode: player.allowTranscode, network, sourceBitrate: run.source?.Bitrate });
    run.who = {
      url: null, userId: client.userId, deviceId: client.deviceId, token: client.token, serverId: info?.Id ?? this.addresses.profile()?.serverId, serverVersion: info?.Version ?? '',
      device: link.device.name, maxBitrate: Math.min(ceiling, Rules.BITRATE_MAX)
    };
  }

  _chosen(item, req) {
    const offered = TrackWish.version(item, req);
    const version = item.MediaSources?.length > 1 ? offered.Name : req.from?.version ?? null;
    // Eine Datei, die der Server noch nie gelesen hat (.strm), nennt ihre Spuren erst beim Abspielen: dann waehlt er
    if (!offered?.MediaStreams?.length) return { source: offered ?? null, version, choice: null, audioIdx: null, subIdx: null };
    const { source, choice, audioIndex, subtitleIndex, unreadable } = this.chooseTracks(item, offered, req);
    // Dort wandelt der Server um: zur Wahl steht alles, auch wenn der Player nur spielen konnte, was in der Datei steckt
    return { source: { ...source, MediaStreams: offered.MediaStreams }, version, choice, audioIdx: audioIndex, subIdx: subtitleIndex, unreadable };
  }

  /** Was danach folgt. Laeuft die Uebertragung schon (who), bleibt in ihrer Warteschlange, was der Empfaenger bekam. */
  async _follow(run, item) {
    const { queue } = run;
    Object.assign(run, await this._following(this.getClient(), item, run.partsOf).catch(() => null)); // ohne das spielt wenigstens dieser Titel
    if (!run.who) return;
    const next = [...run.upcoming, ...run.queue];
    run.queue = queue.map((i) => next.find((e) => e.Id === i.Id) ?? i);
  }

  /** upcoming: die folgenden Folgen; queue: was von selbst weiterspielt, auch wenn diese App zu ist (Folgen nur nach Einstellung, Teile eines Films immer). */
  async _following(client, item, partsOf) {
    if (item.Type === 'Episode' && item.SeriesId) {
      const eps = await client.getEpisodes(item.SeriesId);
      const upcoming = followingEpisodes(eps, entryOf(eps, item)?.Id);
      return { upcoming, queue: this.getSettings().player.autoplayNext !== false ? upcoming.slice(0, Rules.QUEUE_MAX) : [] };
    }
    const owner = MovieParts.hasParts(item) ? item.Id : partsOf;
    if (item.Type !== 'Movie' || !owner) return null;
    const [first, more] = await Promise.all([owner === item.Id ? item : client.getItem(owner), client.getAdditionalParts(owner)]);
    const parts = MovieParts.create(first, more)?.parts ?? [];
    const at = parts.findIndex((p) => p.Id === item.Id);
    return at < 0 ? null : { partsOf: owner, queue: parts.slice(at + 1) };
  }

  /** Versucht es unter einer Adresse nach der anderen, bis der Titel dort laeuft. */
  async _deliver(link, run) {
    const { who } = run;
    const since = Date.now();
    const key = `${link.device.id}|${who.serverId}`;
    const mayPlain = () => this.memory.plain.includes(who.serverId);
    let isRefused = false;
    let n = 0;
    try {
      const heard = this._heard(link, run);
      for await (const { url, plain } of this._addresses(link, run, key, mayPlain())) {
        alive(link, run);
        if (plain && !mayPlain()) {
          isRefused ||= !(await this._question(link, { kind: 'plain' }));
          alive(link, run);
          if (isRefused) continue; // die sicheren, die noch kommen, duerfen es weiter versuchen
          this._remember((m) => m.plain.push(who.serverId));
        }
        n++;
        if (url !== link.url) await heard;
        who.url = url;
        if (!(await this._attempt(link, run))) {
          this.log(`google-cast: der Server ist dort nicht erreichbar, Adresse ${n}`);
          link.url = null;
          continue;
        }
        this.log(`google-cast: spielt nach ${Date.now() - since} ms, Adresse ${n}`);
        link.url = url;
        if (run.hold) this._pause(link, true);
        this._remember((m) => (m.worked[key] = url));
        return;
      }
      alive(link, run);
      throw failure('server');
    } catch (e) {
      if (!link.closed && link.run === run) this._broke(link, run, ['server', 'lost'].includes(e.code) ? e.code : 'media');
    }
  }

  /** Zuerst die Adresse, die auf dieser Verbindung schon ging, ohne weitere Fragen; dann die der Regel. */
  async *_addresses(link, run, key, plainOk) {
    const known = link.url;
    if (known) yield { url: known, plain: false };
    const { url, alternateUrl } = this.addresses.profile() ?? {};
    const used = this.getClient().baseUrl;
    const { serverId } = run.who;
    const from = { used, other: Addresses.other(used, url, alternateUrl), home: run.home, serverId, localAddress: link.channel.localAddress, worked: this.memory.worked[key], plainOk };
    for await (const next of Rules.addresses(from, this.addresses)) if (next.url !== known) yield next;
  }

  /** Der Titel laeuft dort nicht (weiter). "Erneut versuchen" und "Hier abspielen" setzen an seiner Stelle an. */
  _broke(link, run, code) {
    const missed = { ...this._carry(link, run), run };
    link.run = null;
    this._sort(link);
    this._stir(link);
    if (link.run !== run) this._fail(code, link, missed);
  }

  /** Schickt den Titel und wartet, bis er laeuft: true. false: der Empfaenger erreicht den Server unter dieser Adresse nicht; das sagt er nicht, er schweigt nur. */
  async _attempt(link, run) {
    do {
      await this._until(link, () => link.phase === 'on', this.t.giveUp);
      alive(link, run);
      await this._settled(link, run);
    } while (link.phase !== 'on');
    const before = (run.after = link.media?.id ?? 0);
    link.asked = { at: Date.now(), after: before };
    run.trouble = false;
    link.sent.push(run);
    const { ids, startTicks, source, audioIdx, subIdx } = run;
    this._tell(link, run, 'PlayNow', Rules.playOptions({ ids, startTicks, mediaSourceId: source?.Id, audioIndex: audioIdx, subtitleIndex: subIdx }));
    this._note(link, run);

    const isThere = () => !isIdle(link.media) && link.media.id !== before;
    let heard = false; // er laedt oder hat sich beim Server gemeldet: dann hat er mehr Zeit
    let until = Date.now() + this.t.load;
    const sign = () => {
      const m = link.media;
      if (link.run !== run) return 'over';
      if (run.trouble) return 'media';
      if (link.phase !== 'on') return 'lost';
      if (!m || m.id === before || (m.itemId && m.itemId !== run.itemId)) return null;
      if (m.phase === 'playing' || m.phase === 'paused') return 'on';
      if (isIdle(m)) return m.ended === 'ERROR' ? 'media' : null;
      return heard ? null : 'loading'; // puffert er, nennt er die Stelle noch nicht
    };
    for (;;) {
      const seen = await this._until(link, sign, heard ? until - Date.now() : this.t.silence);
      alive(link, run);
      if (seen === 'on' || (heard && !seen && isThere())) break;
      if (seen === 'media' || (heard && !seen)) throw failure('media');
      if (seen === 'lost') {
        await this._until(link, () => link.phase === 'on', this.t.giveUp);
        alive(link, run);
        if (!isThere()) {
          if (link.asked) return this._attempt(link, run); // es kam wohl nicht mehr an
          throw failure('lost'); // er hatte ihn schon, und inzwischen ist dort Schluss: vielleicht hat ihn jemand beendet
        }
        until = Date.now() + this.t.load;
      } else {
        if (!seen && !(await this._heard(link, run))) return false;
        heard = true;
      }
    }
    Object.assign(run, { loading: false, fresh: true });
    link.renewed = false;
    this._adopt(run, link.media);
    this._followText(link, run);
    this._changed();
    return true;
  }

  /**
   * Merkt sich je Konto die letzte Uebertragung fuer den Wiederanschluss, sobald sie geschickt ist: vielleicht schliesst jemand die App, bevor der Titel dort
   * laeuft. Dazu gehoert die Fassung mit ihren Spuren, denn das Geraet nennt spaeter nur Nummern.
   */
  _note(link, run) {
    const { id, name, address, port } = link.device;
    const { token, userId, deviceId, ...server } = run.who; // das Token bleibt nur im Speicher
    this._remember((m) => {
      m.last[userId] = {
        device: { id, name, address, port }, sessionId: link.app.sessionId, receiver: link.receiver, who: server, ids: run.ids, partsOf: run.partsOf, itemId: run.itemId,
        source: run.source?.MediaStreams?.length ? loadedAs(run.source) : null, at: Date.now()
      };
    });
  }

  /**
   * Wartet, bis der Empfaenger zu dem Titel davor etwas gesagt hat. Haengt der (sein Server antwortet nicht), beginnt der Empfaenger neu: sonst laedt er ihn
   * irgendwann doch noch und verdraengt den neuen.
   */
  async _settled(link, run) {
    if (link.asked) await this._until(link, () => !link.asked, Math.max(0, link.asked.at + this.t.confirm - Date.now()));
    alive(link, run);
    if (link.asked && link.phase === 'on') link.restarting ??= this._relaunch(link).finally(() => (link.restarting = null));
    await link.restarting;
    alive(link, run);
  }

  async _relaunch(link) {
    this.log('google-cast: Empfaenger beginnt neu');
    try {
      await this._request(link, NS.receiver, { type: 'STOP', sessionId: link.app.sessionId }, { timeout: this.t.answer });
      Object.assign(link, { media: null, asked: null, sent: [], told: null });
      await this._enter(link);
    } catch (e) {
      if (link.closed || link.phase !== 'on') return; // die Verbindung riss ab: danach geht es weiter (_reconnect)
      if (e.code === 'TIMEOUT') link.channel.close(); // sie ist tot, und der Kanal weiss es noch nicht
      else this._leave(link, CODES[e.code] ?? 'launch');
    }
  }

  /** Hat sich der Empfaenger seit der letzten Frage beim Server gemeldet? */
  async _heard(link, run) {
    const at = await link.client.lastSeen(Rules.serverDeviceId(Rules.receiverName(link.device.name))).catch(() => null);
    const news = at !== null && at !== run.heard;
    run.heard = at;
    return news;
  }

  /** Wo und womit ein Titel anderswo weitergeht: hier, auf einem anderen Geraet oder noch einmal; in der Form von wanted. */
  _carry(link, run) {
    if (!run) return null;
    if (run.over) return { req: { itemId: run.queue[0].Id, resume: false, from: tracksOf(run) }, item: known(run.queue[0]) };
    const { req, rewind, item, source, partsOf } = run;
    if (!source && run.loading) return { req, rewind, item };
    const here = { startTicks: this._position(link, run), partsOf: partsOf ?? undefined };
    return { req: source ? { itemId: run.itemId, mediaSourceId: source.Id, from: tracksOf(run), ...here } : { ...req, ...here }, item };
  }

  // ---------- Befehle ----------

  /** Zeigt value schon, bevor das Geraet es meldet (met); bleibt das aus, gilt wieder sein Stand. */
  _hope(link, key, value, met) {
    this._unhope(link, key);
    link.hopes[key] = { value, met, at: Date.now(), timer: setTimeout(() => (this._unhope(link, key), this._changed()), this.t.confirm) };
    this._changed();
  }

  _unhope(link, key) {
    clearTimeout(link.hopes[key]?.timer);
    delete link.hopes[key];
  }

  /** Ein anderer Titel: was fuer den davor gewaehlt war, gilt nicht mehr; die Lautstaerke gehoert dem Geraet. */
  _forget(link) {
    link.swap = null;
    for (const key of ['paused', 'position']) this._unhope(link, key);
  }

  /** Schickt gleich, danach hoechstens alle ms den letzten Wert. */
  _latest(link, key, ms, send) {
    if (link.slots[key]) {
      link.slots[key].send = send;
      return;
    }
    const slot = (link.slots[key] = { send: null });
    send();
    slot.timer = setTimeout(() => {
      delete link.slots[key];
      if (slot.send && link.phase === 'on') this._latest(link, key, ms, slot.send);
    }, ms);
  }

  /** Steuert, was laeuft: die eigene Uebertragung ueber den Empfaenger, eine fremde nur ueber den Medien-Namensraum (sonst stellte er sich auf dieses Konto um). */
  _steer(link, command, options, media) {
    if (link.run) return this._tell(link, link.run, command, options);
    this._request(link, NS.media, { ...media, mediaSessionId: link.media.id }, { to: link.app.transportId }).catch(() => {});
  }

  _pause(link, value) {
    const paused = phaseOf(link) === 'paused';
    const want = typeof value === 'boolean' ? value : !paused;
    if (want === paused) return;
    this._hope(link, 'paused', want, () => (link.media?.phase === 'paused') === want);
    this._steer(link, want ? 'Pause' : 'Unpause', {}, { type: want ? 'PAUSE' : 'PLAY' });
  }

  _seek(link, ticks) {
    if (!Number.isFinite(ticks) || !this._canSeek(link)) return;
    const { run } = link;
    const to = Math.min(Math.max(0, ticks), link.media.runTimeTicks);
    this._hope(link, 'position', to, () => !isIdle(link.media) && Math.abs(link.media.positionTicks - to) < secondsToTicks(3));
    this._latest(link, 'seek', this.t.seek, () => {
      const position = ticksToSeconds(to);
      if (link.run === run && !run?.loading && !isIdle(link.media)) this._steer(link, 'Seek', { position }, { type: 'SEEK', currentTime: position });
    });
  }

  _setVolume(link, cmd) {
    const { volume } = link;
    if (!volume || volume.fixed) return;
    const isLevel = cmd.type === 'volume';
    const value = isLevel ? Math.min(1, Math.max(0, Number(cmd.level))) : cmd.value === true;
    if (Number.isNaN(value)) return;
    // Das Geraet rundet auf seine Stufen
    if (isLevel) this._hope(link, 'level', value, () => Math.abs(link.volume.level - value) <= link.volume.step);
    else this._hope(link, 'muted', value, () => link.volume.muted === value);
    this._latest(link, cmd.type, this.t.volume, () => this._request(link, NS.receiver, { type: 'SET_VOLUME', volume: isLevel ? { level: value } : { muted: value } }).catch(() => {}));
  }

  /** Andere Tonspur oder andere Untertitel (-1: aus). Bis der Wechsel angekommen ist, zaehlt kein zweiter: der Empfaenger kaeme durcheinander. */
  async _pick(link, type, index) {
    const { run, media } = link;
    if (!run?.source || link.swap) return;
    const isAudio = type === 'audio';
    if (!(index === -1 && !isAudio) && !run.source.MediaStreams.some((s) => s.Index === index && s.Type === (isAudio ? 'Audio' : 'Subtitle'))) return;
    const [asked, running] = isAudio ? ['audioIndex', 'audioIdx'] : ['subtitleIndex', 'subIdx'];
    const choice = { ...TrackWish.inside(run.choice, run.source), [asked]: index };
    if (run[running] !== index) {
      if (isAudio || Rules.needsReload(media, { subtitleIndex: index })) return this._reload(link, { choice, [running]: index });
      await this._switchText(link, run, index, () => this._tell(link, run, 'SetSubtitleStreamIndex', { index })); // so erfaehrt es auch der Server
    }
    if (run[running] === index) run.choice = choice;
  }

  /** Eine andere Textspur (index: die Untertitel, die dann gelten): send() schickt es. Fertig, wenn das Geraet sie zeigt oder nach der Frist; dann gilt sein Stand. */
  async _switchText(link, run, index, send) {
    const swap = (link.swap = { index });
    const text = Rules.textOf(link.media, index);
    this._changed();
    send();
    await this._until(link, () => link.swap !== swap || link.media?.text === text, this.t.confirm).catch(() => {});
    if (link.swap !== swap) return;
    link.swap = null;
    if (!isIdle(link.media)) run.subIdx = link.media.subtitleIndex;
    this._changed();
  }
}

module.exports = { GoogleCast };
