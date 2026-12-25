'use strict';

const { BaseWindow, BrowserWindow, ipcMain, powerSaveBlocker } = require('electron');
const Format = require('../shared/format');
const { EventEmitter } = require('node:events');
const { MpvPlayer } = require('./mpv');
const { MpvZOrder } = require('./zorder');
const { buildMpvArgs, findMpv, probeMpv, listAudioDevices } = require('./mpv-args');
const { buildDeviceProfile, resolvePlayback, mpvTrackId, streamIndexFromMpvId, describeMedia, pickStreams } = require('./profile');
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
const { askAgain } = require('./ask-again');
const { isConnectionError } = require('../shared/connection-trouble');
const MovieParts = require('../shared/movie-parts');
const SeasonChoice = require('../shared/season-choice');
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
// Heimnetz-Pruefung beim Planen: Endpoint 4 s, Heimadresse 3 s, Grenzen 6 s (src/shared/jellyfin.js getStreamingLimits); danach der letzte bekannte Stand
const NETWORK_WAIT_MS = 8000;
/** So lange gilt die fuer den Start einer Serie geholte Folge (seriesTarget): der Start folgt unmittelbar, danach fragt der Player lieber neu. */
const PRIMED_MS = 15000;
// Neue Versuche nach einer Stoerung (ask-again.js): Segmente, Folgen und Teile haben Zeit, der Titel laeuft ja; am Ende fragt der Player jede Minute. Auf die
// Planung eines Wechsels wartet dagegen jemand: bald noch einmal, und nach 20 s beginnt kein Versuch mehr
function* sideWaits() {
  yield* [3000, 10000, 30000];
  for (;;) yield 60000;
}
const PLAN_WAITS_MS = [1000, 3000, 6000];
const PLAN_WITHIN_MS = 20000;
/** So lange (ms) nach dem Wunsch darf es dauern, eine Datei zu oeffnen: so lange versucht es auch FFmpeg bei einem Server, der schweigt. */
const OPEN_WITHIN_MS = 60000;
/** So lange (s) darf das Bild beim direkten Abspielen auf Daten warten, ohne dass welche kommen; danach gilt der Strom als abgerissen (_watchStall). */
const STALL_SEC = 25;
/** So melden FFmpeg und mpv im Protokoll, dass die Verbindung zum Server weg ist. */
const LINE_CUT = /Will reconnect|Seek failed/;
/** Weiter als so (s) landet kein Sprung neben seinem Ziel: dann ist es das letzte Bild, weil vom Ziel nichts kam. */
const ASTRAY_SEC = 60;
/** Aufnahmen ohne Index: mpv sucht darin jede Stelle mit rund 20 Anfragen. */
const NO_INDEX = /\b(ts|m2ts|mts|mpegts)\b/i;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
/** Fuer wen eine Folgenliste geholt wurde: Server und Benutzer (Haken und Fortschritt der Liste sind seine). */
const episodeOwner = (client) => (client ? `${client.baseUrl}|${client.userId}` : null);
/** Woher die Obergrenze der Anfrage kommt (Bitrate.ceilingOrigin), wie es im Wiedergabe-Protokoll steht. */
const CEILING_ORIGIN = { server: 'Grenze des Servers', choice: 'Wahl', none: 'ohne' };
const CHANNEL_MODES = { auto: null, stereo: 'stereo', '5.1': '5.1', '7.1': '7.1' };
/** Befehle der Bedienung, die auch ohne mpv gelten: im Fehlerbild nach seinem Absturz bleiben Fenster, Vollbild und Schliessen bedienbar. */
const WITHOUT_MPV = new Set(['window', 'fullscreen', 'close']);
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
    this.quality = undefined; // Qualitaet dieser Wiedergabe in Mbit/s (0 = Automatisch); undefined = Einstellung "Bitratengrenze"
    this._primed = null; // die Folge, mit der eine Serie gleich startet (seriesTarget): { item, client, at }
    this.format = undefined; // Bildformat dieser Wiedergabe (auto | fit | fill | stretch); undefined = Einstellung "Standardbild"
    // Ueberspringen und "Naechste Folge" wie in der Apple-App (Plan P22, E10; Regeln in src/shared/player-rules.js). Den Countdown zaehlt dieser Player
    // nach der Wanduhr (_countdown: { ends, total, inCredits }); im Abspann laeuft das Bild dabei klein weiter (Raender von mpv, _layoutPicture).
    this.skip = PlayerRules.createSkipEngine();
    this._skipItem = null;
    this._countdown = null;
    this._cdTimer = null;
    this._pictureApplied = '';
    this._stopPromise = null;
    this._reports = new Set();
    this._pushedPos = { at: 0, value: 0 };
    this.episodeCache = new Map();
    // Film aus mehreren Dateien (Apple-App 109.7, 112.35; Regeln in src/shared/movie-parts.js): alle Teile dieser Wiedergabe ({ owner, list }); am Ende
    // eines Teils spielt der naechste von selbst weiter, der Knopf "Teile" bietet sie zur Wahl. _partsOf: der erste Teil, wie ihn die Detailseite nennt
    // (nur er traegt PartCount; startet ein spaeterer Teil, kennt der Player die Teile sonst nicht)
    this.parts = null;
    this._partsOf = null;
    this._volTimer = null;
    // Wiedergabe-Protokoll (src/main/playback-log.js): warum eine Wiedergabe endet, im Datenordner unter logs\
    this.log = new PlaybackLog(paths?.logs ?? null, { days: () => this.getSettings?.()?.general?.logRetentionDays, server: () => this.getClient?.()?.baseUrl });
    // Abgerissener Strom (PlayerRules.streamInterrupted): wie oft dieser Titel schon neu geladen wurde und an welcher Stelle zuletzt
    this._streamRetry = { itemId: null, n: 0, at: 0 };
    ipcMain.on('player:cmd', (e, cmd) => {
      if (this.overlay && !this.overlay.isDestroyed() && e.sender === this.overlay.webContents) this._onCommand(cmd);
    });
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
  async _networkNow() {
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
      const prepared = this._prepare(req, { primed: true, since }); // laeuft parallel zum Start von mpv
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
   * ihren Mediendateien in derselben Antwort und wartet hier auf den Start, der gleich folgt: _prepare fragt sie dann nicht noch einmal ab.
   * Ergebnis { episode: { Id } | null, resume }.
   */
  async seriesTarget(seriesId) {
    const client = this.getClient();
    if (!client) throw new PlayerError(text('Nicht angemeldet', 'Not signed in'), 'NOT_LOGGED_IN');
    const { episode, resume } = await SeasonChoice.seriesTarget(client, seriesId, { full: true });
    this._primed = episode?.MediaSources?.length ? { item: episode, client, at: Date.now() } : null;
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
   * Nur Netzwerk, ohne mpv und ohne den Zustand zu aendern: Eintrag holen, Spuren waehlen, PlaybackInfo anfragen.
   * Die Spuren werden schon fuer die Anfrage gewaehlt: Bei einem Transcode steckt nur die angeforderte Tonspur im Strom.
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
      this._networkNow().then((n) => (mark('grenze'), n))
    ]);
    const startTicks = req.startTicks ?? (req.resume !== false ? item.UserData?.PlaybackPositionTicks ?? 0 : 0);
    const lang = this.getUi?.().language?.slice(0, 2);
    const src0 = item.MediaSources?.find((s) => s.Id === req.mediaSourceId) ?? item.MediaSources?.[0];
    const pre = src0 ? pickStreams(src0, ps, lang, this.audio?.outChannels) : {};
    const audioIndex = req.audioIndex ?? pre.audioIndex ?? undefined;
    const subtitleIndex = req.subtitleIndex ?? pre.subtitleIndex ?? undefined;
    const forceTranscode = !!req.forceTranscode;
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
        mediaSourceId: req.mediaSourceId,
        audioIndex,
        subtitleIndex,
        enableTranscoding: allowTranscode,
        forceTranscode
      });
    const answer = (from) => from?.MediaSources?.find((s) => s.Id === req.mediaSourceId) ?? from?.MediaSources?.[0];
    // Kodierte der Server das Bild wegen der Datenrate neu, fragt die App nach weniger Ton, notfalls in Stereo, wenn das Bild dann bleibt, sonst nach einer
    // Aufloesung, die zur Datenrate passt (4K mit 60 Bildern bei 8 Mbit/s schafft kaum ein Server in Echtzeit): meist gleich mit der ersten Anfrage, sonst nach
    // ihrer Antwort (Regeln in transcode-rules.js). Kopiert er das Bild von sich aus, ist nichts zu begrenzen: 4K und HDR kommen an
    const asked = forceTranscode ? null : TranscodeRules.foreseen(src0, { ceiling: bitrate.ceiling, channels: outChannels, audioIndex });
    let info = await ask(asked);
    const first = answer(info);
    const settled = !first || (first.SupportsDirectPlay && !forceTranscode);
    let limits = settled ? null : asked;
    for (const next of settled ? [] : TranscodeRules.followUps(asked, first, { keepPicture: !forceTranscode })) {
      const again = await ask(next);
      if (!TranscodeRules.delivers(next, answer(again))) continue;
      info = again;
      limits = next;
      break;
    }
    mark('antwort');
    const res = resolvePlayback({ info, base: client.baseUrl, itemId: item.Id, mediaSourceId: req.mediaSourceId, deviceId: client.deviceId, forceTranscode });
    // Ruecksprung beim Fortsetzen (Einstellung), nicht beim Neuladen an derselben Stelle
    const rewind = startTicks > 0 && !noRewind ? ps.resumeRewindSec ?? 0 : 0;
    if (res.isHls) res.url = TranscodeRules.withPieceLength(res.url, res.source, ticksToSeconds(item.RunTimeTicks), Math.max(0, ticksToSeconds(startTicks) - rewind));
    return { item, startTicks, res, audioIndex, subtitleIndex, reqAudio: req.audioIndex, reqSub: req.subtitleIndex, rewind, forced: forceTranscode, bitrate, limits, audioChannels: limits?.audioChannels ?? outChannels, since, times };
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
    on('restore', () => {
      if (this._pausedByMinimize) {
        this._pausedByMinimize = false;
        this.mpv?.setProperty('pause', false).catch(() => {});
      }
    });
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
   * Etwas anderes laden, solange der Player offen ist (Folge, Teil, Spur, Qualitaet, Fassung): immer nur eines zugleich, ein zweiter Wunsch waehrend des
   * Ladens zaehlt nicht. Scheitert es, steht der Grund im Fehlerbild.
   * @returns {false|Promise<any>} false, wenn es nicht beginnt
   */
  _change(load) {
    if (!this.cur || this.busy || this.stopping) return false;
    this.busy = true;
    const sid = this._session;
    return load(sid)
      .catch((e) => {
        if (!(e instanceof Cancelled) && this._session === sid) this._fail(e.message);
      })
      .finally(() => {
        if (this._session !== sid) return;
        this.busy = false;
        if (this.cur?.started && this.mpv?.prop('eof-reached')) this._onEof(); // der Titel ging waehrenddessen zu Ende
      });
  }

  /**
   * Plant einen Wechsel im laufenden Player (_prepare). Fehlt dabei nur kurz die Verbindung, versucht er es noch einige Male, solange der Player offen ist;
   * was der Server ablehnt, gilt sofort.
   */
  _plan(req, sid, o) {
    const since = Date.now(); // das Protokoll zaehlt ab dem Wunsch, nicht ab dem letzten Versuch
    return askAgain(() => this._prepare(req, { ...o, since }), { waits: PLAN_WAITS_MS, within: PLAN_WITHIN_MS, again: isConnectionError, wanted: () => this._session === sid });
  }

  /**
   * Den laufenden Titel verlassen, weil gleich ein anderer kommt; der Server erfaehrt die Stelle im Hintergrund. mpv haelt sofort an, sonst liefen Bild und
   * Ton weiter, bis der neue da ist. Nach dem Ende des Titels (atEnd) bleibt dagegen das letzte Bild stehen. Eine Pause gilt nur dem alten Titel (mpv behielte
   * sie), ausser das Fenster ist gerade minimiert und haelt deshalb an.
   */
  _leaveItem(atEnd = false) {
    this._sendStopReport(this._takeStopReport(atEnd));
    if (!atEnd) this.mpv?.command('stop').catch(() => {});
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

  /** Anderer Titel in derselben Sitzung (naechste Folge, Folge aus der Liste, Teil). */
  _switchItem(req, { atEnd = false } = {}) {
    return this._change(async (sid) => {
      this._leaveItem(atEnd);
      await this._startItem(await this._plan(req, sid), sid);
    });
  }

  /**
   * Laedt denselben Eintrag neu an der aktuellen Position, z. B. nach einem Spurwechsel im Transcode (die Spur steckt dann
   * im Strom, der Server muss neu codieren) oder als Rueckfall auf Transcode, wenn Direct Play nicht abspielbar war.
   * Bis der neue Strom geplant ist, spielt der bisherige weiter; lehnt der Server ab (etwa: dieses Konto darf nicht umwandeln), bleibt es bei ihm, und ein
   * Hinweis nennt den Grund. Ergebnis: ob der neue Strom laedt; null, wenn der Titel inzwischen zu Ende ist.
   */
  _reload(over = {}) {
    const c = this.cur;
    return this._change(async (sid) => {
      const pos = Math.max(0, this.state.position ?? c.startSec ?? 0);
      const req = { itemId: c.item.Id, mediaSourceId: c.res.mediaSourceId, startTicks: secondsToTicks(pos), resume: false, forceTranscode: c.forced, ...over };
      // Die Spuren bleiben, ausser der Aufruf nennt sie ausdruecklich (auch als undefined: eine andere Fassung hat eigene Spuren)
      if (!('audioIndex' in over) && c.audioIdx != null) req.audioIndex = c.audioIdx;
      if (!('subtitleIndex' in over) && c.subIdx != null) req.subtitleIndex = c.subIdx;
      this._push({ phase: 'loading', error: null });
      let prepared;
      try {
        prepared = await this._plan(req, sid, { noRewind: true });
      } catch (e) {
        if (!c.started || c.broken || this.cur !== c) throw e;
        this._push({ phase: 'playing', notice: { kind: 'unchanged', detail: e.message, at: Date.now() } });
        return false;
      }
      this._ensure(sid);
      if (c.started && !c.broken && !c.ended && this.mpv?.prop('eof-reached')) {
        this._push({ phase: 'playing' });
        return null;
      }
      // Der bisherige Strom lief so lange weiter: der neue beginnt, wo er jetzt steht, samt einem Sprung, der noch auf mpv wartet
      prepared.startTicks = secondsToTicks(Math.max(0, this.state.position + this._takeJump()));
      this._sendStopReport(this._takeStopReport());
      await this._startItem(prepared, sid);
      return true;
    });
  }

  async _startItem(prepared, sid) {
    this._ensure(sid);
    const mpv = this.mpv;
    if (!mpv) throw new Cancelled();
    const client = this.getClient();
    const ps = this.getSettings().player;
    const { item, startTicks, res, rewind } = prepared;
    const streams = res.source.MediaStreams ?? [];
    // Spuren: ausdruecklich gewaehlte zuerst, sonst nach den Sprach-Einstellungen (gleiche Logik wie die Detailseite), sonst Server-Vorgabe.
    const picked = pickStreams(res.source, ps, this.getUi?.().language?.slice(0, 2), this.audio?.outChannels);
    // Baut der Server den Strom (HLS, auch beim Direct Stream mit kopiertem Bild), zaehlt, was angefragt wurde: nur diese Tonspur steckt darin.
    const audioIdx = prepared.reqAudio ?? (res.isHls ? prepared.audioIndex : picked.audioIndex) ?? res.defaultAudioIndex;
    const subIdx = prepared.reqSub ?? (res.isHls ? prepared.subtitleIndex : picked.subtitleIndex) ?? res.defaultSubtitleIndex;
    const subStream = streams.find((s) => s.Type === 'Subtitle' && s.Index === subIdx);
    const useIds = !res.isHls;
    const aid = useIds ? mpvTrackId(streams, 'Audio', audioIdx) : null;
    const sid2 = useIds && subStream && !subStream.IsExternal ? mpvTrackId(streams, 'Subtitle', subIdx) : null;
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
      ended: false,
      started: false,
      forced: prepared.forced, // Umwandlung erzwungen, weil sich die Datei nicht direkt abspielen liess: bleibt beim Neuladen so
      broken: false, // der Strom ist tot (Fehler von mpv, abgerissen)
      audioIdx,
      subIdx,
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
    this._hideCountdown();
    // Folgen der Serie: die Leiste des Players soll beim Start gleich ihre endgueltige Form haben (Apple 147.20). Kennt der Player die Liste schon
    // (weitere Folge derselben Serie, Neuladen fuer Spur oder Qualitaet), gilt sie sofort; sonst steht episodes auf null = "wird geladen", die Knoepfe
    // "Naechste Folge" und "Folgen" stehen dann schon da und werden bedienbar, wenn die Liste kommt. Die frische Liste folgt in beiden Faellen (unten).
    const ofSeries = isEpisode && !!item.SeriesId;
    const known = ofSeries ? this._knownEpisodes(item.SeriesId) : null;
    const episodesNow = known ? this._applyEpisodes(this._episodesOf(known, item)) : { next: null, episodes: ofSeries ? null : [] };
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
      ...(res.isHls ? { tracks: this._buildTracks() } : {})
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

    c.load = { url: res.url, headers: client.mpvHeaders(), start: startSec, atPiece, loosePieces, bridge: this._bridges(res), aid, sid: sid2, externalSubs, title: `${title} ${subtitle}`.trim() };
    await mpv.load(c.load);
    this._ensure(sid);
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
    return askAgain(ask, { waits: sideWaits(), again: (e) => isConnectionError(e) || e.status >= 500, wanted: () => this.cur === c });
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

  /** Naechste Folge und Liste fuer den Player aus den Folgen der Serie; ohne Folgen keins von beidem. */
  _episodesOf(eps, item) {
    if (!eps) return { next: null, list: [] };
    return { next: nextEpisode(eps, item.Id), list: buildEpisodeList(eps, { spoilerProtection: !!this.getSettings().general?.spoilerProtection }) };
  }

  /** Merkt, was der Hauptprozess selbst braucht (naechste Folge, Kennungen der Serie), und liefert den Zustand fuer das Steuerungsfenster. */
  _applyEpisodes({ next, list }) {
    this.cur.next = next;
    this.cur.episodeIds = new Set(list.map((e) => e.id));
    return { next: next ? { id: next.Id, title: next.Name, label: Format.episodeNumbers(next) } : null, episodes: list };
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
    this._watchStall();
    this.log.note('laeuft', { dauerMpv: Number(this.state.duration) || null, stelle: Math.round(at), nachMs: Date.now() - c.since });
    this.getClient()?.reportStart(this._payload({ PositionTicks: secondsToTicks(at) }));
    clearInterval(this.reportTimer);
    this.reportTimer = setInterval(() => this._report('TimeUpdate'), 10000);
    this._watchAudio(c);
    this._attachArtwork(c);
    this.mpv.attachExternalSubs(() => (this.cur === c ? c.subIdx : null)); // nebenher: einen Untertitel bereitzustellen dauert beim Server womoeglich laenger als das Bild
  }

  /** mpv zeigt das erste Bild dieses Ladens ("playback-restart" kommt danach auch nach jedem Sprung): wie lange der Start gedauert hat, fuer das Protokoll. */
  _onFirstPicture() {
    const c = this.cur;
    if (!c?.started || c.shown) return;
    c.shown = true;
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

  _onEndFile({ reason, error }) {
    this.log.note('end-file', { grund: reason ?? null, fehler: error ?? null, stelle: Number(this.state.position) || 0 });
    const c = this.cur;
    if (reason !== 'error' || !c) return;
    c.broken = true;
    // Erst im naechsten Umlauf: kommt der Fehler zusammen mit der Antwort auf "loadfile", gilt das Laden sonst noch als im Gang (busy)
    setImmediate(() => {
      if (this.cur !== c || this.busy || this.stopping) return;
      // FFmpeg oeffnet nicht alles, was curl oeffnet: es folgt keiner Weiterleitung (mpv-args.js). Also dieselbe Adresse noch einmal mit curl, aber nur bis zur
      // Frist: auf einen Server, der schweigt, wartet curl ohne Ende
      const left = OPEN_WITHIN_MS - (Date.now() - c.since);
      if (c.load?.bridge && !c.started && left > 0) {
        this.log.note('mit-curl');
        c.broken = false;
        c.load = { ...c.load, bridge: false };
        this.mpv?.load(c.load).catch(() => {});
        setTimeout(() => this.cur === c && !c.started && !c.broken && this._onEndFile({ reason: 'error', error: 'timeout' }), left).unref?.();
        return;
      }
      // Direct Play ging nicht (Format, Netz, Server): einmal automatisch auf Transcode ausweichen, solange das erlaubt ist.
      if (!c.res.isTranscode && !c.forced && this.getSettings().player.allowTranscode !== false) {
        c.forced = true;
        this._push({ notice: { kind: 'transcodeFallback', at: Date.now() } });
        this._reload();
      } else this._fail(text('Die Datei lässt sich nicht öffnen', 'The file couldn’t be opened') + (error ? ` (${error})` : ''));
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
      case 'pause':
        this._push({ paused: !!value });
        if (this.cur?.started) this._report(value ? 'Pause' : 'Unpause');
        if (value && this.cur?.started) this._applyCountdown(this.skip.paused());
        break;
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
        if (value === true) this._onEof();
        else if (value === false && this.cur?.ended) {
          // nach dem Ende zurueckgesprungen: die Folge laeuft wieder, der Countdown vom Ende gilt nicht mehr
          this.cur.ended = false;
          if (this._countdown && !this._countdown.inCredits) {
            this.skip.dropCountdown();
            this._hideCountdown();
          }
        }
        break;
      case 'seeking': // das Bild nach einem Sprung oder dem Laden ist noch nicht da
      case 'paused-for-cache': // mitten im Film fehlen Daten
        if (name === 'paused-for-cache' && this.cur?.started) this.log.note('puffer', { wartet: !!value, stelle: Number(s.position) || 0 });
        this._push({ buffering: !!this.mpv.prop('seeking') || !!this.mpv.prop('paused-for-cache') });
        this._watchStall();
        break;
      case 'track-list':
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

  /** Spuren fuer das Menue: im Strom des Servers kennt mpv nur die eine, dann gilt die Liste des Servers (Wechsel = neu laden). */
  _buildTracks(list) {
    const c = this.cur;
    return c?.res.isHls ? serverTracks(c.streams, c.audioIdx, c.subIdx) : fileTracks(list, c?.streams ?? [], (t) => this._externalIndex(t));
  }

  /** Index beim Server zu einem angehaengten Untertitel: mpv nennt die Adresse, von der er kam. */
  _externalIndex(track) {
    return this.cur?.res.externalSubtitles.find((s) => s.url === track['external-filename'])?.index ?? -1;
  }

  /** Index beim Server zur Untertitelspur von mpv; -1 = keiner. */
  _subtitleIndex(id) {
    const track = this.mpv?.prop('track-list')?.find((t) => t.type === 'sub' && t.id === id);
    return track?.external ? this._externalIndex(track) : streamIndexFromMpvId(this.cur?.streams, 'Subtitle', id);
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
      this.mpv?.seek(r.skip.to).catch(() => {});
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

  _hideCountdown() {
    clearTimeout(this._cdTimer);
    this._cdTimer = null;
    if (!this._countdown) return;
    this._countdown = null;
    this._layoutPicture();
    this._push({ upnext: null });
  }

  /** Bildschirm "Naechste Folge": Ablauf des Countdowns, die naechste Folge (ohne Bild bei Spoilerschutz) und die Lage des kleinen Bildes. */
  _upnextState() {
    const cd = this._countdown;
    const next = this.cur?.next;
    if (!cd || !next) return null;
    const hide = !!this.getSettings().general?.spoilerProtection && !next.UserData?.Played;
    return {
      ends: cd.ends,
      total: cd.total,
      inCredits: cd.inCredits,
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

  /** Naechste Folge (Countdown abgelaufen, "Abspielen" oder Taste): an derselben Stelle wie der Knopf "Naechste Folge". */
  _playNext() {
    const c = this.cur;
    this._hideCountdown();
    if (c?.next) this._switchItem({ itemId: c.next.Id, resume: false }, { atEnd: c.ended });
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
    this._push({ skip: null });
    // Film aus mehreren Dateien: der naechste Teil spielt gleich weiter, ohne Countdown und ohne Rueckfrage (es ist derselbe Film)
    const nextPart = this._upcomingParts()[0];
    if (nextPart && this._playPart(nextPart.Id, { atEnd: true })) return;
    this._applyCountdown(this.skip.ended(this._skipContext()));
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
   * PCM-Stereo im gemeinsamen Modus. Lieber Stereo als Stille.
   */
  _watchAudio(c) {
    clearInterval(this._audioTimer);
    let ticks = 0;
    let silent = 0;
    this._audioTimer = setInterval(() => {
      const m = this.mpv;
      if (!m || this.cur !== c || ++ticks > 30) return clearInterval(this._audioTimer);
      if (!this.state.tracks?.audio?.length) return; // Datei ohne Ton
      if (m.prop('audio-out-params')) return clearInterval(this._audioTimer); // Ausgabe laeuft
      if (m.prop('pause') || m.prop('core-idle') !== false || m.prop('paused-for-cache')) return; // es laeuft (noch) nichts
      if (++silent < 3) return;
      clearInterval(this._audioTimer);
      this._audioFallback();
    }, 1000);
    this._audioTimer.unref?.();
  }

  async _audioFallback() {
    const m = this.mpv;
    if (!m || this._audioFellBack) return;
    this._audioFellBack = true;
    const ignore = () => {};
    await m.setProperty('audio-spdif', '').catch(ignore);
    await m.setProperty('audio-exclusive', 'no').catch(ignore);
    await m.setProperty('audio-channels', 'stereo').catch(ignore);
    await m.command('ao-reload').catch(ignore);
    this._channelsMode = 'stereo';
    this.audio = { ...(this.audio ?? {}), channels: 'stereo', passthrough: false, exclusive: false, outChannels: 2 };
    this._push({ notice: { kind: 'audioFallback', at: Date.now() }, audioCfg: this._audioCfg() });
  }

  /** Kanalmodus waehrend der Wiedergabe wechseln ('auto' = so, wie die Erkennung es waehlt). Gilt bis zum Ende der Sitzung. */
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
    this._push({ audioCfg: this._audioCfg() });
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
    this.cur = null;
    this._watchStall();
    const client = this.getClient();
    if (!client) return null;
    return {
      client,
      payload: c.started ? { ItemId: c.item.Id, MediaSourceId: c.res.mediaSourceId, PlaySessionId: c.res.playSessionId, PositionTicks: ticks } : null,
      // Ende der Umsetzung bei jedem Strom, den der Server baut (Transcode und Direct Stream ueber HLS), nur die eigene (Plan P20, X6). Auch wenn der Titel
      // noch lud: der Umwandler laeuft ab der ersten Anfrage
      encoding: c.res.isHls ? c.res.playSessionId : null
    };
  }

  _sendStopReport(snap) {
    if (!snap) return Promise.resolve();
    const p = (async () => {
      if (snap.payload) await snap.client.reportStopped(snap.payload);
      if (snap.encoding) await snap.client.stopEncoding(snap.encoding);
    })()
      .catch(() => {})
      .finally(() => this._reports.delete(p));
    this._reports.add(p);
    return p;
  }

  /** Wartet (hoechstens `ms`) auf noch laufende Meldungen, z. B. vor dem Beenden der App. */
  async flushReports(ms = 3000) {
    if (!this._reports.size) return;
    await Promise.race([Promise.allSettled([...this._reports]), sleep(ms)]);
  }

  /**
   * Befehl ueber den Steuerkanal (Plan P19, src/main/remote-channel.js): Stop schliesst wie der eigene Knopf (zuerst die genaue Stelle an den Server, dann das
   * Ende einer Umsetzung); Pause, Unpause und PlayPause wirken nur auf eine laufende Wiedergabe. Andere Befehle gibt es hier nicht.
   */
  remote(command) {
    if (!this.mpv || this.stopping) return;
    this.log.note('steuerkanal', { befehl: command });
    if (command === 'Stop') {
      this.stop(false, 'Steuerkanal: Stop von einem anderen Geraet');
      return;
    }
    if (!this.cur?.started) return;
    const paused = !!this.state.paused;
    const want = command === 'Pause' ? true : command === 'Unpause' ? false : command === 'PlayPause' ? !paused : null;
    if (want === null || want === paused) return;
    this.mpv.setProperty('pause', want).catch(() => {});
  }

  // ---------- Befehle des Overlays ----------

  /** Nimmt den Sprung (Sekunden, sonst 0), den schnelle Tastendruecke gerade sammeln (Befehl "seek"): ausfuehren muss ihn, wer ihn nimmt. */
  _takeJump() {
    clearTimeout(this._seekTimer);
    const by = this._seekAcc ?? 0;
    this._seekAcc = 0;
    return by;
  }

  _onCommand(cmd) {
    const m = this.mpv;
    if (typeof cmd?.type !== 'string' || (!m && !WITHOUT_MPV.has(cmd.type))) return;
    const num = (v, lo, hi, d = 0) => (Number.isFinite(+v) ? Math.min(hi, Math.max(lo, +v)) : d);
    const fail = () => {};
    const built = !!this.cur?.res.isHls; // der Server baut den Strom: eine Spur steckt darin, und jeder Sprung kostet ihn einen Neustart
    switch (cmd.type) {
      case 'pause':
        m.setProperty('pause', typeof cmd.value === 'boolean' ? cmd.value : !this.state.paused).catch(fail);
        break;
      case 'seek':
        if (this.cur && (!this.cur.started || this.cur.broken)) {
          // Solange der Strom laedt, nimmt mpv keinen Sprung an: die Leiste zeigt die Stelle schon, und dort geht es los (_onFileLoaded, _reload)
          this._push({ position: Math.max(0, cmd.to !== undefined ? num(cmd.to, 0, 1e7) : this.state.position + num(cmd.by, -36000, 36000)) });
        } else if (cmd.to !== undefined) {
          this._takeJump();
          m.seek(num(cmd.to, 0, 1e7)).catch(fail);
        } else if (built) {
          // Schnelle Tastendruecke zu einem Sprung zusammenfassen
          this._seekAcc = this._takeJump() + num(cmd.by, -36000, 36000);
          this._seekTimer = setTimeout(() => {
            const by = this._takeJump();
            if (by) this.mpv?.seekBy(by).catch(fail);
          }, 300);
        } else {
          m.seekBy(num(cmd.by, -36000, 36000)).catch(fail);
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
        if (built) {
          if (Number.isInteger(cmd.id)) this._reload({ audioIndex: cmd.id });
          break;
        }
        m.setProperty('aid', Number.isInteger(cmd.id) ? cmd.id : 'auto').catch(fail);
        if (this.cur) this.cur.audioIdx = streamIndexFromMpvId(this.cur.streams, 'Audio', cmd.id);
        this._pushTags();
        this._report('AudioTrackChange');
        break;
      case 'sub':
        if (built) {
          this._reload({ subtitleIndex: Number.isInteger(cmd.id) ? cmd.id : -1 });
          break;
        }
        m.setProperty('sid', Number.isInteger(cmd.id) ? cmd.id : 'no').catch(fail);
        if (this.cur) this.cur.subIdx = this._subtitleIndex(cmd.id);
        this._report('SubtitleTrackChange');
        break;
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
        if (!Number.isFinite(mbps) || mbps < 0 || mbps > 500 || this.busy || !this.cur) break;
        if (mbps > 0 && this.getSettings().player.allowTranscode === false) break;
        const limit = this.cur.bitrate?.serverLimit ?? null;
        if (Bitrate.exceedsLimit(mbps, limit)) break;
        // Die Wahl gilt in jedem Fall, auch fuer die naechste Folge; neu laedt der Player nur, wenn der Strom gerade anders laeuft
        const before = this.quality;
        this.quality = mbps;
        if (mbps === this.state.quality?.mbps) break;
        this._reload().then((loads) => {
          if (loads === false) this.quality = before; // abgelehnt: der bisherige Strom laeuft weiter
        });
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
          m.seek(r.to).catch(fail);
          this._push({ skip: null });
        }
        break;
      }
      case 'next':
        // "Abspielen" am Bildschirm "Naechste Folge", der Knopf in der Leiste oder die Taste N
        if (this._countdown) this.skip.countdownFinished();
        this._playNext();
        break;
      case 'upnext-cancel': {
        // "Ausblenden" (im Abspann: er laeuft weiter, am Ende kommt der Countdown wieder) bzw. "Schliessen" (am Ende: der Player schliesst)
        const r = this.skip.cancel();
        if (r) this._applyCountdown(r);
        break;
      }
      case 'play-episode':
        // Folge aus der Liste "Folgen": nur eine Folge dieser Serie (so wie sie die Liste zuletzt bekam), ab der gemerkten Position, andere Eintraege und die laufende Folge ignorieren
        if (typeof cmd.id === 'string' && this.cur?.episodeIds?.has(cmd.id) && cmd.id !== this.cur.item.Id) this._switchItem({ itemId: cmd.id, resume: true });
        break;
      case 'play-part':
        // Teil aus dem Knopf "Teile": nur ein Teil dieses Films, nicht der laufende; er beginnt am Anfang
        if (typeof cmd.id === 'string') this._playPart(cmd.id);
        break;
      case 'version': {
        // Andere Fassung (Abschnitt "Version" in "Qualitaet & Bildformat"): neu planen und an derselben Stelle weiter, eine Pause bleibt. Ton und Untertitel
        // waehlt der Player fuer die neue Datei neu, ihre Spuren haben eigene Nummern (Apple-App selectVersion)
        const c = this.cur;
        const known = Array.isArray(c?.item.MediaSources) && c.item.MediaSources.some((s) => s.Id === cmd.id);
        if (typeof cmd.id === 'string' && known && cmd.id !== c.res.mediaSourceId) {
          this.log.note('fassung', { wechsel: true });
          this._reload({ mediaSourceId: cmd.id, audioIndex: undefined, subtitleIndex: undefined, forceTranscode: false });
        }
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
      case 'close':
        this.stop(false, 'Schliessen in der Bedienung');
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
   * Der Server darf dabei beliebig lange brauchen. Das Ereignis "closed" folgt, sobald die Position beim Server angekommen ist
   * (hoechstens STOP_WAIT_MS spaeter), damit die Listen "Weiterschauen" und "Als Naechstes" nicht veraltet geladen werden.
   */
  stop(atEnd = false, why = null) {
    if (this._stopPromise) return this._stopPromise;
    this.log.note('ende', { grund: why ?? (atEnd ? 'Ende des Titels' : 'geschlossen'), stelle: Number(this.state.position) || 0 });
    this.stopping = true;
    this._session++; // laufende Starts erkennen, dass sie nicht mehr gebraucht werden
    this.busy = false;
    const report = this._sendStopReport(this._takeStopReport(atEnd));
    const info = this.lastStopped ?? null;
    this._stopPromise = this._teardown()
      .catch(() => {})
      .then(() => {
        this.stopping = false;
        this._stopPromise = null;
      });
    const done = this._stopPromise;
    done
      .then(() => Promise.race([report.then(() => true), sleep(STOP_WAIT_MS).then(() => false)]))
      .then((reported) => {
        this.emit('closed', info);
        if (!reported) report.then(() => this.emit('reported', info));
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
