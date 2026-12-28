'use strict';
/**
 * Ablauf der Uebertragung auf einen Chromecast (src/main/google-cast.js) mit einem Fernseher, Kanal und Server aus Attrappen im Speicher und kurzen Fristen:
 * Verbinden, Laden, Warteschlange, Befehle, Uebernahme aus dem Player und zurueck, Verbindungsabbruch, Wiederanschluss, Abmelden und das Ende der App. Dazu
 * die Augenblicke, in denen zwei Dinge zugleich geschehen.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { GoogleCast } = require('../src/main/google-cast');
const Rules = require('../src/shared/google-cast');
const TrackWish = require('../src/shared/track-wish');
const { DEFAULT_SETTINGS } = require('../src/shared/config-core');

const { NS } = Rules;
const SEC = 1e7;
const HOME = 'http://192.168.1.5:8096';
const TIMINGS = { launch: 120, consent: 200, silence: 60, load: 200, confirm: 60, between: 100, grace: 40, stop: 60, report: 10, answer: 40, poll: 25, seek: 30, volume: 20, retries: [0, 10, 20], retry: 20, giveUp: 200, patience: 60, again: () => Array(99).fill(10) };

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(fn, what, ms = 2000) {
  const end = Date.now() + ms;
  for (;;) {
    const v = fn();
    if (v) return v;
    if (Date.now() > end) throw new Error(`Zeit um: ${what}`);
    await sleep(2);
  }
}
const failed = (code, more) => Object.assign(new Error(code), { code, ...more });

// ---------- Server ----------

const track = (Index, Type, Language, more) => ({ Index, Type, Language, Codec: Type === 'Audio' ? 'aac' : 'subrip', ...(Type === 'Audio' ? { Channels: 2 } : {}), ...more });
const both = [track(1, 'Audio', 'ger', { IsDefault: true }), track(2, 'Audio', 'eng'), track(3, 'Subtitle', 'ger'), track(4, 'Subtitle', 'eng'), track(5, 'Subtitle', 'eng', { Codec: 'PGSSUB', Title: 'Bild' })];
const texts = (streams) => streams.filter((s) => s.Type === 'Subtitle' && s.Codec === 'subrip').map((s) => s.Index);
const file = (id, streams = both, Name = 'Datei') => ({ Id: id, Name, MediaStreams: [{ Index: 0, Type: 'Video', Codec: 'h264' }, ...streams] });
const items = {
  film: { Id: 'film', Type: 'Movie', Name: 'Iron Meridian', RunTimeTicks: 5400 * SEC, MediaSources: [file('film-4k', both, '4K'), file('film-hd', both, 'HD')], UserData: { PlaybackPositionTicks: 600 * SEC } },
  other: { Id: 'other', Type: 'Movie', Name: 'Paper Moons', RunTimeTicks: 5400 * SEC, MediaSources: [file('other-1')], PartCount: 3 },
  part2: { Id: 'part2', Type: 'Movie', Name: 'Paper Moons 2', RunTimeTicks: 5400 * SEC, MediaSources: [file('part2-1')] },
  part3: { Id: 'part3', Type: 'Movie', Name: 'Paper Moons 3', RunTimeTicks: 5400 * SEC, MediaSources: [file('part3-1')] }
};
// Folge 2 hat Englisch an erster Stelle
const episodes = [1, 2, 3].map((n) => ({ Id: `e${n}`, Type: 'Episode', Name: `Folge ${n}`, SeriesId: 'show', SeriesName: 'Harbor Lights', ParentIndexNumber: 1, IndexNumber: n, RunTimeTicks: 1800 * SEC, MediaSources: [file(`e${n}-1`, n === 2 ? [track(1, 'Audio', 'eng'), track(2, 'Audio', 'ger', { IsDefault: true }), track(3, 'Subtitle', 'ger')] : both)] }));
for (const e of episodes) items[e.Id] = e;
const plain = structuredClone(items);
/** Neben diesem Titel liegen seit eben Untertiteldateien in diesen Sprachen (ohne: wieder weg): der Server zaehlt sie zuerst (tools/mock-server.js, /__debug/beside). */
function beside(t, id, ...languages) {
  const files = languages.map((lang, i) => track(i, 'Subtitle', lang, { IsExternal: true, IsTextSubtitleStream: true, Path: `/filme/geheim.${lang}.srt`, DeliveryUrl: `/Videos/${id}/Subtitles/${i}/Stream.srt?ApiKey=geheim` }));
  items[id].MediaSources = plain[id].MediaSources.map((s) => ({ ...s, MediaStreams: [...files, ...s.MediaStreams.map((x) => ({ ...x, Index: x.Index + files.length }))] }));
  t.after(() => (items[id].MediaSources = plain[id].MediaSources));
}

/** gone: es gibt keinen Eintrag; drops: so viele Fragen nach einem Eintrag erreichen den Server nicht (ein Aussetzer). */
const newClient = (tv, o = {}) => ({
  baseUrl: HOME, token: 'geheim', userId: 'nutzer', deviceId: 'pc', gate: null, stops: [], drops: 0,
  async getItem(id) {
    await this.gate;
    if (this.drops-- > 0) throw failed('OFFLINE');
    if (this.gone || !items[id]) throw new Error('Server antwortet nicht');
    return structuredClone(items[id]);
  },
  getMe: async () => ({ Configuration: {} }),
  publicInfo: async () => ({ Id: 'S1', Version: '12.4.0', LocalAddress: HOME }),
  lastSeen: async () => tv.seen,
  getEpisodes: async () => episodes,
  getAdditionalParts: async () => [items.part2, items.part3],
  async reportStopped(p, as) {
    this.stops.push([p.ItemId, p.PositionTicks / SEC, as.client, as.device]);
  },
  ...o
});

// ---------- Fernseher ----------

/**
 * Ein Chromecast mit dem Jellyfin-Empfaenger, mit dessen Eigenheiten (Pruefstand, 27.12.2026): ein neuer Titel beendet den davor sofort, eine Textspur bleibt dabei
 * an, und was er nicht laden kann, sagt er nicht. Die Adresse des Stroms nennt das Token, mit dem geladen wurde: token vom letzten PlayNow, sonst ein fremdes. Was
 * ankam: got (Nachrichten an Jellyfin), asked (alle Anfragen an Geraet und Medien). loses: so viele PlayNow nimmt er nicht wahr; was lief, laeuft weiter. Die
 * Spuren zaehlt er, bis er wieder laedt, wie der Server sie ihm beim Laden nannte (streams).
 */
class Tv {
  static sessions = 0;
  constructor() {
    Object.assign(this, { channels: new Set(), got: [], asked: [], opened: 0, loses: 0, reaches: () => true, loadMs: 5, seen: '2026-12-27T10:00:00Z', app: null, media: null, streams: [], queue: [], ids: 0, text: null, rest: 0, volume: { level: 0.5, muted: false, controlType: 'attenuation', stepInterval: 0.05 } });
  }
  commands() {
    return this.got.map((m) => m.command);
  }
  plays() {
    const at = (o) => Math.round((o.startPositionTicks / SEC) * 10) / 10; // was die App seit der Meldung weitergezaehlt hat, faellt weg
    return this.got.filter((m) => m.command === 'PlayNow').map(({ options: o }) => [o.items.slice(0, -1).map((i) => i.Id).join(), at(o), o.mediaSourceId, o.audioStreamIndex, o.subtitleStreamIndex]);
  }
  say(namespace, payload) {
    for (const c of [...this.channels]) c.emit('message', { namespace, source: 'x', destination: '*', payload: structuredClone(payload) });
  }
  receiver() {
    return { type: 'RECEIVER_STATUS', status: { applications: this.app ? [this.app] : undefined, volume: this.volume } };
  }
  start(appId = Rules.RECEIVER, displayName = 'Jellyfin') {
    const n = ++Tv.sessions; // zwei Geraete haben nie dieselbe
    this.media = this.token = null;
    this.app = { appId, displayName, sessionId: `sitzung-${n}`, transportId: `web-${n}`, namespaces: appId === Rules.RECEIVER ? [{ name: NS.jellyfin }] : [] };
  }
  mediaStatus() {
    return { type: 'MEDIA_STATUS', status: this.media ? [this.media] : [] };
  }
  /** Meldet den Medienstand; change: was sich daran aendert. */
  now(change = {}) {
    Object.assign(this.media, change);
    this.say(NS.media, this.mediaStatus());
  }
  load(id, startTicks = 0, { source = items[id].MediaSources[0].Id, audio = items[id].MediaSources[0].MediaStreams.find((s) => s.IsDefault).Index, sub = null, token = this.token ?? 'fremd' } = {}) {
    const customData = { itemId: id, mediaSourceId: source, audioStreamIndex: audio, subtitleStreamIndex: sub, runtimeTicks: items[id].RunTimeTicks, startPositionTicks: startTicks, canSeek: true, canClientSeek: true };
    this.streams = structuredClone(items[id].MediaSources[0].MediaStreams);
    const tracks = texts(this.streams).map((trackId) => ({ trackId, type: 'TEXT' }));
    if (texts(this.streams).includes(sub)) this.text = sub;
    else if (!texts(this.streams).includes(this.text)) this.text = null;
    const media = { contentId: `http://server/Videos/${id}/stream.mp4?ApiKey=${token}`, duration: items[id].RunTimeTicks / SEC, metadata: { title: items[id].Name }, customData, tracks };
    const mediaSessionId = ++this.ids;
    this.media = { mediaSessionId, playerState: 'IDLE', currentTime: 0, extendedStatus: { playerState: 'LOADING', mediaSessionId, media } };
    this.now();
    this.media = { mediaSessionId, playerState: 'PLAYING', playbackRate: 1, currentTime: startTicks / SEC, media, activeTrackIds: this.active };
    this.now();
  }
  get active() {
    return this.text === null ? [] : [this.text];
  }
  /** Was zu hoeren und zu lesen ist: die Sprachen, null ohne Untertitel. */
  shows() {
    const { audioStreamIndex, subtitleStreamIndex: burned } = this.media.media.customData;
    return [audioStreamIndex, this.text ?? (texts(this.streams).includes(burned) ? null : burned)].map((index) => this.streams.find((s) => s.Index === index)?.Language ?? null);
  }
  /** Zu Ende, bevor der Titel es war; die Stelle meldet er dem Server, manchmal mit einem Rest (rest), den der nicht nimmt. */
  end(reason = 'CANCELLED') {
    if (!this.media || this.media.playerState === 'IDLE') return;
    const { itemId } = this.media.media.customData;
    const at = this.media.currentTime;
    this.now({ playerState: 'IDLE', idleReason: reason });
    this.say(NS.jellyfin, { type: 'playbackstop', data: { ItemId: itemId, PlayState: { PositionTicks: at * SEC + this.rest } } });
  }
  /** Der Titel ist zu Ende; hat die Warteschlange noch einen, beginnt der nach ms mit den Spuren des Servers. */
  finish(ms = 5) {
    this.now({ playerState: 'IDLE', idleReason: 'FINISHED' });
    const next = this.queue.shift();
    if (items[next]) setTimeout(() => this.load(next), ms).unref();
  }
  told(m) {
    this.got.push(m);
    const { command, options: o } = m;
    if (command === 'PlayNow') {
      assert.equal(o.items.at(-1).Id, Rules.NO_ITEM, 'sonst liegt der Startbildschirm ueber dem naechsten Film');
      if (this.loses && this.loses--) return;
      this.end();
      if (!this.reaches(m.serverAddress)) return;
      this.seen = new Date(Date.parse(this.seen) + 1000).toISOString();
      this.token = m.accessToken;
      const [first, ...rest] = o.items.map((i) => i.Id);
      clearTimeout(this.loading);
      this.loading = setTimeout(() => {
        this.queue = rest;
        this.load(first, o.startPositionTicks, { source: o.mediaSourceId ?? undefined, audio: o.audioStreamIndex, sub: o.subtitleStreamIndex });
      }, this.loadMs).unref();
    } else if (this.deaf) return;
    else if (command === 'Pause' || command === 'Unpause') this.now({ playerState: command === 'Pause' ? 'PAUSED' : 'PLAYING' });
    else if (command === 'Seek') this.now({ currentTime: o.position });
    else if (command === 'Stop') setTimeout(() => this.end(), 5);
    else if (command === 'SetSubtitleStreamIndex') this.show(o.index);
    else assert.fail(`unbekannter Befehl ${command}`);
  }
  show(index) {
    this.text = index < 0 ? null : index;
    this.now({ activeTrackIds: this.active });
  }
  async answer({ type, appId, volume }) {
    this.asked.push(type);
    if (type === 'LAUNCH') {
      const refusal = this.refuses?.();
      if (refusal) throw refusal;
      if (this.consent) {
        this.say(NS.receiver, { type: 'LAUNCH_STATUS', status: 'USER_PENDING_AUTHORIZATION' });
        await this.consent;
      }
      this.start(appId);
    }
    if (type === 'STOP') {
      clearTimeout(this.loading);
      this.app = this.media = this.text = null;
      this.say(NS.receiver, this.receiver());
    }
    if (type === 'SET_VOLUME') Object.assign(this.volume, volume);
    return this.receiver();
  }
  openChannel(at) {
    const tv = this;
    const channel = Object.assign(new EventEmitter(), {
      at, localAddress: '192.168.1.20', closed: false, waits: new Set(),
      async open({ trust = false } = {}) {
        tv.opened++;
        await sleep(1);
        await tv.busy;
        if (channel.closed) throw failed('CLOSED');
        if (tv.off) throw failed('UNREACHABLE');
        if (tv.unproven && !trust) throw failed('UNTRUSTED');
        tv.channels.add(channel);
      },
      join: () => {},
      send(namespace, payload) {
        if (channel.closed) throw failed('CLOSED');
        if (namespace === NS.jellyfin) tv.told(structuredClone(payload));
      },
      async request(namespace, payload) {
        const cut = new Promise((_, reject) => channel.waits.add(reject));
        const reply = async () => {
          await sleep(1);
          if (namespace === NS.receiver) return tv.answer(payload);
          tv.asked.push(payload);
          if (payload.type === 'PAUSE' || payload.type === 'PLAY') tv.now({ playerState: payload.type === 'PAUSE' ? 'PAUSED' : 'PLAYING' });
          if (payload.type === 'EDIT_TRACKS_INFO') tv.show(payload.activeTrackIds[0] ?? -1);
          return tv.mediaStatus();
        };
        if (channel.closed) throw failed('CLOSED');
        const answer = structuredClone(await Promise.race([reply(), cut]));
        if (!channel.closed) channel.emit('message', { namespace, source: 'x', destination: '*', payload: answer }); // vor der Antwort, wie der echte Kanal
        return answer;
      },
      close: (error = null) => {
        if (channel.closed) return;
        channel.closed = true;
        for (const reject of channel.waits) reject(failed('CLOSED'));
        if (tv.channels.delete(channel)) channel.emit('closed', error);
      }
    });
    return channel;
  }
  /** Die Verbindung reisst ab. */
  cut() {
    for (const c of [...this.channels]) c.close(failed('CLOSED'));
  }
}

// ---------- App ----------

const DEVICES = [{ id: 'tv', name: 'Küche', model: 'Chromecast', address: '192.168.1.40', port: 8009, app: null }, { id: 'tv2', name: 'Schlafzimmer', model: 'Chromecast', address: '192.168.1.41', port: 8009, app: 'Netflix' }];

