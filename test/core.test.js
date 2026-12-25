import test from 'node:test';
import assert from 'node:assert/strict';
import { US, THEM, PHASE, replay, optionsFor, targetFor, computeStats, insights } from '../core.js';

const start = (first = US, server = 0) => ({ t: 'set', first, server });
const us = (how = 'UNKNOWN', at = 0) => ({ t: 'rally', w: US, how, at });
const them = (how = 'UNKNOWN', at = 0) => ({ t: 'rally', w: THEM, how, at });
const points = (w, n) => Array.from({ length: n }, () => ({ t: 'rally', w }));

test('we keep the same server while we keep winning', () => {
  const s = replay([start(US, 0), us(), us()]);
  assert.equal(s.serving, US);
  assert.equal(s.ourServer, 0);
  assert.equal(s.us, 2);
});

test('our server alternates each time we win the serve back', () => {
  const base = [start(US, 0), us(), them()];
  assert.equal(replay(base).serving, THEM);
  const regained = replay([...base, us()]);
  assert.equal(regained.serving, US);
  assert.equal(regained.ourServer, 1);
  assert.equal(replay([...base, us(), them(), us()]).ourServer, 0);
});

test('the chosen first server starts when they serve first', () => {
  const s = replay([start(THEM, 1), them(), us()]);
  assert.equal(s.serving, US);
  assert.equal(s.ourServer, 1);
  assert.equal(s.rallies[0].server, null);
});

test('a set needs a two point lead', () => {
  const at20all = [start(), ...points(THEM, 20), ...points(US, 20)];
  assert.equal(replay([...at20all, us()]).phase, PHASE.PLAYING);
  const won = replay([...at20all, us(), us()]);
  assert.equal(won.phase, PHASE.BETWEEN_SETS);
  assert.equal(won.setsUs, 1);
  assert.deepEqual(won.sets, [{ number: 1, us: 22, them: 20, winner: US }]);
});

test('rallies after a set ends are ignored until the next set starts', () => {
  const s = replay([start(), ...points(US, 21), us()]);
  assert.equal(s.us, 21);
  assert.equal(s.rallies.length, 21);
});

test('the decider is played to fifteen and ends the match', () => {
  const twoSets = [start(), ...points(US, 21), start(THEM), ...points(THEM, 21), start()];
  assert.equal(targetFor(3), 15);
  assert.equal(replay([...twoSets, ...points(US, 14)]).phase, PHASE.PLAYING);
  const done = replay([...twoSets, ...points(US, 15)]);
  assert.equal(done.phase, PHASE.MATCH_OVER);
  assert.equal(done.setsUs, 2);
  assert.equal(done.setsThem, 1);
});

test('the match ends after two straight sets', () => {
  const s = replay([start(), ...points(US, 21), start(THEM), ...points(US, 21)]);
  assert.equal(s.phase, PHASE.MATCH_OVER);
});

test('a one set match is over after that set and is played to the set target', () => {
  const rules = { bestOf: 1, setPoints: 15, switchEvery: 5 };
  assert.equal(replay([start(), ...points(US, 14)], rules).phase, PHASE.PLAYING);
  assert.equal(replay([start(), ...points(US, 15)], rules).phase, PHASE.MATCH_OVER);
});

test('sides switch every seven points and every five in the decider', () => {
  const six = [start(), ...points(US, 3), ...points(THEM, 3)];
  assert.equal(replay(six).switchSides, false);
  assert.equal(replay([...six, us()]).switchSides, true);
  assert.equal(replay([...six, us(), us()]).switchSides, false);
  const decider = [start(), ...points(US, 21), start(THEM), ...points(THEM, 21), start()];
  assert.equal(replay([...decider, ...points(US, 5)]).switchSides, true);
  assert.equal(replay([...decider, ...points(US, 7)]).switchSides, false);
});

