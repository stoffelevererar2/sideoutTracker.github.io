// Beach volleyball rules and stats, with no browser dependencies.
// The watch app has the same logic in Kotlin (app/src/main/java/app/sideout/core).
// A change to the rules or to the HOW list has to be made in both.

export const US = 'us';
export const THEM = 'them';

const how = (serving, winner, label, hint) => ({ serving, winner, label, hint });

// How a rally ended, seen from our side. Each value belongs to exactly one
// situation (who served, who won). Within a situation the most common ending
// comes first.
export const HOW = Object.freeze({
  ACE: how(US, US, 'Ace', 'Serve not returned'),
  BLOCK: how(US, US, 'Block', 'We stuffed their attack'),
  DEFENSE: how(US, US, 'Defense', 'We dug it and scored'),
  THEIR_ERROR: how(US, US, 'Their error', 'They hit out or faulted'),

  THEIR_KILL: how(US, THEM, 'Their kill', 'They scored'),
  SERVE_ERROR: how(US, THEM, 'Serve error', 'Our serve out or in the net'),
  TRANSITION_ERROR: how(US, THEM, 'Our error', 'We gave it away in the rally'),

  KILL: how(THEM, US, 'Kill', 'Scored on our first attack'),
  THEIR_SERVE_ERROR: how(THEM, US, 'Their serve error', 'Free point'),
  RALLY_WIN: how(THEM, US, 'Rally win', 'Won it later in the rally'),

  ACED: how(THEM, THEM, 'Aced', 'Could not return the serve'),
  BLOCKED: how(THEM, THEM, 'Blocked', 'They stuffed our attack'),
  ATTACK_ERROR: how(THEM, THEM, 'Our error', 'Hit out, net or fault'),
  THEIR_DEFENSE: how(THEM, THEM, 'Their defense', 'They dug it and scored'),

  UNKNOWN: how(null, null, 'Not recorded', ''),
});

export const optionsFor = (serving, winner) =>
  Object.keys(HOW).filter((k) => HOW[k].serving === serving && HOW[k].winner === winner);

export const DEFAULT_RULES = Object.freeze({
  bestOf: 3,
  setPoints: 21,
  deciderPoints: 15,
  switchEvery: 7,
  deciderSwitchEvery: 5,
});

export const PHASE = Object.freeze({ BETWEEN_SETS: 'between', PLAYING: 'playing', MATCH_OVER: 'over' });

const initialState = () => ({
  phase: PHASE.BETWEEN_SETS,
  set: 0,
  us: 0,
  them: 0,
  setsUs: 0,
  setsThem: 0,
  serving: US,
  ourServer: 0, // who serves for us now, or next time we get the serve: 0 me, 1 partner
  weHaveServed: false,
  switchSides: false, // true right after a rally that calls for a side switch
  sets: [],
  rallies: [],
});

// Events, the only thing a match stores:
//   { t: 'set', first: 'us' | 'them', server: 0 | 1 }   start a set
//   { t: 'rally', w: 'us' | 'them', how, at, start, rcv }  one finished rally;
//       rcv is optional: which of us received their serve, 0 me, 1 partner
//   { t: 'swap' }                                       correct which of us serves
//   { t: 'end' }                                        end the set at this score
// Undo is "drop the last event and replay".
export function replay(events, rules) {
  const r = { ...DEFAULT_RULES, ...rules };
  return events.reduce((s, e) => step(s, e, r), initialState());
}

const isDecider = (set, rules) => rules.bestOf > 1 && set === rules.bestOf;

export const targetFor = (set, rules = DEFAULT_RULES) =>
  isDecider(set, rules) ? rules.deciderPoints : rules.setPoints;

const leader = (s) => (s.us > s.them ? US : s.them > s.us ? THEM : null);

export function step(s, e, rules = DEFAULT_RULES) {
  switch (e && e.t) {
    case 'set':
      if (s.phase !== PHASE.BETWEEN_SETS) return s;
      return {
        ...s,
        phase: PHASE.PLAYING,
        set: s.set + 1,
        us: 0,
        them: 0,
        serving: e.first === THEM ? THEM : US,
        ourServer: e.server === 1 ? 1 : 0,
        weHaveServed: e.first !== THEM,
        switchSides: false,
      };
    case 'rally':
      return s.phase === PHASE.PLAYING ? playRally(s, e, rules) : s;
    case 'swap':
      return s.phase === PHASE.PLAYING ? { ...s, ourServer: 1 - s.ourServer, switchSides: false } : s;
    case 'end':
      return s.phase === PHASE.PLAYING ? closeSet(s, leader(s), rules) : s;
    default:
      return s;
  }
}

