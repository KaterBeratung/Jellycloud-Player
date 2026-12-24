import { h, icon } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { api, backdropOf, landscapeOf, logoOf, itemHref } from '../api.js';
import { state, updateSettings, SUPPORTED_COLLECTIONS } from '../state.js';
import { lazyImage, pageScroller, pageStatus, row, showPageStatus, skeletonRow, swapImage, titleOf, toastNotDone } from '../ui.js';
import { fmtDuration, ticksToSec } from '../utils.js';
import { playItem, playSeries, itemStateChanged } from '../actions.js';
import { isTv } from '../tv.js';
import { refreshGlow } from '../glow.js';
import { createTrailer } from '../trailer.js';
import { requestCard } from './request-card.js';
import { topTenRow } from './top-ten.js';
import { SEERR_HOME_ROWS, seerrRowSlot, fillSeerrRow } from './seerr-rows.js';
import { seerrConnectTip } from './seerr-tip.js';
import { availableHint } from './available-hint.js';
import { seerrState } from '../connection.js';
import { handoffOffer } from '../handoff.js';
import { pageError } from '../trouble.js';

const Media = window.JCMedia;
const Format = window.JCFormat; // Schreibweisen der Angabenzeilen (src/shared/format.js)
const HomeRows = window.JCHomeRows; // Anpassung der Startseite (src/shared/home-rows.js); Folien im Banner kommen aus den Einstellungen
const Rankings = window.JCRankings; // Top 10 (src/shared/rankings.js)
const HERO_MS = 9000; // so lange bleibt eine Folie ohne Trailer stehen
const HERO_AFTER_TRAILER_MS = 1200; // nach dem Ende eines Trailers noch kurz das Bild, dann geht es weiter
const LATEST_PER_ROW = 30;
const TREND_TTL_MS = 10 * 60 * 1000; // so lange gilt die Liste der Trend-Filme, bevor Seerr wieder gefragt wird

/**
 * Was die Startseite zuletzt von den Top 10 wusste, je Profil, Seerr und Zeitraum: steht es schon fest (oder ist das Laden schon einmal gescheitert),
 * baut sich die Startseite ohne Platzhalter auf; Platzhalter gibt es nur beim ersten Laden (sonst erschienen die Reihen nach einem Fehler der Quelle bei
 * jedem Aufbau kurz und verschwaenden wieder). Die Rangfolge selbst merkt sich die Rueckseite (30 min).
 */
let topMemory = null; // { key, result: { window, movies, series } | null }
let forceTopTen = false; // "Neu laden": auch die Rangfolge neu holen
document.addEventListener('reload-requested', () => (forceTopTen = true));
const topWindow = () => HomeRows.homeConfig(state.settings.home).rankingWindow;
const topKey = () => `${state.activeServerId}|${state.seerr?.url ?? ''}|${topWindow()}`;

/**
 * Filme im Trend von Seerr. Die Startseite wird oft neu aufgebaut (etwa nach jedem Film): innerhalb von TREND_TTL_MS kommt die Liste aus dem Speicher. Gemerkt wird das laufende
 * Versprechen (nicht erst das Ergebnis): fragt die Startseite waehrenddessen noch einmal, gilt dieselbe Antwort; ein Fehlschlag wird nicht gemerkt.
 */
let trendCache = null; // { key, at, list: Promise }
const trendKey = () => `${state.activeServerId}|${state.seerr?.url}|${state.seerr?.userName}`; // Seerr gilt je Profil
/**
 * Die gemerkte Liste gehoert zu genau einem Profil und seiner Seerr-Sitzung: baut sich die Startseite fuer ein anderes Profil auf (auch eines ohne Seerr),
 * ist sie weg, ebenso nach dem Verbinden oder Trennen von Seerr (wie die Apple-App: der Zwischenspeicher des vorigen Profils gilt sofort nicht mehr).
 */
function dropForeignTrend() {
  if (trendCache && trendCache.key !== trendKey()) trendCache = null;
}
document.addEventListener('seerr-changed', () => (trendCache = null));
function loadTrending() {
  dropForeignTrend();
  const key = trendKey();
  if (trendCache && Date.now() - trendCache.at < TREND_TTL_MS) return trendCache.list;
  const entry = { key, at: Date.now(), list: window.jc.seerrTrending() };
  trendCache = entry;
  entry.list.catch(() => {
    if (trendCache === entry) trendCache = null;
  });
  return entry.list;
}

/**
 * Neuzugaenge einer Bibliothek: `items` fuer ihre Reihe, `featured` fuers Banner. Neue Staffeln und Folgen vertritt dort ihre Serie (HomeRows.bannerItems);
 * alle fehlenden Serien kommen mit einer Anfrage gleich hinter den Neuzugaengen. Ohne Banner fragt niemand nach ihnen.
 */
async function loadLatest(view, banner) {
  const items = await api.getLatest(view.Id, LATEST_PER_ROW).catch(() => []);
  const ids = banner ? HomeRows.bannerSeriesIds(items) : [];
  const series = ids.length ? await api.getItems({ ids: ids.join(',') }).then((r) => r.Items ?? []).catch(() => []) : [];
  return { view, items, featured: HomeRows.bannerItems(items, series) };
}

/**
 * Angaben unter dem Logo (Apple-App HeroSlideView.metaLine, Mac): Jahr, Freigabe, Laufzeit, Staffeln, das erste Genre, Bewertung. Ohne Qualitaets-Tags
 * (Build 112: "die qualitaets tags sollen auch nicht da sein"; sie stehen auf Karten und Detailseite).
 */
