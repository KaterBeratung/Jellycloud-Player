'use strict';

/**
 * Direct-Play-Logik. mpv kann praktisch jedes Format abspielen, deshalb meldet das
 * Geraeteprofil "alles" als Direct Play. Nur wenn die Obergrenze der Anfrage unter der Datei liegt
 * (oder der Server das Medium nicht liefern kann), faellt der Server auf HLS-Transcode zurueck.
 */

const { unlimitedBitrate } = require('../shared/bitrate');
const { text } = require('../shared/app-language');
const { withoutAccessToken } = require('../shared/jellyfin');
const TranscodeRules = require('../shared/transcode-rules');

const TEXT_SUB_FORMATS = ['srt', 'subrip', 'ass', 'ssa', 'vtt', 'webvtt', 'smi', 'sami', 'ttml', 'sub', 'microdvd'];
const IMAGE_SUB_FORMATS = ['pgs', 'pgssub', 'dvdsub', 'dvbsub', 'idx'];

/**
 * maxBitrate: Obergrenze der Anfrage in bit/s (src/shared/bitrate.js planBitrate; ohne Angabe "keine Grenze" als Zahl, Plan P21). Dateien, die unveraendert
 * laufen, sind nie enger begrenzt (MaxStaticBitrate).
 * maxAudioChannels: Kanalzahl, die bei einem Transcode hoechstens geliefert werden soll. Bei Stereo-Ausgabe (2) mischt der
 * Server selbst herunter, statt Surround zu schicken, das am Ende doch nur heruntergemischt wird.
 * maxHeight, maxFramerate: Grenzen beim Neukodieren wegen der Datenrate (src/shared/transcode-rules.js fittingLimits), Pflicht fuer den Server; sonst keine.
 * maxAudioBitrate: hoechste Datenrate des gewandelten Tons in bit/s (fittingAudio); Jellyfin rechnet sie ab, bevor es dem Bild sein Ziel gibt.
 */
function buildDeviceProfile({ maxBitrate = unlimitedBitrate(null), maxAudioChannels = 8, maxHeight = null, maxFramerate = null, maxAudioBitrate = null } = {}) {
  const maxBps = Number.isFinite(+maxBitrate) && +maxBitrate > 0 ? Math.round(+maxBitrate) : unlimitedBitrate(null);
  const audioChannels = String(Math.min(8, Math.max(2, Math.round(Number(maxAudioChannels)) || 8)));
  const atMost = (Property, value) => (value ? [{ Condition: 'LessThanEqual', Property, Value: String(value), IsRequired: true }] : []);
  const limits = (Type, Conditions) => (Conditions.length ? [{ Type, Conditions }] : []);
  return {
    Name: 'Jellycloud Player (mpv)',
    MaxStreamingBitrate: maxBps,
    MaxStaticBitrate: Math.max(1_000_000_000, maxBps),
    MusicStreamingTranscodingBitrate: 384000,
    // Leere Container-/Codec-Listen bedeuten bei Jellyfin: alles ist erlaubt.
    DirectPlayProfiles: [{ Type: 'Video' }, { Type: 'Audio' }],
    TranscodingProfiles: [
      {
        Type: 'Video',
        Container: 'ts',
        Protocol: 'hls',
        Context: 'Streaming',
        VideoCodec: 'hevc,h264',
        AudioCodec: 'aac,ac3,eac3,mp3,opus,flac',
        MaxAudioChannels: audioChannels,
        MinSegments: 1,
        BreakOnNonKeyFrames: true,
        EnableSubtitlesInManifest: false
      },
      { Type: 'Audio', Container: 'mp3', Protocol: 'http', Context: 'Streaming', AudioCodec: 'mp3', MaxAudioChannels: '2' }
    ],
    ContainerProfiles: [],
    CodecProfiles: [...limits('Video', [...atMost('Height', maxHeight), ...atMost('VideoFramerate', maxFramerate)]), ...limits('VideoAudio', atMost('AudioBitrate', maxAudioBitrate))],
    ResponseProfiles: [],
    SubtitleProfiles: [
      ...TEXT_SUB_FORMATS.flatMap((Format) => [
        { Format, Method: 'External' },
        { Format, Method: 'Embed' }
      ]),
      ...IMAGE_SUB_FORMATS.map((Format) => ({ Format, Method: 'Embed' }))
    ]
  };
}

class PlaybackError extends Error {
  constructor(message, code = 'PlaybackError') {
    super(message);
    this.name = 'PlaybackError';
    this.code = code;
  }
}

/** Warum der Server nichts zum Abspielen nennt, in der Sprache der App. */
const errorText = (code) =>
  ({
    NotAllowed: text('Dieses Konto darf den Titel nicht abspielen.', 'This account is not allowed to play this title.'),
    NoCompatibleStream: text('Der Server hat keine abspielbare Quelle geliefert.', 'The server didn’t provide a playable source.'),
    RateLimitExceeded: text('Auf dem Server laufen zu viele Wiedergaben gleichzeitig.', 'Too many streams are playing on the server at once.')
  })[code] ?? text(`Wiedergabe nicht möglich (${code})`, `Unable to play (${code})`);

