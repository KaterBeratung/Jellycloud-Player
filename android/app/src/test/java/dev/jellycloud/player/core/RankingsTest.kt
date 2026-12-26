package dev.jellycloud.player.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

/** Faelle aus test/rankings.test.js der Windows-App (RankingRulesTests und NumeralAuraTests der Apple-App). */
class RankingsTest {
    private fun ranking(ids: List<Int>, kind: Rankings.Kind = Rankings.Kind.MOVIES) = ids.map { Rankings.Entry(it, kind, "T$it") }
    private val M = Rankings.Kind.MOVIES
    private val S = Rankings.Kind.SERIES

    @Test fun zeitraeume() {
        assertEquals(listOf("day", "week"), Rankings.windows(true))
        assertEquals(listOf("day", "week"), Rankings.windows(null))
        assertEquals(listOf("day"), Rankings.windows(false))
        assertEquals("week", AppPrefs().rankingWindow)
        assertEquals("week", Rankings.normWindow("quatsch"))
    }

    @Test fun reihenfolgeBleibtNurVorhandeneHoechstensZehn() {
        val index = (1..40).filter { it % 2 == 0 }.associateWith { "item$it" }
        assertEquals((1..10).map { "item${it * 2}" }, Rankings.match(ranking((1..40).toList()), M, index))
        assertEquals(listOf("item2", "item4"), Rankings.match(ranking(listOf(5, 2, 7, 4)), M, index))
        assertEquals(listOf("b"), Rankings.match(ranking(listOf(1, 2, 3)), M, mapOf(2 to "b")))
        assertEquals(emptyList<String>(), Rankings.match(ranking(listOf(1, 2, 3)), M, emptyMap()))
        assertEquals(listOf("a", "b"), Rankings.match(ranking(listOf(7, 7, 8, 9, 8)), M, mapOf(7 to "a", 8 to "b", 9 to "a")))
    }

    @Test fun filmeUndSerienGetrennt() {
        val mixed = ranking(listOf(100, 200), M) + ranking(listOf(100, 300), S)
        assertEquals(listOf("film100", "film200"), Rankings.match(mixed, M, mapOf(100 to "film100", 200 to "film200")))
        assertEquals(listOf("serie100"), Rankings.match(mixed, S, mapOf(100 to "serie100")))
        assertEquals(emptyList<String>(), Rankings.match(ranking(listOf(100), S), M, mapOf(100 to "film100")))
    }

    @Test fun zwischenspeicherJeServerProfilSeerrUndZeitraum() {
        val base = Rankings.cacheKey("https://a", "u1", "https://seerr-a", "week")
        assertNotEquals(base, Rankings.cacheKey("https://b", "u1", "https://seerr-a", "week"))
        assertNotEquals(base, Rankings.cacheKey("https://a", "u2", "https://seerr-a", "week"))
        assertNotEquals(base, Rankings.cacheKey("https://a", "u1", "https://seerr-b", "week"))
        assertNotEquals(base, Rankings.cacheKey("https://a", "u1", "https://seerr-a", "day"))
        assertEquals(base, Rankings.cacheKey("https://a", "u1", "https://seerr-a", "week"))
        assertEquals("Im Trend diese Woche · aus deiner Mediathek · Quelle Seerr", Rankings.caption("week"))
        assertEquals("Im Trend heute · aus deiner Mediathek · Quelle Seerr", Rankings.caption("day"))
        assertEquals("Trending this week · from your library · via Seerr", Rankings.caption("week", "en"))
    }

    @Test fun reihenDerStartseite() {
        assertEquals(listOf("continue", "nextUp", "myRequests", "seerrWatchlist", "top10Movies", "top10Series", "latest:lib", "favorites", "trending",
            "seerrDiscover", "seerrPopularMovies", "seerrPopularSeries", "seerrUpcomingMovies", "seerrUpcomingSeries"), HomeRows.defaultOrder(listOf("lib")))
    }

    private fun page(json: String, kind: Rankings.Kind, p: Int = 1) = Rankings.parsePage(JellyJson.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject, kind, p)