function metaLine(item) {
  const bits = [];
  if (item.ProductionYear) bits.push(String(item.ProductionYear));
  if (item.OfficialRating) bits.push(h('span', { class: 'rating-box' }, item.OfficialRating));
  if (item.RunTimeTicks) bits.push(fmtDuration(ticksToSec(item.RunTimeTicks)));
  if (item.Type === 'Series' && Format.seasonCount(item.ChildCount, getLocale())) bits.push(Format.seasonCount(item.ChildCount, getLocale()));
  if (item.Genres?.[0]) bits.push(item.Genres[0]);
  if (Format.score(item.CommunityRating)) bits.push(h('span', { class: 'score' }, icon('star', 14), Format.score(item.CommunityRating)));
  return bits;
}

/**
 * Je Serie die Folge fuer "Abspielen" im Banner (Apple HomeStore.seriesTargets, Build 100): zuerst "Als Naechstes" (angefangene Folgen gehoeren bei
 * Jellyfin dazu), sonst die angefangene aus "Weiterschauen". Fehlt eine Serie in beiden, steht dort "Abspielen", und erst der Klick sucht ihre Folge.
 * Die Folie fragt nichts selbst beim Server.
 */
export function seriesTargets(nextUp, resume) {
  const targets = new Map();
  for (const ep of [...(nextUp ?? []), ...(resume ?? [])]) {
    if (ep?.Type === 'Episode' && ep.SeriesId && !targets.has(ep.SeriesId)) targets.set(ep.SeriesId, ep);
  }
  return targets;
}

/** Was "Abspielen" einer Folie startet: den Film selbst, bei einer Serie ihre Folge aus den Reihen (oder nichts, dann sucht sie erst der Klick). */
const playTarget = (item, targets) => (item.Type === 'Series' ? targets.get(item.Id) ?? null : item);
const playLabel = (item, targets) => ((playTarget(item, targets)?.UserData?.PlaybackPositionTicks ?? 0) > 0 ? t('action.resume') : t('action.play'));

/**
 * Herz im Banner (Apple HeroFavoriteButton, Build 112): Film oder Serie zu den Favoriten. Zeigt den neuen Stand sofort und nimmt ihn mit einem Hinweis
 * zurueck, wenn der Server ihn nicht annimmt; danach zeigen alle Seiten den neuen Stand (itemStateChanged: Reihe "Favoriten", Karten). Ein zweiter
 * Klick waehrend der Antwort zaehlt nicht.
 */
function heroFavorite(item) {
  const btn = h('button', { class: 'btn icon glass lg hero-fav', type: 'button', 'data-action': 'favorite' });
  let saving = false;
  const paint = (fav) => {
    const label = fav ? t('action.unfavorite') : t('action.favorite');
    btn.title = label;
    btn.setAttribute('aria-label', label);
    btn.setAttribute('aria-pressed', String(fav));
    btn.replaceChildren(icon(fav ? 'heart-fill' : 'heart', 22));
  };
  paint(!!item.UserData?.IsFavorite);
  btn.addEventListener('click', async () => {
    if (saving) return;
    saving = true;
    const next = !item.UserData?.IsFavorite;
    paint(next);
    btn.classList.remove('pop');
    void btn.offsetWidth; // Rueckmeldung bei jedem Klick neu (wie der Sprung des Symbols in der Apple-App)
    btn.classList.add('pop');
    try {
      await api.setFavorite(item.Id, next);
      item.UserData = { ...(item.UserData ?? {}), IsFavorite: next };
      itemStateChanged(item.Id);
    } catch (e) {
      paint(!next);
      toastNotDone(t('toast.favNotSaved'), e);
    } finally {
      saving = false;
    }
  });
  return {
    el: btn,
    /** Neuer Stand vom Server (Neu laden der Startseite); waehrend einer Aenderung gilt der gezeigte. */
    sync() {
      if (!saving) paint(!!item.UserData?.IsFavorite);
    }
  };
}

/**
 * Eine Folie des Banners (Apple HeroSlideView, Mac): Bild bis an den oberen Rand, unten links Logo (oder Titel), Angaben und die Knoepfe "Abspielen" und
 * Favorit. Ein Klick auf das Banner oeffnet die Seite des Titels (Build 111: "man soll auf den banner klicken koennen und das i dann weg"); Logo und
 * Angaben lassen den Klick durch, die Knoepfe nehmen ihren eigenen. "Neu in ...", Beschreibung und Tags stehen nicht mehr darin (Build 112), sie stehen
 * auf der Seite des Titels. Fernseher (Fernbedienung, kein Zeiger): wie bisher mit "Neu in ...", Beschreibung und dem Knopf "Details".
 */
/** Bild einer Folie: das Hintergrundbild, ohne eines das Querformat. */
const heroImage = (item) => backdropOf(item, 1920) ?? landscapeOf(item, 1280);

/** Logo einer Folie, ohne Logo (oder wenn es nicht laedt) der Titel. */
function heroHead(item) {
  const logo = logoOf(item, 640);
  if (!logo) return h('h1', { class: 'hero-title' }, titleOf(item));
  const l = h('img', { class: 'hero-logo', alt: titleOf(item), decoding: 'async', src: logo.url });
  l.addEventListener('error', () => {
    l.replaceWith(h('h1', { class: 'hero-title' }, titleOf(item)));
  });
  return l;
}

const heroMeta = (item) => metaLine(item).map((b) => (typeof b === 'string' ? h('span', null, b) : b));

/**
 * Der Server zeigt den Titel einer Folie anders (Apple 118.1: getauschtes Bild oder Logo, neuer Name, andere Angaben): die Folie zeigt den neuen Stand an
 * ihrem Platz, Trailer und Knoepfe bleiben. Ein neues Bild blendet ueber dem alten ein (swapImage).
 */