/** Die Uebertragung mit zwei Fernsehern. at: unter welchen Adressen welcher Server antwortet; text: was die App sich zuletzt gemerkt hat; network: null, im Heimnetz. */
function create(t, { player = {}, profile = {}, at = { [HOME]: 'S1' }, text = null, network = null, tv = new Tv(), tv2 = new Tv(), client = newClient(tv) } = {}) {
  const settings = structuredClone(DEFAULT_SETTINGS);
  Object.assign(settings.player, { resumeRewindSec: 0 }, player);
  const discovery = Object.assign(new EventEmitter(), { devices: DEVICES, noNetwork: false, runs: 0, start() { this.runs++; }, stop() { this.runs = 0; }, find: async (id) => DEVICES.find((d) => d.id === id) ?? null });
  const app = { tv, tv2, client, settings, discovery, log: [], text, profile: { url: HOME, alternateUrl: '', serverId: 's1', ...profile }, states: [] };
  const cast = (app.cast = new GoogleCast({
    getClient: () => app.client,
    getSettings: () => settings,
    store: { read: () => app.text, write: (s) => (app.text = s) },
    chooseTracks: (item, source, req) => TrackWish.choose(item, source, req, { prefs: { ...settings.player, allowTranscode: true }, uiLang: 'de' }),
    network: async () => network,
    addresses: { profile: () => app.profile, resolve: async () => [], probe: async (url) => (at[url] ? { id: at[url] } : null) },
    discovery,
    openChannel: (to) => (to.address === DEVICES[0].address ? tv : tv2).openChannel(to),
    log: (line) => app.log.push(line),
    timings: TIMINGS
  }));
  cast.on('state', (s) => app.states.push(s));
  app.phase = (phase, ms) => until(() => cast.state.phase === phase, `Phase ${phase} (ist ${cast.state.phase})`, ms);
  app.do = (type, more) => cast.command({ type, ...more });
  app.connect = async (id = 'tv') => {
    app.do('connect', { id });
    await app.phase('ready');
  };
  app.play = async (req) => {
    await cast.play(req);
    await app.phase('playing');
  };
  app.asks = (kind) => until(() => cast.state.ask?.kind === kind && cast.state.ask, `Frage ${kind}`);
  app.fails = (code, ms) => until(() => cast.state.error?.code === code && cast.state.error, `Fehler ${code} (ist ${cast.state.error?.code})`, ms);
  t.after(() => {
    cast.close();
    assert.ok(!app.log.some((l) => l.includes('geheim')), 'kein Token im Protokoll');
    assert.ok(!app.text?.includes('geheim'), 'kein Token in der Ablage');
  });
  return app;
}
const seconds = (s) => Math.round(s.session.positionTicks / SEC);

// ---------- Verbinden ----------

test('Verbinden: startet den Empfänger; ist er schon da, tritt die App bei', async (t) => {
  const app = create(t);
  assert.equal(app.cast.state.phase, 'off');
  assert.equal(app.cast.takes({ itemId: 'film' }), false);
  app.do('connect', { id: 'tv' });
  const { phase, device, session } = app.cast.state;
  assert.deepEqual([phase, device, session], ['connecting', { id: 'tv', name: 'Küche' }, null]);
  await app.phase('ready');
  assert.ok(app.tv.asked.includes('LAUNCH'));
  assert.deepEqual([app.cast.takes({ itemId: 'film' }), app.cast.takes({ itemId: 'film', here: true })], [true, false]);
  assert.deepEqual(app.cast.state.volume, { level: 0.5, muted: false, fixed: false, step: 0.05 });
  assert.deepEqual(app.tv.got, [], 'verbinden allein schickt dem Empfaenger noch kein Token');

  const second = create(t, { tv: app.tv });
  await second.connect();
  assert.equal(app.tv.asked.filter((a) => a === 'LAUNCH').length, 1, 'laeuft schon');
});

test('Suche nur, solange die Oberfläche es will; die Liste zeigt, was dort läuft', async (t) => {
  const app = create(t);
  app.do('search', { on: true });
  assert.deepEqual([app.discovery.runs, app.cast.state.searching], [1, true]);
  assert.deepEqual(app.cast.state.devices[1], { id: 'tv2', name: 'Schlafzimmer', model: 'Chromecast', app: 'Netflix' }, 'ohne Adresse');
  app.do('search', { on: false });
  assert.deepEqual([app.discovery.runs, app.cast.state.searching], [0, false]);
});

test('Verbinden scheitert: der Grund steht als Code da, die Verbindung ist aus', async (t) => {
  const app = create(t);
  app.tv.off = true;
  app.do('connect', { id: 'tv' });
  assert.deepEqual([(await app.fails('unreachable')).device, app.cast.state.phase], ['Küche', 'off']);
  app.do('connect', { id: 'weg' });
  await until(() => app.cast.state.error?.seq > 1, 'ein unbekanntes Geraet');
  assert.equal(app.cast.state.error.code, 'unreachable');

  app.tv.off = false;
  let tries = 0;
  app.tv.refuses = () => (tries++, failed('REFUSED', { reason: 'NOT_FOUND' }));
  app.do('connect', { id: 'tv' });
  assert.equal(app.cast.state.error, null, 'ein neuer Versuch raeumt den alten Fehler weg');
  await app.fails('launch');
  assert.equal(tries, 1);
  tries = 0;
  app.tv.refuses = () => (tries++ ? null : failed('REFUSED', { reason: 'CANCELLED' }));
  await app.connect();
  assert.equal(tries, 2, 'CANCELLED: einmal wiederholt');
});

test('Zustimmung am Fernseher: die App wartet länger und sagt es', async (t) => {
  const app = create(t);
  let allow;
  app.tv.consent = new Promise((r) => (allow = r));
  app.do('connect', { id: 'tv' });
  await until(() => app.cast.state.waiting, 'wartet auf den Fernseher');
  await sleep(TIMINGS.launch + 20);
  assert.equal(app.cast.state.phase, 'connecting', 'laenger als sonst');
  allow();
  await app.phase('ready');
  assert.equal(app.cast.state.waiting, false);

  const second = create(t);
  second.tv.consent = new Promise(() => {});
  second.do('connect', { id: 'tv' });
  await second.fails('refused');
});

test('Ohne Ausweis fragt die App, bevor das Gerät etwas bekommt: „nein“ trennt still, „ja“ gilt für immer', async (t) => {
  const app = create(t);
  app.tv.unproven = true;
  app.do('connect', { id: 'tv' });
  let ask = await app.asks('trust');
  assert.equal(ask.device, 'Küche');
  app.do('answer', { seq: ask.seq + 1, yes: true });
  assert.ok(app.cast.state.ask, 'eine Antwort auf eine andere Frage zaehlt nicht');
  app.do('answer', { seq: ask.seq, yes: false });
  await app.phase('off');
  assert.deepEqual([app.cast.state.error, app.cast.state.ask, app.tv.got.length], [null, null, 0]);

  app.do('connect', { id: 'tv' });
  ask = await app.asks('trust');
  app.do('answer', { seq: ask.seq, yes: true });
  await app.phase('ready');
  const later = create(t, { tv: app.tv, text: app.text });
  await later.connect();
  assert.equal(later.states.some((s) => s.ask), false, 'einmal je Geraet');
});

test('Abbrechen und ein anderes Gerät, während noch verbunden wird: der überholte Versuch ändert nichts mehr', async (t) => {
  const app = create(t);
  let go;
  app.tv.busy = new Promise((r) => (go = r));
  app.do('connect', { id: 'tv' });
  await sleep(5);
  app.do('connect', { id: 'tv' }); // Doppelklick
  assert.equal(app.tv.opened, 1);
  app.do('cancel');
  assert.deepEqual([app.cast.state.phase, app.cast.state.error], ['off', null]);
  app.do('connect', { id: 'tv' });
  app.do('connect', { id: 'tv2' });
  await app.phase('ready');
  go();
  await sleep(20);
  assert.deepEqual([app.cast.state.phase, app.cast.state.device.id, app.tv.channels.size, app.cast.state.error], ['ready', 'tv2', 0, null]);
});

// ---------- Abspielen ----------

test('Film: Stelle mit Rücksprung, Fassung und Spuren wie hier; der Stand des Geräts gilt', async (t) => {
  const app = create(t, { player: { resumeRewindSec: 10, maxBitrateMbps: 8 } });
  await app.connect();
  const playing = app.play({ itemId: 'film', audioIndex: 2, subtitleIndex: 4 });
  await app.phase('loading');
  await playing;
  assert.deepEqual(app.tv.plays(), [['film', 590, 'film-4k', 2, 4]]);
  const [m] = app.tv.got;
  assert.deepEqual([m.serverAddress, m.accessToken, m.userId, m.deviceId, m.serverId, m.serverVersion, m.receiverName, m.maxBitrate], [HOME, 'geheim', 'nutzer', 'pc', 'S1', '12.4.0', 'Kueche', 8e6]);
  const s = app.cast.state;
  assert.deepEqual([s.mine, s.canSeek, s.hasNext, s.session.nowPlaying.name, s.session.deviceName, seconds(s)], [true, true, false, 'Iron Meridian', 'Küche', 590]);
  assert.deepEqual([s.tracks.audio.map((r) => r.index), s.tracks.subtitles.map((r) => r.index), s.tracks.audioIndex, s.tracks.subtitleIndex, s.tracks.busy], [[1, 2], [3, 4, 5], 2, 4, false]);
  app.tv.finish();
  await app.phase('ready');
  assert.equal(app.cast.state.session.nowPlaying, null);
  assert.deepEqual(app.client.stops, [['film', 5400, 'Chromecast', 'Kueche']], 'das Ende meldet die App: vom Empfaenger nimmt es der Server nicht');
  await app.play({ itemId: 'film', resume: false });
  assert.equal(app.tv.plays()[1][1], 0, 'von vorn');
  assert.equal(app.tv.commands().includes('Stop'), false);
});

test('Datenrate: immer eine Zahl; von unterwegs die Grenze des Servers, ohne Grenze eine, die reicht', async (t) => {
  const sent = async (o) => {
    const app = create(t, o);
    await app.connect();
    await app.play({ itemId: 'film' });
    return app.tv.got[0].maxBitrate;
  };
  assert.equal(await sent({}), Rules.BITRATE_MAX);
  assert.equal(await sent({ network: { home: false, limitBps: 11e6 } }), 11e6);
  assert.equal(await sent({ network: { home: false, limitBps: 11e6 }, player: { maxBitrateMbps: 4 } }), 4e6);
  assert.equal(await sent({ player: { maxBitrateMbps: 4, allowTranscode: false } }), Rules.BITRATE_MAX, 'ohne Umwandeln gilt die eigene Grenze nicht');
});

test('Ein Titel, zu dem der Empfänger nichts sagt, verdrängt den nächsten nicht: der Empfänger beginnt neu', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.loadMs = 1e6;
  await app.cast.play({ itemId: 'film' });
  await until(() => app.tv.plays().length, 'geschickt');
  app.tv.loadMs = 5;
  await app.play({ itemId: 'other' });
  assert.deepEqual([app.tv.asked.filter((a) => a === 'STOP' || a === 'LAUNCH'), app.tv.plays().map((p) => p[0])], [['LAUNCH', 'STOP', 'LAUNCH'], ['film', 'other,part2,part3']]);
  assert.deepEqual([app.cast.state.session.nowPlaying.name, app.cast.state.error, app.states.some((s) => s.phase === 'off')], ['Paper Moons', null, false]);
  app.tv.now({ currentTime: 100 });
  app.do('pause', { value: true });
  assert.equal(app.tv.got.at(-1).command, 'Pause', 'der neue Empfaenger gehoert zur Verbindung');
});

test('Doppelklick zählt einmal; ein anderer Titel während des Ladens gewinnt', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.loadMs = 20;
  await Promise.all([app.cast.play({ itemId: 'film' }), app.cast.play({ itemId: 'film' })]);
  await until(() => app.tv.plays().length, 'geschickt');
  await sleep(3);
  await app.play({ itemId: 'other' });
  assert.deepEqual(app.tv.plays().map((p) => p[0]), ['film', 'other,part2,part3']);
  assert.equal(app.cast.state.session.nowPlaying.name, 'Paper Moons');
  await sleep(TIMINGS.silence * 2);
  assert.deepEqual([app.cast.state.phase, app.cast.state.error, app.tv.plays().length], ['playing', null, 2], 'der erste Versuch ist vergessen');
});

test('Film aus mehreren Dateien: die Teile danach gehen immer mit', async (t) => {
  const app = create(t, { player: { autoplayNext: false } });
  await app.connect();
  await app.play({ itemId: 'part2', partsOf: 'other' });
  assert.equal(app.tv.plays()[0][0], 'part2,part3');
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'part3', 'Teil 3');
  assert.equal(app.cast.state.hasNext, false);
});

test('Abspielen, während noch verbunden wird, wartet auf die Verbindung', async (t) => {
  const app = create(t);
  app.do('connect', { id: 'tv' });
  assert.equal(await app.cast.play({ itemId: 'film' }), true);
  await app.phase('playing');
  assert.equal(app.tv.plays().length, 1);
});

test('Der eigene Server nennt den Titel nicht: der Start scheitert, und dort läuft weiter, was lief', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  await assert.rejects(() => app.cast.play({ itemId: 'unbekannt' }));
  assert.deepEqual([app.cast.state.phase, app.cast.state.session.nowPlaying.id, app.tv.plays().length], ['playing', 'film', 1]);
});

// ---------- Adressen und Fehler ----------

test('Keine Antwort und auf dem Server nichts gehört: die nächste Adresse; sie gilt auch beim nächsten Mal', async (t) => {
  const app = create(t, { profile: { alternateUrl: 'https://jf.example' }, at: { [HOME]: 'S1', 'https://jf.example': 'S1' } });
  app.tv.reaches = (url) => url === 'https://jf.example';
  await app.connect();
  await app.play({ itemId: 'film' });
  assert.deepEqual(app.tv.got.map((m) => m.serverAddress), [HOME, 'https://jf.example']);
  await app.play({ itemId: 'other' });
  app.do('pause', { value: true });
  assert.deepEqual(app.tv.got.slice(2).map((m) => m.serverAddress), ['https://jf.example', 'https://jf.example']);
});

test('Erreicht er den Server nirgends, sagt es die App; „Erneut versuchen“ und „Hier abspielen“ kennen Titel und Stelle', async (t) => {
  const app = create(t);
  app.tv.reaches = () => false;
  await app.connect();
  await app.cast.play({ itemId: 'film', audioIndex: 2 });
  const e = await app.fails('server');
  assert.deepEqual([e.device, e.title, app.cast.state.phase], ['Küche', 'Iron Meridian', 'ready']);
  app.tv.reaches = () => true;
  app.do('retry');
  await app.phase('playing');
  assert.deepEqual([app.tv.plays().at(-1), app.cast.state.error], [['film', 600, 'film-4k', 2, -1], null]);

  app.tv.reaches = () => false;
  await app.cast.play({ itemId: 'e1' });
  await app.fails('server');
  assert.deepEqual([app.cast.state.phase, app.cast.state.session.nowPlaying], ['ready', null], 'der Titel davor ist auch weg');
  const here = await app.do('here', { failed: true });
  assert.deepEqual([here.itemId, here.startTicks, here.mediaSourceId, here.here], ['e1', 0, 'e1-1', true]);
});

test('Er hat sich beim Server gemeldet: die App wartet länger, dann kann er den Titel nicht', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.loadMs = TIMINGS.silence + 40;
  await app.play({ itemId: 'film' });
  app.tv.loadMs = 1e6;
  const since = Date.now();
  await app.cast.play({ itemId: 'other' });
  await app.fails('media');
  clearTimeout(app.tv.loading);
  assert.ok(Date.now() - since >= TIMINGS.silence + 50, `${Date.now() - since} ms`);
  assert.equal(app.tv.plays().length, 2, 'dieselbe Adresse nicht noch einmal');
  assert.equal(app.cast.state.phase, 'ready');
  // Doch noch: dann laeuft er eben, und der Fehler ist hinfaellig
  app.tv.load('other');
  await app.phase('playing');
  assert.deepEqual([app.cast.state.mine, app.cast.state.error, app.cast.state.session.nowPlaying.id], [true, null, 'other']);
});

