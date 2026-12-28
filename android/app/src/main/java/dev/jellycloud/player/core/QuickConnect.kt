package dev.jellycloud.player.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Quick Connect fuer ANDERE Geraete: ein anderes Geraet zeigt einen sechsstelligen Code, hier wird er eingegeben und mit dem Konto des Profils
// bestaetigt (POST /QuickConnect/Authorize). Port von src/shared/quick-connect.js (Vorlage: QuickConnectAuthorization.swift, QuickConnectAuthorizer
// der Apple-App). Der Code wird nirgends gespeichert oder protokolliert: er lebt nur im Zustand der offenen Maske und in der einen Anfrage.

object QuickConnect {
    const val LENGTH = 6

    /** Nur die Ziffern 0 bis 9, hoechstens sechs (auch beim Einfuegen; Ziffern anderer Schriften zaehlen nicht). */
    fun clean(input: String?): String = input.orEmpty().filter { it in '0'..'9' }.take(LENGTH)

    fun isComplete(code: String?): Boolean = code != null && code.length == LENGTH && code == clean(code)

    enum class Hint { DISABLED, ALREADY }

    /** Hinweis aus dem Text einer Antwort von Jellyfin. */
    fun hintOf(error: JellyfinError?): Hint? {
        val text = error?.body.orEmpty().lowercase()
        if (text.contains("already authorized")) return Hint.ALREADY
        if (text.contains("disabled") || text.contains("not active")) return Hint.DISABLED
        return null
    }

    enum class Kind { DISABLED, UNKNOWN_CODE, ALREADY_AUTHORIZED, REJECTED, FORBIDDEN, SIGNED_OUT, UNREACHABLE, TIMED_OUT, FAILED }
    data class Reason(val kind: Kind, val status: Int? = null, val text: String? = null) {
        /** Die Meldung unter den Kacheln (wie QuickConnectAuthorizeError der Apple-App), in der Sprache der App. */
        val message: String
            get() = when (kind) {
                Kind.DISABLED -> t("Quick Connect ist auf diesem Server ausgeschaltet. Es lässt sich im Dashboard von Jellyfin einschalten.",
                    "Quick Connect is turned off on this server. You can turn it on in the Jellyfin dashboard.")
                Kind.UNKNOWN_CODE -> t("Der Code ist ungültig oder abgelaufen. Lass dir auf dem anderen Gerät einen neuen anzeigen.",
                    "The code is invalid or has expired. Show a new one on the other device.")
                Kind.ALREADY_AUTHORIZED -> t("Dieser Code ist schon bestätigt. Das andere Gerät meldet sich bereits an; für eine weitere Anmeldung braucht es einen neuen Code.",
                    "This code has already been confirmed. The other device is already signing in; another sign-in needs a new code.")
                Kind.REJECTED -> t("Der Server hat den Code nicht angenommen$answer. Ist er schon bestätigt, meldet sich das andere Gerät bereits an; sonst lass dir einen neuen Code anzeigen.",
                    "The server didn’t accept the code$answer. If it’s already confirmed, the other device is already signing in; otherwise, show a new code.")
                Kind.FORBIDDEN -> t("Der Server lehnt die Bestätigung für dieses Konto ab.", "The server rejected the confirmation for this account.")
                Kind.SIGNED_OUT -> t("Die Anmeldung dieses Profils ist abgelaufen. Melde dich neu an und versuche es noch einmal.",
                    "This profile’s sign-in has expired. Sign in again and try once more.")
                Kind.UNREACHABLE -> t("Der Server ist nicht erreichbar. Prüfe die Verbindung und versuche es noch einmal.",
                    "The server can’t be reached. Check the connection and try again.")
                Kind.TIMED_OUT -> t("Der Server hat nicht rechtzeitig geantwortet. Sieh auf dem anderen Gerät nach, ob es schon angemeldet ist, bevor du es noch einmal versuchst.",
                    "The server didn’t respond in time. Check whether the other device is already signed in before trying again.")
                Kind.FAILED -> text?.takeIf { it.isNotEmpty() } ?: t("Der Server hat die Anfrage nicht angenommen$answer.", "The server didn’t accept the request$answer.")
            }
        /** Was der Server geantwortet hat; ohne Antwort nichts. */
        private val answer get() = status?.let { " (HTTP $it)" }.orEmpty()

        private fun t(de: String, en: String) = UiLanguage.text(de, en)
    }

    /** Ordnet einen Fehler der Bestaetigung ein; `enabled` zaehlt nur bei 401 (ausgeschaltet oder ungueltiges Token). */
    fun classify(error: Throwable?, enabled: Boolean = true, hintOverride: Hint? = null): Reason {
        val e = error as? JellyfinError
        val status = e?.status ?: 0
        val hint = hintOverride ?: hintOf(e)
        if (status == 0) {
            return when (e?.code) {
                JellyfinError.Code.TIMEOUT -> Reason(Kind.TIMED_OUT)
                JellyfinError.Code.OFFLINE, JellyfinError.Code.NOT_JELLYFIN, JellyfinError.Code.OTHER_SERVER -> Reason(Kind.UNREACHABLE)
                null -> Reason(Kind.FAILED, text = error?.message.orEmpty())
            }
        }
        if (hint == Hint.ALREADY) return Reason(Kind.ALREADY_AUTHORIZED)
        return when {
            status == 401 -> if (!enabled || hint == Hint.DISABLED) Reason(Kind.DISABLED) else Reason(Kind.SIGNED_OUT)
            status == 404 -> Reason(Kind.UNKNOWN_CODE)
            status == 403 -> Reason(Kind.FORBIDDEN)
            status == 500 -> Reason(Kind.REJECTED, status)
            ConnectionTrouble.isGatewayStatus(status) -> Reason(Kind.UNREACHABLE)
            else -> Reason(Kind.FAILED, status)
        }
    }

