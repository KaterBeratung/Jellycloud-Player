package dev.jellycloud.player.core

import dev.jellycloud.player.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Neuerungen der App (Plan-Apple-B115 N4, Apple 115.10): Liste, Speicher je Profil und Regeln der Kapsel wie `src/shared/app-news.js` der Windows-App
 * (test/app-news.test.js), dazu die Plattform (Handy/TV) und das Zusammenfuehren mit den Mitteilungen zu Seerr in `NotificationCenter`.
 */
class AppNewsTest {
    private val build = AppNews.versionCode("1.2.63")!!

    @Test fun versionen() {
        assertEquals(1_002_063L, AppNews.versionCode("1.2.63"))
        assertEquals(1_002_063L, AppNews.versionCode(" 1.2.63-beta "))
        assertEquals(10_000_000L, AppNews.versionCode("10.0.0"))
        assertNull(AppNews.versionCode("web"))
        assertNull(AppNews.versionCode(""))
        assertNull(AppNews.versionCode(null))
        assertNull(AppNews.versionCode("1.2"))
        assertEquals(AppNews.FIRST, build)
    }

    /**
     * Die Nummer des Pakets (versionCode in android/app/build.gradle) ist dieselbe Zahl: drei Ziffern je Stelle. Mit zwei Ziffern (bis 1.2.99) haette
     * 1.2.100 die Nummer von 1.3.0 bekommen.
     */
    @Test fun paketnummer() {
        assertEquals(AppNews.versionCode(BuildConfig.VERSION_NAME), BuildConfig.VERSION_CODE.toLong())
        assertTrue(AppNews.versionCode("1.2.100")!! > AppNews.versionCode("1.2.99")!!)
        assertTrue(AppNews.versionCode("1.2.100")!! < AppNews.versionCode("1.3.0")!!)
        // ueber jeder Nummer der alten Zaehlung (1.2.99 = 10299): Android nimmt die App als Update an
        assertTrue(AppNews.versionCode("1.2.100")!! > 10_299L)
    }

    @Test fun katalog() {
        val ids = AppNews.catalog.map { it.id }
        assertEquals(listOf("news-133-chromecast", "news-115-zwei-adressen", "news-115-buchstaben", "news-115-filter-merken", "news-115-kurzbefehle"), ids)
        assertTrue(ids.all(AppNews::isNews))
        // Kurzbefehle am App-Symbol (N5): seit 1.2.64, nur Handy und Tablet, ohne Ziel; wer 1.2.63 schon hatte, bekommt nur sie
        val shortcuts = AppNews.byId(AppNews.SHORTCUTS)!!
        assertNull(shortcuts.target)
        assertEquals(setOf(AppNews.Platform.PHONE), shortcuts.platforms)
        val next = AppNews.versionCode("1.2.64")!!
        assertEquals(listOf(AppNews.SHORTCUTS), AppNews.due(build, next, AppNews.Platform.PHONE).map { it.id })
        assertEquals(0, AppNews.due(build, next, AppNews.Platform.TV).size)
        assertEquals(4, AppNews.due(build - 1, next, AppNews.Platform.PHONE).size)
        assertEquals(3, AppNews.due(build - 1, next, AppNews.Platform.TV).size)
        // Uebertragen auf Chromecast: seit 1.2.134, nur Handy und Tablet
        val cast = AppNews.versionCode("1.2.134")!!
        assertEquals(listOf(AppNews.GOOGLE_CAST), AppNews.due(cast - 1, cast, AppNews.Platform.PHONE).map { it.id })
        assertEquals(0, AppNews.due(cast - 1, cast, AppNews.Platform.TV).size)
        assertFalse(AppNews.isNews("seerr-1-available"))
        assertEquals(ids.toSet().size, ids.size)
        assertEquals(AppNews.Target.MOVIES, AppNews.byId("news-115-buchstaben")?.target)
        assertNull(AppNews.byId("news-gibt-es-nicht"))
        // Faellig: nach dem gesehenen Stand bis zur Version, nur auf der eigenen Plattform
        assertEquals(3, AppNews.due(build - 1, build, AppNews.Platform.PHONE).size)
        assertEquals(0, AppNews.due(build, build, AppNews.Platform.PHONE).size)
        assertEquals(0, AppNews.due(build - 2, build - 1, AppNews.Platform.TV).size)
        val phoneOnly = listOf(AppNews.Item("news-x", build, setOf(AppNews.Platform.PHONE), null))
        assertEquals(0, AppNews.due(build - 1, build, AppNews.Platform.TV, phoneOnly).size)
        assertEquals(1, AppNews.due(build - 1, build, AppNews.Platform.PHONE, phoneOnly).size)
    }

