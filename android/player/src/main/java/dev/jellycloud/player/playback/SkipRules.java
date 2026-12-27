package dev.jellycloud.player.playback;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Regeln fuer Ueberspringen und "Naechste Folge" (Plan P22, Entscheidung E10 "Wie Apple, ueberall"). Nachbildung von createSkipEngine aus
 * src/shared/player-rules.js, die unter Windows gilt und dort mit Unit-Tests geprueft ist; Zeiten in Sekunden. Die Werte (Modi, Wartezeit, Laenge der
 * Countdowns) kommen von der Huelle (mobile/host-capacitor.js), die sie aus den Einstellungen und player-rules.js nimmt.
 *  - Ueber dem Bild nur "Intro ueberspringen" (bei "Automatisch" fuellt sich der Knopf, dann springt der Player).
 *  - Rueckblick und Vorschau nur automatisch (mit Meldung) oder gar nicht.
 *  - Abspann bis ans Ende und es gibt eine naechste Folge: Countdown schon im Abspann; sonst am Ende der Folge. "Pause" haelt die naechste Folge auf.
 */
final class SkipRules {
    static final class Segment {
        final String type;
        final double start;
        final double end;

        Segment(String type, double start, double end) {
            this.type = type;
            this.start = start;
            this.end = end;
        }

        boolean same(Segment o) {
            return o != null && type.equals(o.type) && start == o.start && end == o.end;
        }
    }

    /** Einstellungen fuer diese Wiedergabe. */
    static final class Prefs {
        String intro = "button";
        String outro = "button";
        String recap = "off";
        String preview = "off";
        int delay = 5;
        boolean autoplayNext = true;
        int countdown = 5;
        int creditsCountdown = 10;

        String mode(String type) {
            switch (type) {
                case "Intro":
                    return intro;
                case "Outro":
                    return outro;
                case "Recap":
                    return "auto".equals(recap) ? "auto" : "off";
                case "Preview":
                    return "auto".equals(preview) ? "auto" : "off";
                default:
                    return "off";
            }
        }

        static Prefs fromJson(String json) {
            Prefs p = new Prefs();
            try {
                JSONObject o = new JSONObject(json == null ? "{}" : json);
                p.intro = pick(o.optString("intro"), p.intro);
                p.outro = pick(o.optString("outro"), p.outro);
                p.recap = pick(o.optString("recap"), p.recap);
                p.preview = pick(o.optString("preview"), p.preview);
                p.delay = Math.max(0, Math.min(10, o.optInt("delay", p.delay)));
                p.autoplayNext = o.optBoolean("autoplayNext", p.autoplayNext);
                p.countdown = Math.max(3, o.optInt("countdown", p.countdown));
                p.creditsCountdown = Math.max(3, o.optInt("creditsCountdown", p.creditsCountdown));
            } catch (Exception ignored) {
                // Standardwerte
            }
            return p;
        }

        private static String pick(String v, String fallback) {
            return "button".equals(v) || "auto".equals(v) || "off".equals(v) ? v : fallback;
        }
    }

    /** Ergebnis einer Zeitmeldung. */
    static final class Result {
        Segment segment;
        /** "Intro", wenn der Knopf zu sehen ist, sonst null. */
        String button;
        /** Timer des automatischen Springens (Spielzeit), -1 ohne. */
        double timerStart = -1;
        double timerDuration = -1;
        /** Springen und melden. */
        Segment skip;
        /** "start" | "hide" | null */
        String countdown;
        int countdownSeconds;
        boolean countdownInCredits;
    }

    private final Set<String> autoSkipped = new HashSet<>();
    private String timerKey;
    private double timerStart;
    private double timerDuration;
    private boolean countdownOn;
    private boolean countdownInCredits;
    /** Am Ende der Folge mit "Pause" aufgehalten. */
    private boolean countdownHeld;
    private boolean creditsDismissed;

