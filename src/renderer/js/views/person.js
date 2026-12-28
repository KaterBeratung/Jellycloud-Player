import { arrange, h } from '../dom.js';
import { t, getLocale } from '../i18n.js';
import { state } from '../state.js';
import { api, imgUrl, seerrApi, tmdbImage } from '../api.js';
import { askCards, initialsOf, lazyImage, moreButton, pageStatus, row, showsCards, skeletonRow, succeedRow } from '../ui.js';
import { playItem } from '../actions.js';
import { seerrState } from '../connection.js';
import { seerrExpired, seerrStatus } from '../seerr-status.js';
import { requestCard, showStatuses } from './request-card.js';
import { roleText, takeKnownPerson } from './cast-row.js';
import { pageError } from '../trouble.js';

const Person = window.JCPerson; // Lebensdaten, Reihen, Abgleich (src/shared/person.js)

const libraryImage = (p) => (p?.ImageTags?.Primary ? { url: imgUrl(p.Id, 'Primary', { w: 420, tag: p.ImageTags.Primary }), hash: null } : null);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Personen, deren Angaben der Server in dieser Sitzung schon nachladen sollte (einmal je Person, nicht bei jedem Besuch). */
const refreshAsked = new Set();

/**
 * Seite einer Person (wie PersonView der Apple-App): Foto oder Initialen, Name, Lebensdaten, Zahl der Titel der Mediathek, Biografie; darunter die Titel der
 * Mediathek (Filme, Serien, Folgen mit Gastrollen) und, mit Seerr, die uebrige Filmografie mit dem Stand jedes Titels ("Weitere Filme", "Weitere Serien",
 * "Hinter der Kamera").
 * Eine Seite fuer beide Wege: #/person/<Kennung> (Besetzung eines Titels der Mediathek) und #/person/tmdb/<Nummer> (Besetzung eines Seerr-Titels). Verbunden werden
 * die Quellen nur ueber die TMDB-Nummer der Person, nie ueber ihren Namen. Fehlen der Mediathek Biografie und Daten, ergaenzt Seerr sie; ein Administrator bittet
 * den Server ausserdem einmal, sie nachzuladen (Jellyfin holt sie erst bei Bedarf).
 */
