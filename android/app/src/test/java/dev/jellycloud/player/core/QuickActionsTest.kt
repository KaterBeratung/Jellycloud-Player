package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kurzbefehle am App-Symbol (Plan-Apple-B115 N5, Apple Build 115.1, `QuickActions`): welche Eintraege in welchem Zustand am Symbol stehen, was als
 * zweite Angabe von "Weiterschauen" steht und wann das Antippen etwas tut (wie Apples QuickActionsTests).
 */
class QuickActionsTest {
    private val profile = "https://jellyfin.example.net|4f1c2e9a8b7d4c6f"
    private val other = "https://jellyfin.example.net|9a8b7d4c6f4f1c2e"

    private fun movie(id: String = "m1", name: String = "Paper Moons") = BaseItem(id, name, "Movie")
    private fun episode(id: String = "e1", series: String? = "Harbor Lights", season: Int? = 1, number: Int? = 2) =
        BaseItem(id, "Folge ${number ?: 0}", "Episode", seriesName = series, parentIndexNumber = season, indexNumber = number)

    private fun actions(entries: List<QuickActions.Entry>) = entries.map { it.action }

    // Gegenprobe: in `entries` die Bedingung signedIn entfernen: "Suche" stuende ohne Anmeldung da
    @Test fun ohneAnmeldungKeiner() {
        assertTrue(QuickActions.entries(false, profile, movie(), profile, true).isEmpty())
        assertTrue(QuickActions.entries(true, null, movie(), profile, true).isEmpty())
    }

    @Test fun alleDreiInDieserReihenfolge() {
        val entries = QuickActions.entries(true, profile, movie(), profile, true)
        assertEquals(listOf(QuickActions.Action.RESUME, QuickActions.Action.SEARCH, QuickActions.Action.REQUESTS), actions(entries))
        assertEquals(listOf("dev.jellycloud.player.quick.resume", "dev.jellycloud.player.quick.search", "dev.jellycloud.player.quick.requests"),
            entries.map { it.action.id })
    }

    @Test fun anfragenNurMitSeerr() {
        assertEquals(listOf(QuickActions.Action.RESUME, QuickActions.Action.SEARCH), actions(QuickActions.entries(true, profile, movie(), profile, false)))
    }

    @Test fun weiterschauenNurMitTitel() {
        assertEquals(listOf(QuickActions.Action.SEARCH, QuickActions.Action.REQUESTS), actions(QuickActions.entries(true, profile, null, profile, true)))
    }

    // Gegenprobe: die Bedingung resumeProfile == profile entfernen: nach einem Profilwechsel stuende der Titel des vorigen Profils am Symbol
    @Test fun titelEinesAnderenProfilsZaehltNicht() {
        assertEquals(listOf(QuickActions.Action.SEARCH), actions(QuickActions.entries(true, profile, movie(), other, false)))
        assertEquals(listOf(QuickActions.Action.SEARCH), actions(QuickActions.entries(true, profile, movie(), null, false)))
    }

    @Test fun zweiteAngabe() {
        assertEquals("Paper Moons", QuickActions.subtitle(movie()))
        assertEquals("Harbor Lights · S1 · E2", QuickActions.subtitle(episode()))
        // Ohne Nummern nur die Serie, ohne Serie der Titel der Folge
        assertEquals("Harbor Lights", QuickActions.subtitle(episode(season = null, number = null)))
        assertEquals("Folge 2", QuickActions.subtitle(episode(series = null)))
        assertEquals("Harbor Lights · S1 · E2", QuickActions.entries(true, profile, episode(), profile, false).first().subtitle)
    }

    @Test fun sucheUndAnfragenTragenNichtsMit() {
        assertTrue(QuickActions.entries(true, profile, null, null, true).all { it.subtitle == null && it.itemId == null && it.profileKey == null })
    }

    // Gegenprobe: in `resumeCandidate` die beiden Reihen vertauschen: die erste Erwartung scheitert
    @Test fun weiterschauenVorAlsNaechstes() {
        val started = movie("m1")
        val next = episode("e9")
        assertEquals("m1", QuickActions.resumeCandidate(listOf(started), listOf(next))?.id)
        assertEquals("e9", QuickActions.resumeCandidate(emptyList(), listOf(next))?.id)
        assertNull(QuickActions.resumeCandidate(emptyList(), emptyList()))
    }

    @Test fun nurAbspielbares() {
        val series = BaseItem("s1", "Harbor Lights", "Series")
        val season = BaseItem("z1", "Staffel 1", "Season")
        assertEquals("m2", QuickActions.resumeCandidate(listOf(series, season, movie("m2")), emptyList())?.id)
        assertEquals("e3", QuickActions.resumeCandidate(listOf(series), listOf(episode("e3")))?.id)
    }

    @Test fun hinUndZurueckOhneServerOderBenutzer() {
        val e = QuickActions.entries(true, profile, movie(), profile, true)
        val resume = QuickActions.Target.of(e[0].action.id, e[0].itemId, e[0].profileKey)!!
        assertEquals(QuickActions.Action.RESUME, resume.action)
        assertEquals("m1", resume.itemId)
        assertTrue(resume.belongs(profile))
        assertFalse(resume.belongs(other))
        assertFalse(resume.belongs(null))
        val key = e[0].profileKey!!
        assertFalse(key.contains("jellyfin.example.net") || key.contains("4f1c2e9a8b7d4c6f"))
        assertEquals(QuickActions.Action.SEARCH, QuickActions.Target.of(e[1].action.id, null, null)?.action)
        assertEquals(QuickActions.Action.REQUESTS, QuickActions.Target.of(e[2].action.id, null, null)?.action)
    }

    @Test fun unbekanntOderOhneTitel() {
        assertNull(QuickActions.Target.of("dev.jellycloud.player.quick.unknown", null, null))
        assertNull(QuickActions.Target.of(null, null, null))
        assertNull(QuickActions.Target.of(QuickActions.Action.RESUME.id, null, null))
        assertNull(QuickActions.Target.of(QuickActions.Action.RESUME.id, "m1", null))
        assertNull(QuickActions.Target.of(QuickActions.Action.RESUME.id, null, "abc"))
        // Suche und Anfragen tragen nichts mit, auch wenn der Intent etwas mitbringt
        assertNull(QuickActions.Target.of(QuickActions.Action.SEARCH.id, "m1", "abc")?.itemId)
    }

    // Gegenprobe: in `runs` die Bedingung !covered entfernen: die Erwartung zum Player scheitert
    @Test fun antippenTutNurEtwasWennErlaubt() {
        val e = QuickActions.entries(true, profile, movie(), profile, true)
        val resume = QuickActions.Target.of(e[0].action.id, e[0].itemId, e[0].profileKey)!!
        val search = QuickActions.Target.of(e[1].action.id, null, null)!!
        assertTrue(QuickActions.runs(resume, true, profile, false))
        assertFalse("anderes Profil: kein Wechsel", QuickActions.runs(resume, true, other, false))
        assertFalse("Wiedergabe laeuft", QuickActions.runs(resume, true, profile, true))
        assertFalse("abgemeldet", QuickActions.runs(search, false, null, false))
        assertTrue("Suche gehoert keinem Profil", QuickActions.runs(search, true, other, false))
        assertFalse(QuickActions.runs(search, true, profile, true))
    }
}
