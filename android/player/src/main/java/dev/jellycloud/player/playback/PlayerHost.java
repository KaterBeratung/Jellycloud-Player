package dev.jellycloud.player.playback;

/**
 * Die Huelle des Players: plant die Wiedergabe beim Server und erfaehrt das Ende. In der Capacitor-App das Plugin (JellycloudPlayerPlugin), in der
 * nativen App die Wiedergabe-Steuerung in Kotlin. Anmelden mit PlayerActivity.setHost; alle Aufrufe kommen auf dem Hauptfaden.
 */
public interface PlayerHost {
    /**
     * Der Player braucht einen Plan und wartet mit dem Ladekreis: "start" (ohne Plan geoeffnet), "next" (naechste Folge), "switch" (andere Spur bei HLS)
     * oder "transcode" (Rueckfall). Die Antwort kommt spaeter mit PlayerActivity.load oder, ohne Plan, mit closeFromHost.
     *
     * @return false, wenn die Huelle gerade keinen Plan liefern kann; der Player schliesst dann.
     */
    boolean request(String kind, long positionMs, int audioIndex, int subtitleIndex);

    /** Der Player ist zu (Fehlertext und errorKind nur nach einem Fehler, sonst null). */
    void finished(long positionMs, long durationMs, boolean ended, String error, String errorKind);
}
