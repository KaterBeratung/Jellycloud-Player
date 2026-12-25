package dev.jellycloud.player.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.math.exp
import kotlin.math.roundToInt

// Ambient Glow ohne Oberflaeche: ein weicher Lichtschein vom oberen und unteren Rand hinter dem Inhalt. Port von src/shared/glow.js (Vorlage:
// Design/AmbientGlow.swift der Apple-App, Build 87 bis 93) mit den Faellen aus test/glow.test.js. Wie die Apple-App seit Build 93: der Glow ist fester
// Bestandteil, die Intensitaet 0 % ersetzt jeden Schalter (allgemein und je Bereich). EINE Lesestelle fuer alle (`resolve`); niemand liest die
// einzelnen Felder der Einstellungen selbst. Gezeichnet wird in design/AmbientGlow.kt.

object Glow {
    /** Feste Einzelfarben (gedeckt: weisse Schrift bleibt auf der staerksten Stelle lesbar). */
    val COLORS: Map<String, Int> = linkedMapOf(
        "purple" to 0x5e3abe, "blue" to 0x264ebe, "violet" to 0x943ec8, "teal" to 0x148c8e, "red" to 0xb02838, "neutral" to 0x848a9c,
    )
    /** Namen der Einzelfarben in der Sprache der App. */
    val COLOR_TITLES: Map<String, String> get() = mapOf("purple" to t("Dunkles Lila", "Dark purple"), "blue" to t("Dunkelblau", "Dark blue"),
        "violet" to t("Violett", "Violet"), "teal" to t("Türkis", "Turquoise"), "red" to t("Rot", "Red"), "neutral" to "Neutral")
    private fun t(de: String, en: String) = UiLanguage.text(de, en)

