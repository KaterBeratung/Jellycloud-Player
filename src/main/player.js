'use strict';

const { BaseWindow, BrowserWindow, ipcMain, powerSaveBlocker } = require('electron');
const Format = require('../shared/format');
const { EventEmitter } = require('node:events');
const { MpvPlayer } = require('./mpv');
const { MpvZOrder } = require('./zorder');
const { buildMpvArgs, findMpv, probeMpv, listAudioDevices } = require('./mpv-args');
const { buildDeviceProfile, resolvePlayback, isMatroska, mpvTrackId, describeMedia } = require('./profile');
const { secondsToTicks, ticksToSeconds } = require('./jellyfin');
const Bitrate = require('../shared/bitrate');
const PlayerRules = require('../shared/player-rules');
const { PlaybackLog } = require('./playback-log');
const MediaTags = require('../shared/media-tags');
const TranscodeRules = require('../shared/transcode-rules');
const { resolveAudioOutput } = require('./audio-output');
const { buildPauseInfo } = require('./pause-info');
const { buildEpisodeList, nextEpisode } = require('./episode-list');
const { fileTracks, serverTracks } = require('./player-tracks');
const { askAgain, askWhile, sideWaits } = require('./ask-again');
const { isConnectionError, isRedirect } = require('../shared/connection-trouble');
const MovieParts = require('../shared/movie-parts');
const SeasonChoice = require('../shared/season-choice');
const TrackWish = require('../shared/track-wish');
const { entryOf, onlyConverted } = require('../shared/media');
const { coverBounds } = require('./fullscreen-bounds');
const { text } = require('../shared/app-language');

class PlayerError extends Error {
  constructor(message, code = 'PLAYER_ERROR') {
    super(message);
    this.code = code;
  }
}

/** Der Start wurde durch Schliessen (oder einen neuen Start) abgebrochen; kein Fehler fuer den Nutzer. */
class Cancelled extends Error {}

const FLUSH_MS = 150;
const POS_PUSH_MS = 500; // mpv meldet die Zeit bei jedem Bild; die Steuerung rechnet dazwischen selbst weiter
const STOP_WAIT_MS = 1500; // so lange hoechstens wartet die Oberflaeche auf die Stopped-Meldung, bevor sie ihre Listen neu laedt
const STOP_WITHIN_MS = 120000; // so lange versucht es der Player mit der Stopped-Meldung; spaeter lief der Titel vielleicht schon auf einem anderen Geraet weiter
const HELD_WITHIN_MS = 600000; // so lange wartet sie auf eine neue Anmeldung, wenn die alte abgelaufen ist
// Heimnetz-Pruefung beim Planen: Endpoint 4 s, Heimadresse 3 s, Grenzen 6 s (src/shared/jellyfin.js getStreamingLimits); danach der letzte bekannte Stand
const NETWORK_WAIT_MS = 8000;
/** So lange gilt die fuer den Start einer Serie geholte Folge (seriesTarget): der Start folgt unmittelbar, danach fragt der Player lieber neu. */
const PRIMED_MS = 15000;
// Neue Versuche nach einer Stoerung (ask-again.js): Segmente, Folgen und Teile haben Zeit, der Titel laeuft ja, ebenso die Meldung von seinem Ende (sideWaits). Auf
// die Planung eines Wechsels wartet dagegen jemand: bald noch einmal, und nach 20 s beginnt kein Versuch mehr
const PLAN_WAITS_MS = [1000, 3000, 6000];
const PLAN_WITHIN_MS = 20000;
/** So lange (ms) nach dem Wunsch darf es dauern, eine Datei zu oeffnen: so lange versucht es auch FFmpeg bei einem Server, der schweigt. */
const OPEN_WITHIN_MS = 60000;
/** So lange (s) darf das Bild beim direkten Abspielen auf Daten warten, ohne dass welche kommen; danach gilt der Strom als abgerissen (_watchStall). */
const STALL_SEC = 25;
/** So melden FFmpeg und mpv im Protokoll, dass die Verbindung zum Server weg ist. */
const LINE_CUT = /Will reconnect|Seek failed/;
/** So meldet mpv eine Spur, fuer die ihm der Decoder fehlt (AC-4, DTS-UHD); das Praefix der Zeile nennt die Art, und mpv waehlt die Spur ab (aid bzw. vid). */
const NO_DECODER = /Failed to initialize a decoder for codec/;
const DECODER_OF = { ad: 'aid', vd: 'vid' };
/** Weiter als so (s) landet kein Sprung neben seinem Ziel: dann ist es das letzte Bild, weil vom Ziel nichts kam. */
const ASTRAY_SEC = 60;
/** Erst ein Sprung weiter als so (s) vor das Ende nimmt es zurueck (_leaveEnd): was danach kommt, waere gleich wieder zu Ende. */
const LAST_SEC = 1;
/** Aufnahmen ohne Index: mpv sucht darin jede Stelle mit rund 20 Anfragen. */
const NO_INDEX = /\b(ts|m2ts|mts|mpegts)\b/i;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
/** Fuer wen eine Folgenliste geholt wurde: Server und Benutzer (Haken und Fortschritt der Liste sind seine). */
const episodeOwner = (client) => (client ? `${client.baseUrl}|${client.userId}` : null);
/** Woher die Obergrenze der Anfrage kommt (Bitrate.ceilingOrigin), wie es im Wiedergabe-Protokoll steht. */
const CEILING_ORIGIN = { server: 'Grenze des Servers', choice: 'Wahl', none: 'ohne' };
const CHANNEL_MODES = { auto: null, stereo: 'stereo', '5.1': '5.1', '7.1': '7.1' };
/** Befehle der Bedienung, die auch ohne mpv gelten: im Fehlerbild nach seinem Absturz bleiben Fenster, Vollbild, Schliessen und die Geraeteliste bedienbar. */
const WITHOUT_MPV = new Set(['window', 'fullscreen', 'close', 'cast']);
const notPlayable = () => text('Bild oder Ton lässt sich auf diesem Gerät nicht abspielen.', 'Video or audio can’t be played on this device.');
// Der Strom endet mitten im Titel und laesst sich auch nach dem Neuladen nicht fortsetzen (_streamBroke)
const streamLost = () => text('Die Verbindung zum Server ist abgerissen, bevor der Titel zu Ende war. Bitte erneut abspielen.', 'The connection to the server was lost before the title ended. Please play it again.');

/**
 * Verwaltet Wiedergabe: mpv-Prozess, Fenster (Host + Overlay), Fortschrittsmeldungen an Jellyfin,
 * Intro-Ueberspringen, Autoplay der naechsten Folge.
 *
 * Grundregel: Die Bedienung (Schliessen, Spurwechsel) wartet nie auf den Server. Meldungen laufen im Hintergrund,
 * und jeder laufende Start prueft nach jedem Schritt, ob er noch gebraucht wird (`_session`).
 */
class PlayerController extends EventEmitter {
  /**
   * @param {{getClient:()=>import('./jellyfin').JellyfinClient|null, getSettings:()=>any, saveSettings:(patch:any)=>void, paths:{preload:string, playerHtml:string, icon?:string, resources:string, appRoot:string}, getCertificates?:()=>string|null, fake?:{exe:string, prefix:string[], env:object}|null, audioProbe?:import('./audio-output').AudioOutputProbe|null}} o
   */
  constructor({ getClient, getSettings, saveSettings, getUi = null, getHostWindow = null, paths, getCertificates = null, fake = null, audioProbe = null, getLimits = null, networkNow = null, nowPlayingArt = null }) {
    super();
    // Datei mit den Zertifikaten, denen mpv beim Server trauen darf (src/main/certificates.js), oder null
    this.getCertificates = getCertificates;
    // Bild fuer „Laeuft gerade“ von Windows (src/main/now-playing-art.js): forItem(item) -> Datei oder null
    this.nowPlayingArt = nowPlayingArt;
    // Heimnetz und Grenze des Servers (JellyfinClient.getStreamingLimits, gemerkt von der Rueckseite): zuletzt bekannter Stand und der geltende (Promise;
    // fragt den Server nur, wenn nichts Feststehendes fuer dieses Netz gemerkt ist)
    this.getLimits = getLimits;
    this.networkNow = networkNow;
    this.getUi = getUi;
    this.getHostWindow = getHostWindow;
    this.getClient = getClient;
    this.getSettings = getSettings;
    this.saveSettings = saveSettings;
    this.paths = paths;
    this.fake = fake;
    this.audioProbe = audioProbe;
    this.mpv = null;
    this.host = null;
    this.overlay = null;
    this.cur = null;
    this.audio = null;
    this.state = {};
    this.pending = {};
    this.flushTimer = null;
    this.reportTimer = null;
    this.busy = false;
    this.stopping = false;
    this._session = 0;
    this.cast = null; // Stand der Uebertragung auf einen Fernseher (setCast)
    this.quality = undefined; // Qualitaet dieser Wiedergabe in Mbit/s (0 = Automatisch); undefined = Einstellung "Bitratengrenze"
    this._primed = null; // die Folge, mit der eine Serie gleich startet (seriesTarget): { item, client, at }
    this.format = undefined; // Bildformat dieser Wiedergabe (auto | fit | fill | stretch); undefined = Einstellung "Standardbild"
    // Ueberspringen und "Naechste Folge" wie in der Apple-App (Plan P22, E10; Regeln in src/shared/player-rules.js). Den Countdown zaehlt dieser Player
    // nach der Wanduhr (_countdown: { ends, total, inCredits, next }; ends null: mit "Pause" aufgehalten oder vorbei; next: siehe _awaited); im Abspann laeuft
    // das Bild dabei klein weiter (Raender von mpv, _layoutPicture).
    this.skip = PlayerRules.createSkipEngine();
    this._skipItem = null;
    this._countdown = null;
    this._cdTimer = null;
    this._pictureApplied = '';
    this._stopPromise = null;
    this._reports = new Set(); // was dem Server gerade gemeldet wird (Promises)
    this._unsent = new Set(); // Stopped-Meldungen, die er noch nicht angenommen hat (_sendStopReport): je Konto und Titel hoechstens eine
    this._wish = null; // was der laufende Wechsel laden soll (_planWish); eine Wahl, die inzwischen dazukommt, steht darin
    this._pushedPos = { at: 0, value: 0 };
    this.episodeCache = new Map();
    // Film aus mehreren Dateien (Apple-App 109.7, 112.35; Regeln in src/shared/movie-parts.js): alle Teile dieser Wiedergabe ({ owner, list }); am Ende
    // eines Teils spielt der naechste von selbst weiter, der Knopf "Teile" bietet sie zur Wahl. _partsOf: der erste Teil, wie ihn die Detailseite nennt
    // (nur er traegt PartCount; startet ein spaeterer Teil, kennt der Player die Teile sonst nicht)
    this.parts = null;
    this._partsOf = null;
    this._played = new Set(); // die Titel dieser Sitzung, die liefen (naechste Folge, Teile): "closed" nennt sie
    this._volTimer = null;
    // Wiedergabe-Protokoll (src/main/playback-log.js): warum eine Wiedergabe endet, im Datenordner unter logs\
    this.log = new PlaybackLog(paths?.logs ?? null, { days: () => this.getSettings?.()?.general?.logRetentionDays, server: () => this.getClient?.()?.baseUrl });
    // Abgerissener Strom (PlayerRules.streamInterrupted): wie oft dieser Titel schon neu geladen wurde und an welcher Stelle zuletzt
    this._streamRetry = { itemId: null, n: 0, at: 0 };
    ipcMain.on('player:cmd', (e, cmd) => {
      if (this.overlay && !this.overlay.isDestroyed() && e.sender === this.overlay.webContents) this._onCommand(cmd);
    });
    ipcMain.handle('player:pick', (e, cmd) => !!this.overlay && e.sender === this.overlay.webContents && this._onCommand(cmd) !== false);
    ipcMain.handle('player:get-state', (e) => (this.overlay && e.sender === this.overlay.webContents ? this.state : null));
  }

  get active() {
    return !!this.mpv && !this.stopping;
  }

  hasPendingReports() {
    return this._reports.size > 0;
  }

  /**
   * Was gerade laeuft, fuer Discord Rich Presence (discord-presence.js): Eintrag, Position, Laenge, Pause, Tempo. null, solange nichts laeuft (laedt, Fehler, beendet).
   * Aenderungen kommen als Ereignis "nowplaying" (Start, Pause, Tempo, Sprung, Ende); die Position selbst fragt der Empfaenger bei Bedarf ab.
   */
  nowPlaying() {
    const c = this.cur;
    const s = this.state;
    if (!c || !this.mpv || this.stopping || s.phase !== 'playing') return null;
    const duration = Number(s.duration) > 0 ? Number(s.duration) : ticksToSeconds(c.item.RunTimeTicks) || 0;
    return { item: c.item, position: Number(s.position) || 0, duration, paused: !!s.paused, speed: Number(s.speed) || 1 };
  }

  detectMpv() {
    if (this.fake) return { ok: true, exe: this.fake.exe, version: [0, 40, 0], versionText: 'fake', firstLine: 'fake mpv' };
    if (this._mpvProbe) return this._mpvProbe;
    // mpv ist fest eingebaut: nur das mitgelieferte mpv wird verwendet.
    const exe = findMpv({ resourcesPath: this.paths.resources, appRoot: this.paths.appRoot });
    const probe = exe ? probeMpv(exe) : { ok: false, error: text('Das mitgelieferte mpv fehlt (Installation beschädigt).', 'The bundled mpv is missing (damaged installation).') };
    if (probe.ok) this._mpvProbe = probe;
    return probe;
  }

  /** Audio-Ausgabegeraete laut mpv, jedes Mal neu gefragt: Kopfhoerer und Fernseher kommen und gehen. */
  async audioDevices() {
    if (this.fake) return [{ id: 'auto', name: 'Automatisch' }];
    const probe = this.detectMpv();
    if (!probe.ok) throw new PlayerError(probe.error, 'MPV_NOT_FOUND');
    return listAudioDevices(probe.exe);
  }

  // ---------- Ton-Ausgabe ----------

  _decideAudio() {
    const endpoints = this.audioProbe?.ensureFresh() ?? null;
    return resolveAudioOutput({ player: this.getSettings().player, endpoints });
  }

  /**
   * Erkanntes Ausgabegeraet und daraus gewaehlte Kanaele, fuer Einstellungen und Detailseite (ohne interne IDs). fresh: vorher neu erkennen (Einstellungen),
   * sonst gilt der letzte Stand, gleich nach dem App-Start der erste.
   */
  async audioOutput({ fresh = false } = {}) {
    await (fresh ? this.audioProbe?.refresh() : this.audioProbe?.known());
    const d = this._decideAudio();
    const p = this.getSettings().player;
    return {
      channels: d.channels,
      outChannels: d.outChannels,
      passthrough: d.passthrough,
      passthroughBlocked: d.reasons.includes('passthrough-needs-digital'),
      requestedChannels: p.audioChannels,
      reasons: d.reasons,
      device: d.device ? { name: d.device.name, channels: d.device.channels, form: d.device.form } : null
    };
  }

  /** Bitratengrenze der Einstellung in Mbit/s (0 = Automatisch). */
  _settingMbps() {
    const mbps = Number(this.getSettings().player.maxBitrateMbps);
    return mbps > 0 ? mbps : 0;
  }

  /** Gewaehlte Bitratengrenze in Mbit/s (0 = Automatisch): die Wahl im Player gilt vor der Einstellung. */
  _qualityMbps() {
    return this.quality !== undefined ? this.quality : this._settingMbps();
  }

  /**
   * Heimnetz oder Internet und die Grenze des Servers fuer die Planung (Start, naechste Folge, Neuladen, Vorschau); dauert eine Pruefung ungewoehnlich
   * lange (Server antwortet kaum), gilt der zuletzt bekannte Stand.
   */
  async currentNetwork() {
    const p = this.networkNow?.() ?? null;
    if (p) {
      const fresh = await Promise.race([Promise.resolve(p).catch(() => null), sleep(NETWORK_WAIT_MS).then(() => null)]);
      if (fresh) return fresh;
    }
    return this.getLimits?.() ?? null;
  }

