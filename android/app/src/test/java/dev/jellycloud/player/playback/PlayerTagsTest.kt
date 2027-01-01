package dev.jellycloud.player.playback

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.Spanned
import android.text.style.ImageSpan
import android.view.View
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Tags des Players: "Dolby …" zeigt das Doppel-D statt des Worts und heisst weiter so. Bild player-tags.png. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w800dp-h360dp-land-xhdpi")
class PlayerTagsTest {
    @Test fun dolbyTagsTragenDasDoppelD() {
        val row = TagRowView(RuntimeEnvironment.getApplication())
        row.setTags("""[{"text":"Dolby Vision","highlighted":true,"fill":["#2a1a6e","#4a2fb0"],"outline":["#8a6cff","#5a8cff"],"ink":"#e4deff"},
            {"text":"Dolby Atmos","highlighted":false},{"text":"HEVC","highlighted":false}]""")
        val texts = (0 until row.childCount).map { (row.getChildAt(it) as TextView).text }
        assertEquals(listOf("Dolby Vision", "Dolby Atmos", "HEVC"), texts.map { it.toString() })
        for (text in texts.take(2)) {
            val spanned = text as Spanned
            val mark = spanned.getSpans(0, spanned.length, ImageSpan::class.java).single()
            assertEquals("Dolby ".length, spanned.getSpanEnd(mark))
            val bounds = mark.drawable.bounds
            assertTrue("Zeichen breiter als hoch: $bounds", bounds.width() > bounds.height() && bounds.height() > 0)
        }
        assertTrue("HEVC ohne Zeichen", texts[2] !is Spanned)

        // am Fenster, sonst hat die Schrift keine Leserichtung und fehlte im Bild (wie PlayerIconsTest)
        (Robolectric.buildActivity(android.app.Activity::class.java).setup().get().window.decorView as android.view.ViewGroup).addView(row)
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        row.measure(free, free)
        row.layout(0, 0, row.measuredWidth, row.measuredHeight)
        row.viewTreeObserver.dispatchOnPreDraw() // erst hier rueckt eine einzeilige, mittige Schrift an ihren Platz
        val bitmap = Bitmap.createBitmap(row.width, row.height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(0xFF101418.toInt()); row.draw(this) }
        File("build/outputs/roborazzi/player-tags.png").apply { parentFile?.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
