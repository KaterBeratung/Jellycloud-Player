package dev.jellycloud.player.ui.seerr

import android.app.Application
import android.widget.Toast
import androidx.annotation.StringRes
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.R
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MediaTag
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrIssue
import dev.jellycloud.player.core.SeerrRequests
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.design.AppSheet
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.CardFocusList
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
import dev.jellycloud.player.design.ConfirmDialog
import dev.jellycloud.player.design.TextButton
import dev.jellycloud.player.design.TvDialogCard
import dev.jellycloud.player.design.TvDialogNote
import dev.jellycloud.player.design.TvDialogRows
import dev.jellycloud.player.design.TvPanelItem
import dev.jellycloud.player.design.cardFocusList
import dev.jellycloud.player.design.fadesUnderHeader
import dev.jellycloud.player.design.rowFocusSlot
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.CollectInStack
import dev.jellycloud.player.ui.shell.LocalEntry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.SubpageHeader
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// Gemeldete Probleme (Vorlage: IssuesView.swift der Apple-App, seerr-requests.js issues): Liste der offenen bzw. geloesten Meldungen, eine Meldung mit
// Verlauf, Antworten, Stand aendern und Loeschen nach den Rechten; "Problem melden" von der Detailseite (Art, bei Folgen Staffel und Folge,
// freiwilliger Kommentar).

class IssuesStore {
    var open by mutableStateOf(true)
    var issues by mutableStateOf(emptyList<SeerrIssue>())
        private set
    /** Zu welcher Auswahl (`open`) die Liste gehoert; null: noch keine geladen. */
    private var shown by mutableStateOf<Boolean?>(null)
    /** Steht die Liste der gewaehlten Anzeige da? Bis 1.2.127 blieben nach dem Umschalten die offenen Meldungen unter "Gelöst" stehen, bis die Antwort kam. */
    val loaded: Boolean get() = shown == open
    var error by mutableStateOf<String?>(null)
        private set
    /** So viele Meldungen gibt es bei Seerr; die Liste zeigt davon hoechstens `PAGE_SIZE`. */
    var total by mutableStateOf(0)
        private set
    val titles = mutableStateMapOf<String, SeerrResult>()
    private var owner: Int? = null

    /** Schon beim Aufbau der Seite: was ein anderes Konto sah, geht, kein Bild zeigt es (`seerrAccount`; null: gerade keines, nichts zu vergessen). */
    fun forOwner(who: Int?) {
        if (who == null || who == owner) return
        owner = who
        issues = emptyList(); titles.clear(); shown = null; error = null
    }

