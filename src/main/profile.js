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

// Untertitel als eigene Datei: nur Formate, die Jellyfin auch schreibt (SubtitleEncoder.TryGetWriter). Was hier fehlt, wandelt es in das erste um, das geht,
// also srt vorn. ASS und SSA wandelt es nie um: ohne sie braennte es sie ins Bild. Bis 1.2.128 standen auch SAMI und MicroDVD hier; der Server nannte dann eine
// Adresse, unter der er nur einen Fehler lieferte, und der Untertitel fehlte
const SUB_FILE_FORMATS = ['srt', 'subrip', 'ass', 'ssa', 'vtt', 'webvtt'];
/**
 * Behaelter, die nur eine Liste von Adressen sind (eine .strm auf eine Sendung im Netz). Die oeffnet der Server, nie mpv: es schickte das Token an jede Adresse
 * darin (gemessen), und eine relative fuehrte zum falschen Rechner. Jellyfin 12.4 haelt es von sich aus so (StreamBuilder, ManifestContainers), aeltere nicht.
 */
const LISTS = ['hls', 'applehttp', 'dash'];
const isList = (source) => String(source.Container ?? '').toLowerCase().split(',').some((c) => LISTS.includes(c));
/** Matroska, dazu gehoert WebM (mpv.js load, matroska). */
const isMatroska = (source) => /\b(mkv|matroska|webm)\b/i.test(source.Container ?? '');

/** Untertitel in der Datei selbst: die liest mpv ohne den Server. */
const EMBEDDED_SUB_FORMATS = [...SUB_FILE_FORMATS, 'smi', 'sami', 'ttml', 'sub', 'microdvd', 'pgs', 'pgssub', 'dvdsub', 'dvbsub', 'idx'];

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
    // Leere Container-/Codec-Listen bedeuten bei Jellyfin: alles ist erlaubt; mit "-" davor: alles ausser diesen.
    DirectPlayProfiles: [{ Type: 'Video', Container: `-${LISTS.join()}` }, { Type: 'Audio' }],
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
    SubtitleProfiles: [...SUB_FILE_FORMATS.map((Format) => ({ Format, Method: 'External' })), ...EMBEDDED_SUB_FORMATS.map((Format) => ({ Format, Method: 'Embed' }))]
  };
}

class PlaybackError extends Error {
  constructor(message, code = 'PlaybackError') {
    super(message);
    this.name = 'PlaybackError';
    this.code = code;
  }
}

/** Warum der Server nichts zum Abspielen nennt, in der Sprache der App. Der Hinweis auf der Seite zeigt nur den ersten Satz (connection-trouble.js brief). */
const errorText = (code) =>
  ({
    NotAllowed: text('Dieses Konto darf den Titel nicht abspielen.', 'This account isn’t allowed to play this title.'),
    NoCompatibleStream: text('Der Server hat keine abspielbare Quelle geliefert.', 'The server didn’t provide a playable source.'),
    ForeignStream: text('Der Stream liegt außerhalb des angemeldeten Servers.', 'The stream is outside the signed-in server.'),
    OnlyTranscoded: text('Der Titel braucht Transcoding, das aber ausgeschaltet ist. Einschalten kannst du es unter Einstellungen\u00A0› Netzwerk.', 'This title needs transcoding, which is turned off. You can turn it on in Settings\u00A0› Network.'),
    RateLimitExceeded: text('Auf dem Server laufen zu viele Wiedergaben gleichzeitig.', 'Too many streams are playing on the server at once.')
  })[code] ?? text(`Wiedergabe nicht möglich (${code})`, `Unable to play (${code})`);

function absolute(base, maybeRelative) {
  if (!maybeRelative) return null;
  return /^https?:\/\//i.test(maybeRelative) ? maybeRelative : `${base}${maybeRelative.startsWith('/') ? '' : '/'}${maybeRelative}`;
}

/** Liegt die Adresse beim Server selbst (gleiches Schema, gleicher Rechner und Port)? */
function onServer(base, url) {
  try {
    return new URL(url).origin === new URL(base).origin;
  } catch {
    return false;
  }
}

