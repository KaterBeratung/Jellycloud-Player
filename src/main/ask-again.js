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
  for (const wait of waits) {
    try {
      return await ask();
    } catch (e) {
      if (!again(e) || Date.now() - since + wait > within) throw e;
      await sleep(wait);
      if (!wanted()) throw e;
    }
  }
  return ask();
}

module.exports = { askAgain };
