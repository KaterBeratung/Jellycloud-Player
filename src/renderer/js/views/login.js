import { h, icon } from '../dom.js';
import { t } from '../i18n.js';
import { state } from '../state.js';
import { connectProblem } from '../trouble.js';
import { connectBrand, qcHeader, qcDigits, rise } from './connect-parts.js';

const QC_POLL_MS = 2000;
/** So lange wartet die App, dass ein anderes Geraet den Code bestaetigt (wie die Apple-App); danach gilt er als abgelaufen. */
const QC_WAIT_MS = 5 * 60 * 1000;

/**
 * Anmeldung (Server, Benutzer und Passwort, oder Quick Connect), gestaltet wie die Apple-App (Features/Connect/ConnectView.swift): Marke oben, darunter
 * drei Kapselfelder, "Anmelden" und als zweiter Knopf "Mit Quick Connect anmelden". Quick Connect ersetzt die Maske ganz: dann stehen nur Marke und
 * Karte mit dem Code in Ziffernkacheln da; "Zurueck" bringt die Maske mit allen Eingaben wieder. Beim Hinzufuegen steht "Abbrechen" oben links.
 * @param {{onDone:()=>Promise<any>, onCancel?:(()=>void)|null, profile?:object|null}} o onDone: angemeldet; das Versprechen endet, wenn die Oberflaeche steht.
 *   profile: ein gemerktes Profil, das sich neu anmelden muss: Adresse und Benutzer stehen schon da
 */
export function loginView({ onDone, onCancel = null, profile = null }) {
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

  // Gemerkte Profile: ein Klick wechselt zu ihnen (etwa nachdem die Anmeldung des aktiven abgelaufen ist)
  const chips = saved.map((s) => {
    const chip = h('button', { class: 'chip-btn', type: 'button' }, icon('person-circle', 18), h('span', null, `${s.label || s.userName} · ${s.name || s.url}`));
    chip.addEventListener('click', () =>
      signIn(chip, async () => {
        await window.jc.switchServer(s.id);
        await onDone();
      })
    );
    return chip;
  });
  const recent = chips.length ? rise(h('div', { class: 'recent' }, h('span', { class: 'sub' }, t('login.saved')), chips), 6) : null;

  col.append(connectBrand(onCancel ? t('login.subtitleAdd') : t('login.subtitle')), form);
  if (recent) col.append(recent);
  if (onCancel) el.append(h('button', { class: 'btn glass connect-cancel', type: 'button', onclick: onCancel }, icon('chevron-left', 18), h('span', null, t('action.cancel'))));

  let alive = true; // die Maske steht noch
  let pressed = null; // der Knopf, dessen Anmeldung laeuft: er zeigt es, und solange nimmt die Maske keine zweite an
  /** "Anmelden" erst mit Adresse und Benutzer, Quick Connect erst mit Adresse (wie die Apple-App); waehrend einer Anmeldung keines von beiden. */
  function sync() {
    submit.disabled = !!pressed || !url.value.trim() || !user.value.trim();
    qcBtn.disabled = !!pressed || !url.value.trim();
    for (const chip of chips) chip.disabled = !!pressed;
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
   * Fehler der Anmeldung als Satz: falsches Passwort, Grenze von vier Profilen (der Server hat die neue Sitzung schon wieder abgemeldet), sonst die Meldung.
   * Der Fokus steht danach in dem Feld, das ihn betrifft: das Passwort (abgelehnt) oder die Adresse (dort antwortet kein Jellyfin-Server), oder auf
   * "Trotzdem verbinden" (retry: derselbe Versuch noch einmal), wenn nur das Zertifikat nicht gilt.
   */
  function fail(e, { message = e.message, retry = null } = {}) {
    const rejected = e.status === 401;
    const address = ['ADDRESS', 'OFFLINE', 'TIMEOUT', 'NOT_JELLYFIN'].includes(e.code);
    for (const f of rejected ? [user, pass] : address ? [url] : []) f.setAttribute('aria-invalid', 'true');
    err.replaceChildren(...connectProblem(e, e.code === 'PROFILE_LIMIT' ? t('login.profileLimit', { n: state.maxProfiles }) : rejected ? t('login.badCredentials') : message, retry));
    col.classList.remove('shake');
    void col.offsetWidth;
    col.classList.add('shake');
    if (rejected || address) (rejected ? pass : url).select();
    else err.querySelector('button')?.focus();
  }

  /**
   * Fuehrt die Anmeldung eines Knopfes aus; gelingt sie, bleibt er beschaeftigt, bis die Oberflaeche die Maske abloest (onDone). Auch eine, die erst nach
   * "Abbrechen" gelang, gilt: die Rueckseite hat das Profil dann schon gewechselt. Ein Fehler zaehlt nur, solange die Maske steht.
   */
  async function signIn(button, work) {
    if (pressed) return;
    pressed = button;
    err.textContent = '';
    button.classList.add('loading');
    sync();
    let problem = null;
    try {
      await work();
    } catch (e) {
      problem = e;
    }
    pressed = null;
    button.classList.remove('loading');
    sync();
    if (problem && alive) fail(problem, { retry: () => signIn(button, work) });
  }

  form.addEventListener('submit', (ev) => {
    ev.preventDefault();
    if (submit.disabled) return; // Eingabetaste ohne Adresse oder Benutzer oder waehrend einer laufenden Anmeldung
    signIn(submit, async () => {
      await window.jc.login({ url: url.value, username: user.value, password: pass.value });
      await onDone();
    });
  });

  // ---------- Quick Connect ----------
  let code = null; // die Karte mit dem Code, solange sie statt der Maske dasteht
  /** Zurueck zur Maske: der Code und das Warten sind weg, die Eingaben stehen wieder da. */
  function closeCode() {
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
        if (r.done) {
          status.textContent = t('action.loading');
          back.disabled = true;
          return void (await onDone());
        }
      } catch (e) {
        if (!window.JCConnectionTrouble.isConnectionError(e)) problem = e;
      }
      if (Date.now() > until) problem = { status: 404 }; // so antwortet auch Jellyfin, sobald es den Code nicht mehr kennt
    }
    if (code !== card) return;
    closeCode();
    fail(problem, problem.status === 404 ? { message: t('login.qcExpired') } : {});
  }

  qcBtn.addEventListener('click', () =>
    signIn(qcBtn, async () => {
      const qc = await window.jc.quickConnectStart(url.value);
      if (alive) showCode(qc);
    })
  );

  // Escape: erst Quick Connect verlassen, sonst (beim Hinzufuegen) abbrechen. Offene Fenster und Menues behandeln Escape selbst vorher.
  const onKey = (e) => {
    if (e.key !== 'Escape' || e.defaultPrevented || (!code && !onCancel)) return;
    e.preventDefault();
    if (code) closeCode();
    else onCancel();
  };
  document.addEventListener('keydown', onKey);

  sync();
  requestAnimationFrame(() => (!url.value ? url : user.value ? pass : user).focus());
  return {
    el,
    destroy() {
      alive = false;
      code = null;
      document.removeEventListener('keydown', onKey);
    }
  };
}
