package dev.jellycloud.player.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Gemerkte Profile (Vorlage: StoredAccount und KeychainStore der Apple-App, servers in config-core.js der Windows-App): hoechstens vier, je Server und
// Benutzer eines. Die Liste samt Token liegt verschluesselt (AES-GCM, Schluessel im Android Keystore, nie ausserhalb des Geraets) in einer Datei im
// privaten Bereich der App, die nicht gesichert wird.

@Serializable
data class StoredAccount(
    val url: String,
    val serverName: String,
    val userId: String,
    val userName: String,
    val token: String,
    /** Eigener Name fuer das Profil; leer = der Benutzername des Servers. */
    val alias: String? = null,
    /** Die Geraetekennung, mit der dieses Profil angemeldet wurde: je Profil eine eigene, sonst nimmt Jellyfin dem anderen Profil sein Token. */
    val deviceId: String,
    val serverId: String? = null,
    /** Die Seerr-Sitzung dieses Profils (nie das Passwort); gehoert zum Profil und geht mit ihm. */
    val seerr: SeerrAccount? = null,
    /**
     * Zweite (externe) Adresse desselben Servers, etwa unterwegs (Tailscale, VPN; `ServerAddresses`). Gesetzt nur, wenn dort derselbe Server
     * (`serverId`) antwortet und das Profil angemeldet ist. Die Kennung des Profils bleibt an `url`.
     */
    val alternateUrl: String? = null,
) {
    /** Server und Benutzer bestimmen ein Profil. */
    val id: String get() = "$url|$userId"
    val displayName: String get() = alias?.trim()?.takeIf { it.isNotEmpty() } ?: userName
    /** Adresse ohne Schema, unterscheidet gleichnamige Server. */
    val address: String get() = ServerAddress.display(url)
    /** "Server · Adresse"; `connected`: worueber die App gerade verbunden ist (Apple 115.9), null fuer ein Profil, das nicht aktiv ist. */
    fun place(connected: String?): String = "$serverName · ${ServerAddresses.shown(connected, url, alternateUrl)}"

    override fun toString() = "StoredAccount(id=$id)"
}

@Serializable
data class AccountsFile(val accounts: List<StoredAccount> = emptyList(), val activeId: String? = null)

/** Verschluesselt die Datei der Profile. */
interface Sealer {
    fun seal(plain: ByteArray): ByteArray
    fun open(data: ByteArray): ByteArray?
}

/** AES-GCM mit einem Schluessel im Android Keystore (verlaesst das Geraet nie). */
class KeystoreSealer(private val alias: String = "jellycloud.accounts.aes.v1") : Sealer {
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        (keyStore().getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run { init(spec); generateKey() }
    }

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun open(data: ByteArray): ByteArray? = runCatching {
        if (data.size < 12 + 16) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false) ?: return null, GCMParameterSpec(128, data, 0, 12))
        cipher.doFinal(data, 12, data.size - 12)
    }.getOrNull()
}

