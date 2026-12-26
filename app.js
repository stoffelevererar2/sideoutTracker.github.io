import { US, THEM, HOW, PHASE, replay, optionsFor, computeStats, insights, pct } from './core.js';
import { PartCollector, unpackMatch } from './transfer.js';
import { startScanner } from './scan.js';

const KEY = 'sideout.v1';
const SKIP_MS = 12000; // keep in step with .skipbar in app.css
const GUARD_MS = 250; // taps are ignored this long after a screen change, so a tap cannot fall through
const FLOW_W = 340;
const app = document.getElementById('app');
const toastEl = document.getElementById('toast');

let data = load();
let view = { name: 'home' };
let pending = null; // { winner, at, rcv }: first tap done, reason not chosen yet; rcv is who received, if asked
let sheet = false; // menu open on the tracking screen
let confirming = null; // destructive action waiting for its second tap
let startPick = null; // what is filled in on the set-start screen: { key, first, server }
let skipTimer = 0;
let guardUntil = 0;
let wakeLock = null;
let flowPts = [];
let lastView = '';
let scanner = null; // the running camera on the "From the watch" screen
let scanRun = 0; // goes up each time that screen is opened or left

// ---------- storage ----------

function newId() {
  return 'm' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
}

// Normalises a match from storage or from an imported file. Returns null when it is not one.
function cleanMatch(m) {
  if (!m || typeof m !== 'object' || !Array.isArray(m.events)) return null;
  const name = (v, d) => (typeof v === 'string' && v.trim() ? v.trim().slice(0, 14) : d);
  const num = (v, d, lo, hi) => (Number.isFinite(v) ? Math.min(hi, Math.max(lo, Math.round(v))) : d);
  const r = m.rules || {};
  const n = m.names || {};
  return {
    v: 1,
    id: typeof m.id === 'string' && /^[\w-]{1,40}$/.test(m.id) ? m.id : newId(),
    startedAt: num(m.startedAt, Date.now(), 0, 8.64e15),
    finishedAt: Number.isFinite(m.finishedAt) ? m.finishedAt : null,
    source: m.source === 'watch' ? 'watch' : 'phone',
    names: { me: name(n.me, 'Me'), partner: name(n.partner, 'Partner') },
    // Whether the tracking screen asks who received when they serve. Can change mid-match.
    askReceiver: m.askReceiver === true,
    rules: {
      bestOf: r.bestOf === 1 ? 1 : 3,
      setPoints: num(r.setPoints, 21, 5, 50),
      deciderPoints: num(r.deciderPoints, 15, 5, 50),
      switchEvery: num(r.switchEvery, 7, 1, 50),
      deciderSwitchEvery: num(r.deciderSwitchEvery, 5, 1, 50),
    },
    events: m.events
      .filter((e) => e && typeof e === 'object' && ['set', 'rally', 'swap', 'end'].includes(e.t))
      .slice(0, 2000),
  };
}

function load() {
  const base = { settings: { me: 'Me', partner: 'Partner', bestOf: 3, setPoints: 21, askReceiver: true }, current: null, matches: [] };
  try {
    const raw = JSON.parse(localStorage.getItem(KEY));
    if (raw && typeof raw === 'object') {
      return {
        settings: { ...base.settings, ...(raw.settings || {}) },
        current: cleanMatch(raw.current),
        matches: (Array.isArray(raw.matches) ? raw.matches : []).map(cleanMatch).filter(Boolean),
      };
    }
  } catch {
    // Unreadable storage starts empty rather than blocking the app.
  }
  return base;
}

function save() {
  try {
    localStorage.setItem(KEY, JSON.stringify(data));
  } catch {
    toast('Could not save. Storage is full or blocked.');
  }
}

// ---------- helpers ----------

const esc = (s) =>
  String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
const stateOf = (m) => replay(m.events, m.rules);
const nameOf = (m, i) => esc(i === 1 ? m.names.partner : m.names.me);
const show = (p) => (p == null ? '–' : `${p}%`);
const fmtDate = (t) => new Date(t).toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'short' });
const fmtTime = (t) => new Date(t).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
const tooSoon = () => performance.now() < guardUntil;

function toast(msg) {
  toastEl.textContent = msg;
  toastEl.classList.add('on');
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => toastEl.classList.remove('on'), 2200);
}

function result(m, s) {
  const scores = s.sets.map((x) => `${x.us}–${x.them}`);
  if (s.phase === PHASE.PLAYING && s.us + s.them > 0) scores.push(`${s.us}–${s.them}`);
  const head = m.rules.bestOf > 1 ? `${s.setsUs}–${s.setsThem}` : scores[0] || '0–0';
  return { head, scores: scores.join(', ') };
}

// Keeps the screen on while tracking. Browsers drop the lock when the page is hidden.
async function keepAwake(on) {
  try {
    if (on && !wakeLock && 'wakeLock' in navigator && document.visibilityState === 'visible') {
      wakeLock = await navigator.wakeLock.request('screen');
      wakeLock.addEventListener('release', () => {
        wakeLock = null;
      });
    } else if (!on && wakeLock) {
      const lock = wakeLock;
      wakeLock = null;
      await lock.release();
    }
  } catch {
    // No wake lock on this browser or in this state: tracking still works.
  }
}

