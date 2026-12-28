'use strict';
/**
 * Testserver (tools/mock-server.js): die Steuerung /__debug/... mit den Namen des Apple-Testservers und die Endpunkte, die die
 * Angleichung an die Apple-App braucht (Seerr-Anfragen mit Blaettern und Verwalten, Kontingent, Personen, Trends je Art, Quick Connect
 * fuer andere Geraete, gestellte Sitzungen, Bandbreitenmessung), dazu das Verhalten von Jellyfin und Seerr, auf das sich die Apps verlassen (Gesehen einer
 * Serie, fehlende Folgen, Fassungen und Spuren, Format der Untertitel, vergebene Staffeln). Jeder Schalter mit Gegenprobe.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const { server, TOKEN, USER, SEERR, state, items, resetSeerr, fileTracks } = require('../tools/mock-server');

let base;
test.before(async () => {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
test.after(() => server.close());

const AUTH = { authorization: `MediaBrowser Client="Test", Device="Test", DeviceId="t", Version="1", Token="${TOKEN}"` };
const get = (p, headers = AUTH) => fetch(base + p, { headers });
const post = (p, body, headers = AUTH) => fetch(base + p, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: body ? JSON.stringify(body) : undefined });
const debug = async (p) => (await post(`/__debug/${p}`, null, {})).json();
const firstMovie = () => [...items.values()].find((i) => i.Type === 'Movie');
const movie = (name) => [...items.values()].find((i) => i.Type === 'Movie' && i.Name === name && !i.PartOf);
const series = (name) => [...items.values()].find((i) => i.Type === 'Series' && i.Name === name);
/** Eine Folge aus Staffel 1 von "Harbor Lights". */
const episode = (number) => [...items.values()].find((i) => i.SeriesName === 'Harbor Lights' && i.ParentIndexNumber === 1 && i.IndexNumber === number);
const listOf = async (p) => (await (await get(p)).json()).Items;

async function seerrLogin() {
  const r = await post('/api/v1/auth/jellyfin', { username: 'demo', password: 'demo' }, {});
  assert.equal(r.status, 200);
  const cookie = /connect\.sid=[^;]+/.exec(r.headers.get('set-cookie'))[0];
  return { cookie };
}
const sget = (p, s) => fetch(`${base}/api/v1${p}`, { headers: { cookie: s.cookie } });
const spost = (p, body, s, extra = {}) => fetch(`${base}/api/v1${p}`, { method: 'POST', headers: { 'content-type': 'application/json', cookie: s.cookie, ...extra }, body: body ? JSON.stringify(body) : undefined });
const sput = (p, body, s) => fetch(`${base}/api/v1${p}`, { method: 'PUT', headers: { 'content-type': 'application/json', cookie: s.cookie }, body: JSON.stringify(body) });
const sdel = (p, s) => fetch(`${base}/api/v1${p}`, { method: 'DELETE', headers: { cookie: s.cookie } });

test('Steuerung: state nennt Protokoll, Stoerungen und Seerr-Zaehler', async () => {
  await debug('reset?seerr=1');
  const s = await (await get('/__debug/state', {})).json();
  assert.ok(Array.isArray(s.log));
  assert.equal(s.expired, false);
  assert.equal(s.listsHeld, false);
  assert.equal(s.seerr.mode, 'ok');
  assert.equal(s.seerr.tmdbRequests, 0);
  assert.equal(s.seerr.permissions, 1072);
  const bad = await post('/__debug/unbekannt', null, {});
  assert.equal(bad.status, 404);
});

test('delay?lists=hold haelt Listen fest, bis der Test sie freigibt; Gegenprobe ohne hold sofort', async () => {
  await debug('delay?lists=hold');
  let done = false;
  const pending = get('/Items?limit=1').then((r) => {
    done = true;
    return r;
  });
  await new Promise((r) => setTimeout(r, 250));
  assert.equal(done, false, 'Liste darf noch nicht antworten');
  const st = await (await get('/__debug/state', {})).json();
  assert.equal(st.listsHeld, true);
  await debug('delay?lists=0');
  assert.equal((await pending).status, 200);
  const t0 = Date.now();
  assert.equal((await get('/Items?limit=1')).status, 200);
  assert.ok(Date.now() - t0 < 1000);
  assert.equal((await post('/__debug/delay?lists=abc', null, {})).status, 400);
});

test('delay?images=hold haelt Bilder fest, bis der Test sie freigibt; Listen laufen weiter; fault?clear=1 gibt auch frei', async () => {
  const img = `/Items/${firstMovie().Id}/Images/Primary`;
  await debug('delay?images=hold');
  let done = false;
  const pending = get(img, {}).then((r) => {
    done = true;
    return r;
  });
  await new Promise((r) => setTimeout(r, 250));
  assert.equal(done, false, 'Bild darf noch nicht antworten');
  assert.equal((await get('/Items?limit=1')).status, 200, 'Listen haelt das Tor der Bilder nicht fest');
  assert.equal((await (await get('/__debug/state', {})).json()).imagesHeld, true);
  await debug('delay?images=0');
  assert.equal((await pending).status, 200);
  const t0 = Date.now();
  assert.equal((await get(img, {})).status, 200);
  assert.ok(Date.now() - t0 < 1000, 'Gegenprobe: ohne hold sofort');
  await debug('delay?images=hold');
  const again = get(img, {});
  await debug('fault?clear=1');
  assert.equal((await again).status, 200);
  assert.equal((await (await get('/__debug/state', {})).json()).imagesHeld, false);
});

test('delay?lists=<s> bremst alle Listen, fault?clear=1 schaltet es ab', async () => {
  await debug('delay?lists=0.3');
  for (const p of ['/Items?limit=1', '/UserItems/Resume', '/Shows/NextUp']) {
    const t0 = Date.now();
    assert.equal((await get(p)).status, 200);
    assert.ok(Date.now() - t0 >= 280, `${p} verzoegert`);
  }
  await debug('fault?clear=1');
  const t0 = Date.now();
  await get('/Shows/NextUp');
  assert.ok(Date.now() - t0 < 250);
});

test('fault?lists=500&count=1 laesst genau eine Liste scheitern; invalid, empty, drop; Bilder getrennt', async () => {
  await debug('fault?lists=500&count=1');
  assert.equal((await get('/Items?limit=1')).status, 500);
  assert.equal((await get('/Items?limit=1')).status, 200, 'die zweite Antwort ist wieder gut');
  await debug('fault?lists=invalid');
  const inv = await get('/Items?limit=1');
  await assert.rejects(inv.json());
  await debug('fault?lists=empty');
  assert.equal(await (await get('/Items?limit=1')).text(), '');
  await debug('fault?lists=drop&count=1');
  await assert.rejects(get('/Items?limit=1'));
  await debug('fault?lists=off');
  assert.equal((await get('/Items?limit=1')).status, 200);
  await debug('fault?images=503&count=1');
  const img = `/Items/${firstMovie().Id}/Images/Primary`;
  assert.equal((await get(img, {})).status, 503);
  assert.equal((await get(img, {})).status, 200);
  assert.equal((await post('/__debug/fault?lists=teapot', null, {})).status, 400);
  await debug('fault?clear=1');
});

test('fault?plan=&segments=&parts= trifft nur die Anfragen rund um die Wiedergabe, je Art fuer sich gezaehlt', async () => {
  const id = firstMovie().Id;
  const asks = [() => post(`/Items/${id}/PlaybackInfo`, {}), () => get(`/MediaSegments/${id}`), () => get(`/Videos/${id}/AdditionalParts`)];
  await debug('fault?plan=503&segments=500&parts=502&count=1');
  assert.equal((await get('/Items?limit=1')).status, 200, 'Listen antworten weiter');
  assert.deepEqual(await Promise.all(asks.map(async (ask) => (await ask()).status)), [503, 500, 502]);
  assert.deepEqual(await Promise.all(asks.map(async (ask) => (await ask()).status)), [200, 200, 200]);
});

