import { h, icon, replaceKeepingFocus } from '../renderer/js/dom.js';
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
    minimize: 'Minimieren', maximize: 'Maximieren', restore: 'Verkleinern', closeWindow: 'Fenster schließen',
    back: 'Zurück', pause: 'Pause', play: 'Abspielen', rew: '10 Sekunden zurück', fwd: '10 Sekunden vor', volume: 'Lautstärke', mute: 'Stumm schalten', unmute: 'Ton einschalten',
    tracks: 'Ton und Untertitel', audio: 'Ton', subs: 'Untertitel', off: 'Aus', speed: 'Tempo', aspect: 'Bildformat', chapters: 'Kapitel',
    info: 'Technik-Info', fullscreen: 'Vollbild', exitFullscreen: 'Vollbild verlassen', next: 'Nächste Folge', skipIntro: 'Intro überspringen', close: 'Schließen', loading: 'Wird geladen …',
    skipped: '{name} übersprungen', segIntro: 'Intro', segOutro: 'Abspann', segRecap: 'Rückblick', segPreview: 'Vorschau',
    upnextIn: 'Startet in {n} s', upnextPlay: 'Abspielen', upnextLoading: 'Lädt', upnextHide: 'Ausblenden', qualityFormat: 'Qualität & Bildformat',
    error: 'Wiedergabe nicht möglich', forced: 'Erzwungen', external: 'Extern', delay: 'Verzögerung', size: 'Größe', auto: 'Automatisch',
    percent: '{n} %', fit: 'Einpassen', fill: 'Füllen', stretch: 'Dehnen', directPlay: 'Direct Play', directStream: 'Direct Stream', transcode: 'Transcode', method: 'Methode', container: 'Container',
    video: 'Video', output: 'Ausgabe', codec: 'Codec', resolution: 'Auflösung', fps: 'Bilder/s', hdr: 'Dynamikbereich', depth: 'Farbtiefe',
    channels: 'Kanäle', hwdec: 'Hardware-Dekodierung', renderer: 'Renderer', dropped: 'Verworfene Bilder', bitrate: 'Bitrate', cache: 'Puffer', mpv: 'mpv',
    volumeNow: 'Lautstärke {v} %', muted: 'Stumm', unmuted: 'Ton an', speedNow: 'Tempo {v}×', chapter: 'Kapitel {n}', noTracks: 'Keine Spuren', remaining: 'Verbleibend',
    device: 'Gerät', noAudioOut: 'keine Tonausgabe', bitstream: 'Bitstream', audioFallback: 'Ton-Ausgabe zurückgesetzt auf Stereo', transcodeFallback: 'Direkt nicht abspielbar, der Server transcodiert',
    unplayable: 'Bild oder Ton lässt sich auf diesem Gerät nicht abspielen.', streamResume: 'Verbindung abgerissen, lädt an dieser Stelle neu', unchanged: 'Umschalten nicht möglich',
    loadingTranscode: 'Transcodierung wird vorbereitet …', quality: 'Qualität', mbit: '{n} Mbit/s', qualityUpTo: 'bis {n} Mbit/s',
    q1080high: '1080p hoch', qSetting: 'Einstellung',
    serverLimit: 'Grenze des Servers',
    moreLangs: 'Weitere Sprachen ({n})', lessLangs: 'Weniger Sprachen', unknownLang: 'Unbekannte Sprache',
    pauseTag: 'Pausiert', pauseResume: 'Weiter', pauseKey: 'Leertaste', pauseEnds: 'Endet um {t}', pauseLeft: 'noch {d}', pauseOf: '{a} von {b}', season: 'Staffel {n}', episodeN: 'Folge {n}',
    episodes: 'Folgen', specials: 'Specials', playingNow: 'Läuft', watched: 'Gesehen', watchedPercent: '{n} Prozent gesehen', parts: 'Teile', partN: 'Teil {n}', version: 'Version', pageBack: 'Zurück blättern', pageForward: 'Weiter blättern',
    cast: 'Auf ein Gerät übertragen', castOn: 'Überträgt auf {device}', castTo: 'Übertragen auf', castSearching: 'Geräte werden gesucht …', castNone: 'Kein Gerät gefunden', castNoneText: 'Schalte den Fernseher ein und prüfe, ob er im selben Netzwerk ist wie dieser PC.',
    castNoNetwork: 'Dieses Gerät ist mit keinem Netzwerk verbunden.', castAgain: 'Erneut suchen', castApp: '{app} läuft', castJoining: 'Wird verbunden …', castConsent: 'Bestätige die Verbindung auf dem Fernseher.', castDevice: 'Das Gerät', castStop: 'Übertragung beenden', castCut: 'Trennen', cancel: 'Abbrechen',
    castErr_unreachable: '{device} antwortet nicht.', castErr_untrusted: '{device} konnte sich nicht als Google-Cast-Gerät ausweisen.', castErr_clock: 'Prüfe Datum und Uhrzeit dieses PCs, dann verbinde noch einmal.', castErr_refused: '{device} hat die Verbindung abgelehnt.',
    castErr_launch: 'Die Jellyfin-App auf {device} ließ sich nicht starten.', castErr_lost: 'Die Verbindung zu {device} ist abgebrochen.', castErr_taken: 'Auf {device} läuft jetzt eine andere App.', castErr_server: '{device} erreicht deinen Jellyfin-Server nicht.', castErr_media: '{device} kann „{title}“ nicht abspielen.', castErr_load: 'Der Titel ließ sich nicht von deinem Jellyfin-Server laden.',
    castAsk_trust: 'Gerät nicht bestätigt', castAskText_trust: '{device} konnte sich nicht als Google-Cast-Gerät ausweisen. Beim Übertragen bekommt es Zugang zu deinem Jellyfin-Konto. Trotzdem verbinden?', castYes_trust: 'Verbinden',
    castAsk_plain: 'Keine sichere Verbindung', castAskText_plain: '{device} erreicht deinen Server nicht über die sichere Verbindung. Im Heimnetz geht es ohne Verschlüsselung; dein Zugang zu Jellyfin geht dann unverschlüsselt durch dieses Netz.', castYes_plain: 'Ohne Verschlüsselung übertragen',
    castAsk_replace: 'Wiedergabe ersetzen?', castAskText_replace: 'Auf {device} läuft „{title}“. Stattdessen „{next}“ abspielen?', castYes_replace: 'Ersetzen'
  },
  en: {
    minimize: 'Minimize', maximize: 'Maximize', restore: 'Restore', closeWindow: 'Close window',
    back: 'Back', pause: 'Pause', play: 'Play', rew: 'Back 10 seconds', fwd: 'Forward 10 seconds', volume: 'Volume', mute: 'Mute', unmute: 'Unmute',
    tracks: 'Audio and subtitles', audio: 'Audio', subs: 'Subtitles', off: 'Off', speed: 'Speed', aspect: 'Aspect ratio', chapters: 'Chapters',
    info: 'Technical info', fullscreen: 'Fullscreen', exitFullscreen: 'Exit fullscreen', next: 'Next episode', skipIntro: 'Skip intro', close: 'Close', loading: 'Loading…',
    skipped: '{name} skipped', segIntro: 'Intro', segOutro: 'Credits', segRecap: 'Recap', segPreview: 'Preview',
    upnextIn: 'Starts in {n} s', upnextPlay: 'Play', upnextLoading: 'Loading', upnextHide: 'Hide', qualityFormat: 'Quality & aspect ratio',
    error: 'Unable to play', forced: 'Forced', external: 'External', delay: 'Delay', size: 'Size', auto: 'Automatic',
    percent: '{n}%', fit: 'Fit', fill: 'Fill', stretch: 'Stretch', directPlay: 'Direct Play', directStream: 'Direct Stream', transcode: 'Transcode', method: 'Method', container: 'Container',
    video: 'Video', output: 'Output', codec: 'Codec', resolution: 'Resolution', fps: 'Frames/s', hdr: 'Dynamic range', depth: 'Bit depth',
    channels: 'Channels', hwdec: 'Hardware decoding', renderer: 'Renderer', dropped: 'Dropped frames', bitrate: 'Bitrate', cache: 'Buffer', mpv: 'mpv',
    volumeNow: 'Volume {v}%', muted: 'Muted', unmuted: 'Sound on', speedNow: 'Speed {v}×', chapter: 'Chapter {n}', noTracks: 'No tracks', remaining: 'Remaining',
    device: 'Device', noAudioOut: 'no audio output', bitstream: 'Bitstream', audioFallback: 'Audio output reset to stereo', transcodeFallback: 'Can’t play directly, the server is transcoding',
    unplayable: 'Video or audio can’t be played on this device.', streamResume: 'Connection lost, reloading at this position', unchanged: 'Couldn’t switch',
    loadingTranscode: 'Preparing transcode…', quality: 'Quality', mbit: '{n} Mbit/s', qualityUpTo: 'up to {n} Mbit/s',
    q1080high: '1080p high', qSetting: 'Setting',
    serverLimit: 'Server limit',
    moreLangs: 'More languages ({n})', lessLangs: 'Fewer languages', unknownLang: 'Unknown language',
    pauseTag: 'Paused', pauseResume: 'Resume', pauseKey: 'Space', pauseEnds: 'Ends at {t}', pauseLeft: '{d} left', pauseOf: '{a} of {b}', season: 'Season {n}', episodeN: 'Episode {n}',
    episodes: 'Episodes', specials: 'Specials', playingNow: 'Playing', watched: 'Watched', watchedPercent: '{n} percent watched', parts: 'Parts', partN: 'Part {n}', version: 'Version', pageBack: 'Scroll back', pageForward: 'Scroll forward',
    cast: 'Cast to a device', castOn: 'Casting to {device}', castTo: 'Cast to', castSearching: 'Looking for devices…', castNone: 'No devices found', castNoneText: 'Turn on your TV and make sure it’s on the same network as this PC.',
    castNoNetwork: 'This device isn’t connected to a network.', castAgain: 'Search again', castApp: 'Casting {app}', castJoining: 'Connecting…', castConsent: 'Allow the connection on your TV.', castDevice: 'The device', castStop: 'Stop casting', castCut: 'Disconnect', cancel: 'Cancel',
    castErr_unreachable: '{device} isn’t responding.', castErr_untrusted: '{device} couldn’t prove it’s a Google Cast device.', castErr_clock: 'Check this PC’s date and time, then connect again.', castErr_refused: '{device} declined the connection.',
    castErr_launch: 'Couldn’t start the Jellyfin app on {device}.', castErr_lost: 'Lost the connection to {device}.', castErr_taken: 'Another app is now using {device}.', castErr_server: '{device} can’t reach your Jellyfin server.', castErr_media: '{device} can’t play “{title}”.', castErr_load: 'Couldn’t load the title from your Jellyfin server.',
    castAsk_trust: 'Unverified device', castAskText_trust: '{device} couldn’t prove it’s a Google Cast device. Casting gives it access to your Jellyfin account. Connect anyway?', castYes_trust: 'Connect',
    castAsk_plain: 'No secure connection', castAskText_plain: '{device} can’t reach your server over the secure connection. It works on your home network without encryption; your Jellyfin sign-in then travels unencrypted on this network.', castYes_plain: 'Cast without encryption',
    castAsk_replace: 'Replace playback?', castAskText_replace: '“{title}” is playing on {device}. Play “{next}” instead?', castYes_replace: 'Replace'
  }
};
// Die Sprache steht in der Adresse des Fensters (src/main/player.js): so stimmen schon beim Aufbau alle Beschriftungen
const lang = String(new URLSearchParams(location.search).get('lang') ?? 'de').toLowerCase().startsWith('de') ? 'de' : 'en';
document.documentElement.lang = lang;
const tr = (k, vars) => {
  let s = TEXT[lang][k] ?? TEXT.en[k] ?? k;
  if (vars) for (const [a, b] of Object.entries(vars)) s = s.replace(`{${a}}`, b);
  return s;
};

