package dev.jellycloud.player.playback;

import static org.junit.Assert.assertEquals;

import java.util.Locale;
import org.junit.Test;

/** Texte des Players in der Sprache der App. */
public class PlayerTextsTest {

    private static final PlayerTexts DE = PlayerTexts.of("de");
    private static final PlayerTexts EN = PlayerTexts.of("en");

    @Test
    public void tempoInDerSchreibweiseDerSprache() {
        assertEquals("1,25×", DE.times(1.25f));
        assertEquals("1.25×", EN.times(1.25f));
        assertEquals("2×", DE.times(2f));
        assertEquals("0.5×", EN.times(0.5f));
    }

    @Test
    public void namenDerSprachenInDerSpracheDerApp() {
        assertEquals("Französisch", Locale.forLanguageTag("fr").getDisplayLanguage(DE.locale));
        assertEquals("French", Locale.forLanguageTag("fr").getDisplayLanguage(EN.locale));
    }

    @Test
    public void ohneAngabeDeutsch() {
        assertEquals("Tempo", PlayerTexts.of(null).speed);
        assertEquals("Tempo", PlayerTexts.of("").speed);
        assertEquals("Speed", EN.speed);
    }
}
