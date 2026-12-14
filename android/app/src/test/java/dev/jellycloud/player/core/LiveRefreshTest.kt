package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Live-Aktualisierung (Apple 116.12, Build116Tests; Windows test/live-refresh.test.js) und das Aussehen eines Eintrags (Apple 118.1, `BaseItem.face`). */
class LiveRefreshTest {
    /** Gegenprobe: in `delayMs` `maxOf(SETTLE_MS, …)` durch den Abstand allein ersetzen: die zweite und die fuenfte Erwartung scheitern. */
    @Test fun wartezeit() {
        assertEquals(LiveRefresh.SETTLE_MS, LiveRefresh.delayMs(ServerChange.Library(added = true), null))
        assertEquals(LiveRefresh.SETTLE_MS, LiveRefresh.delayMs(ServerChange.Library(added = true), 500_000))
        assertEquals(6_000L, LiveRefresh.delayMs(ServerChange.Library(added = false), 4_000))
        assertEquals(50_000L, LiveRefresh.delayMs(ServerChange.UserData, 10_000))
        assertEquals(LiveRefresh.SETTLE_MS, LiveRefresh.delayMs(ServerChange.UserData, 600_000))
        assertEquals("Uhr verstellt: nie laenger als der Abstand", LiveRefresh.USER_DATA_GAP_MS, LiveRefresh.delayMs(ServerChange.UserData, -5_000))
        assertTrue(LiveRefresh.SETTLE_MS >= 2_000 && LiveRefresh.LIBRARY_GAP_MS >= LiveRefresh.SETTLE_MS && LiveRefresh.USER_DATA_GAP_MS >= 30_000)
    }

    /** Gegenprobe: in `reloads` `!playerOpen` streichen: die zweite Erwartung scheitert. */
    @Test fun nieUnterDemPlayerNieImHintergrund() {
        assertTrue(LiveRefresh.reloads(playerOpen = false, active = true))
        assertFalse(LiveRefresh.reloads(playerOpen = true, active = true))
        assertFalse(LiveRefresh.reloads(playerOpen = false, active = false))
    }

    private fun movie() = BaseItem(
        id = "a", name = "Aurora Protocol", type = "Movie", productionYear = 2024, overview = "Text",
        imageTags = ImageTags(primary = "p1", logo = "l1", thumb = "t1"), backdropImageTags = listOf("b1"), userData = UserData(played = false),
    )

    /** Was eine Karte oder ein Banner zeigt, aendert das Aussehen; Beschreibung und Nutzerstand nicht (die laden Karten nicht neu). */
    @Test fun aussehen() {
        val base = movie().face
        val changed = listOf(
            movie().copy(imageTags = ImageTags(primary = "p2", logo = "l1", thumb = "t1")),
            movie().copy(imageTags = ImageTags(primary = "p1", logo = "l2", thumb = "t1")),
            movie().copy(imageTags = ImageTags(primary = "p1", logo = "l1", thumb = "t2")),
            movie().copy(backdropImageTags = listOf("b2")),
            movie().copy(seriesPrimaryImageTag = "s2"),
            movie().copy(parentBackdropImageTags = listOf("pb2")),
            movie().copy(parentLogoImageTag = "pl2"),
            movie().copy(parentThumbImageTag = "pt2"),
            movie().copy(seriesThumbImageTag = "st2"),
            movie().copy(name = "Aurora Protocol (Director's Cut)"),
            movie().copy(productionYear = 2025),
            movie().copy(officialRating = "FSK 16"),
            movie().copy(mediaStreams = listOf(MediaStream(type = "Video", height = 2160, width = 3840))),
        )
        changed.forEachIndexed { i, item -> assertNotEquals("Aenderung $i", base, item.face) }
        assertEquals(base, movie().copy(overview = "Neuer Text", userData = UserData(played = true)).face)
    }
}
