'use strict';

const { isConnectionError } = require('../shared/connection-trouble');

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

/** Pausen (ms) fuer alles, was Zeit hat, weil ein Titel schon laeuft; schliesslich jede Minute. */
function* sideWaits() {
  yield* [3000, 10000, 30000];
  for (;;) yield 60000;
}

/** Holt, was zu einem laufenden Titel gehoert: bei einer Stoerung der Verbindung oder des Servers fragt es mit den Pausen waits weiter, solange er laeuft (wanted). */
const askWhile = (ask, wanted, waits = sideWaits()) => askAgain(ask, { waits, again: (e) => isConnectionError(e) || e.status >= 500, wanted });

module.exports = { askAgain, askWhile, sideWaits };
