package dev.jellycloud.player

import android.app.Application
import android.content.res.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dev.jellycloud.player.app.AppVisibility
import dev.jellycloud.player.core.UiLanguage
import okio.Path.Companion.toOkioPath
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Die App: richtet den Bildlader ein (Zwischenspeicher im Speicher und auf der Platte, eigenes OkHttp) und merkt, ob sie zu sehen ist. */
class JellycloudApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        UiLanguage.code = getString(R.string.app_language)
        AppVisibility.install(this)
    }

    /** Sprache gewechselt (Geraet oder App in den Einstellungen des Systems): der Kern spricht ab jetzt die neue. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        UiLanguage.code = getString(R.string.app_language)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images").toOkioPath()).maxSizeBytes(256L * 1024 * 1024).build() }
            .crossfade(true)
            .build()
    }
}
