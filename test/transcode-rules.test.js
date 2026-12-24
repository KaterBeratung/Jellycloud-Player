'use strict';
// Was die App anfragt, wenn der Server umwandeln muss (src/shared/transcode-rules.js): dieselben Faelle wie PlaybackRulesTest.kt der Android-App
// (Apple: BitrateRulesTests) und die Wirkung im Geraeteprofil gegen den Testserver, der eine Grenze aufteilt wie Jellyfin 12.4 (zuerst der Ton).
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('../src/shared/transcode-rules');
const { JellyfinClient } = require('../src/main/jellyfin');
const { buildDeviceProfile } = require('../src/main/profile');
const { server, state, items } = require('../tools/mock-server');

/** Antwort des Servers fuer eine 4K-Datei: Datenrate des Bildes, Ziel des Umwandlers (VideoBitrate) und seine Gruende; der Ton bekommt 640 kbit/s. */
const answered = (videoKbps, { targetKbps, reasons, fps = 23.976, more = '' }) => ({
  Id: 's',
  MediaStreams: [{ Index: 0, Type: 'Video', Codec: 'hevc', Width: 3840, Height: 2160, RealFrameRate: fps, ...(videoKbps ? { BitRate: videoKbps * 1000 } : {}) }, { Index: 1, Type: 'Audio', Codec: 'truehd', Channels: 8 }],
  TranscodingUrl: `/videos/x/master.m3u8?VideoCodec=hevc,h264&AudioCodec=aac&VideoBitrate=${targetKbps * 1000}&AudioBitrate=640000&TranscodeReasons=${reasons}${more}`
});

/** Eine Datei, deren Bild der Server kopiert, in diesem Behaelter (MP4 nennt Jellyfin `mov`). */
const copied = (container) => ({ ...answered(10_930, { targetKbps: 14_360, reasons: 'AudioCodecNotSupported,ContainerBitrateExceedsLimit' }), Container: container });

test('Schwerer Ton erzwingt kein Neukodieren: das Bild passt unter das Ziel, der Server kopiert es, nichts Kleineres anfragen', () => {
  const source = answered(10_930, { targetKbps: 14_360, reasons: 'AudioCodecNotSupported,ContainerBitrateExceedsLimit' });
  assert.equal(T.copiesVideo(source), true);
  assert.deepEqual(T.alternatives(source), []);
  assert.equal(T.shownMethod('Transcode', source), 'DirectStream', 'angezeigt wird, dass das Bild bleibt');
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
  for (const none of [{ Id: 's', MediaStreams: [] }, null, undefined]) {
    assert.deepEqual(T.alternatives(none), []);
    assert.equal(T.copiesVideo(none), false);
  }
});

test('Weniger Ton hilft nur, wenn der Server das Bild sonst kopierte: nicht bei unbekannter Datenrate, einem Grund gegen das Bild, einem Untertitel im Bild', () => {
  const reasons = 'AudioCodecNotSupported,ContainerBitrateExceedsLimit';
  const only = (source) => T.alternatives(source).map((l) => Object.keys(l).filter((k) => l[k]).join(','));
  assert.deepEqual(T.alternatives(answered(10_500, { targetKbps: 10_360, reasons })), [{ audioBitrate: 448_000, audioChannels: 6 }, { height: 1440, framerate: null }]);
  assert.deepEqual(T.alternatives(answered(10_500, { targetKbps: 10_360, reasons }), { keepPicture: false }), [{ height: 1440, framerate: null }], 'Rueckfall nach einem Fehler');
  assert.deepEqual(only(answered(null, { targetKbps: 10_360, reasons })), ['height'], 'Datenrate des Bildes unbekannt');
  const nothing = answered(10_500, { targetKbps: 10_360, reasons });
  nothing.MediaStreams[0].BitRate = null;
  assert.deepEqual(only(nothing), ['height'], 'der Server nennt sie leer');
  assert.deepEqual(only(answered(10_500, { targetKbps: 10_360, reasons: `VideoRangeTypeNotSupported,${reasons}` })), ['height']);
  // Bildtitel (PGS) kommen im Strom des Servers ins Bild: er kodiert es neu, nennt das aber nicht als Grund
  const burned = (rate) => answered(rate, { targetKbps: 10_360, reasons, more: '&SubtitleStreamIndex=5&SubtitleMethod=Encode' });
  assert.deepEqual(only(burned(10_500)), ['height']);
  assert.deepEqual([T.copiesVideo(burned(9_000)), only(burned(9_000))], [false, ['height']], 'auch wenn die Datenrate passte');
  assert.equal(T.shownMethod('Transcode', burned(9_000)), 'Transcode');
  // Ohne den Grund "Datenrate" bleibt es bei der ersten Antwort
  assert.deepEqual(only(answered(10_500, { targetKbps: 10_360, reasons: 'AudioCodecNotSupported' })), []);
  // Weniger Ton zaehlt nur, wenn das Bild danach wirklich kopiert wird
  assert.equal(T.delivers({ audioBitrate: 448_000 }, answered(10_500, { targetKbps: 10_552, reasons })), true);
  assert.equal(T.delivers({ audioBitrate: 448_000 }, answered(10_500, { targetKbps: 10_360, reasons })), false);
  assert.equal(T.delivers({ height: 1440, framerate: null }, answered(10_500, { targetKbps: 10_360, reasons })), true);
});

