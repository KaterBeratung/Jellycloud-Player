import { state } from './state.js';
import { contentChanged, lastContentReload } from './actions.js';
import { syncNotices } from './notices.js';

/**
 * Live-Aktualisierung (Apple 116.12, AppModel.followServerChanges): solange die Hauptansicht steht und das Fenster zu sehen ist, haelt der Hauptprozess
 * eine Verbindung zum Jellyfin-Server offen (src/main/main.js, ohne Steuerung) und meldet Aenderungen der Mediathek und des Spielstands. Die offenen Seiten
 * laden dann still nach wie im Takt bei offener App (actions.js contentChanged), frueh genug und nie zu oft (src/shared/live-refresh.js), nie unter dem
 * Player und nie mit verdecktem Fenster. Kam etwas dazu, gleichen auch Mitteilungen und wartende Anfragen ab: Neues in der Mediathek kann eine Anfrage
 * erfuellt haben (Seerr gleicht selbst erst nach seinem naechsten Lauf ab).
 * @param {{ onAdded?: () => void }} [o] onAdded: wartende Anfragen neu zaehlen (Zahl am Reiter)
 * @returns {{ stop(): void }} beim Abbau der Huelle (Abmeldung, Profilwechsel): Verbindung zu, Geplantes verworfen
 */
export function followServerChanges({ onAdded } = {}) {
  const Live = window.JCLiveRefresh;
  if (!window.jc.liveFollow || !Live) return { stop() {} };
  const planner = Live.createPlanner({
    lastReload: lastContentReload,
    onDue: ({ added }) => {
      const html = document.documentElement;
      const playerOpen = html.classList.contains('playing') || html.classList.contains('is-starting');
      // Unter dem Player und mit verdecktem Fenster nicht: das Schliessen des Players laedt ohnehin neu
      if (!state.loggedIn || !Live.reloads({ playerOpen, active: document.visibilityState === 'visible' })) return;
      contentChanged();
      if (added) {
        syncNotices();
        onAdded?.();
      }
    }
  });
  const follow = () => {
    const visible = document.visibilityState === 'visible';
    if (!visible) planner.cancel();
    window.jc.liveFollow(visible).catch(() => {});
  };
  const off = window.jc.onServerChange((c) => planner.note(c));
  document.addEventListener('visibilitychange', follow);
  follow();
  return {
    stop() {
      planner.cancel();
      off?.();
      document.removeEventListener('visibilitychange', follow);
      window.jc.liveFollow(false).catch(() => {});
    }
  };
}
