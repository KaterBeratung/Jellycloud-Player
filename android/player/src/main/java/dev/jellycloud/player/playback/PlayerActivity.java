package dev.jellycloud.player.playback;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Vollbild-Player der Android-Apps (Media3 / ExoPlayer), gemeinsam fuer die Capacitor-App (mobile/) und die native App (android/app). Spielt die Adresse,
 * die die Huelle beim Server ausgehandelt hat (Direct Play oder HLS), meldet Start, Fortschritt (alle 10 s) und Ende an Jellyfin (JellyfinReporter) und
 * gibt am Schluss { positionMs, durationMs, ended, error, errorKind } an die Huelle (PlayerHost, vor dem Start mit setHost angemeldet).
 * Bedienung (seit 1.2.27): eigene Steuerung im Jellycloud-Stil (PlayerControls: Zurueck, Titel, Tags, Glas-Kapsel mit Tonspur, Untertitel, Bildformat
 * und Tempo, Abspielen/Pause zwischen -10/+10 s, Zeitleiste, "Naechste Folge", Doppeltippen zum Spulen) und Auswahl als Glas-Menue (GlassMenu).
 *
 * Plan P22 (Entscheidung E10 "Wie Apple, ueberall"; Regeln wie unter Windows, src/shared/player-rules.js, hier SkipRules):
 *  - ueber dem Bild nur "Intro ueberspringen" (bei "Automatisch" fuellt sich der Knopf), Rueckblick und Vorschau automatisch mit kurzer Meldung;
 *  - Abspann bis ans Ende: Bildschirm "Naechste Folge" mit Countdown, das Bild laeuft links klein weiter; sonst am Ende der Folge;
 *  - Bildformat (Automatisch, Einpassen, Fuellen, Dehnen), Untertitelstil aus den Einstellungen.
 * Naechste Folge, andere Spur bei HLS und der Rueckfall auf Transcode laufen ueber die Huelle, der Player bleibt dabei offen: er bittet sie um einen neuen
 * Plan (PlayerHost.request) und bekommt ihn mit load(). So blitzt die Oberflaeche nicht auf und das Bild dreht sich nicht zurueck. Ebenso ein anderer Teil
 * eines Films aus mehreren Dateien (Knopf "Teile", am Ende der naechste ohne Countdown) und eine andere Fassung (Knopf "Version"): PlayerHost.requestItem.
 * Startet die Huelle den Player ohne "url" (nur Sitzung und Darstellung), oeffnet er sofort mit dem Ladekreis und bittet um den ersten Plan ("start").
 */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends AppCompatActivity {
    private static final String TAG = "JellycloudPlayer";
    private static final long PROGRESS_MS = 10_000L;
    /** Lebenszyklus (Plan P20, wie src/shared/lifecycle.js): im Hintergrund endet die Sitzung nach dieser Frist ... */
    private static final long BACKGROUND_GRACE_MS = 20_000L;
    /** ... und spaetestens nach dieser Zeit ohne beabsichtigte Wiedergabe (Rueckkehr nach laengerer Abwesenheit). */
    private static final long LIMIT_MS = 30_000L;
    /** Takt der Regeln fuer Ueberspringen und Countdown (unter Windows: die Zeitmeldung von mpv). */
    private static final long RULES_MS = 250L;
    /** So lange steht "... uebersprungen" (player-rules.js NOTICE_MS). */
    private static final long NOTICE_MS = 3000L;

    /** Der offene Player (nur auf dem Hauptfaden): ihm gibt die Huelle den naechsten Plan. */
    private static WeakReference<PlayerActivity> open = new WeakReference<>(null);
    /** Die Huelle, die Plaene liefert und das Ende erfaehrt (nur auf dem Hauptfaden). */
    private static PlayerHost host;

    /** Der offene Player, der noch einen Plan annimmt; null, wenn keiner offen ist oder er gerade schliesst. */
    public static PlayerActivity current() {
        PlayerActivity a = open.get();
        return a == null || a.finishing || a.isFinishing() ? null : a;
    }

    /** Meldet die Huelle an (vor dem Start des Players, Hauptfaden). Sie haelt keine Ansicht fest: der Eintrag ist statisch. */
    public static void setHost(PlayerHost h) {
        host = h;
    }

    /** Fuehrt task aus, sobald alle bis jetzt angestossenen Meldungen an Jellyfin raus sind (eigener Faden), etwa um danach Seiten still zu aktualisieren. */
    public static void afterReports(Runnable task) {
        JellyfinReporter.afterPending(task);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    /** Quelle des Films: Token im Header, siehe setup. */
    private DefaultHttpDataSource.Factory http;
    /** Nur bei einem Strom, dessen Liste die Anfaenge der Stuecke ungefaehr nennt (Plan "loosePieces"), sonst null. */
    private FilmTimeHls filmTime;
    private PlayerView playerView;
    private FrameLayout root;
    /** Alles ueber dem schwarzen Grund (Bild, Steuerung, Einblendungen): haengt beim Herunterwischen am Finger. */
    private FrameLayout stage;
    /** Runde Ecken des Bildes beim Herunterwischen. */
    private PictureCorners corners;
    /** Herunterwischen (PullClose): der Finger zieht gerade; Rest einer gefangenen Feder; die Feder zurueck; Schliessen per Wisch. */
    private boolean pullActive;
    private float pullCarry;
    private android.animation.ValueAnimator settle;
    private boolean pullClosing;
    /** Eigene Steuerung (Zurueck, Titel, Tags, Spuren, Abspielen, Zeitleiste, Gesten). */
    private PlayerControls controls;
    private CountdownButton skipButton;
    private TextView notice;
    private ProgressBar spinner;
    private UpNextView upnext;
    /** Auswahl (Tonspur, Untertitel, Bildformat, Tempo). */
    private GlassMenu menu;
    private float speed = 1f;
    private Insets lastInsets = Insets.NONE;
    /** Fernseher (Android TV): Zurueck blendet erst die Steuerung aus. */
    private boolean tv;
    private JellyfinReporter reporter;
    /** Steuerkanal waehrend der Wiedergabe (Plan P19): ein anderes Geraet desselben Kontos kann hier anhalten und dort weiterspielen. */
    private RemoteChannel channel;
    /** „Laeuft gerade“ des Systems (Mediensitzung, auf Handy und Tablet mit Mitteilung), solange der Player offen ist. */
    private NowPlaying nowPlaying;
    private PlayerTexts texts = PlayerTexts.of("de");

    // ---- fuer die ganze Sitzung (auch ueber mehrere Folgen) ----
    private String auth = "";
    private String baseUrl = "";
    private String deviceId = "";
    private int accent = Color.WHITE;
    /** Bildformat: die Wahl im Player, anfangs das Standardbild der Einstellungen. */
    private String format = "auto";
    private float autoFillTolerance = 0.12f;
    private float videoAspect;

    // ---- je Eintrag ----
    private String itemId = "";
    private long durationHint;
    private int audioIndex = -1;
    private int subtitleIndex = -1;
    private boolean canTranscode;
    private List<SkipRules.Segment> segments = new ArrayList<>();
    private SkipRules.Prefs prefs = new SkipRules.Prefs();
    private SkipRules skip = new SkipRules();
    private JSONObject next;
    private JSONObject tracks;
    /** Direct Play: die Nummern der Spuren der Datei bei Jellyfin (FileTracks); null bei HLS und in der Capacitor-App. */
    private FileTracks fileMap;
    /** Direct Play: die Spuren des Plans sind noch genau zu waehlen, sobald Media3 die Spuren der Datei kennt (selectPlannedTracks). */
    private boolean plannedPending;
    /** Film aus mehreren Dateien (Apple-App 112.35): alle Teile ({ id, label, detail, current }) und der Teil, der am Ende von selbst folgt; sonst null. */
    private JSONArray parts;
    private String nextPart;
    /** Mehrere Fassungen (Apple-App 112.37): { current, list: [{ id, name, detail }] }; sonst null. */
    private JSONObject versions;
    /** Qualitaetsstufen dieser Wiedergabe (Apple-App 122.1): { current, choices: [{ mbps, label, detail }] }; null, wenn es nichts zu waehlen gibt. */
    private JSONObject quality;
    private long lastPos;
    private long lastDur;
    private boolean ended;
    private boolean finishing;
    private boolean reportedStart;
    /** Wartet auf den Plan der Huelle (naechste Folge, andere Spur, Transcode): Steuerung aus, Ladekreis an. */
    private boolean loading;
    private String errorText;
    private String errorKind;

    // ---- Ueberspringen und Countdown ----
    private double skipTimerStart = Double.NaN;
    private boolean countdownOn;
    private boolean countdownInCredits;
    /** Im Hintergrund angehalten (am Ende der Folge): zaehlt nach der Rueckkehr von vorn. */
    private boolean countdownHeld;
    private int countdownTotal;
    private long countdownStartedAt;
    private final Runnable countdownEnd = this::onCountdownEnd;
    private final Runnable noticeEnd = () -> notice.animate().alpha(0f).setDuration(240).withEndAction(() -> notice.setVisibility(View.GONE)).start();
    private final Runnable rulesTick = new Runnable() {
        @Override
        public void run() {
            tickRules();
            handler.postDelayed(this, RULES_MS);
        }
    };

    /** Seit wann der Player nicht mehr zu sehen ist (SystemClock.elapsedRealtime, Tiefschlaf eingeschlossen); -1: er ist zu sehen. */
    private long leftAt = -1L;
    /** Ende nach der Frist im Hintergrund, ueber den normalen Schliessweg (genau einmal: close() prueft finishing). */
    private final Runnable graceEnd = () -> {
        if (!finishing) {
            Log.i(TAG, "Lebenszyklus: Frist im Hintergrund abgelaufen, Wiedergabe endet");
            close();
        }
    };

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (player == null || finishing || loading) return;
            snapshot();
            if (reportedStart) reporter.progress(lastPos, !player.getPlayWhenReady());
            handler.postDelayed(this, PROGRESS_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            setup();
        } catch (Throwable e) {
            failStart(e);
        }
    }

    /** Scheitert schon der Aufbau (Ansicht, Player, Quelle), geht die Meldung an die Oberflaeche zurueck, statt dass die App ohne Wort zur Startseite springt. */
    private void failStart(Throwable e) {
        Log.e(TAG, "Player konnte nicht starten", e);
        finishing = true;
        handler.removeCallbacksAndMessages(null);
        if (channel != null) channel.close();
        if (nowPlaying != null) nowPlaying.release();
        try {
            if (player != null) {
                player.release();
                player = null;
            }
        } catch (Throwable ignored) {
            // schon freigegeben
        }
        String msg = e.getMessage();
        notifyFinished(0L, 0L, false, texts.startFailed(e.getClass().getSimpleName() + (msg == null || msg.isEmpty() ? "" : " (" + msg + ")")), "other");
        finish();
    }

    private static void notifyFinished(long positionMs, long durationMs, boolean ended, String error, String errorKind) {
        PlayerHost h = host;
        if (h != null) h.finished(positionMs, durationMs, ended, error, errorKind);
    }

    /** Bittet die Huelle um einen Plan; false, wenn keine da ist oder sie gerade keinen liefern kann. */
    private static boolean askHost(String kind, long positionMs, int audio, int subtitle) {
        PlayerHost h = host;
        return h != null && h.request(kind, positionMs, audio, subtitle);
    }

    private void setup() {
        Bundle b = getIntent().getExtras() == null ? new Bundle() : getIntent().getExtras();
        auth = b.getString("authorization", "");
        baseUrl = b.getString("baseUrl", "");
        deviceId = b.getString("deviceId", "");
        texts = PlayerTexts.of(b.getString("lang"));
        accent = parseColor(b.getString("accent"), Color.WHITE);
        format = validFormat(b.getString("videoFormat"));
        autoFillTolerance = b.getFloat("autoFillTolerance", 0.12f);
        tv = DeviceInfo.isTv(this);
        // Fernseher: nur die Sitzung (keine Mitteilung); das Symbol der Statusleiste gibt die Huelle mit
        nowPlaying = new NowPlaying(this, tv ? 0 : b.getInt("nowPlayingIcon", 0), texts, nowPlayingCommands);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        buildViews();
        hideSystemBars();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                onBack();
            }
        });

        // Quelle: Token im Header (nie in der Adresse), Weiterleitungen auch zwischen http und https
        Map<String, String> headers = new HashMap<>();
        if (!auth.isEmpty()) headers.put("Authorization", auth);
        http = new DefaultHttpDataSource.Factory()
            .setUserAgent("Jellycloud-Android")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setDefaultRequestProperties(headers);
        // Scheitert der erste Decoder (z. B. der Hardware-Decoder bei einer ungewoehnlichen Datei), versucht Media3 die naechsten, bevor es den Server bittet
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        player = new ExoPlayer.Builder(this, renderers).setMediaSourceFactory(new DefaultMediaSourceFactory(http)).build();
        playerView.setPlayer(player);
        player.addListener(listener);
        controls.bind(player);

        open = new WeakReference<>(this);
        if (b.getString("url", "").isEmpty()) awaitFirstPlan(b.getLong("startMs", 0L));
        else load(b);
        if (finishing) return; // keine Huelle fuer den ersten Plan: schon geschlossen, kein Takt und kein Steuerkanal mehr
        handler.post(rulesTick);

        // Steuerbar, solange der Player offen ist: Stop wie der eigene Knopf, Pause und Fortsetzen; alles andere kommt hier nicht an
        channel = new RemoteChannel(baseUrl, auth, deviceId, this::onRemoteCommand);
        channel.open();
    }

    /**
     * Einen Plan der Huelle abspielen: beim Start und danach fuer die naechste Folge, eine andere Spur (HLS) oder den Rueckfall auf Transcode. Was je
     * Eintrag gilt (Meldungen an Jellyfin, Abschnitte, naechste Folge, Tags, Spuren), wird hier neu gesetzt; Bildformat und Steuerkanal bleiben.
     */
    public void load(Bundle b) {
        if (finishing || player == null) return;
        String url = b.getString("url", "");
        String newItem = b.getString("itemId", "");
        boolean sameItem = newItem.equals(itemId);
        // Ueberspringen je Eintrag neu; dieselbe Folge neu geladen (Spur, Transcode) behaelt, was schon uebersprungen ist
        if (!sameItem) skip = new SkipRules();
        else skip.dropCountdown();
        itemId = newItem;
        String method = b.getString("method", "DirectPlay");
        audioIndex = b.getInt("audioIndex", -1);
        subtitleIndex = b.getInt("subtitleIndex", -1);
        durationHint = b.getLong("durationMs", 0L);
        long startMs = Math.max(0L, b.getLong("startMs", 0L));
        canTranscode = b.getBoolean("canTranscode", false);
        segments = SkipRules.segmentsFromJson(b.getString("segments"));
        prefs = SkipRules.Prefs.fromJson(b.getString("skip"));
        next = parseObject(b.getString("next"));
        tracks = parseObject(b.getString("tracks"));
        fileMap = tracks == null ? FileTracks.fromJson(b.getString("fileTracks")) : null;
        plannedPending = fileMap != null;
        parts = parseArray(b.getString("parts"));
        String np = b.getString("nextPart");
        nextPart = np == null || np.isEmpty() ? null : np;
        versions = parseObject(b.getString("versions"));
        quality = parseObject(b.getString("quality"));
        ended = false;
        reportedStart = false;
        errorText = null;
        errorKind = null;
        lastPos = startMs;
        lastDur = durationHint;
        reporter = new JellyfinReporter(baseUrl, auth, deviceId, itemId, b.getString("mediaSourceId"), b.getString("playSessionId"), method, b.getBoolean("hls", url.contains(".m3u8")));
        reporter.setStreams(audioIndex, subtitleIndex);

        String title = b.getString("title", "");
        String subtitle = b.getString("subtitle", "");
        controls.setTitle(title, subtitle);
        // „Laeuft gerade“: Titel wie bei Apple (Folge: "S2 · E5 · Name" unter der Serie); das Bild erbittet der Player einmal je Eintrag
        nowPlaying.setItem(itemId, b.getString("nowPlayingTitle", title), b.getString("nowPlayingArtist", subtitle), durationHint);
        if (!sameItem) requestArtwork(itemId);
        controls.tagRow.setTags(b.getString("tags"));
        controls.setDurationHint(durationHint);
        controls.setNextAvailable(next != null);
        JSONArray versionList = versions == null ? null : versions.optJSONArray("list");
        controls.setItemButtons(versionList != null && versionList.length() > 1, parts != null && parts.length() > 1);
        List<long[]> marks = new ArrayList<>();
        for (SkipRules.Segment s : segments) marks.add(new long[] { Math.round(s.start * 1000), Math.round(s.end * 1000) });
        controls.setSegments(marks);
        updateTrackButtons();
        applySubtitleStyle(b.getString("subtitleStyle"));

        MediaItem.Builder item = new MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).setArtist(subtitle).build());
        if (b.getBoolean("hls", false) || url.contains(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        item.setSubtitleConfigurations(subtitleConfigurations(b.getString("subtitles")));
        filmTime = b.getBoolean("loosePieces", false) ? new FilmTimeHls(http) : null;
        if (filmTime == null) player.setMediaItem(item.build(), startMs);
        else {
            filmTime.seek(startMs, startMs);
            player.setMediaSource(filmTime.source(item.build()), startMs);
        }

        // Spurwahl je Eintrag: alles neu setzen, was der vorige Eintrag gesetzt hat
        String audioLang = b.getString("audioLang", "");
        String subtitleLang = b.getString("subtitleLang", "");
        boolean subs = subtitleIndex >= 0;
        TrackSelectionParameters.Builder ts = player.getTrackSelectionParameters().buildUpon()
            // Wahl im Menue des vorigen Eintrags (Direct Play) gilt nicht weiter: dieser Eintrag beginnt mit den Spuren des Plans
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setPreferredAudioLanguage(audioLang.isEmpty() ? null : audioLang)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subs)
            .setPreferredTextLanguage(subs && !subtitleLang.isEmpty() ? subtitleLang : null)
            .setSelectUndeterminedTextLanguage(subs && !subtitleLang.isEmpty());
        player.setTrackSelectionParameters(ts.build());

        loading = false;
        spinner.setVisibility(View.GONE);
        hideSkip();
        player.setPlaybackSpeed(speed);
        player.prepare();
        // Derselbe Eintrag neu geladen (andere Spur, Qualitaet, Fassung): wer angehalten hatte, bleibt angehalten (wie unter Windows), sonst laeuft es
        // von selbst weiter. Kam der Plan, waehrend der Player im Hintergrund war (Home-Taste beim Laden), bleibt er angehalten wie nach onStop
        if (leftAt < 0 && !sameItem) player.play();
        controls.setActive(true);
        controls.show(); // kurz zu sehen, was laeuft; blendet beim Abspielen von selbst aus
        layoutPicture();
        updateNowPlaying();
    }

    /**
     * Knoepfe Tonspur und Untertitel: bei HLS aus der Liste des Servers (Media3 kennt dort nur die Spur im Strom, Wechsel = neuer Plan), sonst aus den
     * Spuren der Datei (Wechsel im Player).
     */
    private void updateTrackButtons() {
        if (tracks != null) {
            controls.setTrackButtons(listSize("audio") > 1, listSize("subtitles") > 0);
            return;
        }
        controls.setTrackButtons(fileTracks(C.TRACK_TYPE_AUDIO).size() > 1, !fileTracks(C.TRACK_TYPE_TEXT).isEmpty());
    }

    /** Start ohne Plan: Ladekreis und keine Steuerung, bis die Huelle mit load() antwortet (oder mit closeFromHost aufgibt). */
    private void awaitFirstPlan(long startMs) {
        loading = true;
        lastPos = Math.max(0L, startMs);
        controls.setActive(false);
        spinner.setVisibility(View.VISIBLE);
        if (!askHost("start", lastPos, -1, -1)) close();
    }

    /** Die Huelle hat keinen Plan (Fehler, keine naechste Folge): schliessen. */
    public void closeFromHost() {
        close();
    }

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            if (loading || finishing) return;
            if (state == Player.STATE_READY && !reportedStart) {
                reportedStart = true;
                snapshot();
                reporter.start(lastPos);
                handler.removeCallbacks(progressTick);
                handler.postDelayed(progressTick, PROGRESS_MS);
            }
            if (ended && state != Player.STATE_ENDED) {
                // nach dem Ende zurueckgesprungen: der Countdown am Ende gilt nicht mehr
                ended = false;
                if (countdownOn && !countdownInCredits) {
                    skip.dropCountdown();
                    hideCountdown();
                }
            }
            if (state == Player.STATE_ENDED && !ended) onEnded();
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            if (reportedStart && !finishing && !loading) {
                snapshot();
                reporter.progress(lastPos, !isPlaying);
            }
        }

        @Override
        public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
            // Wer im Abspann anhaelt, will nicht gleich in der naechsten Folge landen: der Countdown verschwindet und kommt erst am Ende wieder
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST && !ended && !loading && skip.paused()) hideCountdown();
        }

        @Override
        public void onEvents(Player p, Player.Events events) {
            // „Laeuft gerade“: einmal je Schub von Aenderungen (Abspielen, Pause, Puffern, Sprung, Tempo, Laenge)
            if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_TIMELINE_CHANGED)) updateNowPlaying();
        }

        @Override
        public void onTracksChanged(Tracks t) {
            if (loading || finishing) return;
            selectPlannedTracks();
            updateTrackButtons();
        }

        @Override
        public void onVideoSizeChanged(VideoSize size) {
            if (size.width <= 0 || size.height <= 0) return;
            videoAspect = size.width * size.pixelWidthHeightRatio / size.height;
            layoutPicture();
        }

        @Override
        public void onPlayerError(PlaybackException e) {
            if (loading || finishing) return;
            Log.e(TAG, "Wiedergabefehler " + e.getErrorCodeName(), e);
            snapshot();
            String kind = kindOf(e);
            if ("decoder".equals(kind) && canTranscode) {
                // Das Handy kann Format oder Codec nicht: einmal ab hier mit Transcode, der Player bleibt offen
                requestPlan("transcode", audioIndex, subtitleIndex);
                return;
            }
            errorKind = kind;
            errorText = describe(e);
            close();
        }
    };

    // ---------- Regeln: Ueberspringen und Countdown ----------

    private double durationSec() {
        long d = player.getDuration();
        return (d == C.TIME_UNSET || d <= 0 ? durationHint : d) / 1000.0;
    }

    private void tickRules() {
        if (player == null || finishing || loading || !reportedStart) return;
        double t = player.getCurrentPosition() / 1000.0;
        SkipRules.Result r = skip.tick(t, durationSec(), segments, prefs, next != null, !player.getPlayWhenReady(), ended);
        if (r.skip != null) {
            jump(Math.round(r.skip.end * 1000));
            showNotice(texts.skipped(r.skip.type));
        }
        if ("start".equals(r.countdown)) showCountdown(r.countdownSeconds, true);
        else if ("hide".equals(r.countdown)) hideCountdown();
        paintSkip(r);
        if (countdownOn) {
            long left = countdownTotal * 1000L - (SystemClock.uptimeMillis() - countdownStartedAt);
            upnext.setWhen(texts.upnextIn((int) Math.max(1, Math.ceil(left / 1000.0))));
        }
    }

    private void paintSkip(SkipRules.Result r) {
        if (r.button == null || countdownOn) {
            hideSkip();
            return;
        }
        if (r.timerDuration > 0) {
            if (r.timerStart != skipTimerStart) {
                skipTimerStart = r.timerStart;
                final double start = r.timerStart;
                final double length = r.timerDuration;
                skipButton.setProgress(() -> player == null ? -1f : (float) ((player.getCurrentPosition() / 1000.0 - start) / length));
            }
        } else if (!Double.isNaN(skipTimerStart)) {
            skipTimerStart = Double.NaN;
            skipButton.setProgress(null);
        }
        showSkip();
    }

    private void onSkipPressed() {
        if (player == null || loading || !reportedStart || !skipButton.isEnabled()) return;
        double to = skip.skipPressed(player.getCurrentPosition() / 1000.0, durationSec(), segments, prefs, next != null);
        if (to == -2) {
            skip.dropCountdown();
            playNext();
        } else if (to >= 0) {
            jump(Math.round(to * 1000));
            hideSkip();
        }
    }

    private void showSkip() {
        if (skipButton.getVisibility() == View.VISIBLE && skipButton.isEnabled()) return;
        skipButton.setEnabled(true);
        skipButton.animate().cancel();
        if (skipButton.getVisibility() != View.VISIBLE) {
            skipButton.setAlpha(0f);
            skipButton.setTranslationX(dp(24));
            skipButton.setVisibility(View.VISIBLE);
        }
        skipButton.animate().alpha(1f).translationX(0f).setDuration(420).start();
    }

    /** Ausblenden; schon waehrend des Ausblendens nimmt der Knopf nichts mehr an. */
    private void hideSkip() {
        skipTimerStart = Double.NaN;
        if (skipButton.getVisibility() != View.VISIBLE) return;
        skipButton.setEnabled(false);
        skipButton.setProgress(null);
        skipButton.animate().cancel();
        skipButton.animate().alpha(0f).setDuration(180).withEndAction(() -> {
            if (!skipButton.isEnabled()) skipButton.setVisibility(View.GONE);
        }).start();
    }

    private void showNotice(String s) {
        notice.setText(s);
        notice.animate().cancel();
        if (notice.getVisibility() != View.VISIBLE) {
            notice.setAlpha(0f);
            notice.setVisibility(View.VISIBLE);
        }
        notice.animate().alpha(1f).setDuration(180).start();
        handler.removeCallbacks(noticeEnd);
        handler.postDelayed(noticeEnd, NOTICE_MS);
    }

    private void hideNotice() {
        handler.removeCallbacks(noticeEnd);
        notice.animate().cancel();
        notice.setVisibility(View.GONE);
    }

    private void onEnded() {
        ended = true;
        snapshot();
        // Film aus mehreren Dateien: am Ende eines Teils geht es ohne Countdown im naechsten weiter (derselbe Film, Apple-App playNextPart)
        if (nextPart != null) {
            requestItem("nextPart", nextPart);
            return;
        }
        String a = skip.ended(next != null, prefs);
        if ("continue".equals(a)) countdownAtEnd();
        else if ("start".equals(a)) showCountdown(prefs.countdown, false);
        else close();
    }

    /** Bildschirm "Naechste Folge" mit Countdown; im Abspann (inCredits) laeuft das Bild links klein weiter. */
    private void showCountdown(int seconds, boolean inCredits) {
        if (next == null) return;
        countdownOn = true;
        countdownInCredits = inCredits;
        countdownTotal = seconds;
        countdownStartedAt = SystemClock.uptimeMillis();
        countdownHeld = false;
        handler.removeCallbacks(countdownEnd);
        handler.postDelayed(countdownEnd, seconds * 1000L);
        dismissDialog();
        hideSkip();
        controls.setActive(false);
        upnext.fill(next, accent, texts, inCredits, auth);
        upnext.play.setProgress(() -> (SystemClock.uptimeMillis() - countdownStartedAt) / (countdownTotal * 1000f));
        upnext.setWhen(texts.upnextIn(seconds));
        upnext.show();
        // Fernbedienung: der Fokus auf "Abspielen" (OK startet die naechste Folge), im Touch-Modus ohne Wirkung
        upnext.play.requestFocus();
        layoutPicture();
    }

    /** Der Countdown lief schon im Abspann, jetzt ist die Folge zu Ende: er zaehlt weiter, statt des kleinen Bildes steht das der naechsten Folge. */
    private void countdownAtEnd() {
        if (!countdownOn) return;
        countdownInCredits = false;
        upnext.setInCredits(false, texts);
        layoutPicture();
    }

    /** Nur die Anzeige; den Stand der Regeln setzt, wer das veranlasst. */
    private void hideCountdown() {
        handler.removeCallbacks(countdownEnd);
        countdownHeld = false;
        if (!countdownOn) return;
        countdownOn = false;
        upnext.dismiss();
        if (!loading && !finishing) controls.setActive(true);
        layoutPicture();
    }

    private void onCountdownEnd() {
        if (!countdownOn) return;
        skip.dropCountdown();
        playNext();
    }

    /** "Ausblenden" (im Abspann: das Bild wird wieder gross) bzw. "Schliessen" (am Ende: der Player schliesst), auch ueber die Zurueck-Taste. */
    private void onCountdownCancel() {
        String c = skip.cancel();
        if ("hide".equals(c)) hideCountdown();
        else if ("close".equals(c)) close();
    }

    private void playNext() {
        if (next == null || finishing || loading) return;
        requestPlan("next", audioIndex, subtitleIndex);
    }

    /**
     * Diese Wiedergabe endet hier (naechste Folge, andere Spur, Transcode): Stelle an Jellyfin, Strom des Servers beenden, dann um einen Plan bitten und
     * mit dem Ladekreis warten. Bei einer anderen Spur bleibt das letzte Bild stehen.
     */
    private void requestPlan(String kind, int audio, int subtitle) {
        if (!endHere(kind)) return;
        if (!askHost(kind, lastPos, audio, subtitle)) close(); // niemand wartet (sollte nicht vorkommen): nicht ewig laden
    }

    /** Wie requestPlan, fuer einen anderen Teil ("part", "nextPart") oder eine andere Fassung ("version", das letzte Bild bleibt stehen). */
    private void requestItem(String kind, String id) {
        if (!endHere(kind)) return;
        PlayerHost h = host;
        if (h == null || !h.requestItem(kind, id, lastPos)) close();
    }

    /**
     * Wie requestPlan, fuer eine andere Qualitaet (Obergrenze in Mbit/s, 0 = Automatisch): dieselbe Stelle und dieselben Spuren (bei Direct Play die
     * Wahl im Menue, noteStream), das letzte Bild bleibt stehen.
     */
    private void requestQuality(int mbps) {
        if (!endHere("quality")) return;
        PlayerHost h = host;
        if (h == null || !h.requestQuality(mbps, lastPos, audioIndex, subtitleIndex)) close();
    }

    /** Beendet diese Wiedergabe fuer einen neuen Plan; false, wenn gerade keiner angenommen wird (laedt schon, schliesst). */
    private boolean endHere(String kind) {
        if (finishing || loading || player == null) return false;
        snapshot();
        handler.removeCallbacks(progressTick);
        reporter.stop(lastPos, "transcode".equals(kind));
        loading = true;
        dismissDialog();
        skip.dropCountdown();
        hideCountdown();
        hideSkip();
        hideNotice();
        controls.setActive(false);
        boolean sameItem = "switch".equals(kind) || "transcode".equals(kind) || "version".equals(kind) || "quality".equals(kind);
        playerView.setKeepContentOnPlayerReset(sameItem);
        player.stop();
        if (!sameItem) player.clearMediaItems();
        spinner.setVisibility(View.VISIBLE);
        return true;
    }

    // ---------- Bild: Format und kleines Bild im Abspann ----------

    private static String validFormat(String f) {
        return "fit".equals(f) || "fill".equals(f) || "stretch".equals(f) ? f : "auto";
    }

    /** Was ein Format gerade zeigt (player-rules.js resolveFormat): "Automatisch" fuellt bei fast gleichem Seitenverhaeltnis, sonst passt es ein. */
    private String shownFormat(String f) {
        if (!"auto".equals(f)) return f;
        float screen = root.getHeight() > 0 ? root.getWidth() / (float) root.getHeight() : 0f;
        if (videoAspect <= 0 || screen <= 0) return "fit";
        float diff = Math.max(videoAspect, screen) / Math.min(videoAspect, screen) - 1f;
        return diff <= autoFillTolerance ? "fill" : "fit";
    }

    private static int resizeMode(String shown) {
        switch (shown) {
            case "fill":
                return AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
            case "stretch":
                return AspectRatioFrameLayout.RESIZE_MODE_FILL;
            default:
                return AspectRatioFrameLayout.RESIZE_MODE_FIT;
        }
    }

    /** Lage und Format des Bildes: im Abspann mit Countdown klein links (eingepasst), sonst bildschirmfuellend im gewaehlten Format. */
    private void layoutPicture() {
        if (root == null || playerView == null) return;
        int w = root.getWidth();
        int h = root.getHeight();
        if (w <= 0 || h <= 0) return;
        Rect mini = countdownOn && countdownInCredits ? UpNextView.miniPicture(w, h, videoAspect) : null;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) playerView.getLayoutParams();
        int lw = mini == null ? ViewGroup.LayoutParams.MATCH_PARENT : mini.width();
        int lh = mini == null ? ViewGroup.LayoutParams.MATCH_PARENT : mini.height();
        int lx = mini == null ? 0 : mini.left;
        int ly = mini == null ? 0 : mini.top;
        if (lp.width != lw || lp.height != lh || lp.leftMargin != lx || lp.topMargin != ly) {
            lp.width = lw;
            lp.height = lh;
            lp.leftMargin = lx;
            lp.topMargin = ly;
            lp.gravity = Gravity.TOP | Gravity.START;
            playerView.setLayoutParams(lp);
        }
        int mode = mini != null ? AspectRatioFrameLayout.RESIZE_MODE_FIT : resizeMode(shownFormat(format));
        if (playerView.getResizeMode() != mode) playerView.setResizeMode(mode);
        if (countdownOn) upnext.place(mini, UpNextView.miniPicture(w, h, 16f / 9f), w);
    }

    // ---------- Auswahl: Qualitaet und Bildformat, Spuren (HLS) ----------

    /**
     * Menue "Qualitaet & Bildformat" (Apple-App: PlayerPictureMenu; unter Windows buildQualityPopup in src/player/player.js): oben die Qualitaet, wenn
     * die Huelle Stufen mitgibt (der Server darf umwandeln), darunter das Bildformat.
     */
    private void choosePicture() {
        List<GlassMenu.Section> sections = new ArrayList<>();
        JSONArray choices = quality == null ? null : quality.optJSONArray("choices");
        if (choices != null && choices.length() > 0) {
            int current = quality.optInt("current", 0);
            String[] names = new String[choices.length()];
            String[] details = new String[choices.length()];
            int[] mbps = new int[choices.length()];
            int chosen = -1;
            for (int i = 0; i < choices.length(); i++) {
                JSONObject c = choices.optJSONObject(i);
                names[i] = c == null ? "" : c.optString("label", "");
                details[i] = c == null ? "" : c.optString("detail", "");
                mbps[i] = c == null ? -1 : c.optInt("mbps", -1);
                if (mbps[i] == current) chosen = i;
            }
            sections.add(section(texts.quality, names, details, chosen, which -> {
                if (mbps[which] >= 0 && mbps[which] != current) requestQuality(mbps[which]);
            }));
        }
        String[] keys = { "auto", "fit", "fill", "stretch" };
        String[] labels = new String[keys.length];
        int checked = 0;
        for (int i = 0; i < keys.length; i++) {
            labels[i] = i == 0 ? texts.autoShows(shownFormat("auto")) : texts.formatName(keys[i]);
            if (keys[i].equals(format)) checked = i;
        }
        sections.add(section(texts.format, labels, null, checked, which -> {
            format = keys[which];
            layoutPicture();
        }));
        showMenu(sections.toArray(new GlassMenu.Section[0]));
    }

    private static final float[] SPEEDS = { 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f };

    /** Tempo (wie die Standardsteuerung von Media3 bisher): bleibt fuer die Sitzung, auch ueber die naechste Folge. */
    private void chooseSpeed() {
        String[] labels = new String[SPEEDS.length];
        int checked = 2;
        boolean de = !"Speed".equals(texts.speed);
        for (int i = 0; i < SPEEDS.length; i++) {
            String n = SPEEDS[i] == Math.round(SPEEDS[i]) ? String.valueOf(Math.round(SPEEDS[i])) : String.valueOf(SPEEDS[i]);
            labels[i] = SPEEDS[i] == 1f ? texts.normal : (de ? n.replace('.', ',') : n) + "×";
            if (Math.abs(SPEEDS[i] - speed) < 0.01f) checked = i;
        }
        showChoice(texts.speed, labels, null, checked, which -> {
            speed = SPEEDS[which];
            if (player != null) player.setPlaybackSpeed(speed);
        });
    }

    /** Ton- bzw. Untertitelspur der Datei (Direct Play), wie Media3 sie kennt: Gruppe und Spur darin, dazu ihre Nummer bei Jellyfin (FileTracks). */
    private static final class FileTrack {
        final Tracks.Group group;
        final int index;
        int streamIndex;

        FileTrack(Tracks.Group group, int index, int streamIndex) {
            this.group = group;
            this.index = index;
            this.streamIndex = streamIndex;
        }

        Format format() {
            return group.getTrackFormat(index);
        }

        boolean selected() {
            return group.isTrackSelected(index);
        }
    }

    /**
     * Die Spuren dieser Art, die das Geraet abspielt, in der Reihenfolge der Datei. Ihre Nummer bei Jellyfin: ein Untertitel aus einer Datei neben dem
     * Video traegt sie in seiner Kennung, eine Spur der Datei hat sie nach ihrer Stelle (gezaehlt mit denen, die das Geraet nicht abspielt).
     */
    private List<FileTrack> fileTracks(int type) {
        List<FileTrack> out = new ArrayList<>();
        if (player == null) return out;
        List<FileTrack> inFile = new ArrayList<>();
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != type) continue;
            for (int i = 0; i < g.length; i++) {
                FileTrack t = new FileTrack(g, i, FileTracks.externalIndex(g.getTrackFormat(i).id));
                if (t.streamIndex == FileTracks.UNKNOWN) inFile.add(t);
                if (g.isTrackSupported(i)) out.add(t);
            }
        }
        if (fileMap != null) {
            for (int n = 0; n < inFile.size(); n++) inFile.get(n).streamIndex = fileMap.streamIndex(type == C.TRACK_TYPE_AUDIO, n, inFile.size());
        }
        return out;
    }

    /**
     * Direct Play: die Spuren des Plans genau waehlen, sobald Media3 die Spuren der Datei kennt. Bis dahin (und ohne sichere Zuordnung) gilt die Wahl
     * nach der Sprache aus load(): sie trifft bei zwei Spuren einer Sprache (Untertitel "erzwungen" und voll, zwei Tonformate) nicht sicher die des
     * Plans. Nach einem neuen Plan fuer denselben Eintrag (andere Qualitaet) laeuft so genau die Spur weiter, die im Menue gewaehlt war.
     */
    private void selectPlannedTracks() {
        if (!plannedPending || player == null || player.getCurrentTracks().isEmpty()) return;
        plannedPending = false;
        FileTrack audio = plannedTrack(C.TRACK_TYPE_AUDIO, audioIndex);
        FileTrack text = plannedTrack(C.TRACK_TYPE_TEXT, subtitleIndex);
        if (audio == null && text == null) return;
        TrackSelectionParameters.Builder p = player.getTrackSelectionParameters().buildUpon();
        if (audio != null) p.setOverrideForType(new TrackSelectionOverride(audio.group.getMediaTrackGroup(), audio.index));
        if (text != null) p.setOverrideForType(new TrackSelectionOverride(text.group.getMediaTrackGroup(), text.index));
        player.setTrackSelectionParameters(p.build());
    }

    /** Die Spur der Datei mit dieser Nummer bei Jellyfin, wenn sie nicht schon laeuft; sonst null. */
    private FileTrack plannedTrack(int type, int streamIndex) {
        if (streamIndex < 0) return null;
        for (FileTrack t : fileTracks(type)) if (t.streamIndex == streamIndex) return t.selected() ? null : t;
        return null;
    }

    /**
     * Wahl im Menue der Datei (Direct Play): ihre Nummer bei Jellyfin gilt ab jetzt, fuer die Meldungen an den Server und fuer einen neuen Plan
     * desselben Eintrags (andere Qualitaet, Rueckfall auf Transcode). -1 = Untertitel aus. Ohne sichere Zuordnung bleibt die Spur des Plans stehen.
     */
    private void noteStream(int type, int streamIndex) {
        if (fileMap == null || streamIndex == FileTracks.UNKNOWN) return;
        if (type == C.TRACK_TYPE_AUDIO) audioIndex = streamIndex;
        else subtitleIndex = streamIndex;
        reporter.setStreams(audioIndex, subtitleIndex);
    }

    /** Name einer Spur: ihr Titel, sonst die Sprache in der Sprache der App, sonst "Spur n". */
    private String trackLabel(Format f, int n) {
        if (f.label != null && !f.label.trim().isEmpty()) return f.label.trim();
        if (f.language != null && !f.language.isEmpty() && !"und".equals(f.language)) {
            String name = java.util.Locale.forLanguageTag(f.language).getDisplayLanguage(java.util.Locale.forLanguageTag("Speed".equals(texts.speed) ? "en" : "de"));
            if (!name.isEmpty()) return name.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + name.substring(1);
        }
        return texts.track(n);
    }

    /** Kurzangabe unter dem Namen: Format und Kanaele ("Dolby Digital Plus · 5.1"), bei Untertiteln das Format. */
    private static String trackDetail(Format f) {
        String mime = f.sampleMimeType == null ? "" : f.sampleMimeType;
        String codec;
        switch (mime) {
            case MimeTypes.AUDIO_AC3: codec = "Dolby Digital"; break;
            case MimeTypes.AUDIO_E_AC3:
            case MimeTypes.AUDIO_E_AC3_JOC: codec = "Dolby Digital Plus"; break;
            case MimeTypes.AUDIO_TRUEHD: codec = "Dolby TrueHD"; break;
            case MimeTypes.AUDIO_DTS:
            case MimeTypes.AUDIO_DTS_HD: codec = "DTS"; break;
            case MimeTypes.AUDIO_AAC: codec = "AAC"; break;
            case MimeTypes.AUDIO_MPEG: codec = "MP3"; break;
            case MimeTypes.AUDIO_OPUS: codec = "Opus"; break;
            case MimeTypes.AUDIO_FLAC: codec = "FLAC"; break;
            case MimeTypes.AUDIO_VORBIS: codec = "Vorbis"; break;
            case MimeTypes.APPLICATION_SUBRIP: codec = "SRT"; break;
            case MimeTypes.TEXT_SSA: codec = "ASS"; break;
            case MimeTypes.TEXT_VTT: codec = "WebVTT"; break;
            case MimeTypes.APPLICATION_PGS: codec = "PGS"; break;
            case MimeTypes.APPLICATION_VOBSUB: codec = "VobSub"; break;
            default: codec = ""; break;
        }
        String ch = f.channelCount <= 0 ? "" : f.channelCount == 1 ? "Mono" : f.channelCount == 2 ? "Stereo" : f.channelCount == 6 ? "5.1" : f.channelCount == 8 ? "7.1" : f.channelCount + " ch";
        return codec.isEmpty() ? ch : ch.isEmpty() ? codec : codec + " · " + ch;
    }

    private void chooseFileAudio() {
        List<FileTrack> list = fileTracks(C.TRACK_TYPE_AUDIO);
        if (list.isEmpty()) return;
        String[] labels = new String[list.size()];
        String[] details = new String[list.size()];
        int checked = -1;
        for (int i = 0; i < list.size(); i++) {
            labels[i] = trackLabel(list.get(i).format(), i + 1);
            details[i] = trackDetail(list.get(i).format());
            if (list.get(i).selected()) checked = i;
        }
        showChoice(texts.audio, labels, details, checked, which -> {
            if (player == null) return;
            FileTrack t = list.get(which);
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setOverrideForType(new TrackSelectionOverride(t.group.getMediaTrackGroup(), t.index))
                .build());
            noteStream(C.TRACK_TYPE_AUDIO, t.streamIndex);
        });
    }

    private void chooseFileSubtitles() {
        List<FileTrack> list = fileTracks(C.TRACK_TYPE_TEXT);
        String[] labels = new String[list.size() + 1];
        String[] details = new String[list.size() + 1];
        labels[0] = texts.off;
        details[0] = "";
        boolean on = player != null && !player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
        int checked = 0;
        for (int i = 0; i < list.size(); i++) {
            labels[i + 1] = trackLabel(list.get(i).format(), i + 1);
            details[i + 1] = trackDetail(list.get(i).format());
            if (on && list.get(i).selected()) checked = i + 1;
        }
        showChoice(texts.subtitles, labels, details, checked, which -> {
            if (player == null) return;
            TrackSelectionParameters.Builder p = player.getTrackSelectionParameters().buildUpon();
            FileTrack t = which == 0 ? null : list.get(which - 1);
            if (t == null) p.clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
            else p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(new TrackSelectionOverride(t.group.getMediaTrackGroup(), t.index));
            player.setTrackSelectionParameters(p.build());
            noteStream(C.TRACK_TYPE_TEXT, t == null ? -1 : t.streamIndex);
        });
    }

    private int listSize(String key) {
        JSONArray a = tracks == null ? null : tracks.optJSONArray(key);
        return a == null ? 0 : a.length();
    }

    private void chooseAudio() {
        if (tracks == null) {
            chooseFileAudio();
            return;
        }
        JSONArray a = tracks.optJSONArray("audio");
        if (a == null || a.length() == 0) return;
        String[] labels = new String[a.length()];
        int[] index = new int[a.length()];
        int checked = -1;
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            labels[i] = s == null ? "" : s.optString("label", "");
            index[i] = s == null ? -1 : s.optInt("index", -1);
            if (index[i] == audioIndex) checked = i;
        }
        showChoice(texts.audio, labels, null, checked, which -> {
            if (index[which] != audioIndex) requestPlan("switch", index[which], subtitleIndex);
        });
    }

    private void chooseSubtitles() {
        if (tracks == null) {
            chooseFileSubtitles();
            return;
        }
        JSONArray a = tracks.optJSONArray("subtitles");
        if (a == null) return;
        String[] labels = new String[a.length() + 1];
        int[] index = new int[a.length() + 1];
        labels[0] = texts.off;
        index[0] = -1;
        int checked = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            labels[i + 1] = s == null ? "" : s.optString("label", "");
            index[i + 1] = s == null ? -1 : s.optInt("index", -1);
            if (index[i + 1] == subtitleIndex && subtitleIndex >= 0) checked = i + 1;
        }
        showChoice(texts.subtitles, labels, null, checked, which -> {
            if (index[which] != subtitleIndex) requestPlan("switch", audioIndex, index[which]);
        });
    }

    /** Liste "Teile" (Apple-App 112.35): der laufende ist abgehakt ("Laeuft"); ein anderer beginnt am Anfang, die Teile danach folgen von selbst. */
    private void chooseParts() {
        if (parts == null || parts.length() < 2) return;
        String[] labels = new String[parts.length()];
        String[] details = new String[parts.length()];
        String[] ids = new String[parts.length()];
        int checked = -1;
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            labels[i] = p == null ? "" : p.optString("label", "");
            details[i] = p == null ? "" : p.optString("detail", "");
            ids[i] = p == null ? "" : p.optString("id", "");
            if (p != null && p.optBoolean("current")) checked = i;
        }
        final int current = checked;
        showChoice(texts.parts, labels, details, checked, which -> {
            if (which != current && !ids[which].isEmpty()) requestItem("part", ids[which]);
        });
    }

    /** Wahl der Fassung (Apple-App 112.37): an derselben Stelle weiter, Ton und Untertitel waehlt der Plan fuer die neue Datei. */
    private void chooseVersion() {
        JSONArray list = versions == null ? null : versions.optJSONArray("list");
        if (list == null || list.length() < 2) return;
        String current = versions.optString("current", "");
        String[] labels = new String[list.length()];
        String[] details = new String[list.length()];
        String[] ids = new String[list.length()];
        int checked = -1;
        for (int i = 0; i < list.length(); i++) {
            JSONObject v = list.optJSONObject(i);
            labels[i] = v == null ? "" : v.optString("name", "");
            details[i] = v == null ? "" : v.optString("detail", "");
            ids[i] = v == null ? "" : v.optString("id", "");
            if (ids[i].equals(current)) checked = i;
        }
        showChoice(texts.version, labels, details, checked, which -> {
            if (!ids[which].isEmpty() && !ids[which].equals(current)) requestItem("version", ids[which]);
        });
    }

    /** Glas-Menue mit einem Abschnitt. */
    private void showChoice(String title, String[] labels, String[] details, int checked, IntConsumer onPick) {
        showMenu(section(title, labels, details, checked, onPick));
    }

    /** Ein Abschnitt des Glas-Menues; eine Wahl zaehlt nur, solange der Player weder schliesst noch laedt. */
    private GlassMenu.Section section(String title, String[] labels, String[] details, int checked, IntConsumer onPick) {
        return new GlassMenu.Section(title, labels, details, checked, which -> {
            if (!finishing && !loading) onPick.accept(which);
        });
    }

    /** Glas-Menue oben rechts unter der Kapsel; die Steuerung bleibt stehen, solange es offen ist. */
    private void showMenu(GlassMenu.Section... sections) {
        if (finishing || loading || root.getHeight() <= 0) return;
        menu.dismissNow();
        Insets i = lastInsets;
        int top = Math.max(controls.topHeight(), dp(12) + i.top) - dp(4);
        int end = Math.max(dp(12) + i.right, controls.clusterEndInset());
        int max = root.getHeight() - top - dp(16) - i.bottom;
        controls.hold(true);
        menu.show(root, sections, accent, top, end, max, () -> controls.hold(false));
    }

    private void dismissDialog() {
        if (menu != null) menu.dismissNow();
    }

    // ---------- Untertitelstil ----------

    /** Stil aus den Einstellungen (Sprache & Untertitel): Groesse, Lage, Farbe, Kontur oder Hintergrundkasten, fett; "eigener Stil auch fuer ASS" ersetzt den Stil der Datei. */
    private void applySubtitleStyle(String json) {
        SubtitleView sv = playerView.getSubtitleView();
        JSONObject s = parseObject(json);
        if (sv == null || s == null) return;
        int fg = parseColor(s.optString("color"), Color.WHITE);
        int bgAlpha = Math.round(255 * (float) Math.max(0, Math.min(80, s.optDouble("background", 0))) / 100f);
        int bg = bgAlpha > 0 ? Color.argb(bgAlpha, 0, 0, 0) : Color.TRANSPARENT;
        int edge = s.optDouble("outline", 0) > 0 ? CaptionStyleCompat.EDGE_TYPE_OUTLINE : CaptionStyleCompat.EDGE_TYPE_NONE;
        sv.setStyle(new CaptionStyleCompat(fg, bg, Color.TRANSPARENT, edge, Color.BLACK, s.optBoolean("bold") ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT));
        float scale = (float) Math.max(0.5, Math.min(2.5, s.optDouble("scale", 1)));
        sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale);
        // Lage 100 = ganz unten (Abstand wie Media3), 50 = Mitte des Bildes
        double pos = Math.max(50, Math.min(100, s.optDouble("position", 100)));
        float base = SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION;
        sv.setBottomPaddingFraction((float) (base + (100 - pos) / 50.0 * (0.5 - base)));
        boolean own = s.optBoolean("assStyle");
        sv.setApplyEmbeddedStyles(!own);
        sv.setApplyEmbeddedFontSizes(!own);
    }

    // ---------- Steuerkanal ----------

    /** Springen (Knoepfe ±10 s, Doppeltippen, Zeitleiste des Systems): innerhalb der Laenge, nicht beim Laden. */
    private void seekTo(long positionMs) {
        if (player == null || loading || finishing) return;
        long dur = player.getDuration();
        long to = Math.max(0L, positionMs);
        if (dur != C.TIME_UNSET && dur > 0) to = Math.min(to, dur);
        jump(to);
    }

    /** Jeder Sprung des Players geht hier durch: die Quelle muss die Stelle kennen, bevor sie ihr Stueck laedt. */
    private void jump(long positionMs) {
        if (filmTime != null) filmTime.seek(positionMs, player.getCurrentPosition());
        player.seekTo(positionMs);
    }

    private void seekBy(long deltaMs) {
        if (player != null) seekTo(player.getCurrentPosition() + deltaMs);
    }

    /** Abspielen/Pause; am Ende beginnt Abspielen von vorn. */
    private void togglePlay() {
        if (player == null || loading || finishing) return;
        if (player.getPlaybackState() == Player.STATE_ENDED) {
            jump(0L);
            player.play();
        } else if (player.getPlayWhenReady()) player.pause();
        else player.play();
    }

    /** Befehle aus „Laeuft gerade“ des Systems (Schnelleinstellungen, Sperrbildschirm, Kopfhoerer) wie die eigenen Knoepfe. */
    private final NowPlaying.Commands nowPlayingCommands = new NowPlaying.Commands() {
        @Override
        public void play() {
            if (player != null && !player.getPlayWhenReady()) togglePlay();
        }

        @Override
        public void pause() {
            if (player != null && player.getPlayWhenReady()) player.pause();
        }

        @Override
        public void seekTo(long positionMs) {
            PlayerActivity.this.seekTo(positionMs);
        }

        @Override
        public void seekBy(long deltaMs) {
            PlayerActivity.this.seekBy(deltaMs);
        }
    };

    /** Stand der Wiedergabe an „Laeuft gerade“ (bei jeder Aenderung; die Stelle rechnet das System selbst weiter). */
    private void updateNowPlaying() {
        if (nowPlaying == null || player == null || finishing) return;
        long d = player.getDuration();
        nowPlaying.setPlayback(player.getPlayWhenReady(), player.isPlaying(), player.getCurrentPosition(), d == C.TIME_UNSET ? 0L : d,
            player.getPlaybackParameters().speed);
    }

    /** Bild fuer „Laeuft gerade“ bei der Huelle erbitten; es gilt nur, wenn dann noch derselbe Eintrag spielt. */
    private void requestArtwork(String id) {
        PlayerHost h = host;
        if (h == null || nowPlaying == null) return;
        h.artwork(id, bitmap -> {
            if (!finishing && nowPlaying != null) nowPlaying.setArtwork(id, bitmap);
        });
    }

    private void onRemoteCommand(String command) {
        if (finishing || player == null) return;
        switch (command) {
            case "Stop":
                close();
                break;
            case "Pause":
                if (player.getPlayWhenReady()) player.pause();
                break;
            case "Unpause":
                if (!player.getPlayWhenReady() && !loading) player.play();
                break;
            case "PlayPause":
                if (player.getPlayWhenReady()) player.pause();
                else if (!loading) player.play();
                break;
            default:
                break;
        }
    }

    // ---------- Ansicht ----------

    /** Bild, eigene Steuerung (PlayerControls), Knopf "Intro ueberspringen", Meldung, Bildschirm "Naechste Folge", Ladekreis, Auswahlmenue. */
    private void buildViews() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        // Alles ueber dem schwarzen Grund liegt auf einer Buehne: beim Herunterwischen (PullClose) haengt sie als Ganzes am Finger, der Grund bleibt stehen
        stage = new FrameLayout(this);
        root.addView(stage, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        playerView = new PlayerView(this);
        playerView.setUseController(false); // Steuerung: PlayerControls
        playerView.setShutterBackgroundColor(Color.BLACK);
        stage.addView(playerView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.START));
        corners = new PictureCorners(this);
        corners.setVideo(playerView.getVideoSurfaceView());
        stage.addView(corners, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        controls = new PlayerControls(this, texts, new PlayerControls.Host() {
            @Override
            public void onBack() {
                close();
            }

            @Override
            public void onAudio() {
                chooseAudio();
            }

            @Override
            public void onSubtitles() {
                chooseSubtitles();
            }

            @Override
            public void onPicture() {
                choosePicture();
            }

            @Override
            public void onSpeed() {
                chooseSpeed();
            }

            @Override
            public void onParts() {
                chooseParts();
            }

            @Override
            public void onVersion() {
                chooseVersion();
            }

            @Override
            public void onNext() {
                skip.dropCountdown();
                playNext();
            }

            @Override
            public void onSeekTo(long positionMs) {
                if (player != null && !loading && !finishing) jump(Math.max(0L, positionMs));
            }

            @Override
            public void onSeekBy(long deltaMs) {
                seekBy(deltaMs);
            }

            @Override
            public void onTogglePlay() {
                togglePlay();
            }

            @Override
            public void onChromeChanged(boolean shown) {
                // "Intro ueberspringen" rueckt ueber die Zeitleiste, die Meldung unter die Leiste oben, die Untertitel ueber die Steuerung
                int lift = shown ? controls.bottomHeight() : 0;
                skipButton.animate().translationY(shown ? -Math.max(dp(76), lift - dp(12)) : 0f).setDuration(220).start();
                notice.animate().translationY(shown ? controls.topHeight() : 0f).setDuration(220).start();
                SubtitleView sv = playerView.getSubtitleView();
                if (sv != null) sv.animate().translationY(shown ? -lift * 0.6f : 0f).setDuration(220).start();
            }

            @Override
            public boolean canPull() {
                // Nur mit Touch (kein Fernseher), nicht beim Laden, ueber "Naechste Folge", mit offenem Menue oder beim Schliessen
                return !tv && !finishing && !loading && !countdownOn && !menu.isOpen();
            }

            @Override
            public void onPull(float pullPx) {
                if (!pullActive) {
                    // Faengt der Finger den Player beim Zurueckfedern, geht es von dort weiter (kein Sprung)
                    pullActive = true;
                    pullCarry = settle != null ? pullPx() : 0f;
                    if (settle != null) settle.cancel();
                }
                pullTo(pullCarry + pullPx);
            }

            @Override
            public void onPullEnd(boolean closes, float velocityPx) {
                pullActive = false;
                if (closes && !finishing) closeFromPull();
                else settlePull(velocityPx);
            }
        });
        controls.setAccent(accent);
        stage.addView(controls, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        menu = new GlassMenu(this);

        skipButton = new CountdownButton(this, false);
        skipButton.setText(texts.skipIntro);
        skipButton.setVisibility(View.GONE);
        skipButton.setOnClickListener(v -> onSkipPressed());
        stage.addView(skipButton, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END));

        notice = new TextView(this);
        notice.setTextColor(Color.WHITE);
        notice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        notice.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        notice.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable nb = new GradientDrawable();
        nb.setCornerRadius(dp(999));
        nb.setColor(0xD9141418);
        nb.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
        notice.setBackground(nb);
        notice.setVisibility(View.GONE);
        stage.addView(notice, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        upnext = new UpNextView(this);
        upnext.play.setOnClickListener(v -> {
            if (!countdownOn || loading) return;
            skip.dropCountdown();
            playNext();
        });
        upnext.hide.setOnClickListener(v -> {
            if (countdownOn && !loading) onCountdownCancel();
        });
        stage.addView(upnext, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        spinner.setVisibility(View.GONE);
        stage.addView(spinner, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));

        // Kerbe und Systemleisten: Steuerung und Knoepfe ruecken darunter weg
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets i = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            lastInsets = i;
            controls.applyInsets(i);
            FrameLayout.LayoutParams sp = (FrameLayout.LayoutParams) skipButton.getLayoutParams();
            sp.setMargins(0, 0, dp(28) + i.right, dp(28) + i.bottom);
            skipButton.setLayoutParams(sp);
            FrameLayout.LayoutParams np = (FrameLayout.LayoutParams) notice.getLayoutParams();
            np.topMargin = dp(24) + i.top;
            notice.setLayoutParams(np);
            return insets;
        });
        // Neue Groesse (Drehen, geteilter Bildschirm): Format und kleines Bild neu, erst nach dem Layout (keine Layout-Anfrage mitten im Layout)
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) handler.post(this::layoutPicture);
        });
        setContentView(root);
    }

    // ---------- Herunterwischen (PullClose) ----------

    /** So weit (px) haengt der Player unter seiner Ruhelage. */
    private float pullPx() {
        return stage == null ? 0f : stage.getTranslationY();
    }

    /** Lage beim Ziehen: eins zu eins mit dem Finger, etwas kleiner (um die Mitte), runde Ecken, die Steuerung blendet aus. */
    private void pullTo(float px) {
        float p = Math.max(0f, px);
        float density = getResources().getDisplayMetrics().density;
        float s = PullClose.scale(p / density);
        stage.setTranslationY(p);
        stage.setScaleX(s);
        stage.setScaleY(s);
        controls.setAlpha(PullClose.controlsOpacity(p / density));
        corners.setRadius(PullClose.cornerRadius(p / density) * density);
    }

    /** Zurueck in die Ruhelage, mit dem Tempo des Fingers als Anfangstempo (keine Naht zwischen Ziehen und Federn). */
    private void settlePull(float velocityPx) {
        float from = pullPx();
        if (settle != null) settle.cancel();
        if (from <= 0f) {
            pullTo(0f);
            return;
        }
        float start = PullClose.springVelocity(from, velocityPx);
        // Feste Zeitachse von 0,6 s (danach steht die Feder); die Animationsdauer des Systems (Bewegung reduzieren) verkuerzt sie mit
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(600);
        a.setInterpolator(new android.view.animation.LinearInterpolator());
        a.addUpdateListener(v -> pullTo(from * PullClose.settleRemaining(v.getAnimatedFraction() * 0.6f, start)));
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (settle == animation) settle = null;
                if (!cancelled) pullTo(0f);
            }
        });
        settle = a;
        a.start();
    }

    /** Herunterwischen schliesst: der Player bleibt, wo der Finger ihn losgelassen hat, das Fenster gleitet von dort nach unten hinaus. */
    private void closeFromPull() {
        if (finishing) return;
        if (settle != null) settle.cancel();
        pullClosing = true;
        close();
    }

    /** Tasten: Zurueck schliesst zuerst ein offenes Menue (onBack), Medientasten und Pfeile gehen an die Steuerung. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (controls != null && !finishing && !loading && !countdownOn && !menu.isOpen() && controls.handleKey(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsetsCompat.Type.systemBars());
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !finishing) hideSystemBars(); // nach einem Auswahlfenster bleibt der Player randlos
    }

    private void onBack() {
        if (menu != null && menu.isOpen()) {
            menu.dismiss();
            return;
        }
        // Fernseher (wie Apple TV): Zurueck blendet zuerst die Steuerung aus, erst das naechste schliesst den Player
        if (tv && controls != null && controls.isChromeShown() && !countdownOn && !loading) {
            controls.hide();
            return;
        }
        if (countdownOn && !loading) {
            onCountdownCancel();
            return;
        }
        close();
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static int parseColor(String hex, int fallback) {
        try {
            return hex != null && hex.matches("#[0-9a-fA-F]{6}") ? Color.parseColor(hex) : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private static JSONObject parseObject(String json) {
        if (json == null || json.isEmpty() || "null".equals(json)) return null;
        try {
            return new JSONObject(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONArray parseArray(String json) {
        if (json == null || json.isEmpty() || "null".equals(json)) return null;
        try {
            return new JSONArray(json);
        } catch (Exception e) {
            return null;
        }
    }

    private List<MediaItem.SubtitleConfiguration> subtitleConfigurations(String json) {
        List<MediaItem.SubtitleConfiguration> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject s = a.getJSONObject(i);
                String u = s.optString("url", "");
                if (u.isEmpty()) continue;
                String lang = s.optString("lang", "");
                out.add(
                    new MediaItem.SubtitleConfiguration.Builder(Uri.parse(u))
                        .setId(FileTracks.externalId(s.optInt("index", -1)))
                        .setMimeType(s.optString("mime", MimeTypes.APPLICATION_SUBRIP))
                        .setLanguage(lang.isEmpty() ? null : lang)
                        .setLabel(s.optString("title", "Extern"))
                        .setSelectionFlags(s.optBoolean("selected", false) ? C.SELECTION_FLAG_DEFAULT : 0)
                        .build()
                );
            }
        } catch (Exception ignored) {
            // kaputte Liste: ohne externe Untertitel weiter
        }
        return out;
    }

    private static String kindOf(PlaybackException e) {
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
            case PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED:
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED:
                return "decoder";
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS:
                return "source";
            default:
                return "other";
        }
    }

    /** Meldung zum Fehler in der Sprache der App. */
    private String describe(PlaybackException e) {
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
                return texts.serverUnreachable;
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS:
                return texts.serverRefused;
            default:
                return texts.playbackFailed(e.getErrorCodeName());
        }
    }

    private void snapshot() {
        if (player == null || loading) return;
        lastPos = Math.max(0L, player.getCurrentPosition());
        long d = player.getDuration();
        lastDur = d == C.TIME_UNSET || d <= 0 ? durationHint : d;
    }

    /** Beendet die Wiedergabe: letzte Stelle an Jellyfin melden (beim Laden ist sie schon gemeldet), Player freigeben, Ergebnis an die Huelle. */
    private void close() {
        if (finishing) return;
        snapshot();
        finishing = true;
        handler.removeCallbacksAndMessages(null);
        if (settle != null) settle.cancel();
        dismissDialog();
        if (!loading && reporter != null && (reportedStart || errorText == null)) reporter.stop(lastPos, errorText != null);
        if (channel != null) channel.close(); // nicht mehr steuerbar: Kanal zu, Steuerung abgemeldet
        if (nowPlaying != null) nowPlaying.release(); // „Laeuft gerade“ und Mitteilung weg
        if (player != null) {
            // Per Wisch geschlossen: das letzte Bild bleibt stehen, waehrend das Fenster hinausgleitet (keine schwarze Blende davor)
            if (pullClosing) playerView.setShutterBackgroundColor(Color.TRANSPARENT);
            playerView.setPlayer(null);
            player.release();
            player = null;
        }
        upnext.release();
        controls.release();
        notifyFinished(lastPos, lastDur, ended, errorText, errorKind);
        if (pullClosing) finishSlidingOut();
        else finish();
    }

    @SuppressWarnings("deprecation")
    private void finishSlidingOut() {
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, R.anim.jc_player_pull_out);
        finish();
        if (android.os.Build.VERSION.SDK_INT < 34) overridePendingTransition(0, R.anim.jc_player_pull_out);
    }

    /**
     * Lebenszyklus (Plan P20, Notizen/stream-beendigung.md der Apple-App): im Hintergrund (Home-Taste, Sperren, anderes Programm) nicht weiterlaufen. Die
     * Stelle geht sofort an den Server, nach 20 s endet die Sitzung ueber den normalen Schliessweg (Stelle, Ende, eigene Umsetzung). Benachrichtigungsleiste
     * und kurze Unterbrechungen sind kein onStop. Ein Countdown am Ende der Folge wartet (er startet nicht im Hintergrund die naechste Folge).
     */
    @Override
    protected void onStop() {
        super.onStop();
        if (player == null || finishing) return;
        // „Laeuft gerade“ bietet ab jetzt kein Abspielen an (ein Tippen darauf holt die App zurueck)
        if (nowPlaying != null) nowPlaying.setVisible(false);
        player.pause();
        snapshot();
        if (reportedStart && !loading) reporter.progress(lastPos, true);
        if (countdownOn) {
            handler.removeCallbacks(countdownEnd);
            countdownHeld = true;
        }
        leftAt = SystemClock.elapsedRealtime();
        handler.removeCallbacks(graceEnd);
        handler.postDelayed(graceEnd, BACKGROUND_GRACE_MS);
    }

    /**
     * Zurueck in der Frist: sie verfaellt, der Player steht angehalten (ein Countdown zaehlt von vorn). War die App laenger als 30 s weg, ohne dass die
     * Frist ablaufen konnte (Tiefschlaf, das System hatte sie angehalten), endet die Sitzung jetzt.
     */
    @Override
    protected void onStart() {
        super.onStart();
        if (nowPlaying != null && !finishing) nowPlaying.setVisible(true);
        if (leftAt < 0) return;
        long away = SystemClock.elapsedRealtime() - leftAt;
        leftAt = -1L;
        handler.removeCallbacks(graceEnd);
        if (!finishing && away >= LIMIT_MS) {
            Log.i(TAG, "Lebenszyklus: zurueck nach " + (away / 1000) + " s, Wiedergabe endet");
            close();
            return;
        }
        if (countdownHeld && countdownOn && !finishing) {
            countdownHeld = false;
            countdownStartedAt = SystemClock.uptimeMillis();
            handler.postDelayed(countdownEnd, countdownTotal * 1000L);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (settle != null) settle.cancel();
        if (!finishing) {
            snapshot();
            finishing = true;
            if (reportedStart && !loading && reporter != null) reporter.stop(lastPos, false);
            if (player != null) {
                player.release();
                player = null;
            }
            notifyFinished(lastPos, lastDur, ended, null, null);
        }
        if (channel != null) channel.close();
        if (nowPlaying != null) nowPlaying.release();
        dismissDialog();
        if (upnext != null) upnext.release();
        if (open.get() == this) open.clear();
        super.onDestroy();
    }
}
