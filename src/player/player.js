import { h, icon } from '../renderer/js/dom.js';
import { installNoDrag } from '../renderer/js/no-drag.js';
import { installMotion, reducedMotion } from '../renderer/js/motion.js';
import { formatSpan, formatClock, endsAt, chapterAt, isGenericChapter } from './pause.js';
import { mediaTagRow } from '../renderer/js/tags.js';
import { tabRow } from '../renderer/js/pager.js';

installNoDrag();
installMotion(); // Bewegung nur nach der Systemeinstellung "Bewegung reduzieren" (motion.js)

// ---------- Texte ----------
const TEXT = {
  de: {
    minimize: 'Minimieren', maximize: 'Maximieren', closeWindow: 'Fenster schließen',
    back: 'Zurück', pause: 'Pause', play: 'Abspielen', rew: '10 Sekunden zurück', fwd: '10 Sekunden vor', volume: 'Lautstärke', mute: 'Stumm',
    tracks: 'Audio & Untertitel', audio: 'Audio', subs: 'Untertitel', off: 'Aus', speed: 'Geschwindigkeit', aspect: 'Bildformat', chapters: 'Kapitel',
    info: 'Technik-Info', fullscreen: 'Vollbild', next: 'Nächste Folge', skipIntro: 'Intro überspringen', close: 'Schließen', loading: 'Wird geladen…',
    skipped: '{name} übersprungen', segIntro: 'Intro', segOutro: 'Abspann', segRecap: 'Rückblick', segPreview: 'Vorschau',
    upnextIn: 'Startet in {n} s', upnextPlay: 'Abspielen', upnextHide: 'Ausblenden', qualityFormat: 'Qualität & Bildformat',
    buffering: 'Puffert…', error: 'Wiedergabefehler', forced: 'Erzwungen', external: 'Extern', delay: 'Verzögerung', size: 'Größe', auto: 'Automatisch',
    fit: 'Einpassen', fill: 'Füllen', stretch: 'Dehnen', directPlay: 'Direct Play', directStream: 'Direct Stream', transcode: 'Transcode', method: 'Methode', container: 'Container',
    video: 'Video', audioSec: 'Audio', output: 'Ausgabe', codec: 'Codec', resolution: 'Auflösung', fps: 'Bilder/s', hdr: 'Dynamikbereich', depth: 'Farbtiefe',
    channels: 'Kanäle', hwdec: 'Hardware-Dekodierung', renderer: 'Renderer', dropped: 'Verworfene Bilder', bitrate: 'Bitrate', cache: 'Puffer', mpv: 'mpv',
    volumeNow: 'Lautstärke {v} %', muted: 'Stumm', unmuted: 'Ton an', speedNow: 'Geschwindigkeit {v}×', chapter: 'Kapitel {n}', noTracks: 'Keine Spuren', remaining: 'Verbleibend', elapsed: 'Laufzeit',
    device: 'Gerät', noAudioOut: 'keine Tonausgabe', bitstream: 'Bitstream', audioFallback: 'Ton-Ausgabe zurückgesetzt auf Stereo', transcodeFallback: 'Direkt nicht abspielbar, der Server transcodiert', streamResume: 'Verbindung abgerissen, lädt an dieser Stelle neu',
    loadingTranscode: 'Transcodierung wird vorbereitet…', quality: 'Qualität', mbit: '{n} Mbit/s', qualityUpTo: 'bis {n} Mbit/s',
    q1080high: '1080p hoch', qSetting: 'Einstellung',
    serverLimit: 'Server-Limit (Internet)',
    moreLangs: 'Weitere Sprachen ({n})', lessLangs: 'Weniger Sprachen', unknownLang: 'Unbekannte Sprache',
    pauseTag: 'Pausiert', pauseResume: 'Weiter', pauseKey: 'Leertaste', pauseEnds: 'Endet um {t}', pauseLeft: 'noch {d}', pauseOf: '{a} von {b}', season: 'Staffel {n}', episodeN: 'Folge {n}',
    episodes: 'Folgen', specials: 'Specials', playingNow: 'Läuft', parts: 'Teile', partN: 'Teil {n}', version: 'Version', pageBack: 'Zurück blättern', pageForward: 'Weiter blättern'
  },
  en: {
    minimize: 'Minimize', maximize: 'Maximize', closeWindow: 'Close window',
    back: 'Back', pause: 'Pause', play: 'Play', rew: 'Back 10 seconds', fwd: 'Forward 10 seconds', volume: 'Volume', mute: 'Mute',
    tracks: 'Audio & Subtitles', audio: 'Audio', subs: 'Subtitles', off: 'Off', speed: 'Speed', aspect: 'Aspect ratio', chapters: 'Chapters',
    info: 'Technical info', fullscreen: 'Fullscreen', next: 'Next episode', skipIntro: 'Skip intro', close: 'Close', loading: 'Loading…',
    skipped: '{name} skipped', segIntro: 'Intro', segOutro: 'Credits', segRecap: 'Recap', segPreview: 'Preview',
    upnextIn: 'Starts in {n} s', upnextPlay: 'Play', upnextHide: 'Hide', qualityFormat: 'Quality & Aspect',
    buffering: 'Buffering…', error: 'Playback error', forced: 'Forced', external: 'External', delay: 'Delay', size: 'Size', auto: 'Automatic',
    fit: 'Fit', fill: 'Fill', stretch: 'Stretch', directPlay: 'Direct Play', directStream: 'Direct Stream', transcode: 'Transcode', method: 'Method', container: 'Container',
    video: 'Video', audioSec: 'Audio', output: 'Output', codec: 'Codec', resolution: 'Resolution', fps: 'Frames/s', hdr: 'Dynamic range', depth: 'Bit depth',
    channels: 'Channels', hwdec: 'Hardware decoding', renderer: 'Renderer', dropped: 'Dropped frames', bitrate: 'Bitrate', cache: 'Buffer', mpv: 'mpv',
    volumeNow: 'Volume {v}%', muted: 'Muted', unmuted: 'Sound on', speedNow: 'Speed {v}×', chapter: 'Chapter {n}', noTracks: 'No tracks', remaining: 'Remaining', elapsed: 'Elapsed',
    device: 'Device', noAudioOut: 'no audio output', bitstream: 'Bitstream', audioFallback: 'Audio output reset to stereo', transcodeFallback: 'Cannot play directly, the server is transcoding', streamResume: 'Connection lost, reloading at this position',
    loadingTranscode: 'Preparing transcode…', quality: 'Quality', mbit: '{n} Mbit/s', qualityUpTo: 'up to {n} Mbit/s',
    q1080high: '1080p high', qSetting: 'Setting',
    serverLimit: 'Server limit (internet)',
    moreLangs: 'More languages ({n})', lessLangs: 'Fewer languages', unknownLang: 'Unknown language',
    pauseTag: 'Paused', pauseResume: 'Resume', pauseKey: 'Space', pauseEnds: 'Ends at {t}', pauseLeft: '{d} left', pauseOf: '{a} of {b}', season: 'Season {n}', episodeN: 'Episode {n}',
    episodes: 'Episodes', specials: 'Specials', playingNow: 'Playing', parts: 'Parts', partN: 'Part {n}', version: 'Version', pageBack: 'Scroll back', pageForward: 'Scroll forward'
  }
};
let lang = 'de';
const tr = (k, vars) => {
  let s = TEXT[lang][k] ?? TEXT.en[k] ?? k;
  if (vars) for (const [a, b] of Object.entries(vars)) s = s.replace(`{${a}}`, b);
  return s;
};

// ---------- Zustand ----------
const S = { phase: 'loading', position: 0, duration: 0, paused: false, buffering: false, volume: 100, mute: false, speed: 1, tracks: { audio: [], sub: [] }, chapters: [], jfChapters: [], segments: [], next: null, media: null, stats: {}, skip: null, upnext: null, format: null };
let shown = { position: 0, at: performance.now() };
let uiVisible = true;
let hideTimer = null;
let hoverBar = false;
let dragging = false;
let infoOpen = false;
let popup = null;
let remainingMode = false;
let lastSentUi = null;

const send = (cmd) => window.player.send(cmd);

// ---------- Aufbau ----------
const root = document.getElementById('ui');
root.classList.add('ui-on');

// Schliessen: sofort sichtbar reagieren (Steuerung weg, Ladekreis), nur einmal senden. Der Hauptprozess wartet nicht auf den Server.
let closing = false;
function requestClose() {
  if (closing) return;
  closing = true;
  closePopup();
  root.classList.add('closing', 'busy');
  send({ type: 'close' });
  // Sicherung: kommt wider Erwarten keine Antwort, ist die Bedienung nicht fuer immer gesperrt.
  setTimeout(() => {
    closing = false;
    root.classList.remove('closing');
    paintPlayState();
  }, 6000);
}
/** "Zurueck": zuerst offene Panels schliessen, dann den Player. */
function goBack() {
  if (popup) return closePopup();
  if (infoOpen) return toggleInfo(false);
  requestClose();
}

const backBtn = h('button', { class: 'round', type: 'button', 'aria-label': tr('back'), onclick: requestClose }, icon('back', 22));
const t1 = h('div', { class: 't1' });
const t2 = h('div', { class: 't2' }, h('span', { class: 'txt' }), h('span', { class: 'badges' }));
const winBtn = (name, label, action, cls = '') => h('button', { class: `wbtn ${cls}`.trim(), type: 'button', title: label, 'aria-label': label, onclick: () => send({ type: 'window', action }) }, icon(name, 18));
const winctl = h('div', { class: 'winctl' }, winBtn('win-min', tr('minimize'), 'minimize'), winBtn('win-max', tr('maximize'), 'maximize'), winBtn('x', tr('closeWindow'), 'close', 'close'));
const top = h('div', { class: 'top' }, backBtn, h('div', { class: 'titles' }, t1, t2), winctl);

