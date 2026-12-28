#!/usr/bin/env node
'use strict';

/**
 * Lokaler Mock eines Jellyfin-Servers fuer Entwicklung und Tests.
 * Start: node tools/mock-server.js [port]     Zugang: Benutzer "demo", Passwort "demo"
 * Bilder werden als SVG erzeugt, Videodaten gibt es nicht (der Mock liefert nur API-Antworten).
 */

const http = require('node:http');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

// Optionales Testvideo (z. B. mit mpv erzeugt, siehe README); ohne Datei liefert der Mock nur API-Antworten.
const VIDEO = process.env.MOCK_VIDEO || path.join(__dirname, 'sample', 'test.mkv');

const PORT = Number(process.argv[2] ?? process.env.PORT ?? 8097);
const TOKEN = 'mock-token-0123456789abcdef';
const USER = { Id: 'a1b2c3d4e5f60718293a4b5c6d7e8f90', Name: 'demo' };
const SERVER_ID = 'f0e1d2c3b4a5968778695a4b3c2d1e0f';
const TICKS = 10_000_000;

const id32 = (s) => crypto.createHash('md5').update(s).digest('hex');
const hue = (s) => parseInt(id32(s).slice(0, 4), 16) % 360;

const MOVIE_DATA = [
  ['Aurora Protocol', 2024, ['Science Fiction', 'Thriller'], '4k-dv'],
  ['The Last Lighthouse', 2023, ['Drama', 'Mystery'], '4k-hdr'],
  ['Neon Harbor', 2022, ['Action', 'Crime'], '4k-hdr'],
  ['Paper Moons', 2021, ['Romance', 'Drama'], 'hd'],
  ['Echoes of Tomorrow', 2024, ['Science Fiction'], '4k-dv'],
  ['Iron Meridian', 2020, ['Action', 'Adventure'], '4k-hdr'],
  ['A Quiet Orbit', 2019, ['Drama'], 'hd'],
  ['The Glass Garden', 2023, ['Fantasy'], '4k-dv'],
  ['Crimson Tide Rising', 2018, ['War', 'Drama'], 'hd'],
  ['Midnight Cartographers', 2022, ['Mystery', 'Adventure'], '4k-hdr'],
  ['Saltwater Hearts', 2017, ['Romance', 'Comedy'], 'hd'],
  ['Velocity', 2024, ['Action', 'Thriller'], '4k-dv'],
  ['Hollow Crown', 2021, ['History', 'Drama'], 'hd'],
  ['Skyline Drifters', 2020, ['Comedy', 'Adventure'], 'hd'],
  ['Ghost in the Orchard', 2016, ['Horror'], 'hd'],
  ['Solar Winds', 2025, ['Science Fiction', 'Adventure'], '4k-dv'],
  ['The Clockmaker’s Daughter', 2015, ['Fantasy', 'Drama'], 'hd'],
  ['Brightwater', 2019, ['Documentary'], '4k-hdr'],
  ['Last Train to Elysium', 2022, ['Thriller', 'Mystery'], '4k-hdr'],
  ['Marble Sky', 2018, ['Drama'], 'hd'],
  ['Wild Frequencies', 2023, ['Music', 'Documentary'], 'hd'],
  ['Operation Daybreak', 2014, ['War', 'Action'], 'hd']
];
const SERIES_DATA = [
  ['Starfall Station', 2023, ['Science Fiction', 'Drama'], 3, 6],
  ['The Winter Archive', 2021, ['Mystery', 'Thriller'], 2, 8],
  ['Harbor Lights', 2019, ['Drama'], 4, 5],
  ['Code of the Wild', 2024, ['Adventure'], 1, 10]
];
const LOREM = 'A tense, beautifully shot story that follows an unlikely group as they uncover a secret hidden for decades. Every choice has a cost, and the closer they get to the truth, the more it threatens everything they know. Featuring stunning visuals, a haunting score and unforgettable performances.';

const people = [
  ['Mara Ellison', 'Actor', 'Captain Reyes'],
  ['Jonas Whitfield', 'Actor', 'Dr. Calder'],
  ['Priya Nandakumar', 'Actor', 'Lena'],
  ['Tomas Berg', 'Actor', 'Marek'],
  ['Elise Fontaine', 'Director', ''],
  ['Daniel Okafor', 'Writer', '']
].map(([Name, Type, Role]) => ({ Id: id32(Name), Name, Type, Role }));

/**
 * Personen der Mediathek (GET /Items?ids=, /Persons, personIds): wie Jellyfin mit Biografie, Lebensdaten (Mitternacht beim Server, in UTC geliefert: der 7. April
 * kommt als "...-04-06T23:00:00Z"), Geburtsort und TMDB-Nummer. "Mara Ellison" ist bei Seerr Person 9202 (verbunden nur ueber diese Nummer) und hat ein Foto;
 * "Jonas Whitfield" hat nichts, bis ein Administrator nachladen laesst (POST /Items/<id>/Refresh); "Elise Fontaine" ist gestorben; "Nadia Gast" spielt nur in einer
 * Folge mit (Gastrolle).
 */
const persons = new Map(
  [
    ['Mara Ellison', { Overview: 'Mara Ellison ist eine Testperson der Mediathek.', PremiereDate: '1980-04-06T23:00:00.0000000Z', ProductionLocations: ['Norwood, London, England, UK'], ProviderIds: { Tmdb: '9202' }, ImageTags: { Primary: 'mara0001' } }],
    ['Jonas Whitfield', { refill: { Overview: 'Vom Server nachgeladen.', PremiereDate: '1975-09-30T23:00:00.0000000Z' } }],
    ['Priya Nandakumar', { Overview: 'Priya Nandakumar spielt Lena.', PremiereDate: '1990-01-14T23:00:00.0000000Z' }],
    ['Tomas Berg', {}],
    ['Elise Fontaine', { Overview: 'Elise Fontaine war Regisseurin.', PremiereDate: '1918-04-06T23:00:00.0000000Z', EndDate: '1996-12-18T23:00:00.0000000Z', ProductionLocations: ['Lyon, Auvergne-Rhône-Alpes, France'] }],
    ['Daniel Okafor', {}],
    ['Nadia Gast', { Overview: 'Gaststar einer einzigen Folge.' }]
  ].map(([Name, extra]) => [id32(Name), { Id: id32(Name), Name, Type: 'Person', ServerId: SERVER_ID, ImageTags: {}, ProviderIds: {}, ...extra }])
);

/** Ein Untertitel als Bild; Jellyfin sagt es mit IsTextSubtitleStream (MediaStream.IsTextFormat). */
const isPicture = (track) => /pgs/i.test(track.Codec);
const subTrack = (track) => ({ Type: 'Subtitle', IsTextSubtitleStream: !isPicture(track), ...track });

function streamsFor(kind) {
  const uhd = kind.startsWith('4k');
  const video = uhd
    ? { Index: 0, Type: 'Video', Codec: 'hevc', Profile: 'Main 10', Width: 3840, Height: 2160, BitDepth: 10, RealFrameRate: 23.976, VideoRange: 'HDR', VideoRangeType: kind === '4k-dv' ? 'DOVIWithHDR10' : 'HDR10', DvProfile: kind === '4k-dv' ? 8 : undefined, BitRate: 48_000_000, DisplayTitle: '4K HEVC Main 10 HDR10', IsDefault: true }
    : { Index: 0, Type: 'Video', Codec: 'h264', Profile: 'High', Width: 1920, Height: 1080, BitDepth: 8, RealFrameRate: 24, VideoRange: 'SDR', VideoRangeType: 'SDR', BitRate: 12_000_000, DisplayTitle: '1080p H264', IsDefault: true };
  const audio = uhd
    ? [
        { Index: 1, Type: 'Audio', Codec: 'truehd', Profile: 'Dolby TrueHD + Dolby Atmos', Language: 'eng', Channels: 8, ChannelLayout: '7.1', BitRate: 4_500_000, SampleRate: 48000, DisplayTitle: 'English - Dolby TrueHD Atmos - 7.1', IsDefault: true },
        { Index: 2, Type: 'Audio', Codec: 'ac3', Language: 'ger', Channels: 6, ChannelLayout: '5.1', BitRate: 640_000, SampleRate: 48000, DisplayTitle: 'Deutsch - Dolby Digital - 5.1' }
      ]
    : [{ Index: 1, Type: 'Audio', Codec: 'aac', Language: 'eng', Channels: 2, ChannelLayout: 'stereo', BitRate: 192_000, SampleRate: 48000, DisplayTitle: 'English - AAC - Stereo', IsDefault: true }];
  const subs = [
    subTrack({ Index: 3, Codec: 'subrip', Language: 'eng', DisplayTitle: 'English - SubRip', IsDefault: false }),
    subTrack({ Index: 4, Codec: 'pgssub', Language: 'ger', DisplayTitle: 'Deutsch - PGSSUB', IsDefault: false }),
    subTrack({ Index: 5, Codec: 'subrip', Language: 'ger', IsForced: true, DisplayTitle: 'Deutsch - Erzwungen - SubRip' })
  ];
  return [video, ...audio, ...subs];
}

/** Externer deutscher SRT-Untertitel (Index 6), wie ihn Jellyfin mit DeliveryUrl ausliefert. */
const extSub = (id) => subTrack({ Index: 6, Codec: 'srt', Language: 'ger', IsExternal: true, DeliveryMethod: 'External', DeliveryUrl: `/Videos/${id}/${id}/Subtitles/6/0/Stream.srt`, DisplayTitle: 'Deutsch - Extern - SRT' });

function srt() {
  const t = (s) => `00:${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')},000`;
  return Array.from({ length: 12 }, (_, i) => `${i + 1}\n${t(i * 5)} --> ${t(i * 5 + 4)}\nExterner Untertitel ${i + 1}: Jellycloud Player\n`).join('\n');
}

/** Derselbe Untertitel als WebVTT: Kopfzeile, Zeiten mit Punkt. */
const vtt = () => `WEBVTT\n\n${srt().replace(/(\d\d),(\d{3})/g, '$1.$2')}`;
/**
 * Format, in dem Jellyfin eine Untertitelspur als Datei liefert (StreamBuilder.GetSubtitleProfile): hat das Geraeteprofil den Codec der Spur mit "External",
 * genau diesen, sonst das erste Textformat, das es so nennt. Die Endung der Adresse ist das Format aus dem Profil (auch "webvtt" oder "subrip").
 */
function subtitleFormat(codec, profile) {
  const formats = (profile?.SubtitleProfiles ?? []).filter((p) => p.Method === 'External' && !/pgs|dvd|dvb|vobsub/i.test(p.Format)).map((p) => p.Format.toLowerCase());
  return formats.includes(codec) ? codec : formats[0] ?? 'srt';
}

function serveVideo(req, res) {
  if (!fs.existsSync(VIDEO)) return send(res, 404, { Message: 'Kein Testvideo vorhanden' });
  const size = fs.statSync(VIDEO).size;
  const range = req.headers.range;
  state.log.push({ at: 'stream', range: range ?? null, hasAuthHeader: /Token="/.test(req.headers.authorization ?? ''), query: req.url.split('?')[1] ?? '' });
  const headers = { 'content-type': 'video/x-matroska', 'accept-ranges': 'bytes', 'cache-control': 'no-store' };
  const m = range && /bytes=(\d*)-(\d*)/.exec(range);
  if (m) {
    const start = m[1] ? Number(m[1]) : 0;
    const end = m[2] ? Math.min(Number(m[2]), size - 1) : size - 1;
    res.writeHead(206, { ...headers, 'content-range': `bytes ${start}-${end}/${size}`, 'content-length': end - start + 1 });
    fs.createReadStream(VIDEO, { start, end }).pipe(res);
  } else {
    res.writeHead(200, { ...headers, 'content-length': size });
    fs.createReadStream(VIDEO).pipe(res);
  }
}

// delays: kuenstliche Antwortzeiten in ms (Tests fuer langsame Server): { stopped, playbackInfo, items, logout, tasks }; dazu wie beim Apple-Testserver
//   lists (alle Listen: /Items, Neu, Weiterschauen, Als Naechstes), images, auth (Anmeldung mit Passwort), subtitles (Dateien mit Untertiteln), gesetzt
//   ueber POST /__debug/delay in Sekunden
// bytes: gesendete JSON-Antworten (items = Listen von /Items), fuer Leistungsmessungen
// limits: Verbindungsart und Bitratengrenzen wie bei einem echten Server (bit/s): local = Client liegt im LAN (dann gilt keine Grenze),
// user/server = Fern-Grenze der Benutzer-Richtlinie bzw. serverweit (die des Kontos zuerst), serverForbidden = /System/Configuration nur fuer
// Administratoren, endpointMissing = /System/Endpoint fehlt, meMissing = /Users/Me scheitert (Grenze nicht lesbar)
// faults: gestellte Fehler je Art (FAULT_KINDS): { how: '500'|'invalid'|'empty'|'none'|'drop', left: Zahl oder null = bis abgeschaltet } (POST /__debug/fault)
// qc: Quick Connect wie beim Apple-Testserver (POST /__debug/quickconnect): hold = Bestaetigung zurueckhalten, gone = Code abgelaufen (404),
//   disabled = am Server aus, authorized = von einem anderen Geraet bestaetigt (POST /QuickConnect/Authorize), started = Zeit von Initiate
// remote: gestellte Wiedergaben anderer Geraete (POST /__debug/session), fuer "Auf diesem Geraet fortsetzen"
// lastPlayed: Zeit der letzten gemeldeten Stelle je Eintrag (UserData.LastPlayedDate wie bei Jellyfin)
// variants: Film aus zwei Teilen und Fassungen wie beim Apple-Testserver (POST /__debug/variants?on=1, MOCK_VARIANTS=1; Plan-Apple-B114 P4), dazu Spuren wie in
//   echten Dateien (FILES). Nur dann merkt sich der Server auch, welche Spuren liefen (tracks: Kennung -> { audio, subtitle }). perVersion: Stelle und Spuren
//   merkt er sich je Fassung wie Jellyfin ab 12 (&jellyfin=12), sonst je Titel wie bis 10.11. beside: Untertiteldateien, die spaeter neben eine Fassung kamen
//   (POST /__debug/beside, Kennung der Fassung -> Sprachen): alle Nummern dahinter ruecken nach, die gemerkten (tracks) nicht, so gemessen an Jellyfin 12.4
// downHosts: ausgefallene Adressen (Host-Kopf "Name:Port", POST /__debug/down); mockSockets: offene Verbindungen, damit ein Ausfall auch sie trennt
const downHosts = new Set();
const mockSockets = new Set();
// silentHosts: Adressen, die schweigen, wie ein Server, der erst aufwacht (Host-Kopf -> { gate, ms }, POST /__debug/silent)
const silentHosts = new Map();
/** Laesst eine schweigende Adresse wieder sprechen (ohne Angabe alle): wer dort wartet, bekommt jetzt seine Antwort. */
function endSilence(host) {
  for (const h of host ? [host] : [...silentHosts.keys()]) {
    silentHosts.get(h)?.gate.release();
    silentHosts.delete(h);
  }
}
// redirects: Adressen, die umleiten wie ein Proxy davor (Host-Kopf -> { to, status }, POST /__debug/redirect), etwa von http auf https; beim Server kommt die
//   Anfrage dann nicht an. serverIds: Adressen, unter denen ein anderer Jellyfin antwortet (Host-Kopf -> Kennung, POST /__debug/server), sonst SERVER_ID
const redirects = new Map();
const serverIds = new Map();
const hostOf = (req) => String(req.headers.host ?? '').toLowerCase();
const serverIdOf = (req) => serverIds.get(hostOf(req)) ?? SERVER_ID;
// tokens: gueltige Anmeldungen je Server (Kennung -> Token). Wie bei Jellyfin kennt ein anderer Server (serverIds) die des ersten nicht (401), und nach
//   POST /__debug/expire gilt keine mehr: die naechste Anmeldung bekommt ein neues Token, das alte bleibt ungueltig (bis reset, danach gilt TOKEN wieder)
const tokens = new Map([[SERVER_ID, new Set([TOKEN])]]);
let logins = 0;
const tokensOf = (req) => tokens.get(serverIdOf(req)) ?? tokens.set(serverIdOf(req), new Set()).get(serverIdOf(req));
const tokenOf = (req) => /Token="([^"]*)"/.exec(req.headers.authorization ?? '')?.[1] ?? req.headers['x-emby-token'];
const deviceOf = (req) => /DeviceId="([^"]*)"/.exec(req.headers.authorization ?? '')?.[1] ?? null;
// providerBackup: urspruengliche ProviderIds der Titel, denen POST /__debug/provider eine TMDB-Nummer gegeben hat; jeder Reset stellt sie wieder her
const providerBackup = new Map();
// imageRev: Stand der Bilder (POST /__debug/images, Apple 118.1); 0 = wie gebaut, sonst hat jedes Bild ein neues Tag und andere Farben
// resumeReads: Abfragen von "Weiterschauen" seit dem Start (die Startseite liest es bei jedem Laden; Szenario live-refresh)
// latestParts: "Neueste" nennt die neueste Serie als neue Staffel und die zweite als neue Folge, wie Jellyfin 12.4 (POST /__debug/latest?parts=1)
// extraViews: weitere Bibliotheken hinter den beiden festen, von Szenarien oder setCollections gesetzt
// ignoresAudioLimit: PlaybackInfo beachtet eine Grenze fuer den Ton im Geraeteprofil nicht (fremder oder aelterer Server; Szenario playback-remote)
const state = { ignoresAudioLimit: false, played: new Set(), fav: new Set(), progress: new Map(), lastPlayed: new Map(), variants: !!process.env.MOCK_VARIANTS, perVersion: false, tracks: new Map(), beside: new Map(), log: [], qcPolls: 0, delays: { stopped: 0, playbackInfo: 0, items: 0, logout: 0, tasks: 0, lists: 0, images: 0, auth: 0, subtitles: 0, collections: 0 }, bytes: { total: 0, items: 0 }, limits: { local: true, user: 0, server: 0, convert: true, serverForbidden: false, endpointMissing: false, meMissing: false }, admin: false, faults: {}, qc: { hold: false, gone: false, disabled: false, authorized: false, started: 0 }, remote: [], extraViews: [], imageRev: 0, resumeReads: 0, latestParts: false };

/** Toncodecs, die Jellyfin 12.4 in HLS-Stuecken zulaesst (StreamBuilder.cs _supportedHlsAudioCodecsTs, _supportedHlsAudioCodecsMp4). */
const HLS_AUDIO = { ts: ['aac', 'ac3', 'eac3', 'mp3'], mp4: ['aac', 'ac3', 'eac3', 'mp3', 'alac', 'flac', 'opus', 'dts', 'truehd'] };
/** Datenrate fuer gewandelten Ton (GetDefaultAudioBitrate; die Zielcodecs der App sind alle verlustbehaftet) und ihre Obergrenze je Gesamtrate, bit/s. */
const defaultAudioBitrate = (codec, channels) => (!['aac', 'mp3', 'ac3', 'eac3'].includes(codec) ? 192_000 : channels >= 6 ? 640_000 : channels >= 2 ? 384_000 : 128_000);
const AUDIO_CAPS = [[640_000, 128_000], [2_000_000, 384_000], [3_000_000, 448_000], [4_000_000, 640_000], [5_000_000, 768_000], [10_000_000, 1_536_000], [15_000_000, 2_304_000], [20_000_000, 3_584_000]];
const audioCap = (total) => AUDIO_CAPS.find(([upTo]) => total <= upTo)?.[1] ?? 7_168_000;

/**
 * Adresse des Umwandlers wie bei Jellyfin 12.4 (StreamBuilder.cs BuildStreamVideoItem, GetAudioBitrate; StreamInfo.cs ToUrl): Die Obergrenze wird aufgeteilt,
 * zuerst der Ton (ist ihr Codec erlaubt, die eigene Datenrate der Spur, auch wenn sie heruntergemischt wird; sonst die Vorgabe des Zielcodecs; hoechstens die
 * Stufe der Gesamtrate und eine Bedingung "VideoAudio" des Geraeteprofils), das Bild bekommt den Rest. Dazu die Grenzen fuer das Bild, ein Untertitel, der
 * ins Bild kommt, und die Gruende in der Reihenfolge des Servers. b: die Anfrage mit den Spurnummern, die gelten; over: die Datei liegt ueber der Obergrenze.
 */
function transcodingUrl(item, src, b, ceiling, over) {
  const profile = (b.DeviceProfile?.TranscodingProfiles ?? []).find((t) => t.Type === 'Video') ?? {};
  const list = (v) => String(v ?? '').toLowerCase().split(',').filter(Boolean);
  const limitsOf = (type, property) => (b.DeviceProfile?.CodecProfiles ?? []).filter((c) => c.Type === type && !c.Codec).flatMap((c) => c.Conditions ?? []).filter((c) => c.Property === property).map((c) => Number(c.Value));
  const videoCodecs = list(profile.VideoCodec);
  const audioCodecs = list(profile.AudioCodec).filter((c) => (HLS_AUDIO[profile.Container] ?? HLS_AUDIO.ts).includes(c));
  const video = src.MediaStreams.find((s) => s.Type === 'Video');
  const tracks = src.MediaStreams.filter((s) => s.Type === 'Audio');
  const audio = tracks.find((s) => s.Index === (b.AudioStreamIndex ?? src.DefaultAudioStreamIndex)) ?? tracks[0];
  const maxChannels = Number(profile.MaxAudioChannels) || Infinity;
  const allowed = audioCodecs.includes(audio?.Codec);
  const mixedDown = audio?.Channels > maxChannels;
  const wanted = allowed && audio.BitRate ? audio.BitRate : defaultAudioBitrate(audioCodecs[0], Math.min(audio?.Channels ?? 0, maxChannels));
  const audioLimits = state.ignoresAudioLimit ? [] : limitsOf('VideoAudio', 'AudioBitrate');
  const audioBitrate = Math.min(wanted, audioCap(ceiling), ...audioLimits);
  const burnedIn = src.MediaStreams.find((s) => s.Type === 'Subtitle' && s.Index === b.SubtitleStreamIndex && isPicture(s));
  const reasons = [
    audio?.IsExternal && 'AudioIsExternal',
    burnedIn?.IsExternal && 'SubtitleCodecNotSupported',
    video && videoCodecs.length && !videoCodecs.includes(video.Codec) && 'VideoCodecNotSupported',
    audio && audioCodecs.length && !allowed && 'AudioCodecNotSupported',
    allowed && mixedDown && 'AudioChannelsNotSupported',
    over && 'ContainerBitrateExceedsLimit',
    allowed && audioLimits.some((l) => audio.BitRate > l) && 'AudioBitrateNotSupported'
  ].filter(Boolean);
  const part = (name, value) => (value === undefined || value === null || value === '' ? '' : `&${name}=${value}`);
  return (
    `/videos/${item.Id}/master.m3u8?MediaSourceId=${src.Id}${part('VideoCodec', videoCodecs.join(','))}${part('AudioCodec', audioCodecs.join(','))}${part('AudioStreamIndex', audio?.Index)}${part('SubtitleStreamIndex', burnedIn?.Index)}` +
    `&VideoBitrate=${Math.max(ceiling - audioBitrate, 64_000)}&AudioBitrate=${audioBitrate}${part('MaxFramerate', limitsOf('Video', 'VideoFramerate')[0])}${part('MaxHeight', limitsOf('Video', 'Height')[0])}` +
    `&PlaySessionId=mock-session&ApiKey=${TOKEN}${part('TranscodingMaxAudioChannels', profile.MaxAudioChannels)}${burnedIn ? '&SubtitleMethod=Encode' : ''}${part('TranscodeReasons', reasons.join(','))}`
  );
}

/** Tor fuer "festhalten, bis der Test freigibt" (delay=hold): wait() wartet, solange es zu ist, hoechstens 120 s. */
function makeGate() {
  let open = true;
  const waiters = [];
  return {
    get held() {
      return !open;
    },
    hold() {
      open = false;
    },
    release() {
      open = true;
      for (const w of waiters.splice(0)) w();
    },
    wait(ms = 120000) {
      if (open) return Promise.resolve();
      return new Promise((resolve) => {
        const t = setTimeout(resolve, ms);
        t.unref?.();
        waiters.push(() => {
          clearTimeout(t);
          resolve();
        });
      });
    }
  };
}
const listGate = makeGate();
const episodesGate = makeGate(); // nur die Folgen einer Staffel (POST /__debug/delay?episodes=hold|0)
const favoritesGate = makeGate(); // Favorit setzen (POST /__debug/delay?favorites=hold|0)
const imageGate = makeGate(); // alle Bilder (POST /__debug/delay?images=hold|<s>): "laedt noch" haengt dann nicht an der Zeit des Tests
const writeGate = makeGate(); // alles, was etwas aendert (POST /__debug/delay?writes=hold|0): laeuft es zu Ende, wenn die Seite schon zu ist?
const quickConnectGate = makeGate(); // "schon bestaetigt?" (POST /__debug/delay?quickconnect=hold|0): was gilt, wenn die Antwort nach dem Abbrechen kommt?
const subtitleGate = makeGate(); // Dateien mit Untertiteln (POST /__debug/delay?subtitles=hold|<s>): laeuft der Film ohne sie weiter?
const collectionsGate = makeGate(); // die Kollektionen eines Titels (POST /__debug/delay?collections=hold|<s>): die Seite wartet nicht auf sie
/** Was /__debug/delay festhaelt und freigibt: die ersten kennen auch eine Antwortzeit (state.delays), die uebrigen nur hold und 0. */
const TIMED_GATES = { lists: listGate, images: imageGate, subtitles: subtitleGate, collections: collectionsGate };
const HOLD_GATES = { episodes: episodesGate, favorites: favoritesGate, writes: writeGate, quickconnect: quickConnectGate };
const sleep = (ms) => (ms ? new Promise((r) => setTimeout(r, ms)) : Promise.resolve());

/** Was sich mit /__debug/fault stoeren laesst (dort erklaert). */
const FAULT_KINDS = ['lists', 'latest', 'items', 'images', 'seasons', 'episodes', 'played', 'favorites', 'plan', 'segments', 'parts', 'collections', 'subtitles', 'reports', 'requests'];
/** Naechster gestellter Fehler dieser Art oder null; zaehlt "count" herunter. */
function takeFault(kind) {
  const f = state.faults[kind];
  if (!f) return null;
  if (f.left != null) {
    f.left--;
    if (f.left <= 0) delete state.faults[kind];
  }
  return f.how;
}
/** Antwortet mit dem gestellten Fehler: HTTP-Status, unlesbares JSON, leere Antwort oder abgebrochene Verbindung. */
function sendFault(how, req, res) {
  state.log.push({ at: `fault ${how} ${req.url}` });
  if (how === 'drop') return req.socket.destroy();
  if (how === 'invalid') return send(res, 200, '{"Items": [', 'application/json');
  if (how === 'empty') return send(res, 200, '', 'application/json');
  if (how === 'html') return send(res, 200, '<!doctype html><title>WLAN-Anmeldung</title><p>Bitte anmelden</p>', 'text/html'); // Anmeldeseite eines Netzes (Apple 121.1)
  if (how === 'none') return send(res, 200, { Items: [], TotalRecordCount: 0, StartIndex: 0 }); // gueltige, leere Liste (Staffel ohne Folgen)
  return send(res, Number(how), { Message: `Mock: gestellter Fehler ${how}` });
}
/** Vorspann jeder Liste (Start, Bibliothek): festhalten, verzoegern, gestellter Fehler. Wahr, wenn die Anfrage damit beantwortet ist. */
async function listPrelude(req, res) {
  await listGate.wait();
  await sleep(state.delays.lists);
  const how = takeFault('lists');
  if (how) {
    sendFault(how, req, res);
    return true;
  }
  return false;
}