test('Fortsetzen im Strom des Umwandlers: am Stueckanfang, im Mittel so weit vor der Stelle wie eingestellt, nie danach', () => {
  const converted = answered(62_960, { targetKbps: 7_360, reasons: 'ContainerBitrateExceedsLimit' });
  const back = (source, runtime) => [0, 1, 2, 5, 30].map((s) => T.resumeBack(s, source, runtime));
  assert.deepEqual(back(converted, 7200), [0, 0, 0.5, 3.5, 28.5]); // Stuecke von 3 s
  assert.deepEqual(back(copied('mkv'), 7200), [0, 0, 0.5, 3.5, 28.5]); // ebenso
  assert.deepEqual(back(copied('mkv'), 30.016), [0, 0, 0, 3, 28], 'Stuecke von 4 s');
  const starts = Array.from({ length: 60 }, (_, i) => 600 + i / 10).map((at) => at - Math.floor((at - T.resumeBack(5, converted, 7200)) / 3) * 3);
  assert.ok(starts.every((s) => s >= 0 && s <= 6.5 + 1e-9), `${Math.min(...starts)} bis ${Math.max(...starts)} s vor der Stelle`);
  assert.ok(Math.abs(starts.reduce((x, y) => x + y) / starts.length - 5) < 0.1);
});

test('Stuecklaenge beim Neukodieren: die des Servers, ausser am Ende bliebe ein winziger Rest', () => {
  const converted = answered(62_960, { targetKbps: 7_360, reasons: 'ContainerBitrateExceedsLimit' });
  assert.equal(T.pieceLength(converted, 30.016), 4, 'bei 3 s und 6 s bliebe ein Rest von 16 ms');
  for (const runtime of [30, 31.5, null, 0]) assert.equal(T.pieceLength(converted, runtime), null, `${runtime} s`);
  assert.equal(T.pieceLength(answered(null, { targetKbps: 14_360, reasons: 'AudioCodecNotSupported' }), 7200), null, 'ob er das Bild kopiert, ist unbekannt');
  assert.equal(T.pieceLength(null, 30.016), 4);
});

test('Stuecklaenge bei kopiertem Bild: MKV 3 s, sonst mindestens 12 s mit einem Rest, in dem sicher ein Schluesselbild liegt', () => {
  for (const [runtime, length] of [[7200, 3], [901.52, 3], [null, 3], [7201.5, 3], [30.016, 4], [60.1, 3]]) assert.equal(T.pieceLength(copied('mkv'), runtime), length, `MKV, ${runtime} s`);
  for (const [runtime, length] of [[7200, 12], [7199, 12], [901.52, 21], [5400.5, 14], [8, 12], [null, 12]]) assert.equal(T.pieceLength(copied('mov'), runtime), length, `MP4, ${runtime} s`);
  // Von mehreren passenden Laengen die, bei der bis zur Startstelle am wenigsten zu laden ist: bei 901,52 s gehen 21, 22 und 24 s
  for (const [start, length] of [[0, 21], [395, 24], [441, 21], [440, 22], [480, 24]]) assert.equal(T.pieceLength(copied('mov'), 901.52, start), length, `ab ${start} s`);
  assert.equal(T.pieceLength(copied('mkv'), 901.52, 395), 3, 'MKV: gleich, wo es beginnt');
  for (let runtime = 25; runtime < 9000; runtime += 7.31) {
    const length = T.pieceLength(copied('ts'), runtime);
    const rest = runtime % length;
    assert.ok(length >= 12 && length <= 24 && (rest < 0.001 || rest >= 8.5), `${runtime.toFixed(2)} s: Stuecke von ${length} s, Rest ${rest.toFixed(2)} s`);
  }
});

