import { h, icon, replaceKeepingFocus } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { api } from '../api.js';
import { state, activeServer } from '../state.js';
import { serverState } from '../connection.js';
import { toast, toastError, confirmDialog, isOverlayOpen, openModal, openMenu, pageStatus, runBusy } from '../ui.js';
import { ticksToSec } from '../utils.js';
import { pageError } from '../trouble.js';
import { group, infoRow, sectionPage, setting } from './settings-parts.js';

/**
 * Verwaltung fuer Jellyfin-Administratoren: Server (Info, Bibliotheken durchsuchen, Neustart, Herunterfahren), Aufgaben, Aktivitaet (Sitzungen und Protokoll), Benutzer.
 * Die Seite erscheint nur, wenn das Konto Administrator ist (state.isAdmin, aus der Richtlinie des Benutzers); der Server prueft es zusaetzlich und lehnt andere mit 403 ab.
 * Gefaehrliche Aktionen (Neustart, Herunterfahren, Loeschen) fragen vorher nach.
 */

// Bereiche mit ihrem Symbol, gefuellt wie in den Einstellungen (bis 1.2.127 Umrisse in anderer Groesse)
const SECTIONS = [
  ['server', 'hard-drives-fill'],
  ['tasks', 'list-checks-fill'],
  ['sessions', 'tv-fill'],
  ['users', 'users-fill']
];
const POLL_MS = 5000;
const { clock } = window.JCFormat;

const note = (text, cls = '') => h('p', { class: `admin-note ${cls}`.trim() }, text);

/** "vor 3 Stunden", "gerade eben"; null bei fehlendem oder ungueltigem Datum. */
function ago(dateStr, now = Date.now()) {
  const ms = Date.parse(dateStr ?? '');
  if (!Number.isFinite(ms)) return null;
  const sec = Math.round((ms - now) / 1000);
  if (Math.abs(sec) < 45) return t('admin.justNow');
  const rtf = new Intl.RelativeTimeFormat(getLocale(), { numeric: 'auto' });
  for (const [unit, size] of [['day', 86400], ['hour', 3600], ['minute', 60]]) {
    if (Math.abs(sec) >= size || unit === 'minute') return rtf.format(Math.round(sec / size), unit);
  }
  return null;
}

export const adminView = (params) =>
  sectionPage(
    {
      cls: 'admin',
      title: t('admin.title'),
      sections: SECTIONS.map(([id, symbol]) => ({ id, symbol, label: t(`admin.sec.${id}`), href: `#/admin/${id}` })),
      open: ({ section }) => adminSection(SECTIONS.some(([id]) => id === section) ? section : 'server')
    },
    params
  );