    fun needsEnabledCheck(error: Throwable?): Boolean = (error as? JellyfinError)?.status == 401 && classify(error).kind == Kind.SIGNED_OUT

    /** Der Code selbst ist das Problem: die Kacheln zeigen den Fehler, die Meldung geht mit der naechsten Eingabe. */
    fun concernsCode(reason: Reason?): Boolean = reason?.kind in setOf(Kind.UNKNOWN_CODE, Kind.ALREADY_AUTHORIZED, Kind.REJECTED)

    enum class Phase { CHECKING, READY, WORKING, DONE, DISABLED }
    data class View(val phase: Phase, val code: String, val error: Reason?) {
        val canSubmit: Boolean get() = phase == Phase.READY && isComplete(code)
    }

    /**
     * Zustand der Maske: eine Bestaetigung zur Zeit, nichts mehr nach dem Schliessen, der Code bleibt nirgends stehen. `refused` prueft nach einem 401, ob
     * die Anmeldung des Profils noch gilt (`AppModel.refused`); null: sie ist abgelaufen.
     */
    class Authorizer(private val isEnabled: suspend () -> Boolean, private val authorize: suspend (String) -> Unit,
                     private val refused: suspend (JellyfinError) -> JellyfinError? = { null }) : AutoCloseable {
        private val state = MutableStateFlow(View(Phase.CHECKING, "", null))
        val view: StateFlow<View> = state.asStateFlow()
        private var epoch = 0
        /** Ob Quick Connect eingeschaltet ist, sagte der Server zuletzt nicht (`asked`). */
        private var unanswered = false

        val phase get() = state.value.phase
        val code get() = state.value.code
        val error get() = state.value.error
        val canSubmit get() = state.value.canSubmit

        private fun set(phase: Phase = state.value.phase, code: String = state.value.code, error: Reason? = state.value.error) {
            state.value = View(phase, code, error)
        }

        suspend fun prepare() {
            if (phase == Phase.WORKING) return
            val mine = ++epoch
            set(Phase.CHECKING, error = null)
            val on = asked()
            if (mine != epoch) return
            set(if (on) Phase.READY else Phase.DISABLED, code = if (on) code else "")
        }

        /** Ist Quick Connect eingeschaltet? Ohne Antwort gilt es als an: das Bestaetigen zeigt es dann. */
        private suspend fun asked(): Boolean = try { isEnabled().also { unanswered = false } } catch (e: CancellationException) { throw e } catch (_: Exception) {
            unanswered = true
            true
        }

        /** Der Server antwortet wieder: die Frage ohne Antwort noch einmal, still, der eingegebene Code bleibt stehen. */
        suspend fun catchUp() {
            val mine = epoch
            if (unanswered && phase == Phase.READY && !asked() && mine == epoch) set(Phase.DISABLED, "", null)
        }

        fun enter(input: String) {
            if (phase != Phase.READY) return
            val next = clean(input)
            if (next == code) return
            set(code = next, error = null)
        }

        suspend fun submit() {
            if (!canSubmit) return
            val mine = ++epoch
            val sent = code
            set(Phase.WORKING, error = null)
            try {
                authorize(sent)
                if (mine != epoch) return
                set(Phase.DONE, code = "")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine != epoch) return
                var reason: Reason? = null
                if (needsEnabledCheck(e)) {
                    reason = try { classify(e, isEnabled()) } catch (c: CancellationException) { throw c } catch (err: Exception) {
                        if ((err as? JellyfinError)?.status?.let { it != 0 } == true) classify(e) else Reason(Kind.UNREACHABLE)
                    }
                    if (mine != epoch) return
                }
                var shown = reason ?: classify(e)
                if (shown.kind == Kind.SIGNED_OUT) {
                    refused(e as JellyfinError)?.let { shown = Reason(if (it.isUnauthorized) Kind.FORBIDDEN else Kind.UNREACHABLE) }
                    if (mine != epoch) return
                }
                if (shown.kind == Kind.DISABLED) set(Phase.DISABLED, "", null) else set(Phase.READY, error = shown)
            }
        }

        /** Abbrechen: was die Maske zeigt, bleibt stehen, bis sie aus dem Bild ist; ein spaetes Ergebnis aendert nichts mehr. */
        fun cancel() { epoch++ }

        /** Die Maske ist zu: der Code ist weg. */
        override fun close() {
            epoch++
            set(Phase.CHECKING, "", null)
        }
    }
}