test('Die Stuecklaenge steht in der Adresse, eine Vorgabe des Servers bleibt', () => {
  const url = 'https://s/videos/1/master.m3u8?VideoCodec=h264';
  assert.equal(T.withPieceLength(url, copied('mkv'), 7200), `${url}&SegmentLength=3`);
  assert.equal(T.withPieceLength('https://s/videos/1/master.m3u8', copied('mov'), 7200), 'https://s/videos/1/master.m3u8?SegmentLength=12');
  assert.equal(T.withPieceLength(`${url}#t=1`, copied('mkv'), 7200), `${url}&SegmentLength=3#t=1`);
  assert.equal(T.withPieceLength(`${url}&SegmentLength=6`, copied('mkv'), 7200), `${url}&SegmentLength=6`);
  assert.equal(T.withPieceLength(url, answered(62_960, { targetKbps: 7_360, reasons: 'ContainerBitrateExceedsLimit' }), 7200), url);
  assert.equal(T.withPieceLength('https://s/videos/1/stream?static=true', copied('mkv'), 7200), 'https://s/videos/1/stream?static=true');
});

test('Ungefaehre Stuecke: nur ein kopiertes Bild, dessen Schluesselbilder der Server nicht kennt; ihre Laenge steht in der Adresse', () => {
  const pieces = (source, url = 'https://s/videos/1/master.m3u8?VideoCodec=h264') => T.loosePieces(T.withPieceLength(url, source, 7200), source);
  assert.equal(pieces(copied('mov')), 12);
  assert.equal(pieces(copied('ts'), 'https://s/videos/1/master.m3u8?segmentLength=6'), 6, 'die Vorgabe des Servers');
  assert.equal(pieces(copied('mkv')), 0, 'MKV: die Liste stimmt');
  assert.equal(pieces({ ...answered(62_960, { targetKbps: 7_360, reasons: 'ContainerBitrateExceedsLimit' }), Container: 'mov' }), 0, 'neu kodiert: die Liste stimmt');
  assert.equal(T.loosePieces('https://s/videos/1/master.m3u8', copied('mov')), 0, 'Laenge unbekannt: mpv springt wie sonst');
});

let c;
test.before(async () => {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  c = new JellyfinClient({ baseUrl: `http://127.0.0.1:${server.address().port}`, deviceId: 'dev-rules' });
  await c.authenticateByName('demo', 'demo');
});
test.after(() => server.close());

test('Gegen den Testserver: die Grenzen stehen als Pflicht im Geraeteprofil, und seine Antwort haelt sie ein', async () => {
  const movie = [...items.values()].find((i) => i.Name === 'Aurora Protocol'); // 4K, 52 Mbit/s
  const ask = async (limits) =>
    (await c.getPlaybackInfo(movie.Id, { deviceProfile: buildDeviceProfile({ maxBitrate: 8_000_000, maxHeight: limits?.height, maxFramerate: limits?.framerate }), startTicks: 0, maxBitrate: 8_000_000 })).MediaSources[0];
  const first = await ask(null);
  assert.deepEqual(state.log.at(-1).codecProfiles, [], 'ohne Grenzen keine Bedingungen');
  assert.match(first.TranscodingUrl, /TranscodeReasons=AudioCodecNotSupported,ContainerBitrateExceedsLimit/);
  assert.match(first.TranscodingUrl, /[?&]VideoBitrate=7360000&AudioBitrate=640000(&|$)/, 'zuerst der Ton, das Bild bekommt den Rest');
  const [limits, ...more] = T.alternatives(first);
  assert.deepEqual([limits, more], [{ height: 1080, framerate: null }, []], 'die Bildspur allein liegt ueber der Grenze: weniger Ton hilft nicht');
  assert.match((await ask(limits)).TranscodingUrl, /[?&]MaxHeight=1080(&|$)/);
  assert.deepEqual(state.log.at(-1).codecProfiles, [{ Type: 'Video', Conditions: [{ Condition: 'LessThanEqual', Property: 'Height', Value: '1080', IsRequired: true }] }]);
  assert.deepEqual(buildDeviceProfile({ maxHeight: 1080, maxFramerate: 30 }).CodecProfiles[0].Conditions.map((x) => [x.Property, x.Value]), [['Height', '1080'], ['VideoFramerate', '30']]);
  assert.deepEqual(buildDeviceProfile({ maxAudioBitrate: 448_000 }).CodecProfiles, [{ Type: 'VideoAudio', Conditions: [{ Condition: 'LessThanEqual', Property: 'AudioBitrate', Value: '448000', IsRequired: true }] }]);
});

