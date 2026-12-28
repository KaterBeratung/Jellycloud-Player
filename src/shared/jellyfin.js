/* Gemeinsames Modul: laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCJellyfin) in der Oberflaeche der Web-/Handy-Fassung (src/web).
   Keine eigenen Abhaengigkeiten ausser dem eingespeisten fetch; `node:os` nur, wenn es Node gibt. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(typeof require === 'function' ? require : null, require('./bitrate'), require('./app-language'), require('./http'));
  else root.JCJellyfin = factory(null, root.JCBitrate, root.JCAppLanguage, root.JCHttp);
})(typeof self !== 'undefined' ? self : this, function (nodeRequire, Bitrate, AppLanguage, Http) {
  'use strict';

  const os = nodeRequire ? nodeRequire('node:os') : null;
  const say = AppLanguage.text;
const TICKS_PER_SECOND = 10_000_000;

/**
 * Jellyfin haengt das Token als ApiKey (aeltere Fassungen: api_key) an die Adresse des Stroms und der Untertitel (StreamInfo.ToUrl, nachgelesen im
 * Quelltext von Jellyfin, Plan Q5). mpv und Media3 senden es im Kopf (Authorization), den der Server fuer jede Anfrage annimmt; darum faellt es hier
 * aus der Adresse. So steht es nie in Adressen, die ein Player oeffnet, anzeigt oder protokolliert. Alles andere bleibt Zeichen fuer Zeichen gleich.
 */
function withoutAccessToken(url) {
  if (typeof url !== 'string') return url;
  const q = url.indexOf('?');
  if (q < 0) return url;
  const hash = url.indexOf('#', q);
  const query = url.slice(q + 1, hash < 0 ? undefined : hash);
  const kept = query.split('&').filter((part) => part && !/^api_?key(=|$)/i.test(part));
  return `${url.slice(0, q)}${kept.length ? `?${kept.join('&')}` : ''}${hash < 0 ? '' : url.slice(hash)}`;
}

/**
 * Fehler von Jellyfin. code: "OFFLINE" (Server nicht erreicht), "TIMEOUT" (keine Antwort in der Frist), "NOT_JELLYFIN" (etwas anderes antwortet, etwa die
 * Anmeldeseite eines WLANs), "MOVED" (die App benutzt inzwischen die andere Adresse, whileUsed), bei der Adresspruefung auch "ADDRESS" (die eingegebene Adresse
 * stimmt nicht) und "CERTIFICATE" (das Zertifikat des Servers gilt nicht), sonst null; er geht als einziges Merkmal neben status ueber die IPC-Grenze und trennt
 * in der Oberflaeche "nicht erreichbar" von einer Antwort.
 */
class JellyfinError extends Error {
  constructor(message, { status = 0, body = null, code = null } = {}) {
    super(message);
    this.name = 'JellyfinError';
    this.status = status;
    this.body = body;
    this.code = code;
  }
}

/** Eine eingegebene Serveradresse ohne Leerraum; leer: Fehler ADDRESS. */
function typedAddress(input) {
  const s = String(input ?? '').trim();
  if (!s) throw new JellyfinError(say('Server-Adresse fehlt', 'Server address missing'), { code: 'ADDRESS' });
  return s;
}

