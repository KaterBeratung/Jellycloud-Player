package dev.jellycloud.player.playback;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.core.graphics.Insets;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import java.util.List;
import java.util.Locale;

/**
 * Eigene Steuerung des Players im Stil der Jellycloud-Oberflaeche (wie der Player unter Windows, src/player/player.css "Liquid Glass"), statt der
 * Standardsteuerung von Media3:
 *  - oben: runder Glasknopf Zurueck, Titel, Folge und Tags, rechts eine Glas-Kapsel mit Tonspur, Untertiteln, "Qualitaet & Bildformat" und Tempo (bei
 *    mehreren Fassungen auch Version, bei einem Film aus mehreren Dateien auch Teile), ganz rechts die Lautstaerke (VolumeBar, nicht am Fernseher);
 *    nach einer Lautstaerketaste steht sie auch ohne die Steuerung da (Apple 151.260);
 *  - Mitte: grosser weisser Knopf Abspielen/Pause zwischen -10 s und +10 s (Laden: Ring im Knopf);
 *  - unten: "Naechste Folge" und die Zeitleiste (SeekBarView) mit gespielter und verbleibender Zeit.
 * Tippen blendet ein und aus; Doppeltippen links/rechts springt 10 s (weiteres Tippen auf derselben Seite zaehlt weiter). Beim Abspielen blendet die
 * Steuerung nach 3,5 s aus, bei Pause, beim Ziehen, mit offenem Menue und mit TalkBack bleibt sie. Ausgeblendet nimmt sie keine Knopfdruecke an,
 * inaktiv (Laden, "Naechste Folge") gar keine Eingaben.
 */
final class PlayerControls extends FrameLayout {
    interface Host {
        void onBack();

        void onAudio();

        void onSubtitles();

        /** Menue "Qualitaet & Bildformat". */
        void onPicture();

        void onSpeed();

        /** Geraeteliste (Uebertragen). */
        void onCast();

        /** Liste "Teile" (Film aus mehreren Dateien). */
        void onParts();

        /** Wahl der Fassung (mehrere Versionen eines Titels). */
        void onVersion();

        void onNext();

        /** Springt an die Stelle (ms) bzw. um delta (ms); `held`: Wiederholung einer gehaltenen Taste. */
        void onSeekTo(long positionMs);

        void onSeekBy(long deltaMs, boolean held);

        void onTogglePlay();

        /** OK bei ausgeblendeter Steuerung: drueckt "Intro ueberspringen", wenn der Knopf im Bild steht; sonst false. */
        boolean onSkip();

        /** Die Steuerung erscheint oder verschwindet (Knopf "Intro ueberspringen", Meldung und Untertitel ruecken mit). */
        void onChromeChanged(boolean shown);

        /** Herunterwischen (PullClose) darf beginnen: Handy oder Tablet, kein Menue offen, nicht beim Schliessen. */
        boolean canPull();

        /** Der Player haengt so weit (px) unter seiner Ruhelage. */
        void onPull(float pullPx);

        /** Losgelassen: schliessen oder mit dem Tempo des Fingers (px/s, nach unten positiv) zurueckfedern. */
        void onPullEnd(boolean closes, float velocityPx);
    }

    private static final long HIDE_MS = 3500L;
    private static final long STEP_MS = 10_000L;
    /** Kleinste Beruehrflaeche (dp) und Hoehe von Zurueck und Kapsel in der Leiste oben: beide gleich hoch. */
    private static final int TOUCH_DP = 48;
    private static final int BAR_DP = 52;
    /** Was der Titel ueber sein Mindestmass hinaus behaelt, solange die Lautstaerke noch kuerzer werden kann. */
    private static final int TITLE_EXTRA_DP = 96;
    /** So lange zaehlt weiteres Tippen auf derselben Seite nach einem Doppeltippen weiter. */
    private static final long STREAK_MS = 700L;
    /** So lange nach der letzten Lautstaerketaste bleibt die Leiste auch ohne die Steuerung stehen. */
    private static final long VOLUME_MS = 3000L;

    private final float d;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Host host;
    private final PlayerTexts texts;
    private final GestureDetector gestures;
    private final boolean talkback;
    private Player player;
    private long durationHint;

    private final FrameLayout chrome;
    private final View topScrim;
    private final View bottomScrim;
    private final LinearLayout top;
    private final LinearLayout center;
    private final LinearLayout bottom;
    final TextView titleView;
    final TextView subtitleView;
    final TagRowView tagRow;
    private final LinearLayout cluster;
    private final ImageView audioButton;
    private final ImageView subtitleButton;
    private final ImageView versionButton;
    private final ImageView partsButton;
    private final ImageView castButton;
    private final FrameLayout playButton;
    private final ImageView playIcon;
    private final ProgressBar playRing;
    private final ProgressBar freeRing;
    private final TextView nextChip;
    private final TextView timeLeft;
    private final TextView timeRight;
    final SeekBarView seekBar;
    private final SeekFeedback rewindFeedback;
    private final SeekFeedback forwardFeedback;

    private boolean active;
    private boolean shown;
    private boolean held; // Menue offen: nicht ausblenden
    /** Ziel gesammelter Spruenge, bevor der Player springt (die Zeitleiste zeigt es schon); -1: keins. */
    private long target = -1L;
    private long streakUntil;
    private int streakSide; // -1 links, 1 rechts
    private boolean streakTap;
    /** Lautstaerke oben rechts und ihr Platz in der Leiste oben; null am Fernseher und bei fester Lautstaerke. Sie liegt neben der Steuerung, nicht in ihr:
     *  so kann sie allein stehen. */
    private final VolumeBar volume;
    private final View volumeSlot;
    private boolean volumeOn; // sie ist zu sehen oder blendet gerade ein
    private boolean volumeHeld; // eine Lautstaerketaste ist noch keine 3 s her

