import { t } from './i18n.js';
import { contextSpot, openMenu, refreshCards, toast, toastNotDone } from './ui.js';
import { api } from './api.js';
import { askServer } from './connection.js';
import { navigate, liveViews, tellViews } from './router.js';
import { state } from './state.js';
import { syncNotices } from './notices.js';
import { isTv } from './tv.js';
import { castTakes } from './google-cast-state.js';

const Live = window.JCLiveRefresh; // wann die offenen Seiten nachladen (src/shared/live-refresh.js)
const MovieParts = window.JCMovieParts; // Filme aus mehreren Dateien (src/shared/movie-parts.js)

let starts = 0; // Nummer des juengsten Starts: ein aelterer, der noch auf den Server wartet, gibt auf
let pending = null; // was gerade startet: { id, opening }; opening: der Player oeffnet schon, bis dahin (auf einem Chromecast immer) gilt ein anderer Klick

/**
 * Startet eine Wiedergabe im Hauptprozess (mpv), ab dem Klick hinter dem Vorhang (.is-starting); geht sie auf einen Chromecast (jc.play leitet sie um),
 * bleibt die Seite stehen, und die Karte der Uebertragung meldet den Start. find() nennt sie, notfalls erst nach einer Antwort des
 * Servers (null: es gibt nichts abzuspielen): dann startet sie nur, wenn der Nutzer inzwischen nichts anderes getan hat (dieselbe Seite, kein neuerer Start;
 * wie DeferredAction der Apple-App). Ein zweiter Klick auf dasselbe zaehlt nicht.
 */
async function startPlayback(id, find, { here = false } = {}) {
  if (pending && (pending.opening || pending.id === id)) return false;
  const mine = ++starts;
  const where = location.hash;
  pending = { id, opening: false };
  if (!castTakes({ here })) document.documentElement.classList.add('is-starting');
  try {
    const req = await find();
    if (!req || mine !== starts || location.hash !== where) return false;
    pending.opening = !castTakes({ here });
    await askServer(() => window.jc.play(req));
    return true;
  } catch (e) {
    if (mine !== starts || e.code === 'BUSY') return false;
    if (e.code === 'MPV_NOT_FOUND') toast(t('toast.mpvMissing'), { type: 'error' });
    else toastNotDone(t('toast.playFailed'), e);
    return false;
  } finally {
    if (mine === starts) {
      pending = null;
      document.documentElement.classList.remove('is-starting');
      catchUpContent(); // spielt jetzt etwas, erst nach dem Player (app.js onPlayerClosed)
    }
  }
}

/**
 * Eintraege, deren "Gesehen" gerade gespeichert wird: der Server kennt solange noch die alte Stelle, wer jetzt startet, beginnt deshalb vorn. fromTop
 * ergaenzt dafuer den Start eines Eintrags, der zu einem von ihnen gehoert (eine Folge zu Staffel und Serie, ein Teil zu seinem Film).
 */
const marking = new Set();
export const fromTop = (...ids) => (ids.some((id) => marking.has(id)) ? { startTicks: 0 } : {});

/** Startet einen Eintrag (req wie jc.play: itemId, resume, startTicks, Fassung und Spuren; here: auf diesem Geraet, auch waehrend einer Uebertragung). */
export const playItem = (req) => startPlayback(req.itemId, () => ({ ...req, ...fromTop(req.itemId) }), req);

/** Startet einen Film oder eine Folge dort, wo es weitergeht. */
export const resumeItem = (item) => playItem({ itemId: item.Id, resume: true, ...fromTop(item.SeasonId, item.SeriesId) });

/** Speichert "Gesehen", bei einem Film aus mehreren Dateien fuer jeden Teil (parts: die Teile, wenn sie bekannt sind). Wirft, wenn der Server es nicht annimmt. */
export async function savePlayed(item, played, parts) {
  marking.add(item.Id);
  try {
    await MovieParts.setPlayed(api, item, played, parts);
  } finally {
    marking.delete(item.Id);
  }
}

/** Gesehen umschalten. true, wenn der Server es uebernommen hat (dann steht der neue Stand in item.UserData). */
async function toggleWatched(item) {
  const next = !item.UserData?.Played;
  try {
    await savePlayed(item, next);
    item.UserData = MovieParts.marked(item, next).UserData;
    toast(next ? t('toast.markedWatched') : t('toast.markedUnwatched'));
    return true;
  } catch (e) {
    toastNotDone(t('toast.playedNotSaved'), e);
    return false;
  }
}

