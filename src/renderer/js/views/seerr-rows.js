// Reihen der Startseite aus Seerr (wie die Apple-App, Build 94): "Meine Anfragen" (die juengsten eigenen Anfragen mit ihrem Stand als Tag), "Merkliste" (die
// juengsten gemerkten Titel), "Filme im Trend" und "Entdecken" (beliebte Filme und Serien gemischt, seit 1.2.85; dazu beliebte und kommende Filme und Serien je
// fuer sich; der Titel der beliebten fuehrt zur ganzen Liste mit Genre-Wahl, discover.js). Alle nur mit eingerichtetem Seerr und nur mit Titeln: bei einer
// abgelaufenen Anmeldung oder einer leeren Liste gibt es keine Reihe und keinen Hinweis (Entscheidung E8), bei einem Ausfall steht nur, was schon da war.
// Die Startseite wartet nicht darauf.
import { t, getLocale } from '../i18n.js';
import { seerrApi } from '../api.js';
import { row } from '../ui.js';
import { savedAccount, seerrSession } from '../connection.js';
import { knownMedia, loadMedia, mediaKey } from '../seerr-media.js';
import { store } from '../utils.js';
import { requestCard, seerrPoster } from './request-card.js';

const HomeRows = window.JCHomeRows;
const Tags = window.JCMediaTags;
const { digest } = window.JCServerAddresses;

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

/**
 * "Meine Anfragen" ueberdauern das Ende der App: nach dem Start stehen sie sofort an ihrem Platz, bis Seerr antwortet (home.js seerrPlace). Ein Platz, der des
 * zuletzt benutzten Profils. Darin steht nur, was die Karten zeigen (requestEntry), und statt Adresse und Konto eine Pruefsumme (owner). Eine Liste, der etwas
 * fehlt, kommt nicht hinein, eine leere schon.
 */
const SAVED = 'my-requests'; // { owner, list }
const ownerOf = (account) => account && digest(`${account}|${getLocale()}`);
document.addEventListener('seerr-account-moved', ({ detail }) => {
  const saved = store.get(SAVED, null);
  if (saved?.owner === ownerOf(detail.from)) store.set(SAVED, { ...saved, owner: ownerOf(detail.to) });
});

let forgets = 0; // zaehlt das Vergessen: eine Liste, die davor zu laden begann, wird nicht mehr gemerkt
document.addEventListener('seerr-forgotten', () => {
  forgets++;
  memo.clear();
  halves = new Map();
  store.remove(SAVED);
});

/** Die gemerkten Anfragen, wenn sie dem Konto gehoeren, das jetzt gilt, sonst keine. Fragt nichts und wartet auf nichts. */
export function savedRequests() {
  const saved = store.get(SAVED, null);
  return saved && saved.owner === ownerOf(savedAccount()) ? saved.list : [];
}

/** Was die Karte einer Anfrage zeigt, mehr nicht: so gleicht die frische Liste der gemerkten, wenn sich nichts geaendert hat. */
const requestEntry = ({ id, status, is4k, mediaType, tmdbId, mediaStatus, seasons, readySeasons }, media) => ({
  req: { id, status, is4k, mediaType, tmdbId, mediaStatus, seasons, readySeasons },
  media: media && { title: media.title, year: media.year, posterPath: media.posterPath }
});
const complete = (list) => list.every((r) => r.media !== undefined);

/** Titel und Plakat zu einer Anfrage; kommen sie gerade nicht, die gemerkten. null: Seerr kennt den Titel nicht mehr, undefined: nichts bekannt. */
const mediaOf = (req) => loadMedia(req).catch(() => savedRequests().find((r) => mediaKey(r.req) === mediaKey(req))?.media);

/** Die juengsten eigenen Anfragen mit Titel und Plakat; ohne beides bleibt eine Karte ohne Bild. */
async function loadMyRequests() {
  const [session, before] = [seerrSession(), forgets];
  const page = await seerrApi.seerrRequests({ scope: 'mine', skip: 0, take: HomeRows.MY_REQUESTS_LIMIT });
  const list = await Promise.all((page?.requests ?? []).slice(0, HomeRows.MY_REQUESTS_LIMIT).map(async (req) => requestEntry(req, await mediaOf(req))));
  const owner = ownerOf(savedAccount());
  if (owner && complete(list) && session === seerrSession() && before === forgets) store.set(SAVED, { owner, list });
  return list;
}

/**
 * Plakat einer eigenen Anfrage: der Stand als Tag (wie im Reiter Anfragen), Titel und Jahr. Der Seite, die gleich aufgeht, sagt sie dazu, was seit dem Laden
 * bekannt ist (die Beschreibung).
 */
function requestPoster({ req, media }, index) {
  const { el, showTag } = seerrPoster({
    mediaType: req.mediaType,
    tmdbId: req.tmdbId,
    title: media?.title || t(`seerr.${req.mediaType}`),
    detail: [media?.year, t(`seerr.${req.mediaType}`)].filter(Boolean).join(' · '),
    posterPath: media?.posterPath,
    known: () => media && { mediaType: req.mediaType, id: req.tmdbId, overview: '', ...media, ...knownMedia(req), status: req.mediaStatus }
  }, index);
  el.classList.add('my-request');
  showTag(Tags.seerrRequest(req, getLocale()));
  return el;
}

/** Erste Seite einer Entdecken-Liste (HomeRows.DISCOVER). */
const loadDiscover = (id) => seerrApi.seerrDiscover({ path: HomeRows.DISCOVER[id].path, page: 1 }).then((p) => p.titles.slice(0, HomeRows.DISCOVER_LIMIT));

let halves = new Map(); // Kennung -> { key, list }: was "Entdecken" von einer Liste zuletzt bekam
/** Eine Haelfte von "Entdecken"; antwortet Seerr nicht, die von vorhin, solange die Sitzung dieselbe ist. */
async function loadHalf(id) {
  const key = seerrSession();
  const mine = halves;
  try {
    const list = await remembered(id, () => loadDiscover(id));
    mine.set(id, { key, list });
    return list;
  } catch (e) {
    const last = mine.get(id);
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
  [HomeRows.MY_REQUESTS]: { title: () => t('home.myRequests'), load: loadMyRequests, whole: complete, render: requestPoster, href: '#/requests' },
  [HomeRows.WATCHLIST]: { title: () => t('home.seerrWatchlist'), load: () => seerrApi.seerrWatchlist() },
  trending: { title: () => t('home.trending'), sub: () => t('home.trendingSub'), load: () => seerrApi.seerrTrending(), cls: 'trend-row' },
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
