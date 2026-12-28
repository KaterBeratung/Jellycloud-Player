package dev.jellycloud.player.core

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Was wegen eines Ausfalls nicht zu laden war, laedt danach einmal nach, je Folge von Fehlern. */
class FailedLoadsTest {
    private val loads = FailedLoads()
    private fun loaded(url: String) = runBlocking { loads.track("GET", url) { } }
    private fun failed(url: String, method: String = "GET", why: Exception = IOException("fort")) = runBlocking {
        val thrown = try { loads.track<Unit>(method, url) { throw why }; null } catch (e: Exception) { e }
        assertTrue("der Fehler geht an die Seite", thrown === why)
    }

    @Test fun einmalJeFolgeVonFehlern() {
        assertFalse("nichts gescheitert", loads.take())
        failed("/a")
        failed("/b")
        assertTrue(loads.isDue)
        assertTrue(loads.take())
        assertFalse(loads.isDue)

        failed("/a")
        assertFalse("noch einmal gescheitert: sonst loeste jedes Nachladen das naechste aus", loads.isDue || loads.take())
        loaded("/b")
        assertFalse("das andere ging inzwischen", loads.take())
        loaded("/a")
        failed("/a")
        assertTrue("nach einem Erfolg zaehlt der naechste Fehler wieder", loads.take())
    }

    /** Ging es vor der Pruefung schon wieder, gibt es nichts nachzuladen; ebenso, wenn der Server Nein sagte, die Seite zuging oder die App etwas aendern wollte. */
    @Test fun nichtsNachzuladen() {
        failed("/a")
        loaded("/a")
        failed("/b", why = JellyfinError("Nicht gefunden", 404))
        failed("/c", why = CancellationException())
        failed("/d", method = "POST")
        assertFalse(loads.isDue)
        assertFalse(loads.take())
    }

    /** Scheitert der Rest erst danach, war auch er schon dabei: er lud gerade, und die Seite fragt ihn noch einmal. */
    @Test fun wasNochLaeuftZaehltMit() {
        runBlocking {
            loads.track("GET", "/a") {
                failed("/b")
                assertTrue(loads.take())
            }
        }
        failed("/a")
        assertTrue("sie kam an, also zaehlt der Fehler", loads.take())

        try {
            runBlocking { loads.track<Unit>("GET", "/c") { failed("/d"); assertTrue(loads.take()); throw IOException("fort") } }
        } catch (_: IOException) { }
        failed("/c")
        assertFalse("mit /d schon noch einmal gefragt", loads.isDue || loads.take())
    }

    /** Nach einem Ausfall laden die Seiten auch dann, wenn nichts scheiterte. War der Dienst nur langsam, nicht, solange etwas dauernd scheitert. */
    @Test fun nachEinemAusfall() {
        assertTrue(loads.take(wasOut = true))
        assertTrue(loads.take(wasOut = true, late = true))
        failed("/a")
        assertTrue("noch nicht versucht", loads.take(wasOut = true, late = true))
        assertTrue("niemand fragte es noch einmal, etwa weil seine Seite zu ist", loads.take(wasOut = true, late = true))
        failed("/a")
        assertFalse(loads.take(wasOut = true, late = true))
        assertTrue("er war wirklich fort", loads.take(wasOut = true))
        loaded("/a")
        assertTrue(loads.take(wasOut = true, late = true))
    }
}