/** Favorit umschalten. true, wenn der Server es uebernommen hat. */
async function toggleFavorite(item) {
  const next = !item.UserData?.IsFavorite;
  try {
    await api.setFavorite(item.Id, next);
    item.UserData = { ...(item.UserData ?? {}), IsFavorite: next };
    toast(t(next ? 'toast.favAdded' : 'toast.favRemoved'), { symbol: next ? 'heart-fill' : 'heart' });
    return true;
  } catch (e) {
    toastNotDone(t('toast.favNotSaved'), e);
    return false;
  }
}

/**
 * Serie abspielen (Karten, Banner, Kontextmenue): die naechste Folge, sonst die erste Folge der ersten richtigen Staffel, nicht der Extras
 * (src/shared/season-choice.js seriesTarget, wie JellyfinClient.playTarget der Apple-App; der Hauptprozess holt die Folge gleich mit ihren Mediendateien,
 * Apple-App 122.2).
 */
export function playSeries(item) {
  if (item.Type !== 'Series') return playItem({ itemId: item.Id, resume: true });
  const start = fromTop(item.Id);
  return startPlayback(item.Id, async () => {
    const { episode, resume } = await askServer(() => window.jc.seriesTarget(item.Id));
    if (!episode) toast(t('toast.noEpisodes'), { type: 'error' });
    return episode && { itemId: episode.Id, resume, ...start };
  });
}

// ---------- Stand eines Eintrags hat sich geaendert ----------

/**
 * Nach einer Aenderung am Stand eines Eintrags (Gesehen, Favorit, aus "Weiterschauen" entfernt; wie AppModel.itemStateChanged der Apple-App): jede
 * lebende Ansicht, die sichtbare und die im Speicher des Routers, zeigt danach den Stand des Servers. Eine Ansicht mit itemChanged(ids) laedt selbst nach
 * (die Startseite ihre Reihen, die Detailseite Folgen und "Abspielen"); in allen anderen werden die Karten dieses Eintrags an ihrem Platz neu gebaut.
 * Die Seiten bleiben stehen, wo sie sind (keine Platzhalter, kein Sprung an den Anfang).
 * item: { Id, Type, SeriesId }. Mit einer Folge oder Staffel aendert sich der Stand ihrer Serie (Fortschritt, ungesehene Folgen, "Fortsetzen" ihrer Seite).
 * "Gesehen" an einer Kollektion gilt fuer alle ihre Titel, und die koennen auf jeder Seite stehen: alle laden still nach.
 * played: die Titel, die bis eben im Player liefen (die Detailseite nimmt dann ihre Wahl von Ton und Untertiteln zurueck).
 */
export async function itemStateChanged(item, played = []) {
  if (item.Type === 'BoxSet') return contentChanged();
  reloadedAt = Date.now();
  const ids = [...new Set([item.Id, item.SeriesId, ...played])].filter(Boolean);
  const plain = [];
  for (const view of liveViews()) {
    if (typeof view.itemChanged === 'function') view.itemChanged(ids, played);
    else if (view.el) plain.push(view.el);
  }
  return refreshCards(plain, ids);
}

/** Ein Anlass zum Nachladen, der unter dem Player oder mit verdecktem Fenster kam: { added }; sonst null. */
let missed = null;

/**
 * Die offenen Seiten laden still nach (Apple 116.10, bei offener App jede Viertelstunde, app.js; Meldungen des Servers, live-updates.js): jede mit
 * refreshContent() fuer sich, an ihrem Platz (kein Sprung an den Anfang, keine Platzhalter); eine verlassene erst, wenn man zu ihr zurueckkehrt. Unter dem
 * Player (oder dem Vorhang seines Starts) und mit verdecktem Fenster nicht: dann danach, einmal fuer alle Anlaesse (catchUpContent). added: in der
 * Mediathek kam etwas dazu; das kann eine Anfrage erfuellt haben (Seerr gleicht selbst erst spaeter ab), also gleichen auch die Mitteilungen ab.
 */
export function contentChanged({ added = false } = {}) {
  missed = { added: added || !!missed?.added };
  catchUpContent();
}

/** Der Player ist zu, sein Start gescheitert oder das Fenster wieder zu sehen: was solange liegen blieb, laedt jetzt nach. */
export function catchUpContent() {
  const playerOpen = ['playing', 'is-starting'].some((c) => document.documentElement.classList.contains(c));
  if (!missed || !state.loggedIn || !Live.reloads({ playerOpen, active: document.visibilityState === 'visible' })) return;
  const { added } = missed;
  missed = null;
  reloadedAt = Date.now();
  tellViews('refreshContent');
  if (added) syncNotices();
}

/** Der Rahmen geht (Abmeldung, Profilwechsel): die naechsten Seiten entstehen neu, nachzuholen ist nichts mehr. */
export function forgetMissedContent() {
  missed = null;
}

