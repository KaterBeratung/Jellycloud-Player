'use strict';
/**
 * Verbindung zu einem Google-Cast-Gerät (src/main/google-cast-channel.js) gegen das nachgebaute Gerät (test/fake-cast.js, nur auf 127.0.0.1): Rahmen gegen fest
 * eingetragene Bytes, Verbinden mit und ohne Echtheit, Anfragen, Stille, Abbruch in jeder Lage. Dazu das nachgebaute Gerät selbst, an dem die Übertragung geprüft wird.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const net = require('node:net');
const { CastChannel, CastError, FrameParser, encodeFrame, NS } = require('../src/main/google-cast-channel');
const { startFakeCast, JELLYFIN } = require('./fake-cast');

const TICKS = 10_000_000;
const APP = 'F007D354';
const code = (expected) => (e) => e instanceof CastError && (assert.equal(e.code, expected, e.message), true);
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(fn, what, ms = 3000) {
  const end = performance.now() + ms;
  while (!fn()) {
    if (performance.now() > end) assert.fail(`nicht eingetreten: ${what}`);
    await wait(5);
  }
}

/** Ein nachgebautes Gerät mit offenem Kanal; beides ist nach dem Test zu. `log` sammelt die Nachrichten, `closed` das Ende. */
async function connect(t, { fake: options, timings, open = true, trust } = {}) {
  const fake = await startFakeCast({ timings: { launch: 5, load: 5, progress: 40 }, ...options });
  t.after(() => fake.close());
  const join = () => {
    const ch = new CastChannel({ address: '127.0.0.1', port: fake.port, authenticate: fake.authenticate, timings });
    ch.log = [];
    ch.on('message', (m) => ch.log.push(m));
    ch.on('closed', (e) => (ch.closed = e?.code ?? null));
    t.after(() => ch.close());
    return ch;
  };
  const ch = join();
  if (open) await ch.open({ trust });
  return { fake, ch, join };
}
const statusOf = (ch) => ch.log.filter((m) => m.payload.type === 'MEDIA_STATUS').map((m) => m.payload.status[0]);
const states = (ch) => statusOf(ch).map((s) => [s.playerState, s.idleReason, s.extendedStatus?.playerState].filter(Boolean).join('/'));
const bus = (ch) => ch.log.filter((m) => m.namespace === JELLYFIN).map((m) => m.payload);
async function launch(ch) {
  const { status } = await ch.request(NS.receiver, { type: 'LAUNCH', appId: APP });
  const [app] = status.applications;
  ch.join(app.transportId);
  return app;
}
const command = (name, options) => ({ command: name, options, userId: 'u', deviceId: 'd', accessToken: 'geheim', serverAddress: 'http://10.0.0.2:8096', receiverName: 'Wohnzimmer' });

// ---- Rahmen

const PING = '000000540800120873656e6465722d301a0a72656365697665722d30222775726e3a782d636173743a636f6d2e676f6f676c652e636173742e74702e6865617274626561742800320f7b2274797065223a2250494e47227d';

test('Rahmen: Bytes wie auf der Leitung; die fünf Pflichtfelder stehen auch mit dem Wert 0 da', () => {
  const ping = { source: 'sender-0', destination: 'receiver-0', namespace: NS.heartbeat, payload: { type: 'PING' } };
  assert.equal(encodeFrame(ping).toString('hex'), PING);
  assert.deepEqual(new FrameParser().push(Buffer.from(PING, 'hex')), [ping]);
  const binary = { ...ping, namespace: NS.auth, payload: Buffer.from([1, 2, 3]) };
  assert.deepEqual(new FrameParser().push(encodeFrame(binary)), [binary]);
  // Von Google serialisiert (Openscreen, test/data/cast/receiver/channel/auth_challenge.pb)
  const google = Buffer.from('0800120873656e6465722d301a0a72656365697665722d30222875726e3a782d636173743a636f6d2e676f6f676c652e636173742e74702e6465766963656175746828013a160a1412101e42401c2bbc67f464be027c37114b441801', 'hex');
  const [challenge] = new FrameParser().push(Buffer.concat([Buffer.from([0, 0, 0, google.length]), google]));
  assert.equal(challenge.namespace, NS.auth);
  assert.deepEqual(encodeFrame(challenge).subarray(4), google);
  const text = { ...ping, payload: { text: 'Übertragen „ä“ 🎬' } };
  assert.deepEqual(new FrameParser().push(encodeFrame(text)), [text]);
});

