package dev.jellycloud.player

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalPlayItem
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.app.RootView
import dev.jellycloud.player.app.SystemNotifications
import dev.jellycloud.player.core.Glow
import dev.jellycloud.player.design.AmbientGlow
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.ui.connect.QuickConnectAuthorizeScreen
import dev.jellycloud.player.ui.detail.DetailPage
import dev.jellycloud.player.ui.home.HomePage
import dev.jellycloud.player.ui.home.HomeRowsEditor
import dev.jellycloud.player.ui.library.LibraryPushedPage
import dev.jellycloud.player.ui.library.LibraryTabPage
import dev.jellycloud.player.ui.notifications.NotificationSettingsPage
import dev.jellycloud.player.ui.notifications.NotificationsPage
import dev.jellycloud.player.ui.person.PersonPage
import dev.jellycloud.player.ui.search.SearchPage
import dev.jellycloud.player.ui.seerr.RequestsPage
import dev.jellycloud.player.ui.seerr.SeerrIssuePage
import dev.jellycloud.player.ui.seerr.SeerrIssuesPage
import dev.jellycloud.player.ui.seerr.SeerrSettingsPage
import dev.jellycloud.player.ui.seerr.SeerrTitlePage
import dev.jellycloud.player.ui.settings.AccountSettingsPage
import dev.jellycloud.player.ui.settings.AdminSettingsPage
import dev.jellycloud.player.ui.settings.AppearanceSettingsPage
import dev.jellycloud.player.ui.settings.GlowAreaPage
import dev.jellycloud.player.ui.settings.InfoSettingsPage
import dev.jellycloud.player.ui.settings.PlayerSettingsPage
import dev.jellycloud.player.ui.settings.ProfileEditor
import dev.jellycloud.player.ui.settings.SettingsPage
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.Entry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.MainShell
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.PageHeader
import dev.jellycloud.player.ui.shell.SubpageHeader

/** Die eine Activity der Oberflaeche (dazu die PlayerActivity aus dem Modul android/player). Kanten bis zum Rand, Systemleisten durchsichtig. */
class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // Start durch das Antippen einer Mitteilung: das Ziel wartet, bis die Hauptansicht steht (nach dem Drehen nicht noch einmal)
        if (savedInstanceState == null) model.openNotification(SystemNotifications.takeTarget(intent))
        setContent {
            RootView(model) {
                MainShell { entry -> AppPage(entry) { request -> PlaybackHost.start(this, model, request) } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        model.openNotification(SystemNotifications.takeTarget(intent))
    }
}

/**
 * Bereich des Ambient Glow je Seite (wie GlowScope der Apple-App): Filme und Personen "Filme", Serien, Suche, Anfragen samt gemeldeten Problemen,
 * von der Startseite geoeffnete Mediatheken, alle Seiten der Einstellungen samt Mitteilungen. Kein Glow auf Detailseiten und Seiten eines Titels.
 */
private fun glowScope(page: Page): Glow.Scope? = when (page) {
    is Page.Root -> when (page.tab) {
        MainTab.HOME -> null
        MainTab.MOVIES -> Glow.Scope.MOVIES
        MainTab.SHOWS -> Glow.Scope.SERIES
        MainTab.REQUESTS -> Glow.Scope.REQUESTS
        MainTab.SEARCH -> Glow.Scope.SEARCH
    }
    is Page.Detail, is Page.SeerrTitle -> null
    is Page.Library -> Glow.Scope.LIBRARIES
    is Page.Person, is Page.SeerrPerson -> Glow.Scope.MOVIES
    Page.SeerrIssues, is Page.SeerrIssue -> Glow.Scope.REQUESTS
    Page.Settings, is Page.ProfileEdit, Page.QuickConnectAuthorize, Page.HomeRowsEditor, Page.SeerrSettings, Page.Notifications, Page.NotificationSettings,
    Page.SettingsAccount, Page.SettingsPlayer, Page.SettingsAppearance, Page.SettingsInfo, Page.SettingsAdmin -> Glow.Scope.SETTINGS
    // Die Seite eines Bereichs zeigt dessen Glow (Vorschau der Wahl)
    is Page.SettingsGlowArea -> Glow.Scope.of(page.scope) ?: Glow.Scope.SETTINGS
}

/** Die Seiten der App je Eintrag eines Seitenstapels. */
@Composable
private fun AppPage(entry: Entry, play: (PlayRequest) -> Unit) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val client by model.client.collectAsState()
    // Ambient Glow hinter der Seite, im Bereich, zu dem sie gehoert (die Startseite zeichnet ihren eigenen: der untere Schein endet unter dem Banner)
    glowScope(entry.page)?.let { AmbientGlow(it) }
    CompositionLocalProvider(LocalPlayItem provides play) {
        when (val page = entry.page) {
            is Page.Root -> when (page.tab) {
                MainTab.HOME -> HomePage()
                MainTab.MOVIES, MainTab.SHOWS -> LibraryTabPage(page.tab)
                MainTab.REQUESTS -> RequestsPage()
                MainTab.SEARCH -> SearchPage()
            }
            is Page.Detail -> DetailPage(page)
            Page.Settings -> SettingsPage()
            is Page.ProfileEdit -> Column(Modifier.fillMaxSize()) {
                SubpageHeader("Profil", { nav.pop() })
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = LocalLayout.current.pad)) {
                    ProfileEditor(model, page.accountId, onClose = { nav.pop() })
                    BottomBarSpace()
                }
            }
            Page.QuickConnectAuthorize -> Column(Modifier.fillMaxSize()) {
                SubpageHeader("Quick Connect", { nav.pop() })
                Box(Modifier.fillMaxWidth().padding(LocalLayout.current.pad), contentAlignment = Alignment.TopCenter) {
                    client?.let { QuickConnectAuthorizeScreen(it, { nav.pop() }) }
                }
            }
            Page.HomeRowsEditor -> HomeRowsEditor()
            is Page.Library -> LibraryPushedPage(page)
            is Page.Person -> PersonPage(page)
            is Page.SeerrPerson -> PersonPage(page)
            Page.SeerrSettings -> SeerrSettingsPage()
            is Page.SeerrTitle -> SeerrTitlePage(page)
            Page.SeerrIssues -> SeerrIssuesPage()
            is Page.SeerrIssue -> SeerrIssuePage(page)
            Page.Notifications -> NotificationsPage()
            Page.NotificationSettings -> NotificationSettingsPage()
            Page.SettingsAccount -> AccountSettingsPage()
            Page.SettingsPlayer -> PlayerSettingsPage()
            Page.SettingsAppearance -> AppearanceSettingsPage()
            Page.SettingsInfo -> InfoSettingsPage()
            Page.SettingsAdmin -> AdminSettingsPage()
            is Page.SettingsGlowArea -> GlowAreaPage(page)
        }
    }
}