/** Ein Bereich der Verwaltung mit seinen Abfragen, bis ein anderer kommt. */
function adminSection(active) {
  const panel = h('div', { class: 'settings-panel' });
  let destroyed = false;
  let timer = null;

  // Im Bereich rechts neben der Leiste (im Inhalt): ohne Rechte ein Hinweis, sonst der Fehler mit "Erneut versuchen"
  const failure = (e, retry) =>
    e?.status === 403
      ? pageStatus({ symbol: 'shield', title: t('admin.only'), text: t('admin.onlyText'), inline: true })
      : pageStatus({ kind: 'failed', text: pageError(e, 'Verwaltung'), retry, inline: true });
  let acting = 0; // Aktionen, die noch laufen: solange zeichnet der Takt nichts neu (ihr Knopf zeigt, dass sie arbeiten)
  const guard = async (what, fn) => {
    acting++;
    try {
      return await fn();
    } catch (e) {
      toastError(e, e?.status === 403 ? t('admin.onlyText') : `${what}: ${e?.message ?? e}`);
      return undefined;
    } finally {
      acting--;
    }
  };
  /** Zeichnet den Bereich neu, ohne die Seite zu verlieren: bei wiederholten Abfragen bleibt die alte Ansicht, bis die neue da ist, und der Fokus auf seiner Zeile. */
  const show = (node) => {
    if (!destroyed) replaceKeepingFocus(panel, node);
  };
  const loading = note(t('action.loading'));
  /** Der Fehler zeigt sich nur, solange der Bereich noch nichts zeigt: beim Nachladen bleibt, was dasteht. */
  const fail = (e, retry) => panel.contains(loading) && show(failure(e, retry));
  let seq = 0;
  /** Eine neue Abfrage des Bereichs; die Antwort sagt, ob ihr Ergebnis noch zaehlt (die Seite steht noch, keine neuere Abfrage laeuft). */
  const newest = () => {
    const mine = ++seq;
    return () => !destroyed && mine === seq;
  };
  let asking = 0; // laufende Abfragen: solange fragt der Takt nicht noch einmal, sonst ueberholte er jede Antwort (und jeden Fehler), die laenger braucht als er
  const ask = async (query) => {
    asking++;
    try {
      return await query;
    } finally {
      asking--;
    }
  };

  // ---------- Server ----------
  async function serverPanel(first = true) {
    const current = newest();
    if (first) panel.replaceChildren(loading);
    let info;
    try {
      info = await api.getSystemInfo();
    } catch (e) {
      return current() && fail(e, () => serverPanel());
    }
    if (!current()) return;
    const yes = (v) => (v ? t('admin.yes') : t('admin.no'));
    const startScan = async () => {
      if (await guard(t('admin.scan'), () => api.refreshLibrary().then(() => true))) toast(t('admin.scanStarted'));
    };
    const scan = h('button', { class: 'btn glass sm', type: 'button', onclick: () => runBusy(scan, startScan) }, icon('refresh', 16), h('span', null, t('admin.scanNow')));
    const name = info.ServerName || 'Jellyfin';
    const restart = h('button', { class: 'btn danger sm', type: 'button' }, icon('power', 16), h('span', null, t('admin.restartBtn')));
    restart.addEventListener('click', async () => {
      if (!(await confirmDialog({ title: t('admin.restartTitle'), text: t('admin.restartText'), confirmLabel: t('admin.restartConfirm'), danger: true }))) return;
      if (!(await confirmDialog({ title: t('admin.lastAsk'), text: t('admin.restartLast', { name }), confirmLabel: t('admin.restartConfirm'), danger: true }))) return;
      if (await guard(t('admin.restart'), () => api.restartServer().then(() => true))) toast(t('admin.restartSent'));
    });
    const shutdown = h('button', { class: 'btn danger sm', type: 'button' }, icon('power', 16), h('span', null, t('admin.shutdownBtn')));
    shutdown.addEventListener('click', async () => {
      if (!(await confirmDialog({ title: t('admin.shutdownTitle'), text: t('admin.shutdownText'), confirmLabel: t('admin.shutdownConfirm'), danger: true }))) return;
      if (!(await confirmDialog({ title: t('admin.lastAsk'), text: t('admin.shutdownLast', { name }), confirmLabel: t('admin.shutdownConfirm'), danger: true }))) return;
      if (await guard(t('admin.shutdown'), () => api.shutdownServer().then(() => true))) toast(t('admin.shutdownSent'));
    });
    show(
      h(
        'div',
        { class: 'settings-stack' },
        group(
          t('admin.grp.server'),
          infoRow(t('admin.server.name'), name),
          infoRow(t('admin.server.version'), [info.ProductName, info.Version].filter(Boolean).join(' ')),
          infoRow(t('admin.server.os'), info.OperatingSystemDisplayName || info.OperatingSystem || '–'),
          infoRow(t('admin.server.address'), info.LocalAddress || '–'),
          infoRow(t('admin.server.pending'), yes(info.HasPendingRestart))
        ),
        group(t('admin.grp.library'), setting(t('admin.scan'), t('admin.scanDesc'), scan)),
        group(t('admin.grp.danger'), setting(t('admin.restart'), t('admin.restartDesc'), restart), setting(t('admin.shutdown'), t('admin.shutdownDesc'), shutdown))
      )
    );
  }

  // ---------- Aufgaben ----------
  async function tasksPanel(first = true) {
    const current = newest();
    if (first) panel.replaceChildren(loading);
    let tasks;
    try {
      tasks = await ask(api.getScheduledTasks());
    } catch (e) {
      return current() && fail(e, () => tasksPanel());
    }
    if (!current()) return;
    if (!tasks.length) return show(pageStatus({ symbol: 'list', title: t('admin.tasks.empty'), inline: true }));
    const byCategory = new Map();
    for (const task of tasks) {
      const key = task.Category || '';
      if (!byCategory.has(key)) byCategory.set(key, []);
      byCategory.get(key).push(task);
    }
    const statusText = (task) => {
      if (task.State === 'Running' || task.State === 'Cancelling') return t('admin.tasks.running', { p: Math.round(task.CurrentProgressPercentage ?? 0) });
      const r = task.LastExecutionResult;
      if (!r) return t('admin.tasks.never');
      return t('admin.tasks.last', { when: ago(r.EndTimeUtc ?? r.StartTimeUtc) ?? '–', status: t(`admin.tasks.status.${r.Status}`) });
    };
    const rows = [];
    for (const [category, list] of byCategory) {
      rows.push(
        group(
          category,
          ...list.map((task) => {
            const running = task.State === 'Running';
            const failed = !running && task.LastExecutionResult?.Status === 'Failed';
            const b = h('button', { class: `btn ${running ? 'danger' : 'glass'} sm`, type: 'button', 'data-task': task.Id }, icon(running ? 'stop' : 'play', 14), h('span', null, running ? t('admin.tasks.stop') : t('admin.tasks.start')));
            b.disabled = task.State === 'Cancelling';
            const act = async () => {
              const ok = await guard(task.Name, () => (running ? api.stopTask(task.Id) : api.startTask(task.Id)).then(() => true));
              if (ok) toast(t(running ? 'admin.tasks.stopped' : 'admin.tasks.started', { name: task.Name }));
              await tasksPanel(false);
            };
            b.addEventListener('click', () => runBusy(b, act));
            const bar = running ? h('div', { class: 'admin-bar', role: 'progressbar', 'aria-valuenow': String(Math.round(task.CurrentProgressPercentage ?? 0)) }, h('i', { style: { width: `${Math.min(100, Math.max(2, task.CurrentProgressPercentage ?? 0))}%` } })) : null;
            return h(
              'div',
              { class: `setting admin-task${failed ? ' failed' : ''}`, 'data-key': `task-${task.Id}` },
              h('div', { class: 'setting-text' }, h('div', { class: 'setting-label' }, task.Name), task.Description ? h('div', { class: 'setting-desc' }, task.Description) : null, h('div', { class: `admin-status${running ? ' run' : failed ? ' bad' : ''}` }, statusText(task)), bar),
              h('div', { class: 'setting-control' }, b)
            );
          })
        )
      );
    }
    show(h('div', { class: 'settings-stack' }, rows));
  }

  // ---------- Aktivitaet: Sitzungen und Protokoll ----------
  async function sessionsPanel(first = true) {
    const current = newest();
    if (first) panel.replaceChildren(loading);
    let sessions;
    let log;
    try {
      [sessions, log] = await ask(Promise.all([api.getSessions(), api.getActivity(60)]));
    } catch (e) {
      return current() && fail(e, () => sessionsPanel());
    }
    if (!current()) return;
    const sessionRows = sessions.length
      ? sessions.map((s) => {
          const np = s.NowPlayingItem;
          let line = t('admin.sessions.idle');
          if (np) {
            const pos = ticksToSec(s.PlayState?.PositionTicks ?? 0);
            const total = ticksToSec(np.RunTimeTicks ?? 0);
            line = `${np.SeriesName ? `${np.SeriesName} · ` : ''}${np.Name}${total ? ` (${clock(pos)} / ${clock(total)})` : ''}${s.PlayState?.IsPaused ? ` · ${t('admin.sessions.paused')}` : ''}`;
          }
          return h(
            'div',
            { class: `setting admin-session${np ? ' playing' : ''}` },
            h('div', { class: 'setting-text' }, h('div', { class: 'setting-label' }, s.UserName || '–'), h('div', { class: 'setting-desc' }, [s.Client, s.DeviceName].filter(Boolean).join(' · ')), h('div', { class: `admin-status${np ? ' run' : ''}` }, line)),
            h('div', { class: 'setting-control admin-when' }, ago(s.LastActivityDate) ?? '')
          );
        })
      : [h('div', { class: 'setting' }, h('div', { class: 'setting-desc' }, t('admin.sessions.empty')))];
    const logRows = log.length
      ? log.map((e) =>
          h(
            'div',
            { class: `setting admin-log sev-${String(e.Severity ?? 'Info').toLowerCase()}` },
            h('div', { class: 'setting-text' }, h('div', { class: 'setting-label' }, e.Name), e.ShortOverview ? h('div', { class: 'setting-desc' }, e.ShortOverview) : null),
            h('div', { class: 'setting-control admin-when', title: e.Date ? new Date(e.Date).toLocaleString(getLocale()) : '' }, ago(e.Date) ?? '')
          )
        )
      : [h('div', { class: 'setting' }, h('div', { class: 'setting-desc' }, t('admin.activity.empty')))];
    show(h('div', { class: 'settings-stack' }, group(t('admin.sessions'), ...sessionRows), group(t('admin.activity'), ...logRows)));
  }

  // ---------- Benutzer ----------
  async function usersPanel(first = true) {
    const current = newest();
    if (first) panel.replaceChildren(loading);
    let users;
    try {
      users = await api.getUsers();
    } catch (e) {
      return current() && fail(e, () => usersPanel());
    }
    if (!current()) return;
    const norm = (id) => String(id ?? '').replace(/-/g, '').toLowerCase();
    const me = norm(activeServer()?.userId);
    const create = h('button', { class: 'btn primary sm', type: 'button' }, icon('plus', 16), h('span', null, t('admin.users.new')));
    create.addEventListener('click', () => createUserDialog());
    const rows = users
      .sort((a, b) => String(a.Name).localeCompare(String(b.Name), getLocale()))
      .map((u) => {
        const isMe = !!me && norm(u.Id) === me;
        const chips = [
          u.Policy?.IsAdministrator ? h('span', { class: 'admin-chip' }, t('admin.users.admin')) : null,
          u.Policy?.IsDisabled ? h('span', { class: 'admin-chip bad' }, t('admin.users.disabled')) : null,
          u.HasPassword === false ? h('span', { class: 'admin-chip warn' }, t('admin.users.noPw')) : null,
          isMe ? h('span', { class: 'admin-chip' }, t('admin.users.you')) : null
        ];
        const last = ago(u.LastActivityDate ?? u.LastLoginDate);
        const more = h('button', { class: 'btn glass sm icon-only', type: 'button', title: t('action.more'), 'aria-label': `${t('action.more')}: ${u.Name}`, 'aria-haspopup': 'menu' }, icon('more', 18));
        more.addEventListener('click', () => {
          const entries = [
            ...(u.Policy?.IsAdministrator ? [] : [{ id: 'toggle', label: t(u.Policy?.IsDisabled ? 'admin.users.enable' : 'admin.users.disable') }]),
            { id: 'reset', label: t('admin.users.resetPw') },
            { id: 'setpw', label: t('admin.users.setPw') },
            { separator: true },
            { id: 'delete', label: t('admin.users.delete'), danger: true }
          ];
          openMenu(more, entries, { align: 'right', onPick: (e) => userAction(e.id, u) });
        });
        return h(
          'div',
          { class: `setting admin-user${u.Policy?.IsDisabled ? ' off' : ''}`, 'data-user': u.Name, 'data-key': `user-${u.Id}` },
          h('div', { class: 'setting-text' }, h('div', { class: 'setting-label' }, u.Name, ' ', chips), h('div', { class: 'setting-desc' }, last ? t('admin.users.last', { when: last }) : t('admin.users.never'))),
          h('div', { class: 'setting-control' }, isMe ? null : more)
        );
      });
    show(h('div', { class: 'settings-stack' }, h('div', { class: 'btn-row' }, create), group(t('admin.sec.users'), ...rows)));
  }

  /** Eine Aktion an einem Benutzer; hat sie etwas geaendert, zeigt die Liste danach an ihrem Platz den Stand des Servers. */
  async function userAction(id, u) {
    let changed = false;
    if (id === 'toggle') {
      const disable = !u.Policy?.IsDisabled;
      changed = await guard(u.Name, () => api.setUserDisabled(u.Id, disable).then(() => true));
      if (changed) toast(t(disable ? 'admin.users.disabledDone' : 'admin.users.enabledDone', { name: u.Name }));
    } else if (id === 'reset') {
      if (!(await confirmDialog({ title: t('admin.users.resetTitle', { name: u.Name }), text: t('admin.users.resetText'), confirmLabel: t('admin.users.resetConfirm'), danger: true }))) return;
      changed = await guard(u.Name, () => api.resetUserPassword(u.Id).then(() => true));
      if (changed) toast(t('admin.users.resetDone', { name: u.Name }));
    } else if (id === 'setpw') {
      changed = await passwordDialog(u);
    } else if (id === 'delete') {
      if (!(await confirmDialog({ title: t('admin.users.deleteTitle', { name: u.Name }), text: t('admin.users.deleteText'), confirmLabel: t('admin.users.deleteConfirm'), danger: true }))) return;
      changed = await guard(u.Name, () => api.deleteUser(u.Id).then(() => true));
      if (changed) toast(t('admin.users.deleted', { name: u.Name }));
    }
    if (changed && !destroyed) usersPanel(false);
  }

  function createUserDialog() {
    const name = h('input', { class: 'field', type: 'text', maxlength: 64, autocomplete: 'off', spellcheck: 'false' });
    const pw = h('input', { class: 'field', type: 'password', maxlength: 200, autocomplete: 'new-password' });
    const err = h('p', { class: 'mdl-error', hidden: true });
    const submit = async (close) => {
      err.hidden = true;
      if (!name.value.trim()) {
        err.textContent = t('admin.users.nameMissing');
        err.hidden = false;
        return name.focus();
      }
      try {
        const u = await api.createUser(name.value, pw.value);
        close();
        toast(t('admin.users.created', { name: u?.Name ?? name.value.trim() }));
        if (!destroyed) usersPanel(false);
      } catch (e) {
        err.textContent = e?.message ?? String(e);
        err.hidden = false;
      }
    };
    openModal({
      title: t('admin.users.new'),
      body: h('div', { class: 'mdl-form' }, h('label', { class: 'mdl-field' }, h('span', null, t('admin.users.name')), name), h('label', { class: 'mdl-field' }, h('span', null, t('admin.users.password')), pw), err),
      actions: [
        { label: t('action.cancel'), onclick: (close) => close() },
        { label: t('admin.users.create'), primary: true, onclick: submit }
      ]
    });
  }

  /** Neues Passwort fuer einen Benutzer; true, wenn der Server es uebernommen hat. */
  function passwordDialog(u) {
    return new Promise((resolve) => {
      const pw = h('input', { class: 'field', type: 'password', maxlength: 200, autocomplete: 'new-password' });
      const err = h('p', { class: 'mdl-error', hidden: true });
      const submit = async (close) => {
        err.hidden = true;
        if (!pw.value) {
          err.textContent = t('admin.users.pwMissing');
          err.hidden = false;
          return pw.focus();
        }
        try {
          await api.setUserPassword(u.Id, pw.value);
          close();
          toast(t('admin.users.setDone', { name: u.Name }));
          resolve(true);
        } catch (e) {
          err.textContent = e?.message ?? String(e);
          err.hidden = false;
        }
      };
      openModal({
        title: t('admin.users.setTitle', { name: u.Name }),
        body: h('div', { class: 'mdl-form' }, h('label', { class: 'mdl-field' }, h('span', null, t('admin.users.password')), pw), err),
        onCancel: () => resolve(false),
        actions: [
          { label: t('action.cancel'), onclick: (close) => (close(), resolve(false)) },
          { label: t('admin.users.setConfirm'), primary: true, onclick: submit }
        ]
      });
    });
  }

  // ---------- Aufbau ----------
  const load = { server: serverPanel, tasks: tasksPanel, sessions: sessionsPanel, users: usersPanel }[active];
  /** Den Stand des Servers still nachladen, wenn gerade nichts dagegen spricht: ein offenes Menue haengt an dem, was dasteht, an einem Fehler keines. */
  const refresh = () => {
    if (acting || document.hidden || document.documentElement.classList.contains('playing') || (isOverlayOpen() && !panel.querySelector('.page-status'))) return;
    load(false);
  };
  if (!state.isAdmin) {
    panel.append(failure({ status: 403 }));
  } else {
    load();
    // Aufgaben und Aktivitaet aktualisieren sich von selbst (Fortschritt, wer gerade schaut), solange die Seite offen und im Blick ist. Antwortet der Server
    // nicht, sieht der Takt der App nach ihm (connection.js)
    if (active === 'tasks' || active === 'sessions') timer = setInterval(() => asking || serverState() === 'unreachable' || refresh(), POLL_MS);
  }

  return {
    id: active,
    panel,
    refreshContent: () => state.isAdmin && refresh(),
    destroy() {
      destroyed = true;
      clearInterval(timer);
    }
  };
}