test('fault?latest=&items= trifft nur die Neuzugaenge bzw. Eintraege nach Kennung', async () => {
  const one = `/Items?ids=${firstMovie().Id}`;
  await debug('fault?latest=500&items=503&count=1');
  assert.equal((await get('/Items?limit=1')).status, 200, 'eine Liste ohne Kennungen');
  assert.deepEqual([(await get('/Items/Latest')).status, (await get(one)).status], [500, 503]);
  assert.deepEqual([(await get('/Items/Latest')).status, (await get(one)).status], [200, 200]);
});

test('fault?reports=503: das Ende der Wiedergabe kommt an, der Server merkt sich die Stelle nicht', async () => {
  await debug('reset?all=1');
  const movie = [...items.values()].find((i) => i.Type === 'Movie' && !state.progress.has(i.Id));
  const stopped = () => post('/Sessions/Playing/Stopped', { ItemId: movie.Id, PositionTicks: 5e9 });
  await debug('fault?reports=503&count=1');
  assert.equal((await stopped()).status, 503);
  assert.equal(state.progress.has(movie.Id), false);
  assert.equal(state.log.filter((l) => l.at === '/Sessions/Playing/Stopped').length, 1, 'steht im Protokoll');
  assert.equal((await stopped()).status, 204);
  assert.equal(state.progress.get(movie.Id), 5e9);
  await debug('reset?all=1');
});

test('Untertitel: Format der Datei wie Jellyfin aus dem Geraeteprofil, srt und WebVTT; fault und delay treffen nur sie', async () => {
  const movie = firstMovie();
  const external = async (formats) => {
    const DeviceProfile = { SubtitleProfiles: formats.map((Format) => ({ Format, Method: 'External' })) };
    const plan = await (await post(`/Items/${movie.Id}/PlaybackInfo`, { DeviceProfile })).json();
    return plan.MediaSources[0].MediaStreams.find((s) => s.IsExternal).DeliveryUrl;
  };
  assert.match(await external(['vtt', 'srt']), /Stream\.srt$/, 'der Codec der Spur geht vor');
  assert.match(await external(['webvtt', 'ass']), /Stream\.webvtt$/, 'sonst das erste Textformat des Profils, mit dem Namen aus dem Profil');
  assert.match(await external(['pgssub', 'vtt']), /Stream\.vtt$/, 'ein Bildformat liefert keinen Text');
  assert.match(await external([]), /Stream\.srt$/);
  const DeviceProfile = { SubtitleProfiles: [{ Format: 'subrip', Method: 'External' }] };
  const converted = await plan(movie.Id, { EnableDirectPlay: false, MediaSourceId: movie.Id, SubtitleStreamIndex: 3, DeviceProfile });
  const inside = converted.MediaStreams.find((s) => s.Index === 3);
  assert.match(inside.DeliveryUrl, /\/Subtitles\/3\/0\/Stream\.subrip\?ApiKey=/, 'umgewandelt kommt auch eine Spur aus der Datei als eigene');

  const file = (ext) => get(`/Videos/${movie.Id}/${movie.Id}/Subtitles/6/0/Stream.${ext}`);
  assert.match(await (await file('subrip')).text(), /^1\n00:00:00,000 --> 00:00:04,000\n/);
  for (const ext of ['vtt', 'webvtt']) {
    const r = await file(ext);
    assert.equal(r.headers.get('content-type'), 'text/vtt');
    assert.match(await r.text(), /^WEBVTT\n\n1\n00:00:00\.000 --> 00:00:04\.000\n/);
  }
  assert.equal((await file('ass')).status, 400);

  await debug('fault?subtitles=503&count=1');
  assert.equal((await file('srt')).status, 503);
  await debug('delay?subtitles=hold');
  let done = false;
  const pending = file('srt').then((r) => {
    done = true;
    return r.status;
  });
  await new Promise((r) => setTimeout(r, 200));
  assert.equal(done, false);
  await debug('fault?clear=1');
  assert.equal(await pending, 200);
});

test('Gesehen an Serie, Staffel und Kollektion gilt fuer alles darin; die Zahl der ungesehenen und "gesehen" folgen daraus', async () => {
  await debug('reset?all=1');
  const show = series('Harbor Lights');
  const seasons = await listOf(`/Shows/${show.Id}/Seasons`);
  const data = async (id) => (await listOf(`/Items?ids=${id}`))[0].UserData;
  const mark = (id, method) => fetch(`${base}/UserPlayedItems/${id}`, { method, headers: AUTH });
  assert.equal((await data(show.Id)).UnplayedItemCount, 20);
  const first = (await listOf(`/Shows/${show.Id}/Episodes?seasonId=${seasons[0].Id}`))[0];
  state.progress.set(first.Id, 1);
  await mark(seasons[0].Id, 'POST');
  assert.deepEqual([(await data(seasons[0].Id)).Played, (await data(first.Id)).Played, (await data(show.Id)).Played, (await data(show.Id)).UnplayedItemCount], [true, true, false, 15]);
  assert.equal(state.progress.has(first.Id), false, 'die Stelle ist weg');
  await mark(show.Id, 'POST');
  assert.equal((await data(show.Id)).Played, true);
  assert.ok(!(await listOf('/Items?includeItemTypes=Series&filters=IsUnplayed')).some((i) => i.Id === show.Id));
  await mark(first.Id, 'DELETE');
  assert.deepEqual([(await data(show.Id)).Played, (await data(seasons[0].Id)).UnplayedItemCount, (await data(seasons[1].Id)).Played], [false, 1, true]);
  await debug('collections?on=1');
  const sea = (await listOf('/Items?includeItemTypes=BoxSet')).find((i) => i.Name === 'Abenteuer auf See');
  assert.deepEqual([(await data(sea.Id)).Played, (await data(sea.Id)).UnplayedItemCount], [false, 3], 'zwei Filme und eine Folge der Serie darin');
  await mark(sea.Id, 'POST');
  assert.deepEqual([(await data(sea.Id)).Played, (await data(sea.Id)).UnplayedItemCount, (await data(show.Id)).Played, (await data(movie('Iron Meridian').Id)).Played], [true, 0, true, true]);
  await debug('reset?all=1');
});

test('seasons: Extras vorn, fehlende Folgen nur ohne isMissing=false, eine Staffel ohne eigenen Ordner bleibt; ChildCount der Neuzugaenge zaehlt Folgen', async () => {
  await debug('reset?all=1');
  const show = series('Harbor Lights');
  const numbers = async (q = '') => (await listOf(`/Shows/${show.Id}/Seasons${q}`)).map((s) => s.IndexNumber);
  const count = async (q = '') => (await listOf(`/Shows/${show.Id}/Episodes${q}`)).length;
  assert.deepEqual([await numbers(), await count()], [[1, 2, 3, 4], 20]);
  await debug('seasons?extras=1&missing=1');
  assert.deepEqual([await numbers(), await count()], [[0, 1, 2, 3, 4, 5], 23]);
  assert.deepEqual([await numbers('?isMissing=false'), await count('?isMissing=false')], [[0, 1, 2, 3, 4], 21]);
  const seasons = await listOf(`/Shows/${show.Id}/Seasons?isMissing=false`);
  assert.equal(seasons.at(-1).LocationType, 'Virtual', 'Staffel 4 hat keinen eigenen Ordner, aber Folgen');
  const gone = (await listOf(`/Shows/${show.Id}/Episodes?seasonId=${seasons[1].Id}`)).at(-1);
  assert.deepEqual([gone.IndexNumber, gone.LocationType, gone.Missing], [6, 'Virtual', undefined]);
  assert.deepEqual((await (await post(`/Items/${gone.Id}/PlaybackInfo`, {})).json()).MediaSources, [], 'nichts abzuspielen');
  assert.equal((await listOf(`/Items?ids=${show.Id}`))[0].UserData.UnplayedItemCount, 21, 'fehlende Folgen zaehlen nicht');
  assert.equal((await listOf(`/Shows/NextUp?seriesId=${show.Id}`))[0].ParentIndexNumber, 1, 'nie mit den Extras');
  const hits = async (q) => (await listOf(`/Items?searchTerm=harbor&includeItemTypes=Episode&limit=100${q}`)).length;
  assert.deepEqual([await hits(''), await hits('&isMissing=false')], [23, 21]);
  const latest = await (await get('/Items/Latest?includeItemTypes=Series,Movie')).json();
  assert.deepEqual([latest.find((i) => i.Id === show.Id).ChildCount, latest.find((i) => i.Type === 'Movie').ChildCount], [21, 0]);
  await debug('reset?all=1');
  assert.deepEqual([await numbers(), await count()], [[1, 2, 3, 4], 20]);
  assert.equal((await listOf(`/Shows/${show.Id}/Seasons`)).at(-1).LocationType, undefined);
});

