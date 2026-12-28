// Einstellungen > Anfragen (Seerr), wie die Apple-App (SeerrSection)
import { h, icon, replaceKeepingFocus } from '../dom.js';
import { t } from '../i18n.js';
import { state, activeServer } from '../state.js';
import { confirmDialog, middleText, toast } from '../ui.js';
import { invalidate } from '../router.js';
import { askServer, forgetSeerr, runSeerrCheck, seerrState } from '../connection.js';
import { connectProblem } from '../trouble.js';
import { applyNotices } from '../notices.js';
import { fieldRow, foot, group, groupWithFoot, infoRow, linkRow } from './settings-parts.js';

/**
 * Nach dem Verbinden einmal fragen, ob die Mitteilungen des Systems an sein sollen (wie SystemNotificationOffer der Apple-App, Build 94): nur wenn
 * das System sie anbietet, sie fuer dieses Profil aus sind, die Erlaubnis nicht verweigert ist und noch nie gefragt wurde. "Aktivieren" schaltet
 * denselben Schalter wie Einstellungen > Mitteilungen; fragt das System dann nach der Erlaubnis und der Nutzer lehnt ab, steht er wieder auf aus.
 */
async function offerSystemNotices() {
  try {
    const [d, sys] = await Promise.all([window.jc.notifications(), window.jc.notificationSystemStatus ? window.jc.notificationSystemStatus() : null]);
    const p = d?.preferences;
    if (!d?.active || !p || d.offered || !sys?.supported || sys.permission === 'denied' || p.system) return;
    applyNotices(await window.jc.notificationPrefs({ offered: true }));
    const yes = await confirmDialog({ title: t('seerr.offer.title'), text: t('seerr.offer.text'), confirmLabel: t('seerr.offer.yes'), cancelLabel: t('seerr.offer.no') });
    if (!yes) return;
    applyNotices(await window.jc.notificationPrefs({ enabled: true, system: true }));
    if (sys.permission === 'prompt' && window.jc.notificationSystemRequest) {
      const after = await window.jc.notificationSystemRequest();
      if (after?.permission === 'denied') applyNotices(await window.jc.notificationPrefs({ system: false }));
    }
  } catch {
    // Die Frage ist ein Angebot: scheitert etwas, bleibt alles, wie es war (Einstellungen > Mitteilungen)
  }
}

/**
 * Seerr gilt je Profil und nur mit einem Jellyfin-Konto (vorbelegt mit dem zuletzt bei Seerr angemeldeten, sonst mit dem des Profils; aenderbar).
 * Eingerichtet: Stand der Verbindung mit Symbol und Hinweis (beim Oeffnen geprueft, solange die Seite offen ist still alle 20 s), Adresse, Anmeldung,
 * "Erneut pruefen" und "Trennen" mit Rueckfrage; ist die Anmeldung abgelaufen, darunter "Erneut anmelden" mit Konto und Passwort. Nicht eingerichtet:
 * Adresse (aus der letzten Verbindung vorbelegt), Konto, Passwort und "Verbinden". Das Passwort bleibt nach keinem Versuch stehen, nur wenn es gar nicht
 * hinausging (das Zertifikat des Servers gilt nicht).
 */
