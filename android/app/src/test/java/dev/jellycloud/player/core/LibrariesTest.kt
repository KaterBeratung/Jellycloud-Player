package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Faelle aus test/nav.test.js der Windows-App (Bibliotheken je Reiter, gewaehlte Bibliothek) und die Zahl in der Kopfzeile. */
class LibrariesTest {
    private fun lib(id: String, type: String?) = BaseItem(id = id, name = id, collectionType = type)

    @Test fun bibliothekenJeReiter() {
        val views = listOf(lib("kol", "boxsets"), lib("f1", "movies"), lib("s1", "tvshows"), lib("mix", "mixed"), lib("ohne", null), lib("heim", "homevideos"),
            lib("musik", "music"), lib("f2", "movies"), lib("mv", "musicvideos"), lib("buch", "books"), lib("leer", ""))
        assertEquals(listOf("f1", "mix", "ohne", "f2", "leer", "heim", "mv", "kol"), Libraries.own(views, Libraries.Tab.MOVIES).map { it.id })
        assertEquals(listOf("s1", "mix"), Libraries.own(views, Libraries.Tab.SHOWS).map { it.id })
        assertEquals(emptyList<BaseItem>(), Libraries.own(listOf(lib("s1", "tvshows")), Libraries.Tab.MOVIES))
        assertEquals(emptyList<BaseItem>(), Libraries.own(null, Libraries.Tab.MOVIES))
    }

    @Test fun gewaehlteBibliothek() {
        val own = listOf(lib("f1", "movies"), lib("f2", "movies"), lib("kol", "boxsets"))
        assertEquals("f2", Libraries.pick(own, "f2")?.id)
        assertEquals("f1", Libraries.pick(own, "weg")?.id)
        assertEquals("f1", Libraries.pick(own, null)?.id)
        assertNull(Libraries.pick(emptyList(), "f1"))
    }

    @Test fun zahlUndAbfrage() {
        assertEquals("1.234 Titel", Libraries.countLabel(1234))
        assertEquals("0 Titel", Libraries.countLabel(-3))
        val p = Libraries.Query("abc", "Movie", "DateCreated", true, "Drama", Libraries.Filter.UNPLAYED).params(60, 60)
        assertEquals("DateCreated,SortName", p["sortBy"])
        assertEquals("Descending", p["sortOrder"])
        assertEquals("IsUnplayed", p["filters"])
        assertEquals("Drama", p["genres"])
        assertEquals("60", p["startIndex"])
        assertNull(Libraries.Query("abc", "Movie").params(0, 60)["filters"])
    }
}
