'use strict';

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('player', {
  getState: () => ipcRenderer.invoke('player:get-state'),
  onState: (cb) => {
    ipcRenderer.on('player:state', (_e, patch) => cb(patch));
  },
  send: (cmd) => ipcRenderer.send('player:cmd', cmd),
  pick: (cmd) => ipcRenderer.invoke('player:pick', cmd) // wie send; nennt, ob die Wahl gilt
});
