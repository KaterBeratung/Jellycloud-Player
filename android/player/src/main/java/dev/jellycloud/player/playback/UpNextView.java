package dev.jellycloud.player.playback;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Bildschirm "Naechste Folge" wie im Player unter Windows (.upnext in src/player/player.css): dunkler Grund, rechts Folge, Titel, Beschreibung und die Knoepfe
 * "Abspielen" (fuellt sich mit dem Countdown) und "Ausblenden" bzw. "Schliessen". Im Abspann laeuft das Bild links klein weiter: die Ansicht laesst dort ein
 * Loch mit runden Ecken, darunter liegt der verkleinerte PlayerView. Am Ende steht an derselben Stelle das Bild der naechsten Folge (bei Spoilerschutz keins).
 * Ist der Countdown um, steht der Bildschirm mit "Laedt" weiter, bis der Player ihn mit dem ersten Bild der Folge schliesst.
 */
final class UpNextView extends FrameLayout {
    private static final int BACKDROP = 0xF507080C;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private final float density;
    private final Paint backdrop = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF holeBox = new RectF();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ImageView thumb;
    private final LinearLayout body;
    private final LinearLayout actions;
    private final TextView kicker;
    private final TextView label;
    private final TextView title;
    private final TextView text;
    private final TextView when;
    final CountdownButton play;
    final CountdownButton hide;
    private final Drawable icon;
    private Rect hole;
    private String imageUrl = "";

