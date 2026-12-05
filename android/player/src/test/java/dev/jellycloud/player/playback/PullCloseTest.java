package dev.jellycloud.player.playback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Regeln des Herunterwischens (PullClose), dieselben Faelle wie PlayerPullCloseTests der Apple-App (Build 112). */
public class PullCloseTest {
    @Test
    public void beginntNurUeberwiegendNachUnten() {
        assertTrue(PullClose.begins(4, 20));
        assertFalse(PullClose.begins(20, 20)); // genau schraeg: nicht
        assertFalse(PullClose.begins(30, 10)); // seitlich (Spulen per Wisch, Zeitleiste)
        assertFalse(PullClose.begins(0, -20)); // nach oben
    }

    @Test
    public void schliesstWeitOderSchnellUndNichtZurueck() {
        assertTrue("weit genug", PullClose.closes(110, 0));
        assertFalse("zu kurz und langsam", PullClose.closes(80, 50));
        // Kurzer, schneller Wisch: 60 dp mit 600 dp/s ergeben rund 360 dp voraussichtlich
        assertTrue("schneller Wisch", PullClose.closes(60, 600));
        assertFalse("weit, aber zurueck nach oben", PullClose.closes(200, -300));
        assertTrue("weit, langsam nach oben unter der Schwelle", PullClose.closes(200, -100));
        assertFalse("nach oben gezogen", PullClose.closes(-10, 2000));
    }

    @Test
    public void kleinerRundBedienungAus() {
        assertEquals(1f, PullClose.scale(0), 1e-6);
        assertEquals(0.91f, PullClose.scale(250), 1e-6);
        assertEquals(0.82f, PullClose.scale(800), 1e-6); // hoechstens 18 %
        assertEquals(1f, PullClose.scale(-30), 1e-6);
        assertEquals(10f, PullClose.cornerRadius(40), 1e-6);
        assertEquals(22f, PullClose.cornerRadius(300), 1e-6);
        assertEquals(0.5f, PullClose.controlsOpacity(35), 1e-6);
        assertEquals(0f, PullClose.controlsOpacity(70), 1e-6);
    }

    @Test
    public void federMitDemTempoDesFingers() {
        assertEquals(0f, PullClose.springVelocity(0.5f, 500), 1e-6);
        assertEquals(-5f, PullClose.springVelocity(100, 500), 1e-6); // zieht noch nach unten: erst weg von der Ruhelage
        assertEquals(30f, PullClose.springVelocity(10, -1000), 1e-6); // begrenzt
        // Ohne Tempo: von 1 gleichmaessig nach 0, nach der Dauer fast in Ruhe
        assertEquals(1f, PullClose.settleRemaining(0, 0), 1e-6);
        float mid = PullClose.settleRemaining(0.1f, 0);
        assertTrue(mid > 0f && mid < 1f);
        assertTrue(PullClose.settleRemaining(PullClose.SETTLE_S, 0) < 0.02f);
        assertTrue(PullClose.settleRemaining(0.6f, 0) < 0.001f);
        // Finger noch nach unten: der Rest steigt zuerst ueber 1
        assertTrue(PullClose.settleRemaining(0.01f, -20) > 1f);
    }
}
