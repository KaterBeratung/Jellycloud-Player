package dev.jellycloud.player

import org.junit.Assert.*
import org.junit.Test

class PlaybackTransportTest {
    private val transport = PlaybackTransport("https://demo.invalid/jellyfin", "Demo")

    @Test fun reverseProxyUrlsKeepTheirPrefixOnce() {
        val expected = "https://demo.invalid/jellyfin/Videos/1/index.m3u8?track=2"
        for (path in listOf("Videos/1", "/Videos/1", "/jellyfin/Videos/1", "https://demo.invalid/jellyfin/Videos/1")) {
            assertEquals(expected, transport.stream("$path/index.m3u8?api_key=example&track=2").toString())
        }
    }

    @Test fun refusesDifferentOriginBeforeCredentialsAreAdded() {
        for (url in listOf("//other.invalid/a", "http://demo.invalid/a", "https://demo.invalid:444/a", "https://x@demo.invalid/a")) {
            assertThrows(PlaybackProblem::class.java) { transport.stream(url) }
        }
    }
}
