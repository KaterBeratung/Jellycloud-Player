package dev.jellycloud.player.playback;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import androidx.core.content.ContextCompat;
import androidx.core.content.IntentCompat;
import java.util.ArrayList;
import java.util.List;

/**
 * „Läuft gerade“ des Systems (Apple: MPNowPlayingInfoCenter und MPRemoteCommandCenter, PlayerModel+System.swift; Windows: Medienfenster über mpv), solange
 * der Player offen ist: Titel, Länge, Stelle, Tempo und das Bild des Titels (`setArtwork`: das Logo mittig auf Schwarz, sonst das Plakat). Android zeigt
 * das in der Mediensteuerung der Schnelleinstellungen und auf dem Sperrbildschirm; dafür braucht es eine Mitteilung im Stil „Medien“, die ab Android 13
 * keine Erlaubnis für Mitteilungen braucht. Abspielen, Pause, Springen und ±10 s wirken wie die Knöpfe des Players. Nur Bordmittel (android.media.session).
 * Ist der Player nicht zu sehen (Hintergrund, Sperrbildschirm), wartet er angehalten auf sein Ende (Lebenszyklus): dann bietet die Sitzung kein Abspielen
 * an, ein Tippen auf die Steuerung holt die App zurück. Fernseher und Hüllen ohne Symbol (`icon` 0): nur die Sitzung, keine Mitteilung.
 */
final class NowPlaying {
    interface Commands {
        void play();

        void pause();

        void seekTo(long positionMs);

        void seekBy(long deltaMs);
    }

    private static final String CHANNEL = "jc_playback";
    private static final int NOTIFICATION_ID = 7401;
    private static final String REWIND = "jc.rewind";
    private static final String FORWARD = "jc.forward";
    private static final String TOGGLE = "jc.toggle";
    private static final long STEP_MS = 10_000L;

    private final Activity activity;
    private final Commands commands;
    private final PlayerTexts texts;
    private final int icon;
    private final MediaSession session;
    private final NotificationManager notifications;
    private final PendingIntent openApp;
    private final String broadcast;
    private BroadcastReceiver receiver;

    private String itemId = "";
    private String title = "";
    private String artist = "";
    private long durationMs;
    private Bitmap artwork;
    private boolean wantsPlay;
    private boolean playing;
    private long positionMs;
    private float speed = 1f;
    private boolean visible = true;
    private boolean released;
    /** Zuletzt an das System gegeben (die Sitzung selbst laesst sich nicht befragen; fuer Tests). */
    private MediaMetadata metadata;
    private PlaybackState state;