    suspend fun load(model: AppModel) {
        val seerr = model.seerr.client.value ?: return
        val whose = owner
        val wanted = open
        // Der alte Fehler geht mit dem neuen Versuch (`RequestsStore.reload`)
        if (error != null) { error = null; if (issues.isEmpty()) shown = null }
        try {
            val (list, all) = seerr.issues(wanted, SeerrRequests.Issues.PAGE_SIZE)
            if (whose != owner) return // inzwischen ein anderes Konto: ihm gehoert die Antwort nicht
            issues = list
            total = all
            shown = wanted
            // Die Liste steht schon da; ihre Titel kommen nach, hoechstens sechs Abrufe zugleich (bis 1.2.127 einer nach dem anderen)
            val gate = Semaphore(6)
            coroutineScope {
                for ((type, id) in list.map { it.mediaType to it.tmdbId }.distinct()) if ("$type-$id" !in titles) launch {
                    gate.withPermit { runCatching { seerr.media(type, id) }.getOrNull()?.takeIf { whose == owner }?.let { titles[it.key] = it } }
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: SeerrError) {
            model.seerr.refused(seerr, e)
            if (whose != owner) return
            if (!loaded) issues = emptyList()
            shown = wanted
            error = ConnectionTrouble.pageError(e, "Gemeldete Probleme")
        }
    }
}

@Composable
fun SeerrIssuesPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val entry = LocalEntry.current
    val scope = rememberCoroutineScope()
    val tick by model.seerr.requestsTick.collectAsState()
    val user by model.seerr.user.collectAsState()
    val store = retained("issues") { IssuesStore() }
    // Fernseher: zurueck von einer Meldung liegt der Fokus wieder auf ihr; ist sie inzwischen geloest oder geloescht, auf der an ihrem Platz
    val rows = if (layout.isTV) retained("issueRows") { CardFocusList() } else null
    val who = seerrAccount()
    remember(store, who) { who.also(store::forOwner) }
    val reload = loadInStack("issues", who?.let { listOf(it, store.open, tick) }) { store.load(model) }
    // Ohne Seerr steht der Hinweis an der Stelle der Liste; bis 1.2.128 blieb sie stehen, und die andere Anzeige lud ohne Ende
    val hint = seerrHint()
    val hinted by rememberUpdatedState(hint != null)
    val action = remember { FocusRequester() }
    val choice = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) } // die Fernbedienung ist unter der Wahl, in der Liste
    // Handy und Tablet: dieselbe Spalte wie Mitteilungen und Einstellungen; auf dem Tablet quer liefen Wahl und Karten sonst ueber die ganze Breite
    val column = if (layout.isTV) Modifier else Modifier.widthIn(max = layout.readable)
    val side = if (layout.isTV) Alignment.Start else Alignment.CenterHorizontally
    Column(Modifier.fillMaxSize()) {
        SubpageHeader(stringResource(R.string.issues_title), { nav.pop() })
        Segmented(listOf(true to stringResource(R.string.issue_open), false to stringResource(R.string.issue_resolved)), store.open, { store.open = it; rows?.forgetPlace() },
            Modifier.focusRequester(choice).align(side).padding(horizontal = layout.pad, vertical = 6.dp).then(column).fillMaxWidth())
        Column(Modifier.weight(1f).fillMaxWidth().onFocusChanged {
            val left = focused && !it.hasFocus
            focused = it.hasFocus
            // Fernseher: mit der letzten Meldung (hier geloest oder geloescht) ging die Liste und mit ihr das Gedaechtnis, das den Fokus sonst weitergibt. Er
            // geht auf die Wahl darueber, mit dem Hinweis auf dessen Knopf; Android setzte ihn auf den Reiter der Leiste
            if (layout.isTV && left && (hinted || store.issues.isEmpty()) && (entry == null || nav.top === entry)) scope.launch {
                withFrameNanos { }
                if (!hinted || !runCatching { action.requestFocus() }.getOrDefault(false)) runCatching { choice.requestFocus() }
            }
        }) {
            when {
                hint != null -> PageStatus(hint, Modifier.weight(1f).focusRequester(action).focusGroup())
                !store.loaded -> PageStatus(PageState.Loading, Modifier.weight(1f))
                store.error != null && store.issues.isEmpty() -> PageStatus(PageState.Failed(stringResource(R.string.issues_title), store.error.orEmpty()) { reload(); store.error }, Modifier.weight(1f))
                store.issues.isEmpty() -> PageStatus(PageState.Empty(stringResource(if (store.open) R.string.issues_none_open else R.string.issues_none_resolved), JcIcons.CheckCircle,
                    stringResource(when {
                        !store.open -> R.string.issues_none_resolved_note
                        SeerrRequests.Issues.seesAll(user?.permissions) -> R.string.issues_none_open_note
                        else -> R.string.issues_none_own_note
                    })), Modifier.weight(1f))
                else -> {
                    val list = rememberLazyListState()
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().fadesUnderHeader(list).cardFocusList(rows, store.issues.map { it.id.toString() }), list,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = layout.pad, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = side) {
                        itemsIndexed(store.issues, key = { _, i -> i.id }) { n, i ->
                            val title = store.titles["${i.mediaType}-${i.tmdbId}"]?.title ?: "…"
                            Column(column.fillMaxWidth().contentCard().rowFocusSlot(rows, i.id.toString(), n)
                                .clickable(role = Role.Button) { nav.push(Page.SeerrIssue(i.id)) }.padding(14.dp),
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
                        if (store.total > SeerrRequests.Issues.PAGE_SIZE) item("total") {
                            Text(stringResource(R.string.issues_of_total, store.issues.size, store.total), style = JcType.footnote, color = theme.muted,
                                modifier = column.fillMaxWidth().padding(horizontal = 14.dp))
                        }
                        item { BottomBarSpace() }
                    }
                }
            }
        }
    }
}

