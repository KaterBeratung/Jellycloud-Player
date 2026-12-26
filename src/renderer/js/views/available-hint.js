// Hinweis "Neu verfügbar" auf der Startseite (Apple 116.11, `AvailableHintBanner`; Plan-Apple-B118 R8): angefragte Titel, die ein Abgleich der
// Mitteilungen eben als verfuegbar erkannt hat (notices.arrived, src/shared/notifications.js `arrivals`). An der Stelle des Hinweises "Seerr verbinden"
// (seerr-tip.js) und in seinem Glas; den gibt es nur ohne Seerr, diesen nur mit: sie stehen nie zugleich.
// - Ein Titel: eine Karte mit dem Funkeln, "Neu verfügbar" und dem Titel, rechts sein Logo, sonst sein Miniaturbild, sonst das Plakat, daneben ein runder
//   Knopf X. Ein Klick oeffnet den Titel (Mediathek, sonst seine Seite bei Seerr; wie eine angetippte Mitteilung des Systems, der Eintrag gilt als gelesen).
// - Mehrere: ein Stapel wie in der Mitteilungszentrale. Oben der neueste Titel mit "· +N", darunter als Kanten (je Stufe 6 % kleiner, 8 px tiefer) hoechstens
//   zwei weitere. Ein Klick klappt ihn auf: dieselben Karten fahren an ihren Platz untereinander (hoechstens fuenf), jede oeffnet ihren Titel und hat ihr X;
//   darunter "Weniger anzeigen" und "Alle schließen". Das X des zugeklappten Stapels schliesst alle. Jederzeit umkehrbar (Uebergaenge, kein Tausch).
// Angetippt oder geschlossen gilt fuer den Titel bis zum Neustart der App (die Eintraege bleiben unter Mitteilungen). Nicht waehrend der Startanimation und
// des Players, nicht auf dem Fernseher. "Bewegung reduzieren": der Zustand wechselt als Ueberblendung, ohne dass Karten fahren.
import { h, icon } from '../dom.js';
import { t } from '../i18n.js';
import { state } from '../state.js';
import { imgUrl, logoOf, posterOf, tmdbImage } from '../api.js';
import { notices, arrivedHandled, applyNotices } from '../notices.js';
import { findInLibrary, openSeerrTitle } from '../seerr-open.js';
import { afterSplash, splashActive } from '../splash.js';

const N = window.JCNotifications;
const Match = window.JCLibraryMatch;
const Handoff = window.JCHandoff;
/** Apple `HintStackLayout`: so weit schaut zugeklappt jede Kante unter der Karte davor hervor, so weit stehen die Karten aufgeklappt auseinander. */
const STEP = 8;
const GAP = 8;
/** Je Stufe des zugeklappten Stapels so viel kleiner (hoechstens zwei Stufen), von der Unterkante aus. */
const SHRINK = 0.06;
const root = document.documentElement;
const playing = () => root.classList.contains('playing') || root.classList.contains('is-starting');
const keyOf = (note) => `${note.mediaType}-${note.tmdbId}`;

/**
 * Lage der Karten (Apple `HintStackLayout.height/offset/scale`, ohne Seite pruefbar): heights der Karten von oben, button die Hoehe der Knopfzeile (null bei
 * einem Titel). Liefert je Karte Abstand von oben und Massstab, den Abstand der Knopfzeile und die Hoehe des Ganzen. Zugeklappt schaut jede Kante genau STEP
 * unter der Karte davor hervor, auch wenn sie hoeher ist als die oberste (ihre Unterkante zaehlt); die Knopfzeile liegt dann hinter der obersten Karte.
 */
function stackLayout(heights, button, open) {
  const first = heights[0] ?? 0;
  let above = 0;
  const cards = heights.map((height, i) => {
    const y = open ? above : Math.min(i, 2) * STEP + first - height;
    above += height + GAP;
    return { y, scale: open ? 1 : 1 - SHRINK * Math.min(i, 2) };
  });
  const buttonY = button === null ? null : open ? above : Math.max(0, first - button);
  const height = open ? above + (button === null ? -GAP : button) : first + Math.min(heights.length - 1, 2) * STEP;
  return { cards, buttonY, height: Math.max(0, height) };
}

