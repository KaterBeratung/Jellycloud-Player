/* Gemeinsames Modul: was die App anfragt, wenn der Server umwandeln muss (Apple: PlaybackPlanner.copiesVideo, fittingLimits, avoidingTinyLastSegment;
   Android: PlaybackRules in core/Playback.kt, dieselben Testfaelle; dort zaehlen auch die Bedingungen der Decoder, das Profil fuer mpv stellt keine).
   Reine Regeln, gelesen aus der Antwort auf PlaybackInfo; angewandt beim Planen der Wiedergabe unter Windows (src/main/player.js _prepare).
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCTranscodeRules); braucht src/shared/media-tags.js. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(require('./media-tags'));
  else root.JCTranscodeRules = factory(root.JCMediaTags);
})(typeof self !== 'undefined' ? self : this, function (MediaTags) {
  'use strict';

  /** Gruende, die gegen das Bild selbst sprechen (VideoCodecNotSupported, RefFramesNotSupported ...): dann kodiert der Server es neu. */
  const AGAINST_VIDEO = ['Video', 'RefFrames', 'Anamorphic', 'Interlaced'];
  /** Der Ton wird in Stufen von 64 kbit/s begrenzt. Unter diesen Werten klaenge er hoerbar schlechter: dann lieber Stereo, zuletzt ein kleineres Bild. */
  const AUDIO_STEP = 64_000;
  const LEAST_AUDIO = { surround: 384_000, stereo: 192_000 };
  const videoOf = (source) => (source?.MediaStreams ?? []).find((s) => s.Type === 'Video') ?? null;

  /**
   * Was der Server in der Adresse seines Stroms nennt: { reasons, video, audio, channels, audioIndex, burnsIn }; video und audio: Ziele in bit/s (0 = nicht
   * genannt), channels: Kanaele beim Umwandeln des Tons, burnsIn: ein Untertitel kommt ins Bild (das nennt Jellyfin nicht als Grund).
   */
  function targets(source) {
    const q = MediaTags.streamQuery(source?.TranscodingUrl);
    return {
      reasons: MediaTags.transcodeReasons(source?.TranscodingUrl),
      video: Number(q.videobitrate) || 0,
      audio: Number(q.audiobitrate) || 0,
      channels: Number(q.transcodingmaxaudiochannels) || Infinity,
      audioIndex: Number(q.audiostreamindex ?? NaN),
      burnsIn: q.subtitlemethod === 'Encode' && Number(q.subtitlestreamindex) >= 0
    };
  }
  const overBitrate = (t) => t.reasons.some((r) => /bitrate/i.test(r));
  /** Kodiert der Server das Bild neu, gleich bei welcher Datenrate? */
  const againstVideo = (t) => t.burnsIn || t.reasons.some((r) => AGAINST_VIDEO.some((a) => r.startsWith(a)));

  /**
   * Kopiert der Server das Bild dieser Antwort (HLS)? Ja, wenn nichts gegen das Bild selbst spricht und seine Datenrate unter dem Ziel liegt (VideoBitrate der
   * Adresse; Jellyfin EncodingHelper.CanStreamCopyVideo). Ohne bekannte Datenrate des Bildes nein.
   */
  function copiesVideo(source) {
    const t = targets(source);
    const rate = Number(videoOf(source)?.BitRate);
    return rate > 0 && rate <= t.video && !againstVideo(t);
  }

  /**
   * Sprengt nur der Ton die Grenze? Jellyfin teilt sie auf: zuerst der Ton (Mehrkanal nach AAC 640 kbit/s), das Bild bekommt den Rest. Liegt die Bildspur nur
   * wenig ueber diesem Rest, kodiert der Server sie neu, und 4K und HDR gehen fuer ein paar hundert kbit/s Ton verloren. Reicht der Platz neben der
   * unveraenderten Bildspur fuer guten Ton: { audioBitrate } in bit/s, bei zu wenig Platz fuer Mehrkanal mit audioChannels: 2 (Stereo, seit 1.2.117), sonst
   * null. Beide Ziele zusammen sind die Grenze, die der Server angewandt hat; sie wird nie ueberschritten, und der Ton liegt immer unter dem, was der Server
   * selbst gewaehlt hat (sonst haette das Bild gepasst).
   */
  function fittingAudio(source) {
    const t = targets(source);
    const rate = Number(videoOf(source)?.BitRate);
    if (!overBitrate(t) || againstVideo(t) || !(rate > t.video) || !(t.video > 0)) return null;
    const audioBitrate = Math.floor((t.video + t.audio - rate) / AUDIO_STEP) * AUDIO_STEP;
    const track = source.MediaStreams.find((s) => s.Type === 'Audio' && s.Index === t.audioIndex) ?? MediaTags.defaultAudio(source);
    const channels = Math.min(Number(track?.Channels) || Infinity, t.channels);
    if (audioBitrate < LEAST_AUDIO.stereo) return null;
    return channels > 2 && audioBitrate < LEAST_AUDIO.surround ? { audioBitrate, audioChannels: 2 } : { audioBitrate };
  }

  /**
   * Muss der Server das Bild wegen der Datenrate neu kodieren: eine Hoehe, die zur Datenrate passt (bis 4,5 Mbit/s 720p, bis 10 Mbit/s 1080p mit hoechstens
   * 30 Bildern je Sekunde, bis 20 Mbit/s 1440p), { height, framerate }, je null ohne Grenze. Sonst, und wenn er das Bild kopiert, null: dann darf nichts
   * Kleineres angefragt werden, die Anfrage erzwaenge erst das Neukodieren, und 4K und HDR gingen verloren.
   */
  function fittingLimits(source) {
    const t = targets(source);
    if (!overBitrate(t) || !(t.video > 0) || copiesVideo(source)) return null;
    const video = videoOf(source);
    const mbps = t.video / 1_000_000;
    const fits = mbps < 4.5 ? 720 : mbps < 10 ? 1080 : mbps < 20 ? 1440 : null;
    const height = fits && Number(video?.Height) > fits ? fits : null;
    const framerate = mbps < 10 && Number(video?.RealFrameRate ?? video?.AverageFrameRate) > 31 ? 30 : null;
    return height || framerate ? { height, framerate } : null;
  }

  /**
   * Was die App nach der ersten Antwort noch anfragt, der Reihe nach: { audioBitrate, audioChannels } (nur der Ton sprengt die Grenze; audioChannels nur, wenn
   * er dafuer Stereo werden muss), sonst { height, framerate } (das Bild selbst ist zu gross). Leer: die erste Antwort gilt. Es zaehlt die erste Anfrage, deren
   * Antwort bringt, was sie soll (delivers); keine: die erste Antwort.
   * keepPicture = false: Rueckfall nach einem Fehler, dann wird nichts dafuer getan, dass gerade das Bild bleibt, das sich nicht abspielen liess.
   */
  const alternatives = (source, { keepPicture = true } = {}) => [keepPicture && fittingAudio(source), fittingLimits(source)].filter(Boolean);
  /** Bringt die Antwort, was mit diesen Grenzen angefragt war? Weniger Ton nur, wenn das Bild dafuer wirklich unveraendert kommt. */
  const delivers = (limits, source) => !limits.audioBitrate || copiesVideo(source);

  /**
   * Wie geliefert wird, fuer die Anzeige (Detailseite, Player): kopiert der Server das Bild und wandelt nur Ton oder Verpackung, ist es ein Direct Stream, 4K
   * und HDR kommen an (Apple: PlaybackOutlook; Android: PlaybackRules.outlook). Jellyfin selbst nennt auch das "Transcode" (method).
   */
  const shownMethod = (method, source) => (method === 'Transcode' && copiesVideo(source) ? 'DirectStream' : method);

  /**
   * Jellyfin teilt die Laufzeit in Stuecke von 3 s (Neukodieren) bzw. 6 s (Umverpacken). Ist der Rest am Ende kuerzer als ein Bild, erzeugt ffmpeg das letzte
   * Stueck nie, und der Server startet beim Nachfragen neu: dann eine Stuecklaenge ohne solchen Rest. runtimeSec: Laufzeit des Eintrags.
   */
  function avoidingTinyLastSegment(url, runtimeSec) {
    if (!(runtimeSec > 0) || !/\.m3u8(?:[?#]|$)/i.test(url) || 'segmentlength' in MediaTags.streamQuery(url)) return url;
    const tinyRest = (length) => runtimeSec % length > 0.0005 && runtimeSec % length < 0.25;
    if (!tinyRest(3) && !tinyRest(6)) return url;
    const length = [4, 5, 2].find((l) => !tinyRest(l));
    if (!length) return url;
    const hash = url.indexOf('#');
    const head = hash < 0 ? url : url.slice(0, hash);
    return `${head}${head.includes('?') ? '&' : '?'}SegmentLength=${length}${hash < 0 ? '' : url.slice(hash)}`;
  }

  /**
   * Fortsetzen im Strom des Umwandlers: der Player beginnt am Anfang des Stuecks (3 s, bei kopiertem Bild 6), in dem die Startstelle liegt (mpv.js load,
   * atPiece). Wie weit diese vor der gemerkten Stelle liegen muss, damit der Film im Mittel so weit davor beginnt, wie der Ruecksprung (rewind, Sekunden)
   * sagt, und nie dahinter.
   */
  const resumeBack = (rewind, source) => Math.max(0, rewind - (copiesVideo(source) ? 6 : 3) / 2);

  return { targets, copiesVideo, fittingAudio, fittingLimits, alternatives, delivers, shownMethod, avoidingTinyLastSegment, resumeBack };
});
