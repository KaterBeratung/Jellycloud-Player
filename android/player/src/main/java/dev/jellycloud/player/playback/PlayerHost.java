package dev.jellycloud.player.playback;

/**
 * Die Huelle des Players: plant die Wiedergabe beim Server und erfaehrt das Ende. In der Capacitor-App das Plugin (JellycloudPlayerPlugin), in der
 * nativen App die Wiedergabe-Steuerung in Kotlin. Anmelden mit PlayerActivity.setHost; alle Aufrufe kommen auf dem Hauptfaden.
 */
public interface PlayerHost {
    /**
     * Der Player braucht einen Plan und wartet mit dem Ladekreis (nach dem Countdown mit der Seite "Naechste Folge"): "start" (ohne Plan geoeffnet), "next"
     * (naechste Folge), "switch" (andere Spur: bei HLS jede, sonst eine, die nur der Server liefern kann) oder "transcode" (Rueckfall). Die Antwort kommt
     * spaeter mit PlayerActivity.load; ohne Plan mit keepPlaying (es laeuft weiter, was lief) oder closeFromHost.
     *
     * @return false, wenn die Huelle gerade keinen Plan liefern kann; der Player schliesst dann.
     */
    boolean request(String kind, long positionMs, int audioIndex, int subtitleIndex);

    /**
     * Ein anderer Eintrag bzw. eine andere Datei derselben Wiedergabe (Film aus mehreren Teilen und Fassungen, Apple-App 112.35/112.37): "part" (gewaehlter
     * Teil, von Anfang an), "nextPart" (Ende eines Teils: der naechste, der alte gilt als gesehen) oder "version" (andere Fassung an derselben Stelle, mit
     * denselben Spuren, soweit ihre Datei sie hat). Antwort wie bei request.
     *
     * @return false, wenn die Huelle das nicht kann (so die Capacitor-App, sie schickt weder Teile noch Fassungen); der Player schliesst dann.
     */
    default boolean requestItem(String kind, String id, long positionMs) {
        return false;
    }

    /**
     * Andere Qualitaet fuer diese Wiedergabe (Menue "Qualitaet & Bildformat", Apple-App 122.1): eine neue Obergrenze der Datenrate in Mbit/s, 0 =
     * Automatisch. Sie spielt an derselben Stelle und mit den Spuren weiter, die gerade laufen (audioIndex, subtitleIndex wie bei request; -1 = kein
     * Untertitel), und gilt bis zum Ende der Wiedergabe, auch fuer folgende Folgen. Antwort wie bei request.
     *
     * @return false, wenn die Huelle das nicht kann (so die Capacitor-App, sie schickt keine Qualitaetsstufen); der Player schliesst dann.
     */
    default boolean requestQuality(int mbps, long positionMs, int audioIndex, int subtitleIndex) {
        return false;
    }

    /**
     * Im Menue gewaehlt, ohne dass der Player dafuer einen Plan braucht: eine Spur der Datei (Direct Play), Untertitel aus oder die Spur, die ohnehin laeuft.
     * Die Wahl gilt ab jetzt auch fuer die naechste Folge, den naechsten Teil und eine andere Fassung.
     *
     * @param streamIndex Nummer der Spur bei Jellyfin, -1 = Untertitel aus
     */
    default void picked(boolean audio, int streamIndex) {}

    /**
     * Bild fuer „Laeuft gerade“ des Systems zu diesem Eintrag (Apple: NowPlayingArtwork, Build 105): das Logo mittig auf einem schwarzen Quadrat, ohne
     * Logo das Plakat. Die Antwort kommt spaeter auf dem Hauptfaden, mit null, wenn es keins gibt; der Player nimmt sie nur fuer den Eintrag, der dann noch
     * spielt. Ohne diese Methode (Capacitor-App) zeigt das System nur Titel und Stelle.
     */
    default void artwork(String itemId, java.util.function.Consumer<android.graphics.Bitmap> done) {
        done.accept(null);
    }

    /**
     * Gleich geht die letzte Meldung zu diesem Eintrag (report: Koerper fuer /Sessions/Playing/Stopped) an den Server. Wer sie nachholen will, wenn sie nicht
     * ankommt, gibt einen Empfaenger fuer den Status der Antwort zurueck (0: keine); er kommt spaeter auf dem Hauptfaden, auch wenn der Player schon zu ist.
     */
    default java.util.function.IntConsumer stopReport(String itemId, String report) {
        return null;
    }

    /**
     * Uebertragen auf ein anderes Geraet (Google Cast); der Player fragt bei jeder Aenderung neu (PlayerActivity.castChanged).
     *
     * @return null, wenn die Huelle keine Uebertragung anbietet (so die Capacitor-App): dann gibt es kein Symbol.
     */
    default CastView castView() {
        return null;
    }

    /** Die Geraeteliste ist offen bzw. wieder zu: gesucht wird nur dazwischen. */
    default void castList(boolean open) {}

    /** Ein Geraet aus der Liste gewaehlt; das, mit dem gerade verbunden wird, noch einmal: abbrechen. Steht die Verbindung, schliesst die Huelle den Player. */
    default void castPick(String id) {}

    /** Antwort auf CastView.question; auch, wer das Menue schliesst, ohne zu waehlen, sagt nein. */
    default void castAnswer(boolean yes) {}

    /** Der Player ist zu (Fehlertext und errorKind nur nach einem Fehler, sonst null). */
    void finished(long positionMs, long durationMs, boolean ended, String error, String errorKind);
}
