'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { buildDeviceProfile, resolvePlayback, mpvTrackId, describeMedia, PlaybackError, pickStreams, isMatroska } = require('../src/main/profile');
const AppLanguage = require('../src/shared/app-language');
const { brief } = require('../src/shared/connection-trouble');

const BASE = 'http://srv:8096';

test('Geraeteprofil: alles ausser Listen aus dem Netz ist Direct Play, Text- und Bild-Untertitel werden akzeptiert', () => {
  const p = buildDeviceProfile();
  assert.deepEqual(p.DirectPlayProfiles, [{ Type: 'Video', Container: '-hls,applehttp,dash' }, { Type: 'Audio' }]);
  assert.equal(p.MaxStreamingBitrate, 400_000_000, 'ohne Angabe "keine Grenze" als Zahl (Plan P21; ohne Zahl naehme Jellyfin 8 Mbit/s)');
  assert.ok(p.MaxStaticBitrate >= 1_000_000_000);
  const formats = (method) => p.SubtitleProfiles.filter((s) => s.Method === method).map((s) => s.Format);
  // Als Datei nur, was der Server so schreiben kann; srt vorn: in das erste Format wandelt er alles andere um (SAMI, MicroDVD)
  assert.deepEqual(formats('External'), ['srt', 'subrip', 'ass', 'ssa', 'vtt', 'webvtt']);
  for (const f of [...formats('External'), 'sami', 'microdvd', 'pgssub', 'dvdsub', 'dvbsub']) assert.ok(formats('Embed').includes(f), f);
  assert.ok(p.TranscodingProfiles.some((t) => t.Protocol === 'hls' && /hevc/.test(t.VideoCodec)));
});

test('Geraeteprofil: die Obergrenze der Anfrage wird uebernommen; Dateien, die unveraendert laufen, sind nie enger begrenzt', () => {
  assert.equal(buildDeviceProfile({ maxBitrate: 20_000_000 }).MaxStreamingBitrate, 20_000_000);
  const open = buildDeviceProfile({ maxBitrate: 1_073_741_823 });
  assert.equal(open.MaxStreamingBitrate, 1_073_741_823);
  assert.ok(open.MaxStaticBitrate >= open.MaxStreamingBitrate);
  for (const bad of [0, -1, 'x', null]) assert.equal(buildDeviceProfile({ maxBitrate: bad }).MaxStreamingBitrate, 400_000_000, `Wert ${bad}`);
});

test('Adresse des Stroms und der Untertitel: das Token (ApiKey, aeltere: api_key) faellt heraus, alles andere bleibt Zeichen fuer Zeichen (Plan Q5)', () => {
  const info = {
    PlaySessionId: 'ps1',
    MediaSources: [
      {
        Id: 'abc',
        SupportsDirectPlay: false,
        SupportsDirectStream: false,
        TranscodingUrl: '/videos/abc/master.m3u8?MediaSourceId=abc&VideoCodec=hevc,h264&ApiKey=geheim123&TranscodeReasons=ContainerBitrateExceedsLimit',
        MediaStreams: [{ Index: 3, Type: 'Subtitle', Codec: 'srt', DeliveryMethod: 'External', DeliveryUrl: '/Videos/abc/abc/Subtitles/3/0/Stream.srt?api_key=geheim123' }]
      }
    ]
  };
  const r = resolvePlayback({ info, base: BASE, itemId: 'abc', deviceId: 'd' });
  assert.equal(r.url, `${BASE}/videos/abc/master.m3u8?MediaSourceId=abc&VideoCodec=hevc,h264&TranscodeReasons=ContainerBitrateExceedsLimit`);
  assert.equal(r.externalSubtitles[0].url, `${BASE}/Videos/abc/abc/Subtitles/3/0/Stream.srt`);
  assert.ok(!JSON.stringify([r.url, r.externalSubtitles]).includes('geheim123'));
});

