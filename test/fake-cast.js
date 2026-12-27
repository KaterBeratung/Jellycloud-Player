'use strict';
// Nachgebautes Google-Cast-Geraet mit dem offiziellen Jellyfin-Empfaenger, fuer Tests und Szenarien: lauscht nur auf 127.0.0.1, im selben Prozess, ohne Dateien.
// Folge und Form der Nachrichten stammen aus dem Mitschnitt des echten Empfaengers (27.12.2026), auch die Fallen darin: Laden heisst IDLE mit extendedStatus LOADING,
// media und customData stehen nur in manchen Meldungen, ein Spurwechsel beendet die alte Mediensitzung mit IDLE/INTERRUPTED und geht nach einer Pause weiter,
// playbackstop am natuerlichen Ende nennt keinen Titel mehr und kommt vor IDLE/FINISHED, die Lautstaerke in MEDIA_STATUS ist nie die des Fernsehers, und wer sich
// nicht mit CONNECT gemeldet hat, bekommt keine Antwort. Eine Textspur bleibt an, bis sie jemand ausschaltet, auch im naechsten Titel; welche zu sehen ist, sagt nur
// activeTrackIds. Auf einen Titel, den es nicht gibt (NO_ITEM), folgt nichts.
//
// Nutzung:  const fake = await startFakeCast({ item: (id) => ({ Id, Name, RunTimeTicks, MediaSources }) });
//           new CastChannel({ address: '127.0.0.1', port: fake.port, authenticate: fake.authenticate })   ... await fake.close();
// Mithoeren: fake.received (alles ausser Lebenszeichen), fake.commands (Nachrichten an den Jellyfin-Empfaenger), fake.app, fake.media, fake.position, fake.queue
// Schalter:  silent (sagt nichts mehr, Verbindung bleibt), refuse (nimmt keine Verbindung an), unreachable (Jellyfin-Server fuer ihn weg: PlayNow ohne jede Meldung),
//            failure ('connection' oder ein ErrorCode: so scheitern PlayNow und Spurwechsel; was laeuft, laeuft dabei weiter), canClientSeek,
//            launches (Ausgang der naechsten LAUNCH: 'consent', 'silent' oder ein Grund wie 'CANCELLED'), volume.controlType = 'fixed',
//            auth (null: weist sich nicht aus; sonst die Abweichungen aus cast-identity.js)
// Ausloesen: drop() Verbindungen kappen, allow()/deny() Zustimmung am Fernseher, takeOver(name) andere App, quit() App beenden, other(befehl, options) ein zweiter
//            Absender, finish() Titel zu Ende, breakOff() Wiedergabe bricht ab (Server weg), pause(an), seek(Sekunden), stop() mit der Fernbedienung,
//            say(type, { data | message }) eigene Meldung des Empfaengers
const tls = require('node:tls');
const dgram = require('node:dgram');
const crypto = require('node:crypto');
const { FrameParser, encodeFrame, NS } = require('../src/main/google-cast-channel');
const { authenticate } = require('../src/main/google-cast-auth');
const { createIdentity, answerChallenge } = require('./cast-identity');
const { NO_ITEM } = require('../src/shared/google-cast');

const JELLYFIN = 'urn:x-cast:com.connectsdk';
const PLATFORM = 'receiver-0';
const TICKS = 10_000_000;
const TIMINGS = { launch: 30, load: 30, progress: 1500 }; // ms: App starten, je Schritt beim Laden, zwischen zwei playbackprogress

