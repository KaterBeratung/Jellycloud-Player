package dev.jellycloud.player.playback;

/**
 * Herunterwischen schliesst den Player (Handy und Tablet; Apple-App 112.8, dort PlayerPullClose, wie im Player der TV-App von Apple). Der Player haengt
 * dabei am Finger: alles ueber dem schwarzen Grund geht eins zu eins mit, wird etwas kleiner, das Bild bekommt runde Ecken, die Bedienung blendet aus.
 * Losgelassen entscheidet die Bewegung: nach unten und weit oder schnell genug schliesst (das Fenster gleitet von dort hinaus), sonst federt er mit dem
 * Tempo des Fingers zurueck. Hier nur die Regeln (ohne Oberflaeche pruefbar, PullCloseTest); Masse in dp, Tempo in dp je Sekunde.
 */
final class PullClose {
    private PullClose() {}

    /** So weit muss der Finger mindestens gewandert sein, bevor der Wisch als solcher gilt (Tippen und Doppeltippen bleiben davor). */
    static final float MINIMUM_DISTANCE = 16f;
    /** Ab diesem Weg nach unten schliesst das Loslassen. */
    static final float DISTANCE = 110f;
    /** Oder ab diesem voraussichtlichen Endpunkt (ein kurzer, schneller Wisch). */
    static final float FLICK = 320f;
    /** Bewegt sich der Finger beim Loslassen schneller als so nach oben, hat man es sich anders ueberlegt. */
    static final float REVERSAL = -120f;
    /**
     * Voraussichtlicher Endpunkt = Weg + Tempo mal diese Zeit (s): der Auslauf eines Wischs bei Apple (Verzoegerung 0,998 je ms, wie beim Blaettern),
     * rund eine halbe Sekunde. SwiftUI rechnet den Endpunkt selbst; das hier ist die Naeherung dafuer.
     */
    static final float PROJECTION_S = 0.998f / (1f - 0.998f) / 1000f;
    /** Wahrgenommene Dauer der Feder zurueck (s), ohne Nachschwingen (interpolatingSpring(duration: 0.4, bounce: 0) bei Apple). */
    static final float SETTLE_S = 0.4f;

    /** Der Wisch beginnt als Herunterwischen: ueberwiegend senkrecht nach unten. Entschieden wird einmal, am Anfang. */
    static boolean begins(float dx, float dy) {
        return dy > 0f && dy > Math.abs(dx);
    }

    /** Das Loslassen schliesst: weit genug gezogen oder schnell genug nach unten gewischt, und nicht in der Bewegung zurueck nach oben. */
    static boolean closes(float travelled, float velocity) {
        if (travelled <= 0f || velocity <= REVERSAL) return false;
        return travelled >= DISTANCE || travelled + velocity * PROJECTION_S >= FLICK;
    }

    /** So klein wird der Player beim Ziehen (hoechstens um 18 %). */
    static float scale(float pull) {
        return 1f - Math.min(Math.max(pull, 0f), 500f) / 500f * 0.18f;
    }

    /** Rundung der Ecken des Bildes beim Ziehen. */
    static float cornerRadius(float pull) {
        return Math.min(Math.max(pull, 0f) / 4f, 22f);
    }

    /** Die Bedienung blendet auf den ersten 70 dp aus. */
    static float controlsOpacity(float pull) {
        return Math.max(0f, 1f - Math.max(pull, 0f) / 70f);
    }

    /** Tempo des Fingers als Anfangstempo der Feder zurueck in die Ruhelage, bezogen auf den Weg dorthin (je Sekunde). */
    static float springVelocity(float pull, float velocity) {
        if (pull <= 1f) return 0f;
        return Math.min(Math.max(-velocity / pull, -30f), 30f);
    }

    /**
     * Rest der Auslenkung t Sekunden nach dem Loslassen (1 = wo losgelassen, 0 = Ruhelage): kritisch gedaempfte Feder mit dem Anfangstempo
     * `springVelocity` (positiv = schon Richtung Ruhelage). Zieht der Finger beim Loslassen noch nach unten, geht es erst ein Stueck weiter.
     */
    static float settleRemaining(float t, float springVelocity) {
        if (t <= 0f) return 1f;
        double w = 2 * Math.PI / SETTLE_S;
        return (float) ((1 + (w - springVelocity) * t) * Math.exp(-w * t));
    }
}
