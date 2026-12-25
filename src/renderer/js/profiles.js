// Profile dieses Geraets: wechseln, hinzufuegen, abmelden. Dasselbe im Profilmenue (app.js) und unter Einstellungen > Konto; was danach geschieht (alles neu
// aufbauen, die Anmeldung zeigen), entscheidet app.js (Ereignisse relogin und add-server).
import { t } from './i18n.js';
import { state } from './state.js';
import { confirmDialog, toast } from './ui.js';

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
  if (profilesFull()) toast(t('login.profileLimit', { n: state.maxProfiles }), { type: 'error' });
  else document.dispatchEvent(new CustomEvent('add-server'));
}

/** Meldet das aktive Profil ab, nach einer Rueckfrage. */
export async function signOut() {
  if (!(await confirmDialog({ title: t('acct.signOutTitle'), text: t('acct.signOutText'), confirmLabel: t('set.signOut'), danger: true }))) return;
  try {
    await window.jc.logout();
    document.dispatchEvent(new CustomEvent('relogin'));
  } catch (e) {
    toast(e.message, { type: 'error' });
  }
}
