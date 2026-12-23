package dev.jellycloud.player.ui.seerr

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.MediaTag
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrIssue
import dev.jellycloud.player.core.SeerrRequests
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.ErrorText
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.MediaTagRow
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.Segmented
import dev.jellycloud.player.design.contentCard
import dev.jellycloud.player.design.TextButton
import dev.jellycloud.player.design.TvDialogCard
import dev.jellycloud.player.design.TvDialogNote
import dev.jellycloud.player.design.TvDialogRows
import dev.jellycloud.player.design.TvPanelItem
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalEntry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.SubpageHeader
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Gemeldete Probleme (Vorlage: IssuesView.swift der Apple-App, seerr-requests.js issues): Liste der offenen bzw. geloesten Meldungen, eine Meldung mit
// Verlauf, Antworten, Stand aendern und Loeschen nach den Rechten; "Problem melden" von der Detailseite (Art, bei Folgen Staffel und Folge,
// freiwilliger Kommentar).

class IssuesStore {
    var open by mutableStateOf(true)
    var issues by mutableStateOf(emptyList<SeerrIssue>())
        private set
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val titles = mutableStateMapOf<String, SeerrResult>()
    var loadedKey: String? = null

    suspend fun load(model: AppModel) {
        val seerr = model.seerr.client.value ?: return
        try {
            issues = seerr.issues(open, SeerrRequests.Issues.PAGE_SIZE).first
            error = null
            for (i in issues) if ("${i.mediaType}-${i.tmdbId}" !in titles) runCatching { seerr.media(i.mediaType, i.tmdbId) }.getOrNull()?.let { titles[it.key] = it }
        } catch (e: CancellationException) { throw e } catch (e: SeerrError) {
            if (e.status == 401) model.seerr.sessionExpired()
            error = ConnectionTrouble.pageError(e, "Gemeldete Probleme")
        } finally { loaded = true }
    }
}