const source = (over = {}) => ({
  Id: 'abc',
  ETag: 'etag1',
  Container: 'mkv',
  SupportsDirectPlay: true,
  SupportsDirectStream: true,
  MediaStreams: [
    { Index: 0, Type: 'Video', Codec: 'hevc', Width: 3840, Height: 2160, VideoRangeType: 'DOVIWithHDR10', DvProfile: 8, BitDepth: 10 },
    { Index: 1, Type: 'Audio', Codec: 'truehd', Profile: 'Dolby TrueHD + Dolby Atmos', Channels: 8, Language: 'eng', IsDefault: true },
    { Index: 2, Type: 'Audio', Codec: 'ac3', Channels: 6, Language: 'ger' },
    { Index: 3, Type: 'Subtitle', Codec: 'subrip', Language: 'eng' },
    { Index: 4, Type: 'Subtitle', Codec: 'srt', Language: 'ger', IsExternal: true, DeliveryMethod: 'External', DeliveryUrl: '/Videos/x/abc/Subtitles/4/0/Stream.srt' },
    { Index: 5, Type: 'Subtitle', Codec: 'pgssub', Language: 'fra' }
  ],
  ...over
});

test('Direct Play: URL ohne Token, mit static=true', () => {
  const r = resolvePlayback({ info: { MediaSources: [source()], PlaySessionId: 'ps1' }, base: BASE, itemId: 'item1', deviceId: 'dev1' });
  assert.deepEqual([r.method, r.shownMethod], ['DirectPlay', 'DirectPlay']);
  const u = new URL(r.url);
  assert.equal(u.origin + u.pathname, `${BASE}/Videos/item1/stream`);
  assert.equal(u.searchParams.get('static'), 'true');
  assert.equal(u.searchParams.get('mediaSourceId'), 'abc');
  assert.equal(u.searchParams.get('playSessionId'), 'ps1');
  assert.ok(![...u.searchParams.keys()].some((k) => /token|api_key/i.test(k)), 'kein Token in der URL');
});

test('Transcode-Fallback nutzt die TranscodingUrl des Servers', () => {
  const src = source({ SupportsDirectPlay: false, SupportsDirectStream: false, TranscodingUrl: '/videos/item1/master.m3u8?x=1' });
  const r = resolvePlayback({ info: { MediaSources: [src], PlaySessionId: 'p' }, base: BASE, itemId: 'item1', deviceId: 'd' });
  assert.equal(r.method, 'Transcode');
  assert.equal(r.url, `${BASE}/videos/item1/master.m3u8?x=1`);
  assert.equal(r.isTranscode, true);
  assert.equal(r.shownMethod, 'Transcode');
  // Kopiert der Server das Bild und wandelt nur den Ton, steht "Direct Stream" da; Spuren und Meldungen an den Server bleiben die eines Umwandlers
  const streams = [{ Index: 0, Type: 'Video', Codec: 'hevc', BitRate: 10_500_000 }, { Index: 1, Type: 'Audio', Codec: 'truehd', Channels: 8 }];
  const url = '/videos/item1/master.m3u8?VideoBitrate=10552000&AudioBitrate=448000&TranscodeReasons=AudioCodecNotSupported,ContainerBitrateExceedsLimit';
  const kept = resolvePlayback({ info: { MediaSources: [{ ...src, MediaStreams: streams, TranscodingUrl: url }], PlaySessionId: 'p' }, base: BASE, itemId: 'item1', deviceId: 'd' });
  assert.deepEqual([kept.method, kept.shownMethod, kept.isTranscode], ['Transcode', 'DirectStream', true]);
});

test('Ein Strom ausserhalb des angemeldeten Servers laeuft nicht: mpv schickte das Token dorthin', () => {
  const play = (TranscodingUrl, base = BASE) => resolvePlayback({ info: { MediaSources: [source({ SupportsDirectPlay: false, SupportsDirectStream: false, TranscodingUrl })], PlaySessionId: 'p' }, base, itemId: 'i', deviceId: 'd' }).url;
  for (const url of ['http://cdn.example/master.m3u8', 'http://srv:9000/master.m3u8', 'https://srv:8096/master.m3u8', 'http://srv/master.m3u8']) assert.throws(() => play(url), (e) => e instanceof PlaybackError && e.code === 'ForeignStream', url);
  assert.equal(play('http://srv:8096/videos/i/master.m3u8'), `${BASE}/videos/i/master.m3u8`);
  assert.equal(play('https://heim.example:443/jellyfin/master.m3u8', 'https://Heim.example/jellyfin'), 'https://heim.example:443/jellyfin/master.m3u8', 'derselbe Server, anders geschrieben');
});

