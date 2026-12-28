package dev.jellycloud.player.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.BuildConfig

// Phosphor Icons 2.1.1 (MIT), dieselben Pfade wie in der Windows-App (src/renderer/js/phosphor.json, icons.js; build.gradle macht daraus ICON_…): dieselben
// Zeichen auf allen Plattformen ausser Apple (dort SF Symbols). Gefaerbt wird beim Zeichnen (`Icon(..., tint)`).

object JcIcons {
    /** Originalpfad im 256er-Raster; [margin]: Rand wie MARGIN in icons.js. */
    private fun phosphor(name: String, path: String, margin: Float = 0f, grid: Float = 256f): ImageVector {
        val side = grid + 2 * margin
        val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = side, viewportHeight = side)
        b.addGroup(translationX = margin, translationY = margin)
        b.addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        b.clearGroup()
        return b.build()
    }

    val Play by lazy { phosphor("play", BuildConfig.ICON_PLAY, 28f) }
    val Pause by lazy { phosphor("pause", BuildConfig.ICON_PAUSE, 28f) }
    val ChevronLeft by lazy { phosphor("chevron-left", BuildConfig.ICON_CHEVRON_LEFT, 20f) }
    /** Zurueck-Pfeil von Android (obere Leiste). */
    val ArrowBack by lazy { phosphor("arrow-back", BuildConfig.ICON_ARROW_BACK) }
    val ChevronRight by lazy { phosphor("chevron-right", BuildConfig.ICON_CHEVRON_RIGHT, 20f) }
    val ChevronDown by lazy { phosphor("chevron-down", BuildConfig.ICON_CHEVRON_DOWN, 20f) }
    val ChevronUp by lazy { phosphor("chevron-up", BuildConfig.ICON_CHEVRON_UP, 20f) }
    val Search by lazy { phosphor("search", BuildConfig.ICON_SEARCH) }
    val Settings by lazy { phosphor("settings", BuildConfig.ICON_SETTINGS) }
    val Home by lazy { phosphor("home-fill", BuildConfig.ICON_HOME_FILL) }
    val Film by lazy { phosphor("film", BuildConfig.ICON_FILM) }
    val FilmFill by lazy { phosphor("film-fill", BuildConfig.ICON_FILM_FILL) }
    val Tv by lazy { phosphor("tv", BuildConfig.ICON_TV) }
    val TvFill by lazy { phosphor("tv-fill", BuildConfig.ICON_TV_FILL) }
    val Folder by lazy { phosphor("folder", BuildConfig.ICON_FOLDER) }
    val Heart by lazy { phosphor("heart", BuildConfig.ICON_HEART) }
    val HeartFill by lazy { phosphor("heart-fill", BuildConfig.ICON_HEART_FILL) }
    val HeartOff by lazy { phosphor("heart-off", BuildConfig.ICON_HEART_OFF) }
    val Check by lazy { phosphor("check", BuildConfig.ICON_CHECK, 20f) }
    val CheckCircle by lazy { phosphor("check-circle", BuildConfig.ICON_CHECK_CIRCLE) }
    val CheckCircleFill by lazy { phosphor("check-circle-fill", BuildConfig.ICON_CHECK_CIRCLE_FILL) }
    val Bell by lazy { phosphor("bell", BuildConfig.ICON_BELL) }
    val Envelope by lazy { phosphor("envelope", BuildConfig.ICON_ENVELOPE) }
    val EnvelopeOpen by lazy { phosphor("envelope-open", BuildConfig.ICON_ENVELOPE_OPEN) }
    val Circle by lazy { phosphor("circle", BuildConfig.ICON_CIRCLE) }
    val PlayRect by lazy { phosphor("play-rect", BuildConfig.ICON_PLAY_RECT) }
    val PlayCircle by lazy { phosphor("play-circle", BuildConfig.ICON_PLAY_CIRCLE) }
    val PersonCircle by lazy { phosphor("person-circle", BuildConfig.ICON_PERSON_CIRCLE) }
    val QuickConnect by lazy { phosphor("qc", BuildConfig.ICON_QC) }
    val Tray by lazy { phosphor("tray", BuildConfig.ICON_TRAY) }
    val TrayFill by lazy { phosphor("tray-fill", BuildConfig.ICON_TRAY_FILL) }
    val Clock by lazy { phosphor("clock", BuildConfig.ICON_CLOCK) }
    val Users by lazy { phosphor("users", BuildConfig.ICON_USERS) }
    val KeyOff by lazy { phosphor("key-off", BuildConfig.ICON_KEY_OFF) }
    val Swap by lazy { phosphor("swap", BuildConfig.ICON_SWAP) }
    val Star by lazy { phosphor("star", BuildConfig.ICON_STAR, 14f) }
    val StarLine by lazy { phosphor("star-line", BuildConfig.ICON_STAR_LINE) }
    val Plus by lazy { phosphor("plus", BuildConfig.ICON_PLUS) }
    val Close by lazy { phosphor("x", BuildConfig.ICON_X) }
    val More by lazy { phosphor("more", BuildConfig.ICON_MORE) }
    val Subtitles by lazy { phosphor("subtitles", BuildConfig.ICON_SUBTITLES) }
    val Audio by lazy { phosphor("audio", BuildConfig.ICON_AUDIO) }
    val SkipNext by lazy { phosphor("skip-next", BuildConfig.ICON_SKIP_NEXT, 20f) }
    val Volume by lazy { phosphor("volume", BuildConfig.ICON_VOLUME) }
    val VolumeMute by lazy { phosphor("volume-mute", BuildConfig.ICON_VOLUME_MUTE) }
    val Info by lazy { phosphor("info", BuildConfig.ICON_INFO) }
    val Warning by lazy { phosphor("warning", BuildConfig.ICON_WARNING) }
    /** Kein Netz (Apple wifi.slash; "Keine Verbindung", 121.5). */
    val WifiOff by lazy { phosphor("wifi-off", BuildConfig.ICON_WIFI_OFF) }
    /** Der Server antwortet nicht (Apple icloud.slash; "Über den Wolken ist gerade niemand", 121.5). */
    val CloudOff by lazy { phosphor("cloud-off", BuildConfig.ICON_CLOUD_OFF) }
    val Sort by lazy { phosphor("sort", BuildConfig.ICON_SORT) }
    val Filter by lazy { phosphor("filter", BuildConfig.ICON_FILTER) }
    val HandTap by lazy { phosphor("hand-tap", BuildConfig.ICON_HAND_TAP) }
    val Server by lazy { phosphor("server", BuildConfig.ICON_SERVER) }
    val User by lazy { phosphor("user", BuildConfig.ICON_USER) }
    val UserFill by lazy { phosphor("user-fill", BuildConfig.ICON_USER_FILL) }
    val PlayFill by lazy { phosphor("play-circle-fill", BuildConfig.ICON_PLAY_CIRCLE_FILL) }
    val PaletteFill by lazy { phosphor("palette-fill", BuildConfig.ICON_PALETTE_FILL) }
    val LayersFill by lazy { phosphor("stack-fill", BuildConfig.ICON_STACK_FILL) }
    val BellFill by lazy { phosphor("bell-fill", BuildConfig.ICON_BELL_FILL) }
    val ShieldFill by lazy { phosphor("shield-fill", BuildConfig.ICON_SHIELD_FILL) }
    val InfoFill by lazy { phosphor("info-fill", BuildConfig.ICON_INFO_FILL) }
    val SettingsFill by lazy { phosphor("gear-fill", BuildConfig.ICON_GEAR_FILL) }
    val Phone by lazy { phosphor("phone", BuildConfig.ICON_PHONE) }
    val Tablet by lazy { phosphor("tablet", BuildConfig.ICON_TABLET) }
    val Laptop by lazy { phosphor("laptop", BuildConfig.ICON_LAPTOP) }
    val Refresh by lazy { phosphor("refresh", BuildConfig.ICON_REFRESH) }
    /** Von vorn; Refresh (im Uhrzeigersinn) heisst "Neu laden". */
    val Restart by lazy { phosphor("restart", BuildConfig.ICON_RESTART) }
    val Download by lazy { phosphor("download", BuildConfig.ICON_DOWNLOAD) }
    val External by lazy { phosphor("external", BuildConfig.ICON_EXTERNAL) }
    val Layers by lazy { phosphor("layers", BuildConfig.ICON_LAYERS) }
    val Parts by lazy { phosphor("parts", BuildConfig.ICON_PARTS) }
    val Trash by lazy { phosphor("trash", BuildConfig.ICON_TRASH) }
    val Logout by lazy { phosphor("logout", BuildConfig.ICON_LOGOUT) }
    val Globe by lazy { phosphor("globe", BuildConfig.ICON_GLOBE) }
    val Sparkle by lazy { phosphor("sparkle", BuildConfig.ICON_SPARKLE) }

    // Menues zum Sortieren und Filtern (Apple 121.10, `FilterMenuSymbol`): Name, Hinzugefuegt, Jahr, Genre, die Listen von Entdecken, "Nur Fehlende",
    // Kollektionen; "Alle" der Ansicht (nur Android: Apple hat dort Schalter ohne "Alle", Windows Segmente). Dieselben Zeichen in Windows (icons.js).
    val TextFormat by lazy { phosphor("textformat", BuildConfig.ICON_TEXTFORMAT) }
    val Calendar by lazy { phosphor("calendar", BuildConfig.ICON_CALENDAR) }
    val CalendarPlus by lazy { phosphor("calendar-plus", BuildConfig.ICON_CALENDAR_PLUS) }
    val CalendarClock by lazy { phosphor("calendar-clock", BuildConfig.ICON_CALENDAR_CLOCK) }
    val Masks by lazy { phosphor("masks", BuildConfig.ICON_MASKS) }
    val Flame by lazy { phosphor("flame", BuildConfig.ICON_FLAME) }
    val Trend by lazy { phosphor("trend", BuildConfig.ICON_TREND) }
    val CircleDashed by lazy { phosphor("circle-dashed", BuildConfig.ICON_CIRCLE_DASHED) }
    val FilmStack by lazy { phosphor("film-stack", BuildConfig.ICON_FILM_STACK) }
    val Grid by lazy { phosphor("grid", BuildConfig.ICON_GRID) }

    /**
     * Google Cast: das offizielle Zeichen (Material Icons, Apache 2.0; ein eigenes laesst Google nicht zu) in seinen Teilen, weil die Wellen beim Verbinden
     * laufen und der Rahmen sich danach fuellt (`CastGlyph`). 24er-Raster, mit Rand so gross wie die Zeichen daneben. Dieselben Pfade zeichnet der Player
     * (jc_ic_cast.xml, `PlayerIconsTest`).
     */
    internal const val CAST_FRAME = "M21 3H3c-1.1 0-2 .9-2 2v3h2V5h18v14h-7v2h7c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z"
    internal val CAST_WAVES = listOf("M1 18v3h3c0-1.66-1.34-3-3-3z", "M1 14v2c2.76 0 5 2.24 5 5h2c0-3.87-3.13-7-7-7z", "M1 10v2c4.97 0 9 4.03 9 9h2c0-6.08-4.93-11-11-11z")
    internal const val CAST_FILL = "M19 7H5v1.63c3.96 1.28 7.09 4.41 8.37 8.37H19V7z"
    val CastFrame by lazy { cast(CAST_FRAME) }
    val CastWaves by lazy { CAST_WAVES.map(::cast) }
    val CastFill by lazy { cast(CAST_FILL) }
    val Cast by lazy { cast(CAST_FRAME + CAST_WAVES.joinToString("")) }
    private fun cast(path: String) = phosphor("cast", path, 1.5f, 24f)

    /** Logo: die Wolke mit Play-Symbol (dieselbe Form wie `cloud-logo` unter Windows), eng zugeschnitten (3:2), fuer Anmeldung und Startanimation. */
    val CloudLogoTight by lazy { cloud(449f, 298f, -32f, -70f) }

    private fun cloud(w: Float, h: Float, dx: Float, dy: Float): ImageVector {
        val b = ImageVector.Builder(name = "cloud-logo", defaultWidth = (24f * w / h).dp, defaultHeight = 24.dp, viewportWidth = w, viewportHeight = h)
        b.addGroup(translationX = dx, translationY = dy)
        b.addPath(addPathNodes("M126 351H400A64 64 0 0 0 400 223A64 64 0 0 0 312 152A103 103 0 0 0 127 198A77 77 0 0 0 126 351Z"),
            stroke = SolidColor(Color.Black), strokeLineWidth = 34f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        b.addPath(addPathNodes("M231 193L231 271L299 232Z"), fill = SolidColor(Color.Black), stroke = SolidColor(Color.Black),
            strokeLineWidth = 18f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        b.clearGroup()
        return b.build()
    }
}