/**
 * Eintraege der Mediathek zu den Titeln, je Profil und Titel einmal gesucht. Ohne Treffer (null) sucht der naechste Aufbau der Karte noch einmal: auch ein
 * Aussetzer des Servers sieht so aus, und bis 1.2.128 blieb es danach bis zum Neustart beim Plakat von Seerr.
 */
const found = new Map();
function libraryItem(note) {
  const k = `${state.activeServerId}|${keyOf(note)}`;
  if (!found.has(k)) {
    if (found.size > 60) found.clear();
    const movie = note.mediaType === 'movie';
    const search = findInLibrary(Match.quick({ tmdbId: note.tmdbId }), { movie, tmdbId: note.tmdbId }).then((r) => r?.found ?? null, () => null);
    found.set(k, search);
    search.then((item) => {
      if (!item && found.get(k) === search) found.delete(k);
    });
  }
  return found.get(k);
}

/** Die Bilder eines Titels in ihrer Rangfolge (Apple `AvailableArtwork.kind`): Logo, sonst Miniaturbild, sonst Plakat der Mediathek, zuletzt das von Seerr. */
function artworkOf(item, note) {
  const out = [];
  const logo = item ? logoOf(item, 360) : null;
  if (logo) out.push({ kind: 'logo', url: logo.url });
  const thumb = item ? Handoff.titleThumb(item) : null;
  if (thumb) out.push({ kind: 'thumb', url: imgUrl(thumb.itemId, 'Thumb', { w: 240, tag: thumb.tag }) });
  for (const poster of [item && posterOf(item, 160), tmdbImage('w185', note.posterPath)]) if (poster) out.push({ kind: 'poster', url: poster.url });
  return out;
}

/** Setzt das erste Bild, das laedt; scheitert eines, das naechste. Bis die Suche durch ist, steht nichts da (kein Platzhalter, der dann die Form wechselt). */
function fillArt(box, list) {
  const next = list.shift();
  if (!next) {
    box.removeAttribute('data-kind');
    box.replaceChildren();
    return;
  }
  const img = h('img', { src: next.url, alt: '', decoding: 'async', draggable: 'false' });
  img.addEventListener('error', () => fillArt(box, list), { once: true });
  box.dataset.kind = next.kind;
  box.replaceChildren(img);
}