/** Stand als Tag in vorhandenen Farbpaaren: "Offen" wie "In Bearbeitung", "Gelöst" wie "Verfügbar". */
@Composable
private fun stateTag(i: SeerrIssue) = if (i.open) MediaTag(MediaTag.Kind.SEERR_PROCESSING, stringResource(R.string.issue_open)) else MediaTag(MediaTag.Kind.SEERR_AVAILABLE, stringResource(R.string.issue_resolved))

/**
 * Eine Meldung und die Antwort im Feld. Lebt mit der Seite (`retained`): Drehen, ein anderer Reiter und eine neue Anmeldung desselben Kontos lassen beides
 * stehen. Antworten, der neue Stand und Loeschen laufen im Bereich der App zu Ende: bis 1.2.127 brach ab, was noch unterwegs war, wenn die Seite zuging.
 */
@Stable
private class IssueStore(private val id: Int) {
    var issue by mutableStateOf<SeerrIssue?>(null)
        private set
    var title by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var comment by mutableStateOf("")
    var busy by mutableStateOf(false)
        private set
    var deleted by mutableStateOf(false)
        private set
    /** Die Seite steht da und zeigt `error`; sonst sagt ihn ein Hinweis. */
    var shown = false
    private var owner: Int? = null

    /** Schon beim Aufbau der Seite: was ein anderes Konto sah und schrieb, geht (wie `IssuesStore.forOwner`). */
    fun forOwner(who: Int?) {
        if (who == null || who == owner) return
        owner = who
        issue = null; title = null; error = null; comment = ""
    }

    /** Nach einer Aktion (`act`) endet das Laden nicht mit dem Konto, das sie ausloeste: seine Antwort zaehlt nur, solange die Seite ihm gehoert. */
    suspend fun load(model: AppModel) {
        val seerr = model.seerr.client.value ?: return
        val whose = owner
        error = null
        try {
            val found = seerr.issue(id)
            if (whose != owner) return
            issue = found
            if (title == null && found != null) runCatching { seerr.media(found.mediaType, found.tmdbId)?.title }.getOrNull()?.takeIf { whose == owner }?.let { title = it }
        } catch (e: CancellationException) { throw e } catch (e: SeerrError) {
            model.seerr.refused(seerr, e)
            if (whose == owner && issue == null) error = if (e.status == 404) SeerrRequests.refusal(e, issue = true) else ConnectionTrouble.pageError(e, "Meldung")
        }
    }

    fun answer(model: AppModel) {
        val typed = comment
        val text = SeerrRequests.Issues.comment(typed) ?: return
        act(model, R.string.issue_reply_not_sent) {
            it.commentIssue(id, text)
            // Was waehrend des Sendens dazukam, gehoert zur naechsten Antwort und bleibt stehen
            if (comment.startsWith(typed)) comment = comment.removePrefix(typed).trimStart()
        }
    }

    fun setResolved(model: AppModel, resolved: Boolean) = act(model, R.string.issue_not_changed) { it.setIssueResolved(id, resolved) }

    fun delete(model: AppModel) = act(model, R.string.issue_not_changed) { it.deleteIssue(id); deleted = true }

    /** `failed`: was nicht geschah, fuer den Hinweis nach dem Verlassen der Seite. */
    private fun act(model: AppModel, @StringRes failed: Int, work: suspend (SeerrClient) -> Unit) {
        val seerr = model.seerr.client.value ?: return
        if (busy) return
        busy = true
        error = null
        model.viewModelScope.launch {
            try {
                work(seerr)
                model.seerr.requested()
                if (!deleted) load(model)
            } catch (e: CancellationException) { throw e } catch (e: SeerrError) {
                model.seerr.refused(seerr, e)
                val reason = SeerrRequests.refusal(e, issue = true)
                error = reason
                if (!shown) noteSeerrNotDone(model, failed, reason)
            } finally { busy = false }
        }
    }
}

