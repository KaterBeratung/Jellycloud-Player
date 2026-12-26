package dev.jellycloud.player.ui.detail

import android.content.Context
import android.widget.Toast
import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewModelScope
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Aktionen einer Karte ohne Umweg ueber die Detailseite (Vorlage: ItemActions.swift der Apple-App): langes Druecken oeffnet ein Menue mit Abspielen,
// Von vorn, Aus "Weiterschauen" entfernen, Gesehen, Favorit und (bei Folgen) Zur Serie. Nach einer Aenderung melden die Seiten den neuen Stand
// (`itemStateChanged`), Haken und Reihen stimmen dann ueberall; scheitert sie, sagt es ein Hinweis, und sie zeigen, was beim Server steht.

/**
 * Eine Karte mit dem Menue beim langen Druecken. `card` bekommt die Aktion fuer das lange Druecken. `modifier` umgibt Karte und Menue: Abstaende zum Rand
 * gehoeren hierher, das Menue richtet sich nach diesem Rahmen (bis 1.2.127 stand es bei den Folgen am Rand des Bildschirms statt an der Zeile).
 */
@Composable
fun WithItemActions(item: BaseItem, modifier: Modifier = Modifier, card: @Composable (onLongClick: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        card { open = true }
        ItemActionsMenu(item, open) { open = false }
    }
}

@Composable
fun ItemActionsMenu(item: BaseItem, expanded: Boolean, onDismiss: () -> Unit) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val client by model.client.collectAsState()
    val context = LocalContext.current.applicationContext
    val playable = item.isMovie || item.isEpisode || item.type == "Video"
    val played = item.userData?.played == true
    val favorite = item.userData?.isFavorite == true
    fun change(isFavorite: Boolean, work: suspend (JellyfinClient) -> Unit) {
        onDismiss()
        val c = client ?: return
        // Im Bereich der App: die Karte kann mit der Aenderung aus ihrer Reihe fallen und die Seite zugehen, gemeldet wird der neue Stand trotzdem
        model.viewModelScope.launch {
            try { work(c); model.itemStateChanged(item) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                noteStateNotSaved(context, model, c, item, isFavorite, e)
            }
        }
    }
    AppMenu(expanded, onDismiss, title = item.name) {
        if (playable || item.isSeries) Row(if (item.resumeSeconds != null) stringResource(R.string.resume) else stringResource(R.string.play), JcIcons.Play) { onDismiss(); model.play(PlayRequest(item)) }
        if (playable && item.resumeSeconds != null) {
            Row(stringResource(R.string.start_over), JcIcons.Restart) { onDismiss(); model.play(PlayRequest(item, fromStart = true)) }
            // Jellyfin kennt kein eigenes "Entfernen": als ungesehen markiert verliert der Eintrag seine Stelle und faellt aus der Reihe (ein Film mit
            // allen Teilen: bis 1.2.128 behielt ein spaeterer seine Stelle, und "Abspielen" begann mitten in ihm)
            Row(stringResource(R.string.remove_from_continue), JcIcons.Close) { change(false) { it.setPlayed(item, false) } }
        }
        Row(if (played) stringResource(R.string.mark_unwatched) else stringResource(R.string.mark_watched), if (played) JcIcons.Circle else JcIcons.CheckCircle) {
            change(false) { it.setPlayed(item, !played) }
        }
        Row(if (favorite) stringResource(R.string.favorite_remove) else stringResource(R.string.favorite_add), if (favorite) JcIcons.HeartOff else JcIcons.Heart) {
            change(true) { it.setFavorite(item.id, !favorite) }
        }
        if (item.isEpisode && item.seriesId != null) Row(stringResource(R.string.go_to_show), JcIcons.Tv) { onDismiss(); nav.openOrReturn(Page.Detail(item.seriesId, item.seriesName)) }
    }
}

/**
 * Der Server hat "Gesehen" bzw. Favorit nicht angenommen: ein Hinweis sagt es, mit kurzem Grund (Apple `noteNotDone`, Build 112, 121.5); ist die Sitzung
 * abgelaufen, geht es zur Anmeldung. Die Seiten lesen den Stand trotzdem neu: von mehreren Teilen kann er schon einige angenommen haben, und vielleicht kam
 * nur seine Antwort nicht an. Auf dem Hauptfaden aufzurufen (Toast).
 */
internal suspend fun noteStateNotSaved(context: Context, model: AppModel, client: JellyfinClient, item: BaseItem, isFavorite: Boolean, e: Exception) {
    val reason = if (e is JellyfinError) model.refused(client, e) ?: return else e
    Toast.makeText(context, ConnectionTrouble.notDone(context.getString(if (isFavorite) R.string.favorite_not_saved else R.string.watched_not_saved), reason),
        Toast.LENGTH_LONG).show()
    model.itemStateChanged(item)
}

@Composable
private fun Row(title: String, icon: ImageVector, onClick: () -> Unit) = AppMenuItem(title, onClick, icon)
