package dev.jellycloud.player.playback;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.TimestampAdjuster;
import androidx.media3.common.util.UriUtil;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.hls.BundledHlsMediaChunkExtractor;
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory;
import androidx.media3.exoplayer.hls.HlsExtractorFactory;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory;
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist;
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist;
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist;
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.SubtitleFiles;
import androidx.media3.exoplayer.upstream.ParsingLoadable;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.text.SubtitleParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Quelle fuer einen Strom des Umwandlers, dessen Liste die Anfaenge der Stuecke nur ungefaehr nennt: ein kopiertes Bild, dessen Schluesselbilder der Server nicht
 * kennt (MP4; PlaybackRules.loosePieces). Media3 glaubt der Liste und setzt nach jedem Sprung das erste Bild auf die Zeit, die dort steht: Anzeige, gemerkte
 * Stelle, Ueberspringen und Untertitel lagen dann bis zu einen Abstand der Schluesselbilder (rund 10 s) neben dem Bild. Hier gilt die Zeit, die im Strom
 * selbst steht. Und beginnt das Stueck, das die Liste fuer die gewuenschte Stelle nennt, erst hinter ihr, kommt das vorige davor: Media3 dekodiert vom
 * Schluesselbild bis zur Stelle, ohne etwas zu zeigen, und steht dann genau dort. Kein Neukodieren, 4K und Dolby Vision bleiben (seit 1.2.124; Windows:
 * src/main/mpv.js, seek).
 */
final class FilmTimeHls {
    /** So weit darf das erste Bild hinter der Stelle liegen (us), und hoechstens so viele Stuecke kommen dafuer davor. */
    private static final long LATE_US = 500_000L;
    private static final int MOST_BEFORE = 2;
    /** In so vielen Bytes am Anfang eines Stuecks muss sein erstes Bild beginnen (bei ffmpeg im vierten Paket). */
    private static final int HEAD_BYTES = 1 << 20;
    private static final int PACKET = 188;

    private final DataSource.Factory http;
    /** Die Stelle, zu der der Player zuletzt gesprungen ist (seek), bevor er ihr Stueck laedt. */
    private volatile long targetUs;
    /** Der letzte Sprung ging zurueck: was hinter dem Player liegt, ist nicht mehr im Speicher, das naechste Stueck schliesst also an nichts an. */
    private volatile boolean back;
    /** Die Liste des Stroms (aus dem Leser der Listen), leer: noch nicht da. */
    private volatile List<Piece> pieces = Collections.emptyList();
    /** Vorlauf der Zeiten im Strom vor denen des Films (us), aus dem zuletzt geoeffneten Stueck; UNSET: unbekannt, dann gilt die Liste wie sonst. */
    private volatile long leadUs = C.TIME_UNSET;

    /** Ein Stueck, wie die Liste es nennt (us). */
    private static final class Piece {
        final Uri uri;
        final long startUs;
        final long endUs;

        Piece(Uri uri, long startUs, long endUs) {
            this.uri = uri;
            this.startUs = startUs;
            this.endUs = endUs;
        }
    }

    /** Anfang eines Stuecks: Stelle seines ersten Bildes im Film und Vorlauf der Zeiten im Strom (us). */
    static final class Head {
        final long filmUs;
        final long leadUs;

        Head(long filmUs, long leadUs) {
            this.filmUs = filmUs;
            this.leadUs = leadUs;
        }
    }

    FilmTimeHls(DataSource.Factory http) {
        this.http = http;
    }

    /** Vor jedem Sprung und vor dem Start: dorthin geht es, von hier (ms). */
    void seek(long positionMs, long fromMs) {
        targetUs = positionMs * 1000;
        if (positionMs < fromMs) back = true;
    }

    /** Die Quelle fuer diesen Eintrag, wie DefaultMediaSourceFactory sie baut: der Strom, dazu die Untertitel, die als eigene Dateien kommen. */
    MediaSource source(MediaItem item) {
        MediaSource film = new HlsMediaSource.Factory(type -> type == C.DATA_TYPE_MEDIA ? new PieceSource() : http.createDataSource())
            .setPlaylistParserFactory(new Lists())
            .setExtractorFactory(new FilmTimes())
            .createMediaSource(item);
        if (item.localConfiguration == null || item.localConfiguration.subtitleConfigurations.isEmpty()) return film;
        List<MediaSource> all = new ArrayList<>();
        all.add(film);
        for (MediaItem.SubtitleConfiguration s : item.localConfiguration.subtitleConfigurations) all.add(SubtitleFiles.source(http, s));
        return new MergingMediaSource(all.toArray(new MediaSource[0]));
    }

