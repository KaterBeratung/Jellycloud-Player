// Reihen der Startseite aus Seerr (wie die Apple-App, Build 94): "Meine Anfragen" (die juengsten eigenen Anfragen mit ihrem Stand als Tag), "Merkliste" (die
// juengsten gemerkten Titel), "Filme im Trend" und "Entdecken" (beliebte Filme und Serien gemischt, seit 1.2.85; dazu beliebte und kommende Filme und Serien je
// fuer sich; der Titel der beliebten fuehrt zur ganzen Liste mit Genre-Wahl, discover.js). Alle nur mit verbundenem Seerr und nur mit Titeln: bei einem Ausfall,
// einer abgelaufenen Anmeldung oder einer leeren Liste gibt es keine Reihe und keinen Hinweis (Entscheidung E8). Die Startseite wartet nicht darauf.
import { t, getLocale } from '../i18n.js';
import { row } from '../ui.js';
import { seerrSession } from '../connection.js';
import { loadMedia } from '../seerr-media.js';
import { requestCard, seerrPoster } from './request-card.js';

const HomeRows = window.JCHomeRows;
const Tags = window.JCMediaTags;

/**
 * Was die Reihen geladen haben, je Sitzung bei Seerr und hoechstens TTL_MS alt (die Startseite laedt oft neu, etwa nach jedem Film). Gemerkt wird das laufende
 * Versprechen: fragt die Startseite waehrenddessen noch einmal, gilt dieselbe Antwort; ein Fehlschlag wird nicht gemerkt, auch keine Liste, der etwas fehlt
 * (whole). Nach einer Anfrage, einem Merken oder einem Wechsel von Seerr ist alles weg ('seerr-changed').
 */
const TTL_MS = 5 * 60 * 1000;
const memo = new Map(); // Kennung -> { key, at, list: Promise }
document.addEventListener('seerr-changed', () => memo.clear());
function remembered(id, load, whole = () => true) {
  const key = seerrSession();
  const m = memo.get(id);
  if (m && m.key === key && Date.now() - m.at < TTL_MS) return m.list;
  const entry = { key, at: Date.now(), list: load() };
  memo.set(id, entry);
  const forget = () => memo.get(id) === entry && memo.delete(id);
  entry.list.then((list) => whole(list) || forget(), forget);
  return entry.list;
}

/** Die juengsten eigenen Anfragen mit Titel und Plakat; ein Titel, den Seerr nicht mehr kennt (null) oder der gerade nicht kam (undefined), bleibt ohne Bild. */
async function loadMyRequests() {
  const page = await window.jc.seerrRequests({ scope: 'mine', skip: 0, take: HomeRows.MY_REQUESTS_LIMIT });
  const list = (page?.requests ?? []).slice(0, HomeRows.MY_REQUESTS_LIMIT);
  return Promise.all(list.map(async (req) => ({ req, media: await loadMedia(req).catch(() => undefined) })));
}

/** Plakat einer eigenen Anfrage: der Stand als Tag (wie im Reiter Anfragen), Titel und Jahr. */
function requestPoster({ req, media }, index) {
  const { el, showTag } = seerrPoster({
    mediaType: req.mediaType,
    tmdbId: req.tmdbId,
    title: media?.title || t(`seerr.${req.mediaType}`),
    detail: [media?.year, t(`seerr.${req.mediaType}`)].filter(Boolean).join(' · '),
    posterPath: media?.posterPath,
    known: () => media && { ...media, status: req.mediaStatus }
  }, index);
  el.classList.add('my-request');
  showTag(Tags.seerrRequest(req, getLocale()));
  return el;
}

/** Erste Seite einer Entdecken-Liste (HomeRows.DISCOVER). */
const loadDiscover = (id) => window.jc.seerrDiscover({ path: HomeRows.DISCOVER[id].path, page: 1 }).then((p) => p.titles.slice(0, HomeRows.DISCOVER_LIMIT));

const halves = new Map(); // Kennung -> { key, list }: was "Entdecken" von einer Liste zuletzt bekam
/** Eine Haelfte von "Entdecken"; antwortet Seerr nicht, die von vorhin, solange die Sitzung dieselbe ist. */
async function loadHalf(id) {
  const key = seerrSession();
  try {
    const list = await remembered(id, () => loadDiscover(id));
    halves.set(id, { key, list });
    return list;
  } catch (e) {
    const last = halves.get(id);
    if (last?.key !== key) throw e;
    return last.list;
  }
}

/**
 * "Entdecken" (Apple 116.14): beliebte Filme und Serien im Wechsel, aus denselben gemerkten Listen wie ihre Reihen (stehen die auch da, fragt die Seite
 * Seerr je Liste nur einmal; die Mischung selbst wird nicht gemerkt, sonst fehlte eine ausgebliebene Haelfte so lange wie sie). Fehlt eine Liste, steht die
 * Reihe mit der anderen; fehlen beide, gibt es keine Reihe.
 */
async function loadMixed() {
  const [movies, series] = await Promise.allSettled(['seerrPopularMovies', 'seerrPopularSeries'].map(loadHalf));
  if (movies.status === 'rejected' && series.status === 'rejected') throw movies.reason;
  return HomeRows.interleave(movies.value ?? [], series.value ?? []);
}

/** Titel, Laden (whole: ist die Liste vollstaendig?) und Karten je Reihe. */
const ROWS = {
  [HomeRows.MY_REQUESTS]: { title: () => t('home.myRequests'), load: loadMyRequests, whole: (list) => list.every((r) => r.media !== undefined), render: requestPoster, href: '#/requests' },
  [HomeRows.WATCHLIST]: { title: () => t('home.seerrWatchlist'), load: () => window.jc.seerrWatchlist() },
  trending: { title: () => t('home.trending'), sub: () => t('home.trendingSub'), load: () => window.jc.seerrTrending(), cls: 'trend-row' },
  [HomeRows.DISCOVER_MIXED]: { title: () => t('home.seerrDiscover'), load: loadMixed },
  ...Object.fromEntries(
    Object.entries(HomeRows.DISCOVER).map(([id, d]) => [id, { title: () => t(`home.${id}`), load: () => loadDiscover(id), href: d.browse ? `#/discover/${d.mediaType}` : null }])
  )
};

export const SEERR_HOME_ROWS = Object.keys(ROWS);

/** Was eine Reihe zeigt, fuer TTL_MS gemerkt ("Entdecken": seine Listen, loadMixed). */
export const loadSeerrRow = (id) => (id === HomeRows.DISCOVER_MIXED ? loadMixed() : remembered(id, ROWS[id].load, ROWS[id].whole));

/** Die Reihe zu diesen Titeln. */
export function buildSeerrRow(id, list) {
  const { title, sub, render = (r, i) => requestCard(r, i), href = null, cls = '' } = ROWS[id];
  const el = row(title(), list, { render, href, sub: sub?.() ?? '' });
  el.classList.add('seerr-row', ...(cls ? [cls] : []));
  return el;
}