  /**
   * Zustand des Qualitaetsmenues fuer den Player: { mbps, allowed, choices } (Stufen aus src/shared/bitrate.js qualityChoices). mbps ist die Wahl,
   * wie sie fuer diese Wiedergabe gilt: eine Stufe ueber der Grenze des Servers zeigt "Automatisch" (dort genau die Grenze). Die Zeile der
   * Einstellung bleibt in der Liste, auch wenn im Player etwas anderes gewaehlt ist.
   */
  _qualityState(plan) {
    const serverLimit = plan?.serverLimit ?? null;
    return {
      mbps: Bitrate.effectiveQuality(this._qualityMbps(), serverLimit),
      allowed: this.getSettings().player.allowTranscode !== false,
      choices: Bitrate.qualityChoices({ settingMbps: this._settingMbps(), serverLimit })
    };
  }

  async _awaitAudioProbe() {
    const probe = this.audioProbe;
    if (!probe || probe.get()) return;
    await Promise.race([probe.refresh(), sleep(1500)]);
  }

  // ---------- Start ----------

  /**
   * Startet die Wiedergabe. Netzwerk (Eintrag, PlaybackInfo) und der Start von mpv samt Fenstern laufen gleichzeitig.
   * @returns {Promise<boolean>} false, wenn der Start abgebrochen wurde (Schliessen waehrend des Ladens)
   */
  async play(req) {
    // Wer gleich nach "Zurueck" etwas Neues startet, wartet kurz auf das Ende des Schliessens (mpv beenden), statt abgewiesen zu werden.
    if (this._stopPromise) await this._stopPromise;
    if (this.busy) throw new PlayerError(text('Die Wiedergabe startet bereits', 'Playback is already starting'), 'BUSY');
    this.busy = true;
    const since = Date.now();
    const sid = ++this._session;
    this.log.begin({ fortsetzen: req?.resume !== false, startTicks: req?.startTicks ?? null });
    this._streamRetry = { itemId: null, n: 0, at: 0 }; // jeder neue Start hat wieder alle Versuche
    this.parts = null;
    this._partsOf = typeof req?.partsOf === 'string' && /^[0-9a-fA-F-]{8,40}$/.test(req.partsOf) ? req.partsOf : null;
    try {
      const client = this.getClient();
      if (!client) throw new PlayerError(text('Nicht angemeldet', 'Not signed in'), 'NOT_LOGGED_IN');
      if (this.mpv) this._leaveItem(); // es laeuft schon etwas
      await this._awaitAudioProbe();
      this._ensure(sid);
      this.audio = this._decideAudio();
      // Laeuft parallel zum Start von mpv. exact: der Titel kommt vom Fernseher zurueck und geht genau dort weiter
      const prepared = this._resentReport(req.itemId).then(() => this._prepare(req, { primed: true, since, noRewind: !!req.exact }));
      prepared.catch(() => {}); // Fehler erst unten auswerten, nicht als "unbehandelt" melden
      if (!this.mpv) await this._openMpv(sid);
      this._ensure(sid);
      // Einmal zum Start: wer das Vollbild verlaesst, bleibt auch bei der naechsten Folge im Fenster
      if (this.getSettings().player.fullscreenOnPlay) this.mpv?.once('file-loaded', () => this.host && !this.host.isDestroyed() && this.host.setFullScreen(true));
      await this._startItem(await prepared, sid);
      return true;
    } catch (e) {
      if (e instanceof Cancelled || this._session !== sid) return false;
      await this._teardown();
      throw e;
    } finally {
      if (this._session === sid) this.busy = false;
    }
  }

  _ensure(sid) {
    if (sid !== this._session) throw new Cancelled();
  }

  /**
   * Wie der Server diesen Eintrag liefern wuerde, ohne abzuspielen (dieselbe Anfrage wie beim Start, _prepare aendert keinen Zustand):
   * { method: 'DirectPlay' | 'DirectStream' | 'Transcode' } fuer das Wiedergabe-Tag der Detailseite (DirectStream auch, wenn der Server nur den Ton
   * wandelt und das Bild kopiert); null ohne Anmeldung.
   */
  async outlook(req) {
    if (!this.getClient()) return null;
    const p = await this._prepare({ ...req, resume: false });
    return { method: p.res.shownMethod };
  }

  /**
   * "Abspielen" einer Serie (Karten, Banner, Kontextmenue; Apple-App 122.2): welche Folge startet (SeasonChoice.seriesTarget). Die Folge kommt mit
   * ihren Mediendateien in derselben Antwort und wartet hier auf den Start, der gleich folgt: _prepare fragt sie dann nicht noch einmal ab. Bei mehreren
   * Fassungen doch: erst getItem kennt die Vorgabe des Servers fuer die, die lief.
   * Ergebnis { episode: { Id } | null, resume }.
   */
  async seriesTarget(seriesId) {
    const client = this.getClient();
    if (!client) throw new PlayerError(text('Nicht angemeldet', 'Not signed in'), 'NOT_LOGGED_IN');
    await this._resentReport(seriesId);
    const { episode, resume } = await SeasonChoice.seriesTarget(client, seriesId, { full: true });
    this._primed = episode?.MediaSources?.length === 1 ? { item: episode, client, at: Date.now() } : null;
    return { episode: episode ? { Id: episode.Id } : null, resume };
  }

  /** Die eben fuer den Serienstart geholte Folge, wenn die Anfrage sie meint: einmal, nur fuer dasselbe Konto und nur kurz danach. */
  _takePrimed(itemId, client) {
    const p = this._primed;
    if (!p || p.item.Id !== itemId) return null;
    this._primed = null;
    return p.client === client && Date.now() - p.at < PRIMED_MS ? p.item : null;
  }

  /**
   * Was ein Titel dem naechsten mitgibt (oder sich selbst, wenn er neu laedt), aus this.cur: source die laufende Fassung, wie der Eintrag sie nennt, version ihr
   * Name, choice nur, was jemand verlangt hat (track-wish.js), daneben die laufenden Nummern und die Spurliste des laufenden Plans, aus der sie stammen
   * (streams, vollstaendig, auch wenn source nur nennt, was ohne Umwandeln laeuft); unreadable: die Tonspuren dieser Fassung, die mpv nicht lesen kann
   * (_onUnreadable). Reine Daten: _planWish vergleicht sie.
   */
  _tracksOf({ item, source, streams, version, choice, audioIdx, subIdx, unreadable }) {
    return { itemId: item.Id, source, streams, version, choice, audioIdx, subIdx, unreadable };
  }

  /**
   * Ton und Untertitel fuer diese Fassung (TrackWish.choose), nach den Einstellungen und der Tonausgabe hier. convert false: der Server wandelt nichts um, obwohl
   * die Einstellung es erlaubt (TrackWish.playable).
   */
  _chooseTracks(item, offered, req, { convert = true } = {}) {
    const { player } = this.getSettings();
    const prefs = convert ? player : { ...player, allowTranscode: false };
    return TrackWish.choose(item, offered, req, { prefs, uiLang: this.getUi?.().language?.slice(0, 2), outChannels: this.audio?.outChannels });
  }

  /**
   * Nur Netzwerk, ohne mpv und ohne den Zustand zu aendern: Eintrag holen, Spuren waehlen, PlaybackInfo anfragen.
   * Die Spuren werden schon fuer die Anfrage gewaehlt: Bei einem Transcode steckt nur die angeforderte Tonspur im Strom. Ihre Nummern gelten beim Server nur mit der
   * Kennung der Fassung (TrackWish.version); sie geht deshalb immer mit.
   * primed: der Start einer Wiedergabe (play) nimmt die Folge, die seriesTarget eben geholt hat; Vorschau (outlook) und Neuladen fragen frisch.
   * since: Beginn des Starts; times nennt, wann danach die Grenze bekannt war und die Antwort des Servers stand (Wiedergabe-Protokoll).
   */
  async _prepare(req, { noRewind = false, primed = false, since = Date.now() } = {}) {
    const client = this.getClient();
    const ps = this.getSettings().player;
    const times = {};
    const mark = (name) => (times[name] = Date.now() - since);
    // Eintrag und Heimnetz-Pruefung zugleich (meist gemerkt); die Folge eines Serienstarts ist schon da
    const [item, network] = await Promise.all([
      (primed ? this._takePrimed(req.itemId, client) : null) ?? client.getItem(req.itemId),
      this.currentNetwork().then((n) => (mark('grenze'), n))
    ]);
    const startTicks = req.startTicks ?? (req.resume !== false ? item.UserData?.PlaybackPositionTicks ?? 0 : 0);
    const sources = item.MediaSources ?? [];
    const { from } = req;
    const src0 = TrackWish.version(item, req);
    const mediaSourceId = src0?.Id;
    // Eine Datei, die der Server noch nie gelesen hat (.strm), nennt ihre Spuren erst mit der Antwort
    let chosen = src0?.MediaStreams?.length ? this._chooseTracks(item, src0, req) : null;
    // Die ganze Datei oder nur diese Tonspur laesst sich nicht direkt abspielen: eine andere Tonspur laeuft danach wieder direkt
    const forceTranscode = !!req.forceTranscode || !!chosen?.unreadable?.includes(chosen.audioIndex);
    // Obergrenze der Anfrage (Plan P21): immer eine Zahl; ueber das Internet nie mehr als die Grenze des Servers, im Heimnetz keine eigene Grenze;
    // "Automatisch" ist ueber das Internet genau die Grenze des Servers, ohne sie unbegrenzt (Apple-App 122.1: keine eigene Messung mehr)
    const allowTranscode = ps.allowTranscode !== false;
    const bitrate = Bitrate.planBitrate({ quality: this._qualityMbps(), allowTranscode, network, sourceBitrate: src0?.Bitrate });
    const outChannels = this.audio?.outChannels === 2 ? 2 : 8;
    const ask = (limits) =>
      client.getPlaybackInfo(item.Id, {
        deviceProfile: buildDeviceProfile({ maxBitrate: bitrate.ceiling, maxAudioChannels: limits?.audioChannels ?? outChannels, maxHeight: limits?.height, maxFramerate: limits?.framerate, maxAudioBitrate: limits?.audioBitrate }),
        startTicks,
        maxBitrate: bitrate.ceiling,
        mediaSourceId,
        audioIndex: chosen?.audioIndex ?? undefined,
        subtitleIndex: chosen?.subtitleIndex,
        enableTranscoding: allowTranscode,
        forceTranscode
      });
    const answer = (info) => info?.MediaSources?.find((s) => s.Id === mediaSourceId) ?? info?.MediaSources?.[0];
    // Kodierte der Server das Bild wegen der Datenrate neu, fragt die App nach weniger Ton, notfalls in Stereo, wenn das Bild dann bleibt, sonst nach einer
    // Aufloesung, die zur Datenrate passt (4K mit 60 Bildern bei 8 Mbit/s schafft kaum ein Server in Echtzeit): meist gleich mit der ersten Anfrage, sonst nach
    // ihrer Antwort (Regeln in transcode-rules.js). Kopiert er das Bild von sich aus, ist nichts zu begrenzen: 4K und HDR kommen an
    const asked = forceTranscode ? null : TranscodeRules.foreseen(src0, { ceiling: bitrate.ceiling, channels: outChannels, audioIndex: chosen?.audioIndex });
    let info = await ask(asked);
    let first = answer(info);
    if (chosen && first && !first.SupportsDirectPlay && !first.SupportsDirectStream && !first.TranscodingUrl) {
      // Das Konto darf nicht umwandeln lassen. Lag es nur an einer Spur, die es bloss umgewandelt gibt, laeuft der Titel mit denen, die in der Datei stecken
      const inFile = this._chooseTracks(item, src0, req, { convert: false });
      if (inFile.audioIndex !== chosen.audioIndex || inFile.subtitleIndex !== chosen.subtitleIndex) {
        chosen = inFile;
        info = await ask(asked);
        first = answer(info);
      }
    }
    const settled = !first || !allowTranscode || (first.SupportsDirectPlay && !forceTranscode);
    let limits = settled ? null : asked;
    for (const next of settled ? [] : TranscodeRules.followUps(asked, first, { keepPicture: !forceTranscode })) {
      const again = await ask(next);
      if (!TranscodeRules.delivers(next, answer(again))) continue;
      info = again;
      limits = next;
      break;
    }
    mark('antwort');
    const res = resolvePlayback({ info, base: client.baseUrl, itemId: item.Id, mediaSourceId, deviceId: client.deviceId, forceTranscode, allowTranscode });
    if (!chosen) {
      chosen = this._chooseTracks(item, res.source, req);
      if (res.isHls) Object.assign(chosen, { audioIndex: res.defaultAudioIndex, subtitleIndex: res.defaultSubtitleIndex ?? -1 }); // diese stecken schon im Strom
    }
    // Ruecksprung beim Fortsetzen (Einstellung), nicht beim Neuladen an derselben Stelle
    const rewind = startTicks > 0 && !noRewind ? ps.resumeRewindSec ?? 0 : 0;
    if (res.isHls) res.url = TranscodeRules.withPieceLength(res.url, res.source, ticksToSeconds(item.RunTimeTicks), Math.max(0, ticksToSeconds(startTicks) - rewind));
    // Hat eine Folge dazwischen nur eine Fassung, bleibt der Name der letzten gemerkt
    const version = sources.length > 1 ? src0.Name : from?.version ?? null;
    const audioChannels = limits?.audioChannels ?? outChannels;
    return { item, startTicks, res, ...chosen, version, rewind, forced: !!req.forceTranscode, bitrate, limits, audioChannels, since, times };
  }

  async _openMpv(sid) {
    const settings = this.getSettings();
    const probe = this.detectMpv();
    if (!probe.ok) throw new PlayerError(text('Das eingebaute mpv fehlt. Bitte Jellycloud Player neu installieren.', 'The built-in mpv is missing. Please reinstall Jellycloud Player.'), 'MPV_NOT_FOUND');
    await this._createWindows();
    this._ensure(sid);
    const buf = this.host.getNativeWindowHandle();
    const wid = (buf.length >= 8 ? buf.readBigUInt64LE(0) : BigInt(buf.readUInt32LE(0))).toString();
    const pipe = `\\\\.\\pipe\\jellycloud-${process.pid}-${Date.now()}`;
    const audio = this.audio ?? this._decideAudio();
    this._certificates = this.getCertificates?.() ?? null;
    const args = buildMpvArgs({ player: settings.player, audio, pipe, wid, version: probe.version, certificates: this._certificates });
    const mpv = new MpvPlayer({
      exe: probe.exe,
      args,
      pipe,
      spawnPrefix: this.fake?.prefix ?? [],
      env: this.fake?.env ?? process.env
    });
    this.mpv = mpv;
    this.mpvInfo = { exe: probe.exe, version: probe.versionText, embedded: true };
    this._channelsMode = settings.player.audioChannels in CHANNEL_MODES ? settings.player.audioChannels : 'auto';
    // Ereignisse eines laengst beendeten mpv duerfen den Zustand einer neuen Sitzung nicht veraendern.
    const live = (fn) => (...a) => this.mpv === mpv && fn(...a);
    mpv.on('property', live((n, v) => this._onProperty(n, v)));
    mpv.on('file-loaded', live(() => this._onFileLoaded()));
    mpv.on('playback-restart', live(() => this._onFirstPicture()));
    mpv.on('end-file', live((e) => this._onEndFile(e)));
    mpv.on('log-message', live((m) => {
      const line = String(m.text ?? '').trim();
      if (LINE_CUT.test(line)) this._cutAt = Date.now();
      if (NO_DECODER.test(line) && DECODER_OF[m.prefix]) this._onUnreadable(DECODER_OF[m.prefix]);
      this.log.note('mpv', `${m.level ?? ''} [${m.prefix ?? ''}] ${line}`);
    }));
    mpv.on('exit', (e) => {
      if (this.mpv !== mpv || this.stopping) return;
      const lines = String(e.stderr ?? '').trim().split(/\r?\n/);
      this.log.note('ende', { grund: 'mpv unerwartet beendet', code: e.code ?? null, stderr: lines.slice(-3) });
      this.mpv = null;
      this._fail(text('mpv wurde unerwartet beendet', 'mpv quit unexpectedly') + (lines.at(-1) ? `: ${lines.at(-1)}` : ''));
      if (!this.overlay) this.stop(false, 'mpv unerwartet beendet');
    });
    await mpv.start();
    this._ensure(sid);
    // mpv-Fenster ueber Chromiums Hilfsfenster halten (sonst bleibt das Video schwarz); der Simulator hat kein Fenster.
    if (!this.fake && process.platform === 'win32') this.zorder = new MpvZOrder(wid).start();
    const vol = Number(settings.player.volume ?? 100);
    await Promise.all([mpv.setProperty('volume', vol), settings.player.muted ? mpv.setProperty('mute', true) : null]);
    this._ensure(sid);
    // Nicht ueberschreiben: mpv liefert die Startwerte der beobachteten Eigenschaften bereits beim Registrieren.
    this._push({
      phase: 'loading',
      volume: vol,
      mute: !!settings.player.muted,
      mpv: this.mpvInfo,
      ui: this.getUi?.() ?? {},
      cast: this.cast,
      audioCfg: this._audioCfg(audio)
    });
  }

