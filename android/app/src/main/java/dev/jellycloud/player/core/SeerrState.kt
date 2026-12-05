package dev.jellycloud.player.core

// Staende bei Seerr: die eine Stelle, die bestimmt, welchen Stand die Oberflaeche zu einem Titel oder einer Anfrage zeigt und wie er
// heisst. Port von src/shared/seerr-state.js (Vorlage: SeerrMediaState.swift, SeerrRequests.swift der Apple-App).

object SeerrState {
    object Media {
        const val NONE = 0
        const val UNKNOWN = 1
        const val PENDING = 2
        const val PROCESSING = 3
        const val PARTIALLY_AVAILABLE = 4
        const val AVAILABLE = 5
        const val BLOCKLISTED = 6
        const val DELETED = 7
    }

    object Request {
        const val PENDING = 1
        const val APPROVED = 2
        const val DECLINED = 3
        const val FAILED = 4
        const val COMPLETED = 5
    }

    /** `label` und `short` in der Sprache der App; Englisch wie Seerr selbst (Glossar der Apple-App). */
    enum class State(private val de: String, private val en: String, private val shortDe: String = de, private val shortEn: String = en) {
        REQUESTED("Angefragt", "Requested"), APPROVED("Genehmigt", "Approved"), PROCESSING("In Bearbeitung", "Processing"),
        PARTIALLY_AVAILABLE("Teilweise verfügbar", "Partially available", "Teilweise", "Partial"), AVAILABLE("Verfügbar", "Available"),
        DECLINED("Abgelehnt", "Declined"), FAILED("Fehlgeschlagen", "Failed");

        val label: String get() = UiLanguage.text(de, en)
        val short: String get() = UiLanguage.text(shortDe, shortEn)

        val tagKind: MediaTag.Kind
            get() = when (this) {
                REQUESTED -> MediaTag.Kind.SEERR_REQUESTED
                APPROVED -> MediaTag.Kind.SEERR_APPROVED
                PROCESSING -> MediaTag.Kind.SEERR_PROCESSING
                PARTIALLY_AVAILABLE -> MediaTag.Kind.SEERR_PARTIAL
                AVAILABLE -> MediaTag.Kind.SEERR_AVAILABLE
                DECLINED -> MediaTag.Kind.SEERR_DECLINED
                FAILED -> MediaTag.Kind.SEERR_FAILED
            }
    }

    val LABEL_COMPLETED: String get() = UiLanguage.text("Abgeschlossen", "Completed")
    val LABEL_UNKNOWN: String get() = UiLanguage.text("Unbekannt", "Unknown")

    private fun media(status: Int?): Int = status ?: 0
    private fun asRequest(status: Int?): Int? = status?.takeIf { it in Request.PENDING..Request.COMPLETED }

    /** Laesst sich der Titel (noch oder wieder) anfragen? Nur ohne Stand (0, 1) und nach dem Loeschen (7). */
    fun isRequestable(status: Int?): Boolean = media(status).let { it == Media.NONE || it == Media.UNKNOWN || it == Media.DELETED }
    fun isPresent(status: Int?): Boolean = status == Media.AVAILABLE || status == Media.PARTIALLY_AVAILABLE
    fun isTaken(status: Int?): Boolean = status != null && status in Media.PENDING..Media.AVAILABLE
    fun isBlocklisted(status: Int?): Boolean = status == Media.BLOCKLISTED

    fun requestState(status: Int?, mediaStatus: Int?): State? {
        val m = media(mediaStatus)
        if (m == Media.AVAILABLE) return State.AVAILABLE
        return when (asRequest(status)) {
            Request.PENDING -> State.REQUESTED
            Request.DECLINED -> State.DECLINED
            Request.FAILED -> State.FAILED
            Request.APPROVED -> when (m) {
                Media.PARTIALLY_AVAILABLE -> State.PARTIALLY_AVAILABLE
                Media.PROCESSING -> State.PROCESSING
                else -> State.APPROVED
            }
            Request.COMPLETED -> if (m == Media.PARTIALLY_AVAILABLE) State.PARTIALLY_AVAILABLE else null
            else -> null
        }
    }

