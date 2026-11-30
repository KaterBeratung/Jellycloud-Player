package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Faelle aus test/person.test.js der Windows-App (Regeln der Seite einer Person und der Besetzung der Mediathek). */
class PersonRulesTest {
    @Test fun zieleGetrennt() {
        assertNotEquals(PersonRules.routeKey(libraryId = "00000011"), PersonRules.routeKey(seerrId = 11))
        assertEquals("tmdb-11", PersonRules.routeKey(seerrId = 11))
        assertEquals("lib-00000011", PersonRules.routeKey(libraryId = "00000011"))
        assertNull(PersonRules.routeKey(libraryId = "../x"))
        assertNull(PersonRules.routeKey(seerrId = 0))
        assertNull(PersonRules.routeKey())
    }

    @Test fun lebensdaten() {
        assertEquals("1980-04-07", PersonRules.seerrDay("1980-04-07"))
        assertNull(PersonRules.seerrDay(null))
        assertNull(PersonRules.seerrDay(""))
        assertNull(PersonRules.seerrDay("unbekannt"))
        assertNull(PersonRules.seerrDay("1980-02-30"))
        assertEquals("1918-04-07", PersonRules.libraryDay("1918-04-06T23:00:00.0000000Z"))
        assertEquals("1918-04-07", PersonRules.libraryDay("1918-04-07T05:00:00.0000000Z"))
        assertEquals("1918-04-07", PersonRules.libraryDay("1918-04-07"))
        assertNull(PersonRules.libraryDay("kaputt"))
        assertNull(PersonRules.libraryDay(null))
    }

    @Test fun zeilenUnterDemNamen() {
        val now = LocalDate.of(2026, 11, 22)
        fun p(born: String? = null, died: String? = null, place: String? = null) = PersonRules.Profile(born = born, died = died, birthplace = place)
        assertEquals(listOf("Geboren am 7. April 1980 in Norwood, London", "46 Jahre alt"), PersonRules.facts(p("1980-04-07", place = "Norwood, London"), today = now))
        assertEquals(listOf("Geboren am 1. Dezember 1980", "45 Jahre alt"), PersonRules.facts(p("1980-12-01"), today = now))
        assertEquals(listOf("Geboren am 7. April 1918", "Gestorben am 19. Dezember 1996 (78 Jahre)"), PersonRules.facts(p("1918-04-07", "1996-12-19"), today = now))
        assertEquals(listOf("Geboren in Lyon", "Gestorben am 19. Dezember 1996"), PersonRules.facts(p(died = "1996-12-19", place = "Lyon"), today = now))
        assertEquals(emptyList<String>(), PersonRules.facts(p(), today = now))
        assertEquals(emptyList<String>(), PersonRules.facts(null))
        assertEquals(listOf("Born April 7, 1980 in Norwood, London", "46 years old"), PersonRules.facts(p("1980-04-07", place = "Norwood, London"), "en", now))
        assertEquals("Norwood, London", PersonRules.shortPlace("Norwood, London, England, UK"))
        assertEquals("Lyon", PersonRules.shortPlace("Lyon"))
    }

    @Test fun zweiQuellen() {
        val lib = PersonRules.fromLibrary(BaseItem(id = "p", name = "Mara Ellison", type = "Person", overview = "", premiereDate = "1980-04-06T23:00:00.0000000Z",
            productionLocations = listOf("Norwood, London, England, UK")), "img-x")
        assertEquals(PersonRules.Profile("Mara Ellison", "", "1980-04-07", null, "Norwood, London", "img-x"), lib)
        assertTrue(PersonRules.hasGaps(lib))
        val seerr = PersonRules.fromSeerr("Mara E.", "Aus Seerr.", "1980-04-08", null, "Mockstadt", "img-tmdb")
        val both = PersonRules.fillGaps(lib, seerr)!!
        assertEquals("Mara Ellison", both.name)
        assertEquals("Aus Seerr.", both.biography)
        assertEquals("1980-04-07", both.born)
        assertEquals("Norwood, London", both.birthplace)
        assertEquals("img-x", both.image)
        assertFalse(PersonRules.hasGaps(both))
        assertEquals(seerr, PersonRules.fillGaps(null, seerr))
    }

    private data class Credit(override val mediaType: String, override val tmdbId: Int, val title: String = "x") : PersonRules.CreditRef