    @Test fun seiteLesen() {
        val ok = page("""{"page":1,"totalPages":5,"results":[{"id":1,"mediaType":"movie","title":"A"},{"id":2,"mediaType":"movie","title":"B"}]}""", M)
        assertEquals(true, ok.honored)
        assertTrue(ok.more)
        assertEquals(listOf(1, 2), ok.titles.map { it.tmdbId })
        val mixed = page("""{"page":1,"totalPages":1,"results":[{"id":1,"mediaType":"movie","title":"Film"},{"id":9,"mediaType":"tv","name":"Serie"},
            {"id":5,"mediaType":"person","name":"Jemand"},{"id":2,"mediaType":"tv","name":"Serie 2"}]}""", S)
        assertEquals(false, mixed.honored)
        assertFalse(mixed.more)
        assertEquals(listOf(9, 2), mixed.titles.map { it.tmdbId })
        assertNull(page("""{"page":1,"totalPages":1,"results":[]}""", S).honored)
        assertEquals(false, page("""{"results":[{"id":5,"mediaType":"person","name":"X"}]}""", M).honored)
    }

    // ---------- Laden ----------

    private class Fake(val movies: Map<Int, String> = emptyMap(), val series: Map<Int, String> = emptyMap(), val trendMovies: List<Int> = emptyList(),
                       val trendSeries: List<Int> = emptyList(), val fail: Boolean = false, val delayMs: Long = 0) {
        val pages = mutableListOf<String>()
        var itemCalls = 0
        suspend fun index(k: Rankings.Kind): Map<Int, String> { delay(delayMs); return if (k == Rankings.Kind.SERIES) series else movies }
        suspend fun items(ids: List<String>): List<BaseItem> {
            itemCalls++
            delay(delayMs)
            val allowed = movies.values.toSet() + series.values
            return ids.filter { it in allowed }.map { BaseItem(id = it, name = "Titel $it") }
        }
        fun rankingPage(k: Rankings.Kind, w: String, p: Int): Rankings.Page {
            pages += "${k.name.lowercase()}:$p"
            if (fail) throw SeerrError("Netzwerkfehler: nicht erreichbar")
            val all = if (k == Rankings.Kind.MOVIES) trendMovies else trendSeries
            val slice = all.drop((p - 1) * 20).take(20)
            val type = if (k == Rankings.Kind.MOVIES) "movie" else "tv"
            val json = """{"page":$p,"totalPages":${maxOf(1, (all.size + 19) / 20)},"results":[${slice.joinToString(",") { """{"id":$it,"mediaType":"$type","title":"T$it","name":"T$it"}""" }}]}"""
            return Rankings.parsePage(JellyJson.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject, k, p)
        }
        suspend fun load(window: String = "week") = Rankings.load({ index(it) }, { k, w, p -> rankingPage(k, w, p) }, { items(it) }, window)
    }

    @Test fun zehnVorhandeneAuchAufSpaeterenSeiten() = runBlocking {
        val trend = (1..100).toList()
        val f = Fake(movies = trend.filter { it % 5 == 0 }.associateWith { "m$it" }, trendMovies = trend, trendSeries = listOf(777))
        val top = f.load()
        assertEquals((1..10).map { "m${it * 5}" }, top.movies.map { it.id })
        assertEquals(emptyList<BaseItem>(), top.series)
        assertEquals("week", top.window)
        assertTrue(top.honors)
        assertEquals(listOf("movies:1", "movies:2", "movies:3"), f.pages.filter { it.startsWith("movies") })
    }

    @Test fun hoechstensFuenfSeiten() = runBlocking {
        val f = Fake(movies = mapOf(9999 to "m"), trendMovies = (1..400).toList())
        assertEquals(emptyList<BaseItem>(), f.load("day").movies)
        assertEquals(Rankings.MAX_PAGES, f.pages.count { it.startsWith("movies") })
    }

    @Test fun nurWasDasProfilSehenDarf() = runBlocking {
        val top = Fake(movies = mapOf(1 to "m1", 3 to "m3"), trendMovies = listOf(1, 2, 3), trendSeries = listOf(1)).load()
        assertEquals(listOf("m1", "m3"), top.movies.map { it.id })
        assertEquals(emptyList<BaseItem>(), top.series)
    }

