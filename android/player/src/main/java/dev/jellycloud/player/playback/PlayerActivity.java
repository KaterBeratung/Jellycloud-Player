package dev.jellycloud.player.playback;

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
import android.text.Layout;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.AudioAttributes;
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
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.SubtitleFiles;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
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
 *  - Abspann bis ans Ende: Bildschirm "Naechste Folge" mit Countdown, das Bild laeuft links klein weiter; sonst am Ende der Folge ("Pause" haelt ihn auf);
 *  - Bildformat (Automatisch, Einpassen, Fuellen, Dehnen), Untertitelstil aus den Einstellungen.
 * Naechste Folge, andere Spur bei HLS und der Rueckfall auf Transcode laufen ueber die Huelle, der Player bleibt dabei offen: er bittet sie um einen neuen
 * Plan (PlayerHost.request) und bekommt ihn mit load(). So blitzt die Oberflaeche nicht auf und das Bild dreht sich nicht zurueck. Ebenso ein anderer Teil
 * eines Films aus mehreren Dateien (Knopf "Teile", am Ende der naechste ohne Countdown) und eine andere Fassung (Knopf "Version"): PlayerHost.requestItem.
 * Gibt es fuer eine andere Spur, Fassung oder Qualitaet keinen Plan, laeuft weiter, was lief (keepPlaying).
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
    /** So lange steht "... uebersprungen". */
    private static final long NOTICE_MS = 3000L;
    /** Und so lange, warum ein Umschalten nicht ging (wie unter Windows, src/player/player.js). */
    private static final long REASON_MS = 4500L;
    /** Neue Ansaetze nach einem Netzfehler: Pausen (ms) und wie lange hoechstens (retryHere). */
    private static final long[] RETRY_MS = { 1_000L, 3_000L, 6_000L };
    private static final long RETRY_FOR_MS = 60_000L;
    /** Folgt ein Sprung um 10 s so bald auf den vorigen, sammeln sie sich zu einem (seekBy). */
    private static final long JUMP_MS = 300L;
    /** Erst ein Sprung weiter als so vor das Ende der Folge nimmt es zurueck (wie LAST_SEC unter Windows): was danach kommt, waere gleich wieder zu Ende. */
    private static final long LAST_MS = 1_000L;
    /** Angehalten bleibt der Bildschirm noch so lange an, danach gilt die Bildschirmsperre des Geraets. */
    private static final long AWAKE_MS = 5 * 60_000L;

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
    private DataSource.Factory http;
    /** Nur bei einem Strom, dessen Liste die Anfaenge der Stuecke ungefaehr nennt (Plan "loosePieces"), sonst null. */
    private FilmTimeHls filmTime;
    /** Jede andere Quelle: eine Datei oder ein Strom, dessen Liste stimmt. */
    private DefaultMediaSourceFactory films;
    /** Untertitel, die als eigene Dateien kommen. */
    private SubtitleFiles subtitleFiles;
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
    /** Direct Play: die Tags neben dem Titel je Tonspur (Nummer bei Jellyfin), fuer eine Wahl im Menue; sonst null. */
    private JSONObject audioTags;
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
    /** Dieser Strom stand schon bereit, der Server gibt ihn also heraus (retryHere). Bleibt, wenn keepPlaying ihn dem Server neu meldet. */
    private boolean ran;
    /** Wartet auf den Plan der Huelle (naechste Folge, andere Spur, Transcode): Steuerung aus, Ladekreis an (nach dem Countdown: "Naechste Folge"). */
    private boolean loading;
    private String errorText;
    private String errorKind;

    // ---- Netzfehler (retryHere) ----
    private int retries;
    private long failedAt;
    private long failingSince;
    /** Seit wann der Film nach dem letzten Netzfehler wieder bereit steht (SystemClock.elapsedRealtime); -1: noch nicht. */
    private long recoveredAt = -1L;
    private final Runnable retry = () -> {
        if (player != null && !finishing && !loading) player.prepare();
    };

    // ---- gesammelte Spruenge ----
    private long jumpTo = -1L;
    private long jumpedAt = -JUMP_MS;
    private final Runnable jumpNow = () -> {
        if (jumpTo < 0 || player == null || finishing || loading) return;
        if (staysAtEnd(jumpTo)) dropJump(); // die Folge war vorher zu Ende
        else jump(jumpTo);
    };

    private final Runnable letSleep = () -> getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

    // ---- Ueberspringen und Countdown ----
    private double skipTimerStart = Double.NaN;
    /** "Naechste Folge" steht im Bild: solange der Countdown laeuft oder steht und danach, bis das erste Bild der neuen da ist (waits). */
    private boolean countdownOn;
    private boolean countdownInCredits;
    /** Niemand hat den Countdown angehalten, er wartet nur (App verlassen, Anruf): danach zaehlt er von vorn. */
    private boolean recountLater;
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
            if (reportedStart) reporter.progress(lastPos, PlayerControls.paused(player));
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

        keepAwake(true);
        // Kamera-Aussparung: der Film nutzt den ganzen Bildschirm, statt daneben einen schwarzen Rand zu lassen; die Steuerung weicht ihr aus (applyInsets)
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        buildViews();
        hideSystemBars();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                onBack();
            }
        });

        // Quelle: Token im Header (nie in der Adresse), nur an den eigenen Server. Einer Weiterleitung folgt sie nur innerhalb von http bzw. https: dort laesst
        // das System das Token an einem fremden Ziel weg, Media3 schickte es sonst mit. Die Adresse des Servers hat die Anmeldung schon aufgeloest
        http = OwnServer.signedIn(new DefaultHttpDataSource.Factory()
            .setUserAgent("Jellycloud-Android")
            .setAllowCrossProtocolRedirects(false)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000), baseUrl, auth);
        films = new DefaultMediaSourceFactory(http);
        subtitleFiles = new SubtitleFiles(http);
        // Scheitert der erste Decoder (z. B. der Hardware-Decoder bei einer ungewoehnlichen Datei), versucht Media3 die naechsten, bevor es den Server bittet
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        // Tonfokus: ein Anruf haelt an, danach geht es weiter; eine andere App mit Ton haelt ganz an. Abgezogene Kopfhoerer halten auch an, statt den
        // Film aus dem Lautsprecher weiterspielen zu lassen
        player = new ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build();
        playerView.setPlayer(player);
        player.addListener(listener);
        controls.bind(player);
        player.play(); // der erste Titel soll laufen; wer beim Laden anhaelt, bekommt ihn angehalten (load startet nichts)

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
        prefs = SkipRules.Prefs.fromJson(b.getString("skip"));
        tracks = parseObject(b.getString("tracks"));
        fileMap = tracks == null ? FileTracks.fromJson(b.getString("fileTracks")) : null;
        plannedPending = fileMap != null;
        audioTags = parseObject(b.getString("audioTags"));
        versions = parseObject(b.getString("versions"));
        quality = parseObject(b.getString("quality"));
        ended = false;
        reportedStart = false;
        ran = false;
        retries = 0;
        errorText = null;
        errorKind = null;
        lastPos = startMs;
        lastDur = durationHint;
        reporter = new JellyfinReporter(baseUrl, auth, deviceId, itemId, b.getString("mediaSourceId"), b.getString("playSessionId"), method, b.getBoolean("hls", url.contains(".m3u8")));
        reporter.setStreams(audioIndex, subtitleIndex);
        reporter.setHost(host);

        String title = b.getString("title", "");
        String subtitle = b.getString("subtitle", "");
        controls.setTitle(title, subtitle);
        // „Laeuft gerade“: Titel wie bei Apple (Folge: "S2 · E5 · Name" unter der Serie); das Bild erbittet der Player einmal je Eintrag
        nowPlaying.setItem(itemId, b.getString("nowPlayingTitle", title), b.getString("nowPlayingArtist", subtitle), durationHint);
        if (!sameItem) requestArtwork(itemId);
        controls.tagRow.setTags(b.getString("tags"));
        controls.setDurationHint(durationHint);
        takeExtras(b);
        updateTrackButtons();
        applySubtitleStyle(b.getString("subtitleStyle"));

        MediaItem.Builder item = new MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).setArtist(subtitle).build());
        if (b.getBoolean("hls", false) || url.contains(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        filmTime = b.getBoolean("loosePieces", false) ? new FilmTimeHls(http) : null;
        if (filmTime != null) filmTime.seek(startMs, startMs);
        MediaSource film = filmTime != null ? filmTime.source(item.build()) : films.createMediaSource(item.build());
        player.setMediaSource(subtitleFiles.with(film, subtitleConfigurations(b.getString("subtitles"))), startMs);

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
        // Ob er laeuft, steht schon fest: ein neuer Titel beginnt laufend (setup, endHere), derselbe behaelt seinen Stand (andere Spur, Qualitaet, Fassung).
        // Was seither kam, gilt, auch ohne Plan: Pause und "Weiter", abgezogene Kopfhoerer, der Weg in den Hintergrund (onStop). Bis 1.2.128 startete ihn
        // erst dieser Schritt, und eine Pause beim Laden ging verloren
        if (!waits()) { // sonst kommt sie mit dem ersten Bild (pictureThere)
            controls.setActive(true);
            controls.show(); // kurz zu sehen, was laeuft; blendet beim Abspielen von selbst aus
        }
        layoutPicture();
        updateNowPlaying();
        askCast();
    }

    /**
     * Nachgereichtes zum laufenden Eintrag (Abschnitte, naechste Folge, Teile): die Huelle gibt den Plan, sobald er steht, und diese Angaben, wenn sie da
     * sind; der Film wartet nicht darauf. Fuer einen anderen Eintrag gelten sie nicht mehr.
     */
    public void supply(Bundle b) {
        if (!finishing && player != null && itemId.equals(b.getString("itemId", ""))) takeExtras(b);
    }

    private void takeExtras(Bundle b) {
        segments = SkipRules.segmentsFromJson(b.getString("segments"));
        next = parseObject(b.getString("next"));
        parts = parseArray(b.getString("parts"));
        String np = b.getString("nextPart");
        nextPart = np == null || np.isEmpty() ? null : np;
        controls.setNextAvailable(next != null);
        JSONArray versionList = versions == null ? null : versions.optJSONArray("list");
        controls.setItemButtons(versionList != null && versionList.length() > 1, parts != null && parts.length() > 1);
        List<long[]> marks = new ArrayList<>();
        for (SkipRules.Segment s : segments) marks.add(new long[] { Math.round(s.start * 1000), Math.round(s.end * 1000) });
        controls.setSegments(marks);
    }

    /**
     * Knoepfe Tonspur und Untertitel: bei HLS aus der Liste des Servers (Media3 kennt dort nur die Spur im Strom, Wechsel = neuer Plan), sonst aus den
     * Zeilen des Menues der Datei (fileRows).
     */
    private void updateTrackButtons() {
        if (tracks != null) {
            controls.setTrackButtons(listSize("audio") > 1, listSize("subtitles") > 0);
            return;
        }
        controls.setTrackButtons(fileRows(C.TRACK_TYPE_AUDIO).size() > 1, !fileRows(C.TRACK_TYPE_TEXT).isEmpty());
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

    /**
     * Die Huelle hat fuer eine andere Spur, Fassung oder Qualitaet keinen Plan: was lief, laeuft an derselben Stelle weiter, und eine Meldung nennt den
     * Grund. Der Server beginnt es neu, denn dass es endet, weiss er schon (endHere).
     */
    public void keepPlaying(String reason) {
        if (finishing || player == null || !loading) return;
        loading = false;
        reportedStart = false;
        retries = 0;
        spinner.setVisibility(View.GONE);
        jump(lastPos); // auch ein gesammelter Sprung, den endHere verworfen hat
        player.prepare();
        controls.setActive(true);
        controls.show();
        updateNowPlaying();
        showNotice(texts.unchanged(reason), REASON_MS);
        askCast();
    }

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            if (loading || finishing) return;
            if (state == Player.STATE_READY) {
                ran = true;
                if (recoveredAt < 0) recoveredAt = SystemClock.elapsedRealtime();
                if (!player.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_VIDEO)) pictureThere(); // nur Ton: ein erstes Bild kommt nie
            }
            if (state == Player.STATE_READY && !reportedStart) {
                reportedStart = true;
                snapshot();
                reporter.start(lastPos, PlayerControls.paused(player));
                handler.removeCallbacks(progressTick);
                handler.postDelayed(progressTick, PROGRESS_MS);
            }
            if (ended && state != Player.STATE_ENDED) {
                // vom Ende zurueckgesprungen: der Countdown gilt nicht mehr, ob er lief oder stand
                ended = false;
                skip.dropCountdown();
                hideCountdown();
            }
            checkEnd();
        }

        @Override
        public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
            keepAwake(playWhenReady);
            if (playWhenReady) checkEnd();
            else pauseCountdown();
        }

        @Override
        public void onPlaybackSuppressionReasonChanged(int reason) {
            if (reason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                recount();
                checkEnd();
            } else if (!skip.countdownHeld()) {
                // Ein Anruf (der Assistent, eine Sprachnachricht) hat den Ton: der Countdown wartet, sonst begaenne daneben die naechste Folge
                pauseCountdown();
                recountLater = skip.countdownHeld();
            }
        }

        @Override
        public void onEvents(Player p, Player.Events events) {
            // Abspielen und Pause gleich an den Server, auch solange der Film nachlaedt (Laden selbst ist keine Pause)
            if (reportedStart && !finishing && !loading && events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED)) {
                snapshot();
                reporter.progress(lastPos, PlayerControls.paused(player));
            }
            // „Laeuft gerade“: einmal je Schub von Aenderungen (Abspielen, Pause, Puffern, Sprung, Tempo, Laenge)
            if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_TIMELINE_CHANGED)) updateNowPlaying();
        }

        @Override
        public void onTracksChanged(Tracks t) {
            if (loading || finishing) return;
            selectPlannedTracks();
            updateTrackButtons();
        }

        @Override
        public void onRenderedFirstFrame() {
            if (!loading && !finishing) pictureThere();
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
            if ("source".equals(kind) && retryHere(e)) return;
            errorKind = kind;
            errorText = describe(e);
            close();
        }
    };

    /**
     * Netzfehler (Funkloch, Wechsel zwischen WLAN und Mobilfunk, Neustart des Servers): an derselben Stelle neu ansetzen, nach 1, 3 und 6 s und hoechstens
     * eine Minute lang, dann false. Je Ansatz hat Media3 schon selbst mehrmals gefragt. Das letzte Bild bleibt stehen, die Steuerung zeigt das Laden.
     * Vor dem ersten Bild nur ohne Verbindung: lehnt der Server den Strom von Anfang an ab, hilft Warten nicht. Bis 1.2.127 schloss der Player beim ersten
     * Fehler.
     */
    private boolean retryHere(PlaybackException e) {
        if (!ran && e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) return false;
        long now = SystemClock.elapsedRealtime();
        // Lief der Film dazwischen weiter oder stand er seit dem letzten Ansatz laenger bereit (angehalten), ist das eine neue Stoerung
        if (Math.abs(lastPos - failedAt) > 10_000L || (recoveredAt >= 0 && now - recoveredAt > RETRY_FOR_MS)) retries = 0;
        // Die Minute zaehlt nur, solange kein Ansatz gelingt
        if (retries == 0 || recoveredAt >= 0) failingSince = now;
        failedAt = lastPos;
        recoveredAt = -1L;
        if (retries >= RETRY_MS.length || now - failingSince > RETRY_FOR_MS) return false;
        playerView.setKeepContentOnPlayerReset(true);
        handler.postDelayed(retry, RETRY_MS[retries++]);
        return true;
    }

    /** Der Bildschirm bleibt an, solange der Film spielen will; angehalten noch AWAKE_MS. */
    private void keepAwake(boolean playing) {
        handler.removeCallbacks(letSleep);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!playing) handler.postDelayed(letSleep, AWAKE_MS);
    }

    // ---------- Regeln: Ueberspringen und Countdown ----------

    private double durationSec() {
        long d = player.getDuration();
        return (d == C.TIME_UNSET || d <= 0 ? durationHint : d) / 1000.0;
    }

    private void tickRules() {
        if (player == null || finishing || loading || !reportedStart) return;
        subtitleFiles.releaseEnd(player);
        if (waits()) return; // ohne Bildflaeche (App verlassen) ist die neue Folge schon bereit, ihre Regeln gelten erst mit dem Bild
        double t = player.getCurrentPosition() / 1000.0;
        SkipRules.Result r = skip.tick(t, durationSec(), segments, prefs, next != null, PlayerControls.paused(player), ended);
        if (r.skip != null) {
            jump(Math.round(r.skip.end * 1000));
            showNotice(texts.skipped(r.skip.type), NOTICE_MS);
        }
        if ("start".equals(r.countdown)) showCountdown(r.countdownSeconds, true);
        else if ("hide".equals(r.countdown)) hideCountdown();
        paintSkip(r);
        if (countdownOn && !skip.countdownHeld()) {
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
            // Auch die Groesse: das Ausblenden bricht den Rueckweg von Fokus und Druck ab
            skipButton.setScaleX(1f);
            skipButton.setScaleY(1f);
            skipButton.setTranslationX(dp(24));
            skipButton.setTranslationY(0f);
            skipButton.setVisibility(View.VISIBLE);
        }
        skipButton.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(420).start();
        focusSkip();
    }

    /**
     * Platz von "Intro ueberspringen": unten rechts, mit gezeigter Steuerung ueber deren unterem Teil und buendig mit "Naechste Folge". Der Platz ist ein
     * Rand und keine Verschiebung, denn die Pfeile der Fernbedienung suchen nach dem Platz (bis 1.2.127 lagen "hoch" und "runter" dort vertauscht); vom
     * alten gleitet der Knopf hinueber.
     */
    private void placeSkip() {
        boolean chrome = controls.isChromeShown();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) skipButton.getLayoutParams();
        int end = lastInsets.right + dp(chrome ? 20 : 28);
        int bottom = lastInsets.bottom + dp(28) + (chrome ? Math.max(dp(76), controls.bottomHeight() - lastInsets.bottom - dp(12)) : 0);
        int dx = end - lp.rightMargin;
        int dy = bottom - lp.bottomMargin;
        if (dx == 0 && dy == 0) return;
        lp.setMargins(0, 0, end, bottom);
        skipButton.setLayoutParams(lp);
        if (skipButton.getVisibility() != View.VISIBLE) return;
        skipButton.setTranslationX(skipButton.getTranslationX() + dx);
        skipButton.setTranslationY(skipButton.getTranslationY() + dy);
        skipButton.animate().translationX(0f).translationY(0f).setDuration(220).start();
    }

    /** Fernbedienung: steht der Knopf ohne die Steuerung im Bild, hat er den Fokus (OK drueckt ihn, siehe PlayerControls.handleKey). */
    private void focusSkip() {
        if (skipShown() && !controls.isChromeShown() && !skipButton.isInTouchMode()) skipButton.requestFocus();
    }

    private boolean skipShown() {
        return skipButton.getVisibility() == View.VISIBLE && skipButton.isEnabled();
    }

    /** Ausblenden; schon waehrend des Ausblendens nimmt der Knopf nichts mehr an. */
    private void hideSkip() {
        skipTimerStart = Double.NaN;
        if (skipButton.getVisibility() != View.VISIBLE) return;
        // Der Fokus geht vorher auf Abspielen/Pause: mit dem Knopf fiele er sonst auf den ersten der Steuerung ("Zurueck"), und das naechste OK schloesse
        if (skipButton.hasFocus() && controls.isChromeShown()) controls.focusPlay();
        skipButton.setEnabled(false);
        skipButton.setProgress(null);
        skipButton.animate().cancel();
        skipButton.animate().alpha(0f).translationX(0f).translationY(0f).setDuration(180).withEndAction(() -> {
            if (!skipButton.isEnabled()) skipButton.setVisibility(View.GONE);
        }).start();
    }

    private void showNotice(String s, long ms) {
        notice.setText(s);
        notice.animate().cancel(); // auch den Weg, auf den die Steuerung sie gerade schickt (onChromeChanged): sie faehrt unten neu dorthin
        if (notice.getVisibility() != View.VISIBLE) {
            notice.setAlpha(0f);
            notice.setTranslationY(noticeOffset());
            notice.setVisibility(View.VISIBLE);
        }
        notice.animate().alpha(1f).translationY(noticeOffset()).setDuration(180).start();
        handler.removeCallbacks(noticeEnd);
        handler.postDelayed(noticeEnd, ms);
    }

    /** Die Meldung steht oben im Bild, mit gezeigter Steuerung unter deren Leiste (deren Hoehe enthaelt den Rand der Kerbe schon). */
    private float noticeOffset() {
        return controls.isChromeShown() ? Math.max(0, controls.topHeight() - lastInsets.top - dp(12)) : 0f;
    }

    private void hideNotice() {
        handler.removeCallbacks(noticeEnd);
        notice.animate().cancel();
        notice.setVisibility(View.GONE);
    }

    /**
     * Zu Ende ist die Folge erst, wenn sie auch laufen soll: meldet Media3 das Ende erst nach der Pause, im Anruf oder wenn die App schon im Hintergrund ist,
     * beginnt nichts. Der Film steht dann an seinem Ende, und sobald er weiterlaufen soll, geht es wie sonst.
     */
    private void checkEnd() {
        if (!ended && !loading && !finishing && !PlayerControls.paused(player) && player.getPlaybackState() == Player.STATE_ENDED) onEnded();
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
        dismissDialog();
        hideSkip();
        controls.setActive(false);
        upnext.fill(next, accent, texts, inCredits, auth);
        count(seconds);
        upnext.show();
        // Fernbedienung: der Fokus auf "Abspielen" (OK startet die naechste Folge), im Touch-Modus ohne Wirkung
        upnext.play.requestFocus();
        layoutPicture();
    }

    /** Ab jetzt zaehlt der Countdown, nach der Uhr: "Abspielen" fuellt sich, darunter steht die Frist. */
    private void count(int seconds) {
        countdownTotal = seconds;
        countdownStartedAt = SystemClock.uptimeMillis();
        handler.removeCallbacks(countdownEnd);
        handler.postDelayed(countdownEnd, seconds * 1000L);
        upnext.play.setProgress(() -> (SystemClock.uptimeMillis() - countdownStartedAt) / (countdownTotal * 1000f));
        upnext.setWhen(texts.upnextIn(seconds));
    }

    /** Angehalten, von wem auch immer (Knopf, Taste, Kopfhoerer abgezogen, eine andere App mit Ton): im Abspann geht der Countdown, am Ende der Folge steht er. */
    private void pauseCountdown() {
        recountLater = false;
        String c = skip.paused();
        if ("hide".equals(c)) hideCountdown();
        else if ("hold".equals(c)) {
            handler.removeCallbacks(countdownEnd);
            upnext.play.setProgress(null);
            upnext.setWhen(null);
        }
    }

    /** Ein Countdown, der nur gewartet hat, zaehlt von vorn, sobald der Player wieder spielen darf. */
    private void recount() {
        if (!recountLater || PlayerControls.paused(player)) return;
        recountLater = false;
        if (skip.recount()) count(prefs.countdown);
    }

    /**
     * Statt des kleinen Bildes steht das der naechsten Folge, und "Ausblenden" heisst "Schliessen": der Countdown lief schon im Abspann und zaehlt am Ende der
     * Folge weiter, oder er ist um und die naechste laedt.
     */
    private void countdownAtEnd() {
        if (!countdownOn || !countdownInCredits) return;
        countdownInCredits = false;
        upnext.setInCredits(false, texts);
        layoutPicture();
    }

    /** Nur die Anzeige; den Stand der Regeln setzt, wer das veranlasst. */
    private void hideCountdown() {
        handler.removeCallbacks(countdownEnd);
        recountLater = false;
        if (!countdownOn) return;
        countdownOn = false;
        upnext.dismiss();
        if (!loading && !finishing) controls.setActive(true);
        layoutPicture();
        askCast();
    }

    /**
     * Die Seite "Naechste Folge" steht, ihr Countdown ist um (abgelaufen, "Abspielen", "Weiter"): sie wartet auf das erste Bild der Folge, die sie nennt. Das
     * sagt nur diese Regel. Bis 1.2.139 ging die Seite sofort, und bis zum Bild lag die Steuerung auf Schwarz.
     */
    private boolean waits() {
        return countdownOn && !skip.countdownRunning();
    }

    /** Das erste Bild ist da (oder es kommt keins, weil nur der Ton laeuft): wartet die Seite darauf, geht sie jetzt. */
    private void pictureThere() {
        if (!waits()) return;
        controls.setActive(true);
        controls.show(); // vor hideCountdown: stellt es die Frage der Uebertragung, geht der Fokus nach ihr auf Abspielen/Pause zurueck statt auf "Zurueck"
        hideCountdown();
    }

    private void onCountdownEnd() {
        if (!countdownOn) return;
        skip.dropCountdown();
        playNext();
    }

    /** "Ausblenden" (im Abspann: das Bild wird wieder gross) bzw. "Schliessen" (am Ende und beim Laden: der Player schliesst), auch ueber die Zurueck-Taste. */
    private void onCountdownCancel() {
        if ("hide".equals(skip.cancel())) hideCountdown();
        else close();
    }

    private void playNext() {
        if (next == null || finishing || loading) return;
        requestPlan("next", audioIndex, subtitleIndex);
    }

    /**
     * Diese Wiedergabe endet hier (naechste Folge, andere Spur, Transcode): Stelle an Jellyfin, Strom des Servers beenden, dann um einen Plan bitten und
     * mit dem Ladekreis warten, nach dem Countdown mit der Seite "Naechste Folge". Bei einer anderen Spur bleibt das letzte Bild stehen.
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
        dropJump();
        handler.removeCallbacks(retry);
        handler.removeCallbacks(progressTick);
        reporter.stop(lastPos);
        loading = true;
        dismissDialog();
        // Laeuft der Countdown noch (andere Spur, Transcode), geht die Seite. Wer von ihr kommt, hat ihn schon beendet; auch wenn der Strom der neuen Folge vor
        // dem ersten Bild umgewandelt werden muss, steht sie weiter
        boolean pageStays = waits();
        skip.dropCountdown();
        if (pageStays) {
            handler.removeCallbacks(countdownEnd);
            recountLater = false;
            upnext.showLoading(texts);
            countdownAtEnd();
        } else hideCountdown();
        hideSkip();
        hideNotice();
        controls.setActive(false);
        boolean sameItem = "switch".equals(kind) || "transcode".equals(kind) || "version".equals(kind) || "quality".equals(kind);
        playerView.setKeepContentOnPlayerReset(sameItem);
        player.stop();
        if (!sameItem) {
            player.clearMediaItems();
            player.play(); // schon jetzt, nicht erst mit dem Plan: eine Pause, die beim Laden kommt, gilt dem neuen Titel
        }
        if (!pageStays) spinner.setVisibility(View.VISIBLE);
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
        if (countdownOn) upnext.place(mini, UpNextView.miniPicture(w, h, 16f / 9f), w, h);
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
        for (int i = 0; i < SPEEDS.length; i++) {
            labels[i] = SPEEDS[i] == 1f ? texts.normal : texts.times(SPEEDS[i]);
            if (Math.abs(SPEEDS[i] - speed) < 0.01f) checked = i;
        }
        showChoice(texts.speed, labels, null, checked, which -> {
            speed = SPEEDS[which];
            if (player != null) player.setPlaybackSpeed(speed);
        });
    }

    /**
     * Ton- bzw. Untertitelspur der Datei (Direct Play), wie Media3 sie kennt: Gruppe und Spur darin, dazu ihre Nummer bei Jellyfin (FileTracks). Ohne Gruppe
     * eine, die nur der Server liefern kann (fileRows).
     */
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
            return group != null && group.isTrackSelected(index);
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
     * Die Zeilen des Menues bei Direct Play: die Spuren der Datei und dazwischen, nach ihrer Nummer, was dieser Player nicht selbst spielt: eine Tondatei oder
     * Bilduntertitel neben dem Video, eine Spur ohne Decoder. Die liefert der Server umgewandelt (neuer Plan), wenn er darf. Bis 1.2.128 fehlten sie. Ohne
     * sichere Zuordnung bleibt es bei der Datei: sonst stuende eine Spur doppelt da.
     */
    private List<FileTrack> fileRows(int type) {
        List<FileTrack> out = fileTracks(type);
        if (fileMap == null || quality == null || player == null || player.getCurrentTracks().isEmpty()) return out;
        boolean audio = type == C.TRACK_TYPE_AUDIO;
        int inFile = 0;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != type) continue;
            for (int i = 0; i < g.length; i++) if (FileTracks.externalIndex(g.getTrackFormat(i).id) == FileTracks.UNKNOWN) inFile++;
        }
        if (!fileMap.fits(audio, inFile)) return out;
        for (int number : fileMap.all(audio)) {
            int at = 0;
            while (at < out.size() && (out.get(at).streamIndex == FileTracks.UNKNOWN || out.get(at).streamIndex < number)) at++;
            if (at == out.size() || out.get(at).streamIndex != number) out.add(at, new FileTrack(null, 0, number));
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
     * Wahl im Menue der Datei (Direct Play): ihre Nummer bei Jellyfin gilt ab jetzt, fuer die Meldungen an den Server, fuer einen neuen Plan desselben
     * Eintrags (andere Qualitaet, Rueckfall auf Transcode) und bei der Huelle fuer das, was danach kommt. -1 = Untertitel aus. Ohne sichere Zuordnung bleibt
     * die Spur des Plans stehen.
     */
    private void noteStream(int type, int streamIndex) {
        if (fileMap == null || streamIndex == FileTracks.UNKNOWN) return;
        if (type == C.TRACK_TYPE_AUDIO) {
            audioIndex = streamIndex;
            JSONArray tags = audioTags == null ? null : audioTags.optJSONArray(String.valueOf(streamIndex));
            if (tags != null) controls.tagRow.setTags(tags.toString());
        } else subtitleIndex = streamIndex;
        reporter.setStreams(audioIndex, subtitleIndex);
        tellPicked(type == C.TRACK_TYPE_AUDIO, streamIndex);
    }

    private void tellPicked(boolean audio, int streamIndex) {
        PlayerHost h = host;
        if (h != null) h.picked(audio, streamIndex);
    }

    /** Zeile einer Spur der Datei: benannt wie auf der Detailseite; ohne sichere Zuordnung zum Server aus dem, was in der Datei steht. */
    private FileTracks.Name nameOf(FileTrack t, int n) {
        FileTracks.Name known = fileMap == null ? null : fileMap.name(t.streamIndex);
        return known != null ? known : new FileTracks.Name(trackLabel(t.format(), n), trackDetail(t.format()));
    }

    /** Name einer Spur: ihr Titel, sonst die Sprache in der Sprache der App, sonst "Spur n". */
    private String trackLabel(Format f, int n) {
        if (f.label != null && !f.label.trim().isEmpty()) return f.label.trim();
        if (f.language != null && !f.language.isEmpty() && !"und".equals(f.language)) {
            String name = java.util.Locale.forLanguageTag(f.language).getDisplayLanguage(texts.locale);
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
        List<FileTrack> list = fileRows(C.TRACK_TYPE_AUDIO);
        if (list.isEmpty()) return;
        String[] labels = new String[list.size()];
        String[] details = new String[list.size()];
        int checked = -1;
        for (int i = 0; i < list.size(); i++) {
            FileTracks.Name name = nameOf(list.get(i), i + 1);
            labels[i] = name.label;
            details[i] = name.detail;
            if (list.get(i).selected()) checked = i;
        }
        showChoice(texts.audio, labels, details, checked, which -> {
            if (player == null) return;
            FileTrack t = list.get(which);
            if (t.group == null) {
                requestPlan("switch", t.streamIndex, subtitleIndex);
                return;
            }
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setOverrideForType(new TrackSelectionOverride(t.group.getMediaTrackGroup(), t.index))
                .build());
            noteStream(C.TRACK_TYPE_AUDIO, t.streamIndex);
        });
    }

    private void chooseFileSubtitles() {
        List<FileTrack> list = fileRows(C.TRACK_TYPE_TEXT);
        String[] labels = new String[list.size() + 1];
        String[] details = new String[list.size() + 1];
        labels[0] = texts.off;
        details[0] = "";
        boolean on = player != null && !player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
        int checked = 0;
        for (int i = 0; i < list.size(); i++) {
            FileTracks.Name name = nameOf(list.get(i), i + 1);
            labels[i + 1] = name.label;
            details[i + 1] = name.detail;
            if (on && list.get(i).selected()) checked = i + 1;
        }
        final int current = checked;
        showChoice(texts.subtitles, labels, details, checked, which -> {
            if (player == null) return;
            FileTrack t = which == 0 ? null : list.get(which - 1);
            boolean again = t != null && which == current && subtitleFiles.failed(FileTracks.externalId(t.streamIndex));
            if (again) noteStream(C.TRACK_TYPE_TEXT, t.streamIndex);
            if (again || (t != null && t.group == null)) {
                requestPlan("switch", audioIndex, t.streamIndex);
                return;
            }
            TrackSelectionParameters.Builder p = player.getTrackSelectionParameters().buildUpon();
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
        String[] details = new String[a.length()];
        int[] index = new int[a.length()];
        int checked = -1;
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            labels[i] = s == null ? "" : s.optString("label", "");
            details[i] = s == null ? "" : s.optString("detail", "");
            index[i] = s == null ? -1 : s.optInt("index", -1);
            if (index[i] == audioIndex) checked = i;
        }
        showChoice(texts.audio, labels, details, checked, which -> {
            if (index[which] == audioIndex) tellPicked(true, audioIndex);
            else requestPlan("switch", index[which], subtitleIndex);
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
        String[] details = new String[a.length() + 1];
        int[] index = new int[a.length() + 1];
        labels[0] = texts.off;
        details[0] = "";
        index[0] = -1;
        int checked = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            labels[i + 1] = s == null ? "" : s.optString("label", "");
            details[i + 1] = s == null ? "" : s.optString("detail", "");
            index[i + 1] = s == null ? -1 : s.optInt("index", -1);
            if (index[i + 1] == subtitleIndex && subtitleIndex >= 0) checked = i + 1;
        }
        showChoice(texts.subtitles, labels, details, checked, which -> {
            if (index[which] == subtitleIndex) tellPicked(false, subtitleIndex);
            // Lieferte der Server die Datei nicht, steht der Haken trotzdem: ein Tipp darauf fragt noch einmal
            if (index[which] != subtitleIndex || subtitleFiles.failed(FileTracks.externalId(subtitleIndex))) requestPlan("switch", audioIndex, index[which]);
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

    /** Wahl der Fassung (Apple-App 112.37): an derselben Stelle weiter, mit denselben Spuren, soweit die neue Datei sie hat. */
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

    /** Die Geraeteliste zum Uebertragen ist offen. */
    private boolean castOpen;

    /** Uebertragen (Google Cast): die Geraete, gesucht nur, solange die Liste offen ist. Der Film laeuft dabei weiter. */
    private void chooseCast() {
        CastView view = host == null ? null : host.castView();
        if (view == null) return;
        showMenu(castSection(view));
        if (!menu.isOpen()) return;
        castOpen = true;
        host.castList(true);
    }

    private GlassMenu.Section castSection(CastView view) {
        GlassMenu.Section s = section(view.title, view.names, view.details, view.checked, which -> {
            if (view.ids[which].isEmpty()) chooseCast();
            else if (host != null) host.castPick(view.ids[which]);
        });
        s.note = view.note;
        return s;
    }

    /** Die Uebertragung hat einen neuen Stand (PlayerHost.castView). failed: warum sie nicht zustande kam, sonst null; hier laeuft der Film weiter. */
    public void castChanged(String failed) {
        CastView view = host == null || finishing || controls == null ? null : host.castView();
        if (view == null) return;
        controls.setCast(view);
        if (castOpen) menu.update(castSection(view), accent);
        if (failed != null) showNotice(failed, REASON_MS);
        askCast();
    }

    /** Das Menue stellt gerade die Frage der Uebertragung. */
    private boolean castAsks;

    /** Eine Frage der Uebertragung oeffnet das Menue von selbst. Laedt der Player oder zaehlt er auf die naechste Folge, kommt sie danach (load, keepPlaying, hideCountdown). */
    private void askCast() {
        CastView view = host == null || countdownOn ? null : host.castView();
        if (view == null) return;
        if (view.question == null) {
            if (castAsks) menu.dismiss();
            castAsks = false;
            return;
        }
        if (castAsks) return;
        GlassMenu.Section s = section(view.questionTitle, view.answers, null, -1, which -> answerCast(which == 0));
        s.note = view.question;
        showMenu(s);
        castAsks = menu.isOpen();
    }

    private void answerCast(boolean yes) {
        if (!castAsks) return;
        castAsks = false;
        if (host != null) host.castAnswer(yes);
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
        menu.show(root, sections, accent, top, end, max, () -> {
            controls.hold(false);
            // Ohne Antwort geschlossen; mit einer folgt sie erst nach dem Schliessen
            if (castAsks) handler.post(() -> answerCast(false));
            if (!castOpen) return;
            castOpen = false;
            if (host != null) host.castList(false);
        });
    }

    /** Schliesst der Player das Menue selbst, ist das keine Antwort an die Uebertragung: ihre Frage kommt wieder (askCast). */
    private void dismissDialog() {
        castAsks = false;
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

    /** Innerhalb der Laenge des Films. */
    private long within(long positionMs) {
        long dur = player.getDuration();
        long to = Math.max(0L, positionMs);
        return dur != C.TIME_UNSET && dur > 0 ? Math.min(to, dur) : to;
    }

    /** Springen auf der Zeitleiste des Systems: innerhalb der Laenge, nicht beim Laden. */
    private void seekTo(long positionMs) {
        if (player == null || loading || finishing) return;
        long to = within(positionMs);
        if (!staysAtEnd(to)) jump(to);
    }

    /** Die Folge ist zu Ende, und diese Stelle liegt noch dort: Springen naehme nur den Countdown weg. */
    private boolean staysAtEnd(long positionMs) {
        return ended && positionMs >= player.getCurrentPosition() - LAST_MS;
    }

    /** Jeder Sprung des Players geht hier durch: die Quelle muss die Stelle kennen, bevor sie ihr Stueck laedt. */
    private void jump(long positionMs) {
        if (filmTime != null) filmTime.seek(positionMs, player.getCurrentPosition());
        player.seekTo(positionMs);
        dropJump();
    }

    /**
     * Springen um 10 s (Knoepfe, Doppeltippen, Fernbedienung): der erste Druck gilt sofort, weitere kurz danach (gehaltene Taste, schnelles Tippen) sammeln
     * sich zu einem Sprung, die Zeitleiste steht schon am Ziel. Beim Umwandeln waere jeder einzelne ein neuer Strom des Servers. `held`: eine gehaltene
     * Taste meldet sich erst nach einer halben Sekunde wieder und gehoert trotzdem noch zum selben Druck.
     */
    private void seekBy(long deltaMs, boolean held) {
        if (player == null || loading || finishing) return;
        long to = within((jumpTo >= 0 ? jumpTo : player.getCurrentPosition()) + deltaMs);
        if (staysAtEnd(to)) return;
        long now = SystemClock.uptimeMillis();
        boolean alone = !held && jumpTo < 0 && now - jumpedAt >= JUMP_MS;
        jumpedAt = now;
        if (alone) {
            jump(to);
            return;
        }
        handler.removeCallbacks(jumpNow);
        jumpTo = to;
        controls.setTarget(to);
        handler.postDelayed(jumpNow, JUMP_MS);
    }

    /** Gesammelte Spruenge verfallen: gesprungen, oder diese Wiedergabe endet. */
    private void dropJump() {
        handler.removeCallbacks(jumpNow);
        jumpTo = -1L;
        controls.setTarget(-1L);
    }

    /** Abspielen/Pause, auch solange ein Titel geplant wird oder laedt. */
    private void togglePlay() {
        if (player == null || finishing) return;
        if (PlayerControls.paused(player)) resume();
        else player.pause();
    }

    /** "Weiter": der Film, oder, wenn die Pause den Countdown aufgehalten hat, sofort die naechste Folge. */
    private void resume() {
        if (skip.resumed()) playNext();
        else player.play();
    }

    /** Befehle aus „Laeuft gerade“ des Systems (Schnelleinstellungen, Sperrbildschirm, Kopfhoerer) wie die eigenen Knoepfe. */
    private final NowPlaying.Commands nowPlayingCommands = new NowPlaying.Commands() {
        @Override
        public void play() {
            if (player != null && PlayerControls.paused(player)) togglePlay();
        }

        @Override
        public void pause() {
            if (player != null) pauseFromAfar();
        }

        @Override
        public void seekTo(long positionMs) {
            PlayerActivity.this.seekTo(positionMs);
        }

        @Override
        public void seekBy(long deltaMs) {
            PlayerActivity.this.seekBy(deltaMs, false);
        }
    };

    /**
     * Stand der Wiedergabe an „Laeuft gerade“ (bei jeder Aenderung; die Stelle rechnet das System selbst weiter). Zaehlt am Ende der Folge der Countdown, gilt
     * sie mit Tempo 0 als laufend: "laedt" zeigte ab Android 13 statt der Pause nur einen Kreisel.
     */
    private void updateNowPlaying() {
        if (nowPlaying == null || player == null || finishing) return;
        boolean wantsPlay = !PlayerControls.paused(player);
        boolean moves = player.isPlaying();
        long d = player.getDuration();
        nowPlaying.setPlayback(wantsPlay, moves || (wantsPlay && skip.countdownRunning()), player.getCurrentPosition(), d == C.TIME_UNSET ? 0L : d,
            moves ? player.getPlaybackParameters().speed : 0f);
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
                pauseFromAfar();
                break;
            case "Unpause":
                playFromAfar();
                break;
            case "PlayPause":
                if (PlayerControls.paused(player)) playFromAfar();
                else player.pause();
                break;
            default:
                break;
        }
    }

    /**
     * "Pause" aus „Laeuft gerade“ oder von einem anderen Geraet, auch im Anruf und im Hintergrund: danach geht es nicht von selbst weiter. Steht der Player
     * schon, weil die App verlassen ist, meldet Media3 sie nicht mehr.
     */
    private void pauseFromAfar() {
        recountLater = false;
        player.pause();
    }

    /** "Fortsetzen" von einem anderen Geraet: nur, solange der Player zu sehen ist (im Hintergrund wartet er angehalten auf sein Ende, wie bei „Laeuft gerade“). */
    private void playFromAfar() {
        if (leftAt < 0 && PlayerControls.paused(player)) resume();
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
            public void onCast() {
                chooseCast();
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
            public void onSeekBy(long deltaMs, boolean held) {
                seekBy(deltaMs, held);
            }

            @Override
            public void onTogglePlay() {
                togglePlay();
            }

            @Override
            public boolean onSkip() {
                if (!skipShown()) return false;
                onSkipPressed();
                return true;
            }

            @Override
            public void onChromeChanged(boolean shown) {
                // "Intro ueberspringen" rueckt ueber die Zeitleiste, die Meldung unter die Leiste oben, die Untertitel ueber die Steuerung
                int lift = shown ? controls.bottomHeight() : 0;
                placeSkip();
                notice.animate().translationY(noticeOffset()).setDuration(220).start();
                SubtitleView sv = playerView.getSubtitleView();
                if (sv != null) sv.animate().translationY(shown ? -lift * 0.6f : 0f).setDuration(220).start();
                if (!shown) focusSkip();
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
        if (host != null) controls.setCast(host.castView());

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
        // Der Grund eines Fehlers braucht auf dem Handy zwei Zeilen: etwa gleich lang und mittig; einzeilig bleibt es eine Kapsel
        notice.setGravity(Gravity.CENTER);
        notice.setMaxWidth(dp(460));
        notice.setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED);
        notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        GradientDrawable nb = new GradientDrawable();
        nb.setCornerRadius(dp(20));
        nb.setColor(0xF2141418); // fast dicht: auf niedrigen Handys reicht sie ueber den grossen Knopf, und der schien durch die Schrift
        nb.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
        notice.setBackground(nb);
        notice.setVisibility(View.GONE);
        stage.addView(notice, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        upnext = new UpNextView(this);
        upnext.play.setOnClickListener(v -> {
            if (!countdownOn || waits()) return;
            skip.dropCountdown();
            playNext();
        });
        upnext.hide.setOnClickListener(v -> {
            if (countdownOn) onCountdownCancel();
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
            placeSkip();
            FrameLayout.LayoutParams np = (FrameLayout.LayoutParams) notice.getLayoutParams();
            int side = dp(24) + Math.max(i.left, i.right); // beidseits gleich: sie steht in der Mitte des Bildes
            np.setMargins(side, dp(24) + i.top, side, 0);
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

    /** Tasten: Zurueck schliesst zuerst ein offenes Menue (onBack), Medientasten und Pfeile gehen an die Steuerung, auf "Naechste Folge" nur die Leertaste. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (controls != null && !finishing && volumeKey(e)) return true;
        if (controls != null && !finishing && !loading && !menu.isOpen() && (countdownOn ? spaceOnUpnext(e) : controls.handleKey(e))) return true;
        return super.dispatchKeyEvent(e);
    }

    /** Der laufende Druck einer Lautstaerketaste gehoert der eigenen Leiste, auch sein Loslassen. */
    private boolean volumeTaken;

    /**
     * Lautstaerketasten: die eigene Leiste statt der Anzeige des Systems (Apple 151.260). Waehrend der Uebertragung auf ein anderes Geraet und wenn die
     * Steuerung sie nicht nimmt (PlayerControls.volumeKey), bleiben sie beim System.
     */
    private boolean volumeKey(KeyEvent e) {
        int code = e.getKeyCode();
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN && code != KeyEvent.KEYCODE_VOLUME_MUTE) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            CastView cast = host == null ? null : host.castView();
            volumeTaken = (cast == null || cast.phase != CastView.CONNECTED) && controls.volumeKey(code, e.getRepeatCount());
        }
        return volumeTaken;
    }

    /**
     * Leertaste auf "Naechste Folge": Pause und "Weiter" wie im Film, obwohl "Abspielen" den Fokus von selbst hat. Nur "Schliessen" drueckt sie, und auf
     * "Laedt" tut sie nichts.
     */
    private boolean spaceOnUpnext(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_SPACE || upnext.hide.isFocused() || waits()) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            togglePlay();
            controls.show(); // im Abspann ist die Seite jetzt weg, und der Film steht
        }
        return true;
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
        if (countdownOn) {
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
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED: // der Server ist bei einer unsauberen Datei nachsichtiger als das Geraet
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
        lastPos = jumpTo >= 0 ? jumpTo : Math.max(0L, player.getCurrentPosition());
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
        if (!loading && reporter != null) reporter.stop(lastPos);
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
        boolean heldByUser = skip.countdownHeld() && !recountLater; // wer ihn selbst angehalten hat, findet ihn so wieder
        player.pause();
        recountLater = !heldByUser && skip.countdownHeld();
        snapshot();
        if (reportedStart && !loading) reporter.progress(lastPos, true);
        leftAt = SystemClock.elapsedRealtime();
        handler.removeCallbacks(graceEnd);
        handler.postDelayed(graceEnd, BACKGROUND_GRACE_MS);
    }

    /**
     * Zurueck in der Frist: sie verfaellt, der Player steht angehalten (ein Countdown, den niemand aufgehalten hat, zaehlt von vorn). War die App laenger als
     * 30 s weg, ohne dass die Frist ablaufen konnte (Tiefschlaf, das System hatte sie angehalten), endet die Sitzung jetzt.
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
        if (!finishing && recountLater) {
            player.play();
            recount();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (settle != null) settle.cancel();
        if (!finishing) {
            snapshot();
            finishing = true;
            if (!loading && reporter != null) reporter.stop(lastPos);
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
        if (controls != null) controls.release();
        if (open.get() == this) open.clear();
        super.onDestroy();
    }
}
