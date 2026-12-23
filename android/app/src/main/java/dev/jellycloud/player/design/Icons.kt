package dev.jellycloud.player.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.BuildConfig

// Die Linien-Symbole der Windows-App (src/renderer/js/icons.js, 24er-Raster, Strich 1,8, runde Enden) als Compose-Symbole: dieselben Zeichen
// auf allen Plattformen ausser Apple (dort SF Symbols). Gefaerbt wird beim Zeichnen (`Icon(..., tint)`).

object JcIcons {
    private class Draw(val builder: ImageVector.Builder) {
        fun stroke(d: String, width: Float = 1.8f) {
            builder.addPath(addPathNodes(d), stroke = SolidColor(Color.Black), strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }
        fun fill(d: String, evenOdd: Boolean = false) {
            builder.addPath(addPathNodes(d), fill = SolidColor(Color.Black), pathFillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero)
        }
        fun circle(cx: Float, cy: Float, r: Float, filled: Boolean = false) {
            val d = "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"
            if (filled) fill(d) else stroke(d)
        }
        fun rect(x: Float, y: Float, w: Float, h: Float, rx: Float, filled: Boolean = false) {
            val d = "M${x + rx} ${y}h${w - 2 * rx}a$rx $rx 0 0 1 $rx ${rx}v${h - 2 * rx}a$rx $rx 0 0 1 ${-rx} ${rx}h${-(w - 2 * rx)}" +
                "a$rx $rx 0 0 1 ${-rx} ${-rx}v${-(h - 2 * rx)}a$rx $rx 0 0 1 $rx ${-rx}z"
            if (filled) fill(d) else stroke(d)
        }
    }

    private fun icon(name: String, block: Draw.() -> Unit): ImageVector {
        val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        Draw(b).block()
        return b.build()
    }

    // Phosphor Icons 2.1.1 (MIT), gemeinsame Originalpfade aus phosphor.json.
    private fun phosphor(name: String, path: String): ImageVector {
        val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 256f, viewportHeight = 256f)
        Draw(b).fill(path)
        return b.build()
    }

    private const val HEART = "M12 20.2s-7.5-4.6-7.5-10.3A4.4 4.4 0 0 1 12 7.3a4.4 4.4 0 0 1 7.5 2.6c0 5.7-7.5 10.3-7.5 10.3z"
    private const val BOOKMARK = "M7 4.5h10a1 1 0 0 1 1 1v14.2l-6-3.9-6 3.9V5.5a1 1 0 0 1 1-1z"

