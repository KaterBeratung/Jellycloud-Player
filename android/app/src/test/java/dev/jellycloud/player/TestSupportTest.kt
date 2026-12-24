package dev.jellycloud.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Jeder Test beginnt mit den Einstellungen der Installation, gleich was ein voriger im selben Prozess gespeichert hat (`useTestAccounts`). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TestSupportTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun einstellungenVonVorn() = runBlocking {
        val scope = CoroutineScope(Job())
        val settings = SettingsStore(ApplicationProvider.getApplicationContext<Context>(), scope)
        settings.update { it.copy(accentHex = "#8b5cf6", maxBitrateMbps = 8) }
        useTestAccounts(temp.root)
        assertEquals(AppPrefs(), settings.current())
        scope.cancel()
    }
}