/** Die Spuren einer Datei in Kurzform: Nummer, Sprache, dazu "extern", "erzwungen", "Bild" und der Titel; das Video fehlt. */
function spoken(source) {
  const words = (s) => [s.Type === 'Audio' ? 'Ton' : 'Text', s.Language, s.IsExternal && 'extern', s.IsForced && 'erzwungen', s.Codec === 'pgssub' && 'Bild', s.Title];
  return source.MediaStreams.filter((s) => s.Type !== 'Video').map((s) => `${s.Index} ${words(s).filter(Boolean).join(' ')}`);
}
const detail = async (id) => (await get(`/Items/${id}`)).json();
const plan = async (id, body) => (await (await post(`/Items/${id}/PlaybackInfo`, body)).json()).MediaSources[0];
const report = (path, body) => post(`/Sessions/Playing${path}`, body);

test('variants: dieselbe Spur hat in jeder Datei eine andere Nummer; Dateien daneben zaehlen zuerst, Ausgeblendetes hinterlaesst eine Luecke', async () => {
  await debug('reset?all=1');
  const film = movie('Iron Meridian');
  assert.equal((await detail(film.Id)).MediaSources.length, 1);
  await debug('variants?on=1');
  const [uhd, fhd] = (await detail(film.Id)).MediaSources;
  assert.deepEqual([uhd.Id, uhd.Name, fhd.Name, uhd.DefaultAudioStreamIndex, fhd.DefaultAudioStreamIndex], [film.Id, '4K', '1080p', 1, 1]);
  assert.ok(uhd.Size > fhd.Size && uhd.Bitrate > fhd.Bitrate);
  assert.deepEqual(spoken(uhd), ['1 Ton eng', '2 Ton ger', '3 Text eng', '4 Text ger Bild', '5 Text ger erzwungen', '6 Text ger extern']);
  assert.deepEqual(spoken(fhd), ['1 Ton ger', '2 Ton eng', '3 Text ger erzwungen', '4 Text eng', '5 Text ger Bild']);

  const languages = async (number) => (await detail(episode(number).Id)).MediaSources.map((s) => spoken(s).filter((t) => t.includes('Ton')));
  assert.deepEqual(await languages(1), [['1 Ton ger', '2 Ton eng'], ['1 Ton eng', '2 Ton ger']]);
  assert.deepEqual(await languages(2), [['1 Ton ger Kommentar', '2 Ton ger'], ['1 Ton ger']], 'Folge 2 hat kein Englisch');
  assert.deepEqual(await languages(3), [['1 Ton ger', '2 Ton eng Commentary', '3 Ton eng']]);

  const [two] = await listOf(`/Videos/${movie('Paper Moons').Id}/AdditionalParts`);
  assert.deepEqual([spoken((await detail(movie('Paper Moons').Id)).MediaSources[0])[1], spoken(two.MediaSources[0])[0]], ['2 Ton ger', '1 Ton ger']);

  const beside = (await detail(movie('Neon Harbor').Id)).MediaSources[0];
  assert.deepEqual(spoken(beside).slice(0, 4), ['0 Text ger extern', '1 Text ger extern Bild', '2 Ton spa extern', '4 Ton eng']);
  assert.equal(beside.DefaultAudioStreamIndex, 4);
  const lighthouse = movie('The Last Lighthouse');
  assert.deepEqual(spoken((await detail(lighthouse.Id)).MediaSources[0]), ['1 Ton eng', '2 Ton ger', '3 Text ger', '5 Text eng']);
  const inFile = fileTracks();
  const codecs = ['truehd', 'ac3', 'subrip', 'hdmv_pgs_subtitle', 'subrip', 'hdmv_pgs_subtitle'];
  assert.deepEqual(inFile[lighthouse.Id].map((t) => t.codec), codecs, 'in der Datei stecken auch die ausgeblendeten');
  assert.deepEqual(inFile[beside.Id].map((t) => t.lang), ['eng', 'ger', 'eng', 'ger'], 'ohne die Dateien daneben');
  await debug('variants?on=0');
  assert.equal((await detail(film.Id)).MediaSources.length, 1, 'Gegenprobe: ohne den Schalter eine Datei');
});

test('PlaybackInfo: Spurnummern gelten nur mit ihrer Fassung; Ton und Bilduntertitel aus einer eigenen Datei kommen umgewandelt an', async () => {
  await debug('reset?all=1');
  await debug('variants?on=1');
  const [uhd, fhd] = (await detail(movie('Iron Meridian').Id)).MediaSources;
  const chosen = async (body) => {
    const source = await plan(uhd.Id, body);
    return [source.Id, source.DefaultAudioStreamIndex, source.DefaultSubtitleStreamIndex, source.SupportsDirectPlay];
  };
  assert.deepEqual(await chosen({ MediaSourceId: fhd.Id, AudioStreamIndex: 2, SubtitleStreamIndex: 4 }), [fhd.Id, 2, 4, true]);
  assert.deepEqual(await chosen({ AudioStreamIndex: 2, SubtitleStreamIndex: 3 }), [uhd.Id, 1, -1, true], 'ohne Fassung zaehlt die Vorgabe');
  const converted = await plan(uhd.Id, { AudioStreamIndex: 2, EnableDirectPlay: false });
  assert.match(converted.TranscodingUrl, /AudioStreamIndex=1&/);

  const beside = movie('Neon Harbor').Id;
  const spanish = await plan(beside, { MediaSourceId: beside, AudioStreamIndex: 2 });
  assert.equal(spanish.SupportsDirectPlay, false);
  assert.match(spanish.TranscodingUrl, /AudioStreamIndex=2&.*TranscodeReasons=AudioIsExternal/);
  const pictures = await plan(beside, { MediaSourceId: beside, AudioStreamIndex: 4, SubtitleStreamIndex: 1 });
  assert.match(pictures.TranscodingUrl, /SubtitleStreamIndex=1&.*TranscodeReasons=SubtitleCodecNotSupported/);
  assert.equal(pictures.MediaStreams[1].DeliveryUrl, undefined);
  const text = await plan(beside, { MediaSourceId: beside, AudioStreamIndex: 4, SubtitleStreamIndex: 0 });
  assert.deepEqual([text.SupportsDirectPlay, /Subtitles\/0\/0\/Stream/.test(text.MediaStreams[0].DeliveryUrl)], [true, true]);
  const unwanted = await plan(beside, { MediaSourceId: beside, AudioStreamIndex: 2, EnableTranscoding: false });
  assert.deepEqual([unwanted.SupportsDirectPlay, unwanted.TranscodingUrl], [false, spanish.TranscodingUrl], 'den Umwandler nennt er trotzdem');
  await debug('limits?convert=0');
  const refused = await plan(beside, { MediaSourceId: beside, AudioStreamIndex: 2 });
  assert.deepEqual([refused.SupportsDirectPlay, refused.TranscodingUrl], [false, undefined], 'das Konto darf nicht umwandeln lassen');
  assert.equal((await plan(beside, { MediaSourceId: beside, AudioStreamIndex: 4 })).SupportsDirectPlay, true);
  await debug('limits?clear=1');
  await debug('reset?all=1');
});

