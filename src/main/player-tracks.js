'use strict';

/**
 * Menue "Ton und Untertitel" des Players: die Zeilen zu den Spuren. Sie heissen wie im Menue der Detailseite und in der Apple-App (TrackLabel): die Sprache in
 * der Sprache der Oberflaeche, darunter Format und Besonderheiten. Der Text des Servers (DisplayTitle) ist immer englisch und wiederholt beides.
 */
const AppLanguage = require('../shared/app-language');
const { trackLabel, subtitleKind } = require('../shared/media');

function rows(list, kind) {
  const streams = list.map((r) => r.stream);
  return list.map(({ id, selected, stream }) => ({
    id,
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
  Index: `mpv${t.id}`, // nie dieselbe Nummer wie eine Spur des Servers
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
 * mpv liest die Datei selbst: seine Spuren mit seinen Nummern, beschrieben vom Server, sonst von mpv.
 * externalIndex(spur): Index eines angehaengten Untertitels beim Server.
 */
function fileTracks(list, streams, externalIndex) {
  const inFile = (type) => streams.filter((s) => s.Type === type && !s.IsExternal).sort((a, b) => a.Index - b.Index);
  const known = { audio: inFile('Audio'), sub: inFile('Subtitle') };
  const found = { audio: [], sub: [] };
  for (const t of list) {
    if (!found[t.type]) continue;
    const server = t.external ? streams.find((s) => s.Index === externalIndex(t)) : known[t.type].shift();
    found[t.type].push({ id: t.id, selected: !!t.selected, stream: server ?? ownStream(t) });
  }
  // Angehaengte Untertitel stehen hinten, in der Reihenfolge des Servers (mpv nennt sie in der, in der sie kamen)
  const place = (r) => (r.stream.IsExternal ? 1 + r.stream.Index : 0);
  found.sub.sort((a, b) => place(a) - place(b));
  return menu(found.audio, found.sub);
}

/** Der Server baut den Strom: alle Spuren des Titels; die Nummer ist der Index beim Server. */
function serverTracks(streams, audioIndex, subtitleIndex) {
  const of = (type, selected) => streams.filter((s) => s.Type === type).map((s) => ({ id: s.Index, selected: s.Index === selected, stream: s }));
  return menu(of('Audio', audioIndex), of('Subtitle', subtitleIndex));
}

module.exports = { fileTracks, serverTracks };
