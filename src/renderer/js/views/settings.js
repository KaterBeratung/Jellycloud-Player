import { h, icon } from '../dom.js';
import { t, setLocale, getLocale } from '../i18n.js';
import { state, updateSettings, activeServer } from '../state.js';
import { applyAppearance, THEMES, SWATCHES, DEFAULT_ACCENT, isHexColor } from '../theme.js';
import { openMenu, segmented, slider, toast, toggle, confirmDialog, middleText } from '../ui.js';
import { glowSection } from './glow-settings.js';
import { debounce, langName, fmtSize } from '../utils.js';
import { trailerTier } from '../trailer.js';
import { invalidate } from '../router.js';
import { runSeerrCheck, seerrState } from '../connection.js';
import { applyNotices } from '../notices.js';
import { libraryMemory, setRemembering, moveLibraryMemory } from '../library-memory.js';

// Bereiche der Einstellungen (Icon fuer die Seitenleiste)
// Reihenfolge der Apple-App (SettingsView: Konto; Player, Erscheinungsbild, Startseite; Seerr, Mitteilungen, Info, Plan P23). Der Player der
// Apple-App ist hier auf Wiedergabe, Sprache & Untertitel und Netzwerk verteilt; dahinter stehen die Bereiche, die es nur im Desktop-Programm gibt
// (Bild & HDR, Ton, Discord) und "Allgemein" an der Stelle vor Info.
const SECTIONS = [
  ['account', 'user-fill'],
  ['behavior', 'play-circle-fill'],
  ['subtitles', 'subtitles-fill'],
  ['network', 'globe-fill'],
  ['video', 'monitor-fill'],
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
/** Datenschutzerklaerung von Jellycloud, unter Info leicht erreichbar (wie die Apple-App, Build 101). */
const PRIVACY_URL = 'https://jellycloud.de/datenschutz/';
/** Aufbewahrung der Protokolle in Tagen (RETENTION_DAYS in src/main/playback-log.js). */
const LOG_DAYS = [1, 7, 14, 30];

const LANGS = ['de', 'en', 'fr', 'es', 'it', 'pt', 'nl', 'pl', 'ru', 'tr', 'ja', 'ko', 'zh', 'sv', 'da', 'no', 'fi', 'cs', 'hu', 'ar', 'he', 'el', 'uk', 'ro'];
const SUB_COLORS = ['#ffffff', '#ffe066', '#7ee8fa', '#8cff9e', '#ff9ecb'];
const FONTS = ['Segoe UI', 'Arial', 'Verdana', 'Tahoma', 'Trebuchet MS', 'Calibri', 'Georgia', 'Consolas'];

/** Diagnose fuer Handy und Browser (Einstellungen > Info): Plattform, ob die Huelle der App geladen ist (sonst mit Grund) und die Version der Browser-Engine; hilft beim Melden von Fehlern. */
function diagLine() {
  const engine = /Chrome\/(\d+)/.exec(navigator.userAgent)?.[1] ?? '?';
  const shell = ['android', 'ios'].includes(state.platform) ? (window.JCHost ? 'ok' : `missing${window.JCHostError ? `: ${window.JCHostError}` : ''}`) : '-';
  return t('set.diag', { p: state.platform, h: shell, v: engine });
}

function setting(label, desc, control, { wide = false } = {}) {
  // Schieberegler und Felder ohne eigenen Namen heissen fuer Bildschirmleser wie ihre Zeile (Plan P23, B1: vorher ohne Namen)
  if (control instanceof Element) for (const el of control.matches('input, select, textarea') ? [control] : control.querySelectorAll('input, select, textarea')) if (!el.hasAttribute('aria-label')) el.setAttribute('aria-label', label);
  return h('div', { class: `setting${wide ? ' wide' : ''}` }, h('div', { class: 'setting-text' }, h('div', { class: 'setting-label' }, label), desc ? h('div', { class: 'setting-desc' }, desc) : null), h('div', { class: 'setting-control' }, control));
}

/**
 * Eingabe als Zeile der Karte (Apple-App 113.11, SettingsFieldRow, wie die Einstellungen von iOS): Bezeichnung links, Eingabe rechts in der Spalte der
 * Werte, ohne Kapsel. Die ganze Zeile beschriftet das Feld: ein Klick irgendwo darauf setzt den Cursor hinein. Mehrfach aufrufbar (die Seite baut neu auf).
 */
function fieldRow(label, input) {
  input.classList.remove('field');
  input.classList.add('row-input');
  if (!input.hasAttribute('aria-label')) input.setAttribute('aria-label', label);
  return h('label', { class: 'setting field-row' }, h('span', { class: 'setting-label' }, label), input);
}

/** Adresse ohne Schema und schliessenden Schraegstrich ("192.168.1.10:8096"), wie die Apple-App bei "Verbunden über" (StoredAccount.address). */
const bareAddress = (url) => String(url ?? '').replace(/^https?:\/\//i, '').replace(/\/+$/, '');


const group = (title, ...rows) => h('div', { class: 'settings-block' }, title ? h('h3', { class: 'group-title' }, title) : null, h('div', { class: 'settings-group' }, rows));
/** Gruppe mit Hinweis darunter (Text des Hinweises setzt, wer ihn braucht). */
const groupWithFoot = (title, foot, ...rows) => h('div', { class: 'settings-block' }, title ? h('h3', { class: 'group-title' }, title) : null, h('div', { class: 'settings-group' }, rows), foot);

/**
 * Einstellung ohne Wirkung im gewaehlten Zusammenhang (Regel der Apple-App, Notizen/design-system.md): die Zeile bleibt sichtbar, ist ausgeschaltet
 * (grau, nimmt nichts an, der Fokus springt ueber sie), und der Hinweis unter der Gruppe sagt in einem Satz warum. Was zu einer Plattform nicht gehoert,
 * steht dagegen gar nicht da (wie die Trailer der Apple-App nur auf Apple TV und dem Mac).
 */
function setRowsEnabled(rows, on) {
  for (const row of rows) {
    if (!row) continue;
    row.classList.toggle('is-off', !on);
    row.setAttribute('aria-disabled', String(!on));
    row.querySelectorAll('button, input, select, textarea').forEach((el) => (el.disabled = !on));
  }
}

/** Auswahlknopf mit Menue. options: [{ value, label, sub }] oder eine Funktion (Wert) => Liste, wenn die Liste von der Wahl abhaengt. */
function menuSelect(options, value, onChange) {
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

export function settingsView({ section, query: q }) {
  section = ALIASES[section] ?? section;
  let query = q ?? new URLSearchParams(); // Konto: ?profile=<Kennung> oeffnet das Bearbeiten eines Profils
  const el = h('div', { class: 'page settings', 'data-glow': 'settings' });
  const nav = h('nav', { class: 'settings-nav' });
  const panel = h('div', { class: 'settings-panel' });
  el.append(h('h1', { class: 'page-title' }, t('nav.settings')), h('div', { class: 'settings-layout' }, nav, panel));

  const app = () => state.settings.appearance;
  const pl = () => state.settings.player;
  const gen = () => state.settings.general;
  const cleanups = []; // beim Verlassen der Ansicht abzuraeumen (Ereignis-Abonnements)

  // Aenderungen sofort anwenden, gebuendelt speichern (Slider loesen sehr viele Ereignisse aus).
  let queued = {};
  const flush = debounce(() => {
    const patch = queued;
    queued = {};
    updateSettings(patch).catch((e) => toast(e.message, { type: 'error' }));
  }, 250);
  const saveSoon = (patch) => {
    for (const [sec, values] of Object.entries(patch)) queued[sec] = { ...(queued[sec] ?? {}), ...values };
    flush();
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
      swatches.querySelectorAll('.swatch[data-color]').forEach((s) => s.classList.toggle('on', s.dataset.color === cur));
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
    const reset = h('button', { class: 'btn glass sm', type: 'button', title: t('set.reset') }, icon('refresh', 15), h('span', null, t('set.reset')));
    reset.addEventListener('click', () => setAccent(DEFAULT_ACCENT));
    swatches.append(h('label', { class: 'swatch custom', title: t('set.accentCustom') }, icon('plus', 16), color));
    const accentControl = h('div', { class: 'accent-control' }, swatches, h('div', { class: 'accent-hex' }, hex, reset));
    mark();

    return h(
      'div',
      { class: 'settings-stack' },
      group(null, setting(t('set.theme'), t('set.themeDesc'), themes, { wide: true }), setting(t('set.accent'), t('set.accentDesc'), accentControl, { wide: true })),
      // Ambient Glow direkt nach Design und Akzentfarbe (Reihenfolge der Apple-App); die ganze Einstellung wird gespeichert
      glowSection({ save: (g) => saveSoon({ glow: g }), setting, group }).el,
      group(
        null,
        setting(t('set.posterSize'), t('set.posterSizeDesc'), slider({ min: 120, max: 260, step: 4, value: app().posterSize, format: (v) => `${v}px`, onInput: (v) => setAppearance({ posterSize: v }) })),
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
              state.settings.language = v;
              await updateSettings({ language: v });
              setLocale(v === 'auto' ? navigator.language : v);
              document.dispatchEvent(new CustomEvent('relocalize'));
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
    const libs = () => state.views.filter((v) => ['movies', 'tvshows'].includes(v.CollectionType));
    const labelOf = (id) => {
      if (id.startsWith('latest:')) return t('home.latestIn', { name: state.views.find((v) => v.Id === id.slice(7))?.Name ?? '…' });
      if (HomeRows.DISCOVER_ROWS.includes(id) || id === HomeRows.MY_REQUESTS || id === HomeRows.WATCHLIST) return t('set.rowSeerr', { name: t(`home.${id}`) });
      return { continue: t('home.continue'), nextUp: t('home.nextUp'), favorites: t('home.favorites'), trending: t('set.rowTrending'), top10Movies: t('top10.movies'), top10Series: t('top10.series') }[id] ?? id;
    };
    const presentIds = () => HomeRows.defaultOrder(libs().map((v) => v.Id));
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
      list.replaceChildren(
        ...ids.map((id, i) => {
          const name = labelOf(id);
          const lock = locked(id);
          const line = h('div', { class: `home-row${isOff(id) || lock ? ' off' : ''}${lock ? ' locked' : ''}`, 'data-row': id });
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

    const resetBtn = h('button', { class: 'btn glass sm', type: 'button' }, t('set.homeResetBtn'));
    resetBtn.addEventListener('click', () => {
      state.settings.home = HomeRows.homeConfig(HomeRows.DEFAULTS);
      saveSoon({ home: structuredClone(HomeRows.DEFAULTS) });
      setAppearance({ heroAutoplay: true });
      toast(t('set.homeResetDone'));
      panel.replaceChildren(homePanel());
    });

    // ---------- Top 10 (wie TopTenSettingsSection der Apple-App): Zeitraum (nur, was Seerr liefert), "Aktuell" und der Fusstext ----------
    const Rankings = window.JCRankings;
    const lang = getLocale();
    const current = h('span', { class: 'setting-value small', 'aria-live': 'polite' }, Rankings.currentLine({ connected: !!state.seerr, loading: !!state.seerr }, lang));
    const topFoot = h('p', { class: 'group-foot' });
    const windowHost = h('div', { class: 'top10-window' });
    let honors = null;
    const paintTop = async ({ load = false } = {}) => {
      const connected = !!state.seerr;
      topFoot.textContent = Rankings.footer({ connected, honors }, lang);
      if (!connected) return (current.textContent = Rankings.currentLine({ connected }, lang));
      const w = cfg().rankingWindow;
      try {
        let st = await window.jc.topTenStatus({ window: w });
        honors = st.honors;
        paintWindow();
        current.textContent = Rankings.currentLine({ connected: st.available, result: st.result, loading: st.loading || (load && st.available && !st.result), failure: st.failure }, lang);
        if (load && st.available && !st.result) {
          await window.jc.topTen({ window: w }).catch(() => {});
          st = await window.jc.topTenStatus({ window: w });
          honors = st.honors;
          paintWindow();
          current.textContent = Rankings.currentLine({ connected: st.available, result: st.result, loading: st.loading, failure: st.failure }, lang);
        }
        topFoot.textContent = Rankings.footer({ connected: st.available, honors }, lang);
      } catch {
        current.textContent = Rankings.currentLine({ connected, failure: true }, lang);
      }
    };
    function paintWindow() {
      const options = Rankings.windows(honors);
      if (!state.seerr) return windowHost.replaceChildren();
      if (options.length > 1) {
        windowHost.replaceChildren(
          segmented(
            options.map((w) => ({ value: w, label: Rankings.windowTitle(w, lang) })),
            cfg().rankingWindow,
            (w) => {
              setHome({ rankingWindow: w }); // die Startseite baut sich mit dem neuen Zeitraum neu auf (LIVE_VIEW_KEYS)
              paintTop({ load: true });
            }
          )
        );
      } else {
        windowHost.replaceChildren(h('span', { class: 'setting-value small' }, Rankings.windowTitle(options[0], lang)));
      }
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
      h(
        'div',
        { class: 'settings-block top10-settings' },
        h('h3', { class: 'group-title' }, t('set.top10Group')),
        h('div', { class: 'settings-group' }, ...(state.seerr ? [setting(t('set.top10Window'), null, windowHost)] : []), setting(t('set.top10Current'), null, current)),
        topFoot
      ),
      group(t('set.homeRowsGroup'), h('div', { class: 'home-rows-note' }, t('set.homeRowsDesc') + (state.seerr ? '' : ` ${t('set.homeRowsNoSeerr')}`)), list),
      group(null, setting(t('set.homeReset'), t('set.homeResetDesc'), resetBtn))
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
    let devices = null;
    const devLabel = h('span', null, pl().audioDevice === 'auto' ? t('set.auto') : pl().audioDevice);
    const devBtn = h('button', { class: 'btn glass sm select', type: 'button' }, devLabel, icon('chevron-down', 14));
    window.jc.audioDevices().then((list) => {
      devices = list;
      const cur = list.find((d) => d.id === pl().audioDevice);
      if (cur) devLabel.textContent = cur.id === 'auto' ? t('set.auto') : cur.name;
    }).catch(() => {});
    devBtn.addEventListener('click', async () => {
      if (!devices) devices = await window.jc.audioDevices().catch(() => []);
      openMenu(devBtn, devices.map((d) => ({ id: d.id, label: d.id === 'auto' ? t('set.auto') : d.name, selected: d.id === pl().audioDevice })), {
        align: 'right',
        maxHeight: 420,
        onPick: (e) => {
          devLabel.textContent = e.label;
          setPlayer({ audioDevice: e.id });
        }
      });
    });
    // Was die App erkannt hat und wie sie den Ton ausgibt (macht die automatische Wahl nachvollziehbar)
    const detectedText = h('span', { class: 'muted' }, '…');
    const detectedRow = setting(t('set.audioDetected'), t('set.audioDetectedDesc'), detectedText);
    const describeOutput = (o) => {
      const mode = o.channels === 'auto-safe' ? (o.outChannels === 6 ? '5.1' : o.outChannels === 8 ? '7.1' : o.outChannels === 2 ? 'Stereo' : t('set.auto')) : o.channels === 'stereo' ? 'Stereo' : o.channels;
      const parts = [o.device ? `${o.device.name} (${o.device.channels || '?'} ${t('set.channelsShort')}) → ${mode}` : t('set.audioUnknown')];
      if (o.passthroughBlocked) parts.push(t('set.passthroughBlocked'));
      return parts.join(' · ');
    };
    window.jc.audioOutput().then((o) => (detectedText.textContent = describeOutput(o))).catch(() => (detectedRow.hidden = true));
    // "WASAPI exklusiv" wirkt nur mit Passthrough (src/main/audio-output.js: exclusive = passthrough && audioExclusive)
    const outputFoot = h('p', { class: 'group-foot', 'aria-live': 'polite' });
    const exclusiveRow = setting(t('set.exclusive'), t('set.exclusiveDesc'), toggle(pl().audioExclusive, (v) => setPlayer({ audioExclusive: v }), t('set.exclusive')));
    const paintExclusive = () => {
      const on = !!pl().audioPassthrough;
      setRowsEnabled([exclusiveRow], on);
      outputFoot.textContent = on ? '' : t('set.exclusiveUnused');
      outputFoot.hidden = on;
    };
    paintExclusive();
    return h(
      'div',
      { class: 'settings-stack' },
      groupWithFoot(
        t('set.grp.output'),
        outputFoot,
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
              paintExclusive();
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
    SUB_COLORS.forEach((c) => {
      const b = h('button', { class: `swatch${pl().subtitleColor.toLowerCase() === c ? ' on' : ''}`, type: 'button', 'data-color': c, 'aria-label': c });
      b.style.setProperty('--c', c);
      b.addEventListener('click', () => {
        colors.querySelectorAll('.swatch').forEach((x) => x.classList.toggle('on', x === b));
        set({ subtitleColor: c });
      });
      colors.append(b);
    });

    // Untertitel wie die Apple-App (Plan P23, E-P3): ein Hinweis je Modus; die Untertitelsprache wirkt nur bei "Nur erzwungene", "Immer" und "Smart"
    // (JCMedia.subtitleModeNeedsLanguage, dieselbe Regel waehlt die Spur), sonst ist sie ausgeschaltet und der Hinweis sagt warum
    const SUB_MODES = ['server', 'off', 'forced', 'always', 'smart'];
    const subFoot = h('p', { class: 'group-foot', 'aria-live': 'polite' });
    const subLangRow = setting(t('set.subLang'), t('set.subLangDesc'), menuSelect(langOptions(t('set.subLangUi')), pl().subtitleLanguage, (v) => setPlayer({ subtitleLanguage: v })));
    const paintSubMode = () => {
      const mode = SUB_MODES.includes(pl().subtitleMode) ? pl().subtitleMode : 'server';
      const needs = window.JCMedia.subtitleModeNeedsLanguage(mode);
      setRowsEnabled([subLangRow], needs);
      subFoot.textContent = needs ? t(`set.subHint.${mode}`) : `${t(`set.subHint.${mode}`)} ${t(`set.subLangUnused.${mode}`)}`;
    };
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
          paintSubMode();
        }
      )
    );
    paintSubMode();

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
      groupWithFoot(t('set.grp.subtitles'), subFoot, subModeRow, subLangRow),
      group(
        t('set.grp.style'),
        h('div', { class: 'setting wide' }, preview),
        setting(t('set.subScale'), t('set.subScaleDesc'), slider({ min: 0.5, max: 2, step: 0.05, value: pl().subtitleScale, format: (v) => `${Math.round(v * 100)}%`, onInput: (v) => set({ subtitleScale: v }) })),
        setting(t('set.subPos'), t('set.subPosDesc'), slider({ min: 50, max: 100, step: 1, value: pl().subtitlePos, format: (v) => `${v}%`, onInput: (v) => set({ subtitlePos: v }) })),
        setting(t('set.subColor'), null, colors),
        // Android (Media3) zeichnet die Umrandung in fester Staerke und kennt die Schriften von Windows nicht: dort ein Schalter und keine Schriftwahl (Plan P22, B2)
        desktop
          ? setting(t('set.subOutline'), null, slider({ min: 0, max: 6, step: 0.5, value: pl().subtitleOutline, format: (v) => `${v} px`, onInput: (v) => set({ subtitleOutline: v }) }))
          : setting(t('set.subOutline'), null, toggle(pl().subtitleOutline > 0, (v) => set({ subtitleOutline: v ? 2 : 0 }), t('set.subOutline'))),
        setting(t('set.subBackground'), t('set.subBackgroundDesc'), slider({ min: 0, max: 80, step: 5, value: pl().subtitleBackground, format: (v) => `${v}%`, onInput: (v) => set({ subtitleBackground: v }) })),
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
    const skipPrefs = { ...pl() };
    const delayHost = h('div');
    const skipFoot = h('p', { class: 'group-foot' });
    const paintSkipDelay = () => {
      const auto = Rules.skipsAutomatically(skipPrefs);
      delayHost.replaceChildren(
        menuSelect(
          Rules.SKIP_DELAYS.map((v) => ({ value: v, label: v ? t('set.skipAfter', { n: v }) : t('set.skipNow') })),
          Rules.skipDelay(skipPrefs),
          (v) => {
            skipPrefs.skipDelay = v;
            setPlayer({ skipDelay: v });
          }
        )
      );
      delayHost.querySelector('button').disabled = !auto;
      delayHost.closest('.setting')?.classList.toggle('is-off', !auto);
      skipFoot.textContent = auto ? t('set.skipFoot') : `${t('set.skipFoot')} ${t('set.skipDelayUnused')}`;
    };
    const skipRow = (type, label) => {
      const key = Rules.SETTING_KEYS[type];
      return setting(
        label,
        null,
        segmented(
          Rules.SKIP_MODES[type].map((m) => ({ value: m, label: modeLabel[m] })),
          Rules.skipMode(skipPrefs, type),
          (v) => {
            skipPrefs[key] = v;
            setPlayer({ [key]: v });
            paintSkipDelay();
          }
        )
      );
    };
    const delayRow = setting(t('set.skipDelay'), null, delayHost);
    const formats = Rules.VIDEO_FORMATS.map((v) => ({ value: v, label: t(`set.fmt.${v}`) }));
    // Nur der Player des Desktop-Programms (mpv-Fenster): Vollbild beim Start, Tastatur und Mausrad, Pausenbildschirm, Verhalten im Hintergrund. Auf dem
    // Handy laeuft der Player immer im Vollbild, haelt im Hintergrund an und laesst den Bildschirm an (Plan P22, B2)
    const desktop = state.platform === 'desktop';
    // Trailer und Pausenbildschirm: ohne ihren Schalter wirken die Zeilen darunter nicht (ausgeschaltet mit Satz, wie die Apple-App bei den Trailern)
    const trailerFoot = h('p', { class: 'group-foot', 'aria-live': 'polite' });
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
      setting(t('set.trailerVolume'), t('set.trailerVolumeDesc'), slider({ min: 5, max: 100, step: 5, value: state.settings.trailer?.volume ?? 10, format: (v) => `${v}%`, onInput: (v) => setTrailer({ volume: v }) })),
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
    const paintTrailer = () => {
      const on = !!state.settings.trailer?.autoplay;
      setRowsEnabled(trailerRows, on);
      trailerFoot.textContent = on ? '' : t('set.trailerUnused');
      trailerFoot.hidden = on;
    };
    const pauseFoot = h('p', { class: 'group-foot', 'aria-live': 'polite' });
    const pauseSecRow = setting(
      t('set.pauseScreenSec'),
      t('set.pauseScreenSecDesc'),
      menuSelect(
        [3, 6, 10, 20].map((v) => ({ value: v, label: `${v} s` })),
        pl().pauseScreenSec,
        (v) => setPlayer({ pauseScreenSec: v })
      )
    );
    const paintPause = () => {
      const on = pl().pauseScreen !== false;
      setRowsEnabled([pauseSecRow], on);
      pauseFoot.textContent = on ? '' : t('set.pauseScreenUnused');
      pauseFoot.hidden = on;
    };
    paintTrailer();
    paintPause();
    const panel = h(
      'div',
      { class: 'settings-stack' },
      group(
        t('set.grp.start'),
        setting(t('set.autoNext'), t('set.autoNextDesc'), toggle(pl().autoplayNext, (v) => setPlayer({ autoplayNext: v }), t('set.autoNext'))),
        setting(t('set.rewind'), t('set.rewindDesc'), slider({ min: 0, max: 30, step: 1, value: pl().resumeRewindSec, format: (v) => `${v} s`, onInput: (v) => setPlayer({ resumeRewindSec: v }) })),
        desktop ? setting(t('set.fullscreenOnPlay'), t('set.fullscreenOnPlayDesc'), toggle(pl().fullscreenOnPlay, (v) => setPlayer({ fullscreenOnPlay: v }), t('set.fullscreenOnPlay'))) : null
      ),
      h(
        'div',
        { class: 'settings-block' },
        h('h3', { class: 'group-title' }, t('set.grp.skip')),
        h('div', { class: 'settings-group' }, skipRow('Intro', t('set.skipIntro')), skipRow('Outro', t('set.skipOutro')), skipRow('Recap', t('set.skipRecap')), skipRow('Preview', t('set.skipPreview')), delayRow),
        skipFoot
      ),
      group(t('set.grp.image'), setting(t('set.videoFormat'), t('set.videoFormatDesc'), menuSelect(formats, Rules.videoFormat(pl().videoFormat), (v) => setPlayer({ videoFormat: v })))),
      groupWithFoot(
        t('set.grp.trailer'),
        trailerFoot,
        setting(
          t('set.trailerAuto'),
          t('set.trailerAutoDesc'),
          toggle(
            !!state.settings.trailer?.autoplay,
            (v) => {
              setTrailer({ autoplay: v });
              paintTrailer();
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
            pauseFoot,
            setting(
              t('set.pauseScreen'),
              t('set.pauseScreenDesc'),
              toggle(
                pl().pauseScreen,
                (v) => {
                  setPlayer({ pauseScreen: v });
                  paintPause();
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
      h(
        'div',
        { class: 'settings-block' },
        h('h3', { class: 'group-title' }, t('set.grp.otherDevices')),
        h('div', { class: 'settings-group' }, setting(t('set.handoff'), null, toggle(pl().showHandoff !== false, (v) => setPlayer({ showHandoff: v }), t('set.handoff')))),
        foot(t('set.handoffFoot'))
      )
    );
    paintSkipDelay();
    return panel;
  }

  // ---------- Netzwerk & Qualitaet ----------
  function networkPanel() {
    // Dieselben Stufen und Namen wie im Qualitaetsmenue des Players; ein gespeicherter anderer Wert steht dabei, solange er gewaehlt ist
    const stepName = (name) => (name === '4k' ? '4K' : name === '1080high' ? t('set.quality1080high') : `${name}p`);
    const bitrateLabel = ({ mbps, name }) => (name === 'auto' ? t('set.qualityAuto') : name === 'setting' ? `${mbps} Mbit/s` : `${stepName(name)} · ${mbps} Mbit/s`);
    const bitrate = (mbps) => window.JCBitrate.settingChoices(mbps).map((c) => ({ value: c.mbps, label: bitrateLabel(c) }));
    const buffers = [64, 128, 256, 512, 1024].map((v) => ({ value: v, label: v >= 1024 ? '1 GB' : `${v} MB` }));

    // Grenze des Servers: gilt nur ueber das Internet; im Heimnetz liest die App sie nicht (src/shared/jellyfin.js getStreamingLimits)
    const mbit = (bps) => `${+(bps / 1e6).toFixed(1)} Mbit/s`;
    const describeLimits = (l) => {
      if (!l) return '—';
      const unknown = l.serverView === null ? `${t('set.limitsUnknown')} · ` : '';
      if (l.home) return unknown + t('set.limitsLocal');
      const parts = [];
      if (l.user > 0) parts.push(`${t('set.limitsUser')} ${mbit(l.user)}`);
      if (l.server > 0) parts.push(`${t('set.limitsServer')} ${mbit(l.server)}`);
      let text = l.limitBps > 0 ? t('set.limitsRemote', { n: mbit(l.limitBps) }) + (parts.length > 1 ? ` (${parts.join(', ')})` : '') : t('set.limitsNone');
      if (l.limitStale) text += ` · ${t('set.limitsStale')}`;
      else if (!l.serverKnown && !(l.user > 0)) text += ` · ${t('set.limitsUnreadable')}`;
      return unknown + text;
    };
    const limitText = h('span', { class: 'setting-desc limit-text' }, '…');
    const check = h('button', { class: 'btn glass sm', type: 'button' }, icon('refresh', 16), h('span', null, t('set.limitsCheck')));
    const limitRow = setting(t('set.limits'), t('set.limitsDesc'), h('div', { class: 'row-gap' }, limitText, check));
    const paintLimits = (force) => {
      limitText.textContent = '…';
      return window.jc.streamingLimits(force).then((l) => (limitText.textContent = describeLimits(l))).catch(() => (limitRow.hidden = true));
    };
    check.addEventListener('click', () => paintLimits(true));
    paintLimits(false);

    // Ohne Transcoding gibt es keine eigene Grenze (src/shared/bitrate.js planBitrate): die Bitratengrenze ist dann ausgeschaltet, mit Satz
    const qualityFoot = h('p', { class: 'group-foot', 'aria-live': 'polite' });
    const qualityRow = setting(t('set.quality'), t('set.qualityDesc'), menuSelect(bitrate, Number(pl().maxBitrateMbps) > 0 ? Number(pl().maxBitrateMbps) : 0, (v) => setPlayer({ maxBitrateMbps: v })));
    const paintQuality = () => {
      const on = pl().allowTranscode !== false;
      setRowsEnabled([qualityRow], on);
      qualityFoot.textContent = on ? '' : t('set.qualityUnused');
      qualityFoot.hidden = on;
    };
    paintQuality();

    return h(
      'div',
      { class: 'settings-stack' },
      group(t('set.grp.limits'), limitRow),
      groupWithFoot(
        t('set.grp.quality'),
        qualityFoot,
        qualityRow,
        setting(
          t('set.allowTranscode'),
          t('set.allowTranscodeDesc'),
          toggle(
            pl().allowTranscode,
            (v) => {
              setPlayer({ allowTranscode: v });
              paintQuality();
            },
            t('set.allowTranscode')
          )
        )
      ),
      // Puffer und eigene Zertifikate gelten nur fuer mpv im Desktop-Programm (Plan P22, B2)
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

    const cacheText = h('span', { class: 'setting-desc' }, '…');
    const paintCache = () =>
      window.jc.cacheInfo().then((c) => {
        cacheText.textContent = t('set.cacheInfo', { n: c.images, size: fmtSize(c.bytes) || '0 MB' });
      }).catch(() => {});
    paintCache();
    const clear = h('button', { class: 'btn glass sm', type: 'button' }, icon('trash', 15), h('span', null, t('set.cacheClear')));
    clear.addEventListener('click', async () => {
      await window.jc.clearCache();
      toast(t('set.cacheCleared'));
      paintCache();
    });

    const resetBtn = h('button', { class: 'btn danger sm', type: 'button' }, icon('refresh', 15), h('span', null, t('set.resetAll')));
    let armed = null;
    resetBtn.addEventListener('click', async () => {
      if (!armed) {
        resetBtn.querySelector('span:last-child').textContent = t('set.resetConfirm');
        armed = setTimeout(() => {
          armed = null;
          resetBtn.querySelector('span:last-child').textContent = t('set.resetAll');
        }, 4000);
        return;
      }
      clearTimeout(armed);
      armed = null;
      try {
        state.settings = await window.jc.resetSettings();
        toast(t('set.resetDone'));
        document.dispatchEvent(new CustomEvent('relocalize'));
      } catch (e) {
        toast(e.message, { type: 'error' });
      }
    });

    const desktop = state.platform === 'desktop'; // Engine, Autostart, Fensterwahl und Selbst-Aktualisierung gibt es nur im Desktop-Programm
    // "Minimiert starten" wirkt nur beim Start mit Windows (src/main/autostart.js): sonst ausgeschaltet, mit Satz
    const appFoot = h('p', { class: 'group-foot', 'aria-live': 'polite' });
    const minimizedRow = desktop ? setting(t('set.startMinimized'), t('set.startMinimizedDesc'), toggle(gen().startMinimized, (v) => setGeneral({ startMinimized: v }), t('set.startMinimized'))) : null;
    const paintMinimized = () => {
      if (!minimizedRow) return (appFoot.hidden = true);
      const on = !!gen().autostart;
      setRowsEnabled([minimizedRow], on);
      appFoot.textContent = on ? '' : t('set.startMinimizedUnused');
      appFoot.hidden = on;
    };
    paintMinimized();
    return h(
      'div',
      { class: 'settings-stack' },
      desktop ? group(t('set.grp.engine'), h('div', { class: 'setting wide' }, engine)) : null,
      groupWithFoot(
        t('set.grp.app'),
        appFoot,
        desktop
          ? setting(
              t('set.autostart'),
              state.autostartSupported ? t('set.autostartDesc') : t('set.autostartDev'),
              toggle(
                gen().autostart,
                (v) => {
                  setGeneral({ autostart: v });
                  paintMinimized();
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
                LOG_DAYS.map((n) => ({ value: n, label: n === 1 ? t('set.days1') : t('set.daysN', { n }) })),
                LOG_DAYS.includes(gen().logRetentionDays) ? gen().logRetentionDays : 7,
                (n) => setGeneral({ logRetentionDays: n })
              )
            )
          : null,
        setting(t('set.resetAllLabel'), t('set.resetAllDesc'), resetBtn)
      )
    );
  }

  // ---------- Konto (wie die Apple-App: SettingsView+Account, ProfileEditor) ----------
  const displayName = (s) => s?.label || s?.userName || '';
  /** Zeile mit Wert (Server, Benutzer, Adresse, Verbindung). */
  const infoRow = (label, value, { small = false } = {}) => h('div', { class: 'setting info-row' }, h('div', { class: 'setting-label' }, label), h('div', { class: `info-value${small ? ' small' : ''}` }, value));
  /** Zeile, die etwas oeffnet oder ausloest (Profil, Hinzufuegen, Quick Connect, Abmelden); mit href ein Link, sonst ein Knopf. */
  function linkRow({ ico, label, sub = '', trail = null, href = null, onclick = null, danger = false, chevron = true, cls = '' }) {
    const body = [icon(ico, 20), h('span', { class: 'link-row-text' }, h('span', { class: 'link-row-label' }, label), sub ? h('span', { class: 'link-row-sub' }, sub) : null), trail, chevron ? icon('chevron-right', 18, 'link-row-chev') : null];
    const c = `link-row${danger ? ' danger' : ''}${cls ? ` ${cls}` : ''}`;
    return href ? h('a', { class: c, href }, body) : h('button', { class: c, type: 'button', onclick }, body);
  }
  const foot = (text) => h('p', { class: 'group-foot' }, text);
  const connLabel = () => {
    const c = state.connection;
    const s = c && c.profileId === state.activeServerId ? c.jellyfin?.state : 'checking';
    return t(`conn.${['connected', 'unreachable', 'unauthorized', 'failed'].includes(s) ? s : 'checking'}`);
  };

  function accountPanel() {
    const editing = query?.get('profile');
    if (editing) {
      if (state.servers.some((s) => s.id === editing)) return profileEditor(editing);
      history.replaceState(null, '', '#/settings/account'); // das Profil gibt es nicht mehr (entfernt, Adresse geaendert): die Uebersicht
    }
    const active = activeServer();
    const conn = h('span', null, connLabel());
    const paintConn = () => (conn.textContent = connLabel());
    document.addEventListener('connection-state', paintConn);
    cleanups.push(() => document.removeEventListener('connection-state', paintConn));

    const full = state.servers.length >= (state.maxProfiles ?? 4);
    // Beim aktiven Profil die Adresse, ueber die die App gerade verbunden ist, wie im Profilmenue (Apple 115.9); eine lange kuerzt in der Mitte
    const shownUrl = (s) => (s.id === state.activeServerId ? window.JCServerAddresses.shown(state.connectedUrl, s.url, s.alternateUrl) : s.url);
    const rowSub = (s) => middleText(`${s.name || s.url} · ${shownUrl(s)}`);
    let activeSub = null;
    const rows = state.servers.map((s) => {
      const on = s.id === state.activeServerId;
      const sub = rowSub(s);
      if (on) activeSub = sub;
      return linkRow({
        ico: on ? 'check-circle-fill' : 'person-circle',
        label: displayName(s),
        sub,
        trail: on ? h('span', { class: 'link-row-tag' }, t('set.active')) : null,
        href: `#/settings/account?profile=${encodeURIComponent(s.id)}`,
        cls: on ? 'on' : ''
      });
    });
    const addressValue = h('span', null, active ? middleText(shownUrl(active)) : '—');
    // Wechselt die App die Adresse, waehrend die Seite offen ist: Zeile "Adresse" und Profilzeile nennen die neue
    const onAddress = () => {
      if (!active || active.id !== state.activeServerId) return;
      addressValue.replaceChildren(middleText(shownUrl(active)));
      const next = rowSub(active);
      activeSub?.replaceWith(next);
      activeSub = next;
    };
    document.addEventListener('address-changed', onAddress);
    cleanups.push(() => document.removeEventListener('address-changed', onAddress));
    // Voll (vier Profile): der Hinweis gleich hier, statt erst nach der Anmeldung (die der Server dann wieder abmelden muesste)
    const add = linkRow({ ico: 'plus', label: t('acct.add'), chevron: false, onclick: () => (full ? toast(t('login.profileLimit', { n: state.maxProfiles ?? 4 }), { type: 'error' }) : document.dispatchEvent(new CustomEvent('add-server'))) });
    const out = linkRow({
      ico: 'logout',
      label: t('set.signOut'),
      danger: true,
      chevron: false,
      onclick: async () => {
        if (!(await confirmDialog({ title: t('acct.signOutTitle'), text: t('acct.signOutText'), confirmLabel: t('set.signOut'), danger: true }))) return;
        try {
          await window.jc.logout();
          document.dispatchEvent(new CustomEvent('relogin'));
        } catch (e) {
          toast(e.message, { type: 'error' });
        }
      }
    });
    return h(
      'div',
      { class: 'settings-stack' },
      group(
        t('acct.current'),
        infoRow(t('acct.server'), active?.name || '—'),
        infoRow(t('acct.user'), active?.userName ?? '—'),
        // Mit zweiter Adresse: die gerade benutzte (wie die Apple-App)
        infoRow(t('acct.address'), addressValue, { small: true }),
        infoRow(t('acct.connection'), conn)
      ),
      h('div', { class: 'settings-block' }, h('h3', { class: 'group-title' }, t('acct.profiles')), h('div', { class: 'settings-group' }, rows, add), foot(t(full ? 'acct.profilesFootFull' : 'acct.profilesFoot', { n: state.maxProfiles ?? 4 }))),
      h('div',{ class: 'settings-block' }, h('div', { class: 'settings-group' }, out), foot(t('acct.signOutFoot')))
    );
  }

  /**
   * Ein Profil bearbeiten (wie ProfileEditor der Apple-App): eigener Name (nur auf dem Geraet), interne Adresse (derselbe Server, das Profil bleibt
   * angemeldet), externe Adresse (zweite Adresse desselben Servers, optional; src/shared/server-addresses.js), wechseln, entfernen. Die Felder sind Zeilen
   * der Karte (113.11); "Verbunden über" steht beim aktiven Profil mit zweiter Adresse.
   */
  function profileEditor(startId) {
    let id = startId;
    let busy = false;
    let saved = false;
    const current = () => state.servers.find((s) => s.id === id);
    const s0 = current();
    const title = h('h2', { class: 'sub-title' }, displayName(s0));
    // Leer gilt der Name des Kontos: er steht als Platzhalter da
    const name = h('input', { class: 'row-input', type: 'text', maxlength: 40, spellcheck: 'false', placeholder: s0.userName, 'aria-label': t('profile.name') });
    name.value = s0.label || '';
    const addr = h('input', { class: 'row-input', type: 'text', spellcheck: 'false', autocapitalize: 'off', inputmode: 'url', autocomplete: 'off', placeholder: t('profile.addressPh'), 'aria-label': t('profile.address') });
    addr.value = s0.url;
    const alt = h('input', { class: 'row-input', type: 'text', spellcheck: 'false', autocapitalize: 'off', inputmode: 'url', autocomplete: 'off', placeholder: t('profile.optional'), 'aria-label': t('profile.alternate'), 'data-field': 'alternate' });
    alt.value = s0.alternateUrl || '';
    const err = h('p', { class: 'form-error left', role: 'alert' });
    const saveBtn = h('button', { class: 'btn primary', type: 'button' }, h('span', null, t('profile.save')));
    const viaValue = h('div', { class: 'info-value small' });
    const via = h('div', { class: 'setting info-row' }, h('div', { class: 'setting-label' }, t('profile.via')), viaValue);
    const changed = () => {
      const s = current();
      return !!s && (name.value.trim() !== (s.label || '') || addr.value.trim() !== s.url || alt.value.trim() !== (s.alternateUrl || ''));
    };
    const paint = () => {
      const dirty = changed();
      saveBtn.disabled = busy || !dirty;
      saveBtn.classList.toggle('loading', busy);
      saveBtn.firstChild.textContent = saved && !dirty ? t('profile.saved') : t('profile.save');
      // Mit zweiter Adresse: welche das aktive Profil gerade benutzt
      const s = current();
      via.hidden = !(s?.alternateUrl && id === state.activeServerId && state.connectedUrl);
      viaValue.replaceChildren(middleText(bareAddress(state.connectedUrl))); // eine lange Adresse kuerzt in der Mitte (115.9)
    };
    // Eingabetaste: ins naechste Feld, im letzten speichern (wie die Apple-App)
    const fields = [name, addr, alt];
    fields.forEach((f, i) => {
      f.addEventListener('input', () => {
        f.removeAttribute('aria-invalid');
        paint();
      });
      f.addEventListener('keydown', (e) => e.key === 'Enter' && (i < fields.length - 1 ? fields[i + 1].focus() : save()));
    });
    const profileError = (e, second) => {
      const key = second
        ? { SAME_ADDRESS: 'profile.sameAddress', PRIMARY_DOWN: 'profile.primaryDown', OTHER_SERVER: 'profile.alternateOther', PROFILE_UNKNOWN: 'profile.unknownThere', NO_PROFILE: 'profile.missing' }[e.code]
        : { OTHER_SERVER: 'profile.otherServer', PROFILE_EXISTS: 'profile.exists', NO_PROFILE: 'profile.missing' }[e.code];
      return key ? t(key) : e.message;
    };
    async function save() {
      if (busy || !changed()) return;
      busy = true;
      saved = false;
      err.textContent = '';
      paint();
      const wasActive = id === state.activeServerId;
      const oldUrl = current()?.url;
      let second = false; // der Fehler gehoert zur externen Adresse
      try {
        const r = await window.jc.updateProfile({ id, label: name.value, url: addr.value });
        Object.assign(state, { servers: r.state.servers, activeServerId: r.state.activeServerId, connectedUrl: r.state.connectedUrl });
        if (r.id !== id) {
          moveLibraryMemory(id, r.id); // "Filter und Sortierung merken" gehoert weiter zum Profil
          history.replaceState(null, '', `#/settings/account?profile=${encodeURIComponent(r.id)}`);
        }
        id = r.id;
        let s = current();
        name.value = s?.label || '';
        addr.value = s?.url ?? '';
        title.textContent = displayName(s);
        if (wasActive && s && s.url !== oldUrl) invalidate(); // Seiten im Speicher kennen noch die alte Adresse (Bilder)
        // Danach die externe Adresse, wenn sie sich geaendert hat (eigene Pruefung: derselbe Server, das Profil ist dort angemeldet)
        if (s && alt.value.trim() !== (s.alternateUrl || '')) {
          second = true;
          const a = await window.jc.setProfileAlternate({ id, url: alt.value });
          Object.assign(state, { servers: a.state.servers, connectedUrl: a.state.connectedUrl });
          s = current();
        }
        alt.value = s?.alternateUrl || '';
        saved = true;
      } catch (e) {
        if (e.code !== 'NO_PROFILE' && e.code !== 'PROFILE_EXISTS') (second ? alt : addr).setAttribute('aria-invalid', 'true');
        err.textContent = profileError(e, second);
      } finally {
        busy = false;
        paint();
      }
    }
    saveBtn.addEventListener('click', save);
    const onAddress = () => paint();
    document.addEventListener('address-changed', onAddress);
    cleanups.push(() => document.removeEventListener('address-changed', onAddress));

    const isActive = () => id === state.activeServerId;
    const switchRow = isActive()
      ? null
      : linkRow({
          ico: 'swap',
          label: t('profile.switch'),
          chevron: false,
          onclick: async () => {
            try {
              await window.jc.switchServer(id);
              history.replaceState(null, '', '#/settings/account');
              document.dispatchEvent(new CustomEvent('relogin'));
            } catch (e) {
              toast(e.message, { type: 'error' });
            }
          }
        });
    const removeRow = linkRow({
      ico: 'trash',
      label: t('profile.remove'),
      danger: true,
      chevron: false,
      onclick: async () => {
        const active = isActive();
        const ok = await confirmDialog({ title: t('profile.removeTitle'), text: active ? t('profile.removeActive') : t('profile.removeOther', { name: displayName(current()) }), confirmLabel: t('profile.removeConfirm'), danger: true });
        if (!ok) return;
        try {
          const next = await window.jc.removeProfile(id);
          history.replaceState(null, '', '#/settings/account');
          if (active) return document.dispatchEvent(new CustomEvent('relogin')); // abgemeldet: das naechste Profil oder die Anmeldung
          Object.assign(state, { servers: next.servers, activeServerId: next.activeServerId });
          toast(t('profile.removed'));
          panel.replaceChildren(accountPanelFresh());
        } catch (e) {
          toast(e.message, { type: 'error' });
        }
      }
    });
    paint();
    return h(
      'div',
      { class: 'settings-stack' },
      h('div', { class: 'sub-head' }, h('a', { class: 'settings-back sub', href: '#/settings/account' }, icon('chevron-left', 20), h('span', null, t('set.sec.account'))), title),
      h(
        'div',
        { class: 'settings-block' },
        h('h3', { class: 'group-title' }, t('profile.section')),
        h('div', { class: 'settings-group' }, fieldRow(t('profile.name'), name), fieldRow(t('profile.address'), addr), fieldRow(t('profile.alternate'), alt), via, infoRow(t('acct.server'), s0.name || '—'), infoRow(t('acct.user'), s0.userName), h('div', { class: 'setting save-row' }, err, saveBtn)),
        foot(t('profile.foot'))
      ),
      h('div', { class: 'settings-block' }, h('div', { class: 'settings-group' }, switchRow, removeRow), foot(t('profile.removeFoot')))
    );
  }
  /** Die Uebersicht neu (nach dem Entfernen eines anderen Profils): ohne die alte Adresse mit ?profile=. */
  function accountPanelFresh() {
    query = new URLSearchParams();
    return accountPanel();
  }

  // ---------- Anfragen (Seerr; wie die Apple-App, SeerrSection) ----------
  /**
   * Seerr gilt je Profil und nur mit einem Jellyfin-Konto (vorbelegt mit dem zuletzt bei Seerr angemeldeten, sonst mit dem des Profils; aenderbar).
   * Eingerichtet: Stand der Verbindung mit Symbol und Hinweis (beim Oeffnen geprueft, solange die Seite offen ist still alle 20 s), Adresse, Anmeldung,
   * "Erneut pruefen" und "Trennen" mit Rueckfrage; ist die Anmeldung abgelaufen, darunter "Erneut anmelden" mit Konto und Passwort. Nicht eingerichtet:
   * Adresse (aus der letzten Verbindung vorbelegt), Konto, Passwort und "Verbinden". Das Passwort bleibt nach keinem Versuch stehen.
   */
  function seerrPanel() {
    const box = h('div', { class: 'settings-stack' });
    let busy = false;
    const url = h('input', { class: 'row-input', type: 'text', placeholder: t('seerr.addressPh'), autocomplete: 'off', spellcheck: 'false', autocapitalize: 'off', inputmode: 'url', 'aria-label': t('seerr.address') });
    url.value = state.seerrAddress ?? '';
    // Zweite (externe) Adresse desselben Seerr: schon beim Verbinden (eingetragen wird sie nach der Anmeldung, wenn dort dasselbe Konto antwortet) und
    // verbunden im Abschnitt "Zweite Adresse" (Apple-App 113.9/113.11)
    const alt = h('input', { class: 'row-input', type: 'text', placeholder: t('profile.optional'), autocomplete: 'off', spellcheck: 'false', autocapitalize: 'off', inputmode: 'url', 'aria-label': t('seerr.alternate'), 'data-field': 'seerr-alternate' });
    alt.value = state.seerr?.alternateUrl || '';
    const user = h('input', { class: 'row-input', type: 'text', placeholder: t('seerr.account'), autocomplete: 'username', spellcheck: 'false', autocapitalize: 'off', 'aria-label': t('seerr.account') });
    user.value = state.seerr?.userName || activeServer()?.userName || '';
    const pass = h('input', { class: 'row-input', type: 'password', placeholder: t('seerr.password'), autocomplete: 'current-password', 'aria-label': t('seerr.password') });
    let altBusy = false;
    const altErr = h('p', { class: 'form-error left', role: 'alert' });
    const altSave = h('button', { class: 'btn primary', type: 'button', 'data-action': 'seerr-alternate' }, h('span', null, t('profile.save')));
    const altRow = h('div', { class: 'setting save-row' }, altErr, altSave);
    const altChanged = () => !!state.seerr && alt.value.trim() !== (state.seerr.alternateUrl || '');
    /** Meldung und "Speichern" der zweiten Adresse: nur, solange es etwas zu speichern oder zu melden gibt. */
    const paintAlt = () => {
      const dirty = altChanged();
      altSave.hidden = !(dirty || altBusy);
      altSave.disabled = altBusy;
      altSave.classList.toggle('loading', altBusy);
      altRow.hidden = altSave.hidden && !altErr.textContent;
    };
    const altError = (e) => {
      const key = { SEERR_SAME_ADDRESS: 'seerr.sameAddress', SEERR_NOT_CONNECTED: 'seerr.notConnected', SEERR_OTHER: 'seerr.otherSeerr' }[e.code];
      return key ? t(key) : e.message;
    };
    /** Setzt, aendert oder entfernt (leer) die zweite Adresse; scheitert es, bleibt die Eingabe im Feld und die Meldung darunter. */
    async function saveAlternate() {
      if (altBusy || !state.seerr) return;
      altBusy = true;
      altErr.textContent = '';
      alt.removeAttribute('aria-invalid');
      paintAlt();
      try {
        const next = await window.jc.seerrSetAlternate({ url: alt.value });
        Object.assign(state, { seerr: next.seerr, seerrConnectedUrl: next.seerrConnectedUrl });
        alt.value = next.seerr?.alternateUrl || '';
      } catch (e) {
        alt.setAttribute('aria-invalid', 'true');
        altErr.textContent = altError(e);
      } finally {
        altBusy = false;
        paint(true);
      }
    }
    alt.addEventListener('input', () => {
      alt.removeAttribute('aria-invalid');
      altErr.textContent = '';
      paintAlt();
    });
    alt.addEventListener('keydown', (e) => {
      if (e.key !== 'Enter') return;
      if (seerrState() !== 'none') return altChanged() && saveAlternate(); // verbunden: speichern
      return pass.value ? connect() : user.focus(); // beim Verbinden: weiter zum Konto
    });
    altSave.addEventListener('click', () => saveAlternate());
    const err = h('p', { class: 'form-error left', role: 'alert' });
    const quickErr = h('p', { class: 'form-error left', role: 'alert' });
    // Zwei Wege wie die Apple-App (SeerrSection, Build 94): Hauptknopf "Ohne Passwort verbinden" (Quick Connect mit der Sitzung des Profils), darunter
    // "Oder mit Passwort" mit Konto, Passwort und einem Glasknopf
    const quick = h('button', { class: 'btn primary', type: 'button', 'data-action': 'seerr-quick' }, h('span'));
    const submit = h('button', { class: 'btn', type: 'button', 'data-action': 'seerr-password' }, h('span'));
    const address = () => (state.seerr ? state.seerr.url : url.value.trim());
    const ready = () => !busy && !!address() && !!user.value.trim() && !!pass.value;
    const paintSubmit = () => {
      submit.firstChild.textContent = t(state.seerr ? 'seerr.signInAgainPassword' : 'seerr.connectPassword');
      submit.disabled = !ready();
      submit.classList.toggle('loading', busy === 'password');
      quick.firstChild.textContent = t(state.seerr ? 'seerr.signInAgainQuick' : 'seerr.connectQuick');
      quick.disabled = !!busy || !address();
      quick.classList.toggle('loading', busy === 'quick');
    };
    for (const f of [url, user, pass]) {
      f.addEventListener('input', paintSubmit);
      f.addEventListener('keydown', (e) => e.key === 'Enter' && (f === url ? alt.focus() : f === user ? pass.focus() : connect()));
    }
    submit.addEventListener('click', () => connect());
    quick.addEventListener('click', () => connect('quick'));

    /**
     * Verbinden bzw. erneut anmelden (dann mit der Adresse des eingerichteten Seerr), mit Passwort oder ohne (Quick Connect); ein zweiter Klick
     * waehrenddessen bleibt ohne Wirkung. Danach fragt die App einmal, ob die Mitteilungen des Systems an sein sollen (offerSystemNotices).
     */
    async function connect(way = 'password') {
      if (busy || (way === 'password' ? !ready() : !address())) return;
      busy = way;
      err.textContent = '';
      quickErr.textContent = '';
      paintSubmit();
      try {
        const next = way === 'quick' ? await window.jc.seerrConnectQuick({ url: address() }) : await window.jc.seerrConnect({ url: address(), username: user.value.trim(), password: pass.value });
        Object.assign(state, { seerr: next.seerr, seerrAddress: next.seerrAddress, seerrConnectedUrl: next.seerrConnectedUrl });
        invalidate(); // Seiten im Speicher (Startseite) zeigen noch den alten Stand
        document.dispatchEvent(new CustomEvent('seerr-changed'));
        toast(t('seerr.connected'));
        runSeerrCheck(); // Stand und Rechte des neuen Benutzers
        // Danach die externe Adresse, wenn eine dasteht (wie die Apple-App, SeerrSection.connected): scheitert das, bleibt die Verbindung bestehen, die
        // Meldung steht unter "Zweite Adresse" und die Eingabe im Feld. Ein erneutes Anmelden beim selben Seerr behaelt die gemerkte zweite Adresse
        if (altChanged() && alt.value.trim()) await saveAlternate();
        else alt.value = state.seerr?.alternateUrl || '';
        offerSystemNotices();
      } catch (e) {
        (way === 'quick' ? quickErr : err).textContent = e.message;
      } finally {
        busy = false;
        pass.value = '';
        paint(true);
      }
    }

    /**
     * Nach dem Verbinden einmal fragen, ob die Mitteilungen des Systems an sein sollen (wie SystemNotificationOffer der Apple-App, Build 94): nur wenn
     * das System sie anbietet, sie fuer dieses Profil aus sind, die Erlaubnis nicht verweigert ist und noch nie gefragt wurde. "Aktivieren" schaltet
     * denselben Schalter wie Einstellungen > Mitteilungen; fragt das System dann nach der Erlaubnis und der Nutzer lehnt ab, steht er wieder auf aus.
     */
    async function offerSystemNotices() {
      try {
        const [d, sys] = await Promise.all([window.jc.notifications(), window.jc.notificationSystemStatus ? window.jc.notificationSystemStatus() : null]);
        const p = d?.preferences;
        if (!d?.active || !p || d.offered || !sys?.supported || sys.permission === 'denied' || p.system) return;
        applyNotices(await window.jc.notificationPrefs({ offered: true }));
        const yes = await confirmDialog({ title: t('seerr.offer.title'), text: t('seerr.offer.text'), confirmLabel: t('seerr.offer.yes'), cancelLabel: t('seerr.offer.no') });
        if (!yes) return;
        applyNotices(await window.jc.notificationPrefs({ enabled: true, system: true }));
        if (sys.permission === 'prompt' && window.jc.notificationSystemRequest) {
          const after = await window.jc.notificationSystemRequest();
          if (after?.permission === 'denied') applyNotices(await window.jc.notificationPrefs({ system: false }));
        }
      } catch {
        // Die Frage ist ein Angebot: scheitert etwas, bleibt alles, wie es war (Einstellungen > Mitteilungen)
      }
    }

    async function disconnect() {
      if (!(await confirmDialog({ title: t('seerr.disconnectTitle'), text: t('seerr.disconnectText'), confirmLabel: t('seerr.disconnect'), danger: true }))) return;
      try {
        const next = await window.jc.seerrDisconnect();
        Object.assign(state, { seerr: next.seerr, seerrAddress: next.seerrAddress, seerrConnectedUrl: next.seerrConnectedUrl });
        url.value = next.seerrAddress ?? '';
        alt.value = '';
        altErr.textContent = '';
        invalidate();
        document.dispatchEvent(new CustomEvent('seerr-changed'));
        toast(t('seerr.disconnected'));
        runSeerrCheck();
      } catch (e) {
        toast(e.message, { type: 'error' });
      }
      paint(true);
    }

    const statusRow = (s, info) => {
      const mark = s === 'checking' ? h('span', { class: 'spinner', 'aria-hidden': 'true' }) : icon({ connected: 'check-circle-fill', unauthorized: 'key-off' }[s] ?? 'warning', 22);
      const hint = {
        unreachable: [t('seerr.hint.unreachable'), info?.detail].filter(Boolean).join('\n'),
        unauthorized: t(info?.reason === 'foreign' ? 'seerr.hint.foreign' : 'seerr.hint.unauthorized'),
        failed: t('seerr.hint.failed', { msg: info?.detail || '?' })
      }[s];
      return h('div', { class: 'status-row', 'data-state': s, role: 'status' }, h('div', { class: 'status-head' }, mark, h('span', null, t(`seerr.st.${s}`))), h('p', { class: 'status-hint' }, hint ?? ''));
    };
    const signInRows = () => [fieldRow(t('seerr.account'), user), fieldRow(t('seerr.password'), pass), h('div', { class: 'setting save-row' }, err, submit)];
    const quickRow = () => h('div', { class: 'setting save-row' }, quickErr, quick);
    const passwordBlock = (head) => h('div', { class: 'settings-block' }, h('h3', { class: 'group-title' }, head), h('div', { class: 'settings-group' }, ...signInRows()), foot(t('seerr.foot')));

    let shown = null;
    /** Baut die Seite nach dem Stand neu; ein unveraenderter Stand laesst sie stehen (Eingaben und Fokus bleiben). */
    function paint(force = false) {
      const s = seerrState();
      const info = state.connection?.profileId === state.activeServerId ? state.connection.seerr : null;
      const z = state.seerr;
      // Auch die zweite Adresse und die gerade benutzte gehoeren zum Stand ("Verbunden über")
      const key = `${s}|${info?.reason ?? ''}|${info?.detail ?? ''}|${z ? `${z.url}|${z.alternateUrl}|${state.seerrConnectedUrl}` : ''}`;
      if (!force && key === shown) return;
      shown = key;
      const focused = [url, alt, user, pass, quick, submit, altSave].find((f) => f === document.activeElement);
      paintSubmit();
      paintAlt();
      if (!z) {
        box.replaceChildren(
          h('div', { class: 'settings-block' }, h('h3', { class: 'group-title' }, t('seerr.serverHead')), h('div', { class: 'settings-group' }, fieldRow(t('seerr.address'), url), fieldRow(t('seerr.alternate'), alt), quickRow()), foot(t('seerr.quickFoot'))),
          passwordBlock(t('seerr.orPassword'))
        );
      } else {
        // Aufgeraeumt wie die Apple-App (SeerrSection): oben der Stand mit "Erneut pruefen", darunter die Verbindung, die zweite Adresse, ganz unten
        // "Trennen" fuer sich
        const recheck = linkRow({ ico: 'refresh', label: t('seerr.recheck'), chevron: false, onclick: () => runSeerrCheck() });
        recheck.disabled = s === 'checking';
        const out = linkRow({ ico: 'logout', label: t('seerr.disconnect'), danger: true, chevron: false, onclick: disconnect });
        const expired = s === 'unauthorized';
        const viaRow = z.alternateUrl && state.seerrConnectedUrl ? infoRow(t('profile.via'), state.seerrConnectedUrl, { small: true }) : null;
        const blocks = [
          h('div', { class: 'settings-block' }, h('div', { class: 'settings-group' }, statusRow(s, info), expired ? null : recheck)),
          h(
            'div',
            { class: 'settings-block' },
            h('h3', { class: 'group-title' }, t('seerr.connectionHead')),
            h('div', { class: 'settings-group' }, infoRow(t('seerr.address'), z.url, { small: true }), viaRow, infoRow(t('seerr.signIn'), t('seerr.signInValue', { user: z.userName }))),
            // "Gilt nur für dieses Profil" steht bei abgelaufener Anmeldung schon unter der Anmeldung
            expired ? null : foot(t('seerr.profileOnly'))
          )
        ];
        if (!expired) {
          blocks.push(h('div', { class: 'settings-block' }, h('h3', { class: 'group-title' }, t('seerr.secondHead')), h('div', { class: 'settings-group' }, fieldRow(t('seerr.alternate'), alt), altRow), foot(t('seerr.secondFoot'))));
        } else {
          // Sitzung abgelaufen: hier neu anmelden, aufgebaut wie beim ersten Verbinden (Konto, Passwort, Hauptknopf); Jellyfin laeuft davon unberuehrt weiter
          blocks.push(h('div', { class: 'settings-block' }, h('h3', { class: 'group-title' }, t('seerr.expiredHead')), h('div', { class: 'settings-group' }, quickRow()), foot(t('seerr.quickFoot'))));
          blocks.push(passwordBlock(t('seerr.orPassword')));
        }
        blocks.push(h('div', { class: 'settings-block' }, h('div', { class: 'settings-group' }, out)));
        box.replaceChildren(...blocks);
      }
      focused?.focus();
    }
    paint();
    const onState = () => paint();
    document.addEventListener('connection-state', onState);
    cleanups.push(() => document.removeEventListener('connection-state', onState));
    // Beim Oeffnen pruefen (still, wenn schon verbunden) und, solange die Seite offen ist, alle 20 s still nachsehen: die Anzeige folgt dem Stand von selbst
    if (state.seerr) runSeerrCheck({ quiet: seerrState() === 'connected' });
    const poll = setInterval(() => {
      if (state.seerr && document.visibilityState === 'visible') runSeerrCheck({ quiet: true });
    }, 20000);
    cleanups.push(() => clearInterval(poll));
    return box;
  }
  // ---------- Mitteilungen (Plan P17, wie NotificationSettingsSection der Apple-App) ----------
  /**
   * Je Profil und Seerr-Server: Hauptschalter (aus: kein Abgleich, kein Punkt; die Liste bleibt), darunter die Mitteilungen des Systems (Plan P18) und die
   * Arten einzeln; "Neue Anfragen" nur fuer Konten, die alle Anfragen sehen. Ohne Seerr nur der Hinweis.
   * Mitteilungen des Systems (SystemNotificationRows der Apple-App): Standard aus; die Erlaubnis fragt die App erst beim Einschalten (Android ab 13), nie beim
   * Start. Der Schalter ist der Wunsch fuer dieses Profil, die Erlaubnis gilt fuer das Geraet: er steht nur auf "Ein", wenn beides stimmt; nimmt der Nutzer
   * die Erlaubnis zurueck, bleibt der Wunsch gemerkt (gibt er sie wieder, kommen die Mitteilungen ohne weiteren Schritt). Verweigert: der Weg in die
   * Einstellungen des Systems und der Hinweis. Windows sagt nicht, ob es sie zeigt: dort steht der Weg in seine Einstellungen bei eingeschaltetem Schalter.
   */
  function notificationsPanel() {
    const box = h('div', { class: 'settings-stack' });
    const desktop = state.platform === 'desktop';
    let data = null;
    let busy = false;
    let system = null; // { supported, permission: granted | denied | prompt | unknown | unsupported, settings }
    // Nur ein anderer Stand zeichnet neu (die Rueckkehr ins Fenster nimmt sonst den Fokus aus dem Bereich)
    const readSystem = () =>
      (window.jc.notificationSystemStatus ? window.jc.notificationSystemStatus() : Promise.resolve(null)).then(
        (s) => {
          if (JSON.stringify(s) === JSON.stringify(system)) return;
          system = s;
          paint();
        },
        () => {}
      );
    // Einschalten: erst der Wunsch, dann (wenn das System fragen darf) die Erlaubnis; lehnt der Nutzer ab, steht der Schalter wieder auf "Aus"
    const switchSystem = (on) => {
      const changed = on !== data?.preferences?.system;
      if (changed) save({ system: on }); // zeichnet danach neu
      if (on && system?.permission === 'prompt' && window.jc.notificationSystemRequest) {
        window.jc.notificationSystemRequest().then(
          (s) => {
            system = s;
            paint();
          },
          () => paint()
        );
      } else if (!changed) paint(); // Wunsch schon gemerkt, Erlaubnis verweigert: der Schalter springt zurueck
    };
    const systemBlock = (p) => {
      const denied = system.permission === 'denied';
      // "Ein" nur mit Erlaubnis (Windows: unbekannt, es fragt nicht). Nach einer Ablehnung darf Android noch einmal fragen ("prompt"): der Schalter steht dann
      // auf "Aus", erneutes Einschalten fragt wieder; erst danach gilt "verweigert" mit dem Weg in die Einstellungen
      const on = p.system && (system.permission === 'granted' || system.permission === 'unknown');
      const rows = [setting(t('notify.sys.title'), t(desktop ? 'notify.sys.descDesktop' : 'notify.sys.descMobile'), toggle(on, switchSystem, t('notify.sys.title')))];
      if (system.settings && (denied || (on && system.permission === 'unknown'))) {
        rows.push(linkRow({ ico: 'external', label: t(desktop ? 'notify.sys.openDesktop' : 'notify.sys.open'), chevron: false, onclick: () => window.jc.notificationSystemSettings().catch((e) => toast(e.message, { type: 'error' })) }));
      }
      const note = [denied ? t('notify.sys.denied') : '', t(desktop ? 'notify.sys.limitsDesktop' : 'notify.sys.limitsMobile')].filter(Boolean).join(' ');
      return h('div', { class: 'settings-block' }, h('div', { class: 'settings-group' }, ...rows), foot(note));
    };
    const KIND_ROWS = [
      ['available', true],
      ['partiallyAvailable', false],
      ['approved', false],
      ['declined', false],
      ['failed', false],
      ['newRequest', true]
    ];
    const save = (patch) => {
      if (busy) return;
      busy = true;
      window.jc
        .notificationPrefs(patch)
        .then((d) => {
          data = d;
          applyNotices(d);
        })
        .catch((e) => toast(e.message, { type: 'error' }))
        .finally(() => {
          busy = false;
          paint();
        });
    };
    function paint() {
      if (!data) return;
      if (!data.active || !state.seerr) {
        box.replaceChildren(h('div', { class: 'settings-block' }, h('div', { class: 'settings-group' }, linkRow({ ico: 'plus', label: t('set.sec.seerr'), href: '#/settings/seerr' })), foot(t('notify.set.noSeerr'))));
        return;
      }
      const p = data.preferences;
      const main = h(
        'div',
        { class: 'settings-block' },
        h('div', { class: 'settings-group' }, setting(t('notify.title'), t('notify.set.enabledDesc'), toggle(p.enabled, (v) => save({ enabled: v }), t('notify.title')))),
        foot(`${p.enabled ? '' : `${t('notify.set.offNote')} `}${t('notify.set.scope')}`)
      );
      const blocks = [main];
      if (p.enabled) {
        if (system?.supported) blocks.push(systemBlock(p));
        const rows = KIND_ROWS.filter(([k]) => k !== 'newRequest' || data.manages).map(([k, withDesc]) =>
          setting(t(`notify.kind.${k}`), withDesc ? t(`notify.kind.${k}Desc`) : null, toggle(p.kinds.includes(k), (v) => save({ kinds: v ? [...p.kinds, k] : p.kinds.filter((x) => x !== k) }), t(`notify.kind.${k}`)))
        );
        blocks.push(group(t('notify.set.kindsHead'), ...rows));
      }
      box.replaceChildren(...blocks);
    }
    const load = () =>
      window.jc.notifications().then((d) => {
        data = d;
        paint();
      }, () => {});
    load();
    readSystem();
    const onChange = () => !busy && load();
    document.addEventListener('notices-changed', onChange);
    cleanups.push(() => document.removeEventListener('notices-changed', onChange));
    // Bei jeder Rueckkehr in die App (aus den Einstellungen des Systems): den Stand der Erlaubnis neu lesen
    const onVisible = () => document.visibilityState === 'visible' && readSystem();
    document.addEventListener('visibilitychange', onVisible);
    window.addEventListener('focus', onVisible);
    cleanups.push(() => {
      document.removeEventListener('visibilitychange', onVisible);
      window.removeEventListener('focus', onVisible);
    });
    return box;
  }

  // ---------- Discord Rich Presence ----------
  function discordPanel() {
    const dc = () => state.settings.discord ?? {};
    const setDiscord = (patch) => {
      state.settings.discord = { ...dc(), ...patch };
      saveSoon({ discord: patch });
      setTimeout(paint, 700); // der Hauptprozess braucht einen Augenblick, dann steht der neue Stand
    };
    const status = h('div', { class: 'dc-status', role: 'status', 'aria-live': 'polite' });
    const testOut = h('div', { class: 'dc-test', role: 'status', 'aria-live': 'polite' });
    const statusText = (s) => {
      const who = s.user ? ` (${s.user})` : '';
      switch (s.state) {
        case 'showing':
          return t('dc.st.showing', { who });
        case 'idle':
          return s.user ? t('dc.st.connected', { user: s.user }) : t('dc.st.ready');
        case 'no-discord':
          return t('dc.st.noDiscord');
        case 'bad-id':
          return t('dc.st.badId');
        case 'invalid-id':
          return t('dc.st.invalidId');
        case 'no-id':
          return t('dc.st.noId');
        case 'error':
          return t('dc.st.error', { msg: s.error || '?' });
        default:
          return t('dc.st.off');
      }
    };
    async function paint() {
      try {
        const s = await window.jc.discordStatus();
        status.textContent = statusText(s);
        status.dataset.state = s.state;
      } catch {
        /* Hauptprozess antwortet nicht: Zeile bleibt, wie sie ist */
      }
    }
    paint();
    const poll = setInterval(paint, 2000);
    cleanups.push(() => clearInterval(poll));

    // Ist die Discord-Anwendung eingebaut, braucht niemand eine ID: das Feld ist dann nur fuer eine eigene Anwendung (mit eigenem Symbol) da
    const builtIn = !!state.discordBuiltIn;
    const idInput = h('input', { class: 'field dc-id', type: 'text', inputmode: 'numeric', maxlength: 20, placeholder: builtIn ? t('dc.builtInPh') : '123456789012345678', autocomplete: 'off', spellcheck: 'false', 'aria-label': builtIn ? t('dc.clientIdOptional') : t('dc.clientId') });
    idInput.value = dc().clientId ?? '';
    idInput.addEventListener('input', () => {
      const v = idInput.value.replace(/\D/g, '').slice(0, 20); // die Application-ID besteht nur aus Ziffern
      if (v !== idInput.value) idInput.value = v;
      testOut.textContent = '';
      setDiscord({ clientId: v });
    });
    const portal = h('button', { class: 'btn glass sm', type: 'button' }, icon('external', 15), h('span', null, t('dc.openPortal')));
    portal.addEventListener('click', () => window.jc.openExternal('https://discord.com/developers/applications').catch((e) => toast(e.message, { type: 'error' })));
    const testBtn = h('button', { class: 'btn glass sm', type: 'button' }, icon('refresh', 15), h('span', null, t('dc.test')));
    testBtn.addEventListener('click', async () => {
      testOut.className = 'dc-test';
      testOut.textContent = t('dc.testing');
      testBtn.disabled = true;
      try {
        const r = await window.jc.discordTest(idInput.value);
        const fail = { 'invalid-id': t('dc.st.invalidId'), busy: t('dc.testBusy'), 'no-discord': t('dc.st.noDiscord'), 'bad-id': t('dc.st.badId') };
        testOut.className = `dc-test ${r.ok ? 'ok' : 'fail'}`;
        testOut.textContent = r.ok ? t('dc.testOk', { user: r.user || '?' }) : fail[r.kind] ?? t('dc.st.error', { msg: r.message || r.kind });
        paint();
      } catch (e) {
        testOut.className = 'dc-test fail';
        testOut.textContent = e.message;
      } finally {
        testBtn.disabled = false;
      }
    });

    // Name der Aktivitaet in Discord ("Schaut <Name>"): frei waehlbar, leer = "Jellycloud Player"; der Knopf setzt den Namen des Servers ein
    const nameInput = h('input', { class: 'field dc-name-input', type: 'text', maxlength: 128, placeholder: t('dc.namePh'), autocomplete: 'off', spellcheck: 'false', 'aria-label': t('dc.name') });
    nameInput.value = dc().name ?? '';
    nameInput.addEventListener('input', () => setDiscord({ name: nameInput.value }));
    const serverName = (activeServer()?.name ?? '').trim();
    const nameServer = h('button', { class: 'btn glass sm', type: 'button', disabled: !serverName }, h('span', null, t('dc.nameServer')));
    nameServer.addEventListener('click', () => {
      nameInput.value = serverName;
      setDiscord({ name: serverName });
    });
    const nameBox = h('div', { class: 'dc-name' }, nameInput, nameServer);

    const posterOptions = ['auto', 'tmdb', 'server', 'off'].map((v) => ({ value: v, label: t(`dc.poster.${v}`) }));
    const idRow = setting(builtIn ? t('dc.clientIdOptional') : t('dc.clientId'), builtIn ? t('dc.clientIdOptionalDesc') : t('dc.clientIdDesc'), idInput);
    const steps = h('ol', { class: 'dc-steps' }, [1, 2, 3, 4].map((n) => h('li', null, t(`dc.help${n}`))));
    return h(
      'div',
      { class: 'settings-stack' },
      h('p', { class: 'settings-intro' }, t('dc.intro')),
      group(
        t('dc.grpMain'),
        setting(t('dc.enable'), t('dc.enableDesc'), toggle(!!dc().enabled, (v) => setDiscord({ enabled: v }), t('dc.enable'))),
        ...(builtIn ? [] : [idRow]),
        h('div', { class: 'btn-row' }, ...(builtIn ? [] : [portal]), testBtn),
        testOut,
        status
      ),
      group(
        t('dc.grpShow'),
        setting(t('dc.name'), t('dc.nameDesc'), nameBox),
        setting(t('dc.poster'), t('dc.posterDesc'), menuSelect(posterOptions, dc().poster ?? 'auto', (v) => setDiscord({ poster: v }))),
        setting(t('dc.hideTitle'), t('dc.hideTitleDesc'), toggle(!!dc().hideTitle, (v) => setDiscord({ hideTitle: v }), t('dc.hideTitle'))),
        setting(t('dc.button'), t('dc.buttonDesc'), toggle(!!dc().button, (v) => setDiscord({ button: v }), t('dc.button')))
      ),
      // Mit eingebauter Anwendung ist die eigene nur ein Zusatz; ohne sie ist die Anleitung die Einrichtung
      builtIn ? group(t('dc.grpOwn'), idRow, h('div', { class: 'btn-row' }, portal), steps) : group(t('dc.grpHelp'), steps)
    );
  }

  // ---------- Updates (unter Info) ----------
  function updatesBlock() {
    const text = h('div', { class: 'setting-desc upd-text', role: 'status', 'aria-live': 'polite' });
    const bar = h('div', { class: 'upd-bar', role: 'progressbar', 'aria-label': t('upd.title'), 'aria-valuemin': 0, 'aria-valuemax': 100 }, h('i'));
    const notesText = h('div', { class: 'upd-notes-text' });
    const notes = h('div', { class: 'upd-notes' }, h('div', { class: 'setting-label' }, t('upd.notes')), notesText);
    const buttons = h('div', { class: 'upd-buttons' });
    let buttonKey = '';

    const pct = (u) => (u.size ? Math.min(100, Math.floor(((u.received ?? 0) / u.size) * 100)) : 0);
    const describeUpdate = (u) => {
      switch (u.status) {
        case 'checking':
          return t('upd.checking');
        case 'none':
          return t('upd.none', { time: new Date(u.checkedAt).toLocaleString(getLocale()) });
        case 'available':
          return t('upd.available', { v: u.version, size: fmtSize(u.size) });
        case 'downloading':
          return t('upd.downloading', { v: u.version, pct: pct(u) });
        case 'ready':
          return t('upd.ready', { v: u.version }) + (u.supported ? '' : ` ${t('upd.devOnly')}`);
        case 'installing':
          return t('upd.installing');
        case 'error':
          return u.error;
        default:
          return t('upd.idle');
      }
    };

    // Jede Aktion setzt den vom Hauptprozess gemeldeten Stand; Fehler (zum Beispiel "erst nach der Wiedergabe") erscheinen als Hinweis
    const act = (fn) => async () => {
      try {
        const next = await fn();
        if (next && typeof next === 'object') {
          state.update = next;
          paint();
        }
      } catch (e) {
        toast(e.message, { type: 'error' });
      }
    };
    const mk = (label, ic, fn, { primary = false, disabled = false } = {}) => {
      const b = h('button', { class: `btn ${primary ? 'primary' : 'glass'} sm`, type: 'button', disabled }, icon(ic, 16), h('span', null, label));
      b.addEventListener('click', act(fn));
      return b;
    };
    const check = (disabled = false) => mk(t('upd.check'), 'refresh', () => window.jc.checkUpdate(), { disabled });
    const buttonsFor = (u) => {
      switch (u.status) {
        case 'checking':
          return [check(true)];
        case 'available':
          return [mk(t('upd.download'), 'download', () => window.jc.downloadUpdate(), { primary: true }), check()];
        case 'downloading':
          return [mk(t('upd.cancel'), 'x', () => window.jc.cancelUpdate())];
        case 'ready':
          return [mk(t('upd.install'), 'power', () => window.jc.installUpdate(), { primary: true, disabled: !u.supported })];
        case 'installing':
          return [];
        case 'error':
          return [u.version ? mk(t('upd.retry'), 'download', () => window.jc.downloadUpdate(), { primary: true }) : check(), ...(u.version ? [check()] : [])];
        default:
          return [check()];
      }
    };

    function paint() {
      const u = state.update ?? { status: 'idle', supported: false };
      text.textContent = describeUpdate(u);
      text.classList.toggle('bad', u.status === 'error');
      bar.hidden = u.status !== 'downloading';
      if (u.status === 'downloading') {
        bar.firstChild.style.width = `${pct(u)}%`;
        bar.setAttribute('aria-valuenow', String(pct(u)));
      }
      const showNotes = !!u.notes && !!u.version && ['available', 'downloading', 'ready', 'error'].includes(u.status);
      notes.hidden = !showNotes;
      notesText.textContent = showNotes ? u.notes : '';
      // Knoepfe nur neu bauen, wenn sich der Zustand aendert (waehrend des Ladens kommen viele Fortschrittsmeldungen, der Fokus soll bleiben)
      const key = `${u.status}|${u.version ?? ''}|${u.supported ? 1 : 0}`;
      if (key !== buttonKey) {
        buttonKey = key;
        buttons.replaceChildren(...buttonsFor(u));
      }
    }
    paint();
    document.addEventListener('update-state', paint);
    cleanups.push(() => document.removeEventListener('update-state', paint));
    return h('div', { class: 'upd' }, text, bar, notes, buttons);
  }

  // ---------- Info ----------
  function aboutPanel() {
    const keys = [
      ['Strg+1 – 5', t('key.tabs')],
      ['Space / K', t('key.pause')],
      ['← / →', t('key.seek')],
      ['J / L', t('key.seek10')],
      ['↑ / ↓', t('key.volume')],
      ['M', t('key.mute')],
      ['F / F11', t('key.fullscreen')],
      ['A / S', t('key.tracks')],
      ['I', t('key.info')],
      ['N', t('key.next')],
      ['[ / ]', t('key.speed')],
      ['0 – 9', t('key.jump')],
      ['Esc', t('key.back')]
    ];
    // Karte, Updates und Tastenkuerzel je ein eigener Block mit dem Titel ueber der Gruppe, wie jeder andere Bereich (vorher drei Teile in einer Gruppe)
    return h(
      'div',
      { class: 'settings-stack' },
      group(
        null,
        h('div', { class: 'about-card' }, h('div', { class: 'brand-mark lg' }, icon('cloud-logo', 64)), h('div', null, h('h2', null, 'Jellycloud Player'), h('p', { class: 'setting-desc' }, `${t('set.version')} ${state.appVersion}`), h('p', { class: 'setting-desc' }, t(state.platform === 'desktop' ? 'set.aboutText' : 'set.aboutTextMobile')), h('p', { class: 'setting-desc' }, h('button', { class: 'link-btn', type: 'button', 'data-action': 'privacy', onclick: () => window.jc.openExternal(PRIVACY_URL).catch((e) => toast(e.message, { type: 'error' })) }, t('set.privacy'))), state.platform === 'desktop' ? [h('p', { class: 'setting-desc' }, t('set.licensesText'), ' ', h('button', { class: 'link-btn', type: 'button', onclick: () => window.jc.openNotices().catch((e) => toast(e.message, { type: 'error' })) }, t('set.licenses'))), h('p', { class: 'setting-desc' }, t('set.playbackLogText'), ' ', h('button', { class: 'link-btn', type: 'button', onclick: () => window.jc.showPlaybackLog().catch((e) => toast(e.message, { type: 'error' })) }, t('set.playbackLog')))] : [h('p', { class: 'setting-desc' }, t('set.licensesTextMobile')), h('p', { class: 'setting-desc' }, diagLine())]))
      ),
      state.platform === 'desktop' ? group(t('upd.title'), updatesBlock()) : null,
      ['ios', 'android'].includes(state.platform) ? null : group(t('set.shortcuts'), h('dl', { class: 'keys' }, keys.flatMap(([k, d]) => [h('dt', null, h('kbd', null, k)), h('dd', null, d)]))) // Tastenkuerzel: auf dem Handy ohne Tastatur sinnlos
    );
  }

  const panels = { appearance: appearancePanel, home: homePanel, libraries: librariesPanel, video: videoPanel, audio: audioPanel, subtitles: subtitlesPanel, behavior: behaviorPanel, network: networkPanel, general: generalPanel, seerr: seerrPanel, notifications: notificationsPanel, discord: discordPanel, account: accountPanel, about: aboutPanel };
  const sections = SECTIONS.filter(([id]) => state.platform === 'desktop' || !DESKTOP_ONLY.has(id));
  const known = (id) => !!panels[id] && sections.some(([sid]) => sid === id);
  const active = known(section) ? section : sections[0][0]; // ohne Bereich in der Adresse der erste (Konto, wie die Apple-App)
  if (document.documentElement.dataset.compact === 'on') {
    // Handy: ohne Bereich in der Adresse eine Liste der Bereiche nach Themen, sonst der eine Bereich mit "Zurueck" (keine Chip-Zeile oben, siehe sectionList)
    if (known(section)) {
      el.replaceChildren(h('a', { class: 'settings-back', href: '#/settings' }, icon('chevron-left', 20), h('span', null, t('nav.settings'))), h('h1', { class: 'page-title' }, t(`set.sec.${section}`)), h('div', { class: 'settings-layout' }, panel));
      panel.append(panels[section]());
    } else {
      el.replaceChildren(h('h1', { class: 'page-title' }, t('nav.settings')), sectionList(sections));
    }
  } else {
    sections.forEach(([id, ic]) => {
      nav.append(h('a', { class: `snav${id === active ? ' on' : ''}`, href: `#/settings/${id}` }, icon(ic, 20), h('span', null, t(`set.sec.${id}`))));
    });
    panel.append(panels[active]());
  }

  return {
    el,
    destroy() {
      for (const fn of cleanups) fn();
    }
  };
}
