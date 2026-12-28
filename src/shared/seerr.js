/* Gemeinsames Modul: laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCSeerr) in der Oberflaeche der Web-/Handy-Fassung (src/web).
   Keine eigenen Abhaengigkeiten ausser dem eingespeisten fetch. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(require('./seerr-state'), require('./app-language'), require('./http'));
  else root.JCSeerr = factory(root.JCSeerrState, root.JCAppLanguage, root.JCHttp);
})(typeof self !== 'undefined' ? self : this, function (SeerrState, AppLanguage, Http) {
  'use strict';

  const say = AppLanguage.text;
/**
 * Anbindung an Seerr (Jellyseerr / Overseerr): Titel suchen, die noch nicht in der Bibliothek sind, und anfragen.
 * Alles laeuft im Hauptprozess, Zugangsdaten verlassen ihn nie (wie beim Jellyfin-Token).
 * API: /api/v1, Anmeldung nur per Jellyfin-Konto (Session-Cookie connect.sid; einen API-Schluessel nimmt die App seit Version 10 nicht mehr, Entscheidung E12).
 */

/** mediaInfo.status bei Seerr (6 gesperrt, 7 geloescht; die Regeln dazu in seerr-state.js) */
const MEDIA_STATUS = SeerrState.SEERR_MEDIA;
/** Art eines gemeldeten Problems (Seerr: IssueType) */
const ISSUE_TYPES = { VIDEO: 1, AUDIO: 2, SUBTITLES: 3, OTHER: 4 };

class SeerrError extends Error {
  constructor(message, { status = 0, body = null, code = '' } = {}) {
    super(message);
    this.name = 'SeerrError';
    this.status = status;
    this.body = body;
    if (code) this.code = code;
  }
}

/** Eine eingegebene Adresse ohne Leerraum; leer: ein Fehler. */
function typedAddress(input) {
  const s = String(input ?? '').trim();
  if (!s) throw new SeerrError(say('Seerr-Adresse fehlt', 'Seerr address missing'));
  return s;
}

/** Entfernt Pfadreste wie /api/v1 und schliessende Schraegstriche. */
function normalizeSeerrUrl(input) {
  let s = typedAddress(input);
  if (!/^https?:\/\//i.test(s)) s = `http://${s}`;
  let u = null;
  try {
    u = new URL(s);
  } catch {
    /* keine Adresse */
  }
  if (!u?.hostname) throw new SeerrError(say('Ungültige Seerr-Adresse', 'Invalid Seerr address'));
  return `${u.origin}${u.pathname.replace(/\/api(\/v1)?\/?$/i, '').replace(/\/+$/, '')}`;
}

/** Ohne Schema probieren wir https, dann http, dann http mit dem Standardport 5055. */
function candidateSeerrUrls(input) {
  const s = typedAddress(input);
  if (/^https?:\/\//i.test(s)) return [normalizeSeerrUrl(s)];
  const out = [normalizeSeerrUrl(`https://${s}`), normalizeSeerrUrl(`http://${s}`)];
  try {
    if (!new URL(out[1]).port) out.push(normalizeSeerrUrl(`http://${s.replace(/\/.*$/, '')}:5055`));
  } catch {
    /* ignorieren */
  }
  return out;
}

/**
 * Abruf bei Seerr. Kommt keine ganze Antwort an, ein Fehler mit Code, damit die Seiten den gemeinsamen Satz zeigen (Apple 121.5, connection-trouble.js).
 * credentials "omit": Der Cookie-Speicher von Chromium (Electron net.fetch) bleibt aussen vor. Sonst legte er das Seerr-Cookie selbst ab und
 * haengte es spaeter an jede Anfrage: eine falsche Anmeldung wuerde durch das alte Cookie akzeptiert, "Trennen" liesse es liegen, und ein Profil saehe das Seerr eines anderen.
 * Die Anmeldung wird ausschliesslich ueber unseren eigenen Header (Cookie) mitgegeben.
 * cache "no-store": keine Antwort aus dem Zwischenspeicher; die Sitzung steht in einer Kopfzeile, die nicht zu dessen Schluessel gehoert, ein Profil bekaeme
 * sonst womoeglich die Antwort eines anderen (wie die Apple-App: eine Sitzung fuer alle Profile, ohne Zwischenspeicher, Frist 20 s).
 * @param {(init: object) => Promise<any>} run der Abruf (http.js fetchText oder locate)
 */
async function reach(init, run) {
  try {
    return await run({ credentials: 'omit', cache: 'no-store', ...init });
  } catch (e) {
    const message = {
      TIMEOUT: () => say('Seerr hat nicht rechtzeitig geantwortet', 'Seerr didn’t respond in time'),
      CERTIFICATE: () => say('Das Zertifikat des Servers ist nicht vertrauenswürdig', 'The server’s certificate isn’t trusted')
    }[e.code];
    throw new SeerrError(message?.() ?? say('Seerr ist nicht erreichbar', 'Seerr can’t be reached'), { code: e.code });
  }
}
const fetchSeerr = (fetchImpl, url, init, timeoutMs) => reach(init, (o) => Http.fetchText(fetchImpl, url, o, timeoutMs));

/**
 * Findet einen erreichbaren Seerr-Server (GET /api/v1/status ist oeffentlich); leitet eine Adresse um, gilt die, unter der Seerr antwortet (asked ist die
 * gefragte). Im Fehlerfall zaehlt, was am meisten sagt: eine Antwort (auch eine mit einem Zertifikat, das nicht gilt) vor einer abgelaufenen Frist vor gar
 * keiner Verbindung (wie probeServer in jellyfin.js). signal: bricht die Suche ab; timeoutMs: Frist je Frage.
 */
async function probeSeerr(input, fetchImpl = globalThis.fetch, signal = undefined, timeoutMs = 6000) {
  const rank = (e) => ({ OFFLINE: 0, TIMEOUT: 1 })[e.code] ?? 2;
  let best = null;
  for (const candidate of candidateSeerrUrls(input)) {
    try {
      const { url, res, text } = await reach({ headers: { Accept: 'application/json' }, signal }, (o) => Http.locate(fetchImpl, candidate, '/api/v1/status', o, timeoutMs));
      if (!res.ok) throw new SeerrError(say(`Unter dieser Adresse antwortet kein Seerr (HTTP ${res.status})`, `No Seerr server responds at this address (HTTP ${res.status})`), { status: res.status });
      const version = Http.parseJson(text)?.version;
      if (typeof version !== 'string') throw new SeerrError(say('Das ist kein Seerr-Server', 'This isn’t a Seerr server'));
      return { url, asked: candidate, version };
    } catch (e) {
      if (!best || rank(e) > rank(best)) best = e;
    }
  }
  throw best;
}

/** Nimmt den Wert des Session-Cookies connect.sid aus der Antwort. */
function sessionCookieFrom(res) {
  const list = typeof res.headers.getSetCookie === 'function' ? res.headers.getSetCookie() : [res.headers.get('set-cookie')].filter(Boolean);
  for (const line of list) {
    const m = /(?:^|[\s,])connect\.sid=([^;,\s]+)/.exec(String(line));
    if (m) return m[1];
  }
  return null;
}

/** Die Sitzung aus der Antwort einer Anmeldung; ohne ein Fehler. */
function sessionOf(res) {
  const cookie = sessionCookieFrom(res);
  if (!cookie) throw new SeerrError(say('Seerr hat keine Sitzung geliefert', 'Seerr didn’t return a session'));
  return cookie;
}

/** Anmeldung mit dem Jellyfin-Konto. @returns {{cookie:string, user:object}} */
async function loginWithJellyfin(baseUrl, username, password, fetchImpl = globalThis.fetch) {
  const { res, text } = await fetchSeerr(fetchImpl, `${baseUrl}/api/v1/auth/jellyfin`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify({ username, password })
  });
  if (!res.ok) {
    const rejected = res.status === 401 || res.status === 403;
    throw new SeerrError(rejected ? say('Anmeldung bei Seerr abgelehnt (Benutzername oder Passwort?)', 'Seerr rejected the sign-in (username or password?)') : Http.statusMessage(res.status), { status: res.status });
  }
  return { cookie: sessionOf(res), user: Http.parseJson(text) ?? {} };
}

/**
 * Seerr ohne Passwort (wie SeerrQuickConnect der Apple-App, Build 94; Seerr ab 3.4, nur mit Jellyfin, server/routes/auth.ts):
 * 1. initiate: Seerr holt bei seinem Jellyfin einen Quick-Connect-Code und ein Geheimnis;
 * 2. die App bestaetigt den Code bei Jellyfin mit der Sitzung des Profils (ohne Passwort);
 * 3. authenticate mit dem Geheimnis liefert die Sitzung bei Seerr.
 * Sicherheit: bestaetigt wird nur ueber https oder im Heimnetz, genau der eben angeforderte Code, einmal; danach muss die Sitzung dem
 * Jellyfin-Konto des Profils gehoeren (backend.seerrConnectQuick). Code und Geheimnis werden nie protokolliert oder gespeichert.
 */
const QC_PROBLEMS = {
  notAllowed: ['Ohne Passwort geht es nur über eine https-Adresse oder im Heimnetz. Melde dich hier mit Konto und Passwort an.', 'Signing in without a password only works with an https address or on your home network. Sign in here with your account and password.'],
  unsupported: ['Dieser Seerr-Server bietet Quick Connect nicht an. Melde dich mit Konto und Passwort an.', 'This Seerr server doesn’t offer Quick Connect. Sign in with your account and password.'],
  unavailable: ['Quick Connect ist am Jellyfin-Server gerade nicht möglich. Melde dich mit Konto und Passwort an.', 'Quick Connect isn’t available on the Jellyfin server right now. Sign in with your account and password.'],
  denied: ['Seerr lässt dieses Konto nicht zu. Der Verwalter muss es bei Seerr freigeben.', 'Seerr doesn’t allow this account. An administrator needs to grant it access in Seerr.'],
  invalidAnswer: ['Seerr hat keine gültige Antwort geliefert. Melde dich mit Konto und Passwort an.', 'Seerr didn’t return a valid response. Sign in with your account and password.'],
  foreignAccount: ['Seerr hat ein anderes Konto angemeldet als das dieses Profils. Die Anmeldung wurde verworfen.', 'Seerr signed in a different account than this profile’s. The sign-in was discarded.']
};
const qcProblem = (kind) => new SeerrError(say(...QC_PROBLEMS[kind]), { code: `QC_${kind}` });
/** Ein Code, wie Jellyfin ihn vergibt: nur Ziffern (sechs; aeltere Server kuerzer oder laenger). */
const validQuickCode = (c) => typeof c === 'string' && /^[0-9]{4,12}$/.test(c);
/** Das Geheimnis, wie Seerr es selbst prueft: 8 bis 128 Hexadezimalziffern. */
const validQuickSecret = (s) => typeof s === 'string' && /^[0-9a-fA-F]{8,128}$/.test(s);
/** Automatisch bestaetigt wird nur ueber eine verschluesselte Adresse oder im Heimnetz. */
const quickConnectAllowed = (seerrUrl, onHomeNetwork) => /^https:/i.test(String(seerrUrl ?? '')) || onHomeNetwork === true;

const quickConnectCall = (baseUrl, step, body, fetchImpl) =>
  fetchSeerr(fetchImpl, `${baseUrl}/api/v1/auth/jellyfin/quickconnect/${step}`, {
    method: 'POST',
    headers: { Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) },
    ...(body ? { body: JSON.stringify(body) } : {})
  });