test('Eine Liste aus dem Netz (.strm auf HLS oder DASH) oeffnet nur der Server: mpv schickte das Token an jede Adresse darin', () => {
  const play = (over, more) => resolvePlayback({ info: { MediaSources: [source(over)], PlaySessionId: 'p' }, base: BASE, itemId: 'i', deviceId: 'd', ...more });
  for (const Container of ['hls', 'HLS', 'hls,applehttp', 'dash']) {
    assert.equal(play({ Container, TranscodingUrl: '/videos/i/master.m3u8' }).url, `${BASE}/videos/i/master.m3u8`, Container);
    assert.throws(() => play({ Container }), (e) => e.code === 'NoCompatibleStream', Container);
    assert.throws(() => play({ Container, SupportsDirectPlay: false }, { allowTranscode: false }), (e) => e.code === 'OnlyTranscoded', Container);
  }
  for (const Container of ['mkv', 'mov,mp4,m4a,3gp,3g2,mj2', 'ts', null, undefined]) assert.equal(play({ Container }).method, 'DirectPlay', String(Container));
});

test('Matroska erkennt die App an dem Behaelter, den der Server nennt, auch in einer Liste von Namen', () => {
  assert.deepEqual(['mkv', 'matroska,webm', 'MKV', 'webm', 'mov,mp4,m4a', 'ts', '', undefined].map((Container) => isMatroska({ Container })), [true, true, true, true, false, false, false, false]);
});

test('Externe Untertitel werden mit absoluter URL geliefert', () => {
  const r = resolvePlayback({ info: { MediaSources: [source()], PlaySessionId: 'p' }, base: BASE, itemId: 'i', deviceId: 'd' });
  assert.equal(r.externalSubtitles.length, 1);
  assert.equal(r.externalSubtitles[0].url, `${BASE}/Videos/x/abc/Subtitles/4/0/Stream.srt`);
  assert.equal(r.externalSubtitles[0].index, 4);
});

test('Externe Untertitel unter fremdem Ursprung bleiben weg: mpv schickt das Token an jede Adresse', () => {
  const urls = (base, ...delivery) => {
    const MediaStreams = delivery.map((DeliveryUrl, i) => ({ Index: i + 1, Type: 'Subtitle', Codec: 'srt', IsExternal: true, DeliveryMethod: 'External', DeliveryUrl }));
    return resolvePlayback({ info: { MediaSources: [source({ MediaStreams })], PlaySessionId: 'p' }, base, itemId: 'i', deviceId: 'd' }).externalSubtitles.map((s) => s.url);
  };
  assert.deepEqual(urls(BASE, 'http://cdn.example/film.srt', 'http://srv:9000/film.srt', 'https://srv:8096/film.srt', '//cdn.example/film.srt', 'http://', '/Videos/i/abc/Subtitles/6/0/Stream.srt'), [`${BASE}//cdn.example/film.srt`, `${BASE}/Videos/i/abc/Subtitles/6/0/Stream.srt`]);
  assert.deepEqual(urls('https://Heim.example/jellyfin', 'https://heim.example:443/jellyfin/film.srt'), ['https://heim.example:443/jellyfin/film.srt'], 'derselbe Server, anders geschrieben');
});

test('Transcode: eingebettete Textuntertitel kommen als Datei vom Server, im Direct Play liest mpv sie selbst', () => {
  const streams = [
    { Index: 3, Type: 'Subtitle', Codec: 'subrip', Language: 'eng', DeliveryMethod: 'External', DeliveryUrl: '/Videos/x/abc/Subtitles/3/0/Stream.srt' },
    { Index: 5, Type: 'Subtitle', Codec: 'pgssub', Language: 'fra', DeliveryMethod: 'Encode' }
  ];
  const direct = resolvePlayback({ info: { MediaSources: [source({ MediaStreams: streams })], PlaySessionId: 'p' }, base: BASE, itemId: 'i', deviceId: 'd' });
  assert.equal(direct.externalSubtitles.length, 0, 'Direct Play: eingebetteter Untertitel steckt in der Datei');
  const tc = resolvePlayback({ info: { MediaSources: [source({ SupportsDirectPlay: false, SupportsDirectStream: false, TranscodingUrl: '/videos/i/master.m3u8', MediaStreams: streams })], PlaySessionId: 'p' }, base: BASE, itemId: 'i', deviceId: 'd' });
  assert.equal(tc.isTranscode, true);
  assert.deepEqual(tc.externalSubtitles.map((s) => s.index), [3], 'Transcode: Textuntertitel per URL, eingebrannte Bildtitel nicht');
});

