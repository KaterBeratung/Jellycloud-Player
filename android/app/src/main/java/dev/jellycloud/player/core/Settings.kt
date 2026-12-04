package dev.jellycloud.player.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

// Einstellungen der App (Vorlage: Preferences in AppSettings.swift der Apple-App, DEFAULT_SETTINGS in config-core.js der Windows-App). Gespeichert als
// JSON in DataStore. Gelesen wird jedes Feld einzeln und nachsichtig: ein unlesbarer Wert faellt auf seinen Standard, die uebrigen bleiben (Apple: W4).
// Was es auf Android nicht gibt (Fenster, Autostart, Discord, mpv), fehlt.

@Serializable
data class HomeRowSetup(val order: List<String> = emptyList(), val hidden: List<String> = emptyList())

@Serializable
data class AppPrefs(
    // Wiedergabe
    val audioLanguage: String = "server",
    val subtitleMode: String = "server",
    val subtitleLanguage: String = "server",
    val subtitleScale: Double = 1.0,
    val subtitleBackground: Boolean = false,
    /** 0 = Automatisch. */
    val maxBitrateMbps: Int = 0,
    val allowTranscode: Boolean = true,
    val autoPlayNext: Boolean = true,
    /** button | auto | off je Abschnitt; Rueckblick und Vorschau wie die Apple-App. */
    val skipIntro: String = "button",
    val skipOutro: String = "button",
    val skipRecap: String = "button",
    val skipPreview: String = "button",
    val skipDelay: Int = 5,
    val keepSurround: Boolean = false,
    val losslessAudio: Boolean = false,
    val videoFormat: String = "auto",
    val skipSeconds: Int = 10,
    val defaultRate: Double = 1.0,
    // Trailer
    val trailerAutoplay: Boolean = true,
    val trailerSound: Boolean = true,
    // Startseite
    val homeHero: Boolean = true,
    val heroSlides: Int = 6,
    /** Reihen der Startseite je Profil (Schluessel: `StoredAccount.id`). */
    val homeRowsByProfile: Map<String, HomeRowSetup> = emptyMap(),
    val showHandoff: Boolean = true,
    /** Top 10: Zeitraum (day | week | month | all). */
    val rankingWindow: String = "week",
    // Darstellung. Standard seit 1.2.45 AMOLED wie die Apple-App (Build 112); ein bisher gespeichertes Design bleibt (read, write)
    val theme: String = DEFAULT_THEME,
    val accentHex: String = Accent.DEFAULT_HEX,
    val spoilerProtection: Boolean = false,
    /** Beim Start nach einer neuen Version suchen (K19, wie "automatisch nach Updates suchen" der Windows-App). */
    val autoUpdateCheck: Boolean = true,
    /** Wiedergabe-Protokolle so viele Tage aufbewahren (1, 7, 14, 30; seit 1.2.45 wie die Apple-App, `PlaybackLog.prune`). */
    val logRetentionDays: Int = LOG_RETENTION_STANDARD,
    // Ambient Glow (core/Glow): fester Bestandteil, Intensitaet 0 ersetzt den Schalter; Standard Verlauf "Lila zu Blau" wie die Apple-App
    val glowIntensity: Int = 100,
    val glowGradient: Boolean = true,
    val glowFirstHex: String = "#5e3abe",
    val glowSecondHex: String = "#264ebe",
    val glowColor: String = "purple",
    val glowCustomHex: String = "",
    val glowAreas: Map<String, JsonObject> = emptyMap(),
) {
    fun skipMode(segment: String): String = when (segment) {
        "Intro" -> skipIntro
        "Outro" -> skipOutro
        "Recap" -> skipRecap
        "Preview" -> skipPreview
        else -> "off"
    }

    val skipsAutomatically: Boolean get() = listOf("Intro", "Outro", "Recap", "Preview").any { skipMode(it) == "auto" }

    val streamPrefs: Media.StreamPrefs get() = Media.StreamPrefs(audioLanguage, subtitleMode, subtitleLanguage)

    fun homeRows(profile: String?): HomeRowSetup = profile?.let { homeRowsByProfile[it] } ?: HomeRowSetup()

    companion object {
        val SKIP_DELAYS = listOf(0 to "Sofort", 3 to "Nach 3 Sekunden", 5 to "Nach 5 Sekunden", 8 to "Nach 8 Sekunden", 10 to "Nach 10 Sekunden")
        val SKIP_MODES = listOf("button" to "Knopf zeigen", "auto" to "Automatisch", "off" to "Aus")
        val LANGUAGES = listOf(
            "server" to "Vorgabe des Servers", "de" to "Deutsch", "en" to "Englisch", "fr" to "Französisch", "es" to "Spanisch", "it" to "Italienisch",
            "ja" to "Japanisch", "ko" to "Koreanisch", "tr" to "Türkisch", "ru" to "Russisch", "pl" to "Polnisch", "nl" to "Niederländisch",
        )
        data class SubtitleMode(val code: String, val name: String, val hint: String)
        val SUBTITLE_MODES = listOf(
            SubtitleMode("server", "Vorgabe des Servers", "Die Spur, die Jellyfin nach den Untertitel-Einstellungen deines Kontos vorschlägt."),
            SubtitleMode("off", "Aus", "Nie Untertitel anzeigen."),
            SubtitleMode("forced", "Nur erzwungene", "Nur Stellen, die in einer Fremdsprache gesprochen werden, in der gewählten Untertitelsprache."),
            SubtitleMode("always", "Immer", "Immer Untertitel in der gewählten Untertitelsprache."),
            SubtitleMode("smart", "Intelligent", "Ist der Ton in der gewählten Untertitelsprache, nur erzwungene Untertitel, sonst volle."),
        )

        fun subtitleLanguageUnusedReason(mode: String): String? = when {
            Media.subtitleModeNeedsLanguage(mode) -> null
            mode == "off" -> "Ohne Untertitel gilt auch keine Untertitelsprache."
            else -> "Die Untertitelsprache der App gilt hier nicht; die Sprache stellst du in Jellyfin ein, in deinem Konto unter Einstellungen › Untertitel."
        }

        val SKIP_CHOICES = listOf(10, 15, 30)
        val RATE_CHOICES = listOf(0.75, 1.0, 1.25, 1.5, 2.0)

        const val DEFAULT_THEME = "amoled"

        val LOG_RETENTION_CHOICES = listOf(1, 7, 14, 30)
        const val LOG_RETENTION_STANDARD = 7

        /** Die Frist in Tagen; ein unbekannter Wert ist der Standard. */
        fun logRetentionDays(stored: Int): Int = if (stored in LOG_RETENTION_CHOICES) stored else LOG_RETENTION_STANDARD

        /** „1 Tag“, „7 Tage“. */
        fun logRetentionLabel(days: Int): String = if (days == 1) "1 Tag" else "$days Tage"

        /** Standard bis 1.2.44: Einstellungen aus dieser Zeit nennen ihn nicht (Standardwerte werden nicht geschrieben), er gilt fuer sie weiter. */
        private const val THEME_BEFORE_1_2_45 = "midnight"

        /**
         * Liest gespeicherte Einstellungen; unlesbare Felder fallen auf ihren Standard, die uebrigen bleiben. Gespeicherte Einstellungen ohne Design
         * stammen von vor 1.2.45 (seitdem schreibt `write` es immer): fuer sie bleibt Midnight, wie es bisher zu sehen war (Entscheidung des Nutzers
         * zur Apple-App: „ein gespeichertes midnight soll so bleiben“). Nur eine neue Installation beginnt mit AMOLED.
         */
        fun read(text: String?): AppPrefs {
            val prefs = lenientDecode(serializer(), text) ?: return AppPrefs()
            val named = runCatching { "theme" in JellyJson.parseToJsonElement(text!!).jsonObject }.getOrDefault(true)
            return if (named) prefs else prefs.copy(theme = THEME_BEFORE_1_2_45)
        }

        /** Das Design steht immer darin, auch als Standard: sonst hielte `read` eine neue Installation fuer eine von vor 1.2.45. */
        fun write(prefs: AppPrefs): String {
            val obj = JellyJson.encodeToJsonElement(serializer(), prefs).jsonObject
            return JellyJson.encodeToString(JsonObject.serializer(), if ("theme" in obj) obj else JsonObject(obj + ("theme" to JsonPrimitive(prefs.theme))))
        }
    }
}

