'use strict';

/**
 * Menue "Ton und Untertitel" des Players: die Zeilen zu den Spuren. Sie heissen wie im Menue der Detailseite und in der Apple-App (TrackLabel): die Sprache in
 * der Sprache der Oberflaeche, darunter Format und Besonderheiten. Der Text des Servers (DisplayTitle) ist immer englisch und wiederholt beides.
 * id ist die Nummer der Spur beim Server: so meinen die Zeilen in jedem Strom dasselbe. mpvId: ihre Nummer in der Datei, die mpv gerade spielt.
 */
const AppLanguage = require('../shared/app-language');
const { trackLabel, subtitleKind, onlyConverted } = require('../shared/media');
const { fileStreams } = require('./profile');

function rows(list, kind) {
  const streams = list.map((r) => r.stream);
  return list.map(({ selected, stream, mpvId }) => ({
    id: stream.Index,
    mpvId,
    selected,
    label: trackLabel.name(stream, kind, streams, AppLanguage.code),
    detail: trackLabel.details(stream, AppLanguage.code).join(' · '),
    // fuer die nach Sprachen geordnete Liste bei vielen Untertiteln
    lang: stream.Language || '',
    kind: subtitleKind(stream),
    codec: trackLabel.codec(stream.Codec),
    external: !!stream.IsExternal
  }));
}
const menu = (audio, sub) => ({ audio: rows(audio, AppLanguage.text('Ton', 'Audio')), sub: rows(sub, AppLanguage.text('Untertitel', 'Subtitles')) });

/** Eine Spur, die nur mpv kennt, in der Form des Servers. */
const ownStream = (t) => ({
  Index: `mpv${t.id}`, // nie dieselbe Kennung wie eine Spur des Servers
  Type: t.type === 'audio' ? 'Audio' : 'Subtitle',
  Language: t.lang,
  Title: t.title,
  Codec: t.codec,
  Channels: t['demux-channel-count'],
  IsForced: !!t.forced,
  IsDefault: !!t.default,
  IsExternal: !!t.external
});

/**
 * mpv liest die Datei selbst: seine Spuren, beschrieben vom Server, sonst von mpv. Dazu, was nur der Server spielen kann (onlyConverted), solange er umwandeln
 * darf (convert): diese Zeilen haben keine mpvId.
 * externalIndex(spur): Index eines angehaengten Untertitels beim Server.
 */
function fileTracks(list, streams, externalIndex, { convert = false } = {}) {
  const known = { audio: fileStreams(streams, 'Audio'), sub: fileStreams(streams, 'Subtitle') };
  const found = { audio: [], sub: [] };
  for (const t of list) {
    const rows = found[t.type];
    if (!rows) continue;
    const server = t.external ? streams.find((s) => s.Index === externalIndex(t)) : known[t.type].shift();
    rows.push({ mpvId: t.id, selected: !!t.selected, stream: server ?? ownStream(t), place: server ? server.Index : rows.at(-1)?.place ?? -1 });
  }
  if (convert) for (const s of streams.filter(onlyConverted)) found[s.Type === 'Audio' ? 'audio' : 'sub'].push({ selected: false, stream: s, place: s.Index });
  // Ueberall die Reihenfolge des Servers, wie auf der Detailseite und in serverTracks; was nur mpv kennt, bleibt hinter der Spur davor
  for (const rows of Object.values(found)) rows.sort((a, b) => a.place - b.place);
  return menu(found.audio, found.sub);
}

/** Der Server baut den Strom, oder die Datei laedt noch: alle Spuren des Titels. */
function serverTracks(streams, audioIndex, subtitleIndex) {
  const of = (type, selected) => streams.filter((s) => s.Type === type).map((s) => ({ selected: s.Index === selected, stream: s }));
  return menu(of('Audio', audioIndex), of('Subtitle', subtitleIndex));
}

module.exports = { fileTracks, serverTracks };
