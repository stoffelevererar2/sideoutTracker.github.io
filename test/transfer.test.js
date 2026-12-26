import test from 'node:test';
import assert from 'node:assert/strict';
import { replay, computeStats } from '../core.js';
import {
  PREFIX, MAX_CHUNK, HOW_CODES, base45Encode, base45Decode, crc16, packMatch, unpackMatch, toParts, PartCollector,
} from '../transfer.js';
import { HOW } from '../core.js';

const text = (s) => new TextEncoder().encode(s);
const T0 = 1798200000000;

// The same match, and the same expected texts, are in the watch's tests
// (TransferTest.kt). If one side changes the format, its test fails.
const sample = {
  startedAt: T0,
  finishedAt: T0 + 1834499,
  askReceiver: true,
  rules: { bestOf: 1, setPoints: 15, deciderPoints: 15, switchEvery: 5, deciderSwitchEvery: 5 },
  events: [
    { t: 'set', first: 'them', server: 1 },
    { t: 'rally', w: 'us', how: 'KILL', at: T0 + 12000, rcv: 1 },
    { t: 'rally', w: 'us', how: 'ACE', at: T0 + 30400 },
    { t: 'rally', w: 'them', how: 'THEIR_KILL', at: T0 + 51500 },
    { t: 'rally', w: 'them', how: 'ACED', at: T0 + 250000, rcv: 0 },
    { t: 'swap' },
    { t: 'rally', w: 'us', how: 'THEIR_SERVE_ERROR', at: T0 + 262000, rcv: 0 },
    { t: 'rally', w: 'them', how: 'UNKNOWN', at: T0 + 262000 },
    { t: 'end' },
  ],
};
const SAMPLE_HEX = '010301a2ad127e00010f0f0505aa0e13a80c8112c516dbc60101990cc00000';
const SAMPLE_ONE = ['SO1:O7P100Y50D90Q*L -F160K+1AW03Z10BLCEG9-OCZRW50UFJCCO00'];
const SAMPLE_THREE = ['SO1:O7P300Y50D90Q*L -F160F0', 'SO1:O7PY50PS0JML$L26Q1ZG2M0', 'SO1:O7PKB0CZRW50UFJCCO00'];

test('Base45 and the checksum match their published examples', () => {
  assert.equal(base45Encode(text('AB')), 'BB8');
  assert.equal(base45Encode(text('Hello!!')), '%69 VD92EX0');
  assert.equal(base45Encode(text('base-45')), 'UJCLQE7W581');
  assert.deepEqual([...base45Decode('%69 VD92EX0')], [...text('Hello!!')]);
  assert.equal(base45Decode('abc'), null); // lower case is not in the alphabet
  assert.equal(base45Decode(':::'), null); // more than two bytes can hold
  assert.equal(base45Decode('A'), null);
  assert.equal(crc16(text('123456789')), 0x29b1);
});

test('every reason for a rally has a place in the format', () => {
  assert.deepEqual([...HOW_CODES].sort(), Object.keys(HOW).sort());
  assert.equal(HOW_CODES.length <= 16, true);
});

test('a match packs to the agreed bytes and texts', () => {
  const bytes = packMatch(sample);
  assert.equal(Buffer.from(bytes).toString('hex'), SAMPLE_HEX);
  assert.deepEqual(toParts(bytes), SAMPLE_ONE);
  assert.deepEqual(toParts(bytes, 12), SAMPLE_THREE);
});

test('a packed match comes back the same, with times in whole seconds', () => {
  const m = unpackMatch(packMatch(sample));
  assert.equal(m.id, `watch-${T0}`);
  assert.equal(m.source, 'watch');
  assert.equal(m.startedAt, T0);
  assert.equal(m.finishedAt, T0 + 1834000);
  assert.equal(m.askReceiver, true);
  assert.deepEqual(m.rules, sample.rules);
  assert.deepEqual(m.events, [
    { t: 'set', first: 'them', server: 1 },
    { t: 'rally', w: 'us', how: 'KILL', at: T0 + 12000, rcv: 1 },
    { t: 'rally', w: 'us', how: 'ACE', at: T0 + 30000 },
    { t: 'rally', w: 'them', how: 'THEIR_KILL', at: T0 + 52000 },
    { t: 'rally', w: 'them', how: 'ACED', at: T0 + 250000, rcv: 0 },
    { t: 'swap' },
    { t: 'rally', w: 'us', how: 'THEIR_SERVE_ERROR', at: T0 + 262000, rcv: 0 },
    { t: 'rally', w: 'them', how: 'UNKNOWN', at: T0 + 262000 },
    { t: 'end' },
  ]);
  // An unfinished match has no finish time.
  assert.equal(unpackMatch(packMatch({ ...sample, finishedAt: null })).finishedAt, null);
  assert.equal(unpackMatch(packMatch({ ...sample, askReceiver: false })).askReceiver, false);
});

