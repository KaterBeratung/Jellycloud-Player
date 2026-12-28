/* Gemeinsames Modul: Ton und Untertitel eines Titels, gemerkt fuer den naechsten: die naechste Folge, der naechste Teil eines Films oder eine andere Fassung
   desselben Titels (Wunsch des Nutzers vom 25.12.2026). Dieselbe Spur hat in jeder Datei eine eigene Nummer; gesucht wird deshalb nach dem, was sie ist:
   Sprache und Art muessen stimmen, unter mehreren zaehlt, was sie dort von den anderen unterschied.
   - Selbst gewaehlt (anders, als die Einstellungen es getan haetten): gilt, wo es die Spur gibt, auch ueber eine Folge ohne sie hinweg.
   - Nur so gelaufen: bleibt, wenn der Titel davor auch das geboten haette, was die Einstellungen jetzt naehmen. So geht eine Wahl weiter, die der Server sich
     gemerkt hat (beim Fortsetzen nennt er sie als seine Vorgabe). Lief die Spur nur, weil es dort die richtige nicht gab, entscheiden die Einstellungen.
   - In einer anderen Fassung wechselt die Sprache nicht von selbst; unter Spuren derselben Sprache gilt ihre Vorgabe. Sie ist derselbe Titel: solange dort
     laeuft, was der Wunsch ergab, bleibt er, wie er war. So fuehrt der Weg zurueck zu denselben Spuren.
   Eine Wahl (choice) ist { mediaSourceId, audioIndex, subtitleIndex, streams, wish }; alles darf fehlen. Die Nummern hat jemand in dieser Fassung verlangt
   (Detailseite, Player), -1 heisst "Untertitel aus". Sie gelten nur in der Spurliste, aus der sie stammen (streams): kommt am Server eine Untertiteldatei dazu,
   zaehlt er in derselben Fassung anders, und wer die Wahl liest (inside), rechnet um. Ohne Liste gelten sie, wie sie sind. Den Wunsch (wish) gibt der Titel davor
   mit. how = { prefs, uiLang, outChannels }, wie bei pickStreams; ist darin das Umwandeln verboten, zaehlen nur Spuren, die ohne laufen (playable). Alles sind
   reine Daten: die Seite reicht sie dem Hauptprozess. Laeuft als CommonJS und als klassisches Skript (window.JCTrackWish). Vorlage: TrackWish.swift und
   PlaybackChoice der Apple-App (Build 149); Gegenstueck fuer Android: core/TrackWish.kt, mit denselben Testfaellen. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(require('./media'));
  else root.JCTrackWish = factory(root.JCMedia);
})(typeof self !== 'undefined' ? self : this, function (Media) {
  'use strict';

  const ofType = (source, type) => (source?.MediaStreams ?? []).filter((t) => t.Type === type);
  const numbered = (among, index) => among.find((t) => t.Index === index) ?? null;

  // ---------- Welche Spur ist dieselbe? ----------

  /** null ohne Angabe. */
  const language = (t) => {
    const code = Media.langCode(t.Language);
    return code === 'und' ? null : code;
  };
  const title = (t) => String(t.Title ?? '').trim().toLowerCase();
  const codec = (t) => String(t.Codec ?? '').toLowerCase();
  const isSurround = (t) => (t.Channels ?? 0) > 2;
  /** Was eine Spur ausser ihrer Sprache ist: erzwungene Untertitel, Kommentar, Audiodeskription, ohne Gesang. */
  const kind = (t) => [t.Type === 'Subtitle' && !!t.IsForced, ...Media.extraKinds(t)].join();

  /** Dieselbe Sprache und dieselbe Art. Eine Spur ohne Sprachangabe erkennt man nur an ihrem Namen. */
  function same(a, b) {
    const one = language(a);
    const other = language(b);
    const speaksSame = one && other ? one === other : title(a) === title(b) && (!!title(a) || (!one && !other));
    return speaksSame && kind(a) === kind(b);
  }

  /**
   * Die Spur, die wanted (eine aus among) am naechsten kommt: unter denen derselben Sprache und Art entscheidet der erste Unterschied, bei Gleichstand die
   * Reihenfolge der Datei. War wanted die einzige ihrer Art, sagen Kanaele, Format und Stelle nichts darueber, was gewuenscht ist: dann gilt die Vorgabe der
   * Datei, sonst die erste (die Hauptspur in TrueHD, nicht die Begleitspur in Dolby Digital, weil die kleinere Fassung nur die hatte).
   */
  function closest(wanted, among, offered) {
    const place = among.findIndex((t) => t.Index === wanted.Index);
    const fitting = offered.filter((t) => same(t, wanted));
    if (!fitting.length) {
      // Weder Sprache noch Name: bei gleich vielen Spuren die an derselben Stelle
      const there = !language(wanted) && offered.length === among.length ? offered[place] : null;
      return there && !language(there) && kind(there) === kind(wanted) ? there : null;
    }
    const hadOthers = among.filter((t) => same(t, wanted)).length > 1;
    const likeness = (t) => [
      Media.forHearingImpaired(t) === Media.forHearingImpaired(wanted),
      title(t) === title(wanted) && (hadOthers || wanted.Type === 'Subtitle'), // der Name einer Tonspur nennt oft ihr Format, der von Untertiteln ihre Art
      hadOthers && t.Channels === wanted.Channels,
      hadOthers && isSurround(t) === isSurround(wanted),
      hadOthers && codec(t) === codec(wanted),
      hadOthers && offered.indexOf(t) === place,
      !!t.IsDefault
    ];
    const closer = (a, b) => {
      const mine = likeness(a);
      const best = likeness(b);
      return !!mine[mine.findIndex((x, i) => x !== best[i])];
    };
    return fitting.reduce((best, t) => (closer(t, best) ? t : best));
  }

  /** Dieselbe Datei neben dem Film. Ihr Format nennt der Server mal nach der Endung, mal nach dem Decoder. */
  const sameFile = (a, b) =>
    same(a, b) && title(a) === title(b) && Media.forHearingImpaired(a) === Media.forHearingImpaired(b) && codec(a).replace('subrip', 'srt') === codec(b).replace('subrip', 'srt');

  /**
   * Die Nummer index der Spurliste from in der Liste to derselben Fassung; null: die Spur gibt es dort nicht. Der Server zaehlt Dateien neben dem Film vor dessen
   * eigenen Spuren: kommt eine dazu oder geht eine, verschieben sich alle Nummern. Die eigenen bleiben dabei an ihrer Stelle in der Datei (hat er nur ihre Sprache
   * berichtigt, sind es dieselben), Dateien erkennt man an ihren Angaben. Fehlt die Spur jetzt, gilt eine derselben Sprache und Art, nie bloss die naechste.
   */
  function renumbered(index, from, to) {
    if (index === -1) return index;
    const wanted = numbered(from, index);
    if (!wanted) return null;
    const lists = (fits) => [from, to].map((list) => list.filter((t) => t.Type === wanted.Type && fits(t)));
    const [among, offered] = lists((t) => !!t.IsExternal === !!wanted.IsExternal);
    let found;
    if (wanted.IsExternal) {
      const alike = (t) => sameFile(t, wanted);
      found = offered.filter(alike)[among.filter(alike).indexOf(wanted)];
    } else {
      const there = offered[among.indexOf(wanted)];
      found = there && same(there, wanted) ? there : closest(wanted, among, offered) ?? (offered.length === among.length ? there : null);
    }
    return (found ?? closest(wanted, ...lists(() => true)))?.Index ?? null;
  }

  // ---------- Der Wunsch: { audio, subtitle, otherVersion } ----------
  // otherVersion: gesucht wird in einer anderen Fassung desselben Titels. Die Nummer, die der Server dort als Vorgabe nennt, sagt nichts: er merkt sich je Titel
  // eine und nennt sie fuer jede Fassung, auch wo sie eine andere Spur ist.
  // Ton und Untertitel je: track (null: Untertitel aus), among (was es in seinem Titel zur Wahl gab), heard (der Ton, der dazu lief), picked (jemand hat sie
  // verlangt), chosen (verlangt, und von selbst waere etwas anderes gelaufen), byServer (die Einstellungen ueberlassen die Wahl dem Server; er nennt, was er
  // sich fuer den Titel gemerkt hat).

  /** Dazu ist nichts bekannt: die Einstellungen entscheiden. */
  const UNKNOWN = { track: null, among: [], heard: null, picked: false, chosen: false, byServer: false };

  const isMissing = (part, offered) => !!part.track && !closest(part.track, part.among, offered);

  /** Es lief dasselbe wie davor, und nichts stand zur Wahl, was es dort nicht auch gab (eine Folge nur in dieser Sprache, eine ohne Untertitel). */
  function saysNothingNew(part, earlier) {
    const alike = (a, b) => (a && b ? same(a, b) : !a && !b);
    return alike(part.track, earlier.track) && alike(part.heard, earlier.heard) && part.among.every((here) => earlier.among.some((t) => same(t, here)));
  }

  /** Nichts gewaehlt, und die Einstellungen naehmen auto: geht trotzdem weiter, was lief? */
  function goesOn(part, auto, offered, otherVersion, outChannels) {
    const ran = part.track;
    const there = closest(auto, offered, part.among);
    // Eine andere Sprache oder Art: ja, wenn der Titel davor auto auch geboten haette. In einer anderen Fassung desselben Titels ohnehin
    if (!ran || !same(auto, ran)) return !!there || (otherVersion && part.byServer && !!ran);
    // Unter Spuren derselben Sprache und Art ("Full" statt "Signs & Songs") nur, was der Server sich gemerkt haben kann; sonst entschied die Reihenfolge der Datei
    if (!part.byServer || there.Index === ran.Index) return false;
    // Mehrkanal gegen Stereo haengt an der Tonausgabe, und die kann beim naechsten Titel eine andere sein. Bei Stereo waehlt ohnehin die Regel dafuer
    return (otherVersion && outChannels !== 2) || isSurround(there) === isSurround(ran);
  }

  /** Die Tonspur zum Wunsch; null: die Einstellungen entscheiden (sie naehmen auto). */
  function audioTrack({ audio, otherVersion }, offered, auto, outChannels) {
    const wanted = audio.track;
    if (!wanted || !(audio.chosen || (auto && goesOn(audio, auto, offered, otherVersion, outChannels)))) return null;
    const found = closest(wanted, audio.among, offered);
    // Stereo-Ausgabe: die Stereospur derselben Sprache, ausser der Zuschauer hat ihr den Mehrkanalton schon vorgezogen
    const prefersSurround = isSurround(wanted) && Media.stereoAlternative(audio.among, wanted).Index !== wanted.Index;
    if (!found || outChannels !== 2 || !isSurround(found) || prefersSurround) return found;
    const stereo = Media.stereoAlternative(offered, found);
    return same(stereo, found) ? stereo : found;
  }

  /** Die Nummer der Untertitel zum Wunsch, -1: aus; null: die Einstellungen entscheiden (sie naehmen auto). spoken: der Ton, der spielt. */
  function subtitleIndex({ subtitle, otherVersion }, offered, auto, spoken) {
    const wanted = subtitle.track;
    if (!subtitle.chosen) {
      // Eine feste Einstellung hat zu diesem Ton schon entschieden. Auch was der Server nennt, haengt am Ton: nur bei demselben sagt der Vergleich etwas
      if (!subtitle.byServer || !spoken || !subtitle.heard || !same(spoken, subtitle.heard)) return null;
      if (auto && !goesOn(subtitle, auto, offered, otherVersion)) return null;
    }
    if (!wanted) return -1;
    const found = closest(wanted, subtitle.among, offered);
    if (found) return found.Index;
    // Ohne erzwungene braucht der Titel keine; ohne volle wenigstens die erzwungenen derselben Sprache
    if (wanted.IsForced) return -1;
    const spokenIn = language(wanted);
    return offered.find((t) => t.IsForced && !!spokenIn && language(t) === spokenIn)?.Index ?? null;
  }

  // ---------- Die Wahl ----------

  /**
   * Die Fassung mit den Spuren, die in ihr laufen koennen: ohne Umwandeln (prefs.allowTranscode) fehlt, was es nur umgewandelt gibt. Nennt der Server eine davon
   * als Vorgabe, gilt der Ton, den die Datei selbst vorgibt, und Untertitel bleiben aus.
   */
  function playable(source, how) {
    const streams = source?.MediaStreams ?? [];
    if (how.prefs?.allowTranscode !== false || !streams.some(Media.onlyConverted)) return source;
    const MediaStreams = streams.filter((t) => !Media.onlyConverted(t));
    const preset = (index) => numbered(MediaStreams, index)?.Index;
    return {
      ...source, MediaStreams, DefaultSubtitleStreamIndex: preset(source.DefaultSubtitleStreamIndex),
      DefaultAudioStreamIndex: preset(source.DefaultAudioStreamIndex) ?? MediaStreams.find((t) => t.Type === 'Audio' && t.IsDefault)?.Index
    };
  }

  /**
   * Dieselbe Wahl fuer genau diese Fassung, mit den Nummern, die ihre Spuren darin jetzt haben, und nur mit solchen, die es gibt (mit how: die auch laufen).
   * Meinte sie eine andere (auf dem Server liegt inzwischen eine andere Datei), hat hier niemand etwas verlangt.
   */
  function inside(choice, source, how) {
    const here = choice?.mediaSourceId == null || source?.Id == null || choice.mediaSourceId === source.Id;
    const streams = source?.MediaStreams;
    const offered = how ? playable(source, how) : source;
    const known = (asked, type) => {
      const index = choice?.streams?.length ? renumbered(asked, choice.streams, streams ?? []) : asked;
      return here && numbered(ofType(offered, type), index) ? index : null;
    };
    return {
      ...choice, mediaSourceId: source?.Id ?? choice?.mediaSourceId, streams, audioIndex: known(choice?.audioIndex, 'Audio'),
      subtitleIndex: here && choice?.subtitleIndex === -1 ? -1 : known(choice?.subtitleIndex, 'Subtitle')
    };
  }

  /** Was die Einstellungen waehlen, von selbst oder zu der Tonspur audio. */
  const bySettings = (source, wish, how, audio) => Media.pickStreams(source, how.prefs, how.uiLang, how.outChannels, { audio, ownDefaults: !!wish?.otherVersion });

  /** Die Spuren, die spielen: die verlangten Nummern, sonst die aus dem Titel davor, sonst nach den Einstellungen. Ergebnis wie pickStreams. */
  function tracks(version, choice, how) {
    const source = playable(version, how);
    const wish = choice?.wish;
    let out = bySettings(source, wish, how);
    if (wish) {
      const audios = ofType(source, 'Audio');
      const subtitles = ofType(source, 'Subtitle');
      const found = audioTrack(wish, audios, numbered(audios, out.audioIndex), how.outChannels);
      // Welche Untertitel von selbst kommen, haengt am Ton ("Intelligent")
      if (found && found.Index !== out.audioIndex) out = bySettings(source, wish, how, found.Index);
      const index = subtitleIndex(wish, subtitles, numbered(subtitles, out.subtitleIndex), numbered(audios, out.audioIndex));
      out = { ...out, subtitleIndex: index ?? out.subtitleIndex };
    }
    const { audioIndex, subtitleIndex: shown } = inside(choice, version, how);
    return { audioIndex: audioIndex ?? out.audioIndex, subtitleIndex: shown ?? out.subtitleIndex };
  }

  /**
   * Der Wunsch, den diese Wahl dem naechsten Titel mitgibt, nachdem sie in version galt: die Fassung am Eintrag, mit der Vorgabe des Servers (die Antwort auf
   * eine Anfrage nennt als Vorgabe, was die App verlangt hat). playing: was darin laeuft; ohne Angabe, was die Wahl dort ergibt. onlyPicked: nur, was verlangt
   * wurde, geht weiter.
   */
  function forNextTitle(version, choice, how, { playing = tracks(version, choice, how), onlyPicked = false } = {}) {
    const source = playable(version, how);
    const before = choice?.wish;
    // In einer anderen Fassung misst sich, was verlangt wurde, an dem, was der Wunsch dort von selbst ergab
    const automatic = before?.otherVersion ? tracks(source, { wish: before }, how) : bySettings(source, before, how);
    const newAudio = playing.audioIndex !== automatic.audioIndex;
    const byServer = Media.leavesToServer(how.prefs);
    const audios = ofType(source, 'Audio');
    const subtitles = ofType(source, 'Subtitle');
    const heard = numbered(audios, playing.audioIndex);
    const shown = numbered(subtitles, playing.subtitleIndex);

    // known: falsch bei einer Nummer, die es hier nicht gibt; sie sagt nichts, auch nicht "aus". waits: die Spur gehoert zu einem Ton, den es hier nicht gibt
    const part = (track, among, { known, asked, isNew, server, earlier, waits = false }) => {
      const own = asked && known && (isNew || !before?.otherVersion); // in einer anderen Fassung ist nur verlangt, was dort nicht ohnehin gelaufen waere
      let out = known ? { track, among, heard, picked: own, chosen: own && isNew, byServer: server } : UNKNOWN;
      if (!own && earlier) {
        // Eine Wahl gilt weiter, und was es hier nicht gab, auch: dann lief hier etwas anderes nur aus Mangel
        if (earlier.chosen || waits || isMissing(earlier, among) || saysNothingNew(out, earlier)) out = earlier;
        // Ist nur der Ton neu, gehoeren die Untertitel jetzt zu ihm
        else if (before.otherVersion && !isNew) out = newAudio ? { ...earlier, heard } : earlier;
      }
      if (!onlyPicked) return out;
      return out.picked ? { ...out, chosen: true } : UNKNOWN;
    };

    const { audioIndex, subtitleIndex: askedSubtitle } = inside(choice, version, how);
    const askedAudio = audioIndex != null;
    return {
      audio: part(heard, audios, { known: !!heard, asked: askedAudio, isNew: newAudio, server: byServer.audio, earlier: before?.audio }),
      subtitle: part(shown, subtitles, {
        known: !!shown || playing.subtitleIndex < 0, asked: askedSubtitle != null, isNew: playing.subtitleIndex !== automatic.subtitleIndex,
        server: byServer.subtitle, earlier: before?.subtitle,
        waits: !askedAudio && !!before && isMissing(before.audio, audios) // Untertitel, die niemand gewaehlt hat, warten mit ihrem Ton
      }),
      otherVersion: false
    };
  }

  /** Lief der Titel schon? Dann kennt der Server seine Spuren. */
  const hasRun = (item) => !!item?.UserData?.LastPlayedDate || Number(item?.UserData?.PlaybackPositionTicks) > 0;

  /**
   * Dieselbe Wahl fuer die Fassung id des Titels item, in dem sie bis dahin in source galt (Detailseite; Player: playing, was dort laeuft). Lief er noch nie,
   * gehoert die Vorgabe des Servers wirklich zu jeder Fassung: dann gilt dasselbe wie im naechsten Titel.
   */
  function forVersion(id, item, source, choice, how, playing) {
    return { mediaSourceId: id, wish: { ...forNextTitle(source, choice, how, { playing }), otherVersion: !!playing || hasRun(item) } };
  }

  /**
   * Dieselbe Wahl fuer einen spaeteren Teil eines Films aus mehreren Dateien ("Abspielen" auf seiner Seite): ein eigener Eintrag, Fassung und Nummern der Seite
   * gehoeren zum ersten Teil. Lief der Teil schon, zaehlt nur, was auf der Seite verlangt wurde.
   */
  function forLaterPart(part, source, choice, how) {
    const wish = forNextTitle(source, choice, how, { onlyPicked: hasRun(part) });
    return !hasRun(part) || wish.audio.picked || wish.subtitle.picked ? { wish } : {};
  }

  /** Die Fassung, die ein Start meint (req wie bei choose): die verlangte, sonst die mit dem Namen der letzten, sonst die erste des Servers. */
  function version(item, { mediaSourceId, from }) {
    const all = item.MediaSources ?? [];
    return all.find((s) => s.Id === mediaSourceId) ?? all.find((s) => from?.version && s.Name === from.version) ?? all[0];
  }

  /**
   * Ton und Untertitel fuer die Fassung offered des Titels item, im Player wie beim Uebertragen: { source, choice, audioIndex, subtitleIndex }. req.from: der Titel
   * davor oder dieselbe Wiedergabe, die neu laedt oder das Geraet wechselt ({ itemId, source, streams, version, choice, audioIdx, subIdx, unreadable }, player.js
   * _tracksOf). In derselben Fassung bleiben dann die laufenden Spuren, ohne dass sie als gewaehlt gelten, umgezaehlt aus der Liste, nach der sie liefen (streams,
   * sonst die an source). Auch die Vorgabe bleibt die von davor, denn der Server nennt inzwischen, was die App ihm gemeldet hat. Ohne from ein Start von aussen:
   * seine Nummern gelten als verlangt, wenn es seine Fassung und sie darin noch gibt.
   */
  function choose(item, offered, { from, mediaSourceId, audioIndex, subtitleIndex, streams, wish }, how) {
    const source = playable(offered, how);
    if (!from) {
      const choice = inside({ mediaSourceId, audioIndex, subtitleIndex, streams, wish }, offered, how);
      return { source, choice, ...tracks(offered, choice, how) };
    }
    const playing = { audioIndex: from.audioIdx, subtitleIndex: from.subIdx };
    if (from.itemId === item.Id && from.source.Id === source.Id) {
      const { MediaStreams: before = [], DefaultAudioStreamIndex, DefaultSubtitleStreamIndex } = from.source;
      const counted = from.streams?.length ? from.streams : before;
      const now = (index) => (counted.length ? renumbered(index, counted, offered.MediaStreams ?? []) : index);
      const version = { ...offered, DefaultAudioStreamIndex: now(DefaultAudioStreamIndex), DefaultSubtitleStreamIndex: now(DefaultSubtitleStreamIndex) };
      const choice = inside({ ...from.choice, streams: counted }, offered);
      const own = tracks(version, choice, how);
      // Was bisher nicht zur Wahl stand (dieses Konto darf nicht umwandeln lassen), steht es auch jetzt nicht
      const direct = counted.some(Media.onlyConverted) && !before.some(Media.onlyConverted);
      return {
        source: playable(version, direct ? { prefs: { allowTranscode: false } } : how), choice, unreadable: from.unreadable?.map(now).filter((index) => index !== null),
        audioIndex: now(playing.audioIndex) ?? own.audioIndex, subtitleIndex: now(playing.subtitleIndex) ?? own.subtitleIndex
      };
    }
    const choice = from.itemId === item.Id ? forVersion(source.Id, item, from.source, from.choice, how, playing) : { wish: forNextTitle(from.source, from.choice, how, { playing }) };
    return { source, choice, ...tracks(source, choice, how) };
  }

  return { renumbered, playable, inside, tracks, forNextTitle, forVersion, forLaterPart, version, choose };
});
