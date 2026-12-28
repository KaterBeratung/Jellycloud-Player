// Gemeldete Probleme bei Seerr (wie IssuesView und IssueView der Apple-App, Build 94): eine Seite unter "Anfragen" mit den Meldungen (Offen/Gelöst),
// je Meldung eine Zeile wie eine Mitteilung (Plakat, Titel, Art mit Staffel und Folge, Stand als Tag, wer wann gemeldet hat); die Seite einer Meldung
// mit dem Verlauf als Gespraech (eigene Beitraege rechts), Antwortfeld fest unten, "Als gelöst markieren"/"Wieder öffnen" und "Meldung löschen" im Menue.
// Rechte wie Seerr (SeerrIssueRules): antworten und den Stand aendern darf, wer Probleme verwaltet, und der Meldende; loeschen der Verwalter, der
// Meldende nur, solange niemand geantwortet hat. Seerr entscheidet; eine abgelehnte Aktion erscheint als Hinweis.
// Beide Seiten holen den Stand bei jeder Rueckkehr neu (antwortete Seerr zuletzt nicht, sehen sie erst nach); was schon dasteht, bleibt stehen, bis er da ist.
import { arrange, h, icon } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { seerrApi, tmdbImage } from '../api.js';
import { backLink, confirmDialog, lazyImage, openMenu, pageStatus, segmented, showPageStatus, toast } from '../ui.js';
import { mediaTag } from '../tags.js';
import { redirect } from '../router.js';
import { revisitSeerr, seerrAway, seerrState, seerrUser } from '../connection.js';
import { knownMedia, loadMedia } from '../seerr-media.js';
import { openSeerrTitle } from '../seerr-open.js';
import { sayExpired, seerrExpired, seerrStatus } from '../seerr-status.js';
import { pageError, seerrMessage } from '../trouble.js';

const Issues = window.JCSeerrRequests.issues;
const Tags = window.JCMediaTags;

const perms = () => seerrUser()?.permissions ?? 0;
const viewer = () => seerrUser()?.id ?? null;
/** Wovon abhaengt, was die Seiten zeigen duerfen: der Stand der Verbindung, das Konto und seine Rechte. */
const access = () => `${seerrState()}|${viewer()}|${perms()}`;

const dateText = (iso) => (iso ? new Intl.DateTimeFormat(getLocale(), { day: 'numeric', month: 'short', year: 'numeric' }).format(new Date(iso)) : '');
const timeText = (iso) => (iso ? new Intl.DateTimeFormat(getLocale(), { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }).format(new Date(iso)) : '');
/** "Gemeldet von dir am 21. Nov. 2026" bzw. mit dem Namen des Meldenden. */
function origin(issue) {
  const who = viewer() !== null && issue.creatorId === viewer() ? t('req.detail.you') : issue.creatorName;
  const day = dateText(issue.created);
  return t(who ? (day ? 'issues.byOn' : 'issues.by') : day ? 'issues.on' : 'issues.reported', { who, date: day });
}
function stateTag(issue) {
  const tag = Tags.seerr(Issues.stateKind(issue), getLocale());
  const text = t(issue.open ? 'issues.open' : 'issues.resolved');
  return tag ? mediaTag({ ...tag, text, short: text }, { size: 'compact', surface: 'page' }) : null;
}

/** Eine Zeile (wie eine Mitteilung): Plakat, Titel, Art, Stand und Herkunft. In der Liste fuehrt sie zur Meldung, als deren Kopf (head) zum Titel. */
function issueRow(issue, { head = false } = {}) {
  const poster = h('div', { class: 'notice-poster-host' });
  const name = h('span');
  const row = h(
    'a',
    { class: `notice-card issue-row${head ? ' head' : ''}`, href: head ? `#/seerr/${issue.mediaType}/${issue.tmdbId}` : `#/issues/${issue.id}`, 'data-id': issue.id },
    poster,
    h('div', { class: 'notice-text' }, h('div', { class: 'notice-title' }, name), h('p', { class: 'notice-message' }, Issues.subject(issue, t)), h('div', { class: 'notice-meta' }, stateTag(issue), h('span', null, origin(issue))))
  );
  // Titel und Plakat kommen nach (seerr-media.js); liessen sie sich nicht laden, "Film" bzw. "Serie"
  const paint = (media) => {
    name.textContent = media === undefined ? '…' : media?.title ?? t(`seerr.${issue.mediaType}`);
    poster.replaceChildren(lazyImage(tmdbImage('w185', media?.posterPath), { cls: 'notice-poster', fallback: media?.title ?? '' }));
  };
  paint(knownMedia(issue));
  if (knownMedia(issue) === undefined) loadMedia(issue).then(paint, () => paint(null));
  if (head)
    row.addEventListener('click', (e) => {
      e.preventDefault();
      openSeerrTitle({ mediaType: issue.mediaType, tmdbId: issue.tmdbId });
    });
  return row;
}