test('variants: der Server merkt sich Spuren und Stelle am Titel und nennt die Nummern in jeder Fassung, die sie hat; ohne den Schalter nichts davon', async () => {
  await debug('reset?all=1');
  const film = movie('Iron Meridian');
  const defaults = async (id = film.Id) => (await detail(id)).MediaSources.map((s) => [s.Name, s.DefaultAudioStreamIndex, s.DefaultSubtitleStreamIndex]);
  const progress = (body) => report('/Progress', { ItemId: film.Id, PositionTicks: film.RunTimeTicks * 0.3, ...body });
  await progress({ AudioStreamIndex: 2, SubtitleStreamIndex: 3 });
  assert.deepEqual([(await defaults())[0].slice(1), state.progress.get(film.Id)], [[1, -1], undefined]);

  await debug('variants?on=1');
  const [, fhd] = (await detail(film.Id)).MediaSources;
  await report('', { ItemId: film.Id, MediaSourceId: fhd.Id });
  assert.ok((await detail(film.Id)).UserData.LastPlayedDate, 'schon der Start zaehlt');
  await progress({ MediaSourceId: fhd.Id, AudioStreamIndex: 2, SubtitleStreamIndex: 6 });
  assert.deepEqual(await defaults(), [['4K', 2, 6], ['1080p', 2, -1]], 'Nummer 6 gibt es nur in 4K');
  await progress({ MediaSourceId: fhd.Id, SubtitleStreamIndex: -1 });
  assert.deepEqual(await defaults(), [['4K', 2, -1], ['1080p', 2, -1]], 'aus ist auch eine Wahl; der Ton bleibt gemerkt');
  assert.equal((await detail(film.Id)).UserData.PlaybackPositionTicks, film.RunTimeTicks * 0.3);
  assert.equal((await (await get('/__debug/state', {})).json()).tracks[film.Id].audio, 2);
  await debug('reset?all=1');
  await debug('variants?on=1');
  assert.deepEqual(await defaults(), [['4K', 1, -1], ['1080p', 1, -1]]);
  await debug('reset?all=1');
});

