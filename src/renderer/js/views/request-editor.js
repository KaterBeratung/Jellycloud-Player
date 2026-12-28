// "Anfrage ändern" (wie RequestTargetEditor der Apple-App, Build 95): Zielserver, Qualitaetsprofil, Stammordner und "Anfragen als" einer ausstehenden
// Anfrage, als Blatt aus Zeilen der Einstellungen. Zur Wahl steht nur, was Seerr anbietet (GET /service/radarr|sonarr, /service/.../<n>, /user); ein
// Serverwechsel nimmt Profil und Ordner des neuen Servers, bis man waehlt. "Anfragen als" nur mit den Rechten fuer Anfragen und Benutzer. Speichern erst,
// wenn sich etwas geaendert hat. Kommt eine Auswahl nicht (Radarr oder Sonarr weg), sind ihre Felder gesperrt und zeigen, was die Anfrage nennt; an Stelle des
// Fusssatzes steht der Grund mit "Erneut versuchen". Antwortet mit dem ganzen Stand fuer PUT /request (JCSeerrRequests.editBody) oder null (abgebrochen).
import { h, icon, tabStops } from '../dom.js';
import { t } from '../i18n.js';
import { seerrApi } from '../api.js';
import { closeMenu, openModal, openMenu, retryLink } from '../ui.js';
import { seerrExpired } from '../seerr-status.js';
import { seerrMessage } from '../trouble.js';
import { footNote } from './season-chooser.js';

const Requests = window.JCSeerrRequests;

/**
 * Auswahlfeld einer Zeile; options: die Wahl oder null, solange sie noch geholt wird (dann gesperrt, ohne schon einen Wert zu behaupten). "Standard" heisst nur,
 * dass die Anfrage nichts nennt; steht ihr Wert nicht zur Wahl, sagt unlisted, wie er heisst.
 */
function choiceButton(read, options, onPick, label, unlisted = () => '–') {
  const text = h('span');
  const b = h('button', { class: 'btn glass sm select', type: 'button', 'aria-haspopup': 'menu' }, text, icon('chevron-down', 14));
  const paint = () => {
    const list = options();
    text.textContent = list ? list.find((o) => o.value === read())?.label ?? (read() === null ? t('req.edit.default') : unlisted()) : '…';
    b.disabled = !list?.length;
    b.setAttribute('aria-label', `${label}: ${text.textContent}`);
  };
  b.addEventListener('click', () => openMenu(b, options().map((o) => ({ id: o.value, label: o.label, selected: o.value === read() })), { align: 'right', columns: false, onPick: (e) => onPick(e.id) }));
  paint();
  return { el: b, paint };
}

/**
 * @param {object} r Anfrage (normalizeRequest)
 * @param {{permissions:number, title:string}} o
 * @returns {Promise<object|null>}
 */
