package dev.jellycloud.player.core

import java.io.File

/**
 * Wiedergabe-Protokoll wie unter Windows (src/main/playback-log.js, seit 1.2.34): haelt fest, wie eine Wiedergabe verlaeuft und warum sie endet
 * (Plan, Spurwechsel, Rueckfall, naechste Folge, Ende mit Grund oder Fehler). Je Wiedergabe eine Datei `wiedergabe.log` im Ordner der App, die vorige
 * heisst danach `wiedergabe-vorher.log`; nichts geht an den Server oder ins Netz. Geschwaerzt: Adressen werden zu "<server>", Zugangsdaten zu "***";
 * Titel und Namen stehen nicht darin, nur Art und Laufzeit des Eintrags. Ein Schreibfehler stoert die Wiedergabe nie.
 *
 * Aufbewahrung (seit 1.2.45, wie LogRetention der Apple-App, Build 111): Protokolle, die laenger als die gewaehlte Frist (`days`, 1, 7, 14 oder 30
 * Tage) nicht mehr geschrieben wurden, fallen beim Start der App, vor jeder Wiedergabe, beim Oeffnen der Info-Seite und beim Aendern der Frist weg.
 */
class PlaybackLog(
    private val dir: File?,
    private val now: () -> Long = System::currentTimeMillis,
    private val days: () -> Int = { AppPrefs.LOG_RETENTION_STANDARD },
) {
    val file: File? = dir?.let { File(it, "wiedergabe.log") }
    private var t0 = 0L

    /** Loescht Protokolle, die laenger als `days` Tage nicht mehr geschrieben wurden; die laufende Wiedergabe bleibt, ebenso Protokolle aus der Zukunft. */
    fun prune(days: Int = this.days()) {
        val d = dir ?: return
        val cutoff = now() - AppPrefs.logRetentionDays(days) * 86_400_000L
        for (name in FILES) {
            val f = File(d, name)
            if (t0 != 0L && f == file) continue
            try {
                val modified = f.lastModified() // 0, wenn die Datei fehlt
                if (modified in 1 until cutoff) f.delete()
            } catch (_: Exception) {
            }
        }
    }

    fun begin(fields: String) {
        val f = file ?: return
        t0 = 0
        prune()
        try {
            dir!!.mkdirs()
            if (f.exists()) {
                val before = File(dir, "wiedergabe-vorher.log")
                before.delete()
                f.renameTo(before)
            }
            t0 = now()
            f.writeText("Jellycloud (Android), Wiedergabe-Protokoll, begonnen ${Dates.isoUtc(t0)}\n")
            note("start", fields)
        } catch (_: Exception) {
            t0 = 0
        }
    }

    /** Ein Ereignis mit der Zeit seit dem Beginn (Sekunden). */
    fun note(event: String, fields: String = "") {
        val f = file ?: return
        if (t0 == 0L) return
        val t = "%7.1f".format(java.util.Locale.ROOT, (now() - t0) / 1000.0)
        try { f.appendText("${t}s $event${if (fields.isEmpty()) "" else " " + redact(fields)}\n") } catch (_: Exception) { }
    }

    companion object {
        private val FILES = listOf("wiedergabe.log", "wiedergabe-vorher.log")

        /** Adressen und Zugangsdaten aus einem Text entfernen. */
        fun redact(text: String): String = text
            .replace(Regex("([?&](?:api_?key|x-emby-token|access_?token|token)=)[^&\\s\"']+", RegexOption.IGNORE_CASE), "$1***")
            .replace(Regex("(Token=\\\\?\")[^\"\\\\]+", RegexOption.IGNORE_CASE), "$1***")
            .replace(Regex("\\b[a-z][a-z0-9+.-]*://[^\\s\"'/?#]+", RegexOption.IGNORE_CASE), "<server>")
    }
}