/** Schritt 1: Code und Geheimnis von Seerr. */
async function quickConnectInitiate(baseUrl, fetchImpl = globalThis.fetch) {
  const { res, text } = await quickConnectCall(baseUrl, 'initiate', null, fetchImpl);
  if (!res.ok) throw qcProblem([403, 404, 405].includes(res.status) ? 'unsupported' : 'unavailable');
  const o = Http.parseJson(text);
  if (!o || !validQuickCode(o.code) || !validQuickSecret(o.secret)) throw qcProblem('invalidAnswer');
  return { code: o.code, secret: o.secret };
}
/** Schritt 3: nach der Bestaetigung bei Jellyfin die Sitzung (Wert des Cookies connect.sid). */
async function quickConnectAuthenticate(baseUrl, secret, fetchImpl = globalThis.fetch) {
  const { res } = await quickConnectCall(baseUrl, 'authenticate', { secret }, fetchImpl);
  if (!res.ok) throw qcProblem(res.status === 403 ? 'denied' : res.status === 404 || res.status === 405 ? 'unsupported' : 'unavailable');
  return sessionOf(res);
}

const yearOf = (d) => (typeof d === 'string' && /^\d{4}/.test(d) ? Number(d.slice(0, 4)) : null);

/** Reduziert ein Suchergebnis auf das, was die Oberflaeche braucht. Personen und Unbekanntes ergeben null. */
function normalizeResult(r) {
  if (!r || (r.mediaType !== 'movie' && r.mediaType !== 'tv')) return null;
  const movie = r.mediaType === 'movie';
  const title = movie ? r.title ?? r.originalTitle : r.name ?? r.originalName;
  if (!title || !Number.isFinite(+r.id)) return null;
  return {
    mediaType: r.mediaType,
    id: Number(r.id),
    title: String(title),
    year: yearOf(movie ? r.releaseDate : r.firstAirDate),
    overview: typeof r.overview === 'string' ? r.overview : '',
    posterPath: typeof r.posterPath === 'string' ? r.posterPath : null,
    status: Number(r.mediaInfo?.status) || 0
  };
}

const TMDB_PATH = /^\/[A-Za-z0-9_-]{8,64}\.(?:jpg|jpeg|png|webp)$/;
const text = (v, max = 4000) => (typeof v === 'string' ? v.slice(0, max) : '');
const number = (v) => (v !== null && v !== '' && v !== undefined && Number.isFinite(+v) ? +v : null);
/** Bewertung (TMDB voteAverage) auf eine Nachkommastelle; keine oder 0 ergibt null. */
const ratingOf = (v) => {
  const n = number(v);
  return n && n > 0 ? Math.round(n * 10) / 10 : null;
};
/** YouTube-Schluessel des ersten Trailers (sonst Teasers) aus den "relatedVideos" von Seerr; nur echte 11-Zeichen-Schluessel, sonst null. */
function trailerKeyOf(list) {
  const vids = (Array.isArray(list) ? list : []).filter((v) => v && v.site === 'YouTube' && /^[A-Za-z0-9_-]{11}$/.test(v.key ?? ''));
  return (vids.find((v) => v.type === 'Trailer') ?? vids.find((v) => v.type === 'Teaser'))?.key ?? null;
}

const intOf = (v) => (Number.isInteger(+v) && v !== null && v !== '' ? +v : null);
const nonEmpty = (v, max = 300) => text(v, max) || null;

/**
 * Mitwirkende hinter der Kamera (wie SeerrCredit.keyCrew der Apple-App): vorn Regie (Serie: die Schoepfer, "creator") und Drehbuch, danach Produktion
 * und Musik; je Person ein Eintrag mit allen ihren Aufgaben (roles: Schluessel, die die Oberflaeche uebersetzt). Die uebrigen Gewerke bleiben weg.
 */
function keyCrew(d, movie) {
  const raw = Array.isArray(d.credits?.crew) ? d.credits.crew : [];
  const entry = (c, role) => {
    const name = text(c?.name, 120);
    if (!name) return null;
    const pic = c?.profilePath ?? c?.profile_path;
    return { id: intOf(c?.id), name, roles: [role], profilePath: TMDB_PATH.test(pic ?? '') ? pic : null };
  };
  const identity = (c) => (c.id !== null ? `id-${c.id}` : `name-${c.name}`);
  /** Je Person ein Eintrag, die Aufgaben in der Reihenfolge ihres ersten Auftretens, hoechstens limit Personen. */
  const merged = (list, limit) => {
    const order = [];
    const byKey = new Map();
    for (const c of list.filter(Boolean)) {
      const k = identity(c);
      if (!byKey.has(k)) {
        order.push(k);
        byKey.set(k, { ...c, roles: [] });
      }
      const e = byKey.get(k);
      for (const r of c.roles) if (!e.roles.includes(r)) e.roles.push(r);
    }
    return order.slice(0, limit).map((k) => byKey.get(k));
  };
  const jobs = (wanted, role, limit) => merged(raw.filter((c) => wanted.includes(c?.job)).map((c) => entry(c, role)), limit);
  const creators = movie ? [] : (Array.isArray(d.createdBy) ? d.createdBy : []).slice(0, 3).map((c) => entry(c, 'creator'));
  const lead = merged([...creators, ...jobs(['Director'], 'director', 3), ...jobs(['Screenplay', 'Writer', 'Story', 'Teleplay'], 'writer', 3)], 5);
  const known = new Set(lead.map(identity));
  const further = [...jobs(['Producer', 'Executive Producer'], 'producer', 2), ...jobs(['Original Music Composer', 'Music'], 'music', 1)].filter((c) => !known.has(identity(c)));
  return { lead, further };
}

/**
 * Weitere Angaben eines Titels fuer den Informationsblock (wie SeerrFacts der Apple-App): roh, ohne Deutung; Fehlendes bleibt leer. Die Freigaben je Land
 * (Film: die erste Veroeffentlichung mit Angabe; Serie: die Einstufung) waehlt src/shared/seerr-facts.js fuer das Land des Geraets.
 */