test('Lehnt der Server etwas ab, liegt es am Titel: der Fehler steht gleich da, ohne eine andere Adresse zu versuchen', async (t) => {
  const app = create(t, { profile: { alternateUrl: 'https://jf.example' }, at: { [HOME]: 'S1', 'https://jf.example': 'S1' } });
  await app.connect();
  for (const type of ['connectionerror', 'playbackerror']) {
    const since = Date.now();
    app.tv.reaches = () => (setTimeout(() => app.tv.say(NS.jellyfin, { type, message: '' }), 2), false);
    await app.cast.play({ itemId: 'other' });
    assert.equal((await app.fails('media')).title, 'Paper Moons');
    assert.ok(Date.now() - since < TIMINGS.silence, 'ohne die Frist abzuwarten');
    app.tv.reaches = () => true;
    app.do('retry');
    await app.phase('playing');
  }
  assert.deepEqual([app.tv.plays().length, app.tv.asked.filter((a) => a === 'LAUNCH').length], [4, 1], 'er hat geantwortet: kein Neustart');
});

test('Unverschlüsselt nur nach Zustimmung, einmal je Server', async (t) => {
  const tv = new Tv();
  tv.reaches = (url) => url === HOME;
  const app = create(t, { tv, client: newClient(tv, { baseUrl: 'https://jf.example' }), profile: { url: 'https://jf.example' }, at: { [HOME]: 'S1', 'https://jf.example': 'S1' } });
  await app.connect();
  await app.cast.play({ itemId: 'film' });
  let ask = await app.asks('plain');
  assert.deepEqual(tv.got.map((m) => m.serverAddress), ['https://jf.example']);
  app.do('answer', { seq: ask.seq, yes: false });
  await app.fails('server');
  app.do('retry');
  ask = await app.asks('plain');
  await app.cast.play({ itemId: 'other' }); // die Frage gehoerte zum Titel davor
  assert.equal(app.cast.state.ask, null);
  ask = await app.asks('plain');
  app.do('answer', { seq: ask.seq, yes: true });
  await app.phase('playing');
  assert.deepEqual([app.cast.state.session.nowPlaying.name, tv.got.at(-1).serverAddress], ['Paper Moons', HOME]);
  await app.play({ itemId: 'film' });
  assert.equal(app.cast.state.ask, null);
});

test('Beenden während des Ladens und kein später Fehler danach', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.loadMs = 1e6;
  await app.cast.play({ itemId: 'film' });
  await until(() => app.tv.plays().length, 'geschickt');
  app.do('stop');
  assert.equal(app.cast.state.phase, 'off');
  await until(() => !app.tv.app, 'der Empfaenger ist aus');
  await sleep(TIMINGS.silence * 2);
  clearTimeout(app.tv.loading);
  assert.deepEqual([app.cast.state.phase, app.cast.state.error, app.tv.commands()], ['off', null, ['PlayNow', 'Stop']]);
});

test('Verbindung weg, während der Titel lädt: danach geht es weiter, ohne ihn zweimal zu starten', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.loadMs = 15;
  await app.cast.play({ itemId: 'film' });
  await until(() => app.tv.plays().length, 'geschickt');
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  await sleep(30);
  app.tv.off = false;
  await app.phase('playing');
  assert.equal(app.tv.plays().length, 1);
  assert.equal(app.cast.state.error, null);
});

// ---------- Folgen ----------

test('Serie: die folgenden Folgen gehen mit und laufen von selbst weiter, am Ende ist Schluss', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  assert.deepEqual([app.tv.plays()[0][0], app.cast.state.hasNext], ['e1,e2,e3', true]);
  app.tv.finish(20);
  assert.deepEqual([app.cast.state.phase, app.cast.state.session.nowPlaying.id, seconds(app.cast.state)], ['loading', 'e2', 0], 'dazwischen steht schon die naechste da');
  await app.phase('playing');
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'e3' && app.cast.state.phase === 'playing', 'Folge 3');
  await until(() => app.cast.state.tracks, 'ihre Spuren');
  assert.deepEqual([app.cast.state.hasNext, app.tv.plays().length], [false, 1], 'ueberall Deutsch, auch wo es an anderer Stelle steht: nichts neu geladen');
  app.tv.finish();
  await app.phase('ready');
});

test('Warteschlange: weichen Ton oder Untertitel ab, beginnt die Folge gleich noch einmal mit den richtigen', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  app.tv.finish();
  await until(() => app.tv.plays().length === 2, 'neu gestartet');
  assert.deepEqual(app.tv.plays()[1], ['e2,e3', 0, 'e2-1', 1, 3], 'Englisch steht dort an erster Stelle');
  await until(() => app.cast.state.phase === 'playing' && app.cast.state.tracks?.audioIndex === 1, 'mit Englisch');
});

test('Warteschlange: setzt der eigene Server gerade aus, wenn die Folge beginnt, kommen ihre Spuren und die gewählte Sprache nach', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  app.client.drops = Infinity;
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'e2' && app.cast.state.phase === 'playing', 'Folge 2');
  await sleep(50);
  assert.deepEqual([app.cast.state.tracks, app.tv.plays().length], [null, 1]);
  app.client.drops = 0;
  await until(() => app.tv.plays().length === 2, 'neu gestartet');
  const [ids, , ...more] = app.tv.plays()[1];
  assert.deepEqual([ids, ...more], ['e2,e3', 'e2-1', 1, 3]);
  await until(() => app.cast.state.phase === 'playing' && app.cast.state.tracks?.audioIndex === 1, 'mit Englisch');
  assert.equal(app.cast.state.error, null);
});

test('Warteschlange: ist die Verbindung weg, wenn die Spuren der Folge nachkommen, gilt, was der Fernseher danach zeigt', async (t) => {
  for (const [meanwhile, play, phase] of [
    [(tv) => tv.now({ playerState: 'PAUSED', currentTime: 300 }), ['e2,e3', 300, 'e2-1', 1, 3], 'paused'],
    [(tv) => (tv.finish(0), sleep(5)), ['e3', 0, 'e3-1', 2, 3], 'playing']
  ]) {
    const app = create(t);
    await app.connect();
    await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
    app.client.drops = Infinity;
    app.tv.finish();
    await until(() => app.cast.state.session.nowPlaying?.id === 'e2' && app.cast.state.phase === 'playing', 'Folge 2');
    app.tv.off = true;
    app.tv.cut();
    await app.phase('lost');
    app.client.drops = 0;
    await sleep(30);
    await meanwhile(app.tv);
    app.tv.off = false;
    await until(() => app.tv.plays().length === 2, 'neu gestartet');
    assert.deepEqual(app.tv.plays()[1], play);
    await app.phase(phase);
    await sleep(50);
    assert.deepEqual([app.tv.plays().length, app.cast.state.error], [2, null]);
  }
});

test('Warteschlange: „Nächste Folge“ während eines Aussetzers misslingt; die laufende bekommt ihre Spuren danach trotzdem', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  const { getItem } = app.client;
  app.client.getItem = async (id) => {
    if (id === 'e3') await sleep(40); // laenger, als die laufende Folge bis zur naechsten Frage wartet
    throw failed('OFFLINE');
  };
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'e2' && app.cast.state.phase === 'playing', 'Folge 2');
  app.do('next');
  await until(() => app.cast.state.error?.code === 'load', 'es geht nicht');
  app.client.getItem = getItem;
  await until(() => app.tv.plays().length === 2, 'neu gestartet');
  assert.deepEqual([app.tv.plays()[1][0], ...app.tv.plays()[1].slice(2)], ['e2,e3', 'e2-1', 1, 3]);
  await until(() => app.cast.state.phase === 'playing' && app.cast.state.tracks?.audioIndex === 1, 'mit Englisch');
});

test('Warteschlange: „Nächste Folge“ kommt beim Gerät nicht an: die laufende läuft ungestört weiter, und ihre Spuren sind gleich da', async (t) => {
  const app = create(t);
  Object.assign(app.cast.t, { poll: 60000, giveUp: 60000 }); // gleich, nicht erst mit der naechsten Nachricht oder nach der Frist
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  const { getItem } = app.client;
  let answer = null;
  app.client.getItem = (id) => (id === 'e2' ? new Promise((ok) => (answer = () => ok(getItem.call(app.client, id)))) : getItem.call(app.client, id));
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'e2' && app.cast.state.phase === 'playing', 'Folge 2');
  app.tv.loses = 1;
  app.do('next');
  await until(() => app.tv.plays().length === 2, 'Folge 3 geschickt');
  answer();
  await app.fails('server');
  await until(() => app.cast.state.tracks?.busy === false, 'ihre Spuren');
  await sleep(TIMINGS.confirm * 2);
  assert.deepEqual([app.cast.state.phase, app.cast.state.tracks.audioIndex, app.cast.state.tracks.subtitleIndex], ['playing', 2, 3], 'so, wie das Geraet sie spielt');
  assert.deepEqual([app.tv.plays().length, app.tv.asked.includes('STOP')], [2, false], 'fuer die gewaehlte Sprache beginnt der Empfaenger nicht von selbst neu');
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'e3' && app.cast.state.tracks?.busy === false, 'Folge 3');
});

test('Warteschlange: ein anderer Titel kommt der Folge beim Neuverbinden zuvor und misslingt; ihre Spuren kommen danach trotzdem', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  app.client.drops = Infinity;
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'e2' && app.cast.state.phase === 'playing', 'Folge 2');
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  app.client.drops = 0;
  await sleep(30);
  app.cast.play({ itemId: 'gibt es nicht' });
  app.tv.off = false;
  await app.fails('load');
  await until(() => app.tv.plays().length === 2, 'neu gestartet');
  assert.deepEqual([app.tv.plays()[1][0], ...app.tv.plays()[1].slice(2)], ['e2,e3', 'e2-1', 1, 3]);
});

test('Warteschlange: stimmt nur die Textspur nicht, schaltet das Gerät sie um, ohne neu zu laden', async (t) => {
  const app = create(t, { player: { autoplayNext: true } });
  await app.connect();
  await app.play({ itemId: 'e2', audioIndex: 2, subtitleIndex: 3 });
  app.tv.text = 4; // so hiesse seine Spur hier nicht
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'e3' && app.cast.state.tracks?.busy === false, 'Folge 3');
  assert.deepEqual([app.tv.plays().length, app.tv.text, app.cast.state.tracks.audioIndex, app.cast.state.tracks.subtitleIndex], [1, 3, 1, 3]);
});

test('Ohne „Nächste Folge automatisch“ endet es nach der Folge; der Knopf startet die nächste trotzdem', async (t) => {
  const app = create(t, { player: { autoplayNext: false } });
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2 });
  assert.deepEqual([app.tv.plays()[0][0], app.cast.state.hasNext], ['e1', true]);
  app.do('next');
  await app.phase('loading');
  app.do('next'); // Doppelklick
  await until(() => app.cast.state.phase === 'playing' && app.cast.state.session.nowPlaying.id === 'e2', 'Folge 2');
  assert.deepEqual(app.tv.plays().slice(1).map((p) => [p[0], p[3]]), [['e2', 1]]);
  app.tv.finish();
  await app.phase('ready');
});

test('Zwischen zwei Folgen kommt nichts mehr: nach der Frist ist Schluss; abgebrochen am Fernseher: gleich', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  app.tv.finish(1e6);
  await sleep(TIMINGS.grace + 20);
  assert.equal(app.cast.state.phase, 'loading');
  await app.phase('ready');
  await app.play({ itemId: 'e1' });
  app.tv.now({ playerState: 'IDLE', idleReason: 'CANCELLED' });
  await app.phase('ready');
  assert.equal(app.cast.state.error, null);
});

test('Die nächste Folge der Warteschlange lässt sich nicht abspielen: der Fehler nennt sie, „Erneut versuchen“ startet sie', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  app.tv.finish(1e6);
  app.tv.say(NS.jellyfin, { type: 'playbackerror', message: 'NoCompatibleStream' });
  assert.equal((await app.fails('media')).title, Rules.titleOf(items.e2));
  assert.equal(app.cast.state.phase, 'ready');
  app.do('retry');
  await app.phase('playing');
  assert.deepEqual(app.tv.plays()[1].slice(0, 2), ['e2,e3', 0]);
});

test('Folgenwechsel genau während eines Befehls: die neue Folge beginnt mit ihrem eigenen Stand', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  app.tv.deaf = true;
  app.do('seek', { to: 1700 });
  app.do('pause', { value: true });
  app.do('subtitles', { index: 4 });
  assert.deepEqual([app.cast.state.phase, seconds(app.cast.state), app.cast.state.tracks.subtitleIndex, app.cast.state.tracks.busy], ['paused', 1700, 4, true]);
  app.tv.load('e3');
  await until(() => app.cast.state.tracks && app.cast.state.session.nowPlaying.id === 'e3', 'Folge 3');
  const s = app.cast.state;
  assert.deepEqual([s.phase, seconds(s), s.tracks.subtitleIndex, s.tracks.busy], ['playing', 0, -1, false]);
  await sleep(TIMINGS.confirm * 2);
  assert.equal(app.cast.state.tracks.subtitleIndex, -1);
});

// ---------- Befehle ----------

test('Pause, Springen, Lautstärke: sofort in der Anzeige; ohne Bestätigung gilt wieder der Stand des Geräts', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.do('pause', { value: true });
  assert.equal(app.cast.state.phase, 'paused');
  app.do('pause', { value: true });
  assert.deepEqual(app.tv.commands(), ['PlayNow', 'Pause']);
  app.do('skip', { by: -30 });
  assert.equal(seconds(app.cast.state), 570);
  assert.deepEqual(app.tv.got.at(-1).options, { position: 570 });

  app.tv.deaf = true;
  app.do('pause', { value: false });
  app.do('seek', { to: 9999 });
  assert.deepEqual([app.cast.state.phase, seconds(app.cast.state)], ['playing', 5400], 'nie hinter das Ende');
  await sleep(TIMINGS.confirm + 40);
  assert.deepEqual([app.cast.state.phase, seconds(app.cast.state)], ['paused', 570]);

  app.do('volume', { level: 0.8 });
  assert.equal(app.cast.state.volume.level, 0.8);
  app.do('mute', { value: true });
  await until(() => app.tv.volume.level === 0.8 && app.tv.volume.muted, 'am Geraet');
  app.tv.volume.controlType = 'fixed';
  app.tv.say(NS.receiver, app.tv.receiver());
  const asked = app.tv.asked.length;
  app.do('volume', { level: 0.1 });
  assert.deepEqual([app.cast.state.volume.fixed, app.cast.state.volume.level, app.tv.asked.slice(asked).includes('SET_VOLUME')], [true, 0.8, false]);
});

test('Beim Ziehen geht nur der letzte Wert hinaus', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  for (const to of [100, 200, 300, 400]) app.do('seek', { to });
  for (const level of [0.6, 0.7, 0.9]) app.do('volume', { level });
  assert.equal(seconds(app.cast.state), 400);
  await sleep(TIMINGS.seek * 3);
  assert.deepEqual(app.tv.got.filter((m) => m.command === 'Seek').map((m) => m.options.position), [100, 400]);
  assert.deepEqual([app.tv.asked.filter((a) => a === 'SET_VOLUME').length, app.tv.volume.level, app.cast.state.volume.level], [2, 0.9, 0.9]);
});

test('Ton: der Titel lädt an seiner Stelle neu und bleibt in der Pause; bis er da ist, zählt kein zweiter Wechsel', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  app.tv.now({ currentTime: 321.5, playerState: 'PAUSED' });
  app.do('audio', { index: 2 });
  app.do('audio', { index: 1 });
  app.do('subtitles', { index: 4 });
  assert.deepEqual([app.cast.state.phase, app.cast.state.tracks.audioIndex, app.cast.state.tracks.busy, app.cast.state.session.positionTicks / SEC], ['loading', 2, true, 321.5]);
  await app.phase('paused');
  assert.deepEqual([app.tv.commands(), app.tv.plays()[1], app.tv.media.playerState], [['PlayNow', 'PlayNow', 'Pause'], ['e1,e2,e3', 321.5, 'e1-1', 2, -1], 'PAUSED']);
  assert.deepEqual([app.cast.state.tracks.audioIndex, app.cast.state.tracks.busy, app.states.some((s) => s.phase === 'ready' && s.session.nowPlaying)], [2, false, false]);
  await sleep(TIMINGS.grace * 2);
  assert.deepEqual([app.cast.state.phase, app.client.stops], ['paused', []], 'das Ende des alten Ladens ist keins');
});

