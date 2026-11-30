package dev.jellycloud.player.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Faelle aus test/server-address.test.js und test/bitrate.test.js der Windows-App (dort aus ServerAddressTests und BitrateRulesTests der Apple-App). */
class BitrateAddressTest {
    private val MBIT = Bitrate.MBIT

    // ---------- Serveradresse ----------

    @Test fun adresseNormalisiert() {
        assertEquals("http://jelly.example.com", JellyfinClient.normalizeServerUrl("  Jelly.Example.COM/web/index.html "))
        assertEquals("https://jelly.example.com/jellyfin", JellyfinClient.normalizeServerUrl("HTTPS://Jelly.Example.com/jellyfin/web/"))
        assertEquals("http://10.0.0.5:8096", JellyfinClient.normalizeServerUrl("http://10.0.0.5:8096///"))
        assertEquals("http://host.test", JellyfinClient.normalizeServerUrl("http://host.test:80/"))
        assertEquals("https://host.test", JellyfinClient.normalizeServerUrl("https://host.test:443"))
        assertEquals("https://host.test:8920", JellyfinClient.normalizeServerUrl("https://host.test:8920"))
        assertEquals("https://host.test", JellyfinClient.normalizeServerUrl("https://name:geheim@host.test/web?x=1#y"))
    }

    @Test fun adresseFehler() {
        fun text(block: () -> Unit) = try { block(); "" } catch (e: JellyfinError) { e.message }
        assertEquals("Server-Adresse fehlt", text { JellyfinClient.normalizeServerUrl("") })
        assertEquals("Server-Adresse fehlt", text { JellyfinClient.normalizeServerUrl("   ") })
        assertEquals("Ungültige Server-Adresse", text { JellyfinClient.normalizeServerUrl("http://") })
        assertEquals("Server-Adresse fehlt", text { JellyfinClient.candidateUrls("") })
    }

    @Test fun adresseKandidaten() {
        assertEquals(listOf("https://jelly.test", "http://jelly.test", "http://jelly.test:8096"), JellyfinClient.candidateUrls("jelly.test"))
        assertEquals(listOf("https://jelly.test/jf", "http://jelly.test/jf", "http://jelly.test:8096"), JellyfinClient.candidateUrls("jelly.test/jf"))
        assertEquals(listOf("http://jelly.test"), JellyfinClient.candidateUrls("http://jelly.test"))
        assertEquals(listOf("https://jelly.test:9000", "http://jelly.test:9000"), JellyfinClient.candidateUrls("jelly.test:9000"))
    }

    // ---------- Bitrate ----------

    private fun ceiling(quality: Double, measured: Double? = null, serverLimit: Long? = null, sourceMbps: Long? = 80) =
        Bitrate.bitrateCeiling(Bitrate.effectiveQuality(quality, measured).mbps, serverLimit, sourceMbps?.let { it * MBIT })

    @Test fun fall1ExternGrenze15() {
        for ((q, measured, expected) in listOf(Triple(0.0, 100.0, 15L), Triple(0.0, null, 15L), Triple(40.0, null, 15L), Triple(20.0, null, 15L),
            Triple(15.0, null, 15L), Triple(8.0, null, 8L), Triple(2.0, null, 2L), Triple(0.0, 10.0, 7L))) {
            assertEquals("Wahl $q, gemessen $measured", expected * MBIT, ceiling(q, measured, 15 * MBIT))
        }
    }

    @Test fun fall2NieUeberDerGrenze() {
        for (q in listOf(0, 1, 2, 4, 5, 8, 10, 20, 40, 120, 400, 2000)) for (limit in listOf(1_500_000L, 11_500_000L, 15_000_000L, 100_000_000L))
            for (m in listOf(null, 3.0, 50.0, 900.0)) for (src in listOf(null, 4L, 80L, 600L))
                assertTrue(ceiling(q.toDouble(), m, limit, src) <= limit)
    }

    @Test fun fall3bis4() {
        assertEquals(11_500_000L, ceiling(20.0, serverLimit = 11_500_000))
        assertEquals(11_500_000L, ceiling(0.0, serverLimit = 11_500_000))
        assertEquals(40 * MBIT, ceiling(40.0, serverLimit = 0))
        assertEquals(40 * MBIT, ceiling(40.0, serverLimit = null))
    }