@Composable
fun SeerrIssuesPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val tick by model.seerr.requestsTick.collectAsState()
    val store = retained("issues") { IssuesStore() }
    LaunchedEffect(store.open, tick) {
        val key = "${store.open}|$tick"
        if (store.loadedKey != key) { store.loadedKey = key; store.load(model) }
    }
    Column(Modifier.fillMaxSize()) {
        SubpageHeader(stringResource(R.string.issues_title), { nav.pop() })
        Segmented(listOf(true to stringResource(R.string.issue_open), false to stringResource(R.string.issue_resolved)), store.open, { store.open = it }, Modifier.padding(horizontal = layout.pad, vertical = 6.dp).fillMaxWidth())
        when {
            !store.loaded -> PageStatus(PageState.Loading, Modifier.weight(1f))
            store.error != null && store.issues.isEmpty() -> PageStatus(PageState.Failed(stringResource(R.string.issues_title), store.error.orEmpty()) { store.load(model); store.error }, Modifier.weight(1f))
            store.issues.isEmpty() -> PageStatus(PageState.Empty(if (store.open) stringResource(R.string.issues_none_open) else stringResource(R.string.issues_none_resolved), JcIcons.CheckCircle,
                stringResource(R.string.issues_empty_note)), Modifier.weight(1f))
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = layout.pad, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(store.issues, key = { it.id }) { i ->
                    val title = store.titles["${i.mediaType}-${i.tmdbId}"]?.title ?: "…"
                    Column(Modifier.fillMaxWidth().contentCard().clickable(role = Role.Button) { nav.push(Page.SeerrIssue(i.id)) }.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(title, style = JcType.body.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                            MediaTagRow(listOf(stateTag(i)), surface = TagSurface.PAGE)
                        }
                        Text(SeerrRequests.Issues.subject(i), style = JcType.footnote, color = theme.muted)
                        i.comments.firstOrNull()?.message?.let { Text(it, style = JcType.footnote, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
                item { BottomBarSpace() }
            }
        }
    }
}

/** Stand als Tag in vorhandenen Farbpaaren: "Offen" wie "In Bearbeitung", "Gelöst" wie "Verfügbar". */
@Composable
private fun stateTag(i: SeerrIssue) = if (i.open) MediaTag(MediaTag.Kind.SEERR_PROCESSING, stringResource(R.string.issue_open)) else MediaTag(MediaTag.Kind.SEERR_AVAILABLE, stringResource(R.string.issue_resolved))

@Composable
fun SeerrIssuePage(page: Page.SeerrIssue) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val user by model.seerr.user.collectAsState()
    val scope = rememberCoroutineScope()
    var issue by remember { mutableStateOf<SeerrIssue?>(null) }
    var title by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var comment by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    suspend fun load() {
        val seerr = model.seerr.client.value ?: return
        try {
            issue = seerr.issue(page.id)
            issue?.let { i -> title = runCatching { seerr.media(i.mediaType, i.tmdbId)?.title }.getOrNull() }
            error = null
        } catch (e: CancellationException) { throw e } catch (e: SeerrError) { if (issue == null) error = ConnectionTrouble.pageError(e, "Meldung") }
    }
    LaunchedEffect(page.id) { load() }
    fun act(work: suspend (SeerrClient) -> Unit) {
        val seerr = model.seerr.client.value ?: return
        if (busy) return
        busy = true
        scope.launch {
            try { work(seerr); model.seerr.requested(); load() } catch (e: CancellationException) { throw e } catch (e: SeerrError) {
                if (e.status == 401) model.seerr.sessionExpired()
                error = e.message
            } finally { busy = false }
        }
    }
    val i = issue
    Column(Modifier.fillMaxSize()) {
        SubpageHeader(title ?: stringResource(R.string.issue), { nav.pop() })
        when {
            i == null && error != null -> PageStatus(PageState.Failed(stringResource(R.string.issue), error.orEmpty()) { load(); error }, Modifier.weight(1f))
            i == null -> PageStatus(PageState.Loading, Modifier.weight(1f))
            // Mit offener Tastatur endet die Liste ueber ihr: das Antwortfeld und "Antworten" bleiben erreichbar (Apple 147.21)
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth().imePadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = layout.pad, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(SeerrRequests.Issues.subject(i), style = JcType.headline, color = theme.text, modifier = Modifier.weight(1f).semantics { heading() })
                        MediaTagRow(listOf(stateTag(i)), surface = TagSurface.PAGE)
                    }
                }
                items(i.comments, key = { it.id }) { c ->
                    Column(Modifier.fillMaxWidth().contentCard().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(c.author.ifEmpty { stringResource(R.string.unknown) }, style = JcType.footnote.copy(fontWeight = FontWeight.SemiBold), color = theme.muted)
                        Text(c.message, style = JcType.body, color = theme.text)
                    }
                }
                val viewer = user?.id
                val perms = user?.permissions
                if (SeerrRequests.Issues.canAnswer(i, viewer, perms)) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        CapsuleField(comment, { comment = it }, stringResource(R.string.issue_reply_hint), singleLine = false)
                        SecondaryButton(stringResource(R.string.issue_reply), {
                            val text = SeerrRequests.Issues.comment(comment) ?: return@SecondaryButton
                            act { it.commentIssue(i.id, text); comment = "" }
                        }, fullWidth = true, enabled = !busy && comment.isNotBlank())
                        SecondaryButton(if (i.open) stringResource(R.string.issue_mark_resolved) else stringResource(R.string.issue_reopen), { act { it.setIssueResolved(i.id, i.open) } }, fullWidth = true, enabled = !busy)
                    }
                }
                if (SeerrRequests.Issues.canDelete(i, viewer, perms)) item {
                    SecondaryButton(stringResource(R.string.issue_delete), { confirmDelete = true }, fullWidth = true, danger = true, enabled = !busy)
                }
                error?.let { e -> item { ErrorText(e) } }
                item { BottomBarSpace() }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.issue_delete_q)) }, text = { Text(stringResource(R.string.issue_delete_text)) },
        confirmButton = { TextButton(stringResource(R.string.delete), { confirmDelete = false; act { s -> s.deleteIssue(page.id); nav.pop() } }, color = JcTheme.Danger) },
        dismissButton = { TextButton(stringResource(R.string.cancel), { confirmDelete = false }) },
    )
}

/**
 * "Problem melden" fuer einen Titel der Mediathek (Vorlage: Melden auf der Detailseite der Apple-App): Art, bei Serien und Folgen Staffel und Folge,
 * freiwilliger Kommentar. Seerr will seine eigene Nummer des Titels; bei Folgen gilt die TMDB-Nummer der Serie. Gesendet schliesst das Blatt, der
 * Hinweis sagt "Gemeldet. Danke!"; ein Fehler steht oben, unten verdeckte ihn die Tastatur (Apple 119.10).
 */
@Composable
fun ReportIssueSheet(item: BaseItem, onDone: (String?) -> Unit) {
    val theme = LocalTheme.current
    var type by remember { mutableStateOf(1) }
    var comment by remember { mutableStateOf("") }
    val report = rememberIssueReport(item, onDone)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 12.dp).widthIn(max = 640.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.report_problem), style = JcType.title2, color = theme.text, modifier = Modifier.semantics { heading() })
        Text(issueSubject(item), style = JcType.subheadline, color = theme.muted)
        report.error?.let { ErrorText(it, Modifier.testTag("reportIssueError")) }
        Segmented(SeerrClient.issueTypes().entries.map { it.key to it.value }, type, { type = it }, Modifier.fillMaxWidth())
        CapsuleField(comment, { comment = it }, stringResource(R.string.issue_comment_hint), singleLine = false)
        Spacer(Modifier.height(4.dp))
        PrimaryButton(stringResource(R.string.issue_report), { report.send(type, comment) }, enabled = !report.busy, busy = report.busy)
        TextButton(stringResource(R.string.cancel), { onDone(null) }, Modifier.align(Alignment.CenterHorizontally))
    }
}

