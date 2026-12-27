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
 * Android 14 grosse weniger. Und mit "Pause" aufgehalten verschiebt sich nichts. Bilder naechste-folge-*.png.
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
        fun places() = visibleTexts(view).associate { it.text.toString() to Rect(0, 0, it.width, it.height).also { box -> view.offsetDescendantRectToMyCoords(it, box) } }
        view.play.setProgress { 0.4f }
        save(view, "countdown")
        val before = places()
        view.play.setProgress(null)
        view.setWhen(null)
        arrange(view)
        save(view, "aufgehalten")
        assertEquals(before - "Startet in 10 s", places())
    }

    private fun page(fontScale: Float, inCredits: Boolean): UpNextView {
        RuntimeEnvironment.setFontScale(fontScale)
        val view = UpNextView(RuntimeEnvironment.getApplication())
        val texts = PlayerTexts.of("de")
        view.fill(JSONObject().put("label", "S2 · E5").put("title", title).put("overview", overview), Color.WHITE, texts, inCredits, "")
        view.setWhen(texts.upnextIn(10))
        view.visibility = View.VISIBLE
        arrange(view)
        return view
    }

    private fun arrange(view: UpNextView) {
        val w = view.resources.displayMetrics.widthPixels
        val h = view.resources.displayMetrics.heightPixels
        val picture = UpNextView.miniPicture(w, h, 16f / 9f)
        view.place(picture, picture, w, h)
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

    private fun save(view: ViewGroup, image: String) {
        visibleTexts(view).forEach(TextView::onPreDraw) // rueckt eine einzeilige Beschriftung in die Mitte ihres Knopfs, im Fenster vor jedem Bild
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File("build/outputs/roborazzi/naechste-folge-$image.png").apply { parentFile?.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