test('Rahmen: beliebig zerstückelt, mehrere auf einmal, unbekannte Felder; Unlesbares fehlt, ohne den Rest zu stören', () => {
  const one = Buffer.from(PING, 'hex');
  const parser = new FrameParser();
  const got = [];
  for (const byte of Buffer.concat([one, one])) got.push(...parser.push(Buffer.from([byte])));
  assert.equal(got.length, 2, 'Byte für Byte');
  assert.equal(new FrameParser().push(Buffer.concat([one, one, one.subarray(0, 40)])).length, 2, 'zwei und ein angefangener');
  // Felder, die es hier nicht gibt: 8 (continued), 9 (remaining_length), 20 mit Text, 21 mit fester Breite
  const extra = Buffer.from('40004800a20103616263ad0101020304', 'hex');
  const longer = Buffer.concat([one, extra]);
  longer.writeUInt32BE(one.length - 4 + extra.length);
  assert.equal(new FrameParser().push(longer)[0].payload.type, 'PING');
  const frame = (body) => Buffer.concat([Buffer.from([0, 0, 0, body.length]), body]);
  const broken = [Buffer.alloc(0), Buffer.from('kein Protobuf'), Buffer.from('32026e6f', 'hex'), Buffer.from('32046e756c6c', 'hex')].map(frame); // leer, Unsinn, kein JSON, "null"
  assert.equal(new FrameParser().push(Buffer.concat([...broken, one])).length, 1);
});

test('Rahmen: mehr als 64 KiB gehen nicht hinaus, und wer mehr schickt, ist kein Gerät', () => {
  const message = (size) => ({ source: 's', destination: 'd', namespace: 'n', payload: { x: 'x'.repeat(size) } });
  assert.equal(encodeFrame(message(65511)).length, 4 + 65536);
  assert.throws(() => encodeFrame(message(65512)), code('REFUSED'));
  assert.equal(new FrameParser().push(encodeFrame(message(65511))).length, 1);
  assert.throws(() => new FrameParser().push(Buffer.from([0, 1, 0, 1])), code('CLOSED'));
});

// ---- Verbinden

test('Öffnen: erst die Echtheit, dann anmelden; danach Anfragen, eigene Adresse, sauberes Ende', async (t) => {
  const { fake, ch } = await connect(t);
  assert.equal(ch.localAddress, '127.0.0.1');
  const status = await ch.request(NS.receiver, { type: 'GET_STATUS' });
  assert.equal(status.status.applications[0].isIdleScreen, true);
  assert.equal(status.status.volume.level, 0.5);
  assert.deepEqual(ch.log.at(-1).payload, status, 'jede Antwort kommt auch als Meldung');
  const [hello, ask] = fake.received;
  assert.deepEqual(hello.payload, { type: 'CONNECT' });
  assert.ok(ask.payload.requestId > 0);
  assert.match(ask.source, /^sender-/);
  const late = ch.request(NS.receiver, { type: 'GET_STATUS' });
  ch.close();
  await assert.rejects(late, code('CLOSED'));
  assert.equal(ch.closed, null);
  assert.throws(() => ch.send(NS.receiver, { type: 'GET_STATUS' }), code('CLOSED'));
  await assert.rejects(ch.request(NS.receiver, { type: 'GET_STATUS' }), code('CLOSED'));
  await assert.rejects(ch.open(), code('CLOSED'), 'eine zweite Verbindung braucht ein neues Objekt');
  await until(() => fake.links.size === 0, 'Verbindung am Gerät zu');
});

test('Echtheit: ein Gerät ohne gültigen Ausweis kommt nur mit ausdrücklicher Zustimmung durch, und vorher geht nichts anderes hinaus', async (t) => {
  const { fake, ch, join } = await connect(t, { open: false, timings: { auth: 60 } });
  fake.auth = { nonce: null };
  await assert.rejects(ch.open(), code('UNTRUSTED'));
  assert.equal('closed' in ch, false, 'was nie offen war, meldet kein Ende');
  fake.auth = null; // antwortet gar nicht
  await assert.rejects(join().open(), code('UNTRUSTED'));
  fake.auth = {};
  await assert.rejects(new CastChannel({ address: '127.0.0.1', port: fake.port }).open(), code('UNTRUSTED'), 'Googles Wurzeln kennen die Testkette nicht');
  assert.deepEqual(fake.received, []);
  fake.auth = null;
  const trusted = join();
  await trusted.open({ trust: true });
  assert.equal((await trusted.request(NS.receiver, { type: 'GET_STATUS' })).type, 'RECEIVER_STATUS');
});

