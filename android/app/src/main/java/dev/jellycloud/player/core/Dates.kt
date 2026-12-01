package dev.jellycloud.player.core

import java.util.Locale
import java.util.TimeZone

// Tage und Zeitangaben ohne java.time: die App laeuft ab Android 7 (minSdk 24, Entscheidung A15), java.time gibt es erst ab Android 8 (ohne
// Desugaring stuerzte jede Stelle damit auf Android 7 ab). Reine Rechnung im gregorianischen Kalender (auch vor 1582 fortgeschrieben, wie java.time);
// Zeitzonen ueber java.util.TimeZone (Sommerzeit inklusive). Monatsnamen fest wie die Oberflaeche (Deutsch, Englisch).

object Dates {
    private const val DAY_MS = 86_400_000L
    private val DE_MONTHS = listOf("Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember")
    private val EN_MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    /** Ein Kalendertag ohne Zeitzone; nur gueltige Tage lassen sich anlegen (`of`). */
    class Day private constructor(val year: Int, val month: Int, val day: Int) : Comparable<Day> {
        /** "1980-04-07" wie LocalDate. */
        override fun toString(): String = "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
        override fun equals(other: Any?) = other is Day && other.year == year && other.month == month && other.day == day
        override fun hashCode() = (year * 13 + month) * 32 + day
        override fun compareTo(other: Day): Int = compareValuesBy(this, other, { it.year }, { it.month }, { it.day })

        companion object {
            fun of(year: Int, month: Int, day: Int): Day? =
                if (month in 1..12 && day in 1..daysIn(year, month)) Day(year, month, day) else null

            /** "1980-04-07" (auch am Anfang eines laengeren Textes nicht: genau dieses Format). */
            fun parse(text: String?): Day? {
                val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").find(text.orEmpty().trim()) ?: return null
                return of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }

            /** Der Tag eines Zeitpunkts in einer Zeitzone. */
            fun ofEpochMillis(ms: Long, zone: TimeZone = TimeZone.getDefault()): Day = civil(Math.floorDiv(ms + zone.getOffset(ms), DAY_MS))

            fun today(zone: TimeZone = TimeZone.getDefault()): Day = ofEpochMillis(System.currentTimeMillis(), zone)
        }
    }

    private fun leap(y: Int) = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0
    private fun daysIn(y: Int, m: Int) = when (m) { 2 -> if (leap(y)) 29 else 28; 4, 6, 9, 11 -> 30; else -> 31 }

    /** Tage seit 1970-01-01 (days_from_civil nach H. Hinnant). */
    fun epochDay(y: Int, m: Int, d: Int): Long {
        val yy = (if (m <= 2) y - 1 else y).toLong()
        val era = Math.floorDiv(yy, 400L)
        val yoe = yy - era * 400
        val mp = (m + 9) % 12
        val doy = (153L * mp + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    private fun civil(days: Long): Day {
        val z = days + 719_468
        val era = Math.floorDiv(z, 146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val y = (yoe + era * 400 + if (m <= 2) 1 else 0).toInt()
        return Day.of(y, m, d)!!
    }

    private val ISO = Regex("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d{1,9}))?)?(Z|[+-]\\d{2}:?\\d{2})?$")

    /**
     * Zeitangabe nach ISO 8601 ("2026-11-14T20:45:04.425658Z", "...+01:00", "...+0100"; ohne Zone gilt UTC) in Millisekunden; Bruchteile beliebiger
     * Laenge (auf Millisekunden gekuerzt). null, wenn unlesbar oder kein gueltiger Tag.
     */
    fun parseIso(text: String?): Long? {
        val m = ISO.find(text?.trim() ?: return null) ?: return null
        val g = m.groupValues
        val day = Day.of(g[1].toInt(), g[2].toInt(), g[3].toInt()) ?: return null
        val h = g[4].toInt(); val mi = g[5].toInt(); val s = g[6].ifEmpty { "0" }.toInt()
        if (h > 23 || mi > 59 || s > 59) return null
        val ms = g[7].takeIf { it.isNotEmpty() }?.padEnd(3, '0')?.take(3)?.toInt() ?: 0
        val zone = g[8]
        val offsetMin = if (zone.isEmpty() || zone == "Z") 0 else {
            val digits = zone.drop(1).replace(":", "")
            val hh = digits.take(2).toInt(); val mm = digits.drop(2).toInt()
            if (hh > 18 || mm > 59) return null
            (hh * 60 + mm) * (if (zone[0] == '-') -1 else 1)
        }
        return epochDay(day.year, day.month, day.day) * DAY_MS + h * 3_600_000L + mi * 60_000L + s * 1000L + ms - offsetMin * 60_000L
    }

    /** "2026-12-01T10:00:00.123Z" (Protokoll). */
    fun isoUtc(ms: Long): String {
        val d = Day.ofEpochMillis(ms, TimeZone.getTimeZone("UTC"))
        val t = Math.floorMod(ms, DAY_MS)
        fun two(n: Long) = n.toString().padStart(2, '0')
        return "${d}T${two(t / 3_600_000)}:${two(t / 60_000 % 60)}:${two(t / 1000 % 60)}.${(t % 1000).toString().padStart(3, '0')}Z"
    }

    /** "7. April 1918" bzw. englisch "April 7, 1918" (wie DateTimeFormatter "d. MMMM yyyy" / "MMMM d, yyyy"). */
    fun format(d: Day, english: Boolean = false): String {
        val year = d.year.toString().padStart(4, '0')
        return if (english) "${EN_MONTHS[d.month - 1]} ${d.day}, $year" else "${d.day}. ${DE_MONTHS[d.month - 1]} $year"
    }

    fun english(lang: String?): Boolean = lang.orEmpty().take(2).lowercase(Locale.ROOT) == "en"
}
