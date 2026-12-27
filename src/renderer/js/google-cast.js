import { arrange, h, icon } from './dom.js';
import { t } from './i18n.js';
import { state } from './state.js';
import { closeMenu, closePanel, isOverlayOpen, isPanelOpen, openMenu, openModal, openPanel, runBusy, toast } from './ui.js';
import { playItem } from './actions.js';
import { afterSplash } from './splash.js';
import { fmtPercent, store } from './utils.js';
import { bottomCard } from './bottom-card.js';
import { positionOf, sessionTitleButton, sessionTitleHint, streamThumb } from './handoff.js';
import { cast, castCommand, casting, castPlaying, subscribeCast, tellCast } from './google-cast-state.js';

/**
 * "Uebertragen auf Chromecast" im Hauptfenster (Plan-Chromecast.md 8; nur im Windows-Programm). Der Stand kommt aus dem Hauptprozess (google-cast-state.js),
 * hier ist nur, was man sieht und bedient:
 * - Das Cast-Zeichen in der Kopfleiste, immer an derselben Stelle links vom Profil: getrennt ein Umriss, beim Verbinden laufen die Wellen, verbunden ist der
 *   Rahmen gefuellt. Ein Klick oeffnet die Liste der Geraete; gesucht wird nur, solange sie offen ist.
 * - Laeuft dort etwas, steht auf jeder Seite unten die Kapsel mit der aufklappbaren Steuerkarte (derselbe Baustein wie "Auf diesem Geraet fortsetzen").
 * - Rueckfragen und Fehler je einmal (ask.seq, error.seq). Ist der Player vorne, stellt er sie selbst (src/player/player.js).
 */
const Handoff = window.JCHandoff;
const root = document.documentElement;
const SECOND = 1e7; // Ticks

const nameOf = (device) => (typeof device === 'string' ? device : device?.name) || t('gcast.device');
/** Nimmt das Geraet gerade Befehle an? Nicht, solange es laedt oder die Verbindung weg ist. */
const steerable = () => ['playing', 'paused', 'buffering'].includes(cast.phase);
/** Womit die Verbindung endet: abbrechen, solange sie erst entsteht, die eigene Uebertragung beenden; von einer fremden und solange die Verbindung weg ist, nur trennen. */
const endCommand = () => (cast.phase === 'connecting' ? 'cancel' : cast.mine && cast.phase !== 'lost' ? 'stop' : 'disconnect');
const endLabel = () => t({ cancel: 'action.cancel', stop: 'gcast.stop', disconnect: 'gcast.disconnect' }[endCommand()]);
const inPlayer = () => root.classList.contains('playing');
const covered = () => ['playing', 'is-starting', 'covered'].some((c) => root.classList.contains(c));

/** "Hier fortsetzen": der Hauptprozess nennt Titel, Stelle und Spuren, gespielt wird auf dem gewohnten Weg. */
async function playHere(cmd = { type: 'here' }) {
  const req = await castCommand(cmd).catch(() => null);
  if (req) return playItem(req);
  if (req === null) toast(t('gcast.hereFailed'), { type: 'error' });
}

// ---------- Bausteine von Liste und Karte ----------

/** Runder Knopf nur mit Symbol. */
const roundButton = (cls, onclick) => h('button', { type: 'button', class: cls, onclick });
function label(btn, text) {
  btn.title = text;
  btn.setAttribute('aria-label', text);
}
/** Sein Symbol; ohne Namen der Kreisel. */
function sign(btn, name, size) {
  if (btn.dataset.icon === String(name)) return;
  btn.dataset.icon = name;
  btn.replaceChildren(name ? icon(name, size) : h('span', { class: 'spinner', 'aria-hidden': 'true' }));
}

