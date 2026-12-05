package dev.jellycloud.player.core

/**
 * Die Teile eines Films aus mehreren Dateien (Jellyfin: "Film - part1.mkv", "Film - cd2.mkv" ...), in ihrer Reihenfolge. Beim Server ist jeder Teil ein
 * eigener Eintrag mit eigener Laufzeit, eigener gemerkter Stelle und eigenem "Gesehen"; die Mediathek zeigt nur den ersten, und nur er nennt die Zahl der
 * Teile (PartCount). Reine Regeln fuer Detailseite und Wiedergabe. Vorlage: Jellycloud/Core/MovieParts.swift der Apple-App (Build 109, 109.7);
 * dieselben Regeln unter Windows: src/shared/movie-parts.js.
 */
class MovieParts private constructor(val parts: List<BaseItem>) {
    val count: Int get() = parts.size

    /** Laufzeit des ganzen Films in Sekunden; null, wenn sie fuer einen Teil fehlt (sonst stuende die eines Teils als die des Films da). */
    val totalSeconds: Double? = parts.map { seconds(it.runTimeTicks) }.let { all -> if (all.any { it == null }) null else all.sumOf { it ?: 0.0 } }

    /**
     * Der Teil, in dem "Abspielen" beginnt: der mit einer gemerkten Stelle (tragen mehrere eine, der zuletzt gespielte; ohne Datum der spaeteste); sonst
     * der erste noch nicht gesehene nach schon gesehenen; sonst der erste.
     */
    val resumeIndex: Int = run {
        val started = parts.indices.filter { resumeOf(parts[it]) != null }
        if (started.isNotEmpty()) {
            // ISO-Daten gleicher Form ordnen sich als Text wie als Zeit; bei gleichem Datum gilt der spaetere Teil
            fun date(i: Int) = parts[i].userData?.lastPlayedDate.orEmpty()
            started.reduce { best, i -> if (date(i) > date(best) || (date(i) == date(best) && i > best)) i else best }
        } else {
            val open = parts.indexOfFirst { it.userData?.played != true }
            if (open > 0) open else 0
        }
    }

    /** Die Teile, die nach einem Teil noch kommen: sie spielen danach von selbst weiter. */
    fun following(index: Int): List<BaseItem> = if (index in parts.indices) parts.drop(index + 1) else emptyList()

    /** Gueltiger Teil zu einer Wahl (keine oder ausserhalb: der Teil, in dem es weitergeht). */
    fun indexFor(chosen: Int?): Int = if (chosen != null && chosen in parts.indices) chosen else resumeIndex

    /** Index eines Eintrags unter den Teilen, -1 wenn er keiner ist. */
    fun indexOf(id: String): Int = parts.indexOfFirst { it.id == id }

    /** Restzeit ab einem Teil bis zum Ende des Films in Sekunden: der Rest dieses Teils und alle spaeteren; null, wenn eine Laufzeit fehlt. */
    fun remainingFrom(index: Int): Double? {
        val start = if (index in parts.indices) index else 0
        var sum = 0.0
        for (n in start until parts.size) {
            val s = seconds(parts[n].runTimeTicks) ?: return null
            sum += if (n == start) maxOf(0.0, s - (resumeOf(parts[n]) ?: 0.0)) else s
        }
        return sum
    }

    /** Angabe zu einem Teil (Menue "Teil" der Detailseite, Liste "Teile" im Player): Gesehen, sonst die Restzeit (ab einer Minute), sonst die Laufzeit. */
    fun detail(index: Int): String? {
        val p = parts.getOrNull(index) ?: return null
        if (p.userData?.played == true) return UiLanguage.text("Gesehen", "Watched")
        val run = p.runtimeSeconds ?: 0.0
        val rest = p.resumeSeconds?.let { run - it } ?: 0.0
        return if (rest >= 60) Format.timeLeft(Format.runtime(rest).orEmpty()) else Format.runtime(p.runtimeSeconds)
    }

    /** Dieselben Teile, einer zu Ende gesehen: am Ende eines Teils, bevor der Server es mit der Meldung bestaetigt. */
    fun markPlayed(id: String): MovieParts = MovieParts(parts.map { p ->
        if (p.id != id) p else p.withUserData((p.userData ?: UserData()).copy(played = true, playbackPositionTicks = 0, playedPercentage = null))
    })

    companion object {
        private fun seconds(ticks: Long?): Double? = ticks?.takeIf { it > 0 }?.let { it.toDouble() / Ticks.PER_SECOND }
        private fun resumeOf(item: BaseItem): Double? = seconds(item.userData?.playbackPositionTicks)

        /** Hat der Eintrag weitere Teile beim Server? Nur der erste Teil eines Films nennt ihre Zahl. */
        fun hasParts(item: BaseItem?): Boolean = item != null && item.isMovie && (item.partCount ?: 0) > 1

        /** Die Teile eines Films, der erste ist der Eintrag der Mediathek; null, wenn es keine weiteren gibt (ein gewoehnlicher Film). */
        fun create(first: BaseItem?, additional: List<BaseItem>?): MovieParts? {
            val more = additional.orEmpty().filter { it.id.isNotEmpty() }
            if (first == null || first.id.isEmpty() || more.isEmpty()) return null
            return MovieParts(listOf(first) + more)
        }
    }
}
