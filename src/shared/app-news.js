/* Gemeinsames Modul: Neuerungen der App unter Mitteilungen (Plan-Apple-B115 N4; Vorlage Apple Build 115.10: Core/AppNews.swift, NotificationCenterModel und
   Notizen/konzept-neuerungen-build-115.md). Wer die App nach einem Update oeffnet, erfaehrt, was neu ist, und findet die Stelle: je Neuerung ein Eintrag
   unter Mitteilungen (auch ohne Seerr), einmal je Profil und Update eine Kapsel "Neu: …". Die Neuerungen liegen fest in der App (kein Server, kein Abruf);
   jedes Profil merkt sich, bis zu welcher Version es sie bekommen hat. Hier: Liste, Regeln und Speicher je Profil, ohne Oberflaeche; zusammengefuehrt mit
   den Mitteilungen zu Seerr in createCenter (src/shared/notifications.js). Texte in i18n.js ("news.<key>.title", "news.<key>.text").
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCAppNews). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCAppNews = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  /** Version als Zahl zum Vergleichen ("1.2.63" -> 1002063); null, wenn sie sich nicht lesen laesst ("web", leer). */
  function versionCode(v) {
    const m = /^(\d{1,4})\.(\d{1,3})\.(\d{1,3})(?:$|[-+])/.exec(String(v ?? '').trim());
    return m ? Number(m[1]) * 1e6 + Number(m[2]) * 1e3 + Number(m[3]) : null;
  }

  /** Die erste Version mit Neuerungen (Windows und Android gemeinsam). Profile, die schon vorher gespeichert waren, gelten als "bis zur Version davor gesehen". */
  const FIRST = versionCode('1.2.63');

  /**
   * Alle Neuerungen, in ihrer Rangfolge (die erste nennt die Kapsel). Nur, was ein Nutzer selbst tun oder sehen kann, keine Fehlerkorrekturen. Kennungen wie
   * in der Apple-App (immer mit "news-" vorn: daran erkennt createCenter die Art eines Eintrags); since: Version, mit der die Neuerung hier gemeldet wird;
   * symbol: Name in icons.js; target: wohin ein Klick fuehrt (profileEditor, movies, librariesSettings) oder null. Die Kurzbefehle am App-Symbol gibt es
   * nur in der Android-App.
   */
  const ITEMS = Object.freeze([
    Object.freeze({ id: 'news-133-chromecast', since: versionCode('1.2.133'), symbol: 'gcast', key: 'googleCast', target: null }),
    Object.freeze({ id: 'news-115-zwei-adressen', since: FIRST, symbol: 'globe', key: 'twoAddresses', target: 'profileEditor' }),
    Object.freeze({ id: 'news-115-buchstaben', since: FIRST, symbol: 'textformat', key: 'letters', target: 'movies' }),
    Object.freeze({ id: 'news-115-filter-merken', since: FIRST, symbol: 'filter', key: 'rememberFilters', target: 'librariesSettings' })
  ]);

  /** Eine Neuerung der App (Kennung "news-…"), keine Mitteilung zu Seerr ("seerr-…"). */
  const isNews = (id) => typeof id === 'string' && id.startsWith('news-');

  /** Die Neuerungen, die nach dem gesehenen Stand bis zu dieser Version kamen, in ihrer Rangfolge. */
  const due = (seenThrough, upTo, catalog = ITEMS) => catalog.filter((x) => x.since > seenThrough && x.since <= upTo);

  /** So viele entfernte Kennungen werden gemerkt (sie kommen nicht wieder). */
  const REMOVED_LIMIT = 100;

  const isObject = (v) => !!v && typeof v === 'object' && !Array.isArray(v);
  const ISO = (v) => (typeof v === 'string' && !Number.isNaN(Date.parse(v)) ? new Date(Date.parse(v)).toISOString() : null);
  const strings = (v) => (Array.isArray(v) ? v.filter((x) => typeof x === 'string' && x).map((x) => x.slice(0, 120)) : []);

  function readEntry(x) {
    if (!isObject(x) || !isNews(x.id)) return null;
    const date = ISO(x.date);
    return date ? { id: x.id.slice(0, 120), date, read: x.read === true } : null;
  }

  /**
   * Die Neuerungen eines Profils (AppNewsStore der Apple-App): bis zu welcher Version es sie bekommen hat (seenThrough, null = noch nie: ein neues Profil),
   * seine Eintraege in der Reihenfolge der Lieferung, die Kennungen der letzten Lieferung, fuer die die Kapsel noch aussteht (announce), und entfernte
   * Kennungen. text: die gespeicherte Fassung (JSON) oder null; je Feld tolerant gelesen (ein unlesbarer Eintrag verwirft nicht den ganzen Speicher).
   * Aendernde Aufrufe liefern, ob sich etwas geaendert hat.
   */
  function createStore(text = null) {
    let raw = null;
    try {
      raw = text ? JSON.parse(String(text)) : null;
    } catch {
      raw = null;
    }
    const data = { seenThrough: null, entries: [], announce: [], removed: [] };
    if (isObject(raw)) {
      data.seenThrough = Number.isInteger(raw.seenThrough) && raw.seenThrough >= 0 ? raw.seenThrough : null;
      const seen = new Set();
      data.entries = (Array.isArray(raw.entries) ? raw.entries : []).map(readEntry).filter((x) => x && !seen.has(x.id) && seen.add(x.id));
      data.announce = strings(raw.announce);
      data.removed = strings(raw.removed).slice(-REMOVED_LIMIT);
    }
    const dropAnnounce = (id) => {
      const before = data.announce.length;
      data.announce = data.announce.filter((x) => x !== id);
      return data.announce.length !== before;
    };
    return {
      get seenThrough() {
        return data.seenThrough;
      },
      get entries() {
        return data.entries.map((x) => ({ ...x }));
      },
      get announce() {
        return [...data.announce];
      },
      /**
       * Nimmt die faelligen Neuerungen auf (ungelesen, mit der Zeit now) und liefert die neuen. Ein Profil ohne gesehenen Stand ist neu: es bekommt keine,
       * nur den Stand der App. Was schon da ist oder entfernt wurde, kommt nicht dazu. Ohne lesbare Version (build null) bleibt alles, wie es ist.
       */
      deliver({ build, now = Date.now(), catalog = ITEMS } = {}) {
        if (!Number.isInteger(build)) return [];
        if (data.seenThrough === null) {
          data.seenThrough = build;
          return [];
        }
        const known = new Set([...data.entries.map((x) => x.id), ...data.removed]);
        const fresh = due(data.seenThrough, build, catalog).filter((x) => !known.has(x.id));
        data.seenThrough = Math.max(data.seenThrough, build);
        if (fresh.length) {
          const date = new Date(now).toISOString();
          data.entries.push(...fresh.map((x) => ({ id: x.id, date, read: false })));
          data.announce = fresh.map((x) => x.id);
        }
        return fresh;
      },
      /** Erster Start einer Version mit Neuerungen: ein schon gespeichertes Profil ohne Stand kommt von einer aelteren Version. */
      prepare(seenThrough = FIRST - 1) {
        if (data.seenThrough !== null) return false;
        data.seenThrough = seenThrough;
        return true;
      },
      markRead(id, read = true) {
        const x = data.entries.find((n) => n.id === id);
        if (!x) return false;
        const changed = x.read !== !!read;
        x.read = !!read;
        return (read && dropAnnounce(id)) || changed;
      },
      markAllRead() {
        const changed = data.entries.some((x) => !x.read) || data.announce.length > 0;
        for (const x of data.entries) x.read = true;
        data.announce = [];
        return changed;
      },
      remove(id) {
        const i = data.entries.findIndex((x) => x.id === id);
        if (i < 0) return false;
        data.entries.splice(i, 1);
        dropAnnounce(id);
        data.removed = [...data.removed, id].slice(-REMOVED_LIMIT);
        return true;
      },
      removeAll() {
        if (!data.entries.length && !data.announce.length) return false;
        data.removed = [...data.removed, ...data.entries.map((x) => x.id)].slice(-REMOVED_LIMIT);
        data.entries = [];
        data.announce = [];
        return true;
      },
      /** Die Kapsel ist erschienen: sie kommt fuer diese Lieferung nicht wieder (auch nicht nach einem Neustart). */
      announced() {
        if (!data.announce.length) return false;
        data.announce = [];
        return true;
      },
      serialize() {
        return JSON.stringify(data);
      }
    };
  }

  /**
   * Was die Kapsel nennt: aus der letzten Lieferung, was davon noch ungelesen ist und die App noch kennt, in der Rangfolge der Liste (Kennungen). Die
   * Oberflaeche schreibt daraus "Neu: <erste> · +N".
   */
  function pendingAnnouncement(store, catalog = ITEMS) {
    if (!store) return [];
    const pending = new Set(store.announce);
    const unread = new Set(store.entries.filter((x) => !x.read).map((x) => x.id));
    return catalog.filter((x) => pending.has(x.id) && unread.has(x.id)).map((x) => x.id);
  }

  const byId = (id, catalog = ITEMS) => catalog.find((x) => x.id === id) || null;

  /**
   * Steht der Hinweis "Verbunden über …" noch aus (Apple BottomCapsule.addressPending)? Er ist bereitgestellt, oder die Verbindungspruefung von Start
   * oder Profilwechsel laeuft noch fuer ein Profil mit zweiter Adresse (nur fuer ein solches gibt es ihn). Ein Profil ohne zweite Adresse wartet auf nichts.
   */
  const addressPending = ({ notice = false, checkRunning = false, alternate = false } = {}) => !!notice || (!!checkRunning && !!alternate);

  /**
   * Was mit der Kapsel "Neu: …" geschieht (Apple BottomCapsule.newsNotice): 'show' oder 'wait'. Sie erscheint einmal je Profil und Update und entfaellt
   * nicht, bevor sie erschienen ist (eine Neuerung gilt nicht nur dem Moment): sie wartet auf das Ende der Startanimation, auf einen anderen Hinweis, auf
   * "Verbunden über …" (der zuerst kommt) und auf den geschlossenen Player. Beginnt eine Wiedergabe, waehrend sie steht, weicht sie; die Neuerungen
   * bleiben ungelesen mit Punkt.
   */
  const capsuleStep = ({ splash = false, otherNotice = false, addressPending: address = false, playing = false } = {}) =>
    splash || otherNotice || address || playing ? 'wait' : 'show';

  return { versionCode, FIRST, ITEMS, REMOVED_LIMIT, isNews, due, createStore, pendingAnnouncement, byId, addressPending, capsuleStep };
});
