// Abwandlung von player-quit.js: Alt+F4 waehrend der Wiedergabe. Den Fokus hat die Steuerung (ein eigenes Fenster ueber dem Video), Windows schliesst also
// sie; erwartet wird dasselbe wie beim Schliessen des Hauptfensters: Ende an den Server, mpv beendet, App beendet.
//   $env:JC_DEV='1'; $env:JC_FAKE_MPV='1'; electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/player-quit-overlay.js
module.exports = (ctx) => require('./player-quit').run(ctx, 'overlay');