test('Rueckfall auf Transcode: forceTranscode ignoriert Direct Play, sofern der Server eine TranscodingUrl liefert', () => {
  const src = source({ TranscodingUrl: '/videos/i/master.m3u8?a=1' });
  const normal = resolvePlayback({ info: { MediaSources: [src], PlaySessionId: 'p' }, base: BASE, itemId: 'i', deviceId: 'd' });
  assert.equal(normal.method, 'DirectPlay');
  const forced = resolvePlayback({ info: { MediaSources: [src], PlaySessionId: 'p' }, base: BASE, itemId: 'i', deviceId: 'd', forceTranscode: true });
  assert.equal(forced.method, 'Transcode');
  assert.equal(forced.url, `${BASE}/videos/i/master.m3u8?a=1`);
  assert.throws(() => resolvePlayback({ info: { MediaSources: [source({ SupportsDirectStream: false })], PlaySessionId: 'p' }, base: BASE, itemId: 'i', deviceId: 'd', forceTranscode: true }), PlaybackError);
});

test('Umwandeln verboten: den Umwandler, den der Server trotzdem nennt, nimmt die App nicht, und die Meldung nennt die Einstellung', () => {
  const resolve = (over) => resolvePlayback({ info: { MediaSources: [source({ TranscodingUrl: '/videos/i/master.m3u8', ...over })], PlaySessionId: 'p' }, base: BASE, itemId: 'i', deviceId: 'd', allowTranscode: false });
  assert.equal(resolve().method, 'DirectPlay');
  const refused = () => resolve({ SupportsDirectPlay: false, SupportsDirectStream: false });
  assert.throws(refused, (e) => e instanceof PlaybackError && e.code === 'OnlyTranscoded' && /Einschalten kannst du es unter Einstellungen\u00A0› Netzwerk\.$/.test(e.message));
});

test('Jeder Grund passt in den kurzen Hinweis der Seite, sonst steht dort "Unerwarteter Fehler"', (t) => {
  t.after(() => AppLanguage.set('de'));
  const why = (info, more) => {
    try {
      resolvePlayback({ info, base: BASE, itemId: 'i', deviceId: 'd', ...more });
    } catch (e) {
      return brief(e.message);
    }
  };
  for (const lang of ['de', 'en']) {
    AppLanguage.set(lang);
    for (const ErrorCode of ['NotAllowed', 'NoCompatibleStream', 'RateLimitExceeded']) assert.ok(why({ MediaSources: [], ErrorCode }), `${lang}: ${ErrorCode}`);
    const converted = { MediaSources: [source({ SupportsDirectPlay: false, SupportsDirectStream: false, TranscodingUrl: '/videos/i/master.m3u8' })] };
    assert.ok(why(converted, { allowTranscode: false }), `${lang}: OnlyTranscoded`);
    converted.MediaSources[0].TranscodingUrl = 'http://cdn.example/master.m3u8';
    assert.ok(why(converted), `${lang}: ForeignStream`);
  }
});

test('Geraeteprofil: Transcode liefert hoechstens so viele Kanaele, wie die Ausgabe nutzt (Stereo -> 2)', () => {
  const ch = (p) => p.TranscodingProfiles.find((t) => t.Type === 'Video').MaxAudioChannels;
  assert.equal(ch(buildDeviceProfile()), '8');
  assert.equal(ch(buildDeviceProfile({ maxAudioChannels: 2 })), '2');
  assert.equal(ch(buildDeviceProfile({ maxAudioChannels: 6 })), '6');
  assert.equal(ch(buildDeviceProfile({ maxAudioChannels: 99 })), '8');
  assert.equal(ch(buildDeviceProfile({ maxAudioChannels: 'x' })), '8');
});

test('Keine Quelle -> verstaendlicher Fehler', () => {
  assert.throws(() => resolvePlayback({ info: { MediaSources: [], ErrorCode: 'NotAllowed' }, base: BASE, itemId: 'i', deviceId: 'd' }), (e) => e instanceof PlaybackError && e.code === 'NotAllowed');
});

test('mpv-Spur-IDs: Zaehlung je Typ ab 1, externe Untertitel zaehlen nicht', () => {
  const s = source().MediaStreams;
  assert.equal(mpvTrackId(s, 'Audio', 1), 1);
  assert.equal(mpvTrackId(s, 'Audio', 2), 2);
  assert.equal(mpvTrackId(s, 'Subtitle', 3), 1);
  assert.equal(mpvTrackId(s, 'Subtitle', 5), 2); // Index 4 ist extern
  assert.equal(mpvTrackId(s, 'Subtitle', 4), null);
  assert.equal(mpvTrackId(s, 'Subtitle', -1), null);
  for (const none of [null, undefined]) assert.equal(mpvTrackId(s, 'Audio', none), null);
});