    @Test fun aelteresSeerrLiefertHeute() = runBlocking {
        val json = """{"page":1,"totalPages":1,"results":[{"id":4,"mediaType":"tv","name":"S"},{"id":1,"mediaType":"movie","title":"F"},{"id":2,"mediaType":"movie","title":"G"}]}"""
        val f = Fake(movies = mapOf(2 to "m2", 1 to "m1"), series = mapOf(4 to "s4"))
        val top = Rankings.load({ f.index(it) }, { k, _, p -> Rankings.parsePage(JellyJson.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject, k, p) }, { f.items(it) }, "week")
        assertEquals(listOf("m1", "m2"), top.movies.map { it.id })
        assertEquals(listOf("s4"), top.series.map { it.id })
        assertFalse(top.honors)
        assertEquals("day", top.window)
    }

    @Test fun nichtErreichbarOhneErsatz() {
        val e = assertThrows(SeerrError::class.java) { runBlocking { Fake(movies = mapOf(1 to "m1"), fail = true).load() } }
        assertTrue(e.message!!.contains("nicht erreichbar"))
    }

    // ---------- Zwischenspeicher ----------

    @Test fun ohneSeerrKeineQuelle() = runBlocking {
        var asked = false
        assertNull(Rankings.Store().get(null, full = { asked = true; error("") }, items = { emptyList() }))
        assertFalse(asked)
    }

    @Test fun profilwechselVerwirftDieVerspaeteteAntwort() = runBlocking {
        val store = Rankings.Store()
        val slow = Fake(movies = mapOf(1 to "m1", 2 to "m2", 3 to "m3"), trendMovies = listOf(1, 2, 3), delayMs = 200)
        val fast = Fake(movies = mapOf(3 to "m3"), trendMovies = listOf(1, 2, 3))
        val first = async { runCatching { store.get("a|erwachsen", full = { slow.load() }, items = { slow.items(it) }) } }
        delay(20)
        val second = store.get("a|kind", full = { fast.load() }, items = { fast.items(it) })
        assertEquals(listOf("m3"), second!!.movies.map { it.id })
        assertTrue(first.await().exceptionOrNull() is Rankings.Store.Stale)
        assertEquals(listOf("m3"), store.current!!.movies.map { it.id })
    }

    @Test fun halbeStundeGueltigFehlerBehaltenDieListe() = runBlocking {
        var clock = 1000L
        val store = Rankings.Store { clock }
        val f = Fake(movies = mapOf(1 to "m1"), trendMovies = listOf(1))
        var loads = 0
        var failing = false
        suspend fun get(force: Boolean) = store.get("k", force, full = { loads++; if (failing) throw SeerrError("Seerr nicht erreichbar"); f.load() }, items = { f.items(it) })
        get(false)
        val before = f.itemCalls
        get(false)
        assertEquals(1, loads)
        assertEquals(before + 2, f.itemCalls)
        get(true)
        assertEquals(2, loads)
        clock += Rankings.LIFETIME_MS + 1
        failing = true
        val kept = get(false)
        assertEquals(3, loads)
        assertEquals(listOf("m1"), kept!!.movies.map { it.id })
        assertEquals("Seerr nicht erreichbar", store.failure)
    }

    @Test fun gleichzeitigeWuenscheTeilenEinLaden() = runBlocking {
        val store = Rankings.Store()
        var loads = 0
        val full: suspend () -> Rankings.Result = { loads++; delay(30); Rankings.Result("week", emptyList(), emptyList(), true) }
        val a = async { store.get("k", full = full, items = { emptyList() }) }
        val b = async { store.get("k", force = true, full = full, items = { emptyList() }) }
        a.await(); b.await()
        assertEquals(1, loads)
    }

