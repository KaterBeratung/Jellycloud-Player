// Einstellungen > Mitteilungen (Plan P17 und P18, wie NotificationSettingsSection und SystemNotificationRows der Apple-App)
import { h, arrange } from '../dom.js';
import { t } from '../i18n.js';
import { state } from '../state.js';
import { setSwitch, toast, toggle } from '../ui.js';
import { applyNotices } from '../notices.js';
import { foot, group, groupWithFoot, linkRow, setting } from './settings-parts.js';

/** Arten der Mitteilungen in ihrer Reihenfolge; true: mit einem erklaerenden Satz. */
const KINDS = [
  ['available', true],
  ['partiallyAvailable', false],
  ['approved', false],
  ['declined', false],
  ['failed', false],
  ['newRequest', true]
];

/**
 * Je Profil und Seerr-Server: Hauptschalter (aus: kein Abgleich, kein Punkt; die Liste bleibt), darunter die Mitteilungen des Systems und die Arten einzeln;
 * "Neue Anfragen" nur fuer Konten, die alle Anfragen sehen. Ohne Seerr nur der Hinweis.
 * Mitteilungen des Systems: Standard aus; die Erlaubnis fragt die App erst beim Einschalten (Android ab 13), nie beim Start. Der Schalter ist der Wunsch fuer
 * dieses Profil, die Erlaubnis gilt fuer das Geraet: er steht nur auf "Ein", wenn beides stimmt; nimmt der Nutzer die Erlaubnis zurueck, bleibt der Wunsch
 * gemerkt (gibt er sie wieder, kommen die Mitteilungen ohne weiteren Schritt). Verweigert: der Weg in die Einstellungen des Systems und der Hinweis. Windows
 * sagt nicht, ob es sie zeigt: dort steht der Weg in seine Einstellungen bei eingeschaltetem Schalter.
 */
export function notificationsPanel(page) {
  const desktop = state.platform === 'desktop';
  const box = h('div', { class: 'settings-stack' });
  let data = null; // Stand der Rueckseite; preferences nennt auch schon, was gerade erst gespeichert wird
  let system = null; // { supported, permission: granted | denied | prompt | unknown | unsupported, settings }

  // Die Zeilen entstehen einmal, paint stellt sie nach dem Stand: so gleitet ein Schalter zu Ende, und der Fokus bleibt auf ihm
  const enabled = toggle(false, (on) => save({ enabled: on }), t('notify.title'));
  const enabledFoot = foot('');
  const main = groupWithFoot(null, enabledFoot, setting(t('notify.title'), t('notify.set.enabledDesc'), enabled));

  const systemOn = toggle(false, switchSystem, t('notify.sys.title'));
  const systemOpen = linkRow({
    ico: 'settings',
    label: t(desktop ? 'notify.sys.openDesktop' : 'notify.sys.open'),
    end: 'external',
    onclick: () => window.jc.notificationSystemSettings().catch((e) => toast(e.message, { type: 'error' }))
  });
  const systemFoot = foot('');
  const systemBlock = groupWithFoot(null, systemFoot, setting(t('notify.sys.title'), t(desktop ? 'notify.sys.descDesktop' : 'notify.sys.descMobile'), systemOn), systemOpen);

  const kinds = KINDS.map(([kind, explained]) => {
    const choose = (on) => {
      const others = data.preferences.kinds.filter((k) => k !== kind);
      save({ kinds: on ? [...others, kind] : others });
    };
    const sw = toggle(false, choose, t(`notify.kind.${kind}`));
    return { kind, sw, row: setting(t(`notify.kind.${kind}`), explained ? t(`notify.kind.${kind}Desc`) : null, sw) };
  });
  const kindsBlock = group(t('notify.set.kindsHead'), kinds.map(({ row }) => row));
  const withoutSeerr = groupWithFoot(null, foot(t('notify.set.noSeerr')), linkRow({ ico: 'plus', label: t('set.sec.seerr'), href: '#/settings/seerr' }));

  function paint() {
    if (!data) return;
    if (!data.active || !state.seerr) return arrange(box, [withoutSeerr]);
    const p = data.preferences;
    setSwitch(enabled, p.enabled);
    enabledFoot.textContent = [p.enabled ? '' : t('notify.set.offNote'), t('notify.set.scope')].filter(Boolean).join(' ');
    if (system?.supported) {
      const denied = system.permission === 'denied';
      // "Ein" nur mit Erlaubnis (Windows: unbekannt, es fragt nicht). Nach einer Ablehnung darf Android noch einmal fragen ("prompt"): der Schalter steht dann
      // auf "Aus", erneutes Einschalten fragt wieder; erst danach gilt "verweigert" mit dem Weg in die Einstellungen
      const on = p.system && ['granted', 'unknown'].includes(system.permission);
      setSwitch(systemOn, on);
      systemOpen.hidden = !system.settings || !(denied || (on && system.permission === 'unknown'));
      systemFoot.textContent = [denied ? t('notify.sys.denied') : '', t(desktop ? 'notify.sys.limitsDesktop' : 'notify.sys.limitsMobile')].filter(Boolean).join(' ');
    }
    for (const { kind, sw } of kinds) setSwitch(sw, p.kinds.includes(kind));
    const rows = kinds.filter(({ kind }) => kind !== 'newRequest' || data.manages).map(({ row }) => row);
    arrange(kindsBlock.querySelector('.settings-group'), rows);
    arrange(box, [main, ...(p.enabled && system?.supported ? [systemBlock] : []), ...(p.enabled ? [kindsBlock] : [])]);
  }

  let writes = Promise.resolve();
  let open = 0; // Aenderungen, die noch gespeichert werden
  /** Eine Wahl gilt sofort; gespeichert wird der Reihe nach, damit zwei schnelle Klicks beide zaehlen. Danach steht da, was gespeichert ist, auch wenn es scheiterte. */
  function save(patch) {
    Object.assign(data.preferences, patch);
    paint();
    open++;
    writes = writes
      .then(() => window.jc.notificationPrefs(patch))
      .then(applyNotices, (e) => toast(e.message, { type: 'error' }))
      .then(() => {
        open--;
        return load();
      });
  }

  /** Liest den Stand; solange noch gespeichert wird, gilt, was gewaehlt ist. */
  async function load() {
    if (open) return;
    const next = await window.jc.notifications().catch(() => null);
    if (!next || open) return;
    data = next;
    paint();
  }

  /** Einschalten: erst der Wunsch, dann (wenn das System fragen darf) die Erlaubnis; lehnt der Nutzer ab, steht der Schalter wieder auf "Aus". */
  async function switchSystem(on) {
    if (on !== data.preferences.system) save({ system: on });
    if (on && system?.permission === 'prompt' && window.jc.notificationSystemRequest) system = await window.jc.notificationSystemRequest().catch(() => system);
    paint(); // Wunsch gemerkt, Erlaubnis verweigert: der Schalter springt zurueck
  }

  async function readSystem() {
    system = (await window.jc.notificationSystemStatus?.().catch(() => null)) ?? system;
    paint();
  }

  load();
  readSystem();
  document.addEventListener('notices-changed', load, { signal: page.signal });
  // Bei jeder Rueckkehr in die App (aus den Einstellungen des Systems): den Stand der Erlaubnis neu lesen
  const onReturn = () => document.visibilityState === 'visible' && readSystem();
  document.addEventListener('visibilitychange', onReturn, { signal: page.signal });
  window.addEventListener('focus', onReturn, { signal: page.signal });
  return box;
}
