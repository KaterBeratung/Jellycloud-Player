package dev.jellycloud.player.playback;

import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.ResolvingDataSource;

import java.util.Collections;
import java.util.Map;

import okhttp3.HttpUrl;

/**
 * Die Anmeldung geht nur an den eigenen Server: gleiches Schema, gleicher Rechner, gleicher Port. Feste Kopfzeilen schickt Media3 dagegen an jede Adresse,
 * auch an die Stuecke, die eine Liste bei einem anderen Rechner nennt, und an ihre relativen, wenn die Liste selbst dorthin umgeleitet wurde.
 */
public final class OwnServer {
    private OwnServer() {}

    public static boolean same(HttpUrl a, HttpUrl b) {
        return a.scheme().equals(b.scheme()) && a.host().equals(b.host()) && a.port() == b.port();
    }

    /** Die Quelle http, die sich nur am Server unter base anmeldet; alles andere ruft sie ohne Anmeldung ab. */
    @OptIn(markerClass = UnstableApi.class)
    static DataSource.Factory signedIn(DataSource.Factory http, String base, String auth) {
        HttpUrl home = HttpUrl.parse(base);
        if (home == null || auth.isEmpty()) return http;
        Map<String, String> headers = Collections.singletonMap("Authorization", auth);
        return new ResolvingDataSource.Factory(http, spec -> {
            HttpUrl to = HttpUrl.parse(spec.uri.toString());
            return to != null && same(home, to) ? spec.withAdditionalHeaders(headers) : spec;
        });
    }
}
