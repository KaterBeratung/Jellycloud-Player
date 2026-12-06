package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Buchstabenfilter "A–Z" und Merken der Auswahl (core/LibraryFilter.kt, Apple Build 115: 115.3, 115.4). Dieselben Faelle wie test/library-filter.test.js
 * der Windows-App (nach JellycloudTests/LibraryFilterTests.swift). Gegenprobe: ohne Normalizer.normalize stehen "Ärger", "Éclair", "über" und "Ｗide"
 * unter "#".
 */
class LibraryFilterTest {
    private val base = Libraries.Query("lib1", "Movie")

    @Test fun buchstabeAusSortiername() {
        assertEquals("A", LibraryLetters.letter("amber coast"))
        assertEquals("Z", LibraryLetters.letter("  Zebra"))
        assertEquals("A", LibraryLetters.letter("Ärger im Paradies"))
        assertEquals("E", LibraryLetters.letter("Éclair"))
        assertEquals("U", LibraryLetters.letter("über alles"))
        assertEquals("W", LibraryLetters.letter("Ｗide"))
        assertEquals("S", LibraryLetters.letter("ßpiel"))
        assertEquals("#", LibraryLetters.letter("2001: Odyssee"))
        assertEquals("#", LibraryLetters.letter("(500) Days"))
        assertEquals("#", LibraryLetters.letter("Ørsted"))
        assertEquals("#", LibraryLetters.letter("東京"))
        assertEquals("#", LibraryLetters.letter("😀 Smile"))
        assertEquals("#", LibraryLetters.letter(""))
        assertEquals("#", LibraryLetters.letter(null))
        // Unabhaengig von der Sprache des Geraets (tuerkisch: "i" wird nicht zu "İ")
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            assertEquals("I", LibraryLetters.letter("ice age"))
        } finally { java.util.Locale.setDefault(before) }
    }

    @Test fun reihenfolgeRauteZuletzt() {
        assertEquals(listOf("A", "B", "Z", "#"), LibraryLetters.ordered(listOf("#", "Z", "B", "A", "B")))
        assertEquals(emptyList<String>(), LibraryLetters.ordered(emptyList()))
        assertTrue(LibraryLetters.isLetter("#") && LibraryLetters.isLetter("Q"))
        assertFalse(LibraryLetters.isLetter("ä") || LibraryLetters.isLetter("AB") || LibraryLetters.isLetter(null))
    }

    @Test fun katalogNurBuchstabenMitTiteln() {
        val cat = LetterCatalog(listOf(
            SortNameItem("1", "The Last Lighthouse", "Last Lighthouse"),
            SortNameItem("2", "Aurora Protocol", "Aurora Protocol"),
            SortNameItem("3", "Lemon Tree"),
            SortNameItem("4", "1917", "1917"),
            SortNameItem("", "ohne Kennung"),
            SortNameItem("5", "Leerer Sortiername", ""),
        ))
        assertEquals(listOf("A", "L", "#"), cat.letters)
        assertEquals(5, cat.count)
        assertEquals(listOf("1", "3", "5"), cat.ids("L"))
        assertEquals(emptyList<String>(), cat.ids("X"))
    }

    @Test fun auswahlZuruecksetzenBehaeltSortierung() {
        assertFalse(LibraryFilter.isFiltering(base))
        assertFalse(LibraryFilter.isFiltering(base.copy(sortBy = "CommunityRating", descending = true)))
        assertTrue(LibraryFilter.isFiltering(base.copy(letter = "M")))
        assertTrue(LibraryFilter.isFiltering(base.copy(genre = "Drama")))
        assertTrue(LibraryFilter.isFiltering(base.copy(filter = Libraries.Filter.FAVORITES)))
        val busy = base.copy(sortBy = "ProductionYear", descending = true, filter = Libraries.Filter.UNPLAYED, genre = "Drama", letter = "#")
        assertEquals(base.copy(sortBy = "ProductionYear", descending = true), LibraryFilter.clearing(busy))
        assertTrue(LibraryFilter.isDefault(base))
        assertFalse(LibraryFilter.isDefault(base.copy(sortBy = "DateCreated", descending = true)))
        assertFalse(LibraryFilter.isDefault(base.copy(descending = true)))
        // Der Katalog gehoert zur Abfrage ohne Buchstaben
        assertEquals(base.copy(genre = "Drama"), base.copy(genre = "Drama", letter = "B").withoutLetter)
        val p = base.copy(letter = "B").catalogParams()
        assertEquals("SortName", p["fields"])
        assertEquals("false", p["enableImages"])
        assertEquals("false", p["enableUserData"])
        assertEquals("false", p["enableTotalRecordCount"])
        assertNull(p["limit"])
        assertNull(p["startIndex"])
    }

    @Test fun gemerkterBuchstabeOhneTitelFaelltAllein() {
        val cat = LetterCatalog(listOf(SortNameItem("1", "Aurora", "Aurora")))
        val q = base.copy(sortBy = "DateCreated", descending = true, genre = "Drama", letter = "Q")
        assertEquals(q.copy(letter = null), LibraryFilter.keepingLetter(q, cat))
        assertEquals("A", LibraryFilter.keepingLetter(q.copy(letter = "A"), cat).letter)
    }

    @Test fun gespeicherteAuswahlTolerant() {
        // Unbekannte Sortierung faellt auf den Namen (samt Richtung), unbekannte Ansicht auf alle, ungueltiger Buchstabe weg
        val odd = SavedLibraryFilter(sortBy = "Gibts nicht", descending = true, genre = " ", filter = "NOPE", letter = "ä")
        assertEquals(base, odd.applied(base))
        val good = SavedLibraryFilter("ProductionYear", true, "Drama", "UNPLAYED", "#")
        assertEquals(base.copy(sortBy = "ProductionYear", descending = true, genre = "Drama", filter = Libraries.Filter.UNPLAYED, letter = "#"), good.applied(base))
        assertEquals(good, SavedLibraryFilter.of(good.applied(base)))
        // Unlesbares Feld in den Einstellungen: nur dieses Feld faellt auf den Standard (AppPrefs.read)
        val prefs = AppPrefs.read("""{"theme":"amoled","libraryFiltersByProfile":{"p1":{"remember":true,"libraries":{"l":{"sortBy":"DateCreated","descending":true}}}}}""")
        assertEquals(SavedLibraryFilter("DateCreated", true), prefs.libraryFilters("p1").selection("l"))
    }

    @Test fun gedaechtnisJeProfil() {
        var m = LibraryFilterMemory()
        assertNull(m.remember)
        m = m.memorizing("lib1", base.copy(sortBy = "DateCreated", descending = true))
        assertTrue("ohne Antwort wird nichts gemerkt", m.libraries.isEmpty())
        m = m.switched(true)
        m = m.memorizing("lib1", base.copy(sortBy = "DateCreated", descending = true, letter = "B"))
        m = m.memorizing("lib2", base.copy(filter = Libraries.Filter.FAVORITES))
        assertEquals(setOf("lib1", "lib2"), m.libraries.keys)
        // Die Grundeinstellung ist ein fehlender Eintrag
        m = m.memorizing("lib2", base)
        assertEquals(setOf("lib1"), m.libraries.keys)
        assertEquals("B", m.selection("lib1")?.letter)
        assertNull(m.selection("lib2"))
        // Gespeichert und wieder gelesen: dieselbe Auswahl
        val text = AppPrefs.write(AppPrefs(libraryFiltersByProfile = mapOf("p" to m)))
        assertEquals(m, AppPrefs.read(text).libraryFilters("p"))
        // Aus: nichts mehr gemerkt, auch beim Lesen nicht; wieder an beginnt leer
        m = m.switched(false)
        assertEquals(LibraryFilterMemory(false), m)
        assertNull(LibraryFilterMemory(false, mapOf("l" to SavedLibraryFilter("DateCreated"))).selection("l"))
        assertTrue(m.switched(true).libraries.isEmpty())
        // Anderes Profil: eigene Antwort
        assertNull(AppPrefs(libraryFiltersByProfile = mapOf("p" to m)).libraryFilters("q").remember)
    }

    @Test fun frageNurAufHandyUndTabletOhneAntwort() {
        assertTrue(LibraryFilter.asks(null, tv = false))
        assertFalse(LibraryFilter.asks(null, tv = true))
        assertFalse(LibraryFilter.asks(true, tv = false))
        assertFalse(LibraryFilter.asks(false, tv = false))
    }
}
