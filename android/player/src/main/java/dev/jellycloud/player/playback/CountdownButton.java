package dev.jellycloud.player.playback;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.widget.TextViewCompat;

/**
 * Kapsel-Knopf mit Countdown wie im Player unter Windows (.skip und .upnext-play in src/player/player.css): hinter dem Text fuellt sich der Knopf von
 * links nach rechts. Den Stand liefert der Player bei jedem Bild (Spielzeit beim automatischen Springen, Uhr beim Countdown "Naechste Folge"), so steht
 * die Fuellung bei Pause still und zaehlt auch bei abgeschalteten Animationen richtig.
 *  - glass: dunkles Glas mit heller Kontur ("Intro ueberspringen", "Ausblenden"), Fuellung Weiss 30 %
 *  - light: weiss mit dunkler Schrift ("Abspielen"), Fuellung Schwarz 13 %
 * Am Fernseher zeigt Weiss den Fokus, wie bei Apple TV: weiss ist der Knopf, den OK drueckt, die uebrigen sind Glas.
 */
final class CountdownButton extends AppCompatTextView {
    interface Progress {
        /** 0..1; kleiner 0: kein Countdown */
        float get();
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF box = new RectF();
    private final GradientDrawable white = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { Color.WHITE, 0xFFE9E9F2 });
    private final GradientDrawable glass = new GradientDrawable();
    private final boolean light;
    private final boolean tv;
    private Progress progress;

    CountdownButton(Context c, boolean light) {
        super(c);
        this.light = light;
        tv = DeviceInfo.isTv(c);
        float d = c.getResources().getDisplayMetrics().density;
        white.setCornerRadius(999 * d);
        glass.setCornerRadius(999 * d);
        glass.setColor(0xB8141418);
        glass.setStroke(Math.max(1, Math.round(d)), 0x40FFFFFF);
        dress();
        setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        setMinHeight(Math.round(48 * d));
        setPadding(Math.round(22 * d), 0, Math.round(22 * d), 0);
        setCompoundDrawablePadding(Math.round(8 * d));
        setClickable(true);
        setFocusable(true);
        setElevation(6 * d);
    }

    /** Weiss oder Glas: Grund, Schrift samt Symbol und Fuellung. */
    private void dress() {
        boolean onWhite = tv ? isFocused() : light;
        int ink = onWhite ? 0xFF111111 : Color.WHITE;
        setBackground(onWhite ? white : glass);
        setTextColor(ink);
        TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(ink));
        fill.setColor(onWhite ? 0x21000000 : 0x4DFFFFFF);
    }

    /** Mit dem Fokus der Fernbedienung oder Tastatur etwas groesser, wie die uebrigen Knoepfe der Steuerung. */
    private float rest() {
        return isFocused() ? 1.08f : 1f;
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, Rect previous) {
        super.onFocusChanged(focused, direction, previous);
        dress();
        animate().scaleX(rest()).scaleY(rest()).setDuration(160).start();
    }

    void setProgress(Progress p) {
        progress = p;
        invalidate();
    }

    /** Druck wie unter Windows (--press-scale): kurz kleiner, beim Loslassen weich zurueck. */
    @Override
    public void setPressed(boolean pressed) {
        boolean was = isPressed();
        super.setPressed(pressed);
        if (was != pressed) animate().scaleX(pressed ? 0.96f : rest()).scaleY(pressed ? 0.96f : rest()).setDuration(pressed ? 80 : 160).start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float p = progress == null ? -1f : progress.get();
        if (p > 0f) {
            int w = getWidth();
            int h = getHeight();
            box.set(0, 0, w, h);
            clip.reset();
            clip.addRoundRect(box, h / 2f, h / 2f, Path.Direction.CW);
            int save = canvas.save();
            canvas.translate(getScrollX(), getScrollY()); // eine einzeilige, mittige Beschriftung steht weit rechts in ihrer Zeile, onDraw zeichnet um so viel verschoben
            canvas.clipPath(clip);
            canvas.drawRect(0, 0, w * Math.min(1f, p), h, fill);
            canvas.restoreToCount(save);
        }
        super.onDraw(canvas);
        if (progress != null && p < 1f && isShown()) postInvalidateOnAnimation();
    }
}