    @Test fun fall5bis7Heimnetz() {
        for (src in listOf(null, 1L, 15L, 63L, 80L, 144L, 399L, 400L, 401L, 500L, 900L)) {
            val v = ceiling(0.0, sourceMbps = src)
            assertTrue(v >= (src ?: 0) * MBIT && v >= 400 * MBIT && v <= 2147483647L / 2)
        }
        for (q in listOf(2, 4, 8, 20, 40)) assertEquals(q * MBIT, ceiling(q.toDouble()))
        assertEquals(15, Bitrate.effectiveQuality(0.0, 20.0).autoMbps)
        assertEquals(1, Bitrate.effectiveQuality(0.0, 0.4).autoMbps)
        assertNull(Bitrate.effectiveQuality(0.0, null).autoMbps)
        assertEquals(120, Bitrate.effectiveQuality(0.0, 900.0).autoMbps)
        assertEquals(8.0, Bitrate.effectiveQuality(8.0, 100.0).mbps, 0.0)
    }

    @Test fun fall8bis11HeimnetzOderExtern() {
        for (local in listOf(true, false)) for (via in listOf(true, false, null)) for (answers in listOf(true, false))
            assertFalse(Bitrate.isHome(false, local, via, answers))
        assertTrue(Bitrate.isHome(true, true, true))
        assertFalse(Bitrate.isHome(true, true, false))
        assertTrue(Bitrate.isHome(null, true, null))
        assertFalse(Bitrate.isHome(null, true, false))
        assertTrue(Bitrate.isHome(true, true, null))
        assertTrue(Bitrate.isHome(true, false, false, true))
        assertFalse(Bitrate.isHome(true, false, true, false))
        assertTrue(Bitrate.isHome(true, false, true, true))
        assertFalse(Bitrate.isHome(null, false, null, false))
    }

    @Test fun fall12bis13GrenzeLesen() {
        assertEquals(15_000_000L, Bitrate.resolveLimit(Bitrate.LimitRead.Value(15_000_000), null))
        assertEquals(15_000_000L, Bitrate.resolveLimit(Bitrate.LimitRead.Unreadable, 15_000_000))
        assertNull(Bitrate.resolveLimit(Bitrate.LimitRead.Unreadable, null))
        assertNull(Bitrate.resolveLimit(Bitrate.LimitRead.Value(null), 15_000_000))
        fun read(me: Double?, meRead: Boolean, cfg: Double?, cfgRead: Boolean) = Bitrate.readServerLimit(me, meRead, cfg, cfgRead)
        assertEquals(Bitrate.LimitRead.Value(8 * MBIT), read(8e6, true, 15e6, true))
        assertEquals(Bitrate.LimitRead.Value(20 * MBIT), read(20e6, true, 15e6, true))
        assertEquals(Bitrate.LimitRead.Value(15 * MBIT), read(0.0, true, 15e6, true))
        assertEquals(Bitrate.LimitRead.Value(null), read(0.0, true, 0.0, true))
        assertEquals(Bitrate.LimitRead.Value(6 * MBIT), read(6e6, true, null, false))
        assertEquals(Bitrate.LimitRead.Unreadable, read(0.0, true, null, false))
        assertEquals(Bitrate.LimitRead.Unreadable, read(null, false, 15e6, true))
        for (bad in listOf(-5.0, Double.NaN, null)) assertEquals(Bitrate.LimitRead.Value(null), read(bad, true, bad, true))
    }

    @Test fun fall20KanaeleUndTonspur() {
        for ((out, expected) in listOf(2 to 6, 0 to 6, 6 to 6, 7 to 6, 8 to 8, 12 to 8)) assertEquals(expected, Bitrate.outputChannelLimit(out))
        assertEquals(2, Bitrate.trackChannels(outputChannels = 2))
        assertEquals(6, Bitrate.trackChannels(outputChannels = 6))
        assertEquals(8, Bitrate.trackChannels(outputChannels = 8))
        assertEquals(6, Bitrate.trackChannels(keepSurround = true, outputChannels = 2))
        assertEquals(2, Bitrate.trackChannels())
    }