function repaintHeroFace(slide, item) {
  const bd = heroImage(item);
  slide._hash = bd?.hash ?? null;
  // Nur das juengste Bild zaehlt: ein noch ausblendendes aelteres bleibt liegen, bis es geht
  const old = [...slide.querySelectorAll(':scope > .hero-bg')].at(-1);
  const next = lazyImage(bd, { cls: 'hero-bg', eager: true });
  if (old) swapImage(old, next);
  else slide.prepend(next);
  slide.querySelector('.hero-link')?.setAttribute('aria-label', `${t('action.details')}: ${titleOf(item)}`);
  slide.querySelector('.hero-content > :is(.hero-logo, .hero-title)')?.replaceWith(heroHead(item));
  slide.querySelector('.hero-meta')?.replaceChildren(...heroMeta(item));
}

function heroSlide(entry, first, targets) {
  const { item, kind } = entry;
  const tv = isTv();
  const bd = heroImage(item);
  const playText = h('span', null, playLabel(item, targets));

  const slide = h('article', { class: 'hero-slide' });
  slide._playText = playText; // "Fortsetzen" bzw. "Abspielen", folgt dem Stand (createHero refresh)
  slide._hash = bd?.hash ?? null; // Hintergrundton der Seite (ambient.js)
  const bg = lazyImage(bd, { cls: 'hero-bg', eager: first });
  slide.append(bg, h('div', { class: 'hero-shade' }));
  if (!tv) slide.append(h('a', { class: 'hero-link', href: itemHref(item), 'aria-label': `${t('action.details')}: ${titleOf(item)}` }));

  const content = h('div', { class: 'hero-content' });
  if (tv) content.append(h('span', { class: 'hero-label' }, kind === 'series' ? t('home.newSeries') : t('home.newMovies')));
  content.append(heroHead(item));
  content.append(h('div', { class: 'hero-meta' }, heroMeta(item)));
  if (tv && item.Overview) content.append(h('p', { class: 'hero-overview' }, item.Overview));
  const actions = h('div', { class: 'hero-actions' });
  if (['Movie', 'Series', 'Video'].includes(item.Type)) {
    actions.append(
      h(
        'button',
        {
          // Glas wie die anderen Knoepfe (Build 112: "Abspielen" im Banner ist die Glas-Kapsel des Systems wie auf der Detailseite); Fernseher: weiss wie bisher
          class: tv ? 'btn primary lg' : 'btn glass lg hero-play',
          type: 'button',
          'data-action': 'play',
          // Eine Serie startet ihre Folge aus den Reihen; fehlt sie dort, sucht erst der Klick die naechste (die erste der ersten richtigen Staffel)
          onclick: () => {
            const target = playTarget(item, targets);
            return target ? playItem({ itemId: target.Id, resume: true }) : playSeries(item);
          }
        },
        icon('play', 20),
        playText
      )
    );
  }
  if (!tv && (item.Type === 'Movie' || item.Type === 'Series')) {
    const fav = heroFavorite(item);
    slide._fav = fav;
    actions.append(fav.el);
  }
  if (tv) actions.append(h('a', { class: 'btn glass lg', href: itemHref(item) }, icon('info', 20), h('span', null, t('action.details'))));
  content.append(actions);
  slide.append(content);
  return slide;
}

/**
 * Hero-Banner mit automatischem Wechsel. Mit `trailers` (die Trailer-Einstellungen) spielt die aktive Folie ihren Trailer im Hintergrund ab (wie auf der
 * Detailseite): das Banner bleibt dann stehen, bis der Trailer zu Ende ist, und geht danach weiter. Laesst er sich nicht abspielen, gilt wieder die normale Zeit.
 * `targets`: je Serie die Folge fuer "Abspielen" (seriesTargets). Ganz hinausgescrollt ruht das Banner (Apple Build 107, HeroBanner.onScreen): kein
 * Wechsel, kein Trailer, das Bild steht still in seiner Ruhelage; zurueck im Bild beginnt die gezeigte Folie von vorn.
 */