    @Test fun neuesProfilBekommtKeine() {
        val s = AppNews.Store()
        assertEquals(emptyList<AppNews.Item>(), s.deliver(build, AppNews.Platform.PHONE, 1_000))
        assertEquals(build, s.seenThrough)
        assertTrue(s.entries.isEmpty() && s.announce.isEmpty())
        // Ohne lesbare Version bleibt alles, wie es ist
        val t = AppNews.Store()
        t.deliver(null, AppNews.Platform.PHONE, 1_000)
        assertNull(t.seenThrough)
    }

    @Test fun vorbereitetesProfilBekommtSieEinmal() {
        val s = AppNews.Store()
        assertTrue(s.prepare())
        assertFalse("nur einmal", s.prepare())
        assertEquals(AppNews.FIRST - 1, s.seenThrough)
        val fresh = s.deliver(build, AppNews.Platform.PHONE, 5_000)
        assertEquals(3, fresh.size)
        assertEquals(fresh.map { it.id }, s.announce)
        assertTrue(s.entries.all { !it.read && it.date == 5_000L })
        assertEquals(fresh.map { it.id }, AppNews.pendingAnnouncement(s))
        // Dieselbe Version noch einmal: nichts Neues, die Kapsel steht weiter aus
        assertTrue(s.deliver(build, AppNews.Platform.PHONE, 6_000).isEmpty())
        assertEquals(3, s.announce.size)
        // Erschienen: kommt fuer diese Lieferung nicht wieder
        assertTrue(s.announced())
        assertFalse(s.announced())
        assertTrue(AppNews.pendingAnnouncement(s).isEmpty())
        assertEquals(3, s.entries.count { !it.read })
    }

    @Test fun lesenEntfernenUndNieWieder() {
        val s = AppNews.Store().apply { prepare(); deliver(build, AppNews.Platform.PHONE, 1_000) }
        assertTrue(s.markRead("news-115-zwei-adressen"))
        assertFalse("schon gelesen", s.markRead("news-115-zwei-adressen"))
        assertEquals("gelesen faellt aus der Kapsel", listOf("news-115-buchstaben", "news-115-filter-merken"), AppNews.pendingAnnouncement(s))
        assertTrue(s.markRead("news-115-zwei-adressen", read = false))
        assertFalse(s.markRead("news-unbekannt"))
        assertTrue(s.remove("news-115-buchstaben"))
        assertFalse(s.remove("news-115-buchstaben"))
        assertTrue(s.markAllRead())
        assertFalse(s.markAllRead())
        assertTrue(s.removeAll())
        assertFalse(s.removeAll())
        // Entfernte kommen nicht wieder, auch nicht aus einem gespeicherten Stand mit aelterer Version
        val again = AppNews.Store(s.serialize())
        val old = AppNews.Store(again.serialize().replace("\"seenThrough\":${build}", "\"seenThrough\":${build - 1}"))
        assertEquals(build - 1, old.seenThrough)
        assertTrue(old.deliver(build, AppNews.Platform.PHONE, 9_000).isEmpty())
        assertTrue(old.entries.isEmpty())
    }

    @Test fun speicherTolerant() {
        val s = AppNews.Store().apply { prepare(); deliver(build, AppNews.Platform.PHONE, 1_000); markRead("news-115-buchstaben") }
        val back = AppNews.Store(s.serialize())
        assertEquals(s.seenThrough, back.seenThrough)
        assertEquals(s.entries, back.entries)
        assertEquals(s.announce, back.announce)
        // Je Feld tolerant: ein falscher Eintrag verwirft nicht den Rest, doppelte zaehlen einmal, Mitteilungen zu Seerr gehoeren nicht hierher
        val mixed = AppNews.Store("""{"seenThrough":"1002063","entries":[{"id":"news-a","date":1,"read":true},{"id":"news-a","date":2},""" +
            """{"id":"seerr-1-available","date":1},{"id":"news-b"},7],"announce":["news-a",3,""],"removed":"x"}""")
        assertNull("Version als Text gilt nicht", mixed.seenThrough)
        assertEquals(listOf(AppNews.Entry("news-a", 1, true)), mixed.entries)
        assertEquals(listOf("news-a"), mixed.announce)
        assertNull(AppNews.Store("kein json").seenThrough)
        assertNull(AppNews.Store(null).seenThrough)
    }

