package dev.jellycloud.player.ui.settings

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import dev.jellycloud.player.BuildConfig
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.Accent
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.Bitrate
import dev.jellycloud.player.core.Media
import dev.jellycloud.player.core.PlaybackRules
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.ui.shell.Avatar
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Die Seiten der Einstellungen (Vorlage: SettingsView+Account/+Playback/+Appearance.swift, AdminView.swift der Apple-App). Was der Player oder der
// Planer dieser App (noch) nicht auswertet, steht hier nicht: kein Schalter ohne Wirkung (Sprungweite, Standardgeschwindigkeit, verlustfreier Ton,
// Trailer; siehe Plan K15).

private fun AppModel.save(change: (AppPrefs) -> AppPrefs) = viewModelScope.launch { settings.update(change) }

// ---------- Konto ----------

@Composable
fun AccountSettingsPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val saved by model.savedAccounts.collectAsState()
    val active by model.account.collectAsState()
    var confirmSignOut by remember { mutableStateOf(false) }
    SettingsScaffold("Konto") {
        SectionTitle("Profile")
        SettingsGroup {
            saved.forEachIndexed { i, a ->
                if (i > 0) RowDivider()
                SettingsRow(a.displayName, subtitle = a.serverName + (if (a.id == active?.id) " · aktiv" else ""), leading = { Avatar(a, 34.dp) }) {
                    nav.push(Page.ProfileEdit(a.id))
                }
            }
            RowDivider()
            SettingsRow("Profil hinzufügen", icon = JcIcons.Plus) { model.beginAddAccount() }
        }
        SectionNote("Höchstens vier Profile auf diesem Gerät, über alle Server zusammen.")
        SettingsGroup {
            SettingsRow("Quick Connect", subtitle = "Ein anderes Gerät mit diesem Profil anmelden", icon = JcIcons.QuickConnect) { nav.push(Page.QuickConnectAuthorize) }
        }
        SettingsGroup {
            SettingsRow("Abmelden", icon = JcIcons.Logout, danger = true) { confirmSignOut = true }
        }
    }
    if (confirmSignOut) AlertDialog(
        onDismissRequest = { confirmSignOut = false },
        title = { Text("Abmelden?") },
        text = { Text("„${active?.displayName.orEmpty()}“ wird auf diesem Gerät abgemeldet. Gemerkte Stellen, Favoriten und Gesehenes bleiben auf dem Server.") },
        confirmButton = { TextButton({ confirmSignOut = false; model.signOut() }) { Text("Abmelden", color = JcTheme.Danger) } },
        dismissButton = { TextButton({ confirmSignOut = false }) { Text("Abbrechen", color = theme.text) } },
        containerColor = theme.surface2,
    )
}

// ---------- Player ----------

private val SUBTITLE_SIZES = listOf(0.6, 0.8, 1.0, 1.2, 1.5, 2.0)
private val VIDEO_FORMAT_NAMES = listOf("auto" to "Automatisch", "fit" to "Einpassen", "fill" to "Füllen", "stretch" to "Dehnen")