test('Untertitel: Textspuren schaltet das Gerät um, die im Bild brauchen ein neues Laden; danach bleibt keine alte stehen', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  const pick = async (index) => {
    const n = app.tv.got.length;
    app.do('subtitles', { index });
    assert.deepEqual([app.cast.state.tracks.subtitleIndex, app.cast.state.tracks.busy], [index, true]);
    await until(() => !app.cast.state.tracks.busy, `Untertitel ${index}`);
    return [app.cast.state.tracks.subtitleIndex, app.tv.text, app.tv.got.slice(n).map((m) => m.command).join()];
  };
  assert.deepEqual(await pick(4), [4, 4, 'SetSubtitleStreamIndex']);
  assert.deepEqual(await pick(3), [3, 3, 'SetSubtitleStreamIndex']);
  assert.deepEqual(await pick(5), [5, null, 'PlayNow'], 'die Textspur blieb nach dem Laden an: die App schaltet sie ab');
  assert.deepEqual(await pick(-1), [-1, null, 'PlayNow']);
  assert.deepEqual(await pick(4), [4, 4, 'SetSubtitleStreamIndex']);
  assert.deepEqual(await pick(-1), [-1, null, 'SetSubtitleStreamIndex']);

  app.tv.show(3); // jemand stellt sie am Fernseher um
  await until(() => app.cast.state.tracks.subtitleIndex === 3, 'von dort');
  app.tv.deaf = true;
  app.do('subtitles', { index: 4 });
  await until(() => !app.cast.state.tracks.busy, 'nicht bestaetigt');
  assert.equal(app.cast.state.tracks.subtitleIndex, 3, 'es gilt, was das Geraet zeigt');
  app.do('subtitles', { index: 77 });
  assert.equal(app.cast.state.tracks.busy, false, 'eine Spur, die es nicht gibt');
});

test('Ein neuer Titel ohne Untertitel: die Textspur des alten verschwindet', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film', subtitleIndex: 4 });
  await app.play({ itemId: 'other', subtitleIndex: -1 });
  await until(() => app.tv.text === null && !app.cast.state.tracks.busy, 'aus');
  assert.equal(app.cast.state.tracks.subtitleIndex, -1);
});

test('Die Wahl von Ton und Untertiteln geht zur nächsten Folge mit', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  app.do('audio', { index: 2 });
  await until(() => !app.cast.state.tracks.busy, 'Ton');
  app.do('subtitles', { index: 3 });
  await until(() => !app.cast.state.tracks.busy, 'Untertitel');
  app.tv.finish();
  await until(() => app.tv.plays().length === 3, 'Folge 2');
  assert.deepEqual(app.tv.plays()[2].slice(3), [1, 3]);
});

// ---------- Uebernahme und zurueck ----------

test('Aus dem Player: erst verbinden, dann übergeben, dann dort weiter; scheitert es, wird nichts übergeben', async (t) => {
  const app = create(t);
  let handed = 0;
  const handover = async () => (handed++, assert.equal(app.tv.channels.size, 1), { itemId: 'film', mediaSourceId: 'film-hd', startTicks: 1234 * SEC });
  app.tv.off = true;
  assert.equal(await app.cast.takeOver('tv', handover, 'Iron Meridian'), false);
  assert.deepEqual([handed, app.cast.state.error.code], [0, 'unreachable']);
  app.tv.off = false;
  assert.equal(await app.cast.takeOver('tv', handover, 'Iron Meridian'), true);
  await app.phase('playing');
  assert.deepEqual([handed, app.tv.plays()], [1, [['film', 1234, 'film-hd', 1, -1]]], 'ohne Ruecksprung');
  assert.equal(await app.cast.takeOver('tv', async () => ({ itemId: 'other', startTicks: 0 })), true, 'schon verbunden');
  await until(() => app.cast.state.session.nowPlaying?.name === 'Paper Moons' && app.cast.state.phase === 'playing', 'der andere Titel');
});

test('Der Player schließt, bevor er übergeben hat: das Gerät bleibt verbunden, und niemand fragt mehr nach seinem Titel', async (t) => {
  const app = create(t);
  foreign(app);
  let handed = 0;
  const takeOver = () => app.cast.takeOver('tv', async () => (handed++, null), 'Iron Meridian');
  const connected = takeOver();
  app.cast.dropTakeOver();
  assert.equal(await connected, true);
  assert.deepEqual([app.cast.state.phase, app.cast.state.mine, app.states.some((s) => s.ask), handed], ['playing', false, false, 0], 'noch beim Verbinden');

  const asked = takeOver();
  await app.asks('replace');
  app.cast.dropTakeOver();
  assert.equal(await asked, true);
  assert.deepEqual([app.cast.state.ask, app.cast.state.phase, handed], [null, 'playing', 0], 'waehrend der Frage');

  // Die eigene Uebertragung wartet wieder so lange auf die Verbindung wie ohne ihn
  const own = create(t);
  await own.connect();
  await own.play({ itemId: 'film' });
  own.tv.off = true;
  own.tv.cut();
  await own.phase('lost');
  own.cast.takeOver('tv', async () => (handed++, null), 'Paper Moons');
  own.cast.dropTakeOver();
  await sleep(TIMINGS.patience + 40);
  assert.deepEqual([own.cast.state.phase, own.cast.state.error, handed], ['lost', null, 0]);
  own.tv.off = false;
  await own.phase('playing');
  own.cast.dropTakeOver();
  assert.deepEqual([own.cast.state.phase, own.cast.state.session.nowPlaying.id], ['playing', 'film'], 'ohne Player gibt es nichts zu verwerfen');
});

test('„Hier fortsetzen“: Stelle, Fassung und Spuren als Anfrage, dort ist gleich Schluss', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film', mediaSourceId: 'film-hd', audioIndex: 2 });
  app.tv.now({ currentTime: 900, playerState: 'PAUSED' });
  const req = await app.do('here');
  assert.equal(app.cast.state.phase, 'off');
  assert.deepEqual([req.itemId, req.mediaSourceId, req.startTicks / SEC, req.here, app.cast.takes(req)], ['film', 'film-hd', 900, true, false]);
  const how = { prefs: DEFAULT_SETTINGS.player, uiLang: 'de', outChannels: 2 };
  assert.equal(TrackWish.choose(items.film, items.film.MediaSources[1], req, how).audioIndex, 2, 'der Player spielt dieselbe Spur');
  await until(() => !app.tv.app, 'der Empfaenger ist aus');
  assert.equal(app.tv.commands().at(-1), 'Stop');
});

test('Beenden: erst anhalten (der Empfänger meldet die Stelle), dann der Empfänger; ein neuer Start wartet darauf', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.do('stop');
  assert.equal(app.cast.state.phase, 'off');
  app.do('connect', { id: 'tv' });
  await app.phase('ready');
  assert.deepEqual([app.tv.commands(), app.tv.asked.filter((a) => a === 'STOP' || a === 'LAUNCH')], [['PlayNow', 'Stop'], ['LAUNCH', 'STOP', 'LAUNCH']]);
  assert.deepEqual(app.client.stops, [], 'der Empfaenger hat das Ende gemeldet');
});

test('Das Ende meldet die App nur, wenn der Server es vom Empfänger nicht hat: krumme Stelle, beendet mitten im Titel', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.rest = 0.25;
  await app.play({ itemId: 'film' });
  app.tv.now({ currentTime: 700, playerState: 'PAUSED' });
  app.do('stop');
  await until(() => app.client.stops.length, 'beim Beenden');
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv.now({ currentTime: 800, playerState: 'PAUSED' });
  app.tv.end(); // mit der Fernbedienung
  await app.phase('ready');
  await app.play({ itemId: 'film' });
  app.tv.now({ currentTime: 900, playerState: 'PAUSED' });
  app.tv.app = app.tv.media = null;
  app.tv.say(NS.receiver, app.tv.receiver());
  await app.phase('off');
  assert.deepEqual(app.client.stops, [700, 800, 900].map((at) => ['film', at, 'Chromecast', 'Kueche']));
});

test('Ein anderes Gerät: dort läuft der Titel weiter, sobald es bereit ist; das alte endet erst dann', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film', audioIndex: 2 });
  app.tv.now({ currentTime: 700 });
  app.tv2.off = true;
  app.do('connect', { id: 'tv2' });
  assert.deepEqual([app.cast.state.phase, app.cast.state.device.name], ['connecting', 'Schlafzimmer']);
  await app.fails('unreachable');
  assert.deepEqual([app.cast.state.device.id, app.cast.state.phase, app.tv.commands()], ['tv', 'playing', ['PlayNow']], 'das alte spielt weiter');
  app.tv2.off = false;
  app.do('connect', { id: 'tv2' });
  await until(() => app.cast.state.device?.id === 'tv2' && app.cast.state.phase === 'playing', 'auf dem anderen');
  assert.deepEqual([app.tv2.plays()[0].slice(2), app.tv2.plays()[0][1] >= 700], [['film-4k', 2, -1], true]);
  await until(() => !app.tv.app, 'das alte ist aus');
});

test('Auf dem anderen Gerät läuft schon etwas und soll bleiben: hier geht alles weiter', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv2.start();
  app.tv2.load('e3');
  app.do('connect', { id: 'tv2' });
  let ask = await app.asks('replace');
  assert.deepEqual([ask.device, ask.next], ['Schlafzimmer', 'Iron Meridian']);
  // Die Verbindung reisst ab, waehrend die Frage offen ist: sie bleibt, was sie war
  app.tv2.cut();
  await until(() => app.tv2.opened === 2 && app.cast.state.phase === 'playing', 'neu verbunden');
  assert.equal(app.cast.state.ask?.seq, ask.seq);
  app.do('answer', { seq: ask.seq, yes: false });
  await until(() => app.cast.state.device.id === 'tv', 'zurueck');
  assert.deepEqual([app.cast.state.phase, app.cast.state.session.nowPlaying.id, app.tv.commands(), app.tv2.got], ['playing', 'film', ['PlayNow'], []]);
  assert.equal(app.cast.state.error, null);
});

// ---------- Fremde Uebertragung ----------

/** Eine andere App hat dort etwas gestartet. */
const foreign = (app) => {
  app.tv.start();
  app.tv.load('e3', 60 * SEC);
};

test('Fremde Übertragung: gezeigt und nur über den Medienstand gesteuert; „Trennen“ lässt sie laufen', async (t) => {
  const app = create(t);
  foreign(app);
  app.do('connect', { id: 'tv' });
  await app.phase('playing');
  await until(() => app.cast.state.session.nowPlaying.seriesName === 'Harbor Lights', 'mit dem Eintrag des Servers');
  const s = app.cast.state;
  assert.deepEqual([s.mine, s.tracks, s.hasNext, s.canSeek], [false, null, false, true]);
  app.do('pause', { value: true });
  await until(() => app.tv.media.playerState === 'PAUSED', 'angehalten');
  app.do('seek', { to: 300 });
  await until(() => app.tv.asked.some((a) => a.currentTime === 300), 'gesprungen');
  app.do('audio', { index: 2 });
  app.do('next');
  app.do('disconnect');
  await sleep(20);
  assert.deepEqual([app.cast.state.phase, app.tv.got, !!app.tv.app], ['off', [], true], 'kein Wort an den Empfaenger');
});

test('Läuft dort etwas Fremdes, fragt die App vor dem Ersetzen', async (t) => {
  const app = create(t);
  foreign(app);
  app.do('connect', { id: 'tv' });
  await app.phase('playing');
  assert.equal(await app.cast.play({ itemId: 'film' }), true);
  let ask = await app.asks('replace');
  assert.deepEqual([ask.title.startsWith('Harbor Lights'), ask.next], [true, 'Iron Meridian']);
  app.do('answer', { seq: ask.seq, yes: false });
  await sleep(10);
  assert.deepEqual([app.tv.got.length, app.cast.state.phase, app.cast.state.mine], [0, 'playing', false]);
  await app.cast.play({ itemId: 'film' });
  ask = await app.asks('replace');
  app.do('answer', { seq: ask.seq, yes: true });
  await until(() => app.cast.state.mine && app.cast.state.phase === 'playing', 'ersetzt');
  assert.equal(app.tv.plays().length, 1);

  const second = create(t);
  foreign(second);
  let handed = 0;
  const done = second.cast.takeOver('tv', async () => (handed++, null), 'Iron Meridian');
  ask = await second.asks('replace');
  assert.equal(ask.next, 'Iron Meridian');
  second.do('answer', { seq: ask.seq, yes: false });
  await done;
  assert.equal(handed, 0, 'der Player laeuft weiter');
});

test('Startet jemand anderes etwas, gehört die Übertragung ihm; eine andere App dort beendet sie', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv.load('e2', 0, { token: 'fremd' });
  await until(() => !app.cast.state.mine, 'fremd');
  app.do('stop');
  await sleep(20);
  assert.deepEqual([app.tv.commands(), !!app.tv.app, app.client.stops], [['PlayNow'], true, []], 'kein Stop fuer Fremdes');

  await app.phase('off');
  app.tv.app = null;
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv.start('CA5E8412', 'Netflix');
  app.tv.say(NS.receiver, app.tv.receiver());
  await app.fails('taken');
  assert.equal(app.cast.state.phase, 'off');

  // Meist ist dort erst nichts und dann die andere App; bleibt es dabei, gibt es nichts zu melden
  const empty = () => {
    app.tv.app = app.tv.media = null;
    app.tv.say(NS.receiver, app.tv.receiver());
  };
  for (const next of ['Netflix', null]) {
    empty();
    await app.connect();
    empty();
    assert.deepEqual([app.cast.state.phase, app.cast.state.error], ['off', null]);
    if (next) app.tv.start('CA5E8412', next);
    app.tv.say(NS.receiver, app.tv.receiver());
    await until(() => !app.tv.channels.size, 'nicht laenger verbunden als noetig');
    assert.equal(app.cast.state.error?.code, next ? 'taken' : undefined);
  }
});

// ---------- Verbindung weg, Wiederanschluss, Ende ----------

test('Verbindung weg: neu verbunden und derselbe Titel; ist dort inzwischen Schluss, endet es still', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  assert.deepEqual([app.cast.state.device.name, app.cast.state.session.nowPlaying.name], ['Küche', 'Iron Meridian']);
  await sleep(30);
  app.tv.off = false;
  await app.phase('playing');
  app.do('pause', { value: true });
  assert.deepEqual(app.tv.commands(), ['PlayNow', 'Pause']);

  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  app.tv.app = app.tv.media = null;
  app.tv.off = false;
  await app.phase('off');
  assert.equal(app.cast.state.error, null);
});

test('Verbindung weg und bleibt weg: nach der Frist Schluss; Aufwachen beginnt sofort von vorn', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  await sleep(TIMINGS.giveUp - 60);
  app.cast.wake();
  await sleep(100);
  assert.equal(app.cast.state.phase, 'lost', 'die Frist zaehlt neu');
  await app.fails('lost');
  assert.equal(app.cast.state.phase, 'off');
  app.tv.off = false;
  app.cast.wake();
  await app.phase('playing');
  assert.equal(app.tv.plays().length, 1, 'nach dem Aufwachen still wieder dran');
});

test('Aufwachen: eine tote Verbindung wird erkannt, eine lebende bleibt', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.cast.wake();
  await sleep(TIMINGS.answer + 20);
  assert.equal(app.tv.opened, 1);
  const [channel] = app.tv.channels;
  channel.request = async () => {
    throw failed('TIMEOUT');
  };
  app.cast.wake();
  await until(() => app.tv.opened === 2, 'neu verbunden');
  await app.phase('playing');
});