// Fenster per Ziehen am Titelbereich verschieben, Doppelklick maximiert (das Overlay liegt ueber der System-Titelleiste).
let dragFrom = null;
top.addEventListener('pointerdown', (e) => {
  if (e.button !== 0 || e.target.closest('button') || S.fullscreen) return;
  dragFrom = { x: e.screenX, y: e.screenY };
  top.setPointerCapture(e.pointerId);
  send({ type: 'window', action: 'drag-start' });
});
top.addEventListener('pointermove', (e) => {
  if (dragFrom) send({ type: 'window', action: 'drag-move', dx: e.screenX - dragFrom.x, dy: e.screenY - dragFrom.y });
});
const endWindowDrag = () => {
  dragFrom = null;
};
top.addEventListener('pointerup', endWindowDrag);
top.addEventListener('pointercancel', endWindowDrag);
top.addEventListener('dblclick', (e) => {
  if (!e.target.closest('button') && !S.fullscreen) send({ type: 'window', action: 'maximize' });
});

const spinner = h('div', { class: 'spinner' });
const pulse = h('div', { class: 'pulse' });
const status = h('div', { class: 'status' });
const flash = h('div', { class: 'flash' });
const center = h('div', { class: 'center' }, spinner, pulse, status);

// Ueber dem Bild nur "Intro ueberspringen" (Plan P22, E10, wie die Apple-App). Steht das Intro auf "Automatisch", fuellt sich der Knopf hinter dem Text von links
// nach rechts (`.cd > i`), dann springt der Player; Zeit und Dauer kommen vom Hauptprozess (S.skip.timer, Spielzeit: Pause haelt die Fuellung an).
const cdFill = () => h('span', { class: 'cd', 'aria-hidden': 'true' }, h('i'));
const skipBtn = h('button', { class: 'skip', type: 'button', hidden: true, onclick: () => send({ type: 'skip' }) }, cdFill(), icon('skip-next', 18), h('span', null, tr('skipIntro')));
const floaters = h('div', { class: 'floaters' }, skipBtn);

// Bildschirm "Naechste Folge" (Countdown): im Abspann laeuft das Bild links klein weiter (mpv zeichnet es dorthin, die Flaeche hier laesst genau
// diesen Ausschnitt frei: .upnext-hole), am Ende der Folge steht dort das Bild der naechsten Folge. "Abspielen" fuellt sich bis zum Start.
const upHole = h('div', { class: 'upnext-hole', 'aria-hidden': 'true' });
const upThumb = h('img', { class: 'upnext-thumb', alt: '', draggable: 'false', hidden: true });
const upKicker = h('div', { class: 'upnext-k' }, tr('next'));
const upLabel = h('div', { class: 'upnext-label' });
const upTitle = h('h2', { class: 'upnext-title' });
const upText = h('p', { class: 'upnext-text' });
const upPlay = h('button', { class: 'upnext-play counting', type: 'button', onclick: () => send({ type: 'next' }) }, cdFill(), icon('play', 18), h('span', null, tr('upnextPlay')));
const upHide = h('button', { class: 'upnext-hide', type: 'button', onclick: () => send({ type: 'upnext-cancel' }) }, h('span'));
const upWhen = h('div', { class: 'upnext-when' });
const upnext = h(
  'section',
  { class: 'upnext', hidden: true, 'aria-label': tr('next') },
  upHole,
  upThumb,
  h('div', { class: 'upnext-body' }, upKicker, upLabel, upTitle, upText, h('div', { class: 'upnext-actions' }, upPlay, upHide), upWhen)
);

const tCur = h('div', { class: 'time' }, '0:00');
const tEnd = h('div', { class: 'time right', title: tr('remaining'), onclick: () => { remainingMode = !remainingMode; paintTimes(); } }, '0:00');
const bufEl = h('i', { class: 'buf' });
const playedEl = h('i', { class: 'played' });
const knob = h('div', { class: 'knob' });
const track = h('div', { class: 'track' }, bufEl, playedEl);
const pvImg = h('div', { class: 'pv-img' });
const pvTime = h('div', { class: 'pv-time' }, '0:00');
const pvChap = h('div', { class: 'pv-chap' });
const preview = h('div', { class: 'preview' }, pvImg, pvChap, pvTime);
const seek = h('div', { class: 'seek', tabindex: '0', role: 'slider', 'aria-label': 'Position' }, track, knob, preview);

const mkBtn = (name, label, onclick, extra = '') => h('button', { class: `ibtn ${extra}`.trim(), type: 'button', title: label, 'aria-label': label, onclick }, icon(name, 24));
const playBtn = mkBtn('pause', tr('pause'), () => send({ type: 'pause' }), 'big');
// Sprungweiten kommen aus den Einstellungen (Standard 5 s / 10 s)
const pb = () => ({ seekSmall: 5, seekBig: 10, wheelAction: 'volume', ...(S.ui?.playback ?? {}) });
const rewBtn = mkBtn('back10', tr('rew'), () => jump(-1), 'jump');
const fwdBtn = mkBtn('fwd10', tr('fwd'), () => jump(1), 'jump');
/**
 * Sprung um die grosse Sprungweite (Knoepfe, J und L). Wie in der Apple-App (Build 146.3) dreht dabei der Pfeilkreis des Knopfes einmal in Pfeilrichtung, die
 * Zahl bleibt stehen. Gezaehlt wird in ganzen Drehungen am Kreis selbst (svg > g), den Uebergang macht das CSS (.ibtn.jump): ein zweiter Druck waehrend der
 * Drehung haengt eine weitere an, statt von vorn zu beginnen. "Bewegung reduzieren": keine Drehung, der Kreis blendet nur kurz ab.
 * @param {-1|1} dir zurueck oder vor
 */
function jump(dir) {
  send({ type: 'seek', by: dir * pb().seekBig });
  const ring = (dir < 0 ? rewBtn : fwdBtn).querySelector('svg > g');
  if (reducedMotion()) return void ring.animate([{ opacity: 1 }, { opacity: 0.35 }, { opacity: 1 }], { duration: 220, easing: 'ease-in-out' });
  const turns = (Number(ring.dataset.turns) || 0) + dir;
  ring.dataset.turns = turns;
  ring.style.rotate = `${turns * 360}deg`;
}
/** Zeigt die eingestellte Sprungweite in den Icons und Tooltips (nur die Zahl wechselt: der Kreis behaelt seine Drehung). */
function paintSeekButtons() {
  const n = pb().seekBig;
  for (const [btn, key] of [[rewBtn, 'rew'], [fwdBtn, 'fwd']]) {
    btn.querySelector('svg text').textContent = String(n);
    btn.title = tr(key).replace('10', String(n));
    btn.setAttribute('aria-label', btn.title);
  }
}
const nextBtn = mkBtn('skip-next', tr('next'), () => send({ type: 'next' }));
nextBtn.hidden = true;
const volBtn = mkBtn('volume', tr('mute'), () => send({ type: 'mute' }));
const volInput = h('input', { type: 'range', min: 0, max: 130, step: 1, value: 100, 'aria-label': tr('volume') });
volInput.addEventListener('input', () => {
  volInput.style.setProperty('--fill', `${(volInput.value / 130) * 100}%`);
  send({ type: 'volume', value: +volInput.value });
});
const vol = h('div', { class: 'vol' }, volBtn, h('div', { class: 'vol-slider' }, volInput));
const tracksBtn = mkBtn('subtitles', tr('tracks'), (e) => togglePopup('tracks', e.currentTarget));
const chapBtn = mkBtn('list', tr('chapters'), (e) => togglePopup('chapters', e.currentTarget));
// Folgen und Staffeln der laufenden Serie (wie bei Netflix): nur bei Serien mit mehr als einer Folge
const epsBtn = mkBtn('layers', tr('episodes'), (e) => togglePopup('episodes', e.currentTarget));
epsBtn.hidden = true;
// Teile eines Films aus mehreren Dateien (Apple-App 112.35: Reiter "Teile" an der Stelle von "Weiter ansehen"; hier wie "Folgen" ein Knopf mit Liste)
const partsBtn = mkBtn('parts', tr('parts'), (e) => togglePopup('parts', e.currentTarget));
partsBtn.hidden = true;
const speedBtn = h('button', { class: 'chip', type: 'button', title: tr('speed'), onclick: (e) => togglePopup('speed', e.currentTarget) }, '1×');
// Ein Menue "Qualitaet & Bildformat" direkt nach dem Ton (wie die Apple-App): Qualitaet nur, wenn Transcoding erlaubt ist, das Bildformat immer
const qualityBtn = mkBtn('settings', tr('qualityFormat'), (e) => togglePopup('quality', e.currentTarget));
const infoBtn = mkBtn('info', tr('info'), () => toggleInfo());
const fsBtn = mkBtn('fullscreen', tr('fullscreen'), () => send({ type: 'fullscreen' }));
// Zwei Glas-Kapseln statt loser Knoepfe (wie die Steuerelement-Gruppen in iOS 26)
const ctrls = h('div', { class: 'ctrls' }, h('div', { class: 'cluster' }, playBtn, rewBtn, fwdBtn, nextBtn, vol), h('div', { class: 'sp' }), h('div', { class: 'cluster' }, tracksBtn, qualityBtn, epsBtn, partsBtn, chapBtn, speedBtn, infoBtn, fsBtn));
const bar = h('div', { class: 'bar' }, h('div', { class: 'seekrow' }, tCur, seek, tEnd), ctrls);
// Vor dem ersten Eintrag (Klasse pre): das Fenster steht schon, der Hauptprozess plant noch und hat Titel, Laufzeit und Knoepfe nicht gemeldet. Bis dahin
// stehen nur der Kopf mit "Zurueck" und der Ladekreis; die Leiste blendet erst ein, wenn sie ihre endgueltige Form hat, und nimmt vorher auch keinen Fokus
// an (Apple 147.20; bis 1.2.102 stand sie leer da und fuellte sich, die Knoepfe fuer Folgen kamen nach).
root.classList.add('pre');
bar.inert = true;

