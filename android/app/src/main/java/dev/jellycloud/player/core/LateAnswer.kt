package dev.jellycloud.player.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Die Frage an eine bekannte Adresse, fuer Jellyfin und Seerr gleich: nach `ServerAddresses.CHECK_MS` gilt sie als stumm. An die erste Adresse bleibt die Frage
 * danach offen, bis `ServerAddresses.LATE_MS` nach ihrem Beginn: wacht der Server nur langsam auf, fuehrt seine Antwort zurueck, statt dass die App auf der
 * zweiten Adresse bleibt. Hoechstens eine ist offen; ein neuer Anlass fragt trotzdem sofort selbst.
 */
class LateAnswer(private val scope: CoroutineScope) {
    private var open: Job? = null
    private var profile: String? = null
    /** Das Profil, dessen erste Adresse zuletzt zu spaet antwortete. */
    private var slow: String? = null

    /**
     * null: keine Antwort in der Frist. `late`: nimmt die Antwort, die danach noch kommt (nur fuer die erste Adresse des Profils `of`), und ob schon die vorige zu
     * spaet kam (`again`); ein Fehler, der so spaet kommt, sagt nichts mehr.
     */
    suspend fun <T : Any> ask(of: String, late: ((answer: T, again: Boolean) -> Unit)?, question: suspend () -> T?): T? {
        val asked = scope.async { withTimeoutOrNull(ServerAddresses.LATE_MS) { question() } }
        var waits = false
        try {
            val answer = withTimeoutOrNull(ServerAddresses.CHECK_MS) { asked.await() }
            if (late != null && answer != null && slow == of) slow = null
            waits = late != null && !asked.isCompleted && (open?.isActive != true || profile != of)
            if (waits) {
                open?.cancel()
                profile = of
                open = scope.launch {
                    val answered = try { asked.await() } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return@launch
                    late?.invoke(answered, slow == of)
                    slow = of
                }.also { job -> job.invokeOnCompletion { asked.cancel() } }
            }
            return answer
        } finally { if (!waits) asked.cancel() }
    }
}