/** Daten fuer die Verwaltung (state.admin = true schaltet sie frei, sonst antwortet der Mock mit 403): Aufgaben, Sitzungen, Protokoll, Benutzer. */
function freshAdminData() {
  const day = 864e5;
  return {
    tasks: [
      { Id: id32('task-scan'), Name: 'Medienbibliothek durchsuchen', Description: 'Durchsucht die Medienbibliothek nach neuen Dateien.', Category: 'Library', State: 'Idle', IsHidden: false, LastExecutionResult: { StartTimeUtc: new Date(Date.now() - 3 * 3600e3).toISOString(), EndTimeUtc: new Date(Date.now() - 3 * 3600e3 + 95e3).toISOString(), Status: 'Completed' }, Triggers: [{ Type: 'IntervalTrigger', IntervalTicks: 12 * 3600 * TICKS }] },
      { Id: id32('task-images'), Name: 'Bilder extrahieren', Description: 'Extrahiert Kapitelbilder aus Videodateien.', Category: 'Library', State: 'Idle', IsHidden: false, LastExecutionResult: { StartTimeUtc: new Date(Date.now() - day).toISOString(), EndTimeUtc: new Date(Date.now() - day + 41e3).toISOString(), Status: 'Failed' }, Triggers: [] },
      { Id: id32('task-clean'), Name: 'Cache bereinigen', Description: 'Loescht alte Cache-Dateien.', Category: 'Maintenance', State: 'Idle', IsHidden: false, LastExecutionResult: null, Triggers: [{ Type: 'DailyTrigger', TimeOfDayTicks: 3 * 3600 * TICKS }] },
      { Id: id32('task-update'), Name: 'Plugin-Updates', Description: 'Sucht nach Plugin-Updates.', Category: 'Application', State: 'Running', CurrentProgressPercentage: 42.5, IsHidden: false, LastExecutionResult: null, Triggers: [] }
    ],
    sessions: [
      { Id: 'sess-1', UserId: USER.Id, UserName: 'demo', Client: 'Jellycloud', DeviceName: 'Arbeitszimmer-PC', LastActivityDate: new Date().toISOString(), NowPlayingItem: null, PlayState: {} },
      { Id: 'sess-2', UserId: id32('user-lena'), UserName: 'lena', Client: 'Jellyfin Web', DeviceName: 'Wohnzimmer-TV', LastActivityDate: new Date(Date.now() - 20e3).toISOString(), NowPlayingItem: { Id: id32('movie:Neon Harbor'), Name: 'Neon Harbor', Type: 'Movie', RunTimeTicks: 6000 * TICKS }, PlayState: { PositionTicks: 1500 * TICKS, IsPaused: false } },
      { Id: 'sess-3', UserId: id32('user-max'), UserName: 'max', Client: 'Jellyfin Android', DeviceName: 'Pixel 8', LastActivityDate: new Date(Date.now() - 300e3).toISOString(), NowPlayingItem: null, PlayState: {} }
    ],
    activity: [
      { Id: 1, Name: 'lena hat die Wiedergabe von Neon Harbor gestartet', Type: 'VideoPlayback', Date: new Date(Date.now() - 60e3).toISOString(), Severity: 'Info', UserId: id32('user-lena') },
      { Id: 2, Name: 'Authentifizierung von max fehlgeschlagen', ShortOverview: 'IP 10.0.0.12', Type: 'AuthenticationFailed', Date: new Date(Date.now() - 3600e3).toISOString(), Severity: 'Error', UserId: id32('user-max') },
      { Id: 3, Name: 'Aufgabe Medienbibliothek durchsuchen abgeschlossen', Type: 'ScheduledTaskCompleted', Date: new Date(Date.now() - 3 * 3600e3).toISOString(), Severity: 'Info' },
      { Id: 4, Name: 'Plugin-Update verfuegbar', Type: 'PluginUpdateInstalled', Date: new Date(Date.now() - day).toISOString(), Severity: 'Warning' }
    ],
    users: [
      { Id: USER.Id, Name: 'demo', HasPassword: true, LastLoginDate: new Date().toISOString(), LastActivityDate: new Date().toISOString(), Policy: { IsAdministrator: true, IsDisabled: false, EnableMediaPlayback: true } },
      { Id: id32('user-lena'), Name: 'lena', HasPassword: true, LastLoginDate: new Date(Date.now() - day).toISOString(), LastActivityDate: new Date(Date.now() - 20e3).toISOString(), Policy: { IsAdministrator: false, IsDisabled: false, EnableMediaPlayback: true } },
      { Id: id32('user-max'), Name: 'max', HasPassword: false, LastLoginDate: new Date(Date.now() - 9 * day).toISOString(), LastActivityDate: new Date(Date.now() - 300e3).toISOString(), Policy: { IsAdministrator: false, IsDisabled: true, EnableMediaPlayback: true } }
    ],
    refreshes: 0,
    restarts: 0,
    shutdowns: 0,
    deleted: [],
    remoteResults: [
      { Name: 'Mock Treffer Eins', ProductionYear: 2019, SearchProviderName: 'TheMovieDb', ProviderIds: { Tmdb: '101' }, ImageUrl: null, Overview: 'Der erste Treffer.' },
      { Name: 'Mock Treffer Zwei', ProductionYear: 2021, SearchProviderName: 'TheMovieDb', ProviderIds: { Tmdb: '202' }, ImageUrl: null, Overview: 'Der zweite Treffer.' }
    ]
  };
}
state.adminData = null;

/** Wirksame Grenze fuer den Client in bit/s (0 = keine): nur wenn er nicht lokal ist, dann die kleinere von Benutzer und Server. */
/** Wie Jellyfin (MediaInfoHelper.GetMaxBitrate): fuer entfernte Verbindungen die Grenze des Kontos, ohne sie die des Servers. */
function effectiveRemoteLimit() {
  const l = state.limits;
  if (l.local) return 0;
  return l.user > 0 ? l.user : l.server > 0 ? l.server : 0;
}
const items = new Map();
const children = new Map();

function add(item, parentId) {
  items.set(item.Id, item);
  if (parentId) {
    if (!children.has(parentId)) children.set(parentId, []);
    children.get(parentId).push(item.Id);
  }
  return item;
}

const MOVIES_VIEW = add({ Id: id32('view-movies'), Name: 'Filme', Type: 'CollectionFolder', CollectionType: 'movies', ImageTags: {} });
const SHOWS_VIEW = add({ Id: id32('view-shows'), Name: 'Serien', Type: 'CollectionFolder', CollectionType: 'tvshows', ImageTags: {} });

function baseDto(name, year, genres, kind) {
  const id = id32(`${kind}:${name}`);
  return {
    Id: id,
    Name: name,
    ServerId: SERVER_ID,
    ProductionYear: year,
    PremiereDate: `${year}-0${(hue(name) % 9) + 1}-1${hue(name) % 9}T00:00:00.0000000Z`,
    Genres: genres,
    GenreItems: genres.map((g) => ({ Name: g, Id: id32(g) })),
    OfficialRating: ['PG-13', 'R', 'FSK 12', 'FSK 16'][hue(name) % 4],
    CommunityRating: 5.8 + (hue(name) % 36) / 10,
    CriticRating: 55 + (hue(name) % 40),
    Overview: LOREM,
    Taglines: [`Some stories never end. ${name}.`],
    ImageTags: { Primary: id.slice(0, 8) },
    BackdropImageTags: [id.slice(8, 16)],
    PrimaryImageAspectRatio: 0.6667,
    People: people.map((p) => ({ ...p, PrimaryImageTag: undefined })),
    Studios: [{ Name: 'Northlight Pictures' }],
    RemoteTrailers: [{ Url: 'https://example.com/trailer' }]
  };
}

/** Groesse und Datenrate einer Filmdatei. */
const weight = (quality) => (quality === 'hd' ? { Size: 8_500_000_000, Bitrate: 12_000_000 } : { Size: 62_000_000_000, Bitrate: 52_000_000 });

function addMovie([name, year, genres, quality], i) {
  const m = baseDto(name, year, genres, 'movie');
  Object.assign(m, { Type: 'Movie', MediaType: 'Video', RunTimeTicks: (5400 + (hue(name) % 5400)) * TICKS, Container: 'mkv', DateCreated: new Date(Date.now() - i * 864e5).toISOString(), ParentId: MOVIES_VIEW.Id });
  m.MediaStreams = [...streamsFor(quality), extSub(m.Id)];
  m.MediaSources = [{ Id: m.Id, Name: `${name} - ${quality === 'hd' ? '1080p' : '2160p'}`, Container: 'mkv', ...weight(quality), SupportsDirectPlay: true, SupportsDirectStream: true, SupportsTranscoding: true, ETag: m.Id.slice(0, 12), RunTimeTicks: m.RunTimeTicks, DefaultAudioStreamIndex: 1, DefaultSubtitleStreamIndex: -1, MediaStreams: m.MediaStreams }];
  if (i === 0) m.ImageTags.Logo = 'logo0001';
  m.Chapters = Array.from({ length: 8 }, (_, c) => ({ StartPositionTicks: c * 700 * TICKS, Name: `Kapitel ${c + 1}` }));
  add(m, MOVIES_VIEW.Id);
}
MOVIE_DATA.forEach((entry, i) => addMovie(entry, i));
// Bibliotheksfilm mit der TMDB-Nummer von "Mock Arrival" (Seerr-Trend 4242): das Banner ordnet verfuegbare Trend-Titel so ihrem Bibliothekseintrag zu (anyProviderIdEquals)
items.get(id32('movie:Paper Moons')).ProviderIds = { Tmdb: '4242' };
// Abgleich der Suche (P14): "The Glass Garden" gibt es auch bei Seerr (Film 5501 ohne Stand, Seerr kennt die Mediathek noch nicht, dazu eine Serie mit derselben
// Nummer); die Serie "Code of the Wild" ist bei Seerr teilweise verfuegbar (5502, Stand 4, unten bei den Serien)
items.get(id32('movie:The Glass Garden')).ProviderIds = { Tmdb: '5501' };
// Top 10 (P15): diese Filme stehen in den Trendlisten von Seerr (SEERR.trendLists, "Top Film 1" bis "6"); mit Paper Moons (4242) sind es sieben Treffer
['Echoes of Tomorrow', 'Iron Meridian', 'Midnight Cartographers', 'Solar Winds', 'Velocity', 'Hollow Crown'].forEach((name, i) => (items.get(id32(`movie:${name}`)).ProviderIds = { Tmdb: String(8101 + i) }));

/** Fuer Leistungstests: haengt n weitere Filme an (grosse Bibliothek). */
function addMovies(n) {
  const genres = ['Drama', 'Action', 'Comedy', 'Thriller', 'Science Fiction', 'Fantasy'];
  const base = MOVIE_DATA.length;
  for (let k = 0; k < n; k++) addMovie([`Testfilm ${String(k).padStart(5, '0')}`, 1980 + (k % 45), [genres[k % 6], genres[(k + 2) % 6]], ['hd', '4k-hdr', '4k-dv'][k % 3]], base + k);
}

/** Genau n weitere Filme ("Testfilm …", aelter als alle anderen); 0 nimmt sie wieder weg (POST /__debug/movies?count=<n>, auch reset?all=1). */
function setExtraMovies(n) {
  for (const [id, it] of [...items]) if (it.Type === 'Movie' && it.Name.startsWith('Testfilm ')) items.delete(id);
  children.set(MOVIES_VIEW.Id, (children.get(MOVIES_VIEW.Id) ?? []).filter((id) => items.has(id)));
  addMovies(n);
}

const seasonId = (show, n) => id32(`season:${show.Name}:${n}`);
const episodeId = (show, sn, e) => id32(`ep:${show.Name}:${sn}:${e}`);
const addSeason = (show, n, name = `Staffel ${n}`) => add({ Id: seasonId(show, n), Name: name, Type: 'Season', IndexNumber: n, SeriesId: show.Id, SeriesName: show.Name, ImageTags: {}, ParentId: show.Id }, show.Id);
function addEpisode(show, season, e, quality = 'hd') {
  const sn = season.IndexNumber;
  const ep = baseDto(`${show.Name} Episode ${e}`, show.ProductionYear, show.Genres, 'ep');
  Object.assign(ep, { Id: episodeId(show, sn, e), Name: `Episode ${e}: ${['Arrival', 'Fault Lines', 'Silent Signal', 'The Return', 'Undertow', 'Breaking Point', 'Homecoming', 'Afterglow', 'Zero Hour', 'Finale'][(e - 1) % 10]}`, Type: 'Episode', MediaType: 'Video', IndexNumber: e, ParentIndexNumber: sn, SeriesId: show.Id, SeriesName: show.Name, SeasonId: season.Id, SeasonName: season.Name, RunTimeTicks: (2400 + (hue(`${sn}${e}`) % 1200)) * TICKS, Container: 'mkv' });
  ep.ImageTags = { Primary: ep.Id.slice(0, 8) };
  ep.BackdropImageTags = [];
  ep.ParentBackdropItemId = show.Id;
  ep.ParentBackdropImageTags = [show.BackdropImageTags[0]];
  ep.SeriesPrimaryImageTag = show.ImageTags.Primary;
  ep.MediaStreams = [...streamsFor(quality), extSub(ep.Id)];
  ep.MediaSources = [{ Id: ep.Id, Name: ep.Name, Container: 'mkv', Size: 3_000_000_000, Bitrate: 9_000_000, SupportsDirectPlay: true, SupportsDirectStream: true, SupportsTranscoding: true, ETag: ep.Id.slice(0, 12), RunTimeTicks: ep.RunTimeTicks, DefaultAudioStreamIndex: 1, DefaultSubtitleStreamIndex: -1, MediaStreams: ep.MediaStreams }];
  return add(ep, season.Id);
}
SERIES_DATA.forEach(([name, year, genres, seasons, eps], si) => {
  const s = baseDto(name, year, genres, 'series');
  Object.assign(s, { Type: 'Series', Status: si % 2 ? 'Ended' : 'Continuing', DateCreated: new Date(Date.now() - si * 2 * 864e5).toISOString(), ParentId: SHOWS_VIEW.Id, RunTimeTicks: 2700 * TICKS });
  add(s, SHOWS_VIEW.Id);
  for (let sn = 1; sn <= seasons; sn++) {
    const season = addSeason(s, sn);
    for (let e = 1; e <= eps; e++) addEpisode(s, season, e, si === 0 ? '4k-hdr' : 'hd');
  }
});
items.get(id32('ep:Starfall Station:1:2')).People.push({ Id: id32('Nadia Gast'), Name: 'Nadia Gast', Type: 'GuestStar', Role: 'Botschafterin' }); // Gastrolle: nur diese Folge

/**
 * Kollektionen (POST /__debug/collections; ohne sie gibt es keine): "Iron Meridian" liegt in vier, "Brightwater" allein in seiner, "Northlight-Klassiker" hat
 * mehr als zwanzig Titel, auch Serien. view: ob das Konto die Ansicht "Sammlungen" sieht (/UserViews); die Kollektionen eines Titels nennt Jellyfin auch ohne sie.
 */
const COLLECTIONS_VIEW = { Id: id32('view-boxsets'), Name: 'Sammlungen', Type: 'CollectionFolder', CollectionType: 'boxsets', ImageTags: {} };
const COLLECTION_DATA = [
  ['Abenteuer auf See', ['Iron Meridian', 'Crimson Tide Rising', 'Harbor Lights']],
  ['Brightwater', ['Brightwater']],
  ['Meridian-Reihe', ['Solar Winds', 'Iron Meridian', 'Echoes of Tomorrow']],
  ['Nachtfahrten', ['Last Train to Elysium', 'Iron Meridian']],
  ['Northlight-Klassiker', [...MOVIE_DATA, ...SERIES_DATA].map(([name]) => name).filter((name) => name !== 'Brightwater')]
];
function setCollections(on, view = true) {
  for (const id of [COLLECTIONS_VIEW.Id, ...COLLECTION_DATA.map(([name]) => id32(`collection:${name}`))]) {
    items.delete(id);
    children.delete(id);
  }
  state.extraViews = state.extraViews.filter((v) => v !== COLLECTIONS_VIEW);
  if (!on) return;
  add(COLLECTIONS_VIEW);
  if (view) state.extraViews.push(COLLECTIONS_VIEW);
  for (const [name, titles] of COLLECTION_DATA) {
    const { Id, ServerId, Overview, ImageTags, BackdropImageTags } = baseDto(name, 2020, [], 'collection');
    add({ Id, Name: name, ServerId, Overview, ImageTags, BackdropImageTags, Type: 'BoxSet', ParentId: COLLECTIONS_VIEW.Id, ChildCount: titles.length }, COLLECTIONS_VIEW.Id);
    children.set(Id, titles.map((title) => [`movie:${title}`, `series:${title}`].map(id32).find((id) => items.has(id))));
  }
}

// Blurhashes wie bei einem echten Server (ImageBlurHashes). Eine einzige Komponente (6 Zeichen) genuegt: Der Client nimmt daraus die
// Durchschnittsfarbe fuer den Hintergrundton. Die Farbe passt zu den erzeugten Bildern (Verlauf aus hue(...) und hue(...)+50).
const B83 = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~';
const enc83 = (n, len) => {
  let s = '';
  for (let i = 0; i < len; i++) {
    s = B83[n % 83] + s;
    n = Math.floor(n / 83);
  }
  return s;
};
function flatBlurhash(h) {
  const s = 0.7;
  const l = 0.32;
  const a = s * Math.min(l, 1 - l);
  const f = (n) => {
    const k = (n + (((h + 20) % 360) / 30)) % 12;
    return Math.round(255 * (l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1))));
  };
  return `00${enc83((f(0) << 16) | (f(8) << 8) | f(4), 4)}`;
}
for (const it of items.values()) {
  const hash = flatBlurhash(hue(it.SeriesName ?? it.Name ?? ''));
  const hashes = {};
  if (it.ImageTags?.Primary) hashes.Primary = { [it.ImageTags.Primary]: hash };
  const bdTags = [...(it.BackdropImageTags ?? []), ...(it.ParentBackdropImageTags ?? [])];
  if (bdTags.length) hashes.Backdrop = Object.fromEntries(bdTags.map((t) => [t, hash]));
  if (Object.keys(hashes).length) it.ImageBlurHashes = hashes;
}

// Fortschritt vorbelegen, damit "Weiterschauen" und "Als Naechstes" gefuellt sind
const firstMovie = items.get(children.get(MOVIES_VIEW.Id)[0]);
state.progress.set(firstMovie.Id, Math.floor(firstMovie.RunTimeTicks * 0.37));
const thirdMovie = items.get(children.get(MOVIES_VIEW.Id)[2]);
state.progress.set(thirdMovie.Id, Math.floor(thirdMovie.RunTimeTicks * 0.12));
const showA = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'Starfall Station');
const showAEps = [...items.values()].filter((i) => i.Type === 'Episode' && i.SeriesId === showA.Id);
showAEps.slice(0, 3).forEach((e) => state.played.add(e.Id));
state.progress.set(showAEps[3].Id, Math.floor(showAEps[3].RunTimeTicks * 0.5));
state.fav.add(children.get(MOVIES_VIEW.Id)[1]);

// Fassungen, Teile und Spuren (Apple-Testserver Build 109/112, /__debug/variants): "Paper Moons" besteht aus zwei Dateien (PartCount nur am ersten Teil, den
// zweiten nennt /Videos/<Id>/AdditionalParts; er ist ein eigener Eintrag ausserhalb der Listen). "Iron Meridian" und die ersten beiden Folgen von "Harbor
// Lights" haben zwei Fassungen ("4K" und "1080p"; wirklich zwei Dateien: Bild, Datenrate und Spuren sind andere). Dieselbe Spur hat in jeder Datei eine andere
// Nummer, wie in echten Mediatheken; Folge 2 hat kein Englisch, Folge 3 wieder. "Neon Harbor" hat Dateien daneben: Untertitel als Text und als Bild, Spanisch
// als Tondatei. Bei "The Last Lighthouse" blendet die Bibliothek eingebettete Bilduntertitel aus.
const LAYOUTS = { 2: 'stereo', 6: '5.1', 8: '7.1' };
const AUDIO_BITRATES = { truehd: 4_500_000, ac3: 640_000, aac: 192_000 };
const titled = (track) => ({ ...track, DisplayTitle: [track.Title, track.Language, track.Codec, track.IsForced && 'Forced'].filter(Boolean).join(' - ') });
const voice = (Language, Codec, Channels, more) =>
  titled({ Type: 'Audio', Language, Codec, Channels, ChannelLayout: LAYOUTS[Channels], BitRate: AUDIO_BITRATES[Codec], SampleRate: 48000, ...more });
const text = (Language, Codec, more) => titled(subTrack({ Language, Codec, ...more }));
const MAIN = { IsDefault: true };
const FORCED = { IsForced: true };
const BESIDE = { IsExternal: true }; // eine eigene Datei neben dem Film
const HIDDEN = { hidden: true }; // steckt in der Datei, der Server nennt sie nicht

/** Kennung -> Dateien des Titels, die Hauptfassung zuerst. Ohne tracks wie gebaut (more: dazu diese Spuren mit ihrer Nummer). */
const FILES = new Map([
  [id32('movie:Iron Meridian'), [
    { name: '4K' },
    {
      name: '1080p', quality: 'hd',
      tracks: [voice('ger', 'ac3', 6, MAIN), voice('eng', 'aac', 2), text('ger', 'subrip', FORCED), text('eng', 'subrip'), text('ger', 'pgssub')]
    }
  ]],
  [id32('ep:Harbor Lights:1:1'), [
    {
      name: '4K', quality: '4k-hdr',
      tracks: [voice('ger', 'ac3', 6, MAIN), voice('eng', 'ac3', 6), text('ger', 'subrip', FORCED), text('eng', 'subrip'), text('ger', 'subrip')]
    },
    {
      name: '1080p', quality: 'hd',
      tracks: [voice('eng', 'aac', 2, MAIN), voice('ger', 'aac', 2), text('eng', 'subrip'), text('ger', 'subrip'), text('ger', 'subrip', FORCED)]
    }
  ]],
  [id32('ep:Harbor Lights:1:2'), [
    {
      name: '4K', quality: '4k-hdr',
      tracks: [voice('ger', 'aac', 2, { Title: 'Kommentar' }), voice('ger', 'ac3', 6, MAIN), text('ger', 'subrip', FORCED), text('ger', 'subrip')]
    },
    { name: '1080p', quality: 'hd', tracks: [voice('ger', 'aac', 2, MAIN), text('ger', 'subrip'), text('ger', 'subrip', FORCED)] }
  ]],
  [id32('ep:Harbor Lights:1:3'), [{
    quality: 'hd',
    tracks: [
      voice('ger', 'ac3', 6, MAIN), voice('eng', 'aac', 2, { Title: 'Commentary' }), voice('eng', 'ac3', 6),
      text('ger', 'subrip', FORCED), text('eng', 'subrip', { Title: 'SDH', IsHearingImpaired: true }), text('eng', 'subrip'), text('ger', 'subrip')
    ]
  }]],
  [id32('movie:Paper Moons'), [{ more: [{ ...voice('ger', 'ac3', 6), Index: 2 }] }]],
  [id32('movie:Neon Harbor'), [{
    quality: '4k-hdr',
    tracks: [
      text('ger', 'subrip', BESIDE), text('ger', 'pgssub', BESIDE), voice('spa', 'ac3', 6, BESIDE),
      voice('eng', 'truehd', 8, MAIN), voice('ger', 'ac3', 6), text('eng', 'subrip'), text('ger', 'subrip', FORCED)
    ]
  }]],
  [id32('movie:The Last Lighthouse'), [{
    quality: '4k-hdr',
    tracks: [
      voice('eng', 'truehd', 8, MAIN), voice('ger', 'ac3', 6),
      text('ger', 'subrip'), text('ger', 'pgssub', HIDDEN), text('eng', 'subrip'), text('eng', 'pgssub', HIDDEN)
    ]
  }]]
]);
/** Teil 2 von "Paper Moons": dieselben Sprachen in anderer Reihenfolge. */
const PART_2 = {
  quality: 'hd',
  tracks: [voice('ger', 'ac3', 6, MAIN), voice('eng', 'aac', 2), text('ger', 'subrip', FORCED), text('eng', 'subrip'), text('ger', 'pgssub')]
};

/** Alle Spuren einer Datei, gezaehlt wie bei Jellyfin (FFProbeVideoInfo): Dateien daneben zuerst, dann die der Datei. Ausgeblendetes behaelt seine Nummer. */
const numbered = ({ quality, tracks }) =>
  [...tracks.filter((t) => t.IsExternal), streamsFor(quality)[0], ...tracks.filter((t) => !t.IsExternal)].map((t, Index) => ({ ...t, Index }));