// ---------- home and setup ----------

function matchRow(m) {
  const s = stateOf(m);
  const st = computeStats(s.rallies);
  const outcome = s.setsUs > s.setsThem ? 'Won' : s.setsThem > s.setsUs ? 'Lost' : 'Even';
  return `<button class="match-row" data-act="open" data-id="${esc(m.id)}">
    <span class="res">${result(m, s).head}</span>
    <span class="meta"><b>${outcome} · ${fmtDate(m.startedAt)}</b>
      <span class="sub">Sideout ${show(st.sideoutPct)} · On our serve ${show(st.breakPct)}</span></span>
    <span class="chev" aria-hidden="true">›</span></button>`;
}

function home() {
  const cur = data.current;
  let resume = '';
  if (cur) {
    const s = stateOf(cur);
    const where =
      s.phase === PHASE.PLAYING ? `Set ${s.set}, ${s.us}–${s.them}`
      : s.set ? `${s.setsUs}–${s.setsThem} in sets`
      : 'Not started';
    resume = `<div class="card"><h3>Match in progress</h3>
      <p class="sub">${fmtDate(cur.startedAt)} · ${where}</p>
      <button class="primary" data-act="resume">Resume</button>
      <button class="secondary" data-act="finish">End it and save</button></div>`;
  }
  const rows = [...data.matches].sort((a, b) => b.startedAt - a.startedAt).map(matchRow).join('');
  return `<div class="page"><h1>Sideout</h1>${resume}
    ${cur ? '' : '<button class="primary" data-act="setup">New match</button>'}
    <button class="secondary" data-act="scan">Scan watch</button>
    <h2>Matches</h2>
    ${rows || '<p class="empty">No matches yet. Finished matches show up here.</p>'}
    <div class="foot"><button data-act="export">Export backup</button>
      <label class="filebtn">Import<input type="file" accept="application/json,.json" data-change="import" hidden></label></div>
  </div>`;
}

function setup() {
  const st = data.settings;
  const seg = (act, v, label, on) =>
    `<button data-act="${act}" data-v="${v}" aria-pressed="${on}">${label}</button>`;
  return `<div class="page">
    <header class="top"><button class="back" data-act="home">‹ Back</button><h1>New match</h1></header>
    <label class="field">Your name<input id="f-me" value="${esc(st.me)}" maxlength="14" autocomplete="off" autocapitalize="words"></label>
    <label class="field">Partner<input id="f-partner" value="${esc(st.partner)}" maxlength="14" autocomplete="off" autocapitalize="words"></label>
    <fieldset class="seg"><legend>Format</legend><div>
      ${seg('fmt', 3, 'Best of 3', st.bestOf !== 1)}${seg('fmt', 1, 'One set', st.bestOf === 1)}</div></fieldset>
    <fieldset class="seg"><legend>Sets go to</legend><div>
      ${seg('pts', 21, '21', st.setPoints !== 15)}${seg('pts', 15, '15', st.setPoints === 15)}</div></fieldset>
    <p class="hint">${st.bestOf === 1 ? '' : 'A third set is played to 15. '}Sets are won by two points. You get a reminder to switch sides every ${st.setPoints === 15 ? 5 : 7} points.</p>
    <fieldset class="seg"><legend>Sideout per player</legend><div>
      ${seg('rcv', 1, 'On', st.askReceiver !== false)}${seg('rcv', 0, 'Off', st.askReceiver === false)}</div></fieldset>
    <p class="hint">${st.askReceiver !== false
      ? 'When they serve, one tap says who received and who won. You can turn this off during the match from the menu.'
      : 'Only the sideout for the two of you together is tracked.'}</p>
    <button class="primary" data-act="start">Start</button>
  </div>`;
}

function readNames() {
  const me = document.getElementById('f-me');
  const partner = document.getElementById('f-partner');
  if (me) data.settings.me = me.value.trim().slice(0, 14) || 'Me';
  if (partner) data.settings.partner = partner.value.trim().slice(0, 14) || 'Partner';
}

// ---------- tracking ----------

function menuSheet(s) {
  if (!sheet) return '';
  const playing = s.phase === PHASE.PLAYING;
  return `<div class="sheet-wrap" data-act="closemenu"><div class="sheet">
    <button data-act="livestats">Stats so far</button>
    ${playing ? '<button data-act="swap">Swap our server</button>' : ''}
    <button data-act="askrcv">${data.current && data.current.askReceiver ? 'Stop asking who received' : 'Ask who received'}</button>
    ${playing && s.us + s.them > 0 ? '<button data-act="endset">End this set now</button>' : ''}
    <button data-act="finish">End match and save</button>
    <button class="danger" data-act="discard">${confirming === 'discard' ? 'Tap again to discard' : 'Discard match'}</button>
    <button class="close" data-act="closemenu">Close</button>
  </div></div>`;
}

function topBar(left, mid, menu = true) {
  return `<header class="bar">${left}<div class="bar-mid">${mid}</div>
    ${menu ? '<button class="ghost" data-act="menu">Menu</button>' : '<span class="bar-gap"></span>'}</header>`;
}