    /** Befehle des Systems (Schnelleinstellungen, Sperrbildschirm, Kopfhoerer, Uhr); kommen auf dem Hauptfaden. */
    private final MediaSession.Callback callback = new MediaSession.Callback() {
        /**
         * Eine Taste fuer beides (Fernbedienung, Knopf am Kabel) wie der Knopf der Mitteilung. Android selbst fragt dafuer den Stand der Sitzung, und der
         * heisst beim Laden nicht "laeuft": die Pause kaeme als Abspielen an.
         */
        @Override
        public boolean onMediaButtonEvent(Intent intent) {
            KeyEvent e = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent.class);
            if (e == null || (e.getKeyCode() != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && e.getKeyCode() != KeyEvent.KEYCODE_HEADSETHOOK)) return super.onMediaButtonEvent(intent);
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) toggle();
            return true;
        }

        @Override
        public void onPlay() {
            if (visible) commands.play();
        }

        @Override
        public void onPause() {
            commands.pause();
        }

        @Override
        public void onSeekTo(long pos) {
            commands.seekTo(pos);
        }

        @Override
        public void onFastForward() {
            commands.seekBy(STEP_MS);
        }

        @Override
        public void onRewind() {
            commands.seekBy(-STEP_MS);
        }

        @Override
        public void onCustomAction(String action, Bundle extras) {
            if (REWIND.equals(action)) commands.seekBy(-STEP_MS);
            else if (FORWARD.equals(action)) commands.seekBy(STEP_MS);
        }
    };

    /** @param icon Symbol der Mitteilung in der Statusleiste (einfarbig); 0: keine Mitteilung, nur die Sitzung */
    NowPlaying(Activity activity, int icon, PlayerTexts texts, Commands commands) {
        this.activity = activity;
        this.commands = commands;
        this.texts = texts;
        this.icon = icon;
        notifications = (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
        broadcast = activity.getPackageName() + ".NOW_PLAYING";
        // Tippen auf die Steuerung: die App wieder nach vorn, wie sie ist (der Player oben); startet nichts Neues
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(activity.getPackageName());
        openApp = launch == null ? null : PendingIntent.getActivity(activity, 0, launch, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        session = new MediaSession(activity, "Jellycloud");
        if (openApp != null) session.setSessionActivity(openApp);
        if (Build.VERSION.SDK_INT < 26) setLegacyFlags(session);
        session.setCallback(callback);

        if (icon != 0) {
            // Knoepfe der Mitteilung (bis Android 12 zeigt die Steuerung diese, ab 13 die der Sitzung); nur diese App sendet hierher
            receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    String cmd = i.getStringExtra("cmd");
                    if (REWIND.equals(cmd)) commands.seekBy(-STEP_MS);
                    else if (FORWARD.equals(cmd)) commands.seekBy(STEP_MS);
                    else if (TOGGLE.equals(cmd)) toggle();
                }
            };
            ContextCompat.registerReceiver(activity, receiver, new IntentFilter(broadcast), ContextCompat.RECEIVER_NOT_EXPORTED);
        }
    }

    private void toggle() {
        if (wantsPlay) commands.pause();
        else if (visible) commands.play();
    }

    @SuppressWarnings("deprecation")
    private static void setLegacyFlags(MediaSession s) {
        // Ab Android 8 immer so; davor muss die Sitzung Medientasten (Kopfhoerer) und Steuerung ausdruecklich annehmen
        s.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
    }

    /** Ein neuer Eintrag (erster Plan, naechste Folge, anderer Teil): Titel und Laenge; das Bild des vorigen gilt nicht mehr. */
    void setItem(String id, String title, String artist, long durationMs) {
        if (released) return;
        if (!id.equals(itemId)) artwork = null;
        itemId = id;
        this.title = title;
        this.artist = artist;
        this.durationMs = Math.max(0L, durationMs);
        publishMetadata();
        if (!session.isActive()) session.setActive(true);
        publishState();
        publishNotification();
    }

    /** Das Bild fuer diesen Eintrag (kommt spaeter als der Eintrag); fuer einen anderen Eintrag verfaellt es. */
    void setArtwork(String id, Bitmap bitmap) {
        if (released || bitmap == null || !id.equals(itemId)) return;
        artwork = bitmap;
        publishMetadata();
        publishNotification();
    }

    /**
     * Stand der Wiedergabe (bei jeder Aenderung: Abspielen, Pause, Puffern, Sprung, Tempo, Laenge). Das System rechnet die Stelle aus Zeitpunkt und Tempo
     * selbst weiter; darum nur bei Aenderungen, nicht jede Sekunde.
     */
    void setPlayback(boolean wantsPlay, boolean playing, long positionMs, long durationMs, float speed) {
        if (released || !session.isActive()) return;
        boolean toggled = wantsPlay != this.wantsPlay;
        this.wantsPlay = wantsPlay;
        this.playing = playing;
        this.positionMs = Math.max(0L, positionMs);
        this.speed = speed;
        if (durationMs > 0 && durationMs != this.durationMs) {
            this.durationMs = durationMs;
            publishMetadata();
        }
        publishState();
        if (toggled) publishNotification();
    }

    /** Ist der Player zu sehen? Sonst kein Abspielen von aussen (er wartet angehalten auf sein Ende). */
    void setVisible(boolean visible) {
        if (released || this.visible == visible) return;
        this.visible = visible;
        if (!session.isActive()) return;
        publishState();
        publishNotification();
    }

    /** Player zu: Mitteilung weg, Sitzung beendet. Mehrfach aufrufbar. */
    void release() {
        if (released) return;
        released = true;
        if (icon != 0) notifications.cancel(NOTIFICATION_ID);
        if (receiver != null) {
            try {
                activity.unregisterReceiver(receiver);
            } catch (IllegalArgumentException ignored) {
                // schon abgemeldet
            }
            receiver = null;
        }
        session.setActive(false);
        session.release();
    }

    /** Fuer Tests: was das System zuletzt bekommen hat, und die Befehle, wie das System sie gibt. */
    MediaMetadata metadata() {
        return metadata;
    }

    PlaybackState state() {
        return state;
    }

    boolean active() {
        return !released && session.isActive();
    }

    MediaSession.Callback callback() {
        return callback;
    }

    private void publishMetadata() {
        MediaMetadata.Builder m = new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, artist);
        if (durationMs > 0) m.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs);
        if (artwork != null) {
            m.putBitmap(MediaMetadata.METADATA_KEY_ART, artwork);
            m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork);
        }
        metadata = m.build();
        session.setMetadata(metadata);
    }

    private void publishState() {
        long actions = PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND;
        if (visible || wantsPlay) actions |= PlaybackState.ACTION_PLAY_PAUSE;
        if (visible) actions |= PlaybackState.ACTION_PLAY;
        int now = playing ? PlaybackState.STATE_PLAYING : wantsPlay ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED;
        PlaybackState.Builder b = new PlaybackState.Builder()
            .setActions(actions)
            .setState(now, positionMs, playing ? speed : 0f, SystemClock.elapsedRealtime())
            // ±10 s: ab Android 13 stehen sie in der Steuerung links und rechts von Abspielen (dort zeigt sie keine Mitteilungsknoepfe mehr)
            .addCustomAction(new PlaybackState.CustomAction.Builder(REWIND, texts.rewind, R.drawable.jc_ic_replay).build())
            .addCustomAction(new PlaybackState.CustomAction.Builder(FORWARD, texts.forward, R.drawable.jc_ic_replay_forward).build());
        state = b.build();
        session.setPlaybackState(state);
    }

    private void publishNotification() {
        if (icon == 0 || released || notifications == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, texts.playback, NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            notifications.createNotificationChannel(channel);
        }
        Notification.Builder n = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(activity, CHANNEL) : new Notification.Builder(activity);
        n.setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(artist)
            .setLargeIcon(artwork)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setOngoing(wantsPlay);
        if (openApp != null) n.setContentIntent(openApp);
        List<Notification.Action> actions = new ArrayList<>();
        actions.add(action(R.drawable.jc_ic_replay, texts.rewind, REWIND, 1));
        if (wantsPlay) actions.add(action(R.drawable.jc_ic_pause, texts.pause, TOGGLE, 2));
        else if (visible) actions.add(action(R.drawable.jc_ic_play, texts.play, TOGGLE, 2));
        actions.add(action(R.drawable.jc_ic_replay_forward, texts.forward, FORWARD, 3));
        int[] compact = new int[actions.size()];
        for (int i = 0; i < actions.size(); i++) {
            n.addAction(actions.get(i));
            compact[i] = i;
        }
        n.setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(compact));
        notifications.notify(NOTIFICATION_ID, n.build());
    }

    private Notification.Action action(int drawable, String label, String cmd, int code) {
        Intent i = new Intent(broadcast).setPackage(activity.getPackageName()).putExtra("cmd", cmd);
        PendingIntent pi = PendingIntent.getBroadcast(activity, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(Icon.createWithResource(activity, drawable), label, pi).build();
    }
}
