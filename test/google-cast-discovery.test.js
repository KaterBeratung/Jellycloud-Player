'use strict';
/**
 * Suche nach Google-Cast-Geräten (src/main/google-cast-discovery.js): der DNS-Leser gegen fest eingetragene Bytes und gegen Unsinn, die Suche gegen nachgebaute Geräte.
 * Alles bleibt auf 127.0.0.1: die Tests geben Netzwerkkarten und Ziel der Fragen selbst vor und fragen nie im echten Netz.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const dgram = require('node:dgram');
const { CastDiscovery, encodeQuery, decodeAnswer } = require('../src/main/google-cast-discovery');
const { startFakeCast, encodeAnswer, announcement } = require('./fake-cast');

const SERVICE = ['_googlecast', '_tcp', 'local'];
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(fn, what, ms = 3000) {
  const end = performance.now() + ms;
  while (!fn()) {
    if (performance.now() > end) assert.fail(`nicht eingetreten: ${what}`);
    await wait(5);
  }
}
const card = (address, more) => ({ address, family: 'IPv4', internal: false, ...more });

/** Ein Netz auf 127.0.0.1: `answer(frage)` liefert die Einträge (oder null) auf jede Frage { type, unicast, text }; `asked` sammelt sie. */
async function network(t, answer, timings = { rounds: [0, 20, 40], every: 30, gone: 60_000 }) {
  const asked = [];
  const sockets = [];
  const responder = dgram.createSocket('udp4');
  responder.on('error', () => {});
  responder.on('message', (packet, from) => {
    const question = { type: packet.readUInt16BE(packet.length - 4), unicast: packet[packet.length - 2] === 0x80, count: packet.readUInt16BE(4), text: packet.toString('latin1') };
    asked.push(question);
    const records = answer(question);
    if (records) responder.send(Buffer.isBuffer(records) ? records : encodeAnswer(records), from.port, from.address);
  });
  await new Promise((r) => responder.bind(0, '127.0.0.1', r));
  const cards = [card('127.0.0.1')];
  const options = {
    interfaces: () => ({ lan: cards }),
    target: { address: '127.0.0.1', port: responder.address().port },
    createSocket: () => {
      const socket = dgram.createSocket('udp4');
      sockets.push(socket);
      socket.once('close', () => (socket.gone = true));
      return socket;
    },
    timings
  };
  const search = new CastDiscovery(options);
  const events = [];
  search.on('devices', (devices) => events.push(devices.map((d) => d.name)));
  t.after(async () => {
    search.stop();
    await new Promise((r) => responder.close(r));
  });
  return { asked, sockets, cards, options, search, events };
}
const tv = (over = {}) => announcement({ instance: 'Chromecast-aa', host: 'aa', address: '10.0.0.5', port: 8009, ...over, txt: { id: 'aa', md: 'Chromecast', fn: 'Wohnzimmer', ca: 4101, st: 0, rs: '', ...over.txt } });
const [PTR, TXT, SRV, A] = [0, 1, 2, 3]; // Reihenfolge in announcement()

// ---- DNS

test('Frage: Bytes mit und ohne Bitte um direkte Antwort', () => {
  const head = '000000000001000000000000';
  const name = '0b5f676f6f676c6563617374045f746370056c6f63616c00';
  assert.equal(encodeQuery([{ name: SERVICE, type: 12 }]).toString('hex'), `${head}${name}000c0001`);
  assert.equal(encodeQuery([{ name: SERVICE, type: 12 }], true).toString('hex'), `${head}${name}000c8001`);
  assert.equal(encodeQuery([{ name: ['a'], type: 33 }, { name: ['b'], type: 16 }]).toString('hex'), '000000000002000000000000' + '01610000210001' + '01620000100001');
});

// Form und Längen eines echten Chromecast (Name und Kennung erfunden): Namen als Zeiger, dahinter zwei NSEC, die hier niemand braucht
const REAL =
  '0000840000000001000000050b5f676f6f676c6563617374045f746370056c6f63616c00000c00010000119400110e576f686e7a696d6d657220545631c00cc02e001080010000119400672369643d30' +
  '3132333435363738396162636465663031323334353637383961626364656605' +
  '76653d30320d6d643d4368726f6d65636173741269633d2f73657475702f69636f6e2e706e6711666e3d576f686e7a696d6d6572205456310463613d350473743d30c02e00218001000000780017000000001f49' +
  '0e576f686e7a696d6d657220545631c01dc0c4000180010000007800040a000080c02e002f8001000011940009c02e00050000800040c0c4002f8001000000780005c0c4000140';