/** Waehrend des Ziehens geht die Lautstaerke hoechstens so oft hinaus. */
const LIVE_MS = 120;
/** Mehrere Pfeiltasten kurz hintereinander auf der Zeitleiste sind ein Sprung. */
const KEYS_MS = 300;
/** So lange nach der Antwort auf einen Befehl zaehlen Meldungen noch nicht: die mit dem neuen Wert kann ihr kurz folgen, bis dahin spraenge der Regler zurueck. */
const SETTLE_MS = 250;

/**
 * Regler fuer etwas, das auf dem Geraet geschieht. Solange man ihn haelt oder sein Wert noch unterwegs ist, stoert ihn keine Meldung von dort, und hinaus geht
 * immer nur der letzte Wert.
 * @param {{ label: string, live?: boolean, jump: () => number, draw: (value: number) => string, send: (value: number) => Promise, settled: () => void }} what
 *   live: schon waehrend des Ziehens, sonst erst beim Loslassen; jump: Schritt der Pfeiltasten; draw: zeichnet mit und liefert den Text fuer Bildschirmleser;
 *   settled: die Meldungen zaehlen wieder
 */
function remoteSlider({ label: name, live = false, jump, draw, send, settled }) {
  const input = h('input', { type: 'range', min: 0, step: 1, 'aria-label': name });
  let held = false;
  let keys = false;
  let timer = null;
  let flying = 0;
  const busy = () => held || timer !== null || flying > 0;
  const paint = () => {
    input.style.setProperty('--fill', `${(input.value / (input.max || 1)) * 100}%`);
    input.setAttribute('aria-valuetext', draw(+input.value));
  };
  async function go() {
    timer = null;
    flying++;
    await send(+input.value);
    setTimeout(() => {
      flying--;
      if (!busy()) settled();
    }, SETTLE_MS);
  }
  input.addEventListener('input', () => {
    paint();
    if (live) timer ??= setTimeout(go, LIVE_MS);
  });
  input.addEventListener('change', () => {
    if (live) return;
    clearTimeout(timer);
    timer = setTimeout(go, keys ? KEYS_MS : 0);
  });
  input.addEventListener('pointerdown', () => {
    held = true;
    keys = false;
    const release = () => {
      removeEventListener('pointerup', release);
      removeEventListener('pointercancel', release);
      held = false;
      setTimeout(() => busy() || settled()); // "change" kommt erst nach dem Loslassen
    };
    addEventListener('pointerup', release);
    addEventListener('pointercancel', release);
  });
  input.addEventListener('keydown', (e) => {
    const dir = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1 }[e.key];
    if (!dir || e.defaultPrevented) return;
    e.preventDefault();
    keys = true;
    const before = input.value;
    input.value = +before + dir * jump();
    if (input.value === before) return;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('change'));
  });
  return {
    input,
    set(value, max) {
      if (busy()) return;
      input.max = max;
      input.value = value;
      paint();
    }
  };
}

/** Lautstaerke des Geraets: Stumm und Regler, oder der Hinweis, dass nur seine Fernbedienung sie regelt. Vorgegeben wird sie nie. */
function volumeRow() {
  const muted = () => !!cast.volume?.muted;
  const adjustable = () => !!cast.volume && !['lost', 'connecting'].includes(cast.phase);
  const mute = roundButton('gcast-key', () => adjustable() && tellCast({ type: 'mute', value: !muted() }));
  const slider = remoteSlider({
    label: t('trailer.volume'),
    live: true,
    jump: () => Math.min(5, Math.max(1, Math.round((cast.volume?.step || 0.05) * 100))),
    draw(v) {
      sign(mute, v === 0 ? 'volume-mute' : v < 50 ? 'volume-low' : 'volume', 20);
      return fmtPercent(v);
    },
    send(v) {
      if (muted() && v > 0) tellCast({ type: 'mute', value: false }); // wer am Regler dreht, will etwas hoeren
      return tellCast({ type: 'volume', level: v / 100 });
    },
    settled: () => paint()
  });
  const regular = h('div', { class: 'gcast-volume' }, mute, h('div', { class: 'slider' }, slider.input));
  const fixed = h('p', { class: 'gcast-note' }, t('gcast.volumeFixed'));
  const el = h('div', { class: 'gcast-sound' }, regular, fixed);
  function paint() {
    fixed.hidden = !cast.volume?.fixed;
    regular.hidden = !fixed.hidden;
    slider.input.disabled = !adjustable();
    mute.setAttribute('aria-disabled', String(!adjustable()));
    label(mute, t(muted() ? 'trailer.unmute' : 'trailer.mute'));
    slider.set(muted() ? 0 : Math.round((cast.volume?.level ?? 0) * 100), 100);
  }
  return { el, paint };
}

