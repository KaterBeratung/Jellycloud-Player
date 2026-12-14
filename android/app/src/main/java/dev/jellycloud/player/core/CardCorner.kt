package dev.jellycloud.player.core

/**
 * Was oben rechts auf dem Bild einer Karte steht (Apple 119.22, `CardCorner` in Design/CardRing.swift): gesehen der Haken; bei Serien, Staffeln und
 * Sammlungen die Zahl der ungesehenen Folgen bzw. Titel; auf Plakaten eines angefangenen Titels der Ring mit dem Fortschritt; sonst nichts. Nie Haken und
 * Ring zugleich. Den Ring bekommen nur Stellen ohne Balken (Plakate, Top 10) und nur Titel ohne Folgen: Serien, Staffeln, Sammlungen und Folgen nicht.
 * Der Fortschritt kommt wie beim Balken der breiten Karte aus `playedPercentage`, ueber 0 und unter 100.
 */
sealed interface CardCorner {
    data object Played : CardCorner
    data class Unplayed(val count: Int) : CardCorner
    /** Fortschritt in Prozent (0 bis 100, ohne die Grenzen). */
    data class Progress(val percent: Double) : CardCorner
    data object Empty : CardCorner

    companion object {
        /** ring: die Stelle hat keinen Balken (Plakat, Top 10) und zeigt einen angefangenen Titel als Ring. */
        fun of(item: BaseItem, ring: Boolean): CardCorner {
            if (item.userData?.played == true) return Played
            if (item.groupsChildren) return item.userData?.unplayedItemCount?.takeIf { it > 0 }?.let(::Unplayed) ?: Empty
            if (ring && !item.isEpisode) startedPercent(item)?.let { return Progress(it) }
            return Empty
        }

        /** Fortschritt eines angefangenen Titels, Quelle und Schwelle von Balken und Ring: ueber 0 und unter 100 Prozent. */
        fun startedPercent(item: BaseItem): Double? = item.userData?.playedPercentage?.takeIf { it > 0 && it < 100 }

        /** Die Zahl, die die Bedienungshilfen zum Fortschritt nennen ("45 Prozent gesehen"): ganze Prozent, mindestens 1. */
        fun spokenPercent(percent: Double): Int = maxOf(1, kotlin.math.floor(percent).toInt())
    }
}
