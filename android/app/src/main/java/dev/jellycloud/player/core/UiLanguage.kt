package dev.jellycloud.player.core

import java.text.NumberFormat
import java.util.Locale

/**
 * Sprache der Oberflaeche fuer den Kern (Apple Build 103.1): Deutsch (Quelle) oder Englisch, so wie Android die Texte der App gewaehlt hat
 * (Sprache des Geraets oder der App in den Einstellungen des Systems; keine eigene Wahl in der App). Die App setzt sie aus ihren Ressourcen
 * (`R.string.app_language`), sobald sie startet und wenn sich die Sprache aendert; Texte der Oberflaeche selbst kommen aus `res/values*`.
 * Regeln im Kern nehmen weiter ein `lang` ("de"/"en", wie die Windows-App); ohne Angabe gilt diese Sprache. Ohne App (reine Unit-Tests) Deutsch.
 */
object UiLanguage {
    @Volatile
    var code: String = "de"
        set(value) { field = if (value.take(2).lowercase(Locale.ROOT) == "en") "en" else "de" }

    /** Englisch? `lang` wie in den Regeln ("en", "en-US" ...); null: die Sprache der App. */
    fun english(lang: String? = null): Boolean = (lang ?: code).take(2).lowercase(Locale.ROOT) == "en"

    /** Text des Kerns in der Sprache der App (die Oberflaeche selbst nimmt ihre Ressourcen). */
    fun text(de: String, en: String, lang: String? = null): String = if (english(lang)) en else de

    /** Formate der Sprache (Tausendertrennzeichen, Datum): Deutsch wie in Deutschland, Englisch wie in den USA. */
    fun locale(lang: String? = null): Locale = if (english(lang)) Locale.US else Locale.GERMANY

    /** Ganze Zahl mit dem Tausendertrennzeichen der Sprache ("1.234" bzw. "1,234"). */
    fun count(n: Int, lang: String? = null): String = NumberFormat.getIntegerInstance(locale(lang)).format(n)
}
