'use strict';
// Was die App anfragt, wenn der Server umwandeln muss (src/shared/transcode-rules.js): dieselben Faelle wie PlaybackRulesTest.kt der Android-App
// (Apple: BitrateRulesTests) und die Wirkung im Geraeteprofil gegen den Testserver.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('../src/shared/transcode-rules');
const { JellyfinClient } = require('../src/main/jellyfin');
const { buildDeviceProfile } = require('../src/main/profile');
const { server, state, items } = require('../tools/mock-server');

/** Antwort des Servers fuer eine 4K-Datei: Datenrate des Bildes, Ziel des Umwandlers (VideoBitrate) und seine Gruende. */
const answered = (videoKbps, { targetKbps, reasons, fps = 23.976 }) => ({
  Id: 's',
  MediaStreams: [{ Index: 0, Type: 'Video', Codec: 'hevc', Width: 3840, Height: 2160, RealFrameRate: fps, ...(videoKbps ? { BitRate: videoKbps * 1000 } : {}) }, { Index: 1, Type: 'Audio', Codec: 'truehd', Channels: 8 }],
  TranscodingUrl: `/videos/x/master.m3u8?VideoCodec=hevc,h264&AudioCodec=aac&VideoBitrate=${targetKbps * 1000}&AudioBitrate=640000&TranscodeReasons=${reasons}`
});

test('Schwerer Ton erzwingt kein Neukodieren: das Bild passt unter das Ziel, der Server kopiert es, nichts Kleineres anfragen', () => {
  const source = answered(10_930, { targetKbps: 14_360, reasons: 'AudioCodecNotSupported,ContainerBitrateExceedsLimit' });
  assert.equal(T.fittingLimits(source), null);
  assert.equal(T.copiesVideo(source, ['AudioCodecNotSupported', 'ContainerBitrateExceedsLimit'], 14_360_000), true);
});

test('Bild ueber dem Ziel: eine Aufloesung, die zur Datenrate passt; ohne bekannte Datenrate im Zweifel auch', () => {
  assert.deepEqual(T.fittingLimits(answered(62_960, { targetKbps: 14_360, reasons: 'AudioCodecNotSupported,ContainerBitrateExceedsLimit' })), { height: 1440, framerate: null });
  assert.deepEqual(T.fittingLimits(answered(62_960, { fps: 60, targetKbps: 7_360, reasons: 'ContainerBitrateExceedsLimit' })), { height: 1080, framerate: 30 });
  assert.equal(T.fittingLimits(answered(62_960, { targetKbps: 3_616, reasons: 'ContainerBitrateExceedsLimit' })).height, 720);
  assert.equal(T.fittingLimits(answered(null, { targetKbps: 14_360, reasons: 'ContainerBitrateExceedsLimit' })).height, 1440);
  assert.equal(T.fittingLimits(answered(10_930, { targetKbps: 14_360, reasons: 'VideoCodecNotSupported,ContainerBitrateExceedsLimit' })).height, 1440, 'der Server muss das Bild ohnehin neu kodieren');
});

test('Keine Grenzen: anderer Grund, genug Datenrate fuer 4K, Quelle schon klein genug, keine Adresse', () => {
  assert.equal(T.fittingLimits(answered(62_960, { targetKbps: 14_360, reasons: 'AudioCodecNotSupported' })), null);
  assert.equal(T.fittingLimits(answered(62_960, { targetKbps: 39_360, reasons: 'ContainerBitrateExceedsLimit' })), null);
  const hd = answered(12_000, { targetKbps: 7_360, reasons: 'ContainerBitrateExceedsLimit' });
  Object.assign(hd.MediaStreams[0], { Width: 1920, Height: 1080 });
  assert.equal(T.fittingLimits(hd), null, '1080p mit 24 Bildern bei 7 Mbit/s bleibt, wie es ist');
  assert.equal(T.fittingLimits({ Id: 's', MediaStreams: [] }), null);
  assert.equal(T.fittingLimits(null), null);
});

test('Kein winziger Rest am Ende: eine andere Stuecklaenge, nur wo noetig', () => {
  const url = 'https://s/videos/1/master.m3u8?VideoCodec=h264';
  assert.equal(T.avoidingTinyLastSegment(url, 30.016), `${url}&SegmentLength=4`, 'bei 3 s und 6 s bliebe ein Rest von 16 ms');
  assert.equal(T.avoidingTinyLastSegment(url, 30), url);
  assert.equal(T.avoidingTinyLastSegment(url, 31.5), url);
  assert.equal(T.avoidingTinyLastSegment(`${url}&SegmentLength=6`, 30.016), `${url}&SegmentLength=6`, 'eine Vorgabe des Servers bleibt');
  assert.equal(T.avoidingTinyLastSegment('https://s/videos/1/stream?static=true', 30.016), 'https://s/videos/1/stream?static=true');
  assert.equal(T.avoidingTinyLastSegment(url, null), url);
  assert.equal(T.avoidingTinyLastSegment('https://s/videos/1/master.m3u8', 30.016), 'https://s/videos/1/master.m3u8?SegmentLength=4');
});

test('Gegen den Testserver: die Grenzen stehen als Pflicht im Geraeteprofil, und seine Antwort haelt sie ein', async (t) => {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  t.after(() => server.close());
  const c = new JellyfinClient({ baseUrl: `http://127.0.0.1:${server.address().port}`, deviceId: 'dev-rules' });
  await c.authenticateByName('demo', 'demo');
  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol'); // 4K, 52 Mbit/s
  const ask = async (limits) =>
    (await c.getPlaybackInfo(movie.Id, { deviceProfile: buildDeviceProfile({ maxBitrate: 8_000_000, maxHeight: limits?.height, maxFramerate: limits?.framerate }), startTicks: 0, maxBitrate: 8_000_000 })).MediaSources[0];
  const first = await ask(null);
  assert.deepEqual(state.log.at(-1).codecProfiles, [], 'ohne Grenzen keine Bedingungen');
  assert.match(first.TranscodingUrl, /TranscodeReasons=ContainerBitrateExceedsLimit/);
  const limits = T.fittingLimits(first);
  assert.deepEqual(limits, { height: 1080, framerate: null });
  assert.match((await ask(limits)).TranscodingUrl, /[?&]MaxHeight=1080(&|$)/);
  assert.deepEqual(state.log.at(-1).codecProfiles, [{ Type: 'Video', Conditions: [{ Condition: 'LessThanEqual', Property: 'Height', Value: '1080', IsRequired: true }] }]);
  assert.deepEqual(buildDeviceProfile({ maxHeight: 1080, maxFramerate: 30 }).CodecProfiles[0].Conditions.map((x) => [x.Property, x.Value]), [['Height', '1080'], ['VideoFramerate', '30']]);
});