const undoBtn = '<button class="ghost" data-act="undo">Undo</button>';

// While they serve in a match that asks for the receiver: one tap says who
// received and who won. Left is still "we won" and right "they won"; the row
// is the player who received.
function receiveView(m, s, mid) {
  const cell = (w, r) => `<button class="opt ${w === US ? 'us-bg' : 'them-bg'}" data-act="won" data-w="${w}" data-r="${r}">
      <span class="opt-l">${nameOf(m, r)}</span><span class="opt-h">${w === US ? 'we won' : 'they won'}</span></button>`;
  return `<div class="track">${topBar(undoBtn, mid)}
    ${s.switchSides ? '<div class="banner" role="status">Switch sides</div>' : ''}
    <div class="scores">
      <div class="sc"><span class="sc-n">${s.us}</span><span class="sc-l">We</span></div>
      <div class="sc"><span class="sc-n">${s.them}</span><span class="sc-l">They serve</span></div>
    </div>
    <p class="q ask">Who received?</p>
    <div class="grid2">${cell(US, 0)}${cell(THEM, 0)}${cell(US, 1)}${cell(THEM, 1)}</div>${menuSheet(s)}</div>`;
}

function rallyView(m, s) {
  const mid = `Set ${s.set}${m.rules.bestOf > 1 ? ` · Sets ${s.setsUs}–${s.setsThem}` : ''}`;
  if (m.askReceiver && s.serving === THEM) return receiveView(m, s, mid);
  const tag = (on, text) => `<span class="tag">${on ? `<b>${text}</b>` : ''}</span>`;
  return `<div class="track">${topBar(undoBtn, mid)}
    ${s.switchSides ? '<div class="banner" role="status">Switch sides</div>' : ''}
    <div class="halves">
      <button class="half us-bg" data-act="won" data-w="${US}">${tag(s.serving === US, `Serving: ${nameOf(m, s.ourServer)}`)}
        <span class="num">${s.us}</span><span class="lbl">We won</span></button>
      <button class="half them-bg" data-act="won" data-w="${THEM}">${tag(s.serving === THEM, 'Serving')}
        <span class="num">${s.them}</span><span class="lbl">They won</span></button>
    </div>${menuSheet(s)}</div>`;
}

function howView(s) {
  const w = pending.winner;
  const bg = w === US ? 'us-bg' : 'them-bg';
  const opts = optionsFor(s.serving, w)
    .map((k) => `<button class="opt ${bg}" data-act="how" data-h="${k}">
      <span class="opt-l">${HOW[k].label}</span><span class="opt-h">${HOW[k].hint}</span></button>`)
    .join('');
  return `<div class="track">${topBar('<button class="ghost" data-act="cancel">‹ Back</button>', w === US ? 'We won. How?' : 'They won. How?', false)}
    <div class="opts">${opts}</div>
    <button class="skip" data-act="how" data-h="UNKNOWN">Skip<i class="skipbar"></i></button></div>`;
}

// What is filled in on the set-start screen. It belongs to one set of one
// match, so the next set starts with a fresh one. The serving team is never
// guessed. Our first server starts as the one chosen last time.
function pickFor(m, s) {
  const key = `${m.id}:${s.set + 1}`;
  if (!startPick || startPick.key !== key) {
    startPick = { key, first: null, server: data.settings.firstServer === 1 ? 1 : 0 };
  }
  return startPick;
}

// Before each set: two things to fill in, then Start.
function setStartView(m, s) {
  const last = s.sets[s.sets.length - 1];
  const p = pickFor(m, s);
  const n = s.set + 1;
  const ready = p.first !== null;
  // An option is dimmed once the other one in its pair has been chosen.
  const pick = (act, v, on, dim, bg, label) =>
    `<button class="pick ${bg}${dim ? ' dim' : ''}" data-act="${act}" data-v="${v}" aria-pressed="${on}">
      <span class="tick" aria-hidden="true">${on ? '✓' : ''}</span><span class="opt-l">${label}</span></button>`;
  return `<div class="track">${topBar(m.events.length ? undoBtn : '<button class="ghost" data-act="home">‹ Back</button>', `Set ${n}`)}
    ${last ? `<p class="lastset">Set ${last.number} finished ${last.us}–${last.them}</p>` : ''}
    <div class="startform">
      <p class="q" id="q-first">Who serves first?</p>
      <div class="pick2" role="group" aria-labelledby="q-first">
        ${pick('pickfirst', US, p.first === US, p.first === THEM, 'us-bg', 'We')}
        ${pick('pickfirst', THEM, p.first === THEM, p.first === US, 'them-bg', 'They')}
      </div>
      <p class="q" id="q-server">Our first server</p>
      <div class="pick2" role="group" aria-labelledby="q-server">
        ${pick('pickserver', 0, p.server === 0, p.server !== 0, 'us-bg', nameOf(m, 0))}
        ${pick('pickserver', 1, p.server === 1, p.server !== 1, 'us-bg', nameOf(m, 1))}
      </div>
    </div>
    <div class="actions"><button class="primary" data-act="setstart"${ready ? '' : ' disabled'}>${
      ready ? (m.rules.bestOf > 1 ? `Start set ${n}` : 'Start') : 'Choose who serves first'
    }</button></div>${menuSheet(s)}</div>`;
}