// ---------- Nur der Ton sprengt die Grenze (1.2.116) ----------

/** Eine 4K-Datei mit diesem Bild und Ton am Testserver; ask(limits) stellt die Anfrage der App mit der Grenze des Servers. */
const FILM = [...items.values()].find((i) => i.Name === 'Echoes of Tomorrow');
function film({ video, codec = 'truehd', channels = 8, audio = 4_500_000, total = 18_512_000, out = 8, limit = 11_000_000 }) {
  const src = FILM.MediaSources[0];
  src.Bitrate = total;
  Object.assign(src.MediaStreams.find((s) => s.Type === 'Video'), { BitRate: video, Height: 1608 });
  Object.assign(src.MediaStreams.find((s) => s.Type === 'Audio' && s.Index === 1), { Codec: codec, Channels: channels, BitRate: audio });
  return async (limits) =>
    (
      await c.getPlaybackInfo(FILM.Id, {
        deviceProfile: buildDeviceProfile({ maxBitrate: limit, maxAudioChannels: limits?.audioChannels ?? out, maxHeight: limits?.height, maxFramerate: limits?.framerate, maxAudioBitrate: limits?.audioBitrate }),
        startTicks: 0,
        maxBitrate: limit
      })
    ).MediaSources[0];
}
const split = (source) => {
  const { video, audio } = T.targets(source);
  return [video / 1000, audio / 1000];
};

test('Fall des Nutzers (18,5 Mbit/s, Bild 10,5, Grenze 11): weniger Ton, und der Server kopiert das Bild; vorher kodierte er es neu', async () => {
  const ask = film({ video: 10_500_000 });
  const first = await ask(null);
  assert.deepEqual([split(first), T.copiesVideo(first), T.targets(first).reasons], [[10_360, 640], false, ['AudioCodecNotSupported', 'ContainerBitrateExceedsLimit']], 'wie im Protokoll vom echten Server');
  const [audio, picture] = T.alternatives(first);
  assert.deepEqual([audio, picture], [{ audioBitrate: 448_000, audioChannels: 6 }, { height: 1440, framerate: null }]);
  const second = await ask(audio);
  assert.deepEqual([split(second), T.copiesVideo(second), T.delivers(audio, second)], [[10_552, 448], true, true]);
  assert.equal(T.shownMethod('Transcode', second), 'DirectStream');
  assert.equal(state.log.at(-1).maxBitrate, 11_000_000, 'die Obergrenze der Anfrage bleibt');
  // Ein Server, der die Grenze fuer den Ton nicht beachtet: sie zaehlt nicht
  state.ignoresAudioLimit = true;
  try {
    assert.equal(T.delivers(audio, await ask(audio)), false);
  } finally {
    state.ignoresAudioLimit = false;
  }
});