const infoPanel = h('aside', { class: 'info', hidden: true });
const errCard = h('div', { class: 'errcard', hidden: true });

// Pausenbildschirm (Logo, Beschreibung, "Endet um ..."): liegt ganz unten, die Bedienung kommt bei jeder Regung wieder darueber
const pauseCard = h('div', { class: 'pause-card' });
const pauseLayer = h('section', { class: 'pause', hidden: true, 'aria-hidden': 'true', 'aria-label': 'Pause' }, pauseCard);

root.append(pauseLayer, top, center, flash, floaters, infoPanel, bar, upnext, errCard);

// ---------- Hilfsfunktionen ----------
const clock = (sec) => {
  sec = Math.max(0, Math.floor(sec || 0));
  const hh = Math.floor(sec / 3600);
  const mm = Math.floor((sec % 3600) / 60);
  const ss = String(sec % 60).padStart(2, '0');
  return hh ? `${hh}:${String(mm).padStart(2, '0')}:${ss}` : `${mm}:${ss}`;
};
const langName = (c) => {
  if (!c || c === 'und') return '';
  try {
    return new Intl.DisplayNames([lang], { type: 'language' }).of(c) ?? c;
  } catch {
    return c;
  }
};
const chaptersList = () => (S.chapters?.length ? S.chapters : S.jfChapters ?? []);

function showFlash(text, ms = 1300) {
  flash.textContent = text;
  flash.classList.add('show');
  clearTimeout(showFlash.t);
  showFlash.t = setTimeout(() => flash.classList.remove('show'), ms);
}
function doPulse(name) {
  pulse.replaceChildren(icon(name, 38));
  pulse.classList.remove('go');
  void pulse.offsetWidth;
  pulse.classList.add('go');
}

// ---------- UI-Sichtbarkeit ----------
function setUi(on) {
  if (uiVisible === on) return;
  uiVisible = on;
  root.classList.toggle('ui-on', on);
  document.body.classList.toggle('idle', !on);
  if (on) {
    // Waehrend die Leiste ausgeblendet war, wurde sie nicht mitgezeichnet: jetzt aufholen
    paintBar();
    paintTimes();
  }
  // Untertitel ueber die Leiste schieben, solange sie sichtbar ist
  if (lastSentUi !== on) {
    lastSentUi = on;
    send({ type: 'ui', visible: on });
  }
}
function wake() {
  setUi(true);
  clearTimeout(hideTimer);
  hideTimer = setTimeout(maybeHide, 3200);
}
function maybeHide() {
  if (S.paused || popup || hoverBar || dragging || S.phase !== 'playing') {
    hideTimer = setTimeout(maybeHide, 1200);
    return;
  }
  setUi(false);
}
bar.addEventListener('pointerenter', () => (hoverBar = true));
bar.addEventListener('pointerleave', () => (hoverBar = false));
top.addEventListener('pointerenter', () => (hoverBar = true));
top.addEventListener('pointerleave', () => (hoverBar = false));
window.addEventListener('pointermove', wake);
window.addEventListener('pointerdown', wake);

// ---------- Pausenbildschirm ----------
// Dauert die Pause einige Sekunden ohne Bedienung, blendet er Logo (sonst den Titel), Folge, Angaben, Beschreibung und "Endet um ..." ein und die Leiste aus.
// Jede Regung (Maus, Taste, Rad) blendet ihn wieder aus und holt die Bedienung zurueck; nach derselben Wartezeit ohne Regung kommt er erneut.
// Gesteuert wird zustandsbasiert (alle 400 ms), nicht ueber einzelne Ereignisse: so greifen auch Menues, Info, Puffern und Schliessen ohne Sonderfaelle.
let lastActivity = performance.now();
let pauseShown = false;
let pauseTick = null;
let pauseTimes = null; // Elemente, die sich waehrend der Pause aendern (Fortschritt, Uhrzeit des Endes)

const pauseCfg = () => ({ on: S.ui?.pauseScreen?.on !== false, sec: Math.min(120, Math.max(2, Number(S.ui?.pauseScreen?.sec) || 6)) });
const pauseEligible = () => !!S.paused && S.phase === 'playing' && !S.buffering && !closing && !popup && !infoOpen && !dragging && !!S.pauseInfo && pauseCfg().on;

function paintPauseTimes() {
  if (!pauseTimes) return;
  const d = S.duration || 0;
  const { at, left } = endsAt(Date.now(), d, shown.position, S.speed);
  pauseTimes.fill.style.width = `${d ? Math.min(100, (shown.position / d) * 100) : 0}%`;
  pauseTimes.pos.textContent = d ? tr('pauseOf', { a: clock(shown.position), b: clock(d) }) : clock(shown.position);
  pauseTimes.end.replaceChildren(...(d ? [h('b', null, tr('pauseEnds', { t: formatClock(at, lang) })), h('span', null, tr('pauseLeft', { d: formatSpan(left, lang) }))] : []));
}

function paintPause() {
  const p = S.pauseInfo;
  if (!p) return;
  const kids = [h('div', { class: 'pause-tag' }, icon('pause', 13), h('span', null, tr('pauseTag')))];
  // Logo; fehlt es oder laesst es sich nicht laden, steht der Titel als Text da
  const heading = h('h2', { class: 'pause-title' }, p.title);
  if (p.logo) {
    const img = h('img', { class: 'pause-logo', alt: p.title, src: p.logo, decoding: 'async', draggable: 'false' });
    img.addEventListener('error', () => img.replaceWith(heading), { once: true });
    kids.push(img);
  } else {
    kids.push(heading);
  }
  if (p.isEpisode) {
    const label = [p.season != null ? tr('season', { n: p.season }) : '', p.episode != null ? tr('episodeN', { n: p.episode }) : ''].filter(Boolean).join(' · ');
    kids.push(h('div', { class: 'pause-ep' }, label ? h('span', { class: 'k' }, label) : null, p.episodeName ? h('span', { class: 'n' }, p.episodeName) : null));
  }
  const meta = [];
  if (p.year) meta.push(h('span', null, String(p.year)));
  if (p.rating) meta.push(h('span', { class: 'pause-rating' }, p.rating));
  if (p.score) meta.push(h('span', { class: 'pause-score' }, icon('star', 13), String(p.score)));
  if (S.duration) meta.push(h('span', null, formatSpan(S.duration, lang)));
  const tagRow = mediaTagRow(S.tags ?? [], { surface: 'dark' }); // dieselben Tags wie neben dem Titel
  if (tagRow) meta.push(tagRow);
  if (meta.length) kids.push(h('div', { class: 'pause-meta' }, ...meta));
  const story = p.overview || p.tagline;
  if (story) kids.push(h('p', { class: 'pause-ov' }, story));
  if (p.genres?.length) kids.push(h('div', { class: 'pause-genres' }, p.genres.join(' · ')));
  const ch = chapterAt(chaptersList(), shown.position);
  const fill = h('i');
  const pos = h('span', { class: 'a' });
  const end = h('span', { class: 'b' });
  pauseTimes = { fill, pos, end };
  kids.push(
    h(
      'div',
      { class: 'pause-progress' },
      ch ? h('div', { class: 'pause-chapter' }, tr('chapter', { n: ch.n }) + (isGenericChapter(ch.title) ? '' : ` · ${ch.title}`)) : null,
      h('div', { class: 'pause-bar' }, fill),
      h('div', { class: 'pause-times' }, pos, end)
    )
  );
  kids.push(h('div', { class: 'pause-actions' }, h('button', { class: 'pause-go', type: 'button', onclick: () => send({ type: 'pause' }) }, icon('play', 18), h('span', null, tr('pauseResume'))), h('span', { class: 'pause-hint' }, h('kbd', null, tr('pauseKey')))));
  kids.forEach((k, i) => k.style.setProperty('--i', String(i))); // gestaffeltes Einblenden
  pauseCard.replaceChildren(...kids);
  paintPauseTimes();
}

function showPause() {
  paintPause();
  pauseShown = true;
  clearTimeout(hidePause.t);
  pauseLayer.hidden = false;
  pauseLayer.setAttribute('aria-hidden', 'false');
  root.classList.add('pause-on');
  setUi(false);
  requestAnimationFrame(() => requestAnimationFrame(() => pauseShown && pauseLayer.classList.add('in')));
  clearInterval(pauseTick);
  pauseTick = setInterval(paintPauseTimes, 15000); // "Endet um" wandert mit, solange man pausiert
}

