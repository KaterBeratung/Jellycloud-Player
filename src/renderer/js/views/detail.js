import { h, icon, $ } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { api, backdropOf, landscapeOf, posterOf, logoOf, isFolder } from '../api.js';
import { state, updateSettings } from '../state.js';
import { fillHeadMeta, infoBlock, lazyImage, logoTitle, onWidthChange, openMenu, pageNames, paintPlayButton, pageStatus, refreshCards, row, showPageStatus, swapImage, toast, toastNotDone, closeMenu } from '../ui.js';
import { tabRow } from '../pager.js';
import { mediaTagRow } from '../tags.js';
import { richText, looksLikeHtml } from '../rich-text.js';
import { setAmbient } from '../ambient.js';
import { endsAt, fmtBitrate, fmtDuration, fmtSize, langName, ticksToSec } from '../utils.js';
import { attachItemMenu, itemStateChanged, playItem } from '../actions.js';
import { navigate } from '../router.js';
import { createTrailer } from '../trailer.js';
import { seerrState } from '../connection.js';
import { editMetadata, identifyItem, deleteItem as deleteItemAdmin } from './admin-item.js';
import { canReportIssue, openIssueDialog } from './issue-dialog.js';
import { pageError } from '../trouble.js';
import { castRow } from './cast-row.js';
import { requestCard } from './request-card.js';

const Media = window.JCMedia;
const Tags = window.JCMediaTags; // Tags der Datei in der Reihenfolge der Detailseite (src/shared/media-tags.js)
const Format = window.JCFormat; // Schreibweisen der Angabenzeilen und von "Abspielen" (src/shared/format.js)
const SeasonChoice = window.JCSeasonChoice; // welche Staffel zuerst (src/shared/season-choice.js)
const DetailFacts = window.JCDetailFacts; // Informationsblock (src/shared/detail-facts.js)
const Links = window.JCExternalLinks; // Links zu IMDb und TMDB (src/shared/external-links.js)
const MovieParts = window.JCMovieParts; // Filme aus mehreren Dateien (src/shared/movie-parts.js)

const Track = Media.trackLabel; // Spurbezeichnung wie TrackLabel der Apple-App ("Englisch · Dolby TrueHD"), nicht der englische Text des Servers

const MANY_SUBS = 8; // ab mehr Untertitelspuren wird die Liste nach Sprache geordnet und gekuerzt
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
  return [...entries, { id: 'more', more: true, label: t('detail.subMore', { n: groups.more.length }), sub: t('detail.subMoreSub', { n: groups.more.reduce((n, g) => n + g.tracks.length, 0) }) }];
}

/** Platzhalter der Detailseite, solange der Titel laedt: Logo, Angabenzeile und Knoepfe mittig wie der Kopf. */
const loadingPlaceholder = () => h('div', { class: 'detail-loading' }, h('div', { class: 'sk sk-title-lg' }), h('div', { class: 'sk sk-line' }), h('div', { class: 'sk sk-line short' }));

/** Eine richtige Staffel (Nummer ueber 0 oder ohne Nummer), keine Extras: so zaehlt die Angabe "3 Staffeln". */
const realSeason = (s) => s.IndexNumber === null || s.IndexNumber === undefined || Number(s.IndexNumber) > 0;
const resumes = (it) => Format.resumeSeconds(it) !== null;

/** Folge: das Logo der Serie ueber dem Titel der Folge (ohne Logo ihr Name), ein Weg zur Seite der Serie (Apple-App seriesLink). */
function seriesLink(item) {
  const name = item.SeriesName ?? '';
  const logo = logoOf(item, 760); // bei einer Folge das Logo der Serie (ParentLogoItemId)
  if (!logo && !name) return null;
  const text = () => h('span', { class: 'detail-series-name' }, name);
  const a = h('a', { class: 'detail-series-link', href: `#/item/${item.SeriesId}`, 'aria-label': t('detail.toSeries', { name }), 'data-action': 'series-logo' });
  if (logo) {
    const img = h('img', { class: 'detail-series-logo', alt: '', src: logo.url, decoding: 'async' });
    img.addEventListener('error', () => img.replaceWith(text()));
    a.append(img);
  } else a.append(text());
  return a;
}

/**
 * Detailseite eines Films, einer Serie oder einer Folge (wie DetailView der Apple-App ab Build 112 auf dem Mac): mittig im unteren Teil des Bildes Logo,
 * Angabenzeile (Genres vorn), die hervorgehobenen Tags (Wiedergabe vorn) und die Knoepfe Abspielen (mit Balken und Restzeit), Gesehen (faehrt zur Kapsel aus)
 * und "…" (Von vorn, Trailer, Version, Ton, Untertitel, Favorit, Problem melden, dazu was die Windows-App weiter anbietet). Darunter Slogan und Handlung,
 * Staffeln und Folgen, Besetzung, Empfohlen (Seerr), Aehnliche Titel, Informationen mit den Links zu IMDb und TMDB.
 */
