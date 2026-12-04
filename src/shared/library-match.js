/* Gemeinsames Modul: woran sich ein Titel von Seerr in der Mediathek des Jellyfin-Servers wiederfinden laesst, und in welcher Reihenfolge (vom
   sichersten Weg zum unsichersten; der naechste nur, wenn der davor nichts fand): die Kennung des Eintrags, die Seerr nach seinem Abgleich selbst fuehrt
   (mediaInfo.jellyfinMediaId), die TMDB-, TVDB- und IMDb-Nummer in den Metadaten, zuletzt Name und Jahr (nur bei genau einem Treffer). Jede Antwort
   des Servers wird am Eintrag nachgeprueft (Art, Kennung, Name): ein Server, der einen Filter nicht beachtet, liefert beliebige Eintraege.
   Reine Regeln; die Anfragen stellt die Seite eines Seerr-Titels. Vorlage: Jellycloud/Core/SeerrLibraryMatch.swift der Apple-App (Build 109, 109.4).
   Laeuft als CommonJS (Tests) und als klassisches Skript (window.JCLibraryMatch); braucht src/shared/external-links.js (providerId). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(require('./external-links'));
  else root.JCLibraryMatch = factory(root.JCExternalLinks);
})(typeof self !== 'undefined' ? self : this, function (Links) {
  'use strict';

  /**
   * Alle Wege der Reihe nach. title: { tmdbId, title, year } des Seerr-Titels; ids: { jellyfinId, imdb, tvdb } aus seinen Einzelheiten (fehlen sie, entfallen
   * diese Wege). Ein Weg: { by: 'jellyfinId', id } | { by: 'provider', name, value } | { by: 'title', title, year }.
   */
  function steps(title, ids) {
    const t = title || {};
    const i = ids || {};
    const out = [];
    if (typeof i.jellyfinId === 'string' && i.jellyfinId) out.push({ by: 'jellyfinId', id: i.jellyfinId });
    out.push(...quick(t));
    if (Number.isInteger(i.tvdb) && i.tvdb > 0) out.push({ by: 'provider', name: 'tvdb', value: String(i.tvdb) });
    if (typeof i.imdb === 'string' && i.imdb) out.push({ by: 'provider', name: 'imdb', value: i.imdb });
    if (typeof t.title === 'string' && t.title.trim()) out.push({ by: 'title', title: t.title, year: Number.isInteger(t.year) ? t.year : null });
    return out;
  }

  /** Der schnelle Weg, schon bevor Seerr die Einzelheiten geliefert hat: die TMDB-Nummer (eine Anfrage). */
  function quick(title) {
    const n = Number(title && title.tmdbId);
    return Number.isInteger(n) && n > 0 ? [{ by: 'provider', name: 'tmdb', value: String(n) }] : [];
  }

  /** Die uebrigen Wege, wenn der schnelle nichts fand (nur fuer Titel, die Seerr vorhanden nennt; sonst gibt es nichts zu finden). */
  const remaining = (title, ids) => steps(title, ids).filter((s) => !(s.by === 'provider' && s.name === 'tmdb'));

  /** Widerspricht die TMDB-Nummer des Eintrags der von Seerr? Ohne Nummer am Eintrag kein Widerspruch. */
  function tmdbAgrees(item, tmdbId) {
    const own = Links.providerId(item, 'tmdb');
    return !own || own === String(tmdbId);
  }

  const plain = (text) => String(text || '').normalize('NFD').replace(/\p{M}+/gu, '').toLowerCase().trim();

  /**
   * Passt ein Eintrag zu Name und Jahr? Der Name genau (ohne Gross- und Kleinschreibung, Akzente und Randzeichen), das Jahr hoechstens um eins verschoben
   * (Erstauffuehrung und Jahr der Produktion weichen oft um eins ab); ohne Jahr bei Seerr zaehlt nur der Name.
   */
  function titleMatches(item, title, year) {
    if (!item || typeof item.Name !== 'string' || plain(item.Name) !== plain(title)) return false;
    const own = Number.isInteger(item.ProductionYear) ? item.ProductionYear : null;
    if (year === null || year === undefined) return true;
    return own !== null && Math.abs(year - own) <= 1;
  }

  /**
   * Was eine Antwort des Servers zu einem Weg ergibt: der passende Eintrag oder null. items: die gelieferten Eintraege (beim Weg "jellyfinId" der eine);
   * movie: Film (sonst Serie); tmdbId: die Nummer bei Seerr (gegen gleichnamige Titel mit anderer Nummer).
   */
  function pick(step, items, { movie, tmdbId }) {
    const type = movie ? 'Movie' : 'Series';
    const list = (Array.isArray(items) ? items : [items]).filter((x) => x && x.Type === type);
    if (step.by === 'jellyfinId') return list.find((x) => x.Id === step.id) ?? null;
    if (step.by === 'provider') return list.find((x) => Links.providerId(x, step.name).toLowerCase() === step.value.toLowerCase()) ?? null;
    const matches = list.filter((x) => titleMatches(x, step.title, step.year) && tmdbAgrees(x, tmdbId));
    return matches.length === 1 ? matches[0] : null; // mehrere gleichnamige: kein sicherer Treffer
  }

  /** Kurz fuer das Protokoll. */
  const logText = (step) => (step.by === 'jellyfinId' ? 'Kennung von Seerr' : step.by === 'provider' ? `${step.name.toUpperCase()}-Nummer` : 'Name und Jahr');

  return { steps, quick, remaining, tmdbAgrees, titleMatches, pick, logText };
});