    /** Eine Anfrage, wie Plakat und Mitteilung sie zeigen. */
    data class RequestFacts(val status: Int?, val mediaStatus: Int?, val mediaType: String?, val seasons: List<Int> = emptyList(), val readySeasons: Int = 0)

    fun requestOf(r: RequestFacts?): State? {
        if (r == null) return null
        val status = asRequest(r.status)
        if (r.mediaType != "movie" && r.seasons.isNotEmpty()) {
            val allReady = status == Request.COMPLETED || (status == Request.APPROVED && r.readySeasons >= r.seasons.size)
            if (allReady) return if (isPresent(r.mediaStatus)) State.AVAILABLE else requestState(status, r.mediaStatus)
            if (status == Request.APPROVED && r.readySeasons > 0) return State.PARTIALLY_AVAILABLE
        }
        return requestState(status, r.mediaStatus)
    }

    fun isOpen(r: RequestFacts?): Boolean {
        val status = asRequest(r?.status)
        if (status == Request.PENDING || status == Request.FAILED) return true
        return status == Request.APPROVED && requestOf(r) != State.AVAILABLE
    }

    /** Stand eines Titels; `request` ist der Stand seiner neuesten Anfrage, wenn bekannt. */
    fun titleState(mediaStatus: Int?, request: Int? = null): State? {
        val m = media(mediaStatus)
        val rq = asRequest(request)
        return when {
            m == Media.AVAILABLE -> State.AVAILABLE
            m == Media.PARTIALLY_AVAILABLE -> State.PARTIALLY_AVAILABLE
            rq == Request.FAILED -> State.FAILED
            m == Media.PROCESSING -> State.PROCESSING
            m == Media.PENDING -> if (rq == Request.APPROVED) State.APPROVED else State.REQUESTED
            rq == Request.PENDING -> State.REQUESTED
            rq == Request.APPROVED -> State.APPROVED
            rq == Request.DECLINED -> State.DECLINED
            else -> null
        }
    }

    fun placeholderMediaStatus(state: State?): Int = when (state) {
        State.AVAILABLE -> Media.AVAILABLE
        State.PARTIALLY_AVAILABLE -> Media.PARTIALLY_AVAILABLE
        State.APPROVED, State.PROCESSING, State.FAILED -> Media.PROCESSING
        State.REQUESTED -> Media.PENDING
        else -> Media.UNKNOWN
    }

    object Permission {
        const val ADMIN = 2L
        const val MANAGE_USERS = 8L
        const val MANAGE_REQUESTS = 16L
        const val REQUEST = 32L
        const val REQUEST_ADVANCED = 8192L
        const val REQUEST_VIEW = 16384L
        const val REQUEST_MOVIE = 262144L
        const val REQUEST_TV = 524288L
        const val MANAGE_ISSUES = 1048576L
        const val VIEW_ISSUES = 2097152L
        const val CREATE_ISSUES = 4194304L
    }

    private fun bits(perms: Long?): Long = if (perms != null && perms > 0) perms else 0L
    fun has(perms: Long?, p: Long): Boolean = (bits(perms) and Permission.ADMIN) != 0L || (bits(perms) and p) == p
    fun canManageRequests(perms: Long?) = has(perms, Permission.MANAGE_REQUESTS)
    fun canViewAllRequests(perms: Long?) = has(perms, Permission.MANAGE_REQUESTS) || has(perms, Permission.REQUEST_VIEW)
    fun canRequest(perms: Long?, movie: Boolean) = has(perms, Permission.REQUEST) || has(perms, if (movie) Permission.REQUEST_MOVIE else Permission.REQUEST_TV)
}
