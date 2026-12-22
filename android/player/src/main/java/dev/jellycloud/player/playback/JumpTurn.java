package dev.jellycloud.player.playback;

/**
 * Drehung eines Sprungknopfs (-10 s, +10 s) wie in der Apple-App (Build 146.3) und unter Windows (src/player/player.js, jump): je Sprung dreht der
 * Pfeilkreis einmal in Pfeilrichtung, die Zahl bleibt stehen. Gezaehlt wird in ganzen Drehungen: ein zweiter Druck waehrend der Drehung haengt eine
 * weitere an, statt von vorn zu beginnen, und in Ruhe steht der Pfeil immer aufrecht. Sind die Animationen des Systems aus ("Animationen entfernen"),
 * dreht nichts; der Pfeil blendet dann nur kurz ab (DIM_ALPHA fuer DIM_MS), und next wird nicht gerufen.
 */
final class JumpTurn {
    /** Dauer einer Drehung. */
    static final long TURN_MS = 480;
    /** Ohne Animationen: so blass und so lange. */
    static final float DIM_ALPHA = 0.35f;
    static final long DIM_MS = 220;

    private int turns;

    /**
     * Ein Sprung: das neue Ziel der Drehung in Grad (positiv im Uhrzeigersinn, wie View.setRotation).
     * @param forward vor (im Uhrzeigersinn) oder zurueck (gegen ihn)
     */
    float next(boolean forward) {
        turns += forward ? 1 : -1;
        return turns * 360f;
    }
}
