import { contentChanged, forgetMissedContent, lastContentReload } from './actions.js';

/**
 * Live-Aktualisierung (Apple 116.12, AppModel.followServerChanges): solange die Hauptansicht steht und das Fenster zu sehen ist, haelt der Hauptprozess
 * eine Verbindung zum Jellyfin-Server offen (src/main/main.js, ohne Steuerung) und meldet Aenderungen der Mediathek und des Spielstands. Die offenen Seiten
 * laden dann still nach wie im Takt bei offener App (actions.js contentChanged: nie unter dem Player und nie mit verdecktem Fenster, sondern danach), frueh
 * genug und nie zu oft (src/shared/live-refresh.js).
 * @returns {{ stop(): void }} beim Abbau der Huelle (Abmeldung, Profilwechsel): Verbindung zu, Geplantes verworfen
 */
export function followServerChanges() {
  const Live = window.JCLiveRefresh;
  if (!window.jc.liveFollow || !Live) return { stop() {} };
  const planner = Live.createPlanner({ lastReload: lastContentReload, onDue: contentChanged });
  const follow = () => {
    const visible = document.visibilityState === 'visible';
    const planned = visible ? null : planner.cancel();
    if (planned) contentChanged(planned); // gemerkt bis zur Rueckkehr
    window.jc.liveFollow(visible).catch(() => {});
  };
  const off = window.jc.onServerChange((c) => planner.note(c));
  document.addEventListener('visibilitychange', follow);
  follow();
  return {
    stop() {
      planner.cancel();
      forgetMissedContent();
      off?.();
      document.removeEventListener('visibilitychange', follow);
      window.jc.liveFollow(false).catch(() => {});
    }
  };
}
