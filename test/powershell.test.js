'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { PowerShell, runPowerShell, powershellCommand } = require('../src/main/powershell');

// Ersatzprogramm: derselbe Node (die Tests laufen mit dem Node von Electron, ELECTRON_RUN_AS_NODE vererbt sich)
const node = (code) => [process.execPath, ['-e', code]];
const until = (emitter, event) => new Promise((resolve) => emitter.once(event, resolve));

test('Aufruf: powershell.exe ohne Profil und Rueckfragen, das Skript kodiert', () => {
  const [file, args] = powershellCommand("Write-Output 'Gr\u00fc\u00dfe'");
  assert.equal(file, 'powershell.exe');
  assert.deepEqual(args.slice(0, 5), ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-EncodedCommand']);
  assert.equal(Buffer.from(args[5], 'base64').toString('utf16le'), "Write-Output 'Gr\u00fc\u00dfe'");
});

test('Skript laufen lassen: Ausgabe bei Erfolg, null bei Fehler, fehlendem Programm und Zeitueberschreitung', async () => {
  assert.equal((await runPowerShell('', { command: node("console.log('eins'); console.log('zwei')") })).replace(/\r/g, ''), 'eins\nzwei\n');
  assert.equal(await runPowerShell('', { command: node("console.log('halb'); process.exit(3)") }), null);
  assert.equal(await runPowerShell('', { command: ['jellycloud-gibt-es-nicht.exe', []] }), null);
  const t = Date.now();
  assert.equal(await runPowerShell('', { command: node('setTimeout(() => {}, 30000)'), timeoutMs: 300 }), null);
  assert.ok(Date.now() - t < 5000, `haengt nicht an einem Skript, das nicht endet (${Date.now() - t} ms)`);
});

test('Laufendes Skript: Zeilen hin und zurueck, Ende ueber die geschlossene Eingabe', async () => {
  const echo = "process.stdin.setEncoding('utf8'); console.log('ready'); let b = ''; process.stdin.on('data', (d) => { b += d; let i; while ((i = b.indexOf('\\n')) >= 0) { console.log('ok ' + b.slice(0, i)); b = b.slice(i + 1); } });";
  const ps = new PowerShell('', { command: node(echo) });
  let out = '';
  ps.on('output', (text) => {
    out += text;
  });
  // Schon vor dem Start des Prozesses geschriebener Text geht nicht verloren
  ps.write('raise 1\n');
  const seen = (re) => new Promise((resolve) => { const check = () => (re.test(out) ? resolve() : setTimeout(check, 20)); check(); });
  await seen(/ready[\s\S]*ok raise 1/);
  ps.write('raise 2\n');
  await seen(/ok raise 2/);
  assert.equal(ps.running, true);
  ps.end();
  assert.equal(await until(ps, 'exit'), 0);
  assert.equal(ps.running, false);
  ps.write('raise 3\n'); // nach dem Ende ohne Wirkung und ohne Fehler
  ps.end();
});

test('Der Start haelt den aufrufenden Faden nicht auf', () => {
  const t = process.hrtime.bigint();
  const ps = new PowerShell('', { command: node("console.log('da')") });
  const ms = Number(process.hrtime.bigint() - t) / 1e6;
  ps.end(0);
  assert.ok(ms < 100, `${ms.toFixed(0)} ms`);
});
