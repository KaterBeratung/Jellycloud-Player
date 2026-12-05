package dev.jellycloud.player.playback;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;

/**
 * Runde Ecken des Bildes beim Herunterwischen (PullClose): schwarze Ecken an der Flaeche des Videos (ohne seine schwarzen Raender), direkt ueber dem Bild
 * und unter der Steuerung. Ein SurfaceView laesst sich nicht rund zuschneiden; ringsum ist der Grund des Players ohnehin schwarz, so wirkt das Bild rund.
 * Liegt in derselben Buehne wie das Video, an deren Ursprung, und nimmt keine Eingaben an.
 */
final class PictureCorners extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path corners = new Path();
    private final Path round = new Path();
    private final Rect area = new Rect();
    private final RectF picture = new RectF();
    private View video;
    private float radius;

    PictureCorners(Context c) {
        super(c);
        paint.setColor(Color.BLACK);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Die Flaeche, auf der das Video erscheint (SurfaceView in PlayerView). */
    void setVideo(View v) {
        video = v;
        invalidate();
    }

    /** Rundung in px (0: keine Ecken). */
    void setRadius(float r) {
        if (r == radius) return;
        radius = r;
        invalidate();
    }

    float radius() {
        return radius;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (radius <= 0f || video == null || !video.isShown() || !(getParent() instanceof ViewGroup)) return;
        area.set(0, 0, video.getWidth(), video.getHeight());
        try {
            ((ViewGroup) getParent()).offsetDescendantRectToMyCoords(video, area);
        } catch (IllegalArgumentException notInside) {
            return;
        }
        picture.set(Math.max(area.left, 0), Math.max(area.top, 0), Math.min(area.right, getWidth()), Math.min(area.bottom, getHeight()));
        if (picture.width() <= 0f || picture.height() <= 0f) return;
        float r = Math.min(radius, Math.min(picture.width(), picture.height()) / 2f);
        corners.reset();
        corners.addRect(picture, Path.Direction.CW);
        round.reset();
        round.addRoundRect(picture, r, r, Path.Direction.CW);
        corners.op(round, Path.Op.DIFFERENCE);
        canvas.drawPath(corners, paint);
    }
}
