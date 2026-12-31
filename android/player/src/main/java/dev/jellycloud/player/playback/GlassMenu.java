package dev.jellycloud.player.playback;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.IntConsumer;

/**
 * Auswahl im Player (Tonspur, Untertitel, Qualitaet und Bildformat, Tempo) als Glas-Karte wie die Panels unter Windows (src/player/player.css .pop,
 * .opt, .opt.sel): je Abschnitt eine Ueberschrift und Eintraege mit rundem Haken, der gewaehlte in der Akzentfarbe. Sie liegt im Fenster des Players
 * (kein eigenes Fenster: die Systemleisten bleiben weg) oben rechts unter der Kapsel; Tippen daneben oder Zurueck schliesst sie. Schon beim
 * Schliessen nimmt sie nichts mehr an.
 */
final class GlassMenu extends FrameLayout {
    /** Ein Abschnitt der Karte: Ueberschrift, Eintraege (details: zweite Zeile, null ohne), der gewaehlte (-1: keiner) und was eine Wahl tut. */
    static final class Section {
        final String title;
        final String[] labels;
        final String[] details;
        final int checked;
        final IntConsumer onPick;
        /** Zeile unter der Ueberschrift, die sich nicht waehlen laesst; null: keine. */
        String note;

        Section(String title, String[] labels, String[] details, int checked, IntConsumer onPick) {
            this.title = title;
            this.labels = labels;
            this.details = details;
            this.checked = checked;
            this.onPick = onPick;
        }
    }

    private final float d;
    private final LinearLayout card;
    private final LinearLayout list;
    private boolean closing;
    private Runnable onClosed;
    private Section[] shown;
    /** Was vor dem Oeffnen den Fokus hatte (bekommt ihn beim Schliessen zurueck). */
    private View returnFocus;