  _audioCfg(d = this.audio) {
    return {
      mode: this._channelsMode ?? 'auto',
      device: d?.device?.name ?? null,
      deviceChannels: d?.device?.channels ?? null,
      passthrough: !!d?.passthrough,
      passthroughBlocked: !!d?.reasons?.includes('passthrough-needs-digital')
    };
  }

  /**
   * Bereitet die Fenster fuer die eingebettete Wiedergabe vor. Bevorzugt dient das Hauptfenster selbst als Host:
   * mpv fuellt dessen Flaeche, die Steuerung liegt als randloses, durchsichtiges Fenster darueber. Es oeffnet sich also
   * kein zusaetzliches Fenster (keine zweite Taskleisten-Schaltflaeche). Gibt es kein Hauptfenster, entsteht ein eigener Host.
   * Chromiums Hilfsfenster liegen ueber mpv; MpvZOrder holt das mpv-Fenster deshalb nach oben.
   */
  _createWindows() {
    const { preload, playerHtml, icon } = this.paths;
    let host = this.getHostWindow?.() ?? null;
    if (host && host.isDestroyed()) host = null;
    this.ownsHost = !host;
    if (!host) {
      host = new BaseWindow({ width: 1280, height: 720, minWidth: 640, minHeight: 360, backgroundColor: '#000000', title: 'Jellycloud Player', icon, show: false });
      host.removeMenu();
    }
    this.hostWasFullScreen = host.isFullScreen();
    const overlay = new BrowserWindow({
      parent: host,
      frame: false,
      transparent: true,
      hasShadow: false,
      resizable: false,
      movable: false,
      minimizable: false,
      maximizable: false,
      fullscreenable: false,
      skipTaskbar: true,
      show: false,
      backgroundColor: '#00000000',
      webPreferences: { preload, contextIsolation: true, sandbox: true, nodeIntegration: false }
    });
    overlay.setMenu(null);
    overlay.loadFile(playerHtml, { query: { lang: this.getUi?.().language ?? 'de' } }); // so stimmen die Beschriftungen schon vor dem ersten Zustand

    const sync = () => {
      if (overlay.isDestroyed() || host.isDestroyed() || host.isMinimized()) return;
      this._layoutPicture(); // "Automatisch" und das kleine Bild im Abspann haengen von der Flaeche ab
      // Im Vollbild ragt das Overlay ringsum etwas ueber den Bildschirm hinaus (siehe fullscreen-bounds.js): sonst bleibt bei gebrochener Skalierung ein Streifen der Taskleiste unten stehen
      const b = host.getContentBounds();
      overlay.setBounds(host.isFullScreen() ? coverBounds(b) : b);
      this.zorder?.raise();
    };
    const syncSoon = () => {
      sync();
      setTimeout(sync, 80);
      setTimeout(sync, 300);
    };
    const listeners = [];
    const on = (ev, fn) => {
      host.on(ev, fn);
      listeners.push([ev, fn]);
    };
    for (const ev of ['resize', 'move', 'maximize', 'unmaximize', 'restore', 'show']) on(ev, sync);
    for (const ev of ['enter-full-screen', 'leave-full-screen']) on(ev, syncSoon);
    on('enter-full-screen', () => this._push({ fullscreen: true }));
    on('leave-full-screen', () => this._push({ fullscreen: false }));
    for (const ev of ['maximize', 'unmaximize']) on(ev, () => this._push({ maximized: host.isMaximized() }));
    on('focus', () => !overlay.isDestroyed() && overlay.focus());
    // Beim Minimieren pausieren (und beim Wiederherstellen fortsetzen), wenn eingestellt
    on('minimize', () => {
      if (this.getSettings().player.pauseOnMinimize && this.mpv && !this.state.paused) {
        this._pausedByMinimize = true;
        this.mpv.setProperty('pause', true).catch(() => {});
      }
    });
    // Aus dem Vollbild minimiert (Win+D), kommt das Fenster als Vollbild zurueck: das meldet Electron statt "restore" (bis 1.2.142 blieb der Film dann stehen)
    for (const ev of ['restore', 'enter-full-screen']) {
      on(ev, () => {
        if (!this._pausedByMinimize || host.isMinimized()) return;
        this._pausedByMinimize = false;
        this._applyCountdown(this.skip.recount()); // vor dem Fortsetzen: das hat niemand gedrueckt, die naechste Folge beginnt also nicht sofort
        this.mpv?.setProperty('pause', false).catch(() => {});
      });
    }
    if (this.ownsHost) {
      on('close', (e) => {
        if (!this.stopping) {
          e.preventDefault();
          this.stop(false, 'Fenster geschlossen');
        }
      });
    } else {
      // Host ist das Hauptfenster: schliesst man es waehrend der Wiedergabe (X der Fensterkapsel, Taskleiste), endet mit ihm die App. Die Wiedergabe endet
      // dann wie beim eigenen Schliessen (Stelle und Ende an den Server, mpv beenden). Vorher lief sie unsichtbar weiter, die App blieb im Hintergrund und
      // der Server zeigte den Strom weiter an (Nutzerbericht 7.12.2026: pausiert, App geschlossen, Tracearr zeigt ihn noch).
      on('close', () => {
        if (!this.stopping) this.stop(false, 'Hauptfenster geschlossen');
      });
    }
    // Alt+F4 trifft die Steuerung (sie hat den Fokus): wie das Schliessen des Fensters darunter behandeln, nicht nur die Steuerung schliessen
    overlay.on('close', (e) => {
      if (this.stopping || this.overlay !== overlay || host.isDestroyed()) return;
      e.preventDefault();
      host.close();
    });
    this._offHost = () => {
      if (host.isDestroyed()) return;
      for (const [ev, fn] of listeners) host.off(ev, fn);
    };
    const shown = new Promise((resolve) => {
      let finished = false;
      const done = () => {
        if (finished) return;
        finished = true;
        if (host.isDestroyed() || overlay.isDestroyed()) return resolve();
        if (this.ownsHost) host.show();
        sync();
        overlay.showInactive();
        overlay.focus();
        resolve();
      };
      overlay.once('ready-to-show', done);
      setTimeout(done, 6000).unref?.();
    });
    overlay.webContents.on('before-input-event', (e, input) => {
      if (input.type !== 'keyDown' || input.key !== 'F11') return;
      e.preventDefault();
      if (!input.isAutoRepeat) host.setFullScreen(!host.isFullScreen()); // eine gehaltene Taste schaltet nicht hin und her
    });
    this.host = host;
    this.overlay = overlay;
    this._push({ fullscreen: host.isFullScreen(), maximized: host.isMaximized() });
    this.emit('active', true);
    return shown;
  }

  // ---------- Laden eines Eintrags ----------

  /**
   * Etwas anderes laden, solange der Player offen ist (Folge, Teil, Spur, Qualitaet, Fassung): immer nur eines zugleich. Ein anderer Titel zaehlt nicht,
   * solange der Wechsel geplant wird; Qualitaet, Spur und Fassung gehen in ihn ein (_planWish). Scheitert er, steht der Grund im Fehlerbild.
   * @param {(sid:number) => Promise<object|null>} plan was zu laden ist (_prepare), null: es bleibt beim laufenden Strom
   * @returns {false|Promise<void>} false, wenn der Wechsel nicht beginnt
   */
  _change(plan) {
    if (!this.cur || this.busy || this.stopping) return false;
    this.busy = true;
    const sid = this._session;
    const fail = (e) => {
      if (!(e instanceof Cancelled) && this._session === sid) this._fail(e.message);
    };
    return plan(sid)
      .then((prepared) => {
        if (!prepared) return;
        // Auf mpv wartet der Wechsel nicht: was der Nutzer ab jetzt waehlt, ist schon der naechste
        const loading = this._startItem(prepared, sid);
        const c = this.cur;
        loading.catch((e) => this.cur === c && fail(e));
      })
      .catch(fail)
      .finally(() => {
        if (this._session !== sid) return;
        this.busy = false;
        if (this.cur?.started && this.mpv?.prop('eof-reached')) this._onEof(); // der Titel ging waehrenddessen zu Ende
      });
  }

  /**
   * Plant einen Wechsel im laufenden Player (_prepare). Fehlt dabei nur kurz die Verbindung, versucht er es noch einige Male, solange der Player offen ist;
   * was der Server ablehnt, gilt sofort. wish: die Anfrage; die Befehle "audio", "sub" und "version" schreiben hinein, was der Nutzer inzwischen waehlt, und
   * "quality" merkt sich die Qualitaet. Geladen wird erst, was dazu passt: sonst gaelte die Wahl nicht, obwohl die Bedienung sie bestaetigt hat.
   */
  async _planWish(wish, sid, o) {
    this._wish = wish;
    const since = Date.now(); // das Protokoll zaehlt ab dem Wunsch, nicht ab dem letzten Versuch
    const chosen = () => JSON.stringify([this.quality, wish]);
    try {
      for (;;) {
        const asked = chosen();
        const wanted = () => this._session === sid && chosen() === asked;
        const planning = askAgain(() => this._prepare({ ...wish }, { ...o, since }), { waits: PLAN_WAITS_MS, within: PLAN_WITHIN_MS, again: (e) => isConnectionError(e) && !isRedirect(e.status), wanted }); // umgezogen: dort antwortet er auch gleich nicht
        const [plan] = await Promise.allSettled([planning]);
        this._ensure(sid);
        if (chosen() !== asked) continue;
        if (plan.reason) throw plan.reason;
        return plan.value;
      }
    } finally {
      if (this._wish === wish) this._wish = null;
    }
  }

  /**
   * Den laufenden Titel verlassen, weil gleich ein anderer kommt; der Server erfaehrt die Stelle im Hintergrund. mpv haelt sofort an, sonst liefen Bild und
   * Ton weiter, bis der neue da ist. Ist ein Teil eines Films zu Ende (atEnd), bleibt sein letztes Bild stehen, bis der naechste es abloest; das einer Folge
   * nicht: es schiene durch den Bildschirm "Naechste Folge". Eine Pause gilt nur dem alten Titel (mpv behielte sie), ausser das Fenster ist gerade minimiert und
   * haelt deshalb an.
   */
  _leaveItem(atEnd = false) {
    this._sendStopReport(this._takeStopReport(atEnd));
    if (!atEnd || this._countdown) this.mpv?.command('stop').catch(() => {}); // Teile haben keinen Countdown
    if (!this._pausedByMinimize) this.mpv?.setProperty('pause', false).catch(() => {});
    this._push({ phase: 'loading', error: null, skip: null, position: 0, duration: 0 });
  }

  /** Fehlerbild: die Wiedergabe ist vorbei. Der Server erfaehrt die Stelle und beendet seine Umwandlung, mpv spielt nicht weiter. */
  _fail(message) {
    this._hideCountdown();
    this._sendStopReport(this._takeStopReport());
    this.mpv?.command('stop').catch(() => {});
    this._push({ phase: 'error', error: message, skip: null });
  }

  /** Anderer Titel in derselben Sitzung (naechste Folge, Folge aus der Liste, Teil): Sprache, Untertitel und Fassung gehen mit. */
  _switchItem(req, { atEnd = false } = {}) {
    return this._change((sid) => {
      const from = this._tracksOf(this.cur);
      this._leaveItem(atEnd);
      return this._planWish({ ...req, from }, sid);
    });
  }

  /**
   * Laedt denselben Eintrag neu an der aktuellen Position, z. B. nach einem Spurwechsel im Transcode (die Spur steckt dann
   * im Strom, der Server muss neu codieren) oder als Rueckfall auf Transcode, wenn Direct Play nicht abspielbar war.
   * Bis der neue Strom geplant ist, spielt der bisherige weiter; lehnt der Server ab (etwa: dieses Konto darf nicht umwandeln), bleibt es bei ihm, und ein
   * Hinweis nennt den Grund. from: die Spuren, die weiter gelten; ohne Angabe die laufenden.
   */
  _reload(over = {}, from = null) {
    const c = this.cur;
    return this._change(async (sid) => {
      const pos = Math.max(0, this.state.position ?? c.startSec ?? 0);
      const req = { itemId: c.item.Id, mediaSourceId: c.res.mediaSourceId, startTicks: secondsToTicks(pos), resume: false, forceTranscode: c.forced, from: from ?? this._tracksOf(c), ...over };
      this._push({ phase: 'loading', error: null });
      let prepared;
      try {
        prepared = await this._planWish(req, sid, { noRewind: true });
      } catch (e) {
        if (!c.started || c.broken || this.cur !== c) throw e;
        this.quality = c.quality;
        const why = c.unplayable ? { kind: 'unplayable' } : { kind: 'unchanged', detail: e.message };
        this._push({ phase: 'playing', tracks: this._buildTracks(), notice: { ...why, at: Date.now() } });
        return null;
      }
      if (c.started && !c.broken && !c.ended && this.mpv?.prop('eof-reached')) {
        this._push({ phase: 'playing', tracks: this._buildTracks() });
        return null;
      }
      // Der bisherige Strom lief so lange weiter: der neue beginnt, wo er jetzt steht, samt einem Sprung, der noch auf mpv wartet
      prepared.startTicks = secondsToTicks(Math.max(0, this.state.position + this._takeJump()));
      this._sendStopReport(this._takeStopReport());
      return prepared;
    });
  }

  /**
   * Direkt laesst sich der Titel nicht abspielen: einmal ueber den Server, solange das erlaubt ist, mit einem Hinweis. over, from: siehe _reload.
   * @returns {boolean} false, wenn das nicht (mehr) geht
   */
  _viaServer(over, from) {
    const c = this.cur;
    if (c.res.isTranscode || c.forced || c.unreadable.includes(c.audioIdx) || this.getSettings().player.allowTranscode === false) return false;
    this._push({ notice: { kind: 'transcodeFallback', at: Date.now() } });
    this._reload(over, from);
    return true;
  }