function playRally(s, e, rules) {
  const winner = e.w === THEM ? THEM : US;
  const us = s.us + (winner === US ? 1 : 0);
  const them = s.them + (winner === THEM ? 1 : 0);
  // A reason that does not fit who served and who won is dropped, not trusted.
  const h = HOW[e.how];
  const reason = h && h.serving === s.serving && h.winner === winner ? e.how : 'UNKNOWN';
  const played = {
    set: s.set,
    serving: s.serving,
    server: s.serving === US ? s.ourServer : null,
    // Which of us received their serve, when that was recorded. A serve that
    // never came over was not received by anyone.
    receiver:
      s.serving === THEM && reason !== 'THEIR_SERVE_ERROR' && (e.rcv === 0 || e.rcv === 1) ? e.rcv : null,
    winner,
    how: reason,
    usAfter: us,
    themAfter: them,
    endedAt: Number(e.at) || 0,
    startedAt: e.start == null ? null : Number(e.start) || null,
  };
  // Our server alternates each time we win the serve back, but not the first
  // time we get it in a set: then the chosen first server starts.
  let { ourServer, weHaveServed } = s;
  if (s.serving === THEM && winner === US) {
    if (weHaveServed) ourServer = 1 - ourServer;
    weHaveServed = true;
  }
  const next = { ...s, us, them, serving: winner, ourServer, weHaveServed, rallies: [...s.rallies, played] };
  const target = targetFor(s.set, rules);
  if (us >= target && us - them >= 2) return closeSet(next, US, rules);
  if (them >= target && them - us >= 2) return closeSet(next, THEM, rules);
  const every = isDecider(s.set, rules) ? rules.deciderSwitchEvery : rules.switchEvery;
  return { ...next, switchSides: (us + them) % every === 0 };
}

function closeSet(s, winner, rules) {
  const setsUs = s.setsUs + (winner === US ? 1 : 0);
  const setsThem = s.setsThem + (winner === THEM ? 1 : 0);
  const needed = Math.floor(rules.bestOf / 2) + 1;
  const over = setsUs >= needed || setsThem >= needed || s.set >= rules.bestOf;
  return {
    ...s,
    phase: over ? PHASE.MATCH_OVER : PHASE.BETWEEN_SETS,
    setsUs,
    setsThem,
    switchSides: false,
    sets: [...s.sets, { number: s.set, us: s.us, them: s.them, winner }],
  };
}

export const pct = (n, of) => (of > 0 ? Math.round((n * 100) / of) : null);

// Stats for the whole match, or for one set when `set` is given.
export function computeStats(all, set = null) {
  const rs = set == null ? all : all.filter((r) => r.set === set);
  const how = {};
  const unknown = {}; // rallies with no reason, keyed "<serving>_<winner>"
  const servers = [0, 1].map(() => ({ serves: 0, won: 0, aces: 0, errors: 0 }));
  const receivers = [0, 1].map(() => ({ receives: 0, won: 0, kills: 0, aced: 0 }));
  let receives = 0, receivesWon = 0, serves = 0, servesWon = 0;
  let bestRunUs = 0, bestRunThem = 0, run = 0, runTeam = null, runSet = -1;
  let gapSum = 0, gaps = 0, prev = null, played = 0;

  for (const r of rs) {
    how[r.how] = (how[r.how] || 0) + 1;
    if (r.how === 'UNKNOWN') {
      const k = `${r.serving}_${r.winner}`;
      unknown[k] = (unknown[k] || 0) + 1;
    }
    if (r.serving === THEM) {
      receives++;
      if (r.winner === US) receivesWon++;
      if (r.receiver != null) {
        const rc = receivers[r.receiver === 1 ? 1 : 0];
        rc.receives++;
        if (r.winner === US) rc.won++;
        if (r.how === 'KILL') rc.kills++;
        if (r.how === 'ACED') rc.aced++;
      }
    } else {
      serves++;
      if (r.winner === US) servesWon++;
      const sv = servers[r.server === 1 ? 1 : 0];
      sv.serves++;
      if (r.winner === US) sv.won++;
      if (r.how === 'ACE') sv.aces++;
      if (r.how === 'SERVE_ERROR') sv.errors++;
    }
    // A run does not carry over from one set to the next.
    if (r.winner !== runTeam || r.set !== runSet) run = 0;
    run++;
    runTeam = r.winner;
    runSet = r.set;
    if (r.winner === US) bestRunUs = Math.max(bestRunUs, run);
    else bestRunThem = Math.max(bestRunThem, run);

    if (prev && prev.set === r.set && prev.endedAt > 0 && r.endedAt > prev.endedAt) {
      gapSum += r.endedAt - prev.endedAt;
      gaps++;
      played += r.endedAt - prev.endedAt;
    }
    prev = r;
  }

  const count = (k) => how[k] || 0;
  const inPlay = receives - count('THEIR_SERVE_ERROR');
  // Endings that can only happen after the first attack was kept in play.
  const longWon = count('DEFENSE') + count('RALLY_WIN');
  const longLost = count('THEIR_DEFENSE') + count('TRANSITION_ERROR');
  return {
    rallies: rs.length,
    receives,
    receivesWon,
    serves,
    servesWon,
    how,
    unknown,
    unknownTotal: count('UNKNOWN'),
    count,
    sideoutPct: pct(receivesWon, receives), // their serve errors count as sideouts
    breakPct: pct(servesWon, serves),
    inPlay,
    firstBallPct: pct(count('KILL'), inPlay),
    longWon,
    longLost,
    bestRunUs,
    bestRunThem,
    servers: servers.map((s) => ({ ...s, breakPct: pct(s.won, s.serves) })),
    // Sideout per player: the serves each of us received, where that was recorded.
    receivers: receivers.map((r) => ({ ...r, sideoutPct: pct(r.won, r.receives) })),
    receiversKnown: receivers[0].receives + receivers[1].receives,
    avgCycleSec: gaps ? Math.round(gapSum / gaps / 1000) : null, // rally plus the break after it
    playedSec: Math.round(played / 1000),
  };
}

