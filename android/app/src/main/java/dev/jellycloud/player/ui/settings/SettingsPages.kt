package dev.jellycloud.player.ui.settings

import dev.jellycloud.player.core.UiLanguage
import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import dev.jellycloud.player.BuildConfig
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.AppUpdater
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.Accent
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.Bitrate
import dev.jellycloud.player.core.ConnectionLog
import dev.jellycloud.player.core.Media
import dev.jellycloud.player.core.PlaybackRules
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.design.focusMemorySlot
import dev.jellycloud.player.design.primaryFocus
import dev.jellycloud.player.ui.shell.Avatar
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.SignOutDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    val client by model.client.collectAsState()
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    SettingsScaffold(stringResource(R.string.account), SettingsCategory.ACCOUNT.aside(accountLine())) {
        SectionTitle(stringResource(R.string.profiles))
        SettingsGroup(stringResource(R.string.profiles_limit)) {
            saved.forEachIndexed { i, a ->
                if (i > 0) RowDivider()
                // Eine lange Adresse kuerzt in der Mitte
                val on = a.id == active?.id
                SettingsRow(a.displayName, subtitle = a.place(client?.baseUrl.takeIf { on }) + (if (on) " · " + stringResource(R.string.active) else ""),
                    leading = { Avatar(a, 34.dp) }, subtitleMiddle = true, modifier = Modifier.focusMemorySlot("profile-$i")) {
                    nav.push(Page.ProfileEdit(a.id))
                }
            }
            RowDivider()
            SettingsRow(stringResource(R.string.profile_add), icon = JcIcons.Plus) { model.beginAddAccount() }
        }
        SettingsGroup {
            SettingsRow("Quick Connect", subtitle = stringResource(R.string.qc_other_device), icon = JcIcons.QuickConnect,
                modifier = Modifier.focusMemorySlot("quickConnect")) { nav.push(Page.QuickConnectAuthorize) }
        }
        SettingsGroup {
            SettingsRow(stringResource(R.string.sign_out), icon = JcIcons.Logout, danger = true) { confirmSignOut = true }
        }
    }
    if (confirmSignOut) SignOutDialog { confirmSignOut = false }
}

// ---------- Player ----------

private val SUBTITLE_SIZES = listOf(0.6, 0.8, 1.0, 1.2, 1.5, 2.0)