test('undo is dropping the last event', () => {
  const events = [start(US, 0), us(), them(), us()];
  const undone = replay(events.slice(0, -1));
  assert.equal(undone.us, 1);
  assert.equal(undone.them, 1);
  assert.equal(undone.serving, THEM);
  assert.equal(undone.ourServer, 0);
});

test('swap corrects our server', () => {
  const s = replay([start(US, 0), { t: 'swap' }, us('ACE')]);
  assert.equal(s.rallies[0].server, 1);
});

test('end closes the set at the current score', () => {
  const s = replay([start(), ...points(US, 8), ...points(THEM, 5), { t: 'end' }]);
  assert.equal(s.phase, PHASE.BETWEEN_SETS);
  assert.deepEqual(s.sets, [{ number: 1, us: 8, them: 5, winner: US }]);
});

test('a reason that does not fit the situation is dropped', () => {
  assert.equal(replay([start(), us('ACED')]).rallies[0].how, 'UNKNOWN');
  assert.equal(replay([start(), us('nonsense')]).rallies[0].how, 'UNKNOWN');
});

test('unknown events and events in the wrong phase change nothing', () => {
  const s = replay([us(), { t: 'bogus' }, null, start(), start()]);
  assert.equal(s.set, 1);
  assert.equal(s.rallies.length, 0);
});

test('options depend on who served and who won', () => {
  assert.deepEqual(optionsFor(US, US), ['ACE', 'BLOCK', 'DEFENSE', 'THEIR_ERROR']);
  assert.equal(optionsFor(THEM, US)[0], 'KILL');
  assert.equal(optionsFor(US, THEM).length, 3);
  assert.equal(optionsFor(THEM, THEM).length, 4);
});

test('stats answer the sideout and break point questions', () => {
  const s = replay([
    start(US, 0),
    us('ACE', 10_000), // I serve, we win
    them('SERVE_ERROR', 30_000), // I serve, we lose
    us('KILL', 50_000), // they serve, we side out
    us('BLOCK', 70_000), // partner serves, we win
    them('THEIR_KILL', 90_000), // partner serves, we lose
    them('ACED', 110_000), // they serve, we lose
    us('THEIR_SERVE_ERROR', 130_000), // they serve, free point
  ]);
  const st = computeStats(s.rallies);
  assert.equal(st.rallies, 7);
  assert.equal(st.receives, 3);
  assert.equal(st.receivesWon, 2);
  assert.equal(st.sideoutPct, 67);
  assert.equal(st.firstBallPct, 50);
  assert.equal(st.serves, 4);
  assert.equal(st.servesWon, 2);
  assert.equal(st.breakPct, 50);
  assert.equal(st.count('ACE'), 1);
  assert.equal(st.count('BLOCK'), 1);
  assert.equal(st.count('DEFENSE'), 0);
  assert.deepEqual(st.servers[0], { serves: 2, won: 1, aces: 1, errors: 1, breakPct: 50 });
  assert.deepEqual(st.servers[1], { serves: 2, won: 1, aces: 0, errors: 0, breakPct: 50 });
  assert.equal(st.bestRunUs, 2);
  assert.equal(st.bestRunThem, 2);
  assert.equal(st.avgCycleSec, 20);
  assert.equal(st.playedSec, 120);
});

test('stats can be limited to one set and are empty-safe', () => {
  const s = replay([start(), ...points(US, 21), start(THEM), them(), us()]);
  const set2 = computeStats(s.rallies, 2);
  assert.equal(set2.rallies, 2);
  assert.equal(set2.receives, 2);
  assert.equal(set2.sideoutPct, 50);
  const none = computeStats([]);
  assert.equal(none.sideoutPct, null);
  assert.equal(none.breakPct, null);
  assert.deepEqual(insights(none), []);
});

test('rallies with no reason are counted per situation', () => {
  const s = replay([start(US), us(), us('ACE'), them(), us()]);
  const st = computeStats(s.rallies);
  assert.equal(st.unknownTotal, 3);
  assert.deepEqual(st.unknown, { us_us: 1, us_them: 1, them_us: 1 });
});

