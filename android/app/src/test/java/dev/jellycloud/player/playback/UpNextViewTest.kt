package dev.jellycloud.player.playback

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Bildschirm "Naechste Folge" bei groesster Schrift auf niedrigen Handys: Ueberschrift, Titel, beide Knoepfe und die Frist stehen ganz im Bild. Dafuer geht
 * zuerst die Beschreibung, dann die zweite Zeile des Titels, zuletzt die Nummer der Folge. Bis Android 13 waechst jede Schrift auf das Doppelte, ab
 * Android 14 grosse weniger. Mit "Pause" aufgehalten und beim Laden der Folge verschiebt sich nichts. Bilder naechste-folge-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpNextViewTest {
    private val title = "Die lange Rückkehr"
    private val overview = "Nach dem Ausfall der Station muss die Besatzung entscheiden, wem sie noch trauen kann, und ein altes Signal meldet sich zurück."

    @Test @Config(sdk = [34], qualifiers = "de-rDE-w800dp-h360dp-land-xhdpi")
    fun gewoehnlicheSchrift() = shows("normal", 1f, "NÄCHSTE FOLGE", "S2 · E5", title, overview, "Abspielen", "Ausblenden", "Startet in 10 s")

    @Test @Config(sdk = [34], qualifiers = "de-rDE-w800dp-h360dp-land-xhdpi")
    fun doppelteSchrift() = shows("200", 2f, "NÄCHSTE FOLGE", "S2 · E5", title, "Abspielen", "Ausblenden", "Startet in 10 s", titleLines = 2)

    @Test @Config(sdk = [34], qualifiers = "de-rDE-w711dp-h320dp-land-xhdpi")
    fun doppelteSchriftUndGrosseAnzeige() = shows("200-320", 2f, "NÄCHSTE FOLGE", "S2 · E5", title, "Abspielen", "Ausblenden", "Startet in 10 s", titleLines = 1)

    @Test @Config(sdk = [31], qualifiers = "de-rDE-w780dp-h360dp-land-xhdpi")
    fun doppelteSchriftBisAndroid13() = shows("200-alt", 2f, "NÄCHSTE FOLGE", "S2 · E5", title, "Abspielen", "Ausblenden", "Startet in 10 s", titleLines = 1)

    @Test @Config(sdk = [31], qualifiers = "de-rDE-w711dp-h320dp-land-xhdpi")
    fun doppelteSchriftUndGrosseAnzeigeBisAndroid13() = shows("200-320-alt", 2f, "NÄCHSTE FOLGE", title, "Abspielen", "Ausblenden", "Startet in 10 s", titleLines = 1)

    /** Mit "Pause" am Ende der Folge aufgehalten (PlayerActivity.pauseCountdown): Frist und Fuellung verschwinden, alles andere bleibt an seinem Platz. */
    @Test @Config(sdk = [34], qualifiers = "de-rDE-w800dp-h360dp-land-xhdpi")
    fun aufgehaltenBleibtAllesAnSeinemPlatz() {
        val view = page(1f, inCredits = false)
        fun places() = visibleTexts(view).associate { it.text.toString() to box(view, it) }
        view.play.setProgress { 0.4f }
        assertTrue("Abspielen fuellt sich von links", filled(view, save(view, "countdown")))
        val before = places()
        view.play.setProgress(null)
        view.setWhen(null)
        arrange(view)
        assertFalse("die Fuellung ist weg", filled(view, save(view, "aufgehalten")))
        assertEquals(before - "Startet in 10 s", places())
    }

    @Test @Config(sdk = [34], qualifiers = "de-rDE-w800dp-h360dp-land-xhdpi")
    fun beimLadenBleibtAllesAnSeinemPlatz() = staysPut("laedt")

    @Test @Config(sdk = [31], qualifiers = "de-rDE-w711dp-h320dp-land-xhdpi")
    fun beimLadenBleibtAllesAnSeinemPlatzBisAndroid13() = staysPut("laedt-alt")

    /**
     * Nach dem Countdown (PlayerActivity.endHere) heissen die Knoepfe "Laedt" und "Schliessen": sie und die Texte darueber ruecken nicht, in keiner Sprache und
     * bei keiner Schrift, nebeneinander wie untereinander, und keine Beschriftung ist abgeschnitten.
     */
    private fun staysPut(image: String) {
        for (lang in listOf("de", "en")) for (fontScale in listOf(1f, 1.3f, 2f)) for (inCredits in listOf(true, false)) {
            val texts = PlayerTexts.of(lang)
            val view = page(fontScale, inCredits, lang)
            fun places() = visibleTexts(view).map { box(view, it) }
            val before = places().dropLast(1) // die Frist geht
            view.showLoading(texts)
            view.setInCredits(false, texts)
            arrange(view, inCredits = false)
            val what = "$lang, Schrift $fontScale, im Abspann: $inCredits"
            assertEquals(what, before, places())
            assertEquals(what, listOf(texts.upnextLoading to false, texts.close to true), listOf(view.play, view.hide).map { it.text.toString() to it.isClickable })
            for (b in listOf(view.play, view.hide)) assertTrue("$what: \"${b.text}\" passt", b.layout.getLineWidth(0) <= b.width - b.compoundPaddingLeft - b.compoundPaddingRight)
            if (lang == "de" && fontScale == 1f && inCredits) save(view, image)
        }
    }

    /** Lage auf der Seite; getDrawingRect rechnet mit, dass eine einzeilige, mittige Beschriftung ihren Inhalt verschiebt. */
    private fun box(view: UpNextView, child: View) = Rect().also { child.getDrawingRect(it); view.offsetDescendantRectToMyCoords(child, it) }

    /** Bei 40 %: "Abspielen" ist links dunkler als rechts, auf derselben Hoehe (der Grund des Knopfs aendert sich nur von oben nach unten). */
    private fun filled(view: UpNextView, picture: Bitmap): Boolean {
        val button = box(view, view.play)
        fun at(part: Float) = picture.getPixel(button.left + (button.width() * part).toInt(), button.bottom - button.height() / 8)
        return at(0.3f) != at(0.7f)
    }

    private fun page(fontScale: Float, inCredits: Boolean, lang: String = "de"): UpNextView {
        RuntimeEnvironment.setFontScale(fontScale)
        val view = UpNextView(RuntimeEnvironment.getApplication())
        view.layoutDirection = View.LAYOUT_DIRECTION_LTR // ohne Fenster steht die Leserichtung sonst nicht fest, und das Symbol in "Abspielen" fehlt
        val texts = PlayerTexts.of(lang)
        view.fill(JSONObject().put("label", "S2 · E5").put("title", title).put("overview", overview), Color.WHITE, texts, inCredits, "")
        view.setWhen(texts.upnextIn(10))
        view.visibility = View.VISIBLE
        arrange(view)
        return view
    }

    private fun arrange(view: UpNextView, inCredits: Boolean = true) {
        val w = view.resources.displayMetrics.widthPixels
        val h = view.resources.displayMetrics.heightPixels
        val picture = UpNextView.miniPicture(w, h, 16f / 9f)
        view.place(if (inCredits) picture else null, picture, w, h)
        view.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
    }

    /** Genau diese Texte stehen da, jeder ganz im Bild und in voller Hoehe. */
    private fun shows(image: String, fontScale: Float, vararg expected: String, titleLines: Int? = null) {
        val view = page(fontScale, inCredits = true)
        val texts = PlayerTexts.of("de")
        val h = view.height
        save(view, image)

        val shown = visibleTexts(view)
        assertEquals(expected.toList(), shown.map { if (it.text == texts.next) it.text.toString().uppercase() else it.text.toString() })
        for (t in shown) {
            val box = Rect(0, 0, t.width, t.height).also { view.offsetDescendantRectToMyCoords(t, it) }
            assertTrue("\"${t.text}\" $box im Bild (Hoehe $h)", box.top >= 0 && box.bottom <= h)
            assertTrue("\"${t.text}\": ${t.height} hoch, die Schrift braucht ${t.layout.height}", t.layout.height <= t.height - t.compoundPaddingTop - t.compoundPaddingBottom)
        }
        if (titleLines != null) assertEquals("Zeilen des Titels", titleLines, shown.first { it.text == title }.lineCount.coerceAtMost(shown.first { it.text == title }.maxLines))
    }

    private fun visibleTexts(group: ViewGroup): List<TextView> = (0 until group.childCount).map(group::getChildAt).filter { it.visibility == View.VISIBLE }
        .flatMap { if (it is ViewGroup) visibleTexts(it) else listOfNotNull(it as? TextView) }

    private fun save(view: ViewGroup, image: String): Bitmap {
        visibleTexts(view).forEach(TextView::onPreDraw) // rueckt eine einzeilige Beschriftung in die Mitte ihres Knopfs, im Fenster vor jedem Bild
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File("build/outputs/roborazzi/naechste-folge-$image.png").apply { parentFile?.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }
}