  async _startItem(prepared, sid) {
    this._ensure(sid);
    if (!this.mpv) throw new Cancelled();
    const client = this.getClient();
    const { item, startTicks, res, rewind, source, version, choice, unreadable = [] } = prepared;
    this.dropStopReports(item.Id);
    const streams = res.source.MediaStreams ?? [];
    const audioIdx = prepared.audioIndex ?? res.defaultAudioIndex;
    const subIdx = prepared.subtitleIndex;
    const useIds = !res.isHls;
    const aid = useIds ? mpvTrackId(streams, 'Audio', audioIdx) : null;
    const sid2 = useIds ? mpvTrackId(streams, 'Subtitle', subIdx) : null;
    // Direct Play: nur Dateien neben dem Video kommen per URL. Im Strom des Servers: er liefert den gewaehlten Textuntertitel als eigene Datei.
    const externalSubs = useIds ? res.externalSubtitles : res.externalSubtitles.filter((s) => s.index === subIdx);

    // Grenze des Servers (nur ueber das Internet): sie gilt vor jeder Wahl, die App fragt nie mehr an (Plan P21). Steht in der Technik-Info und begrenzt
    // das Qualitaetsmenue; eine hoehere Wahl gilt fuer diese Wiedergabe als "Automatisch" (_qualityState). Beim Abspielen wird nichts eingeblendet.
    const plan = prepared.bitrate ?? Bitrate.planBitrate({});
    const limitBps = plan.serverLimit ?? 0;
    const serverLimit = limitBps > 0 ? { mbps: +(limitBps / 1e6).toFixed(1), exceeded: res.isTranscode && Number(res.source.Bitrate) > limitBps } : null;

    // Mit Ruecksprung kommt es auf die Sekunde nicht an: im Strom des Umwandlers beginnt der Film am Anfang eines Stuecks, das erste Bild steht unterwegs so
    // Sekunden frueher. Neuladen (Spur, Qualitaet) und ein Start ohne Ruecksprung bleiben genau, ebenso ein Strom, dessen Stuecke nicht dort beginnen, wo
    // die Liste sie nennt (loosePieces, MP4)
    const loosePieces = res.isHls ? TranscodeRules.loosePieces(res.url, res.source) : 0;
    const atPiece = !!res.isHls && rewind > 0 && !loosePieces;
    const startSec = Math.max(0, ticksToSeconds(startTicks) - (atPiece ? TranscodeRules.resumeBack(rewind, res.source, ticksToSeconds(item.RunTimeTicks)) : rewind));
    const isEpisode = item.Type === 'Episode';
    const title = isEpisode ? item.SeriesName ?? item.Name : item.Name;
    const subtitle = isEpisode
      ? Format.episodeLabel(item) // "S2 · E5 · Titel" (src/shared/format.js, wie Oberflaeche und Apple-App)
      : [item.ProductionYear, item.OfficialRating].filter(Boolean).join(' · ');

    this.cur = {
      item,
      res,
      streams,
      startSec,
      since: prepared.since,
      segments: [],
      next: null,
      lastSent: 0,
      ended: false, // zu Ende gespielt, bei endedAt (Sekunden)
      endedAt: null,
      started: false,
      forced: prepared.forced, // Umwandlung erzwungen, weil sich die Datei nicht direkt abspielen liess: bleibt beim Neuladen so
      broken: false, // der Strom ist tot (Fehler von mpv, abgerissen)
      quality: this.quality, // die Wahl, mit der er laeuft
      source, // die Fassung mit der Vorgabe des Servers und, getrennt vom Laufenden, was jemand verlangt hat (_tracksOf)
      version,
      choice,
      audioIdx, // was laeuft; null: eine Spur, die nur mpv kennt
      subIdx,
      unreadable,
      unplayable: null, // fuer den Ton ('aid') oder das Bild ('vid') dieses Ladens fehlt mpv der Decoder (_onUnreadable)
      audioChannels: prepared.audioChannels, // Kanalgrenze der Anfrage (fuer die Tags, wenn der Server selbst keine nennt)
      bitrate: plan // Obergrenze dieser Wiedergabe (planBitrate): das Qualitaetsmenue bietet nichts ueber der Grenze des Servers an
    };
    this.state.position = startSec;
    this._pushedPos = { at: 0, value: startSec };
    if (this._streamRetry.itemId !== item.Id) this._streamRetry = { itemId: item.Id, n: 0, at: 0 };
    const targets = TranscodeRules.targets(res.isHls ? res.source : null);
    this.log.note('titel', {
      art: item.Type,
      laufzeit: Math.round(ticksToSeconds(item.RunTimeTicks) || 0),
      start: Math.round(startSec),
      methode: res.method,
      hls: !!res.isHls,
      // Warum so geliefert wird (seit 1.2.111): Datenrate der Datei und des Bildes gegen die Obergrenze, die Gruende des Servers (nie seine Adresse), was die
      // App danach kleiner angefragt hat (Bild oder Ton), die Ziele des Servers fuer Bild und Ton und ob er das Bild kopiert (seit 1.2.116), die gewaehlten
      // Spuren; zeiten in ms seit dem Start (weiter mit "laeuft" und "erstes-bild")
      datei: Number(res.source.Bitrate) || null,
      bild: Number(streams.find((s) => s.Type === 'Video')?.BitRate) || null,
      gruende: targets.reasons,
      kleiner: prepared.limits ?? null,
      zielBild: targets.video || null,
      zielTon: targets.audio || null,
      bildKopiert: res.isHls ? TranscodeRules.copiesVideo(res.source) : null,
      ton: audioIdx ?? null,
      untertitel: subIdx ?? null,
      grenzeAnfrage: plan.ceiling ?? null,
      obergrenze: CEILING_ORIGIN[Bitrate.ceilingOrigin(plan)],
      grenzeServer: limitBps || null,
      heimnetz: this.getLimits?.()?.home ?? null,
      zeiten: prepared.times
    });
    // Ueberspringen und Countdown: je Eintrag neu; ein Neuladen desselben Eintrags (Spur, Qualitaet) behaelt, was schon uebersprungen ist
    if (this._skipItem !== item.Id) {
      this.skip.reset(item.Id);
      this._skipItem = item.Id;
    } else this.skip.dropCountdown();
    if (this._awaited?.Id !== item.Id) this._hideCountdown(); // auf diese Folge wartet er noch, auch beim zweiten Versuch ueber den Server
    // Folgen der Serie: die Leiste des Players soll beim Start gleich ihre endgueltige Form haben (Apple 147.20). Kennt der Player die Liste schon
    // (weitere Folge derselben Serie, Neuladen fuer Spur oder Qualitaet), gilt sie sofort; sonst steht episodes auf null = "wird geladen", die Knoepfe
    // "Naechste Folge" und "Folgen" stehen dann schon da und werden bedienbar, wenn die Liste kommt. Die frische Liste folgt in beiden Faellen (unten).
    const ofSeries = isEpisode && !!item.SeriesId;
    const known = ofSeries ? this._knownEpisodes(item.SeriesId) : null;
    const episodesNow = known ? this._applyEpisodes(this._episodesOf(known, item)) : { next: null, episodes: ofSeries ? null : [], episodeId: null };
    this._push({
      phase: 'loading',
      itemId: item.Id,
      skip: null,
      title,
      subtitle,
      isEpisode,
      pauseInfo: buildPauseInfo(item, { spoilerProtection: !!this.getSettings().general?.spoilerProtection }), // Pausenbildschirm: Logo, Beschreibung, Folge ...
      method: res.shownMethod,
      segments: [],
      ...episodesNow,
      versions: this._versionsState(item, res),
      parts: this._partsState(item), // bekannte Teile gleich (Wechsel zwischen ihnen), sonst kommen sie mit _loadParts
      trickplay: this._trickplayFor(item, res.mediaSourceId),
      jfChapters: (item.Chapters ?? []).map((c) => ({ title: c.Name, time: ticksToSeconds(c.StartPositionTicks) })),
      position: startSec,
      serverLimit, // nur zum Nachsehen (Technik-Info): beim Abspielen wird nichts eingeblendet
      // Qualitaetswahl im Player (src/shared/bitrate.js qualityChoices): Wahl (0 = Automatisch), ob Transcoding erlaubt ist, die Stufen bis zur Grenze
      // des Servers ("Automatisch" nennt sie)
      quality: this._qualityState(plan),
      tracks: this._buildTracks()
    });
    this._pushTags();

    // Segmente, Folgen und Teile laden nebenher und halten den Start nicht auf. Die Antworten gelten nur diesem Laden (c), ein Neuladen fragt selbst.
    const c = this.cur;
    this._askWhile(c, () => client.getMediaSegments(item.Id))
      .then((segs) => {
        if (this.cur !== c) return;
        // Alle Arten; was davon wirkt, entscheiden die Regeln bei jeder Zeitmeldung nach den aktuellen Einstellungen (src/shared/player-rules.js)
        c.segments = segs
          .map((s) => ({ type: s.Type, start: ticksToSeconds(s.StartTicks), end: ticksToSeconds(s.EndTicks) }))
          .filter((s) => s.end > s.start && PlayerRules.SEGMENT_TYPES.includes(s.type));
        this._pushSegments();
      })
      .catch(() => {});
    if (ofSeries) {
      this._loadEpisodes(c).then((found) => {
        if (this.cur === c) this._push(this._applyEpisodes(found));
      });
    }
    if (item.Type === 'Movie') this._loadParts(c);

    c.load = { url: res.url, headers: client.mpvHeaders(), start: startSec, atPiece, loosePieces, bridge: this._bridges(res), hls: !!res.isHls, matroska: !res.isHls && isMatroska(res.source), aid, sid: sid2, externalSubs, title: `${title} ${subtitle}`.trim() };
    await this._load(c);
    this._ensure(sid);
  }

  /** Uebergibt den Eintrag an mpv und merkt sich seine Nummer: nur ein "end-file" mit ihr gilt ihm. */
  async _load(c) {
    c.entry = await this.mpv.load(c.load);
  }

  /**
   * Liest FFmpeg die Datei selbst und ueberbrueckt so einen Abriss (mpv.js load, bridge), oder curl? Den Strom des Umwandlers liest curl, und bei https zwei
   * Arten von Dateien: ohne unsere Liste der Zertifikate (curl kennt zur Not auch die von Windows) und Aufnahmen ohne Index. FFmpeg baut fuer jede Anfrage eine
   * neue Verbindung auf, curl nimmt bei HTTP/2 dieselbe (.ts, 50 ms Umlaufzeit: 3,7 statt 1,4 s je Sprung).
   */
  _bridges(res) {
    if (res.isHls) return false;
    if (!/^https:/i.test(res.url)) return true;
    return (!!this._certificates || !!this.getSettings().player.allowSelfSigned) && !NO_INDEX.test(res.source.Container ?? '');
  }

  /**
   * Holt, was den laufenden Titel (c) begleitet: Segmente, Folgen, Teile. Bei einer Stoerung der Verbindung oder des Servers fragt der Player mit wachsendem
   * Abstand weiter, solange der Titel laeuft; sonst fehlte es wegen eines Aussetzers bis zu seinem Ende.
   */
  _askWhile(c, ask) {
    return askWhile(ask, () => this.cur === c);
  }

  /**
   * Folgen der Serie: die naechste Folge (fuer "Naechste Folge" und den Countdown) und die Liste fuer den Knopf "Folgen" im Player.
   * Immer frisch vom Server, damit die Haken und Fortschrittsbalken stimmen (eine eben gesehene Folge soll nicht mehr als ungesehen erscheinen);
   * lehnt der Server die Frage ab, gilt die zuletzt geholte Liste, ohne Liste gibt es weder naechste Folge noch Knopf.
   */
  async _loadEpisodes(c) {
    const { item } = c;
    const client = this.getClient();
    let eps = this._knownEpisodes(item.SeriesId);
    try {
      eps = await this._askWhile(c, () => client.getEpisodes(item.SeriesId));
      this.episodeCache.set(item.SeriesId, { owner: episodeOwner(client), eps });
    } catch {
      /* alte Liste (falls vorhanden) behalten */
    }
    return this._episodesOf(eps, item);
  }

  /** Zuletzt geholte Folgen einer Serie, sofern sie fuer den angemeldeten Benutzer dieses Servers geholt wurden (Haken und Fortschritt sind seine). */
  _knownEpisodes(seriesId) {
    const hit = this.episodeCache.get(seriesId);
    return hit && hit.owner === episodeOwner(this.getClient()) ? hit.eps : null;
  }

  /** Naechste Folge, Liste und die Kennung der laufenden darin (entryOf); ohne Folgen nichts davon. */
  _episodesOf(eps, item) {
    if (!eps) return { next: null, list: [] };
    const id = entryOf(eps, item)?.Id;
    return { id, next: nextEpisode(eps, id), list: buildEpisodeList(eps, { spoilerProtection: !!this.getSettings().general?.spoilerProtection }) };
  }

  /** Merkt, was der Hauptprozess selbst braucht (naechste Folge, Kennungen der uebrigen), und liefert den Zustand fuer das Steuerungsfenster. */
  _applyEpisodes({ id = null, next, list }) {
    this.cur.next = next;
    this.cur.otherEpisodes = new Set(list.map((e) => e.id).filter((other) => other !== id));
    return { next: next ? { id: next.Id, title: next.Name, label: Format.episodeNumbers(next) } : null, episodes: list, episodeId: id };
  }

  /**
   * Fassungen des laufenden Titels fuer das Menue "Qualitaet & Bildformat" (Apple-App 112.35/112.37: Abschnitt "Version"): { current, list } mit Name und
   * Bild (Aufloesung, HDR, Codec); null bei nur einer Fassung.
   */
  _versionsState(item, res) {
    const all = Array.isArray(item.MediaSources) ? item.MediaSources.filter((s) => s && s.Id) : [];
    if (all.length < 2) return null;
    return {
      current: res.mediaSourceId ?? all[0].Id,
      list: all.map((s, i) => {
        const m = describeMedia(s);
        return { id: s.Id, name: s.Name || `${i + 1}`, detail: [m.resolution, m.hdrLabel, m.videoCodec].filter(Boolean).join(' · ') };
      })
    };
  }

  /** Teile fuer den Knopf "Teile" des Players (Liste wie "Folgen": Nummer, Bild, Laufzeit, Stand), null ohne Teile. */
  _partsState(item) {
    const list = this.parts?.list;
    if (!list || !list.some((p) => p.Id === item.Id)) return null;
    return list.map((p, i) => ({
      id: p.Id,
      index: i + 1,
      tag: p.BackdropImageTags?.[0] ?? null,
      runSec: ticksToSeconds(p.RunTimeTicks) || 0,
      posSec: ticksToSeconds(p.UserData?.PlaybackPositionTicks) || 0,
      played: !!p.UserData?.Played
    }));
  }

  /**
   * Die Teile eines Films aus mehreren Dateien holen (nur der erste Teil nennt ihre Zahl; startet ein spaeterer von der Detailseite, nennt sie den ersten,
   * _partsOf). Laeuft neben dem Start; gehoert der Titel schon zu den bekannten Teilen (Wechsel, Neuladen), bleibt die Liste.
   */
  _loadParts(c) {
    const { item } = c;
    const itemId = item.Id;
    if (this.parts?.list.some((p) => p.Id === itemId)) return;
    const owner = MovieParts.hasParts(item) ? itemId : this._partsOf;
    this.parts = null;
    if (!owner) return;
    const client = this.getClient();
    this._askWhile(c, () => Promise.all([owner === itemId ? item : client.getItem(owner), client.getAdditionalParts(owner)]))
      .then(([first, more]) => {
        if (this.cur !== c) return;
        const found = MovieParts.create(first, more);
        if (!found || !found.parts.some((p) => p.Id === itemId)) return;
        this.parts = { owner, list: found.parts };
        this.log.note('teile', { anzahl: found.count, teil: found.parts.findIndex((p) => p.Id === itemId) + 1 });
        this._push({ parts: this._partsState(item) });
      })
      .catch(() => {});
  }

  /** Die Teile nach dem laufenden: am Ende des Teils spielt der erste davon weiter. */
  _upcomingParts() {
    const list = this.parts?.list ?? [];
    const i = list.findIndex((p) => p.Id === this.cur?.item.Id);
    return i >= 0 ? list.slice(i + 1) : [];
  }

