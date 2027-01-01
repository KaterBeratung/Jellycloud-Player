// Einstellungen > Info: Name und Version, Datenschutz, Lizenzen und Protokolle, Updates, Tastenkuerzel
import { h, icon, replaceKeepingFocus } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { state } from '../state.js';
import { runBusy, toast } from '../ui.js';
import { fmtSize } from '../utils.js';
import { foot, group, groupWithFoot, linkRow } from './settings-parts.js';

/** Datenschutzerklaerung von Jellycloud, unter Info leicht erreichbar (wie die Apple-App, Build 101). */
const PRIVACY_URL = 'https://jellycloud.de/datenschutz/';

/** Diagnose fuer Handy und Browser (Einstellungen > Info): Plattform, ob die Huelle der App geladen ist (sonst mit Grund) und die Version der Browser-Engine; hilft beim Melden von Fehlern. */
function diagLine() {
  const engine = /Chrome\/(\d+)/.exec(navigator.userAgent)?.[1] ?? '?';
  const shell = ['android', 'ios'].includes(state.platform) ? (window.JCHost ? 'ok' : `missing${window.JCHostError ? `: ${window.JCHostError}` : ''}`) : '-';
  return t('set.diag', { p: state.platform, h: shell, v: engine });
}

// ---------- Updates ----------
function updatesBlock(page) {
  const text = h('div', { class: 'setting-desc upd-text', role: 'status', 'aria-live': 'polite' });
  const bar = h('div', { class: 'upd-bar', role: 'progressbar', 'aria-label': t('upd.title'), 'aria-valuemin': 0, 'aria-valuemax': 100 }, h('i'));
  const notesText = h('div', { class: 'upd-notes-text' });
  const notes = h('div', { class: 'upd-notes' }, h('div', { class: 'setting-label' }, t('upd.notes')), notesText);
  const buttons = h('div', { class: 'upd-buttons' });
  let buttonKey = '';

  const pct = (u) => (u.size ? Math.min(100, Math.floor(((u.received ?? 0) / u.size) * 100)) : 0);
  const describeUpdate = (u) => {
    switch (u.status) {
      case 'checking':
        return t('upd.checking');
      case 'none':
        return t('upd.none', { time: new Date(u.checkedAt).toLocaleString(getLocale()) });
      case 'available':
        return t('upd.available', { v: u.version, size: fmtSize(u.size) });
      case 'downloading':
        return t('upd.downloading', { v: u.version, pct: pct(u) });
      case 'ready':
        return t('upd.ready', { v: u.version }) + (u.supported ? '' : ` ${t('upd.devOnly')}`);
      case 'installing':
        return t('upd.installing');
      case 'error':
        return u.error;
      default:
        return t('upd.idle');
    }
  };

  // Jede Aktion setzt den vom Hauptprozess gemeldeten Stand; Fehler (zum Beispiel "erst nach der Wiedergabe") erscheinen als Hinweis
  const act = (fn) => async () => {
    try {
      const next = await fn();
      if (next && typeof next === 'object') {
        state.update = next;
        paint();
      }
    } catch (e) {
      toast(e.message, { type: 'error' });
    }
  };
  // Waehrend der Suche bleibt der Knopf stehen und zeigt, dass sie laeuft: gesperrt verloere er den Fokus
  const mk = (label, ic, fn, { primary = false, disabled = false, busy = false } = {}) => {
    const b = h('button', { class: `btn ${primary ? 'primary' : 'glass'} sm${busy ? ' loading' : ''}`, type: 'button', disabled }, icon(ic, 16), h('span', null, label));
    if (!busy) b.addEventListener('click', () => runBusy(b, act(fn)));
    return b;
  };
  const check = (busy = false) => mk(t('upd.check'), 'refresh', () => window.jc.checkUpdate(), { busy });
  const buttonsFor = (u) => {
    switch (u.status) {
      case 'checking':
        return [check(true)];
      case 'available':
        return [mk(t('upd.download'), 'download', () => window.jc.downloadUpdate(), { primary: true }), check()];
      case 'downloading':
        return [mk(t('upd.cancel'), 'x', () => window.jc.cancelUpdate())];
      case 'ready':
        return [mk(t('upd.install'), 'power', () => window.jc.installUpdate(), { primary: true, disabled: !u.supported })];
      case 'installing':
        return [];
      case 'error':
        return [u.version ? mk(t('upd.retry'), 'download', () => window.jc.downloadUpdate(), { primary: true }) : check(), ...(u.version ? [check()] : [])];
      default:
        return [check()];
    }
  };

  function paint() {
    const u = state.update ?? { status: 'idle', supported: false };
    text.textContent = describeUpdate(u);
    text.classList.toggle('bad', u.status === 'error');
    bar.hidden = u.status !== 'downloading';
    if (u.status === 'downloading') {
      bar.firstChild.style.width = `${pct(u)}%`;
      bar.setAttribute('aria-valuenow', String(pct(u)));
    }
    const showNotes = !!u.notes && !!u.version && ['available', 'downloading', 'ready', 'error'].includes(u.status);
    notes.hidden = !showNotes;
    notesText.textContent = showNotes ? u.notes : '';
    // Knoepfe nur neu bauen, wenn sich der Zustand aendert (waehrend des Ladens kommen viele Fortschrittsmeldungen, der Fokus soll bleiben)
    const key = `${u.status}|${u.version ?? ''}|${u.supported ? 1 : 0}`;
    if (key !== buttonKey) {
      buttonKey = key;
      replaceKeepingFocus(buttons, ...buttonsFor(u));
    }
  }
  paint();
  document.addEventListener('update-state', paint, { signal: page.signal });
  return h('div', { class: 'upd' }, text, buttons, bar, notes);
}