function absolute(base, maybeRelative) {
  if (!maybeRelative) return null;
  return /^https?:\/\//i.test(maybeRelative) ? maybeRelative : `${base}${maybeRelative.startsWith('/') ? '' : '/'}${maybeRelative}`;
}

/**
 * Waehlt aus der PlaybackInfo-Antwort die Quelle und die URL, die mpv oeffnen soll.
 * Das Token steht nie in der URL, mpv bekommt es als Header: auch nicht in der Adresse des Stroms und der Untertitel, an die Jellyfin es als
 * ApiKey haengt (withoutAccessToken, Plan Q5).
 * method: PlayMethod von Jellyfin (Meldungen an den Server, Spuren); shownMethod: wie geliefert wird, fuer die Anzeige (Direct Stream, wenn das Bild bleibt).
 */
function resolvePlayback({ info, base, itemId, mediaSourceId, deviceId, forceTranscode = false }) {
  const sources = info?.MediaSources ?? [];
  if (!sources.length) {
    const code = info?.ErrorCode ?? 'NoCompatibleStream';
    throw new PlaybackError(errorText(code), code);
  }
  const source = sources.find((s) => s.Id === mediaSourceId) ?? sources[0];
  const q = new URLSearchParams({ static: 'true', mediaSourceId: source.Id, deviceId });
  if (info.PlaySessionId) q.set('playSessionId', info.PlaySessionId);
  if (source.ETag) q.set('tag', source.ETag);
  if (source.LiveStreamId) q.set('liveStreamId', source.LiveStreamId);

  let method;
  let url;
  let isHls = false; // der Server baut den Strom (HLS, auch beim Direct Stream): sein Prozess muss beim Ende beendet werden (Plan P20, X6)
  if (source.SupportsDirectPlay && !forceTranscode) {
    method = 'DirectPlay';
    url = `${base}/Videos/${itemId}/stream?${q}`;
  } else if (source.TranscodingUrl) {
    method = source.SupportsDirectStream && !forceTranscode ? 'DirectStream' : 'Transcode';
    url = withoutAccessToken(absolute(base, source.TranscodingUrl));
    isHls = true;
  } else if (source.SupportsDirectStream) {
    method = 'DirectStream';
    url = `${base}/Videos/${itemId}/stream?${q}`;
  } else {
    throw new PlaybackError(errorText('NoCompatibleStream'), 'NoCompatibleStream');
  }

  const streams = source.MediaStreams ?? [];
  const isTranscode = method === 'Transcode';
  // Direct Play: eingebettete Untertitel liest mpv selbst aus der Datei, nur Dateien neben dem Video kommen per URL.
  // Baut der Server den Strom (HLS), stecken darin keine Untertitel: er liefert auch die eingebetteten Textuntertitel als eigene Datei.
  const external = streams
    .filter((s) => s.Type === 'Subtitle' && s.DeliveryUrl && (isHls || s.IsExternal) && (s.DeliveryMethod === 'External' || (!s.DeliveryMethod && s.IsExternal)))
    .map((s) => ({
      index: s.Index,
      url: withoutAccessToken(absolute(base, s.DeliveryUrl)),
      title: s.DisplayTitle || s.Title || s.Language || 'Extern',
      lang: s.Language || ''
    }));

  return {
    url,
    method,
    shownMethod: TranscodeRules.shownMethod(method, source),
    source,
    playSessionId: info.PlaySessionId ?? null,
    mediaSourceId: source.Id,
    isTranscode,
    isHls,
    externalSubtitles: external,
    defaultAudioIndex: source.DefaultAudioStreamIndex ?? null,
    defaultSubtitleIndex: source.DefaultSubtitleStreamIndex ?? null
  };
}

/** mpv nummeriert Spuren je Typ ab 1 in Reihenfolge der Container-Streams. */
function mpvTrackId(mediaStreams, type, streamIndex) {
  if (streamIndex === null || streamIndex === undefined || streamIndex < 0) return null;
  const list = (mediaStreams ?? []).filter((s) => s.Type === type && !s.IsExternal).sort((a, b) => a.Index - b.Index);
  const i = list.findIndex((s) => s.Index === streamIndex);
  return i >= 0 ? i + 1 : null;
}

function streamIndexFromMpvId(mediaStreams, type, mpvId) {
  if (!mpvId || mpvId < 1) return -1;
  const list = (mediaStreams ?? []).filter((s) => s.Type === type && !s.IsExternal).sort((a, b) => a.Index - b.Index);
  return list[mpvId - 1]?.Index ?? -1;
}

// Beschreibung der Medien (Badges wie bei Infuse) liegt im gemeinsamen Modul, das auch die Oberflaeche nutzt.
const { describeMedia, resolutionLabel, hdrLabel, audioLabel, pickStreams, langMatches } = require('../shared/media');

module.exports = { buildDeviceProfile, resolvePlayback, PlaybackError, mpvTrackId, streamIndexFromMpvId, describeMedia, resolutionLabel, hdrLabel, audioLabel, pickStreams, langMatches };
