/* Gemeinsames Modul: die Seite eines Titels bei IMDb und TMDB, aus den Kennungen, die der Server zum Eintrag nennt (ProviderIds), bzw. aus den Nummern
   eines Titels von Seerr. Nur Adressen: die App fragt dort nichts ab, ein Klick oeffnet die Seite im Browser. Lieber kein Link als ein falscher.
   Vorlage: Jellycloud/Core/ExternalLinks.swift der Apple-App (Build 112.9, im Block "Informationen" seit 112.31).
   Laeuft als CommonJS (Tests) und als klassisches Skript (window.JCExternalLinks). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCExternalLinks = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  const IMDB = /^tt\d+$/;
  const DIGITS = /^\d+$/;

  /** Kennung eines Anbieters aus ProviderIds; Jellyfin schreibt "Imdb", "Tmdb", "Tvdb", andere Stellen auch klein. Leer, wenn keine da ist. */
  function providerId(item, name) {
    const ids = item && item.ProviderIds && typeof item.ProviderIds === 'object' ? item.ProviderIds : {};
    const key = Object.keys(ids).find((k) => k.toLowerCase() === name);
    const v = key === undefined ? null : ids[key];
    return typeof v === 'string' ? v.trim() : typeof v === 'number' && Number.isFinite(v) ? String(v) : '';
  }

  function make(imdb, tmdb, series) {
    const out = [];
    if (IMDB.test(imdb)) out.push({ site: 'imdb', label: 'IMDb', url: `https://www.imdb.com/title/${imdb}/` });
    if (DIGITS.test(tmdb)) out.push({ site: 'tmdb', label: 'TMDB', url: `https://www.themoviedb.org/${series ? 'tv' : 'movie'}/${tmdb}` });
    return out;
  }

  /** Ein Eintrag der Mediathek: IMDb fuer Filme, Serien und Folgen; TMDB fuer Filme und Serien (die Nummer einer Folge fuehrt zu keiner eigenen Seite). */
  function forItem(item) {
    const type = item && item.Type;
    const series = type === 'Series';
    return make(['Movie', 'Series', 'Episode'].includes(type) ? providerId(item, 'imdb') : '', type === 'Movie' || series ? providerId(item, 'tmdb') : '', series);
  }

  /** Ein Titel von Seerr: die TMDB-Nummer traegt jeder, die IMDb-Kennung nennen erst die Einzelheiten. */
  function forSeerr({ mediaType, tmdbId, imdb } = {}) {
    const n = Number(tmdbId);
    return make(typeof imdb === 'string' ? imdb.trim() : '', Number.isInteger(n) && n > 0 ? String(n) : '', mediaType === 'tv');
  }

  /**
   * Die Seite eines Titels bei Seerr selbst ("In Seerr oeffnen"): `<Adresse>/movie/<TMDB-Nummer>` bzw. `/tv/<...>`. base: die Adresse, ueber die Seerr
   * gerade antwortet; ein Unterpfad bleibt, ein Schraegstrich am Ende stoert nicht. Nur http und https, nie Zugangsdaten oder Zusaetze der Adresse;
   * sonst null.
   */
  function seerrPage(base, { mediaType, tmdbId } = {}) {
    const n = Number(tmdbId);
    if (!Number.isInteger(n) || n <= 0 || (mediaType !== 'movie' && mediaType !== 'tv')) return null;
    let url;
    try {
      url = new URL(String(base ?? '').trim());
    } catch {
      return null;
    }
    if (url.protocol !== 'http:' && url.protocol !== 'https:') return null;
    return `${url.origin}${url.pathname.replace(/\/+$/, '')}/${mediaType}/${n}`;
  }

  return { forItem, forSeerr, seerrPage, providerId };
});
