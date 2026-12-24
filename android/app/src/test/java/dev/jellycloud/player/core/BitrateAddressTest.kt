package dev.jellycloud.player.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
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

    /** Die Obergrenze, wie Player und Detailseite sie bilden: die Wahl (0 = Automatisch), dann die Grenze des Servers. */
    private fun ceiling(quality: Double, serverLimit: Long? = null, sourceMbps: Long? = 80) =
        Bitrate.bitrateCeiling(quality, serverLimit, sourceMbps?.let { it * MBIT })

    @Test fun fall1ExternGrenze15() {
        // Automatisch: genau die Grenze (Original 80)
        for ((q, expected) in listOf(0.0 to 15L, 40.0 to 15L, 20.0 to 15L, 15.0 to 15L, 8.0 to 8L, 2.0 to 2L)) {
            assertEquals("Wahl $q", expected * MBIT, ceiling(q, 15 * MBIT))
        }
    }

    @Test fun fall2NieUeberDerGrenze() {
        for (q in listOf(0, 1, 2, 4, 5, 8, 10, 20, 40, 120, 400, 2000)) for (limit in listOf(1_500_000L, 11_500_000L, 15_000_000L, 100_000_000L))
            for (src in listOf(null, 4L, 80L, 600L)) assertTrue("$q/$limit/$src", ceiling(q.toDouble(), limit, src) <= limit)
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
    }

    /** Apple-App 122.1: "Automatisch" ist ausserhalb genau die Grenze des Servers, ohne Grenze keine; eine Wahl darueber gilt als Automatisch. */
    @Test fun fall7AutomatischAusserhalb() {
        assertEquals(11 * MBIT, Bitrate.planBitrate(0.0, network = Bitrate.Network(home = false, limitBps = 11 * MBIT)).ceiling)
        assertEquals(Bitrate.unlimitedBitrate(80 * MBIT), Bitrate.planBitrate(0.0, network = Bitrate.Network(home = false), sourceBitrate = 80 * MBIT).ceiling)
        assertEquals(0, Bitrate.effectiveQuality(40, 15 * MBIT))
        assertEquals(0, Bitrate.effectiveQuality(12, 11_500_000))
        assertEquals(15, Bitrate.effectiveQuality(15, 15 * MBIT))
        assertEquals(8, Bitrate.effectiveQuality(8, 15 * MBIT))
        assertEquals(40, Bitrate.effectiveQuality(40, null))
        assertEquals(0, Bitrate.effectiveQuality(-3, 15 * MBIT))
        assertEquals(listOf(false, true, false, false),
            listOf(Bitrate.exceedsLimit(0, 15 * MBIT), Bitrate.exceedsLimit(16, 15 * MBIT), Bitrate.exceedsLimit(16, 0), Bitrate.exceedsLimit(16, null)))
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
        assertEquals(Bitrate.Plan(15 * MBIT, 0.0, 15 * MBIT), Bitrate.planBitrate(0.0, network = remote))
        assertEquals(Bitrate.Plan(8 * MBIT, 8.0, 15 * MBIT), Bitrate.planBitrate(8.0, network = remote))
        assertNull(Bitrate.planBitrate(0.0, network = home).serverLimit)
        assertEquals(400 * MBIT, Bitrate.planBitrate(8.0, allowTranscode = false, network = Bitrate.Network(home = false)).ceiling)
        assertEquals(15 * MBIT, Bitrate.planBitrate(8.0, allowTranscode = false, network = remote).ceiling)
        assertEquals(400 * MBIT, Bitrate.planBitrate(0.0, network = null).ceiling)
    }

    /** "Automatisch" nennt die Grenze des Servers, darunter nur Stufen bis zu ihr; eine Einstellung ausserhalb der Liste kommt dazu. */
    @Test fun qualitaetsmenueUndEinstellung() {
        fun names(q: Int = 0, limit: Long? = null) = Bitrate.qualityChoices(q, limit).map { "${it.name}:${it.mbps}" }
        assertEquals(listOf("auto:0", "4k:40", "1080high:20", "1080:8", "720:4", "480:2"), names())
        assertNull(Bitrate.qualityChoices()[0].detailMbps)
        assertEquals(listOf("auto:0", "1080:8", "720:4", "480:2"), names(limit = 15 * MBIT))
        assertEquals(15.0, Bitrate.qualityChoices(serverLimit = 15 * MBIT)[0].detailMbps!!, 0.0)
        assertEquals(listOf("auto:0", "1080high:20", "1080:8", "720:4", "480:2"), names(limit = 20 * MBIT))
        assertEquals(11.5, Bitrate.qualityChoices(serverLimit = 11_500_000)[0].detailMbps!!, 0.0)
        assertEquals(listOf("auto:0", "720:4", "480:2"), names(limit = 7_500_000))
        assertEquals(listOf("auto:0", "setting:10", "4k:40", "1080high:20", "1080:8", "720:4", "480:2"), names(q = 10))
        assertEquals(listOf("auto:0", "setting:10", "1080:8", "720:4", "480:2"), names(q = 10, limit = 15 * MBIT))
        assertEquals(listOf("auto:0", "1080:8", "720:4", "480:2"), names(q = 40, limit = 15 * MBIT))
    }

    /** Die Einstellung hat dieselben Stufen und Namen wie der Player; ein gespeicherter anderer Wert steht dabei, solange er gewaehlt ist. */
    @Test fun stufenDerEinstellung() {
        fun names(saved: Int) = Bitrate.settingChoices(saved).map { "${it.name}:${it.mbps}" }
        val steps = Bitrate.qualityChoices().map { "${it.name}:${it.mbps}" }
        assertEquals(listOf("auto:0", "4k:40", "1080high:20", "1080:8", "720:4", "480:2"), names(0))
        assertEquals("eine Liste fuer Player und Einstellung", steps, names(0))
        Bitrate.STEPS.forEach { assertEquals("${it.mbps} ist eine Stufe, keine eigene Zeile", steps, names(it.mbps)) }
        assertEquals("gespeicherte 10 aus frueheren Versionen", listOf("auto:0", "4k:40", "1080high:20", "setting:10", "1080:8", "720:4", "480:2"), names(10))
        assertEquals(listOf("auto:0", "4k:40", "1080high:20", "1080:8", "setting:5", "720:4", "480:2"), names(5))
        assertEquals(listOf("auto:0", "setting:80", "4k:40", "1080high:20", "1080:8", "720:4", "480:2"), names(80))
        assertEquals("eine gespeicherte 10 gilt weiter", 10 * MBIT, Bitrate.planBitrate(10.0, network = Bitrate.Network(home = true)).ceiling)
        assertEquals(10, Bitrate.effectiveQuality(10, 15 * MBIT))
        assertEquals(
            listOf(0 to "Automatisch", 40 to "4K · 40 Mbit/s", 20 to "1080p hoch · 20 Mbit/s", 10 to "10 Mbit/s", 8 to "1080p · 8 Mbit/s", 4 to "720p · 4 Mbit/s", 2 to "480p · 2 Mbit/s"),
            PlaybackRules.qualitySettings(10),
        )
    }

    @Test fun tokenAusDerAdresse() {
        assertEquals("http://s/v/master.m3u8?A=1&B=x,y", Bitrate.withoutAccessToken("http://s/v/master.m3u8?A=1&ApiKey=t&B=x,y"))
        assertEquals("http://s/x.srt", Bitrate.withoutAccessToken("http://s/x.srt?api_key=t"))
        assertEquals("http://s/x?c=%2F#frag", Bitrate.withoutAccessToken("http://s/x?APIKEY=t&c=%2F#frag"))
        assertEquals("http://s/x?ApiKeyX=1", Bitrate.withoutAccessToken("http://s/x?ApiKeyX=1"))
        assertEquals("http://s/x", Bitrate.withoutAccessToken("http://s/x"))
        assertNull(Bitrate.withoutAccessToken(null))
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