/** Zahl in der Schreibweise der Oberflaeche ("1,5" oder "1.5") mit hoechstens `max` und mindestens `min` Nachkommastellen. */
const num = (v, max = 1, min = 0) => (+v).toLocaleString(lang, { maximumFractionDigits: max, minimumFractionDigits: min, useGrouping: false });

// ---------- Zustand ----------
const S = { phase: 'loading', position: 0, duration: 0, paused: false, buffering: false, volume: 100, mute: false, speed: 1, tracks: { audio: [], sub: [] }, chapters: [], jfChapters: [], segments: [], next: null, media: null, stats: {}, skip: null, upnext: null, format: null };
let shown = { position: 0, at: performance.now() };
let uiVisible = true;
let hideTimer = null;
let hoverBar = false;
let dragging = false;
let volumeDrag = false; // der Zeiger zieht am Lautstaerkeregler
let volumeTimer = null;
let infoOpen = false;
let popup = null;
let remainingMode = false;
let lastSentUi = null;

const send = (cmd) => window.player.send(cmd);
/** Eine Wahl aus einem Menue. Bestaetigt wird sie nur, wenn sie gilt: beim Wechsel des Titels gehoert die Version noch zum alten. */
async function pick(cmd, text) {
  closePopup();
  if (await window.player.pick(cmd)) showFlash(text);
}

// Die eigene Wahl (Pause, Lautstaerke, Ton, Tempo, Stelle) gilt sofort. Was der Hauptprozess kurz danach meldet, war womoeglich schon vorher unterwegs und
// naehme sie fuer einen Augenblick zurueck: der Regler spraenge, ein zweiter Tastendruck rechnete mit dem alten Wert. Es zaehlt erst nach HOLD_MS wieder, dann
// aber der wirkliche Stand.
const HOLD_MS = 500;
const held = new Map();
function choose(key, value, command) {
  send(command);
  clearTimeout(held.get(key));
  const release = async () => {
    held.delete(key);
    const now = await window.player.getState();
    if (now && key in now && now[key] !== S[key] && !held.has(key)) apply({ [key]: now[key] });
  };
  held.set(key, setTimeout(release, HOLD_MS));
  apply({ [key]: value });
}
function receive(patch) {
  apply(Object.fromEntries(Object.entries(patch).filter(([key]) => !held.has(key))));
}

const seekTo = (to) => choose('position', to, { type: 'seek', to });
const setSpeed = (value) => choose('speed', value, { type: 'speed', value });
function togglePause() {
  const value = !S.paused;
  choose('paused', value, { type: 'pause', value });
}
function setMute(value) {
  choose('mute', value, { type: 'mute', value });
}
function setVolume(to) {
  const value = Math.min(130, Math.max(0, Math.round(to)));
  if (S.mute && value > 0) setMute(false); // wer am Regler dreht, will etwas hoeren
  choose('volume', value, { type: 'volume', value });
}
const stepVolume = (by) => {
  showVolume();
  setVolume((S.volume ?? 100) + by);
  sayVolume(tr('volumeNow', { v: S.volume }));
};
function toggleMuteByKey() {
  showVolume();
  setMute(!S.mute);
  sayVolume(tr(S.mute ? 'muted' : 'unmuted'));
}
/** Zu sehen ist nur die Leiste, Bildschirmleser bekommen den Stand in Worten. */
const sayVolume = (text) => {
  volSaid.textContent = text;
};

// Lautstaerke mit Tasten und Mausrad (wie Apple Music und Apple TV, Apple 151.260): die Leiste am Lautsprecher klappt von selbst auf und zeigt den Stand, 3 s
// nach der letzten Aenderung klappt sie wieder zu. Ist die Bedienung ausgeblendet, erscheint nur sie an ihrem Platz (Klasse vol-only); blendet die Bedienung aus,
// waehrend sie noch steht, bleibt sie allein. Nicht beim Laden und nicht ueber "Naechste Folge".
const VOLUME_HOLD_MS = 3000;
function showVolume() {
  if (S.phase !== 'playing' || closing || bar.inert) return;
  clearTimeout(volumeTimer);
  root.classList.add('vol-shown');
  root.classList.toggle('vol-only', !uiVisible);
  volumeTimer = setTimeout(() => !volumeDrag && hideVolume(), VOLUME_HOLD_MS);
}
function hideVolume() {
  if (!root.classList.contains('vol-shown')) return;
  clearTimeout(volumeTimer);
  root.classList.remove('vol-shown');
  // Erst wenn die Leiste ausgeblendet ist, gehoeren die uebrigen Teile wieder dazu: sonst schienen sie beim Ausblenden kurz auf
  volumeTimer = setTimeout(() => root.classList.remove('vol-only'), 400);
}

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

const backBtn = h('button', { class: 'round', type: 'button', 'aria-label': tr('back'), onclick: requestClose }, icon('chevron-left', 22));
const t1 = h('div', { class: 't1' });
const t2 = h('div', { class: 't2' }, h('span', { class: 'txt' }), h('span', { class: 'badges' }));
const winBtn = (name, label, action, cls = '') => h('button', { class: `wbtn ${cls}`.trim(), type: 'button', title: label, 'aria-label': label, onclick: () => send({ type: 'window', action }) }, icon(name, 18));
const maxBtn = winBtn('win-max', tr('maximize'), 'maximize');
const winctl = h('div', { class: 'winctl' }, winBtn('win-min', tr('minimize'), 'minimize'), maxBtn, winBtn('win-close', tr('closeWindow'), 'close', 'close'));
/** Beschriftung eines Knopfs, der nur ein Symbol zeigt: Kurzhinweis und Name fuer die Bedienungshilfen. */
function relabel(btn, label) {
  btn.title = label;
  btn.setAttribute('aria-label', label);
}
const titles = h('div', { class: 'titles' }, t1, t2);
const top = h('div', { class: 'top' }, backBtn, titles, winctl);

