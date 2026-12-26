'use strict';
/**
 * Welche Staffel die Seite einer Serie zuerst zeigt und was "Abspielen" einer Serie startet (src/shared/season-choice.js). Faelle aus
 * JellycloudTests/SeasonChoiceTests.swift der Apple-App. Gegenprobe wie dort: mit der ersten Staffel der Liste als Rueckfall scheitert "die Extras".
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const SC = require('../src/shared/season-choice');
const { JellyfinClient } = require('../src/shared/jellyfin');

const season = (number, id) => ({ Id: id, Name: number === 0 ? 'Extras' : 'Staffel', Type: 'Season', IndexNumber: number });
const episode = (seasonId, seasonNumber) => ({ Id: 'e', Name: 'Folge', Type: 'Episode', SeasonId: seasonId, ParentIndexNumber: seasonNumber });
const withSpecials = () => [season(0, 'extras'), season(1, 'one'), season(2, 'two')];

test('Ohne naechste Folge: die erste richtige Staffel, nicht die Extras', () => {
  assert.equal(SC.initial(withSpecials(), null)?.Id, 'one');
  assert.equal(SC.first(withSpecials())?.Id, 'one');
});

test('Nur Extras: die Extras; keine Staffeln: keine', () => {
  assert.equal(SC.initial([season(0, 'extras')], null)?.Id, 'extras');
  assert.equal(SC.initial([], null), null);
  assert.equal(SC.first(null), null, 'Unsinn: keine');
});

test('Eine Staffel ohne Nummer gilt als richtige Staffel', () => {
  assert.equal(SC.initial([season(0, 'extras'), season(null, 'plain')], null)?.Id, 'plain');
  assert.equal(SC.initial([season(0, 'extras'), { Id: 'ohne', Type: 'Season' }], null)?.Id, 'ohne', 'auch ganz ohne Feld');
});

test('Naechste Folge: ihre Staffel nach Id, sonst nach Nummer; auch die Extras, wenn sie dort liegt', () => {
  assert.equal(SC.initial(withSpecials(), episode('two', 2))?.Id, 'two');
  assert.equal(SC.initial(withSpecials(), episode('fremd', 2))?.Id, 'two');
  assert.equal(SC.initial(withSpecials(), episode('extras', 0))?.Id, 'extras');
  assert.equal(SC.initial(withSpecials(), episode('two', 1))?.Id, 'two', 'die Id geht vor der Nummer (Nummern der Folge und der Staffel koennen abweichen)');
});

test('Naechste Folge aus einer Staffel, die nicht zur Serie gehoert: die erste richtige Staffel', () => {
  assert.equal(SC.initial(withSpecials(), episode('fremd', 7))?.Id, 'one');
  assert.equal(SC.initial(withSpecials(), episode(null, null))?.Id, 'one');
  assert.equal(SC.initial([season(null, 'plain'), season(1, 'one')], episode(null, null))?.Id, 'plain', 'ohne Nummer an der Folge zaehlt keine Staffel ohne Nummer als ihre');
});

test('"Abspielen" ohne naechste Folge beginnt mit der ersten Folge der ersten richtigen Staffel (gegen einen Server wie in der Apple-App)', async () => {
  const seen = [];
  const fetch = async (url) => {
    const u = new URL(url);
    seen.push(u.pathname);
    const json = (body) => new Response(JSON.stringify(body), { status: 200, headers: { 'content-type': 'application/json' } });
    if (u.pathname.endsWith('/Shows/NextUp')) return json({ Items: [] });
    if (u.pathname.endsWith('/Seasons')) return json({ Items: [{ Id: 'extras', Type: 'Season', IndexNumber: 0 }, { Id: 'one', Type: 'Season', IndexNumber: 1 }] });
    if (u.pathname.endsWith('/Episodes')) return json({ Items: [{ Id: `folge-${u.searchParams.get('seasonId') ?? 'alle'}`, Type: 'Episode' }] });
    return new Response('', { status: 404 });
  };
  const c = new JellyfinClient({ baseUrl: 'http://staffeln.jellyfin.test', deviceId: 'hier', fetch });
  c.token = 't';
  c.userId = 'a1b2c3d4e5f60718293a4b5c6d7e8f90';
  const r = await SC.seriesTarget(c, 'serie');
  assert.equal(r.episode?.Id, 'folge-one');
  assert.equal(r.resume, false, 'die erste Folge beginnt vorn');
  assert.deepEqual(seen.map((p) => p.split('/').pop()), ['NextUp', 'Seasons', 'Episodes']);
});

test('"Abspielen" einer Serie: die naechste Folge an ihrer Stelle; Fehler zaehlen wie leere Antworten', async () => {
  const next = { Id: 'n', Type: 'Episode' };
  const calls = [];
  const client = (o) => ({
    getNextUp: async (...a) => (calls.push(['next', ...a]), o.next()),
    getSeasons: async (...a) => (calls.push(['seasons', ...a]), o.seasons()),
    getEpisodes: async (...a) => (calls.push(['episodes', ...a]), o.episodes())
  });
  assert.deepEqual(await SC.seriesTarget(client({ next: () => [next], seasons: () => [], episodes: () => [] }), 's'), { episode: next, resume: true });
  assert.deepEqual(calls[0], ['next', 1, 's', { full: false }], 'eine Folge genuegt');
  const fail = () => {
    throw new Error('kein Netz');
  };
  assert.deepEqual(await SC.seriesTarget(client({ next: fail, seasons: () => [season(1, 'one')], episodes: () => [{ Id: 'x' }] }), 's'), { episode: { Id: 'x' }, resume: false }, 'ohne Antwort zur naechsten Folge: die erste Folge');
  assert.deepEqual(await SC.seriesTarget(client({ next: () => [], seasons: () => [], episodes: () => [{ Id: 'x' }] }), 's'), { episode: null, resume: false }, 'ohne Staffeln nichts');
  // Ohne Antwort weiss niemand, ob es Folgen gibt: der Fehler geht an den Aufrufer (bis 1.2.126 hiess es dann "Diese Serie hat keine Folgen")
  await assert.rejects(SC.seriesTarget(client({ next: () => [], seasons: fail, episodes: () => [{ Id: 'x' }] }), 's'), /kein Netz/);
  await assert.rejects(SC.seriesTarget(client({ next: () => [], seasons: () => [season(1, 'one')], episodes: fail }), 's'), /kein Netz/);
});

test('"Abspielen" einer Serie holt die Folge gleich mit ihren Mediendateien (full, Apple-App 122.2): eine Folge, MediaSources in den Feldern', async () => {
  const seen = [];
  let nextUp = [{ Id: 'weiter', Type: 'Episode', MediaSources: [{ Id: 'weiter' }] }];
  const fetch = async (url) => {
    const u = new URL(url);
    seen.push({ at: u.pathname.split('/').pop(), sources: (u.searchParams.get('fields') ?? '').split(',').includes('MediaSources'), limit: u.searchParams.get('limit') });
    const json = (body) => new Response(JSON.stringify(body), { status: 200, headers: { 'content-type': 'application/json' } });
    if (u.pathname.endsWith('/Shows/NextUp')) return json({ Items: nextUp });
    if (u.pathname.endsWith('/Seasons')) return json({ Items: [{ Id: 'one', Type: 'Season', IndexNumber: 1 }] });
    // Fehlende Folgen nennt der Server mit, wenn das Konto sie sehen will: abspielen laesst sich nur eine vorhandene
    const missing = u.searchParams.get('isMissing') === 'false' ? [] : [{ Id: 'fehlt', Type: 'Episode', LocationType: 'Virtual' }];
    if (u.pathname.endsWith('/Episodes')) return json({ Items: [...missing, { Id: 'erste', Type: 'Episode', MediaSources: [{ Id: 'erste' }] }] });
    return new Response('', { status: 404 });
  };
  const c = new JellyfinClient({ baseUrl: 'http://staffeln.jellyfin.test', deviceId: 'hier', fetch });
  c.token = 't';
  c.userId = 'a1b2c3d4e5f60718293a4b5c6d7e8f90';
  const a = await SC.seriesTarget(c, 'serie', { full: true });
  assert.deepEqual([a.episode.Id, a.resume, a.episode.MediaSources.length], ['weiter', true, 1]);
  assert.deepEqual(seen, [{ at: 'NextUp', sources: true, limit: '1' }], 'eine Anfrage, mit Mediendateien');
  seen.length = 0;
  nextUp = [];
  const b = await SC.seriesTarget(c, 'serie', { full: true });
  assert.deepEqual([b.episode.Id, b.resume], ['erste', false]);
  assert.deepEqual(seen.at(-1), { at: 'Episodes', sources: true, limit: '1' }, 'ohne naechste Folge: nur die erste Folge, mit Mediendateien');
  seen.length = 0;
  assert.equal((await SC.seriesTarget(c, 'serie')).episode.Id, 'erste');
  assert.deepEqual(seen.map((s) => [s.sources, s.limit]), [[false, '1'], [false, null], [false, null]], 'ohne full wie bisher: Listenfelder, alle Folgen der Staffel');
  assert.deepEqual((await c.getEpisodes('serie', 'one')).map((e) => e.Id), ['erste'], 'auch die Folgenliste der Detailseite nennt nur, was da ist (bis 1.2.128 auch die fehlenden)');
});