test('mpv-Spur-IDs: Untertitel, die der Server ausblendet, zaehlen mit; Dateien neben dem Film nicht, wo auch immer er sie nummeriert', () => {
  const track = (Type, Index, more) => ({ Type, Index, ...more });
  const beside = { IsExternal: true };
  // 0 Bild, 1 Ton, 2 Deutsch, 3 ausgeblendet, 4 Englisch, 5 ausgeblendet, 6 daneben
  const s = [track('Video', 0), track('Audio', 1), track('Subtitle', 2), track('Subtitle', 4), track('Subtitle', 6, beside)];
  assert.deepEqual([2, 3, 4, 6].map((i) => mpvTrackId(s, 'Subtitle', i)), [1, null, 3, null]);
  assert.deepEqual([undefined, null, -1].map((i) => mpvTrackId(s, 'Subtitle', i)), [null, null, null]);
  assert.equal(mpvTrackId(s, 'Audio', 1), 1);
  // Dateien daneben zuerst: 0 Tondatei, 1 Bild, 2 ausgeblendet, 3 Untertitel, 4 Ton
  const first = [track('Audio', 0, beside), track('Video', 1), track('Subtitle', 3), track('Audio', 4)];
  assert.deepEqual([mpvTrackId(first, 'Audio', 0), mpvTrackId(first, 'Audio', 4), mpvTrackId(first, 'Subtitle', 3)], [null, 1, 2]);
});

test('Medien-Badges: 4K, Dolby Vision, Atmos', () => {
  const m = describeMedia(source({ DefaultAudioStreamIndex: 1 }));
  assert.equal(m.resolution, '4K');
  assert.equal(m.dolbyVision, true);
  assert.match(m.hdr, /Dolby Vision \(P8\) \+ HDR10/);
  assert.deepEqual(m.badges.map((b) => b.text), ['4K', 'Dolby Vision', 'Atmos']);
  assert.equal(m.videoCodec, 'HEVC');
  assert.equal(m.audio.channels, '7.1');
});

test('Beschreibung mit laufender Tonspur (Technik-Info des Players): Codec und Kanaele dieser Spur, sonst die der Standardspur', () => {
  const audio = (index) => {
    const a = describeMedia(source({ DefaultAudioStreamIndex: 1 }), index).audio;
    return `${a.name} ${a.channels}`;
  };
  assert.equal(audio(2), 'Dolby Digital 5.1');
  assert.equal(audio(1), 'Dolby TrueHD 7.1');
  for (const unknown of [undefined, null, -1, 99]) assert.equal(audio(unknown), 'Dolby TrueHD 7.1', `Spur ${unknown}`);
  assert.equal(describeMedia(null, 1).audio, null);
});

test('Medien-Badges: SDR 1080p ohne HDR', () => {
  const m = describeMedia({ MediaStreams: [{ Index: 0, Type: 'Video', Codec: 'h264', Width: 1920, Height: 1080, VideoRangeType: 'SDR' }, { Index: 1, Type: 'Audio', Codec: 'aac', Channels: 2, IsDefault: true }] });
  assert.equal(m.hdr, null);
  assert.deepEqual(m.badges.map((b) => b.text), ['HD']);
});

test('HDR-Varianten werden erkannt', () => {
  const label = (t) => describeMedia({ MediaStreams: [{ Type: 'Video', Codec: 'hevc', Width: 3840, Height: 2160, VideoRangeType: t }] }).hdrLabel;
  assert.equal(label('HDR10'), 'HDR10');
  assert.equal(label('HDR10Plus'), 'HDR10+');
  assert.equal(label('HLG'), 'HLG');
  assert.equal(label('DOVI'), 'Dolby Vision');
  assert.equal(label('DOVIWithHLG'), 'Dolby Vision');
  assert.equal(label('SDR'), null);
});

