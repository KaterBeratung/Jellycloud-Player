/* window.jc ohne Electron: die Schnittstelle der Oberflaeche fuer Browser und Handy-Huellen (Capacitor).
   Im Desktop-Programm stellt die Vorlade-Datei (src/preload/app-preload.js) window.jc bereit und der Hauptprozess die Rueckseite; hier laeuft dieselbe Rueckseite
   (src/shared/backend.js) direkt in der Seite. Die Oberflaeche merkt keinen Unterschied.

   Das Gehaeuse (die Handy-App) darf vorher window.JCHost setzen und Folgendes liefern, alles freiwillig:
     fetch(url, init)      Abruffunktion, z. B. die native HTTP-Schicht (kein CORS, Cookies fuer Seerr); Standard: fetch des Browsers
     storage {get,set}     Ablage der Konfiguration (Zeichenketten, synchron); Standard: localStorage. Zugangsdaten sind dort nur kodiert, nicht verschluesselt: auf dem Handy
                           den sicheren Speicher einsetzen (Android: mobile/host-capacitor.js mit dem Keystore)
     ready                 Promise, auf das die Web-Schicht vor dem ersten Lesen wartet (die Huelle laedt den sicheren Speicher asynchron); darf nicht scheitern
     codec {encode,decode} eigene Verschluesselung der Zugangsdaten (Standard: "plain:" mit Base64)
     version, platform     Version der App und "ios" | "android" | "web"
     deviceName            Name des Geraets fuer den Server
     play(req, ctx)        spielt einen Eintrag mit dem nativen Player ab; ctx = { client, network() }: client mit baseUrl, token (Header:
                           client.authHeader()); network() -> Heimnetz und Grenze des Servers (Plan P21, beim Abspielen neu geprueft; src/shared/bitrate.js)
     outlook(req, ctx)     wie der Server diesen Eintrag liefern wuerde, ohne abzuspielen: { method: 'DirectPlay' | 'DirectStream' | 'Transcode' }; ctx wie bei play
     openExternal(url)     Link im Systembrowser oeffnen
     notifyStorage         eigene Ablage der Mitteilungen {get,set,remove,keys} (Standard: localStorage)
     systemNotify          Mitteilungen des Systems (Plan P18): status() und request() -> { supported, permission: 'granted'|'denied'|'prompt'|'unsupported',
                           settings }, openSettings(), show(list), withdraw(ids), withdrawProfile(key), takeTap() -> Ziel der angetippten Mitteilung oder null,
                           onTap(cb): cb() ohne Daten, sobald eine angetippte wartet. Ohne: keine Mitteilungen des Systems
   Fuer Ereignisse des Gehaeuses: window.JCWeb.playerActive(bool) und window.JCWeb.playerClosed(info). window.JCWeb.back() fuer die Zurueck-Taste des Geraets:
   true, wenn die Oberflaeche etwas getan hat (Menue oder Fenster geschlossen, eine Seite zurueck), false, wenn nichts mehr zurueck geht. */