/**
 * Waehlt aus der PlaybackInfo-Antwort die Quelle und die URL, die mpv oeffnen soll.
 * Das Token steht nie in der URL, mpv bekommt es als Header: auch nicht in der Adresse des Stroms und der Untertitel, an die Jellyfin es als
 * ApiKey haengt (withoutAccessToken, Plan Q5).
 * method: PlayMethod von Jellyfin (Meldungen an den Server, Spuren); shownMethod: wie geliefert wird, fuer die Anzeige (Direct Stream, wenn das Bild bleibt).
 * allowTranscode false: der Strom des Umwandlers bleibt aus. Der Server nennt ihn auch dann, wenn die Anfrage ihn ausschliesst (MediaInfoHelper prueft nur, ob
 * das Konto umwandeln lassen darf).
 */
function resolvePlayback({ info, base, itemId, mediaSourceId, deviceId, forceTranscode = false, allowTranscode = true }) {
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
  const asFile = !isList(source);
  if (source.SupportsDirectPlay && asFile && !forceTranscode) {
    method = 'DirectPlay';
    url = `${base}/Videos/${itemId}/stream?${q}`;
  } else if (source.TranscodingUrl && allowTranscode) {
    method = source.SupportsDirectStream && !forceTranscode ? 'DirectStream' : 'Transcode';
    url = withoutAccessToken(absolute(base, source.TranscodingUrl));
    if (!onServer(base, url)) throw new PlaybackError(errorText('ForeignStream'), 'ForeignStream'); // mpv schickte das Token auch dorthin
    isHls = true;
  } else if (source.SupportsDirectStream && asFile) {
    method = 'DirectStream';
    url = `${base}/Videos/${itemId}/stream?${q}`;
  } else {
    const code = allowTranscode ? 'NoCompatibleStream' : 'OnlyTranscoded';
    throw new PlaybackError(errorText(code), code);
  }

  const streams = source.MediaStreams ?? [];
  const isTranscode = method === 'Transcode';
  // Direct Play: eingebettete Untertitel liest mpv selbst aus der Datei, nur Dateien neben dem Video kommen per URL.
  // Baut der Server den Strom (HLS), stecken darin keine Untertitel: er liefert auch die eingebetteten Textuntertitel als eigene Datei.
  // Fuer einen Untertitel, der im Netz liegt (.strm), nennt Jellyfin dessen eigene Adresse. Er bleibt weg: mpv schickte das Token auch dorthin.
  const external = streams
    .filter((s) => s.Type === 'Subtitle' && s.DeliveryUrl && (isHls || s.IsExternal) && (s.DeliveryMethod === 'External' || (!s.DeliveryMethod && s.IsExternal)))
    .map((s) => ({
      index: s.Index,
      url: withoutAccessToken(absolute(base, s.DeliveryUrl)),
      title: s.DisplayTitle || s.Title || s.Language || 'Extern',
      lang: s.Language || ''
    }))
    .filter((s) => onServer(base, s.url));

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

/**
 * Die Spuren dieser Art, die in der Datei selbst stecken, in ihrer Reihenfolge. Zeigt eine Bibliothek nur Text- oder nur Bilduntertitel, streicht Jellyfin die
 * uebrigen, nachdem es alles lueckenlos nummeriert hat (FFProbeVideoInfo): jede fehlende Nummer ist ein Untertitel, der noch in der Datei steckt, hier null.
 */
function fileStreams(mediaStreams, type) {
  const numbered = [];
  for (const s of mediaStreams ?? []) numbered[s.Index] = s;
  return Array.from(numbered, (s) => s ?? null).filter((s) => (s ? s.Type === type && !s.IsExternal : type === 'Subtitle'));
}

/** mpv nummeriert Spuren je Typ ab 1 in Reihenfolge der Container-Streams; null: die Spur steckt nicht in der Datei. */
function mpvTrackId(mediaStreams, type, streamIndex) {
  const i = fileStreams(mediaStreams, type).findIndex((s) => s !== null && s.Index === streamIndex);
  return i >= 0 ? i + 1 : null;
}

// Beschreibung der Medien (Badges wie bei Infuse) liegt im gemeinsamen Modul, das auch die Oberflaeche nutzt.
const { describeMedia, resolutionLabel, hdrLabel, audioLabel, pickStreams, langMatches } = require('../shared/media');

module.exports = { buildDeviceProfile, resolvePlayback, PlaybackError, isMatroska, fileStreams, mpvTrackId, describeMedia, resolutionLabel, hdrLabel, audioLabel, pickStreams, langMatches };