test('Antwort eines echten Geräts: Zeiger, vier Einträge, Unbekanntes übersprungen', () => {
  const name = ['Wohnzimmer TV1', ...SERVICE];
  assert.deepEqual(decodeAnswer(Buffer.from(REAL, 'hex')), [
    { name: SERVICE, type: 12, ttl: 4500, data: name },
    { name, type: 16, ttl: 4500, data: { id: '0123456789abcdef0123456789abcdef', ve: '02', md: 'Chromecast', ic: '/setup/icon.png', fn: 'Wohnzimmer TV1', ca: '5', st: '0' } },
    { name, type: 33, ttl: 120, data: { host: ['Wohnzimmer TV1', 'local'], port: 8009 } },
    { name: ['Wohnzimmer TV1', 'local'], type: 1, ttl: 120, data: '10.0.0.128' }
  ]);
});

test('Ein Name hat höchstens 255 Byte: ein Paket mit einem endlosen Namen hält den Rechner nicht auf', () => {
  const packet = (labels) => encodeAnswer([{ name: Array(labels).fill('a'), type: 1, data: Buffer.from([1, 2, 3, 4]) }]);
  assert.equal(decodeAnswer(packet(127))[0].name.length, 127);
  assert.throws(() => decodeAnswer(packet(128)), /zu lang/);
});

test('Wer das Netz mit erfundenen Geräten füllt, legt die Suche nicht lahm: nach 200 merkt sie sich keine weiteren', async (t) => {
  let n = 0;
  const { asked, search } = await network(t, () => Array.from({ length: 150 }, () => ({ name: SERVICE, type: 12, ttl: 120, data: [`Erfunden ${n++}`, ...SERVICE] })));
  search.start();
  await until(() => n >= 900, 'sechs Antworten');
  assert.ok(Math.max(...asked.map((q) => q.count)) <= 400, 'je Geraet hoechstens zwei Fragen');
});

test('Kaputte Pakete: an jeder Stelle abgeschnitten, Zeiger im Kreis und nach vorn, unbekannte Namensart; eine Frage ist keine Antwort', () => {
  const real = Buffer.from(REAL, 'hex');
  for (let size = 0; size < real.length; size++) assert.throws(() => decodeAnswer(real.subarray(0, size)), String(size));
  const packet = (name) => Buffer.concat([Buffer.from('000084000000000100000000', 'hex'), Buffer.from(name, 'hex'), Buffer.from('0001000100000078000401020304', 'hex')]);
  assert.equal(decodeAnswer(packet('016100')).length, 1);
  for (const [name, why] of [['c00c', 'auf sich selbst'], ['0161c00c', 'auf den eigenen Anfang'], ['c00e', 'nach vorn'], ['c0ff', 'hinter das Ende'], ['4161', 'unbekannte Art']]) assert.throws(() => decodeAnswer(packet(name)), why);
  real[2] = 0;
  assert.deepEqual(decodeAnswer(real), [], 'die Frage eines anderen nennt mit, was er schon kennt');
});

test('Angaben im TXT: Schlüssel ohne Rücksicht auf Groß und Klein, der erste gilt, Umlaute, Einträge ohne Wert', () => {
  const texts = ['ID=x1', 'id=x2', 'fn=Küche = „Oben“', 'leer=', 'schalter', '=ohne'].map((s) => Buffer.from(s));
  const data = Buffer.concat(texts.flatMap((s) => [Buffer.from([s.length]), s]));
  assert.deepEqual(decodeAnswer(encodeAnswer([{ name: ['x'], type: 16, data }]))[0].data, { id: 'x1', fn: 'Küche = „Oben“', leer: '' });
});

// ---- Suche