@Composable
fun PlayerSettingsPage() {
    val model = LocalAppModel.current
    val prefs by model.prefs.collectAsState()
    val videoFormats = listOf("auto" to stringResource(R.string.automatic), "fit" to stringResource(R.string.video_fit),
        "fill" to stringResource(R.string.video_fill), "stretch" to stringResource(R.string.video_stretch))
    SettingsScaffold("Player", SettingsCategory.PLAYER.aside()) {
        SectionTitle(stringResource(R.string.video))
        SettingsGroup(stringResource(R.string.video_format_note)) {
            ChoiceRow(stringResource(R.string.default_aspect), videoFormats, PlaybackRules.videoFormat(prefs.videoFormat), { v -> model.save { it.copy(videoFormat = v) } })
        }

        SectionTitle(stringResource(R.string.audio))
        SettingsGroup(stringResource(R.string.keep_surround_note)) {
            ChoiceRow(stringResource(R.string.audio_language), AppPrefs.LANGUAGES, prefs.audioLanguage, { v -> model.save { it.copy(audioLanguage = v) } })
            PlainDivider()
            ToggleRow(stringResource(R.string.keep_surround), prefs.keepSurround, { on -> model.save { it.copy(keepSurround = on) } })
        }

        SectionTitle(stringResource(R.string.subtitles))
        val needsLanguage = Media.subtitleModeNeedsLanguage(prefs.subtitleMode)
        SettingsGroup(listOfNotNull(AppPrefs.SUBTITLE_MODES.firstOrNull { it.code == prefs.subtitleMode }?.hint, AppPrefs.subtitleLanguageUnusedReason(prefs.subtitleMode)).joinToString(" ")) {
            ChoiceRow(stringResource(R.string.subtitles), AppPrefs.SUBTITLE_MODES.map { it.code to it.name }, prefs.subtitleMode, { v -> model.save { it.copy(subtitleMode = v) } })
            PlainDivider()
            ChoiceRow(stringResource(R.string.subtitle_language), AppPrefs.LANGUAGES.map { (code, name) -> code to if (code == "server") stringResource(R.string.same_as_app) else name }, prefs.subtitleLanguage,
                { v -> model.save { it.copy(subtitleLanguage = v) } }, enabled = needsLanguage)
            PlainDivider()
            ChoiceRow(stringResource(R.string.subtitle_style), listOf(false to stringResource(R.string.subtitle_outline), true to stringResource(R.string.subtitle_background)), prefs.subtitleBackground, { v -> model.save { it.copy(subtitleBackground = v) } })
            PlainDivider()
            val sizes = (SUBTITLE_SIZES + prefs.subtitleScale).distinct().sorted()
            ChoiceRow(stringResource(R.string.subtitle_size), sizes.map { it to stringResource(R.string.percent, Math.round(it * 100)) }, prefs.subtitleScale, { v -> model.save { it.copy(subtitleScale = v) } })
        }

        SectionTitle(stringResource(R.string.quality))
        SettingsGroup(stringResource(R.string.bitrate_note)) {
            ChoiceRow(stringResource(R.string.bitrate_limit), PlaybackRules.qualitySettings(prefs.maxBitrateMbps), prefs.maxBitrateMbps, { v -> model.save { it.copy(maxBitrateMbps = v) } })
        }

        SectionTitle(stringResource(R.string.automatic))
        SettingsGroup {
            ToggleRow(stringResource(R.string.autoplay_next), prefs.autoPlayNext, { on -> model.save { it.copy(autoPlayNext = on) } })
        }

        SectionTitle(stringResource(R.string.other_devices))
        // Der Fernseher hat keine Kapsel ueber einer Reiterleiste, sondern den Knopf in der oberen Leiste (`TvHandoffOffer`)
        SettingsGroup(stringResource(if (LocalLayout.current.isTV) R.string.handoff_note_tv else R.string.handoff_note)) {
            ToggleRow(stringResource(R.string.show_handoff), prefs.showHandoff, { on -> model.save { it.copy(showHandoff = on) } })
        }

        SectionTitle(stringResource(R.string.skip))
        val modes = AppPrefs.SKIP_MODES
        val noButton = modes.filter { it.first != "button" }
        val auto = listOf("Intro", "Outro", "Recap", "Preview").any { PlaybackRules.skipMode(prefs, it) == "auto" }
        SettingsGroup(stringResource(R.string.skip_note) + if (auto) "" else " " + stringResource(R.string.skip_note_auto)) {
            ChoiceRow("Intro", modes, PlaybackRules.skipMode(prefs, "Intro"), { v -> model.save { it.copy(skipIntro = v) } })
            PlainDivider()
            ChoiceRow(stringResource(R.string.skip_credits), modes, PlaybackRules.skipMode(prefs, "Outro"), { v -> model.save { it.copy(skipOutro = v) } })
            PlainDivider()
            // Rueckblick und Vorschau haben keinen Knopf (player-rules.js): nur Automatisch oder Aus
            ChoiceRow(stringResource(R.string.skip_recap), noButton, PlaybackRules.skipMode(prefs, "Recap"), { v -> model.save { it.copy(skipRecap = v) } })
            PlainDivider()
            ChoiceRow(stringResource(R.string.skip_preview), noButton, PlaybackRules.skipMode(prefs, "Preview"), { v -> model.save { it.copy(skipPreview = v) } })
            PlainDivider()
            ChoiceRow(stringResource(R.string.auto_skip), AppPrefs.SKIP_DELAYS, PlaybackRules.skipDelay(prefs), { v -> model.save { it.copy(skipDelay = v) } }, enabled = auto)
        }
    }
}