// ---------- Liste der Geraete ----------

/** So lange heisst es "wird gesucht", dann steht da, woran es liegen kann. */
const LATE_MS = 5000;

function openDevices(anchor) {
  if (isPanelOpen(anchor)) return closePanel();
  const title = h('h2');
  const spinner = h('span', { class: 'spinner', 'aria-hidden': 'true' });
  const spoken = h('p', { class: 'sr-only', role: 'status' });
  const what = h('p', { class: 'gcast-what' });
  const volume = volumeRow();
  const now = h('div', { class: 'gcast-now' }, what, volume.el);
  const others = h('h3', { class: 'menu-head' }, t('gcast.list'));
  const list = h('div', { class: 'gcast-list' });
  const emptyTitle = h('strong');
  const emptyText = h('span');
  const again = h('button', { type: 'button', class: 'btn glass sm', onclick: () => search() }, t('gcast.again'));
  const empty = h('div', { class: 'gcast-empty' }, h('p', { role: 'status' }, emptyTitle, emptyText), again);
  const end = h('button', { type: 'button', class: 'btn glass sm block' });
  const foot = h('div', { class: 'gcast-foot' }, end);
  const rows = new Map(); // Kennung -> Zeile, in der Folge, in der die Geraete kamen: ein neues kommt unten dazu, keine Zeile rueckt unter der Maus weg
  let late = false;
  let timer = null;

  const off = subscribeCast(() => paint());
  const panel = openPanel(anchor, {
    label: t('gcast.list'),
    width: 340,
    rows: '.gcast-row',
    cls: 'gcast-panel',
    onClose() {
      off();
      clearTimeout(timer);
      tellCast({ type: 'search', on: false });
    }
  });
  panel.el.append(h('div', { class: 'gcast-head' }, title, spinner), spoken, now, others, list, empty, foot);

  function deviceRow(id, symbol, onclick) {
    const lead = h('span', { class: 'check sym' });
    const name = h('span', { class: 'lbl' });
    const sub = h('span', { class: 'sub' });
    const el = h('button', { type: 'button', class: 'menu-item gcast-row', onclick }, lead, h('span', { class: 'txt' }, name, sub));
    let busy = null;
    return {
      el,
      paint(text, below, isBusy = false) {
        name.textContent = text;
        sub.textContent = below;
        sub.hidden = !below;
        el.title = [text, below].filter(Boolean).join('\n');
        if (busy === isBusy) return;
        busy = isBusy;
        lead.replaceChildren(busy ? h('span', { class: 'spinner', 'aria-hidden': 'true' }) : icon(symbol, 20));
      }
    };
  }
  const thisPc = deviceRow('', 'laptop', () => {
    if (!steerable()) return;
    panel.close();
    playHere();
  });
  thisPc.paint(t('gcast.thisDevice'), t('handoff.here'));

  function search() {
    late = false;
    clearTimeout(timer);
    timer = setTimeout(() => {
      late = true;
      paint();
    }, LATE_MS);
    tellCast({ type: 'search', on: true });
    paint();
  }

  function paint() {
    const joining = cast.phase === 'connecting';
    const on = casting(); // beim Wechsel des Geraets bleibt oben das bisherige stehen: sonst rueckten die Zeilen unter der Maus hoch
    const hadFocus = panel.el.contains(document.activeElement);
    title.textContent = on ? nameOf(joining ? cast.session.deviceName : cast.device) : t('gcast.list');
    title.title = title.textContent;
    spinner.classList.toggle('off', !cast.searching || cast.phase !== 'off'); // sonst saehe es nach der Arbeit des Geraets aus, das hier steht

    now.hidden = !on;
    const running = cast.session?.nowPlaying ? Handoff.titleLine(cast.session) : cast.phase === 'loading' ? t('gcast.loading', { device: nameOf(cast.device) }) : t('gcast.ready');
    what.textContent = cast.phase === 'lost' ? t('gcast.away') : running;
    what.title = what.textContent;
    volume.paint();

    const found = new Map(cast.devices.map((d) => [d.id, d]));
    if (joining && cast.device && !found.has(cast.device.id)) found.set(cast.device.id, cast.device); // verschwindet es beim Verbinden aus der Suche, bleibt seine Zeile
    if (on && !joining) found.delete(cast.device?.id);
    for (const id of [...rows.keys()]) if (!found.has(id)) rows.delete(id);
    for (const [id, d] of found) {
      if (!rows.has(id)) {
        rows.set(id, deviceRow(id, 'tv', () => {
          if (cast.phase !== 'connecting' || cast.device?.id !== id) tellCast({ type: 'connect', id });
        }));
      }
      const target = joining && cast.device?.id === id;
      rows.get(id).paint(d.name || t('gcast.device'), target ? t(cast.waiting ? 'gcast.consent' : 'gcast.joining') : d.app ? t('gcast.app', { app: d.app }) : d.model || '', target);
    }
    const wayBack = castPlaying() && cast.mine;
    thisPc.el.setAttribute('aria-disabled', String(!steerable())); // sie bleibt stehen, auch wenn es gerade nicht geht: sonst rueckte ein Geraet unter die Maus
    arrange(list, [...(wayBack ? [thisPc.el] : []), ...[...rows.values()].map((r) => r.el)]);
    list.hidden = !list.childElementCount;
    others.hidden = !on || list.hidden;

    empty.hidden = on || rows.size > 0;
    const vain = cast.noNetwork || late;
    emptyTitle.textContent = t(vain ? 'gcast.none' : 'gcast.searching');
    emptyText.textContent = vain ? t(cast.noNetwork ? 'gcast.noNetwork' : 'gcast.noneText') : '';
    again.hidden = !vain;

    foot.hidden = cast.phase === 'off';
    end.textContent = endLabel();
    spoken.textContent = joining ? t(cast.waiting ? 'gcast.consent' : 'gcast.connecting', { device: nameOf(cast.device) }) : on ? `${title.textContent}. ${what.textContent}` : '';

    // Ging die Zeile oder der Knopf mit dem Fokus, bekommt ihn das Panel; per Tastatur geoeffnet, geht er an die erste Zeile, sobald es eine gibt (wie die Mitteilungen)
    const focused = document.activeElement;
    if (hadFocus && (!panel.el.contains(focused) || focused.closest('[hidden]'))) panel.el.focus({ preventScroll: true });
    if (!panel.viaPointer && document.activeElement === panel.el) list.firstElementChild?.focus({ preventScroll: true });
  }
  end.addEventListener('click', () => tellCast({ type: endCommand() }));
  search();
}