class AccountStore(private val file: File, private val sealer: Sealer) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "accounts.bin"), KeystoreSealer())

    private val lock = Mutex()
    private val state = MutableStateFlow(AccountsFile())
    val accounts: StateFlow<AccountsFile> = state.asStateFlow()
    @Volatile private var loaded = false

    suspend fun load(): AccountsFile = lock.withLock {
        if (!loaded) {
            state.value = withContext(Dispatchers.IO) { read() }
            loaded = true
        }
        state.value
    }

    private fun read(): AccountsFile {
        if (!file.exists()) return AccountsFile()
        val plain = sealer.open(file.readBytes()) ?: return AccountsFile()
        return try { lenientDecode(AccountsFile.serializer(), plain.toString(Charsets.UTF_8)) ?: AccountsFile() } finally { plain.fill(0) }
    }

    /**
     * Datei und Stand gehoeren zusammen: geht der Aufrufer waehrend des Schreibens, gilt trotzdem beides. Bis 1.2.127 stand das Neue dann nur in der Datei,
     * und das naechste Schreiben ueberschrieb es mit dem alten Stand.
     */
    private suspend fun write(next: AccountsFile) = withContext(NonCancellable) {
        withContext(Dispatchers.IO) {
            val plain = JellyJson.encodeToString(AccountsFile.serializer(), next).toByteArray(Charsets.UTF_8)
            try {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeBytes(sealer.seal(plain))
                if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw IOException(UiLanguage.text("Die Profile konnten nicht gespeichert werden.", "The profiles couldn’t be saved.")) }
            } finally {
                plain.fill(0)
            }
        }
        state.value = next
    }

    val active: StoredAccount? get() = state.value.let { f -> f.accounts.firstOrNull { it.id == f.activeId } }

    /** Profile, die in diesem Lauf umgezogen sind: ihre fruehere Kennung und die jetzige (`move`). */
    private val moved = HashMap<String, String>()

    /** Die jetzige Kennung eines Profils: wer noch die von vor einem Umzug haelt (offene Seiten, laufende Arbeit), meint dasselbe. */
    fun currentId(id: String): String = if (state.value.accounts.any { it.id == id }) id else moved[id] ?: id

    fun find(id: String): StoredAccount? = currentId(id).let { now -> state.value.accounts.firstOrNull { it.id == now } }

    /**
     * Merkt ein angemeldetes Profil und macht es aktiv. Dasselbe Profil (Server und Benutzer) wird ersetzt; ein fuenftes neues ist nicht erlaubt
     * (`TooManyProfiles`), das entscheidet die Oberflaeche vorher.
     */
    suspend fun add(account: StoredAccount) = lock.withLock {
        val cur = state.value
        val rest = cur.accounts.filter { it.id != account.id }
        if (rest.size >= MAX_PROFILES) throw TooManyProfiles()
        val before = cur.accounts.firstOrNull { it.id == account.id }
        // Neu angemeldet: eigener Name, Seerr-Sitzung und zweite Adresse des Profils bleiben (wie die Apple-App)
        write(AccountsFile(rest + account.copy(alias = before?.alias ?: account.alias, seerr = account.seerr ?: before?.seerr,
            alternateUrl = account.alternateUrl ?: before?.alternateUrl, serverId = account.serverId ?: before?.serverId), account.id))
    }

    /** Setzt (oder entfernt, null) die zweite Adresse eines Profils samt der Kennung des Servers, unter der sie geprueft wurde. */
    suspend fun setAlternate(id: String, alternateUrl: String?, serverId: String?) =
        change(id) { it.copy(alternateUrl = alternateUrl, serverId = serverId ?: it.serverId) }

    /** Traegt die Kennung des Servers bei einem Profil nach, dem sie fehlt (aus der Capacitor-App uebernommen, `LegacyImport`). */
    suspend fun setServerId(id: String, serverId: String) = change(id) { it.copy(serverId = it.serverId ?: serverId) }

    /** Setzt (oder entfernt, null) die Seerr-Sitzung eines Profils. */
    suspend fun setSeerr(id: String, seerr: SeerrAccount?) = change(id) { it.copy(seerr = seerr) }

    suspend fun rename(id: String, alias: String) =
        change(id) { it.copy(alias = alias.replace(Regex("[\\u0000-\\u001f]"), "").trim().take(40).ifEmpty { null }) }

    /**
     * Dasselbe Profil unter anderen Adressen (samt Name und Kennung des Servers dort). Mit einer neuen ersten Adresse bekommt es eine neue Kennung; mit der
     * alten findet man es weiter (`currentId`).
     */
    suspend fun move(id: String, to: StoredAccount) =
        change(id) { it.copy(url = to.url, alternateUrl = to.alternateUrl, serverName = to.serverName, serverId = to.serverId) }

    /** Aendert ein Profil, wenn es (noch) gemerkt ist und sich etwas aendert; war es aktiv, bleibt es das. */
    private suspend fun change(id: String, work: (StoredAccount) -> StoredAccount) = lock.withLock {
        val before = find(id) ?: return@withLock
        val after = work(before)
        if (after == before) return@withLock
        if (after.id != before.id) {
            // Vor dem Schreiben: wer den neuen Stand gemeldet bekommt, fragt schon danach
            moved.entries.forEach { if (it.value == before.id) it.setValue(after.id) }
            moved[before.id] = after.id
        }
        swap(before.id, after)
    }

    suspend fun activate(id: String) = lock.withLock {
        val now = find(id)?.id ?: return@withLock
        if (state.value.activeId != now) write(state.value.copy(activeId = now))
    }

    /** Entfernt ein Profil; war es aktiv, ist danach keines aktiv (die Oberflaeche zeigt die Auswahl). */
    suspend fun remove(id: String) = lock.withLock {
        val cur = state.value
        val now = currentId(id)
        write(AccountsFile(cur.accounts.filter { it.id != now }, cur.activeId.takeIf { it != now }))
    }

    /** Ersetzt ein Profil durch ein anderes; war es aktiv, ist es jetzt dieses. */
    suspend fun replace(oldId: String, updated: StoredAccount) = lock.withLock { swap(oldId, updated) }

    private suspend fun swap(oldId: String, updated: StoredAccount) {
        val cur = state.value
        val list = cur.accounts.map { if (it.id == oldId) updated else it }.distinctBy { it.id }
        write(AccountsFile(list, if (cur.activeId == oldId) updated.id else cur.activeId))
    }

    class TooManyProfiles : IllegalStateException(UiLanguage.text("Höchstens $MAX_PROFILES Profile", "Up to $MAX_PROFILES profiles"))

    companion object {
        const val MAX_PROFILES = 4
        fun newDeviceId(): String = UUID.randomUUID().toString().replace("-", "")
    }
}