function matchOverView(m, s) {
  const r = result(m, s);
  const verdict = s.setsUs > s.setsThem ? 'You won' : s.setsThem > s.setsUs ? 'They won' : 'Match over';
  return `<div class="track">${topBar(undoBtn, 'Match over', false)}
    <div class="final"><p class="final-res">${verdict}</p><p class="final-sets">${r.head}</p>
      ${m.rules.bestOf > 1 ? `<p class="final-scores">${r.scores}</p>` : ''}</div>
    <div class="actions"><button class="primary" data-act="finish">Save and see stats</button></div></div>`;
}

function track() {
  const m = data.current;
  if (!m) {
    view = { name: 'home' };
    return home();
  }
  const s = stateOf(m);
  if (s.phase === PHASE.MATCH_OVER) return matchOverView(m, s);
  if (s.phase === PHASE.BETWEEN_SETS) return setStartView(m, s);
  return pending ? howView(s) : rallyView(m, s);
}

function pushEvent(e) {
  data.current.events.push(e);
  save();
}

function commit(howKey) {
  if (!pending || !data.current) return;
  const e = { t: 'rally', w: pending.winner, how: howKey, at: pending.at };
  if (pending.rcv != null) e.rcv = pending.rcv;
  pushEvent(e);
  pending = null;
  render();
}

function finishCurrent() {
  const m = data.current;
  if (!m) return;
  // A set that was started but never played is not part of the match.
  while (m.events.length && ['set', 'swap'].includes(m.events[m.events.length - 1].t)) m.events.pop();
  let s = stateOf(m);
  if (s.phase === PHASE.PLAYING) {
    m.events.push({ t: 'end' });
    s = stateOf(m);
  }
  pending = null;
  data.current = null;
  if (!s.rallies.length) {
    save();
    go('home');
    toast('Nothing to save');
    return;
  }
  m.finishedAt = Date.now();
  data.matches.push(m);
  save();
  go('stats', { id: m.id });
}

// ---------- stats ----------

function tile(label, value, sub) {
  return `<div class="tile"><p class="t-label">${label}</p><p class="t-value">${value}</p><p class="t-sub">${sub}</p></div>`;
}

function barRow(name, n, team, max, total) {
  const share = total ? Math.round((n * 100) / total) : 0;
  const mark = n ? `<i class="mark ${team}" style="width:calc((100% - 36px) * ${(n / max).toFixed(3)})"></i>` : '';
  return `<span class="name">${name}</span><span class="cell" title="${name}: ${n} (${share}%)">${mark}<span class="val${n ? '' : ' zero'}">${n}</span></span>`;
}

function barGroup(st, team, title, total, keys, unknownKey, max) {
  const rows = keys.map((k) => barRow(HOW[k].label, st.count(k), team, max, total));
  const unknown = st.unknown[unknownKey] || 0;
  if (unknown) rows.push(barRow(HOW.UNKNOWN.label, unknown, team, max, total));
  return `<p class="grp"><i class="sw ${team}"></i>${title} ${total}</p><div class="bars">${rows.join('')}</div>`;
}

function breakdownCard(st, title, total, won, serving) {
  const wonKeys = optionsFor(serving, US);
  const lostKeys = optionsFor(serving, THEM);
  const max = Math.max(
    1,
    ...[...wonKeys, ...lostKeys].map((k) => st.count(k)),
    st.unknown[`${serving}_${US}`] || 0,
    st.unknown[`${serving}_${THEM}`] || 0,
  );
  return `<div class="card"><h3>${title}</h3><p class="sub">${total} ${total === 1 ? 'rally' : 'rallies'}</p>
    ${barGroup(st, 'us', 'We won', won, wonKeys, `${serving}_${US}`, max)}
    ${barGroup(st, 'them', 'They won', total - won, lostKeys, `${serving}_${THEM}`, max)}</div>`;
}

