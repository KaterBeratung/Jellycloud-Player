package dev.jellycloud.player

import androidx.compose.ui.unit.dp
import dev.jellycloud.player.ui.shell.TAB_BAR_HEIGHT
import dev.jellycloud.player.ui.shell.TabBarFrame
import org.junit.Assert.assertEquals
import org.junit.Test

/** Lage der Reiterleiste: links, rechts und unten gleich weit vom Rand; mit drei Tasten knapp darueber. */
class TabBarFrameTest {
    @Test
    fun ohneLeisteDesSystemsRingsumGleich() {
        val f = TabBarFrame.of(0.dp)
        assertEquals(16.dp, f.side)
        assertEquals(16.dp, f.bottom)
        assertEquals((16 + TAB_BAR_HEIGHT).dp, f.top)
    }

    @Test
    fun gestenbereichBestimmtDenAbstandRingsum() {
        // Unter dem Grundabstand: Grundabstand; darueber: der Gestenbereich, seitlich derselbe Wert
        assertEquals(TabBarFrame(16.dp, 16.dp), TabBarFrame.of(12.dp))
        assertEquals(TabBarFrame(20.dp, 20.dp), TabBarFrame.of(20.dp))
        assertEquals(TabBarFrame(24.dp, 24.dp), TabBarFrame.of(24.dp))
        // Hoeherer Gestenbereich: unten nie auf dem Strich, seitlich hoechstens 24 dp
        assertEquals(TabBarFrame(24.dp, 30.dp), TabBarFrame.of(30.dp))
    }

    @Test
    fun dreiTastenLeisteDarueber() {
        assertEquals(TabBarFrame(16.dp, 56.dp), TabBarFrame.of(48.dp))
    }
}
