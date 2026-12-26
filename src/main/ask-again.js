'use strict';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * Stellt eine Anfrage noch einmal, wenn sie an einer voruebergehenden Stoerung scheitert (kurzer Netzaussetzer, der Server startet gerade neu).
 * Scheitert sie endgueltig, wirft es den letzten Fehler.
 * @param {() => Promise<any>} ask
 * @param {object} o
 * @param {Iterable<number>} o.waits Pause (ms) vor jedem weiteren Versuch
 * @param {(e:Error) => boolean} o.again vergeht dieser Fehler von selbst?
 * @param {() => boolean} o.wanted braucht nach der Pause noch jemand die Antwort?
 * @param {number} [o.within] so lange (ms) nach der ersten Anfrage beginnt noch ein Versuch
 */
async function askAgain(ask, { waits, again, wanted, within = Infinity }) {
  const since = Date.now();
  const late = (wait = 0) => Date.now() - since + wait > within;
  for (const wait of waits) {
    try {
      return await ask();
    } catch (e) {
      if (!again(e) || late(wait)) throw e;
      await sleep(wait);
      if (!wanted() || late()) throw e; // schlief der Rechner, dauerte die Pause womoeglich Stunden
    }
  }
  return ask();
}

module.exports = { askAgain };
