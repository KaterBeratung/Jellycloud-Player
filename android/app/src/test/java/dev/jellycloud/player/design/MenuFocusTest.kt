package dev.jellycloud.player.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Menues mit Untermenues auf dem Fernseher (Plan-Apple-B147 U7): welches Untermenue offen ist und aus welchem man zurueckkam (`SubmenuState`), und
 * welche Zeile der Karte den Fokus bekommt, wenn ihre Zeilen erscheinen (`PanelFocus`).
 */
class MenuFocusTest {
    private enum class Sub { GENRE, LETTERS }

    /** "Zurueck" schliesst eine Ebene und merkt, woher; im Hauptmenue nimmt es nichts an (dann schliesst die Karte). */
    @Test fun zurueckJeEbene() {
        val state = SubmenuState<Sub>()
        assertFalse("Hauptmenue: Zurueck gehoert der Karte", state.back())
        state.open(Sub.LETTERS)
        assertEquals(Sub.LETTERS, state.sub)
        assertNull("noch nirgends zurueckgekommen", state.from)
        assertTrue(state.back())
        assertNull(state.sub)
        assertEquals("der Eintrag des Untermenues bekommt den Fokus", Sub.LETTERS, state.from)
        assertFalse("wieder im Hauptmenue", state.back())
        // In ein anderes Untermenue und zurueck: dessen Eintrag
        state.open(Sub.GENRE)
        assertTrue(state.back())
        assertEquals(Sub.GENRE, state.from)
    }

    /** Das Menue geht neu auf: Hauptmenue, der Fokus wie beim ersten Oeffnen (nicht mehr auf dem Eintrag von vorhin). */
    @Test fun neuGeoeffnet() {
        val state = SubmenuState<Sub>()
        state.open(Sub.GENRE)
        state.back()
        state.open(Sub.LETTERS)
        state.reset()
        assertNull(state.sub)
        assertNull(state.from)
    }

    /** Ohne Wahl die erste Zeile; die gewaehlte geht vor; die, zu der man aus ihrem Untermenue zurueckkehrt, vor beiden. */
    @Test fun rangDerZeilen() {
        val first = Any()
        val checked = Any()
        val entry = Any()
        val later = Any()
        val focus = PanelFocus()
        focus.offer(first, PanelFocus.PLAIN)
        focus.offer(later, PanelFocus.PLAIN)
        assertSame("die erste Zeile", first, focus.owner)
        focus.offer(checked, PanelFocus.CHECKED)
        assertSame("die gewaehlte", checked, focus.owner)
        focus.offer(entry, PanelFocus.RETURN)
        assertSame("zurueck aus dem Untermenue", entry, focus.owner)
        // Jede Zeile bietet sich bei jedem Neuaufbau wieder an: es bleibt dabei
        focus.offer(first, PanelFocus.PLAIN)
        focus.offer(checked, PanelFocus.CHECKED)
        assertSame(entry, focus.owner)
    }

    /** Geht die Zeile mit dem Vorrang (die Zeilen wechseln), beginnt die Wahl neu: die naechste, die sich anbietet, auch ohne Haken. */
    @Test fun zeileGeht() {
        val entry = Any()
        val next = Any()
        val focus = PanelFocus()
        focus.offer(entry, PanelFocus.RETURN)
        focus.release(next)
        assertSame("eine andere Zeile gibt nichts frei", entry, focus.owner)
        focus.release(entry)
        assertNull(focus.owner)
        focus.offer(next, PanelFocus.PLAIN)
        assertSame(next, focus.owner)
    }
}