@Composable
fun PlayerSettingsPage() {
    val model = LocalAppModel.current
    val prefs by model.prefs.collectAsState()
    SettingsScaffold("Player") {
        SectionTitle("Bild")
        SettingsGroup {
            ChoiceRow("Standardbild", VIDEO_FORMAT_NAMES, PlaybackRules.videoFormat(prefs.videoFormat), { v -> model.save { it.copy(videoFormat = v) } })
        }
        SectionNote("Automatisch wählt je nach Video und Bildschirm Einpassen oder Füllen. Einpassen zeigt das ganze Bild mit schwarzen Rändern, Füllen schneidet es an den Rändern ab, Dehnen füllt den Bildschirm ganz. Im Player lässt es sich jederzeit umschalten.")

        SectionTitle("Ton")
        SettingsGroup {
            ChoiceRow("Tonsprache", AppPrefs.LANGUAGES, prefs.audioLanguage, { v -> model.save { it.copy(audioLanguage = v) } })
            PlainDivider()
            ToggleRow("Mehrkanalton behalten", prefs.keepSurround, { on -> model.save { it.copy(keepSurround = on) } })
        }
        SectionNote("Ohne „Mehrkanalton behalten“ nimmt der Player, wenn es sie gibt, die Stereo-Spur der gewählten Sprache. Mit ihm bleibt Surround erhalten, wenn dein Gerät oder Lautsprecher es wiedergibt. Tonformate, die dein Gerät nicht selbst wiedergibt, wandelt der Server um; das Bild bleibt dabei unverändert.")

        SectionTitle("Untertitel")
        val needsLanguage = Media.subtitleModeNeedsLanguage(prefs.subtitleMode)
        SettingsGroup {
            ChoiceRow("Untertitel", AppPrefs.SUBTITLE_MODES.map { it.code to it.name }, prefs.subtitleMode, { v -> model.save { it.copy(subtitleMode = v) } })
            PlainDivider()
            ChoiceRow("Untertitelsprache", AppPrefs.LANGUAGES.map { (code, name) -> code to if (code == "server") "Wie die Oberfläche" else name }, prefs.subtitleLanguage,
                { v -> model.save { it.copy(subtitleLanguage = v) } }, enabled = needsLanguage)
            PlainDivider()
            ChoiceRow("Untertitelstil", listOf(false to "Mit Kontur", true to "Mit Hintergrund"), prefs.subtitleBackground, { v -> model.save { it.copy(subtitleBackground = v) } })
            PlainDivider()
            val sizes = (SUBTITLE_SIZES + prefs.subtitleScale).distinct().sorted()
            ChoiceRow("Untertitelgröße", sizes.map { it to "${Math.round(it * 100)} %" }, prefs.subtitleScale, { v -> model.save { it.copy(subtitleScale = v) } })
        }
        SectionNote(listOfNotNull(AppPrefs.SUBTITLE_MODES.firstOrNull { it.code == prefs.subtitleMode }?.hint, AppPrefs.subtitleLanguageUnusedReason(prefs.subtitleMode)).joinToString(" "))

        SectionTitle("Qualität")
        SettingsGroup {
            ChoiceRow("Bitratengrenze", Bitrate.SETTING_STEPS.map { it to if (it == 0) "Automatisch" else "Höchstens $it Mbit/s" }, prefs.maxBitrateMbps,
                { v -> model.save { it.copy(maxBitrateMbps = v) } })
        }
        SectionNote("Automatisch: im Heimnetz ohne Grenze, über das Internet misst die App die Bandbreite zum Server und begrenzt die Datenrate darauf (so ruckelt es nicht). Hat der Server eine Grenze für Streaming über das Internet, hat sie außerhalb des Heimnetzes immer Vorrang. Ob direkt abgespielt oder transcodiert wird, steht auf der Seite des Films oder der Folge.")

        SectionTitle("Automatisch")
        SettingsGroup {
            ToggleRow("Nächste Folge automatisch", prefs.autoPlayNext, { on -> model.save { it.copy(autoPlayNext = on) } })
        }

        SectionTitle("Andere Geräte")
        SettingsGroup {
            ToggleRow("„Auf diesem Gerät fortsetzen“ anzeigen", prefs.showHandoff, { on -> model.save { it.copy(showHandoff = on) } })
        }
        SectionNote("Läuft auf einem anderen Gerät deines Kontos gerade ein Film oder eine Folge, bietet die Startseite an, hier an derselben Stelle weiterzuschauen; dort hält die Wiedergabe dann an. Die gemerkten Stellen gleicht Jellyfin unabhängig davon weiter zwischen deinen Geräten ab.")

        SectionTitle("Überspringen")
        val modes = AppPrefs.SKIP_MODES
        val noButton = modes.filter { it.first != "button" }
        val auto = listOf("Intro", "Outro", "Recap", "Preview").any { PlaybackRules.skipMode(prefs, it) == "auto" }
        SettingsGroup {
            ChoiceRow("Intro", modes, PlaybackRules.skipMode(prefs, "Intro"), { v -> model.save { it.copy(skipIntro = v) } })
            PlainDivider()
            ChoiceRow("Abspann", modes, PlaybackRules.skipMode(prefs, "Outro"), { v -> model.save { it.copy(skipOutro = v) } })
            PlainDivider()
            // Rueckblick und Vorschau haben keinen Knopf (player-rules.js): nur Automatisch oder Aus
            ChoiceRow("Rückblick", noButton, PlaybackRules.skipMode(prefs, "Recap"), { v -> model.save { it.copy(skipRecap = v) } })
            PlainDivider()
            ChoiceRow("Vorschau", noButton, PlaybackRules.skipMode(prefs, "Preview"), { v -> model.save { it.copy(skipPreview = v) } })
            PlainDivider()
            ChoiceRow("Automatisch springen", AppPrefs.SKIP_DELAYS, PlaybackRules.skipDelay(prefs), { v -> model.save { it.copy(skipDelay = v) } }, enabled = auto)
        }
        SectionNote("Der Server liefert die Abschnitte (Medien-Segmente, z. B. mit dem Plugin „Intro Skipper“). Bei „Automatisch“ läuft im Knopf eine Füllung und der Player springt nach der gewählten Zeit von selbst weiter; ein Tipp auf den Knopf springt sofort. Springst du zurück, bekommst du nur den Knopf." +
            if (auto) "" else " „Automatisch springen“ gilt nur für Abschnitte auf „Automatisch“.")
    }
}