/** Baut eine mDNS-Antwort. Eintrag: { name: [Teile], type, data: Buffer | [Teile], ttl }; Namen stehen ausgeschrieben. */
function encodeAnswer(records) {
  const nameOf = (labels) => Buffer.concat([...labels.map((l) => Buffer.concat([Buffer.from([Buffer.byteLength(l)]), Buffer.from(l)])), Buffer.from([0])]);
  const parts = [Buffer.from([0, 0, 0x84, 0, 0, 0, 0, records.length, 0, 0, 0, 0])];
  for (const { name, type, data, ttl = 120 } of records) {
    const body = Array.isArray(data) ? nameOf(data) : data;
    const head = Buffer.alloc(10);
    head.writeUInt16BE(type, 0);
    head.writeUInt16BE(0x8001, 2);
    head.writeUInt32BE(ttl, 4);
    head.writeUInt16BE(body.length, 8);
    parts.push(nameOf(name), head, body);
  }
  return Buffer.concat(parts);
}

/** Die vier Eintraege, mit denen sich ein Geraet meldet: PTR, TXT, SRV, A. */
function announcement({ instance, host, address = '127.0.0.1', port, txt }) {
  const service = ['_googlecast', '_tcp', 'local'];
  const name = [instance, ...service];
  const texts = Object.entries(txt).map(([k, v]) => Buffer.from(`${k}=${v}`));
  const srv = [Buffer.from([0, 0, 0, 0, port >> 8, port & 255]), ...[host, 'local'].map((l) => Buffer.concat([Buffer.from([l.length]), Buffer.from(l)])), Buffer.from([0])];
  return [
    { name: service, type: 12, data: name },
    { name, type: 16, data: Buffer.concat(texts.map((t) => Buffer.concat([Buffer.from([t.length]), t]))) },
    { name, type: 33, data: Buffer.concat(srv) },
    { name: [host, 'local'], type: 1, data: Buffer.from(address.split('.').map(Number)) }
  ];
}

class FakeCast {
  constructor({ id = crypto.randomBytes(16).toString('hex'), name = 'Wohnzimmer', model = 'Chromecast', ca = 4101, item = () => null, identity = createIdentity(), timings } = {}) {
    Object.assign(this, { id, name, model, ca, item, identity });
    this.timings = { ...TIMINGS, ...timings };
    this.received = []; // { namespace, source, destination, payload }
    this.commands = [];
    this.silent = false;
    this.refuse = false;
    this.unreachable = false;
    this.failure = null;
    this.launches = [];
    this.canClientSeek = true;
    this.auth = {};
    this.volume = { level: 0.5, muted: false, controlType: 'attenuation', stepInterval: 0.05 };
    this.app = null; // { appId, displayName, statusText, sessionId, transportId, ... }; null: Startbildschirm
    this.media = null; // was geladen ist: { session, item, source, info, state, from, at, subtitle }
    this.text = null; // die Textspur, die zu sehen ist
    this.queue = []; // Kennungen aus PlayNow
    this.index = 0;
    this.speaker = null; // nur der Absender der letzten Jellyfin-Nachricht hoert die eigenen Meldungen des Empfaengers
    this.links = new Set(); // { socket, joined: Set<"Absender>Ziel"> }
    this.raw = new Set();
    this.sessions = 0;
    this.apps = 0;
    this.waiting = null; // LAUNCH, der auf die Zustimmung am Fernseher wartet
    this.timers = new Set();
    this.step = null;
    /** Prueft gegen die Wurzel dieses Geraets statt gegen Googles: so weist es sich in Tests als echt aus. */
    this.authenticate = (exchange, der, options) => authenticate(exchange, der, { roots: [identity.root], ...options });
  }