    @Test fun reihen() {
        val items = listOf(
            BaseItem(id = "m1", type = "Movie", name = "Paper Moons", providerIds = mapOf("Tmdb" to "4242")),
            BaseItem(id = "m2", type = "Movie", name = "Mock Matrix Resurrection", providerIds = emptyMap()),
            BaseItem(id = "s1", type = "Series", name = "Starfall", providerIds = mapOf("tmdb" to "1399")),
            BaseItem(id = "e1", type = "Episode", seriesId = "s1"),
            BaseItem(id = "e2", type = "Episode", seriesId = "s9"),
        )
        val f = PersonRules.Filmography(
            movies = listOf(Credit("movie", 603, "Mock Matrix Resurrection"), Credit("movie", 4242, "Mock Arrival")),
            series = listOf(Credit("tv", 1399), Credit("tv", 4242)),
        )
        val r = PersonRules.rows(items, f)
        assertEquals(listOf("movies", "series", "episodes", "moreMovies", "moreSeries"), r.map { it.key })
        assertEquals(listOf("e2"), (r[2] as PersonRules.Row.Library).items.map { it.id })
        assertTrue((r[2] as PersonRules.Row.Library).thumbs)
        @Suppress("UNCHECKED_CAST")
        assertEquals(listOf(603), (r[3] as PersonRules.Row.Credits<Credit>).credits.map { it.tmdbId })
        @Suppress("UNCHECKED_CAST")
        assertEquals(listOf(4242), (r[4] as PersonRules.Row.Credits<Credit>).credits.map { it.tmdbId })
        assertEquals(listOf("movies", "series"), PersonRules.rows(emptyList(), f).map { it.key })
        assertEquals(emptyList<PersonRules.Row>(), PersonRules.rows(emptyList(), PersonRules.Filmography<Credit>()))
        assertEquals(listOf("movies", "series", "episodes"), PersonRules.rows<Credit>(items, null).map { it.key })
        assertEquals("Weitere Filme", PersonRules.rowTitle("moreMovies"))
        assertEquals("Hinter der Kamera", PersonRules.rowTitle("crew"))
    }

    @Test fun kapselDerMediathek() {
        assertNull(PersonRules.libraryBadge(emptyList()))
        assertEquals("1 Titel in deiner Bibliothek", PersonRules.libraryBadge(listOf(BaseItem(id = "e", type = "Episode", seriesId = "s1"))))
        val mixed = listOf(BaseItem(id = "a", type = "Movie"), BaseItem(id = "b", type = "Movie"), BaseItem(id = "s1", type = "Series"),
            BaseItem(id = "e1", type = "Episode", seriesId = "s1"), BaseItem(id = "e2", type = "Episode", seriesId = "s2"))
        assertEquals("2 Filme und 2 Serien in deiner Bibliothek", PersonRules.libraryBadge(mixed))
        assertEquals("2 Filme in deiner Bibliothek", PersonRules.libraryBadge(mixed.take(2)))
        assertEquals("1 movie and 1 show in your library", PersonRules.libraryBadge(listOf(BaseItem(id = "a", type = "Movie"), BaseItem(id = "s1", type = "Series")), "en"))
    }

    @Test fun besetzungDerMediathek() {
        fun id(n: Int) = n.toString().padStart(32, 'a')
        val people = listOf(
            Person(id(1), "Mara Ellison", "Captain Reyes", "Actor"),
            Person(id(2), "Elise Fontaine", "Director", "Director"),
            Person(id(3), "Daniel Okafor", null, "Writer"),
            Person(id(4), "Nadia Gast", "", "GuestStar"),
            Person("kaputt", "Ohne Kennung", null, "Actor"),
        ) + (0 until 40).map { Person(id(100 + it), "Statist $it", null, "Actor") }
        val cast = PersonRules.libraryCast(people)
        assertEquals(30, cast.size)
        assertEquals(listOf("Mara Ellison" to "Captain Reyes", "Elise Fontaine" to "Regie", "Nadia Gast" to "Gaststar", "Ohne Kennung" to "Schauspiel"),
            cast.take(4).map { it.name to PersonRules.roleLabel(it.roles) })
        assertEquals(id(1), cast[0].libraryId)
        assertNull(cast[3].libraryId)
        assertFalse(cast.any { it.name == "Daniel Okafor" })
        assertEquals("Director", PersonRules.roleLabel(listOf(PersonRules.Role(key = "director")), "en"))
    }
}