    @Test fun kapselRegeln() {
        assertFalse(AppNews.addressPending(notice = false, checkRunning = true, alternate = false))
        assertTrue(AppNews.addressPending(notice = false, checkRunning = true, alternate = true))
        assertTrue(AppNews.addressPending(notice = true, checkRunning = false, alternate = false))
        assertEquals(AppNews.Step.SHOW, AppNews.capsuleStep(false, false, false, false, false))
        // Sie wartet auf alles, entfaellt aber nie (anders als "Verbunden über …")
        for (i in 0 until 5) {
            val f = BooleanArray(5) { it == i }
            assertEquals(AppNews.Step.WAIT, AppNews.capsuleStep(f[0], f[1], f[2], f[3], f[4]))
        }
    }

    // ---------- In der Mitteilungszentrale ----------

    private class Center(var build: Long? = AppNews.FIRST, val io: NotificationIo = MemoryNotificationIo(), platform: AppNews.Platform = AppNews.Platform.PHONE) {
        var time = 10_000L
        val center = NotificationCenter(io, { time }, newsBuild = { build }, newsPlatform = platform)
        val state get() = center.state.value
    }

    @Test fun zentraleNeuesUndVorbereitetesProfil() {
        val c = Center()
        c.center.activate("server|neu", null)
        assertTrue("ein Profil ohne Seerr hat die Uebersicht", c.state.available)
        assertFalse(c.state.active)
        assertEquals("neues Profil: keine Neuerungen", 0, c.state.notice)
        assertTrue(c.state.entries.isEmpty())

        c.center.prepareNews(listOf("server|alt", "server|neu"))
        c.center.activate("server|alt", null)
        assertEquals("server|alt", c.state.profile)
        assertEquals(3, c.state.notice)
        assertEquals(3, c.state.unread)
        assertEquals(listOf("news-115-zwei-adressen", "news-115-buchstaben", "news-115-filter-merken"), c.state.announce)
        assertEquals(listOf("news-115-zwei-adressen", "news-115-buchstaben", "news-115-filter-merken"), c.state.entries.map { it.id })
        // "server|neu" war schon gespeichert (mit Stand): prepare aendert nichts, es bleibt ohne
        c.center.activate("server|neu", null)
        assertEquals(0, c.state.notice)
        // Einmal je Geraet: der naechste Start bereitet nichts mehr vor, ein seither angemeldetes Profil ist neu
        c.center.prepareNews(listOf("server|spaeter"))
        c.center.activate("server|spaeter", null)
        assertEquals(0, c.state.notice)
        assertTrue(c.state.entries.isEmpty())
        // Ablage: je Profil "<Kurzkennung>-news", dazu das Merkmal des Geraets (ohne Adresse oder Name)
        assertEquals(listOf("news-prepared"), c.io.names().filter { !Regex("^[0-9a-f]{12}-news$").matches(it) })
        assertEquals(4, c.io.names().size)
    }

    /** Das Merkmal "schon vorbereitet" ueberlebt den Neustart (eigene Ablage, nicht die Einstellungen der App). */
    @Test fun vorbereitungEinmalJeGeraet() {
        val io = MemoryNotificationIo()
        NotificationCenter(io, newsBuild = { AppNews.FIRST }).prepareNews(emptyList())
        val later = NotificationCenter(io, newsBuild = { AppNews.FIRST })
        later.prepareNews(listOf("p"))
        later.activate("p", null)
        assertEquals("erst nach der Vorbereitung gespeichert: neu", 0, later.state.value.notice)
        val fresh = MemoryNotificationIo()
        NotificationCenter(fresh, newsBuild = { AppNews.FIRST }).apply { prepareNews(listOf("p")); activate("p", null) }.let {
            assertEquals("schon vor der Vorbereitung gespeichert", 3, it.state.value.notice)
        }
    }

