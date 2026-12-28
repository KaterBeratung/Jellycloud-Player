import { arrange, h, icon } from '../dom.js';
import { t, tn, getLocale } from '../i18n.js';
import { api, backdropOf, landscapeOf, posterOf, logoOf, isFolder, seerrApi } from '../api.js';
import { state } from '../state.js';
import { cornerText, fillHeadMeta, infoBlock, lateRow, lazyImage, logoTitle, moreButton, onWidthChange, openMenu, pageNames, paintPlayButton, pageStatus, progressText, refreshCards, row, showPageStatus, toast, toastError, toastNotDone } from '../ui.js';
import { redirect, rewrite } from '../router.js';
import { tabRow } from '../pager.js';
import { mediaTagRow } from '../tags.js';
import { richText, looksLikeHtml } from '../rich-text.js';
import { setAmbient } from '../ambient.js';
import { endsAt, fmtBitrate, fmtDuration, fmtPercent, fmtSize, langName, ticksToSec } from '../utils.js';
import { attachItemMenu, fromTop, itemStateChanged, playItem, resumeItem, savePlayed } from '../actions.js';
import { detailBackdrop } from '../detail-backdrop.js';
import { askServer, seerrState, seerrUser } from '../connection.js';
import { openSeerrTitle } from '../seerr-open.js';
import { editMetadata, identifyItem, deleteItem as deleteItemAdmin } from './admin-item.js';
import { canReportIssue, openIssueDialog } from './issue-dialog.js';
import { pageError } from '../trouble.js';
import { castRow } from './cast-row.js';
import { casting } from '../google-cast-state.js';
import { requestCard } from './request-card.js';

const Media = window.JCMedia;
const Tags = window.JCMediaTags; // Tags der Datei in der Reihenfolge der Detailseite (src/shared/media-tags.js)
const Format = window.JCFormat; // Schreibweisen der Angabenzeilen und von "Abspielen" (src/shared/format.js)
const SeasonChoice = window.JCSeasonChoice; // welche Staffel zuerst (src/shared/season-choice.js)
const DetailFacts = window.JCDetailFacts; // Informationsblock (src/shared/detail-facts.js)
const Links = window.JCExternalLinks; // Links zu IMDb und TMDB (src/shared/external-links.js)
const MovieParts = window.JCMovieParts; // Filme aus mehreren Dateien (src/shared/movie-parts.js)
const Requests = window.JCSeerrRequests; // was sich bei Seerr noch anfragen laesst (src/shared/seerr-requests.js)
const LibraryFilter = window.JCLibraryFilter; // in welcher Folge die Titel einer Kollektion stehen (src/shared/library-filter.js)
const TrackWish = window.JCTrackWish; // Ton und Untertitel, die in einer anderen Fassung und im naechsten Titel weiter gelten (src/shared/track-wish.js)

const Track = Media.trackLabel; // Spurbezeichnung wie TrackLabel der Apple-App ("Englisch · Dolby TrueHD"), nicht der englische Text des Servers

const MANY_SUBS = 8; // ab mehr Untertitelspuren wird die Liste nach Sprache geordnet und gekuerzt
const COLLECTION_TITLES = 20; // so viele Titel zeigt die Reihe einer Kollektion hoechstens, der Rest steht auf ihrer Seite
const HEAD_GENRES = 3; // so viele Genres nennt die Angabenzeile im Kopf hoechstens (Apple-App 112.34: iPad und Mac drei)

/** Sprachen, die man bei den Untertiteln wahrscheinlich will: die eingestellte Untertitelsprache, die Sprache der Oberflaeche, die der gewaehlten Tonspur, zuletzt Englisch. */
function wantedSubLanguages(audioLanguage) {
  const p = state.settings.player ?? {};
  return [p.subtitleLanguage && p.subtitleLanguage !== 'server' ? p.subtitleLanguage : null, getLocale(), audioLanguage, 'en'].filter(Boolean);
}

/** Der Titel einer normalen Spur, wenn er mehr verraet als die Sprache (etwa "Signs & Songs", "Kommentar"); sonst leer. */
function informativeTitle(s) {
  const title = String(s.Title ?? '').trim();
  if (!title || title.length > 40) return '';
  const english = (() => {
    try {
      return new Intl.DisplayNames(['en'], { type: 'language' }).of(Media.langCode(s.Language)) ?? '';
    } catch {
      return '';
    }
  })();
  let rest = title.toLowerCase();
  for (const w of [langName(s.Language), english, String(s.Language ?? ''), Media.langCode(s.Language), 'forced', 'erzwungen', 'sdh', 'full', 'vollständig', 'voll', 'default', 'standard', 'subtitles', 'untertitel']) {
    if (w) rest = rest.split(w.toLowerCase()).join(' ');
  }
  return rest.replace(/[^\p{L}\p{N}]+/gu, '') ? title : '';
}

/** Sprachgruppen nach Name sortieren, die ohne Sprachangabe zuletzt. */
const byLanguageName = (a, b) => (a.code === 'und') - (b.code === 'und') || langName(a.code).localeCompare(langName(b.code), getLocale());

/** Eintraege der Untertitelliste bei vielen Spuren: Sprache (mit Art und Nummer) je Zeile; Weitere Sprachen eingeklappt (expanded: aufgeklappt, nach Name sortiert). */
function groupedSubtitleEntries(streams, selectedIndex, off, expanded) {
  const selected = streams.find((s) => s.Index === selectedIndex);
  const groups = Media.groupByLanguage(streams, { preferred: wantedSubLanguages(selected && selected.Language), keep: [selected] });
  const kindText = { full: '', forced: t('detail.forced'), sdh: 'SDH' };
  const entriesOf = (group) => {
    const lang = group.code === 'und' ? t('detail.langUnknown') : langName(group.code);
    const kinds = group.tracks.map((s) => Media.subtitleKind(s));
    const seen = {};
    return group.tracks.map((s, i) => {
      const kind = kinds[i];
      const same = kinds.filter((k) => k === kind).length;
      seen[kind] = (seen[kind] ?? 0) + 1;
      const label = [`${lang}${same > 1 ? ` ${seen[kind]}` : ''}`, kindText[kind]].filter(Boolean).join(' · ');
      const detail = [kind === 'full' && informativeTitle(s), s.IsExternal && t('detail.external'), Track.codec(s.Codec)].filter(Boolean).join(' · ');
      return { id: s.Index, label, sub: detail, selected: s.Index === selectedIndex };
    });
  };
  const entries = [off, ...groups.shown.flatMap(entriesOf)];
  if (!groups.more.length) return entries;
  if (expanded || !groups.shown.length) {
    return [...entries, { header: true, label: t('detail.subMoreHead') }, ...[...groups.more].sort(byLanguageName).flatMap(entriesOf)];
  }
  return [...entries, { id: 'more', more: true, label: t('detail.subMore', { n: groups.more.length }), sub: tn('detail.subMoreSub', groups.more.reduce((n, g) => n + g.tracks.length, 0)) }];
}

/** Platzhalter der Detailseite, solange der Titel laedt: Logo, Angabenzeile und Knoepfe mittig wie der Kopf. */
const loadingPlaceholder = () => h('div', { class: 'detail-loading' }, h('div', { class: 'sk sk-title-lg' }), h('div', { class: 'sk sk-line' }), h('div', { class: 'sk sk-line short' }));

/** Eine richtige Staffel (Nummer ueber 0 oder ohne Nummer), keine Extras: so zaehlt die Angabe "3 Staffeln". */
const realSeason = (s) => s.IndexNumber === null || s.IndexNumber === undefined || Number(s.IndexNumber) > 0;
const resumes = (it) => Format.resumeSeconds(it) !== null;
/** Meint die Kennung diesen Eintrag? Ab Jellyfin 12 hat jede seiner Fassungen eine eigene, und die Wiedergabe meldet die der laufenden. */
const isOf = (it, id) => it?.Id === id || !!it?.MediaSources?.some((s) => s.Id === id);