const placeholder = () => h('div', { class: 'notice-card sk-card' }, h('div', { class: 'notice-poster sk' }), h('div', { class: 'notice-text' }, h('div', { class: 'sk sk-line' })));

/** Die Liste: offen oder geloest, die zuletzt geaenderten zuerst (50; die Seite sagt, wenn es mehr sind). */
export function issuesView() {
  const el = h('div', { class: 'page notices-page issues-page', 'data-glow': 'requests' });
  const list = h('div', { class: 'notices-list' });
  const foot = h('p', { class: 'notices-foot', hidden: true });
  const seg = h('div', { class: 'issues-filter' });
  el.append(h('div', { class: 'notices-head' }, h('div', null, backLink('/requests', t('nav.requests')), h('h1', { class: 'page-title' }, t('issues.title')))), seg, list, foot);
  let open = true;
  let rows = null; // was dasteht: Nummer der Meldung -> { sig, el }; null, solange diese Anzeige noch nicht geladen ist
  let shownFor = null; // access(), fuer das zuletzt geladen wurde
  let destroyed = false;
  let generation = 0;

  /** Statt der Liste ein Zustand der Seite (null: gleich kommt sie). */
  function clear(status) {
    rows = null;
    list.replaceChildren();
    foot.hidden = true;
    showPageStatus(el, status);
  }

  async function load() {
    shownFor = access();
    if (rows?.size && seerrAway()) return; // sie bleiben stehen und laden mit seiner Rueckkehr nach
    const gen = ++generation;
    const stale = () => gen !== generation || destroyed;
    const off = seerrStatus('Gemeldete Probleme') ?? (Issues.shows(perms()) ? null : pageStatus({ symbol: 'warning', title: t('issues.noRight') }));
    seg.hidden = !!off;
    if (off) return clear(off);
    if (!rows) {
      clear(null);
      list.replaceChildren(...Array.from({ length: 4 }, placeholder));
    }
    try {
      const r = await seerrApi.seerrIssues({ open });
      if (stale()) return;
      const before = rows;
      rows = new Map(
        r.issues.map((x) => {
          const sig = JSON.stringify(x);
          const have = before?.get(x.id);
          return [x.id, have?.sig === sig ? have : { sig, el: issueRow(x) }];
        })
      );
      arrange(list, [...rows.values()].map((x) => x.el));
      const none = open ? 'issues.emptyOpen' : 'issues.emptyResolved';
      const own = open && !Issues.seesAll(perms()); // dieses Konto sieht nur, was es selbst gemeldet hat
      showPageStatus(el, rows.size ? null : pageStatus({ symbol: 'check-circle', title: t(none), text: t(own ? 'issues.emptyOwnText' : `${none}Text`) }));
      foot.textContent = r.total > rows.size ? t('issues.more', { n: rows.size, total: r.total }) : '';
      foot.hidden = !foot.textContent;
    } catch (e) {
      if (stale() || e.code === 'SEERR_STALE' || (await seerrExpired(e)) || stale()) return;
      if (!rows) clear(pageStatus({ kind: 'failed', text: pageError(e, 'Gemeldete Probleme'), retry: load }));
    }
  }

  seg.append(
    segmented([{ value: 'open', label: t('issues.open') }, { value: 'resolved', label: t('issues.resolved') }], 'open', (v) => {
      open = v === 'open';
      rows = null;
      load();
    })
  );
  const onConnection = () => access() !== shownFor && load();
  document.addEventListener('connection-state', onConnection);
  load();
  const revisit = () => revisitSeerr(load);
  return {
    el,
    activate: revisit,
    refreshContent: revisit,
    destroy() {
      destroyed = true;
      document.removeEventListener('connection-state', onConnection);
    }
  };
}