export function seerrPanel(page) {
  const box = h('div', { class: 'settings-stack' });
  let busy = false;
  const url = h('input', { type: 'text', placeholder: t('seerr.addressPh'), autocomplete: 'off', spellcheck: 'false', autocapitalize: 'off', inputmode: 'url' });
  url.value = state.seerrAddress ?? '';
  // Zweite (externe) Adresse desselben Seerr: schon beim Verbinden (eingetragen wird sie nach der Anmeldung, wenn dort dasselbe Konto antwortet) und
  // verbunden im Abschnitt "Zweite Adresse" (Apple-App 113.9/113.11)
  const alt = h('input', { type: 'text', placeholder: t('profile.optional'), autocomplete: 'off', spellcheck: 'false', autocapitalize: 'off', inputmode: 'url', 'data-field': 'seerr-alternate' });
  alt.value = state.seerr?.alternateUrl || '';
  const user = h('input', { type: 'text', placeholder: t('seerr.account'), autocomplete: 'username', spellcheck: 'false', autocapitalize: 'off' });
  user.value = state.seerr?.userName || activeServer()?.userName || '';
  const pass = h('input', { type: 'password', placeholder: t('seerr.password'), autocomplete: 'current-password' });
  let altBusy = false;
  const altErr = h('p', { class: 'form-error left', role: 'alert' });
  const altSave = h('button', { class: 'btn primary', type: 'button', 'data-action': 'seerr-alternate' }, h('span', null, t('profile.save')));
  const altRow = h('div', { class: 'setting save-row' }, altErr, altSave);
  const altChanged = () => !!state.seerr && alt.value.trim() !== (state.seerr.alternateUrl || '');
  let altSaved = alt.value;
  /** Leitet die zweite Adresse um, ersetzt die App sie: das Feld folgt, wenn darin nichts anderes steht. */
  const followAlt = () => {
    const now = state.seerr?.alternateUrl || '';
    if (now !== altSaved && alt.value.trim() === altSaved) alt.value = now;
    altSaved = now;
  };
  /** Meldung und "Speichern" der zweiten Adresse: nur, solange es etwas zu speichern oder zu melden gibt. */
  const paintAlt = () => {
    const dirty = altChanged();
    altSave.hidden = !(dirty || altBusy);
    altSave.disabled = altBusy;
    altSave.classList.toggle('loading', altBusy);
    altRow.hidden = altSave.hidden && !altErr.textContent;
  };
  const altError = (e) => {
    const key = { SEERR_SAME_ADDRESS: 'seerr.sameAddress', SEERR_NOT_CONNECTED: 'seerr.notConnected', SEERR_OTHER: 'seerr.otherSeerr' }[e.code];
    return key ? t(key) : e.message;
  };
  /** Setzt, aendert oder entfernt (leer) die zweite Adresse; scheitert es, bleibt die Eingabe im Feld und die Meldung darunter. */
  async function saveAlternate() {
    if (altBusy || !state.seerr) return;
    altBusy = true;
    altErr.textContent = '';
    alt.removeAttribute('aria-invalid');
    paintAlt();
    try {
      const next = await window.jc.seerrSetAlternate({ url: alt.value });
      Object.assign(state, { seerr: next.seerr, seerrConnectedUrl: next.seerrConnectedUrl });
      alt.value = next.seerr?.alternateUrl || '';
    } catch (e) {
      if (!state.seerr) return; // waehrenddessen getrennt: zu melden gibt es nichts
      alt.setAttribute('aria-invalid', 'true');
      altErr.replaceChildren(...connectProblem(e, altError(e), saveAlternate));
    } finally {
      altBusy = false;
      paint(true);
    }
  }
  alt.addEventListener('input', () => {
    alt.removeAttribute('aria-invalid');
    altErr.textContent = '';
    paintAlt();
  });
  alt.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter') return;
    if (seerrState() !== 'none') return altChanged() && saveAlternate(); // verbunden: speichern
    return pass.value ? connect() : user.focus(); // beim Verbinden: weiter zum Konto
  });
  altSave.addEventListener('click', () => saveAlternate());
  const err = h('p', { class: 'form-error left', role: 'alert' });
  const quickErr = h('p', { class: 'form-error left', role: 'alert' });
  // Zwei Wege wie die Apple-App (SeerrSection, Build 94): Hauptknopf "Ohne Passwort verbinden" (Quick Connect mit der Sitzung des Profils), darunter
  // "Oder mit Passwort" mit Konto, Passwort und einem Glasknopf
  const quick = h('button', { class: 'btn primary', type: 'button', 'data-action': 'seerr-quick' }, h('span'));
  const submit = h('button', { class: 'btn', type: 'button', 'data-action': 'seerr-password' }, h('span'));
  const address = () => (state.seerr ? state.seerr.url : url.value.trim());
  const ready = () => !busy && !!address() && !!user.value.trim() && !!pass.value;
  const paintSubmit = () => {
    submit.firstChild.textContent = t(state.seerr ? 'seerr.signInAgainPassword' : 'seerr.connectPassword');
    submit.disabled = !ready();
    submit.classList.toggle('loading', busy === 'password');
    quick.firstChild.textContent = t(state.seerr ? 'seerr.signInAgainQuick' : 'seerr.connectQuick');
    quick.disabled = !!busy || !address();
    quick.classList.toggle('loading', busy === 'quick');
  };
  for (const f of [url, user, pass]) {
    f.addEventListener('input', paintSubmit);
    f.addEventListener('keydown', (e) => e.key === 'Enter' && (f === url ? alt.focus() : f === user ? pass.focus() : connect()));
  }
  submit.addEventListener('click', () => connect());
  quick.addEventListener('click', () => connect('quick'));

  /**
   * Verbinden bzw. erneut anmelden (dann beim eingerichteten Seerr; unter welcher seiner beiden Adressen es antwortet, weiss die Rueckseite), mit Passwort
   * oder ohne (Quick Connect); ein zweiter Klick waehrenddessen bleibt ohne Wirkung. Danach fragt die App einmal, ob die Mitteilungen des Systems an sein
   * sollen (offerSystemNotices).
   */
  async function connect(way = 'password') {
    if (busy || (way === 'password' ? !ready() : !address())) return;
    busy = way;
    err.textContent = '';
    quickErr.textContent = '';
    paintSubmit();
    try {
      const next = way === 'quick' ? await askServer(() => window.jc.seerrConnectQuick({ url: address() })) : await window.jc.seerrConnect({ url: address(), username: user.value.trim(), password: pass.value });
      Object.assign(state, { seerr: next.seerr, seerrAddress: next.seerrAddress, seerrConnectedUrl: next.seerrConnectedUrl });
      if (next.otherAccount) forgetSeerr();
      invalidate(); // Seiten im Speicher (Startseite) zeigen noch den alten Stand
      document.dispatchEvent(new CustomEvent('seerr-changed'));
      toast(t('seerr.connected'));
      runSeerrCheck(); // Stand und Rechte des neuen Benutzers
      // Danach die externe Adresse, wenn eine dasteht (wie die Apple-App, SeerrSection.connected): scheitert das, bleibt die Verbindung bestehen, die
      // Meldung steht unter "Zweite Adresse" und die Eingabe im Feld. Ein erneutes Anmelden beim selben Seerr behaelt die gemerkte zweite Adresse
      followAlt();
      if (altChanged() && alt.value.trim()) await saveAlternate();
      else alt.value = state.seerr?.alternateUrl || '';
      if (state.seerr) offerSystemNotices(); // sonst inzwischen getrennt
      pass.value = '';
    } catch (e) {
      // Waehrenddessen getrennt: dabei bleibt es, und zu melden gibt es nichts
      if (e.code !== 'SEERR_STALE') (way === 'quick' ? quickErr : err).replaceChildren(...connectProblem(e, e.message, () => connect(way)));
      if (e.code !== 'CERTIFICATE') pass.value = '';
    } finally {
      busy = false;
      paint(true);
    }
  }

  async function disconnect() {
    if (!(await confirmDialog({ title: t('seerr.disconnectTitle'), text: t('seerr.disconnectText'), confirmLabel: t('seerr.disconnect'), danger: true }))) return;
    try {
      const next = await window.jc.seerrDisconnect();
      Object.assign(state, { seerr: next.seerr, seerrAddress: next.seerrAddress, seerrConnectedUrl: next.seerrConnectedUrl });
      url.value = next.seerrAddress ?? '';
      alt.value = '';
      altErr.textContent = '';
      forgetSeerr();
      invalidate();
      document.dispatchEvent(new CustomEvent('seerr-changed'));
      toast(t('seerr.disconnected'));
      runSeerrCheck();
    } catch (e) {
      toast(e.message, { type: 'error' });
    }
    paint(true);
  }

  const statusRow = (s, info) => {
    const mark = s === 'checking' ? h('span', { class: 'spinner', 'aria-hidden': 'true' }) : icon({ connected: 'check-circle-fill', unauthorized: 'key-off' }[s] ?? 'warning', 22);
    const hint = {
      unreachable: [t('seerr.hint.unreachable'), info?.detail].filter(Boolean).join('\n'),
      unauthorized: t({ foreign: 'seerr.hint.foreign', moved: 'seerr.hint.moved' }[info?.reason] ?? 'seerr.hint.unauthorized', { address: info?.detail }),
      failed: t('seerr.hint.failed', { msg: info?.detail || '?' })
    }[s];
    return h('div', { class: 'status-row', 'data-state': s, role: 'status' }, h('div', { class: 'status-head' }, mark, h('span', null, t(`seerr.st.${s}`))), h('p', { class: 'status-hint' }, hint ?? ''));
  };
  const signInRows = () => [fieldRow(t('seerr.account'), user), fieldRow(t('seerr.password'), pass), h('div', { class: 'setting save-row' }, err, submit)];
  const quickRow = () => h('div', { class: 'setting save-row' }, quickErr, quick);
  const passwordBlock = () => groupWithFoot(t('seerr.orPassword'), foot(t('seerr.foot')), signInRows());

  let shown = null;
  /** Baut die Seite nach dem Stand neu; ein unveraenderter Stand laesst sie stehen (Eingaben und Fokus bleiben). */
  function paint(force = false) {
    followAlt();
    const s = seerrState();
    const info = state.connection?.profileId === state.activeServerId ? state.connection.seerr : null;
    const z = state.seerr;
    // Auch die zweite Adresse und die gerade benutzte gehoeren zum Stand ("Verbunden über")
    const key = `${s}|${info?.reason ?? ''}|${info?.detail ?? ''}|${z ? `${z.url}|${z.alternateUrl}|${state.seerrConnectedUrl}` : ''}`;
    if (!force && key === shown) return;
    shown = key;
    paintSubmit();
    paintAlt();
    if (!z) {
      replaceKeepingFocus(box, groupWithFoot(t('seerr.serverHead'), foot(t('seerr.quickFoot')), fieldRow(t('seerr.address'), url), fieldRow(t('seerr.alternate'), alt), quickRow()), passwordBlock());
      return;
    }
    // Aufgeraeumt wie die Apple-App (SeerrSection): oben der Stand mit "Erneut pruefen", darunter die Verbindung, die zweite Adresse, ganz unten "Trennen" fuer
    // sich. Ist die Sitzung abgelaufen, steht statt der zweiten Adresse die Anmeldung da, aufgebaut wie beim ersten Verbinden (Hauptknopf, darunter Konto und
    // Passwort); Jellyfin laeuft davon unberuehrt weiter, und dass sie nur fuer dieses Profil gilt, sagt dann schon der Hinweis darunter
    const expired = s === 'unauthorized';
    const via = z.alternateUrl && state.seerrConnectedUrl ? infoRow(t('profile.via'), middleText(state.seerrConnectedUrl)) : null; // eine lange Adresse kuerzt in der Mitte (115.9)
    replaceKeepingFocus(
      box,
      group(null, statusRow(s, info), expired ? null : linkRow({ ico: 'refresh', label: t('seerr.recheck'), onclick: () => runSeerrCheck() })),
      groupWithFoot(t('seerr.connectionHead'), expired ? null : foot(t('seerr.profileOnly')), infoRow(t('seerr.address'), middleText(z.url)), via, infoRow(t('seerr.signIn'), t('seerr.signInValue', { user: z.userName }))),
      ...(expired
        ? [groupWithFoot(t('seerr.expiredHead'), foot(t('seerr.quickFoot')), quickRow()), passwordBlock()]
        : [groupWithFoot(t('seerr.secondHead'), foot(t('seerr.secondFoot')), fieldRow(t('seerr.alternate'), alt), altRow)]),
      group(null, linkRow({ ico: 'logout', label: t('seerr.disconnect'), danger: true, onclick: disconnect }))
    );
  }
  paint();
  document.addEventListener('connection-state', () => paint(), { signal: page.signal });
  // Beim Oeffnen pruefen (still, wenn schon verbunden) und, solange die Seite offen ist, alle 20 s still nachsehen: die Anzeige folgt dem Stand von selbst
  if (state.seerr) runSeerrCheck({ quiet: seerrState() === 'connected' });
  const poll = setInterval(() => {
    if (state.seerr && document.visibilityState === 'visible') runSeerrCheck({ quiet: true });
  }, 20000);
  page.signal.addEventListener('abort', () => clearInterval(poll));
  return box;
}
