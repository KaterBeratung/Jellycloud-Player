package dev.jellycloud.player.playback;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import androidx.appcompat.widget.AppCompatTextView;

/**
 * Kapsel-Knopf mit Countdown wie im Player unter Windows (.skip und .upnext-play in src/player/player.css): hinter dem Text fuellt sich der Knopf von
 * links nach rechts. Den Stand liefert der Player bei jedem Bild (Spielzeit beim automatischen Springen, Uhr beim Countdown "Naechste Folge"), so steht
 * die Fuellung bei Pause still und zaehlt auch bei abgeschalteten Animationen richtig.
 *  - glass: dunkles Glas mit heller Kontur ("Intro ueberspringen", "Ausblenden"), Fuellung Weiss 30 %
 *  - light: weiss mit dunkler Schrift ("Abspielen"), Fuellung Schwarz 13 %
 */
final class CountdownButton extends AppCompatTextView {
    interface Progress {
        /** 0..1; kleiner 0: kein Countdown */
        float get();
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF box = new RectF();
    private Progress progress;

    CountdownButton(Context c, boolean light) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(999 * d);
        if (light) {
            bg.setColors(new int[] { Color.WHITE, 0xFFE9E9F2 });
            bg.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            setTextColor(0xFF111111);
            fill.setColor(0x21000000);
        } else {
            bg.setColor(0xB8141418);
            bg.setStroke(Math.max(1, Math.round(d)), 0x40FFFFFF);
            setTextColor(Color.WHITE);
            fill.setColor(0x4DFFFFFF);
        }
        setBackground(bg);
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

    void setProgress(Progress p) {
        progress = p;
        invalidate();
    }

    /** Druck wie unter Windows (--press-scale): kurz kleiner, beim Loslassen weich zurueck. */
    @Override
    public void setPressed(boolean pressed) {
        boolean was = isPressed();
        super.setPressed(pressed);
        if (was != pressed) animate().scaleX(pressed ? 0.96f : 1f).scaleY(pressed ? 0.96f : 1f).setDuration(pressed ? 80 : 160).start();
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
            canvas.clipPath(clip);
            canvas.drawRect(0, 0, w * Math.min(1f, p), h, fill);
            canvas.restoreToCount(save);
        }
        super.onDraw(canvas);
        if (progress != null && p < 1f && isShown()) postInvalidateOnAnimation();
    }
}
