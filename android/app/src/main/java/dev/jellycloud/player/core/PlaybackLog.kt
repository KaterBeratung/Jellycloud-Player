package dev.jellycloud.player.core

import java.io.File
import java.time.Instant

/**
 * Wiedergabe-Protokoll wie unter Windows (src/main/playback-log.js, seit 1.2.34): haelt fest, wie eine Wiedergabe verlaeuft und warum sie endet
 * (Plan, Spurwechsel, Rueckfall, naechste Folge, Ende mit Grund oder Fehler). Je Wiedergabe eine Datei `wiedergabe.log` im Ordner der App, die vorige
 * heisst danach `wiedergabe-vorher.log`; nichts geht an den Server oder ins Netz. Geschwaerzt: Adressen werden zu "<server>", Zugangsdaten zu "***";
 * Titel und Namen stehen nicht darin, nur Art und Laufzeit des Eintrags. Ein Schreibfehler stoert die Wiedergabe nie.
 */
class PlaybackLog(private val dir: File?, private val now: () -> Long = System::currentTimeMillis) {
    val file: File? = dir?.let { File(it, "wiedergabe.log") }
    private var t0 = 0L

    fun begin(fields: String) {
        val f = file ?: return
        try {
            dir!!.mkdirs()
            if (f.exists()) {
                val before = File(dir, "wiedergabe-vorher.log")
                before.delete()
                f.renameTo(before)
            }
            t0 = now()
            f.writeText("Jellycloud (Android), Wiedergabe-Protokoll, begonnen ${Instant.ofEpochMilli(t0)}\n")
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
        /** Adressen und Zugangsdaten aus einem Text entfernen. */
        fun redact(text: String): String = text
            .replace(Regex("([?&](?:api_?key|x-emby-token|access_?token|token)=)[^&\\s\"']+", RegexOption.IGNORE_CASE), "$1***")
            .replace(Regex("(Token=\\\\?\")[^\"\\\\]+", RegexOption.IGNORE_CASE), "$1***")
            .replace(Regex("\\b[a-z][a-z0-9+.-]*://[^\\s\"'/?#]+", RegexOption.IGNORE_CASE), "<server>")
    }
}
