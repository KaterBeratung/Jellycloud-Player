package androidx.media3.exoplayer.source;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSourceUtil;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.LoadingInfo;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleExtractor;
import androidx.media3.extractor.text.SubtitleParser;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Untertitel als eigene Dateien neben dem Film, bei Direct Play wie bei HLS. Gelesen wird eine Datei erst, wenn sie gewaehlt ist, und was mit ihr geschieht,
 * merkt der Film nicht. Bei Media3 (DefaultMediaSourceFactory) stimmt das nicht: solange eine Datei aussteht, bekommt der Film kein weiteres Stueck, denn
 * geladen wird immer nur, wer am weitesten hinten liegt (CompositeSequenceableLoader), und er endet nicht; kommt sie erst beim zweiten Versuch, springt er
 * auf 0:00, denn die Quelle einer Datei ohne bekannte Laenge faengt fuer jeden neuen Versuch vorn an (ProgressiveMediaPeriod). Darum fragt hier die Leitung
 * selbst noch einmal (Line), und der Film laedt fuer sich (Loaders). Dateien erst nach der Wahl zu laden erlaubt Media3 nur in seinem eigenen Paket, darum
 * liegt die Klasse hier.
 */
public final class SubtitleFiles {
    /** Pausen nach einem Aussetzer (ms), die letzte gilt weiter, solange die Datei gewaehlt ist und der Film laeuft. */
    private static final long[] PAUSES_MS = { 3_000L, 10_000L, 30_000L, 60_000L };

    private final DataSource.Factory http;
    /** Dateien des jetzigen Eintrags (Kennung der Spur), die der Server endgueltig nicht liefert. */
    private Set<String> failed = Collections.emptySet();
    /** Am Ende abgewaehlt (releaseEnd). */
    private boolean dropped;

    public SubtitleFiles(DataSource.Factory http) {
        this.http = http;
    }

    /** Der Film mit diesen Dateien als Spuren; ein neuer Eintrag beginnt. */
    public MediaSource with(MediaSource film, List<MediaItem.SubtitleConfiguration> files) {
        Set<String> gone = ConcurrentHashMap.newKeySet();
        failed = gone;
        dropped = false;
        if (files.isEmpty()) return film;
        List<MediaSource> all = new ArrayList<>();
        all.add(film);
        for (MediaItem.SubtitleConfiguration file : files) all.add(source(file, gone));
        return new MergingMediaSource(false, false, new Loaders(), all.toArray(new MediaSource[0]));
    }

    /** Liefert der Server die Datei dieser Spur nicht? Media3 laesst sie gewaehlt und fragt nicht mehr. */
    public boolean failed(String id) {
        return id != null && failed.contains(id);
    }