// ---------- Erscheinungsbild ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceSettingsPage() {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val prefs by model.prefs.collectAsState()
    SettingsScaffold(stringResource(R.string.appearance), SettingsCategory.APPEARANCE.aside()) {
        SectionTitle(stringResource(R.string.design))
        SettingsGroup {
            ChoiceRow(stringResource(R.string.design), ThemeName.entries.map { it.id to it.title }, ThemeName.stored(prefs.theme).id, { v -> model.save { it.copy(theme = v) } })
            PlainDivider()
            Column(Modifier.fillMaxWidth().settingsBlock().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.accent_color), style = MaterialTheme.typography.bodyLarge, color = theme.text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Accent.SWATCHES.forEach { s ->
                        Swatch(listOf(Color(android.graphics.Color.parseColor(s.hex))), s.name, prefs.accentHex.equals(s.hex, ignoreCase = true)) {
                            model.save { it.copy(accentHex = s.hex) }
                        }
                    }
                }
            }
        }
        GlowSection()
        SectionTitle(stringResource(R.string.spoiler_protection))
        SettingsGroup {
            ToggleRow(stringResource(R.string.spoiler_next), prefs.spoilerProtection, { on -> model.save { it.copy(spoilerProtection = on) } },
                detail = stringResource(R.string.spoiler_detail))
        }
        // Gilt fuer die ganze Seite, nicht fuer den Spoilerschutz: bleibt ein eigener Hinweis am Ende
        SectionNote(stringResource(R.string.motion_note))
    }
}

// ---------- Mediatheken ----------

/**
 * "Filter und Sortierung merken" je Profil (Apple Build 115.4): zeigt und aendert dieselbe Antwort wie die Frage in der Kapsel (Handy und Tablet); auf
 * dem Fernseher gibt es nur ihn. Standard aus; aus verwirft die gemerkte Auswahl.
 */
