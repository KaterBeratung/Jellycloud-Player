package dev.jellycloud.player.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import dev.jellycloud.player.core.AppUpdate
import dev.jellycloud.player.core.UiLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private fun t(de: String, en: String) = UiLanguage.text(de, en)

/**
 * Updates in der App (A12, K19): sucht die neueste Android-Fassung unter den Releases (`AppUpdate`), laedt die APK in den Zwischenspeicher, prueft
 * Groesse und SHA-512 gegen das Manifest und uebergibt sie dem Installer des Systems (PackageInstaller; das System fragt den Nutzer). Nichts geschieht
 * ohne den Tipp des Nutzers ausser der Suche. Keine Daten des Nutzers gehen hinaus (die Anfrage nennt nur einen allgemeinen Namen der App).
 */
class AppUpdater(
    private val context: Context,
    private val currentVersion: String,
    private val api: String = AppUpdate.API,
    /** Welche Adressen geladen werden duerfen (Tests: der Testserver). */
    private val trusted: (String) -> Boolean = AppUpdate::trusted,
    private val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build(),
) {
    sealed interface State {
        /** Das Update, um das es geht; waehrend einer Suche und nach einer ohne Antwort das zuletzt gefundene. */
        val release: AppUpdate.Release? get() = null

        data object Idle : State
        data class Checking(override val release: AppUpdate.Release? = null) : State
        data object UpToDate : State
        data class Available(override val release: AppUpdate.Release) : State
        data class Downloading(override val release: AppUpdate.Release, val share: Float) : State
        /** Geladen und geprueft; der Installer des Systems ist dran (oder wartet auf die Erlaubnis, Apps zu installieren). */
        data class Installing(override val release: AppUpdate.Release) : State
        data class Failed(val message: String, override val release: AppUpdate.Release? = null) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private fun get(url: String): okhttp3.Response {
        val req = Request.Builder().url(url)
            .header("Accept", if (url == api) "application/vnd.github+json" else "application/octet-stream")
            .header("User-Agent", "Jellycloud-Android").build()
        return http.newCall(req).execute()
    }

    /** Sucht eine neuere Fassung. Ohne Netz: Fehler mit Hinweis, sonst Stand. */
    suspend fun check(): State {
        val before = _state.value
        if (before is State.Checking || before is State.Downloading || before is State.Installing) return before
        _state.value = State.Checking(before.release)
        val next = try {
            val body = withContext(Dispatchers.IO) { get(api).use { r -> if (r.isSuccessful) r.body?.string() else null } }
            val release = body?.let { AppUpdate.latest(it, trusted) }
            when {
                body == null -> State.Failed(t("Die Liste der Versionen ist gerade nicht abrufbar.", "The list of versions can’t be loaded right now."), before.release)
                release != null && AppUpdate.newer(release.version, currentVersion) -> State.Available(release)
                else -> State.UpToDate
            }
        } catch (e: CancellationException) {
            _state.value = before
            throw e
        } catch (_: Exception) {
            State.Failed(t("Keine Verbindung zu GitHub.", "Can’t connect to GitHub."), before.release)
        }
        _state.value = next
        return next
    }

    /** Laedt und prueft die APK; danach uebernimmt der Installer des Systems. Gibt die gepruefte Datei zurueck (oder null bei einem Fehler). */
    suspend fun download(release: AppUpdate.Release): File? {
        _state.value = State.Downloading(release, 0f)
        return try {
            withContext(Dispatchers.IO) {
                val manifest = get(release.manifestUrl).use { r -> r.body?.string()?.takeIf { r.isSuccessful } }?.let { AppUpdate.manifest(it, release) }
                    ?: throw IllegalStateException(t("Die Beschreibung der Version passt nicht.", "The version description doesn’t match."))
                val dir = File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
                val file = File(dir, manifest.file.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                val digest = MessageDigest.getInstance("SHA-512")
                var read = 0L
                get(release.apkUrl).use { r ->
                    if (!r.isSuccessful) throw IllegalStateException(t("Die Datei ist nicht abrufbar.", "The file can’t be downloaded."))
                    val input = r.body?.byteStream() ?: throw IllegalStateException(t("Leere Antwort.", "Empty response."))
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            read += n
                            if (read > manifest.size) throw IllegalStateException(t("Die Datei ist größer als angegeben.", "The file is larger than stated."))
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            _state.value = State.Downloading(release, read.toFloat() / manifest.size)
                        }
                    }
                }
                val hex = digest.digest().joinToString("") { "%02x".format(it) }
                if (!AppUpdate.verifies(manifest, read, hex)) { file.delete(); throw IllegalStateException(t("Die Datei ist beschädigt (Prüfsumme passt nicht).", "The file is damaged (checksum doesn’t match).")) }
                file
            }
        } catch (e: CancellationException) {
            _state.value = State.Available(release)
            throw e
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: t("Laden fehlgeschlagen.", "Download failed."), release)
            null
        }
    }

    /**
     * Uebergibt die gepruefte APK dem Installer des Systems; es fragt den Nutzer und ersetzt die App. Darf die App noch keine Apps installieren
     * (Android 8+: "Unbekannte Apps installieren"), fuehrt die Rueckfrage des Systems selbst zu dieser Einstellung.
     */
    suspend fun install(release: AppUpdate.Release, file: File) {
        _state.value = State.Installing(release)
        try {
            withContext(Dispatchers.IO) {
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName) }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("jellycloud.apk", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pending = PendingIntent.getBroadcast(context, id, Intent(context, UpdateResultReceiver::class.java), flags)
                    session.commit(pending.intentSender)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = State.Failed(t("Der Installer ließ sich nicht starten.", "Couldn’t start the installer."), release)
        }
    }

    /** Die Rueckfrage des Systems zur Installation, solange sie offen ist. */
    private var confirm: Intent? = null

    /** Zeigt die offene Rueckfrage (noch einmal): im Hintergrund laesst Android sie nicht erscheinen, dann kommt sie bei der Rueckkehr in die App. */
    fun showConfirm() {
        if (AppVisibility.visible.value) confirm?.let { runCatching { context.startActivity(it) } }
    }

    /** Ergebnis des Installers (aus `UpdateResultReceiver`): Rueckfrage zeigen oder Fehler melden. */
    internal fun onResult(status: Int, message: String?, confirm: Intent? = null) {
        val current = _state.value
        val release = (current as? State.Installing)?.release
        this.confirm = confirm
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> showConfirm()
            PackageInstaller.STATUS_SUCCESS -> _state.value = State.Idle
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = release?.let { State.Available(it) } ?: State.Idle
            else -> _state.value = State.Failed(message?.takeIf { it.isNotBlank() }?.let { t("Installation fehlgeschlagen: $it", "Installation failed: $it") }
                ?: t("Installation fehlgeschlagen.", "Installation failed."), release)
        }
    }

    companion object {
        /** Der laufende Updater (der Empfaenger des Installers meldet ihm das Ergebnis). */
        @Volatile internal var current: AppUpdater? = null
    }
}

/** Nimmt das Ergebnis des Installers an; verlangt das System eine Bestaetigung, zeigt es sie hier. */
class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val confirm = if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) null else {
            @Suppress("DEPRECATION")
            (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT))
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        AppUpdater.current?.onResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), confirm)
    }
}
