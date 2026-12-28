package dev.jellycloud.player.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Meine Anfragen" fuer den naechsten Start: was gemerkt wird, wem es gehoert und wann es geht. */
class MyRequestsTest {
    private val slot = Rankings.MemorySlot()
    private val owner = SeerrOwner("https://media.test|anna", "https://seerr.test", 7, 1)

    @After fun sprache() { UiLanguage.code = "de" }

    private fun open() = MyRequests(slot, CoroutineScope(Dispatchers.Unconfined)).also { runBlocking { it.load() } }
    private fun entry(id: Int, title: String?) =
        SeerrRequest(id, 2, true, "2026-12-01T10:00:00.000Z", "tv", 1000 + id, 4, listOf(1, 2), 1, 7, "Anna Beispiel", 3, "Ben Beispiel", "2026-12-02T10:00:00.000Z", 55) to
            title?.let { SeerrResult("tv", 1000 + id, it, 2024, "Worum es geht", "/abcdefgh.jpg", 3, 7.5, "/ijklmnop.jpg") }

    /** Gemerkt ist genau, was die Karten brauchen: nach dem Start stehen sie mit Stand, Titel, Jahr und Plakat da, und mehr steht nicht in der Datei. */
    @Test fun nurWasDieKartenBrauchen() {
        val shown = listOf(entry(2, "Nordlicht"), entry(1, "Hafen"))
        open().remember(owner, shown)
        val text = slot.text.orEmpty()
        for (word in listOf("Beispiel", "seerr.test", "media.test", "anna", "Worum", "ijklmnop", "2026-12"))
            assertTrue("$word steht nicht in der Ablage: $text", !text.contains(word, ignoreCase = true))

        val again = open().of(owner).orEmpty()
        fun card(r: Pair<SeerrRequest, SeerrResult?>) = listOf(r.first.id, r.first.is4k, r.first.facts, SeerrRequests.title(r.first, r.second)?.status) +
            r.second!!.run { listOf(key, title, year, posterPath) }
        assertEquals(shown.map(::card), again.map(::card))
        assertEquals("die eigenen", listOf(7, 7), again.map { it.first.requesterId })
    }

    /** Eine Liste, der ein Titel fehlt, ersetzt nichts; eine leere schon: dann steht beim naechsten Start keine Reihe da. */
    @Test fun nurVollstaendigeListen() {
        val memory = open()
        memory.remember(owner, listOf(entry(1, "Hafen")))
        memory.remember(owner, listOf(entry(2, null), entry(1, "Hafen")))
        assertEquals(listOf(1), open().of(owner)?.map { it.first.id })
        memory.remember(owner.copy(user = null), emptyList())
        assertEquals("ohne bekannten Benutzer wird nichts gemerkt", listOf(1), open().of(owner)?.map { it.first.id })
        memory.remember(owner, emptyList())
        assertEquals(emptyList<Any>(), open().of(owner))
    }

    /** Ein anderes Profil, ein anderes Seerr, ein anderes Konto dort und eine andere Sprache bekommen nichts; unbekannt ist kein Treffer. */
    @Test fun nurFuerGenauDiesenBesitzer() {
        val memory = open()
        memory.remember(owner, listOf(entry(1, "Hafen")))
        for (other in listOf(owner.copy(profile = "https://media.test|ben"), owner.copy(address = "https://neu.test"), owner.copy(user = 8), owner.copy(user = null)))
            assertNull("$other", memory.of(other))
        assertNotNull("die Zaehlung der App gehoert nicht zur Ablage", memory.of(owner.copy(account = 5)))
        UiLanguage.code = "en"
        assertNull("die Titel sind uebersetzt", memory.of(owner))
    }

    /** Zieht der Server oder Seerr um, gehoert die Reihe weiter dazu; getrennt, abgemeldet oder ein anderes Konto: sie geht, im Speicher und in der Ablage. */
    @Test fun umziehenUndVergessen() {
        val memory = open()
        memory.remember(owner, listOf(entry(1, "Hafen")))
        val moved = owner.copy(profile = "https://neu.test|anna", address = "https://seerr.neu.test")
        memory.move("https://media.test|ben", "https://neu.test|ben")
        memory.moveSeerr(owner.profile, "https://anderes.test", moved.address)
        assertNotNull("ein anderes Profil, ein anderes Seerr: geht sie nichts an", memory.of(owner))
        memory.move(owner.profile, moved.profile)
        memory.moveSeerr(moved.profile, owner.address, moved.address)
        assertEquals(listOf(null, 1), listOf(memory.of(owner), open().of(moved)?.size))

        memory.forget(owner.profile)
        assertNotNull("ein anderes Profil geht", memory.of(moved))
        memory.forget(moved.profile)
        assertEquals(listOf(null, null), listOf(memory.of(moved), slot.text))
    }

    /** Eine unlesbare Ablage oder die einer anderen Fassung zaehlt als leer. */
    @Test fun unlesbareAblage() {
        for (text in listOf("kaputt", "{}", """{"v":99,"requests":[]}""")) {
            slot.text = text
            assertNull(text, open().of(owner))
        }
    }

    /**
     * Ein anderes Konto: eine andere Jellyfin-Kennung oder eine andere bekannte Nummer bei Seerr. Ist die Nummer noch nicht bekannt (angemeldet mit einer
     * aelteren Version), zaehlt nur die Kennung.
     */
    @Test fun dasselbeKonto() {
        val old = JellyJson.decodeFromString(SeerrAccount.serializer(), """{"url":"https://seerr.test","cookie":"c","userName":"anna","jellyfinUserId":"ab-12"}""")
        assertNull(old.seerrUserId)
        fun user(id: Int, jellyfin: String) = SeerrUser(id, "Anna", 32, jellyfin)
        assertEquals(listOf(true, true, false), listOf(user(7, "ab12"), user(9, "AB12"), user(7, "cd34")).map { old.accepts(it, "zz") })
        val known = old.copy(seerrUserId = 7)
        assertEquals(listOf(true, false, false), listOf(user(7, "ab12"), user(9, "ab12"), user(7, "cd34")).map { known.accepts(it, "zz") })
        assertTrue("ohne Kennung der Anmeldung die des Profils", known.copy(jellyfinUserId = null).accepts(user(7, "zz"), "zz"))
        assertEquals(known, JellyJson.decodeFromString(SeerrAccount.serializer(), JellyJson.encodeToString(SeerrAccount.serializer(), known)))
    }
}