    /**
     * Der Anfang eines Stuecks (TS): sein erstes Bild; null: noch keins da. ffmpeg setzt den Zeiten im Strom einen festen Vorlauf voran und stellt die Uhr des
     * Pakets (PCR) um die Haelfte davon vor die Dekodierzeit (mpegtsenc.c: pts + 2 x max_delay, PCR = dts - max_delay): so nennt der Strom ihn selbst.
     */
    @Nullable
    static Head headOf(byte[] d, int size) {
        for (int p = 0; p + PACKET <= size; p += PACKET) {
            if (d[p] != 0x47) return null;
            boolean starts = (d[p + 1] & 0x40) != 0;
            boolean payload = (d[p + 3] & 0x10) != 0;
            boolean adapted = (d[p + 3] & 0x20) != 0;
            if (!starts || !payload || !adapted) continue;
            int extra = d[p + 4] & 0xFF;
            int q = p + 5 + extra;
            boolean clock = extra >= 7 && (d[p + 5] & 0x10) != 0;
            if (q + 19 > p + PACKET || d[q] != 0 || d[q + 1] != 0 || d[q + 2] != 1 || (d[q + 3] & 0xF0) != 0xE0) continue;
            int flags = (d[q + 7] & 0xFF) >> 6;
            if (flags < 2 || !clock) return null;
            long shown = timeAt(d, q + 9);
            long decoded = flags == 3 ? timeAt(d, q + 14) : shown;
            long pcr = (d[p + 6] & 0xFFL) << 25 | (d[p + 7] & 0xFFL) << 17 | (d[p + 8] & 0xFFL) << 9 | (d[p + 9] & 0xFFL) << 1 | (d[p + 10] & 0x80) >> 7;
            long lead = 2 * (decoded - pcr);
            return new Head((shown - lead) * 100 / 9, lead * 100 / 9);
        }
        return null;
    }

    /** Zeit im Kopf eines PES-Pakets (33 Bit, Takt von 90 kHz). */
    private static long timeAt(byte[] d, int q) {
        return (d[q] & 0x0EL) << 29 | (d[q + 1] & 0xFFL) << 22 | (d[q + 2] & 0xFEL) << 14 | (d[q + 3] & 0xFFL) << 7 | (d[q + 4] & 0xFEL) >> 1;
    }

    /** Liest die Listen wie sonst und merkt sich die Stuecke. */
    private final class Lists implements HlsPlaylistParserFactory {
        private final HlsPlaylistParserFactory parsers = new DefaultHlsPlaylistParserFactory();

        @NonNull
        @Override
        public ParsingLoadable.Parser<HlsPlaylist> createPlaylistParser() {
            return remembering(parsers.createPlaylistParser());
        }

        @NonNull
        @Override
        public ParsingLoadable.Parser<HlsPlaylist> createPlaylistParser(@NonNull HlsMultivariantPlaylist main, @Nullable HlsMediaPlaylist previous) {
            return remembering(parsers.createPlaylistParser(main, previous));
        }

        private ParsingLoadable.Parser<HlsPlaylist> remembering(ParsingLoadable.Parser<HlsPlaylist> parser) {
            return (uri, in) -> {
                HlsPlaylist list = parser.parse(uri, in);
                if (list instanceof HlsMediaPlaylist media) {
                    List<Piece> found = new ArrayList<>();
                    for (HlsMediaPlaylist.Segment s : media.segments) {
                        found.add(new Piece(UriUtil.resolveToUri(media.baseUri, s.url), s.relativeStartTimeUs, s.relativeStartTimeUs + s.durationUs));
                    }
                    pieces = found;
                }
                return list;
            };
        }
    }

    /** Laesst die Zeiten des Stroms gelten, ohne ihren Vorlauf, statt das erste Bild auf den Anfang des Stuecks in der Liste zu setzen. */
    private final class FilmTimes implements HlsExtractorFactory {
        private final DefaultHlsExtractorFactory extractors = new DefaultHlsExtractorFactory();

        @NonNull
        @Override
        public BundledHlsMediaChunkExtractor createExtractor(@NonNull Uri uri, @NonNull Format format, @Nullable List<Format> captions,
            @NonNull TimestampAdjuster byList, @NonNull Map<String, List<String>> headers, @NonNull ExtractorInput input,
            @NonNull androidx.media3.exoplayer.analytics.PlayerId player) throws IOException {
            TimestampAdjuster times = byList;
            if (leadUs != C.TIME_UNSET) {
                times = new TimestampAdjuster(0L);
                times.adjustSampleTimestamp(leadUs); // legt den Abstand fest: leadUs im Strom ist 0 im Film
            }
            return extractors.createExtractor(uri, format, captions, times, headers, input, player);
        }

        // Was HlsMediaSource an seiner Fabrik einstellt, gilt fuer die eigentliche

        @NonNull
        @Override
        public HlsExtractorFactory setSubtitleParserFactory(@NonNull SubtitleParser.Factory parsers) {
            extractors.setSubtitleParserFactory(parsers);
            return this;
        }

        @NonNull
        @Override
        public HlsExtractorFactory experimentalParseSubtitlesDuringExtraction(boolean parse) {
            extractors.experimentalParseSubtitlesDuringExtraction(parse);
            return this;
        }

        @NonNull
        @Override
        public HlsExtractorFactory experimentalSetCodecsToParseWithinGopSampleDependencies(int codecs) {
            extractors.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs);
            return this;
        }