  async listen({ port = 0, mdns = false } = {}) {
    this.server = tls.createServer({ key: this.identity.tls.key, cert: this.identity.tls.cert }, (socket) => this._accept(socket));
    this.server.on('connection', (socket) => {
      if (this.refuse) return socket.destroy();
      this.raw.add(socket);
      socket.on('close', () => this.raw.delete(socket));
    });
    await new Promise((resolve, reject) => this.server.once('error', reject).listen(port, '127.0.0.1', resolve));
    this.port = this.server.address().port;
    if (mdns) {
      this.responder = dgram.createSocket('udp4');
      this.responder.on('error', () => {}); // Windows meldet hier einen Fragenden, der schon zu ist
      this.responder.on('message', (_, from) => {
        const app = this.app;
        const txt = { id: this.id, ve: '05', md: this.model, fn: this.name, ca: this.ca, st: app ? 1 : 0, rs: app ? app.statusText || app.displayName : '' };
        if (!this.silent) this.responder.send(encodeAnswer(announcement({ instance: `Chromecast-${this.id}`, host: this.id, port: this.port, txt })), from.port, from.address);
      });
      await new Promise((resolve) => this.responder.bind(0, '127.0.0.1', resolve));
      this.mdns = { address: '127.0.0.1', port: this.responder.address().port }; // als `target` fuer CastDiscovery
    }
    this.progress = setInterval(() => this._tick(), this.timings.progress);
    this.progress.unref();
    return this;
  }

  async close() {
    clearInterval(this.progress);
    clearTimeout(this.step);
    for (const timer of this.timers) clearTimeout(timer);
    this.drop();
    if (this.responder) await new Promise((resolve) => this.responder.close(resolve));
    await new Promise((resolve) => this.server.close(resolve));
  }

  drop() {
    for (const socket of this.raw) socket.destroy();
  }

  /** Stelle im Titel in Sekunden, wie sie der Zuschauer sieht. */
  get position() {
    const m = this.media;
    if (!m) return 0;
    return m.state === 'PLAYING' ? Math.min(m.info.duration, m.from + (Date.now() - m.at) / 1000) : m.from;
  }

  // ---- Verbindung

  _accept(socket) {
    const link = { socket, joined: new Set() };
    const parser = new FrameParser();
    this.links.add(link);
    socket.on('data', (chunk) => {
      for (const message of parser.push(chunk)) if (!this.silent) this._receive(link, message);
    });
    socket.on('close', () => this.links.delete(link));
    socket.on('error', () => {});
  }

  _send(link, source, destination, namespace, payload) {
    if (!this.silent && link.socket.writable) link.socket.write(encodeFrame({ source, destination, namespace, payload }));
  }

  /** An alle, die sich bei `source` gemeldet haben. `from`: der Absender, dessen Anfrage das ausgeloest hat; nur er bekommt ihre Nummer. */
  _publish(source, namespace, payload, from) {
    for (const link of this.links) {
      const listeners = [...link.joined].filter((pair) => pair.endsWith(`>${source}`));
      if (!listeners.length) continue;
      const asked = from?.link === link;
      this._send(link, source, asked ? from.sender : '*', namespace, { ...payload, requestId: asked ? from.requestId : 0 });
    }
  }

  _receive(link, { source, destination, namespace, payload }) {
    const reply = (data) => this._send(link, destination, source, namespace, data);
    if (namespace === NS.auth) {
      if (this.auth) reply(answerChallenge(this.identity, payload, this.auth));
      return;
    }
    if (namespace === NS.heartbeat) {
      if (payload.type === 'PING') reply({ type: 'PONG' });
      return;
    }
    this.received.push({ namespace, source, destination, payload });
    const pair = `${source}>${destination}`;
    const known = destination === PLATFORM || destination === this.app?.transportId;
    if (namespace === NS.connection) {
      if (payload.type === 'CLOSE') link.joined.delete(pair);
      else if (known) link.joined.add(pair);
      else reply({ type: 'CLOSE' }); // die App gibt es nicht (mehr)
      return;
    }
    if (!known || !link.joined.has(pair)) return;
    const from = { link, sender: source, requestId: payload.requestId };
    if (destination === PLATFORM && namespace === NS.receiver) this._platform(payload, from, reply);
    else if (namespace === NS.media) this._control(payload, from, reply);
    else if (namespace === JELLYFIN) this._command(payload, source);
  }

  _later(ms, run) {
    const timer = setTimeout(() => {
      this.timers.delete(timer);
      run();
    }, ms);
    this.timers.add(timer);
  }