test('Gefunden wird, was ein Bild hat: Name, Modell, Adresse, Port und laufende App; nach Namen sortiert, gemeldet nur bei Änderungen', async (t) => {
  const found = [
    tv(),
    tv({ instance: 'Küche.Oben', host: 'bb', address: '10.0.0.6', port: 38123, txt: { id: 'bb', fn: 'Küche', md: 'Android TV', st: 1, rs: 'YouTube' } }), // anderer Port, Name mit Punkt
    tv({ instance: 'alt', host: 'cc', txt: { id: 'cc', fn: 'Bad', ca: '', rs: 'Bereit' } }), // sagt nicht, was es kann; st=0: dort läuft nichts
    tv({ instance: 'lautsprecher', host: 'dd', txt: { id: 'dd', fn: 'Lautsprecher', ca: 2052 } }),
    tv({ instance: 'gruppe', host: 'ee', txt: { id: 'ee', fn: 'Alle Räume', ca: '', md: 'Google Cast Group' } }),
    tv({ instance: 'stumm', host: 'ff', txt: { id: 'ff', fn: '' } })
  ].flat();
  const { search, events, asked } = await network(t, () => found);
  assert.deepEqual(search.devices, []);
  search.start();
  search.start(); // läuft schon
  await until(() => asked.length >= 4, 'vier Fragen');
  assert.deepEqual(search.devices, [
    { id: 'cc', name: 'Bad', model: 'Chromecast', address: '10.0.0.5', port: 8009, app: null },
    { id: 'bb', name: 'Küche', model: 'Android TV', address: '10.0.0.6', port: 38123, app: 'YouTube' },
    { id: 'aa', name: 'Wohnzimmer', model: 'Chromecast', address: '10.0.0.5', port: 8009, app: null }
  ]);
  assert.equal(events.length, 1, 'gleiche Antworten melden nichts');
});

test('Gefragt wird abwechselnd mit und ohne Bitte um direkte Antwort, erst dicht, dann regelmäßig', async (t) => {
  const { search, asked } = await network(t, () => null);
  search.start();
  await until(() => asked.length >= 6, 'sechs Fragen');
  assert.deepEqual(asked.slice(0, 6).map((q) => q.unicast), [true, false, true, false, true, false]);
  assert.ok(asked.every((q) => q.type === 12));
});

test('Antworten in Stücken: Fehlendes wird sofort, aber je Runde nur einmal nachgefragt; ohne Adresse gilt der Absender', async (t) => {
  const all = tv();
  const { search, asked } = await network(t, ({ type, count }) => (type === 12 ? [all[PTR]] : count === 2 ? [all[SRV], all[TXT]] : [all[PTR]]), { rounds: [0], every: 60_000, gone: 60_000 });
  search.start();
  await until(() => search.devices.length === 1, 'Gerät');
  assert.equal(search.devices[0].address, '127.0.0.1');
  await until(() => asked.length === 3, 'Frage nach der Adresse');
  assert.deepEqual(asked.map((q) => [q.count, q.type]), [[1, 12], [2, 16], [1, 1]], 'Dienst, dann SRV und TXT, dann A');
  assert.match(asked[1].text, /Chromecast-aa/);
  assert.match(asked[2].text, /\x02aa\x05local/);
  await wait(30);
  assert.equal(asked.length, 3, 'das Gerät antwortet auf A an der Frage vorbei: keine Schleife');
  search._read(encodeAnswer([all[A]]), '127.0.0.1');
  assert.equal(search.devices[0].address, '10.0.0.5');
});

test('Weg nach der Frist ohne Antwort oder mit einem Abschied; umbenannt bleibt es ein Gerät', async (t) => {
  let answer = tv();
  const { search, events } = await network(t, () => answer, { rounds: [0, 20], every: 20, gone: 400 });
  search.start();
  await until(() => events.length === 1, 'gefunden');
  answer = tv({ instance: 'Neu', txt: { fn: 'Schlafzimmer' } });
  await until(() => events.length === 2, 'umbenannt');
  assert.equal(search.instances.size, 2, 'der alte Name steht noch da, gilt aber nicht mehr');
  answer = tv();
  await until(() => events.length === 3, 'zurückbenannt');
  assert.equal(search.instances.size, 2);
  await wait(500); // der andere Eintrag ist abgelaufen, und an diesem hat das nichts geändert
  assert.deepEqual(events, [['Wohnzimmer'], ['Schlafzimmer'], ['Wohnzimmer']]);
  answer = null;
  await until(() => events.length === 4, 'verschwunden', 5000);
  answer = tv();
  await until(() => events.length === 5, 'wieder da');
  answer = [{ ...tv()[PTR], ttl: 0 }];
  await until(() => events.length === 6, 'Abschied');
  assert.deepEqual(events.slice(3), [[], ['Wohnzimmer'], []]);
});

