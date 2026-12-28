package dev.jellycloud.player.ui.seerr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.R
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.SeerrOwner
import dev.jellycloud.player.design.ErrorText
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.LocalRetryFeedback
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.ui.shell.LocalEntry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page

/** `SeerrHub.owner` beim Aufbau einer Seite: wem gehoert, was sie von Seerr zeigt; null: gerade niemandem. */
@Composable
fun seerrOwner(): SeerrOwner? {
    val model = LocalAppModel.current
    val hub = model.seerr
    // Neu gefragt, sobald sich etwas aendert, woran er haengt
    return remember(hub.client.collectAsState().value, hub.user.collectAsState().value, hub.connection.collectAsState().value, model.account.collectAsState().value?.id) { hub.owner }
}

/** Sein Konto (`SeerrOwner.account`), sobald Seerr den Benutzer bestaetigt hat; null: gerade keines, nichts laden. */
@Composable
fun seerrAccount(): Int? {
    val user by LocalAppModel.current.seerr.user.collectAsState()
    return seerrOwner()?.account.takeIf { user != null }
}

/** Die Anmeldung bei Seerr gilt nicht mehr: derselbe Hinweis auf jeder Seite, die Seerr zeigt, mit dem Weg zur neuen Anmeldung. */
@Composable
fun seerrExpired(): PageState.Action {
    val nav = LocalNavigator.current
    return PageState.Action(
        stringResource(R.string.seerr_expired), JcIcons.KeyOff, stringResource(R.string.seerr_expired_note), stringResource(R.string.sign_in_again),
    ) { nav.push(Page.SeerrSettings) }
}

/**
 * `seerrExpired` als Hinweis der ganzen Seite oder in ihrem Inhalt (`inline`). Fernseher: kam er nach einem "Erneut versuchen" der Seite an dessen Stelle,
 * hat sein Knopf den Fokus (der andere ist mit ihm fort, `RetryFeedback`).
 */
@Composable
fun SeerrExpired(modifier: Modifier = Modifier, inline: Boolean = false) {
    val feedback = LocalRetryFeedback.current
    val page = LocalEntry.current?.key
    val focus = remember { FocusRequester() }
    val takesFocus = feedback?.place?.let { it.page == page && feedback.grabsFocus(it) } == true
    LaunchedEffect(takesFocus) {
        if (!takesFocus) return@LaunchedEffect
        runCatching { focus.requestFocus() }
        feedback?.focusTaken()
    }
    DisposableEffect(feedback, page) { onDispose { feedback?.place?.takeIf { it.page == page }?.let(feedback::clear) } }
    PageStatus(seerrExpired(), modifier.focusRequester(focus), inline)
}

/**
 * Was ein "Erneut versuchen" meldet, das mit `error` scheiterte. Ist dabei die Anmeldung abgelaufen, steht `SeerrExpired` da: Handy und Tablet sagen es
 * nicht noch einmal in der Kapsel, der Fernseher gibt ihm daran den Fokus.
 */
fun SeerrHub.retryResult(error: String?, tv: Boolean): String? = error?.takeIf { tv || connection.value.status != SeerrHub.Status.UNAUTHORIZED }

/**
 * Was eine Seite an der Stelle ihres Inhalts zeigt, solange Seerr ihr keinen liefern kann: nicht verbunden, Anmeldung abgelaufen, oder es antwortet nicht und
 * der Benutzer ist noch nicht bekannt. null: sie laedt und zeigt selbst.
 */
@Composable
fun seerrHint(): PageState? {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val connection by model.seerr.connection.collectAsState()
    val user by model.seerr.user.collectAsState()
    return when (connection.status) {
        SeerrHub.Status.NONE -> PageState.Action(stringResource(R.string.seerr_not_connected), JcIcons.Tray, stringResource(R.string.requests_connect_note),
            stringResource(R.string.seerr_connect)) { nav.push(Page.SeerrSettings) }
        SeerrHub.Status.UNAUTHORIZED -> seerrExpired()
        SeerrHub.Status.UNREACHABLE -> if (user != null) null else {
            val trouble = remember(connection) { ConnectionTrouble.current } // fragt das System nach dem Netz: einmal je Stand, nicht je Bild
            PageState.Failed(trouble.title, trouble.message) { model.seerr.check(); model.seerr.retryFailure }
        }
        SeerrHub.Status.CHECKING, SeerrHub.Status.CONNECTED -> null
    }
}

/** Der Hinweis als ein Satz, wo der Inhalt stehen bleibt. */
@Composable
fun seerrExpiredText(): String = "${stringResource(R.string.seerr_expired)}. ${stringResource(R.string.seerr_expired_note)}"

/** Der Satz mit seinem Knopf darunter, in einem Formular oder unter dem, was stehen bleibt. */
@Composable
fun SeerrExpiredLine(onSignIn: () -> Unit, modifier: Modifier = Modifier, button: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ErrorText(seerrExpiredText())
        SecondaryButton(stringResource(R.string.sign_in_again), onSignIn, button, fullWidth = true)
    }
}
