// Bausteine der Einstellungen und der Verwaltung: Zeilen (mit Bedienelement, Eingabe, Wert oder Ziel), Gruppen mit Titel und Hinweis darunter, Auswahlknopf. Die
// Bereiche stehen in settings.js, die groesseren je in einer eigenen Datei (account-, seerr-, notification-, discord-, glow- und about-settings.js).
import { h, icon } from '../dom.js';
import { t } from '../i18n.js';
import { openMenu } from '../ui.js';

/**
 * Seite mit einer Leiste ihrer Bereiche (Einstellungen, Verwaltung). Wechselt der Bereich, stehen Titel und Leiste still, samt Fokus und der Stelle, an die sie
 * gerollt ist, wie in den Systemeinstellungen von macOS: nur der Bereich daneben tritt auf. Bis 1.2.127 trat jedes Mal die ganze Seite auf, der Fokus war weg.
 * @param {{ cls?: string, title: string, sections: { id: string, symbol: string, label: string, href: string }[],
 *   open: (params: object) => { id: string, panel: HTMLElement, destroy: () => void, refreshContent?: () => void } }} page open baut den Bereich, den die
 *   Adresse nennt; refreshContent wie in router.js
 * @param {object} params aus der Adresse (router.js)
 */
export function sectionPage({ cls = '', title, sections, open }, params) {
  const links = new Map(sections.map(({ id, symbol, label, href }) => [id, h('a', { class: 'snav', href }, icon(symbol, 20), h('span', null, label))]));
  const layout = h('div', { class: 'settings-layout' }, h('nav', { class: 'settings-nav', 'aria-label': title }, [...links.values()]));
  let shown = null;
  const showSection = (next) => {
    shown?.destroy();
    shown?.panel.remove();
    shown = open(next);
    layout.append(shown.panel);
    for (const [id, link] of links) {
      link.classList.toggle('on', id === shown.id);
      if (id === shown.id) link.setAttribute('aria-current', 'page');
      else link.removeAttribute('aria-current');
    }
    // Der gewaehlte Eintrag ist zu sehen, auch wenn die Leiste nicht ganz ins Fenster passt; beim ersten Mal haengt die Seite erst gleich im Dokument
    queueMicrotask(() => links.get(shown.id).scrollIntoView({ block: 'nearest', container: 'nearest' }));
  };
  showSection(params);
  return {
    el: h('div', { class: `page settings ${cls}`.trim(), 'data-glow': 'settings' }, h('h1', { class: 'page-title' }, title), layout),
    showSection,
    refreshContent: () => shown.refreshContent?.(),
    destroy: () => shown.destroy()
  };
}

let named = 0;

/**
 * Zeile einer Einstellung: links, wie sie heisst und was sie bewirkt, rechts das Bedienelement (wide: darunter, ueber die ganze Breite). Schieberegler, Felder
 * und Segmentleisten ohne eigenen Namen heissen fuer Bildschirmleser wie ihre Zeile, ein Auswahlknopf wie die Zeile und der gewaehlte Wert.
 */
export function setting(label, desc, control, { wide = false } = {}) {
  const name = h('div', { class: 'setting-label' }, label);
  const box = h('div', { class: 'setting-control' }, control);
  for (const el of box.querySelectorAll('input, select, textarea, [role="radiogroup"]')) if (!el.hasAttribute('aria-label')) el.setAttribute('aria-label', label);
  for (const el of box.querySelectorAll('.btn.select')) {
    name.id = `setting-${++named}`;
    el.id = `${name.id}-value`;
    el.setAttribute('aria-labelledby', `${name.id} ${el.id}`);
  }
  return h('div', { class: `setting${wide ? ' wide' : ''}` }, h('div', { class: 'setting-text' }, name, desc ? h('div', { class: 'setting-desc' }, desc) : null), box);
}

/**
 * Eingabe als Zeile der Karte (Apple-App 113.11, SettingsFieldRow, wie die Einstellungen von iOS): Bezeichnung links, Eingabe rechts in der Spalte der
 * Werte, ohne Kapsel. Die ganze Zeile beschriftet das Feld: ein Klick irgendwo darauf setzt den Cursor hinein. Mehrfach aufrufbar (die Seite baut neu auf).
 */
