package dev.jellycloud.player.playback;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;

/**
 * Lautstaerke oben rechts, wie in der Apple-App (PlayerVolume): Glaskapsel mit Leiste und Lautsprecher, gestellt wird die Lautstaerke der Medien. Mit ihr
 * ersetzen die Lautstaerketasten im Player die Anzeige des Systems (PlayerControls.volumeKey). Bei einer Taste gleitet die Fuellung wie in Apple Music
 * (kritisch gedaempfte Feder ohne Ueberschwingen, Antwortzeit 0,29 s), beim Ziehen folgt sie dem Weg des Fingers und wird dicker; ohne Animationen des
 * Systems springt sie. Am Fernseher und bei fester Lautstaerke gibt es sie nicht (available).
 */
final class VolumeBar extends LinearLayout {
    interface Listener {
        /** Ziehen beginnt (true) oder ist vorbei: solange bleibt die Leiste stehen. */
        void onDrag(boolean dragging);

        /** Eine Bedienung an der Leiste (Lautsprecher, Bedienungshilfen). */
        void onUse();
    }

    /** Breite mit ganzer Leiste (Apple: 118 pt Bahn) und so schmal wie hoechstens (dp). */
    static final int WIDTH_DP = 186;
    static final int MIN_WIDTH_DP = 128;
    private static final double OMEGA = 2 * Math.PI / 0.29;

    private final AudioManager audio;
    private final PlayerTexts texts;
    private final Listener listener;
    private final float d;
    private final Track track;
    private final ImageView button;
    /** Gezeigter Stand (0..1), sein Tempo und wohin er gleitet. */
    private double level;
    private double speed;
    private double to;
    private boolean silent;
    private boolean dragging;
    /** Lautstaerke vor dem Stummschalten, falls sie als 0 dasteht. */
    private int before;
    private boolean gliding;
    private long frameAt;

