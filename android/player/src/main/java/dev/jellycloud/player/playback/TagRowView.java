package dev.jellycloud.player.playback;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Tags neben dem Titel im Player (Plan P22, Y10): Reihenfolge, Texte und Farben kommen fertig von der Huelle (src/shared/media-tags.js player und paint),
 * hier wird nur gezeichnet, in der kleinen Groesse wie im Player unter Windows (.tag.compact: 17 hoch, Schrift 9,5, fett). Hervorgehoben: Verlauf als
 * Flaeche und Kontur, Schrift in der Tintenfarbe; gewoehnlich: ein fast dichtes Dunkelgrau. Reicht die Breite nicht, fallen die hinteren weg (fit).
 * Den Schein um hervorgehobene Tags zeichnet Android hier nicht nach.
 */
final class TagRowView extends ViewGroup {
    private final float density;

    TagRowView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    void setTags(String json) {
        removeAllViews();
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < a.length(); i++) addView(tag(a.getJSONObject(i)));
        } catch (Exception ignored) {
            // ohne Tags
        }
        setVisibility(getChildCount() > 0 ? VISIBLE : GONE);
    }

    /** "Dolby …" traegt statt des Worts das Doppel-D (DolbyMark); der Text bleibt der ganze Name, auch fuer die Vorlesehilfen. */
    private static CharSequence label(String text, float size, int color) {
        if (!text.startsWith("Dolby ")) return text;
        float height = size * 0.72f;
        float width = height * DolbyMark.WIDTH / DolbyMark.HEIGHT + size * 0.3f; // mit dem Abstand zum Wort
        ShapeDrawable mark = new ShapeDrawable(new PathShape(DolbyMark.path(height), width, height));
        mark.getPaint().setColor(color);
        mark.setBounds(0, 0, Math.round(width), Math.round(height));
        SpannableString label = new SpannableString(text);
        label.setSpan(new ImageSpan(mark, ImageSpan.ALIGN_BASELINE), 0, "Dolby ".length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label;
    }

    private View tag(JSONObject t) {
        TextView v = new TextView(getContext());
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        v.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        v.setIncludeFontPadding(false);
        v.setSingleLine(true);
        v.setGravity(Gravity.CENTER);
        v.setMinWidth(dp(17));
        v.setPadding(dp(6), 0, dp(6), 0);
        JSONArray fill = t.optJSONArray("fill");
        JSONArray outline = t.optJSONArray("outline");
        if (t.optBoolean("highlighted") && fill != null && outline != null) {
            v.setTextColor(color(t.optString("ink"), Color.WHITE, 1f));
            v.setBackground(highlighted(fill, outline));
        } else {
            v.setTextColor(Color.WHITE);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(999));
            bg.setColor(0xCC333333); // auf Schwarz wie Weiss 16 %, ueber hellem Bild bleibt die weisse Schrift lesbar
            v.setBackground(bg);
        }
        v.setText(label(t.optString("text", ""), v.getTextSize(), v.getCurrentTextColor()));
        return v;
    }

    /** Kontur (Verlauf, 14 % zu Weiss, Deckkraft 0,95), darin 1 dp eingerueckt die Flaeche (Verlauf, Deckkraft 0,96) und ein Hauch Licht von oben. */
    private Drawable highlighted(JSONArray fill, JSONArray outline) {
        GradientDrawable ring = gradient(GradientDrawable.Orientation.LEFT_RIGHT, color(outline.optString(0), Color.WHITE, 0.95f), color(outline.optString(1), Color.WHITE, 0.95f));
        GradientDrawable face = gradient(GradientDrawable.Orientation.LEFT_RIGHT, color(fill.optString(0), Color.BLACK, 0.96f), color(fill.optString(1), Color.BLACK, 0.96f));
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0x0FFFFFFF, 0x00FFFFFF, 0x1F000000 });
        sheen.setCornerRadius(dp(999));
        LayerDrawable layers = new LayerDrawable(new Drawable[] { ring, face, sheen });
        int in = Math.max(1, dp(1));
        layers.setLayerInset(1, in, in, in, in);
        layers.setLayerInset(2, in, in, in, in);
        return layers;
    }

    private GradientDrawable gradient(GradientDrawable.Orientation o, int a, int b) {
        GradientDrawable g = new GradientDrawable(o, new int[] { a, b });
        g.setCornerRadius(dp(999));
        return g;
    }

    private static int color(String hex, int fallback, float alpha) {
        int c = fallback;
        try {
            if (hex != null && hex.matches("#[0-9a-fA-F]{6}")) c = Color.parseColor(hex);
        } catch (Exception ignored) {
            // Ersatzfarbe
        }
        return Color.argb(Math.round(alpha * 255), Color.red(c), Color.green(c), Color.blue(c));
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int avail = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(widthSpec);
        int height = dp(17);
        // Mit grosser Schrift waechst die Zeile mit, sonst waeren die Buchstaben unten abgeschnitten
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(free, free);
            height = Math.max(height, getChildAt(i).getMeasuredHeight() + dp(4));
        }
        int child = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
        int x = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            v.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), child);
            int next = (x == 0 ? 0 : x + dp(4)) + v.getMeasuredWidth();
            if (next > avail) break;
            x = next;
        }
        setMeasuredDimension(MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(widthSpec) : x, height);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int avail = r - l;
        int x = 0;
        boolean room = true;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            int start = x == 0 ? 0 : x + dp(4);
            room = room && start + v.getMeasuredWidth() <= avail;
            if (room) {
                v.layout(start, 0, start + v.getMeasuredWidth(), v.getMeasuredHeight());
                x = start + v.getMeasuredWidth();
            } else {
                v.layout(0, 0, 0, 0); // passt nicht mehr: faellt weg wie unter Windows (fit)
            }
        }
    }
}
