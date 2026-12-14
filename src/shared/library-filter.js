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
   * des Servers ({ Id, SortName, Name } wie Jellyfin; ohne Sortiername gilt der Name). letters: nur die, zu denen es Titel gibt.
   */
  function catalog(items) {
    const byLetter = new Map();
    let count = 0;
    for (const it of Array.isArray(items) ? items : []) {
      if (!it || !it.Id) continue;
      const l = letterFor(it.SortName || it.Name);
      if (!byLetter.has(l)) byLetter.set(l, []);
      byLetter.get(l).push(it.Id);
      count++;
    }
    return { letters: ordered(byLetter.keys()), count, ids: (letter) => byLetter.get(letter) ?? [] };
  }

  /** Ist etwas gefiltert (Genre, Buchstabe, Ungesehen/Favoriten)? Die Sortierung zaehlt nicht: sie blendet nichts aus. */
  const isFiltering = (f) => !!f && (f.filter !== 'all' || !!f.genre || !!f.letter);

  /** "Filter zurücksetzen": Genre, Buchstabe und Ansicht zurueck auf alle; die Sortierung bleibt, mit ihrer Richtung. */
  const clearing = (f) => ({ ...DEFAULTS, sort: f?.sort ?? 0, reversed: !!f?.reversed });

  /** Ist die Auswahl die Grundeinstellung (Name A–Z, ungefiltert)? Die wird nicht eigens gemerkt. */
  const isDefault = (f) => !isFiltering(f) && (f?.sort ?? 0) === 0 && !f?.reversed;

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

  /** Merkt die Auswahl einer Bibliothek (nur, wenn gemerkt wird; die Grundeinstellung als fehlender Eintrag). */
  function memorize(memory, libraryId, f) {
    if (memory.remember !== true || !libraryId) return memory;
    const libraries = { ...memory.libraries };
    if (isDefault(f)) delete libraries[libraryId];
    else libraries[libraryId] = read(f);
    return { ...memory, libraries };
  }

  /** Schalter "Filter und Sortierung merken": aus verwirft die gemerkte Auswahl. */
  const switched = (memory, on) => ({ remember: !!on, libraries: on ? { ...(memory?.libraries ?? {}) } : {} });

  return { OTHER, ALPHABET, DEFAULTS, letterFor, isLetter, ordered, catalog, isFiltering, clearing, isDefault, read, keepingLetter, catalogKey, readMemory, memorize, switched };
});