test('Unlesbares und Fremdes im Netz stört die Suche nicht', async (t) => {
  let n = 0;
  const junk = [Buffer.from('Unsinn'), Buffer.alloc(0), Buffer.from(REAL, 'hex').subarray(0, 100), [{ name: ['drucker', '_ipp', '_tcp', 'local'], type: 16, data: Buffer.from('\x05id=xy') }]];
  const { search, asked } = await network(t, () => junk[n++] ?? tv(), { rounds: [0, 5, 10, 15, 20], every: 20, gone: 60_000 });
  search.start();
  await until(() => search.devices.length === 1, 'Gerät');
  assert.equal(search.devices[0].id, 'aa');
  assert.ok(asked.every((q) => q.type === 12), 'nach Fremdem wird nicht gefragt');
});

test('Netzwerkkarten: nur IPv4 nach außen, eine kaputte stört nicht, eine neue kommt dazu, eine verschwundene geht', async (t) => {
  const { search, sockets, cards, events } = await network(t, () => tv());
  cards.splice(0, 1, card('192.0.2.1'), card('fe80::1', { family: 'IPv6' }), card('127.0.0.9', { internal: true })); // 192.0.2.1 gehört niemandem: bind() scheitert
  assert.equal(search.noNetwork, false);
  search.start();
  await until(() => sockets.length >= 2 && sockets[0].gone, 'aufgegeben und neu versucht');
  assert.deepEqual(events, []);
  cards.push(card('127.0.0.1'));
  await until(() => events.length === 1, 'die neue Karte findet das Gerät');
  assert.deepEqual([...search.sockets.keys()].includes('127.0.0.1'), true);
  cards.length = 0;
  assert.equal(search.noNetwork, true);
  await until(() => sockets.every((s) => s.gone), 'alle Sockets zu');
});

test('stop(): keine Sockets und keine Uhr mehr, auch sofort nach start() und aus dem Ereignis heraus; danach geht es wieder', async (t) => {
  const { search, sockets, asked } = await network(t, () => tv());
  const timers = () => process.getActiveResourcesInfo().filter((r) => r === 'Timeout').length;
  search.start();
  search.stop();
  search.stop();
  await until(() => sockets.length === 1 && sockets[0].gone, 'zu, bevor er offen war');
  search.once('devices', () => search.stop());
  search.start();
  await until(() => search.devices.length === 1 && sockets.every((s) => s.gone), 'im Ereignis beendet');
  assert.equal(search.sockets.size, 0);
  const before = asked.length;
  assert.equal(timers(), 0);
  await wait(80);
  assert.equal(asked.length, before, 'keine Frage mehr');
  assert.equal(search.devices.length, 1, 'der letzte Stand bleibt lesbar');
  search.start();
  await until(() => asked.length > before, 'sucht wieder');
});

test('find(): genau dieses Gerät, höchstens so lange wie verlangt, mit eigenen Sockets neben einer laufenden Suche', async (t) => {
  const { search, sockets } = await network(t, () => [...tv({ instance: 'b', host: 'bb', txt: { id: 'bb', fn: 'Anderes' } }), ...tv()]);
  assert.equal((await search.find('aa')).name, 'Wohnzimmer');
  await until(() => sockets.length === 1 && sockets[0].gone, 'eigener Socket zu');
  assert.deepEqual(search.devices, [], 'die eigentliche Suche hat davon nichts');
  search.start();
  await until(() => search.devices.length === 2, 'Suche');
  const started = performance.now();
  assert.equal(await search.find('zz', 60), null);
  assert.ok(performance.now() - started >= 55);
  assert.equal(search.running, true);
  assert.equal(sockets[1].gone, undefined, 'der Socket der Suche ist noch offen');
});

test('Das nachgebaute Gerät meldet sich selbst, samt laufender App', async (t) => {
  const fake = await startFakeCast({ name: 'Büro', mdns: true });
  const search = new CastDiscovery({ interfaces: () => ({ lan: [card('127.0.0.1')] }), target: fake.mdns, timings: { rounds: [0], every: 20 } });
  t.after(() => {
    search.stop();
    return fake.close();
  });
  search.start();
  await until(() => search.devices.length === 1, 'Gerät');
  assert.deepEqual(search.devices[0], { id: fake.id, name: 'Büro', model: 'Chromecast', address: '127.0.0.1', port: fake.port, app: null });
  fake.takeOver('YouTube');
  await until(() => search.devices[0].app === 'YouTube', 'App');
});