/**
 * Nachsichtiges Lesen eines Objekts: gelingt es im Ganzen nicht, bleiben nur die Felder, die sich einzeln lesen lassen (die uebrigen bekommen ihren
 * Standard). null, wenn der Text kein JSON-Objekt ist.
 */
fun <T> lenientDecode(serializer: KSerializer<T>, text: String?): T? {
    if (text.isNullOrBlank()) return null
    val obj = runCatching { JellyJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
    runCatching { return JellyJson.decodeFromJsonElement(serializer, obj) }
    val good = obj.filter { (k, v) -> runCatching { JellyJson.decodeFromJsonElement(serializer, buildJsonObject { put(k, v) }) }.isSuccess }
    return runCatching { JellyJson.decodeFromJsonElement(serializer, JsonObject(good)) }.getOrNull()
}

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Die gespeicherten Einstellungen als Zustand; Aenderungen werden sofort geschrieben. */
class SettingsStore(context: Context, scope: CoroutineScope) {
    private val store = context.applicationContext.settingsStore
    private val key = stringPreferencesKey("prefs")

    val prefs: StateFlow<AppPrefs> = store.data.map { AppPrefs.read(it[key]) }.stateIn(scope, SharingStarted.Eagerly, AppPrefs())

    suspend fun current(): AppPrefs = store.data.map { AppPrefs.read(it[key]) }.first()

    suspend fun update(change: (AppPrefs) -> AppPrefs) {
        store.edit { it[key] = AppPrefs.write(change(AppPrefs.read(it[key]))) }
    }
}
