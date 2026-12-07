package dev.jellycloud.player.app

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import dev.jellycloud.player.R
import dev.jellycloud.player.core.QuickActions

/**
 * Kurzbefehle am App-Symbol gegenueber dem System (Plan-Apple-B115 N5; Apple HomeScreenActions): meldet die Eintraege als dynamische Kurzbefehle an
 * (ab Android 7.1, nicht auf dem Fernseher). Welche Eintraege es gibt und was in ihnen steht, regelt `QuickActions`; das Antippen nimmt
 * `QuickActionActivity` an. Nur dynamische Eintraege (keine festen im Manifest): ohne Anmeldung steht keiner am Symbol, "Anfragen" nur mit Seerr.
 * Das System bewahrt sie ueber das Ende der App hinaus auf.
 *
 * Android zeigt je Eintrag eine Zeile: die lange Beschriftung, wenn sie passt, sonst die kurze. "Weiterschauen" hat als lange den Titel (bei Folgen
 * "Serie · S1 · E2", das Symbol sagt "abspielen"), als kurze "Weiterschauen".
 */
class AppShortcuts(private val context: Context) {
    /** Was ein Eintrag beim System ist, mit den Texten in der Sprache der Oberflaeche (nach einem Sprachwechsel neu geschrieben). */
    private data class Spec(val id: String, val short: String, val long: String, val item: String?, val profile: String?, val rank: Int)

    /** Was zuletzt angemeldet wurde: gleiche Eintraege werden nicht erneut geschrieben. */
    private var published: List<Spec>? = null

    /** Meldet die Eintraege beim System an (eine leere Liste entfernt alle). Lehnt das System ab (zu viele Aenderungen), versucht es die naechste. */
    fun publish(entries: List<QuickActions.Entry>) {
        if (!supported) return
        val specs = entries.mapIndexed { i, e -> spec(e, i) }
        if (specs == published) return
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        val done = runCatching {
            if (specs.isEmpty()) {
                manager.removeAllDynamicShortcuts()
                true
            } else manager.setDynamicShortcuts(specs.map(::info))
        }.getOrDefault(false)
        if (done) published = specs
    }

    private fun spec(e: QuickActions.Entry, rank: Int): Spec {
        val short = context.getString(when (e.action) {
            QuickActions.Action.RESUME -> R.string.shortcut_resume
            QuickActions.Action.SEARCH -> R.string.tab_search
            QuickActions.Action.REQUESTS -> R.string.tab_requests
        })
        return Spec(e.action.id, short, e.subtitle?.takeIf { it.isNotBlank() } ?: short, e.itemId, e.profileKey, rank)
    }

    private fun info(s: Spec): ShortcutInfo {
        val icon = when (s.id) {
            QuickActions.Action.RESUME.id -> R.drawable.ic_shortcut_resume
            QuickActions.Action.SEARCH.id -> R.drawable.ic_shortcut_search
            else -> R.drawable.ic_shortcut_requests
        }
        val intent = Intent(context, QuickActionActivity::class.java).setAction(s.id)
        s.item?.let { intent.putExtra(QuickActions.KEY_ITEM, it) }
        s.profile?.let { intent.putExtra(QuickActions.KEY_PROFILE, it) }
        return ShortcutInfo.Builder(context, s.id)
            .setShortLabel(s.short)
            .setLongLabel(s.long)
            .setIcon(Icon.createWithResource(context, icon))
            .setIntent(intent)
            .setRank(s.rank)
            .build()
    }

    companion object {
        /** Dynamische Kurzbefehle gibt es ab Android 7.1 (API 25). */
        val supported: Boolean get() = Build.VERSION.SDK_INT >= 25
    }
}
