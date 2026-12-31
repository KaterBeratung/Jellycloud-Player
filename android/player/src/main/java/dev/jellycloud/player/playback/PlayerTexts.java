package dev.jellycloud.player.playback;

import java.util.Locale;

/**
 * Texte des Players in der Sprache der App (die Huelle schickt "de" oder "en", wie die Oberflaeche eingestellt ist; das Handy kann eine andere Sprache
 * haben). Wortlaut wie im Player unter Windows (src/player/player.js).
 */
final class PlayerTexts {
    /** Sprache der Texte, fuer Namen von Sprachen und Zahlen. */
    final Locale locale;
    final String back;
    final String skipIntro;
    final String next;
    final String upnextPlay;
    final String upnextHide;
    final String upnextLoading;
    final String close;
    /** Knopf und Menue "Qualitaet & Bildformat" (Apple-App: PlayerPictureMenu) mit seinen Abschnitten "Qualitaet" und "Bildformat". */
    final String picture;
    final String quality;
    final String format;
    final String auto;
    final String fit;
    final String fill;
    final String stretch;
    final String audio;
    final String subtitles;
    final String off;
    final String play;
    final String pause;
    final String rewind;
    final String forward;
    final String speed;
    final String normal;
    final String timeline;
    /** Lautstaerke oben rechts und ihr Knopf (VolumeBar). */
    final String volume;
    final String mute;
    final String unmute;
    final String parts;
    final String version;
    /** Name der Mitteilungskategorie fuer „Laeuft gerade“ (Einstellungen des Systems). */
    final String playback;
    private final String track;
    private final String seconds;
    private final String skipped;
    private final String upnextIn;
    private final String autoShows;
    private final String segIntro;
    private final String segOutro;
    private final String segRecap;
    private final String segPreview;
    /** Meldungen, wenn die Wiedergabe scheitert (gehen an die Oberflaeche zurueck). */
    final String serverUnreachable;
    final String serverRefused;
    private final String playbackFailed;
    private final String startFailed;
    private final String unchanged;

    private PlayerTexts(boolean de) {
        locale = de ? Locale.GERMAN : Locale.ENGLISH;
        back = de ? "Zurück" : "Back";
        skipIntro = de ? "Intro überspringen" : "Skip intro";
        next = de ? "Nächste Folge" : "Next episode";
        upnextPlay = de ? "Abspielen" : "Play";
        upnextHide = de ? "Ausblenden" : "Hide";
        upnextLoading = de ? "Lädt" : "Loading";
        close = de ? "Schließen" : "Close";
        picture = de ? "Qualität & Bildformat" : "Quality & aspect ratio";
        quality = de ? "Qualität" : "Quality";
        format = de ? "Bildformat" : "Aspect ratio";
        auto = de ? "Automatisch" : "Automatic";
        fit = de ? "Einpassen" : "Fit";
        fill = de ? "Füllen" : "Fill";
        stretch = de ? "Dehnen" : "Stretch";
        audio = de ? "Tonspur" : "Audio";
        subtitles = de ? "Untertitel" : "Subtitles";
        off = de ? "Aus" : "Off";
        play = de ? "Abspielen" : "Play";
        pause = de ? "Pause" : "Pause";
        rewind = de ? "10 Sekunden zurück" : "Back 10 seconds";
        forward = de ? "10 Sekunden vor" : "Forward 10 seconds";
        speed = de ? "Tempo" : "Speed";
        normal = de ? "Normal" : "Normal";
        timeline = de ? "Zeitleiste" : "Timeline";
        volume = de ? "Lautstärke" : "Volume";
        mute = de ? "Stumm schalten" : "Mute";
        unmute = de ? "Ton einschalten" : "Unmute";
        parts = de ? "Teile" : "Parts";
        version = "Version";
        playback = de ? "Wiedergabe" : "Playback";
        track = de ? "Spur %d" : "Track %d";
        seconds = "%d s";
        skipped = de ? "%s übersprungen" : "%s skipped";
        upnextIn = de ? "Startet in %d s" : "Starts in %d s";
        autoShows = de ? "Automatisch (%s)" : "Automatic (%s)";
        segIntro = "Intro";
        segOutro = de ? "Abspann" : "Credits";
        segRecap = de ? "Rückblick" : "Recap";
        segPreview = de ? "Vorschau" : "Preview";
        serverUnreachable = de ? "Der Server ist nicht erreichbar" : "The server can’t be reached";
        serverRefused = de ? "Der Server hat die Wiedergabe abgelehnt" : "The server refused playback";
        playbackFailed = de ? "Die Wiedergabe ist fehlgeschlagen (%s)" : "Playback failed (%s)";
        startFailed = de ? "Der Player konnte nicht starten: %s" : "The player couldn’t start: %s";
        unchanged = de ? "Umschalten nicht möglich: %s" : "Couldn’t switch: %s";
    }

    /** "Die Wiedergabe ist fehlgeschlagen (ERROR_CODE_...)". */
    String playbackFailed(String code) {
        return String.format(Locale.ROOT, playbackFailed, code);
    }

    /** "Der Player konnte nicht starten: IllegalStateException (...)". */
    String startFailed(String what) {
        return String.format(Locale.ROOT, startFailed, what);
    }

    /** "Umschalten nicht moeglich: Server antwortet nicht" (andere Spur, Fassung oder Qualitaet). */
    String unchanged(String reason) {
        return String.format(Locale.ROOT, unchanged, reason);
    }

    static PlayerTexts of(String lang) {
        return new PlayerTexts(lang == null || lang.isEmpty() || lang.startsWith("de"));
    }

    /** "Rueckblick uebersprungen" */
    String skipped(String type) {
        String name;
        switch (type) {
            case "Outro":
                name = segOutro;
                break;
            case "Recap":
                name = segRecap;
                break;
            case "Preview":
                name = segPreview;
                break;
            default:
                name = segIntro;
                break;
        }
        return String.format(skipped, name);
    }

    /** "Spur 2": Spur ohne Namen und Sprache. */
    String track(int n) {
        return String.format(Locale.ROOT, track, n);
    }

    /** "20 s": Anzeige beim Spulen per Doppeltippen. */
    String seconds(int s) {
        return String.format(Locale.ROOT, seconds, s);
    }

    String upnextIn(int seconds) {
        return String.format(Locale.ROOT, upnextIn, seconds);
    }

    /** "1,25×" beziehungsweise "1.25×": ein Tempo, das nicht "Normal" ist. */
    String times(float speed) {
        String n = speed == Math.round(speed) ? String.valueOf(Math.round(speed)) : String.valueOf(speed);
        return (Locale.GERMAN.equals(locale) ? n.replace('.', ',') : n) + "×";
    }

    String formatName(String f) {
        switch (f) {
            case "fit":
                return fit;
            case "fill":
                return fill;
            case "stretch":
                return stretch;
            default:
                return auto;
        }
    }

    /** "Automatisch (Fuellen)": was Automatisch gerade bedeutet. */
    String autoShows(String shown) {
        return String.format(autoShows, formatName(shown));
    }
}