/** Je Kollektion eines Films oder einer Serie eine Reihe mit den uebrigen Titeln; der Titel selbst (auch als eine seiner Fassungen) steht nicht darin. */
async function collectionRows(item, asked) {
  if (item.Type !== 'Movie' && item.Type !== 'Series') return [];
  // Ab Jellyfin 12 nennt der Server sie nur unter der Hauptfassung, und "Weiterschauen" oeffnet auch eine andere: blieb es leer, unter den uebrigen Fassungen
  const versions = (item.MediaSources ?? []).filter((s) => s.Id !== item.Id);
  let collections = asked;
  while (!collections.length && versions.length) collections = await api.getCollections(versions.shift().Id);
  const rowOf = async (c) => {
    const { Items } = await api.getItems({ parentId: c.Id, sortBy: LibraryFilter.COLLECTION_ORDER, sortOrder: 'Ascending', limit: COLLECTION_TITLES + 1 });
    const others = Items.filter((it) => !isOf(item, it.Id)).slice(0, COLLECTION_TITLES);
    return others.length ? row(c.Name, others, { href: `#/library/${c.Id}`, onPlay: resumeItem }) : null;
  };
  return (await Promise.all(collections.map((c) => rowOf(c).catch(() => null)))).filter(Boolean);
}

/**
 * Folge: das Logo der Serie ueber dem Titel der Folge, ein Weg zur Seite der Serie (Apple-App seriesLink). Ohne Logo steht dort ihr Name; zeigt sich das erst
 * beim Laden, meldet es noLogo.
 */
function seriesLink(item, noLogo) {
  const name = item.SeriesName ?? '';
  const logo = logoOf(item, 760); // bei einer Folge das Logo der Serie (ParentLogoItemId)
  if (!logo && !name) return null;
  const text = () => h('span', { class: 'detail-series-name' }, name);
  const a = h('a', { class: 'detail-series-link', href: `#/item/${item.SeriesId}`, 'aria-label': t('detail.toSeries', { name }), 'data-action': 'series-logo' });
  if (logo) {
    const img = h('img', { class: 'detail-series-logo', alt: '', src: logo.url, decoding: 'async' });
    img.addEventListener('error', () => {
      img.replaceWith(text());
      noLogo();
    });
    a.append(img);
  } else a.append(text());
  return a;
}

/**
 * Detailseite eines Films, einer Serie oder einer Folge (wie DetailView der Apple-App ab Build 112 auf dem Mac): mittig im unteren Teil des Bildes Logo,
 * Angabenzeile (Genres vorn), die hervorgehobenen Tags (Wiedergabe vorn) und die Knoepfe Abspielen (mit Balken und Restzeit), Gesehen (faehrt zur Kapsel aus)
 * und "…" (Von vorn, Trailer, Version, Ton, Untertitel, Favorit, Problem melden, dazu was die Windows-App weiter anbietet). Darunter Slogan und Handlung,
 * Staffeln und Folgen, Besetzung, die Kollektionen des Titels, Empfohlen (Seerr), Aehnliche Titel, Informationen mit den Links zu IMDb und TMDB.
 */