  /**
   * Einen Teil des laufenden Films starten, am Anfang (Apple-App playPart/playNextPart): am Ende eines Teils der naechste (atEnd: der alte gilt dann beim Server
   * als zu Ende gesehen), aus dem Knopf "Teile" der gewaehlte. Die Teile danach folgen von selbst; ein zweiter Wechsel waehrend des Ladens zaehlt nicht.
   */
  _playPart(id, { atEnd = false } = {}) {
    const c = this.cur;
    const list = this.parts?.list ?? [];
    if (!c || this.busy || this.stopping || id === c.item.Id || !list.some((p) => p.Id === id)) return false;
    // Der eben zu Ende gespielte Teil steht in der Liste "Teile" gleich als gesehen da (der Server bestaetigt es erst mit der Meldung)
    if (atEnd) this.parts.list = list.map((p) => (p.Id === c.item.Id ? { ...p, UserData: { ...(p.UserData ?? {}), Played: true, PlaybackPositionTicks: 0 } } : p));
    this.log.note('teil', { naechster: list.findIndex((p) => p.Id === id) + 1, amEnde: atEnd });
    this._switchItem({ itemId: id, resume: false, startTicks: 0 }, { atEnd });
    return true;
  }

  _trickplayFor(item, mediaSourceId) {
    const all = item.Trickplay?.[mediaSourceId] ?? Object.values(item.Trickplay ?? {})[0];
    if (!all) return null;
    const widths = Object.keys(all).map(Number).sort((a, b) => a - b);
    const w = widths.find((x) => x >= 240) ?? widths[widths.length - 1];
    const t = all[w];
    if (!t) return null;
    return { itemId: item.Id, mediaSourceId, width: t.Width, height: t.Height, tileWidth: t.TileWidth, tileHeight: t.TileHeight, interval: t.Interval, count: t.ThumbnailCount, sheetWidth: w };
  }

  // ---------- mpv-Ereignisse ----------

  _onFileLoaded() {
    const c = this.cur;
    if (!c) return;
    c.started = true;
    const at = this.state.position; // der Anfang oder die Stelle, an die der Nutzer inzwischen springen wollte (Befehl "seek")
    const jumps = at !== c.startSec;
    if (jumps) this.mpv.seek(at).catch(() => {});
    for (const name of jumps ? ['duration'] : ['duration', 'time-pos']) this._onProperty(name, this.mpv.prop(name)); // was mpv schon vorher gemeldet hat, zaehlt erst jetzt
    this._push({ phase: 'playing' });
    if (c.unplayable) this._passToServer(c);
    this._watchStall();
    this.log.note('laeuft', { dauerMpv: Number(this.state.duration) || null, stelle: Math.round(at), nachMs: Date.now() - c.since });
    this.getClient()?.reportStart(this._payload({ PositionTicks: secondsToTicks(at) }));
    clearInterval(this.reportTimer);
    this.reportTimer = setInterval(() => this._report('TimeUpdate'), 10000);
    this._watchAudio(c);
    this._attachArtwork(c);
    const { mpv } = this;
    // Nebenher: einen Untertitel bereitzustellen dauert beim Server womoeglich laenger als das Bild
    mpv.selectTracks(() => (this.cur === c ? c.load : null)).then(() => this.cur === c && mpv.attachExternalSubs(() => (this.cur === c ? c.subIdx : null)));
  }

  /**
   * mpv fehlt der Decoder fuer den Ton ('aid') oder das Bild ('vid') (NO_DECODER). Es waehlt die Spur ab und spielt den Rest weiter, stumm oder schwarz. Die Zeile
   * kommt vor oder nach "file-loaded", auch noch einmal nach selectTracks. Hat mpv selbst eine andere Spur genommen, ist nichts zu tun.
   */
  async _onUnreadable(id) {
    const c = this.cur;
    if (!c) return;
    const { audioIdx } = c;
    const { entry } = this.mpv;
    const running = await this.mpv.getProperty(id).catch(() => 0);
    if (this.cur !== c || c.entry !== entry || c.audioIdx !== audioIdx || c.unplayable === id || Number.isInteger(running)) return;
    this.log.note('kein-decoder', { art: id === 'aid' ? 'ton' : 'bild', spur: id === 'aid' ? audioIdx : null });
    c.unplayable = id;
    if (c.started) this._passToServer(c);
  }

  /** Was mpv nicht lesen kann, wandelt der Server um: eine Tonspur, solange sie gewaehlt ist, das Bild fuer die ganze Fassung. Geht das nicht, sagt es ein Hinweis. */
  _passToServer(c) {
    const unreadable = c.unplayable === 'aid' && Number.isInteger(c.audioIdx) ? [...c.unreadable, c.audioIdx] : null;
    const over = unreadable ? {} : { forceTranscode: true };
    const wish = this._wish;
    if (wish && this.getSettings().player.allowTranscode !== false) {
      // Ein neuer Strom desselben Titels wird schon geplant: dann gilt es fuer ihn
      if (wish.mediaSourceId === c.res.mediaSourceId) Object.assign(wish, over, unreadable && { from: { ...wish.from, unreadable } });
    } else if (!this._viaServer(over, unreadable && { ...this._tracksOf(c), unreadable })) this._push({ notice: { kind: 'unplayable', at: Date.now() } });
  }

  /**
   * mpv zeigt das erste Bild dieses Ladens ("playback-restart" kommt danach auch nach jedem Sprung): erst jetzt geht der Bildschirm "Naechste Folge". Dazu fuer das
   * Protokoll, wie lange der Start gedauert hat.
   */
  _onFirstPicture() {
    const c = this.cur;
    if (!c?.started || c.shown) return;
    c.shown = true;
    if (this._awaited) this._hideCountdown();
    this.log.note('erstes-bild', { nachMs: Date.now() - c.since });
  }

  /**
   * Bild fuer „Laeuft gerade“ des Systems (Medienfenster von mpv, Apple-App 105.3): nach jedem Laden (auch beim Wechsel von Ton oder Qualitaet, dann
   * ohne neues Bild) als Cover-Spur angehaengt, nicht ausgewaehlt. Ist inzwischen etwas anderes geladen, verfaellt es.
   */
  async _attachArtwork(c) {
    const file = await this.nowPlayingArt?.forItem(c.item).catch(() => null);
    if (!file || this.cur !== c || !this.mpv) return;
    await this.mpv.commandAsync('video-add', file, 'auto', 'Jellycloud', '', 'yes').catch(() => {});
  }

  /**
   * mpv ist mit einem Eintrag fertig. "stop" meldet es auch, wenn der Player selbst wechselt oder anhaelt; dann ist es nicht (mehr) der laufende Eintrag. Ist
   * er es, kam der Befehl von aussen: "Stopp" der Tastatur oder des Medienfensters.
   */
  _onEndFile({ reason, error, entry }) {
    this.log.note('end-file', { grund: reason ?? null, fehler: error ?? null, stelle: Number(this.state.position) || 0 });
    const c = this.cur;
    if (!c) return;
    // Erst im naechsten Umlauf: kommt die Meldung zusammen mit der Antwort auf "loadfile", kennt der Player die Nummer des Eintrags noch nicht (_load), und beim
    // Start gilt das Laden noch als im Gang (busy)
    setImmediate(() => {
      if (this.cur !== c || this.stopping || entry !== c.entry) return;
      if (reason === 'stop' && entry !== undefined) return this.stop(false, 'Stopp in mpv (Tastatur oder Medienfenster)');
      if (reason !== 'error') return;
      c.broken = true;
      if (this.busy) return;
      // Dieselbe Adresse noch einmal, nur ohne das, woran es lag (sonst fehlten dem Film die Kapitel mit eigener Reihenfolge, oder ein Abriss hielte ihn an):
      // ist die Datei inzwischen etwas anderes, als der Server denkt, nach ihrem Inhalt; sonst mit curl, denn FFmpeg folgt keiner Weiterleitung (mpv-args.js). Und
      // nur bis zur Frist: auf einen Server, der schweigt, wartet curl ohne Ende
      const left = OPEN_WITHIN_MS - (Date.now() - c.since);
      const isOther = c.load?.matroska && error === 'unrecognized file format';
      if ((isOther || c.load?.bridge) && !c.started && left > 0) {
        this.log.note(isOther ? 'nach-inhalt' : 'mit-curl');
        c.broken = false;
        c.unplayable = null;
        c.load = { ...c.load, ...(isOther ? { matroska: false } : { bridge: false }) };
        this._load(c).catch(() => {});
        setTimeout(() => this.cur === c && !c.started && !c.broken && this._onEndFile({ reason: 'error', error: 'timeout', entry: c.entry }), left).unref?.();
        return;
      }
      // Direct Play ging nicht (Format, Netz, Server): einmal automatisch auf Transcode ausweichen, solange das erlaubt ist.
      if (this._viaServer({ forceTranscode: true })) return;
      this._fail(c.unplayable ? notPlayable() : text('Die Datei lässt sich nicht öffnen', 'The file couldn’t be opened') + (error ? ` (${error})` : ''));
    });
  }

  _onProperty(name, value) {
    const s = this.state;
    switch (name) {
      case 'time-pos':
        // Gilt erst, wenn der Titel geladen ist: beim Wechsel meldet mpv sonst noch die Stelle des vorigen. Reisst der Strom ab, zaehlt die Stelle davor
        if (typeof value === 'number' && this.cur?.started && !this.cur.broken) {
          // Ist der Server bei einem Sprung gerade weg, springt mpv von sich aus auf das letzte Bild: es bleibt beim Ziel, dort laedt _onEof neu
          const { aim } = this.mpv;
          if (aim !== null && Math.abs(value - aim) > ASTRAY_SEC) value = aim;
          s.position = value;
          if (aim !== null) this._leaveEnd(aim); // der Sprung kam vom Medienfenster von Windows; die eigenen haben das vorher entschieden (_seek)
          // mpv meldet die Zeit bei jedem Bild. Weitergegeben wird sie nur etwa zweimal pro Sekunde (oder sofort bei einem Sprung).
          const now = Date.now();
          const last = this._pushedPos;
          const expected = last.value + ((now - last.at) / 1000) * (s.speed ?? 1);
          if (now - last.at >= POS_PUSH_MS || Math.abs(value - expected) > 1.2 || s.paused) {
            const jumped = Math.abs(value - expected) > 1.2;
            this._pushedPos = { at: now, value };
            this._push({ position: value });
            this._tick(value);
            if (jumped && !s.paused) this.emit('nowplaying'); // Sprung (oder Stocken): der Fortschritt in Discord muss nachziehen
          }
        }
        break;
      case 'duration':
        if (typeof value === 'number' && this.cur?.started) this._push({ duration: value });
        break;
      case 'pause': {
        // Hier kommt jede Pause an, auch die von Medientasten und Medienfenster (das bedient mpv selbst); darum entscheidet sie auch ueber den Countdown
        this._push({ paused: !!value });
        if (!value) this._pausedByMinimize = false; // jemand hat im Hintergrund fortgesetzt: danach zaehlt nur noch, was er selbst waehlt
        if (!this.cur?.started) break;
        const cd = value ? this.skip.paused(this._pausedByMinimize) : this.skip.resumed();
        if (cd?.action !== 'next') this._report(value ? 'Pause' : 'Unpause'); // sonst geht nicht diese Folge weiter, sondern die naechste beginnt
        this._applyCountdown(cd);
        break;
      }
      case 'volume':
        this._push({ volume: value });
        this._persistVolume();
        break;
      case 'mute':
        this._push({ mute: !!value });
        this._persistVolume();
        break;
      case 'speed':
        this._push({ speed: value });
        break;
      case 'eof-reached':
        if (value === true && this.cur?.started) this._onEof(); // sonst galt es noch dem Eintrag davor
        break;
      case 'seeking': // das Bild nach einem Sprung oder dem Laden ist noch nicht da
      case 'paused-for-cache': // mitten im Film fehlen Daten
        if (name === 'paused-for-cache' && this.cur?.started) this.log.note('puffer', { wartet: !!value, stelle: Number(s.position) || 0 });
        this._push({ buffering: !!this.mpv.prop('seeking') || !!this.mpv.prop('paused-for-cache') });
        this._watchStall();
        break;
      case 'track-list':
        if (!this.cur && this._wish) break; // der naechste Titel wird geplant: solange stehen die Zeilen des alten im Menue (_pickTrack)
        this._push({ tracks: this._buildTracks(value ?? []) });
        break;
      case 'chapter-list':
        this._push({ chapters: (value ?? []).map((c) => ({ title: c.title, time: c.time })) });
        break;
      case 'video-params': {
        const v = value ?? {};
        this._push({
          video: {
            w: v.w,
            h: v.h,
            dw: v.dw,
            dh: v.dh,
            pixelformat: v.pixelformat,
            colormatrix: v.colormatrix,
            gamma: v.gamma,
            primaries: v.primaries,
            sigPeak: v['sig-peak'],
            hdr: v.gamma === 'pq' ? 'PQ (HDR10 / Dolby Vision)' : v.gamma === 'hlg' ? 'HLG' : 'SDR'
          }
        });
        this._layoutPicture(); // "Automatisch" und das kleine Bild richten sich nach dem Seitenverhaeltnis des Videos
        this._pushTags(); // die Aufloesung, die wirklich ankommt
        break;
      }
      case 'current-ao':
      case 'audio-out-params':
        this._push({ audioOut: this._audioOutInfo() });
        break;
      case 'hwdec-current':
      case 'current-vo':
      case 'audio-codec-name':
      case 'video-codec':
      case 'container-fps':
      case 'file-format':
      case 'video-bitrate':
      case 'audio-bitrate':
      case 'frame-drop-count':
      case 'decoder-frame-drop-count':
      case 'estimated-vf-fps':
      case 'demuxer-cache-time':
        this._push({ stats: { ...(this.state.stats ?? {}), [name]: value } });
        break;
      case 'sub-delay':
        this._push({ subDelay: value });
        break;
      case 'audio-delay':
        this._push({ audioDelay: value });
        break;
      case 'sub-scale':
        this._push({ subScale: value });
        break;
      default:
        break;
    }
  }

  /** Was mpv tatsaechlich an die Tonausgabe liefert (Kanaele, Format); null = (noch) keine Ausgabe. */
  _audioOutInfo() {
    const m = this.mpv;
    const p = m?.prop('audio-out-params');
    if (!p) return { active: false, ao: m?.prop('current-ao') ?? null };
    return {
      active: true,
      ao: m.prop('current-ao') ?? null,
      format: p.format ?? null,
      rate: p.samplerate ?? null,
      channels: p['channel-count'] ?? null,
      layout: p['hr-channels'] ?? p.channels ?? null,
      spdif: /^spdif/i.test(String(p.format ?? ''))
    };
  }

  /**
   * Spuren fuer das Menue. Im Strom des Servers kennt mpv nur die eine, dann gilt die Liste des Servers (Wechsel = neu laden); sie gilt auch, solange die Datei
   * laedt: die Wahl steht so mit dem Titel schon da. Was nur umgewandelt ankommt (onlyConverted), steht bloss da, wenn das Umwandeln erlaubt ist.
   */
  _buildTracks(list = this.mpv?.prop('track-list') ?? []) {
    const c = this.cur;
    const planned = this._wish?.from; // wird ein neuer Strom geplant, steht der Haken schon bei dem, was er bringt
    const { audioIdx, subIdx } = planned ?? c ?? {};
    const convert = this.getSettings().player.allowTranscode !== false;
    if (c && (c.res.isHls || !c.started)) return serverTracks(c.streams.filter((s) => convert || !onlyConverted(s)), audioIdx, subIdx);
    const tracks = fileTracks(list, c?.streams ?? [], (t) => this._externalIndex(t), { convert });
    if (Number.isInteger(planned?.audioIdx)) for (const r of tracks.audio) r.selected = r.id === audioIdx;
    if (Number.isInteger(planned?.subIdx)) for (const r of tracks.sub) r.selected = r.id === subIdx;
    return tracks;
  }

  /** Index beim Server zu einem angehaengten Untertitel: mpv nennt die Adresse, von der er kam. */
  _externalIndex(track) {
    return this.cur?.res.externalSubtitles.find((s) => s.url === track['external-filename'])?.index ?? -1;
  }

  /** Der Titel laeuft, und mpv hat diesen Untertitel, den der Server als Datei liefert, (noch) nicht: ein Klick auf ihn versucht es gleich neu. */
  _subtitleMissing(index) {
    const { started, res } = this.cur;
    return started && res.externalSubtitles.some((s) => s.index === index) && !this.mpv.prop('track-list')?.some((t) => this._externalIndex(t) === index);
  }

