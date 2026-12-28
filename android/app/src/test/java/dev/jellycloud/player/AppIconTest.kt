package dev.jellycloud.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import java.io.File
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** App-Symbol (tools/make-icon.js), wie der Startbildschirm es laedt: Verlauf, Dreieck aus Glas und der einfarbige Umriss (Android 13) */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-xxhdpi")
class AppIconTest {
    /** Kante einer Ebene: 108 dp, hier 3 Pixel je dp */
    private val side = 324
    private val dp = side / 108f

    private fun draw(drawable: Drawable) = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
        drawable.setBounds(0, 0, side, side)
        drawable.draw(Canvas(it))
    }

    @Test
    fun layersFitTogether() {
        for (id in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val icon = RuntimeEnvironment.getApplication().getDrawable(id) as AdaptiveIconDrawable
            val back = draw(icon.background)
            val front = draw(icon.foreground)
            val outline = draw(icon.monochrome!!)
            var inside = 0
            for (y in 0 until side) for (x in 0 until side) {
                assertEquals("Der Verlauf deckt die ganze Ebene ($x, $y)", 255, Color.alpha(back.getPixel(x, y)))
                val glass = Color.alpha(front.getPixel(x, y))
                when (Color.alpha(outline.getPixel(x, y))) {
                    255 -> {
                        inside++
                        assertTrue("Glas und Umriss decken sich ($x, $y): $glass", glass > 240)
                        assertTrue("In der Sicherheitszone, jede Maske zeigt das ganze Dreieck ($x, $y)", hypot(x - side / 2f, y - side / 2f) < 33 * dp)
                    }
                    0 -> assertTrue("Neben dem Dreieck nur Schatten und Rand ($x, $y): $glass", glass < 200)
                }
            }
            // Flaeche des Umrisses in play.svg: 587 dp², hier ohne die nur halb gedeckten Pixel am Rand
            assertTrue("$inside Pixel", inside / (dp * dp) in 550f..590f)
        }
    }

    @Test
    fun picture() {
        val file = File("build/outputs/roborazzi/app-symbol.png").apply { parentFile!!.mkdirs() }
        val picture = draw(RuntimeEnvironment.getApplication().getDrawable(R.mipmap.ic_launcher)!!)
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Mitte hell (Glas), links daneben der dunkle Verlauf
        assertTrue(Color.luminance(picture.getPixel(side / 2, side / 2)) > 0.5f)
        assertTrue(Color.luminance(picture.getPixel(side / 6, side / 2)) < 0.05f)
    }
}