/** Schema ergaenzen (http), Host klein, Standardport, Anfrage, Fragment und Zugangsdaten weg (new URL), Pfad-Reste wie /web/index.html und schliessende Schraegstriche weg. */
function normalizeServerUrl(input) {
  let s = typedAddress(input);
  if (!/^https?:\/\//i.test(s)) s = `http://${s}`;
  let u = null;
  try {
    u = new URL(s);
  } catch {
    /* keine Adresse */
  }
  if (!u?.hostname) throw new JellyfinError(say('Ungültige Server-Adresse', 'Invalid server address'), { code: 'ADDRESS' });
  const p = u.pathname.replace(/\/web(\/.*)?$/i, '').replace(/\/+$/, '');
  return `${u.origin}${p}`;
}

/** Ohne Schema probieren wir https, dann http, dann http mit Standardport 8096. */
function candidateUrls(input) {
  const s = typedAddress(input);
  if (/^https?:\/\//i.test(s)) return [normalizeServerUrl(s)];
  const withHttps = normalizeServerUrl(`https://${s}`);
  const withHttp = normalizeServerUrl(`http://${s}`);
  const out = [withHttps, withHttp];
  try {
    if (!new URL(withHttp).port) out.push(normalizeServerUrl(`http://${s.replace(/\/.*$/, '')}:8096`));
  } catch {
    /* ignorieren */
  }
  return out;
}

/** Gruende, aus denen eine Adresse nicht antwortet; en: derselbe Satz auf Englisch (das Protokoll ist deutsch, die Meldung in der Sprache der App). */
const UNTRUSTED = { rank: 2, text: 'Zertifikat nicht vertrauenswürdig', en: 'untrusted certificate' };
const NET_REASONS = [
  { codes: /TIMED_OUT|ETIMEDOUT|CONNECT_TIMEOUT/, rank: 2, text: 'Zeitüberschreitung', en: 'timed out' },
  { codes: /NAME_NOT_RESOLVED|NAME_RESOLUTION_FAILED|ENOTFOUND|EAI_AGAIN/, rank: 2, text: 'Name des Servers unbekannt', en: 'unknown server name' },
  { codes: /INTERNET_DISCONNECTED|ADDRESS_UNREACHABLE|NETWORK_CHANGED|NETWORK_ACCESS_DENIED|ENETUNREACH|EHOSTUNREACH/, rank: 2, text: 'Netz nicht erreichbar', en: 'network unreachable' },
  { codes: /SSL|TLS|EPROTO/, rank: 1, text: 'Sichere Verbindung gescheitert', en: 'secure connection failed' },
  { codes: /CONNECTION_REFUSED|ECONNREFUSED|CONNECTION_RESET|ECONNRESET|CONNECTION_CLOSED|CONNECTION_ABORTED|EMPTY_RESPONSE|UND_ERR_SOCKET|EPIPE/, rank: 0, text: 'Verbindung abgelehnt', en: 'connection refused' }
];

/**
 * Grund eines gescheiterten Versuchs der Adresspruefung und wie viel er ueber den Server sagt (Apple JellyfinClient.meaning, Build 115.9):
 * 3 er antwortete, ist aber kein Jellyfin; 2 Name unbekannt, Frist, kein Netz und Uebriges (gilt fuer die ganze Adresse) und ein Zertifikat, das nicht gilt
 * (dort antwortet ein Server); 1 die sichere Verbindung scheiterte (betrifft nur https); 0 abgelehnt oder abgebrochen (an diesem Port lauscht nichts, unter
 * anderem Schema oder Port kann der Server laufen).
 * code: der Fehlercode des Netzes (Chromium "ERR_…", Node "E…"), fuer das Protokoll; der Text allein sagt nicht immer, was geschah.
 * @returns {{rank:number, code:string, text:string, en:string}}
 */
function probeReason(failure) {
  if (failure instanceof JellyfinError) return { rank: 3, code: failure.status ? String(failure.status) : '', text: failure.message, en: failure.en ?? failure.message };
  const e = ['OFFLINE', 'TIMEOUT', 'CERTIFICATE'].includes(failure?.code) ? failure.cause : failure; // was das Netz selbst sagt (http.js)
  const raw = `${e?.cause?.code ?? e?.code ?? ''} ${e?.message ?? ''}`;
  const code = (raw.match(/\b(ERR_[A-Z0-9_]+)/) ?? raw.match(/\b(E[A-Z]{4,}|UND_ERR_[A-Z_]+|CERT_[A-Z_]+|DEPTH_ZERO_SELF_SIGNED_CERT|SELF_SIGNED_CERT_IN_CHAIN|UNABLE_TO_[A-Z_]+)\b/))?.[1] ?? '';
  if (failure?.code === 'CERTIFICATE') return { ...UNTRUSTED, code };
  if (e?.name === 'AbortError') return { ...NET_REASONS[0], code: code || 'TIMEOUT' };
  const message = String(e?.message || e || 'Netzwerkfehler');
  return { ...(NET_REASONS.find((r) => r.codes.test(code)) ?? { rank: 2, text: message, en: message }), code };
}

/** Die Adresse eines Versuchs fuer das Protokoll: Schema, Name, Port und Pfad; nie Benutzer, Kennwort, Abfrage oder Anker (Apple JellyfinClient.traced). */
function tracedUrl(url) {
  try {
    const u = new URL(url);
    return `${u.protocol}//${u.host}${u.pathname === '/' ? '' : u.pathname}`;
  } catch {
    return '?';
  }
}

/**
 * Findet einen erreichbaren Jellyfin-Server und liefert die oeffentlichen Infos. Ohne Schema der Reihe nach https, http, http mit Port 8096. Im
 * Fehlerfall nennt die Meldung den Grund, der am meisten sagt (probeReason; gleich viel: der zuerst gefundene, https vor http), nicht den letzten:
 * Apple 115.9, eine Adresse ohne Schema, deren Server nur http spricht, meldete sonst die abgelehnte Verbindung von https. Jeder Versuch steht mit
 * Adresse und Grund im Protokoll (log), ohne Zugangsdaten. Leitet eine Adresse um, gilt die, unter der der Server antwortet (http.js locate);
 * asked ist die gefragte.
 * @param {(line:string)=>void} [log]
 */
async function probeServer(input, fetchImpl = globalThis.fetch, { log = null } = {}) {
  const answered = (text, en, status = 0) => Object.assign(new JellyfinError(text, { status }), { en });
  let best = null;
  for (const candidate of candidateUrls(input)) {
    try {
      const { url, res, text } = await Http.locate(fetchImpl, candidate, '/System/Info/Public', { headers: { Accept: 'application/json' } }, 6000);
      if (!res.ok) {
        const text = `Unter dieser Adresse antwortet kein Jellyfin-Server (HTTP ${res.status}). Gehört ein Pfad zur Adresse, zum Beispiel server.de/jellyfin?`;
        throw answered(text, `No Jellyfin server responds at this address (HTTP ${res.status}). Does the address include a path, for example example.com/jellyfin?`, res.status);
      }
      const info = Http.parseJson(text);
      if (!info?.Id) throw answered('Das ist kein Jellyfin-Server', 'This isn’t a Jellyfin server');
      log?.(`Adressprüfung: Jellyfin unter ${tracedUrl(url)}`);
      return { url, asked: candidate, info };
    } catch (e) {
      const reason = probeReason(e);
      log?.(`Adressprüfung: ${tracedUrl(candidate)} – ${reason.text}${reason.code ? ` (Code ${reason.code})` : ''}`);
      if (!best || reason.rank > best.rank) best = reason;
    }
  }
  // Etwas hat geantwortet (auch etwas, das kein Jellyfin ist): dann liegt es an der Adresse, nicht am Netz
  if (best.rank === 3) throw new JellyfinError(say(best.text, best.en), { code: 'ADDRESS' });
  if (best.text === UNTRUSTED.text) throw new JellyfinError(say('Das Zertifikat des Servers ist nicht vertrauenswürdig', 'The server’s certificate isn’t trusted'), { code: 'CERTIFICATE' });
  throw new JellyfinError(say(`Server nicht erreichbar: ${best.text}`, `Can’t reach the server: ${best.en}`), { code: best.text === NET_REASONS[0].text ? 'TIMEOUT' : 'OFFLINE' });
}

function toQuery(query) {
  if (!query) return '';
  if (query instanceof URLSearchParams) {
    const s = query.toString();
    return s ? `?${s}` : '';
  }
  const p = new URLSearchParams();
  for (const [k, v] of Object.entries(query)) {
    if (v === undefined || v === null || v === '') continue;
    p.set(k, Array.isArray(v) ? v.join(',') : String(v));
  }
  const s = p.toString();
  return s ? `?${s}` : '';
}

/** Kennungen (Eintraege, Benutzer, Aufgaben) bestehen nur aus Hex-Ziffern und Bindestrichen: sonst Fehler, bevor sie in einen Pfad gelangen. */
function checkId(id) {
  const s = String(id ?? '');
  if (!/^[0-9a-fA-F-]{8,40}$/.test(s)) throw new JellyfinError('Ungueltige Kennung', { status: 400 });
  return s;
}

/** Angaben, die der Server prueft, auf Englisch (Genres, Tags und Name heissen gleich). */
const FIELD_EN = { Passwort: 'Password', Titel: 'Title', Originaltitel: 'Original title', Beschreibung: 'Description', Altersfreigabe: 'Age rating', Slogan: 'Tagline' };
const fieldEn = (what) => FIELD_EN[what] ?? what;

/** Text ohne Steuerzeichen (ausser Zeilenumbruechen) in den Laengengrenzen; sonst verstaendlicher Fehler. */
function checkText(value, what, min, max) {
  const s = String(value ?? '').replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]/g, '').trim();
  if (s.length < min) throw new JellyfinError(say(`${what} fehlt`, `${fieldEn(what)} is missing`), { status: 400 });
  if (s.length > max) throw new JellyfinError(say(`${what} ist zu lang (höchstens ${max} Zeichen)`, `${fieldEn(what)} is too long (${max} characters at most)`), { status: 400 });
  return s;
}

/** Liste von Texten: leere fallen weg, doppelte auch, Anzahl und Laenge sind begrenzt. */
function checkList(value, what, maxCount, maxLen) {
  if (!Array.isArray(value)) throw new JellyfinError(`${what}: Liste erwartet`, { status: 400 });
  const out = [];
  for (const v of value) {
    const s = checkText(v, what, 0, maxLen);
    if (s && !out.includes(s)) out.push(s);
  }
  if (out.length > maxCount) throw new JellyfinError(say(`${what}: höchstens ${maxCount} Einträge`, `${fieldEn(what)}: ${maxCount} entries at most`), { status: 400 });
  return out;
}

/** Die Felder, die das Bearbeiten-Fenster kennt. */
function pickEditable(dto) {
  return {
    Id: dto.Id,
    Type: dto.Type,
    Name: dto.Name ?? '',
    OriginalTitle: dto.OriginalTitle ?? '',
    Overview: dto.Overview ?? '',
    Taglines: dto.Taglines ?? [],
    ProductionYear: dto.ProductionYear ?? null,
    OfficialRating: dto.OfficialRating ?? '',
    Genres: dto.Genres ?? [],
    Tags: dto.Tags ?? []
  };
}

/**
 * Angaben einer Karte. Breite und Hoehe fuer das Tag "4K" oder "HD" (media-tags.js card), nicht die Datenstroeme: jede Tonspur und jeder Untertitel jedes
 * Titels war bei weitem das Groesste an einer Antwort. Die Spuren einer Datei stehen beim Einzelabruf in MediaSources.
 */
const LIST_FIELDS = ['PrimaryImageAspectRatio', 'ProductionYear', 'CommunityRating', 'OfficialRating', 'RunTimeTicks', 'ImageBlurHashes', 'ParentIndexNumber', 'IndexNumber', 'SeriesName', 'Width', 'Height', 'Overview', 'Taglines', 'Genres', 'DateCreated'];
const DETAIL_FIELDS = [...LIST_FIELDS, 'People', 'MediaSources', 'Chapters', 'Trickplay', 'Studios', 'ProviderIds', 'RemoteTrailers', 'CriticRating', 'ParentId', 'SeasonName', 'SeriesId', 'SeriesPrimaryImageTag', 'ExternalUrls'];

