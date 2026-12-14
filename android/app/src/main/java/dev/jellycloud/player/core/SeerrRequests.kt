package dev.jellycloud.player.core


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

    enum class Filter(private val de: String, private val en: String) {
        OPEN("Offen", "Open"), CLOSED("Abgeschlossen", "Completed");

        val title: String get() = UiLanguage.text(de, en)
    }

    fun matches(r: SeerrRequest, filter: Filter): Boolean = if (filter == Filter.CLOSED) !SeerrState.isOpen(r.facts) else SeerrState.isOpen(r.facts)

    enum class Action(private val de: String, private val en: String, val destructive: Boolean = false, val confirmed: Boolean = false) {
        APPROVE("Genehmigen", "Approve"), DECLINE("Ablehnen", "Decline", destructive = true), RETRY("Erneut versuchen", "Try again"),
        SEASONS("Staffeln ändern", "Change seasons"), EDIT("Anfrage ändern", "Edit request"),
        AVAILABLE("Als verfügbar markieren", "Mark as available", confirmed = true), WITHDRAW("Zurückziehen", "Withdraw", destructive = true),
        REMOVE("Entfernen", "Remove", destructive = true);

        val title: String get() = UiLanguage.text(de, en)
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

    /** Tag einer Zeitangabe von Seerr in der Zeitzone des Geraets ("12. November 2026"). */
    private fun date(iso: String?, lang: String?): String? =
        Dates.parseIso(iso)?.let { Dates.format(Dates.Day.ofEpochMillis(it), UiLanguage.english(lang)) }

    /** Einzelheiten: wer sie wann gestellt hat und, wenn jemand anderes entschieden hat, wer. Eigene heissen "von dir" ("by you"). */
    fun detailLines(r: SeerrRequest?, userId: Int?, lang: String? = null): List<String> {
        r ?: return emptyList()
        val en = UiLanguage.english(lang)
        fun me(id: Int?) = userId != null && id == userId
        val who = if (me(r.requesterId)) (if (en) "you" else "dir") else r.requesterName.takeIf { it.isNotEmpty() }
        val d = date(r.created, lang)
        val out = mutableListOf(when {
            who != null && d != null -> if (en) "Requested by $who on $d" else "Angefragt von $who am $d"
            who != null -> if (en) "Requested by $who" else "Angefragt von $who"
            d != null -> if (en) "Requested on $d" else "Angefragt am $d"
            else -> if (en) "Requested" else "Angefragt"
        })
        val verb = when (r.status) {
            SeerrState.Request.APPROVED, SeerrState.Request.COMPLETED -> if (en) "Approved" else "Genehmigt"
            SeerrState.Request.DECLINED -> if (en) "Declined" else "Abgelehnt"
            else -> null
        }
        if (verb != null && r.modifierId != null && r.modifierId != r.requesterId) {
            val name = if (me(r.modifierId)) (if (en) "you" else "dir") else r.modifierName.takeIf { it.isNotEmpty() }
            if (name != null) out += if (en) "$verb by $name" else "$verb von $name"
        }
        return out
    }

    /** Kurze Angabe unter dem Plakat: Jahr, bei Serien die Staffeln (sonst Film bzw. Serie), 4K, im Verwalten der Anfragende. */
    fun detailLine(r: SeerrRequest, year: Int?, manage: Boolean, lang: String? = null): String = buildList {
        if (year != null) add("$year")
        if (r.mediaType != "movie" && r.seasons.isNotEmpty()) add(Format.seasonList(r.seasons, lang))
        else add(Format.kindName(if (r.mediaType == "movie") "Movie" else "Series", lang))
        if (r.is4k) add("4K")
        if (manage && r.requesterName.isNotEmpty()) add(UiLanguage.text("von ${r.requesterName}", "by ${r.requesterName}", lang))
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

    /**
     * Weitere Staffeln anfragen, als Knopf neben "Zur Serie" und als Eintrag im Menue "…" (Apple `SeerrMissingSeasons.offersMore`, 121.6): nur zu
     * einem Titel der Mediathek. Liegt er nicht dort, ist die Anfrage selbst der Hauptknopf; sonst stuende dasselbe zweimal da.
     */
    fun offersMore(inLibrary: Boolean, canRequestMore: Boolean): Boolean = inLibrary && canRequestMore

    /** Beschriftung des Anfrage-Knopfs. */
    fun requestLabel(mediaType: String, status: Int, seasonList: List<SeerrSeason>?): String = when {
        mediaType == "movie" -> UiLanguage.text("Film anfragen", "Request movie")
        status == SeerrState.Media.PARTIALLY_AVAILABLE || seasonList.orEmpty().any { SeerrState.isTaken(it.status) } ->
            UiLanguage.text("Weitere Staffeln anfragen", "Request more seasons")
        else -> UiLanguage.text("Serie anfragen", "Request TV show")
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
            add(SeerrClient.issueTypes()[issue.type] ?: "Problem")
            if (issue.mediaType == "tv" && issue.season > 0) add(
                if (issue.episode > 0) UiLanguage.text("Staffel ${issue.season}, Folge ${issue.episode}", "Season ${issue.season}, episode ${issue.episode}")
                else UiLanguage.text("Staffel ${issue.season}", "Season ${issue.season}"))
        }.joinToString(" · ")

        fun canAnswer(issue: SeerrIssue, viewer: Int?, perms: Long?) = SeerrState.has(perms, SeerrState.Permission.MANAGE_ISSUES) ||
            (SeerrState.has(perms, SeerrState.Permission.CREATE_ISSUES) && viewer != null && issue.creatorId == viewer)

        fun canDelete(issue: SeerrIssue, viewer: Int?, perms: Long?) = SeerrState.has(perms, SeerrState.Permission.MANAGE_ISSUES) ||
            (SeerrState.has(perms, SeerrState.Permission.CREATE_ISSUES) && viewer != null && issue.creatorId == viewer && issue.comments.size <= 1)

        fun comment(text: String?): String? = text.orEmpty().trim().takeIf { it.isNotEmpty() }?.take(2000)
    }
}