// Fenster per Ziehen am Titelbereich verschieben, Doppelklick maximiert (das Overlay liegt ueber der System-Titelleiste). Wie dort bleibt der Fokus, wo er ist:
// nach einem Klick auf "Maximieren" drueckt die Eingabetaste weiter "Abspielen" am Bildschirm "Naechste Folge".
top.addEventListener('mousedown', (e) => e.preventDefault());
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
const flash = h('div', { class: 'flash', role: 'status' });
const center = h('div', { class: 'center' }, spinner, pulse, status);

// Ueber dem Bild nur "Intro ueberspringen" (Plan P22, E10, wie die Apple-App). Steht das Intro auf "Automatisch", fuellt sich der Knopf hinter dem Text von links
// nach rechts (`.cd > i`), dann springt der Player; Zeit und Dauer kommen vom Hauptprozess (S.skip.timer, Spielzeit: Pause haelt die Fuellung an).
const cdFill = () => h('span', { class: 'cd', 'aria-hidden': 'true' }, h('i'));
const skipBtn = h('button', { class: 'skip', type: 'button', hidden: true, onclick: () => send({ type: 'skip' }) }, cdFill(), icon('skip-next', 18), h('span', null, tr('skipIntro')));
const floaters = h('div', { class: 'floaters' }, skipBtn);

// Bildschirm "Naechste Folge" (Countdown): im Abspann laeuft das Bild links klein weiter (mpv zeichnet es dorthin, die Flaeche hier laesst genau
// diesen Ausschnitt frei: .upnext-hole), am Ende der Folge steht dort das Bild der naechsten Folge. "Abspielen" fuellt sich bis zum Start. Danach bleibt der
// Bildschirm bis zum ersten Bild der neuen Folge (S.upnext.loading, der Hauptprozess nimmt ihn weg), und der Knopf zeigt "Laedt": beide Gesichter liegen
// uebereinander (player.css), damit er gleich breit bleibt und "Schliessen" nicht rueckt.
const upHole = h('div', { class: 'upnext-hole', 'aria-hidden': 'true' });
const upThumb = h('img', { class: 'upnext-thumb', alt: '', draggable: 'false', hidden: true });
const upBlank = h('div', { class: 'upnext-thumb', 'aria-hidden': 'true', hidden: true }, icon('tv', 56));
const upKicker = h('div', { class: 'upnext-k' }, tr('next'));
const upLabel = h('div', { class: 'upnext-label' });
const upTitle = h('h2', { class: 'upnext-title' });
const upText = h('p', { class: 'upnext-text' });
const upPlay = h('button', { class: 'upnext-play counting', type: 'button', onclick: () => send({ type: 'next', id: S.next?.id }) }, cdFill(), h('span', { class: 'go' }, icon('play', 18), tr('upnextPlay')), h('span', { class: 'loads' }, h('span', { class: 'cast-wait' }), tr('upnextLoading')));
const upHide = h('button', { class: 'upnext-hide', type: 'button', onclick: () => (S.upnext?.inCredits ? send({ type: 'upnext-cancel' }) : requestClose()) }, h('span'));
const upWhen = h('div', { class: 'upnext-when' });
const upnext = h(
  'section',
  { class: 'upnext', hidden: true, 'aria-label': tr('next') },
  upHole,
  upThumb,
  upBlank,
  h('div', { class: 'upnext-body' }, upKicker, upLabel, upTitle, upText, h('div', { class: 'upnext-actions' }, upPlay, upHide), upWhen)
);

const tCur = h('div', { class: 'time' }, '0:00');
const tEnd = h('button', { class: 'time right', type: 'button', title: tr('remaining'), onclick: () => { remainingMode = !remainingMode; paintTimes(); } }, '0:00');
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
const playBtn = mkBtn('pause', tr('pause'), togglePause, 'big');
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
    relabel(btn, tr(key).replace('10', String(n)));
  }
}
const nextBtn = mkBtn('skip-next', tr('next'), () => send({ type: 'next', id: S.next?.id }));
nextBtn.hidden = true;
const volBtn = mkBtn('volume', tr('mute'), () => setMute(!S.mute));
const volInput = h('input', { type: 'range', min: 0, max: 130, step: 1, value: 100, 'aria-label': tr('volume'), oninput: () => setVolume(+volInput.value) });
const vol = h('div', { class: 'vol' }, volBtn, h('div', { class: 'vol-slider' }, volInput));
const volSaid = h('div', { class: 'sr-only', role: 'status' });
// Solange gezogen wird, folgt die Fuellung dem Zeiger und die Leiste bleibt stehen; die Frist beginnt mit dem Loslassen neu
volInput.addEventListener('pointerdown', () => (volumeDrag = true));
for (const type of ['pointerup', 'pointercancel', 'lostpointercapture']) {
  volInput.addEventListener(type, () => {
    if (!volumeDrag) return;
    volumeDrag = false;
    if (root.classList.contains('vol-shown')) showVolume();
  });
}
const tracksBtn = mkBtn('subtitles', tr('tracks'), (e) => togglePopup('tracks', e.currentTarget));
const chapBtn = mkBtn('list', tr('chapters'), (e) => togglePopup('chapters', e.currentTarget));
chapBtn.disabled = true;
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
const castBtn = mkBtn('gcast', tr('cast'), (e) => togglePopup('cast', e.currentTarget));
const fsBtn = mkBtn('fullscreen', tr('fullscreen'), () => send({ type: 'fullscreen' }));
// Zwei Glas-Kapseln statt loser Knoepfe (wie die Steuerelement-Gruppen in iOS 26)
const ctrls = h('div', { class: 'ctrls' }, h('div', { class: 'cluster transport' }, playBtn, rewBtn, fwdBtn, nextBtn, vol), h('div', { class: 'sp' }), h('div', { class: 'cluster' }, tracksBtn, qualityBtn, epsBtn, partsBtn, chapBtn, speedBtn, infoBtn, castBtn, fsBtn));
const bar = h('div', { class: 'bar' }, h('div', { class: 'seekrow' }, tCur, seek, tEnd), ctrls);
// Vor dem ersten Eintrag (Klasse pre): das Fenster steht schon, der Hauptprozess plant noch und hat Titel, Laufzeit und Knoepfe nicht gemeldet. Bis dahin
// stehen nur der Kopf mit "Zurueck" und der Ladekreis; die Leiste blendet erst ein, wenn sie ihre endgueltige Form hat, und nimmt vorher auch keinen Fokus
// an (Apple 147.20; bis 1.2.102 stand sie leer da und fuellte sich, die Knoepfe fuer Folgen kamen nach).
root.classList.add('pre');
/** Es gibt nichts zu bedienen: der erste Eintrag ist noch nicht da, es laeuft nichts mehr (Fehlerbild), oder "Naechste Folge" wartet auf das erste Bild. */
const locked = () => root.matches('.pre, .failed') || !!S.upnext?.loading;
/** Was nicht zu sehen ist, nimmt keinen Fokus an: die gesperrte Leiste und alles unter dem Bildschirm "Naechste Folge". Die Fensterknoepfe stehen auch dort. */
function paintInert() {
  bar.inert = locked() || !upnext.hidden;
  backBtn.inert = titles.inert = !upnext.hidden;
  if (bar.inert) hideVolume();
}
paintInert();

const infoPanel = h('aside', { class: 'info', hidden: true });
const errCard = h('div', { class: 'errcard', role: 'alertdialog', 'aria-labelledby': 'err-title', hidden: true });

// Pausenbildschirm (Logo, Beschreibung, "Endet um ..."): liegt ganz unten, die Bedienung kommt bei jeder Regung wieder darueber
const pauseCard = h('div', { class: 'pause-card' });
const pauseLayer = h('section', { class: 'pause', hidden: true, 'aria-hidden': 'true', 'aria-label': tr('pauseTag') }, pauseCard);

root.append(pauseLayer, top, center, flash, floaters, infoPanel, bar, upnext, errCard, volSaid);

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
  root.classList.toggle('vol-only', !on && root.classList.contains('vol-shown'));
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
const pauseEligible = () => !!S.paused && S.phase === 'playing' && !S.buffering && !closing && !popup && !infoOpen && !S.upnext && !dragging && !!S.pauseInfo && pauseCfg().on;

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
    img.addEventListener('load', fitPause, { once: true });
    img.addEventListener('error', () => (img.replaceWith(heading), fitPause()), { once: true });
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
  kids.push(h('div', { class: 'pause-actions' }, h('button', { class: 'pause-go', type: 'button', onclick: togglePause }, icon('play', 18), h('span', null, tr('pauseResume'))), h('span', { class: 'pause-hint' }, h('kbd', null, tr('pauseKey')))));
  kids.forEach((k, i) => k.style.setProperty('--i', String(i))); // gestaffeltes Einblenden
  pauseCard.replaceChildren(...kids);
  paintPauseTimes();
  fitPause();
}
/**
 * Hat nicht alles Platz (niedriges Fenster, langer Titel ohne Logo), wird der Bildschirm stufenweise enger, statt Zeilen anzuschneiden (player.css).
 * Gemessen wird die Lage des letzten Teils: scrollHeight (`fit`) zaehlte beim Einblenden den Versatz der Teile mit, und alles wuerde grundlos eng.
 */
