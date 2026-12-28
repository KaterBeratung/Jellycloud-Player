// Einstellungen > Konto (wie die Apple-App: SettingsView+Account, ProfileEditor): das aktuelle Profil, die gemerkten Profile und das Bearbeiten eines Profils.
import { h } from '../dom.js';
import { t } from '../i18n.js';
import { state, activeServer } from '../state.js';
import { backLink, confirmDialog, middleText, runBusy, toast } from '../ui.js';
import { invalidate } from '../router.js';
import { addProfile, profilesFull, removeProfile, signOut, switchProfile } from '../profiles.js';
import { connectProblem } from '../trouble.js';
import { fieldRow, foot, group, groupWithFoot, infoRow, linkRow } from './settings-parts.js';

const displayName = (s) => s?.label || s?.userName || '';

/** Adresse ohne Schema und schliessenden Schraegstrich ("192.168.1.10:8096"), wie die Apple-App bei "Verbunden über" (StoredAccount.address). */
const bareAddress = (url) => String(url ?? '').replace(/^https?:\/\//i, '').replace(/\/+$/, '');

/** So zeigt eine Zeile, dass ihre Aktion noch laeuft (show fuer runBusy): mit einem Kreisel an ihrem Ende. */
const spins = (row) => (on) => (on ? row.append(h('span', { class: 'spinner', 'aria-hidden': 'true' })) : row.querySelector(':scope > .spinner')?.remove());

function connectionText() {
  const c = state.connection;
  const s = c && c.profileId === state.activeServerId ? c.jellyfin?.state : 'checking';
  return t(`conn.${['connected', 'unreachable', 'unauthorized', 'failed'].includes(s) ? s : 'checking'}`);
}

/** Der Bereich. page: die Seite der Einstellungen (settings.js); editing: Kennung des Profils, das bearbeitet wird (Adresse ?profile=…). */
export function accountPanel(page, editing = null) {
  if (editing) {
    if (state.servers.some((s) => s.id === editing)) return profileEditor(page, editing);
    page.setAddress('/settings/account'); // das Profil gibt es nicht mehr (entfernt, Adresse geaendert): die Uebersicht
  }
  const active = activeServer();
  const conn = h('span', null, connectionText());
  document.addEventListener('connection-state', () => (conn.textContent = connectionText()), { signal: page.signal });

  // Beim aktiven Profil die Adresse, ueber die die App gerade verbunden ist, wie im Profilmenue (Apple 115.9); eine lange kuerzt in der Mitte
  const shownUrl = (s) => (s.id === state.activeServerId ? window.JCServerAddresses.shown(state.connectedUrl, s.url, s.alternateUrl) : s.url);
  const rowSub = (s) => middleText(`${s.name || s.url} · ${shownUrl(s)}`);
  const editHref = (s) => `#/settings/account?profile=${encodeURIComponent(s.id)}`;
  let activeSub = null;
  let activeRow = null;
  const rows = state.servers.map((s) => {
    const on = s.id === state.activeServerId;
    const sub = rowSub(s);
    const row = linkRow({
      ico: on ? 'check-circle-fill' : 'person-circle',
      label: displayName(s),
      sub,
      trail: on ? h('span', { class: 'link-row-tag' }, t('set.active')) : null,
      href: editHref(s),
      cls: on ? 'on' : ''
    });
    if (on) [activeSub, activeRow] = [sub, row];
    return row;
  });
  const addressValue = h('span', null, active ? middleText(shownUrl(active)) : '—');
  // Wechselt die App die Adresse, waehrend die Seite offen ist: Zeile "Adresse" und Profilzeile nennen die neue (mit der ersten auch die neue Kennung)
  const onAddress = () => {
    const s = activeServer();
    if (!s || !activeRow) return;
    addressValue.replaceChildren(middleText(shownUrl(s)));
    const next = rowSub(s);
    activeSub.replaceWith(next);
    activeSub = next;
    activeRow.href = editHref(s);
  };
  document.addEventListener('address-changed', onAddress, { signal: page.signal });
  const signOutRow = linkRow({ ico: 'logout', label: t('set.signOut'), danger: true, onclick: () => signOut(signOutRow, spins(signOutRow)) });
  return h(
    'div',
    { class: 'settings-stack' },
    group(
      t('acct.current'),
      infoRow(t('acct.server'), active?.name || '—'),
      infoRow(t('acct.user'), active?.userName ?? '—'),
      infoRow(t('acct.address'), addressValue), // mit zweiter Adresse die gerade benutzte (wie die Apple-App)
      infoRow(t('acct.connection'), conn)
    ),
    groupWithFoot(t('acct.profiles'), foot(t(profilesFull() ? 'acct.profilesFootFull' : 'acct.profilesFoot')), rows, linkRow({ ico: 'plus', label: t('acct.add'), onclick: addProfile })),
    groupWithFoot(null, foot(t('acct.signOutFoot')), signOutRow)
  );
}

/**
 * Ein Profil bearbeiten (wie ProfileEditor der Apple-App): eigener Name (nur auf dem Geraet), interne Adresse (derselbe Server, das Profil bleibt
 * angemeldet), externe Adresse (zweite Adresse desselben Servers, optional; src/shared/server-addresses.js), wechseln, entfernen. Die Felder sind Zeilen
 * der Karte (113.11); "Verbunden über" steht beim aktiven Profil mit zweiter Adresse.
 */
function profileEditor(page, startId) {
  let id = startId;
  let busy = false;
  let saved = false;
  const current = () => state.servers.find((s) => s.id === id);
  const s0 = current();
  let known = s0; // wie das Profil zuletzt in den Feldern stand
  const title = h('h2', { class: 'sub-title' }, displayName(s0));
  // Leer gilt der Name des Kontos: er steht als Platzhalter da
  const name = h('input', { type: 'text', maxlength: 40, spellcheck: 'false', placeholder: s0.userName });
  name.value = s0.label || '';
  const addr = h('input', { type: 'text', spellcheck: 'false', autocapitalize: 'off', inputmode: 'url', autocomplete: 'off', placeholder: t('profile.addressPh') });
  addr.value = s0.url;
  const alt = h('input', { type: 'text', spellcheck: 'false', autocapitalize: 'off', inputmode: 'url', autocomplete: 'off', placeholder: t('profile.optional'), 'data-field': 'alternate' });
  alt.value = s0.alternateUrl || '';
  const err = h('p', { class: 'form-error left', role: 'alert' });
  const saveBtn = h('button', { class: 'btn primary', type: 'button' }, h('span', null, t('profile.save')));
  const viaValue = h('span');
  const via = infoRow(t('profile.via'), viaValue);
  const changed = () => {
    const s = current();
    return !!s && (name.value.trim() !== (s.label || '') || addr.value.trim() !== s.url || alt.value.trim() !== (s.alternateUrl || ''));
  };
  const paint = () => {
    const dirty = changed();
    saveBtn.disabled = busy || !dirty;
    saveBtn.classList.toggle('loading', busy);
    saveBtn.firstChild.textContent = saved && !dirty ? t('profile.saved') : t('profile.save');
    // Mit zweiter Adresse: welche das aktive Profil gerade benutzt
    const s = current();
    via.hidden = !(s?.alternateUrl && id === state.activeServerId && state.connectedUrl);
    viaValue.replaceChildren(middleText(bareAddress(state.connectedUrl))); // eine lange Adresse kuerzt in der Mitte (115.9)
  };
  // Eingabetaste: ins naechste Feld, im letzten speichern (wie die Apple-App)
  const fields = [name, addr, alt];
  fields.forEach((f, i) => {
    f.addEventListener('input', () => {
      if (f.hasAttribute('aria-invalid')) err.textContent = ''; // die Meldung galt der alten Eingabe
      f.removeAttribute('aria-invalid');
      paint();
    });
    f.addEventListener('keydown', (e) => e.key === 'Enter' && (i < fields.length - 1 ? fields[i + 1].focus() : save()));
  });
  const profileError = (e, second) => {
    const key = second
      ? { SAME_ADDRESS: 'profile.sameAddress', PRIMARY_DOWN: 'profile.primaryDown', OTHER_SERVER: 'profile.alternateOther', PROFILE_UNKNOWN: 'profile.unknownThere', NO_PROFILE: 'profile.missing' }[e.code]
      : { PRIMARY_DOWN: 'profile.previousDown', OTHER_SERVER: 'profile.otherServer', PROFILE_EXISTS: 'profile.exists', NO_PROFILE: 'profile.missing' }[e.code];
    return key ? t(key) : e.message;
  };
  async function save() {
    if (busy || !changed()) return;
    busy = true;
    saved = false;
    err.textContent = '';
    paint();
    const wasActive = id === state.activeServerId;
    const oldId = id;
    let second = false; // der Fehler gehoert zur externen Adresse
    try {
      const r = await window.jc.updateProfile({ id, label: name.value, url: addr.value });
      Object.assign(state, { servers: r.state.servers, activeServerId: r.state.activeServerId, connectedUrl: r.state.connectedUrl });
      id = r.id;
      let s = current();
      name.value = s?.label || '';
      addr.value = s?.url ?? '';
      title.textContent = displayName(s);
      if (id !== oldId) {
        page.setAddress(`/settings/account?profile=${encodeURIComponent(id)}`);
        if (wasActive) invalidate(); // Seiten im Speicher kennen noch die alte Adresse (Bilder)
        document.dispatchEvent(new CustomEvent('profile-moved', { detail: { from: oldId, to: id } })); // die Oberflaeche kennt es unter seiner alten Kennung
      }
      // Danach die externe Adresse, wenn sie sich geaendert hat (eigene Pruefung: derselbe Server, das Profil ist dort angemeldet)
      if (s && alt.value.trim() !== (s.alternateUrl || '')) {
        second = true;
        const a = await window.jc.setProfileAlternate({ id, url: alt.value });
        Object.assign(state, { servers: a.state.servers, connectedUrl: a.state.connectedUrl });
        s = current();
      }
      alt.value = s?.alternateUrl || '';
      saved = true;
    } catch (e) {
      if (e.code !== 'NO_PROFILE' && e.code !== 'PROFILE_EXISTS') (second ? alt : addr).setAttribute('aria-invalid', 'true');
      err.replaceChildren(...connectProblem(e, profileError(e, second), save));
    } finally {
      busy = false;
      known = current() ?? known;
      paint();
    }
  }
  saveBtn.addEventListener('click', save);
  // Ersetzt die App still eine Adresse des Profils (connection.js settle), folgt die Seite; was der Nutzer schon geaendert hat, bleibt stehen
  const follow = () => {
    const s = current();
    if (!s) return;
    if (addr.value.trim() === known.url) addr.value = s.url;
    if (alt.value.trim() === (known.alternateUrl || '')) alt.value = s.alternateUrl || '';
    known = s;
    paint();
  };
  document.addEventListener(
    'profile-moved',
    ({ detail }) => {
      if (detail.from !== id) return;
      id = detail.to;
      page.setAddress(`/settings/account?profile=${encodeURIComponent(id)}`);
    },
    { signal: page.signal }
  );
  document.addEventListener('address-changed', follow, { signal: page.signal });

  const isActive = () => id === state.activeServerId;
  const switchRow = isActive()
    ? null
    : linkRow({
        ico: 'swap',
        label: t('profile.switch'),
        onclick: async () => {
          if (await switchProfile(id)) page.setAddress('/settings/account');
        }
      });
  const removeRow = linkRow({
    ico: 'trash',
    label: t('profile.remove'),
    danger: true,
    onclick: async () => {
      const active = isActive();
      const ok = await confirmDialog({ title: t('profile.removeTitle'), text: active ? t('profile.removeActive') : t('profile.removeOther', { name: displayName(current()) }), confirmLabel: t('profile.removeConfirm'), danger: true });
      if (!ok) return;
      const remove = async () => {
        const next = await removeProfile(id);
        page.setAddress('/settings/account');
        if (active) return document.dispatchEvent(new CustomEvent('relogin')); // abgemeldet: das naechste Profil oder die Anmeldung
        Object.assign(state, { servers: next.servers, activeServerId: next.activeServerId });
        toast(t('profile.removed'));
        page.show(accountPanel(page));
      };
      try {
        await runBusy(removeRow, remove, spins(removeRow)); // antwortet sein Server nicht, dauert es einige Sekunden
      } catch (e) {
        toast(e.message, { type: 'error' });
      }
    }
  });
  paint();
  return h(
    'div',
    { class: 'settings-stack' },
    h('div', { class: 'sub-head' }, backLink('/settings/account', t('set.sec.account')), title),
    groupWithFoot(
      t('profile.section'),
      foot(t('profile.foot')),
      fieldRow(t('profile.name'), name),
      fieldRow(t('profile.address'), addr),
      fieldRow(t('profile.alternate'), alt),
      via,
      infoRow(t('acct.server'), s0.name || '—'),
      infoRow(t('acct.user'), s0.userName),
      h('div', { class: 'setting save-row' }, err, saveBtn)
    ),
    groupWithFoot(null, foot(t('profile.removeFoot')), switchRow, removeRow)
  );
}
