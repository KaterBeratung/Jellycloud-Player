package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Inhalt von "Abspielen" (PlayButtonLabel der Apple-App, Build 112): Faelle aus test/format.test.js der Windows-App. */
class PlayContentTest {
    private fun min(m: Int) = m * 60L * 10_000_000L
    private fun at(sec: Int) = UserData(playbackPositionTicks = sec * 10_000_000L)
    private val movie = BaseItem(id = "m", name = "Film", type = "Movie", runTimeTicks = min(120))
    private val series = BaseItem(id = "s", name = "Serie", type = "Series")
    private val ep = BaseItem(id = "e", type = "Episode", parentIndexNumber = 2, indexNumber = 5, runTimeTicks = min(45))

    @Test fun nichtAngefangenerFilmHeisstAbspielen() {
        // Die Laufzeit steht schon in der Angabenzeile darueber
        assertNull(Format.playContent(movie, movie))
    }

    @Test fun angefangenerFilmMitBalkenUndRestzeit() {
        assertEquals(Format.PlayContent("", 0.25, "1 Std. 30 Min.", "noch 1 Std. 30 Min."), Format.playContent(movie.copy(userData = at(30 * 60)), movie))
        assertEquals("1 h 30 min left", Format.playContent(movie.copy(userData = at(30 * 60)), movie, "en")!!.value)
    }

    @Test fun serieNenntDieFolge() {
        assertEquals(Format.PlayContent("S2 E5", null, "45 Min.", "45 Min."), Format.playContent(ep, series))
        val started = Format.playContent(ep.copy(userData = at(15 * 60)), series)!!
        assertEquals("S2 E5", started.episode)
        assertEquals(1.0 / 3, started.progress!!, 1e-9)
        assertEquals("30 Min.", started.time)
        assertEquals("noch 30 Min.", started.value)
    }

    @Test fun grenzfaelle() {
        assertEquals("unter einer Minute Rest: 1 Min.", "1 Min.", Format.playContent(movie.copy(userData = at(120 * 60 - 10)), movie)!!.time)
        assertNull("Stelle hinter dem Ende: nicht angefangen", Format.playContent(movie.copy(userData = at(121 * 60)), movie))
        assertNull("ohne Laufzeit: Worte", Format.playContent(movie.copy(runTimeTicks = 0, userData = at(60)), movie))
        assertNull("Kollektion: Worte mit dem Titel", Format.playContent(movie.copy(userData = at(60)), BaseItem(id = "b", type = "BoxSet")))
        assertNull(Format.playContent(null, movie))
    }
}
