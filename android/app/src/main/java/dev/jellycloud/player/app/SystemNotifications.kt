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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dev.jellycloud.player.MainActivity
import dev.jellycloud.player.R
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.core.SeerrClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Ist die App gerade zu sehen (irgendeine ihrer Activities gestartet, auch der Player)? Mitteilungen des Systems kommen dann ohne Ton (wer die App offen
 * hat, schaut vielleicht gerade einen Film), und nur solange gleicht die App von selbst ab (Entscheidung A13: kein Abgleich im Hintergrund).
 * `returns` zaehlt jede Rueckkehr in die App (nicht den ersten Start): ein Anlass, Seerr zu pruefen. Wird das Fenster nur neu gebaut (Drehen, Sprache,
 * Groesse), bleibt die App zu sehen: das ist keine Rueckkehr.
 */
object AppVisibility : Application.ActivityLifecycleCallbacks {
    private var started = 0
    private var everVisible = false
    private var rebuilding = false
    private var hiddenAt = 0L
    /** Wie lange die App vor der letzten Rueckkehr nicht zu sehen war. */
    var awayMs = 0L
        private set
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()
    private val _returns = MutableStateFlow(0)
    val returns: StateFlow<Int> = _returns.asStateFlow()

    fun install(app: Application) {
        app.unregisterActivityLifecycleCallbacks(this)
        app.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        if (started++ > 0) return
        val rebuilt = rebuilding
        rebuilding = false
        if (rebuilt) return
        awayMs = SystemClock.elapsedRealtime() - hiddenAt
        _visible.value = true
        if (everVisible) _returns.value++
        everVisible = true
    }

    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started > 0) return
        rebuilding = activity.isChangingConfigurations
        if (rebuilding) return
        hiddenAt = SystemClock.elapsedRealtime()
        _visible.value = false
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
 *
 * Plakat (Apple 117.7, Plan-Apple-B118 R7, Entscheidung E3): als grosses Symbol rechts in der Mitteilung, quadratisch aus der Mitte geschnitten wie das
 * Vorschaubild bei Apple. Es wird vorher geholt (`poster`); kommt es nicht in `posterWaitMs`, geht die Mitteilung ohne hinaus, sie haengt nie am Bild. Die
 * Plakate einer Lieferung laden zugleich, die Mitteilungen erscheinen in ihrer Reihenfolge; was waehrenddessen zurueckgenommen oder ersetzt wird, erscheint
 * nicht.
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

    /** Laedt das Plakat zur Adresse (TMDB) oder null; Tests geben einen Ersatz. Standard: der Bildlader der App (Speicher und Platte wie die Liste). */
    var poster: suspend (String) -> Bitmap? = { url -> loadPoster(url) }

    /** So lange wartet eine Mitteilung hoechstens auf ihr Plakat (Apple `posterWait`): eine Grenze fuer das Netz, keine Wartezeit der Oberflaeche. */
    var posterWaitMs: Long = POSTER_WAIT_MS

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** Kennung -> Marke der Lieferung, die noch auf ihr Plakat wartet (zurueckgenommen oder ersetzt: Marke weg bzw. eine andere) */
    private val waiting = HashMap<String, Any>()
    /** Letzte Lieferung: jede zeigt ihre Mitteilungen erst nach denen der vorigen */
    private var queue: Job? = null

    /**
     * Zeigt neue Eintraege als Mitteilungen, jede mit ihrem Plakat, sobald es da ist (hoechstens `posterWaitMs`). Ohne Erlaubnis nichts. `silent`: die App
     * ist offen (kein Ton). Der Rueckgabewert endet, wenn alle gezeigt (oder verworfen) sind.
     */
    fun deliver(items: List<Notifications.AppNotification>, profile: String, silent: Boolean): Job? {
        if (items.isEmpty() || !hasPostPermission() || !manager.areNotificationsEnabled()) return null
        ensureChannel()
        val jobs = items.map { n ->
            val m = Notifications.systemNotificationOf(n, profile)
            val mark = Any()
            synchronized(waiting) { waiting[m.id] = mark }
            Triple(m, mark, scope.async { posterFor(m.target.posterPath) })
        }
        synchronized(waiting) {
            val earlier = queue
            val next = scope.launch {
                earlier?.join()
                var allowed = true
                for ((m, mark, icon) in jobs) {
                    // Verweigert das System eine, bleiben auch die uebrigen ungezeigt (ihre Plakate werden nicht mehr gebraucht)
                    if (!allowed) icon.cancel()
                    val image = if (allowed) icon.await() else null
                    val current = synchronized(waiting) { (waiting[m.id] === mark).also { if (it) waiting.remove(m.id) } }
                    if (current && allowed) allowed = post(m, image, silent)
                }
            }
            queue = next
            return next
        }
    }

    /** Das Plakat als quadratisches Bild oder null: ohne Plakat sofort, sonst hoechstens `posterWaitMs`; ein Fehler beim Laden ergibt null. */
    private suspend fun posterFor(path: String?): Bitmap? {
        val url = SeerrClient.imageUrl("w185", path) ?: return null
        val loaded = withTimeoutOrNull(posterWaitMs) {
            try { poster(url) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        } ?: return null
        return withContext(Dispatchers.Default) { centerSquare(loaded, ICON_SIDE) }
    }

    /** Der Bildlader der App: in der Groesse der Liste unter Mitteilungen geholt (dort meist schon geladen), ohne Hardware-Bitmap (geht an das System). */
    private suspend fun loadPoster(url: String): Bitmap? {
        val request = ImageRequest.Builder(context).data(url).allowHardware(false).build()
        return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    /** Zeigt eine Mitteilung; false, wenn das System es verweigert (dann auch die uebrigen nicht). */
    private fun post(m: Notifications.SystemMessage, image: Bitmap?, silent: Boolean): Boolean {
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
            .setLargeIcon(image)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setSilent(silent)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .build()
        return try { manager.notify(m.id, 0, built); true } catch (_: SecurityException) { false }
    }

    /**
     * Nimmt Mitteilungen zurueck, deren Eintrag gelesen oder entfernt ist, auch solche, die noch auf ihr Plakat warten; `ids` null: alle des Profils
     * (entfernt, abgemeldet, Seerr getrennt).
     */
    fun withdraw(ids: List<String>?, profile: String) {
        if (ids != null) {
            ids.forEach { id ->
                val tag = Notifications.systemId(id, profile)
                synchronized(waiting) { waiting.remove(tag) }
                manager.cancel(tag, 0)
            }
            return
        }
        val key = Notifications.profileKey(profile) + "."
        synchronized(waiting) { waiting.keys.removeAll { it.startsWith(key) } }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.activeNotifications }.getOrNull()?.forEach { s -> s.tag?.takeIf { it.startsWith(key) }?.let { nm.cancel(it, s.id) } }
    }

    companion object {
        /** Wie Apple `posterWait`. */
        const val POSTER_WAIT_MS = 6_000L
        /** Kante des grossen Symbols in Pixeln: Android zeigt es mit 48 dp (bis Android 11: 64 dp) und verkleinert es selbst; das reicht bis xxxhdpi. */
        const val ICON_SIDE = 256

        /**
         * Lage des quadratischen Ausschnitts aus der Mitte eines Bilds (wie das Vorschaubild bei Apple): die kuerzere Seite ganz, die laengere mittig
         * beschnitten; [x, y, Kante] oder null ohne Groesse.
         */
        fun squareCut(width: Int, height: Int): IntArray? {
            if (width <= 0 || height <= 0) return null
            val side = minOf(width, height)
            return intArrayOf((width - side) / 2, (height - side) / 2, side)
        }

        /** Das Bild als Quadrat aus der Mitte mit `side` Pixeln Kante (kleinere bleiben so gross, wie sie sind); null ohne Groesse. */
        fun centerSquare(image: Bitmap, side: Int): Bitmap? {
            val (x, y, cut) = squareCut(image.width, image.height) ?: return null
            val edge = minOf(side, cut)
            val out = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(image, Rect(x, y, x + cut, y + cut), Rect(0, 0, edge, edge), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            return out
        }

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