function createHero(entries, { autoplay, onActive, trailers = null, targets: initialTargets = new Map() }) {
  const el = h('section', { class: 'hero', 'aria-roledescription': 'carousel' });
  const targets = new Map(initialTargets); // dieselbe Map fuer alle Folien: refresh setzt den neuen Stand ein
  const slides = entries.map((e, i) => {
    const s = heroSlide(e, i === 0, targets);
    s.dataset.kind = e.kind; // Neues aus Filme oder Serien (ohne sichtbare Zeile "Neu in ...")
    return s;
  });
  const dots = h('div', { class: 'hero-dots', role: 'group', 'aria-label': t('home.heroPages') });
  let index = 0;
  let timer = null;
  let hovering = false;
  let destroyed = false;
  let paused = false; // die Startseite ist gerade nicht zu sehen (im Speicher des Routers): kein Wechsel, kein Trailer
  let away = false; // das Banner ist ganz aus dem Bild gescrollt (ruht)
  let trailer = null; // Trailer der aktiven Folie
  let hold = false; // ein Trailer startet oder laeuft: nicht von selbst weiterschalten
  const videoIds = new Map(); // Folie -> YouTube-ID (aus dem vollstaendigen Eintrag), jeweils nur einmal geholt
  const played = new Set(); // Folien, deren Trailer in diesem Besuch der Startseite schon zu Ende gelaufen ist: beim naechsten Durchlauf des Banners bleibt es beim Bild (keine Dauerschleife)

  const videoIdOf = (i) => {
    if (!videoIds.has(i)) videoIds.set(i, api.getItem(entries[i].item.Id).then((full) => Media.trailerVideoId(full)).catch(() => null));
    return videoIds.get(i);
  };

  function stopTrailer() {
    clearTimeout(timer);
    trailer?.destroy();
    trailer = null;
    hold = false;
  }

  async function startTrailer(i) {
    const id = await videoIdOf(i);
    if (destroyed || paused || away || index !== i || trailer) return; // inzwischen weitergeschaltet (go hat den Halt fuer die neue Folie gesetzt), pausiert oder weg
    if (!id) {
      hold = false;
      schedule();
      return;
    }
    const ctl = createTrailer({
      host: slides[i],
      videoId: id,
      muted: trailers.muted !== false,
      delaySec: trailers.delaySec,
      quality: String(trailers.quality) === '2160' ? '1080' : trailers.quality, // das Banner ist nie groesser als Full HD: 4K waere nur Rechen- und Netzlast
      volume: trailers.volume,
      onVolume: (v) => updateSettings({ trailer: { volume: v } }).catch(() => {}),
      // kein "freier Blick" im Banner: Titel, Angaben und Knoepfe bleiben stehen (nur die Detailseite blendet nach einer Weile aus)
      onDone: (why) => {
        if (why === 'ended') played.add(i);
        if (destroyed || index !== i) return;
        ctl.destroy();
        trailer = null;
        hold = false;
        if (why === 'ended' && autoplay && slides.length > 1) timer = setTimeout(() => go((i + 1) % slides.length), HERO_AFTER_TRAILER_MS);
        else schedule();
      }
    });
    trailer = ctl;
    ctl.mountControls(slides[i].querySelector('.hero-actions')); // Ton-Knopf am Ende der Knopfleiste
  }

  const dotEls = entries.map((_, i) => {
    const d = h('button', { class: 'dot', type: 'button', 'aria-label': t('home.heroPage', { n: i + 1, count: entries.length }), onclick: () => go(i, true) }, h('i'));
    dots.append(d);
    return d;
  });
  // Die Punkte nur mit mehr als einer Folie (Apple HeroBanner: rechts in der Reihe der Knoepfe)
  el.append(...slides);
  if (slides.length > 1) el.append(dots);

  function schedule() {
    clearTimeout(timer);
    const runs = autoplay && slides.length > 1 && !hovering && !hold && !away;
    dotEls.forEach((d, i) => d.classList.toggle('run', i === index && runs));
    if (!runs) return;
    timer = setTimeout(() => go((index + 1) % slides.length), HERO_MS);
  }
  function go(i, manual = false) {
    stopTrailer();
    index = i;
    const again = !!trailers && !played.has(i) && !away; // ein schon gespielter Trailer laeuft in diesem Besuch nicht noch einmal
    hold = again; // bis sich zeigt, ob die Folie einen Trailer hat und ob er laeuft
    if (again) startTrailer(i);
    slides.forEach((s, k) => {
      s.classList.toggle('active', k === i);
      s.setAttribute('aria-hidden', k === i ? 'false' : 'true');
      // Eine Folie, die ausblendet oder verdeckt ist, nimmt nichts mehr an (Fokus, Klick), auch waehrend sie noch sichtbar verblasst (Plan P23, B3)
      s.inert = k !== i;
    });
    dotEls.forEach((d, k) => d.classList.toggle('on', k === i));
    onActive?.(slides[i]._hash);
    // Animation der aktiven Markierung neu starten
    dotEls.forEach((d) => {
      d.classList.remove('run');
    });
    void el.offsetWidth;
    schedule();
    if (manual) hovering = false;
  }
  el.addEventListener('pointerenter', () => {
    hovering = true;
    schedule();
  });
  el.addEventListener('pointerleave', () => {
    hovering = false;
    schedule();
  });
  go(0);

  // Ganz hinausgescrollt ruht das Banner (Apple Build 107: bis dahin blaetterte und zoomte es unsichtbar weiter, und die Grafik setzte die ganze Zeit
  // Bilder zusammen); zurueck im Bild beginnt die gezeigte Folie von vorn (Bild, Trailer, Zeit bis zur naechsten). Beobachtet ab dem naechsten Bild,
  // wenn das Banner in der Seite steht (vorher meldete der Beobachter es als unsichtbar)
  const watcher = new IntersectionObserver((list) => {
    const seen = list[list.length - 1].isIntersecting;
    if (destroyed || seen === !away) return;
    away = !seen;
    el.classList.toggle('resting', away);
    if (away) {
      stopTrailer();
      schedule();
    } else if (!paused) {
      go(index);
    }
  });
  requestAnimationFrame(() => {
    if (!destroyed) watcher.observe(el);
  });
  return {
    el,
    /**
     * Neuer Stand der Eintraege (Neu laden nach einer Aenderung, Live-Aktualisierung): die Beschriftung von Abspielen/Fortsetzen (mit den Folgen der Serien
     * aus den neuen Reihen), das Herz und, wenn der Server ihn anders zeigt, Bild, Logo, Titel und Angaben (Apple 118.1; bis 1.2.85 nur der Spielstand).
     * Das Banner selbst bleibt (Folien, Trailer).
     */
    refresh(byId, nextTargets) {
      if (nextTargets) {
        targets.clear();
        for (const [k, v] of nextTargets) targets.set(k, v);
      }
      entries.forEach((e, i) => {
        const fresh = byId.get(e.item.Id);
        if (fresh) {
          const changed = Media.faceKey(fresh) !== Media.faceKey(e.item);
          Object.assign(e.item, fresh); // dieselbe Instanz: Knoepfe und Herz der Folie lesen sie
          if (changed) {
            repaintHeroFace(slides[i], e.item);
            if (i === index) onActive?.(slides[i]._hash); // der Hintergrundton der Seite folgt dem neuen Bild der gezeigten Folie
          }
        }
        const text = playLabel(e.item, targets);
        if (slides[i]._playText.textContent !== text) slides[i]._playText.textContent = text;
        slides[i]._fav?.sync();
      });
    },
    /** Die Startseite verschwindet aus dem Bild, bleibt aber im Speicher: Trailer beenden, nicht weiterschalten. */
    pause() {
      paused = true;
      stopTrailer();
    },
    /** Zurueck auf der Startseite: die aktive Folie beginnt von vorn (mit ihrem Trailer, falls sie einen hat). */
    resume() {
      if (!paused || destroyed) return;
      paused = false;
      played.clear(); // neuer Besuch der Startseite: die aktive Folie spielt ihren Trailer wieder
      go(index);
    },
    destroy() {
      destroyed = true;
      watcher.disconnect();
      stopTrailer();
    }
  };
}