function fitPause() {
  const levels = ['compact', 'minimal', 'tight'];
  const last = pauseCard.lastElementChild;
  pauseCard.classList.remove(...levels);
  for (const level of levels) {
    if (last.offsetTop + last.offsetHeight - pauseCard.offsetTop <= pauseCard.clientHeight + 1) return; // 1 px Rundung
    pauseCard.classList.add(level);
  }
}

function showPause() {
  pauseShown = true;
  clearTimeout(hidePause.t);
  pauseLayer.hidden = false;
  paintPause(); // erst jetzt: verborgen haette der Bildschirm keine Masse zum Einpassen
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
  const at = { 'aria-valuemin': 0, 'aria-valuemax': Math.round(S.duration || 0), 'aria-valuenow': Math.round(pos), 'aria-valuetext': tr('pauseOf', { a: tCur.textContent, b: clock(S.duration) }) };
  for (const [name, value] of Object.entries(at)) seek.setAttribute(name, value);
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
  relabel(playBtn, paused ? tr('play') : tr('pause'));
  const waits = S.phase === 'playing' && !!S.buffering; // auf das Bild nach einem Sprung oder auf Daten: nur der Kreisel, wie bei Apple
  root.classList.toggle('busy', closing || S.phase === 'loading' || waits);
  root.classList.toggle('waits', waits);
  status.textContent = !closing && S.phase === 'loading' ? tr(S.method === 'Transcode' ? 'loadingTranscode' : 'loading') : '';
  if (paused && S.phase === 'playing') wake();
}

function paintVolume() {
  const v = S.mute ? 0 : S.volume ?? 100;
  volBtn.replaceChildren(icon(v === 0 ? 'volume-mute' : v < 50 ? 'volume-low' : 'volume', 24));
  relabel(volBtn, tr(S.mute ? 'unmute' : 'mute'));
  level.to = v;
  // Gleiten sieht man nur an der Leiste, die eine Taste geholt hat; beim Ziehen und bei "Bewegung reduzieren" springt der Stand
  if (volumeDrag || reducedMotion() || !root.classList.contains('vol-shown')) {
    level.now = v;
    level.speed = 0;
    paintLevel();
  }
}

// Der Stand gleitet wie bei Apple Music: kritisch gedaempfte Feder ohne Ueberschwingen, Antwortzeit 0,29 s. Ein neuer Schritt uebernimmt Ort und Tempo.
const VOLUME_SPRING = (2 * Math.PI) / 0.29;
const level = { now: 100, speed: 0, to: 100, at: 0 };
function paintLevel() {
  volInput.value = level.now;
  volInput.style.setProperty('--fill', `${(level.now / 130) * 100}%`);
}
/** Ein Bild weiter (frame), nach der genauen Loesung der Feder: unabhaengig davon, wie lang das Bild dauerte. */
function glideVolume(at) {
  const t = Math.max(0, at - level.at) / 1000;
  level.at = at;
  if (level.now === level.to) return;
  const gap = level.now - level.to;
  const c = level.speed + VOLUME_SPRING * gap;
  const decay = Math.exp(-VOLUME_SPRING * t);
  level.now = level.to + (gap + c * t) * decay;
  level.speed = (level.speed - VOLUME_SPRING * c * t) * decay;
  if (Math.abs(level.now - level.to) < 0.2 && Math.abs(level.speed) < 2) {
    level.now = level.to;
    level.speed = 0;
  }
  paintLevel();
}

