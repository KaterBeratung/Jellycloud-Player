package dev.jellycloud.player.playback;

import android.graphics.Path;

/**
 * Das Doppel-D in den Tags fuer Dolby Vision, Atmos und TrueHD, wie in der Apple-App (Build 149) und unter Windows (tags.js): zwei D, die sich
 * ansehen, 26 breit und 18 hoch, auf die verlangte Hoehe gebracht. Eine Form fuer die Seiten der App (MediaTagView.kt) und den Player (TagRowView).
 */
public final class DolbyMark {
    public static final float WIDTH = 26f;
    public static final float HEIGHT = 18f;

    private DolbyMark() {}

    public static Path path(float height) {
        float s = height / HEIGHT;
        Path p = new Path();
        p.moveTo(0, 0);
        p.lineTo(3 * s, 0);
        p.cubicTo(8.5f * s, 0, 12 * s, 4 * s, 12 * s, 9 * s);
        p.cubicTo(12 * s, 14 * s, 8.5f * s, 18 * s, 3 * s, 18 * s);
        p.lineTo(0, 18 * s);
        p.close();
        p.moveTo(26 * s, 0);
        p.lineTo(23 * s, 0);
        p.cubicTo(17.5f * s, 0, 14 * s, 4 * s, 14 * s, 9 * s);
        p.cubicTo(14 * s, 14 * s, 17.5f * s, 18 * s, 23 * s, 18 * s);
        p.lineTo(26 * s, 18 * s);
        p.close();
        return p;
    }
}
