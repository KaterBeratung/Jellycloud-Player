import { h } from './dom.js';
import { state, updateSettings } from './state.js';
import { lazyImage, pageScroller, swapImage } from './ui.js';
import { createTrailer } from './trailer.js';
import { casting } from './google-cast-state.js';

/**
 * Hintergrund einer Detailseite (Mediathek und Seerr): das Bild, das beim Rollen langsamer mitzieht (--sy), und darueber der Trailer (Einstellungen: Wiedergabe >
 * Trailer; trailer.js). Beides arbeitet nur, solange die Seite im Bild ist: der Router ruft activate und deactivate der Ansicht, und die reicht sie weiter. Eine
 * verlassene Seite steht im Speicher, ihr Trailer liefe sonst ungesehen weiter; zurueck auf der Seite beginnt er von vorn.
 */
export function detailBackdrop() {
  const el = h('div', { class: 'detail-bd' }, h('div', { class: 'detail-bd-shade' }));
  let imageUrl = null; // das gezeigte Bild (null: noch keins gesetzt)
  let active = false;
  let clip = { id: null, controls: null }; // Trailer dieser Seite und die Knopfreihe, an deren Ende sein Ton-Knopf steht
  let over = null; // dieser Trailer ist zu Ende, liess sich nicht abspielen oder wurde ausgeblendet: auf dieser Seite kommt er nicht wieder
  let trailer = null;

  const follow = () => {
    const y = pageScroller()?.scrollTop ?? 0;
    if (y < 1400) el.style.setProperty('--sy', y); // darunter ist vom Bild nichts mehr zu sehen
  };

  function begin() {
    const s = state.settings.trailer ?? {};
    if (trailer || !active || !clip.id || clip.id === over || !s.autoplay || casting()) return;
    const { id } = clip;
    trailer = createTrailer({
      host: el,
      videoId: id,
      muted: s.muted !== false,
      delaySec: s.delaySec,
      quality: s.quality,
      volume: s.volume,
      focusSec: s.focusSec,
      focusStyle: s.focusStyle,
      onVolume: (v) => updateSettings({ trailer: { volume: v } }).catch(() => {}),
      onDone: () => (over = id)
    });
    trailer.mountControls(clip.controls);
  }
  function end() {
    trailer?.destroy();
    trailer = null;
  }

  const api = {
    el,
    /** Das Bild; steht schon ein anderes da, blendet das neue darueber ein. */
    setImage(img) {
      const url = img?.url ?? '';
      if (url === imageUrl) return;
      imageUrl = url;
      const next = lazyImage(img, { cls: 'detail-bd-img', eager: true });
      const old = [...el.querySelectorAll(':scope > .detail-bd-img')].at(-1);
      if (old) swapImage(old, next);
      else el.prepend(next);
    },
    /** Der Trailer (YouTube-Kennung, null: keiner). Baut die Seite ihren Kopf neu auf, ruft sie es noch einmal: derselbe laeuft weiter. */
    setTrailer(id, controls) {
      if (id !== clip.id) end();
      clip = { id, controls };
      if (trailer) trailer.mountControls(controls);
      else begin();
    },
    trailerPlaying: () => !!trailer?.isPlaying(),
    hideTrailer() {
      over = clip.id;
      end();
    },
    activate() {
      if (active) return;
      active = true;
      pageScroller()?.addEventListener('scroll', follow, { passive: true });
      follow();
      begin();
    },
    deactivate() {
      active = false;
      pageScroller()?.removeEventListener('scroll', follow);
      end();
    }
  };
  api.activate();
  return api;
}
