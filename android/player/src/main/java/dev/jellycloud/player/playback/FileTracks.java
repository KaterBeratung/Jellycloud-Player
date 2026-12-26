package dev.jellycloud.player.playback;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Direct Play: welche Nummer eine Spur der Datei bei Jellyfin hat. Media3 kennt nur die Spuren der Datei, der Server zaehlt seine Streams; beide
 * zaehlen je Art in der Reihenfolge der Datei (so ordnet auch Windows die Spuren von mpv zu: mpvTrackId in src/main/profile.js). Die Huelle nennt
 * die Nummern der Ton- und Untertitelspuren in der Datei ({ "audio": [1, 2], "subtitles": [3, 4] }); Untertitel aus Dateien neben dem Video
 * tragen ihre Nummer in der Kennung ihrer Spur (externalId). Blendet die Bibliothek eingebettete Untertitel aus, fehlen sie in der Liste, nicht aber in der
 * Zaehlung des Servers: null haelt dort ihre Stelle. Sieht Media3 je Art nicht genauso viele Spuren wie der Server (eine Spur, die nur einer von beiden
 * kennt), gilt keine Zuordnung: UNKNOWN, die Spuren des Plans bleiben dann, was sie sind.
 * Dazu die Namen aller Spuren ("names": { "audio": [{ index, label, detail }], "subtitles": [...] }), wie sie auch auf der Detailseite stehen.
 */
final class FileTracks {
    /** Keine sichere Zuordnung. */
    static final int UNKNOWN = Integer.MIN_VALUE;
    private static final String EXTERNAL = "jellyfin-stream:";

    /** Zeile einer Spur im Menue: die Sprache (sonst ihr Titel), darunter Format und Besonderheiten. */
    static final class Name {
        final String label;
        final String detail;

        Name(String label, String detail) {
            this.label = label;
            this.detail = detail;
        }

        /** Eine Spur aus der Liste der Huelle; null ohne Namen. */
        static Name of(JSONObject o) {
            String label = o == null ? "" : o.optString("label", "");
            return label.isEmpty() ? null : new Name(label, o.optString("detail", ""));
        }
    }

    private final int[] audio;
    private final int[] subtitles;
    private final Map<Integer, Name> names = new HashMap<>();
    private final List<Integer> allAudio = new ArrayList<>();
    private final List<Integer> allSubtitles = new ArrayList<>();

    /** Nummern der Ton- und der Untertitelspuren in der Datei, je in ihrer Reihenfolge. */
    FileTracks(int[] audio, int[] subtitles) {
        this.audio = audio;
        this.subtitles = subtitles;
    }

    /** null ohne Angabe (HLS: dort kommt die Liste der Spuren vom Server; Capacitor-App) oder bei einer unlesbaren. */
    static FileTracks fromJson(String json) {
        if (json == null || json.isEmpty() || "null".equals(json)) return null;
        try {
            JSONObject o = new JSONObject(json);
            FileTracks t = new FileTracks(numbers(o.optJSONArray("audio")), numbers(o.optJSONArray("subtitles")));
            JSONObject names = o.optJSONObject("names");
            if (names != null) {
                t.readNames(names.optJSONArray("audio"), t.allAudio);
                t.readNames(names.optJSONArray("subtitles"), t.allSubtitles);
            }
            return t;
        } catch (Exception e) {
            return null;
        }
    }

    private void readNames(JSONArray list, List<Integer> all) {
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject one = list.optJSONObject(i);
            Name name = Name.of(one);
            if (name == null) continue;
            names.put(one.optInt("index", UNKNOWN), name);
            all.add(one.optInt("index", UNKNOWN));
        }
    }

    /** Name der Spur mit dieser Nummer bei Jellyfin; null, wenn die Huelle keinen nennt. */
    Name name(int streamIndex) {
        return names.get(streamIndex);
    }

    /** Alle Spuren dieser Art, die der Server kennt, in seiner Reihenfolge: auch die aus Dateien neben dem Video und solche, die das Geraet nicht abspielt. */
    List<Integer> all(boolean audioType) {
        return audioType ? allAudio : allSubtitles;
    }

    private static int[] numbers(JSONArray a) {
        int[] out = new int[a == null ? 0 : a.length()];
        for (int i = 0; i < out.length; i++) out[i] = a.optInt(i, UNKNOWN);
        return out;
    }

    /**
     * Nummer bei Jellyfin der Spur an dieser Stelle der Datei. Ob eine Luecke in der Zaehlung des Servers ein ausgeblendeter Untertitel ist oder etwas
     * anderes (Daten, ein Anhang), sagt erst, wie viele Media3 sieht. Ausgeblendete am Ende verraet nichts als eine groessere Zahl.
     *
     * @param ordinal Stelle unter den Spuren dieser Art in der Datei, ab 0
     * @param count   wie viele Spuren dieser Art Media3 in der Datei sieht (auch die, die das Geraet nicht abspielt)
     */
    int streamIndex(boolean audioType, int ordinal, int count) {
        int[] list = audioType ? audio : subtitles;
        int hidden = 0;
        for (int n : list) if (n == UNKNOWN) hidden++;
        if (count == list.length || (hidden > 0 && count > list.length)) return ordinal >= 0 && ordinal < list.length ? list[ordinal] : UNKNOWN;
        if (hidden == 0 || count != list.length - hidden) return UNKNOWN;
        int at = 0;
        for (int n : list) if (n != UNKNOWN && at++ == ordinal) return n;
        return UNKNOWN;
    }

    /**
     * Passt die Zaehlung (streamIndex) bei so vielen Spuren dieser Art in der Datei? Sieht Media3 darin keine oder nennt der Server keine, gibt es nichts zu
     * verwechseln.
     */
    boolean fits(boolean audioType, int count) {
        boolean known = false;
        for (int n : audioType ? audio : subtitles) known |= n != UNKNOWN;
        if (!known) return true;
        for (int i = 0; i < count; i++) if (streamIndex(audioType, i, count) != UNKNOWN) return true;
        return count == 0;
    }

    /** Kennung fuer einen Untertitel aus einer Datei neben dem Video (MediaItem.SubtitleConfiguration); null ohne Nummer. */
    static String externalId(int streamIndex) {
        return streamIndex >= 0 ? EXTERNAL + streamIndex : null;
    }

    /** Nummer aus einer solchen Kennung (Media3 stellt ihr beim Zusammenfuehren der Quellen etwas voran), sonst UNKNOWN. */
    static int externalIndex(String formatId) {
        int at = formatId == null ? -1 : formatId.lastIndexOf(EXTERNAL);
        if (at < 0) return UNKNOWN;
        try {
            int n = Integer.parseInt(formatId.substring(at + EXTERNAL.length()));
            return n >= 0 ? n : UNKNOWN;
        } catch (NumberFormatException e) {
            return UNKNOWN;
        }
    }
}