// Our lead after every rally, one line per set, with the set's final score under it.
function flowChart(rallies) {
  flowPts = [];
  if (rallies.length < 2) return '<p class="sub">Shows up after a couple of rallies.</p>';
  const W = FLOW_W, H = 156, L = 26, R = 10, T = 10, B = 26, GAP = 2;
  const sets = [...new Set(rallies.map((r) => r.set))];
  const slots = rallies.length + sets.length + GAP * (sets.length - 1);
  const M = Math.max(3, ...rallies.map((r) => Math.abs(r.usAfter - r.themAfter)));
  const x = (i) => L + (i * (W - L - R)) / Math.max(1, slots - 1);
  const y = (lead) => T + ((M - lead) * (H - T - B)) / (2 * M);
  const f = (v) => v.toFixed(1);
  let i = 0;
  let body = '';
  for (const n of sets) {
    const rs = rallies.filter((r) => r.set === n);
    const x0 = x(i++);
    const pts = [[x0, y(0)]];
    for (const r of rs) {
      const p = [x(i++), y(r.usAfter - r.themAfter)];
      pts.push(p);
      const reason = r.how === 'UNKNOWN' ? '' : ` · ${HOW[r.how].label}`;
      flowPts.push({ x: p[0], y: p[1], text: `Set ${n} · ${r.usAfter}–${r.themAfter} · ${r.winner === US ? 'we' : 'they'} won${reason}` });
    }
    const end = pts[pts.length - 1];
    const final = rs[rs.length - 1];
    const line = pts.map((p) => `${f(p[0])},${f(p[1])}`).join(' ');
    const score = `${final.usAfter}–${final.themAfter}`;
    body += `<polygon points="${f(x0)},${f(y(0))} ${line} ${f(end[0])},${f(y(0))}" fill="var(--us)" fill-opacity="0.1"/>
      <polyline points="${line}" fill="none" stroke="var(--us)" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>
      <circle cx="${f(end[0])}" cy="${f(end[1])}" r="4" fill="var(--us)" stroke="var(--surface)" stroke-width="2"/>
      <text x="${f((x0 + end[0]) / 2)}" y="${H - 8}" text-anchor="middle">${end[0] - x0 > 64 ? `Set ${n} · ${score}` : score}</text>`;
    i += GAP;
  }
  const tick = (lead, label) => `<text x="${L - 6}" y="${f(y(lead) + 4)}" text-anchor="end">${label}</text>`;
  return `<svg class="flow" viewBox="0 0 ${W} ${H}" role="img" aria-label="Our lead after each rally, set by set">
    <line x1="${L}" x2="${W - R}" y1="${f(y(M))}" y2="${f(y(M))}" stroke="var(--hair)"/>
    <line x1="${L}" x2="${W - R}" y1="${f(y(-M))}" y2="${f(y(-M))}" stroke="var(--hair)"/>
    <line x1="${L}" x2="${W - R}" y1="${f(y(0))}" y2="${f(y(0))}" stroke="var(--axis)"/>
    ${tick(M, `+${M}`)}${tick(0, '0')}${tick(-M, `−${M}`)}
    <line id="flow-x" y1="${T}" y2="${H - B}" stroke="var(--ink-2)" visibility="hidden"/>
    ${body}
    <circle id="flow-dot" r="5" fill="var(--ink)" stroke="var(--surface)" stroke-width="2" visibility="hidden"/>
  </svg><p class="readout" id="flow-read">Touch the chart to step through the rallies.</p>`;
}

function bindChart() {
  const svg = app.querySelector('.flow');
  if (!svg || !flowPts.length) return;
  const read = document.getElementById('flow-read');
  const dot = svg.querySelector('#flow-dot');
  const line = svg.querySelector('#flow-x');
  const move = (ev) => {
    const box = svg.getBoundingClientRect();
    const px = ((ev.clientX - box.left) * FLOW_W) / box.width;
    let best = flowPts[0];
    for (const p of flowPts) if (Math.abs(p.x - px) < Math.abs(best.x - px)) best = p;
    dot.setAttribute('cx', best.x);
    dot.setAttribute('cy', best.y);
    dot.setAttribute('visibility', 'visible');
    line.setAttribute('x1', best.x);
    line.setAttribute('x2', best.x);
    line.setAttribute('visibility', 'visible');
    read.textContent = best.text;
  };
  svg.addEventListener('pointerdown', move);
  svg.addEventListener('pointermove', move);
}

function rallyLog(m, rallies) {
  const sets = [...new Set(rallies.map((r) => r.set))];
  const key = '<p class="grp"><i class="sw us"></i>We won the rally <i class="sw them"></i>They won</p>';
  return key + sets
    .map((n) => {
      const rows = rallies
        .filter((r) => r.set === n)
        .map((r, i) => `<tr><td>${i + 1}</td><td>${r.usAfter}–${r.themAfter}</td>
          <td>${r.serving === US ? nameOf(m, r.server) : r.receiver == null ? 'They' : `They → ${nameOf(m, r.receiver)}`}</td>
          <td><i class="sw ${r.winner === US ? 'us' : 'them'}"></i>${HOW[r.how].label}</td></tr>`)
        .join('');
      return `<table class="log"><caption>Set ${n}</caption>
        <thead><tr><th>#</th><th>Score</th><th>Serve</th><th>How it ended</th></tr></thead><tbody>${rows}</tbody></table>`;
    })
    .join('');
}

