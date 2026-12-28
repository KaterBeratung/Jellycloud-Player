import { h, icon, replaceKeepingFocus } from '../dom.js';
import { t, tn, getLocale } from '../i18n.js';
import { seerrApi } from '../api.js';
import { state, updateSettings, activeServer, refreshAudioOut } from '../state.js';
import { applyAppearance, THEMES, SWATCHES, DEFAULT_ACCENT, isHexColor } from '../theme.js';
import { backLink, confirmDialog, openLoadingMenu, runBusy, segmented, slider, toast, toggle } from '../ui.js';
import { debounce, fmtBitrate, langName, fmtPercent, fmtSize } from '../utils.js';
import { trailerTier } from '../trailer.js';
import { invalidate, rewrite } from '../router.js';
import { libraryMemory, setRemembering } from '../library-memory.js';
import { dependent, foot, group, groupWithFoot, menuSelect, resetButton, sectionPage, setting } from './settings-parts.js';
import { accountPanel } from './account-settings.js';
import { seerrPanel } from './seerr-settings.js';
import { notificationsPanel } from './notification-settings.js';
import { discordPanel } from './discord-settings.js';
import { glowSection } from './glow-settings.js';
import { aboutPanel } from './about-settings.js';

// Bereiche der Einstellungen (Icon fuer die Seitenleiste)
// Reihenfolge der Apple-App (SettingsView: Konto; Player, Erscheinungsbild, Startseite; Seerr, Mitteilungen, Info, Plan P23). Der Player der
// Apple-App ist hier auf Wiedergabe, Sprache & Untertitel und Netzwerk verteilt; dahinter stehen die Bereiche, die es nur im Desktop-Programm gibt
// (Bild & HDR, Ton, Discord) und "Allgemein" an der Stelle vor Info.
const SECTIONS = [
  ['account', 'user-fill'],
  ['behavior', 'play-circle-fill'],
  ['subtitles', 'subtitles-fill'],
  ['network', 'globe-fill'],
  ['video', 'tv-fill'],
  ['audio', 'speaker-high-fill'],
  ['appearance', 'palette-fill'],
  ['home', 'home-fill'],
  ['libraries', 'stack-fill'],
  ['seerr', 'tray-fill'],
  ['notifications', 'bell-fill'],
  ['discord', 'discord-logo-fill'],
  ['general', 'gear-fill'],
  ['about', 'info-fill']
];
const ALIASES = { playback: 'video' };
// Bereiche, die nur das Desktop-Programm braucht (mpv-Bild, Audio-Ausgabe des Rechners, Discord); auf dem Handy und im Browser entfallen sie
const DESKTOP_ONLY = new Set(['video', 'audio', 'discord']);
// Einstellungen, die Ansichten beim Aufbau lesen (siehe saveSoon): Abschnitt -> Schluessel ('*' = alle)
const LIVE_VIEW_KEYS = { appearance: ['heroAutoplay', 'posterSize'], general: ['spoilerProtection'], trailer: '*', home: '*' }; // posterSize: die Masse der Top-10-Karten rechnet die Startseite beim Aufbau
const HomeRows = window.JCHomeRows; // Regeln fuer Reihenfolge und Grenzen der Startseite (src/shared/home-rows.js)
/** Aufbewahrung der Protokolle in Tagen (RETENTION_DAYS in src/main/playback-log.js). */
const LOG_DAYS = [1, 7, 14, 30];

const LANGS = ['de', 'en', 'fr', 'es', 'it', 'pt', 'nl', 'pl', 'ru', 'tr', 'ja', 'ko', 'zh', 'sv', 'da', 'no', 'fi', 'cs', 'hu', 'ar', 'he', 'el', 'uk', 'ro'];
/** Textfarben der Untertitel; Namen in i18n.js (set.subColor.<id>). */
const SUB_COLORS = [
  ['white', '#ffffff'],
  ['yellow', '#ffe066'],
  ['blue', '#7ee8fa'],
  ['green', '#8cff9e'],
  ['pink', '#ff9ecb']
];
const FONTS = ['Segoe UI', 'Arial', 'Verdana', 'Tahoma', 'Trebuchet MS', 'Calibri', 'Georgia', 'Consolas'];

const onOff = (labelOn, labelOff) => [
  { value: 'auto', label: t('set.auto') },
  { value: 'yes', label: labelOn },
  { value: 'no', label: labelOff }
];

// Gruppen der Bereichsliste auf dem Handy (kompakte Ansicht): [Titel, Bereiche]. Bereiche, die hier fehlen, landen in der letzten Gruppe.
// In der Reihenfolge der Apple-App: Konto; Player (hier drei Bereiche), Erscheinungsbild, Startseite; Seerr, Mitteilungen, Info
const MOBILE_GROUPS = [
  ['set.list.account', ['account']],
  ['set.list.playback', ['behavior', 'subtitles', 'network']],
  ['set.list.look', ['appearance', 'home', 'libraries']],
  ['set.list.more', ['seerr', 'notifications', 'general', 'about']]
];

/** Liste der Bereiche fuer das Handy: Zeilen mit Symbol, Name, kurzer Angabe (Benutzer, Version) und Pfeil, nach Themen gruppiert; ein Tipp oeffnet den Bereich. */
function sectionList(sections) {
  const icons = Object.fromEntries(sections);
  const sub = {
    account: activeServer()?.label || activeServer()?.userName || '',
    seerr: state.seerr?.userName ?? '',
    libraries: t(libraryMemory().remember === true ? 'set.on' : 'set.off'),
    about: state.appVersion ? `${t('set.version')} ${state.appVersion}` : ''
  };
  const groups = MOBILE_GROUPS.map(([title, ids]) => [title, ids.filter((id) => id in icons)]);
  const placed = new Set(groups.flatMap(([, ids]) => ids));
  groups[groups.length - 1][1].push(...sections.map(([id]) => id).filter((id) => !placed.has(id)));
  return h(
    'div',
    { class: 'settings-list' },
    groups
      .filter(([, ids]) => ids.length)
      .map(([title, ids]) =>
        h(
          'section',
          { class: 'slist-group' },
          h('h3', null, t(title)),
          h(
            'div',
            { class: 'slist-box' },
            ids.map((id) =>
              h('a', { class: 'slist-row', href: `#/settings/${id}` }, h('span', { class: 'slist-ico' }, icon(icons[id], 18)), h('span', { class: 'slist-txt' }, h('span', { class: 'slist-name' }, t(`set.sec.${id}`)), sub[id] ? h('span', { class: 'slist-sub' }, sub[id]) : null), icon('chevron-right', 18))
            )
          )
        )
      )
  );
}