    @Test fun adresseDemNamenNachPrivat() {
        for (u in listOf("http://10.0.0.5:8096", "http://127.0.0.1", "http://192.168.1.2", "http://172.16.0.1", "http://172.31.255.1", "http://169.254.1.1",
            "http://nas:8096", "http://jellyfin.local", "https://media.lan", "http://x.home.arpa", "http://srv.internal", "http://localhost:8096",
            "http://[fd00::1]:8096", "http://[fe80::1]", "http://[::1]")) assertTrue(u, Bitrate.addressLooksLocal(u))
        for (u in listOf("https://jellyfin.example.com", "http://172.32.0.1", "http://172.15.0.1", "http://8.8.8.8", "http://100.64.0.1",
            "http://fdserver.example.com", "http://[2001:db8::1]", "kein url", "")) assertFalse(u, Bitrate.addressLooksLocal(u))
    }

    @Test fun privateAdresse() {
        for (a in listOf("192.168.1.5", "10.1.2.3", "172.20.0.1", "169.254.3.4", "127.0.0.1", "::1", "fd12::5", "fe80::1%eth0", "::ffff:192.168.0.10", "[fd00::1]"))
            assertTrue(a, Bitrate.ipIsPrivate(a))
        for (a in listOf("8.8.8.8", "100.64.0.1", "172.32.0.1", "2001:db8::1", "::ffff:8.8.8.8", "jf.example.int", "", null)) assertFalse("$a", Bitrate.ipIsPrivate(a))
    }

    @Test fun dns() = runBlocking {
        val asked = mutableListOf<String>()
        fun dns(map: Map<String, List<String>>): suspend (String) -> List<String> = { host -> asked += host; map[host] ?: throw java.net.UnknownHostException(host) }
        assertTrue(Bitrate.hostResolvesLocal("https://jellyfin.home.int", dns(mapOf("jellyfin.home.int" to listOf("192.168.1.5")))))
        assertTrue(Bitrate.hostResolvesLocal("https://jf.example.com", dns(mapOf("jf.example.com" to listOf("2001:db8::1", "10.0.0.7")))))
        assertFalse(Bitrate.hostResolvesLocal("https://jf.example.com", dns(mapOf("jf.example.com" to listOf("93.184.216.34")))))
        assertFalse(Bitrate.hostResolvesLocal("https://unbekannt.int", dns(emptyMap())))
        assertFalse(Bitrate.hostResolvesLocal("https://jf.example.com", null))
        asked.clear()
        assertFalse(Bitrate.hostResolvesLocal("http://192.168.1.5:8096", dns(emptyMap())))
        assertFalse(Bitrate.hostResolvesLocal("http://nas:8096", dns(emptyMap())))
        assertEquals(emptyList<String>(), asked)
        val t0 = System.currentTimeMillis()
        assertFalse(Bitrate.hostResolvesLocal("https://langsam.int", { awaitCancellation() }, timeoutMs = 50))
        assertTrue(System.currentTimeMillis() - t0 < 1000)
    }

    @Test fun planung() {
        val home = Bitrate.Network(home = true)
        val remote = Bitrate.Network(home = false, limitBps = 15 * MBIT)
        assertEquals(Bitrate.unlimitedBitrate(80 * MBIT), Bitrate.planBitrate(0.0, network = home, sourceBitrate = 80 * MBIT).ceiling)
        assertEquals(400 * MBIT, Bitrate.planBitrate(0.0, network = Bitrate.Network(home = true, limitBps = 8 * MBIT)).ceiling)
        assertEquals(Bitrate.Plan(15 * MBIT, 75.0, 15, 15 * MBIT), Bitrate.planBitrate(0.0, network = remote, measured = 100.0))
        assertEquals(Bitrate.Plan(15 * MBIT, 0.0, 15, 15 * MBIT), Bitrate.planBitrate(0.0, network = remote))
        assertEquals(400 * MBIT, Bitrate.planBitrate(0.0, network = home, measured = 3.0).ceiling)
        assertEquals(400 * MBIT, Bitrate.planBitrate(8.0, allowTranscode = false, network = Bitrate.Network(home = false)).ceiling)
        assertEquals(15 * MBIT, Bitrate.planBitrate(8.0, allowTranscode = false, network = remote).ceiling)
        assertEquals(400 * MBIT, Bitrate.planBitrate(0.0, network = null).ceiling)
        assertTrue(Bitrate.needsMeasurement(0.0, network = remote))
        assertFalse(Bitrate.needsMeasurement(8.0, network = remote))
        assertFalse(Bitrate.needsMeasurement(0.0, network = home))
        assertFalse(Bitrate.needsMeasurement(0.0, network = null))
        assertFalse(Bitrate.needsMeasurement(0.0, allowTranscode = false, network = remote))
    }