function stats() {
  const live = view.id === 'current';
  const m = live ? data.current : data.matches.find((x) => x.id === view.id);
  if (!m) {
    view = { name: 'home' };
    return home();
  }
  const s = stateOf(m);
  const setNums = [...new Set(s.rallies.map((r) => r.set))];
  const sel = setNums.includes(view.set) ? view.set : null;
  const rallies = sel == null ? s.rallies : s.rallies.filter((r) => r.set === sel);
  const st = computeStats(s.rallies, sel);
  const r = result(m, s);
  const long = st.longWon + st.longLost;

  const chips = setNums.length > 1
    ? `<div class="chips"><button data-act="setfilter" data-v="" aria-pressed="${sel == null}">All sets</button>${setNums
        .map((n) => `<button data-act="setfilter" data-v="${n}" aria-pressed="${sel === n}">Set ${n}</button>`)
        .join('')}</div>`
    : '';

  const serverRows = st.servers
    .map((sv, i) => `<tr><td>${nameOf(m, i)}</td><td>${sv.serves}</td><td>${show(sv.breakPct)}</td><td>${sv.aces}</td><td>${sv.errors}</td></tr>`)
    .join('');

  const known = st.receiversKnown;
  const receiverCard = known
    ? `<div class="card"><h3>Sideout by player</h3>
        <p class="sub">${known === st.inPlay ? `${known} serves received` : `Receiver recorded for ${known} of ${st.inPlay} serves in play`}</p>
        <table><thead><tr><th>Receiver</th><th>Serves</th><th>Sideout</th><th>Kills</th><th>Aced</th></tr></thead><tbody>${st.receivers
          .map((rc, i) => `<tr><td>${nameOf(m, i)}</td><td>${rc.receives}</td><td>${show(rc.sideoutPct)}</td><td>${rc.kills}</td><td>${rc.aced}</td></tr>`)
          .join('')}</tbody></table></div>`
    : '';

  const bySet = sel == null && setNums.length > 1
    ? `<div class="card"><h3>Set by set</h3><table><thead><tr><th>Set</th><th>Score</th><th>Sideout</th><th>On our serve</th></tr></thead><tbody>${setNums
        .map((n) => {
          const one = computeStats(s.rallies, n);
          const last = s.rallies.filter((x) => x.set === n).pop();
          return `<tr><td>Set ${n}</td><td>${last.usAfter}–${last.themAfter}</td><td>${show(one.sideoutPct)}</td><td>${show(one.breakPct)}</td></tr>`;
        })
        .join('')}</tbody></table></div>`
    : '';

  const lines = insights(st, m.names);
  const takeaways = lines.length
    ? `<ul class="take">${lines.map((l) => `<li>${esc(l)}</li>`).join('')}</ul>`
    : '<p class="sub">Conclusions appear once there are enough rallies to say something.</p>';

  const facts = [
    `Longest run <b>${st.bestRunUs}</b> us, <b>${st.bestRunThem}</b> them`,
    st.avgCycleSec ? `<b>${st.avgCycleSec} s</b> per point, break included` : '',
    st.playedSec >= 60 ? `<b>${Math.round(st.playedSec / 60)} min</b> of play` : '',
  ].filter(Boolean).map((t) => `<span>${t}</span>`).join('');

  const title = live ? 'Stats so far' : `${fmtDate(m.startedAt)}, ${fmtTime(m.startedAt)}`;
  return `<div class="page">
    <header class="top"><button class="back" data-act="back">‹ Back</button><p class="sub">${title}</p></header>
    <div class="score-head"><p class="big-score">${r.head}</p>${m.rules.bestOf > 1 && r.scores ? `<p class="sub">${r.scores}</p>` : ''}</div>
    ${chips}
    <div class="tiles">
      ${tile('Sideout', show(st.sideoutPct), `${st.receivesWon} of ${st.receives} of their serves`)}
      ${tile('Points on our serve', show(st.breakPct), `${st.servesWon} of ${st.serves} of our serves`)}
      ${tile('First-ball sideout', show(st.firstBallPct), `${st.count('KILL')} of ${st.inPlay} serves in play`)}
      ${tile('Long rallies won', show(pct(st.longWon, long)), `${st.longWon} of ${long} long rallies`)}
    </div>
    <div class="card"><h3>Takeaways</h3>${takeaways}</div>
    ${breakdownCard(st, 'When they serve', st.receives, st.receivesWon, THEM)}
    ${receiverCard}
    ${breakdownCard(st, 'When we serve', st.serves, st.servesWon, US)}
    <div class="card"><h3>Serving by player</h3>
      <table><thead><tr><th>Server</th><th>Serves</th><th>Won</th><th>Aces</th><th>Errors</th></tr></thead><tbody>${serverRows}</tbody></table></div>
    ${bySet}
    <div class="card"><h3>Match flow</h3><p class="sub">Our lead after each rally. Above the middle line we are ahead.</p>
      ${flowChart(rallies)}<div class="facts">${facts}</div></div>
    <details class="card"><summary>Rally by rally</summary>${rallyLog(m, rallies)}</details>
    ${live ? '' : `<button class="secondary danger" data-act="del">${confirming === 'del' ? 'Tap again to delete' : 'Delete match'}</button>`}
  </div>`;
}

// ---------- backup ----------

function exportAll() {
  if (!data.matches.length) return toast('No finished matches to export');
  const body = JSON.stringify({ v: 1, exportedAt: Date.now(), matches: data.matches }, null, 1);
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([body], { type: 'application/json' }));
  a.download = `sideout-backup-${new Date().toISOString().slice(0, 10)}.json`;
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}

