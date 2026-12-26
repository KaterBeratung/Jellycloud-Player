package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wie MoviePartsTests der Apple-App (Build 109, 109.7) und test/movie-parts.test.js: Laufzeit aller Teile, der Teil, in dem "Abspielen" weitermacht. */
class MoviePartsTest {
    private fun part(id: String, minutes: Int? = 50, resume: Int? = null, played: Boolean = false, last: String? = null) = BaseItem(
        id = id, type = "Movie", runTimeTicks = minutes?.let { it * 60L * Ticks.PER_SECOND },
        userData = UserData(playbackPositionTicks = (resume ?: 0) * Ticks.PER_SECOND, played = played, lastPlayedDate = last),
    )

    @Test fun ohneWeitereTeile() {
        assertNull(MovieParts.create(part("a"), emptyList()))
        assertNull(MovieParts.create(part("a"), null))
        assertNull(MovieParts.create(null, listOf(part("b"))))
        assertTrue(MovieParts.hasParts(BaseItem(id = "a", type = "Movie", partCount = 2)))
        assertFalse(MovieParts.hasParts(BaseItem(id = "a", type = "Movie", partCount = 1)))
        assertFalse("Folgen aus mehreren Dateien bietet die Apple-App nicht an", MovieParts.hasParts(BaseItem(id = "a", type = "Episode", partCount = 2)))
        assertFalse(MovieParts.hasParts(null))
    }

    @Test fun laufzeitAllerTeile() {
        assertEquals(95 * 60.0, MovieParts.create(part("a", 50), listOf(part("b", 45)))!!.totalSeconds!!, 0.001)
        assertNull(MovieParts.create(part("a"), listOf(part("b", minutes = null)))!!.totalSeconds)
    }

    @Test fun teilZumWeiterspielen() {
        assertEquals("nichts angefangen", 0, MovieParts.create(part("a"), listOf(part("b"), part("c")))!!.resumeIndex)
        assertEquals(1, MovieParts.create(part("a", played = true), listOf(part("b", resume = 600), part("c")))!!.resumeIndex)
        assertEquals("ohne Datum der spaeteste", 1, MovieParts.create(part("a", resume = 60), listOf(part("b", resume = 600)))!!.resumeIndex)
        // nach einer Unterbrechung in Teil 2 mit "Von vorn" wieder Teil 1 begonnen: weiter geht es im zuletzt gespielten
        val first = part("a", resume = 60, last = "2026-11-29T20:00:00.0000000Z")
        val second = part("b", resume = 600, last = "2026-11-28T20:00:00.0000000Z")
        assertEquals(0, MovieParts.create(first, listOf(second))!!.resumeIndex)
        assertEquals(0, MovieParts.create(part("a", resume = 60), listOf(part("b")))!!.resumeIndex)
        assertEquals("nach gesehenen der erste offene", 1, MovieParts.create(part("a", played = true), listOf(part("b"), part("c")))!!.resumeIndex)
        assertEquals("alles gesehen: von vorn", 0, MovieParts.create(part("a", played = true), listOf(part("b", played = true)))!!.resumeIndex)
    }

    @Test fun folgendeUndWahl() {
        val p = MovieParts.create(part("a"), listOf(part("b"), part("c")))!!
        assertEquals(listOf("b", "c"), p.following(0).map { it.id })
        assertEquals(listOf("c"), p.following(1).map { it.id })
        assertEquals(emptyList<BaseItem>(), p.following(2))
        assertEquals(2, p.indexOf("c"))
        assertEquals(-1, p.indexOf("x"))
        val q = MovieParts.create(part("a", played = true), listOf(part("b")))!!
        assertEquals(1, q.indexFor(null))
        assertEquals(0, q.indexFor(0))
        assertEquals(1, q.indexFor(5))
        assertEquals(1, q.indexFor(-1))
    }

    @Test fun angabeJeTeilUndGesehenMarkieren() {
        val p = MovieParts.create(part("a", 50, played = true), listOf(part("b", 40, resume = 600), part("c", 30, resume = 30 * 60 - 20), part("d", 30)))!!
        assertEquals("Gesehen", p.detail(0))
        assertEquals("Restzeit ab einer Minute", "noch ${Format.runtime(30 * 60.0)}", p.detail(1))
        assertEquals("unter einer Minute Rest: die Laufzeit", Format.runtime(30 * 60.0), p.detail(2))
        assertEquals(Format.runtime(30 * 60.0), p.detail(3))
        assertNull(p.detail(4))
        // Am Ende von Teil 2: er steht gleich als gesehen da, ohne gemerkte Stelle; die anderen bleiben, wie sie sind
        val after = p.markPlayed("b")
        assertEquals("Gesehen", after.detail(1))
        assertEquals(0L, after.parts[1].userData?.playbackPositionTicks)
        assertEquals(p.parts[2], after.parts[2])
        assertEquals(p.parts.map { it.id }, p.markPlayed("x").parts.map { it.id })
        val q = MovieParts.create(part("a", played = true), listOf(part("b", resume = 600), part("c")))!!
        assertEquals(1, q.resumeIndex)
        assertEquals("nach Teil 2 geht es in Teil 3 weiter", 2, q.markPlayed("b").resumeIndex)
    }

    /** "Gesehen" gilt dem ganzen Film: er ist es, wenn es alle Teile sind, und beginnt danach (auch zurueckgenommen) beim ersten, ohne gemerkte Stelle. */
    @Test fun gesehenGiltAllenTeilen() {
        val p = MovieParts.create(part("a", played = true), listOf(part("b", resume = 600), part("c")))!!
        assertFalse(p.allPlayed)
        for (on in listOf(true, false)) {
            val all = p.markedPlayed(on)
            assertEquals(on, all.allPlayed)
            assertEquals(0, all.resumeIndex)
            assertEquals(listOf(on, on, on), all.parts.map { it.userData?.played })
            assertTrue(all.parts.all { it.resumeSeconds == null })
        }
    }
    @Test fun informationMitTeilen() {
        val p = MovieParts.create(part("a", 94), listOf(part("b", 57)))!!
        val rows = DetailFacts.informationGroups(BaseItem(id = "a", type = "Movie", runTimeTicks = 94L * 60 * Ticks.PER_SECOND, partCount = 2), parts = p)
            .first().rows.associate { it.label to it.value }
        assertEquals("2 Std. 31 Min.", rows["Laufzeit"])
        assertEquals("2", rows["Teile"])
        val plain = DetailFacts.informationGroups(BaseItem(id = "a", type = "Movie", runTimeTicks = 94L * 60 * Ticks.PER_SECOND)).first().rows.associate { it.label to it.value }
        assertEquals("1 Std. 34 Min.", plain["Laufzeit"])
        assertNull(plain["Teile"])
    }
}