test('long rallies are the endings that need the ball kept in play', () => {
  const s = replay([start(US), us('DEFENSE'), them('TRANSITION_ERROR'), us('RALLY_WIN'), them('THEIR_KILL'), them('THEIR_DEFENSE')]);
  const st = computeStats(s.rallies);
  assert.equal(st.longWon, 2);
  assert.equal(st.longLost, 2);
});

test('the serving comparison reads naturally with default and with real names', () => {
  const events = [start(US, 0)];
  // Service turns alternate me, partner, me, ... I win three rallies on my serve, my partner none.
  events.push(us('ACE'), us('ACE'), them('THEIR_KILL'), us('KILL')); // my turn
  events.push(them('THEIR_KILL'), us('KILL')); // partner's turn
  events.push(us('ACE'), them('THEIR_KILL'), us('KILL')); // mine
  events.push(them('THEIR_KILL'), us('KILL')); // partner's
  events.push(them('THEIR_KILL'), us('KILL')); // mine
  events.push(them('THEIR_KILL'), us('KILL')); // partner's
  events.push(them('THEIR_KILL'), us('KILL')); // mine
  events.push(them('THEIR_KILL')); // partner's
  const st = computeStats(replay(events).rallies);
  assert.deepEqual(st.servers.map((s) => [s.serves, s.won]), [[7, 3], [4, 0]]);
  assert.ok(insights(st).includes("Your serve won 43% of rallies, your partner's 0%."));
  assert.ok(insights(st, { me: 'Anna', partner: 'Bo' }).includes("Anna's serve won 43% of rallies, Bo's 0%."));
});

test('insights compare the two sideout rates and name the main causes', () => {
  const events = [start(US, 0)];
  // We serve 6 times and win 2 (both aces); they serve 6 times and we side out 4.
  events.push(us('ACE'), us('ACE'), them('SERVE_ERROR'));
  events.push(us('KILL'), them('SERVE_ERROR'));
  events.push(us('KILL'), them('THEIR_KILL'));
  events.push(us('KILL'), them('THEIR_KILL'));
  events.push(them('ACED'), them('ACED'), us('RALLY_WIN'));
  const st = computeStats(replay(events).rallies);
  assert.equal(st.serves, 6);
  assert.equal(st.receives, 6);
  const lines = insights(st, { me: 'Anna', partner: 'Bo' });
  assert.match(lines[0], /You sided out 67% of their serves and they sided out 67% of yours\. Both teams/);
  assert.ok(lines.some((l) => l === 'Serving broke even: 2 aces against 2 serve errors.'));
  assert.ok(lines.some((l) => l === 'Most of your points on serve came from aces (2 of 2).') === false);
  assert.ok(lines.some((l) => l.startsWith('First-ball sideout was 50%')));
});

test('every set-start choice gives the right serving team and service order', () => {
  for (const first of [US, THEM]) {
    for (const server of [0, 1]) {
      const other = 1 - server;
      const begun = replay([start(first, server)]);
      assert.equal(begun.phase, PHASE.PLAYING);
      assert.equal(begun.serving, first);
      assert.equal(begun.ourServer, server);

      // The first time the serve is ours, the chosen player serves.
      const ours = first === US ? [start(first, server)] : [start(first, server), us()];
      assert.equal(replay(ours).serving, US);
      assert.equal(replay(ours).ourServer, server);
      // After that we take turns each time we win the serve back.
      assert.equal(replay([...ours, them(), us()]).ourServer, other);
      assert.equal(replay([...ours, them(), us(), them(), us()]).ourServer, server);
    }
  }
});

test('each set starts with its own choices', () => {
  const s = replay([start(US, 0), ...points(US, 21), start(THEM, 1), them(), us(), us()]);
  assert.equal(s.set, 2);
  assert.equal(s.serving, US);
  assert.equal(s.ourServer, 1);
  const set2 = s.rallies.filter((r) => r.set === 2);
  assert.deepEqual(set2.map((r) => r.serving), [THEM, THEM, US]);
  assert.deepEqual(set2.map((r) => r.server), [null, null, 1]);
});