    /**
     * Scheitert eine spaetere Seite der Trends, steht die kuerzere Liste da, gilt aber nicht als frisch und kommt nicht in die Ablage: das naechste Laden holt
     * sie ganz. Bis 1.2.128 blieb sie 30 Minuten lang kurz, auch nach einem Neustart.
     */
    @Test fun unvollstaendigeListeGiltNichtAlsFrisch() = runBlocking {
        val slot = Rankings.MemorySlot()
        val store = Rankings.Store(slot) { 1_000_000L }
        var failing = true
        suspend fun get() = store.get(KEY, full = {
            Rankings.load(index = { k -> if (k == M) mapOf(1 to M1, 2 to M2) else emptyMap() }, window = "week",
                rankingPage = { k, _, p -> if (p == 2 && failing) throw SeerrError("Seite 2") else Rankings.Page(listOf(Rankings.Entry(p, k, "T$p")), true, p < 2) },
                items = { ids -> ids.map { BaseItem(id = it, name = "Titel $it") } })
        }, items = { ids -> ids.map { BaseItem(id = it, name = "Titel $it") } })
        assertEquals("was da ist, steht da", listOf(M1), get()!!.movies.map { it.id })
        assertNull("nicht in der Ablage", slot.text)
        failing = false
        assertEquals("gleich das naechste Mal ganz", listOf(M1, M2), get()!!.movies.map { it.id })
        assertTrue(slot.text != null)
    }

    /** Geht, wer zuerst gefragt hat ("Startseite anpassen" gleich wieder verlassen), laedt es fuer die uebrigen weiter; bis 1.2.128 brach es fuer alle ab. */
    @Test fun derErsteAufruferKannGehen() = runBlocking {
        val slot = Rankings.MemorySlot()
        val store = Rankings.Store(slot)
        val f = Fake(movies = mapOf(1 to M1), trendMovies = listOf(1), delayMs = 60)
        var loads = 0
        suspend fun get() = store.get(KEY, full = { loads++; f.load() }, items = { f.items(it) })
        val editor = launch { get() }
        delay(20)
        val home = async { runCatching { get() } }
        delay(20)
        editor.cancel()
        assertEquals(listOf(M1), home.await().getOrNull()?.movies?.map { it.id })
        assertEquals(1, loads)
        // Geht auch der letzte, ist das Ergebnis trotzdem gemerkt
        store.forget()
        val alone = launch { get() }
        delay(20)
        alone.cancel()
        withTimeout(5_000) { while (slot.text == null) delay(10) }
        get()
        assertEquals("nicht noch einmal geladen", 2, loads)
    }

    // ---------- Die zuletzt geladene Rangfolge in der Ablage (Apple 145.22; wie test/rankings.test.js) ----------

    private val KEY = Rankings.cacheKey("https://jelly.example", "user-1", "https://seerr.example", "week")
    private val OTHER = Rankings.cacheKey("https://jelly.example", "user-2", "https://seerr.example", "week")
    private val M1 = "aaaaaa01"
    private val M2 = "aaaaaa02"
    private val S7 = "bbbbbb07"

    @Test fun ablageUeberdauertDenNeustart() = runBlocking {
        var clock = 1_000_000L
        val slot = Rankings.MemorySlot()
        val f = Fake(movies = mapOf(1 to M1, 2 to M2), series = mapOf(7 to S7), trendMovies = listOf(2, 1), trendSeries = listOf(7))
        Rankings.Store(slot) { clock }.get(KEY, full = { f.load() }, items = { f.items(it) })
        assertEquals(1, slot.writes)

        // Neustart der App: ein neuer Speicher ueber derselben Ablage kennt die Rangfolge, ohne zu laden
        val again = Rankings.Store(slot) { clock }
        val pages = f.pages.size
        val itemCalls = f.itemCalls
        val kept = again.remembered(KEY)!!
        assertEquals(listOf(M2, M1), kept.movies.map { it.id })
        assertEquals(listOf(S7), kept.series.map { it.id })
        assertEquals("Titel $M2", kept.movies.first().name)
        assertEquals("week", kept.window)
        assertEquals(1_000_000L, kept.loadedAt)
        assertTrue(kept.honors)
        assertEquals("keine Anfrage", pages to itemCalls, f.pages.size to f.itemCalls)
        assertNull("ohne Schluessel (kein Seerr) nichts", again.remembered(null))
        assertNull("ohne Ablage nichts", Rankings.Store().remembered(KEY))

        // Innerhalb der halben Stunde gilt die Rangfolge der Ablage wie jede gemerkte: nur die Eintraege kommen frisch
        clock += 60_000
        var loads = 0
        val fresh = again.get(KEY, full = { loads++; f.load() }, items = { f.items(it) })!!
        assertEquals(0, loads)
        assertEquals(itemCalls + 2, f.itemCalls)
        assertEquals(listOf(M2, M1), fresh.movies.map { it.id })

        // Danach wird neu geladen; scheitert das, bleibt die gemerkte stehen
        val late = Rankings.Store(slot) { clock + Rankings.LIFETIME_MS }
        val held = late.get(KEY, full = { loads++; throw SeerrError("Seerr nicht erreichbar") }, items = { f.items(it) })!!
        assertEquals(1, loads)
        assertEquals(listOf(M2, M1), held.movies.map { it.id })
        assertEquals("Seerr nicht erreichbar", late.failure)

        // Eine Rangfolge aus der Zukunft (Uhr zurueckgestellt) steht da, gilt aber nicht als frisch
        val early = Rankings.Store(slot) { 500_000L }
        assertEquals(listOf(M2, M1), early.remembered(KEY)!!.movies.map { it.id })
        early.get(KEY, full = { loads++; f.load() }, items = { f.items(it) })
        assertEquals(2, loads)
    }