/**
 * Eine Aktion bei Seerr scheiterte, nachdem ihre Seite zuging: ein Hinweis sagt es, mit kurzem Grund (wie `noteStateNotSaved`). Auf dem Hauptfaden
 * aufzurufen (Toast). `reason`: der Satz, den die Seite gezeigt haette.
 */
internal fun noteSeerrNotDone(model: AppModel, @StringRes what: Int, reason: String) {
    val app = model.getApplication<Application>()
    Toast.makeText(app, "${app.getString(what)} ${ConnectionTrouble.sentence(ConnectionTrouble.retryNotice(reason).text)}", Toast.LENGTH_LONG).show()
}

@Composable
fun SeerrIssuePage(page: Page.SeerrIssue) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val entry = LocalEntry.current
    val user by model.seerr.user.collectAsState()
    val seerr by model.seerr.client.collectAsState()
    val store = retained("issue") { IssueStore(page.id) }
    val connection by model.seerr.connection.collectAsState()
    // Je Verbindung: neu angemeldet, ist auch der Grund der Aktion erledigt, die an der abgelaufenen Anmeldung scheiterte
    val who = seerrAccount()
    remember(store, who) { who.also(store::forOwner) }
    val reload = loadInStack("issue", who?.let { listOf(it, page.id, seerr) }) { store.load(model) }
    // Antwortet Seerr wieder, laedt die Seite von selbst, wenn nichts dasteht; haengt ihre Anfrage noch, beginnt sie neu. Nicht ueber den Schluessel: der
    // Zaehler geht nach jeder eigenen Aktion weiter, und eine Meldung, die dasteht, luede jedes Mal noch einmal
    CollectInStack("issueReturn", reload, remember(model) { model.seerr.requestsTick.drop(1) }) { if (store.issue == null) reload() }
    DisposableEffect(store) {
        store.shown = true
        onDispose { store.shown = false }
    }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    // Geloescht: zurueck zur Liste, aber nur von dieser Seite aus (wer inzwischen anderswo ist, bleibt dort)
    LaunchedEffect(store.deleted) { if (store.deleted && (entry == null || nav.top === entry)) nav.pop() }
    val i = store.issue
    val error = store.error
    // Abgelaufen, waehrend die Meldung dasteht: sie bleibt zu lesen, an der Stelle der Aktionen steht der Weg zur neuen Anmeldung
    val hint = seerrHint().takeIf { i == null || connection.status == SeerrHub.Status.NONE }
    val expired = connection.status == SeerrHub.Status.UNAUTHORIZED
    // Fernseher: mit den Aktionen ginge der Fokus, der auf ihnen lag; er wechselt auf den Knopf an ihrer Stelle und zurueck
    val action = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val held = remember(expired) { focused }
    if (layout.isTV) LaunchedEffect(expired) {
        if (!held || entry != null && nav.top !== entry) return@LaunchedEffect
        withFrameNanos { }
        runCatching { action.requestFocus() }
    }
    // Dieselbe Spalte wie die Liste der Meldungen (Tablet quer: Feld und Knoepfe liefen sonst ueber die ganze Breite)
    val column = if (layout.isTV) Modifier else Modifier.widthIn(max = layout.readable)
    val list = rememberLazyListState()
    Column(Modifier.fillMaxSize()) {
        SubpageHeader(store.title ?: stringResource(R.string.issue), { nav.pop() })
        when {
            hint != null -> PageStatus(hint, Modifier.weight(1f))
            i == null && error != null -> PageStatus(PageState.Failed(stringResource(R.string.issue), error) { reload(); store.error }, Modifier.weight(1f))
            i == null -> PageStatus(PageState.Loading, Modifier.weight(1f))
            // Mit offener Tastatur endet die Liste ueber ihr: das Antwortfeld und "Antworten" bleiben erreichbar (Apple 147.21)
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth().imePadding().fadesUnderHeader(list).onFocusChanged { focused = it.hasFocus }, list,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = layout.pad, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = if (layout.isTV) Alignment.Start else Alignment.CenterHorizontally) {
                item {
                    Row(column, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(SeerrRequests.Issues.subject(i), style = JcType.headline, color = theme.text, modifier = Modifier.weight(1f).semantics { heading() })
                        MediaTagRow(listOf(stateTag(i)), surface = TagSurface.PAGE)
                    }
                }
                items(i.comments, key = { it.id }) { c ->
                    Column(column.fillMaxWidth().contentCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(c.author.ifEmpty { stringResource(R.string.unknown) }, style = JcType.footnote.copy(fontWeight = FontWeight.SemiBold), color = theme.muted)
                        Text(c.message, style = JcType.body, color = theme.text)
                    }
                }
                val viewer = user?.id
                val perms = user?.permissions
                if (expired) item { SeerrExpiredLine({ nav.push(Page.SeerrSettings) }, column.padding(top = 6.dp), Modifier.focusRequester(action)) }
                if (SeerrRequests.Issues.canAnswer(i, viewer, perms)) item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = column.padding(top = 6.dp)) {
                        CapsuleField(store.comment, { store.comment = it.take(SeerrRequests.Issues.MAX_COMMENT) }, stringResource(R.string.issue_reply_hint), singleLine = false)
                        SecondaryButton(stringResource(R.string.issue_reply), { store.answer(model) }, fullWidth = true, enabled = !store.busy && store.comment.isNotBlank())
                        SecondaryButton(if (i.open) stringResource(R.string.issue_mark_resolved) else stringResource(R.string.issue_reopen), { store.setResolved(model, i.open) },
                            Modifier.focusRequester(action), fullWidth = true, enabled = !store.busy)
                    }
                }
                if (SeerrRequests.Issues.canDelete(i, viewer, perms)) item {
                    SecondaryButton(stringResource(R.string.issue_delete), { confirmDelete = true }, column, fullWidth = true, danger = true, enabled = !store.busy)
                }
                if (!expired) error?.let { e -> item { ErrorText(e, column) } }
                item { BottomBarSpace() }
            }
        }
    }
    if (confirmDelete) ConfirmDialog(stringResource(R.string.issue_delete_q), stringResource(R.string.issue_delete_text), stringResource(R.string.delete),
        onConfirm = { store.delete(model) }, onDismiss = { confirmDelete = false }, danger = true)
}