export function fieldRow(label, input) {
  input.classList.add('row-input');
  input.setAttribute('aria-label', label);
  return h('label', { class: 'setting field-row' }, h('span', { class: 'setting-label' }, label), input);
}

/** Zeile mit einer Angabe (Server, Benutzer, Adresse, Verbindung). */
export const infoRow = (label, value) => h('div', { class: 'setting info-row' }, h('div', { class: 'setting-label' }, label), h('div', { class: 'info-value' }, value));

/**
 * Zeile, die etwas oeffnet oder ausloest (Profil, Hinzufuegen, Abmelden); mit href ein Link, sonst ein Knopf. end: das Symbol am Ende sagt, wohin es geht: weiter
 * auf eine Seite ('chevron-right', bei einem Link von selbst) oder aus der App hinaus ('external'); eine Aktion hat keines.
 */
export function linkRow({ ico, label, sub = '', trail = null, href = null, onclick = null, danger = false, end = href ? 'chevron-right' : null, cls = '' }) {
  const body = [icon(ico, 20), h('span', { class: 'link-row-text' }, h('span', { class: 'link-row-label' }, label), sub ? h('span', { class: 'link-row-sub' }, sub) : null), trail, end ? icon(end, 18) : null];
  const c = ['link-row', danger && 'danger', cls].filter(Boolean).join(' ');
  return href ? h('a', { class: c, href }, body) : h('button', { class: c, type: 'button', onclick }, body);
}

/** Gruppe von Zeilen, darueber der Titel, darunter der Hinweis (foot oder dependent), wo es einen gibt. */
export const groupWithFoot = (title, note, ...rows) => h('div', { class: 'settings-block' }, title ? h('h3', { class: 'group-title' }, title) : null, h('div', { class: 'settings-group' }, rows), note);
export const group = (title, ...rows) => groupWithFoot(title, null, ...rows);
/** Hinweis unter einer Gruppe. */
export const foot = (text) => h('p', { class: 'group-foot' }, text);

/**
 * Zeilen, die nur in einem bestimmten Zusammenhang wirken (Regel der Apple-App, Notizen/design-system.md): sonst bleiben sie sichtbar, sind aber ausgeschaltet
 * (grau, nehmen nichts an, der Fokus springt ueber sie), und der Hinweis unter der Gruppe sagt in einem Satz warum. Was zu einer Plattform nicht gehoert, steht
 * dagegen gar nicht da (wie die Trailer der Apple-App nur auf Apple TV und dem Mac).
 * @param {HTMLElement[]} rows @param {() => boolean} on ob sie gerade wirken @param {(on: boolean) => string} note der Hinweis dazu (leer: keiner)
 * @returns {{ foot: HTMLElement, paint: () => void }} paint: nach einer Aenderung des Zusammenhangs
 */
export function dependent(rows, on, note) {
  const el = h('p', { class: 'group-foot', 'aria-live': 'polite' });
  const paint = () => {
    const active = on();
    for (const row of rows) {
      row.classList.toggle('is-off', !active);
      row.setAttribute('aria-disabled', String(!active));
      row.querySelectorAll('button, input, select, textarea').forEach((x) => (x.disabled = !active));
    }
    el.textContent = note(active);
    el.hidden = !el.textContent;
  };
  paint();
  return { foot: el, paint };
}

/** Knopf "Zuruecksetzen" (Akzentfarbe, Ambient Glow, Startseite). */
export const resetButton = (onclick) => h('button', { class: 'btn glass sm', type: 'button', onclick }, icon('refresh', 15), h('span', null, t('set.reset')));

/** Auswahlknopf mit Menue. options: [{ value, label, sub }] oder eine Funktion (Wert) => Liste, wenn die Liste von der Wahl abhaengt. */
export function menuSelect(options, value, onChange) {
  const list = () => (typeof options === 'function' ? options(value) : options);
  const label = () => list().find((o) => o.value === value)?.label ?? String(value);
  const text = h('span', null, label());
  const b = h('button', { class: 'btn glass sm select', type: 'button' }, text, icon('chevron-down', 14));
  b.addEventListener('click', () =>
    openMenu(
      b,
      list().map((o) => ({ id: o.value, label: o.label, sub: o.sub, selected: o.value === value })),
      {
        align: 'right',
        onPick: (e) => {
          value = e.id;
          text.textContent = label();
          onChange(value);
        }
      }
    )
  );
  return b;
}
