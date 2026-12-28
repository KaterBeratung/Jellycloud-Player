package dev.jellycloud.player.playback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/**
 * SkipRules ist die Nachbildung von createSkipEngine aus src/shared/player-rules.js (Windows). Die Faelle hier sind dieselben wie in
 * test/player-rules.test.js, damit beide Player sich gleich verhalten (Plan P22, E10). Folge von 1500 s: Rueckblick 0-40, Intro 60-150,
 * Vorschau 1400-1420, Abspann bis ans Ende 1440-1500. Laeuft auf dem Rechner (gradlew testReleaseUnitTest), ohne org.json.
 */
public class SkipRulesTest {
    private static final double D = 1500;
    private static final List<SkipRules.Segment> SEGS = Arrays.asList(
        new SkipRules.Segment("Recap", 0, 40),
        new SkipRules.Segment("Intro", 60, 150),
        new SkipRules.Segment("Preview", 1400, 1420),
        new SkipRules.Segment("Outro", 1440, 1500)
    );

    private static SkipRules.Prefs prefs() {
        return new SkipRules.Prefs();
    }

    private static SkipRules.Result tick(SkipRules e, double t, SkipRules.Prefs p) {
        return e.tick(t, D, SEGS, p, true, false, false);
    }

    @Test
    public void nurIntroBekommtEinenKnopf() {
        SkipRules e = new SkipRules();
        SkipRules.Prefs p = prefs();
        SkipRules.Result r = tick(e, 70, p);
        assertEquals("Intro", r.button);
        assertEquals(-1, r.timerStart, 0);
        assertNull(r.skip);
        assertNull(r.countdown);
        assertNull("die letzte Sekunde zaehlt nicht mehr", tick(e, 149.5, p).button);
        assertNull("Rueckblick aus", tick(e, 10, p).segment);
        p.recap = "button";
        assertNull("Rueckblick hat keinen Knopf", tick(e, 10, p).segment);
        SkipRules.Prefs off = prefs();
        off.intro = "off";
        assertNull(tick(e, 70, off).button);
        SkipRules.Prefs preview = prefs();
        preview.preview = "auto";
        assertNull("Vorschau ohne Knopf, auch wenn automatisch", tick(new SkipRules(), 1410, preview).button);
        assertEquals("off", prefs().mode("Commercial"));
    }

    @Test
    public void automatischFuelltDenKnopfUndSpringtEinmal() {
        SkipRules e = new SkipRules();
        SkipRules.Prefs p = prefs();
        p.intro = "auto";
        p.delay = 8;
        SkipRules.Result a = tick(e, 60, p);
        assertEquals("Intro", a.button);
        assertEquals(60, a.timerStart, 0);
        assertEquals(8, a.timerDuration, 0);
        assertEquals("der Timer laeuft weiter", 60, tick(e, 64, p).timerStart, 0);
        SkipRules.Result done = tick(e, 68.2, p);
        assertNotNull(done.skip);
        assertEquals(150, done.skip.end, 0);
        assertNull(done.button);
        SkipRules.Result back = tick(e, 70, p);
        assertEquals("zurueckgesprungen: nur der Knopf", "Intro", back.button);
        assertEquals("kein zweiter Timer", -1, back.timerStart, 0);
        assertNull(back.skip);
    }

    @Test
    public void sofortTimerGrenzeUndRueckblick() {
        SkipRules.Prefs now = prefs();
        now.intro = "auto";
        now.delay = 0;
        assertEquals(150, tick(new SkipRules(), 61, now).skip.end, 0);
        SkipRules.Prefs late = prefs();
        late.intro = "auto";
        late.delay = 10;
        assertEquals("hoechstens bis kurz vor das Ende", 2, tick(new SkipRules(), 147, late).timerDuration, 0);
        SkipRules e = new SkipRules();
        SkipRules.Prefs recap = prefs();
        recap.recap = "auto";
        recap.delay = 3;
        assertNull(tick(e, 5, recap).skip);
        SkipRules.Result r = tick(e, 8.1, recap);
        assertEquals("Recap", r.skip.type);
        assertEquals(40, r.skip.end, 0);
    }

