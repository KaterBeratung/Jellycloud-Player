package dev.jellycloud.player.ui.notifications

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.annotation.StringRes
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.AppNews
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.NotificationCenter
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.core.Notifications.AppNotification
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.design.CardFocusList
import dev.jellycloud.player.design.PlainIconButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.MediaTagChip
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.cardFocusList
import dev.jellycloud.player.design.cardFocusSlot
import dev.jellycloud.player.design.contentCard
import dev.jellycloud.player.design.fadesUnderHeader
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.design.primaryFocus
import dev.jellycloud.player.design.rowFocusSlot
import dev.jellycloud.player.ui.seerr.SeerrOpening
import dev.jellycloud.player.ui.settings.LocalRowInk
import dev.jellycloud.player.ui.settings.SectionNote
import dev.jellycloud.player.ui.settings.SettingsLine
import dev.jellycloud.player.ui.settings.SettingsRow
import dev.jellycloud.player.ui.settings.TvRowTitle
import dev.jellycloud.player.ui.settings.TvRowTitleStrong
import dev.jellycloud.player.ui.settings.TvSettingsList
import dev.jellycloud.player.ui.settings.TvSettingsTitle
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.Navigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.SubpageHeader
import dev.jellycloud.player.ui.shell.pageContentPadding
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.launch

// Die Mitteilungen des aktiven Profils (Vorlage: NotificationsView.swift der Apple-App, views/notifications.js der Windows-App): eine Seite, kein
// Reiter, geoeffnet aus dem Profilmenue. Neueste zuerst, je Mitteilung eine Karte mit Plakat, Ueberschrift (ungelesen halbfett mit rotem Punkt),
// Text, Stand als Tag und Zeit in Worten. Antippen oeffnet den Titel (Detailseite der Mediathek, sonst seine Seite bei Seerr; nie eine Wiedergabe) und
// merkt die Mitteilung als gelesen. Wischen nach links entfernt, nach rechts gelesen/ungelesen (wie die Wischaktionen der Apple-App); langes Druecken
// zeigt dieselben Aktionen. "Mehr": Alle gelesen, Alle entfernen (ohne Rueckfrage, wie die Mitteilungszentrale). Beim Oeffnen einmal ausdruecklich
// abgleichen, bei der Rueckkehr von einem Titel mit Mindestabstand.
// Seit 1.2.63 (Plan-Apple-B115 N4, Apple 115.10) stehen hier auch die Neuerungen der App, fuer jedes Profil, mit oder ohne Seerr: dieselbe Karte, an der
// Stelle des Plakats ein Symbol (frei, ohne Flaeche), kein Tag, nur die Zeit. Antippen merkt sie als gelesen und fuehrt an ihre Stelle (Profil, Filme,
// Einstellungen › Mediatheken).

private class Opened { var done = false }

/** Texte und Symbol einer Neuerung der App (`AppNews.catalog`); null fuer eine, die diese App nicht kennt. */
internal class NewsLook(@StringRes val title: Int, @StringRes val text: Int, val icon: ImageVector)

internal fun newsLook(id: String): NewsLook? = when (id) {
    AppNews.GOOGLE_CAST -> NewsLook(R.string.news_google_cast_title, R.string.news_google_cast_text, JcIcons.Cast)
    "news-115-zwei-adressen" -> NewsLook(R.string.news_two_addresses_title, R.string.news_two_addresses_text, JcIcons.Globe)
    "news-115-buchstaben" -> NewsLook(R.string.news_letters_title, R.string.news_letters_text, JcIcons.TextFormat)
    "news-115-filter-merken" -> NewsLook(R.string.news_remember_filters_title, R.string.news_remember_filters_text, JcIcons.Filter)
    AppNews.SHORTCUTS -> NewsLook(R.string.news_shortcuts_title, R.string.news_shortcuts_text, JcIcons.HandTap)
    else -> null
}

/**
 * Wohin eine Neuerung fuehrt (Apple AppNewsTarget), nie startet dabei etwas: Profil und Einstellungen › Mediatheken als Seite ueber den Mitteilungen,
 * Filme als Reiter auf seiner ersten Seite.
 */