/**
 * Das offene Blatt "Problem melden" einer Seite; null: keines. Es gehoert der Seite (`retained`): Drehen und eine Seite darueber lassen Art, Text und ein
 * laufendes Senden stehen. Beendet das System die App, bleiben Art und Text.
 */
@Composable
fun rememberIssueReport(item: BaseItem): MutableState<IssueReport?> {
    val model = LocalAppModel.current
    val saved = rememberSaveable { mutableStateOf<Pair<Int, String>?>(null) }
    val open = retained("issueReport") { mutableStateOf(saved.value?.let { (type, comment) -> IssueReport(model, item, type, comment) }) }
    val now = open.value?.let { it.type to it.comment }
    SideEffect { saved.value = now }
    return open
}

/**
 * "Problem melden" fuer einen Titel der Mediathek (Vorlage: Melden auf der Detailseite der Apple-App): auf dem Fernseher eine Dialogkarte in der Mitte
 * (Apple TV `TVDialogCard`, seit 1.2.79), sonst ein Blatt von unten. Gesendet schliesst es sich, der Hinweis sagt "Gemeldet. Danke!".
 *
 * Ist die Anmeldung bei Seerr abgelaufen, fuehrt "Erneut anmelden" in die Einstellungen, und zurueck auf der Seite steht das Blatt wieder da, wie es war.
 * Bis 1.2.128 stand nur der Grund da, ohne Weg, und der Text war verloren.
 */