export function personView({ id = null, tmdb: tmdbParam = null }) {
  const route = id ? { library: id } : { seerr: Number(tmdbParam) };
  const known = takeKnownPerson(Person.routeKey(route)); // was die Besetzung schon wusste (Name, Bild): sofort zeigen
  const el = h('div', { class: 'page person-page', 'data-glow': 'movies' }); // Hintergrund wie die Mediatheken (Ambient Glow des Bereichs Filme)

  let profile = null;
  let items = [];
  let filmography = null;
  let personTmdb = route.seerr ?? null;
  let loaded = false;
  let loadError = null;
  let destroyed = false;
  let generation = 0;

  const name = () => profile?.name || known?.name || '';

  // ---------- Kopf ----------
  const photo = h('div', { class: 'person-photo' });
  const nameEl = h('h1', { class: 'person-name' });
  const factsEl = h('div', { class: 'person-facts' });
  const badge = h('span', { class: 'person-badge', hidden: true });
  const head = h('section', { class: 'person-head' }, photo, h('div', { class: 'person-info' }, nameEl, factsEl, badge));
  const bioText = h('p', { class: 'overview' });
  const bioMore = moreButton(bioText);
  const bio = h('section', { class: 'person-bio', hidden: true }, h('h2', null, t('person.biography')), bioText, bioMore.el);
  const content = h('div', { class: 'person-rows' });
  el.append(head, bio, content);

  let shownPhoto = undefined;
  function paintPhoto(image) {
    const k = image?.url ?? '';
    if (k !== shownPhoto) {
      shownPhoto = k;
      // Ohne Foto die Initialen wie in der Besetzung, nicht das Film-Symbol
      const box = lazyImage(image, { cls: 'person-photo-img', eager: true });
      box.append(h('span', { class: 'initial', 'aria-hidden': 'true' }));
      const old = photo.lastElementChild;
      const img = box.querySelector('img');
      if (old && img && !old.classList.contains('noimg')) {
        // Das schaerfere Bild (Seite statt Besetzung) legt sich darueber; das alte geht erst, wenn das neue da ist (kein leerer Augenblick)
        img.addEventListener('load', () => photo.querySelectorAll('.person-photo-img').forEach((b) => b !== box && b.remove()), { once: true });
        img.addEventListener('error', () => box.remove(), { once: true });
        photo.append(box);
      } else {
        photo.replaceChildren(box);
      }
    }
    for (const s of photo.querySelectorAll('.initial')) s.textContent = initialsOf(name());
  }

  function paintBio(text) {
    if (bioText.textContent === text && !bio.hidden === !!text) return;
    bioText.textContent = text;
    bio.hidden = !text;
    bioMore.reset();
  }

  // ---------- Reihen ----------
  /** Je Reihe ihr Element und was sie zeigt: aendert sich daran nichts, bleibt sie stehen (sonst ruckelte beim Nachladen der Filmografie die ganze Seite). */
  let rowEls = new Map(); // Reihe -> { sig, el, done }; sig: die Titel einer Reihe von Seerr
  let statusEl = null;
  let statusSig = '';
  const skeleton = skeletonRow('poster', 8);

  /** Unter dem Titel einer Karte der Filmografie: Jahr und Rolle bzw. Aufgabe (ohne Rolle die Art). */
  const creditLine = (c) => [c.year, roleText(c.roles) || t(`seerr.${c.mediaType}`)].filter(Boolean).join(' · ');

  function rowEntry(r) {
    const library = r.kind === 'library';
    const id = `${r.kind}:${r.key}`;
    const have = rowEls.get(id);
    const sig = library ? '' : r.credits.map((c) => `${c.mediaType}-${c.id}`).join(); // der Stand eines Titels bei Seerr aendert nur seine Karte
    if (have && (library ? showsCards(have.el, r.items) : have.sig === sig)) return [id, have];
    const title = t(`person.row.${r.key}`);
    const el = library
      ? row(title, r.items, { variant: r.thumbs ? 'landscape' : 'poster', onPlay: (it) => playItem({ itemId: it.Id, resume: true }) })
      : row(title, r.credits, { render: (c, i) => requestCard(c, i, { detail: creditLine(c) }) });
    return [id, { sig, el, done: have ? succeedRow(have.el, el) : null }];
  }

  function paintRows() {
    if (!loaded) return arrange(content, [skeleton]);
    const list = Person.rows({ items, filmography });
    rowEls = new Map(list.map(rowEntry));
    const nodes = [...rowEls.values()].map((entry) => entry.el);
    // Nichts da, oder die Titel der Mediathek fehlen (dann steht der Grund ueber dem, was Seerr kennt)
    if (loadError || !list.length) {
      const inline = !!name() || list.length > 0; // steht sonst nichts da (unbekannte Person), gilt der Fehler der ganzen Seite: in ihrer Mitte
      // Ohne Seerr oder mit abgelaufener Anmeldung hilft kein neuer Versuch: der Hinweis fuehrt in die Einstellungen, danach laedt die Seite selbst
      const off = loadError && route.seerr && ['none', 'unauthorized'].includes(seerrState()) ? seerrState() : '';
      const sig = loadError ? `error:${inline}:${off}:${loadError}` : `${filmography ? 'all' : 'lib'}:${name()}`;
      if (sig !== statusSig || !statusEl) {
        statusSig = sig;
        statusEl = off
          ? seerrStatus('Person', { inline })
          : loadError
          ? pageStatus({ kind: 'failed', title: t('person.failed'), text: loadError, retry: load, inline })
          : h('p', { class: 'person-empty' }, t(filmography ? 'person.emptyAll' : 'person.emptyLibrary', { name: name() }));
      }
      nodes.unshift(statusEl);
    }
    arrange(content, nodes);
    for (const entry of rowEls.values()) {
      entry.done?.();
      entry.done = null;
    }
    showStatuses(list.flatMap((r) => r.credits ?? []));
  }

  function paint() {
    if (destroyed) return;
    // Ohne Namen (unbekannte Person, direkt aufgerufen) kein leerer Kopf ueber dem Hinweis
    head.hidden = loaded && !name();
    nameEl.textContent = name();
    paintPhoto(profile?.image ?? known?.image ?? null);
    factsEl.replaceChildren(...Person.facts(profile, { lang: getLocale() }).map((f) => h('p', { class: 'person-fact' }, f)));
    const b = loaded ? Person.libraryBadge(items, getLocale()) : null;
    badge.textContent = b ?? '';
    badge.hidden = !b;
    paintBio(profile?.biography ?? '');
    paintRows();
  }

  // ---------- Laden ----------
  /** Person der Mediathek: Angaben und Titel von Jellyfin; dazu, mit Seerr und einer TMDB-Nummer der Person, die uebrige Filmografie und was der Mediathek fehlt. */
  async function loadFromLibrary(stale) {
    const titles = askCards(() => api.getPersonItems(route.library)).catch((error) => ({ error }));
    const [p, list] = await Promise.all([api.getPerson(route.library).catch((error) => ({ error })), titles]);
    if (stale()) return;
    const person = p?.error ? null : p;
    if (person) profile = Person.fillGaps(Person.fromLibrary(person, libraryImage(person)), profile);
    if (Array.isArray(list)) items = list;
    // Was schon dasteht, bleibt bei einem Fehler stehen; ohne Namen oder ohne die Titel sagt die Seite, dass etwas fehlt
    const lost = (!name() && p?.error) || (!items.length && list?.error);
    loadError = lost ? pageError(lost, 'Person') : null;
    loaded = true;
    paint();
    if (!person) return;
    personTmdb = Number(Person.tmdbOf(person)) || null;
    const extras = loadSeerrExtras(stale);
    // Keine Biografie und keine Daten: einmal nachladen lassen (nur mit Rechten eines Administrators), dann neu lesen; der Server fragt dafuer TMDB
    if (state.isAdmin && !person.Overview && !person.PremiereDate && !refreshAsked.has(person.Id)) {
      refreshAsked.add(person.Id);
      if (await api.refreshPerson(person.Id).catch(() => false)) {
        for (let i = 0; i < 8 && !stale(); i++) {
          await sleep(1500);
          const fresh = stale() ? null : await api.getPerson(person.Id).catch(() => null);
          if (stale()) break;
          if (fresh && (fresh.Overview || fresh.PremiereDate)) {
            profile = Person.fillGaps(Person.fromLibrary(fresh, libraryImage(fresh)), profile);
            paint();
            break;
          }
        }
      }
    }
    await extras;
  }

  /** Ergaenzt die Seite aus Seerr: die Filmografie, und Biografie, Daten und Bild nur, wo sie fehlen. Ohne Seerr oder ohne Nummer der Person geschieht nichts. */
  async function loadSeerrExtras(stale) {
    if (!state.seerr || !personTmdb) return;
    const [credits, sp] = await Promise.all([seerrApi.seerrFilmography(personTmdb).catch(() => null), Person.hasGaps(profile) ? seerrApi.seerrPerson(personTmdb).catch(() => null) : null]);
    if (stale()) return;
    if (credits) filmography = credits;
    if (sp && profile) profile = Person.fillGaps(profile, Person.fromSeerr(sp, tmdbImage('w500', sp.profilePath)));
    paint();
  }

  /** Person eines Seerr-Titels: Angaben und Filmografie von Seerr; dazu, wenn die Mediathek dieselbe Person kennt (TMDB-Nummer), ihre Titel dort. */
  async function loadFromSeerr(stale) {
    if (!state.seerr) {
      loadError = t('req.noSeerrTitle');
      loaded = true;
      return paint();
    }
    const [sp, credits] = await Promise.all([seerrApi.seerrPerson(route.seerr).catch((error) => ({ error })), seerrApi.seerrFilmography(route.seerr).catch(() => null)]);
    if (stale() || sp?.error?.code === 'SEERR_STALE') return; // Profil gewechselt: die Seite baut ohnehin neu
    if (sp?.error) await seerrExpired(sp.error); // ist die Anmeldung abgelaufen, weiss es die Seite dann (paintRows)
    if (stale()) return;
    if (!sp?.error) profile = Person.fromSeerr(sp, tmdbImage('w500', sp.profilePath));
    if (credits) filmography = credits;
    // Bei einem kurzen Netzfehler bleibt stehen, was schon da ist
    loadError = sp?.error && !profile ? (sp.error.code === 'SEERR_AUTH' ? t('seerr.authExpired') : sp.error.status === 404 ? t('person.notFound') : pageError(sp.error, 'Person')) : null;
    loaded = true;
    paint();
    const lp = await api.personByTmdb(route.seerr, name()).catch(() => null);
    if (stale() || !lp?.Id) return;
    const list = await askCards(() => api.getPersonItems(lp.Id)).catch(() => null);
    if (stale() || !list) return;
    items = list;
    paint();
  }

  async function load() {
    const gen = ++generation;
    const stale = () => destroyed || gen !== generation;
    if (route.library) await loadFromLibrary(stale);
    else await loadFromSeerr(stale);
  }

  /** Nach einer Anfrage (hier oder auf einer anderen Seite): nur die Staende der Filmografie neu. */
  async function refreshStatuses() {
    if (!filmography || !personTmdb) return;
    const gen = generation;
    const fresh = await seerrApi.seerrFilmography(personTmdb).catch(() => null);
    if (destroyed || gen !== generation || !fresh) return;
    filmography = fresh;
    paint();
  }

  // Seerr erst jetzt bestaetigt (Pruefung beim Start, erneute Anmeldung, nach einem Ausfall): was dazu fehlte, nachholen
  let lastState = seerrState();
  const onConnection = () => {
    const now = seerrState();
    if (destroyed || now === lastState) return;
    lastState = now;
    if (!loaded) return;
    if (now !== 'connected') return void (route.seerr && loadError && paintRows()); // der Hinweis haengt am Stand
    if (filmography && !loadError) return;
    if (route.seerr) load();
    else if (!filmography && personTmdb) {
      const gen = generation;
      loadSeerrExtras(() => destroyed || gen !== generation);
    }
  };
  document.addEventListener('connection-state', onConnection);

  paint();
  load();

  return {
    el,
    refreshContent: load,
    seerrChanged: refreshStatuses,
    destroy() {
      destroyed = true;
      bioMore.disconnect();
      document.removeEventListener('connection-state', onConnection);
    }
  };
}
