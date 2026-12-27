package dev.jellycloud.player.core

/**
 * Die Kapseln ueber der Reiterleiste (Apple `BottomCapsule`), in der Reihenfolge ihres Vorrangs: an ihrer Stelle steht immer nur eine. Ein kurzer Hinweis geht
 * vor und nach rund vier Sekunden wieder; die uebrigen stehen, solange ihr Anlass gilt, und kommen danach zurueck.
 */
enum class BottomCapsule {
    /** Kurze Hinweise: Grund eines vergeblichen "Erneut versuchen", "Verbunden über …", "Neu: …". */
    RETRY, ADDRESS, NEWS,
    /** Die Uebertragung auf ein Geraet mit Google Cast: von hier gestartet, geht sie der Wiedergabe auf anderen Geraeten vor. */
    CAST,
    /** "Läuft auf …" mit "Hier fortsetzen" und Pause. */
    HANDOFF,
    /** "Filter und Sortierung merken?" */
    QUESTION,
    /** "Filter zurücksetzen". */
    RESET;

    val brief: Boolean get() = this <= NEWS

    companion object {
        /** Welche an der Reihe ist, wenn fuer `due` je ein Anlass da ist; `standing`: ohne die kurzen Hinweise (sie bestimmt den Platz am Ende der Listen). */
        fun first(due: Set<BottomCapsule>, standing: Boolean = false): BottomCapsule? = due.filter { !standing || !it.brief }.minOrNull()
    }
}