/** Arten auf dem Fernseher (Apple TV `tvKinds`): ohne "Sonstiges", das ohne Kommentar nichts aussagt. */
private val TV_ISSUE_KINDS = listOf(1, 2, 3)

/**
 * "Problem melden" auf dem Fernseher (Apple TV `ReportIssueSheet.tvBody`): Dialogkarte in der Mitte statt Blatt von unten. Video, Ton oder Untertitel
 * als Zeilen mit Haken an der gewaehlten; nach der Wahl geht der Fokus gleich auf "Melden". Kein Kommentarfeld (Tippen mit der Fernbedienung). Waehrend
 * des Sendens bleibt "Melden" bedienbar (ein zweiter Druck geht verloren, `PrimaryButton`): ein gesperrter Knopf verloere den Fokus.
 */
@Composable
fun TvReportIssue(item: BaseItem, onDone: (String?) -> Unit) {
    var type by remember { mutableStateOf(1) }
    val report = rememberIssueReport(item, onDone)
    val send = remember { FocusRequester() }
    val kinds = SeerrClient.issueTypes()
    TvDialogCard(stringResource(R.string.report_problem), issueSubject(item), { onDone(null) }, actions = {
        PrimaryButton(stringResource(R.string.issue_report), { report.send(type, "") }, Modifier.weight(1f).focusRequester(send), busy = report.busy)
        SecondaryButton(stringResource(R.string.cancel), { onDone(null) }, Modifier.weight(1f), fullWidth = true)
    }) {
        TvDialogRows {
            TV_ISSUE_KINDS.forEach { kind ->
                TvPanelItem(kinds[kind].orEmpty(), {
                    type = kind
                    runCatching { send.requestFocus() }
                }, checked = type == kind, role = Role.RadioButton)
            }
        }
        report.error?.let { Text(it, style = TvDialogNote, color = JcTheme.Danger) }
    }
}

/** Worum es geht: der Titel, bei Folgen Serie mit Staffel und Folge. */
@Composable
private fun issueSubject(item: BaseItem): String = listOfNotNull(if (item.isEpisode) item.seriesName else item.name,
    if (item.isEpisode) stringResource(R.string.season_episode, item.parentIndexNumber ?: 0, item.indexNumber ?: 0) else null).joinToString(" · ")

/** Senden einer Meldung, gemeinsam fuer Blatt und Dialogkarte: `busy` waehrenddessen, `error` beim Scheitern; ein zweites `send` waehrend `busy` geht verloren. */
@Stable
private class IssueReport(val send: (type: Int, comment: String) -> Unit) {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}

/**
 * Seerr will seine eigene Nummer des Titels (`reportIssue` sucht sie ueber die TMDB-Nummer); bei Folgen gilt die der Serie, dazu Staffel und Folge.
 * Ohne Kommentar ein Ersatztext. Gelungen: `onDone` mit der Meldung fuer den Hinweis.
 */
@Composable
private fun rememberIssueReport(item: BaseItem, onDone: (String?) -> Unit): IssueReport {
    val model = LocalAppModel.current
    // Im Bereich der Seite (`LocalEntry`, wie "Gesehen" und "Favorit" der Detailseite): der setzt sicher auf dem Hauptfaden fort, den der Hinweis
    // (Toast) braucht, und eine Meldung laeuft zu Ende, auch wenn das Blatt schon zu ist; der Bereich des Blatts tat das nicht (bis 1.2.88 kam in den
    // Compose-Tests kein "Gemeldet. Danke!")
    val scope = LocalEntry.current?.scope ?: rememberCoroutineScope()
    val done by rememberUpdatedState(onDone)
    // Fuer die Coroutine vorab geholt
    val noTmdb = stringResource(R.string.issue_no_tmdb)
    val fallbackComment = stringResource(R.string.issue_fallback_comment)
    val reported = stringResource(R.string.issue_reported)
    val reportFailed = stringResource(R.string.issue_report_failed)
    return remember(item.id) {
        lateinit var report: IssueReport
        report = IssueReport { type, comment ->
            val seerr = model.seerr.client.value
            val client = model.client.value
            if (seerr != null && client != null && !report.busy) {
                report.busy = true; report.error = null
                scope.launch {
                    try {
                        val (mediaType, tmdb) = if (item.isEpisode || item.isSeries) {
                            val series = if (item.isSeries) item else item.seriesId?.let { client.getItem(it) }
                            "tv" to series?.tmdbId?.toIntOrNull()
                        } else "movie" to item.tmdbId?.toIntOrNull()
                        if (tmdb == null) throw SeerrError(noTmdb)
                        seerr.reportIssue(mediaType, tmdb, type, comment, fallbackComment, if (item.isEpisode) item.parentIndexNumber ?: 0 else 0,
                            if (item.isEpisode) item.indexNumber ?: 0 else 0)
                        model.seerr.requested()
                        done(reported)
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        if (e is SeerrError && e.status == 401) model.seerr.sessionExpired()
                        report.error = e.message ?: reportFailed
                    } finally { report.busy = false }
                }
            }
        }
        report
    }
}
