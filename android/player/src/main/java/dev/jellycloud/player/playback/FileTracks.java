package dev.jellycloud.player.playback;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Direct Play: welche Nummer eine Spur der Datei bei Jellyfin hat. Media3 kennt nur die Spuren der Datei, der Server zaehlt seine Streams; beide
 * zaehlen je Art in der Reihenfolge der Datei (so ordnet auch Windows die Spuren von mpv zu: mpvTrackId in src/main/profile.js). Die Huelle nennt
 * die Nummern der Ton- und Untertitelspuren in der Datei ({ "audio": [1, 2], "subtitles": [3, 4] }); Untertitel aus Dateien neben dem Video
 * tragen ihre Nummer in der Kennung ihrer Spur (externalId). Sieht Media3 je Art nicht genauso viele Spuren wie der Server (eine Spur, die nur einer
 * von beiden kennt), gilt keine Zuordnung: UNKNOWN, die Spuren des Plans bleiben dann, was sie sind.
 */
final class FileTracks {
    /** Keine sichere Zuordnung. */
    static final int UNKNOWN = Integer.MIN_VALUE;
    private static final String EXTERNAL = "jellyfin-stream:";

    private final int[] audio;
    private final int[] subtitles;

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
            return new FileTracks(numbers(o.optJSONArray("audio")), numbers(o.optJSONArray("subtitles")));
        } catch (Exception e) {
            return null;
        }
    }

    private static int[] numbers(JSONArray a) {
        int[] out = new int[a == null ? 0 : a.length()];
        for (int i = 0; i < out.length; i++) out[i] = a.optInt(i, UNKNOWN);
        return out;
    }

    /**
     * Nummer bei Jellyfin der Spur an dieser Stelle der Datei.
     *
     * @param ordinal Stelle unter den Spuren dieser Art in der Datei, ab 0
     * @param count   wie viele Spuren dieser Art Media3 in der Datei sieht (auch die, die das Geraet nicht abspielt)
     */
    int streamIndex(boolean audioType, int ordinal, int count) {
        int[] list = audioType ? audio : subtitles;
        return count == list.length && ordinal >= 0 && ordinal < list.length ? list[ordinal] : UNKNOWN;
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