/** Der Hinweis fuer die Startseite: { el, destroy }. el steht immer im Aufbau und ist leer und verborgen, solange es nichts zu melden gibt. */
export function availableHint() {
  const less = h('button', { type: 'button', class: 'btn glass sm', 'data-action': 'avail-less' }, icon('chevron-up', 16), t('avail.less'));
  const closeAll = h('button', { type: 'button', class: 'btn glass sm', 'data-action': 'avail-close-all' }, icon('x', 16), t('avail.closeAll'));
  const buttons = h('div', { class: 'avail-buttons' }, less, closeAll);
  const el = h('div', { class: 'avail-hint', role: 'region', 'aria-label': t('avail.title'), hidden: '' }, buttons);
  /** Karten je Titel ("movie-603"): dieselbe Karte in beiden Zustaenden, damit sie an ihren Platz faehrt statt neu zu entstehen. */
  const cards = new Map();
  let all = []; // alle Titel des Hinweises (fuer "· +N")
  let shown = []; // die Karten davon, hoechstens ARRIVALS_SHOWN
  let expanded = false;
  let ready = !splashActive();
  let destroyed = false;
  let frame = 0;
  const resized = new ResizeObserver(() => schedule());
  // Player auf und zu (Klassen am Wurzelelement): solange er spielt, ist der Hinweis nicht da; danach erscheint er wieder
  let wasPlaying = playing();
  const watcher = new MutationObserver(() => {
    if (playing() === wasPlaying) return;
    wasPlaying = playing();
    paint();
  });

  function makeCard(note) {
    const head = h('strong');
    const sub = h('span');
    const art = h('span', { class: 'avail-art', 'aria-hidden': 'true' });
    const open = h('button', { type: 'button', class: 'avail-open' }, h('span', { class: 'avail-icon', 'aria-hidden': 'true' }, icon('sparkle', 20)), h('span', { class: 'avail-text' }, head, sub), art);
    const close = h('button', { type: 'button', class: 'avail-close' }, icon('x', 14));
    const card = { el: h('div', { class: 'avail-card fresh' }, open, close), open, close, head, sub, art, note, stacked: false, several: false };
    open.addEventListener('click', () => (card.stacked && card.several ? toggle(true) : openTitle(card.note)));
    close.addEventListener('click', () => (card.stacked ? arrivedHandled() : arrivedHandled(card.note.id)));
    libraryItem(note).then((item) => {
      if (!destroyed && cards.get(keyOf(note)) === card) fillArt(art, artworkOf(item, note));
    });
    resized.observe(card.el);
    return card;
  }

  /** Oeffnet einen Titel wie eine angetippte Mitteilung des Systems (Apple `pendingPage = .title`): ihr Eintrag gilt als gelesen, der Hinweis ist fuer ihn erledigt. */
  function openTitle(note) {
    arrivedHandled(note.id);
    window.jc.notificationRead?.({ id: note.id }).then(applyNotices, () => {});
    openSeerrTitle({ mediaType: note.mediaType, tmdbId: note.tmdbId, known: N.knownTitle(note) });
  }

  /** Ein Titel ist nicht mehr dabei: seine Karte blendet aus (sofort nicht mehr bedienbar), die uebrigen fahren nach. */
  function drop(key, card) {
    cards.delete(key);
    resized.unobserve(card.el);
    card.el.inert = true;
    card.el.classList.add('gone');
    setTimeout(() => card.el.remove(), 320);
  }

  /** Was der Hinweis jetzt nennt: nur fuer das Profil, dessen Oberflaeche steht, nach der Startanimation, nicht auf dem Fernseher. */
  function current() {
    if (!ready || root.dataset.form === 'tv' || !state.loggedIn) return [];
    if (!notices.profile || notices.profile !== state.activeServerId) return [];
    return notices.arrived;
  }

  function sync() {
    if (destroyed) return;
    all = current();
    shown = all.slice(0, N.ARRIVALS_SHOWN);
    if (shown.length < 2) expanded = false; // nur noch ein Titel: wieder eine Karte
    const keys = new Set(shown.map(keyOf));
    for (const [key, card] of cards) if (!keys.has(key)) drop(key, card);
    // Karten im Aufbau in der Reihenfolge der Titel (so laeuft auch die Tabulatortaste), ausblendende bleiben, wo sie sind
    let ref = el.firstChild;
    for (const note of shown) {
      let card = cards.get(keyOf(note));
      if (card) card.note = note;
      else {
        card = makeCard(note);
        cards.set(keyOf(note), card);
      }
      while (ref && ref !== card.el && ref.classList.contains('gone')) ref = ref.nextSibling;
      if (ref === card.el) ref = ref.nextSibling;
      else el.insertBefore(card.el, ref);
    }
    paint();
  }

  /** Text einer Karte; wechselt er waehrend einer Bewegung (Stapel klappt auf), blendet er ueber statt zu springen. */
  function setText(card, head, sub) {
    if (card.head.textContent === head && card.sub.textContent === sub) return;
    const changing = card.head.textContent !== '';
    card.head.textContent = head;
    card.sub.textContent = sub;
    if (changing) card.head.parentElement.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 220, easing: 'ease-out' });
  }

  function paint() {
    if (destroyed) return;
    const n = shown.length;
    const held = playing();
    if (!n) {
      el.hidden = true;
      el.classList.remove('in', 'open');
      return;
    }
    if (el.hidden && !held) {
      el.hidden = false;
      el.classList.remove('in');
      void el.offsetWidth;
      el.classList.add('in');
    } else if (held) el.hidden = true;
    const several = n > 1;
    const open = expanded && several;
    el.classList.toggle('open', open);
    shown.forEach((note, i) => {
      const card = cards.get(keyOf(note));
      const top = i === 0;
      card.stacked = top && !open;
      card.several = several;
      const text = all.length > 1 ? t('avail.more', { title: all[0].title, n: all.length - 1 }) : all[0].title;
      setText(card, card.stacked ? t('avail.title') : note.title, card.stacked ? text : t(note.mediaType === 'movie' ? 'avail.movie' : 'avail.series'));
      const label = card.stacked && several ? t('avail.closeAll') : t('avail.close');
      card.close.setAttribute('aria-label', label);
      card.close.title = label;
      card.open.setAttribute('aria-description', card.stacked && several ? t('avail.showsAll') : t('np.opensTitle'));
      // Die Karten unter der obersten sind zugeklappt nur als Kante zu sehen (hoechstens zwei) und nicht bedienbar
      card.el.inert = !(top || open);
      card.el.classList.toggle('edge', !(top || open));
      card.el.style.zIndex = String(n - i);
    });
    buttons.hidden = !several;
    buttons.inert = !open;
    layout();
  }

  /** Setzt Lage und Massstab der Karten und die Hoehe des Ganzen (gemessen ohne Verwandlung: offsetHeight kennt kein scale). */
  function layout() {
    const list = shown.map((note) => cards.get(keyOf(note)));
    if (!list.length) return;
    const open = el.classList.contains('open');
    const heights = list.map((c) => c.el.offsetHeight);
    const geo = stackLayout(heights, buttons.hidden ? null : buttons.offsetHeight, open);
    list.forEach((card, i) => {
      const { y, scale } = geo.cards[i];
      card.el.style.transform = `translateY(${y}px) scale(${scale})`;
      // Zugeklappt nur der Streifen, der unter der Karte davor hervorschaut: das ganze Glas dahinter schiene durch die oberste Karte und machte sie
      // dunkler als eine einzelne (Glas auf Glas). Aufgeklappt die ganze Karte mit ihrem Schatten; dazwischen waechst der Zuschnitt mit der Bewegung
      const hidden = open || i === 0 ? -60 : Math.max(0, heights[i] - STEP / scale);
      card.el.style.clipPath = `inset(${hidden}px -60px -60px -60px)`;
      card.el.style.opacity = i === 0 || open || i <= 2 ? '' : '0'; // tiefer als die zwei Kanten: zugeklappt nicht zu sehen
      if (card.el.classList.contains('fresh')) {
        // Neu dazu: erst an seinem Platz, dann blendet er ein (ohne von oben hereinzufahren)
        void card.el.offsetWidth;
        card.el.classList.remove('fresh');
      }
    });
    if (geo.buttonY !== null) buttons.style.transform = `translate(-50%, ${geo.buttonY}px)`;
    el.style.height = `${geo.height}px`;
  }

  /** Neue Masse (Bild angekommen, Fensterbreite): einmal je Bild neu setzen. */
  function schedule() {
    if (frame || destroyed) return;
    frame = requestAnimationFrame(() => {
      frame = 0;
      layout();
    });
  }

  function toggle(open) {
    if (expanded === open || shown.length < 2) return;
    const focusInside = el.contains(document.activeElement);
    expanded = open;
    if (root.dataset.anim === 'reduced') {
      // Ueberblendung statt Bewegung: neuer Zustand ohne Uebergaenge, das Ganze blendet ein
      el.classList.add('snap');
      paint();
      void el.offsetWidth;
      el.classList.remove('snap');
      el.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 200, easing: 'ease-out' });
    } else paint();
    // Lag der Fokus auf etwas, das jetzt nicht mehr bedienbar ist ("Weniger anzeigen"): auf die oberste Karte
    if (focusInside && (!el.contains(document.activeElement) || document.activeElement.closest('[inert]'))) cards.get(keyOf(shown[0]))?.open.focus({ preventScroll: true });
  }

  less.addEventListener('click', () => toggle(false));
  closeAll.addEventListener('click', () => arrivedHandled());
  el.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && expanded) {
      e.stopPropagation();
      toggle(false);
    }
  });
  document.addEventListener('notices-changed', sync);
  watcher.observe(root, { attributes: true, attributeFilter: ['class'] });
  if (!ready)
    afterSplash(() => {
      ready = true;
      sync();
    });
  sync();

  return {
    el,
    destroy() {
      destroyed = true;
      document.removeEventListener('notices-changed', sync);
      watcher.disconnect();
      resized.disconnect();
      cancelAnimationFrame(frame);
    }
  };
}