test('beside: eine neue Untertiteldatei rueckt alle Nummern der Fassung nach, die gemerkten des Servers nicht; die Fassung heisst weiter gleich', async () => {
  await debug('reset?all=1');
  await debug('variants?on=1&jellyfin=12');
  const film = movie('The Last Lighthouse');
  const source = async () => (await detail(film.Id)).MediaSources[0];
  await report('/Progress', { ItemId: film.Id, MediaSourceId: film.Id, PositionTicks: 0, AudioStreamIndex: 2, SubtitleStreamIndex: 5 });
  const before = await source();
  assert.deepEqual([spoken(before), before.DefaultAudioStreamIndex, before.DefaultSubtitleStreamIndex], [['1 Ton eng', '2 Ton ger', '3 Text ger', '5 Text eng'], 2, 5]);
  await debug(`beside?id=${film.Id}&lang=ara`);
  const after = await source();
  assert.deepEqual(spoken(after), ['0 Text ara extern', '2 Ton eng', '3 Ton ger', '4 Text ger', '6 Text eng']);
  assert.deepEqual([after.Id, after.DefaultAudioStreamIndex, after.DefaultSubtitleStreamIndex], [before.Id, 2, -1], '2 ist jetzt Englisch, 5 gibt es nicht mehr');
  const asked = await plan(film.Id, { MediaSourceId: film.Id, AudioStreamIndex: 3, SubtitleStreamIndex: 0 });
  assert.match(asked.MediaStreams[0].DeliveryUrl, /\/Subtitles\/0\/0\/Stream/);
  assert.equal(asked.DefaultAudioStreamIndex, 3);
  await debug(`beside?id=${film.Id}`);
  assert.deepEqual(spoken(await source()), spoken(before));

  const [uhd] = (await detail(movie('Iron Meridian').Id)).MediaSources;
  await debug(`beside?id=${uhd.Id}&lang=ara,fre`);
  const moved = await plan(uhd.Id, { MediaSourceId: uhd.Id });
  assert.deepEqual(spoken(moved).slice(-1), ['8 Text ger extern']);
  assert.match(moved.MediaStreams.at(-1).DeliveryUrl, /\/Subtitles\/8\/0\//, 'die Adresse traegt die neue Nummer');
  assert.deepEqual(spoken((await detail(uhd.Id)).MediaSources[1])[0], '1 Ton ger', 'die andere Fassung bleibt, wie sie war');
  await debug('reset?all=1');
});

test('variants?jellyfin=12: jede Fassung hat eigene Stelle und Spuren und ist ein eigener Eintrag, der in keiner Liste nach Kennungen steht', async () => {
  await debug('reset?all=1');
  await debug('variants?on=1&jellyfin=12');
  const film = movie('Iron Meridian');
  const [uhd, fhd] = (await detail(film.Id)).MediaSources;
  const at = (share) => Math.round(film.RunTimeTicks * share);
  const watch = async (MediaSourceId, share, tracks = {}) => {
    await report('', { ItemId: film.Id, MediaSourceId });
    await report('/Progress', { ItemId: film.Id, MediaSourceId, PositionTicks: at(share), ...tracks });
    await report('/Stopped', { ItemId: film.Id, MediaSourceId, PositionTicks: at(share) });
  };
  await watch(fhd.Id, 0.3, { AudioStreamIndex: 2, SubtitleStreamIndex: 4 });
  const main = await detail(film.Id);
  assert.deepEqual(main.MediaSources.map((s) => s.Name), ['1080p', '4K'], 'die zuletzt gespielte steht vorn');
  assert.deepEqual(main.MediaSources.map((s) => s.DefaultAudioStreamIndex), [1, 1], 'die Spuren nennt nur ihr eigener Eintrag');
  assert.deepEqual([main.UserData.PlaybackPositionTicks, !!main.UserData.LastPlayedDate, main.Width], [0, true, 1920]);
  assert.equal(main.MediaStreams[1].IsOriginal, false);
  const own = await detail(fhd.Id);
  const [first] = own.MediaSources;
  assert.deepEqual([own.Id, own.Name, own.UserData.PlaybackPositionTicks], [fhd.Id, 'Iron Meridian', at(0.3)]);
  assert.deepEqual([first.Id, first.DefaultAudioStreamIndex, first.DefaultSubtitleStreamIndex], [fhd.Id, 2, 4]);
  assert.deepEqual([await listOf(`/Items?ids=${fhd.Id}`), (await listOf(`/Items?ids=${film.Id}`)).length], [[], 1]);
  assert.equal((await plan(fhd.Id, {})).Id, fhd.Id, 'ohne Angabe die Fassung des Eintrags');

  const resumed = async () => (await listOf('/UserItems/Resume')).filter((i) => i.Name === film.Name).map((i) => i.Id);
  assert.deepEqual(await resumed(), [fhd.Id]);
  await watch(uhd.Id, 0.2);
  assert.deepEqual(await resumed(), [film.Id], 'von zwei angefangenen die letzte');
  await watch(uhd.Id, 0.03);
  assert.deepEqual([state.progress.has(uhd.Id), await resumed()], [false, [fhd.Id]], 'unter 5 % ist nichts angefangen');
  await watch(uhd.Id, 0.95);
  assert.deepEqual([state.played.has(film.Id), state.played.has(fhd.Id), await resumed()], [true, true, []], 'eine zu Ende, alle gesehen');
  await debug('variants?on=1');
  assert.equal((await listOf(`/Items?ids=${fhd.Id}`))[0].Id, fhd.Id, 'Gegenprobe: bis 10.11 nennt auch die Liste den Eintrag');
  await debug('reset?all=1');
});

test('variants?jellyfin=12: "Als Naechstes" bleibt in der Fassung gleichen Namens, startItemId einer Fassung beginnt bei ihrer Folge', async () => {
  await debug('reset?all=1');
  await debug('variants?on=1&jellyfin=12');
  const show = series('Harbor Lights').Id;
  const [one, two, three] = [1, 2, 3].map(episode);
  const next = async () => (await listOf(`/Shows/NextUp?seriesId=${show}&fields=MediaSources`))[0];
  const finish = (ItemId, MediaSourceId) => report('/Stopped', { ItemId, MediaSourceId, PositionTicks: one.RunTimeTicks * 0.99 });
  const other = async (item) => (await detail(item.Id)).MediaSources.find((s) => s.Name === '1080p').Id;
  await finish(one.Id, one.Id);
  assert.equal((await next()).Id, two.Id);
  await finish(one.Id, await other(one));
  assert.deepEqual([(await next()).Id, (await next()).MediaSources[0].Name], [await other(two), '1080p']);
  await finish(two.Id, await other(two));
  assert.equal((await next()).Id, three.Id, 'nur eine Fassung: der Titel selbst');
  assert.deepEqual((await listOf(`/Shows/${show}/Episodes?startItemId=${await other(two)}&limit=2`)).map((e) => e.Id), [two.Id, three.Id]);
  await debug('reset?all=1');
});

test('redirect leitet eine Adresse um, auch den Steuerkanal; server gibt einer Adresse eine andere Kennung; die uebrigen bleiben', async () => {
  const port = server.address().port;
  const other = `http://localhost:${port}`;
  const info = (from, init) => fetch(`${from}/System/Info/Public?x=1`, init);
  await debug(`redirect?host=localhost:${port}&to=${encodeURIComponent(`${base}/`)}`);
  const r = await info(other, { redirect: 'manual' });
  assert.deepEqual([r.status, r.headers.get('location')], [301, `${base}/System/Info/Public?x=1`]);
  assert.equal((await info(other)).url, `${base}/System/Info/Public?x=1`);
  assert.equal((await info(base, { redirect: 'manual' })).status, 200);
  const upgrade = await new Promise((resolve, reject) => {
    const req = require('node:http').get(`${other}/socket`, { headers: { connection: 'Upgrade', upgrade: 'websocket', 'sec-websocket-key': 'x' } });
    req.on('response', (res) => (res.resume(), resolve(res)));
    req.on('upgrade', () => reject(new Error('nicht umgeleitet')));
    req.on('error', reject);
  });
  assert.deepEqual([upgrade.statusCode, upgrade.headers.location], [301, `${base}/socket`]);
  assert.equal((await post('/__debug/redirect?host=x', null, {})).status, 400);

  await debug('redirect?clear=1');
  const id = async (from) => (await (await info(from)).json()).Id;
  const usual = await id(base);
  await debug(`server?host=localhost:${port}&id=anderer`);
  assert.deepEqual([await id(other), await id(base)], ['anderer', usual]);
  const login = await (await fetch(`${other}/Users/AuthenticateByName`, { method: 'POST', body: JSON.stringify({ Username: 'demo', Pw: 'demo' }) })).json();
  assert.deepEqual([login.ServerId, login.User.ServerId, login.User.Id], ['anderer', 'anderer', USER.Id]);
  const me = (from, token) => fetch(`${from}/Users/Me`, { headers: { authorization: `MediaBrowser DeviceId="t", Token="${token}"` } });
  assert.deepEqual([(await me(other, TOKEN)).status, (await me(base, login.AccessToken)).status], [401, 401], 'jeder Server kennt nur seine eigenen Anmeldungen');
  assert.equal((await (await me(other, login.AccessToken)).json()).ServerId, 'anderer');
  await debug('reset');
  assert.equal(await id(other), usual, 'reset nimmt beides zurueck');
});

test('expire: die Anmeldung ist abgelaufen, die naechste bekommt ein neues Token, das alte bleibt ungueltig', async () => {
  const login = async () => (await (await fetch(`${base}/Users/AuthenticateByName`, { method: 'POST', body: JSON.stringify({ Username: 'demo', Pw: 'demo' }) })).json()).AccessToken;
  const status = async (token, path = '/Users/Me', method = 'GET') =>
    (await fetch(`${base}${path}`, { method, headers: { authorization: `MediaBrowser DeviceId="g1", Token="${token}"` } })).status;
  await debug('reset');
  assert.equal(await login(), TOKEN);
  await debug('expire');
  assert.equal(await status(TOKEN), 401);
  const fresh = await login();
  assert.notEqual(fresh, TOKEN);
  assert.equal(await login(), fresh, 'solange sie gilt, dieselbe');
  assert.deepEqual([await status(fresh), await status(TOKEN)], [200, 401]);
  assert.equal(await status(fresh, '/Sessions/Logout', 'POST'), 204);
  const out = state.log.filter((l) => l.at === '/Sessions/Logout').at(-1);
  assert.deepEqual([out.deviceId, out.token], ['g1', fresh]);
  await debug('reset');
  assert.deepEqual([await login(), await status(TOKEN)], [TOKEN, 200], 'reset: wie beim Start');
});

test('delay?auth=<s> bremst die Anmeldung mit Passwort, auch bei Seerr', async () => {
  await debug('delay?auth=0.3');
  let t0 = Date.now();
  await post('/Users/AuthenticateByName', { Username: 'demo', Pw: 'demo' }, {});
  assert.ok(Date.now() - t0 >= 280);
  t0 = Date.now();
  await seerrLogin();
  assert.ok(Date.now() - t0 >= 280);
  await debug('fault?clear=1');
});

test('Quick Connect: hold haelt zurueck, Authorize eines anderen Geraets bestaetigt, Code nie im Protokoll', async () => {
  await debug('reset');
  await debug('quickconnect?hold=1');
  await post('/QuickConnect/Initiate', null, {});
  for (let i = 0; i < 3; i++) assert.equal((await (await get('/QuickConnect/Connect?secret=mock-secret', {})).json()).Authenticated, false);
  assert.equal((await post('/QuickConnect/Authorize?code=482913&userId=x', null, {})).status, 401, 'nur angemeldet');
  assert.equal((await post('/QuickConnect/Authorize?code=000000&userId=x')).status, 404, 'falscher Code');
  const ok = await post('/QuickConnect/Authorize?code=482913&userId=x');
  assert.equal(ok.status, 200);
  assert.equal(await ok.json(), true);
  assert.equal((await (await get('/QuickConnect/Connect?secret=mock-secret', {})).json()).Authenticated, true);
  assert.equal((await post('/QuickConnect/Authorize?code=482913&userId=x')).status, 500, 'schon bestaetigt');
  assert.ok(!JSON.stringify(state.log).includes('482913'), 'Code steht nicht im Protokoll');
  await debug('quickconnect?gone=1');
  assert.equal((await get('/QuickConnect/Connect?secret=mock-secret', {})).status, 404);
  await debug('quickconnect?gone=0&disabled=1&hold=0');
  assert.equal(await (await get('/QuickConnect/Enabled', {})).json(), false);
  assert.equal((await post('/QuickConnect/Initiate', null, {})).status, 401);
  assert.equal((await post('/QuickConnect/Authorize?code=482913&userId=x')).status, 401);
  await debug('fault?clear=1');
  assert.equal(await (await get('/QuickConnect/Enabled', {})).json(), true);
  // Gegenprobe: ohne hold bestaetigt der Server wie bisher bei der zweiten Abfrage
  await post('/QuickConnect/Initiate', null, {});
  assert.equal((await (await get('/QuickConnect/Connect', {})).json()).Authenticated, false);
  assert.equal((await (await get('/QuickConnect/Connect', {})).json()).Authenticated, true);
});

test('delay?quickconnect=hold haelt die Abfrage der Bestaetigung fest', async () => {
  await debug('delay?quickconnect=hold');
  let done = false;
  const pending = get('/QuickConnect/Connect?secret=mock-secret', {}).then((r) => {
    done = true;
    return r.status;
  });
  await new Promise((r) => setTimeout(r, 200));
  assert.equal(done, false);
  assert.equal((await get('/QuickConnect/Enabled', {})).status, 200, 'nur diese Abfrage');
  await debug('delay?quickconnect=0');
  assert.equal(await pending, 200);
});

test('session: gestellte Wiedergabe eines anderen Geraets, Stopp merkt sich die Stelle', async () => {
  await debug('session?clear=1');
  const movie = firstMovie();
  const made = await debug(`session?device=Wohnzimmer%20TV&item=${movie.Id}&at=120&client=Jellycloud`);
  assert.equal(made.sessions, 1);
  const list = await (await get('/Sessions')).json();
  assert.equal(list.length, 1);
  assert.equal(list[0].DeviceName, 'Wohnzimmer TV');
  assert.equal(list[0].Client, 'Jellycloud');
  assert.equal(list[0].NowPlayingItem.Id, movie.Id);
  assert.ok(list[0].PlayState.PositionTicks >= 120 * 10_000_000);
  const stop = await post(`/Sessions/${list[0].Id}/Playing/Stop`);
  assert.equal(stop.status, 204);
  assert.ok(state.progress.get(movie.Id) >= 120 * 10_000_000);
  assert.ok(state.log.some((l) => l.at === 'RemoteStop'));
  await debug('session?clear=1');
  // Gegenprobe: ohne gestellte Sitzung bleibt /Sessions wie bisher der Verwaltung vorbehalten
  assert.equal((await get('/Sessions')).status, 403);
  assert.equal((await post('/__debug/session?item=unbekannt', null, {})).status, 400);
});

test('limits stellt Heimnetz oder Internet und die Grenzen fuer Streaming ueber das Internet; clear nimmt es zurueck', async () => {
  const read = async () => [
    (await (await get('/System/Endpoint')).json()).IsInNetwork,
    (await (await get('/Users/Me')).json()).Policy.RemoteClientBitrateLimit,
    (await (await get('/System/Configuration')).json()).RemoteClientBitrateLimit
  ];
  assert.deepEqual(await read(), [true, 0, 0], 'Ausgangsstand: Heimnetz ohne Grenzen');
  assert.deepEqual((await debug('limits?local=0&user=11500000&server=20000000')).limits, { local: false, user: 11_500_000, server: 20_000_000, convert: true });
  assert.deepEqual(await read(), [false, 11_500_000, 20_000_000]);
  await debug('limits?local=0');
  assert.deepEqual(await read(), [false, 0, 0], 'nicht genannte Grenzen sind keine');
  await debug('limits?clear=1');
  assert.deepEqual(await read(), [true, 0, 0]);
});

test('Playback/BitrateTest liefert genau Size Bytes', async () => {
  const r = await get('/Playback/BitrateTest?Size=12345');
  assert.equal(r.status, 200);
  assert.equal((await r.arrayBuffer()).byteLength, 12345);
  assert.equal((await get('/Playback/BitrateTest?Size=10', {})).status, 401, 'nur angemeldet');
});

test('Seerr /auth/me: Rechte (Standard 1072) und Jellyfin-Kennung, zur Laufzeit stellbar', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  let me = await (await sget('/auth/me', s)).json();
  assert.equal(me.permissions, 1072);
  assert.equal(me.jellyfinUsername, 'demo');
  assert.match(me.jellyfinUserId, /^[0-9a-f]{32}$/);
  await debug('permissions?set=32');
  await debug('identity?jellyfin=ffffffffffffffffffffffffffffffff');
  me = await (await sget('/auth/me', s)).json();
  assert.equal(me.permissions, 32);
  assert.equal(me.jellyfinUserId, 'ffffffffffffffffffffffffffffffff');
  await debug('permissions');
  await debug('identity');
  me = await (await sget('/auth/me', s)).json();
  assert.equal(me.permissions, 1072);
});