@Composable
fun ReportIssue(report: IssueReport, onClose: () -> Unit) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val entry = LocalEntry.current
    val connection by model.seerr.connection.collectAsState()
    val expired = connection.status == SeerrHub.Status.UNAUTHORIZED
    // Nur ueber seiner Seite, und erst, wenn sie steht: es laege sonst ueber den Einstellungen
    val front = entry == null || nav.top === entry && nav.leaving == null
    if (!front) {
        LaunchedEffect(report.sent) { if (report.sent) onClose() }
        return
    }
    DisposableEffect(report) {
        report.shown = true
        onDispose { report.shown = false }
    }
    val signIn = { nav.push(Page.SeerrSettings) }
    if (LocalLayout.current.isTV) TvReportIssue(report, expired, signIn, onClose)
    else {
        var signingIn by remember { mutableStateOf(false) }
        AppSheet({ if (signingIn) signIn() else onClose() }) { close -> ReportIssueSheet(report, expired, { signingIn = true; close() }, close) }
    }
}

/**
 * Das Blatt: Art, bei Serien und Folgen Staffel und Folge, freiwilliger Kommentar. Ein Fehler steht oben, unten verdeckte ihn die Tastatur (Apple 119.10).
 */
@Composable
private fun ReportIssueSheet(report: IssueReport, expired: Boolean, onSignIn: () -> Unit, onClose: () -> Unit) {
    val theme = LocalTheme.current
    LaunchedEffect(report.sent) { if (report.sent) onClose() }
    // Rollt, wenn der Platz nicht reicht (Tastatur offen, grosse Schrift, Querformat)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 12.dp).widthIn(max = 640.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.report_problem), style = JcType.title2, color = theme.text, modifier = Modifier.semantics { heading() })
        Text(issueSubject(report.item), style = JcType.subheadline, color = theme.muted)
        if (expired) SeerrExpiredLine(onSignIn, Modifier.testTag("reportIssueError"))
        else report.error?.let { ErrorText(it, Modifier.testTag("reportIssueError")) }
        Segmented(SeerrClient.issueTypes().entries.map { it.key to it.value }, report.type, { report.type = it }, Modifier.fillMaxWidth())
        CapsuleField(report.comment, { report.comment = it.take(SeerrRequests.Issues.MAX_COMMENT) }, stringResource(R.string.issue_comment_hint), singleLine = false)
        Spacer(Modifier.height(4.dp))
        PrimaryButton(stringResource(R.string.issue_report), report::send, enabled = !report.busy && !expired, busy = report.busy)
        TextButton(stringResource(R.string.cancel), onClose, Modifier.align(Alignment.CenterHorizontally))
    }
}

/** Arten auf dem Fernseher (Apple TV `tvKinds`): ohne "Sonstiges", das ohne Kommentar nichts aussagt. */
private val TV_ISSUE_KINDS = listOf(1, 2, 3)

/**
 * Die Dialogkarte auf dem Fernseher (Apple TV `ReportIssueSheet.tvBody`): Video, Ton oder Untertitel als Zeilen mit Haken an der gewaehlten; nach der Wahl
 * geht der Fokus gleich auf "Melden". Kein Kommentarfeld (Tippen mit der Fernbedienung). Waehrend des Sendens bleibt "Melden" bedienbar (ein zweiter Druck
 * geht verloren, `PrimaryButton`): ein gesperrter Knopf verloere den Fokus. Derselbe Knopf heisst "Erneut anmelden", wenn die Anmeldung abgelaufen ist.
 */