    static boolean available(Context c) {
        AudioManager audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        return !DeviceInfo.isTv(c) && audio != null && !audio.isVolumeFixed() && audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) > 0;
    }

    VolumeBar(Context c, PlayerTexts texts, Listener listener) {
        super(c);
        this.texts = texts;
        this.listener = listener;
        audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        d = c.getResources().getDisplayMetrics().density;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackground(Glass.surface(999 * d, d));
        setPadding(dp(16), 0, dp(4), 0);
        // Die Leiste liest sich von links nach rechts, wie die Zeitleiste
        setLayoutDirection(LAYOUT_DIRECTION_LTR);

        track = new Track(c);
        addView(track, new LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        button = new ImageView(c);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, mask));
        button.setClickable(true);
        button.setFocusable(true);
        button.setOnClickListener(v -> {
            toggleMute();
            listener.onUse();
        });
        addView(button, new LayoutParams(dp(48), dp(48)));
        refresh(false);
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    boolean isDragging() {
        return dragging;
    }

    private int max() {
        return audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
    }

    private int index() {
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC);
    }

    private boolean muted() {
        return audio.isStreamMute(AudioManager.STREAM_MUSIC);
    }

    /** Liest den Stand des Systems ab. glide: die sichtbare Fuellung gleitet dorthin, sonst steht sie sofort dort. */
    void refresh(boolean glide) {
        if (dragging) return;
        int index = muted() ? 0 : index();
        setSilent(index == 0);
        to = index / (double) max();
        if (!glide || !isShown() || PlayerControls.animationsOff(getContext())) {
            stopGlide();
            level = to;
            track.invalidate();
        } else if (!gliding && level != to) {
            gliding = true;
            frameAt = -1L;
            Choreographer.getInstance().postFrameCallback(frame);
        }
    }

    private void setSilent(boolean now) {
        if (now == silent && button.getDrawable() != null) return;
        silent = now;
        button.setImageResource(now ? R.drawable.jc_ic_volume_mute : R.drawable.jc_ic_volume);
        button.setContentDescription(now ? texts.unmute : texts.mute);
    }

    /** Eine Lautstaerketaste (lauter, leiser, stumm): ohne FLAG_SHOW_UI, die Anzeige des Systems bleibt weg. */
    void step(int keyCode) {
        if (!gliding) refresh(false); // die Leiste war ausgeblendet: sie gleitet vom Stand davor
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) adjust(AudioManager.ADJUST_RAISE);
        else if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) adjust(AudioManager.ADJUST_LOWER);
        else toggleMute(); // wie der Lautsprecher
    }

    private void adjust(int direction) {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0);
        refresh(true);
    }

    private void toggleMute() {
        if (muted()) {
            adjust(AudioManager.ADJUST_UNMUTE);
        } else if (index() == 0) {
            // Auf 0 gestellt statt stummgeschaltet: zurueck zum Stand davor, mindestens ein Zehntel (wie die Apple-App)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(before, (int) Math.ceil(max() * 0.1)), 0);
            refresh(true);
        } else {
            before = index();
            adjust(AudioManager.ADJUST_MUTE);
        }
    }

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long nanos) {
            if (!gliding) return;
            double[] state = { level, speed };
            spring(state, to, frameAt < 0 ? 0 : (nanos - frameAt) / 1e9);
            frameAt = nanos;
            level = state[0];
            speed = state[1];
            if (Math.abs(level - to) < 0.002 && Math.abs(speed) < 0.02) {
                level = to;
                stopGlide();
            } else {
                Choreographer.getInstance().postFrameCallback(this);
            }
            track.invalidate();
        }
    };

    private void stopGlide() {
        if (gliding) Choreographer.getInstance().removeFrameCallback(frame);
        gliding = false;
        speed = 0;
    }

    /** Ein Stueck Zeit der kritisch gedaempften Feder, nach der genauen Loesung (gleich bei jeder Bildrate): state = Stand und Tempo. */
    static void spring(double[] state, double to, double seconds) {
        double gap = state[0] - to;
        double c = state[1] + OMEGA * gap;
        double decay = Math.exp(-OMEGA * seconds);
        state[0] = to + (gap + c * seconds) * decay;
        state[1] = (state[1] - OMEGA * c * seconds) * decay;
    }

    @Override
    protected void onDetachedFromWindow() {
        stopGlide();
        level = to;
        super.onDetachedFromWindow();
    }

    /** Die Bahn: 7 dp, beim Ziehen dicker, Fuellung weiss, ohne Knopf (PlayerTrack der Apple-App). */
    private final class Track extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path capsule = new Path();
        /** 0 = ruhig, 1 = beim Ziehen. */
        private float grow;
        private float downX;
        private double start;

        Track(Context c) {
            super(c);
            setFocusable(true);
            setContentDescription(texts.volume);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float h = 7 * d * (1 + 0.7f * grow);
            float top = (getHeight() - h) / 2f;
            capsule.rewind();
            capsule.addRoundRect(0, top, getWidth(), top + h, h / 2, h / 2, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(capsule);
            paint.setColor(0x47FFFFFF);
            canvas.drawRect(0, top, getWidth(), top + h, paint);
            paint.setColor(Color.WHITE);
            canvas.drawRect(0, top, (float) (getWidth() * level), top + h, paint);
            canvas.restore();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true); // weder Herunterwischen noch Tippen auf das Bild
                    stopGlide();
                    dragging = true;
                    downX = e.getX();
                    start = level;
                    animateGrow(1f);
                    listener.onDrag(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    // Wie der Regler des Systems: die Bahn folgt dem Weg des Fingers, ohne an die Stelle der Beruehrung zu springen
                    if (dragging) drag(Math.max(0, Math.min(1, start + (e.getX() - downX) / Math.max(1, getWidth()))));
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!dragging) return true;
                    release();
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                    return true;
                default:
                    return true;
            }
        }

        private void drag(double value) {
            if (value == level) return;
            level = to = value;
            int index = (int) Math.round(value * max());
            if (index > 0 && muted()) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0);
            setSilent(index == 0);
            invalidate();
        }

        /** Das Ziehen ist vorbei (losgelassen oder die Leiste verschwindet). */
        private void release() {
            dragging = false;
            animateGrow(0f);
            refresh(true); // das System kennt nur Stufen
            listener.onDrag(false);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        private void animateGrow(float target) {
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(grow, target);
            a.setDuration(160);
            a.addUpdateListener(v -> {
                grow = (float) v.getAnimatedValue();
                invalidate();
            });
            a.start();
        }

        // ---- Bedienungshilfen: ein Regler, Wischen hoch/runter stellt eine Stufe ----

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.SeekBar");
            info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0, 100, (float) Math.round(to * 100)));
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }

        @Override
        public boolean performAccessibilityAction(int action, Bundle args) {
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
                adjust(action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER);
                listener.onUse();
                return true;
            }
            return super.performAccessibilityAction(action, args);
        }
    }

    /** Die Leiste verschwindet (Laden, "Naechste Folge"): ein laufendes Ziehen endet. */
    void cancelDrag() {
        if (dragging) track.release();
    }
}