internal fun openNews(target: AppNews.Target?, nav: Navigator, accountId: String?) {
    when (target) {
        AppNews.Target.PROFILE_EDITOR -> accountId?.let { nav.push(Page.ProfileEdit(it)) }
        AppNews.Target.LIBRARIES_SETTINGS -> nav.push(Page.SettingsLibraries)
        AppNews.Target.MOVIES -> nav.showRoot(MainTab.MOVIES)
        null -> Unit
    }
}

@Composable
fun NotificationsPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    val theme = LocalTheme.current
    val state by model.notifications.state.collectAsState()
    val scope = rememberCoroutineScope()
    val opening = remember { SeerrOpening(scope) }
    val opened = retained("opened") { Opened() }
    val reduced = LocalMotionReduced.current

    // Hier erwartet der Nutzer den Stand bei Seerr aktuell; kehrt er von der Seite eines Titels zurueck, gilt wieder der Mindestabstand
    LaunchedEffect(Unit) {
        val force = !opened.done
        opened.done = true
        model.syncNotifications(force = force)
    }

    fun open(n: AppNotification) {
        model.notifications.markRead(n.id)
        opening.open(Notifications.knownTitle(n), model, nav)
    }

    fun open(note: AppNews.Entry) {
        if (!note.read) model.notifications.markRead(note.id)
        openNews(AppNews.byId(note.id)?.target, nav, model.account.value?.id)
    }

    // Eine Neuerung, die diese Fassung nicht beschreiben kann, steht nicht da
    val entries = remember(state.entries) { state.entries.filter { it !is NotificationCenter.Entry.News || newsLook(it.id) != null } }
    // Ohne Seerr, ausgeschaltet oder einfach noch nichts: die leere Seite sagt, was gilt
    val empty = PageState.Empty(stringResource(R.string.notifications_none), JcIcons.Bell, when {
        !state.active -> stringResource(R.string.notifications_need_seerr)
        state.preferences.enabled -> stringResource(R.string.notifications_empty_on)
        else -> stringResource(R.string.notifications_empty_off)
    })
    val now = remember(state.entries) { System.currentTimeMillis() }
    // Der Satz zum Ausschalten gilt den Anfragen bei Seerr: ohne Seerr steht er nicht da
    val footer = if (state.active && !state.preferences.enabled) stringResource(R.string.notifications_off_note) else null
    val entry: @Composable (NotificationCenter.Entry, Modifier) -> Unit = { e, m ->
        when (e) {
            is NotificationCenter.Entry.Seerr -> NotificationCard(e.item, now, model, m) { open(e.item) }
            is NotificationCenter.Entry.News -> NewsCard(e.note, now, model, m) { open(e.note) }
        }
    }
    if (layout.isTV) {
        TvNotifications(entries, empty, footer, model, entry)
        return
    }
    Column(Modifier.fillMaxSize()) {
        SubpageHeader(stringResource(R.string.notifications), { nav.pop() }, trailing = { MoreMenu(model, entries.isNotEmpty(), entries.any { !it.read }) })
        if (entries.isEmpty()) {
            PageStatus(empty, Modifier.weight(1f))
            return@Column
        }
        val list = rememberLazyListState()
        LazyColumn(
            Modifier.fillMaxSize().fadesUnderHeader(list), list,
            contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = 6.dp, bottom = pageContentPadding().calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(entries, key = { it.id }) { e -> entry(e, Modifier.widthIn(max = layout.readable).then(if (reduced) Modifier else Modifier.animateItem())) }
            if (footer != null) {
                item(key = "footer") {
                    Text(footer, style = JcType.footnote, color = theme.muted, modifier = Modifier.widthIn(max = layout.readable).fillMaxWidth().padding(horizontal = 6.dp))
                }
            }
        }
    }
}

private const val TV_MARK_ALL = "tv:markAllRead"
private const val TV_REMOVE_ALL = "tv:removeAll"

/**
 * Fernseher (Apple TV `NotificationsView.page`): Seite im Aufbau der Einstellungen, die Zeilen ueber die Breite. Die Liste hat keine Leiste: "Alle als
 * gelesen markieren" (nur mit Ungelesenem) und "Alle entfernen" stehen als erste Zeilen, darunter je Mitteilung eine Zeile (`TvEntryRow`). Der Fokus
 * beginnt auf der ersten Mitteilung (Apple B145-I), nicht auf den Zeilen darueber. Verschwindet die Zeile mit dem Fokus (entfernt, alles gelesen),
 * bekommt ihn die an ihrem Platz, und zurueck von einem Titel liegt er wieder auf seiner Mitteilung (`CardFocusList`; bis 1.2.104 der Aufbau des
 * Handys mit "Mehr" im Kopf, der Fokus begann dort).
 */
