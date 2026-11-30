package dev.jellycloud.player

import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.Navigator
import dev.jellycloud.player.ui.shell.Page
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun erneutesTippenUndProfilwechsel() {
        val nav = Navigator()
        nav.push(Page.Detail("a1"))
        nav.push(Page.Person("p1"))
        val before = nav.reselect
        nav.select(MainTab.HOME) // auf einer Unterseite: zurueck zur ersten Seite
        assertEquals(1, nav.stack().size)
        nav.select(MainTab.HOME) // auf der ersten Seite: Zeichen fuer sie
        assertEquals(before + 1, nav.reselect)
        nav.select(MainTab.SEARCH)
        nav.push(Page.Detail("x"))
        nav.resetAll()
        assertEquals(MainTab.HOME, nav.tab)
        assertTrue(MainTab.entries.all { nav.stack(it).size == 1 })
    }

    @Test fun sichernUndWiederherstellen() {
        val nav = Navigator()
        nav.push(Page.Detail("a1", "Film"))
        nav.select(MainTab.SHOWS)
        nav.push(Page.Library("v1", "Serien"))
        val text = JellyJson.encodeToString(ListSerializer(Page.serializer()), nav.snapshot().getValue(MainTab.HOME))
        val back = JellyJson.decodeFromString(ListSerializer(Page.serializer()), text)
        assertEquals(listOf(Page.Root(MainTab.HOME), Page.Detail("a1", "Film")), back)
        val restored = Navigator(nav.snapshot(), nav.tab)
        assertEquals(MainTab.SHOWS, restored.tab)
        assertEquals(Page.Library("v1", "Serien"), restored.top.page)
    }
}