// ---------- Erscheinungsbild ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceSettingsPage() {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val prefs by model.prefs.collectAsState()
    SettingsScaffold("Erscheinungsbild") {
        SectionTitle("Design")
        SettingsGroup {
            ChoiceRow("Design", ThemeName.entries.map { it.id to it.title }, ThemeName.stored(prefs.theme).id, { v -> model.save { it.copy(theme = v) } })
            PlainDivider()
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Akzentfarbe", style = JcType.body, color = theme.text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Accent.SWATCHES.forEach { s ->
                        val selected = prefs.accentHex.equals(s.hex, ignoreCase = true)
                        val color = Color(android.graphics.Color.parseColor(s.hex))
                        Box(
                            Modifier.size(40.dp).background(color, CircleShape)
                                .then(if (selected) Modifier.border(2.dp, theme.text, CircleShape).padding(3.dp) else Modifier)
                                .clickable(role = Role.RadioButton) { model.save { it.copy(accentHex = s.hex) } }
                                .semantics { contentDescription = s.name; this.selected = selected },
                            contentAlignment = Alignment.Center,
                        ) {
                            val light = android.graphics.Color.luminance(android.graphics.Color.parseColor(s.hex)) > 0.42f
                            if (selected) Icon(JcIcons.Check, null, tint = if (light) Color(0xff12131a) else Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        GlowSection()
        SectionTitle("Spoilerschutz")
        SettingsGroup {
            ToggleRow("Nächste Folge ohne Vorschau", prefs.spoilerProtection, { on -> model.save { it.copy(spoilerProtection = on) } },
                detail = "Die Karte „Nächste Folge“ im Player zeigt bei ungesehenen Folgen kein Bild und keine Beschreibung")
        }
        SectionNote("Die Bewegung der App folgt „Animationen entfernen“ des Systems (Bedienungshilfen).")
    }
}

// ---------- Info ----------

@Composable
fun InfoSettingsPage() = InfoSettingsContent()

/**
 * Updates in der App (K19): Suchen, Laden mit Pruefung, Installieren ueber Android; automatisch gesucht wird hoechstens zweimal am Tag beim Start
 * (abschaltbar). Geladen und installiert wird nur auf den Tipp des Nutzers.
 */
@Composable
private fun UpdateSection() {
    val model = LocalAppModel.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by model.updater.state.collectAsState()
    val prefs by model.prefs.collectAsState()
    val check: () -> Unit = { scope.launch { model.updater.check() } }
    SettingsGroup {
        when (val s = state) {
            is dev.jellycloud.player.app.AppUpdater.State.Available -> SettingsRow("Version ${s.release.version} installieren",
                subtitle = "Lädt die neue Fassung, prüft sie und übergibt sie an Android", icon = JcIcons.Download, onClick = {
                    scope.launch {
                        // Darf die App noch keine Apps installieren, fuehrt Android selbst zu der Erlaubnis und dann zur Installation
                        val file = model.updater.download(s.release) ?: return@launch
                        model.updater.install(s.release, file)
                    }
                })
            is dev.jellycloud.player.app.AppUpdater.State.Downloading -> InfoRow("Version ${s.release.version}", "Lädt … ${(s.share * 100).toInt()} %")
            is dev.jellycloud.player.app.AppUpdater.State.Installing -> InfoRow("Version ${s.release.version}", "Android fragt nach der Installation")
            is dev.jellycloud.player.app.AppUpdater.State.Failed -> SettingsRow("Noch einmal versuchen", subtitle = s.message, icon = JcIcons.Refresh,
                onClick = check)
            dev.jellycloud.player.app.AppUpdater.State.Checking -> InfoRow("Nach Updates suchen", "Sucht …")
            dev.jellycloud.player.app.AppUpdater.State.UpToDate -> SettingsRow("Nach Updates suchen", subtitle = "Du hast die neueste Version.",
                icon = JcIcons.Refresh, onClick = check)
            dev.jellycloud.player.app.AppUpdater.State.Idle -> SettingsRow("Nach Updates suchen", icon = JcIcons.Refresh, onClick = check)
        }
        PlainDivider()
        ToggleRow("Automatisch suchen", prefs.autoUpdateCheck, { on -> scope.launch { model.settings.update { it.copy(autoUpdateCheck = on) } } },
            detail = "Beim Start, höchstens zweimal am Tag")
    }
    SectionNote("Neue Versionen kommen aus den Releases von Jellycloud auf GitHub. Vor der Installation prüft die App Größe und Prüfsumme der Datei, und Android fragt dich.")
}

@Composable
private fun InfoSettingsContent() {
    val model = LocalAppModel.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var imageBytes by remember { mutableStateOf<Long?>(null) }
    var hasLog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            imageBytes = runCatching { SingletonImageLoader.get(context).diskCache?.size }.getOrNull()
            hasLog = model.playbackLog.file?.exists() == true
        }
    }
    SettingsScaffold("Info") {
        SettingsGroup {
            InfoRow("Version", "${context.getString(dev.jellycloud.player.R.string.app_name)} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            PlainDivider()
            InfoRow("Gerät", listOfNotNull(Build.MANUFACTURER?.replaceFirstChar { it.uppercase() }, Build.MODEL).joinToString(" "))
            PlainDivider()
            InfoRow("Android", Build.VERSION.RELEASE.orEmpty())
        }
        SectionNote("Jellycloud ist ein nativer Jellyfin-Client mit integrierter Medienwiedergabe und optionaler Seerr-Anbindung.")

        SectionTitle("Updates")
        UpdateSection()

        SectionTitle("Wiedergabe-Protokoll")
        SettingsGroup {
            SettingsRow("Protokoll teilen", subtitle = if (hasLog) "Letzte Wiedergabe" else "Noch keine Wiedergabe", icon = JcIcons.External,
                onClick = if (!hasLog) null else ({
                    scope.launch {
                        val text = withContext(Dispatchers.IO) { runCatching { model.playbackLog.file?.readText() }.getOrNull() } ?: return@launch
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Jellycloud Wiedergabe-Protokoll").putExtra(Intent.EXTRA_TEXT, text)
                        runCatching { context.startActivity(Intent.createChooser(send, "Protokoll teilen")) }
                    }
                }))
        }
        SectionNote("Hält fest, wie die letzte Wiedergabe verlief und warum sie endete. Adressen und Zugangsdaten sind geschwärzt, Titel stehen nicht darin. Es bleibt auf dem Gerät, bis du es teilst.")

        SectionTitle("Bildspeicher")
        SettingsGroup {
            InfoRow("Belegt", imageBytes?.let { if (it <= 0) "leer" else "%.1f MB".format(java.util.Locale.GERMAN, it / 1_048_576.0) } ?: "Wird ermittelt …")
            PlainDivider()
            SettingsRow("Bildspeicher leeren", icon = JcIcons.Trash, onClick = {
                scope.launch {
                    val loader = SingletonImageLoader.get(context)
                    loader.memoryCache?.clear()
                    imageBytes = withContext(Dispatchers.IO) { runCatching { loader.diskCache?.clear(); loader.diskCache?.size }.getOrNull() }
                }
            })
        }
        SectionNote("Bilder lädt die App bei Bedarf wieder vom Server.")
    }
}

// ---------- Admin ----------

/** Nur fuer Administratoren des Jellyfin-Servers: Angaben zu Netz, Jellyfin und Seerr (Vorlage: AdminView.swift, Build 94). */
@Composable
fun AdminSettingsPage() {
    val model = LocalAppModel.current
    val client by model.client.collectAsState()
    val account by model.account.collectAsState()
    val connection by model.seerr.connection.collectAsState()
    val seerrUser by model.seerr.user.collectAsState()
    var network by remember { mutableStateOf<Bitrate.Network?>(null) }
    LaunchedEffect(client) {
        val c = client ?: return@LaunchedEffect
        network = try { model.homeNetwork.limits(c) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    SettingsScaffold("Admin") {
        SectionTitle("Netz")
        SettingsGroup {
            InfoRow("Einstufung", network?.let { if (it.home) "Heimnetz" else "Extern" } ?: "Wird geprüft …")
            PlainDivider()
            InfoRow("Grenze des Servers", network?.let { n ->
                when {
                    n.home -> "Gilt im Heimnetz nicht"
                    n.limitBps > 0 -> "%.1f Mbit/s".format(java.util.Locale.GERMAN, n.limitBps / 1_000_000.0)
                    else -> "Keine"
                }
            } ?: "–")
        }
        SectionNote("Im Heimnetz setzt die App keine eigene Grenze; über das Internet gilt die Grenze des Servers für Streaming über das Internet immer.")

        SectionTitle("Jellyfin")
        SettingsGroup {
            InfoRow("Server", account?.serverName ?: "–")
            PlainDivider()
            InfoRow("Adresse", client?.baseUrl ?: "–", below = true)
            PlainDivider()
            InfoRow("Konto", (account?.userName ?: "–") + " · Administrator")
        }

        SectionTitle("Seerr")
        SettingsGroup {
            val saved = account?.seerr
            if (saved == null) InfoRow("Stand", "Nicht verbunden") else {
                InfoRow("Adresse", saved.url, below = true)
                PlainDivider()
                InfoRow("Konto", seerrUser?.let { "${it.displayName} · Nr. ${it.id}" } ?: "–")
                PlainDivider()
                InfoRow("Rechte", seerrUser?.let { rights(it.permissions) } ?: "–", below = true)
                PlainDivider()
                InfoRow("Stand", when (connection.status) {
                    SeerrHub.Status.CONNECTED -> "Verbunden"
                    SeerrHub.Status.UNAUTHORIZED -> "Anmeldung abgelaufen"
                    SeerrHub.Status.UNREACHABLE -> "Nicht erreichbar" + (connection.message?.let { " ($it)" } ?: "")
                    else -> "Wird geprüft …"
                }, below = connection.status == SeerrHub.Status.UNREACHABLE)
            }
        }
    }
}

/** Rechte eines Seerr-Kontos in Worten. */
private fun rights(perms: Long): String {
    val p = SeerrState.Permission
    if ((perms and p.ADMIN) != 0L) return "Administrator"
    return listOfNotNull(
        "Anfragen".takeIf { SeerrState.canRequest(perms, true) || SeerrState.canRequest(perms, false) },
        "Anfragen verwalten".takeIf { SeerrState.canManageRequests(perms) },
        "Alle Anfragen sehen".takeIf { SeerrState.canViewAllRequests(perms) && !SeerrState.canManageRequests(perms) },
        "Probleme melden".takeIf { SeerrState.has(perms, p.CREATE_ISSUES) },
        "Probleme verwalten".takeIf { SeerrState.has(perms, p.MANAGE_ISSUES) },
    ).joinToString(", ").ifEmpty { "Keine" }
}

/** Schriftzug des aktiven Profils oben auf der ersten Seite: Kreis, Name, Server und Adresse. */
@Composable
fun AccountHeader(onClick: () -> Unit) {
    val model = LocalAppModel.current
    val active by model.account.collectAsState()
    SettingsRow(active?.displayName ?: "Konto", subtitle = active?.let { "${it.serverName} · ${it.url}" } ?: "Nicht angemeldet",
        leading = { Avatar(active, 34.dp) }, onClick = onClick)
}
