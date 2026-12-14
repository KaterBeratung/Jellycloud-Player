package dev.jellycloud.player.playback;

import android.os.Handler;
import android.os.HandlerThread;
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
 * Zustand, Lebenszeichen und neue Versuche laufen auf einem eigenen Faden (`jc-remote-channel`), nicht auf dem Hauptfaden; nur die Meldungen an den
 * Zuhoerer (onCommand, onChange) kommen auf dem Hauptfaden an. Bis 1.2.85 lief alles auf dem Hauptfaden: das Lebenszeichen alle 30 s und bei fehlendem
 * Server die Versuche alle 60 s planten sich dort fuer die ganze Sitzung neu (seit der Live-Aktualisierung solange die App zu sehen ist); die
 * Oberflaechen-Tests wurden damit nie ruhig. Inhalte und Zugangsdaten erscheinen nie im Protokoll.
 *
 * Seit 1.2.86 (Apple 116.12) gibt es denselben Baustein ein zweites Mal ohne Steuerung (mediaControl false, AppModel der App): er hoert nur zu, solange
 * die App zu sehen ist, und meldet Aenderungen der Mediathek und des Spielstands (Listener.onChange, Regeln in core/LiveRefresh.kt). Er meldet dem Server
 * keine Steuerung an und nimmt sie beim Schliessen auch nicht zurueck: sonst waere die Sitzung ausserhalb des Players steuerbar, oder das Schliessen
 * naehme dem laufenden Player die Steuerung.
 */
public final class RemoteChannel {
    public interface Listener {
        void onCommand(String command);

        /**
         * Der Server meldet eine Aenderung: library true = die Mediathek (added: es kam etwas dazu), false = Spielstand, Gesehen oder Favorit. Meldungen
         * ohne Eintraege (nur Ordner) kommen nicht an.
         */
        default void onChange(boolean library, boolean added) {}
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
    private final boolean mediaControl;
    private final Listener listener;
    /** Meldungen an den Zuhoerer. */
    private final Handler main = new Handler(Looper.getMainLooper());
    /** Zustand und Zeitgeber aller Kanaele: ein Faden fuer alle, er lebt mit dem Prozess. */
    private final Handler worker = new Handler(WORKER.getLooper());
    private static final HandlerThread WORKER = startWorker();

    private static HandlerThread startWorker() {
        HandlerThread t = new HandlerThread("jc-remote-channel");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** Gewuenscht (zwischen open und close), vom Aufrufer gesetzt; `open` folgt ihm auf dem Faden des Kanals. */
    private volatile boolean wanted;
    private boolean open;
    private int generation;
    private int failures;
    private WebSocket socket;
    private Runnable pulse;
    private Runnable retry;

    RemoteChannel(String base, String auth, String deviceId, Listener listener) {
        this(base, auth, deviceId, true, listener);
    }

    /** mediaControl: meldet die Sitzung als steuerbar an (der Kanal des Players); false: hoert nur zu (Live-Aktualisierung der App). */
    public RemoteChannel(String base, String auth, String deviceId, boolean mediaControl, Listener listener) {
        this.base = base == null ? "" : base.replaceAll("/+$", "");
        this.auth = auth == null ? "" : auth;
        this.deviceId = deviceId == null ? "" : deviceId;
        this.mediaControl = mediaControl;
        this.listener = listener;
    }

    /** Oeffnet den Kanal (Steuerung anmelden, dann verbinden). Ohne Server oder Anmeldung geschieht nichts. Von jedem Faden. */
    public void open() {
        if (wanted || !base.matches("(?i)^https?://.+") || !auth.contains("Token=")) return;
        wanted = true;
        worker.post(this::start);
    }

    /** Schliesst den Kanal und meldet die Steuerung ab (nur der Kanal des Players hatte sie angemeldet). Von jedem Faden. */
    public void close() {
        if (!wanted) return;
        wanted = false;
        worker.post(this::stop);
    }

    /** Ist der Kanal gewuenscht (zwischen open und close)? */
    public boolean isOpen() {
        return wanted;
    }

    private void start() {
        if (open) return;
        open = true;
        final int mine = ++generation;
        failures = 0;
        if (mediaControl) postCapabilities(true, () -> worker.post(() -> connect(mine)));
        else connect(mine);
    }

    private void stop() {
        if (!open) return;
        open = false;
        generation++;
        if (retry != null) worker.removeCallbacks(retry);
        retry = null;
        stopPulse();
        WebSocket s = socket;
        socket = null;
        if (s != null) s.close(1000, null);
        if (mediaControl) postCapabilities(false, null);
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
                worker.post(() -> {
                    if (current(mine, ws)) heard[0] = true;
                });
            }

            @Override
            public void onMessage(WebSocket ws, String text) {
                worker.post(() -> {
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
                worker.post(() -> ended(mine, ws, heard[0]));
            }

            @Override
            public void onFailure(WebSocket ws, Throwable t, Response response) {
                worker.post(() -> ended(mine, ws, heard[0]));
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
        worker.postDelayed(retry, RETRY_MS[Math.min(failures, RETRY_MS.length - 1)]);
    }

    /** Eine Nachricht des Servers: Befehle an den Player, Lebenszeichen auf Verlangen, Aenderungen an den Zuhoerer, alles andere uebergehen. */
    private void handle(WebSocket ws, String text) {
        try {
            JSONObject o = new JSONObject(text);
            String type = o.optString("MessageType", "");
            if ("Playstate".equals(type)) {
                JSONObject data = o.optJSONObject("Data");
                String c = data == null ? "" : data.optString("Command", "");
                if ("Stop".equals(c) || "Pause".equals(c) || "Unpause".equals(c) || "PlayPause".equals(c)) deliver(() -> listener.onCommand(c));
            } else if ("ForceKeepAlive".equals(type)) {
                startPulse(ws, Math.max(10, o.optInt("Data", 60)));
            } else if ("LibraryChanged".equals(type)) {
                // Jellyfin nennt, was dazukam, wegfiel und sich aenderte; leere Meldungen (nur Ordner) gibt es auch: sie aendern nichts
                JSONObject data = o.optJSONObject("Data");
                int added = count(data, "ItemsAdded");
                final boolean more = added > 0;
                if (added + count(data, "ItemsRemoved") + count(data, "ItemsUpdated") > 0) deliver(() -> listener.onChange(true, more));
            } else if ("UserDataChanged".equals(type)) {
                deliver(() -> listener.onChange(false, false));
            }
        } catch (Exception ignored) {
            // unlesbar: uebergehen
        }
    }

    /** An den Zuhoerer auf dem Hauptfaden; nach close nichts mehr (eine Meldung kann zwischen Empfang und Zustellung geschlossen worden sein). */
    private void deliver(Runnable r) {
        main.post(() -> {
            if (wanted) r.run();
        });
    }

    private static int count(JSONObject data, String key) {
        org.json.JSONArray a = data == null ? null : data.optJSONArray(key);
        return a == null ? 0 : a.length();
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
                worker.postDelayed(this, every);
            }
        };
        pulse.run();
    }

    private void stopPulse() {
        if (pulse != null) worker.removeCallbacks(pulse);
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