    /**
     * Media3 beendet den Film erst, wenn auch die gewaehlte Datei da ist: steht er am Ende und laedt nur noch sie, wird sie abgewaehlt (sonst kaeme die naechste
     * Folge nie), nach einem Sprung zurueck wieder gewaehlt. Regelmaessig aufrufen.
     */
    public void releaseEnd(Player player) {
        long duration = player.getDuration();
        boolean end = duration != C.TIME_UNSET && player.getCurrentPosition() >= duration;
        boolean off = player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
        if (dropped ? end : !end || off || !player.isLoading()) return;
        dropped = end;
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, end).build());
    }

    private MediaSource source(MediaItem.SubtitleConfiguration file, Set<String> gone) {
        SubtitleParser.Factory parsers = new DefaultSubtitleParserFactory();
        Format format = new Format.Builder().setSampleMimeType(file.mimeType).setLanguage(file.language).setSelectionFlags(file.selectionFlags)
            .setRoleFlags(file.roleFlags).setLabel(file.label).setId(file.id).build();
        Format cues = format.buildUpon().setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES).setCodecs(file.mimeType)
            .setCueReplacementBehavior(parsers.getCueReplacementBehavior(format)).build();
        String id = String.valueOf(file.id);
        return new ProgressiveMediaSource.Factory(() -> new Line(http.createDataSource(), () -> gone.remove(id)),
            () -> new Extractor[] { new SubtitleExtractor(parsers.create(format), null) })
            .enableLazyLoadingWithSingleTrack(SubtitleExtractor.TRACK_ID, cues)
            .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy() {
                /** Noch einmal gefragt hat schon die Leitung: was hier ankommt, bleibt so. */
                @Override
                public long getRetryDelayMsFor(@NonNull LoadErrorInfo e) {
                    gone.add(id);
                    return C.TIME_UNSET;
                }
            })
            .createMediaSource(MediaItem.fromUri(file.uri));
    }

    /**
     * Holt die Datei ganz und wartet einen Aussetzer selbst ab: fuer den Player laedt sie nur laenger. Er bricht das Warten ab, sobald sie abgewaehlt ist oder
     * die Wiedergabe endet (Unterbrechung des Fadens).
     */
    private static final class Line implements DataSource {
        private final DataSource line;
        private final Runnable begins;
        private DataSource whole;

        Line(DataSource line, Runnable begins) {
            this.line = line;
            this.begins = begins;
        }

        @Override
        public long open(@NonNull DataSpec spec) throws IOException {
            begins.run();
            for (int tries = 0; ; tries++) {
                try {
                    line.open(spec);
                    whole = new ByteArrayDataSource(DataSourceUtil.readToEnd(line));
                    return whole.open(spec);
                } catch (IOException e) {
                    if (!passing(e)) throw e;
                } finally {
                    DataSourceUtil.closeQuietly(line);
                }
                try {
                    Thread.sleep(PAUSES_MS[Math.min(tries, PAUSES_MS.length - 1)]);
                } catch (InterruptedException e) {
                    throw new InterruptedIOException();
                }
            }
        }

        /** Ohne Verbindung, oder der Server (bzw. der Proxy davor) ist gerade nicht da: dieselben Antworten wie ConnectionTrouble.isConnectionError. */
        private static boolean passing(IOException e) {
            if (e instanceof HttpDataSource.InvalidResponseCodeException answer) {
                int code = answer.responseCode;
                return code >= 502 && code <= 504 || code >= 520 && code <= 530;
            }
            int reason = e instanceof DataSourceException trouble ? trouble.reason : PlaybackException.ERROR_CODE_IO_UNSPECIFIED;
            return reason == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || reason == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT;
        }

        @Override
        public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
            return whole.read(buffer, offset, length);
        }

        @Nullable
        @Override
        public Uri getUri() {
            return whole == null ? null : whole.getUri();
        }

        @Override
        public void close() throws IOException {
            if (whole != null) whole.close();
        }

        @Override
        public void addTransferListener(@NonNull TransferListener listener) {
            line.addTransferListener(listener);
        }
    }

    /** Laedt den Film, als gaebe es die Untertitel nicht, und jede Datei daneben. */
    private static final class Loaders implements CompositeSequenceableLoaderFactory {
        private final CompositeSequenceableLoaderFactory usual = new DefaultCompositeSequenceableLoaderFactory();

        @NonNull
        @Override
        public SequenceableLoader empty() {
            return usual.empty();
        }

        @NonNull
        @Override
        public SequenceableLoader createCompositeSequenceableLoader(@NonNull SequenceableLoader... loaders) {
            return usual.createCompositeSequenceableLoader(loaders);
        }

        @NonNull
        @Override
        public SequenceableLoader create(@NonNull List<? extends SequenceableLoader> loaders, @NonNull List<List<Integer>> types) {
            List<SequenceableLoader> film = new ArrayList<>();
            List<List<Integer>> filmTypes = new ArrayList<>();
            List<SequenceableLoader> files = new ArrayList<>();
            for (int i = 0; i < loaders.size(); i++) {
                if (types.get(i).equals(Collections.singletonList(C.TRACK_TYPE_TEXT))) {
                    files.add(loaders.get(i));
                    continue;
                }
                film.add(loaders.get(i));
                filmTypes.add(types.get(i));
            }
            return film.isEmpty() || files.isEmpty() ? usual.create(loaders, types) : new Beside(usual.create(film, filmTypes), files);
        }
    }

    private static final class Beside implements SequenceableLoader {
        private final SequenceableLoader film;
        /** Die gewaehlte Datei (scheitert sie endgueltig, nimmt Media3 sie heraus). */
        private final List<SequenceableLoader> files;

        Beside(SequenceableLoader film, List<SequenceableLoader> files) {
            this.film = film;
            this.files = files;
        }

        /** Steht noch aus und laedt nicht. */
        private static boolean waits(SequenceableLoader file) {
            return !file.isLoading() && file.getNextLoadPositionUs() != C.TIME_END_OF_SOURCE;
        }

        @Override
        public long getBufferedPositionUs() {
            return film.getBufferedPositionUs();
        }

        /** Will eine Datei anfangen, zaehlt sie mit: ist der Film schon ganz geladen, fragte Media3 sonst nicht mehr, und sie kaeme nie. */
        @Override
        public long getNextLoadPositionUs() {
            long next = film.getNextLoadPositionUs();
            for (SequenceableLoader file : files) {
                if (!waits(file)) continue;
                long at = file.getNextLoadPositionUs();
                if (next == C.TIME_END_OF_SOURCE || at < next) next = at;
            }
            return next;
        }

        @Override
        public boolean continueLoading(@NonNull LoadingInfo info) {
            boolean loads = false;
            for (SequenceableLoader file : files) if (waits(file)) loads |= file.continueLoading(info);
            return film.continueLoading(info) || loads;
        }

        @Override
        public boolean isLoading() {
            if (film.isLoading()) return true;
            for (SequenceableLoader file : files) if (file.isLoading()) return true;
            return false;
        }

        @Override
        public void reevaluateBuffer(long positionUs) {
            film.reevaluateBuffer(positionUs);
        }
    }
}