test('Neuer Start der App: schließt sich still derselben Übertragung wieder an, mit Titel, Spuren und Folgen', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  const { got } = app.tv;
  assert.equal(app.cast.close(), null);
  assert.deepEqual([got.length, !!app.tv.app, app.tv.channels.size], [1, true, 0], 'kein Stop, Verbindung zu');

  const again = create(t, { tv: app.tv, text: app.text });
  again.cast.accountChanged(again.client);
  assert.deepEqual([again.cast.state.phase, again.cast.takes({ itemId: 'film' })], ['off', false], 'unsichtbar, bis es klappt');
  await again.phase('playing');
  await until(() => again.cast.state.tracks && again.cast.state.hasNext, 'der Eintrag');
  assert.deepEqual([again.cast.state.mine, again.cast.state.session.nowPlaying.id, again.cast.state.tracks.audioIndex, again.discovery.runs], [true, 'e1', 2, 0]);
  again.do('pause', { value: true });
  assert.deepEqual([got.at(-1).command, got.at(-1).accessToken, got.at(-1).serverAddress], ['Pause', 'geheim', HOME]);
  app.tv.finish();
  await until(() => again.tv.plays().length === 2, 'die naechste Folge');
  assert.deepEqual(again.tv.plays()[1], ['e2,e3', 0, 'e2-1', 1, 3], 'mit denselben Spuren');
});

test('Neuer Start der App: Spuren gibt es erst mit den Folgen; ein anderer Titel, der derweil misslingt, nimmt sie nicht mit', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  app.cast.close();

  const again = create(t, { tv: app.tv, text: app.text });
  const { getEpisodes, getItem } = again.client;
  let answer = null;
  let refuse = null;
  again.client.getEpisodes = () => new Promise((ok) => (answer = () => ok(getEpisodes())));
  again.client.getItem = (id) => (id === 'film' ? new Promise((ok, no) => (refuse = () => no(failed('OFFLINE')))) : getItem.call(again.client, id));
  again.cast.accountChanged(again.client);
  await until(() => answer, 'die Frage nach den Folgen');
  await sleep(20);
  assert.equal(again.cast.state.tracks, null, 'wer jetzt schon waehlte, bekaeme die Folgen nicht mehr');
  const other = assert.rejects(again.cast.play({ itemId: 'film' }));
  await until(() => refuse, 'die Frage nach dem anderen Titel');
  answer();
  await sleep(20);
  refuse();
  await other;
  await until(() => again.cast.state.tracks && again.cast.state.hasNext, 'Spuren und Folgen');
  assert.deepEqual([again.cast.state.phase, again.cast.state.session.nowPlaying.id, again.cast.state.tracks.audioIndex, app.tv.plays().length], ['playing', 'e1', 2, 1]);
});

test('Neuer Start der App, und der eigene Server antwortet noch nicht: „Hier fortsetzen“ nimmt mit, was das Gerät nennt', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film', mediaSourceId: 'film-hd', audioIndex: 2 });
  app.cast.close();

  const again = create(t, { tv: app.tv, text: app.text });
  again.client.drops = Infinity;
  again.cast.accountChanged(again.client);
  await again.phase('playing');
  app.tv.now({ currentTime: 900, playerState: 'PAUSED' });
  const req = await again.do('here');
  assert.deepEqual([req.itemId, req.mediaSourceId, req.audioIndex, req.startTicks / SEC], ['film', 'film-hd', 2, 900]);
});

test('Neuer Start der App: endet der Titel, während die App einen anderen noch holt, zählt die Stelle, an der er war', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  app.cast.close();

  const again = create(t, { tv: app.tv, text: app.text });
  again.cast.accountChanged(again.client);
  await until(() => again.cast.state.tracks, 'die Spuren');
  app.tv.now({ currentTime: 900, playerState: 'PAUSED' });
  app.tv.rest = 0.25;
  let refuse = null;
  again.client.getItem = () => new Promise((ok, no) => (refuse = () => no(failed('OFFLINE'))));
  const other = assert.rejects(again.cast.play({ itemId: 'film' }));
  await until(() => refuse, 'die Frage nach dem anderen Titel');
  app.tv.end();
  refuse();
  await other;
  await until(() => again.client.stops.length, 'das Ende gemeldet');
  assert.deepEqual(again.client.stops, [['e1', 900, 'Chromecast', 'Kueche']]);
});

test('Neuer Start der App: kommt ein anderer Titel dort nicht an, bleiben die Untertitel des laufenden stehen', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  app.cast.close();

  const again = create(t, { tv: app.tv, text: app.text });
  const { getItem } = again.client;
  let answer = null;
  again.client.getItem = (id) => (id === 'e1' ? new Promise((ok) => (answer = () => ok(getItem.call(again.client, id)))) : getItem.call(again.client, id));
  again.cast.accountChanged(again.client);
  await until(() => answer && again.cast.state.phase === 'playing', 'wieder verbunden');
  app.tv.loses = 1;
  again.cast.play({ itemId: 'film' });
  await again.fails('server');
  await sleep(20);
  assert.deepEqual([app.tv.text, app.tv.plays().length], [3, 2]);
  answer();
  await until(() => again.cast.state.tracks?.busy === false, 'die Spuren');
  assert.deepEqual([again.cast.state.tracks.audioIndex, again.cast.state.tracks.subtitleIndex, app.tv.text], [2, 3, 3]);
});

test('Neuer Start der App, und der eigene Server antwortet noch nicht: am Fernseher ausgeschaltete Untertitel bleiben bei der nächsten Folge aus', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  app.cast.close();

  const again = create(t, { tv: app.tv, text: app.text });
  again.client.drops = Infinity;
  again.cast.accountChanged(again.client);
  await again.phase('playing');
  app.tv.show(-1);
  app.tv.finish();
  await until(() => again.cast.state.session.nowPlaying?.id === 'e2' && again.cast.state.phase === 'playing', 'Folge 2');
  again.client.drops = 0;
  await until(() => app.tv.plays().length === 2, 'neu gestartet');
  assert.deepEqual(app.tv.plays()[1].slice(2), ['e2-1', 1, -1]);
});

test('Neuer Start der App: nennt der Server den Titel davor nie, bekommen die Folgen danach trotzdem ihre Spuren', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  app.cast.close();

  const again = create(t, { tv: app.tv, text: app.text });
  const { getItem } = again.client;
  again.client.getItem = async (id) => {
    if (id === 'e1') throw failed('OFFLINE');
    return getItem.call(again.client, id);
  };
  again.cast.t.again = function* () {
    for (;;) yield 10; // zu dem, was laeuft, fragt die App ohne Ende (sideWaits)
  };
  again.cast.accountChanged(again.client);
  await again.phase('playing');
  app.tv.finish();
  await until(() => again.cast.state.session.nowPlaying?.id === 'e2' && again.cast.state.tracks && again.cast.state.hasNext, 'Folge 2 mit Spuren und Folgen');
});

test('Neuer Start der App, und die Adresse antwortet nicht: unter der anderen kommen die Spuren nach', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  app.cast.close();

  const again = create(t, { tv: app.tv, text: app.text });
  again.client.drops = Infinity;
  again.cast.accountChanged(again.client);
  await again.phase('playing');
  again.client = newClient(app.tv, { baseUrl: 'https://jf.example' });
  again.cast.accountChanged(again.client);
  await until(() => again.cast.state.tracks && again.cast.state.hasNext, 'Spuren und Folgen');
  assert.deepEqual([again.cast.state.tracks.audioIndex, again.cast.state.tracks.subtitleIndex, app.tv.plays().length], [2, 3, 1]);
});

test('Neuer Start der App, und der eigene Server antwortet noch nicht: die Übertragung bleibt die eigene, auch über einen Folgenwechsel', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  app.cast.close();

  const again = create(t, { tv: app.tv, text: app.text });
  again.client.drops = Infinity;
  const { getEpisodes } = again.client;
  let answer = null;
  again.client.getEpisodes = () => new Promise((ok) => (answer = () => ok(getEpisodes())));
  again.cast.accountChanged(again.client);
  await again.phase('playing');
  again.tv.finish(20);
  await again.phase('loading');
  assert.deepEqual([again.cast.state.mine, again.cast.state.session.nowPlaying], [true, null], 'von der naechsten Folge ist nur die Kennung bekannt');
  await until(() => again.cast.state.phase === 'playing' && again.cast.state.session.nowPlaying?.id === 'e2', 'Folge 2');
  assert.deepEqual([again.cast.state.mine, again.cast.state.session.nowPlaying.name, again.cast.state.tracks], [true, 'Folge 2', null]);
  again.client.drops = 0;
  await until(() => answer, 'die Frage nach den Folgen');
  await sleep(20);
  assert.equal(again.cast.state.tracks, null, 'was man jetzt schon waehlte, gaelte gleich nicht mehr');
  again.client.getEpisodes = getEpisodes;
  answer();
  await until(() => again.cast.state.tracks && again.cast.state.hasNext && again.cast.state.phase === 'playing' && app.tv.plays().length === 2, 'die Spuren und die Folgen kommen nach');
  assert.deepEqual([again.cast.state.mine, again.cast.state.session.nowPlaying.id], [true, 'e2']);
  assert.deepEqual(app.tv.plays()[1].slice(2), ['e2-1', 1, 3], 'mit den Spuren, die das Geraet zur Folge davor genannt hat');
  again.do('next');
  await until(() => again.cast.state.phase === 'playing' && again.cast.state.session.nowPlaying?.id === 'e3', 'Folge 3');
  assert.deepEqual([again.cast.state.hasNext, app.tv.plays()[2].slice(2)], [false, ['e3-1', 2, 3]]);
});

test('Wiederanschluss nur zur selben Sitzung, zum selben Konto und Server und höchstens zwölf Stunden', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.cast.close();
  const { text } = app;
  const tries = async (o, change) => {
    const later = create(t, { tv: app.tv, text: change ? JSON.stringify(change(JSON.parse(text))) : text, ...o });
    const { opened } = app.tv;
    later.cast.accountChanged(later.client);
    await sleep(60);
    return [later.cast.state.phase, app.tv.opened - opened, !JSON.parse(later.text).last.nutzer, later.states.some((s) => s.phase !== 'off' || s.error)];
  };
  assert.deepEqual(await tries({ client: newClient(app.tv, { userId: 'andere' }) }), ['off', 0, false, false]);
  assert.deepEqual(await tries({ profile: { serverId: 'S2' } }), ['off', 0, false, false]);
  assert.deepEqual(await tries({}, (m) => ((m.last.nutzer.at -= 13 * 3600e3), m)), ['off', 0, false, false]);
  app.tv.off = true;
  assert.deepEqual(await tries({}), ['off', 1, false, false], 'nicht zu Hause: still, und gemerkt bleibt sie');
  app.tv.off = false;
  app.tv.load('part2', 0, { token: 'fremd' });
  assert.deepEqual(await tries({}), ['off', 1, true, false], 'dieselbe Sitzung, aber dort hat jemand anderes etwas gestartet');
  app.tv.start();
  assert.deepEqual(await tries({}), ['off', 1, true, false], 'eine andere Sitzung');
  assert.deepEqual(await tries({ text: '{kaputt' }).catch((e) => e.name), 'SyntaxError', 'unlesbare Ablage: kein Fehler, nichts gemerkt');
});

test('Profilwechsel trennt nur; zurück im Profil schließt sich die App wieder an', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  const mine = app.client;
  app.client = newClient(app.tv, { userId: 'zweites', token: 'geheim2' });
  app.cast.accountChanged(app.client);
  assert.equal(app.cast.state.phase, 'off');
  await sleep(20);
  assert.deepEqual([app.tv.commands(), app.tv.channels.size], [['PlayNow'], 0]);
  app.client = mine;
  app.cast.accountChanged(mine);
  await app.phase('playing');
  // Dasselbe Konto unter einer anderen Adresse: nichts aendert sich
  app.client = newClient(app.tv, { baseUrl: 'https://jf.example' });
  app.cast.accountChanged(app.client);
  app.do('pause', { value: true });
  assert.deepEqual([app.cast.state.phase, app.tv.got.at(-1).serverAddress], ['paused', HOME], 'der Empfaenger bleibt an seiner Adresse');
});

test('Abmelden: die eigene Übertragung endet vorher, auch mitten im Laden; die eines anderen Profils nicht', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  await app.cast.accountLeaving(newClient(app.tv, { userId: 'zweites', token: 'anderes' }));
  assert.equal(app.cast.state.phase, 'playing');
  await app.cast.accountLeaving(app.client);
  assert.deepEqual([app.cast.state.phase, app.tv.commands(), JSON.parse(app.text).last], ['off', ['PlayNow', 'Stop'], {}]);

  await app.connect();
  let open;
  app.client.gate = new Promise((r) => (open = r));
  app.cast.play({ itemId: 'other' });
  await app.phase('loading');
  await app.cast.accountLeaving(app.client);
  app.cast.accountChanged((app.client = null));
  open();
  await sleep(30);
  assert.deepEqual([app.cast.state.phase, app.tv.plays().length], ['off', 1], 'nach dem Abmelden startet nichts mehr');
});

test('Abmelden: auch die Übertragung endet, von der man sich getrennt hat, bevor man ein anderes Gerät wählte', async (t) => {
  for (const isBusy of [false, true]) {
    const app = create(t);
    await app.connect();
    await app.play({ itemId: 'film' });
    app.do('disconnect');
    await app.connect('tv2');
    if (isBusy) await app.play({ itemId: 'other' });
    await app.cast.accountLeaving(app.client);
    // Gemerkt ist je Konto nur die letzte: spielt es auf dem neuen Geraet, endet sie dort
    assert.deepEqual([app.cast.state.phase, app.tv.commands(), app.tv2.commands(), JSON.parse(app.text).last], ['off', isBusy ? ['PlayNow'] : ['PlayNow', 'Stop'], isBusy ? ['PlayNow', 'Stop'] : [], {}]);
  }
});

test('Abmelden, während noch eine Frage offen ist und ein zweiter Titel wartet: nichts startet mehr', async (t) => {
  const app = create(t);
  foreign(app);
  app.do('connect', { id: 'tv' });
  await app.phase('playing');
  await app.cast.play({ itemId: 'film' });
  await app.asks('replace');
  await app.cast.play({ itemId: 'other' });
  app.tv.end();
  await app.cast.accountLeaving(app.client);
  await sleep(40);
  assert.deepEqual([app.cast.state.phase, app.cast.state.ask, app.tv.got, app.tv.channels.size], ['off', null, [], 0]);
});

test('Beenden, und die Verbindung reisst dabei ab: trotzdem Schluss, und ein neuer Start geht', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.do('stop');
  app.tv.cut();
  await sleep(TIMINGS.stop + 20);
  assert.deepEqual([app.cast.state.phase, app.cast.state.error], ['off', null]);
  app.do('connect', { id: 'tv' });
  await until(() => app.cast.state.device && app.cast.state.phase !== 'connecting', 'wieder verbunden');
});

test('Die App endet, während „Beenden“ noch läuft: sie wartet darauf', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.do('stop');
  const ending = app.cast.close();
  assert.ok(ending instanceof Promise);
  await ending;
  assert.equal(app.tv.app, null);
  assert.equal(app.cast.close(), null);
});

// ---------- Zwei Absender, ein Empfaenger ----------

test('Startet jemand anderes denselben Titel oder eine Folge aus der eigenen Warteschlange, ist es trotzdem seine Übertragung', async (t) => {
  for (const [mine, theirs, isEnded] of [['e1', 'e3', false], ['e1', 'e3', true], ['film', 'film', false]]) {
    const app = create(t);
    await app.connect();
    await app.play({ itemId: mine, audioIndex: 2 });
    if (isEnded) {
      app.tv.queue = [];
      app.tv.end();
      await app.phase('ready');
    }
    app.tv.load(theirs, 60 * SEC, { token: 'fremd' });
    assert.deepEqual([app.cast.state.mine, app.cast.state.phase, app.cast.state.tracks], [false, 'playing', null], `${mine} -> ${theirs}`);
    app.do('pause', { value: true });
    await until(() => app.tv.media.playerState === 'PAUSED', 'angehalten');
    app.do('stop');
    await sleep(20);
    assert.deepEqual([app.tv.commands(), !!app.tv.app], [['PlayNow'], true], 'nichts geht mit dem eigenen Konto hinaus');

    const again = create(t, { tv: app.tv, text: app.text });
    await again.do('connect', { id: 'tv' });
    await again.phase('paused');
    assert.equal(again.cast.state.mine, false, 'auch nach einem neuen Start der App');
  }
});