function factsOf(d, movie, title) {
  const names = (list) => (Array.isArray(list) ? list.map((x) => text(x?.name, 120)).filter(Boolean).slice(0, 3) : []);
  const original = nonEmpty(movie ? d.originalTitle : d.originalName);
  const certifications = {};
  if (movie) {
    for (const e of Array.isArray(d.releases?.results) ? d.releases.results : []) {
      const region = text(e?.iso_3166_1, 4);
      const found = (Array.isArray(e?.release_dates) ? e.release_dates : []).map((r) => text(r?.certification, 20)).find(Boolean);
      if (region && found) certifications[region] = found;
    }
  } else {
    for (const e of Array.isArray(d.contentRatings?.results) ? d.contentRatings.results : []) {
      const region = text(e?.iso_3166_1, 4);
      const rating = text(e?.rating, 20);
      if (region && rating) certifications[region] = rating;
    }
  }
  const day = (v) => (/^\d{4}-\d{2}-\d{2}/.test(v ?? '') ? v.slice(0, 10) : null);
  const votes = intOf(d.voteCount);
  const episodes = intOf(d.numberOfEpisodes);
  return {
    originalTitle: original && original !== title ? original : null,
    released: day(movie ? d.releaseDate : d.firstAirDate),
    lastAired: movie ? null : day(d.lastAirDate),
    nextEpisode: day(d.nextEpisodeToAir?.airDate),
    votes: votes && votes > 0 ? votes : null,
    studios: names(d.productionCompanies),
    networks: movie ? [] : names(d.networks),
    countries: (Array.isArray(d.productionCountries) ? d.productionCountries : []).map((c) => text(c?.iso_3166_1, 4)).filter(Boolean),
    originalLanguage: nonEmpty(d.originalLanguage, 10),
    productionStatus: nonEmpty(d.status, 60),
    episodes: !movie && episodes && episodes > 0 ? episodes : null,
    certifications
  };
}

/**
 * Staffeln einer Serie mit ihrem Stand (ohne Staffel 0, "Extras"): der Stand je Staffel aus mediaInfo.seasons; angefragte Staffeln stehen bei Seerr zunaechst
 * nur in den Anfragen (mediaInfo.requests[].seasons, am echten Seerr 3.5.1 gesehen) und gelten als angefragt, solange die Anfrage nicht abgelehnt ist.
 */
function seasonsOf(d) {
  const info = d.mediaInfo && typeof d.mediaInfo === 'object' ? d.mediaInfo : {};
  const known = new Map((Array.isArray(info.seasons) ? info.seasons : []).filter((s) => intOf(s?.seasonNumber) !== null).map((s) => [intOf(s.seasonNumber), { status: Number(s.status) || 0, status4k: Number(s.status4k) || 0 }]));
  const requested = new Set();
  const requested4k = new Set();
  for (const r of Array.isArray(info.requests) ? info.requests : []) {
    if (Number(r?.status) === SeerrState.SEERR_REQUEST.DECLINED) continue;
    for (const s of Array.isArray(r?.seasons) ? r.seasons : []) {
      const n = intOf(s?.seasonNumber);
      if (n !== null) (r.is4k === true ? requested4k : requested).add(n);
    }
  }
  const pending = SeerrState.SEERR_MEDIA.PENDING;
  return (Array.isArray(d.seasons) ? d.seasons : [])
    .filter((s) => intOf(s?.seasonNumber) > 0)
    .map((s) => {
      const n = intOf(s.seasonNumber);
      return {
        number: n,
        name: text(s.name, 120),
        episodes: intOf(s.episodeCount) ?? 0,
        status: Math.max(known.get(n)?.status ?? 0, requested.has(n) ? pending : 0),
        status4k: Math.max(known.get(n)?.status4k ?? 0, requested4k.has(n) ? pending : 0),
        airDate: /^\d{4}-\d{2}-\d{2}$/.test(s.airDate ?? '') ? s.airDate : null,
        posterPath: TMDB_PATH.test(s.posterPath ?? '') ? s.posterPath : null
      };
    })
    .sort((a, b) => a.number - b.number);
}

/** Stand der neuesten allgemeinen Anfrage eines Titels (Seerr zaehlt die Nummern hoch), sonst null: fuer den Stand der Seite (seerr-state.js titleState). */
function latestRequestOf(d) {
  const list = (Array.isArray(d.mediaInfo?.requests) ? d.mediaInfo.requests : []).filter((r) => r && r.is4k !== true && Number.isInteger(+r.id));
  if (!list.length) return null;
  const s = Number(list.reduce((a, b) => (+b.id > +a.id ? b : a)).status);
  return s >= 1 && s <= 5 ? s : null;
}

/**
 * Reduziert die Detailantwort von Seerr (GET /movie/{id}, /tv/{id}) auf das, was die Seite eines Titels braucht. Alles bekommt einen festen Typ und eine Obergrenze,
 * Unbekanntes faellt weg; Bildpfade gelten nur in der Form, die das App-Protokoll fuer TMDB annimmt.
 */
function normalizeDetails(mediaType, d) {
  if ((mediaType !== 'movie' && mediaType !== 'tv') || !d || typeof d !== 'object' || !Number.isFinite(+d.id)) return null;
  const movie = mediaType === 'movie';
  const title = text(movie ? d.title ?? d.originalTitle : d.name ?? d.originalName, 300);
  if (!title) return null;
  const original = text(movie ? d.originalTitle : d.originalName, 300);
  const date = text(movie ? d.releaseDate : d.firstAirDate, 10);
  const names = (list, max) => (Array.isArray(list) ? list.map((x) => text(x?.name, 120)).filter(Boolean).slice(0, max) : []);
  const crew = Array.isArray(d.credits?.crew) ? d.credits.crew : [];
  const rating = number(d.voteAverage);
  return {
    mediaType,
    id: Number(d.id),
    title,
    originalTitle: original && original !== title ? original : '',
    tagline: text(d.tagline, 300),
    overview: text(d.overview),
    year: yearOf(date),
    releaseDate: /^\d{4}-\d{2}-\d{2}$/.test(date) ? date : '',
    runtime: movie ? number(d.runtime) || null : number(Array.isArray(d.episodeRunTime) ? d.episodeRunTime[0] : null) || null,
    rating: rating && rating > 0 ? Math.round(rating * 10) / 10 : null,
    genres: names(d.genres, 6),
    posterPath: TMDB_PATH.test(d.posterPath ?? '') ? d.posterPath : null,
    backdropPath: TMDB_PATH.test(d.backdropPath ?? '') ? d.backdropPath : null,
    status: Number(d.mediaInfo?.status) || 0,
    status4k: Number(d.mediaInfo?.status4k) || 0,
    latestRequest: latestRequestOf(d),
    // Regie bei Filmen, "Erstellt von" bei Serien
    directors: movie ? names(crew.filter((c) => c?.job === 'Director'), 3) : names(d.createdBy, 3),
    crew: keyCrew(d, movie).lead,
    furtherCrew: keyCrew(d, movie).further,
    cast: (Array.isArray(d.credits?.cast) ? d.credits.cast : [])
      .map((c) => ({ id: intOf(c?.id), name: text(c?.name, 120), character: text(c?.character, 120), profilePath: TMDB_PATH.test(c?.profilePath ?? '') ? c.profilePath : null }))
      .filter((c) => c.name)
      .slice(0, 20),
    seasons: movie ? null : number(d.numberOfSeasons),
    episodes: movie ? null : number(d.numberOfEpisodes),
    seasonList: movie ? [] : seasonsOf(d),
    seriesStatus: movie ? '' : text(d.status, 60),
    facts: factsOf(d, movie, title),
    collection: movie && Number.isInteger(+d.collection?.id) && text(d.collection?.name, 200) ? { id: Number(d.collection.id), name: text(d.collection.name, 200) } : null,
    trailerKey: trailerKeyOf(d.relatedVideos), // fuer den Trailer im Hintergrund (Startseite, Seite des Titels)
    // Merkliste (Build 94): nennt Seerr das Feld nicht (aeltere Fassung), null, dann bietet die Seite das Merken nicht an
    onWatchlist: typeof d.onUserWatchlist === 'boolean' ? d.onUserWatchlist : null,
    // Seerrs eigene Nummer des Titels (Als verfuegbar markieren: /media/<n>/available); null ohne Eintrag bei Seerr
    seerrMediaId: intOf(d.mediaInfo?.id),
    // Woran sich der Titel in der Mediathek wiederfinden laesst (library-match.js, Apple-App 109.4): die Kennung des Eintrags beim Jellyfin-Server, die
    // Seerr nach seinem Abgleich fuehrt, und die Nummern bei IMDb und TVDB
    library: {
      jellyfinId: /^[\w-]{1,64}$/.test(d.mediaInfo?.jellyfinMediaId ?? '') ? d.mediaInfo.jellyfinMediaId : null,
      imdb: /^tt\d{1,12}$/.test(d.externalIds?.imdbId ?? d.imdbId ?? '') ? d.externalIds?.imdbId ?? d.imdbId : null,
      tvdb: intOf(d.externalIds?.tvdbId ?? d.mediaInfo?.tvdbId)
    }
  };
}

// ---------- Personen (wie SeerrPeople der Apple-App): Quelle ist allein Seerr (/person/<n>, /person/<n>/combined_credits; Form nach server/models/Person.ts
// von Seerr 3.5.1), zugeordnet wird nur ueber Nummern, nie ueber Namen ----------

