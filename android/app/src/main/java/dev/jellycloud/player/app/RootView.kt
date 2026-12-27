package dev.jellycloud.player.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import dev.jellycloud.player.R
import dev.jellycloud.player.design.JellycloudTheme
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.NoticeDialog
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.ui.connect.ConnectScreen

/** Das App-Modell fuer alle Seiten. */
val LocalAppModel = staticCompositionLocalOf<AppModel> { error("AppModel fehlt") }

/**
 * Was abgespielt werden soll: ein Film oder eine Folge (eine Serie startet ihre naechste Folge), auf Wunsch mit Fassung, Ton und Untertitel der
 * Detailseite und von vorn statt an der gemerkten Stelle.
 */
data class PlayRequest(
    val item: dev.jellycloud.player.core.BaseItem,
    /** Nur, was jemand verlangt hat: es gilt auch fuer das, was danach kommt (`TrackWish`). */
    val choice: dev.jellycloud.player.core.TrackWish.Choice = dev.jellycloud.player.core.TrackWish.Choice(),
    val fromStart: Boolean = false,
    /** Feste Stelle ("Auf diesem Geraet fortsetzen": wo das andere Geraet anhielt); sonst die gemerkte Stelle oder der Anfang. */
    val startTicks: Long? = null,
    /**
     * Film aus mehreren Dateien: der erste Teil (Eintrag der Mediathek), wenn ein Teil von der Detailseite startet. Nur der erste nennt die Teile; so kennt
     * die Wiedergabe sie auch, wenn ein spaeterer startet (Liste "Teile", der naechste am Ende).
     */
    val partsOf: String? = null,
    /** Ausdruecklich auf diesem Geraet ("Hier fortsetzen"), auch waehrend einer Uebertragung (`CastHub.takes`). */
    val here: Boolean = false,
    /** Der Titel lief eben auf dem anderen Geraet: mit welchen Spuren, ohne dass jemand sie verlangt haette, und in welcher Fassung die Titel davor. */
    val playing: dev.jellycloud.player.core.Media.StreamChoice? = null,
    val versionName: String? = null,
)

/** Die Startanimation steht noch ueber der Oberflaeche: ein Hinweis unten ("Verbunden über …") wartet, bis sie geht (Apple 115.9). */
val LocalStartAnimation = compositionLocalOf { false }

/**
 * Wurzel der Oberflaeche (Vorlage: RootView.swift der Apple-App): Design aus den Einstellungen, dann je nach Phase die Anmeldung (auch beim
 * Hinzufuegen eines Profils) oder die Hauptansicht. Beim Start steht bis zum Lesen der Profile nur die Seitenfarbe da (kein Aufblitzen der Anmeldung).
 */
@Composable
fun RootView(model: AppModel, main: @Composable () -> Unit) {
    val prefs by model.prefs.collectAsState()
    val phase by model.phase.collectAsState()
    val adding by model.isAddingAccount.collectAsState()
    val client by model.client.collectAsState()
    val full by model.profileLimitNotice.collectAsState()
    JellycloudTheme(ThemeName.stored(prefs.theme), prefs.accentHex) {
        CompositionLocalProvider(LocalAppModel provides model, LocalArtwork provides client?.artwork) {
            val screen = when {
                phase == AppModel.Phase.LAUNCHING -> 0
                phase == AppModel.Phase.SIGNED_OUT || adding -> 1
                else -> 2
            }
            // Startanimation bei jedem Kaltstart (nicht nach dem Drehen oder wenn das System die App wiederherstellt); bis zu ihrem Einblenden ist die
            // Oberflaeche unsichtbar und kommt dann mit einem leichten Heranzoomen hinter ihr hervor
            var splash by rememberSaveable { mutableStateOf(AppModel.showStartAnimation) }
            var reveal by remember { mutableFloatStateOf(if (splash) 0f else 1f) }
            val startReady by model.startReady.collectAsState()
            val reduced = LocalMotionReduced.current
            // "Profil hinzufügen" legt die Anmeldung ueber die Hauptansicht: abgebrochen, stehen ihre Seiten da wie zuvor (Rollstand, offene Abschnitte,
            // Eingaben). Nach dem Abmelden bleibt nichts davon gemerkt, und die Anmeldung selbst merkt sich nie etwas (Passwort)
            val kept = rememberSaveableStateHolder()
            LaunchedEffect(phase) { if (phase == AppModel.Phase.SIGNED_OUT) kept.removeState("main") }
            Box(Modifier.fillMaxSize().background(LocalTheme.current.bg)) {
                Box(Modifier.fillMaxSize().graphicsLayer {
                    alpha = reveal
                    if (!reduced) { scaleX = 1.06f - 0.06f * reveal; scaleY = scaleX }
                }) {
                    CompositionLocalProvider(LocalStartAnimation provides splash) {
                        AnimatedContent(screen, transitionSpec = { fadeIn(Motion.fade<Float>()) togetherWith fadeOut(Motion.fade<Float>()) }, label = "root") { s ->
                            when (s) {
                                0 -> Box(Modifier.fillMaxSize())
                                1 -> Box(Modifier.fillMaxSize()) {
                                    dev.jellycloud.player.design.AmbientGlow(dev.jellycloud.player.core.Glow.Scope.SIGN_IN)
                                    val expirations by model.expirations.collectAsState()
                                    key(expirations) { ConnectScreen(model) }
                                }
                                else -> kept.SaveableStateProvider("main") { main() }
                            }
                        }
                    }
                }
                if (splash) StartAnimation(ready = startReady || phase == AppModel.Phase.SIGNED_OUT, reduced = reduced, reveal = { reveal = it }) {
                    reveal = 1f
                    splash = false
                }
            }
            // "Profil hinzufügen" mit vier Profilen (Profilmenue, Einstellungen › Konto). Bis 1.2.127 zeigte das niemand an: der Knopf tat einfach nichts
            if (full) NoticeDialog(stringResource(R.string.profiles_full), stringResource(R.string.profiles_full_text), model::dismissProfileLimitNotice)
        }
    }
}