test('Startet jemand anderes etwas, während der eigene Titel noch lädt, steht sofort seiner da, und seine Untertitel bleiben', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.loadMs = 1e6;
  await app.cast.play({ itemId: 'film', subtitleIndex: -1 });
  await until(() => app.tv.plays().length, 'geschickt');
  clearTimeout(app.tv.loading);
  app.tv.load('part2', 0, { sub: 4, token: 'fremd' });
  assert.deepEqual([app.cast.state.mine, app.cast.state.phase, app.cast.state.session.nowPlaying.name], [false, 'playing', 'Paper Moons 2']);
  await sleep(TIMINGS.silence + TIMINGS.load + 40);
  assert.deepEqual([app.cast.state.mine, app.cast.state.error, app.tv.text, app.tv.plays().length], [false, null, 4, 1]);
});

test('Stehen Antwort und nächste Meldung in einem Datenblock, gilt die neuere', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  const [channel] = app.tv.channels;
  const { request } = channel;
  channel.request = async (...args) => {
    channel.request = () => new Promise(() => {}); // keine zweite Abfrage, die es richtigstellte
    const answer = await request(...args);
    app.tv.now({ playerState: 'PAUSED' });
    return answer;
  };
  await until(() => app.tv.media.playerState === 'PAUSED', 'beides ist da');
  await sleep(10);
  assert.equal(app.cast.state.phase, 'paused');
});

// ---------- Der naechste Titel ist noch unterwegs ----------

test('„Beenden“, während der nächste Titel erst geholt wird: der laufende hält an, und sein Ende kommt beim Server an', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.rest = 0.25;
  await app.play({ itemId: 'film' });
  app.tv.now({ currentTime: 700, playerState: 'PAUSED' });
  app.client.gate = new Promise(() => {});
  app.cast.play({ itemId: 'other' });
  await app.phase('loading');
  app.do('stop');
  await until(() => !app.tv.app, 'der Empfaenger ist aus');
  await until(() => app.client.stops.length, 'gemeldet');
  assert.deepEqual([app.tv.commands(), app.client.stops], [['PlayNow', 'Stop'], [['film', 700, 'Chromecast', 'Kueche']]]);

  // War er da schon zu Ende und gemeldet, meldet ihn die App nicht noch einmal
  app.client.gate = null;
  app.client.stops = [];
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv.finish();
  await app.phase('ready');
  app.client.gate = new Promise(() => {});
  app.cast.play({ itemId: 'other' });
  await app.phase('loading');
  app.do('stop');
  await until(() => !app.tv.app, 'der Empfaenger ist aus');
  await sleep(10);
  assert.deepEqual(app.client.stops, [['film', 5400, 'Chromecast', 'Kueche']]);
});

test('Beim Laden steht nie noch der Titel davor da: keiner, bis der Server ihn nennt, oder gleich die nächste Folge', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  let open;
  app.client.gate = new Promise((r) => (open = r));
  app.do('next');
  await app.phase('loading');
  assert.equal(app.cast.state.session.nowPlaying.id, 'e2');
  open();
  await app.phase('playing');
  app.client.gate = new Promise((r) => (open = r));
  app.cast.play({ itemId: 'film' });
  assert.deepEqual([app.cast.state.phase, app.cast.state.session.nowPlaying], ['loading', null]);
  open();
  await until(() => app.cast.state.session.nowPlaying?.name === 'Iron Meridian', 'genannt');
  await app.phase('playing');
});

test('Der eigene Server antwortet nicht: das sagt der Fehler, nennt den Titel, soweit bekannt, und „Erneut versuchen“ geht danach', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  app.client.gone = true;
  app.do('next');
  assert.equal((await app.fails('load')).title, Rules.titleOf(items.e2));
  assert.deepEqual([app.cast.state.phase, app.cast.state.session.nowPlaying.id, app.tv.plays().length], ['playing', 'e1', 1], 'dort laeuft es weiter');
  app.client.gone = false;
  app.do('retry');
  await until(() => app.cast.state.session.nowPlaying?.id === 'e2' && app.cast.state.phase === 'playing', 'Folge 2');
  assert.equal(app.cast.state.error, null);

  // Laeuft dort etwas Fremdes, fragt sie nicht erst nach einem Titel, den sie nicht kennt
  const second = create(t);
  foreign(second);
  second.do('connect', { id: 'tv' });
  await second.phase('playing');
  second.client.gone = true;
  await second.cast.play({ itemId: 'film' });
  await second.fails('load');
  assert.deepEqual([second.states.some((s) => s.ask), second.cast.state.mine, second.tv.got.length], [false, false, 0]);
  second.client.gone = false;
  second.do('retry');
  const ask = await second.asks('replace');
  assert.equal(ask.next, 'Iron Meridian');
  second.do('answer', { seq: ask.seq, yes: true });
  await until(() => second.cast.state.mine && second.cast.state.phase === 'playing', 'ersetzt');
  assert.equal(second.tv.plays()[0][1], 600);
});

// ---------- Der Empfaenger ist inzwischen weg ----------

/** Wartet der Empfaenger zu lange ohne Titel, beendet er sich selbst. */
const receiverEnds = (tv) => {
  tv.app = tv.media = null;
  tv.say(NS.receiver, tv.receiver());
};

test('„Abspielen“, und der Empfänger hat sich inzwischen beendet: er startet neu und spielt', async (t) => {
  // Waehrend der Titel geholt wird
  const app = create(t);
  await app.connect();
  let open;
  app.client.gate = new Promise((r) => (open = r));
  app.cast.play({ itemId: 'film' });
  await sleep(2);
  receiverEnds(app.tv);
  assert.equal(app.cast.state.phase, 'connecting');
  open();
  await app.phase('playing');
  assert.deepEqual([app.tv.plays().map((p) => p.slice(0, 2)), app.cast.state.error, app.discovery.runs], [[['film', 600]], null, 0]);

  // Waehrend die Verbindung weg ist: ohne Titel dort beginnt sie gleich von vorn, mit einem beim Wiederverbinden
  for (const isPlaying of [false, true]) {
    const later = create(t);
    await later.connect();
    if (isPlaying) await later.play({ itemId: 'other' });
    later.tv.off = true;
    later.tv.cut();
    await later.phase('lost');
    later.tv.app = later.tv.media = null;
    later.tv.off = false;
    assert.equal(await later.cast.play({ itemId: 'film' }), true);
    await until(() => later.cast.state.phase === 'playing' && later.cast.state.session.nowPlaying?.id === 'film', 'der Film');
    assert.equal(later.cast.state.error, null);
  }
});

test('„Abspielen“ nach dem Aufwachen, die Verbindung ist tot und der Empfänger weg: der Titel läuft trotzdem', async (t) => {
  const app = create(t);
  await app.connect();
  const [channel] = app.tv.channels;
  channel.send = () => {};
  channel.request = () => new Promise(() => {});
  app.tv.app = null;
  await app.cast.play({ itemId: 'film' });
  await until(() => app.log.at(-1).endsWith('PlayNow'), 'ins Leere geschickt');
  channel.close();
  await app.phase('playing');
  assert.deepEqual([app.tv.plays().length, app.cast.state.error], [1, null]);
});

test('Bleibt der Fernseher aus, sagt es die App bald und nicht erst nach Minuten', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  const since = Date.now();
  await app.cast.play({ itemId: 'film' });
  assert.equal(app.cast.state.phase, 'connecting');
  assert.equal((await app.fails('unreachable')).missed, true);
  assert.ok(Date.now() - since < TIMINGS.giveUp / 2);
  assert.equal(app.cast.state.phase, 'off');
});

test('„Abspielen“ bei fehlender Verbindung: ein kurzer Aussetzer stört nicht, und eine andere App dort bleibt', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  await app.cast.play({ itemId: 'film' });
  await sleep(15);
  app.tv.off = false;
  await app.phase('playing');
  assert.deepEqual([app.tv.plays().length, app.tv.asked.filter((a) => a === 'LAUNCH').length], [1, 1]);

  const other = create(t);
  await other.connect();
  other.tv.off = true;
  other.tv.cut();
  await other.phase('lost');
  other.tv.start('CA5E8412', 'Netflix');
  await other.cast.play({ itemId: 'film' });
  other.tv.off = false;
  assert.equal((await other.fails('taken')).missed, true, 'der Titel ist nicht vergessen');
  assert.deepEqual([other.cast.state.phase, other.tv.app.displayName, other.tv.asked.filter((a) => a === 'LAUNCH').length], ['off', 'Netflix', 1]);
});

test('Reißt die Verbindung ab, während der Titel lädt, und man wählt ihn noch einmal: die Antwort kommt bald, und er startet nicht doppelt', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.loadMs = 15;
  await app.cast.play({ itemId: 'film' });
  await until(() => app.tv.plays().length, 'geschickt');
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  await app.cast.play({ itemId: 'other' });
  await app.cast.play({ itemId: 'film' });
  await app.cast.play({ itemId: 'film' });
  await sleep(20);
  app.tv.off = false;
  await app.phase('playing');
  await sleep(40);
  assert.deepEqual([app.cast.state.session.nowPlaying.id, app.tv.plays().length, app.cast.state.error], ['film', 1, null], 'er lud dort laengst; und der letzte Wunsch gilt');

  const gone = create(t);
  await gone.connect();
  gone.tv.loadMs = 1e6;
  await gone.cast.play({ itemId: 'film' });
  await until(() => gone.tv.plays().length, 'geschickt');
  gone.tv.off = true;
  gone.tv.cut();
  await gone.phase('lost');
  const since = Date.now();
  await gone.cast.play({ itemId: 'film' });
  assert.equal((await gone.fails('unreachable')).missed, true);
  assert.ok(Date.now() - since < TIMINGS.giveUp / 2);
});

test('„Abbrechen“, während ein Titel auf die Verbindung wartet: von selbst kommt sie nicht wieder', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv.finish();
  await app.phase('ready');
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  await app.cast.play({ itemId: 'other' });
  app.do('cancel');
  assert.equal(app.cast.state.phase, 'off');
  app.tv.off = false;
  app.cast.wake();
  await sleep(60);
  assert.deepEqual([app.cast.state.phase, app.tv.channels.size, app.tv.plays().length], ['off', 0, 1]);
});

test('Endet der Empfänger, während eine Frage offen ist, startet nichts ohne Antwort; „Erneut versuchen“ kennt den Titel', async (t) => {
  const app = create(t);
  foreign(app);
  app.do('connect', { id: 'tv' });
  await app.phase('playing');
  await app.cast.play({ itemId: 'film' });
  await app.asks('replace');
  receiverEnds(app.tv);
  assert.equal((await app.fails('lost')).missed, true);
  await sleep(40);
  assert.deepEqual([app.cast.state.phase, app.cast.state.ask, app.tv.app, app.tv.got.length], ['off', null, null, 0]);
  app.do('retry');
  await app.phase('playing');
  assert.equal(app.tv.plays().length, 1);

  // Ebenso bei der Frage nach der Verschluesselung; startet dort jemand anderes etwas, ist sie hinfaellig
  for (const [change, phase] of [[receiverEnds, 'off'], [(tv) => tv.load('e3', 0, { token: 'fremd' }), 'playing']]) {
    const tv = new Tv();
    tv.reaches = (url) => url === HOME;
    const next = create(t, { tv, client: newClient(tv, { baseUrl: 'https://jf.example' }), profile: { url: 'https://jf.example' }, at: { [HOME]: 'S1', 'https://jf.example': 'S1' } });
    await next.connect();
    await next.cast.play({ itemId: 'film' });
    await next.asks('plain');
    change(tv);
    await next.phase(phase);
    await sleep(40);
    assert.deepEqual([next.cast.state.ask, tv.plays().length, tv.asked.filter((a) => a === 'LAUNCH').length], [null, 1, 1], phase);
  }
});

test('Startet dort gleich nach dem Ende eine andere App, bleibt der Titel wählbar', async (t) => {
  for (const how of ['laedt', 'gescheitert']) {
    const app = create(t);
    await app.connect();
    if (how === 'laedt') app.tv.loadMs = 1e6;
    else app.tv.reaches = () => false;
    await app.cast.play({ itemId: 'film' });
    if (how === 'laedt') {
      await until(() => app.tv.plays().length && app.cast.link.asked, 'geschickt');
      app.tv.load('film', 0, { token: 'geheim' });
      await app.phase('playing');
      app.cast.play({ itemId: 'other' });
      await until(() => app.tv.plays().length === 2, 'der zweite');
      app.cast.link.asked = null; // der Empfaenger hat dazu schon etwas gesagt: noch einmal startet die App ihn nicht
      receiverEnds(app.tv);
      await app.fails('lost');
    } else await app.fails('server');
    const { title } = app.cast.state.error;
    app.tv.start('CA5E8412', 'Netflix');
    app.tv.say(NS.receiver, app.tv.receiver());
    const { missed } = await app.fails('taken');
    assert.deepEqual([missed, app.cast.state.phase], [false, 'off'], how);
    const here = await app.do('here', { failed: true });
    assert.equal(items[here?.itemId]?.Name, title, how);
    clearTimeout(app.tv.loading);
  }
});

test('Lud der Titel dort schon, startet er nach einem Abriss nicht noch einmal, wenn dort inzwischen Schluss ist', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.loadMs = 1e6;
  await app.cast.play({ itemId: 'film' });
  await until(() => app.tv.plays().length, 'geschickt');
  clearTimeout(app.tv.loading);
  const media = { contentId: 'http://server/x?ApiKey=geheim', duration: 5400, customData: { itemId: 'film' }, tracks: [] };
  app.tv.media = { mediaSessionId: 99, playerState: 'IDLE', currentTime: 0, extendedStatus: { playerState: 'LOADING', mediaSessionId: 99, media } };
  app.tv.now();
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  app.tv.media = null; // jemand beendet ihn mit der Fernbedienung
  app.tv.off = false;
  assert.equal((await app.fails('lost')).title, 'Iron Meridian');
  assert.deepEqual([app.cast.state.phase, app.tv.plays().length], ['ready', 1]);
});

test('Endet der Empfänger an einem Titel, den er schon hat, startet ihn die App nicht noch einmal; antwortet er nie, einmal', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv.loadMs = 1e6;
  await app.cast.play({ itemId: 'film' });
  await until(() => app.tv.plays().length, 'geschickt');
  clearTimeout(app.tv.loading);
  app.tv.token = 'geheim';
  const media = { contentId: 'http://server/x?ApiKey=geheim', duration: 5400, customData: { itemId: 'film' }, tracks: [] };
  app.tv.media = { mediaSessionId: 99, playerState: 'IDLE', currentTime: 0, extendedStatus: { playerState: 'LOADING', mediaSessionId: 99, media } };
  app.tv.now();
  receiverEnds(app.tv);
  await app.fails('lost');
  assert.deepEqual([app.cast.state.phase, app.tv.plays().length, app.client.stops], ['off', 1, []]);

  await app.connect();
  await app.cast.play({ itemId: 'film' });
  await until(() => app.tv.plays().length === 2, 'geschickt');
  receiverEnds(app.tv);
  await until(() => app.tv.plays().length === 3, 'noch einmal');
  receiverEnds(app.tv);
  await until(() => app.cast.state.error?.seq > 1, 'dann nicht mehr');
  assert.deepEqual([app.cast.state.error.code, app.cast.state.phase, app.tv.plays().length], ['lost', 'off', 3]);
  clearTimeout(app.tv.loading);
});

