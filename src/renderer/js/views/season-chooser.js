import { h } from '../dom.js';
import { t, tn } from '../i18n.js';
import { openModal, toggle } from '../ui.js';
import { seerrTitleTag } from '../tags.js';

const SeerrState = window.JCSeerrState;
const QUOTA_WAIT_MS = 1000;

/** Das Kontingent fuer die Vorauswahl (run: seine laufende Abfrage). Antwortet Seerr nicht bald, geht die Auswahl ohne es auf (null). */
export const quotaSoon = (run) => Promise.race([run, new Promise((resolve) => setTimeout(resolve, QUOTA_WAIT_MS, null))]);

/** Fusssatz eines Blatts, an dessen Stelle ein Hinweis treten kann: show(...Teile), ohne Teile wieder der Satz. Der Hinweis wird angesagt. */
export function footNote(text) {
  const note = h('p', { class: 'group-foot' }, text);
  const hint = h('p', { class: 'group-foot', 'aria-live': 'polite' });
  const show = (...parts) => {
    hint.replaceChildren(...parts);
    note.classList.toggle('away', parts.length > 0);
  };
  return { el: h('div', { class: 'foot-swap' }, note, hint), show };
}

/**
 * Auswahl der Staffeln beim Anfragen einer Serie (wie SeasonChooser der Apple-App): schon vorhandene oder angefragte Staffeln stehen da, als Angabe ohne
 * Schalter mit ihrem Stand als Tag (Apple 117.2); vorausgewaehlt sind alle noch offenen. Die Schalter der Einstellungen (feste gruene Bahn). "Anfragen" ist gesperrt, solange
 * keine Staffel gewaehlt ist. left: so viele gibt das Kontingent noch her (null: unbekannt oder ohne Grenze); vorgewaehlt sind dann hoechstens so viele, und mehr
 * sperren "Anfragen" mit dem Grund an Stelle des Fusssatzes. Antwortet mit den gewaehlten Nummern (aufsteigend) oder null (abgebrochen, Escape, Klick daneben).
 * Aendern-Modus (own: die Staffeln einer ausstehenden Anfrage, Apple-App Build 94): vorausgewaehlt sind genau sie, waehlbar sind sie und alle offenen;
 * "Speichern" erst, wenn sich etwas geaendert hat und mindestens eine gewaehlt ist (keine Staffel hiesse zurueckziehen, dafuer gibt es die eigene Aktion). Das
 * Kontingent sperrt hier nicht: wie viel eine alte Anfrage davon noch deckt, weiss nur Seerr.
 * @param {{title:string, seasons:{number:number, name:string, episodes:number, status:number}[], own?:number[]|null, left?:number|null}} o
 * @returns {Promise<number[]|null>}
 */
export function chooseSeasons({ title, seasons, own = null, left = null }) {
  const Requests = window.JCSeerrRequests;
  const editing = Array.isArray(own);
  return new Promise((resolve) => {
    let answered = false;
    const answer = (v) => {
      if (answered) return;
      answered = true;
      resolve(v);
    };
    const isTaken = (s) => (editing ? !Requests.seasonEditSelectable(s, own) : SeerrState.isTaken(s.status));
    const chosen = new Set(editing ? own : Requests.openSeasons(seasons).slice(0, left ?? undefined).map((s) => s.number));
    const beyond = () => !editing && left !== null && chosen.size > left;
    let modal = null;
    const ready = () => (editing ? Requests.seasonEditCanSave([...chosen], own) : chosen.size > 0 && !beyond());
    const foot = footNote(t(editing ? 'seerr.season.editNote' : 'seerr.season.note'));
    let warned = false;
    const paint = () => {
      modal.buttons[1].disabled = !ready();
      if (beyond() === warned) return; // steht der Satz schon da, wird er nicht noch einmal angesagt
      warned = !warned;
      foot.show(...(warned ? [tn('seerr.season.quotaLeft', left)] : []));
    };
    const rows = seasons.map((s) => {
      const episodes = s.episodes ? tn('seerr.season.episodes', s.episodes) : '';
      const text = h('div', { class: 'setting-text' }, h('div', { class: 'setting-label' }, s.name), episodes ? h('div', { class: 'setting-desc' }, episodes) : null);
      // Vergebene Staffeln (vorhanden oder schon angefragt) sind eine Angabe ohne Schalter (Apple 117.2): bis 1.2.71 stand dort ein eingeschalteter,
      // gesperrter Schalter, der aussah, als wuerde die Staffel mit angefragt. Rechts ihr Stand als Tag wie in der Staffelliste der Seite.
      if (isTaken(s)) return h('div', { class: 'setting season-pick taken' }, text, h('div', { class: 'setting-control' }, seerrTitleTag(s.status)));
      const sw = toggle(chosen.has(s.number), (on) => {
        if (on) chosen.add(s.number);
        else chosen.delete(s.number);
        paint();
      }, s.name);
      return h('div', { class: 'setting season-pick' }, text, h('div', { class: 'setting-control' }, sw));
    });
    const body = h('div', { class: 'season-chooser' }, h('p', { class: 'season-chooser-sub' }, title), h('div', { class: 'settings-group' }, rows), foot.el);
    modal = openModal({
      title: t(editing ? 'seerr.season.editTitle' : 'seerr.season.title'),
      body,
      onCancel: () => answer(null),
      actions: [
        { label: t('action.cancel'), variant: 'glass', onclick: (close) => (close(), answer(null)) },
        { label: t(editing ? 'seerr.season.save' : 'seerr.season.request'), variant: 'primary', onclick: (close) => {
          if (!ready()) return;
          close();
          answer([...chosen].sort((a, b) => a - b));
        } }
      ]
    });
    paint();
    // Fokus auf die erste offene Staffel, nicht auf "Anfragen": ein zweiter schneller Druck auf "Serie anfragen" fragt so nicht gleich alle Staffeln an
    body.querySelector('.switch')?.focus();
  });
}
