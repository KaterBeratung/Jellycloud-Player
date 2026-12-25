package dev.jellycloud.player.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Wiedergabe-Protokoll wie unter Windows (src/main/playback-log.js, seit 1.2.34): haelt fest, wie eine Wiedergabe verlaeuft und warum sie endet
 * (Plan, Spurwechsel, Rueckfall, naechste Folge, Ende mit Grund oder Fehler). Je Wiedergabe eine Datei `wiedergabe.log` im Ordner der App, die vorige
 * heisst danach `wiedergabe-vorher.log`; nichts geht an den Server oder ins Netz. Geschwaerzt: Adressen werden zu "<server>", auch der blosse Name des
 * Servers und IP-Adressen in Fehlermeldungen, Zugangsdaten zu "***"; Titel und Namen stehen nicht darin, nur Art und Laufzeit des Eintrags. Ein
 * Schreibfehler stoert die Wiedergabe nie.
 *
 * Aufbewahrung (seit 1.2.45, wie LogRetention der Apple-App, Build 111): Protokolle, die laenger als die gewaehlte Frist (`days`, 1, 7, 14 oder 30
 * Tage) nicht mehr geschrieben wurden, fallen beim Start der App, vor jeder Wiedergabe, beim Oeffnen der Info-Seite und beim Aendern der Frist weg.
 *
 * Geschrieben wird der Reihe nach auf einem eigenen Faden (wie `ConnectionLog`): Dateiarbeit gehoert nicht auf den Hauptfaden.
 */
class PlaybackLog(
    private val dir: File?,
    private val now: () -> Long = System::currentTimeMillis,
    private val days: () -> Int = { AppPrefs.LOG_RETENTION_STANDARD },
    private val server: () -> String? = { null },
) {
    val file: File? = dir?.let { File(it, FILE) }
    /** Namen des Servers seit dem Start der App (nur auf dem Faden des Schreibens): nach dem Wechsel der Adresse nennt eine Meldung womoeglich noch die erste. */
    private val hosts = mutableSetOf<String>()
    private val io: ExecutorService by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "jc-wiedergabe").apply { isDaemon = true } } }
    /** Beginn der protokollierten Wiedergabe; 0: noch keine seit dem Start der App. */
    private var t0 = 0L

    /** Loescht Protokolle, die laenger als `days` Tage nicht mehr geschrieben wurden; die laufende Wiedergabe bleibt, ebenso Protokolle aus der Zukunft. */
    fun prune(days: Int = this.days()) {
        val d = dir ?: return
        val cutoff = now() - AppPrefs.logRetentionDays(days) * 86_400_000L
        val names = if (t0 != 0L) listOf(PREVIOUS) else listOf(FILE, PREVIOUS)
        write {
            for (name in names) {
                val f = File(d, name)
                if (f.lastModified() in 1 until cutoff) f.delete() // 0, wenn die Datei fehlt
            }
        }
    }

    fun begin(fields: String) {
        val f = file ?: return
        t0 = 0
        prune()
        t0 = now()
        val head = "Jellycloud (Android), Wiedergabe-Protokoll, begonnen ${Dates.isoUtc(t0)}\n"
        write {
            dir!!.mkdirs()
            if (f.exists()) {
                val before = File(dir, PREVIOUS)
                before.delete()
                f.renameTo(before)
            }
            f.writeText(head)
        }
        note("start", fields)
    }

    /** Ein Ereignis mit der Zeit seit dem Beginn (Sekunden), der des Aufrufs. */
    fun note(event: String, fields: String = "") {
        val f = file ?: return
        if (t0 == 0L) return
        val t = "%7.1f".format(java.util.Locale.ROOT, (now() - t0) / 1000.0)
        val host = server()?.toHttpUrlOrNull()?.host
        write {
            host?.let(hosts::add)
            f.appendText("${t}s $event${if (fields.isEmpty()) "" else " " + redact(fields, hosts)}\n")
        }
    }

    private fun write(work: () -> Unit) = io.execute { try { work() } catch (_: Exception) { } }

    /** Wartet, bis alles bisher Aufgetragene geschrieben ist (Teilen des Protokolls, Tests). */
    fun flush() {
        if (file == null) return
        try { io.submit { }.get() } catch (_: Exception) { }
    }

    companion object {
        private const val FILE = "wiedergabe.log"
        private const val PREVIOUS = "wiedergabe-vorher.log"

        private const val PORT = "(?::\\d{1,5})?"
        private val IP_ADDRESS = Regex("(?<![\\w.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\w.])$PORT" +
            "|\\[?\\b[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*(?:(?::[0-9a-f]{1,4}){7}|::[0-9a-f:]*)\\]?$PORT", RegexOption.IGNORE_CASE)

        /** Adressen und Zugangsdaten aus einem Text entfernen. `hosts`: Namen des Servers, so stehen sie auch ohne "https://" da ("Unable to resolve host ..."). */
        fun redact(text: String, hosts: Collection<String> = emptyList()): String = hosts.fold(text
            .replace(Regex("([?&](?:api_?key|x-emby-token|access_?token|token)=)[^&\\s\"']+", RegexOption.IGNORE_CASE), "$1***")
            .replace(Regex("(Token=\\\\?\")[^\"\\\\]+", RegexOption.IGNORE_CASE), "$1***")
            .replace(Regex("\\b[a-z][a-z0-9+.-]*://[^\\s\"'/?#]+", RegexOption.IGNORE_CASE), "<server>")
            .replace(IP_ADDRESS, "<server>")) { out, host ->
            out.replace(Regex("(?<![\\w.<-])${Regex.escape(host)}(?![\\w>-])$PORT", RegexOption.IGNORE_CASE), "<server>")
        }
    }
}