const notSignedIn = (body = '') => new JellyfinError(say('Nicht angemeldet', 'Not signed in'), { status: 401, body });
const notFound = () => new JellyfinError(say('Eintrag nicht gefunden', 'Item not found'), { status: 404 });
/** Kennt der Server den Weg (aeltere Version) oder den Eintrag nicht, gibt es dort nichts zu holen: null. Jeder andere Fehler bleibt einer. */
const nullIfUnknown = (e) => {
  if (![404, 405].includes(e.status)) throw e;
  return null;
};

/**
 * Welcher Server unter dieser Adresse antwortet: { id }. { untrusted: true }, wenn sein Zertifikat nicht gilt, sonst null. Ohne Token (die Frage braucht keins)
 * und mit kurzer Frist: meist geht es um eine Adresse, die vielleicht gar nicht geht.
 */
async function serverAt(fetchImpl, url, init) {
  try {
    const { res, text } = await Http.fetchText(fetchImpl, `${url}/System/Info/Public`, { headers: { Accept: 'application/json' }, ...init }, 3000);
    const id = res.ok ? Http.parseJson(text)?.Id : null;
    return id ? { id } : null;
  } catch (e) {
    return Http.untrusted(e.cause) ? { untrusted: true } : null;
  }
}

class JellyfinClient {
  /**
   * @param {{baseUrl:string, token?:string|null, userId?:string|null, deviceId:string, clientName?:string, clientVersion?:string, deviceName?:string, fetch?:typeof fetch}} opts
   */
  constructor(opts) {
    this.baseUrl = opts.baseUrl.replace(/\/+$/, '');
    this.token = opts.token ?? null;
    this.userId = opts.userId ?? null;
    this.deviceId = opts.deviceId;
    // Name des Programms wie bei allen Jellycloud-Apps (Regel 1 der Wiedergabeuebernahme, Plan P19 K10): andere Geraete erkennen es daran
    this.clientName = opts.clientName ?? 'Jellycloud';
    this.clientVersion = opts.clientVersion ?? '0.1.0';
    this.deviceName = (opts.deviceName ?? (os ? os.hostname() : 'Web')).replace(/[^\x20-\x7e]/g, '?').replace(/"/g, "'");
    this.fetch = opts.fetch ?? globalThis.fetch;
    this.logoutTimeoutMs = 4000; // Zeitgrenze fuer das Abmelden beim Server (die uebrigen Anfragen: 20 s)
    this.waiting = new Set(); // was gerade auf eine Antwort wartet (whileUsed)
  }

  /**
   * Fragt etwas (run bekommt das Signal zum Abbrechen), solange die App diese Verbindung benutzt. Antwortet der Server unter seiner anderen Adresse (leave),
   * endet das Warten hier sofort mit dem Code MOVED, und dieselbe Frage geht dort noch einmal (connection.js carriedOn); sonst stuende eine Seite bis zum Ende
   * der Frist. Nur fuer Lesendes: eine Aenderung kann schon angekommen sein.
   */
  async whileUsed(run) {
    const ctrl = new AbortController();
    this.waiting.add(ctrl);
    try {
      return await run(ctrl.signal);
    } catch (e) {
      throw ctrl.signal.aborted ? new JellyfinError(say('Der Server antwortet unter einer anderen Adresse', 'The server responds at a different address'), { code: 'MOVED' }) : e;
    } finally {
      this.waiting.delete(ctrl);
    }
  }

  /** Die App gibt diese Verbindung auf (backend.js checkServer): von hier kommt nichts mehr. */
  leave() {
    for (const ctrl of this.waiting) ctrl.abort();
  }

  /** Anmeldung einer Anfrage. Ohne Angabe im Namen dieser App, sonst in dem eines anderen Geraets, das dasselbe Token benutzt (reportStopped). */
  authHeader({ client = this.clientName, device = this.deviceName, deviceId = this.deviceId } = {}) {
    const parts = [
      `Client="${client}"`,
      `Device="${device}"`,
      `DeviceId="${deviceId}"`,
      `Version="${this.clientVersion}"`
    ];
    if (this.token) parts.push(`Token="${this.token}"`);
    return `MediaBrowser ${parts.join(', ')}`;
  }

  /** Header fuer mpv (Direct Play): enthaelt das Token, damit es nicht in der URL steht. */
  mpvHeaders() {
    return [`Authorization: ${this.authHeader()}`];
  }

  url(path, query) {
    return `${this.baseUrl}${path}${toQuery(query)}`;
  }

  async request(method, path, { query, body, signal, timeout = 20000, redirect, as } = {}) {
    if (method === 'GET' && !signal) return this.whileUsed((stop) => this.request(method, path, { query, signal: stop, timeout, redirect, as }));
    // no-store: der Server gibt nichts zum Aufheben mit; gemerkt haette sich Chromium nur eine Weiterleitung, auch eine laengst aufgehobene (http.js locate)
    const init = { method, headers: { Authorization: this.authHeader(as), Accept: 'application/json' }, cache: 'no-store', signal, redirect };
    if (body !== undefined) {
      init.headers['Content-Type'] = 'application/json';
      init.body = JSON.stringify(body);
    }
    let answer;
    try {
      answer = await Http.fetchText(this.fetch, this.url(path, query), init, timeout);
    } catch (e) {
      const message = e.code === 'TIMEOUT' ? say('Der Server hat nicht rechtzeitig geantwortet', 'The server didn’t respond in time') : say('Der Server ist nicht erreichbar', 'The server can’t be reached');
      throw new JellyfinError(message, { code: e.code });
    }
    const { res, text } = answer;
    if (!res.ok) throw res.status === 401 ? notSignedIn(text) : new JellyfinError(Http.statusMessage(res.status), { status: res.status, body: text });
    const type = res.headers.get('content-type') || '';
    // Eine Webseite statt einer Antwort der Schnittstelle: davor steht etwas anderes als der Server, meist die Anmeldeseite eines WLANs (Apple 121.1).
    // Bis 1.2.86 galt sie als leere Antwort; Seiten zeigten nichts, Aenderungen galten still als gelungen
    if (/text\/html/i.test(type)) throw new JellyfinError(say('Statt des Servers antwortet eine Webseite', 'A web page answered instead of the server'), { code: 'NOT_JELLYFIN' });
    if (!text || !type.includes('json')) return null;
    const data = Http.parseJson(text);
    if (data === undefined) throw new JellyfinError(say('Keine gültige Antwort vom Server', 'Invalid response from the server'), { code: 'NOT_JELLYFIN' });
    return data;
  }

  /** Probiert mehrere Pfade nacheinander (neue / aeltere Jellyfin-Versionen). */
  async requestFirst(method, paths, opts) {
    let lastErr;
    for (const p of paths) {
      try {
        return await this.request(method, p, opts);
      } catch (e) {
        lastErr = e;
        if (!(e instanceof JellyfinError) || ![404, 405].includes(e.status)) throw e;
      }
    }
    throw lastErr;
  }

  // ---------- Anmeldung ----------
  async authenticateByName(username, password) {
    const r = await this.request('POST', '/Users/AuthenticateByName', { body: { Username: username, Pw: password ?? '' } });
    return this._adoptAuth(r);
  }

  /** Bietet der Server Quick Connect an? strict: Netz- und Serverfehler werfen (statt "nein"), damit "ausgeschaltet" nur heisst, was der Server sagt. */
  async quickConnectEnabled({ strict = false } = {}) {
    try {
      const r = await this.request('GET', '/QuickConnect/Enabled', { timeout: 10000 });
      return r === true;
    } catch (e) {
      if (strict) throw e;
      return false;
    }
  }

  /**
   * Bestaetigt den Code eines ANDEREN Geraets mit dem Konto dieses Clients (Quick Connect fuer andere Geraete). Der Code steht nur in dieser einen
   * Anfrage, wie Jellyfin ihn verlangt; hier wird er weder gemerkt noch protokolliert.
   */
  quickConnectAuthorize(code) {
    return this.request('POST', '/QuickConnect/Authorize', { query: { code, userId: this.userId }, timeout: 15000 });
  }

  quickConnectInitiate() {
    return this.request('POST', '/QuickConnect/Initiate');
  }

  quickConnectCheck(secret) {
    return this.request('GET', '/QuickConnect/Connect', { query: { secret } });
  }

  async authenticateWithQuickConnect(secret) {
    const r = await this.request('POST', '/Users/AuthenticateWithQuickConnect', { body: { Secret: secret } });
    return this._adoptAuth(r);
  }

  _adoptAuth(r) {
    this.token = r.AccessToken;
    this.userId = r.User.Id;
    return { token: r.AccessToken, userId: r.User.Id, userName: r.User.Name, serverId: r.ServerId };
  }

  /**
   * Meldet die Sitzung am Server ab und wirft nie: das Token war womoeglich schon ungueltig, und lokal ist ohnehin Schluss. Ergebnis: der Fehler, sonst null.
   * Kurze Zeitgrenze: ist der Server nicht erreichbar, soll das Abmelden nicht 20 s haengen.
   */
  async logout() {
    return this.request('POST', '/Sessions/Logout', { timeout: this.logoutTimeoutMs }).then(() => null, (e) => e);
  }

  getMe() {
    return this.request('GET', '/Users/Me');
  }

  /**
   * Faehigkeiten dieser Sitzung. mediaControl: sie nimmt Befehle an (nur waehrend der Wiedergabe, zusammen mit dem offenen Steuerkanal; erst dann fuehrt der
   * Server sie als steuerbar, Plan P19). Keine weiteren Befehle angemeldet.
   */
  postCapabilities({ mediaControl = false } = {}) {
    return this.request('POST', '/Sessions/Capabilities/Full', {
      body: { PlayableMediaTypes: ['Audio', 'Video'], SupportedCommands: [], SupportsMediaControl: mediaControl === true, SupportsPersistentIdentifier: true },
      timeout: 8000
    }).catch(() => null);
  }

  // ---------- Auf diesem Geraet fortsetzen (Plan P19) ----------
  /**
   * Die Sitzungen, die dieses Konto steuern darf und die sich in den letzten 90 s gemeldet haben (fuer ein normales Konto die eigenen, fuer einen Administrator
   * alle; welche davon angeboten werden, entscheidet src/shared/handoff.js). Roh, wie der Server sie liefert; ohne angemeldetes Konto keine Anfrage.
   */
  async remoteSessions() {
    if (!this.userId) return [];
    const r = await this.request('GET', '/Sessions', { query: { ControllableByUserId: this.userId, ActiveWithinSeconds: 90 }, timeout: 8000 });
    return Array.isArray(r) ? r : [];
  }

  /**
   * Alle Sitzungen, die der Server diesem Konto nennt und die sich in den letzten 16 Minuten gemeldet haben ("Laeuft gerade" und die Angebote "Auf diesem
   * Geraet fortsetzen" aus einer Abfrage, Regel 18 der Apple-App): einem Administrator alle Konten, sonst die eigenen. Roh; ohne Konto keine Anfrage.
   */
  async sessionsOverview() {
    if (!this.userId) return [];
    const r = await this.request('GET', '/Sessions', { query: { ActiveWithinSeconds: 960 }, timeout: 8000 });
    return Array.isArray(r) ? r : [];
  }

  /** Wann sich ein Geraet dieses Kontos (deviceId) zuletzt beim Server gemeldet hat, in dessen Schreibweise; null, wenn er es nicht kennt. */
  async lastSeen(deviceId) {
    const r = await this.request('GET', '/Sessions', { query: { deviceId }, timeout: 8000 });
    return (Array.isArray(r) ? r : []).map((s) => String(s?.LastActivityDate ?? '')).sort().at(-1) || null;
  }

  /** Pause oder Abspielen auf einer anderen Sitzung (Regel 14: nie PlayPause). Wessen Sitzung das sein darf, prueft die Rueckseite vorher. */
  sendPlaystate(sessionId, command) {
    if (command !== 'Pause' && command !== 'Unpause') return Promise.reject(new JellyfinError('Unbekannter Befehl', { status: 400 }));
    return this.request('POST', `/Sessions/${encodeURIComponent(String(sessionId))}/Playing/${command}`, { timeout: 8000 });
  }

  /** Haelt die Wiedergabe einer anderen Sitzung an. Wessen Sitzung das sein darf, prueft die App vorher selbst an frisch gelesenen Sitzungen. */
  stopRemotePlayback(sessionId) {
    return this.request('POST', `/Sessions/${encodeURIComponent(String(sessionId))}/Playing/Stop`, { timeout: 8000 });
  }

  /** Eintrag fuer die Uebernahme: gemerkte Stelle und ob es etwas zum Abspielen gibt (MediaSources), mit eigener Zeitgrenze. */
  async handoffItem(id, timeout = 8000) {
    const r = await this.request('GET', '/Items', { query: { userId: this.userId, ids: id, fields: ['MediaSources'], enableUserData: true, enableImages: false }, timeout });
    const item = await this._ofVersion(id, r?.Items?.[0], timeout);
    const ticks = item.UserData?.PlaybackPositionTicks;
    return { positionTicks: Number.isFinite(ticks) ? ticks : null, playable: Array.isArray(item.MediaSources) && item.MediaSources.length > 0 };
  }

  // ---------- Bibliothek ----------
  async getViews() {
    const r = await this.requestFirst('GET', ['/UserViews', `/Users/${this.userId}/Views`], { query: { userId: this.userId } });
    return r.Items ?? [];
  }

  getItems(query = {}) {
    return this.request('GET', '/Items', { query: { userId: this.userId, enableImageTypes: 'Primary,Backdrop,Thumb,Logo', imageTypeLimit: 1, enableUserData: true, fields: LIST_FIELDS, ...query } });
  }

  async getItem(id) {
    const r = await this.getItems({ ids: id, fields: DETAIL_FIELDS, imageTypeLimit: 3 });
    return this._ofVersion(id, r.Items?.[0]);
  }

  /**
   * Vervollstaendigt die Antwort auf `ids` (item). Ab Jellyfin 12 ist jede weitere Fassung ein eigener Eintrag mit eigener Stelle und eigenen Spuren:
   * - In dieser Antwort fehlt sie (item leer): dann wird sie einzeln geholt.
   * - Lief von einem Titel zuletzt eine weitere Fassung, steht sie in MediaSources vorn, Stelle und Spurnummern aber sind die der Hauptfassung. Die richtigen
   *   nennt ihr eigener Eintrag; scheitert diese Frage, bleibt es bei den Angaben des Titels.
   * Einen solchen Server erkennt man an IsOriginal in den Spuren; ein aelterer bekommt die zweite Frage nicht.
   */
  async _ofVersion(id, item, timeout) {
    if (!item) {
      const single = await this._editableItem(id, timeout).catch(nullIfUnknown);
      if (!single) throw notFound();
      return single;
    }
    const [first, ...others] = item.MediaSources ?? [];
    if (!first || first.Id === item.Id || !first.MediaStreams?.some((s) => 'IsOriginal' in s)) return item;
    const own = await this._editableItem(first.Id, timeout).catch(() => null);
    const source = own?.MediaSources?.find((s) => s.Id === first.Id);
    if (!source) return item;
    const { DefaultAudioStreamIndex, DefaultSubtitleStreamIndex } = source;
    const { PlaybackPositionTicks, PlayedPercentage } = own.UserData ?? {};
    return { ...item, MediaSources: [{ ...first, DefaultAudioStreamIndex, DefaultSubtitleStreamIndex }, ...others], UserData: { ...item.UserData, PlaybackPositionTicks, PlayedPercentage } };
  }

  async getResume(limit = 16) {
    const query = { userId: this.userId, limit, mediaTypes: 'Video', fields: LIST_FIELDS, enableImageTypes: 'Primary,Backdrop,Thumb,Logo', imageTypeLimit: 1 };
    const r = await this.requestFirst('GET', ['/UserItems/Resume', `/Users/${this.userId}/Items/Resume`], { query });
    return r.Items ?? [];
  }

  /** full: die Folgen mit allem, was die Wiedergabe braucht (Mediendateien, Kapitel ... wie getItem): der Start einer Serie spart so eine Anfrage. */
  async getNextUp(limit = 16, seriesId, { full = false } = {}) {
    const r = await this.request('GET', '/Shows/NextUp', {
      query: { userId: this.userId, limit, seriesId, fields: full ? DETAIL_FIELDS : LIST_FIELDS, enableImageTypes: 'Primary,Backdrop,Thumb,Logo', imageTypeLimit: full ? 3 : 1, disableFirstEpisode: false }
    });
    return r.Items ?? [];
  }

  async getLatest(parentId, limit = 20) {
    // Mit Logo: das Banner der Startseite zeigt es statt des Titels als Text (ohne Logo in der Antwort gaebe es nur den Text)
    const query = { userId: this.userId, parentId, limit, fields: LIST_FIELDS, enableImageTypes: 'Primary,Backdrop,Thumb,Logo', imageTypeLimit: 1, groupItems: true };
    const r = await this.requestFirst('GET', ['/Items/Latest', `/Users/${this.userId}/Items/Latest`], { query });
    return Array.isArray(r) ? r : r?.Items ?? [];
  }

  /**
   * Die Staffeln einer Serie, ohne die, von denen keine Folge da ist: der Server nennt sie sonst mit, wenn das Konto sie sehen will ("Fehlende Episoden
   * anzeigen"; ebenso die Folgen, Suche und Personen unten). Was fehlt, weiss nur er: "Virtual" (LocationType) steht auch an einer Staffel ohne eigenen
   * Ordner, deren Folgen da sind.
   */
  async getSeasons(seriesId) {
    const r = await this.request('GET', `/Shows/${seriesId}/Seasons`, { query: { userId: this.userId, fields: LIST_FIELDS, enableUserData: true, isMissing: false } });
    return r.Items ?? [];
  }

  /** limit: nur die ersten Folgen; full wie bei getNextUp (die erste Folge fuer den Start einer Serie ohne naechste Folge). */
  async getEpisodes(seriesId, seasonId, { limit, full = false } = {}) {
    const images = full ? { enableImageTypes: 'Primary,Backdrop,Thumb,Logo', imageTypeLimit: 3 } : {};
    const query = { userId: this.userId, seasonId, limit, fields: full ? DETAIL_FIELDS : LIST_FIELDS, enableUserData: true, isMissing: false, ...images };
    const r = await this.request('GET', `/Shows/${seriesId}/Episodes`, { query });
    return r.Items ?? [];
  }

  async getGenres(parentId, includeItemTypes) {
    const r = await this.request('GET', '/Genres', { query: { userId: this.userId, parentId, includeItemTypes, sortBy: 'SortName' } });
    return (r.Items ?? []).map((g) => g.Name);
  }

  /**
   * Die weiteren Teile eines Films aus mehreren Dateien in ihrer Reihenfolge (nur der erste Teil nennt ihre Zahl, PartCount); leer, wenn es keine gibt.
   * Scheitert die Anfrage, wirft sie: als leere Antwort gaelte der Film als einteilig und nach dem ersten Teil als zu Ende gesehen. Jeder Teil ist beim
   * Server ein eigener Eintrag mit eigener Laufzeit und gemerkter Stelle (movie-parts.js, Apple-App 109.7).
   */
  async getAdditionalParts(id) {
    const r = await this.request('GET', `/Videos/${checkId(id)}/AdditionalParts`, { query: { userId: this.userId } }).catch(nullIfUnknown);
    return Array.isArray(r?.Items) ? r.Items : [];
  }

  /**
   * Die Kollektionen, in denen ein Film oder eine Serie steht, ohne ihre Titel, in der Folge des Servers. Den Weg gibt es ab Jellyfin 12, ein aelterer Server
   * antwortet 404: dann sind es keine (gefragt wird trotzdem jedes Mal, denn 404 heisst auch, dass das Konto den Titel nicht sehen darf).
   */
  async getCollections(id, limit = 3) {
    const r = await this.request('GET', `/Items/${checkId(id)}/Collections`, { query: { userId: this.userId, limit } }).catch(nullIfUnknown);
    return r?.Items ?? [];
  }

  async getSimilar(id, limit = 12) {
    const r = await this.request('GET', `/Items/${id}/Similar`, { query: { userId: this.userId, limit, fields: LIST_FIELDS } });
    return r.Items ?? [];
  }

  // ---------- Top 10 (src/shared/rankings.js; nur fuer die Rueckseite, nicht aus der Oberflaeche aufrufbar) ----------

  /**
   * TMDB-Nummer -> Eintrag fuer alle Filme ("Movie") oder Serien ("Series"), die das angemeldete Profil sehen darf: eine schlanke Liste (nur Kennung und
   * Nummern, ohne Bilder und Nutzerdaten), seitenweise, damit auch grosse Mediatheken bei wenigen hundert Kilobyte je Seite bleiben. Hat die Mediathek einen
   * Titel mehrfach (zwei Fassungen, zwei Bibliotheken), gilt der erste Eintrag.
   * @returns {Promise<Map<number,string>>}
   */
  async tmdbIndex(itemType, { pageSize = 2000, maxItems = 60000 } = {}) {
    if (itemType !== 'Movie' && itemType !== 'Series') throw new JellyfinError('Unbekannte Art', { status: 400 });
    const index = new Map();
    for (let start = 0; start < maxItems; start += pageSize) {
      const r = await this.request('GET', '/Items', { query: { userId: this.userId, includeItemTypes: itemType, recursive: true, fields: 'ProviderIds', enableImages: false, enableUserData: false, enableTotalRecordCount: false, startIndex: start, limit: pageSize } });
      const page = r?.Items ?? [];
      for (const item of page) {
        const raw = Object.entries(item?.ProviderIds ?? {}).find(([k]) => k.toLowerCase() === 'tmdb')?.[1];
        const id = /^\d{1,9}$/.test(String(raw ?? '')) ? Number(raw) : null;
        if (id && !index.has(id) && typeof item.Id === 'string') index.set(id, item.Id);
      }
      if (page.length < pageSize) break;
    }
    return index;
  }

  /** Die Eintraege zu diesen Kennungen in deren Reihenfolge, mit allem, was eine Karte braucht. Was das Profil nicht (mehr) sehen darf oder was geloescht ist, fehlt. */
  async itemsInOrder(ids) {
    const list = (Array.isArray(ids) ? ids : []).filter((id) => /^[0-9a-fA-F-]{8,40}$/.test(String(id))).slice(0, 50);
    if (!list.length) return [];
    const r = await this.getItems({ ids: list.join(','), fields: [...LIST_FIELDS, 'ProviderIds'] });
    const byId = new Map((r.Items ?? []).map((i) => [i.Id, i]));
    return list.map((id) => byId.get(id)).filter(Boolean);
  }

  // ---------- Personen (wie die Apple-App, Seite einer Person) ----------

  /** Eine Person (Schauspiel, Regie ...) mit Biografie, Geburts- und Todestag, Geburtsort und ihren Nummern bei anderen Diensten (TMDB). */
  async getPerson(id) {
    const r = await this.getItems({ ids: checkId(id), fields: ['Overview', 'PremiereDate', 'EndDate', 'ProductionLocations', 'ProviderIds'], enableImageTypes: 'Primary,Backdrop' });
    const person = r.Items?.[0];
    // Die Kennung eines Films oder einer Serie ist keine Person (Adresse von Hand)
    if (!person || (person.Type && person.Type !== 'Person')) throw new JellyfinError(say('Person nicht gefunden', 'Person not found'), { status: 404 });
    return person;
  }

  /**
   * Was es von einer Person in der Mediathek gibt: Filme, Serien und Folgen (Gastrollen), je Art das Neueste zuerst; mit den TMDB-Nummern fuer den Abgleich mit
   * Seerr. Filme und Serien kommen immer alle, nur die Folgen sind begrenzt, darum getrennt gefragt: hinter Hunderten Folgen fehlten sie sonst.
   */
  async getPersonItems(id) {
    const sort = { sortBy: 'ProductionYear,PremiereDate,SortName', sortOrder: 'Descending' };
    const ask = (more) => this.getItems({ personIds: checkId(id), recursive: true, ...sort, isMissing: false, fields: [...LIST_FIELDS, 'ProviderIds'], ...more });
    const lists = await Promise.all([ask({ includeItemTypes: 'Movie,Series' }), ask({ includeItemTypes: 'Episode', limit: 300 })]);
    return lists.flatMap((r) => r.Items ?? []);
  }

  /**
   * Die Person der Mediathek mit dieser TMDB-Nummer (Seite einer Person aus der Besetzung eines Seerr-Titels). Der Name grenzt nur die Suche ein; zugeordnet wird
   * allein ueber die Nummer, nie ueber den Namen. Ohne Treffer oder bei einem Fehler null.
   */
  async personByTmdb(tmdbId, name) {
    const n = Number(tmdbId);
    const term = String(name ?? '').trim().slice(0, 200);
    if (!Number.isInteger(n) || n <= 0 || !term) return null;
    const r = await this.request('GET', '/Persons', { query: { searchTerm: term, userId: this.userId, fields: 'ProviderIds', limit: 20, enableImages: false } }).catch(() => null);
    const tmdbOf = (p) => Object.entries(p?.ProviderIds ?? {}).find(([k]) => k.toLowerCase() === 'tmdb')?.[1];
    return (r?.Items ?? []).find((p) => String(tmdbOf(p) ?? '') === String(n)) ?? null;
  }

  /**
   * Bittet den Server, fehlende Angaben einer Person nachzuladen (Jellyfin holt Biografie und Lebensdaten erst bei Bedarf). Nur fuer Administratoren; sonst lehnt der
   * Server ab. Vorhandenes bleibt (nichts wird ersetzt). true, wenn der Server den Auftrag angenommen hat.
   */
  async refreshPerson(id) {
    try {
      await this.request('POST', `/Items/${checkId(id)}/Refresh`, { query: { metadataRefreshMode: 'FullRefresh', imageRefreshMode: 'Default', replaceAllMetadata: false, replaceAllImages: false } });
      return true;
    } catch {
      return false;
    }
  }

  /** Suche in der Mediathek; mit den TMDB-Nummern (ProviderIds), damit die Suche Treffer von Seerr ueber Nummer und Art abgleichen kann, nie ueber den Titel. */
  async search(term, limit = 40) {
    const r = await this.getItems({ searchTerm: term, includeItemTypes: 'Movie,Series,Episode,BoxSet', recursive: true, isMissing: false, limit, fields: [...LIST_FIELDS, 'ProviderIds'] });
    return r.Items ?? [];
  }

  setPlayed(id, played) {
    return this.requestFirst(played ? 'POST' : 'DELETE', [`/UserPlayedItems/${id}`, `/Users/${this.userId}/PlayedItems/${id}`], { query: { userId: this.userId } });
  }

  setFavorite(id, favorite) {
    return this.requestFirst(favorite ? 'POST' : 'DELETE', [`/UserFavoriteItems/${id}`, `/Users/${this.userId}/FavoriteItems/${id}`], { query: { userId: this.userId } });
  }

  /**
   * Der Server holt Metadaten und Bilder eines Eintrags neu ("Metadaten aktualisieren"). Nur fuer Administratoren (sonst 403);
   * der Server arbeitet im Hintergrund weiter. replaceAll: vorhandene Metadaten und Bilder ersetzen statt nur Fehlendes zu ergaenzen.
   */
  refreshItem(id, { replaceAll = false } = {}) {
    return this.request('POST', `/Items/${id}/Refresh`, {
      query: { recursive: true, metadataRefreshMode: 'FullRefresh', imageRefreshMode: 'FullRefresh', replaceAllMetadata: replaceAll, replaceAllImages: replaceAll }
    });
  }

  // ---------- Verwaltung (nur fuer Administratoren; jeder andere Benutzer bekommt vom Server 403) ----------
  // Alle Kennungen werden geprueft, bevor sie in einen Pfad gelangen, Texte werden begrenzt. Gefaehrliche Aktionen bestaetigt die Oberflaeche vorher.

  getSystemInfo() {
    return this.request('GET', '/System/Info');
  }

  /** Alle Bibliotheken nach neuen und geaenderten Dateien durchsuchen (laeuft auf dem Server im Hintergrund weiter). */
  refreshLibrary() {
    return this.request('POST', '/Library/Refresh');
  }

  async getScheduledTasks() {
    const r = await this.request('GET', '/ScheduledTasks', { query: { isHidden: false } });
    return Array.isArray(r) ? r : [];
  }

  async startTask(taskId) {
    return this.request('POST', `/ScheduledTasks/Running/${checkId(taskId)}`);
  }

  async stopTask(taskId) {
    return this.request('DELETE', `/ScheduledTasks/Running/${checkId(taskId)}`);
  }

  /** Aktive Sitzungen (in den letzten 16 Minuten aktiv): wer schaut was, auf welchem Geraet. */
  async getSessions() {
    const r = await this.request('GET', '/Sessions', { query: { activeWithinSeconds: 960 } });
    return Array.isArray(r) ? r : [];
  }

  async getActivity(limit = 60) {
    const r = await this.request('GET', '/System/ActivityLog/Entries', { query: { limit: Math.min(200, Math.max(1, Math.round(+limit) || 60)), startIndex: 0 } });
    return r?.Items ?? [];
  }

  async getUsers() {
    const r = await this.request('GET', '/Users');
    return Array.isArray(r) ? r : [];
  }

  async createUser(name, password = '') {
    return this.request('POST', '/Users/New', { body: { Name: checkText(name, 'Name', 1, 64), Password: String(password ?? '').slice(0, 200) } });
  }

  /** Sperrt oder entsperrt einen Benutzer: die Richtlinie des Benutzers wird gelesen und mit geaendertem IsDisabled zurueckgeschrieben (der Server verlangt sie komplett). */
  async setUserDisabled(userId, disabled) {
    const id = this._otherUser(userId, say('Das eigene Konto lässt sich hier nicht sperren', 'You can’t disable your own account here'));
    const user = await this.request('GET', `/Users/${id}`);
    if (user?.Policy?.IsAdministrator && disabled) throw new JellyfinError(say('Administratoren lassen sich hier nicht sperren', 'Administrators can’t be disabled here'), { status: 400 });
    return this.request('POST', `/Users/${id}/Policy`, { body: { ...(user?.Policy ?? {}), IsDisabled: !!disabled } });
  }

  /** Setzt das Passwort zurueck (danach ist es leer) oder auf einen neuen Wert. */
  async resetUserPassword(userId) {
    return this.request('POST', `/Users/${checkId(userId)}/Password`, { body: { ResetPassword: true } });
  }

  async setUserPassword(userId, password) {
    return this.request('POST', `/Users/${checkId(userId)}/Password`, { body: { NewPw: checkText(password, 'Passwort', 1, 200) } });
  }

  async deleteUser(userId) {
    return this.request('DELETE', `/Users/${this._otherUser(userId, say('Das eigene Konto lässt sich hier nicht löschen', 'You can’t delete your own account here'))}`);
  }

  /** Die Kennung eines anderen Benutzers; das eigene Konto wird mit `message` abgelehnt. */
  _otherUser(userId, message) {
    const id = checkId(userId);
    if (id.replace(/-/g, '').toLowerCase() === String(this.userId ?? '').replace(/-/g, '').toLowerCase()) throw new JellyfinError(message, { status: 400 });
    return id;
  }

  /** Der vollstaendige Eintrag einzeln, auch zum Bearbeiten (neue Server: /Items/{id}, aeltere: /Users/{id}/Items/{id}). */
  _editableItem(id, timeout) {
    return this.requestFirst('GET', [`/Items/${id}`, `/Users/${this.userId}/Items/${id}`], { query: { userId: this.userId }, timeout });
  }

  /** Die bearbeitbaren Felder eines Eintrags fuer das Bearbeiten-Fenster. */
  async getItemForEdit(itemId) {
    const dto = await this._editableItem(checkId(itemId));
    return pickEditable(dto);
  }

  /**
   * Speichert geaenderte Felder (Titel, Originaltitel, Beschreibung, Slogan, Jahr, Altersfreigabe, Genres, Tags). Der Server verlangt den ganzen Eintrag:
   * er wird frisch gelesen, nur diese Felder werden ersetzt, dann geht er zurueck (so bleibt alles andere unveraendert).
   */
  async updateItem(itemId, patch) {
    const id = checkId(itemId);
    const dto = await this._editableItem(id);
    const p = patch ?? {};
    if ('Name' in p) dto.Name = checkText(p.Name, 'Titel', 1, 300);
    if ('OriginalTitle' in p) dto.OriginalTitle = checkText(p.OriginalTitle, 'Originaltitel', 0, 300);
    if ('Overview' in p) dto.Overview = checkText(p.Overview, 'Beschreibung', 0, 10000);
    if ('OfficialRating' in p) dto.OfficialRating = checkText(p.OfficialRating, 'Altersfreigabe', 0, 40);
    if ('Taglines' in p) dto.Taglines = checkList(p.Taglines, 'Slogan', 10, 300);
    if ('Genres' in p) dto.Genres = checkList(p.Genres, 'Genres', 40, 80);
    if ('Tags' in p) dto.Tags = checkList(p.Tags, 'Tags', 60, 80);
    if ('ProductionYear' in p) {
      const y = p.ProductionYear === null || p.ProductionYear === '' ? null : Math.round(+p.ProductionYear);
      if (y !== null && !(y >= 1800 && y <= 2200)) throw new JellyfinError(say('Das Jahr ist ungültig', 'The year isn’t valid'), { status: 400 });
      dto.ProductionYear = y;
    }
    await this.request('POST', `/Items/${id}`, { body: dto });
    return pickEditable(dto);
  }

  /** Loescht einen Eintrag vom Server (Dateien und Eintrag, je nach Server-Einstellung). Nicht rueckgaengig zu machen. */
  async deleteItem(itemId) {
    return this.request('DELETE', `/Items/${checkId(itemId)}`);
  }

  /** Online-Suche nach dem richtigen Treffer (Identifizieren). type: Movie oder Series. */
  async searchRemote(itemId, type, { name, year } = {}) {
    if (!['Movie', 'Series'].includes(type)) throw new JellyfinError(say('Nur Filme und Serien lassen sich identifizieren', 'Only movies and TV shows can be identified'), { status: 400 });
    const y = year === undefined || year === null || year === '' ? undefined : Math.round(+year);
    const r = await this.request('POST', `/Items/RemoteSearch/${type}`, {
      body: { SearchInfo: { Name: checkText(name, 'Name', 1, 300), Year: Number.isFinite(y) ? y : undefined }, ItemId: checkId(itemId), IncludeDisabledProviders: true },
      timeout: 40000
    });
    return Array.isArray(r) ? r : [];
  }

  /** Uebernimmt einen Treffer der Online-Suche fuer den Eintrag (Metadaten und Bilder werden ersetzt). */
  async applyRemoteMatch(itemId, result) {
    const r = result && typeof result === 'object' ? result : {};
    return this.request('POST', `/Items/RemoteSearch/Apply/${checkId(itemId)}`, {
      query: { replaceAllImages: true },
      body: { Name: String(r.Name ?? '').slice(0, 300), ProductionYear: r.ProductionYear ?? null, ProviderIds: r.ProviderIds && typeof r.ProviderIds === 'object' ? r.ProviderIds : {}, SearchProviderName: String(r.SearchProviderName ?? '').slice(0, 80), ImageUrl: r.ImageUrl ?? null },
      timeout: 40000
    });
  }

  restartServer() {
    return this.request('POST', '/System/Restart');
  }

  shutdownServer() {
    return this.request('POST', '/System/Shutdown');
  }

  /** Was der Server jedem ueber sich sagt: Id, Version, LocalAddress (seine Adresse im Heimnetz); null ohne Antwort. */
  publicInfo() {
    return this.request('GET', '/System/Info/Public', { timeout: 4000 }).catch(() => null);
  }

  /** Wie der Server diese Verbindung einstuft (GET /System/Endpoint, jedes Konto darf fragen): { inNetwork: true | false | null }, null ohne Antwort. */
  async getEndpoint() {
    let r;
    try {
      r = await this.request('GET', '/System/Endpoint', { timeout: 4000 });
    } catch {
      return null;
    }
    return { inNetwork: typeof r?.IsInNetwork === 'boolean' ? r.IsInNetwork : null };
  }

  /**
   * Antwortet unter der Heimadresse, die der Server nennt (/System/Info/Public: LocalAddress), derselbe Server (gleiche Id)? Kurze Fristen: von
   * unterwegs geht die Heimadresse meist ins Leere. Die Frage dort geht ohne Token (sie braucht keins). Nennt der Server die Adresse, unter der er
   * ohnehin erreicht wird, hilft sie nicht weiter: false.
   */
  async homeAddressAnswers() {
    const info = await this.publicInfo();
    const id = info?.Id;
    const raw = String(info?.LocalAddress ?? '').trim().replace(/\/+$/, '');
    if (!id || !raw) return false;
    let home;
    let base;
    try {
      home = new URL(raw);
      base = new URL(this.baseUrl);
    } catch {
      return false;
    }
    if (!/^https?:$/.test(home.protocol) || !home.hostname) return false;
    if (home.hostname.toLowerCase() === base.hostname.toLowerCase() && home.port === base.port) return false;
    return (await serverAt(this.fetch, raw))?.id === id;
  }

  /**
   * Heimnetz oder Internet, und welche Grenze der Server dort setzt (Plan P21, Regel wie HomeNetwork der Apple-App, Bitratensteuerung in
   * src/shared/bitrate.js). Erst die Einstufung des Servers (/System/Endpoint); bei einer oeffentlichen Adresse, die der Server nicht als entfernt
   * einstuft, die Probe der Heimadresse (probeHome: die Rueckseite merkt sich ihr Ergebnis je Netz). Nur ausserhalb des Heimnetzes werden die Grenzen
   * gelesen: die des Kontos und die des Servers (die Server-Einstellung ist nicht fuer jeden lesbar). viaLocalInterface: false = Mobilfunk (nie Heimnetz).
   * resolveHost(host) -> Promise<string[]>: DNS des Geraets (Windows, Android); loest ein Name, der nicht schon dem Namen nach lokal ist (".int",
   * eigene Domain mit Split-DNS), auf eine private Adresse auf, zaehlt er wie eine private Adresse (Bitrate.hostResolvesLocal). Ohne: nur der Name.
   */
  async getStreamingLimits({ viaLocalInterface = null, probeHome = (run) => run(), resolveHost = null } = {}) {
    const [endpoint, resolvesLocal] = await Promise.all([this.getEndpoint(), Bitrate.hostResolvesLocal(this.baseUrl, resolveHost)]);
    const looksLocal = Bitrate.addressLooksLocal(this.baseUrl) || resolvesLocal;
    const serverView = endpoint ? endpoint.inNetwork : null;
    const probe = serverView !== false && !looksLocal && viaLocalInterface !== false;
    const homeAnswers = probe ? await Promise.resolve(probeHome(() => this.homeAddressAnswers())).catch(() => false) : false;
    const home = Bitrate.isHome({ serverInNetwork: serverView, addressLooksLocal: looksLocal, viaLocalInterface, homeAddressAnswers: homeAnswers });
    // Gemerkt wird nur, was feststeht: hat der Server bei einer privaten Adresse nicht geantwortet, fragt die naechste Planung neu
    const settled = endpoint !== null || !looksLocal;
    if (home) return Bitrate.summarizeLimits({ home, serverView, settled });
    let denied = false;
    const [me, config] = await Promise.all([
      this.request('GET', '/Users/Me', { timeout: 6000 }).catch(() => null),
      this.request('GET', '/System/Configuration', { timeout: 6000 }).catch((e) => ((denied = e?.status === 403), null))
    ]);
    // Blieb eine Antwort aus, steht die Grenze nicht fest: nicht merken, sonst fehlte sie jedem Start der naechsten zehn Minuten. Eine verweigerte Auskunft
    // (403, Server-Einstellung nur fuer Administratoren) bleibt verweigert, da hilft keine neue Frage
    const read = Bitrate.readServerLimit({ me, config }) !== undefined || (me !== null && denied);
    return Bitrate.summarizeLimits({ home, serverView, settled: settled && read, me, config });
  }

  /** Intro, Abspann, Rueckblick und Vorschau eines Titels; leer, wenn es keine gibt oder der Server sie noch nicht kennt. Scheitert die Anfrage, wirft sie. */
  async getMediaSegments(id) {
    const q = new URLSearchParams();
    for (const t of ['Intro', 'Outro', 'Recap', 'Preview']) q.append('includeSegmentTypes', t);
    const r = await this.request('GET', `/MediaSegments/${id}`, { query: q }).catch(nullIfUnknown);
    return r?.Items ?? [];
  }

  // ---------- Wiedergabe ----------
  /** forceTranscode: Direct Play und Direct Stream ausschliessen (Rueckfall, wenn die Datei so nicht abspielbar war). Trotz POST nur eine Frage (whileUsed). */
  getPlaybackInfo(id, { deviceProfile, startTicks = 0, maxBitrate, mediaSourceId, audioIndex, subtitleIndex, enableTranscoding = true, forceTranscode = false } = {}) {
    return this.whileUsed((signal) => this.request('POST', `/Items/${id}/PlaybackInfo`, {
      signal,
      body: {
        UserId: this.userId,
        StartTimeTicks: startTicks,
        MaxStreamingBitrate: maxBitrate,
        MediaSourceId: mediaSourceId,
        AudioStreamIndex: audioIndex,
        SubtitleStreamIndex: subtitleIndex,
        AutoOpenLiveStream: true,
        EnableDirectPlay: !forceTranscode,
        EnableDirectStream: !forceTranscode,
        EnableTranscoding: enableTranscoding || forceTranscode,
        AllowVideoStreamCopy: true,
        AllowAudioStreamCopy: true,
        DeviceProfile: deviceProfile
      }
    }));
  }

  // Meldungen laufen im Hintergrund und duerfen die Bedienung nie aufhalten: kurze Zeitgrenze, Fehler werden verschluckt. Nur das Ende meldet seinen Fehler:
  // danach kommt keine Meldung mehr, die ihn heilt (der Player versucht es noch einmal).
  reportStart(p) {
    return this.request('POST', '/Sessions/Playing', { body: p, timeout: 8000 }).catch(() => null);
  }

  reportProgress(p) {
    return this.request('POST', '/Sessions/Playing/Progress', { body: p, timeout: 8000 }).catch(() => null);
  }

  /** as: das Geraet, auf dem es lief, wenn es nicht dieses war und sein Ende nicht selbst gemeldet hat (google-cast.js identity). */
  reportStopped(p, as) {
    return this.request('POST', '/Sessions/Playing/Stopped', { body: p, timeout: 8000, as });
  }

  /** Beendet einen serverseitigen Transcode (HLS), falls einer lief. */
  stopEncoding(playSessionId) {
    return this.request('DELETE', '/Videos/ActiveEncodings', { query: { deviceId: this.deviceId, playSessionId }, timeout: 8000 }).catch(() => null);
  }
}

/**
 * Methoden des JellyfinClient, die die Oberflaeche aufrufen darf (window.jc.api): nur diese, alles andere lehnt die Rueckseite ab.
 * Die Verwaltung ist fuer Administratoren gedacht (die Oberflaeche zeigt sie nur ihnen, der Server prueft es ohnehin und antwortet sonst mit 403).
 */
const CALLABLE_METHODS = [
  'getViews', 'getItems', 'getItem', 'getResume', 'getNextUp', 'getLatest', 'getSeasons', 'getEpisodes', 'getAdditionalParts', 'getCollections', 'getSimilar', 'getGenres', 'search', 'setPlayed',
  'setFavorite', 'refreshItem', 'getMe',
  'getPerson', 'getPersonItems', 'personByTmdb', 'refreshPerson',
  'getSystemInfo', 'refreshLibrary', 'getScheduledTasks', 'startTask', 'stopTask', 'getSessions', 'getActivity', 'getUsers', 'createUser', 'setUserDisabled', 'resetUserPassword', 'setUserPassword', 'deleteUser',
  'getItemForEdit', 'updateItem', 'deleteItem', 'searchRemote', 'applyRemoteMatch', 'restartServer', 'shutdownServer'
];

const ticksToSeconds = (t) => (t || 0) / TICKS_PER_SECOND;
const secondsToTicks = (s) => Math.round((s || 0) * TICKS_PER_SECOND);

return {
  JellyfinClient,
  JellyfinError,
  notSignedIn,
  TICKS_PER_SECOND,
  normalizeServerUrl,
  candidateUrls,
  probeServer,
  probeReason,
  tracedUrl,
  ticksToSeconds,
  secondsToTicks,
  withoutAccessToken,
  checkId,
  serverAt,
  checkText,
  checkList,
  LIST_FIELDS,
  DETAIL_FIELDS,
  CALLABLE_METHODS
};
});
