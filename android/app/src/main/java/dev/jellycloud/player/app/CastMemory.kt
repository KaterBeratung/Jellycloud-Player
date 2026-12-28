package dev.jellycloud.player.app

import dev.jellycloud.player.core.CastRules
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.MediaSource
import dev.jellycloud.player.core.ServerAddresses
import kotlinx.serialization.Serializable

/**
 * Was die Uebertragung ueber das Ende der App hinaus weiss: wo "ohne Verschlüsselung" erlaubt ist, unter welcher Adresse ein Geraet den Server zuletzt
 * erreichte, und je Konto die letzte Uebertragung. Nie ein Zugangs-Token: das nennt das angemeldete Konto. Eine unlesbare Ablage zaehlt als leer.
 */
class CastMemory(read: () -> String?, private val write: (String) -> Unit) {
    /**
     * Was ein Konto zuletzt startete: an Sitzung und Titel erkennt die App es wieder. deviceName: so kennt der Server den Empfaenger. itemId, source: der Titel,
     * der davon zuletzt lief, und die Spuren, nach denen das Geraet ihn zaehlt (`counting`); der Server zaehlt ihn vielleicht inzwischen anders.
     */
    @Serializable
    data class Last(
        val deviceName: String, val sessionId: String, val userId: String?, val serverId: String?, val serverVersion: String, val url: String, val maxBitrate: Long,
        val ids: List<String>, val partsOf: String? = null, val at: Long, val itemId: String? = null, val source: MediaSource? = null,
    ) {
        fun belongsTo(user: String?): Boolean = ServerAddresses.sameId(userId, user)
        fun who(token: String?, deviceId: String) = CastRules.Who(url, userId, deviceId, token, serverId, serverVersion, deviceName, maxBitrate)

        /** `source` nur mit Kennung, Vorgabe, Ton und Untertiteln: keine Pfade und keine Adressen. */
        fun counting(itemId: String, source: MediaSource?): Last = copy(itemId = itemId, source = source?.let {
            MediaSource(it.id, mediaStreams = (it.audios + it.subtitles).map { t -> t.copy(deliveryUrl = null) }, defaultAudioStreamIndex = it.defaultAudioStreamIndex,
                defaultSubtitleStreamIndex = it.defaultSubtitleStreamIndex)
        })
    }

    @Serializable
    private data class Stored(val plain: Set<String> = emptySet(), val worked: Map<String, String> = emptyMap(), val last: List<Last> = emptyList())

    private var stored = runCatching { JellyJson.decodeFromString<Stored>(read().orEmpty()) }.getOrDefault(Stored())
        set(value) {
            if (value == field) return
            field = value
            write(JellyJson.encodeToString(value))
        }

    fun last(userId: String?): Last? = stored.last.firstOrNull { it.belongsTo(userId) }
    fun note(last: Last) { stored = stored.copy(last = stored.last.filterNot { it.belongsTo(last.userId) } + last) }
    fun forget(userId: String?) { stored = stored.copy(last = stored.last.filterNot { it.belongsTo(userId) }) }

    /** Unverschluesselt uebertragen, einmal je Server gefragt. */
    fun allowsPlain(serverId: String?): Boolean = serverId in stored.plain
    fun allowPlain(serverId: String?) { if (serverId != null) stored = stored.copy(plain = stored.plain + serverId) }

    fun worked(deviceId: String, serverId: String?): String? = stored.worked["$deviceId|$serverId"]
    fun worked(deviceId: String, serverId: String?, url: String) { stored = stored.copy(worked = stored.worked + ("$deviceId|$serverId" to url)) }
}
