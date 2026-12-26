package dev.jellycloud.player

import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.Navigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.SavedNav
import dev.jellycloud.player.ui.shell.ShellModel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Seitenstapel je Reiter (K4): Oeffnen, doppeltes Tippen, Zurueck, erneutes Tippen auf den Reiter, Profilwechsel, Sichern. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class NavigatorTest {
    @Test fun stapelJeReiter() {
        val nav = Navigator()
        nav.push(Page.Detail("a1"))
        nav.push(Page.Detail("a1")) // doppeltes Tippen: nur eine Seite
        assertEquals(2, nav.stack().size)
        nav.select(MainTab.MOVIES)
        assertEquals(1, nav.stack().size)
        nav.push(Page.Detail("b2"))
        nav.select(MainTab.HOME)
        assertEquals(Page.Detail("a1"), nav.top.page) // Start behaelt seine Seite
        val kept = nav.top
        assertTrue(nav.pop())
        assertEquals(kept, nav.leaving)
        nav.finishLeaving(kept)
        assertNull(nav.leaving)
        assertFalse(nav.pop()) // erste Seite bleibt
    }

    /** Titel und Kollektion im Kreis: liegt das Ziel direkt darunter, geht es zurueck, auch wenn die Seite dort anders benannt ist. */
    @Test fun zurueckStattStapeln() {
        val nav = Navigator()
        nav.openOrReturn(Page.Detail("film"))
        nav.openOrReturn(Page.Detail("kollektion", "Meridian-Reihe"))
        nav.openOrReturn(Page.Detail("kollektion", "Meridian-Reihe")) // doppeltes Tippen
        nav.push(Page.Detail("zweiter"))
        nav.openOrReturn(Page.Detail("kollektion"))
        assertEquals(listOf(Page.Root(MainTab.HOME), Page.Detail("film"), Page.Detail("kollektion", "Meridian-Reihe")), nav.stack().map { it.page })
    }

    @Test fun erneutesTippen() {
        val nav = Navigator()
        nav.push(Page.Detail("a1"))
        nav.push(Page.Person("p1"))
        val before = nav.reselect
        nav.select(MainTab.HOME) // auf einer Unterseite: zurueck zur ersten Seite
        assertEquals(1, nav.stack().size)
        nav.select(MainTab.HOME) // auf der ersten Seite: Zeichen fuer sie
        assertEquals(before + 1, nav.reselect)
    }

    @Test fun drehenLaesstDieStapelStehenEinAnderesProfilNicht() {
        val shell = ShellModel()
        val nav = shell.navigator(1)
        nav.select(MainTab.SEARCH)
        nav.push(Page.Detail("x"))
        val page = nav.top
        assertSame("Neu gebautes Fenster, dasselbe Profil: dieselben Stapel", nav, shell.navigator(1))
        assertTrue(page.scope.isActive)

        val other = shell.navigator(2)
        assertEquals(MainTab.HOME, other.tab)
        assertTrue(MainTab.entries.all { other.stack(it).size == 1 })
        assertFalse("Die Arbeit der alten Seiten ist zu Ende", page.scope.isActive)
        assertTrue("Keine Nummer kommt zweimal vor", other.stacks.values.flatten().all { it.key > page.key })
    }

    /** Nur `push` laesst eine Seite hereinfahren; ein anderer Reiter und Zurueck zeigen eine, die schon steht. */
    @Test fun nurOeffnenFaehrtHerein() {
        val nav = Navigator()
        assertNull(nav.entering)
        nav.push(Page.Settings)
        assertEquals(nav.top.key, nav.entering)
        nav.push(Page.SettingsAppearance)
        assertEquals(nav.top.key, nav.entering)
        nav.pop()
        assertNotEquals(nav.top.key, nav.entering)
        nav.select(MainTab.MOVIES)
        nav.select(MainTab.HOME)
        assertNotEquals(nav.top.key, nav.entering)
    }

    @Test fun arbeitGehoertZurSeite() {
        val page = Navigator().top
        var runs = 0
        val first = page.work("laden", "a") { runs++; awaitCancellation() }
        assertSame("Derselbe Schluessel: sie laeuft weiter", first, page.work("laden", "a") { runs++ })
        val second = page.work("laden", "b") { runs++ }
        assertTrue("Ein anderer Schluessel bricht sie ab", first.isCancelled)
        assertSame("Auch die fertige bleibt stehen", second, page.work("laden", "b") { runs++ })
        page.work("laden", "b", again = true) { runs++ }
        assertEquals(3, runs)
    }

    @Test fun sichernUndWiederherstellen() {
        val nav = Navigator()
        nav.push(Page.Detail("a1", "Film"))
        nav.select(MainTab.SHOWS)
        nav.push(Page.Library("v1", "Serien"))
        val back = JellyJson.decodeFromString(SavedNav.serializer(), JellyJson.encodeToString(SavedNav.serializer(), nav.snapshot()))
        val restored = Navigator(back)
        assertEquals(MainTab.SHOWS, restored.tab)
        assertEquals(Page.Library("v1", "Serien"), restored.top.page)
        assertEquals(listOf(Page.Root(MainTab.HOME), Page.Detail("a1", "Film")), restored.stack(MainTab.HOME).map { it.page })
        // Unter ihrer Nummer liegt, was die Seite gesichert hat (Rollposition): sie muss dieselbe bleiben, neue Seiten bekommen eine andere
        assertEquals(nav.stack(MainTab.HOME).map { it.key }, restored.stack(MainTab.HOME).map { it.key })
        restored.push(Page.Detail("neu"))
        assertTrue(nav.stacks.values.flatten().none { it.key == restored.top.key })
    }
}
