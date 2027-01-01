// Ambient Glow zeichnen: eine feste Ebene hinter dem Inhalt (scrollt nicht mit) mit je einem Lichtschein vom oberen und unteren Rand.
// Regeln, Farben und die eine Lesestelle stehen in src/shared/glow.js (window.JCGlow); hier nur, welcher Bereich gerade gilt und wie hoch
// die Scheine sind. Jede Seite nennt ihren Bereich am eigenen Element (data-glow="home" | "movies" | ...); Seiten ohne Bereich (Detailseite,
// Player) zeigen keinen. Gezeichnet wird ohne Unschaerfe und ohne laufende Bewegung (glow-light.js, ohne WebGL mit CSS-Verlaeufen); ein Wechsel
// blendet in 0,3 s.
//
// Startseite: von unten bis unter die Unterkante des Banners (mindestens 160 px), beim Scrollen mit ihr hinauf bis zur Hoehe der anderen Seiten, von oben
// erst, wenn kein Banner da ist oder es ganz hinausgescrollt ist; das Banner selbst bleibt, wie es ist (beide liegen nie uebereinander).
import { state } from './state.js';
import { drawLight } from './glow-light.js';

const Glow = window.JCGlow;
let layer = null;
let top = null;
let bottom = null;
let current = null; // Element der Seite, deren Bereich gilt
let heroObserver = null;
let resizeBound = false;

function ensureLayer() {
  if (layer?.isConnected) return;
  layer = document.createElement('div');
  layer.id = 'glow';
  layer.setAttribute('aria-hidden', 'true');
  top = document.createElement('i');
  top.className = 'glow-top';
  bottom = document.createElement('i');
  bottom.className = 'glow-bottom';
  layer.append(top, bottom);
  document.body.prepend(layer); // vor #app: liegt hinter dem Inhalt, ueber dem Seitengrund
  if (!resizeBound) {
    resizeBound = true;
    window.addEventListener('resize', () => layout());
  }
}

/** Der obere Schein steht zweimal an derselben Stelle: hinter der Seite und in der Flaeche der Kopfleiste, hinter der gerollter Inhalt verschwindet. */
const tops = () => [top, document.querySelector('.topbar-page > .glow-top')].filter(Boolean);

const compact = () => document.documentElement.dataset.compact === 'on';
const pageReach = () => (compact() ? 600 : 760); // Telefon 600, sonst 760 (Apple: iPhone 600, iPad und Mac 760)

/** Malt einen Schein (oder blendet ihn aus). */
function paint(el, style, edge) {
  const c = Glow.css(style, edge);
  if (!c) {
    el.classList.remove('on');
    return;
  }
  const drawn = drawLight(el, style, edge);
  el.style.background = drawn ? '' : c.background;
  el.style.maskImage = drawn ? '' : c.mask;
  el.classList.add('on');
}

/** Hoehen der Scheine: 58 % der Fensterhoehe, hoechstens die Reichweite. Auf der Startseite kuerzt `placeBottom` den unteren, solange ihr Banner da ist. */
function layout() {
  if (!layer) return;
  bottomHeight = Glow.edgeReach(window.innerHeight, pageReach());
  for (const el of [...tops(), bottom]) el.style.height = `${bottomHeight}px`;
  watchHeroEdge(current?.dataset.glow === 'home' ? current.querySelector('.hero') : null);
}

/**
 * Startseite: der untere Schein beginnt an der Unterkante des Banners, nie darunter, und waechst beim Scrollen mit ihr, bis er so hoch steht wie auf den
 * anderen Seiten (Wunsch des Nutzers vom 28.12.2026: "der soll ueberall gleich sein"; bis 1.2.140 blieb er auch gescrollt so niedrig wie unter dem
 * Banner). Reicht der Platz unter ihm nicht fuer die Mindesthoehe (kleine Fenster) oder liegt seine Unterkante unter dem Fensterrand, rutscht der Schein
 * so weit nach unten, dass er an der Unterkante bei null beginnt. Ragte er unter das deckende Banner, stuende an dessen Unterkante eine harte Kante (Plan
 * P23, Durchsicht der Aufnahmen). Gestaucht und verschoben wird per transform, das braucht kein neues Layout.
 */
