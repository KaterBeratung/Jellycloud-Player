package dev.jellycloud.player.ui.home

import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.HomeRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Regeln des Banners seit Apple Build 100–112 (P2 von Plan-Apple-B114): Folge je Serie fuer "Abspielen", Hoehe, Angaben auf dem Fernseher. */
class HomeBannerRulesTest {
    private fun episode(id: String, series: String?) =BaseItem(id = id, name = "Folge $id", type = "Episode", seriesId = series)

    @Test fun folgeJeSerie() {
        val next = listOf(episode("n1", "s1"), episode("n2", "s2"), episode("n3", "s1"))
        val cont = listOf(episode("c1", "s1"), episode("c3", "s3"), episode("x", null))
        val movie = BaseItem(id = "m", name = "Film", type = "Movie", seriesId = "s4")
        val targets = HomeStore.seriesTargets(mapOf(HomeRows.NEXT_UP to next, HomeRows.CONTINUE to cont + movie))
        // "Als Naechstes" zuerst, je Serie die erste Folge; "Weiterschauen" nur fuer Serien, die dort fehlen; Filme und Folgen ohne Serie zaehlen nicht
        assertEquals("n1", targets["s1"]?.id)
        assertEquals("n2", targets["s2"]?.id)
        assertEquals("c3", targets["s3"]?.id)
        assertNull(targets["s4"])
        assertEquals(3, targets.size)
        assertEquals(emptyMap<String, BaseItem>(), HomeStore.seriesTargets(emptyMap()))
    }

    @Test fun hoehe() {
        // Handy (Apple Build 112): 96 % bis 940 dp, darunter 30 dp fuer die Ueberschrift der ersten Reihe, dazu 92 dp fuer die Statusleiste
        assertEquals(776f, HomeStore.bannerHeight(806f, tablet = false), 0.01f)
        assertEquals(92f + 940f, HomeStore.bannerHeight(2000f, tablet = false), 0.01f)
        // Kleiner Bildschirm: unter dem Banner bleiben die 30 dp fuer die erste Reihe frei
        assertEquals(500f - 30f, HomeStore.bannerHeight(500f, tablet = false), 0.01f)
        // Tablet: 80 % bis 1040 dp, darunter 80 dp, dazu 104 dp
        assertEquals(984f, HomeStore.bannerHeight(1100f, tablet = true), 0.01f)
        assertEquals(104f + 1040f, HomeStore.bannerHeight(1500f, tablet = true), 0.01f)
        assertEquals(704f, HomeStore.bannerHeight(700f, tablet = true), 0.01f)
    }

    @Test fun angabenAufDemFernseher() {
        val film = BaseItem(id = "m", name = "Film", type = "Movie", productionYear = 2024, genres = listOf("Animation", "", "Abenteuer", "Familie"),
            communityRating = 8.1, officialRating = "FSK 6")
        assertEquals(listOf(Format.kindName("Movie"), "2024", "Animation", "Abenteuer", Format.rating(8.1)).joinToString(" · "), kindLine(film))
        val spot = Spotlight.of(film, null, null)
        assertEquals("FSK 6", spot.badge)
        assertEquals(kindLine(film), spot.meta)
        // Ohne Freigabe keine Marke, ohne Angaben nur die Art
        val bare = BaseItem(id = "s", name = "Serie", type = "Series", officialRating = " ")
        assertNull(Spotlight.of(bare, null, null).badge)
        assertEquals(Format.kindName("Series"), kindLine(bare))
    }
}
