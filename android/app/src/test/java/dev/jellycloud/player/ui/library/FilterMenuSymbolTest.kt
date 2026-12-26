package dev.jellycloud.player.ui.library

import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.core.SeerrBrowse
import dev.jellycloud.player.design.JcIcons
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Symbole der Menues zum Sortieren und Filtern (Apple 121.10, `LibraryFilterTests.sortSymbolsAreDistinct`): in jedem Menue traegt jeder Eintrag ein
 * eigenes Symbol, die Bibliotheken eines nach ihrer Art.
 */
class FilterMenuSymbolTest {
    private fun assertDistinct(what: String, names: List<String>) = assertEquals("$what: $names", names.size, names.toSet().size)

    @Test fun sortierenFilterUndEntdeckenOhneDoppelte() {
        assertDistinct("Sortieren", Libraries.SORTS.map { FilterMenuSymbol.sort(it.key).name })
        assertEquals("Umriss wie die anderen und wie in Windows", JcIcons.StarLine, FilterMenuSymbol.sort("CommunityRating"))
        assertDistinct("Filter", Libraries.Filter.entries.map { FilterMenuSymbol.filter(it).name } +
            listOf(FilterMenuSymbol.genre, FilterMenuSymbol.letter, FilterMenuSymbol.reset).map { it.name })
        assertDistinct("Liste und Filter", SeerrBrowse.Source.entries.map { FilterMenuSymbol.list(it).name } +
            listOf(FilterMenuSymbol.genre, FilterMenuSymbol.missing).map { it.name })
    }

    @Test fun bibliothekNachIhrerArt() {
        assertEquals(JcIcons.Film, FilterMenuSymbol.library("movies"))
        assertEquals(JcIcons.Tv, FilterMenuSymbol.library("tvshows"))
        assertEquals(JcIcons.FilmStack, FilterMenuSymbol.library("boxsets"))
        assertEquals(JcIcons.Folder, FilterMenuSymbol.library("mixed"))
        assertEquals(JcIcons.Folder, FilterMenuSymbol.library(null))
        assertDistinct("Bibliothek wechseln", listOf("movies", "tvshows", "boxsets", null).map { FilterMenuSymbol.library(it).name } + FilterMenuSymbol.discover.name)
    }
}