test('Seerr-Anfragen: anlegen, Liste mit take/skip/pageInfo, Filter, Genehmigen, Ablehnen, Erneut, Entfernen', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  const created = await (await spost('/request', { mediaType: 'movie', mediaId: 603 }, s)).json();
  assert.equal(created.status, 1);
  assert.equal(created.media.status, 2, 'Titel wartet');
  assert.equal((await spost('/request', { mediaType: 'movie', mediaId: 603 }, s)).status, 409, 'doppelt');
  await spost('/request', { mediaType: 'tv', mediaId: 1399, seasons: [1, 2] }, s);
  let list = await (await sget('/request?take=1&skip=0', s)).json();
  assert.equal(list.pageInfo.results, 2);
  assert.equal(list.pageInfo.pages, 2);
  assert.equal(list.results.length, 1);
  assert.equal(list.results[0].type, 'tv', 'neueste zuerst');
  assert.deepEqual(list.results[0].seasons.map((x) => x.seasonNumber), [1, 2]);
  list = await (await sget('/request?take=1&skip=1', s)).json();
  assert.equal(list.results[0].media.tmdbId, 603);
  assert.equal(list.pageInfo.page, 2);
  // Genehmigen: Stand 2, Titel in Bearbeitung (3), wer entschieden hat
  const ok = await (await spost(`/request/${created.id}/approve`, null, s, { 'x-mock-actor': '2' })).json();
  assert.equal(ok.status, 2);
  assert.equal(ok.media.status, 3);
  assert.equal(ok.modifiedBy.id, 2);
  assert.equal((await (await sget('/request?filter=pending', s)).json()).pageInfo.results, 1, 'nur noch die Serie wartet');
  assert.equal((await (await sget('/request?filter=processing', s)).json()).pageInfo.results, 1);
  // Entschieden wird wie bei Seerr nur ueber wartende Anfragen, erneut gesendet nur eine gescheiterte (sonst 409)
  const stand = (n) => debug(`request?id=${created.id}&status=${n}`);
  assert.equal((await spost(`/request/${created.id}/decline`, null, s)).status, 409);
  await stand(1);
  // Ablehnen nimmt den Stand des Titels zurueck
  const no = await (await spost(`/request/${created.id}/decline`, null, s)).json();
  assert.equal(no.status, 3);
  assert.equal(no.media.status, 1);
  assert.equal((await spost(`/request/${created.id}/retry`, null, s)).status, 409);
  await stand(4);
  const again = await (await spost(`/request/${created.id}/retry`, null, s)).json();
  assert.equal(again.status, 2);
  // ohne Verwaltungsrecht: 403; Entfernen der eigenen wartenden Anfrage geht, einer genehmigten nicht
  await debug('permissions?set=32');
  assert.equal((await spost(`/request/${created.id}/approve`, null, s)).status, 403);
  assert.equal((await sdel(`/request/${created.id}`, s)).status, 401);
  assert.equal((await sdel('/request/2', s)).status, 204);
  await debug('permissions');
  assert.equal((await sdel(`/request/${created.id}`, s)).status, 204);
  assert.equal((await (await sget('/request', s)).json()).pageInfo.results, 0);
  assert.equal((await spost('/request/99/approve', null, s)).status, 404);
});

