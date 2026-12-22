'use strict';

const { Worker } = require('node:worker_threads');
const { EventEmitter } = require('node:events');

/**
 * PowerShell-Hilfsskripte starten (Tonausgabe erkennen, mpv-Fenster oben halten), ohne den Hauptprozess aufzuhalten.
 *
 * Node erzeugt einen Prozess synchron im aufrufenden Faden (CreateProcess), auch mit spawn() und execFile(). Bei powershell.exe dauert das
 * fuer jedes Skript beim ersten Mal mehrere hundert Millisekunden (gemessen 420 bis 760 ms, danach und bei anderen Programmen wenige
 * Millisekunden). Solange stand im Hauptprozess die ganze App: 1,2 s nach dem Start (Tonausgabe) und mitten im Start der ersten Wiedergabe
 * (Fenster-Helfer). Deshalb startet ein eigener Faden den Prozess und reicht nur Ein- und Ausgabe durch.
 */

/** Aufruf ohne Profil und Rueckfragen; das Skript reist kodiert mit (keine Datei, keine Anfuehrungszeichen). */
function powershellCommand(script) {
  return ['powershell.exe', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-EncodedCommand', Buffer.from(script, 'utf16le').toString('base64')]];
}

// Der Faden: Prozess starten, Ausgabe und Ende melden, Text an die Eingabe weitergeben. "close" statt "exit", damit keine Ausgabe verloren geht.
const THREAD = String.raw`
const { parentPort, workerData } = require('node:worker_threads');
const { spawn } = require('node:child_process');
const proc = spawn(workerData.file, workerData.args, { stdio: ['pipe', 'pipe', 'ignore'], windowsHide: true });
let over = false;
const done = (code) => {
  if (over) return;
  over = true;
  parentPort.postMessage({ exit: typeof code === 'number' ? code : null });
  parentPort.close();
};
proc.on('error', () => done(null));
proc.on('close', done);
proc.stdin.on('error', () => {});
proc.stdout.setEncoding('utf8');
proc.stdout.on('data', (text) => parentPort.postMessage({ output: text }));
parentPort.on('message', (m) => {
  if (m.write !== undefined && proc.stdin.writable) proc.stdin.write(m.write);
  if (m.end) {
    if (proc.stdin.writable) proc.stdin.end();
    setTimeout(() => proc.kill(), m.graceMs).unref();
  }
});
`;

/**
 * Ein laufendes Skript. Ereignisse: "output" (Text der Standardausgabe, beliebig gestueckelt) und "exit" (Exit-Code; null, wenn das Skript
 * nicht starten konnte oder beendet wurde).
 */
class PowerShell extends EventEmitter {
  /** @param {string} script @param {{command?: [string, string[]]}} [o] `command` erlaubt Tests ein anderes Programm */
  constructor(script, { command = powershellCommand(script) } = {}) {
    super();
    const [file, args] = command;
    this.running = true;
    let code = null;
    this.worker = new Worker(THREAD, { eval: true, workerData: { file, args } });
    this.worker.unref(); // ein laufendes Skript haelt das Beenden der App nicht auf
    this.worker.on('message', (m) => {
      if (m.output !== undefined) this.emit('output', m.output);
      else code = m.exit;
    });
    this.worker.on('error', () => {});
    this.worker.on('exit', () => {
      this.running = false;
      this.emit('exit', code);
    });
  }

  /** Text an die Eingabe des Skripts (vor dem Start des Prozesses geschriebener Text wartet). */
  write(text) {
    if (this.running) this.worker.postMessage({ write: text });
  }

  /** Schliesst die Eingabe; endet das Skript danach nicht von selbst, wird es nach `graceMs` beendet. */
  end(graceMs = 1500) {
    if (this.running) this.worker.postMessage({ end: true, graceMs });
  }
}

/**
 * Laesst ein Skript laufen und liefert seine Ausgabe; null, wenn es scheitert (Exit-Code ungleich 0, kein PowerShell) oder nicht
 * rechtzeitig endet.
 * @returns {Promise<string|null>}
 */
function runPowerShell(script, { timeoutMs = 20000, command } = {}) {
  return new Promise((resolve) => {
    const ps = new PowerShell(script, command ? { command } : undefined);
    let output = '';
    const timer = setTimeout(() => ps.end(0), timeoutMs);
    ps.on('output', (text) => {
      output += text;
    });
    ps.on('exit', (code) => {
      clearTimeout(timer);
      resolve(code === 0 ? output : null);
    });
  });
}

module.exports = { PowerShell, runPowerShell, powershellCommand };