    static List<Segment> segmentsFromJson(String json) {
        List<Segment> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject s = a.getJSONObject(i);
                double start = s.optDouble("start", -1);
                double end = s.optDouble("end", -1);
                if (start >= 0 && end > start) out.add(new Segment(s.optString("type", ""), start, end));
            }
        } catch (Exception ignored) {
            // ohne Abschnitte
        }
        return out;
    }

    boolean countdownRunning() {
        return countdownOn;
    }

    boolean countdownInCredits() {
        return countdownOn && countdownInCredits;
    }

    boolean countdownHeld() {
        return countdownOn && countdownHeld;
    }

    private void startCountdown(boolean inCredits) {
        countdownOn = true;
        countdownInCredits = inCredits;
        countdownHeld = false;
    }

    static Segment active(List<Segment> segs, double t, Prefs p) {
        for (Segment s : segs) if (!"off".equals(p.mode(s.type)) && t >= s.start && t < s.end - 1) return s;
        return null;
    }

    static Segment credits(List<Segment> segs, double t, double duration, Prefs p, boolean hasNext) {
        if (!hasNext || !p.autoplayNext || duration <= 0) return null;
        for (Segment s : segs) {
            if ("Outro".equals(s.type) && !"off".equals(p.mode(s.type)) && t >= s.start && t < s.end && s.end >= duration - 5) return s;
        }
        return null;
    }

    static int creditsSeconds(Prefs p, double t, double duration) {
        int wanted = "auto".equals(p.mode("Outro")) ? Math.max(p.countdown, p.delay) : p.creditsCountdown;
        int left = (int) Math.floor(duration - t);
        return Math.max(3, Math.min(wanted, Math.max(left, p.countdown)));
    }

    private static String key(Segment s) {
        return String.format(Locale.ROOT, "%s|%.3f", s.type, s.start);
    }

    Result tick(double t, double duration, List<Segment> segs, Prefs p, boolean hasNext, boolean paused, boolean reachedEnd) {
        Result r = new Result();
        Segment seg = active(segs, t, p);
        Segment cr = credits(segs, t, duration, p, hasNext);
        if (cr != null) {
            if (!countdownOn && !creditsDismissed && !paused && !reachedEnd) {
                startCountdown(true);
                r.countdown = "start";
                r.countdownSeconds = creditsSeconds(p, t, duration);
                r.countdownInCredits = true;
            }
        } else if (countdownOn && countdownInCredits && !reachedEnd) {
            countdownOn = false;
            r.countdown = "hide";
        }
        if (seg != null && "auto".equals(p.mode(seg.type)) && !seg.same(cr)) {
            String k = key(seg);
            if (!autoSkipped.contains(k)) {
                if (!k.equals(timerKey)) {
                    timerKey = k;
                    timerStart = t;
                    timerDuration = Math.min(p.delay, Math.max(0.5, seg.end - 1 - t));
                }
                double prog = timerDuration <= 0 ? 1 : Math.min(1, Math.max(0, (t - timerStart) / timerDuration));
                if (prog >= 1) {
                    autoSkipped.add(k);
                    timerKey = null;
                    r.skip = seg;
                    seg = null;
                }
            }
        } else {
            timerKey = null;
        }
        r.segment = seg;
        if (seg != null && "Intro".equals(seg.type) && !countdownOn) {
            r.button = "Intro";
            if (timerKey != null) {
                r.timerStart = timerStart;
                r.timerDuration = timerDuration;
            }
        }
        return r;
    }

    /** "Ueberspringen": im Abspann mit laufendem Countdown "next", sonst das Ende des Abschnitts (Sekunden), -1 ohne Abschnitt. */
    double skipPressed(double t, double duration, List<Segment> segs, Prefs p, boolean hasNext) {
        Segment seg = active(segs, t, p);
        if (seg == null) return -1;
        if (countdownOn && countdownInCredits && seg.same(credits(segs, t, duration, p, hasNext))) return -2;
        autoSkipped.add(key(seg));
        timerKey = null;
        return seg.end;
    }

    /** Ende der Folge: "start" (Countdown am Ende), "continue" (er lief schon im Abspann) oder "close". */
    String ended(boolean hasNext, Prefs p) {
        if (!hasNext || !p.autoplayNext) return "close";
        if (countdownOn) {
            countdownInCredits = false;
            return "continue";
        }
        startCountdown(false);
        return "start";
    }

    /**
     * Angehalten: wer anhaelt, will nicht gleich in der naechsten Folge landen. Im Abspann verschwindet der Countdown ("hide", er kommt erst am Ende wieder), am
     * Ende der Folge bleibt er stehen ("hold"); null, wenn keiner laeuft.
     */
    String paused() {
        if (!countdownOn || countdownHeld) return null;
        if (!countdownInCredits) {
            countdownHeld = true;
            return "hold";
        }
        creditsDismissed = true;
        countdownOn = false;
        return "hide";
    }

    /** "Weiter": ist die naechste Folge aufgehalten, beginnt sie sofort, ohne neuen Countdown (true). */
    boolean resumed() {
        if (!countdownHeld()) return false;
        dropCountdown();
        return true;
    }

    /** Es geht weiter, ohne dass jemand "Weiter" gedrueckt hat (die App ist wieder vorn, der Anruf vorbei): ein aufgehaltener Countdown zaehlt von vorn (true). */
    boolean recount() {
        if (!countdownHeld()) return false;
        startCountdown(false);
        return true;
    }

    /** "Ausblenden" (im Abspann: "hide") bzw. "Schliessen" (am Ende: "close"); null ohne Countdown. */
    String cancel() {
        if (!countdownOn) return null;
        countdownOn = false;
        if (countdownInCredits) {
            creditsDismissed = true;
            return "hide";
        }
        return "close";
    }

    /**
     * Der Countdown endet, ohne als ausgeblendet zu gelten: abgelaufen bzw. "Abspielen" (countdownFinished unter Windows) oder derselbe Eintrag wird neu
     * geladen (dropCountdown).
     */
    void dropCountdown() {
        countdownOn = false;
    }
}