    @Test fun ablageNurFuerIhrenSchluesselUndNurLesbares() = runBlocking {
        val slot = Rankings.MemorySlot()
        val f = Fake(movies = mapOf(1 to M1), trendMovies = listOf(1))
        Rankings.Store(slot) { 5_000L }.get(KEY, full = { f.load() }, items = { f.items(it) })
        val text = slot.text!!
        // Weder die Adressen noch die Kennung des Kontos stehen in der Ablage
        assertFalse(text, listOf("jelly.example", "seerr.example", "user-1").any { it in text })
        assertEquals(listOf(M1), Rankings.parseSaved(text, KEY)!!.movies.map { it.id })
        // Ein anderes Profil (oder ein anderer Zeitraum) bekommt nichts davon
        assertNull(Rankings.parseSaved(text, OTHER))
        assertNull(Rankings.Store(slot).remembered(OTHER))
        assertNull(Rankings.Store(slot).remembered(Rankings.cacheKey("https://jelly.example", "user-1", "https://seerr.example", "day")))
        // Unlesbares, eine andere Fassung, kein Zeitpunkt
        assertNull(Rankings.parseSaved("kaputt", KEY))
        assertNull(Rankings.parseSaved("[]", KEY))
        assertTrue(text, "\"v\":1" in text && "\"loadedAt\":5000" in text)
        assertNull(Rankings.parseSaved(text.replace("\"v\":1", "\"v\":2"), KEY))
        assertNull(Rankings.parseSaved(text.replace("\"loadedAt\":5000", "\"loadedAt\":0"), KEY))
        // Eintraege ohne gueltige Kennung fallen heraus, mehr als zehn werden gekappt
        val many = (1..14).joinToString(",") { """{"Id":"cccccc${"%02d".format(it)}","Name":"T$it"}""" }
        val crowded = Rankings.parseSaved(text.replace(Regex(""""movies":\[.*?]"""), """"movies":[{"Id":"../x","Name":"A"},{"Id":"kurz","Name":"B"},$many]"""), KEY)!!
        assertEquals((1..10).map { "cccccc${"%02d".format(it)}" }, crowded.movies.map { it.id })
        // Eine kaputte Ablage stoert das Laden nicht
        val broken = object : Rankings.Slot {
            override fun read(): String? { throw java.io.IOException("lesen") }
            override fun write(text: String) { throw java.io.IOException("schreiben") }
            override fun remove() { throw java.io.IOException("loeschen") }
        }
        val store = Rankings.Store(broken)
        assertNull(store.remembered(KEY))
        assertEquals(listOf(M1), store.get(KEY, full = { f.load() }, items = { f.items(it) })!!.movies.map { it.id })
        store.keepOnly(listOf(OTHER))
        store.forget()
        assertNull(store.current)
    }

