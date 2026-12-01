package dev.jellycloud.player.ui.notifications

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.core.Notifications.AppNotification
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.design.GlassIconButton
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
import dev.jellycloud.player.design.contentCard
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.ui.seerr.SeerrOpening
import dev.jellycloud.player.ui.shell.LocalNavigator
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

private class Opened { var done = false }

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

    Column(Modifier.fillMaxSize()) {
        SubpageHeader("Mitteilungen", { nav.pop() }, trailing = { MoreMenu(model, state.items.isNotEmpty(), state.unread > 0) })
        if (state.items.isEmpty()) {
            // Ohne Seerr, ausgeschaltet oder einfach noch nichts: die leere Seite sagt, was gilt
            val message = when {
                !state.active -> "Mitteilungen gibt es zu deinen Anfragen bei Seerr. Verbinde Seerr in den Einstellungen."
                state.preferences.enabled -> "Hier steht, wenn sich bei deinen Anfragen etwas tut: genehmigt, abgelehnt oder verfügbar."
                else -> "Mitteilungen sind ausgeschaltet. Einschalten kannst du sie unter Einstellungen › Mitteilungen."
            }
            PageStatus(PageState.Empty("Keine Mitteilungen", JcIcons.Bell, message), Modifier.weight(1f))
            return@Column
        }
        val now = remember(state.items) { System.currentTimeMillis() }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = 6.dp, bottom = pageContentPadding().calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(state.items, key = { it.id }) { n ->
                NotificationCard(n, now, model, Modifier.widthIn(max = layout.readable).then(if (reduced) Modifier else Modifier.animateItem())) { open(n) }
            }
            if (!state.preferences.enabled) {
                item(key = "footer") {
                    Text("Mitteilungen sind ausgeschaltet: die App fragt Seerr nicht nach Änderungen. Einschalten kannst du sie unter Einstellungen › Mitteilungen.",
                        style = JcType.footnote, color = theme.muted, modifier = Modifier.widthIn(max = layout.readable).fillMaxWidth().padding(horizontal = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun MoreMenu(model: AppModel, enabled: Boolean, anyUnread: Boolean) {
    val theme = LocalTheme.current
    var open by remember { mutableStateOf(false) }
    Box {
        GlassIconButton(JcIcons.More, "Mehr", { open = true }, size = 42.dp, iconSize = 21.dp, enabled = enabled)
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(20.dp), containerColor = theme.surface2) {
            MenuItem("Alle gelesen", JcIcons.EnvelopeOpen, enabled = anyUnread) { open = false; model.notifications.markAllRead() }
            MenuItem("Alle entfernen", JcIcons.Trash, danger = true) { open = false; model.notifications.removeAll() }
        }
    }
}

@Composable
private fun MenuItem(title: String, icon: ImageVector, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val color = when { danger -> JcTheme.Danger; enabled -> theme.text; else -> theme.faint }
    DropdownMenuItem(
        text = { Text(title, style = JcType.body, color = color) },
        leadingIcon = { Icon(icon, null, tint = if (danger) color else if (enabled) theme.muted else theme.faint, modifier = Modifier.size(21.dp)) },
        onClick = onClick, enabled = enabled,
    )
}

/** Eine Mitteilung als Karte. Wischen nach links entfernt, nach rechts schaltet gelesen/ungelesen um und gleitet zurueck. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotificationCard(n: AppNotification, now: Long, model: AppModel, modifier: Modifier, onOpen: () -> Unit) {
    val theme = LocalTheme.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    val swipe = rememberSwipeToDismissBoxState()
    val shape = RoundedCornerShape(18.dp)
    val headline = remember(n.id, n.kind) { Notifications.headline(n) }
    val message = remember(n.id, n.kind) { Notifications.message(n) }
    val toggleLabel = if (n.read) "Als ungelesen markieren" else "Als gelesen markieren"
    val toggle = { model.notifications.markRead(n.id, !n.read) }
    val remove = { model.notifications.remove(n.id) }
    val interaction = remember { MutableInteractionSource() }

    SwipeToDismissBox(
        swipe,
        backgroundContent = {
            val direction = swipe.dismissDirection
            val (icon, tint) = when (direction) {
                SwipeToDismissBoxValue.EndToStart -> JcIcons.Trash to JcTheme.Danger
                else -> (if (n.read) JcIcons.Envelope else JcIcons.EnvelopeOpen) to theme.text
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
                // Fuer TalkBack eine Einheit (Ungelesen, Ueberschrift, Text, Stand, Zeit) mit den Aktionen des Wischens
                Modifier.fillMaxWidth().clip(shape).contentCard().pressFeedback(interaction, 0.98f, focusShape = RoundedCornerShape(18.dp))
                    .combinedClickable(interaction, null, role = Role.Button, onClickLabel = "Titel öffnen", onLongClick = { menu = true }, onClick = onOpen)
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction(toggleLabel) { toggle(); true },
                            CustomAccessibilityAction("Entfernen") { remove(); true },
                        )
                    }
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RemoteImage(SeerrClient.imageUrl("w185", n.posterPath), Modifier.size(width = 54.dp, height = 81.dp).clip(RoundedCornerShape(8.dp)),
                    placeholderTitle = n.title)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!n.read) Box(Modifier.size(8.dp).background(JcTheme.Badge, CircleShape).semantics { contentDescription = "Ungelesen" })
                        Text(headline, style = JcType.body.copy(fontWeight = if (n.read) FontWeight.Medium else FontWeight.SemiBold), color = theme.text,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(message, style = JcType.subheadline, color = theme.muted, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MediaTagChip(MediaTags.seerr(Notifications.stateOf(n)), surface = TagSurface.PAGE)
                        Text(Notifications.relativeTime(n.date, now), style = JcType.caption, color = theme.faint, maxLines = 1)
                    }
                }
            }
            DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp), containerColor = theme.surface2) {
                MenuItem(toggleLabel, if (n.read) JcIcons.Envelope else JcIcons.EnvelopeOpen) { menu = false; toggle() }
                MenuItem("Entfernen", JcIcons.Trash, danger = true) { menu = false; remove() }
            }
        }
    }
}
