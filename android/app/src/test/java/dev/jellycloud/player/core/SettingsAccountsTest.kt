package dev.jellycloud.player.core

import dev.jellycloud.player.TestSealer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch

/** Einstellungen (nachsichtig gelesen) und gemerkte Profile (hoechstens vier, verschluesselt). */
class SettingsAccountsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun einstellungenNachsichtig() {
        assertEquals(AppPrefs(), AppPrefs.read(null))
        assertEquals(AppPrefs(), AppPrefs.read("kaputt"))
        // Ein unlesbarer Wert faellt auf seinen Standard, die uebrigen bleiben
        val p = AppPrefs.read("""{"maxBitrateMbps":"viel","theme":"graphite","skipIntro":"auto","unbekannt":1}""")
        assertEquals(0, p.maxBitrateMbps)
        assertEquals("graphite", p.theme)
        assertEquals("auto", p.skipIntro)
        assertTrue(p.skipsAutomatically)
        val round = AppPrefs.read(AppPrefs.write(p.copy(homeRowsByProfile = mapOf("a|1" to HomeRowSetup(listOf("resume"), listOf("trending"))))))
        assertEquals(listOf("trending"), round.homeRows("a|1").hidden)
        assertEquals(HomeRowSetup(), round.homeRows("anderes"))
    }

    /** Seit 1.2.45 AMOLED als Standard (Apple Build 112); bisherige Installationen behalten Midnight, auch wenn es nie gewaehlt (also nie geschrieben) war. */
    @Test fun designStandardAmoledBisherigeBleiben() {
        assertEquals("amoled", AppPrefs().theme)
        assertEquals("amoled", AppPrefs.read(null).theme)
        // Einstellungen von vor 1.2.45 nennen den damaligen Standard nicht
        assertEquals("midnight", AppPrefs.read("""{"autoPlayNext":false}""").theme)
        assertEquals("midnight", AppPrefs.read("{}").theme)
        assertEquals("graphite", AppPrefs.read("""{"theme":"graphite"}""").theme)
        // Neue Installation: der Standard wird geschrieben und bleibt beim naechsten Lesen AMOLED (Gegenprobe zur Regel oben)
        val fresh = AppPrefs.write(AppPrefs().copy(autoPlayNext = false))
        assertTrue(fresh.contains("\"theme\":\"amoled\""))
        assertEquals("amoled", AppPrefs.read(fresh).theme)
        assertEquals("midnight", AppPrefs.read(AppPrefs.write(AppPrefs(theme = "midnight"))).theme)
        assertEquals(dev.jellycloud.player.design.ThemeName.AMOLED, dev.jellycloud.player.design.ThemeName.stored("sepia"))
    }

    @Test fun untertitelHinweise() {
        assertNull(AppPrefs.subtitleLanguageUnusedReason("always"))
        assertEquals("Ohne Untertitel gilt auch keine Untertitelsprache.", AppPrefs.subtitleLanguageUnusedReason("off"))
        assertTrue(AppPrefs.subtitleLanguageUnusedReason("server")!!.contains("Jellyfin"))
    }

    private fun account(n: Int, url: String = "http://srv$n.test") =
        StoredAccount(url, "Server $n", "user$n", "Benutzer $n", "token-$n", deviceId = AccountStore.newDeviceId())

    @Test fun profile() = runBlocking {
        val file = temp.newFile("accounts.bin")
        file.delete()
        val store = AccountStore(file, TestSealer())
        assertTrue(store.load().accounts.isEmpty())
        for (i in 1..4) store.add(account(i))
        assertEquals("http://srv4.test|user4", store.active?.id)
        try { store.add(account(5)); fail("fuenftes Profil") } catch (_: AccountStore.TooManyProfiles) {}
        store.rename("http://srv2.test|user2", "  Wohnzimmer\u0007 ")
        // Dasselbe Profil neu angemeldet: ersetzt, eigener Name bleibt, kein fuenftes
        store.add(account(2).copy(token = "neu"))
        assertEquals(4, store.accounts.value.accounts.size)
        assertEquals("Wohnzimmer", store.active?.displayName)
        assertEquals("neu", store.active?.token)
        // Die Datei enthaelt das Token nicht im Klartext und laesst sich wieder lesen
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("token-1"))
        val again = AccountStore(file, TestSealer())
        assertEquals(4, again.load().accounts.size)
        again.remove("http://srv2.test|user2")
        assertNull("das aktive entfernt: keines aktiv", again.active)
        again.activate("http://srv1.test|user1")
        assertEquals("Benutzer 1", again.active?.displayName)
        // Mit anderem Schluessel unlesbar: leer, kein Absturz
        val foreign = AccountStore(file, object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(data: ByteArray): ByteArray? = null
        })
        assertTrue(foreign.load().accounts.isEmpty())
        assertTrue(account(1).toString().contains("user1") && !account(1).toString().contains("token"))
    }

    /** Neue Adresse, neue Kennung, dasselbe Profil: was es hat, bleibt, und wer noch die alte Kennung haelt, trifft es weiter. */
    @Test fun umgezogenesProfilBleibtDasselbe() = runBlocking {
        val file = File(temp.root, "accounts.bin")
        val store = AccountStore(file, TestSealer())
        store.load()
        store.add(account(1))
        store.add(account(2))
        val old = account(1).id
        store.activate(old)
        store.rename(old, "Wohnzimmer")
        val seen = store.find(old)!!
        // Waehrend jemand den Umzug vorbereitete, kam Seerr dazu: es bleibt
        store.setSeerr(old, SeerrAccount("http://seerr.test", "c", "demo"))
        store.move(old, seen.copy(url = "https://srv1.test", alternateUrl = "http://alt.test", serverName = "Neu", serverId = "s1"))
        val now = "https://srv1.test|user1"
        assertEquals(now, store.active?.id)
        assertEquals("Wohnzimmer", store.active?.alias)
        assertEquals("http://seerr.test", store.active?.seerr?.url)
        assertEquals(listOf("token-1", "http://alt.test", "Neu", "s1"), store.active!!.run { listOf(token, alternateUrl, serverName, serverId) })
        assertEquals(now, store.currentId(old))
        store.setSeerr(old, null)
        assertNull(store.active?.seerr)
        store.setAlternate(old, null, null)
        assertNull(store.active?.alternateUrl)
        // Noch einmal umgezogen: auch die erste Kennung fuehrt hin
        store.move(old, store.active!!.copy(url = "https://neu.test"))
        assertEquals("https://neu.test|user1", store.currentId(old))
        store.activate(account(2).id)
        store.activate(old)
        assertEquals("https://neu.test|user1", store.active?.id)
        assertEquals(store.accounts.value, AccountStore(file, TestSealer()).load())
        store.remove(old)
        assertNull(store.find(old))
        assertEquals(listOf(account(2).id), store.accounts.value.accounts.map { it.id })
        // Unter der alten Adresse neu angemeldet: diese Kennung meint jetzt wieder dieses Profil
        store.add(account(1))
        assertEquals(old, store.currentId(old))
    }

    /** Geht der Aufrufer, waehrend ein Profil gespeichert wird, gilt es trotzdem ganz: bis 1.2.127 stand es dann nur in der Datei, die App kannte es nicht. */
    @Test fun abgebrochenesSpeichernGiltGanz() = runBlocking {
        val file = File(temp.root, "accounts.bin")
        val sealer = TestSealer()
        val writing = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        val store = AccountStore(file, object : Sealer by sealer {
            override fun seal(plain: ByteArray): ByteArray { writing.complete(Unit); go.await(); return sealer.seal(plain) }
        })
        store.load()
        val job = launch { store.add(account(1)) }
        writing.await()
        job.cancel()
        go.countDown()
        job.join()
        assertEquals("http://srv1.test|user1", store.active?.id)
        assertEquals(store.accounts.value, AccountStore(file, sealer).load())
    }
}