/** Aufgaben im Stab, die die Oberflaeche uebersetzt (seerr.crew.<Schluessel>); die Gewerke nur, wenn Seerr keine Aufgabe nennt. */
const CREW_JOBS = {
  Director: 'director', 'Co-Director': 'director', Screenplay: 'writer', Writer: 'writer', Story: 'writer', Teleplay: 'writer', Novel: 'source', Characters: 'source',
  Producer: 'producer', 'Executive Producer': 'producer', 'Co-Producer': 'producer', 'Original Music Composer': 'music', Music: 'music', 'Director of Photography': 'camera',
  Editor: 'editing', Creator: 'creator'
};
const CREW_DEPARTMENTS = {
  Directing: 'director', Writing: 'writer', Production: 'producer', Sound: 'sound', Camera: 'camera', Editing: 'editing', Art: 'art', 'Costume & Make-Up': 'costume',
  'Visual Effects': 'effects', Lighting: 'lighting', Acting: 'acting', Crew: 'crew'
};

/**
 * Aufgabe im Stab: { key } fuer die gaengigen Aufgaben (sonst das Gewerk, wenn Seerr keine Aufgabe nennt), sonst { text } unveraendert, wie Seerr es nennt (nichts
 * Erfundenes); ohne beides null.
 */
function crewRole(job, department) {
  const j = text(job, 120).trim();
  const d = text(department, 120).trim();
  const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
  if (own(CREW_JOBS, j)) return { key: CREW_JOBS[j] };
  if (!j && own(CREW_DEPARTMENTS, d)) return { key: CREW_DEPARTMENTS[d] };
  const raw = j || d;
  return raw ? { text: raw } : null;
}

/** Eine Person, wie Seerr sie nennt (GET /person/<n>); Fehlendes bleibt leer (nichts wird ergaenzt). Ohne Namen null. */
function normalizePerson(id, d) {
  const name = text(d?.name, 200).trim();
  if (!name || !Number.isInteger(+id) || +id <= 0) return null;
  const pic = d.profilePath;
  return {
    id: Number(id),
    name,
    biography: text(d.biography, 12000).trim(),
    birthday: nonEmpty(d.birthday, 10),
    deathday: nonEmpty(d.deathday, 10),
    placeOfBirth: nonEmpty(d.placeOfBirth, 200),
    profilePath: TMDB_PATH.test(pic ?? '') ? pic : null,
    department: nonEmpty(d.knownForDepartment, 60)
  };
}

/**
 * Filmografie einer Person (GET /person/<n>/combined_credits): vor der Kamera Filme und Serien, dahinter die Mitwirkung. Je Titel ein Eintrag (ein Titel kommt je
 * Rolle oder Aufgabe einmal: die Rollen zusammengefasst), das Bekannteste zuerst (Zahl der Stimmen), bei gleicher Zahl die Reihenfolge von Seerr. Eintraege ohne Art
 * (Film, Serie) oder Titel fallen weg. Jeder Eintrag ist ein Titel wie ein Suchergebnis (mit seinem Stand) und traegt roles: [{ text }] (Figur) bzw. [{ key }|{ text }]
 * (Aufgabe, crewRole). Das ist, was Seerr (TMDB) kennt, ohne Gewaehr auf Vollstaendigkeit.
 */
function buildFilmography(raw) {
  const merged = (list, roleOf) => {
    const order = [];
    const byKey = new Map();
    for (const r of Array.isArray(list) ? list : []) {
      const n = normalizeResult(r && typeof r === 'object' ? r : null);
      if (!n) continue;
      const k = `${n.mediaType}-${n.id}`;
      const role = roleOf(r);
      if (!byKey.has(k)) {
        order.push(k);
        byKey.set(k, { ...n, roles: [], votes: intOf(r.voteCount) ?? 0 });
      }
      const e = byKey.get(k);
      if (role && !e.roles.some((x) => (role.key ? x.key === role.key : x.text === role.text))) e.roles.push(role);
    }
    return order
      .map((k, index) => ({ e: byKey.get(k), index }))
      .sort((a, b) => b.e.votes - a.e.votes || a.index - b.index)
      .map(({ e }) => {
        const { votes, ...credit } = e;
        return credit;
      });
  };
  const acting = merged(raw?.cast, (r) => {
    const c = text(r.character, 200).trim();
    return c ? { text: c } : null;
  });
  return {
    movies: acting.filter((c) => c.mediaType === 'movie'),
    series: acting.filter((c) => c.mediaType === 'tv'),
    crew: merged(raw?.crew, (r) => crewRole(r.job, r.department))
  };
}

/** Titel einer Liste (empfohlene, aehnliche, Filmreihe): ohne Personen, jeder einmal; nennt ein Eintrag seine Art nicht, gilt type. */
function titleList(raw, type) {
  const seen = new Set();
  return (Array.isArray(raw) ? raw : [])
    .map((r) => normalizeResult(r && typeof r === 'object' ? { ...r, mediaType: r.mediaType ?? type } : null))
    .filter((r) => r && !seen.has(`${r.mediaType}-${r.id}`) && seen.add(`${r.mediaType}-${r.id}`));
}

/** Kontingent eines Benutzers je Art (GET /user/<id>/quota); ohne Grenze limit null. */
function normalizeQuota(q) {
  const one = (x) => {
    const limit = intOf(x?.limit);
    const remaining = intOf(x?.remaining);
    const days = intOf(x?.days);
    return { limit: limit && limit > 0 ? limit : null, remaining: remaining !== null && remaining >= 0 ? remaining : null, days: days && days > 0 ? days : null, restricted: x?.restricted === true };
  };
  return { movie: one(q?.movie), tv: one(q?.tv) };
}

const TMDB_SIZES = new Set(['w154', 'w185', 'w342', 'w500', 'w780', 'w1280']); // w1280: Hintergrundbilder im Banner der Startseite
const TMDB_FILE = /^[A-Za-z0-9_-]{8,64}\.(?:jpg|jpeg|png|webp)$/;

/** URL eines TMDB-Posters, nur fuer bekannte Groessen und harmlose Dateinamen (sonst null). */
function tmdbImageUrl(size, file) {
  return TMDB_SIZES.has(size) && TMDB_FILE.test(String(file ?? '')) ? `https://image.tmdb.org/t/p/${size}/${file}` : null;
}

/**
 * Eine Anfrage, wie Seerr sie liefert (GET /request; ohne Titel, den holt media). Wie SeerrRequest.parse der Apple-App: Unvollstaendiges ergibt
 * null. mediaStatus: Stand des Titels (bei einer 4K-Anfrage der der 4K-Fassung); seasons: angefragte Staffeln, sortiert; readySeasons: wie viele
 * davon Seerr als geliefert fuehrt (Stand der Staffel in der Anfrage: abgeschlossen); modifierId: wer zuletzt entschieden hat.
 */
function normalizeRequest(r) {
  if (!r || typeof r !== 'object' || !Number.isInteger(+r.id) || +r.id <= 0) return null;
  const m = r.media && typeof r.media === 'object' ? r.media : null;
  const type = m?.mediaType ?? r.type;
  if (!m || !Number.isInteger(+m.tmdbId) || (type !== 'movie' && type !== 'tv')) return null;
  const is4k = r.is4k === true;
  const status = Number(r.status);
  const asked = Array.isArray(r.seasons) ? r.seasons.filter((s) => s && Number.isInteger(+s.seasonNumber)) : [];
  const by = r.requestedBy && typeof r.requestedBy === 'object' ? r.requestedBy : {};
  const created = typeof r.createdAt === 'string' && !Number.isNaN(Date.parse(r.createdAt)) ? r.createdAt : null;
  return {
    id: Number(r.id),
    status: status >= 1 && status <= 5 ? status : null,
    is4k,
    created,
    mediaType: type,
    tmdbId: Number(m.tmdbId),
    mediaStatus: Number(is4k ? m.status4k : m.status) || 0,
    seasons: [...new Set(asked.map((s) => Number(s.seasonNumber)))].sort((a, b) => a - b),
    readySeasons: asked.filter((s) => Number(s.status) === SeerrState.SEERR_REQUEST.COMPLETED).length,
    requesterId: Number.isInteger(+by.id) ? Number(by.id) : 0,
    requesterName: text(by.displayName || by.jellyfinUsername || by.username, 120),
    modifierId: Number.isInteger(+r.modifiedBy?.id) ? Number(r.modifiedBy.id) : null,
    // Einzelheiten (Apple-App Build 94): wer zuletzt entschieden hat, wann zuletzt geaendert
    modifierName: text(r.modifiedBy?.displayName || r.modifiedBy?.jellyfinUsername || r.modifiedBy?.username, 120),
    updated: typeof r.updatedAt === 'string' && !Number.isNaN(Date.parse(r.updatedAt)) ? r.updatedAt : null,
    // Seerrs eigene Nummer des Titels (Als verfuegbar markieren) und das Ziel der Anfrage (Anfrage aendern, Build 95); Sprachprofil und Tags
    // aendert die App nicht, schickt sie beim Aendern aber unveraendert mit (Seerr setzt bei Filmen sonst Fehlendes zurueck)
    seerrMediaId: intOf(m.id),
    serverId: intOf(r.serverId),
    profileId: intOf(r.profileId),
    rootFolder: text(r.rootFolder, 500) || null,
    languageProfileId: intOf(r.languageProfileId),
    tags: Array.isArray(r.tags) ? r.tags.map(Number).filter((n) => Number.isInteger(n)).slice(0, 100) : []
  };
}

