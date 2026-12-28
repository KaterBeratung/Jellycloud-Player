/* Gemeinsames Modul: die "Rueckseite" der Oberflaeche, also alles, was hinter window.jc steckt und nicht an Electron haengt:
   Anmeldung (Passwort, Quick Connect), Jellyfin-Aufrufe, Seerr, Bitratengrenze des Servers, Einstellungen und der Zustand fuer die Oberflaeche.
   Der Hauptprozess (src/main/main.js) und die Web-/Handy-Fassung (src/web/jc-web.js) benutzen DASSELBE Modul, so verhalten sich beide gleich.
   Die Rueckgaben sind die Werte der IPC-Handler (ohne { ok, data }-Huelle); Fehler sind JellyfinError/SeerrError mit status und code.
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCBackend). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports)
    module.exports = factory(require('./jellyfin'), require('./seerr'), require('./quick-connect'), require('./rankings'), require('./notifications'), require('./seerr-state'), require('./handoff'), require('./bitrate'), require('./server-addresses'), require('./app-news'), require('./connection-trouble'), require('./app-language'));
  else root.JCBackend = factory(root.JCJellyfin, root.JCSeerr, root.JCQuickConnect, root.JCRankings, root.JCNotifications, root.JCSeerrState, root.JCHandoff, root.JCBitrate, root.JCServerAddresses, root.JCAppNews, root.JCConnectionTrouble, root.JCAppLanguage);
})(typeof self !== 'undefined' ? self : this, function (Jelly, Seerr, QuickConnect, Rankings, Notifications, SeerrState, Handoff, Bitrate, Addresses, AppNews, Trouble, AppLanguage) {
  'use strict';

  const { JellyfinClient, JellyfinError, notSignedIn, probeServer, CALLABLE_METHODS } = Jelly;
  const { SeerrClient, SeerrError, probeSeerr, loginWithJellyfin } = Seerr;
  const { sameId } = Addresses;
  const say = AppLanguage.text;

  /** Heimnetz und Bitratengrenze des Servers fuer diese Verbindung (Plan P21): zehn Minuten gemerkt, beim Wechsel des Servers oder Kontos verworfen. */
  const LIMITS_TTL_MS = Bitrate.HOME_TTL_MS;

  /**
   * Beginnt work(signal) mit einer Frist: kommt die Antwort rechtzeitig, zaehlt sie sofort; sonst wird abgebrochen (signal) und ein Fehler mit
   * code TIMEOUT geworfen. Es gibt keinen zweiten Versuch. abort: vorher abbrechen.
   * @returns {{run: Promise<any>, abort: () => void}}
   */
  function startWithin(ms, work) {
    const ctrl = new AbortController();
    let timer = null;
    const deadline = new Promise((_, reject) => {
      timer = setTimeout(() => {
        ctrl.abort();
        reject(Object.assign(new Error(say('Zeitüberschreitung', 'Timed out')), { code: 'TIMEOUT', status: 0 }));
      }, ms);
    });
    return { run: Promise.race([work(ctrl.signal), deadline]).finally(() => clearTimeout(timer)), abort: () => ctrl.abort() };
  }
  const withDeadline = (ms, work) => startWithin(ms, work).run;

  /**
   * Stand eines Dienstes nach der Pruefung: connected, unauthorized (die Anmeldung gilt nicht mehr), unreachable (keine Antwort, kein Netz, Frist, ein
   * Zwischenrechner ohne Server dahinter: 502 bis 504 und 520 bis 530, Apple 121.1), failed. Mit 403 verwehrt Jellyfin einem angemeldeten Konto den Zugriff
   * (etwa ausserhalb seiner erlaubten Zeiten), und eine neue Anmeldung hilft nicht. redirected: die Adresse leitet zu einem anderen Rechner um, und dorthin geht
   * die Anmeldung nicht mit (src/main/net-fetch.js); der Dienst ist umgezogen, oder die Anmeldeseite eines Netzes steht davor.
   */
  function serviceState(e) {
    const status = Number(e?.status) || 0;
    if (status === 401) return { state: 'unauthorized' };
    if (Trouble.isRedirect(status)) return { state: 'unreachable', redirected: true, detail: String(e.message ?? '') };
    if (!status || Trouble.isGatewayStatus(status)) return { state: 'unreachable', detail: String(e?.message ?? '') };
    const detail = status === 403 ? say('Der Server lässt dieses Konto gerade nicht zu.', 'The server doesn’t allow this account right now.') : String(e?.message ?? '');
    return { state: 'failed', detail };
  }

  /**
   * Gehoert der Seerr-Benutzer, den Seerr unter der gespeicherten Sitzung meldet, zu dem Jellyfin-Konto, mit dem sich das Profil bei Seerr angemeldet
   * hat (wie die Apple-App, SeerrAccount.accepts)? Gemerkt ist die Kennung seit Version 10 (jellyfinUserId aus /auth/me); fuer Eintraege ohne sie gilt
   * das Jellyfin-Konto des Profils. Ein Seerr-Benutzer ohne Jellyfin-Konto gehoert nie dazu. Ist seine Nummer bei Seerr bekannt (userId, seit 1.2.137), muss
   * auch sie passen: ein neu aufgesetztes Seerr vergibt sie neu, und unter der alten stuenden die Anfragen eines anderen.
   */
  function acceptsSeerrUser(user, account, profileUserId) {
    const mine = String(user?.jellyfinUserId ?? '');
    const expected = String(account?.jellyfinUserId || profileUserId || '');
    return sameId(mine, expected) && (!account?.userId || account.userId === user.id);
  }

  /** Ein Fehler von Seerr mit Code SEERR_AUTH (Anmeldung abgelaufen oder verworfen): die Oberflaeche bietet "Erneut anmelden" an, Jellyfin bleibt angemeldet. */
  const seerrAuthError = (message = say('Seerr-Anmeldung abgelaufen', 'Seerr sign-in expired')) => new SeerrError(message, { code: 'SEERR_AUTH' });
  const seerrMissing = () => new SeerrError(say('Seerr ist nicht verbunden', 'Seerr isn’t connected'));
  const signInFirst = () => new SeerrError(say('Zuerst bei Jellyfin anmelden', 'Sign in to Jellyfin first'));
  const profileSwitched = () => say('Das Profil wurde inzwischen gewechselt', 'The profile has changed in the meantime');
  const signInCanceled = () => new JellyfinError(say('Die Anmeldung wurde abgebrochen', 'Sign-in was canceled'), { code: 'CANCELED' });
  const profileMissing = () => new JellyfinError(say('Dieses Profil gibt es nicht mehr', 'This profile no longer exists'), { status: 404, code: 'NO_PROFILE' });

  /**
   * @param {object} deps
   * @param {import('./config-core').ConfigCore} deps.config Konfiguration (Server, Einstellungen, Seerr)
   * @param {typeof fetch} deps.fetch Abruffunktion (Hauptprozess: net.fetch, Handy: native HTTP-Schicht, Browser: fetch)
   * @param {() => string} deps.appVersion Version der App (fuer die Anmeldung beim Server und den Zustand)
   * @param {() => string} deps.locale Sprache des Systems ("de-DE" ...)
   * @param {string} [deps.deviceName] Geraetename fuer den Server (sonst der Rechnername bzw. "Web")
   * @param {string} [deps.clientName] Name der App mit Plattform ("Jellycloud Windows"), wie die Apple-App seit Build 110 ("Jellycloud macOS"): andere
   *   Geraete erkennen daran die Art des Geraets (handoff.js deviceKind), auch wenn es "Wohnzimmer" heisst; ohne: "Jellycloud"
   * @param {() => object} [deps.extraState] weitere Felder fuer den Zustand der Oberflaeche (mpv, Updates, Plattform ...)
   * @param {(patch: object, settings: object) => void} [deps.onSettings] nach jeder Aenderung der Einstellungen (Autostart, Discord ...)
   * @param {number} [deps.checkTimeoutMs] Frist einer Pruefung je Adresse (nur in Tests kuerzer)
   * @param {number} [deps.lateAnswerMs] so lange zaehlt eine spaete Antwort der ersten Adresse (nur in Tests kuerzer)
   * @param {{read(name:string):string|null, write(name:string, text:string):void, remove(name:string):void, names():string[]}} [deps.notifyIo] Ablage der
   *   Mitteilungen je Profil und Seerr-Server (Windows: Dateien im Datenordner; Web und Handy: Schluessel im Speicher); ohne: nur im Speicher
   * @param {{read():string|null, write(text:string):void, remove():void}} [deps.rankingsIo] Ablage der zuletzt geladenen Top 10 (ein Platz, src/shared/
   *   rankings.js createStore): nach dem Start stehen die Reihen damit sofort da; ohne: nur im Speicher
   * @param {(summary: {active:boolean, enabled:boolean, unread:number, notice:number}) => void} [deps.onNotifications] nach jeder Aenderung der Mitteilungen
   * @param {{show(list:object[]):void, withdraw(ids:string[]):void, withdrawProfile(key:string):void}} [deps.systemNotify] Mitteilungen des Systems (Plan P18):
   *   zeigt fertige Mitteilungen (src/shared/notifications.js systemNotificationOf) und nimmt sie zurueck; ohne: keine
   * @param {() => {signature?: string, viaLocalInterface?: boolean|null}} [deps.connection] Netz des Geraets fuer die Heimnetz-Pruefung (Plan P21): signature
   *   aendert sich, wenn das Netz wechselt (dann gilt nichts Gemerktes mehr), viaLocalInterface false = Mobilfunk; ohne: unbekannt
   * @param {(host: string) => Promise<string[]>} [deps.resolveHost] DNS des Geraets fuer die Heimnetz-Pruefung: die Adressen eines Namens (Windows: Node,
   *   Android: InetAddress); ein Name mit privater Adresse gilt wie eine private Adresse (".int", Split-DNS); ohne: nur der Name zaehlt (Browser)
   * @param {() => boolean} [deps.isPlaying] laeuft gerade eine Wiedergabe? Dann wechselt keine Adresse (der Stream haengt an der, mit der er begann)
   * @param {(line: string) => void} [deps.log] Verbindungsprotokoll (Apple 115.9, Windows: src/main/connection-log.js): jeder Versuch der Adresspruefung mit
   *   Grund und jeder Wechsel zwischen den beiden Adressen eines Profils, nie Zugangsdaten; ohne: nichts
   * @param {(client: object|null) => void} [deps.onClient] nach jedem Wechsel der Verbindung (Anmeldung, anderes Profil, andere Adresse, Abmeldung): die
   *   Live-Aktualisierung (Windows: src/main/main.js) verbindet sich neu
   * @param {(client: object) => Promise<void>|void} [deps.onLeaving] bevor sich ein Profil am Server abmeldet: was noch an seinem Zugang haengt, endet hier (die
   *   Uebertragung auf einen Fernseher); die Abmeldung wartet darauf
   */
  function createBackend({ config, fetch, appVersion, locale, deviceName, clientName, extraState = () => ({}), onSettings = () => {}, checkTimeoutMs = Addresses.CHECK_MS, lateAnswerMs = Addresses.LATE_MS, notifyIo = null, rankingsIo = null, onNotifications = () => {}, systemNotify = null, connection = () => ({}), resolveHost = null, isPlaying = () => false, log = null, onClient = () => {}, onLeaving = () => {} }) {
    /** Eine Zeile ins Verbindungsprotokoll; ein Fehler dort aendert an der Verbindung nichts. */
    const note = (line) => {
      try {
        log?.(line);
      } catch {
        /* Protokoll ist Beiwerk */
      }
    };
    /** Eine Adresse fuer das Protokoll: ohne Zugangsdaten, Abfrage und Anker (src/shared/jellyfin.js tracedUrl). */
    const traced = (url) => Jelly.tracedUrl(url);
    /** @type {InstanceType<typeof JellyfinClient>|null} */
    let client = null;
    /** Die Verbindung des aktiven Profils wechselt; onClient erfaehrt es (ein Fehler dort aendert an der Verbindung nichts). */
    const useClient = (c) => {
      if (client === c) return;
      client = c;
      try {
        onClient(c);
      } catch {
        /* Beiwerk */
      }
    };
    /**
     * Meldet das Profil s (config.getServer), verbunden ueber c, am Server ab (onLeaving). Leitet dessen Adresse zu einem anderen Rechner um, geht die Abmeldung
     * nicht mit (src/main/net-fetch.js): antwortet dort derselbe Server, noch einmal am Ziel, sonst gaelte das Token weiter, und niemand kennte es mehr.
     */
    const signOut = async (c, s) => {
      try {
        await onLeaving(c);
      } catch {
        /* abgemeldet wird trotzdem */
      }
      const e = await c.logout();
      const there = Trouble.isRedirect(e?.status) ? await probe(c.baseUrl).catch(() => null) : null;
      if (sameId(there?.id, s?.serverId)) await clientFor(s, there.url).logout();
    };
    /** @type {InstanceType<typeof SeerrClient>|null} Seerr des aktiven Profils, nur mit gueltiger Sitzung */
    let seerr = null;
    let seerrAccount = null; // eingerichtetes Seerr des aktiven Profils { url, userName, jellyfinUserId, userId, alternateUrl } (auch ohne Sitzung), sonst null
    let seerrUser = null; // der angemeldete Seerr-Benutzer mit Rechten aus der letzten Pruefung (/auth/me); nur im Speicher
    let seerrEpoch = 0; // zaehlt jeden Wechsel der Seerr-Sitzung (Profil, Verbinden, Trennen): aeltere Pruefungen und Abfragen verfallen
    let seerrCuts = 0; // zaehlt "Trennen": eine Anmeldung, die davor begann, gilt danach nicht mehr
    let seerrCheckRun = null; // laufende Pruefung von Seerr { epoch, attach, run } (Verbindungspruefung und Einstellungen teilen sie)
    const foreignDropped = new Set(); // Profile, deren Sitzung als fremde verworfen wurde: der Grund bleibt bis zur neuen Anmeldung sichtbar
    let limits = null;
    let limitsAt = 0;
    let limitsRun = null;
    let limitsNet = ''; // Netz, in dem `limits` entstand
    let lastLimit = null; // zuletzt gelesene Grenze des Servers (bit/s, null = keine): gilt weiter, wenn das Lesen scheitert
    const homeProbe = Bitrate.createNetworkMemo(); // antwortet die Heimadresse des Servers? je Netz zehn Minuten
    let check = null; // laufende Verbindungspruefung { client, attach, run }: ein zweiter Anlass waehrenddessen bekommt dieselbe (keine Doppelanfragen)
    const open = new Map(); // offene Anfragen an die erste Adresse, je Profil (seine Kennung) und fuer Seerr ('seerr') hoechstens eine { asked, at, run, abort }
    const doubted = new WeakSet(); // Verbindungen, unter deren Adresse zuletzt etwas anderes antwortete als der Server des Profils: er weist sich zuerst aus
    const located = new WeakSet(); // Verbindungen (Jellyfin und Seerr), deren Adresse schon gefragt ist, ob sie umleitet: je Verbindung einmal
    const atFirst = new WeakSet(); // Verbindungen am Ziel der ersten Adresse, das nicht an deren Stelle treten durfte (followRedirect): sie stehen schon dort
    let signIns = 0; // zaehlt Anmeldungen und ihr Abbrechen: wer nicht mehr die juengste ist, meldet niemanden mehr an
    let idsLearned = false; // fehlende Kennungen der Server sind in dieser Sitzung schon erfragt (learnServerIds)
    const callable = new Set(CALLABLE_METHODS);
    // Mitteilungen je Profil und Seerr-Server (src/shared/notifications.js); die Namen der Ablage sind Pruefsummen, keine Adressen
    const hash = (t) => config.env.hashId(t);
    // Top 10: Rangfolge je Server, Profil, Seerr und Zeitraum fuer 30 min (src/shared/rankings.js); die zuletzt geladene liegt auch in der Ablage
    const rankings = Rankings.createStore({ io: rankingsIo, hash });
    /** Ein Aufruf an die Mitteilungen des Systems der Huelle: ein Fehler dort aendert an den Mitteilungen der App nichts. */
    const toSystem = (fn) => {
      if (!systemNotify) return;
      try {
        Promise.resolve(fn(systemNotify)).catch(() => {});
      } catch {
        /* Huelle ohne diese Faehigkeit */
      }
    };
    /** Sprache der App (Einstellung), bei "automatisch" die des Systems: fuer Meldungen, Mitteilungen des Systems und die Texte von Seerr. */
    const appLocale = () => {
      const l = config.data.settings?.language;
      return l && l !== 'auto' ? l : locale();
    };
    AppLanguage.set(appLocale());
    const notices = Notifications.createCenter({
      io: notifyIo ?? Notifications.memoryIo(),
      hash,
      onChange: (s) => onNotifications(s),
      onDeliver: (items, profile) => toSystem((sys) => sys.show(items.map((n) => Notifications.systemNotificationOf(n, { profile, hash, lang: appLocale() })))),
      onWithdraw: (ids, profile) => toSystem((sys) => (ids ? sys.withdraw(ids.map((id) => Notifications.systemId(id, profile, hash))) : sys.withdrawProfile(Notifications.profileKey(profile, hash)))),
      // Neuerungen der App (N4, Apple 115.10): faellig bis zu dieser Version; nicht lesbar (Web-Fassung "web"): der Speicher bleibt unberuehrt
      newsBuild: () => AppNews.versionCode(appVersion())
    });
    // Erster Start einer Version mit Neuerungen: die schon gespeicherten Profile kommen von einer aelteren Version und bekommen die Neuerungen; jedes
    // spaeter angemeldete Profil ist neu (Apple: AppModel, einmal je Geraet). Ohne das Merkmal (aeltere Ablage) einmal hier.
    if (!config.newsPrepared) {
      notices.prepareNews(config.data.servers.map((s) => s.id));
      config.markNewsPrepared?.();
    }

    /** Schluessel der Top 10 fuer das aktive Profil; null ohne Jellyfin-Anmeldung oder ohne Seerr mit Sitzung (dann keine Quelle, keine Anfrage). */
    // Server und Seerr werden ueber ihre erste Adresse benannt: ein Wechsel auf die zweite (derselbe Dienst) behaelt die Rangfolge
    const rankingKey = (window) => (client && seerr ? Rankings.cacheKey({ server: primaryUrl() || client.baseUrl, user: client.userId ?? '', seerrAddress: seerrAccount?.url || seerr.baseUrl, window }) : null);
    /** Erste Adresse des aktiven Profils (ohne Entschluesseln des Tokens). */
    const primaryUrl = () => config.data.servers.find((x) => x.id === config.data.activeServerId)?.url ?? '';
    /** Das aktive Profil, fuer das jetzt etwas laenger dauert. Die Rueckgabe nennt danach beides: wie es am Anfang hiess und wie jetzt (es kann inzwischen umgezogen sein). */
    const asking = () => {
      const profileId = config.data.activeServerId;
      const entry = config.data.servers.find((x) => x.id === profileId);
      return () => ({ profileId, named: entry?.id ?? profileId });
    };

    const newClient = (o) => new JellyfinClient({ clientVersion: appVersion(), ...(deviceName ? { deviceName } : {}), ...(clientName ? { clientName } : {}), fetch, ...o });

    /** Mit welcher Adresse die Verbindung eines Profils (oder seines Seerr) beginnt: der zuletzt erreichbaren seiner beiden (src/shared/server-addresses.js). */
    const startUrl = (s) => Addresses.start(s.url, s.alternateUrl, s.lastUrl);
    /** Die Verbindung eines gemerkten Profils (config.getServer), mit seiner Anmeldung und der Geraetekennung, unter der sie geschah. */
    const clientFor = (s, baseUrl = startUrl(s)) => newClient({ baseUrl, token: s.token, userId: s.userId, deviceId: s.deviceId });

    // ---------- Eine Adresse fragen ----------
    /** Wartet auf die offene Anfrage; loest eine neue sie ab, auf deren Antwort. Verbraucht ist sie erst mit take. */
    async function answered(key) {
      const mine = open.get(key);
      try {
        return { mine, answer: await mine.run };
      } catch (e) {
        if (open.get(key) === mine) open.delete(key);
        if (open.has(key)) return answered(key);
        throw e;
      }
    }
    const take = (key, { mine, answer }) => {
      if (open.get(key) === mine) open.delete(key);
      return answer;
    };
    function dropOpen(key) {
      open.get(key)?.abort();
      open.delete(key);
    }

    /**
     * Fragt eine Adresse (work) und wartet eine Frist lang auf sie; danach heisst es "keine Antwort" (TIMEOUT). Nur an die ERSTE Adresse eines Profils laeuft die
     * Anfrage dann weiter: ein Server, der erst aufwacht oder immer langsam ist, antwortete sonst nie (lateAnswer). Offen ist je Dienst und Profil
     * hoechstens eine.
     * @param {string|null} key die erste Adresse: wessen Anfrage es ist (open); null: jede andere, dann endet die Anfrage mit der Frist
     * @param {string} asked Adresse und Anmeldung, mit der gefragt wird
     * @param {boolean} attach haengt sich an eine offene Anfrage (der Takt, ein Fehler). Jeder andere Anlass fragt neu und loest sie ab: sie kann noch an einem
     *   Netz haengen, das es nicht mehr gibt
     */
    async function askAddress(key, asked, attach, work) {
      if (!key) return withDeadline(checkTimeoutMs, work);
      const old = open.get(key);
      if (!attach || old?.asked !== asked) {
        const mine = { asked, at: Date.now(), ...startWithin(lateAnswerMs, work) };
        open.set(key, mine);
        old?.abort();
      }
      return take(key, await withDeadline(checkTimeoutMs, () => answered(key)));
    }

    /**
     * Die spaete Antwort der ersten Adresse (askAddress); null: keine offen, oder sie scheiterte. Es zaehlt nur eine, die gelingt: ist an einem Server, der immer
     * laenger als die Frist braucht, die Anmeldung abgelaufen, heisst er weiter "nicht erreichbar", bis er einmal rechtzeitig antwortet.
     */
    async function lateAnswer(key) {
      const mine = open.get(key);
      if (!mine || Date.now() - mine.at > lateAnswerMs) return null;
      return answered(key).then((r) => take(key, r), () => null);
    }

    const playing = () => {
      try {
        return isPlaying() === true;
      } catch {
        return false;
      }
    };

    /** Verbindung fuer ein bestimmtes Profil (aktiv oder nicht), ohne das aktive zu wechseln; ohne gueltige Anmeldung 401. */
    function profileClient(id) {
      const s = config.getServer(id);
      if (!s) throw profileMissing();
      if (!s.token) throw notSignedIn();
      return client && s.id === config.data.activeServerId ? client : clientFor(s);
    }

    // ---------- Seerr ----------
    const seerrClient = (url, cookie) => new SeerrClient({ baseUrl: url, cookie, fetch, language: appLocale });

    /**
     * Seerr des aktiven Profils (seit Version 10 je Profil, nur mit der Sitzung des Jellyfin-Kontos). Jeder Aufbau verwirft Sitzung, Rechte und laufende
     * Pruefungen des vorigen Stands (wie die Apple-App beim Profilwechsel); ohne gueltige Sitzung bleibt Seerr eingerichtet, aber ohne Client.
     */
    function buildSeerr() {
      const s = config.getSeerr();
      seerrEpoch++;
      seerrUser = null;
      seerrCheckRun = null;
      dropOpen('seerr');
      rankings.reset(); // die Top 10 des vorigen Profils oder Seerr gelten nicht mehr
      seerrAccount = s ? { url: s.url, userName: s.userName, jellyfinUserId: s.jellyfinUserId, userId: s.userId, alternateUrl: s.alternateUrl || '' } : null;
      // Mit zweiter Adresse beginnt die Verbindung unter der, die zuletzt antwortete
      seerr = s?.secret ? seerrClient(startUrl(s), s.secret) : null;
      // Mitteilungen gelten je Profil und Seerr-Server; dasselbe bleibt beim erneuten Anmelden bestehen, ein anderes Seerr beginnt still. Die Neuerungen
      // der App gehoeren dem Profil, auch ohne Seerr (N4)
      const owner = config.data.activeServerId;
      notices.activate(owner ? { profile: owner, seerr: seerrAccount ? seerrAccount.url : null } : null);
      return !!seerr;
    }

    /**
     * Was sich die Rueckseite von einem Konto bei Seerr gemerkt hat, geht in einem Schritt: seine Mitteilungen an dieser Adresse (mit ihnen "Neu verfügbar" und
     * ein laufender Abgleich; ihre Einstellungen bleiben beim Profil) und die Top 10. Die Oberflaeche leert das ihre (connection.js forgetSeerr).
     */
    function forgetSeerrAccount(profile, address) {
      notices.forget(profile, address);
      rankings.forget();
    }

    /**
     * Gleicht die Mitteilungen des aktiven Profils ab (Anlaesse: bestaetigte Verbindung, Reiter Anfragen, Uebersicht, Takt der offenen App, eigene Aktion).
     * Ohne Seerr-Sitzung nichts; ohne bekannten Benutzer erst die Pruefung. Scheitert nie.
     */
    async function syncNotices({ force = false, own = null } = {}) {
      const s = seerr;
      if (!s || !notices.active || !notices.preferences.enabled) return [];
      if (!seerrUser) {
        const r = await checkSeerr(true).catch(() => null);
        if (r?.state !== 'connected' || s !== seerr) return [];
      }
      return notices.sync({ seerr: s, user: seerrUser, force, own });
    }
    // offered: die einmalige Frage "Mitteilungen aktivieren?" nach dem Verbinden von Seerr ist auf diesem Geraet schon gestellt (ConfigCore.noticesOffered)
    const noticesState = () => ({ ...notices.list(), manages: !!seerrUser && SeerrState.canViewAllRequests(seerrUser.permissions), offered: config.noticesOffered === true });

    // ---------- Auf diesem Geraet fortsetzen (Plan P19) ----------
    // Die Sitzungen der letzten Abfrage, die dem eigenen Konto gehoeren und nicht dieses Geraet sind: nur sie darf die Oberflaeche anhalten lassen
    let handoffOwn = { client: null, ids: new Set() };
    let controlOwn = { client: null, ids: new Set() }; // Angebote der letzten Uebersicht: nur sie nimmt die Fernbedienung an (handoffPlaystate)
    const requireClient = () => {
      if (!client) throw notSignedIn();
      return client;
    };

    function requireSeerr() {
      if (seerr) return seerr;
      // Eingerichtet, aber ohne Sitzung (verworfen oder nicht lesbar): wie eine abgelaufene Anmeldung, nicht wie "nicht verbunden"
      throw seerrAccount ? seerrAuthError() : seerrMissing();
    }

    /**
     * Ein 401 von Seerr (Sitzung abgelaufen) darf nicht wie ein abgelaufenes Jellyfin-Konto aussehen, die Oberflaeche wuerde sonst zur Jellyfin-Anmeldung wechseln.
     * Es kommt als Code SEERR_AUTH an.
     */
    async function seerrCall(fn) {
      try {
        return await fn();
      } catch (e) {
        if (e instanceof SeerrError && e.status === 401) throw seerrAuthError(e.message);
        throw e;
      }
    }

    /**
     * Lesende Abfrage an das Seerr des aktiven Profils. Wechselt waehrenddessen die Sitzung (Profilwechsel, Trennen, neu angemeldet), kommt weder die
     * Antwort noch ihr Fehler an (Code SEERR_STALE): sie gehoeren zum vorigen Profil. Schreibende Aufrufe laufen dagegen mit ihrer Sitzung zu Ende.
     */
    async function seerrRead(fn) {
      const epoch = seerrEpoch;
      const stale = () => new SeerrError(profileSwitched(), { code: 'SEERR_STALE' });
      let r;
      try {
        r = await seerrCall(() => fn(requireSeerr()));
      } catch (e) {
        throw epoch === seerrEpoch ? e : stale();
      }
      if (epoch !== seerrEpoch) throw stale();
      return r;
    }

    /**
     * Meldet die Sitzung eines gemerkten Seerr (config.getSeerr) dort ab, wo es zuletzt antwortete, ohne darauf zu warten oder an Fehlern zu scheitern
     * (Trennen, Abmelden, Entfernen, neue Anmeldung).
     */
    const seerrLogout = (z) => (z?.secret ? seerrClient(startUrl(z), z.secret).logout() : Promise.resolve());

    /**
     * Sucht Seerr fuer eine Anmeldung. Ist es das eingerichtete (die Oberflaeche nennt dann seine erste Adresse), dort, wo es zuletzt antwortete, sonst unter
     * seiner anderen Adresse: von unterwegs antwortet die erste oft nicht, und eine abgelaufene Sitzung liesse sich dort nie erneuern.
     */
    async function probeSignIn(url) {
      const z = config.getSeerr();
      if (!z || !Addresses.same(url, z.url)) return probeSeerr(url, fetch);
      const used = seerr?.baseUrl ?? startUrl(z);
      const other = Addresses.other(used, z.url, z.alternateUrl);
      try {
        return await probeSeerr(used, fetch);
      } catch (e) {
        const found = other && (await probeSeerr(other, fetch).catch(() => null));
        if (!found) throw e;
        return found;
      }
    }

    /**
     * Eine verwaltende Aktion an einer Anfrage oder einem gemeldeten Problem. 403 heisst, dem Konto fehlt das Recht (Code SEERR_DENIED); 404, es gibt sie nicht
     * mehr (SEERR_GONE); 409, sie ist nicht mehr ausstehend (SEERR_CHANGED). Den Satz zum Code hat die Oberflaeche. Nennt Seerr den Grund selbst (Kontingent,
     * keine Staffel uebrig), bleibt dessen Code (seerr.js).
     */
    async function requestManage(fn) {
      try {
        return await seerrCall(fn);
      } catch (e) {
        const code = e instanceof SeerrError && !e.code ? { 403: 'SEERR_DENIED', 404: 'SEERR_GONE', 409: 'SEERR_CHANGED' }[e.status] : null;
        throw code ? Object.assign(e, { code }) : e;
      }
    }

    /**
     * Uebernimmt eine eben erhaltene Seerr-Sitzung fuer das Profil, fuer das sie angelegt wurde (beide Anmeldewege). Gespeichert werden nur die Sitzung
     * und das Jellyfin-Konto, das Seerr dazu nennt (/auth/me); eine Anmeldung ohne Jellyfin-Konto gilt nicht. mustBelongTo: ohne Passwort hat das Profil
     * sich selbst bestaetigt, die Sitzung muss also seinem Jellyfin-Konto gehoeren. Eine vorige Sitzung des Profils wird bei Seerr abgemeldet.
     * cuts: der Stand von seerrCuts, als die Anmeldung begann; inzwischen getrennt, bleibt es getrennt (Code SEERR_STALE).
     * @returns {Promise<object>} der Zustand; otherAccount: es ist ein anderes Konto als bisher, und was vom frueheren gemerkt war, ist vergessen
     */
    async function adoptSeerrSession({ owner, cuts, probed: { url, asked }, cookie, userName, mustBelongTo = null }) {
      const fresh = seerrClient(url, cookie);
      let me;
      try {
        me = await fresh.me();
      } catch (e) {
        fresh.logout();
        throw e;
      }
      if (!me.jellyfinUserId) {
        fresh.logout();
        throw new SeerrError(say('Seerr nennt zu dieser Anmeldung kein Jellyfin-Konto. Melde dich mit einem Jellyfin-Konto an.', 'Seerr doesn’t report a Jellyfin account for this sign-in. Sign in with a Jellyfin account.'));
      }
      if (mustBelongTo !== null && !sameId(me.jellyfinUserId, mustBelongTo)) {
        fresh.logout();
        throw Seerr.qcProblem('foreignAccount');
      }
      // Wurde waehrend der Anmeldung das Profil gewechselt, gehoert die Sitzung keinem: sonst landete sie beim falschen Profil
      if (config.data.activeServerId !== owner) {
        fresh.logout();
        throw new SeerrError(profileSwitched());
      }
      if (cuts !== seerrCuts) {
        fresh.logout();
        throw new SeerrError(say('Seerr wurde inzwischen getrennt', 'Seerr has been disconnected in the meantime'), { code: 'SEERR_STALE' });
      }
      const before = config.getSeerr(owner);
      config.saveSeerr({ url, asked, userName: userName || me.displayName || '', jellyfinUserId: me.jellyfinUserId, userId: me.id, secret: cookie });
      // Ein anderes Konto (die Adresse bleibt): was vom frueheren gemerkt ist, geht, und der erste Abgleich der Mitteilungen beginnt still
      const otherAccount = !!before && !acceptsSeerrUser(me, before, config.getServer(owner)?.userId);
      if (otherAccount) forgetSeerrAccount(owner, before.url);
      else if (before) moveSeerrNotices(before, asked, url);
      if (before && before.secret !== cookie) seerrLogout(before);
      foreignDropped.delete(owner);
      buildSeerr();
      seerrUser = { id: me.id, displayName: me.displayName, permissions: me.permissions };
      return { ...publicState(), otherAccount };
    }

    /** Offene Anfrage an die erste Adresse des Seerr (askAddress); jede andere Adresse hat keine. */
    const seerrKey = (url) => (Addresses.same(url, seerrAccount.url) ? 'seerr' : null);

    /** Seerr meldete unter der Adresse von s das Konto me: gehoert es zum Profil, gelten Nummer, Rechte und Adresse, sonst geht die Sitzung. */
    function tookSeerr(s, me) {
      if (!ownsSeerr(me)) {
        s.logout();
        foreignDropped.add(config.data.activeServerId);
        config.dropSeerrSession();
        forgetSeerrAccount(config.data.activeServerId, seerrAccount.url);
        buildSeerr();
        return { state: 'unauthorized', reason: 'foreign' };
      }
      if (!seerrAccount.userId) {
        // Eintrag aus einer aelteren Version: ab jetzt ist die Nummer des Kontos bekannt
        config.learnSeerrUser(me.id);
        seerrAccount = { ...seerrAccount, userId: me.id };
      }
      seerrUser = { id: me.id, displayName: me.displayName, permissions: me.permissions };
      if (s === seerr) config.setSeerrLast(config.data.activeServerId, s.baseUrl);
      return { state: 'connected', user: { ...seerrUser } };
    }

    /**
     * Prueft das Seerr des aktiven Profils: /status (erreichbar?) und /auth/me (Sitzung gueltig, welches Konto, welche Rechte?) unter EINER Frist je Adresse.
     * Meldet Seerr ein anderes Konto als das, mit dem sich das Profil angemeldet hat (fremde Sitzung), wird die Sitzung bei Seerr abgemeldet und verworfen,
     * mit allem, was von Seerr gemerkt war; Adresse und Konto bleiben fuer "Erneut anmelden". Netzfehler und eine abgelaufene Anmeldung loeschen nichts.
     * @param {boolean} [attach] haengt sich an eine offene Anfrage (askAddress)
     * @returns {Promise<{state:'none'|'connected'|'unauthorized'|'unreachable'|'failed', detail?:string, reason?:string, user?:object, switched?:'redirect'|'failover', address?:string}>}
     *   switched: Seerr antwortet jetzt unter einer anderen Adresse (`address`); 'redirect' heisst, sie steht an der Stelle der alten. reason 'moved': die Adresse
     *   fuehrt zu einem Seerr auf einem anderen Rechner (detail), und dorthin geht die Sitzung nicht mit
     */
    function checkSeerr(attach = false) {
      const epoch = seerrEpoch;
      if (seerrCheckRun?.epoch === epoch && (attach || !seerrCheckRun.attach)) return seerrCheckRun.run;
      const account = seerrAccount;
      const owner = config.data.activeServerId;
      /** Eine Pruefung unter der Adresse von s; stale: inzwischen eine andere Sitzung (deren Stand zaehlt). */
      const pass = async (s) => {
        const o = { timeout: lateAnswerMs };
        const answer = await askAddress(seerrKey(s.baseUrl), `${s.baseUrl}|${s.cookie}`, attach, async (signal) => {
          await seerrClient(s.baseUrl).request('GET', '/status', { signal, ...o }); // ohne die Sitzung: noch steht nicht fest, wer dort antwortet
          return { url: s.baseUrl, me: await s.me({ signal, ...o }) };
        }).catch(serviceState);
        if (epoch !== seerrEpoch) return { stale: true };
        return answer.me ? tookSeerr(s, answer.me) : answer;
      };
      const examine = async () => {
        const s = seerr;
        const first = await pass(s);
        if (first.stale) return checkSeerr(attach);
        const why = first.reason ? null : { unreachable: 'silent', unauthorized: 'refused' }[first.state];
        if (!why) return first;
        // Sie leitet um, oder sie lehnte ab, vielleicht deshalb: dann ihr Ziel. Sonst die zweite: antwortet die benutzte nicht oder lehnt sie die Sitzung ab,
        // prueft ein zweiter Durchgang unter der anderen Anmeldung und Rechte
        const lead = first.redirected || why === 'refused' ? await followSeerrRedirect(true) : null;
        const address = lead?.replaced ? seerr.baseUrl : seerr === s && (await tryOtherSeerr(why, { leads: !!lead, attach }));
        if (!address) return epoch === seerrEpoch && seerr !== s ? examine() : elsewhere(lead) ?? first; // inzwischen still zurueck an der ersten: deren Stand zaehlt
        const second = await pass(seerr);
        if (second.stale) return checkSeerr(attach);
        const there = second.redirected ? elsewhere(await followSeerrRedirect(true)) : null;
        return { ...(there ?? second), switched: lead?.replaced ? 'redirect' : 'failover', address };
      };
      const elsewhere = (lead) => (lead && !lead.replaced ? { state: 'unauthorized', reason: 'moved', detail: lead.url } : null);
      const run = (async () => {
        if (!account) return { state: 'none' };
        if (!seerr) return { state: 'unauthorized', reason: foreignDropped.has(owner) ? 'foreign' : 'noSession' };
        return examine();
      })();
      const mine = { epoch, attach, run };
      seerrCheckRun = mine;
      run
        .finally(() => {
          if (seerrCheckRun === mine) seerrCheckRun = null;
        })
        .catch(() => {}); // der Fehler geht an den Aufrufer, nicht noch einmal ins Leere
      return run;
    }

    /** Gehoert der Benutzer, den Seerr meldet, zum aktiven Profil? */
    const ownsSeerr = (me) => acceptsSeerrUser(me, seerrAccount, config.data.servers.find((x) => x.id === config.data.activeServerId)?.userId);

    /**
     * Wie tryOtherAddress fuer Jellyfin (Apple-App, adoptReachableSeerrAddress), nur mit zweiter Adresse. Die Sitzung geht erst an eine Adresse, nachdem dort
     * ein Seerr geantwortet hat (/status ohne Sitzung), und gilt nur, wenn Seerr dort das Konto des Profils meldet. Nimmt es sie nach einem Ausfall nicht mehr
     * an, gilt der Wechsel trotzdem: angemeldet wird dort, wo Seerr antwortet. Leitet die andere um, gilt gleich ihr Ziel (followSeerrRedirect); fuehrt sie zu
     * einem anderen Rechner, nach einem Ausfall sie selbst (dort meldet man sich neu an), sonst bleibt es bei der benutzten.
     * @param {'silent'|'refused'|'return'} why die benutzte antwortet nicht oder lehnt die Sitzung ab (dort kann inzwischen ein anderes Seerr stehen), oder die erste
     *   hat Vorrang
     * @param {object} [o]
     * @param {boolean} [o.leads] die benutzte fuehrt selbst zu einem anderen Rechner. Tut es die andere auch, bleibt es bei der benutzten: sonst wechselte jede
     *   Pruefung hin und her
     * @param {boolean} [o.attach] haengt sich an eine offene Anfrage (askAddress)
     * @param {{url:string, me:object}} [o.late] die andere hat schon geantwortet (lateAnswer)
     * @returns {Promise<string|null>} die Adresse, ueber die die Verbindung jetzt laeuft; null: nichts gewechselt
     */
    async function tryOtherSeerr(why, { leads = false, attach = false, late = null } = {}) {
      const epoch = seerrEpoch;
      const current = seerr;
      const other = current && Addresses.other(current.baseUrl, seerrAccount.url, seerrAccount.alternateUrl);
      if (!other) return null;
      const there =
        late ??
        (await askAddress(seerrKey(other), `${other}|${current.cookie}`, attach, async (signal) => {
          const { url } = await probeSeerr(other, fetch, signal, lateAnswerMs);
          if (!Addresses.sameHost(other, url)) return { url: other, leads: true };
          try {
            return { url, me: await seerrClient(url, current.cookie).me({ signal, timeout: lateAnswerMs }) };
          } catch (e) {
            if (e.status !== 401) throw e;
            return { url };
          }
        }).catch(() => null)); // dort antwortet kein Seerr: es bleibt bei der bisherigen Adresse
      if (!there || epoch !== seerrEpoch || seerr !== current) return null;
      if (!(there.me ? ownsSeerr(there.me) : why === 'silent' && !(there.leads && leads))) return null;
      seerr = seerrClient(there.url, current.cookie);
      located.add(seerr);
      // Wer jetzt nach den Top 10 fragt, soll nicht auf die Frage warten, die noch an der vorigen Adresse haengt
      if (why !== 'return') rankings.reset();
      config.setSeerrLast(config.data.activeServerId, other);
      const reason = { silent: 'die bisherige antwortet nicht', refused: 'die bisherige lehnt die Sitzung ab', return: 'Adresse des Profils wieder erreichbar' }[why];
      note(`Seerr: Adresse gewechselt auf ${traced(other)} (${reason})`);
      if (!Addresses.same(there.url, other)) replaceSeerrAddress(other, there.url);
      return seerr.baseUrl;
    }

    /** Leitet die erste Adresse eines gemerkten Seerr (config.getSeerr) um, zieht der Bestand der Mitteilungen mit: er liegt unter ihr. */
    function moveSeerrNotices(saved, asked, found) {
      const { url } = Addresses.redirected(saved, asked, found);
      if (url !== saved.url) notices.moveSeerr(config.data.activeServerId, saved.url, url);
    }

    /** Die Adresse asked des Seerr vom aktiven Profil leitet auf found um: das Ziel tritt ueberall an ihre Stelle. */
    function replaceSeerrAddress(asked, found) {
      const saved = config.getSeerr();
      config.redirectSeerr(asked, found);
      moveSeerrNotices(saved, asked, found);
      seerrAccount = { ...seerrAccount, ...Addresses.redirected(seerrAccount, asked, found) };
      note(`Seerr: Adresse ersetzt durch ${traced(found)} (die bisherige leitet dorthin um)`);
    }

    /**
     * Wie followRedirect fuer Jellyfin: leitet die benutzte Adresse von Seerr um, tritt das Ziel an ihre Stelle, wenn dort dieselbe Sitzung gilt.
     * refused: dort wurde die Sitzung eben abgelehnt, oder keine Anfrage folgte der Umleitung. Abgelehnt wird sie auch, wenn derselbe Rechner auf https umleitet, denn
     * Chromium nimmt die Kopfzeile Cookie nicht mit ans Ziel; bis 1.2.128 hiess es dann "Seerr-Anmeldung abgelaufen". Der Server kann umgestellt haben, nachdem
     * diese Verbindung gefragt war: dann noch einmal.
     * Zu einem anderen Rechner geht die Sitzung nicht (Addresses.sameHost): welches Seerr dort antwortet, zeigte erst sie selbst, und wem es gehoert, der haette sie
     * dann. Dort meldet man sich neu an.
     * @returns {Promise<{url: string, replaced: boolean}|null>} das Seerr, zu dem die Adresse fuehrt, und ob es jetzt an ihrer Stelle steht; null: es bleibt, wie es war
     */
    async function followSeerrRedirect(refused = false) {
      const epoch = seerrEpoch;
      const s = seerr;
      if (!s || (located.has(s) && !refused)) return null;
      const found = await withDeadline(checkTimeoutMs, (signal) => probeSeerr(s.baseUrl, fetch, signal)).catch(() => null);
      if (!found || epoch !== seerrEpoch || seerr !== s) return null;
      located.add(s);
      if (Addresses.same(found.url, s.baseUrl)) return null;
      if (!Addresses.sameHost(s.baseUrl, found.url)) return { url: found.url, replaced: false };
      const next = seerrClient(found.url, s.cookie);
      const me = await withDeadline(checkTimeoutMs, (signal) => next.me({ signal })).catch(() => null);
      if (!me || epoch !== seerrEpoch || seerr !== s || !ownsSeerr(me)) return null;
      replaceSeerrAddress(s.baseUrl, found.url);
      seerr = next;
      located.add(next);
      return { url: found.url, replaced: true };
    }

    /** Das Stille nach der Pruefung (settleConnection), fuer Seerr. */
    async function settleSeerr() {
      const epoch = seerrEpoch;
      const who = asking();
      if (!seerr) return null;
      const back = !Addresses.same(seerr.baseUrl, seerrAccount.url) && (await tryOtherSeerr('return'));
      const lead = await followSeerrRedirect();
      if ((!back && !lead?.replaced) || epoch !== seerrEpoch) return null;
      return { ...who(), switched: back ? 'return' : 'redirect', state: publicState() };
    }

    /** Antwortet die erste Adresse von Seerr doch noch (settleConnection, late)? Ein Konto, das nicht zum Profil gehoert, zaehlt hier nicht. */
    async function lateSeerr() {
      const who = asking();
      const late = await lateAnswer('seerr');
      if (!late?.me || !seerr || !ownsSeerr(late.me)) return null;
      const back = !Addresses.same(seerr.baseUrl, seerrAccount.url);
      if (back && !(await tryOtherSeerr('return', { late }))) return null;
      return { ...who(), seerr: tookSeerr(seerr, late.me), ...(back ? { switched: 'return', state: publicState() } : {}) };
    }

    // ---------- Heimnetz und Bitratengrenze (Plan P21) ----------
    const netNow = () => {
      try {
        const c = connection() ?? {};
        return { signature: String(c.signature ?? ''), viaLocalInterface: typeof c.viaLocalInterface === 'boolean' ? c.viaLocalInterface : null };
      } catch {
        return { signature: '', viaLocalInterface: null };
      }
    };

    /**
     * Heimnetz oder Internet und die Grenze des Servers (JellyfinClient.getStreamingLimits). Gemerkt zehn Minuten, solange das Netz dasselbe ist und
     * das Ergebnis feststand; der Start der Wiedergabe nimmt diesen Stand (wie Apple und Android; bis 1.2.110 fragte er jedes Mal neu und wartete darauf).
     * force ("Pruefen") fragt neu, die Probe der Heimadresse bleibt je Netz gemerkt. Scheitert das Lesen der Grenze, gilt die zuletzt gelesene weiter
     * (limitStale), ohne jede fruehere Antwort keine.
     */
    function refreshLimits(force = false) {
      if (!client) return Promise.resolve(null);
      const net = netNow();
      if (limitsRun && limitsRun.net === net.signature) return limitsRun.p;
      if (!force && limits && limits.settled && limitsNet === net.signature && Date.now() - limitsAt < LIMITS_TTL_MS) return Promise.resolve(limits);
      const mine = client;
      const p = mine
        .getStreamingLimits({ viaLocalInterface: net.viaLocalInterface, probeHome: (run) => homeProbe.get(net.signature, run), resolveHost })
        .then((l) => {
          if (client !== mine) return l;
          const out = { ...l };
          if (!out.home) {
            if (out.limitRead === undefined) {
              out.limitBps = lastLimit ?? 0;
              out.limitStale = true;
            } else lastLimit = out.limitRead;
          }
          delete out.limitRead;
          limits = out;
          limitsAt = Date.now();
          limitsNet = net.signature;
          return out;
        })
        .catch(() => limits)
        .finally(() => {
          if (limitsRun?.p === p) limitsRun = null;
        });
      limitsRun = { net: net.signature, p };
      return p;
    }

    function resetLimits() {
      limits = null;
      limitsAt = 0;
      limitsRun = null;
      lastLimit = null;
      homeProbe.reset();
    }

    // ---------- Server und Konto ----------
    function activateServer(id) {
      const server = config.getServer(id);
      // Mit zweiter Adresse beginnt die Verbindung unter der, die zuletzt antwortete (die Pruefung danach wechselt, wenn noetig)
      useClient(server?.token ? clientFor(server) : null);
      resetLimits();
      if (client) refreshLimits().catch(() => {});
      buildSeerr(); // jedes Profil hat sein eigenes Seerr
      return !!client;
    }

    /** Dasselbe Profil laeuft ueber eine andere Adresse weiter: Heimnetz und Grenze haengen an ihr und werden neu bestimmt. */
    function moveClient(c) {
      useClient(c);
      resetLimits();
      refreshLimits().catch(() => {});
      c.postCapabilities();
    }

    /** Neue erste Adresse eines Profils, dessen Server dort antwortete: seine Kennung haengt an ihr, Mitteilungen und Seerr ziehen mit. Gibt die neue Kennung zurueck. */
    function moveProfile(id, probed) {
      const next = config.moveProfile(id, { url: probed.url, name: probed.name, serverId: probed.id });
      notices.move(id, next);
      if (foreignDropped.delete(id)) foreignDropped.add(next);
      return next;
    }

    /** Eine gemerkte Adresse des Profils (probed.asked) leitet auf probed.url um: das Ziel tritt an ihre Stelle. Gibt die (womoeglich neue) Kennung zurueck. */
    function replaceAddress(id, probed) {
      const s = config.getServer(id);
      const { url, alternateUrl } = Addresses.redirected(s, probed.asked, probed.url);
      const next = url === s.url ? id : moveProfile(id, { ...probed, url });
      config.setAlternate(next, { alternateUrl, serverId: probed.id });
      config.setLastAddress(next, probed.url);
      return next;
    }

    function publicState() {
      const active = config.data.servers.find((s) => s.id === config.data.activeServerId);
      return {
        ...config.publicState(),
        // Die gerade benutzten Adressen (nur mit zweiter Adresse sichtbar: "Verbunden über"); laesst sich die Anmeldung des Profils nicht lesen, die, unter der es
        // beginnt: dort meldet es sich neu an
        connectedUrl: client?.baseUrl ?? (active ? startUrl(active) : ''),
        seerrConnectedUrl: seerr?.baseUrl ?? '',
        loggedIn: !!client,
        appVersion: appVersion(),
        locale: locale(),
        ...extraState()
      };
    }

    /**
     * Nach erfolgreicher Anmeldung: Konto merken, Faehigkeiten melden, Bitratengrenze holen. Hoechstens vier Profile (wie in der Apple-App): ein neues
     * ueber der Grenze wird abgelehnt und seine eben erhaltene Sitzung am Server wieder abgemeldet (sonst bliebe sie dort verwaist); ein gemerktes darf immer.
     * Gilt aber die Anmeldung des aktiven Profils an diesem Server nicht mehr, tritt das neue an seine Stelle: ohne Anmeldung laesst sich keines entfernen, und
     * vier abgelaufene (der Server neu aufgesetzt, alle Konten mit neuer Kennung) sperrten die App sonst fuer immer.
     * mine: der Stand von signIns, unter dem die Anmeldung begann; inzwischen abgebrochen, aendert sie nichts (dropSignIn).
     * @returns {Promise<object>} der neue Stand; moved ({ from, to }): ein gemerktes Profil hat dabei eine neue Kennung bekommen
     */
    async function adopt(c, probed, auth, mine) {
      const serverId = auth.serverId || probed.id || '';
      if (mine !== signIns) return dropSignIn(c, probed.url, serverId, auth);
      const known = config.profileAt(probed.url, auth.userId, { asked: probed.asked, serverId });
      const from = known?.id;
      if (!config.mayAddProfile(from)) {
        const old = config.getServer();
        const gone = await signInGone(old, probed.url, serverId);
        if (mine !== signIns) return dropSignIn(c, probed.url, serverId, auth);
        if (!gone) {
          await c.logout().catch(() => {});
          throw new JellyfinError(`Höchstens ${config.maxProfiles} Profile`, { code: 'PROFILE_LIMIT' });
        }
        seerrLogout(config.getSeerr(old.id));
        forgetProfile(old.id);
      }
      const before = known && config.getServer(from);
      // Die vorbelegte Adresse leitet inzwischen um (der Server verlangt https): sie wird ersetzt, sonst bliebe sie die erste
      if (known && !Addresses.same(probed.asked, probed.url) && Addresses.belongs(probed.asked, known)) replaceAddress(from, probed);
      const to = config.saveServer({ url: probed.url, name: probed.name, serverId, userId: auth.userId, userName: auth.userName, token: auth.token, deviceId: c.deviceId });
      moveClient(c);
      // Unter derselben Geraetekennung hat der Server die vorige Anmeldung schon abgeloest (und "Logout" beendete auch die neue Sitzung), unter einer anderen gilt
      // sie dort weiter: sie wird im Hintergrund abgemeldet
      if (before?.token && before.deviceId !== c.deviceId) clientFor(before, probed.url).logout();
      buildSeerr();
      return { ...publicState(), ...(from && from !== to ? { moved: { from, to } } : {}) };
    }

    /**
     * Eine Anmeldung, die erst nach "Abbrechen" gelang: ihre Sitzung wird am Server abgemeldet. Hat sie dort die eines gemerkten Profils abgeloest (dasselbe
     * Konto, dieselbe Geraetekennung), bekommt dieses sie stattdessen, sonst waere es abgemeldet. Wirft immer CANCELED.
     */
    async function dropSignIn(c, url, serverId, { userId, token }) {
      const id = config.renewToken({ url, serverId, userId, deviceId: c.deviceId, token });
      if (!id) await c.logout().catch(() => {});
      else if (client && id === config.data.activeServerId) useClient(clientFor(config.getServer(id), client.baseUrl));
      throw signInCanceled();
    }

    /**
     * Nimmt der Server unter url die Anmeldung des Profils s (config.getServer), das dort liegt, nicht mehr an? Antwortet dort inzwischen ein anderer Server,
     * gilt sie nicht, und er bekommt sie nicht zu sehen.
     */
    async function signInGone(s, url, serverId) {
      if (!s || !Addresses.belongs(url, s)) return false;
      if (!s.token || (s.serverId && serverId && !sameId(serverId, s.serverId))) return true;
      return (await askJellyfin(clientFor(s, url), s)).state === 'unauthorized';
    }

    async function probe(url) {
      const r = await probeServer(url, fetch, { log: note });
      return { url: r.url, asked: r.asked, name: r.info.ServerName, version: r.info.Version, id: typeof r.info.Id === 'string' ? r.info.Id : '' };
    }

    /**
     * Kennung des Servers eines Profils (config.getServer): gemerkt, sonst jetzt unter seiner ersten Adresse erfragt; leer, wenn sie gerade nicht antwortet. Ohne
     * diese Kennung geht die Anmeldung des Profils an keine andere Adresse: dort koennte ein fremder Server stehen.
     */
    const serverIdOf = async (s) => s.serverId || (await probe(s.url).then((r) => r.id).catch(() => ''));

    /** Vergisst ein abgemeldetes Profil samt seiner Seerr-Sitzung, seinen Mitteilungen und den gemerkten Top 10. */
    function forgetProfile(id) {
      notices.forget(id);
      rankings.forget();
      config.removeServer(id);
    }

    /**
     * Meldet das aktive Profil ab (am Jellyfin-Server und bei Seerr) und entfernt nur dieses Profil samt seiner Seerr-Sitzung; das naechste gemerkte wird aktiv.
     * Auf Seerr wartet es nicht: solange stuende die Seite noch da, und jede ihrer Anfragen meldete eine abgelaufene Sitzung.
     */
    async function logout() {
      // Der Eintrag, nicht seine Kennung: ersetzt die App waehrenddessen seine Adresse (followRedirect), hat er danach eine andere, und das Profil bliebe
      const profile = config.data.servers.find((s) => s.id === config.data.activeServerId);
      seerrLogout(config.getSeerr());
      if (client) await signOut(client, config.getServer(profile?.id));
      if (profile) forgetProfile(profile.id);
      useClient(null);
      check = null;
      resetLimits();
      if (config.data.activeServerId) activateServer(config.data.activeServerId);
      else buildSeerr(); // ohne Profil auch kein Seerr
      return publicState();
    }

    /** Steht die Verbindung c an der ersten Adresse des Profils s? */
    const atHome = (c, s) => atFirst.has(c) || Addresses.same(c.baseUrl, s.url);

    /**
     * Fragt unter der Adresse von c nach der Anmeldung des Profils s (config.getServer): /Users/Me, und ob das Konto Administrator ist (die Oberflaeche braucht
     * es beim Start); ein Profil ohne gemerkte Kennung seines Servers bekommt sie dabei.
     * Lehnt nicht der eigene Server ab (401), sondern ein anderer Jellyfin (otherServer: die Seiten sagen es so, connection-trouble.js) oder etwas davor (die
     * Anmeldeseite eines Zugangs), ist es ein Ausfall, und die Anmeldung gilt weiter; bis 1.2.128 stand man in jedem Netz abgemeldet da, in dem unter derselben
     * Adresse ein anderer antwortet. Danach (doubted) und an der anderen Adresse des Profils (idFirst) weist sich der Server zuerst aus, bevor er das Token sieht.
     * Einer Umleitung folgt erst die zweite Frage (beim selben Rechner, sonst redirected): die Adresse leitet dann um, seit diese Verbindung danach gefragt war, und
     * followRedirect fragt noch einmal.
     * @returns {Promise<{state: string, isAdmin?: boolean, otherServer?: boolean, redirected?: boolean, detail?: string}>}
     */
    function askJellyfin(c, s, { attach = false, idFirst = doubted.has(c) } = {}) {
      const strange = (info) => {
        doubted.add(c);
        return { state: 'unreachable', otherServer: !!info?.Id, detail: 'Unter der Adresse antwortet nicht der Server des Profils' };
      };
      const work = async (signal) => {
        const o = { signal, timeout: lateAnswerMs };
        const publicInfo = () => newClient({ baseUrl: c.baseUrl, deviceId: s.deviceId }).request('GET', '/System/Info/Public', o);
        const isIts = (info) => !!info?.Id && (!s.serverId || sameId(info.Id, s.serverId));
        const ask = (redirect) => c.request('GET', '/Users/Me', { ...o, redirect });
        if (idFirst) {
          const info = await publicInfo().catch((e) => {
            if (e.status >= 400) return null; // auch 401: ein Zugang davor, die Anmeldung des Profils war noch gar nicht im Spiel
            throw e;
          });
          if (!isIts(info)) return strange(info);
        }
        let me;
        try {
          me = await ask('manual').catch((e) => {
            if (e.code || e.status >= 400) throw e; // nicht erreichbar oder abgelehnt; eine Umleitung hat keinen Code (im Browser auch keinen Stand)
            located.delete(c);
            return ask();
          });
        } catch (e) {
          if (e.code === 'NOT_JELLYFIN' || Trouble.isRedirect(e.status)) doubted.add(c);
          if (e.status !== 401) throw e;
          if (idFirst) return { state: 'unauthorized' };
          const info = await publicInfo().catch(() => null);
          return isIts(info) ? { state: 'unauthorized' } : strange(info);
        }
        // Ohne Kennung antwortet nicht Jellyfin, sondern etwas davor (die Anmeldeseite eines WLANs, Apple 121.1): nicht erreichbar
        if (!me?.Id || (idFirst && !sameId(me.Id, s.userId))) return strange(null);
        doubted.delete(c);
        config.learnServerId(s.id, me.ServerId);
        return { state: 'connected', isAdmin: !!me?.Policy?.IsAdministrator };
      };
      return askAddress(atHome(c, s) ? s.id : null, `${c.baseUrl}|${c.token}`, attach, work).catch(serviceState);
    }

    /**
     * Die Pruefung der Verbindung des aktiven Profils id; eine laufende derselben Verbindung wird geteilt. held im Ergebnis: die Adresse leitet um, und nur eine
     * Wiedergabe hielt die App bei ihr. Was dort ist, zeigt sich danach.
     */
    function checkServer(id, attach = false) {
      if (check?.client === client && (attach || !check.attach)) return check.run;
      const c = client;
      const mine = { client: c, attach };
      mine.run = (async () => {
        const first = await askJellyfin(c, config.getServer(id), { attach });
        if (first.state === 'connected' && client === c) config.setLastAddress(id, c.baseUrl);
        if (first.state !== 'unreachable') return first;
        const busy = playing();
        const other = (first.redirected && (await moveOn(id, c.baseUrl, 'redirect'))) || (await tryOtherAddress(c, id, true, { attach }));
        if (other) {
          c.leave();
          return other;
        }
        // Inzwischen still zurueck an der ersten: deren Stand zaehlt
        if (client && client !== c && config.data.activeServerId === id) return checkServer(id, attach);
        return first.redirected && (busy || playing()) ? { ...first, held: true } : first;
      })().finally(() => {
        if (check === mine) check = null;
      });
      check = mine;
      return mine.run;
    }

    /**
     * Wechselt die Verbindung c des Profils id auf seine andere Adresse, wenn sie dort geht (Apple-App, adoptReachableAddress): weil die benutzte nicht
     * antwortet (failed) oder, von der zweiten aus, weil die erste Vorrang hat. Erst die oeffentliche Kennung des Servers, dann die Anmeldung: eine fremde
     * Adresse im selben Netz bekommt das Token nicht zu sehen. Waehrend einer Wiedergabe wechselt nichts (ihr Stream haengt an der Adresse, mit der er begann).
     * Nimmt der Server sie nach einem Ausfall dort nicht mehr an, gilt der Wechsel trotzdem ("unauthorized"): bis 1.2.127 hiess es unterwegs dann "nicht
     * erreichbar", und die Anmeldung kam erst daheim.
     * Leitet die andere zu einem weiteren Rechner um, gilt gleich ihr Ziel (moveOn).
     * @param {{attach?: boolean, late?: object}} [o] attach: haengt sich an eine offene Anfrage (askAddress); late: die andere hat schon geantwortet (lateAnswer)
     * @returns {Promise<object|null>} Ergebnis der Pruefung unter der neuen Adresse mit switched 'failover' und address; null: nichts gewechselt
     */
    async function tryOtherAddress(c, id, failed, { attach = false, late = null } = {}) {
      const current = config.getServer(id);
      if (!current?.alternateUrl || !current.serverId || client !== c || playing()) return null;
      const other = Addresses.other(c.baseUrl, current.url, current.alternateUrl);
      if (!other) return null;
      const trial = clientFor(current, other);
      const found = late ?? (await askJellyfin(trial, current, { attach, idFirst: true }));
      if (client !== c || config.data.activeServerId !== id || playing()) return null;
      if (found.redirected) return moveOn(id, other, 'failover', !failed);
      if (found.state !== 'connected' && !(failed && found.state === 'unauthorized')) return null; // es bleibt bei der bisherigen Adresse
      config.setLastAddress(id, other);
      note(`Jellyfin: Adresse gewechselt auf ${traced(other)} (${failed ? 'unter der bisherigen antwortet der Server nicht' : 'Adresse des Profils wieder erreichbar'})`);
      moveClient(trial);
      return { ...found, switched: 'failover', address: other };
    }

    /**
     * Leitet eine Adresse des Profils id inzwischen auf eine andere um (der Server verlangt https oder ist umgezogen), tritt diese an ihre Stelle, und die
     * Verbindung geht dorthin. Unter der alten ging jede Aenderung verloren (nach 301 und 302 wird aus POST ein GET), oder nichts ging mehr. Nur zu demselben
     * Server, gefragt ohne Anmeldung, nie waehrend einer Wiedergabe; die benutzte Adresse (ohne Angabe) je Verbindung einmal.
     * signedIn: nur, wenn dort auch die Anmeldung des Profils gilt.
     * @returns {Promise<string|null>} die (womoeglich neue) Kennung des Profils; null: nichts ersetzt
     */
    async function followRedirect(id, asked = client?.baseUrl, signedIn = false) {
      const c = client;
      const used = !!c && Addresses.same(asked, c.baseUrl);
      const stays = () => client === c && config.data.activeServerId === id && !playing();
      if (!c || (used && located.has(c)) || !stays()) return null;
      const found = await withDeadline(checkTimeoutMs, () => probe(asked)).catch(() => null);
      if (!found || !stays()) return null;
      if (used) located.add(c);
      const profile = config.getServer(id);
      if (Addresses.same(found.url, asked) || !sameId(found.id, profile.serverId)) return null;
      if (signedIn) {
        const me = await withDeadline(checkTimeoutMs, (signal) => clientFor(profile, found.url).request('GET', '/Users/Me', { signal })).catch(() => null);
        if (!sameId(me?.Id, profile.userId) || !stays()) return null;
      }
      let next = null;
      try {
        next = replaceAddress(id, found);
        note(`Jellyfin: Adresse ersetzt durch ${traced(found.url)} (die bisherige leitet dorthin um)`);
      } catch (e) {
        // Dasselbe Konto ist unter dem Ziel schon gemerkt (zwei Profile aus der Zeit bis 1.2.128): beide bleiben, nur die Verbindung geht dorthin
        if (e.code !== 'PROFILE_EXISTS') throw e;
      }
      const moved = clientFor(config.getServer(next ?? id), found.url);
      located.add(moved);
      if (!next) atFirst.add(moved);
      moveClient(moved);
      return next;
    }

    /**
     * Die Adresse asked des Profils id leitet zu einem anderen Rechner um, und dorthin geht die Anmeldung nicht mit (src/main/net-fetch.js): antwortet dort
     * derselbe Server, laeuft die Verbindung am Ziel weiter. signedIn: nur, wenn dort die Anmeldung gilt; ohne Ausfall gibt die App keine Verbindung auf, die steht.
     * @returns {Promise<object|null>} Ergebnis der Pruefung dort, mit switched, address und, wenn das Profil dabei eine neue Kennung bekam, moved; null: nichts gewechselt
     */
    async function moveOn(id, asked, switched, signedIn = false) {
      const before = client;
      const now = (await followRedirect(id, asked, signedIn)) ?? id;
      const c = client;
      if (c === before || config.data.activeServerId !== now) return null;
      return { ...(await askJellyfin(c, config.getServer(now))), switched, address: c.baseUrl, ...(now !== id ? { moved: now } : {}) };
    }

    /**
     * Ein Profil ohne gemerkte Kennung seines Servers (aus einer Fassung vor 1.2.49) bekommt sie, erfragt mit seiner eigenen Anmeldung: sonst entstuende
     * unter einer neuen Adresse doch ein zweites. Das aktive hat sie aus der Pruefung.
     */
    function learnServerIds() {
      if (idsLearned) return;
      idsLearned = true;
      for (const { id, serverId } of config.data.servers) {
        const s = serverId ? null : config.getServer(id);
        if (s?.token) askJellyfin(clientFor(s), s);
      }
    }

    /** Ergebnis einer Pruefung fuer die Oberflaeche: laeuft ein Dienst jetzt unter einer anderen Adresse, gehoert der neue Zustand dazu. */
    const checked = (r) => (r.jellyfin?.switched || r.seerr?.switched ? { ...r, state: publicState() } : r);

    /** Das Stille nach der Pruefung (settleConnection), fuer Jellyfin. */
    async function settleServer() {
      const id = config.data.activeServerId;
      if (!client || !id) return null;
      learnServerIds();
      const back = !atHome(client, config.getServer(id)) && (await tryOtherAddress(client, id, false));
      const kept = (back && back.moved) || id;
      const next = await followRedirect(kept);
      const now = next ?? kept;
      if ((!back && !next) || config.data.activeServerId !== now) return null;
      return { profileId: id, named: now, switched: back ? 'return' : 'redirect', ...(now !== id ? { moved: now } : {}), state: publicState() };
    }

    /**
     * Antwortet die erste Adresse des Servers doch noch (settleConnection, late)? Von der zweiten geht es dann zurueck zu ihr, mit dieser Antwort: noch einmal
     * gefragt, bliebe ein Server, der immer laenger als die Frist braucht, wieder aus.
     */
    async function lateServer() {
      const id = config.data.activeServerId;
      const who = asking();
      const late = id && (await lateAnswer(id));
      if (late?.state !== 'connected' || !client || config.data.activeServerId !== id) return null;
      const back = !atHome(client, config.getServer(id));
      if (back && !(await tryOtherAddress(client, id, false, { late }))) return null;
      if (!back) config.setLastAddress(id, client.baseUrl);
      return { ...who(), jellyfin: late, ...(back ? { switched: 'return', state: publicState() } : {}) };
    }

    return {
      get client() {
        return client;
      },
      get seerr() {
        return seerr;
      },
      /** Der angemeldete Seerr-Benutzer des aktiven Profils aus der letzten Pruefung ({ id, displayName, permissions }), sonst null. */
      get seerrUser() {
        return seerrUser ? { ...seerrUser } : null;
      },
      get limits() {
        return limits;
      },
      buildSeerr,
      activateServer,
      refreshLimits,
      resetLimits,
      publicState,

      probeServer: probe,

      async login({ url, username, password }) {
        const mine = ++signIns;
        const probed = await probe(url);
        if (mine !== signIns) throw signInCanceled();
        const c = newClient({ baseUrl: probed.url, deviceId: config.deviceIdForLogin(probed.url, probed.id) });
        const auth = await c.authenticateByName(String(username ?? ''), String(password ?? ''));
        return adopt(c, probed, auth, mine);
      },

      /** Code fuer die Anmeldung ohne Passwort. Die Anmeldung gehoert zur Geraetekennung dieser Anfrage: sie geht mit und kommt bei jeder Abfrage zurueck. */
      async quickConnectStart(url) {
        const mine = ++signIns;
        const probed = await probe(url);
        if (mine !== signIns) throw signInCanceled();
        const deviceId = config.deviceIdForLogin(probed.url, probed.id);
        const c = newClient({ baseUrl: probed.url, deviceId });
        if (!(await c.quickConnectEnabled())) throw new JellyfinError(say('Quick Connect ist auf diesem Server nicht aktiviert', 'Quick Connect isn’t enabled on this server'));
        const r = await c.quickConnectInitiate();
        return { ...probed, deviceId, secret: r.Secret, code: r.Code };
      },

      /** probed: was quickConnectStart lieferte. */
      async quickConnectPoll({ deviceId, secret, ...probed }) {
        const mine = signIns;
        const c = newClient({ baseUrl: probed.url, deviceId });
        const r = await c.quickConnectCheck(secret);
        if (mine !== signIns) throw signInCanceled();
        if (!r?.Authenticated) return { done: false };
        const auth = await c.authenticateWithQuickConnect(secret);
        return { done: true, state: await adopt(c, probed, auth, mine) };
      },

      /**
       * "Abbrechen" waehrend einer Anmeldung: gelingt sie danach noch, gilt sie nicht. Die Anfrage selbst laeuft zu Ende, damit sich die Sitzung, die der Server
       * womoeglich schon angelegt hat, wieder abmelden laesst.
       */
      cancelSignIn() {
        signIns++;
      },

      logout,

      /** Wechselt das Profil. Laesst sich seine Anmeldung nicht mehr lesen, ist es trotzdem das aktive (loggedIn: false): es meldet sich dann neu an. */
      switchServer(id) {
        if (!config.setActive(id)) throw profileMissing();
        activateServer(id);
        return publicState();
      },

      // ---------- Profile (wie die Apple-App, ProfileEditor) ----------
      /**
       * Eigener Name (nur auf diesem Geraet; leer: der Name des Benutzers) und Serveradresse eines Profils. Eine neue Adresse muss zu DEMSELBEN Server
       * fuehren (gleiche Kennung, und die Anmeldung des Profils gilt dort): dann bleibt das Profil angemeldet und behaelt eigenen Namen, Seerr und Reihen.
       * Das Token geht erst nach dem Vergleich der Kennung an die neue Adresse. Scheitert die Pruefung, aendert sich nichts. Gibt die (bei neuer Adresse neue)
       * Kennung des Profils und den Zustand zurueck.
       */
      async updateProfile({ id, label, url } = {}) {
        const server = config.getServer(id);
        if (!server) throw profileMissing();
        const otherServer = () => new JellyfinError('Unter dieser Adresse antwortet ein anderer Server', { code: 'OTHER_SERVER' });
        let next = id;
        const input = typeof url === 'string' ? url.trim() : '';
        if (input && input !== server.url) {
          const probed = await probe(input);
          if (probed.url !== server.url) {
            const known = await serverIdOf(server);
            if (!known) throw new JellyfinError('Die bisherige Adresse antwortet gerade nicht', { code: 'PRIMARY_DOWN' });
            if (!sameId(probed.id, known)) throw otherServer();
            if (!server.token) throw notSignedIn();
            let me;
            try {
              me = await clientFor(server, probed.url).getMe();
            } catch (e) {
              throw e.status === 401 ? otherServer() : e; // die Anmeldung gilt dort nicht; das Profil bleibt, wie es war
            }
            if (!sameId(me?.Id, server.userId)) throw otherServer();
            // Waehrend der Pruefung entfernt oder schon umgezogen: nichts mehr zu tun
            if (!config.getServer(id)) throw profileMissing();
            next = moveProfile(id, probed);
            if (config.data.activeServerId === next) activateServer(next); // die Verbindung des aktiven Profils geht jetzt an die neue Adresse
          }
        }
        if (typeof label === 'string') config.setProfileLabel(next, label);
        return { id: next, state: publicState() };
      },

      /**
       * Setzt, aendert oder entfernt (leere Eingabe) die zweite (externe) Adresse eines Profils (Apple-App, setAlternateAddress). Gesetzt wird sie nur, wenn
       * dort derselbe Server antwortet (seine Kennung) und das Profil dort angemeldet ist; dafuer muss sie jetzt erreichbar sein. Das Token geht erst nach
       * dem Vergleich der Kennung an die neue Adresse. Laeuft die Verbindung gerade ueber eine entfernte zweite Adresse, geht sie zurueck an die erste.
       */
      async profileAlternate({ id, url } = {}) {
        const fail = (message, code) => new JellyfinError(message, { code }); // (den Satz zum Code hat die Oberflaeche)
        const server = config.getServer(id);
        if (!server) throw profileMissing();
        const input = typeof url === 'string' ? url.trim() : '';
        if (!input) {
          config.setAlternate(id, { alternateUrl: '' });
          if (config.data.activeServerId === id && client && !Addresses.same(client.baseUrl, server.url)) {
            moveClient(clientFor(server, server.url));
          }
          return { id, state: publicState() };
        }
        const probed = await probe(input);
        if (Addresses.same(probed.url, server.url)) throw fail('Das ist die Adresse des Profils', 'SAME_ADDRESS');
        const known = await serverIdOf(server);
        if (!known) throw fail('Die Adresse des Profils antwortet gerade nicht', 'PRIMARY_DOWN');
        if (!sameId(probed.id, known)) throw fail('Unter dieser Adresse antwortet ein anderer Server', 'OTHER_SERVER');
        if (!server.token) throw notSignedIn();
        const unknown = () => fail('Dieser Server kennt das Profil nicht', 'PROFILE_UNKNOWN');
        let me;
        try {
          me = await clientFor(server, probed.url).getMe();
        } catch (e) {
          throw e.status === 401 || e.status === 403 ? unknown() : e;
        }
        if (!sameId(me?.Id, server.userId)) throw unknown();
        // Waehrend der Pruefung entfernt oder umgezogen: nichts mehr zu tun
        if (!config.getServer(id)) throw profileMissing();
        config.setAlternate(id, { alternateUrl: probed.url, serverId: probed.id });
        return { id, state: publicState() };
      },

      /** Hat das aktive Profil (oder sein Seerr) eine zweite Adresse? Dann lohnt es, Wechsel des Netzes zu beachten. */
      hasAlternate() {
        const s = config.data.servers.find((x) => x.id === config.data.activeServerId);
        return !!(s?.alternateUrl || s?.seerr?.alternateUrl);
      },

      /**
       * Entfernt ein Profil von diesem Geraet und meldet es am Server ab (das Konto auf dem Server bleibt). Das aktive Profil entfernen heisst abmelden:
       * dann wird das naechste gemerkte aktiv (sonst erscheint die Anmeldung).
       */
      async removeProfile(id) {
        if (id && id === config.data.activeServerId) return logout();
        const server = config.getServer(id);
        if (!server) return publicState();
        seerrLogout(config.getSeerr(id));
        if (server.token) await signOut(clientFor(server), server);
        notices.forget(id);
        // Gemerkte Top 10 bleiben nur, wenn sie dem aktiven Profil gehoeren: von einem entfernten bleibt nichts liegen
        rankings.keepOnly(Rankings.windows().map(rankingKey));
        config.removeServer(id);
        return publicState();
      },

      // ---------- Verbindungspruefung (Start, Profilwechsel, Rueckkehr in die App) ----------
      /**
       * Prueft Jellyfin und Seerr des aktiven Profils nebeneinander, je Adresse mit EINER Frist (5 s) und ohne Wiederholung. Bei Netzfehlern wird nichts
       * geloescht; eine abgelehnte Anmeldung meldet "unauthorized" (die Oberflaeche zeigt dann die Anmeldung, wie bei jedem 401).
       * Laeuft fuer dasselbe Profil schon eine Pruefung, kommt deren Ergebnis (keine Doppelanfragen). attach (der Takt, eine gescheiterte Anfrage): haengt noch
       * eine Frage an der ersten Adresse, zaehlt deren Antwort (askAddress). Danach gehoert settleConnection.
       * @returns {Promise<{profileId:string|null, named?:string, jellyfin:object, seerr?:object, state?:object}>} profileId, named: das Profil, wie es am Anfang und wie es
       *   jetzt heisst; state: der neue Zustand, wenn ein Dienst jetzt unter einer anderen Adresse laeuft (switched im Ergebnis dieses Dienstes)
       */
      checkConnection({ seerr: withSeerr = true, attach = false } = {}) {
        const id = config.data.activeServerId;
        if (!client || !id) return Promise.resolve({ profileId: id, jellyfin: { state: 'none' }, seerr: { state: 'none' } });
        const who = asking();
        // Mit seerr: false nur Jellyfin: die Oberflaeche wartet beim Start nur darauf, Seerr meldet sich ueber seerrCheck nach (ein haengendes Seerr haelt
        // den Start nicht bis zum Ende seiner Frist auf)
        return Promise.all([checkServer(id, attach), withSeerr ? checkSeerr(attach) : null]).then(([jellyfin, seerrState]) => checked({ ...who(), jellyfin, ...(seerrState ? { seerr: seerrState } : {}) }));
      },

      /**
       * Das Stille nach einer bestaetigten Verbindung, je Dienst ('jellyfin' | 'seerr'): laeuft sie ueber die zweite Adresse, nachsehen, ob die erste wieder geht;
       * leitet die benutzte um (auf https), sie ersetzen. Bis 1.2.128 wartete der Rueckweg in der Pruefung selbst, und unterwegs, wo die Adresse daheim nicht
       * antwortet, hiess es bei jedem Start vier Sekunden lang "Verbinden". Waehrend der Wiedergabe aendert sich an Jellyfin nichts.
       * @returns {Promise<{profileId:string, named:string, switched:'return'|'redirect', moved?:string, state:object}|null>} profileId, named wie in checkConnection, moved: die
       *   neue Kennung, die das Profil hierbei bekam (sie haengt an der ersten Adresse); null: es blieb, wie es war
       *
       * late: stattdessen auf die spaete Antwort der ersten Adresse warten, falls dort noch eine Frage offen ist (askAddress). Antwortet der Dienst doch noch, steht im
       * Ergebnis auch sein Stand wie in checkConnection ({ jellyfin } bzw. { seerr }); switched fehlt, wenn die App schon an dieser Adresse ist.
       */
      settleConnection: (service, late = false) => (service === 'seerr' ? (late ? lateSeerr() : settleSeerr()) : late ? lateServer() : settleServer()),

      // ---------- Quick Connect fuer andere Geraete ----------
      /** Bietet der Server des Profils Quick Connect an? Wirft bei Netz- und Serverfehlern (die Maske bleibt dann zur Eingabe offen). */
      quickConnectAvailable: (id) => profileClient(id).quickConnectEnabled({ strict: true }),

      /**
       * Bestaetigt den Code eines anderen Geraets mit dem Konto des Profils id (fest fuer die offene Maske, auch wenn das aktive Profil inzwischen wechselt).
       * Fehler tragen den Hinweis aus der Antwort als code (QuickConnect.HINT), denn der Text der Antwort geht nicht ueber die IPC-Grenze.
       */
      async quickConnectAuthorize({ id, code } = {}) {
        const c = profileClient(id);
        const clean = QuickConnect.clean(code);
        if (!QuickConnect.isComplete(clean)) throw new JellyfinError('Der Code hat sechs Ziffern', { status: 400 });
        try {
          await c.quickConnectAuthorize(clean);
          return true;
        } catch (e) {
          const hint = e instanceof JellyfinError ? QuickConnect.hintOf(e) : null;
          throw new JellyfinError(e?.message ?? String(e), { status: e?.status ?? 0, code: hint ?? e?.code ?? null });
        }
      },

      /** Jellyfin-Aufruf der Oberflaeche: nur freigegebene Methoden (CALLABLE_METHODS), nur mit Anmeldung. */
      async api(method, args) {
        if (!callable.has(method)) throw new Error('Unbekannte Methode');
        return requireClient()[method](...(Array.isArray(args) ? args : []));
      },

      streamingLimits: (force) => refreshLimits(!!force),

      // ---------- Einstellungen ----------
      setSettings(patch) {
        // Die Update-Quelle ist fest eingebaut: ein Versuch, sie ueber die Oberflaeche zu setzen, wird verworfen (sie kommt nie aus den Einstellungen)
        if (patch?.general && typeof patch.general === 'object') {
          delete patch.general.updateSource;
          delete patch.general.updateCustom;
        }
        // Discord: die Application-ID besteht nur aus Ziffern (hoechstens 20), der Name hoechstens 128 Zeichen
        if (patch?.discord && typeof patch.discord === 'object') {
          if ('clientId' in patch.discord) patch.discord.clientId = typeof patch.discord.clientId === 'string' ? patch.discord.clientId.replace(/\D/g, '').slice(0, 20) : '';
          if ('name' in patch.discord) patch.discord.name = typeof patch.discord.name === 'string' ? patch.discord.name.slice(0, 128) : '';
        }
        const s = config.updateSettings(patch);
        AppLanguage.set(appLocale());
        onSettings(patch, s);
        return s;
      },

      resetSettings() {
        const s = config.resetSettings();
        AppLanguage.set(appLocale());
        onSettings(null, s);
        return s;
      },

      // ---------- Seerr (Anfragen) ----------
      /**
       * Seerr fuer das aktive Profil anmelden: nur mit einem Jellyfin-Konto (vorbelegt mit dem des Profils, aenderbar; kein API-Schluessel, Entscheidung
       * E12). Gespeichert werden nur die Sitzung und das Jellyfin-Konto, das Seerr dazu nennt (/auth/me); eine Anmeldung ohne Jellyfin-Konto gilt nicht.
       * Eine vorige Sitzung des Profils (erneutes Anmelden) wird bei Seerr abgemeldet.
       */
      seerrConnect: ({ url, username, password }) =>
        seerrCall(async () => {
          const owner = config.data.activeServerId;
          const cuts = seerrCuts;
          if (!owner) throw signInFirst();
          const name = String(username ?? '').trim().slice(0, 200);
          if (!name) throw new SeerrError(say('Jellyfin-Konto fehlt', 'Jellyfin account missing'));
          const probed = await probeSignIn(url);
          const r = await loginWithJellyfin(probed.url, name, String(password ?? ''), fetch);
          return adoptSeerrSession({ owner, cuts, probed, cookie: r.cookie, userName: name });
        }),
      /**
       * Seerr ohne Passwort (wie connectSeerrWithQuickConnect der Apple-App): Seerr holt einen Quick-Connect-Code, die App bestaetigt ihn mit der
       * Sitzung dieses Profils bei Jellyfin, Seerr liefert die Sitzung. Nur ueber https oder im Heimnetz (die Seerr-Adresse oder der Jellyfin-Server
       * gilt als Heimnetz), genau ein Code, sofort, nie wiederholt; die Sitzung muss dem Jellyfin-Konto dieses Profils gehoeren.
       */
      seerrConnectQuick: ({ url } = {}) =>
        seerrCall(async () => {
          const owner = config.data.activeServerId;
          const cuts = seerrCuts;
          if (!owner || !client) throw signInFirst();
          const server = config.data.servers.find((s) => s.id === owner);
          const probed = await probeSignIn(url);
          // Heimnetz: die Seerr-Adresse ist privat (dem Namen oder dem DNS nach), oder die Verbindung zu Jellyfin gilt als Heimnetz (dieselbe Pruefung
          // wie die Bitratensteuerung)
          const home =
            Bitrate.addressLooksLocal(probed.url) || (await Bitrate.hostResolvesLocal(probed.url, resolveHost)) || (await refreshLimits().catch(() => null))?.home === true;
          if (!Seerr.quickConnectAllowed(probed.url, home)) throw Seerr.qcProblem('notAllowed');
          const { code, secret } = await Seerr.quickConnectInitiate(probed.url, fetch);
          let authorized = false;
          try {
            authorized = (await client.quickConnectAuthorize(code)) !== false;
          } catch (e) {
            if (Trouble.isRedirect(e.status)) throw e; // Jellyfin ist umgezogen: die Oberflaeche geht mit und fragt noch einmal (askServer)
          }
          if (!authorized) throw Seerr.qcProblem('unavailable');
          const cookie = await Seerr.quickConnectAuthenticate(probed.url, secret, fetch);
          return adoptSeerrSession({ owner, cuts, probed, cookie, userName: server?.userName ?? '', mustBelongTo: client.userId });
        }),
      /** Trennt Seerr vom aktiven Profil: die Sitzung wird bei Seerr abgemeldet und entfernt; die Adresse bleibt zum erneuten Verbinden vorbelegt. */
      seerrDisconnect: () =>
        seerrCall(() => {
          seerrCuts++;
          const z = config.getSeerr();
          if (z) forgetSeerrAccount(config.data.activeServerId, z.url); // (wie die Apple-App, forgetSeerrSession)
          config.clearSeerr();
          foreignDropped.delete(config.data.activeServerId);
          buildSeerr();
          seerrLogout(z);
          return publicState();
        }),
      /**
       * Setzt, aendert oder entfernt (leere Eingabe) die zweite (externe) Adresse von Seerr fuer das aktive Profil (Apple-App, setSeerrAlternateAddress).
       * Gesetzt wird sie nur, wenn die Sitzung des Profils dort gilt und denselben Benutzer meldet (Seerr fuehrt Sitzungen bei sich: eine Sitzung gilt nur
       * beim selben Seerr). Laeuft die Verbindung gerade ueber eine entfernte zweite Adresse, geht sie zurueck an die erste.
       */
      seerrSetAlternate: ({ url } = {}) =>
        seerrCall(async () => {
          const fail = (message, code) => new SeerrError(message, { code }); // (den Satz zum Code hat die Oberflaeche)
          const owner = config.data.activeServerId;
          const saved = owner ? config.getSeerr(owner) : null;
          if (!saved || !seerrAccount) throw seerrMissing();
          const epoch = seerrEpoch;
          const input = typeof url === 'string' ? url.trim() : '';
          if (!input) {
            config.setSeerrAlternate(owner, '');
            seerrAccount = { ...seerrAccount, alternateUrl: '' };
            if (seerr && !Addresses.same(seerr.baseUrl, saved.url)) seerr = seerrClient(saved.url, seerr.cookie);
            return publicState();
          }
          const probed = await probeSeerr(input, fetch);
          if (Addresses.same(probed.url, saved.url)) throw fail('Das ist die Adresse der Verbindung', 'SEERR_SAME_ADDRESS');
          if (!seerrUser || !seerr) throw fail('Seerr ist gerade nicht verbunden', 'SEERR_NOT_CONNECTED');
          // Zu einem anderen Rechner geht die Sitzung nur, wenn der Nutzer ihn selbst nennt
          if (!Addresses.sameHost(probed.asked, probed.url)) {
            throw new SeerrError(say(`Diese Adresse führt zu ${probed.url}. Ist das dein Seerr, trage diese Adresse ein.`, `This address leads to ${probed.url}. If that’s your Seerr, enter that address.`));
          }
          const profileUserId = config.getServer(owner)?.userId ?? '';
          const user = await seerrClient(probed.url, seerr.cookie)
            .me()
            .catch(() => null);
          if (!user || !acceptsSeerrUser(user, seerrAccount, profileUserId)) throw fail('Unter dieser Adresse antwortet ein anderer Seerr', 'SEERR_OTHER');
          if (epoch !== seerrEpoch || config.data.activeServerId !== owner) throw new SeerrError(profileSwitched());
          config.setSeerrAlternate(owner, probed.url);
          seerrAccount = { ...seerrAccount, alternateUrl: probed.url };
          return publicState();
        }),
      /** Prueft nur Seerr; attach und dasselbe Ergebnis wie in checkConnection. */
      async seerrCheck({ attach = false } = {}) {
        const who = asking();
        const seerr = await checkSeerr(attach);
        return checked({ ...who(), seerr });
      },
      seerrSearch: (query, page) => seerrRead((s) => s.search(String(query ?? '').slice(0, 200), Number(page) || 1)),
      seerrTrending: () => seerrRead((s) => s.trending()),
      /**
       * Top 10 Filme und Top 10 Serien des aktiven Profils ({ available, window, honors, movies, series, failure? }); ohne Seerr { available: false } ohne
       * jede Anfrage. Die Startseite wartet nicht darauf. force: auch die Rangfolge neu (Neu laden). Wechselt waehrenddessen Profil oder Seerr, kommt die
       * Antwort nicht an (Code RANKINGS_STALE).
       */
      topTen(o) {
        const window = Rankings.normWindow(o?.window);
        if (!client) return Promise.reject(notSignedIn());
        const c = client;
        const s = seerr;
        const key = rankingKey(window);
        return rankings.get(key, {
          force: o?.force === true,
          full: () => seerrCall(() => Rankings.load({ jellyfin: c, seerr: { rankingPage: (kind, w, page) => s.trendingPage({ mediaType: Rankings.KINDS[kind].mediaType, timeWindow: w, page }).then((r) => Rankings.parsePage(r, kind, page)) }, window })),
          items: (ids) => c.itemsInOrder(ids)
        });
      },
      /**
       * Die gemerkten Top 10 des aktiven Profils, ohne zu laden (wie topTen, aber ohne `failure`); null: keine. Nach dem Start der App kommen sie aus der
       * Ablage: die Startseite baut die Reihen damit sofort auf und holt den frischen Stand mit topTen nach (Apple 145.22).
       */
      topTenRemembered: (o) => rankings.remembered(rankingKey(Rankings.normWindow(o?.window))),
      /** Stand der Top 10 fuer die Einstellungen (ohne zu laden): Quelle da, befolgt Seerr den Zeitraum, laedt, Fehler, Zahl der Titel. */
      topTenStatus: (o) => rankings.status(rankingKey(Rankings.normWindow(o?.window))),
      seerrDetails: (req) => seerrRead((s) => s.details(req?.mediaType, req?.mediaId)),
      // Anfrage: ein Film oder die gewaehlten Staffeln einer Serie (ohne Wahl alle); nie 4K. Ein Schreibvorgang: laeuft mit seiner Sitzung zu Ende.
      seerrRequest: (req) => seerrCall(() => requireSeerr().requestMedia({ mediaType: req?.mediaType, mediaId: req?.mediaId, seasons: Array.isArray(req?.seasons) ? req.seasons.slice(0, 200) : null })),
      /** Empfohlene oder aehnliche Titel (kind "recommendations" | "similar"), die Filme einer Filmreihe, die Bewertung von IMDb (Seite eines Titels). */
      seerrRelated: (req) => seerrRead((s) => s.related(req?.mediaType, Number(req?.tmdbId), req?.kind)),
      seerrCollection: (id) => seerrRead((s) => s.collection(Number(id))),
      seerrImdb: (tmdbId) => seerrRead((s) => s.imdbRating(Number(tmdbId))),
      /** Eine Person und ihre Filmografie (Seite einer Person); verbunden mit der Mediathek wird nur ueber die TMDB-Nummer. */
      seerrPerson: (id) => seerrRead((s) => s.person(Number(id))),
      seerrFilmography: (id) => seerrRead((s) => s.filmography(Number(id))),
      /** Kontingent des angemeldeten Seerr-Benutzers (Nummer aus /auth/me; ohne bekannten Benutzer erst die Pruefung); null, wenn er nicht feststeht. */
      async seerrQuota() {
        if (!seerrUser && seerr) await checkSeerr(true);
        return seerrRead((s) => (seerrUser ? s.quota(seerrUser.id) : null));
      },

      /**
       * Eine Seite der Anfragen (Reiter Anfragen): scope "mine" nur die eigenen (requestedBy, die Nummer aus /auth/me; ohne bekannten Benutzer
       * erst die Pruefung, sonst liefe die Abfrage ohne Filter und zeigte Verwaltern alle), "manage" alle, soweit Seerr sie dem Benutzer zeigt.
       */
      async seerrRequests({ scope = 'mine', skip = 0, take = 50 } = {}) {
        const mine = scope !== 'manage';
        let checked = null;
        if (mine && !seerrUser && seerr) checked = await checkSeerr(true);
        const page = await seerrRead((s) => {
          if (mine && !seerrUser) {
            if (checked?.state === 'unauthorized') throw seerrAuthError();
            throw new SeerrError(checked?.detail || say('Seerr hat keinen Benutzer gemeldet', 'Seerr didn’t return a user'), { code: checked?.state === 'unreachable' ? 'OFFLINE' : '' });
          }
          return s.requestPage({ userId: mine ? seerrUser.id : null, skip, take });
        });
        // Die eigenen Anfragen, eben geladen: der Abgleich der Mitteilungen nimmt sie mit (mit Mindestabstand, im Hintergrund)
        if (mine && !skip) syncNotices({ own: page.requests }).catch(() => {});
        return page;
      },
      /** Titel, Jahr, Bild und Stand eines Titels fuer ein Plakat der Anfragen. */
      seerrMedia: (req) => seerrRead((s) => s.media(req?.mediaType, Number(req?.tmdbId))),
      /** Eine Seite einer Entdecken-Liste (Reihen der Startseite und Seite "Beliebte Filme/Serien"); row: Kennung aus HomeRows.DISCOVER. */
      seerrDiscover: ({ path, page = 1, genre = null, mediaType = null } = {}) => seerrRead((s) => s.discover(String(path ?? ''), { page, genre, mediaType })),
      seerrGenres: (mediaType) => seerrRead((s) => s.genres(mediaType)),
      /** Merkliste: die juengsten gemerkten Titel; merken bzw. entfernen (Seite eines Seerr-Titels). */
      seerrWatchlist: () => seerrRead((s) => s.watchlist()),
      seerrSetWatchlist: ({ on, mediaType, tmdbId, title } = {}) => seerrCall(() => requireSeerr().setWatchlisted(on === true, { mediaType, tmdbId: Number(tmdbId), title })),
      /** Aendert eine Anfrage (approve, decline, retry, withdraw, remove) mit der Sitzung des Benutzers; Seerr entscheidet (Fehler: requestManage). */
      async seerrRequestAction({ id, action } = {}) {
        const s = requireSeerr();
        notices.willChange(Number(id)); // was der Nutzer selbst ausloest, meldet die App ihm nicht
        await requestManage(() => s.requestAction(Number(id), String(action ?? '')));
        syncNotices({ force: true }).catch(() => {}); // nach einer eigenen Aktion sofort: ihr neuer Stand wird gemerkt
        return true;
      },
      /**
       * Anfragen verwalten (Apple-App Build 94/95): Staffeln oder Ziel einer ausstehenden Anfrage aendern (body: ganzer Stand, JCSeerrRequests.editBody),
       * einen Titel als verfuegbar markieren.
       */
      async seerrRequestUpdate({ id, body } = {}) {
        notices.willChange(Number(id));
        await requestManage(() => requireSeerr().updateRequest(Number(id), body));
        syncNotices({ force: true }).catch(() => {});
        return true;
      },
      async seerrMarkAvailable({ id, seerrMediaId, is4k = false, seasons = null } = {}) {
        if (id) notices.willChange(Number(id));
        await requestManage(() => requireSeerr().markAvailable(Number(seerrMediaId), { is4k: is4k === true, seasons }));
        syncNotices({ force: true }).catch(() => {});
        return true;
      },
      // Gemeldete Probleme (Apple-App Build 94): lesen, antworten, Stand aendern, loeschen
      seerrIssues: ({ open = true } = {}) => seerrRead((s) => s.issues({ open: open !== false, take: 50 })),
      seerrIssueGet: (id) => seerrRead((s) => s.issue(Number(id))), // (seerrIssue ist das Melden, weiter unten)
      seerrIssueComment: ({ id, message } = {}) => requestManage(() => requireSeerr().commentIssue(Number(id), message)).then(() => true),
      seerrIssueResolve: ({ id, resolved } = {}) => requestManage(() => requireSeerr().setIssueResolved(Number(id), resolved === true)).then(() => true),
      seerrIssueDelete: (id) => requestManage(() => requireSeerr().deleteIssue(Number(id))).then(() => true),
      seerrServices: (movie) => seerrRead((s) => s.services(movie === true)),
      seerrServiceChoices: ({ movie, serverId } = {}) => seerrRead((s) => s.serviceChoices(movie === true, Number(serverId))),
      seerrRequesters: () => seerrRead((s) => s.requesters()),

      // ---------- Mitteilungen (Plan P17) ----------
      /** Liste, Einstellungen und Zahl des aktiven Profils; manages: das Konto sieht alle Anfragen (nur dann gibt es "Neue Anfrage"). */
      notifications: noticesState,
      /** Abgleich auf Wunsch der Oberflaeche: force beim Oeffnen der Uebersicht, sonst mit Mindestabstand (Verbindung bestaetigt, Takt der offenen App). */
      async notificationsSync({ force = false } = {}) {
        await syncNotices({ force: force === true });
        return noticesState();
      },
      notificationRead({ id, read = true } = {}) {
        notices.markRead(String(id ?? ''), read !== false);
        return noticesState();
      },
      notificationsReadAll() {
        notices.markAllRead();
        return noticesState();
      },
      notificationRemove(id) {
        notices.remove(String(id ?? ''));
        return noticesState();
      },
      notificationsRemoveAll() {
        notices.removeAll();
        return noticesState();
      },
      /** Die Kapsel "Neu: …" ist erschienen (N4): fuer diese Lieferung kommt sie nicht wieder, auch nicht nach einem Neustart. */
      notificationsNewsAnnounced() {
        notices.newsAnnounced();
        return noticesState();
      },
      /** Der Hinweis "Neu verfügbar" (Apple 116.11) ist erledigt: ohne id fuer alle seine Titel, sonst fuer den Titel dieses Eintrags; bis zum Neustart. */
      notificationsArrivedHandled(id = null) {
        notices.arrivedHandled(typeof id === 'string' && id ? id : null);
        return noticesState();
      },
      /** Einstellungen der Mitteilungen (an/aus, je Art); nur bekannte Felder mit dem richtigen Typ. */
      notificationPrefs(p) {
        const next = {};
        if (typeof p?.enabled === 'boolean') next.enabled = p.enabled;
        if (typeof p?.system === 'boolean') next.system = p.system;
        if (p?.offered === true) config.markNoticesOffered?.();
        if (Array.isArray(p?.kinds)) next.kinds = p.kinds.filter((k) => Notifications.KINDS.includes(k));
        notices.setPreferences(next);
        return noticesState();
      },
      // ---------- Auf diesem Geraet fortsetzen (Plan P19) ----------
      /**
       * Sitzungen des eigenen Kontos (src/shared/handoff.js normalizeSession) und die eigenen Kennungen fuer die Regeln. Fremde Sitzungen, die der Server einem
       * Administrator nennt, verlassen die Rueckseite nie.
       */
      async handoffSessions() {
        const c = requireClient();
        const raw = await c.remoteSessions();
        const own = { ownDeviceId: c.deviceId, ownUserId: c.userId };
        const sessions = Handoff.ownAccount(Handoff.sessionsOf(raw), c.userId);
        if (client === c) handoffOwn = { client: c, ids: new Set(sessions.filter((s) => s.deviceId !== c.deviceId).map((s) => s.id)) };
        return { own, sessions };
      },
      /**
       * "Laeuft gerade" und die Angebote aus einer Abfrage (Regel 18): streams = was laeuft (src/shared/handoff.js streams; einem Administrator nennt der
       * Server alle Konten, nur zur Anzeige), sessions = die Sitzungen des eigenen Kontos (daraus die Angebote). Nur die Angebote darf die Fernbedienung
       * steuern (handoffPlaystate), Sitzungen anderer Konten nie.
       */
      async sessionsOverview() {
        const c = requireClient();
        const all = Handoff.sessionsOf(await c.sessionsOverview());
        const own = { ownDeviceId: c.deviceId, ownUserId: c.userId };
        const sessions = Handoff.ownAccount(all, c.userId);
        if (client === c) controlOwn = { client: c, ids: new Set(Handoff.offers(sessions, own).map((s) => s.id)) };
        return { own, sessions, streams: Handoff.streams(all, { ownDeviceId: c.deviceId }) };
      },
      /** Pause oder Abspielen auf einem anderen Geraet des eigenen Kontos (Fernbedienung, Regeln 13 bis 16): nur fuer ein Angebot der letzten Abfrage. */
      async handoffPlaystate({ sessionId, command } = {}) {
        const c = requireClient();
        const id = String(sessionId ?? '');
        if (command !== 'Pause' && command !== 'Unpause') throw new JellyfinError('Unbekannter Befehl', { status: 400 });
        if (controlOwn.client !== c || !controlOwn.ids.has(id)) throw new JellyfinError(say('Diese Sitzung lässt sich nicht steuern', 'This session can’t be controlled'), { status: 403, code: 'HANDOFF_FOREIGN' });
        await c.sendPlaystate(id, command);
        return true;
      },
      /** Eintrag fuer die Uebernahme (gemerkte Stelle, abspielbar); timeout in ms, 1 bis 8000. */
      async handoffItem({ id, timeout } = {}) {
        if (typeof id !== 'string' || !/^[0-9a-fA-F-]{32,36}$/.test(id)) throw new JellyfinError('Ungültiger Eintrag', { status: 400 });
        const ms = Math.min(Handoff.TIMEOUT_MS, Math.max(1, Number(timeout) || Handoff.TIMEOUT_MS));
        return requireClient().handoffItem(id, ms);
      },
      /** Haelt die Wiedergabe einer Sitzung an, aber nur einer des eigenen Kontos auf einem anderen Geraet aus der letzten Abfrage. */
      async handoffStop(sessionId) {
        const c = requireClient();
        const id = String(sessionId ?? '');
        if (handoffOwn.client !== c || !handoffOwn.ids.has(id)) throw new JellyfinError(say('Diese Sitzung lässt sich nicht anhalten', 'This session can’t be stopped'), { status: 403, code: 'HANDOFF_FOREIGN' });
        await c.stopRemotePlayback(id);
        return true;
      },

      /**
       * Eine Mitteilung des Systems wurde angetippt (raw: ihr Ziel, wie die Huelle es zurueckgibt). Gehoert sie zum aktiven Profil, gilt der Eintrag als gelesen
       * und das gepruefte Ziel kommt zurueck (die Oberflaeche oeffnet den Titel); sonst null: die App oeffnet sich nur, sie wechselt das Profil nicht von selbst.
       */
      systemNotificationTapped(raw) {
        const target = Notifications.targetOf(raw);
        if (!target || !notices.active || notices.profile !== config.data.activeServerId || !Notifications.belongs(target, config.data.activeServerId, hash)) return null;
        notices.markRead(target.id);
        return target;
      },
      // Problem zu einem Titel melden (Video, Ton, Untertitel, Sonstiges; Kommentar freiwillig). Die Werte werden hier einzeln gepruft und gekuerzt, nichts wird als Ganzes durchgereicht.
      seerrIssue: (req) =>
        seerrCall(() =>
          requireSeerr().reportIssue({
            mediaType: req?.mediaType,
            tmdbId: Number(req?.tmdbId),
            issueType: Number(req?.issueType),
            message: typeof req?.message === 'string' ? req.message.slice(0, 2000) : '',
            fallbackMessage: typeof req?.fallbackMessage === 'string' ? req.fallbackMessage.slice(0, 300) : '',
            season: Number(req?.season) || 0,
            episode: Number(req?.episode) || 0
          })
        )
    };
  }

  return { createBackend, LIMITS_TTL_MS, withDeadline, acceptsSeerrUser };
});