// ---------- Spurauswahl nach Sprach-Einstellungen ----------
const multi = () => ({
  DefaultAudioStreamIndex: 1,
  DefaultSubtitleStreamIndex: -1,
  MediaStreams: [
    { Index: 0, Type: 'Video', Codec: 'hevc' },
    { Index: 1, Type: 'Audio', Codec: 'truehd', Language: 'eng', Channels: 8, IsDefault: true },
    { Index: 2, Type: 'Audio', Codec: 'ac3', Language: 'ger', Channels: 6 },
    { Index: 3, Type: 'Audio', Codec: 'aac', Language: 'ger', Channels: 2 },
    { Index: 4, Type: 'Subtitle', Codec: 'subrip', Language: 'eng' },
    { Index: 5, Type: 'Subtitle', Codec: 'subrip', Language: 'ger' },
    { Index: 6, Type: 'Subtitle', Codec: 'subrip', Language: 'ger', IsForced: true }
  ]
});

test('Spurauswahl: ohne Vorgaben gilt die Server-Vorgabe', () => {
  assert.deepEqual(pickStreams(multi(), { audioLanguage: 'server', subtitleMode: 'server' }, 'de'), { audioIndex: 1, subtitleIndex: -1 });
  assert.deepEqual(pickStreams(multi(), undefined, 'de'), { audioIndex: 1, subtitleIndex: -1 });
});

test('Spurauswahl: bevorzugte Audiosprache (ISO 639-1 gegen ISO 639-2), bei mehreren die mit mehr Kanaelen', () => {
  assert.equal(pickStreams(multi(), { audioLanguage: 'de' }, 'de').audioIndex, 2);
  assert.equal(pickStreams(multi(), { audioLanguage: 'en' }, 'de').audioIndex, 1);
  assert.equal(pickStreams(multi(), { audioLanguage: 'fr' }, 'de').audioIndex, 1, 'ohne passende Spur bleibt die Server-Vorgabe');
});

test('Spurauswahl: Untertitel-Modi', () => {
  const p = (subtitleMode, extra = {}) => pickStreams(multi(), { audioLanguage: 'server', subtitleMode, subtitleLanguage: 'de', ...extra }, 'en');
  assert.equal(p('off').subtitleIndex, -1);
  assert.equal(p('forced').subtitleIndex, 6);
  assert.equal(p('always').subtitleIndex, 5, 'volle Untertitel vor erzwungenen');
  assert.equal(p('smart').subtitleIndex, 5, 'Ton ist Englisch, Untertitel Deutsch -> voll');
  assert.equal(pickStreams(multi(), { audioLanguage: 'de', subtitleMode: 'smart', subtitleLanguage: 'de' }, 'en').subtitleIndex, 6, 'Ton ist schon Deutsch -> nur erzwungene');
  assert.equal(p('always', { subtitleLanguage: 'fr' }).subtitleIndex, -1, 'keine passende Sprache');
  assert.equal(pickStreams(multi(), { subtitleMode: 'always', subtitleLanguage: 'server' }, 'de').subtitleIndex, 5, 'Sprache der App als Vorgabe');
});

test('Spurauswahl: Hoerfilmfassung, Kommentar und Untertitel fuer Hoergeschaedigte stehen hinten an', () => {
  const streams = [
    { Index: 1, Type: 'Audio', Language: 'eng', Channels: 6, IsDefault: true },
    { Index: 2, Type: 'Audio', Language: 'ger', Channels: 6, Title: 'Hörfilmfassung' },
    { Index: 3, Type: 'Audio', Language: 'ger', Channels: 6, Title: 'Regiekommentar' },
    { Index: 4, Type: 'Audio', Language: 'ger', Channels: 2 },
    { Index: 5, Type: 'Subtitle', Language: 'ger', IsHearingImpaired: true },
    { Index: 6, Type: 'Subtitle', Language: 'ger', Title: 'Deutsch (SDH)' },
    { Index: 7, Type: 'Subtitle', Language: 'ger' }
  ];
  const pick = (MediaStreams) => pickStreams({ DefaultAudioStreamIndex: 1, MediaStreams }, { audioLanguage: 'de', subtitleMode: 'always' }, 'de');
  assert.deepEqual(pick(streams), { audioIndex: 4, subtitleIndex: 7 }, 'die Hauptspur, auch mit weniger Kanaelen; volle Untertitel');
  assert.deepEqual(pick(streams.filter((s) => s.Index !== 4 && s.Index !== 7)), { audioIndex: 2, subtitleIndex: 5 }, 'gibt es nichts anderes in der Sprache, bleibt sie');
});