test('Der Fehler überdauert die Verbindung: „Erneut versuchen“ verbindet neu, „Hier abspielen“ kennt den Titel', async (t) => {
  const app = create(t);
  await app.connect();
  for (const how of ['retry', 'here']) {
    app.tv.reaches = () => false;
    await app.cast.play({ itemId: 'film', audioIndex: 2 });
    const { seq } = await app.fails('server');
    receiverEnds(app.tv);
    assert.deepEqual([app.cast.state.phase, app.cast.state.error?.seq], ['off', seq]);
    app.tv.reaches = () => true;
    if (how === 'here') {
      const req = await app.do('here', { failed: true });
      assert.deepEqual([req.itemId, req.startTicks / SEC, req.here, req.exact, app.cast.state.error], ['film', 600, true, true, null]);
      assert.equal(await app.do('here', { failed: true }), null);
    } else {
      app.do('retry');
      await app.phase('playing');
      assert.deepEqual([app.tv.plays().at(-1).slice(0, 4), app.cast.state.error], [['film', 600, 'film-4k', 2], null]);
    }
  }
  // Ein anderes Konto hat damit nichts zu tun
  await app.connect();
  app.tv.reaches = () => false;
  await app.cast.play({ itemId: 'film' });
  await app.fails('server');
  app.client = newClient(app.tv, { userId: 'zweites', token: 'geheim2' });
  app.cast.accountChanged(app.client);
  assert.deepEqual([app.cast.state.error, await app.do('here', { failed: true })], [null, null]);
});

test('Reißt die Verbindung ab, während der Empfänger neu beginnt, geht es danach weiter', async (t) => {
  for (const how of ['cut', 'timeout', 'before']) {
    const app = create(t);
    await app.connect();
    app.tv.loadMs = 1e6;
    await app.cast.play({ itemId: 'film' });
    await until(() => app.tv.plays().length, 'geschickt');
    app.tv.loadMs = 5;
    const [channel] = app.tv.channels;
    const { request } = channel;
    if (how !== 'before') {
      channel.request = async (ns, payload, ...rest) => {
        if (payload.type !== 'STOP') return request(ns, payload, ...rest);
        if (how === 'cut') app.tv.cut();
        throw failed(how === 'cut' ? 'CLOSED' : 'TIMEOUT');
      };
    }
    await app.cast.play({ itemId: 'other' });
    if (how === 'before') app.tv.cut();
    await until(() => app.cast.state.phase === 'playing' && app.cast.state.session.nowPlaying?.name === 'Paper Moons', `der zweite Titel (${how})`);
    assert.deepEqual([app.cast.state.error, app.states.some((s) => s.phase === 'off')], [null, false], how);
  }
});

// ---------- Trennen, Wechseln, Abmelden ----------

test('Die App schließt, solange der Titel lädt: beim nächsten Start gehört er ihr trotzdem', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'other' });
  await app.cast.play({ itemId: 'film' });
  await until(() => app.tv.plays().length === 2, 'geschickt');
  app.cast.close();
  await until(() => app.tv.media?.media?.customData.itemId === 'film', 'er laeuft dort an');
  const again = create(t, { tv: app.tv, text: app.text });
  again.cast.accountChanged(again.client);
  await again.phase('playing');
  await until(() => again.cast.state.tracks, 'mit Spuren');
  assert.deepEqual([again.cast.state.mine, again.cast.state.session.nowPlaying.id], [true, 'film']);
});

test('Trennen, solange die Verbindung weg ist: von selbst kommt sie nicht wieder, von Hand ist der Film noch der eigene', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  app.do('disconnect');
  assert.equal(app.cast.state.phase, 'off');
  app.tv.off = false;
  app.cast.wake();
  await sleep(30);
  assert.deepEqual([app.cast.state.phase, app.tv.channels.size, !!app.tv.app], ['off', 0, true]);
  app.do('connect', { id: 'tv' });
  await app.phase('playing');
  assert.equal(app.cast.state.mine, true);
  app.do('stop');
  await until(() => !app.tv.app, 'beendet');
  assert.deepEqual(app.tv.commands(), ['PlayNow', 'Stop']);
});

test('Profil entfernen, nachdem man es gewechselt hat: seine Übertragung endet trotzdem, ohne dass etwas zu sehen ist', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  const first = app.client;
  app.client = newClient(app.tv, { userId: 'zweites', token: 'geheim2' });
  app.cast.accountChanged(app.client);
  await sleep(5);
  app.states.length = 0;
  await app.cast.accountLeaving(first);
  assert.deepEqual([app.tv.commands(), app.tv.app, app.tv.channels.size, app.states.some((s) => s.phase !== 'off')], [['PlayNow', 'Stop'], null, 0, false]);

  // Ist das Geraet aus oder laeuft dort laengst etwas anderes, wartet niemand lange und nichts geschieht
  for (const change of [(tv) => (tv.off = true), (tv) => (tv.start(), tv.load('film', 0, { token: 'fremd' })), (tv) => tv.load('film', 0, { token: 'fremd' })]) {
    const next = create(t);
    await next.connect();
    await next.play({ itemId: 'film' });
    const { client } = next;
    next.client = null;
    next.cast.accountChanged(null);
    await sleep(5);
    change(next.tv);
    const since = Date.now();
    await next.cast.accountLeaving(client);
    assert.ok(Date.now() - since < TIMINGS.answer + TIMINGS.stop + TIMINGS.report + 40);
    assert.deepEqual([next.tv.commands(), !!next.tv.app, next.tv.channels.size], [['PlayNow'], true, 0]);
  }
});

test('Jedes Konto merkt sich seine eigene Übertragung, und ein anderes Gerät löscht sie nicht', async (t) => {
  // Das zweite Profil uebertraegt selbst auf einen anderen Fernseher; dann wird das erste entfernt
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  const first = app.client;
  const second = newClient(app.tv2, { userId: 'zweites', token: 'geheim2' });
  const change = async (to) => {
    app.client = to;
    app.cast.accountChanged(to);
    await sleep(5);
  };
  await change(second);
  await app.connect('tv2');
  await app.play({ itemId: 'other' });
  await app.cast.accountLeaving(first);
  assert.deepEqual([app.tv.commands(), app.tv.app, app.tv2.commands(), app.cast.state.phase], [['PlayNow', 'Stop'], null, ['PlayNow'], 'playing']);

  // Es sieht die des ersten nur als fremde und trennt sich: das erste findet seine wieder
  const next = create(t);
  await next.connect();
  await next.play({ itemId: 'film' });
  const mine = next.client;
  next.client = second;
  next.cast.accountChanged(second);
  await next.do('connect', { id: 'tv' });
  await next.phase('playing');
  assert.equal(next.cast.state.mine, false);
  next.do('disconnect');
  next.client = mine;
  next.cast.accountChanged(mine);
  await next.phase('playing');
  assert.equal(next.cast.state.mine, true);

  // Ein anderer Fernseher dazwischen, auf dem nichts lief
  next.tv.off = true;
  next.tv.cut();
  await next.fails('lost');
  await next.connect('tv2');
  next.tv.off = false;
  next.do('connect', { id: 'tv' });
  await until(() => next.cast.state.device?.id === 'tv' && next.cast.state.phase === 'playing', 'wieder am ersten');
  next.cast.close();
  const later = create(t, { tv: next.tv, text: next.text });
  later.cast.accountChanged(later.client);
  await later.phase('playing');
  assert.equal(later.cast.state.mine, true, 'auch nach einem neuen Start der App');
});

test('Beim Wechsel des Geräts steht das bisherige weiter da, bis das neue bereit ist', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv2.unproven = true;
  app.do('connect', { id: 'tv2' });
  const ask = await app.asks('trust');
  const s = app.cast.state;
  assert.deepEqual([s.phase, s.device.name, s.session.deviceName, s.session.nowPlaying.name, s.session.isPaused, s.mine, s.volume.level], ['connecting', 'Schlafzimmer', 'Küche', 'Iron Meridian', false, true, 0.5]);
  assert.ok(Rules.isOwnCast({ deviceId: Rules.serverDeviceId('Kueche') }, s), '"Läuft gerade" zaehlt sie nicht doppelt');
  app.do('answer', { seq: ask.seq, yes: true });
  await until(() => app.cast.state.session.deviceName === 'Schlafzimmer' && app.cast.state.phase === 'playing', 'gewechselt');
});

test('Endet oder scheitert der Titel auf dem bisherigen Gerät, während das neue verbindet, spielt er trotzdem dort', async (t) => {
  for (const how of ['Empfaenger endet im Titel', 'Empfaenger endet beim Laden', 'erreicht den Server nicht']) {
    const app = create(t);
    await app.connect();
    if (how.endsWith('Laden')) app.tv.loadMs = 1e6;
    if (how.endsWith('nicht')) app.tv.reaches = () => false;
    await app.cast.play({ itemId: 'film', audioIndex: 2 });
    if (how.endsWith('Titel')) await app.phase('playing');
    else await until(() => app.tv.plays().length, 'geschickt');
    let allow;
    app.tv2.consent = new Promise((r) => (allow = r));
    app.do('connect', { id: 'tv2' });
    await until(() => app.cast.state.waiting, 'wartet auf den Fernseher');
    if (how.endsWith('nicht')) await until(() => app.log.some((l) => l.endsWith('Fehler server')), 'dort gescheitert');
    else receiverEnds(app.tv);
    await until(() => !app.states.at(-1).session?.nowPlaying, `das Ende dort zeigt sich gleich (${how})`);
    assert.deepEqual([app.cast.state.phase, app.cast.state.device.id, app.cast.state.error], ['connecting', 'tv2', null], how);
    allow();
    await app.phase('playing');
    assert.deepEqual([app.tv2.plays().map(([ids, , ...tracks]) => [ids, ...tracks]), app.tv.plays().length, app.tv.asked.filter((a) => a === 'LAUNCH').length], [[['film', 'film-4k', 2, -1]], 1, 1], how);
    clearTimeout(app.tv.loading);
  }

  // Auf dem neuen laeuft schon etwas: es bleibt bei der einen Frage
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv2.start();
  app.tv2.load('e3');
  app.do('connect', { id: 'tv2' });
  const { seq } = await app.asks('replace');
  receiverEnds(app.tv);
  app.do('answer', { seq, yes: true });
  await until(() => app.cast.state.mine && app.cast.state.phase === 'playing', 'ersetzt');
  assert.deepEqual([app.tv2.plays().map((p) => p[0]), app.states.some((s) => s.ask && s.ask.seq !== seq)], [['film'], false]);
});

test('Scheitert der Titel dort und man bricht den Wechsel ab, steht der Grund da; bis dahin nicht', async (t) => {
  for (const how of ['abgebrochen', 'ohne Ausweis: nein', 'ersetzen: nein', 'erst noch ein drittes Geraet']) {
    const app = create(t);
    await app.connect();
    app.tv.reaches = () => false;
    await app.cast.play({ itemId: 'film', audioIndex: 2 });
    await until(() => app.tv.plays().length, 'geschickt');
    if (how.startsWith('ohne')) app.tv2.unproven = true;
    else if (how.startsWith('ersetzen')) (app.tv2.start(), app.tv2.load('e3'));
    else app.tv2.consent = new Promise(() => {});
    app.do('connect', { id: 'tv2' });
    await until(() => app.log.some((l) => l.endsWith('Fehler server')), 'dort gescheitert');
    if (how.startsWith('erst')) {
      app.do('connect', { id: 'weg' });
      const { missed, title } = await app.fails('unreachable');
      assert.deepEqual([missed, title], [true, 'Iron Meridian'], 'das dritte gibt es nicht');
      continue;
    }
    const ask = how.endsWith('nein') && (await until(() => app.cast.state.ask, 'Frage'));
    assert.equal(app.cast.state.error, null, how);
    if (ask) app.do('answer', { seq: ask.seq, yes: false });
    else app.do('cancel');
    const { device, title, missed } = await app.fails('server');
    assert.deepEqual([device, title, missed, app.cast.state.phase, app.cast.state.device.id], ['Küche', 'Iron Meridian', true, 'ready', 'tv'], how);
    app.tv.reaches = () => true;
    app.do('retry');
    await app.phase('playing');
    assert.deepEqual(app.tv.plays().at(-1).slice(2), ['film-4k', 2, -1]);
    // Der Grund von vorhin ist damit erledigt
    app.tv2.consent = new Promise(() => {});
    app.do('connect', { id: 'tv2' });
    await sleep(5);
    app.do('cancel');
    await sleep(5);
    assert.deepEqual([app.cast.state.phase, app.cast.state.error], ['playing', null], how);
  }

  // Lief er dort schon, reicht ein kurzer Hinweis
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.tv2.consent = new Promise(() => {});
  app.do('connect', { id: 'tv2' });
  await until(() => app.cast.state.waiting, 'wartet auf den Fernseher');
  app.tv.start('CA5E8412', 'Netflix');
  app.tv.say(NS.receiver, app.tv.receiver());
  await until(() => app.cast.link.wanted, 'geht auf dem neuen weiter');
  app.do('cancel');
  const { device, missed } = await app.fails('taken');
  assert.deepEqual([device, missed, app.cast.state.phase], ['Küche', false, 'off']);
});

test('Beim Wechsel fragt die App nur zum neuen Gerät, und jede Frage nur einmal', async (t) => {
  // Zum alten Geraet kaeme die Frage nach der Verschluesselung: sie verdraengte die offene
  const tv = new Tv();
  tv.reaches = (url) => url === HOME;
  const app = create(t, { tv, client: newClient(tv, { baseUrl: 'https://jf.example' }), profile: { url: 'https://jf.example' }, at: { [HOME]: 'S1', 'https://jf.example': 'S1' } });
  await app.connect();
  await app.cast.play({ itemId: 'film' });
  await until(() => tv.plays().length, 'geschickt');
  app.tv2.start();
  app.tv2.load('e3');
  app.do('connect', { id: 'tv2' });
  let ask = await app.asks('replace');
  await until(() => app.log.some((l) => l.endsWith('Fehler server')), 'dort gescheitert');
  assert.deepEqual([app.cast.state.ask.seq, app.cast.state.device.id], [ask.seq, 'tv2']);
  app.do('answer', { seq: ask.seq, yes: true });
  await until(() => app.tv2.plays().length, 'ersetzt');
  assert.deepEqual(app.states.filter((s) => s.ask).map((s) => s.ask.kind).filter((k, i, all) => k !== all[i - 1]), ['replace']);

  // Reisst die Verbindung zum alten ab, waehrend die Frage offen ist, gilt die eine Antwort
  const next = create(t);
  await next.connect();
  await next.play({ itemId: 'film' });
  next.tv2.start();
  next.tv2.load('e3');
  next.do('connect', { id: 'tv2' });
  ask = await next.asks('replace');
  next.tv.off = true;
  next.tv.cut();
  await sleep(5);
  next.do('answer', { seq: ask.seq, yes: true });
  await until(() => next.cast.state.mine && next.cast.state.phase === 'playing', 'ersetzt');
  assert.deepEqual([next.tv2.plays().map((p) => p[0]), next.states.some((s) => s.ask && s.ask.seq !== ask.seq)], [['film'], false]);

  // Zweimal "Abspielen", bevor die Frage dasteht
  const twice = create(t);
  foreign(twice);
  twice.do('connect', { id: 'tv' });
  await twice.phase('playing');
  await twice.cast.play({ itemId: 'film' });
  await twice.cast.play({ itemId: 'film' });
  ask = await twice.asks('replace');
  twice.do('answer', { seq: ask.seq, yes: true });
  await until(() => twice.cast.state.mine && twice.cast.state.phase === 'playing', 'ersetzt');
  assert.deepEqual([twice.tv.plays().length, twice.cast.state.ask], [1, null]);
});

