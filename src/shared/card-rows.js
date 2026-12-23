/* Gemeinsames Modul: Regeln der waagerechten Kartenreihen (Apple Build 147). Wohin ein Klick auf einen Pfeil der Reihe blaettert (147.2, RowPaging der
   Apple-App): an Kartenkanten, nie mehr als ein Fenster, keine Karte uebersprungen. Wie weit eine Reiterzeile rueckt, damit der gewaehlte Reiter ganz im Bild steht (reveal). Und in welchem Abstand die Karten einer Reihe auftreten (147.1,
   RiseRule): eine breite Reihe braucht nicht laenger als eine schmale. Nur Zahlen, keine Oberflaeche; laeuft als CommonJS (Tests) und als klassisches
   Skript (window.JCCardRows). Die Android-App rechnet den Auftritt ebenso (design/Motion.kt, RiseRule). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCCardRows = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  /** Spielraum fuer Rundung: ein Bruchteil eines Bildpunkts ist kein Rest, zu dem man blaettern koennte. */
  const SLACK = 1;

  /** Der weiteste Versatz einer Reihe. extent: { offset, viewport, content } in Bildpunkten (Versatz, sichtbare Breite, Breite des Inhalts). */
  const endOf = (extent) => Math.max(0, extent.content - extent.viewport);

  /** In welche Richtung es weitergeht: nur dort steht ein Pfeil. Passt die Reihe ganz ins Fenster, gibt es keinen. */
  function reach(extent) {
    return { back: extent.offset > SLACK, forward: extent.offset < endOf(extent) - SLACK };
  }

  const isCard = (c) => c && Number.isFinite(c.start) && Number.isFinite(c.end) && c.end > c.start;

  /**
   * Ziel eines Klicks auf einen Pfeil: der neue Versatz der Reihe.
   * Vor: die erste Karte, die rechts nicht ganz zu sehen war, steht danach links am Rand der Reihe. Zurueck: die letzte Karte, die links nicht ganz zu
   * sehen war, ist danach ganz zu sehen, und links steht wieder eine Kartenkante. Bleibt nach einem Schritt vor nur der leere Rand hinter der letzten
   * Karte, geht es gleich ans Ende. Ohne Karten oder mit einer Karte, die breiter ist als das Fenster: eine Fensterbreite.
   * @param {boolean} forward nach rechts
   * @param {{offset:number, viewport:number, content:number}} extent offset: der Versatz, von dem der Klick ausgeht (laeuft eine Bewegung, ihr Ziel)
   * @param {{start:number, end:number}[]} cards linke und rechte Kante jeder Karte im Inhalt; die erste beginnt hinter dem Rand der Reihe
   * @param {number} [cover] so viel verdecken die Pfeile an beiden Raendern: was darunter liegt, war nicht ganz zu sehen und steht nach dem Blaettern frei
   */
  function target(forward, extent, cards, cover = 0) {
    const { offset, viewport } = extent;
    const end = endOf(extent);
    const page = forward ? viewport : -viewport;
    const list = (cards || []).filter(isCard).sort((a, b) => a.start - b.start);
    let goal = offset + page;
    if (list.length) {
      const lead = Math.max(list[0].start, cover); // der Rand der Reihe vor der ersten Karte: dort steht nach dem Blaettern eine Kartenkante
      const edgeOf = (c) => c.start - lead;
      let edge = null;
      if (forward) {
        const cut = list.find((c) => c.end > offset + viewport - cover + SLACK);
        if (cut) edge = edgeOf(cut);
      } else {
        const hidden = list.findLast((c) => edgeOf(c) < offset - SLACK);
        if (hidden) {
          const least = hidden.end - viewport + cover; // weiter zurueck, und sie stuende rechts wieder ueber
          const snap = list.find((c) => edgeOf(c) >= least - SLACK && edgeOf(c) < offset - SLACK);
          edge = snap ? edgeOf(snap) : least;
        }
      }
      if (edge !== null) goal = edge;
      if (forward ? goal <= offset + SLACK : goal >= offset - SLACK) goal = offset + page; // kein Fortschritt: eine Fensterbreite
      if (forward && end - goal <= lead) goal = end;
    }
    return Math.min(Math.max(goal, 0), end);
  }

  /**
   * Versatz, bei dem eine Karte ganz im Bild steht (der gewaehlte Reiter einer Reiterzeile). Steht sie es schon, bleibt die Reihe, wie sie ist; sonst rueckt sie
   * nur so weit wie noetig. inset: so viel Platz bleibt zu den Raendern der Reihe (dort liegen die Pfeile, und die naechste Karte schaut heraus). Ist die Karte
   * breiter als das Fenster, zaehlt ihr Anfang.
   */
  function reveal(extent, card, inset = 0) {
    if (!isCard(card)) return extent.offset;
    const least = card.end + inset - extent.viewport; // weiter links stuende sie rechts ueber
    const most = card.start - inset; // weiter rechts stuende sie links ueber
    const goal = Math.min(Math.max(extent.offset, least), most);
    return Math.min(Math.max(goal, 0), endOf(extent));
  }

  /** Abstand zwischen zwei Karten beim Auftritt einer Reihe, solange hoechstens acht im Bild stehen. */
  const RISE_STEP_MS = 35;
  const RISE_CARDS = 8;

  /** Karten, die beim Erscheinen einer Reihe im Bild stehen (aufgerundet, mindestens acht). card: Breite einer Karte, pad: Rand vor der ersten. */
  function rowCards(card, gap, pad, screen) {
    const pitch = card + gap;
    if (!(pitch > 0) || !(screen > 0)) return RISE_CARDS;
    return Math.max(RISE_CARDS, Math.ceil((screen - pad) / pitch));
  }

  /** Abstand zwischen zwei Karten: 35 ms; stehen mehr als acht im Bild, 280 ms geteilt durch ihre Zahl. */
  function riseStepMs(cards) {
    return (RISE_STEP_MS * RISE_CARDS) / Math.max(cards, RISE_CARDS);
  }

  return { SLACK, reach, target, reveal, RISE_STEP_MS, RISE_CARDS, rowCards, riseStepMs };
});