const got = (rcv, w, how = 'UNKNOWN') => ({ t: 'rally', w, how, rcv });

test('the receiver is kept only for serves of theirs that came over', () => {
  const s = replay([
    start(THEM, 0),
    got(1, US, 'KILL'),              // partner received, we won: now we serve
    got(0, US, 'ACE'),               // our serve: a receiver makes no sense here
    got(0, THEM, 'THEIR_KILL'),      // our serve again
    got(0, US, 'THEIR_SERVE_ERROR'), // their serve went out: nobody received
    them(),                          // our serve
    them('ACED'),                    // their serve, receiver not entered
    got(7, THEM, 'ACED'),            // their serve, nonsense receiver
    got(0, THEM, 'ACED'),            // I got aced
  ]);
  assert.deepEqual(s.rallies.map((r) => r.receiver), [1, null, null, null, null, null, null, 0]);
});

test('sideout per player counts only the serves each one received', () => {
  const s = replay([
    start(THEM, 0),
    got(0, US, 'KILL'),        // me: sideout on the first ball
    them('THEIR_KILL'),        // our serve
    got(0, THEM, 'ACED'),      // me: aced
    got(0, US, 'RALLY_WIN'),   // me: sideout later in the rally
    them('SERVE_ERROR'),
    got(1, THEM, 'BLOCKED'),   // partner: lost
    got(1, US, 'KILL'),        // partner: sideout
    them('THEIR_KILL'),
    us('THEIR_SERVE_ERROR'),   // free point, nobody received
    them('THEIR_KILL'),
    them('ACED'),              // receiver not entered
  ]);
  const st = computeStats(s.rallies);
  assert.deepEqual(st.receivers[0], { receives: 3, won: 2, kills: 1, aced: 1, sideoutPct: 67 });
  assert.deepEqual(st.receivers[1], { receives: 2, won: 1, kills: 1, aced: 0, sideoutPct: 50 });
  assert.equal(st.receiversKnown, 5);
  // The team numbers still count every serve of theirs.
  assert.equal(st.receives, 7);
  assert.equal(st.receivesWon, 4);
  assert.equal(st.sideoutPct, 57);

  const none = computeStats(replay([start(THEM, 0), us(), them()]).rallies);
  assert.equal(none.receiversKnown, 0);
  assert.equal(none.receivers[0].sideoutPct, null);
});

test('insights name who they served at and who sided out better', () => {
  const events = [start(THEM, 0)];
  // Ten serves at the partner (4 sideouts) and four at me (all sideouts).
  const give = (rcv, win) => {
    events.push(got(rcv, win ? US : THEM, win ? 'KILL' : 'ACED'));
    if (win) events.push(them('THEIR_KILL')); // hand the serve back to them
  };
  [1, 1, 0, 0, 1, 0, 1, 0, 0, 0].forEach((w) => give(1, w === 1));
  [1, 1, 1, 1].forEach(() => give(0, true));
  const st = computeStats(replay(events).rallies);
  assert.equal(st.receivers[1].receives, 10);
  assert.equal(st.receivers[0].receives, 4);

  const plain = insights(st).join(' | ');
  assert.match(plain, /They served mostly at your partner: 10 of 14 serves\./);
  assert.match(plain, /Your sideout was 100% \(4 of 4\), your partner's 40% \(4 of 10\)\./);

  const named = insights(st, { me: 'Stefan', partner: 'Jonas' }).join(' | ');
  assert.match(named, /They served mostly at Jonas: 10 of 14 serves\./);
  assert.match(named, /Stefan's sideout was 100% \(4 of 4\), Jonas's 40% \(4 of 10\)\./);

  // Nothing is said about receivers when none were recorded.
  const bare = insights(computeStats(replay([start(THEM, 0), ...points(THEM, 12)]).rallies)).join(' | ');
  assert.doesNotMatch(bare, /served mostly|Your sideout was/);
});