export function detailView({ id, query }) {
  const backdrop = detailBackdrop();
  const body = h('div', { class: 'detail-body' }, loadingPlaceholder());
  const el = h('div', { class: 'page detail' }, backdrop.el, body);

  let destroyed = false;
  let away = false; // die Seite liegt gerade im Speicher des Routers (nicht im Bild)
  let leads = null; // waehrenddessen zeigte sich: diese Adresse fuehrt woanders hin
  let seasonId = query?.get('season') ?? null; // die gewaehlte Staffel; sie steht auch in der Adresse
  let page = null; // was die gezeigte Seite weiss (render): fuer Aenderungen am Stand eines Eintrags (itemChanged)
  // Reihen, die nachkommen, an festen Plaetzen vor den Informationen: so tauschen sie nicht die Reihenfolge, je nachdem welche zuerst ankommt. Sie gehoeren
  // der Seite, nicht einem Aufbau: laedt der Titel neu ("Metadaten"), bleiben sie stehen.
  const later = { collections: lateRow(), recommended: lateRow(), similar: lateRow() };
  let leftFrom = null; // der Abschnitt der Seite, von dem aus man sie verliess (eine Karte darin ist nach "Gesehen" eine andere)
  const watches = { meta: null, overview: null }; // passen sich an, wenn sich die Breite aendert: Angabenzeile, "Mehr" unter der Handlung (render)

  /** Titel nicht geladen: der Fehler fuer die ganze Seite; "Erneut versuchen" zeigt wieder den Platzhalter und laedt neu. */
  const failed = (e) => {
    body.replaceChildren();
    showPageStatus(el, pageStatus({ kind: 'failed', text: pageError(e, 'Detailseite'), retry: () => {
      showPageStatus(el, null);
      body.replaceChildren(loadingPlaceholder());
      return load();
    } }));
  };

  /** Holt den Titel und baut die Seite. Steht sie schon ("Metadaten aktualisieren", die Staffeln noch einmal), bleibt sie, wie sie ist, wenn es scheitert. */
  async function build() {
    try {
      const asked = api.getItem(id);
      later.collections.ask(() => Promise.all([asked, api.getCollections(id)]).then((found) => collectionRows(...found)));
      const item = await asked;
      if (destroyed) return;
      // Eine Staffel steht auf der Seite ihrer Serie, ein Ordner als Bibliothek. Ist man inzwischen woanders, erst bei der Rueckkehr
      leads = item.Type === 'Season' ? `/item/${item.SeriesId}?season=${item.Id}` : isFolder(item) ? `/library/${item.Id}` : null;
      if (leads) return void (away || redirect(leads));
      await render(item);
    } catch (e) {
      if (destroyed) return;
      if (!page) failed(e);
    }
  }
  let loading = null;
  const load = () => (loading ??= build().finally(() => (loading = null)));

  async function render(item) {
    const isSeries = item.Type === 'Series';
    const isEpisode = item.Type === 'Episode';
    const sources = () => item.MediaSources ?? [];
    let versionId = null; // die gewaehlte Fassung; ohne Wahl die erste, die der Server nennt
    const cur = () => sources().find((s) => s.Id === versionId) ?? sources()[0] ?? null;
    // Ton und Untertitel: gewaehlt (choice), sonst wie im Player (dieselbe Regel: Sprach-Einstellungen, sonst die Vorgabe des Servers)
    let choice = {};
    let spent = null; // mit dieser Wahl lief der Titel schon (hasPlayed)
    const how = () => ({ prefs: state.settings.player, uiLang: getLocale(), outChannels: state.audioOut?.outChannels });
    const picks = () => TrackWish.tracks(cur(), choice, how());
    /** source: die Fassung, wie sie beim Oeffnen des Menues dastand. Daher stammt die Nummer; laedt die Seite waehrenddessen nach, zaehlt der Server vielleicht anders. */
    const pickTrack = (source, part) => {
      choice = { ...TrackWish.inside(choice, source), ...part };
      selectionChanged();
    };

    /** Hintergrundbild und der Ton der Seite (ambient.js). */
    const paintBackdrop = () => {
      const img = backdropOf(item, 1920);
      backdrop.setImage(img);
      setAmbient(el, img?.hash ?? posterOf(item, 560)?.hash);
    };
    paintBackdrop();

    // Serien: naechste Folge und Staffeln zugleich (vorher nacheinander, und die Staffeln wurden zweimal geholt). Die Staffel beim Oeffnen: die gewaehlte
    // (Karte einer Staffel), sonst die der naechsten Folge, sonst die erste richtige, nicht die Extras (SeasonChoice wie die Apple-App)
    let nextUp = null;
    let seasons = [];
    let seasonsError = null; // die Staffeln kamen nicht: das ist etwas anderes als eine Serie ohne Staffeln
    let season = null;
    let seasonEpisodes = null;
    if (isSeries) {
      [nextUp, seasons] = await Promise.all([api.getNextUp(1, item.Id).then((r) => r[0] ?? null, () => null), api.getSeasons(item.Id).catch((e) => ((seasonsError = e), []))]);
      if (destroyed) return;
      season = seasons.find((s) => s.Id === seasonId) ?? SeasonChoice.initial(seasons, nextUp);
      if (!nextUp && season) {
        seasonEpisodes = await api.getEpisodes(item.Id, season.Id).catch(() => null);
        if (destroyed) return;
      }
    }
    // Film aus mehreren Dateien (Apple-App 109.7): die weiteren Teile kommen, bevor die Seite steht, so sind Laufzeit, "Teil" im Menue und "Von vorn" vom
    // ersten Bild an richtig. Gewaehlt ist der Teil, in dem es weitergeht (partChoice null); nach dem Player gilt wieder dieser (refreshState).
    let partsError = null; // die Teile kamen nicht: die Seite zeigt solange nur den ersten
    let movieParts = MovieParts.hasParts(item) ? MovieParts.create(item, await api.getAdditionalParts(item.Id).catch((e) => ((partsError = e), []))) : null;
    if (destroyed) return;
    let partChoice = null;
    const partIndex = () => (movieParts ? movieParts.indexFor(partChoice) : 0);

    // Was "Abspielen" startet (wie die Apple-App): Film und Folge sich selbst (bei Teilen der gewaehlte Teil); eine Serie die naechste Folge, sonst die erste
    // Folge der gezeigten Staffel
    let target = isSeries ? nextUp ?? seasonEpisodes?.[0] ?? null : movieParts ? movieParts.parts[partIndex()] : item;

    // Informationen am Ende der Seite: folgen der gewaehlten Version und der ermittelten Wiedergabe (paintInfo)
    const infoHost = h('div', { class: 'detail-information' });

    // ----- Kopf: Logo (bei einer Folge das der Serie, darunter ihr Titel) -----
    const info = h('div', { class: 'detail-info' });
    if (isEpisode && item.SeriesId) {
      const link = seriesLink(item, () => paintMeta());
      if (link) info.append(link);
    }
    info.append(isEpisode ? h('h1', { class: 'detail-title episode' }, item.Name) : logoTitle(item));

    // Angabenzeile (HeadMetaLine der Apple-App): vorn bis zu drei Genres, dann Jahr, Freigabe, Laufzeit, Staffeln, Bewertung und was die Windows-App weiter
    // nennt (Stand der Serie, Kritiken, Endet um). Sie bleibt einzeilig: passen nicht alle Genres, nennt sie eins weniger, zuletzt keins; erst dann bricht sie
    // um. Eine Folge nennt vorn den Namen ihrer Serie als Weg zu ihr; passt die Zeile nicht, steht er darueber. Fehlt der Serie das Logo, steht ihr Name schon
    // ueber dem Titel und nicht noch einmal hier.
    const meta = h('div', { class: 'detail-meta' });
    const seasonText = () => (isSeries ? Format.seasonCount(seasons.filter(realSeason).length, getLocale()) : '');
    const metaBits = () => {
      const parts = [];
      const span = (text, attrs = null) => h('span', attrs, text);
      if (isEpisode && Format.episodeNumbers(item)) parts.push(span(Format.episodeNumbers(item)));
      if (item.ProductionYear) parts.push(span(String(item.ProductionYear)));
      if (item.OfficialRating) parts.push(span(item.OfficialRating, { class: 'rating-box' }));
      // Laufzeit: bei einem Film aus mehreren Dateien die aller Teile (fehlt sie fuer einen, die des ersten wie bei der Apple-App)
      const runSec = movieParts?.totalSeconds ?? (item.RunTimeTicks ? ticksToSec(item.RunTimeTicks) : 0);
      if (runSec) parts.push(span(fmtDuration(runSec)));
      if (seasonText()) parts.push(span(seasonText()));
      if (isSeries && item.Status) parts.push(span(item.Status === 'Continuing' ? t('detail.continuing') : t('detail.ended')));
      if (Format.score(item.CommunityRating)) parts.push(h('span', { class: 'score' }, icon('star', 14), Format.score(item.CommunityRating)));
      if (item.CriticRating) parts.push(h('span', { class: 'score critic', title: t('detail.critic') }, fmtPercent(item.CriticRating)));
      // Endet um: ab dem Teil, den "Abspielen" startet, bis zum Ende des Films
      const left = movieParts ? movieParts.remainingFrom(partIndex()) : item.RunTimeTicks ? ticksToSec(item.RunTimeTicks - (resumes(item) ? item.UserData.PlaybackPositionTicks : 0)) : null;
      if (left && !isSeries) parts.push(span(t('detail.endsAt', { time: endsAt(left) }), { class: 'muted' }));
      return parts;
    };
    const seriesName = isEpisode && item.SeriesId && item.SeriesName ? h('a', { class: 'meta-series', href: `#/item/${item.SeriesId}`, 'data-action': 'series-name', 'aria-label': t('detail.toSeries', { name: item.SeriesName }) }, item.SeriesName) : null;
    const paintMeta = () => fillHeadMeta(meta, { lead: info.querySelector('.detail-series-logo') ? seriesName : null, genres: isEpisode ? [] : item.Genres ?? [], bits: metaBits(), most: HEAD_GENRES });
    paintMeta();
    info.append(meta);

    // Tags: nur die hervorgehobenen (Bild, Ton, Wiedergabe), die Wiedergabe vorn (Apple-App 112.17); Codec, Kanaele und gewoehnliche Aufloesung nennt der
    // Reiter "Info" des Players. Bis 1.2.46 stand davor die Marke "Gesehen"; den Stand zeigt jetzt der Knopf. Die Wiedergabe wird ohne abzuspielen erfragt
    // (window.jc.playbackOutlook) fuer die gewaehlte Version und Spuren, nur bei Filmen und Folgen; bis zur Antwort haelt ein unsichtbarer Platzhalter den Platz.
    const tagHost = h('div', { class: 'detail-tags' });
    const outlook = { key: null, method: null, pending: false, failed: false };
    const selection = () => {
      const s = cur();
      if (!s) return { mediaSourceId: undefined, audioIndex: undefined, subtitleIndex: undefined };
      const p = picks();
      return { mediaSourceId: s.Id, audioIndex: p.audioIndex ?? undefined, subtitleIndex: p.subtitleIndex ?? undefined };
    };
    const refreshOutlook = () => {
      if (isSeries) return; // eine Serie hat keine Datei
      if (typeof window.jc.playbackOutlook !== 'function') {
        outlook.failed = true;
        return;
      }
      const req = { itemId: item.Id, ...selection(), streams: cur()?.MediaStreams };
      const key = JSON.stringify(req);
      if (key === outlook.key) return;
      Object.assign(outlook, { key, method: null, pending: true, failed: false });
      askServer(() => window.jc.playbackOutlook(req), `playbackOutlook ${item.Id}`)
        .then((r) => r?.method ?? null, () => null)
        .then((method) => {
          if (destroyed || outlook.key !== key) return; // inzwischen anders gewaehlt
          Object.assign(outlook, { method, pending: false, failed: !method });
          paintBadges();
          paintInfo();
        });
    };
    const paintBadges = () => {
      refreshOutlook();
      const s = cur();
      let audio = null;
      if (s) {
        const ai = selection().audioIndex;
        audio = (s.MediaStreams ?? []).find((x) => x.Type === 'Audio' && x.Index === ai) ?? null;
      }
      // Platzhalter in der breitesten Fassung; waehrend einer Uebertragung keins: es gilt fuer dieses Geraet, gespielt wird auf einem anderen
      const playback = casting() ? undefined : outlook.method ?? (outlook.pending ? 'DirectStream' : undefined);
      const shown = (s ? Tags.source(s, { audio, playback, lang: getLocale().slice(0, 2) }) : []).filter((x) => x.highlighted);
      const tags = [...shown.filter((x) => x.group === 'playback'), ...shown.filter((x) => x.group !== 'playback')];
      const tagRow = mediaTagRow(tags, { size: 'regular', surface: 'page', fit: true });
      if (tagRow && !outlook.method && outlook.pending) {
        const ph = tagRow.querySelector('.tag[data-kind="directStream"]');
        if (ph) ph.style.visibility = 'hidden';
      }
      tagHost.replaceChildren(...(tagRow ? [tagRow] : []));
      tagHost.hidden = !tagRow;
    };
    const paintInfo = () => {
      const groups = DetailFacts.informationGroups(item, { source: cur(), playback: casting() ? null : { method: outlook.method, failed: outlook.failed }, parts: movieParts, lang: getLocale() });
      const links = Links.forItem(item);
      infoHost.replaceChildren(...(groups.length || links.length ? [infoBlock(t('detail.information'), groups, links)] : []));
    };
    paintBadges();
    info.append(tagHost);

    // ----- Knoepfe: Abspielen und Gesehen, daneben "…" (auf dem Mac oben rechts; hier in der Reihe, die Kopfleiste der Windows-App gehoert der Navigation) -----
    const actions = h('div', { class: 'detail-actions' });
    const startPlay = (fromStart) => {
      // "Von vorn" beginnt bei einem Film aus mehreren Dateien beim ersten Teil; die Teile danach spielen von selbst weiter (der Player holt sie zum ersten)
      const start = movieParts && fromStart ? movieParts.parts[0] : target;
      if (!start) return;
      // Ein spaeterer Teil ist ein eigener Eintrag mit eigenen Spuren: was hier gewaehlt ist, geht nach der Sprache mit
      const picked = start.Id === item.Id ? TrackWish.inside(choice, cur()) : isSeries ? {} : TrackWish.forLaterPart(start, cur(), choice, how());
      playItem({
        itemId: start.Id,
        ...picked,
        resume: !fromStart,
        startTicks: fromStart ? 0 : undefined,
        ...fromTop(item.Id, item.SeasonId, item.SeriesId),
        ...(movieParts ? { partsOf: item.Id } : {})
      });
    };
    // Abspielen als Glas-Kapsel (Apple-App Build 112) mit Folge, Balken und Restzeit (paintPlayButton)
    // data-tv-autofocus: der Hauptknopf der Seite bekommt in der TV-Ansicht den ersten Fokus (er ist eine Glas-Kapsel, kein .btn.primary)
    const playBtn = h('button', { class: 'btn glass lg detail-play', type: 'button', 'data-action': 'play', 'data-tv-autofocus': '', onclick: () => startPlay(false) });
    const paintPlay = () => paintPlayButton(playBtn, target, item);

    // Gesehen: der runde Knopf faehrt zur Kapsel "✓ Gesehen" aus (Apple-App Build 112); ungesehen bleibt er rund
    const playedBtn = h('button', { class: 'btn glass played-btn', type: 'button', 'data-action': 'played' }, h('span', { class: 'played-ico' }), h('span', { class: 'played-label' }, t('detail.watchedTag')));
    const isPlayed = () => (movieParts ? movieParts.played : !!item.UserData?.Played); // ein Film aus mehreren Dateien, wenn es alle Teile sind
    const paintPlayed = () => {
      const played = isPlayed();
      const label = played ? t('action.markUnwatched') : t('action.markWatched');
      playedBtn.classList.toggle('on', played);
      playedBtn.title = label;
      playedBtn.setAttribute('aria-label', label);
      playedBtn.firstChild.replaceChildren(icon(played ? 'check-circle-fill' : 'check-circle', 20));
    };
    const pop = (b) => {
      b.classList.remove('pop');
      void b.offsetWidth; // Rueckmeldung bei jedem Klick neu (wie der Sprung des Symbols in der Apple-App)
      b.classList.add('pop');
    };
    const repaintState = () => {
      paintPlayed();
      paintBadges();
      paintMeta();
      paintPlay();
      paintOverview();
    };
    /**
     * Gesehen und Favorit wechseln sofort (wie die Apple-App); nimmt der Server es nicht an, steht der alte Stand wieder da und ein Hinweis sagt es. Ein zweiter
     * Klick waehrend der Antwort zaehlt nicht. Danach zeigen alle Seiten den neuen Stand (auch die im Speicher: Startseite, Mediathek).
     * Gesehen gilt sofort auch fuer "Abspielen": ein Film aus mehreren Dateien steht mit allen Teilen wieder am Anfang; die naechste Folge einer Serie kennt
     * erst der Server, bis dahin startet die erste der gezeigten Staffel.
     */
    const saving = { played: false, favorite: false };
    const setPlayed = async () => {
      if (saving.played) return;
      saving.played = true;
      const before = { data: item.UserData ?? {}, movieParts, partChoice, nextUp, target };
      const next = !isPlayed();
      item.UserData = MovieParts.marked(item, next).UserData;
      if (movieParts) {
        movieParts = MovieParts.create(item, movieParts.parts.slice(1).map((p) => MovieParts.marked(p, next)));
        partChoice = null;
        target = movieParts.parts[partIndex()];
      }
      const episodes = isSeries ? seasonCtl?.assume(next) : null;
      if (isSeries) {
        nextUp = null;
        target = seasonCtl?.first() ?? (target && MovieParts.marked(target, next));
      }
      repaintState();
      pop(playedBtn);
      const failure = await savePlayed(item, next, movieParts?.parts).then(() => null, (e) => e);
      saving.played = false;
      if (!failure) {
        episodes?.saved();
        itemStateChanged(item); // auch, wenn man inzwischen woanders ist: gerade die anderen Seiten zeigen den Eintrag
        return;
      }
      item.UserData = { ...before.data, IsFavorite: item.UserData.IsFavorite };
      ({ movieParts, partChoice, nextUp, target } = before);
      toastNotDone(t('toast.playedNotSaved'), failure);
      if (destroyed) return;
      episodes?.undo();
      repaintState();
      page.refresh(); // vielleicht nahm der Server einen Teil davon an, und was waehrend des Speicherns kam, zaehlte nicht
    };
    const setFavorite = async () => {
      if (saving.favorite) return;
      saving.favorite = true;
      const before = item.UserData ?? {};
      const next = !before.IsFavorite;
      item.UserData = { ...before, IsFavorite: next };
      try {
        await api.setFavorite(item.Id, next);
        toast(t(next ? 'toast.favAdded' : 'toast.favRemoved'), { symbol: next ? 'heart-fill' : 'heart' }); // im Menue sieht man den neuen Stand erst beim naechsten Oeffnen
        itemStateChanged(item);
      } catch (e) {
        item.UserData = { ...item.UserData, IsFavorite: before.IsFavorite };
        toastNotDone(t('toast.favNotSaved'), e);
      } finally {
        saving.favorite = false;
      }
    };
    playedBtn.addEventListener('click', setPlayed);

    // ----- "…": oben Von vorn und Trailer, dann Version, Ton und Untertitel als Untermenues mit dem gewaehlten Wert, dann Favorit und Problem melden (Apple-App
    // moreActions); darunter, was die Windows-App weiter anbietet: Trailer ausblenden, Neu laden, Metadaten, Verwalten (Administratoren) -----
    const moreBtn = h('button', { class: 'btn icon glass lg detail-more', type: 'button', 'data-action': 'more', title: t('action.more'), 'aria-label': t('action.more'), 'aria-haspopup': 'menu' }, icon('more', 22));
    const trailerUrl = item.RemoteTrailers?.[0]?.Url;
    const offered = (type) => (TrackWish.playable(cur(), how())?.MediaStreams ?? []).filter((s) => s.Type === type); // die Informationen unten nennen alle Spuren
    const audioStreams = () => offered('Audio');
    const subStreams = () => offered('Subtitle');
    const audioIndex = () => picks().audioIndex;
    const subIndex = () => picks().subtitleIndex;
    const subOff = (i) => i === undefined || i === null || i < 0;
    const menuOpts = { align: 'right', minWidth: 280, maxHeight: 640, columns: false };
    const selectionChanged = () => {
      paintBadges();
      paintInfo();
    };
    const versionName = (s, i) => s.Name || `${t('detail.version')} ${i + 1}`;
    const selectorEntries = () => {
      if (isSeries || !sources().length) return [];
      const out = [];
      // Film aus mehreren Dateien: welcher Teil "Abspielen" startet ("1 von 2", Apple-App 109.7). Die Fassungen und Spuren hier sind die des ersten Teils; ist ein
      // spaeterer gewaehlt, stehen sie nicht da
      if (movieParts) out.push({ id: 'part', next: true, icon: 'parts', label: t('detail.part'), sub: t('detail.partOf', { n: partIndex() + 1, count: movieParts.count }) });
      if (partIndex() > 0) return out;
      if (sources().length > 1) out.push({ id: 'version', next: true, icon: 'layers', label: t('detail.version'), sub: versionName(cur(), sources().indexOf(cur())) });
      if (audioStreams().length) {
        const a = audioStreams().find((x) => x.Index === audioIndex()) ?? audioStreams()[0];
        out.push({ id: 'audio', next: true, icon: 'audio', label: t('detail.audio'), sub: a ? Track.fieldTitle(a, t('detail.audio'), audioStreams(), getLocale()) : t('detail.none') });
      }
      const si = subIndex();
      const sb = subOff(si) ? null : subStreams().find((x) => x.Index === si);
      out.push({ id: 'subtitles', next: true, icon: 'subtitles', label: t('detail.subtitles'), sub: sb ? Track.fieldTitle(sb, t('detail.subtitles'), subStreams(), getLocale()) : t('detail.off') });
      return out;
    };
    const moreEntries = () => {
      const fav = !!item.UserData?.IsFavorite;
      const sections = [
        // "Von vorn", wenn es eine Stelle zum Fortsetzen gibt, bei Teilen auch, wenn es in einem spaeteren weiterginge (beginnt beim ersten Teil)
        [...(!isSeries && (resumes(item) || (movieParts?.resumeIndex ?? 0) > 0) ? [{ id: 'restart', icon: 'restart', label: t('action.fromStart') }] : []), ...(trailerUrl ? [{ id: 'trailer', icon: 'play-rect', label: t('action.trailer') }] : [])],
        selectorEntries(),
        [
          { id: 'favorite', icon: fav ? 'heart-fill' : 'heart', label: fav ? t('action.unfavorite') : t('action.favorite') },
          ...(openAtSeerr ? [{ id: 'moreSeasons', icon: 'plus', label: t('seerr.page.request.more') }] : []),
          ...(canReportIssue(item) ? [{ id: 'issue', icon: 'warning', label: t('issue.title') }] : [])
        ],
        // Alle Eintraege mit Symbol: ohne staende an seiner Stelle der leere Kreis einer Auswahl (openMenu)
        [
          ...(backdrop.trailerPlaying() ? [{ id: 'hideTrailer', icon: 'x', label: t('trailer.hide') }] : []),
          { id: 'reload', icon: 'refresh', label: t('action.reload') },
          { id: 'metadata', next: true, icon: 'info', label: t('detail.metadata') },
          // Verwalten: nur fuer Administratoren (Richtlinie des Kontos); Folgen lassen sich ebenfalls bearbeiten und loeschen
          ...(state.isAdmin ? [{ id: 'manage', next: true, icon: 'shield', label: t('admin.manage') }] : [])
        ]
      ];
      return sections.filter((s) => s.length).flatMap((s, i) => (i ? [{ separator: true }, ...s] : s));
    };
    const openMore = () => openMenu(moreBtn, moreEntries(), { ...menuOpts, onPick: pickMore });
    /** Ein Untermenue am selben Knopf: vorn "Zurueck" ins Hauptmenue, darunter seine Ueberschrift. */
    const openSub = (title, entries, apply) => openMenu(moreBtn, [{ back: true, icon: 'chevron-left', label: t('action.back') }, { header: true, label: title }, ...entries], { ...menuOpts, onPick: (e) => (e.back ? openMore() : apply(e)) });
    // Teile: "Teil 1", "Teil 2" mit Laufzeit bzw. Restzeit; die Wahl aendert "Abspielen" und "Endet um"
    const openParts = () =>
      openSub(
        t('detail.part'),
        movieParts.parts.map((p, i) => {
          const run = Number(p.RunTimeTicks) > 0 ? ticksToSec(p.RunTimeTicks) : 0;
          const rest = resumes(p) ? run - ticksToSec(p.UserData.PlaybackPositionTicks) : 0;
          const sub = p.UserData?.Played ? t('detail.watchedTag') : rest >= 60 ? t('card.remaining', { time: fmtDuration(rest) }) : run ? fmtDuration(run) : '';
          return { id: i, label: t('detail.partN', { n: i + 1 }), sub, selected: i === partIndex() };
        }),
        (e) => {
          partChoice = e.id;
          target = movieParts.parts[partIndex()];
          paintPlay();
          paintMeta();
        }
      );
    const openVersions = () =>
      openSub(
        t('detail.version'),
        sources().map((s, i) => {
          const m = Media.describeMedia(s);
          return { id: s.Id, label: versionName(s, i), sub: [m.resolution, m.hdrLabel, m.videoCodec, fmtSize(s.Size)].filter(Boolean).join(' · '), selected: s === cur() };
        }),
        (e) => {
          if (e.id !== cur().Id) choice = TrackWish.forVersion(e.id, item, cur(), choice, how()); // Sprache und Untertitel bleiben
          versionId = e.id;
          selectionChanged();
        }
      );
    const openAudio = () => {
      const source = cur();
      openSub(
        t('detail.audio'),
        // Sprache vorn, darunter Format, Kanaele, Besonderheiten und Datenrate
        audioStreams().map((s, _, all) => ({ id: s.Index, label: Track.name(s, t('detail.audio'), all, getLocale()), sub: [...Track.details(s, getLocale()), s.BitRate && fmtBitrate(s.BitRate)].filter(Boolean).join(' · '), selected: s.Index === audioIndex() })),
        (e) => pickTrack(source, { audioIndex: e.id })
      );
    };
    // Wenige Spuren: eine einfache Liste. Viele: nach Sprache geordnet, nur die bevorzugten Sprachen (und die gewaehlte Spur) gleich zu sehen, der Rest hinter "Weitere Sprachen".
    const openSubtitles = (expanded = false) => {
      const source = cur();
      const curSub = subIndex();
      const streams = subStreams();
      const off = { id: -1, label: t('detail.off'), selected: subOff(curSub) };
      const entries =
        streams.length <= MANY_SUBS
          ? [off, ...streams.map((s) => ({ id: s.Index, label: Track.name(s, t('detail.subtitles'), streams, getLocale()), sub: Track.details(s, getLocale()).join(' · '), selected: s.Index === curSub }))]
          : groupedSubtitleEntries(streams, curSub, off, expanded);
      openSub(t('detail.subtitles'), entries, (e) => {
        if (e.more) return openSubtitles(true);
        pickTrack(source, { subtitleIndex: e.id });
      });
    };
    const refreshMeta = async (replaceAll) => {
      try {
        await api.refreshItem(item.Id, { replaceAll });
        toast(t('toast.metaRefreshing'), { symbol: 'refresh' });
        // Der Server arbeitet im Hintergrund: nach kurzer Zeit die Seite neu laden (bei grossen Serien bleibt "Neu laden")
        setTimeout(() => !destroyed && load(), 3500);
      } catch (e) {
        toastError(e, e.status === 403 ? t('toast.metaForbidden') : pageError(e, 'Metadaten aktualisieren'));
      }
    };
    const pickMore = (e) => {
      if (e.id === 'restart') startPlay(true);
      else if (e.id === 'trailer') window.jc.openExternal(trailerUrl).catch((err) => toast(err.message, { type: 'error' }));
      else if (e.id === 'part') openParts();
      else if (e.id === 'version') openVersions();
      else if (e.id === 'audio') openAudio();
      else if (e.id === 'subtitles') openSubtitles();
      else if (e.id === 'favorite') setFavorite();
      else if (e.id === 'moreSeasons') openSeerrTitle({ mediaType: 'tv', tmdbId, known: openAtSeerr, checkLibrary: false });
      else if (e.id === 'issue') openIssueDialog(item);
      else if (e.id === 'hideTrailer') backdrop.hideTrailer();
      else if (e.id === 'reload') document.dispatchEvent(new CustomEvent('reload-data'));
      else if (e.id === 'metadata') {
        openSub(t('detail.metadata'), [{ id: 'meta', label: t('action.refreshMeta'), sub: t('action.refreshMetaSub') }, { id: 'metaAll', label: t('action.refreshMetaAll'), sub: t('action.refreshMetaAllSub') }], (x) => refreshMeta(x.id === 'metaAll'));
      } else if (e.id === 'manage') {
        openSub(
          t('admin.manage'),
          [{ id: 'adminEdit', label: t('admin.item.edit') }, ...(['Movie', 'Series'].includes(item.Type) ? [{ id: 'adminIdentify', label: t('admin.item.identify'), sub: t('admin.item.identifySub') }] : []), { id: 'adminDelete', label: t('admin.item.delete'), danger: true }],
          (x) => (x.id === 'adminEdit' ? editMetadata(item) : x.id === 'adminIdentify' ? identifyItem(item) : deleteItemAdmin(item))
        );
      }
    };
    moreBtn.addEventListener('click', openMore);
    actions.append(playBtn, playedBtn, moreBtn);
    backdrop.setTrailer(isEpisode ? null : Media.trailerVideoId(item), actions); // sein Ton-Knopf steht am Ende der Reihe, sobald er laeuft
    paintPlay();
    paintPlayed();
    info.append(actions);

    // ----- Slogan und Handlung unter dem Kopf (Apple-App 112.33: der Slogan ueber der Handlung; die Genres nennt die Angabenzeile und der Block Informationen) -----
    const overviewCol = h('section', { class: 'detail-overview' });
    let spoilerHidden = null; // steht statt der Handlung einer ungesehenen Folge der Hinweis des Spoiler-Schutzes da?
    const paintOverview = () => {
      const hide = isEpisode && !!state.settings.general.spoilerProtection && !item.UserData?.Played && !(item.UserData?.PlaybackPositionTicks > 0);
      if (hide === spoilerHidden) return;
      spoilerHidden = hide;
      watches.overview?.disconnect();
      watches.overview = null;
      const parts = item.Taglines?.[0] && !isEpisode ? [h('p', { class: 'tagline' }, item.Taglines[0])] : [];
      if (item.Overview) {
        // Handlung mit HTML formatiert (Absaetze, Listen, fett, kursiv, Links; rich-text.js), sonst wie bisher als Text
        const rich = !hide && looksLikeHtml(item.Overview);
        const text = h(rich ? 'div' : 'p', { class: `overview${rich ? ' rich' : ''}` }, hide ? t('detail.spoilerHidden') : richText(item.Overview));
        watches.overview = moreButton(text);
        parts.push(text, watches.overview.el);
      }
      overviewCol.replaceChildren(...parts);
      overviewCol.hidden = !parts.length;
    };
    paintOverview();

    const head = h('section', { class: 'detail-head' }, info);
    const sections = [head, overviewCol]; // zusammen in die Seite, sobald alle da sind
    watches.meta?.disconnect();
    watches.meta = onWidthChange(info, paintMeta); // sobald die Zeile steht und wenn sich die Breite aendert (Fenster, Seitenleiste)

    // ----- Serien: Staffeln & Folgen / Folge: die Folgen ihrer Staffel -----
    let seasonCtl = null;
    if (isSeries) {
      if (season) {
        // Ohne naechste Folge startet "Abspielen" die erste Folge der gezeigten Staffel (auch nach dem Wechsel der Staffel); hat sie keine, bleibt die vorige
        seasonCtl = seasonSection(item, seasons, season.Id, null, {
          preloaded: seasonEpisodes,
          onEpisodes: (eps) => {
            if (nextUp) return;
            target = eps[0] ?? target;
            paintPlay();
          },
          onChoice: (sid) => {
            seasonId = sid;
            rewrite(`/item/${id}?season=${sid}`); // "Zurueck" und "Neu laden" zeigen wieder diese Staffel
          }
        });
        sections.push(seasonCtl.el);
      } else if (seasonsError) {
        sections.push(h('section', { class: 'seasons' }, pageStatus({ kind: 'failed', title: t('detail.episodesFailed'), text: pageError(seasonsError, 'Staffeln'), inline: true, retry: load })));
      }
    } else if (isEpisode && item.SeasonId) {
      seasonCtl = seasonSection({ Id: item.SeriesId }, [], item.SeasonId, item, { singleName: item.SeasonName });
      sections.push(seasonCtl.el);
    }

    // ----- Besetzung: Schauspiel, Regie und Gastrollen; jede Person fuehrt auf ihre Seite (views/person.js, wie auf der Seite eines Seerr-Titels) -----
    const cast = castRow(window.JCPerson.libraryCast(item.People ?? []));
    if (cast) sections.push(cast);

    // ----- Kollektionen des Titels (build), Empfohlen (Seerr, Apple-App Build 113) und Aehnliche Titel. Eine Karte von Seerr oeffnet die Detailseite, wenn der
    // Titel in der Mediathek liegt, sonst seine Seite bei Seerr. -----
    paintInfo();
    showPageStatus(el, null); // stand hier eben noch ein Fehler, geht er
    arrange(body, [...sections, ...Object.values(later).map((r) => r.el), infoHost]);
    for (const r of Object.values(later)) r.show();
    if (!isEpisode) {
      later.similar.ask(async () => {
        const items = await api.getSimilar(item.Id, 14);
        return items.length ? [row(t('detail.similar'), items, { onPlay: resumeItem })] : [];
      });
    }

    // Was Seerr zu dem Titel weiss, nachgeladen und nie Voraussetzung fuer die Seite: "Empfohlen" (einmal) und bei einer Serie, ob dort noch Staffeln offen sind
    // (Apple-App Build 94, SeerrMissingSeasons). Dann fuehrt "Weitere Staffeln anfragen" im Menue "…" zu ihrer Seite bei Seerr, wo die Auswahl liegt.
    const tmdbId = item.Type === 'Movie' || isSeries ? Number(Links.providerId(item, 'tmdb')) : NaN;
    let openAtSeerr = null; // die Serie bei Seerr, solange sich Staffeln anfragen lassen
    let seerrMissing = true; // Seerr wurde noch nicht gefragt oder antwortete nicht
    const askSeerr = () => {
      const user = seerrUser();
      if (!user || !Number.isInteger(tmdbId) || tmdbId <= 0) return;
      if (seerrMissing) {
        later.recommended.ask(async () => {
          const list = await seerrApi.seerrRelated({ mediaType: isSeries ? 'tv' : 'movie', tmdbId, kind: 'recommendations' });
          return list?.length ? [row(t('seerr.page.recommended'), list, { render: (r, i) => requestCard(r, i) })] : [];
        });
      }
      seerrMissing = false;
      if (!isSeries) return;
      seerrApi
        .seerrDetails({ mediaType: 'tv', mediaId: tmdbId })
        .then((d) => (openAtSeerr = d.seasonList.length && Requests.canRequestMore({ mediaType: 'tv', status: d.status, seasonList: d.seasonList, permissions: user.permissions }) ? d : null))
        .catch(() => (seerrMissing = true)); // unbekannt oder nicht erreichbar: der Eintrag fehlt
    };
    askSeerr();

    /**
     * Der Server zeigt den Titel anders (Apple 118.1: getauschtes Bild oder Logo, neuer Name, andere Angaben): Hintergrund, Logo bzw. Titel und Angabenzeile
     * an ihrem Platz, das neue Bild blendet ueber dem alten ein. Bis 1.2.85 blieb der Kopf beim stillen Nachladen, wie er war.
     */
    const repaintFace = (fresh) => {
      for (const k of Media.FACE_FIELDS) item[k] = fresh[k];
      paintBackdrop();
      info.querySelector(':scope > :is(.detail-logo, .detail-title)')?.replaceWith(isEpisode ? h('h1', { class: 'detail-title episode' }, item.Name) : logoTitle(item));
      const link = isEpisode ? info.querySelector(':scope > .detail-series-link') : null;
      const nextLink = link ? seriesLink(item, paintMeta) : null;
      if (link && nextLink) link.replaceWith(nextLink);
      paintMeta();
    };

    const partStates = () => JSON.stringify(movieParts.parts.map((p) => p.UserData));
    let stateSeq = 0;
    /**
     * Der Stand hat sich geaendert (Kontextmenue einer Folge, Gesehen oder Favorit hier oder auf einer anderen Seite, der Player): Eintrag samt Fassungen,
     * naechste Folge, Staffeln und die Teile eines Films neu vom Server, dann Gesehen, Tags, Angaben, "Abspielen" und die Folgen der gezeigten Staffel, ohne die
     * Seite neu aufzubauen (der Trailer laeuft weiter). Waehrend eine Aenderung hier noch gespeichert wird, gilt der gezeigte Stand.
     */
    const refreshState = async () => {
      if (seasonsError || partsError) return load(); // die Seite ist noch nicht vollstaendig
      const mine = ++stateSeq;
      const [fresh, next, more, list] = await Promise.all([
        api.getItem(item.Id).catch(() => null),
        isSeries ? api.getNextUp(1, item.Id).then((r) => r[0] ?? null, () => undefined) : undefined,
        movieParts ? api.getAdditionalParts(item.Id).catch(() => null) : null,
        isSeries ? api.getSeasons(item.Id).catch(() => null) : null
      ]);
      if (destroyed || mine !== stateSeq) return;
      if (list && !!list.length !== !!seasonCtl) return load(); // die ersten Folgen kamen dazu oder die letzten gingen: mit dem Abschnitt aendert sich die Seite
      if (fresh && Media.faceKey(fresh) !== Media.faceKey(item)) repaintFace(fresh);
      const before = movieParts && partStates();
      if (fresh && !saving.played && !saving.favorite) item.UserData = fresh.UserData;
      const file = JSON.stringify(cur());
      if (fresh) item.MediaSources = fresh.MediaSources; // sie nennen jetzt die Spuren, die zuletzt liefen
      if (choice === spent) choice = {};
      if (JSON.stringify(cur()) !== file) paintInfo();
      if (movieParts && !saving.played) {
        movieParts = MovieParts.create(item, more ?? movieParts.parts.slice(1)) ?? movieParts;
        if (partStates() !== before) partChoice = null; // weitergesehen: gewaehlt ist wieder der Teil, in dem es weitergeht
        target = movieParts.parts[partIndex()];
      }
      if (list) {
        seasons = list;
        seasonCtl?.setSeasons(seasons, SeasonChoice.initial(seasons, next)?.Id);
      }
      if (isSeries && next !== undefined && !saving.played) {
        nextUp = next;
        target = next ?? seasonCtl?.first() ?? target; // ohne naechste Folge bestimmt nach reload die erste Folge der Staffel "Abspielen" (onEpisodes)
      }
      repaintState();
      seasonCtl?.reload();
    };
    page = {
      // Eine Folge auch, wenn ihre Staffel oder Serie als gesehen markiert wurde
      concerns: (changed) => isOf(item, changed) || isOf(target, changed) || (isEpisode && (changed === item.SeasonId || changed === item.SeriesId)) || !!movieParts?.parts.some((p) => p.Id === changed) || !!seasonCtl?.has(changed),
      /** Der Titel lief: nach dem Nachladen gilt, was der Server jetzt nennt, wie bei der Wahl des Teils. Was man bis dahin neu waehlt, bleibt. */
      hasPlayed(ids) {
        if (ids.some((x) => isOf(item, x) || movieParts?.parts.some((p) => p.Id === x))) spent = choice;
      },
      refresh: refreshState,
      paintMeta,
      selectionChanged,
      askSeerr,
      /** Was der Server oder Seerr der Seite schuldig blieb, noch einmal. */
      catchUp() {
        for (const r of Object.values(later)) r.again();
        if (seerrMissing) askSeerr();
        if (outlook.failed) {
          outlook.key = null;
          paintBadges();
        }
      }
    };
  }

  /**
   * Staffel-Reiter und Folgenliste. current: die Folge, auf deren Seite die Liste steht (hervorgehoben). preloaded: die Folgen der ersten Staffel, schon geholt; onEpisodes(folgen): nach jedem Laden einer Staffel;
   * onChoice(id): eine andere Staffel wurde gewaehlt.
   * reload(): die gezeigte Staffel still neu (ohne Platzhalter und ohne Einblenden, der Fokus bleibt auf seiner Folge); has(id): steht diese Folge in der Liste?
   * first(): die erste Folge der gewaehlten Staffel, null, solange sie laedt; setSeasons(staffeln, fallback): die Reiter zum neuen Stand des Servers.
   * assume(gesehen): "Gesehen" der Serie wird gespeichert, jede Folge zeigt es schon, auch die einer Staffel, die erst jetzt laedt; danach saved() (es gilt,
   * bis die Folgen neu da sind) oder undo().
   * Wechsel der Staffel (Apple 115.5): die Folgen der vorigen blenden aus und nehmen nichts mehr an, bis die neuen da sind; solange steht oben ein Kreisel, die
   * Liste behaelt ihre Hoehe, die Seite springt nicht und rollt nicht zurueck. Dann erscheinen alle neuen gemeinsam. Nur die Antwort zur gewaehlten Staffel zaehlt.
   * Kommen die Folgen nicht, steht "Folgen nicht geladen" mit dem Grund und "Erneut versuchen" da, nicht "keine Folgen" (R115-15); scheitert nur das stille
   * Neuladen der gezeigten Staffel, bleiben ihre Folgen. Eine leere Staffel sagt es ("Keine Folgen in dieser Staffel.").
   */
  function seasonSection(series, seasons, firstId, current, { singleName = '', preloaded = null, onEpisodes = null, onChoice = null } = {}) {
    const sec = h('section', { class: 'seasons' });
    const tabs = h('div', { class: 'season-tabs' });
    const strip = seasons.length ? tabRow(tabs, pageNames()) : null; // mehr Staffeln als Platz: Pfeile, die gewaehlte steht immer im Bild
    const list = h('div', { class: 'episodes swappable' });
    const swapMark = h('div', { class: 'season-swap', 'aria-hidden': 'true' }, h('span', { class: 'spinner' }));
    let active = firstId;
    let token = 0;
    let loaded = []; // die Folgen, wie der Server sie nannte
    let shown = []; // und wie sie dastehen (assumed)
    let shownFor = null; // Staffel, deren Folgen (oder deren Grund, warum sie fehlen) gerade dastehen
    let failed = false;
    let assumed = null; // { played, saved }: angenommener Stand jeder Folge (assume)

    const swapping = (on) => {
      list.classList.toggle('swapping', on);
      list.inert = on;
      sec.classList.toggle('season-swapping', on);
    };

    /** Zeichnet die geladenen Folgen; settled: ohne Einsteigen. */
    const paint = (settled) => {
      const focusedId = list.contains(document.activeElement) ? document.activeElement.closest('.ep')?.dataset.id : null;
      shown = assumed ? loaded.map((ep) => MovieParts.marked(ep, assumed.played)) : loaded;
      const here = current && Media.entryOf(shown, current);
      if (shown.length) list.replaceChildren(...shown.map((ep) => episodeRow(ep, ep === here, settled)));
      else list.replaceChildren(h('p', { class: 'eps-empty' }, t('detail.noEpisodes')));
      if (focusedId) list.querySelector(`.ep[data-id="${CSS.escape(focusedId)}"]`)?.focus({ preventScroll: true });
    };
    const repaint = () => shownFor !== null && !failed && paint(true);

    async function showSeason(sid, { quiet = false, given = null, retry = false } = {}) {
      const chosen = sid !== active;
      active = sid;
      for (const b of tabs.children) {
        b.classList.toggle('on', b.dataset.id === sid);
        b.setAttribute('aria-pressed', String(b.dataset.id === sid));
      }
      if (chosen) strip?.reveal(); // nur nach einer Wahl: stilles Neuladen ruehrt die Zeile nicht an
      const my = ++token;
      // Zurueck zur gezeigten Staffel, waehrend eine andere laedt: ihre Folgen blenden wieder ein und werden still erneuert
      const back = shownFor === sid && !quiet && !given && !retry;
      if (back) swapping(false);
      else if (!quiet && !given && !retry) {
        // Eine andere Staffel steht da: sie blendet aus (und ihr Platz bleibt); sonst (erstes Laden) Platzhalter in Form der Folgen
        if (shownFor !== null && list.firstElementChild) swapping(true);
        else list.replaceChildren(h('div', { class: 'sk sk-ep' }), h('div', { class: 'sk sk-ep' }), h('div', { class: 'sk sk-ep' }));
      }
      const old = assumed?.saved ? assumed : null; // gespeichert: was jetzt geholt wird, nennt den neuen Stand selbst
      let eps = given;
      let error = null;
      if (!eps) {
        try {
          eps = await api.getEpisodes(series.Id, sid);
        } catch (e) {
          error = e;
        }
      }
      if (destroyed || my !== token) return;
      if (error) {
        // Dieselbe Staffel steht schon da (stilles Neuladen nach einer Aenderung): ihre Folgen bleiben, wie sie sind
        if (shownFor === sid && !failed && shown.length) return;
        swapping(false);
        loaded = shown = [];
        shownFor = sid;
        failed = true;
        list.replaceChildren(pageStatus({ kind: 'failed', title: t('detail.episodesFailed'), text: pageError(error, 'Staffel'), inline: true, retry: () => showSeason(sid, { retry: true }) }));
        return;
      }
      swapping(false);
      if (assumed === old) assumed = null;
      loaded = eps;
      shownFor = sid;
      failed = false;
      paint(quiet || back);
      onEpisodes?.(shown);
      // Die Seite einer Folge beginnt oben beim Kopf mit "Abspielen" (DetailView der Apple-App); bis 1.2.46 sprang sie zur Folge in der Liste darunter.
      // Dort ist die Folge hervorgehoben (.current).
    }

    const tabOf = (s) => {
      // Die gewaehlte Staffel noch einmal: bleibt, wie sie ist (laeuft sie noch, laeuft sie weiter; gescheitert: "Erneut versuchen" in der Liste)
      const choose = () => {
        if (s.Id === active) return;
        onChoice?.(s.Id);
        showSeason(s.Id);
      };
      return h('button', { class: 'tab', type: 'button', 'data-id': s.Id, onclick: choose }, s.Name);
    };
    /** Neue Staffeln bekommen einen Reiter, verschwundene verlieren ihn, die uebrigen bleiben stehen. Fehlt die gewaehlte, gilt fallback (geladen mit reload). */
    const setSeasons = (next, fallback) => {
      const focused = tabs.contains(document.activeElement);
      const standing = new Map([...tabs.children].map((b) => [b.dataset.id, b]));
      const nodes = next.map((s) => standing.get(s.Id) ?? tabOf(s));
      nodes.forEach((b, i) => b.textContent !== next[i].Name && (b.textContent = next[i].Name));
      arrange(tabs, nodes);
      if (!next.some((s) => s.Id === active)) active = fallback;
      if (focused && !tabs.contains(document.activeElement)) nodes.find((b) => b.dataset.id === active)?.focus({ preventScroll: true });
      strip.update();
    };

    if (seasons.length) {
      tabs.append(...seasons.map(tabOf));
      sec.append(strip.el);
    } else {
      sec.append(h('div', { class: 'row-head' }, h('h2', null, singleName || t('detail.episodes'))));
    }
    sec.append(h('div', { class: 'episodes-host' }, list, swapMark));
    showSeason(active, { given: preloaded });
    return {
      el: sec,
      reload: () => showSeason(active, { quiet: true }),
      has: (epId) => shown.some((ep) => ep.Id === epId),
      first: () => (shownFor === active ? shown[0] ?? null : null),
      setSeasons,
      assume(played) {
        if (assumed) loaded = shown; // vom vorigen Mal gespeichert, die neuen Folgen kamen noch nicht
        const mine = (assumed = { played, saved: false });
        repaint();
        return {
          saved: () => (mine.saved = true),
          undo: () => {
            assumed = null;
            repaint();
          }
        };
      }
    };
  }

  /**
   * Eine Folge. Alle einer Staffel steigen gemeinsam ein, ohne Versatz (Apple pageArrival(1) seit 115.5; settled: ohne Einsteigen). Die Zeile ist ein Halt der
   * Tastatur (die Eingabetaste spielt sie), der Titel darin fuehrt auf ihre Seite. Haken und Balken sind nur gezeichnet: die Beschriftung nennt sie in Worten.
   */
  function episodeRow(ep, isCurrent, settled = false) {
    const img = landscapeOf(ep, 520);
    const watched = !!ep.UserData?.Played || ep.UserData?.PlaybackPositionTicks > 0;
    const spoiler = state.settings.general.spoilerProtection && !watched;
    const thumb = h('div', { class: `ep-thumb${spoiler ? ' spoiler' : ''}` }, lazyImage(img, {}));
    const u = ep.UserData ?? {};
    if (u.Played) thumb.append(h('span', { class: 'corner played' }, icon('check', 14)));
    const prog = Math.min(99, u.PlayedPercentage > 0 && u.PlayedPercentage < 100 ? u.PlayedPercentage : u.PlaybackPositionTicks && ep.RunTimeTicks ? (u.PlaybackPositionTicks / ep.RunTimeTicks) * 100 : 0);
    if (prog > 0) {
      const bar = h('div', { class: 'progress' }, h('i'));
      bar.firstChild.style.width = `${prog}%`;
      thumb.append(bar);
    }
    thumb.append(h('button', { class: 'play-fab', type: 'button', tabindex: '-1', 'aria-label': t('action.play') }, icon('play', 20)));
    const number = ep.IndexNumber != null ? String(ep.IndexNumber) : '';
    const runtime = ep.RunTimeTicks ? fmtDuration(ticksToSec(ep.RunTimeTicks)) : '';
    const a = h(
      'article',
      { class: `ep${isCurrent ? ' current' : ''}${settled ? ' settled' : ''}`, tabindex: '0', 'data-id': ep.Id, 'aria-current': isCurrent ? 'true' : null, 'aria-label': [`${number} ${ep.Name}`.trim(), runtime, cornerText(ep) || (prog > 0 ? progressText(prog) : '')].filter(Boolean).join(', ') },
      thumb,
      h(
        'div',
        { class: 'ep-info' },
        h('div', { class: 'ep-head' }, h('span', { class: 'ep-no' }, number), h('a', { class: 'ep-title', href: `#/item/${ep.Id}` }, ep.Name), h('span', { class: 'ep-rt' }, runtime)),
        ep.Overview ? h('p', { class: 'ep-ov' }, spoiler ? t('detail.spoilerHidden') : richText(ep.Overview, { compact: true })) : null
      )
    );
    thumb.addEventListener('click', () => resumeItem(ep));
    a.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && e.target === a) resumeItem(ep);
    });
    attachItemMenu(a, () => ep, { anchor: thumb }); // Kontextmenue wie auf den Karten (Apple: EpisodeRow mit itemActions)
    return a;
  }

  load();
  let seerrWas = seerrState();
  const onConnection = () => {
    const before = seerrWas;
    seerrWas = seerrState();
    if (seerrWas === 'connected' && before !== 'connected') page?.catchUp(); // Seerr antwortete beim Aufbau der Seite noch nicht oder war weg
  };
  document.addEventListener('connection-state', onConnection);

  return {
    el,
    activate() {
      away = false;
      backdrop.activate();
      page?.paintMeta(); // aenderte sich der Stand auf einer anderen Seite, entstand die Zeile ohne Mass (ui.js fillHeadMeta); auch "Endet um" gilt ab jetzt
      for (const r of Object.values(later)) r.visit(leftFrom?.isConnected ? leftFrom : null);
      if (leads) redirect(leads);
    },
    deactivate() {
      away = true;
      leftFrom = [...body.children].find((part) => part.contains(document.activeElement)) ?? null;
      backdrop.deactivate();
    },
    /** Der Stand dieser Eintraege hat sich geaendert (actions.js itemStateChanged): ihre Karten an ihrem Platz, die Seite selbst, wenn es sie betrifft. */
    itemChanged(ids, played) {
      if (destroyed) return;
      refreshCards([el], ids);
      page?.hasPlayed(played);
      if (page && ids.some(page.concerns)) page.refresh();
    },
    /**
     * Die offenen Seiten laden still nach (actions.js contentChanged): Stand, "Abspielen", Folgen, die Karten der Reihen an ihrem Platz und was ausblieb. Laedt
     * der Titel noch, fragte er vielleicht, als der Server weg war: dann danach. Auch wenn die Seite dann steht, koennen ihr die Staffeln oder Teile fehlen.
     */
    async refreshContent() {
      refreshCards([el]);
      await loading;
      if (destroyed || leads) return;
      if (!page) return load();
      page.catchUp();
      return page.refresh();
    },
    catchUp: () => page?.catchUp(),
    /** Bei Seerr hat sich etwas geaendert (eine Anfrage): sind noch Staffeln offen? */
    seerrChanged: () => page?.askSeerr(),
    /** Die Wiedergabe waehlt jetzt vielleicht andere Spuren (Einstellungen, Ausgabegeraet) oder laeuft auf einem anderen Geraet: Tags und Informationen nennen es. */
    tracksChanged: () => page?.selectionChanged(),
    destroy() {
      destroyed = true;
      backdrop.deactivate();
      for (const w of Object.values(watches)) w?.disconnect();
      document.removeEventListener('connection-state', onConnection);
    }
  };
}
