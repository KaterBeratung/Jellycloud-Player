import { askSeerr, seerrSession } from './connection.js';

/**
 * Name, Jahr und Plakat eines Titels bei Seerr. Anfragen und gemeldete Probleme nennen nur seine Nummer; was er ist, kostet je Titel eine Abfrage. Einmal
 * geholt gilt es fuer alle Stellen, die ihn zeigen (Reiter Anfragen, gemeldete Probleme, Reihe "Meine Anfragen"), solange die Sitzung bei Seerr dieselbe ist.
 * Der Stand (status) in der Antwort ist der von damals: gezeigt wird der, den die Anfrage nennt (mediaStatus).
 */
const PARALLEL = 6; // so viele Abfragen zugleich
let store = null; // { key, found: Titel -> Angaben oder null, running: Titel -> Versprechen, waiting, active }
document.addEventListener('seerr-forgotten', () => (store = null)); // (was noch laedt, traegt sich in den alten Stand ein)

function session() {
  const key = seerrSession();
  if (store?.key !== key) store = { key, found: new Map(), running: new Map(), waiting: [], active: 0 };
  return store;
}

export const mediaKey = ({ mediaType, tmdbId }) => `${mediaType}-${tmdbId}`;

/** Was ueber den Titel bekannt ist: seine Angaben, null (Seerr kennt ihn nicht mehr) oder undefined (noch nicht geholt). */
export const knownMedia = (r) => session().found.get(mediaKey(r));

/** Holt die Angaben eines Titels, jeden einmal. Gemerkt wird nur eine Antwort: nach einem Fehler fragt der naechste Aufruf wieder. */
export function loadMedia(r) {
  const s = session();
  const key = mediaKey(r);
  if (s.found.has(key)) return Promise.resolve(s.found.get(key));
  if (!s.running.has(key)) s.running.set(key, fetchMedia(s, key, r));
  return s.running.get(key);
}

async function fetchMedia(s, key, { mediaType, tmdbId }) {
  if (s.active < PARALLEL) s.active++;
  else await new Promise((go) => s.waiting.push(go)); // uebernimmt den Platz der Abfrage, die fertig wird
  try {
    // Fuer die Bremse in connection.js sind alle Titel eine Abfrage: nennt Seerr keinen, luede sonst jede Handvoll die Seiten noch einmal
    const media = await askSeerr(() => window.jc.seerrMedia({ mediaType, tmdbId }), 'seerrMedia').catch((e) => {
      if (e.status === 404) return null;
      throw e;
    });
    s.found.set(key, media);
    return media;
  } finally {
    s.running.delete(key);
    const next = s.waiting.shift();
    if (next) next();
    else s.active--;
  }
}