export function detailView({ id, query }) {
  const el = h('div', { class: 'page detail' });
  const bd = h('div', { class: 'detail-bd' });
  const body = h('div', { class: 'detail-body' });
  el.append(bd, body);
  body.append(loadingPlaceholder());

  let destroyed = false;
  let trailerCtl = null; // Trailer im Hintergrund (trailer.js)
  let page = null; // was die gezeigte Seite weiss (render): fuer Aenderungen am Stand eines Eintrags (itemChanged)
  let headWatch = null; // passt die Angabenzeile neu ein, wenn sich die Breite aendert (render)
  const scroller = () => $('#view');
  const onScroll = () => {
    const y = scroller()?.scrollTop ?? 0;
    if (y < 1400) bd.style.setProperty('--sy', y);
  };
  scroller()?.addEventListener('scroll', onScroll, { passive: true });

  /** Titel nicht geladen: der Fehler fuer die ganze Seite; "Erneut versuchen" zeigt wieder den Platzhalter und laedt neu. */
  const failed = (e) => {
    body.replaceChildren();
    showPageStatus(el, pageStatus({ kind: 'failed', text: pageError(e, 'Detailseite'), retry: () => {
      showPageStatus(el, null);
      body.replaceChildren(loadingPlaceholder());
      return load();
    } }));
  };

  async function load() {
    let item;
    try {
      item = await api.getItem(id);
    } catch (e) {
      if (destroyed) return;
      failed(e);
      if (e.status === 401) document.dispatchEvent(new CustomEvent('session-expired'));
      return;
    }
    if (destroyed) return;
    if (item.Type === 'Season') return location.replace(`#/item/${item.SeriesId}?season=${item.Id}`);
    if (isFolder(item)) return location.replace(`#/library/${item.Id}`);
    try {
      await render(item);
    } catch (e) {
      if (!destroyed) failed(e);
    }
  }

  async function render(item) {
    const isSeries = item.Type === 'Series';
    const isEpisode = item.Type === 'Episode';
    const sources = item.MediaSources ?? [];
    const sel = { source: 0, audio: undefined, sub: undefined };
    const cur = () => sources[sel.source] ?? null;
    // Vorauswahl wie im Player: Sprach-Einstellungen, sonst Server-Vorgabe (gleiche Funktion)
    const picks = () => Media.pickStreams(cur(), state.settings.player, getLocale(), state.audioOut?.outChannels);

    // Hintergrund
    const bdImg = backdropOf(item, 1920);
    bd.replaceChildren(lazyImage(bdImg, { cls: 'detail-bd-img', eager: true }), h('div', { class: 'detail-bd-shade' }));
    // Trailer: nach kurzer Verzoegerung ueber dem Hintergrundbild (Einstellungen: Wiedergabe > Trailer)
    trailerCtl?.destroy();
    trailerCtl = null;
    const trailerId = Media.trailerVideoId(item);
    const tr = state.settings.trailer ?? {};
    if (tr.autoplay && trailerId && !isEpisode) trailerCtl = createTrailer({ host: bd, videoId: trailerId, muted: tr.muted !== false, delaySec: tr.delaySec, quality: tr.quality, focusSec: tr.focusSec, focusStyle: tr.focusStyle, volume: tr.volume, onVolume: (v) => updateSettings({ trailer: { volume: v } }).catch(() => {}) });
    setAmbient(el, bdImg?.hash ?? posterOf(item, 560)?.hash); // Hintergrundton der Seite (ambient.js)

    // Serien: naechste Folge und Staffeln zugleich (vorher nacheinander, und die Staffeln wurden zweimal geholt). Die Staffel beim Oeffnen: die gewaehlte
    // (Karte einer Staffel), sonst die der naechsten Folge, sonst die erste richtige, nicht die Extras (SeasonChoice wie die Apple-App)
    let nextUp = null;
    let seasons = [];
    let season = null;
    let seasonEpisodes = null;
    if (isSeries) {
      [nextUp, seasons] = await Promise.all([api.getNextUp(1, item.Id).then((r) => r[0] ?? null, () => null), api.getSeasons(item.Id).catch(() => [])]);
      if (destroyed) return;
      season = seasons.find((s) => s.Id === query?.get('season')) ?? SeasonChoice.initial(seasons, nextUp);
      if (!nextUp && season) {
        seasonEpisodes = await api.getEpisodes(item.Id, season.Id).catch(() => null);
        if (destroyed) return;
      }
    }
    // Film aus mehreren Dateien (Apple-App 109.7): die weiteren Teile kommen, bevor die Seite steht, so sind Laufzeit, "Teil" im Menue und "Von vorn" vom
    // ersten Bild an richtig. Gewaehlt ist der Teil, in dem es weitergeht (partChoice null); nach dem Player baut sich die Seite neu und es gilt wieder dieser.
    const movieParts = MovieParts.hasParts(item) ? MovieParts.create(item, await api.getAdditionalParts(item.Id).catch(() => [])) : null;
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
      const link = seriesLink(item);
      if (link) info.append(link);
    }
    info.append(isEpisode ? h('h1', { class: 'detail-title episode' }, item.Name) : logoTitle(item));

    // Angabenzeile (HeadMetaLine der Apple-App): vorn bis zu drei Genres, dann Jahr, Freigabe, Laufzeit, Staffeln, Bewertung und was die Windows-App weiter
    // nennt (Stand der Serie, Kritiken, Endet um). Sie bleibt einzeilig: passen nicht alle Genres, nennt sie eins weniger, zuletzt keins; erst dann bricht sie
    // um. Eine Folge nennt vorn den Namen ihrer Serie als Weg zu ihr; passt die Zeile nicht, steht er darueber.
    const meta = h('div', { class: 'detail-meta' });
    const seasonText = isSeries ? Format.seasonCount(seasons.filter(realSeason).length, getLocale()) : '';
    const metaBits = () => {
      const parts = [];
      const span = (text, attrs = null) => h('span', attrs, text);
      if (isEpisode && Format.episodeNumbers(item)) parts.push(span(Format.episodeNumbers(item)));
      if (item.ProductionYear) parts.push(span(String(item.ProductionYear)));
      if (item.OfficialRating) parts.push(span(item.OfficialRating, { class: 'rating-box' }));
      // Laufzeit: bei einem Film aus mehreren Dateien die aller Teile (fehlt sie fuer einen, die des ersten wie bei der Apple-App)
      const runSec = movieParts?.totalSeconds ?? (item.RunTimeTicks ? ticksToSec(item.RunTimeTicks) : 0);
      if (runSec) parts.push(span(fmtDuration(runSec)));
      if (seasonText) parts.push(span(seasonText));
      if (isSeries && item.Status) parts.push(span(item.Status === 'Continuing' ? t('detail.continuing') : t('detail.ended')));
      if (Format.score(item.CommunityRating)) parts.push(h('span', { class: 'score' }, icon('star', 14), Format.score(item.CommunityRating)));
      if (item.CriticRating) parts.push(h('span', { class: 'score critic', title: t('detail.critic') }, `${Math.round(item.CriticRating)}%`));
      // Endet um: ab dem Teil, den "Abspielen" startet, bis zum Ende des Films
      const left = movieParts ? movieParts.remainingFrom(partIndex()) : item.RunTimeTicks ? ticksToSec(item.RunTimeTicks - (resumes(item) ? item.UserData.PlaybackPositionTicks : 0)) : null;
      if (left && !isSeries) parts.push(span(t('detail.endsAt', { time: endsAt(left) }), { class: 'muted' }));
      return parts;
    };
    const seriesName = isEpisode && item.SeriesId && item.SeriesName ? h('a', { class: 'meta-series', href: `#/item/${item.SeriesId}`, 'data-action': 'series-name', 'aria-label': t('detail.toSeries', { name: item.SeriesName }) }, item.SeriesName) : null;
    const paintMeta = () => fillHeadMeta(meta, { lead: seriesName, genres: isEpisode ? [] : item.Genres ?? [], bits: metaBits(), most: HEAD_GENRES });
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
      return { mediaSourceId: s.Id, audioIndex: sel.audio ?? p.audioIndex ?? undefined, subtitleIndex: sel.sub ?? p.subtitleIndex ?? undefined };
    };
    const refreshOutlook = () => {
      if (isSeries) return; // eine Serie hat keine Datei
      if (typeof window.jc.playbackOutlook !== 'function') {
        outlook.failed = true;
        return;
      }
      const req = { itemId: item.Id, ...selection() };
      const key = JSON.stringify(req);
      if (key === outlook.key) return;
      Object.assign(outlook, { key, method: null, pending: true, failed: false });
      window.jc
        .playbackOutlook(req)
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
      const playback = outlook.method ?? (outlook.pending ? 'DirectStream' : undefined); // Platzhalter in der breitesten Fassung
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
      const groups = DetailFacts.informationGroups(item, { source: cur(), playback: { method: outlook.method, failed: outlook.failed }, parts: movieParts, lang: getLocale() });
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
      const s = cur();
      // Ein spaeterer Teil ist ein eigener Eintrag mit eigenen Spuren: Fassung, Ton und Untertitel der Seite gehoeren zum ersten
      const own = isSeries || start.Id !== item.Id;
      playItem({
        itemId: start.Id,
        mediaSourceId: !own && s ? s.Id : undefined,
        audioIndex: !own ? sel.audio : undefined,
        subtitleIndex: !own ? sel.sub : undefined,
        resume: !fromStart,
        startTicks: fromStart ? 0 : undefined,
        ...(movieParts ? { partsOf: item.Id } : {})
      });
    };
    // Abspielen als Glas-Kapsel (Apple-App Build 112) mit Folge, Balken und Restzeit (paintPlayButton)
    // data-tv-autofocus: der Hauptknopf der Seite bekommt in der TV-Ansicht den ersten Fokus (er ist eine Glas-Kapsel, kein .btn.primary)
    const playBtn = h('button', { class: 'btn glass lg detail-play', type: 'button', 'data-action': 'play', 'data-tv-autofocus': '', onclick: () => startPlay(false) });
    const paintPlay = () => paintPlayButton(playBtn, target, item);

    // Gesehen: der runde Knopf faehrt zur Kapsel "✓ Gesehen" aus (Apple-App Build 112); ungesehen bleibt er rund
    const playedBtn = h('button', { class: 'btn glass played-btn', type: 'button', 'data-action': 'played' }, h('span', { class: 'played-ico' }), h('span', { class: 'played-label' }, t('detail.watchedTag')));
    const paintPlayed = () => {
      const played = !!item.UserData?.Played;
      const label = played ? t('action.markUnwatched') : t('action.markWatched');
      playedBtn.classList.toggle('on', played);
      playedBtn.title = label;
      playedBtn.setAttribute('aria-label', label);
      playedBtn.setAttribute('aria-pressed', String(played));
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
    };
    /**
     * Gesehen und Favorit wechseln sofort (wie die Apple-App); nimmt der Server es nicht an, steht der alte Stand wieder da und ein Hinweis sagt es. Ein zweiter
     * Klick waehrend der Antwort zaehlt nicht. Danach zeigen alle Seiten den neuen Stand (auch die im Speicher: Startseite, Mediathek).
     */
    const saving = { played: false, favorite: false };
    const setPlayed = async () => {
      if (saving.played) return;
      saving.played = true;
      const before = item.UserData ?? {};
      const next = !before.Played;
      item.UserData = { ...before, Played: next, PlaybackPositionTicks: 0, PlayedPercentage: 0 };
      repaintState();
      pop(playedBtn);
      try {
        await api.setPlayed(item.Id, next);
        if (!destroyed) itemStateChanged(item.Id);
      } catch (e) {
        item.UserData = before;
        if (!destroyed) repaintState();
        toastNotDone(t('toast.playedNotSaved'), e);
      } finally {
        saving.played = false;
      }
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
        if (!destroyed) itemStateChanged(item.Id);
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
    const audioStreams = () => (cur()?.MediaStreams ?? []).filter((s) => s.Type === 'Audio');
    const subStreams = () => (cur()?.MediaStreams ?? []).filter((s) => s.Type === 'Subtitle');
    const audioIndex = () => sel.audio ?? picks().audioIndex;
    const subIndex = () => sel.sub ?? picks().subtitleIndex;
    const subOff = (i) => i === undefined || i === null || i < 0;
    const menuOpts = { align: 'right', minWidth: 280, maxHeight: 640, columns: false };
    const selectionChanged = () => {
      paintBadges();
      paintInfo();
    };
    const selectorEntries = () => {
      if (isSeries || !sources.length) return [];
      const out = [];
      // Film aus mehreren Dateien: welcher Teil "Abspielen" startet ("1 von 2", Apple-App 109.7). Fassung, Ton und Untertitel gehoeren zum ersten Teil; ist ein
      // spaeterer gewaehlt, waehlt der Player dort nach den Einstellungen, die Eintraege haetten keine Wirkung und stehen nicht da
      if (movieParts) out.push({ id: 'part', next: true, icon: 'parts', label: t('detail.part'), sub: t('detail.partOf', { n: partIndex() + 1, count: movieParts.count }) });
      if (partIndex() > 0) return out;
      if (sources.length > 1) out.push({ id: 'version', next: true, icon: 'layers', label: t('detail.version'), sub: cur()?.Name || `${t('detail.version')} ${sel.source + 1}` });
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
        [{ id: 'favorite', icon: fav ? 'heart-fill' : 'heart', label: fav ? t('action.unfavorite') : t('action.favorite') }, ...(canReportIssue(item) ? [{ id: 'issue', icon: 'warning', label: t('issue.title') }] : [])],
        // Alle Eintraege mit Symbol: ohne staende an seiner Stelle der leere Kreis einer Auswahl (openMenu)
        [
          ...(trailerCtl?.isPlaying() ? [{ id: 'hideTrailer', icon: 'x', label: t('trailer.hide') }] : []),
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
        sources.map((s, i) => {
          const m = Media.describeMedia(s);
          return { id: i, label: s.Name || `${t('detail.version')} ${i + 1}`, sub: [m.resolution, m.hdrLabel, m.videoCodec, fmtSize(s.Size)].filter(Boolean).join(' · '), selected: i === sel.source };
        }),
        (e) => {
          sel.source = e.id;
          sel.audio = undefined;
          sel.sub = undefined;
          selectionChanged();
        }
      );
    const openAudio = () =>
      openSub(
        t('detail.audio'),
        // Sprache vorn, darunter Format, Kanaele, Besonderheiten und Datenrate
        audioStreams().map((s, _, all) => ({ id: s.Index, label: Track.name(s, t('detail.audio'), all, getLocale()), sub: [...Track.details(s, getLocale()), s.BitRate && fmtBitrate(s.BitRate)].filter(Boolean).join(' · '), selected: s.Index === audioIndex() })),
        (e) => {
          sel.audio = e.id;
          selectionChanged();
        }
      );
    // Wenige Spuren: eine einfache Liste. Viele: nach Sprache geordnet, nur die bevorzugten Sprachen (und die gewaehlte Spur) gleich zu sehen, der Rest hinter "Weitere Sprachen".
    const openSubtitles = (expanded = false) => {
      const curSub = subIndex();
      const streams = subStreams();
      const off = { id: -1, label: t('detail.off'), selected: subOff(curSub) };
      const entries =
        streams.length <= MANY_SUBS
          ? [off, ...streams.map((s) => ({ id: s.Index, label: Track.name(s, t('detail.subtitles'), streams, getLocale()), sub: Track.details(s, getLocale()).join(' · '), selected: s.Index === curSub }))]
          : groupedSubtitleEntries(streams, curSub, off, expanded);
      openSub(t('detail.subtitles'), entries, (e) => {
        if (e.more) return openSubtitles(true);
        sel.sub = e.id;
        selectionChanged();
      });
    };
    const refreshMeta = async (replaceAll) => {
      try {
        await api.refreshItem(item.Id, { replaceAll });
        toast(t('toast.metaRefreshing'), { symbol: 'refresh' });
        // Der Server arbeitet im Hintergrund: nach kurzer Zeit die Seite neu laden (bei grossen Serien bleibt "Neu laden")
        setTimeout(() => !destroyed && load(), 3500);
      } catch (e) {
        toast(e.status === 403 ? t('toast.metaForbidden') : e.message, { type: 'error' });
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
      else if (e.id === 'issue') openIssueDialog(item);
      else if (e.id === 'hideTrailer') {
        trailerCtl?.destroy();
        trailerCtl = null;
      } else if (e.id === 'reload') document.dispatchEvent(new CustomEvent('reload-data'));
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
    trailerCtl?.mountControls(actions); // Ton und Ausblenden des Trailers: am Ende der Reihe, erst sichtbar, wenn der Trailer laeuft
    paintPlay();
    paintPlayed();
    info.append(actions);

    // ----- Slogan und Handlung unter dem Kopf (Apple-App 112.33: der Slogan ueber der Handlung; die Genres nennt die Angabenzeile und der Block Informationen) -----
    const overviewCol = h('section', { class: 'detail-overview' });
    const hideSpoiler = isEpisode && state.settings.general.spoilerProtection && !item.UserData?.Played && !(item.UserData?.PlaybackPositionTicks > 0);
    if (item.Taglines?.[0] && !isEpisode) overviewCol.append(h('p', { class: 'tagline' }, item.Taglines[0]));
    if (item.Overview) {
      // Handlung mit HTML formatiert (Absaetze, Listen, fett, kursiv, Links; rich-text.js), sonst wie bisher als Text
      const rich = !hideSpoiler && looksLikeHtml(item.Overview);
      const p = h(rich ? 'div' : 'p', { class: `overview clamp${rich ? ' rich' : ''}` }, hideSpoiler ? t('detail.spoilerHidden') : richText(item.Overview));
      const more = h('button', { class: 'link-btn', type: 'button', hidden: true }, t('action.more'));
      more.addEventListener('click', () => {
        const open = p.classList.toggle('clamp');
        more.textContent = open ? t('action.more') : t('action.less');
      });
      overviewCol.append(p, more);
      requestAnimationFrame(() => {
        if (p.scrollHeight > p.clientHeight + 2) more.hidden = false;
      });
    }

    const head = h('section', { class: 'detail-head' }, info);
    body.replaceChildren(head, ...(overviewCol.childElementCount ? [overviewCol] : []));
    // Die Angabenzeile passt sich ein, sobald sie steht und wenn sich die Breite aendert (Fenster, Seitenleiste)
    headWatch?.disconnect();
    headWatch = onWidthChange(info, paintMeta);

    // ----- Serien: Staffeln & Folgen / Folge: die Folgen ihrer Staffel -----
    let seasonCtl = null;
    if (isSeries) {
      if (season) {
        // Ohne naechste Folge startet "Abspielen" die erste Folge der gezeigten Staffel (auch nach dem Wechsel der Staffel)
        seasonCtl = seasonSection(item, seasons, season.Id, null, {
          preloaded: seasonEpisodes,
          onEpisodes: (eps) => {
            if (nextUp) return;
            target = eps[0] ?? null;
            paintPlay();
          }
        });
        body.append(seasonCtl.el);
      }
    } else if (isEpisode && item.SeasonId) {
      seasonCtl = seasonSection({ Id: item.SeriesId }, [], item.SeasonId, item.Id, { singleName: item.SeasonName });
      body.append(seasonCtl.el);
    }

    // ----- Besetzung: Schauspiel, Regie und Gastrollen; jede Person fuehrt auf ihre Seite (views/person.js, wie auf der Seite eines Seerr-Titels) -----
    const cast = castRow(window.JCPerson.libraryCast(item.People ?? []));
    if (cast) body.append(cast);

    // ----- Empfohlen (Seerr, Apple-App Build 113) und Aehnliche Titel: feste Plaetze vor den Informationen, damit die Reihen nicht die Reihenfolge tauschen,
    // je nachdem welche zuerst ankommt. Eine Karte von Seerr oeffnet die Detailseite, wenn der Titel in der Mediathek liegt, sonst seine Seite bei Seerr. -----
    const recommendedHost = h('div', { class: 'detail-related' });
    const similarHost = h('div', { class: 'detail-related' });
    body.append(recommendedHost, similarHost, infoHost);
    paintInfo();
    const tmdbId = Number(Links.providerId(item, 'tmdb'));
    if ((item.Type === 'Movie' || isSeries) && Number.isInteger(tmdbId) && tmdbId > 0 && state.seerr && seerrState() === 'connected') {
      window.jc
        .seerrRelated({ mediaType: isSeries ? 'tv' : 'movie', tmdbId, kind: 'recommendations' })
        .then((list) => {
          if (destroyed || !list?.length || !recommendedHost.isConnected) return;
          recommendedHost.replaceChildren(row(t('seerr.page.recommended'), list, { render: (r, i) => requestCard(r, i) }));
        })
        .catch(() => {});
    }
    if (!isEpisode) {
      api.getSimilar(item.Id, 14).then((items) => {
        if (destroyed || !items.length || !similarHost.isConnected) return;
        similarHost.replaceChildren(row(t('detail.similar'), items, { onPlay: (it) => playItem({ itemId: it.Id, resume: true }) }));
      });
    }

    /**
     * Der Stand hat sich geaendert (Kontextmenue einer Folge, Gesehen oder Favorit hier oder auf einer anderen Seite): Eintrag und naechste Folge neu vom
     * Server, dann Gesehen, Tags, Angaben, "Abspielen" und die Folgen der gezeigten Staffel, ohne die Seite neu aufzubauen (der Trailer laeuft weiter).
     * Waehrend eine Aenderung hier noch gespeichert wird, gilt der gezeigte Stand.
     */
    /**
     * Der Server zeigt den Titel anders (Apple 118.1: getauschtes Bild oder Logo, neuer Name, andere Angaben): Hintergrund, Logo bzw. Titel und Angabenzeile
     * an ihrem Platz, das neue Bild blendet ueber dem alten ein (swapImage). Bis 1.2.85 blieb der Kopf beim stillen Nachladen, wie er war.
     */
    const repaintFace = (fresh) => {
      for (const k of Media.FACE_FIELDS) item[k] = fresh[k];
      const img = backdropOf(item, 1920);
      const old = [...bd.querySelectorAll(':scope > .detail-bd-img')].at(-1);
      if (old) swapImage(old, lazyImage(img, { cls: 'detail-bd-img', eager: true }));
      setAmbient(el, img?.hash ?? posterOf(item, 560)?.hash);
      info.querySelector(':scope > :is(.detail-logo, .detail-title)')?.replaceWith(isEpisode ? h('h1', { class: 'detail-title episode' }, item.Name) : logoTitle(item));
      const link = isEpisode ? info.querySelector(':scope > .detail-series-link') : null;
      const nextLink = link ? seriesLink(item) : null;
      if (link && nextLink) link.replaceWith(nextLink);
      paintMeta();
    };

    let stateSeq = 0;
    const refreshState = async () => {
      const mine = ++stateSeq;
      const [fresh, next] = await Promise.all([api.getItem(item.Id).catch(() => null), isSeries ? api.getNextUp(1, item.Id).then((r) => r[0] ?? null, () => undefined) : undefined]);
      if (destroyed || mine !== stateSeq) return;
      if (fresh && Media.faceKey(fresh) !== Media.faceKey(item)) repaintFace(fresh);
      if (fresh && !saving.played && !saving.favorite) item.UserData = fresh.UserData;
      if (isSeries && next !== undefined) nextUp = next;
      if (isSeries && nextUp) target = nextUp;
      repaintState();
      seasonCtl?.reload(); // ohne naechste Folge bestimmt danach die erste Folge der Staffel "Abspielen" (onEpisodes)
    };
    page = { concerns: (changed) => changed === item.Id || changed === target?.Id || !!seasonCtl?.has(changed), refresh: refreshState };
  }

  /**
   * Staffel-Reiter und Folgenliste. preloaded: die Folgen der ersten Staffel, schon geholt; onEpisodes(folgen): nach jedem Laden einer Staffel.
   * reload(): die gezeigte Staffel still neu (ohne Platzhalter und ohne Einblenden, der Fokus bleibt auf seiner Folge); has(id): steht diese Folge in der Liste?
   * Wechsel der Staffel (Apple 115.5): die Folgen der vorigen blenden aus und nehmen nichts mehr an, bis die neuen da sind; solange steht oben ein Kreisel, die
   * Liste behaelt ihre Hoehe, die Seite springt nicht und rollt nicht zurueck. Dann erscheinen alle neuen gemeinsam. Nur die Antwort zur gewaehlten Staffel zaehlt.
   * Kommen die Folgen nicht, steht "Folgen nicht geladen" mit dem Grund und "Erneut versuchen" da, nicht "keine Folgen" (R115-15); scheitert nur das stille
   * Neuladen der gezeigten Staffel, bleiben ihre Folgen. Eine leere Staffel sagt es ("Keine Folgen in dieser Staffel.").
   */
  function seasonSection(series, seasons, seasonId, currentId, { singleName = '', preloaded = null, onEpisodes = null } = {}) {
    const sec = h('section', { class: 'seasons' });
    const tabs = h('div', { class: 'season-tabs' });
    const strip = seasons.length ? tabRow(tabs, pageNames()) : null; // mehr Staffeln als Platz: Pfeile, die gewaehlte steht immer im Bild
    const list = h('div', { class: 'episodes swappable' });
    const swapMark = h('div', { class: 'season-swap', 'aria-hidden': 'true' }, h('span', { class: 'spinner' }));
    let active = seasonId;
    let token = 0;
    let shown = [];
    let shownFor = null; // Staffel, deren Folgen (oder deren Grund, warum sie fehlen) gerade dastehen
    let failed = false;

    const swapping = (on) => {
      list.classList.toggle('swapping', on);
      list.inert = on;
      sec.classList.toggle('season-swapping', on);
    };

    async function showSeason(sid, { quiet = false, given = null, retry = false } = {}) {
      const chosen = sid !== active;
      active = sid;
      tabs.querySelectorAll('.tab').forEach((b) => b.classList.toggle('on', b.dataset.id === sid));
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
        if (error.status === 401) return void document.dispatchEvent(new CustomEvent('session-expired')); // die Anmeldung kommt, kein Grund in der Liste
        // Dieselbe Staffel steht schon da (stilles Neuladen nach einer Aenderung): ihre Folgen bleiben, wie sie sind
        if (shownFor === sid && !failed && shown.length) return;
        swapping(false);
        shown = [];
        shownFor = sid;
        failed = true;
        list.replaceChildren(pageStatus({ kind: 'failed', title: t('detail.episodesFailed'), text: pageError(error, 'Staffel'), inline: true, retry: () => showSeason(sid, { retry: true }) }));
        return;
      }
      const focusedId = list.contains(document.activeElement) ? document.activeElement.closest('.ep')?.dataset.id : null;
      swapping(false);
      shown = eps;
      shownFor = sid;
      failed = false;
      if (eps.length) list.replaceChildren(...eps.map((ep) => episodeRow(ep, ep.Id === currentId, quiet || back)));
      else list.replaceChildren(h('p', { class: 'eps-empty' }, t('detail.noEpisodes')));
      if (focusedId) list.querySelector(`.ep[data-id="${CSS.escape(focusedId)}"]`)?.focus({ preventScroll: true });
      onEpisodes?.(eps);
      // Die Seite einer Folge beginnt oben beim Kopf mit "Abspielen" (DetailView der Apple-App); bis 1.2.46 sprang sie zur Folge in der Liste darunter.
      // Dort ist die Folge hervorgehoben (.current).
    }

    if (seasons.length) {
      for (const s of seasons) {
        // Die gewaehlte Staffel noch einmal: bleibt, wie sie ist (laeuft sie noch, laeuft sie weiter; gescheitert: "Erneut versuchen" in der Liste)
        const b = h('button', { class: 'tab', type: 'button', 'data-id': s.Id, onclick: () => s.Id !== active && showSeason(s.Id) }, s.Name);
        tabs.append(b);
      }
      sec.append(strip.el);
    } else {
      sec.append(h('div', { class: 'row-head' }, h('h2', null, singleName || t('detail.episodes'))));
    }
    sec.append(h('div', { class: 'episodes-host' }, list, swapMark));
    showSeason(active, { given: preloaded });
    return { el: sec, reload: () => showSeason(active, { quiet: true }), has: (epId) => shown.some((ep) => ep.Id === epId) };
  }

  /** Eine Folge. Alle einer Staffel steigen gemeinsam ein, ohne Versatz (Apple pageArrival(1) seit 115.5; settled: ohne Einsteigen). */
  function episodeRow(ep, isCurrent, settled = false) {
    const img = landscapeOf(ep, 520);
    const watched = !!ep.UserData?.Played || ep.UserData?.PlaybackPositionTicks > 0;
    const spoiler = state.settings.general.spoilerProtection && !watched;
    const thumb = h('div', { class: `ep-thumb${spoiler ? ' spoiler' : ''}` }, lazyImage(img, {}));
    const u = ep.UserData ?? {};
    if (u.Played) thumb.append(h('span', { class: 'corner played' }, icon('check', 14)));
    const prog = u.PlayedPercentage > 0 && u.PlayedPercentage < 100 ? u.PlayedPercentage : u.PlaybackPositionTicks && ep.RunTimeTicks ? (u.PlaybackPositionTicks / ep.RunTimeTicks) * 100 : 0;
    if (prog > 0) {
      const bar = h('div', { class: 'progress' }, h('i'));
      bar.firstChild.style.width = `${Math.min(99, prog)}%`;
      thumb.append(bar);
    }
    thumb.append(h('span', { class: 'play-fab' }, icon('play', 20)));
    const a = h(
      'article',
      { class: `ep${isCurrent ? ' current' : ''}${settled ? ' settled' : ''}`, tabindex: '0', 'data-id': ep.Id },
      thumb,
      h(
        'div',
        { class: 'ep-info' },
        h('div', { class: 'ep-head' }, h('span', { class: 'ep-no' }, ep.IndexNumber != null ? String(ep.IndexNumber) : ''), h('a', { class: 'ep-title', href: `#/item/${ep.Id}` }, ep.Name), h('span', { class: 'ep-rt' }, ep.RunTimeTicks ? fmtDuration(ticksToSec(ep.RunTimeTicks)) : '')),
        ep.Overview ? h('p', { class: 'ep-ov' }, spoiler ? t('detail.spoilerHidden') : richText(ep.Overview, { compact: true })) : null
      )
    );
    thumb.addEventListener('click', () => playItem({ itemId: ep.Id, resume: true }));
    a.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && e.target === a) playItem({ itemId: ep.Id, resume: true });
    });
    attachItemMenu(a, () => ep, { anchor: thumb }); // Kontextmenue wie auf den Karten (Apple: EpisodeRow mit itemActions)
    return a;
  }

  load();

  return {
    el,
    /** Der Stand eines Eintrags hat sich geaendert (actions.js itemStateChanged): Aehnliche an ihrem Platz, die Seite selbst, wenn es sie betrifft. */
    itemChanged(changed, related = []) {
      if (destroyed) return;
      for (const id of [changed, ...related]) refreshCards(id, [el]);
      if (page && [changed, ...related].some(page.concerns)) page.refresh();
    },
    /** Die offenen Seiten laden still nach (actions.js contentChanged): Stand, "Abspielen" und Folgen an ihrem Platz. */
    refreshContent() {
      if (!destroyed) page?.refresh();
    },
    destroy() {
      destroyed = true;
      trailerCtl?.destroy();
      headWatch?.disconnect();
      closeMenu();
      scroller()?.removeEventListener('scroll', onScroll);
    }
  };
}

export { navigate };
