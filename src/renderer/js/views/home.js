import { arrange, h, icon } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { api, backdropOf, itemsById, landscapeOf, logoOf, itemHref, seerrApi } from '../api.js';
import { state, updateSettings } from '../state.js';
import { lazyImage, pageScroller, pageStatus, row, showPageStatus, skeletonRow, succeedRow, swapImage, titleOf, toastNotDone } from '../ui.js';
import { fmtDuration, ticksToSec } from '../utils.js';
import { itemStateChanged, playSeries, resumeItem } from '../actions.js';
import { isTv } from '../tv.js';
import { refreshGlow } from '../glow.js';
import { createTrailer } from '../trailer.js';
import { casting } from '../google-cast-state.js';
import { topTenRow } from './top-ten.js';
import { SEERR_HOME_ROWS, buildSeerrRow, loadSeerrRow, savedRequests } from './seerr-rows.js';
import { seerrConnectTip } from './seerr-tip.js';
import { availableHint } from './available-hint.js';
import { revisitSeerr, seerrState } from '../connection.js';
import { pageError } from '../trouble.js';

const Media = window.JCMedia;
const Format = window.JCFormat; // Schreibweisen der Angabenzeilen (src/shared/format.js)
const HomeRows = window.JCHomeRows; // Anpassung der Startseite (src/shared/home-rows.js); Folien im Banner kommen aus den Einstellungen
const Rankings = window.JCRankings; // Top 10 (src/shared/rankings.js)
const HERO_MS = 9000; // so lange bleibt eine Folie ohne Trailer stehen
const HERO_AFTER_TRAILER_MS = 1200; // nach dem Ende eines Trailers noch kurz das Bild, dann geht es weiter
const LATEST_PER_ROW = 30;
const RETRY_MS = 30 * 1000; // blieb beim ersten Laden eine Antwort aus, kommt ihre Reihe nach dieser Zeit nach

/**
 * Was die Startseite zuletzt von den Top 10 wusste, je Profil, Seerr und Zeitraum: steht es schon fest (oder ist das Laden schon einmal gescheitert),
 * baut sich die Startseite ohne Platzhalter auf; Platzhalter gibt es nur beim ersten Laden (sonst erschienen die Reihen nach einem Fehler der Quelle bei
 * jedem Aufbau kurz und verschwaenden wieder). Die Rangfolge selbst merkt sich die Rueckseite (30 min).
 */
let topMemory = null; // { key, result: { window, movies, series } | null }
document.addEventListener('seerr-forgotten', () => (topMemory = null)); // (eine Antwort auf eine Frage von davor heisst RANKINGS_STALE)
let forceTopTen = false; // "Neu laden": auch die Rangfolge neu holen
document.addEventListener('reload-requested', () => (forceTopTen = true));
const topWindow = () => HomeRows.homeConfig(state.settings.home).rankingWindow;
const topKey = () => `${state.activeServerId}|${state.seerr?.url ?? ''}|${topWindow()}`;
const topResult = (r) => (r?.available ? { window: r.window, movies: r.movies ?? [], series: r.series ?? [] } : null);

/**
 * Neuzugaenge einer Bibliothek: `items` fuer ihre Reihe, `featured` fuers Banner. Neue Staffeln und Folgen vertritt dort ihre Serie (HomeRows.bannerItems);
 * alle fehlenden Serien kommen mit einer Anfrage gleich hinter den Neuzugaengen. Ohne Banner fragt niemand nach ihnen. Scheitert nur diese Anfrage, gelten
 * die Serien von vorhin (before: die vorige Antwort), und `failure` nennt den Grund: die Reihe steht trotzdem.
 */
async function loadLatest(view, banner, before) {
  const items = await api.getLatest(view.Id, LATEST_PER_ROW);
  const ids = banner ? HomeRows.bannerSeriesIds(items) : [];
  let series = [];
  let failure = null;
  if (ids.length) {
    try {
      series = await itemsById(ids);
    } catch (e) {
      failure = e;
      series = before?.series ?? [];
    }
  }
  return { view, items, series, featured: HomeRows.bannerItems(items, series), failure };
}

/**
 * Angaben unter dem Logo (Apple-App HeroSlideView.metaLine, Mac): Jahr, Freigabe, Laufzeit, das erste Genre, Bewertung. Ohne Qualitaets-Tags
 * (Build 112: "die qualitaets tags sollen auch nicht da sein"; sie stehen auf Karten und Detailseite) und ohne Staffeln: in "Neueste" nennt der Server als
 * ChildCount, was neu ist, nicht wie viele Staffeln die Serie hat.
 */
