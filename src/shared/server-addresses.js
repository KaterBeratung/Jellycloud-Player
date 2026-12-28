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

  const plain = (id) => String(id ?? '').replace(/-/g, '').toLowerCase();
  /** Dieselbe Kennung eines Servers oder Kontos, mit oder ohne Bindestriche, gross oder klein; eine leere gleicht keiner. */
  const sameId = (a, b) => !!plain(a) && plain(a) === plain(b);

  /**
   * Einfache, gleichmaessige 53-Bit-Pruefsumme (cyrb53) als 12 Hex-Zeichen, kein Sicherheitsmerkmal: Kennung eines Profils in der Web-Fassung (jc-web.js) und
   * Besitzer der gemerkten Anfragen (views/seerr-rows.js), dort statt der Adresse und des Kontos.
   */
  function digest(text) {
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

  /** Ist url eine der beiden Adressen eines Eintrags ({ url, alternateUrl }: ein Profil oder sein Seerr)? */
  const belongs = (url, s) => same(url, s.url) || (!!s.alternateUrl && same(url, s.alternateUrl));

  /**
   * Die Adressen eines Eintrags, nachdem asked auf found umleitete (der Server hat inzwischen auf https umgestellt): das Ziel tritt an ihre Stelle, statt eine
   * weitere zu werden. Fallen beide zusammen, bleibt eine.
   */
  function redirected({ url, alternateUrl = '' }, asked, found) {
    const now = (address) => (address && same(address, asked) ? found : address);
    return { url: now(url), alternateUrl: same(now(url), now(alternateUrl)) ? '' : now(alternateUrl) };
  }

  /**
   * Leitet from beim selben Rechner auf to um (auf https oder einen anderen Port; nie von https auf http)? Nur dann geht eine Sitzung mit, deren Dienst sich
   * am Ziel nicht ausweisen kann: Seerr nennt ohne Anmeldung keine Kennung. Ein Browser haelt es mit seinen Cookies ebenso.
   */
  function sameHost(from, to) {
    const [a, b] = [new URL(from), new URL(to)];
    return a.hostname === b.hostname && (b.protocol === 'https:' || a.protocol === b.protocol);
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

  /** Adresse ohne Schema und schliessenden Schraegstrich ("192.0.2.10:8096"), wie StoredAccount.address der Apple-App. */
  function bare(url) {
    return String(url ?? '').trim().replace(/^https?:\/\//i, '').replace(/\/+$/, '');
  }

  /**
   * Welche Adresse ein Profil zeigt (Apple 115.9, Profilmenue, Einstellungen): mit zweiter Adresse die, ueber die die App gerade verbunden ist;
   * ohne zweite Adresse, ohne Verbindung (used leer) oder bei einer fremden Adresse die des Profils.
   */
  function shown(used, primary, alternate) {
    if (!used || !alternate || same(primary, alternate) || !same(used, alternate)) return primary;
    return alternate;
  }

  /**
   * Der Hinweis "Verbunden über <Adresse> (intern|extern)" (Apple 115.9): nur fuer Profile mit zweiter Adresse; die Adresse des Profils heisst
   * "intern", die zweite "extern". null, wenn used keine der beiden ist.
   * @returns {{kind:'internal'|'external', address:string}|null}
   */
  function notice(used, primary, alternate) {
    if (!used || !alternate || same(primary, alternate)) return null;
    if (same(used, primary)) return { kind: 'internal', address: bare(used) };
    if (same(used, alternate)) return { kind: 'external', address: bare(used) };
    return null;
  }

  /**
   * Umbruchstellen ohne Breite (U+200B) nach Punkt und Schraegstrich und vor dem Doppelpunkt eines Ports (Apple AddressText.breakable): eine lange
   * Domain bricht an ihren Teilen um statt mitten in einem, der Port bleibt ganz. Sichtbar aendert sich nichts.
   */
  function breakable(address) {
    const chars = [...String(address ?? '')];
    let out = '';
    chars.forEach((c, i) => {
      if (c === ':' && /[0-9]/.test(chars[i + 1] ?? '')) out += '​';
      out += c;
      if (c === '.' || c === '/') out += '​';
    });
    return out;
  }

  /**
   * Was mit dem bereitgestellten Hinweis "Verbunden über …" geschieht (Apple BottomCapsule.addressNotice): er gilt dem Moment der Verbindung; spielt der
   * Player, entfaellt er (er wartet nicht darauf, dass er geht); waehrend der Startanimation und solange ein anderer Hinweis steht, wartet er. Steht "Auf
   * diesem Gerät fortsetzen", kommt er trotzdem: bis 1.2.128 entfiel er dann, und die App wechselte die Adresse, ohne es zu sagen.
   * @returns {'wait'|'show'|'drop'}
   */
  function noticeStep({ splash = false, otherNotice = false, playing = false } = {}) {
    if (playing) return 'drop';
    return splash || otherNotice ? 'wait' : 'show';
  }

  return { CHECK_MS, TRY_FAILED_MS, TRY_RETURN_MS, same, sameId, digest, belongs, redirected, sameHost, start, other, bare, shown, notice, breakable, noticeStep };
});