        @NonNull
        @Override
        public Format getOutputTextFormat(@NonNull Format source) {
            return extractors.getOutputTextFormat(source);
        }
    }

    /** Liefert ein Stueck; beginnt es erst hinter der gewuenschten Stelle, davor das vorige (TS laesst sich einfach aneinanderhaengen). */
    private final class PieceSource implements DataSource {
        private final DataSource line = http.createDataSource();
        /** Was der Reihe nach geliefert wird, und die Groesse derer, die schon ganz durch sind. */
        private List<Uri> parts = Collections.emptyList();
        private final List<Long> sizes = new ArrayList<>();
        private DataSpec asked;
        /** Das letzte Stueck, das ganz durch ist und an das der Speicher gerade anschliesst (-1: keins). */
        private int whole = -1;
        /** Vom offenen Stueck: schon gelesener Anfang, davon geliefert, insgesamt geliefert. */
        private byte[] head = new byte[0];
        private int headEnd;
        private int headAt;
        private long sent;

        @Override
        public long open(@NonNull DataSpec spec) throws IOException {
            asked = spec;
            if (spec.position > 0 && !parts.isEmpty() && parts.get(parts.size() - 1).equals(spec.uri)) return resume(spec.position);
            sizes.clear();
            int wanted = indexOf(spec.uri);
            int from = wanted;
            // Schliesst es an das vorige an, das ganz da ist, ist alles vor ihm schon im Speicher (auch eine Stelle, die die Liste schon ihm zurechnet)
            if (back || wanted != whole + 1) whole = -1;
            back = false;
            long length = openHead(spec.uri);
            Head first = headOf(head, headEnd);
            if (first != null && wanted > 0 && whole < 0) {
                long target = targetIn(pieces.get(wanted), wanted == pieces.size() - 1);
                while (from > 0 && wanted - from < MOST_BEFORE && first != null && first.filmUs > target + LATE_US) {
                    line.close();
                    openHead(pieces.get(--from).uri);
                    first = headOf(head, headEnd);
                }
            }
            leadUs = first == null ? C.TIME_UNSET : first.leadUs;
            parts = new ArrayList<>();
            for (int i = from; i < wanted; i++) parts.add(pieces.get(i).uri);
            parts.add(spec.uri);
            return parts.size() == 1 ? length : C.LENGTH_UNSET;
        }
        /** Nach einem Abbruch mitten im Stueck an dieser Stelle weiter. */
        private long resume(long position) throws IOException {
            int done = 0;
            while (done < sizes.size() && position >= sizes.get(done)) position -= sizes.get(done++);
            sizes.subList(done, sizes.size()).clear();
            long length = openAt(parts.get(done), position);
            return done == parts.size() - 1 ? length : C.LENGTH_UNSET;
        }

        private long openAt(Uri uri, long position) throws IOException {
            headAt = headEnd = 0;
            sent = position;
            return line.open(asked.buildUpon().setUri(uri).setPosition(position).setLength(C.LENGTH_UNSET).build());
        }

        /** Oeffnet das Stueck und liest, bis sein erstes Bild beginnt. */
        private long openHead(Uri uri) throws IOException {
            long length = openAt(uri, 0);
            while (headEnd < HEAD_BYTES && headOf(head, headEnd) == null) {
                if (headEnd == head.length) head = Arrays.copyOf(head, Math.max(32 * PACKET, 2 * head.length));
                int n = line.read(head, headEnd, head.length - headEnd);
                if (n == C.RESULT_END_OF_INPUT) break;
                headEnd += n;
            }
            return length;
        }

        private int indexOf(Uri uri) {
            List<Piece> list = pieces;
            for (int i = 0; i < list.size(); i++) if (list.get(i).uri.equals(uri)) return i;
            return -1;
        }

        /** Die gewuenschte Stelle; liegt sie nicht in diesem Stueck (es wird aus einem anderen Grund neu geladen), sein Anfang. */
        private long targetIn(Piece p, boolean last) {
            return targetUs >= p.startUs && (targetUs < p.endUs || last) ? targetUs : p.startUs;
        }

        @Override
        public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
            if (headAt < headEnd) {
                int n = Math.min(length, headEnd - headAt);
                System.arraycopy(head, headAt, buffer, offset, n);
                headAt += n;
                sent += n;
                return n;
            }
            int n = line.read(buffer, offset, length);
            if (n != C.RESULT_END_OF_INPUT) {
                sent += n;
                return n;
            }
            if (sizes.size() >= parts.size() - 1) {
                whole = indexOf(asked.uri);
                return n;
            }
            sizes.add(sent);
            line.close();
            openAt(parts.get(sizes.size()), 0);
            return read(buffer, offset, length);
        }

        @Override
        public void close() throws IOException {
            line.close();
        }

        @Override
        public void addTransferListener(@NonNull TransferListener listener) {
            line.addTransferListener(listener);
        }

        @Nullable
        @Override
        public Uri getUri() {
            return line.getUri();
        }

        @NonNull
        @Override
        public Map<String, List<String>> getResponseHeaders() {
            return line.getResponseHeaders();
        }
    }
}
