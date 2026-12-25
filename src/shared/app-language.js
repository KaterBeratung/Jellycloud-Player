/* Gemeinsames Modul: die Sprache der App fuer Meldungen, die ausserhalb der Oberflaeche entstehen (Server, Seerr, Player, Taskleiste). Gegenstueck zu
   UiLanguage.kt der Android-App. Die Oberflaeche hat ihr eigenes Woerterbuch (js/i18n.js) und zeigt diese Meldungen so, wie sie ankommen; bis 1.2.126
   standen sie auch auf Englisch in Deutsch da. Die Rueckseite (backend.js) setzt die Sprache beim Start und bei jeder Aenderung der Einstellung.
   Laeuft als CommonJS (Hauptprozess, Tests) und als klassisches Skript (window.JCAppLanguage). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCAppLanguage = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  let code = 'de';

  return {
    /** "de" oder "en". */
    get code() {
      return code;
    },
    /** @param {string} locale "de-DE", "en" ...; alles ausser Deutsch ist Englisch (wie setLocale der Oberflaeche) */
    set(locale) {
      code = String(locale || 'de').slice(0, 2).toLowerCase() === 'de' ? 'de' : 'en';
    },
    /** Eine Meldung in der Sprache der App. */
    text: (de, en) => (code === 'de' ? de : en)
  };
});
