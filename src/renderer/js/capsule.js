import { h, icon } from './dom.js';
import { t } from './i18n.js';

/**
 * Der kurze Hinweis der App (Apple `NoticeCapsule`, seit 1.2.123 fuer alle): eine Glas-Kapsel unten in der Mitte, in Form, Breite und Platz wie "Auf
 * diesem Gerät fortsetzen" (handoff.js). Links das Symbol im Kreis, daneben der Hinweis halbfett, eine Aktion als Knopf rechts. Sie waechst aus ihrer
 * Unterkante, schiebt nichts und geht nach vier Sekunden von selbst; ein Klick blendet sie sofort aus.
 * Es steht immer nur eine da: eine neue ersetzt die alte an ihrem Platz. Was warten kann ("Verbunden über …", "Neu: …"), reiht
 * notice-capsule.js ein; alles andere (ui.js `toast`) kommt sofort.
 */
const SHOW_MS = 4000;
const LEAVE_MS = 260; // laenger als das Ausblenden (--t-med)

let host = null; // bleibt stehen, damit der Bildschirmleser jede neue Kapsel als Aenderung ansagt
let current = null; // Ausblenden der sichtbaren Kapsel

/** Ob der Platz belegt ist, auch noch von einer Kapsel, die gerade geht. */
export const capsuleShown = () => !!host?.firstElementChild;

/** Blendet den sichtbaren Hinweis aus, gleich welchen. */
export const hideCapsule = () => current?.();

/**
 * Zeigt einen Hinweis. label: der Text fuers Bild, wenn er sich vom angesagten unterscheidet (Umbruchstellen einer Adresse); action ({ label, run }): der
 * Knopf rechts; open: was ein Klick auf den Hinweis selbst tut (hint sagt es an), sonst blendet er ihn nur aus.
 * @returns {() => void} blendet genau diesen Hinweis aus
 */
export function showCapsule({ text, symbol, label = text, action = null, open = null, hint = t('notice.dismiss'), onHide = null }) {
  if (!host) {
    host = h('div', { class: 'notice-cap-host', role: 'status', 'aria-live': 'polite' });
    document.body.append(host);
  }
  current?.();
  // Auf der Seite einer Meldung steht unten das Antwortfeld: der Hinweis ("nicht gesendet") steht darueber, nicht auf dem getippten Text
  const reply = document.querySelector('.issue-reply:not([hidden])');
  host.style.bottom = reply ? `${Math.round(innerHeight - reply.getBoundingClientRect().top) + 10}px` : '';
  let timer = null;
  let gone = false;
  const hide = () => {
    if (gone) return;
    gone = true;
    if (current === hide) current = null;
    clearTimeout(timer);
    el.classList.remove('in');
    el.inert = true; // eine ausblendende Kapsel nimmt keinen Klick mehr an
    onHide?.();
    setTimeout(() => {
      el.remove();
      document.dispatchEvent(new CustomEvent('capsule-gone'));
    }, LEAVE_MS);
  };
  const start = () => {
    clearTimeout(timer);
    timer = setTimeout(hide, SHOW_MS);
  };
  // Das Glas traegt der Rahmen, der Knopf darin gibt beim Druecken nach (wie handoff.js)
  const btn = h(
    'button',
    { type: 'button', class: 'notice-cap-btn', 'aria-label': text, 'aria-description': hint },
    h('span', { class: 'notice-cap-icon', 'aria-hidden': 'true' }, icon(symbol, 19)),
    h('span', { class: 'notice-cap-text', 'aria-hidden': 'true' }, label)
  );
  btn.addEventListener('click', () => {
    hide();
    open?.();
  });
  const el = h('div', { class: 'notice-cap' }, btn);
  if (action) {
    const go = h('button', { type: 'button', class: 'btn primary sm notice-cap-action' }, action.label);
    go.addEventListener('click', () => {
      hide();
      action.run();
    });
    el.append(go);
    // Wer nach dem Knopf greift, dem geht die Kapsel nicht unter der Hand weg
    const hold = () => clearTimeout(timer);
    const release = () => !gone && !el.matches(':hover, :focus-within') && start();
    el.addEventListener('pointerenter', hold);
    el.addEventListener('pointerleave', release);
    el.addEventListener('focusin', hold);
    el.addEventListener('focusout', release);
  }
  host.append(el);
  current = hide;
  start();
  requestAnimationFrame(() => !gone && el.classList.add('in'));
  return hide;
}