test('Nicht erreichbar: niemand da, legt vor oder nach TLS gleich auf, spricht kein TLS oder schweigt', async (t) => {
  const { fake, ch, join } = await connect(t, { open: false });
  fake.server.once('secureConnection', (s) => s.destroy());
  await assert.rejects(join().open(), code('UNREACHABLE'));
  fake.refuse = true;
  await assert.rejects(ch.open(), code('UNREACHABLE'));
  const sockets = new Set();
  const mute = net.createServer((s) => sockets.add(s.on('error', () => {})));
  await new Promise((r) => mute.listen(0, '127.0.0.1', r));
  const { port } = mute.address();
  await assert.rejects(new CastChannel({ address: '127.0.0.1', port, timings: { connect: 50 } }).open(), code('UNREACHABLE'), 'schweigt');
  mute.on('connection', (s) => s.write('HTTP/1.1 400 Bad Request\r\n\r\n'));
  await assert.rejects(new CastChannel({ address: '127.0.0.1', port }).open(), code('UNREACHABLE'), 'kein TLS');
  for (const s of sockets) s.destroy();
  await new Promise((r) => mute.close(r));
  await assert.rejects(new CastChannel({ address: '127.0.0.1', port }).open(), code('UNREACHABLE'), 'niemand da');
});

test('Schließen mitten im Verbinden: open() endet mit CLOSED, in jeder Lage', async (t) => {
  const { fake, ch, join } = await connect(t, { open: false });
  const opening = ch.open();
  ch.close();
  await assert.rejects(opening, code('CLOSED'), 'vor TLS');
  fake.auth = null;
  const second = join();
  const proof = second.open();
  await until(() => second.waiting.has('auth'), 'Frage nach der Echtheit');
  second.close();
  await assert.rejects(proof, code('CLOSED'), 'während der Echtheit');
  const third = join();
  third.close();
  await assert.rejects(third.open(), code('CLOSED'), 'vor open()');
  assert.equal(third.socket, null);
});

// ---- Offene Verbindung

test('Stille: PING nach der Ruhe, eine Antwort hält die Verbindung, ohne Antwort ist das Gerät weg', async (t) => {
  const { fake, ch } = await connect(t, { timings: { quiet: 30, dead: 300 } });
  await wait(500);
  assert.equal('closed' in ch, false, 'PONG genügt');
  fake.silent = true;
  const asked = ch.request(NS.receiver, { type: 'GET_STATUS' });
  await assert.rejects(asked, code('TIMEOUT'));
  assert.equal(ch.closed, 'TIMEOUT');
});

test('PING des Geräts wird sofort beantwortet', async (t) => {
  const { fake, ch } = await connect(t);
  const [link] = fake.links;
  const answers = [];
  const parser = new FrameParser();
  link.socket.on('data', (chunk) => answers.push(...parser.push(chunk)));
  link.socket.write(encodeFrame({ source: 'receiver-0', destination: 'sender-0', namespace: NS.heartbeat, payload: { type: 'PING' } }));
  await until(() => answers.some((m) => m.namespace === NS.heartbeat), 'PONG');
  assert.deepEqual(answers.at(-1), { source: 'sender-0', destination: 'receiver-0', namespace: NS.heartbeat, payload: { type: 'PONG' } });
  assert.deepEqual(ch.log, [], 'Lebenszeichen sind keine Meldungen');
});

