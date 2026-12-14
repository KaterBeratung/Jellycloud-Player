/* Gemeinsames Modul: was oben rechts auf dem Bild einer Karte steht (Apple 119.22). Gesehen der Haken; bei Serien, Staffeln und Sammlungen die Zahl
   der ungesehenen Folgen bzw. Titel; auf Plakaten eines angefangenen Titels ein Ring mit dem Fortschritt; sonst nichts. Nie Haken und Ring zugleich.
   Den Ring bekommen nur Stellen ohne Balken (Plakate, Top 10) und nur Titel ohne Folgen: Serien, Staffeln, Sammlungen und Folgen nicht. Der Fortschritt
   kommt wie beim Balken der breiten Karte aus PlayedPercentage, ueber 0 und unter 100. Laeuft als CommonJS (Tests) und als klassisches Skript
   (window.JCCardCorner). Vorlage: CardCorner in Jellycloud/Design/CardRing.swift der Apple-App (Build 119). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCCardCorner = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  const GROUPS = ['Series', 'Season', 'BoxSet'];

  /** Fortschritt eines angefangenen Titels in Prozent (ueber 0 und unter 100), sonst null: Quelle und Schwelle von Balken und Ring. */
  function startedPercent(item) {
    const p = item && item.UserData && item.UserData.PlayedPercentage;
    return typeof p === 'number' && p > 0 && p < 100 ? p : null;
  }

  /**
   * Die Ecke einer Karte: { kind: 'played' } | { kind: 'unplayed', count } | { kind: 'progress', percent } | { kind: 'empty' }.
   * ring: die Stelle hat keinen Balken (Plakat, Top 10) und zeigt einen angefangenen Titel als Ring.
   */
  function of(item, ring) {
    const u = (item && item.UserData) || {};
    if (u.Played === true) return { kind: 'played' };
    if (GROUPS.includes(item && item.Type)) return u.UnplayedItemCount > 0 ? { kind: 'unplayed', count: u.UnplayedItemCount } : { kind: 'empty' };
    const percent = ring && item.Type !== 'Episode' ? startedPercent(item) : null;
    return percent === null ? { kind: 'empty' } : { kind: 'progress', percent };
  }

  /** Die Zahl, die die Bedienungshilfen zum Fortschritt nennen ("45 Prozent gesehen"): ganze Prozent, mindestens 1. */
  const spokenPercent = (percent) => Math.max(1, Math.floor(percent));

  return { startedPercent, of, spokenPercent };
});
