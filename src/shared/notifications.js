/* Gemeinsames Modul: Mitteilungen der App (Plan P17). Seerr meldet einer App keine Ereignisse; die App erkennt eine Aenderung, indem sie die Anfragen
   liest und mit dem zuletzt gesehenen Stand vergleicht (detect). Getrennt gehalten: Erkennung, Wortlaut, Ablage je Profil und Seerr-Server (createStore)
   und der Abgleich (createCenter: wann, wie oft, nie zwei zugleich, was der Nutzer waehrenddessen tut, bleibt). Die Oberflaeche zeichnet nur.
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCNotifications; in der Web-/Handy-Fassung mit der Rueckseite in der Seite).
   Vorlage: Core/AppNotifications.swift, Features/Notifications/NotificationText.swift, die Tests NotificationRulesTests und NotificationCenterTests und
   Notizen/seerr-integration.md ("Mitteilungen") der Apple-App (Build 93). Keine Zugangsdaten in der Ablage.
   Seit 1.2.63 (Plan-Apple-B115 N4, Apple 115.10) stehen hier auch die Neuerungen der App (src/shared/app-news.js): fuer jedes aktive Profil, auch ohne
   Seerr, aus einem eigenen Speicher je Profil; das Verbinden oder Trennen von Seerr laesst sie stehen. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(require('./seerr-state'), require('./format'), require('./app-news'));
  else root.JCNotifications = factory(root.JCSeerrState, root.JCFormat, root.JCAppNews);
})(typeof self !== 'undefined' ? self : this, function (SeerrState, Format, AppNews) {
  'use strict';

  /** Arten einer Mitteilung, wichtigste zuerst. newRequest: jemand anders hat etwas angefragt (nur fuer Konten, die alle Anfragen sehen). */
  const KINDS = Object.freeze(['available', 'partiallyAvailable', 'approved', 'declined', 'failed', 'newRequest']);
  /** So viele Eintraege bleiben (die neuesten), so viele entfernte Kennungen werden gemerkt. */
  const LIMIT = 100;
  const REMOVED_LIMIT = 300;
  /** Ohne ausdruecklichen Wunsch liegen zwischen zwei Abgleichen mindestens 30 Sekunden (kein dauerndes Abfragen; Apple 119.9, bis 1.2.96 zwei Minuten). */
  const MIN_GAP_MS = 30 * 1000;
  /** Spielraum fuer Uhren, die voneinander abweichen: die Zeit des Abgleichs wird so viel frueher gemerkt. */
  const CLOCK_MARGIN_MS = 2 * 60 * 1000;
  /**
   * Abgleich, solange die App offen ist (Apple 116.10, `OpenAppRefresh`): die Mitteilungen jede Minute (Apple 119.9; die Oberflaeche
   * stellt den Takt; bis 1.2.96 alle fuenf Minuten, bis 1.2.69 alle 15), die Inhalte der offenen Seiten weiter jede Viertelstunde (jeden 15. Takt; nie
   * unter einem laufenden Player und nie im Hintergrund: live-refresh.js). Bis 1.2.69 kam Neues der Mediathek bei offener App erst nach einem Neustart.
   */
  const INTERVAL_MS = 60 * 1000;
  const CONTENT_EVERY = 15;
  /** Laden die offenen Seiten in diesem Takt (pass: 1, 2, 3 …) still nach? */
  const reloadsContent = (pass) => Number.isInteger(pass) && pass > 0 && pass % CONTENT_EVERY === 0;
  /** Der Abgleich liest die neuesten Anfragen jeder Liste. */
  const TAKE = 50;

  const hasOwn = (o, k) => !!o && Object.prototype.hasOwnProperty.call(o, k);
  const isObject = (v) => !!v && typeof v === 'object' && !Array.isArray(v);

  // ---------- Erkennung ----------

  /**
   * Stand einer Anfrage fuer die Erkennung: wie auf dem Plakat (SeerrState.requestOf), mit einer Ausnahme. "Teilweise verfuegbar" allein aus dem Stand der
   * Serie zaehlt nur, wenn die Serie beim letzten Abgleich noch nichts hatte (dann ist seither etwas angekommen). War schon vorher etwas von ihr da
   * (Folgestaffel angefragt), sagt der Stand der Serie nichts ueber diese Anfrage: sie gilt als genehmigt, bis eine ihrer Staffeln da ist.
   */
  function noticeState(request, before) {
    const shown = SeerrState.requestOf(request);
    const ready = Number(request.readySeasons) || 0;
    if (shown !== 'partiallyAvailable' || request.mediaType === 'movie' || ready !== 0 || request.status !== SeerrState.SEERR_REQUEST.APPROVED) return shown;
    if (before && before.state === 'partiallyAvailable') return shown; // schon so gemerkt: bleibt
    if (before && Number.isInteger(before.media) && !SeerrState.isPresent(before.media)) return shown; // vorher war nichts von der Serie da
    return 'approved';
  }

  /** Welche Mitteilung ein Wechsel des Stands ist. "Verfuegbar" nur, wenn der Titel wirklich da ist; "genehmigt" nur aus dem Warten heraus. */
  function transition(old, next) {
    switch (next) {
      case 'available':
      case 'partiallyAvailable':
      case 'declined':
      case 'failed':
        return next;
      case 'approved':
      case 'processing':
        return old === 'requested' ? 'approved' : null; // ein erneuter Versuch nach einem Fehlschlag ist keine Nachricht
      default:
        return null;
    }
  }

  /**
   * Vergleicht den Stand der Anfragen mit dem zuletzt gesehenen (SeerrChangeDetector der Apple-App).
   * - previous: zuletzt gesehener Stand je Anfrage ({ [id]: { state, own, media } }); null beim ersten Abgleich eines Profils mit einem Seerr-Server: dann
   *   entsteht nur der Ausgangsstand, nichts aus der Vergangenheit wird gemeldet.
   * - current: die Anfragen, wie Seerr sie jetzt nennt (seerr.js normalizeRequest: die eigenen, fuer Konten mit dem Recht dazu alle).
   * - manages: das Konto sieht alle Anfragen; nur dann zaehlen neue Anfragen anderer.
   * - lastSync: Zeit des letzten Abgleichs (ms). Eine Anfrage, die es damals nicht gab, zaehlt nur, wenn sie seitdem gestellt wurde.
   * - quiet: Anfragen, die der Nutzer gerade selbst in der App geaendert hat: ihr neuer Stand wird gemerkt, aber nicht gemeldet.
   * Eigene Entscheidungen sind keine Nachricht: nennt Seerr den Nutzer als Bearbeiter (auch bei der automatischen Genehmigung), entfallen "genehmigt" und
   * "abgelehnt"; "verfuegbar" und "fehlgeschlagen" kommen immer. Verschwundene Anfragen fallen aus dem Stand.
   * @returns {{changes: {kind: string, request: object}[], snapshot: Object<string, {state: string, own: boolean, media: number}>}}
   */
  function detect({ previous = null, current = [], userId, manages = false, lastSync = null, quiet = [] } = {}) {
    const silent = quiet instanceof Set ? quiet : new Set(quiet || []);
    const snapshot = {};
    const changes = [];
    for (const request of Array.isArray(current) ? current : []) {
      if (!request || !Number.isInteger(request.id)) continue;
      const before = hasOwn(previous, request.id) ? previous[request.id] : null;
      const state = noticeState(request, before);
      const own = request.requesterId === userId;
      snapshot[request.id] = { state: state || '', own, media: Number(request.mediaStatus) || 0 };
      if (!previous || silent.has(request.id)) continue;
      let kind = null;
      if (before) {
        // Bekannte Anfrage: nur die eigene, und nur ein anderer Stand
        if (own && before.state !== (state || '')) kind = transition(before.state || null, state);
      } else if (lastSync !== null && lastSync !== undefined && request.created && Date.parse(request.created) > lastSync) {
        // Seit dem letzten Abgleich gestellt und noch nie gesehen: die eigene zaehlt wie eine wartende, deren Stand sich geaendert hat (wartet sie noch, weiss
        // das, wer sie gestellt hat); die eines anderen, wenn das Konto alle Anfragen sieht und sie noch auf die Entscheidung wartet
        if (own) kind = transition('requested', state);
        else if (manages && request.status === SeerrState.SEERR_REQUEST.PENDING) kind = 'newRequest';
      }
      if ((kind === 'approved' || kind === 'declined') && request.modifierId === userId) continue;
      if (kind) changes.push({ kind, request });
    }
    return { changes, snapshot };
  }

  // ---------- Mitteilung und Wortlaut ----------

  /**
   * Eine Mitteilung: was geschehen ist und wohin sie fuehrt. Kennung je Anfrage und Art ("seerr-12-available"): dieselbe Aenderung ergibt nie zwei Eintraege,
   * auch nicht nach einem Neustart. Ziel ist der Titel bei Seerr (Art und TMDB-Nummer); requester nur bei newRequest.
   */
  function notificationOf(change, { title, posterPath = null, date = Date.now() } = {}) {
    const r = change.request;
    return {
      id: `seerr-${r.id}-${change.kind}`,
      kind: change.kind,
      date: new Date(date).toISOString(),
      read: false,
      mediaType: r.mediaType === 'tv' ? 'tv' : 'movie',
      tmdbId: Number(r.tmdbId),
      title: String(title ?? '').slice(0, 300),
      posterPath: typeof posterPath === 'string' ? posterPath.slice(0, 200) : null,
      seasons: Array.isArray(r.seasons) ? r.seasons.filter(Number.isInteger).slice(0, 200) : [],
      requester: change.kind === 'newRequest' && r.requesterName ? String(r.requesterName).slice(0, 120) : null
    };
  }

  const WORDS = {
    de: {
      q: (t) => `„${t}“`,
      headline: {
        availableMovie: 'Dein angefragter Film ist jetzt verfügbar',
        availableSeries: 'Deine angefragte Serie ist jetzt verfügbar',
        availableSeason: 'Deine angefragte Staffel ist jetzt verfügbar',
        availableSeasons: 'Deine angefragten Staffeln sind jetzt verfügbar',
        partiallyAvailable: 'Erste Folgen sind verfügbar',
        approved: 'Anfrage genehmigt',
        declined: 'Anfrage abgelehnt',
        failed: 'Anfrage fehlgeschlagen',
        newRequest: 'Neue Anfrage'
      },
      available: (n) => `${n} wurde deiner Mediathek hinzugefügt und kann jetzt abgespielt werden.`,
      availableSeasons: (list, n, one) => `${list} von ${n} ${one ? 'wurde' : 'wurden'} deiner Mediathek hinzugefügt.`,
      partiallyAvailable: (n) => `Von ${n} sind erste Folgen in deiner Mediathek.`,
      approved: (n) => `${n} wurde genehmigt und wird jetzt beschafft.`,
      declined: (n) => `Deine Anfrage für ${n} wurde abgelehnt.`,
      failed: (n) => `Seerr konnte die Anfrage für ${n} nicht weitergeben.`,
      newRequestBy: (who, n) => `${who} hat ${n} angefragt.`,
      newRequest: (n) => `${n} wurde angefragt.`
    },
    en: {
      q: (t) => `“${t}”`,
      headline: {
        availableMovie: 'Your requested movie is now available',
        availableSeries: 'Your requested TV show is now available',
        availableSeason: 'Your requested season is now available',
        availableSeasons: 'Your requested seasons are now available',
        partiallyAvailable: 'First episodes are available',
        approved: 'Request approved',
        declined: 'Request declined',
        failed: 'Request failed',
        newRequest: 'New request'
      },
      available: (n) => `${n} was added to your library and can be played now.`,
      availableSeasons: (list, n, one) => `${list} of ${n} ${one ? 'was' : 'were'} added to your library.`,
      partiallyAvailable: (n) => `First episodes of ${n} are in your library.`,
      approved: (n) => `${n} was approved and is being acquired now.`,
      declined: (n) => `Your request for ${n} was declined.`,
      failed: (n) => `Seerr couldn’t pass on the request for ${n}.`,
      newRequestBy: (who, n) => `${who} requested ${n}.`,
      newRequest: (n) => `${n} was requested.`
    }
  };
  const langOf = (lang) => (String(lang || '').slice(0, 2).toLowerCase() === 'en' ? 'en' : 'de');

  /** Ueberschrift ("Dein angefragter Film ist jetzt verfügbar"); "jetzt verfügbar" steht nur bei Titeln, die wirklich da sind. */
  function headline(n, lang) {
    const w = WORDS[langOf(lang)].headline;
    if (n.kind !== 'available') return w[n.kind] || '';
    if (n.mediaType === 'movie') return w.availableMovie;
    if (!n.seasons || !n.seasons.length) return w.availableSeries;
    return n.seasons.length === 1 ? w.availableSeason : w.availableSeasons;
  }

  /** Text der Mitteilung; Staffeln in der Schreibweise wie ueberall (Format.seasonList: "Staffeln 2, 3", ab drei als Bereich). */
  function message(n, lang) {
    const w = WORDS[langOf(lang)];
    const name = w.q(n.title);
    switch (n.kind) {
      case 'available':
        if (n.mediaType === 'movie' || !n.seasons || !n.seasons.length) return w.available(name);
        return w.availableSeasons(Format.seasonList(n.seasons, lang), name, n.seasons.length === 1);
      case 'newRequest':
        return n.requester ? w.newRequestBy(n.requester, name) : w.newRequest(name);
      default:
        return w[n.kind] ? w[n.kind](name) : '';
    }
  }

  /** Text fuer eine Mitteilung des Systems: wie in der App, aber nie mit dem Namen eines anderen Benutzers (sie steht auch auf dem Sperrbildschirm). */
  function systemMessage(n, lang) {
    return n.kind === 'newRequest' ? WORDS[langOf(lang)].newRequest(WORDS[langOf(lang)].q(n.title)) : message(n, lang);
  }

  /** Der Stand, den die Mitteilung meldet, in der gemeinsamen Darstellung der Seerr-Staende (fuer das Tag). */
  const STATE_OF = Object.freeze({ available: 'available', partiallyAvailable: 'partiallyAvailable', approved: 'approved', declined: 'declined', failed: 'failed', newRequest: 'requested' });
  const stateOf = (n) => STATE_OF[n && n.kind] || null;
  const STATES = new Set(Object.values(STATE_OF));

  /**
   * Was eine Mitteilung (oder das Ziel einer Mitteilung des Systems) ueber ihren Titel weiss, fuer seine Seite, bis diese ihre Angaben geladen hat: mit einem
   * Stand, der zur Nachricht passt (die Seite beginnt nicht mit "anfragen"; AppNotification.placeholder und SystemNotificationTarget.placeholder).
   */
  function knownTitle(x) {
    const state = x && x.kind ? stateOf(x) : x && STATES.has(x.state) ? x.state : null;
    return { mediaType: x.mediaType, id: x.tmdbId, title: x.title, year: null, overview: '', posterPath: x.posterPath || null, status: SeerrState.placeholderMediaStatus(state) };
  }

  // ---------- Mitteilungen des Systems (Plan P18) ----------
  // Lokal erzeugt, wenn ein Abgleich Neues findet und der Nutzer sie fuer das Profil eingeschaltet hat; einen Dienst, der sie von aussen schickt, gibt es nicht.
  // Vorlage: Core/SystemNotificationMessage.swift und SystemNotificationTests der Apple-App.

  /** Text, wenn das System den Inhalt verbirgt (Sperrbildschirm mit ausgeblendeten Vorschauen). */
  const PREVIEW = { de: 'Neuigkeit zu einer Anfrage', en: 'News about a request' };

  /** Kennwert eines Profils in Mitteilungen des Systems: laesst das Profil wiedererkennen, ohne Server oder Benutzer zu nennen. */
  const profileKey = (profile, hash) => String(hash(`system|${String(profile)}`));

  /**
   * Kennung der Mitteilung des Systems zu einem Eintrag: Kennwert des Profils und Kennung des Eintrags. Das System ersetzt eine Mitteilung mit derselben Kennung,
   * statt sie doppelt zu zeigen; mit dem Profil davor ersetzt nie ein Profil die eines anderen (die Nummern der Anfragen zaehlt jeder Seerr-Server fuer sich).
   */
  const systemId = (noteId, profile, hash) => `${profileKey(profile, hash)}.${noteId}`;

  /**
   * Inhalt einer Mitteilung des Systems zu einem Eintrag: derselbe Wortlaut wie in der Uebersicht, aber nie der Name eines anderen Benutzers; preview fuer
   * verborgene Inhalte. target kommt beim Antippen zurueck: Art und Nummer des Titels, sein Name, die Kennung des Eintrags, der Stand und der Kennwert des
   * Profils. Keine Adresse des Servers, keine Kennung des Benutzers, keine Sitzung.
   */
  function systemNotificationOf(n, { profile, hash, lang } = {}) {
    const key = profileKey(profile, hash);
    const target = { id: n.id, mediaType: n.mediaType, tmdbId: n.tmdbId, title: n.title, profile: key, state: stateOf(n) };
    if (n.posterPath) target.posterPath = n.posterPath;
    return { id: `${key}.${n.id}`, title: headline(n, lang), body: systemMessage(n, lang), preview: PREVIEW[langOf(lang)], target };
  }

  /** Das Ziel aus dem, was eine angetippte Mitteilung traegt; null, wenn etwas fehlt oder nicht passt (dann fuehrt das Antippen nur in die App). */
  function targetOf(raw) {
    if (!isObject(raw)) return null;
    const { id, mediaType, tmdbId, title, profile } = raw;
    if (typeof id !== 'string' || !/^seerr-\d{1,12}-[A-Za-z]{1,40}$/.test(id)) return null;
    if ((mediaType !== 'movie' && mediaType !== 'tv') || !Number.isInteger(tmdbId) || tmdbId <= 0) return null;
    if (typeof title !== 'string' || typeof profile !== 'string' || !/^[0-9a-f]{6,64}$/.test(profile)) return null;
    const t = { id, mediaType, tmdbId, title: title.slice(0, 300), profile, state: STATES.has(raw.state) ? raw.state : null };
    if (typeof raw.posterPath === 'string' && raw.posterPath) t.posterPath = raw.posterPath.slice(0, 200);
    return t;
  }

  /** Gehoert die Mitteilung zum gerade aktiven Profil? Nur dann fuehrt das Antippen zum Titel: die App wechselt das Profil nicht von selbst. */
  const belongs = (target, activeProfile, hash) => !!target && !!activeProfile && profileKey(activeProfile, hash) === target.profile;

  // ---------- Einstellungen ----------

  /** Womit ein Profil beginnt: in der App an, Mitteilungen des Systems erst auf Wunsch, alle Arten. */
  const defaultPreferences = () => ({ enabled: true, system: false, kinds: [...KINDS] });

  /** Je Feld tolerant gelesen: ein unlesbares Feld faellt auf seinen Standard; eine unbekannte Art faellt aus der Auswahl, die uebrigen bleiben. */
  function readPreferences(raw) {
    const d = defaultPreferences();
    if (!isObject(raw)) return d;
    return {
      enabled: typeof raw.enabled === 'boolean' ? raw.enabled : d.enabled,
      system: typeof raw.system === 'boolean' ? raw.system : d.system,
      kinds: Array.isArray(raw.kinds) ? KINDS.filter((k) => raw.kinds.includes(k)) : d.kinds
    };
  }

  /** Darf eine Mitteilung dieser Art entstehen? Aus heisst: keine. */
  const allows = (prefs, kind) => !!prefs && prefs.enabled === true && Array.isArray(prefs.kinds) && prefs.kinds.includes(kind);

  // ---------- Ablage ----------

  const ISO = (v) => (typeof v === 'string' && !Number.isNaN(Date.parse(v)) ? new Date(Date.parse(v)).toISOString() : null);
  function readItem(x) {
    if (!isObject(x) || typeof x.id !== 'string' || !x.id || !KINDS.includes(x.kind)) return null;
    const date = ISO(x.date);
    if (!date || (x.mediaType !== 'movie' && x.mediaType !== 'tv') || !Number.isInteger(x.tmdbId)) return null;
    return {
      id: x.id.slice(0, 120),
      kind: x.kind,
      date,
      read: x.read === true,
      mediaType: x.mediaType,
      tmdbId: x.tmdbId,
      title: typeof x.title === 'string' ? x.title.slice(0, 300) : '',
      posterPath: typeof x.posterPath === 'string' ? x.posterPath.slice(0, 200) : null,
      seasons: Array.isArray(x.seasons) ? x.seasons.filter(Number.isInteger).slice(0, 200) : [],
      requester: typeof x.requester === 'string' && x.requester ? x.requester.slice(0, 120) : null
    };
  }
  /** Der gemerkte Stand je Anfrage; ein unlesbarer gilt als nie abgeglichen (der naechste Abgleich ist dann still und meldet nichts Falsches). */
  function readSnapshot(raw) {
    if (!isObject(raw)) return null;
    const out = {};
    for (const [id, s] of Object.entries(raw)) {
      if (!/^\d+$/.test(id) || !isObject(s) || typeof s.state !== 'string' || typeof s.own !== 'boolean') return null;
      out[id] = { state: s.state, own: s.own, ...(Number.isInteger(s.media) ? { media: s.media } : {}) };
    }
    return out;
  }
  const newestFirst = (a, b) => (a.date < b.date ? 1 : a.date > b.date ? -1 : 0);

  /**
   * Die Mitteilungen eines Profils an einem Seerr-Server, samt dem zuletzt gesehenen Stand der Anfragen und den Einstellungen (NotificationStore der
   * Apple-App). text: die gespeicherte Fassung (JSON) oder null. Je Feld tolerant: ein Eintrag mit unbekannter Art faellt weg, die uebrigen bleiben;
   * ein Stand ohne lesbare Zeit des Abgleichs gilt als nie abgeglichen.
   */
  function createStore(text = null) {
    let raw = null;
    try {
      raw = text ? JSON.parse(String(text)) : null;
    } catch {
      raw = null;
    }
    const data = { items: [], snapshot: null, lastSync: null, preferences: defaultPreferences(), removed: [] };
    const fresh = !isObject(raw);
    if (!fresh) {
      data.items = (Array.isArray(raw.items) ? raw.items : []).map(readItem).filter(Boolean);
      const seen = new Set();
      data.items = data.items.filter((x) => !seen.has(x.id) && seen.add(x.id)).sort(newestFirst).slice(0, LIMIT);
      data.lastSync = Number.isFinite(raw.lastSync) ? raw.lastSync : null;
      data.snapshot = data.lastSync === null ? null : readSnapshot(raw.snapshot);
      data.preferences = readPreferences(raw.preferences);
      data.removed = Array.isArray(raw.removed) ? raw.removed.filter((x) => typeof x === 'string').slice(-REMOVED_LIMIT) : [];
    }
    return {
      /** Neu angelegt (nichts Lesbares gespeichert): Seerr eben verbunden, unter anderer Adresse eingetragen oder die Datei unlesbar. */
      get fresh() {
        return fresh;
      },
      get items() {
        return data.items;
      },
      get snapshot() {
        return data.snapshot;
      },
      set snapshot(v) {
        data.snapshot = v;
      },
      get lastSync() {
        return data.lastSync;
      },
      set lastSync(v) {
        data.lastSync = v;
      },
      get preferences() {
        return data.preferences;
      },
      get unread() {
        return data.items.filter((x) => !x.read).length;
      },
      /** Zahl fuer den roten Punkt und den Eintrag im Profilmenue: die ungelesenen, 0 bei ausgeschalteten Mitteilungen (die Liste zeigt weiter alles). */
      get notice() {
        return data.preferences.enabled ? data.items.filter((x) => !x.read).length : 0;
      },
      /**
       * Neue Einstellungen. Werden die Mitteilungen wieder eingeschaltet, beginnt der Abgleich still wie beim ersten Verbinden: der gemerkte Stand gilt
       * nicht mehr (sonst kaemen alle Aenderungen aus der ausgeschalteten Zeit auf einmal nach).
       */
      setPreferences(next) {
        const p = readPreferences(next);
        if (!data.preferences.enabled && p.enabled) {
          data.snapshot = null;
          data.lastSync = null;
        }
        data.preferences = p;
      },
      /** Nimmt neue Eintraege auf; liefert die, die wirklich neu sind (nicht schon da, nicht vom Nutzer entfernt). Die neuesten LIMIT bleiben. */
      add(list) {
        const known = new Set([...data.items.map((x) => x.id), ...data.removed]);
        const fresh = (Array.isArray(list) ? list : []).map(readItem).filter((x) => x && !known.has(x.id) && known.add(x.id));
        if (!fresh.length) return [];
        data.items = [...data.items, ...fresh].sort(newestFirst).slice(0, LIMIT);
        return fresh;
      },
      markRead(id, read = true) {
        const x = data.items.find((n) => n.id === id);
        if (!x || x.read === !!read) return false;
        x.read = !!read;
        return true;
      },
      /** Alle als gelesen; liefert die Kennungen, die sich geaendert haben. */
      markAllRead() {
        const changed = data.items.filter((x) => !x.read).map((x) => x.id);
        for (const x of data.items) x.read = true;
        return changed;
      },
      /** Entfernt einen Eintrag; er taucht bei einem spaeteren Abgleich nicht wieder auf. */
      remove(id) {
        const i = data.items.findIndex((x) => x.id === id);
        if (i < 0) return false;
        data.items.splice(i, 1);
        data.removed = [...data.removed, id].slice(-REMOVED_LIMIT);
        return true;
      },
      /** Entfernt alle Eintraege; wie einzeln entfernte tauchen sie nicht wieder auf. Liefert ihre Kennungen. */
      removeAll() {
        const ids = data.items.map((x) => x.id);
        if (!ids.length) return [];
        data.removed = [...data.removed, ...ids].slice(-REMOVED_LIMIT);
        data.items = [];
        return ids;
      },
      serialize() {
        return JSON.stringify(data);
      }
    };
  }

  // ---------- Hinweis "Neu verfügbar" (Apple 116.11, AvailableAnnouncement) ----------
  // Angefragte Titel, die ein Abgleich eben als verfuegbar erkannt hat, als Karte bzw. Stapel unter der Kopfzeile der Startseite. Was aussteht, haelt nur der
  // Speicher: nach einem Neustart der App kommt der Hinweis nicht wieder (die Eintraege bleiben unter Mitteilungen).

  /** So viele Karten zeigt der aufgeklappte Stapel hoechstens; die uebrigen stehen unter Mitteilungen. */
  const ARRIVALS_SHOWN = 5;

  /** Welche Arten der Hinweis meldet: der Titel ist da, oder erste Folgen sind da. */
  const announcesArrival = (kind) => kind === 'available' || kind === 'partiallyAvailable';

  /** Die Kennungen, fuer die der Hinweis nach einem Abgleich aussteht: bisher ausstehende und die eben neu eingetragenen dieser Arten. */
  function pendingArrivals(current, added) {
    const ids = Array.isArray(current) ? [...current] : [];
    for (const n of Array.isArray(added) ? added : []) if (n && announcesArrival(n.kind) && !ids.includes(n.id)) ids.push(n.id);
    return ids;
  }

  /**
   * Die Titel des Hinweises: ausstehend, ungelesen und von einer dieser Arten, je Titel einer (sprechen zwei Eintraege von ihm, zaehlt der neueste), in der
   * Reihenfolge der Liste (neueste zuerst). items: die Mitteilungen des Profils.
   */
  function arrivals(pending, items) {
    const wanted = new Set(Array.isArray(pending) ? pending : []);
    const seen = new Set();
    const out = [];
    for (const n of Array.isArray(items) ? items : []) {
      if (!wanted.has(n.id) || n.read || !announcesArrival(n.kind)) continue;
      const k = `${n.mediaType}-${n.tmdbId}`;
      if (seen.has(k)) continue;
      seen.add(k);
      out.push({ id: n.id, kind: n.kind, mediaType: n.mediaType, tmdbId: n.tmdbId, title: n.title, posterPath: n.posterPath || null });
    }
    return out;
  }

  /** Die Kennungen, die mit einem Titel erledigt sind (Karte angetippt oder geschlossen): alle Eintraege zu diesem Titel. */
  const arrivalIds = (title, items) => new Set((Array.isArray(items) ? items : []).filter((n) => n.mediaType === title.mediaType && n.tmdbId === title.tmdbId).map((n) => n.id));

  /** Ablage im Speicher (Tests, Fassungen ohne eigene Ablage): dieselbe Schnittstelle wie die Datei- bzw. Schluessel-Ablage der Huelle. */
  function memoryIo() {
    const files = new Map();
    return {
      read: (name) => (files.has(name) ? files.get(name) : null),
      write: (name, text) => void files.set(name, String(text)),
      remove: (name) => void files.delete(name),
      names: () => [...files.keys()]
    };
  }

  // ---------- Abgleich ----------

  /**
   * Abgleich der Mitteilungen fuer das aktive Profil (NotificationCenterModel der Apple-App; dort nicht im Schnappschuss, gebaut nach ihren Tests und
   * Notizen). io: { read(name), write(name, text), remove(name), names() } (Windows: Dateien im Datenordner; Web und Handy: Schluessel im Speicher);
   * hash(text): kurze Pruefsumme fuer die Namen der Ablage (Adresse des Servers und Kennung des Profils stehen nicht im Klartext darin); onChange(summary)
   * nach jeder Aenderung (roter Punkt, Profilmenue). Regeln:
   * - Anlaesse statt Dauerabfrage; ohne force mindestens zwei Minuten Abstand (nach dem Wechsel des Profils und dem Wiedereinschalten nicht).
   * - Nie zwei Abgleiche zugleich: ein gewuenschter wartet auf den laufenden.
   * - Das Ergebnis wird auf die Ablage angewendet, wie sie am Ende ist (was der Nutzer waehrenddessen liest, entfernt oder einstellt, bleibt).
   * - Laesst sich der Titel einer Aenderung nicht holen, bleibt ihr alter Stand gemerkt und die Zeit des Abgleichs rueckt nicht vor: der naechste bringt sie.
   * - Ein Wechsel des Profils oder das Aus- und Einschalten verwirft einen laufenden Abgleich (er traegt nichts mehr ein).
   * - Aus: kein Abgleich, kein Punkt; die Liste bleibt.
   * Mitteilungen des Systems (Plan P18): onDeliver(items, profile) bekommt nur, was ein Abgleich neu eintraegt, und nur, wenn der Nutzer sie fuer das Profil
   * eingeschaltet hat; onWithdraw(ids, profile) nimmt sie zurueck, wenn ein Eintrag gelesen oder entfernt ist (wieder ungelesen holt keine zurueck), mit
   * ids = null alle des Profils (Profil entfernt, abgemeldet, Seerr getrennt).
   * Neuerungen der App (N4, Apple 115.10): je Profil ein Speicher "<Profil>-news" in derselben Ablage (zieht mit dem Profil um, geht mit ihm); newsBuild()
   * liefert die Version der App als Zahl (AppNews.versionCode; null: nicht lesbar, dann bleibt der Speicher unberuehrt). Sie zaehlen zu unread und notice,
   * ausser die Mitteilungen zu Seerr sind ausgeschaltet (dann kein Punkt und keine Kapsel, die Eintraege bleiben); announce nennt die Kennungen fuer die Kapsel.
   */
  function createCenter({ io = memoryIo(), hash, now = () => Date.now(), onChange = () => {}, onDeliver = () => {}, onWithdraw = () => {}, newsBuild = () => null, newsCatalog = AppNews.ITEMS } = {}) {
    if (typeof hash !== 'function') throw new Error('hash fehlt');
    let key = null; // { profile, seerr, name }
    let store = null;
    let newsProfile = null; // Profil, dessen Neuerungen geladen sind (auch ohne Seerr)
    let news = null; // AppNews.createStore des aktiven Profils
    let generation = 0; // zaehlt jeden Wechsel (Profil, Seerr, an/aus): ein laufender Abgleich eines frueheren Stands traegt nichts ein
    let chain = Promise.resolve();
    let lastRun = 0; // Beginn des letzten Abgleichs (fuer den Mindestabstand); nur im Speicher
    let quiet = new Set();
    const titles = new Map(); // "movie:603" -> { title, posterPath }: je Titel nur einmal geholt
    let arrived = []; // Kennungen, fuer die der Hinweis "Neu verfügbar" aussteht (nur im Speicher, gehoert dem aktiven Profil und Seerr)

    const prefixOf = (profile) => `${hash(String(profile))}-`;
    const nameOf = (profile, seerr) => `${prefixOf(profile)}${hash(String(seerr))}`;
    const safe = (fn, fallback) => {
      try {
        return fn();
      } catch {
        return fallback;
      }
    };
    /**
     * Die Einstellungen der Mitteilungen je Profil, unabhaengig vom Seerr-Server (Apple 116.6, `profilePreferences`): "<Profil>-prefs". Sie gelten fuer jede
     * neue Verbindung (Seerr getrennt und neu verbunden, andere Adresse eingetragen), gehen mit dem Profil und ziehen mit ihm um. Bis 1.2.69 begann ein
     * neuer Bestand mit dem Standard, "Mitteilungen des Systems" also wieder aus.
     */
    const prefsName = (profile) => `${prefixOf(profile)}prefs`;
    const persist = () => {
      if (!key || !store) return;
      safe(() => io.write(key.name, store.serialize()));
      const text = JSON.stringify(store.preferences);
      if (safe(() => io.read(prefsName(key.profile)), null) !== text) safe(() => io.write(prefsName(key.profile), text));
    };
    /** Bestand eines Profils an einem Seerr; ist nichts Lesbares gespeichert, mit den Einstellungen des Profils. */
    const openStore = (profile, text) => {
      const s = createStore(text);
      if (!s.fresh) return s;
      const kept = safe(() => io.read(prefsName(profile)), null);
      if (kept !== null) s.setPreferences(safe(() => JSON.parse(kept), null));
      return s;
    };
    const newsName = (profile) => `${prefixOf(profile)}news`;
    const persistNews = () => {
      if (newsProfile && news) safe(() => io.write(newsName(newsProfile), news.serialize()));
    };
    const reset = () => {
      generation++;
      chain = Promise.resolve();
      lastRun = 0;
      quiet = new Set();
    };

    /** Die Neuerungen des Profils, die diese App noch kennt (eine spaeter gestrichene faellt weg), in der Reihenfolge der Lieferung. */
    const newsNotes = () => {
      if (!news) return [];
      const known = new Set(newsCatalog.map((x) => x.id));
      return news.entries.filter((x) => known.has(x.id));
    };

    /**
     * Stand fuer die Oberflaeche: active (Seerr eingerichtet), available (ein Profil ist aktiv: es gibt die Uebersicht, mit Neuerungen auch ohne Seerr),
     * enabled (Mitteilungen zu Seerr an), unread (fuer "Alle gelesen"), notice (Punkt und Profilmenue), announce (Kennungen fuer die Kapsel "Neu: …") und
     * arrived (die Titel des Hinweises "Neu verfügbar", neueste zuerst). Ausgeschaltet (der Schalter gilt mit Seerr): auch fuer Neuerungen kein Punkt, keine
     * Kapsel und kein Hinweis; die Eintraege bleiben. profile: wem der Stand gehoert (die Oberflaeche zeigt die Kapsel erst, wenn sie fuer dieses Profil
     * aufgebaut ist; ein Wechsel meldet sich, bevor sie neu steht).
     */
    function summary() {
      const newsUnread = newsNotes().filter((x) => !x.read).length;
      const silenced = !!store && !store.preferences.enabled;
      return {
        profile: newsProfile,
        active: !!store,
        available: !!news,
        enabled: store ? store.preferences.enabled : false,
        unread: (store ? store.unread : 0) + newsUnread,
        notice: (store ? store.notice : 0) + (silenced ? 0 : newsUnread),
        announce: silenced ? [] : AppNews.pendingAnnouncement(news, newsCatalog),
        arrived: silenced || !store ? [] : arrivals(arrived, store.items)
      };
    }
    const publish = () => {
      // Gelesene und entfernte Eintraege brauchen keinen Hinweis mehr (auch nicht, wenn sie wieder ungelesen werden)
      if (arrived.length) {
        const open = new Set(store ? store.items.filter((x) => !x.read).map((x) => x.id) : []);
        arrived = arrived.filter((id) => open.has(id));
      }
      safe(() => onChange(summary()));
    };
    const copy = (x) => ({ ...x, seasons: [...x.seasons] });
    /** Mitteilungen des Systems zu diesen Eintraegen zuruecknehmen (auch wenn keine gezeigt wurde: das System kennt sie dann nicht, nichts geschieht). */
    const withdraw = (ids) => {
      if (key) safe(() => onWithdraw([...ids], key.profile));
    };

    /**
     * Nimmt die faelligen Neuerungen des aktiven Profils auf (Start, Profilwechsel, Verbinden von Seerr). Ist die Version der App nicht lesbar, bleibt der
     * Speicher unberuehrt: vorhandene Eintraege stehen weiter, ein neues Profil bleibt neu. Liefert, ob sich etwas geaendert hat.
     */
    function deliverNews() {
      if (!news) return false;
      const before = news.seenThrough;
      const added = news.deliver({ build: safe(() => newsBuild(), null), now: now(), catalog: newsCatalog });
      if (!added.length && news.seenThrough === before) return false;
      persistNews();
      return true;
    }

    /**
     * Mitteilungen des Profils an diesem Seerr (next: { profile, seerr }, seerr null ohne Seerr; next null ohne Profil). Derselbe Stand bleibt, wie er ist.
     * Die Neuerungen gehoeren dem Profil: sie werden nur bei einem anderen Profil neu geladen; faellige kommen dazu.
     */
    function activate(next) {
      const profile = next && next.profile ? String(next.profile) : null;
      const name = profile && next.seerr ? nameOf(profile, next.seerr) : null;
      let changed = false;
      if (name !== (key ? key.name : null)) {
        reset();
        titles.clear();
        arrived = []; // der Hinweis "Neu verfügbar" gehoert dem vorigen Profil bzw. Seerr
        key = name ? { profile, seerr: String(next.seerr), name } : null;
        store = key ? openStore(profile, safe(() => io.read(key.name), null)) : null;
        changed = true;
      }
      if (profile !== newsProfile) {
        newsProfile = profile;
        news = profile ? AppNews.createStore(safe(() => io.read(newsName(profile)), null)) : null;
        changed = true;
      }
      if (deliverNews()) changed = true;
      if (changed) publish();
    }

    /**
     * Erster Start einer Version mit Neuerungen (das Merkmal des Geraets haelt der Aufrufer): die schon gespeicherten Profile kommen von einer aelteren
     * Version und bekommen die Neuerungen ab AppNews.FIRST. Jedes spaeter angemeldete Profil ist neu und bekommt keine (eine Neuinstallation hat dann kein Profil).
     */
    function prepareNews(profiles) {
      for (const p of Array.isArray(profiles) ? profiles : []) {
        if (!p) continue;
        const name = newsName(String(p));
        const s = AppNews.createStore(safe(() => io.read(name), null));
        if (s.prepare()) safe(() => io.write(name, s.serialize()));
      }
    }

    /**
     * Entfernt, was zu einem Profil gespeichert ist (Profil entfernt oder abgemeldet; seine Neuerungen und Einstellungen gehen mit), mit seerr nur das an diesem
     * Seerr-Server (Seerr getrennt: Neuerungen und Einstellungen des Profils bleiben fuer die naechste Verbindung).
     */
    function forget(profile, seerr = null) {
      const prefix = prefixOf(profile);
      const only = seerr ? nameOf(profile, seerr) : null;
      for (const n of safe(() => io.names(), [])) if (only ? n === only : n.startsWith(prefix)) safe(() => io.remove(n));
      safe(() => onWithdraw(null, String(profile))); // ihre Mitteilungen des Systems gehen mit (ein Profil hat hoechstens ein Seerr)
      let changed = false;
      if (key && key.profile === String(profile) && (!only || key.name === only)) {
        reset();
        arrived = [];
        store = only ? openStore(key.profile, null) : createStore(null);
        changed = true;
      }
      if (!only && newsProfile === String(profile)) {
        news = null;
        newsProfile = null;
        changed = true;
      }
      if (changed) publish();
    }

    /** Legt gespeichertes unter einen anderen Namen; was dort lag, weicht. */
    const rename = (from, to) => {
      const text = safe(() => io.read(from), null);
      if (text === null) return;
      safe(() => io.write(to, text));
      safe(() => io.remove(from));
    };

    /** Das Profil hat eine neue Kennung bekommen (Adresse des Servers geaendert): sein Bestand zieht mit, fuer jeden Seerr-Server. */
    function move(oldProfile, newProfile) {
      const from = prefixOf(oldProfile);
      const to = prefixOf(newProfile);
      if (from === to) return;
      for (const n of safe(() => io.names(), [])) if (n.startsWith(from)) rename(n, to + n.slice(from.length));
      if (key && key.profile === String(oldProfile)) key = { profile: String(newProfile), seerr: key.seerr, name: nameOf(newProfile, key.seerr) };
      if (newsProfile === String(oldProfile)) newsProfile = String(newProfile); // die Neuerungen zogen mit ("<Profil>-news")
    }

    /** Das Seerr eines Profils hat eine neue erste Adresse bekommen (die alte leitet dorthin um): der Bestand zieht mit. */
    function moveSeerr(profile, oldSeerr, newSeerr) {
      const from = nameOf(profile, oldSeerr);
      const to = nameOf(profile, newSeerr);
      if (from === to) return;
      rename(from, to);
      if (key && key.name === from) key = { profile: key.profile, seerr: String(newSeerr), name: to };
    }

    /** Die Anfrage aendert der Nutzer gleich selbst in der App (genehmigen, ablehnen, erneut versuchen, zurueckziehen): ihr neuer Stand wird nicht gemeldet. */
    function willChange(id) {
      if (Number.isInteger(+id) && +id > 0) quiet.add(Number(id));
    }

    async function titleOf(seerr, request) {
      const k = `${request.mediaType}:${request.tmdbId}`;
      if (titles.has(k)) return titles.get(k);
      const m = await seerr.media(request.mediaType, request.tmdbId);
      if (!m || !m.title) throw new Error('Titel fehlt');
      const t = { title: String(m.title), posterPath: typeof m.posterPath === 'string' ? m.posterPath : null };
      titles.set(k, t);
      return t;
    }

    async function run({ seerr, user, force, own }, mine) {
      if (mine !== generation || !store || !store.preferences.enabled) return [];
      if (!seerr || !user || !Number.isInteger(user.id)) return [];
      const started = now();
      if (!force && lastRun && started - lastRun < MIN_GAP_MS) return [];
      lastRun = started;
      const manages = SeerrState.canViewAllRequests(user.permissions);
      const page = (o) => seerr.requestPage({ ...o, take: TAKE }).then((r) => (Array.isArray(r && r.requests) ? r.requests : []));
      // Die eigenen (aus dem Reiter Anfragen mitgegeben, sonst abgerufen) und, mit dem Recht dazu, alle
      const [mineList, allList] = await Promise.all([Array.isArray(own) ? own : page({ userId: user.id }), manages ? page({}) : []]).catch((e) => {
        lastRun = 0; // Seerr antwortete nicht: der naechste Anlass (es ist wieder da) wartet nicht auf den Mindestabstand
        throw e;
      });
      if (mine !== generation || !store) return [];
      const byId = new Map();
      for (const r of [...mineList, ...allList]) if (r && Number.isInteger(r.id)) byId.set(r.id, r);
      const previous = store.snapshot;
      const silent = new Set(quiet);
      const { changes, snapshot } = detect({ previous, current: [...byId.values()], userId: user.id, manages, lastSync: store.lastSync, quiet: silent });
      const found = [];
      const failed = [];
      for (const change of changes) {
        try {
          const t = await titleOf(seerr, change.request);
          found.push(notificationOf(change, { ...t, date: now() }));
        } catch {
          failed.push(change);
        }
        if (mine !== generation || !store) return [];
      }
      // Auf die Ablage, wie sie jetzt ist: Gelesenes, Entferntes und Einstellungen von waehrenddessen bleiben
      for (const change of failed) {
        const id = change.request.id;
        if (hasOwn(previous, id)) snapshot[id] = previous[id];
        else delete snapshot[id];
      }
      store.snapshot = snapshot;
      if (!failed.length) store.lastSync = started - CLOCK_MARGIN_MS;
      for (const id of silent) quiet.delete(id);
      const fresh = store.add(found.filter((n) => allows(store.preferences, n.kind)));
      arrived = pendingArrivals(arrived, fresh); // Hinweis "Neu verfügbar" (Apple 116.11), unabhaengig von den Mitteilungen des Systems
      persist();
      publish();
      // An das System nur, was eben neu eingetragen wurde, und nur, wenn der Nutzer es fuer dieses Profil will (die Einstellung, wie sie jetzt ist)
      if (fresh.length && store.preferences.enabled && store.preferences.system) safe(() => onDeliver(fresh.map(copy), key.profile));
      return fresh;
    }

    /**
     * Gleicht ab. seerr: { requestPage, media } (SeerrClient); user: { id, permissions } aus /auth/me; force: ausdruecklich gewuenscht (Uebersicht geoeffnet,
     * eigene Aktion), sonst mit Mindestabstand; own: die eigenen Anfragen, wenn der Reiter Anfragen sie gerade geladen hat. Liefert die neuen Eintraege;
     * scheitert nie (ein Fehler aendert nichts).
     */
    function sync({ seerr, user, force = false, own = null } = {}) {
      const mine = generation;
      const next = chain.then(() => run({ seerr, user, force, own }, mine));
      chain = next.catch(() => {});
      return next.catch(() => []);
    }

    const changed = () => {
      persist();
      publish();
    };
    const newsChanged = () => {
      persistNews();
      publish();
    };

    /**
     * Was die Uebersicht zeigt: Mitteilungen zu Seerr ({ type: 'seerr', … }) und Neuerungen der App ({ type: 'news', id, date, read }), neueste zuerst; bei
     * gleicher Zeit Neuerungen vor Mitteilungen und jede Art in ihrer Reihenfolge (Neuerungen in ihrer Rangfolge).
     */
    function entries() {
      const all = [...newsNotes().map((x) => ({ type: 'news', ...x })), ...(store ? store.items.map((x) => ({ type: 'seerr', ...copy(x) })) : [])];
      return all
        .map((x, i) => [x, i])
        .sort((a, b) => (a[0].date < b[0].date ? 1 : a[0].date > b[0].date ? -1 : a[1] - b[1]))
        .map(([x]) => x);
    }

    return {
      activate,
      forget,
      move,
      moveSeerr,
      willChange,
      sync,
      summary,
      prepareNews,
      get active() {
        return !!store;
      },
      /** Ein Profil ist aktiv: es gibt die Uebersicht (Neuerungen auch ohne Seerr). */
      get available() {
        return !!news;
      },
      /** Liste und Einstellungen fuer die Oberflaeche (Kopien); items nur die Mitteilungen zu Seerr, entries beide Arten gemischt. */
      list() {
        return {
          ...summary(),
          items: store ? store.items.map(copy) : [],
          entries: entries(),
          preferences: store ? { ...store.preferences, kinds: [...store.preferences.kinds] } : defaultPreferences()
        };
      },
      /** Die Kapsel "Neu: …" ist erschienen: fuer diese Lieferung kommt sie nicht wieder (auch nicht nach einem Neustart). */
      newsAnnounced() {
        if (news && news.announced()) newsChanged();
      },
      /**
       * Der Hinweis "Neu verfügbar" ist angetippt oder geschlossen: ohne id fuer alle seine Titel (Stapel geschlossen, "Alle schließen"), mit der Kennung
       * eines Eintrags nur fuer dessen Titel (eine Karte des aufgeklappten Stapels). Er kommt fuer sie nicht wieder; die Eintraege bleiben, wie sie sind.
       */
      arrivedHandled(id = null) {
        if (!arrived.length) return;
        if (id === null || id === undefined) arrived = [];
        else {
          const title = store ? store.items.find((x) => x.id === String(id)) : null;
          const done = title ? arrivalIds(title, store.items) : new Set([String(id)]);
          if (!arrived.some((x) => done.has(x))) return;
          arrived = arrived.filter((x) => !done.has(x));
        }
        publish();
      },
      /** Das aktive Profil (fuer die Mitteilungen des Systems: gehoert eine angetippte dazu?), sonst null. */
      get profile() {
        return key ? key.profile : null;
      },
      get preferences() {
        return store ? { ...store.preferences, kinds: [...store.preferences.kinds] } : defaultPreferences();
      },
      setPreferences(next) {
        if (!store) return;
        const p = readPreferences({ ...store.preferences, ...(isObject(next) ? next : {}) });
        const switched = p.enabled !== store.preferences.enabled;
        store.setPreferences(p);
        if (switched) reset(); // ein laufender Abgleich traegt nichts mehr ein; der naechste darf gleich laufen
        changed();
      },
      markRead(id, read = true) {
        const s = String(id);
        if (AppNews.isNews(s)) {
          if (news && news.markRead(s, read)) newsChanged();
          return;
        }
        if (!store || !store.markRead(s, read)) return;
        if (read) withdraw([s]);
        changed();
      },
      /** Alle als gelesen, Mitteilungen zu Seerr und Neuerungen. */
      markAllRead() {
        const ids = store ? store.markAllRead() : [];
        const fromNews = news ? news.markAllRead() : false;
        if (ids.length) {
          withdraw(ids);
          persist();
        }
        if (fromNews) persistNews();
        if (ids.length || fromNews) publish();
      },
      remove(id) {
        const s = String(id);
        if (AppNews.isNews(s)) {
          if (news && news.remove(s)) newsChanged();
          return;
        }
        if (!store || !store.remove(s)) return;
        withdraw([s]);
        changed();
      },
      /** Entfernt alle Eintraege (Menue "Alle entfernen"), auch die Neuerungen; entfernte kommen nicht wieder. */
      removeAll() {
        const ids = store ? store.removeAll() : [];
        const fromNews = news ? news.removeAll() : false;
        if (ids.length) {
          withdraw(ids);
          persist();
        }
        if (fromNews) persistNews();
        if (ids.length || fromNews) publish();
      }
    };
  }

  return {
    KINDS,
    LIMIT,
    REMOVED_LIMIT,
    MIN_GAP_MS,
    CLOCK_MARGIN_MS,
    INTERVAL_MS,
    CONTENT_EVERY,
    reloadsContent,
    TAKE,
    detect,
    notificationOf,
    headline,
    message,
    systemMessage,
    stateOf,
    knownTitle,
    PREVIEW,
    profileKey,
    systemId,
    systemNotificationOf,
    targetOf,
    belongs,
    defaultPreferences,
    readPreferences,
    allows,
    createStore,
    memoryIo,
    createCenter,
    ARRIVALS_SHOWN,
    announcesArrival,
    pendingArrivals,
    arrivals,
    arrivalIds
  };
});