export function settingsView(params) {
  const title = t('nav.settings');
  const sections = SECTIONS.filter(([id]) => state.platform === 'desktop' || !DESKTOP_ONLY.has(id));
  const known = (section) => sections.find(([id]) => id === (ALIASES[section] ?? section))?.[0];
  if (document.documentElement.dataset.compact === 'on') {
    // Handy: ohne Bereich in der Adresse eine Liste der Bereiche nach Themen, sonst der eine Bereich mit "Zurueck" (keine Chip-Zeile oben, siehe sectionList)
    const page = (...content) => h('div', { class: 'page settings', 'data-glow': 'settings' }, content);
    const section = known(params.section);
    if (!section) return { el: page(h('h1', { class: 'page-title' }, title), sectionList(sections)) };
    const { panel, destroy } = settingsSection(section, params.query);
    return { el: page(backLink('/settings', title), h('h1', { class: 'page-title' }, t(`set.sec.${section}`)), h('div', { class: 'settings-layout' }, panel)), destroy };
  }
  const page = sectionPage(
    {
      title,
      sections: sections.map(([id, symbol]) => ({ id, symbol, label: t(`set.sec.${id}`), href: `#/settings/${id}` })),
      open: ({ section, query }) => settingsSection(known(section) ?? sections[0][0], query) // ohne Bereich in der Adresse der erste (Konto, wie die Apple-App)
    },
    params
  );
  return {
    ...page,
    // Das Fenster ist inzwischen schmal (nur im Browser): dort gibt es statt der Leiste die Liste der Bereiche, der Router baut die Seite dafuer neu auf
    get showSection() {
      return document.documentElement.dataset.compact === 'on' ? null : page.showSection;
    }
  };
}