function hidePause() {
  if (!pauseShown) return;
  pauseShown = false;
  clearInterval(pauseTick);
  root.classList.remove('pause-on');
  pauseLayer.classList.remove('in');
  pauseLayer.setAttribute('aria-hidden', 'true');
  hidePause.t = setTimeout(() => {
    if (!pauseShown) pauseLayer.hidden = true;
  }, 700);
}

function pauseActivity(e) {
  // Ein Mausereignis ohne Bewegung (Fenster verschoben, Zeiger steht still) zaehlt nicht
  if (e.type === 'pointermove' && !e.movementX && !e.movementY) return;
  lastActivity = performance.now();
  if (pauseShown) {
    hidePause();
    wake();
  }
}
for (const type of ['pointermove', 'pointerdown', 'keydown', 'wheel']) window.addEventListener(type, pauseActivity, { capture: true, passive: true });

setInterval(() => {
  if (pauseShown) {
    if (!pauseEligible()) hidePause();
  } else if (pauseEligible() && performance.now() - lastActivity >= pauseCfg().sec * 1000) {
    showPause();
  }
}, 400);

// ---------- Rendering ----------
function paintTimes() {
  const pos = shown.position;
  tCur.textContent = clock(pos);
  tEnd.textContent = S.duration ? (remainingMode ? `−${clock(S.duration - pos)}` : clock(S.duration)) : '--:--';
}

function paintBar() {
  const d = S.duration || 0;
  const frac = d ? Math.min(1, shown.position / d) : 0;
  // Nur schreiben, was sich sichtbar aendert (bei Pause und im Stillstand kostet das Bild sonst jedes Mal Neuzeichnen)
  const px = Math.round(frac * 4000);
  if (paintBar.px === px && !dragging) return;
  paintBar.px = px;
  playedEl.style.transform = `scaleX(${frac})`;
  if (!dragging) knob.style.left = `${frac * 100}%`;
}

function paintSegments() {
  track.querySelectorAll('.seg, .tick').forEach((n) => n.remove());
  const d = S.duration;
  if (!d) return;
  for (const s of S.segments ?? []) track.append(h('i', { class: 'seg', style: { left: `${(s.start / d) * 100}%`, width: `${((s.end - s.start) / d) * 100}%` } }));
  for (const c of chaptersList().slice(1)) track.append(h('i', { class: 'tick', style: { left: `${(c.time / d) * 100}%` } }));
}

function paintTitle() {
  t1.textContent = S.title ?? '';
  const txt = t2.querySelector('.txt');
  const b = t2.querySelector('.badges');
  txt.textContent = S.subtitle ?? '';
  // Tags wie in der Apple-App (Plan P22, Y10): was wirklich ankommt, in der Rangfolge des Players; reicht der Platz nicht, fallen die hinteren weg
  const row = mediaTagRow(S.tags ?? [], { surface: 'dark', fit: true });
  b.replaceChildren(...(row ? [row] : []));
}

function paintPlayState() {
  const paused = !!S.paused;
  playBtn.replaceChildren(icon(paused ? 'play' : 'pause', 26));
  playBtn.title = paused ? tr('play') : tr('pause');
  root.classList.toggle('busy', closing || S.phase === 'loading' || !!S.buffering);
  status.textContent = closing ? '' : S.phase === 'loading' ? (S.method === 'Transcode' ? tr('loadingTranscode') : tr('loading')) : S.buffering ? tr('buffering') : '';
  if (paused && S.phase === 'playing') wake();
}

function paintVolume() {
  const v = S.mute ? 0 : S.volume ?? 100;
  volBtn.replaceChildren(icon(v === 0 ? 'volume-mute' : v < 50 ? 'volume-low' : 'volume', 24));
  if (document.activeElement !== volInput) volInput.value = S.volume ?? 100;
  volInput.style.setProperty('--fill', `${((S.volume ?? 100) / 130) * 100}%`);
}

/** "Intro ueberspringen" und der Knopf "Naechste Folge" in der Leiste; die Regeln stehen im Hauptprozess (src/shared/player-rules.js). */
function paintSkip() {
  skipBtn.hidden = !(S.skip?.type === 'Intro') || !!S.upnext;
  if (!skipBtn.hidden) skipBtn.querySelector('span:last-child').textContent = tr('skipIntro'); // Sprache steht erst nach dem ersten Zustand fest
  skipBtn.classList.toggle('counting', !skipBtn.hidden && !!S.skip?.timer);
  nextBtn.hidden = !S.next && !episodesPending();
  nextBtn.disabled = !S.next;
}

/**
 * Die Folgen der Serie werden noch geladen (der Hauptprozess meldet dann episodes: null, ohne Serie oder ohne Liste []). "Naechste Folge" und "Folgen"
 * stehen in der Zeit schon an ihrem Platz, noch nicht bedienbar: die Leiste hat beim Start gleich ihre endgueltige Form und rueckt nicht mehr, wenn die
 * Liste kommt (Apple 147.20; bis 1.2.102 kamen beide Knoepfe nach, auch waehrend die Leiste schon zu sehen war).
 */
function episodesPending() {
  return S.episodes === null;
}

/** Fuellung eines Knopfs (0..1). Bewusst kein CSS-Ablauf: bei reduzierter Bewegung liefe der sonst sofort durch. */
function fillTo(btn, p) {
  const fill = btn.querySelector('.cd > i');
  if (fill) fill.style.transform = `scaleX(${Math.min(1, Math.max(0, p))})`;
}

/** Je Bild: Fuellung von "Intro ueberspringen" nach Spielzeit, Countdown "Naechste Folge" nach der Wanduhr. */
function paintCountdowns() {
  const t = S.skip?.timer;
  if (t && !skipBtn.hidden) fillTo(skipBtn, t.duration > 0 ? (shown.position - t.start) / t.duration : 1);
  const u = S.upnext;
  if (u && !upnext.hidden) {
    const left = Math.max(0, (u.ends - Date.now()) / 1000);
    fillTo(upPlay, u.total > 0 ? 1 - left / u.total : 1);
    const n = Math.ceil(left);
    if (upWhen.dataset.n !== String(n)) {
      upWhen.dataset.n = String(n);
      upWhen.textContent = tr('upnextIn', { n });
    }
  }
}

/** Bildschirm "Naechste Folge": Inhalt, Lage des kleinen Bildes (im Abspann) bzw. Bild der Folge (am Ende), Knopf "Ausblenden" oder "Schliessen". */
function paintUpnext() {
  const u = S.upnext;
  const on = !!u && !closing;
  root.classList.toggle('upnext-on', on);
  if (!on) {
    upnext.hidden = true;
    return;
  }
  if (upnext.hidden) {
    closePopup(); // ein offenes Menue bliebe sonst ueber dem neuen Bildschirm stehen
    if (infoOpen) toggleInfo(false);
    upnext.hidden = false;
    upPlay.focus({ preventScroll: true });
  }
  upnext.classList.toggle('in-credits', !!u.inCredits);
  const r = u.inCredits ? u.rect : null;
  upHole.hidden = !r;
  if (r) Object.assign(upHole.style, { left: `${r.x}px`, top: `${r.y}px`, width: `${r.w}px`, height: `${r.h}px` });
  // Am Ende (kein laufendes Bild mehr): das Bild der naechsten Folge an derselben Stelle wie sonst das kleine Video
  const src = !u.inCredits && u.next?.imageTag ? `jellycloud://img/${u.next.id}/Primary?maxWidth=960&quality=85&tag=${encodeURIComponent(u.next.imageTag)}` : '';
  upThumb.hidden = !src;
  if (src && upThumb.dataset.src !== src) {
    upThumb.dataset.src = src;
    upThumb.src = src;
  }
  upKicker.textContent = tr('next');
  upPlay.querySelector('span:last-child').textContent = tr('upnextPlay');
  upLabel.textContent = u.next?.label ?? '';
  upTitle.textContent = u.next?.title ?? '';
  upText.textContent = u.next?.overview ?? '';
  upText.hidden = !u.next?.overview;
  upHide.querySelector('span').textContent = u.inCredits ? tr('upnextHide') : tr('close');
  upWhen.dataset.n = '';
  paintCountdowns();
}

function paintError() {
  const err = S.phase === 'error';
  errCard.hidden = !err;
  if (err) {
    errCard.replaceChildren(h('h3', null, tr('error')), h('p', null, S.error ?? ''), h('button', { class: 'chip', type: 'button', onclick: requestClose }, tr('close')));
    setUi(true);
  }
}

