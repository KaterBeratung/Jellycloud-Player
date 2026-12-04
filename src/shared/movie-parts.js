/* Gemeinsames Modul: die Teile eines Films aus mehreren Dateien (Jellyfin: "Film - part1.mkv", "Film - cd2.mkv" ...), in ihrer Reihenfolge. Beim Server ist
   jeder Teil ein eigener Eintrag mit eigener Laufzeit, eigener gemerkter Stelle und eigenem "Gesehen"; die Mediathek zeigt nur den ersten, und nur er nennt
   die Zahl der Teile (PartCount). Reine Regeln fuer Detailseite und Player. Laeuft als CommonJS (Tests, Hauptprozess) und als klassisches Skript
   (window.JCMovieParts). Vorlage: Jellycloud/Core/MovieParts.swift der Apple-App (Build 109, 109.7). Eintraege in der Form von Jellyfin. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCMovieParts = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  const seconds = (ticks) => (Number.isFinite(Number(ticks)) && Number(ticks) > 0 ? Number(ticks) / 1e7 : null);
  const resumeOf = (item) => seconds(item && item.UserData && item.UserData.PlaybackPositionTicks);
  const playedOf = (item) => !!(item && item.UserData && item.UserData.Played);

  /** Hat der Eintrag weitere Teile beim Server? Nur der erste Teil eines Films nennt ihre Zahl. */
  function hasParts(item) {
    return !!item && item.Type === 'Movie' && Number(item.PartCount) > 1;
  }

  /**
   * Die Teile eines Films, der erste ist der Eintrag der Mediathek; null, wenn es keine weiteren gibt (ein gewoehnlicher Film).
   * @param {object} first Eintrag der Mediathek
   * @param {object[]} additional die weiteren Teile (/Videos/<Id>/AdditionalParts)
   */
  function create(first, additional) {
    const more = Array.isArray(additional) ? additional.filter((p) => p && typeof p === 'object' && p.Id) : [];
    if (!first || !first.Id || !more.length) return null;
    const parts = [first, ...more];

    /** Laufzeit des ganzen Films in Sekunden; null, wenn sie fuer einen Teil fehlt (sonst stuende die eines Teils als die des Films da). */
    const totalSeconds = (() => {
      const all = parts.map((p) => seconds(p.RunTimeTicks));
      return all.some((s) => s === null) ? null : all.reduce((a, b) => a + b, 0);
    })();

    /**
     * Der Teil, in dem "Abspielen" beginnt: der mit einer gemerkten Stelle (tragen mehrere eine, der zuletzt gespielte; ohne Datum der spaeteste); sonst
     * der erste noch nicht gesehene nach schon gesehenen; sonst der erste.
     */
    const resumeIndex = (() => {
      const started = parts.map((p, i) => i).filter((i) => resumeOf(parts[i]) !== null);
      if (started.length) {
        // ISO-Daten gleicher Form ordnen sich als Text wie als Zeit; bei gleichem Datum gilt der spaetere Teil
        const date = (i) => String((parts[i].UserData && parts[i].UserData.LastPlayedDate) || '');
        return started.reduce((best, i) => (date(i) > date(best) || (date(i) === date(best) && i > best) ? i : best));
      }
      const open = parts.findIndex((p) => !playedOf(p));
      return open > 0 ? open : 0;
    })();

    return {
      parts,
      count: parts.length,
      totalSeconds,
      resumeIndex,
      /** Die Teile, die nach einem Teil noch kommen: sie spielen danach von selbst weiter. */
      following: (index) => (Number.isInteger(index) && index + 1 < parts.length ? parts.slice(Math.max(0, index + 1)) : []),
      /** Gueltiger Teil zu einer Wahl (keine oder ausserhalb: der Teil, in dem es weitergeht). */
      indexFor: (chosen) => (Number.isInteger(chosen) && chosen >= 0 && chosen < parts.length ? chosen : resumeIndex),
      /**
       * Restzeit ab einem Teil bis zum Ende des Films in Sekunden (fuer "Endet um"): der Rest dieses Teils und alle spaeteren; null, wenn eine Laufzeit fehlt.
       */
      remainingFrom: (index) => {
        const i = Number.isInteger(index) && index >= 0 && index < parts.length ? index : 0;
        let sum = 0;
        for (let n = i; n < parts.length; n++) {
          const s = seconds(parts[n].RunTimeTicks);
          if (s === null) return null;
          sum += n === i ? Math.max(0, s - (resumeOf(parts[n]) || 0)) : s;
        }
        return sum;
      }
    };
  }

  return { hasParts, create };
});
