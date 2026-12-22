package dev.jellycloud.player.playback;

import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;

/**
 * Flaechen im Stil des Players unter Windows ("Liquid Glass", src/player/player.css: .cluster, .round, .pop, .ibtn.big). Android zeichnet keine
 * Unschaerfe hinter einer Ansicht, darum ist das Glas etwas dichter; Lichtkante und schraeger Glanz wie dort.
 */
final class Glass {
    /** Grundton der Glasflaechen (--lg-fill, dichter ohne Unschaerfe). */
    static final int FILL = 0xA61A1C2C;
    /** Kontur (--lg-edge). */
    static final int EDGE = 0x38FFFFFF;

    private Glass() {}

    /**
     * Grundton einer Karte mit Text (Menue): fast deckend wie --lg-fill unter Windows ohne Unschaerfe (:root[data-blur='off']). Durch die duennere
     * Flaeche der Knoepfe schienen im Querformat die Knoepfe der Mitte und helle Bilder durch die Eintraege.
     */
    static final int PANEL_FILL = 0xF71E202E;

    /** Glasflaeche mit Radius (999 = Kapsel bzw. Kreis). */
    static Drawable surface(float radiusPx, float density) {
        return surface(radiusPx, density, FILL);
    }

    /** Karte mit Text (Menue): dieselbe Flaeche, fast deckend. */
    static Drawable panel(float radiusPx, float density) {
        return surface(radiusPx, density, PANEL_FILL);
    }

    private static Drawable surface(float radiusPx, float density, int fill) {
        GradientDrawable base = new GradientDrawable();
        base.setCornerRadius(radiusPx);
        base.setColor(fill);
        // Glanz von oben links nach unten rechts (linear-gradient(150deg, 0.3, 0.08, 0.02, 0.16))
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { 0x4DFFFFFF, 0x14FFFFFF, 0x05FFFFFF, 0x29FFFFFF });
        sheen.setCornerRadius(radiusPx);
        sheen.setStroke(Math.max(1, Math.round(density)), EDGE);
        return new LayerDrawable(new Drawable[] { base, sheen });
    }

    /** Der grosse weisse Knopf (Abspielen/Pause, .ibtn.big). */
    static Drawable light(float radiusPx) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { Color.WHITE, 0xFFE4E7F2 });
        g.setCornerRadius(radiusPx);
        return g;
    }

    /** Hervorhebung eines Knopfs in einer Kapsel beim Druecken (.cluster .ibtn:hover). */
    static Drawable pressed(float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(radiusPx);
        g.setColor(0x33FFFFFF);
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
