package dev.jellycloud.player.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** Die Frage an eine bekannte Adresse: fuenf Sekunden Frist, danach hoechstens eine offene Frage je Profil, bis 30 Sekunden nach ihrem Beginn. */
@OptIn(ExperimentalCoroutinesApi::class)
class LateAnswerTest {
    private val late = mutableListOf<String>()
    private val finished = mutableListOf<String>()
    private fun TestScope.question() = LateAnswer(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))
    private suspend fun LateAnswer.after(ms: Long, answer: String, of: String = "a", first: Boolean = true) =
        ask(of, { a: String, again: Boolean -> late += if (again) "$a, wieder" else a }.takeIf { first }) { delay(ms); finished += answer; answer }

    @Test fun inDerFrist() = runTest {
        assertEquals("da", question().after(4_900, "da"))
        advanceUntilIdle()
        assertEquals("nicht noch einmal", emptyList<String>(), late)
    }

    @Test fun spaetZaehltDieErsteAdresse() = runTest {
        assertNull(question().after(12_000, "erste"))
        assertEquals("nach der Frist geht es weiter", ServerAddresses.CHECK_MS, currentTime)
        advanceUntilIdle()
        assertEquals(12_000L to listOf("erste"), currentTime to late)
    }

    /** An die zweite Adresse bleibt nichts offen, und nach 30 Sekunden kommt auch von der ersten nichts mehr an. */
    @Test fun nichtsBleibtLaengerOffen() = runTest {
        val question = question()
        assertNull(question.after(12_000, "zweite", first = false))
        assertNull(question.after(30_100, "erste"))
        advanceUntilIdle()
        assertEquals(emptyList<String>() to emptyList<String>(), late to finished)
    }

    @Test fun einFehlerSoSpaetSagtNichtsMehr() = runTest {
        val question = question()
        assertNull(question.ask("a", { a: String, _ -> late += a }) { delay(12_000); throw IOException("fort") })
        advanceUntilIdle()
        assertEquals(emptyList<String>(), late)
        val now = runCatching { question.ask("a", { a: String, _ -> late += a }) { delay(100); throw IOException("fort") } }
        assertEquals("in der Frist schon", "fort", now.exceptionOrNull()?.message)
    }

    /** Ein neuer Anlass fragt selbst, waehrend die erste Frage noch offen ist; schweigt auch er, bleibt es bei der einen. Fuer ein anderes Profil gilt sie nicht. */
    @Test fun hoechstensEineOffen() = runTest {
        val question = question()
        launch { question.after(20_000, "eins") }
        launch { delay(6_000); question.after(9_000, "zwei") }
        advanceUntilIdle()
        assertEquals(listOf("eins") to listOf("eins"), late to finished)

        launch { question.after(20_000, "drei") }
        launch { delay(6_000); question.after(9_000, "vier", of = "b") }
        advanceUntilIdle()
        assertEquals(listOf("eins", "vier") to listOf("eins", "vier"), late to finished)
    }

    /** Wer zweimal nacheinander zu spaet antwortet, ist dauernd langsam; eine Antwort der ersten Adresse in der Frist beendet das, ein anderes Profil beginnt neu. */
    @Test fun wiederZuSpaet() = runTest {
        val question = question()
        suspend fun ask(ms: Long, answer: String, of: String = "a", first: Boolean = true) { question.after(ms, answer, of, first); advanceUntilIdle() }
        ask(6_000, "eins")
        ask(100, "zweite Adresse", first = false)
        ask(6_000, "zwei")
        ask(100, "in der Frist")
        ask(6_000, "drei")
        ask(6_000, "vier", of = "b")
        assertEquals(listOf("eins", "zwei, wieder", "drei", "vier"), late)
    }
}
