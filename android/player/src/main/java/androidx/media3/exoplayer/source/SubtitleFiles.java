package androidx.media3.exoplayer.source;

import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.datasource.DataSource;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleExtractor;
import androidx.media3.extractor.text.SubtitleParser;

/**
 * Untertitel als eigene Dateien, so wie DefaultMediaSourceFactory sie laedt: gelesen wird eine Datei erst, wenn sie gewaehlt ist, und eine, die der Server
 * nicht liefert, haelt den Film nicht auf. Diese Art zu laden gibt Media3 nur in seinem eigenen Paket her, darum liegt die Klasse hier; gebraucht wird sie
 * von Quellen, die DefaultMediaSourceFactory nicht bauen kann (FilmTimeHls).
 */
public final class SubtitleFiles {
    private SubtitleFiles() {}

    public static MediaSource source(DataSource.Factory data, MediaItem.SubtitleConfiguration file) {
        SubtitleParser.Factory parsers = new DefaultSubtitleParserFactory();
        Format format = new Format.Builder().setSampleMimeType(file.mimeType).setLanguage(file.language).setSelectionFlags(file.selectionFlags)
            .setRoleFlags(file.roleFlags).setLabel(file.label).setId(file.id).build();
        Format cues = format.buildUpon().setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES).setCodecs(file.mimeType)
            .setCueReplacementBehavior(parsers.getCueReplacementBehavior(format)).build();
        return new ProgressiveMediaSource.Factory(data, () -> new Extractor[] { new SubtitleExtractor(parsers.create(format), null) })
            .enableLazyLoadingWithSingleTrack(SubtitleExtractor.TRACK_ID, cues)
            .createMediaSource(MediaItem.fromUri(file.uri));
    }
}