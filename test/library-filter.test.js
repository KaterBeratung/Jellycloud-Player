'use strict';
/**
 * Buchstabenfilter "A–Z" und Merken der Auswahl der Mediatheken (src/shared/library-filter.js, Apple Build 115: 115.3, 115.4). Faelle nach
 * JellycloudTests/LibraryFilterTests.swift der Apple-App. Gegenprobe: ohne normalize('NFKD') stehen "Ärger", "Éclair", "über" und "Ｗide" unter "#".
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const LF = require('../src/shared/library-filter');

test('Buchstabe: Sortiername, Grossbuchstabe, Akzente und Umlaute unter ihrem Grundbuchstaben, alles andere unter #', () => {
  assert.equal(LF.letterFor('amber coast'), 'A');
  assert.equal(LF.letterFor('  Zebra'), 'Z');
  assert.equal(LF.letterFor('Ärger im Paradies'), 'A');
  assert.equal(LF.letterFor('Éclair'), 'E');
  assert.equal(LF.letterFor('über alles'), 'U');
  assert.equal(LF.letterFor('Ｗide'), 'W'); // Vollbreite
  assert.equal(LF.letterFor('ßpiel'), 'S');
  assert.equal(LF.letterFor('2001: Odyssee'), '#');
  assert.equal(LF.letterFor('(500) Days'), '#');
  assert.equal(LF.letterFor('Ørsted'), '#'); // laesst sich nicht auf A bis Z zurueckfuehren
  assert.equal(LF.letterFor('東京'), '#');
  assert.equal(LF.letterFor(''), '#');
  assert.equal(LF.letterFor(null), '#');
});

test('Reihenfolge: A bis Z, # ganz unten, nur vorhandene', () => {
  assert.deepEqual(LF.ordered(['#', 'Z', 'B', 'A', 'B']), ['A', 'B', 'Z', '#']);
  assert.deepEqual(LF.ordered([]), []);
});

test('Katalog: Buchstaben nur mit Titeln, Titel je Buchstabe in der Reihenfolge des Servers, ohne Sortiername gilt der Name', () => {
  const cat = LF.catalog([
    { Id: '1', SortName: 'Last Lighthouse', Name: 'The Last Lighthouse' },
    { Id: '2', SortName: 'Aurora Protocol', Name: 'Aurora Protocol' },
    { Id: '3', Name: 'Lemon Tree' },
    { Id: '4', SortName: '1917', Name: '1917' },
    { Id: '', Name: 'ohne Kennung' },
    null
  ]);
  assert.deepEqual(cat.letters, ['A', 'L', '#']);
  assert.equal(cat.count, 4);
  assert.deepEqual(cat.ids('L'), ['1', '3']);
  assert.deepEqual(cat.ids(null), ['1', '2', '3', '4'], 'ohne Buchstaben alle, in der Folge des Servers (Zufall)');
  assert.deepEqual(cat.ids('X'), []);
});

test('Auswahl: filtert (Genre, Buchstabe, Ansicht), die Sortierung nicht; Zuruecksetzen behaelt die Sortierung', () => {
  assert.equal(LF.isFiltering(LF.DEFAULTS), false);
  assert.equal(LF.isFiltering({ ...LF.DEFAULTS, sort: 3 }), false);
  assert.equal(LF.isFiltering({ ...LF.DEFAULTS, letter: 'M' }), true);
  assert.equal(LF.isFiltering({ ...LF.DEFAULTS, genre: 'Drama' }), true);
  assert.equal(LF.isFiltering({ ...LF.DEFAULTS, filter: 'favorites' }), true);
  assert.deepEqual(LF.clearing({ sort: 2, filter: 'unwatched', genre: 'Drama', letter: '#' }), { sort: 2, reversed: false, filter: 'all', genre: '', letter: null });
  assert.equal(LF.isDefault({ sort: 0, filter: 'all', genre: '', letter: null }), true);
  assert.equal(LF.isDefault({ sort: 1, filter: 'all', genre: '', letter: null }), false);
});

test('Richtung (Apple 121.10): umgekehrt filtert nicht, bleibt beim Zuruecksetzen und wird gemerkt; Name Z–A ist nicht die Grundeinstellung', () => {
  assert.equal(LF.DEFAULTS.reversed, false);
  assert.equal(LF.isFiltering({ ...LF.DEFAULTS, reversed: true }), false);
  assert.deepEqual(LF.clearing({ sort: 2, reversed: true, filter: 'favorites', genre: 'Drama', letter: 'A' }), { sort: 2, reversed: true, filter: 'all', genre: '', letter: null });
  assert.equal(LF.isDefault({ ...LF.DEFAULTS, reversed: true }), false);
  // Nur ein echtes true gilt; aeltere Eintraege ohne das Feld lesen sich als Grundrichtung
  assert.equal(LF.read({ sort: 1, reversed: true }, 6).reversed, true);
  assert.equal(LF.read({ sort: 1, reversed: 'ja' }, 6).reversed, false);
  assert.equal(LF.read({ sort: 1 }, 6).reversed, false);
  let m = LF.switched(LF.readMemory(undefined, 6), true);
  m = LF.memorize(m, 'lib1', { ...LF.DEFAULTS, reversed: true });
  assert.deepEqual(LF.readMemory(JSON.parse(JSON.stringify(m)), 6).libraries.lib1, { ...LF.DEFAULTS, reversed: true });
  const f = { sort: 1, filter: 'all', genre: '', letter: null };
  assert.notEqual(LF.catalogKey('l', f), LF.catalogKey('l', { ...f, reversed: true }));
});

test('Lesen ist tolerant: jedes Feld einzeln, unbekannte Sortierung faellt auf den Namen, unbekannter Buchstabe auf alle', () => {
  assert.deepEqual(LF.read({ sort: 9, filter: 'nope', genre: 4, letter: 'ä' }, 6), LF.DEFAULTS);
  assert.deepEqual(LF.read({ sort: 2, filter: 'unwatched', genre: 'Drama', letter: '#' }, 6), { sort: 2, reversed: false, filter: 'unwatched', genre: 'Drama', letter: '#' });
  assert.deepEqual(LF.read(null, 6), LF.DEFAULTS);
  // Ein gemerkter Buchstabe ohne Titel faellt allein zurueck, der Rest bleibt
  const cat = LF.catalog([{ Id: '1', SortName: 'Aurora' }]);
  assert.deepEqual(LF.keepingLetter({ sort: 1, filter: 'all', genre: 'Drama', letter: 'Q' }, cat), { sort: 1, filter: 'all', genre: 'Drama', letter: null });
  assert.deepEqual(LF.keepingLetter({ sort: 1, filter: 'all', genre: '', letter: 'A' }, cat).letter, 'A');
});

test('Gedaechtnis je Profil: ohne Antwort nichts gemerkt, an merkt je Bibliothek (Grundeinstellung als fehlender Eintrag), aus verwirft', () => {
  let m = LF.readMemory(undefined, 6);
  assert.deepEqual(m, { remember: null, libraries: {} });
  m = LF.memorize(m, 'lib1', { sort: 1, filter: 'all', genre: '', letter: null });
  assert.deepEqual(m.libraries, {}, 'ohne Antwort wird nichts gemerkt');
  m = LF.switched(m, true);
  m = LF.memorize(m, 'lib1', { sort: 1, filter: 'all', genre: '', letter: 'B' });
  m = LF.memorize(m, 'lib2', { sort: 0, filter: 'favorites', genre: '', letter: null });
  assert.deepEqual(Object.keys(m.libraries), ['lib1', 'lib2']);
  m = LF.memorize(m, 'lib2', LF.DEFAULTS);
  assert.deepEqual(Object.keys(m.libraries), ['lib1']);
  // Gespeichert und wieder gelesen: dieselbe Auswahl
  assert.deepEqual(LF.readMemory(JSON.parse(JSON.stringify(m)), 6), m);
  // Unlesbare Eintraege fallen einzeln
  assert.deepEqual(LF.readMemory({ remember: true, libraries: { a: { sort: 1 }, b: 'x' } }, 6).libraries, { a: { sort: 1, reversed: false, filter: 'all', genre: '', letter: null } });
  // Aus: nichts mehr gemerkt, auch beim Lesen nicht
  m = LF.switched(m, false);
  assert.deepEqual(m, { remember: false, libraries: {} });
  assert.deepEqual(LF.readMemory({ remember: false, libraries: { a: { sort: 1 } } }, 6).libraries, {});
});

test('Eine Kollektion hat ihre eigene Grundeinstellung: sie wird nicht gemerkt, "Name" dort schon', () => {
  const byYear = { ...LF.DEFAULTS, sort: 2, reversed: true };
  assert.equal(LF.isDefault(byYear), false);
  assert.equal(LF.isDefault(byYear, byYear), true);
  assert.equal(LF.isDefault(LF.DEFAULTS, byYear), false);
  assert.equal(LF.isDefault({ ...byYear, reversed: false }, byYear), false);
  assert.equal(LF.isDefault({ ...byYear, genre: 'Drama' }, byYear), false);
  let m = LF.switched(LF.readMemory(undefined, 6), true);
  m = LF.memorize(m, 'kol', LF.DEFAULTS, byYear);
  assert.deepEqual(LF.readMemory(JSON.parse(JSON.stringify(m)), 6).libraries, { kol: { ...LF.DEFAULTS } });
  assert.deepEqual(LF.memorize(m, 'kol', byYear, byYear).libraries, {});
  assert.deepEqual(LF.clearing({ ...byYear, filter: 'favorites' }), byYear);
});

test('Katalog-Schluessel: gleich bei gleicher Abfrage ohne Buchstaben, anders bei anderer Sortierung, Ansicht oder Genre', () => {
  const f = { sort: 1, filter: 'all', genre: 'Drama', letter: 'A' };
  assert.equal(LF.catalogKey('l', f), LF.catalogKey('l', { ...f, letter: 'B' }));
  assert.notEqual(LF.catalogKey('l', f), LF.catalogKey('l', { ...f, sort: 2 }));
  assert.notEqual(LF.catalogKey('l', f), LF.catalogKey('l', { ...f, genre: '' }));
  assert.notEqual(LF.catalogKey('l', f), LF.catalogKey('m', f));
});