test('Ton, den der Server uebernehmen koennte (E-AC3 768, AC3 640), und Ausgabe in Stereo', async () => {
  const cases = [
    // [Bild und Ton, erste Antwort, Grenze fuer den Ton, zweite Antwort]
    [{ video: 10_500_000, codec: 'eac3', channels: 6, audio: 768_000 }, [10_232, 768], 448_000, [10_552, 448]],
    [{ video: 10_500_000, codec: 'ac3', channels: 6, audio: 640_000 }, [10_360, 640], 448_000, [10_552, 448]],
    [{ video: 10_500_000, codec: 'eac3', channels: 6, audio: 768_000, out: 2 }, [10_232, 768], 448_000, [10_552, 448]], // auch heruntergemischt mit ihrer eigenen Datenrate
    [{ video: 10_700_000, out: 2 }, [10_616, 384], 256_000, [10_744, 256]],
    [{ video: 10_808_000, out: 2 }, [10_616, 384], 192_000, [10_808, 192]]
  ];
  for (const [what, before, audioBitrate, after] of cases) {
    const ask = film(what);
    const first = await ask(null);
    const limits = T.alternatives(first)[0];
    const second = await ask(limits);
    assert.deepEqual([split(first), T.copiesVideo(first), limits, split(second), T.copiesVideo(second)], [before, false, { audioBitrate }, after, true], JSON.stringify(what));
  }
  // Stereo an Kopfhoerern: 384 kbit/s, das Bild passt von sich aus
  assert.deepEqual(T.alternatives(await film({ video: 10_500_000, out: 2 })(null)), []);
});

test('7.1 ab 512 kbit/s, 5.1 ab 384, darunter Stereo ab 192, sonst ein kleineres Bild: die Grenzen aufs Bit', async () => {
  const first = async (what) => T.alternatives(await film(what)(null));
  const picture = { height: 1440, framerate: null };
  assert.deepEqual(await first({ video: 10_488_000 }), [{ audioBitrate: 512_000 }, picture]);
  assert.deepEqual(await first({ video: 10_488_001 }), [{ audioBitrate: 448_000, audioChannels: 6 }, picture]);
  assert.deepEqual(await first({ video: 10_488_001, channels: 6 }), [{ audioBitrate: 448_000 }, picture]);
  assert.deepEqual(await first({ video: 10_616_000 }), [{ audioBitrate: 384_000, audioChannels: 6 }, picture]);
  assert.deepEqual(await first({ video: 10_616_001 }), [{ audioBitrate: 320_000, audioChannels: 2 }, picture]);
  assert.deepEqual(await first({ video: 10_808_000 }), [{ audioBitrate: 192_000, audioChannels: 2 }, picture]);
  assert.deepEqual(await first({ video: 10_808_001 }), [picture]);
  assert.deepEqual(await first({ video: 10_808_001, out: 2 }), [picture]);
  assert.deepEqual(await first({ video: 10_616_001, codec: 'dts', channels: 2 }), [{ audioBitrate: 320_000 }, picture], 'eine Stereo-Spur braucht auch an acht Kanaelen keine 384');
  assert.deepEqual(await first({ video: 10_990_000 }), [picture]);
  assert.deepEqual(await first({ video: 16_000_000 }), [picture], 'die Bildspur allein liegt ueber der Grenze');
});

test('Passt das Bild nur mit Stereo: der Server mischt herunter und kopiert das Bild, auch bei einer Tonspur, die er uebernehmen koennte', async () => {
  for (const [codec, channels, audio, before] of [['truehd', 8, 4_500_000, [10_360, 640]], ['eac3', 6, 768_000, [10_232, 768]]]) {
    const ask = film({ video: 10_700_000, codec, channels, audio });
    const first = await ask(null);
    const [stereo] = T.alternatives(first);
    assert.deepEqual([split(first), T.targets(first).channels, stereo], [before, 8, { audioBitrate: 256_000, audioChannels: 2 }], codec);
    const second = await ask(stereo);
    assert.deepEqual([split(second), T.targets(second).channels, T.copiesVideo(second), T.delivers(stereo, second)], [[10_744, 256], 2, true, true], codec);
  }
});

