/* Gemeinsames Modul: Live-Aktualisierung (Apple 116.12, Core/LiveUpdates.swift `LiveRefresh`). Solange die Hauptansicht steht und die App vorne ist,
   haelt sie eine Verbindung zum Jellyfin-Server offen (`/socket` ohne Steuerung, src/shared/remote-channel.js) und hoert auf Aenderungen der Mediathek
   und des Spielstands. Die Meldung selbst laedt nichts: sie stoesst dasselbe stille Nachladen der offenen Seiten an wie der Takt bei offener App.
   - Nie sofort: ein Scan des Servers meldet in Schueben, und ein Titel ist erst nach seinen Metadaten vollstaendig (SETTLE_MS).
   - Nie dauernd: zwischen zwei Nachladen liegt ein Mindestabstand. Spielt ein anderes Geraet, meldet Jellyfin den Spielstand alle paar Sekunden; die
     Seiten laden dann hoechstens einmal je USER_DATA_GAP_MS nach.
   - Nie unter dem Player und nie im Hintergrund: der Anlass wird gemerkt und danach einmal nachgeholt (Windows: actions.js contentChanged). Bis 1.2.128
     ging er verloren: nach dem Player frischt nur der gespielte Eintrag auf, nach einer Pause unter 20 s gar nichts.
   Der Takt jede Viertelstunde (notifications.js reloadsContent) bleibt als Rueckfall: fuer Server, deren Proxy keine WebSockets durchreicht, und fuer
   Seerr, das keine solche Verbindung hat. Android: core/LiveRefresh.kt. */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.JCLiveRefresh = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  /** Wartezeit nach einer Meldung, bevor nachgeladen wird. */
  const SETTLE_MS = 3000;
  /** Mindestabstand zwischen zwei Nachladen wegen der Mediathek. */
  const LIBRARY_GAP_MS = 10000;
  /** Mindestabstand zwischen zwei Nachladen wegen des Spielstands. */
  const USER_DATA_GAP_MS = 60000;

  /**
   * Millisekunden bis zum Nachladen. change: 'library' | 'userData'; sinceLastMs: seit dem letzten Nachladen der Inhalte, null: noch keines.
   */
  function delay(change, sinceLastMs) {
    const gap = change === 'library' ? LIBRARY_GAP_MS : USER_DATA_GAP_MS;
    if (sinceLastMs == null || !Number.isFinite(sinceLastMs)) return SETTLE_MS;
    return Math.max(SETTLE_MS, gap - Math.max(0, sinceLastMs));
  }

  /** Wird beim Ablauf der Wartezeit wirklich nachgeladen? */
  const reloads = ({ playerOpen = false, active = true } = {}) => !playerOpen && !!active;

  /**
   * Plant das Nachladen (wie AppModel.serverChanged der Apple-App): mehrere Meldungen in der Wartezeit ergeben ein Nachladen; eine Meldung, die frueher
   * nachladen darf als das schon geplante, zieht es vor. Kam in der Wartezeit etwas dazu (added), erfaehrt es onDue: dann lohnt auch der Abgleich der
   * Mitteilungen und Anfragen.
   * @param {object} o
   * @param {() => number|null} o.lastReload Zeitpunkt des letzten Nachladens der Inhalte (ms), null: noch keines
   * @param {(info:{added:boolean}) => void} o.onDue
   * @param {() => number} [o.now]
   */
  function createPlanner({ lastReload, onDue, now = Date.now, setTimer = setTimeout, clearTimer = clearTimeout }) {
    let timer = null;
    let due = null;
    let added = false;
    const cancel = () => {
      const planned = timer != null ? { added } : null;
      clearTimer(timer);
      timer = null;
      due = null;
      added = false;
      return planned;
    };
    return {
      /** Eine Meldung des Servers (parse: { change, added }). */
      note({ change, added: more = false } = {}) {
        if (change !== 'library' && change !== 'userData') return;
        const at = now();
        const last = lastReload();
        const next = at + delay(change, last == null ? null : at - last);
        if (change === 'library' && more) added = true;
        if (timer != null && due <= next) return;
        clearTimer(timer);
        due = next;
        timer = setTimer(() => {
          onDue(cancel());
        }, next - at);
      },
      /** Geplantes verwerfen (Verbindung zu, Abmeldung); liefert, was geplant war (wie onDue), sonst null. */
      cancel,
      /** Ist ein Nachladen geplant? */
      get pending() {
        return timer != null;
      }
    };
  }

  return { SETTLE_MS, LIBRARY_GAP_MS, USER_DATA_GAP_MS, delay, reloads, createPlanner };
});