    val Play by lazy { icon("play") { fill("M7 4.6v14.8a1 1 0 0 0 1.5.86l12-7.4a1 1 0 0 0 0-1.72l-12-7.4A1 1 0 0 0 7 4.6z") } }
    val Pause by lazy { icon("pause") { rect(6f, 4f, 4.2f, 16f, 1.2f, true); rect(13.8f, 4f, 4.2f, 16f, 1.2f, true) } }
    val Back by lazy { icon("back") { stroke("M15 5l-7 7 7 7") } }
    val ChevronLeft by lazy { icon("chevron-left") { stroke("m15 18-6-6 6-6") } }
    /** Zurueck-Pfeil von Android (obere Leiste). */
    val ArrowBack by lazy { icon("arrow-back") { stroke("M20 12H4.8M11 5.2 4.2 12l6.8 6.8") } }
    val ChevronRight by lazy { icon("chevron-right") { stroke("m9 18 6-6-6-6") } }
    val ChevronDown by lazy { icon("chevron-down") { stroke("m6 9 6 6 6-6") } }
    val ChevronUp by lazy { icon("chevron-up") { stroke("m6 15 6-6 6 6") } }
    val Search by lazy { phosphor("search", BuildConfig.ICON_SEARCH) }
    val Sliders by lazy {
        icon("sliders") {
            stroke("M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1")
            circle(15f, 6f, 2f)
            circle(9f, 12f, 2f)
            circle(17f, 18f, 2f)
        }
    }
    val Settings by lazy { phosphor("settings", BuildConfig.ICON_SETTINGS) }
    val Home by lazy { phosphor("home-fill", BuildConfig.ICON_HOME_FILL) }
    val Film by lazy { phosphor("film-fill", BuildConfig.ICON_FILM_FILL) }
    val Tv by lazy { phosphor("tv-fill", BuildConfig.ICON_TV_FILL) }
    val Folder by lazy { icon("folder") { stroke("M3.5 7.5a2 2 0 0 1 2-2h4l2 2.2h7a2 2 0 0 1 2 2V17.5a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z") } }
    val Heart by lazy { icon("heart") { stroke(HEART) } }
    val HeartFill by lazy { icon("heart-fill") { fill(HEART) } }
    val HeartOff by lazy { icon("heart-off") { stroke(HEART); stroke("M4 4.5l16 15") } }
    val Bookmark by lazy { icon("bookmark") { stroke(BOOKMARK) } }
    val BookmarkFill by lazy { icon("bookmark-fill") { fill(BOOKMARK) } }
    val Check by lazy { icon("check") { stroke("m5 12.5 4.6 4.6L19.5 7") } }
    val CheckCircle by lazy { icon("check-circle") { circle(12f, 12f, 9f); stroke("m8 12.4 2.8 2.8L16.2 9.6") } }
    val CheckCircleFill by lazy {
        icon("check-circle-fill") {
            fill("M12 2.5a9.5 9.5 0 1 1 0 19 9.5 9.5 0 0 1 0-19zm4.75 6.6a1 1 0 0 0-1.41-.04l-4.6 4.4-2.06-2.02a1 1 0 1 0-1.4 1.43l2.75 2.7a1 1 0 0 0 1.39.01l5.29-5.07a1 1 0 0 0 .04-1.41z", evenOdd = true)
        }
    }
    val Bell by lazy { phosphor("bell", BuildConfig.ICON_BELL) }
    val Envelope by lazy { icon("envelope") { rect(3.5f, 5.5f, 17f, 13f, 2.2f); stroke("m4.3 7 7.7 6 7.7-6") } }
    val EnvelopeOpen by lazy {
        icon("envelope-open") { stroke("M3.5 10.2 12 4.3l8.5 5.9v8.1a2.2 2.2 0 0 1-2.2 2.2H5.7a2.2 2.2 0 0 1-2.2-2.2z"); stroke("m4.2 10.6 7.8 5.5 7.8-5.5") }
    }
    val Circle by lazy { icon("circle") { circle(12f, 12f, 9f) } }
    val PlayRect by lazy { icon("play-rect") { rect(2.8f, 5f, 18.4f, 14f, 3.2f); stroke("M10.3 9.4v5.2l4.3-2.6z") } }
    val PlayCircle by lazy {
        icon("play-circle") { circle(12f, 12f, 9f); fill("M10.2 8.4v7.2a.6.6 0 0 0 .9.52l5.9-3.6a.6.6 0 0 0 0-1.04l-5.9-3.6a.6.6 0 0 0-.9.52z") }
    }
    val PersonCircle by lazy { phosphor("person-circle", BuildConfig.ICON_PERSON_CIRCLE) }
    val QuickConnect by lazy {
        icon("qc") { rect(8.5f, 3.5f, 7f, 17f, 1.8f); stroke("M11 17.5h2M5.6 9a5 5 0 0 0 0 6M3.2 6.8a8.4 8.4 0 0 0 0 10.4M18.4 9a5 5 0 0 1 0 6M20.8 6.8a8.4 8.4 0 0 1 0 10.4") }
    }
    val Tray by lazy { phosphor("tray-fill", BuildConfig.ICON_TRAY_FILL) }
    val Clock by lazy { icon("clock") { circle(12f, 12f, 8.5f); stroke("M12 7.5V12l3 2") } }
    val Users by lazy {
        icon("users") { circle(9f, 8.5f, 3.3f); stroke("M3 19.5c.8-3.2 3.2-4.8 6-4.8s5.2 1.6 6 4.8"); stroke("M15.4 5.5a3.2 3.2 0 0 1 0 6.1M17.6 14.9c1.7.6 2.9 2.1 3.4 4.6") }
    }
    val KeyOff by lazy { icon("key-off") { circle(7f, 12f, 3.4f); stroke("M10.4 12h10.1M17.6 12v3M14.6 12v2.2M3.5 4.5l17 15") } }
    val Swap by lazy { icon("swap") { stroke("M4 8.5h14M14.5 5 18 8.5 14.5 12"); stroke("M20 15.5H6M9.5 12 6 15.5 9.5 19") } }
    val Star by lazy { icon("star") { fill("m12 2.8 2.8 5.9 6.4.8-4.7 4.4 1.2 6.4L12 17.2l-5.7 3.1 1.2-6.4L2.8 9.5l6.4-.8z") } }
    val Plus by lazy { phosphor("plus", BuildConfig.ICON_PLUS) }
    val Close by lazy { icon("x") { stroke("M6 6l12 12M18 6 6 18") } }
    val More by lazy { icon("more") { circle(5.5f, 12f, 1.7f, true); circle(12f, 12f, 1.7f, true); circle(18.5f, 12f, 1.7f, true) } }
    val Volume by lazy { icon("volume") { stroke("M4 9.5v5h3.6L13 19V5L7.6 9.5z"); stroke("M16.2 8.8a4.6 4.6 0 0 1 0 6.4M18.8 6.2a8.2 8.2 0 0 1 0 11.6") } }
    val VolumeMute by lazy { icon("volume-mute") { stroke("M4 9.5v5h3.6L13 19V5L7.6 9.5z"); stroke("m16.5 9.5 5 5M21.5 9.5l-5 5") } }
    val Subtitles by lazy { icon("subtitles") { rect(3f, 5f, 18f, 14f, 3f); stroke("M7 11.5h3.2M13 11.5h4M7 15h5.4M15 15h2") } }
    val Audio by lazy { icon("audio") { stroke("M4 10v4M8 6.5v11M12 3.5v17M16 7.5v9M20 10.5v3") } }
    val Info by lazy { icon("info") { circle(12f, 12f, 9f); stroke("M12 11v5.2M12 7.8h.01") } }
    val Warning by lazy {
        icon("warning") { stroke("M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"); stroke("M12 9.5v4M12 17.2h.01") }
    }
    /** Kein Netz (Apple wifi.slash; "Keine Verbindung", 121.5). */
    val WifiOff by lazy {
        icon("wifi-off") { stroke("M2.8 9.2a13.5 13.5 0 0 1 18.4 0M5.8 12.4a9 9 0 0 1 12.4 0M8.9 15.6a4.5 4.5 0 0 1 6.2 0M12 19h.01"); stroke("M4 3.5l16 17") }
    }
    /** Der Server antwortet nicht (Apple icloud.slash; "Über den Wolken ist gerade niemand", 121.5). */
    val CloudOff by lazy {
        icon("cloud-off") { stroke("M7.2 18.5h10.3a4 4 0 0 0 .7-7.94A6.1 6.1 0 0 0 6.6 9.3a4.6 4.6 0 0 0 .6 9.2z"); stroke("M4 3.5l16 17") }
    }
    val SkipNext by lazy { icon("skip-next") { fill("M5.5 5.2v13.6a.9.9 0 0 0 1.4.75l9.6-6.8a.9.9 0 0 0 0-1.5L6.9 4.45a.9.9 0 0 0-1.4.75z"); stroke("M19 5v14") } }
    val List by lazy { icon("list") { stroke("M8.5 6h12M8.5 12h12M8.5 18h12M4 6h.01M4 12h.01M4 18h.01") } }
    /** Buchstabenfilter der Mediatheken (Neuerung "Nach Buchstaben filtern"). */
    val Az by lazy { icon("az") { stroke("M3.5 18 7.5 6l4 12M5 14h5M14 6h6.5L14 18h6.5") } }
    /** Filter im Kreis (Neuerung "Filter und Sortierung merken"; Apple line.3.horizontal.decrease.circle). */
    val FilterCircle by lazy { icon("filter") { circle(12f, 12f, 9f); stroke("M7.5 9h9M9.5 12h5M11 15h2") } }
    /** Zeigefinger tippt, darueber zwei Boegen (Neuerung "Kurzbefehle am App-Symbol"; Apple hand.tap). */
    val HandTap by lazy {
        icon("hand-tap") {
            stroke("M10 15.5V8.5a1.4 1.4 0 0 1 2.8 0v4.7l3.5.5c1.3.2 2.1 1.4 1.9 2.7l-.5 3.1a2.6 2.6 0 0 1-2.6 2.2h-3.4a2.6 2.6 0 0 1-2.1-1.1l-2.9-4a1.3 1.3 0 0 1 1.9-1.8l1.4 1.2z")
            stroke("M8.46 6.6a3.4 3.4 0 0 1 5.88 0M6.2 5.3a6 6 0 0 1 10.4 0")
        }
    }
    val Server by lazy { icon("server") { rect(3f, 4f, 18f, 6.5f, 2.2f); rect(3f, 13.5f, 18f, 6.5f, 2.2f); stroke("M7 7.25h.01M7 16.75h.01") } }
    val User by lazy { icon("user") { circle(12f, 8.5f, 3.8f); stroke("M4.5 20c.9-3.6 3.9-5.4 7.5-5.4s6.6 1.8 7.5 5.4") } }
    val UserFill by lazy { phosphor("user-fill", BuildConfig.ICON_USER_FILL) }
    val PlayFill by lazy { phosphor("play-circle-fill", BuildConfig.ICON_PLAY_CIRCLE_FILL) }
    val PaletteFill by lazy { phosphor("palette-fill", BuildConfig.ICON_PALETTE_FILL) }
    val LayersFill by lazy { phosphor("stack-fill", BuildConfig.ICON_STACK_FILL) }
    val BellFill by lazy { phosphor("bell-fill", BuildConfig.ICON_BELL_FILL) }
    val ShieldFill by lazy { phosphor("shield-fill", BuildConfig.ICON_SHIELD_FILL) }
    val InfoFill by lazy { phosphor("info-fill", BuildConfig.ICON_INFO_FILL) }
    val SettingsFill by lazy { phosphor("gear-fill", BuildConfig.ICON_GEAR_FILL) }
    val Monitor by lazy { icon("monitor") { rect(3f, 4f, 18f, 12.5f, 2.4f); stroke("M8.5 20.5h7M12 16.5v4") } }
    val Phone by lazy { icon("phone") { rect(6.5f, 2.5f, 11f, 19f, 2.6f); stroke("M10.5 18.5h3") } }
    val Tablet by lazy { icon("tablet") { rect(4f, 2.5f, 16f, 19f, 2.4f); stroke("M10.5 18.5h3") } }
    val Laptop by lazy { icon("laptop") { rect(4.5f, 5f, 15f, 10.5f, 1.8f); stroke("M2.5 19h19") } }
    val Refresh by lazy { phosphor("refresh", BuildConfig.ICON_REFRESH) }
    val Download by lazy { icon("download") { stroke("M12 4v11"); stroke("m7.5 11 4.5 4.5 4.5-4.5"); stroke("M5 19.5h14") } }
    val External by lazy {
        icon("external") { stroke("M14 4h6v6"); stroke("m20 4-9 9"); stroke("M18 14v4.5a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 4 18.5v-11A1.5 1.5 0 0 1 5.5 6H10") }
    }
    val Layers by lazy { icon("layers") { stroke("m12 3.5 8.5 4.5L12 12.5 3.5 8z"); stroke("m3.5 12 8.5 4.5 8.5-4.5M3.5 16l8.5 4.5 8.5-4.5") } }
    /** Teile eines Films (Datei in drei Stuecken, wie "parts" unter Windows). */
    val Parts by lazy { icon("parts") { rect(3f, 6f, 18f, 12f, 2.4f); stroke("M9 6v12M15 6v12") } }
    val Trash by lazy { icon("trash") { stroke("M4.5 7h15M9.5 7V4.5h5V7M6.5 7l.8 12.5h9.4L17.5 7M10 11v5M14 11v5") } }
    val Logout by lazy { phosphor("logout", BuildConfig.ICON_LOGOUT) }
    // "Verbunden über …" (Apple 115.9: house.fill intern, globe extern), dieselben Pfade wie icons.js der Windows-App
    val HouseFill by lazy {
        icon("house-fill") {
            fill("M12 3.2a1 1 0 0 1 .65.24l8.2 7a1 1 0 0 1-1.3 1.52l-.55-.47v8.01a1.5 1.5 0 0 1-1.5 1.5h-3v-5.2a1 1 0 0 0-1-1h-3a1 1 0 0 0-1 1V21h-3A1.5 1.5 0 0 1 5 19.5v-8.01l-.55.47a1 1 0 1 1-1.3-1.52l8.2-7A1 1 0 0 1 12 3.2z")
        }
    }
    val Globe by lazy { icon("globe") { circle(12f, 12f, 9f); stroke("M3 12h18M4.6 7.5h14.8M4.6 16.5h14.8"); stroke("M12 3a13.5 13.5 0 0 1 0 18a13.5 13.5 0 0 1 0-18z") } }
    val Link by lazy { icon("link") { stroke("M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1"); stroke("M14 10a4 4 0 0 0-5.7 0l-3 3A4 4 0 0 0 11 18.7l1-1") } }
    val Shield by lazy { phosphor("shield", BuildConfig.ICON_SHIELD) }
    val Edit by lazy { icon("edit") { stroke("M4 20h4L19 9a2.1 2.1 0 0 0-3-3L5 17z"); stroke("m14 7 3 3") } }
    val Power by lazy { icon("power") { stroke("M12 3v8"); stroke("M6.6 6.6a8 8 0 1 0 10.8 0") } }
    val Sparkle by lazy { icon("sparkle") { fill("M12 2.5l1.9 5.6 5.6 1.9-5.6 1.9L12 17.5l-1.9-5.6L4.5 10l5.6-1.9zM18.5 15l.9 2.6 2.6.9-2.6.9-.9 2.6-.9-2.6-2.6-.9 2.6-.9z") } }

