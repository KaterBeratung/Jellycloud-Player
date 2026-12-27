'use strict';
/**
 * Uebertragung mit echter Verbindung: der Ablauf (src/main/google-cast.js) ueber den Kanal (google-cast-channel.js) mit einem nachgebauten Geraet
 * (fake-cast.js), das dieselben Nachrichten in derselben Folge schickt wie der Empfaenger von Jellyfin. Die Sonderfaelle des Ablaufs stehen in
 * google-cast-flow.test.js, die des Kanals in google-cast-channel.test.js.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { GoogleCast } = require('../src/main/google-cast');
const { CastChannel } = require('../src/main/google-cast-channel');
const TrackWish = require('../src/shared/track-wish');
const { DEFAULT_SETTINGS } = require('../src/shared/config-core');
const { startFakeCast } = require('./fake-cast');

const SEC = 1e7;
const HOME = 'http://192.168.1.5:8096';
const TIMINGS = { launch: 1000, silence: 120, load: 1500, confirm: 100, between: 500, grace: 60, stop: 500, report: 30, answer: 500, poll: 60 };

async function until(fn, what, ms = 4000) {
  const end = Date.now() + ms;
  for (;;) {
    const v = fn();
    if (v) return v;
    if (Date.now() > end) throw new Error(`Zeit um: ${what}`);
    await new Promise((r) => setTimeout(r, 4));
  }
}

const streams = [
  { Index: 0, Type: 'Video', Codec: 'h264' }, { Index: 1, Type: 'Audio', Language: 'ger', Codec: 'aac', Channels: 2, IsDefault: true }, { Index: 2, Type: 'Audio', Language: 'eng', Codec: 'aac', Channels: 2 },
  { Index: 3, Type: 'Subtitle', Language: 'ger', Codec: 'subrip', IsTextSubtitleStream: true }, { Index: 4, Type: 'Subtitle', Language: 'eng', Codec: 'PGSSUB', IsTextSubtitleStream: false }
];
const episode = (n) => ({
  Id: `e${n}`, Type: 'Episode', Name: `Folge ${n}`, SeriesId: 'show', SeriesName: 'Harbor Lights', ParentIndexNumber: 1, IndexNumber: n, RunTimeTicks: 1800 * SEC,
  MediaSources: [{ Id: `e${n}-1`, Name: 'Datei', DefaultAudioStreamIndex: 1, MediaStreams: streams }]
});
const items = Object.fromEntries([1, 2].map((n) => [`e${n}`, episode(n)]));

async function start(t) {
  const fake = await startFakeCast({ item: (id) => items[id], timings: { launch: 5, load: 8, progress: 40 } });
  const settings = structuredClone(DEFAULT_SETTINGS);
  settings.player.resumeRewindSec = 0;
  const stops = [];
  const client = {
    baseUrl: HOME, token: 'geheim', userId: 'nutzer', deviceId: 'pc', getItem: async (id) => structuredClone(items[id]), getMe: async () => ({}), getEpisodes: async () => Object.values(items),
    publicInfo: async () => ({ Id: 'S1', Version: '12.4.0', LocalAddress: HOME }), lastSeen: async () => null, reportStopped: async (p, as) => stops.push([p.ItemId, p.PositionTicks / SEC, as.device])
  };
  const device = { id: fake.id, name: fake.name, model: fake.model, address: '127.0.0.1', port: fake.port, app: null };
  const cast = new GoogleCast({
    getClient: () => client, getSettings: () => settings, store: { read: () => null, write: () => {} }, network: async () => null,
    chooseTracks: (item, source, req) => TrackWish.choose(item, source, req, { prefs: settings.player, uiLang: 'de' }),
    addresses: { profile: () => ({ url: HOME, alternateUrl: '', serverId: 'S1' }), resolve: async () => [], probe: async () => ({ id: 'S1' }) },
    discovery: Object.assign(new EventEmitter(), { devices: [device], start() {}, stop() {}, find: async () => device }),
    openChannel: (at) => new CastChannel({ ...at, authenticate: fake.authenticate }), timings: TIMINGS
  });
  t.after(() => (cast.close(), fake.close()));
  const phase = (name) => until(() => cast.state.phase === name, `Phase ${name} (ist ${cast.state.phase})`);
  cast.command({ type: 'connect', id: fake.id });
  await phase('ready');
  return { fake, cast, stops, phase, shown: () => fake.text, sent: () => fake.commands.map((m) => m.command), run: (type, more) => cast.command({ type, ...more }) };
}

test('Vom Verbinden bis zum Beenden: Folge, Spuren, Pause, Sprung, nächste Folge', async (t) => {
  const { fake, cast, stops, phase, shown, sent, run } = await start(t);
  await cast.play({ itemId: 'e1', startTicks: 60 * SEC, subtitleIndex: 3 });
  await phase('playing');
  assert.deepEqual([Math.round(fake.position), shown(), cast.state.session.nowPlaying.id, cast.state.tracks.subtitleIndex, cast.state.hasNext], [60, 3, 'e1', 3, true]);
  run('pause', { value: true });
  await until(() => fake.media.state === 'PAUSED', 'angehalten');
  run('seek', { to: 300 });
  await until(() => fake.position === 300, 'gesprungen');

  run('subtitles', { index: 4 }); // eingebrannt: neu geladen, an derselben Stelle, wieder angehalten, und die Textspur ist weg
  await until(() => fake.media?.state === 'PAUSED' && cast.state.tracks.busy === false, 'Untertitel im Bild');
  assert.deepEqual([Math.round(fake.position), fake.media.info.customData.subtitleStreamIndex, shown(), cast.state.tracks.subtitleIndex, cast.state.phase], [300, 4, null, 4, 'paused']);
  run('subtitles', { index: 3 });
  await until(() => cast.state.phase === 'paused' && cast.state.tracks.busy === false, 'wieder Text');
  assert.deepEqual([shown(), cast.state.tracks.subtitleIndex], [3, 3]);
  run('audio', { index: 2 });
  await until(() => cast.state.phase === 'paused' && cast.state.tracks.busy === false, 'Ton');
  assert.deepEqual([fake.media.info.customData.audioStreamIndex, Math.round(fake.position), shown()], [2, 300, 3]);

  // Folge 2 beginnt mit der Vorgabe des Servers (Deutsch) und laedt gleich noch einmal mit Englisch
  fake.pause(false);
  await phase('playing');
  fake.finish();
  await until(() => cast.state.session.nowPlaying?.id === 'e2' && cast.state.phase === 'playing' && cast.state.tracks, 'Folge 2');
  assert.deepEqual([fake.media.info.customData.audioStreamIndex, shown(), cast.state.tracks.audioIndex, cast.state.hasNext, stops], [2, 3, 2, false, []]);
  run('volume', { level: 0.8 });
  await until(() => fake.volume.level === 0.8, 'Lautstaerke');
  fake.finish(); // danach steht nur noch der Titel, den es nicht gibt
  await phase('ready');
  assert.deepEqual([stops, cast.state.error], [[['e2', 1800, 'Wohnzimmer']], null]);

  await cast.play({ itemId: 'e2' });
  await phase('playing');
  run('stop');
  assert.equal(cast.state.phase, 'off');
  await until(() => !fake.app, 'der Empfaenger ist aus');
  assert.deepEqual([sent().at(-1), stops.length, sent().filter((c) => c === 'SetAudioStreamIndex').length], ['Stop', 1, 0]);
});

test('Ohne Antwort des Servers beginnt der Empfänger neu; nimmt ihn jemand weg, ist hier Schluss', async (t) => {
  const { fake, cast, stops, phase, run } = await start(t);
  const first = fake.app.sessionId;
  fake.unreachable = true;
  await cast.play({ itemId: 'e1' });
  await until(() => cast.state.error?.code === 'server', 'Fehler');
  fake.unreachable = false;
  run('retry');
  await phase('playing');
  assert.notEqual(fake.app.sessionId, first, 'neu gestartet');
  assert.equal(cast.state.error, null);
  fake.takeOver('YouTube');
  await phase('off');
  assert.deepEqual([cast.state.error.code, stops.length], ['taken', 1], 'das Ende der Folge meldet die App');
});
