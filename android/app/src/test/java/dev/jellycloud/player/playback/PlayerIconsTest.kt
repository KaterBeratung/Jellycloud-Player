package dev.jellycloud.player.playback

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import dev.jellycloud.player.design.JcIcons
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.lang.reflect.Proxy
import javax.xml.parsers.DocumentBuilderFactory

/** Die Symbole des Players und der Kurzbefehle am App-Symbol: Dateien neben phosphor.json, dieselben Pfade wie in den Apps. Bild player-steuerung.png. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w800dp-h360dp-land-xhdpi")
class PlayerIconsTest {
    private val names = mapOf(
        "jc_ic_audio" to "audio", "jc_ic_back" to "chevron-left", "jc_ic_check" to "check", "jc_ic_next" to "skip-next", "jc_ic_parts" to "parts",
        "jc_ic_pause" to "pause", "jc_ic_picture" to "sliders", "jc_ic_play" to "play", "jc_ic_replay" to "restart", "jc_ic_replay_forward" to "refresh",
        "jc_ic_speed" to "speed", "jc_ic_subtitles" to "subtitles", "jc_ic_version" to "layers", "jc_ic_volume" to "volume", "jc_ic_volume_mute" to "volume-mute"
    )
    /** Das Zeichen von Google Cast steht nicht in Phosphor: dieselben Pfade wie in der App (`CastGlyph`). */
    private val castOutline = JcIcons.CAST_FRAME + JcIcons.CAST_WAVES.joinToString("")
    private val cast = mapOf("jc_ic_cast" to castOutline, "jc_ic_cast_on" to castOutline + JcIcons.CAST_FILL)
    private val shortcuts = mapOf("ic_shortcut_requests_glyph" to "tray-fill", "ic_shortcut_resume_glyph" to "play-circle-fill", "ic_shortcut_search_glyph" to "search")

    @Test
    fun pfadeWieInPhosphor() {
        val set = JSONObject(File("../../src/renderer/js/phosphor.json").readText())
        val player = File("../player/src/main/res/drawable")
        assertEquals("jede Datei hat ihr Zeichen", names.keys + cast.keys, player.list()!!.filter { it.startsWith("jc_ic_") }.map { it.removeSuffix(".xml") }.toSet())
        for ((file, name) in names) assertEquals(file, set.optString(name), path(File(player, "$file.xml")))
        for ((file, d) in cast) assertEquals(file, d, path(File(player, "$file.xml")))
        assertEquals("beim Verbinden dasselbe in Teilen", listOf(JcIcons.CAST_FRAME) + JcIcons.CAST_WAVES, paths(File(player, "jc_cast_connecting.xml")))
        for ((file, name) in shortcuts) assertEquals(file, set.optString(name), path(File("src/main/res/drawable/$file.xml")))
    }

    /** Der eine Pfad der Datei; zwei Pfade oder ein Strich waeren ein anderes Zeichen. */
    private fun path(file: File): String {
        val paths = paths(file)
        assertEquals("${file.name}: ein Pfad", 1, paths.size)
        return paths[0]
    }

    private fun paths(file: File): List<String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("path")
        return (0 until nodes.length).map {
            val attributes = nodes.item(it).attributes
            assertEquals("${file.name}: gefuellt, ohne Strich", null, attributes.getNamedItem("android:strokeColor"))
            attributes.getNamedItem("android:pathData").nodeValue
        }
    }

    @Test
    fun steuerungMitAllenKnoepfen() {
        val context = RuntimeEnvironment.getApplication()
        val host = Proxy.newProxyInstance(PlayerControls.Host::class.java.classLoader, arrayOf(PlayerControls.Host::class.java)) { _, m, _ ->
            if (m.returnType == Boolean::class.javaPrimitiveType) false else null
        } as PlayerControls.Host
        val controls = PlayerControls(context, PlayerTexts.of("de"), host)
        controls.setTitle("Harbor Lights", "S2 · E5 · Die lange Rückkehr")
        controls.setTrackButtons(true, true)
        controls.setItemButtons(true, true)
        controls.setNextAvailable(true)
        controls.setDurationHint(48 * 60_000L)
        controls.setActive(true)
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) * 3 / 5, 0)
        // ohne Fenster erbt nichts eine Leserichtung, und das Symbol vor "Nächste Folge" fehlte im Bild
        val root = FrameLayout(context).apply { layoutDirection = android.view.View.LAYOUT_DIRECTION_LTR; setBackgroundColor(0xFF27435E.toInt()); addView(controls) }
        // am Fenster, sonst laeuft keine Einblendung und die Lautstaerke fehlte im Bild
        (org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get().window.decorView as android.view.ViewGroup).addView(root)
        controls.show()
        val w = context.resources.displayMetrics.widthPixels
        val h = context.resources.displayMetrics.heightPixels
        root.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File("build/outputs/roborazzi/player-steuerung.png").apply { parentFile?.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("der Knopf in der Mitte ist zu sehen", bitmap.getPixel(w / 2 + 60, h / 2) != 0xFF27435E.toInt())
    }
}
