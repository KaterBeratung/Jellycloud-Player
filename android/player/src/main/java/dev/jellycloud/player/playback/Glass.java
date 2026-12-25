package dev.jellycloud.player.playback;

import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;

/**
 * Flaechen im Stil des Players unter Windows (src/player/player.css: .cluster, .round, .pop, .ibtn.big), mit denselben Werten: das Bild liegt hier wie dort
 * in einer eigenen Flaeche dahinter, kein Weichzeichner erreicht es. Knoepfe sind Glas mit Lichtkante und schraegem Glanz, Karten mit Text dicht.
 */
final class Glass {
    /** Grundton der Glasflaechen (--lg-fill). */
    static final int FILL = 0xA61A1C2C;
    /** Kontur (--lg-edge). */
    static final int EDGE = 0x38FFFFFF;

    private Glass() {}

    /**
     * Grundton einer Karte mit Text (--panel-fill): dicht. Im Querformat steht sie ueber den Knoepfen der Mitte, "Intro ueberspringen" und hellen Bildern;
     * schon durch 3 % war deren Schrift zwischen den Eintraegen zu ahnen.
     */
    static final int PANEL_FILL = 0xFF1E202E;

    /** Karte mit Text (Menue): ruhiger als die Knoepfe, nur ein Lichtschein an der Oberkante (.pop). */
    static Drawable panel(float radiusPx, float density) {
        GradientDrawable base = new GradientDrawable();
        base.setCornerRadius(radiusPx);
        base.setColor(PANEL_FILL);
        base.setStroke(Math.max(1, Math.round(density)), EDGE);
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0x14FFFFFF, 0x00FFFFFF });
        sheen.setCornerRadii(new float[] { radiusPx, radiusPx, radiusPx, radiusPx, 0, 0, 0, 0 });
        LayerDrawable card = new LayerDrawable(new Drawable[] { base, sheen });
        card.setLayerHeight(1, Math.round(56 * density));
        card.setLayerGravity(1, Gravity.TOP | Gravity.FILL_HORIZONTAL);
        return card;
    }

    /** Glasflaeche mit Radius (999 = Kapsel bzw. Kreis). */
    static Drawable surface(float radiusPx, float density) {
        GradientDrawable base = new GradientDrawable();
        base.setCornerRadius(radiusPx);
        base.setColor(FILL);
        // Glanz von oben links nach unten rechts (linear-gradient(150deg, 0.3, 0.08, 0.02, 0.16))
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { 0x4DFFFFFF, 0x14FFFFFF, 0x05FFFFFF, 0x29FFFFFF });
        sheen.setCornerRadius(radiusPx);
        sheen.setStroke(Math.max(1, Math.round(density)), EDGE);
        return new LayerDrawable(new Drawable[] { base, sheen });
    }

    /** Abdunklung vom Rand her (.top::before, .bar::before). Sie laeuft weich aus: ein gerader Verlauf zeigte vor hellen Bildern an seinem Ende eine Linie. */
    static Drawable scrim(GradientDrawable.Orientation from, float strength) {
        float[] steps = { 1f, 0.79f, 0.54f, 0.27f, 0.08f, 0f };
        int[] colors = new int[steps.length];
        for (int i = 0; i < steps.length; i++) colors[i] = Color.argb(Math.round(255 * strength * steps[i]), 0, 0, 0);
        return new GradientDrawable(from, colors);
    }

    /** Der grosse weisse Knopf (Abspielen/Pause, .ibtn.big). */
    static Drawable light(float radiusPx) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { Color.WHITE, 0xFFE4E7F2 });
        g.setCornerRadius(radiusPx);
        return g;
    }

    /** Gewaehlter Eintrag im Menue (.opt.sel): Akzent als Verlauf mit Kontur. */
    static Drawable selected(int accent, float radiusPx, float density) {
        int r = Color.red(accent);
        int g = Color.green(accent);
        int b = Color.blue(accent);
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { Color.argb(107, r, g, b), Color.argb(56, r, g, b) });
        d.setCornerRadius(radiusPx);
        d.setStroke(Math.max(1, Math.round(density)), Color.argb(140, r, g, b));
        return d;
    }
}