  // ---- Geraet: Apps und Lautstaerke

  _announce(from) {
    const idle = { appId: 'E8C28D3C', displayName: 'Backdrop', statusText: '', isIdleScreen: true, launchedFromCloud: false, sessionId: 'leerlauf', transportId: 'leerlauf', namespaces: [] };
    this._publish(PLATFORM, NS.receiver, { type: 'RECEIVER_STATUS', status: { applications: [this.app ?? idle], isActiveInput: true, isStandBy: false, userEq: {}, volume: this.volume } }, from);
  }

  _platform({ type, requestId, appId, sessionId, volume }, from, reply) {
    if (type === 'GET_STATUS') this._announce(from);
    else if (type === 'LAUNCH') this._launch(appId, from, reply);
    else if (type === 'STOP') {
      if (sessionId && sessionId !== this.app?.sessionId) return reply({ type: 'INVALID_REQUEST', requestId, reason: 'INVALID_SESSION_ID' });
      this.quit(from);
    } else if (type === 'SET_VOLUME') {
      if (this.volume.controlType !== 'fixed') {
        if (typeof volume?.level === 'number') this.volume.level = Math.min(1, Math.max(0, volume.level));
        if (typeof volume?.muted === 'boolean') this.volume.muted = volume.muted;
      }
      this._announce(from);
    } else reply({ type: 'INVALID_REQUEST', requestId, reason: 'INVALID_COMMAND' });
  }

  _launch(appId, from, reply) {
    const { requestId } = from;
    const outcome = this.launches.shift() ?? 'ok';
    const start = () => this._later(this.timings.launch, () => this._open(appId, 'Jellyfin', from));
    if (outcome === 'ok') start();
    else if (outcome === 'consent') {
      this.waiting = { start, reply, requestId };
      reply({ type: 'LAUNCH_STATUS', launchRequestId: requestId, status: 'USER_PENDING_AUTHORIZATION' });
    } else if (outcome !== 'silent') reply({ type: 'LAUNCH_ERROR', requestId, reason: outcome });
  }

  allow() {
    const { start, reply, requestId } = this.waiting;
    reply({ type: 'LAUNCH_STATUS', launchRequestId: requestId, status: 'USER_ALLOWED' });
    start();
  }

  deny() {
    const { reply, requestId } = this.waiting;
    reply({ type: 'LAUNCH_ERROR', requestId, reason: 'CANCELLED', extendedError: 'USER_NOT_ALLOWED' });
  }

  _open(appId, displayName, from) {
    if (this.app?.appId !== appId) {
      this._endApp();
      const namespaces = displayName === 'Jellyfin' ? [{ name: JELLYFIN }, { name: NS.media }] : [];
      this.app = { appId, displayName, statusText: '', isIdleScreen: false, launchedFromCloud: false, sessionId: crypto.randomUUID(), transportId: `web-${++this.apps}`, namespaces };
    }
    this._announce(from);
  }

  _endApp() {
    clearTimeout(this.step);
    this.media = null;
    this.text = null;
    this.queue = [];
    this.speaker = null;
    const transport = this.app?.transportId;
    this.app = null;
    for (const link of this.links) {
      for (const pair of link.joined) {
        const [sender, destination] = pair.split('>');
        if (destination !== transport) continue;
        link.joined.delete(pair);
        this._send(link, transport, sender, NS.connection, { type: 'CLOSE' });
      }
    }
  }

  quit(from) {
    this._endApp();
    this._announce(from);
  }

  takeOver(displayName = 'YouTube', appId = '233637DE') {
    this._open(appId, displayName);
  }

  /** Ein anderer Absender, etwa ein Handy im selben Netz, schickt dem Empfaenger einen Befehl; laeuft er noch nicht, startet der ihn. Danach hoert nur er die eigenen Meldungen. */
  other(command, options = {}) {
    this._open('F007D354', 'Jellyfin');
    this._command({ command, options, userId: 'fremd', accessToken: 'fremd', serverAddress: 'http://fremd' }, 'sender-fremd');
  }