  /**
   * Eine Zeile aus dem Menue "Ton und Untertitel" gewaehlt; id: ihre Nummer beim Server ("mpv…" fuer eine Spur, die nur mpv kennt), null: Untertitel aus. Das ist
   * eine Wahl, auch wenn die Spur schon lief. Wird gerade geplant (ein neuer Strom oder der naechste Titel), gilt sie auch dort: _planWish fragt dann noch einmal.
   * Kann nur der Server die Spur liefern (onlyConverted, unreadable), wird neu geplant, ebenso danach mit einer aus der Datei; sie laeuft dann wieder direkt.
   * @returns {boolean} false, wenn sie nicht gilt
   */
  _pickTrack(type, id) {
    const c = this.cur;
    const isAudio = type === 'audio';
    const rows = this.state.tracks?.[type] ?? [];
    const row = rows.find((r) => r.id === id);
    if ((!c && !this._wish) || (!row && (isAudio || id !== null))) return false;
    const index = row ? (Number.isInteger(id) ? id : null) : -1;
    const [asked, running] = isAudio ? ['audioIndex', 'audioIdx'] : ['subtitleIndex', 'subIdx'];
    const picked = ({ source, choice }) => ({ [running]: index, choice: { ...choice, mediaSourceId: source.Id, [asked]: index } });
    if (this._wish) this._wish.from = { ...this._wish.from, ...picked(this._wish.from) };
    const needsServer = c?.streams.some((s) => s.Index === index && onlyConverted(s)) || (isAudio && c?.unreadable.includes(index));
    if (c && !c.res.isHls && !needsServer) {
      const mpvId = row ? row.mpvId ?? mpvTrackId(c.streams, isAudio ? 'Audio' : 'Subtitle', index) : null;
      Object.assign(c, picked(c));
      c.load[isAudio ? 'aid' : 'sid'] = mpvId; // laedt die Datei noch, gilt es, sobald sie da ist (selectTracks)
      if (c.started) this.mpv.setProperty(isAudio ? 'aid' : 'sid', mpvId ?? (isAudio ? 'auto' : 'no')).catch(() => {});
      if (isAudio && c.unplayable === 'aid') {
        c.unplayable = null; // ob mpv die neue Spur lesen kann, meldet es gleich
        if (c.started) this._watchAudio(c);
      }
      this._pushTags();
      this._report(isAudio ? 'AudioTrackChange' : 'SubtitleTrackChange');
    } else if (c && !this._wish) {
      const runs = index === (c[running] ?? -1) && (isAudio || !this._subtitleMissing(index));
      if (runs) Object.assign(c, picked(c));
      else if (this._reload({}, { ...this._tracksOf(c), ...picked(c) }) === false) return false;
    }
    this._push({ tracks: { ...this.state.tracks, [type]: rows.map((r) => ({ ...r, selected: r.id === id })) } });
    return true;
  }

  /** Was die Regeln fuer Ueberspringen und Countdown ueber die laufende Wiedergabe wissen muessen. */
  _skipContext(t = Number(this.state.position) || 0) {
    const c = this.cur;
    const ps = this.getSettings().player;
    return { t, duration: Number(this.state.duration) || 0, segments: c?.segments ?? [], prefs: ps, hasNext: !!c?.next, autoplayNext: ps.autoplayNext !== false, paused: !!this.state.paused, reachedEnd: !!c?.ended };
  }

  /**
   * Zeitmeldung (etwa zweimal pro Sekunde): Abschnitte ueberspringen, "Intro ueberspringen" zeigen (bei "Automatisch" mit Timer, aus dem sich der Knopf
   * fuellt) und den Countdown zur naechsten Folge im Abspann beginnen oder zuruecknehmen.
   */
  _tick(pos) {
    const c = this.cur;
    if (!c || !c.started || this.stopping) return;
    const r = this.skip.tick(this._skipContext(pos));
    if (r.skip) {
      this._seek(r.skip.to);
      this._push({ skipNotice: { type: r.skip.type, at: Date.now() } });
    }
    this._applyCountdown(r.countdown);
    const skip = r.button ? { type: r.button, timer: r.timer } : null;
    if (JSON.stringify(skip) !== JSON.stringify(this.state.skip ?? null)) this._push({ skip });
  }

  /**
   * Tags neben dem Titel (Plan P22, Y10; Regeln in src/shared/media-tags.js player): wie der Server liefert, was an Aufloesung, HDR und Ton wirklich ankommt.
   * HDR gilt als ausgegeben, solange es nicht auf SDR umgerechnet wird (Einstellung "HDR-Ausgabe"); die Aufloesung meldet mpv (beim Umsetzen die des Servers).
   * Dazu media, die Angaben der Technik-Info zur Datei, beim Ton zur laufenden Spur (bis 1.2.127 zur Standardspur: "Dolby TrueHD 7.1", waehrend Deutsch in
   * Dolby Digital 5.1 lief).
   */
  _pushTags() {
    const c = this.cur;
    if (!c) return;
    const v = this.state.video;
    const audio = (c.streams ?? []).find((s) => s.Type === 'Audio' && s.Index === c.audioIdx) ?? null;
    const tags = MediaTags.player({
      source: c.res.source,
      audio,
      delivery: MediaTags.delivery(c.res.shownMethod, c.res.url, c.audioChannels),
      hdrOutput: this.getSettings().player.hdr !== 'tonemap',
      toneMapsLocally: true, // mpv rechnet HDR selbst auf SDR um, der Server liefert auch dann das Bild der Datei
      presented: v?.w > 0 && v?.h > 0 ? { width: v.w, height: v.h } : null,
      lang: String(this.getUi?.().language ?? 'de').slice(0, 2)
    }).map((t) => ({ kind: t.kind, text: t.text, highlighted: t.highlighted }));
    const now = { tags, media: describeMedia(c.res.source, c.audioIdx) };
    if (JSON.stringify(now) !== JSON.stringify({ tags: this.state.tags, media: this.state.media })) this._push(now);
  }

  /** Abschnitte fuer die Zeitleiste: nur die Arten, die nicht aus sind. */
  _pushSegments() {
    const ps = this.getSettings().player;
    this._push({ segments: (this.cur?.segments ?? []).filter((s) => PlayerRules.skipMode(ps, s.type) !== 'off') });
  }

  /** Ergebnis der Regeln fuer den Countdown umsetzen. */
  _applyCountdown(cd) {
    if (!cd) return;
    if (cd.action === 'start') this._startCountdown(cd.seconds, cd.inCredits);
    else if (cd.action === 'hold') this._holdCountdown();
    else if (cd.action === 'hide') this._hideCountdown();
    else if (cd.action === 'continue') this._countdownAtEnd();
    else if (cd.action === 'close') this.stop(true, 'Ende des Titels');
    else if (cd.action === 'next') this._playNext();
  }

  _startCountdown(seconds, inCredits) {
    clearTimeout(this._cdTimer);
    this._countdown = { ends: Date.now() + seconds * 1000, total: seconds, inCredits };
    this._cdTimer = setTimeout(() => this._applyCountdown(this.skip.countdownFinished()), seconds * 1000);
    this._layoutPicture();
    this._push({ upnext: this._upnextState() });
  }

  /** Der Countdown lief schon im Abspann, jetzt ist die Folge zu Ende: er zaehlt weiter, das Bild ist vorbei (kein kleines Bild mehr). */
  _countdownAtEnd() {
    if (!this._countdown) return;
    this._countdown.inCredits = false;
    this._layoutPicture();
    this._push({ upnext: this._upnextState() });
  }

  /** "Pause" am Ende der Folge oder das Fenster ist minimiert: der Countdown steht, der Bildschirm "Naechste Folge" bleibt. */
  _holdCountdown() {
    clearTimeout(this._cdTimer);
    this._countdown.ends = null;
    this._push({ upnext: this._upnextState() });
  }

  /**
   * Die Folge, auf deren erstes Bild der Bildschirm "Naechste Folge" wartet; null, solange der Countdown laeuft oder steht und ohne den Bildschirm. Bis 1.2.139
   * ging er mit dem Ende des Countdowns, und bis zum ersten Bild stand das letzte der alten Folge da oder nichts. Hinaus fuehren nur das erste Bild, ein Fehler,
   * ein anderer Titel und das Schliessen, nie eine Frist.
   */
  get _awaited() {
    return this._countdown?.next ?? null;
  }

  _hideCountdown() {
    clearTimeout(this._cdTimer);
    this._cdTimer = null;
    if (!this._countdown) return;
    this._countdown = null;
    this._layoutPicture();
    this._push({ upnext: null });
  }

  /**
   * Ein Sprung zu dieser Stelle (s). War die Folge schon zu Ende und liegt die Stelle weiter als LAST_SEC davor, steht sie wieder mittendrin, und der Countdown
   * vom Ende gilt nicht mehr, ob er lief oder stand. Es zaehlt das Ziel, nicht die Zeit, die mpv meldet: nach dem Ende nennt es die des letzten Bildes, und das
   * kann lange vor dem letzten Ton stehen.
   * @returns {boolean} false: sie bleibt zu Ende
   */
  _leaveEnd(to) {
    const c = this.cur;
    if (!c?.ended) return true;
    if (to >= c.endedAt - LAST_SEC) return false;
    c.ended = false;
    this.skip.dropCountdown();
    this._hideCountdown();
    return true;
  }

  /** Springt zu dieser Stelle (s). Nach dem Ende der Folge geschieht das nur, wenn sie davor liegt. */
  _seek(to) {
    if (this._leaveEnd(to)) this.mpv?.seek(to).catch(() => {});
  }

  /** Springt um so viele Sekunden, nach dem Ende der Folge von dort aus. */
  _seekBy(by) {
    const c = this.cur;
    if (c?.ended) this._seek(Math.max(0, c.endedAt + by));
    else if (by) this.mpv?.seekBy(by).catch(() => {});
  }

  /**
   * Bildschirm "Naechste Folge": Ablauf des Countdowns, die naechste Folge (ohne Bild bei Spoilerschutz) und die Lage des kleinen Bildes. loading: er wartet auf
   * das erste Bild und nennt dabei die Folge, die laedt (deren cur.next ist schon die uebernaechste).
   */
  _upnextState() {
    const cd = this._countdown;
    const next = this._awaited ?? this.cur?.next;
    if (!cd || !next) return null;
    const hide = !!this.getSettings().general?.spoilerProtection && !next.UserData?.Played;
    return {
      ends: cd.ends,
      total: cd.total,
      inCredits: cd.inCredits,
      loading: !!this._awaited,
      rect: this._miniPicture()?.rect ?? null,
      next: { id: next.Id, label: Format.episodeNumbers(next), title: next.Name ?? '', overview: hide ? '' : String(next.Overview ?? '').slice(0, 400), imageTag: hide ? null : next.ImageTags?.Primary ?? null }
    };
  }

  /** Lage des kleinen Bildes (nur solange im Abspann der Countdown laeuft). */
  _miniPicture() {
    if (!this._countdown?.inCredits || !this.host || this.host.isDestroyed()) return null;
    const b = this.host.getContentBounds();
    return PlayerRules.miniPicture(b.width, b.height, this._videoAspect());
  }

  _videoAspect() {
    const v = this.state.video ?? {};
    return v.dw > 0 && v.dh > 0 ? v.dw / v.dh : v.w > 0 && v.h > 0 ? v.w / v.h : null;
  }

  /** Bildformat dieser Wiedergabe: die Wahl im Player, sonst das Standardbild aus den Einstellungen. */
  _formatChoice() {
    return PlayerRules.videoFormat(this.format ?? this.getSettings().player.videoFormat);
  }

  /**
   * Bild in mpv setzen: Bildformat (bei "Automatisch" nach Video und Flaeche) und, solange im Abspann der Countdown laeuft, das kleine Bild ueber die Raender
   * von mpv (video-margin-ratio-*). Nur Aenderungen gehen an mpv.
   */
  _layoutPicture() {
    const m = this.mpv;
    if (!m || !this.host || this.host.isDestroyed()) return;
    const b = this.host.getContentBounds();
    const mini = this._miniPicture();
    const margins = mini?.margins ?? { left: 0, right: 0, top: 0, bottom: 0 };
    const choice = this._formatChoice();
    const format = mini ? 'fit' : PlayerRules.resolveFormat(choice, this._videoAspect(), b.height > 0 ? b.width / b.height : null);
    const want = JSON.stringify({ margins, format });
    if (want !== this._pictureApplied) {
      this._pictureApplied = want;
      const fail = () => {};
      for (const side of ['left', 'right', 'top', 'bottom']) m.setProperty(`video-margin-ratio-${side}`, margins[side]).catch(fail);
      m.setProperty('keepaspect', format !== 'stretch').catch(fail);
      m.setProperty('panscan', format === 'fill' ? 1 : 0).catch(fail);
    }
    if (this.state.format?.choice !== choice || this.state.format?.shown !== format) this._push({ format: { choice, shown: format } });
    if (this._countdown && JSON.stringify(mini?.rect ?? null) !== JSON.stringify(this.state.upnext?.rect ?? null)) this._push({ upnext: this._upnextState() });
  }

  /**
   * Naechste Folge (Countdown abgelaufen, "Abspielen", "Weiter" oder Taste): an derselben Stelle wie der Knopf "Naechste Folge". Steht der Bildschirm, bleibt er
   * bis zum ersten Bild (_awaited), und solange beginnt hier nichts Weiteres: sonst ueberspraenge ein zweiter Druck eine Folge. Laeuft schon ein anderer Wechsel
   * (_change), kaeme es nie: dann geht er. Erst haelt mpv an, dann fallen die Raender weg, sonst wuerde das kleine Bild noch einmal gross.
   */
  _playNext() {
    if (this._awaited) return;
    const c = this.cur;
    const next = c?.next;
    if (!next || this._switchItem({ itemId: next.Id, resume: false }, { atEnd: c.ended }) === false || !this._countdown) return this._hideCountdown();
    clearTimeout(this._cdTimer);
    Object.assign(this._countdown, { ends: null, inCredits: false, next });
    this._layoutPicture();
    this._push({ subtitle: Format.episodeLabel(next), tags: [], upnext: this._upnextState() }); // der Kopf gehoert zur neuen Folge, auch ueber einer Fehlerkarte
  }

  _persistVolume(now = false) {
    clearTimeout(this._volTimer);
    this._volTimer = null;
    const save = () => {
      this._volTimer = null;
      const { volume, mute } = this.state;
      if (typeof volume === 'number') this.saveSettings({ player: { volume: Math.round(volume), muted: !!mute } });
    };
    if (now) save();
    else this._volTimer = setTimeout(save, 800);
  }

  /** Ende der Folge: Countdown zur naechsten Folge (lief er schon im Abspann, zaehlt er weiter), ohne naechste Folge schliesst der Player. */
  _onEof() {
    const c = this.cur;
    if (!c || c.ended || this.stopping) return;
    const { aim } = this.mpv; // vom Ziel des letzten Sprungs kam nichts
    const pos = aim ?? (Number(this.state.position) || 0);
    this.state.position = pos;
    const runtimeSec = ticksToSeconds(c.item.RunTimeTicks) || 0;
    this.log.note('dateiende', { stelle: pos, dauerMpv: Number(this.state.duration) || null, laufzeit: runtimeSec });
    const missed = aim !== null && !this._retriesAt(pos); // kommt auch nach dem Neuladen nichts, hoert die Datei wohl dort auf
    if (PlayerRules.streamInterrupted({ position: pos, runtimeSec, streamDuration: Number(this.state.duration) || 0, fromServerStream: !!c.res.isHls, missed })) return this._streamBroke();
    if (this.busy) return; // ein Wechsel (Spur, Qualitaet) wird noch geplant: das Ende folgt, sobald er vorbei ist (_change)
    c.ended = true;
    c.endedAt = pos;
    this._push({ skip: null });
    // Film aus mehreren Dateien: der naechste Teil spielt gleich weiter, ohne Countdown und ohne Rueckfrage (es ist derselbe Film)
    const nextPart = this._upcomingParts()[0];
    if (nextPart && this._playPart(nextPart.Id, { atEnd: true })) return;
    this._applyCountdown(this.skip.ended(this._skipContext()));
    if (this.state.paused) this._applyCountdown(this.skip.paused()); // die Pause kam mit dem letzten Bild: sie haelt auch diesen Countdown auf
  }

