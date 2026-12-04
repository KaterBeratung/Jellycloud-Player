package dev.jellycloud.player.core

import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

// Uebernahme aus der Capacitor-App (K19): ersetzt die native App die alte als Update (gleiche Kennung dev.jellycloud.player, gleicher Schluessel),
// liegt deren Konfiguration noch im Ordner der App: `securestore-jellycloud.config.bin` in noBackupFilesDir, verschluesselt von SecureStorePlugin.java
// (AES-256-GCM, Schluessel "dev.jellycloud.player.securestore.v1" im Android Keystore, Name des Eintrags als zusaetzlich authentisierte Daten). Darin
// steht die Konfiguration der Web-Schicht (src/shared/config-core.js): Profile (`servers`) mit Token ("plain:" + Base64, codec von jc-web.js), Seerr je
// Profil, Einstellungen. Uebernommen wird einmal, beim ersten Start ohne eigene Profile; danach heisst die Datei ".imported" (nichts geht verloren).

object LegacyImport {
    const val FILE = "securestore-jellycloud.config.bin"
    private const val KEY = "jellycloud.config"
    private const val ALIAS = "dev.jellycloud.player.securestore.v1"

    /** Woher die alte Konfiguration kommt (Tests geben Text unmittelbar). */
    interface Source {
        /** Der Text der Konfiguration oder null (keine da, nicht lesbar). */
        fun read(): String?
        /** Nach der Uebernahme: die Datei beiseitelegen. */
        fun done()
    }

    /** Die Datei der alten App auf dem Geraet, entschluesselt mit ihrem Schluessel im Keystore. */
    class DeviceSource(private val dir: File) : Source {
        private val file get() = File(dir, FILE)
        override fun read(): String? {
            if (!file.exists()) return null
            return runCatching { decrypt(file.readBytes()) }.getOrNull()
        }
        override fun done() {
            val aside = File(dir, "$FILE.imported")
            aside.delete()
            if (!file.renameTo(aside)) file.delete()
        }