    @Test fun qualitaetsmenueUndEinstellung() {
        fun names(q: Int = 0, auto: Int? = null, limit: Long? = null) = Bitrate.qualityChoices(q, auto, limit).map { "${it.name}:${it.mbps}" }
        assertEquals(listOf("auto:0", "4k:40", "1080high:20", "1080:8", "720:4", "480:2"), names())
        assertEquals(listOf("auto:0", "server:15", "1080:8", "720:4", "480:2"), names(limit = 15 * MBIT))
        assertEquals(listOf("auto:0", "1080high:20", "1080:8", "720:4", "480:2"), names(limit = 20 * MBIT))
        val frac = Bitrate.qualityChoices(serverLimit = 11_500_000)
        assertEquals(12 to 11.5, frac[1].mbps to frac[1].detailMbps)
        assertEquals(listOf("auto:0", "setting:10", "4k:40", "1080high:20", "1080:8", "720:4", "480:2"), names(q = 10))
        assertEquals(37.0, Bitrate.qualityChoices(autoMbps = 37)[0].detailMbps!!, 0.0)
        assertEquals(listOf(0, 40, 20, 10, 5, 2), Bitrate.settingChoices(0))
        assertEquals(listOf(0, 40, 20, 10, 5, 2), Bitrate.settingChoices(20))
        assertEquals(listOf(0, 80, 40, 20, 10, 5, 2), Bitrate.settingChoices(80))
        assertEquals(listOf(0, 40, 20, 10, 8, 5, 2), Bitrate.settingChoices(8))
    }

    @Test fun tokenAusDerAdresse() {
        assertEquals("http://s/v/master.m3u8?A=1&B=x,y", Bitrate.withoutAccessToken("http://s/v/master.m3u8?A=1&ApiKey=t&B=x,y"))
        assertEquals("http://s/x.srt", Bitrate.withoutAccessToken("http://s/x.srt?api_key=t"))
        assertEquals("http://s/x?c=%2F#frag", Bitrate.withoutAccessToken("http://s/x?APIKEY=t&c=%2F#frag"))
        assertEquals("http://s/x?ApiKeyX=1", Bitrate.withoutAccessToken("http://s/x?ApiKeyX=1"))
        assertEquals("http://s/x", Bitrate.withoutAccessToken("http://s/x"))
        assertNull(Bitrate.withoutAccessToken(null))
    }

    @Test fun bandbreite() = runBlocking {
        var t = 0L
        val calls = mutableListOf<Int>()
        // Der zweite, genauere Test braucht etwas laenger: bis dahin gilt der erste Wert
        val meter = BandwidthMeter({ bytes, _ -> calls += bytes; if (bytes == 1_000_000) 30.0 else { delay(50); 60.0 } }, now = { t })
        val both = listOf(async { meter.measure() }, async { meter.measure() }).awaitAll()
        assertEquals(listOf(30.0, 30.0), both)
        delay(100)
        assertEquals(listOf(1_000_000, 3_000_000), calls)
        assertEquals(50.0, meter.measure()!!, 1e-9)
        t += Bitrate.BANDWIDTH_TTL_MS + 1
        meter.measure()
        delay(100)
        assertEquals(4, calls.size)
        assertNull(BandwidthMeter({ _, _ -> null }).measure())
        // quick: hoechstens die kurze Frist warten, die Messung laeuft weiter
        val release = CompletableDeferred<Double>()
        val slow = BandwidthMeter({ _, _ -> release.await() }, quickMs = 40)
        assertNull(slow.measure(quick = true))
        release.complete(4.0)
        delay(50)
        assertEquals(4.0, slow.current!!, 0.0)
        slow.reset()
        assertNull(slow.current)
    }

    @Test fun merkerJeNetz() = runBlocking {
        var t = 0L
        var n = 0
        val memo = NetworkMemo<Int>(now = { t })
        val run: suspend () -> Int = { ++n }
        assertEquals(listOf(1, 1), listOf(async { memo.get("a", run) }, async { memo.get("a", run) }).awaitAll())
        assertEquals(1, memo.get("a", run))
        assertEquals(2, memo.get("b", run))
        t += Bitrate.HOME_TTL_MS + 1
        assertEquals(3, memo.get("b", run))
        memo.reset()
        assertEquals(4, memo.get("b", run))
        try { NetworkMemo<Int>().get("x") { throw IllegalStateException("kaputt") }; fail() } catch (_: IllegalStateException) {}
    }
}