// A full three-set match with every kind of rally in it.
function longMatch() {
  const hows = { 'us/us': ['ACE', 'BLOCK', 'DEFENSE', 'THEIR_ERROR'], 'us/them': ['THEIR_KILL', 'SERVE_ERROR', 'TRANSITION_ERROR'],
    'them/us': ['KILL', 'THEIR_SERVE_ERROR', 'RALLY_WIN'], 'them/them': ['ACED', 'BLOCKED', 'ATTACK_ERROR', 'THEIR_DEFENSE'] };
  const events = [];
  let at = T0;
  let n = 0;
  for (const [first, winners] of [['us', 'ut'], ['them', 'tu'], ['us', 'ut']]) {
    events.push({ t: 'set', first, server: n % 2 });
    let serving = first;
    for (let i = 0; ; i++) {
      const s = replay(events);
      if (s.phase !== 'playing') break;
      // Mostly alternate, with a lean so that sets end; deuce sets get long.
      const w = (i * 7 + n) % 5 < 2 ? (winners[0] === 'u' ? 'us' : 'them') : i % 2 ? 'us' : 'them';
      const list = hows[`${serving}/${w}`];
      const e = { t: 'rally', w, how: i % 9 === 8 ? 'UNKNOWN' : list[i % list.length], at: (at += 9000 + (i % 7) * 3500) };
      if (serving === 'them') e.rcv = i % 3 === 0 ? 1 : 0;
      events.push(e);
      serving = w;
      n++;
    }
  }
  return { startedAt: T0, finishedAt: at + 4000, askReceiver: true, rules: { bestOf: 3, setPoints: 21, deciderPoints: 15, switchEvery: 7, deciderSwitchEvery: 5 }, events };
}

test('a whole match survives the trip with its stats unchanged', () => {
  const m = longMatch();
  const before = replay(m.events, m.rules);
  assert.equal(before.phase, 'over');
  assert.equal(before.rallies.length > 80, true);

  const bytes = packMatch(m);
  // About two bytes a rally: this is what keeps the codes small.
  assert.equal(bytes.length < before.rallies.length * 2 + 30, true);

  const back = unpackMatch(bytes);
  const after = replay(back.events, back.rules);
  assert.deepEqual(after.sets, before.sets);
  const a = computeStats(after.rallies);
  const b = computeStats(before.rallies);
  assert.deepEqual(a.how, b.how);
  assert.deepEqual(a.receivers, b.receivers);
  assert.deepEqual(a.servers, b.servers);
  assert.equal(a.sideoutPct, b.sideoutPct);
  assert.equal(a.playedSec, b.playedSec);
});

test('parts can arrive in any order, repeated, and are put together', () => {
  const bytes = packMatch(longMatch());
  const parts = toParts(bytes);
  assert.equal(parts.length >= 2, true);
  for (const p of parts) {
    assert.equal(p.startsWith(PREFIX), true);
    // 154 characters is what a version 5 code holds.
    assert.equal(p.length <= 154, true);
    assert.match(p, /^[0-9A-Z $%*+\-./:]+$/);
  }
  // Parts are close to equal in size, so no code is denser than it has to be.
  const sizes = parts.map((p) => p.length);
  assert.equal(Math.max(...sizes) - Math.min(...sizes) <= 3, true);

  const c = new PartCollector();
  const order = [...parts.keys()].reverse();
  let last;
  for (const i of [order[0], order[0], ...order]) {
    last = c.add(parts[i]);
    assert.equal(last.ok, true);
  }
  assert.equal(c.add(parts[order[0]]).fresh, false);
  assert.equal(last.have, parts.length);
  assert.deepEqual([...last.bytes], [...bytes]);
  assert.deepEqual(unpackMatch(last.bytes).events.length, longMatch().events.length);
});

test('the collector ignores other codes and starts over for another match', () => {
  const c = new PartCollector();
  for (const junk of ['https://example.com', '', 'SO1:', 'SO1:abc', 'SO2:O7P100', null, 'SO1:O7P']) {
    assert.deepEqual(c.add(junk), { ok: false });
  }
  const a = toParts(packMatch(longMatch()), 60);
  const b = toParts(packMatch(sample), 12);
  assert.equal(c.add(a[0]).have, 1);
  assert.equal(c.add(a[1]).have, 2);
  // The watch now shows another match: what was collected is dropped.
  const first = c.add(b[2]);
  assert.deepEqual([first.have, first.count, first.bytes], [1, 3, null]);
  c.add(b[0]);
  assert.deepEqual([...c.add(b[1]).bytes], [...packMatch(sample)]);
  // The same match cut into a different number of parts also starts over.
  assert.equal(c.add(toParts(packMatch(sample), 20)[0]).have, 1);
});

test('damaged or foreign bytes are refused', () => {
  const bytes = packMatch(sample);
  assert.equal(unpackMatch(null), null);
  assert.equal(unpackMatch(bytes.subarray(0, 8)), null);
  assert.equal(unpackMatch(Uint8Array.from([2, ...bytes.subarray(1)])), null); // a newer format
  assert.equal(unpackMatch(Uint8Array.from([...bytes, 0x7f])), null); // not an event
  assert.equal(unpackMatch(Uint8Array.from([...bytes, 0x8f, 0])), null); // a reason that does not exist
  assert.equal(unpackMatch(Uint8Array.from([...bytes, 0x81])), null); // a rally cut off before its time

  // A part whose checksum does not fit the bytes is not accepted.
  const c = new PartCollector();
  const [p] = toParts(bytes);
  const tampered = PREFIX + base45Encode(Uint8Array.from([...base45Decode(p.slice(PREFIX.length)).subarray(0, 10), 9, 9, 9]));
  assert.deepEqual(c.add(tampered), { ok: false });
  assert.equal(c.have, 0);
  assert.equal(MAX_CHUNK, 96);
});