test('Ende von außen: Verbindung gekappt, vom Gerät beendet, unsinnig großer Rahmen; Anfrage ohne Antwort läuft ab', async (t) => {
  const { fake, ch, join } = await connect(t);
  fake.silent = true;
  await assert.rejects(ch.request(NS.receiver, { type: 'GET_STATUS' }, undefined, { timeout: 30 }), code('TIMEOUT'));
  assert.equal('closed' in ch, false, 'eine Anfrage ohne Antwort beendet nichts');
  const open = ch.request(NS.receiver, { type: 'GET_STATUS' });
  fake.drop();
  await assert.rejects(open, code('CLOSED'));
  assert.equal(ch.closed, 'CLOSED');
  fake.silent = false;
  for (const [send, reason] of [
    [encodeFrame({ source: 'receiver-0', destination: 'sender-0', namespace: NS.connection, payload: { type: 'CLOSE' } }), 'REFUSED'],
    [Buffer.from([255, 255, 255, 255]), 'CLOSED']
  ]) {
    const next = join();
    await next.open();
    [...fake.links].at(-1).socket.write(send);
    await until(() => 'closed' in next, reason);
    assert.equal(next.closed, reason);
  }
});

test('Ein Zuhörer darf beim Lesen schließen: danach kommt nichts mehr', async (t) => {
  const { fake, ch } = await connect(t);
  let heard = 0;
  ch.on('message', () => {
    heard++;
    ch.close();
  });
  const frame = encodeFrame({ source: 'receiver-0', destination: '*', namespace: NS.receiver, payload: { type: 'RECEIVER_STATUS', requestId: 0 } });
  [...fake.links][0].socket.write(Buffer.concat([frame, frame, frame]));
  await until(() => 'closed' in ch, 'geschlossen');
  await wait(20);
  assert.equal(heard, 1);
});

// ---- Empfänger-App auf dem nachgebauten Gerät

test('App starten: beitreten, wenn sie schon läuft; Ablehnung, Zustimmung am Fernseher, keine Antwort', async (t) => {
  const { fake, ch, join } = await connect(t);
  fake.launches = ['CANCELLED', 'consent', 'consent', 'silent'];
  assert.deepEqual((({ type, reason }) => [type, reason])(await ch.request(NS.receiver, { type: 'LAUNCH', appId: APP })), ['LAUNCH_ERROR', 'CANCELLED']);
  const pending = await ch.request(NS.receiver, { type: 'LAUNCH', appId: APP });
  assert.deepEqual([pending.type, pending.status], ['LAUNCH_STATUS', 'USER_PENDING_AUTHORIZATION'], 'gefunden über launchRequestId');
  fake.deny();
  await until(() => ch.log.at(-1).payload.type === 'LAUNCH_ERROR', 'abgelehnt');
  await ch.request(NS.receiver, { type: 'LAUNCH', appId: APP });
  fake.allow();
  await until(() => ch.log.at(-1).payload.status?.applications?.[0].appId === APP, 'nach der Zustimmung gestartet');
  await assert.rejects(ch.request(NS.receiver, { type: 'LAUNCH', appId: APP }, undefined, { timeout: 30 }), code('TIMEOUT'));
  const { sessionId } = fake.app;
  const other = join();
  await other.open();
  assert.equal((await launch(other)).sessionId, sessionId, 'läuft schon: dieselbe Sitzung');
});