// ---------- Kapsel und Steuerkarte ----------

function castCard() {
  const jumpBy = () => state.settings?.player?.seekBig ?? 10;
  const togglePause = () => steerable() && tellCast({ type: 'pause', value: !cast.session.isPaused });
  const thumb = h('span', { class: 'handoff-thumb-slot' });
  const loading = h('span', { class: 'gcast-loading', 'aria-hidden': 'true' }, h('span', { class: 'spinner' }));
  const title = h('span', { class: 'handoff-row-title' });
  const episode = h('span', { class: 'handoff-row-sub' });
  const open = sessionTitleButton(() => cast.session, () => card.fold(), h('span', { class: 'gcast-thumb' }, thumb, loading), h('span', { class: 'handoff-row-text' }, title, episode));
  const at = h('span', { class: 'handoff-row-time' });
  const total = h('span', { class: 'handoff-row-time' });
  const timeline = remoteSlider({
    label: t('gcast.timeline'),
    jump: jumpBy,
    draw: (sec) => (at.textContent = Handoff.clock(sec * SECOND)),
    send: (sec) => tellCast({ type: 'seek', to: sec }),
    settled: () => paintTime()
  });
  const time = h('div', { class: 'gcast-time' }, h('div', { class: 'slider' }, timeline.input), at, total);
  const tracks = roundButton('gcast-key', () => steerable() && !cast.tracks?.busy && openTracks());
  const back = roundButton('gcast-key', () => canSeek() && tellCast({ type: 'skip', by: -jumpBy() }));
  const toggle = roundButton('handoff-toggle gcast-toggle', togglePause);
  const forward = roundButton('gcast-key', () => canSeek() && tellCast({ type: 'skip', by: jumpBy() }));
  const next = roundButton('gcast-key', () => steerable() && tellCast({ type: 'next' }));
  const volume = volumeRow();
  const here = h('button', { type: 'button', class: 'btn primary', onclick: () => steerable() && runBusy(here, playHere) }, icon('play', 15), h('span', null, t('handoff.here')));
  const end = h('button', { type: 'button', class: 'btn glass', onclick: () => tellCast({ type: endCommand() }) });
  const spoken = h('p', { class: 'sr-only', role: 'status' });
  // Pause ohne aufzuklappen: liegt in der Zeile der Kapsel neben dem Pfeil
  const quick = roundButton('handoff-toggle gcast-quick', togglePause);
  sign(tracks, 'subtitles', 21);
  label(tracks, t('gcast.tracks'));
  tracks.setAttribute('aria-haspopup', 'menu');
  sign(back, 'back10', 26);
  sign(forward, 'fwd10', 26);
  sign(next, 'skip-next', 20);
  label(next, t('gcast.next'));

  let painted = '';
  let artKey = null;
  let clockTimer = null;
  let fresh = false; // eine neue Uebertragung laedt: die Karte klappt einmal von selbst auf
  let opened = false; // das ist in dieser Uebertragung schon geschehen
  const line = h('span', { class: 'handoff-bar-fill' });
  const card = bottomCard({
    label: t('gcast.symbol'),
    cls: ' gcast',
    content: h(
      'div',
      { class: 'handoff-card-inner' },
      open,
      time,
      h('div', { class: 'gcast-keys' }, tracks, h('span', { class: 'gcast-main' }, back, toggle, forward), next),
      volume.el,
      h('div', { class: 'gcast-actions' }, here, end),
      spoken
    ),
    beside: [quick],
    onToggle(isOpen) {
      if (isOpen && document.activeElement === quick) toggle.focus({ preventScroll: true });
      quick.inert = isOpen;
      if (card.shown) paint();
    }
  });
  const { bar } = card;
  bar.addEventListener('click', () => {
    fresh = false; // wer selbst auf- oder zuklappt, dem klappt nichts mehr von allein auf
    opened = true;
    card.setOpen(!card.open);
  });

  const canSeek = () => steerable() && cast.canSeek;

  function openTracks() {
    const { audio, subtitles, audioIndex, subtitleIndex } = cast.tracks;
    const group = (text, type, all, chosen) => [{ header: true, label: text }, ...all.map((x) => ({ type, index: x.index, label: x.label, selected: x.index === chosen }))];
    const entries = [
      ...(audio.length ? group(t('detail.audio'), 'audio', audio, audioIndex) : []),
      ...group(t('detail.subtitles'), 'subtitles', [{ index: -1, label: t('detail.off') }, ...subtitles], subtitleIndex)
    ];
    openMenu(tracks, entries, { minWidth: 240, columns: false, onPick: (e) => !e.selected && tellCast({ type: e.type, index: e.index }) });
  }

  /** Ein offenes Menue der Karte gehoert zu dem Titel, fuer den es aufging: die Spuren des naechsten haben andere Nummern. */
  const closeTracks = () => tracks.getAttribute('aria-expanded') === 'true' && closeMenu();

  function paintTime() {
    const s = cast.session;
    if (!s) return;
    const paused = cast.phase !== 'playing';
    const run = s.nowPlaying?.runTimeTicks || 0;
    timeline.set(Math.round(Handoff.livePositionTicks(s, { paused }) / SECOND), Math.round(run / SECOND));
    line.style.transform = `scaleX(${positionOf(s, paused).share})`;
  }

  function paintBar(head, titleLine) {
    const sig = JSON.stringify([head, titleLine, card.open, cast.phase === 'lost']);
    if (sig === painted) return;
    painted = sig;
    bar.replaceChildren(
      h('span', { class: `handoff-device${cast.phase === 'lost' ? ' gcast-waves' : ''}`, 'aria-hidden': 'true' }, icon('gcast-on', 21)),
      h('span', { class: 'handoff-text' }, h('span', { class: 'handoff-title', title: head }, head), h('span', { class: 'handoff-detail', title: titleLine }, titleLine || '\u00a0')),
      h('span', { class: 'handoff-chevron', 'aria-hidden': 'true' }, icon('chevron-up', 18)),
      h('span', { class: 'gcast-line', 'aria-hidden': 'true' }, line)
    );
    bar.setAttribute('aria-label', `${[head, titleLine].filter(Boolean).join(': ')}. ${t(card.open ? 'handoff.collapse' : 'handoff.expand')}`);
  }

  function paint() {
    if (cast.phase === 'off') fresh = opened = false;
    if (cast.phase === 'loading' && !opened) fresh = true;
    if (!castPlaying() || covered()) {
      clearInterval(clockTimer);
      clockTimer = null;
      closeTracks();
      return card.show(false);
    }
    const s = cast.session;
    const device = nameOf(cast.device);
    const loads = cast.phase === 'loading';
    const lost = cast.phase === 'lost';
    const head = { loading: 'gcast.loading', lost: 'gcast.lost', connecting: 'gcast.connecting' }[cast.phase] ?? (s.isPaused ? 'handoff.pausedOn' : 'handoff.playingOn');
    const item = s.nowPlaying; // null: der Server hat den Titel, der gerade laedt, noch nicht genannt
    paintBar(t(head, { device }), lost ? t('gcast.retrying') : item ? Handoff.titleLine(s) : '');
    spoken.textContent = lost ? t('gcast.lost', { device }) : '';

    const lines = Handoff.itemLines(s);
    title.textContent = title.title = lines.title;
    episode.textContent = episode.title = lines.episode ?? '';
    episode.hidden = !lines.episode;
    sessionTitleHint(open, s);
    const key = item?.id ?? '';
    if (artKey !== key) {
      artKey = key;
      thumb.replaceChildren(streamThumb(s, 'handoff-thumb'));
      closeTracks();
    }
    loading.classList.toggle('on', loads);

    for (const btn of [toggle, quick]) {
      const waits = loads || lost || cast.phase === 'buffering';
      sign(btn, waits ? null : s.isPaused ? 'play' : 'pause', btn === toggle ? 22 : 18);
      label(btn, t(s.isPaused ? 'remote.play' : 'remote.pause', { device }));
    }
    const jump = jumpBy();
    for (const [btn, key] of [[back, 'gcast.back'], [forward, 'gcast.forward']]) {
      btn.querySelector('svg text').textContent = String(jump);
      label(btn, t(key, { n: jump }));
    }
    const off = (btn, isOff) => btn.setAttribute('aria-disabled', String(isOff)); // nicht gesperrt: ein gesperrter Knopf verloere den Fokus
    [toggle, quick, next, here].forEach((btn) => off(btn, !steerable()));
    [back, forward].forEach((btn) => off(btn, !canSeek()));
    off(tracks, !steerable() || !!cast.tracks?.busy);
    tracks.setAttribute('aria-busy', String(!!cast.tracks?.busy));
    for (const [btn, isGone] of [[tracks, !cast.tracks], [next, !cast.hasNext]]) {
      if (isGone && document.activeElement === btn) toggle.focus({ preventScroll: true });
      btn.classList.toggle('gone', isGone);
    }
    here.hidden = !cast.mine;
    end.textContent = endLabel();
    if (!canSeek() && document.activeElement === timeline.input) toggle.focus({ preventScroll: true });
    timeline.input.disabled = !canSeek();
    time.hidden = !!item && !item.runTimeTicks;
    total.textContent = Handoff.clock(item?.runTimeTicks || 0);
    volume.paint();
    paintTime();
    clockTimer ??= setInterval(paintTime, 1000);
    card.show(true);
    if (fresh && item) {
      fresh = false;
      opened = true;
      card.setOpen(true, { bySelf: true });
    }
  }

  return {
    paint,
    fold: () => card.setOpen(false),
    destroy() {
      clearInterval(clockTimer);
      card.destroy();
    }
  };
}