function metaLine(item) {
  const bits = [];
  if (item.ProductionYear) bits.push(String(item.ProductionYear));
  if (item.OfficialRating) bits.push(h('span', { class: 'rating-box' }, item.OfficialRating));
  if (item.RunTimeTicks) bits.push(fmtDuration(ticksToSec(item.RunTimeTicks)));
  if (item.Genres?.[0]) bits.push(item.Genres[0]);
  if (Format.score(item.CommunityRating)) bits.push(h('span', { class: 'score' }, icon('star', 14), Format.score(item.CommunityRating)));
  return bits;
}

/**
 * Je Serie die Folge fuer "Abspielen" im Banner (Apple HomeStore.seriesTargets, Build 100): zuerst "Als Naechstes" (angefangene Folgen gehoeren bei
 * Jellyfin dazu), sonst die angefangene aus "Weiterschauen". Fehlt eine Serie in beiden, steht dort "Abspielen", und erst der Klick sucht ihre Folge.
 * Die Folie fragt nichts selbst beim Server.
 */
function seriesTargets(nextUp, resume) {
  const targets = new Map();
  for (const ep of [...nextUp, ...resume]) {
    if (ep.Type === 'Episode' && ep.SeriesId && !targets.has(ep.SeriesId)) targets.set(ep.SeriesId, ep);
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
      itemStateChanged(item);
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
  // Nur das juengste Bild zaehlt: ein noch ausblendendes aelteres bleibt liegen, bis es geht
  const old = [...slide.querySelectorAll(':scope > .hero-bg')].at(-1);
  const next = lazyImage(heroImage(item), { cls: 'hero-bg', eager: true });
  if (old) swapImage(old, next);
  else slide.prepend(next);
  slide.querySelector('.hero-link')?.setAttribute('aria-label', `${t('action.details')}: ${titleOf(item)}`);
  slide.querySelector('.hero-content > :is(.hero-logo, .hero-title)')?.replaceWith(heroHead(item));
  slide.querySelector('.hero-meta')?.replaceChildren(...heroMeta(item));
}

/**
 * Eine Folie des Banners (Apple HeroSlideView, Mac): Bild bis an den oberen Rand, unten links Logo (oder Titel), Angaben und die Knoepfe "Abspielen" und
 * Favorit. Ein Klick auf das Banner oeffnet die Seite des Titels (Build 111: "man soll auf den banner klicken koennen und das i dann weg"); Logo und
 * Angaben lassen den Klick durch, die Knoepfe nehmen ihren eigenen. "Neu in ...", Beschreibung und Tags stehen nicht mehr darin (Build 112), sie stehen
 * auf der Seite des Titels. Fernseher (Fernbedienung, kein Zeiger): wie bisher mit "Neu in ...", Beschreibung und dem Knopf "Details".
 */
function heroSlide(entry, first, targets) {
  const { item, kind } = entry;
  const tv = isTv();
  const playText = h('span', null, playLabel(item, targets));

  const slide = h('article', { class: 'hero-slide', 'data-kind': kind }); // Neues aus Filme oder Serien (sichtbar nur auf dem Fernseher)
  slide._playText = playText; // "Fortsetzen" bzw. "Abspielen", folgt dem Stand (createHero refresh)
  slide.append(lazyImage(heroImage(item), { cls: 'hero-bg', eager: first }), h('div', { class: 'hero-shade' }));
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
            return target ? resumeItem(target) : playSeries(item);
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
 * Titel des Banners (wie die Apple-App, Entscheidung E8): nur Neues aus der Mediathek, Filme und Serien abwechselnd, jeweils die neuesten zuerst, nur mit
 * Hintergrundbild, so viele wie eingestellt. Keine Titel aus Seerr und kein Weiterschauen darin.
 * @param {{view:object, featured:object[]}[]} latest Neuzugaenge je Bibliothek (loadLatest)
 */
function bannerEntries(latest, count) {
  const of = (series) => latest.filter((l) => (l.view.CollectionType === 'tvshows') === series).flatMap((l) => l.featured.filter((i) => backdropOf(i)));
  const movies = of(false);
  const shows = of(true);
  const entries = new Map(); // Kennung -> Eintrag: jeder Titel einmal
  const add = (item, kind) => {
    if (item && entries.size < count && !entries.has(item.Id)) entries.set(item.Id, { item, kind });
  };
  for (let i = 0; i < Math.max(movies.length, shows.length); i++) {
    add(movies[i], 'movies');
    add(shows[i], 'series');
  }
  return [...entries.values()];
}
const titlesOf = (entries) => entries.map((e) => e.item.Id).join();

/**
 * Hero-Banner mit automatischem Wechsel. Mit `trailers` (die Trailer-Einstellungen) spielt die aktive Folie ihren Trailer im Hintergrund ab (wie auf der
 * Detailseite): das Banner bleibt dann stehen, bis der Trailer zu Ende ist, und geht danach weiter. Laesst er sich nicht abspielen, gilt wieder die normale Zeit.
 * `targets`: je Serie die Folge fuer "Abspielen" (seriesTargets); `start`: die erste Folie. Ganz hinausgescrollt ruht das Banner (Apple Build 107,
 * HeroBanner.onScreen): kein Wechsel, kein Trailer, das Bild steht still in seiner Ruhelage; zurueck im Bild beginnt die gezeigte Folie von vorn.
 */
function createHero(entries, { autoplay, trailers, targets: initialTargets, start }) {
  const el = h('section', { class: 'hero', 'aria-roledescription': 'carousel' });
  const targets = new Map(initialTargets); // dieselbe Map fuer alle Folien: refresh setzt den neuen Stand ein
  const slides = entries.map((e, i) => heroSlide(e, i === start, targets));
  const dots = h('div', { class: 'hero-dots', role: 'group', 'aria-label': t('home.heroPages') });
  let index = start;
  let timer = null;
  let hovering = false; // der Zeiger liegt auf dem Banner
  let keyboard = false; // der Fokus kam zuletzt mit der Tastatur in das Banner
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
      volume: state.settings.trailer.volume, // der Regler einer vorigen Folie gilt auch fuer diese
      onVolume: (v) => updateSettings({ trailer: { volume: v } }).catch(() => {}),
      // kein "freier Blick" im Banner: Titel, Angaben und Knoepfe bleiben stehen (nur die Detailseite blendet nach einer Weile aus)
      onDone: (why) => {
        if (why === 'ended') played.add(i);
        if (destroyed || index !== i) return;
        ctl.destroy();
        trailer = null;
        hold = false;
        schedule(why === 'ended' ? HERO_AFTER_TRAILER_MS : HERO_MS);
      }
    });
    trailer = ctl;
    ctl.mountControls(slides[i].querySelector('.hero-actions')); // Ton-Knopf am Ende der Knopfleiste
  }

  const dotEls = entries.map((_, i) => h('button', { class: 'dot', type: 'button', 'aria-label': t('home.heroPage', { n: i + 1, count: entries.length }), onclick: () => go(i) }, h('i')));
  el.append(...slides);
  // Die Punkte nur mit mehr als einer Folie (Apple HeroBanner: rechts in der Reihe der Knoepfe)
  if (slides.length > 1) {
    dots.append(...dotEls);
    el.append(dots);
  }

  /** Bedient der Nutzer das Banner? Mit dem Zeiger oder der Tastatur darauf wechselt es nicht: der Knopf darunter waere sonst ploetzlich der eines anderen Titels. */
  const inUse = () => hovering || (keyboard && el.contains(document.activeElement));
  /** Von selbst zur naechsten Folie nach ms. Der Balken im Punkt zeigt die normale Zeit. */
  function schedule(ms = HERO_MS) {
    clearTimeout(timer);
    const runs = autoplay && slides.length > 1 && !hold && !away && !paused && !destroyed && !inUse();
    dotEls.forEach((d, i) => d.classList.toggle('run', runs && ms === HERO_MS && i === index));
    if (runs) timer = setTimeout(() => go((index + 1) % slides.length), ms);
  }
  function go(i) {
    stopTrailer();
    index = i;
    const again = !!trailers && !played.has(i) && !away && !casting(); // ein schon gespielter Trailer laeuft in diesem Besuch nicht noch einmal
    hold = again; // bis sich zeigt, ob die Folie einen Trailer hat und ob er laeuft
    if (again) startTrailer(i);
    slides.forEach((s, k) => {
      s.classList.toggle('active', k === i);
      s.setAttribute('aria-hidden', String(k !== i));
      // Eine Folie, die ausblendet oder verdeckt ist, nimmt nichts mehr an (Fokus, Klick), auch waehrend sie noch sichtbar verblasst (Plan P23, B3)
      s.inert = k !== i;
    });
    dotEls.forEach((d, k) => {
      d.classList.toggle('on', k === i);
      d.setAttribute('aria-current', String(k === i));
    });
    // Balken der aktiven Markierung neu starten
    for (const d of dotEls) d.classList.remove('run');
    void el.offsetWidth;
    schedule();
  }
  el.addEventListener('pointerenter', () => {
    hovering = true;
    schedule();
  });
  el.addEventListener('pointerleave', () => {
    hovering = false;
    schedule();
  });
  // Auf dem Fernseher liegt der Fokus fast immer hier; dort wechselt das Banner weiter (tv.js fuehrt ihn mit)
  el.addEventListener('focusin', (e) => {
    keyboard = !isTv() && e.target.matches(':focus-visible');
    schedule();
  });
  el.addEventListener('focusout', () => schedule());
  go(start);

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
    titles: titlesOf(entries),
    shownId: () => entries[index].item.Id,
    /** Bedient der Nutzer das Banner oder laeuft darin ein Trailer? Dann bekommt es noch keine anderen Titel. */
    engaged: () => inUse() || slides[index].classList.contains('has-trailer'),
    /**
     * Neuer Stand der Eintraege (Neu laden nach einer Aenderung, Live-Aktualisierung): die Beschriftung von Abspielen/Fortsetzen (mit den Folgen der Serien
     * aus den neuen Reihen), das Herz und, wenn der Server ihn anders zeigt, Bild, Logo, Titel und Angaben (Apple 118.1; bis 1.2.85 nur der Spielstand).
     * Das Banner selbst bleibt (Folien, Trailer).
     */
    refresh(byId, nextTargets) {
      targets.clear();
      for (const [k, v] of nextTargets) targets.set(k, v);
      entries.forEach((e, i) => {
        const fresh = byId.get(e.item.Id);
        if (fresh) {
          const changed = Media.faceKey(fresh) !== Media.faceKey(e.item);
          Object.assign(e.item, fresh); // dieselbe Instanz: Knoepfe und Herz der Folie lesen sie
          if (changed) repaintHeroFace(slides[i], e.item);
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
      hovering = false; // die Seite ging unter dem Zeiger weg, sein Verlassen meldete niemand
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

/**
 * Die Startseite: das Banner, darunter die Reihen in der Reihenfolge des Nutzers (HomeRows). Sie laedt oft neu (nach einem Film, einer Anfrage, der Rueckkehr
 * in die App) und bewegt sich dabei nicht: was gleich bleibt, wird nicht angefasst, was der Nutzer sieht, bleibt an seiner Stelle (holdView, succeedRow), und
 * was nicht antwortet, behaelt seinen letzten Stand.
 */
export function homeView() {
  const el = h('div', { class: 'page home', 'data-glow': 'home' }); // Ambient Glow der Startseite (glow.js)
  const heroHost = h('div', { class: 'hero-host' });
  const rows = h('div', { class: 'rows' });
  // Hinweis "Seerr verbinden" (Apple-App Build 94): je Profil einmal, nur ohne Seerr (seerr-tip.js); an derselben Stelle mit Seerr "Neu verfügbar" (Apple
  // 116.11, available-hint.js), sie stehen nie zugleich
  const arrivals = availableHint();
  el.append(heroHost, rows, h('div', { class: 'home-hints' }, seerrConnectTip(), arrivals.el));

  let hero = null;
  let destroyed = false;
  let stands = false; // die Startseite steht: von da an laedt sie still nach, vorher gibt es Platzhalter oder den Fehler
  let away = false; // sie liegt gerade im Speicher des Routers (nicht im Bild)
  let stale = false; // waehrenddessen hat sich etwas geaendert: bei der Rueckkehr neu laden
  let nothing = false; // die Mediathek hat nichts zu zeigen
  let owed = false; // Seerr antwortet nicht (oder nicht mehr mit dieser Anmeldung): steht die Verbindung wieder, kommen seine Reihen nach
  let retry = null; // Zeitgeber fuer Reihen, die beim ersten Laden fehlten (RETRY_MS)
  const known = new Map(); // was jede Abfrage der Mediathek zuletzt geliefert hat: scheitert sie beim Neuladen, gilt das weiter
  const onPlay = (item) => resumeItem(item);
  const onPlaySeries = (item) => playSeries(item);

  // ---------- Reihen an ihrem Platz ----------

  /**
   * Eine Reihe traegt ihre Kennung (data-row) und in _shown, was sie zeigt: aendert sich daran nichts, bleibt sie stehen. Eine Reihe von Seerr hat einen Platz,
   * auch solange sie nichts zu zeigen hat (verborgen, _shown leer).
   */
  const rowNode = (id) => [...rows.children].find((r) => r.dataset.row === id);
  const mark = (node, id, shown) => {
    node.dataset.row = id;
    node._shown = shown;
    return node;
  };
  const emptyPlace = (id) => mark(h('div', { hidden: true }), id, '');

  /**
   * Was im Bild ist, bleibt stehen, wenn sich darueber etwas aendert (eine Reihe kommt, geht oder wird hoeher; Apple 140.8): misst vorher und liefert das
   * Nachfuehren fuer danach. Es zaehlt die oberste Reihe, deren Karten unter der Kopfleiste zu sehen sind (nicht nur ihr leerer unterer Rand), und geht
   * diese selbst, die naechste, die bleibt. Chromium haelt den Inhalt selbst nur fest, wenn sein eigener Anker unter der Aenderung liegt, und nimmt als
   * Anker auch einen solchen Rest: dann bliebe die Reihe darueber stehen, und alles Sichtbare rutschte weg.
   */
  function holdView() {
    const view = pageScroller();
    if (!view?.scrollTop || !rows.isConnected) return () => {};
    const line = document.querySelector('.topbar')?.getBoundingClientRect().bottom ?? view.getBoundingClientRect().top;
    const tops = new Map();
    for (const r of rows.children) {
      if (r.dataset.row && !r.hidden && (r.querySelector('.scroller > *') ?? r).getBoundingClientRect().bottom > line) tops.set(r.dataset.row, r.getBoundingClientRect().top);
    }
    return () => {
      const id = [...tops.keys()].find((k) => rowNode(k)?.hidden === false);
      if (id === undefined) return;
      const shift = rowNode(id).getBoundingClientRect().top - tops.get(id);
      if (Math.abs(shift) >= 1) view.scrollBy({ top: shift, behavior: 'instant' });
    };
  }

  /** Setzt eine Reihe von Seerr an ihren Platz (emptyPlace: sie hat nichts zu zeigen). */
  function putRow(next) {
    const old = rowNode(next.dataset.row);
    const settle = holdView();
    const done = succeedRow(old, next);
    old.replaceWith(next);
    done();
    settle();
    syncEmpty();
  }

  /** "Noch nichts da" fuer die ganze Seite, wenn die Mediathek nichts zu zeigen hat; kommt eine Reihe von Seerr dazu, geht der Hinweis (wie die Apple-App). */
  function syncEmpty() {
    if (!nothing) return;
    const bare = [...rows.children].every((r) => r.hidden);
    if (bare !== !!el.querySelector(':scope > .page-status')) showPageStatus(el, bare ? pageStatus({ symbol: 'film', title: t('home.emptyTitle'), text: t('home.emptyText') }) : null);
  }

  // ---------- Reihen von Seerr ----------

  const kindOf = (id) => Object.keys(Rankings.KINDS).find((kind) => Rankings.KINDS[kind].row === id);
  /** Eine Top-10-Reihe aus einem Ergebnis, ohne passende Titel nur ihr Platz. */
  function topRow(id, result) {
    const items = result?.[kindOf(id)] ?? [];
    if (!items.length) return emptyPlace(id);
    return mark(topTenRow(kindOf(id), { items, caption: Rankings.caption(result.window, getLocale()), onPlay }), id, JSON.stringify([result.window, items]));
  }

  /** Eine der uebrigen Reihen von Seerr mit diesen Titeln, ohne Titel nur ihr Platz. */
  const seerrRow = (id, list) => (list.length ? mark(buildSeerrRow(id, list), id, list) : emptyPlace(id));

  /**
   * Platz einer Reihe von Seerr, bis er antwortet; die Startseite wartet nie darauf. Die Top 10 (rankings.js, wie RankingStore der Apple-App) stehen gleich mit
   * dem Stand von vorhin da, beim ersten Laden als Platzhalter (nur, wenn Seerr nicht gerade als unerreichbar bekannt ist), ebenso "Meine Anfragen", auch nach
   * dem Start der App (seerr-rows.js). Wem das Gemerkte gehoert, entscheidet sich erst hier. Ist die Anmeldung abgelaufen, steht nichts davon da.
   */
  function seerrPlace(id) {
    if (seerrState() === 'unauthorized') return emptyPlace(id);
    if (id === HomeRows.MY_REQUESTS) return seerrRow(id, savedRequests());
    if (!kindOf(id)) return emptyPlace(id);
    if (topMemory?.key === topKey()) return topRow(id, topMemory.result);
    if (!['connected', 'checking'].includes(seerrState())) return emptyPlace(id);
    return mark(topTenRow(kindOf(id), { loading: true, caption: Rankings.caption(topWindow(), getLocale()) }), id, null);
  }

  let topFills = 0; // juengste Frage nach den Top 10; eine aeltere Antwort zaehlt nicht mehr
  /** Gleicht die Top 10 mit der Rueckseite ab. Scheitert es, bleibt, was dasteht; nur Platzhalter gehen, und beim naechsten Aufbau kommen keine mehr. */
  async function fillTopTen() {
    if (!HomeRows.RANKING_ROWS.some(rowNode)) return;
    const mine = ++topFills;
    const key = topKey();
    const force = forceTopTen;
    forceTopTen = false;
    // Sie kamen nicht. Ohne Verbindung kommen sie mit ihr nach
    const missed = () => {
      if (seerrState() !== 'connected') owed = true;
    };
    try {
      const now = await seerrApi.topTen({ window: topWindow(), force });
      if (now.failure) missed();
      topMemory = { key, result: topResult(now) };
    } catch (e) {
      if (e?.code === 'RANKINGS_STALE') return; // gehoert zu einem vorigen Profil oder Konto
      missed();
      if (topMemory?.key !== key) topMemory = { key, result: null };
    }
    if (destroyed || mine !== topFills) return;
    if (away) return void (stale = true);
    for (const id of HomeRows.RANKING_ROWS) {
      const next = topRow(id, topMemory.result);
      if (rowNode(id) && rowNode(id)._shown !== next._shown) putRow(next);
    }
  }

  let seerrFills = 0;
  /**
   * Gleicht die uebrigen Reihen von Seerr ab (Meine Anfragen, Merkliste, Trend, Entdecken; seerr-rows.js merkt sich ihre Listen eine Weile). Ausgeblendete haben
   * keinen Platz und fragen nicht. Verglichen wird mit dem Stand, den die Karten jetzt zeigen: eine Anfrage hat ihn auf der Karte schon geaendert (request-card.js).
   */
  function fillSeerrRows() {
    const mine = ++seerrFills;
    for (const id of SEERR_HOME_ROWS) {
      if (!rowNode(id)) continue;
      loadSeerrRow(id).then(
        (list) => {
          if (destroyed || mine !== seerrFills) return;
          if (away) return void (stale = true);
          const old = rowNode(id);
          if (!old || JSON.stringify(old._shown || []) === JSON.stringify(list)) return;
          putRow(seerrRow(id, list));
        },
        // Gescheitert: was dasteht, bleibt. Ohne Verbindung kommt die Reihe mit ihr nach (nach einem Wechsel der Adresse fragt schon seerrChanged noch einmal);
        // stand sie eben noch, sieht die App nach (connection.js askSeerr)
        () => {
          if (seerrState() !== 'connected') owed = true;
        }
      );
    }
  }

  /**
   * Alle Reihen von Seerr. Antwortete er zuletzt nicht, sieht die App erst nach; antwortet er wieder, geht es von selbst weiter (onSeerr). Die Top 10 fragt sie
   * auch dann ab: was gesehen ist und wo man stehen blieb, weiss der Server.
   */
  function fillSeerr() {
    if (seerrState() !== 'unauthorized') fillTopTen();
    owed = true;
    revisitSeerr(() => {
      owed = false;
      fillSeerrRows();
    });
  }

  /**
   * Die Verbindung zu Seerr hat einen neuen Stand. Abgelaufene oder abgelehnte Anmeldung: seine Reihen gehen, und eine Antwort, die noch unterwegs ist, bringt sie
   * nicht zurueck. Nicht erreichbar: was dasteht, bleibt. Wieder verbunden: was ausblieb, kommt nach.
   */
  function onSeerr() {
    const now = seerrState();
    if (now === 'unauthorized') {
      topFills++;
      seerrFills++;
      for (const id of [...HomeRows.RANKING_ROWS, ...SEERR_HOME_ROWS]) if (rowNode(id)?.hidden === false) putRow(emptyPlace(id));
    }
    if (['unauthorized', 'unreachable', 'failed'].includes(now)) owed = true;
    else if (now === 'connected' && owed) {
      if (away) stale = true;
      else fillSeerr();
    }
  }
  document.addEventListener('connection-state', onSeerr);

  /** Seerr antwortet unter der anderen Adresse. Die Frage nach den Top 10 wartete sonst bei der ersten bis zum Ende ihrer Frist (uebrige Reihen: seerrChanged). */
  function onAddress({ detail }) {
    if (detail.service !== 'seerr' || detail.kind !== 'failover') return;
    if (away) stale = true;
    else fillTopTen();
  }
  document.addEventListener('address-changed', onAddress);

  // ---------- Laden ----------

  /** Setzt das Banner mit diesen Titeln ein (ohne Titel keines). Stand schon eines da, geht es mit dessen gezeigtem Titel weiter. */
  function placeHero(entries, targets) {
    const shown = hero?.shownId();
    hero?.destroy();
    const trailers = state.settings.trailer ?? {};
    hero = entries.length
      ? createHero(entries, {
          autoplay: state.settings.appearance.heroAutoplay,
          // Trailer im Banner: Einstellungen "Trailer automatisch abspielen" und "Auch auf der Startseite"; ohne Netz gar nicht erst versuchen (sonst wartete jede Folie auf den Zeitablauf)
          trailers: trailers.autoplay && trailers.home !== false && navigator.onLine !== false ? trailers : null,
          targets,
          start: Math.max(0, entries.findIndex((e) => e.item.Id === shown))
        })
      : null;
    if (away) hero?.pause(); // schon wieder weg, bevor die Daten da waren: nichts starten
    heroHost.replaceChildren(...(hero ? [hero.el] : []));
    refreshGlow(); // Ambient Glow: das Banner steht jetzt (Reichweite von unten, oberer Schein erst ohne Banner)
  }

  let loads = 0; // juengstes Laden: ein ueberholtes (zwei Aenderungen kurz hintereinander) setzt nichts mehr ein
  /**
   * Holt den Stand des Servers und setzt ein, was sich geaendert hat. Wirft, wenn keine einzige Abfrage der Mediathek durchkam, und beim ersten Laden auch,
   * wenn neben einer gescheiterten nur leere Antworten kamen.
   */
  async function load() {
    const mine = ++loads;
    const cfg = HomeRows.homeConfig(state.settings.home); // Anpassung der Startseite (Einstellungen > Startseite, je Profil)
    const libs = HomeRows.rowLibraries(state.views);
    const fresh = new Map();
    let failure = null;
    const ask = (id, run) =>
      run().then(
        (answer) => {
          fresh.set(id, answer);
          failure ??= answer.failure ?? null; // nur ein Teil fehlt (loadLatest)
        },
        (e) => (failure ??= e)
      );
    // Alles zugleich: die Startseite wartet nur auf die langsamste Abfrage. Kennt die Oberflaeche noch keine Top 10 (Start der App), fragt sie die Rueckseite
    // nach den gemerkten aus ihrer Ablage, ohne Anfrage an einen Server: die Reihen stehen damit sofort da statt als Platzhalter (Apple 145.22)
    const key = topKey();
    const [remembered] = await Promise.all([
      state.seerr && topMemory?.key !== key ? window.jc.topTenRemembered({ window: topWindow() }).catch(() => null) : null,
      ask('continue', () => api.getResume(16)),
      ask('nextUp', () => api.getNextUp(16)),
      ask('favorites', () => api.getItems({ filters: 'IsFavorite', recursive: true, includeItemTypes: 'Movie,Series', limit: 20, sortBy: 'DateCreated', sortOrder: 'Descending' }).then((r) => r.Items ?? [])),
      ...libs.map((v) => ask(`latest:${v.Id}`, () => loadLatest(v, cfg.hero, known.get(`latest:${v.Id}`))))
    ]);
    if (destroyed || mine !== loads) return;
    if (away && stands) return void (stale = true); // nicht im Bild: eingesetzt wird bei der Rueckkehr, die Reihen verloeren sonst ihre Stelle
    if (!fresh.size) throw failure;
    if (remembered?.available && topMemory?.key !== key) topMemory = { key, result: topResult(remembered) };
    for (const [id, answer] of fresh) known.set(id, answer);
    // Noch nie ein Titel und eine Antwort fehlt: "Noch nichts zu sehen" waere geraten
    if (failure && !stands && ![...known.values()].some((a) => (a.items ?? a).length)) throw failure;
    const [resume, nextUp, favorites] = ['continue', 'nextUp', 'favorites'].map((id) => known.get(id) ?? []);
    const latest = libs.map((v) => known.get(`latest:${v.Id}`)).filter(Boolean);

    // Banner: mit denselben Titeln bleibt es stehen und folgt nur ihrem Stand, sonst zeigt es die neuen (nicht, waehrend der Nutzer es bedient oder ein
    // Trailer laeuft: dann beim naechsten Laden)
    if (cfg.hero) {
      const entries = bannerEntries(latest, cfg.heroSlides);
      const targets = seriesTargets(nextUp, resume);
      if (hero && (hero.titles === titlesOf(entries) || hero.engaged())) hero.refresh(new Map(latest.flatMap((l) => l.featured).map((i) => [i.Id, i])), targets);
      else placeHero(entries, targets);
    }
    el.classList.toggle('no-hero', !hero);

    // Reihen: die der Mediathek, soweit sie Titel haben; mit Seerr seine Reihen (Top 10 nur mit Titeln der Mediathek, sonst gibt es nichts zu ordnen).
    // Geordnet wird ueber alle, gefiltert danach (Apple HomeStore.arrange): so steht jede dort, wo sie auch unter "Reihen" in den Einstellungen steht
    const library = new Map();
    const offer = (id, title, items, options) => items.length && library.set(id, { title, items, options });
    offer('continue', t('home.continue'), resume, { variant: 'landscape', onPlay });
    offer('nextUp', t('home.nextUp'), nextUp, { variant: 'landscape', onPlay });
    for (const { view, items } of latest) offer(`latest:${view.Id}`, t('home.latestIn', { name: view.Name }), items, { href: `#/library/${view.Id}`, onPlay: onPlaySeries });
    offer('favorites', t('home.favorites'), favorites, { onPlay: onPlaySeries });
    const seerr = new Set(state.seerr ? [...(library.size ? HomeRows.RANKING_ROWS : []), ...SEERR_HOME_ROWS] : []);
    const shown = HomeRows.arrangeRows(HomeRows.defaultOrder(libs.map((v) => v.Id)), cfg.order, cfg.hidden).filter((id) => library.has(id) || seerr.has(id));
    const finish = [];
    const nodes = shown.map((id) => {
      const old = rowNode(id);
      if (seerr.has(id)) return old ?? seerrPlace(id);
      const { title, items, options } = library.get(id);
      const content = JSON.stringify([title, items]);
      if (old?._shown === content) return old;
      const next = mark(row(title, items, options), id, content);
      if (old) finish.push(succeedRow(old, next));
      return next;
    });
    // Alles ausgeblendet: der Weg in die Einstellungen, unter dem Banner oder fuer die ganze Seite
    const hint = library.size && !shown.length ? pageStatus({ kind: 'action', symbol: 'settings', title: t('home.allHiddenTitle'), text: t('home.allHiddenText'), action: { label: t('toast.openSettings'), href: '#/settings/home' }, inline: !!hero }) : null;
    if (hint && hero) nodes.push(hint);
    const settle = holdView();
    arrange(rows, nodes);
    for (const done of finish) done();
    settle();
    showPageStatus(el, hero ? null : hint);
    nothing = !library.size;
    syncEmpty();

    if (!stands) {
      stands = true;
      if (failure) retry = setTimeout(reload, RETRY_MS);
      // Die Startseite steht (Banner und Reihen; die Reihen von Seerr kommen nach): die Startanimation darf laufen (splash.js, Vorlauf). Nach zwei Bildtakten,
      // damit das erste Zeichnen der Seite nicht in die Animation faellt
      requestAnimationFrame(() => requestAnimationFrame(() => document.dispatchEvent(new CustomEvent('home-ready'))));
    }
    fillSeerr();
  }

  /** Laedt. Scheitert es, bleibt die Startseite, wie sie ist; stand sie noch nie, steht der Fehler fuer die ganze Seite da. */
  const run = () =>
    load().catch((e) => {
      if (!stands) {
        document.dispatchEvent(new CustomEvent('home-ready')); // auch ein Fehler ist ein fertiger Stand: die Startanimation wartet nicht laenger
        heroHost.replaceChildren();
        rows.replaceChildren();
        el.classList.add('no-hero');
        showPageStatus(el, pageStatus({ kind: 'failed', text: pageError(e, 'Start'), retry: () => { const done = start(); refreshGlow(); return done; } }));
        refreshGlow(); // der Platz des Banners ist fort: der Schein reicht so hoch wie auf den anderen Seiten
      }
    });

  /** Beginnt mit Platzhaltern (beim ersten Aufbau und mit "Erneut versuchen"); ohne Banner auch keiner dafuer. */
  function start() {
    const banner = HomeRows.homeConfig(state.settings.home).hero;
    showPageStatus(el, null);
    heroHost.replaceChildren(...(banner ? [h('div', { class: 'hero hero-skeleton' }, h('div', { class: 'sk' }))] : []));
    rows.replaceChildren(skeletonRow('poster', 9), skeletonRow('landscape', 5));
    el.classList.toggle('no-hero', !banner);
    return run();
  }

  let queued = false;
  /** Laedt still nach; mehrere Anlaesse zugleich (Rueckkehr auf die Seite, geaenderter Eintrag) sind ein Laden. */
  function reload() {
    if (away) stale = true;
    if (away || queued) return;
    queued = true;
    queueMicrotask(() => {
      queued = false;
      if (!destroyed) run();
    });
  }

  start();

  return {
    el,
    deactivate() {
      away = true;
      hero?.pause();
    },
    activate() {
      away = false;
      hero?.resume();
      if (!stale) return;
      stale = false;
      reload();
    },
    /** Der Stand eines Eintrags hat sich geaendert (actions.js itemStateChanged): Weiterschauen, Als Naechstes, Favoriten und die Haken neu vom Server. */
    itemChanged: reload,
    /** Die offenen Seiten laden still nach (actions.js contentChanged). */
    refreshContent: reload,
    /** Bei Seerr hat sich etwas geaendert (eine Anfrage): nur seine Reihen, und nur im Bild (sonst mit der Rueckkehr). */
    seerrChanged() {
      if (away) stale = true;
      else fillSeerrRows();
    },
    destroy() {
      destroyed = true;
      clearTimeout(retry);
      document.removeEventListener('connection-state', onSeerr);
      document.removeEventListener('address-changed', onAddress);
      hero?.destroy();
      arrivals.destroy();
    }
  };
}
