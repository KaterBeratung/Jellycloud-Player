package dev.jellycloud.player.ui.seerr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import dev.jellycloud.player.ui.shell.BottomBarSpace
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
            error = e.message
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
        SubpageHeader("Gemeldete Probleme", { nav.pop() })
        Segmented(listOf(true to "Offen", false to "Gelöst"), store.open, { store.open = it }, Modifier.padding(horizontal = layout.pad, vertical = 6.dp).fillMaxWidth())
        when {
            !store.loaded -> PageStatus(PageState.Loading, Modifier.weight(1f))
            store.error != null && store.issues.isEmpty() -> PageStatus(PageState.Failed("Gemeldete Probleme", store.error.orEmpty()) { store.load(model) }, Modifier.weight(1f))
            store.issues.isEmpty() -> PageStatus(PageState.Empty(if (store.open) "Keine offenen Probleme" else "Keine gelösten Probleme", JcIcons.CheckCircle,
                "Gemeldete Probleme mit Bild, Ton oder Untertiteln stehen hier."), Modifier.weight(1f))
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
private fun stateTag(i: SeerrIssue) = if (i.open) MediaTag(MediaTag.Kind.SEERR_PROCESSING, "Offen") else MediaTag(MediaTag.Kind.SEERR_AVAILABLE, "Gelöst")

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
        } catch (e: CancellationException) { throw e } catch (e: SeerrError) { error = e.message }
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
        SubpageHeader(title ?: "Problem", { nav.pop() })
        when {
            i == null && error != null -> PageStatus(PageState.Failed("Problem", error.orEmpty()) { load() }, Modifier.weight(1f))
            i == null -> PageStatus(PageState.Loading, Modifier.weight(1f))
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = layout.pad, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(SeerrRequests.Issues.subject(i), style = JcType.headline, color = theme.text, modifier = Modifier.weight(1f).semantics { heading() })
                        MediaTagRow(listOf(stateTag(i)), surface = TagSurface.PAGE)
                    }
                }
                items(i.comments, key = { it.id }) { c ->
                    Column(Modifier.fillMaxWidth().contentCard().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(c.author.ifEmpty { "Unbekannt" }, style = JcType.footnote.copy(fontWeight = FontWeight.SemiBold), color = theme.muted)
                        Text(c.message, style = JcType.body, color = theme.text)
                    }
                }
                val viewer = user?.id
                val perms = user?.permissions
                if (SeerrRequests.Issues.canAnswer(i, viewer, perms)) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        CapsuleField(comment, { comment = it }, "Antwort", singleLine = false)
                        SecondaryButton("Antworten", {
                            val text = SeerrRequests.Issues.comment(comment) ?: return@SecondaryButton
                            act { it.commentIssue(i.id, text); comment = "" }
                        }, fullWidth = true, enabled = !busy && comment.isNotBlank())
                        SecondaryButton(if (i.open) "Als gelöst markieren" else "Wieder öffnen", { act { it.setIssueResolved(i.id, i.open) } }, fullWidth = true, enabled = !busy)
                    }
                }
                if (SeerrRequests.Issues.canDelete(i, viewer, perms)) item {
                    SecondaryButton("Meldung löschen", { confirmDelete = true }, fullWidth = true, danger = true, enabled = !busy)
                }
                error?.let { e -> item { ErrorText(e) } }
                item { BottomBarSpace() }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Meldung löschen?") }, text = { Text("Die Meldung und ihr Verlauf werden bei Seerr entfernt.") },
        confirmButton = { TextButton({ confirmDelete = false; act { s -> s.deleteIssue(page.id); nav.pop() } }) { Text("Löschen", color = JcTheme.Danger) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Abbrechen", color = theme.text) } },
        containerColor = theme.surface2,
    )
}

/**
 * "Problem melden" fuer einen Titel der Mediathek (Vorlage: Melden auf der Detailseite der Apple-App): Art, bei Serien und Folgen Staffel und Folge,
 * freiwilliger Kommentar. Seerr will seine eigene Nummer des Titels; bei Folgen gilt die TMDB-Nummer der Serie.
 */
@Composable
fun ReportIssueSheet(item: BaseItem, onDone: (String?) -> Unit) {
    val model = LocalAppModel.current
    val theme = LocalTheme.current
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(1) }
    var comment by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 12.dp).widthIn(max = 640.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Problem melden", style = JcType.title2, color = theme.text, modifier = Modifier.semantics { heading() })
        Text(listOfNotNull(if (item.isEpisode) item.seriesName else item.name,
            if (item.isEpisode) "Staffel ${item.parentIndexNumber ?: 0}, Folge ${item.indexNumber ?: 0}" else null).joinToString(" · "),
            style = JcType.subheadline, color = theme.muted)
        Segmented(SeerrClient.ISSUE_TYPES.entries.map { it.key to it.value }, type, { type = it }, Modifier.fillMaxWidth())
        CapsuleField(comment, { comment = it }, "Was ist passiert? (freiwillig)", singleLine = false)
        error?.let { ErrorText(it) }
        Spacer(Modifier.height(4.dp))
        PrimaryButton("Melden", {
            val seerr = model.seerr.client.value ?: return@PrimaryButton
            val client = model.client.value ?: return@PrimaryButton
            busy = true; error = null
            scope.launch {
                try {
                    val (mediaType, tmdb) = if (item.isEpisode || item.isSeries) {
                        val series = if (item.isSeries) item else item.seriesId?.let { client.getItem(it) }
                        "tv" to series?.tmdbId?.toIntOrNull()
                    } else "movie" to item.tmdbId?.toIntOrNull()
                    if (tmdb == null) throw SeerrError("Zu diesem Titel kennt die Mediathek keine TMDB-Nummer; Seerr kann ihn nicht zuordnen.")
                    seerr.reportIssue(mediaType, tmdb, type, comment, "Gemeldet über Jellycloud", if (item.isEpisode) item.parentIndexNumber ?: 0 else 0,
                        if (item.isEpisode) item.indexNumber ?: 0 else 0)
                    model.seerr.requested()
                    onDone("Problem gemeldet.")
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (e is SeerrError && e.status == 401) model.seerr.sessionExpired()
                    error = e.message ?: "Melden fehlgeschlagen"
                } finally { busy = false }
            }
        }, enabled = !busy, busy = busy)
        dev.jellycloud.player.design.TextButton("Abbrechen", { onDone(null) }, Modifier.align(Alignment.CenterHorizontally))
    }
}
