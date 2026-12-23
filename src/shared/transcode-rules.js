/* Gemeinsames Modul: was die App anfragt, wenn der Server umwandeln muss (Apple: PlaybackPlanner.copiesVideo, fittingLimits, avoidingTinyLastSegment;
   Android: PlaybackRules in core/Playback.kt, dieselben Testfaelle; dort zaehlen auch die Bedingungen der Decoder, das Profil fuer mpv stellt keine).
   Reine Regeln, gelesen aus den Angaben der Datei und der Antwort auf PlaybackInfo; angewandt beim Planen der Wiedergabe unter Windows (src/main/player.js _prepare).
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCTranscodeRules); braucht src/shared/media-tags.js. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(require('./media-tags'));
  else root.JCTranscodeRules = factory(root.JCMediaTags);
})(typeof self !== 'undefined' ? self : this, function (MediaTags) {
  'use strict';

  /** Gruende, die gegen das Bild selbst sprechen (VideoCodecNotSupported, RefFramesNotSupported ...): dann kodiert der Server es neu. */
  const AGAINST_VIDEO = ['Video', 'RefFrames', 'Anamorphic', 'Interlaced'];
  /** Der Ton wird in Stufen von 64 kbit/s begrenzt. Unter diesen Werten klaenge er hoerbar schlechter: dann lieber weniger Kanaele, zuletzt ein kleineres Bild. */
  const AUDIO_STEP = 64_000;
  const leastAudio = (channels) => (channels > 6 ? 512_000 : channels > 2 ? 384_000 : 192_000);
  /** Tonformate, die der Server in den Strom des Umwandlers (TS) uebernimmt; alles andere wird dort AAC. */
  const COPIED_AUDIO = ['aac', 'mp3', 'ac3', 'eac3'];
  const videoOf = (source) => (source?.MediaStreams ?? []).find((s) => s.Type === 'Video') ?? null;
  const audioOf = (source, index) => (source?.MediaStreams ?? []).find((s) => s.Type === 'Audio' && s.Index === index) ?? MediaTags.defaultAudio(source);

  /**
   * Was der Server in der Adresse seines Stroms nennt: { reasons, video, audio, height, framerate, channels, audioIndex, burnsIn }; video und audio: Ziele in
   * bit/s (0 = nicht genannt), height, framerate, channels: Grenzen beim Umwandeln, burnsIn: ein Untertitel kommt ins Bild (das nennt Jellyfin nicht als Grund).
   */
  function targets(source) {
    const q = MediaTags.streamQuery(source?.TranscodingUrl);
    return {
      reasons: MediaTags.transcodeReasons(source?.TranscodingUrl),
      video: Number(q.videobitrate) || 0,
      audio: Number(q.audiobitrate) || 0,
      height: Number(q.maxheight) || Infinity,
      framerate: Number(q.maxframerate) || Infinity,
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

  /** So viel Ton passt in room (bit/s): { audioBitrate } und, wenn es fuer alle Kanaele zu wenig ist, audioChannels (7.1 -> 5.1 -> Stereo); sonst null. */
  function soundFor(room, channels) {
    const audioBitrate = Math.floor(room / AUDIO_STEP) * AUDIO_STEP;
    const kept = [channels, 6, 2].find((n) => n <= channels && audioBitrate >= leastAudio(n));
    if (!kept) return null;
    return kept < channels ? { audioBitrate, audioChannels: kept } : { audioBitrate };
  }

  /** Eine Hoehe, die zur Datenrate des Bildes passt: { height, framerate }, je null ohne Grenze; null, wenn height und framerate schon klein genug sind. */
  function sizeFor(videoBitrate, height, framerate) {
    const mbps = videoBitrate / 1_000_000;
    const fits = mbps < 4.5 ? 720 : mbps < 10 ? 1080 : mbps < 20 ? 1440 : Infinity;
    const limits = { height: height > fits ? fits : null, framerate: mbps < 10 && framerate > 31 ? 30 : null };
    return limits.height || limits.framerate ? limits : null;
  }
  const framerateOf = (video) => Number(video?.RealFrameRate ?? video?.AverageFrameRate) || 0;

  /**
   * Sprengt nur der Ton die Grenze? Jellyfin teilt sie auf: zuerst der Ton (Mehrkanal nach AAC 640 kbit/s), das Bild bekommt den Rest. Liegt die Bildspur nur
   * wenig ueber diesem Rest, kodiert der Server sie neu, und 4K und HDR gehen fuer ein paar hundert kbit/s Ton verloren. Reicht der Platz neben der
   * unveraenderten Bildspur fuer guten Ton: { audioBitrate } in bit/s, bei zu wenig Platz fuer alle Kanaele mit audioChannels (soundFor), sonst null. Beide
   * Ziele zusammen sind die Grenze, die der Server angewandt hat; sie wird nie ueberschritten, und der Ton liegt immer unter dem, was der Server selbst
   * gewaehlt hat (sonst haette das Bild gepasst).
   */
  function fittingAudio(source) {
    const t = targets(source);
    const rate = Number(videoOf(source)?.BitRate);
    if (!overBitrate(t) || againstVideo(t) || !(rate > t.video) || !(t.video > 0)) return null;
    return soundFor(t.video + t.audio - rate, Math.min(Number(audioOf(source, t.audioIndex)?.Channels) || Infinity, t.channels));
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
    return sizeFor(t.video, Math.min(Number(video?.Height) || 0, t.height), Math.min(framerateOf(video), t.framerate));
  }

  /**
   * Was diese Antwort noch offen laesst, der Reihe nach: { audioBitrate, audioChannels } (nur der Ton sprengt die Grenze; audioChannels nur, wenn er dafuer
   * Kanaele verliert), sonst { height, framerate } (das Bild selbst ist zu gross). Leer: die Antwort gilt.
   * keepPicture = false: Rueckfall nach einem Fehler, dann wird nichts dafuer getan, dass gerade das Bild bleibt, das sich nicht abspielen liess.
   */
  const alternatives = (source, { keepPicture = true } = {}) => [keepPicture && fittingAudio(source), fittingLimits(source)].filter(Boolean);
  /** Bringt die Antwort, was mit diesen Grenzen angefragt war? Weniger Ton nur, wenn das Bild dafuer wirklich unveraendert kommt. */
  const delivers = (limits, source) => !limits?.audioBitrate || copiesVideo(source);

  /**
   * Was davon schon vor der ersten Anfrage feststeht, aus den Angaben der Datei: dann reicht eine (seit 1.2.120; Apple 147.31). ceiling: Obergrenze der Anfrage in
   * bit/s, channels: Kanaele der Ausgabe, audioIndex: die gewaehlte Tonspur. null: die Datei liegt nicht ueber der Grenze, das Bild passt neben den Ton, den der
   * Server von sich aus waehlt (eine Spur, die er uebernimmt, mit ihrer eigenen Datenrate, sonst AAC mit 640 bzw. 384 kbit/s), oder eine Angabe fehlt.
   * Kleiner wird das Bild hier nur angefragt, wenn es allein schon ueber der Grenze liegt: sonst erzwaenge die Anfrage womoeglich erst das Neukodieren.
   * Kommt es anders (Untertitel im Bild, niedrigere Grenze am Server), sagt es die Antwort: followUps.
   */
  function foreseen(source, { ceiling, channels, audioIndex }) {
    const video = videoOf(source);
    const rate = Number(video?.BitRate);
    if (!(rate > 0) || !(Number(source.Bitrate) > ceiling)) return null;
    const track = audioOf(source, audioIndex);
    const heard = Math.min(Number(track?.Channels) || Infinity, channels);
    const served = (COPIED_AUDIO.includes(track?.Codec) && Number(track.BitRate)) || (heard > 2 ? 640_000 : 384_000);
    if (rate > ceiling) return sizeFor(ceiling - served, Number(video.Height) || 0, framerateOf(video));
    return served > ceiling - rate ? soundFor(ceiling - rate, heard) : null;
  }

  /**
   * Was nach der Antwort auf die Anfrage mit asked (foreseen; null: ohne Grenzen) noch anzufragen ist, der Reihe nach. Es zaehlt die erste, deren Antwort bringt,
   * was sie soll (delivers); keine: die Antwort, die schon da ist. Noch weniger Ton bekommt hoechstens die Kanaele aus asked; dieselbe Grenze noch einmal
   * hilft nicht. War der Ton umsonst begrenzt, steht am Ende null: noch einmal ohne Grenzen.
   */
  function followUps(asked, source, options) {
    const same = (l) => ['audioBitrate', 'audioChannels', 'height', 'framerate'].every((k) => (l[k] ?? null) === (asked?.[k] ?? null));
    const list = alternatives(source, options)
      .map((l) => (l.audioBitrate && asked?.audioChannels ? { audioChannels: asked.audioChannels, ...l } : l))
      .filter((l) => !same(l));
    return delivers(asked, source) ? list : [...list, null];
  }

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

  return { targets, copiesVideo, fittingAudio, fittingLimits, alternatives, delivers, foreseen, followUps, shownMethod, avoidingTinyLastSegment, resumeBack };
});
