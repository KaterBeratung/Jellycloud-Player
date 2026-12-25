// Einstellungen > Discord (Rich Presence): was gerade laeuft, steht im Discord-Profil. Nur im Desktop-Programm (Hauptprozess, discord-presence.js).
import { h, icon } from '../dom.js';
import { t } from '../i18n.js';
import { state, activeServer } from '../state.js';
import { runBusy, toast, toggle } from '../ui.js';
import { group, linkRow, menuSelect, setting } from './settings-parts.js';

const PORTAL_URL = 'https://discord.com/developers/applications';

function statusText(s) {
  const who = s.user ? ` (${s.user})` : '';
  switch (s.state) {
    case 'showing':
      return t('dc.st.showing', { who });
    case 'idle':
      return s.user ? t('dc.st.connected', { user: s.user }) : t('dc.st.ready');
    case 'no-discord':
      return t('dc.st.noDiscord');
    case 'bad-id':
      return t('dc.st.badId');
    case 'invalid-id':
      return t('dc.st.invalidId');
    case 'no-id':
      return t('dc.st.noId');
    case 'error':
      return t('dc.st.error', { msg: s.error || '?' });
    default:
      return t('dc.st.off');
  }
}

export function discordPanel(page) {
  const dc = () => state.settings.discord ?? {};
  const setDiscord = (patch) => {
    state.settings.discord = { ...dc(), ...patch };
    page.saveSoon({ discord: patch });
    setTimeout(paint, 700); // der Hauptprozess braucht einen Augenblick, dann steht der neue Stand
  };
  const status = h('div', { class: 'dc-status', role: 'status', 'aria-live': 'polite' });
  const testOut = h('div', { class: 'dc-test', role: 'status', 'aria-live': 'polite' });
  async function paint() {
    const s = await window.jc.discordStatus().catch(() => null);
    if (!s) return; // der Hauptprozess antwortet nicht: die Zeile bleibt, wie sie ist
    const text = statusText(s);
    if (status.textContent !== text) status.textContent = text; // dieselbe Angabe liest ein Bildschirmleser sonst alle zwei Sekunden vor
    status.dataset.state = s.state;
  }
  paint();
  const poll = setInterval(paint, 2000);
  page.signal.addEventListener('abort', () => clearInterval(poll));

  // Ist die Discord-Anwendung eingebaut, braucht niemand eine ID: das Feld ist dann nur fuer eine eigene Anwendung (mit eigenem Symbol) da
  const builtIn = !!state.discordBuiltIn;
  const idInput = h('input', { class: 'field dc-id', type: 'text', inputmode: 'numeric', maxlength: 20, placeholder: builtIn ? t('dc.builtInPh') : '123456789012345678', autocomplete: 'off', spellcheck: 'false', 'aria-label': builtIn ? t('dc.clientIdOptional') : t('dc.clientId') });
  idInput.value = dc().clientId ?? '';
  idInput.addEventListener('input', () => {
    const v = idInput.value.replace(/\D/g, '').slice(0, 20); // die Application-ID besteht nur aus Ziffern
    if (v !== idInput.value) idInput.value = v;
    testOut.textContent = '';
    setDiscord({ clientId: v });
  });
  const portal = linkRow({ ico: 'globe', label: t('dc.openPortal'), end: 'external', onclick: () => window.jc.openExternal(PORTAL_URL).catch((e) => toast(e.message, { type: 'error' })) });
  const showTest = (kind, text) => {
    testOut.className = `dc-test ${kind}`;
    testOut.textContent = text;
  };
  const test = async () => {
    showTest('', t('dc.testing'));
    try {
      const r = await window.jc.discordTest(idInput.value);
      const failure = { 'invalid-id': 'dc.st.invalidId', busy: 'dc.testBusy', 'no-discord': 'dc.st.noDiscord', 'bad-id': 'dc.st.badId' }[r.kind];
      if (r.ok) showTest('ok', t('dc.testOk', { user: r.user || '?' }));
      else showTest('fail', failure ? t(failure) : t('dc.st.error', { msg: r.message || r.kind }));
      paint();
    } catch (e) {
      showTest('fail', e.message);
    }
  };
  const testBtn = h('button', { class: 'btn glass sm', type: 'button', onclick: () => runBusy(testBtn, test) }, icon('refresh', 15), h('span', null, t('dc.test')));

  // Name der Aktivitaet in Discord ("Schaut <Name>"): frei waehlbar, leer = "Jellycloud Player"; der Knopf setzt den Namen des Servers ein
  const nameInput = h('input', { class: 'field dc-name-input', type: 'text', maxlength: 128, placeholder: t('dc.namePh'), autocomplete: 'off', spellcheck: 'false', 'aria-label': t('dc.name') });
  nameInput.value = dc().name ?? '';
  nameInput.addEventListener('input', () => setDiscord({ name: nameInput.value }));
  const serverName = (activeServer()?.name ?? '').trim();
  const nameServer = h('button', { class: 'btn glass sm', type: 'button', disabled: !serverName }, h('span', null, t('dc.nameServer')));
  nameServer.addEventListener('click', () => {
    nameInput.value = serverName;
    setDiscord({ name: serverName });
  });
  const posterOptions = ['auto', 'tmdb', 'server', 'off'].map((v) => ({ value: v, label: t(`dc.poster.${v}`) }));
  const idRow = setting(builtIn ? t('dc.clientIdOptional') : t('dc.clientId'), builtIn ? t('dc.clientIdOptionalDesc') : t('dc.clientIdDesc'), idInput);
  const steps = h('ol', { class: 'dc-steps' }, [1, 2, 3, 4].map((n) => h('li', null, t(`dc.help${n}`))));
  return h(
    'div',
    { class: 'settings-stack' },
    h('p', { class: 'settings-intro' }, t('dc.intro')),
    group(
      t('dc.grpMain'),
      setting(t('dc.enable'), t('dc.enableDesc'), toggle(!!dc().enabled, (v) => setDiscord({ enabled: v }), t('dc.enable'))),
      builtIn ? null : idRow,
      setting(t('dc.conn'), [status, testOut], testBtn)
    ),
    group(
      t('dc.grpShow'),
      setting(t('dc.name'), t('dc.nameDesc'), h('div', { class: 'dc-name' }, nameInput, nameServer)),
      setting(t('dc.poster'), t('dc.posterDesc'), menuSelect(posterOptions, dc().poster ?? 'auto', (v) => setDiscord({ poster: v }))),
      setting(t('dc.hideTitle'), t('dc.hideTitleDesc'), toggle(!!dc().hideTitle, (v) => setDiscord({ hideTitle: v }), t('dc.hideTitle'))),
      setting(t('dc.button'), t('dc.buttonDesc'), toggle(!!dc().button, (v) => setDiscord({ button: v }), t('dc.button')))
    ),
    // Mit eingebauter Anwendung ist die eigene nur ein Zusatz; ohne sie ist die Anleitung die Einrichtung
    group(t(builtIn ? 'dc.grpOwn' : 'dc.grpHelp'), builtIn ? idRow : null, portal, steps)
  );
}
