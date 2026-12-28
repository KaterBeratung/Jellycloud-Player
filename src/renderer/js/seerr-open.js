import { api, seerrApi } from './api.js';
import { state } from './state.js';
import { navigate } from './router.js';

const SeerrState = window.JCSeerrState;
const Match = window.JCLibraryMatch; // Abgleich mit der Mediathek (src/shared/library-match.js)

/**
 * Einen Seerr-Titel oeffnen, an allen Stellen gleich (wie SeerrTitleOpening der Apple-App): liegt er in der Mediathek, seine Detailseite dort, zum Abspielen;
 * sonst seine Seite bei Seerr (#/seerr/<art>/<nummer>, im Verlauf wie jede Seite). Ein Oeffnen zur Zeit: wer eine andere Karte antippt, bevor die erste Seite
 * da ist, bekommt nur die zweite; ist man inzwischen woanders, bleibt es ohne Wirkung. Was die Karte schon weiss (Titel, Bild, Stand), nimmt die Seite mit und
 * zeigt es sofort (known).
 */
const knownTitles = new Map(); // "movie-603" -> Suchergebnis
let opening = 0;

/** Was eine Karte ueber den Titel weiss, fuer die Seite, die gleich aufgeht (sie liest es einmal). */
export const takeKnownTitle = (mediaType, tmdbId) => {
  const k = `${mediaType}-${tmdbId}`;
  const v = knownTitles.get(k) ?? null;
  knownTitles.delete(k);
  return v;
};

/**
 * Sucht einen Seerr-Titel in der Mediathek ueber die Wege `steps` (library-match.js), der Reihe nach, bis einer trifft; jede Antwort des Servers wird am
 * Eintrag nachgeprueft (Match.pick). stale(): das Ergebnis zaehlt nicht mehr (dann null, ohne weitere Anfrage). Liefert { found, step } oder null.
 */
export async function findInLibrary(steps, { movie, tmdbId, stale = () => false }) {
  const kind = movie ? 'Movie' : 'Series';
  const fields = ['ProviderIds', 'ProductionYear', 'RunTimeTicks', 'Overview', 'Genres', 'ImageBlurHashes', 'PrimaryImageAspectRatio'];
  for (const step of steps) {
    let items;
    if (step.by === 'jellyfinId') items = await api.getItem(step.id).catch(() => null);
    else {
      const query = step.by === 'provider' ? { anyProviderIdEquals: `${step.name}.${step.value}`, limit: 5 } : { searchTerm: step.title, limit: 20 };
      const res = await api.getItems({ ...query, includeItemTypes: kind, recursive: true, fields }).catch(() => null);
      items = res?.Items ?? [];
    }
    if (stale()) return null;
    const found = Match.pick(step, items, { movie, tmdbId });
    if (found) return { found, step };
  }
  return null;
}

/**
 * @param {{mediaType:'movie'|'tv', tmdbId:number, known?:object|null, checkLibrary?:boolean}} o checkLibrary: zuerst in der Mediathek nachsehen (Standard: nur,
 *   wenn der Titel laut Seerr ganz oder teilweise da ist; ohne bekannten Stand immer)
 */
export async function openSeerrTitle({ mediaType, tmdbId, known = null, checkLibrary }) {
  if ((mediaType !== 'movie' && mediaType !== 'tv') || !Number.isInteger(+tmdbId) || +tmdbId <= 0) return;
  const mine = ++opening;
  const from = location.hash;
  const profile = state.activeServerId;
  const stale = () => mine !== opening || location.hash !== from || state.activeServerId !== profile; // ueberholt, inzwischen woanders oder in einem anderen Profil
  const id = Number(tmdbId);
  const movie = mediaType === 'movie';
  const lookUp = checkLibrary ?? (known ? SeerrState.isPresent(known.status) : true);
  if (lookUp) {
    // Zuerst die TMDB-Nummer (eine Anfrage)
    let hit = await findInLibrary(Match.quick({ tmdbId: id }), { movie, tmdbId: id, stale });
    if (stale()) return;
    // Nennt Seerr den Titel vorhanden, fand die Nummer aber nichts (Serien fuehrt Jellyfin oft nur mit TVDB-Nummer): die uebrigen Wege wie "Zur Serie" der
    // Seerr-Seite (Apple 116.7, `thoroughLibraryItem`). Bis 1.2.69 ging dann die Seite bei Seerr auf, auch ueber die Mitteilung "verfügbar"
    if (!hit && (!known || SeerrState.isPresent(known.status))) {
      const details = await seerrApi.seerrDetails({ mediaType, mediaId: id }).catch(() => null);
      if (stale()) return;
      if (details && SeerrState.isPresent(details.status)) {
        hit = await findInLibrary(Match.remaining({ tmdbId: id, title: details.title, year: details.year }, details.library ?? {}), { movie, tmdbId: id, stale });
        if (stale()) return;
        // Fuer die Diagnose in den Entwicklerwerkzeugen (die Apple-App schreibt es ins Adminprotokoll)
        if (hit) console.info(`Seerr: "${details.title}" beim Öffnen in der Mediathek gefunden über ${Match.logText(hit.step)}`);
      }
    }
    if (hit) return navigate(`/item/${hit.found.Id}`);
  }
  if (known) knownTitles.set(`${mediaType}-${id}`, known);
  navigate(`/seerr/${mediaType}/${id}`);
}