test('Seerr-Anfragen: viele stellen, Stand setzen, Staffel liefern, sortieren, requestedBy', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  await debug('requests?count=25&open=5');
  const page = await (await sget('/request?take=10&skip=20', s)).json();
  assert.equal(page.pageInfo.results, 25);
  assert.equal(page.pageInfo.pages, 3);
  assert.equal(page.results.length, 5);
  assert.equal((await (await sget('/request?filter=pending&take=50', s)).json()).pageInfo.results, 5);
  assert.equal((await (await sget('/request?filter=completed&take=50', s)).json()).pageInfo.results, 20);
  await debug('request?id=1&status=4');
  assert.equal((await (await sget('/request?filter=failed', s)).json()).results[0].id, 1);
  const byModified = await (await sget('/request?sort=modified&take=1', s)).json();
  assert.equal(byModified.results[0].id, 1, 'zuletzt geaendert zuerst');
  assert.equal((await (await sget('/request?requestedBy=2', s)).json()).pageInfo.results, 0);
  await spost('/request', { mediaType: 'tv', mediaId: 1399, seasons: [1, 2] }, s);
  await debug('season?id=26&season=1');
  let tv = (await (await sget('/request?take=1', s)).json()).results[0];
  assert.deepEqual(tv.seasons.map((x) => x.status), [5, 1]);
  await debug('season?id=26&season=2');
  tv = (await (await sget('/request?take=1', s)).json()).results[0];
  assert.equal(tv.status, 5, 'alle Staffeln da: abgeschlossen');
});

test('Seerr: delay?requests=hold haelt die Liste der Anfragen fest; listRequests zaehlt', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  await debug('delay?requests=hold');
  let done = false;
  const pending = sget('/request', s).then((r) => {
    done = true;
    return r;
  });
  await new Promise((r) => setTimeout(r, 250));
  assert.equal(done, false);
  await debug('delay?requests=0');
  assert.equal((await pending).status, 200);
  const st = await (await get('/__debug/state', {})).json();
  assert.equal(st.seerr.listRequests, 1);
});

test('Seerr: delay?seerr=hold haelt fest, was die Seiten lesen, mit einem Pfad nur diesen; die Anmeldung laeuft weiter', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  const asked = async (path) => {
    const answer = { done: false };
    answer.pending = sget(path, s).then((r) => {
      answer.done = true;
      return r.status;
    });
    await new Promise((r) => setTimeout(r, 200));
    return answer;
  };
  await debug('delay?seerr=/request');
  const list = await asked('/request');
  assert.equal(list.done, false);
  assert.equal((await asked('/genres/movie')).done, true, 'ein anderer Pfad');
  await debug('delay?seerr=hold');
  const genres = await asked('/genres/movie');
  assert.equal(genres.done, false);
  assert.equal((await asked('/auth/me')).done, true);
  await debug('delay?seerr=0');
  assert.deepEqual([await list.pending, await genres.pending], [200, 200]);
  assert.equal((await asked('/request')).done, true, 'Gegenprobe: ohne hold sofort');
});

test('Seerr-Kontingent: unbegrenzt, dann begrenzt und erschoepft', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  let quota = await (await sget('/user/1/quota', s)).json();
  assert.equal(quota.movie.restricted, false);
  SEERR.quota.movie.limit = 1;
  assert.equal((await spost('/request', { mediaType: 'movie', mediaId: 2468 }, s)).status, 201);
  quota = await (await sget('/user/1/quota', s)).json();
  assert.equal(quota.movie.restricted, true);
  assert.equal(quota.movie.remaining, 0);
  assert.equal((await spost('/request', { mediaType: 'movie', mediaId: 7001 }, s)).status, 403);
  assert.equal(quota.tv.restricted, false, 'Serien getrennt');
  resetSeerr();
  assert.equal(SEERR.quota.movie.limit, 0);
});

test('Seerr-Kontingent bei Serien: zaehlt Staffeln, reicht es nicht fuer alle, geht keine; der Grund steht im Satz', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  const ask = async (seasons, mediaId = 2001) => {
    const r = await spost('/request', { mediaType: 'tv', mediaId, seasons }, s);
    return [r.status, (await r.json()).message];
  };
  const tv = async () => (await (await sget('/user/1/quota', s)).json()).tv;
  await debug('quota?type=tv&limit=2&used=1');
  assert.deepEqual(await ask([2, 3]), [403, 'Series Quota exceeded.']);
  assert.deepEqual([(await tv()).remaining, (await tv()).restricted], [1, false], 'keine Staffel ist angefragt');
  assert.equal((await ask([2]))[0], 201);
  assert.deepEqual([(await tv()).remaining, (await tv()).restricted], [0, true]);
  assert.deepEqual(await ask([3]), [403, 'Series Quota exceeded.']);
  const film = await spost('/request', { mediaType: 'movie', mediaId: 9999 }, s);
  assert.deepEqual([film.status, (await film.json()).message], [403, 'Movie Quota exceeded.']);
  await debug('quota?type=tv&limit=0');
  assert.deepEqual([(await tv()).used, (await tv()).remaining], [0, undefined], 'ohne Grenze nennt Seerr nichts');
  assert.equal((await ask([3]))[0], 201);
  assert.equal((await post('/__debug/quota?type=musik', null, {})).status, 400);
  await debug('reset?seerr=1');
});

test('Seerr: vergebene Staffeln fallen aus der Anfrage heraus, bleibt keine, wird nichts angelegt (202); aendern genauso', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  const ask = (seasons, mediaId = 2001) => spost('/request', { mediaType: 'tv', mediaId, seasons }, s);
  const seasonsOf = async (r) => (await r.json()).seasons.map((x) => x.seasonNumber);
  assert.deepEqual(await seasonsOf(await ask([1, 2])), [2], 'Staffel 1 ist schon da');
  const none = await ask([1, 2]);
  assert.deepEqual([none.status, await none.json()], [202, { message: 'No seasons available to request' }]);
  assert.deepEqual(await seasonsOf(await ask('all')), [3], 'alle: was noch offen ist');
  assert.equal((await ask('all')).status, 202);
  assert.equal(SEERR.requests.length, 2);
  // ohne Liste der Staffeln (Mock Thrones) gilt der Stand der Serie
  assert.equal((await ask('all', 1399)).status, 201);
  assert.equal((await ask('all', 1399)).status, 202);
  // Aendern: Staffel 3 gehoert der zweiten Anfrage
  assert.equal((await sput('/request/1', { mediaType: 'tv', seasons: [3] }, s)).status, 202);
  assert.deepEqual(await seasonsOf(await sput('/request/1', { mediaType: 'tv', seasons: [2, 3] }, s)), [2]);
  await sdel('/request/2', s);
  await debug('quota?type=tv&limit=1&used=1');
  assert.equal((await sput('/request/1', { mediaType: 'tv', seasons: [2, 3] }, s)).status, 403, 'eine Staffel mehr, als das Kontingent hergibt');
  assert.deepEqual(await seasonsOf(await sput('/request/1', { mediaType: 'tv', seasons: [3] }, s)), [3], 'getauscht kostet nichts');
  assert.equal((await sput('/request/1', { mediaType: 'tv', seasons: [3], userId: 2 }, s)).status, 403, 'fuer einen anderen zaehlen alle neu');
  await debug('reset?seerr=1');
});