  // ---- Jellyfin-Empfaenger

  /** Eigene Meldung des Empfaengers an den, der zuletzt mit ihm gesprochen hat. */
  say(type, more) {
    const transport = this.app?.transportId;
    for (const link of this.links) if (link.joined.has(`${this.speaker}>${transport}`)) this._send(link, transport, this.speaker, JELLYFIN, { ...more, type });
  }

  /** `media` null: der Empfaenger hat den Titel schon vergessen (natuerliches Ende) oder noch keinen. */
  _report(type, media = this.media) {
    const { itemId = '', audioStreamIndex = null, mediaSourceId = '', playMethod, playSessionId = '' } = media?.info.customData ?? {};
    const PlayState = {
      AudioStreamIndex: audioStreamIndex,
      CanSeek: !!media,
      IsMuted: false,
      IsPaused: media?.state === 'PAUSED',
      ItemId: itemId,
      LiveStreamId: null,
      MediaSourceId: mediaSourceId,
      PlayMethod: playMethod,
      PlaySessionId: playSessionId,
      PositionTicks: Math.round(this.position * TICKS),
      RepeatMode: 'RepeatNone',
      SubtitleStreamIndex: media?.subtitle ?? null,
      VolumeLevel: 100
    };
    this.say(type, { data: { ItemId: itemId, PlayState, NowPlayingItem: { Id: itemId, Name: media?.item.Name, RunTimeTicks: media?.item.RunTimeTicks ?? 0 } } });
  }

  _tick() {
    if (this.media?.state !== 'PLAYING') return;
    if (this.position >= this.media.info.duration) this.finish();
    else this._report('playbackprogress');
  }

  /** `full`: mit media und customData. */
  _status(full) {
    const { session, state, info, offset } = this.media;
    const loading = state === 'LOADING';
    return {
      mediaSessionId: session,
      playbackRate: 1,
      playerState: loading ? 'IDLE' : state,
      currentTime: loading ? 0 : this.position - offset,
      supportedMediaCommands: 12303,
      volume: { level: 1, muted: false },
      currentItemId: 1,
      ...(loading && { extendedStatus: { playerState: 'LOADING', media: info, mediaSessionId: session } }),
      ...((state === 'PLAYING' || state === 'PAUSED') && { activeTrackIds: this._textTrack(this.text) ? [this.text] : [] }),
      ...(full && { media: info })
    };
  }

  _publishMedia(more, from) {
    this._publish(this.app.transportId, NS.media, { type: 'MEDIA_STATUS', status: [{ ...this._status(), ...more }] }, from);
  }

  _track(index) {
    return this.media.source.MediaStreams?.find((s) => s.Type === 'Subtitle' && s.Index === index);
  }

  _textTrack(index) {
    return index !== null && index >= 0 && this._track(index)?.IsTextSubtitleStream !== false;
  }

  /** Nur die Textspur wechselt, ohne neu zu laden (-1: keine); customData bleibt dabei stehen, wie beim echten. */
  _show(index, from) {
    this.text = index >= 0 ? index : null;
    this._publishMedia({}, from);
  }

  _title(text) {
    this.app.statusText = text;
    this._announce();
  }

