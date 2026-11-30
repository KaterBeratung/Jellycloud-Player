package dev.jellycloud.player.playback;

import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.net.URLEncoder;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import org.json.JSONObject;

/**
 * Steuerkanal zum Jellyfin-Server (Plan P19, wie src/main/remote-channel.js im Windows-Programm und RemoteControlChannel.swift der Apple-App): offen nur,
 * solange der Player laeuft. Ueber ihn kommt der Stopp an, den ein anderes Geraet desselben Kontos schickt ("Auf diesem Geraet fortsetzen"); der Player
 * schliesst dann wie ueber seinen Knopf (zuerst die genaue Stelle an den Server, dann das Ende einer Umsetzung: JellyfinReporter).
 *   - Beim Oeffnen Steuerung anmelden (SupportsMediaControl), dann verbinden; beim Schliessen trennen und die Steuerung abmelden.
 *   - WebSocket {Server}/socket?deviceId=... mit dem Kopf Authorization (OkHttp, Entscheidung E14); nie das Token in der Adresse.
 *   - ForceKeepAlive: Lebenszeichen in der halben Frist (mindestens 10 s angenommen). Abbruch: neu nach 5 s, bei wiederholtem Scheitern nach 10, 20, 40, dann
 *     alle 60 s; stand eine Verbindung, beginnt die Folge von vorn.
 *   - Nur Stop, Pause, Unpause, PlayPause gehen an den Player; alles andere und Unlesbares wird uebergangen.
 * Alle Zustaende werden auf dem Hauptfaden geaendert. Inhalte und Zugangsdaten erscheinen nie im Protokoll.
 */
final class RemoteChannel {
    interface Listener {
        void onCommand(String command);
    }

    private static final long[] RETRY_MS = { 5_000L, 10_000L, 20_000L, 40_000L, 60_000L };
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    // Ein Client fuer alle Kanaele (eigene Faeden und Verbindungen); readTimeout 0: der WebSocket wartet beliebig lange auf die naechste Nachricht
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false) // das Token geht nur an den angemeldeten Server
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build();

    private final String base;
    private final String auth;
    private final String deviceId;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private boolean open;
    private int generation;
    private int failures;
    private WebSocket socket;
    private Runnable pulse;
    private Runnable retry;

    RemoteChannel(String base, String auth, String deviceId, Listener listener) {
        this.base = base == null ? "" : base.replaceAll("/+$", "");
        this.auth = auth == null ? "" : auth;
        this.deviceId = deviceId == null ? "" : deviceId;
        this.listener = listener;
    }

    /** Oeffnet den Kanal (Steuerung anmelden, dann verbinden). Ohne Server oder Anmeldung geschieht nichts. */
    void open() {
        if (open || !base.matches("(?i)^https?://.+") || !auth.contains("Token=")) return;
        open = true;
        final int mine = ++generation;
        failures = 0;
        postCapabilities(true, () -> main.post(() -> connect(mine)));
    }

    /** Schliesst den Kanal und meldet die Steuerung ab. */
    void close() {
        if (!open) return;
        open = false;
        generation++;
        if (retry != null) main.removeCallbacks(retry);
        retry = null;
        stopPulse();
        WebSocket s = socket;
        socket = null;
        if (s != null) s.close(1000, null);
        postCapabilities(false, null);
    }

    private void connect(int mine) {
        if (mine != generation || !open) return;
        String url;
        try {
            url = base + "/socket?deviceId=" + URLEncoder.encode(deviceId, "UTF-8");
        } catch (Exception e) {
            return;
        }
        final boolean[] heard = { false }; // die Verbindung stand (sie wurde geoeffnet oder es kam eine Nachricht)
        Request request = new Request.Builder().url(url).header("Authorization", auth).build();
        final WebSocket[] self = new WebSocket[1];
        self[0] = HTTP.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onOpen(WebSocket ws, Response response) {
                main.post(() -> {
                    if (current(mine, ws)) heard[0] = true;
                });
            }

            @Override
            public void onMessage(WebSocket ws, String text) {
                main.post(() -> {
                    if (!current(mine, ws)) return;
                    heard[0] = true;
                    handle(ws, text);
                });
            }

            @Override
            public void onClosing(WebSocket ws, int code, String reason) {
                ws.close(1000, null);
            }

            @Override
            public void onClosed(WebSocket ws, int code, String reason) {
                main.post(() -> ended(mine, ws, heard[0]));
            }

            @Override
            public void onFailure(WebSocket ws, Throwable t, Response response) {
                main.post(() -> ended(mine, ws, heard[0]));
            }
        });
        socket = self[0];
    }

    private boolean current(int mine, WebSocket ws) {
        return mine == generation && open && socket == ws;
    }

    private void ended(int mine, WebSocket ws, boolean connected) {
        if (!current(mine, ws)) return;
        socket = null;
        stopPulse();
        failures = connected ? 0 : failures + 1;
        retry = () -> connect(mine);
        main.postDelayed(retry, RETRY_MS[Math.min(failures, RETRY_MS.length - 1)]);
    }

    /** Eine Nachricht des Servers: Befehle an den Player, Lebenszeichen auf Verlangen, alles andere uebergehen. */
    private void handle(WebSocket ws, String text) {
        try {
            JSONObject o = new JSONObject(text);
            String type = o.optString("MessageType", "");
            if ("Playstate".equals(type)) {
                JSONObject data = o.optJSONObject("Data");
                String c = data == null ? "" : data.optString("Command", "");
                if ("Stop".equals(c) || "Pause".equals(c) || "Unpause".equals(c) || "PlayPause".equals(c)) listener.onCommand(c);
            } else if ("ForceKeepAlive".equals(type)) {
                startPulse(ws, Math.max(10, o.optInt("Data", 60)));
            }
        } catch (Exception ignored) {
            // unlesbar: uebergehen
        }
    }

    /** Lebenszeichen in der halben Frist des Servers, sofort das erste. */
    private void startPulse(WebSocket ws, int seconds) {
        stopPulse();
        final long every = seconds * 1000L / 2;
        pulse = new Runnable() {
            @Override
            public void run() {
                if (socket != ws || !open) return;
                ws.send("{\"MessageType\":\"KeepAlive\"}");
                main.postDelayed(this, every);
            }
        };
        pulse.run();
    }

    private void stopPulse() {
        if (pulse != null) main.removeCallbacks(pulse);
        pulse = null;
    }

    /** Faehigkeiten dieser Sitzung (Steuerung an oder aus); then laeuft danach, auch wenn die Meldung scheitert. */
    private void postCapabilities(boolean mediaControl, Runnable then) {
        String body = "{\"PlayableMediaTypes\":[\"Audio\",\"Video\"],\"SupportedCommands\":[],\"SupportsMediaControl\":" + mediaControl + ",\"SupportsPersistentIdentifier\":true}";
        Request r = new Request.Builder()
            .url(base + "/Sessions/Capabilities/Full")
            .header("Authorization", auth)
            .post(RequestBody.create(body, JSON))
            .build();
        HTTP.newBuilder().readTimeout(8, TimeUnit.SECONDS).build().newCall(r).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                if (then != null) then.run();
            }

            @Override
            public void onResponse(Call call, Response response) {
                response.close();
                if (then != null) then.run();
            }
        });
    }
}