@Composable
private fun TvReportIssue(report: IssueReport, expired: Boolean, onSignIn: () -> Unit, onClose: () -> Unit) {
    LaunchedEffect(report.sent) { if (report.sent) onClose() }
    val send = remember { FocusRequester() }
    val kinds = SeerrClient.issueTypes()
    TvDialogCard(stringResource(R.string.report_problem), issueSubject(report.item), onClose, actions = {
        PrimaryButton(stringResource(if (expired) R.string.sign_in_again else R.string.issue_report), { if (expired) onSignIn() else report.send() },
            Modifier.weight(1f).focusRequester(send), busy = report.busy)
        SecondaryButton(stringResource(R.string.cancel), onClose, Modifier.weight(1f), fullWidth = true)
    }) {
        TvDialogRows {
            TV_ISSUE_KINDS.forEach { kind ->
                TvPanelItem(kinds[kind].orEmpty(), {
                    report.type = kind
                    runCatching { send.requestFocus() }
                }, checked = report.type == kind, role = Role.RadioButton)
            }
        }
        (if (expired) seerrExpiredText() else report.error)?.let {
            Text(it, style = TvDialogNote, color = JcTheme.Danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

/** Worum es geht: der Titel, bei Folgen Serie mit Staffel und Folge. */
@Composable
private fun issueSubject(item: BaseItem): String = listOfNotNull(if (item.isEpisode) item.seriesName else item.name,
    if (item.isEpisode) stringResource(R.string.season_episode, item.parentIndexNumber ?: 0, item.indexNumber ?: 0) else null).joinToString(" · ")

/**
 * Eine Meldung im Entstehen, gemeinsam fuer Blatt und Dialogkarte: Art, Text und das Senden (`busy` waehrenddessen, ein zweites `send` geht verloren;
 * `sent` danach, `error` beim Scheitern). Jedes Blatt hat seine eigene. Seerr will seine eigene Nummer des Titels (`reportIssue` sucht sie ueber die
 * TMDB-Nummer); bei Folgen gilt die der Serie, dazu Staffel und Folge. Ohne Kommentar ein Ersatztext. Gesendet wird im Bereich der App, er setzt auf dem
 * Hauptfaden fort (Hinweis) und endet nicht mit der Seite: bis 1.2.127 ging eine Meldung verloren, wenn man waehrenddessen zurueckging.
 */
@Stable
class IssueReport(private val model: AppModel, val item: BaseItem, type: Int = 1, comment: String = "") {
    var type by mutableStateOf(type)
    var comment by mutableStateOf(comment)
    var busy by mutableStateOf(false)
        private set
    /** Nicht die abgelaufene Anmeldung bei Seerr: die sagt `ReportIssue`, bis neu angemeldet ist. */
    var error by mutableStateOf<String?>(null)
        private set
    var sent by mutableStateOf(false)
        private set
    /** Blatt bzw. Dialogkarte steht da und zeigt den Grund; sonst sagt ihn ein Hinweis. */
    var shown = false

    fun send() {
        val seerr = model.seerr.client.value ?: return
        val client = model.client.value ?: return
        if (busy) return
        busy = true; error = null
        val app = model.getApplication<Application>()
        model.viewModelScope.launch {
            try {
                val (mediaType, tmdb) = if (item.isEpisode || item.isSeries) {
                    val series = if (item.isSeries) item else item.seriesId?.let { client.getItem(it) }
                    "tv" to series?.tmdbId?.toIntOrNull()
                } else "movie" to item.tmdbId?.toIntOrNull()
                if (tmdb == null) throw SeerrError(app.getString(R.string.issue_no_tmdb))
                seerr.reportIssue(mediaType, tmdb, type, comment, app.getString(R.string.issue_fallback_comment), if (item.isEpisode) item.parentIndexNumber ?: 0 else 0,
                    if (item.isEpisode) item.indexNumber ?: 0 else 0)
                sent = true
                model.seerr.requested()
                Toast.makeText(app, R.string.issue_reported, Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                model.seerr.refused(seerr, e)
                val reason = if (e is JellyfinError) model.refused(client, e) ?: return@launch else e
                error = ConnectionTrouble.pageError(reason, "Problem melden").takeUnless { model.seerr.connection.value.status == SeerrHub.Status.UNAUTHORIZED }
                if (!shown) Toast.makeText(app, ConnectionTrouble.notDone(ConnectionTrouble.sentence(app.getString(R.string.issue_report_failed)), reason), Toast.LENGTH_LONG).show()
            } finally { busy = false }
        }
    }
}
