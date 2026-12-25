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
    /** "Filter und Sortierung merken" je Profil (Schluessel: `StoredAccount.id`): Antwort und gemerkte Auswahl je Bibliothek (Apple Build 115.4). */
    val libraryFiltersByProfile: Map<String, LibraryFilterMemory> = emptyMap(),
    /** Top 10: Zeitraum (day | week | month | all). */
    val rankingWindow: String = "week",
    /** "Entdecken" unter Filme und Serien: "Nur Fehlende" (Apple 116.13, `discoverHidesAvailable`; gilt fuer das Geraet). */
    val discoverOnlyMissing: Boolean = false,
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

    fun libraryFilters(profile: String?): LibraryFilterMemory = profile?.let { libraryFiltersByProfile[it] } ?: LibraryFilterMemory()

    companion object {
        // Auswahllisten in der Sprache der App (UiLanguage), deshalb bei jedem Zugriff neu
        private fun t(de: String, en: String) = UiLanguage.text(de, en)
        val SKIP_DELAYS: List<Pair<Int, String>> get() = listOf(0 to t("Sofort", "Immediately")) +
            listOf(3, 5, 8, 10).map { it to t("Nach $it Sekunden", "After $it seconds") }
        val SKIP_MODES: List<Pair<String, String>> get() = listOf("button" to t("Knopf zeigen", "Show button"), "auto" to t("Automatisch", "Automatic"),
            "off" to t("Aus", "Off"))
        val LANGUAGES: List<Pair<String, String>> get() = listOf(
            "server" to t("Vorgabe des Servers", "Server default"), "de" to t("Deutsch", "German"), "en" to t("Englisch", "English"),
            "fr" to t("Französisch", "French"), "es" to t("Spanisch", "Spanish"), "it" to t("Italienisch", "Italian"), "ja" to t("Japanisch", "Japanese"),
            "ko" to t("Koreanisch", "Korean"), "tr" to t("Türkisch", "Turkish"), "ru" to t("Russisch", "Russian"), "pl" to t("Polnisch", "Polish"),
            "nl" to t("Niederländisch", "Dutch"),
        )
        data class SubtitleMode(val code: String, val name: String, val hint: String)
        val SUBTITLE_MODES: List<SubtitleMode> get() = listOf(
            SubtitleMode("server", t("Vorgabe des Servers", "Server default"),
                t("Die Spur, die Jellyfin nach den Untertitel-Einstellungen deines Kontos vorschlägt.",
                    "The track Jellyfin suggests based on your account’s subtitle settings.")),
            SubtitleMode("off", t("Aus", "Off"), t("Nie Untertitel anzeigen.", "Never show subtitles.")),
            SubtitleMode("forced", t("Nur erzwungene", "Forced only"),
                t("Nur Stellen, die in einer Fremdsprache gesprochen werden, in der gewählten Untertitelsprache.",
                    "Only lines spoken in a foreign language, in the selected subtitle language.")),
            SubtitleMode("always", t("Immer", "Always"), t("Immer Untertitel in der gewählten Untertitelsprache.",
                "Always show subtitles in the selected subtitle language.")),
            SubtitleMode("smart", t("Intelligent", "Smart"), t("Ist der Ton in der gewählten Untertitelsprache, nur erzwungene Untertitel, sonst volle.",
                "If the audio is in the selected subtitle language, only forced subtitles; otherwise full subtitles.")),
        )

        fun subtitleLanguageUnusedReason(mode: String): String? = when {
            Media.subtitleModeNeedsLanguage(mode) -> null
            mode == "off" -> t("Ohne Untertitel gilt auch keine Untertitelsprache.", "With subtitles off, no subtitle language applies.")
            else -> t("Die Untertitelsprache der App gilt hier nicht; die Sprache stellst du in Jellyfin ein, in deinem Konto unter Einstellungen\u00A0› Untertitel.",
                "The app’s subtitle language doesn’t apply here; you set the language in Jellyfin, in your account under Settings\u00A0› Subtitles.")
        }

        val SKIP_CHOICES = listOf(10, 15, 30)
        val RATE_CHOICES = listOf(0.75, 1.0, 1.25, 1.5, 2.0)

        const val DEFAULT_THEME = "amoled"

        val LOG_RETENTION_CHOICES = listOf(1, 7, 14, 30)
        const val LOG_RETENTION_STANDARD = 7

        /** Die Frist in Tagen; ein unbekannter Wert ist der Standard. */
        fun logRetentionDays(stored: Int): Int = if (stored in LOG_RETENTION_CHOICES) stored else LOG_RETENTION_STANDARD

        /** „1 Tag“, „7 Tage“. */
        fun logRetentionLabel(days: Int): String = if (days == 1) t("1 Tag", "1 day") else t("$days Tage", "$days days")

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