test('PlayNow: Laden heißt IDLE mit LOADING, dann BUFFERING und PLAYING; Stelle, Spuren und Fortschritt; Pause und Sprung auf beiden Wegen', async (t) => {
  const item = (Id) => ({ Id, Name: `Film ${Id}`, RunTimeTicks: 6000 * TICKS, MediaSources: [{ Id: `${Id}-hd`, DefaultAudioStreamIndex: 1, DefaultSubtitleStreamIndex: -1 }] });
  const { fake, ch } = await connect(t, { fake: { item } });
  const { transportId } = await launch(ch);
  assert.deepEqual((await ch.request(NS.media, { type: 'GET_STATUS' }, transportId)).status, [], 'noch nichts geladen');
  ch.log.length = 0;
  ch.send(JELLYFIN, command('PlayNow', { items: [{ Id: 'a' }], startIndex: 0, startPositionTicks: 90 * TICKS, mediaSourceId: 'a-hd', audioStreamIndex: 2, subtitleStreamIndex: 4 }), transportId);
  await until(() => states(ch).includes('PLAYING'), 'spielt');
  assert.deepEqual(states(ch), ['IDLE/LOADING', 'BUFFERING', 'BUFFERING', 'BUFFERING', 'PLAYING']);
  assert.deepEqual(statusOf(ch).map((s) => !!s.media), [true, false, true, false, false], 'media nur in manchen Meldungen');
  const { customData, duration } = statusOf(ch)[0].media;
  assert.deepEqual([customData.itemId, customData.mediaSourceId, customData.audioStreamIndex, customData.subtitleStreamIndex, customData.startPositionTicks, duration], ['a', 'a-hd', 2, 4, 90 * TICKS, 6000]);
  await until(() => bus(ch).filter((b) => b.type === 'playbackprogress').length >= 3, 'Fortschritt');
  const { PlayState } = bus(ch).at(-1).data;
  assert.ok(PlayState.PositionTicks > 90 * TICKS && PlayState.PositionTicks < 95 * TICKS, String(PlayState.PositionTicks));
  assert.deepEqual([PlayState.AudioStreamIndex, PlayState.SubtitleStreamIndex, PlayState.IsPaused], [2, 4, false]);
  ch.send(JELLYFIN, command('Pause', {}), transportId);
  await until(() => fake.media.state === 'PAUSED', 'Pause');
  const { mediaSessionId } = statusOf(ch).at(-1);
  const sought = await ch.request(NS.media, { type: 'SEEK', mediaSessionId, currentTime: 300 }, transportId);
  assert.deepEqual([sought.status[0].playerState, sought.status[0].currentTime], ['PAUSED', 300]);
  assert.equal((await ch.request(NS.media, { type: 'PLAY', mediaSessionId }, transportId)).status[0].playerState, 'PLAYING');
  assert.equal((await ch.request(NS.media, { type: 'PLAY', mediaSessionId: 99 }, transportId)).type, 'INVALID_REQUEST');
  assert.equal(fake.commands[0].accessToken, 'geheim');
});

test('Warteschlange, Spurwechsel und neues PlayNow: Mediensitzungen und ihre Enden wie beim echten Empfänger', async (t) => {
  const item = (Id) => ({ Id, Name: Id, RunTimeTicks: 600 * TICKS, MediaSources: [{ Id, DefaultAudioStreamIndex: 1, MediaStreams: [{ Type: 'Subtitle', Index: 4, IsTextSubtitleStream: true }, { Type: 'Subtitle', Index: 5, IsTextSubtitleStream: false }] }] });
  const { fake, ch } = await connect(t, { fake: { item } });
  const { transportId } = await launch(ch);
  const settled = async (what, act) => {
    ch.log.length = 0;
    act();
    await until(() => states(ch).at(-1) === 'PLAYING', what);
    return states(ch);
  };
  await settled('erster Titel', () => ch.send(JELLYFIN, command('PlayNow', { items: [{ Id: 'a' }, { Id: 'b' }], startPositionTicks: 0, audioStreamIndex: 1, subtitleStreamIndex: -1 }), transportId));
  fake.seek(100);
  fake.pause(true);
  await until(() => states(ch).at(-1) === 'PAUSED', 'Pause');
  const audio = await settled('Ton', () => ch.send(JELLYFIN, command('SetAudioStreamIndex', { index: 2 }), transportId));
  assert.equal(audio[0], 'IDLE/INTERRUPTED/LOADING');
  assert.deepEqual([fake.media.session, fake.media.info.customData.audioStreamIndex, Math.floor(fake.position)], [2, 2, 100], 'neue Mediensitzung an derselben Stelle, die Pause ist weg');
  assert.ok(!bus(ch).some((b) => b.type === 'playbackstop'));
  assert.deepEqual(await settled('Textspur', () => ch.send(JELLYFIN, command('SetSubtitleStreamIndex', { index: 4 }), transportId)), ['PLAYING'], 'Text: ohne neu zu laden');
  assert.deepEqual([statusOf(ch)[0].activeTrackIds, fake.media.info.customData.subtitleStreamIndex], [[4], -1]);
  const edit = async (activeTrackIds) => (await ch.request(NS.media, { type: 'EDIT_TRACKS_INFO', mediaSessionId: fake.media.session, activeTrackIds }, transportId)).status[0].activeTrackIds;
  assert.deepEqual([await edit([]), await edit([4])], [[], [4]]);
  assert.equal((await settled('Bildspur', () => ch.send(JELLYFIN, command('SetSubtitleStreamIndex', { index: 5 }), transportId)))[0], 'IDLE/INTERRUPTED/LOADING', 'eingebrannt: lädt neu');
  assert.deepEqual(statusOf(ch).at(-1).activeTrackIds, [4], 'die Textspur bleibt dabei an');
  const next = await settled('nächste Folge', () => fake.finish());
  assert.deepEqual(next.slice(0, 2), ['IDLE/FINISHED', 'IDLE/LOADING']);
  assert.deepEqual([fake.media.info.customData.itemId, fake.media.info.customData.audioStreamIndex, fake.media.info.customData.subtitleStreamIndex], ['b', 1, undefined], 'weitere Titel beginnen von vorn mit den Spuren des Servers');
  const again = await settled('neues PlayNow', () => ch.send(JELLYFIN, command('PlayNow', { items: [{ Id: 'c' }] }), transportId));
  assert.deepEqual(again.slice(0, 2), ['IDLE/CANCELLED', 'IDLE/LOADING']);
  assert.ok(bus(ch).some((b) => b.type === 'playbackstop'));
  // Mitten im Laden überholt: kein IDLE für den alten, und das verspätete playbackstop nennt schon den neuen Titel
  fake.stop();
  fake.timings.load = 60;
  ch.send(JELLYFIN, command('PlayNow', { items: [{ Id: 'a' }] }), transportId);
  await until(() => states(ch).at(-1) === 'IDLE/LOADING', 'lädt');
  const overtaken = await settled('überholt', () => ch.send(JELLYFIN, command('PlayNow', { items: [{ Id: 'b' }] }), transportId));
  assert.deepEqual(overtaken, ['IDLE/LOADING', 'BUFFERING', 'BUFFERING', 'BUFFERING', 'PLAYING']);
  assert.deepEqual(bus(ch).slice(0, 1).map((b) => [b.type, b.data.ItemId]), [['playbackstop', 'b']]);
  ch.log.length = 0;
  fake.finish();
  await until(() => states(ch).length === 1, 'zu Ende');
  await wait(30);
  assert.deepEqual(states(ch), ['IDLE/FINISHED']);
  // Meldungen von eben (playbackprogress alle 40 ms) können noch unterwegs gewesen sein; ab dem Ende steht die Folge fest
  const end = ch.log.map((m) => m.payload).slice(ch.log.findIndex((m) => m.payload.type === 'playbackstop'));
  assert.deepEqual(end.map((p) => p.type), ['playbackstop', 'RECEIVER_STATUS', 'MEDIA_STATUS']);
  assert.equal(end[0].data.ItemId, '', 'das natürliche Ende nennt keinen Titel');
  assert.deepEqual((await ch.request(NS.media, { type: 'GET_STATUS' }, transportId)).status, []);
});

