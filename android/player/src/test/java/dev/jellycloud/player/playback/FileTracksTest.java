package dev.jellycloud.player.playback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Direct Play: Spuren der Datei und ihre Nummern bei Jellyfin (FileTracks). Eine Datei mit Video (0), zwei Tonspuren (1, 2) und zwei Untertiteln
 * (3, 4), daneben ein Untertitel aus einer eigenen Datei (5). Laeuft auf dem Rechner, ohne org.json.
 */
public class FileTracksTest {
    private static final FileTracks MAP = new FileTracks(new int[] { 1, 2 }, new int[] { 3, 4 });

    @Test
    public void spurAnIhrerStelle() {
        assertEquals(1, MAP.streamIndex(true, 0, 2));
        assertEquals(2, MAP.streamIndex(true, 1, 2));
        assertEquals(3, MAP.streamIndex(false, 0, 2));
        assertEquals(4, MAP.streamIndex(false, 1, 2));
    }

    @Test
    public void andereZahlAnSpurenGiltNicht() {
        // Media3 sieht eine Spur mehr (Untertitel im Bild) oder eine weniger (Format, das es nicht liest): keine Zuordnung
        assertEquals(FileTracks.UNKNOWN, MAP.streamIndex(false, 0, 3));
        assertEquals(FileTracks.UNKNOWN, MAP.streamIndex(true, 0, 1));
        assertEquals(FileTracks.UNKNOWN, MAP.streamIndex(true, 2, 2));
        assertEquals(FileTracks.UNKNOWN, MAP.streamIndex(true, -1, 2));
        assertEquals(FileTracks.UNKNOWN, new FileTracks(new int[0], new int[0]).streamIndex(true, 0, 0));
    }

    /** Untertitel 4 und 6 blendet der Server aus: 4 fehlt in seiner Zaehlung, von 6 am Ende weiss er nichts. Media3 sieht alle vier. */
    @Test
    public void ausgeblendeteUntertitelHaltenIhreStelle() {
        FileTracks map = new FileTracks(new int[] { 1 }, new int[] { 3, FileTracks.UNKNOWN, 5 });
        assertEquals(3, map.streamIndex(false, 0, 4));
        assertEquals(FileTracks.UNKNOWN, map.streamIndex(false, 1, 4));
        assertEquals(5, map.streamIndex(false, 2, 4));
        assertEquals(FileTracks.UNKNOWN, map.streamIndex(false, 3, 4));
        assertEquals("ohne einen am Ende", 5, map.streamIndex(false, 2, 3));
        // Die Luecke war kein Untertitel (Daten, ein Anhang): Media3 sieht genau die, die der Server nennt
        assertEquals(3, map.streamIndex(false, 0, 2));
        assertEquals(5, map.streamIndex(false, 1, 2));
        assertEquals("zu wenige", FileTracks.UNKNOWN, map.streamIndex(false, 0, 1));
    }

    /** Nur dann ist klar, welche Spuren des Servers in der Datei fehlen (Zeilen im Menue, die er selbst liefern muss). */
    @Test
    public void passtDieZaehlung() {
        assertTrue(MAP.fits(true, 2));
        assertTrue("Media3 liest keine der Tonspuren", MAP.fits(true, 0));
        assertFalse(MAP.fits(true, 1));
        assertFalse(MAP.fits(false, 3));
        FileTracks hidden = new FileTracks(new int[] { 1 }, new int[] { 3, FileTracks.UNKNOWN, 5 });
        assertTrue(hidden.fits(false, 4));
        assertFalse(hidden.fits(false, 1));
        assertTrue("alle Untertitel der Datei ausgeblendet", new FileTracks(new int[] { 1 }, new int[0]).fits(false, 3));
    }

    @Test
    public void untertitelNebenDemVideo() {
        assertEquals("jellyfin-stream:5", FileTracks.externalId(5));
        assertNull(FileTracks.externalId(-1));
        assertEquals(5, FileTracks.externalIndex(FileTracks.externalId(5)));
        // Media3 stellt der Kennung beim Zusammenfuehren die Nummer der Quelle voran
        assertEquals(5, FileTracks.externalIndex("1:" + FileTracks.externalId(5)));
        assertEquals(0, FileTracks.externalIndex("2:jellyfin-stream:0"));
    }

    @Test
    public void spurDerDateiTraegtKeineNummer() {
        assertEquals(FileTracks.UNKNOWN, FileTracks.externalIndex(null));
        assertEquals(FileTracks.UNKNOWN, FileTracks.externalIndex(""));
        assertEquals(FileTracks.UNKNOWN, FileTracks.externalIndex("0:3"));
        assertEquals(FileTracks.UNKNOWN, FileTracks.externalIndex("jellyfin-stream:"));
        assertEquals(FileTracks.UNKNOWN, FileTracks.externalIndex("jellyfin-stream:x"));
        assertEquals(FileTracks.UNKNOWN, FileTracks.externalIndex("jellyfin-stream:-2"));
    }
}