    // Menues zum Sortieren und Filtern (Apple 121.10, `FilterMenuSymbol`): Name, Hinzugefuegt, Jahr, Genre, die Listen von Entdecken, "Nur Fehlende",
    // Kollektionen; "Alle" der Ansicht (nur Android: Apple hat dort Schalter ohne "Alle", Windows Segmente). Dieselben Zeichen in Windows (icons.js).
    val TextFormat by lazy { icon("textformat") { stroke("M3 18.5 7.6 6.5l4.6 12M4.8 14.2h5.6M20.4 12.1v6.4"); circle(17.2f, 15.3f, 3.2f) } }
    val Calendar by lazy { icon("calendar") { rect(3.5f, 5f, 17f, 15.5f, 2.4f); stroke("M3.5 10h17M8 3v4M16 3v4") } }
    val CalendarPlus by lazy { icon("calendar-plus") { rect(3.5f, 5f, 17f, 15.5f, 2.4f); stroke("M3.5 10h17M8 3v4M16 3v4M12 12.6v5.2M9.4 15.2h5.2") } }
    val CalendarClock by lazy {
        icon("calendar-clock") {
            stroke("M20.5 11V7.4A2.4 2.4 0 0 0 18.1 5H5.9a2.4 2.4 0 0 0-2.4 2.4v10.7a2.4 2.4 0 0 0 2.4 2.4H11M3.5 10h17M8 3v4M16 3v4M17.3 15.3v2.1l1.3 1")
            circle(17.3f, 17.3f, 4.2f)
        }
    }
    val Masks by lazy {
        icon("masks") {
            stroke("M3.2 4.8c2.9.9 5.8.9 8.7 0v5.5a4.35 4.35 0 0 1-8.7 0zM5.7 8.3h.8M8.6 8.3h.8M6 11.2c.9.8 2.2.8 3.1 0")
            stroke("M13.3 9.6c2.5.8 5 .8 7.5 0v5.2a3.75 3.75 0 0 1-7.5 0zM15.5 12.6h.7M17.9 12.6h.7M15.7 16.4c.8-.6 1.9-.6 2.7 0")
        }
    }
    val Flame by lazy { icon("flame") { stroke("M12 21c-3.8 0-6.5-2.6-6.5-6.2 0-3.6 2.6-5.6 3.7-8.3.9 1.7 1.6 2.8 3 3.7.3-2.6 1.3-4.9 3.2-6.7.5 3.4 3.1 5.6 3.1 10.2 0 4.2-2.6 7.3-6.5 7.3z") } }
    val Trend by lazy { icon("trend") { stroke("M4 4v16h16M7.5 15.2l3.6-4 3 2.6 5.4-6M15.8 7.6h3.7v3.6") } }
    /** Gestrichelter Kreis aus acht Boegen (Pfade kennen keine Strichelung). */
    val CircleDashed by lazy {
        icon("circle-dashed") {
            stroke("M13.21 3.89A8.2 8.2 0 0 1 16.88 5.41M18.59 7.12A8.2 8.2 0 0 1 20.11 10.79M20.11 13.21A8.2 8.2 0 0 1 18.59 16.88M16.88 18.59A8.2 8.2 0 0 1 13.21 20.11" +
                "M10.79 20.11A8.2 8.2 0 0 1 7.12 18.59M5.41 16.88A8.2 8.2 0 0 1 3.89 13.21M3.89 10.79A8.2 8.2 0 0 1 5.41 7.12M7.12 5.41A8.2 8.2 0 0 1 10.79 3.89")
        }
    }
    val FilmStack by lazy { icon("film-stack") { rect(3.5f, 7.5f, 13.5f, 13f, 2.2f); stroke("M7.4 7.5v13M13.1 7.5v13M7 4.5h11a2.5 2.5 0 0 1 2.5 2.5v10") } }
    val Grid by lazy {
        icon("grid") { rect(4f, 4f, 6.6f, 6.6f, 1.6f); rect(13.4f, 4f, 6.6f, 6.6f, 1.6f); rect(4f, 13.4f, 6.6f, 6.6f, 1.6f); rect(13.4f, 13.4f, 6.6f, 6.6f, 1.6f) }
    }
    val Speed by lazy { icon("speed") { stroke("M4.5 17a8 8 0 1 1 15 0"); stroke("m12 16 3.6-5.2") } }

    /** Logo: die Wolke mit Play-Symbol (gleiche Form wie das Symbol der Windows-App), im 24er-Raster wie die anderen Symbole. */
    val CloudLogo by lazy { cloud(512f, 512f, 0f, 36.9f) }

    /** Dieselbe Wolke eng zugeschnitten (Seitenverhaeltnis 3:2), fuer die Marke der Anmeldung und der Startanimation. */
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