async function importFile(file) {
  if (!file) return;
  try {
    const raw = JSON.parse(await file.text());
    const list = Array.isArray(raw) ? raw : raw && Array.isArray(raw.matches) ? raw.matches : [raw];
    const good = list.map(cleanMatch).filter((m) => m && stateOf(m).rallies.length);
    if (!good.length) return toast('No matches found in that file');
    for (const m of good) {
      const at = data.matches.findIndex((x) => x.id === m.id);
      if (at >= 0) data.matches[at] = m;
      else data.matches.push(m);
    }
    save();
    render();
    toast(`Imported ${good.length} ${good.length === 1 ? 'match' : 'matches'}`);
  } catch {
    toast('That file could not be read');
  }
}

// ---------- from the watch ----------

// The watch shows a saved match as one or more QR codes ("Send to phone").
// This screen reads them with the camera and saves the match here.
function scan() {
  return `<div class="page">
    <header class="top"><button class="back" data-act="home">‹ Back</button><h1>From the watch</h1></header>
    <div class="scan-frame"><video id="cam" playsinline muted autoplay></video><div class="scan-box"></div></div>
    <p class="scan-msg" id="scan-msg" role="status">Starting the camera…</p>
    <button class="secondary" id="scan-retry" data-act="scan" hidden>Try again</button>
    <p class="hint">On the watch, open the saved match and tap Send to phone. Hold the watch a hand’s width from the phone with the code inside the square, and move slowly closer or away until it is read. A long match is several codes shown in turn: keep holding until all are read.</p>
    <p class="hint">Nothing happens? Tap the code on the watch. That makes the squares bigger.</p>
  </div>`;
}

function scanMsg(text, failed = false) {
  const el = document.getElementById('scan-msg');
  if (el) el.textContent = text;
  const retry = document.getElementById('scan-retry');
  if (retry) retry.hidden = !failed;
}

function cameraProblem(err) {
  const name = err && err.name;
  if (name === 'NotAllowedError' || name === 'SecurityError') {
    return 'The camera was not allowed. Tap Try again and choose Allow. If no question comes up, allow the camera for this page in the phone’s settings.';
  }
  if (name === 'NotFoundError' || name === 'OverconstrainedError') return 'No camera was found on this device.';
  if (name === 'NotSupportedError') return 'This browser cannot use the camera on this page.';
  if (name === 'ReaderError') return 'The code reader could not be loaded. Open the app once with a connection, then try again.';
  return 'The camera could not be started.';
}

async function beginScan() {
  const run = ++scanRun;
  const parts = new PartCollector();
  try {
    const started = await startScanner(document.getElementById('cam'), (text) => {
      if (run !== scanRun) return;
      const r = parts.add(text);
      if (!r.ok) return;
      if (r.bytes) receiveMatch(r.bytes, parts);
      else if (r.fresh) scanMsg(`Read ${r.have} of ${r.count} codes. Keep holding.`);
    });
    // The screen was left while the camera was starting.
    if (run !== scanRun) return started.stop();
    scanner = started;
    scanMsg('Point the camera at the code on the watch.');
  } catch (err) {
    if (run === scanRun) scanMsg(cameraProblem(err), true);
  }
}

function endScan() {
  scanRun++;
  if (scanner) scanner.stop();
  scanner = null;
}

function receiveMatch(bytes, parts) {
  const raw = unpackMatch(bytes);
  const m = raw && cleanMatch({ ...raw, names: { me: data.settings.me, partner: data.settings.partner } });
  if (!m || !stateOf(m).rallies.length) {
    parts.reset();
    return scanMsg('That code is not a match this version can read. Update the app on the watch or reload this page.');
  }
  const at = data.matches.findIndex((x) => x.id === m.id);
  if (at >= 0) {
    // Scanned before: keep the names it was given here.
    m.names = data.matches[at].names;
    data.matches[at] = m;
  } else data.matches.push(m);
  save();
  go('stats', { id: m.id });
  toast(at >= 0 ? 'Already here: updated from the watch' : 'Match saved from the watch');
}

// ---------- wiring ----------

const views = { home, setup, track, stats, scan };

function render() {
  clearTimeout(skipTimer);
  app.innerHTML = views[view.name]();
  guardUntil = performance.now() + GUARD_MS;
  const tracking = view.name === 'track';
  keepAwake(tracking || view.name === 'scan');
  if (tracking && pending) skipTimer = setTimeout(() => commit('UNKNOWN'), SKIP_MS);
  if (view.name === 'stats') bindChart();
  if (view.name !== lastView) {
    window.scrollTo(0, 0);
    lastView = view.name;
  }
}

// Draws the same screen again after something on it was filled in. The tap
// guard is for screen changes, so it is left as it was.
function redraw() {
  const guard = guardUntil;
  render();
  guardUntil = guard;
}

function go(name, extra = {}) {
  if (view.name === 'scan') endScan();
  view = { name, ...extra };
  sheet = false;
  confirming = null;
  render();
}

