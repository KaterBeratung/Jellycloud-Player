package dev.jellycloud.player.app

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.jellycloud.player.MainActivity
import dev.jellycloud.player.R
import dev.jellycloud.player.core.Notifications
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Ist die App gerade zu sehen (irgendeine ihrer Activities gestartet, auch der Player)? Mitteilungen des Systems kommen dann ohne Ton (wer die App offen
 * hat, schaut vielleicht gerade einen Film), und nur solange gleicht die App von selbst ab (Entscheidung A13: kein Abgleich im Hintergrund).
 * `returns` zaehlt jede Rueckkehr in die App (nicht den ersten Start): ein Anlass, Seerr zu pruefen.
 */
object AppVisibility : Application.ActivityLifecycleCallbacks {
    private var started = 0
    private var everVisible = false
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()
    private val _returns = MutableStateFlow(0)
    val returns: StateFlow<Int> = _returns.asStateFlow()

    fun install(app: Application) {
        app.unregisterActivityLifecycleCallbacks(this)
        app.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0) {
            _visible.value = true
            if (everVisible) _returns.value++
            everVisible = true
        }
    }

    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) _visible.value = false
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}

/**
 * Mitteilungen des Systems fuer Mitteilungen der App (Vorlage: Platform/iOS/SystemNotifications.swift der Apple-App, NotificationPlugin.java der
 * Capacitor-App). Lokal erzeugt, wenn ein Abgleich Neues findet; kein Dienst im Netz, kein Abgleich im Hintergrund (A13). Text und Ziel kommen fertig
 * aus `Notifications.systemNotificationOf`; hier nur Zeigen, Zuruecknehmen, Erlaubnis und Antippen. Die Kennung einer Mitteilung ist ihr Tag (dieselbe
 * ersetzt die alte); auf dem Sperrbildschirm mit verborgenen Inhalten steht nur der neutrale Satz. Inhalte erscheinen nie im Protokoll.
 */
class SystemNotifications(private val context: Context) {
    /** GRANTED: die App darf Mitteilungen zeigen; PROMPT: Android fragt beim Einschalten; DENIED: nur in den Einstellungen des Systems zu aendern. */
    enum class Permission { GRANTED, PROMPT, DENIED }

    private val prefs = context.getSharedPreferences("jellycloud.notify", Context.MODE_PRIVATE)
    private val manager = NotificationManagerCompat.from(context)

    private fun hasPostPermission() =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Stand der Erlaubnis. Nach einer ersten Ablehnung darf Android noch einmal fragen (PROMPT); danach gilt DENIED mit dem Weg in die Einstellungen. */
    fun permission(activity: Activity?): Permission {
        val enabled = manager.areNotificationsEnabled()
        if (Build.VERSION.SDK_INT < 33 || hasPostPermission()) return if (enabled) Permission.GRANTED else Permission.DENIED
        val asked = prefs.getBoolean("asked", false)
        val rationale = activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
        return if (!asked || rationale) Permission.PROMPT else Permission.DENIED
    }

    /** Vor der Frage des Systems: gemerkt, damit eine spaetere Ablehnung als endgueltig erkannt wird. */
    fun markAsked() { prefs.edit().putBoolean("asked", true).apply() }

    /** Einstellungen der Mitteilungen dieser App im System. */
    fun settingsIntent(): Intent =
        if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        // Name und Beschreibung folgen der Sprache: erneutes Anlegen aendert sie beim System
        nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.notify_channel_name), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = context.getString(R.string.notify_channel_description)
        })
    }

    /** Zeigt neue Eintraege als Mitteilungen. Ohne Erlaubnis nichts. `silent`: die App ist offen (kein Ton). */
    fun deliver(items: List<Notifications.AppNotification>, profile: String, silent: Boolean) {
        if (items.isEmpty() || !hasPostPermission() || !manager.areNotificationsEnabled()) return
        ensureChannel()
        for (n in items) {
            val m = Notifications.systemNotificationOf(n, profile)
            // Eigene Aktion je Mitteilung: so bleiben die PendingIntents verschieden (Extras zaehlen dafuer nicht). Die laufende Hauptansicht bekommt das
            // Ziel (keine zweite); ein offener Player schliesst dabei und meldet seinen Stand wie beim Zurueck
            val open = Intent(context, MainActivity::class.java).setAction("$ACTION/${m.id}").putExtra(EXTRA_TARGET, m.target.toJson())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pi = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val public = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_notify).setContentTitle(m.preview).build()
            val built = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_notify)
                .setContentTitle(m.title.take(200))
                .setContentText(m.body.take(500))
                .setStyle(NotificationCompat.BigTextStyle().bigText(m.body.take(500)))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setSilent(silent)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .build()
            try { manager.notify(m.id, 0, built) } catch (_: SecurityException) { return }
        }
    }

    /** Nimmt Mitteilungen zurueck, deren Eintrag gelesen oder entfernt ist; `ids` null: alle des Profils (entfernt, abgemeldet, Seerr getrennt). */
    fun withdraw(ids: List<String>?, profile: String) {
        if (ids != null) { ids.forEach { manager.cancel(Notifications.systemId(it, profile), 0) }; return }
        val key = Notifications.profileKey(profile) + "."
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.activeNotifications }.getOrNull()?.forEach { s -> s.tag?.takeIf { it.startsWith(key) }?.let { nm.cancel(it, s.id) } }
    }

    companion object {
        private const val CHANNEL = "requests"
        private const val ACTION = "dev.jellycloud.player.OPEN_NOTIFICATION"
        const val EXTRA_TARGET = "dev.jellycloud.player.notify.target"

        /** Das Ziel einer angetippten Mitteilung aus dem Intent, einmal (ein neu erzeugtes Fenster oeffnet es nicht noch einmal). */
        fun takeTarget(intent: Intent?): Notifications.Target? {
            val text = intent?.getStringExtra(EXTRA_TARGET) ?: return null
            intent.removeExtra(EXTRA_TARGET)
            return Notifications.targetOf(text)
        }
    }
}
