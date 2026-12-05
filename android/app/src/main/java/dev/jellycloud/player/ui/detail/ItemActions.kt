package dev.jellycloud.player.ui.detail

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalPlayItem
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Aktionen einer Karte ohne Umweg ueber die Detailseite (Vorlage: ItemActions.swift der Apple-App): langes Druecken oeffnet ein Menue mit Abspielen,
// Von vorn, Aus "Weiterschauen" entfernen, Gesehen, Favorit und (bei Folgen) Zur Serie. Nach einer Aenderung melden die Seiten den neuen Stand
// (`itemStateChanged`), Haken und Reihen stimmen dann ueberall; scheitert sie, bleibt alles, wie es war.

/** Eine Karte mit dem Menue beim langen Druecken. `card` bekommt die Aktion fuer das lange Druecken. */
@Composable
fun WithItemActions(item: BaseItem, card: @Composable (onLongClick: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        card { open = true }
        ItemActionsMenu(item, open) { open = false }
    }
}

@Composable
fun ItemActionsMenu(item: BaseItem, expanded: Boolean, onDismiss: () -> Unit) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val play = LocalPlayItem.current
    val client by model.client.collectAsState()
    val scope = rememberCoroutineScope()
    val playable = item.isMovie || item.isEpisode || item.type == "Video"
    val played = item.userData?.played == true
    val favorite = item.userData?.isFavorite == true
    fun change(work: suspend (JellyfinClient) -> Unit) {
        onDismiss()
        val c = client ?: return
        scope.launch {
            try { work(c); model.itemStateChanged(item.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }
    AppMenu(expanded, onDismiss, title = item.name) {
        if (playable || item.isSeries) Row(if (item.resumeSeconds != null) stringResource(R.string.resume) else stringResource(R.string.play), JcIcons.Play) { onDismiss(); play(PlayRequest(item)) }
        if (playable && item.resumeSeconds != null) {
            Row(stringResource(R.string.start_over), JcIcons.Refresh) { onDismiss(); play(PlayRequest(item, fromStart = true)) }
            // Jellyfin kennt kein eigenes "Entfernen": als ungesehen markiert verliert der Eintrag seine Stelle und faellt aus der Reihe
            Row(stringResource(R.string.remove_from_continue), JcIcons.Close) { change { it.setPlayed(item.id, false) } }
        }
        Row(if (played) stringResource(R.string.mark_unwatched) else stringResource(R.string.mark_watched), if (played) JcIcons.Circle else JcIcons.CheckCircle) {
            change { it.setPlayed(item.id, !played) }
        }
        Row(if (favorite) stringResource(R.string.favorite_remove) else stringResource(R.string.favorite_add), if (favorite) JcIcons.HeartOff else JcIcons.Heart) {
            change { it.setFavorite(item.id, !favorite) }
        }
        if (item.isEpisode && item.seriesId != null) Row(stringResource(R.string.go_to_show), JcIcons.Tv) { onDismiss(); nav.push(Page.Detail(item.seriesId, item.seriesName)) }
    }
}

@Composable
private fun Row(title: String, icon: ImageVector, onClick: () -> Unit) = AppMenuItem(title, onClick, icon)