test('Quer durch Grenzen und Dateien: weniger Ton nur, wo das Bild danach kopiert wird; Bild und Ton zusammen nie ueber der Grenze', async () => {
  let offered = 0;
  let downmixed = 0;
  for (const limit of [3_000_000, 5_000_000, 8_000_000, 11_000_000, 20_000_000]) {
    for (const over of [-900_000, -600_000, -400_000, -200_000, 100_000]) {
      for (const [codec, channels, audio] of [['truehd', 8, 4_500_000], ['eac3', 6, 1_024_000], ['dts', 2, 1_536_000]]) {
        for (const out of [2, 8]) {
          const what = { video: limit + over, codec, channels, audio, total: limit + 7_000_000, out, limit };
          const ask = film(what);
          const first = await ask(null);
          const limits = T.alternatives(first).find((l) => l.audioBitrate);
          if (!limits) continue;
          offered++;
          const second = await ask(limits);
          const t = T.targets(second);
          const note = JSON.stringify({ ...what, limits });
          assert.ok(T.copiesVideo(second), note);
          assert.ok(t.video + t.audio <= limit && what.video + t.audio <= limit, note);
          const stereo = out === 2 || channels === 2;
          assert.ok(t.audio < T.targets(first).audio && t.audio >= (stereo || limits.audioChannels === 2 ? 192_000 : 384_000), note);
          // Heruntergemischt wird nur Mehrkanal, der sonst zu wenig Platz haette
          assert.equal(limits.audioChannels, stereo ? undefined : t.audio < 384_000 ? 2 : channels > 6 && t.audio < 512_000 ? 6 : undefined, note);
          if (limits.audioChannels) downmixed++;
        }
      }
    }
  }
  assert.ok(offered >= 20 && downmixed >= 5, `${offered} Faelle mit weniger Ton, davon ${downmixed} auf Stereo`);
});

// ---------- Eine Anfrage statt zwei (1.2.120) ----------

/** Die Datei, wie sie der Eintrag nennt, ohne Antwort des Servers. */
const file = ({ video = 10_500_000, codec = 'truehd', channels = 8, audio = 4_500_000, total = 18_512_000, height = 1608, fps = 24 } = {}) => ({
  Bitrate: total,
  MediaStreams: [
    { Index: 0, Type: 'Video', Codec: 'hevc', Height: height, RealFrameRate: fps, BitRate: video },
    { Index: 1, Type: 'Audio', Codec: codec, Channels: channels, BitRate: audio }
  ]
});
const foreseen = (what, { ceiling = 11_000_000, channels = 8, audioIndex = 1 } = {}) => T.foreseen(file(what), { ceiling, channels, audioIndex });

test('Vor der ersten Anfrage: weniger Ton, wenn das Bild nur so bleibt; eine Aufloesung, wenn es allein ueber der Grenze liegt', () => {
  assert.deepEqual(foreseen({}), { audioBitrate: 448_000, audioChannels: 6 });
  assert.deepEqual(foreseen({ channels: 6 }), { audioBitrate: 448_000 });
  assert.deepEqual(foreseen({ video: 10_700_000 }), { audioBitrate: 256_000, audioChannels: 2 });
  assert.deepEqual(foreseen({ codec: 'eac3', channels: 6, audio: 768_000 }), { audioBitrate: 448_000 }, 'die Spur passt nicht: kleiner als AAC');
  assert.deepEqual(foreseen({ video: 11_000_001, height: 2160 }), { height: 1440, framerate: null });
  assert.deepEqual(foreseen({ video: 50_000_000, height: 2160, fps: 60 }, { ceiling: 8_000_000 }), { height: 1080, framerate: 30 });
  assert.equal(foreseen({ video: 12_000_000, height: 1080 }, { ceiling: 8_000_000 }), null, 'schon klein genug');
});

test('Vor der ersten Anfrage nichts, wenn das Bild von sich aus bleibt, die Datei passt oder eine Angabe fehlt', () => {
  assert.equal(foreseen({ total: 11_000_000 }), null, 'die Datei liegt nicht ueber der Grenze');
  assert.equal(foreseen({ video: 10_360_000 }), null, 'neben 640 kbit/s Ton');
  assert.equal(foreseen({}, { channels: 2 }), null, 'neben 384 kbit/s in Stereo');
  assert.equal(foreseen({ video: 10_650_000, codec: 'ac3', channels: 6, audio: 320_000 }), null, 'die Spur passt, wie sie ist: nicht auf Stereo mischen');
  // Knapp unter der Grenze, zu wenig fuer guten Ton: das Bild kopierte der Server womoeglich trotzdem (Mono), also nichts Kleineres auf Verdacht
  assert.equal(foreseen({ video: 10_860_000, codec: 'dts', channels: 1 }), null);
  assert.equal(foreseen({ video: null }), null);
  assert.equal(foreseen({ total: null }), null);
  for (const none of [null, undefined, {}]) assert.equal(T.foreseen(none, { ceiling: 1, channels: 8 }), null);
});

