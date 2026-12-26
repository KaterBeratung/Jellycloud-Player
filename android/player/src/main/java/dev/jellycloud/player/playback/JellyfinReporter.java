package dev.jellycloud.player.playback;

import android.os.Handler;
import android.os.Looper;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;
import org.json.JSONObject;

/**
 * Meldet die Wiedergabe an den Jellyfin-Server (wie src/main/player.js im Windows-Programm): Start, Fortschritt, Ende.
 * Laeuft auf einem eigenen Faden und ueberlebt das Schliessen des Players, damit die letzte Stelle noch ankommt (Weiterschauen).
 * Fehler werden verschluckt: eine Meldung darf die Wiedergabe nie aufhalten. Nur das Ende holt die Huelle nach (PlayerHost.stopReport).
 */
final class JellyfinReporter {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    /** Laeuft nach allen bis jetzt eingereihten Meldungen (ein Faden, der Reihe nach). */
    static void afterPending(Runnable task) {
        IO.execute(task);
    }

    private final String base;
    private final String auth;
    private final String deviceId;
    private final String itemId;
    private final String mediaSourceId;
    private final String playSessionId;
    private final String method;
    /** Der Server baut den Strom (HLS: Transcode, auch Direct Stream): beim Ende wird sein Prozess beendet, nur der eigene (Plan P20, X6). */
    private final boolean hls;
    private int audioIndex = -1;
    private int subtitleIndex = -1;
    private PlayerHost host;
    /** Der Anfang ist gemeldet. */
    private boolean started;

    JellyfinReporter(String base, String auth, String deviceId, String itemId, String mediaSourceId, String playSessionId, String method, boolean hls) {
        this.base = base == null ? "" : base.replaceAll("/+$", "");
        this.auth = auth == null ? "" : auth;
        this.deviceId = deviceId == null ? "" : deviceId;
        this.itemId = itemId == null ? "" : itemId;
        this.mediaSourceId = mediaSourceId == null ? "" : mediaSourceId;
        this.playSessionId = playSessionId == null ? "" : playSessionId;
        this.method = method == null ? "DirectPlay" : method;
        this.hls = hls;
    }

    void setStreams(int audioIndex, int subtitleIndex) {
        this.audioIndex = audioIndex;
        this.subtitleIndex = subtitleIndex;
    }

    /** Erfaehrt, ob das Ende ankam. */
    void setHost(PlayerHost host) {
        this.host = host;
    }

    void start(long positionMs, boolean paused) {
        started = true;
        post("/Sessions/Playing", body(positionMs, paused));
    }

    void progress(long positionMs, boolean paused) {
        post("/Sessions/Playing/Progress", body(positionMs, paused));
    }

    /**
     * Ende dieser Wiedergabe. Ein Ende meldet nur, wer auch angefangen hat: "Von Anfang" und gleich wieder zurueck schickte bis 1.2.127 die Stelle 0 und
     * loeschte damit die gemerkte. Der Strom des Servers endet immer, gleich danach: auch wenn das Ende nicht ankam. Nach einem Fehler geht die Stelle ebenso
     * an den Server; mit "Failed" merkte Jellyfin sie sich nicht (bis 1.2.128).
     */
    void stop(long positionMs) {
        if (started) {
            String report = body(positionMs, false);
            send("POST", "/Sessions/Playing/Stopped", report, host == null ? null : host.stopReport(itemId, report));
        }
        if (hls && !playSessionId.isEmpty()) {
            // Den Prozess des Servers beenden (Transcode oder Remux fuer Direct Stream), sonst laeuft er weiter und belegt den Server
            try {
                delete("/Videos/ActiveEncodings?deviceId=" + URLEncoder.encode(deviceId, "UTF-8") + "&playSessionId=" + URLEncoder.encode(playSessionId, "UTF-8"));
            } catch (Exception ignored) {
                // ohne Kodierung der Parameter nichts zu tun
            }
        }
    }

    private String body(long positionMs, boolean paused) {
        try {
            JSONObject o = new JSONObject();
            o.put("ItemId", itemId);
            o.put("MediaSourceId", mediaSourceId);
            if (!playSessionId.isEmpty()) o.put("PlaySessionId", playSessionId);
            o.put("PositionTicks", Math.max(0L, positionMs) * 10_000L);
            o.put("PlayMethod", method);
            o.put("IsPaused", paused);
            o.put("IsMuted", false);
            o.put("CanSeek", true);
            o.put("VolumeLevel", 100);
            o.put("RepeatMode", "RepeatNone");
            o.put("PlaybackOrder", "Default");
            if (audioIndex >= 0) o.put("AudioStreamIndex", audioIndex);
            o.put("SubtitleStreamIndex", subtitleIndex); // -1 = aus: ohne Angabe behielte der Server den Untertitel, den er kennt
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private void post(String path, String json) {
        send("POST", path, json, null);
    }

    private void delete(String path) {
        send("DELETE", path, null, null);
    }

    /** answer erfaehrt auf dem Hauptfaden den Status der Antwort (0: keine). */
    private void send(String verb, String path, String json, IntConsumer answer) {
        if (base.isEmpty() || itemId.isEmpty()) return;
        IO.execute(() -> {
            HttpURLConnection c = null;
            int status = 0;
            try {
                c = (HttpURLConnection) new URL(base + path).openConnection();
                c.setInstanceFollowRedirects(false); // das Token geht nur an den angemeldeten Server, nie an das Ziel einer Weiterleitung
                c.setRequestMethod(verb);
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                if (!auth.isEmpty()) c.setRequestProperty("Authorization", auth);
                if (json != null) {
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(json.getBytes(StandardCharsets.UTF_8));
                    }
                }
                status = c.getResponseCode();
            } catch (Exception ignored) {
                // Meldungen sind nicht kritisch
            } finally {
                if (c != null) c.disconnect();
            }
            if (answer == null) return;
            int result = status;
            new Handler(Looper.getMainLooper()).post(() -> answer.accept(result));
        });
    }
}