  _command(payload, sender) {
    this.speaker = sender;
    this.commands.push(payload);
    const { command, options, userId, accessToken, serverAddress } = payload;
    if (!command || !options || !userId || !accessToken || !serverAddress) return this.say('error', { message: 'Missing one or more required params - command,options,userId,accessToken,serverAddress' });
    const media = this.media;
    if (command === 'Pause' || command === 'Unpause') this.pause(command === 'Pause');
    else if (command === 'Seek') this.seek(options.position);
    else if (command === 'Stop') this.stop();
    else if (command === 'SetAudioStreamIndex') {
      if (media) this._reload({ audioStreamIndex: options.index });
    } else if (command === 'SetSubtitleStreamIndex') {
      if (!media) return;
      const burned = (index) => index >= 0 && !this._textTrack(index);
      if (burned(options.index) || (burned(media.subtitle) && options.index < 0)) this._reload({ subtitleStreamIndex: options.index });
      else {
        media.subtitle = options.index;
        this._show(options.index);
      }
    } else this._play(options); // auch jeden unbekannten Befehl
  }

  _play(options) {
    // Wer mitten im Laden ueberholt wird, endet ohne IDLE, nur mit einem verspaeteten playbackstop, das schon den neuen Titel nennt
    const early = this.media?.state === 'LOADING';
    if (early) this.media = null;
    this.stop();
    if (this.unreachable) return;
    this.queue = options.items.map((i) => i.Id);
    this.index = options.startIndex ?? 0;
    this.step = setTimeout(() => {
      if (this.failure) return this._refuse();
      this._load(options);
      if (early) this._report('playbackstop');
    }, this.timings.load);
  }

  _refuse() {
    if (this.failure === 'connection') this.say('connectionerror', { message: '' });
    this.say('playbackerror', { message: this.failure === 'connection' ? 'NoCompatibleStream' : this.failure });
  }

  _reload(change) {
    if (this.failure) return this._refuse();
    const { mediaSourceId, audioStreamIndex } = this.media.info.customData;
    this._load({ startPositionTicks: Math.round(this.position * TICKS), mediaSourceId, audioStreamIndex, subtitleStreamIndex: this.media.subtitle, ...change });
  }

  /** Laedt den Titel, bei dem die Warteschlange steht; ohne Optionen (jeder weitere Titel) von vorn und mit den Spuren des Servers. */
  _load({ startPositionTicks = 0, mediaSourceId, audioStreamIndex, subtitleStreamIndex } = {}) {
    const id = this.queue[this.index];
    if (id === NO_ITEM) return;
    const item = this.item(id) ?? { Name: id, RunTimeTicks: 5400 * TICKS };
    const source = item.MediaSources?.find((s) => s.Id === mediaSourceId) ?? item.MediaSources?.[0] ?? { Id: id };
    const subtitle = subtitleStreamIndex ?? source.DefaultSubtitleStreamIndex; // ohne Vorgabe fehlt die Angabe
    const from = startPositionTicks / TICKS;
    const info = {
      contentId: `http://server/videos/${id}/stream`,
      streamType: 'BUFFERED',
      contentType: 'video/mp4',
      metadata: { metadataType: 1, title: item.Name, images: [] },
      duration: Math.floor(item.RunTimeTicks / TICKS),
      tracks: (source.MediaStreams ?? []).filter((s) => s.Type === 'Subtitle' && s.IsTextSubtitleStream !== false).map((s) => ({ trackId: s.Index, type: 'TEXT', subtype: 'SUBTITLES', language: s.Language })),
      customData: {
        audioStreamIndex: audioStreamIndex ?? source.DefaultAudioStreamIndex,
        canClientSeek: this.canClientSeek,
        canSeek: true,
        itemId: id,
        mediaSourceId: source.Id,
        playMethod: this.canClientSeek ? 'DirectStream' : 'Transcode',
        playSessionId: crypto.randomBytes(16).toString('hex'),
        runtimeTicks: item.RunTimeTicks,
        startPositionTicks,
        subtitleStreamIndex: subtitle
      }
    };
    const changed = !!this.media;
    if (changed) {
      this.media.state = 'LOADING';
      this._publishMedia({ idleReason: 'INTERRUPTED', extendedStatus: { playerState: 'LOADING', media: info } });
      this._title('');
    }
    this.media = { session: ++this.sessions, item, source, info, state: 'LOADING', from, at: 0, offset: this.canClientSeek ? 0 : from, subtitle };
    if (this._textTrack(subtitle ?? null)) this.text = subtitle;
    if (!changed) this._publishMedia({ media: info });
    this._title(`Streamen: ${item.Name}`);
    clearTimeout(this.step);
    this.step = setTimeout(() => {
      this.media.state = 'BUFFERING';
      this._publishMedia({ currentTime: 0 });
      this._publishMedia({ currentTime: 0, media: info });
      this._publishMedia();
      this.step = setTimeout(() => {
        Object.assign(this.media, { state: 'PLAYING', at: Date.now() });
        this._publishMedia();
        for (const type of ['playbackprogress', 'playstatechange', 'playbackstart']) this._report(type);
      }, this.timings.load);
    }, this.timings.load);
  }