    private final Runnable volumeDone = () -> {
        volumeHeld = false;
        if (!shown) fadeVolume(false);
    };
    private final Runnable hideLater = () -> {
        if (canAutoHide()) hide();
    };
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateTimes();
            if (volume != null) volume.refresh(true); // auch was am Kopfhoerer oder in den Schnelleinstellungen gestellt wird
            if (shown && active) handler.postDelayed(this, 250);
        }
    };

    PlayerControls(Context c, PlayerTexts texts, Host host) {
        super(c);
        this.host = host;
        this.texts = texts;
        d = c.getResources().getDisplayMetrics().density;
        AccessibilityManager am = (AccessibilityManager) c.getSystemService(Context.ACCESSIBILITY_SERVICE);
        talkback = am != null && am.isTouchExplorationEnabled();

        chrome = new FrameLayout(c);
        chrome.setAlpha(0f);
        chrome.setVisibility(INVISIBLE);
        addView(chrome, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Verlaeufe oben und unten, damit Schrift und Knoepfe auf hellem Bild lesbar bleiben (.top, .bar)
        topScrim = new View(c);
        topScrim.setBackground(Glass.scrim(GradientDrawable.Orientation.TOP_BOTTOM, 0.72f));
        chrome.addView(topScrim, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170), Gravity.TOP));
        bottomScrim = new View(c);
        bottomScrim.setBackground(Glass.scrim(GradientDrawable.Orientation.BOTTOM_TOP, 0.82f));
        chrome.addView(bottomScrim, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190), Gravity.BOTTOM));

        // ---- oben ----
        top = new LinearLayout(c);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = roundGlass(R.drawable.jc_ic_back, texts.back, BAR_DP, 26, v -> host.onBack());
        top.addView(back, new LinearLayout.LayoutParams(dp(BAR_DP), dp(BAR_DP)));

        LinearLayout info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        titleView = new TextView(c);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        titleView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setShadowLayer(12 * d, 0, 2 * d, 0x99000000);
        info.addView(titleView);
        subtitleView = new TextView(c);
        subtitleView.setTextColor(0xC7FFFFFF);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subtitleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subtitleView.setShadowLayer(10 * d, 0, 1 * d, 0x99000000);
        info.addView(subtitleView);
        tagRow = new TagRowView(c);
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagLp.topMargin = dp(6);
        info.addView(tagRow, tagLp);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoLp.leftMargin = dp(14);
        infoLp.rightMargin = dp(12);
        top.addView(info, infoLp);

        cluster = new LinearLayout(c);
        cluster.setOrientation(LinearLayout.HORIZONTAL);
        cluster.setGravity(Gravity.CENTER_VERTICAL);
        cluster.setBackground(Glass.surface(999 * d, d));
        cluster.setPadding(dp(4), dp((BAR_DP - TOUCH_DP) / 2f), dp(4), dp((BAR_DP - TOUCH_DP) / 2f));
        audioButton = clusterButton(R.drawable.jc_ic_audio, texts.audio, v -> host.onAudio());
        subtitleButton = clusterButton(R.drawable.jc_ic_subtitles, texts.subtitles, v -> host.onSubtitles());
        // Fassung und Teile nur, wenn es sie gibt (Reihenfolge wie bei Apple: Version vor "Qualitaet & Bildformat", Teile danach)
        versionButton = clusterButton(R.drawable.jc_ic_version, texts.version, v -> host.onVersion());
        versionButton.setVisibility(GONE);
        partsButton = clusterButton(R.drawable.jc_ic_parts, texts.parts, v -> host.onParts());
        partsButton.setVisibility(GONE);
        cluster.addView(audioButton);
        cluster.addView(subtitleButton);
        cluster.addView(versionButton);
        cluster.addView(clusterButton(R.drawable.jc_ic_picture, texts.picture, v -> host.onPicture()));
        cluster.addView(partsButton);
        cluster.addView(clusterButton(R.drawable.jc_ic_speed, texts.speed, v -> host.onSpeed()));
        // Uebertragen: immer das letzte Zeichen, nur wenn die Huelle es anbietet
        castButton = clusterButton(R.drawable.jc_ic_cast, null, v -> host.onCast());
        castButton.setVisibility(GONE);
        cluster.addView(castButton);
        top.addView(cluster, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (VolumeBar.available(c)) {
            volumeSlot = new View(c);
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(dp(VolumeBar.WIDTH_DP), dp(BAR_DP));
            slot.leftMargin = dp(10);
            top.addView(volumeSlot, slot);
            volume = new VolumeBar(c, texts, new VolumeBar.Listener() {
                @Override
                public void onDrag(boolean dragging) {
                    if (dragging) {
                        handler.removeCallbacks(hideLater);
                        handler.removeCallbacks(volumeDone);
                    } else {
                        if (volumeHeld) holdVolume();
                        poke();
                    }
                }

                @Override
                public void onUse() {
                    if (volumeHeld) holdVolume();
                    poke();
                }
            });
            volume.setAlpha(0f);
            volume.setVisibility(INVISIBLE);
        } else {
            volumeSlot = null;
            volume = null;
        }
        chrome.addView(top, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // ---- Mitte ----
        center = new LinearLayout(c);
        center.setOrientation(LinearLayout.HORIZONTAL);
        center.setGravity(Gravity.CENTER);
        center.addView(stepButton(false), new LinearLayout.LayoutParams(dp(60), dp(60)));
        playButton = new FrameLayout(c);
        playButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000), Glass.light(999 * d), null));
        playButton.setElevation(10 * d);
        playButton.setClickable(true);
        playButton.setFocusable(true);
        playButton.setOnClickListener(v -> {
            host.onTogglePlay();
            poke();
        });
        pressScale(playButton);
        playIcon = new ImageView(c);
        playIcon.setImageResource(R.drawable.jc_ic_pause);
        playIcon.setColorFilter(0xFF111111);
        playButton.addView(playIcon, new LayoutParams(dp(38), dp(38), Gravity.CENTER));
        playRing = new ProgressBar(c);
        playRing.setIndeterminateTintList(ColorStateList.valueOf(0xFF111111));
        playRing.setVisibility(GONE);
        playButton.addView(playRing, new LayoutParams(dp(40), dp(40), Gravity.CENTER));
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(dp(78), dp(78));
        playLp.leftMargin = dp(44);
        playLp.rightMargin = dp(44);
        center.addView(playButton, playLp);
        center.addView(stepButton(true), new LinearLayout.LayoutParams(dp(60), dp(60)));
        chrome.addView(center, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // ---- unten ----
        bottom = new LinearLayout(c);
        bottom.setOrientation(LinearLayout.VERTICAL);
        nextChip = new TextView(c);
        nextChip.setText(texts.next);
        nextChip.setTextColor(Color.WHITE);
        nextChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        nextChip.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        nextChip.setGravity(Gravity.CENTER_VERTICAL);
        nextChip.setMinHeight(dp(TOUCH_DP));
        nextChip.setPadding(dp(16), 0, dp(18), 0);
        nextChip.setCompoundDrawablePadding(dp(6));
        android.graphics.drawable.Drawable ni = c.getDrawable(R.drawable.jc_ic_next);
        if (ni != null) ni.setBounds(0, 0, dp(20), dp(20));
        nextChip.setCompoundDrawablesRelative(ni, null, null, null);
        nextChip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), Glass.surface(999 * d, d), null));
        nextChip.setClickable(true);
        nextChip.setFocusable(true);
        nextChip.setOnClickListener(v -> host.onNext());
        pressScale(nextChip);
        nextChip.setVisibility(GONE);
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nextLp.gravity = Gravity.END;
        nextLp.bottomMargin = dp(4);
        bottom.addView(nextChip, nextLp);

        LinearLayout seekRow = new LinearLayout(c);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        timeLeft = timeLabel(Gravity.START);
        timeRight = timeLabel(Gravity.END);
        seekBar = new SeekBarView(c);
        seekBar.setContentDescription(texts.timeline);
        seekBar.setListener(new SeekBarView.Listener() {
            @Override
            public void onScrubStart(long positionMs) {
                handler.removeCallbacks(hideLater);
                center.animate().alpha(0f).setDuration(160).start();
                showTimes(positionMs, duration());
            }

            @Override
            public void onScrub(long positionMs) {
                showTimes(positionMs, duration());
            }

            @Override
            public void onScrubEnd(long positionMs, boolean cancelled) {
                center.animate().alpha(1f).setDuration(200).start();
                if (!cancelled) host.onSeekTo(positionMs);
                poke();
            }

            @Override
            public void onStep(boolean forward, boolean held) {
                host.onSeekBy(forward ? STEP_MS : -STEP_MS, held);
                poke();
            }

            @Override
            public void onToggle() {
                host.onTogglePlay();
                poke();
            }
        });
        seekRow.addView(timeLeft, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        seekRow.addView(seekBar, new LinearLayout.LayoutParams(0, dp(TOUCH_DP), 1f));
        seekRow.addView(timeRight, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bottom.addView(seekRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        chrome.addView(bottom, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        // Der Knopf mit dem Fokus waechst (focusLift), der grosse wirft einen Schatten: ihre Zeilen schneiden das nicht an ihrem Rand ab
        for (ViewGroup row : new ViewGroup[] { chrome, top, info, cluster, center, bottom }) {
            row.setClipChildren(false);
            row.setClipToPadding(false);
        }
        // "Naechste Folge" kommt erst mit dem Plan: der untere Teil waechst, und was darueber steht (Intro ueberspringen, Untertitel), rueckt mit
        bottom.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (shown && b - t != ob - ot) handler.post(() -> {
                if (shown) host.onChromeChanged(true);
            });
        });

        if (volume != null) addView(volume, new LayoutParams(dp(VolumeBar.WIDTH_DP), dp(BAR_DP))); // ueber der Steuerung, an ihrem Platz (onLayout)

        // Laden ohne Steuerung: weisser Ring mitten im Bild (mit Steuerung dreht er sich im Knopf)
        freeRing = new ProgressBar(c);
        freeRing.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        freeRing.setVisibility(GONE);
        addView(freeRing, new LayoutParams(dp(44), dp(44), Gravity.CENTER));

        rewindFeedback = new SeekFeedback(c, false);
        forwardFeedback = new SeekFeedback(c, true);
        addView(rewindFeedback, new LayoutParams(dp(104), dp(104), Gravity.CENTER_VERTICAL | Gravity.START));
        addView(forwardFeedback, new LayoutParams(dp(104), dp(104), Gravity.CENTER_VERTICAL | Gravity.END));

        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                // Nach einem Doppeltippen zaehlt jedes weitere Tippen auf derselben Seite sofort weiter
                int side = sideOf(e.getX());
                streakTap = side != 0 && side == streakSide && android.os.SystemClock.uptimeMillis() < streakUntil;
                if (streakTap) step(side, false);
                return streakTap;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (streakTap) {
                    streakTap = false;
                    return true;
                }
                toggle();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                int side = sideOf(e.getX());
                if (side == 0) {
                    toggle();
                    return true;
                }
                step(side, false);
                return true;
            }
        });
    }

    // ---------- Aufbau ----------

    private int dp(float v) {
        return Math.round(v * d);
    }

    private ImageView roundGlass(int icon, String label, int sizeDp, int iconDp, View.OnClickListener onClick) {
        ImageView b = new ImageView(getContext());
        b.setImageResource(icon);
        b.setContentDescription(label);
        int pad = dp((sizeDp - iconDp) / 2f);
        b.setPadding(pad, pad, pad, pad);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), Glass.surface(999 * d, d), null));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        pressScale(b);
        return b;
    }

    private ImageView clusterButton(int icon, String label, View.OnClickListener onClick) {
        ImageView b = new ImageView(getContext());
        b.setImageResource(icon);
        b.setContentDescription(label);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, mask));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(v -> {
            onClick.onClick(v);
            poke();
        });
        focusLift(b);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(TOUCH_DP), dp(TOUCH_DP)));
        return b;
    }

    /**
     * -10 s bzw. +10 s: Glaskreis mit Pfeil im Kreis und der Zahl darin. Je Sprung dreht der Pfeil einmal in Pfeilrichtung, die Zahl bleibt
     * stehen (JumpTurn, wie die Apple-App); ohne Animationen des Systems blendet er nur kurz ab.
     */
    private View stepButton(boolean forward) {
        FrameLayout f = new FrameLayout(getContext());
        f.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), Glass.surface(999 * d, d), null));
        f.setClickable(true);
        f.setFocusable(true);
        f.setContentDescription(forward ? texts.forward : texts.rewind);
        ImageView arrow = new ImageView(getContext());
        arrow.setImageResource(forward ? R.drawable.jc_ic_replay_forward : R.drawable.jc_ic_replay);
        JumpTurn turn = new JumpTurn();
        Runnable undim = () -> arrow.setAlpha(1f);
        f.setOnClickListener(v -> {
            host.onSeekBy(forward ? STEP_MS : -STEP_MS, false);
            if (animationsOff(getContext())) {
                arrow.removeCallbacks(undim);
                arrow.setAlpha(JumpTurn.DIM_ALPHA);
                arrow.postDelayed(undim, JumpTurn.DIM_MS);
            } else {
                arrow.animate().rotation(turn.next(forward)).setDuration(JumpTurn.TURN_MS).setInterpolator(new DecelerateInterpolator(2f)).start();
            }
            poke();
        });
        pressScale(f);
        f.addView(arrow, new LayoutParams(dp(34), dp(34), Gravity.CENTER));
        TextView n = new TextView(getContext());
        n.setText("10");
        n.setTextColor(Color.WHITE);
        n.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9); // Teil des Zeichens: mit grosser Schrift laege die Zahl auf dem Pfeil
        n.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        n.setGravity(Gravity.CENTER);
        n.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams nl = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        f.addView(n, nl);
        return f;
    }

    private TextView timeLabel(int gravity) {
        TextView t = new TextView(getContext());
        t.setTextColor(0xE6FFFFFF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setFontFeatureSettings("tnum");
        t.setGravity(gravity | Gravity.CENTER_VERTICAL);
        t.setMinWidth(dp(54));
        t.setShadowLayer(8 * d, 0, 1 * d, 0x99000000);
        return t;
    }

    /**
     * Fokus mit der Fernbedienung (Android TV): der Knopf wird groesser und heller (die Hervorhebung des RippleDrawable kommt dazu), wie die Karten der
     * TV-Ansicht. Alle Knoepfe der Steuerung bekommen das (pressScale ruft es mit auf).
     */
    private static void focusLift(View v) {
        v.setOnFocusChangeListener((view, focused) -> {
            view.animate().scaleX(focused ? 1.14f : 1f).scaleY(focused ? 1.14f : 1f).setDuration(160).start();
            view.setAlpha(1f);
        });
    }

    /** Hat das System die Animationen abgeschaltet ("Animationen entfernen", Dauer-Skala 0)? Dann springt jede Animation ans Ende. */
    static boolean animationsOff(Context c) {
        return Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
    }

    /** Druck wie unter Windows (--press-scale): kurz kleiner, beim Loslassen weich zurueck. */
    private static void pressScale(View v) {
        focusLift(v);
        v.setOnTouchListener((view, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) view.animate().scaleX(1f).scaleY(1f).setDuration(180).start();
            return false;
        });
    }

    // ---------- Inhalt ----------

    void setAccent(int accent) {
        seekBar.setAccent(accent);
    }

    void setTitle(String title, String subtitle) {
        titleView.setText(title);
        subtitleView.setText(subtitle);
        subtitleView.setVisibility(subtitle == null || subtitle.isEmpty() ? GONE : VISIBLE);
    }

    void setTrackButtons(boolean audio, boolean subtitles) {
        audioButton.setVisibility(audio ? VISIBLE : GONE);
        subtitleButton.setVisibility(subtitles ? VISIBLE : GONE);
    }

    /** Knoepfe "Version" (mehrere Fassungen) und "Teile" (Film aus mehreren Dateien). */
    void setItemButtons(boolean versions, boolean parts) {
        versionButton.setVisibility(versions ? VISIBLE : GONE);
        partsButton.setVisibility(parts ? VISIBLE : GONE);
    }

    /** Symbol zum Uebertragen; null: gibt es hier nicht. */
    void setCast(CastView v) {
        castButton.setVisibility(v == null ? GONE : VISIBLE);
        if (v == null) return;
        castButton.setContentDescription(v.label);
        boolean connecting = v.phase == CastView.CONNECTING;
        if (Integer.valueOf(v.phase).equals(castButton.getTag())) return;
        castButton.setTag(v.phase);
        castButton.setImageResource(connecting ? R.drawable.jc_cast_connecting : v.phase == CastView.CONNECTED ? R.drawable.jc_ic_cast_on : R.drawable.jc_ic_cast);
        // Ohne Animationen des Systems laufen die Wellen nicht: das Zeichen steht dann blasser da
        castButton.setImageAlpha(connecting && animationsOff(getContext()) ? 0x80 : 0xFF);
        if (connecting && !animationsOff(getContext())) ((android.graphics.drawable.Animatable) castButton.getDrawable()).start();
    }

    void setNextAvailable(boolean available) {
        nextChip.setVisibility(available ? VISIBLE : GONE);
    }

    void setDurationHint(long ms) {
        durationHint = ms;
    }

    void setSegments(List<long[]> segments) {
        seekBar.setSegments(segments);
    }

    void bind(Player p) {
        if (player != null) player.removeListener(playerListener);
        player = p;
        if (p != null) p.addListener(playerListener);
        updatePlayState();
        updateTimes();
    }

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onEvents(Player p, Player.Events events) {
            if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)) {
                updatePlayState();
                if (shown) {
                    if (canAutoHide()) scheduleHide();
                    else handler.removeCallbacks(hideLater);
                }
            }
            if (events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_TIMELINE_CHANGED)) updateTimes();
        }
    };

    /** Steht der Film? Pause oder ein Anruf, der den Ton gerade hat (danach geht es von selbst weiter); Laden zaehlt nicht dazu: da will er spielen. */
    static boolean paused(Player p) {
        return !p.getPlayWhenReady() || p.getPlaybackSuppressionReason() != Player.PLAYBACK_SUPPRESSION_REASON_NONE;
    }

    private void updatePlayState() {
        int state = player == null ? Player.STATE_IDLE : player.getPlaybackState();
        boolean playing = player != null && !paused(player) && state != Player.STATE_ENDED;
        // Ohne Quelle (IDLE) steht der Player hier nur, wenn er nach einem Netzfehler gleich neu ansetzt: auch das ist Laden
        boolean buffering = active && playing && (state == Player.STATE_BUFFERING || state == Player.STATE_IDLE);
        playIcon.setImageResource(playing ? R.drawable.jc_ic_pause : R.drawable.jc_ic_play);
        playButton.setContentDescription(playing ? texts.pause : texts.play);
        playIcon.setVisibility(buffering ? INVISIBLE : VISIBLE);
        playRing.setVisibility(buffering ? VISIBLE : GONE);
        freeRing.setVisibility(buffering && !shown ? VISIBLE : GONE);
    }

    private long duration() {
        long dur = player == null ? C.TIME_UNSET : player.getDuration();
        return dur == C.TIME_UNSET || dur <= 0 ? durationHint : dur;
    }

    /** Ziel gesammelter Spruenge (PlayerActivity.seekBy): Zeit und Knopf stehen gleich dort; -1, sobald gesprungen ist. */
    void setTarget(long positionMs) {
        if (target == positionMs) return;
        target = positionMs;
        updateTimes();
    }

    private void updateTimes() {
        if (player == null) return;
        long dur = duration();
        long pos = target >= 0 ? target : Math.max(0, player.getCurrentPosition());
        if (!seekBar.isScrubbing()) {
            seekBar.setTimes(pos, player.getBufferedPosition(), dur);
            showTimes(pos, dur);
        }
    }

    private void showTimes(long pos, long dur) {
        timeLeft.setText(clock(pos));
        timeRight.setText(dur > 0 ? "-" + clock(Math.max(0, dur - pos)) : "");
    }

    static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long sec = s % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) : String.format(Locale.ROOT, "%d:%02d", m, sec);
    }

    // ---------- Ein- und Ausblenden ----------

    /** Aktiv: die Steuerung kann erscheinen; inaktiv (Laden, "Naechste Folge"): sofort weg, keine Eingaben. */
    void setActive(boolean on) {
        if (active == on) return;
        active = on;
        if (!on) {
            seekBar.cancelScrub();
            if (volume != null) volume.cancelDrag();
            hideNow();
            rewindFeedback.clear();
            forwardFeedback.clear();
            // Ein laufender Wisch bekommt kein Loslassen mehr (Laden, "Naechste Folge"): der Player federt zurueck
            if (pulling) {
                pulling = false;
                host.onPullEnd(false, 0f);
            }
            pullDecided = true;
        }
        updatePlayState();
    }

    boolean isChromeShown() {
        return shown;
    }

    /** Menue offen: die Steuerung bleibt stehen; danach laeuft die Frist neu. */
    void hold(boolean on) {
        held = on;
        if (on) handler.removeCallbacks(hideLater);
        else poke();
    }

    void show() {
        if (!active) return;
        handler.removeCallbacks(tick);
        handler.post(tick);
        if (!shown) {
            shown = true;
            boolean kept = chrome.hasFocus(); // vor dem Einblenden gefragt: danach hat ihn schon der erste Knopf ("Zurueck"), Android gibt ihn von selbst
            chrome.animate().cancel();
            chrome.setVisibility(VISIBLE);
            chrome.animate().alpha(1f).setDuration(220).setInterpolator(new DecelerateInterpolator()).start();
            top.setTranslationY(-dp(10));
            top.animate().translationY(0f).setDuration(260).setInterpolator(new DecelerateInterpolator(2f)).start();
            bottom.setTranslationY(dp(12));
            bottom.animate().translationY(0f).setDuration(260).setInterpolator(new DecelerateInterpolator(2f)).start();
            if (volume != null && !volumeOn) { // steht sie schon allein da, bleibt sie, wie sie ist
                volume.refresh(false);
                volume.setTranslationY(-dp(10));
                fadeVolume(true);
            }
            updatePlayState();
            host.onChromeChanged(true);
            // Fernbedienung (kein Touch-Modus, z. B. Android TV): der Fokus steht gleich auf Abspielen/Pause, damit OK sofort wirkt
            if (!isInTouchMode() && !kept) playButton.requestFocus();
        }
        poke();
    }

    void hide() {
        if (!shown) return;
        shown = false; // ab jetzt nimmt die Steuerung keine Knopfdruecke mehr an (onInterceptTouchEvent)
        handler.removeCallbacks(hideLater);
        handler.removeCallbacks(tick);
        chrome.animate().cancel();
        chrome.animate().alpha(0f).setDuration(240).withEndAction(() -> {
            if (!shown) chrome.setVisibility(INVISIBLE);
        }).start();
        top.animate().translationY(-dp(10)).setDuration(240).start();
        bottom.animate().translationY(dp(12)).setDuration(240).start();
        if (volume != null && !volumeHeld) {
            fadeVolume(false);
            volume.animate().translationY(-dp(10));
        }
        updatePlayState();
        host.onChromeChanged(false);
    }

    private void hideNow() {
        boolean was = shown;
        shown = false;
        handler.removeCallbacks(hideLater);
        handler.removeCallbacks(tick);
        chrome.animate().cancel();
        chrome.setAlpha(0f);
        chrome.setVisibility(INVISIBLE);
        if (volume != null) {
            handler.removeCallbacks(volumeDone);
            volumeHeld = false;
            volumeOn = false;
            volume.animate().cancel();
            volume.setAlpha(0f);
            volume.setVisibility(INVISIBLE);
        }
        if (was) host.onChromeChanged(false);
    }

    // ---------- Lautstaerke ----------

    private void fadeVolume(boolean on) {
        volumeOn = on;
        volume.animate().cancel();
        if (on) {
            volume.setVisibility(VISIBLE);
            volume.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(new DecelerateInterpolator());
        } else {
            volume.animate().alpha(0f).setDuration(240).withEndAction(() -> {
                if (!volumeOn) volume.setVisibility(INVISIBLE);
            });
        }
    }

    private void holdVolume() {
        handler.removeCallbacks(volumeDone);
        if (!volume.isDragging()) handler.postDelayed(volumeDone, VOLUME_MS);
    }

    /**
     * Lautstaerketaste (lauter, leiser, stumm): stellt die Medien und zeigt die eigene Leiste statt der Anzeige des Systems. Ist die Steuerung aus, erscheint
     * nur die Leiste. false, wenn es sie hier nicht gibt (Fernseher, feste Lautstaerke) oder der Player nichts annimmt (Laden, "Naechste Folge"): dann
     * gehoert die Taste dem System.
     */
    boolean volumeKey(int keyCode, int repeat) {
        if (!active || volume == null) return false;
        if (keyCode == KeyEvent.KEYCODE_VOLUME_MUTE && repeat > 0) return true;
        volumeHeld = true;
        if (!volumeOn) {
            volume.refresh(false);
            volume.setTranslationY(0f); // ohne Steuerung blendet sie an ihrem Platz ein
            fadeVolume(true);
        }
        volume.step(keyCode);
        holdVolume();
        return true;
    }

    void toggle() {
        if (shown) hide();
        else show();
    }

    /** Fernbedienung: der Fokus geht auf Abspielen/Pause (im Touch-Modus ohne Wirkung). */
    void focusPlay() {
        playButton.requestFocus();
    }

    /** Eine Bedienung: die Frist bis zum Ausblenden beginnt neu. */
    void poke() {
        handler.removeCallbacks(hideLater);
        if (canAutoHide()) scheduleHide();
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideLater);
        handler.postDelayed(hideLater, HIDE_MS);
    }

    private boolean canAutoHide() {
        return shown && active && !held && !talkback && !seekBar.isScrubbing() && (volume == null || !volume.isDragging()) && player != null && !paused(player)
            && player.getPlaybackState() != Player.STATE_ENDED;
    }

    // ---------- Spulen per Doppeltippen ----------

    /** Linkes Drittel zurueck, rechtes Drittel vor, Mitte: kein Spulen. */
    private int sideOf(float x) {
        float w = getWidth();
        if (w <= 0) return 0;
        return x < w * 0.38f ? -1 : x > w * 0.62f ? 1 : 0;
    }

    private void step(int side, boolean held) {
        if (!active || player == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        boolean continuing = side == streakSide && now < streakUntil;
        streakSide = side;
        streakUntil = now + STREAK_MS;
        host.onSeekBy(side * STEP_MS, held);
        SeekFeedback f = side < 0 ? rewindFeedback : forwardFeedback;
        (side < 0 ? forwardFeedback : rewindFeedback).clear();
        f.bump(continuing, texts);
        if (shown) poke();
    }

    // ---------- Eingaben ----------

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!active) return false; // Laden, "Naechste Folge": nichts annehmen
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        // Ausgeblendet (auch waehrend des Ausblendens) bekommt kein Knopf den Druck: Tippen blendet ein, Doppeltippen spult. Nur die Lautstaerke, die nach einer
        // Taste allein steht, laesst sich ziehen.
        if (!shown) return !(volumeOn && ev.getX() >= volume.getLeft() && ev.getX() < volume.getRight() && ev.getY() >= volume.getTop() && ev.getY() < volume.getBottom());
        // Eingeblendet: ein Wisch nach unten, der auf einem Knopf beginnt, gehoert dem Wisch (wie bei Apple); der Knopf bekommt dann CANCEL
        return trackPull(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (trackPull(ev)) return true;
        gestures.onTouchEvent(ev);
        return true;
    }

    // ---------- Herunterwischen (PullClose) ----------

    private boolean pullDecided;
    private boolean pulling;
    private float pullDownX;
    private float pullDownY;
    private float pullStartY;
    private long pullDownTime = -1L;
    private android.view.VelocityTracker pullVelocity;

    /**
     * Verfolgt einen Wisch nach unten auf der Steuerung, auch wenn er auf einem Knopf beginnt (onInterceptTouchEvent); die Zeitleiste behaelt ihren
     * Finger (sie verbietet das Abfangen). Gemessen am Bildschirm (getRawY), nicht an der Ansicht: die haengt beim Ziehen selbst am Finger. Wahr, solange
     * der Wisch den Finger hat; Tippen, Doppeltippen und Knoepfe bekommen ihn dann nicht mehr.
     */
    private boolean trackPull(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Derselbe Druck kommt erst ueber onInterceptTouchEvent und, wenn kein Knopf ihn nimmt, noch einmal ueber onTouchEvent
                if (ev.getDownTime() == pullDownTime) return false;
                pullDownTime = ev.getDownTime();
                pullDecided = false;
                pulling = false;
                pullDownX = ev.getRawX();
                pullDownY = ev.getRawY();
                if (pullVelocity != null) pullVelocity.clear();
                else pullVelocity = android.view.VelocityTracker.obtain();
                addPullMovement(ev);
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                // Ein zweiter Finger vor der Entscheidung: kein Wisch
                if (!pullDecided) pullDecided = true;
                return pulling;
            case MotionEvent.ACTION_MOVE: {
                addPullMovement(ev);
                if (!pullDecided) {
                    float dx = ev.getRawX() - pullDownX;
                    float dy = ev.getRawY() - pullDownY;
                    if (Math.hypot(dx, dy) < PullClose.MINIMUM_DISTANCE * d) return false;
                    pullDecided = true;
                    pulling = PullClose.begins(dx, dy) && host.canPull();
                    if (!pulling) return false;
                    // Gezaehlt wird ab hier, damit nichts springt; Tippen und Doppeltippen verfallen
                    pullStartY = ev.getRawY();
                    MotionEvent cancel = MotionEvent.obtain(ev);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    gestures.onTouchEvent(cancel);
                    cancel.recycle();
                    handler.removeCallbacks(hideLater);
                }
                if (!pulling) return false;
                host.onPull(Math.max(0f, ev.getRawY() - pullStartY));
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!pulling) return false;
                pulling = false;
                boolean up = ev.getActionMasked() == MotionEvent.ACTION_UP;
                addPullMovement(ev);
                pullVelocity.computeCurrentVelocity(1000);
                float velocityPx = up ? pullVelocity.getYVelocity() : 0f;
                float travelled = ev.getRawY() - pullStartY;
                host.onPullEnd(up && PullClose.closes(travelled / d, velocityPx / d), velocityPx);
                if (shown) poke();
                return true;
            }
            default:
                return pulling;
        }
    }

    /** Bewegung in Bildschirmkoordinaten fuer das Tempo (die Ansicht selbst bewegt sich mit). */
    private void addPullMovement(MotionEvent ev) {
        if (pullVelocity == null) return;
        MotionEvent raw = MotionEvent.obtain(ev);
        raw.setLocation(ev.getRawX(), ev.getRawY());
        pullVelocity.addMovement(raw);
        raw.recycle();
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    /** Gehaltene Taste: jede vierte Wiederholung zaehlt als Sprung (alle 0,2 s 10 s weiter), sonst waere der Film in Sekunden durch. */
    static boolean counts(KeyEvent e) {
        return e.getRepeatCount() % 4 == 0;
    }

    /** Tasten (Tastatur, Fernbedienung, Kopfhoerer): Medientasten immer; Leertaste/OK und Pfeile links/rechts, solange die Steuerung aus ist. */
    boolean handleKey(KeyEvent e) {
        if (!active || e.getAction() != KeyEvent.ACTION_DOWN) return false;
        boolean first = e.getRepeatCount() == 0; // gehalten schaltet nichts hin und her
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (!first) return true;
                if (e.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY && player != null && !paused(player)) return true;
                if (e.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PAUSE && player != null && paused(player)) return true;
                host.onTogglePlay();
                show();
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (counts(e)) step(e.getKeyCode() == KeyEvent.KEYCODE_MEDIA_REWIND ? -1 : 1, !first);
                return true;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                if (first && nextChip.getVisibility() == VISIBLE) host.onNext();
                return true;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                if (first) host.onBack();
                return true;
            case KeyEvent.KEYCODE_SPACE:
                if (shown && findFocus() != null) return false;
                if (first) {
                    host.onTogglePlay();
                    show();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (shown) return false; // der fokussierte Knopf
                if (first && !host.onSkip()) {
                    show();
                    playButton.requestFocus();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (shown) {
                    poke();
                    return false;
                }
                if (counts(e)) step(e.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1, !first);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (!shown) {
                    show();
                    playButton.requestFocus();
                    return true;
                }
                poke();
                return false;
            default:
                return false;
        }
    }

    /**
     * Schmales Fenster (geteilter Bildschirm) mit allen Knoepfen: sie ruecken zusammen, sonst waere die Kapsel rechts abgeschnitten und vom Titel kaum etwas
     * zu sehen. Ueberall sonst ist jeder so breit wie seine Beruehrflaeche.
     */
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int count = 0;
        for (int i = 0; i < cluster.getChildCount(); i++) if (cluster.getChildAt(i).getVisibility() != GONE) count++;
        int free = MeasureSpec.getSize(widthSpec) - top.getPaddingLeft() - top.getPaddingRight() - dp(BAR_DP + 14 + 72 + 12 + 8);
        // Die Lautstaerke gibt zuerst nach: ihre Bahn wird kuerzer, bevor die Knoepfe zusammenruecken oder vom Titel fast nichts bleibt
        if (volume != null) {
            int slot = Math.max(dp(VolumeBar.MIN_WIDTH_DP), Math.min(dp(VolumeBar.WIDTH_DP), free - dp(10 + TITLE_EXTRA_DP) - count * dp(TOUCH_DP)));
            volumeSlot.getLayoutParams().width = slot;
            free -= slot + dp(10);
        }
        int width = Math.max(dp(34), Math.min(dp(TOUCH_DP), free / Math.max(1, count)));
        int side = (width - dp(24)) / 2; // das Zeichen selbst bleibt 24 gross
        for (int i = 0; i < cluster.getChildCount(); i++) {
            View b = cluster.getChildAt(i);
            if (b.getLayoutParams().width == width) continue;
            b.getLayoutParams().width = width;
            b.setPadding(side, dp(12), side, dp(12));
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    /** Die Lautstaerke liegt genau auf ihrem Platz in der Leiste oben. */
    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (volume == null) return;
        int x = this.top.getLeft() + volumeSlot.getLeft();
        int y = this.top.getTop() + volumeSlot.getTop();
        int w = volumeSlot.getWidth();
        int h = volumeSlot.getHeight();
        volume.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        volume.layout(x, y, x + w, y + h);
    }

    /** Abstaende fuer Kerbe und Systemleisten. */
    void applyInsets(Insets i) {
        top.setPadding(dp(16) + i.left, dp(12) + i.top, dp(16) + i.right, dp(12));
        bottom.setPadding(dp(20) + i.left, 0, dp(20) + i.right, dp(12) + i.bottom);
        LayoutParams rl = (LayoutParams) rewindFeedback.getLayoutParams();
        rl.leftMargin = dp(40) + i.left;
        rewindFeedback.setLayoutParams(rl);
        LayoutParams fl = (LayoutParams) forwardFeedback.getLayoutParams();
        fl.rightMargin = dp(40) + i.right;
        forwardFeedback.setLayoutParams(fl);
    }

    /** Hoehe der Leiste oben (die Meldung rueckt darunter) und Abstand des Menues von oben. */
    int topHeight() {
        return top.getHeight();
    }

    /** Hoehe des unteren Teils (Knopf "Intro ueberspringen" und Untertitel ruecken darueber). */
    int bottomHeight() {
        return bottom.getHeight();
    }

    /** Rechter Rand der Kapsel (das Menue schliesst buendig ab). */
    int clusterEndInset() {
        return Math.max(0, getWidth() - (top.getLeft() + cluster.getRight()));
    }

    void release() {
        handler.removeCallbacksAndMessages(null);
        if (player != null) player.removeListener(playerListener);
        player = null;
        pulling = false;
        if (pullVelocity != null) {
            pullVelocity.recycle();
            pullVelocity = null;
        }
    }

    /** Rueckmeldung beim Spulen per Doppeltippen: Glaskreis mit Pfeil und der Summe der Sprunge ("20 s"), blendet nach kurzer Zeit aus. */
    private static final class SeekFeedback extends LinearLayout {
        private final ImageView arrow;
        private final TextView label;
        private final boolean forward;
        private final Handler h = new Handler(Looper.getMainLooper());
        private int total;
        private final Runnable fade = () -> animate().alpha(0f).setDuration(260).withEndAction(() -> {
            setVisibility(GONE);
            total = 0;
        }).start();

        SeekFeedback(Context c, boolean forward) {
            super(c);
            this.forward = forward;
            float d = c.getResources().getDisplayMetrics().density;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            setBackground(Glass.surface(999 * d, d));
            setVisibility(GONE);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            arrow = new ImageView(c);
            arrow.setImageResource(forward ? R.drawable.jc_ic_replay_forward : R.drawable.jc_ic_replay);
            addView(arrow, new LayoutParams(Math.round(30 * d), Math.round(30 * d)));
            label = new TextView(c);
            label.setTextColor(Color.WHITE);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            label.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            label.setFontFeatureSettings("tnum");
            addView(label, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)); // ohne Angabe so breit wie der Kreis: die Zahl stand links
        }

        void bump(boolean continuing, PlayerTexts texts) {
            total = continuing && getVisibility() == VISIBLE ? total + 10 : 10;
            label.setText((forward ? "+" : "−") + texts.seconds(total));
            h.removeCallbacks(fade);
            animate().cancel();
            if (getVisibility() != VISIBLE) {
                setAlpha(0f);
                setScaleX(0.85f);
                setScaleY(0.85f);
                setVisibility(VISIBLE);
            }
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).start();
            arrow.setRotation(0f);
            arrow.animate().rotation(forward ? 40f : -40f).setDuration(120).withEndAction(() -> arrow.animate().rotation(0f).setDuration(160).start()).start();
            h.postDelayed(fade, 650);
        }

        void clear() {
            h.removeCallbacks(fade);
            animate().cancel();
            setVisibility(GONE);
            total = 0;
        }
    }
}