function paintInfo() {
  root.classList.toggle('info-open', infoOpen);
  infoPanel.hidden = !infoOpen;
  if (!infoOpen) return;
  const m = S.media ?? {};
  const st = S.stats ?? {};
  const v = S.video ?? {};
  // Eintrag [Name, Wert, nebensaechlich?]: Nebenzeilen entfallen zuerst, wenn der Platz knapp wird.
  const section = (title, rows) =>
    h(
      'section',
      null,
      h('h4', null, title),
      h(
        'dl',
        null,
        rows
          .filter(([, val]) => val !== undefined && val !== null && val !== '')
          .flatMap(([k, val, minor]) => [h('dt', { class: minor ? 'minor' : '' }, k), h('dd', { class: minor ? 'minor' : '' }, String(val))])
      )
    );
  const methodLabel = S.method === 'DirectPlay' ? tr('directPlay') : S.method === 'DirectStream' ? tr('directStream') : S.method ? tr('transcode') : '';
  const kbps = (b) => (b ? `${(b / 1e6).toFixed(1)} Mbit/s` : '');
  const hw = st['hwdec-current'];
  // Was mpv tatsaechlich an die Tonausgabe gibt: macht sichtbar, ob Surround, Stereo oder Bitstream ankommt
  const ao = S.audioOut;
  const outText = !ao ? '' : !ao.active ? tr('noAudioOut') : [ao.spdif ? tr('bitstream') : ao.layout ?? (ao.channels ? `${ao.channels} ch` : ''), ao.rate ? `${+(ao.rate / 1000).toFixed(1)} kHz` : ''].filter(Boolean).join(' · ');
  infoPanel.replaceChildren(
    h(
      'div',
      { class: 'icol' },
      section(tr('method'), [[tr('method'), methodLabel], [tr('serverLimit'), S.serverLimit ? tr('mbit', { n: S.serverLimit.mbps }) : ''], [tr('container'), m.container ?? st['file-format'], true]]),
      section(tr('video'), [
        [tr('codec'), [m.videoCodec, st['video-codec']].find(Boolean)],
        [tr('resolution'), v.w ? `${v.w}×${v.h}` : m.width ? `${m.width}×${m.height}` : ''],
        [tr('hdr'), m.hdr ?? (v.hdr ? 'SDR' : '')],
        [tr('output'), v.hdr],
        [tr('fps'), st['container-fps'] ? Number(st['container-fps']).toFixed(3).replace(/\.?0+$/, '') : m.fps, true],
        [tr('depth'), m.bitDepth ? `${m.bitDepth} bit` : '', true],
        [tr('bitrate'), kbps(st['video-bitrate']), true]
      ])
    ),
    h(
      'div',
      { class: 'icol' },
      section(tr('audioSec'), [
        [tr('codec'), m.audio?.name ?? st['audio-codec-name']],
        [tr('channels'), m.audio?.channels, true],
        [tr('output'), outText],
        [tr('device'), S.audioCfg?.device, true],
        [tr('bitrate'), kbps(st['audio-bitrate']), true]
      ]),
      section(tr('mpv'), [
        [tr('renderer'), st['current-vo']],
        [tr('hwdec'), hw && hw !== 'no' ? hw : hw === 'no' ? 'software' : ''],
        [tr('dropped'), `${st['frame-drop-count'] ?? 0} / ${st['decoder-frame-drop-count'] ?? 0}`],
        [tr('cache'), st['demuxer-cache-time'] ? `${Math.max(0, st['demuxer-cache-time'] - shown.position).toFixed(0)} s` : '', true],
        ['mpv', S.mpv?.version, true]
      ])
    )
  );
  fit(infoPanel, ['compact', 'minimal']);
}

/**
 * Passt ein Element ohne Scrollen in seinen verfuegbaren Platz ein: nacheinander werden die genannten
 * Verdichtungsstufen (CSS-Klassen) zugeschaltet, bis nichts mehr ueberlaeuft. Scrollen bleibt der letzte Notanker.
 */
function fit(el, levels) {
  el.classList.remove(...levels);
  for (const level of levels) {
    if (el.scrollHeight <= el.clientHeight + 1) return;
    el.classList.add(level);
  }
}

/**
 * Fasst direkte .opt-Kinder in Container, damit sie sich bei Bedarf auf zwei Spalten verteilen lassen: jede zusammenhaengende Folge fuer sich, so bleibt
 * ein Menue mit Abschnitten (Version, Qualitaet, Bildformat) in seiner Reihenfolge, jede Ueberschrift ueber ihren Zeilen.
 */
function groupOpts(container) {
  let wrap = null;
  for (const n of [...container.children]) {
    if (!n.classList.contains('opt')) {
      wrap = null;
      continue;
    }
    if (!wrap) {
      wrap = h('div', { class: 'opts' });
      n.before(wrap);
    }
    wrap.append(n);
  }
}

function toggleInfo(force) {
  infoOpen = force ?? !infoOpen;
  infoBtn.classList.toggle('on', infoOpen);
  // mpv liefert die Statistik-Werte (Bilder/s, Puffer ...) nur, solange die Info offen ist
  send({ type: 'stats', on: infoOpen });
  paintInfo();
}

// ---------- Popups ----------
function closePopup() {
  if (!popup) return;
  const { el, btn } = popup;
  popup = null;
  root.classList.remove('pop-open');
  btn?.classList.remove('on');
  el.classList.remove('open');
  setTimeout(() => el.remove(), 160);
  document.removeEventListener('pointerdown', onOutside, true);
}
function onOutside(e) {
  if (popup && !popup.el.contains(e.target) && !popup.btn?.contains(e.target)) closePopup();
}
function openPopup(kind, btn, el) {
  closePopup();
  root.append(el);
  for (const c of el.classList.contains('cols') ? el.querySelectorAll('.col') : [el]) groupOpts(c);
  const shelf = kind === 'episodes' || kind === 'parts';
  if (!shelf) fit(el, ['compact', 'dense', 'tight']); // die Folgenliste (und die der Teile) scrollt in sich, sie wird nicht verdichtet
  const r = btn.getBoundingClientRect();
  const w = el.offsetWidth;
  const left = Math.max(16, Math.min(r.left + r.width / 2 - w / 2, innerWidth - w - 16));
  el.style.left = `${left}px`;
  btn.classList.add('on');
  root.classList.add('pop-open');
  popup = { kind, el, btn };
  requestAnimationFrame(() => el.classList.add('open'));
  document.addEventListener('pointerdown', onOutside, true);
  if (shelf) epsScrollToCurrent();
  wake();
}
function togglePopup(kind, btn) {
  if (popup?.kind === kind) return closePopup();
  const builders = { tracks: buildTracksPopup, chapters: buildChaptersPopup, speed: buildSpeedPopup, quality: buildQualityPopup, episodes: buildEpisodesPopup, parts: buildPartsPopup };
  openPopup(kind, btn, builders[kind]());
}

const optRow = ({ label, sub, selected, right, onclick }) =>
  h('button', { class: `opt${selected ? ' sel' : ''}`, type: 'button', onclick }, h('span', { class: 'ck' }, selected ? icon('check', 16) : null), h('span', { class: 'tx' }, h('span', { class: 'lb' }, label), sub ? h('span', { class: 'sb' }, sub) : null), right ? h('span', { class: 'rt' }, right) : null);

function stepper(label, value, fmt, onMinus, onPlus) {
  const out = h('output', null, fmt(value));
  return h('div', { class: 'stepper' }, h('span', { class: 'lbl' }, label), h('div', { class: 'ctl' }, h('button', { type: 'button', onclick: () => out.textContent = fmt(onMinus()) }, '−'), out, h('button', { type: 'button', onclick: () => out.textContent = fmt(onPlus()) }, '+')));
}

const MANY_SUBS = 8; // ab mehr Untertitelspuren wird die Liste nach Sprache geordnet und gekuerzt