/** Dieselben Spuren, nachdem Untertiteldateien in diesen Sprachen daneben gelegt wurden: sie zaehlen zuerst. */
const pushedBack = (tracks, languages) => [
  ...languages.map((lang, Index) => ({ ...text(lang, 'subrip', BESIDE), Index })),
  ...tracks.map((t) => {
    const Index = t.Index + languages.length;
    return { ...t, Index, ...(t.DeliveryUrl && { DeliveryUrl: t.DeliveryUrl.replace(/\/Subtitles\/\d+\//, `/Subtitles/${Index}/`) }) };
  })
];

function mediaSource(item, file, id) {
  const built = item.MediaSources[0];
  const own = file.tracks ? numbered(file).filter((t) => !t.hidden) : [...built.MediaStreams, ...(file.more ?? [])].sort((a, b) => a.Index - b.Index);
  const MediaStreams = pushedBack(own, state.beside.get(id) ?? []);
  const DefaultAudioStreamIndex = MediaStreams.find((t) => t.Type === 'Audio' && t.IsDefault).Index;
  return { ...built, ...(file.tracks && weight(file.quality)), Id: id, Name: file.name ?? built.Name, ETag: id.slice(0, 12), DefaultAudioStreamIndex, MediaStreams };
}

const secondVersionId = (id) => id32(`version2:${id}`);
/** Kennungen aller Fassungen eines Titels, die Hauptfassung zuerst. */
const versionIds = (main) => (FILES.get(main) ?? [{}]).map((_, i) => (i ? secondVersionId(main) : main));
/** Kennung einer Nebenfassung -> die ihres Titels. */
const MAIN_OF = new Map([...FILES.keys()].flatMap((main) => versionIds(main).slice(1).map((id) => [id, main])));
/** Ein Eintrag nach seiner Kennung. Bei Jellyfin ist jede Nebenfassung einer fuer sich, der in keiner Liste steht; ihre Kennung ist auch die ihrer MediaSource. */
function entry(id) {
  const main = state.variants && MAIN_OF.get(id);
  return main ? { ...items.get(main), Id: id, VersionOf: main } : items.get(id);
}
/** Die zuletzt gespielte dieser Fassungen, fuer die ok gilt (VersionPlaybackSelector); sonst undefined. */
const lastPlayedOf = (ids, ok) => ids.filter(ok).sort((a, b) => (state.lastPlayed.get(b) ?? '').localeCompare(state.lastPlayed.get(a) ?? ''))[0];
const inProgress = (id) => state.progress.get(id) > 0;

/**
 * Die Mediendateien eines Eintrags mit der Vorgabe des Servers (MediaSourceManager): die Spurnummern, die er sich zu diesem Eintrag gemerkt hat, nennt er in jeder
 * Fassung, die irgendeine Spur dieser Art mit der Nummer hat. Ab Jellyfin 12 steht vorn die zuletzt begonnene Fassung, bei einer Nebenfassung sie selbst, und
 * die Spuren tragen IsOriginal.
 */
function sourcesOf(item) {
  if (!state.variants || !item.MediaSources) return item.MediaSources;
  const main = item.VersionOf ?? item.Id;
  const ids = versionIds(main);
  let list = (FILES.get(main) ?? [{}]).map((file, i) => mediaSource(item, file, ids[i]));
  const first = state.perVersion && (item.VersionOf ? item.Id : lastPlayedOf(ids, inProgress));
  if (first) list = [...list.filter((s) => s.Id === first), ...list.filter((s) => s.Id !== first)];
  const { audio, subtitle } = state.tracks.get(item.Id) ?? {};
  const has = (s, type, index) => s.MediaStreams.some((t) => t.Type === type && t.Index === index);
  return list.map((s) => ({
    ...s,
    ...(has(s, 'Audio', audio) && { DefaultAudioStreamIndex: audio }),
    ...((subtitle === -1 || has(s, 'Subtitle', subtitle)) && { DefaultSubtitleStreamIndex: subtitle }),
    ...(state.perVersion && { MediaStreams: s.MediaStreams.map((t) => ({ ...t, IsOriginal: false })) })
  }));
}

/** Was in den Dateien steckt, wie mpv es nennt (track-list, ohne Bild): Kennung der Fassung -> Spuren. Ohne Dateien daneben, mit dem, was der Server ausblendet. */
function fileTracks() {
  const named = (t) => ({
    type: t.Type === 'Audio' ? 'audio' : 'sub', codec: isPicture(t) ? 'hdmv_pgs_subtitle' : t.Codec, lang: t.Language, title: t.Title,
    'demux-channel-count': t.Channels, default: !!t.IsDefault, forced: !!t.IsForced
  });
  const inFile = (file) => numbered(file).filter((t) => t.Type !== 'Video' && !t.IsExternal).map(named);
  const all = [...FILES].flatMap(([main, files]) => files.map((file, i) => [versionIds(main)[i], file]));
  return Object.fromEntries(all.filter(([, file]) => file.tracks).map(([id, file]) => [id, inFile(file)]));
}

/** Zeit einer Meldung; zwei im selben Augenblick bleiben in ihrer Reihenfolge. */
let lastStamp = 0;
const stamp = () => new Date((lastStamp = Math.max(Date.now(), lastStamp + 1))).toISOString();

/**
 * Was der Server sich aus einer Meldung der Wiedergabe merkt (SessionManager): beim Start den Zeitpunkt, unterwegs die Spuren und die Stelle, am Ende die Stelle.
 * Bis 10.11 am gemeldeten Eintrag, ab 12 an der gespielten Fassung; dort gilt ein Titel ab 90 % als gesehen, in allen Fassungen, und unter 5 % als nicht
 * angefangen (UserDataManager.UpdatePlayState).
 */
function remember(path, { ItemId, MediaSourceId, PositionTicks, AudioStreamIndex, SubtitleStreamIndex }) {
  const main = MAIN_OF.get(ItemId) ?? ItemId;
  const id = state.perVersion && versionIds(main).includes(MediaSourceId) ? MediaSourceId : ItemId;
  if (path === '/Sessions/Playing') return void state.lastPlayed.set(id, stamp());
  if (path === '/Sessions/Playing/Progress') {
    const ran = state.tracks.get(id) ?? {};
    state.tracks.set(id, { audio: AudioStreamIndex ?? ran.audio, subtitle: SubtitleStreamIndex ?? ran.subtitle });
  }
  if (!PositionTicks) return;
  const share = PositionTicks / (items.get(main)?.RunTimeTicks ?? Infinity);
  if (state.perVersion && share < 0.05) return void state.progress.delete(id);
  if (state.perVersion && share > 0.9) markPlayed(main, true);
  else state.progress.set(id, PositionTicks);
  state.lastPlayed.set(id, stamp());
}

/** Gesehen oder nicht; ab Jellyfin 12 gilt es fuer alle Fassungen des Titels (Video.PropagatePlayedState). */
function markPlayed(id, played) {
  for (const one of state.perVersion ? versionIds(MAIN_OF.get(id) ?? id) : [id]) {
    if (played) state.played.add(one);
    else state.played.delete(one);
    state.progress.delete(one);
  }
}

/** "Als Naechstes" ab Jellyfin 12 (TVSeriesManager.GetPreferredVersion): lief die letzte gesehene Folge in einer Nebenfassung, bleibt es bei der gleichen Namens. */
function inSameVersion(next) {
  if (!state.perVersion) return next;
  const watched = [...items.values()].filter((e) => e.Type === 'Episode' && e.SeriesId === next.SeriesId && state.played.has(e.Id)).at(-1);
  const ran = watched && lastPlayedOf(versionIds(watched.Id), (id) => state.lastPlayed.has(id));
  if (!ran || ran === watched.Id) return next;
  const { Name } = sourcesOf(watched).find((s) => s.Id === ran);
  return entry(sourcesOf(next).find((s) => s.Name === Name)?.Id ?? next.Id);
}

/** Der zweite Teil von "Paper Moons": ein eigener Eintrag (eigene Kennung, Laufzeit, Stelle), angelegt bei der ersten Frage danach. */
const VARIANT_PARTS = 'Paper Moons';
function secondPart(parent) {
  const pid = id32(`part2:${parent.Id}`);
  if (!items.has(pid)) {
    const run = Math.round((parent.RunTimeTicks * 0.6) / TICKS) * TICKS;
    const source = { ...mediaSource(parent, PART_2, pid), RunTimeTicks: run };
    items.set(pid, { ...parent, Id: pid, PartOf: parent.Id, RunTimeTicks: run, MediaStreams: source.MediaStreams, MediaSources: [source] });
  }
  return items.get(pid);
}

/**
 * Staffeln, wie viele Serien sie haben (POST /__debug/seasons), an "Harbor Lights". extras: Staffel 0 "Extras" mit einer Folge, vorn wie bei Jellyfin.
 * missing: fehlende Folgen, wie Jellyfin sie einem Konto mit "Fehlende Episoden anzeigen" nennt (LocationType "Virtual", keine Datei; Missing gibt es nur
 * hier im Testserver): S1E6 und die ganze Staffel 5. "Virtual" steht bei Jellyfin auch an einer Staffel ohne eigenen Ordner, deren Folgen da sind (hier
 * Staffel 4): isMissing=false laesst sie stehen.
 */
function setOddSeasons({ extras = false, missing = false } = {}) {
  const show = items.get(id32('series:Harbor Lights'));
  const gone = (item) => {
    for (const k of ['MediaSources', 'MediaStreams', 'Container']) delete item[k];
    return Object.assign(item, { LocationType: 'Virtual', Missing: true });
  };
  for (const id of [seasonId(show, 0), episodeId(show, 0, 1), episodeId(show, 1, 6), seasonId(show, 5), episodeId(show, 5, 1)]) {
    items.delete(id);
    children.delete(id);
  }
  for (const id of [show.Id, seasonId(show, 1)]) children.set(id, children.get(id).filter((c) => items.has(c)));
  delete items.get(seasonId(show, 4)).LocationType;
  if (extras) {
    addEpisode(show, addSeason(show, 0, 'Extras'), 1);
    children.get(show.Id).sort((a, b) => items.get(a).IndexNumber - items.get(b).IndexNumber);
  }
  if (missing) {
    gone(addEpisode(show, items.get(seasonId(show, 1)), 6));
    gone(addEpisode(show, gone(addSeason(show, 5)), 1));
    items.get(seasonId(show, 4)).LocationType = 'Virtual';
  }
}
/** isMissing=false: nur, was wirklich da ist. */
const withoutMissing = (list, q) => (q.get('isMissing') === 'false' ? list.filter((i) => !i.Missing) : list);

/** Was unter einer Serie, Staffel oder Kollektion liegt, ohne fehlende Folgen; ein Titel ohne Kinder ist er selbst. */
function leavesOf(id) {
  const kids = (children.get(id) ?? []).filter((c) => !items.get(c)?.Missing);
  return kids.length ? kids.flatMap(leavesOf) : [id];
}
/** Gesehen wie bei Jellyfin: eine Serie, Staffel oder Kollektion ist es, wenn alles darin gesehen ist. */
const isPlayed = (item) => leavesOf(item.Id).every((id) => state.played.has(id));

/** Nennt die Anfrage die Mediendateien in ihren Feldern (fields=...,MediaSources,...)? Dann kommen die Eintraege vollstaendig wie beim Einzelabruf. */
const wantsSources = (q) => (q.get('fields') ?? '').split(',').includes('MediaSources');

function decorate(item, { detail = false } = {}) {
  const out = { ...item };
  const played = isPlayed(item);
  const pos = state.progress.get(item.Id) ?? 0;
  out.UserData = { Played: played, IsFavorite: state.fav.has(item.Id), PlaybackPositionTicks: pos, PlayedPercentage: item.RunTimeTicks && pos ? (pos / item.RunTimeTicks) * 100 : 0, PlayCount: played ? 1 : 0 };
  // Ab Jellyfin 12 nennt der Titel auch den Zeitpunkt einer Nebenfassung, die lief (VersionResumeData); ihre Stelle bleibt bei ihr
  const others = state.perVersion && !item.VersionOf ? versionIds(item.Id).slice(1).filter((id) => inProgress(id) || state.played.has(id)) : [];
  const ran = lastPlayedOf([item.Id, ...others], (id) => state.lastPlayed.has(id));
  if (ran) out.UserData.LastPlayedDate = state.lastPlayed.get(ran);
  if (['Series', 'Season', 'BoxSet'].includes(item.Type)) out.UserData.UnplayedItemCount = leavesOf(item.Id).filter((id) => ['Movie', 'Episode'].includes(items.get(id)?.Type) && !state.played.has(id)).length;
  if (state.variants && item.Type === 'Movie' && item.Name === VARIANT_PARTS && !item.PartOf) out.PartCount = 2;
  if (detail && state.variants && item.MediaSources) {
    out.MediaSources = sourcesOf(item);
    out.MediaStreams = out.MediaSources[0].MediaStreams;
  }
  for (const key of ['PartOf', 'VersionOf', 'Missing']) delete out[key];
  // Wie Jellyfin: Breite und Hoehe stehen am Eintrag, die Spuren nur beim Einzelabruf (in Listen verlangt die App sie nicht)
  const video = out.MediaStreams?.find((s) => s.Type === 'Video');
  if (video) Object.assign(out, { Width: video.Width, Height: video.Height });
  if (!detail) {
    delete out.MediaStreams;
    delete out.MediaSources;
    delete out.People;
    delete out.Chapters;
  }
  return out;
}

/** Wie Jellyfin: nur die Bildarten liefern, die der Client mit enableImageTypes verlangt (ohne Angabe alle). */
function limitImages(item, q) {
  const wanted = (q.get('enableImageTypes') ?? '').split(',').filter(Boolean);
  if (!wanted.length || !item.ImageTags) return item;
  const tags = {};
  for (const k of wanted) if (item.ImageTags[k]) tags[k] = item.ImageTags[k];
  const out = { ...item, ImageTags: tags };
  if (!wanted.includes('Backdrop')) out.BackdropImageTags = [];
  return out;
}

/** Was Jellyfin an einer neuen Staffel oder Folge in "Neueste" nicht mitschickt (12.4): Angaben und Bilder der Serie, nur ihr Hintergrund haengt als Parent... daran. */
const SERIES_ONLY = ['ProductionYear', 'OfficialRating', 'CommunityRating', 'CriticRating', 'Genres', 'Overview', 'Taglines'];

/** latestParts: die neueste Serie kommt als ihre letzte Staffel, die zweite als ihre letzte Folge; der Rest bleibt, wie er ist. */
function withNewParts(list) {
  let nth = 0;
  return list.map((s) => {
    if (s.Type !== 'Series' || ++nth > 2) return s;
    const season = items.get(children.get(s.Id).at(-1));
    const part = { ...(nth === 1 ? season : items.get(children.get(season.Id).at(-1))), BackdropImageTags: [], ParentBackdropItemId: s.Id, ParentBackdropImageTags: s.BackdropImageTags, SeriesPrimaryImageTag: s.ImageTags.Primary };
    for (const k of SERIES_ONLY) delete part[k];
    return part;
  });
}

// ---------- Bilder (SVG) ----------
function wrap(text, max) {
  const words = text.split(' ');
  const lines = [];
  let line = '';
  for (const w of words) {
    if ((line + ' ' + w).trim().length > max) {
      lines.push(line);
      line = w;
    } else line = `${line} ${w}`.trim();
  }
  if (line) lines.push(line);
  return lines.slice(0, 4);
}
const esc = (s) => String(s).replace(/[<>&"]/g, (c) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', '"': '&quot;' })[c]);

// Logo als PNG (180 x 60, weisser Balken auf Transparenz) fuer Android: Coil dekodiert die SVG-Bilder des Testservers nicht, ohne dieses Logo
// liesse sich dort nur der Fall "Logo scheitert" pruefen (POST /__debug/logo?png=1 gibt es "Aurora Protocol" mit eigenem Bild-Tag und der Serie
// "Starfall Station", deren Folgen es wie bei Jellyfin als Logo ueber sich nennen)
const LOGO_PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAALQAAAA8CAYAAADPLpCHAAAAAXNSR0IArs4c6QAAAARnQU1BAACxjwv8YQUAAAAJcEhZcwAADsMAAA7DAcdvqGQAAACVSURBVHhe7d0xAQAwDICw+je9/ZVAEw38zAAAAAAAAAAHPQgRNCmCJkXQpAiaFEGTImhSBE2KoEkRNCmCJkXQpAiaFEGTImhSBE2KoEkRNCmCJkXQpAiaFEGTImhSBE2KoEkRNCmCJkXQpAiaFEGTImhSBE2KoEkRNCmCJkXQpAiaFEGTImhSBE3K3hYCAAAAAAAAF3wyIxYRKOEx5QAAAABJRU5ErkJggg==', 'base64');
function setPngLogo(on) {
  items.get(id32('movie:Aurora Protocol')).ImageTags.Logo = on ? 'png00001' : 'logo0001';
  const show = items.get(id32('series:Starfall Station'));
  const put = (item, fields) => { for (const [key, value] of Object.entries(fields)) if (on) item[key] = value; else delete item[key]; };
  put(show.ImageTags, { Logo: 'png00002' });
  for (const it of items.values()) if (it.Type === 'Episode' && it.SeriesId === show.Id) put(it, { ParentLogoItemId: show.Id, ParentLogoImageTag: 'png00002' });
}

function imageSvg(item, type) {
  const h = (hue(item.SeriesName ?? item.Name) + state.imageRev * 137) % 360; // getauschte Bilder (/__debug/images) sehen anders aus
  const h2 = (h + 50) % 360;
  const title = item.Type === 'Episode' ? item.Name : item.Name;
  const dims = { Primary: item.Type === 'Episode' ? [640, 360] : [400, 600], Backdrop: [1920, 1080], Thumb: [640, 360], Logo: [600, 200] }[type] ?? [400, 600];
  const [w, hgt] = dims;
  if (type === 'Logo') {
    return `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${hgt}" viewBox="0 0 ${w} ${hgt}"><text x="0" y="130" font-family="Segoe UI, sans-serif" font-weight="800" font-size="86" letter-spacing="-3" fill="#fff">${esc(item.Name.toUpperCase().slice(0, 14))}</text></svg>`;
  }
  const big = type === 'Backdrop';
  const lines = wrap(title, big ? 26 : w > 500 ? 22 : 14);
  const fs = big ? 84 : w > 500 ? 40 : 44;
  const text = big ? '' : lines.map((l, i) => `<text x="${w / 2}" y="${hgt * 0.62 + i * (fs + 6)}" text-anchor="middle" font-family="Segoe UI, sans-serif" font-weight="800" font-size="${fs}" fill="#fff" fill-opacity=".92">${esc(l)}</text>`).join('');
  return `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${hgt}" viewBox="0 0 ${w} ${hgt}">
<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="hsl(${h} 70% 38%)"/><stop offset="1" stop-color="hsl(${h2} 75% 14%)"/></linearGradient>
<radialGradient id="r" cx=".72" cy=".25" r=".6"><stop offset="0" stop-color="hsl(${h2} 90% 62%)" stop-opacity=".8"/><stop offset="1" stop-color="hsl(${h2} 90% 62%)" stop-opacity="0"/></radialGradient>
<filter id="b"><feGaussianBlur stdDeviation="${big ? 40 : 14}"/></filter></defs>
<rect width="100%" height="100%" fill="url(#g)"/><rect width="100%" height="100%" fill="url(#r)"/>
<circle cx="${w * 0.2}" cy="${hgt * 0.85}" r="${Math.min(w, hgt) * 0.4}" fill="hsl(${h} 80% 55%)" fill-opacity=".35" filter="url(#b)"/>
<path d="M0 ${hgt * 0.78} L${w * 0.22} ${hgt * 0.56} L${w * 0.4} ${hgt * 0.72} L${w * 0.62} ${hgt * 0.5} L${w * 0.82} ${hgt * 0.7} L${w} ${hgt * 0.6} L${w} ${hgt} L0 ${hgt}Z" fill="#000" fill-opacity=".38"/>${text}</svg>`;
}

// ---------- HTTP ----------
const TAG_FIELDS = new Set(['PrimaryImageTag', 'SeriesPrimaryImageTag', 'ParentLogoImageTag', 'ParentThumbImageTag', 'SeriesThumbImageTag']);
const TAG_LISTS = new Set(['BackdropImageTags', 'ParentBackdropImageTags']);
/**
 * Getauschte Bilder (POST /__debug/images, wie der Apple-Testserver fuer 118.1): mit einem Stand der Bilder traegt jedes Bild-Tag in jeder Antwort einen
 * Zusatz, wie bei Jellyfin nach einem neuen Plakat, Logo oder Hintergrund. Die Adresse eines Bildes enthaelt sein Tag: ein neues Tag ist ein neues Bild.
 */
function withImageRev(key, value) {
  if (!state.imageRev || value == null) return value;
  const bump = (tag) => (typeof tag === 'string' && tag ? `${tag}r${state.imageRev}` : tag);
  const plain = typeof value === 'object' && !Array.isArray(value);
  if (key === 'ImageTags' && plain) return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, bump(v)]));
  if (key === 'ImageBlurHashes' && plain) return Object.fromEntries(Object.entries(value).map(([k, m]) => [k, Object.fromEntries(Object.entries(m ?? {}).map(([t, x]) => [bump(t), x]))]));
  if (TAG_LISTS.has(key) && Array.isArray(value)) return value.map(bump);
  if (TAG_FIELDS.has(key)) return bump(value);
  return value;
}
function send(res, status, body, type = 'application/json') {
  const data = typeof body === 'string' || Buffer.isBuffer(body) ? body : JSON.stringify(body, withImageRev);
  res.writeHead(status, { 'content-type': type, 'cache-control': 'no-store' });
  res.end(data);
}
const readBody = (req) =>
  new Promise((resolve) => {
    let b = '';
    req.on('data', (c) => (b += c));
    req.on('end', () => {
      try {
        resolve(b ? JSON.parse(b) : {});
      } catch {
        resolve({});
      }
    });
  });

const authed = (req) => tokensOf(req).has(tokenOf(req));

function authResult(req) {
  const valid = tokensOf(req);
  if (!valid.size) valid.add(`${TOKEN}-${++logins}`);
  return { User: { Id: USER.Id, Name: USER.Name, ServerId: serverIdOf(req) }, AccessToken: valid.has(TOKEN) ? TOKEN : [...valid].at(-1), ServerId: serverIdOf(req) };
}

/**
 * Wie Jellyfin: der Sortiername ohne fuehrenden Artikel ("The Last Lighthouse" steht unter L, "A Quiet Orbit" unter Q), nur auf Verlangen (fields=SortName,
 * Buchstabenfilter der Mediatheken). Die Sortierung des Testservers bleibt beim Namen, damit sich die Reihenfolge der uebrigen Szenarien nicht aendert.
 */
const sortNameOf = (name) => String(name ?? '').replace(/^(the|a|an)\s+/i, '');
const withSortName = (out, q) => ((q.get('fields') ?? '').split(',').includes('SortName') ? { ...out, SortName: sortNameOf(out.Name) } : out);

function listItems(q) {
  // Weitere Teile eines Films stehen wie bei Jellyfin in keiner Liste, nur der erste
  let list = withoutMissing([...items.values()].filter((i) => !['CollectionFolder'].includes(i.Type) && !i.PartOf), q);
  if (q.get('ids')) {
    const ids = q.get('ids').split(',');
    list = ids.map((i) => (state.perVersion ? items.get(i) : entry(i)) ?? persons.get(i)).filter(Boolean); // ab Jellyfin 12 ohne die Nebenfassungen
    return { Items: list.map((i) => withSortName(decorate(i, { detail: true }), q)), TotalRecordCount: list.length };
  }
  const parentId = q.get('parentId');
  if (parentId) {
    const recursive = q.get('recursive') === 'true';
    list = recursive ? list.filter((i) => i.ParentId === parentId || i.SeriesId) : (children.get(parentId) ?? []).map((i) => items.get(i));
    if (recursive) list = list.filter((i) => i.ParentId === parentId);
  }
  const types = q.get('includeItemTypes')?.split(',');
  if (types) list = list.filter((i) => types.includes(i.Type));
  const pids = q.get('personIds')?.split(','); // Titel einer Person (Besetzung, Regie, Gastrollen in Folgen)
  if (pids) list = list.filter((i) => (i.People ?? []).some((x) => pids.includes(x.Id)));
  const pid = q.get('anyProviderIdEquals'); // "tmdb.4242": Anbieter und Nummer, ohne Beachtung der Gross-/Kleinschreibung des Anbieters
  if (pid) {
    const [prov, val] = pid.split('.');
    list = list.filter((i) => Object.entries(i.ProviderIds ?? {}).some(([k, v]) => k.toLowerCase() === prov.toLowerCase() && String(v) === val));
  }
  const term = q.get('searchTerm')?.toLowerCase();
  if (term) list = list.filter((i) => i.Name.toLowerCase().includes(term) || (i.SeriesName ?? '').toLowerCase().includes(term));
  const filters = q.get('filters')?.split(',') ?? [];
  if (filters.includes('IsFavorite')) list = list.filter((i) => state.fav.has(i.Id));
  if (filters.includes('IsUnplayed')) list = list.filter((i) => !isPlayed(i));
  const genres = q.get('genres')?.split('|');
  if (genres) list = list.filter((i) => genres.some((g) => (i.Genres ?? []).includes(g)));
  const sortBy = (q.get('sortBy') ?? 'SortName').split(',')[0];
  const dir = q.get('sortOrder') === 'Descending' ? -1 : 1;
  // Nach dem Jahr (Jahr und Datum) nur in einer Kollektion, sonst bleibt es hier beim Namen, damit sich die Reihenfolge der uebrigen Szenarien nicht aendert
  const byYear = items.get(parentId)?.Type === 'BoxSet' && { ProductionYear: (i) => i.PremiereDate };
  const key = { ...byYear, SortName: (i) => i.Name, DateCreated: (i) => i.DateCreated ?? '', PremiereDate: (i) => i.PremiereDate ?? '', CommunityRating: (i) => i.CommunityRating ?? 0, Runtime: (i) => i.RunTimeTicks ?? 0, Random: () => Math.random() }[sortBy] ?? ((i) => i.Name);
  list.sort((a, b) => (key(a) > key(b) ? 1 : key(a) < key(b) ? -1 : 0) * dir);
  const total = list.length;
  const start = Number(q.get('startIndex') ?? 0);
  const limit = Number(q.get('limit') ?? 0); // ohne Grenze alles, wie Jellyfin (Katalog der Buchstaben und des Zufalls)
  list = list.slice(start, limit ? start + limit : undefined);
  return { Items: list.map((i) => withSortName(decorate(i), q)), TotalRecordCount: total, StartIndex: start };
}

// Serie mit der TMDB-Nummer von "Mock Thrones" (Seerr 1399): daran haengt "Problem melden" bei Serien und Folgen
{
  const show = [...items.values()].find((i) => i.Type === 'Series' && i.Name === 'Starfall Station');
  if (show) show.ProviderIds = { Tmdb: '1399' };
}
items.get(id32('series:Code of the Wild')).ProviderIds = { Tmdb: '5502' }; // Abgleich der Suche (P14): bei Seerr teilweise verfuegbar
items.get(id32('series:Harbor Lights')).ProviderIds = { Tmdb: '8201' }; // Top 10 Serien (P15): mit Starfall Station (1399) zwei Treffer ("Top Serie 1")

// ---------- Mock-Seerr (/api/v1): Anmeldung per Jellyfin-Konto oder API-Schluessel, Suche, Anfragen ----------
const SEERR = {
  sid: 'mock-seerr-sid',
  apiKey: 'mock-seerr-key',
  expired: false, // true: jede Sitzung ist abgelaufen
  statuses: new Map([['movie:4242', 5], ['movie:5151', 2], ['movie:7004', 6], ['tv:2001', 4], ['tv:5502', 4]]), // bereits bekannte Titel: verfuegbar, angefragt bzw. gesperrt (Seerr 3.5.1: 6 gesperrt, 7 geloescht)
  // Anfragen: { id, status (1 wartet, 2 genehmigt, 3 abgelehnt, 4 gescheitert, 5 abgeschlossen), mediaType, mediaId, seasons, readySeasons,
  // deleted, modifiedBy, requestedBy, createdAt, updatedAt, media }; GET /request liefert sie wie Seerr (neueste zuerst, take/skip/filter/sort)
  requests: [],
  // Steuerung wie beim Apple-Testserver (Tools/mock_server.py, Seerr-Port); hier auf demselben Port unter /__debug/...
  permissions: null, // Rechte des Benutzers zur Laufzeit (POST /__debug/permissions?set=<Bits>); null: MOCK_SEERR_PERMISSIONS, sonst 1072
  mode: 'ok', // 'down': jede Anfrage endet mit 503 (POST /__debug/mode?set=ok|down|expired; expired macht alle Sitzungen ungueltig)
  old: !!process.env.MOCK_SEERR_OLD, // aelteres Seerr: /discover/trending uebergeht mediaType und timeWindow und liefert gemischt
  identity: null, // Jellyfin-Kennung, die /auth/me nennt (POST /__debug/identity?jellyfin=...); null: die des Testbenutzers
  userId: null, // Nummer von "demo" bei Seerr (POST /__debug/identity?user=<n>), etwa nach einer Neuinstallation; null: 1
  media: new Map(), // gestellter Stand eines Titels ("movie:<tmdb>" -> Stand), geht allem vor (POST /__debug/media?tmdb=&status=&type=)
  named: new Map(), // gestellter Name, Jahr und Plakat eines Titels der Anfragen ("movie:<tmdb>" -> { title, year, posterPath }; POST /__debug/media?...&title=&year=&poster=)
  requestDelay: 0, // ms, Antwortzeit der Liste der Anfragen (POST /__debug/delay?requests=<s>|hold)
  detailsDelay: 0, // ms, Antwortzeit der Angaben eines Titels, GET /movie|tv/<nummer> (POST /__debug/delay?details=<s>; Knopfreihe der Seerr-Seite, Apple 121.6)
  detailsError: null, // TMDB-Nummer eines Titels, dessen Angaben gerade scheitern (500), solange sie hier steht (Reihe "Meine Anfragen")
  quota: { movie: { limit: 0, days: 7, used: 0 }, tv: { limit: 0, days: 7, used: 0 } }, // Kontingent (limit 0 = unbegrenzt), GET /user/<id>/quota
  counters: { apiRequests: 0, listRequests: 0, tmdbRequests: 0, sessionRequests: 0, logouts: 0, trendRequests: 0 },
  // Probleme melden (POST /issue): Seerr kennt Titel unter einer eigenen Nummer (mediaInfo.id der Detailabfrage); nur diese Titel lassen sich melden (sonst 404 wie bei Seerr).
  mediaIds: new Map([['movie:4242', 42], ['tv:1399', 13]]),
  issues: [],
  issueForbidden: false, // true: das Konto darf keine Probleme melden (403)
  issueDelay: 0, // Antwortzeit auf eine Meldung in ms
  catalog: [
    { id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg', overview: 'Ein Testfilm aus dem Mock-Katalog.' },
    { id: 1399, mediaType: 'tv', name: 'Mock Thrones', firstAirDate: '2011-04-17', posterPath: '/mockposter0002.jpg', overview: 'Eine Testserie.' },
    { id: 4242, mediaType: 'movie', title: 'Mock Arrival', releaseDate: '2016-11-10', posterPath: '/mockposter0003.jpg' },
    { id: 5151, mediaType: 'movie', title: 'Mock Pending Story', releaseDate: '2020-01-01', posterPath: null },
    { id: 9999, mediaType: 'movie', title: 'Mock Quota Exceeded', releaseDate: '2019-05-05', posterPath: '/mockposter0005.jpg' },
    { id: 777, mediaType: 'person', name: 'Mock Person', profilePath: '/mockperson0001.jpg' },
    { id: 2468, mediaType: 'movie', title: 'Dialog Anfrage Film', releaseDate: '2018-03-03', posterPath: '/mockposter0006.jpg', overview: 'Wird im Detailfenster angefragt.' },
    // Serie mit Staffeln: Staffel 1 ist da (Serie teilweise verfuegbar), 2 und 3 lassen sich anfragen (Seite eines Seerr-Titels, Staffelauswahl)
    { id: 2001, mediaType: 'tv', name: 'Wintersignale', firstAirDate: '2025-10-01', posterPath: '/mockposter0007.jpg', overview: 'Eine Serie mit drei Staffeln.' },
    // Abgleich der Suche (P14), siehe die Mediathek oben
    { id: 5501, mediaType: 'movie', title: 'The Glass Garden', releaseDate: '2023-04-01', posterPath: '/glassgarden01.jpg' },
    { id: 5501, mediaType: 'tv', name: 'The Glass Garden: Die Serie', firstAirDate: '2025-01-01', posterPath: '/glassgarden02.jpg' },
    { id: 5502, mediaType: 'tv', name: 'Code of the Wild', firstAirDate: '2024-01-01', posterPath: '/codewild0001.jpg' }
  ],
  // Stand je Staffel bei Seerr (mediaInfo.seasons); angefragte Staffeln kommen dazu aus den Anfragen (mediaInfo.requests)
  seasonStates: new Map([['tv:2001', { 1: 5 }], ['tv:5502', { 1: 5 }]]),
  // Weitere Titel einer Seite: "<art>:<nummer>:recommendations|similar" -> Titel; Filmreihen; Bewertungen (GET /movie/<nummer>/ratingscombined)
  related: new Map([
    ['movie:603:recommendations', [{ id: 7001, mediaType: 'movie', title: 'Trend Film Eins', releaseDate: '2026-02-01', posterPath: '/trendposter0001.jpg' }, { id: 4242, mediaType: 'movie', title: 'Mock Arrival', releaseDate: '2016-11-10', posterPath: '/mockposter0003.jpg' }, { id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection' }, { id: 777, mediaType: 'person', name: 'Mock Person' }]],
    ['movie:603:similar', [{ id: 7002, mediaType: 'movie', title: 'Trend Film Zwei', releaseDate: '2025-11-20', posterPath: '/trendposter0002.jpg' }]]
  ]),
  collections: new Map([[77, { id: 77, name: 'Mock Matrix Reihe', parts: [{ id: 601, mediaType: 'movie', title: 'Mock Matrix', releaseDate: '1999-03-31', posterPath: '/mockposter0008.jpg' }, { id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg' }] }]]),
  ratings: new Map([[603, { rt: { criticsScore: 63 }, imdb: { title: 'Mock Matrix Resurrection', url: 'https://www.imdb.com/title/tt0', criticsScore: 7.8, criticsScoreCount: 54321 } }]]),
  // Trend-Liste (GET /discover/trending?page=n): Filme, Serien und Personen gemischt, zwei Seiten zu je vier Eintraegen. Ein Film steht zweimal drin,
  // Id 4242 ist verfuegbar, 5151 angefragt, 7004 gesperrt (Stand 6: darf nicht erscheinen). trendingError: Seerr antwortet mit 500.
  trendingError: false,
  trendingDelay: 0, // ms: Seerr antwortet auf die Trend-Liste erst nach dieser Zeit (das Banner der Startseite wartet nicht darauf)
  trending: [
    // voteAverage/backdropPath: Bewertung und Hintergrundbild (gut bewertete Titel kommen ins Banner: 7001 und 7003 gut, 7002 zu schlecht, 5151 ohne beides, 4242 gut und in der Bibliothek)
    { id: 7001, mediaType: 'movie', title: 'Trend Film Eins', releaseDate: '2026-02-01', posterPath: '/trendposter0001.jpg', overview: 'Der erste Trend-Film.', voteAverage: 7.94, backdropPath: '/trendbackdrop0001.jpg' },
    { id: 1399, mediaType: 'tv', name: 'Mock Thrones', firstAirDate: '2011-04-17', posterPath: '/mockposter0002.jpg', voteAverage: 9.1, backdropPath: '/mockbackdrop002.jpg' },
    { id: 777, mediaType: 'person', name: 'Mock Person', profilePath: '/mockperson0001.jpg' },
    { id: 4242, mediaType: 'movie', title: 'Mock Arrival', releaseDate: '2016-11-10', posterPath: '/mockposter0003.jpg', voteAverage: 8.1, backdropPath: '/trendbackdrop4242.jpg' },
    { id: 7002, mediaType: 'movie', title: 'Trend Film Zwei', releaseDate: '2025-11-20', posterPath: '/trendposter0002.jpg', voteAverage: 6.4, backdropPath: '/trendbackdrop0002.jpg' },
    { id: 7001, mediaType: 'movie', title: 'Trend Film Eins', releaseDate: '2026-02-01', posterPath: '/trendposter0001.jpg' },
    { id: 5151, mediaType: 'movie', title: 'Mock Pending Story', releaseDate: '2020-01-01', posterPath: null },
    { id: 7004, mediaType: 'movie', title: 'Trend Gesperrt', releaseDate: '2024-04-04', posterPath: '/trendposter0004.jpg', voteAverage: 9.5, backdropPath: '/trendbackdrop0004.jpg' },
    { id: 7003, mediaType: 'movie', title: 'Trend Film Drei', releaseDate: '2026-01-15', posterPath: '/trendposter0003.jpg', voteAverage: 8.2, backdropPath: '/trendbackdrop0003.jpg' }
  ],
  // Zusatzfelder der Detail-Abfragen (GET /movie/{id}, /tv/{id}); Id 9999 antwortet absichtlich mit 500
  details: {
    'movie:603': {
      tagline: 'Zurueck im Mock.', runtime: 148, voteAverage: 7.34, voteCount: 1234, originalTitle: 'Mock Matrix Resurrection', backdropPath: '/mockbackdrop001.jpg',
      genres: [{ id: 1, name: 'Science Fiction' }, { id: 2, name: 'Action' }],
      status: 'Released', originalLanguage: 'en', collection: { id: 77, name: 'Mock Matrix Reihe' },
      productionCompanies: [{ id: 1, name: 'Mock Studios' }], productionCountries: [{ iso_3166_1: 'US', name: 'United States of America' }],
      releases: { results: [{ iso_3166_1: 'US', release_dates: [{ certification: 'R', type: 3 }] }, { iso_3166_1: 'DE', release_dates: [{ certification: '', type: 1 }, { certification: '16', type: 3 }] }] },
      credits: {
        cast: [
          { id: 9101, name: 'Mock Actor Eins', character: 'Neo', profilePath: '/mockprofile001.jpg' },
          { id: 9102, name: 'Mock Actor Zwei', character: 'Trinity', profilePath: null },
          { id: 9103, name: 'Mock Actor Drei', character: 'Morpheus', profilePath: '/mockprofile003.jpg' }
        ],
        crew: [{ id: 9104, name: 'Mock Regisseurin', job: 'Director', department: 'Directing' }, { id: 9105, name: 'Mock Kamera', job: 'Director of Photography', department: 'Camera' }]
      }
    },
    'tv:1399': {
      tagline: 'Der Winter naht.', episodeRunTime: [57], voteAverage: 8.4, numberOfSeasons: 8, numberOfEpisodes: 73, status: 'Ended', backdropPath: '/mockbackdrop002.jpg',
      createdBy: [{ name: 'Mock Erfinder' }, { name: 'Mock Erfinderin' }], genres: [{ id: 3, name: 'Drama' }],
      credits: { cast: [{ id: 9106, name: 'Mock Darsteller', character: 'Held', profilePath: '/mockprofile101.jpg' }], crew: [] }
    },
    'movie:5151': { overview: 'Wartet schon auf Freigabe.', runtime: 90, genres: [], credits: { cast: [], crew: [] } },
    // Serie der Mediathek, bei Seerr teilweise verfuegbar: Staffel 1 da, Staffel 2 offen ("Zur Serie" und "Weitere Staffeln", Apple 121.6)
    'tv:5502': {
      numberOfSeasons: 2, numberOfEpisodes: 12, genres: [{ id: 3, name: 'Drama' }], credits: { cast: [], crew: [] },
      seasons: [{ seasonNumber: 1, name: 'Staffel 1', episodeCount: 6, airDate: '2024-01-01' }, { seasonNumber: 2, name: 'Staffel 2', episodeCount: 6, airDate: '2025-01-01' }]
    },
    'tv:2001': {
      tagline: 'Funkstille im Schnee.', episodeRunTime: [48], voteAverage: 8.0, voteCount: 90, numberOfSeasons: 3, numberOfEpisodes: 24, status: 'Returning Series', originalLanguage: 'de', backdropPath: '/mockbackdrop007.jpg',
      genres: [{ id: 3, name: 'Drama' }], networks: [{ id: 1, name: 'Kanal Eins' }], productionCountries: [{ iso_3166_1: 'DE', name: 'Germany' }],
      contentRatings: { results: [{ iso_3166_1: 'DE', rating: '16' }, { iso_3166_1: 'US', rating: 'TV-MA' }] },
      createdBy: [{ id: 9201, name: 'Ines Berger', profile_path: '/inesberger01.jpg' }],
      seasons: [{ seasonNumber: 0, name: 'Extras', episodeCount: 2 }, { seasonNumber: 1, name: 'Staffel 1', episodeCount: 8, airDate: '2025-10-01' }, { seasonNumber: 2, name: 'Staffel 2', episodeCount: 8, airDate: '2026-03-01' }, { seasonNumber: 3, name: 'Staffel 3', episodeCount: 8, airDate: '2026-11-01' }],
      credits: { cast: [{ id: 9202, name: 'Mara Ellison', character: 'Ärztin', profilePath: null }], crew: [{ id: 9203, name: 'Jo Kim', job: 'Executive Producer', department: 'Production' }] }
    },
    // Trailer aus den "relatedVideos" (Banner der Startseite): erst ein Teaser, dann der Trailer (der Trailer gewinnt), dazu ein Eintrag mit kaputtem Schluessel
    'movie:7001': {
      runtime: 118, genres: [], credits: { cast: [], crew: [] },
      relatedVideos: [{ site: 'YouTube', type: 'Teaser', key: 'abcdefghijk' }, { site: 'Vimeo', type: 'Trailer', key: 'aqz-KE-bpKQ' }, { site: 'YouTube', type: 'Trailer', key: 'kaputt' }, { site: 'YouTube', type: 'Trailer', key: 'aqz-KE-bpKQ' }]
    }
  }
};

// Personen (GET /person/<id>, /person/<id>/combined_credits): die Besetzung der Detailseiten und "Mock Person" aus Suche und Trends
SEERR.people = new Map(
  [
    [777, 'Mock Person', 'Acting', [{ id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg', character: 'Agentin' }, { id: 1399, mediaType: 'tv', name: 'Mock Thrones', firstAirDate: '2011-04-17', posterPath: '/mockposter0002.jpg', character: 'Ritterin' }, { id: 4242, mediaType: 'movie', title: 'Mock Arrival', releaseDate: '2016-11-10', posterPath: '/mockposter0003.jpg', character: 'Linguistin' }], [{ id: 7001, mediaType: 'movie', title: 'Trend Film Eins', releaseDate: '2026-02-01', posterPath: '/trendposter0001.jpg', job: 'Producer', department: 'Production' }]],
    [9101, 'Mock Actor Eins', 'Acting', [{ id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg', character: 'Neo' }], []],
    [9102, 'Mock Actor Zwei', 'Acting', [{ id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg', character: 'Trinity' }], []],
    [9103, 'Mock Actor Drei', 'Acting', [{ id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg', character: 'Morpheus' }], []],
    [9104, 'Mock Regisseurin', 'Directing', [], [{ id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg', job: 'Director', department: 'Directing' }]],
    [9105, 'Mock Kamera', 'Camera', [], [{ id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg', job: 'Director of Photography', department: 'Camera' }]],
    [9106, 'Mock Darsteller', 'Acting', [{ id: 1399, mediaType: 'tv', name: 'Mock Thrones', firstAirDate: '2011-04-17', posterPath: '/mockposter0002.jpg', character: 'Held' }], []],
    // Dieselbe Person wie "Mara Ellison" der Mediathek (dort ProviderIds.Tmdb 9202): Filmografie mit Titeln, die es dort gibt (4242 = Paper Moons, 1399 = Starfall
    // Station: fallen weg), einem Titel in zwei Rollen (zusammengefasst), Stimmen fuer die Reihenfolge, einem Eintrag ohne Art und Arbeit hinter der Kamera
    [9202, 'Mara Ellison', 'Acting',
      [{ id: 7003, mediaType: 'movie', title: 'Trend Film Drei', releaseDate: '2026-03-01', posterPath: '/trendposter0003.jpg', character: 'Wirtin', voteCount: 10 },
        { id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg', character: 'Captain Reyes', voteCount: 900 },
        { id: 603, mediaType: 'movie', title: 'Mock Matrix Resurrection', releaseDate: '2021-12-16', posterPath: '/mockposter0001.jpg', character: 'Erzählerin', voteCount: 900 },
        { id: 4242, mediaType: 'movie', title: 'Mock Arrival', releaseDate: '2016-11-10', posterPath: '/mockposter0003.jpg', character: 'Linguistin', voteCount: 500 },
        { id: 2001, mediaType: 'tv', name: 'Wintersignale', firstAirDate: '2025-10-01', character: 'Ärztin', voteCount: 90 },
        { id: 1399, mediaType: 'tv', name: 'Mock Thrones', firstAirDate: '2011-04-17', posterPath: '/mockposter0002.jpg', character: 'Ritterin', voteCount: 2000 },
        { id: 8, name: 'Ohne Art', character: '?' }],
      [{ id: 7001, mediaType: 'movie', title: 'Trend Film Eins', releaseDate: '2026-02-01', posterPath: '/trendposter0001.jpg', job: 'Director', department: 'Directing', voteCount: 40 },
        { id: 7001, mediaType: 'movie', title: 'Trend Film Eins', releaseDate: '2026-02-01', posterPath: '/trendposter0001.jpg', job: 'Screenplay', department: 'Writing', voteCount: 40 }]]
  ].map(([id, name, dept, cast, crew]) => [id, { id, name, knownForDepartment: dept, biography: `${name} ist eine Testperson des Mock-Seerr.`, birthday: '1980-05-01', deathday: null, placeOfBirth: 'Mockstadt', profilePath: id === 777 ? '/mockperson0001.jpg' : null, cast, crew }])
);

// Trendlisten je Art (aktuelles Seerr: /discover/trending?mediaType=movie|tv&timeWindow=day|week, 20 je Seite): Grundlage der Top 10.
// Die ersten Titel gibt es auch in der Mediathek (4242 = Paper Moons, 1399 = Starfall Station); "week" liefert eine andere Reihenfolge.
{
  const known = (type, id) => SEERR.trending.find((r) => r.mediaType === type && r.id === id) ?? SEERR.catalog.find((r) => r.mediaType === type && r.id === id);
  const extra = (type, n) =>
    Array.from({ length: n }, (_, i) =>
      type === 'movie'
        ? { id: 8101 + i, mediaType: 'movie', title: `Top Film ${i + 1}`, releaseDate: `2025-${String((i % 12) + 1).padStart(2, '0')}-01`, posterPath: `/topposter${8101 + i}.jpg`, voteAverage: 7 + (i % 3) / 2, backdropPath: `/topbackdrop${8101 + i}.jpg` }
        : { id: 8201 + i, mediaType: 'tv', name: `Top Serie ${i + 1}`, firstAirDate: `2024-${String((i % 12) + 1).padStart(2, '0')}-01`, posterPath: `/topposter${8201 + i}.jpg`, voteAverage: 7.5, backdropPath: `/topbackdrop${8201 + i}.jpg` }
    );
  const movie = [...[4242, 7001, 7003, 603, 7002, 5151, 2468, 7004].map((id) => known('movie', id)), ...extra('movie', 6)];
  const tv = [known('tv', 1399), ...extra('tv', 11)];
  const week = (list) => [...list.slice(3), ...list.slice(0, 3)];
  SEERR.trendLists = { movie: { day: movie, week: week(movie) }, tv: { day: tv, week: week(tv) } };
}

const seerrPermissions = () => SEERR.permissions ?? (Number(process.env.MOCK_SEERR_PERMISSIONS) || 1072); // 1072 = anfragen (32) + verwalten (16) + 4K (1024)
/**
 * Seerr-Benutzer einer Sitzung wie /auth/me: "demo" gehoert zum Jellyfin-Testbenutzer (oder zu der Kennung, die /__debug/identity stellt: eine
 * fremde Sitzung), "demo2" zu einem zweiten Jellyfin-Konto.
 */
const seerrMe = (user) =>
  user === 'demo2'
    ? { id: 2, displayName: 'Demo Zwei', jellyfinUserId: 'jf-demo2', jellyfinUsername: 'demo2', permissions: seerrPermissions() }
    : { id: seerrUserId(user), displayName: 'Demo', jellyfinUserId: SEERR.identity ?? USER.Id, jellyfinUsername: USER.Name, permissions: seerrPermissions() };
const SEERR_SID = SEERR.sid;
const SEERR_INITIAL = { statuses: [...SEERR.statuses], quota: JSON.stringify(SEERR.quota) };

/**
 * Stand eines Titels wie bei Seerr 3.5.1 aus seinen Anfragen: gestellter Stand (SEERR.media) geht vor; 4 bis 6 (teilweise da, da, gesperrt)
 * gilt fest; sonst (auch geloescht, 7) die letzte lebende Anfrage (nicht entfernt, nicht abgelehnt): wartet 2, genehmigt 3, gescheitert 3,
 * abgeschlossen 5; ohne Anfrage der feste Stand (SEERR.statuses, undefined = unbekannt).
 */
function seerrMediaStatus(type, id) {
  const key = `${type}:${id}`;
  if (SEERR.media.has(key)) return SEERR.media.get(key);
  const base = SEERR.statuses.get(key);
  const live = SEERR.requests.filter((r) => r.mediaType === type && r.mediaId === id && !r.deleted && r.status !== 3);
  if (!live.length || (base >= 4 && base !== 7)) return base; // ein geloeschter Titel (7) ist nach einer neuen Anfrage wieder "angefragt"
  return { 1: 2, 2: 3, 4: 3, 5: 5 }[live[live.length - 1].status] ?? base;
}
/** Staffeln einer Serie, die der Testserver bei Seerr kennt, ohne die Extras; leer, wenn er keine Liste hat. */
const knownSeasons = (id) => (SEERR.details[`tv:${id}`]?.seasons ?? []).map((s) => s.seasonNumber).filter((n) => n > 0);
/**
 * Staffeln, die Seerr 3.5.1 aus einer Anfrage streicht (server/entity/MediaRequest.ts, server/routes/request.ts): schon da (jeder Stand ausser unbekannt
 * und geloescht; ist die ganze Serie da, alle) oder in einer anderen Anfrage, die nicht abgelehnt ist (die Staffeln einer erledigten sind da). `except`: die
 * Anfrage, die gerade geaendert wird.
 */
function takenSeasons(id, except = null) {
  const here = Object.entries(SEERR.seasonStates.get(`tv:${id}`) ?? {}).filter(([, s]) => s >= 2 && s !== 7).map(([n]) => Number(n));
  const asked = SEERR.requests.filter((r) => r !== except && r.mediaType === 'tv' && r.mediaId === id && !r.deleted && r.status !== 3).flatMap((r) => (Array.isArray(r.seasons) ? r.seasons : knownSeasons(id)));
  return new Set([...(seerrMediaStatus('tv', id) === 5 ? knownSeasons(id) : []), ...here, ...asked]);
}
/** Was das Kontingent noch hergibt (Filme, Serien nach Staffeln); ohne Grenze unendlich. */
const quotaLeft = (type) => (SEERR.quota[type].limit ? Math.max(0, SEERR.quota[type].limit - SEERR.quota[type].used) : Infinity);
/** Abgewiesen, weil das Kontingent nicht reicht: bei Seerr derselbe Stand (403) wie ohne Recht, nur der Satz nennt den Grund. */
const quotaExceeded = (type) => ({ message: `${type === 'movie' ? 'Movie' : 'Series'} Quota exceeded.` });
const NO_SEASONS = { message: 'No seasons available to request' }; // dazu 202: angelegt oder geaendert ist nichts

const withMediaInfo = (r) => {
  const st = seerrMediaStatus(r.mediaType, r.id);
  return st ? { ...r, mediaInfo: { status: st } } : { ...r };
};
const seerrUserName = (id) => ({ 1: 'Demo', 2: 'Demo Zwei' })[id] ?? 'ben';
/** Seerr-Benutzer einer Sitzung: demo 1 (oder die gestellte Nummer, SEERR.userId), demo2 2. */
const seerrUserId = (sessionUser) => (sessionUser === 'demo2' ? 2 : SEERR.userId ?? 1);
/** Rechte: Administrator (2), Anfragen verwalten (16) oder Anfragen ansehen (16384) sehen alle Anfragen; ohne nur die eigenen (wie Seerr). */
const seesAllRequests = () => (seerrPermissions() & (2 | 16 | 16384)) !== 0;
/** Eine Anfrage, wie Seerr sie in GET /request und als Antwort auf POST /request liefert. */
function seerrRequestDto(r) {
  return {
    id: r.id,
    status: r.status,
    is4k: false,
    createdAt: r.createdAt,
    updatedAt: r.updatedAt,
    type: r.mediaType,
    media: { id: r.media.id, tmdbId: r.mediaId, mediaType: r.mediaType, status: seerrMediaStatus(r.mediaType, r.mediaId) ?? 1, status4k: 1 },
    seasons: (Array.isArray(r.seasons) ? r.seasons : []).map((n) => ({ seasonNumber: n, status: r.readySeasons.includes(n) ? 5 : r.status })),
    modifiedBy: r.modifiedBy ? { id: r.modifiedBy, displayName: seerrUserName(r.modifiedBy) } : null,
    requestedBy: { id: r.requestedBy, displayName: seerrUserName(r.requestedBy) },
    serverId: r.serverId ?? null,
    profileId: r.profileId ?? null,
    rootFolder: r.rootFolder ?? null,
    languageProfileId: r.mediaType === 'tv' ? 1 : null,
    tags: r.tags ?? []
  };
}
/** Neue Anfrage im Testserver (POST /request und /__debug/requests); Zeitstempel steigen je Anfrage um eine Minute. */
function addSeerrRequest({ mediaType, mediaId, seasons, status = 1, requestedBy = 1 }) {
  const id = SEERR.requests.length + 1;
  const at = new Date(Date.UTC(2026, 10, 16, 12, 0) + id * 60000).toISOString();
  const r = { id, status, mediaType, mediaId, seasons: seasons ?? null, readySeasons: [], deleted: false, modifiedBy: null, requestedBy, createdAt: at, updatedAt: at, media: { id: mediaId, tmdbId: mediaId, mediaType, status: 2 } };
  SEERR.requests.push(r);
  return r;
}
/** Anfrage geaendert: updatedAt nach allen bisherigen Zeitstempeln (Sortierung "zuletzt geaendert"). */
function touchSeerrRequest(r) {
  const latest = Math.max(...SEERR.requests.map((x) => Date.parse(x.updatedAt)));
  r.updatedAt = new Date(latest + 1000).toISOString();
}
// Filter der Liste wie bei Seerr (GET /request?filter=...): Stand der Anfrage bzw. des Titels
const REQUEST_FILTERS = {
  all: () => true,
  pending: (r) => r.status === 1,
  approved: (r) => r.status === 2,
  declined: (r) => r.status === 3,
  failed: (r) => r.status === 4,
  completed: (r) => r.status === 5,
  processing: (r, ms) => r.status === 2 && ms === 3,
  available: (r, ms) => ms === 5 || ms === 4,
  unavailable: (r, ms) => r.status === 2 && ms !== 5 && ms !== 4,
  deleted: (r, ms) => ms === 7
};

/** Seerr wie beim Start (POST /__debug/reset?seerr=1): Anfragen, Meldungen, Staende, Zaehler, Ausfall, Rechte, Sitzung, Kontingent. */
function resetSeerr() {
  SEERR.requests.length = 0;
  SEERR.issues.length = 0;
  SEERR.detailsDelay = 0;
  SEERR.detailsError = null;
  SEERR.statuses = new Map(SEERR_INITIAL.statuses);
  SEERR.media.clear();
  SEERR.named.clear();
  SEERR.mode = 'ok';
  SEERR.qc = 'ok';
  SEERR.watchlist = [];
  SEERR.discoverLog = [];
  SEERR.discoverError = false;
  SEERR.discoverExtra = 0;
  SEERR.discoverHave = 0;
  SEERR.searchError = false;
  SEERR.serviceError = false;
  SEERR.serversError = false;
  SEERR.usersError = false;
  SEERR.lastRequestEdit = null;
  SEERR.markedAvailable = [];
  SEERR.lastAvailable = null;
  SEERR.expired = false;
  SEERR.permissions = null;
  SEERR.identity = null;
  SEERR.userId = null;
  SEERR.sid = SEERR_SID;
  SEERR.requestDelay = 0;
  SEERR.quota = JSON.parse(SEERR_INITIAL.quota);
  for (const k of Object.keys(SEERR.counters)) SEERR.counters[k] = 0;
  seerrGate.release();
  seerrReadGate.release();
}
const seerrGate = makeGate();
/** Was die Seiten bei Seerr lesen (POST /__debug/delay?seerr=hold|<Pfadanfang>|0): zeigen sie bis zur Antwort das Richtige? */
const seerrReadGate = makeGate();
let seerrHeldPath = '';

/** Steuerung der Seerr-Seite (Namen wie beim Apple-Testserver); null, wenn der Pfad keine Seerr-Steuerung ist. */
function seerrDebug(p, q) {
  const int = (k) => (/^\d+$/.test(q.get(k) ?? '') ? Number(q.get(k)) : null);
  if (p === '/__debug/mode') {
    const want = ['ok', 'down', 'expired'].includes(q.get('set')) ? q.get('set') : 'ok';
    if (want === 'expired') SEERR.sid = `mock-seerr-sid-${Date.now().toString(36)}`; // alle bisherigen Sitzungen ungueltig, erst eine neue Anmeldung gilt
    SEERR.mode = want === 'down' ? 'down' : 'ok';
    return [200, { mode: SEERR.mode }];
  }
  // Entdecken: weitere Titel je Liste (extra=n, "Entdeckt 1…n"), die ersten n jeder Liste schon da (have=n), Fehler 500 (error=1, mit list=movies|tv|
  // movies/upcoming|tv/upcoming nur diese Liste); antwortet mit den bisherigen Abfragen (path, page, genre)
  if (p === '/__debug/discover') {
    if (q.has('extra')) SEERR.discoverExtra = int('extra') ?? 0;
    if (q.has('have')) SEERR.discoverHave = int('have') ?? 0;
    if (q.has('error')) SEERR.discoverError = q.get('error') === '1' && (q.get('list') || true);
    return [200, { extra: SEERR.discoverExtra, have: SEERR.discoverHave, error: SEERR.discoverError, log: SEERR.discoverLog ?? [] }];
  }
  if (p === '/__debug/search') {
    SEERR.searchError = q.get('error') === '1';
    return [200, { error: SEERR.searchError }];
  }
  // Kein Kontakt zu Radarr und Sonarr: ihre Liste kommt (die kennt Seerr selbst), Profile und Ordner eines Servers nicht (error=1); list=1: auch die Liste
  // nicht (Seerr selbst setzt aus); users=1: die Benutzer nicht
  if (p === '/__debug/service') {
    if (q.has('error')) SEERR.serviceError = q.get('error') === '1';
    if (q.has('list')) SEERR.serversError = q.get('list') === '1';
    if (q.has('users')) SEERR.usersError = q.get('users') === '1';
    return [200, { error: SEERR.serviceError, list: SEERR.serversError, users: SEERR.usersError }];
  }
  if (p === '/__debug/quota') {
    const quota = SEERR.quota[q.get('type')];
    if (!quota) return [400, { message: 'type: movie oder tv' }];
    for (const k of ['limit', 'days', 'used']) if (int(k) != null) quota[k] = int(k);
    return [200, quota];
  }
  if (p === '/__debug/qc') {
    SEERR.qc = ['ok', 'unsupported', 'denied', 'foreign'].includes(q.get('set')) ? q.get('set') : 'ok';
    return [200, { qc: SEERR.qc, initiates: SEERR.counters.qcInitiates ?? 0 }];
  }
  if (p === '/__debug/permissions') {
    SEERR.permissions = int('set');
    return [200, { permissions: seerrPermissions() }];
  }
  if (p === '/__debug/identity') {
    SEERR.identity = q.get('jellyfin') === 'none' ? '' : q.get('jellyfin') || null; // "none": der Seerr-Benutzer hat kein Jellyfin-Konto
    SEERR.userId = int('user');
    return [200, { jellyfinUserId: SEERR.identity ?? USER.Id, id: seerrUserId('demo') }];
  }
  if (p === '/__debug/request') {
    const r = SEERR.requests[(int('id') ?? 0) - 1];
    if (!r || int('status') == null) return [400, { message: 'id und status angeben' }];
    r.status = int('status');
    touchSeerrRequest(r);
    return [200, { id: r.id, status: r.status }];
  }
  if (p === '/__debug/requests') {
    const n = Math.max(0, Math.min(2000, int('count') ?? 0));
    const k = Math.max(0, Math.min(n, int('open') ?? 0));
    const first = SEERR.requests.length;
    const by = int('by') ?? 1; // Anfragender: 1 demo, 2 demo2, 3 ein anderer Benutzer ("ben")
    const tv = q.get('type') === 'tv'; // Serienanfragen (Staffel 1 angefragt; die Seite der Serie nennt drei Staffeln)
    for (let i = 0; i < n; i++) addSeerrRequest({ mediaType: tv ? 'tv' : 'movie', mediaId: 90001 + first + i, seasons: tv ? [1] : null, status: i < k ? 1 : int('status') ?? 5, requestedBy: by });
    return [200, { requests: SEERR.requests.length }];
  }
  if (p === '/__debug/season') {
    const r = SEERR.requests[(int('id') ?? 0) - 1];
    if (!r || int('season') == null) return [400, { message: 'id und season angeben' }];
    if (!r.readySeasons.includes(int('season'))) r.readySeasons.push(int('season'));
    if (Array.isArray(r.seasons) && r.seasons.length && r.seasons.every((s) => r.readySeasons.includes(s))) r.status = 5;
    return [200, { id: r.id, status: r.status, readySeasons: r.readySeasons }];
  }
  if (p === '/__debug/media') {
    if (int('tmdb') == null) return [400, { message: 'tmdb angeben' }];
    const key = `${q.get('type') === 'tv' ? 'tv' : 'movie'}:${int('tmdb')}`;
    if (int('status') != null) SEERR.media.set(key, int('status'));
    else SEERR.media.delete(key);
    // Name und Jahr eines Titels der Anfragen (90001 und folgende) bei Seerr, etwa wie ein Titel der Mediathek ohne TMDB-Nummer (gruendliche Suche beim Oeffnen);
    // poster: sein Plakat bei TMDB (Pfad wie /abcdefgh.jpg; Mitteilungen des Systems mit Plakat, tools/shots/system-notify.js)
    if (q.get('title') || q.get('poster')) SEERR.named.set(key, { title: q.get('title')?.slice(0, 200) ?? null, year: int('year'), posterPath: q.get('poster')?.slice(0, 80) ?? null });
    return [200, { media: Object.fromEntries(SEERR.media) }];
  }
  return null;
}

async function handleSeerr(req, res, p, q, method) {
  const sub = p.slice('/api/v1'.length);
  const json = (status, body, headers = {}) => {
    res.writeHead(status, { 'content-type': 'application/json', 'cache-control': 'no-store', ...headers });
    res.end(JSON.stringify(body));
  };
  state.log.push({ at: `seerr:${method} ${sub}`, ...(q.get('language') ? { language: q.get('language') } : {}), ...(q.get('mediaType') ? { mediaType: q.get('mediaType') } : {}) }); // mediaType: Trends einer Art (Top 10)
  SEERR.counters.apiRequests++;
  const cookie = req.headers.cookie ?? '';
  // Jede Anmeldung hat ihre eigene Sitzung: "demo" die Grundsitzung, "demo2" eine zweite (anderer Seerr-Benutzer, anderes Jellyfin-Konto)
  const sidValue = /(?:^|;\s*)connect\.sid=([^;]+)/.exec(cookie)?.[1] ?? '';
  const sessionUser = sidValue === SEERR.sid ? 'demo' : sidValue === `${SEERR.sid}-zwei` ? 'demo2' : null;
  const sessionOk = !!sessionUser;
  if (sessionOk && sub !== '/auth/logout') SEERR.counters.sessionRequests++;
  if (SEERR.mode === 'down') return json(503, { message: 'Service Unavailable' });
  // Seerr prueft jede Abfrage gegen seine API-Beschreibung (express-openapi-validator), noch vor der Anmeldung: Sonderzeichen der Adresse muessen kodiert sein
  for (const pair of (req.url.split('?')[1] ?? '').split('&')) {
    const at = pair.indexOf('=');
    if (at < 0 || !/[:/?#[\]@!$&'()*+,;=]/.test(pair.slice(at + 1))) continue;
    const message = `Parameter '${pair.slice(0, at)}' must be url encoded. Its value may not contain reserved characters.`;
    return json(400, { message, errors: [{ path: `/query/${pair.slice(0, at)}`, message }] });
  }
  if (sub === '/status') return json(200, { version: '2.7.0-mock', commitTag: 'mock', updateAvailable: false });
  if (sub === '/auth/jellyfin' && method === 'POST') {
    const b = await readBody(req);
    await sleep(state.delays.auth); // Seerr fragt dafuer Jellyfin
    // "demo" (das Konto des Testbenutzers) und "demo2" (ein zweites Jellyfin-Konto, etwa fuer ein anderes Profil), Passwort jeweils "demo"
    if ((b.username === 'demo' || b.username === 'demo2') && b.password === 'demo') {
      const second = b.username === 'demo2';
      return json(200, seerrMe(b.username), { 'set-cookie': `connect.sid=${SEERR.sid}${second ? '-zwei' : ''}; Path=/; HttpOnly` });
    }
    return json(401, { message: 'Invalid credentials' });
  }
  // Seerr ohne Passwort (ab 3.4): initiate holt Code und Geheimnis beim Jellyfin (hier derselbe Testserver: der Code muss dort bestaetigt
  // werden), authenticate liefert die Sitzung des Kontos, das bestaetigt hat. SEERR.qc: 'ok' | 'unsupported' (404) | 'denied' (403) | 'foreign'
  // (Sitzung eines anderen Kontos); POST /__debug/qc?set=... (Seerr-Port)
  if (sub === '/auth/jellyfin/quickconnect/initiate' && method === 'POST') {
    SEERR.counters.qcInitiates = (SEERR.counters.qcInitiates ?? 0) + 1;
    if (SEERR.qc === 'unsupported') return json(404, { message: 'Not Found' });
    if (state.qc.disabled) return json(500, { message: 'Quick Connect is disabled' });
    state.qcPolls = 0;
    state.qc.started = Date.now();
    state.qc.authorized = false;
    state.qc.authorizedBy = null;
    return json(200, { code: '482913', secret: 'abcdef0123456789abcdef0123456789' });
  }
  if (sub === '/auth/jellyfin/quickconnect/authenticate' && method === 'POST') {
    const b = await readBody(req);
    if (SEERR.qc === 'unsupported') return json(404, { message: 'Not Found' });
    if (SEERR.qc === 'denied') return json(403, { message: 'Access denied' });
    if (b.secret !== 'abcdef0123456789abcdef0123456789' || !state.qc.authorized) return json(401, { message: 'Quick Connect not authorized' });
    const second = SEERR.qc === 'foreign';
    return json(200, seerrMe(second ? 'demo2' : 'demo'), { 'set-cookie': `connect.sid=${SEERR.sid}${second ? '-zwei' : ''}; Path=/; HttpOnly` });
  }
  const viaKey = req.headers['x-api-key'] === SEERR.apiKey;
  // Ohne gueltige Sitzung (keine, abgelaufen) antwortet Seerr genauso wie ohne das Recht dazu: mit 403 (server/middleware/auth.ts)
  if (SEERR.expired || !(viaKey || sessionOk)) return json(403, { status: 403, error: 'You do not have permission to access this endpoint' });
  if (sub === '/auth/logout' && method === 'POST') {
    SEERR.counters.logouts++;
    if (seerrReadGate.held && seerrHeldPath === sub) await seerrReadGate.wait();
    return json(200, { status: 'ok' });
  }
  if (sub === '/auth/me') return json(200, viaKey ? { id: 1, displayName: 'Schluessel-Konto', permissions: seerrPermissions() } : seerrMe(sessionUser));
  if (method === 'GET' && seerrReadGate.held && sub.startsWith(seerrHeldPath)) {
    await seerrReadGate.wait();
    if (req.socket.destroyed) return;
  }
  let um;
  if ((um = /^\/user\/(\d+)\/quota$/.exec(sub)) && method === 'GET') {
    const part = (k) => {
      const qq = SEERR.quota[k]; // gezaehlt wird immer, genannt wie bei Seerr nur mit einer Grenze
      return { days: qq.days, limit: qq.limit, used: qq.limit ? qq.used : 0, remaining: qq.limit ? Math.max(0, qq.limit - qq.used) : undefined, restricted: !!qq.limit && qq.used >= qq.limit };
    };
    return json(200, { movie: part('movie'), tv: part('tv') });
  }
  if (sub === '/search') {
    if (SEERR.searchError) return json(500, { message: 'Unable to retrieve search results.' });
    const term = (q.get('query') ?? '').toLowerCase();
    const results = SEERR.catalog.filter((r) => (r.title ?? r.name ?? '').toLowerCase().includes(term)).map(withMediaInfo);
    return json(200, { page: 1, totalPages: 1, totalResults: results.length, results });
  }
  if (sub === '/discover/trending' && method === 'GET') {
    SEERR.counters.trendRequests++;
    if (SEERR.trendingDelay) await new Promise((r) => setTimeout(r, SEERR.trendingDelay));
    if (SEERR.trendingError) return json(500, { message: 'Mock: Trends nicht verfuegbar' });
    const page = Math.max(1, Number(q.get('page')) || 1);
    const kind = q.get('mediaType');
    // Aktuelles Seerr nimmt mediaType (movie|tv) und timeWindow (day|week) entgegen; aelteres (SEERR.old, MOCK_SEERR_OLD) uebergeht beides
    if ((kind === 'movie' || kind === 'tv') && !SEERR.old) {
      const full = SEERR.trendLists[kind][q.get('timeWindow') === 'week' ? 'week' : 'day'];
      const results = full.slice((page - 1) * 20, page * 20).map(withMediaInfo);
      return json(200, { page, totalPages: Math.max(1, Math.ceil(full.length / 20)), totalResults: full.length, results });
    }
    const per = 4;
    const results = SEERR.trending.slice((page - 1) * per, page * per).map(withMediaInfo);
    return json(200, { page, totalPages: Math.ceil(SEERR.trending.length / per), totalResults: SEERR.trending.length, results });
  }
  // Entdecken (Build 94 der Apple-App): beliebte und kommende Filme und Serien aus dem Katalog, 20 je Seite; genre (nur beliebte): 28 Action = gerade,
  // 18 Drama = ungerade TMDB-Nummern. SEERR.discoverLog haelt Pfad, Seite und Genre jeder Abfrage fest
  const disc = /^\/discover\/(movies|tv)(\/upcoming)?$/.exec(sub);
  if (disc && method === 'GET') {
    const type = disc[1] === 'movies' ? 'movie' : 'tv';
    const page = Math.max(1, Number(q.get('page')) || 1);
    const genre = Number(q.get('genre')) || null;
    (SEERR.discoverLog ??= []).push({ path: sub, page, genre });
    if (SEERR.discoverError === true || SEERR.discoverError === sub.slice('/discover/'.length)) return json(500, { message: 'Mock: Entdecken nicht verfuegbar' });
    let full = [...SEERR.catalog, ...SEERR.trending].filter((r, i, all) => r.mediaType === type && all.findIndex((x) => x.mediaType === r.mediaType && x.id === r.id) === i);
    for (let n = 1; n <= (SEERR.discoverExtra ?? 0); n++) full.push({ id: 70000 + n, mediaType: type, [type === 'movie' ? 'title' : 'name']: `Entdeckt ${n}`, [type === 'movie' ? 'releaseDate' : 'firstAirDate']: '2024-01-01', posterPath: null });
    if (disc[2]) full = full.reverse();
    if (genre && !disc[2]) full = full.filter((r) => r.id % 2 === (genre === 28 ? 0 : 1));
    const results = full.map((r, i) => (i < (SEERR.discoverHave ?? 0) ? { ...r, mediaInfo: { status: 5 } } : withMediaInfo(r))).slice((page - 1) * 20, page * 20);
    return json(200, { page, totalPages: Math.max(1, Math.ceil(full.length / 20)), totalResults: full.length, results });
  }
  const gm = /^\/genres\/(movie|tv)$/.exec(sub);
  if (gm && method === 'GET') return json(200, [{ id: 28, name: 'Action' }, { id: 18, name: 'Drama' }, { id: 0, name: '' }]);
  // Merkliste: Eintraege { tmdbId, mediaType, title }; GET /discover/watchlist (id = Nummer des Eintrags), POST /watchlist (409 schon gemerkt),
  // DELETE /watchlist/<tmdbId>?mediaType= (404 nicht gemerkt)
  SEERR.watchlist ??= [];
  if (sub === '/discover/watchlist' && method === 'GET') {
    return json(200, { page: 1, totalPages: 1, totalResults: SEERR.watchlist.length, results: SEERR.watchlist.map((w, i) => ({ id: 500 + i, ...w })) });
  }
  if (sub === '/watchlist' && method === 'POST') {
    const b = await readBody(req);
    if (SEERR.watchlist.some((w) => w.tmdbId === b.tmdbId && w.mediaType === b.mediaType)) return json(409, { message: 'Already in watchlist' });
    SEERR.watchlist.unshift({ tmdbId: Number(b.tmdbId), mediaType: b.mediaType, title: String(b.title ?? '') });
    return json(201, { tmdbId: b.tmdbId, mediaType: b.mediaType });
  }
  const wm = /^\/watchlist\/(\d+)$/.exec(sub);
  if (wm && method === 'DELETE') {
    const i = SEERR.watchlist.findIndex((w) => w.tmdbId === Number(wm[1]) && w.mediaType === q.get('mediaType'));
    if (i < 0) return json(404, { message: 'Not in watchlist' });
    SEERR.watchlist.splice(i, 1);
    return json(204, null);
  }
  if ((um = /^\/person\/(\d+)(\/combined_credits)?$/.exec(sub)) && method === 'GET') {
    const person = SEERR.people.get(Number(um[1]));
    if (!person) return json(404, { message: 'Unable to retrieve person.' });
    const { cast, crew, ...info } = person;
    if (!um[2]) return json(200, info);
    return json(200, { id: person.id, cast: cast.map(withMediaInfo), crew: crew.map(withMediaInfo) });
  }
  const dm = /^\/(movie|tv)\/(\d+)$/.exec(sub);
  if (dm && method === 'GET') {
    if (SEERR.detailsDelay) await sleep(SEERR.detailsDelay);
    if (SEERR.detailsError === Number(dm[2])) return json(500, { message: 'Mock: Details nicht verfuegbar' });
    // Titel der Anfragen, die /__debug/requests anlegt (TMDB 90001 und folgende): ein erfundener Eintrag mit Namen und Jahr
    const named = SEERR.named.get(`${dm[1]}:${dm[2]}`);
    const made = Number(dm[2]) >= 90001 && Number(dm[2]) <= 99999 ? { id: Number(dm[2]), mediaType: dm[1], [dm[1] === 'movie' ? 'title' : 'name']: named?.title ?? `Anfrage ${dm[2]}`, [dm[1] === 'movie' ? 'releaseDate' : 'firstAirDate']: `${named?.year ?? 2025}-05-01`, overview: 'Ein Titel aus den gestellten Anfragen.', ...(named?.posterPath ? { posterPath: named.posterPath } : {}), ...(dm[1] === 'tv' ? { seasons: [1, 2, 3].map((n) => ({ seasonNumber: n, name: `Staffel ${n}`, episodeCount: 8 })) } : {}) } : null;
    const entry = SEERR.catalog.find((r) => r.mediaType === dm[1] && String(r.id) === dm[2]) ?? SEERR.trending.find((r) => r.mediaType === dm[1] && String(r.id) === dm[2]) ?? made;
    if (!entry) return json(404, { message: 'Not found' });
    if (entry.id === 9999) return json(500, { message: 'Mock: Details nicht verfuegbar' });
    const key = `${entry.mediaType}:${entry.id}`;
    const st = seerrMediaStatus(entry.mediaType, entry.id);
    let mediaInfo = SEERR.mediaIds.has(key) ? { id: SEERR.mediaIds.get(key), status: st ?? 1 } : st ? { status: st } : null;
    // Wie Seerr 3.5.1: der Stand je Staffel und die Anfragen des Titels (angefragte Staffeln stehen zunaechst nur dort)
    const live = SEERR.requests.filter((r) => r.mediaType === entry.mediaType && r.mediaId === entry.id && !r.deleted);
    const states = SEERR.seasonStates.get(key);
    if (mediaInfo || live.length || states) {
      mediaInfo = {
        ...(mediaInfo ?? { status: 1 }),
        seasons: Object.entries(states ?? {}).map(([n, s]) => ({ seasonNumber: Number(n), status: s, status4k: 1 })),
        requests: live.map((r) => ({ id: r.id, status: r.status, is4k: false, seasons: (Array.isArray(r.seasons) ? r.seasons : []).map((n) => ({ seasonNumber: n, status: r.readySeasons.includes(n) ? 5 : r.status })) }))
      };
    }
    const onUserWatchlist = SEERR.noWatchlistField ? {} : { onUserWatchlist: (SEERR.watchlist ?? []).some((w) => w.mediaType === entry.mediaType && w.tmdbId === entry.id) };
    return json(200, { ...entry, ...(SEERR.details[key] ?? {}), ...(mediaInfo ? { mediaInfo } : {}), ...onUserWatchlist });
  }
  // Weitere Titel einer Seite: empfohlene und aehnliche (erste Seite), die Filme einer Filmreihe, die Bewertung von IMDb
  const rm = /^\/(movie|tv)\/(\d+)\/(recommendations|similar)$/.exec(sub);
  if (rm && method === 'GET') {
    const results = (SEERR.related.get(`${rm[1]}:${rm[2]}:${rm[3]}`) ?? []).map(withMediaInfo);
    return json(200, { page: 1, totalPages: 1, totalResults: results.length, results });
  }
  const cm = /^\/collection\/(\d+)$/.exec(sub);
  if (cm && method === 'GET') {
    const c = SEERR.collections.get(Number(cm[1]));
    return c ? json(200, { ...c, parts: c.parts.map(withMediaInfo) }) : json(404, { message: 'Collection not found' });
  }
  const im = /^\/movie\/(\d+)\/ratingscombined$/.exec(sub);
  if (im && method === 'GET') return json(200, SEERR.ratings.get(Number(im[1])) ?? {});
  if (sub === '/issue' && method === 'POST') {
    const b = await readBody(req);
    state.log.push({ at: 'seerr:issue-body', ...b });
    if (SEERR.issueDelay) await new Promise((r) => setTimeout(r, SEERR.issueDelay)); // langsames Seerr: Antwort erst nach so vielen ms
    if (SEERR.issueForbidden) return json(403, { message: 'You do not have permission to access this endpoint' });
    if (![1, 2, 3, 4].includes(b.issueType) || !Number.isInteger(b.mediaId) || typeof b.message !== 'string' || !b.message) return json(400, { message: 'Invalid issue body' });
    if (![...SEERR.mediaIds.values()].includes(b.mediaId)) return json(404, { message: 'Media does not exist.' });
    const created = { id: SEERR.issues.length + 1, issueType: b.issueType, status: 1, problemSeason: b.problemSeason ?? 0, problemEpisode: b.problemEpisode ?? 0, message: b.message, media: { id: b.mediaId } };
    SEERR.issues.push(created);
    return json(201, created);
  }
  // Gemeldete Probleme ansehen und verwalten (Apple-App Build 94; server/routes/issue.ts): Rechte 1048576 verwalten, 2097152 ansehen, 4194304 melden
  // (ohne verwalten/ansehen nur die eigenen). Eine Meldung: der erste Kommentar ist ihre Beschreibung. SEERR.issues nimmt auch gestellte Meldungen auf
  // (createdBy, comments, createdAt, updatedAt).
  const issueRights = () => {
    const p = seerrPermissions();
    const admin = (p & 2) !== 0;
    return { manage: admin || (p & 1048576) !== 0, view: admin || (p & 2097152) !== 0, create: admin || (p & 4194304) !== 0 };
  };
  const issueDto = (x) => {
    const key = [...SEERR.mediaIds].find(([, v]) => v === x.media.id)?.[0] ?? 'movie:0';
    const by = x.createdBy ?? 1;
    const comments = x.comments ?? [{ id: x.id * 100, message: x.message, user: by, createdAt: x.createdAt ?? '2026-11-20T10:00:00.000Z' }];
    return {
      id: x.id, issueType: x.issueType, status: x.status, problemSeason: x.problemSeason ?? 0, problemEpisode: x.problemEpisode ?? 0,
      createdAt: x.createdAt ?? '2026-11-20T10:00:00.000Z', updatedAt: x.updatedAt ?? x.createdAt ?? '2026-11-20T10:00:00.000Z',
      createdBy: { id: by, displayName: seerrUserName(by) },
      media: { id: x.media.id, mediaType: key.split(':')[0], tmdbId: Number(key.split(':')[1]) },
      comments: comments.map((c) => ({ id: c.id, message: c.message, createdAt: c.createdAt, user: { id: c.user, displayName: seerrUserName(c.user) } }))
    };
  };
  const me = () => seerrUserId(sessionUser);
  if (sub === '/issue' && method === 'GET') {
    const rights = issueRights();
    if (!rights.manage && !rights.view && !rights.create) return json(403, { message: 'Forbidden' });
    const want = q.get('filter') === 'resolved' ? 2 : 1;
    const list = SEERR.issues.filter((x) => !x.deleted && (x.status === 2 ? 2 : 1) === want && (rights.manage || rights.view || (x.createdBy ?? 1) === me())).map(issueDto).sort((a, b) => Date.parse(b.updatedAt) - Date.parse(a.updatedAt));
    const take = Number(q.get('take')) || 20;
    return json(200, { pageInfo: { results: list.length }, results: list.slice(0, take) });
  }
  if ((um = /^\/issue\/(\d+)(?:\/(comment|resolved|open))?$/.exec(sub))) {
    const x = SEERR.issues.find((i) => i.id === Number(um[1]) && !i.deleted);
    if (!x) return json(404, { message: 'Issue not found.' });
    const rights = issueRights();
    const own = (x.createdBy ?? 1) === me();
    const now = new Date(Date.UTC(2026, 10, 20, 12, 0) + (SEERR.issueClock = (SEERR.issueClock ?? 0) + 60000)).toISOString();
    if (!um[2] && method === 'GET') return rights.manage || rights.view || own ? json(200, issueDto(x)) : json(403, { message: 'Forbidden' });
    if (um[2] === 'comment' && method === 'POST') {
      if (!rights.manage && !(rights.create && own)) return json(403, { message: 'Forbidden' });
      const b = await readBody(req);
      x.comments = issueDto(x).comments.map((c) => ({ id: c.id, message: c.message, user: c.user.id, createdAt: c.createdAt }));
      x.comments.push({ id: x.id * 100 + x.comments.length, message: String(b.message ?? ''), user: me(), createdAt: now });
      x.updatedAt = now;
      return json(200, issueDto(x));
    }
    if ((um[2] === 'resolved' || um[2] === 'open') && method === 'POST') {
      if (!rights.manage && !(rights.create && own)) return json(403, { message: 'Forbidden' });
      x.status = um[2] === 'resolved' ? 2 : 1;
      x.updatedAt = new Date(Date.parse(now) + 30000).toISOString();
      return json(200, issueDto(x));
    }
    if (!um[2] && method === 'DELETE') {
      if (!rights.manage && !(rights.create && own && issueDto(x).comments.length <= 1)) return json(403, { message: 'Forbidden' });
      x.deleted = true;
      res.writeHead(204);
      return res.end();
    }
  }
  if (sub === '/request' && method === 'POST') {
    const b = await readBody(req);
    state.log.push({ at: 'seerr:request-body', ...b });
    if (!['movie', 'tv'].includes(b.mediaType) || !Number.isFinite(b.mediaId)) return json(400, { message: 'Invalid request body' });
    // In der Reihenfolge von Seerr 3.5.1 (MediaRequest.request): erst das Kontingent, dann gesperrte Titel (6)
    if (b.mediaId === 9999 || !quotaLeft(b.mediaType)) return json(403, quotaExceeded(b.mediaType));
    const st = seerrMediaStatus(b.mediaType, b.mediaId);
    if (st === 6) return json(403, { message: 'This media is blocklisted.' });
    let seasons = null;
    if (b.mediaType === 'movie') {
      // wartende, bearbeitete und vorhandene Filme sind schon angefragt; geloeschte (7) wieder anfragbar
      if ([2, 3, 5].includes(st)) return json(409, { message: 'Request for this media already exists' });
    } else {
      // Bei Serien streicht Seerr, was schon da oder angefragt ist, und fragt den Rest an ("all": alle Staffeln ausser den Extras); bleibt nichts, legt es
      // nichts an. Hat der Testserver keine Liste der Staffeln (Mock Thrones), entscheidet der Stand der ganzen Serie
      const taken = takenSeasons(b.mediaId);
      const known = knownSeasons(b.mediaId);
      if (b.seasons === 'all' && !known.length) seasons = [2, 3, 5].includes(st) ? [] : 'all';
      else seasons = (b.seasons === 'all' ? known : b.seasons ?? []).filter((n) => st !== 5 && !taken.has(n));
      if (!seasons.length) return json(202, NO_SEASONS);
      if (Array.isArray(seasons) && seasons.length > quotaLeft('tv')) return json(403, quotaExceeded('tv'));
    }
    SEERR.quota[b.mediaType].used += Array.isArray(seasons) ? seasons.length : 1;
    const created = addSeerrRequest({ mediaType: b.mediaType, mediaId: b.mediaId, seasons, requestedBy: seerrUserId(sessionUser) });
    return json(201, seerrRequestDto(created));
  }
  if (sub === '/request' && method === 'GET') {
    SEERR.counters.listRequests++;
    await seerrGate.wait(); // festgehalten bis zur Freigabe (POST /__debug/delay?requests=<s> oder /__debug/reset?seerr=1)
    await sleep(SEERR.requestDelay);
    const how = takeFault('requests');
    if (how) return sendFault(how, req, res);
    const filter = REQUEST_FILTERS[q.get('filter') ?? 'all'] ?? REQUEST_FILTERS.all;
    // Ohne das Recht, alle zu sehen, liefert Seerr nur die eigenen, gleich was verlangt ist
    const by = seesAllRequests() ? Number(q.get('requestedBy')) || null : seerrUserId(sessionUser);
    const sortKey = q.get('sort') === 'modified' ? 'updatedAt' : 'createdAt';
    const list = SEERR.requests
      .filter((r) => !r.deleted && (!by || r.requestedBy === by) && filter(r, seerrMediaStatus(r.mediaType, r.mediaId)))
      .sort((a, b) => (a[sortKey] < b[sortKey] ? 1 : a[sortKey] > b[sortKey] ? -1 : b.id - a.id))
      .map(seerrRequestDto);
    const take = Math.max(1, Number(q.get('take')) || 10); // wie Seerr: ohne Angabe 10
    const skip = Math.max(0, Number(q.get('skip')) || 0);
    return json(200, { pageInfo: { pages: Math.ceil(list.length / take), pageSize: take, results: list.length, page: Math.floor(skip / take) + 1 }, results: list.slice(skip, skip + take) });
  }
  if ((um = /^\/request\/(\d+)(?:\/(approve|decline|retry))?$/.exec(sub)) && (method === 'POST' || method === 'DELETE')) {
    const r = SEERR.requests[Number(um[1]) - 1];
    if (!r || r.deleted) return json(404, { message: 'Request not found.' });
    const manage = (seerrPermissions() & (2 | 16)) !== 0; // Administrator oder Anfragen verwalten
    if (method === 'DELETE') {
      // Ohne "verwalten" nur eigene, solange sie warten (Seerr antwortet sonst mit 401, wie am echten Seerr 3.5.1 gemessen)
      if (!manage && (r.status !== 1 || r.requestedBy !== seerrUserId(sessionUser))) return json(401, { message: 'You do not have permission to delete this request.' });
      r.deleted = true;
      res.writeHead(204);
      return res.end();
    }
    if (!um[2]) return json(404, { message: 'Unknown action.' });
    if (!manage) return json(403, { message: 'You do not have permission to do this.' });
    if (um[2] === 'retry' && r.status !== 4) return json(409, { message: 'Only failed requests can be retried.' });
    if (um[2] !== 'retry' && r.status !== 1) return json(409, { message: 'Only pending requests can be approved or declined.' });
    r.status = { approve: 2, decline: 3, retry: 2 }[um[2]];
    touchSeerrRequest(r);
    // Wer entschieden hat (modifiedBy): der Benutzer der Sitzung (1) oder, im Test, ein anderer Verwalter aus der Kopfzeile X-Mock-Actor
    if (um[2] !== 'retry') r.modifiedBy = /^\d+$/.test(req.headers['x-mock-actor'] ?? '') ? Number(req.headers['x-mock-actor']) : seerrUserId(sessionUser);
    return json(200, seerrRequestDto(r));
  }
  // Anfrage aendern (Apple-App Build 94/95; server/routes/request.ts): nur ausstehende (sonst 409); Verwalter, oder der Anfragende (Staffeln) bzw. mit
  // erweiterten Anfragen (8192, Ziel). SEERR.lastRequestEdit haelt den ganzen Koerper fest
  if ((um = /^\/request\/(\d+)$/.exec(sub)) && method === 'PUT') {
    const r = SEERR.requests[Number(um[1]) - 1];
    if (!r || r.deleted) return json(404, { message: 'Request not found.' });
    const b = await readBody(req);
    const perms = seerrPermissions();
    const manage = (perms & (2 | 16)) !== 0;
    const own = r.requestedBy === seerrUserId(sessionUser);
    if (!manage && !own) return json(403, { message: 'You do not have permission to modify this request.' });
    if (r.status !== 1) return json(409, { message: 'Only pending requests can be modified.' });
    if (r.mediaType === 'tv' && (!Array.isArray(b.seasons) || !b.seasons.length)) return json(400, { message: 'Seasons required.' });
    SEERR.lastRequestEdit = { id: r.id, body: b };
    const moved = Number.isInteger(b.userId) && b.userId !== r.requestedBy; // auf das Kontingent eines anderen
    if (r.mediaType === 'tv') {
      const taken = takenSeasons(r.mediaId, r);
      const seasons = b.seasons.map(Number).filter((n) => !taken.has(n));
      if (!seasons.length) return json(202, NO_SEASONS);
      const more = seasons.length - (moved || !Array.isArray(r.seasons) ? 0 : r.seasons.length);
      if (more > quotaLeft('tv')) return json(403, quotaExceeded('tv'));
      SEERR.quota.tv.used = Math.max(0, SEERR.quota.tv.used + more);
      r.seasons = seasons;
    } else if (moved && !quotaLeft('movie')) return json(403, quotaExceeded('movie'));
    for (const k of ['serverId', 'profileId', 'rootFolder']) if (k in b) r[k] = b[k];
    if (moved) r.requestedBy = b.userId;
    touchSeerrRequest(r);
    return json(200, seerrRequestDto(r));
  }
  // Zielserver, Profile und Ordner (server/routes/service.ts), Benutzer (GET /user)
  if ((um = /^\/service\/(radarr|sonarr)(?:\/(\d+))?$/.exec(sub)) && method === 'GET') {
    const list = um[1] === 'radarr'
      ? [{ id: 0, name: 'Radarr', is4k: false, isDefault: true, activeProfileId: 4, activeDirectory: '/filme' }, { id: 1, name: 'Radarr Kinder', is4k: false, isDefault: false, activeProfileId: 6, activeDirectory: '/kinder' }, { id: 2, name: 'Radarr 4K', is4k: true, isDefault: true, activeProfileId: 4, activeDirectory: '/uhd' }]
      : [{ id: 0, name: 'Sonarr', is4k: false, isDefault: true, activeProfileId: 4, activeDirectory: '/serien' }];
    if (SEERR.serversError) return json(500, { message: 'Mock: Server nicht verfuegbar' });
    if (um[2] === undefined) return json(200, list);
    if (SEERR.serviceError) return json(500, { message: um[1] === 'radarr' ? '[Radarr] Failed to retrieve profiles: connect ECONNREFUSED 127.0.0.1:7878' : '[Sonarr] Failed to retrieve profiles: connect ECONNREFUSED 127.0.0.1:8989' });
    const s = list.find((x) => x.id === Number(um[2]));
    if (!s) return json(404, { message: 'Not found' });
    return json(200, { server: s, profiles: [{ id: 4, name: 'HD-1080p' }, { id: 6, name: 'Ultra-HD' }], rootFolders: [{ id: 1, path: s.activeDirectory }, { id: 2, path: `${s.activeDirectory}-alt` }] });
  }
  if (sub === '/user' && method === 'GET') {
    if ((seerrPermissions() & (2 | 8)) === 0) return json(403, { message: 'Forbidden' });
    if (SEERR.usersError) return json(500, { message: 'Mock: Benutzer nicht verfuegbar' });
    return json(200, { pageInfo: { results: 3 }, results: [{ id: 1, displayName: 'Demo' }, { id: 2, displayName: 'Demo Zwei' }, { id: 3, displayName: 'ben' }] });
  }
  // Als verfuegbar markieren (server/routes/media.ts, POST /media/<Seerr-Nummer>/available; Recht "Anfragen verwalten"); SEERR.lastAvailable: der Koerper
  if ((um = /^\/media\/(\d+)\/available$/.exec(sub)) && method === 'POST') {
    SEERR.lastAvailable = await readBody(req);
    if ((seerrPermissions() & (2 | 16)) === 0) return json(403, { message: 'Forbidden' });
    const r = SEERR.requests.find((x) => x.media.id === Number(um[1]) && !x.deleted);
    const key = r ? `${r.mediaType}:${r.mediaId}` : [...SEERR.mediaIds].find(([, v]) => v === Number(um[1]))?.[0];
    if (!key) return json(404, { message: 'Media not found' });
    SEERR.media.set(key, 5);
    (SEERR.markedAvailable ??= []).push(Number(um[1]));
    return json(200, { id: Number(um[1]), status: 5 });
  }
  return json(404, { message: `Mock-Seerr: ${method} ${sub} nicht implementiert` });
}

// ---------- Steuerung fuer Tests (/__debug/...), Namen und Bedeutung wie beim Apple-Testserver ----------
// Anfangsstand von Gesehen, Favoriten und Positionen fuer /__debug/reset?all=1
const INITIAL = { played: new Set(state.played), fav: new Set(state.fav), progress: new Map(state.progress) };
// Stelle einer gestellten Sitzung: laeuft ab "since" weiter, pausiert steht sie (Fernbedienung, Build 98)
const remoteTicks = (r) => Math.round((r.at + (r.paused ? 0 : (Date.now() - r.since) / 1000)) * TICKS);
const NOW_PLAYING_FIELDS = ['Id', 'Name', 'Type', 'SeriesName', 'SeriesId', 'IndexNumber', 'ParentIndexNumber', 'RunTimeTicks', 'ImageTags', 'BackdropImageTags', 'ParentBackdropItemId', 'ParentBackdropImageTags', 'ParentThumbItemId', 'ParentThumbImageTag', 'SeriesPrimaryImageTag', 'SeriesThumbImageTag'];

/**
 * Miniaturbilder ("Thumb") wie bei einem gepflegten Jellyfin (Apple 116.4): Filme und Serien bekommen ImageTags.Thumb, Folgen tragen das ihrer Serie
 * (ParentThumbItemId/ParentThumbImageTag, SeriesThumbImageTag). Aus = wie bisher ohne (POST /__debug/thumbs?on=1|0, reset?all=1 nimmt sie weg).
 */
function setThumbs(on) {
  for (const it of items.values()) {
    if (it.Type === 'Movie' || it.Type === 'Series') {
      if (on) it.ImageTags.Thumb = `th${it.Id.slice(0, 6)}`;
      else delete it.ImageTags.Thumb;
    }
  }
  for (const it of items.values()) {
    if (it.Type !== 'Episode') continue;
    const tag = on ? items.get(it.SeriesId)?.ImageTags.Thumb : undefined;
    if (tag) Object.assign(it, { ParentThumbItemId: it.SeriesId, ParentThumbImageTag: tag, SeriesThumbImageTag: tag });
    else for (const k of ['ParentThumbItemId', 'ParentThumbImageTag', 'SeriesThumbImageTag']) delete it[k];
  }
  state.thumbs = !!on;
}
/** Gestellte Sitzungen anderer Geraete in der Form von GET /Sessions. */
function remoteSessions() {
  return state.remote.map((r) => {
    const it = entry(r.item) ?? {};
    const playing = Object.fromEntries(NOW_PLAYING_FIELDS.filter((k) => k in it).map((k) => [k, it[k]]));
    // Ein Titel, den das Konto nicht sehen darf (fremder Stream aus einer gesperrten Bibliothek): Kennungen, die der Server dem Konto nicht nennt
    if (r.hidden) for (const k of ['Id', 'SeriesId']) if (playing[k]) playing[k] = `ffff${playing[k].slice(4)}`;
    return {
      Id: r.id,
      UserId: r.user,
      Client: r.client,
      DeviceName: r.device,
      DeviceId: r.deviceId || `dev-${r.id}`,
      LastActivityDate: new Date(Date.now() - r.idle * 1000).toISOString(),
      SupportsRemoteControl: r.control,
      SupportsMediaControl: r.control,
      NowPlayingItem: Object.keys(playing).length ? playing : null,
      UserName: r.user === USER.Id ? 'demo' : 'lena',
      PlayState: { PositionTicks: remoteTicks(r), IsPaused: !!r.paused, PlayMethod: 'DirectPlay' }
    };
  });
}

/**
 * Steuerung der Tests: liefert [Status, Antwort]. Zeiten in Sekunden wie beim Apple-Testserver.
 *   GET  /__debug/state                       Protokoll (letzte 60), Gesehen, Positionen, Stoerungen, Quick Connect, Sitzungen, Seerr-Zaehler
 *   POST /__debug/reset[?all=1][&seerr=1]     Protokoll leeren, Sitzung gueltig, Quick Connect aus; all: Gesehen/Favoriten/Positionen; seerr: Seerr wie beim Start
 *   POST /__debug/delay?lists=<s>|hold&images=<s>|hold&subtitles=<s>|hold&plan=<s>&reports=<s>&auth=<s>&requests=<s>|hold&details=<s>
 *                      &episodes=hold|0&favorites=hold|0&writes=hold|0&quickconnect=hold|0&seerr=hold|<Pfad>|0
 *                      &collections=<s>|hold
 *        lists: alle Listen (hold: festhalten bis zur Freigabe, hoechstens 120 s), images: alle Bilder, subtitles: Dateien mit Untertiteln, collections: die
 *        Kollektionen eines Titels (hold wie bei lists),
 *        plan: PlaybackInfo, reports: Ende der Wiedergabe (/Stopped),
 *        auth: Anmeldung mit Passwort, auch bei Seerr (hoechstens 30 s), requests: Liste der Seerr-Anfragen (hoechstens 30 s; hold wie bei lists),
 *        details: Angaben eines Seerr-Titels (hoechstens 30 s),
 *        episodes: die Folgen einer Staffel festhalten (hold) bzw. freigeben (0); ebenso favorites (Favorit setzen),
 *        writes: alles ausser GET festhalten (im Protokoll "held POST <Pfad>") bzw. freigeben (0); was die App bis dahin abbricht, kommt nie an,
 *        quickconnect: die Abfrage, ob der Code schon bestaetigt ist (/QuickConnect/Connect),
 *        seerr: was die Seiten bei Seerr lesen, festhalten (hold: alles, sonst nur Pfade mit diesem Anfang, etwa /request) bzw. freigeben (0);
 *        /auth/logout haelt das Abmelden bei Seerr fest
 *   POST /__debug/fault?lists=<400-599|invalid|empty|none|drop|html|off>&images=<...>&episodes=<...>&count=<n>   naechste n Antworten (ohne count alle) scheitern
 *        (none: keine Stoerung, sondern eine gueltige leere Liste, etwa eine Staffel ohne Folgen; html: eine Webseite statt JSON, die Anmeldeseite eines Netzes);
 *        ebenso latest= (allein die Neuzugaenge), items= (Eintraege nach Kennung, /Items?ids=), seasons= (Staffeln einer Serie), played= und favorites=
 *        (Gesehen, Favorit setzen), plan= (PlaybackInfo), segments= (Intro, Abspann ...), parts= (weitere Teile eines Films), collections= (die
 *        Kollektionen eines Titels; 404 wie ein Server, der die Abfrage nicht kennt), subtitles= (Dateien mit Untertiteln), reports= (Ende der Wiedergabe:
 *        die Meldung steht im Protokoll, die Stelle ist nicht gemerkt) und requests= (die Liste der Anfragen bei Seerr, das sonst antwortet)
 *   POST /__debug/fault?clear=1               alle Stoerungen, Verzoegerungen von Listen/Bildern/Anmeldung und Quick-Connect-Schalter aus
 *   POST /__debug/expire                      alle Anmeldungen abgelaufen (401), auch die anderer Profile; die naechste bekommt ein neues Token
 *   POST /__debug/quickconnect?hold=1|0&gone=1|0&disabled=1|0
 *   POST /__debug/session?device=&item=|title=|series=&at=<s>&user=other&control=0&idle=<s>&client=&deviceId=&hidden=1   bzw. ?clear=1 (title: Film mit dem Namen,
 *                                             series: deren Folge S1E1; hidden: Titel, den das Konto nicht sehen darf)
 *   POST /__debug/thumbs?on=1|0               Miniaturbilder (Thumb) an Filmen und Serien, Folgen mit dem der Serie (reset?all=1: aus)
 *   POST /__debug/seasons?extras=1&missing=1  "Harbor Lights" mit Staffel 0 "Extras" bzw. mit fehlenden Folgen (S1E6, Staffel 5 ganz); ohne Angabe wie
 *                                             gebaut (auch reset?all=1)
 *   POST /__debug/movies?count=<n>            n weitere Filme "Testfilm …" (0 nimmt sie weg, auch reset?all=1)
 *   POST /__debug/collections?on=1|0[&view=0] fuenf Kollektionen (setCollections); view=0: das Konto sieht ihre Ansicht nicht (reset?all=1: aus)
 *   POST /__debug/socket?send=<Text>&command=<Befehl>&keepalive=<s>&drop=1&refuse=1|0   Steuerkanal der App (Plan P19)
 *   POST /__debug/push?type=library|updated|empty|userdata   Meldung an die offenen Verbindungen wie Jellyfin (Live-Aktualisierung, Apple 116.12)
 *   POST /__debug/latest?parts=1|0            "Neueste" mit einer neuen Staffel und einer neuen Folge statt ihrer Serien (reset: aus)
 *   POST /__debug/images?rev=<n>              alle Bilder getauscht (neue Tags, andere Farben) mit Meldung ItemsUpdated; 0 (und jeder Reset) stellt zurueck
 *   POST /__debug/admin?on=1|0                Verwaltungsrechte des Testbenutzers (wie setAdmin)
 *   POST /__debug/limits?local=1|0&user=<bit/s>&server=<bit/s>&convert=0   Server stuft die Verbindung als Heimnetz ein oder nicht, Grenze des Kontos und
 *                                             des Servers fuer Streaming ueber das Internet, das Konto darf nicht umwandeln lassen; ?clear=1: Heimnetz ohne
 *                                             Grenzen (kein Reset nimmt es zurueck)
 *   POST /__debug/logo?png=1|0                Logo von "Aurora Protocol" als PNG (neues Bild-Tag) statt als SVG: Android dekodiert kein SVG; dazu hat
 *                                             "Starfall Station" eins (sonst keine Serie)
 *   POST /__debug/provider?title=<Name>&tmdb=<n>  TMDB-Nummer eines Films oder einer Serie der Mediathek (jeder Reset: wie vorher)
 *   POST /__debug/variants?on=1|0[&jellyfin=12]   "Paper Moons" aus zwei Teilen, "Iron Meridian" und Harbor Lights S1E1/E2 mit zwei Fassungen, Spuren in jeder
 *                                             Datei anders gezaehlt (FILES), der Server merkt sich, welche liefen; jellyfin=12: Stelle und Spuren je Fassung,
 *                                             jede Nebenfassung ein eigener Eintrag (reset?all=1: aus)
 *   POST /__debug/beside?id=<Fassung>&lang=ara[,fre]   nur mit variants: neben dieser Fassung liegen seit eben Untertiteldateien; alle Spurnummern dahinter
 *                                             ruecken nach, was der Server sich gemerkt hat, nicht. Ohne lang: wieder weg (reset?all=1, variants?on=0: alle)
 *   POST /__debug/down?host=<Name:Port>&on=1|0 bzw. ?clear=1   Adresse ausgefallen (Verbindung bricht ab), andere Adressen bleiben (reset: alle wieder da)
 *   POST /__debug/silent?host=<Name:Port>&s=<Sekunden>|hold|0 bzw. ?clear=1   Adresse nimmt jede Anfrage an und antwortet erst nach s Sekunden (hold: erst
 *                                             mit der Freigabe durch 0 oder clear, hoechstens 120 s); der Live-Kanal kommt dort nicht zustande (reset: alle)
 *   POST /__debug/redirect?host=<Name:Port>&to=<Adresse>[&status=302] bzw. ?clear=1   Adresse leitet alles um (Vorgabe 301, Pfad und Abfrage bleiben)
 *   POST /__debug/server?host=<Name:Port>&id=<Kennung> bzw. ?clear=1   unter dieser Adresse antwortet ein anderer Jellyfin, der nur eigene Anmeldungen kennt
 *                                             (beides nimmt jeder Reset zurueck)
 *   Seerr: /__debug/mode?set=ok|down|expired, /__debug/permissions?set=<Bits>, /__debug/identity?jellyfin=<Kennung>&user=<Nummer bei Seerr>,
 *          /__debug/request?id=&status=, /__debug/requests?count=&open=, /__debug/season?id=&season=, /__debug/media?tmdb=&status=[&type=tv][&title=&year=],
 *          /__debug/quota?type=movie|tv&limit=&used=&days= (limit 0: ohne Grenze), /__debug/search?error=1|0, /__debug/service?error=1|0&list=1|0&users=1|0,
 *          /__debug/discover?extra=&have=&error=1|0[&list=]
 */
function debugControl(p, q) {
  const seerr = seerrDebug(p, q);
  if (seerr) return seerr;
  const secs = (v, max = Infinity) => {
    const n = Number(v || 0);
    if (!Number.isFinite(n) || n < 0) throw new Error(`keine Sekundenangabe: ${v}`);
    return Math.round(Math.min(n, max) * 1000);
  };
  if (p === '/__debug/state') {
    return [200, {
      log: state.log.slice(-60),
      played: [...state.played],
      fav: [...state.fav],
      progress: Object.fromEntries(state.progress),
      tracks: Object.fromEntries(state.tracks),
      expired: ![...tokens.values()].some((s) => s.size),
      qc: { ...state.qc },
      faults: Object.fromEntries(Object.entries(state.faults).map(([k, v]) => [k, v.how])),
      delays: { ...state.delays },
      listsHeld: listGate.held,
      imagesHeld: imageGate.held,
      sessions: remoteSessions(),
      // Live-Aktualisierung (R11): offene Verbindungen je Geraet, ob eine davon Steuerung angemeldet hat, wie oft die Startseite geladen hat
      sockets: [...sockets].map((e) => e.deviceId),
      mediaControl: !!state.capabilities?.SupportsMediaControl,
      resumeReads: state.resumeReads,
      imageRev: state.imageRev,
      seerr: { mode: SEERR.mode, permissions: seerrPermissions(), requestsHeld: seerrGate.held, requests: SEERR.requests.filter((r) => !r.deleted).map(seerrRequestDto), issues: SEERR.issues, ...SEERR.counters }
    }];
  }
  if (p === '/__debug/reset') {
    state.log.length = 0;
    tokens.get(SERVER_ID).add(TOKEN);
    state.imageRev = 0;
    state.latestParts = false;
    downHosts.clear();
    endSilence();
    redirects.clear();
    serverIds.clear();
    for (const [id, ids] of providerBackup) if (items.has(id)) items.get(id).ProviderIds = ids;
    providerBackup.clear();
    Object.assign(state.qc, { hold: false, gone: false, disabled: false, authorized: false });
    if (q.get('all')) {
      state.played = new Set(INITIAL.played);
      state.fav = new Set(INITIAL.fav);
      state.progress = new Map(INITIAL.progress);
      state.lastPlayed.clear();
      state.tracks.clear();
      state.beside.clear();
      Object.assign(state, { variants: !!process.env.MOCK_VARIANTS, perVersion: false });
      state.remote.length = 0;
      setPngLogo(false);
      setExtraMovies(0);
      setOddSeasons();
      setCollections(false);
      if (state.thumbs) setThumbs(false);
    }
    if (q.get('seerr')) resetSeerr();
    return [200, { ok: true }];
  }
  // TMDB-Nummer eines Films oder einer Serie der Mediathek (nach Namen), etwa damit ein Titel der Anfragen (90001 und folgende) in der Mediathek liegt
  // (Hinweis "Neu verfügbar" mit Logo und Poster, Android-Test AvailableHintTest); fuer Tests in einem eigenen Prozess. Jeder Reset nimmt es zurueck
  if (p === '/__debug/provider') {
    const it = [...items.values()].find((i) => (i.Type === 'Movie' || i.Type === 'Series') && i.Name === q.get('title'));
    if (!it || !/^\d+$/.test(q.get('tmdb') ?? '')) return [400, { message: 'title (Film oder Serie der Mediathek) und tmdb angeben' }];
    if (!providerBackup.has(it.Id)) providerBackup.set(it.Id, it.ProviderIds);
    it.ProviderIds = { ...(it.ProviderIds ?? {}), Tmdb: q.get('tmdb') };
    return [200, { id: it.Id, providerIds: it.ProviderIds }];
  }
  if (p === '/__debug/thumbs') {
    setThumbs(!['0', '', 'off'].includes(q.get('on') ?? '1'));
    return [200, { thumbs: state.thumbs }];
  }
  if (p === '/__debug/seasons') {
    const want = { extras: q.get('extras') === '1', missing: q.get('missing') === '1' };
    setOddSeasons(want);
    return [200, { ok: true, ...want }];
  }
  if (p === '/__debug/collections') {
    setCollections(!['0', '', 'off'].includes(q.get('on') ?? '1'), q.get('view') !== '0');
    return [200, { collections: COLLECTION_DATA.map(([name]) => name).filter((name) => items.has(id32(`collection:${name}`))) }];
  }
  if (p === '/__debug/latest') {
    state.latestParts = q.get('parts') === '1';
    return [200, { latestParts: state.latestParts }];
  }
  if (p === '/__debug/movies') {
    const n = Math.max(0, Math.min(5000, Number(q.get('count')) || 0));
    setExtraMovies(n);
    return [200, { movies: [...items.values()].filter((i) => i.Type === 'Movie').length }];
  }
  if (p === '/__debug/delay') {
    try {
      if (q.has('reports')) state.delays.stopped = secs(q.get('reports'));
      if (q.has('plan')) state.delays.playbackInfo = secs(q.get('plan'));
      if (q.has('auth')) state.delays.auth = secs(q.get('auth'), 30);
      for (const [key, gate] of Object.entries({ ...TIMED_GATES, ...HOLD_GATES })) {
        if (!q.has(key)) continue;
        if (q.get(key) === 'hold') gate.hold();
        else {
          if (key in TIMED_GATES) state.delays[key] = secs(q.get(key));
          gate.release();
        }
      }
      if (q.has('details')) SEERR.detailsDelay = secs(q.get('details'), 30);
      if (q.has('requests')) {
        if (q.get('requests') === 'hold') seerrGate.hold();
        else {
          SEERR.requestDelay = secs(q.get('requests'), 30);
          seerrGate.release();
        }
      }
      if (q.has('seerr')) {
        const path = q.get('seerr');
        if (path === 'hold' || path.startsWith('/')) {
          seerrHeldPath = path === 'hold' ? '' : path;
          seerrReadGate.hold();
        } else seerrReadGate.release();
      }
    } catch (e) {
      return [400, { error: `${e.message}; lists, images, subtitles, collections, plan, reports, auth, requests, details: je <Sekunden>, lists, images, subtitles, collections und requests auch hold` }];
    }
    return [200, { ok: true, delays: { ...state.delays }, listsHeld: listGate.held, imagesHeld: imageGate.held, requests: SEERR.requestDelay, requestsHeld: seerrGate.held, details: SEERR.detailsDelay }];
  }
  if (p === '/__debug/fault') {
    if (q.get('clear')) {
      state.faults = {};
      Object.assign(state.delays, { lists: 0, images: 0, auth: 0, subtitles: 0, collections: 0 });
      Object.assign(state.qc, { hold: false, gone: false, disabled: false, authorized: false });
      for (const gate of [...Object.values(TIMED_GATES), ...Object.values(HOLD_GATES), seerrReadGate]) gate.release();
      return [200, { ok: true, faults: {} }];
    }
    const count = /^\d+$/.test(q.get('count') ?? '') ? Number(q.get('count')) : null;
    for (const kind of FAULT_KINDS) {
      const how = q.get(kind);
      if (how == null) continue;
      if (how === 'off' || count === 0) delete state.faults[kind];
      else if (['invalid', 'empty', 'none', 'drop', 'html'].includes(how) || (/^\d{3}$/.test(how) && Number(how) >= 400 && Number(how) <= 599)) state.faults[kind] = { how, left: count };
      else return [400, { error: `${FAULT_KINDS.join('/')}: <HTTP-Status 400-599>, invalid, empty, none, drop, html oder off` }];
    }
    return [200, { ok: true, faults: Object.fromEntries(Object.entries(state.faults).map(([k, v]) => [k, v.how])) }];
  }
  if (p === '/__debug/expire') {
    for (const valid of tokens.values()) valid.clear();
    return [200, { ok: true }];
  }
  if (p === '/__debug/quickconnect') {
    for (const k of ['hold', 'gone', 'disabled']) if (q.has(k)) state.qc[k] = q.get(k) === '1';
    return [200, { ok: true, hold: state.qc.hold, gone: state.qc.gone, disabled: state.qc.disabled, authorized: state.qc.authorized }];
  }
  if (p === '/__debug/socket') return socketControl(q);
  // Live-Aktualisierung (Apple 116.12): eine Meldung wie Jellyfin an alle offenen Verbindungen (/socket); die Antwort nennt, an wie viele
  if (p === '/__debug/push') {
    const type = q.get('type') ?? 'library';
    if (!PUSH_TYPES.includes(type)) return [400, { error: `type: ${PUSH_TYPES.join(', ')}` }];
    return [200, { ok: true, sent: wsPush(type) }];
  }
  // Getauschte Bilder (Apple 118.1): jedes Bild bekommt ein neues Tag und andere Farben, dazu die Meldung wie Jellyfin (ItemsUpdated); rev=0 stellt zurueck
  if (p === '/__debug/images') {
    state.imageRev = Math.max(0, Math.floor(Number(q.get('rev')) || 0));
    return [200, { ok: true, imageRev: state.imageRev, sent: wsPush('updated') }];
  }
  // Verwaltungsrechte des Testbenutzers an oder aus (wie setAdmin der JS-Tests; fuer Tests in einem eigenen Prozess)
  if (p === '/__debug/logo') {
    setPngLogo(q.get('png') === '1');
    return [200, { ok: true, logo: items.get(id32('movie:Aurora Protocol')).ImageTags.Logo }];
  }
  // Ausfall einer Adresse (Plan-Apple-B114 P5, zweite Adresse): Anfragen mit diesem Host (Name:Port, wie die App ihn sendet) enden ohne Antwort, die
  // Verbindung wird getrennt; derselbe Server bleibt unter einer anderen Adresse (127.0.0.1 statt localhost) erreichbar. Die Steuerung selbst geht immer
  if (p === '/__debug/down') {
    const host = String(q.get('host') ?? '').toLowerCase();
    if (q.get('clear')) downHosts.clear();
    else if (host) {
      if (['0', 'off'].includes(q.get('on') ?? '1')) downHosts.delete(host);
      else downHosts.add(host);
    }
    for (const s of mockSockets) if (downHosts.has(s.jcHost)) s.destroy(); // offene (keep-alive) Verbindungen der ausgefallenen Adresse auch
    return [200, { ok: true, down: [...downHosts] }];
  }
  // Schweigen statt Abbruch: die Anfrage haengt, bis die Zeit um ist oder der Test sie freigibt. So laesst sich zeigen, was eine spaete Antwort bewirkt
  if (p === '/__debug/silent') {
    const host = String(q.get('host') ?? '').toLowerCase();
    if (q.get('clear')) endSilence();
    else if (host) {
      endSilence(host);
      const ms = q.get('s') === 'hold' ? 120000 : secs(q.get('s'), 120);
      if (ms) {
        const gate = makeGate();
        gate.hold();
        silentHosts.set(host, { gate, ms });
      }
    }
    return [200, { ok: true, silent: [...silentHosts.keys()] }];
  }
  // Umleitung wie von einem Proxy vor dem Server (nginx: return 301 https://$host$request_uri) und ein anderer Jellyfin unter einer Adresse; die Steuerung
  // selbst antwortet immer
  if (p === '/__debug/redirect' || p === '/__debug/server') {
    const host = String(q.get('host') ?? '').toLowerCase();
    const [map, value] = p === '/__debug/server' ? [serverIds, q.get('id')] : [redirects, q.get('to') && { to: q.get('to').replace(/\/+$/, ''), status: Number(q.get('status')) || 301 }];
    if (q.get('clear')) map.clear();
    else if (host && value) map.set(host, value);
    else return [400, { error: p === '/__debug/server' ? 'host und id angeben' : 'host und to angeben' }];
    return [200, { ok: true, hosts: Object.fromEntries(map) }];
  }
  // Film aus zwei Teilen, Fassungen und verschieden gezaehlte Spuren (FILES) an oder aus, wie beim Apple-Testserver
  if (p === '/__debug/variants') {
    state.variants = !['0', '', 'off'].includes(q.get('on') ?? '1');
    state.perVersion = state.variants && Number(q.get('jellyfin')) >= 12;
    if (!state.variants) (state.tracks.clear(), state.beside.clear());
    return [200, { ok: true, variants: state.variants, perVersion: state.perVersion }];
  }
  if (p === '/__debug/beside') {
    const languages = (q.get('lang') ?? '').split(',').filter(Boolean);
    if (languages.length) state.beside.set(q.get('id'), languages);
    else state.beside.delete(q.get('id'));
    return [200, { ok: true, beside: Object.fromEntries(state.beside) }];
  }
  if (p === '/__debug/admin') {
    setAdmin(q.get('on') === '1');
    return [200, { admin: state.admin }];
  }
  // Heimnetz oder Internet, die Grenzen fuer Streaming ueber das Internet (bit/s) und das Recht umzuwandeln, fuer Tests in einem eigenen Prozess (Android:
  // MoviePartsFlowTest.qualitaetImPlayer, TrackWishFlowTest); die Szenarien der Windows-App setzen state.limits selbst
  if (p === '/__debug/limits') {
    const bps = (k) => Math.max(0, Math.round(Number(q.get(k)) || 0));
    const off = (k) => ['0', 'off'].includes(q.get(k));
    if (q.get('clear')) Object.assign(state.limits, { local: true, user: 0, server: 0, convert: true });
    else Object.assign(state.limits, { local: !off('local'), user: bps('user'), server: bps('server'), convert: !off('convert') });
    const { local, user, server: whole, convert } = state.limits;
    return [200, { limits: { local, user, server: whole, convert } }];
  }
  if (p === '/__debug/session') {
    if (q.get('clear')) {
      state.remote.length = 0;
      return [200, { ok: true, sessions: 0 }];
    }
    // title: ein Film mit diesem Namen; series: Folge 1 der ersten Staffel dieser Serie (fuer Tests, die die Kennungen nicht kennen)
    const byName = q.get('title') && [...items.values()].find((i) => i.Type === 'Movie' && i.Name === q.get('title'))?.Id;
    const bySeries = q.get('series') && [...items.values()].find((i) => i.Type === 'Episode' && i.SeriesName === q.get('series') && i.ParentIndexNumber === 1 && i.IndexNumber === 1)?.Id;
    const item = q.get('item') || byName || bySeries || [...items.values()].find((i) => i.Type === 'Movie')?.Id;
    if (!entry(item)) return [400, { error: 'item: Id eines Eintrags' }];
    state.remote.push({ id: `remote${state.remote.length + 1}`, device: q.get('device') || 'Wohnzimmer Apple TV', item, at: Number(q.get('at')) || 600, since: Date.now(), user: q.get('user') === 'other' ? 'someone-else' : USER.Id, control: q.get('control') !== '0', idle: Number(q.get('idle')) || 0, client: q.get('client') || 'Jellycloud', deviceId: q.get('deviceId'), paused: q.get('paused') === '1', hidden: q.get('hidden') === '1' });
    return [200, { ok: true, sessions: state.remote.length, item }];
  }
  return [404, { error: `Mock: ${p} ist keine Steuerung` }];
}

// ---------- Steuerkanal (WebSocket /socket, Plan P19) ----------
// Wie Jellyfin: Anmeldung ueber den Kopf Authorization (ein Token in der Adresse wird nur protokolliert, nie verlangt), ForceKeepAlive gleich nach dem
// Verbinden, Lebenszeichen des Clients werden gezaehlt. Befehle an die eigene Sitzung der App (POST /Sessions/self<n>/Playing/<Befehl>) kommen als
// Playstate-Nachricht an; ihre Sitzung ist steuerbar, solange der Kanal offen ist und sie Steuerung gemeldet hat. Test-Steuerung: /__debug/socket.
const sockets = new Set(); // { id, socket, deviceId, device, client, keepAlives }
// Wie Jellyfin: die Sitzung gehoert zum Geraet, nicht zur Verbindung. Ihre Kennung bleibt, auch wenn eine Verbindung schliesst und eine andere desselben
// Geraets offen bleibt (sonst ginge ein Befehl an die Sitzung ins Leere, sobald die Verbindung zu ist, deren Kennung die Liste nannte).
const selfIds = new Map(); // deviceId -> Kennung der Sitzung
const selfIdOf = (deviceId) => {
  if (!selfIds.has(deviceId)) selfIds.set(deviceId, `self${selfIds.size + 1}`);
  return selfIds.get(deviceId);
};
Object.assign(state, { socketKeepAlive: 60, socketRefuse: false, capabilities: null, selfPlay: null });

function wsFrame(text, opcode = 1) {
  const payload = Buffer.from(String(text));
  const len = payload.length;
  const head = len < 126 ? Buffer.from([0x80 | opcode, len]) : Buffer.from([0x80 | opcode, 126, len >> 8, len & 255]);
  return Buffer.concat([head, payload]);
}
function wsSend(entry, text) {
  if (!entry.socket.destroyed) entry.socket.write(wsFrame(text));
}

/**
 * Die eigene Sitzung der App, solange eine Verbindung offen ist (wie Jellyfin: steuerbar nur mit Kanal und gemeldeter Steuerung). Eine Sitzung je Geraet,
 * auch mit zwei Verbindungen (Steuerkanal des Players und Live-Aktualisierung, Apple 116.12). controllable: nur, wenn sie steuerbar ist (so fragt
 * "Auf diesem Geraet fortsetzen" mit ControllableByUserId).
 */
function selfSessions({ controllable = false } = {}) {
  const control = !!state.capabilities?.SupportsMediaControl;
  if (controllable && !control) return [];
  const byDevice = new Map();
  for (const e of sockets) if (!byDevice.has(e.deviceId)) byDevice.set(e.deviceId, e);
  return [...byDevice.values()].map((e) => {
    const it = state.selfPlay ? entry(state.selfPlay.itemId) : null;
    return {
      Id: e.id,
      UserId: USER.Id,
      UserName: 'demo',
      Client: e.client,
      DeviceName: e.device,
      DeviceId: e.deviceId,
      LastActivityDate: new Date().toISOString(),
      SupportsRemoteControl: control,
      SupportsMediaControl: control,
      NowPlayingItem: it ? Object.fromEntries(['Id', 'Name', 'Type', 'SeriesName', 'IndexNumber', 'ParentIndexNumber', 'RunTimeTicks'].filter((k) => k in it).map((k) => [k, it[k]])) : null,
      PlayState: { PositionTicks: state.selfPlay?.ticks ?? 0, IsPaused: !!state.selfPlay?.paused }
    };
  });
}

function onUpgrade(req, socket) {
  const url = new URL(req.url, `http://${req.headers.host}`);
  const auth = req.headers.authorization ?? '';
  // Die App bricht einen abgelehnten Aufbau oft selbst ab (ECONNRESET): ohne Zuhoerer beendete das den Testserver, im Szenario mit ihm den
  // Hauptprozess der App (Fehlerfenster von Electron, der Lauf blieb stehen: quick-connect, abgelaufene Anmeldung bei der Rueckkehr)
  socket.on('error', () => {});
  const host = hostOf(req);
  if (downHosts.has(host) || silentHosts.has(host)) return socket.destroy();
  socket.jcHost = host; // faellt die Adresse spaeter aus, reisst auch der Live-Kanal
  const away = redirects.get(host);
  if (away) return socket.end(`HTTP/1.1 ${away.status} Moved\r\nLocation: ${away.to}${req.url}\r\nContent-Length: 0\r\n\r\n`);
  state.log.push({ at: 'socket:upgrade', path: url.pathname, deviceId: url.searchParams.get('deviceId'), tokenInUrl: /api_key|token/i.test(url.search), authHeader: /Token="/.test(auth) });
  if (url.pathname !== '/socket' || !authed(req) || state.socketRefuse || !req.headers['sec-websocket-key']) {
    socket.end('HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n');
    return;
  }
  const accept = crypto.createHash('sha1').update(`${req.headers['sec-websocket-key']}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest('base64');
  socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`);
  const entry = { id: selfIdOf(url.searchParams.get('deviceId') ?? ''), socket, deviceId: url.searchParams.get('deviceId') ?? '', device: /Device="([^"]*)"/.exec(auth)?.[1] ?? '', client: /Client="([^"]*)"/.exec(auth)?.[1] ?? '', keepAlives: 0 };
  sockets.add(entry);
  wsSend(entry, JSON.stringify({ MessageType: 'ForceKeepAlive', Data: state.socketKeepAlive }));
  const gone = () => {
    if (sockets.delete(entry)) state.log.push({ at: 'socket:close', deviceId: entry.deviceId });
  };
  let buf = Buffer.alloc(0);
  socket.on('data', (chunk) => {
    buf = Buffer.concat([buf, chunk]);
    for (;;) {
      if (buf.length < 2) return;
      const op = buf[0] & 0x0f;
      let len = buf[1] & 0x7f;
      let off = 2;
      if (len === 126) {
        if (buf.length < 4) return;
        len = buf.readUInt16BE(2);
        off = 4;
      } else if (len === 127) {
        if (buf.length < 10) return;
        len = Number(buf.readBigUInt64BE(2));
        off = 10;
      }
      const masked = (buf[1] & 0x80) !== 0;
      const maskAt = off;
      if (masked) off += 4;
      if (buf.length < off + len) return;
      let payload = Buffer.from(buf.subarray(off, off + len));
      if (masked) for (let i = 0; i < payload.length; i++) payload[i] ^= buf[maskAt + (i % 4)];
      buf = buf.subarray(off + len);
      if (op === 8) {
        if (!socket.destroyed) socket.end(Buffer.from([0x88, 0]));
        gone();
        return;
      }
      if (op === 9) {
        socket.write(Buffer.concat([Buffer.from([0x8a, payload.length]), payload]));
        continue;
      }
      if (op !== 1) continue;
      try {
        const o = JSON.parse(payload.toString());
        if (o.MessageType === 'KeepAlive') {
          entry.keepAlives++;
          state.log.push({ at: 'socket:KeepAlive', deviceId: entry.deviceId });
        }
      } catch {
        /* unlesbar: uebergehen wie Jellyfin */
      }
    }
  });
  socket.on('close', gone);
  socket.on('error', gone);
}

const PUSH_TYPES = ['library', 'updated', 'empty', 'userdata'];
/**
 * Meldung an alle offenen Verbindungen wie Jellyfin (Apple Tools/mock_server.py ws_push): library (etwas kam dazu), updated (etwas aenderte sich),
 * empty (Meldung ohne Eintraege), userdata (Spielstand). Zurueck: an wie viele Verbindungen.
 */
function wsPush(kind) {
  const anyMovie = [...items.values()].find((i) => i.Type === 'Movie')?.Id ?? '';
  const msg =
    kind === 'userdata'
      ? { MessageType: 'UserDataChanged', Data: { UserId: USER.Id, UserDataList: [{ ItemId: anyMovie, Played: true }] } }
      : { MessageType: 'LibraryChanged', Data: { ItemsAdded: kind === 'library' ? [anyMovie] : [], ItemsRemoved: [], ItemsUpdated: kind === 'updated' ? [anyMovie] : [], FoldersAddedTo: [], FoldersRemovedFrom: [], CollectionFolders: [], IsEmpty: kind === 'empty' } };
  const open = [...sockets].filter((e) => !e.socket.destroyed);
  for (const e of open) wsSend(e, JSON.stringify(msg));
  state.log.push({ at: 'socket:push', kind, sent: open.length });
  return open.length;
}

/** Test-Steuerung des Kanals: ?send=<Text> (an alle), ?command=<Befehl> (Playstate an alle), ?keepalive=<s>, ?drop=1 (hart trennen), ?refuse=1|0. */
function socketControl(q) {
  if (q.has('refuse')) state.socketRefuse = q.get('refuse') === '1';
  if (q.has('keepalive')) {
    state.socketKeepAlive = Number(q.get('keepalive')) || 60;
    for (const e of sockets) wsSend(e, JSON.stringify({ MessageType: 'ForceKeepAlive', Data: state.socketKeepAlive }));
  }
  if (q.has('send')) for (const e of sockets) wsSend(e, q.get('send'));
  if (q.has('command')) for (const e of sockets) wsSend(e, JSON.stringify({ MessageType: 'Playstate', Data: { Command: q.get('command') } }));
  if (q.get('drop') === '1') for (const e of [...sockets]) e.socket.destroy();
  return [200, { ok: true, sockets: [...sockets].map((e) => ({ id: e.id, deviceId: e.deviceId, device: e.device, client: e.client, keepAlives: e.keepAlives })), capabilities: state.capabilities }];
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host}`);
  const p = url.pathname;
  const q = url.searchParams;
  const method = req.method;
  let m;
  // Ausgefallene Adresse (POST /__debug/down): keine Antwort, die Verbindung bricht ab (wie ein Server, der unter dieser Adresse nicht erreichbar ist)
  const host = hostOf(req);
  const control = p.startsWith('/__debug/');
  if (!control) req.socket.jcHost = host; // Verbindungen der Steuerung trennt ein Ausfall nicht (sonst verloere sie ihre eigene Antwort)
  if (downHosts.has(host) && !control) return req.socket.destroy();
  const silence = control ? null : silentHosts.get(host);
  if (silence) await silence.gate.wait(silence.ms);
  const away = control ? null : redirects.get(host);
  if (away) {
    res.writeHead(away.status, { location: away.to + req.url });
    return res.end();
  }

  // CORS wie ein echter Jellyfin-Server (Standard: alle Quellen erlaubt): die Web-/Handy-Fassung ruft den Server direkt aus der Seite auf (tools/shots/web-mode.js)
  res.setHeader('access-control-allow-origin', '*');
  res.setHeader('access-control-allow-headers', 'authorization, content-type, x-emby-authorization, x-emby-token, x-api-key');
  res.setHeader('access-control-allow-methods', 'GET, POST, DELETE, OPTIONS');
  if (method === 'OPTIONS') {
    res.writeHead(204);
    return res.end();
  }

  // Steuerung fuer Tests (ohne Anmeldung, Namen wie beim Apple-Testserver Tools/mock_server.py; GET oder POST)
  if (p.startsWith('/__debug/')) {
    const [status, body] = debugControl(p, q);
    return send(res, status, body);
  }
  if (method !== 'GET' && writeGate.held) {
    state.log.push({ at: `held ${method} ${p}` });
    await writeGate.wait();
    if (req.socket.destroyed) return;
  }
  if (p.startsWith('/api/v1/')) return handleSeerr(req, res, p, q, method);
  // Die App spricht TMDB nie direkt an (Vorgabe: Top 10 und Bilder nur ueber Seerr); jede Anfrage an die TMDB-API wird gezaehlt (tmdbRequests, muss 0 bleiben)
  if (p.startsWith('/3/')) {
    SEERR.counters.tmdbRequests++;
    return send(res, 410, { status_message: 'TMDB-API im Testserver nicht vorhanden' });
  }

  // Oeffentlich
  if (p === '/System/Info/Public') return send(res, 200, { ServerName: 'Mock Jellyfin', Version: '10.10.3', Id: serverIdOf(req), ProductName: 'Jellyfin Server' });
  if (p === '/QuickConnect/Enabled') return send(res, 200, !state.qc.disabled);
  if (p === '/QuickConnect/Initiate' && method === 'POST') {
    if (state.qc.disabled) return send(res, 401, 'Quick connect is disabled');
    state.qcPolls = 0;
    state.qc.started = Date.now();
    state.qc.authorized = false;
    return send(res, 200, { Secret: 'mock-secret', Code: '482913', Authenticated: false });
  }
  if (p === '/QuickConnect/Connect') {
    await quickConnectGate.wait();
    if (state.qc.gone) return send(res, 404, { title: 'Not Found' });
    // bestaetigt von einem anderen Geraet (Authorize) oder, ohne hold, von selbst bei der zweiten Abfrage
    const polls = ++state.qcPolls;
    return send(res, 200, { Authenticated: state.qc.authorized || (!state.qc.hold && polls >= 2), Secret: 'mock-secret' });
  }
  if (p === '/Users/AuthenticateWithQuickConnect' && method === 'POST') return send(res, 200, authResult(req));
  if (p === '/Users/AuthenticateByName' && method === 'POST') {
    const b = await readBody(req);
    await sleep(state.delays.auth);
    if (b.Username === 'demo' && b.Pw === 'demo') return send(res, 200, authResult(req));
    return send(res, 401, { Message: 'Invalid username or password' });
  }
  // Bilder sind bei Jellyfin ohne Anmeldung abrufbar
  if ((m = /^\/Items\/([0-9a-f]+)\/Images\/(\w+)/.exec(p))) {
    await imageGate.wait(); // festgehalten bis zur Freigabe (POST /__debug/delay?images=<s> oder /__debug/fault?clear=1)
    await sleep(state.delays.images);
    const how = takeFault('images');
    if (how) return sendFault(how, req, res);
    const item = entry(m[1]) ?? persons.get(m[1]);
    if (!item) return send(res, 404, '');
    if (m[2] === 'Logo' && (q.get('tag') ?? '').startsWith('png')) return send(res, 200, LOGO_PNG, 'image/png');
    return send(res, 200, imageSvg(item, m[2]), 'image/svg+xml');
  }
  if ((m = /^\/Users\/[0-9a-f]+\/Images\/Primary/.exec(p))) return send(res, 404, '');

  // Test-Hilfen ohne Anmeldung
  if (p === '/__log') return send(res, 200, state.log);
  if (p === '/__reset') {
    state.log.length = 0;
    return send(res, 200, {});
  }

  if (!authed(req)) return send(res, 401, { Message: 'Unauthorized' });

  // Ein anderes Geraet bestaetigt den Code, wie Jellyfin (QuickConnectController): angemeldet noetig; ausgeschaltet 401; Code unbekannt oder
  // aelter als zehn Minuten "Unable to find request" (404); schon bestaetigt "Request is already authorized" (500); sonst true
  if (p === '/QuickConnect/Authorize' && method === 'POST') {
    state.log.push({ at: 'QuickConnect/Authorize', userId: q.get('userId') }); // der Code selbst wird nicht protokolliert
    if (state.qc.disabled) return send(res, 401, 'Quick connect is disabled');
    const known = state.qc.started && Date.now() - state.qc.started <= 600000 && !state.qc.gone;
    if (!known || q.get('code') !== '482913') return send(res, 404, 'Unable to find request');
    if (state.qc.authorized) return send(res, 500, 'Request is already authorized');
    state.qc.authorized = true;
    return send(res, 200, true);
  }
  // Bandbreitenmessung wie Jellyfin (GET /Playback/BitrateTest?Size=<Bytes>). Die App misst seit 1.2.95 nicht mehr selbst (Apple-App 122.1); der
  // Eintrag im Protokoll belegt in den Tests, dass keine Messung mehr ankommt.
  if (p === '/Playback/BitrateTest' && method === 'GET') {
    const size = Math.max(0, Math.min(Number(q.get('Size')) || 0, 100_000_000));
    state.log.push({ at: 'BitrateTest', size });
    res.writeHead(200, { 'content-type': 'application/octet-stream', 'content-length': size, 'cache-control': 'no-store' });
    return res.end(Buffer.alloc(size));
  }
  // "Auf diesem Geraet fortsetzen" (Plan P19) wie Jellyfin: GET /Sessions?ControllableByUserId=... nennt die gestellten Sitzungen anderer Geraete, die eigene
  // Sitzung der App (solange ihr Steuerkanal offen ist) und, fuer einen Administrator, alle Sitzungen der Verwaltung (auch fremde Konten).
  if (p === '/Sessions' && method === 'GET' && q.has('ControllableByUserId')) {
    state.log.push({ at: 'GET /Sessions', controllable: q.get('ControllableByUserId'), active: q.get('ActiveWithinSeconds') });
    return send(res, 200, [...remoteSessions(), ...selfSessions({ controllable: true }), ...(state.admin ? (state.adminData ??= freshAdminData()).sessions : [])]);
  }
  // Befehl an die eigene Sitzung der App: kommt ueber ihre Verbindungen als Playstate-Nachricht an (wie Jellyfin an alle Verbindungen des Geraets; nur der
  // Steuerkanal des Players fuehrt ihn aus)
  if ((m = /^\/Sessions\/(self\d+)\/Playing\/(Stop|Pause|Unpause|PlayPause|Seek)$/.exec(p)) && method === 'POST') {
    const entry = [...sockets].find((s) => s.id === m[1]);
    state.log.push({ at: 'SelfCommand', SessionId: m[1], Command: m[2], delivered: !!entry });
    if (!entry) return send(res, 404, { Message: 'Session not found' });
    const text = JSON.stringify({ MessageId: crypto.randomUUID().replace(/-/g, ''), Data: { Command: m[2], ControllingUserId: USER.Id }, MessageType: 'Playstate' });
    for (const s of sockets) if (s.deviceId === entry.deviceId) wsSend(s, text);
    return send(res, 204, '');
  }
  // Ohne Verwaltungsrechte nur die gestellten Sitzungen, mit Verwaltung wie bisher die Sitzungsliste der Verwaltung; der Stopp merkt sich die Stelle am
  // Eintrag und beendet die Sitzung.
  // "Laeuft gerade" und die Angebote aus einer Abfrage (Build 98): ohne ControllableByUserId, mit ActiveWithinSeconds (so schreibt sie die App; die Verwaltung
  // fragt "activeWithinSeconds"). Wie Jellyfin: einem Administrator alle Konten, sonst die eigenen.
  if (p === '/Sessions' && method === 'GET' && q.has('ActiveWithinSeconds')) {
    state.log.push({ at: 'GET /Sessions overview', active: q.get('ActiveWithinSeconds') });
    const all = [...remoteSessions(), ...selfSessions(), ...(state.admin ? (state.adminData ??= freshAdminData()).sessions : [])];
    return send(res, 200, state.admin ? all : all.filter((s) => s.UserId === USER.Id));
  }
  // Fernbedienung (Build 98): Pause und Abspielen einer gestellten Sitzung; die Stelle steht, solange sie pausiert ist
  if ((m = /^\/Sessions\/([\w-]+)\/Playing\/(Pause|Unpause|PlayPause)$/.exec(p)) && method === 'POST' && state.remote.some((r) => r.id === m[1])) {
    const r = state.remote.find((x) => x.id === m[1]);
    const want = m[2] === 'Pause' ? true : m[2] === 'Unpause' ? false : !r.paused;
    if (want !== !!r.paused) {
      r.at = remoteTicks(r) / TICKS;
      r.since = Date.now();
      r.paused = want;
    }
    state.log.push({ at: 'RemotePlaystate', SessionId: r.id, Command: m[2] });
    return send(res, 204, '');
  }
  if (p === '/Sessions' && method === 'GET' && !state.admin && state.remote.length) return send(res, 200, remoteSessions());
  if ((m = /^\/Sessions\/([\w-]+)\/Playing\/Stop$/.exec(p)) && method === 'POST' && state.remote.some((r) => r.id === m[1])) {
    const r = state.remote.find((x) => x.id === m[1]);
    state.remote.splice(state.remote.indexOf(r), 1);
    const ticks = remoteTicks(r);
    state.progress.set(r.item, ticks);
    state.log.push({ at: 'RemoteStop', SessionId: r.id, ItemId: r.item, PositionTicks: ticks });
    return send(res, 204, '');
  }

  if (p === '/System/Endpoint') {
    state.log.push({ at: '/System/Endpoint' });
    if (state.limits.endpointMissing) return send(res, 404, { Message: 'nicht vorhanden' });
    return send(res, 200, { IsLocal: false, IsInNetwork: state.limits.local });
  }
  if (p === '/System/Configuration') {
    state.log.push({ at: '/System/Configuration' });
    if (state.limits.serverForbidden) return send(res, 403, { Message: 'Forbidden' });
    return send(res, 200, { ServerName: 'Mock Jellyfin', RemoteClientBitrateLimit: state.limits.server });
  }
  // Abmelden am Server (wie Jellyfin: 204); protokolliert mit Geraetekennung und Token, damit sich pruefen laesst, welche Anmeldung endet
  if (p === '/Sessions/Logout' && method === 'POST') {
    state.log.push({ at: '/Sessions/Logout', deviceId: deviceOf(req), token: tokenOf(req) });
    await sleep(state.delays.logout);
    return send(res, 204, '');
  }
  if (p === '/Users/Me') {
    state.log.push({ at: '/Users/Me' });
    if (state.limits.meMissing) return send(res, 500, { Message: 'gestellter Fehler' });
    return send(res, 200, { ...USER, ServerId: serverIdOf(req), Policy: { IsAdministrator: !!state.admin, RemoteClientBitrateLimit: state.limits.user }, Configuration: { AudioLanguagePreference: 'ger', SubtitleMode: 'Default' } });
  }
  if (p === '/UserViews' || /^\/Users\/[0-9a-f]+\/Views$/.test(p)) return send(res, 200, { Items: [MOVIES_VIEW, SHOWS_VIEW, ...state.extraViews], TotalRecordCount: 2 + state.extraViews.length });
  if (p === '/Items' && method === 'GET') {
    // Suchen der Mediathek mitschreiben (Ruhe vor der Suche, verworfene Antworten, ProviderIds fuer den Abgleich mit Seerr)
    if (q.get('searchTerm')) state.log.push({ at: '/Items search', term: q.get('searchTerm'), fields: q.get('fields') ?? '', t: Date.now() });
    // Seiten der Mediathek und ihr Buchstaben-Katalog (fields=SortName) mitschreiben: welche Abfrage, mit welchem Ausschnitt, mit oder ohne Bilder
    if (q.get('parentId') || (q.get('ids') ?? '').includes(',')) {
      const pick = ['parentId', 'ids', 'fields', 'sortBy', 'sortOrder', 'filters', 'genres', 'startIndex', 'limit', 'enableImages', 'enableUserData', 'enableTotalRecordCount'];
      state.log.push({ at: '/Items list', ...Object.fromEntries(pick.filter((k) => q.has(k)).map((k) => [k, q.get(k)])), t: Date.now() });
    } else if (q.get('ids')) state.log.push({ at: '/Items one', id: q.get('ids') }); // Einzelabruf (getItem): der Serienstart kommt ohne ihn aus
    const how = q.get('ids') ? takeFault('items') : null;
    if (how) return sendFault(how, req, res);
    if (await listPrelude(req, res)) return;
    if (state.delays.items) await new Promise((r) => setTimeout(r, state.delays.items));
    const body = JSON.stringify(listItems(q), withImageRev);
    state.bytes.items += Buffer.byteLength(body);
    return send(res, 200, body);
  }
  // Personen nach Namen (wie Jellyfin: searchTerm, mit ProviderIds); die Seite einer Seerr-Person sucht so die Person der Mediathek und prueft die TMDB-Nummer
  if (p === '/Persons' && method === 'GET') {
    const term = (q.get('searchTerm') ?? '').toLowerCase();
    state.log.push({ at: '/Persons', searchTerm: q.get('searchTerm') ?? '', fields: q.get('fields') ?? '' });
    const list = [...persons.values()].filter((x) => !term || x.Name.toLowerCase().includes(term)).slice(0, Number(q.get('limit') ?? 100));
    return send(res, 200, { Items: list.map((x) => ({ Id: x.Id, Name: x.Name, Type: 'Person', ServerId: SERVER_ID, ProviderIds: x.ProviderIds })), TotalRecordCount: list.length });
  }
  if (p === '/Items/Latest') {
    if (await listPrelude(req, res)) return;
    const how = takeFault('latest'); // allein die Neuzugaenge scheitern (Startseite mit einem Teil)
    if (how) return sendFault(how, req, res);
    const parent = q.get('parentId');
    // Ohne parentId wie Jellyfin: das Neueste aller Bibliotheken des Benutzers (die native Android-App fragt so), auf Wunsch nur bestimmte Arten
    const ids = parent ? children.get(parent) ?? [] : [MOVIES_VIEW, SHOWS_VIEW, ...state.extraViews].flatMap((v) => children.get(v.Id) ?? []);
    const types = q.get('includeItemTypes')?.split(',').filter(Boolean);
    const list = ids.map((i) => items.get(i)).filter((i) => i && (!types?.length || types.includes(i.Type)))
      .sort((a, b) => (a.DateCreated < b.DateCreated ? 1 : -1)).slice(0, Number(q.get('limit') ?? 20));
    // ChildCount wie bei Jellyfin 10.10 und 10.11 (UserLibraryController.GetLatestMedia): wie viele neue Folgen der Eintrag zusammenfasst, nicht die Zahl der
    // Staffeln; ein einzelner Titel hat 0
    const grouped = (i) => (i.Type === 'Series' || i.Type === 'Season' ? leavesOf(i.Id).length : 0);
    return send(res, 200, (state.latestParts ? withNewParts(list) : list).map((i) => ({ ...limitImages(decorate(i), q), ChildCount: grouped(i) })));
  }
  if (p === '/UserItems/Resume' || /\/Items\/Resume$/.test(p)) {
    state.resumeReads++; // jedes Laden der Startseite liest "Weiterschauen" (Live-Aktualisierung: wie oft nachgeladen wurde)
    if (await listPrelude(req, res)) return;
    // Ab Jellyfin 12 der Eintrag der Fassung, die lief; von mehreren angefangenen die letzte
    const begun = [...state.progress.keys()].filter((id) => inProgress(id) && !state.played.has(id));
    const list = begun.filter((id) => lastPlayedOf(versionIds(MAIN_OF.get(id) ?? id), (x) => begun.includes(x)) === id).map(entry).filter(Boolean);
    return send(res, 200, { Items: list.map((i) => limitImages(decorate(i), q)), TotalRecordCount: list.length });
  }
  if (p === '/Shows/NextUp') {
    if (await listPrelude(req, res)) return;
    const sid = q.get('seriesId');
    const eps = [...items.values()].filter((i) => i.Type === 'Episode' && (!sid || i.SeriesId === sid) && i.ParentIndexNumber > 0 && !i.Missing && !state.played.has(i.Id)); // nie Extras oder fehlende Folgen
    const bySeries = new Map();
    for (const e of eps) if (!bySeries.has(e.SeriesId)) bySeries.set(e.SeriesId, e);
    const list = [...bySeries.values()].slice(0, Number(q.get('limit') ?? 16)).map(inSameVersion);
    // Mit den Mediendateien, wenn die Anfrage sie nennt (wie Jellyfin; Serienstart in einer Antwort, Apple-App 122.2)
    if (sid) state.log.push({ at: 'NextUp series', seriesId: sid, sources: wantsSources(q) });
    return send(res, 200, { Items: list.map((i) => limitImages(decorate(i, { detail: wantsSources(q) }), q)), TotalRecordCount: list.length });
  }
  if ((m = /^\/Shows\/([0-9a-f]+)\/Seasons$/.exec(p))) {
    const how = takeFault('seasons');
    if (how) return sendFault(how, req, res);
    const list = withoutMissing((children.get(m[1]) ?? []).map((i) => items.get(i)), q);
    return send(res, 200, { Items: list.map((i) => decorate(i)), TotalRecordCount: list.length });
  }
  if ((m = /^\/Shows\/([0-9a-f]+)\/Episodes$/.exec(p))) {
    // Folgen einer Staffel eigens festhalten bzw. scheitern lassen (Wechsel der Staffel, "Folgen nicht geladen"; Plan-Apple-B115 N2)
    await episodesGate.wait();
    const how = takeFault('episodes');
    if (how) return sendFault(how, req, res);
    const seasonId = q.get('seasonId');
    let eps = withoutMissing([...items.values()].filter((i) => i.Type === 'Episode' && i.SeriesId === m[1]), q);
    eps.sort((a, b) => a.ParentIndexNumber - b.ParentIndexNumber || a.IndexNumber - b.IndexNumber);
    if (seasonId) eps = eps.filter((e) => e.SeasonId === seasonId);
    // Ab dieser Folge (Jellyfin: SkipWhile); eine unbekannte laesst nichts uebrig, eine Nebenfassung beginnt ab Jellyfin 12 bei ihrer Folge
    const from = (state.perVersion && MAIN_OF.get(q.get('startItemId'))) || q.get('startItemId');
    if (from) {
      const i = eps.findIndex((e) => e.Id === from);
      eps = i < 0 ? [] : eps.slice(i);
    }
    const total = eps.length;
    if (Number(q.get('limit')) > 0) eps = eps.slice(0, Number(q.get('limit')));
    return send(res, 200, { Items: eps.map((i) => decorate(i, { detail: wantsSources(q) })), TotalRecordCount: total });
  }
  // Die Kollektionen eines Titels, wie an Jellyfin 12.4 gemessen: leer ohne eine, fuer Folgen und fuer eine Kollektion selbst; eine unbekannte Kennung gibt 400
  if ((m = /^\/Items\/([0-9a-f]+)\/Collections$/.exec(p))) {
    state.log.push({ at: '/Items collections', id: m[1] });
    await collectionsGate.wait();
    await sleep(state.delays.collections);
    const how = takeFault('collections');
    if (how) return sendFault(how, req, res);
    const it = entry(m[1]);
    if (!it) return send(res, 400, { Message: 'Unbekannte Kennung' });
    const sets = [...items.values()].filter((i) => i.Type === 'BoxSet' && children.get(i.Id)?.includes(it.Id));
    return send(res, 200, { Items: sets.slice(0, Number(q.get('limit')) || undefined).map((i) => decorate(i)), TotalRecordCount: sets.length, StartIndex: 0 });
  }
  if ((m = /^\/Items\/([0-9a-f]+)\/Similar$/.exec(p))) {
    const it = entry(m[1]);
    const list = [...items.values()].filter((i) => i.Type === it?.Type && i.Id !== m[1]).slice(0, 12);
    return send(res, 200, { Items: list.map((i) => decorate(i)), TotalRecordCount: list.length });
  }
  if (p === '/Genres') {
    const set = new Set();
    for (const i of items.values()) (i.Genres ?? []).forEach((g) => set.add(g));
    return send(res, 200, { Items: [...set].sort().map((Name) => ({ Name, Id: id32(Name) })) });
  }
  if ((m = /^\/(?:UserPlayedItems|Users\/[0-9a-f]+\/PlayedItems)\/([0-9a-f]+)$/.exec(p))) {
    const fault = takeFault('played'); // Gesehen scheitert (tools/shots/detail-head.js: die Detailseite nimmt ihren Stand zurueck)
    if (fault) return sendFault(fault, req, res);
    // Wie Jellyfin: eine Serie, Staffel oder Kollektion gibt es an alles darin weiter; weitere Teile eines Films nicht (sie sind eigene Eintraege)
    for (const id of new Set([m[1], ...leavesOf(m[1])])) markPlayed(id, method === 'POST');
    return send(res, 200, { Played: method === 'POST' });
  }
  if ((m = /^\/(?:UserFavoriteItems|Users\/[0-9a-f]+\/FavoriteItems)\/([0-9a-f]+)$/.exec(p))) {
    await favoritesGate.wait();
    const fault = takeFault('favorites');
    if (fault) return sendFault(fault, req, res);
    if (method === 'POST') state.fav.add(m[1]);
    else state.fav.delete(m[1]);
    return send(res, 200, { IsFavorite: method === 'POST' });
  }
  if ((m = /^\/Items\/([0-9a-f]+)\/PlaybackInfo$/.exec(p)) && method === 'POST') {
    const b = await readBody(req);
    if (state.delays.playbackInfo) await new Promise((r) => setTimeout(r, state.delays.playbackInfo));
    const fault = takeFault('plan');
    if (fault) return sendFault(fault, req, res);
    const item = entry(m[1]);
    if (!item?.MediaSources) return send(res, 200, { MediaSources: [], ErrorCode: 'NoCompatibleStream' });
    // Die verlangte Fassung; ohne Angabe die erste, ab Jellyfin 12 die des Eintrags selbst (MediaInfoHelper.SortMediaSources)
    const sources = sourcesOf(item);
    const src = { ...(sources.find((s) => s.Id === (b.MediaSourceId ?? (state.perVersion ? item.Id : null))) ?? sources[0]) };
    // Wie Jellyfin (MediaInfoHelper): Spurnummern gelten nur zusammen mit der Kennung ihrer Fassung, sonst die Vorgabe des Servers
    const asked = b.MediaSourceId === src.Id ? b : { ...b, AudioStreamIndex: undefined, SubtitleStreamIndex: undefined };
    const track = (type, index) => src.MediaStreams.find((s) => s.Type === type && s.Index === index);
    const subtitle = track('Subtitle', asked.SubtitleStreamIndex ?? src.DefaultSubtitleStreamIndex);
    // Ton und Bilduntertitel aus einer eigenen Datei kommen nur umgewandelt an, Text als Datei
    const onlyConverted = track('Audio', asked.AudioStreamIndex ?? src.DefaultAudioStreamIndex)?.IsExternal || (subtitle?.IsExternal && isPicture(subtitle));
    const file = (s) => `/Videos/${item.Id}/${src.Id}/Subtitles/${s.Index}/0/Stream.${subtitleFormat(s.Codec, b.DeviceProfile)}`;
    const delivered = (s) => ({ ...s, DeliveryMethod: 'External', DeliveryUrl: file(s) });
    src.MediaStreams = src.MediaStreams.map((s) => (s.IsExternal && s.Type === 'Subtitle' && !isPicture(s) ? delivered(s) : s));
    // Wie Jellyfin: die Fern-Grenze des Servers gilt zusaetzlich zu dem, was der Client verlangt (die kleinere zaehlt), sonst kein Direct Play
    const remoteLimit = effectiveRemoteLimit();
    const maxBitrate = remoteLimit > 0 ? Math.min(b.MaxStreamingBitrate ?? remoteLimit, remoteLimit) : b.MaxStreamingBitrate;
    const limited = maxBitrate && maxBitrate < src.Bitrate;
    const converted = limited || onlyConverted || b.EnableDirectPlay === false;
    if (converted) Object.assign(src, { SupportsDirectPlay: false, SupportsDirectStream: false });
    // Wie Jellyfin nennt er den Umwandler auch, wenn die Anfrage ihn ausschliesst (EnableTranscoding=false), nur einem Konto ohne das Recht dazu nicht
    if (converted && state.limits.convert) {
      // Wie Jellyfin (StreamInfo.ToUrl): das Token steht als ApiKey in der Adresse; die App nimmt es heraus (Kopf statt Adresse, Plan Q5)
      src.TranscodingUrl = transcodingUrl(item, src, asked, maxBitrate ?? b.DeviceProfile?.MaxStreamingBitrate ?? 8_000_000, limited);
      src.TranscodingSubProtocol = 'hls';
      // Wie Jellyfin: ein gewaehlter Textuntertitel kommt als eigene Datei
      src.MediaStreams = src.MediaStreams.map((s) =>
        s.Type === 'Subtitle' && s.Index === asked.SubtitleStreamIndex && !isPicture(s) && !s.DeliveryUrl
          ? { ...delivered(s), DeliveryUrl: `${delivered(s).DeliveryUrl}?ApiKey=${TOKEN}` }
          : s
      );
    }
    // Wie Jellyfin: gewaehlte Spuren werden zur Vorgabe
    if (asked.AudioStreamIndex != null) src.DefaultAudioStreamIndex = asked.AudioStreamIndex;
    if (asked.SubtitleStreamIndex != null) src.DefaultSubtitleStreamIndex = asked.SubtitleStreamIndex;
    state.log.push({
      at: 'PlaybackInfo',
      itemId: item.Id,
      mediaSourceId: b.MediaSourceId ?? null,
      hasProfile: !!b.DeviceProfile,
      directPlayProfiles: b.DeviceProfile?.DirectPlayProfiles,
      maxBitrate: b.MaxStreamingBitrate,
      profileMaxBitrate: b.DeviceProfile?.MaxStreamingBitrate,
      startTicks: b.StartTimeTicks,
      audioIndex: b.AudioStreamIndex,
      subtitleIndex: b.SubtitleStreamIndex,
      enableDirectPlay: b.EnableDirectPlay,
      maxAudioChannels: b.DeviceProfile?.TranscodingProfiles?.[0]?.MaxAudioChannels,
      transcodingProfiles: b.DeviceProfile?.TranscodingProfiles,
      codecProfiles: b.DeviceProfile?.CodecProfiles
    });
    return send(res, 200, { MediaSources: [src], PlaySessionId: 'mock-session' });
  }
  if ((m = /^\/MediaSegments\/([0-9a-f]+)$/.exec(p))) {
    const fault = takeFault('segments');
    if (fault) return sendFault(fault, req, res);
    const it = entry(m[1]);
    // Folgen: Rueckblick 0-12 s, Intro 20-85 s und ein Abspann bis ans Ende (5340-5400 s; der mpv-Simulator spielt 5400 s, FAKE_DURATION)
    const segs =
      it?.Type === 'Episode'
        ? [
            { Id: id32(`recap${m[1]}`), ItemId: m[1], Type: 'Recap', StartTicks: 0, EndTicks: 12 * TICKS },
            { Id: id32(`seg${m[1]}`), ItemId: m[1], Type: 'Intro', StartTicks: 20 * TICKS, EndTicks: 85 * TICKS },
            { Id: id32(`outro${m[1]}`), ItemId: m[1], Type: 'Outro', StartTicks: 5340 * TICKS, EndTicks: 5400 * TICKS }
          ]
        : [];
    return send(res, 200, { Items: segs, TotalRecordCount: segs.length });
  }
  // ---------- Verwaltung: nur mit state.admin, sonst 403 wie bei einem normalen Benutzer ----------
  const adminPath =
    p === '/System/Info' ||
    p === '/Library/Refresh' ||
    p === '/System/Restart' ||
    p === '/System/Shutdown' ||
    p === '/ScheduledTasks' ||
    p === '/Sessions' ||
    p === '/System/ActivityLog/Entries' ||
    p === '/Users' ||
    p === '/Users/New' ||
    /^\/ScheduledTasks\/Running\/[0-9a-f]+$/.test(p) ||
    /^\/Users\/[0-9a-f]+(\/Policy|\/Password)?$/.test(p) ||
    /^\/Items\/RemoteSearch\//.test(p) ||
    (/^\/Items\/[0-9a-f]+$/.test(p) && method !== 'GET');
  if (adminPath) {
    if (!state.admin) {
      state.log.push({ at: `admin-denied ${method} ${p}` });
      return send(res, 403, { Message: 'Forbidden' });
    }
    const ad = (state.adminData ??= freshAdminData());
    const log = (extra = {}) => state.log.push({ at: `admin ${method} ${p}`, ...extra });
    if (p === '/System/Info') return send(res, 200, { ServerName: 'Mock Jellyfin', Version: '10.10.3', ProductName: 'Jellyfin Server', OperatingSystem: 'Windows', OperatingSystemDisplayName: 'Windows 11', Id: SERVER_ID, LocalAddress: 'http://127.0.0.1:8097', HasPendingRestart: false, CanSelfRestart: true, StartupWizardCompleted: true });
    if (p === '/Library/Refresh' && method === 'POST') {
      ad.refreshes++;
      log();
      return send(res, 204, '');
    }
    if (p === '/System/Restart' && method === 'POST') {
      ad.restarts++;
      log();
      return send(res, 204, '');
    }
    if (p === '/System/Shutdown' && method === 'POST') {
      ad.shutdowns++;
      log();
      return send(res, 204, '');
    }
    if (p === '/ScheduledTasks') {
      await sleep(state.delays.tasks);
      return send(res, 200, ad.tasks.filter((x) => !x.IsHidden || q.get('isHidden') !== 'false'));
    }
    if ((m = /^\/ScheduledTasks\/Running\/([0-9a-f]+)$/.exec(p))) {
      const task = ad.tasks.find((x) => x.Id === m[1]);
      if (!task) return send(res, 404, { Message: 'Task not found' });
      task.State = method === 'POST' ? 'Running' : 'Idle';
      task.CurrentProgressPercentage = method === 'POST' ? 1 : undefined;
      log();
      return send(res, 204, '');
    }
    if (p === '/Sessions') return send(res, 200, ad.sessions);
    if (p === '/System/ActivityLog/Entries') return send(res, 200, { Items: ad.activity.slice(0, Number(q.get('limit') ?? 50)), TotalRecordCount: ad.activity.length, StartIndex: 0 });
    if (p === '/Users' && method === 'GET') return send(res, 200, ad.users);
    if (p === '/Users/New' && method === 'POST') {
      const b = await readBody(req);
      if (!b.Name || ad.users.some((u) => u.Name.toLowerCase() === String(b.Name).toLowerCase())) return send(res, 400, { Message: 'Benutzername existiert schon' });
      const u = { Id: id32(`user-${b.Name}`), Name: b.Name, HasPassword: !!b.Password, LastLoginDate: null, LastActivityDate: null, Policy: { IsAdministrator: false, IsDisabled: false, EnableMediaPlayback: true } };
      ad.users.push(u);
      log({ name: b.Name, hasPassword: !!b.Password });
      return send(res, 200, u);
    }
    if ((m = /^\/Users\/([0-9a-f]+)$/.exec(p))) {
      const u = ad.users.find((x) => x.Id === m[1]);
      if (!u) return send(res, 404, { Message: 'User not found' });
      if (method === 'DELETE') {
        ad.users.splice(ad.users.indexOf(u), 1);
        log({ userId: u.Id });
        return send(res, 204, '');
      }
      return send(res, 200, u);
    }
    if ((m = /^\/Users\/([0-9a-f]+)\/Policy$/.exec(p)) && method === 'POST') {
      const u = ad.users.find((x) => x.Id === m[1]);
      if (!u) return send(res, 404, { Message: 'User not found' });
      const b = await readBody(req);
      u.Policy = { ...u.Policy, ...b };
      log({ userId: u.Id, isDisabled: b.IsDisabled, keepsOtherFields: 'EnableMediaPlayback' in b });
      return send(res, 204, '');
    }
    if ((m = /^\/Users\/([0-9a-f]+)\/Password$/.exec(p)) && method === 'POST') {
      const u = ad.users.find((x) => x.Id === m[1]);
      if (!u) return send(res, 404, { Message: 'User not found' });
      const b = await readBody(req);
      if (b.ResetPassword) u.HasPassword = false;
      else if (b.NewPw) u.HasPassword = true;
      log({ userId: u.Id, reset: !!b.ResetPassword, newPw: b.NewPw ? '(gesetzt)' : undefined });
      return send(res, 204, '');
    }
    if ((m = /^\/Items\/RemoteSearch\/(Movie|Series)$/.exec(p)) && method === 'POST') {
      const b = await readBody(req);
      log({ type: m[1], name: b.SearchInfo?.Name, year: b.SearchInfo?.Year, itemId: b.ItemId });
      return send(res, 200, ad.remoteResults);
    }
    if ((m = /^\/Items\/RemoteSearch\/Apply\/([0-9a-f]+)$/.exec(p)) && method === 'POST') {
      const b = await readBody(req);
      const it = items.get(m[1]);
      if (!it) return send(res, 404, { Message: 'Item not found' });
      it.Name = b.Name || it.Name;
      if (b.ProductionYear) it.ProductionYear = b.ProductionYear;
      log({ itemId: m[1], name: b.Name, query: Object.fromEntries(q) });
      return send(res, 204, '');
    }
    if ((m = /^\/Items\/([0-9a-f]+)$/.exec(p))) {
      const it = items.get(m[1]);
      if (!it) return send(res, 404, { Message: 'Item not found' });
      if (method === 'POST') {
        const b = await readBody(req);
        for (const k of ['Name', 'OriginalTitle', 'Overview', 'OfficialRating', 'ProductionYear', 'Taglines', 'Genres', 'Tags']) if (k in b) it[k] = b[k];
        log({ itemId: m[1], fields: Object.keys(b).length, name: b.Name, keepsPeople: Array.isArray(b.People) && b.People.length > 0 });
        return send(res, 204, '');
      }
      if (method === 'DELETE') {
        items.delete(m[1]);
        for (const list of children.values()) {
          const i = list.indexOf(m[1]);
          if (i >= 0) list.splice(i, 1);
        }
        ad.deleted.push(m[1]);
        log({ itemId: m[1] });
        return send(res, 204, '');
      }
    }
  }
  // Einen Eintrag zum Bearbeiten laden (wie Jellyfin: der ganze Eintrag; nur Administratoren duerfen ihn bearbeiten, lesen darf jeder)
  if ((m = /^\/(?:Users\/[0-9a-f]+\/)?Items\/([0-9a-f]+)$/.exec(p)) && method === 'GET') {
    const it = entry(m[1]);
    if (!it) return send(res, 404, { Message: 'Item not found' });
    return send(res, 200, decorate(it, { detail: true }));
  }
  if ((m = /^\/Items\/([0-9a-f]+)\/Refresh$/.exec(p)) && method === 'POST') {
    state.log.push({ at: 'Refresh', itemId: m[1], query: Object.fromEntries(q) });
    if (state.refreshForbidden) return send(res, 403, { Message: 'Forbidden' });    // Person ohne Angaben: der Server holt sie (bei Jellyfin von TMDB) und liefert sie beim naechsten Lesen
    const person = persons.get(m[1]);
    if (person?.refill) {
      Object.assign(person, person.refill);
      delete person.refill;
    }

    return send(res, 204, '');
  }
  if (p.startsWith('/Sessions/')) {
    const b = method === 'POST' ? await readBody(req) : {};
    state.log.push({ at: p, ...b });
    const fault = p.endsWith('/Stopped') ? takeFault('reports') : null; // angekommen, aber nicht gemerkt
    if (fault) return sendFault(fault, req, res);
    if (b.ItemId && (state.variants || p.endsWith('/Stopped'))) remember(p, b);
    // Was die App selbst meldet: Faehigkeiten (steuerbar?) und ihre Wiedergabe (fuer ihre eigene Sitzung in GET /Sessions)
    if (p === '/Sessions/Capabilities/Full') state.capabilities = b;
    if (p === '/Sessions/Playing' && b.ItemId) state.selfPlay = { itemId: b.ItemId, ticks: b.PositionTicks ?? 0, paused: false };
    if (p === '/Sessions/Playing/Progress' && state.selfPlay && b.ItemId === state.selfPlay.itemId) Object.assign(state.selfPlay, { ticks: b.PositionTicks ?? state.selfPlay.ticks, paused: !!b.IsPaused });
    if (p === '/Sessions/Playing/Stopped') state.selfPlay = null;
    if (p.endsWith('/Stopped') && state.delays.stopped) await new Promise((r) => setTimeout(r, state.delays.stopped));
    return send(res, 204, '');
  }
  // Weitere Teile eines Films aus mehreren Dateien (/__debug/variants): nur "Paper Moons" hat einen zweiten
  if ((m = /^\/Videos\/([0-9a-f]+)\/AdditionalParts$/.exec(p)) && method === 'GET') {
    const parent = items.get(m[1]);
    state.log.push({ at: 'AdditionalParts', itemId: m[1] });
    const fault = takeFault('parts');
    if (fault) return sendFault(fault, req, res);
    if (!(state.variants && parent?.Type === 'Movie' && parent.Name === VARIANT_PARTS && !parent.PartOf)) return send(res, 200, { Items: [], TotalRecordCount: 0 });
    return send(res, 200, { Items: [decorate(secondPart(parent), { detail: true })], TotalRecordCount: 1 }); // wie Jellyfin samt Mediendateien
  }
  if (/^\/Videos\/[0-9a-f]+\/stream(\.\w+)?$/.test(p)) return serveVideo(req, res);
  if ((m = /^\/Videos\/[0-9a-f]+\/[0-9a-f]+\/Subtitles\/\d+\/\d+\/Stream\.(\w+)$/.exec(p))) {
    state.log.push({ at: 'subtitle', format: m[1], hasAuthHeader: /Token="/.test(req.headers.authorization ?? '') });
    await subtitleGate.wait();
    await sleep(state.delays.subtitles);
    const how = takeFault('subtitles');
    if (how) return sendFault(how, req, res);
    if (['srt', 'subrip'].includes(m[1])) return send(res, 200, srt(), 'application/x-subrip');
    if (['vtt', 'webvtt'].includes(m[1])) return send(res, 200, vtt(), 'text/vtt');
    return send(res, 400, `Mock: Untertitel nicht als ${m[1]}`, 'text/plain');
  }
  // Ende einer Umsetzung (Plan P20, X6): mitgeschrieben, damit sich pruefen laesst, dass nur die eigene beendet wird und erst nach der Meldung der Stelle
  if (p === '/Videos/ActiveEncodings') {
    state.log.push({ at: 'ActiveEncodings', method, deviceId: q.get('deviceId'), playSessionId: q.get('playSessionId') });
    return send(res, 204, '');
  }
  return send(res, 404, { Message: `Mock: ${method} ${p} nicht implementiert` });
});

server.on('upgrade', onUpgrade);
server.on('connection', (socket) => {
  mockSockets.add(socket);
  socket.on('close', () => mockSockets.delete(socket));
});

if (require.main === module) {
  server.listen(PORT, '127.0.0.1', () => console.log(`Mock-Jellyfin laeuft auf http://127.0.0.1:${PORT}  (Benutzer: demo / Passwort: demo)`));
}

/** Setzt die Verwaltungsdaten zurueck (Benutzer, Aufgaben ...) und schaltet sie frei oder aus. */
function setAdmin(on) {
  state.admin = !!on;
  state.adminData = on ? freshAdminData() : null;
}

module.exports = {
  server, TOKEN, USER, PORT, state, items, persons, children, add, MOVIES_VIEW, SHOWS_VIEW, addMovies, SEERR, effectiveRemoteLimit, setAdmin, resetSeerr, fileTracks, secondVersionId
};
