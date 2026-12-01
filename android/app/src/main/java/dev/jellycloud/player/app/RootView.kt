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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import dev.jellycloud.player.design.JellycloudTheme
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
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
    val mediaSourceId: String? = null,
    val audioIndex: Int? = null,
    val subtitleIndex: Int? = null,
    val fromStart: Boolean = false,
    /** Feste Stelle ("Auf diesem Geraet fortsetzen": wo das andere Geraet anhielt); sonst die gemerkte Stelle oder der Anfang. */
    val startTicks: Long? = null,
)

/** Startet die Wiedergabe. */
val LocalPlayItem = staticCompositionLocalOf<(PlayRequest) -> Unit> { {} }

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
    JellycloudTheme(ThemeName.stored(prefs.theme), prefs.accentHex) {
        CompositionLocalProvider(LocalAppModel provides model, LocalArtwork provides client?.artwork) {
            val screen = when {
                phase == AppModel.Phase.LAUNCHING -> 0
                phase == AppModel.Phase.SIGNED_OUT || adding -> 1
                else -> 2
            }
            Box(Modifier.fillMaxSize().background(LocalTheme.current.bg)) {
                AnimatedContent(screen, transitionSpec = { fadeIn(Motion.fade<Float>()) togetherWith fadeOut(Motion.fade<Float>()) }, label = "root") { s ->
                    when (s) {
                        0 -> Box(Modifier.fillMaxSize())
                        1 -> ConnectScreen(model)
                        else -> main()
                    }
                }
            }
        }
    }
}
