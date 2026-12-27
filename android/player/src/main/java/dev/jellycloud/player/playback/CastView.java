package dev.jellycloud.player.playback;

/** Was der Player von der Uebertragung auf ein anderes Geraet zeigt (PlayerHost.castView), mit fertigen Texten: das Symbol und die Geraeteliste. */
public final class CastView {
    /** Phasen des Symbols: Umriss, laufende Wellen, gefuellt. */
    public static final int OFF = 0;
    public static final int CONNECTING = 1;
    public static final int CONNECTED = 2;

    final int phase;
    /** Beschriftung des Symbols fuer die Bedienungshilfen. */
    final String label;
    final String title;
    /** Zeile unter der Ueberschrift, solange kein Geraet da ist; sonst null. */
    final String note;
    /** Kennungen der Eintraege; eine leere sucht noch einmal. */
    final String[] ids;
    final String[] names;
    final String[] details;
    final int checked;
    /** Eine Frage der Uebertragung, ihre Ueberschrift und ihre Antworten, zuerst "ja" (PlayerHost.castAnswer); null: keine. */
    String question;
    String questionTitle;
    String[] answers;

    public CastView(int phase, String label, String title, String note, String[] ids, String[] names, String[] details, int checked) {
        this.phase = phase;
        this.label = label;
        this.title = title;
        this.note = note;
        this.ids = ids;
        this.names = names;
        this.details = details;
        this.checked = checked;
    }

    public CastView ask(String title, String text, String yes, String no) {
        questionTitle = title;
        question = text;
        answers = new String[] { yes, no };
        return this;
    }
}