function buildTracksPopup() {
  const audio = S.tracks?.audio ?? [];
  const subs = S.tracks?.sub ?? [];
  const aCol = h('div', { class: 'col' }, h('h4', null, tr('audio')));
  if (!audio.length) aCol.append(h('div', { class: 'opt' }, h('span', { class: 'ck' }), h('span', { class: 'tx' }, h('span', { class: 'sb' }, tr('noTracks')))));
  for (const a of audio) {
    aCol.append(optRow({ label: a.label, sub: [a.codec?.toUpperCase(), a.channels ? `${a.channels}ch` : ''].filter(Boolean).join(' · '), selected: a.selected, onclick: () => { send({ type: 'audio', id: a.id }); closePopup(); showFlash(`${tr('audio')}: ${a.label}`); } }));
  }
  let ad = S.audioDelay ?? 0;
  aCol.append(stepper(tr('delay'), ad, (v) => `${v > 0 ? '+' : ''}${v.toFixed(1)} s`, () => (send({ type: 'audio-delay', value: (ad = +(ad - 0.1).toFixed(1)) }), ad), () => (send({ type: 'audio-delay', value: (ad = +(ad + 0.1).toFixed(1)) }), ad)));
  // Kanalmodus waehrend der Wiedergabe: ist nichts zu hoeren (Surround auf Stereo-Anlage), reicht ein Klick auf "Stereo"
  const modes = ['auto', 'stereo', '5.1', '7.1'];
  let cm = S.audioCfg?.mode ?? 'auto';
  const pickMode = (step) => (cm = modes[(modes.indexOf(cm) + step + modes.length) % modes.length], send({ type: 'channels', value: cm }), cm);
  aCol.append(stepper(tr('channels'), cm, (v) => (v === 'auto' ? tr('auto') : v === 'stereo' ? 'Stereo' : v), () => pickMode(-1), () => pickMode(1)));

  const sCol = h('div', { class: 'col' }, h('h4', null, tr('subs')));
  sCol.append(optRow({ label: tr('off'), selected: !subs.some((s) => s.selected), onclick: () => { send({ type: 'sub', id: null }); closePopup(); showFlash(`${tr('subs')}: ${tr('off')}`); } }));
  const pickSub = (s, label) => () => { send({ type: 'sub', id: s.id }); closePopup(); showFlash(`${tr('subs')}: ${label}`); };
  if (subs.length <= MANY_SUBS || !window.JCMedia) {
    for (const s of subs) {
      sCol.append(optRow({ label: s.label, sub: [s.forced ? tr('forced') : '', s.external ? tr('external') : '', s.codec?.toUpperCase()].filter(Boolean).join(' · '), selected: s.selected, onclick: pickSub(s, s.label) }));
    }
  } else {
    // Viele Spuren: nach Sprache geordnet, nur die bevorzugten Sprachen (und die gewaehlte Spur) gleich zu sehen, der Rest hinter "Weitere Sprachen"
    const Media = window.JCMedia;
    const kindOf = (s) => Media.subtitleKind({ IsForced: s.forced, DisplayTitle: s.label });
    const kindText = { full: '', forced: tr('forced'), sdh: 'SDH' };
    const selAudio = (S.tracks?.audio ?? []).find((a) => a.selected);
    const wanted = [S.ui?.subtitleLanguage && S.ui.subtitleLanguage !== 'server' ? S.ui.subtitleLanguage : null, lang, selAudio?.lang, 'en'].filter(Boolean);
    const groups = Media.groupByLanguage(subs, { preferred: wanted, keep: [subs.find((s) => s.selected)], lang: (s) => s.lang, kind: kindOf });
    const rowsOf = (group) => {
      const name = group.code === 'und' ? tr('unknownLang') : langName(group.code) || group.code;
      const kinds = group.tracks.map(kindOf);
      const seen = {};
      return group.tracks.map((s, i) => {
        const kind = kinds[i];
        seen[kind] = (seen[kind] ?? 0) + 1;
        const label = [`${name}${kinds.filter((k) => k === kind).length > 1 ? ` ${seen[kind]}` : ''}`, kindText[kind]].filter(Boolean).join(' · ');
        return optRow({ label, sub: [s.external ? tr('external') : '', s.codec?.toUpperCase()].filter(Boolean).join(' · '), selected: s.selected, onclick: pickSub(s, label) });
      });
    };
    for (const g of groups.shown) sCol.append(...rowsOf(g));
    if (groups.more.length) {
      const rest = [...groups.more].sort((a, b) => (a.code === 'und') - (b.code === 'und') || langName(a.code).localeCompare(langName(b.code), lang)); // ohne Sprachangabe zuletzt
      const more = h('div', { class: 'opts more', hidden: !!groups.shown.length });
      more.append(...rest.flatMap(rowsOf));
      const label = h('span', { class: 'lb' }, tr('moreLangs', { n: groups.more.length }));
      const toggle = h('button', { class: 'opt more-toggle', type: 'button', 'aria-expanded': String(!more.hidden) }, h('span', { class: 'ck' }, icon('chevron-down', 16)), h('span', { class: 'tx' }, label));
      toggle.onclick = () => {
        more.hidden = !more.hidden;
        toggle.setAttribute('aria-expanded', String(!more.hidden));
        toggle.classList.toggle('open', !more.hidden);
        label.textContent = more.hidden ? tr('moreLangs', { n: groups.more.length }) : tr('lessLangs');
        if (!more.hidden) more.scrollIntoView({ block: 'nearest' });
      };
      if (groups.shown.length) sCol.append(toggle, more);
      else sCol.append(more); // keine bevorzugte Sprache vorhanden: gleich alles zeigen
    }
  }
  let sd = S.subDelay ?? 0;
  let sc = S.subScale ?? 1;
  sCol.append(
    stepper(tr('delay'), sd, (v) => `${v > 0 ? '+' : ''}${v.toFixed(1)} s`, () => (send({ type: 'sub-delay', value: (sd = +(sd - 0.1).toFixed(1)) }), sd), () => (send({ type: 'sub-delay', value: (sd = +(sd + 0.1).toFixed(1)) }), sd)),
    stepper(tr('size'), sc, (v) => `${Math.round(v * 100)}%`, () => (send({ type: 'sub-scale', value: (sc = +Math.max(0.4, sc - 0.1).toFixed(2)) }), sc), () => (send({ type: 'sub-scale', value: (sc = +Math.min(3, sc + 0.1).toFixed(2)) }), sc))
  );
  return h('div', { class: 'pop cols' }, aCol, sCol);
}

function buildChaptersPopup() {
  const list = chaptersList();
  const el = h('div', { class: 'pop' }, h('h4', null, tr('chapters')));
  list.forEach((c, i) => {
    const next = list[i + 1];
    const active = shown.position >= c.time && (!next || shown.position < next.time);
    el.append(optRow({ label: c.title || tr('chapter', { n: i + 1 }), selected: active, right: clock(c.time), onclick: () => { send({ type: 'seek', to: c.time }); closePopup(); } }));
  });
  if (!list.length) el.append(h('div', { class: 'opt' }, h('span', { class: 'ck' }), h('span', { class: 'tx' }, h('span', { class: 'sb' }, tr('noTracks')))));
  return el;
}

// ---------- Folgen und Staffeln (wie bei Netflix) ----------
// Die Liste kommt fertig aus dem Hauptprozess (S.episodes, src/main/episode-list.js); ein Klick auf eine Folge schickt "play-episode", der Hauptprozess wechselt die Folge im laufenden Player.
let epsSeasonKey; // zuletzt gewaehlte Staffel; undefined = die der laufenden Folge (gilt nur fuer diese Folge, beim Folgenwechsel beginnt es wieder dort)

/** Staffeln der Serie in Anzeigereihenfolge: 1, 2, 3 ..., zuletzt die Specials (0) und Folgen ohne Staffel. */
function epsSeasons() {
  const map = new Map();
  for (const e of S.episodes ?? []) {
    const key = e.season ?? -1;
    if (!map.has(key)) map.set(key, { key, name: e.seasonName, items: [] });
    map.get(key).items.push(e);
  }
  const rank = (k) => (k > 0 ? k : 1e6 + (k === 0 ? 0 : 1));
  return [...map.values()].sort((a, b) => rank(a.key) - rank(b.key));
}

/** Name im Reiter: "Staffel 2" in der Sprache der Oberflaeche; ein eigener Name des Servers ("Buch Eins") bleibt, ein allgemeiner ("Season 2") wird uebersetzt. */
function seasonLabel(s) {
  if (s.key === 0) return tr('specials');
  if (s.key < 0) return tr('episodes');
  return s.name && !/^(season|staffel|saison|temporada|stagione)\s*\d+$/i.test(s.name.trim()) ? s.name : tr('season', { n: s.key });
}

function epsScrollToCurrent() {
  const list = popup?.el.querySelector('.eps-list');
  const cur = list?.querySelector('.ep-row.cur');
  if (list) list.scrollTop = cur ? Math.max(0, cur.offsetTop - 8) : 0;
}

function paintEpisodes() {
  const pending = episodesPending();
  epsBtn.hidden = !pending && (S.episodes?.length ?? 0) < 2;
  epsBtn.disabled = pending;
  if ((epsBtn.hidden || pending) && popup?.kind === 'episodes') closePopup();
}

/**
 * Eine Zeile der Listen "Folgen" und "Teile": Nummer, Bild mit Haken bzw. Fortschritt, Name, darunter "Laeuft" oder die Laufzeit. Ein Klick auf einen anderen
 * Eintrag schickt `command` mit seiner Kennung; der Hauptprozess wechselt im laufenden Player.
 */
function shelfRow(e, { name, image, fallback, command }) {
  const isCur = e.id === S.itemId;
  const th = h('div', { class: `ep-th${e.spoiler && !isCur ? ' spoiler' : ''}` });
  if (e.tag) th.append(h('img', { src: `jellycloud://img/${e.id}/${image}?maxWidth=320&quality=80&tag=${encodeURIComponent(e.tag)}`, alt: '', draggable: 'false' }));
  else th.append(icon(fallback, 22));
  if (e.played) th.append(h('span', { class: 'ep-done' }, icon('check', 12)));
  else if (e.runSec > 0 && e.posSec > 0) {
    const fill = h('i');
    fill.style.width = `${Math.min(99, (e.posSec / e.runSec) * 100)}%`;
    th.append(h('div', { class: 'ep-prog' }, fill));
  }
  return h(
    'button',
    { class: `ep-row${isCur ? ' cur' : ''}`, type: 'button', 'aria-current': isCur ? 'true' : null, onclick: () => (closePopup(), isCur ? null : send({ type: command, id: e.id })) },
    h('span', { class: 'ep-n' }, e.index != null ? String(e.index) : ''),
    th,
    h('span', { class: 'ep-tx' }, h('span', { class: 'ep-t' }, name), h('span', { class: 'ep-m' }, isCur ? tr('playingNow') : e.runSec ? formatSpan(e.runSec, lang) : ''))
  );
}

// ---------- Teile eines Films (Apple-App 112.35) ----------
// Die Liste kommt aus dem Hauptprozess (S.parts: Nummer, Hintergrundbild, Laufzeit, Stand); ein Klick startet den Teil am Anfang ("play-part"), die Teile danach
// folgen von selbst.
function paintParts() {
  partsBtn.hidden = (S.parts?.length ?? 0) < 2;
  if (partsBtn.hidden && popup?.kind === 'parts') closePopup();
}

function buildPartsPopup() {
  const list = h('div', { class: 'eps-list' }, ...(S.parts ?? []).map((p) => shelfRow(p, { name: tr('partN', { n: p.index }), image: 'Backdrop', fallback: 'film', command: 'play-part' })));
  return h('div', { class: 'pop eps' }, h('h4', null, S.pauseInfo?.title || tr('parts')), list);
}