    @Test
    public void tasteUeberspringenMerktSichDenAbschnitt() {
        SkipRules f = new SkipRules();
        SkipRules.Prefs p = prefs();
        p.intro = "auto";
        assertEquals(150, f.skipPressed(80, D, SEGS, p, true), 0);
        assertEquals("nach dem Druck kein Timer mehr", -1, tick(f, 80, p).timerStart, 0);
        assertEquals("ausserhalb eines Abschnitts nichts", -1, f.skipPressed(200, D, SEGS, prefs(), true), 0);
    }

    @Test
    public void countdownImAbspann() {
        SkipRules e = new SkipRules();
        SkipRules.Result r = tick(e, 1441, prefs());
        assertEquals("start", r.countdown);
        assertEquals(10, r.countdownSeconds);
        assertTrue(r.countdownInCredits);
        assertNull("laeuft schon", tick(e, 1442, prefs()).countdown);
        assertTrue(e.countdownInCredits());
        int[][] cases = { { 0, 5 }, { 3, 5 }, { 8, 8 }, { 10, 10 } };
        for (int[] c : cases) {
            SkipRules.Prefs p = prefs();
            p.outro = "auto";
            p.delay = c[0];
            assertEquals("Wartezeit " + c[0], c[1], tick(new SkipRules(), 1441, p).countdownSeconds);
        }
        assertEquals("nie laenger, als der Abspann noch dauert", 5, tick(new SkipRules(), 1495, prefs()).countdownSeconds);
        assertEquals(5, SkipRules.creditsSeconds(prefs(), 1498.5, D));
        assertEquals(10, SkipRules.creditsSeconds(prefs(), 1430, D));
    }

    @Test
    public void keinCountdownImAbspann() {
        assertNull("ohne naechste Folge", new SkipRules().tick(1450, D, SEGS, prefs(), false, false, false).countdown);
        SkipRules.Prefs manual = prefs();
        manual.autoplayNext = false;
        assertNull("ohne Naechste Folge automatisch", tick(new SkipRules(), 1450, manual).countdown);
        SkipRules.Prefs off = prefs();
        off.outro = "off";
        assertNull("Abspann aus", tick(new SkipRules(), 1450, off).countdown);
        assertNull("angehalten", new SkipRules().tick(1450, D, SEGS, prefs(), true, true, false).countdown);
        List<SkipRules.Segment> scene = Collections.singletonList(new SkipRules.Segment("Outro", 1400, 1460));
        assertNull("danach noch eine Szene", new SkipRules().tick(1450, D, scene, prefs(), true, false, false).countdown);
        assertNull("Dauer unbekannt", new SkipRules().tick(1450, 0, SEGS, prefs(), true, false, false).countdown);
    }

    @Test
    public void zurueckspringenAnhaltenAusblenden() {
        SkipRules e = new SkipRules();
        tick(e, 1441, prefs());
        assertEquals("vor den Abspann gesprungen", "hide", tick(e, 1300, prefs()).countdown);
        assertFalse(e.countdownRunning());
        assertEquals("wieder im Abspann: neu", "start", tick(e, 1441, prefs()).countdown);
        assertEquals("hide", e.paused());
        assertNull("ausgeblendet: kommt im Abspann nicht wieder", tick(e, 1450, prefs()).countdown);
        assertEquals("am Ende kommt er wieder", "start", e.ended(true, prefs()));
        assertFalse(e.countdownInCredits());
        SkipRules f = new SkipRules();
        tick(f, 1441, prefs());
        assertEquals("Ausblenden im Abspann", "hide", f.cancel());
        assertNull(tick(f, 1445, prefs()).countdown);
        assertNull("ohne Countdown nichts", f.paused());
    }

