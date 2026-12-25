// Profile dieses Geraets: wechseln, hinzufuegen, abmelden. Dasselbe im Profilmenue (app.js) und unter Einstellungen > Konto; was danach geschieht (alles neu
// aufbauen, die Anmeldung zeigen), entscheidet app.js (Ereignisse relogin und add-server).
import { t } from './i18n.js';
import { state } from './state.js';
import { confirmDialog, runBusy, toast } from './ui.js';

/** Alle Plaetze belegt (vier Profile je Geraet, wie die Apple-App). */
export const profilesFull = () => state.servers.length >= state.maxProfiles;

/** Wechselt zu einem gemerkten Profil. Antwortet mit true, wenn es jetzt das aktive ist. */
export async function switchProfile(id) {
  try {
    await window.jc.switchServer(id);
  } catch (e) {
    toast(e.message, { type: 'error' });
    return false;
  }
  document.dispatchEvent(new CustomEvent('relogin'));
  return true;
}

/** Ein weiteres Profil. Ist kein Platz mehr, kommt der Hinweis gleich hier, statt erst nach der Anmeldung (die der Server dann wieder abmelden muesste). */
export function addProfile() {
  if (profilesFull()) toast(t('login.profileLimit'), { type: 'error' });
  else document.dispatchEvent(new CustomEvent('add-server'));
}

let signingOut = false; // antwortet der Server nicht, dauert eine Abmeldung einige Sekunden: solange beginnt keine zweite

/**
 * Meldet das aktive Profil ab, nach einer Rueckfrage. Sie gilt nur dem Profil, fuer das sie kam, auch wenn inzwischen ein anderes aktiv ist. button zeigt
 * solange, dass er arbeitet (show wie bei runBusy).
 */
export async function signOut(button, show) {
  const id = state.activeServerId;
  if (signingOut || !(await confirmDialog({ title: t('acct.signOutTitle'), text: t('acct.signOutText'), confirmLabel: t('set.signOut'), danger: true })) || id !== state.activeServerId) return;
  signingOut = true;
  try {
    await runBusy(button, () => window.jc.removeProfile(id), show);
    document.dispatchEvent(new CustomEvent('relogin'));
  } catch (e) {
    toast(e.message, { type: 'error' });
  } finally {
    signingOut = false;
  }
}