/** Eine Meldung: Kopf (oeffnet den Titel), Verlauf, Antwortfeld, Menue mit Stand und Loeschen. */
export function issueView({ id }) {
  const el = h('div', { class: 'page notices-page issue-page', 'data-glow': 'requests' });
  const moreBtn = h('button', { class: 'btn icon glass notices-more', type: 'button', title: t('action.more'), 'aria-label': t('action.more'), 'aria-haspopup': 'menu', hidden: true }, icon('more', 22));
  const headHost = h('div', { class: 'issue-head' });
  const thread = h('div', { class: 'issue-thread', role: 'log', 'aria-live': 'polite' });
  const field = h('textarea', { class: 'field issue-reply-field', rows: '1', maxlength: '2000', placeholder: t('issues.replyPh'), 'aria-label': t('issues.replyPh') });
  const send = h('button', { class: 'btn primary icon issue-send', type: 'button', title: t('issues.send'), 'aria-label': t('issues.send'), disabled: true }, icon('chevron-up', 20));
  const composer = h('div', { class: 'issue-reply', hidden: true }, field, send);
  el.append(h('div', { class: 'notices-head' }, h('div', null, backLink('/issues', t('issues.title'))), moreBtn), headHost, thread, composer);
  let issue = null;
  let me = null; // Konto, mit dem die Meldung geladen wurde: antwortet Seerr danach nicht, gelten seine Rechte weiter fuer das, was dasteht
  let headSig = '';
  let messages = new Map(); // Beitrag -> sein Element: stehende bleiben, sonst laese ein Bildschirmleser den ganzen Verlauf noch einmal vor
  let shownFor = null; // access(), fuer das zuletzt geladen wurde
  let busy = false;
  let destroyed = false;
  let generation = 0;

  const mayAnswer = () => Issues.canAnswer(issue, me?.id ?? null, me?.permissions ?? 0);
  const mayDelete = () => Issues.canDelete(issue, me?.id ?? null, me?.permissions ?? 0);

  const paintSend = () => (send.disabled = busy || !Issues.comment(field.value));
  function onInput() {
    field.style.height = 'auto';
    field.style.height = `${Math.min(field.scrollHeight, 160)}px`;
    paintSend();
  }
  field.addEventListener('input', onInput);
  field.addEventListener('keydown', (e) => e.key === 'Enter' && (e.ctrlKey || e.metaKey) && (e.preventDefault(), reply()));
  send.addEventListener('click', () => reply());

  function paint() {
    const sig = JSON.stringify([viewer(), { ...issue, comments: null, updated: null }]);
    if (sig !== headSig) {
      headSig = sig;
      headHost.replaceChildren(issueRow(issue, { head: true }));
    }
    const before = messages;
    const entry = (key, make) => [key, before.get(key) ?? make()];
    const note = Issues.statusNote(issue);
    const noteText = note && `${t(note.key)} · ${timeText(note.date)}`;
    messages = new Map([
      ...issue.comments.map((c, i) => {
        const own = viewer() !== null && c.authorId === viewer();
        const meta = [own ? t('req.detail.you') : c.author || t('issues.someone'), timeText(c.created)].filter(Boolean).join(' · ');
        return entry(`${c.id}|${own}|${c.message}`, () => h('div', { class: `issue-msg${own ? ' own' : ''}${i === 0 ? ' first' : ''}` }, h('div', { class: 'issue-bubble' }, c.message), h('div', { class: 'issue-msg-meta' }, meta)));
      }),
      ...(note ? [entry(noteText, () => h('div', { class: 'issue-note' }, noteText))] : [])
    ]);
    arrange(thread, [...messages.values()]);
    composer.hidden = !mayAnswer();
    moreBtn.hidden = !mayAnswer() && !mayDelete();
    paintSend();
  }

  /** Statt der Meldung ein Zustand der Seite (null: gleich kommt sie). */
  function clear(status) {
    issue = null;
    headSig = '';
    messages.clear();
    headHost.replaceChildren();
    thread.replaceChildren();
    composer.hidden = true;
    moreBtn.hidden = true;
    showPageStatus(el, status);
  }

  async function load() {
    const gen = ++generation;
    const stale = () => gen !== generation || destroyed;
    shownFor = access();
    const off = seerrStatus('Meldung');
    if (off) {
      if (!issue) clear(off); // was schon dasteht, bleibt lesbar
      return;
    }
    if (!issue) {
      clear(null);
      headHost.replaceChildren(placeholder());
    }
    const gone = () => clear(pageStatus({ symbol: 'warning', title: t('issues.gone') }));
    try {
      const next = await seerrApi.seerrIssueGet(Number(id));
      if (stale()) return;
      if (!next) return gone();
      issue = next;
      me = seerrUser() ?? me;
      showPageStatus(el, null);
      paint();
    } catch (e) {
      if (stale() || e.code === 'SEERR_STALE' || (await seerrExpired(e)) || stale()) return;
      if (e.code === 'SEERR_GONE' || e.status === 404) return gone();
      if (!issue) clear(pageStatus({ kind: 'failed', text: pageError(e, 'Meldung'), retry: load }));
    }
  }

  /** Eine Aktion zur Zeit; danach der Stand von Seerr (antwortete es zuletzt nicht, nach einer Pruefung). Liefert, ob sie geklappt hat. */
  async function run(fn, { reload = true } = {}) {
    if (busy) return false;
    busy = true;
    paintSend();
    try {
      await fn();
      if (reload) await revisitSeerr(load);
      return true;
    } catch (e) {
      // Der Verlauf bleibt auch ohne Anmeldung stehen: dass sie abgelaufen ist, sagt hier deshalb ein Hinweis
      if (await seerrExpired(e)) sayExpired();
      else toast(e.code === 'SEERR_DENIED' ? t('issues.denied') : e.code === 'SEERR_GONE' ? t('issues.gone') : seerrMessage(e), { type: 'error' });
      return false;
    } finally {
      busy = false;
      paintSend();
    }
  }

  async function reply() {
    const text = field.value;
    const message = Issues.comment(text);
    if (!message || !issue) return;
    if (!(await run(() => seerrApi.seerrIssueComment({ id: issue.id, message })))) return;
    // Nur das Gesendete geht: was waehrenddessen dazugeschrieben wurde, bleibt
    if (field.value.startsWith(text)) field.value = field.value.slice(text.length).trimStart();
    onInput();
  }

  moreBtn.addEventListener('click', () => {
    if (!issue) return;
    const { id: number, open } = issue;
    const entries = [];
    if (mayAnswer()) entries.push({ id: 'state', label: t(open ? 'issues.markResolved' : 'issues.reopen'), icon: open ? 'check-circle' : 'refresh' });
    if (mayDelete()) entries.push(...(entries.length ? [{ separator: true }] : []), { id: 'delete', label: t('issues.delete'), icon: 'trash', danger: true });
    openMenu(moreBtn, entries, {
      align: 'right',
      columns: false,
      onPick: async (e) => {
        if (e.id === 'state') return run(() => seerrApi.seerrIssueResolve({ id: number, resolved: open }));
        if (!(await confirmDialog({ title: t('issues.deleteTitle'), text: t('issues.deleteText'), confirmLabel: t('issues.deleteConfirm'), danger: true }))) return;
        if (!(await run(() => seerrApi.seerrIssueDelete(number), { reload: false }))) return;
        toast(t('issues.deleted'));
        if (!destroyed && el.isConnected) redirect('/issues'); // die Seite der geloeschten Meldung steht nicht mehr im Verlauf
      }
    });
  });

  const onConnection = () => access() !== shownFor && load();
  document.addEventListener('connection-state', onConnection);
  load();
  const revisit = () => revisitSeerr(load);
  return {
    el,
    activate: revisit,
    refreshContent: revisit,
    destroy() {
      destroyed = true;
      document.removeEventListener('connection-state', onConnection);
    }
  };
}
