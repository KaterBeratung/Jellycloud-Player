package dev.jellycloud.player

import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.AccountStore
import dev.jellycloud.player.core.Sealer
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Ersatz fuer den Android Keystore (in Robolectric nicht vorhanden): AES-GCM mit festem Schluessel. */
class TestSealer : Sealer {
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    override fun seal(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        return c.iv + c.doFinal(plain)
    }
    override fun open(data: ByteArray): ByteArray? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        c.doFinal(data, 12, data.size - 12)
    }.getOrNull()
}

/** Das App-Modell der Tests: Profile in einer eigenen Datei mit `TestSealer`, kurze Abfragen bei Quick Connect. */
fun useTestAccounts(dir: File) {
    AppModel.POLL_MS = 200
    AppModel.storeFactory = { AccountStore(File(dir, "accounts.bin"), TestSealer()) }
    AppModel.notificationDir = { File(dir, "notifications") }
    AppModel.logDir = { File(dir, "logs") }
    AppModel.showStartAnimation = false
    // Keine Konfiguration einer alten App (Robolectric hat keinen Keystore; LegacyImportTest gibt eigene)
    AppModel.legacySource = { null }
    // Keine Suche nach Updates im Netz (UpdateTest gibt einen eigenen Server)
    AppModel.updateApi = null
}