    @Test fun abmeldenLeertSpeicherUndAblage() = runBlocking {
        val slot = Rankings.MemorySlot()
        val store = Rankings.Store(slot)
        val f = Fake(movies = mapOf(1 to M1), trendMovies = listOf(1))
        suspend fun load() = store.get(KEY, full = { f.load() }, items = { f.items(it) })
        load()
        // Ohne Seerr (kein Schluessel) ist nur der Speicher vergessen: die Ablage bleibt fuer den naechsten Start
        assertNull(store.get(null, full = { error("") }, items = { emptyList() }))
        assertNull(store.current)
        assertTrue(slot.text != null)
        load()
        store.reset()
        assertNull(store.current)
        assertTrue(slot.text != null)
        // Ein Profil wurde entfernt: die Ablage bleibt nur, wenn sie einem der genannten Schluessel gehoert
        store.keepOnly(listOf(OTHER, KEY))
        assertTrue(slot.text != null)
        store.keepOnly(listOf(OTHER))
        assertNull(slot.text)
        // Abgemeldet (oder Seerr getrennt): Speicher und Ablage sind leer
        load()
        assertTrue(slot.text != null)
        store.forget()
        assertNull(slot.text)
        assertNull(store.current)
        assertNull(Rankings.Store(slot).remembered(KEY))
        // Waehrend eines Ladens abgemeldet: die spaete Antwort zaehlt nicht und wird nicht mehr gemerkt
        val slow = Fake(movies = mapOf(1 to M1), trendMovies = listOf(1), delayMs = 200)
        val running = async { runCatching { store.get(KEY, full = { slow.load() }, items = { slow.items(it) }) } }
        delay(20)
        store.forget()
        assertTrue(running.await().exceptionOrNull() is Rankings.Store.Stale)
        assertNull(slot.text)
        assertNull(store.current)
    }