test('Umentschieden: ein Titel, der auf das neue Gerät wartet, spielt auf dem, das man dann wählt', async (t) => {
  const app = create(t);
  await app.connect();
  app.tv2.consent = new Promise(() => {});
  app.do('connect', { id: 'tv2' });
  await app.cast.play({ itemId: 'film' });
  app.do('connect', { id: 'tv' });
  await app.phase('playing');
  assert.deepEqual([app.cast.state.device.id, app.tv.plays().map((p) => p[0]), app.tv2.got], ['tv', ['film'], []]);

  // Ebenso, was auf einem Geraet lief, zu dem die Verbindung weg ist
  app.tv.now({ currentTime: 700 });
  app.tv.off = true;
  app.tv.cut();
  await app.phase('lost');
  app.tv2.consent = null;
  app.do('connect', { id: 'tv2' });
  await app.phase('playing');
  assert.deepEqual([app.cast.state.device.id, app.tv2.plays()[0][0], app.tv2.plays()[0][1] >= 700], ['tv2', 'film', true]);
});

test('Zuletzt ging http, jetzt ist die App über https verbunden: erst https, ohne zu fragen; nach „nein“ zählen nur noch die sicheren', async (t) => {
  const tv = new Tv();
  const SAFE = 'https://jf.example';
  const at = { [HOME]: 'S1', [SAFE]: 'S1' };
  const app = create(t, { tv, at });
  await app.connect();
  await app.play({ itemId: 'film' });
  app.cast.close();
  const o = { tv, at, text: app.text, profile: { url: SAFE, alternateUrl: HOME } };
  const later = create(t, { ...o, client: newClient(tv, { baseUrl: SAFE }) });
  await later.do('connect', { id: 'tv' });
  await later.phase('playing');
  later.cast.link.url = null; // eine neue Verbindung, dort lief nichts
  await later.play({ itemId: 'other' });
  assert.deepEqual([tv.got.at(-1).serverAddress, later.states.some((s) => s.ask)], [SAFE, false]);

  tv.reaches = () => false;
  later.cast.link.url = null;
  await later.cast.play({ itemId: 'film' });
  const ask = await later.asks('plain');
  assert.equal(tv.got.at(-1).serverAddress, SAFE);
  later.do('answer', { seq: ask.seq, yes: false });
  await later.fails('server');
  assert.deepEqual([tv.got.at(-1).serverAddress, later.cast.state.ask], [SAFE, null], 'die zweite unverschluesselte fragt nicht noch einmal');
});

// ---------- Am Server kommt eine Untertiteldatei dazu ----------

/** Was die Karte anhakt: Ton und Untertitel. */
const card = ({ cast }) => {
  const { audio, subtitles, audioIndex, subtitleIndex } = cast.state.tracks;
  return [[audio, audioIndex], [subtitles, subtitleIndex]].map(([rows, index]) => rows.find((r) => r.index === index)?.label.split(' · ')[0] ?? 'Aus');
};
const rows = ({ cast }) => cast.state.tracks.subtitles.map((r) => r.index);
const settled = (app, n) => until(() => app.tv.plays().length === n && app.cast.state.phase === 'playing' && app.cast.state.tracks?.busy === false, `${n} Mal geladen`);

test('Spurwechsel, nachdem eine Untertiteldatei dazukam: der Fernseher spielt, was die Karte anhakt, und sie zeigt die neue Liste', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film', subtitleIndex: 3 });
  beside(t, 'film', 'ara');
  app.do('audio', { index: 2 });
  assert.deepEqual([app.cast.state.phase, card(app), rows(app)], ['loading', ['Englisch', 'Deutsch'], [3, 4, 5]], 'gewaehlt ist es sofort');
  await settled(app, 2);
  assert.deepEqual([app.tv.plays()[1].slice(2), card(app), rows(app), app.tv.shows()], [['film-4k', 3, 4], ['Englisch', 'Deutsch'], [0, 4, 5, 6], ['eng', 'ger']]);
  app.do('subtitles', { index: 5 });
  await until(() => !app.cast.state.tracks.busy, 'die Textspur');
  assert.deepEqual([app.tv.commands().at(-1), card(app), app.tv.shows()], ['SetSubtitleStreamIndex', ['Englisch', 'Englisch'], ['eng', 'eng']]);

  beside(t, 'film', 'ara', 'fre');
  app.do('subtitles', { index: 6 }); // die im Bild
  await settled(app, 3);
  assert.deepEqual([app.tv.plays()[2].slice(3), app.tv.shows()], [[4, 7], ['eng', 'eng']]);
  beside(t, 'film');
  const req = await app.do('here');
  const { audioIndex, subtitleIndex } = TrackWish.choose(items.film, items.film.MediaSources[0], req, { prefs: DEFAULT_SETTINGS.player, uiLang: 'de' });
  assert.deepEqual([audioIndex, subtitleIndex], [2, 5], 'und hier geht es mit denselben weiter');
});

test('Spurwechsel, und der eigene Server antwortet nicht: nach kurzer Frist gilt der Stand, den die App kennt; beendet man vorher, laedt nichts mehr', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  app.client.gate = new Promise(() => {});
  app.do('audio', { index: 2 });
  app.do('audio', { index: 1 });
  await sleep(TIMINGS.answer / 2);
  assert.deepEqual([app.cast.state.tracks.audioIndex, app.tv.plays().length], [2, 1], 'bis dahin laeuft der Film weiter, und ein zweiter Wechsel zaehlt nicht');
  await settled(app, 2);
  assert.deepEqual([app.tv.plays()[1].slice(3), app.tv.shows()], [[2, -1], ['eng', null]]);
  app.do('audio', { index: 1 });
  app.do('stop');
  await sleep(TIMINGS.answer * 2);
  assert.deepEqual([app.tv.plays().length, app.cast.state.phase, app.cast.state.error], [2, 'off', null]);
});

/** Waehlt eine andere Tonspur. Der eigene Server nennt den Eintrag dazu erst, wenn man das Ergebnis aufruft. */
const pickSlowly = (app, index = 2) => {
  let answer;
  app.cast.t.answer = 5000;
  app.client.gate = new Promise((r) => (answer = r));
  app.do('audio', { index });
  return answer;
};

test('Spurwechsel, und der eigene Server braucht einen Moment: der Titel geht weiter, wo er inzwischen ist, auch nach einem Sprung, den das Gerät noch nicht bestätigt hat', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'film' });
  /** Um wie viele Sekunden der Titel weiter ist als beim Antippen. */
  const ran = async (index) => {
    const n = app.tv.plays().length;
    const before = app.cast.state.session.positionTicks;
    const answer = pickSlowly(app, index);
    await sleep(150);
    answer();
    await until(() => app.tv.plays().length === n + 1 && app.cast.state.tracks.busy === false, 'neu geladen');
    return (app.tv.got.findLast((m) => m.command === 'PlayNow').options.startPositionTicks - before) / SEC;
  };
  const isMoment = (s) => s > 0.1 && s < 2;
  assert.ok(isMoment(await ran(2)));
  app.tv.deaf = true;
  app.do('seek', { to: 1700 });
  assert.ok(isMoment(await ran(1)));
  assert.equal(app.tv.plays()[2][1] >= 1700, true);
  app.tv.now({ currentTime: 900, playerState: 'PAUSED' });
  assert.deepEqual([await ran(2), app.tv.plays()[3][1]], [0, 900], 'angehalten bleibt er stehen');
});

test('Spurwechsel, und bevor der eigene Server antwortet, ist der Titel dort zu Ende: er lädt nicht noch einmal, und die Wahl geht an die nächste Folge', async (t) => {
  const start = async () => {
    const app = create(t);
    await app.connect();
    await app.play({ itemId: 'e1' });
    return [app, pickSlowly(app)];
  };
  for (const ms of [5, 60]) { // die naechste laeuft schon, oder sie kommt erst noch
    const [app, answer] = await start();
    app.tv.finish(ms);
    await sleep(20);
    answer();
    await settled(app, 2);
    assert.deepEqual([app.tv.plays().map(([ids]) => ids), app.cast.state.session.nowPlaying.id, card(app), app.tv.shows()], [['e1,e2,e3', 'e2,e3'], 'e2', ['Englisch', 'Aus'], ['eng', null]]);
  }
  // Dort beendet ihn jemand, oder jemand anderes startet dort etwas, sogar die naechste Folge
  for (const [happens, phase, mine] of [[(tv) => tv.end(), 'ready', true], [(tv) => tv.load('e2', 0, { token: 'fremd' }), 'playing', false]]) {
    const [app, answer] = await start();
    happens(app.tv);
    answer();
    await app.phase(phase);
    await sleep(20);
    assert.deepEqual([app.tv.plays().length, app.cast.state.phase, app.cast.state.mine, app.cast.state.error], [1, phase, mine, null]);
  }
});

test('Aus dem Player, „Erneut versuchen“ und ein anderes Gerät: jedes Mal neu gezählt, immer dieselben Spuren', async (t) => {
  const app = create(t);
  await app.connect();
  const [source] = plain.film.MediaSources;
  beside(t, 'film', 'ara');
  app.tv.reaches = () => false;
  await app.cast.play({ itemId: 'film', mediaSourceId: source.Id, from: { itemId: 'film', source, streams: source.MediaStreams, version: '4K', choice: { mediaSourceId: source.Id, audioIndex: 2 }, audioIdx: 2, subIdx: 3 } });
  await app.fails('server');
  assert.deepEqual(app.tv.plays()[0].slice(3), [3, 4]);
  beside(t, 'film', 'ara', 'fre');
  app.tv.reaches = () => true;
  app.do('retry');
  await settled(app, 2);
  assert.deepEqual([app.tv.plays()[1].slice(3), card(app), app.tv.shows()], [[4, 5], ['Englisch', 'Deutsch'], ['eng', 'ger']]);
  beside(t, 'film');
  app.do('connect', { id: 'tv2' });
  await until(() => app.tv2.plays().length === 1 && app.cast.state.phase === 'playing', 'auf dem anderen');
  assert.deepEqual([app.tv2.plays()[0].slice(3), app.tv2.shows()], [[2, 3], ['eng', 'ger']]);
});

test('Aus dem Player, der nichts umwandeln lassen durfte: auf der Karte steht auch die Bilddatei neben dem Film zur Wahl', async (t) => {
  const app = create(t);
  await app.connect();
  beside(t, 'film', 'ara');
  const [source] = items.film.MediaSources;
  Object.assign(source.MediaStreams[0], { Codec: 'PGSSUB', IsTextSubtitleStream: false });
  const from = { itemId: 'film', source: TrackWish.playable(source, { prefs: { allowTranscode: false } }), streams: source.MediaStreams, version: '4K', choice: null, audioIdx: 3, subIdx: 5 };
  await app.cast.play({ itemId: 'film', mediaSourceId: source.Id, from });
  await settled(app, 1);
  assert.deepEqual([app.tv.plays()[0].slice(3), card(app), rows(app)], [[3, 5], ['Englisch', 'Englisch'], [0, 4, 5, 6]]);
});

for (const [how, rejoin] of [
  ['Neuer Start der App', (t, app) => (app.cast.close(), () => {
    const again = create(t, { tv: app.tv, text: app.text });
    again.cast.accountChanged(again.client);
    return again;
  })],
  ['Getrennt und wieder verbunden', (t, app) => (app.do('disconnect'), () => (app.do('connect', { id: 'tv' }), app))]
]) {
  test(`${how}, und inzwischen kam eine Untertiteldatei dazu: die Karte zaehlt wie der Fernseher, bis er wieder laedt`, async (t) => {
    const app = create(t);
    await app.connect();
    beside(t, 'e1', 'fre');
    await app.play({ itemId: 'e1', audioIndex: 3, subtitleIndex: 4 });
    const back = rejoin(t, app);
    beside(t, 'e1', 'fre', 'ara');
    const again = back();
    await until(() => again.cast.state.tracks?.busy === false, 'die Spuren');
    assert.deepEqual([card(again), rows(again), app.tv.shows()], [['Englisch', 'Deutsch'], [0, 4, 5, 6], ['eng', 'ger']]);
    again.do('subtitles', { index: 5 });
    await until(() => !again.cast.state.tracks.busy, 'die Textspur');
    assert.deepEqual([app.tv.plays().length, app.tv.got.at(-1).options, card(again), app.tv.shows()], [1, { index: 5 }, ['Englisch', 'Englisch'], ['eng', 'eng']], 'dafuer laedt nichts');
    again.do('audio', { index: 2 });
    await settled(again, 2);
    assert.deepEqual([app.tv.plays()[1].slice(3), card(again), rows(again), app.tv.shows()], [[3, 6], ['Deutsch', 'Englisch'], [0, 1, 5, 6, 7], ['ger', 'eng']]);
  });
}

test('Neuer Start der App, nachdem eine Folge von selbst begann: auch ihre Spuren kennt die App noch, wie der Fernseher sie zaehlt', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1' });
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'e2' && app.cast.state.tracks, 'Folge 2');
  assert.deepEqual([app.tv.plays().length, app.tv.shows()], [1, ['ger', null]]);
  app.cast.close();
  beside(t, 'e2', 'ara');
  const again = create(t, { tv: app.tv, text: app.text });
  again.client.drops = Infinity;
  again.cast.accountChanged(again.client);
  await again.phase('playing');
  const { audioIndex } = TrackWish.choose(items.e2, items.e2.MediaSources[0], again.cast._carry(again.cast.link, again.cast.link.run).req, { prefs: DEFAULT_SETTINGS.player, uiLang: 'de' });
  assert.equal(audioIndex, 3, '„Hier abspielen“, bevor der Server antwortet');
  again.client.drops = 0;
  await until(() => again.cast.state.tracks, 'die Spuren');
  assert.deepEqual([card(again), app.tv.plays().length], [['Deutsch', 'Aus'], 1]);
});

test('Neuer Start der App, und dort beginnt die nächste Folge, bevor der Server antwortet: sie bekommt die Sprachen, die davor liefen', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2, subtitleIndex: 3 });
  app.cast.close();
  beside(t, 'e1', 'ara');
  const again = create(t, { tv: app.tv, text: app.text });
  again.client.drops = Infinity;
  again.cast.accountChanged(again.client);
  await again.phase('playing');
  app.tv.finish();
  await until(() => again.cast.state.session.nowPlaying?.id === 'e2' && again.cast.state.phase === 'playing', 'Folge 2');
  again.client.drops = 0;
  await settled(again, 2);
  assert.deepEqual([app.tv.plays()[1].slice(2), app.tv.shows()], [['e2-1', 1, 3], ['eng', 'ger']]);
});

test('Hat die App noch keine Spurliste gemerkt (vor einem Update), schließt sie sich trotzdem wieder an', async (t) => {
  const app = create(t);
  await app.connect();
  await app.play({ itemId: 'e1', audioIndex: 2 });
  app.cast.close();
  const memory = JSON.parse(app.text);
  for (const last of Object.values(memory.last)) for (const key of ['itemId', 'source']) delete last[key];
  const again = create(t, { tv: app.tv, text: JSON.stringify(memory) });
  again.cast.accountChanged(again.client);
  await until(() => again.cast.state.tracks, 'die Spuren');
  assert.deepEqual([card(again), again.cast.state.mine], [['Englisch', 'Aus'], true]);
});

test('Nach einem neuen Laden zaehlt als Vorgabe weiter die von davor: der Server nennt inzwischen, was dort laeuft, und eine Wahl bliebe keine', async (t) => {
  const app = create(t);
  await app.connect();
  const without = structuredClone(plain.other.MediaSources);
  without[0].MediaStreams.find((s) => s.Index === 1).Language = 'fre'; // Deutsch gibt es erst im zweiten Teil
  items.other.MediaSources = without;
  t.after(() => (items.other.MediaSources = plain.other.MediaSources));
  await app.play({ itemId: 'other', audioIndex: 2 });
  without[0].DefaultAudioStreamIndex = 2;
  app.do('subtitles', { index: 5 });
  await settled(app, 2);
  app.tv.finish();
  await until(() => app.cast.state.session.nowPlaying?.id === 'part2' && app.cast.state.tracks?.busy === false, 'Teil 2');
  await sleep(20);
  assert.equal(app.tv.shows()[0], 'eng');
});
