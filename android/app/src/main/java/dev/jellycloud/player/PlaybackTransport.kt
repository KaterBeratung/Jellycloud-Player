package dev.jellycloud.player

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class PlaybackProblem(message: String) : IOException(message)

internal class PlaybackTransport(base: String, private val authorization: String) {
    private val root = base.trimEnd('/').toHttpUrl()
    private val http = shared.newBuilder().addInterceptor { chain ->
        val request = chain.request()
        requireOrigin(request.url)
        chain.proceed(request.newBuilder().url(clean(request.url))
            .header("Authorization", authorization).build())
    }.build()

    fun path(vararg parts: String): HttpUrl = root.newBuilder().apply {
        for (part in parts) addPathSegment(part)
    }.build()

    fun stream(raw: String): HttpUrl {
        val directory = root.toString().trimEnd('/') + "/"
        val prefix = root.encodedPath.trimEnd('/')
        val relative = if (prefix.isNotEmpty() && raw.startsWith("$prefix/")) raw else
            if (raw.startsWith("/") && !raw.startsWith("//")) raw.drop(1) else raw
        val resolved = directory.toHttpUrl().resolve(relative)
            ?: throw PlaybackProblem("Die Stream-Adresse ist ungültig.")
        requireOrigin(resolved)
        return clean(resolved)
    }

    private fun requireOrigin(url: HttpUrl) {
        if (url.scheme != root.scheme || url.host != root.host || url.port != root.port ||
            url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw PlaybackProblem("Der Stream liegt außerhalb des angemeldeten Servers.")
        }
    }

    private fun clean(url: HttpUrl): HttpUrl = url.newBuilder().apply {
        for (key in url.queryParameterNames) {
            if (key.equals("api_key", true) || key.equals("apikey", true) || key.equals("access_token", true)) {
                removeAllQueryParameters(key)
            }
        }
    }.build()

    fun json(url: HttpUrl, payload: JSONObject? = null): JSONObject {
        val request = Request.Builder().url(url)
        if (payload != null) request.post(payload.toString().toRequestBody(jsonType))
        http.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw PlaybackProblem(when (response.code) {
                401, 403 -> "Der Server hat die Wiedergabe für diese Anmeldung abgelehnt."
                404 -> "Der Server konnte den angeforderten Eintrag nicht finden."
                else -> "Der Server meldet HTTP ${response.code}."
            })
            return JSONObject(response.body?.string() ?: throw PlaybackProblem("Der Server hat keine Antwort geliefert."))
        }
    }

    companion object {
        private val jsonType = "application/json; charset=utf-8".toMediaType()
        private val shared = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    }
}