/** "Intro ueberspringen" und der Knopf "Naechste Folge" in der Leiste; die Regeln stehen im Hauptprozess (src/shared/player-rules.js). */
function paintSkip() {
  skipBtn.hidden = !(S.skip?.type === 'Intro') || !!S.upnext;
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

/**
 * Je Bild: Fuellung von "Intro ueberspringen" nach Spielzeit, Countdown "Naechste Folge" nach der Wanduhr. "Pause" haelt ihn am Ende der Folge auf (Apple 150.27):
 * Frist und Fuellung verschwinden, der Bildschirm bleibt. Das gilt mit der eigenen Pause sofort, und ebenso, solange die naechste Folge laedt (ends null).
 */
function paintCountdowns() {
  const t = S.skip?.timer;
  if (t && !skipBtn.hidden) fillTo(skipBtn, t.duration > 0 ? (shown.position - t.start) / t.duration : 1);
  const u = S.upnext;
  if (u && !upnext.hidden) {
    const stands = u.ends === null || (S.paused && !u.inCredits);
    upnext.classList.toggle('held', stands);
    if (stands) return;
    const left = Math.max(0, (u.ends - Date.now()) / 1000);
    fillTo(upPlay, u.total > 0 ? 1 - left / u.total : 1);
    const n = Math.ceil(left);
    if (upWhen.dataset.n !== String(n)) {
      upWhen.dataset.n = String(n);
      upWhen.textContent = tr('upnextIn', { n });
    }
  }
}

/** Bildschirm "Naechste Folge": Inhalt, Lage des kleinen Bildes (im Abspann) bzw. Bild der Folge (danach), "Abspielen" oder "Laedt", "Ausblenden" oder "Schliessen". */
function paintUpnext() {
  const u = S.upnext;
  const on = !!u && !closing;
  const opens = on && upnext.hidden;
  root.classList.toggle('upnext-on', on);
  upnext.hidden = !on;
  paintInert();
  if (!on) return paintCast();
  upPlay.disabled = !!u.loading; // vor dem Fokus: gesperrt naehme er ihn nicht an
  if (opens) {
    closePopup({ byUser: false }); // ein offenes Menue bliebe sonst ueber dem neuen Bildschirm stehen
    if (infoOpen) toggleInfo(false);
    upPlay.focus({ preventScroll: true });
  }
  upnext.classList.toggle('in-credits', !!u.inCredits);
  const r = u.inCredits ? u.rect : null;
  upHole.hidden = !r;
  if (r) Object.assign(upHole.style, { left: `${r.x}px`, top: `${r.y}px`, width: `${r.w}px`, height: `${r.h}px` });
  // Am Ende (kein laufendes Bild mehr): das Bild der naechsten Folge an derselben Stelle wie sonst das kleine Video. Geladen wird es schon im Abspann, damit es
  // dasteht, wenn der Ausschnitt schliesst
  const src = u.next?.imageTag ? `jellycloud://img/${u.next.id}/Primary?maxWidth=960&quality=85&tag=${encodeURIComponent(u.next.imageTag)}` : '';
  upThumb.hidden = !src || !!u.inCredits;
  upBlank.hidden = !!src || !!u.inCredits;
  if (src && upThumb.dataset.src !== src) {
    upThumb.dataset.src = src;
    upThumb.src = src;
  }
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
  root.classList.toggle('failed', err); // es laeuft nichts mehr: die Leiste verschwindet, "Zurueck" bleibt
  paintInert();
  if (!err) return;
  const close = h('button', { class: 'chip', type: 'button', onclick: requestClose }, tr('close'));
  errCard.replaceChildren(icon('warning', 34), h('h3', { id: 'err-title' }, tr('error')), h('p', null, S.error ?? ''), close);
  closePopup({ byUser: false });
  if (infoOpen) toggleInfo(false); // sie laege ueber der Karte, und ihr Knopf ist mit der Leiste verschwunden
  flash.classList.remove('show'); // ein Hinweis von eben gehoert nicht mehr dazu
  setUi(true);
  close.focus({ preventScroll: true });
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
  const rate = (b) => (b ? tr('mbit', { n: num(b / 1e6, 1, 1) }) : '');
  const fps = +(st['container-fps'] || m.fps);
  const hw = st['hwdec-current'];
  // Was mpv tatsaechlich an die Tonausgabe gibt: macht sichtbar, ob Surround, Stereo oder Bitstream ankommt
  const ao = S.audioOut;
  const outText = !ao ? '' : !ao.active ? tr('noAudioOut') : [ao.spdif ? tr('bitstream') : ao.layout ?? (ao.channels ? `${ao.channels} ch` : ''), ao.rate ? `${num(ao.rate / 1000)} kHz` : ''].filter(Boolean).join(' · ');
  infoPanel.replaceChildren(
    h(
      'div',
      { class: 'icol' },
      section(tr('method'), [[tr('method'), methodLabel], [tr('serverLimit'), S.serverLimit ? tr('mbit', { n: num(S.serverLimit.mbps) }) : ''], [tr('container'), m.container ?? st['file-format'], true]]),
      section(tr('video'), [
        [tr('codec'), [m.videoCodec, st['video-codec']].find(Boolean)],
        [tr('resolution'), v.w ? `${v.w}×${v.h}` : m.width ? `${m.width}×${m.height}` : ''],
        [tr('hdr'), m.hdr ?? (v.hdr ? 'SDR' : '')],
        [tr('output'), v.hdr],
        [tr('fps'), fps ? num(fps, 3) : '', true],
        [tr('depth'), m.bitDepth ? `${m.bitDepth} bit` : '', true],
        [tr('bitrate'), rate(st['video-bitrate']), true]
      ])
    ),
    h(
      'div',
      { class: 'icol' },
      section(tr('audio'), [
        [tr('codec'), m.audio?.name ?? st['audio-codec-name']],
        [tr('channels'), m.audio?.channels, true],
        [tr('output'), outText],
        [tr('device'), S.audioCfg?.device, true],
        [tr('bitrate'), rate(st['audio-bitrate']), true]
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
    if (el.scrollHeight <= el.clientHeight) return; // schon ein Pixel zu viel zeigt einen Rollbalken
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
const POPUPS = { tracks: buildTracksPopup, chapters: buildChaptersPopup, speed: buildSpeedPopup, quality: buildQualityPopup, episodes: buildEpisodesPopup, parts: buildPartsPopup, cast: buildCastPopup };
const isShelf = (kind) => kind === 'episodes' || kind === 'parts'; // Listen mit Bildern: sie scrollen in sich und werden nicht verdichtet

/** byUser: jemand hat es geschlossen (Klick daneben, Escape, Knopf); sonst raeumt es der Player weg, und eine offene Frage bleibt offen. */
function closePopup({ byUser = true } = {}) {
  if (!popup) return;
  const { kind, el, btn, from } = popup;
  popup = null;
  if (kind === 'cast') leaveCast(byUser);
  root.classList.remove('pop-open');
  btn.classList.remove('on');
  el.classList.remove('open');
  setTimeout(() => el.remove(), 160);
  // Der Fokus geht dorthin zurueck, wo er vor dem Oeffnen war; ohne Fokus davor nirgendwohin (die Leertaste gilt dann wieder der Pause)
  if (el.contains(document.activeElement)) from ? from.focus({ preventScroll: true }) : document.activeElement.blur();
}
/** Passt ein offenes Menue in seinen Platz ein und stellt es mittig ueber seinen Knopf. */
function placePopup() {
  const { kind, el, btn } = popup;
  for (const c of el.classList.contains('cols') ? el.querySelectorAll('.col') : [el]) groupOpts(c);
  if (!isShelf(kind)) fit(el, ['compact', 'dense', 'tight']);
  const r = btn.getBoundingClientRect();
  const w = el.offsetWidth;
  el.style.left = `${Math.max(16, Math.min(r.left + r.width / 2 - w / 2, innerWidth - w - 16))}px`;
}
function togglePopup(kind, btn, { focus = false } = {}) {
  if (popup?.kind === kind) return closePopup();
  closePopup();
  const el = POPUPS[kind]();
  root.append(el);
  popup = { kind, el, btn, from: document.activeElement === document.body ? null : document.activeElement };
  placePopup();
  btn.classList.add('on');
  root.classList.add('pop-open');
  requestAnimationFrame(() => el.classList.add('open'));
  if (isShelf(kind)) epsScrollToCurrent();
  else if (kind === 'chapters') chaptersScrollToCurrent();
  else if (kind === 'cast') searchCast();
  // Mit der Tastatur geoeffnet: gleich auf dem Gewaehlten, die Pfeile gehen dann durch die Zeilen (unten, Tastatur)
  if (focus) (el.querySelector('.opt.sel, .ep-row.cur') ?? el.querySelector('button'))?.focus({ preventScroll: true });
  wake();
}
/** Erneuert ein offenes Menue an Ort und Stelle (angehaengte Untertitel kommen nach und nach dazu): Stelle, Fokus und aufgeklappte Sprachen bleiben. */
function refreshPopup(kind) {
  if (popup?.kind !== kind) return;
  const { el } = popup;
  const scrollers = () => [el, ...el.querySelectorAll('.col')];
  const tops = scrollers().map((n) => n.scrollTop);
  const focused = el.contains(document.activeElement) ? document.activeElement.textContent : null;
  const expanded = !!el.querySelector('.more-toggle.open');
  el.replaceChildren(...POPUPS[kind]().childNodes);
  if (expanded) el.querySelector('.more-toggle')?.click();
  placePopup();
  scrollers().forEach((n, i) => (n.scrollTop = tops[i] ?? 0));
  if (focused !== null) [...el.querySelectorAll('button')].find((b) => b.textContent === focused)?.focus({ preventScroll: true });
}
// Ein Klick neben ein offenes Menue schliesst nur das Menue; auf dem Video haelt er nicht auch noch die Wiedergabe an
let closedMenu = false;
document.addEventListener(
  'pointerdown',
  (e) => {
    closedMenu = !!popup && !popup.el.contains(e.target) && !popup.btn.contains(e.target);
    if (closedMenu) closePopup();
  },
  true
);

/** Eine Zeile der Menues: der Haken steht an der gewaehlten. Fuer Bildschirmleser ist sie gedrueckt, bei Kapiteln (`state`) die aktuelle. */
const optRow = ({ label, sub, selected, right, state = 'aria-pressed', onclick }) =>
  h('button', { class: `opt${selected ? ' sel' : ''}`, type: 'button', [state]: String(!!selected), onclick }, h('span', { class: 'ck' }, selected ? icon('check', 16) : null), h('span', { class: 'tx' }, h('span', { class: 'lb' }, label), sub ? h('span', { class: 'sb' }, sub) : null), right ? h('span', { class: 'rt' }, right) : null);

function stepper(label, value, fmt, onMinus, onPlus) {
  const out = h('output', null, fmt(value));
  return h('div', { class: 'stepper' }, h('span', { class: 'lbl' }, label), h('div', { class: 'ctl' }, h('button', { type: 'button', onclick: () => out.textContent = fmt(onMinus()) }, '−'), out, h('button', { type: 'button', onclick: () => out.textContent = fmt(onPlus()) }, '+')));
}

const signedSeconds = (v) => `${v > 0 ? '+' : ''}${num(v, 1, 1)} s`;

const MANY_SUBS = 8; // ab mehr Untertitelspuren wird die Liste nach Sprache geordnet und gekuerzt

function buildTracksPopup() {
  const audio = S.tracks?.audio ?? [];
  const subs = S.tracks?.sub ?? [];
  const aCol = h('div', { class: 'col' }, h('h4', null, tr('audio')));
  if (!audio.length) aCol.append(h('div', { class: 'opt' }, h('span', { class: 'ck' }), h('span', { class: 'tx' }, h('span', { class: 'sb' }, tr('noTracks')))));
  for (const a of audio) {
    aCol.append(optRow({ label: a.label, sub: a.detail, selected: a.selected, onclick: () => pick({ type: 'audio', id: a.id }, `${tr('audio')}: ${a.label}`) }));
  }
  let ad = S.audioDelay ?? 0;
  aCol.append(stepper(tr('delay'), ad, signedSeconds, () => (send({ type: 'audio-delay', value: (ad = +(ad - 0.1).toFixed(1)) }), ad), () => (send({ type: 'audio-delay', value: (ad = +(ad + 0.1).toFixed(1)) }), ad)));
  // Kanalmodus waehrend der Wiedergabe: ist nichts zu hoeren (Surround auf Stereo-Anlage), reicht ein Klick auf "Stereo"
  const modes = ['auto', 'stereo', '5.1', '7.1'];
  let cm = S.audioCfg?.mode ?? 'auto';
  const pickMode = (step) => (cm = modes[(modes.indexOf(cm) + step + modes.length) % modes.length], send({ type: 'channels', value: cm }), cm);
  aCol.append(stepper(tr('channels'), cm, (v) => (v === 'auto' ? tr('auto') : v === 'stereo' ? 'Stereo' : v), () => pickMode(-1), () => pickMode(1)));

  const sCol = h('div', { class: 'col' }, h('h4', null, tr('subs')));
  sCol.append(optRow({ label: tr('off'), selected: !subs.some((s) => s.selected), onclick: () => pick({ type: 'sub', id: null }, `${tr('subs')}: ${tr('off')}`) }));
  const pickSub = (s, label) => () => pick({ type: 'sub', id: s.id }, `${tr('subs')}: ${label}`);
  if (subs.length <= MANY_SUBS || !window.JCMedia) {
    for (const s of subs) {
      sCol.append(optRow({ label: s.label, sub: s.detail, selected: s.selected, onclick: pickSub(s, s.label) }));
    }
  } else {
    // Viele Spuren: nach Sprache geordnet, nur die bevorzugten Sprachen (und die gewaehlte Spur) gleich zu sehen, der Rest hinter "Weitere Sprachen"
    const Media = window.JCMedia;
    const kindOf = (s) => s.kind;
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
        return optRow({ label, sub: [s.external ? tr('external') : '', s.codec].filter(Boolean).join(' · '), selected: s.selected, onclick: pickSub(s, label) });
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
    stepper(tr('delay'), sd, signedSeconds, () => (send({ type: 'sub-delay', value: (sd = +(sd - 0.1).toFixed(1)) }), sd), () => (send({ type: 'sub-delay', value: (sd = +(sd + 0.1).toFixed(1)) }), sd)),
    stepper(tr('size'), sc, (v) => tr('percent', { n: Math.round(v * 100) }), () => (send({ type: 'sub-scale', value: (sc = +Math.max(0.4, sc - 0.1).toFixed(2)) }), sc), () => (send({ type: 'sub-scale', value: (sc = +Math.min(3, sc + 0.1).toFixed(2)) }), sc))
  );
  return h('div', { class: 'pop cols' }, aCol, sCol);
}

function buildChaptersPopup() {
  const list = chaptersList();
  const el = h('div', { class: 'pop' }, h('h4', null, tr('chapters')));
  list.forEach((c, i) => {
    const next = list[i + 1];
    const active = shown.position >= c.time && (!next || shown.position < next.time);
    el.append(optRow({ label: c.title || tr('chapter', { n: i + 1 }), selected: active, right: clock(c.time), state: 'aria-current', onclick: () => { seekTo(c.time); closePopup(); } }));
  });
  return el;
}

/** Mehr Kapitel, als in das Menue passen: das laufende steht beim Oeffnen in der Mitte (wie die laufende Folge in "Folgen"). */
function chaptersScrollToCurrent() {
  const cur = popup?.el.querySelector('.opt.sel');
  if (cur) popup.el.scrollTop = cur.offsetTop - (popup.el.clientHeight - cur.offsetHeight) / 2;
}

// ---------- Uebertragen auf Chromecast ----------
// Dieselben Geraete, Fragen und Meldungen wie im Hauptfenster (src/renderer/js/google-cast.js, Plan-Chromecast.md 8); der Stand kommt als S.cast, Befehle gehen als
// { type: 'cast', cmd } hinaus. Der Film laeuft weiter, bis das Geraet verbunden ist, dann schliesst der Hauptprozess den Player.
const CAST_LATE_MS = 5000; // so lange heisst es "wird gesucht", dann steht da, woran es liegen kann
const castOrder = []; // Kennungen in der Folge, in der die Geraete kamen: ein neues kommt unten dazu, keine Zeile rueckt unter der Maus weg
let castLate = null; // Zeitgeber der Suche; false: die Frist ist um
let castLook = ''; // was das offene Menue gerade zeigt
let castError; // der zuletzt gemeldete Fehler (seq); undefined: noch kein Stand
let castAsked = null; // die zuletzt geoeffnete Frage (seq)
let castAnswered = null; // die zuletzt beantwortete: sie steht noch im Zustand, bis der Hauptprozess die Antwort hat
const cast = (cmd) => send({ type: 'cast', cmd });
const castName = (device) => (typeof device === 'string' ? device : device?.name) || tr('castDevice');
const castAsk = () => (S.cast?.ask && S.cast.ask.seq !== castAnswered ? S.cast.ask : null);

function searchCast() {
  clearTimeout(castLate);
  castLate = setTimeout(() => {
    castLate = false;
    paintCast();
  }, CAST_LATE_MS);
  cast({ type: 'search', on: true });
  paintCast();
}
/** Das Menue geht zu: nicht weiter suchen; hat es jemand geschlossen, gilt eine offene Frage als abgelehnt (wie "Abbrechen"), sonst oeffnet sie es gleich wieder. */
function leaveCast(byUser) {
  clearTimeout(castLate);
  cast({ type: 'search', on: false });
  if (byUser) return answerCast(false);
  castAsked = null;
  queueMicrotask(paintCast);
}
function answerCast(yes) {
  const ask = castAsk();
  if (!ask) return;
  castAnswered = ask.seq;
  cast({ type: 'answer', seq: ask.seq, yes });
  paintCast();
}

function castRow(d) {
  const joining = S.cast.phase === 'connecting' && S.cast.device?.id === d.id;
  const sub = joining ? tr(S.cast.waiting ? 'castConsent' : 'castJoining') : d.app ? tr('castApp', { app: d.app }) : d.model;
  const row = optRow({ label: d.name || tr('castDevice'), sub, onclick: () => joining || cast({ type: 'connect', id: d.id }) });
  row.querySelector('.ck').replaceChildren(joining ? h('span', { class: 'cast-wait' }) : icon('tv', 20));
  row.dataset.key = d.id;
  row.title = [d.name, sub].filter(Boolean).join('\n');
  row.removeAttribute('aria-pressed');
  return row;
}

function buildCastPopup() {
  const ask = castAsk();
  const button = (text, onclick, cls = '') => h('button', { class: `cast-btn${cls}`, type: 'button', onclick }, text);
  if (ask) {
    const names = { device: castName(ask.device), title: ask.title ?? '', next: ask.next ?? '' };
    return h('div', { class: 'pop cast' }, h('h4', null, tr(`castAsk_${ask.kind}`)), h('p', { class: 'cast-body', role: 'alert' }, tr(`castAskText_${ask.kind}`, names)),
      h('div', { class: 'cast-foot' }, button(tr('cancel'), () => answerCast(false)), button(tr(`castYes_${ask.kind}`), () => answerCast(true), ask.kind === 'replace' ? ' main' : '')));
  }
  const { phase = 'off', device, devices = [], noNetwork } = S.cast ?? {};
  const mine = S.cast?.mine && phase !== 'lost'; // solange die Verbindung weg ist, laesst sich dort nichts beenden
  const found = new Map(devices.map((d) => [d.id, d]));
  if (phase === 'connecting' && device && !found.has(device.id)) found.set(device.id, device); // verschwindet es beim Verbinden aus der Suche, bleibt seine Zeile
  for (const id of found.keys()) if (!castOrder.includes(id)) castOrder.push(id);
  const rows = castOrder.filter((id) => found.has(id)).map((id) => castRow(found.get(id)));
  const vain = noNetwork || castLate === false;
  const body = rows.length ? h('div', { class: 'cast-list' }, rows) : h('p', { class: 'cast-body', role: 'status' }, h('b', null, tr(vain ? 'castNone' : 'castSearching')), vain ? tr(noNetwork ? 'castNoNetwork' : 'castNoneText') : '');
  const foot = phase === 'connecting' ? button(tr('cancel'), () => cast({ type: 'cancel' }))
    : phase !== 'off' ? button(tr(mine ? 'castStop' : 'castCut'), () => cast({ type: mine ? 'stop' : 'disconnect' }))
    : !rows.length && vain ? button(tr('castAgain'), searchCast) : '';
  return h('div', { class: 'pop cast' }, h('h4', null, tr('castTo')), body, h('div', { class: 'cast-foot' }, foot));
}

function paintCast() {
  const c = S.cast ?? {};
  const on = !['off', 'connecting', undefined].includes(c.phase);
  const symbol = on ? 'gcast-on' : 'gcast';
  if (castBtn.dataset.icon !== symbol) castBtn.replaceChildren(icon(symbol, 24));
  castBtn.dataset.icon = symbol;
  castBtn.classList.toggle('gcast-waves', c.phase === 'connecting' || c.phase === 'lost');
  relabel(castBtn, on ? tr('castOn', { device: castName(c.device) }) : tr('cast'));
  // Eine Frage oeffnet das Menue selbst, einmal; laege "Naechste Folge" oder die Fehlerkarte darueber, danach
  const ask = castAsk();
  if (ask && ask.seq !== castAsked && !S.upnext && S.phase !== 'error') {
    castAsked = ask.seq;
    if (popup?.kind !== 'cast') return togglePopup('cast', castBtn);
  }
  // Nur neu bauen, was sich sichtbar aendert: ein Klick, waehrend sich die Zeile unter ihm erneuert, ginge verloren
  const look = JSON.stringify([c.phase, c.device?.id, c.waiting, c.mine, c.noNetwork, c.devices, ask?.seq, castLate === false]);
  if (popup?.kind === 'cast' && look !== castLook) replaceKeepingFocus(popup.el, ...buildCastPopup().childNodes);
  castLook = look;
}
/** Neues je einmal: ein Fehler als kurze Meldung (was schon vor diesem Player da war, hat das Hauptfenster gemeldet). */
function tellCast() {
  const error = S.cast?.error;
  const seq = error?.seq ?? null;
  if (castError !== undefined && error && seq !== castError) showFlash(tr(`castErr_${error.code}`, { device: castName(error.device), title: error.title ?? '' }), 4500);
  castError = seq;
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
  if (list) list.scrollTop = cur ? Math.max(0, cur.offsetTop - 28) : 0; // unter dem Rand, der oben auslaeuft (player.css)
}

function paintEpisodes() {
  const pending = episodesPending();
  epsBtn.hidden = !pending && (S.episodes?.length ?? 0) < 2;
  epsBtn.disabled = pending;
  if ((epsBtn.hidden || pending) && popup?.kind === 'episodes') closePopup();
}

/**
 * Eine Zeile der Listen "Folgen" und "Teile": Nummer, Bild mit Haken bzw. Fortschritt, Name, darunter "Laeuft" oder die Laufzeit. Ein Klick auf einen anderen
 * Eintrag schickt `command` mit seiner Kennung; der Hauptprozess wechselt im laufenden Player. Haken und Balken sind nur gezeichnet: die Beschriftung nennt sie
 * in Worten (`spoken`: der Name mit seiner Nummer). current: die Kennung des laufenden Eintrags in dieser Liste.
 */
function shelfRow(e, { current, name, spoken = name, image, fallback, command }) {
  const isCur = e.id === current;
  const meta = isCur ? tr('playingNow') : e.runSec ? formatSpan(e.runSec, lang) : '';
  const percent = !e.played && e.runSec > 0 && e.posSec > 0 ? Math.min(99, (e.posSec / e.runSec) * 100) : null;
  const seen = e.played ? tr('watched') : percent !== null ? tr('watchedPercent', { n: window.JCCardCorner.spokenPercent(percent) }) : '';
  const th = h('div', { class: `ep-th${e.spoiler && !isCur ? ' spoiler' : ''}` });
  if (e.tag) th.append(h('img', { src: `jellycloud://img/${e.id}/${image}?maxWidth=320&quality=80&tag=${encodeURIComponent(e.tag)}`, alt: '', draggable: 'false' }));
  else th.append(icon(fallback, 22));
  if (e.played) th.append(h('span', { class: 'ep-done' }, icon('check', 12)));
  else if (percent !== null) {
    const fill = h('i');
    fill.style.width = `${percent}%`;
    th.append(h('div', { class: 'ep-prog' }, fill));
  }
  return h(
    'button',
    { class: `ep-row${isCur ? ' cur' : ''}`, type: 'button', 'aria-current': isCur ? 'true' : null, 'aria-label': [spoken, meta, seen].filter(Boolean).join(', '), onclick: () => (closePopup(), isCur ? null : send({ type: command, id: e.id })) },
    h('span', { class: 'ep-n' }, e.index != null ? String(e.index) : ''),
    th,
    h('span', { class: 'ep-tx' }, h('span', { class: 'ep-t' }, name), h('span', { class: 'ep-m' }, meta))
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
  const list = h('div', { class: 'eps-list' }, ...(S.parts ?? []).map((p) => shelfRow(p, { current: S.itemId, name: tr('partN', { n: p.index }), image: 'Backdrop', fallback: 'film', command: 'play-part' })));
  return h('div', { class: 'pop eps' }, h('h4', null, S.pauseInfo?.title || tr('parts')), list);
}

function buildEpisodesPopup() {
  const seasons = epsSeasons();
  const current = (S.episodes ?? []).find((e) => e.id === S.episodeId);
  let active = seasons.find((s) => s.key === epsSeasonKey) ?? seasons.find((s) => s.key === (current ? current.season ?? -1 : NaN)) ?? seasons[0];
  const el = h('div', { class: 'pop eps' }, h('h4', null, S.pauseInfo?.title || tr('episodes')));
  const tabs = h('div', { class: 'eps-tabs', role: 'tablist' });
  const list = h('div', { class: 'eps-list' });

  const row = (e) => shelfRow(e, { current: S.episodeId, name: e.name || tr('episodeN', { n: e.index ?? '' }), spoken: e.name && e.index != null ? `${e.index} ${e.name}` : undefined, image: 'Primary', fallback: 'tv', command: 'play-episode' });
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
  for (const v of [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2]) el.append(optRow({ label: `${num(v, 2)}×`, selected: Math.abs((S.speed ?? 1) - v) < 0.01, onclick: () => { setSpeed(v); closePopup(); } }));
  return el;
}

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
      el.append(optRow({ label: v.name, sub: v.detail, selected: v.id === S.versions.current, onclick: () => pick({ type: 'version', id: v.id }, `${tr('version')}: ${v.name}`) }));
    }
  }
  if (q.allowed !== false && q.choices?.length) {
    el.append(h('h4', null, tr('quality')));
    const label = (c) =>
      c.name === 'auto' ? tr('auto') : c.name === 'setting' ? tr('mbit', { n: num(c.mbps) }) : c.name === '1080high' ? tr('q1080high') : c.name === '4k' ? '4K' : `${c.name}p`;
    const sub = (c) =>
      c.name === 'auto' ? (c.detailMbps ? tr('qualityUpTo', { n: num(c.detailMbps) }) : '') : c.name === 'setting' ? tr('qSetting') : tr('mbit', { n: num(c.detailMbps) });
    for (const c of q.choices) {
      const name = label(c);
      el.append(optRow({ label: name, sub: sub(c), selected: Math.abs(cur - c.mbps) < 0.01, onclick: () => pick({ type: 'quality', mbps: c.mbps }, `${tr('quality')}: ${name}`) }));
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
  preview.hidden = !d;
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
  if (!S.duration) return; // beim Laden ist die Laenge noch unbekannt: ein Klick meint dann keine Stelle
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
  seekTo(seekPos(e).frac * (S.duration || 0));
};
seek.addEventListener('pointerup', endDrag);
seek.addEventListener('pointercancel', () => {
  dragging = false;
  seek.classList.remove('drag');
});

// ---------- Maus auf dem Video ----------
// Ein Klick haelt an oder spielt weiter, ein Doppelklick schaltet das Vollbild. Zwischen seinen beiden Klicks darf mehr Zeit liegen als die kurze Wartezeit des
// ersten: hat der schon gewirkt, nimmt der zweite es zurueck.
let clickTimer = null;
let clickToggled = false;
root.addEventListener('click', (e) => {
  if (closedMenu || (e.target !== root && !e.target.classList.contains('center'))) return;
  clearTimeout(clickTimer);
  if (e.detail > 0 && e.detail % 2 === 0) {
    if (clickToggled) togglePause();
    clickToggled = false;
    send({ type: 'fullscreen' });
    return;
  }
  clickToggled = false;
  if (locked()) return; // es gibt nichts anzuhalten
  clickTimer = setTimeout(() => {
    clickToggled = true;
    togglePause();
  }, 230);
});

/** Schritte des Mausrads: -1, 0 oder 1. Ein Rad meldet grosse Betraege, ein Touchpad viele kleine; die summieren sich erst zu einem Schritt. */
const WHEEL_STEP = 50;
let wheelSum = 0;
let wheelAt = 0;
function wheelStep(e) {
  const now = performance.now();
  if (now - wheelAt > 250 || e.deltaY * wheelSum < 0) wheelSum = 0;
  wheelAt = now;
  wheelSum += e.deltaY;
  if (Math.abs(wheelSum) < WHEEL_STEP) return 0;
  const step = -Math.sign(wheelSum);
  wheelSum = 0;
  return step;
}
root.addEventListener(
  'wheel',
  (e) => {
    if (popup && popup.el.contains(e.target)) return;
    e.preventDefault();
    const action = pb().wheelAction;
    if (action === 'none' || locked() || e.ctrlKey) return; // mit Strg: Zoomgeste des Touchpads
    const step = wheelStep(e);
    if (!step) return;
    if (action === 'seek') seekStep(step * pb().seekSmall);
    else stepVolume(step * 5);
  },
  { passive: false }
);

// ---------- Tastatur ----------
const flashSeek = (s) => showFlash(`${s > 0 ? '+' : '−'}${Math.abs(s)} s`);
function seekStep(s) {
  send({ type: 'seek', by: s });
  flashSeek(s);
}
// J und L sind die Sprungknoepfe auf der Tastatur: derselbe Sprung, der Knopf dreht mit
function jumpKey(dir) {
  jump(dir);
  flashSeek(dir * pb().seekBig);
}
/** Pfeil hoch/runter in einem offenen Menue, in dem der Fokus steht: zur vorigen oder naechsten Zeile. */
function moveInPopup(e) {
  if ((e.key !== 'ArrowUp' && e.key !== 'ArrowDown') || !popup?.el.contains(document.activeElement)) return false;
  const rows = [...popup.el.querySelectorAll('button')].filter((b) => b.offsetParent && !b.disabled);
  const at = rows.indexOf(document.activeElement) + (e.key === 'ArrowUp' ? -1 : 1);
  e.preventDefault();
  rows[Math.min(rows.length - 1, Math.max(0, at))]?.focus();
  return true;
}
window.addEventListener('keydown', (e) => {
  if (e.ctrlKey || e.metaKey || e.altKey) return;
  const k = e.key;
  // Lauter, leiser und stumm holen nur die Lautstaerkeleiste, nicht die Bedienung; bei einem offenen Menue sind die Pfeile dessen Tasten
  if (popup || !/^(ArrowUp|ArrowDown|m|M)$/.test(k)) wake();
  if (moveInPopup(e)) return;
  // Mit der Tastatur auf einem Knopf: die Leertaste drueckt ihn. "Abspielen" am Bildschirm "Naechste Folge" bekommt den Fokus von selbst: dort haelt sie an und
  // spielt weiter wie sonst (bis 1.2.129 begann sie die naechste Folge), die Eingabetaste drueckt den Knopf
  if (k === ' ' && !e.repeat && document.activeElement !== upPlay && document.activeElement?.matches('button:focus-visible')) return;
  // Eine gehaltene Taste wiederholt nur, was in Schritten geht (Sprung, Lautstaerke, Tempo), und schaltet nichts hin und her
  if (e.repeat && !/^(Arrow\w+|Tab|[jl[\]])$/i.test(k)) return e.preventDefault();
  // Ist die Leiste gesperrt, sind es ihre Tasten auch: bis 1.2.127 legte "I" die Info ueber die Fehlerkarte, "A" oeffnete ein Menue ohne Wirkung. Es bleiben
  // das Vollbild und die Wege hinaus. Unter dem Bildschirm "Naechste Folge" laegen Menues und Info unsichtbar; wartet er auf das erste Bild, ist alles gesperrt: ein
  // Sprung verschoebe sonst schon den Anfang der neuen Folge.
  if (locked() && !/^(f|Escape|Backspace|BrowserBack)$/i.test(k)) return;
  if (!upnext.hidden && /^[asie]$/i.test(k)) return;
  switch (k) {
    case ' ':
    case 'k':
    case 'K':
      e.preventDefault();
      togglePause();
      doPulse(S.paused ? 'pause' : 'play');
      break;
    case 'ArrowLeft':
      e.preventDefault();
      seekStep(e.shiftKey ? -pb().seekBig * 3 : -pb().seekSmall);
      break;
    case 'ArrowRight':
      e.preventDefault();
      seekStep(e.shiftKey ? pb().seekBig * 3 : pb().seekSmall);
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
      stepVolume(5);
      break;
    case 'ArrowDown':
      e.preventDefault();
      stepVolume(-5);
      break;
    case 'm':
    case 'M':
      toggleMuteByKey();
      break;
    case 'f':
    case 'F': // F11 nimmt der Hauptprozess entgegen
      send({ type: 'fullscreen' });
      break;
    case 'a':
    case 'A':
    case 's':
    case 'S':
      togglePopup('tracks', tracksBtn, { focus: true });
      break;
    case 'i':
    case 'I':
      toggleInfo();
      break;
    case 'n':
    case 'N':
      if (S.next) send({ type: 'next', id: S.next.id });
      break;
    case 'e':
    case 'E':
      if (!epsBtn.hidden) {
        if (!epsBtn.disabled) togglePopup('episodes', epsBtn, { focus: true });
      } else if (!partsBtn.hidden) togglePopup('parts', partsBtn, { focus: true });
      break;
    case '[':
    case ']': {
      const v = Math.min(4, Math.max(0.25, +((S.speed ?? 1) + (k === ']' ? 0.25 : -0.25)).toFixed(2)));
      setSpeed(v);
      showFlash(tr('speedNow', { v: num(v, 2) }));
      break;
    }
    case 'Home':
      seekTo(0);
      break;
    case 'End':
      if (S.duration) seekTo(Math.max(0, S.duration - 5));
      break;
    case 'Escape':
      e.preventDefault();
      if (popup) closePopup();
      else if (infoOpen) toggleInfo(false);
      else if (!upnext.hidden) upHide.click(); // "Ausblenden" bzw. "Schliessen" am Bildschirm "Naechste Folge", auch im Vollbild
      else if (document.fullscreenElement || S.fullscreen) send({ type: 'fullscreen', value: false });
      else requestClose();
      break;
    case 'Backspace':
    case 'BrowserBack':
      e.preventDefault();
      goBack();
      break;
    default:
      if (/^[0-9]$/.test(k) && S.duration) seekTo((S.duration * +k) / 10);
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
  if (keys.includes('notice') && S.notice?.kind) showFlash([tr(S.notice.kind), S.notice.detail].filter(Boolean).join(': '), 4500);
  if (patch.ui) {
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
    if (S.itemId) {
      // Der erste Eintrag ist gemeldet: die Leiste hat ihre Form und darf einblenden
      root.classList.remove('pre');
      paintInert();
    }
    epsSeasonKey = undefined; // die Folgenliste beginnt wieder bei der Staffel der laufenden Folge
    closePopup({ byUser: false });
  }
  if (keys.includes('episodes')) paintEpisodes();
  if (keys.includes('parts')) paintParts();
  if (keys.includes('cast')) {
    paintCast();
    tellCast();
  }
  if (keys.includes('fullscreen')) {
    fsBtn.replaceChildren(icon(S.fullscreen ? 'fullscreen-exit' : 'fullscreen', 24));
    relabel(fsBtn, tr(S.fullscreen ? 'exitFullscreen' : 'fullscreen'));
    winctl.hidden = !!S.fullscreen; // im Vollbild gibt es keine Fensterknoepfe
  }
  if (keys.includes('maximized')) {
    maxBtn.replaceChildren(icon(S.maximized ? 'win-restore' : 'win-max', 18));
    relabel(maxBtn, tr(S.maximized ? 'restore' : 'maximize'));
  }
  // Ohne Kapitel bleibt der Knopf an seinem Platz: Kapitel aus der Datei kennt erst mpv, da ist die Leiste schon zu sehen
  if (keys.some((k) => ['chapters', 'jfChapters'].includes(k))) chapBtn.disabled = !chaptersList().length;
  if (keys.some((k) => ['title', 'subtitle', 'tags'].includes(k))) paintTitle();
  if (keys.includes('tags') && pauseShown) paintPause();
  if (keys.some((k) => ['paused', 'phase', 'buffering'].includes(k))) paintPlayState();
  if (keys.some((k) => ['volume', 'mute'].includes(k))) paintVolume();
  if (keys.includes('speed')) speedBtn.textContent = `${num(S.speed ?? 1, 2)}×`;
  if (keys.includes('quality')) qualityBtn.classList.toggle('lim', (S.quality?.mbps ?? 0) > 0); // Begrenzung aktiv: Symbol in Akzentfarbe
  if (keys.some((k) => ['segments', 'duration', 'chapters', 'jfChapters'].includes(k))) paintSegments();
  if (keys.includes('upnext')) paintUpnext();
  if (keys.some((k) => ['skip', 'next', 'upnext', 'episodes'].includes(k))) paintSkip();
  // "Rueckblick uebersprungen" (automatisch): kurze Meldung wie in der Apple-App
  if (keys.includes('skipNotice') && S.skipNotice?.type) showFlash(tr('skipped', { name: tr(`seg${S.skipNotice.type}`) }), 3000);
  if (keys.some((k) => ['phase', 'error'].includes(k))) paintError();
  if (infoOpen && keys.some((k) => ['stats', 'video', 'media', 'method', 'mpv', 'audioOut', 'audioCfg'].includes(k))) paintInfo();
  if (keys.includes('tracks')) refreshPopup('tracks');
  if (keys.includes('phase') && S.phase === 'playing') wake();
  if (keys.includes('phase') && S.phase !== 'playing') hideVolume(); // beim Laden des naechsten Titels steht keine Lautstaerke
  paintTimes();
}

// Weiche Zeitanzeige zwischen den (seltenen) Positions-Updates. Gezeichnet wird nur, was gerade zu sehen ist:
// bei ausgeblendeter Leiste nur noch einmal pro Sekunde fuer "Intro ueberspringen" / "Naechste Folge".
function frame() {
  const now = performance.now();
  if (S.phase === 'playing' && !S.paused && !S.buffering && !dragging) shown.position = Math.min(S.duration || Infinity, shown.position + ((now - shown.at) / 1000) * (S.speed ?? 1));
  shown.at = now; // auch im Stand: sonst spraenge die Leiste danach um die Wartezeit voraus
  if (uiVisible) paintBar();
  glideVolume(now);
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
    if (popup) placePopup();
    if (pauseShown) fitPause();
  }, 120);
});

window.player.onState(receive);
window.player.getState().then((s) => {
  if (s) apply(s);
  paintTitle();
  paintPlayState();
  paintVolume();
  paintTimes();
  wake();
});
requestAnimationFrame(frame);