        private fun decrypt(blob: ByteArray): String? {
            if (blob.size < 2 || blob[0].toInt() != 1) return null
            val ivLen = blob[1].toInt() and 0xff
            if (ivLen < 12 || blob.size < 2 + ivLen + 16) return null
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = ks.getKey(ALIAS, null) as? SecretKey ?: return null
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 2, ivLen))
            c.updateAAD(KEY.toByteArray(Charsets.UTF_8))
            return String(c.doFinal(blob, 2 + ivLen, blob.size - 2 - ivLen), Charsets.UTF_8)
        }
    }

    fun deviceSource(context: Context): Source = DeviceSource(context.noBackupFilesDir)

    /** Was aus der alten Konfiguration uebernommen wird. */
    data class Result(val accounts: List<StoredAccount>, val activeId: String?, val prefs: (AppPrefs) -> AppPrefs)

    /** Token und Seerr-Sitzung lagen als "plain:" + Base64 (UTF-8); anderes (etwa verschluesselt mit DPAPI) laesst sich hier nicht lesen. */
    @OptIn(ExperimentalEncodingApi::class)
    fun decodeSecret(stored: String?): String? {
        if (stored == null || !stored.startsWith("plain:")) return null
        return runCatching { Base64.decode(stored.removePrefix("plain:")).toString(Charsets.UTF_8) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
    private fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

    /**
     * Liest die Konfiguration der alten App. Ein Profil ohne lesbares Token faellt weg (es muesste sich ohnehin neu anmelden); hoechstens vier.
     * Unbekanntes und Unlesbares wird uebergangen, nie geraten.
     */
    fun parse(text: String): Result? {
        val root = runCatching { JellyJson.parseToJsonElement(text.removePrefix("﻿")).jsonObject }.getOrNull() ?: return null
        val deviceId = root.str("deviceId")?.takeIf { it.isNotBlank() }
        val servers = (root["servers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val accounts = servers.mapNotNull { s ->
            val url = s.str("url")?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return@mapNotNull null
            val userId = s.str("userId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val token = decodeSecret(s.str("token")) ?: return@mapNotNull null
            val seerr = s.obj("seerr")?.let { z ->
                val zurl = z.str("url")?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return@let null
                val cookie = decodeSecret(z.str("secret")) ?: return@let null
                SeerrAccount(zurl, cookie, z.str("userName").orEmpty(), z.str("jellyfinUserId")?.takeIf { it.isNotBlank() })
            }
            val legacyId = s.str("id")
            legacyId to StoredAccount(
                url = url, serverName = s.str("name").orEmpty().ifBlank { ServerAddress.display(url) }, userId = userId,
                userName = s.str("userName").orEmpty(), token = token, alias = s.str("label")?.trim()?.takeIf { it.isNotEmpty() }?.take(40),
                // Dieselbe Geraetekennung wie bisher: das Token gehoert beim Server zu ihr
                deviceId = deviceId ?: AccountStore.newDeviceId(), serverId = s.str("serverId")?.takeIf { it.isNotBlank() }, seerr = seerr,
            )
        }.distinctBy { it.second.id }.take(AccountStore.MAX_PROFILES)
        val activeLegacy = root.str("activeServerId")
        val activeId = accounts.firstOrNull { it.first == activeLegacy }?.second?.id ?: accounts.firstOrNull()?.second?.id
        val settings = root.obj("settings")
        val rowsByLegacy = root.obj("homeRowsByProfile")
        val rows = accounts.mapNotNull { (legacyId, a) ->
            val r = legacyId?.let { rowsByLegacy?.obj(it) } ?: return@mapNotNull null
            val setup = HomeRowSetup(
                order = (r["order"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
                hidden = (r["hidden"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
            )
            a.id to setup
        }.toMap()
        return Result(accounts.map { it.second }, activeId) { p -> applySettings(p, settings, rows) }
    }

    /** Die Einstellungen, die die native App kennt; Werte ausserhalb der erlaubten Wahl bleiben beim Standard. */
    private fun applySettings(p: AppPrefs, s: JsonObject?, rows: Map<String, HomeRowSetup>): AppPrefs {
        var out = p.copy(homeRowsByProfile = p.homeRowsByProfile + rows)
        if (s == null) return out
        s.obj("appearance")?.let { a ->
            a.str("theme")?.let { t -> out = out.copy(theme = ThemeIds.stored(t)) }
            a.str("accent")?.let { h -> Glow.normHex(h).takeIf { it.isNotEmpty() }?.let { out = out.copy(accentHex = it) } }
        }
        s.obj("general")?.bool("spoilerProtection")?.let { out = out.copy(spoilerProtection = it) }
        s.obj("player")?.let { pl ->
            pl.str("audioLanguage")?.let { out = out.copy(audioLanguage = it.take(12)) }
            pl.str("subtitleLanguage")?.let { out = out.copy(subtitleLanguage = it.take(12)) }
            pl.str("subtitleMode")?.takeIf { it in setOf("server", "off", "forced", "always", "smart") }?.let { out = out.copy(subtitleMode = it) }
            pl.int("maxBitrateMbps")?.takeIf { it in 0..1000 }?.let { out = out.copy(maxBitrateMbps = it) }
            pl.bool("allowTranscode")?.let { out = out.copy(allowTranscode = it) }
            pl.bool("autoplayNext")?.let { out = out.copy(autoPlayNext = it) }
            pl.bool("keepSurround")?.let { out = out.copy(keepSurround = it) }
            pl.bool("showHandoff")?.let { out = out.copy(showHandoff = it) }
            pl.str("skipIntro")?.takeIf { it in setOf("button", "auto", "off") }?.let { out = out.copy(skipIntro = it) }
            pl.str("skipOutro")?.takeIf { it in setOf("button", "auto", "off") }?.let { out = out.copy(skipOutro = it) }
            pl.str("skipRecap")?.takeIf { it in setOf("auto", "off") }?.let { out = out.copy(skipRecap = it) }
            pl.str("skipPreview")?.takeIf { it in setOf("auto", "off") }?.let { out = out.copy(skipPreview = it) }
            pl.int("skipDelay")?.takeIf { it in setOf(0, 3, 5, 8, 10) }?.let { out = out.copy(skipDelay = it) }
            pl.str("videoFormat")?.takeIf { it in setOf("auto", "fit", "fill", "stretch") }?.let { out = out.copy(videoFormat = it) }
            pl.num("subtitleScale")?.takeIf { it in 0.5..2.5 }?.let { out = out.copy(subtitleScale = it) }
        }
        s.obj("home")?.let { h ->
            h.bool("hero")?.let { out = out.copy(homeHero = it) }
            h.int("heroSlides")?.takeIf { it in 1..12 }?.let { out = out.copy(heroSlides = it) }
            h.str("rankingWindow")?.takeIf { it in setOf("day", "week", "month", "all") }?.let { out = out.copy(rankingWindow = it) }
        }
        s.obj("glow")?.let { g ->
            g.int("intensity")?.let { out = out.copy(glowIntensity = it.coerceIn(0, 100)) }
            g.bool("gradient")?.let { out = out.copy(glowGradient = it) }
            g.str("firstHex")?.let { Glow.normHex(it).takeIf { h -> h.isNotEmpty() }?.let { h -> out = out.copy(glowFirstHex = h) } }
            g.str("secondHex")?.let { Glow.normHex(it).takeIf { h -> h.isNotEmpty() }?.let { h -> out = out.copy(glowSecondHex = h) } }
            g.str("color")?.takeIf { it in Glow.COLORS }?.let { out = out.copy(glowColor = it) }
            g.str("customHex")?.let { out = out.copy(glowCustomHex = Glow.normHex(it)) }
            // Bereiche wie in glow.js; core/Glow liest sie ebenso tolerant
            g.obj("areas")?.let { areas -> out = out.copy(glowAreas = areas.mapNotNull { (k, v) -> (v as? JsonObject)?.let { k to it } }.toMap()) }
        }
        return out
    }

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

    /** Designs: wie ThemeName.stored (das helle "daylight" wurde Midnight Blue), ohne die Oberflaeche zu kennen. */
    private object ThemeIds {
        private val known = setOf("midnight", "graphite", "amoled", "midnightBlue")
        fun stored(raw: String): String = if (raw == "daylight") "midnightBlue" else raw.takeIf { it in known } ?: AppPrefs.DEFAULT_THEME
    }
}