// ---------- Tastenkuerzel ----------
const keyList = (title, rows) => group(title, h('dl', { class: 'keys' }, rows.flatMap(([keys, what]) => [h('dt', null, keys.map((k) => h('kbd', null, k))), h('dd', null, what)])));

/** Was die Tasten tun (app.js und src/player/player.js); die Spruenge nennen die eingestellten Sekunden. */
function shortcuts() {
  const { seekSmall, seekBig } = state.settings.player;
  const [ctrl, shift] = [t('key.ctrl'), t('key.shift')];
  return [
    keyList(t('set.shortcutsApp'), [
      [[`${ctrl}+1 – 5`], t('key.tabs')],
      [[`${ctrl}+K`, '/'], t('key.search')],
      [['F5', `${ctrl}+R`], t('key.reload')],
      [[`${ctrl}+${shift}+R`], t('key.reloadAll')],
      [[t('key.backspace'), 'Alt+←'], t('key.goBack')]
    ]),
    keyList(t('set.shortcuts'), [
      [[t('key.space'), 'K'], t('key.pause')],
      [['←', '→'], t('key.seek', { n: seekSmall })],
      [['J', 'L'], t('key.seek', { n: seekBig })],
      [[`${shift}+←`, `${shift}+→`], t('key.seek', { n: 3 * seekBig })],
      [['0 – 9'], t('key.jump')],
      [['[', ']'], t('key.speed')],
      [['↑', '↓'], t('key.volume')],
      [['M'], t('key.mute')],
      [['A', 'S'], t('key.tracks')],
      [['N'], t('key.next')],
      [['E'], t('key.episodes')],
      [['I'], t('key.info')],
      [['F', 'F11'], t('key.fullscreen')],
      [['Esc'], t('key.back')]
    ])
  ];
}

export function aboutPanel(page) {
  const desktop = state.platform === 'desktop';
  const facts = desktop ? [t('set.aboutText')] : [t('set.aboutTextMobile'), t('set.licensesTextMobile'), diagLine()];
  const card = h(
    'div',
    { class: 'about-card' },
    // Am Rechner das App-Symbol wie in Apples "Ueber"-Fenster, aus derselben Datei wie Fenster und Taskleiste; Handy und Browser haben die Datei nicht
    desktop ? h('img', { class: 'about-icon', src: '../../build/icon.ico', alt: '' }) : h('div', { class: 'brand-mark lg' }, icon('cloud-logo', 64)),
    h('div', null, h('h2', null, 'Jellycloud Player'), [`${t('set.version')} ${state.appVersion}`, ...facts].map((text) => h('p', { class: 'setting-desc' }, text)))
  );
  const outside = (ico, label, open, sub = '') => linkRow({ ico, label, sub, end: 'external', onclick: () => open().catch((e) => toast(e.message, { type: 'error' })) });
  const privacy = outside('shield', t('set.privacy'), () => window.jc.openExternal(PRIVACY_URL));
  return h(
    'div',
    { class: 'settings-stack' },
    desktop
      ? groupWithFoot(null, foot(t('set.playbackLogText')), card, privacy, outside('list', t('set.licenses'), () => window.jc.openNotices(), t('set.licensesText')), outside('folder', t('set.playbackLog'), () => window.jc.showPlaybackLog()))
      : group(null, card, privacy),
    desktop ? group(t('upd.title'), updatesBlock(page)) : null,
    ['ios', 'android'].includes(state.platform) ? null : shortcuts() // auf dem Handy ohne Tastatur sinnlos
  );
}
