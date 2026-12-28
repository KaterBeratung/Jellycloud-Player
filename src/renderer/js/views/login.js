import { h, icon } from '../dom.js';
import { t } from '../i18n.js';
import { state } from '../state.js';
import { removeProfile } from '../profiles.js';
import { connectProblem } from '../trouble.js';
import { confirmDialog, openMenu } from '../ui.js';
import { connectBrand, qcHeader, qcDigits, rise } from './connect-parts.js';

const QC_POLL_MS = 2000;
/** So lange wartet die App, dass ein anderes Geraet den Code bestaetigt (wie die Apple-App); danach gilt er als abgelaufen. */
const QC_WAIT_MS = 5 * 60 * 1000;

/**
 * Anmeldung (Server, Benutzer und Passwort, oder Quick Connect), gestaltet wie die Apple-App (Features/Connect/ConnectView.swift): Marke oben, darunter
 * drei Kapselfelder, "Anmelden" und als zweiter Knopf "Mit Quick Connect anmelden". Quick Connect ersetzt die Maske ganz: dann stehen nur Marke und
 * Karte mit dem Code in Ziffernkacheln da; "Zurueck" bringt die Maske mit allen Eingaben wieder. Beim Hinzufuegen steht "Abbrechen" oben links.
 * @param {{onDone:()=>Promise<any>, onCancel?:(()=>void)|null, profile?:object|null, reason?:string}} o onDone: angemeldet; das Versprechen endet, wenn die Oberflaeche steht.
 *   profile: ein gemerktes Profil, das sich neu anmelden muss: Adresse und Benutzer stehen schon da. reason: warum; es steht in der Maske, bis man es versucht
 */
