package dev.jellycloud.player.app

import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.core.LibraryFilter
import dev.jellycloud.player.core.LibraryFilterMemory
import dev.jellycloud.player.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * "Filter und Sortierung merken" (Apple Build 115, 115.4; Vorlage: AppModel+LibraryFilters.swift der Apple-App): mit welcher Auswahl eine Mediathek
 * oeffnet, das Merken jeder Aenderung und die Frage "Filter und Sortierung merken?" in der Kapsel ueber der Reiterleiste (Handy und Tablet, einmal je
 * Profil). Gespeichert in den Einstellungen je Profil (`AppPrefs.libraryFiltersByProfile`); Abmelden und Entfernen eines Profils behalten Antwort und
 * Auswahl (wie die Reihen der Startseite), eine neue Serveradresse nimmt sie mit (`AppModel.changeServerAddress`).
 * Seit Apple Build 116 (116.1) auch "Filter zurücksetzen" in derselben Kapsel, solange die vorn stehende Mediathek gefiltert ist (`resetOffer`).
 */
class LibraryFilterHub(private val settings: SettingsStore, private val scope: CoroutineScope, private val profile: () -> String?) {
    /** Die offene Frage: zu welchem Profil und welcher Bibliothek (sie geht, sobald deren Seite nicht mehr zu sehen ist). */
    data class Question(val profile: String, val libraryId: String)

    private val _question = MutableStateFlow<Question?>(null)
    val question: StateFlow<Question?> = _question.asStateFlow()

    /**
     * Die vorn stehende, gefilterte Mediathek (Kennung): dann steht "Filter zurücksetzen" in der Kapsel ueber der Reiterleiste (Apple Build 116.1,
     * `AppModel.filterReset`; Handy und Tablet, der Fernseher behaelt den Eintrag im Menue).
     */
    private val _resetOffer = MutableStateFlow<String?>(null)
    val resetOffer: StateFlow<String?> = _resetOffer.asStateFlow()

    /** Ein Tipp auf die Kapsel: die Seite dieser Bibliothek setzt ihre Filter zurueck (`resetHandled`; die Sortierung bleibt). */
    private val _resetRequest = MutableStateFlow<String?>(null)
    val resetRequest: StateFlow<String?> = _resetRequest.asStateFlow()

    private fun memory(): LibraryFilterMemory = settings.prefs.value.libraryFilters(profile())

    /** Die Auswahl, mit der eine Bibliothek oeffnet: die gemerkte, sonst die Grundeinstellung. */
    fun opening(libraryId: String, base: Libraries.Query): Libraries.Query = memory().selection(libraryId)?.applied(base) ?: base

    /** Merkt die Auswahl einer Bibliothek im aktiven Profil, falls es merkt (unveraendert: kein Schreiben). */
    fun remember(libraryId: String, q: Libraries.Query) {
        val p = profile() ?: return
        val current = memory()
        if (current.remember != true || current.memorizing(libraryId, q) == current) return
        update(p) { it.memorizing(libraryId, q) }
    }

    /**
     * Das Menue "Sortieren" oder "Filter" einer Mediathek ist zu (ob etwas gewaehlt wurde oder nicht): hat das Profil noch nicht geantwortet, kommt die
     * Frage (nicht auf dem Fernseher: dort nur der Schalter).
     */
    fun menuClosed(libraryId: String, tv: Boolean) {
        val p = profile() ?: return
        if (LibraryFilter.asks(memory().remember, tv)) _question.value = Question(p, libraryId)
    }

    /**
     * Die Seite der Bibliothek ist nicht mehr zu sehen (anderer Reiter, Seite darueber, andere Bibliothek, anderes Profil): unbeantwortet kommt die Frage
     * spaeter wieder; "Filter zurücksetzen" geht mit ihr.
     */
    fun drop(libraryId: String) {
        if (_question.value?.libraryId == libraryId) _question.value = null
        if (_resetOffer.value == libraryId) _resetOffer.value = null
        if (_resetRequest.value == libraryId) _resetRequest.value = null
    }

    /** Die Seite einer Mediathek meldet, ob sie vorn steht und gefiltert ist (`active`): dann bietet die Kapsel das Zuruecksetzen an. */
    fun offerReset(libraryId: String, active: Boolean) {
        if (active) _resetOffer.value = libraryId
        else if (_resetOffer.value == libraryId) _resetOffer.value = null
    }

    /** Tipp auf "Filter zurücksetzen": die angebotene Bibliothek setzt zurueck. */
    fun requestReset() {
        _resetOffer.value?.let { _resetRequest.value = it }
    }

    /** Die Seite hat zurueckgesetzt. */
    fun resetHandled(libraryId: String) {
        if (_resetRequest.value == libraryId) _resetRequest.value = null
    }

    /**
     * Haken: merken (die Seite merkt gleich ihre Auswahl, sobald die Antwort gespeichert ist); X: endgueltig nicht merken. Beides beantwortet die Frage
     * fuer dieses Profil, der Schalter unter Einstellungen › Mediatheken zeigt und aendert dieselbe Antwort.
     */
    fun answer(remember: Boolean) {
        val q = _question.value ?: return
        _question.value = null
        update(q.profile) { it.switched(remember) }
    }

    /** Schalter "Filter und Sortierung merken" des aktiven Profils; aus verwirft die gemerkte Auswahl. */
    fun setRemembering(on: Boolean) {
        val p = profile() ?: return
        _question.value = null
        update(p) { it.switched(on) }
    }

    private fun update(profile: String, change: (LibraryFilterMemory) -> LibraryFilterMemory) {
        scope.launch {
            settings.update { prefs ->
                prefs.copy(libraryFiltersByProfile = prefs.libraryFiltersByProfile + (profile to change(prefs.libraryFilters(profile))))
            }
        }
    }
}