  /** So oft hat der Player an dieser Stelle schon neu geladen (_streamBroke); erst wer danach wieder zwei Minuten laeuft, hat neue Versuche. */
  _retriesAt(pos) {
    const { n, at } = this._streamRetry;
    return pos - at > 120 ? 0 : n;
  }

  /**
   * Der Strom ist mitten im Titel abgerissen (nicht der Film zu Ende): an derselben Stelle neu laden statt schliessen, hoechstens STREAM_RETRIES Mal kurz
   * hintereinander. Danach eine Meldung statt "am Ende beendet" (sonst gaelte der Titel als gesehen).
   */
  _streamBroke() {
    const c = this.cur;
    c.broken = true;
    if (this.busy) return; // ein neuer Strom laedt schon (Spur, Qualitaet)
    const pos = Number(this.state.position) || 0;
    const n = this._retriesAt(pos);
    if (n < PlayerRules.STREAM_RETRIES) {
      this._streamRetry = { itemId: c.item.Id, n: n + 1, at: pos };
      this.log.note('neu-laden', { stelle: pos, versuch: n + 1 });
      this._push({ notice: { kind: 'streamResume', at: Date.now() } });
      this._reload();
      return;
    }
    this.log.note('aufgegeben', { stelle: pos, versuche: n });
    this._fail(streamLost());
  }

  /**
   * Wartet das Bild auf Daten (state.buffering)? Beim direkten Abspielen verbindet sich mpv nach einem Abriss selbst neu (mpv.js load, bridge), notfalls
   * minutenlang. Kommt STALL_SEC lang nichts an, uebernimmt der Player: er laedt neu, und ist der Server weg, sagt er es. Der Strom des Umwandlers darf laenger
   * stehen: der Server rechnet vielleicht noch am naechsten Stueck. Ob etwas ankommt, zeigt das Ende des Puffers; "cache-speed" behielte bei einem Abriss den
   * letzten Wert. Gibt es noch gar keinen Puffer (gleich nach dem Laden oder einem Sprung), liest mpv eine Datei ohne Index vielleicht erst bis zur Stelle:
   * dann ist die Verbindung nur weg, wenn FFmpeg es in dieser Zeit auch gemeldet hat.
   */
  _watchStall() {
    clearInterval(this._stallTimer);
    this._stallTimer = null;
    if (!this.state.buffering || !this.cur?.started || this.cur.res.isHls) return;
    let end = null;
    let quiet = 0;
    const timer = setInterval(async () => {
      const now = await this.mpv?.getProperty('demuxer-cache-time').catch(() => null);
      if (this._stallTimer !== timer) return;
      quiet = now === end && !this.state.paused ? quiet + 1 : 0;
      end = now;
      if (quiet < STALL_SEC || (now == null && !(Date.now() - this._cutAt < STALL_SEC * 1000))) return;
      clearInterval(timer);
      this.log.note('stillstand', { stelle: Number(this.state.position) || 0 });
      this._streamBroke();
    }, 1000);
    timer.unref?.();
    this._stallTimer = timer;
  }

  // ---------- Ton: Kontrolle und Rueckfall ----------

  /**
   * Prueft kurz nach dem Start, ob mpv die Tonausgabe wirklich geoeffnet hat. Fehlt sie trotz Tonspur und laufendem Bild
   * (Geraet lehnt Bitstream, exklusiven Modus oder die Kanalzahl ab), geht es mit der sichersten Einstellung weiter:
   * PCM-Stereo im gemeinsamen Modus. Lieber Stereo als Stille. Fehlt nicht die Ausgabe, sondern der Decoder, aenderte das nichts (_onUnreadable).
   * Gezaehlt wird nur, solange etwas laeuft: bis 1.2.128 lief die Kontrolle in einer Pause ab, und der Film blieb danach stumm.
   */
  _watchAudio(c) {
    clearInterval(this._audioTimer);
    let seconds = 0;
    let silent = 0;
    this._audioTimer = setInterval(() => {
      const m = this.mpv;
      if (!m || this.cur !== c || c.unplayable === 'aid' || m.prop('audio-out-params')) return clearInterval(this._audioTimer); // die Ausgabe laeuft, oder es ist vorbei
      if (m.prop('pause') || m.prop('core-idle') !== false || m.prop('paused-for-cache')) return; // es laeuft (noch) nichts
      if (++seconds > 30) return clearInterval(this._audioTimer);
      if (!this.state.tracks?.audio?.length || ++silent < 3) return; // Datei ohne Ton
      clearInterval(this._audioTimer);
      this._audioFallback(c);
    }, 1000);
    this._audioTimer.unref?.();
  }

  /**
   * Laesst sich die Tonausgabe nicht oeffnen, waehlt mpv die Tonspur ab. Nach einer anderen Einstellung kommt der Ton erst wieder, wenn die Spur neu gewaehlt
   * wird; "ao-reload" tut ohne offene Ausgabe nichts, und "auto" steht als Option schon da (nachgemessen mit diesem mpv).
   */
  async _reopenAudio(c) {
    const m = this.mpv;
    const tracks = await m.getProperty('track-list').catch(() => null);
    const audio = tracks?.filter((t) => t.type === 'audio') ?? [];
    if (this.cur !== c || !audio.length || audio.some((t) => t.selected)) return;
    await m.setProperty('aid', (audio.find((t) => t.id === c.load.aid) ?? audio[0]).id).catch(() => {});
  }

  async _audioFallback(c) {
    const m = this.mpv;
    if (!m || this._audioFellBack) return;
    this._audioFellBack = true;
    const ignore = () => {};
    await m.setProperty('audio-spdif', '').catch(ignore);
    await m.setProperty('audio-exclusive', 'no').catch(ignore);
    await m.setProperty('audio-channels', 'stereo').catch(ignore);
    await this._reopenAudio(c);
    this._channelsMode = 'stereo';
    this.audio = { ...(this.audio ?? {}), channels: 'stereo', passthrough: false, exclusive: false, outChannels: 2 };
    this._push({ notice: { kind: 'audioFallback', at: Date.now() }, audioCfg: this._audioCfg() });
  }

  /**
   * Kanalmodus waehrend der Wiedergabe wechseln ('auto' = so, wie die Erkennung es waehlt). Gilt bis zum Ende der Sitzung; nimmt das Geraet ihn nicht an, geht es
   * nach ein paar Sekunden wieder mit Stereo weiter (_watchAudio).
   */
  async _setChannels(mode) {
    const m = this.mpv;
    if (!m || !(mode in CHANNEL_MODES)) return;
    let ch = CHANNEL_MODES[mode];
    if (ch === null) {
      const auto = resolveAudioOutput({ player: { ...this.getSettings().player, audioChannels: 'auto' }, endpoints: this.audioProbe?.get() ?? null });
      ch = auto.channels;
    }
    this._channelsMode = mode;
    const outChannels = { stereo: 2, '5.1': 6, '7.1': 8 }[ch] ?? this.audio?.outChannels ?? null;
    this.audio = { ...(this.audio ?? {}), channels: ch, outChannels };
    await m.setProperty('audio-channels', ch).catch(() => {});
    if (this.mpv !== m) return;
    this._push({ audioCfg: this._audioCfg() });
    const c = this.cur;
    this._audioFellBack = false;
    if (!c?.started) return; // sonst prueft es _onFileLoaded
    await this._reopenAudio(c);
    if (this.cur === c) this._watchAudio(c);
  }

  // ---------- Meldungen an Jellyfin ----------

  _payload(extra = {}) {
    const c = this.cur;
    const s = this.state;
    return {
      ItemId: c.item.Id,
      MediaSourceId: c.res.mediaSourceId,
      PlaySessionId: c.res.playSessionId,
      PlayMethod: c.res.method,
      CanSeek: true,
      IsPaused: !!s.paused,
      IsMuted: !!s.mute,
      VolumeLevel: Math.round(s.volume ?? 100),
      PositionTicks: secondsToTicks(s.position ?? 0),
      AudioStreamIndex: c.audioIdx ?? undefined,
      SubtitleStreamIndex: c.subIdx ?? undefined,
      ...extra
    };
  }

  _report(eventName) {
    if (!this.cur?.started) return;
    this.getClient()?.reportProgress(this._payload({ EventName: eventName }));
  }

  /** Stelle sofort an den Server, ohne etwas zu beenden (Lebenszyklus, src/shared/lifecycle.js). */
  savePosition() {
    this._report('TimeUpdate');
  }

  /**
   * Haelt den aktuellen Eintrag als beendet fest (Position, Meldung) und raeumt `cur` sofort ab, ohne zu warten.
   * Die Meldung selbst verschickt `_sendStopReport` im Hintergrund.
   */
  _takeStopReport(atEnd = false) {
    const c = this.cur;
    if (!c) return null;
    this._takeJump(); // ein noch gesammelter Sprung galt diesem Titel
    clearInterval(this.reportTimer);
    this.reportTimer = null;
    clearInterval(this._audioTimer);
    const pos = atEnd ? this.state.duration || this.state.position : this.state.position;
    const ticks = secondsToTicks(pos ?? 0);
    this.lastStopped = { itemId: c.item.Id, seriesId: c.item.SeriesId ?? null, positionTicks: ticks };
    if (c.started) this._played.add(c.item.Id);
    this.cur = null;
    this._watchStall();
    const client = this.getClient();
    if (!client) return null;
    return {
      client,
      at: Date.now(),
      stopped: this.lastStopped,
      about: [c.item.Id, c.item.SeasonId, c.item.SeriesId],
      payload: c.started ? { ItemId: c.item.Id, MediaSourceId: c.res.mediaSourceId, PlaySessionId: c.res.playSessionId, PositionTicks: ticks } : null,
      // Ende der Umsetzung bei jedem Strom, den der Server baut (Transcode und Direct Stream ueber HLS), nur die eigene (Plan P20, X6). Auch wenn der Titel
      // noch lud: der Umwandler laeuft ab der ersten Anfrage
      encoding: c.res.isHls ? c.res.playSessionId : null
    };
  }

  /**
   * Meldet dem Server im Hintergrund das Ende des Titels und danach das seiner Umwandlung. Fehlt die Verbindung (er startet gerade neu), kommt die Meldung
   * spaeter noch einmal, hoechstens STOP_WITHIN_MS lang; die Umwandlung wartet nur auf den ersten Versuch. Bis 1.2.128 gab es keinen zweiten, und "Fortsetzen"
   * begann dort, wo der Ausfall begonnen hatte. Ein Titel, der noch nicht lief (payload null), hat nichts zu melden.
   */
  _sendStopReport(snap) {
    if (!snap) return;
    const { client, payload, encoding } = snap;
    if (payload) {
      this.dropStopReports(payload.ItemId, client);
      this._unsent.add(snap);
      this._deliver(snap);
    }
    if (encoding) this._sending(Promise.resolve(snap.answered).then(() => client.stopEncoding(encoding)));
  }

  /** Merkt sich eine laufende Meldung, bis sie vorbei ist (hasPendingReports, flushReports). */
  _sending(p) {
    const done = p.catch(() => {}).finally(() => this._reports.delete(done));
    this._reports.add(done);
  }

  /**
   * Schickt eine Stopped-Meldung ab; snap.answered: der erste Versuch ist vorbei. Ist die Anmeldung abgelaufen (401), nuetzt kein Takt: die Meldung bleibt liegen
   * (snap.held), bis dasselbe Konto wieder eine Verbindung hat (connectionChanged).
   */
  _deliver(snap) {
    let answered;
    snap.answered = new Promise((r) => (answered = r));
    let via;
    const tell = async () => {
      // Inzwischen gilt womoeglich die andere Adresse desselben Profils oder eine neue Anmeldung
      const now = this.getClient();
      via = now?.userId === snap.client.userId ? now : snap.client;
      try {
        await via.reportStopped(snap.payload);
        this._unsent.delete(snap);
      } finally {
        answered();
      }
      if (snap.late) this.emit('reported', snap.stopped);
    };
    const sent = askAgain(tell, { waits: sideWaits(), within: STOP_WITHIN_MS, again: isConnectionError, wanted: () => this._unsent.has(snap) });
    this._sending(
      sent.catch((e) => {
        if (e.status !== 401) return this._unsent.delete(snap);
        snap.held = true;
        if (this.getClient() !== via) this.connectionChanged(); // die neue Anmeldung kam der Antwort zuvor
      })
    );
  }

  /** Die App hat eine neue Verbindung (Anmeldung, anderes Profil, andere Adresse): was fuer ihr Konto liegen blieb, geht jetzt hinaus. */
  connectionChanged() {
    const userId = this.getClient()?.userId;
    for (const s of this._unsent) {
      if (!s.held || s.client.userId !== userId) continue;
      s.held = false;
      s.resent = true;
      if (Date.now() - s.at > HELD_WITHIN_MS) this._unsent.delete(s);
      else this._deliver(s);
    }
  }

  /** Wer sich eben wieder angemeldet hat und gleich fortsetzt (id: Titel oder Serie), soll an der aufgehobenen Stelle beginnen: der Server muss sie erst kennen. */
  async _resentReport(id) {
    const sent = [...this._unsent].filter((s) => s.resent && s.about.includes(id)).map((s) => s.answered);
    if (sent.length) await Promise.race([Promise.all(sent), sleep(STOP_WAIT_MS)]);
  }

  /**
   * Der Titel startet neu, endet noch einmal oder jemand setzt "Gesehen" bzw. "Nicht gesehen" (id: er selbst, seine Staffel oder Serie): eine Stopped-Meldung, die
   * noch auf den Server wartet, gilt nicht mehr. Jellyfin naehme sie an, ohne die Zeit zu vergleichen, und die alte Stelle ueberschriebe den neuen Stand.
   */
  dropStopReports(id, client = this.getClient()) {
    for (const s of this._unsent) if (s.client.userId === client?.userId && s.about.includes(id)) this._unsent.delete(s);
  }

  /** Wartet (hoechstens `ms`) auf noch laufende Meldungen, z. B. vor dem Beenden der App. */
  async flushReports(ms = 3000) {
    if (!this._reports.size) return;
    await Promise.race([Promise.allSettled([...this._reports]), sleep(ms)]);
  }

  /**
   * Befehl ueber den Steuerkanal (Plan P19, src/main/remote-channel.js): Stop schliesst wie der eigene Knopf (zuerst die genaue Stelle an den Server, dann das
   * Ende einer Umsetzung); Pause, Unpause und PlayPause gelten wie die eigene Pause auch, solange geplant wird oder laedt. Andere Befehle gibt es hier nicht.
   */
  remote(command) {
    if (!this.mpv || this.stopping) return;
    this.log.note('steuerkanal', { befehl: command });
    if (command === 'Stop') {
      this.stop(false, 'Steuerkanal: Stop von einem anderen Geraet');
      return;
    }
    const want = command === 'Pause' ? true : command === 'Unpause' ? false : command === 'PlayPause' ? !this.state.paused : null;
    if (want === null) return;
    this._pausedByMinimize = false; // eine Pause von aussen bleibt auch, wenn das Fenster zurueckkommt
    this.mpv.setProperty('pause', want).catch(() => {});
  }

  // ---------- Uebertragen auf einen Fernseher (google-cast.js) ----------

  /** Stand der Uebertragung (gcast:state) fuer Symbol und Geraeteliste in der Steuerung. Ihre Befehle kommen als Ereignis "cast" heraus. */
  setCast(state) {
    this.cast = state;
    if (this.mpv) this._push({ cast: state });
  }