  _control({ type, requestId, mediaSessionId, currentTime, activeTrackIds }, from, reply) {
    const { media } = this;
    if (type === 'GET_STATUS') return reply({ type: 'MEDIA_STATUS', requestId, status: media ? [this._status(true)] : [] });
    if (!media || (type !== 'STOP' && !this._settled())) return reply({ type: 'INVALID_PLAYER_STATE', requestId });
    if (mediaSessionId !== media.session) return reply({ type: 'INVALID_REQUEST', requestId, reason: 'INVALID_MEDIA_SESSION_ID' });
    if (type === 'PLAY' || type === 'PAUSE') this.pause(type === 'PAUSE', from);
    else if (type === 'SEEK') this.seek(currentTime + media.offset, from);
    else if (type === 'STOP') this.stop(from);
    else if (type === 'EDIT_TRACKS_INFO') this._show(activeTrackIds[0] ?? -1, from);
    else reply({ type: 'INVALID_REQUEST', requestId, reason: 'INVALID_COMMAND' });
  }

  _settled() {
    return this.media?.state === 'PLAYING' || this.media?.state === 'PAUSED';
  }

  pause(on, from) {
    if (!this._settled()) return;
    Object.assign(this.media, { from: this.position, at: Date.now(), state: on ? 'PAUSED' : 'PLAYING' });
    this._publishMedia({}, from);
    this._report('playstatechange');
    this._report('playbackprogress');
  }

  seek(seconds, from) {
    if (!this.media) return;
    Object.assign(this.media, { from: Math.min(this.media.info.duration, Math.max(0, seconds)), at: Date.now() });
    if (this._settled()) this._publishMedia({}, from);
    this._report('playbackprogress');
  }

  stop(from) {
    clearTimeout(this.step);
    this.queue = [];
    if (this.media) this._idle('CANCELLED', from);
  }

  finish() {
    clearTimeout(this.step);
    Object.assign(this.media, { from: this.media.info.duration, state: 'IDLE' });
    this._report('playbackstop', null);
    this._title('');
    this._publishMedia({ currentTime: 0, idleReason: 'FINISHED' });
    this.media = null;
    if (++this.index < this.queue.length) this.step = setTimeout(() => this._load(), this.timings.load);
    else this.queue = [];
  }

  breakOff() {
    this._publish(this.app.transportId, NS.media, { type: 'ERROR', detailedErrorCode: 310, severity: 2, itemId: 1 });
    this._idle('ERROR');
    this.queue = [];
  }

  _idle(idleReason, from) {
    clearTimeout(this.step);
    Object.assign(this.media, { from: this.position, state: 'IDLE' });
    this._publishMedia({ currentTime: 0, idleReason }, from);
    this._report('playbackstop');
    this.media = null;
    this._title('');
  }
}

/** @param {object} [options] id, name, model, ca, item(id), identity, timings; port; mdns: true antwortet auch auf die Suche (fake.mdns ist dann ihr Ziel) */
const startFakeCast = (options) => new FakeCast(options).listen(options);

module.exports = { startFakeCast, encodeAnswer, announcement, JELLYFIN };