let bottomHeight = 0;
let edgeHero = null;
let edgeScroller = null;
let edgeFrame = 0;
/** Unterkante des Banners im Fenster, ohne die Verschiebung der Seite beim Einfahren (page-in: sie steht dann noch 14 px tiefer). */
function heroBottomNow(hero) {
  const shift = current ? new DOMMatrixReadOnly(getComputedStyle(current).transform === 'none' ? undefined : getComputedStyle(current).transform).m42 : 0;
  return hero.getBoundingClientRect().bottom - shift;
}
function placeBottom() {
  edgeFrame = 0;
  if (!edgeHero?.isConnected) return (bottom.style.transform = '');
  const edge = heroBottomNow(edgeHero);
  const low = Glow.homeReach(window.innerHeight, edge, bottomHeight);
  const shift = Math.max(0, Math.min(low, Math.round(low - (window.innerHeight - edge)))); // fehlt unter dem Banner Platz
  bottom.style.transform = low < bottomHeight ? `translateY(${shift}px) scaleY(${low / bottomHeight})` : '';
}
const onEdgeScroll = () => {
  if (!edgeFrame) edgeFrame = requestAnimationFrame(placeBottom);
};
function watchHeroEdge(hero) {
  if (edgeScroller && (edgeHero !== hero || !hero)) {
    edgeScroller.removeEventListener('scroll', onEdgeScroll);
    edgeScroller = null;
  }
  edgeHero = hero ?? null;
  if (hero && !edgeScroller) {
    edgeScroller = current.closest('#view');
    edgeScroller?.addEventListener('scroll', onEdgeScroll, { passive: true });
  }
  placeBottom();
}

const HERO_LEAD = 120;
/**
 * Startseite: der obere Schein zeigt sich erst ohne Banner oder wenn es ganz hinausgescrollt ist, mit etwas Vorlauf: beim Zurueckscrollen ist er weg, bevor
 * die Unterkante des Banners erscheint.
 */
function watchHero() {
  heroObserver?.disconnect();
  heroObserver = null;
  layer?.classList.remove('hero-visible');
  if (current?.dataset.glow !== 'home') return;
  const hero = current.querySelector('.hero');
  if (!hero) return;
  layer.classList.toggle('hero-visible', heroBottomNow(hero) > -HERO_LEAD); // gleich richtig: laedt die gerollte Seite neu, blinkt der Schein nicht
  heroObserver = new IntersectionObserver((entries) => {
    const e = entries[entries.length - 1];
    layer.classList.toggle('hero-visible', e.isIntersecting);
  }, { root: current.closest('#view'), rootMargin: `${HERO_LEAD}px 0px 0px` });
  heroObserver.observe(hero);
}

/** Wendet den Bereich der sichtbaren Seite an (nach jedem Seitenwechsel, nach der Anmeldung, nach einer Aenderung der Einstellung). */
export function syncGlow(el) {
  ensureLayer();
  const before = current;
  current = el && el.dataset?.glow ? el : null;
  const scope = current?.dataset.glow ?? null;
  // Der Schein gehoert zur Seite: wechselt die Seite, wechselt er mit ihr, ohne nachzuglimmen (kein Ueberblenden unter der neuen Seite).
  // Weich (0,3 s) nur, wenn sich auf derselben Seite die Einstellung aendert. Ohne Uebergang: Klasse instant setzen, aendern, den Stil
  // sofort berechnen lassen (offsetHeight), Klasse wieder weg; so haengt es an keinem Animationsbild.
  const pageChange = before !== current;
  if (pageChange) layer.classList.add('instant');
  const style = scope ? Glow.resolve(state.settings?.glow, scope) : null;
  for (const light of tops()) paint(light, style, 'top');
  paint(bottom, style, 'bottom');
  layer.dataset.scope = scope ?? '';
  layout();
  watchHero();
  if (pageChange) {
    void layer.offsetHeight;
    layer.classList.remove('instant');
  }
}

/** Nach einer Aenderung der Einstellung oder wenn sich auf der Seite etwas verschiebt (Banner geladen): neu anwenden. */
export function refreshGlow() {
  if (current && !current.isConnected) current = null;
  syncGlow(current);
}

/** Eine Vorschau (Einstellungen): zwei Scheine in einem kleinen Feld, mit einem Stil statt der gespeicherten Einstellung. */
export function paintPreview(box, style) {
  let t = box.querySelector('.glow-top');
  let b = box.querySelector('.glow-bottom');
  if (!t) {
    t = document.createElement('i');
    t.className = 'glow-top';
    b = document.createElement('i');
    b.className = 'glow-bottom';
    box.append(t, b);
  }
  paint(t, style, 'top');
  paint(b, style, 'bottom');
}