const plural = (n, one, many) => `${n} ${n === 1 ? one : many}`;

// The single biggest entry, or null when the lead is shared.
function top(st, keys) {
  const ranked = keys.map((k) => [k, st.count(k)]).sort((a, b) => b[1] - a[1]);
  if (!ranked[0][1] || (ranked[1] && ranked[1][1] === ranked[0][1])) return null;
  return ranked[0];
}

// Plain-language conclusions. Each one needs enough rallies behind it to mean something.
export function insights(st, names = { me: 'Me', partner: 'Partner' }) {
  const out = [];

  if (st.receives >= 5 && st.serves >= 5) {
    const theirs = 100 - st.breakPct;
    const verdict =
      st.sideoutPct > theirs ? 'You sided out better than they did.'
      : st.sideoutPct < theirs ? 'They sided out better than you did.'
      : 'Both teams sided out equally often.';
    out.push(`You sided out ${st.sideoutPct}% of their serves and they sided out ${theirs}% of yours. ${verdict}`);
  }

  const aces = st.count('ACE');
  const errs = st.count('SERVE_ERROR');
  if (st.serves >= 5 && aces + errs > 0) {
    const tally = `${plural(aces, 'ace', 'aces')} against ${plural(errs, 'serve error', 'serve errors')}`;
    out.push(errs > aces ? `Serving cost you points: ${tally}.` : aces > errs ? `Serving paid off: ${tally}.` : `Serving broke even: ${tally}.`);
  }

  if (st.servesWon >= 3) {
    const t = top(st, ['ACE', 'BLOCK', 'DEFENSE', 'THEIR_ERROR']);
    const word = { ACE: 'aces', BLOCK: 'blocks', DEFENSE: 'defense', THEIR_ERROR: 'their errors' };
    if (t) out.push(`Most of your points on serve came from ${word[t[0]]} (${t[1]} of ${st.servesWon}).`);
  }

  const failed = st.receives - st.receivesWon;
  if (failed >= 3) {
    const t = top(st, ['ACED', 'BLOCKED', 'ATTACK_ERROR', 'THEIR_DEFENSE']);
    const word = { ACED: 'being aced', BLOCKED: 'getting blocked', ATTACK_ERROR: 'your own errors', THEIR_DEFENSE: 'their defense' };
    if (t) out.push(`When you failed to side out, it was mostly ${word[t[0]]} (${t[1]} of ${failed}).`);
  }

  if (st.inPlay >= 5) {
    out.push(`First-ball sideout was ${st.firstBallPct}%: ${st.count('KILL')} kills from ${st.inPlay} serves that were in play.`);
  }

  const long = st.longWon + st.longLost;
  if (long >= 4) out.push(`Long rallies: you won ${st.longWon} of ${long}.`);

  const [a, b] = st.servers;
  if (a.serves >= 4 && b.serves >= 4 && Math.abs(a.breakPct - b.breakPct) >= 15) {
    const mine = names.me === 'Me' ? 'Your' : `${names.me}'s`;
    const partners = names.partner === 'Partner' ? "your partner's" : `${names.partner}'s`;
    out.push(`${mine} serve won ${a.breakPct}% of rallies, ${partners} ${b.breakPct}%.`);
  }

  const [ra, rb] = st.receivers;
  const who = (i) =>
    i === 0 ? (names.me === 'Me' ? 'you' : names.me) : names.partner === 'Partner' ? 'your partner' : names.partner;
  if (st.receiversKnown >= 8) {
    const target = ra.receives >= rb.receives ? 0 : 1;
    const n = st.receivers[target].receives;
    if (pct(n, st.receiversKnown) >= 65) out.push(`They served mostly at ${who(target)}: ${n} of ${st.receiversKnown} serves.`);
  }
  if (ra.receives >= 4 && rb.receives >= 4 && Math.abs(ra.sideoutPct - rb.sideoutPct) >= 15) {
    const mine = names.me === 'Me' ? 'Your' : `${names.me}'s`;
    const partners = names.partner === 'Partner' ? "your partner's" : `${names.partner}'s`;
    out.push(`${mine} sideout was ${ra.sideoutPct}% (${ra.won} of ${ra.receives}), ${partners} ${rb.sideoutPct}% (${rb.won} of ${rb.receives}).`);
  }

  if (st.rallies >= 5 && st.unknownTotal / st.rallies > 0.3) {
    out.push(`${st.unknownTotal} of ${st.rallies} rallies have no reason recorded, so the breakdowns are partial.`);
  }
  return out;
}