@Composable
private fun TvNotifications(
    entries: List<NotificationCenter.Entry>, empty: PageState.Empty, footer: String?, model: AppModel,
    entry: @Composable (NotificationCenter.Entry, Modifier) -> Unit,
) {
    val title = stringResource(R.string.notifications)
    if (entries.isEmpty()) {
        // Nichts hier nimmt den Fokus. War die letzte Zeile eben noch da (entfernt, "Alle entfernen", ein Abgleich), faellt er mit ihr an das Fenster
        // zurueck und von dort auf den gewaehlten Reiter der oberen Leiste (`focusRestorer` in `TvTopBar`), wo er auch steht, wenn die Seite leer
        // aufgeht; eigener Code ist dafuer nicht noetig (Probe: `TvTest.mitteilungenAufDemFernseher`)
        Column(Modifier.fillMaxSize()) {
            TvSettingsTitle(title, Modifier.padding(horizontal = LocalLayout.current.pad))
            PageStatus(empty, Modifier.weight(1f))
        }
        return
    }
    val rows = retained("tvRows") { CardFocusList() }
    val anyUnread = entries.any { !it.read }
    val ids = remember(entries, anyUnread) {
        buildList {
            if (anyUnread) add(TV_MARK_ALL)
            add(TV_REMOVE_ALL)
            entries.forEach { add(it.id) }
        }
    }
    val first = ids.size - entries.size
    TvSettingsList(title, Modifier.cardFocusList(rows, ids)) {
        // Die Zeilen "Alle ..." gehoeren zur Liste (verschwindet eine mit dem Fokus, bekommt ihn die an ihrem Platz), aber nicht zum Gedaechtnis der
        // Seite (`rowFocusSlot`): sie fuehren nirgends hin, und es naehme der ersten Mitteilung den Fokus, der beim Laden zuerst auf ihnen liegt
        if (anyUnread) item(TV_MARK_ALL) {
            SettingsRow(stringResource(R.string.mark_all_as_read), modifier = Modifier.cardFocusSlot(rows, TV_MARK_ALL, 0)) { model.notifications.markAllRead() }
        }
        item(TV_REMOVE_ALL) {
            // 12 zum Abschnitt der Mitteilungen wie zwischen den Abschnitten der Einstellungen (die Liste stellt 8)
            Box(Modifier.padding(bottom = 4.dp)) {
                SettingsRow(stringResource(R.string.remove_all), danger = true, modifier = Modifier.cardFocusSlot(rows, TV_REMOVE_ALL, first - 1)) {
                    model.notifications.removeAll()
                }
            }
        }
        itemsIndexed(entries, key = { _, e -> e.id }) { i, e ->
            entry(e, Modifier.rowFocusSlot(rows, e.id, first + i).then(if (i == 0) Modifier.primaryFocus() else Modifier))
        }
        if (footer != null) item("footer") { SectionNote(footer) }
    }
}

@Composable
private fun MoreMenu(model: AppModel, enabled: Boolean, anyUnread: Boolean) {
    val theme = LocalTheme.current
    var open by remember { mutableStateOf(false) }
    Box {
        PlainIconButton(JcIcons.More, stringResource(R.string.more), { open = true }, enabled = enabled)
        AppMenu(open, { open = false }, title = stringResource(R.string.notifications)) {
            MenuItem(stringResource(R.string.mark_all_read), JcIcons.EnvelopeOpen, enabled = anyUnread) { open = false; model.notifications.markAllRead() }
            MenuItem(stringResource(R.string.remove_all), JcIcons.Trash, danger = true) { open = false; model.notifications.removeAll() }
        }
    }
}

@Composable
private fun MenuItem(title: String, icon: ImageVector, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) =
    AppMenuItem(title, onClick, icon, danger = danger, enabled = enabled)

