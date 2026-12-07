package dev.jellycloud.player.core

// Kurzbefehle am App-Symbol (Plan-Apple-B115 N5; Vorlage Apple Build 115.1: Core/QuickActions.swift, Wunsch des Nutzers vom 3.12.2026: "Weiterschauen,
// Suche, Anfragen", Weiterschauen "mit titel"). Hier steht, welche Eintraege in welchem Zustand am Symbol stehen, was in ihnen steht und ob ihr Antippen
// etwas tut, ohne Abhaengigkeit vom System; Anmelden beim System: `app/AppShortcuts.kt`, Empfang: `app/QuickActionActivity.kt`. Nur Handy und Tablet
// (Android TV kennt keine Kurzbefehle am App-Symbol).

object QuickActions {
    /** Ein Kurzbefehl; `id` ist die Kennung beim System und die Aktion des Intents, den es beim Antippen schickt (dieselbe wie in der Apple-App). */
    enum class Action(val id: String) {
        /** Den zuletzt angefangenen Titel weiterschauen (`resumeCandidate`). */
        RESUME("dev.jellycloud.player.quick.resume"),
        /** Den Reiter "Suche" mit offener Tastatur oeffnen. */
        SEARCH("dev.jellycloud.player.quick.search"),
        /** Den Reiter "Anfragen" oeffnen (nur mit Seerr). */
        REQUESTS("dev.jellycloud.player.quick.requests");

        companion object {
            fun of(id: String?): Action? = entries.firstOrNull { it.id == id }
        }
    }

    /** Was der Intent eines Eintrags mitbringt: Kennung des Titels und ein Kennwert des Profils. Keine Adresse, kein Benutzer, keine Sitzung. */
    const val KEY_ITEM = "jc.item"
    const val KEY_PROFILE = "jc.profile"

    /** Ein Eintrag am App-Symbol: die zweite Angabe (nur Weiterschauen: der Titel) und was der Intent mitbringt. */
    data class Entry(val action: Action, val subtitle: String?, val itemId: String?, val profileKey: String?)

    /** Was das Antippen eines Kurzbefehls meldet. */
    class Target private constructor(val action: Action, val itemId: String?, private val profileKey: String?) {
        /**
         * Gehoert der Eintrag zum aktiven Profil? "Weiterschauen" nennt einen Titel eines bestimmten Profils: nur dort spielt er (kein Profilwechsel von
         * selbst, nichts aus einem anderen Profil). Suche und Anfragen gehoeren keinem Profil.
         */
        fun belongs(activeProfile: String?): Boolean {
            if (action != Action.RESUME) return true
            return activeProfile != null && profileKey != null && profileKey(activeProfile) == profileKey
        }

        override fun equals(other: Any?) = other is Target && other.action == action && other.itemId == itemId && other.profileKey == profileKey
        override fun hashCode() = (action.hashCode() * 31 + itemId.hashCode()) * 31 + profileKey.hashCode()

        companion object {
            /** Aus dem, was das System zurueckgibt; null bei einer unbekannten Aktion oder einem "Weiterschauen" ohne Titel oder Profil. */
            fun of(type: String?, item: String?, profile: String?): Target? {
                val action = Action.of(type) ?: return null
                if (action != Action.RESUME) return Target(action, null, null)
                if (item.isNullOrEmpty() || profile.isNullOrEmpty()) return null
                return Target(action, item, profile)
            }
        }
    }

    /**
     * Kennwert eines Profils: derselbe wie in den Mitteilungen des Systems (laesst das Profil wiedererkennen, ohne Server oder Benutzer zu nennen; das
     * System bewahrt Kurzbefehle ueber das Ende der App hinaus auf).
     */
    fun profileKey(profile: String): String = Notifications.profileKey(profile)

    private val PLAYABLE = setOf("Movie", "Episode", "Video", "MusicVideo")

    /**
     * Der Titel fuer "Weiterschauen": der erste der Reihe "Weiterschauen" der Startseite (der Server ordnet sie nach dem letzten Abspielen), ohne
     * angefangenen Titel die erste Folge aus "Als Nächstes". Nur, was sich abspielen laesst: keine Serien, Staffeln oder Sammlungen.
     */
    fun resumeCandidate(continueWatching: List<BaseItem>, nextUp: List<BaseItem>): BaseItem? =
        continueWatching.firstOrNull { it.type in PLAYABLE } ?: nextUp.firstOrNull { it.type in PLAYABLE }

    /** Zweite Angabe von "Weiterschauen": bei Filmen der Titel, bei Folgen Serie, Staffel und Folge ("Harbor Lights · S1 · E2"). */
    fun subtitle(item: BaseItem): String {
        val series = item.seriesName
        if (!item.isEpisode || series.isNullOrEmpty()) return item.name.orEmpty()
        return listOf(series, Format.episodeNumbers(item)).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /**
     * Die Eintraege am App-Symbol in der Reihenfolge des Wunsches (Weiterschauen, Suche, Anfragen). Ohne Anmeldung keiner; "Weiterschauen" nur mit einem
     * Titel des aktiven Profils (`resumeProfile`: fuer welches Profil er gelesen wurde), "Anfragen" nur mit Seerr.
     */
    fun entries(signedIn: Boolean, profile: String?, resume: BaseItem?, resumeProfile: String?, seerrConnected: Boolean): List<Entry> {
        if (!signedIn || profile.isNullOrEmpty()) return emptyList()
        val out = mutableListOf<Entry>()
        if (resume != null && resumeProfile == profile) out += Entry(Action.RESUME, subtitle(resume), resume.id, profileKey(profile))
        out += Entry(Action.SEARCH, null, null, null)
        if (seerrConnected) out += Entry(Action.REQUESTS, null, null, null)
        return out
    }

    /**
     * Tut das Antippen etwas? Nur angemeldet; "Weiterschauen" nur im Profil, zu dem der Titel gehoert. Laeuft der Player, bleibt es dabei (eine laufende
     * Wiedergabe wird nicht unterbrochen, und nichts oeffnet sich unsichtbar darunter).
     */
    fun runs(target: Target, signedIn: Boolean, activeProfile: String?, covered: Boolean): Boolean =
        signedIn && !covered && target.belongs(activeProfile)
}