export function loginView({ onDone, onCancel = null, profile = null, reason = '' }) {
  // Hintergrund: der Ambient Glow des Bereichs Anmeldung (glow.js)
  const el = h('div', { class: 'login page-enter', 'data-glow': 'signIn' });
  const col = h('div', { class: 'connect-col' });
  el.append(col);

  const err = h('div', { class: 'form-error', role: 'alert' });
  const url = h('input', { class: 'field', type: 'text', placeholder: t('login.serverPlaceholder'), autocomplete: 'url', spellcheck: 'false', autocapitalize: 'off', inputmode: 'url', 'aria-label': t('login.server') });
  const user = h('input', { class: 'field', type: 'text', placeholder: t('login.user'), autocomplete: 'username', spellcheck: 'false', autocapitalize: 'off', 'aria-label': t('login.user') });
  const pass = h('input', { class: 'field', type: 'password', placeholder: t('login.password'), autocomplete: 'current-password', 'aria-label': t('login.password') });
  const submit = h('button', { class: 'btn primary lg block', type: 'submit' }, h('span', null, t('login.signIn')));
  const qcBtn = h('button', { class: 'btn glass lg block', type: 'button' }, icon('qc', 18), h('span', null, t('login.quickConnect')));
  const form = h(
    'form',
    { class: 'login-form', novalidate: true },
    rise(h('div', { class: 'login-fields' }, url, user, pass), 3),
    err,
    rise(submit, 4),
    rise(qcBtn, 5)
  );

  const saved = state.servers;
  // Ein Profil mit zweiter Adresse: die, ueber die es zuletzt verbunden war (die andere antwortet hier vielleicht nicht)
  url.value = profile ? window.JCServerAddresses.shown(state.connectedUrl, profile.url, profile.alternateUrl) : saved.at(-1)?.url ?? '';
  user.value = profile?.userName ?? '';

  // Gemerkte Profile (Kennung -> Knopf): ein Klick wechselt zu ihnen (etwa nachdem die Anmeldung des aktiven abgelaufen ist)
  const profileName = (s) => `${s.label || s.userName} · ${s.name || s.url}`;
  const chips = new Map(
    saved.map((s) => {
      const chip = h('button', { class: 'chip-btn', type: 'button' }, icon('person-circle', 18), h('span', null, profileName(s)));
      chip.addEventListener('click', () =>
        signIn(chip, async () => {
          await finish(await window.jc.switchServer(s.id));
        })
      );
      return [s.id, chip];
    })
  );
  const recent = chips.size ? rise(h('div', { class: 'recent' }, h('span', { class: 'sub' }, t('login.saved')), [...chips.values()]), 6) : null;

  col.append(connectBrand(t(onCancel ? 'login.subtitleAdd' : profile ? 'login.subtitleAgain' : 'login.subtitle')), form);
  if (recent) col.append(recent);
  const cancel = onCancel && h('button', { class: 'btn glass connect-cancel', type: 'button', onclick: onCancel }, icon('chevron-left', 18), h('span', null, t('action.cancel')));
  if (cancel) el.append(cancel);

  let alive = true; // die Maske steht noch
  let done = false; // die Anmeldung gilt (finish)
  let pressed = null; // der Knopf, dessen Anmeldung laeuft: er zeigt es, und solange nimmt die Maske keine zweite an
  /** "Anmelden" erst mit Adresse und Benutzer, Quick Connect erst mit Adresse (wie die Apple-App); waehrend einer Anmeldung keines von beiden. */
  function sync() {
    submit.disabled = !!pressed || !url.value.trim() || !user.value.trim();
    qcBtn.disabled = !!pressed || !url.value.trim();
    for (const chip of chips.values()) chip.disabled = !!pressed;
  }
  for (const f of [url, user, pass]) {
    f.addEventListener('input', () => {
      f.removeAttribute('aria-invalid');
      if (f !== url) (f === user ? pass : user).removeAttribute('aria-invalid'); // Benutzer und Passwort gehoeren zusammen
      sync();
    });
  }
  url.addEventListener('keydown', (e) => e.key === 'Enter' && (e.preventDefault(), user.focus()));
  user.addEventListener('keydown', (e) => e.key === 'Enter' && (e.preventDefault(), pass.focus()));

  /**
   * Alle Plaetze belegt (der Server hat die neue Sitzung schon wieder abgemeldet): die Meldung mit "Profil entfernen", danach derselbe Versuch noch einmal
   * (retry nimmt, was davor zu tun ist). Entfernen geht sonst nur in den Einstellungen: antwortete der Server der vier nicht mehr (abgeloest, umgezogen),
   * fuehrte bis 1.2.127 kein Weg mehr in die App.
   */
  function limitProblem(retry) {
    const room = h('button', { class: 'btn glass', type: 'button', 'data-action': 'make-room', 'aria-haspopup': 'menu' }, h('span', null, t('profile.remove')));
    const remove = async (id) => {
      const next = await removeProfile(id);
      Object.assign(state, { servers: next.servers, activeServerId: next.activeServerId });
      chips.get(id)?.remove();
      chips.delete(id);
    };
    room.addEventListener('click', () =>
      openMenu(room, state.servers.map((s) => ({ id: s.id, label: profileName(s), icon: 'person-circle' })), {
        columns: false,
        onPick: async ({ id, label }) => {
          const ok = await confirmDialog({ title: t('profile.removeTitle'), text: t('profile.removeOther', { name: label }), confirmLabel: t('profile.removeConfirm'), danger: true });
          if (ok) retry(() => remove(id));
        }
      })
    );
    return [h('span', null, t('login.profileLimit')), room];
  }

  /**
   * Fehler der Anmeldung als Satz: falsches Passwort, Grenze von vier Profilen, sonst die Meldung. Der Fokus steht danach in dem Feld, das ihn betrifft: das
   * Passwort (abgelehnt) oder die Adresse (dort antwortet kein Jellyfin-Server), oder auf dem Knopf, der weiterhilft und es dann noch einmal versucht
   * (retry): "Trotzdem verbinden", wenn nur das Zertifikat nicht gilt, "Profil entfernen" an der Grenze.
   */
  function fail(e, { message = e.message, retry }) {
    const rejected = e.status === 401;
    const address = ['ADDRESS', 'OFFLINE', 'TIMEOUT', 'NOT_JELLYFIN'].includes(e.code);
    for (const f of rejected ? [user, pass] : address ? [url] : []) f.setAttribute('aria-invalid', 'true');
    err.replaceChildren(...(e.code === 'PROFILE_LIMIT' ? limitProblem(retry) : connectProblem(e, rejected ? t('login.badCredentials') : message, retry)));
    col.classList.remove('shake');
    void col.offsetWidth;
    col.classList.add('shake');
    if (rejected || address) (rejected ? pass : url).select();
    else err.querySelector('button')?.focus();
  }

  /**
   * Angemeldet: das Profil ist gewechselt, abzubrechen gibt es nichts mehr, und die Maske wartet nur noch auf die Oberflaeche. moved: seine Adresse leitete
   * um und ist ersetzt; was sich die Oberflaeche zu ihm merkt, zieht mit (wie in connection.js).
   */
  async function finish({ moved }) {
    if (moved) document.dispatchEvent(new CustomEvent('profile-moved', { detail: moved }));
    if (!alive) return;
    done = true;
    if (cancel) cancel.disabled = true;
    await onDone();
  }

  /**
   * Fuehrt die Anmeldung eines Knopfes aus; gelingt sie, bleibt er beschaeftigt, bis die Oberflaeche die Maske abloest (finish). Eine, die erst nach
   * "Abbrechen" gelaenge, verwirft die Rueckseite (cancelSignIn beim Abbau). Ein Fehler zaehlt nur, solange die Maske steht. before: was nur bei diesem
   * Versuch davor zu tun ist.
   */
  async function signIn(button, work, before = null) {
    if (pressed) return;
    pressed = button;
    err.textContent = '';
    button.classList.add('loading');
    sync();
    let problem = null;
    try {
      await before?.();
      if (alive) await work();
    } catch (e) {
      problem = e;
    }
    pressed = null;
    button.classList.remove('loading');
    sync();
    if (problem && alive) fail(problem, { retry: (first) => signIn(button, work, first) });
  }

  form.addEventListener('submit', (ev) => {
    ev.preventDefault();
    if (submit.disabled) return; // Eingabetaste ohne Adresse oder Benutzer oder waehrend einer laufenden Anmeldung
    signIn(submit, async () => {
      await finish(await window.jc.login({ url: url.value, username: user.value, password: pass.value }));
    });
  });

  // ---------- Quick Connect ----------
  const startCode = async () => {
    const qc = await window.jc.quickConnectStart(url.value);
    if (alive) showCode(qc);
  };
  qcBtn.addEventListener('click', () => signIn(qcBtn, startCode));

  let code = null; // die Karte mit dem Code, solange sie statt der Maske dasteht
  /** Zurueck zur Maske: der Code und das Warten sind weg, die Eingaben stehen wieder da. */
  function closeCode() {
    window.jc.cancelSignIn(); // eben bestaetigt und noch unterwegs: gilt nicht mehr
    code.remove();
    code = null;
    form.hidden = false;
    if (recent) recent.hidden = false;
    qcBtn.focus();
  }

  /** Zeigt den Code und wartet, bis ihn ein anderes Geraet bestaetigt. Fehlt kurz die Verbindung, gilt er weiter: die naechste Abfrage versucht es wieder. */
  async function showCode(qc) {
    const status = h('span', null, t('login.qcWaiting'));
    const back = h('button', { class: 'btn glass', type: 'button', onclick: closeCode }, t('login.qcBack'));
    const card = h(
      'div',
      { class: 'connect-card qc-panel' },
      qcHeader(),
      h('p', { class: 'qc-text' }, t('login.qcHint')),
      qcDigits({ code: qc.code }).el,
      h('div', { class: 'qc-wait' }, h('span', { class: 'spinner', 'aria-hidden': 'true' }), status),
      back
    );
    code = card;
    form.hidden = true;
    if (recent) recent.hidden = true;
    form.after(card);
    requestAnimationFrame(() => back.focus());
    const until = Date.now() + QC_WAIT_MS;
    let problem = null;
    while (!problem) {
      await new Promise((r) => setTimeout(r, QC_POLL_MS));
      if (code !== card) return;
      try {
        const r = await window.jc.quickConnectPoll(qc);
        if (code !== card) return;
        if (r.done) {
          status.textContent = t('action.loading');
          back.disabled = true;
          return void (await finish(r.state));
        }
      } catch (e) {
        if (!window.JCConnectionTrouble.isConnectionError(e)) problem = e;
      }
      if (Date.now() > until) problem = { status: 404 }; // so antwortet auch Jellyfin, sobald es den Code nicht mehr kennt
    }
    if (code !== card) return;
    closeCode();
    fail(problem, { message: problem.status === 404 ? t('login.qcExpired') : problem.message, retry: (first) => signIn(qcBtn, startCode, first) });
  }

  // Escape: erst Quick Connect verlassen, sonst (beim Hinzufuegen) abbrechen. Offene Fenster und Menues behandeln Escape selbst vorher.
  const onKey = (e) => {
    if (e.key !== 'Escape' || e.defaultPrevented || done || (!code && !onCancel)) return;
    e.preventDefault();
    if (code) closeCode();
    else onCancel();
  };
  document.addEventListener('keydown', onKey);

  sync();
  // Im naechsten Bild, erst dann steht die Seite; wer schneller war und schon etwas gewaehlt oder versucht hat, bleibt dort und liest, was dabei herauskam
  requestAnimationFrame(() => {
    if (!pressed && !err.hasChildNodes()) err.textContent = reason; // nicht frueher: nur was sich in der stehenden Seite aendert, sagt der Bildschirmleser an
    if (!el.contains(document.activeElement)) (!url.value ? url : user.value ? pass : user).focus();
  });
  return {
    el,
    destroy() {
      alive = false;
      code = null;
      window.jc.cancelSignIn();
      document.removeEventListener('keydown', onKey);
    }
  };
}