    @Test
    public void pauseAmEndeHaeltDieNaechsteFolgeAuf() {
        SkipRules e = new SkipRules();
        assertFalse("ohne Countdown heisst \"Weiter\" weiterspielen", e.resumed());
        e.ended(true, prefs());
        assertFalse("er laeuft: nichts ist aufgehalten", e.resumed());
        assertEquals("hold", e.paused());
        assertTrue("der Bildschirm \"Naechste Folge\" bleibt stehen", e.countdownRunning() && e.countdownHeld());
        assertNull("zweimal Pause ist einmal", e.paused());
        assertNull("eine Zeitmeldung aendert nichts", e.tick(1499.9, D, SEGS, prefs(), true, true, true).countdown);
        assertTrue("\"Weiter\": die naechste Folge", e.resumed());
        assertFalse(e.countdownRunning());
        assertFalse("nur einmal", e.resumed());
        SkipRules f = new SkipRules();
        tick(f, 1441, prefs());
        f.ended(true, prefs());
        assertEquals("lief er schon im Abspann, gilt die Pause am Ende der naechsten Folge", "hold", f.paused());
        assertNull("\"Ausblenden\" gilt dort nicht mehr", f.cancel());
        assertTrue("er steht weiter", f.countdownHeld());
    }

    @Test
    public void derHaltGehtMitDemCountdown() {
        SkipRules e = new SkipRules();
        e.ended(true, prefs());
        e.paused();
        e.dropCountdown();
        assertFalse("neu geladen, vom Ende zurueckgesprungen, \"Abspielen\"", e.countdownHeld() || e.resumed() || e.recount());
        assertEquals("am erneuten Ende beginnt ein neuer", "start", e.ended(true, prefs()));
        assertFalse("und er laeuft", e.countdownHeld());
        e.paused();
        assertTrue("wieder vorn, ohne dass jemand \"Weiter\" gedrueckt hat: von vorn", e.recount());
        assertTrue(e.countdownRunning() && !e.countdownHeld());
        assertFalse("\"Weiter\" startet dann nichts mehr", e.resumed());
        assertFalse("ein laufender beginnt nicht neu", e.recount());
    }

    @Test
    public void endeDerFolge() {
        SkipRules e = new SkipRules();
        tick(e, 1441, prefs());
        assertEquals("continue", e.ended(true, prefs()));
        assertTrue(e.countdownRunning());
        assertFalse(e.countdownInCredits());
        assertNull("ein Klick aus dem Abspann, der erst jetzt ankommt", e.cancel());
        assertTrue(e.countdownRunning());
        SkipRules f = new SkipRules();
        assertEquals("close", f.ended(false, prefs()));
        SkipRules.Prefs manual = prefs();
        manual.autoplayNext = false;
        assertEquals("close", f.ended(true, manual));
        SkipRules g = new SkipRules();
        assertEquals("start", g.ended(true, prefs()));
        g.dropCountdown();
        assertFalse(g.countdownRunning());
        assertNull(g.cancel());
    }

    @Test
    public void ueberspringenImAbspannUndNeuladen() {
        SkipRules e = new SkipRules();
        tick(e, 1441, prefs());
        assertEquals("naechste Folge", -2, e.skipPressed(1442, D, SEGS, prefs(), true), 0);
        e.dropCountdown();
        assertFalse(e.countdownRunning());
        assertEquals("nicht als ausgeblendet gemerkt", "start", tick(e, 1443, prefs()).countdown);
        SkipRules f = new SkipRules();
        assertEquals("ohne Countdown ans Ende des Abspanns", 1500, f.skipPressed(1441, D, SEGS, prefs(), false), 0);
    }

    @Test
    public void unbekannteWerteFallenAufDenStandard() {
        SkipRules.Prefs p = prefs();
        assertEquals("button", p.mode("Intro"));
        assertEquals("button", p.mode("Outro"));
        assertEquals("off", p.mode("Recap"));
        assertEquals("off", p.mode("Preview"));
        assertEquals(5, p.delay);
        assertEquals(5, p.countdown);
        assertEquals(10, p.creditsCountdown);
    }
}