    /** Geht der Aufrufer, waehrend die Ablage fuer ein anderes Profil gelesen wird, steht dort nie die Liste des vorigen (bis 1.2.127 blieb sie stehen). */
    @Test fun abgebrochenerWechselBehaeltNichtsVomVorigen() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        var slow = false
        val store = Rankings.Store(object : Rankings.Slot {
            override fun read(): String? { if (slow) { reading.complete(Unit); go.await() }; return null }
            override fun write(text: String) {}
            override fun remove() {}
        })
        val f = Fake(movies = mapOf(1 to M1), trendMovies = listOf(1))
        assertEquals(1, store.get(KEY, full = { f.load() }, items = { f.items(it) })!!.movies.size)
        slow = true
        val job = launch { store.remembered(OTHER) }
        reading.await()
        job.cancel()
        go.countDown()
        job.join()
        assertNull(store.remembered(OTHER))
        assertNull(store.current)
    }

    @Test fun dateiDerAblage() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("jc-top10").toFile()
        try {
            val file = java.io.File(dir, "ablage/top10.json")
            val slot = Rankings.FileSlot(file)
            assertNull(slot.read())
            val f = Fake(movies = mapOf(1 to M1, 2 to M2), trendMovies = listOf(1, 2))
            val store = Rankings.Store(slot) { 9_000L }
            store.get(KEY, full = { f.load() }, items = { f.items(it) })
            assertTrue(file.isFile)
            assertFalse("kein Rest vom Schreiben", java.io.File(file.path + ".tmp").exists())
            // Neustart: eine neue Ablage ueber derselben Datei
            assertEquals(listOf(M1, M2), Rankings.Store(Rankings.FileSlot(file)).remembered(KEY)!!.movies.map { it.id })
            // Derselbe Stand wird nicht noch einmal geschrieben (die fehlende Datei entstuende sonst neu)
            file.delete()
            store.get(KEY, full = { f.load() }, items = { f.items(it) })
            assertFalse(file.exists())
            // Ein neuer Stand ersetzt die Datei, auch ueber eine vorhandene hinweg
            slot.write("eins")
            slot.write("zwei")
            assertEquals("zwei", file.readText())
            assertEquals("zwei", Rankings.FileSlot(file).read())
            // Geleert: Datei fort, danach wird auch derselbe Text wieder geschrieben
            slot.remove()
            assertFalse(file.exists())
            assertNull(slot.read())
            assertNull(Rankings.FileSlot(file).read())
            slot.write("zwei")
            assertEquals("zwei", file.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Server und Seerr heissen im Schluessel nach ihrer ersten Adresse: ein Wechsel auf die zweite (derselbe Dienst) behaelt die Rangfolge. */
    @Test fun schluesselUeberdauertDenAdresswechsel() {
        val home = JellyfinClient("http://jelly.int:8096/", userId = "user-1", deviceId = "d", origin = "https://jelly.example/")
        val away = JellyfinClient("https://jelly.example", userId = "user-1", deviceId = "d")
        assertEquals("https://jelly.example", home.origin)
        assertEquals("http://jelly.int:8096", home.baseUrl)
        assertEquals(Rankings.keyFor(away, "https://seerr.example", "week"), Rankings.keyFor(home, "https://seerr.example", "week"))
        assertEquals("die Anmeldung behaelt sie", "https://jelly.example", home.withSession("t", "user-1").origin)
        assertEquals(KEY, Rankings.keyFor(home, SeerrClient("http://seerr.int:5055", null, origin = "https://seerr.example/").origin, "week"))
        assertEquals("http://seerr.int:5055", SeerrClient("http://seerr.int:5055/", null).origin)
        assertNotEquals(KEY, Rankings.keyFor(home.withSession("t", "user-2"), "https://seerr.example", "week"))
    }

    // ---------- Farbe der Ziffern (NumeralAuraTests) ----------

    private val COLORS = mapOf("purple" to 0x5e3abe, "blue" to 0x264ebe, "violet" to 0x943ec8, "teal" to 0x148c8e, "red" to 0xb02838, "neutral" to 0x848a9c)
    private fun hue(c: Int): Pair<Double, Double> {
        val r = Accent.r(c) / 255.0; val g = Accent.g(c) / 255.0; val b = Accent.b(c) / 255.0
        val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
        var h = 0.0
        if (d > 0) h = when (max) { r -> ((g - b) / d) % 6; g -> (b - r) / d + 2; else -> (r - g) / d + 4 }
        return ((h * 60) + 360) % 360 to (if (max > 0) d / max else 0.0)
    }
    private fun distance(a: Double, b: Double): Double { val d = kotlin.math.abs(a - b) % 360; return minOf(d, 360 - d) }

    @Test fun verlaufBeiderseitsDerGlowFarbe() {
        for ((name, rgb) in COLORS) {
            if (hue(rgb).second < 0.18) continue
            val base = hue(rgb).first
            val (a, b) = Rankings.gradientPair(rgb)
            assertTrue("$name $a", distance(hue(a).first, base) <= 40)
            assertTrue("$name $b", distance(hue(b).first, base) <= 40)
            assertTrue(name, distance(hue(a).first, hue(b).first) >= 45)
        }
        val (violet, blue) = Rankings.gradientPair(COLORS.getValue("purple"))
        assertTrue(Accent.b(violet) == maxOf(Accent.r(violet), Accent.g(violet), Accent.b(violet)) && Accent.r(violet) > Accent.g(violet))
        assertTrue(Accent.b(blue) == maxOf(Accent.r(blue), Accent.g(blue), Accent.b(blue)) && Accent.g(blue) > Accent.r(blue))
        val (light, base) = Rankings.gradientPair(COLORS.getValue("neutral"))
        assertEquals(COLORS.getValue("neutral"), base)
        assertTrue(Accent.luminance(light) > Accent.luminance(base))
    }

    @Test fun randMitGenugKontrastInJedemDesign() {
        for (bg in listOf(0x08080a, 0x131314, 0x000000, 0x0c1426)) for ((name, rgb) in COLORS) {
            val aura = Rankings.aura(rgb)
            for (tone in listOf(aura.tone, aura.toneEnd)) assertTrue("$name auf $bg", Accent.contrastOf(tone, bg) >= 4.5)
        }
        val own = Rankings.aura(0x5e3abe, 0x148c8e)
        assertTrue(Accent.contrastOf(own.tone, 0x131314) >= 4.5)
    }
}
