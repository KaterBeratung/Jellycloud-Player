import { h, $ } from './dom.js';
import { isTv } from './tv.js';
import { isOverlayOpen, isPanelOpen, pressClosedMenu } from './ui.js';

/**
 * Die Kapsel unten in der Mitte, aus der nach oben eine Karte waechst (app.css .handoff): gemeinsamer Baustein von "Auf diesem Geraet fortsetzen"
 * (handoff.js) und "Uebertragen auf Chromecast" (google-cast.js). Hier: erscheinen und gehen, auf- und zuklappen (Pfeil, Klick daneben, Escape), der
 * Fokus und der Platz, den alles andere ihr macht. Was darin steht, malt der Aufrufer.
 */
const root = document.documentElement;
const standing = new Set(); // welche gerade unten steht (beim Wechsel kurz keine oder zwei)
const LEAVE_MS = 260; // laenger als das Ausblenden (--t-med)
/** Klappt die Karte von selbst auf, trifft der zweite Klick eines Doppelklicks (auf "Abspielen") die Flaeche daneben: so lange schliesst er sie nicht. */
const DOUBLE_CLICK_MS = 300;

/**
 * @param {{ label: string, content: Node, cls?: string, beside?: Node[], onToggle?: (open: boolean) => void }} what content: Inhalt der Karte;
 *   beside: Knoepfe ueber der Zeile der Kapsel (ein Knopf in ihrem Knopf geht nicht); onToggle: sie klappte auf oder zu
 */
export function bottomCard({ label, content, cls = '', beside = [], onToggle }) {
  const bar = h('button', { type: 'button', class: 'handoff-btn', 'aria-expanded': 'false' });
  const card = h('div', { class: 'handoff-card', inert: true }, content);
  const el = h('div', { class: `handoff${cls}`, hidden: true, role: 'region', 'aria-label': label }, card, beside.length ? h('div', { class: 'handoff-foot' }, bar, ...beside) : bar);
  // Klick daneben klappt zu: die Flaeche gibt es nur, solange die Karte offen ist
  const scrim = h('div', { class: 'handoff-scrim', hidden: true });
  const me = {};
  let shown = false;
  let open = false;
  let firmUntil = 0;

  function setOpen(next, { bySelf = false } = {}) {
    if (next === open) return;
    open = next;
    firmUntil = bySelf ? performance.now() + DOUBLE_CLICK_MS : 0;
    el.classList.toggle('open', open);
    card.inert = !open;
    bar.setAttribute('aria-expanded', String(open));
    scrim.hidden = !open;
    if (open) document.addEventListener('keydown', onKey, true);
    else document.removeEventListener('keydown', onKey, true);
    onToggle?.(open);
  }

  /** Zuklappen von Hand: der Fokus geht an die Kapsel. */
  function fold() {
    setOpen(false);
    bar.focus();
  }

  function onKey(e) {
    if (e.key !== 'Escape' || isOverlayOpen() || isPanelOpen()) return; // ein Menue aus der Karte, ein Panel oder Fenster darueber bekommt die Taste zuerst
    e.preventDefault();
    e.stopPropagation();
    fold();
  }

  scrim.addEventListener('pointerdown', (e) => {
    e.preventDefault();
    if (!pressClosedMenu(e) && performance.now() > firmUntil) setOpen(false);
  });

  /** Zeigt oder verbirgt die Kapsel. Beim Zeigen steht ihr Inhalt schon: gemessen wird hier, wie viel Platz sie den Hinweisen nimmt (capsule.js). */
  function show(on) {
    if (on) standing.add(me);
    else standing.delete(me);
    // Fuer alles, was der Kapsel Platz macht (app.css): das Ende der Seite, die Hinweise darueber, die Karten der Startseite daneben
    root.toggleAttribute('data-handoff', standing.size > 0);
    if (!on) {
      const was = shown;
      shown = false; // vor dem Zuklappen: onToggle zeichnet sonst noch einmal, und die Kapsel meldete sich wieder an
      setOpen(false);
      if (!was) return;
      el.classList.remove('in');
      // Lag der Fokus auf ihr, geht er an den Inhalt, statt verloren zu sein (wie router.js placeFocus; der Fernseher fuehrt seinen eigenen)
      if (el.contains(document.activeElement) && !isTv()) $('#view')?.focus({ preventScroll: true });
      el.inert = true;
      setTimeout(() => {
        if (!shown) el.hidden = true;
      }, LEAVE_MS);
      return;
    }
    if (!shown) {
      shown = true;
      el.hidden = false;
      el.inert = false;
      if (!el.isConnected) $('#app')?.append(scrim, el);
      requestAnimationFrame(() => shown && el.classList.add('in'));
    }
    // Aufgeklappt samt der Karte, die gerade erst waechst
    root.style.setProperty('--handoff-h', `${bar.offsetHeight + (open ? card.firstElementChild.offsetHeight : 0)}px`);
  }

  return {
    bar,
    get shown() {
      return shown;
    },
    get open() {
      return open;
    },
    show,
    setOpen,
    fold,
    destroy() {
      show(false);
      el.remove();
      scrim.remove();
    }
  };
}