let reloadedAt = null;
/** Wann die Seiten zuletzt den Stand des Servers nachgeladen haben (ms; null: noch nie): Mindestabstand der Live-Aktualisierung (live-refresh.js). */
export const lastContentReload = () => reloadedAt;

// ---------- Kontextmenue einer Karte ----------

const PLAYABLE = new Set(['Movie', 'Episode', 'Video', 'MusicVideo']);
const NO_MENU = new Set(['Folder', 'CollectionFolder', 'UserView', 'Playlist', 'Person']);

/**
 * Eintraege des Kontextmenues einer Karte (wie ItemActions der Apple-App): Abspielen bzw. Fortsetzen (Filme, Folgen, Serien), bei angefangenen Titeln
 * Von vorn und Aus "Weiterschauen" entfernen, dann Gesehen und Favorit. Ordner und Personen haben keines.
 */
function itemMenuEntries(item) {
  if (!item?.Id || NO_MENU.has(item.Type)) return [];
  const u = item.UserData ?? {};
  const playable = PLAYABLE.has(item.Type);
  const resume = playable && (u.PlaybackPositionTicks ?? 0) > 0;
  const entries = [];
  if (playable || item.Type === 'Series') entries.push({ id: 'play', label: resume ? t('action.resume') : t('action.play'), icon: 'play' });
  if (resume) {
    entries.push({ id: 'restart', label: t('action.fromStart'), icon: 'restart' });
    // Jellyfin kennt kein eigenes "Entfernen": als ungesehen markiert verliert der Eintrag seine gemerkte Stelle und faellt aus der Reihe
    entries.push({ id: 'removeContinue', label: t('menu.removeContinue'), icon: 'x' });
  }
  entries.push({ id: 'played', label: u.Played ? t('action.markUnwatched') : t('action.markWatched'), icon: u.Played ? 'circle' : 'check-circle' });
  entries.push({ id: 'favorite', label: u.IsFavorite ? t('action.unfavorite') : t('action.favorite'), icon: u.IsFavorite ? 'heart-off' : 'heart' });
  // Fernseher (tv.js): eine Folge in der Liste ist ein Ganzes (OK spielt sie), ihr Titel-Link ist dort nicht einzeln erreichbar; die Seite der Folge
  // oeffnet dann dieser Eintrag
  if (item.Type === 'Episode' && isTv()) entries.push({ id: 'details', label: t('action.details'), icon: 'info' });
  return entries;
}

const busyItems = new Set(); // Eintraege, deren Aenderung gerade laeuft: ein zweiter Klick zaehlt nicht

async function runItemAction(item, action) {
  if (action === 'play') return item.Type === 'Series' ? playSeries(item) : resumeItem(item);
  if (action === 'restart') return playItem({ itemId: item.Id, resume: false, startTicks: 0 });
  if (action === 'details') return navigate(`/item/${item.Id}`);
  if (busyItems.has(item.Id)) return;
  busyItems.add(item.Id);
  try {
    let ok = false;
    if (action === 'played') ok = await toggleWatched(item);
    else if (action === 'favorite') ok = await toggleFavorite(item);
    else if (action === 'removeContinue') {
      try {
        await savePlayed(item, false);
        toast(t('toast.removedContinue'));
        ok = true;
      } catch (e) {
        toastNotDone(t('toast.playedNotSaved'), e);
      }
    }
    // Scheitert die Aenderung (kein Netz), bleibt alles, wie es war
    if (ok) await itemStateChanged(item);
  } finally {
    busyItems.delete(item.Id);
  }
}

/** Oeffnet das Kontextmenue eines Eintrags unter anchor (dem Plakat), mit at: { x, y } dort (contextSpot). */
function openItemMenu(item, anchor, { at = null } = {}) {
  const entries = itemMenuEntries(item);
  if (!entries.length) return null;
  return openMenu(anchor, entries, { at, columns: false, minWidth: 230, onPick: (e) => runItemAction(item, e.id) });
}

/**
 * Kontextmenue an einer Karte: Rechtsklick (am Mauszeiger, wie ein Menue des Systems), langes Druecken (Android, unter dem Plakat) und die Menue-Taste
 * bzw. Umschalt+F10 der Tastatur (unter dem Plakat). anchor: was sich hebt und woran das Menue haengt (Top 10: das Plakat, nicht die Ziffer).
 * getItem: der aktuelle Stand des Eintrags (Karten, die an ihrem Platz neu gebaut werden, tragen den neuen).
 */
export function attachItemMenu(el, getItem, { anchor = el } = {}) {
  el.addEventListener('contextmenu', (e) => {
    const item = getItem();
    if (!itemMenuEntries(item).length) return;
    e.preventDefault();
    e.stopPropagation();
    openItemMenu(item, anchor, contextSpot(e));
  });
}