/** Ein Bereich der Einstellungen, mit allem, was an ihm haengt, bis ein anderer kommt. */
function settingsSection(section, query) {
  const panel = h('div', { class: 'settings-panel' });
  const app = () => state.settings.appearance;
  const pl = () => state.settings.player;
  const gen = () => state.settings.general;
  const life = new AbortController(); // endet mit dem Bereich; seine Zuhoerer und Zeitgeber haengen daran

  // Aenderungen sofort anwenden, gebuendelt speichern (Slider loesen sehr viele Ereignisse aus) und der Reihe nach. Die Antwort nennt den gespeicherten Stand: was
  // waehrenddessen dazukam, gilt trotzdem schon (sonst ginge der naechste Klick von einem alten Stand aus).
  let queued = {};
  let saving = Promise.resolve();
  const save = () =>
    (saving = saving.then(async () => {
      const patch = queued;
      queued = {};
      if (!Object.keys(patch).length) return;
      await updateSettings(patch).catch((e) => toast(e.message, { type: 'error' }));
      for (const [sec, values] of Object.entries(queued)) state.settings[sec] = { ...state.settings[sec], ...values };
    }));
  const saveLater = debounce(save, 250);
  const saveSoon = (patch) => {
    for (const [sec, values] of Object.entries(patch)) queued[sec] = { ...(queued[sec] ?? {}), ...values };
    saveLater();
    // Startseite und Bibliothek bleiben beim Verlassen im Speicher des Routers und haben die Einstellungen beim Aufbau gelesen (Banner wechselt, Trailer, Marken, Spoiler-Schutz):
    // sie werden verworfen, damit die naechste Ansicht die neuen Werte zeigt, ohne dass man neu laden muss. Reine Darstellung (Farben, Radius, Postergroesse) wirkt ohnehin sofort per CSS.
    if (Object.entries(patch).some(([sec, values]) => LIVE_VIEW_KEYS[sec] === '*' || Object.keys(values).some((k) => LIVE_VIEW_KEYS[sec]?.includes(k)))) invalidate();
  };
  const setAppearance = (patch) => {
    Object.assign(state.settings.appearance, patch);
    applyAppearance(state.settings.appearance);
    saveSoon({ appearance: patch });
  };
  const setPlayer = (patch) => {
    Object.assign(state.settings.player, patch);
    saveSoon({ player: patch });
  };
  const setGeneral = (patch) => {
    Object.assign(state.settings.general, patch);
    saveSoon({ general: patch });
  };
  const setTrailer = (patch) => {
    state.settings.trailer = { ...state.settings.trailer, ...patch };
    saveSoon({ trailer: patch });
  };
  const langOptions = (first) => [{ value: 'server', label: first }, ...LANGS.map((c) => ({ value: c, label: langName(c) || c }))];

  /** Fuer die Bereiche in eigenen Dateien: signal endet mit dem Bereich, show ersetzt seinen Inhalt, setAddress gleicht die Adresse an. */
  const page = {
    signal: life.signal,
    show: (el) => panel.replaceChildren(el),
    setAddress: (path) => !life.signal.aborted && rewrite(path), // danach gehoert die Adresse einem anderen Bereich oder einer anderen Seite
    saveSoon
  };

  // ---------- Erscheinungsbild ----------
  function appearancePanel() {
    const themes = h(
      'div',
      { class: 'theme-grid' },
      Object.entries(THEMES).map(([id, th]) => {
        const b = h(
          'button',
          { class: `theme-tile${app().theme === id ? ' on' : ''}`, type: 'button', 'data-theme-id': id, 'aria-pressed': app().theme === id },
          h('span', { class: 'theme-sw', style: { background: th.bg } }, h('i', { style: { background: th.surface } }), h('i', { style: { background: 'var(--accent)' } })),
          h('span', null, th.name)
        );
        b.addEventListener('click', () => {
          themes.querySelectorAll('.theme-tile').forEach((x) => {
            x.classList.toggle('on', x === b);
            x.setAttribute('aria-pressed', x === b);
          });
          setAppearance({ theme: id });
        });
        return b;
      })
    );

    const swatches = h('div', { class: 'swatches' });
    const color = h('input', { type: 'color', class: 'color-input', value: app().accent, 'aria-label': t('set.accentCustom') });
    const hex = h('input', { class: 'field hex', type: 'text', value: app().accent.toUpperCase(), maxlength: 7, spellcheck: 'false', 'aria-label': t('set.accentHex'), placeholder: '#F5F5F7' });
    const mark = () => {
      const cur = app().accent.toLowerCase();
      for (const s of swatches.querySelectorAll('[data-color]')) {
        s.classList.toggle('on', s.dataset.color === cur);
        s.setAttribute('aria-pressed', String(s.dataset.color === cur));
      }
      swatches.querySelector('.swatch.custom')?.classList.toggle('on', !SWATCHES.some((s) => s.hex === cur));
      swatches.style.setProperty('--cur', cur);
    };
    const setAccent = (c, { fromHex = false } = {}) => {
      color.value = c;
      if (!fromHex) hex.value = c.toUpperCase();
      hex.classList.remove('invalid');
      setAppearance({ accent: c });
      mark();
    };
    SWATCHES.forEach(({ id, hex: c }) => {
      const b = h('button', { class: 'swatch', type: 'button', 'data-color': c, 'aria-label': t(`accent.${id}`), title: t(`accent.${id}`) });
      b.style.setProperty('--c', c);
      b.addEventListener('click', () => setAccent(c));
      swatches.append(b);
    });
    color.addEventListener('input', () => setAccent(color.value));
    hex.addEventListener('input', () => {
      let v = hex.value.trim();
      if (v && !v.startsWith('#')) v = `#${v}`;
      if (isHexColor(v)) setAccent(v.toLowerCase(), { fromHex: true });
      else hex.classList.toggle('invalid', v.length >= 7);
    });
    swatches.append(h('label', { class: 'swatch custom', title: t('set.accentCustom') }, icon('plus', 16), color));
    const accentControl = h('div', { class: 'accent-control' }, swatches, h('div', { class: 'accent-hex' }, hex, resetButton(() => setAccent(DEFAULT_ACCENT))));
    mark();

    return h(
      'div',
      { class: 'settings-stack' },
      group(t('set.grp.colors'), setting(t('set.theme'), t('set.themeDesc'), themes, { wide: true }), setting(t('set.accent'), t('set.accentDesc'), accentControl, { wide: true })),
      // Ambient Glow direkt nach Design und Akzentfarbe (Reihenfolge der Apple-App); die ganze Einstellung wird gespeichert
      glowSection({ save: (g) => saveSoon({ glow: g }) }).el,
      group(
        t('set.grp.display'),
        setting(t('set.posterSize'), t('set.posterSizeDesc'), slider({ min: 120, max: 260, step: 4, value: app().posterSize, format: (v) => `${v} px`, onInput: (v) => setAppearance({ posterSize: v }) })),
        // Eckenradius (fest 18 px), Animationsstufe und Startanimation sind nicht mehr einstellbar (wie in der Apple-App, Entscheidung E7):
        // Bewegung nimmt allein die Systemeinstellung "Bewegung reduzieren" zurueck (motion.js), die Startanimation laeuft dann ruhig
        setting(t('set.blur'), t('set.blurDesc'), toggle(app().blur, (v) => setAppearance({ blur: v }), t('set.blur'))),
        setting(t('set.ambient'), t('set.ambientDesc'), toggle(app().ambient, (v) => setAppearance({ ambient: v }), t('set.ambient'))),
        setting(t('set.cardTitles'), t('set.cardTitlesDesc'), toggle(app().cardTitles, (v) => setAppearance({ cardTitles: v }), t('set.cardTitles'))),
        setting(
          t('set.language'),
          t('set.languageDesc'),
          segmented(
            [
              { value: 'auto', label: t('set.langAuto') },
              { value: 'de', label: 'Deutsch' },
              { value: 'en', label: 'English' }
            ],
            state.settings.language,
            async (v) => {
              try {
                await save(); // was noch aussteht, fehlte sonst in der Antwort
                await updateSettings({ language: v });
                document.dispatchEvent(new CustomEvent('relocalize'));
              } catch (e) {
                toast(e.message, { type: 'error' });
                page.show(appearancePanel()); // die Wahl steht wieder auf der gespeicherten Sprache
              }
            }
          )
        )
      )
    );
  }

  // ---------- Startseite ----------
  function homePanel() {
    const cfg = () => HomeRows.homeConfig(state.settings.home);
    const setHome = (patch) => {
      state.settings.home = HomeRows.homeConfig({ ...state.settings.home, ...patch });
      saveSoon({ home: patch });
    };
    const labelOf = (id) => {
      if (id.startsWith('latest:')) return t('home.latestIn', { name: state.views.find((v) => v.Id === id.slice(7))?.Name ?? '…' });
      if (HomeRows.DISCOVER_ROWS.includes(id) || id === HomeRows.MY_REQUESTS || id === HomeRows.WATCHLIST) return t('set.rowSeerr', { name: t(`home.${id}`) });
      return { continue: t('home.continue'), nextUp: t('home.nextUp'), favorites: t('home.favorites'), trending: t('set.rowTrending'), top10Movies: t('top10.movies'), top10Series: t('top10.series') }[id] ?? id;
    };
    const presentIds = () => HomeRows.defaultOrder(HomeRows.rowLibraries(state.views).map((v) => v.Id));
    const arranged = () => HomeRows.arrangeAll(presentIds(), cfg().order);
    const isOff = (id) => cfg().hidden.includes(id);
    // Ohne Seerr gibt es die Seerr-Reihen nicht (Trend, Top 10): sie stehen ausgeschaltet da, und der Hinweis sagt warum (wie die Apple-App); Platz und
    // Schalter bleiben gemerkt, die uebrigen Reihen lassen sich an ihnen vorbei verschieben
    const locked = (id) => !state.seerr && HomeRows.SEERR_ROWS.includes(id);

    const list = h('div', { class: 'home-rows' });
    const move = (id, delta) => {
      setHome({ order: HomeRows.moveRow(arranged(), id, delta) });
      paintRows();
    };
    function paintRows() {
      const ids = arranged();
      replaceKeepingFocus(
        list,
        ...ids.map((id, i) => {
          const name = labelOf(id);
          const lock = locked(id);
          const line = h('div', { class: `home-row${isOff(id) || lock ? ' off' : ''}${lock ? ' locked' : ''}`, 'data-key': id });
          const mover = (delta, ic, key) => {
            const b = h('button', { class: 'btn glass icon sm', type: 'button', title: t(key), 'aria-label': `${name}: ${t(key)}`, disabled: lock || (delta < 0 ? i === 0 : i === ids.length - 1) }, icon(ic, 16));
            b.addEventListener('click', () => move(id, delta));
            return b;
          };
          const sw = toggle(
            !isOff(id) && !lock,
            (on) => {
              setHome({ hidden: on ? cfg().hidden.filter((x) => x !== id) : [...cfg().hidden.filter((x) => x !== id), id] });
              line.classList.toggle('off', !on);
            },
            name
          );
          sw.disabled = lock;
          line.append(h('span', { class: 'home-row-pos' }, String(i + 1)), h('span', { class: 'home-row-name' }, name), h('div', { class: 'home-row-move' }, mover(-1, 'chevron-up', 'set.homeRowUp'), mover(1, 'chevron-down', 'set.homeRowDown')), sw);
          return line;
        })
      );
    }
    paintRows();

    const resetHome = async () => {
      if (!(await confirmDialog({ title: t('set.homeResetTitle'), text: t('set.homeResetDesc'), confirmLabel: t('set.reset'), danger: true }))) return;
      setHome(structuredClone(HomeRows.DEFAULTS));
      setAppearance({ heroAutoplay: true });
      toast(t('set.homeResetDone'));
      replaceKeepingFocus(panel, homePanel());
    };

    // ---------- Top 10 (wie TopTenSettingsSection der Apple-App): Zeitraum (nur, was Seerr liefert), "Aktuell" und der Fusstext ----------
    const Rankings = window.JCRankings;
    const lang = getLocale();
    const current = h('span', { class: 'setting-value', 'aria-live': 'polite' }, Rankings.currentLine({ connected: !!state.seerr, loading: !!state.seerr }, lang));
    const topFoot = foot('');
    const windowHost = h('div');
    let honors = null; // ob Seerr den Zeitraum beachtet (null: noch nicht bekannt)
    let shownWindows = '';
    let asked = 0;
    /** Zeigt, was die Reihen gerade zeigen. load: ist die Rangliste noch nicht da, gleich holen. Eine Antwort, die eine neuere Frage ueberholt hat, aendert nichts mehr. */
    const paintTop = async ({ load = false } = {}) => {
      const mine = ++asked;
      const connected = !!state.seerr;
      topFoot.textContent = Rankings.footer({ connected, honors }, lang);
      if (!connected) return (current.textContent = Rankings.currentLine({ connected }, lang));
      const w = cfg().rankingWindow;
      const show = (st, loading) => {
        honors = st.honors;
        paintWindow();
        current.textContent = Rankings.currentLine({ connected: st.available, result: st.result, loading, failure: st.failure }, lang);
        topFoot.textContent = Rankings.footer({ connected: st.available, honors }, lang);
      };
      try {
        let st = await window.jc.topTenStatus({ window: w });
        if (mine !== asked) return;
        const missing = load && st.available && !st.result;
        show(st, st.loading || missing);
        if (!missing) return;
        await seerrApi.topTen({ window: w }).catch(() => {});
        st = await window.jc.topTenStatus({ window: w });
        if (mine === asked) show(st, st.loading);
      } catch {
        if (mine === asked) current.textContent = Rankings.currentLine({ connected, failure: true }, lang);
      }
    };
    function paintWindow() {
      const options = Rankings.windows(honors);
      if (options.join() === shownWindows) return; // dieselbe Auswahl bleibt stehen, samt Fokus
      shownWindows = options.join();
      windowHost.replaceChildren(
        options.length > 1
          ? segmented(
              options.map((w) => ({ value: w, label: Rankings.windowTitle(w, lang) })),
              cfg().rankingWindow,
              (w) => {
                setHome({ rankingWindow: w }); // die Startseite baut sich mit dem neuen Zeitraum neu auf (LIVE_VIEW_KEYS)
                paintTop({ load: true });
              },
              { label: t('set.top10Window') }
            )
          : h('span', { class: 'setting-value' }, Rankings.windowTitle(options[0], lang))
      );
    }
    paintWindow();
    paintTop({ load: true });

    // Unteroptionen des Banners stehen nur mit Banner da (wie "Folien" in der Apple-App: eine Unteroption direkt unter ihrem Schalter)
    const heroRows = [
      setting(t('set.heroAutoplay'), t('set.heroAutoplayDesc'), toggle(app().heroAutoplay, (v) => setAppearance({ heroAutoplay: v }), t('set.heroAutoplay'))),
      setting(t('set.homeHeroSlides'), t('set.homeHeroSlidesDesc'), slider({ min: HomeRows.LIMITS.heroSlides[0], max: HomeRows.LIMITS.heroSlides[1], step: 1, value: cfg().heroSlides, onInput: (v) => setHome({ heroSlides: v }) }))
    ];
    const paintHero = () => heroRows.forEach((r) => (r.hidden = !cfg().hero));
    paintHero();

    return h(
      'div',
      { class: 'settings-stack' }, // Bloecke im selben Abstand wie in jedem anderen Bereich (vorher klebten Top 10 und Reihen am Block davor)
      group(
        t('set.homeBannerGroup'),
        setting(
          t('set.homeHero'),
          t('set.homeHeroDesc'),
          toggle(
            cfg().hero,
            (v) => {
              setHome({ hero: v });
              paintHero();
            },
            t('set.homeHero')
          )
        ),
        ...heroRows
      ),
      groupWithFoot(t('set.top10Group'), topFoot, state.seerr ? setting(t('set.top10Window'), null, windowHost) : null, setting(t('set.top10Current'), null, current)),
      groupWithFoot(t('set.homeRowsGroup'), foot(`${t('set.homeRowsDesc')}${state.seerr ? '' : ` ${t('set.homeRowsNoSeerr')}`}`), list),
      group(null, setting(t('set.homeReset'), t('set.homeResetDesc'), resetButton(resetHome)))
    );
  }

  // ---------- Mediatheken (Apple Build 115, 115.4: LibrariesSettingsSection) ----------
  // Ob Filme und Serien Sortierung und Filter je Bibliothek merken; gilt fuer das aktive Profil, Standard aus. Auf Windows nur dieser Schalter, ohne die
  // Frage in der Kapsel (wie der Mac, Entscheidung E2). Ausschalten verwirft die gemerkte Auswahl (library-memory.js).
  function librariesPanel() {
    return h(
      'div',
      { class: 'settings-stack' },
      groupWithFoot(null, foot(t('set.rememberFiltersFoot')), setting(t('set.rememberFilters'), null, toggle(libraryMemory().remember === true, (v) => setRemembering(v), t('set.rememberFilters'))))
    );
  }

  // ---------- Bild & HDR ----------
  function videoPanel() {
    const pic = (key, label) => setting(label, null, slider({ min: -50, max: 50, step: 1, value: pl()[key], format: (v) => (v > 0 ? `+${v}` : `${v}`), onInput: (v) => setPlayer({ [key]: v }) }));
    return h(
      'div',
      { class: 'settings-stack' },
      group(
        t('set.grp.hdr'),
        setting(
          t('set.hdr'),
          t('set.hdrDesc'),
          segmented(
            [
              { value: 'auto', label: t('set.hdrAuto') },
              { value: 'passthrough', label: t('set.hdrPass') },
              { value: 'tonemap', label: t('set.hdrTone') }
            ],
            pl().hdr,
            (v) => setPlayer({ hdr: v })
          )
        ),
        setting(
          t('set.toneMapping'),
          t('set.toneMappingDesc'),
          menuSelect(
            [
              { value: 'auto', label: t('set.auto') },
              { value: 'bt.2390', label: 'BT.2390', sub: t('set.tmRecommended') },
              { value: 'spline', label: 'Spline' },
              { value: 'mobius', label: 'Mobius' },
              { value: 'reinhard', label: 'Reinhard' },
              { value: 'hable', label: 'Hable' },
              { value: 'clip', label: 'Clip' }
            ],
            pl().toneMapping,
            (v) => setPlayer({ toneMapping: v })
          )
        ),
        setting(t('set.hdrPeak'), t('set.hdrPeakDesc'), menuSelect(onOff(t('set.on'), t('set.off')), pl().hdrPeak, (v) => setPlayer({ hdrPeak: v })))
      ),
      group(
        t('set.grp.decode'),
        setting(
          t('set.hwdec'),
          t('set.hwdecDesc'),
          menuSelect(
            [
              { value: 'auto-safe', label: t('set.hwdecAuto') },
              { value: 'd3d11va', label: 'D3D11VA' },
              { value: 'd3d11va-copy', label: 'D3D11VA (copy)' },
              { value: 'nvdec', label: 'NVDEC' },
              { value: 'no', label: t('set.hwdecOff') }
            ],
            pl().hwdec,
            (v) => setPlayer({ hwdec: v })
          )
        ),
        setting(
          t('set.gpuApi'),
          t('set.gpuApiDesc'),
          segmented(
            [
              { value: 'd3d11', label: 'Direct3D 11' },
              { value: 'vulkan', label: 'Vulkan' }
            ],
            pl().gpuApi,
            (v) => setPlayer({ gpuApi: v })
          )
        ),
        setting(
          t('set.scale'),
          t('set.scaleDesc'),
          segmented(
            [
              { value: 'fast', label: t('set.scaleFast') },
              { value: 'default', label: t('set.scaleDefault') },
              { value: 'high', label: t('set.scaleHigh') }
            ],
            pl().scalePreset,
            (v) => setPlayer({ scalePreset: v })
          )
        ),
        setting(
          t('set.videoSync'),
          t('set.videoSyncDesc'),
          segmented(
            [
              { value: 'audio', label: t('set.syncAudio') },
              { value: 'display-resample', label: t('set.syncDisplay') }
            ],
            pl().videoSync,
            (v) => setPlayer({ videoSync: v })
          )
        ),
        setting(t('set.interpolation'), t('set.interpolationDesc'), toggle(pl().interpolation, (v) => setPlayer({ interpolation: v }), t('set.interpolation'))),
        setting(t('set.deband'), t('set.debandDesc'), toggle(pl().deband, (v) => setPlayer({ deband: v }), t('set.deband'))),
        setting(t('set.deinterlace'), t('set.deinterlaceDesc'), toggle(pl().deinterlace === 'yes', (v) => setPlayer({ deinterlace: v ? 'yes' : 'no' }), t('set.deinterlace')))
      ),
      group(t('set.grp.picture'), pic('brightness', t('set.brightness')), pic('contrast', t('set.contrast')), pic('saturation', t('set.saturation')), pic('gamma', t('set.gamma')))
    );
  }

  // ---------- Ton ----------
  function audioPanel() {
    const deviceName = (d) => (d.id === 'auto' ? t('set.auto') : d.name);
    const devLabel = h('span', null, pl().audioDevice === 'auto' ? t('set.auto') : '…');
    const devBtn = h('button', { class: 'btn glass sm select', type: 'button' }, devLabel, icon('chevron-down', 14));
    // Den Namen des gewaehlten Geraets nennt erst mpv; ist es gerade nicht angeschlossen, steht das da
    if (pl().audioDevice !== 'auto') {
      window.jc.audioDevices().then(
        (list) => {
          const chosen = list.find((d) => d.id === pl().audioDevice);
          devLabel.textContent = chosen ? deviceName(chosen) : t('set.audioDeviceGone');
        },
        () => (devLabel.textContent = t('set.audioDeviceFailed'))
      );
    }
    devBtn.addEventListener('click', () =>
      openLoadingMenu(
        devBtn,
        {
          load: () => window.jc.audioDevices(),
          entries: (list) => list.map((d) => ({ id: d.id, label: deviceName(d), selected: d.id === pl().audioDevice })),
          failed: t('set.audioDeviceFailed')
        },
        {
          align: 'right',
          maxHeight: 420,
          onPick: (e) => {
            devLabel.textContent = e.label;
            setPlayer({ audioDevice: e.id });
          }
        }
      )
    );
    // Was die App erkannt hat und wie sie den Ton ausgibt (macht die automatische Wahl nachvollziehbar): beim Oeffnen neu erkannt, danach folgt es der Wahl hier
    const detectedText = h('span', { class: 'setting-value' }, '…');
    const detectedRow = setting(t('set.audioDetected'), t('set.audioDetectedDesc'), detectedText);
    const describeOutput = (o) => {
      const mode = o.channels === 'auto-safe' ? (o.outChannels === 6 ? '5.1' : o.outChannels === 8 ? '7.1' : o.outChannels === 2 ? 'Stereo' : t('set.auto')) : o.channels === 'stereo' ? 'Stereo' : o.channels;
      const channels = o.device?.channels ? ` (${tn('set.channels', o.device.channels)})` : '';
      const parts = [o.device ? `${o.device.name}${channels} → ${mode}` : t('set.audioUnknown')];
      if (o.passthroughBlocked) parts.push(t('set.passthroughBlocked'));
      return parts.join(' · ');
    };
    const paintOutput = () => {
      detectedRow.hidden = !state.audioOut;
      if (state.audioOut) detectedText.textContent = describeOutput(state.audioOut);
    };
    if (state.audioOut) paintOutput();
    document.addEventListener('tracks-changed', paintOutput, { signal: life.signal });
    refreshAudioOut({ fresh: true });
    // "WASAPI exklusiv" wirkt nur mit Passthrough (src/main/audio-output.js: exclusive = passthrough && audioExclusive)
    const exclusiveRow = setting(t('set.exclusive'), t('set.exclusiveDesc'), toggle(pl().audioExclusive, (v) => setPlayer({ audioExclusive: v }), t('set.exclusive')));
    const exclusive = dependent([exclusiveRow], () => !!pl().audioPassthrough, (on) => (on ? '' : t('set.exclusiveUnused')));
    return h(
      'div',
      { class: 'settings-stack' },
      groupWithFoot(
        t('set.grp.output'),
        exclusive.foot,
        setting(t('set.audioDevice'), t('set.audioDeviceDesc'), devBtn),
        detectedRow,
        setting(
          t('set.audioChannels'),
          t('set.audioChannelsDesc'),
          segmented(
            [
              { value: 'auto', label: t('set.auto') },
              { value: 'stereo', label: 'Stereo' },
              { value: '5.1', label: '5.1' },
              { value: '7.1', label: '7.1' }
            ],
            pl().audioChannels,
            (v) => setPlayer({ audioChannels: v })
          )
        ),
        setting(
          t('set.passthrough'),
          t('set.passthroughDesc'),
          toggle(
            pl().audioPassthrough,
            (v) => {
              setPlayer({ audioPassthrough: v });
              exclusive.paint();
            },
            t('set.passthrough')
          )
        ),
        exclusiveRow
      ),
      group(t('set.grp.sound'), setting(t('set.nightMode'), t('set.nightModeDesc'), toggle(pl().nightMode, (v) => setPlayer({ nightMode: v }), t('set.nightMode'))))
    );
  }

  // ---------- Sprache & Untertitel ----------
  function subtitlesPanel() {
    const preview = h('div', { class: 'sub-preview' }, h('span', { class: 'sub-sample' }, t('set.subSample')));
    const sample = preview.firstChild;
    const paint = () => {
      const p = pl();
      sample.style.fontFamily = `"${p.subtitleFont}", sans-serif`;
      sample.style.fontSize = `${Math.round(22 * p.subtitleScale)}px`;
      sample.style.fontWeight = p.subtitleBold ? '800' : '500';
      sample.style.color = p.subtitleColor;
      sample.style.webkitTextStroke = `${p.subtitleOutline * 1.6}px #000`;
      sample.style.background = `rgb(0 0 0 / ${p.subtitleBackground / 100})`;
      preview.style.setProperty('--pos', `${Math.max(2, (100 - p.subtitlePos) * 1.6 + 8)}px`);
    };
    const set = (patch) => {
      setPlayer(patch);
      paint();
    };
    paint();
    const desktop = state.platform === 'desktop';

    const colors = h('div', { class: 'swatches' });
    for (const [id, c] of SUB_COLORS) {
      const on = pl().subtitleColor.toLowerCase() === c;
      const b = h('button', { class: `swatch${on ? ' on' : ''}`, type: 'button', title: t(`set.subColor.${id}`), 'aria-label': t(`set.subColor.${id}`), 'aria-pressed': on });
      b.style.setProperty('--c', c);
      b.addEventListener('click', () => {
        for (const x of colors.children) {
          x.classList.toggle('on', x === b);
          x.setAttribute('aria-pressed', String(x === b));
        }
        set({ subtitleColor: c });
      });
      colors.append(b);
    }

    // Untertitel wie die Apple-App (Plan P23, E-P3): ein Hinweis je Modus; die Untertitelsprache wirkt nur bei "Nur erzwungene", "Immer" und "Intelligent"
    // (JCMedia.subtitleModeNeedsLanguage, dieselbe Regel waehlt die Spur), sonst ist sie ausgeschaltet und der Hinweis sagt warum
    const SUB_MODES = ['server', 'off', 'forced', 'always', 'smart'];
    const subMode = () => (SUB_MODES.includes(pl().subtitleMode) ? pl().subtitleMode : 'server');
    const subLangRow = setting(t('set.subLang'), t('set.subLangDesc'), menuSelect(langOptions(t('set.subLangUi')), pl().subtitleLanguage, (v) => setPlayer({ subtitleLanguage: v })));
    const subLang = dependent(
      [subLangRow],
      () => window.JCMedia.subtitleModeNeedsLanguage(subMode()),
      (on) => t(`set.subHint.${subMode()}`) + (on ? '' : ` ${t(`set.subLangUnused.${subMode()}`)}`)
    );
    const subModeRow = setting(
      t('set.subMode'),
      null,
      menuSelect(
        [
          { value: 'server', label: t('set.langServer') },
          { value: 'off', label: t('set.subOff') },
          { value: 'forced', label: t('set.subForced') },
          { value: 'always', label: t('set.subAlways') },
          { value: 'smart', label: t('set.subSmart') }
        ],
        pl().subtitleMode,
        (v) => {
          setPlayer({ subtitleMode: v });
          subLang.paint();
        }
      )
    );

    return h(
      'div',
      { class: 'settings-stack' },
      group(
        t('set.grp.language'),
        setting(t('set.audioLanguage'), t('set.audioLanguageDesc'), menuSelect(langOptions(t('set.langServer')), pl().audioLanguage, (v) => setPlayer({ audioLanguage: v }))),
        // Nur Android (Plan P21, wie Einstellungen > Player > Ton der Apple-App); unter Windows entscheidet die Tonausgabe (Ton > Kanaele)
        state.platform === 'android'
          ? setting(t('set.keepSurround'), t('set.keepSurroundDesc'), toggle(pl().keepSurround === true, (v) => setPlayer({ keepSurround: v }), t('set.keepSurround')))
          : null
      ),
      groupWithFoot(t('set.grp.subtitles'), subLang.foot, subModeRow, subLangRow),
      group(
        t('set.grp.style'),
        h('div', { class: 'setting wide' }, preview),
        setting(t('set.subScale'), t('set.subScaleDesc'), slider({ min: 0.5, max: 2, step: 0.05, value: pl().subtitleScale, format: (v) => fmtPercent(v * 100), onInput: (v) => set({ subtitleScale: v }) })),
        setting(t('set.subPos'), t('set.subPosDesc'), slider({ min: 50, max: 100, step: 1, value: pl().subtitlePos, format: fmtPercent, onInput: (v) => set({ subtitlePos: v }) })),
        setting(t('set.subColor'), null, colors),
        // Android (Media3) zeichnet die Umrandung in fester Staerke und kennt die Schriften von Windows nicht: dort ein Schalter und keine Schriftwahl (Plan P22, B2)
        desktop
          ? setting(t('set.subOutline'), null, slider({ min: 0, max: 6, step: 0.5, value: pl().subtitleOutline, format: (v) => `${v} px`, onInput: (v) => set({ subtitleOutline: v }) }))
          : setting(t('set.subOutline'), null, toggle(pl().subtitleOutline > 0, (v) => set({ subtitleOutline: v ? 2 : 0 }), t('set.subOutline'))),
        setting(t('set.subBackground'), t('set.subBackgroundDesc'), slider({ min: 0, max: 80, step: 5, value: pl().subtitleBackground, format: fmtPercent, onInput: (v) => set({ subtitleBackground: v }) })),
        setting(t('set.subBold'), null, toggle(pl().subtitleBold, (v) => set({ subtitleBold: v }), t('set.subBold'))),
        desktop ? setting(t('set.subFont'), null, menuSelect(FONTS.map((f) => ({ value: f, label: f })), pl().subtitleFont, (v) => set({ subtitleFont: v }))) : null,
        setting(t('set.subAss'), t('set.subAssDesc'), toggle(pl().subtitleAssStyle, (v) => set({ subtitleAssStyle: v }), t('set.subAss')))
      )
    );
  }

  // ---------- Wiedergabe-Verhalten ----------
  function behaviorPanel() {
    // Ueberspringen wie in der Apple-App (Plan P22, E10; Regeln in src/shared/player-rules.js): ueber dem Bild nur "Intro ueberspringen", Rueckblick und
    // Vorschau nur automatisch oder gar nicht; "Automatisch springen" wirkt nur, wenn eine Art auf "Automatisch" steht (sonst ausgeschaltet, mit Grund)
    const Rules = window.JCPlayerRules;
    const modeLabel = { button: t('set.skipButton'), auto: t('set.skipAuto'), off: t('set.off') };
    const delayRow = setting(
      t('set.skipDelay'),
      null,
      menuSelect(
        Rules.SKIP_DELAYS.map((v) => ({ value: v, label: v ? t('set.skipAfter', { n: v }) : t('set.skipNow') })),
        Rules.skipDelay(pl()),
        (v) => setPlayer({ skipDelay: v })
      )
    );
    const delay = dependent([delayRow], () => Rules.skipsAutomatically(pl()), (on) => t('set.skipFoot') + (on ? '' : ` ${t('set.skipDelayUnused')}`));
    const skipRow = (type, label) =>
      setting(
        label,
        null,
        segmented(
          Rules.SKIP_MODES[type].map((m) => ({ value: m, label: modeLabel[m] })),
          Rules.skipMode(pl(), type),
          (v) => {
            setPlayer({ [Rules.SETTING_KEYS[type]]: v });
            delay.paint();
          }
        )
      );
    const formats = Rules.VIDEO_FORMATS.map((v) => ({ value: v, label: t(`set.fmt.${v}`) }));
    // Nur der Player des Desktop-Programms (mpv-Fenster): Vollbild beim Start, Tastatur und Mausrad, Pausenbildschirm, Verhalten im Hintergrund. Auf dem
    // Handy laeuft der Player immer im Vollbild, haelt im Hintergrund an und laesst den Bildschirm an (Plan P22, B2)
    const desktop = state.platform === 'desktop';
    // Trailer und Pausenbildschirm: ohne ihren Schalter wirken die Zeilen darunter nicht (ausgeschaltet mit Satz, wie die Apple-App bei den Trailern)
    const trailerRows = [
      setting(t('set.trailerHome'), t('set.trailerHomeDesc'), toggle(state.settings.trailer?.home !== false, (v) => setTrailer({ home: v }), t('set.trailerHome'))),
      setting(t('set.trailerMuted'), t('set.trailerMutedDesc'), toggle(state.settings.trailer?.muted !== false, (v) => setTrailer({ muted: v }), t('set.trailerMuted'))),
      setting(t('set.trailerDelay'), t('set.trailerDelayDesc'), slider({ min: 0, max: 10, step: 1, value: state.settings.trailer?.delaySec ?? 0, format: (v) => `${v} s`, onInput: (v) => setTrailer({ delaySec: v }) })),
      setting(t('set.trailerFocus'), t('set.trailerFocusDesc'), slider({ min: 0, max: 60, step: 5, value: state.settings.trailer?.focusSec ?? 10, format: (v) => (v ? `${v} s` : t('set.off')), onInput: (v) => setTrailer({ focusSec: v }) })),
      setting(
        t('set.trailerStyle'),
        t('set.trailerStyleDesc'),
        segmented(
          [
            { value: 'corner', label: t('set.trailerStyleCorner') },
            { value: 'poster', label: t('set.trailerStylePoster') }
          ],
          state.settings.trailer?.focusStyle === 'poster' ? 'poster' : 'corner',
          (v) => setTrailer({ focusStyle: v })
        )
      ),
      setting(t('set.trailerVolume'), t('set.trailerVolumeDesc'), slider({ min: 5, max: 100, step: 5, value: state.settings.trailer?.volume ?? 10, format: fmtPercent, onInput: (v) => setTrailer({ volume: v }) })),
      setting(
        t('set.trailerQuality'),
        t('set.trailerQualityDesc'),
        segmented(
          [
            { value: '2160', label: t('set.trailerQ2160') },
            { value: '1080', label: 'Full HD' },
            { value: '720', label: '720p' }
          ],
          trailerTier(state.settings.trailer?.quality),
          (v) => setTrailer({ quality: v })
        )
      )
    ];
    const trailers = dependent(trailerRows, () => !!state.settings.trailer?.autoplay, (on) => (on ? '' : t('set.trailerUnused')));
    const pauseSecRow = setting(
      t('set.pauseScreenSec'),
      t('set.pauseScreenSecDesc'),
      menuSelect(
        [3, 6, 10, 20].map((v) => ({ value: v, label: `${v} s` })),
        pl().pauseScreenSec,
        (v) => setPlayer({ pauseScreenSec: v })
      )
    );
    const pause = dependent([pauseSecRow], () => pl().pauseScreen !== false, (on) => (on ? '' : t('set.pauseScreenUnused')));
    return h(
      'div',
      { class: 'settings-stack' },
      group(
        t('set.grp.start'),
        setting(t('set.autoNext'), t('set.autoNextDesc'), toggle(pl().autoplayNext, (v) => setPlayer({ autoplayNext: v }), t('set.autoNext'))),
        setting(t('set.rewind'), t('set.rewindDesc'), slider({ min: 0, max: 30, step: 1, value: pl().resumeRewindSec, format: (v) => `${v} s`, onInput: (v) => setPlayer({ resumeRewindSec: v }) })),
        desktop ? setting(t('set.fullscreenOnPlay'), t('set.fullscreenOnPlayDesc'), toggle(pl().fullscreenOnPlay, (v) => setPlayer({ fullscreenOnPlay: v }), t('set.fullscreenOnPlay'))) : null
      ),
      groupWithFoot(t('set.grp.skip'), delay.foot, skipRow('Intro', t('set.skipIntro')), skipRow('Outro', t('set.skipOutro')), skipRow('Recap', t('set.skipRecap')), skipRow('Preview', t('set.skipPreview')), delayRow),
      group(t('set.grp.image'), setting(t('set.videoFormat'), t('set.videoFormatDesc'), menuSelect(formats, Rules.videoFormat(pl().videoFormat), (v) => setPlayer({ videoFormat: v })))),
      groupWithFoot(
        t('set.grp.trailer'),
        trailers.foot,
        setting(
          t('set.trailerAuto'),
          t('set.trailerAutoDesc'),
          toggle(
            !!state.settings.trailer?.autoplay,
            (v) => {
              setTrailer({ autoplay: v });
              trailers.paint();
            },
            t('set.trailerAuto')
          )
        ),
        ...trailerRows
      ),
      !desktop ? null : group(
        t('set.grp.controls'),
        setting(t('set.seekSmall'), t('set.seekSmallDesc'), slider({ min: 1, max: 30, step: 1, value: pl().seekSmall, format: (v) => `${v} s`, onInput: (v) => setPlayer({ seekSmall: v }) })),
        setting(t('set.seekBig'), t('set.seekBigDesc'), slider({ min: 5, max: 120, step: 5, value: pl().seekBig, format: (v) => `${v} s`, onInput: (v) => setPlayer({ seekBig: v }) })),
        setting(
          t('set.wheel'),
          t('set.wheelDesc'),
          segmented(
            [
              { value: 'volume', label: t('set.wheelVolume') },
              { value: 'seek', label: t('set.wheelSeek') },
              { value: 'none', label: t('set.animOff') }
            ],
            pl().wheelAction,
            (v) => setPlayer({ wheelAction: v })
          )
        )
      ),
      !desktop
        ? null
        : groupWithFoot(
            t('set.grp.pause'),
            pause.foot,
            setting(
              t('set.pauseScreen'),
              t('set.pauseScreenDesc'),
              toggle(
                pl().pauseScreen,
                (v) => {
                  setPlayer({ pauseScreen: v });
                  pause.paint();
                },
                t('set.pauseScreen')
              )
            ),
            pauseSecRow
          ),
      !desktop ? null : group(
        t('set.grp.system'),
        setting(t('set.pauseOnMinimize'), t('set.pauseOnMinimizeDesc'), toggle(pl().pauseOnMinimize, (v) => setPlayer({ pauseOnMinimize: v }), t('set.pauseOnMinimize'))),
        setting(t('set.preventSleep'), t('set.preventSleepDesc'), toggle(pl().preventSleep, (v) => setPlayer({ preventSleep: v }), t('set.preventSleep')))
      ),
      // Andere Geraete (Plan P19, wie Einstellungen > Player > Andere Geraete der Apple-App): Standard an; aus heisst keine Abfrage der Sitzungen, den Stopp
      // anderer Geraete nimmt die App waehrend der Wiedergabe trotzdem an
      groupWithFoot(t('set.grp.otherDevices'), foot(t('set.handoffFoot')), setting(t('set.handoff'), null, toggle(pl().showHandoff !== false, (v) => setPlayer({ showHandoff: v }), t('set.handoff'))))
    );
  }

  // ---------- Netzwerk & Qualitaet ----------
  function networkPanel() {
    // Dieselben Stufen und Namen wie im Qualitaetsmenue des Players; ein gespeicherter anderer Wert steht dabei, solange er gewaehlt ist
    const stepName = (name) => (name === '4k' ? '4K' : name === '1080high' ? t('set.quality1080high') : `${name}p`);
    const bitrateLabel = ({ mbps, name }) => [name === 'auto' ? t('set.qualityAuto') : name !== 'setting' && stepName(name), fmtBitrate(mbps * 1e6)].filter(Boolean).join(' · ');
    const bitrate = (mbps) => window.JCBitrate.settingChoices(mbps).map((c) => ({ value: c.mbps, label: bitrateLabel(c) }));
    const buffers = [64, 128, 256, 512, 1024].map((v) => ({ value: v, label: v >= 1024 ? '1 GB' : `${v} MB` }));

    // Grenze des Servers: gilt nur ueber das Internet; im Heimnetz liest die App sie nicht (src/shared/jellyfin.js getStreamingLimits)
    const describeLimits = (l) => {
      if (!l) return '—';
      const unknown = l.serverView === null ? `${t('set.limitsUnknown')} · ` : '';
      if (l.home) return unknown + t('set.limitsLocal');
      const parts = [];
      if (l.user > 0) parts.push(`${t('set.limitsUser')} ${fmtBitrate(l.user)}`);
      if (l.server > 0) parts.push(`${t('set.limitsServer')} ${fmtBitrate(l.server)}`);
      let text = l.limitBps > 0 ? t('set.limitsRemote', { n: fmtBitrate(l.limitBps) }) + (parts.length > 1 ? ` (${parts.join(', ')})` : '') : t('set.limitsNone');
      if (l.limitStale) text += ` · ${t('set.limitsStale')}`;
      else if (!l.serverKnown && !(l.user > 0)) text += ` · ${t('set.limitsUnreadable')}`;
      return unknown + text;
    };
    const limitText = h('span', { class: 'setting-value' }, '…');
    const readLimits = async (force) => {
      limitText.textContent = describeLimits(await window.jc.streamingLimits(force).catch(() => null));
    };
    const check = h('button', { class: 'btn glass sm', type: 'button', onclick: () => runBusy(check, () => readLimits(true)) }, icon('refresh', 16), h('span', null, t('set.limitsCheck')));
    readLimits(false);

    // Ohne Transcoding gibt es keine eigene Grenze (src/shared/bitrate.js planBitrate): die Bitratengrenze ist dann ausgeschaltet, mit Satz
    const qualityRow = setting(t('set.quality'), t('set.qualityDesc'), menuSelect(bitrate, Number(pl().maxBitrateMbps) > 0 ? Number(pl().maxBitrateMbps) : 0, (v) => setPlayer({ maxBitrateMbps: v })));
    const quality = dependent([qualityRow], () => pl().allowTranscode !== false, (on) => (on ? '' : t('set.qualityUnused')));

    return h(
      'div',
      { class: 'settings-stack' },
      group(t('set.grp.limits'), setting(t('set.limits'), t('set.limitsDesc'), h('div', { class: 'row-gap' }, limitText, check))),
      groupWithFoot(
        t('set.grp.quality'),
        quality.foot,
        qualityRow,
        setting(
          t('set.allowTranscode'),
          t('set.allowTranscodeDesc'),
          toggle(
            pl().allowTranscode,
            (v) => {
              setPlayer({ allowTranscode: v });
              quality.paint();
            },
            t('set.allowTranscode')
          )
        )
      ),
      // Puffer (mpv) und eigene Zertifikate (src/main/net-fetch.js, mpv) gibt es nur im Desktop-Programm (Plan P22, B2)
      state.platform !== 'desktop'
        ? null
        : group(
            t('set.grp.buffer'),
            setting(t('set.buffer'), t('set.bufferDesc'), menuSelect(buffers, pl().bufferMb, (v) => setPlayer({ bufferMb: v }))),
            setting(t('set.readahead'), t('set.readaheadDesc'), slider({ min: 10, max: 120, step: 5, value: pl().readaheadSec, format: (v) => `${v} s`, onInput: (v) => setPlayer({ readaheadSec: v }) }))
          ),
      state.platform !== 'desktop' ? null : group(t('set.grp.security'), setting(t('set.selfSigned'), t('set.selfSignedDesc'), toggle(pl().allowSelfSigned, (v) => setPlayer({ allowSelfSigned: v }), t('set.selfSigned'))))
    );
  }

  // ---------- Allgemein ----------
  function generalPanel() {
    // mpv ist fest eingebaut: reine Statusanzeige, keine Auswahl.
    const engine = h('div', { class: 'mpv-status' });
    const paintMpv = (m) => {
      state.mpv = m;
      engine.replaceChildren();
      engine.classList.toggle('bad', !m?.ok);
      if (m?.ok) engine.append(icon('check-circle', 22), h('div', null, h('div', { class: 'setting-label' }, t('set.engineOk', { v: m.versionText })), h('div', { class: 'setting-desc' }, t('set.engineDesc'))));
      else engine.append(icon('info', 22), h('div', null, h('div', { class: 'setting-label' }, t('set.engineMissing')), h('div', { class: 'setting-desc' }, t('set.engineMissingDesc'))));
    };
    paintMpv(state.mpv);
    if (!state.mpv) window.jc.detectMpv().then(paintMpv).catch(() => {});

    const cacheText = h('span', { class: 'setting-value' }, '…');
    const paintCache = () => window.jc.cacheInfo().then((c) => (cacheText.textContent = tn('set.cacheInfo', c.images, { size: fmtSize(c.bytes) || '0 MB' })), () => {});
    paintCache();
    const clearCache = async () => {
      try {
        await window.jc.clearCache();
        toast(t('set.cacheCleared'));
      } catch (e) {
        toast(e.message, { type: 'error' });
      }
      await paintCache();
    };
    const clear = h('button', { class: 'btn glass sm', type: 'button', onclick: () => runBusy(clear, clearCache) }, icon('trash', 15), h('span', null, t('set.cacheClear')));

    const resetAll = async () => {
      if (!(await confirmDialog({ title: t('set.resetConfirm'), text: t('set.resetAllDesc'), confirmLabel: t('set.resetAll'), danger: true }))) return;
      try {
        await save(); // sonst kaeme eine noch nicht gespeicherte Aenderung hinterher
        state.settings = await window.jc.resetSettings();
        refreshAudioOut(); // Kanaele und Geraet stehen wieder auf "Automatisch": die Seiten nennen sonst weiter die Tonspur der alten Wahl
        document.dispatchEvent(new CustomEvent('relocalize')); // auch Sprache und Aussehen: der Rahmen entsteht neu
        toast(t('set.resetDone'));
      } catch (e) {
        toast(e.message, { type: 'error' });
      }
    };

    const desktop = state.platform === 'desktop'; // Engine, Autostart, Fensterwahl und Selbst-Aktualisierung gibt es nur im Desktop-Programm
    // "Minimiert starten" wirkt nur beim Start mit Windows (src/main/autostart.js): sonst ausgeschaltet, mit Satz
    const minimizedRow = desktop ? setting(t('set.startMinimized'), t('set.startMinimizedDesc'), toggle(gen().startMinimized, (v) => setGeneral({ startMinimized: v }), t('set.startMinimized'))) : null;
    const minimized = desktop ? dependent([minimizedRow], () => !!gen().autostart, (on) => (on ? '' : t('set.startMinimizedUnused'))) : null;
    return h(
      'div',
      { class: 'settings-stack' },
      desktop ? group(t('set.grp.engine'), h('div', { class: 'setting wide' }, engine)) : null,
      groupWithFoot(
        t('set.grp.app'),
        minimized?.foot,
        desktop
          ? setting(
              t('set.autostart'),
              state.autostartSupported ? t('set.autostartDesc') : t('set.autostartDev'),
              toggle(
                gen().autostart,
                (v) => {
                  setGeneral({ autostart: v });
                  minimized.paint();
                },
                t('set.autostart')
              )
            )
          : null,
        minimizedRow,
        desktop ? setting(t('set.rememberWindow'), t('set.rememberWindowDesc'), toggle(gen().rememberWindow, (v) => setGeneral({ rememberWindow: v }), t('set.rememberWindow'))) : null,
        setting(t('set.spoiler'), t('set.spoilerDesc'), toggle(gen().spoilerProtection, (v) => setGeneral({ spoilerProtection: v }), t('set.spoiler')))
      ),
      desktop
        ? group(
            t('upd.title'),
            setting(t('set.autoUpdate'), t('set.autoUpdateDesc'), toggle(gen().autoUpdate, (v) => setGeneral({ autoUpdate: v }), t('set.autoUpdate')))
          )
        : null,
      group(
        t('set.grp.data'),
        setting(t('set.cache'), null, h('div', { class: 'row-gap' }, cacheText, clear)),
        // Wiedergabe-Protokoll gibt es nur im Desktop-Programm (src/main/playback-log.js); Frist wie LogRetention der Apple-App
        desktop
          ? setting(
              t('set.logRetention'),
              t('set.logRetentionDesc'),
              segmented(
                LOG_DAYS.map((n) => ({ value: n, label: tn('set.daysN', n) })),
                LOG_DAYS.includes(gen().logRetentionDays) ? gen().logRetentionDays : 7,
                (n) => setGeneral({ logRetentionDays: n })
              )
            )
          : null,
        setting(t('set.resetAllLabel'), t('set.resetAllDesc'), h('button', { class: 'btn danger sm', type: 'button', onclick: resetAll }, icon('refresh', 15), h('span', null, t('set.resetAll'))))
      )
    );
  }

  const panels = {
    account: () => accountPanel(page, query.get('profile')),
    behavior: behaviorPanel,
    subtitles: subtitlesPanel,
    network: networkPanel,
    video: videoPanel,
    audio: audioPanel,
    appearance: appearancePanel,
    home: homePanel,
    libraries: librariesPanel,
    seerr: () => seerrPanel(page),
    notifications: () => notificationsPanel(page),
    discord: () => discordPanel(page),
    general: generalPanel,
    about: () => aboutPanel(page)
  };
  panel.append(panels[section]());

  return { id: section, panel, destroy: () => life.abort() };
}