test('Fehler beim Abspielen: Verbindungsfehler, Titel geht nicht, Server nicht erreichbar (keine Meldung), unvollständige Nachricht', async (t) => {
  const { fake, ch } = await connect(t);
  const { transportId } = await launch(ch);
  const play = async (messages) => {
    ch.log.length = 0;
    ch.send(JELLYFIN, command('PlayNow', { items: [{ Id: 'a' }] }), transportId);
    await until(() => bus(ch).length >= messages, 'Meldungen');
    return [states(ch), bus(ch).map((b) => [b.type, b.message])];
  };
  fake.failure = 'connection';
  assert.deepEqual(await play(2), [[], [['connectionerror', ''], ['playbackerror', 'NoCompatibleStream']]]);
  fake.failure = 'NotAllowed';
  assert.deepEqual(await play(1), [[], [['playbackerror', 'NotAllowed']]]);
  fake.unreachable = true;
  await play(0);
  await wait(50);
  assert.deepEqual([states(ch), bus(ch)], [[], []]);
  ch.send(JELLYFIN, { ...command('PlayNow', {}), accessToken: '' }, transportId);
  await until(() => bus(ch).at(-1)?.type === 'error', 'unvollständig');
  Object.assign(fake, { failure: null, unreachable: false });
  await play(3);
  fake.failure = 'connection';
  ch.send(JELLYFIN, command('SetAudioStreamIndex', { index: 2 }), transportId);
  await until(() => bus(ch).some((b) => b.type === 'playbackerror'), 'Spurwechsel scheitert');
  assert.equal(fake.media.state, 'PLAYING', 'was läuft, läuft weiter');
  fake.breakOff();
  await until(() => states(ch).at(-1) === 'IDLE/ERROR', 'abgebrochen');
  assert.ok(ch.log.some((m) => m.payload.type === 'ERROR'));
});