function buildEpisodesPopup() {
  const seasons = epsSeasons();
  const current = (S.episodes ?? []).find((e) => e.id === S.itemId);
  let active = seasons.find((s) => s.key === epsSeasonKey) ?? seasons.find((s) => s.key === (current ? current.season ?? -1 : NaN)) ?? seasons[0];
  const el = h('div', { class: 'pop eps' }, h('h4', null, S.pauseInfo?.title || tr('episodes')));
  const tabs = h('div', { class: 'eps-tabs', role: 'tablist' });
  const list = h('div', { class: 'eps-list' });

  const row = (e) => shelfRow(e, { name: e.name || tr('episodeN', { n: e.index ?? '' }), image: 'Primary', fallback: 'tv', command: 'play-episode' });
  const paint = () => {
    for (const b of tabs.children) {
      const on = b.dataset.key === String(active.key);
      b.classList.toggle('on', on);
      b.setAttribute('aria-selected', String(on));
    }
    list.replaceChildren(...active.items.map(row));
  };
  if (seasons.length > 1) {
    const strip = tabRow(tabs, { back: tr('pageBack'), forward: tr('pageForward') }); // mehr Staffeln, als in das Fenster passen: Pfeile, und der gewaehlte Reiter steht immer im Bild
    for (const s of seasons) {
      tabs.append(
        h('button', { class: 'eps-tab', type: 'button', role: 'tab', 'data-key': String(s.key), onclick: () => ((active = s), (epsSeasonKey = s.key), paint(), strip.reveal(), epsScrollToCurrent()) }, seasonLabel(s))
      );
    }
    el.append(strip.el);
  }
  el.append(list);
  paint();
  return el;
}

function buildSpeedPopup() {
  const el = h('div', { class: 'pop' }, h('h4', null, tr('speed')));
  for (const v of [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2]) el.append(optRow({ label: `${v}×`, selected: Math.abs((S.speed ?? 1) - v) < 0.01, onclick: () => { send({ type: 'speed', value: v }); closePopup(); } }));
  return el;
}

/** Zahl in Mbit/s fuer die Anzeige (deutsch mit Komma). */
const fmtMbps = (n) => (lang === 'de' ? String(+(+n).toFixed(1)).replace('.', ',') : String(+(+n).toFixed(1)));

/**
 * Qualitaet = Obergrenze der Datenrate (Plan P21, wie das Qualitaetsmenue der Apple-App): "Automatisch" (im Heimnetz ohne Grenze, ueber das Internet genau
 * die Grenze des Servers: "bis 11 Mbit/s", Apple-App 122.1) und feste Stufen. Die Liste kommt fertig vom Hauptprozess (src/shared/bitrate.js
 * qualityChoices): hat der Server eine Grenze fuer das Internet, stehen unter "Automatisch" nur Stufen bis zu ihr.
 */
function buildQualityPopup() {
  const q = S.quality ?? { mbps: 0, choices: [] };
  const cur = q.mbps ?? 0;
  const el = h('div', { class: 'pop' });
  // Bei mehreren Fassungen zuerst "Version" (Apple-App 112.37: erster Abschnitt dieses Menues), dann die Qualitaet (nur wenn der Server umsetzen darf), dann
  // das Bildformat (wie das Menue "Qualitaet & Bildformat" der Apple-App)
  if (S.versions?.list?.length > 1) {
    el.append(h('h4', null, tr('version')));
    for (const v of S.versions.list) {
      const selected = v.id === S.versions.current;
      el.append(optRow({ label: v.name, sub: v.detail, selected, onclick: () => { closePopup(); if (!selected) { send({ type: 'version', id: v.id }); showFlash(`${tr('version')}: ${v.name}`); } } }));
    }
  }
  if (q.allowed !== false && q.choices?.length) {
    el.append(h('h4', null, tr('quality')));
    const label = (c) =>
      c.name === 'auto' ? tr('auto') : c.name === 'setting' ? tr('mbit', { n: fmtMbps(c.mbps) }) : c.name === '1080high' ? tr('q1080high') : c.name === '4k' ? '4K' : `${c.name}p`;
    const sub = (c) =>
      c.name === 'auto' ? (c.detailMbps ? tr('qualityUpTo', { n: fmtMbps(c.detailMbps) }) : '') : c.name === 'setting' ? tr('qSetting') : tr('mbit', { n: fmtMbps(c.detailMbps) });
    for (const c of q.choices) {
      const name = label(c);
      el.append(optRow({ label: name, sub: sub(c), selected: Math.abs(cur - c.mbps) < 0.01, onclick: () => { send({ type: 'quality', mbps: c.mbps }); closePopup(); showFlash(`${tr('quality')}: ${name}`); } }));
    }
  }
  el.append(h('h4', null, tr('aspect')));
  const choice = S.format?.choice ?? 'auto';
  for (const id of ['auto', 'fit', 'fill', 'stretch']) {
    const name = tr(id);
    // "Automatisch" sagt, was es gerade bedeutet (Einpassen oder Fuellen)
    const sub = id === 'auto' && choice === 'auto' && S.format?.shown ? tr(S.format.shown) : '';
    el.append(optRow({ label: name, sub, selected: choice === id, onclick: () => { send({ type: 'format', mode: id }); closePopup(); showFlash(`${tr('aspect')}: ${name}`); } }));
  }
  return el;
}

// ---------- Seekbar ----------
const seekPos = (e) => {
  const r = seek.getBoundingClientRect();
  return { frac: Math.min(1, Math.max(0, (e.clientX - r.left) / r.width)), x: Math.min(r.width, Math.max(0, e.clientX - r.left)), width: r.width };
};

function paintPreview(e) {
  const { frac, x, width } = seekPos(e);
  const d = S.duration || 0;
  const t = frac * d;
  const tp = S.trickplay;
  const half = (tp ? tp.width : 180) / 2;
  preview.style.left = `${Math.min(width - half, Math.max(half, x))}px`;
  pvTime.textContent = clock(t);
  const ch = chaptersList().filter((c) => c.time <= t).pop();
  pvChap.textContent = ch?.title ?? '';
  if (tp && tp.interval) {
    const per = tp.tileWidth * tp.tileHeight;
    const idx = Math.min(tp.count - 1, Math.floor((t * 1000) / tp.interval));
    const sheet = Math.floor(idx / per);
    const inSheet = idx % per;
    const col = inSheet % tp.tileWidth;
    const row = Math.floor(inSheet / tp.tileWidth);
    pvImg.style.width = `${tp.width}px`;
    pvImg.style.height = `${tp.height}px`;
    pvImg.style.backgroundImage = `url(jellycloud://trickplay/${tp.itemId}/${tp.sheetWidth}/${sheet}?ms=${encodeURIComponent(tp.mediaSourceId)})`;
    pvImg.style.backgroundSize = `${tp.width * tp.tileWidth}px ${tp.height * tp.tileHeight}px`;
    pvImg.style.backgroundPosition = `-${col * tp.width}px -${row * tp.height}px`;
    pvImg.hidden = false;
  } else {
    pvImg.hidden = true;
  }
  return t;
}

seek.addEventListener('pointermove', (e) => {
  const t = paintPreview(e);
  if (dragging) {
    shown = { position: t, at: performance.now() };
    knob.style.left = `${seekPos(e).frac * 100}%`;
    paintBar();
    paintTimes();
  }
});
seek.addEventListener('pointerdown', (e) => {
  dragging = true;
  seek.classList.add('drag');
  seek.setPointerCapture(e.pointerId);
  const t = paintPreview(e);
  shown = { position: t, at: performance.now() };
  paintBar();
  paintTimes();
  knob.style.left = `${seekPos(e).frac * 100}%`;
});
const endDrag = (e) => {
  if (!dragging) return;
  dragging = false;
  seek.classList.remove('drag');
  const { frac } = seekPos(e);
  const t = frac * (S.duration || 0);
  shown = { position: t, at: performance.now() };
  send({ type: 'seek', to: t });
};
seek.addEventListener('pointerup', endDrag);
seek.addEventListener('pointercancel', () => {
  dragging = false;
  seek.classList.remove('drag');
});
seek.addEventListener('keydown', (e) => {
  if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
    e.preventDefault();
    e.stopPropagation();
    send({ type: 'seek', by: e.key === 'ArrowLeft' ? -5 : 5 });
  }
});

// ---------- Maus auf dem Video ----------
let clickTimer = null;
root.addEventListener('click', (e) => {
  if (e.target !== root && !e.target.classList.contains('center')) return;
  if (popup) return closePopup();
  if (e.detail >= 2) {
    clearTimeout(clickTimer);
    send({ type: 'fullscreen' });
    return;
  }
  clearTimeout(clickTimer);
  clickTimer = setTimeout(() => {
    send({ type: 'pause' });
  }, 230);
});
root.addEventListener(
  'wheel',
  (e) => {
    if (popup && popup.el.contains(e.target)) return;
    e.preventDefault();
    const action = pb().wheelAction;
    if (action === 'none') return;
    if (action === 'seek') {
      const s = -Math.sign(e.deltaY) * pb().seekSmall;
      send({ type: 'seek', by: s });
      showFlash(`${s > 0 ? '+' : '−'}${Math.abs(s)} s`);
      return;
    }
    const v = Math.min(130, Math.max(0, Math.round((S.volume ?? 100) - Math.sign(e.deltaY) * 5)));
    send({ type: 'volume', value: v });
    showFlash(tr('volumeNow', { v }));
  },
  { passive: false }
);

