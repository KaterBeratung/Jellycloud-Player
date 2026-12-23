/* Gemeinsames Modul: was die App anfragt, wenn der Server umwandeln muss (Apple: PlaybackPlanner.copiesVideo, fittingLimits, avoidingTinyLastSegment;
   Android: PlaybackRules in core/Playback.kt, dieselben Testfaelle). Reine Regeln, gelesen aus der Antwort auf PlaybackInfo; angewandt beim Planen der
   Wiedergabe unter Windows (src/main/player.js _prepare).
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCTranscodeRules); braucht src/shared/media-tags.js. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(require('./media-tags'));
  else root.JCTranscodeRules = factory(root.JCMediaTags);
})(typeof self !== 'undefined' ? self : this, function (MediaTags) {
  'use strict';

  /** Gruende, die gegen das Bild selbst sprechen (VideoCodecNotSupported, RefFramesNotSupported ...): dann kodiert der Server es neu. */
  const AGAINST_VIDEO = ['Video', 'RefFrames', 'Anamorphic', 'Interlaced'];
  const videoOf = (source) => (source?.MediaStreams ?? []).find((s) => s.Type === 'Video') ?? null;

  /**
   * Kopiert der Server das Bild, obwohl er die Datenrate nennt? Ja, wenn nur die Datei als Ganzes ueber der Grenze liegt (schwerer Ton) und das Bild unter
   * sein Ziel passt (videoTarget in bit/s, VideoBitrate der Adresse). Ohne bekannte Datenrate des Bildes nein.
   */
  function copiesVideo(source, reasons, videoTarget) {
    const rate = Number(videoOf(source)?.BitRate);
    if (!(videoTarget > 0) || !(rate > 0)) return false;
    return !reasons.some((r) => AGAINST_VIDEO.some((a) => r.startsWith(a))) && rate <= videoTarget;
  }

  /**
   * Muss der Server das Bild wegen der Datenrate neu kodieren: eine Hoehe, die zur Datenrate passt (bis 4,5 Mbit/s 720p, bis 10 Mbit/s 1080p mit hoechstens
   * 30 Bildern je Sekunde, bis 20 Mbit/s 1440p), { height, framerate }, je null ohne Grenze. Sonst, und wenn er das Bild kopiert, null: dann darf nichts
   * Kleineres angefragt werden, die Anfrage erzwaenge erst das Neukodieren, und 4K und HDR gingen verloren.
   */
  function fittingLimits(source) {
    if (!source?.TranscodingUrl) return null;
    const reasons = MediaTags.transcodeReasons(source.TranscodingUrl);
    if (!reasons.some((r) => /bitrate/i.test(r))) return null;
    const target = Number(MediaTags.streamQuery(source.TranscodingUrl).videobitrate);
    if (!(target > 0) || copiesVideo(source, reasons, target)) return null;
    const video = videoOf(source);
    const mbps = target / 1_000_000;
    const fits = mbps < 4.5 ? 720 : mbps < 10 ? 1080 : mbps < 20 ? 1440 : null;
    const height = fits && Number(video?.Height) > fits ? fits : null;
    const framerate = mbps < 10 && Number(video?.RealFrameRate ?? video?.AverageFrameRate) > 31 ? 30 : null;
    return height || framerate ? { height, framerate } : null;
  }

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

  return { copiesVideo, fittingLimits, avoidingTinyLastSegment };
});