/** Die Reihenfolge der App (player.js _prepare): Anfragen, Antwort und Grenzen am Ende. */
async function planned(ask, asked) {
  let n = 1;
  let source = await ask(asked);
  let limits = asked;
  for (const next of T.followUps(asked, source)) {
    const again = await ask(next);
    n++;
    if (!T.delivers(next, again)) continue;
    source = again;
    limits = next;
    break;
  }
  const { audio, channels } = T.targets(source);
  // Ein Grund mehr aendert am Strom nichts; die Kanaele prueft der Test fuer sich
  return { n, limits, audio, channels, url: source.TranscodingUrl.replace(/(TranscodeReasons|TranscodingMaxAudioChannels)=[^&]*/g, '') };
}

test('Quer durch Grenzen und Dateien: mit der Vorhersage dieselbe Antwort wie ohne, mit einer Anfrage', async () => {
  let saved = 0;
  for (const limit of [3_000_000, 5_000_000, 8_000_000, 11_000_000, 20_000_000]) {
    for (const over of [-900_000, -600_000, -500_000, -400_000, -200_000, -100_000, 100_000, 9_000_000]) {
      for (const [codec, channels, audio] of [['truehd', 8, 4_500_000], ['eac3', 6, 1_024_000], ['ac3', 6, 320_000], ['dts', 2, 1_536_000], ['aac', 2, 128_000], ['dts', 1, 768_000]]) {
        for (const out of [2, 8]) {
          const what = { video: limit + over, codec, channels, audio, total: limit + 10_000_000, out, limit };
          const ask = film(what);
          const asked = T.foreseen(FILM.MediaSources[0], { ceiling: limit, channels: out, audioIndex: 1 });
          const [before, now] = [await planned(ask, null), await planned(ask, asked)];
          const note = JSON.stringify({ ...what, asked, before, now });
          assert.equal(now.url, before.url, note);
          // Bei einer kleinen Grenze gibt der Server 7.1 selbst weniger als 512 kbit/s: dann lieber gleich 5.1
          assert.ok(now.channels === before.channels || (now.channels === 6 && channels === 8 && now.audio < 512_000), note);
          assert.ok(now.n <= before.n, note);
          // Zwei bleiben nur in dem schmalen Bereich, in dem erst die Antwort zeigt, ob der Server das Bild kopiert
          if (now.n > 1) assert.ok(over > -192_000 && over <= 0, note);
          saved += before.n - now.n;
        }
      }
    }
  }
  assert.ok(saved >= 200, `${saved} Anfragen gespart`);
});

test('Kommt es anders als vorhergesagt: niedrigere Grenze am Server, Untertitel im Bild, Ton nicht begrenzt', async () => {
  const picture = { height: 1440, framerate: null };
  const less = { audioBitrate: 448_000, audioChannels: 6 };
  // Der Server laesst weniger zu, als die App weiss: noch weniger Ton
  const strict = film({ video: 10_500_000, limit: 10_900_000 });
  assert.deepEqual(await planned(strict, less).then((r) => [r.n, r.limits]), [2, { audioBitrate: 384_000, audioChannels: 6 }]);
  // Umsonst weniger Ton: noch einmal ohne, mit passender Aufloesung oder, wenn es keine braucht, ganz ohne Grenzen
  const burned = (source) => ({ ...source, TranscodingUrl: `${source.TranscodingUrl}&SubtitleStreamIndex=5&SubtitleMethod=Encode` });
  const tall = film({ video: 10_500_000 });
  assert.deepEqual(await planned(async (l) => burned(await tall(l)), less).then((r) => [r.n, r.limits]), [2, picture]);
  FILM.MediaSources[0].MediaStreams.find((s) => s.Type === 'Video').Height = 1080;
  assert.deepEqual(await planned(async (l) => burned(await tall(l)), less).then((r) => [r.n, r.limits]), [2, null]);
  state.ignoresAudioLimit = true;
  try {
    // Dieselbe Grenze fragt sie nicht noch einmal an
    assert.deepEqual(await planned(film({ video: 10_500_000 }), less).then((r) => [r.n, r.limits]), [2, picture]);
  } finally {
    state.ignoresAudioLimit = false;
  }
  assert.deepEqual(T.followUps(picture, await film({ video: 16_000_000 })(picture)), [], 'die Aufloesung war schon die richtige');
});