// ---------- Rueckfragen und Fehler ----------

let toldError = null; // der zuletzt gemeldete Fehler (seq)
let answered = null; // die zuletzt beantwortete Frage (seq): sie steht noch im Zustand, bis der Hauptprozess die Antwort hat
let asking = null; // das offene Fenster einer Frage: { seq, close }
let failing = null; // ebenso das eines Fehlers: laeuft der Titel doch noch an oder scheitert ein anderer, haetten seine Knoepfe nichts mehr zu tun

function askUser(ask) {
  const names = { device: nameOf(ask.device), title: ask.title ?? '', next: ask.next ?? '' };
  const answer = (yes) => {
    answered = ask.seq;
    asking = null;
    tellCast({ type: 'answer', seq: ask.seq, yes });
  };
  const harmless = ask.kind === 'replace'; // bei den anderen beiden liegt der Fokus auf "Abbrechen"
  closePanel();
  const dialog = openModal({
    title: t(`gcast.ask.${ask.kind}.title`),
    body: h('p', { class: 'mdl-text' }, t(`gcast.ask.${ask.kind}.text`, names)),
    onCancel: () => answer(false),
    actions: [
      { label: t('action.cancel'), focus: !harmless, onclick: (close) => (close(), answer(false)) },
      { label: t(`gcast.ask.${ask.kind}.yes`), variant: harmless ? 'primary' : 'glass', primary: harmless, focus: harmless, onclick: (close) => (close(), answer(true)) }
    ]
  });
  return { seq: ask.seq, close: dialog.close };
}

