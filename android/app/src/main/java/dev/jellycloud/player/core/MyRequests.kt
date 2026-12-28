package dev.jellycloud.player.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Die Reihe "Meine Anfragen", wie sie zuletzt dastand (requests.json im Ordner der App, ein Platz wie bei den Top 10): nach dem Start steht sie mit dem ersten
 * Aufbau der Startseite da, bis Seerr geantwortet hat. Abgelegt ist nur, was ihre Karten brauchen: keine Namen, keine Adresse, keine Zugangsdaten. Wem sie
 * gehoert, steht als Kurzkennung darin. Nur vom Hauptthread benutzen: gelesen wird einmal (`load`), danach kommt alles aus dem Speicher; geschrieben wird
 * nebenher, auch noch, wenn die App gerade zugeht.
 */
class MyRequests(private val io: Rankings.Slot = Rankings.MemorySlot(), private val writer: CoroutineScope = CoroutineScope(Dispatchers.IO)) {
    /** status: der Anfrage, media: des Titels darin (bei 4K seiner 4K-Fassung), titleStatus: des Titels selbst (wohin die Karte fuehrt, `SeerrRequests.title`). */
    @Serializable
    private data class Entry(
        val id: Int, val status: Int? = null, val is4k: Boolean = false, val type: String, val tmdb: Int, val media: Int = 0, val seasons: List<Int> = emptyList(),
        val ready: Int = 0, val title: String, val year: Int? = null, val poster: String? = null, val titleStatus: Int = 0,
    )

    @Serializable
    private data class Saved(
        val v: Int = 0, val profile: String = "", val seerr: String = "", val user: Int = 0, val lang: String = "", val requests: List<Entry> = emptyList(),
    )

    @Volatile private var saved: Saved? = null

    private fun seerrId(address: String) = Notifications.shortHash(address.trimEnd('/'))

    suspend fun load() {
        saved = withContext(Dispatchers.IO) {
            runCatching { io.read()?.let { JellyJson.decodeFromString(Saved.serializer(), it) } }.getOrNull()?.takeIf { it.v == VERSION }
        }
    }

    /** Die gemerkten Anfragen genau dieses Besitzers in der Sprache der App (die Titel sind uebersetzt); null: von ihm ist nichts gemerkt. */
    fun of(owner: SeerrOwner): List<Pair<SeerrRequest, SeerrResult?>>? {
        val s = saved ?: return null
        val user = owner.user ?: return null
        if (s.profile != Notifications.shortHash(owner.profile) || s.seerr != seerrId(owner.address) || s.user != user || s.lang != UiLanguage.code) return null
        return s.requests.map { e ->
            SeerrRequest(e.id, e.status, e.is4k, null, e.type, e.tmdb, e.media, e.seasons, e.ready, user, "", null, "", null, null) to
                SeerrResult(e.type, e.tmdb, e.title, e.year, posterPath = e.poster, status = e.titleStatus)
        }
    }

    /** Merkt die Reihe, wie Seerr sie eben genannt hat, auch eine leere. Fehlt ein Titel, bleibt das Vorige: die Karte stuende beim naechsten Start mit "…" da. */
    fun remember(owner: SeerrOwner, requests: List<Pair<SeerrRequest, SeerrResult?>>) {
        val user = owner.user ?: return
        val entries = requests.map { (r, title) ->
            Entry(r.id, r.status, r.is4k, r.mediaType, r.tmdbId, r.mediaStatus, r.seasons, r.readySeasons, (title ?: return).title, title.year, title.posterPath, title.status)
        }
        keep(Saved(VERSION, Notifications.shortHash(owner.profile), seerrId(owner.address), user, UiLanguage.code, entries))
    }

    /** Seerr getrennt, ein anderes Konto, abgemeldet oder das Profil entfernt: von ihm bleibt nichts liegen. */
    fun forget(profile: String) { if (saved?.profile == Notifications.shortHash(profile)) keep(null) }

    /** Das Profil hat eine neue Kennung bekommen (Adresse des Servers geaendert): dasselbe Konto, die Reihe gehoert weiter dazu. */
    fun move(oldProfile: String, newProfile: String) {
        saved?.takeIf { it.profile == Notifications.shortHash(oldProfile) }?.let { keep(it.copy(profile = Notifications.shortHash(newProfile))) }
    }

    /** Ebenso, wenn Seerr eine neue erste Adresse bekommen hat. */
    fun moveSeerr(profile: String, from: String, to: String) {
        saved?.takeIf { it.profile == Notifications.shortHash(profile) && it.seerr == seerrId(from) }?.let { keep(it.copy(seerr = seerrId(to))) }
    }

    /** Hier gilt es sofort; geschrieben wird immer, was dann gilt: in welcher Reihenfolge die Auftraege drankommen, ist gleich. */
    private fun keep(next: Saved?) {
        saved = next
        writer.launch {
            synchronized(io) { runCatching { saved?.let { io.write(JellyJson.encodeToString(Saved.serializer(), it)) } ?: io.remove() } }
        }
    }

    private companion object { const val VERSION = 1 }
}
