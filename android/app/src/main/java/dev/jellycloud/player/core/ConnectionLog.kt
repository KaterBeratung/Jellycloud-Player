package dev.jellycloud.player.core

import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Verbindungsprotokoll (Apple Build 115.9, Entscheidung E4 des Plans; wie src/main/connection-log.js der Windows-App): jeder Versuch der
 * Adresspruefung mit Adresse und Grund und jeder Wechsel zwischen den beiden Adressen eines Profils, je Zeile mit Zeitstempel. Anders als das
 * Wiedergabe-Protokoll nennt es Adressen (darum geht es), nie Zugangsdaten (`JellyfinClient.traced`). Datei `verbindung.log` im Ordner der
 * Protokolle; ab `MAX_BYTES` beginnt eine neue, die vorige heisst `verbindung-vorher.log`. Aufbewahrung wie beim Wiedergabe-Protokoll.
 *
 * Geschrieben wird der Reihe nach auf einem eigenen Faden: die Pruefung laeuft auf dem Hauptfaden, Dateiarbeit gehoert nicht dorthin. Ein
 * Schreibfehler aendert an der Verbindung nichts.
 */
class ConnectionLog(
    private val dir: File?,
    private val now: () -> Long = System::currentTimeMillis,
    private val days: () -> Int = { AppPrefs.LOG_RETENTION_STANDARD },
) {
    val file: File? = dir?.let { File(it, FILE) }
    private val io: ExecutorService by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "jc-verbindung").apply { isDaemon = true } } }

    /** Eine Zeile; der Zeitstempel ist der des Aufrufs, nicht der des Schreibens. */
    fun note(text: String) {
        val f = file ?: return
        val line = "${Dates.isoUtc(now())} ${text.replace('\n', ' ').replace('\r', ' ')}\n"
        io.execute {
            try {
                dir!!.mkdirs()
                if (f.length() >= MAX_BYTES) {
                    val before = File(dir, PREVIOUS)
                    before.delete()
                    f.renameTo(before)
                }
                f.appendText(line)
            } catch (_: Exception) {
            }
        }
    }

    /** Loescht Protokolle, die laenger als `days` Tage nicht mehr geschrieben wurden (in der Reihe der Schreibvorgaenge). */
    fun prune(days: Int = this.days()) {
        val d = dir ?: return
        val cutoff = now() - AppPrefs.logRetentionDays(days) * 86_400_000L
        io.execute {
            for (name in listOf(FILE, PREVIOUS)) {
                try {
                    val modified = File(d, name).lastModified() // 0, wenn die Datei fehlt
                    if (modified in 1 until cutoff) File(d, name).delete()
                } catch (_: Exception) {
                }
            }
        }
    }

    /** Wartet, bis alles bisher Aufgetragene geschrieben ist (Teilen des Protokolls, Tests). */
    fun flush() {
        if (file == null) return
        try { io.submit { }.get() } catch (_: Exception) { }
    }

    companion object {
        const val FILE = "verbindung.log"
        const val PREVIOUS = "verbindung-vorher.log"
        const val MAX_BYTES = 256 * 1024L
    }
}
