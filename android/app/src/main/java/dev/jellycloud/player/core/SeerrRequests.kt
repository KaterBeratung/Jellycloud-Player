package dev.jellycloud.player.core

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Regeln von Anfragen und gemeldeten Problemen ohne Oberflaeche: Port von src/shared/seerr-requests.js (Vorlage: SeerrRequests.swift, RequestsView.swift,
// SeerrIssues.swift der Apple-App) mit den Faellen aus test/seerr-requests.test.js. Welche Aktionen eine Anfrage anbietet, entscheiden allein die
// Rechte aus /auth/me; was geschieht, entscheidet immer Seerr.

object SeerrRequests {
    /** Anfragen je Seite. */
    const val PAGE_SIZE = 50
    /** So viele Plakate fuellen einen Bildschirm: zeigt die Anzeige weniger und gibt es aeltere, blaettert der Reiter von selbst weiter. */
    const val FILL = 24

    /** Seitenweise geladene Anfragen, neueste zuerst, jede einmal. */
    class Paging {
        var requests: List<SeerrRequest> = emptyList()
            private set
        var received = 0
            private set
        var hasMore = false
            private set
        /** So viele holt ein Neuladen: alles, was schon geladen war (nichts springt), mindestens eine Seite. */
        val reloadSize: Int get() = maxOf(PAGE_SIZE, received)

        fun start(page: SeerrRequestPage) {
            requests = emptyList()
            received = 0
            append(page)
        }

        fun append(page: SeerrRequestPage) {
            val before = requests.size
            val seen = requests.map { it.id }.toMutableSet()
            requests = requests + page.requests.filter { seen.add(it.id) }
            received += page.received
            hasMore = when {
                page.received == 0 || requests.size == before -> false
                page.total != null -> received < page.total
                else -> page.received >= page.asked
            }
        }
    }

    enum class Filter(val title: String) { OPEN("Offen"), CLOSED("Abgeschlossen") }

    fun matches(r: SeerrRequest, filter: Filter): Boolean = if (filter == Filter.CLOSED) !SeerrState.isOpen(r.facts) else SeerrState.isOpen(r.facts)

    enum class Action(val title: String, val destructive: Boolean = false, val confirmed: Boolean = false) {
        APPROVE("Genehmigen"), DECLINE("Ablehnen", destructive = true), RETRY("Erneut versuchen"), SEASONS("Staffeln ändern"), EDIT("Anfrage ändern"),
        AVAILABLE("Als verfügbar markieren", confirmed = true), WITHDRAW("Zurückziehen", destructive = true), REMOVE("Entfernen", destructive = true),
    }

    /**
     * Die Aktionen einer Anfrage in der Reihenfolge des Menues: mit "Anfragen verwalten" Genehmigen und Ablehnen (wartende), Erneut versuchen (gescheiterte)
     * und Entfernen (jede); ohne das Recht nur Zurueckziehen, und nur eigene wartende.
     */
    fun actionsFor(r: SeerrRequest?, permissions: Long, userId: Int?): List<Action> {
        r ?: return emptyList()
        val manage = SeerrState.canManageRequests(permissions)
        val pending = r.status == SeerrState.Request.PENDING
        val own = userId != null && r.requesterId == userId
        val out = mutableListOf<Action>()
        if (manage && pending) out += listOf(Action.APPROVE, Action.DECLINE)
        if (manage && r.status == SeerrState.Request.FAILED) out += Action.RETRY
        if (pending && r.mediaType == "tv" && (manage || own)) out += Action.SEASONS
        if (pending && (manage || (own && SeerrState.has(permissions, SeerrState.Permission.REQUEST_ADVANCED)))) out += Action.EDIT
        if (manage && r.status in listOf(SeerrState.Request.APPROVED, SeerrState.Request.FAILED, SeerrState.Request.COMPLETED) &&
            r.mediaStatus != SeerrState.Media.AVAILABLE && r.seerrMediaId != null) out += Action.AVAILABLE
        if (!manage && pending && own) out += Action.WITHDRAW
        if (manage) out += Action.REMOVE
        return out
    }

    private fun date(iso: String?, lang: String?): String? = iso?.let {
        runCatching {
            val l = if (lang.orEmpty().startsWith("en")) Locale.US else Locale.GERMANY
            OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate()
                .format(DateTimeFormatter.ofPattern(if (l == Locale.US) "MMMM d, yyyy" else "d. MMMM yyyy", l))
        }.getOrNull()
    }

    /** Einzelheiten: wer sie wann gestellt hat und, wenn jemand anderes entschieden hat, wer. Eigene heissen "von dir". */
    fun detailLines(r: SeerrRequest?, userId: Int?, lang: String? = null): List<String> {
        r ?: return emptyList()
        fun me(id: Int?) = userId != null && id == userId
        val who = if (me(r.requesterId)) "dir" else r.requesterName.takeIf { it.isNotEmpty() }
        val d = date(r.created, lang)
        val out = mutableListOf(when {
            who != null && d != null -> "Angefragt von $who am $d"
            who != null -> "Angefragt von $who"
            d != null -> "Angefragt am $d"
            else -> "Angefragt"
        })
        val verb = when (r.status) {
            SeerrState.Request.APPROVED, SeerrState.Request.COMPLETED -> "Genehmigt"
            SeerrState.Request.DECLINED -> "Abgelehnt"
            else -> null
        }
        if (verb != null && r.modifierId != null && r.modifierId != r.requesterId) {
            val name = if (me(r.modifierId)) "dir" else r.modifierName.takeIf { it.isNotEmpty() }
            if (name != null) out += "$verb von $name"
        }
        return out
    }

    /** Kurze Angabe unter dem Plakat: Jahr, bei Serien die Staffeln (sonst Film bzw. Serie), 4K, im Verwalten der Anfragende. */
    fun detailLine(r: SeerrRequest, year: Int?, manage: Boolean): String = buildList {
        if (year != null) add("$year")
        if (r.mediaType != "movie" && r.seasons.isNotEmpty()) add(Format.seasonList(r.seasons)) else add(if (r.mediaType == "movie") "Film" else "Serie")
        if (r.is4k) add("4K")
        if (manage && r.requesterName.isNotEmpty()) add("von ${r.requesterName}")
    }.joinToString(" · ")

    // ---------- Anfragen auf der Seite eines Titels ----------

    /** Staffeln, die sich noch anfragen lassen: weder da noch angefragt. */
    fun openSeasons(list: List<SeerrSeason>?): List<SeerrSeason> = list.orEmpty().filter { !SeerrState.isTaken(it.status) }

    /** Darf und kann der Benutzer (noch) etwas anfragen? seasonList null: noch nicht geladen. */
    fun canRequestMore(mediaType: String, status: Int, seasonList: List<SeerrSeason>?, permissions: Long?): Boolean {
        val movie = mediaType == "movie"
        if (!SeerrState.canRequest(permissions, movie) || SeerrState.isBlocklisted(status)) return false
        if (movie || seasonList.isNullOrEmpty()) return SeerrState.isRequestable(status)
        return openSeasons(seasonList).isNotEmpty()
    }

    /** Beschriftung des Anfrage-Knopfs. */
    fun requestLabel(mediaType: String, status: Int, seasonList: List<SeerrSeason>?): String = when {
        mediaType == "movie" -> "Film anfragen"
        status == SeerrState.Media.PARTIALLY_AVAILABLE || seasonList.orEmpty().any { SeerrState.isTaken(it.status) } -> "Weitere Staffeln anfragen"
        else -> "Serie anfragen"
    }

    fun quotaExhausted(q: SeerrQuota?): Boolean = q != null && (q.restricted || (q.remaining != null && q.remaining <= 0))

    /** Ist eine Anfrage, deren Antwort ausblieb, doch angekommen? Erneut gesendet wird nie. */
    fun arrived(seasons: List<Int>?, seasonList: List<SeerrSeason>?, before: Int, status: Int): Boolean {
        if (!seasons.isNullOrEmpty()) return seasons.all { n -> SeerrState.isTaken(seasonList.orEmpty().firstOrNull { it.number == n }?.status) }
        return status != before && SeerrState.isTaken(status)
    }

    // ---------- Gemeldete Probleme ----------

    object Issues {
        const val PAGE_SIZE = 50
        fun shows(perms: Long?) = SeerrState.has(perms, SeerrState.Permission.MANAGE_ISSUES) || SeerrState.has(perms, SeerrState.Permission.VIEW_ISSUES) ||
            SeerrState.has(perms, SeerrState.Permission.CREATE_ISSUES)
        fun canReport(perms: Long?) = SeerrState.has(perms, SeerrState.Permission.CREATE_ISSUES) || SeerrState.has(perms, SeerrState.Permission.MANAGE_ISSUES)

        /** "Video · Staffel 2, Folge 5"; ohne Staffel und Folge nur die Art. */
        fun subject(issue: SeerrIssue): String = buildList {
            add(SeerrClient.ISSUE_TYPES[issue.type] ?: "Problem")
            if (issue.mediaType == "tv" && issue.season > 0) add(if (issue.episode > 0) "Staffel ${issue.season}, Folge ${issue.episode}" else "Staffel ${issue.season}")
        }.joinToString(" · ")

        fun canAnswer(issue: SeerrIssue, viewer: Int?, perms: Long?) = SeerrState.has(perms, SeerrState.Permission.MANAGE_ISSUES) ||
            (SeerrState.has(perms, SeerrState.Permission.CREATE_ISSUES) && viewer != null && issue.creatorId == viewer)

        fun canDelete(issue: SeerrIssue, viewer: Int?, perms: Long?) = SeerrState.has(perms, SeerrState.Permission.MANAGE_ISSUES) ||
            (SeerrState.has(perms, SeerrState.Permission.CREATE_ISSUES) && viewer != null && issue.creatorId == viewer && issue.comments.size <= 1)

        fun comment(text: String?): String? = text.orEmpty().trim().takeIf { it.isNotEmpty() }?.take(2000)
    }
}