test('Seerr weist Sonderzeichen in der Abfrage ab, die nicht kodiert sind, noch vor der Anmeldung', async () => {
  const s = await seerrLogin();
  assert.equal((await sget('/search?query=Wall%2AE&page=1', s)).status, 200);
  assert.equal((await sget('/search?query=Gone%20Girl', s)).status, 200);
  for (const text of ['Wall*E', 'Hallo!', 'E.T.%20(1982)', 'a=b']) {
    const r = await fetch(`${base}/api/v1/search?query=${text}`);
    assert.equal(r.status, 400, text);
    assert.match((await r.json()).message, /^Parameter 'query' must be url encoded/);
  }
});

test('Seerr: Suche, Profile, Benutzer und einzelne Listen von Entdecken scheitern, jeweils nur sie; have stellt vorhandene Titel', async () => {
  await debug('reset?seerr=1');
  await debug('permissions?set=1080');
  const s = await seerrLogin();
  const status = async (...paths) => Promise.all(paths.map(async (p) => (await sget(p, s)).status));
  await debug('search?error=1');
  await debug('service?error=1&users=1');
  await debug('discover?error=1&list=movies/upcoming');
  assert.deepEqual(await status('/search?query=mock', '/service/radarr', '/service/radarr/0', '/service/sonarr/0', '/user'), [500, 200, 500, 500, 500]);
  assert.deepEqual(await status('/discover/movies', '/discover/movies/upcoming', '/discover/tv/upcoming'), [200, 500, 200]);
  await debug('search?error=0');
  await debug('service?error=0&users=0&list=1');
  await debug('discover?error=1');
  assert.deepEqual(await status('/search?query=mock', '/service/radarr', '/service/sonarr', '/user', '/discover/movies', '/discover/tv'), [200, 500, 500, 200, 500, 500]);
  await debug('service?list=0');
  assert.deepEqual(await status('/service/radarr', '/service/radarr/0'), [200, 200]);
  await debug('discover?error=0&extra=30&have=25');
  const page = async (n) => (await (await sget(`/discover/movies?page=${n}`, s)).json()).results.map((r) => r.mediaInfo?.status);
  assert.ok((await page(1)).every((x) => x === 5));
  assert.deepEqual((await page(2)).slice(0, 6), [5, 5, 5, 5, 5, undefined]);
  await debug('reset?seerr=1');
  assert.ok(!(await page(1)).every((x) => x === 5));
});

test('Seerr: das Abmelden laesst sich festhalten, alles andere kommt durch', async () => {
  const s = await seerrLogin();
  await debug('delay?seerr=/auth/logout');
  let done = false;
  const out = spost('/auth/logout', {}, s).then((r) => ((done = true), r));
  assert.equal((await sget('/auth/me', s)).status, 200);
  assert.equal(done, false);
  await debug('delay?seerr=0');
  assert.equal((await out).status, 200);
});

test('Seerr-Personen und ihre Rollen', async () => {
  const s = await seerrLogin();
  const p = await (await sget('/person/777', s)).json();
  assert.equal(p.name, 'Mock Person');
  assert.ok(p.biography);
  assert.equal(p.cast, undefined, 'Rollen nur unter combined_credits');
  const c = await (await sget('/person/777/combined_credits', s)).json();
  assert.ok(c.cast.some((x) => x.mediaType === 'tv' && x.id === 1399));
  assert.equal(c.cast.find((x) => x.id === 4242).mediaInfo.status, 5, 'Stand aus Seerr');
  assert.equal(c.crew[0].job, 'Producer');
  assert.equal((await sget('/person/1', s)).status, 404);
  const detail = await (await sget('/movie/603', s)).json();
  assert.ok(detail.credits.cast.every((x) => Number.isInteger(x.id)), 'Besetzung mit Nummern der Personen');
});

test('Seerr-Trends je Art und Zeitraum; aelteres Seerr gemischt', async () => {
  const s = await seerrLogin();
  const movies = await (await sget('/discover/trending?mediaType=movie&timeWindow=day&page=1', s)).json();
  assert.ok(movies.results.length >= 10);
  assert.ok(movies.results.every((r) => r.mediaType === 'movie'));
  assert.equal(movies.results[0].mediaInfo.status, 5, 'erster Platz ist in der Mediathek');
  const week = await (await sget('/discover/trending?mediaType=movie&timeWindow=week', s)).json();
  assert.notEqual(week.results[0].id, movies.results[0].id);
  const tv = await (await sget('/discover/trending?mediaType=tv', s)).json();
  assert.ok(tv.results.length >= 10 && tv.results.every((r) => r.mediaType === 'tv'));
  // Gegenprobe: ohne mediaType wie bisher gemischt, vier je Seite
  const mixed = await (await sget('/discover/trending?page=1', s)).json();
  assert.equal(mixed.results.length, 4);
  assert.ok(mixed.results.some((r) => r.mediaType === 'person'));
  SEERR.old = true;
  const old = await (await sget('/discover/trending?mediaType=movie&timeWindow=week', s)).json();
  assert.ok(old.results.some((r) => r.mediaType !== 'movie'), 'aelteres Seerr uebergeht mediaType');
  SEERR.old = false;
});

test('Seerr mode: down 503, expired macht alte Sitzungen ungueltig, neue Anmeldung gilt', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  await debug('mode?set=down');
  assert.equal((await sget('/auth/me', s)).status, 503);
  await debug('mode?set=ok');
  assert.equal((await sget('/auth/me', s)).status, 200);
  await debug('mode?set=expired');
  assert.equal((await sget('/auth/me', s)).status, 403, 'wie Seerr: ohne Sitzung derselbe Stand wie ohne Recht');
  const fresh = await seerrLogin();
  assert.notEqual(fresh.cookie, s.cookie);
  assert.equal((await sget('/auth/me', fresh)).status, 200);
  await debug('reset?seerr=1');
  assert.equal((await sget('/auth/me', s)).status, 200, 'reset stellt die Sitzung der Tests her');
});

test('Seerr media: gestellter Stand; gesperrt nicht anfragbar, geloescht wieder anfragbar', async () => {
  await debug('reset?seerr=1');
  const s = await seerrLogin();
  await debug('media?tmdb=2468&status=6');
  assert.equal((await spost('/request', { mediaType: 'movie', mediaId: 2468 }, s)).status, 403);
  await debug('media?tmdb=2468&status=7');
  assert.equal((await spost('/request', { mediaType: 'movie', mediaId: 2468 }, s)).status, 201);
  await debug('media?tmdb=2468');
  assert.equal((await (await sget('/movie/2468', s)).json()).mediaInfo.status, 2, 'ohne gestellten Stand aus der Anfrage');
});

test('TMDB-API wird nie bedient und gezaehlt; logout zaehlt', async () => {
  await debug('reset?seerr=1');
  assert.equal((await get('/3/movie/603', {})).status, 410);
  const s = await seerrLogin();
  await spost('/auth/logout', null, s);
  const st = await (await get('/__debug/state', {})).json();
  assert.equal(st.seerr.tmdbRequests, 1);
  assert.equal(st.seerr.logouts, 1);
  await debug('reset?seerr=1');
  assert.equal((await (await get('/__debug/state', {})).json()).seerr.tmdbRequests, 0);
});

test('reset?all=1 stellt Gesehen und Positionen wie beim Start her', async () => {
  const movie = firstMovie();
  await debug('reset?all=1'); // fruehere Tests (Stopp einer gestellten Sitzung) haben die Position veraendert
  const before = state.progress.get(movie.Id);
  assert.ok(before > 0, 'der erste Film steht beim Start in Weiterschauen');
  state.progress.set(movie.Id, 1);
  state.played.add(movie.Id);
  await debug('reset?all=1');
  assert.equal(state.progress.get(movie.Id), before);
  assert.equal(state.played.has(movie.Id), false);
});