function tellError({ seq, code, device, title, missed }) {
  const text = t(`gcast.err.${code}`, { device: nameOf(device), title: title ?? '' });
  if (!missed) return toast(text, { type: 'error' }); // sonst ist die Frage, wie es mit dem Titel weitergeht
  closePanel();
  const { close } = openModal({
    title: t('gcast.failTitle'),
    body: h('p', { class: 'mdl-text' }, text),
    actions: [
      { label: t('action.cancel'), onclick: (close) => close() },
      { label: t('gcast.playHere'), onclick: (close) => (close(), playHere({ type: 'here', failed: true })) },
      { label: t('action.retry'), variant: 'primary', primary: true, focus: true, onclick: (close) => (close(), tellCast({ type: 'retry' })) }
    ]
  });
  failing = { seq, close };
}

/** Zeigt Neues je einmal. Ist der Player vorne, meldet er Fehler und fragt selbst; bleibt seine Frage offen, steht sie danach hier. */
function announce() {
  const { ask, error } = cast;
  if (failing && (!error || (error.missed && error.seq !== failing.seq))) {
    failing.close();
    failing = null;
  }
  if (error && error.seq !== toldError) {
    toldError = error.seq;
    if (!inPlayer()) tellError(error);
  }
  if (asking && (asking.seq !== ask?.seq || inPlayer())) {
    asking.close();
    asking = null;
  }
  if (ask && !asking && ask.seq !== answered && !inPlayer()) asking = askUser(ask);
}

