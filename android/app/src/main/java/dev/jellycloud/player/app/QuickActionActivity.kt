package dev.jellycloud.player.app

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.ShortcutManager
import android.os.Build
import android.os.Bundle
import dev.jellycloud.player.MainActivity
import dev.jellycloud.player.core.QuickActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

// Empfang der Kurzbefehle am App-Symbol (Plan-Apple-B115 N5, Apple 115.1; Regeln: `core/QuickActions.kt`, Anmelden beim System: `AppShortcuts`).
// Ein Kurzbefehl startet nicht die Hauptansicht selbst, sondern diese unsichtbare Zwischenstation in einer eigenen Aufgabe: das System gibt dem Intent
// eines Kurzbefehls immer FLAG_ACTIVITY_NEW_TASK mit, und ein Start der Hauptansicht in ihre Aufgabe haette entweder eine zweite Hauptansicht obenauf
// gelegt oder (mit CLEAR_TOP) den Player darueber geschlossen. Hier wird der Kurzbefehl abgelegt und die vorhandene Aufgabe der App so nach vorn
// geholt, wie sie war (mit offenem Player, mit Unterseiten); ohne Aufgabe startet die App wie vom Symbol.

/**
 * Ein angetippter Kurzbefehl, bis die Hauptansicht ihn abnimmt (`MainShell`, nach dem Ende der Startanimation; Apple `pendingQuickAction`). Gehoert dem
 * Prozess, nicht einer Activity: die Hauptansicht kann beim Antippen noch gar nicht stehen (Start durch den Kurzbefehl).
 */
object QuickActionInbox {
    private val _pending = MutableStateFlow<QuickActions.Target?>(null)
    val pending: StateFlow<QuickActions.Target?> = _pending.asStateFlow()

    fun post(target: QuickActions.Target) { _pending.value = target }

    /** Nimmt den wartenden Kurzbefehl, genau einmal. */
    fun take(): QuickActions.Target? = _pending.getAndUpdate { null }

    fun clear() { _pending.value = null }
}

class QuickActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = QuickActions.Target.of(intent?.action, intent?.getStringExtra(QuickActions.KEY_ITEM), intent?.getStringExtra(QuickActions.KEY_PROFILE))
        if (target != null) {
            // Fuer die Reihenfolge, die der Starter vorschlaegt
            if (Build.VERSION.SDK_INT >= 25) runCatching { getSystemService(ShortcutManager::class.java)?.reportShortcutUsed(target.action.id) }
            // Laeuft der Player, bleibt es dabei: der Kurzbefehl verfaellt (sonst kaeme er nach dem Schliessen des Players hinterher)
            if (!PlaybackHost.isActive) QuickActionInbox.post(target)
        }
        bringAppToFront()
        finish()
    }
}

/** Holt die Aufgabe der App nach vorn, wie sie war (auch mit offenem Player); gibt es keine, startet die App wie vom Symbol. */
internal fun Activity.bringAppToFront() {
    val main = MainActivity::class.java.name
    val task = runCatching {
        getSystemService(ActivityManager::class.java)?.appTasks?.firstOrNull { it.taskInfo.baseActivity?.className == main }
    }.getOrNull()
    if (task != null && runCatching { task.moveToFront() }.isSuccess) return
    startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
}