@Composable
fun LibrariesSettingsPage() {
    val model = LocalAppModel.current
    val prefs by model.prefs.collectAsState()
    val active by model.account.collectAsState()
    SettingsScaffold(stringResource(R.string.libraries), SettingsCategory.LIBRARIES.aside()) {
        SettingsGroup(stringResource(R.string.remember_filters_note)) {
            ToggleRow(stringResource(R.string.remember_filters), prefs.libraryFilters(active?.id).remember == true, { on -> model.libraryFilters.setRemembering(on) })
        }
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
    val scope = rememberCoroutineScope()
    val state by model.updater.state.collectAsState()
    val prefs by model.prefs.collectAsState()
    val check = model::checkForUpdate
    val line = when (val s = state) {
        // Darf die App noch keine Apps installieren, fuehrt Android selbst zu der Erlaubnis und dann zur Installation
        is AppUpdater.State.Available -> UpdateLine(stringResource(R.string.update_install, s.release.version), stringResource(R.string.update_install_detail),
            JcIcons.Download) { model.installUpdate(s.release) }
        is AppUpdater.State.Downloading -> UpdateLine("Version ${s.release.version}", stringResource(R.string.update_loading, (s.share * 100).toInt()), JcIcons.Download)
        is AppUpdater.State.Installing -> UpdateLine("Version ${s.release.version}", stringResource(R.string.update_installing), JcIcons.Download)
        is AppUpdater.State.Failed -> UpdateLine(stringResource(R.string.update_retry), s.message, JcIcons.Refresh, check)
        is AppUpdater.State.Checking -> UpdateLine(stringResource(R.string.check_updates), stringResource(R.string.update_searching), JcIcons.Refresh)
        AppUpdater.State.UpToDate -> UpdateLine(stringResource(R.string.check_updates), stringResource(R.string.update_current), JcIcons.Refresh, check)
        AppUpdater.State.Idle -> UpdateLine(stringResource(R.string.check_updates), null, JcIcons.Refresh, check)
    }
    // Gab es beim Oeffnen schon ein Update (Kapsel oben rechts), beginnt der Fokus der Fernbedienung auf seiner Zeile
    val found = remember { state.release != null }
    SettingsGroup(stringResource(R.string.update_note)) {
        // Immer dieselbe Zeile, auch waehrend sie arbeitet (ein Druck tut dann nichts): der Fokus des Fernsehers bleibt auf ihr, der naechste Druck
        // installiert. Bis 1.2.127 hatte jeder Stand seine eigene, mit der alten verschwand der Fokus aus der Seite
        SettingsRow(line.title, subtitle = line.subtitle, icon = line.icon,
            modifier = (if (found) Modifier.primaryFocus() else Modifier).semantics { if (line.action == null) disabled() }) { line.action?.invoke() }
        PlainDivider()
        ToggleRow(stringResource(R.string.auto_check), prefs.autoUpdateCheck, { on -> scope.launch { model.settings.update { it.copy(autoUpdateCheck = on) } } },
            detail = stringResource(R.string.auto_check_detail))
    }
}

/** Die Zeile der Updates zu einem Stand; ohne `action` arbeitet die App gerade. */
private class UpdateLine(val title: String, val subtitle: String?, val icon: ImageVector, val action: (() -> Unit)? = null)

/** Datenschutzerklaerung von Jellycloud (dieselbe Adresse wie in der Apple-App); auf dem Fernseher in Kurzform gezeigt. */
private const val PRIVACY_URL = "https://jellycloud.de/datenschutz/"
private const val PRIVACY_SHOWN = "jellycloud.de/datenschutz"

/** Bis zu so vielen Zeichen geht ein Protokoll als Text, darueber als Datei (die Uebergabe an eine andere App fasst insgesamt rund 1 MB). */
private const val SHARED_AS_TEXT = 60_000

@Composable
private fun InfoSettingsContent() {
    val model = LocalAppModel.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by model.prefs.collectAsState()
    var imageBytes by remember { mutableStateOf<Long?>(null) }
    var hasLog by remember { mutableStateOf(false) }
    var hasConnectionLog by remember { mutableStateOf(false) }
    // Abgelaufene Protokolle fallen beim Oeffnen der Seite und beim Aendern der Frist weg (PlaybackLog.prune, ConnectionLog.prune), danach gilt, was
    // noch da ist
    LaunchedEffect(prefs.logRetentionDays) {
        withContext(Dispatchers.IO) {
            imageBytes = runCatching { SingletonImageLoader.get(context).diskCache?.size }.getOrNull()
            model.playbackLog.prune(prefs.logRetentionDays)
            model.playbackLog.flush()
            hasLog = model.playbackLog.file?.exists() == true
            model.connectionLog.prune(prefs.logRetentionDays)
            model.connectionLog.flush()
            hasConnectionLog = model.connectionLog.file?.exists() == true
        }
    }
    // Teilt ein Protokoll (Mail, Nachricht); bei Verbindungen auch die vorige Datei, damit ein eben begonnenes nicht allein steht. Ein langes geht als
    // Datei mit: als Text nimmt Android es nicht an, und bis 1.2.127 tat der Knopf dann nichts
    fun share(subject: Int, file: String, read: () -> String?) {
        scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching(read).getOrNull() }?.takeIf { it.isNotBlank() } ?: return@launch
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, context.getString(subject))
            if (text.length <= SHARED_AS_TEXT) send.putExtra(Intent.EXTRA_TEXT, text)
            else {
                val uri = withContext(Dispatchers.IO) { runCatching {
                    val out = File(context.cacheDir, "share").apply { mkdirs() }.resolve(file).apply { writeText(text) }
                    FileProvider.getUriForFile(context, context.packageName + ".share", out)
                }.getOrNull() } ?: return@launch
                send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { context.startActivity(Intent.createChooser(send, context.getString(subject))) }
        }
    }
    SettingsScaffold("Info", SettingsCategory.INFO.aside()) {
        SettingsGroup(stringResource(R.string.about_note)) {
            InfoRow("Version", "${context.getString(dev.jellycloud.player.R.string.app_name)} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            PlainDivider()
            InfoRow(stringResource(R.string.device), listOfNotNull(Build.MANUFACTURER?.replaceFirstChar { it.uppercase() }, Build.MODEL).joinToString(" "))
            PlainDivider()
            InfoRow("Android", Build.VERSION.RELEASE.orEmpty())
            PlainDivider()
            // Datenschutzerklaerung leicht erreichbar wie in der Apple-App (Build 101); der Fernseher hat keinen Browser dafuer und zeigt die Adresse
            if (LocalLayout.current.isTV) InfoRow(stringResource(R.string.privacy_policy), PRIVACY_SHOWN)
            else SettingsRow(stringResource(R.string.privacy_policy), icon = JcIcons.External, onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY_URL))) }
            })
        }

        // Die Fassung fuer Google Play bekommt Updates nur ueber den Play Store (BuildConfig.IN_APP_UPDATES, Bauart play)
        if (BuildConfig.IN_APP_UPDATES) {
            SectionTitle("Updates")
            UpdateSection()
        }

        SectionTitle(stringResource(R.string.logs))
        SettingsGroup(stringResource(R.string.log_note)) {
            SettingsRow(stringResource(R.string.log_share), subtitle = if (hasLog) stringResource(R.string.log_last) else stringResource(R.string.log_none), icon = JcIcons.External,
                onClick = if (!hasLog) null else ({ share(R.string.log_share_subject, "jellycloud-wiedergabe.txt") { model.playbackLog.flush(); model.playbackLog.file?.readText() } }))
            PlainDivider()
            // Verbindungsprotokoll (Apple 115.9, E4): jede versuchte Adresse mit Grund und jeder Wechsel der Adresse
            SettingsRow(stringResource(R.string.connection_log_share),
                subtitle = stringResource(if (hasConnectionLog) R.string.connection_log_some else R.string.connection_log_none), icon = JcIcons.External,
                onClick = if (!hasConnectionLog) null else ({
                    share(R.string.connection_log_subject, "jellycloud-verbindungen.txt") {
                        model.connectionLog.flush()
                        val dir = model.connectionLog.file?.parentFile
                        listOfNotNull(dir?.let { java.io.File(it, ConnectionLog.PREVIOUS) }, model.connectionLog.file)
                            .filter { it.exists() }.joinToString("") { it.readText() }
                    }
                }))
            PlainDivider()
            ChoiceRow(stringResource(R.string.log_keep), AppPrefs.LOG_RETENTION_CHOICES.map { it to AppPrefs.logRetentionLabel(it) }, AppPrefs.logRetentionDays(prefs.logRetentionDays),
                { days -> scope.launch { model.settings.update { it.copy(logRetentionDays = days) } } })
        }

        SectionTitle(stringResource(R.string.image_cache))
        SettingsGroup(stringResource(R.string.image_cache_note)) {
            InfoRow(stringResource(R.string.cache_used), imageBytes?.let { if (it <= 0) stringResource(R.string.cache_empty) else "%.1f MB".format(UiLanguage.locale(), it / 1_048_576.0) } ?: stringResource(R.string.determining))
            PlainDivider()
            SettingsRow(stringResource(R.string.clear_image_cache), icon = JcIcons.Trash, onClick = {
                scope.launch {
                    val loader = SingletonImageLoader.get(context)
                    loader.memoryCache?.clear()
                    imageBytes = withContext(Dispatchers.IO) { runCatching { loader.diskCache?.clear(); loader.diskCache?.size }.getOrNull() }
                }
            })
        }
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
    val refresh by model.refresh.collectAsState()
    var network by remember(client) { mutableStateOf<Bitrate.Network?>(null) }
    LaunchedEffect(client, refresh) {
        val c = client
        if (c != null && network?.settled != true) network = try { model.homeNetwork.limits(c) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    SettingsScaffold("Admin", SettingsCategory.ADMIN.aside()) {
        SectionTitle(stringResource(R.string.network))
        SettingsGroup(stringResource(R.string.admin_network_note)) {
            InfoRow(stringResource(R.string.connection_type), network?.let { if (it.home) stringResource(R.string.home_network) else stringResource(R.string.network_external) } ?: stringResource(R.string.being_checked))
            PlainDivider()
            InfoRow(stringResource(R.string.server_limit), network?.let { n ->
                when {
                    n.home -> stringResource(R.string.limit_not_home)
                    n.limitBps > 0 -> "%.1f Mbit/s".format(UiLanguage.locale(), n.limitBps / 1_000_000.0)
                    else -> stringResource(R.string.none)
                }
            } ?: "–")
        }

        SectionTitle("Jellyfin")
        SettingsGroup {
            InfoRow("Server", account?.serverName ?: "–")
            PlainDivider()
            InfoRow(stringResource(R.string.address), client?.baseUrl ?: "–", middle = true)
            PlainDivider()
            InfoRow(stringResource(R.string.account), (account?.userName ?: "–") + " · Administrator")
        }

        SectionTitle("Seerr")
        SettingsGroup {
            val saved = account?.seerr
            if (saved == null) InfoRow(stringResource(R.string.status), stringResource(R.string.not_connected)) else {
                InfoRow(stringResource(R.string.address), model.seerr.client.collectAsState().value?.baseUrl ?: saved.url, middle = true) // die gerade benutzte (zweite Adresse)
                PlainDivider()
                InfoRow(stringResource(R.string.account), seerrUser?.let { stringResource(R.string.seerr_account_id, it.displayName, it.id.toString()) } ?: "–")
                PlainDivider()
                InfoRow(stringResource(R.string.permissions), seerrUser?.let { rights(it.permissions) } ?: "–")
                PlainDivider()
                InfoRow(stringResource(R.string.status), when (connection.status) {
                    SeerrHub.Status.CONNECTED -> stringResource(R.string.connected)
                    SeerrHub.Status.UNAUTHORIZED -> stringResource(R.string.sign_in_expired)
                    SeerrHub.Status.UNREACHABLE -> stringResource(R.string.unreachable) + (connection.message?.let { " ($it)" } ?: "")
                    else -> stringResource(R.string.being_checked)
                })
            }
        }
    }
}

/** Rechte eines Seerr-Kontos in Worten. */
private fun rights(perms: Long): String {
    val p = SeerrState.Permission
    val t = UiLanguage::text
    if ((perms and p.ADMIN) != 0L) return "Administrator"
    return listOfNotNull(
        t("Anfragen", "Requests", null).takeIf { SeerrState.canRequest(perms, true) || SeerrState.canRequest(perms, false) },
        t("Anfragen verwalten", "Manage requests", null).takeIf { SeerrState.canManageRequests(perms) },
        t("Alle Anfragen sehen", "View all requests", null).takeIf { SeerrState.canViewAllRequests(perms) && !SeerrState.canManageRequests(perms) },
        t("Probleme melden", "Report problems", null).takeIf { SeerrState.has(perms, p.CREATE_ISSUES) },
        t("Probleme verwalten", "Manage problems", null).takeIf { SeerrState.has(perms, p.MANAGE_ISSUES) },
    ).joinToString(", ").ifEmpty { t("Keine", "None", null) }
}

/**
 * Schriftzug des aktiven Profils oben auf der ersten Seite: Kreis, Name, Server und Adresse. Fernseher: mit dem Fokus steht links das Symbol des Kontos
 * mit Server und Adresse (Apple `settingsAside(person.fill)`).
 */
@Composable
fun AccountHeader(onClick: () -> Unit) {
    val model = LocalAppModel.current
    val active by model.account.collectAsState()
    val line = accountLine()
    SettingsRow(active?.displayName ?: stringResource(R.string.account), subtitle = line ?: stringResource(R.string.not_signed_in),
        leading = { Avatar(active, 34.dp) }, subtitleMiddle = true, aside = SettingsCategory.ACCOUNT.aside(line),
        modifier = Modifier.focusMemorySlot("settings-" + SettingsCategory.ACCOUNT.name), onClick = onClick)
}

/** Server und Adresse des aktiven Profils; eine lange kuerzt in der Mitte. */
@Composable
private fun accountLine(): String? {
    val model = LocalAppModel.current
    val active by model.account.collectAsState()
    val client by model.client.collectAsState()
    return active?.place(client?.baseUrl)
}
