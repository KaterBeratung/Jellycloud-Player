package dev.jellycloud.player

import android.content.Intent
import android.os.Bundle
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.playback.PlayerHost
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Der gemeinsame Player ohne Plan geoeffnet (so startet ihn die native App): er bittet die Huelle sofort um den ersten Plan ("start") und meldet sein
 * Ende genau einmal. Ohne Huelle schliesst er gleich, statt ewig zu laden.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class PlayerStartTest {
    private class FakeHost(private val answer: Boolean) : PlayerHost {
        val requests = mutableListOf<String>()
        val finished = mutableListOf<Long>()
        override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int): Boolean {
            requests += "$kind@$positionMs/$audioIndex/$subtitleIndex"
            return answer
        }
        override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) {
            finished += positionMs
            assertNull("ohne Wiedergabe kein Fehler", error)
        }
    }

    private fun open(host: PlayerHost?) = run {
        PlayerActivity.setHost(host)
        val extras = Bundle().apply {
            putString("authorization", "MediaBrowser Client=\"Jellycloud\", Token=\"t\"")
            putString("baseUrl", "") // kein Server: der Steuerkanal bleibt zu
            putString("lang", "de")
            putLong("startMs", 42_000L)
        }
        Robolectric.buildActivity(PlayerActivity::class.java, Intent(RuntimeEnvironment.getApplication(), PlayerActivity::class.java).putExtras(extras)).setup()
    }

    @After fun clear() = PlayerActivity.setHost(null)

    @Test fun asksForTheFirstPlanAndReportsTheEndOnce() {
        val host = FakeHost(answer = true)
        val controller = open(host)
        assertEquals(listOf("start@42000/-1/-1"), host.requests)
        assertSame(controller.get(), PlayerActivity.current())
        controller.get().closeFromHost()
        controller.get().closeFromHost() // zweimal: zaehlt nur einmal
        controller.pause().stop().destroy()
        assertEquals(listOf(42_000L), host.finished)
        assertTrue(controller.get().isFinishing)
        assertNull(PlayerActivity.current())
    }

    @Test fun backWhileWaitingClosesOnce() {
        val host = FakeHost(answer = true)
        val controller = open(host)
        controller.get().onBackPressedDispatcher.onBackPressed()
        controller.pause().stop().destroy()
        assertEquals(1, host.finished.size)
        assertTrue(controller.get().isFinishing)
    }

    @Test fun withoutHostItClosesRightAway() {
        val controller = open(null)
        assertTrue(controller.get().isFinishing)
        assertNull(PlayerActivity.current())
    }

    @Test fun hostWithoutPlanClosesRightAway() {
        val host = FakeHost(answer = false)
        val controller = open(host)
        assertEquals(1, host.requests.size)
        assertEquals(listOf(42_000L), host.finished)
        assertTrue(controller.get().isFinishing)
    }
}