/** Eine Mitteilung zu Seerr: Plakat, Ueberschrift und Text der Aenderung, Stand als Tag und Zeit. */
@Composable
private fun NotificationCard(n: AppNotification, now: Long, model: AppModel, modifier: Modifier, onOpen: () -> Unit) {
    val headline = remember(n.id, n.kind) { Notifications.headline(n) }
    val message = remember(n.id, n.kind) { Notifications.message(n) }
    EntryCard(n.id, n.read, headline, message, stringResource(R.string.open_title), model, modifier, onOpen,
        art = { frame -> RemoteImage(SeerrClient.imageUrl("w185", n.posterPath), frame.clip(RoundedCornerShape(8.dp)), placeholderTitle = n.title) },
        meta = {
            MediaTagChip(MediaTags.seerr(Notifications.stateOf(n)), surface = TagSurface.PAGE)
            EntryTime(n.date, now)
        })
}

/** Wann die Mitteilung kam, in Worten; auf der hellen Flaeche des Fokus (Fernseher) dunkel. */
@Composable
private fun EntryTime(date: Long, now: Long) {
    Text(Notifications.relativeTime(date, now), style = JcType.caption, color = LocalRowInk.current?.copy(alpha = 0.6f) ?: LocalTheme.current.muted, maxLines = 1)
}

/**
 * Eine Neuerung der App: Symbol statt Plakat (frei, ohne Flaeche), kein Tag (Tags gehoeren zu Titeln), nur die Zeit. Eine ohne Ziel (Kurzbefehle am
 * App-Symbol) nennt keine Aktion: Antippen merkt sie nur als gelesen.
 */
@Composable
private fun NewsCard(note: AppNews.Entry, now: Long, model: AppModel, modifier: Modifier, onOpen: () -> Unit) {
    val look = newsLook(note.id) ?: return
    val opens = if (AppNews.byId(note.id)?.target != null) stringResource(R.string.news_opens) else null
    EntryCard(note.id, note.read, stringResource(look.title), stringResource(look.text), opens, model, modifier, onOpen,
        art = { frame ->
            // Das Symbol halb so breit wie der Platz des Plakats (Apple 0,52); auf der hellen Flaeche des Fokus (Fernseher) dunkel
            Box(frame, contentAlignment = Alignment.Center) {
                Icon(look.icon, null, tint = LocalRowInk.current ?: LocalTheme.current.text, modifier = Modifier.fillMaxWidth(0.52f).aspectRatio(1f))
            }
        },
        meta = { EntryTime(note.date, now) })
}