const actions = {
  home: () => go('home'),
  setup: () => go('setup'),
  scan() {
    go('scan');
    beginScan();
  },
  resume: () => go('track'),
  fmt(el) {
    readNames();
    data.settings.bestOf = Number(el.dataset.v) === 1 ? 1 : 3;
    save();
    render();
  },
  pts(el) {
    readNames();
    data.settings.setPoints = Number(el.dataset.v) === 15 ? 15 : 21;
    save();
    render();
  },
  rcv(el) {
    readNames();
    data.settings.askReceiver = el.dataset.v === '1';
    save();
    render();
  },
  start() {
    readNames();
    const st = data.settings;
    data.current = {
      v: 1,
      id: newId(),
      startedAt: Date.now(),
      finishedAt: null,
      source: 'phone',
      names: { me: st.me, partner: st.partner },
      askReceiver: st.askReceiver !== false,
      rules: {
        bestOf: st.bestOf === 1 ? 1 : 3,
        setPoints: st.setPoints === 15 ? 15 : 21,
        deciderPoints: 15,
        switchEvery: st.setPoints === 15 ? 5 : 7,
        deciderSwitchEvery: 5,
      },
      events: [],
    };
    pending = null;
    save();
    go('track');
  },
  pickfirst(el) {
    const m = data.current;
    if (!m || tooSoon()) return;
    pickFor(m, stateOf(m)).first = el.dataset.v === THEM ? THEM : US;
    redraw();
  },
  pickserver(el) {
    const m = data.current;
    if (!m || tooSoon()) return;
    pickFor(m, stateOf(m)).server = el.dataset.v === '1' ? 1 : 0;
    redraw();
  },
  setstart() {
    const m = data.current;
    if (!m || tooSoon()) return;
    const s = stateOf(m);
    if (s.phase !== PHASE.BETWEEN_SETS) return;
    const p = pickFor(m, s);
    if (p.first === null) return;
    data.settings.firstServer = p.server;
    startPick = null;
    pushEvent({ t: 'set', first: p.first, server: p.server });
    render();
  },
  won(el) {
    if (tooSoon()) return;
    const r = el.dataset.r;
    pending = { winner: el.dataset.w === THEM ? THEM : US, at: Date.now(), rcv: r === '0' ? 0 : r === '1' ? 1 : null };
    render();
  },
  how(el) {
    if (tooSoon()) return;
    commit(el.dataset.h);
  },
  cancel() {
    pending = null;
    render();
  },
  undo() {
    startPick = null;
    if (pending) pending = null;
    else if (data.current && data.current.events.length) {
      data.current.events.pop();
      save();
    } else toast('Nothing to undo');
    render();
  },
  menu() {
    sheet = true;
    confirming = null;
    render();
  },
  closemenu(el, ev) {
    // The backdrop closes the menu; taps inside the sheet itself do not.
    if (ev.target.closest('.sheet') && !ev.target.closest('.close')) return;
    sheet = false;
    confirming = null;
    render();
  },
  swap() {
    pushEvent({ t: 'swap' });
    sheet = false;
    render();
    toast('Server swapped');
  },
  askrcv() {
    const m = data.current;
    if (!m) return;
    m.askReceiver = !m.askReceiver;
    // The next match starts the way this one was left.
    data.settings.askReceiver = m.askReceiver;
    save();
    sheet = false;
    render();
    toast(m.askReceiver ? 'Asking who received' : 'No longer asking who received');
  },
  endset() {
    pushEvent({ t: 'end' });
    sheet = false;
    render();
  },
  finish: finishCurrent,
  discard() {
    if (confirming !== 'discard') {
      confirming = 'discard';
      return render();
    }
    data.current = null;
    pending = null;
    save();
    go('home');
    toast('Match discarded');
  },
  livestats: () => go('stats', { id: 'current' }),
  open: (el) => go('stats', { id: el.dataset.id }),
  back: () => go(view.id === 'current' ? 'track' : 'home'),
  setfilter(el) {
    view.set = el.dataset.v ? Number(el.dataset.v) : null;
    render();
  },
  del() {
    if (confirming !== 'del') {
      confirming = 'del';
      return render();
    }
    data.matches = data.matches.filter((x) => x.id !== view.id);
    save();
    go('home');
    toast('Match deleted');
  },
  export: exportAll,
};

app.addEventListener('click', (ev) => {
  const el = ev.target.closest('[data-act]');
  if (!el) return;
  const fn = actions[el.dataset.act];
  if (fn) fn(el, ev);
});
app.addEventListener('change', (ev) => {
  if (ev.target.dataset.change === 'import') {
    importFile(ev.target.files[0]);
    ev.target.value = '';
  }
});
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible' && view.name === 'track') keepAwake(true);
  // The phone stops the camera when the app is put away; start it again on return.
  if (view.name === 'scan') {
    if (document.visibilityState === 'visible') actions.scan();
    else endScan();
  }
});
// Safari ignores user-scalable=no; this stops pinch zoom on the tracking screen.
document.addEventListener('gesturestart', (ev) => {
  if (view.name === 'track') ev.preventDefault();
});

// Offline use needs the service worker, which browsers only allow over https.
// It is skipped on localhost so that development always sees fresh files.
if ('serviceWorker' in navigator && location.protocol === 'https:') {
  navigator.serviceWorker.register('sw.js').catch(() => {});
}

if (data.current) view = { name: 'track' };
render();