// ---------- Tastatur ----------
window.addEventListener('keydown', (e) => {
  if (e.ctrlKey || e.metaKey || e.altKey) return;
  const k = e.key;
  const flashSeek = (s) => showFlash(`${s > 0 ? '+' : '−'}${Math.abs(s)} s`);
  const seekBy = (s) => {
    send({ type: 'seek', by: s });
    flashSeek(s);
  };
  // J und L sind die Sprungknoepfe auf der Tastatur: derselbe Sprung, der Knopf dreht mit
  const jumpKey = (dir) => {
    jump(dir);
    flashSeek(dir * pb().seekBig);
  };
  const vol = (d) => {
    const v = Math.min(130, Math.max(0, Math.round((S.volume ?? 100) + d)));
    send({ type: 'volume', value: v });
    showFlash(tr('volumeNow', { v }));
  };
  wake();
  switch (k) {
    case ' ':
    case 'k':
    case 'K':
      e.preventDefault();
      send({ type: 'pause' });
      doPulse(S.paused ? 'play' : 'pause');
      break;
    case 'ArrowLeft':
      e.preventDefault();
      seekBy(e.shiftKey ? -pb().seekBig * 3 : -pb().seekSmall);
      break;
    case 'ArrowRight':
      e.preventDefault();
      seekBy(e.shiftKey ? pb().seekBig * 3 : pb().seekSmall);
      break;
    case 'j':
    case 'J':
      jumpKey(-1);
      break;
    case 'l':
    case 'L':
      jumpKey(1);
      break;
    case 'ArrowUp':
      e.preventDefault();
      vol(5);
      break;
    case 'ArrowDown':
      e.preventDefault();
      vol(-5);
      break;
    case 'm':
    case 'M':
      send({ type: 'mute' });
      showFlash(S.mute ? tr('unmuted') : tr('muted'));
      break;
    case 'f':
    case 'F':
    case 'F11':
      e.preventDefault();
      send({ type: 'fullscreen' });
      break;
    case 'a':
    case 'A':
    case 's':
    case 'S':
      togglePopup('tracks', tracksBtn);
      break;
    case 'i':
    case 'I':
      toggleInfo();
      break;
    case 'n':
    case 'N':
      if (S.next) send({ type: 'next' });
      break;
    case 'e':
    case 'E':
      if (!epsBtn.hidden) {
        if (!epsBtn.disabled) togglePopup('episodes', epsBtn);
      } else if (!partsBtn.hidden) togglePopup('parts', partsBtn);
      break;
    case '[':
    case ']': {
      const v = Math.min(4, Math.max(0.25, +((S.speed ?? 1) + (k === ']' ? 0.25 : -0.25)).toFixed(2)));
      send({ type: 'speed', value: v });
      showFlash(tr('speedNow', { v }));
      break;
    }
    case 'Home':
      send({ type: 'seek', to: 0 });
      break;
    case 'End':
      if (S.duration) send({ type: 'seek', to: Math.max(0, S.duration - 5) });
      break;
    case 'Escape':
      e.preventDefault();
      if (popup) closePopup();
      else if (infoOpen) toggleInfo(false);
      else if (!upnext.hidden) send({ type: 'upnext-cancel' }); // wie "Ausblenden" bzw. "Schliessen" am Bildschirm "Naechste Folge"
      else if (document.fullscreenElement || S.fullscreen) send({ type: 'fullscreen', value: false });
      else requestClose();
      break;
    case 'Backspace':
    case 'BrowserBack':
      e.preventDefault();
      goBack();
      break;
    default:
      if (/^[0-9]$/.test(k) && S.duration) send({ type: 'seek', to: (S.duration * +k) / 10 });
  }
});

// Maus-Zurueck-Taste (Seitentaste) wie die Zurueck-Taste der Steuerung
window.addEventListener('mouseup', (e) => {
  if (e.button !== 3) return;
  e.preventDefault();
  goBack();
});

// ---------- Zustand empfangen ----------
function apply(patch) {
  const keys = Object.keys(patch);
  Object.assign(S, patch);
  if (keys.includes('notice') && S.notice?.kind) showFlash(tr(S.notice.kind), 4500);
  if (patch.ui) {
    lang = String(patch.ui.language ?? 'de').toLowerCase().startsWith('de') ? 'de' : 'en';
    document.documentElement.lang = lang;
    const a = patch.ui.appearance ?? {};
    if (a.accent) {
      // Gleiche Regeln wie die Oberflaeche (src/shared/accent.js); Text und Icons auf dem dunklen Video brauchen Kontrast >= 4,5:1
      const c = window.JCAccent.resolveAccent(a.accent, { bg: '#161820' });
      const style = document.documentElement.style;
      style.setProperty('--accent', `rgb(${c.accent.join(' ')})`);
      style.setProperty('--accent-rgb', c.tint.join(' '));
      style.setProperty('--accent-fg', `rgb(${c.fg.join(' ')})`);
      style.setProperty('--accent-ink', c.ink);
    }
    document.documentElement.dataset.blur = a.blur === false ? 'off' : 'on';
    paintSeekButtons();
  }
  if (keys.includes('position') && !dragging) shown = { position: patch.position, at: performance.now() };
  // Pausenbildschirm: die Wartezeit zaehlt ab dem Anhalten; das Logo wird schon geladen, damit es beim Einblenden da ist
  if (keys.includes('paused')) lastActivity = performance.now();
  if (keys.includes('pauseInfo')) {
    if (S.pauseInfo?.logo) Object.assign(new Image(), { src: S.pauseInfo.logo });
    if (pauseShown) paintPause();
  }
  if (keys.includes('itemId') && pauseShown) hidePause();
  if (keys.includes('itemId')) {
    if (S.itemId && bar.inert) {
      // Der erste Eintrag ist gemeldet: die Leiste hat ihre Form und darf einblenden
      root.classList.remove('pre');
      bar.inert = false;
    }
    epsSeasonKey = undefined; // die Folgenliste beginnt wieder bei der Staffel der laufenden Folge
    if (popup?.kind === 'episodes' || popup?.kind === 'parts') closePopup();
  }
  if (keys.includes('episodes')) paintEpisodes();
  if (keys.includes('parts')) paintParts();
  if (keys.includes('fullscreen')) {
    fsBtn.replaceChildren(icon(S.fullscreen ? 'fullscreen-exit' : 'fullscreen', 24));
    winctl.hidden = !!S.fullscreen; // im Vollbild gibt es keine Fensterknoepfe
  }
  if (keys.some((k) => ['title', 'subtitle', 'tags'].includes(k))) paintTitle();
  if (keys.includes('tags') && pauseShown) paintPause();
  if (keys.some((k) => ['paused', 'phase', 'buffering'].includes(k))) paintPlayState();
  if (keys.some((k) => ['volume', 'mute'].includes(k))) paintVolume();
  if (keys.includes('speed')) speedBtn.textContent = `${+(S.speed ?? 1).toFixed(2)}×`;
  if (keys.includes('quality')) qualityBtn.classList.toggle('lim', (S.quality?.mbps ?? 0) > 0); // Begrenzung aktiv: Symbol in Akzentfarbe
  if (keys.some((k) => ['segments', 'duration', 'chapters', 'jfChapters'].includes(k))) paintSegments();
  if (keys.includes('upnext')) paintUpnext();
  if (keys.some((k) => ['skip', 'next', 'upnext', 'episodes'].includes(k))) paintSkip();
  // "Rueckblick uebersprungen" (automatisch): kurze Meldung wie in der Apple-App
  if (keys.includes('skipNotice') && S.skipNotice?.type) showFlash(tr('skipped', { name: tr(`seg${S.skipNotice.type}`) }), 3000);
  if (keys.some((k) => ['phase', 'error'].includes(k))) paintError();
  if (infoOpen && keys.some((k) => ['stats', 'video', 'media', 'method', 'mpv', 'audioOut', 'audioCfg'].includes(k))) paintInfo();
  if (keys.includes('tracks') && popup?.kind === 'tracks') {
    const btn = popup.btn;
    closePopup();
    setTimeout(() => togglePopup('tracks', btn), 180);
  }
  if (keys.some((k) => ['phase'].includes(k)) && S.phase === 'playing') wake();
  paintTimes();
}

// Weiche Zeitanzeige zwischen den (seltenen) Positions-Updates. Gezeichnet wird nur, was gerade zu sehen ist:
// bei ausgeblendeter Leiste nur noch einmal pro Sekunde fuer "Intro ueberspringen" / "Naechste Folge".
function frame() {
  if (S.phase === 'playing' && !S.paused && !S.buffering && !dragging) {
    const dt = (performance.now() - shown.at) / 1000;
    const pos = Math.min(S.duration || Infinity, shown.position + dt * (S.speed ?? 1));
    shown = { position: pos, at: performance.now() };
  }
  if (uiVisible) paintBar();
  paintCountdowns();
  const sec = Math.floor(shown.position);
  if (frame.sec !== sec) {
    frame.sec = sec;
    if (uiVisible) paintTimes();
    paintSkip();
  }
  requestAnimationFrame(frame);
}

let resizeTimer = null;
window.addEventListener('resize', () => {
  clearTimeout(resizeTimer);
  resizeTimer = setTimeout(() => {
    if (infoOpen) paintInfo();
    if (popup) {
      fit(popup.el, ['compact', 'dense', 'tight']);
      const r = popup.btn.getBoundingClientRect();
      const w = popup.el.offsetWidth;
      popup.el.style.left = `${Math.max(16, Math.min(r.left + r.width / 2 - w / 2, innerWidth - w - 16))}px`;
    }
  }, 120);
});

window.player.onState(apply);
window.player.getState().then((s) => {
  if (s) apply(s);
  paintTitle();
  paintPlayState();
  paintVolume();
  paintTimes();
  wake();
});
requestAnimationFrame(frame);