    /**
     * Zwoelf weitere Farben fuer eine eigene Wahl (Apple `GlowColor.palette`, dort fuer Apple TV): der Farbkreis in 30-Grad-Schritten bei
     * Saettigung 72 % und Helligkeit 78 %.
     */
    val PALETTE: List<Int> = (0 until 12).map { step ->
        val h = step * 30 / 60.0
        val c = 0.78 * 0.72
        val x = c * (1 - kotlin.math.abs(h % 2 - 1))
        val m = 0.78 - c
        val (r, g, b) = when (h.toInt()) {
            0 -> Triple(c, x, 0.0)
            1 -> Triple(x, c, 0.0)
            2 -> Triple(0.0, c, x)
            3 -> Triple(0.0, x, c)
            4 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        fun ch(v: Double) = Math.round((v + m) * 255).toInt()
        Accent.rgb(ch(r), ch(g), ch(b))
    }
    val PALETTE_NAMES: List<String> get() = if (UiLanguage.english())
        listOf("Red", "Orange", "Yellow", "Yellow-green", "Green", "Mint green", "Turquoise", "Sky blue", "Blue", "Violet", "Magenta", "Pink")
    else listOf("Rot", "Orange", "Gelb", "Gelbgrün", "Grün", "Mintgrün", "Türkis", "Himmelblau", "Blau", "Violett", "Magenta", "Pink")

    data class Preset(val id: String, private val de: String, private val en: String, val from: Int, val to: Int) {
        val title: String get() = t(de, en)
    }

    /** Vorgegebene Verlaeufe (erste -> zweite Farbe), der erste ist der Standard. Gespeichert wird ein Verlauf als seine zwei Farben. */
    val GRADIENTS = listOf(
        Preset("aurora", "Lila zu Blau", "Purple to blue", 0x5e3abe, 0x264ebe), Preset("tide", "Blau zu Cyan", "Blue to cyan", 0x264ebe, 0x1284b2),
        Preset("night", "Dunkelblau zu Violett", "Dark blue to violet", 0x1e308c, 0x7c3ac4), Preset("orchid", "Violett zu Magenta", "Violet to magenta", 0x7838c4, 0xb02c96),
        Preset("dusk", "Lila zu Pink", "Purple to pink", 0x943ec8, 0xbe3480), Preset("rose", "Pink zu Rot", "Pink to red", 0xba327c, 0xb02838),
        Preset("ember", "Rot zu Orange", "Red to orange", 0xb02838, 0xba6222), Preset("amber", "Orange zu Gold", "Orange to gold", 0xb85c1e, 0xa07c20),
        Preset("lagoon", "Türkis zu Blau", "Turquoise to blue", 0x148c8e, 0x264ebe), Preset("reef", "Türkis zu Grün", "Turquoise to green", 0x14888a, 0x228a48),
        Preset("meadow", "Grün zu Mint", "Green to mint", 0x248440, 0x289476), Preset("emerald", "Smaragdgrün zu Dunkelblau", "Emerald to dark blue", 0x107a58, 0x1e308c),
        Preset("gilt", "Gold zu Champagner", "Gold to champagne", 0xa07c20, 0x96805c), Preset("frost", "Silber zu Dunkelblau", "Silver to dark blue", 0x80869a, 0x1e308c),
    )

    /** Bereiche mit eigenem Ambient Glow. Kein Glow im Player, auf Detailseiten, in Menues und Dialogen. */
    enum class Scope(val id: String, private val de: String, private val en: String, private val detailDe: String, private val detailEn: String) {
        HOME("home", "Startseite", "Home", "Ein Lichtschein vom oberen und unteren Rand hinter den Reihen; oben liegt er hinter dem Banner.",
            "A glow from the top and bottom edges behind the rows; at the top it sits behind the banner."),
        MOVIES("movies", "Filme", "Movies", "Seite Filme, die Seiten von Personen und die Rangziffern von „Top 10 Filme“.",
            "The Movies page, people’s pages, and the rank numbers of “Top 10 movies”."),
        SERIES("series", "Serien", "TV shows", "Seite Serien und die Rangziffern von „Top 10 Serien“.",
            "The TV shows page and the rank numbers of “Top 10 TV shows”."),
        SEARCH("search", "Suche", "Search", "Die Suche, leer und mit Treffern, auch mit Titeln aus Seerr.",
            "Search, empty and with results, including titles from Seerr."),
        REQUESTS("requests", "Anfragen", "Requests", "Der Bereich Anfragen (eigene Anfragen und Verwalten), mit Seerr.",
            "The Requests tab (your own requests and managing them), with Seerr."),
        LIBRARIES("libraries", "Mediatheken", "Libraries", "Mediatheken, die von der Startseite aus geöffnet werden.", "Libraries that open from Home."),
        SIGN_IN("signIn", "Anmeldung", "Sign-in", "Anmeldung sowie Server oder Profil hinzufügen.", "Sign-in and adding a server or profile."),
        SETTINGS("settings", "Einstellungen", "Settings", "Alle Seiten der Einstellungen und die Übersicht der Mitteilungen.",
            "All settings pages and the notifications overview.");

        val title: String get() = UiLanguage.text(de, en)
        val detail: String get() = UiLanguage.text(detailDe, detailEn)

        companion object {
            fun of(id: String?) = entries.firstOrNull { it.id == id }
        }
    }

    /** Felder einer Einstellung (allgemein und je Bereich dieselben); `own` nur je Bereich: eigene statt der allgemeinen. */
    data class Fields(
        val color: String = "purple", val customHex: String = "", val gradient: Boolean = true,
        val firstHex: String = hex(GRADIENTS[0].from), val secondHex: String = hex(GRADIENTS[0].to), val intensity: Int = 100, val own: Boolean = false,
    )

    /** Aufgeloeste Einstellung eines Bereichs: Flaechenfarbe(n), Intensitaet; bei 0 % gibt es nichts zu zeichnen. */
    data class Style(val rgb: Int, val rgb2: Int?, val intensity: Int, val name: String) {
        val enabled: Boolean get() = intensity > 0
    }

    fun hex(rgb: Int): String = "#%06x".format(rgb and 0xffffff)

    /** Eine eingegebene Farbe in der gespeicherten Form ("#rrggbb", klein), sonst "". */
    fun normHex(v: String?): String {
        var s = v.orEmpty().trim().lowercase()
        if (s.isNotEmpty() && !s.startsWith("#")) s = "#$s"
        return if (Regex("^#[0-9a-f]{6}$").matches(s)) s else ""
    }

    private fun parse(v: String?): Int? = normHex(v).takeIf { it.isNotEmpty() }?.drop(1)?.toInt(16)

    /** Einzelfarbe in gespeicherter Form: gleicht die eigene Farbe einer festen, gilt die feste. */
    private fun normalizedSingle(color: String?, customHex: String?): Pair<String, String> {
        val c = if (color in COLORS) color!! else "purple"
        val rgb = parse(customHex) ?: return c to ""
        COLORS.entries.firstOrNull { it.value == rgb }?.let { return it.key to "" }
        return c to hex(rgb)
    }

    private fun clampIntensity(n: Int) = n.coerceIn(0, 100)

    /** Felder tolerant: Unlesbares bekommt seinen Standard, ein Feld zieht kein anderes mit. */
    private fun normalize(f: Fields): Fields {
        val d = Fields()
        val (color, custom) = normalizedSingle(f.color, f.customHex)
        return f.copy(color = color, customHex = custom, firstHex = normHex(f.firstHex).ifEmpty { d.firstHex },
            secondHex = normHex(f.secondHex).ifEmpty { d.secondHex }, intensity = clampIntensity(f.intensity))
    }

    /** Die allgemeine Einstellung aus den gespeicherten Feldern. */
    fun general(p: AppPrefs): Fields =
        normalize(Fields(p.glowColor, p.glowCustomHex, p.glowGradient, p.glowFirstHex, p.glowSecondHex, p.glowIntensity))

    /** Die Einstellung eines Bereichs; ohne eigene zaehlen ihre Farben nicht (Standard). */
    fun area(p: AppPrefs, scope: Scope): Fields {
        val raw = p.glowAreas[scope.id] ?: return Fields()
        fun str(k: String) = (raw[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun bool(k: String) = (raw[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        if (bool("own") != true) return Fields()
        val d = Fields()
        val intensity = (raw["intensity"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }?.roundToInt() ?: d.intensity
        return normalize(Fields(str("color") ?: d.color, str("customHex").orEmpty(), bool("gradient") ?: d.gradient, str("firstHex").orEmpty(),
            str("secondHex").orEmpty(), intensity, own = true))
    }

    fun fields(p: AppPrefs, target: Scope?): Fields = if (target == null) general(p) else area(p, target)

    /** Staerkste Deckkraft der Flaeche bei dieser Intensitaet (0 bis 1): 85 %. */
    fun peak(intensity: Double): Double = intensity.coerceIn(0.0, 1.0) * 0.85

    /**
     * Eine Farbe als Flaechenfarbe: so weit abgedunkelt (alle Kanaele im selben Verhaeltnis, in 2-%-Schritten), dass weisse Schrift auf der staerksten
     * Stelle bei 100 % mindestens 4,5:1 hat. Die festen Farben und Verlaeufe liegen darunter und bleiben, wie sie sind.
     */
    fun surface(rgb: Int): Int {
        val strongest = peak(1.0)
        fun scale(c: Int, f: Double) = Accent.rgb(Math.round(Accent.r(c) * f).toInt(), Math.round(Accent.g(c) * f).toInt(), Math.round(Accent.b(c) * f).toInt())
        for (step in 0..45) {
            val shade = scale(rgb, 1 - step * 0.02)
            if (Accent.contrast(1.0, Accent.luminance(scale(shade, strongest))) >= 4.5) return shade
        }
        return Accent.rgb(Accent.r(rgb) / 10, Accent.g(rgb) / 10, Accent.b(rgb) / 10)
    }

    private fun colorName(rgb: Int) = COLORS.entries.firstOrNull { it.value == rgb }?.key ?: "custom-" + hex(rgb).drop(1)

    private fun style(f: Fields): Style {
        if (f.gradient) {
            val first = parse(f.firstHex) ?: GRADIENTS[0].from
            val second = parse(f.secondHex) ?: GRADIENTS[0].to
            return Style(surface(first), surface(second), f.intensity, colorName(first) + "+" + hex(surface(second)).drop(1))
        }
        val single = parse(f.customHex) ?: COLORS[f.color] ?: COLORS.getValue("purple")
        return Style(surface(single), null, f.intensity, colorName(single))
    }

    /** DIE Lesestelle: Farbe und Intensitaet aus der eigenen Einstellung des Bereichs, sonst aus der allgemeinen. */
    fun resolve(p: AppPrefs, scope: Scope): Style = area(p, scope).let { a -> style(if (a.own) a else general(p)) }

    /** Die Einstellung, wie sie unter einem Ziel gespeichert ist (Vorschau, auch wenn der Bereich sie gerade nicht verwendet). */
    fun styleOf(p: AppPrefs, target: Scope?): Style = style(fields(p, target))

    // ---------- Aendern (rein: liefert neue Einstellungen) ----------

    private fun areaJson(f: Fields): JsonObject = buildJsonObject {
        put("own", f.own); put("color", f.color); put("customHex", f.customHex); put("gradient", f.gradient)
        put("firstHex", f.firstHex); put("secondHex", f.secondHex); put("intensity", f.intensity)
    }

    private fun edit(p: AppPrefs, target: Scope?, change: (Fields) -> Fields): AppPrefs {
        if (target == null) {
            val f = normalize(change(general(p)))
            return p.copy(glowColor = f.color, glowCustomHex = f.customHex, glowGradient = f.gradient, glowFirstHex = f.firstHex,
                glowSecondHex = f.secondHex, glowIntensity = f.intensity)
        }
        val a = area(p, target)
        if (!a.own) return p // ohne eigene Einstellung gibt es fuer den Bereich nichts zu aendern
        return p.copy(glowAreas = p.glowAreas + (target.id to areaJson(normalize(change(a)).copy(own = true))))
    }

    /** Eigene Einstellung fuer einen Bereich: beim Einschalten beginnt sie mit der allgemeinen, beim Ausschalten wird sie verworfen. */
    fun setAreaOwn(p: AppPrefs, scope: Scope, own: Boolean): AppPrefs {
        if (area(p, scope).own == own) return p
        return if (own) p.copy(glowAreas = p.glowAreas + (scope.id to areaJson(general(p).copy(own = true)))) else p.copy(glowAreas = p.glowAreas - scope.id)
    }

    fun resetArea(p: AppPrefs, scope: Scope): AppPrefs = p.copy(glowAreas = p.glowAreas - scope.id)

    /** Alles auf den Standard. */
    fun reset(p: AppPrefs): AppPrefs = AppPrefs().let { d ->
        p.copy(glowIntensity = d.glowIntensity, glowGradient = d.glowGradient, glowFirstHex = d.glowFirstHex, glowSecondHex = d.glowSecondHex,
            glowColor = d.glowColor, glowCustomHex = d.glowCustomHex, glowAreas = emptyMap())
    }

    /** Feste Einzelfarbe; es gilt die Einzelfarbe, die Farben des Verlaufs bleiben gemerkt. */
    fun setColor(p: AppPrefs, target: Scope?, id: String): AppPrefs =
        if (id !in COLORS) p else edit(p, target) { it.copy(color = id, customHex = "", gradient = false) }

    /** Eigene Einzelfarbe ("#rrggbb"; anderes wird nicht uebernommen). */
    fun setCustomHex(p: AppPrefs, target: Scope?, v: String): AppPrefs =
        if (normHex(v).isEmpty()) p else edit(p, target) { f -> normalizedSingle(f.color, v).let { (c, h) -> f.copy(color = c, customHex = h, gradient = false) } }

    /** Farbverlauf an oder aus; Verlauf und Einzelfarbe bleiben beide gemerkt. */
    fun setGradient(p: AppPrefs, target: Scope?, on: Boolean): AppPrefs = edit(p, target) { it.copy(gradient = on) }

    /** Vorgegebener Verlauf; es gilt der Verlauf. */
    fun setPreset(p: AppPrefs, target: Scope?, id: String): AppPrefs {
        val preset = GRADIENTS.firstOrNull { it.id == id } ?: return p
        return edit(p, target) { it.copy(firstHex = hex(preset.from), secondHex = hex(preset.to), gradient = true) }
    }

    fun setFirstHex(p: AppPrefs, target: Scope?, v: String): AppPrefs = if (normHex(v).isEmpty()) p else edit(p, target) { it.copy(firstHex = normHex(v), gradient = true) }
    fun setSecondHex(p: AppPrefs, target: Scope?, v: String): AppPrefs = if (normHex(v).isEmpty()) p else edit(p, target) { it.copy(secondHex = normHex(v), gradient = true) }
    fun setIntensity(p: AppPrefs, target: Scope?, n: Int): AppPrefs = edit(p, target) { it.copy(intensity = clampIntensity(n)) }

    /** Ob irgendetwas vom Standard abweicht (der Knopf zum Zuruecksetzen hat sonst nichts zu tun). */
    fun isStandard(p: AppPrefs): Boolean = general(p) == Fields() && Scope.entries.none { area(p, it).own }

    /** Die gewaehlte feste Einzelfarbe (null bei einer eigenen) und der vorgegebene Verlauf, dem die Farben gleichen (null bei einem eigenen). */
    fun presetColor(p: AppPrefs, target: Scope?): String? = fields(p, target).let { if (parse(it.customHex) != null) null else it.color }
    fun presetGradient(p: AppPrefs, target: Scope?): Preset? = fields(p, target).let { f ->
        GRADIENTS.firstOrNull { it.from == parse(f.firstHex) && it.to == parse(f.secondHex) }
    }

    // ---------- Form des Lichts ----------

    /** Anteil der Deckkraft an Stufe index von count Stufen des Glockenabfalls (1 in der Mitte, 0 am Rand). */
    fun bellShare(index: Int, count: Int): Double {
        val floor = exp(-3.4)
        val t = index.toDouble() / maxOf(count - 1, 1)
        return (exp(-3.4 * t * t) - floor) / (1 - floor)
    }

    /** Die 15 Stufen eines Lichtflecks: Deckkraft und Lage (0..1). */
    fun bellStops(peak: Double): List<Pair<Double, Float>> = (0..14).map { i -> peak * bellShare(i, 15) to i / 14f }

    /** Reichweite jedes der beiden Scheine von oben und unten: 58 % der Hoehe, hoechstens limit (Telefon 600, sonst 760). */
    fun edgeReach(height: Float, limit: Float = 760f): Float = (height * 0.58f).coerceIn(0f, limit)

    /** Startseite: mit Banner reicht der Schein von unten nur bis unter dessen Unterkante (mindestens 160), ohne Banner so weit wie sonst. */
    fun homeReach(screen: Float, bannerBottom: Float?, limit: Float = 760f): Float =
        if (bannerBottom == null) limit else minOf(limit, maxOf(160f, screen - bannerBottom))
}
