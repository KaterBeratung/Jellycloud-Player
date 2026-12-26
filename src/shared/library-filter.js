/* Gemeinsames Modul: Auswahl im Menue der Mediatheken (Filme, Serien), Buchstabenfilter "A–Z" und das Merken der Auswahl (Apple Build 115, 115.3 und
   115.4; Plan-Apple-B115 N1). Laeuft als CommonJS (Tests) und als klassisches Skript (window.JCLibraryFilter).
   Vorlage: Jellycloud/Core/LibraryFilter.swift der Apple-App (LibraryFilter, LibraryLetters, LetterCatalog, LibraryFilterMemory).

   Die Auswahl der Windows-App: { sort (Stelle in der Liste der Sortierungen), reversed (Richtung umgekehrt: dieselbe Sortierung noch einmal
   gewaehlt, Apple 121.10), filter ('all' | 'unwatched' | 'favorites'), genre ('' = alle), letter (null = alle, 'A' bis 'Z' oder '#') }. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCLibraryFilter = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  /** Fuer Titel, die mit einer Ziffer oder einem Zeichen anfangen (wie im Index von iOS); steht ganz unten (Wunsch des Nutzers vom 3.12.2026). */
  const OTHER = '#';
  const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ'.split('');
  const FILTERS = ['all', 'unwatched', 'favorites'];
  const DEFAULTS = Object.freeze({ sort: 0, reversed: false, filter: 'all', genre: '', letter: null });
  /** Die Titel einer Kollektion nach Jahr: auf ihrer Seite und in ihrer Reihe auf der Seite eines ihrer Titel. */
  const COLLECTION_ORDER = 'ProductionYear,PremiereDate,SortName';

  /**
   * Buchstabe eines Sortiernamens: das erste Zeichen ohne Akzent und Umlautpunkte als Grossbuchstabe A bis Z ("Ä" unter A, "É" unter E, "Ü" unter U,
   * auch Vollbreite), alles andere unter "#". Es gilt der Sortiername des Servers, nicht der Titel: Jellyfin laesst darin Artikel weg ("The Amber
   * Coast" steht unter A). Menue und Liste rechnen beide mit dieser einen Regel, deshalb passt der Filter immer zum Menue.
   */
  function letterFor(sortName) {
    const first = [...String(sortName ?? '').trimStart()][0];
    if (!first) return OTHER;
    // NFKD zerlegt "Ä" in "A" und die Umlautpunkte (und Vollbreite, Ligaturen in ihre Grundzeichen): vorn steht der Grundbuchstabe
    const base = first.normalize('NFKD').toUpperCase()[0];
    return base && base >= 'A' && base <= 'Z' ? base : OTHER;
  }

  /** Ein gueltiger Wert des Filters: "A" bis "Z" oder "#". */
  const isLetter = (v) => v === OTHER || ALPHABET.includes(v);

  /** Reihenfolge im Menue: A bis Z, "#" ganz unten; nur vorhandene. */
  function ordered(letters) {
    const present = new Set(letters);
    return [...ALPHABET.filter((l) => present.has(l)), ...(present.has(OTHER) ? [OTHER] : [])];
  }

  /**
   * Welche Titel einer Abfrage welchen Buchstaben haben: aus den Sortiernamen aller Titel, die die Abfrage ohne Buchstaben liefert, in der Reihenfolge
   * des Servers ({ Id, SortName, Name } wie Jellyfin; ohne Sortiername gilt der Name). letters: nur die, zu denen es Titel gibt; ids(null): alle.
   */
  function catalog(items) {
    const byLetter = new Map();
    const all = [];
    for (const it of Array.isArray(items) ? items : []) {
      if (!it || !it.Id) continue;
      const l = letterFor(it.SortName || it.Name);
      if (!byLetter.has(l)) byLetter.set(l, []);
      byLetter.get(l).push(it.Id);
      all.push(it.Id);
    }
    return { letters: ordered(byLetter.keys()), count: all.length, ids: (letter) => (letter ? byLetter.get(letter) ?? [] : all) };
  }

  /** Ist etwas gefiltert (Genre, Buchstabe, Ungesehen/Favoriten)? Die Sortierung zaehlt nicht: sie blendet nichts aus. */
  const isFiltering = (f) => !!f && (f.filter !== 'all' || !!f.genre || !!f.letter);

  /** "Filter zurücksetzen": Genre, Buchstabe und Ansicht zurueck auf alle; die Sortierung bleibt, mit ihrer Richtung. */
  const clearing = (f) => ({ ...DEFAULTS, sort: f?.sort ?? 0, reversed: !!f?.reversed });

  /** Ist die Auswahl die Grundeinstellung (ungefiltert, Name A–Z oder die Sortierung aus defaults)? Die wird nicht eigens gemerkt. */
  const isDefault = (f, defaults = DEFAULTS) => !isFiltering(f) && (f?.sort ?? 0) === defaults.sort && !!f?.reversed === defaults.reversed;

  /**
   * Tolerant gelesen: jedes Feld einzeln auf seinen Standard, wenn es fehlt oder nicht passt; eine Sortierung, die diese Version nicht (mehr)
   * anbietet, faellt auf den Namen zurueck. sorts: Zahl der angebotenen Sortierungen.
   */
  function read(raw, sorts) {
    const r = raw && typeof raw === 'object' ? raw : {};
    const sort = Number.isInteger(r.sort) && r.sort >= 0 && r.sort < (sorts ?? Infinity) ? r.sort : 0;
    return {
      sort,
      reversed: r.reversed === true,
      filter: FILTERS.includes(r.filter) ? r.filter : 'all',
      genre: typeof r.genre === 'string' ? r.genre : '',
      letter: isLetter(r.letter) ? r.letter : null
    };
  }

  /** Gibt es zum gemerkten Buchstaben keinen Titel mehr (mit den uebrigen Filtern), faellt nur er auf "Alle" zurueck. */
  const keepingLetter = (f, cat) => (f.letter && cat && !cat.ids(f.letter).length ? { ...f, letter: null } : f);

  /** Schluessel einer Abfrage ohne Buchstaben (je Bibliothek, Sortierung mit Richtung, Ansicht, Genre): dazu gehoert ein Katalog. */
  const catalogKey = (libraryId, f) => JSON.stringify([libraryId, f.sort, !!f.reversed, f.filter, f.genre || '']);

  /**
   * Gedaechtnis eines Profils: { remember: true | false | null (noch keine Antwort), libraries: { [Bibliothek]: Auswahl } }; tolerant gelesen,
   * gemerkte Auswahl nur, solange gemerkt wird.
   */
  function readMemory(raw, sorts) {
    const r = raw && typeof raw === 'object' ? raw : {};
    const remember = typeof r.remember === 'boolean' ? r.remember : null;
    const libraries = {};
    if (remember === true && r.libraries && typeof r.libraries === 'object') {
      for (const [id, f] of Object.entries(r.libraries)) if (id && f && typeof f === 'object') libraries[id] = read(f, sorts);
    }
    return { remember, libraries };
  }

  /** Merkt die Auswahl einer Bibliothek (nur, wenn gemerkt wird; ihre Grundeinstellung als fehlender Eintrag). */
  function memorize(memory, libraryId, f, defaults = DEFAULTS) {
    if (memory.remember !== true || !libraryId) return memory;
    const libraries = { ...memory.libraries };
    if (isDefault(f, defaults)) delete libraries[libraryId];
    else libraries[libraryId] = read(f);
    return { ...memory, libraries };
  }

  /** Schalter "Filter und Sortierung merken": aus verwirft die gemerkte Auswahl. */
  const switched = (memory, on) => ({ remember: !!on, libraries: on ? { ...(memory?.libraries ?? {}) } : {} });

  return { OTHER, ALPHABET, DEFAULTS, COLLECTION_ORDER, letterFor, isLetter, ordered, catalog, isFiltering, clearing, isDefault, read, keepingLetter, catalogKey, readMemory, memorize, switched };
});