    @Test fun zentraleLesenEntfernenAusgeschaltet() {
        val c = Center()
        c.center.prepareNews(listOf("p"))
        c.center.activate("p", "https://seerr.test")
        assertTrue(c.state.active && c.state.preferences.enabled)
        assertEquals(3, c.state.notice)
        c.center.newsAnnounced()
        assertTrue(c.state.announce.isEmpty())
        assertEquals("die Kapsel nimmt den Punkt nicht", 3, c.state.notice)
        c.center.markRead("news-115-buchstaben")
        assertEquals(2, c.state.notice)
        assertTrue(c.state.entries.single { it.id == "news-115-buchstaben" }.read)
        // Ausgeschaltet (der Schalter gilt mit Seerr): kein Punkt, auch nicht fuer Neuerungen; die Eintraege bleiben
        c.center.setPreferences(c.center.preferences.copy(enabled = false))
        assertEquals(0, c.state.notice)
        assertEquals(2, c.state.unread)
        assertEquals(3, c.state.entries.size)
        c.center.setPreferences(c.center.preferences.copy(enabled = true))
        c.center.remove("news-115-zwei-adressen")
        assertEquals(2, c.state.entries.size)
        c.center.markAllRead()
        assertEquals(0, c.state.notice)
        c.center.removeAll()
        assertTrue(c.state.entries.isEmpty())
        // Nach einem Neustart: nichts kommt wieder
        val again = NotificationCenter(c.io, newsBuild = { AppNews.FIRST })
        again.activate("p", "https://seerr.test")
        assertTrue(again.state.value.entries.isEmpty())
    }

    @Test fun zentraleKapselWartetBisErschienen() {
        val c = Center()
        c.center.prepareNews(listOf("p"))
        c.center.activate("p", null)
        // Ein Neustart, bevor die Kapsel erschien: sie steht weiter aus
        val again = NotificationCenter(c.io, newsBuild = { AppNews.FIRST })
        again.activate("p", null)
        assertEquals(3, again.state.value.announce.size)
        again.newsAnnounced()
        val third = NotificationCenter(c.io, newsBuild = { AppNews.FIRST })
        third.activate("p", null)
        assertTrue(third.state.value.announce.isEmpty())
        assertEquals(3, third.state.value.notice)
    }

    @Test fun zentraleProfilwechselUmzugVergessen() {
        val c = Center()
        c.center.prepareNews(listOf("a", "b"))
        c.center.activate("a", "https://seerr.test")
        assertEquals("a", c.state.profile)
        c.center.activate("b", null)
        assertEquals("b", c.state.profile)
        assertEquals(3, c.state.notice)
        c.center.activate(null, null)
        assertFalse(c.state.available)
        assertNull(c.state.profile)
        assertEquals(0, c.state.notice)
        // Neue Kennung (Adresse geaendert): die Neuerungen ziehen mit
        c.center.activate("a", "https://seerr.test")
        c.center.markRead("news-115-buchstaben")
        c.center.move("a", "a2")
        c.center.activate("a2", "https://seerr.test")
        assertEquals(2, c.state.notice)
        // Seerr getrennt: die Neuerungen bleiben; Profil entfernt: sie gehen mit
        c.center.forget("a2", "https://seerr.test")
        assertEquals(3, c.state.entries.size)
        c.center.forget("a2")
        assertFalse(c.state.available)
        assertTrue(c.io.names().none { it.startsWith(Notifications.shortHash("a2")) })
    }

    @Test fun zentraleMischtNeuesteZuerst() {
        val io = MemoryNotificationIo()
        val c = Center(io = io)
        c.center.prepareNews(listOf("p"))
        c.time = 50_000
        c.center.activate("p", null)
        val dates = c.state.entries.map { it.date }
        assertEquals(listOf(50_000L, 50_000L, 50_000L), dates)
        assertTrue(c.state.entries.all { it is NotificationCenter.Entry.News })
        // Eine Neuerung, die diese Fassung nicht mehr kennt, faellt weg
        val shorter = NotificationCenter(io, newsBuild = { AppNews.FIRST }, newsCatalog = listOf(AppNews.byId("news-115-zwei-adressen")!!))
        shorter.activate("p", null)
        assertEquals(listOf("news-115-zwei-adressen"), shorter.state.value.entries.map { it.id })
        assertEquals(1, shorter.state.value.notice)
    }

    @Test fun fernseherBekommtNurSeine() {
        val c = Center(platform = AppNews.Platform.TV)
        c.center.prepareNews(listOf("p"))
        c.center.activate("p", null)
        assertEquals("die drei gelten auch auf dem Fernseher", 3, c.state.entries.size)
    }
}