export async function editRequestTarget(r, { permissions, title }) {
  const movie = r.mediaType === 'movie';
  const withUsers = Requests.canChangeRequester(permissions);
  const settled = (asked) => asked.then((list) => [list, null], (e) => [[], e]);
  const fetchServers = () => settled(seerrApi.seerrServices(movie).then((all) => Requests.serversFor(all, r)));
  const fetchUsers = () => settled(seerrApi.seerrRequesters());
  const [firstServers, firstUsers] = await Promise.all([fetchServers(), withUsers ? fetchUsers() : [[], null]]);
  let [servers, serversFailed] = firstServers; // null, solange Seerr sie noch einmal nennt; warum sie fehlen
  if (['SEERR_AUTH', 'SEERR_STALE'].includes(serversFailed?.code)) throw serversFailed; // das sagt die Seite, das Blatt oeffnet nicht
  const start = { serverId: r.serverId, profileId: r.profileId, rootFolder: r.rootFolder, userId: r.requesterId };
  const target = { ...start };
  let choices = null; // Profile und Ordner des gewaehlten Servers; null, solange Seerr sie noch nicht genannt hat
  let choicesFailed = null; // warum sie fehlen
  let [users, usersFailed] = firstUsers; // ebenso die Benutzer
  const changed = () => JSON.stringify(target) !== JSON.stringify(start);

  return new Promise((resolve) => {
    let answered = false;
    const answer = (v) => {
      if (answered) return;
      answered = true;
      resolve(v);
    };
    let modal = null;
    const controls = [];
    const foot = footNote(t('req.edit.note'));
    const retry = retryLink(() => Promise.all([serversFailed ? loadServers() : choicesFailed && loadChoices(), usersFailed && loadUsers()]));
    let problem = '';
    const paint = () => {
      controls.forEach((c) => c.paint());
      if (modal) modal.buttons[1].disabled = !changed();
      const e = serversFailed ?? choicesFailed ?? usersFailed;
      const text = e ? seerrMessage(e) : servers?.length === 0 ? t('req.edit.noServers') : '';
      if (text === problem) return;
      problem = text;
      const held = document.activeElement === retry;
      foot.show(...(e ? [text, ' ', retry] : text ? [text] : []));
      if (held) (e ? retry : tabStops(body)[0])?.focus({ preventScroll: true }); // der Fokus bleibt im Blatt, auch wenn der Hinweis geht
    };
    /** Warum eine Auswahl fehlt, fuer den Hinweis; null: nichts zu sagen (anderes Profil). Bei abgelaufener Anmeldung sagt es die Seite, das Blatt schliesst. */
    const reason = async (e) => {
      if (e?.code === 'SEERR_STALE') return null;
      if (e && (await seerrExpired(e)) && !answered) {
        closeMenu();
        modal.close();
        answer(null);
      }
      return e;
    };
    const NONE = { profiles: [], folders: [] };
    let choiceSeq = 0;
    /** Profile und Ordner zum gewaehlten Server; bis zur Antwort gelten die des vorigen nicht mehr, und nur die Antwort zum zuletzt gewaehlten zaehlt. */
    const loadChoices = async () => {
      const mine = ++choiceSeq;
      const id = target.serverId ?? servers.find((s) => s.isDefault)?.id ?? null;
      choices = id === null ? NONE : null;
      paint();
      if (id === null) return;
      const [found, e] = await seerrApi.seerrServiceChoices({ movie, serverId: id }).then((x) => [x, null], (err) => [NONE, err]);
      const failed = await reason(e);
      if (mine !== choiceSeq) return;
      choices = found;
      choicesFailed = failed;
      paint();
    };
    const loadServers = async () => {
      servers = null;
      paint();
      const [found, e] = await fetchServers();
      serversFailed = await reason(e);
      servers = found;
      return loadChoices();
    };
    const loadUsers = async () => {
      users = null;
      paint();
      const [found, e] = await fetchUsers();
      usersFailed = await reason(e);
      users = found;
      paint();
    };
    const row = (label, control) => h('div', { class: 'setting' }, h('div', { class: 'setting-text' }, h('div', { class: 'setting-label' }, label)), h('div', { class: 'setting-control' }, control.el));
    const server = choiceButton(() => target.serverId, () => servers && servers.map((s) => ({ value: s.id, label: s.isDefault ? t('req.edit.defaultServer', { name: s.name }) : s.name })), (id) => {
      const s = servers.find((x) => x.id === id);
      if (!s || s.id === target.serverId) return;
      target.serverId = s.id;
      target.profileId = s.activeProfileId;
      target.rootFolder = s.activeDirectory;
      choicesFailed = null; // galt dem vorigen
      loadChoices();
    }, t('req.edit.server'));
    const profile = choiceButton(() => target.profileId, () => choices && choices.profiles.map((p) => ({ value: p.id, label: p.name })), (id) => {
      target.profileId = id;
      paint();
    }, t('req.edit.profile'));
    const folder = choiceButton(() => target.rootFolder, () => choices && choices.folders.map((f) => ({ value: f, label: f })), (f) => {
      target.rootFolder = f;
      paint();
    }, t('req.edit.folder'), () => target.rootFolder);
    controls.push(server, profile, folder);
    const rows = [row(t('req.edit.server'), server), row(t('req.edit.profile'), profile), row(t('req.edit.folder'), folder)];
    if (withUsers && (users.length || usersFailed)) {
      const user = choiceButton(() => target.userId, () => users && users.map((u) => ({ value: u.id, label: u.name })), (id) => {
        target.userId = id;
        paint();
      }, t('req.edit.user'), () => r.requesterName || '–');
      controls.push(user);
      rows.push(row(t('req.edit.user'), user));
    }
    const body = h('div', { class: 'season-chooser request-editor' }, h('p', { class: 'season-chooser-sub' }, title), h('div', { class: 'settings-group' }, rows), foot.el);
    modal = openModal({
      title: t('req.edit.title'),
      body,
      onCancel: () => answer(null),
      actions: [
        { label: t('action.cancel'), variant: 'glass', onclick: (close) => (close(), answer(null)) },
        { label: t('req.edit.save'), variant: 'primary', onclick: (close) => {
          if (!changed()) return;
          close();
          answer(Requests.editBody(r, target));
        } }
      ]
    });
    loadChoices();
  });
}
