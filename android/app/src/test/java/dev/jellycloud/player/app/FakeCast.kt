package dev.jellycloud.player.app

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject

/**
 * Ein nachgebautes Google Cast (`AppModel.castDevices`) fuer die Oberflaeche: Tests setzen seinen Stand und lesen an `calls` ab, welche Befehle ankamen.
 * Nichts geht ins Netz. Einen Fernseher, der wirklich antwortet, hat der Ablauf (`FakeTv.kt`).
 */
class FakeCast : CastDevices {
    override val devices = MutableStateFlow(emptyList<CastDevice>())
    override val link = MutableStateFlow<CastLink>(CastLink.Off())
    override val media = MutableStateFlow<JsonObject?>(null)
    override val volume = MutableStateFlow<CastVolume?>(null)
    override val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val calls = mutableListOf<String>()

    override fun useReceiver(appId: String) { calls += "receiver $appId" }
    override fun search(active: Boolean) { calls += "search $active" }
    override fun report() = "nachgebaut"
    override fun connect(device: CastDevice) {
        calls += "connect ${device.id}"
        link.value = CastLink.Connecting(device)
    }
    override fun disconnect(stop: Boolean) {
        calls += "disconnect $stop"
        end(CastEnd.USER)
    }
    override suspend fun send(message: String): Boolean { calls += "send"; return true }
    override suspend fun refresh() {}
    override fun play() { calls += "play" }
    override fun pause() { calls += "pause" }
    override fun seek(ms: Long) { calls += "seek $ms" }
    override fun setTracks(ids: List<Int>) { calls += "tracks $ids" }
    override fun setVolume(level: Double) { calls += "volume ${Math.round(level * 100)}" }
    override fun setMuted(muted: Boolean) { calls += "mute $muted" }

    /** Wie `GoogleCast`: erst der Grund, dann ist auch der Stand fort. */
    fun end(why: CastEnd) {
        link.value = CastLink.Off(why)
        media.value = null
        volume.value = null
    }

    companion object {
        val LIVING = CastDevice("living", "Wohnzimmer", "Chromecast")
        val BEDROOM = CastDevice("bedroom", "Schlafzimmer", "Chromecast with Google TV")
    }
}
