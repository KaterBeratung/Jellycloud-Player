/* Gemeinsames Modul: laeuft als CommonJS im Hauptprozess und als klassisches Skript (window.JCMedia) in der Oberflaeche. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCMedia = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  function resolutionLabel(w, h) {
    w = w || 0;
    h = h || 0;
    if (h >= 2000 || w >= 3600) return '4K';
    if (h >= 1300 || w >= 2500) return '1440p';
    if (h >= 1000 || w >= 1800) return '1080p';
    if (h >= 700 || w >= 1200) return '720p';
    if (w && h) return 'SD';
    return null;
  }

  function hdrLabel(video) {
    if (!video) return null;
    var t = String(video.VideoRangeType || '');
    // "DOVIInvalid": Jellyfin fand Dolby-Vision-Angaben, die kein gueltiges Profil ergeben; das ist kein Dolby Vision (dann gilt, was der Server sonst nennt)
    if (/^DOVI/i.test(t) && !/Invalid/i.test(t)) {
      var sub = /HDR10Plus/i.test(t) ? ' + HDR10+' : /HDR10/i.test(t) ? ' + HDR10' : /HLG/i.test(t) ? ' + HLG' : '';
      var profile = video.DvProfile ? ' (P' + video.DvProfile + ')' : '';
      return { label: 'Dolby Vision', detail: 'Dolby Vision' + profile + sub, dv: true };
    }
    if (/HDR10Plus/i.test(t)) return { label: 'HDR10+', detail: 'HDR10+', dv: false };
    if (/HDR10/i.test(t)) return { label: 'HDR10', detail: 'HDR10', dv: false };
    if (/HLG/i.test(t)) return { label: 'HLG', detail: 'HLG', dv: false };
    if (String(video.VideoRange || '').toUpperCase() === 'HDR') return { label: 'HDR', detail: 'HDR', dv: false };
    return null;
  }

  var VIDEO_CODEC_NAMES = { hevc: 'HEVC', h265: 'HEVC', h264: 'H.264', avc: 'H.264', av1: 'AV1', vp9: 'VP9', mpeg2video: 'MPEG-2', vc1: 'VC-1', mpeg4: 'MPEG-4' };

  // DTS-HD Master Audio im Profil der Spur ("DTS-HD MA", "DTS-HD Master Audio"); "MA" als eigenes Wort, nicht jedes "ma" (etwa "DTS-ES Matrix")
  var DTS_MA = /\bMA\b|master audio/i;

  /**
   * Das Premium-Tonformat einer Spur, hoechstens eines, in dieser Rangfolge: Dolby Atmos, DTS:X (beide nur mit Nachweis), Dolby TrueHD,
   * DTS-HD MA, FLAC, LPCM, ALAC; sonst null. Nachweis fuer objektbasierten Ton: das raeumliche Format, das Jellyfin nennt (AudioSpatialFormat),
   * oder das Profil aus der Analyse der Datei ("Dolby TrueHD + Dolby Atmos", "DTS-HD MA + DTS:X"); der frei vergebene Name der Spur zaehlt nicht,
   * und Atmos steht nur auf einem Codec, der es tragen kann (TrueHD, E-AC-3). Vorlage: MediaTags.premiumAudio der Apple-App.
   * @returns {{ kind: 'atmos'|'dtsx'|'truehd'|'dtshdma'|'flac'|'lpcm'|'alac', text: string } | null}
   */
  function premiumAudio(a) {
    if (!a) return null;
    var codec = String(a.Codec || '').toLowerCase();
    var profile = String(a.Profile || '');
    if ((codec === 'truehd' || codec === 'eac3') && (a.AudioSpatialFormat === 'DolbyAtmos' || /atmos/i.test(profile))) return { kind: 'atmos', text: 'Dolby Atmos' };
    if (codec === 'dts' && (a.AudioSpatialFormat === 'DTSX' || /dts[:\- ]?x\b/i.test(profile))) return { kind: 'dtsx', text: 'DTS:X' };
    if (codec === 'truehd') return { kind: 'truehd', text: 'Dolby TrueHD' };
    if (codec === 'dts' && DTS_MA.test(profile)) return { kind: 'dtshdma', text: 'DTS-HD MA' };
    if (codec === 'flac') return { kind: 'flac', text: 'FLAC' };
    if (codec.indexOf('pcm') === 0 && codec.indexOf('law') < 0) return { kind: 'lpcm', text: 'LPCM' }; // nicht die Telefonformate A-law, mu-law
    if (codec === 'alac') return { kind: 'alac', text: 'ALAC' };
    return null;
  }

  function audioLabel(a) {
    if (!a) return null;
    var codec = String(a.Codec || '').toLowerCase();
    var profile = String(a.Profile || '');
    var premium = premiumAudio(a);
    var name;
    if (codec === 'truehd') name = 'Dolby TrueHD';
    else if (codec === 'eac3') name = 'Dolby Digital Plus';
    else if (codec === 'ac3') name = 'Dolby Digital';
    else if (codec === 'dts') name = DTS_MA.test(profile) ? 'DTS-HD MA' : /hra|high res/i.test(profile) ? 'DTS-HD HRA' : 'DTS';
    else if (codec === 'flac') name = 'FLAC';
    else if (codec === 'opus') name = 'Opus';
    else if (codec === 'aac') name = 'AAC';
    else if (codec.indexOf('pcm') === 0) name = 'PCM';
    else name = codec ? codec.toUpperCase() : null;
    var ch = a.Channels;
    var channels = ch === 8 ? '7.1' : ch === 6 ? '5.1' : ch === 2 ? '2.0' : ch === 1 ? '1.0' : ch ? ch + 'ch' : null;
    var lossless = codec === 'truehd' || (codec === 'dts' && DTS_MA.test(profile)) || (premium != null && ['flac', 'lpcm', 'alac'].indexOf(premium.kind) >= 0);
    return { name: name, channels: channels, atmos: !!premium && premium.kind === 'atmos', dtsx: !!premium && premium.kind === 'dtsx', lossless: lossless, premium: premium ? premium.text : null };
  }

  /** Kurzbeschreibung einer MediaSource fuer Badges und Info-Panels. Ton: die Spur audioIndex (im Player die laufende), ohne Angabe die Standardspur der Datei. */
  function describeMedia(source, audioIndex) {
    var streams = (source && source.MediaStreams) || [];
    var video = streams.filter(function (s) { return s.Type === 'Video'; })[0];
    var audios = streams.filter(function (s) { return s.Type === 'Audio'; });
    var track =
      audios.filter(function (s) { return s.Index === audioIndex; })[0] ||
      audios.filter(function (s) { return s.Index === source.DefaultAudioStreamIndex; })[0] ||
      audios.filter(function (s) { return s.IsDefault; })[0] ||
      audios[0];
    var res = video ? resolutionLabel(video.Width, video.Height) : null;
    var hdr = hdrLabel(video);
    var audio = audioLabel(track);
    var badges = [];
    if (res === '4K') badges.push({ kind: 'res', text: '4K' });
    else if (res === '1080p') badges.push({ kind: 'res', text: 'HD' });
    if (hdr) badges.push({ kind: hdr.dv ? 'dv' : 'hdr', text: hdr.label });
    if (audio && audio.atmos) badges.push({ kind: 'audio', text: 'Atmos' });
    else if (audio && audio.dtsx) badges.push({ kind: 'audio', text: 'DTS:X' });
    else if (audio && audio.lossless && audio.premium) badges.push({ kind: 'audio', text: audio.premium });
    return {
      resolution: res,
      width: video ? video.Width || null : null,
      height: video ? video.Height || null : null,
      videoCodec: video ? VIDEO_CODEC_NAMES[String(video.Codec).toLowerCase()] || String(video.Codec).toUpperCase() : null,
      bitDepth: video ? video.BitDepth || null : null,
      fps: video ? video.RealFrameRate || video.AverageFrameRate || null : null,
      hdr: hdr ? hdr.detail : null,
      hdrLabel: hdr ? hdr.label : null,
      dolbyVision: !!(hdr && hdr.dv),
      audio: audio,
      container: (source && source.Container) || null,
      bitrate: (source && source.Bitrate) || null,
      size: (source && source.Size) || null,
      badges: badges
    };
  }

  // Jellyfin liefert Sprachen als ISO-639-2 (ger, eng, fre ...); in den Einstellungen steht ISO-639-1 (de, en, fr ...).
  var LANG_ALIASES = {
    de: ['ger', 'deu', 'de'], en: ['eng', 'en'], fr: ['fre', 'fra', 'fr'], es: ['spa', 'es'], it: ['ita', 'it'], pt: ['por', 'pt'],
    nl: ['dut', 'nld', 'nl'], pl: ['pol', 'pl'], ru: ['rus', 'ru'], tr: ['tur', 'tr'], ja: ['jpn', 'ja'], ko: ['kor', 'ko'],
    zh: ['chi', 'zho', 'zh'], sv: ['swe', 'sv'], da: ['dan', 'da'], no: ['nor', 'nob', 'no'], fi: ['fin', 'fi'], cs: ['cze', 'ces', 'cs'],
    hu: ['hun', 'hu'], ar: ['ara', 'ar'], he: ['heb', 'he'], el: ['gre', 'ell', 'el'], uk: ['ukr', 'uk'], ro: ['rum', 'ron', 'ro']
  };

  /** Sprachcode einer Spur ("ger", "deu" oder "de") als Kurzcode der Einstellungen ("de"); Unbekanntes bleibt klein geschrieben, ohne Angabe oder "und" ergibt "und". */
  function langCode(raw) {
    var v = String(raw || '').toLowerCase();
    if (!v || v === 'und' || v === 'unk') return 'und';
    for (var k in LANG_ALIASES) if (LANG_ALIASES[k].indexOf(v) >= 0) return k;
    return v;
  }

  function trackNames(stream) {
    return (stream.Title || '') + ' ' + (stream.DisplayTitle || '');
  }

  var HEARING = /sdh|\bcc\b|closed.?caption|hearing|schwerh|hörgesch|hoergesch|hoerges/i;

  /** Eine Spur fuer Hoergeschaedigte (Untertitel mit Geraeuschen). */
  function forHearingImpaired(stream) {
    return !!stream.IsHearingImpaired || HEARING.test(trackNames(stream));
  }

  /** Art einer Untertitelspur: 'full' (normal), 'forced' (nur fremdsprachige Stellen) oder 'sdh' (fuer Hoergeschaedigte, mit Geraeuschen). */
  function subtitleKind(stream) {
    if (stream && stream.IsForced) return 'forced';
    return stream && forHearingImpaired(stream) ? 'sdh' : 'full';
  }

  /**
   * Teilt Spuren nach Sprache ein, damit lange Untertitel-Listen uebersichtlich bleiben: `shown` sind die Sprachen, die man wahrscheinlich will
   * (opts.preferred in dieser Reihenfolge, dann die Sprachen der Spuren in opts.keep, etwa die gewaehlte), `more` alle uebrigen in der Reihenfolge
   * ihres ersten Auftretens. Innerhalb einer Sprache stehen normale Spuren vor erzwungenen, diese vor denen fuer Hoergeschaedigte, sonst bleibt die Reihenfolge.
   * opts: { preferred: ['de', 'en'], keep: [spur, ...], lang: (spur) => rohe Sprache (Standard spur.Language), kind: (spur) => 'full'|'forced'|'sdh' (Standard subtitleKind) }
   * Ergebnis: { shown: [{ code, tracks }], more: [{ code, tracks }] }
   */
  function groupByLanguage(tracks, opts) {
    opts = opts || {};
    var getLang = opts.lang || function (t) { return t.Language; };
    var getKind = opts.kind || subtitleKind;
    var rank = { full: 0, forced: 1, sdh: 2 };
    var order = [];
    var byCode = {};
    (tracks || []).forEach(function (t, i) {
      var code = langCode(getLang(t));
      if (!byCode[code]) {
        byCode[code] = [];
        order.push(code);
      }
      byCode[code].push({ t: t, i: i });
    });
    var shownCodes = [];
    var want = function (code) {
      if (byCode[code] && shownCodes.indexOf(code) < 0) shownCodes.push(code);
    };
    (opts.preferred || []).forEach(function (p) { want(langCode(p)); });
    (opts.keep || []).forEach(function (t) { if (t) want(langCode(getLang(t))); });
    var make = function (code) {
      var list = byCode[code].slice().sort(function (a, b) { return (rank[getKind(a.t)] || 0) - (rank[getKind(b.t)] || 0) || a.i - b.i; });
      return { code: code, tracks: list.map(function (x) { return x.t; }) };
    };
    return {
      shown: shownCodes.map(make),
      more: order.filter(function (c) { return shownCodes.indexOf(c) < 0; }).map(make)
    };
  }

  function langMatches(stream, code) {
    var wanted = LANG_ALIASES[code] || [String(code).toLowerCase()];
    return wanted.indexOf(String((stream && stream.Language) || '').toLowerCase()) >= 0;
  }

  // Arten von Zusatzspuren: Kommentar, Audiodeskription, ohne Gesang
  var EXTRA_KINDS = [
    /comment|kommentar/i,
    /descri|deskription|audiodesk|hörfilm|hoerfilm|sehbehind|f(ü|ue)r blinde|for the blind|visually/i,
    /karaoke|isolated/i
  ];

  /** Welche dieser Arten eine Spur ist (je Art wahr oder falsch). */
  function extraKinds(stream) {
    var names = trackNames(stream);
    return EXTRA_KINDS.map(function (pattern) { return pattern.test(names); });
  }

  /** Zusatzspur: sie traegt dieselbe Sprache wie die Hauptspur, ist aber nicht gemeint, wenn nur die Sprache feststeht. */
  function isExtraAudio(a) {
    return extraKinds(a).indexOf(true) >= 0;
  }

  /**
   * Der Eintrag zu diesem Titel in einer Liste des Servers (Folgen einer Serie): er selbst, sonst der seiner Hauptfassung. Ab Jellyfin 12 ist jede weitere
   * Fassung ein eigener Eintrag, der in keiner Liste steht; ihre Kennungen nennt der Titel in MediaSources.
   */
  function entryOf(list, item) {
    var versions = ((item && item.MediaSources) || []).map(function (s) { return s.Id; });
    var others = list.filter(function (e) { return e && versions.indexOf(e.Id) >= 0; });
    return list.filter(function (e) { return e && item && e.Id === item.Id; })[0] || others[0] || null;
  }

  /** Gleiche Sprache, aber als echte Stereo-Spur (kein Kommentar, keine Audiodeskription); sonst die gegebene Spur. */
  function stereoAlternative(audios, chosen) {
    var lang = chosen && chosen.Language;
    if (!lang || lang === 'und') return chosen;
    var same = audios.filter(function (a) {
      return a.Language === lang && a.Channels === 2 && !isExtraAudio(a);
    });
    same.sort(function (a, b) { return (b.IsDefault ? 1 : 0) - (a.IsDefault ? 1 : 0); });
    return same.length ? same[0] : chosen;
  }

  /**
   * Wirkt die Untertitelsprache in diesem Modus? Nur bei "Nur erzwungene", "Immer" und "Intelligent"; bei "Vorgabe des Servers" waehlt Jellyfin die Spur nach
   * den Einstellungen des Kontos, bei "Aus" gibt es keine (wie MediaInfo.subtitleModeNeedsLanguage der Apple-App). Aus dieser Regel folgen die Wahl der
   * Spur (pickStreams) und die Einstellungen (Zeile ausgeschaltet mit Satz). Ohne Angabe oder unbekannt: "Vorgabe des Servers".
   */
  function subtitleModeNeedsLanguage(mode) {
    return mode === 'forced' || mode === 'always' || mode === 'smart';
  }

  /** Ueberlassen die Einstellungen die Wahl von Ton und Untertiteln dem Server ("Vorgabe des Servers")? */
  function leavesToServer(prefs) {
    prefs = prefs || {};
    return { audio: !prefs.audioLanguage || prefs.audioLanguage === 'server', subtitle: prefs.subtitleMode !== 'off' && !subtitleModeNeedsLanguage(prefs.subtitleMode) };
  }

  /** Gibt es die Spur nur in einem Strom, den der Server umwandelt? Ton und Bilduntertitel aus einer Datei neben dem Film; Text liefert er als eigene Datei. */
  function onlyConverted(track) {
    return !!track.IsExternal && (track.Type === 'Audio' || track.IsTextSubtitleStream === false);
  }

  /**
   * Waehlt Audio- und Untertitelspur nach den Nutzereinstellungen (sonst die Vorgabe des Servers).
   * prefs: { audioLanguage, subtitleMode: server|off|forced|always|smart, subtitleLanguage }
   * outChannels: Kanaele der Tonausgabe (2 = Stereo). Bei Stereo wird, wenn es sie gibt, die Stereo-Spur derselben Sprache
   * genommen statt einer Surround-Spur, die erst heruntergemischt werden muss. Zusatzspuren und Untertitel fuer Hoergeschaedigte kommen nur dran, wenn die
   * Sprache nichts anderes hat.
   * more (track-wish.js): audio = diese Tonspur spielt, gesucht sind nur die Untertitel dazu; ownDefaults = statt der Vorgabe des Servers die der Datei: ihr
   * Ton, erzwungene Untertitel in dessen Sprache, sonst keine.
   * Gibt { audioIndex, subtitleIndex } zurueck (subtitleIndex -1 = keine).
   */
  function pickStreams(source, prefs, uiLang, outChannels, more) {
    prefs = prefs || {};
    more = more || {};
    var streams = (source && source.MediaStreams) || [];
    var audios = streams.filter(function (s) { return s.Type === 'Audio'; });
    var subs = streams.filter(function (s) { return s.Type === 'Subtitle'; });
    var given = more.audio !== undefined && more.audio !== null;
    var preset = more.ownDefaults ? (audios.filter(function (a) { return a.IsDefault; })[0] || {}).Index : source && source.DefaultAudioStreamIndex;
    var audio = given ? more.audio : preset !== undefined && preset !== null ? preset : audios.length ? audios[0].Index : null;
    var chosen = audios.filter(function (a) { return a.Index === audio; })[0];
    if (!given && !leavesToServer(prefs).audio) {
      var cand = audios.filter(function (a) { return langMatches(a, prefs.audioLanguage); });
      if (cand.length) {
        cand.sort(function (a, b) { return isExtraAudio(a) - isExtraAudio(b) || (b.IsDefault ? 1 : 0) - (a.IsDefault ? 1 : 0) || (b.Channels || 0) - (a.Channels || 0); });
        audio = cand[0].Index;
        chosen = cand[0];
      }
    }
    if (!given && outChannels === 2 && chosen && chosen.Channels > 2) {
      chosen = stereoAlternative(audios, chosen);
      audio = chosen.Index;
    }
    var presetSub = source && source.DefaultSubtitleStreamIndex;
    if (more.ownDefaults) {
      var spoken = langCode(chosen && chosen.Language);
      presetSub = (subs.filter(function (s) { return s.IsForced && spoken !== 'und' && langCode(s.Language) === spoken; })[0] || {}).Index;
    }
    var sub = presetSub === undefined || presetSub === null ? -1 : presetSub;
    var mode = prefs.subtitleMode || 'server';
    if (mode === 'off') sub = -1;
    else if (subtitleModeNeedsLanguage(mode)) {
      var lang = prefs.subtitleLanguage && prefs.subtitleLanguage !== 'server' ? prefs.subtitleLanguage : uiLang || 'en';
      var inLang = subs.filter(function (s) { return langMatches(s, lang); });
      var forced = inLang.filter(function (s) { return s.IsForced; });
      var full = inLang.filter(function (s) { return !s.IsForced; }).sort(function (a, b) { return (subtitleKind(a) === 'sdh') - (subtitleKind(b) === 'sdh'); });
      var firstFull = full.length ? full[0].Index : forced.length ? forced[0].Index : -1;
      var firstForced = forced.length ? forced[0].Index : -1;
      var audioIsLang = !!chosen && langMatches(chosen, lang);
      if (mode === 'forced') sub = firstForced;
      else if (mode === 'always') sub = firstFull;
      else sub = audioIsLang ? firstForced : firstFull; // smart
    }
    return { audioIndex: audio, subtitleIndex: sub };
  }

  /** Video-ID aus einem YouTube-Link (watch?v=, youtu.be/, embed/, shorts/); null, wenn es keiner ist. */
  function youtubeId(url) {
    var m = /^(?:https?:\/\/)?(?:www\.|m\.)?(?:youtube(?:-nocookie)?\.com\/(?:watch\?(?:[^#]*&)?v=|embed\/|shorts\/|v\/)|youtu\.be\/)([A-Za-z0-9_-]{11})(?:[?&#\/]|$)/.exec(String(url || '').trim());
    return m ? m[1] : null;
  }

  /** Erste YouTube-ID aus den Trailer-Links eines Eintrags (RemoteTrailers); null, wenn keine dabei ist. */
  function trailerVideoId(item) {
    var list = (item && item.RemoteTrailers) || [];
    for (var i = 0; i < list.length; i++) {
      var id = youtubeId(list[i] && list[i].Url);
      if (id) return id;
    }
    return null;
  }

  // ----- Bezeichnung einer Ton- oder Untertitelspur (Apple TrackLabel in Format.swift, Android core/TrackLabel): die Sprache in der Sprache der
  // Oberflaeche ("Englisch"), sonst ein brauchbarer Titel, sonst "Ton 1"; dahinter Format, Kanaele und Besonderheiten. Der Text des Servers
  // (DisplayTitle "English - AAC - Stereo") ist immer englisch und wiederholt, was dahinter ohnehin steht. `lang`: Sprache der Oberflaeche. -----
  var TRACK_WORDS = {
    de: { channels: ' Kanäle', forced: 'Erzwungen', external: 'Extern', image: 'Bild', standard: 'Standard' },
    en: { channels: ' channels', forced: 'Forced', external: 'External', image: 'Image', standard: 'Default' }
  };
  var CODEC_NAMES = {
    ac3: 'Dolby Digital', eac3: 'Dolby Digital Plus', truehd: 'Dolby TrueHD', dts: 'DTS', aac: 'AAC', flac: 'FLAC', opus: 'Opus', mp3: 'MP3',
    subrip: 'SRT', srt: 'SRT', ass: 'ASS', ssa: 'ASS', webvtt: 'WebVTT', vtt: 'WebVTT', mov_text: 'Text', pgssub: 'PGS', hdmv_pgs_subtitle: 'PGS',
    dvdsub: 'DVD', dvd_subtitle: 'DVD'
  };
  var TRACK_JUNK = ['handler', 'gpac', 'mainconcept', 'lavf', 'mediainfo']; // Namen von Programmen, die beim Erzeugen der Datei einen Titel eintragen

  function uiLang(lang) {
    return String(lang || '').slice(0, 2).toLowerCase() === 'en' ? 'en' : 'de';
  }

  function languageIn(two, lang) {
    try {
      return new Intl.DisplayNames([lang], { type: 'language' }).of(two) || '';
    } catch (e) {
      return '';
    }
  }

  /** Die Sprache einer Spur ausgeschrieben ("Englisch"); null, wenn der Code unbekannt ist. */
  function trackLanguage(t, lang) {
    var two = langCode(t && t.Language);
    if (two.length !== 2) return null;
    var shown = uiLang(lang);
    var name = languageIn(two, shown);
    if (!name || name.toLowerCase() === two) return null;
    return name.charAt(0).toLocaleUpperCase(shown) + name.slice(1);
  }

  /** Der Titel einer Spur, wenn er etwas sagt (nicht "SoundHandler", "GPAC ISO Audio Handler"). */
  function usefulTitle(t) {
    var title = String((t && t.Title) || '').trim();
    if (!title) return null;
    var low = title.toLowerCase();
    return TRACK_JUNK.some(function (j) { return low.indexOf(j) >= 0; }) ? null : title;
  }

  function sameText(list, text) {
    var low = String(text).toLowerCase();
    return list.some(function (x) { return String(x).toLowerCase() === low; });
  }

  /** Format einer Spur, wie man es kennt ("subrip" -> "SRT", "eac3" -> "Dolby Digital Plus"); null ohne Angabe. */
  function codecName(codec) {
    var c = String(codec || '').toLowerCase();
    return c ? CODEC_NAMES[c] || c.toUpperCase() : null;
  }

  /** Kurzangaben einer Spur: Format, Kanaele, Atmos; bei Untertiteln Erzwungen, SDH, Extern, Bild; Standard; ein Titel, der mehr als die Sprache sagt. */
  function trackDetails(t, lang) {
    var w = TRACK_WORDS[uiLang(lang)];
    var out = [];
    var c = codecName(t.Codec);
    if (c) out.push(c);
    if (t.Type === 'Audio') {
      var n = t.Channels;
      if (n === 1) out.push('Mono');
      else if (n === 2) out.push('Stereo');
      else if (n === 6) out.push('5.1');
      else if (n === 8) out.push('7.1');
      else if (n) out.push(n + w.channels);
      if (/atmos/i.test(String(t.AudioSpatialFormat || ''))) out.push('Atmos');
    } else {
      if (t.IsForced) out.push(w.forced);
      if (t.IsHearingImpaired) out.push('SDH');
      if (t.IsExternal) out.push(w.external);
      if (t.DeliveryMethod === 'Encode' || t.IsTextSubtitleStream === false) out.push(w.image);
    }
    if (t.IsDefault) out.push(w.standard);
    var extra = usefulTitle(t);
    if (extra && trackLanguage(t, lang)) {
      var two = langCode(t.Language);
      var names = [String(t.Language || '').toLowerCase(), languageIn(two, 'de'), languageIn(two, 'en')];
      if (!sameText(names, extra) && !sameText(out, extra)) out.push(extra);
    }
    return out;
  }

  /** Hauptzeile einer Spur: die Sprache, sonst ihr Titel, sonst "Ton 1" (gezaehlt unter `among`, den Spuren dieser Art). */
  function trackName(t, kind, among, lang) {
    var l = trackLanguage(t, lang);
    if (l) return l;
    var title = usefulTitle(t);
    if (title) return title;
    var list = among || [];
    for (var i = 0; i < list.length; i++) if (list[i].Index === t.Index) return kind + ' ' + (i + 1);
    return kind + ' ' + t.Index;
  }

  var trackLabel = {
    language: trackLanguage,
    codec: codecName,
    details: trackDetails,
    name: trackName,
    /** Eine Zeile mit zwei Angaben ("Deutsch · Dolby Digital Plus · 5.1"). */
    menuTitle: function (t, kind, among, lang) { return [trackName(t, kind, among, lang)].concat(trackDetails(t, lang).slice(0, 2)).join(' · '); },
    /** Kurz, als Wert neben "Ton" oder "Untertitel" ("Englisch · Dolby TrueHD"). */
    fieldTitle: function (t, kind, among, lang) { return [trackName(t, kind, among, lang)].concat(trackDetails(t, lang).slice(0, 1)).join(' · '); }
  };

  /** Was Karten, Banner und Koepfe von einem Eintrag zeigen und der Server aendern kann, ohne dass Id oder Nutzerstand sich aendern (Apple 118.1, BaseItem.Face). */
  var FACE_FIELDS = ['Name', 'ProductionYear', 'OfficialRating', 'CommunityRating', 'RunTimeTicks', 'IndexNumber', 'ParentIndexNumber', 'SeriesName', 'ImageTags', 'BackdropImageTags', 'SeriesPrimaryImageTag', 'ParentBackdropImageTags', 'ParentLogoImageTag', 'ParentThumbImageTag', 'SeriesThumbImageTag'];

  /**
   * Schluessel des Gezeigten (Apple 118.1): gleich, solange ein Eintrag gleich aussieht. Die Bild-Tags stehen in den Adressen der Bilder: ein neues Tag ist
   * ein neues Bild, und wer nur den Spielstand uebernimmt, zeigt nach dem Nachladen weiter das alte. Neue Felder, die eine Karte zeigt, gehoeren hinein.
   */
  function faceKey(item) {
    if (!item) return '';
    return JSON.stringify(FACE_FIELDS.map(function (k) { return item[k] === undefined ? null : item[k]; }));
  }

  return { resolutionLabel: resolutionLabel, hdrLabel: hdrLabel, premiumAudio: premiumAudio, audioLabel: audioLabel, describeMedia: describeMedia, langMatches: langMatches, langCode: langCode, subtitleKind: subtitleKind, forHearingImpaired: forHearingImpaired, extraKinds: extraKinds, stereoAlternative: stereoAlternative, entryOf: entryOf, groupByLanguage: groupByLanguage, subtitleModeNeedsLanguage: subtitleModeNeedsLanguage, leavesToServer: leavesToServer, onlyConverted: onlyConverted, pickStreams: pickStreams, youtubeId: youtubeId, trailerVideoId: trailerVideoId, trackLabel: trackLabel, faceKey: faceKey, FACE_FIELDS: FACE_FIELDS, LANG_ALIASES: LANG_ALIASES };
});
