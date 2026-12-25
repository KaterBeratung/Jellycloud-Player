package dev.jellycloud.player.playback;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.List;

/**
 * Zeitleiste des Players wie unter Windows (src/player/player.css .track, .played, .seg, .knob): duenne Leiste, gespielt in der Akzentfarbe mit
 * leichtem Schein, geladen heller, Abschnitte (Intro, Abspann ...) als hellere Streifen, weisser Knopf. Beim Ziehen wird die Leiste dicker und der
 * Knopf groesser; gesprungen wird erst beim Loslassen (bei einem Strom vom Server waere jedes Zwischenziel eine neue Anfrage).
 */
final class SeekBarView extends View {
    interface Listener {
        void onScrubStart(long positionMs);

        void onScrub(long positionMs);

        void onScrubEnd(long positionMs, boolean cancelled);

        /** Ein Sprung um 10 s (Fernbedienung, Bedienungshilfen). */
        void onStep(boolean forward, boolean held);

        /** OK auf der Leiste: Abspielen oder Pause. */
        void onToggle();
    }

    private final float d;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint buffered = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint played = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint segment = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final List<long[]> segments = new ArrayList<>();
    private Listener listener;
    private long duration;
    private long position;
    private long bufferedTo;
    private long scrubTo = -1;
    /** 0 = ruhig, 1 = beim Ziehen (dickere Leiste, groesserer Knopf); weich uebergeblendet. */
    private float grow;

    SeekBarView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        track.setColor(0x38FFFFFF);
        buffered.setColor(0x47FFFFFF);
        segment.setColor(0x80FFFFFF);
        knob.setColor(Color.WHITE);
        knobShadow.setColor(0x59000000);
        setAccent(Color.WHITE);
        setFocusable(true);
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setMinimumHeight(Math.round(36 * d));
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setAccent(int accent) {
        played.setColor(accent);
        halo.setColor((accent & 0x00FFFFFF) | 0x55000000);
    }

    /** Abschnitte in ms (Anfang, Ende), z. B. Intro und Abspann. */
    void setSegments(List<long[]> list) {
        segments.clear();
        if (list != null) segments.addAll(list);
        invalidate();
    }

    void setTimes(long positionMs, long bufferedMs, long durationMs) {
        if (positionMs == position && bufferedMs == bufferedTo && durationMs == duration) return;
        position = Math.max(0, positionMs);
        bufferedTo = Math.max(0, bufferedMs);
        duration = Math.max(0, durationMs);
        invalidate();
    }

    boolean isScrubbing() {
        return scrubTo >= 0;
    }

    /** Laufendes Ziehen ohne Sprung beenden (Player laedt neu, Steuerung verschwindet). */
    void cancelScrub() {
        if (scrubTo < 0) return;
        long at = scrubTo;
        scrubTo = -1;
        animateGrow(0f);
        if (listener != null) listener.onScrubEnd(at, true);
    }

    private float left() {
        return getPaddingLeft() + 8 * d;
    }

    private float right() {
        return getWidth() - getPaddingRight() - 8 * d;
    }

    private float xOf(long ms) {
        if (duration <= 0) return left();
        float f = Math.max(0f, Math.min(1f, ms / (float) duration));
        return left() + (right() - left()) * f;
    }

    private long msAt(float x) {
        if (duration <= 0) return 0;
        float f = Math.max(0f, Math.min(1f, (x - left()) / Math.max(1f, right() - left())));
        return Math.round(f * duration);
    }

    @Override
    protected void onDraw(Canvas c) {
        float cy = getHeight() / 2f;
        float h = (4 + 4 * grow) * d;
        float l = left();
        float rr = right();
        r.set(l, cy - h / 2, rr, cy + h / 2);
        c.drawRoundRect(r, h / 2, h / 2, track);
        if (bufferedTo > 0) {
            r.set(l, cy - h / 2, Math.max(l, xOf(bufferedTo)), cy + h / 2);
            c.drawRoundRect(r, h / 2, h / 2, buffered);
        }
        for (long[] s : segments) {
            float x0 = xOf(s[0]);
            float x1 = xOf(s[1]);
            if (x1 - x0 < 2 * d) continue;
            r.set(x0, cy - h / 2, x1, cy + h / 2);
            c.drawRoundRect(r, h / 4, h / 4, segment);
        }
        long shown = scrubTo >= 0 ? scrubTo : position;
        float px = xOf(shown);
        if (px > l) {
            // Schein der Akzentfarbe (box-shadow 0 0 12px): eine breitere, durchsichtige Leiste darunter
            float g = h + 6 * d;
            r.set(l - 2 * d, cy - g / 2, px + 2 * d, cy + g / 2);
            c.drawRoundRect(r, g / 2, g / 2, halo);
            r.set(l, cy - h / 2, px, cy + h / 2);
            c.drawRoundRect(r, h / 2, h / 2, played);
        }
        float k = (7 + 4 * grow) * d;
        c.drawCircle(px, cy + 1.5f * d, k + 1.5f * d, knobShadow);
        c.drawCircle(px, cy, k, knob);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled() || duration <= 0) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                scrubTo = msAt(e.getX());
                setPressed(true);
                animateGrow(1f);
                if (listener != null) listener.onScrubStart(scrubTo);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (scrubTo < 0) return false;
                scrubTo = msAt(e.getX());
                if (listener != null) listener.onScrub(scrubTo);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (scrubTo < 0) return false;
                boolean cancelled = e.getActionMasked() == MotionEvent.ACTION_CANCEL;
                long at = cancelled ? scrubTo : msAt(e.getX());
                scrubTo = -1;
                setPressed(false);
                animateGrow(0f);
                if (!cancelled) position = at; // der Knopf springt nicht erst zurueck, bis der Player die neue Stelle meldet
                if (listener != null) listener.onScrubEnd(at, cancelled);
                if (!cancelled) performClick();
                invalidate();
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    /**
     * Fernbedienung (Fokus auf der Leiste, dann ist sie dicker und der Knopf groesser): links/rechts springen 10 s wie die Knoepfe daneben, OK haelt an
     * und spielt weiter. Nicht ueber performClick: das ruft auch das Loslassen nach dem Ziehen.
     */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        if (!isEnabled() || listener == null) return super.onKeyDown(keyCode, e);
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (duration <= 0) return super.onKeyDown(keyCode, e);
                if (PlayerControls.counts(e)) listener.onStep(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT, e.getRepeatCount() > 0);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_SPACE:
                if (e.getRepeatCount() == 0) listener.onToggle();
                return true;
            default:
                return super.onKeyDown(keyCode, e);
        }
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, android.graphics.Rect previous) {
        super.onFocusChanged(focused, direction, previous);
        if (scrubTo < 0) animateGrow(focused ? 1f : 0f);
    }

    private void animateGrow(float to) {
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(grow, to);
        a.setDuration(160);
        a.addUpdateListener(v -> {
            grow = (float) v.getAnimatedValue();
            invalidate();
        });
        a.start();
    }

    // ---- Bedienungshilfen: Leiste als Regler, Wischen hoch/runter springt um 10 s ----

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.SeekBar");
        if (duration > 0) {
            info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, duration / 1000f, position / 1000f));
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle args) {
        if (duration > 0 && listener != null && (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
            listener.onStep(action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, false);
            return true;
        }
        return super.performAccessibilityAction(action, args);
    }
}