(function () {
  'use strict';
  if (window.jc) return; // Desktop-Programm: die Vorlade-Datei hat schon alles bereitgestellt
  const { createBackend } = window.JCBackend;
  const { ConfigCore } = window.JCConfig;
  const { tmdbImageUrl } = window.JCSeerr;
  const host = window.JCHost ?? {};

  // ---------- Ablage und Zugangsdaten ----------
  const KEY = 'jellycloud.config';
  const storage = host.storage ?? {
    get: (k) => {
      try {
        return window.localStorage.getItem(k);
      } catch {
        return null;
      }
    },
    set: (k, v) => {
      try {
        window.localStorage.setItem(k, v);
      } catch {
        /* Speicher voll oder gesperrt (privates Fenster): die Einstellungen gelten dann nur bis zum Schliessen */
      }
    }
  };
  const io = { read: () => storage.get(KEY), write: (text) => storage.set(KEY, text) };

  /**
   * Ablage der Mitteilungen je Profil und Seerr-Server (src/shared/notifications.js): eigene Schluessel "jellycloud.notify.<name>", getrennt von der
   * Konfiguration; die Namen sind Pruefsummen, keine Zugangsdaten darin. Die Huelle darf eine eigene Ablage mitgeben (host.notifyStorage mit get, set,
   * remove, keys); sonst localStorage (auch in der Android-App: der sichere Speicher dort fuehrt nur die Konfiguration).
   */
  const NOTIFY = 'jellycloud.notify.';
  const notifyStorage = host.notifyStorage ?? {
    get: (k) => {
      try {
        return window.localStorage.getItem(k);
      } catch {
        return null;
      }
    },
    set: (k, v) => {
      try {
        window.localStorage.setItem(k, v);
      } catch {
        /* voll oder gesperrt: die Mitteilungen gelten dann nur bis zum Schliessen */
      }
    },
    remove: (k) => {
      try {
        window.localStorage.removeItem(k);
      } catch {
        /* gesperrt */
      }
    },
    keys: () => {
      try {
        return Array.from({ length: window.localStorage.length }, (_, i) => window.localStorage.key(i)).filter(Boolean);
      } catch {
        return [];
      }
    }
  };
  const notifyIo = {
    read: (name) => notifyStorage.get(NOTIFY + name),
    write: (name, text) => notifyStorage.set(NOTIFY + name, text),
    remove: (name) => notifyStorage.remove(NOTIFY + name),
    names: () => notifyStorage.keys().filter((k) => k.startsWith(NOTIFY)).map((k) => k.slice(NOTIFY.length))
  };
  /** Die zuletzt geladenen Top 10 (src/shared/rankings.js createStore): ein eigener Schluessel in derselben Ablage, damit die Reihen nach dem Start sofort stehen. */
  const TOP10 = 'jellycloud.top10';
  const rankingsIo = { read: () => notifyStorage.get(TOP10), write: (text) => notifyStorage.set(TOP10, text), remove: () => notifyStorage.remove(TOP10) };

  const utf8ToB64 = (s) => btoa(unescape(encodeURIComponent(s)));
  const b64ToUtf8 = (s) => decodeURIComponent(escape(atob(s)));
  const codec = host.codec ?? {
    encode: (token) => `plain:${utf8ToB64(token)}`,
    decode: (stored) => (stored.startsWith('plain:') ? b64ToUtf8(stored.slice(6)) : null)
  };

  /** Einfache, gleichmaessige 53-Bit-Pruefsumme (cyrb53) als 12 Hex-Zeichen: Kennung eines Servers/Kontos, kein Sicherheitsmerkmal. */
  function hashId(text) {
    let h1 = 0xdeadbeef;
    let h2 = 0x41c6ce57;
    for (let i = 0; i < text.length; i++) {
      const c = text.charCodeAt(i);
      h1 = Math.imul(h1 ^ c, 2654435761);
      h2 = Math.imul(h2 ^ c, 1597334677);
    }
    h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^ Math.imul(h2 ^ (h2 >>> 13), 3266489909);
    h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^ Math.imul(h1 ^ (h1 >>> 13), 3266489909);
    return (4294967296 * (2097151 & h2) + (h1 >>> 0)).toString(16).padStart(14, '0').slice(0, 12);
  }
  const uuid = () => {
    if (window.crypto?.randomUUID) return window.crypto.randomUUID();
    const b = window.crypto.getRandomValues(new Uint8Array(16));
    b[6] = (b[6] & 0x0f) | 0x40;
    b[8] = (b[8] & 0x3f) | 0x80;
    const h = [...b].map((x) => x.toString(16).padStart(2, '0'));
    return `${h.slice(0, 4).join('')}-${h.slice(4, 6).join('')}-${h.slice(6, 8).join('')}-${h.slice(8, 10).join('')}-${h.slice(10).join('')}`;
  };

  const doFetch = host.fetch ?? ((url, init) => window.fetch(url, init));
  const platform = host.platform ?? 'web';
  /** Mitteilungen des Systems der Huelle (Android: NotificationPlugin.java); im Browser keine. */
  const sysNotify = host.systemNotify ?? null;
  const NO_SYSTEM = Object.freeze({ supported: false, permission: 'unsupported', settings: false });

  // Konfiguration und Rueckseite entstehen erst, wenn die Ablage bereit ist (host.ready: Android laedt den sicheren Speicher asynchron);
  // jeder Aufruf von window.jc wartet darauf (call), ohne Huelle sofort
  let config = null;
  let backend = null;
  const ready = Promise.resolve(host.ready)
    .catch(() => {})
    .then(() => {
      config = new ConfigCore(io, codec, { uuid, hashId });
      backend = createBackend({
        config,
        fetch: doFetch,
        appVersion: () => String(host.version ?? 'web'),
        locale: () => navigator.language || 'de',
        deviceName: host.deviceName,
        clientName: platform === 'android' ? 'Jellycloud Android' : 'Jellycloud Web',
        extraState: () => ({ platform, mpv: null, autostartSupported: false, update: null, discordBuiltIn: false, justUpdated: false }),
        notifyIo,
        rankingsIo,
        onNotifications: (summary) => listeners.notices.forEach((cb) => cb(summary)),
        systemNotify: sysNotify ? { show: (list) => sysNotify.show(list), withdraw: (ids) => sysNotify.withdraw(ids), withdrawProfile: (key) => sysNotify.withdrawProfile(key) } : null,
        // Heimnetz-Pruefung (Plan P21): Art der Verbindung laut Browser (Android-WebView: wifi, ethernet, cellular). Ueber Mobilfunk ist das Geraet nie zu
        // Hause, eine private Adresse erreicht es dann nur ueber ein VPN; ein Wechsel der Art verwirft gemerkte Einstufungen
        connection: () => {
          const type = String(navigator.connection?.type ?? '');
          return { signature: `${type}|${navigator.onLine}`, viaLocalInterface: type === 'cellular' ? false : null };
        },
        // DNS der Huelle (Android: InetAddress): ein Name mit privater Adresse (".int", Split-DNS) gilt wie eine private Adresse; im Browser keiner
        resolveHost: typeof host.resolveHost === 'function' ? (name) => host.resolveHost(name) : null,
        // Zweite Adresse: waehrend einer Wiedergabe (Huelle meldet sie ueber JCWeb.playerActive) wechselt die Verbindung nicht
        isPlaying: () => playing
      });
      backend.buildSeerr();
      if (config.data.activeServerId) backend.activateServer(config.data.activeServerId);
    });

  // ---------- Hilfen ----------
  /** Wie die Vorlade-Datei: Fehler als einfaches Objekt mit message, status und code (die Oberflaeche liest genau diese Felder). */
  async function call(fn) {
    try {
      await ready;
      return await fn();
    } catch (e) {
      throw { name: 'JellycloudError', message: e?.message ?? String(e ?? 'Unbekannter Fehler'), status: e?.status ?? 0, code: e?.code ?? null };
    }
  }
  const unsupported = (what) => () => call(async () => Promise.reject(new Error(`${what} gibt es in dieser Fassung nicht`)));
  /** Was die Huelle zum Planen braucht (Plan P21): Client, Heimnetz und Grenze des Servers (gemerkt wie unter Windows, src/shared/backend.js refreshLimits). */
  const playContext = () => ({
    client: backend.client,
    network: () => backend.refreshLimits()
  });

  const listeners = { player: new Set(), closed: new Set(), notices: new Set(), open: new Set(), net: new Set() };
  const subscribe = (set) => (cb) => {
    set.add(cb);
    return () => set.delete(cb);
  };
  let playing = false;
  // Zweite Adresse: das Netz hat gewechselt (Art der Verbindung, wieder online); nur fuer ein Profil mit zweiter Adresse gemeldet
  const netChanged = () => {
    if (backend?.hasAlternate()) listeners.net.forEach((cb) => cb());
  };
  window.addEventListener('online', netChanged);
  try {
    navigator.connection?.addEventListener?.('change', netChanged);
  } catch {
    /* Browser ohne Network Information API */
  }
  // Eine angetippte Mitteilung des Systems wartet: die Oberflaeche holt ihr Ziel (notificationTakeOpen), sobald sie bereit ist
  try {
    sysNotify?.onTap?.(() => listeners.open.forEach((cb) => cb()));
  } catch {
    /* Huelle ohne Ereignis: die Oberflaeche fragt beim Start und bei der Rueckkehr in die App nach */
  }
  window.JCWeb = {
    playerActive: (on) => {
      playing = !!on;
      listeners.player.forEach((cb) => cb(!!on));
    },
    playerClosed: (info) => listeners.closed.forEach((cb) => cb(info)),
    // Zurueck-Taste des Geraets: die Oberflaeche entscheidet (Ereignis jc-back in src/renderer/js/app.js); behandelt heisst, sie hat etwas getan
    back: () => {
      const e = new CustomEvent('jc-back', { cancelable: true });
      document.dispatchEvent(e);
      return e.defaultPrevented;
    }
  };

  // ---------- Bilder ----------
  // Die Oberflaeche nennt Bilder als jellycloud://-Adressen (im Desktop-Programm holt sie ein Protokoll mit Zugangsdaten und Bildspeicher).
  // Hier werden sie zu den Adressen des Servers: Jellyfin liefert Bilder ohne Anmeldung, der Browser bzw. die WebView haelt sie im Zwischenspeicher.
  const GUID = /^[0-9a-fA-F-]{32,36}$/;
  const IMAGE_TYPES = new Set(['Primary', 'Backdrop', 'Thumb', 'Logo', 'Banner', 'Art', 'Chapter']);
  function mapImage(url) {
    try {
      const u = new URL(url);
      if (u.protocol !== 'jellycloud:') return url; // schon eine echte Adresse (data:, blob: ...)
      const parts = u.pathname.split('/').filter(Boolean).map(decodeURIComponent);
      if (u.hostname === 'tmdb') return tmdbImageUrl(...parts) ?? '';
      const base = backend?.client?.baseUrl;
      if (!base) return '';
      const q = new URLSearchParams();
      for (const k of ['maxWidth', 'maxHeight', 'quality', 'tag']) if (u.searchParams.get(k)) q.set(k, u.searchParams.get(k).replace(/[^\w.-]/g, ''));
      if (u.hostname === 'img') {
        const [id, type, idx] = parts;
        if (!GUID.test(id ?? '') || !IMAGE_TYPES.has(type)) return '';
        return `${base}/Items/${id}/Images/${type}${idx !== undefined && /^\d+$/.test(idx) ? `/${idx}` : ''}?${q}`;
      }
      if (u.hostname === 'avatar') return GUID.test(parts[0] ?? '') ? `${base}/Users/${parts[0]}/Images/Primary?${q}` : '';
      if (u.hostname === 'trickplay') {
        const [id, width, index] = parts;
        if (!GUID.test(id ?? '') || !/^\d+$/.test(width ?? '') || !/^\d+$/.test(index ?? '')) return '';
        const ms = (u.searchParams.get('ms') ?? '').replace(/[^\w-]/g, '');
        return `${base}/Videos/${id}/Trickplay/${width}/${index}.jpg${ms ? `?mediaSourceId=${ms}` : ''}`;
      }
    } catch {
      /* kaputte Adresse */
    }
    return '';
  }

  // ---------- window.jc ----------
  window.jc = {
    web: true,
    mapImage,
    getState: () => call(() => backend.publicState()),
    probeServer: (url) => call(() => backend.probeServer(url)),
    login: (p) => call(() => backend.login(p)),
    quickConnectStart: (url) => call(() => backend.quickConnectStart(url)),
    quickConnectPoll: (p) => call(() => backend.quickConnectPoll(p)),
    cancelSignIn: () => call(() => backend.cancelSignIn()),
    switchServer: (id) => call(() => backend.switchServer(id)),
    updateProfile: (p) => call(() => backend.updateProfile(p)),
    setProfileAlternate: (p) => call(() => backend.profileAlternate({ id: p?.id, url: typeof p?.url === 'string' ? p.url : '' })),
    removeProfile: (id) => call(() => backend.removeProfile(id)),
    checkConnection: (o) => call(() => backend.checkConnection({ seerr: o?.seerr !== false })),
    settleConnection: (service) => call(() => backend.settleConnection(service)),
    quickConnectAvailable: (id) => call(() => backend.quickConnectAvailable(id)),
    quickConnectAuthorize: (p) => call(() => backend.quickConnectAuthorize(p)),
    api: (method, ...args) => call(() => backend.api(method, args)),
    setSettings: (patch) => call(() => backend.setSettings(patch)),
    detectMpv: () => call(async () => null),
    audioDevices: () => call(async () => []),
    audioOutput: () => call(async () => null),
    streamingLimits: (force) => call(() => backend.streamingLimits(force)),
    seerrConnect: (p) => call(() => backend.seerrConnect(p)),
    seerrConnectQuick: (p) => call(() => backend.seerrConnectQuick(p)),
    seerrIssues: (p) => call(() => backend.seerrIssues(p)),
    seerrIssueGet: (id) => call(() => backend.seerrIssueGet(id)),
    seerrIssueComment: (p) => call(() => backend.seerrIssueComment(p)),
    seerrIssueResolve: (p) => call(() => backend.seerrIssueResolve(p)),
    seerrIssueDelete: (id) => call(() => backend.seerrIssueDelete(id)),
    seerrRequestUpdate: (p) => call(() => backend.seerrRequestUpdate(p)),
    seerrMarkAvailable: (p) => call(() => backend.seerrMarkAvailable(p)),
    seerrServices: (m) => call(() => backend.seerrServices(m)),
    seerrServiceChoices: (p) => call(() => backend.seerrServiceChoices(p)),
    seerrRequesters: () => call(() => backend.seerrRequesters()),
    seerrDiscover: (p) => call(() => backend.seerrDiscover(p)),
    seerrGenres: (t) => call(() => backend.seerrGenres(t)),
    seerrWatchlist: () => call(() => backend.seerrWatchlist()),
    seerrSetWatchlist: (p) => call(() => backend.seerrSetWatchlist(p)),
    seerrDisconnect: () => call(() => backend.seerrDisconnect()),
    seerrSetAlternate: (p) => call(() => backend.seerrSetAlternate({ url: typeof p?.url === 'string' ? p.url : '' })),
    seerrCheck: () => call(() => backend.seerrCheck()),
    seerrSearch: (query, page) => call(() => backend.seerrSearch(query, page)),
    seerrTrending: () => call(() => backend.seerrTrending()),
    seerrDetails: (req) => call(() => backend.seerrDetails(req)),
    seerrRequest: (req) => call(() => backend.seerrRequest(req)),
    seerrRelated: (req) => call(() => backend.seerrRelated({ mediaType: req?.mediaType, tmdbId: Number(req?.tmdbId), kind: String(req?.kind ?? '') })),
    seerrCollection: (id) => call(() => backend.seerrCollection(Number(id))),
    seerrImdb: (tmdbId) => call(() => backend.seerrImdb(Number(tmdbId))),
    seerrPerson: (id) => call(() => backend.seerrPerson(Number(id))),
    topTen: (o) => call(() => backend.topTen({ window: o?.window === 'day' ? 'day' : 'week', force: o?.force === true })),
    topTenRemembered: (o) => call(() => backend.topTenRemembered({ window: o?.window === 'day' ? 'day' : 'week' })),
    topTenStatus: (o) => call(() => backend.topTenStatus({ window: o?.window === 'day' ? 'day' : 'week' })),
    seerrFilmography: (id) => call(() => backend.seerrFilmography(Number(id))),
    seerrQuota: () => call(() => backend.seerrQuota()),
    seerrRequests: (o) => call(() => backend.seerrRequests({ scope: o?.scope === 'manage' ? 'manage' : 'mine', skip: Number(o?.skip) || 0, take: Number(o?.take) || 50 })),
    seerrMedia: (req) => call(() => backend.seerrMedia({ mediaType: req?.mediaType, tmdbId: Number(req?.tmdbId) })),
    seerrRequestAction: (req) => call(() => backend.seerrRequestAction({ id: Number(req?.id), action: String(req?.action ?? '') })),
    seerrIssue: (req) => call(() => backend.seerrIssue(req)),
    notifications: () => call(() => backend.notifications()),
    notificationsSync: (o) => call(() => backend.notificationsSync({ force: o?.force === true })),
    notificationRead: (req) => call(() => backend.notificationRead({ id: String(req?.id ?? '').slice(0, 120), read: req?.read !== false })),
    notificationsReadAll: () => call(() => backend.notificationsReadAll()),
    notificationRemove: (id) => call(() => backend.notificationRemove(String(id ?? '').slice(0, 120))),
    notificationsRemoveAll: () => call(() => backend.notificationsRemoveAll()),
    notificationsNewsAnnounced: () => call(() => backend.notificationsNewsAnnounced()),
    notificationsArrivedHandled: (id) => call(() => backend.notificationsArrivedHandled(typeof id === 'string' ? id : null)),
    notificationPrefs: (p) => call(() => backend.notificationPrefs(p && typeof p === 'object' ? p : {})),
    onNotifications: subscribe(listeners.notices),
    notificationSystemStatus: () => call(async () => (sysNotify ? sysNotify.status() : NO_SYSTEM)),
    notificationSystemRequest: () => call(async () => (sysNotify ? sysNotify.request() : NO_SYSTEM)),
    notificationSystemSettings: () =>
      call(async () => {
        if (!sysNotify) throw new Error('Mitteilungen des Systems gibt es in dieser Fassung nicht');
        await sysNotify.openSettings();
        return true;
      }),
    // Ziel der angetippten Mitteilung (gehoert sie zum aktiven Profil, gilt sie als gelesen); sonst null
    notificationTakeOpen: () =>
      call(async () => {
        const raw = sysNotify ? await sysNotify.takeTap() : null;
        return raw ? backend.systemNotificationTapped(raw) : null;
      }),
    onNotificationOpen: subscribe(listeners.open),
    // Auf diesem Geraet fortsetzen (Plan P19)
    handoffSessions: () => call(() => backend.handoffSessions()),
    handoffItem: (req) => call(() => backend.handoffItem({ id: String(req?.id ?? ''), timeout: Number(req?.timeout) || undefined })),
    handoffStop: (id) => call(() => backend.handoffStop(String(id ?? '').slice(0, 120))),
    handoffOverview: () => call(() => backend.sessionsOverview()),
    handoffPlaystate: (req) => call(() => backend.handoffPlaystate({ sessionId: String(req?.sessionId ?? '').slice(0, 120), command: String(req?.command ?? '') })),
    discordStatus: () => call(async () => ({ state: 'off', error: '', user: '' })),
    discordTest: unsupported('Discord'),
    cacheInfo: () => call(async () => ({ images: 0, bytes: 0 })),
    clearCache: () => call(async () => true),
    resetSettings: () => call(() => backend.resetSettings()),
    play: (req) =>
      call(async () => {
        if (!req || typeof req.itemId !== 'string' || !GUID.test(req.itemId)) throw new Error('Ungültiger Eintrag');
        const play = window.JCHost?.play; // erst jetzt gelesen: das Gehaeuse darf sich auch nach dem Start der Seite melden
        if (!play) throw new Error('Die Wiedergabe gibt es in dieser Fassung noch nicht');
        if (!backend.client) throw Object.assign(new Error('Nicht angemeldet'), { status: 401 });
        await play(req, playContext());
        return true;
      }),
    // "Abspielen" einer Serie: welche Folge startet (src/shared/season-choice.js); die Huelle holt den Eintrag beim Planen selbst
    seriesTarget: (seriesId) =>
      call(async () => {
        if (typeof seriesId !== 'string' || !GUID.test(seriesId)) throw new Error('Ungültiger Eintrag');
        if (!backend.client) throw Object.assign(new Error('Nicht angemeldet'), { status: 401 });
        const { episode, resume } = await window.JCSeasonChoice.seriesTarget(backend.client, seriesId);
        return { episode: episode ? { Id: episode.Id } : null, resume };
      }),
    // Wie der Server liefern wuerde (Wiedergabe-Tag der Detailseite): nur mit einer Huelle, die abspielt (Android); im Browser null
    playbackOutlook: (req) =>
      call(async () => {
        if (!req || typeof req.itemId !== 'string' || !GUID.test(req.itemId)) throw new Error('Ungültiger Eintrag');
        const outlook = window.JCHost?.outlook;
        if (!outlook || !backend.client) return null;
        return outlook(req, playContext());
      }),
    openExternal: (url) =>
      call(async () => {
        if (typeof url !== 'string' || !/^https?:\/\//i.test(url)) throw new Error('Nur http(s)-Links erlaubt');
        if (window.JCHost?.openExternal) return window.JCHost.openExternal(url);
        window.open(url, '_blank', 'noopener');
        return true;
      }),
    openNotices: unsupported('Lizenzhinweise als Datei'),
    setTitleBar: () => call(async () => false),
    checkUpdate: unsupported('Selbst-Aktualisierung'),
    downloadUpdate: unsupported('Selbst-Aktualisierung'),
    cancelUpdate: unsupported('Selbst-Aktualisierung'),
    installUpdate: unsupported('Selbst-Aktualisierung'),
    onUpdateState: () => () => {},
    onPlayerActive: subscribe(listeners.player),
    onPlayerClosed: subscribe(listeners.closed),
    onNetworkChanged: subscribe(listeners.net)
  };
  document.documentElement.dataset.platform = platform;
})();