test('Zweiter Absender, andere App, Lautstärke: jeder hört den Stand, eigene Meldungen nur der letzte Sprecher', async (t) => {
  const { fake, ch, join } = await connect(t);
  const { transportId } = await launch(ch);
  // Unter Node haben alle Kanäle eines Programmlaufs dieselbe Kennung; der zweite Absender ist deshalb einer mit eigener
  const other = join();
  await other.open();
  const say = (namespace, payload, destination) => other._write('sender-fremd', destination, namespace, payload);
  say(NS.connection, { type: 'CONNECT' }, 'receiver-0');
  say(NS.connection, { type: 'CONNECT' }, transportId);
  ch.send(JELLYFIN, command('PlayNow', { items: [{ Id: 'a' }] }), transportId);
  await until(() => states(ch).at(-1) === 'PLAYING' && states(other).at(-1) === 'PLAYING', 'beide sehen den Stand');
  assert.deepEqual(bus(other), []);
  say(JELLYFIN, command('Pause', {}), transportId);
  await until(() => bus(other).length > 0, 'der andere spricht');
  await until(() => states(ch).at(-1) === 'PAUSED', 'Pause bei beiden');
  const { status } = await ch.request(NS.receiver, { type: 'SET_VOLUME', volume: { level: 0.3 } });
  assert.equal(status.volume.level, 0.3);
  fake.volume.controlType = 'fixed';
  assert.equal((await ch.request(NS.receiver, { type: 'SET_VOLUME', volume: { muted: true } })).status.volume.muted, false);
  await until(() => other.log.some((m) => m.payload.status?.volume?.level === 0.3), 'Lautstärke bei allen');
  ch.log.length = 0;
  fake.takeOver('YouTube');
  await until(() => ch.log.length === 2, 'andere App');
  assert.deepEqual(ch.log.map((m) => [m.source, m.payload.type]), [[transportId, 'CLOSE'], ['receiver-0', 'RECEIVER_STATUS']], 'die App endet, die Verbindung zum Gerät nicht');
  assert.equal(ch.log[1].payload.status.applications[0].displayName, 'YouTube');
  assert.equal('closed' in ch, false);
  ch.join(transportId);
  await until(() => ch.log.at(-1).payload.type === 'CLOSE' && ch.log.length === 3, 'die alte App gibt es nicht mehr');
  assert.equal((await ch.request(NS.receiver, { type: 'STOP', sessionId: 'alt' })).reason, 'INVALID_SESSION_ID');
  assert.equal((await ch.request(NS.receiver, { type: 'STOP', sessionId: fake.app.sessionId })).status.applications[0].isIdleScreen, true);
});

test('Fremde Sitzung: ein anderer hat gestartet; wir sehen den Stand und steuern über den Medien-Namensraum, seine Meldungen hören wir nicht', async (t) => {
  const { fake, ch } = await connect(t);
  fake.other('PlayNow', { items: [{ Id: 'fremder-film' }], startPositionTicks: 0 });
  await until(() => fake.media?.state === 'PLAYING', 'läuft dort');
  const { status } = await ch.request(NS.receiver, { type: 'GET_STATUS' });
  const { transportId } = status.applications[0];
  ch.join(transportId);
  const [media] = (await ch.request(NS.media, { type: 'GET_STATUS' }, transportId)).status;
  assert.deepEqual([media.playerState, media.media.customData.itemId], ['PLAYING', 'fremder-film']);
  assert.equal((await ch.request(NS.media, { type: 'PAUSE', mediaSessionId: media.mediaSessionId }, transportId)).status[0].playerState, 'PAUSED');
  fake.other('Unpause');
  await until(() => states(ch).at(-1) === 'PLAYING', 'der andere lässt weiterlaufen');
  assert.deepEqual(bus(ch), []);
});

test('Wer sich bei der App nicht gemeldet hat, bekommt von ihr nichts', async (t) => {
  const { fake, ch } = await connect(t);
  await ch.request(NS.receiver, { type: 'LAUNCH', appId: APP });
  await assert.rejects(ch.request(NS.media, { type: 'GET_STATUS' }, fake.app.transportId, { timeout: 30 }), code('TIMEOUT'));
});
