package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Faelle aus test/home-rows.test.js der Windows-App (dort aus HomeRowsTests der Apple-App). */
class HomeRowsTest {
    @Test fun bereinigen() {
        assertEquals(listOf("continue", "favorites"), HomeRows.cleanList(listOf("continue", "continue", 7, "", null, "favorites")))
        assertEquals(10, HomeRows.clampSlides(99))
        assertEquals(3, HomeRows.clampSlides(2))
        assertEquals(6, HomeRows.clampSlides(Double.NaN))
        assertEquals(5, HomeRows.clampSlides(4.6))
        assertEquals(0, HomeRows.cleanList(listOf("x".repeat(200))).size)
        assertEquals(100, HomeRows.cleanList((0 until 500).map { "latest:$it" }).size)
    }

    @Test fun standardreihenfolge() {
        assertEquals(listOf("continue", "nextUp", "myRequests", "seerrWatchlist", "top10Movies", "top10Series", "latest:a", "latest:b", "favorites", "trending",
            "seerrDiscover", "seerrPopularMovies", "seerrPopularSeries", "seerrUpcomingMovies", "seerrUpcomingSeries"), HomeRows.defaultOrder(listOf("a", "b")))
        assertEquals(HomeRows.defaultOrder(emptyList()), HomeRows.defaultOrder(null))
        assertEquals(listOf("continue", "nextUp"), HomeRows.TOP_ROWS)
        assertEquals(listOf("myRequests", "seerrDiscover", "seerrPopularMovies", "seerrPopularSeries", "seerrUpcomingMovies", "seerrUpcomingSeries", "seerrWatchlist",
            "top10Movies", "top10Series", "trending"), HomeRows.SEERR_ROWS.sorted())
        assertEquals(15, HomeRows.defaultOrder(listOf("a", "b")).toSet().size)
    }

    /** "Entdecken" (Apple 116.14, `SeerrDiscoverRow.interleaved`): Filme und Serien im Wechsel, beginnend mit einem Film, hoechstens 20. */
    @Test fun entdeckenGemischt() {
        val m = { n: Int -> (1..n).map { "m$it" } }
        val s = { n: Int -> (1..n).map { "s$it" } }
        assertEquals(listOf("m1", "s1", "m2", "s2", "m3", "s3"), HomeRows.interleaved(m(3), s(3)))
        assertEquals(listOf("m1", "s1", "s2", "s3"), HomeRows.interleaved(m(1), s(3)))
        assertEquals(listOf("m1", "m2", "m3"), HomeRows.interleaved(m(3), emptyList()))
        assertEquals(emptyList<String>(), HomeRows.interleaved(emptyList<String>(), emptyList()))
        val full = HomeRows.interleaved(m(20), s(20))
        assertEquals(20, full.size)
        assertEquals(listOf("m10", "s10"), full.takeLast(2))
        assertEquals("Entdecken", HomeRows.title(HomeRows.DISCOVER_MIXED, lang = "de"))
        assertEquals("Discover", HomeRows.title(HomeRows.DISCOVER_MIXED, lang = "en"))
        // Wer seine Reihen schon geordnet hat, findet die neue Reihe hinter "Filme im Trend", nicht am Ende
        val arranged = HomeRows.arrangeAll(HomeRows.defaultOrder(listOf("a")), listOf("trending", "seerrPopularMovies", "continue", "nextUp", "favorites", "latest:a"))
        assertEquals(arranged.toString(), "seerrDiscover", arranged[arranged.indexOf("trending") + 1])
    }

    @Test fun ordnen() {
        val present = HomeRows.defaultOrder(listOf("a", "b"))
        assertEquals(present, HomeRows.arrangeRows(present, emptyList(), emptyList()))
        assertEquals(listOf("favorites", "trending", "seerrDiscover", "seerrPopularMovies", "seerrPopularSeries", "seerrUpcomingMovies", "seerrUpcomingSeries",
            "continue", "nextUp", "myRequests", "seerrWatchlist", "top10Movies", "top10Series", "latest:a", "latest:b"),
            HomeRows.arrangeRows(present, listOf("favorites", "continue"), emptyList()))
        assertEquals(listOf("nextUp", "myRequests", "seerrWatchlist", "top10Movies", "top10Series", "latest:a", "latest:b", "favorites", "seerrDiscover",
            "seerrPopularMovies", "seerrPopularSeries", "seerrUpcomingMovies", "seerrUpcomingSeries"), HomeRows.arrangeRows(present, emptyList(), listOf("continue", "trending")))
        assertEquals(emptyList<String>(), HomeRows.arrangeRows(emptyList(), listOf("continue"), emptyList()))
        assertEquals(1, HomeRows.arrangeRows(present, listOf("continue", "continue"), emptyList()).count { it == "continue" })
        assertEquals(0, HomeRows.arrangeRows(present, emptyList(), present).size)
    }

    @Test fun neueReiheHinterIhremVorgaenger() {
        val order = listOf("latest:a", "continue", "nextUp", "favorites", "trending")
        val present = listOf("continue", "nextUp", "latest:a", "latest:c", "favorites", "trending")
        assertEquals(listOf("latest:a", "latest:c", "continue", "nextUp", "favorites", "trending"), HomeRows.arrangeAll(present, order))
        assertEquals(listOf("continue", "latest:a"), HomeRows.arrangeAll(listOf("continue", "latest:a"), listOf("latest:a")))
        assertEquals(listOf("latest:a", "continue"), HomeRows.arrangeAll(listOf("continue", "latest:a"), listOf("latest:gone", "latest:a", "continue")))
        val old = order.filter { it in present } + present.filter { it !in order }
        assertNotEquals(old, HomeRows.arrangeAll(present, order))
        val p2 = listOf("continue", "nextUp", "latest:a", "favorites", "trending")
        assertEquals(listOf("continue", "nextUp", "latest:a", "favorites", "trending"), HomeRows.arrangeAll(p2, listOf("nextUp")))
        assertEquals(listOf("trending", "continue", "nextUp", "latest:a", "favorites"), HomeRows.arrangeAll(p2, listOf("trending", "continue")))
    }

    @Test fun verschieben() {
        val l = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), HomeRows.moveRow(l, l, "b", -1))
        assertEquals(listOf("a", "c", "b"), HomeRows.moveRow(l, l, "b", 1))
        assertEquals(l, HomeRows.moveRow(l, l, "a", -1))
        assertEquals(l, HomeRows.moveRow(l, l, "c", 1))
        assertEquals(l, HomeRows.moveRow(l, l, "z", 1))
        assertEquals(listOf("b", "c", "a"), HomeRows.moveRow(l, l, "a", 5))
    }

    /** Ohne Verbindung zu Seerr stehen dessen Reihen nicht in der Liste; wer dann eine andere verschiebt, darf ihren Platz nicht verlieren. */
    @Test fun verschiebenLaesstNichtGezeigteReihenStehen() {
        val all = listOf("continue", "myRequests", "nextUp", "latest:a", "trending")
        val shown = listOf("continue", "nextUp", "latest:a")
        assertEquals(listOf("myRequests", "nextUp", "continue", "latest:a", "trending"), HomeRows.moveRow(all, shown, "continue", 1))
        assertEquals(listOf("nextUp", "continue", "myRequests", "latest:a", "trending"), HomeRows.moveRow(all, shown, "nextUp", -1))
        assertEquals(all, HomeRows.moveRow(all, shown, "trending", -1))
    }
}