// ---------- Einfuehrung ----------

const TIP_KEY = 'tip:googleCast';

/**
 * Einmal je Installation, sobald die Startseite steht: wofuer das neue Zeichen da ist. Liegt gerade etwas darueber (Player, Fenster, Menue), kommt sie beim
 * naechsten Mal. Liefert das Schliessen von Hand (der Klick auf das Zeichen selbst) und den Abbau.
 */
function introduction(btn) {
  let el = null;
  function close() {
    if (!el) return;
    const gone = el;
    el = null;
    store.set(TIP_KEY, true);
    btn.classList.remove('hint');
    if (gone.contains(document.activeElement)) btn.focus({ preventScroll: true });
    gone.classList.add('out');
    gone.inert = true;
    setTimeout(() => gone.remove(), 220);
  }
  function show() {
    if (el || state.devNoSplash || store.get(TIP_KEY, false) || !btn.isConnected || cast.phase !== 'off') return;
    if (covered() || isOverlayOpen() || isPanelOpen() || !/^#\/home/.test(location.hash)) return;
    el = h(
      'aside',
      { class: 'seerr-tip gcast-tip', role: 'note', 'aria-label': t('gcast.tip.title') },
      h('div', { class: 'seerr-tip-text' }, h('strong', null, t('gcast.tip.title')), h('span', null, t('gcast.tip.text')), h('button', { class: 'btn primary sm', type: 'button', onclick: close }, t('gcast.tip.ok')))
    );
    btn.classList.add('hint');
    btn.closest('.topbar').append(el);
  }
  const onHome = () => afterSplash(show);
  document.addEventListener('home-ready', onHome);
  return {
    close,
    destroy() {
      document.removeEventListener('home-ready', onHome);
      el?.remove();
    }
  };
}

// ---------- fuer den Rahmen der App (app.js buildShell) ----------

/** Zeichen fuer die Kopfleiste und Kapsel; der Rahmen meldet den Seitenwechsel (die Karte klappt zu) und baut beides mit sich ab. */
export function castControls() {
  const btn = h('button', { class: 'tool gcast-btn', type: 'button', 'aria-haspopup': 'dialog', 'aria-expanded': 'false' });
  const tip = introduction(btn);
  const card = castCard();
  btn.addEventListener('click', () => {
    tip.close();
    openDevices(btn);
  });
  function paintSymbol() {
    sign(btn, casting() ? 'gcast-on' : 'gcast', 22);
    btn.classList.toggle('gcast-waves', cast.phase === 'connecting' || cast.phase === 'lost');
    label(btn, t({ off: 'gcast.symbol', connecting: 'gcast.symbolConnecting', lost: 'gcast.lost' }[cast.phase] ?? 'gcast.symbolOn', { device: nameOf(cast.device) }));
  }
  const off = subscribeCast(() => {
    paintSymbol();
    card.paint();
    announce();
  });
  // Player, Vorhang und Quick-Connect-Maske liegen ueber allem (Klassen an der Wurzel): solange steht die Kapsel nicht darunter, und Fragen stellt der Player
  const watcher = new MutationObserver(() => {
    card.paint();
    announce();
  });
  watcher.observe(root, { attributes: true, attributeFilter: ['class'] });
  paintSymbol();
  return {
    btn,
    pageChanged() {
      card.fold();
      card.paint();
    },
    destroy() {
      off();
      watcher.disconnect();
      tip.destroy();
      card.destroy();
    }
  };
}