  /**
   * Der laufende Titel geht auf einem anderen Geraet weiter: seine Stelle und Spuren (from) in der Form eines Starts (play), und der Player schliesst. Fertig, wenn
   * der Server die Stelle von hier kennt (hoechstens STOP_WAIT_MS): danach meldet ihm das andere Geraet seine. Wird gerade ein Wechsel geplant, zieht der geplante
   * Titel um, nach dem Ende einer Folge die naechste. null, wenn nichts laeuft.
   */
  async handover() {
    const c = this.cur;
    const wish = this._wish;
    if (this.stopping || !(c || wish)) return null;
    const { mediaSourceId, from = this._tracksOf(c) } = wish ?? c.res;
    const ended = !!c?.ended;
    const next = c ? ended && c.next : { Id: wish.itemId };
    const req = next
      ? { itemId: next.Id, resume: wish?.resume ?? false, startTicks: wish?.startTicks, from }
      : { itemId: c.item.Id, mediaSourceId, startTicks: secondsToTicks(Math.max(0, (this.state.position ?? 0) + this._takeJump())), from };
    req.partsOf = this.parts?.owner ?? this._partsOf ?? undefined;
    const closed = this.stop(ended, 'geht auf einem anderen Geraet weiter');
    await this.flushReports(STOP_WAIT_MS);
    await closed;
    return req;
  }

  // ---------- Befehle des Overlays ----------

  /** Nimmt den Sprung (Sekunden, sonst 0), den schnelle Tastendruecke gerade sammeln (Befehl "seek"): ausfuehren muss ihn, wer ihn nimmt. */
  _takeJump() {
    clearTimeout(this._seekTimer);
    const by = this._seekAcc ?? 0;
    this._seekAcc = 0;
    return by;
  }

  /**
   * Ein Befehl der Bedienung. Qualitaet, Spur und Fassung gelten auch, waehrend ein Wechsel geplant wird: sie gehen in ihn ein (_wish), und geladen wird einmal.
   * Die Fassung nur, solange es derselbe Titel bleibt: ihre Kennung gehoert zu ihm.
   * @returns {false|void} false, wenn eine Wahl nicht gilt; die Bedienung bestaetigt sie dann nicht
   */
  _onCommand(cmd) {
    const m = this.mpv;
    if (typeof cmd?.type !== 'string' || (!m && !WITHOUT_MPV.has(cmd.type))) return false;
    const num = (v, lo, hi, d = 0) => (Number.isFinite(+v) ? Math.min(hi, Math.max(lo, +v)) : d);
    const fail = () => {};
    const c = this.cur;
    const built = !!c?.res.isHls; // der Server baut den Strom: eine Spur steckt darin, und jeder Sprung kostet ihn einen Neustart
    const wish = this._wish;
    switch (cmd.type) {
      case 'pause':
        m.setProperty('pause', typeof cmd.value === 'boolean' ? cmd.value : !this.state.paused).catch(fail);
        break;
      case 'seek':
        if (!c) break; // der naechste Titel wird geplant: am alten gibt es nichts mehr zu bewegen
        if (!c.started || c.broken) {
          // Solange der Strom laedt, nimmt mpv keinen Sprung an: die Leiste zeigt die Stelle schon, und dort geht es los (_onFileLoaded, _reload)
          this._push({ position: Math.max(0, cmd.to !== undefined ? num(cmd.to, 0, 1e7) : this.state.position + num(cmd.by, -36000, 36000)) });
        } else if (cmd.to !== undefined) {
          this._takeJump();
          this._seek(num(cmd.to, 0, 1e7));
        } else if (built && !c.ended) {
          // Schnelle Tastendruecke zu einem Sprung zusammenfassen; nach dem Ende gilt der erste gleich, sonst begaenne "Weiter" noch die naechste Folge
          this._seekAcc = this._takeJump() + num(cmd.by, -36000, 36000);
          this._seekTimer = setTimeout(() => this._seekBy(this._takeJump()), 300);
        } else {
          this._seekBy(num(cmd.by, -36000, 36000));
        }
        break;
      case 'volume':
        m.setProperty('volume', num(cmd.value, 0, 130, 100)).catch(fail);
        break;
      case 'mute':
        m.setProperty('mute', typeof cmd.value === 'boolean' ? cmd.value : !this.state.mute).catch(fail);
        break;
      case 'speed':
        m.setProperty('speed', num(cmd.value, 0.25, 4, 1)).catch(fail);
        break;
      case 'audio':
      case 'sub':
        return this._pickTrack(cmd.type, cmd.id);
      case 'sub-delay':
        m.setProperty('sub-delay', num(cmd.value, -60, 60)).catch(fail);
        break;
      case 'audio-delay':
        m.setProperty('audio-delay', num(cmd.value, -60, 60)).catch(fail);
        break;
      case 'sub-scale':
        m.setProperty('sub-scale', num(cmd.value, 0.3, 3, 1)).catch(fail);
        break;
      case 'channels':
        this._setChannels(String(cmd.value));
        break;
      case 'quality': {
        // Qualitaet waehrend der Wiedergabe: neue Obergrenze, der Server liefert die Datei (Direct Play) oder einen Transcode. "Automatisch" (0) ist im
        // Heimnetz ohne Grenze, ueber das Internet die Grenze des Servers. Gilt bis zum Ende der Wiedergabe (auch fuer folgende Folgen), die Einstellung
        // bleibt unveraendert. Ueber der Grenze des Servers laesst sich nichts waehlen.
        const mbps = Number(cmd.mbps);
        if (!Number.isFinite(mbps) || mbps < 0 || mbps > 500 || (!wish && (this.busy || !c))) return false;
        if (mbps > 0 && this.getSettings().player.allowTranscode === false) return false;
        if (Bitrate.exceedsLimit(mbps, c?.bitrate?.serverLimit ?? null)) return false;
        // Die Wahl gilt in jedem Fall, auch fuer die naechste Folge; neu laedt der Player nur, wenn der Strom gerade anders laeuft
        this.quality = mbps;
        if (wish) break;
        if (mbps === this.state.quality?.mbps) c.quality = mbps;
        else this._reload();
        break;
      }
      case 'stats':
        // Die Technik-Info braucht Werte, die sich bei jedem Bild aendern: nur beobachten, solange sie offen ist.
        m.observeStats(!!cmd.on);
        break;
      case 'format':
        // Bildformat dieser Wiedergabe (Menue "Qualitaet & Bildformat"); das Standardbild in den Einstellungen bleibt
        if (!PlayerRules.VIDEO_FORMATS.includes(cmd.mode)) break;
        this.format = cmd.mode;
        this._layoutPicture();
        break;
      case 'fullscreen':
        if (this.host && !this.host.isDestroyed()) this.host.setFullScreen(typeof cmd.value === 'boolean' ? cmd.value : !this.host.isFullScreen());
        break;
      case 'skip': {
        // "Intro ueberspringen" (Knopf) oder die Taste: ans Ende des Abschnitts; im Abspann mit laufendem Countdown die naechste Folge
        if (!this.cur?.started) break;
        const r = this.skip.skipPressed(this._skipContext());
        if (r?.next) this._applyCountdown(this.skip.countdownFinished());
        else if (r?.to !== undefined) {
          this._seek(r.to);
          this._push({ skip: null });
        }
        break;
      }
      case 'next':
        // "Abspielen" am Bildschirm "Naechste Folge", der Knopf in der Leiste oder die Taste N. Der Druck gilt der Folge, die dort stand: ein zweiter kommt an,
        // wenn sie schon laedt, und ueberspraenge sie sonst
        if (cmd.id !== undefined && cmd.id !== c?.next?.Id) break;
        if (this._countdown) this.skip.countdownFinished();
        this._playNext();
        break;
      case 'upnext-cancel':
        this._applyCountdown(this.skip.cancel()); // "Ausblenden"; "Schliessen" an derselben Stelle ist der Befehl 'close'
        break;
      case 'play-episode':
        // Folge aus der Liste "Folgen": nur eine Folge dieser Serie (so wie sie die Liste zuletzt bekam), ab der gemerkten Position, andere Eintraege und die laufende Folge ignorieren
        if (this.cur?.otherEpisodes?.has(cmd.id)) this._switchItem({ itemId: cmd.id, resume: true });
        break;
      case 'play-part':
        // Teil aus dem Knopf "Teile": nur ein Teil dieses Films, nicht der laufende; er beginnt am Anfang
        if (typeof cmd.id === 'string') this._playPart(cmd.id);
        break;
      case 'version': {
        // Andere Fassung (Abschnitt "Version" in "Qualitaet & Bildformat"): neu planen und an derselben Stelle weiter, eine Pause bleibt. Dieselbe
        // Sprache hat dort eine eigene Nummer: _chooseTracks sucht sie
        const known = Array.isArray(c?.item.MediaSources) && c.item.MediaSources.some((s) => s.Id === cmd.id);
        if (typeof cmd.id !== 'string' || !known || (!wish && this.busy)) return false;
        if (cmd.id === (wish ?? c.res).mediaSourceId) break;
        this.log.note('fassung', { wechsel: true });
        const version = { mediaSourceId: cmd.id, forceTranscode: cmd.id === c.res.mediaSourceId && c.forced };
        if (wish) Object.assign(wish, version);
        else this._reload(version);
        break;
      }
      case 'window': {
        // Die Windows-Fensterknoepfe liegen unter dem Video; die Steuerung stellt eigene bereit (auch Verschieben per Ziehen).
        const h = this.host;
        if (!h || h.isDestroyed()) break;
        if (cmd.action === 'drag-start') this._dragOrigin = h.isMaximized() || h.isFullScreen() ? null : h.getPosition();
        else if (cmd.action === 'drag-move') {
          if (this._dragOrigin && Number.isFinite(cmd.dx) && Number.isFinite(cmd.dy)) h.setPosition(Math.round(this._dragOrigin[0] + cmd.dx), Math.round(this._dragOrigin[1] + cmd.dy));
        } else if (cmd.action === 'minimize') h.minimize();
        else if (cmd.action === 'maximize') (h.isMaximized() ? h.unmaximize() : h.maximize());
        else if (cmd.action === 'close') h.close();
        break;
      }
      case 'ui':
        // Untertitel ueber die Steuerleiste schieben, solange sie sichtbar ist (verhindert Verdeckung)
        m.setProperty('sub-pos', cmd.visible ? Math.min(80, this.getSettings().player.subtitlePos ?? 100) : this.getSettings().player.subtitlePos ?? 100).catch(fail);
        break;
      case 'cast':
        this.emit('cast', cmd.cmd ?? {}); // Suche, Geraet, Lautstaerke dort: main.js reicht es weiter
        break;
      case 'close':
        this.stop(!!c?.ended, 'Schliessen in der Bedienung'); // nach dem Ende gilt der Titel als zu Ende gesehen
        break;
      default:
        break;
    }
  }

  // ---------- Zustand -> Overlay ----------

  _push(patch) {
    Object.assign(this.state, patch);
    Object.assign(this.pending, patch);
    if ('phase' in patch || 'paused' in patch || 'speed' in patch || 'duration' in patch) this.emit('nowplaying');
    if ('phase' in patch || 'paused' in patch) this._keepAwake();
    if (this.flushTimer) return;
    this.flushTimer = setTimeout(() => {
      this.flushTimer = null;
      const p = this.pending;
      this.pending = {};
      if (this.overlay && !this.overlay.isDestroyed() && !this.overlay.webContents.isLoading()) this.overlay.webContents.send('player:state', p);
    }, FLUSH_MS);
  }

  /** Der Bildschirm bleibt wach (Einstellung), solange etwas laedt oder laeuft; in der Pause und im Fehlerbild darf er ausgehen wie sonst auch. */
  _keepAwake() {
    const { phase, paused } = this.state;
    const awake = !!(this.mpv && this.getSettings().player.preventSleep && (phase === 'loading' || (phase === 'playing' && !paused)));
    if (awake === (this._sleepId != null)) return;
    if (awake) this._sleepId = powerSaveBlocker.start('prevent-display-sleep');
    else {
      powerSaveBlocker.stop(this._sleepId);
      this._sleepId = null;
    }
  }

  // ---------- Ende ----------

  /**
   * Beendet die Wiedergabe sofort: Position festhalten, Meldung an den Server im Hintergrund, Oberflaeche und mpv schliessen.
   * Der Server darf dabei beliebig lange brauchen. Das Ereignis "closed" folgt, sobald er auf die Meldung geantwortet hat (hoechstens STOP_WAIT_MS spaeter),
   * damit die Listen "Weiterschauen" und "Als Naechstes" nicht veraltet geladen werden. Was erst danach ankommt, auch von einem Titel davor, meldet "reported".
   */
  stop(atEnd = false, why = null) {
    if (this._stopPromise) return this._stopPromise;
    this.log.note('ende', { grund: why ?? (atEnd ? 'Ende des Titels' : 'geschlossen'), stelle: Number(this.state.position) || 0 });
    this.stopping = true;
    this._session++; // laufende Starts erkennen, dass sie nicht mehr gebraucht werden
    this.busy = false;
    this._wish = null;
    const snap = this._takeStopReport(atEnd);
    this._sendStopReport(snap);
    const info = this.lastStopped ? { ...this.lastStopped, played: [...this._played] } : null;
    this._played.clear();
    this._stopPromise = this._teardown()
      .catch(() => {})
      .then(() => {
        this.stopping = false;
        this._stopPromise = null;
      });
    const done = this._stopPromise;
    done
      .then(() => Promise.race([snap?.answered, sleep(STOP_WAIT_MS)]))
      .then(() => {
        for (const s of this._unsent) s.late = true;
        this.emit('closed', info);
      });
    return done;
  }

  /** Raeumt alles ab. Zustand wird zuerst vollstaendig uebernommen und geleert, damit ein erneuter Aufruf nichts doppelt tut. */
  async _teardown() {
    if (this._volTimer) this._persistVolume(true); // eine noch nicht gespeicherte Lautstaerke nicht verlieren
    clearTimeout(this.flushTimer);
    clearInterval(this.reportTimer);
    clearInterval(this._audioTimer);
    clearTimeout(this._seekTimer);
    clearTimeout(this._cdTimer);
    const { mpv, host, overlay, ownsHost, zorder, _offHost: offHost, _sleepId: sleepId } = this;
    this.flushTimer = this.reportTimer = this._audioTimer = this._seekTimer = null;
    this.mpv = this.host = this.overlay = this.zorder = this._offHost = this._sleepId = null;
    this.cur = null;
    this.state = {};
    this.pending = {};
    this.emit('nowplaying'); // nichts laeuft mehr
    this._pausedByMinimize = false;
    this._audioFellBack = false;
    this.quality = undefined;
    this.format = undefined;
    this._countdown = null;
    this._cdTimer = null;
    this._skipItem = null;
    this.parts = null;
    this._partsOf = null;
    this._pictureApplied = '';
    this._seekAcc = 0;
    if (!mpv && !host && !overlay) return;

    offHost?.();
    const focused = [overlay, host].some((w) => w && !w.isDestroyed() && w.isFocused());
    // Ton sofort aus, Bedienung weg, dann mpv beenden: mit dem Prozess verschwindet auch sein Videofenster.
    mpv?.setProperty('pause', true).catch(() => {});
    if (overlay && !overlay.isDestroyed()) overlay.destroy();
    try {
      await mpv?.quit();
    } catch {
      /* ignorieren */
    }
    zorder?.stop();
    if (sleepId != null) powerSaveBlocker.stop(sleepId);
    if (host && !host.isDestroyed()) {
      if (ownsHost) {
        host.removeAllListeners('close');
        host.destroy();
      } else {
        // Das Hauptfenster bleibt bestehen: Vollbild nur verlassen, wenn die Wiedergabe es erst ausgeloest hat.
        if (host.isFullScreen() && !this.hostWasFullScreen) host.setFullScreen(false);
        if (focused) host.focus(); // wer inzwischen in einem anderen Programm arbeitet, bleibt dort
      }
    }
    if (host) this.emit('active', false);
  }
}

module.exports = { PlayerController, PlayerError };