export function homeView() {
  const el = h('div', { class: 'page home', 'data-glow': 'home' }); // Ambient Glow der Startseite (glow.js)
  const heroHost = h('div', { class: 'hero-host' });
  const rows = h('div', { class: 'rows' });
  el.append(heroHost, rows);
  // Hinweis "Seerr verbinden" (Apple-App Build 94): je Profil einmal, nur ohne Seerr (seerr-tip.js); an derselben Stelle mit Seerr "Neu verfügbar" (Apple
  // 116.11, available-hint.js), sie stehen nie zugleich
  const tip = seerrConnectTip();
  const arrivals = availableHint();
  el.append(h('div', { class: 'home-hints' }, tip, arrivals.el));
  const heroOn = HomeRows.homeConfig(state.settings.home).hero; // ohne Banner gibt es auch keinen Platzhalter dafuer
  /** Platzhalter, bis die Startseite steht (beim ersten Aufbau und nach "Erneut versuchen") */
  const placeholders = () => {
    rows.replaceChildren(skeletonRow('poster', 9), skeletonRow('landscape', 5));
    heroHost.replaceChildren(...(heroOn ? [h('div', { class: 'hero hero-skeleton' }, h('div', { class: 'sk' }))] : []));
    el.classList.toggle('no-hero', !heroOn);
  };
  placeholders();

  let destroyed = false;
  let away = false; // die Startseite liegt gerade im Speicher des Routers (nicht im Bild)
  let hero = null;
  const onPlay = (item) => playItem({ itemId: item.Id, resume: true });
  const onPlaySeries = (item) => playSeries(item);
  let loadSeq = 0; // juengstes Laden: ein ueberholtes (zwei Aenderungen kurz hintereinander) setzt nichts mehr ein
  let stale = false; // der Stand eines Eintrags hat sich geaendert, waehrend die Startseite im Speicher lag
  let loadedOnce = false; // die Reihen standen schon einmal (erst dann gibt es ein Banner, das beim Neuladen stehen bleiben kann)
  // Titel jeder Reihe der Mediathek beim letzten Aufbau (Kennungen in ihrer Folge): beim Neuladen bleibt eine Reihe mit denselben Titeln stehen, wie sie war,
  // eine mit anderen beginnt vorn und ihre Karten steigen neu ein (Apple 115.5, HomeStore.revised)
  let shownTitles = new Map();
  const reload = () => load({ soft: loadedOnce }).catch(() => {}); // scheitert es, bleibt die Startseite, wie sie war

  /**
   * Reihe "Filme im Trend" (Seerr) an der Stelle von `slot`: nur mit Seerr und nur mit Titeln (Entscheidung E8 wie die Apple-App: kein Hinweis zum Einrichten,
   * bei einem Ausfall oder einer abgelaufenen Anmeldung keine leere Reihe). Die Reihen der Mediathek warten nicht darauf.
   */
  function fillTrending(slot) {
    dropForeignTrend();
    loadTrending()
      .then((list) => {
        if (destroyed) return;
        if (!list.length) return slot.remove();
        const sec = row(t('home.trending'), list, { sub: t('home.trendingSub'), render: (r, i) => requestCard(r, i) });
        sec.classList.add('trend-row');
        takePlace(slot, sec);
        syncEmpty();
      })
      .catch(() => {
        if (!destroyed) slot.remove();
      });
  }

  /** Eine Top-10-Reihe aus einem Ergebnis. Sie merkt sich, was sie zeigt: fillTopTen laesst eine Reihe stehen, an der sich nichts geaendert hat. */
  function topRow(kind, result) {
    const sec = topTenRow(kind, { items: result[kind], caption: Rankings.caption(result.window, getLocale()), onPlay });
    sec._shown = { window: result.window, items: result[kind] };
    return sec;
  }

  /**
   * Platz einer Top-10-Reihe (rankings.js, wie RankingStore der Apple-App): die Reihe von vorhin (nach dem Start der App die gemerkte aus der Ablage der
   * Rueckseite), beim ersten Laden ohne Gemerktes Platzhalter, sonst nichts Sichtbares. Die Startseite wartet nie auf die Rangliste.
   */
  function topSlot(kind, memo, first) {
    if (memo?.result?.[kind]?.length) return topRow(kind, memo.result);
    if (first) return topTenRow(kind, { loading: true, caption: Rankings.caption(topWindow(), getLocale()) });
    return h('div', { class: 'top10-slot', hidden: true });
  }

  /**
   * Fuellt die Plaetze der Top 10, sobald die Rueckseite antwortet. Ohne Quelle oder ohne passende Titel fehlt die Reihe; scheitert es, bleibt, was dastand.
   * Steht schon eine Reihe da (von vorhin, aus der Ablage): zeigt sie genau den frischen Stand, bleibt sie unberuehrt; hat sich nur der Stand der Titel
   * geaendert (gesehen, gemerkte Stelle), wechselt sie an ihrer Stelle, ohne dass die Karten neu einsteigen; mit anderen Titeln beginnt sie vorn und ihre
   * Karten steigen ein (wie die Reihen der Mediathek, Apple 115.5).
   */
  function fillTopTen(slots) {
    const key = topKey();
    const force = forceTopTen;
    forceTopTen = false;
    const put = (kind, next) => {
      takePlace(slots[kind], next);
      slots[kind] = next;
    };
    const titles = (list) => list.map((i) => i.Id).join(',');
    window.jc
      .topTen({ window: topWindow(), force })
      .then((r) => {
        const result = r?.available ? { window: r.window, movies: r.movies ?? [], series: r.series ?? [] } : null;
        topMemory = { key, result };
        if (destroyed) return;
        for (const kind of Object.keys(slots)) {
          const items = result?.[kind] ?? [];
          const old = slots[kind];
          const shown = old._shown;
          if (!items.length) {
            put(kind, h('div', { class: 'top10-slot', hidden: true }));
            continue;
          }
          if (shown && shown.window === result.window && JSON.stringify(shown.items) === JSON.stringify(items)) continue;
          const next = topRow(kind, result);
          if (shown && titles(shown.items) === titles(items)) {
            for (const c of next.querySelectorAll('.card')) c.classList.add('settled');
            keptScroll.set(old.dataset.row, old.querySelector(':scope > .row-body > .scroller')?.scrollLeft ?? 0);
          } else if (shown) {
            next.classList.add('revised');
            keptScroll.delete(old.dataset.row);
          }
          put(kind, next);
        }
        syncEmpty();
      })
      .catch((e) => {
        if (e?.code === 'RANKINGS_STALE') return; // gehoert zu einem vorigen Profil
        // Gescheitert: die Reihen von vorhin bleiben stehen; Platzhalter gehen, und beim naechsten Aufbau kommen keine mehr
        if (topMemory?.key !== key) topMemory = { key, result: null };
        if (destroyed) return;
        for (const kind of Object.keys(slots)) if (slots[kind].classList.contains('loading')) put(kind, h('div', { class: 'top10-slot', hidden: true }));
      });
  }

  /**
   * Stelle jeder Reihe, solange sie neu aufgebaut wird (Neu laden nach einer Aenderung): eine Reihe, die wiederkommt, steht an derselben Stelle wie vorher,
   * auch wenn sie erst spaeter kommt (Top 10, Trends).
   */
  let keptScroll = new Map();
  const restoreScroll = (node) => {
    const left = keptScroll.get(node.dataset?.row);
    const scroller = node.querySelector?.(':scope > .row-body > .scroller');
    if (left && scroller) scroller.scrollTo({ left, behavior: 'instant' });
  };
  /**
   * Die oberste Reihe, die unter der Kopfleiste zu sehen ist, bleibt stehen, wenn sich darueber etwas aendert (eine Reihe kommt, geht oder wird hoeher;
   * Apple 140.8): misst vor der Aenderung an `changing` und liefert das Nachfuehren fuer danach. Sichtbar ist eine Reihe mit ihren Karten, nicht mit ihrem
   * leeren unteren Rand und nicht hinter der Kopfleiste. Chromium haelt den Inhalt selbst nur fest, wenn sein eigener Anker unter der Aenderung liegt, und
   * nimmt als Anker auch einen solchen Rest: dann bliebe die Reihe darueber stehen, und alles Sichtbare rutschte weg.
   */
  function holdTopRow(changing) {
    const scroller = pageScroller();
    if (!scroller?.scrollTop || !rows.isConnected) return () => {};
    const line = document.querySelector('.topbar')?.getBoundingClientRect().bottom ?? scroller.getBoundingClientRect().top;
    const cardsBottom = (r) => (r.querySelector(':scope > .row-body > .scroller > *') ?? r).getBoundingClientRect().bottom;
    const top = [...rows.children].find((r) => r !== changing && !r.hidden && cardsBottom(r) > line);
    if (!top || !(changing.compareDocumentPosition(top) & Node.DOCUMENT_POSITION_FOLLOWING)) return () => {};
    const before = top.getBoundingClientRect().top;
    return () => {
      const shift = top.getBoundingClientRect().top - before;
      if (Math.abs(shift) >= 1) scroller.scrollBy({ top: shift, behavior: 'instant' });
    };
  }

  /**
   * Ein Platz (Seerr-Reihe) wird zur Reihe oder verschwindet: die Reihe uebernimmt seine Kennung und ihre alte Stelle. Liegt der Platz ueber der obersten
   * sichtbaren Reihe, bleibt diese stehen (holdTopRow).
   */
  function takePlace(slot, next) {
    if (slot.dataset.row) next.dataset.row = slot.dataset.row;
    const settle = holdTopRow(slot);
    slot.replaceWith(next);
    restoreScroll(next);
    settle();
  }

  /** "Noch nichts da" gilt nur, solange weder Banner noch eine Reihe dasteht: kommt eine Reihe von Seerr dazu, geht der Hinweis (wie die Apple-App). */
  let emptyShown = false;
  function syncEmpty() {
    if (!emptyShown || destroyed) return;
    if ([...rows.children].some((c) => !c.hidden && c.matches('section.row:not(.loading)'))) {
      showPageStatus(el, null);
      emptyShown = false;
    }
  }

  /**
   * Startseite laden. soft: neu laden, nachdem sich der Stand eines Eintrags geaendert hat (Kontextmenue, Detailseite): das Banner bleibt stehen, die Reihen
   * wechseln in einem Zug ohne Platzhalter und ohne Einblenden, jede an ihrer Stelle.
   */
  async function load({ soft = false } = {}) {
    const mine = ++loadSeq;
    const cfg = HomeRows.homeConfig(state.settings.home); // Anpassung der Startseite (Einstellungen > Startseite)
    const libs = state.views.filter((v) => SUPPORTED_COLLECTIONS.has(v.CollectionType));
    // Die Neuzugaenge je Bibliothek laufen gleichzeitig mit den anderen Abfragen (frueher erst danach: eine Wartezeit mehr bis zur fertigen Startseite)
    const latestAll = Promise.all(libs.filter((v) => ['movies', 'tvshows'].includes(v.CollectionType)).map((v) => loadLatest(v, cfg.hero)));
    // Top 10 von vorhin: kennt die Oberflaeche keine (Start der App), fragt sie die Rueckseite nach den gemerkten aus ihrer Ablage, ohne Anfrage an einen
    // Server. Die Reihen stehen damit beim ersten Aufbau sofort da statt als Platzhalter (Apple 145.22); fillTopTen gleicht sie danach still ab
    const topAsked = topKey();
    const topRemembered = state.seerr && topMemory?.key !== topAsked ? window.jc.topTenRemembered({ window: topWindow() }).catch(() => null) : null;
    const [resume, nextUp, favorites, remembered] = await Promise.all([
      api.getResume(16).catch(() => []),
      api.getNextUp(16).catch(() => []),
      api.getItems({ filters: 'IsFavorite', recursive: true, includeItemTypes: 'Movie,Series', limit: 20, sortBy: 'DateCreated', sortOrder: 'Descending' }).then((r) => r.Items ?? []).catch(() => []),
      topRemembered
    ]);
    const latestPerLib = await latestAll;
    if (destroyed || mine !== loadSeq) return;
    if (remembered?.available && topAsked === topKey() && topMemory?.key !== topAsked) {
      topMemory = { key: topAsked, result: { window: remembered.window, movies: remembered.movies ?? [], series: remembered.series ?? [] } };
    }

    keptScroll = soft ? new Map([...rows.querySelectorAll(':scope > [data-row]')].map((r) => [r.dataset.row, r.querySelector(':scope > .row-body > .scroller')?.scrollLeft ?? 0])) : new Map();
    rows.replaceChildren();
    rows.classList.toggle('settled', soft); // nur beim ersten Aufbau steigen die Karten ein
    showPageStatus(el, null);
    emptyShown = false;
    if (!soft) {
      heroHost.replaceChildren();
      el.classList.toggle('no-hero', !cfg.hero);
    }

    // Banner (wie die Apple-App, Entscheidung E8): nur Neues aus der Mediathek, Filme und Serien abwechselnd, jeweils die neuesten zuerst, nur mit
    // Hintergrundbild, so viele Folien wie eingestellt. Keine Titel aus Seerr und kein Weiterschauen darin.
    const entries = [];
    if (cfg.hero && !soft) {
      const withBackdrop = (list) => list.filter((i) => backdropOf(i));
      const movies = withBackdrop(latestPerLib.filter((l) => l.view.CollectionType !== 'tvshows').flatMap((l) => l.featured));
      const shows = withBackdrop(latestPerLib.filter((l) => l.view.CollectionType === 'tvshows').flatMap((l) => l.featured));
      const seen = new Set();
      const add = (item, kind) => {
        if (entries.length >= cfg.heroSlides || seen.has(item.Id)) return;
        seen.add(item.Id);
        entries.push({ item, kind });
      };
      for (let i = 0; i < Math.max(movies.length, shows.length) && entries.length < cfg.heroSlides; i++) {
        if (movies[i]) add(movies[i], 'movies');
        if (shows[i]) add(shows[i], 'series');
      }
    }
    if (soft) {
      // Neu laden nach einer Aenderung: das Banner bleibt stehen, nur "Fortsetzen"/"Abspielen" und das Herz folgen dem neuen Stand
      hero?.refresh(new Map(latestPerLib.flatMap((l) => l.featured).map((i) => [i.Id, i])), seriesTargets(nextUp, resume));
    } else if (!cfg.hero) {
      /* Banner ausgeschaltet: kein Platzhalter, die Reihen beginnen unter der Kopfleiste (.home.no-hero) */
    } else if (entries.length) {
      const tr = state.settings.trailer ?? {};
      hero = createHero(entries, {
        autoplay: state.settings.appearance.heroAutoplay,
        // Trailer im Banner: Einstellungen "Trailer automatisch abspielen" und "Auch auf der Startseite"; ohne Netz gar nicht erst versuchen (sonst wartete jede Folie auf den Zeitablauf)
        trailers: tr.autoplay && tr.home !== false && navigator.onLine !== false ? tr : null,
        targets: seriesTargets(nextUp, resume)
      });
      heroHost.append(hero.el);
      if (away) hero.pause(); // schon wieder weg, bevor die Daten da waren: nichts starten
    } else {
      heroHost.append(h('div', { class: 'hero-empty' }));
    }
    if (!soft) refreshGlow(); // Ambient Glow: das Banner steht jetzt (Reichweite von unten, oberer Schein erst ohne Banner)

    // Reihen in der Standardreihenfolge aus HomeRows.defaultOrder (Weiterschauen, Als Naechstes, Top 10, Neuzugaenge je Bibliothek, Favoriten, Filme im Trend);
    // der Nutzer kann sie umordnen und ausblenden (Einstellungen > Startseite, je Profil). Die Reihen von Seerr (Top 10, Filme im Trend) gibt es nur mit
    // Seerr; sie kommen als Platz an ihre Stelle und fuellen sich, sobald Seerr geantwortet hat.
    const builders = new Map();
    const titles = new Map(); // Reihe der Mediathek -> ihre Titel (siehe shownTitles)
    const offer = (id, build, items = null) => {
      builders.set(id, build);
      if (items) titles.set(id, items.map((i) => i.Id).join(','));
    };
    if (resume.length) offer('continue', () => row(t('home.continue'), resume, { variant: 'landscape', onPlay }), resume);
    for (const { view, items } of latestPerLib) {
      if (items.length) offer(`latest:${view.Id}`, () => row(t('home.latestIn', { name: view.Name }), items, { href: `#/library/${view.Id}`, onPlay: onPlaySeries }), items);
    }
    if (nextUp.length) offer('nextUp', () => row(t('home.nextUp'), nextUp, { variant: 'landscape', onPlay }), nextUp);
    if (favorites.length) offer('favorites', () => row(t('home.favorites'), favorites, { onPlay: onPlaySeries }), favorites);
    const contentRows = builders.size;
    let trendSlot = null;
    const topSlots = {};
    const seerrSlots = new Map(); // Meine Anfragen, Merkliste, Entdecken (seerr-rows.js)
    if (state.seerr) {
      offer('trending', () => (trendSlot = h('div', { class: 'trend-slot', hidden: true })));
      for (const id of SEERR_HOME_ROWS) offer(id, () => seerrSlots.set(id, seerrRowSlot(id)).get(id));
      // Top 10 nur mit Titeln der Mediathek: ist sie leer, gibt es nichts zu ordnen. Platzhalter nur beim ersten Laden und nur, wenn Seerr nicht
      // gerade als nicht erreichbar oder abgemeldet bekannt ist
      if (contentRows) {
        const memo = topMemory?.key === topKey() ? topMemory : null;
        const first = !memo && ['connected', 'checking'].includes(seerrState());
        for (const kind of ['movies', 'series']) offer(Rankings.KINDS[kind].row, () => (topSlots[kind] = topSlot(kind, memo, first)));
      }
    }
    const present = HomeRows.defaultOrder(latestPerLib.map((l) => l.view.Id)).filter((id) => builders.has(id));
    const shown = HomeRows.arrangeRows(present, cfg.order, cfg.hidden);
    for (const id of shown) {
      const node = builders.get(id)();
      node.dataset.row = id;
      if (soft && titles.has(id) && shownTitles.get(id) !== titles.get(id)) {
        // Andere Titel (oder die Reihe ist neu): sie beginnt vorn, ihre Karten steigen ein (.rows.settled > .revised im CSS)
        node.classList.add('revised');
        keptScroll.delete(id);
      }
      rows.append(node);
      restoreScroll(node);
    }
    shownTitles = titles;
    loadedOnce = true;
    if (!contentRows) {
      // Nichts aus der Mediathek (und damit auch kein Banner): "Noch nichts da" fuer die ganze Seite; kommt eine Reihe von Seerr, geht der Hinweis
      showPageStatus(el, pageStatus({ symbol: 'film', title: t('home.emptyTitle'), text: t('home.emptyText') }));
      emptyShown = true;
    } else if (!shown.length) {
      // Alles ausgeblendet: der Weg in die Einstellungen, fuer die ganze Seite oder unter dem Banner
      const status = pageStatus({ kind: 'action', symbol: 'settings', title: t('home.allHiddenTitle'), text: t('home.allHiddenText'), action: { label: t('toast.openSettings'), href: '#/settings/home' }, inline: !!hero });
      if (hero) rows.prepend(status);
      else showPageStatus(el, status);
    }
    // Die Startseite steht (Banner und Reihen; die Reihen von Seerr kommen nach): die Startanimation darf laufen (splash.js, Vorlauf). Nach zwei Bildtakten,
    // damit das erste Zeichnen der Seite nicht in die Animation faellt
    if (!soft) requestAnimationFrame(() => requestAnimationFrame(() => document.dispatchEvent(new CustomEvent('home-ready'))));
    if (trendSlot) fillTrending(trendSlot);
    if (Object.keys(topSlots).length) fillTopTen(topSlots);
    // Ausgeblendete Reihen bekommen keinen Platz und fragen Seerr nicht ab
    for (const [id, slot] of seerrSlots) {
      if (!slot.isConnected) continue;
      fillSeerrRow(slot, id, {
        alive: () => !destroyed && mine === loadSeq && slot.isConnected,
        place: (s, sec) => {
          takePlace(s, sec);
          syncEmpty();
        }
      });
    }
  }

  /** Startseite laden; scheitert es, steht der Fehler fuer die ganze Seite da (ohne Banner und Platzhalter), "Erneut versuchen" baut sie neu auf. */
  function start() {
    return load().catch((e) => {
      document.dispatchEvent(new CustomEvent('home-ready')); // auch ein Fehler ist ein fertiger Stand: die Startanimation wartet nicht laenger
      if (destroyed) return;
      hero?.destroy();
      hero = null;
      heroHost.replaceChildren();
      rows.replaceChildren();
      el.classList.add('no-hero');
      showPageStatus(el, pageStatus({ kind: 'failed', text: pageError(e, 'Start'), retry: () => {
        showPageStatus(el, null);
        placeholders();
        return start();
      } }));
      if (e.status === 401) document.dispatchEvent(new CustomEvent('session-expired'));
    });
  }
  start();
  // "Auf diesem Geraet fortsetzen" (Plan P19): fragt die Sitzungen ab, solange die Startseite vorne ist
  const handoff = handoffOffer(el);
  handoff.activate();

  return {
    el,
    deactivate() {
      away = true;
      hero?.pause();
      handoff.deactivate();
    },
    activate() {
      away = false;
      hero?.resume();
      handoff.activate();
      if (stale) {
        stale = false;
        reload();
      }
    },
    /** Der Stand eines Eintrags hat sich geaendert (actions.js itemStateChanged): Weiterschauen, Als Naechstes, Favoriten und die Haken neu vom Server. */
    itemChanged() {
      if (destroyed) return;
      if (away) stale = true;
      else reload();
    },
    /** Die offenen Seiten laden still nach (actions.js contentChanged): wie nach einer Aenderung am Stand, die Reihen bleiben bis zur Antwort stehen. */
    refreshContent() {
      this.itemChanged();
    },
    destroy() {
      destroyed = true;
      hero?.destroy();
      handoff.destroy();
      arrivals.destroy();
    }
  };
}
