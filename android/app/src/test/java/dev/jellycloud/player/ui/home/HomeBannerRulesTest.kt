package dev.jellycloud.player.ui.home

import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.Artwork
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.ImageTags
import dev.jellycloud.player.ui.shell.Page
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

    /** Bis 1.2.121 fielen Serien aus dem Banner, wenn Jellyfin statt ihrer die neue Staffel oder Folge nannte (sie haben kein eigenes Hintergrundbild). */
    @Test fun neueStaffelUndFolgeStehenAlsSerieDa() {
        val backdrop = listOf("b")
        fun series(id: String) = BaseItem(id = id, name = "Serie $id", type = "Series", backdropImageTags = backdrop)
        val season = BaseItem(id = "st", name = "Staffel 2", type = "Season", seriesId = "s1", seriesName = "Serie s1")
        val movie = BaseItem(id = "m", name = "Film", type = "Movie", backdropImageTags = backdrop)
        val new = listOf(season, episode("f1", "s1"), series("s2"), episode("f2", "s2"), episode("f3", "s4"), episode("f4", null))
        assertEquals(listOf("s1", "s2", "s4"), HomeRows.bannerSeriesIds(new))
        // Reihenfolge der Neuzugaenge, jede Serie einmal; was der Server nicht nannte, fehlt
        val known = listOf(series("s1"), series("s2")).associateBy { it.id }
        assertEquals(listOf("s1", "s2"), HomeRows.bannerItems(new, known).map { it.id })
        assertEquals(emptyList<String>(), HomeRows.bannerSeriesIds(listOf(movie, series("s2"))))

        val tv = BaseItem(id = "tv", name = "Serien", type = "CollectionFolder", collectionType = "tvshows")
        val films = BaseItem(id = "f", name = "Filme", type = "CollectionFolder", collectionType = "movies")
        val slides = HomeStore.makeSlides(listOf(films, tv), mapOf(HomeRows.latest("f") to listOf(movie), HomeRows.latest("tv") to new), known, AppPrefs())
        assertEquals(listOf("m", "s1", "s2"), slides.map { it.item.id })
        assertEquals(listOf("Neu in Filme", "Neu in Serien", "Neu in Serien"), slides.map { it.label })
    }

    /** Die Karte einer Staffel nennt die Serie und die Staffel, zeigt ohne eigenes Plakat das der Serie und oeffnet die Serie mit dieser Staffel. */
    @Test fun karteEinerStaffel() {
        val season = BaseItem(id = "st", name = "Staffel 2", type = "Season", seriesId = "s1", seriesName = "Serie", seriesPrimaryImageTag = "p")
        assertEquals("Serie", season.cardTitle)
        assertEquals("Staffel 2", Format.cardDetail(season))
        assertEquals("Staffel 2", season.copy(seriesName = null).cardTitle)
        assertEquals("2024", Format.cardDetail(BaseItem(id = "m", name = "Film", type = "Movie", productionYear = 2024)))
        assertEquals("S1 · E2 · Titel", Format.cardDetail(BaseItem(id = "e", name = "Titel", type = "Episode", parentIndexNumber = 1, indexNumber = 2)))
        val artwork = Artwork("https://server")
        assertEquals("https://server/Items/s1/Images/Primary?maxWidth=400&quality=90&tag=p", artwork.poster(season)?.url)
        assertEquals("https://server/Items/st/Images/Primary?maxWidth=400&quality=90&tag=own", artwork.poster(season.copy(imageTags = ImageTags(primary = "own")))?.url)
        assertEquals(Page.Detail("s1", "Serie", "st"), Page.Detail.of(season))
        assertEquals(Page.Detail("s2", "Serie s2"), Page.Detail.of(BaseItem(id = "s2", name = "Serie s2", type = "Series")))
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
        // Niedriges Fenster (Querformat, geteilter Bildschirm; Apple 147.8/147.24): unter dem Banner bleiben 80 dp. Bis 1.2.101 war es hier 704 dp
        // hoch, hoeher als der Platz ueber der Reiterleiste
        assertEquals(620f, HomeStore.bannerHeight(700f, tablet = true), 0.01f)
        assertEquals(608f, HomeStore.bannerHeight(688f, tablet = true), 0.01f) // 1280 x 800 quer
        assertEquals(104f, HomeStore.bannerHeight(120f, tablet = true), 0.01f)
    }

    /** Apple 145.13: das Banner bleibt hinter der Kopfzeile sichtbar, die Flaeche kommt erst mit seinem Block aus Logo, Angaben und Knoepfen. */
    @Test fun kopfflaecheUeberDemBanner() {
        // Banner 800 hoch, sein Block 220, Kopfzeile mit Auslauf 120: nach 460 Rollweg steht der Block an der Kopfzeile
        assertEquals(460f, HomeStore.barSurfaceAt(800f, 220f, 120f, 8f), 0.01f)
        // Block noch nicht gemessen: spaetestens, wenn die Unterkante des Banners die Kopfzeile erreicht
        assertEquals(680f, HomeStore.barSurfaceAt(800f, 0f, 120f, 8f), 0.01f)
        // Nie frueher als ohne Banner; ohne Banner, sobald die Reihen unter die Kopfzeile laufen
        assertEquals(8f, HomeStore.barSurfaceAt(300f, 220f, 120f, 8f), 0.01f)
        assertEquals(8f, HomeStore.barSurfaceAt(null, 220f, 120f, 8f), 0.01f)
    }

    /** Apple 140.8: die oberste Reihe unter der Kopfzeile bleibt stehen, wenn sich darueber etwas aendert. */
    @Test fun obersteReiheBleibtStehen() {
        fun rows(vararg ids: String) = ids.map { it to 0 }
        val head = 100
        // "Weiterschauen" liegt hinter der Kopfzeile (die Liste haelt sie fest), "Neu in Filme" ist die oberste sichtbare Reihe
        val shown = listOf(HomeStore.Placed("continue", -150, 50), HomeStore.Placed("movies", 50, 350), HomeStore.Placed("shows", 350, 650))
        val before = rows("continue", "movies", "shows")
        val movies = shown[1]
        // Eine Reihe kommt zwischen die verdeckte und die sichtbare; die verdeckte aendert ihren Inhalt; die verdeckte geht
        assertEquals(movies, HomeStore.heldRow(shown, head, before, rows("continue", "top-movies", "movies", "shows")))
        assertEquals(movies, HomeStore.heldRow(shown, head, before, listOf("continue" to 1, "movies" to 0, "shows" to 0)))
        assertEquals(movies, HomeStore.heldRow(shown, head, before, rows("movies", "shows")))
        // Darunter kommt, geht oder aendert sich etwas: die Liste haelt es selbst (ein laufendes Rollen bleibt ungestoert)
        assertNull(HomeStore.heldRow(shown, head, before, rows("continue", "movies", "top-movies", "shows")))
        assertNull(HomeStore.heldRow(shown, head, before, listOf("continue" to 0, "movies" to 1, "shows" to 0)))
        assertNull(HomeStore.heldRow(shown, head, before, rows("continue", "movies")))
        // Die oberste sichtbare Reihe geht selbst: was darunter steht, rueckt nach
        assertNull(HomeStore.heldRow(shown, head, before, rows("continue", "shows")))
        // Die oberste sichtbare Reihe ist die erste im Bild der Liste: die Liste haelt sie selbst
        val flush = listOf(HomeStore.Placed("movies", 40, 340), HomeStore.Placed("shows", 340, 640))
        assertNull(HomeStore.heldRow(flush, head, before, rows("continue", "top-movies", "movies", "shows")))
        // Das Banner schaut unter der Kopfzeile hervor: es bleibt, die Reihen darunter ruecken
        val banner = listOf(HomeStore.Placed("hero", -300, 400), HomeStore.Placed("continue", 400, 700))
        assertNull(HomeStore.heldRow(banner, head, before, rows("top-movies", "continue", "movies", "shows")))
        // Das Banner liegt hinter der Kopfzeile, die erste Reihe ist die oberste sichtbare: eine neue Reihe davor verschiebt sie nicht
        val behind = listOf(HomeStore.Placed("hero", -760, 40), HomeStore.Placed("continue", 40, 340))
        assertEquals(behind[1], HomeStore.heldRow(behind, head, before, rows("top-movies", "continue", "movies", "shows")))
        assertNull(HomeStore.heldRow(behind, head, before, rows("continue", "top-movies", "movies", "shows")))
        assertNull(HomeStore.heldRow(emptyList(), head, before, before))
    }

    @Test fun angabenAufDemFernseher() {
        val film = BaseItem(id = "m", name = "Film", type = "Movie", productionYear = 2024, genres = listOf("Animation", "", "Abenteuer", "Familie"),
            communityRating = 8.1, officialRating = "FSK 6")
        assertEquals(listOf(Format.kindName("Movie"), "2024", "Animation", "Abenteuer").joinToString(" · "), kindLine(film))
        assertEquals("FSK 6", ratingBadge(film))
        // Ohne Freigabe keine Marke, ohne Angaben nur die Art
        val bare = BaseItem(id = "s", name = "Serie", type = "Series", officialRating = " ")
        assertNull(ratingBadge(bare))
        assertEquals(Format.kindName("Series"), kindLine(bare))
    }

    /** ChildCount einer Serie aus "Neueste" ist bei Jellyfin 10.10 und 10.11 die Zahl ihrer neuen Folgen: das Banner nannte sie bis 1.2.128 "5 Staffeln". */
    @Test fun angabenOhneStaffeln() {
        val series = BaseItem(id = "s", name = "Serie", type = "Series", productionYear = 2023, officialRating = "FSK 12", childCount = 5, communityRating = 8.1)
        assertEquals("2023 · FSK 12 · ★ 8.1", heroMeta(series))
    }
}