    GlassMenu(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        setBackgroundColor(0x40000000);
        setClickable(true);
        setOnClickListener(v -> dismiss());
        setFocusable(false); // klickbar macht sonst fokussierbar: der dunkle Grund selbst ist kein Ziel der Fernbedienung

        card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.panel(28 * d, d));
        card.setPadding(dp(8), dp(8), dp(8), dp(8));
        card.setClickable(true); // Tippen auf die Karte schliesst nicht
        card.setFocusable(false);
        ScrollView scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        // Eine Liste, die nicht ganz passt (viele Spuren; Qualitaet und Bildformat im Querformat des Handys), laeuft am Rand aus, solange dort noch
        // etwas folgt: ohne Scrollbalken der einzige Hinweis, wenn der Rand genau zwischen zwei Eintraege faellt
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(32));
        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        card.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(card, new FrameLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    boolean isOpen() {
        return getParent() != null && !closing;
    }

    /**
     * Fuellt und zeigt die Karte in parent. top/end: Abstand vom oberen und rechten Rand (unter der Kapsel), maxHeight: Platz bis zum unteren Rand.
     * Die Wahl bekommt der Abschnitt mit dem Index darin; closed laeuft nach jedem Schliessen (auch ohne Wahl).
     */
    void show(ViewGroup parent, Section[] sections, int accent, int top, int end, int maxHeight, Runnable closed) {
        onClosed = closed;
        shown = sections;
        list.removeAllViews();
        // Wohin Fokus und Blick beim Oeffnen gehen: der gewaehlte Eintrag des ersten Abschnitts, ohne einen sein erster
        View first = null;
        View chosen = null;
        for (int s = 0; s < sections.length; s++) {
            final Section section = sections[s];
            list.addView(header(section.title, s > 0));
            if (section.note != null) list.addView(note(section.note));
            for (int i = 0; i < section.labels.length; i++) {
                View row = option(s, i, accent);
                list.addView(row);
                if (s == 0 && i == 0) first = row;
                if (s == 0 && i == section.checked) chosen = row;
            }
        }
        final View focusRow = chosen != null ? chosen : first;
        final View seen = chosen;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) card.getLayoutParams();
        lp.topMargin = top;
        lp.rightMargin = end;
        // links bleibt nur ein schmaler Rand: rechts steht die Karte buendig mit der Kapsel, daneben die Lautstaerke
        lp.width = Math.min(dp(320), Math.max(dp(220), parent.getWidth() - end - dp(12)));
        card.setLayoutParams(lp);
        // Hoehe der Liste begrenzen: die Karte endet ueber dem unteren Rand, der Rest scrollt
        ScrollView scroll = (ScrollView) list.getParent();
        scroll.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
        card.measure(MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        if (card.getMeasuredHeight() > maxHeight) scroll.getLayoutParams().height = Math.max(dp(120), maxHeight - card.getPaddingTop() - card.getPaddingBottom());

        closing = false;
        View had = parent.findFocus();
        returnFocus = had != null && !isInside(had) ? had : returnFocus;
        if (getParent() == null) parent.addView(this, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Fernbedienung: der Fokus springt in die Karte (auf den gewaehlten Eintrag); im Touch-Modus tut requestFocus nichts
        post(() -> {
            if (focusRow != null && !closing) focusRow.requestFocus();
        });
        setAlpha(0f);
        card.setPivotX(lp.width);
        card.setPivotY(0f);
        card.setScaleX(0.94f);
        card.setScaleY(0.94f);
        card.setTranslationY(-dp(8));
        animate().alpha(1f).setDuration(180).start();
        card.animate().scaleX(1f).scaleY(1f).translationY(0f).setDuration(260).setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).start();
        // Der gewaehlte Eintrag ist zu sehen, auch in einer langen Liste
        if (seen != null) scroll.post(() -> scroll.scrollTo(0, Math.max(0, seen.getTop() - dp(48))));
    }

    /**
     * Der eine Abschnitt der offenen Karte hat sich geaendert (Geraete kommen dazu): Zeilen, die gleich bleiben, bleiben dieselben Ansichten, unter dem
     * Finger springt nichts.
     */
    void update(Section section, int accent) {
        if (!isOpen()) return;
        boolean noted = shown[0].note != null;
        shown = new Section[] { section };
        if (noted) list.removeViewAt(1);
        if (section.note != null) list.addView(note(section.note), 1);
        int first = section.note != null ? 2 : 1;
        for (int i = 0; i < section.labels.length; i++) {
            View row = option(0, i, accent);
            View old = list.getChildAt(first + i);
            if (old != null && row.getTag().equals(old.getTag())) continue;
            if (old != null) list.removeViewAt(first + i);
            list.addView(row, first + i);
        }
        while (list.getChildCount() > first + section.labels.length) list.removeViewAt(list.getChildCount() - 1);
    }

    private TextView note(String text) {
        TextView n = new TextView(getContext());
        n.setText(text);
        n.setTextColor(0xC7FFFFFF);
        n.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        n.setPadding(dp(14), dp(4), dp(14), dp(10));
        n.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        return n;
    }

    /** Ueberschrift eines Abschnitts; ab dem zweiten mit etwas Luft zum Abschnitt davor. */
    private TextView header(String title, boolean following) {
        TextView h = new TextView(getContext());
        h.setText(title.toUpperCase(java.util.Locale.ROOT));
        h.setTextColor(0x99FFFFFF);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        h.setLetterSpacing(0.1f);
        h.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        h.setPadding(dp(14), dp(following ? 16 : 8), dp(14), dp(8));
        return h;
    }

    /** Schliessen; sofort ohne weitere Eingaben, die Ansicht verschwindet nach dem Ausblenden. */
    void dismiss() {
        if (closing || getParent() == null) return;
        closing = true;
        animate().cancel();
        card.animate().cancel();
        card.animate().scaleX(0.96f).scaleY(0.96f).setDuration(160).start();
        animate().alpha(0f).setDuration(160).withEndAction(this::detach).start();
        Runnable r = onClosed;
        onClosed = null;
        if (r != null) r.run();
    }

    /** Sofort weg, ohne Animation (Player schliesst oder laedt neu). */
    void dismissNow() {
        if (getParent() == null) return;
        boolean wasOpen = !closing;
        closing = true;
        animate().cancel();
        card.animate().cancel();
        detach();
        Runnable r = onClosed;
        onClosed = null;
        if (wasOpen && r != null) r.run();
    }

    private void detach() {
        ViewGroup p = (ViewGroup) getParent();
        if (p != null) p.removeView(this);
        // Der Fokus geht an den Knopf zurueck, der das Menue geoeffnet hat (Fernbedienung)
        View back = returnFocus;
        returnFocus = null;
        if (back != null && back.isAttachedToWindow() && back.isShown()) back.requestFocus();
    }

    private boolean isInside(View v) {
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == this) return true;
        return v == this;
    }

    /** Der Fokus bleibt in der Karte: die Fernbedienung erreicht nichts hinter dem Menue (CLAUDE.md: Verdecktes nimmt keine Eingaben an). */
    @Override
    public View focusSearch(View focused, int direction) {
        View next = super.focusSearch(focused, direction);
        return next != null && isInside(next) ? next : focused;
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        return closing || super.dispatchTouchEvent(ev); // beim Ausblenden schluckt sie alles, ohne zu reagieren
    }

    private View option(int s, int which, int accent) {
        Section section = shown[s];
        String label = section.labels[which];
        String detail = section.details == null ? null : section.details[which];
        boolean selected = which == section.checked;
        LinearLayout row = new LinearLayout(getContext());
        row.setTag(label + "\n" + detail + "\n" + selected);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        // Unter einem Hinweis steht nichts zur Wahl ("Erneut suchen"): kein Ring, buendig mit ihm
        boolean plain = section.note != null;
        row.setPadding(dp(plain ? 14 : 10), dp(8), dp(14), dp(8));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> {
            if (closing) return;
            dismiss();
            shown[s].onPick.accept(which);
        });
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(20 * d);
        mask.setColor(Color.WHITE);
        android.content.res.ColorStateList ripple = android.content.res.ColorStateList.valueOf(0x33FFFFFF);
        row.setBackground(new android.graphics.drawable.RippleDrawable(ripple, selected ? Glass.selected(accent, 20 * d, d) : null, mask));
        row.setContentDescription(label + (detail == null || detail.isEmpty() ? "" : ", " + detail));
        row.setSelected(selected);

        // Runder Haken: gewaehlt gefuellt in der Akzentfarbe, sonst ein heller Ring
        ImageView ck = new ImageView(getContext());
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        if (selected) {
            dot.setColor(accent);
            ck.setImageResource(R.drawable.jc_ic_check);
            ck.setColorFilter(inkOn(accent));
        } else {
            dot.setColor(Color.TRANSPARENT);
            dot.setStroke(Math.max(1, Math.round(1.5f * d)), 0x38FFFFFF);
        }
        ck.setBackground(dot);
        ck.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(dp(22), dp(22));
        cl.rightMargin = dp(12);
        if (!plain) row.addView(ck, cl);

        LinearLayout tx = new LinearLayout(getContext());
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView lb = new TextView(getContext());
        lb.setText(label);
        lb.setTextColor(Color.WHITE);
        lb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        lb.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        lb.setMaxLines(2); // lange Namen und Angaben (Tonspur mit eigenem Titel) brechen um, statt mitten darin zu enden
        lb.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(lb);
        if (detail != null && !detail.isEmpty()) {
            TextView sb = new TextView(getContext());
            sb.setText(detail);
            sb.setTextColor(0x9EFFFFFF);
            sb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            sb.setMaxLines(2);
            sb.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.addView(sb);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** Schwarz oder Weiss auf der Akzentfarbe, je nachdem, was besser lesbar ist. */
    private static int inkOn(int c) {
        double l = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0;
        return l > 0.6 ? 0xFF111111 : Color.WHITE;
    }
}