/**
 * Eine gemeldete Meldung (SeerrIssue der Apple-App; entity/Issue.ts von Seerr): Stand 1 offen, 2 geloest; Art 1 Video, 2 Ton, 3 Untertitel, 4 Sonstiges.
 * Die Beschreibung ist der erste Kommentar, die Antworten folgen (nach Nummer geordnet). Unvollstaendiges ergibt null.
 */
function normalizeIssue(r) {
  if (!r || typeof r !== 'object' || !Number.isInteger(+r.id) || +r.id <= 0) return null;
  const m = r.media && typeof r.media === 'object' ? r.media : null;
  if (!m || !Number.isInteger(+m.tmdbId) || (m.mediaType !== 'movie' && m.mediaType !== 'tv')) return null;
  const name = (u) => text(u?.displayName || u?.jellyfinUsername || u?.username, 120);
  const date = (v) => (typeof v === 'string' && !Number.isNaN(Date.parse(v)) ? v : null);
  const comments = (Array.isArray(r.comments) ? r.comments : [])
    .filter((c) => Number.isInteger(+c?.id) && typeof c?.message === 'string')
    .map((c) => ({ id: Number(c.id), message: text(c.message, 4000), author: name(c.user), authorId: intOf(c.user?.id) ?? 0, created: date(c.createdAt) }))
    .sort((a, b) => a.id - b.id);
  return {
    id: Number(r.id),
    type: intOf(r.issueType),
    open: Number(r.status) !== 2,
    season: intOf(r.problemSeason) ?? 0,
    episode: intOf(r.problemEpisode) ?? 0,
    created: date(r.createdAt),
    updated: date(r.updatedAt),
    creatorId: intOf(r.createdBy?.id) ?? 0,
    creatorName: name(r.createdBy),
    mediaType: m.mediaType,
    tmdbId: Number(m.tmdbId),
    comments
  };
}

/** Aktionen an einer Anfrage: Methode und Pfad (zurueckziehen und entfernen sind bei Seerr dasselbe: DELETE, entfernt nur die Anfrage). */
const REQUEST_ACTIONS = Object.freeze({
  approve: ['POST', '/approve'],
  decline: ['POST', '/decline'],
  retry: ['POST', '/retry'],
  withdraw: ['DELETE', ''],
  remove: ['DELETE', '']
});

/** Abfragen, deren Texte von der Sprache abhaengen (Titel, Handlung, Personen); Anmeldung, Anfragen und Rechte nicht (wie die Apple-App). */
const CONTENT_PATHS = ['/search', '/discover/', '/movie/', '/tv/', '/person/', '/collection/', '/genres/'];

/** Kurzform einer Sprache fuer Seerr ("de-DE" -> "de"); Unbrauchbares ergibt '' (dann nimmt Seerr die Anzeigesprache des Seerr-Kontos). */
function seerrLanguage(value) {
  const m = /^([a-z]{2,3})(?:[-_]|$)/i.exec(String(value ?? '').trim());
  return m ? m[1].toLowerCase() : '';
}

/**
 * Der angemeldete Seerr-Benutzer, wie Seerr ihn meldet (/auth/me): Nummer, Name, Rechte (Bitfeld) und das Jellyfin-Konto, zu dem er gehoert.
 * Nur im Speicher, bei jeder Pruefung neu; unbekannte Rechte ergeben 0 (nichts freigeschaltet). Ohne Nummer null.
 */
function normalizeUser(d) {
  if (!d || typeof d !== 'object' || !Number.isInteger(+d.id)) return null;
  const perms = Number(d.permissions);
  return {
    id: Number(d.id),
    displayName: text(d.displayName || d.jellyfinUsername || d.username, 120),
    permissions: Number.isInteger(perms) && perms >= 0 ? perms : 0,
    jellyfinUserId: typeof d.jellyfinUserId === 'string' ? d.jellyfinUserId.slice(0, 64) : ''
  };
}

/**
 * Teil einer Abfrage, ganz kodiert: Seerr prueft sie roh und lehnt auch die Sonderzeichen ab, die encodeURIComponent stehen laesst ("(500) Days", "M*A*S*H",
 * "Mamma Mia!" ergaben 400). Nicht ueber URLSearchParams bauen: das schriebe Leerzeichen als "+", auch das lehnt Seerr ab.
 */