/**
 * Ein Eintrag: links `art` (bekommt den Platz des Plakats als Modifier), daneben Ueberschrift (ungelesen halbfett mit rotem Punkt), Text und
 * `meta`. Handy und Tablet: eine Karte; Wischen nach links entfernt, nach rechts schaltet gelesen/ungelesen um und gleitet zurueck; langes Druecken
 * zeigt dieselben Aktionen. Fernseher: eine Zeile wie in den Einstellungen (`TvEntryRow`), `modifier` gilt dort ihrem Fokus.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryCard(id: String, read: Boolean, headline: String, message: String, openLabel: String?, model: AppModel, modifier: Modifier,
                      onOpen: () -> Unit, art: @Composable (Modifier) -> Unit, meta: @Composable () -> Unit) {
    val theme = LocalTheme.current
    var menu by remember { mutableStateOf(false) }
    val toggleLabel = stringResource(if (read) R.string.mark_unread else R.string.mark_read)
    val removeLabel = stringResource(R.string.remove)
    val unreadLabel = stringResource(R.string.unread)
    val toggle = { model.notifications.markRead(id, !read) }
    val remove = { model.notifications.remove(id) }
    // Fuer TalkBack eine Einheit (Ungelesen, Ueberschrift, Text, Stand, Zeit) mit den Aktionen des Wischens bzw. des Menues
    val actions = Modifier.semantics {
        customActions = listOf(
            CustomAccessibilityAction(toggleLabel) { toggle(); true },
            CustomAccessibilityAction(removeLabel) { remove(); true },
        )
    }
    val entryMenu: @Composable () -> Unit = {
        AppMenu(menu, { menu = false }, title = headline) {
            MenuItem(toggleLabel, if (read) JcIcons.Envelope else JcIcons.EnvelopeOpen) { menu = false; toggle() }
            MenuItem(removeLabel, JcIcons.Trash, danger = true) { menu = false; remove() }
        }
    }
    if (LocalLayout.current.isTV) {
        TvEntryRow(read, headline, message, openLabel, unreadLabel, modifier, actions, onOpen, { menu = true }, art, meta, entryMenu)
        return
    }
    val scope = rememberCoroutineScope()
    val swipe = rememberSwipeToDismissBoxState()
    val shape = RoundedCornerShape(18.dp)
    val interaction = remember { MutableInteractionSource() }

    SwipeToDismissBox(
        swipe,
        backgroundContent = {
            val direction = swipe.dismissDirection
            val (icon, tint) = when (direction) {
                SwipeToDismissBoxValue.EndToStart -> JcIcons.Trash to JcTheme.Danger
                else -> (if (read) JcIcons.Envelope else JcIcons.EnvelopeOpen) to theme.text
            }
            Box(
                Modifier.fillMaxSize().clip(shape).background(theme.surface2, shape).padding(horizontal = 22.dp),
                contentAlignment = if (direction == SwipeToDismissBoxValue.EndToStart) Alignment.CenterEnd else Alignment.CenterStart,
            ) { if (direction != SwipeToDismissBoxValue.Settled) Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp)) }
        },
        modifier = modifier.fillMaxWidth(),
        onDismiss = { value ->
            when (value) {
                SwipeToDismissBoxValue.EndToStart -> remove()
                SwipeToDismissBoxValue.StartToEnd -> {
                    toggle()
                    scope.launch { swipe.reset() }
                }
                SwipeToDismissBoxValue.Settled -> Unit
            }
        },
    ) {
        Box {
            Row(
                Modifier.fillMaxWidth().clip(shape).contentCard().pressFeedback(interaction, 0.98f, focusShape = RoundedCornerShape(18.dp))
                    .combinedClickable(interaction, null, role = Role.Button, onClickLabel = openLabel, onLongClick = { menu = true }, onClick = onOpen)
                    .then(actions)
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                art(Modifier.size(width = 54.dp, height = 81.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!read) UnreadDot(JcType.body, unreadLabel)
                        Text(headline, style = JcType.body.copy(fontWeight = if (read) FontWeight.Medium else FontWeight.SemiBold), color = theme.text,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(message, style = JcType.subheadline, color = theme.muted, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        meta()
                    }
                }
            }
            entryMenu()
        }
    }
}

/** Punkt "ungelesen" vor der Ueberschrift (`style`): auf der Mitte ihrer ersten Zeile (die leere gibt die Hoehe vor), nicht zwischen zweien. */
@Composable
private fun UnreadDot(style: TextStyle, label: String) {
    Box(contentAlignment = Alignment.Center) {
        Text("", style = style, modifier = Modifier.clearAndSetSemantics { })
        Box(Modifier.size(8.dp).background(JcTheme.Badge, CircleShape).semantics { contentDescription = label })
    }
}

/**
 * Fernseher: eine Mitteilung als Zeile der Einstellungen (Apple `PosterInfoRow` in `tvSettingsRow`: Plakat 46 × 69, Ueberschrift, Text, darunter Stand
 * und Zeit); mit dem Fokus weiss mit dunkler Schrift. Auswaehlen oeffnet, langes Druecken zeigt das Menue als Glaskarte an der Zeile. `focus`: ihr
 * Platz im Fokus-Gedaechtnis der Liste.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvEntryRow(
    read: Boolean, headline: String, message: String, openLabel: String?, unreadLabel: String, focus: Modifier, actions: Modifier,
    onOpen: () -> Unit, onMenu: () -> Unit, art: @Composable (Modifier) -> Unit, meta: @Composable () -> Unit, menu: @Composable () -> Unit,
) {
    val theme = LocalTheme.current
    Box {
        SettingsLine(focus.combinedClickable(interactionSource = null, indication = null, role = Role.Button, onClickLabel = openLabel,
            onLongClickLabel = stringResource(R.string.more), onLongClick = onMenu, onClick = onOpen).then(actions)) {
            val ink = LocalRowInk.current
            art(Modifier.size(width = 46.dp, height = 69.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!read) UnreadDot(TvRowTitleStrong, unreadLabel)
                    Text(headline, style = if (read) TvRowTitle else TvRowTitleStrong, color = ink ?: theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(message, style = JcType.footnote, color = ink?.copy(alpha = 0.7f) ?: theme.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    meta()
                }
            }
        }
        menu()
    }
}