    UpNextView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClickable(true); // nichts darunter (Steuerung, Bild) bekommt Beruehrungen, solange der Bildschirm steht
        setVisibility(GONE);
        backdrop.setColor(BACKDROP);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(1f, density));
        ring.setColor(0x24FFFFFF);

        thumb = new ImageView(c);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ph = new GradientDrawable();
        ph.setColor(0x0FFFFFFF);
        thumb.setBackground(ph);
        thumb.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(18));
            }
        });
        thumb.setClipToOutline(true);
        thumb.setElevation(dp(12));
        addView(thumb, new LayoutParams(0, 0));

        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.START);
        kicker = text(13, Typeface.BOLD, Color.WHITE);
        kicker.setAllCaps(true);
        kicker.setLetterSpacing(0.1f);
        label = text(15, Typeface.BOLD, 0xB8FFFFFF);
        title = text(26, Typeface.BOLD, Color.WHITE);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        text = text(15, Typeface.NORMAL, 0xC7FFFFFF);
        text.setMaxLines(3);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setLineSpacing(0, 1.3f);
        body.addView(kicker);
        body.addView(label, margins(0, 8, 0, 0));
        body.addView(title, margins(0, 6, 0, 0));
        body.addView(text, margins(0, 10, 0, 0));

        actions = new LinearLayout(c);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        play = new CountdownButton(c, true);
        icon = ContextCompat.getDrawable(c, R.drawable.jc_ic_play);
        if (icon != null) icon.setBounds(0, 0, dp(20), dp(20));
        hide = new CountdownButton(c, false);
        hide.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        actions.addView(play);
        actions.addView(hide);
        body.addView(actions, margins(0, 22, 0, 0));
        when = text(13, Typeface.BOLD, 0x99FFFFFF);
        body.addView(when, margins(0, 12, 0, 0));
        addView(body, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // Der Knopf mit dem Fokus waechst: seine Zeile und die Spalte schneiden ihn nicht an ihrem Rand ab
        setClipChildren(false);
        body.setClipChildren(false);
        actions.setClipChildren(false);
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    private TextView text(float sp, int style, int color) {
        TextView t = new TextView(getContext());
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(Typeface.create("sans-serif", style));
        t.setTextColor(color);
        return t;
    }

    private LinearLayout.LayoutParams margins(int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    /**
     * Lage des kleinen Bildes wie src/shared/player-rules.js miniPicture: links (6 %), senkrecht mittig, hoechstens 46 % der Breite und 62 % der Hoehe,
     * im Seitenverhaeltnis des Videos (der PlayerView passt das Bild genau ein).
     */
    static Rect miniPicture(int width, int height, float videoAspect) {
        if (width <= 0 || height <= 0) return null;
        float aspect = videoAspect > 0 ? videoAspect : 16f / 9f;
        float w = width * 0.46f;
        float h = w / aspect;
        if (h > height * 0.62f) {
            h = height * 0.62f;
            w = h * aspect;
        }
        int x = Math.round(width * 0.06f);
        int y = Math.round((height - h) / 2f);
        return new Rect(x, y, x + Math.round(w), y + Math.round(h));
    }

    /** Inhalt: naechste Folge { label, title, overview, imageUrl }, Kicker in der Akzentfarbe, Texte der Sprache der App. */
    void fill(JSONObject next, int accent, PlayerTexts t, boolean inCredits, String auth) {
        kicker.setText(t.next);
        kicker.setTextColor(accent);
        label.setText(next == null ? "" : next.optString("label", ""));
        title.setText(next == null ? "" : next.optString("title", ""));
        text.setText(next == null ? "" : next.optString("overview", ""));
        // Beide Knoepfe sind gleich so breit, wie "Laedt" und "Schliessen" sie beim Warten brauchen: danach ruecken sie nicht und klappen nicht untereinander
        int loading = label(play, null, t.upnextLoading);
        play.setMinWidth(Math.max(loading, label(play, icon, t.upnextPlay)));
        play.setClickable(true);
        int close = label(hide, null, t.close);
        hide.setMinWidth(inCredits ? Math.max(close, label(hide, null, t.upnextHide)) : 0);
        setInCredits(inCredits, t);
        loadImage(next == null ? "" : next.optString("imageUrl", ""), auth);
    }

    /** Beschriftet den Knopf neu und sagt, wie breit er damit von selbst waere. */
    private static int label(TextView button, Drawable icon, String text) {
        button.setCompoundDrawablesRelative(icon, null, null, null);
        button.setText(text);
        button.setMinWidth(0);
        button.measure(0, 0);
        return button.getMeasuredWidth();
    }

    /**
     * Der Countdown ist um, die Folge laedt: statt "Abspielen" steht "Laedt" und nimmt nichts mehr an. Deaktiviert waere der Knopf falsch, dann ginge sein
     * Fokus an "Schliessen", und das naechste OK schloesse den Player. Ein Druck, der noch vor dem Ablauf begann, verfaellt.
     */
    void showLoading(PlayerTexts t) {
        play.setPressed(false);
        play.setClickable(false);
        play.setText(t.upnextLoading);
        play.setCompoundDrawablesRelative(null, null, null, null);
        play.setProgress(null);
        setWhen(null);
    }

    /**
     * "Ausblenden" im Abspann, "Schliessen" danach. Wechselt das Wort unter dem Finger, verfaellt der Druck, auch wenn er schon zu Ende ist und nur sein Klick
     * noch in der Schlange des Hauptfadens steht: sonst schloesse er den Player.
     */
    void setInCredits(boolean inCredits, PlayerTexts t) {
        hide.cancelPendingInputEvents();
        hide.setPressed(false);
        hide.setText(inCredits ? t.upnextHide : t.close);
        thumb.setVisibility(inCredits ? GONE : VISIBLE);
        invalidate();
    }

    /** Frist unter den Knoepfen; null: der Countdown steht. Ihr Platz bleibt dann leer, damit sich nichts verschiebt (die Spalte steht senkrecht mittig). */
    void setWhen(String s) {
        when.setVisibility(s == null ? INVISIBLE : VISIBLE);
        if (s != null && !s.contentEquals(when.getText())) when.setText(s);
    }

    /**
     * "Abspielen" und "Ausblenden" nebeneinander; passen sie nicht (schmales Handy, grosse Schrift), gleich breit untereinander, die Beschreibung gibt dafuer
     * eine Zeile her. Bis 1.2.127 war "Ausblenden" dann abgeschnitten.
     */
    private void arrangeActions(int maxW) {
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        play.measure(free, free);
        hide.measure(free, free);
        int widest = Math.max(play.getMeasuredWidth(), hide.getMeasuredWidth());
        boolean stacked = play.getMeasuredWidth() + dp(12) + hide.getMeasuredWidth() > maxW;
        actions.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        text.setMaxLines(stacked ? 2 : 3);
        LinearLayout.LayoutParams first = margins(0, 0, 0, 0);
        LinearLayout.LayoutParams second = stacked ? margins(0, 10, 0, 0) : margins(12, 0, 0, 0);
        if (stacked) first.width = second.width = Math.min(maxW, widest);
        play.setLayoutParams(first);
        hide.setLayoutParams(second);
    }

    /** Lage: Loch fuer das kleine Bild (im Abspann) bzw. Platz des Vorschaubildes (am Ende), Text rechts daneben (ab 57 %, bis 6 % vor dem Rand). */
    void place(Rect miniHole, Rect thumbBox, int width, int height) {
        hole = miniHole;
        LayoutParams tp = (LayoutParams) thumb.getLayoutParams();
        if (thumbBox != null && (tp.width != thumbBox.width() || tp.height != thumbBox.height() || tp.leftMargin != thumbBox.left || tp.topMargin != thumbBox.top)) {
            tp.width = thumbBox.width();
            tp.height = thumbBox.height();
            tp.leftMargin = thumbBox.left;
            tp.topMargin = thumbBox.top;
            thumb.setLayoutParams(tp);
        }
        LayoutParams bp = (LayoutParams) body.getLayoutParams();
        int left = Math.round(width * 0.57f);
        int maxW = Math.min(Math.round(width * 0.37f), dp(560));
        arrangeActions(maxW);
        if (bp.leftMargin != left || bp.width != maxW) {
            bp.leftMargin = left;
            bp.width = maxW;
            bp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
            body.setLayoutParams(bp);
        }
        // Reicht die Hoehe nicht (niedriges Handy, grosse Schrift), geht zuerst die Beschreibung, dann die zweite Zeile des Titels, zuletzt die Nummer der
        // Folge: Ueberschrift, Titel, Knoepfe und Frist bleiben ganz im Bild
        text.setVisibility(text.length() > 0 ? VISIBLE : GONE);
        title.setMaxLines(2);
        label.setVisibility(label.length() > 0 ? VISIBLE : GONE);
        if (bodyHeight(maxW) > height - dp(32)) text.setVisibility(GONE);
        if (bodyHeight(maxW) > height) title.setMaxLines(1);
        if (bodyHeight(maxW) > height) label.setVisibility(GONE);
        invalidate();
    }

    /** So hoch waere die Spalte, wenn sie allen Platz haette. */
    private int bodyHeight(int width) {
        body.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        return body.getMeasuredHeight();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        path.reset();
        path.setFillType(Path.FillType.EVEN_ODD);
        path.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
        if (hole != null) {
            holeBox.set(hole);
            path.addRoundRect(holeBox, dp(18), dp(18), Path.Direction.CW);
        }
        canvas.drawPath(path, backdrop);
        if (hole != null) canvas.drawRoundRect(holeBox, dp(18), dp(18), ring);
        super.onDraw(canvas);
    }

    void show() {
        if (getVisibility() == VISIBLE) return;
        setAlpha(0f);
        setVisibility(VISIBLE);
        animate().alpha(1f).setDuration(360).start();
        play.requestFocus();
    }

    void dismiss() {
        play.setProgress(null);
        animate().cancel();
        setVisibility(GONE);
    }

    /** Bild der naechsten Folge im Hintergrund laden (Kopfzeile Authorization wie beim Strom); nur das zuletzt verlangte wird gesetzt. */
    private void loadImage(String url, String auth) {
        if (url.equals(imageUrl)) return;
        imageUrl = url;
        thumb.setImageDrawable(null);
        if (url.isEmpty()) return;
        IO.execute(() -> {
            Bitmap bmp = fetch(url, auth);
            main.post(() -> {
                if (url.equals(imageUrl) && bmp != null) thumb.setImageBitmap(bmp);
            });
        });
    }

    private static Bitmap fetch(String url, String auth) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false); // das Token geht nur an den angemeldeten Server
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            if (auth != null && !auth.isEmpty()) c.setRequestProperty("Authorization", auth);
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream()) {
                return BitmapFactory.decodeStream(in);
            }
        } catch (Exception e) {
            return null; // ohne Bild: die Flaeche bleibt
        } finally {
            if (c != null) c.disconnect();
        }
    }

    void release() {
        imageUrl = "";
        main.removeCallbacksAndMessages(null);
    }
}