const encode = (v) => encodeURIComponent(v).replace(/[!'()*]/g, (c) => `%${c.charCodeAt(0).toString(16).toUpperCase()}`);

/** Was ein Stand der Antwort heisst, wenn Seerr es nicht besser sagt. */
const statusText = (status) =>
  ({
    401: say('Seerr-Anmeldung abgelaufen', 'Seerr sign-in expired'),
    403: say('Keine Berechtigung oder Kontingent erreicht', 'No permission, or quota reached'),
    404: say('Nicht gefunden', 'Not found'),
    409: say('Bereits angefragt', 'Already requested')
  })[status] ?? Http.statusMessage(status);
const noSeason = () => new SeerrError(say('Keine Staffel gewählt', 'No season selected'));
const strangeAnswer = () => new SeerrError(say('Unerwartete Antwort von Seerr', 'Unexpected response from Seerr'));

/**
 * Nummer der Anfrage, die Seerr angelegt oder geaendert hat. Nennt es trotz Erfolg keine, ist nichts geschehen: bei einer Serie blieb keine Staffel uebrig
 * (202 "No seasons available to request": da, anderweitig angefragt oder ihm unbekannt).
 */
function requestId(r, mediaType) {
  const id = intOf(r?.id);
  if (id !== null) return id;
  throw mediaType === 'tv' ? new SeerrError(say('Seerr nennt dazu keine Staffel, die sich anfragen lässt.', 'Seerr doesn’t list a season you can request.'), { code: 'SEERR_NO_SEASONS' }) : strangeAnswer();
}

class SeerrClient {
  /** Nur mit der Sitzung des Jellyfin-Kontos (Cookie connect.sid); einen API-Schluessel gibt es seit Version 10 nicht mehr (Entscheidung E12).
   * language: Sprache der Texte (Kurzform oder eine Funktion, die sie liefert), geht als language= an die Abfragen von Titeln, Suche und Personen.
   * @param {{baseUrl:string, cookie?:string|null, fetch?:typeof fetch, language?:string|(() => string)}} o */
  constructor({ baseUrl, cookie = null, fetch = globalThis.fetch, language = '' }) {
    this.baseUrl = baseUrl.replace(/\/+$/, '');
    this.cookie = cookie;
    this.fetch = fetch;
    this.language = language;
  }

  headers(extra = {}) {
    const h = { Accept: 'application/json', ...extra };
    if (this.cookie) h.Cookie = `connect.sid=${this.cookie}`;
    return h;
  }

  async request(method, path, { query, body, timeout = 20000, signal } = {}) {
    // Ohne Angabe liefert Seerr Titel und Handlung in der Anzeigesprache des Seerr-Kontos, die zur App nicht passen muss (Apple: Build 92)
    if (method === 'GET' && CONTENT_PATHS.some((p) => path.startsWith(p)) && !query?.language) {
      const lang = seerrLanguage(typeof this.language === 'function' ? this.language() : this.language);
      if (lang) query = { ...query, language: lang };
    }
    const q = query ? `?${Object.entries(query).filter(([, v]) => v !== undefined && v !== null && v !== '').map(([k, v]) => `${encode(k)}=${encode(v)}`).join('&')}` : '';
    const init = { method, headers: this.headers(body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...(signal ? { signal } : {}) };
    if (body !== undefined) init.body = JSON.stringify(body);
    const { res, text: answer } = await fetchSeerr(this.fetch, `${this.baseUrl}/api/v1${path}${q}`, init, timeout);
    if (!res.ok) {
      const said = Http.parseJson(answer)?.message;
      // Reicht das Kontingent nicht, antwortet Seerr wie ohne das Recht (403), nur der Satz nennt den Grund ("Series Quota exceeded.")
      if (res.status === 403 && /quota exceeded/i.test(said)) throw new SeerrError(say('Das Kontingent reicht dafür nicht.', 'That’s more than the request limit allows.'), { status: 403, body: answer, code: 'SEERR_QUOTA' });
      const refused = res.status === 401 || res.status === 403;
      const status = refused ? await this.refusal(path, signal) : res.status;
      const own = refused || status === 409 ? '' : said;
      throw new SeerrError(own || statusText(status), { status, body: answer });
    }
    if (!answer) return null;
    const data = Http.parseJson(answer);
    if (data === undefined) throw strangeAnswer(); // eine Webseite statt der Schnittstelle
    return data;
  }

  /**
   * Was eine Ablehnung heisst. Ohne gueltige Sitzung antwortet Seerr genauso wie ohne das Recht dazu (403, server/middleware/auth.ts), und manche Aktion ohne
   * Recht lehnt es mit 401 ab (Seerr 3.5.1). Erst /auth/me trennt beides: in der App heisst 401 immer, dass die Anmeldung abgelaufen ist, und 403, dass Seerr
   * es diesem Konto nicht erlaubt. Kommt die Nachfrage nicht an, bleibt es bei der Ablehnung.
   */
  async refusal(path, signal) {
    if (path === '/auth/me') return 401;
    return this.request('GET', '/auth/me', { signal }).then(() => 403, (e) => (e.status === 401 ? 401 : 403));
  }

  /** Angemeldeter Benutzer mit seinen Rechten (prueft zugleich, ob die Sitzung gilt), siehe normalizeUser; ohne Nummer ein Fehler. */
  async me({ signal, timeout } = {}) {
    const u = normalizeUser(await this.request('GET', '/auth/me', { signal, timeout }));
    if (!u) throw new SeerrError(say('Seerr hat keinen Benutzer gemeldet', 'Seerr didn’t return a user'));
    return u;
  }

  /** Meldet die Sitzung bei Seerr ab (beim Trennen, Abmelden, Entfernen des Profils und bei einer fremden Sitzung); Fehler zaehlen nicht. */
  async logout() {
    if (!this.cookie) return;
    await this.request('POST', '/auth/logout', { timeout: 5000 }).catch(() => {});
  }

  /** @returns {Promise<ReturnType<typeof normalizeResult>[]>} nur Filme und Serien */
  async search(query, page = 1) {
    const r = await this.request('GET', '/search', { query: { query, page } });
    return (r?.results ?? []).map(normalizeResult).filter(Boolean);
  }

  /**
   * Filme, die gerade im Trend liegen (GET /discover/trending, Seerr mischt dort Filme, Serien und Personen). Serien, Personen, doppelte Eintraege und gesperrte Titel
   * (Stand 6) fallen weg, geloeschte (7) bleiben (sie lassen sich wieder anfragen); es werden hoechstens drei Seiten gelesen, bis `limit` Filme da sind. Scheitert
   * eine spaetere Seite, bleibt es bei dem, was schon da ist.
   * Zusaetzlich zum normalisierten Ergebnis: `rating` (TMDB-Bewertung, eine Nachkommastelle, sonst null) und `backdropPath` (Hintergrundbild, sonst null).
   * @returns {Promise<(ReturnType<typeof normalizeResult> & { rating: number|null, backdropPath: string|null })[]>}
   */
  async trending({ limit = 20 } = {}) {
    const seen = new Set();
    const out = [];
    for (let page = 1; page <= 3 && out.length < limit; page++) {
      let r;
      try {
        r = await this.request('GET', '/discover/trending', { query: { page } });
      } catch (e) {
        if (page === 1) throw e;
        break;
      }
      for (const raw of r?.results ?? []) {
        const n = normalizeResult(raw);
        if (n?.mediaType !== 'movie' || SeerrState.isBlocklisted(n.status) || seen.has(n.id)) continue;
        seen.add(n.id);
        // Bewertung und Hintergrundbild kommen fuers Banner der Startseite mit (gut bewertete Trend-Titel); die Karten brauchen sie nicht
        out.push({ ...n, rating: ratingOf(raw.voteAverage), backdropPath: TMDB_PATH.test(raw.backdropPath ?? '') ? raw.backdropPath : null });
      }
      if (page >= (Number(r?.totalPages) || 1)) break;
    }
    return out.slice(0, limit);
  }

  /**
   * Eine Seite der Trends einer Art und eines Zeitraums (Top 10, src/shared/rankings.js liest sie mit parsePage): roh, wie Seerr sie liefert. Das aktuelle
   * Seerr nimmt mediaType und timeWindow an; aeltere uebergehen beide (gemischte Liste, Trends von heute).
   */
  async trendingPage({ mediaType, timeWindow, page = 1 }) {
    if (mediaType !== 'movie' && mediaType !== 'tv') throw new SeerrError('Unbekannter Medientyp');
    const p = Math.max(1, Math.min(50, Math.trunc(Number(page)) || 1));
    return this.request('GET', '/discover/trending', { query: { page: p, mediaType, timeWindow: timeWindow === 'day' ? 'day' : 'week' } });
  }

  /**
   * Meldet ein Problem zu einem Titel (Seerr: "Issues"). Seerr will seine eigene Medien-Nummer, nicht die TMDB-Nummer: sie steht in den Details des Titels (mediaInfo.id)
   * und gibt es nur, wenn Seerr den Titel kennt (angefragt oder aus der Bibliothek synchronisiert). Der Kommentar ist freiwillig; Seerr verlangt aber einen Text,
   * deshalb ersetzt ein leerer Kommentar durch `fallbackMessage` (die Oberflaeche liefert ihn in ihrer Sprache).
   * Bei Serien gelten Staffel und Folge (0 = alle).
   * @param {{mediaType:'movie'|'tv', tmdbId:number, issueType:number, message?:string, fallbackMessage?:string, season?:number, episode?:number}} o
   * @returns {Promise<{ id: number }>}
   */
  async reportIssue({ mediaType, tmdbId, issueType, message = '', fallbackMessage = '', season = 0, episode = 0 } = {}) {
    if (mediaType !== 'movie' && mediaType !== 'tv') throw new SeerrError('Unbekannter Medientyp');
    if (!Number.isInteger(+tmdbId) || +tmdbId <= 0) throw new SeerrError('Ungueltige Titel-ID');
    if (!Object.values(ISSUE_TYPES).includes(Number(issueType))) throw new SeerrError('Unbekannte Art des Problems');
    const info = await this.request('GET', `/${mediaType}/${Number(tmdbId)}`);
    const mediaId = Number(info?.mediaInfo?.id);
    if (!Number.isInteger(mediaId) || mediaId <= 0) {
      const unknown = say(
        'Seerr kennt diesen Titel noch nicht. Synchronisiere die Bibliothek in Seerr (Einstellungen\u00A0› Jellyfin\u00A0› Bibliotheken) und versuche es erneut.',
        'Seerr doesn’t know this title yet. Sync the library in Seerr (Settings\u00A0› Jellyfin\u00A0› Libraries) and try again.'
      );
      throw new SeerrError(unknown, { status: 404 });
    }
    const nonNegative = (v) => (Number.isInteger(+v) && +v >= 0 ? +v : 0);
    const body = {
      issueType: Number(issueType),
      message: text(message, 2000).trim() || text(fallbackMessage, 2000).trim() || '-',
      mediaId,
      ...(mediaType === 'tv' ? { problemSeason: nonNegative(season), problemEpisode: nonNegative(episode) } : {})
    };
    let r;
    try {
      r = await this.request('POST', '/issue', { body });
    } catch (e) {
      // 403: das Konto darf keine Probleme melden (Berechtigung "Probleme melden" fehlt); 401 bleibt der Abmeldefall (SEERR_AUTH)
      if (e.status === 403) throw new SeerrError(say('Dein Seerr-Konto darf keine Probleme melden.', 'Your Seerr account isn’t allowed to report problems.'), { status: 403, body: e.body });
      throw e;
    }
    const id = intOf(r?.id);
    if (id === null) throw strangeAnswer();
    return { id };
  }

  /** Einzelheiten zu einem Titel (Beschreibung, Besetzung, Bewertung ...), siehe normalizeDetails. */
  async details(mediaType, mediaId) {
    if (mediaType !== 'movie' && mediaType !== 'tv') throw new SeerrError('Unbekannter Medientyp');
    if (!Number.isFinite(+mediaId) || +mediaId <= 0) throw new SeerrError('Ungueltige Titel-ID');
    const r = await this.request('GET', `/${mediaType}/${Number(mediaId)}`);
    const d = normalizeDetails(mediaType, r);
    if (!d) throw strangeAnswer();
    return d;
  }

  /**
   * Eine Seite der Anfragen, neueste zuerst (GET /request, wie Seerr 3.5.1: take, skip, filter all, sort added; userId: nur die Anfragen dieses
   * Benutzers, requestedBy). received zaehlt auch unlesbare Eintraege (dort beginnt die naechste Seite), total ist pageInfo.results (sonst null).
   * @returns {Promise<{requests: ReturnType<typeof normalizeRequest>[], received: number, asked: number, total: number|null}>}
   */
  async requestPage({ userId = null, skip = 0, take = 50 } = {}) {
    const t = Math.min(1000, Math.max(1, Math.trunc(Number(take)) || 50));
    const s = Math.max(0, Math.trunc(Number(skip)) || 0);
    const query = { take: t, skip: s, filter: 'all', sort: 'added', ...(Number.isInteger(userId) && userId > 0 ? { requestedBy: userId } : {}) };
    const r = await this.request('GET', '/request', { query });
    const raw = Array.isArray(r?.results) ? r.results : [];
    const total = Number(r?.pageInfo?.results);
    return { requests: raw.map(normalizeRequest).filter(Boolean), received: raw.length, asked: t, total: Number.isInteger(total) && total >= 0 ? total : null };
  }

  /** Titel, Jahr, Bild und Stand eines Titels (fuer die Plakate der Anfragen), wie ein Suchergebnis; null, wenn die Antwort keinen Titel hat. */
  async media(mediaType, tmdbId) {
    if (mediaType !== 'movie' && mediaType !== 'tv') throw new SeerrError('Unbekannter Medientyp');
    if (!Number.isInteger(+tmdbId) || +tmdbId <= 0) throw new SeerrError('Ungueltige Titel-ID');
    const d = await this.request('GET', `/${mediaType}/${Number(tmdbId)}`);
    return normalizeResult(d && typeof d === 'object' ? { ...d, mediaType } : null);
  }

  /**
   * Aendert eine Anfrage: genehmigen, ablehnen, erneut versuchen (Recht "Anfragen verwalten"), zurueckziehen (eigene, solange sie wartet) oder
   * entfernen (verwalten). Entfernt nur die Anfrage, nie den Titel oder seine Dateien. Seerr prueft die Rechte selbst.
   */
  async requestAction(id, action) {
    const spec = REQUEST_ACTIONS[action];
    if (!spec) throw new SeerrError('Unbekannte Aktion');
    if (!Number.isInteger(+id) || +id <= 0) throw new SeerrError('Ungueltige Anfrage');
    await this.request(spec[0], `/request/${Number(id)}${spec[1]}`);
  }

  /** Empfohlene (kind "recommendations") oder aehnliche Titel ("similar"): die erste Seite von Seerr mit dem Stand je Titel, ohne den Titel selbst. */
  async related(mediaType, tmdbId, kind) {
    if (mediaType !== 'movie' && mediaType !== 'tv') throw new SeerrError('Unbekannter Medientyp');
    if (kind !== 'recommendations' && kind !== 'similar') throw new SeerrError('Unbekannte Liste');
    if (!Number.isInteger(+tmdbId) || +tmdbId <= 0) throw new SeerrError('Ungueltige Titel-ID');
    const r = await this.request('GET', `/${mediaType}/${Number(tmdbId)}/${kind}`, { query: { page: 1 } });
    return titleList(r?.results, mediaType).filter((x) => !(x.mediaType === mediaType && x.id === Number(tmdbId)));
  }

  /** Die Filme einer Filmreihe in der Reihenfolge von Seerr (nach Erscheinen). */
  async collection(id) {
    if (!Number.isInteger(+id) || +id <= 0) throw new SeerrError('Ungueltige Filmreihe');
    const r = await this.request('GET', `/collection/${Number(id)}`);
    return titleList(r?.parts, 'movie');
  }

  /** Bewertung von IMDb zu einem Film, wie Seerr sie holt ({ score, votes }); null ohne Bewertung. (Rotten Tomatoes ordnet Seerr nur ueber den Titel zu: nicht uebernommen.) */
  async imdbRating(tmdbId) {
    if (!Number.isInteger(+tmdbId) || +tmdbId <= 0) throw new SeerrError('Ungueltige Titel-ID');
    const r = await this.request('GET', `/movie/${Number(tmdbId)}/ratingscombined`);
    const score = Number(r?.imdb?.criticsScore);
    if (!Number.isFinite(score) || score <= 0) return null;
    const votes = intOf(r.imdb.criticsScoreCount);
    return { score, votes: votes && votes > 0 ? votes : null };
  }

  /** Eine Person mit Biografie, Lebensdaten und Bild (normalizePerson); ohne Namen ein Fehler. */
  async person(id) {
    if (!Number.isInteger(+id) || +id <= 0) throw new SeerrError('Ungueltige Person');
    const p = normalizePerson(Number(id), await this.request('GET', `/person/${Number(id)}`));
    if (!p) throw strangeAnswer();
    // Leere Biografie in der Sprache der App (TMDB hat keine Uebersetzung): die englische, wie die Apple-App (Build 95, SeerrPerson.needsFallback).
    // Ein Fehler dabei aendert nichts am Rest der Seite.
    const lang = seerrLanguage(typeof this.language === 'function' ? this.language() : this.language);
    if (!p.biography && lang && lang !== 'en') {
      const en = await this.request('GET', `/person/${Number(id)}`, { query: { language: 'en' } }).catch(() => null);
      const fallback = normalizePerson(Number(id), en)?.biography;
      if (fallback) p.biography = fallback;
    }
    return p;
  }

  /** Filmografie einer Person mit dem Stand jedes Titels (buildFilmography). */
  async filmography(id) {
    if (!Number.isInteger(+id) || +id <= 0) throw new SeerrError('Ungueltige Person');
    return buildFilmography(await this.request('GET', `/person/${Number(id)}/combined_credits`));
  }

  /** Kontingent des Benutzers fuer Filme und Serien (normalizeQuota). */
  async quota(userId) {
    if (!Number.isInteger(+userId) || +userId <= 0) throw new SeerrError('Unbekannter Benutzer');
    return normalizeQuota(await this.request('GET', `/user/${Number(userId)}/quota`));
  }

  /**
   * Stellt eine Anfrage: einen Film oder bei Serien die gewaehlten Staffeln (seasons: Nummern; ohne: alle). Immer eine allgemeine Anfrage, nie eine 4K-Anfrage
   * (wie die Apple-App, auch mit dem Recht dazu). Seerr prueft Rechte, Kontingent und doppelte Anfragen selbst.
   * @returns {Promise<{id:number, requestStatus:number|null, mediaStatus:number|null}>}
   *   requestStatus: 1 wartet auf Freigabe, 2 freigegeben, 3 abgelehnt. mediaStatus: siehe MEDIA_STATUS.
   */
  async requestMedia({ mediaType, mediaId, seasons = null }) {
    if (mediaType !== 'movie' && mediaType !== 'tv') throw new SeerrError('Unbekannter Medientyp');
    if (!Number.isFinite(+mediaId) || +mediaId <= 0) throw new SeerrError('Ungueltige Titel-ID');
    let chosen = 'all';
    if (mediaType === 'tv' && Array.isArray(seasons)) {
      chosen = [...new Set(seasons.map(Number).filter((n) => Number.isInteger(n) && n > 0 && n < 1000))].sort((a, b) => a - b);
      if (!chosen.length) throw noSeason();
    }
    const body = { mediaType, mediaId: Number(mediaId), is4k: false, ...(mediaType === 'tv' ? { seasons: chosen } : {}) };
    const r = await this.request('POST', '/request', { body });
    return { id: requestId(r, mediaType), requestStatus: Number(r.status) || null, mediaStatus: Number(r.media?.status) || null };
  }

  // ---------- Anfragen verwalten (Apple-App Build 94/95; server/routes/request.ts, media.ts, service.ts, user von Seerr) ----------

  /** Aendert eine ausstehende Anfrage (PUT /request/<n>): body ist der ganze Stand (JCSeerrRequests.editBody) bzw. { mediaType: 'tv', seasons }. */
  async updateRequest(id, body) {
    if (!Number.isInteger(+id) || +id <= 0) throw new SeerrError('Ungueltige Anfrage');
    if (!body || (body.mediaType !== 'movie' && body.mediaType !== 'tv')) throw new SeerrError('Unbekannter Medientyp');
    if (body.mediaType === 'tv' && (!Array.isArray(body.seasons) || !body.seasons.length)) throw noSeason();
    requestId(await this.request('PUT', `/request/${Number(id)}`, { body }), body.mediaType);
  }

  /** Zielserver fuer Filme (Radarr) bzw. Serien (Sonarr): GET /service/radarr|sonarr. */
  async services(movie) {
    const r = await this.request('GET', `/service/${movie ? 'radarr' : 'sonarr'}`);
    return (Array.isArray(r) ? r : [])
      .filter((s) => Number.isInteger(+s?.id))
      .map((s) => ({ id: Number(s.id), name: text(s.name, 120) || `Server ${s.id}`, is4k: s.is4k === true, isDefault: s.isDefault === true, activeProfileId: intOf(s.activeProfileId), activeDirectory: text(s.activeDirectory, 500) || null }));
  }

  /** Qualitaetsprofile und Stammordner eines Zielservers: GET /service/radarr|sonarr/<n>. */
  async serviceChoices(movie, serverId) {
    if (!Number.isInteger(+serverId) || +serverId < 0) throw new SeerrError('Ungueltiger Server');
    const r = await this.request('GET', `/service/${movie ? 'radarr' : 'sonarr'}/${Number(serverId)}`);
    return {
      profiles: (Array.isArray(r?.profiles) ? r.profiles : []).filter((p) => Number.isInteger(+p?.id)).map((p) => ({ id: Number(p.id), name: text(p.name, 120) || say(`Profil ${p.id}`, `Profile ${p.id}`) })),
      folders: (Array.isArray(r?.rootFolders) ? r.rootFolders : []).map((f) => text(f?.path, 500)).filter(Boolean)
    };
  }

  /** Die Benutzer von Seerr nach Namen (fuer "Anfragen als"): GET /user?take=1000&sort=displayname. */
  async requesters() {
    const r = await this.request('GET', '/user', { query: { take: 1000, sort: 'displayname' } });
    return (Array.isArray(r?.results) ? r.results : [])
      .filter((u) => Number.isInteger(+u?.id))
      .map((u) => ({ id: Number(u.id), name: text(u.displayName || u.jellyfinUsername || u.username || u.email, 120) || say(`Benutzer ${u.id}`, `User ${u.id}`) }));
  }

  /**
   * Setzt den Stand eines Titels bei Seerr auf "verfuegbar" (POST /media/<Seerr-Nummer>/available; Recht "Anfragen verwalten"). seasons: die Staffeln einer
   * Serie, die damit da sind (wie die Apple-App); ohne sie blieben die angefragten Staffeln bei Seerr offen, obwohl die Serie als verfuegbar gilt.
   */
  async markAvailable(seerrMediaId, { is4k = false, seasons = null } = {}) {
    if (!Number.isInteger(+seerrMediaId) || +seerrMediaId <= 0) throw new SeerrError('Ungueltiger Titel');
    const numbers = (Array.isArray(seasons) ? seasons : []).filter((n) => Number.isInteger(n) && n > 0 && n < 1000);
    await this.request('POST', `/media/${Number(seerrMediaId)}/available`, { body: { is4k: is4k === true, ...(numbers.length ? { seasons: numbers.map((seasonNumber) => ({ seasonNumber })) } : {}) } });
  }

  // ---------- Gemeldete Probleme (Apple-App Build 94; server/routes/issue.ts) ----------

  /** Die zuletzt geaenderten Meldungen (offen oder geloest), mit der Zahl, die Seerr nennt. */
  async issues({ open = true, take = 50 } = {}) {
    const r = await this.request('GET', '/issue', { query: { take: Math.max(1, Math.min(200, Number(take) || 50)), skip: 0, sort: 'modified', filter: open ? 'open' : 'resolved' } });
    const list = (Array.isArray(r?.results) ? r.results : []).map(normalizeIssue).filter(Boolean);
    const total = Number(r?.pageInfo?.results);
    return { issues: list, total: Number.isInteger(total) ? total : list.length };
  }
  async issue(id) {
    if (!Number.isInteger(+id) || +id <= 0) throw new SeerrError('Ungueltige Meldung');
    return normalizeIssue(await this.request('GET', `/issue/${Number(id)}`));
  }
  async commentIssue(id, message) {
    if (!Number.isInteger(+id) || +id <= 0) throw new SeerrError('Ungueltige Meldung');
    const m = String(message ?? '').trim().slice(0, 2000);
    if (!m) throw new SeerrError(say('Der Kommentar ist leer', 'The comment is empty'));
    await this.request('POST', `/issue/${Number(id)}/comment`, { body: { message: m } });
  }
  async setIssueResolved(id, resolved) {
    if (!Number.isInteger(+id) || +id <= 0) throw new SeerrError('Ungueltige Meldung');
    await this.request('POST', `/issue/${Number(id)}/${resolved ? 'resolved' : 'open'}`);
  }
  async deleteIssue(id) {
    if (!Number.isInteger(+id) || +id <= 0) throw new SeerrError('Ungueltige Meldung');
    await this.request('DELETE', `/issue/${Number(id)}`);
  }

  // ---------- Entdecken und Merkliste (wie SeerrDiscover und SeerrWatchlist der Apple-App, Build 94; am Quelltext von Seerr belegt) ----------

  /**
   * Eine Seite einer Entdecken-Liste (GET /discover/movies, /discover/tv, /discover/movies/upcoming, /discover/tv/upcoming; genre nur bei den
   * beliebten; /discover/trending mit mediaType, "Im Trend" unter Filme und Serien, Apple 116.13): nur die Art der Liste, ohne gesperrte, jeder Titel
   * einmal. Die Trendliste mischt Filme, Serien und Personen; aktuelles Seerr liefert mit mediaType nur die Art, aelteres uebergeht es (darum hier
   * gesiebt). hasMore: Seerr hat weitere Seiten.
   */
  async discover(path, { page = 1, genre = null, mediaType: wanted = null } = {}) {
    const kinds = { '/discover/movies': 'movie', '/discover/tv': 'tv', '/discover/movies/upcoming': 'movie', '/discover/tv/upcoming': 'tv' };
    const trending = path === '/discover/trending';
    const mediaType = trending ? (wanted === 'movie' || wanted === 'tv' ? wanted : null) : kinds[path];
    if (!mediaType) throw new SeerrError('Unbekannte Liste');
    const p = Math.max(1, Math.min(500, Math.trunc(Number(page)) || 1));
    const g = Number.isInteger(+genre) && +genre > 0 && !trending && !path.endsWith('/upcoming') ? Number(genre) : null;
    const r = await this.request('GET', path, { query: { page: p, ...(g ? { genre: g } : {}), ...(trending ? { mediaType } : {}) } });
    const seen = new Set();
    const titles = [];
    for (const raw of Array.isArray(r?.results) ? r.results : []) {
      // In der gemischten Trendliste zaehlt nur, was Seerr selbst als Film bzw. Serie nennt
      const n = normalizeResult({ ...raw, mediaType: raw?.mediaType ?? (trending ? null : mediaType) });
      if (!n || n.mediaType !== mediaType || SeerrState.isBlocklisted(n.status) || seen.has(n.id)) continue;
      seen.add(n.id);
      titles.push(n);
    }
    const totalPages = Number(r?.totalPages);
    return { titles, page: p, hasMore: Number.isFinite(totalPages) ? p < totalPages : titles.length > 0 };
  }

  /** Genres einer Art (GET /genres/movie, /genres/tv): Eintraege ohne Nummer oder Namen fallen weg, nach Namen geordnet. */
  async genres(mediaType) {
    if (mediaType !== 'movie' && mediaType !== 'tv') throw new SeerrError('Unbekannter Medientyp');
    const r = await this.request('GET', `/genres/${mediaType}`);
    return (Array.isArray(r) ? r : [])
      .map((g) => ({ id: Number(g?.id), name: text(g?.name, 80).trim() }))
      .filter((g) => Number.isInteger(g.id) && g.id > 0 && g.name)
      .sort((a, b) => a.name.localeCompare(b.name, seerrLanguage(typeof this.language === 'function' ? this.language() : this.language) || undefined, { sensitivity: 'base' }));
  }

  /**
   * Die juengsten gemerkten Titel (GET /discover/watchlist, erste Seite; dort ist id die Nummer des Eintrags, tmdbId die des Titels) mit Plakat und
   * Stand, in der Reihenfolge von Seerr; jeder Titel einmal, hoechstens limit. Ein Titel, der sich nicht laden laesst, faellt weg.
   */
  async watchlist({ limit = 20 } = {}) {
    const r = await this.request('GET', '/discover/watchlist', { query: { page: 1 } });
    const seen = new Set();
    const entries = [];
    for (const e of Array.isArray(r?.results) ? r.results : []) {
      const type = e?.mediaType;
      const id = Number(e?.tmdbId);
      if ((type !== 'movie' && type !== 'tv') || !Number.isInteger(id) || id <= 0 || seen.has(`${type}:${id}`)) continue;
      seen.add(`${type}:${id}`);
      entries.push({ type, id });
      if (entries.length >= limit) break;
    }
    const titles = await Promise.all(entries.map((e) => this.media(e.type, e.id).catch(() => null)));
    return titles.filter(Boolean);
  }

  /** Merkt einen Titel (POST /watchlist) oder nimmt ihn von der Merkliste (DELETE /watchlist/<tmdbId>); schon gemerkt (409) bzw. nicht gemerkt (404) ist der gewuenschte Stand. */
  async setWatchlisted(on, { mediaType, tmdbId, title = '' }) {
    if (mediaType !== 'movie' && mediaType !== 'tv') throw new SeerrError('Unbekannter Medientyp');
    if (!Number.isInteger(+tmdbId) || +tmdbId <= 0) throw new SeerrError('Ungueltige Titel-ID');
    try {
      if (on) await this.request('POST', '/watchlist', { body: { tmdbId: Number(tmdbId), mediaType, title: text(title, 300) } });
      else await this.request('DELETE', `/watchlist/${Number(tmdbId)}`, { query: { mediaType } });
    } catch (e) {
      if (!(e instanceof SeerrError && e.status === (on ? 409 : 404))) throw e;
    }
    return on;
  }
}

return { MEDIA_STATUS, ISSUE_TYPES, CONTENT_PATHS, REQUEST_ACTIONS, SeerrError, SeerrClient, normalizeSeerrUrl, candidateSeerrUrls, probeSeerr, loginWithJellyfin, quickConnectInitiate, quickConnectAuthenticate, quickConnectAllowed, validQuickCode, validQuickSecret, qcProblem, sessionCookieFrom, normalizeResult, normalizeDetails, normalizeUser, normalizeRequest, normalizeIssue, normalizeQuota, normalizePerson, buildFilmography, crewRole, seerrLanguage, tmdbImageUrl };
});
