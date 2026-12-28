'use strict';

const { contextBridge, ipcRenderer } = require('electron');

/**
 * Entpackt { ok, data } der Hauptprozess-Handler und wirft bei Fehlern ein Objekt mit message, status und code.
 * Absichtlich kein Error: Die Context-Bridge kopiert Error-Objekte nur mit ihrer Meldung, "status" (401 = Sitzung abgelaufen,
 * 403 = keine Berechtigung) und "code" kamen in der Oberflaeche nie an. Einfache Objekte werden vollstaendig kopiert.
 */
async function call(channel, ...args) {
  const r = await ipcRenderer.invoke(channel, ...args);
  if (r && r.ok) return r.data;
  throw { name: 'JellycloudError', message: r?.error ?? 'Unbekannter Fehler', status: r?.status ?? 0, code: r?.code ?? null };
}

contextBridge.exposeInMainWorld('jc', {
  getState: () => call('state:get'),
  probeServer: (url) => call('server:probe', url),
  login: (p) => call('auth:login', p),
  quickConnectStart: (url) => call('auth:qc-start', url),
  quickConnectPoll: (p) => call('auth:qc-poll', p),
  cancelSignIn: () => call('auth:cancel'),
  switchServer: (id) => call('auth:switch', id),
  updateProfile: (p) => call('profile:update', p),
  setProfileAlternate: (p) => call('profile:alternate', p),
  removeProfile: (id) => call('profile:remove', id),
  checkConnection: (o) => call('conn:check', { seerr: o?.seerr !== false, attach: o?.attach === true }),
  settleConnection: (service, late) => call('conn:settle', service, late === true),
  quickConnectAvailable: (id) => call('qc:available', id),
  quickConnectAuthorize: (p) => call('qc:authorize', p),
  api: (method, ...args) => call('jf:call', method, args),
  setSettings: (patch) => call('settings:set', patch),
  detectMpv: () => call('mpv:detect'),
  audioDevices: () => call('mpv:audio-devices'),
  audioOutput: (o) => call('audio:output', o),
  streamingLimits: (force) => call('server:limits', force),
  seerrConnect: (p) => call('seerr:connect', p),
  seerrConnectQuick: (p) => call('seerr:connectQuick', p),
  seerrIssues: (p) => call('seerr:issues', p),
  seerrIssueGet: (id) => call('seerr:issueGet', id),
  seerrIssueComment: (p) => call('seerr:issueComment', p),
  seerrIssueResolve: (p) => call('seerr:issueResolve', p),
  seerrIssueDelete: (id) => call('seerr:issueDelete', id),
  seerrRequestUpdate: (p) => call('seerr:requestUpdate', p),
  seerrMarkAvailable: (p) => call('seerr:markAvailable', p),
  seerrServices: (m) => call('seerr:services', m),
  seerrServiceChoices: (p) => call('seerr:serviceChoices', p),
  seerrRequesters: () => call('seerr:requesters'),
  seerrDiscover: (p) => call('seerr:discover', p),
  seerrGenres: (t) => call('seerr:genres', t),
  seerrWatchlist: () => call('seerr:watchlist'),
  seerrSetWatchlist: (p) => call('seerr:setWatchlist', p),
  seerrDisconnect: () => call('seerr:disconnect'),
  seerrSetAlternate: (p) => call('seerr:alternate', p),
  seerrCheck: (o) => call('seerr:check', { attach: o?.attach === true }),
  seerrSearch: (query, page) => call('seerr:search', query, page),
  seerrTrending: () => call('seerr:trending'),
  seerrDetails: (req) => call('seerr:details', req),
  seerrRequest: (req) => call('seerr:request', req),
  seerrRequests: (o) => call('seerr:requests', o),
  seerrRelated: (req) => call('seerr:related', req),
  seerrCollection: (id) => call('seerr:collection', id),
  seerrImdb: (tmdbId) => call('seerr:imdb', tmdbId),
  seerrPerson: (id) => call('seerr:person', id),
  topTen: (o) => call('top10:get', o),
  topTenRemembered: (o) => call('top10:remembered', o),
  topTenStatus: (o) => call('top10:status', o),
  seerrFilmography: (id) => call('seerr:filmography', id),
  seerrQuota: () => call('seerr:quota'),
  seerrMedia: (req) => call('seerr:media', req),
  seerrRequestAction: (req) => call('seerr:requestAction', req),
  seerrIssue: (req) => call('seerr:issue', req),
  notifications: () => call('notify:get'),
  notificationsSync: (o) => call('notify:sync', { force: o?.force === true }),
  notificationRead: (req) => call('notify:read', req),
  notificationsReadAll: () => call('notify:readAll'),
  notificationRemove: (id) => call('notify:remove', id),
  notificationsRemoveAll: () => call('notify:removeAll'),
  notificationsNewsAnnounced: () => call('notify:newsAnnounced'),
  notificationsArrivedHandled: (id) => call('notify:arrivedHandled', typeof id === 'string' ? id : null),
  notificationPrefs: (p) => call('notify:prefs', p),
  onNotifications: (cb) => {
    const h = (_e, s) => cb(s);
    ipcRenderer.on('notify:changed', h);
    return () => ipcRenderer.removeListener('notify:changed', h);
  },
  // Mitteilungen des Systems (Plan P18): Stand, Erlaubnis, Weg in die Einstellungen von Windows; eine angetippte meldet sich mit onNotificationOpen, ihr Ziel holt notificationTakeOpen
  notificationSystemStatus: () => call('notify:systemStatus'),
  notificationSystemRequest: () => call('notify:systemRequest'),
  notificationSystemSettings: () => call('notify:systemSettings'),
  notificationTakeOpen: () => call('notify:take'),
  // Auf diesem Geraet fortsetzen (Plan P19)
  handoffSessions: () => call('handoff:sessions'),
  handoffItem: (req) => call('handoff:item', req),
  handoffStop: (id) => call('handoff:stop', id),
  handoffOverview: () => call('handoff:overview'),
  handoffPlaystate: (req) => call('handoff:playstate', req),
  onNotificationOpen: (cb) => {
    const h = () => cb();
    ipcRenderer.on('notify:open', h);
    return () => ipcRenderer.removeListener('notify:open', h);
  },
  discordStatus: () => call('discord:status'),
  discordTest: (clientId) => call('discord:test', clientId),
  cacheInfo: () => call('cache:info'),
  clearCache: () => call('cache:clear'),
  resetSettings: () => call('settings:reset'),
  play: (req) => call('player:play', req),
  // Uebertragen auf einen Chromecast (src/main/google-cast.js): Zustand, Befehle ({ type, ... }); solange ein Geraet verbunden ist, geht auch play dorthin
  gcastState: () => call('gcast:state'),
  gcastCommand: (cmd) => call('gcast:cmd', cmd),
  onGcastState: (cb) => {
    const h = (_e, s) => cb(s);
    ipcRenderer.on('gcast:state', h);
    return () => ipcRenderer.removeListener('gcast:state', h);
  },
  seriesTarget: (seriesId) => call('player:series-target', seriesId),
  playbackOutlook: (req) => call('player:outlook', req),
  openExternal: (url) => call('shell:open', url),
  openNotices: () => call('app:notices'),
  showPlaybackLog: () => call('app:playbackLog'),
  setTitleBar: (o) => call('window:titlebar', o),
  checkUpdate: () => call('update:check'),
  downloadUpdate: () => call('update:download'),
  cancelUpdate: () => call('update:cancel'),
  installUpdate: () => call('update:install'),
  onUpdateState: (cb) => {
    const h = (_e, s) => cb(s);
    ipcRenderer.on('update:state', h);
    return () => ipcRenderer.removeListener('update:state', h);
  },
  onPlayerActive: (cb) => {
    const h = (_e, on) => cb(!!on);
    ipcRenderer.on('player:active', h);
    return () => ipcRenderer.removeListener('player:active', h);
  },
  onPlayerClosed: (cb) => {
    const h = (_e, data) => cb(data);
    ipcRenderer.on('player:closed', h);
    return () => ipcRenderer.removeListener('player:closed', h);
  },
  // Live-Aktualisierung (Apple 116.12): die Verbindung zum Server offen halten, solange die Hauptansicht zu sehen ist; seine Meldungen kommen als
  // { change: 'library'|'userData', added } (src/renderer/js/live-updates.js)
  liveFollow: (on) => call('live:follow', on === true),
  noteConnection: (line) => call('conn:note', String(line ?? '')).catch(() => {}),
  onServerChange: (cb) => {
    const h = (_e, c) => cb(c);
    ipcRenderer.on('live:change', h);
    return () => ipcRenderer.removeListener('live:change', h);
  },
  // Das Netz des Rechners hat gewechselt (nur mit zweiter Adresse gemeldet): die Oberflaeche prueft die Verbindung
  onNetworkChanged: (cb) => {
    const h = () => cb();
    ipcRenderer.on('net:changed', h);
    return () => ipcRenderer.removeListener('net:changed', h);
  }
});
