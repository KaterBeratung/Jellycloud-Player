import { state } from './state.js';
import { store } from './utils.js';

/**
 * "Filter und Sortierung merken" je Profil (Apple Build 115, 115.4; Plan-Apple-B115 N1): ob die Auswahl der Mediatheken (Sortierung, Ansicht, Genre,
 * Buchstabe) je Bibliothek gemerkt wird, und die gemerkte Auswahl. Standard aus; der Schalter steht unter Einstellungen > Mediatheken (auf Windows nur
 * er, wie auf dem Mac). Abmelden und Entfernen eines Profils behalten Antwort und Auswahl (wie die Apple-App, wie die Reihen der Startseite): meldet
 * sich dasselbe Konto wieder an, ist alles noch da. Regeln in src/shared/library-filter.js.
 */
const LF = window.JCLibraryFilter;
const key = (profile) => `libfilters:${profile}`;
const LEGACY = 'lib:';
const MIGRATED = 'libfilters:migrated';

/**
 * Bis 1.2.59 merkte sich die Windows-App die Auswahl jeder Bibliothek immer (Schluessel "lib:<Bibliothek>", ohne Profil). Einmal uebernommen: hatte
 * jemand dort etwas anderes als die Grundeinstellung gewaehlt, merkt jedes vorhandene Profil weiter (Schalter an, die Auswahl wie bisher); sonst
 * bleibt es beim Standard aus. Die Kennungen der Bibliotheken sind je Server eindeutig, fremde Eintraege eines anderen Profils greifen nie.
 */
function migrateLegacy() {
  if (store.get(MIGRATED, false) || !state.servers?.length) return;
  const legacy = store.keys(LEGACY);
  const libraries = {};
  for (const k of legacy) {
    const f = LF.read(store.get(k, null));
    if (!LF.isDefault(f)) libraries[k.slice(LEGACY.length)] = f;
  }
  if (Object.keys(libraries).length) {
    for (const s of state.servers) {
      if (s?.id && LF.readMemory(store.get(key(s.id), null)).remember === null) store.set(key(s.id), { remember: true, libraries });
    }
  }
  for (const k of legacy) store.remove(k);
  store.set(MIGRATED, true);
}

/** Gedaechtnis des aktiven Profils: { remember, libraries } (sorts: Zahl der angebotenen Sortierungen, aeltere fallen auf den Namen). */
export function libraryMemory(sorts) {
  migrateLegacy();
  return LF.readMemory(store.get(key(state.activeServerId), null), sorts);
}

/** Merkt die Auswahl einer Bibliothek im aktiven Profil, falls es merkt. */
export function rememberSelection(libraryId, f) {
  const profile = state.activeServerId;
  if (!profile) return;
  const memory = libraryMemory();
  if (memory.remember !== true) return;
  store.set(key(profile), LF.memorize(memory, libraryId, f));
}

/** Schalter "Filter und Sortierung merken" des aktiven Profils; aus verwirft die gemerkte Auswahl. */
export function setRemembering(on) {
  const profile = state.activeServerId;
  if (!profile) return;
  store.set(key(profile), LF.switched(libraryMemory(), on));
}

/** Neue Serveradresse: die Kennung des Profils ist neu, Antwort und Auswahl ziehen mit (wie die Apple-App). */
export function moveLibraryMemory(from, to) {
  if (!from || !to || from === to) return;
  const memory = store.get(key(from), null);
  if (memory == null) return;
  store.set(key(to), memory);
  store.remove(key(from));
}
