package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Was oben rechts auf einer Karte steht (Apple 119.22, CardCornerTests der Apple-App): Haken, Zahl, Ring oder nichts, nie zwei zugleich; Serien,
 * Staffeln, Sammlungen und Folgen bekommen keinen Ring; Schwelle wie der Balken der breiten Karte.
 */
class CardCornerTest {
    private fun item(type: String, percent: Double? = null, played: Boolean? = null, unplayed: Int? = null) =
        BaseItem(id = "x", name = "Titel", type = type, userData = UserData(playedPercentage = percent, played = played, unplayedItemCount = unplayed))

    @Test fun angefangenerFilmRingNurAufPlakaten() {
        assertEquals(CardCorner.Progress(45.0), CardCorner.of(item("Movie", percent = 45.0), ring = true))
        assertEquals(CardCorner.Empty, CardCorner.of(item("Movie", percent = 45.0), ring = false))
        assertEquals(CardCorner.Empty, CardCorner.of(item("Movie"), ring = true))
        assertEquals(CardCorner.Empty, CardCorner.of(BaseItem(id = "x", type = "Movie"), ring = true))
    }

    @Test fun gesehenSchlaegtDenRing() {
        assertEquals(CardCorner.Played, CardCorner.of(item("Movie", percent = 45.0, played = true), ring = true))
        assertEquals(CardCorner.Played, CardCorner.of(item("Movie", played = true), ring = false))
        assertEquals(CardCorner.Played, CardCorner.of(item("Series", played = true, unplayed = 0), ring = true))
    }

    @Test fun gruppenNieEinRing() {
        assertEquals(CardCorner.Unplayed(4), CardCorner.of(item("Series", percent = 30.0, unplayed = 4), ring = true))
        assertEquals(CardCorner.Empty, CardCorner.of(item("Series", percent = 30.0), ring = true))
        assertEquals(CardCorner.Empty, CardCorner.of(item("Season", percent = 30.0, unplayed = 0), ring = true))
        assertEquals(CardCorner.Unplayed(2), CardCorner.of(item("BoxSet", unplayed = 2), ring = true))
    }

    @Test fun folgenBehaltenIhrenBalken() {
        assertEquals(CardCorner.Empty, CardCorner.of(item("Episode", percent = 45.0), ring = true))
        assertEquals(45.0, CardCorner.startedPercent(item("Episode", percent = 45.0))!!, 0.0)
    }

    @Test fun schwelleWieDerBalkenUndGesprochen() {
        assertEquals(CardCorner.Empty, CardCorner.of(item("Movie", percent = 0.0), ring = true))
        assertEquals(CardCorner.Empty, CardCorner.of(item("Movie", percent = 100.0), ring = true))
        assertEquals(CardCorner.Progress(0.4), CardCorner.of(item("Movie", percent = 0.4), ring = true))
        assertEquals(99.9, CardCorner.startedPercent(item("Movie", percent = 99.9))!!, 0.0)
        assertEquals(45, CardCorner.spokenPercent(45.8))
        assertEquals(1, CardCorner.spokenPercent(0.4))
    }
}
