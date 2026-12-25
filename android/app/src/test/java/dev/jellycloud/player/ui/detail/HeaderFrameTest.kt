package dev.jellycloud.player.ui.detail

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.design.JcLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Masse des Kopfes der Detailseite: auf gewoehnlichen Handys und Tablets die der Apple-App, in niedrigen Fenstern bleibt "Abspielen" im Bild. */
class HeaderFrameTest {
    @Test fun gewoehnlicheBildschirme() {
        assertEquals(HeaderFrame(430.dp, 170.dp, 130.dp), HeaderFrame.of(640f, tablet = false))
        assertEquals(HeaderFrame(430.dp, 170.dp, 130.dp), HeaderFrame.of(800f, tablet = false))
        assertEquals(HeaderFrame(500.dp, 170.dp, 130.dp), HeaderFrame.of(1000f, tablet = false))
        assertEquals(HeaderFrame(520.dp, 240.dp, 150.dp), HeaderFrame.of(800f, tablet = true))
        assertEquals(HeaderFrame(640.dp, 240.dp, 150.dp), HeaderFrame.of(1600f, tablet = true))
    }

    /** So viel braucht die Reiterleiste unten: mit Gesten, und mit den drei Tasten (48 hoch), ueber denen sie steht. */
    private val bars = listOf(HeaderFrame.BAR, 128f)

    /** Der Titelblock endet ueber der Reiterleiste, oder er beginnt schon gleich unter der Statusleiste; das Bild endet nie dahinter. */
    @Test fun niedrigeFenster() = bars.forEach { below ->
        var last = 0.dp
        for (screen in 250..1000) {
            val f = HeaderFrame.of(screen.toFloat(), tablet = false, below)
            val top = f.height - f.overlap
            val bar = (screen - below).dp
            assertTrue("$screen ($below): Block ab $top", top == HeaderFrame.TOP.dp || top + HeaderFrame.BLOCK.dp <= bar)
            assertTrue("$screen ($below): Bild ${f.height}", f.height <= bar || f.height == 250.dp)
            assertTrue("$screen ($below): ohne Sprung ($last, dann $top)", top >= last && (screen == 250 || top - last <= 1.dp))
            last = top
        }
    }

    /** Tablet: Bild und Titelblock enden ueber der Reiterleiste und beginnen unter den Knoepfen oben; wird es dafuer zu niedrig, ist das Logo kleiner. */
    @Test fun niedrigeTablets() {
        assertEquals("960 x 600 quer", HeaderFrame(504.dp, 240.dp, 96.dp), HeaderFrame.of(600f, tablet = true))
        assertEquals("mit den drei Tasten", HeaderFrame(472.dp, 240.dp, 96.dp), HeaderFrame.of(600f, tablet = true, 128f))
        for (below in bars) for (screen in 450..1000) {
            val f = HeaderFrame.of(screen.toFloat(), tablet = true, below)
            val top = f.height - f.overlap
            val end = maxOf(f.height, top + HeaderFrame.TABLET_BLOCK.dp - (150.dp - f.logo))
            assertTrue("$screen ($below): Kopf von $top bis $end", top >= HeaderFrame.BUTTONS.dp && end <= (screen - below).dp)
        }
    }

    /** Beginnt der Block auf der Hoehe des Zurueck-Knopfs und von "…" (je 44 breit, 14 vom Rand), bleibt der Titel zwischen ihnen; sonst ist er frei. */
    @Test fun titelNebenDenKnoepfen() {
        fun width(w: Int, h: Int, tablet: Boolean = false) = HeaderFrame.of(h.toFloat(), tablet).titleWidth(JcLayout(tablet, isTV = false, w.dp, h.dp))
        assertEquals("geteilter Bildschirm", 228.dp, width(360, 390))
        assertEquals("quer reicht der Platz fuer jeden Titel", 668.dp, width(800, 360))
        assertEquals("kleines Handy", Dp.Infinity, width(320, 568))
        assertEquals(Dp.Infinity, width(360, 780))
        assertEquals(Dp.Infinity, width(800, 1280, tablet = true))
    }
}
