/* Gemeinsames Modul: zwei Adressen eines Dienstes (Jellyfin-Server eines Profils, Seerr eines Profils), etwa zu Hause und unterwegs (Tailscale, VPN).
   Vorlage: Jellycloud/Core/ServerAddresses.swift der Apple-App (Build 113, 113.8 und 113.9). Hier stehen nur die Regeln; die Verbindung selbst wechselt
   die Rueckseite (src/shared/backend.js, adoptReachable...).
   Regeln:
   - Die erste Adresse (die interne) hat Vorrang: antwortet sie, gilt sie.
   - Antwortet die benutzte Adresse nicht, gilt die andere, wenn dort derselbe Dienst antwortet (Kennung des Servers bzw. dasselbe Seerr-Konto).
   - Die naechste Verbindung beginnt mit der Adresse, die zuletzt antwortete (kein Warten auf eine Adresse, die hier nicht geht).
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCServerAddresses). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCServerAddresses = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  /** Frist der Verbindungspruefung mit zweiter Adresse (statt 30 s): antwortet die benutzte nicht, kommt gleich die andere an die Reihe. */
  const CHECK_MS = 8000;
  /** Frist fuer den Versuch an der anderen Adresse: nach einem Ausfall 8 s, der stille Weg zurueck zur ersten 4 s. */
  const TRY_FAILED_MS = 8000;
  const TRY_RETURN_MS = 4000;

  const key = (url) => String(url ?? '').trim().toLowerCase().replace(/\/+$/, '');

  /** Dieselbe Adresse, ohne Ruecksicht auf Gross- und Kleinschreibung und schliessende Schraegstriche. */
  function same(a, b) {
    return key(a) === key(b);
  }

  /** Mit welcher Adresse eine Verbindung beginnt: der zuletzt erreichbaren, wenn sie noch die zweite des Profils ist, sonst der ersten. */
  function start(primary, alternate, last) {
    return alternate && last && same(last, alternate) ? alternate : primary;
  }

  /** Die jeweils andere Adresse; null ohne zweite Adresse (oder wenn sie dieselbe ist wie die erste). */
  function other(current, primary, alternate) {
    if (!alternate || same(primary, alternate)) return null;
    return same(current, alternate) ? primary : alternate;
  }

  return { CHECK_MS, TRY_FAILED_MS, TRY_RETURN_MS, same, start, other };
});
